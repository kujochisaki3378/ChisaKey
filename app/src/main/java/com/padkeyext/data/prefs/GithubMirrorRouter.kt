package com.padkeyext.data.prefs

import android.content.Context
import java.io.File
import java.net.URI
import java.util.Locale

/**
 * Unified proxy-free China mirror & CDN router for GitHub releases, raw repo files, and update metadata.
 *
 * Mirror priority is grounded in live proxy-free Mainland China HTTP 206 / 200 probes:
 * - Static repo files (JSON / TSV / `.dict.yaml`): `gcore.jsdelivr.net` -> `cdn.jsdelivr.net` ->
 *   `fastly.jsdelivr.net` -> `gh-proxy.org` -> `edgeone.gh-proxy.org` -> `raw.githubusercontent.com`
 * - Release binaries (`.ckbf` / `.apk`, HTTP `Range` resumable): `gh-proxy.org` ->
 *   `edgeone.gh-proxy.org` -> `gh-proxy.com` -> `ghproxy.net` -> direct `github.com`
 *
 * Also supports an optional user-configured custom mirror prefix (e.g. a private Cloudflare Worker)
 * persisted in `filesDir/network/custom_mirror.txt` without touching `PadKeySettings` schema.
 */
class GithubMirrorRouter(
    initialCustomMirrorPrefix: String = "",
    private val mirrorFileProvider: (() -> File)? = null
) {

    @Volatile
    private var customMirrorPrefix: String = normalizeMirrorPrefix(initialCustomMirrorPrefix)

    fun init(context: Context) {
        val file = mirrorFile(context)
        customMirrorPrefix = if (file.isFile) {
            runCatching { normalizeMirrorPrefix(file.readText(Charsets.UTF_8)) }.getOrDefault("")
        } else {
            ""
        }
    }

    fun getCustomMirrorPrefix(): String = customMirrorPrefix

    fun setCustomMirrorPrefix(rawPrefix: String) {
        val normalized = normalizeMirrorPrefix(rawPrefix)
        customMirrorPrefix = normalized
        mirrorFileProvider?.invoke()?.let { persistMirrorPrefix(it, normalized) }
    }

    fun setCustomMirrorPrefix(context: Context, rawPrefix: String) {
        val normalized = normalizeMirrorPrefix(rawPrefix)
        customMirrorPrefix = normalized
        persistMirrorPrefix(mirrorFile(context), normalized)
    }

    private fun persistMirrorPrefix(file: File, normalized: String) {
        runCatching {
            if (normalized.isEmpty()) {
                file.delete()
            } else {
                file.parentFile?.mkdirs()
                file.writeText(normalized, Charsets.UTF_8)
            }
        }
    }

    private fun mirrorFile(context: Context): File =
        File(File(context.applicationContext.filesDir, DIR_NAME), CUSTOM_MIRROR_FILE)

    /**
     * Builds ordered proxy-free candidates for a time-sensitive manifest (such as
     * `docs/latest_version.json`) where jsDelivr's `@main` branch-ref cache (up to 12h) would delay
     * update notifications. Prioritizes real-time proxy-free raw mirrors first, then jsDelivr
     * `@latest` (which resolves the latest SemVer Git tag immediately).
     */
    fun buildFreshManifestCandidates(
        owner: String,
        repo: String,
        branch: String,
        path: String
    ): List<String> {
        val cleanPath = path.trimStart('/')
        val rawUrl = "$RAW_GITHUB_PREFIX$owner/$repo/$branch/$cleanPath"
        val out = ArrayList<String>(8)
        val custom = customMirrorPrefix
        if (custom.isNotEmpty()) {
            out.add("$custom$rawUrl")
        }
        out.add("https://gh-proxy.org/$rawUrl")
        out.add("https://edgeone.gh-proxy.org/$rawUrl")
        for (host in JSDELIVR_HOSTS) {
            out.add("$host/gh/$owner/$repo@latest/$cleanPath")
        }
        out.add(rawUrl)
        return out.distinct()
    }

    /**
     * Builds ordered proxy-free candidates for a file hosted in a GitHub repository.
     */
    fun buildRawFileCandidates(
        owner: String,
        repo: String,
        branch: String,
        path: String
    ): List<String> {
        val cleanPath = path.trimStart('/')
        val rawUrl = "$RAW_GITHUB_PREFIX$owner/$repo/$branch/$cleanPath"
        val out = ArrayList<String>(8)
        val custom = customMirrorPrefix
        if (custom.isNotEmpty()) {
            out.add("$custom$rawUrl")
        }
        for (host in JSDELIVR_HOSTS) {
            out.add("$host/gh/$owner/$repo@$branch/$cleanPath")
        }
        out.add("https://gh-proxy.org/$rawUrl")
        out.add("https://edgeone.gh-proxy.org/$rawUrl")
        out.add(rawUrl)
        return out.distinct()
    }

    /**
     * Builds ordered proxy-free candidates for either a `raw.githubusercontent.com` URL or a
     * `github.com` release download URL.
     */
    fun buildUrlCandidates(urlStr: String): List<String> {
        if (urlStr.startsWith(RAW_GITHUB_PREFIX)) {
            val rest = urlStr.removePrefix(RAW_GITHUB_PREFIX)
            val segs = rest.split('/', limit = 4)
            if (segs.size == 4) {
                return buildRawFileCandidates(segs[0], segs[1], segs[2], segs[3])
            }
        }
        return buildReleaseCandidates(urlStr)
    }

    /**
     * Builds ordered proxy-free HTTP `Range`-capable candidates for GitHub Release assets
     * (`.ckbf` models, `.apk` installers, release dicts).
     */
    fun buildReleaseCandidates(githubUrl: String): List<String> {
        val out = ArrayList<String>(6)
        val isGithub = githubUrl.startsWith(GITHUB_PREFIX) || githubUrl.startsWith(RAW_GITHUB_PREFIX)
        if (isGithub) {
            val custom = customMirrorPrefix
            if (custom.isNotEmpty()) {
                out.add("$custom$githubUrl")
            }
            for (prefix in RELEASE_MIRROR_PREFIXES) {
                out.add("$prefix$githubUrl")
            }
        }
        out.add(githubUrl)
        return out.distinct()
    }

    /**
     * Primary proxy-free mirror URL for one-tap browser/system APK download.
     */
    fun primaryMirrorUrl(githubUrl: String): String {
        if (!githubUrl.startsWith(GITHUB_PREFIX) && !githubUrl.startsWith(RAW_GITHUB_PREFIX)) {
            return githubUrl
        }
        val custom = customMirrorPrefix
        if (custom.isNotEmpty()) return "$custom$githubUrl"
        return "${RELEASE_MIRROR_PREFIXES.first()}$githubUrl"
    }

    /**
     * Secondary proxy-free mirror URL (Tencent EdgeOne) as one-tap fallback for APK download.
     */
    fun backupMirrorUrl(githubUrl: String): String {
        if (!githubUrl.startsWith(GITHUB_PREFIX) && !githubUrl.startsWith(RAW_GITHUB_PREFIX)) {
            return githubUrl
        }
        return "${RELEASE_MIRROR_PREFIXES.getOrElse(1) { RELEASE_MIRROR_PREFIXES.first() }}$githubUrl"
    }

    fun sourceLabelForUrl(urlStr: String): String {
        val custom = customMirrorPrefix
        if (custom.isNotEmpty() && urlStr.startsWith(custom)) return "自定义镜像源"
        return when {
            urlStr.contains("gcore.jsdelivr.net") -> "国内 CDN (Gcore)"
            urlStr.contains("cdn.jsdelivr.net") -> "国内 CDN (jsDelivr)"
            urlStr.contains("fastly.jsdelivr.net") -> "国内 CDN (Fastly)"
            urlStr.contains("edgeone.gh-proxy.org") -> "国内镜像 (EdgeOne)"
            urlStr.contains("gh-proxy.org") -> "国内镜像 (gh-proxy.org)"
            urlStr.contains("gh-proxy.com") -> "国内镜像 (gh-proxy.com)"
            urlStr.contains("ghproxy.net") -> "国内镜像 (ghproxy.net)"
            urlStr.contains("api.github.com") -> "GitHub API"
            else -> "GitHub 直连"
        }
    }

    companion object {
        private const val DIR_NAME = "network"
        private const val CUSTOM_MIRROR_FILE = "custom_mirror.txt"
        private const val RAW_GITHUB_PREFIX = "https://raw.githubusercontent.com/"
        private const val GITHUB_PREFIX = "https://github.com/"

        internal val JSDELIVR_HOSTS: List<String> = listOf(
            "https://gcore.jsdelivr.net",
            "https://cdn.jsdelivr.net",
            "https://fastly.jsdelivr.net"
        )

        internal val RELEASE_MIRROR_PREFIXES: List<String> = listOf(
            "https://gh-proxy.org/",
            "https://edgeone.gh-proxy.org/",
            "https://gh-proxy.com/",
            "https://ghproxy.net/"
        )

        /**
         * Normalizes a user-supplied custom mirror prefix and strictly enforces HTTPS-only transport.
         * Any explicit non-HTTPS scheme (`http://`, `ftp://`, `javascript:`, etc.), embedded userinfo,
         * non-standard port, whitespace, or invalid host is rejected (returns `""`).
         */
        internal fun normalizeMirrorPrefix(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            if (trimmed.any { it.isWhitespace() || it.code < 0x20 }) return ""
            val withScheme = when {
                trimmed.startsWith("https://", ignoreCase = true) -> "https://" + trimmed.substring(8)
                "://" in trimmed -> return ""
                // Also reject scheme-like prefixes without `//` such as `javascript:...` or `http:...`
                trimmed.substringBefore('/').contains(':') -> return ""
                else -> "https://$trimmed"
            }
            val uri = runCatching { URI(withScheme) }.getOrNull() ?: return ""
            if (!uri.scheme.equals("https", ignoreCase = true)) return ""
            if (uri.userInfo != null) return ""
            if (uri.port != -1 && uri.port != 443) return ""
            val host = uri.host?.lowercase(Locale.ROOT) ?: return ""
            if (host.isEmpty() || '.' !in host) return ""
            if (uri.rawQuery != null || uri.rawFragment != null) return ""
            val path = uri.rawPath.orEmpty()
            val normalizedPath = when {
                path.isEmpty() -> "/"
                path.endsWith("/") -> path
                else -> "$path/"
            }
            return "https://$host$normalizedPath"
        }
    }
}
