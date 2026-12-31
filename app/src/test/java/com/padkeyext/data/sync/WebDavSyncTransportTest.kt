package com.padkeyext.data.sync

import android.content.SharedPreferences
import com.padkeyext.data.prefs.LearnedWordRecord
import com.padkeyext.data.prefs.SymbolUsageRecord
import com.padkeyext.data.prefs.UserBigramRecord
import kotlinx.coroutines.runBlocking
import okhttp3.Credentials
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

/**
 * Pure-JVM unit & integration tests for [WebDavSyncTransport] and [SyncCredentialStore].
 * Uses JDK's built-in [ServerSocket] to run a lightweight local mock WebDAV server
 * with zero extra test dependencies.
 */
class WebDavSyncTransportTest {

    private enum class XmlNsStyle { UPPER_D, LOWER_D, DEFAULT_NS }

    private data class RecordedRequest(
        val method: String,
        val rawPath: String,
        val depth: String?,
        val authorization: String?
    )

    private class MockWebDavServer(
        private val rootPrefix: String = "/dav",
        private val validUser: String = "chisa",
        private val validPass: String = "app-pass-12345"
    ) : Closeable {

        private val serverSocket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        private val executor: ExecutorService = Executors.newCachedThreadPool { r ->
            Thread(r, "mock-webdav-worker").apply { isDaemon = true }
        }

        val port: Int get() = serverSocket.localPort
        val baseUrl: String get() = "http://127.0.0.1:$port$rootPrefix/"

        val dirs: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())
        val files: MutableMap<String, ByteArray> = ConcurrentHashMap()
        val requestLog = CopyOnWriteArrayList<RecordedRequest>()

        @Volatile var xmlStyle: XmlNsStyle = XmlNsStyle.UPPER_D
        @Volatile var putSuccessCode: Int = 201
        @Volatile var propfindXmlOverride: String? = null
        @Volatile var forceAuthFailureCode: Int? = null
        @Volatile var forceMissingRoot: Boolean = false
        @Volatile var oversizedGetPath: String? = null

        private val expectedAuth = Credentials.basic(validUser, validPass, Charsets.UTF_8)

        init {
            dirs.add(rootPrefix.trimEnd('/'))
            executor.submit { acceptLoop() }
        }

        private fun acceptLoop() {
            while (!serverSocket.isClosed) {
                val socket = try {
                    serverSocket.accept()
                } catch (_: SocketException) {
                    break
                } catch (_: Exception) {
                    break
                }
                executor.submit { handleClient(socket) }
            }
        }

