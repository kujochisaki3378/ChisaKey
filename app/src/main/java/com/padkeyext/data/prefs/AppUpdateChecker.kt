package com.padkeyext.data.prefs

import com.padkeyext.data.net.HttpTransport
import com.padkeyext.data.net.NetworkClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.URI
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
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
    val sourceLabel: String = "",
    val apkSha256: String = "",
    val versionCode: Int? = null
)

/**
 * Zero-extra-permission in-app update checker with proxy-free Mainland China CDN priority
 * and mandatory ECDSA P-256 (`SHA256withECDSA` / `ES256`) manifest signature verification:
 * 1. Fetches `docs/latest_version.json` via real-time proxy-free mirrors & jsDelivr `@latest`.
 *    Every candidate response MUST pass `SHA256withECDSA` signature verification against the
 *    pinned read-only public key AND strict HTTPS trusted-domain checks; unsigned or tampered
 *    responses are immediately rejected and fall back to the next mirror.
 * 2. Falls back to GitHub Releases API (`api.github.com`) if all signed static mirrors fail.
 * 3. Returns both direct GitHub APK URL and verified proxy-free mirror download URLs.
 */
class AppUpdateChecker(
    private val httpTransport: HttpTransport = NetworkClient.defaultTransport,
    private val mirrorRouter: GithubMirrorRouter = GithubMirrorRouter()
) {

    internal fun isTrustedMirrorUrl(urlStr: String): Boolean {
        val trimmed = urlStr.trim()
        if (trimmed.isEmpty()) return false
        if (isTrustedDirectGithubUrl(trimmed)) return true
        val customPrefix = mirrorRouter.getCustomMirrorPrefix()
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

    suspend fun checkLatestRelease(
        currentVersionName: String,
        publicKeySpkiB64: String = MANIFEST_PUBLIC_KEY_SPKI_B64
    ): Result<AppReleaseInfo> =
        withContext(Dispatchers.IO) {
            runCatching {
                var lastErr: Throwable? = null

                // Tier 1: real-time proxy-free mirrors + jsDelivr @latest (every candidate MUST pass ES256 signature verification)
                val manifestCandidates = mirrorRouter.buildFreshManifestCandidates(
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
                            sourceLabel = mirrorRouter.sourceLabelForUrl(url),
                            publicKeySpkiB64 = publicKeySpkiB64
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

    /**
     * Parses, cryptographically verifies (ECDSA P-256 `SHA256withECDSA`), and validates
     * a static update manifest (`docs/latest_version.json`).
     *
     * Throws [SecurityException] if the signature is missing, uses an unexpected algorithm,
     * the public key is unconfigured/invalid, or verification fails.
     * Throws [IllegalArgumentException] if URLs or metadata fields fail allowlist/schema checks.
     */
    internal fun parseStaticManifest(
        body: String,
        currentVersionName: String,
        sourceLabel: String = "",
        publicKeySpkiB64: String = MANIFEST_PUBLIC_KEY_SPKI_B64
    ): AppReleaseInfo {
        val obj = SimpleJson.parseObject(body)
            ?: throw IllegalArgumentException("更新清单 JSON 解析失败")
        verifyManifestSignature(obj, publicKeySpkiB64)

        val rawVer = (SimpleJson.optString(obj, "version").ifBlank { SimpleJson.optString(obj, "tag") })
            .trim().removePrefix("v").removePrefix("V")
        if (rawVer.isEmpty()) throw IllegalArgumentException("未读取到远程版本号")

        val parsedVersionCode = parseOptionalVersionCode(obj["version_code"])
        val rawSha256 = SimpleJson.optString(obj, "sha256").trim().lowercase(Locale.ROOT)
        if (rawSha256.isNotEmpty() && !SHA256_HEX_REGEX.matches(rawSha256)) {
            throw IllegalArgumentException("更新清单中的 sha256 格式非法")
        }

        val tag = SimpleJson.optString(obj, "tag").trim().ifBlank { "v$rawVer" }
        val title = SimpleJson.optString(obj, "title").trim().ifBlank { "ChisaKey v$rawVer" }
        val notes = SimpleJson.optString(obj, "notes").trim().ifBlank { "前往 Release 页面查看详细更新日志。" }
        val rawReleaseUrl = SimpleJson.optString(obj, "release_url").trim()
        if (rawReleaseUrl.isNotEmpty() && !isTrustedDirectGithubUrl(rawReleaseUrl)) {
            throw IllegalArgumentException("更新清单中的 release_url 不在可信域名白名单内")
        }
        val releaseUrl = rawReleaseUrl.ifBlank {
            if (!isSafePathSegment(tag)) {
                throw IllegalArgumentException("更新清单中的 tag 包含非法路径字符")
            }
            "https://github.com/$REPO_OWNER/$REPO_NAME/releases/tag/$tag"
        }
        val apkName = SimpleJson.optString(obj, "apk_name").trim()
        val rawApkUrl = SimpleJson.optString(obj, "apk_url").trim()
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
        val rawMirrorApk = SimpleJson.optString(obj, "mirror_apk_url").trim()
        if (rawMirrorApk.isNotEmpty() && !isTrustedMirrorUrl(rawMirrorApk)) {
            throw IllegalArgumentException("更新清单中的 mirror_apk_url 不在可信镜像域名白名单内")
        }
        val mirrorApk = rawMirrorApk.ifBlank { mirrorRouter.primaryMirrorUrl(directApkUrl) }
        val backupMirrorApk = mirrorRouter.backupMirrorUrl(directApkUrl)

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
            sourceLabel = sourceLabel,
            apkSha256 = rawSha256,
            versionCode = parsedVersionCode
        )
    }

    private fun parseOptionalVersionCode(raw: Any?): Int? {
        if (raw == null) return null
        val value = when (raw) {
            is Long -> raw
            is Int -> raw.toLong()
            is Short -> raw.toLong()
            is Byte -> raw.toLong()
            is String -> raw.trim().toLongOrNull()
                ?: throw IllegalArgumentException("更新清单中的 version_code 必须为正整数")
            else -> throw IllegalArgumentException("更新清单中的 version_code 类型非法")
        }
        if (value <= 0L || value > Int.MAX_VALUE.toLong()) {
            throw IllegalArgumentException("更新清单中的 version_code 超出合法正整数范围: $value")
        }
        return value.toInt()
    }

    /**
     * Produces the exact canonical UTF-8 JSON bytes signed by `scripts/sign_manifest.py`:
     * flat top-level scalar fields excluding `signature` & `sig_alg`, sorted by key name,
     * compact RFC 8259 JSON with no extra whitespace, exact integer encoding, and raw UTF-8.
     */
    internal fun canonicalManifestPayload(obj: Map<String, Any?>): ByteArray {
        val sb = StringBuilder(256)
        sb.append('{')
        var first = true
        for (key in obj.keys.sorted()) {
            if (key in EXCLUDED_SIG_KEYS) continue
            val value = obj[key]
            if (value is Map<*, *> || value is List<*>) continue
            if (value is Double || value is Float) {
                throw IllegalArgumentException("更新清单不支持浮点字段 '$key'")
            }
            if (!first) sb.append(',')
            first = false
            sb.append('"')
            SimpleJson.appendEscapedString(sb, key)
            sb.append("\":")
            when (value) {
                null -> sb.append("null")
                is String -> {
                    sb.append('"')
                    SimpleJson.appendEscapedString(sb, value)
                    sb.append('"')
                }
                is Long -> sb.append(value)
                is Int -> sb.append(value)
                is Short -> sb.append(value.toInt())
                is Byte -> sb.append(value.toInt())
                is Boolean -> sb.append(if (value) "true" else "false")
                else -> throw IllegalArgumentException("更新清单字段 '$key' 类型非法")
            }
        }
        sb.append('}')
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    internal fun verifyManifestSignature(
        obj: Map<String, Any?>,
        publicKeySpkiB64: String
    ) {
        val pubB64 = publicKeySpkiB64.trim()
        if (pubB64.isEmpty()) {
            throw SecurityException("未配置更新清单验签公钥，已拒绝未验签静态清单")
        }
        val sigAlg = SimpleJson.optString(obj, "sig_alg").trim()
        if (sigAlg != EXPECTED_SIG_ALG) {
            throw SecurityException("更新清单缺少或使用不支持的签名算法（sig_alg='$sigAlg'）")
        }
        val sigB64 = SimpleJson.optString(obj, "signature").trim()
        if (sigB64.isEmpty()) {
            throw SecurityException("更新清单缺少 ECDSA 签名（signature）")
        }
        val sigBytes = try {
            Base64.getDecoder().decode(sigB64)
        } catch (e: IllegalArgumentException) {
            throw SecurityException("更新清单签名 Base64 解码失败", e)
        }
        val pubKey = try {
            val spkiDer = Base64.getDecoder().decode(pubB64)
            KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(spkiDer))
        } catch (e: Exception) {
            throw SecurityException("更新清单验签公钥格式无效", e)
        }
        val payload = canonicalManifestPayload(obj)
        val valid = try {
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(pubKey)
                update(payload)
                verify(sigBytes)
            }
        } catch (e: Exception) {
            throw SecurityException("更新清单 ECDSA 验签过程异常", e)
        }
        if (!valid) {
            throw SecurityException("更新清单 ECDSA P-256 签名验证失败（内容已被篡改或公钥不匹配）")
        }
    }

    @Suppress("UNCHECKED_CAST")
    internal fun parseGithubReleaseApi(body: String, currentVersionName: String): AppReleaseInfo {
        val json = SimpleJson.parseObject(body) ?: error("GitHub Release API JSON 解析失败")
        val tagName = SimpleJson.optString(json, "tag_name").trim().removePrefix("v").removePrefix("V")
        if (tagName.isEmpty()) error("未读取到远程版本号")

        val rawHtmlUrl = SimpleJson.optString(json, "html_url").trim()
        val htmlUrl = if (rawHtmlUrl.isNotEmpty() && isTrustedDirectGithubUrl(rawHtmlUrl)) {
            rawHtmlUrl
        } else {
            FALLBACK_RELEASES_PAGE
        }
        val title = SimpleJson.optString(json, "name").ifBlank { "ChisaKey v$tagName" }
        val notes = SimpleJson.optString(json, "body").trim().ifBlank { "前往 GitHub Release 页面查看详细更新日志。" }

        var apkUrl = ""
        val assets = SimpleJson.optArray(json, "assets")
        if (assets != null) {
            for (item in assets) {
                val a = item as? Map<String, Any?> ?: continue
                val name = SimpleJson.optString(a, "name")
                if (name.endsWith(".apk", ignoreCase = true)) {
                    apkUrl = SimpleJson.optString(a, "browser_download_url").trim()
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
            mirrorApkDownloadUrl = mirrorRouter.primaryMirrorUrl(effectiveApkUrl),
            backupMirrorApkUrl = mirrorRouter.backupMirrorUrl(effectiveApkUrl),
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
        val resp = httpTransport.get(
            url = urlStr,
            headers = mapOf(
                "User-Agent" to "ChisaKey/$currentVersionName",
                "Accept" to accept,
                "Cache-Control" to "no-cache"
            ),
            maxBytes = MAX_RESPONSE_BYTES,
            connectTimeoutMs = connectTimeoutMs,
            readTimeoutMs = readTimeoutMs,
            requireHttps = true
        )
        if (!resp.isSuccessful) error("HTTP ${resp.code}")
        return resp.bodyAsText()
    }

    companion object {
        private const val REPO_OWNER = "kujochisaki3378"
        private const val REPO_NAME = "ChisaKey"
        private const val MANIFEST_PATH = "docs/latest_version.json"
        private const val LATEST_RELEASE_API = "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"
        private const val FALLBACK_RELEASES_PAGE = "https://github.com/$REPO_OWNER/$REPO_NAME/releases"
        private const val REPO_PATH_PREFIX = "/$REPO_OWNER/$REPO_NAME/"
        private const val MAX_RESPONSE_BYTES = 512 * 1024
        internal const val EXPECTED_SIG_ALG = "ES256"

        /**
         * Read-only X.509 SubjectPublicKeyInfo (SPKI) Base64 public key for verifying
         * `docs/latest_version.json` ECDSA P-256 (`SHA256withECDSA`) signatures.
         *
         * Generate a local key pair (private key stays strictly outside Git) via:
         *   `py scripts/sign_manifest.py --keygen <local_secret_dir>`
         * and paste the printed SPKI Base64 string here before cutting a production release.
         */
        internal const val MANIFEST_PUBLIC_KEY_SPKI_B64 =
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEXmiPvpuJksmUY2EvmqZnLagi1CeC8/lkSYBNqjv+uqkrzDZt6+x7uRcTUu9ofq4U7Mh1k0gdwMmLtfqmmSJjyA=="

        private val SHA256_HEX_REGEX = Regex("^[0-9a-fA-F]{64}$")
        private val EXCLUDED_SIG_KEYS = setOf("signature", "sig_alg")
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
    }
}
