package com.padkeyext.data.prefs

import com.padkeyext.data.pinyin.ExternalGramManager
import com.padkeyext.data.pinyin.PinyinCollocationLm
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class AppUpdateAndExternalGramTest {

    private fun generateTestEcKeyPair(): KeyPair {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"))
        return kpg.generateKeyPair()
    }

    private fun spkiBase64(kp: KeyPair): String =
        Base64.getEncoder().encodeToString(kp.public.encoded)

    private fun signManifestJson(rawUnsignedJson: String, kp: KeyPair): String {
        val obj = SimpleJson.parseObject(rawUnsignedJson)
            ?: error("Test manifest must be valid JSON")
        val payload = AppUpdateChecker.canonicalManifestPayload(obj)
        val sigBytes = Signature.getInstance("SHA256withECDSA").run {
            initSign(kp.private)
            update(payload)
            sign()
        }
        val sigB64 = Base64.getEncoder().encodeToString(sigBytes)
        val trimmed = rawUnsignedJson.trimEnd()
        val closeIdx = trimmed.lastIndexOf('}')
        val prefix = trimmed.substring(0, closeIdx).trimEnd()
        val comma = if (prefix.endsWith("{")) "" else ","
        return "$prefix$comma\n  \"sig_alg\": \"ES256\",\n  \"signature\": \"$sigB64\"\n}"
    }

    @After
    fun tearDown() {
        GithubMirrorRouter.setCustomMirrorPrefixForTest("")
        PinyinCollocationLm.clearExternalGram()
    }

    @Test
    fun parseFlatJsonStringsSkipsNestedObjectsAndArraysWithoutTruncatingFollowingFields() {
        val json = """
            {
              "meta": {
                "channel": "stable",
                "nested": {"note": "brace } and comma , inside string"},
                "sizes": [1, 2, {"k": "v"}]
              },
              "highlights": ["item 1, with comma", "item 2 } with brace"],
              "build_number": 23,
              "prerelease": false,
              "deprecated": null,
              "version": "1.8.2",
              "tag": "v1.8.2",
              "title": "ChisaKey v1.8.2",
              "notes": "line1\nline2",
              "apk_url": "https://github.com/kujochisaki3378/ChisaKey/releases/download/v1.8.2/ChisaKey-v1.8.2-release.apk",
              "release_url": "https://github.com/kujochisaki3378/ChisaKey/releases/tag/v1.8.2"
            }
        """.trimIndent()

        val parsed = SimpleJson.parseObject(json)!!
        assertEquals("1.8.2", SimpleJson.optString(parsed, "version"))
        assertEquals("v1.8.2", SimpleJson.optString(parsed, "tag"))
        assertEquals("ChisaKey v1.8.2", SimpleJson.optString(parsed, "title"))
        assertEquals("line1\nline2", SimpleJson.optString(parsed, "notes"))
        assertEquals(
            "https://github.com/kujochisaki3378/ChisaKey/releases/download/v1.8.2/ChisaKey-v1.8.2-release.apk",
            SimpleJson.optString(parsed, "apk_url")
        )
        assertEquals(
            "https://github.com/kujochisaki3378/ChisaKey/releases/tag/v1.8.2",
            SimpleJson.optString(parsed, "release_url")
        )

        val kp = generateTestEcKeyPair()
        val signedJson = signManifestJson(json, kp)
        val info = AppUpdateChecker.parseStaticManifest(signedJson, "1.8.1", "test", spkiBase64(kp))
        assertTrue(info.hasUpdate)
        assertEquals("1.8.2", info.latestVersion)
    }

    @Test
    fun parseStaticManifestAcceptsValidEcdsaP256SignatureAndMetadata() {
        val kp = generateTestEcKeyPair()
        val validSha = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90"
        val unsigned = """
            {
              "version": "1.8.3",
              "version_code": 24,
              "tag": "v1.8.3",
              "title": "ChisaKey v1.8.3",
              "notes": "• 加固更新清单 ECDSA P-256 签名校验\n• 扩展词库固定快照 SHA-256 校验",
              "apk_name": "ChisaKey-v1.8.3-release.apk",
              "apk_url": "https://github.com/kujochisaki3378/ChisaKey/releases/download/v1.8.3/ChisaKey-v1.8.3-release.apk",
              "release_url": "https://github.com/kujochisaki3378/ChisaKey/releases/tag/v1.8.3",
              "sha256": "$validSha"
            }
        """.trimIndent()
        val signed = signManifestJson(unsigned, kp)
        val info = AppUpdateChecker.parseStaticManifest(signed, "1.8.2", "国内镜像 (gh-proxy.org)", spkiBase64(kp))
        assertTrue(info.hasUpdate)
        assertEquals("1.8.3", info.latestVersion)
        assertEquals(24, info.versionCode)
        assertEquals(validSha, info.apkSha256)
        assertTrue(info.releaseNotes.contains("ECDSA P-256"))
    }

    @Test
    fun parseStaticManifestRejectsAnySingleByteTamperingInProtectedFields() {
        val kp = generateTestEcKeyPair()
        val pubB64 = spkiBase64(kp)
        val validSha = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90"
        val unsigned = """
            {
              "version": "1.8.3",
              "version_code": 24,
              "tag": "v1.8.3",
              "title": "ChisaKey v1.8.3",
              "notes": "Security update notes A",
              "apk_name": "ChisaKey-v1.8.3-release.apk",
              "apk_url": "https://github.com/kujochisaki3378/ChisaKey/releases/download/v1.8.3/ChisaKey-v1.8.3-release.apk",
              "release_url": "https://github.com/kujochisaki3378/ChisaKey/releases/tag/v1.8.3",
              "sha256": "$validSha"
            }
        """.trimIndent()
        val signed = signManifestJson(unsigned, kp)

        val tamperedCases = listOf(
            "notes 1-byte tamper" to signed.replace("Security update notes A", "Security update notes B"),
            "apk_url 1-byte tamper" to signed.replace("ChisaKey-v1.8.3-release.apk\"", "ChisaKey-v1.8.4-release.apk\""),
            "version 1-byte tamper" to signed.replace("\"version\": \"1.8.3\"", "\"version\": \"1.8.4\""),
            "sha256 1-byte tamper" to signed.replace(validSha, "b" + validSha.substring(1)),
            "version_code tamper" to signed.replace("\"version_code\": 24", "\"version_code\": 25")
        )
        for ((label, payload) in tamperedCases) {
            try {
                AppUpdateChecker.parseStaticManifest(payload, "1.8.2", "mirror", pubB64)
                fail("Expected tampered manifest to be rejected with SecurityException: $label")
            } catch (_: SecurityException) {
                // Expected
            }
        }
    }

    @Test
    fun parseStaticManifestRejectsMissingSignatureWrongAlgorithmOrEmptyKey() {
        val kp = generateTestEcKeyPair()
        val pubB64 = spkiBase64(kp)
        val unsigned = """
            {
              "version": "1.8.3",
              "tag": "v1.8.3",
              "apk_url": "https://github.com/kujochisaki3378/ChisaKey/releases/download/v1.8.3/ChisaKey-v1.8.3-release.apk",
              "release_url": "https://github.com/kujochisaki3378/ChisaKey/releases/tag/v1.8.3"
            }
        """.trimIndent()
        val signed = signManifestJson(unsigned, kp)

        val badCases = listOf(
            "missing signature" to (unsigned to pubB64),
            "wrong sig_alg" to (signed.replace("\"ES256\"", "\"RS256\"") to pubB64),
            "empty public key" to (signed to ""),
            "wrong public key" to (signed to spkiBase64(generateTestEcKeyPair()))
        )
        for ((label, pair) in badCases) {
            try {
                AppUpdateChecker.parseStaticManifest(pair.first, "1.8.2", "mirror", pair.second)
                fail("Expected SecurityException for case: $label")
            } catch (_: SecurityException) {
                // Expected
            }
        }
    }

    @Test
    fun parseStaticManifestRejectsInvalidVersionCodeAndSha256() {
        val kp = generateTestEcKeyPair()
        val pubB64 = spkiBase64(kp)
        val badVersionCode = signManifestJson(
            """
            {
              "version": "1.8.3",
              "version_code": 0,
              "apk_url": "https://github.com/kujochisaki3378/ChisaKey/releases/download/v1.8.3/app.apk",
              "release_url": "https://github.com/kujochisaki3378/ChisaKey/releases/tag/v1.8.3"
            }
            """.trimIndent(),
            kp
        )
        val badSha = signManifestJson(
            """
            {
              "version": "1.8.3",
              "version_code": 24,
              "sha256": "not-a-valid-sha256",
              "apk_url": "https://github.com/kujochisaki3378/ChisaKey/releases/download/v1.8.3/app.apk",
              "release_url": "https://github.com/kujochisaki3378/ChisaKey/releases/tag/v1.8.3"
            }
            """.trimIndent(),
            kp
        )
        for (payload in listOf(badVersionCode, badSha)) {
            try {
                AppUpdateChecker.parseStaticManifest(payload, "1.8.2", "mirror", pubB64)
                fail("Expected IllegalArgumentException for invalid metadata")
            } catch (_: IllegalArgumentException) {
                // Expected
            }
        }
    }

    @Test
    fun githubMirrorRouterRejectsPlaintextHttpAndMalformedPrefixes() {
        val rejected = listOf(
            "http://evil.com/",
            "http://evil.com",
            "HTTP://EVIL.COM/",
            "ftp://evil.com/",
            "javascript:alert(1)",
            "https://user:pass@evil.com/",
            "https://evil.com:8080/",
            "https://evil.com/?q=1",
            "https://localhost/",
            "https://evil.com/path with space/"
        )
        for (raw in rejected) {
            assertEquals("Expected mirror prefix '$raw' to be rejected", "", GithubMirrorRouter.normalizeMirrorPrefix(raw))
        }
        assertEquals("https://my-worker.example.com/", GithubMirrorRouter.normalizeMirrorPrefix("my-worker.example.com"))
        assertEquals("https://my-worker.example.com/", GithubMirrorRouter.normalizeMirrorPrefix("https://my-worker.example.com"))
        assertEquals("https://my-worker.example.com/proxy/", GithubMirrorRouter.normalizeMirrorPrefix("https://my-worker.example.com/proxy"))
    }

    @Test
    fun parseStaticManifestRejectsUntrustedDomainsInApkMirrorAndReleaseUrls() {
        val evilCases = listOf(
            "evil apk_url host" to """
                {
                  "version": "1.8.2",
                  "tag": "v1.8.2",
                  "apk_url": "https://evil.example.com/ChisaKey-v1.8.2.apk",
                  "release_url": "https://github.com/kujochisaki3378/ChisaKey/releases/tag/v1.8.2"
                }
            """.trimIndent(),
            "spoofed github subdomain apk_url" to """
                {
                  "version": "1.8.2",
                  "tag": "v1.8.2",
                  "apk_url": "https://github.com.evil.example/kujochisaki3378/ChisaKey/releases/download/v1.8.2/app.apk",
                  "release_url": "https://github.com/kujochisaki3378/ChisaKey/releases/tag/v1.8.2"
                }
            """.trimIndent(),
            "userinfo bypass apk_url" to """
                {
                  "version": "1.8.2",
                  "tag": "v1.8.2",
                  "apk_url": "https://github.com@evil.example/kujochisaki3378/ChisaKey/releases/download/v1.8.2/app.apk",
                  "release_url": "https://github.com/kujochisaki3378/ChisaKey/releases/tag/v1.8.2"
                }
            """.trimIndent(),
            "different github owner apk_url" to """
                {
                  "version": "1.8.2",
                  "tag": "v1.8.2",
                  "apk_url": "https://github.com/attacker/ChisaKey/releases/download/v1.8.2/evil.apk",
                  "release_url": "https://github.com/kujochisaki3378/ChisaKey/releases/tag/v1.8.2"
                }
            """.trimIndent(),
            "plaintext http apk_url" to """
                {
                  "version": "1.8.2",
                  "tag": "v1.8.2",
                  "apk_url": "http://github.com/kujochisaki3378/ChisaKey/releases/download/v1.8.2/app.apk",
                  "release_url": "https://github.com/kujochisaki3378/ChisaKey/releases/tag/v1.8.2"
                }
            """.trimIndent(),
            "evil mirror_apk_url" to """
                {
                  "version": "1.8.2",
                  "tag": "v1.8.2",
                  "apk_url": "https://github.com/kujochisaki3378/ChisaKey/releases/download/v1.8.2/app.apk",
                  "mirror_apk_url": "https://evil-mirror.example/https://github.com/kujochisaki3378/ChisaKey/releases/download/v1.8.2/app.apk",
                  "release_url": "https://github.com/kujochisaki3378/ChisaKey/releases/tag/v1.8.2"
                }
            """.trimIndent(),
            "trusted mirror proxying attacker repo" to """
                {
                  "version": "1.8.2",
                  "tag": "v1.8.2",
                  "apk_url": "https://github.com/kujochisaki3378/ChisaKey/releases/download/v1.8.2/app.apk",
                  "mirror_apk_url": "https://gh-proxy.org/https://github.com/attacker/malware/releases/download/v1.8.2/evil.apk",
                  "release_url": "https://github.com/kujochisaki3378/ChisaKey/releases/tag/v1.8.2"
                }
            """.trimIndent(),
            "evil release_url" to """
                {
                  "version": "1.8.2",
                  "tag": "v1.8.2",
                  "apk_url": "https://github.com/kujochisaki3378/ChisaKey/releases/download/v1.8.2/app.apk",
                  "release_url": "https://evil.example.com/phishing"
                }
            """.trimIndent()
        )

        val kp = generateTestEcKeyPair()
        val pubB64 = spkiBase64(kp)
        for ((label, payload) in evilCases) {
            try {
                AppUpdateChecker.parseStaticManifest(signManifestJson(payload, kp), "1.8.1", "compromised-mirror", pubB64)
                fail("Expected untrusted manifest to be rejected for case: $label")
            } catch (_: IllegalArgumentException) {
                // Expected
            } catch (_: SecurityException) {
                // Also acceptable
            }
        }
    }

    @Test
    fun parseStaticManifestAcceptsTrustedMirrorAndCustomMirrorUrls() {
        val kp = generateTestEcKeyPair()
        val pubB64 = spkiBase64(kp)
        val trustedManifest = signManifestJson(
            """
            {
              "version": "1.8.2",
              "tag": "v1.8.2",
              "apk_url": "https://github.com/kujochisaki3378/ChisaKey/releases/download/v1.8.2/ChisaKey-v1.8.2-release.apk",
              "mirror_apk_url": "https://edgeone.gh-proxy.org/https://github.com/kujochisaki3378/ChisaKey/releases/download/v1.8.2/ChisaKey-v1.8.2-release.apk",
              "release_url": "https://github.com/kujochisaki3378/ChisaKey/releases/tag/v1.8.2"
            }
            """.trimIndent(),
            kp
        )
        val info = AppUpdateChecker.parseStaticManifest(trustedManifest, "1.8.1", "国内镜像 (EdgeOne)", pubB64)
        assertTrue(info.hasUpdate)
        assertEquals(
            "https://edgeone.gh-proxy.org/https://github.com/kujochisaki3378/ChisaKey/releases/download/v1.8.2/ChisaKey-v1.8.2-release.apk",
            info.mirrorApkDownloadUrl
        )
        assertFalse(info.apkDownloadUrl.isBlank())

        // User-configured custom mirror prefix pointing to official repo is also accepted
        GithubMirrorRouter.setCustomMirrorPrefixForTest("my-worker.example.com")
        val customManifest = signManifestJson(
            """
            {
              "version": "1.8.2",
              "tag": "v1.8.2",
              "apk_url": "https://github.com/kujochisaki3378/ChisaKey/releases/download/v1.8.2/ChisaKey-v1.8.2-release.apk",
              "mirror_apk_url": "https://my-worker.example.com/https://github.com/kujochisaki3378/ChisaKey/releases/download/v1.8.2/ChisaKey-v1.8.2-release.apk",
              "release_url": "https://github.com/kujochisaki3378/ChisaKey/releases/tag/v1.8.2"
            }
            """.trimIndent(),
            kp
        )
        val customInfo = AppUpdateChecker.parseStaticManifest(customManifest, "1.8.1", "自定义镜像源", pubB64)
        assertTrue(customInfo.mirrorApkDownloadUrl.startsWith("https://my-worker.example.com/"))
    }

    @Test
    fun externalGramCatalogCarriesValidBuiltInSha256AndVerifiesOptionalHash() {
        val hex64 = Regex("^[0-9a-f]{64}$")
        for (spec in ExternalGramManager.catalog) {
            assertTrue(
                "Catalog pack ${spec.id} must have a 64-hex built-in SHA-256, got '${spec.expectedSha256}'",
                hex64.matches(spec.expectedSha256)
            )
        }

        val tmp = File.createTempFile("ckbf_sha_", ".bin")
        tmp.deleteOnExit()
        tmp.writeBytes("ChisaKey-SHA256-Test-Payload".toByteArray(Charsets.UTF_8))
        val actual = ExternalGramManager.computeFileSha256(tmp)
        assertTrue(hex64.matches(actual))

        // Blank expectedSha256 is optional (no-op)
        ExternalGramManager.verifyOptionalSha256(tmp, "")
        // Exact match (case-insensitive) passes
        ExternalGramManager.verifyOptionalSha256(tmp, actual.uppercase())
        // Mismatch throws IntegrityCheckException
        try {
            ExternalGramManager.verifyOptionalSha256(tmp, "0".repeat(64))
            fail("Expected SHA-256 mismatch to throw IntegrityCheckException")
        } catch (_: ExternalGramManager.IntegrityCheckException) {
            // Expected
        }
    }

    @Test
    fun externalGramParseContentRangeHandlesValidAndMalformedHeaders() {
        val ok = ExternalGramManager.parseContentRange("bytes 4096-8191/16384")
        assertNotNull(ok)
        assertEquals(4096L, ok!!.start)
        assertEquals(8191L, ok.end)
        assertEquals(16384L, ok.total)

        val unknownTotal = ExternalGramManager.parseContentRange("bytes 0-1023/*")
        assertNotNull(unknownTotal)
        assertNull(unknownTotal!!.total)

        assertNull(ExternalGramManager.parseContentRange(null))
        assertNull(ExternalGramManager.parseContentRange(""))
        assertNull(ExternalGramManager.parseContentRange("items 0-10/20"))
        assertNull(ExternalGramManager.parseContentRange("bytes 100-50/200"))
        assertNull(ExternalGramManager.parseContentRange("bytes 0-200/200"))
    }

    @Test
    fun externalGramCrossMirrorResumeVerifiesOverlapAndPreventsMisSplicing() = runBlocking {
        fun makeValidCkbfBytes(seedByte: Byte, size: Int = 16384): ByteArray {
            val out = ByteArray(size) { i -> ((i * 31 + seedByte.toInt()) and 0xFF).toByte() }
            val buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
            buf.putInt(0, 0x46424B43) // "CKBF"
            buf.putInt(4, 1) // version 1
            buf.putInt(8, 10)
            val arrayLen = (size - 96) / 2
            buf.putInt(12, arrayLen)
            buf.putInt(24, 4)
            buf.putInt(28, arrayLen / 4 - 2)
            buf.putInt(32, (arrayLen / 4 - 2) * 4)
            buf.putInt(36, 4)
            buf.putInt(40, 96)
            return out
        }

        val goodPayload = makeValidCkbfBytes(seedByte = 1)
        val stalePayload = makeValidCkbfBytes(seedByte = 99) // Different content, same size & CKBF header
        val rangeRequests = AtomicInteger(0)
        val fullRequests = AtomicInteger(0)

        val running = AtomicBoolean(true)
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
                        reader.readLine() ?: return@use // request line
                        var rangeHdr: String? = null
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Range:", ignoreCase = true)) {
                                rangeHdr = line.substringAfter(':').trim()
                            }
                        }
                        val out = s.getOutputStream()
                        if (rangeHdr != null && rangeHdr.startsWith("bytes=")) {
                            rangeRequests.incrementAndGet()
                            val start = rangeHdr.removePrefix("bytes=").substringBefore("-").toInt()
                            val slice = goodPayload.copyOfRange(start, goodPayload.size)
                            val headers = buildString {
                                append("HTTP/1.1 206 Partial Content\r\n")
                                append("Content-Type: application/octet-stream\r\n")
                                append("ETag: \"good-v1\"\r\n")
                                append("Content-Range: bytes $start-${goodPayload.size - 1}/${goodPayload.size}\r\n")
                                append("Content-Length: ${slice.size}\r\n")
                                append("Connection: close\r\n\r\n")
                            }
                            out.write(headers.toByteArray(Charsets.ISO_8859_1))
                            out.write(slice)
                        } else {
                            fullRequests.incrementAndGet()
                            val headers = buildString {
                                append("HTTP/1.1 200 OK\r\n")
                                append("Content-Type: application/octet-stream\r\n")
                                append("ETag: \"good-v1\"\r\n")
                                append("Content-Length: ${goodPayload.size}\r\n")
                                append("Connection: close\r\n\r\n")
                            }
                            out.write(headers.toByteArray(Charsets.ISO_8859_1))
                            out.write(goodPayload)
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
            val port = server.localPort
            val mirrorAUrl = "http://127.0.0.1:$port/mirror-a/model.ckbf"
            val mirrorBUrl = "http://127.0.0.1:$port/mirror-b/model.ckbf"

            // Case 1: Matching cross-mirror partial resumes cleanly via 4KB overlap check (no full re-download)
            val part1 = File.createTempFile("ckbf_part_ok_", ".part")
            val meta1 = File.createTempFile("ckbf_meta_ok_", ".meta")
            part1.deleteOnExit()
            meta1.deleteOnExit()
            part1.writeBytes(goodPayload.copyOfRange(0, 8192))
            ExternalGramManager.writePartialMeta(
                meta1,
                ExternalGramManager.PartialDownloadMeta(
                    packId = "ckbf_test",
                    sourceUrl = mirrorAUrl,
                    totalBytes = goodPayload.size.toLong(),
                    etag = "\"good-v1\""
                )
            )
            ExternalGramManager.downloadResumableToFile(
                urlStr = mirrorBUrl,
                dest = part1,
                partMetaFile = meta1,
                packId = "ckbf_test",
                fallbackTotalBytes = goodPayload.size.toLong(),
                requireHttps = false
            )
            assertEquals("Expected 1 Range request for matching cross-mirror resume", 1, rangeRequests.get())
            assertEquals("Expected 0 full re-downloads when overlap matched", 0, fullRequests.get())
            assertArrayEquals("Resumed file must be byte-identical to source", goodPayload, part1.readBytes())

            // Case 2: Divergent cross-mirror partial (same size & header, different bytes) MUST NOT splice;
            // overlap check detects mismatch, wipes stale part, and cleanly fetches full file from mirror B.
            rangeRequests.set(0)
            fullRequests.set(0)
            val part2 = File.createTempFile("ckbf_part_bad_", ".part")
            val meta2 = File.createTempFile("ckbf_meta_bad_", ".meta")
            part2.deleteOnExit()
            meta2.deleteOnExit()
            part2.writeBytes(stalePayload.copyOfRange(0, 8192))
            ExternalGramManager.writePartialMeta(
                meta2,
                ExternalGramManager.PartialDownloadMeta(
                    packId = "ckbf_test",
                    sourceUrl = mirrorAUrl,
                    totalBytes = stalePayload.size.toLong(),
                    etag = "" // even without ETag, overlap window catches divergence!
                )
            )
            ExternalGramManager.downloadResumableToFile(
                urlStr = mirrorBUrl,
                dest = part2,
                partMetaFile = meta2,
                packId = "ckbf_test",
                fallbackTotalBytes = goodPayload.size.toLong(),
                requireHttps = false
            )
            assertEquals("Expected initial Range probe before detecting mismatch", 1, rangeRequests.get())
            assertEquals("Expected automatic clean full retry after overlap mismatch", 1, fullRequests.get())
            assertArrayEquals("Cleanly recovered file must match mirror B byte-for-byte", goodPayload, part2.readBytes())

            // Case 3: Corrupted HTML error page saved as partial is wiped before sending Range
            rangeRequests.set(0)
            fullRequests.set(0)
            val part3 = File.createTempFile("ckbf_part_html_", ".part")
            val meta3 = File.createTempFile("ckbf_meta_html_", ".meta")
            part3.deleteOnExit()
            meta3.deleteOnExit()
            part3.writeBytes("<html><body>502 Bad Gateway</body></html>".toByteArray(Charsets.UTF_8))
            ExternalGramManager.writePartialMeta(
                meta3,
                ExternalGramManager.PartialDownloadMeta(packId = "ckbf_test", sourceUrl = mirrorAUrl)
            )
            ExternalGramManager.downloadResumableToFile(
                urlStr = mirrorBUrl,
                dest = part3,
                partMetaFile = meta3,
                packId = "ckbf_test",
                fallbackTotalBytes = goodPayload.size.toLong(),
                requireHttps = false
            )
            assertEquals("HTML partial must be wiped before attempting Range", 0, rangeRequests.get())
            assertEquals("Expected direct full download after wiping HTML partial", 1, fullRequests.get())
            assertArrayEquals(goodPayload, part3.readBytes())
        } finally {
            running.set(false)
            runCatching { server.close() }
            serverThread.join(2000)
        }
    }

    @Test
    fun externalGramHotSwapUsesVersionedFilesWithoutOverwritingOldMmapAndCleansUpOnNextInit() {
        fun makeValidCkbfBytes(seedByte: Byte, entryCount: Int, size: Int = 16384): ByteArray {
            val out = ByteArray(size) { i -> ((i * 29 + seedByte.toInt()) and 0xFF).toByte() }
            val buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
            buf.putInt(0, 0x46424B43) // "CKBF"
            buf.putInt(4, 1) // version 1
            buf.putInt(8, entryCount)
            val arrayLen = (size - 96) / 2
            buf.putInt(12, arrayLen)
            buf.putInt(24, 4)
            buf.putInt(28, arrayLen / 4 - 2)
            buf.putInt(32, (arrayLen / 4 - 2) * 4)
            buf.putInt(36, 4)
            buf.putInt(40, 96)
            return out
        }

        val dir = java.nio.file.Files.createTempDirectory("ck_ext_lm_swap_").toFile()
        try {
            val v1Bytes = makeValidCkbfBytes(seedByte = 11, entryCount = 100)
            val v2Bytes = makeValidCkbfBytes(seedByte = 22, entryCount = 200)
            val v3Bytes = makeValidCkbfBytes(seedByte = 33, entryCount = 300)

            val tmp1 = File(dir, "import1.tmp").apply { writeBytes(v1Bytes) }
            val (file1, count1) = ExternalGramManager.commitValidatedLmFile(
                dir = dir, tmp = tmp1, displayName = "pack-v1.ckbf", packId = "ckbf_60m", nowMs = 1000L
            )
            assertEquals("external_1000.lm", file1.name)
            assertEquals(100, count1)
            assertEquals(file1.absolutePath, PinyinCollocationLm.externalGramPath())
            assertEquals(file1.name, ExternalGramManager.readMeta(File(dir, "external.meta")).activeFileName)

            // Hot-swap to v2: must write to a separate versioned file and NEVER overwrite file1 in place
            val tmp2 = File(dir, "import2.tmp").apply { writeBytes(v2Bytes) }
            val (file2, count2) = ExternalGramManager.commitValidatedLmFile(
                dir = dir, tmp = tmp2, displayName = "pack-v2.ckbf", packId = "ckbf_full", nowMs = 2000L
            )
            assertEquals("external_2000.lm", file2.name)
            assertEquals(200, count2)
            assertTrue("Old mmap-backed file must stay intact on disk during live hot-swap", file1.isFile)
            assertArrayEquals("Old mmap-backed file bytes must NOT be overwritten in place", v1Bytes, file1.readBytes())
            assertArrayEquals(v2Bytes, file2.readBytes())
            assertEquals(file2.absolutePath, PinyinCollocationLm.externalGramPath())
            assertEquals(file2.name, ExternalGramManager.readMeta(File(dir, "external.meta")).activeFileName)

            // Same-millisecond collision must still allocate a distinct filename without overwriting file2
            val tmp3 = File(dir, "import3.tmp").apply { writeBytes(v3Bytes) }
            val (file3, _) = ExternalGramManager.commitValidatedLmFile(
                dir = dir, tmp = tmp3, displayName = "pack-v3.ckbf", packId = "local", nowMs = 2000L
            )
            assertTrue("Collision must allocate a distinct versioned file", file3.name != file2.name && file3.name.startsWith("external_2000_"))
            assertArrayEquals("Previous active file must remain untouched on same-ms swap", v2Bytes, file2.readBytes())
            assertEquals(file3.absolutePath, PinyinCollocationLm.externalGramPath())

            // Simulate next process startup init(): stale files (and legacy external.lm) are cleaned up, active file kept
            val legacyLm = File(dir, "external.lm").apply { writeBytes(v1Bytes) }
            PinyinCollocationLm.clearExternalGram()
            val activeMeta = ExternalGramManager.readMeta(File(dir, "external.meta"))
            assertEquals(file3.name, activeMeta.activeFileName)
            assertEquals(file3.absolutePath, ExternalGramManager.resolveActiveLmFile(dir, activeMeta).absolutePath)
            ExternalGramManager.cleanupStaleLmFiles(dir, activeFileName = file3.name)

            assertTrue("Active versioned file must be preserved", file3.isFile)
            assertFalse("Legacy external.lm should be cleaned on next startup", legacyLm.exists())
            // On Windows JVM, recently mmapped files can occasionally resist immediate delete until GC;
            // verify at least meta/active resolution points strictly to file3 and no overwrite occurred.
            if (!System.getProperty("os.name").orEmpty().lowercase().contains("win")) {
                assertFalse("Stale file1 should be cleaned up", file1.exists())
                assertFalse("Stale file2 should be cleaned up", file2.exists())
            }
        } finally {
            PinyinCollocationLm.clearExternalGram()
            dir.deleteRecursively()
        }
    }

    @Test
    fun repoSignedLatestVersionManifestPassesJavaEcdsaVerification() {
        val manifestFile = listOf(File("docs/latest_version.json"), File("../docs/latest_version.json"))
            .firstOrNull { it.isFile }
            ?: error("Could not locate docs/latest_version.json")
        val body = manifestFile.readText(Charsets.UTF_8)
        val info = AppUpdateChecker.parseStaticManifest(
            body = body,
            currentVersionName = "1.8.0",
            sourceLabel = "repo-manifest"
        )
        assertTrue(info.latestVersion.isNotBlank())
        assertTrue(info.apkSha256.length == 64)
        assertNotNull(info.versionCode)
        assertTrue(info.hasUpdate)
    }
}
