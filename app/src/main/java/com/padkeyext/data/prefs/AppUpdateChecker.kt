package com.padkeyext.data.prefs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Locale

data class AppReleaseInfo(
    val latestVersion: String,
    val currentVersion: String,
    val hasUpdate: Boolean,
    val releaseTitle: String,
    val releaseNotes: String,
    val apkDownloadUrl: String,
    val releasePageUrl: String,
    val mirrorApkDownloadUrl: String = "",
    val backupMirrorApkUrl: String = "",
    val sourceLabel: String = ""
)

/**
 * Zero-extra-permission in-app update checker with proxy-free Mainland China CDN priority:
 * 1. Fetches `docs/latest_version.json` via jsDelivr / domestic mirrors (`gcore`/`cdn`/`fastly`,
 *    no proxy required, zero GitHub API rate limit).
 * 2. Falls back to GitHub Releases API (`api.github.com`) if the static manifest is unavailable.
 * 3. Returns both direct GitHub APK URL and verified proxy-free mirror download URLs.
 */
object AppUpdateChecker {

    private const val REPO_OWNER = "kujochisaki3378"
    private const val REPO_NAME = "ChisaKey"
    private const val MANIFEST_PATH = "docs/latest_version.json"
    private const val LATEST_RELEASE_API = "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"
    private const val FALLBACK_RELEASES_PAGE = "https://github.com/$REPO_OWNER/$REPO_NAME/releases"
    private const val REPO_PATH_PREFIX = "/$REPO_OWNER/$REPO_NAME/"
    private const val MAX_RESPONSE_BYTES = 512 * 1024

    private val TRUSTED_DIRECT_HOSTS: Set<String> = setOf("github.com")

    private val TRUSTED_MIRROR_HOSTS: Set<String> = GithubMirrorRouter.RELEASE_MIRROR_PREFIXES
        .mapNotNull { runCatching { URI(it).host?.lowercase(Locale.ROOT) }.getOrNull() }
        .toSet()

    internal fun isTrustedDirectGithubUrl(urlStr: String): Boolean {
        val trimmed = urlStr.trim()
        if (trimmed.isEmpty()) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (uri.userInfo != null) return false
        if (uri.port != -1 && uri.port != 443) return false
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        if (host !in TRUSTED_DIRECT_HOSTS) return false
        val rawPath = uri.rawPath ?: return false
        if (!rawPath.startsWith(REPO_PATH_PREFIX, ignoreCase = true)) return false
        val lowerPath = rawPath.lowercase(Locale.ROOT)
        if (".." in lowerPath || "\\" in lowerPath || "%2e" in lowerPath || "%2f" in lowerPath || "%5c" in lowerPath) {
            return false
        }
        return true
    }

    internal fun isTrustedMirrorUrl(urlStr: String): Boolean {
        val trimmed = urlStr.trim()
        if (trimmed.isEmpty()) return false
        if (isTrustedDirectGithubUrl(trimmed)) return true
        val customPrefix = GithubMirrorRouter.getCustomMirrorPrefix()
        if (customPrefix.isNotEmpty() && trimmed.startsWith(customPrefix)) {
            return isTrustedDirectGithubUrl(trimmed.removePrefix(customPrefix))
        }
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (uri.userInfo != null) return false
        if (uri.port != -1 && uri.port != 443) return false
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        if (host !in TRUSTED_MIRROR_HOSTS) return false
        val rawPath = uri.rawPath ?: return false
        val embedded = rawPath.removePrefix("/").let { p ->
            if (uri.rawQuery != null) "$p?${uri.rawQuery}" else p
        }
        return isTrustedDirectGithubUrl(embedded)
    }

    private fun isSafePathSegment(seg: String): Boolean {
        if (seg.isEmpty() || ".." in seg) return false
        return seg.none { it == '/' || it == '\\' || it == '?' || it == '#' || it == '@' || it == '%' || it.isWhitespace() }
    }

