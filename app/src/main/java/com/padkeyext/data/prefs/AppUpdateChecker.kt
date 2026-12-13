package com.padkeyext.data.prefs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

data class AppReleaseInfo(
    val latestVersion: String,
    val currentVersion: String,
    val hasUpdate: Boolean,
    val releaseTitle: String,
    val releaseNotes: String,
    val apkDownloadUrl: String,
    val releasePageUrl: String
)

/**
 * Zero-extra-permission in-app update checker (Scheme A):
 * queries GitHub Releases API for `kujochisaki3378/ChisaKey`, compares semantic versions,
 * displays changelog in-app, and hands off APK download to system browser / downloader.
 */
object AppUpdateChecker {

    private const val LATEST_RELEASE_API = "https://api.github.com/repos/kujochisaki3378/ChisaKey/releases/latest"
    private const val FALLBACK_RELEASES_PAGE = "https://github.com/kujochisaki3378/ChisaKey/releases"
    private const val MAX_RESPONSE_BYTES = 512 * 1024

    suspend fun checkLatestRelease(currentVersionName: String): Result<AppReleaseInfo> =
        withContext(Dispatchers.IO) {
            runCatching {
                val conn = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8_000
                    readTimeout = 10_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "ChisaKey/$currentVersionName")
                    setRequestProperty("Accept", "application/vnd.github+json")
                }
                val body = try {
                    val code = conn.responseCode
                    if (code !in 200..299) error("检查更新失败 (HTTP $code)")
                    readTextBounded(conn.inputStream, MAX_RESPONSE_BYTES)
                } finally {
                    conn.disconnect()
                }

                val json = JSONObject(body)
                val tagName = json.optString("tag_name").trim().removePrefix("v").removePrefix("V")
                if (tagName.isEmpty()) error("未读取到远程版本号")

                val htmlUrl = json.optString("html_url").ifBlank { FALLBACK_RELEASES_PAGE }
                val title = json.optString("name").ifBlank { "ChisaKey v$tagName" }
                val notes = json.optString("body").trim().ifBlank { "前往 GitHub Release 页面查看详细更新日志。" }

                var apkUrl = ""
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.optJSONObject(i) ?: continue
                        val name = a.optString("name")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = a.optString("browser_download_url")
                            break
                        }
                    }
                }

                AppReleaseInfo(
                    latestVersion = tagName,
                    currentVersion = currentVersionName.removePrefix("v").removePrefix("V"),
                    hasUpdate = isNewerVersion(remote = tagName, local = currentVersionName),
                    releaseTitle = title,
                    releaseNotes = notes,
                    apkDownloadUrl = apkUrl.ifBlank { htmlUrl },
                    releasePageUrl = htmlUrl
                )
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
        // Numeric cores are identical: a stable release outranks any pre-release of the same core,
        // so a stable local build is never "upgraded backward" to an older beta/rc remote build.
        if (r.preRelease.isEmpty() && l.preRelease.isEmpty()) return false
        if (r.preRelease.isEmpty()) return true
        if (l.preRelease.isEmpty()) return false
        // Both pre-release: compare dot-separated identifiers (numeric ones numerically,
        // textual ones lexicographically, giving rc > beta > alpha and beta.2 > beta.1).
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
