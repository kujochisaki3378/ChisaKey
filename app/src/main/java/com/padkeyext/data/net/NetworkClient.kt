package com.padkeyext.data.net

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit

/**
 * Production [HttpTransport] backed by a single shared [OkHttpClient] connection pool.
 *
 * Security & resource guarantees:
 * - Uniform default `User-Agent` (overridable per request via `headers["User-Agent"]`).
 * - Uniform connection / read / write timeouts derived via `baseClient.newBuilder()` (shares
 *   the exact same `ConnectionPool` and `Dispatcher` with zero thread/socket leak).
 * - Optional strict HTTPS enforcement (`requireHttps = true` by default): rejects non-HTTPS URLs
 *   upfront AND prevents HTTPS-to-HTTP redirect downgrades (`followSslRedirects(false)` + final URL check).
 * - Strict streaming byte limit (`maxBytes`): checks `Content-Length` upfront and aborts mid-stream
 *   the instant actual bytes read exceed `maxBytes` to eliminate OOM risks.
 */
class OkHttpTransport(
    private val baseClient: OkHttpClient = NetworkClient.sharedClient,
    private val defaultUserAgent: String = NetworkClient.DEFAULT_USER_AGENT
) : HttpTransport {

    override fun get(
        url: String,
        headers: Map<String, String>,
        maxBytes: Int,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        requireHttps: Boolean
    ): HttpResponse {
        require(maxBytes > 0) { "maxBytes must be positive" }
        val parsedUrl = validateUrl(url, requireHttps)
        val request = buildRequest(parsedUrl, headers).get().build()
        val client = clientFor(connectTimeoutMs, readTimeoutMs, requireHttps)
        client.newCall(request).execute().use { resp ->
            verifyResponseHttps(resp, requireHttps)
            val bodyBytes = readBodyBounded(resp.body, maxBytes)
            return HttpResponse(
                code = resp.code,
                body = bodyBytes,
                headers = flattenHeaders(resp),
                contentType = resp.header("Content-Type").orEmpty()
            )
        }
    }

    override fun post(
        url: String,
        body: ByteArray,
        contentType: String,
        headers: Map<String, String>,
        maxBytes: Int,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        requireHttps: Boolean
    ): HttpResponse {
        require(maxBytes > 0) { "maxBytes must be positive" }
        val parsedUrl = validateUrl(url, requireHttps)
        val reqBody = body.toRequestBody(contentType.toMediaTypeOrNull())
        val request = buildRequest(parsedUrl, headers).post(reqBody).build()
        val client = clientFor(connectTimeoutMs, readTimeoutMs, requireHttps)
        client.newCall(request).execute().use { resp ->
            verifyResponseHttps(resp, requireHttps)
            val bodyBytes = readBodyBounded(resp.body, maxBytes)
            return HttpResponse(
                code = resp.code,
                body = bodyBytes,
                headers = flattenHeaders(resp),
                contentType = resp.header("Content-Type").orEmpty()
            )
        }
    }

    override fun downloadToFile(
        url: String,
        destFile: File,
        headers: Map<String, String>,
        maxBytes: Long,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        requireHttps: Boolean,
        append: Boolean,
        onProgress: ((bytesRead: Long, totalBytes: Long) -> Unit)?
    ): HttpDownloadResult {
        require(maxBytes > 0L) { "maxBytes must be positive" }
        val parsedUrl = validateUrl(url, requireHttps)
        val request = buildRequest(parsedUrl, headers).get().build()
        val client = clientFor(connectTimeoutMs, readTimeoutMs, requireHttps)
        client.newCall(request).execute().use { resp ->
            verifyResponseHttps(resp, requireHttps)
            val respHeaders = flattenHeaders(resp)
            val contentType = resp.header("Content-Type").orEmpty()
            val body = resp.body
            val declaredLen = body?.contentLength() ?: -1L
            if (resp.code !in 200..299 || body == null) {
                return HttpDownloadResult(
                    code = resp.code,
                    bytesWritten = 0L,
                    totalBytes = declaredLen.coerceAtLeast(0L),
                    headers = respHeaders,
                    contentType = contentType
                )
            }
            if (declaredLen > maxBytes) {
                throw IOException("下载响应 Content-Length ($declaredLen B) 超过 $maxBytes 字节上限，已中止")
            }
            destFile.parentFile?.mkdirs()
            val existing = if (append && destFile.isFile) destFile.length() else 0L
            var written = 0L
            val buf = ByteArray(64 * 1024)
            FileOutputStream(destFile, append).use { fos ->
                body.byteStream().use { input ->
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) break
                        written += read
                        if (existing + written > maxBytes) {
                            throw IOException("下载文件超过 $maxBytes 字节上限，已中止")
                        }
                        fos.write(buf, 0, read)
                        onProgress?.invoke(existing + written, maxOf(declaredLen, existing + written))
                    }
                }
                fos.fd.sync()
            }
            return HttpDownloadResult(
                code = resp.code,
                bytesWritten = written,
                totalBytes = maxOf(declaredLen, existing + written),
                headers = respHeaders,
                contentType = contentType
            )
        }
    }

    override fun openStream(
        url: String,
        headers: Map<String, String>,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        requireHttps: Boolean
    ): HttpStreamResponse {
        val parsedUrl = validateUrl(url, requireHttps)
        val request = buildRequest(parsedUrl, headers).get().build()
        val client = clientFor(connectTimeoutMs, readTimeoutMs, requireHttps)
        val resp = client.newCall(request).execute()
        try {
            verifyResponseHttps(resp, requireHttps)
            val body = resp.body
            val stream: InputStream = body?.byteStream() ?: ByteArrayInputStream(ByteArray(0))
            return HttpStreamResponse(
                code = resp.code,
                headers = flattenHeaders(resp),
                contentType = resp.header("Content-Type").orEmpty(),
                contentLength = body?.contentLength() ?: -1L,
                stream = stream,
                closeable = resp
            )
        } catch (e: Throwable) {
            runCatching { resp.close() }
            throw e
        }
    }

    private fun validateUrl(rawUrl: String, requireHttps: Boolean): HttpUrl {
        val trimmed = rawUrl.trim()
        val parsed = trimmed.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("无效的网络请求 URL: $trimmed")
        if (requireHttps && !parsed.isHttps) {
            throw SecurityException("强制 HTTPS 策略已拒绝明文请求: ${parsed.scheme}://${parsed.host}")
        }
        return parsed
    }

    private fun verifyResponseHttps(resp: Response, requireHttps: Boolean) {
        if (requireHttps && !resp.request.url.isHttps) {
            throw SecurityException("检测到重定向降级至非 HTTPS 地址，已中止请求")
        }
    }

    private fun buildRequest(url: HttpUrl, headers: Map<String, String>): Request.Builder {
        val builder = Request.Builder().url(url)
        var hasUserAgent = false
        for ((k, v) in headers) {
            if (k.equals("User-Agent", ignoreCase = true)) {
                hasUserAgent = true
            }
            builder.header(k, v)
        }
        if (!hasUserAgent) {
            builder.header("User-Agent", defaultUserAgent)
        }
        return builder
    }

    private fun clientFor(connectTimeoutMs: Int, readTimeoutMs: Int, requireHttps: Boolean): OkHttpClient {
        val ct = connectTimeoutMs.coerceAtLeast(100).toLong()
        val rt = readTimeoutMs.coerceAtLeast(100).toLong()
        val desiredFollowSsl = !requireHttps
        if (baseClient.connectTimeoutMillis.toLong() == ct &&
            baseClient.readTimeoutMillis.toLong() == rt &&
            baseClient.followSslRedirects == desiredFollowSsl
        ) {
            return baseClient
        }
        return baseClient.newBuilder()
            .connectTimeout(ct, TimeUnit.MILLISECONDS)
            .readTimeout(rt, TimeUnit.MILLISECONDS)
            .followRedirects(true)
            .followSslRedirects(desiredFollowSsl)
            .build()
    }

    private fun flattenHeaders(resp: Response): Map<String, String> {
        val out = LinkedHashMap<String, String>(resp.headers.size)
        for (i in 0 until resp.headers.size) {
            out[resp.headers.name(i)] = resp.headers.value(i)
        }
        return out
    }

    internal companion object {
        fun readBodyBounded(body: ResponseBody?, maxBytes: Int): ByteArray {
            if (body == null) return ByteArray(0)
            val declaredLen = body.contentLength()
            if (declaredLen > maxBytes.toLong()) {
                throw IOException("响应 Content-Length ($declaredLen B) 超过 $maxBytes 字节上限，已中止读取")
            }
            val initialCap = if (declaredLen in 1L..262_144L) declaredLen.toInt() else 16 * 1024
            val out = ByteArrayOutputStream(initialCap)
            val buf = ByteArray(16 * 1024)
            var total = 0
            body.byteStream().use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) {
                        throw IOException("响应体积超过 $maxBytes 字节上限，已中止读取")
                    }
                    out.write(buf, 0, read)
                }
            }
            return out.toByteArray()
        }
    }
}

