package com.padkeyext.data.pinyin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

class ExtensionDictSecurityTest {

    @Test
    fun catalogPinsEverySourceToImmutableRefWithValidSha256() {
        val hex64 = Regex("^[0-9a-f]{64}$")
        val rawPinnedSha = Regex("^https://raw\\.githubusercontent\\.com/[^/]+/[^/]+/[0-9a-f]{40}/.+$")
        val releasePinnedTag = Regex("^https://github\\.com/[^/]+/[^/]+/releases/download/(?!latest/)[^/]+/.+$")

        assertTrue("Catalog must not be empty", ExtensionDictManager.catalog.isNotEmpty())
        for (pack in ExtensionDictManager.catalog) {
            assertTrue("Pack ${pack.id} must declare at least one pinned source", pack.sources.isNotEmpty())
            for (src in pack.sources) {
                assertTrue(
                    "Source URL for ${pack.id} must be pinned to 40-hex commit SHA or explicit release tag: ${src.url}",
                    rawPinnedSha.matches(src.url) || releasePinnedTag.matches(src.url)
                )
                assertFalse(
                    "Source URL for ${pack.id} must not point to floating /main/ or /master/: ${src.url}",
                    src.url.contains("/main/") || src.url.contains("/master/") || src.url.contains("/releases/latest")
                )
                assertTrue(
                    "Source for ${pack.id} must carry 64-hex expectedSha256, got '${src.expectedSha256}'",
                    hex64.matches(src.expectedSha256)
                )
                assertTrue(src.maxBytes in 1..ExtensionDictCatalog.MAX_DOWNLOAD_TEXT_BYTES)
            }
        }
    }

    @Test
    fun downloadVerifiedSourceRejectsSha256MismatchAndFallsBackToGoodMirror() {
        val goodBytes = "人工智能\tren gong zhi neng\t5000\n".toByteArray(Charsets.UTF_8)
        val tamperedBytes = "被投毒词\tren gong zhi neng\t5000\n".toByteArray(Charsets.UTF_8)
        val goodSha = ExtensionDictCatalog.computeSha256(goodBytes)
        val source = ExtDictSource(
            url = "https://raw.githubusercontent.com/example/repo/0123456789abcdef0123456789abcdef01234567/test.dict.yaml",
            expectedSha256 = goodSha,
            maxBytes = 4096
        )

        val visited = mutableListOf<String>()
        val result = ExtensionDictManager.downloadVerifiedSource(
            source = source,
            candidates = listOf("https://bad-mirror.example/test", "https://good-mirror.example/test"),
            fetcher = { url, _ ->
                visited.add(url)
                if (url.contains("bad-mirror")) tamperedBytes else goodBytes
            }
        )
        assertEquals(listOf("https://bad-mirror.example/test", "https://good-mirror.example/test"), visited)
        assertEquals(goodSha, ExtensionDictCatalog.computeSha256(result))

        // When all mirrors fail SHA-256 verification, must throw IntegrityCheckException
        try {
            ExtensionDictManager.downloadVerifiedSource(
                source = source,
                candidates = listOf("https://bad1.example/test", "https://bad2.example/test"),
                fetcher = { _, _ -> tamperedBytes }
            )
            fail("Expected IntegrityCheckException when SHA-256 does not match")
        } catch (_: ExtensionDictCatalog.IntegrityCheckException) {
            // Expected
        }
    }

    @Test
    fun downloadVerifiedSourceAndBoundedStreamRejectOversizedPayloads() {
        val oversized = ByteArray(2048) { 'a'.code.toByte() }
        val source = ExtDictSource(
            url = "https://raw.githubusercontent.com/example/repo/0123456789abcdef0123456789abcdef01234567/huge.dict.yaml",
            expectedSha256 = ExtensionDictCatalog.computeSha256(oversized),
            maxBytes = 1024
        )

        // Direct bounded reader rejects streaming payload over maxBytes
        try {
            ExtensionDictCatalog.readBytesBounded(ByteArrayInputStream(oversized), maxBytes = 1024)
            fail("Expected IOException when stream exceeds maxBytes")
        } catch (_: IOException) {
            // Expected
        }

        // downloadVerifiedSource rejects oversized bytes even if SHA matches
        try {
            ExtensionDictManager.downloadVerifiedSource(
                source = source,
                candidates = listOf("https://mirror.example/huge"),
                fetcher = { _, _ -> oversized }
            )
            fail("Expected IOException when downloaded bytes exceed source.maxBytes")
        } catch (_: IOException) {
            // Expected
        }
    }

    @Test
    fun parseRimeOrWordListEnforcesLineCountAndLineLengthLimits() {
        val out = LinkedHashMap<String, Pair<Int, String>>()

        // Excessive line count rejected
        val manyLines = (1..25).joinToString("\n") { "测试词$it\tce shi ci\t100" }
        try {
            ExtensionDictManager.parseRimeOrWordListIntoWithAbbr(
                rawText = manyLines,
                out = out,
                maxLines = 10,
                maxLineLength = 512
            )
            fail("Expected IOException when line count exceeds maxLines")
        } catch (_: IOException) {
            // Expected
        }

        // Excessive single line length rejected
        out.clear()
        val hugeLine = "测试\t" + "a".repeat(300)
        try {
            ExtensionDictManager.parseRimeOrWordListIntoWithAbbr(
                rawText = hugeLine,
                out = out,
                maxLines = 100,
                maxLineLength = 128
            )
            fail("Expected IOException when a single line exceeds maxLineLength")
        } catch (_: IOException) {
            // Expected
        }

        // Normal payload within bounds parses cleanly
        out.clear()
        ExtensionDictManager.parseRimeOrWordListIntoWithAbbr(
            rawText = "人工智能\tren gong zhi neng\t5000\n量子计算\tliang zi ji suan\t3000\n",
            out = out,
            maxLines = 100,
            maxLineLength = 256
        )
        assertEquals(2, out.size)
        assertEquals(5000 to "rgzn", out["rengongzhineng\t人工智能"])
    }
}