    suspend fun checkLatestRelease(currentVersionName: String): Result<AppReleaseInfo> =
        withContext(Dispatchers.IO) {
            runCatching {
                var lastErr: Throwable? = null

                // Tier 1: real-time proxy-free mirrors + jsDelivr @latest (avoids @main branch cache)
                val manifestCandidates = GithubMirrorRouter.buildFreshManifestCandidates(
                    owner = REPO_OWNER,
                    repo = REPO_NAME,
                    branch = "main",
                    path = MANIFEST_PATH
                )
                for (url in manifestCandidates) {
                    val res = runCatching {
                        val body = fetchText(url, currentVersionName, connectTimeoutMs = 6_000, readTimeoutMs = 8_000)
                        parseStaticManifest(
                            body = body,
                            currentVersionName = currentVersionName,
                            sourceLabel = GithubMirrorRouter.sourceLabelForUrl(url)
                        )
                    }
                    if (res.isSuccess) return@runCatching res.getOrThrow()
                    lastErr = res.exceptionOrNull()
                }

                // Tier 2: GitHub Releases API fallback (for overseas / proxy users or before manifest push)
                val apiRes = runCatching {
                    val body = fetchText(
                        LATEST_RELEASE_API,
                        currentVersionName,
                        connectTimeoutMs = 7_000,
                        readTimeoutMs = 10_000,
                        accept = "application/vnd.github+json"
                    )
                    parseGithubReleaseApi(body, currentVersionName)
                }
                if (apiRes.isSuccess) return@runCatching apiRes.getOrThrow()

                throw (apiRes.exceptionOrNull() ?: lastErr ?: IOException("所有更新源均连接失败"))
            }
        }

    internal fun parseStaticManifest(
        body: String,
        currentVersionName: String,
        sourceLabel: String = ""
    ): AppReleaseInfo {
        val fields = parseFlatJsonStrings(body)
        val rawVer = (fields["version"].orEmpty().ifBlank { fields["tag"].orEmpty() })
            .trim().removePrefix("v").removePrefix("V")
        if (rawVer.isEmpty()) error("未读取到远程版本号")

        val tag = fields["tag"].orEmpty().trim().ifBlank { "v$rawVer" }
        val title = fields["title"].orEmpty().trim().ifBlank { "ChisaKey v$rawVer" }
        val notes = fields["notes"].orEmpty().trim().ifBlank { "前往 Release 页面查看详细更新日志。" }
        val rawReleaseUrl = fields["release_url"].orEmpty().trim()
        if (rawReleaseUrl.isNotEmpty() && !isTrustedDirectGithubUrl(rawReleaseUrl)) {
            throw IllegalArgumentException("更新清单中的 release_url 不在可信域名白名单内")
        }
        val releaseUrl = rawReleaseUrl.ifBlank {
            if (!isSafePathSegment(tag)) {
                throw IllegalArgumentException("更新清单中的 tag 包含非法路径字符")
            }
            "https://github.com/$REPO_OWNER/$REPO_NAME/releases/tag/$tag"
        }
        val apkName = fields["apk_name"].orEmpty().trim()
        val rawApkUrl = fields["apk_url"].orEmpty().trim()
        if (rawApkUrl.isNotEmpty() && !isTrustedDirectGithubUrl(rawApkUrl)) {
            throw IllegalArgumentException("更新清单中的 apk_url 不在可信域名白名单内")
        }
        val directApkUrl = rawApkUrl.ifBlank {
            if (apkName.isNotEmpty()) {
                if (!isSafePathSegment(tag) || !isSafePathSegment(apkName)) {
                    throw IllegalArgumentException("更新清单中的 apk_name/tag 包含非法路径字符")
                }
                "https://github.com/$REPO_OWNER/$REPO_NAME/releases/download/$tag/$apkName"
            } else {
                releaseUrl
            }
        }
        if (!isTrustedDirectGithubUrl(releaseUrl) || !isTrustedDirectGithubUrl(directApkUrl)) {
            throw IllegalArgumentException("更新清单中的下载或发布链接未通过可信域名校验")
        }
        val rawMirrorApk = fields["mirror_apk_url"].orEmpty().trim()
        if (rawMirrorApk.isNotEmpty() && !isTrustedMirrorUrl(rawMirrorApk)) {
            throw IllegalArgumentException("更新清单中的 mirror_apk_url 不在可信镜像域名白名单内")
        }
        val mirrorApk = rawMirrorApk.ifBlank { GithubMirrorRouter.primaryMirrorUrl(directApkUrl) }
        val backupMirrorApk = GithubMirrorRouter.backupMirrorUrl(directApkUrl)

        return AppReleaseInfo(
            latestVersion = rawVer,
            currentVersion = currentVersionName.removePrefix("v").removePrefix("V"),
            hasUpdate = isNewerVersion(remote = rawVer, local = currentVersionName),
            releaseTitle = title,
            releaseNotes = notes,
            apkDownloadUrl = directApkUrl,
            releasePageUrl = releaseUrl,
            mirrorApkDownloadUrl = mirrorApk,
            backupMirrorApkUrl = backupMirrorApk,
            sourceLabel = sourceLabel
        )
    }

