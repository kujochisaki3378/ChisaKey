package com.padkeyext.data.net

import java.io.Closeable
import java.io.File
import java.io.InputStream

/**
 * Buffered HTTP response returned by [HttpTransport.get] / [HttpTransport.post].
 */
data class HttpResponse(
    val code: Int,
    val body: ByteArray,
    val headers: Map<String, String> = emptyMap(),
    val contentType: String = ""
) {
    val isSuccessful: Boolean get() = code in 200..299

    fun bodyAsText(): String = body.toString(Charsets.UTF_8)

    fun header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HttpResponse) return false
        return code == other.code &&
            body.contentEquals(other.body) &&
            headers == other.headers &&
            contentType == other.contentType
    }

    override fun hashCode(): Int {
        var result = code
        result = 31 * result + body.contentHashCode()
        result = 31 * result + headers.hashCode()
        result = 31 * result + contentType.hashCode()
        return result
    }
}

/**
 * Result metadata returned by [HttpTransport.downloadToFile].
 */
data class HttpDownloadResult(
    val code: Int,
    val bytesWritten: Long,
    val totalBytes: Long,
    val headers: Map<String, String> = emptyMap(),
    val contentType: String = ""
) {
    val isSuccessful: Boolean get() = code in 200..299

    fun header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
}

/**
 * Streaming HTTP response for large resumable downloads (e.g., 60-130 MB external language models).
 * Callers MUST close via `.use { ... }` to release the underlying OkHttp connection back to the pool.
 */
class HttpStreamResponse(
    val code: Int,
    val headers: Map<String, String>,
    val contentType: String,
    val contentLength: Long,
    val stream: InputStream,
    private val closeable: Closeable
) : Closeable {
    val isSuccessful: Boolean get() = code in 200..299

    fun header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    override fun close() {
        closeable.close()
    }
}

/**
 * Pure HTTP transport abstraction allowing unit tests to inject fake transports without
 * touching sockets, while production delegates to [OkHttpTransport] backed by a single shared
 * `OkHttpClient` connection pool.
 */
interface HttpTransport {
    fun get(
        url: String,
        headers: Map<String, String> = emptyMap(),
        maxBytes: Int = NetworkClient.DEFAULT_MAX_BYTES,
        connectTimeoutMs: Int = NetworkClient.DEFAULT_CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = NetworkClient.DEFAULT_READ_TIMEOUT_MS,
        requireHttps: Boolean = true
    ): HttpResponse

    fun post(
        url: String,
        body: ByteArray,
        contentType: String = "application/json; charset=utf-8",
        headers: Map<String, String> = emptyMap(),
        maxBytes: Int = NetworkClient.DEFAULT_MAX_BYTES,
        connectTimeoutMs: Int = NetworkClient.DEFAULT_CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = NetworkClient.DEFAULT_READ_TIMEOUT_MS,
        requireHttps: Boolean = true
    ): HttpResponse

    fun downloadToFile(
        url: String,
        destFile: File,
        headers: Map<String, String> = emptyMap(),
        maxBytes: Long = NetworkClient.DEFAULT_MAX_DOWNLOAD_BYTES,
        connectTimeoutMs: Int = NetworkClient.DEFAULT_CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = NetworkClient.DEFAULT_READ_TIMEOUT_MS,
        requireHttps: Boolean = true,
        append: Boolean = false,
        onProgress: ((bytesRead: Long, totalBytes: Long) -> Unit)? = null
    ): HttpDownloadResult

    fun openStream(
        url: String,
        headers: Map<String, String> = emptyMap(),
        connectTimeoutMs: Int = NetworkClient.DEFAULT_CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = NetworkClient.DEFAULT_READ_TIMEOUT_MS,
        requireHttps: Boolean = true
    ): HttpStreamResponse
}