/**
 * Shared application-wide OkHttp entry point. All non-WebDAV network clients (update checker,
 * cloud pinyin, external language models, specialty dictionaries, symbol packs) and WebDAV
 * derive from [sharedClient] so sockets and threads stay unified in one connection pool.
 */
object NetworkClient {
    const val DEFAULT_USER_AGENT = "ChisaKey-IME/1.8"
    const val DEFAULT_CONNECT_TIMEOUT_MS = 8_000
    const val DEFAULT_READ_TIMEOUT_MS = 15_000
    const val DEFAULT_WRITE_TIMEOUT_MS = 15_000
    const val DEFAULT_MAX_BYTES = 2 * 1024 * 1024
    const val DEFAULT_MAX_DOWNLOAD_BYTES = 1_500L * 1024L * 1024L

    val sharedClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(DEFAULT_CONNECT_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
        .readTimeout(DEFAULT_READ_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
        .writeTimeout(DEFAULT_WRITE_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
        .followRedirects(true)
        .followSslRedirects(false)
        .build()

    @Volatile
    var defaultTransport: HttpTransport = OkHttpTransport(sharedClient, DEFAULT_USER_AGENT)

    fun get(
        url: String,
        headers: Map<String, String> = emptyMap(),
        maxBytes: Int = DEFAULT_MAX_BYTES,
        connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
        requireHttps: Boolean = true
    ): HttpResponse = defaultTransport.get(
        url = url,
        headers = headers,
        maxBytes = maxBytes,
        connectTimeoutMs = connectTimeoutMs,
        readTimeoutMs = readTimeoutMs,
        requireHttps = requireHttps
    )

    fun post(
        url: String,
        body: ByteArray,
        contentType: String = "application/json; charset=utf-8",
        headers: Map<String, String> = emptyMap(),
        maxBytes: Int = DEFAULT_MAX_BYTES,
        connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
        requireHttps: Boolean = true
    ): HttpResponse = defaultTransport.post(
        url = url,
        body = body,
        contentType = contentType,
        headers = headers,
        maxBytes = maxBytes,
        connectTimeoutMs = connectTimeoutMs,
        readTimeoutMs = readTimeoutMs,
        requireHttps = requireHttps
    )

    fun downloadToFile(
        url: String,
        destFile: File,
        headers: Map<String, String> = emptyMap(),
        maxBytes: Long = DEFAULT_MAX_DOWNLOAD_BYTES,
        connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
        requireHttps: Boolean = true,
        append: Boolean = false,
        onProgress: ((bytesRead: Long, totalBytes: Long) -> Unit)? = null
    ): HttpDownloadResult = defaultTransport.downloadToFile(
        url = url,
        destFile = destFile,
        headers = headers,
        maxBytes = maxBytes,
        connectTimeoutMs = connectTimeoutMs,
        readTimeoutMs = readTimeoutMs,
        requireHttps = requireHttps,
        append = append,
        onProgress = onProgress
    )

    fun openStream(
        url: String,
        headers: Map<String, String> = emptyMap(),
        connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
        requireHttps: Boolean = true
    ): HttpStreamResponse = defaultTransport.openStream(
        url = url,
        headers = headers,
        connectTimeoutMs = connectTimeoutMs,
        readTimeoutMs = readTimeoutMs,
        requireHttps = requireHttps
    )
}