        private fun handleClient(socket: Socket) {
            socket.use { sock ->
                sock.soTimeout = 5000
                val input = BufferedInputStream(sock.getInputStream())
                val reqLine = readLineCrLf(input) ?: return
                val parts = reqLine.split(' ')
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                val rawTarget = parts[1].substringBefore('?')

                val headers = LinkedHashMap<String, String>()
                while (true) {
                    val line = readLineCrLf(input) ?: break
                    if (line.isEmpty()) break
                    val idx = line.indexOf(':')
                    if (idx > 0) {
                        headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                    }
                }

                val bodyBytes = readRequestBody(input, headers)
                val auth = headers["authorization"]
                val depth = headers["depth"]
                requestLog.add(RecordedRequest(method, rawTarget, depth, auth))

                val out = sock.getOutputStream()
                val forcedAuth = forceAuthFailureCode
                if (forcedAuth != null) {
                    writeResponse(out, forcedAuth, "Auth Error", "text/plain", ByteArray(0))
                    return
                }
                if (auth != expectedAuth) {
                    writeResponse(out, 401, "Unauthorized", "text/plain", "Unauthorized".toByteArray())
                    return
                }

                val decodedPath = WebDavSyncTransport.decodePercentUtf8(rawTarget).trimEnd('/')
                val normPath = if (decodedPath.isEmpty()) "/" else decodedPath

                if (forceMissingRoot) {
                    writeResponse(out, 404, "Not Found", "text/plain", "Not Found".toByteArray())
                    return
                }

                when (method) {
                    "OPTIONS" -> {
                        writeResponse(out, 200, "OK", "text/plain", ByteArray(0), mapOf("DAV" to "1, 2"))
                    }
                    "MKCOL" -> {
                        if (normPath in dirs) {
                            writeResponse(out, 405, "Method Not Allowed", "text/plain", ByteArray(0))
                        } else {
                            val parent = parentPath(normPath)
                            if (parent !in dirs) {
                                writeResponse(out, 409, "Conflict", "text/plain", ByteArray(0))
                            } else {
                                dirs.add(normPath)
                                writeResponse(out, 201, "Created", "text/plain", ByteArray(0))
                            }
                        }
                    }
                    "PROPFIND" -> {
                        val customXml = propfindXmlOverride
                        if (customXml != null) {
                            writeResponse(
                                out, 207, "Multi-Status", "application/xml; charset=utf-8",
                                customXml.toByteArray(Charsets.UTF_8)
                            )
                            return
                        }
                        if (normPath !in dirs && normPath !in files) {
                            writeResponse(out, 404, "Not Found", "text/plain", ByteArray(0))
                            return
                        }
                        val xml = buildPropfindXml(normPath, depth ?: "1")
                        writeResponse(
                            out, 207, "Multi-Status", "application/xml; charset=utf-8",
                            xml.toByteArray(Charsets.UTF_8)
                        )
                    }
                    "PUT" -> {
                        val parent = parentPath(normPath)
                        if (parent !in dirs) {
                            writeResponse(out, 409, "Conflict", "text/plain", ByteArray(0))
                        } else {
                            files[normPath] = bodyBytes
                            val reason = if (putSuccessCode == 204) "No Content" else "Created"
                            writeResponse(out, putSuccessCode, reason, "text/plain", ByteArray(0))
                        }
                    }
                    "GET" -> {
                        if (oversizedGetPath != null && normPath == oversizedGetPath) {
                            val hugeLen = (WebDavSyncTransport.MAX_FILE_BYTES + 1024L).toString()
                            val headerText = "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\n" +
                                "Content-Length: $hugeLen\r\nConnection: close\r\n\r\n"
                            out.write(headerText.toByteArray(Charsets.US_ASCII))
                            out.flush()
                            return
                        }
                        val data = files[normPath]
                        if (data == null) {
                            writeResponse(out, 404, "Not Found", "text/plain", ByteArray(0))
                        } else {
                            writeResponse(out, 200, "OK", "application/octet-stream", data)
                        }
                    }
                    else -> {
                        writeResponse(out, 405, "Method Not Allowed", "text/plain", ByteArray(0))
                    }
                }
            }
        }

