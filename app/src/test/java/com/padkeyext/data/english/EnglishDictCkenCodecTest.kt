package com.padkeyext.data.english

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStreamReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

class EnglishDictCkenCodecTest {

    private fun resolveAsset(name: String): File = listOf(
        File("src/main/assets/$name"),
        File("app/src/main/assets/$name")
    ).first { it.exists() }

    private fun resolveManifest(): File = listOf(
        File("src/main/AndroidManifest.xml"),
        File("app/src/main/AndroidManifest.xml")
    ).first { it.exists() }

    private fun parseReferenceEnglishDict(assetFile: File): LinkedHashMap<String, Int> {
        val map = LinkedHashMap<String, Int>(196_608)
        assetFile.inputStream().use { raw ->
            GZIPInputStream(raw).use { gz ->
                BufferedReader(InputStreamReader(gz, Charsets.UTF_8)).use { reader ->
                    var line = reader.readLine()
                    while (line != null) {
                        val tab = line.indexOf('\t')
                        if (tab > 0) {
                            val word = line.substring(0, tab).trim().lowercase(Locale.ROOT)
                            val freq = line.substring(tab + 1).trim().toIntOrNull() ?: 1
                            if (word.isNotEmpty()) {
                                val prev = map[word]
                                if (prev == null || freq > prev) {
                                    map[word] = freq
                                }
                            }
                        }
                        line = reader.readLine()
                    }
                }
            }
        }
        return map
    }

    private fun referencePrefixTopK(
        refWords: Array<String>,
        refFreqs: IntArray,
        prefix: String,
        limit: Int
    ): List<EnglishWord> {
        val lower = prefix.lowercase(Locale.ROOT)
        val matched = ArrayList<EnglishWord>()
        for (i in refWords.indices) {
            if (refWords[i].startsWith(lower)) {
                matched.add(EnglishWord(refWords[i], refFreqs[i]))
            }
        }
        matched.sortWith { a, b ->
            val fc = b.freq.compareTo(a.freq)
            if (fc != 0) fc else a.word.compareTo(b.word)
        }
        return if (matched.size > limit) matched.subList(0, limit) else matched
    }

    private fun gzipUtf8(text: String): ByteArray {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { it.write(text.toByteArray(Charsets.UTF_8)) }
        return baos.toByteArray()
    }

