package com.padkeyext.data.net

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class NetworkClientTest {

    @Test
    fun enforcesHttpsByDefaultAndRejectsPlaintextHttp() {
        val cases = listOf(
            "http://example.com/latest_version.json",
            "http://127.0.0.1:8080/test",
            "HTTP://github.com/kujochisaki3378/ChisaKey"
        )
        for (url in cases) {
            try {
                NetworkClient.get(url, requireHttps = true)
                fail("Expected SecurityException for plaintext URL: $url")
            } catch (_: SecurityException) {
                // Expected
            }
            try {
                NetworkClient.openStream(url, requireHttps = true).close()
                fail("Expected SecurityException for openStream plaintext URL: $url")
            } catch (_: SecurityException) {
                // Expected
            }
        }
    }

    @Test
    fun supportsGetPostDownloadToFileAndEnforcesStrictByteCap() {
        val running = AtomicBoolean(true)
        val lastUserAgent = AtomicReference<String>("")
        val lastPostBody = AtomicReference<String>("")
        val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val serverThread = Thread {
            while (running.get()) {
                val sock = try {
                    server.accept()
                } catch (_: Exception) {
                    break
                }
                try {
                    sock.use { s ->
                        val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.ISO_8859_1))
                        val reqLine = reader.readLine().orEmpty()
                        var contentLen = 0
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("User-Agent:", ignoreCase = true)) {
                                lastUserAgent.set(line.substringAfter(':').trim())
                            } else if (line.startsWith("Content-Length:", ignoreCase = true)) {
                                contentLen = line.substringAfter(':').trim().toIntOrNull() ?: 0
                            }
                        }
                        if (contentLen > 0) {
                            val buf = CharArray(contentLen)
                            var read = 0
                            while (read < contentLen) {
                                val r = reader.read(buf, read, contentLen - read)
                                if (r < 0) break
                                read += r
                            }
                            lastPostBody.set(String(buf, 0, read))
                        }
                        val out = s.getOutputStream()
                        when {
                            reqLine.contains("/ok") -> {
                                val body = """{"ok":true}""".toByteArray(Charsets.UTF_8)
                                val hdr = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                                out.write(hdr.toByteArray(Charsets.ISO_8859_1))
                                out.write(body)
                            }
                            reqLine.contains("/oversized-declared") -> {
                                val body = ByteArray(2048) { 'x'.code.toByte() }
                                val hdr = "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                                out.write(hdr.toByteArray(Charsets.ISO_8859_1))
                                out.write(body)
                            }
                            reqLine.contains("/oversized-chunked") -> {
                                val hdr = "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n"
                                out.write(hdr.toByteArray(Charsets.ISO_8859_1))
                                val chunk = ByteArray(1024) { 'A'.code.toByte() }
                                repeat(4) {
                                    out.write("${chunk.size.toString(16)}\r\n".toByteArray(Charsets.ISO_8859_1))
                                    out.write(chunk)
                                    out.write("\r\n".toByteArray(Charsets.ISO_8859_1))
                                }
                                out.write("0\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                            }
                            else -> {
                                val body = "hello-file-payload".toByteArray(Charsets.UTF_8)
                                val hdr = "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                                out.write(hdr.toByteArray(Charsets.ISO_8859_1))
                                out.write(body)
                            }
                        }
                        out.flush()
                    }
                } catch (_: Exception) {
                    // ignore test teardown
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        try {
            val base = "http://127.0.0.1:${server.localPort}"

            // 1. GET uses unified default User-Agent
            val getResp = NetworkClient.get("$base/ok", maxBytes = 4096, requireHttps = false)
            assertEquals(200, getResp.code)
            assertEquals("""{"ok":true}""", getResp.bodyAsText())
            assertEquals(NetworkClient.DEFAULT_USER_AGENT, lastUserAgent.get())

            // 2. POST sends body and respects custom User-Agent override
            val postResp = NetworkClient.post(
                url = "$base/ok",
                body = """{"ping":1}""".toByteArray(Charsets.UTF_8),
                headers = mapOf("User-Agent" to "ChisaKey-Test/9.9"),
                maxBytes = 4096,
                requireHttps = false
            )
            assertEquals(200, postResp.code)
            assertEquals("ChisaKey-Test/9.9", lastUserAgent.get())
            assertEquals("""{"ping":1}""", lastPostBody.get())

            // 3. downloadToFile streams cleanly to disk
            val dest = File.createTempFile("net_client_dl_", ".bin")
            dest.deleteOnExit()
            val dl = NetworkClient.downloadToFile("$base/file", dest, maxBytes = 4096L, requireHttps = false)
            assertTrue(dl.isSuccessful)
            assertArrayEquals("hello-file-payload".toByteArray(Charsets.UTF_8), dest.readBytes())

            // 4. Declared Content-Length > maxBytes aborts immediately
            try {
                NetworkClient.get("$base/oversized-declared", maxBytes = 512, requireHttps = false)
                fail("Expected IOException when declared Content-Length exceeds maxBytes")
            } catch (_: IOException) {
                // Expected
            }

            // 5. Chunked streaming body > maxBytes aborts mid-stream (anti-OOM)
            try {
                NetworkClient.get("$base/oversized-chunked", maxBytes = 1024, requireHttps = false)
                fail("Expected IOException when chunked response exceeds maxBytes")
            } catch (_: IOException) {
                // Expected
            }
        } finally {
            running.set(false)
            runCatching { server.close() }
            serverThread.join(2000)
        }
    }
}