        private fun buildPropfindXml(dirPath: String, depth: String): String {
            val (nsAttr, p) = when (xmlStyle) {
                XmlNsStyle.UPPER_D -> """xmlns:D="DAV:"""" to "D:"
                XmlNsStyle.LOWER_D -> """xmlns:d="DAV:"""" to "d:"
                XmlNsStyle.DEFAULT_NS -> """xmlns="DAV:"""" to ""
            }
            val sb = StringBuilder()
            sb.append("""<?xml version="1.0" encoding="utf-8"?>""")
            sb.append("<${p}multistatus $nsAttr>")
            // Directory self entry
            sb.append("<${p}response>")
            sb.append("<${p}href>").append(encodeHrefPath("$dirPath/")).append("</${p}href>")
            sb.append("<${p}propstat><${p}prop><${p}resourcetype><${p}collection/></${p}resourcetype></${p}prop>")
            sb.append("<${p}status>HTTP/1.1 200 OK</${p}status></${p}propstat>")
            sb.append("</${p}response>")

            if (depth != "0") {
                val prefix = "$dirPath/"
                // Direct child directories
                for (d in dirs.sorted()) {
                    if (!d.startsWith(prefix)) continue
                    val rem = d.removePrefix(prefix)
                    if (rem.isEmpty() || '/' in rem) continue
                    sb.append("<${p}response>")
                    sb.append("<${p}href>").append(encodeHrefPath("$d/")).append("</${p}href>")
                    sb.append("<${p}propstat><${p}prop><${p}resourcetype><${p}collection/></${p}resourcetype></${p}prop>")
                    sb.append("<${p}status>HTTP/1.1 200 OK</${p}status></${p}propstat>")
                    sb.append("</${p}response>")
                }
                // Direct child files
                for ((fPath, bytes) in files.entries.sortedBy { it.key }) {
                    if (!fPath.startsWith(prefix)) continue
                    val rem = fPath.removePrefix(prefix)
                    if (rem.isEmpty() || '/' in rem) continue
                    sb.append("<${p}response>")
                    sb.append("<${p}href>").append(encodeHrefPath(fPath)).append("</${p}href>")
                    sb.append("<${p}propstat><${p}prop>")
                    sb.append("<${p}resourcetype/>")
                    sb.append("<${p}getcontentlength>${bytes.size}</${p}getcontentlength>")
                    sb.append("<${p}getlastmodified>Thu, 31 Dec 2026 08:00:00 GMT</${p}getlastmodified>")
                    sb.append("<${p}getetag>\"etag-${bytes.contentHashCode()}\"</${p}getetag>")
                    sb.append("</${p}prop><${p}status>HTTP/1.1 200 OK</${p}status></${p}propstat>")
                    sb.append("</${p}response>")
                }
            }
            sb.append("</${p}multistatus>")
            return sb.toString()
        }

        private fun encodeHrefPath(path: String): String =
            path.split('/').joinToString("/") { seg ->
                if (seg.isEmpty()) "" else percentEncodeSegment(seg)
            }

        private fun percentEncodeSegment(seg: String): String {
            val bytes = seg.toByteArray(Charsets.UTF_8)
            val sb = StringBuilder(bytes.size)
            for (b in bytes) {
                val u = b.toInt() and 0xFF
                val ch = u.toChar()
                if (ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '-' || ch == '_' || ch == '.' || ch == '+') {
                    sb.append(ch)
                } else {
                    sb.append(String.format("%%%02X", u))
                }
            }
            return sb.toString()
        }

        private fun parentPath(path: String): String {
            val idx = path.lastIndexOf('/')
            return if (idx <= 0) "/" else path.substring(0, idx)
        }

        private fun readLineCrLf(input: BufferedInputStream): String? {
            val baos = ByteArrayOutputStream()
            var prev = -1
            var any = false
            while (true) {
                val b = input.read()
                if (b == -1) return if (any) baos.toString(Charsets.UTF_8.name()) else null
                any = true
                if (b == '\n'.code) {
                    val bytes = baos.toByteArray()
                    val len = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                    return String(bytes, 0, len, Charsets.UTF_8)
                }
                baos.write(b)
                prev = b
            }
        }

        private fun readRequestBody(input: BufferedInputStream, headers: Map<String, String>): ByteArray {
            val te = headers["transfer-encoding"].orEmpty()
            if (te.contains("chunked", ignoreCase = true)) {
                val out = ByteArrayOutputStream()
                while (true) {
                    val sizeLine = readLineCrLf(input)?.trim()?.substringBefore(';') ?: break
                    val chunkSize = sizeLine.toIntOrNull(16) ?: break
                    if (chunkSize == 0) {
                        readLineCrLf(input) // trailing CRLF
                        break
                    }
                    val buf = ByteArray(chunkSize)
                    var off = 0
                    while (off < chunkSize) {
                        val n = input.read(buf, off, chunkSize - off)
                        if (n < 0) break
                        off += n
                    }
                    out.write(buf, 0, off)
                    readLineCrLf(input) // chunk terminator CRLF
                }
                return out.toByteArray()
            }
            val len = headers["content-length"]?.toIntOrNull() ?: 0
            if (len <= 0) return ByteArray(0)
            val buf = ByteArray(len)
            var off = 0
            while (off < len) {
                val n = input.read(buf, off, len - off)
                if (n < 0) break
                off += n
            }
            return if (off == len) buf else buf.copyOf(off)
        }