    @Test
    fun fullBundledEnglishDictMatchesReferenceOracle() {
        val assetFile = resolveAsset("english_dict.bin")
        val refMap = parseReferenceEnglishDict(assetFile)
        val refWords = refMap.keys.toTypedArray().apply { sort() }
        val refFreqs = IntArray(refWords.size) { refMap.getValue(refWords[it]) }
        val expectedSha = assetFile.inputStream().use { EnglishDictCkenCodec.computeSha256(it) }

        val tmpDir = Files.createTempDirectory("cken_full_test_").toFile()
        val ckenFile = File(tmpDir, "english_dict.cken")
        try {
            val compileRes = assetFile.inputStream().use { raw ->
                EnglishDictCkenCodec.compileFromGzipStream(raw, ckenFile)
            }
            assertEquals(refWords.size, compileRes.wordCount)
            assertTrue("Expected >= 150,000 English words, got ${compileRes.wordCount}", compileRes.wordCount >= 150_000)
            assertArrayEquals(expectedSha, compileRes.sourceSha256)
            assertEquals(ckenFile.length().toInt(), compileRes.totalFileSize)

            val mapped = EnglishDictCkenCodec.openMapped(ckenFile, expectedSourceSha256 = expectedSha)
            assertNotNull("Expected freshly compiled CKEN file to map cleanly", mapped)
            mapped!!
            assertEquals(refWords.size, mapped.wordCount)
            assertArrayEquals(expectedSha, mapped.header.sourceSha256)

            // 1. Exact match & frequency parity across 600 evenly sampled words + case-insensitive queries
            val step = maxOf(1, refWords.size / 600)
            for (i in refWords.indices step step) {
                val w = refWords[i]
                val expectedFreq = refFreqs[i]
                assertTrue("Expected exact word '$w'", mapped.isExactWord(w))
                assertTrue("Expected uppercase query '${w.uppercase(Locale.ROOT)}'", mapped.isExactWord(w.uppercase(Locale.ROOT)))
                assertEquals("Freq mismatch for '$w'", expectedFreq, mapped.frequencyOf(w))
                assertEquals("Case-insensitive freq mismatch for '$w'", expectedFreq, mapped.frequencyOf(w.replaceFirstChar { it.uppercaseChar() }))
                val exact = mapped.lookupExact(w)
                assertNotNull(exact)
                assertEquals(w, exact!!.word)
                assertEquals(expectedFreq, exact.freq)
            }

            // Boundary words (first & last) and absent words
            assertEquals(refFreqs.first(), mapped.frequencyOf(refWords.first()))
            assertEquals(refFreqs.last(), mapped.frequencyOf(refWords.last()))
            for (absent in listOf("zzzznotaword", "aaanotaword", "qwertyuiopasdf", "12345", "a'b")) {
                assertFalse(mapped.isExactWord(absent))
                assertEquals(0, mapped.frequencyOf(absent))
                assertNull(mapped.lookupExact(absent))
            }

            // 2. Prefix Top-K parity across 1-char, 2-char, and 3-5 char prefixes
            val prefixes = listOf(
                "a", "e", "s", "t", "z",
                "th", "an", "se", "en", "qu", "zy",
                "env", "sedim", "andro", "comp", "defin", "keyb", "inter", "zznotfound"
            )
            for (p in prefixes) {
                val expectedTop = referencePrefixTopK(refWords, refFreqs, p, limit = 16)
                val actualTop = mapped.lookupPrefix(p, limit = 16)
                assertEquals("Prefix Top-16 mismatch for '$p'", expectedTop, actualTop)
                // Case-insensitive prefix query must match identically
                val upperActual = mapped.lookupPrefix(p.uppercase(Locale.ROOT), limit = 16)
                assertEquals("Uppercase prefix Top-16 mismatch for '$p'", expectedTop, upperActual)
            }

            // 3. forEachInPrefixRange parity
            for (p in listOf("sedim", "andro", "qu")) {
                val expectedRange = ArrayList<Pair<String, Int>>()
                for (i in refWords.indices) {
                    if (refWords[i].startsWith(p)) {
                        expectedRange.add(refWords[i] to refFreqs[i])
                        if (expectedRange.size >= 500) break
                    }
                }
                val actualRange = ArrayList<Pair<String, Int>>()
                mapped.forEachInPrefixRange(p, maxScan = 500) { w, f -> actualRange.add(w to f) }
                assertEquals("Prefix range scan mismatch for '$p'", expectedRange, actualRange)
            }
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun preservesOriginalCasingWithCaseInsensitiveLookup() {
        val sampleLines = sequenceOf(
            "iPhone\t500000",
            "GitHub\t400000",
            "macOS\t300000",
            "NASA\t250000",
            "hello\t900000",
            "Hello\t1000", // duplicate lowercase with lower freq: must keep "hello"
            "JavaScript\t350000",
            "ipad\t100",
            "iPad\t450000" // duplicate lowercase with higher freq: must keep "iPad"
        )
        val tmpDir = Files.createTempDirectory("cken_case_test_").toFile()
        val ckenFile = File(tmpDir, "casing.cken")
        try {
            val res = EnglishDictCkenCodec.compileFromLines(sampleLines, ckenFile)
            assertEquals(7, res.wordCount)

            val mapped = EnglishDictCkenCodec.openMapped(ckenFile)!!
            assertEquals("iPhone", mapped.lookupExact("iphone")?.word)
            assertEquals("iPhone", mapped.lookupExact("IPHONE")?.word)
            assertEquals("iPhone", mapped.lookupExact("iPhone")?.word)
            assertEquals(500_000, mapped.frequencyOf("iphone"))

            assertEquals("GitHub", mapped.lookupExact("github")?.word)
            assertEquals("macOS", mapped.lookupExact("MACOS")?.word)
            assertEquals("NASA", mapped.lookupExact("nasa")?.word)
            assertEquals("hello", mapped.lookupExact("HELLO")?.word)
            assertEquals(900_000, mapped.frequencyOf("Hello"))
            assertEquals("iPad", mapped.lookupExact("ipad")?.word)
            assertEquals(450_000, mapped.frequencyOf("IPAD"))

            val ipTop = mapped.lookupPrefix("IP", limit = 8)
            assertEquals(listOf(EnglishWord("iPhone", 500_000), EnglishWord("iPad", 450_000)), ipTop)

            // forEachInPrefixRange emits lowercase words for typo DP compatibility
            val scanned = ArrayList<Pair<String, Int>>()
            mapped.forEachInPrefixRange("ip") { w, f -> scanned.add(w to f) }
            assertEquals(listOf("ipad" to 450_000, "iphone" to 500_000), scanned)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun corruptedTruncatedVersionOrHashMismatchAutoRebuilds() {
        val rawGz = gzipUtf8(
            "apple\t5000\n" +
                "application\t3000\n" +
                "GitHub\t8000\n" +
                "banana\t4000\n"
        )
        val sha = EnglishDictCkenCodec.computeSha256(ByteArrayInputStream(rawGz))
        val tmpDir = Files.createTempDirectory("cken_corrupt_test_").toFile()
        try {
            // Case 1: Truncated file
            val truncFile = File(tmpDir, "trunc.cken")
            EnglishDictCkenCodec.compileFromGzipStream(ByteArrayInputStream(rawGz), truncFile, sha)
            val fullBytes = truncFile.readBytes()
            truncFile.writeBytes(fullBytes.copyOf(fullBytes.size - 8))
            assertNull("Truncated CKEN must fail validation", EnglishDictCkenCodec.openMapped(truncFile, sha))

            val rebuiltCount = EnglishDictIndex.loadOrBuildCkenCacheForTest(truncFile, sha) {
                ByteArrayInputStream(rawGz)
            }
            assertEquals(4, rebuiltCount)
            assertTrue(EnglishDictIndex.isUsingMappedDict())
            assertEquals(8000, EnglishDictIndex.frequencyOf("github"))

            // Case 2: Wrong version in header (with recomputed CRC would still fail version check)
            val badVerFile = File(tmpDir, "badver.cken")
            val verBytes = fullBytes.copyOf()
            ByteBuffer.wrap(verBytes).order(ByteOrder.LITTLE_ENDIAN).putInt(4, 99)
            badVerFile.writeBytes(verBytes)
            assertNull("Wrong version CKEN must fail validation", EnglishDictCkenCodec.openMapped(badVerFile, sha))
            assertEquals(4, EnglishDictIndex.loadOrBuildCkenCacheForTest(badVerFile, sha) { ByteArrayInputStream(rawGz) })

            // Case 3: Corrupted footer magic
            val badFooterFile = File(tmpDir, "badfooter.cken")
            val footerBytes = fullBytes.copyOf()
            footerBytes[footerBytes.size - 1] = (footerBytes[footerBytes.size - 1].toInt() xor 0xFF).toByte()
            badFooterFile.writeBytes(footerBytes)
            assertNull("Corrupted footer CKEN must fail validation", EnglishDictCkenCodec.openMapped(badFooterFile, sha))
            assertEquals(4, EnglishDictIndex.loadOrBuildCkenCacheForTest(badFooterFile, sha) { ByteArrayInputStream(rawGz) })

            // Case 4: Source SHA-256 mismatch triggers rebuild
            val staleFile = File(tmpDir, "stale.cken")
            val oldSha = ByteArray(32) { 0x11 }
            EnglishDictCkenCodec.compileFromGzipStream(ByteArrayInputStream(rawGz), staleFile, oldSha)
            assertNull("SHA-256 mismatch must reject stale cache", EnglishDictCkenCodec.openMapped(staleFile, sha))
            assertEquals(4, EnglishDictIndex.loadOrBuildCkenCacheForTest(staleFile, sha) { ByteArrayInputStream(rawGz) })
            assertNotNull("Rebuilt cache must open with new SHA-256", EnglishDictCkenCodec.openMapped(staleFile, sha))
        } finally {
            // Restore real English dictionary so other tests in the same JVM stay consistent
            resolveAsset("english_dict.bin").inputStream().use { EnglishDictIndex.loadFromStreamForTest(it) }
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun englishDictAndBigramReleaseAndReloadLifecycle() {
        val dictAsset = resolveAsset("english_dict.bin")
        val bigramAsset = resolveAsset("english_bigram.bin")
        try {
            dictAsset.inputStream().use { EnglishDictIndex.loadFromStreamForTest(it) }
            assertTrue(EnglishDictIndex.isLoaded())
            assertTrue(EnglishDictIndex.isUsingMappedDict())
            assertTrue(EnglishDictIndex.lookupPrefix("a", 8).isNotEmpty())
            EnglishDictIndex.clearPrefixCache()
            assertTrue(EnglishDictIndex.lookupPrefix("a", 8).isNotEmpty())

            EnglishDictIndex.release()
            assertFalse(EnglishDictIndex.isLoaded())
            assertEquals(0, EnglishDictIndex.loadedCount.value)
            assertFalse(EnglishDictIndex.isExactWord("hello"))
            assertTrue(EnglishDictIndex.lookupPrefix("he", 8).isEmpty())

            dictAsset.inputStream().use { EnglishDictIndex.loadFromStreamForTest(it) }
            assertTrue(EnglishDictIndex.isLoaded())
            assertTrue(EnglishDictIndex.isExactWord("hello"))

            // Compact primitive-array EnglishBigramIndex parity & lifecycle
            val refBigrams = LinkedHashMap<String, List<String>>(20_000)
            bigramAsset.inputStream().use { raw ->
                GZIPInputStream(raw).use { gz ->
                    BufferedReader(InputStreamReader(gz, Charsets.UTF_8)).use { reader ->
                        var line = reader.readLine()
                        while (line != null) {
                            val tab = line.indexOf('\t')
                            if (tab > 0 && tab + 1 < line.length) {
                                refBigrams[line.substring(0, tab)] = line.substring(tab + 1).split(' ')
                            }
                            line = reader.readLine()
                        }
                    }
                }
            }

            bigramAsset.inputStream().use { EnglishBigramIndex.loadFromStreamForTest(it) }
            assertTrue(EnglishBigramIndex.isLoaded())
            assertEquals(refBigrams.size, EnglishBigramIndex.triggerCount())

            val keys = refBigrams.keys.toList()
            val step = maxOf(1, keys.size / 500)
            for (i in keys.indices step step) {
                val k = keys[i]
                assertEquals("Bigram mismatch for '$k'", refBigrams.getValue(k), EnglishBigramIndex.lookupNextWords(k)?.toList())
            }
            for (probe in listOf("i", "good", "looking", "thank", "the", "a", keys.first(), keys.last())) {
                assertEquals(refBigrams[probe], EnglishBigramIndex.lookupNextWords(probe)?.toList())
            }
            assertNull(EnglishBigramIndex.lookupNextWords("zzzz_not_a_trigger"))

            EnglishBigramIndex.release()
            assertFalse(EnglishBigramIndex.isLoaded())
            assertEquals(0, EnglishBigramIndex.triggerCount())
            assertNull(EnglishBigramIndex.lookupNextWords("good"))

            bigramAsset.inputStream().use { EnglishBigramIndex.loadFromStreamForTest(it) }
            assertTrue(EnglishBigramIndex.isLoaded())
            assertEquals(refBigrams.size, EnglishBigramIndex.triggerCount())
            assertEquals(refBigrams["good"], EnglishBigramIndex.lookupNextWords("good")?.toList())
        } finally {
            if (!EnglishDictIndex.isLoaded()) {
                dictAsset.inputStream().use { EnglishDictIndex.loadFromStreamForTest(it) }
            }
        }
    }

    @Test
    fun androidManifestDoesNotRequestLargeHeap() {
        val manifestText = resolveManifest().readText(Charsets.UTF_8)
        assertFalse(
            "AndroidManifest.xml must not contain android:largeHeap=\"true\"",
            manifestText.contains("largeHeap")
        )
    }
}