    /**
     * Lightweight RFC-8259 string-field parser for flat manifest JSON objects.
     * Avoids Android `org.json.JSONObject` stubbing in JVM unit tests while accurately
     * decoding JSON escape sequences (`\n`, `\"`, `\\`, `\uXXXX`).
     */
    internal fun parseFlatJsonStrings(json: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        var i = 0
        val n = json.length
        fun skipWs() {
            while (i < n && json[i].isWhitespace()) i++
        }
        fun readJsonString(): String? {
            skipWs()
            if (i >= n || json[i] != '"') return null
            i++
            val sb = StringBuilder()
            while (i < n) {
                val c = json[i++]
                if (c == '"') return sb.toString()
                if (c == '\\' && i < n) {
                    when (val esc = json[i++]) {
                        '"', '\\', '/' -> sb.append(esc)
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'u' -> if (i + 4 <= n) {
                            val code = json.substring(i, i + 4).toIntOrNull(16)
                            if (code != null) sb.append(code.toChar())
                            i += 4
                        }
                        else -> sb.append(esc)
                    }
                } else {
                    sb.append(c)
                }
            }
            return null
        }

        fun skipJsonValue(): Boolean {
            skipWs()
            if (i >= n) return false
            return when (json[i]) {
                '"' -> readJsonString() != null
                '{', '[' -> {
                    val stack = ArrayList<Char>(8)
                    while (i < n) {
                        when (json[i]) {
                            '"' -> if (readJsonString() == null) return false
                            '{' -> {
                                stack.add('}')
                                i++
                            }
                            '[' -> {
                                stack.add(']')
                                i++
                            }
                            '}', ']' -> {
                                if (stack.isEmpty() || stack[stack.lastIndex] != json[i]) return false
                                stack.removeAt(stack.lastIndex)
                                i++
                                if (stack.isEmpty()) return true
                            }
                            else -> i++
                        }
                    }
                    false
                }
                else -> {
                    val start = i
                    while (i < n && json[i] != ',' && json[i] != '}' && json[i] != ']' && !json[i].isWhitespace()) i++
                    i > start
                }
            }
        }

        skipWs()
        if (i >= n || json[i] != '{') return out
        i++
        while (i < n) {
            skipWs()
            if (i >= n || json[i] == '}') break
            val key = readJsonString() ?: break
            skipWs()
            if (i >= n || json[i] != ':') break
            i++
            skipWs()
            if (i < n && json[i] == '"') {
                val value = readJsonString() ?: break
                out[key] = value
            } else {
                if (!skipJsonValue()) break
            }
            skipWs()
            if (i < n && json[i] == ',') i++
        }
        return out
    }