        private fun writeResponse(
            out: java.io.OutputStream,
            code: Int,
            reason: String,
            contentType: String,
            body: ByteArray,
            extraHeaders: Map<String, String> = emptyMap()
        ) {
            val sb = StringBuilder()
            sb.append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n")
            sb.append("Content-Type: ").append(contentType).append("\r\n")
            sb.append("Content-Length: ").append(body.size).append("\r\n")
            for ((k, v) in extraHeaders) {
                sb.append(k).append(": ").append(v).append("\r\n")
            }
            sb.append("Connection: close\r\n\r\n")
            out.write(sb.toString().toByteArray(Charsets.US_ASCII))
            if (body.isNotEmpty()) out.write(body)
            out.flush()
        }

        override fun close() {
            runCatching { serverSocket.close() }
            executor.shutdownNow()
        }
    }

    @Test
    fun testConnectionSuccessJianguoyun401HintAnd404Error() = runBlocking {
        MockWebDavServer().use { server ->
            // 1. Success
            val okTransport = WebDavSyncTransport(
                WebDavConfig(server.baseUrl, "ChisaKeySync", "chisa", "app-pass-12345")
            )
            assertTrue(okTransport.testConnection().isSuccess)

            // 2. 401 with jianguoyun.com host (routed to local mock server via custom DNS, zero external network)
            val loopbackDnsClient = OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .proxy(Proxy.NO_PROXY)
                .dns(object : Dns {
                    override fun lookup(hostname: String): List<InetAddress> =
                        listOf(InetAddress.getLoopbackAddress())
                })
                .build()
            val secretPass = "WRONG-TOP-SECRET-999"
            val jgyTransport = WebDavSyncTransport(
                config = WebDavConfig(
                    baseUrl = "http://dav.jianguoyun.com:${server.port}/dav/",
                    remoteDir = "ChisaKeySync",
                    username = "user@example.com",
                    password = secretPass
                ),
                client = loopbackDnsClient
            )
            val jgyRes = jgyTransport.testConnection()
            assertTrue(jgyRes.isFailure)
            val jgyMsg = jgyRes.exceptionOrNull()?.message.orEmpty()
            assertTrue(
                "Expected Jianguoyun client app-password guidance, got: $jgyMsg",
                jgyMsg.contains("坚果云客户端") && jgyMsg.contains("设置 → 第三方应用管理") && jgyMsg.contains("应用密码")
            )
            assertFalse("Error message must never leak password", jgyMsg.contains(secretPass))
            assertFalse("Error message must never leak Authorization header", jgyMsg.contains("Basic "))

            // 3. 404 Not Found
            server.forceMissingRoot = true
            val notFoundRes = okTransport.testConnection()
            assertTrue(notFoundRes.isFailure)
            val nfMsg = notFoundRes.exceptionOrNull()?.message.orEmpty()
            assertTrue("Expected 404 diagnostic, got: $nfMsg", nfMsg.contains("404") && nfMsg.contains("不存在"))
        }
    }

    @Test
    fun ensureDirectoryCreatesRecursivelyAndTreats405AsIdempotentSuccess() = runBlocking {
        MockWebDavServer().use { server ->
            val transport = WebDavSyncTransport(
                WebDavConfig(server.baseUrl, "ChisaKeySync", "chisa", "app-pass-12345")
            )
            assertTrue(transport.ensureDirectory("shared/nested").isSuccess)
            assertTrue("/dav/ChisaKeySync" in server.dirs)
            assertTrue("/dav/ChisaKeySync/shared" in server.dirs)
            assertTrue("/dav/ChisaKeySync/shared/nested" in server.dirs)

            // Second call hits 405 Method Not Allowed on every level and must still succeed
            server.requestLog.clear()
            assertTrue(transport.ensureDirectory("shared/nested").isSuccess)
            val mkcolPaths = server.requestLog.filter { it.method == "MKCOL" }.map { it.rawPath }
            assertEquals(
                listOf("/dav/ChisaKeySync", "/dav/ChisaKeySync/shared", "/dav/ChisaKeySync/shared/nested"),
                mkcolPaths
            )

            // Path traversal must be rejected before issuing any network call
            server.requestLog.clear()
            assertTrue(transport.ensureDirectory("../escape").isFailure)
            assertTrue(server.requestLog.isEmpty())
        }
    }

    @Test
    fun listFilesParsesAllDavNamespacesFiltersCollectionsDecodesUrlsAndBlocksXxe() = runBlocking {
        MockWebDavServer().use { server ->
            val transport = WebDavSyncTransport(
                WebDavConfig(server.baseUrl, "ChisaKeySync", "chisa", "app-pass-12345")
            )
            // Missing directory (404) -> empty list
            val emptyRes = transport.listFiles("shared")
            assertTrue(emptyRes.isSuccess)
            assertTrue(emptyRes.getOrThrow().isEmpty())

            // Prepare directory with nested sub-dir and files with Unicode / space / '+'
            assertTrue(transport.ensureDirectory("shared/subdir").isSuccess)
            val payloadA = "hello-a".toByteArray()
            val payloadB = "hello-b-content".toByteArray()
            assertTrue(transport.putFile("shared/dev-phone.cksy", payloadA).isSuccess)
            assertTrue(transport.putFile("shared/设备 1+备份.cksy", payloadB).isSuccess)

            // Verify all three XML namespace conventions: D:, d:, and default xmlns="DAV:"
            for (style in XmlNsStyle.entries) {
                server.xmlStyle = style
                val listed = transport.listFiles("shared").getOrThrow()
                assertEquals("Style $style should filter self dir and child collection", 2, listed.size)
                val byPath = listed.associateBy { it.path }
                val fileA = byPath["shared/dev-phone.cksy"]
                val fileB = byPath["shared/设备 1+备份.cksy"]
                assertNotNull("Missing fileA for $style", fileA)
                assertNotNull("Missing URL-decoded fileB for $style", fileB)
                assertEquals(payloadA.size.toLong(), fileA!!.sizeBytes)
                assertEquals(payloadB.size.toLong(), fileB!!.sizeBytes)
                assertTrue(fileA.lastModifiedMs > 0L)
                assertNotNull(fileA.etag)
            }

            // XXE / DOCTYPE payload must be strictly rejected
            server.propfindXmlOverride = """
                <?xml version="1.0" encoding="utf-8"?>
                <!DOCTYPE foo [ <!ENTITY xxe SYSTEM "file:///etc/passwd"> ]>
                <D:multistatus xmlns:D="DAV:">
                  <D:response><D:href>/dav/ChisaKeySync/shared/&xxe;</D:href></D:response>
                </D:multistatus>
            """.trimIndent()
            val xxeRes = transport.listFiles("shared")
            assertTrue("XXE payload must fail", xxeRes.isFailure)
            assertTrue(xxeRes.exceptionOrNull()?.message.orEmpty().contains("DOCTYPE"))
        }
    }

    @Test
    fun putFileHandles201And204AndAutoRecovers409AndGetFileGuards404And16MbCap() = runBlocking {
        MockWebDavServer().use { server ->
            val transport = WebDavSyncTransport(
                WebDavConfig(server.baseUrl, "ChisaKeySync", "chisa", "app-pass-12345")
            )
            // Missing file -> Result.success(null)
            val missing = transport.getFile("shared/nonexistent.cksy")
            assertTrue(missing.isSuccess)
            assertNull(missing.getOrNull())

            // PUT before parent dirs exist -> server returns 409 -> transport auto-MKCOLs and retries PUT (201)
            server.requestLog.clear()
            val bytes1 = byteArrayOf(1, 2, 3, 4, 5, 6, 7)
            val put1 = transport.putFile("shared/dev-auto.cksy", bytes1)
            assertTrue("Expected 409 auto-recovery to succeed, got: ${put1.exceptionOrNull()}", put1.isSuccess)
            val methods = server.requestLog.map { it.method }
            assertEquals("PUT", methods.first())
            assertTrue("Expected MKCOL retry on 409", "MKCOL" in methods)
            assertEquals("PUT", methods.last())
            assertArrayEquals(bytes1, transport.getFile("shared/dev-auto.cksy").getOrThrow())

            // PUT returning 204 No Content must also be treated as success
            server.putSuccessCode = 204
            val bytes2 = "updated-204".toByteArray()
            assertTrue(transport.putFile("shared/dev-auto.cksy", bytes2).isSuccess)
            assertArrayEquals(bytes2, transport.getFile("shared/dev-auto.cksy").getOrThrow())

            // File exceeding 16 MB limit must fail safely without OOM
            server.oversizedGetPath = "/dav/ChisaKeySync/shared/huge.cksy"
            val hugeRes = transport.getFile("shared/huge.cksy")
            assertTrue(hugeRes.isFailure)
            assertTrue(hugeRes.exceptionOrNull()?.message.orEmpty().contains("16 MB"))

            // Path traversal rejected
            assertTrue(transport.getFile("../secret.txt").isFailure)
            assertTrue(transport.putFile("shared/../../evil.cksy", byteArrayOf(1)).isFailure)
        }
    }

    @Test
    fun endToEndEncryptedPhoneAndTabletSyncOverMockWebDav() = runBlocking {
        MockWebDavServer().use { server ->
            val phoneTransport = WebDavSyncTransport(
                WebDavConfig(server.baseUrl, "ChisaKeySync", "chisa", "app-pass-12345")
            )
            val tabletTransport = WebDavSyncTransport(
                WebDavConfig(server.baseUrl, "ChisaKeySync", "chisa", "app-pass-12345")
            )
            val e2eePassphrase = "ChisaKey-WebDAV-E2EE-2026!"
            val scopeWithLayout = SyncScopeSelection(
                includeCustomWords = true,
                includeSymbolsAndKaomoji = true,
                includeLearningHabits = true,
                includeGeneralSettings = true,
                includeSameFormFactorLayout = true
            )
            val phoneCfg = SyncConfig("phone-a", "Pixel Phone", SyncDeviceFormFactor.PHONE, scopeWithLayout, e2eePassphrase)
            val tabletCfg = SyncConfig("tablet-b", "Pad Pro", SyncDeviceFormFactor.TABLET, scopeWithLayout, e2eePassphrase)

            var phoneState = SyncLocalState(
                customWords = listOf(
                    SyncCustomWord("ck", "ChisaKey", 90_000, updatedAt = 1_000L),
                    SyncCustomWord("delme", "待删词条", 82_000, updatedAt = 1_000L)
                ),
                learnedWords = listOf(
                    LearnedWordRecord("shiyou", "石油工程", 65_000, 4, 1_000L)
                ),
                userBigrams = listOf(UserBigramRecord("今天", "天气好", 3, 1_000L)),
                symbolUsage = listOf(SymbolUsageRecord("😅", 12, 1_000L)),
                customKaomojis = listOf(SyncCustomSymbol("(　^ω^)", "阴阳人", listOf("yygq"), updatedAt = 1_000L)),
                generalSettings = mapOf("kbThemeId" to "pink", "webdavPassword" to "MUST_NOT_SYNC"),
                generalSettingsUpdatedAt = 2_000L,
                layoutSettings = mapOf("chineseKeyLayout" to "t9_9", "keyTouchOffsetJson" to "{\"a\":[0.1,0.1]}"),
                layoutSettingsUpdatedAt = 2_000L
            )
            var tabletState = SyncLocalState(
                customWords = listOf(
                    SyncCustomWord("pb", "平板热词", 88_000, updatedAt = 1_500L),
                    SyncCustomWord("delme", "待删词条", 82_000, updatedAt = 1_000L)
                ),
                learnedWords = listOf(
                    LearnedWordRecord("shiyou", "石油工程", 72_000, 9, 1_500L)
                ),
                layoutSettings = mapOf("chineseKeyLayout" to "qwerty_26", "splitEnabled" to true),
                layoutSettingsUpdatedAt = 3_000L
            )

            // Round 1: Phone uploads, Tablet syncs, Phone pulls back
            assertTrue(SyncCoordinator.syncOnce(phoneTransport, { phoneState }, { phoneState = it }, phoneCfg, nowMs = 5_000L).success)
            val tabR1 = SyncCoordinator.syncOnce(tabletTransport, { tabletState }, { tabletState = it }, tabletCfg, nowMs = 6_000L)
            assertTrue(tabR1.success)
            assertEquals(2, tabR1.discoveredDevices)
            assertEquals(1, tabR1.wordsAdded) // "ck"
            val phoneR2 = SyncCoordinator.syncOnce(phoneTransport, { phoneState }, { phoneState = it }, phoneCfg, nowMs = 7_000L)
            assertTrue(phoneR2.success)
            assertEquals(1, phoneR2.wordsAdded) // "pb"

            // Verify convergence & layout form-factor isolation
            assertEquals(phoneState.customWords, tabletState.customWords)
            assertEquals(9, phoneState.learnedWords.single { it.code == "shiyou" }.useCount)
            assertEquals("pink", tabletState.generalSettings["kbThemeId"])
            assertFalse(tabletState.generalSettings.containsKey("webdavPassword"))
            assertEquals("t9_9", phoneState.layoutSettings["chineseKeyLayout"])
            assertEquals("qwerty_26", tabletState.layoutSettings["chineseKeyLayout"])
            assertFalse(phoneState.layoutSettings.containsKey("keyTouchOffsetJson"))

            // Verify server-side stored blobs are encrypted CKSY envelopes with zero plaintext leakage
            val storedPhoneBlob = server.files["/dav/ChisaKeySync/shared/dev-phone-a.cksy"]
            assertNotNull(storedPhoneBlob)
            assertTrue(SyncPayloadCodec.isEncryptedEnvelope(storedPhoneBlob!!))
            val rawUtf8 = String(storedPhoneBlob, Charsets.UTF_8)
            assertFalse(rawUtf8.contains("ChisaKey"))
            assertFalse(rawUtf8.contains("石油工程"))
            assertFalse(rawUtf8.contains("MUST_NOT_SYNC"))
            assertTrue("/dav/ChisaKeySync/layout/phone.cksy" in server.files)
            assertTrue("/dav/ChisaKeySync/layout/tablet.cksy" in server.files)
            assertTrue("/dav/ChisaKeySync/manifest.json" in server.files)

            // Round 2: Phone deletes "delme" with tombstone -> Tablet syncs -> no resurrection!
            val delKey = SyncKeys.wordKey("delme", "待删词条")
            phoneState = phoneState.copy(
                customWords = phoneState.customWords.filterNot { it.code == "delme" },
                deletedWords = phoneState.deletedWords + (delKey to 8_000L)
            )
            assertTrue(SyncCoordinator.syncOnce(phoneTransport, { phoneState }, { phoneState = it }, phoneCfg, nowMs = 8_500L).success)
            val tabDel = SyncCoordinator.syncOnce(tabletTransport, { tabletState }, { tabletState = it }, tabletCfg, nowMs = 9_000L)
            assertTrue(tabDel.success)
            assertEquals(1, tabDel.wordsDeleted)
            assertFalse(tabletState.customWords.any { it.code == "delme" })
            assertFalse(phoneState.customWords.any { it.code == "delme" })
        }
    }

    @Test
    fun credentialStoreEncryptsSecretsAndGracefullyClearsCorruptCiphertext() {
        val prefs = InMemorySharedPreferences()
        val aesCipher = JvmAesGcmCipher()
        val store = SyncCredentialStore(prefs, aesCipher)

        store.setWebDavPassword("jgy-app-pass-xyz")
        store.setSyncPassphrase("e2ee-phrase-2026")

        // Verify raw stored values are encrypted (never plaintext)
        val rawStoredPwd = prefs.getString(SyncCredentialStore.KEY_WEBDAV_PASSWORD, null)
        assertNotNull(rawStoredPwd)
        assertNotEquals("jgy-app-pass-xyz", rawStoredPwd)
        assertFalse(rawStoredPwd!!.contains("jgy-app-pass-xyz"))

        // Round-trip decrypt succeeds
        assertEquals("jgy-app-pass-xyz", store.getWebDavPassword())
        assertEquals("e2ee-phrase-2026", store.getSyncPassphrase())
        assertTrue(store.hasWebDavPassword())
        assertTrue(store.hasSyncPassphrase())

        // Corrupt ciphertext -> degrades safely to empty string and wipes broken entry
        prefs.edit().putString(SyncCredentialStore.KEY_WEBDAV_PASSWORD, "v1:CORRUPTED_BASE64!!!").apply()
        assertEquals("", store.getWebDavPassword())
        assertNull("Corrupted ciphertext should be cleared", prefs.getString(SyncCredentialStore.KEY_WEBDAV_PASSWORD, null))

        // Key invalidation (different key instance) -> degrades safely without crashing
        val rotatedKeyStore = SyncCredentialStore(prefs, JvmAesGcmCipher())
        assertEquals("", rotatedKeyStore.getSyncPassphrase())
        assertNull(prefs.getString(SyncCredentialStore.KEY_SYNC_PASSPHRASE, null))

        // Clear all removes stored keys
        store.setWebDavPassword("temp")
        store.clearAll()
        assertFalse(store.hasWebDavPassword())
    }

    private class JvmAesGcmCipher : SecretCipher {
        private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        private val rng = SecureRandom()

        override fun encrypt(plaintext: String): String {
            val iv = ByteArray(12).also { rng.nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
            val enc = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(iv.size + enc.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(enc, 0, combined, iv.size, enc.size)
            return "v1:" + Base64.getEncoder().encodeToString(combined)
        }

        override fun decrypt(ciphertext: String): String {
            if (!ciphertext.startsWith("v1:")) throw GeneralSecurityException("Bad prefix")
            val payload = Base64.getDecoder().decode(ciphertext.removePrefix("v1:"))
            if (payload.size < 28) throw GeneralSecurityException("Too short")
            val iv = payload.copyOfRange(0, 12)
            val enc = payload.copyOfRange(12, payload.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            return cipher.doFinal(enc).toString(Charsets.UTF_8)
        }
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val map = ConcurrentHashMap<String, Any>()

        override fun getAll(): MutableMap<String, *> = HashMap(map)
        override fun getString(key: String?, defValue: String?): String? =
            if (key != null) map[key] as? String ?: defValue else defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            if (key != null) (map[key] as? Set<String>)?.toMutableSet() ?: defValues else defValues
        override fun getInt(key: String?, defValue: Int): Int = (map[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (map[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (map[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (map[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = key != null && map.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private var clearAll = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply { if (key != null) pending[key] = values?.toSet() }
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?): SharedPreferences.Editor = apply { if (key != null) pending[key] = null }
            override fun clear(): SharedPreferences.Editor = apply { clearAll = true }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearAll) map.clear()
                for ((k, v) in pending) {
                    if (v == null) map.remove(k) else map[k] = v
                }
            }
        }
    }
}
