package com.padkeyext.data.prefs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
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
                    BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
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
        val rParts = parseVersionNumbers(remote)
        val lParts = parseVersionNumbers(local)
        val maxLen = maxOf(rParts.size, lParts.size)
        for (i in 0 until maxLen) {
            val rv = rParts.getOrElse(i) { 0 }
            val lv = lParts.getOrElse(i) { 0 }
            if (rv != lv) return rv > lv
        }
        return false
    }

    private fun parseVersionNumbers(raw: String): List<Int> =
        raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .split('.')
            .mapNotNull { it.toIntOrNull() }
}
