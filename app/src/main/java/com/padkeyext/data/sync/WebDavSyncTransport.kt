package com.padkeyext.data.sync

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.ParserConfigurationException

/**
 * Common WebDAV service presets for BYOS cloud sync.
 */
enum class WebDavPreset(
    val id: String,
    val displayName: String,
    val defaultBaseUrl: String
) {
    JIANGUOYUN("jianguoyun", "坚果云", "https://dav.jianguoyun.com/dav/"),
    NEXTCLOUD("nextcloud", "Nextcloud", ""),
    CUSTOM("custom", "自定义 WebDAV", "");

    companion object {
        fun fromId(raw: String?): WebDavPreset =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: CUSTOM
    }
}

/**
 * Connection parameters for [WebDavSyncTransport].
 * Overrides [toString] so credentials are never accidentally leaked into logs or crash reports.
 */
data class WebDavConfig(
    val baseUrl: String,
    val remoteDir: String = "ChisaKeySync",
    val username: String,
    val password: String
) {
    override fun toString(): String =
        "WebDavConfig(baseUrl='$baseUrl', remoteDir='$remoteDir', username='${username.take(2)}***', password='***')"
}

/**
 * OkHttp-based WebDAV implementation of [SyncTransport].
 *
 * Security & compatibility guarantees:
 * - All network I/O runs on [ioDispatcher] (defaults to [Dispatchers.IO]).
 * - Supports HTTPS as well as self-hosted LAN HTTP servers (e.g., Synology NAS, Alist).
 * - Rejects `..` path traversal segments and enforces a 16 MB read cap to prevent OOM.
 * - Uses hardened XXE-safe XML parsing compatible with `D:`, `d:`, and default `DAV:` namespaces.
 * - Never includes `Authorization` headers or plaintext passwords in logs or error messages.
 */