    internal fun parseGithubReleaseApi(body: String, currentVersionName: String): AppReleaseInfo {
        val json = JSONObject(body)
        val tagName = json.optString("tag_name").trim().removePrefix("v").removePrefix("V")
        if (tagName.isEmpty()) error("未读取到远程版本号")

        val rawHtmlUrl = json.optString("html_url").trim()
        val htmlUrl = if (rawHtmlUrl.isNotEmpty() && isTrustedDirectGithubUrl(rawHtmlUrl)) {
            rawHtmlUrl
        } else {
            FALLBACK_RELEASES_PAGE
        }
        val title = json.optString("name").ifBlank { "ChisaKey v$tagName" }
        val notes = json.optString("body").trim().ifBlank { "前往 GitHub Release 页面查看详细更新日志。" }

        var apkUrl = ""
        val assets = json.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val name = a.optString("name")
                if (name.endsWith(".apk", ignoreCase = true)) {
                    apkUrl = a.optString("browser_download_url").trim()
                    break
                }
            }
        }
        if (apkUrl.isNotEmpty() && !isTrustedDirectGithubUrl(apkUrl)) {
            throw IllegalArgumentException("GitHub Release API 返回的 apk_url 不在可信域名白名单内")
        }
        val effectiveApkUrl = apkUrl.ifBlank { htmlUrl }
        return AppReleaseInfo(
            latestVersion = tagName,
            currentVersion = currentVersionName.removePrefix("v").removePrefix("V"),
            hasUpdate = isNewerVersion(remote = tagName, local = currentVersionName),
            releaseTitle = title,
            releaseNotes = notes,
            apkDownloadUrl = effectiveApkUrl,
            releasePageUrl = htmlUrl,
            mirrorApkDownloadUrl = GithubMirrorRouter.primaryMirrorUrl(effectiveApkUrl),
            backupMirrorApkUrl = GithubMirrorRouter.backupMirrorUrl(effectiveApkUrl),
            sourceLabel = "GitHub API"
        )
    }

    private fun fetchText(
        urlStr: String,
        currentVersionName: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        accept: String = "application/json, text/plain, */*"
    ): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "ChisaKey/$currentVersionName")
            setRequestProperty("Accept", accept)
            setRequestProperty("Cache-Control", "no-cache")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) error("HTTP $code")
            return readTextBounded(conn.inputStream, MAX_RESPONSE_BYTES)
        } finally {
            conn.disconnect()
        }
    }

    internal fun isNewerVersion(remote: String, local: String): Boolean {
        val r = parseVersion(remote)
        val l = parseVersion(local)
        val coreLen = maxOf(r.numbers.size, l.numbers.size)
        for (i in 0 until coreLen) {
            val rv = r.numbers.getOrElse(i) { 0 }
            val lv = l.numbers.getOrElse(i) { 0 }
            if (rv != lv) return rv > lv
        }
        if (r.preRelease.isEmpty() && l.preRelease.isEmpty()) return false
        if (r.preRelease.isEmpty()) return true
        if (l.preRelease.isEmpty()) return false
        val tokenCount = maxOf(r.preRelease.size, l.preRelease.size)
        for (i in 0 until tokenCount) {
            val rt = r.preRelease.getOrNull(i) ?: return false
            val lt = l.preRelease.getOrNull(i) ?: return true
            val cmp = comparePreReleaseToken(rt, lt)
            if (cmp != 0) return cmp > 0
        }
        return false
    }

    private data class ParsedVersion(val numbers: List<Int>, val preRelease: List<String>)

    private fun parseVersion(raw: String): ParsedVersion {
        val clean = raw.trim().removePrefix("v").removePrefix("V").trim()
        val dash = clean.indexOf('-')
        val core = if (dash >= 0) clean.substring(0, dash) else clean
        val preRelease = if (dash >= 0) {
            clean.substring(dash + 1).split('.').map { it.trim() }.filter { it.isNotEmpty() }
        } else {
            emptyList()
        }
        return ParsedVersion(
            numbers = core.split('.').mapNotNull { it.trim().toIntOrNull() },
            preRelease = preRelease
        )
    }

    private fun comparePreReleaseToken(a: String, b: String): Int {
        val an = a.toIntOrNull()
        val bn = b.toIntOrNull()
        return when {
            an != null && bn != null -> an.compareTo(bn)
            an != null -> -1
            bn != null -> 1
            else -> a.compareTo(b)
        }
    }

    private fun readTextBounded(input: InputStream, maxBytes: Int): String {
        val buffer = ByteArray(16 * 1024)
        val out = ByteArrayOutputStream(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) throw IOException("检查更新响应超过 $maxBytes 字节上限，已中止读取")
            out.write(buffer, 0, read)
        }
        return out.toByteArray().toString(Charsets.UTF_8)
    }
}