class WebDavSyncTransport(
    private val config: WebDavConfig,
    private val client: OkHttpClient = defaultHttpClient(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : SyncTransport {

    private val authHeader: String? =
        if (config.username.isNotBlank() || config.password.isNotEmpty()) {
            Credentials.basic(config.username, config.password, Charsets.UTF_8)
        } else {
            null
        }

    override suspend fun testConnection(): Result<Unit> = withContext(ioDispatcher) {
        val baseUrl = parseAndValidateBaseUrl(config.baseUrl).getOrElse { return@withContext Result.failure(it) }
        // Also validate remoteDir syntax early so invalid traversal paths fail fast.
        parseRelativeSegments(config.remoteDir, allowEmpty = true).getOrElse { return@withContext Result.failure(it) }

        val host = baseUrl.host
        val propfindReq = newRequestBuilder(baseUrl)
            .header("Depth", "0")
            .method("PROPFIND", PROPFIND_TEST_BODY.toRequestBody(MEDIA_TYPE_XML))
            .build()

        executeSafely(host) {
            client.newCall(propfindReq).execute().use { resp ->
                when (resp.code) {
                    in 200..299 -> Result.success(Unit)
                    405, 501 -> probeWithOptions(baseUrl, host)
                    else -> Result.failure(IOException(formatHttpError(resp.code, host, "连接 WebDAV 服务器失败")))
                }
            }
        }
    }

    private fun probeWithOptions(baseUrl: HttpUrl, host: String): Result<Unit> {
        val optionsReq = newRequestBuilder(baseUrl)
            .method("OPTIONS", null)
            .build()
        return client.newCall(optionsReq).execute().use { resp ->
            if (resp.code in 200..299) {
                Result.success(Unit)
            } else {
                Result.failure(IOException(formatHttpError(resp.code, host, "连接 WebDAV 服务器失败")))
            }
        }
    }

    override suspend fun ensureDirectory(relativeDir: String): Result<Unit> = withContext(ioDispatcher) {
        val baseUrl = parseAndValidateBaseUrl(config.baseUrl).getOrElse { return@withContext Result.failure(it) }
        val rootSegments = parseRelativeSegments(config.remoteDir, allowEmpty = true)
            .getOrElse { return@withContext Result.failure(it) }
        val relSegments = parseRelativeSegments(relativeDir, allowEmpty = true)
            .getOrElse { return@withContext Result.failure(it) }

        val allSegments = rootSegments + relSegments
        if (allSegments.isEmpty()) return@withContext Result.success(Unit)

        val host = baseUrl.host
        val cumulative = ArrayList<String>(allSegments.size)
        for (segment in allSegments) {
            cumulative.add(segment)
            val dirUrl = buildTargetUrl(baseUrl, cumulative, trailingSlash = false)
            val mkcolReq = newRequestBuilder(dirUrl)
                .method("MKCOL", EMPTY_BODY)
                .build()
            val stepResult = executeSafely(host) {
                client.newCall(mkcolReq).execute().use { resp ->
                    when (resp.code) {
                        200, 201, 204, 301, 405 -> Result.success(Unit)
                        else -> Result.failure(
                            IOException(formatHttpError(resp.code, host, "创建云端目录失败"))
                        )
                    }
                }
            }
            if (stepResult.isFailure) return@withContext stepResult
        }
        Result.success(Unit)
    }

    override suspend fun listFiles(relativeDir: String): Result<List<SyncRemoteFile>> = withContext(ioDispatcher) {
        val baseUrl = parseAndValidateBaseUrl(config.baseUrl).getOrElse { return@withContext Result.failure(it) }
        val rootSegments = parseRelativeSegments(config.remoteDir, allowEmpty = true)
            .getOrElse { return@withContext Result.failure(it) }
        val relSegments = parseRelativeSegments(relativeDir, allowEmpty = true)
            .getOrElse { return@withContext Result.failure(it) }

        val dirSegments = rootSegments + relSegments
        val targetUrl = buildTargetUrl(baseUrl, dirSegments, trailingSlash = true)
        val host = baseUrl.host
        val req = newRequestBuilder(targetUrl)
            .header("Depth", "1")
            .method("PROPFIND", PROPFIND_LIST_BODY.toRequestBody(MEDIA_TYPE_XML))
            .build()

        executeSafely(host) {
            client.newCall(req).execute().use { resp ->
                when (resp.code) {
                    404 -> Result.success(emptyList())
                    200, 207 -> {
                        val xmlBytes = readBoundedBytes(resp.body, MAX_XML_BYTES)
                            .getOrElse { return@use Result.failure(it) }
                        val targetDecodedPath = decodePercentUtf8(targetUrl.encodedPath).trimEnd('/')
                        val relPrefix = relSegments.joinToString("/")
                        parsePropfindXml(xmlBytes, targetDecodedPath, relPrefix)
                    }
                    else -> Result.failure(IOException(formatHttpError(resp.code, host, "列举云端目录失败")))
                }
            }
        }
    }

    override suspend fun getFile(relativePath: String): Result<ByteArray?> = withContext(ioDispatcher) {
        val baseUrl = parseAndValidateBaseUrl(config.baseUrl).getOrElse { return@withContext Result.failure(it) }
        val rootSegments = parseRelativeSegments(config.remoteDir, allowEmpty = true)
            .getOrElse { return@withContext Result.failure(it) }
        val fileSegments = parseRelativeSegments(relativePath, allowEmpty = false)
            .getOrElse { return@withContext Result.failure(it) }

        val targetUrl = buildTargetUrl(baseUrl, rootSegments + fileSegments, trailingSlash = false)
        val host = baseUrl.host
        val req = newRequestBuilder(targetUrl).get().build()

        executeSafely(host) {
            client.newCall(req).execute().use { resp ->
                when (resp.code) {
                    404 -> Result.success(null)
                    200 -> readBoundedBytes(resp.body, MAX_FILE_BYTES)
                    else -> Result.failure(IOException(formatHttpError(resp.code, host, "下载云端文件失败")))
                }
            }
        }
    }

    override suspend fun putFile(relativePath: String, bytes: ByteArray): Result<Unit> = withContext(ioDispatcher) {
        val baseUrl = parseAndValidateBaseUrl(config.baseUrl).getOrElse { return@withContext Result.failure(it) }
        val rootSegments = parseRelativeSegments(config.remoteDir, allowEmpty = true)
            .getOrElse { return@withContext Result.failure(it) }
        val fileSegments = parseRelativeSegments(relativePath, allowEmpty = false)
            .getOrElse { return@withContext Result.failure(it) }

        val targetUrl = buildTargetUrl(baseUrl, rootSegments + fileSegments, trailingSlash = false)
        val host = baseUrl.host

        val firstAttempt = executePut(targetUrl, bytes, host)
        if (firstAttempt.isSuccess) return@withContext Result.success(Unit)

        val err = firstAttempt.exceptionOrNull()
        if (err is PutConflictException) {
            val parentRelDir = if (fileSegments.size > 1) {
                fileSegments.dropLast(1).joinToString("/")
            } else {
                ""
            }
            val ensureRes = ensureDirectory(parentRelDir)
            if (ensureRes.isFailure) return@withContext ensureRes
            return@withContext executePut(targetUrl, bytes, host).fold(
                onSuccess = { Result.success(Unit) },
                onFailure = { retryErr ->
                    val cleanErr = if (retryErr is PutConflictException) {
                        IOException(formatHttpError(409, host, "上传云端文件失败（父目录冲突）"))
                    } else {
                        retryErr
                    }
                    Result.failure(cleanErr)
                }
            )
        }
        firstAttempt
    }

    private fun executePut(targetUrl: HttpUrl, bytes: ByteArray, host: String): Result<Unit> {
        val req = newRequestBuilder(targetUrl)
            .put(bytes.toRequestBody(MEDIA_TYPE_OCTET_STREAM))
            .build()
        return executeSafely(host) {
            client.newCall(req).execute().use { resp ->
                when (resp.code) {
                    200, 201, 204 -> Result.success(Unit)
                    409 -> Result.failure(PutConflictException())
                    else -> Result.failure(IOException(formatHttpError(resp.code, host, "上传云端文件失败")))
                }
            }
        }
    }

    private fun newRequestBuilder(url: HttpUrl): Request.Builder {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
        if (authHeader != null) {
            builder.header("Authorization", authHeader)
        }
        return builder
    }

    private inline fun <T> executeSafely(host: String, block: () -> Result<T>): Result<T> {
        return try {
            block()
        } catch (e: SocketTimeoutException) {
            Result.failure(IOException("连接 WebDAV 超时，请检查网络或服务器响应速度", e))
        } catch (e: UnknownHostException) {
            Result.failure(IOException("无法解析服务器域名（$host），请检查 WebDAV 地址或网络连接", e))
        } catch (e: SSLException) {
            Result.failure(IOException("TLS/SSL 安全连接失败，请检查服务器证书或 HTTPS 配置", e))
        } catch (e: ConnectException) {
            Result.failure(IOException("无法连接到服务器（$host），请确认地址与端口可达", e))
        } catch (e: IOException) {
            Result.failure(IOException("WebDAV 网络通信失败：${sanitizeExceptionMessage(e.message)}", e))
        }
    }

    private fun sanitizeExceptionMessage(raw: String?): String {
        val msg = raw?.trim().orEmpty()
        if (msg.isEmpty()) return "未知网络错误"
        if (config.password.isNotEmpty() && msg.contains(config.password)) {
            return "网络请求异常（详情已脱敏）"
        }
        if (msg.contains("Authorization", ignoreCase = true) || msg.contains("Basic ", ignoreCase = true)) {
            return "网络请求异常（认证信息已脱敏）"
        }
        return msg.take(180)
    }

    private fun readBoundedBytes(body: okhttp3.ResponseBody?, maxBytes: Long): Result<ByteArray> {
        if (body == null) return Result.success(ByteArray(0))
        val declaredLen = body.contentLength()
        if (declaredLen > maxBytes) {
            return Result.failure(
                IOException("云端文件体积超过安全上限（${maxBytes / (1024 * 1024)} MB），已拒绝加载")
            )
        }
        val initialCap = if (declaredLen in 1..262_144L) declaredLen.toInt() else 4096
        val out = ByteArrayOutputStream(initialCap)
        val buffer = ByteArray(8192)
        var total = 0L
        body.byteStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > maxBytes) {
                    return Result.failure(
                        IOException("云端文件体积超过安全上限（${maxBytes / (1024 * 1024)} MB），已拒绝加载")
                    )
                }
                out.write(buffer, 0, read)
            }
        }
        return Result.success(out.toByteArray())
    }

    private class PutConflictException : IOException("HTTP 409 Conflict")

    companion object {
        const val MAX_FILE_BYTES: Long = 16L * 1024L * 1024L
        private const val MAX_XML_BYTES: Long = 4L * 1024L * 1024L
        private const val USER_AGENT = "ChisaKey-WebDAV/1.0"

        private val MEDIA_TYPE_XML = "application/xml; charset=utf-8".toMediaType()
        private val MEDIA_TYPE_OCTET_STREAM = "application/octet-stream".toMediaType()
        private val EMPTY_BODY: RequestBody = ByteArray(0).toRequestBody(null)

        private const val PROPFIND_TEST_BODY =
            """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>"""

        private const val PROPFIND_LIST_BODY =
            """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/><d:getcontentlength/><d:getlastmodified/><d:getetag/></d:prop></d:propfind>"""

        fun defaultHttpClient(): OkHttpClient =
            com.padkeyext.data.net.NetworkClient.sharedClient.newBuilder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .callTimeout(30, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()

        internal fun parseAndValidateBaseUrl(rawBaseUrl: String): Result<HttpUrl> {
            val trimmed = rawBaseUrl.trim()
            if (trimmed.isEmpty()) {
                return Result.failure(IllegalArgumentException("WebDAV 服务器地址不能为空"))
            }
            if (trimmed.any { it == '\r' || it == '\n' || it == '\u0000' }) {
                return Result.failure(IllegalArgumentException("WebDAV 服务器地址包含非法控制字符"))
            }
            val parsed = trimmed.toHttpUrlOrNull()
                ?: return Result.failure(IllegalArgumentException("WebDAV 服务器地址格式无效，请以 https:// 或 http:// 开头"))
            if (parsed.scheme != "https" && parsed.scheme != "http") {
                return Result.failure(IllegalArgumentException("仅支持 https:// 或局域网 http:// WebDAV 地址"))
            }
            if (parsed.encodedUsername.isNotEmpty() || parsed.encodedPassword.isNotEmpty()) {
                return Result.failure(IllegalArgumentException("请勿在服务器地址中嵌入账号或密码，请使用独立输入框填写"))
            }
            if (containsTraversalSegment(trimmed)) {
                return Result.failure(IllegalArgumentException("WebDAV 地址不允许包含相对路径穿越（..）"))
            }
            // Strip redundant trailing slashes and any query/fragment.
            val cleanSegments = parsed.pathSegments.filter { it.isNotEmpty() }
            for (seg in cleanSegments) {
                if (seg == "." || seg == "..") {
                    return Result.failure(IllegalArgumentException("WebDAV 地址不允许包含相对路径穿越（..）"))
                }
            }
            val builder = HttpUrl.Builder()
                .scheme(parsed.scheme)
                .host(parsed.host)
                .port(parsed.port)
            for (seg in cleanSegments) {
                builder.addPathSegment(seg)
            }
            return Result.success(builder.build())
        }

        internal fun parseRelativeSegments(rawPath: String, allowEmpty: Boolean): Result<List<String>> {
            if (rawPath.any { it == '\r' || it == '\n' || it == '\u0000' }) {
                return Result.failure(IllegalArgumentException("云端路径包含非法控制字符"))
            }
            val normalized = rawPath.replace('\\', '/').trim().trim('/')
            if (normalized.isEmpty()) {
                return if (allowEmpty) {
                    Result.success(emptyList())
                } else {
                    Result.failure(IllegalArgumentException("云端文件路径不能为空"))
                }
            }
            val parts = normalized.split('/')
            val out = ArrayList<String>(parts.size)
            for (part in parts) {
                if (part.isEmpty()) continue
                val decodedCheck = decodePercentUtf8(part)
                if (part == "." || part == ".." || decodedCheck == "." || decodedCheck == ".." ||
                    decodedCheck.contains('/') || decodedCheck.contains('\\')
                ) {
                    return Result.failure(IllegalArgumentException("云端路径非法：不允许包含路径穿越片段"))
                }
                out.add(part)
            }
            if (out.isEmpty() && !allowEmpty) {
                return Result.failure(IllegalArgumentException("云端文件路径不能为空"))
            }
            return Result.success(out)
        }

        private fun containsTraversalSegment(rawUrl: String): Boolean {
            val afterScheme = rawUrl.substringAfter("://", missingDelimiterValue = rawUrl)
            val pathPart = afterScheme.substringAfter('/', missingDelimiterValue = "")
                .substringBefore('?')
                .substringBefore('#')
            if (pathPart.isEmpty()) return false
            return pathPart.split('/').any { seg ->
                val decoded = decodePercentUtf8(seg)
                seg == ".." || decoded == ".."
            }
        }

        private fun buildTargetUrl(baseUrl: HttpUrl, extraSegments: List<String>, trailingSlash: Boolean): HttpUrl {
            val builder = baseUrl.newBuilder()
            for (seg in extraSegments) {
                builder.addPathSegment(seg)
            }
            if (trailingSlash) {
                builder.addPathSegment("")
            }
            return builder.build()
        }

        internal fun formatHttpError(code: Int, host: String, actionLabel: String): String {
            val isJianguoyun = host.lowercase(Locale.ROOT).contains("jianguoyun.com")
            return when (code) {
                401, 403 -> if (isJianguoyun) {
                    "认证失败（HTTP $code）：请在坚果云客户端（手机或电脑 App）登录后进入『设置 → 第三方应用管理』生成应用密码，填入 ChisaKey 即可（生成并填完后无需常驻坚果云客户端，甚至可卸载），请勿填账号登录密码"
                } else {
                    "认证或权限失败（HTTP $code）：请检查 WebDAV 用户名、密码与目录读写权限"
                }
                404 -> "$actionLabel（HTTP 404）：远端路径不存在，请检查 WebDAV 服务器地址是否正确"
                409 -> "$actionLabel（HTTP 409）：远端目录状态冲突或父目录尚未创建"
                429 -> "$actionLabel（HTTP 429）：请求过于频繁，已被网盘限流，请稍后再试"
                503 -> "$actionLabel（HTTP 503）：WebDAV 服务暂时不可用，请稍后重试"
                in 500..599 -> "$actionLabel（HTTP $code）：服务器内部错误，请稍后重试"
                else -> "$actionLabel（HTTP $code）"
            }
        }

        internal fun parsePropfindXml(
            xmlBytes: ByteArray,
            targetDirDecodedPath: String,
            relativeDirPrefix: String
        ): Result<List<SyncRemoteFile>> {
            if (xmlBytes.isEmpty()) return Result.success(emptyList())
            val rawCheck = xmlBytes.toString(Charsets.UTF_8)
            if (rawCheck.contains("<!DOCTYPE", ignoreCase = true) ||
                rawCheck.contains("<!ENTITY", ignoreCase = true)
            ) {
                return Result.failure(IOException("云端返回的 XML 包含不安全的 DOCTYPE/ENTITY 声明，已拒绝解析"))
            }

            val doc = try {
                val factory = createSecureDocumentBuilderFactory()
                val builder = factory.newDocumentBuilder()
                // Neutralize any entity resolver fallback on older parsers.
                builder.setEntityResolver { _, _ ->
                    throw IOException("External XML entity resolution is forbidden")
                }
                builder.parse(ByteArrayInputStream(xmlBytes))
            } catch (e: Exception) {
                return Result.failure(IOException("解析 WebDAV 目录响应 XML 失败", e))
            }

            val root = doc.documentElement ?: return Result.success(emptyList())
            val responses = findDescendantElements(root, "response")
            val normalizedTarget = targetDirDecodedPath.trimEnd('/')
            val out = ArrayList<SyncRemoteFile>(responses.size)
            val seenPaths = HashSet<String>()

            for (respEl in responses) {
                val hrefRaw = firstDirectChildElement(respEl, "href")?.textContent?.trim().orEmpty()
                if (hrefRaw.isEmpty()) continue

                val propEl = selectActivePropElement(respEl)
                val resourceTypeEl = propEl?.let { firstDirectChildElement(it, "resourcetype") }
                if (resourceTypeEl != null && firstDirectChildElement(resourceTypeEl, "collection") != null) {
                    continue
                }

                val hrefPathRaw = extractPathFromHref(hrefRaw)
                if (hrefPathRaw.endsWith("/")) continue

                val hrefDecoded = decodePercentUtf8(hrefPathRaw).trimEnd('/')
                if (hrefDecoded.isEmpty() || hrefDecoded == normalizedTarget) continue

                val fileName = if (normalizedTarget.isNotEmpty() && hrefDecoded.startsWith("$normalizedTarget/")) {
                    hrefDecoded.removePrefix("$normalizedTarget/")
                } else {
                    hrefDecoded.substringAfterLast('/')
                }
                if (fileName.isEmpty() || '/' in fileName || fileName == "." || fileName == "..") {
                    continue
                }

                val relPath = if (relativeDirPrefix.isEmpty()) fileName else "$relativeDirPrefix/$fileName"
                if (!seenPaths.add(relPath)) continue

                val sizeBytes = propEl
                    ?.let { firstDirectChildElement(it, "getcontentlength")?.textContent?.trim() }
                    ?.toLongOrNull()
                    ?.coerceAtLeast(0L)
                    ?: 0L
                val lastModRaw = propEl
                    ?.let { firstDirectChildElement(it, "getlastmodified")?.textContent?.trim() }
                    .orEmpty()
                val lastModMs = parseHttpDateMs(lastModRaw)
                val etag = propEl
                    ?.let { firstDirectChildElement(it, "getetag")?.textContent?.trim() }
                    ?.takeIf { it.isNotEmpty() }

                out.add(
                    SyncRemoteFile(
                        path = relPath,
                        sizeBytes = sizeBytes,
                        lastModifiedMs = lastModMs,
                        etag = etag
                    )
                )
            }
            return Result.success(out)
        }

        private fun createSecureDocumentBuilderFactory(): DocumentBuilderFactory {
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = true
            factory.isExpandEntityReferences = false
            runCatching { factory.isXIncludeAware = false }
            val features = listOf(
                XMLConstants.FEATURE_SECURE_PROCESSING to true,
                "http://apache.org/xml/features/disallow-doctype-decl" to true,
                "http://xml.org/sax/features/external-general-entities" to false,
                "http://xml.org/sax/features/external-parameter-entities" to false,
                "http://apache.org/xml/features/nonvalidating/load-external-dtd" to false
            )
            for ((feature, value) in features) {
                try {
                    factory.setFeature(feature, value)
                } catch (_: ParserConfigurationException) {
                    // Android Expat DOM omits some Xerces-only flags; DOCTYPE/ENTITY pre-check + EntityResolver still enforce protection.
                } catch (_: UnsupportedOperationException) {
                }
            }
            return factory
        }

        private fun selectActivePropElement(responseEl: Element): Element? {
            val propstats = directChildElements(responseEl, "propstat")
            var fallback: Element? = null
            for (ps in propstats) {
                val prop = firstDirectChildElement(ps, "prop") ?: continue
                val statusText = firstDirectChildElement(ps, "status")?.textContent?.trim().orEmpty()
                if (statusText.isEmpty() || statusText.contains(" 200 ") || statusText.endsWith(" 200")) {
                    return prop
                }
                if (fallback == null) fallback = prop
            }
            return fallback
        }

        private fun localNameLower(node: Node): String {
            val local = node.localName
            val name = if (!local.isNullOrEmpty()) local else node.nodeName.substringAfter(':')
            return name.lowercase(Locale.ROOT)
        }

        private fun directChildElements(parent: Element, localLower: String): List<Element> {
            val list = ArrayList<Element>()
            val children = parent.childNodes
            for (i in 0 until children.length) {
                val child = children.item(i)
                if (child.nodeType == Node.ELEMENT_NODE && localNameLower(child) == localLower) {
                    list.add(child as Element)
                }
            }
            return list
        }

        private fun firstDirectChildElement(parent: Element, localLower: String): Element? {
            val children = parent.childNodes
            for (i in 0 until children.length) {
                val child = children.item(i)
                if (child.nodeType == Node.ELEMENT_NODE && localNameLower(child) == localLower) {
                    return child as Element
                }
            }
            return null
        }

        private fun findDescendantElements(root: Element, localLower: String): List<Element> {
            val result = ArrayList<Element>()
            val stack = ArrayDeque<Element>()
            stack.add(root)
            while (stack.isNotEmpty()) {
                val cur = stack.removeFirst()
                val children = cur.childNodes
                for (i in 0 until children.length) {
                    val child = children.item(i)
                    if (child.nodeType == Node.ELEMENT_NODE) {
                        val el = child as Element
                        if (localNameLower(el) == localLower) {
                            result.add(el)
                        } else {
                            stack.addLast(el)
                        }
                    }
                }
            }
            return result
        }

        private fun extractPathFromHref(href: String): String {
            val withoutFrag = href.substringBefore('#').substringBefore('?')
            val schemeIdx = withoutFrag.indexOf("://")
            return if (schemeIdx >= 0) {
                val slashIdx = withoutFrag.indexOf('/', startIndex = schemeIdx + 3)
                if (slashIdx >= 0) withoutFrag.substring(slashIdx) else "/"
            } else {
                withoutFrag
            }
        }

        /**
         * RFC 3986 percent-decoding for URI paths (preserves literal `+` instead of converting to space).
         */
        internal fun decodePercentUtf8(raw: String): String {
            if ('%' !in raw) return raw
            val out = ByteArrayOutputStream(raw.length)
            var i = 0
            while (i < raw.length) {
                val ch = raw[i]
                if (ch == '%' && i + 2 < raw.length) {
                    val hi = Character.digit(raw[i + 1], 16)
                    val lo = Character.digit(raw[i + 2], 16)
                    if (hi >= 0 && lo >= 0) {
                        out.write((hi shl 4) or lo)
                        i += 3
                        continue
                    }
                }
                val bytes = ch.toString().toByteArray(Charsets.UTF_8)
                out.write(bytes)
                i++
            }
            return out.toString(Charsets.UTF_8.name())
        }

        internal fun parseHttpDateMs(raw: String): Long {
            if (raw.isEmpty()) return 0L
            // Try ISO-8601 first (some self-hosted WebDAV implementations emit ISO timestamps)
            runCatching { return Instant.parse(raw).toEpochMilli().coerceAtLeast(0L) }
            runCatching { return ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli().coerceAtLeast(0L) }
            val patterns = arrayOf(
                "EEE, dd MMM yyyy HH:mm:ss zzz",
                "EEEE, dd-MMM-yy HH:mm:ss zzz",
                "EEE MMM d HH:mm:ss yyyy"
            )
            for (pattern in patterns) {
                val fmt = SimpleDateFormat(pattern, Locale.US).apply {
                    isLenient = false
                    timeZone = TimeZone.getTimeZone("GMT")
                }
                val pos = ParsePosition(0)
                val parsed = fmt.parse(raw, pos)
                if (parsed != null && pos.index > 0) {
                    return parsed.time.coerceAtLeast(0L)
                }
            }
            return 0L
        }
    }
}
