package com.padkeyext.data.symbol

import com.padkeyext.data.prefs.PadKeySettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream

class RadicalDictCkrdCodecTest {

    private val strictSettings = PadKeySettings(
        fuzzyRetroflex = false,
        fuzzyNasal = false,
        fuzzyInitialNLFR = false
    )

    private val fuzzyAllSettings = PadKeySettings(
        fuzzyRetroflex = true,
        fuzzyNasal = true,
        fuzzyInitialNLFR = true
    )

    private fun findAsset(name: String): File = listOf(
        File("src/main/assets/$name"),
        File("app/src/main/assets/$name")
    ).first { it.exists() }

    private fun gzipBytes(text: String): ByteArray {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { it.write(text.toByteArray(Charsets.UTF_8)) }
        return baos.toByteArray()
    }

    @After
    fun tearDown() {
        RadicalDictIndex.glyphChecker = null
        RadicalDictIndex.release()
    }

    @Test
    fun realAssetCompileAndMmapMatchesInMemoryParityAcrossAllQueries() {
        val tmpDir = Files.createTempDirectory("ckrd_real_parity_").toFile()
        try {
            val asset = findAsset("radical_pinyin.bin")
            val assetSize = asset.length().toInt()
            val ckrdFile = File(tmpDir, "radical_real_v1.ckrd")

            // 1. Capture ground truth from in-memory gzip loader
            asset.inputStream().use { RadicalDictIndex.loadFromGzipStreamForTest(it) }
            assertFalse(RadicalDictIndex.isUsingMappedDictForTest())
            val memCount = RadicalDictIndex.loadedCount.value
            assertTrue("Expected >130K radical records, got $memCount", memCount > 130_000)

            val pinyinProbeChars = listOf("林", "淋", "焚", "爨", "蠿", "河", "打", "病", "好", "绿", "𢘃", "不存在")
            val expectedPinyins = pinyinProbeChars.associateWith { RadicalDictIndex.lookupPinyin(it) }

            val queryCases = listOf(
                "linhuo" to strictSettings,
                "xingmu" to strictSettings,
                "xingmu" to fuzzyAllSettings,
                "2chong" to strictSettings,
                "2chong" to fuzzyAllSettings,
                "muvlin" to strictSettings,
                "muvlin" to fuzzyAllSettings,
                "shuimuvlin" to strictSettings,
                "huolin" to strictSettings,
                "tonglin" to strictSettings,
                "linh" to strictSettings,
                "mu" to strictSettings,
                "m" to strictSettings,
                "sandianshuike" to strictSettings,
                "muvli" to strictSettings
            )
            val expectedSearchResults = queryCases.map { (q, s) ->
                RadicalDictIndex.search(q, emptyMap(), settings = s)
            }

            // 2. Compile real radical_pinyin.bin -> CKRD v1 & openMapped
            val compiled = asset.inputStream().use {
                RadicalDictCkrdCodec.compileFromGzipStream(it, sourceAssetSize = assetSize, targetFile = ckrdFile)
            }
            assertEquals(memCount, compiled.recordCount)
            assertTrue(ckrdFile.isFile && ckrdFile.length() == compiled.totalFileSize.toLong())

            val mapped = RadicalDictCkrdCodec.openMapped(ckrdFile, expectedSourceSize = assetSize)
            assertNotNull(mapped)
            mapped!!
            assertEquals(memCount, mapped.recordCount)
            assertEquals(assetSize, mapped.sourceAssetSize)
            assertTrue(mapped.partCount("mu") > 1000)
            assertTrue(mapped.partCount("huo") > 1000)
            assertEquals(0, mapped.partCount("nonexistent_part_xyz"))
            val linPrefixKeys = mapped.plainPinyinKeysWithPrefix("lin")
            assertEquals(listOf("lin", "ling"), linPrefixKeys)

            // 3. Mount mapped CKRD into RadicalDictIndex & assert 100% parity
            RadicalDictIndex.loadFromMappedForTest(mapped, ckrdFile.name)
            assertTrue(RadicalDictIndex.isUsingMappedDictForTest())
            assertEquals(memCount, RadicalDictIndex.loadedCount.value)

            for ((ch, expPy) in expectedPinyins) {
                assertEquals("lookupPinyin mismatch for '$ch'", expPy, RadicalDictIndex.lookupPinyin(ch))
            }
            assertTrue(RadicalDictIndex.lookupPinyin("林").isNotEmpty())
            assertEquals("", RadicalDictIndex.lookupPinyin("不存在"))

            for (i in queryCases.indices) {
                val (q, s) = queryCases[i]
                val actual = RadicalDictIndex.search(q, emptyMap(), settings = s)
                assertEquals("Search parity mismatch for query='$q' fuzzy=${s.fuzzyNasal}", expectedSearchResults[i], actual)
            }

            // Explicit sanity checks on key queries
            val linHuoSyms = RadicalDictIndex.search("linhuo", emptyMap(), settings = strictSettings).map { it.symbol }
            assertEquals("焚", linHuoSyms.firstOrNull())
            assertTrue("爨" in linHuoSyms.take(15))
            assertTrue("爨" in RadicalDictIndex.search("xingmu", emptyMap(), settings = fuzzyAllSettings).take(10).map { it.symbol })
            assertTrue("蠿" in RadicalDictIndex.search("2chong", emptyMap(), settings = strictSettings).map { it.symbol })
            assertTrue("林" in RadicalDictIndex.search("muvlin", emptyMap(), settings = strictSettings).take(10).map { it.symbol })
        } finally {
            cleanupTempDir(tmpDir)
        }
    }

    @Test
    fun corruptedOrMismatchedCkrdSafelyReturnsNull() {
        val tmpDir = Files.createTempDirectory("ckrd_corrupt_").toFile()
        try {
            val sampleTsv = (
                "林\tmu'mu\t1000\tlín\n" +
                    "焚\tlin'huo\t800\tfén\n" +
                    "淋\tshui'lin\t900\tlín/lìn\n" +
                    "霖\tyu'lin\t600\tlín\n" +
                    "陵\ter'tu'ba'wen\t500\tlíng\n"
                )
            val gzBytes = gzipBytes(sampleTsv)
            val expectedSize = gzBytes.size

            fun buildValid(name: String): File {
                val f = File(tmpDir, "$name.ckrd")
                RadicalDictCkrdCodec.compileFromGzipStream(gzBytes.inputStream(), expectedSize, f)
                return f
            }

            // Missing file -> null
            assertNull(RadicalDictCkrdCodec.openMapped(File(tmpDir, "missing.ckrd")))

            // sourceAssetSize mismatch -> null (exact match -> non-null)
            val sizeFile = buildValid("size_check")
            assertNull(RadicalDictCkrdCodec.openMapped(sizeFile, expectedSourceSize = expectedSize + 1))
            assertNotNull(RadicalDictCkrdCodec.openMapped(sizeFile, expectedSourceSize = expectedSize))
            assertNotNull(RadicalDictCkrdCodec.openMapped(sizeFile, expectedSourceSize = 0))

            // Wrong header magic -> null
            val badMagic = buildValid("bad_magic")
            RandomAccessFile(badMagic, "rw").use { raf ->
                raf.seek(0)
                raf.writeInt(0x12345678)
            }
            assertNull(RadicalDictCkrdCodec.openMapped(badMagic, expectedSize))

            // Unsupported version -> null
            val badVer = buildValid("bad_version")
            RandomAccessFile(badVer, "rw").use { raf ->
                raf.seek(4)
                raf.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(99).array())
            }
            assertNull(RadicalDictCkrdCodec.openMapped(badVer, expectedSize))

            // Corrupted Header CRC-32 -> null
            val badCrc = buildValid("bad_crc")
            RandomAccessFile(badCrc, "rw").use { raf ->
                raf.seek(56)
                val b = raf.read()
                raf.seek(56)
                raf.write(b xor 0xFF)
            }
            assertNull(RadicalDictCkrdCodec.openMapped(badCrc, expectedSize))

            // Truncated file (smaller than header + mid-body truncation) -> null
            val truncShort = buildValid("trunc_short")
            RandomAccessFile(truncShort, "rw").use { it.setLength(32L) }
            assertNull(RadicalDictCkrdCodec.openMapped(truncShort, expectedSize))

            val truncBody = buildValid("trunc_body")
            RandomAccessFile(truncBody, "rw").use { it.setLength(it.length() - 8L) }
            assertNull(RadicalDictCkrdCodec.openMapped(truncBody, expectedSize))

            // Corrupted trailing footer magic -> null
            val badFooter = buildValid("bad_footer")
            RandomAccessFile(badFooter, "rw").use { raf ->
                raf.seek(raf.length() - 4L)
                raf.write(byteArrayOf(0, 0, 0, 0))
            }
            assertNull(RadicalDictCkrdCodec.openMapped(badFooter, expectedSize))

            // Empty valid TSV compiles & opens safely
            val emptyFile = File(tmpDir, "empty.ckrd")
            val emptyRes = RadicalDictCkrdCodec.compileFromLines(emptySequence(), 123, emptyFile)
            assertEquals(0, emptyRes.recordCount)
            val emptyMapped = RadicalDictCkrdCodec.openMapped(emptyFile, expectedSourceSize = 123)
            assertNotNull(emptyMapped)
            assertEquals("", emptyMapped!!.lookupPinyin("林"))
            assertEquals(0, emptyMapped.partCount("mu"))
            assertTrue(emptyMapped.plainPinyinKeysWithPrefix("li").isEmpty())
        } finally {
            cleanupTempDir(tmpDir)
        }
    }

    @Test
    fun versionedCacheLifecycleReleaseAndConcurrentReadsAreSafe() {
        val tmpDir = Files.createTempDirectory("ckrd_lifecycle_").toFile()
        val cacheDir = File(tmpDir, "radical_dict_cache").apply { mkdirs() }
        val executor = Executors.newFixedThreadPool(8)
        try {
            val sampleV1 = (
                "林\tmu'mu\t1000\tlín\n" +
                    "焚\tlin'huo\t900\tfén\n" +
                    "淋\tshui'lin\t850\tlín/lìn\n" +
                    "蠿\tchong'chong'mu\t700\tzhuó\n" +
                    "爨\tjiu'tong'lin'da'huo\t600\tcuàn\n" +
                    "爨\tjiu'tong'mu'mu'da'huo\t600\tcuàn\n"
                )
            val gzV1 = gzipBytes(sampleV1)

            // Seed a stale unmapped cache file
            val stale = File(cacheDir, "radical_v1_1_1.ckrd").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            assertTrue(stale.exists())

            // Cold start compiles and mounts CKRD mmap
            val count1 = RadicalDictIndex.loadOrBuildCkrdCacheForTest(cacheDir, gzV1.size) { gzV1.inputStream() }
            assertEquals(6, count1)
            assertTrue(RadicalDictIndex.isLoaded())
            assertTrue(RadicalDictIndex.isUsingMappedDictForTest())
            assertEquals(6, RadicalDictIndex.loadedCount.value)
            val firstCacheName = RadicalDictIndex.activeCacheFileNameForTest()
            assertNotNull(firstCacheName)
            assertFalse("Stale cache file should be cleaned up", stale.exists())

            // release() clears state cleanly and queries safely return empty
            RadicalDictIndex.release()
            assertFalse(RadicalDictIndex.isLoaded())
            assertFalse(RadicalDictIndex.isUsingMappedDictForTest())
            assertEquals(0, RadicalDictIndex.loadedCount.value)
            assertNull(RadicalDictIndex.activeCacheFileNameForTest())
            assertTrue(RadicalDictIndex.search("linhuo", emptyMap(), settings = strictSettings).isEmpty())
            assertEquals("", RadicalDictIndex.lookupPinyin("林"))

            // Warm reload after release() reuses existing valid CKRD without invoking gzip stream
            var streamOpens = 0
            val count2 = RadicalDictIndex.loadOrBuildCkrdCacheForTest(cacheDir, gzV1.size) {
                streamOpens++
                gzV1.inputStream()
            }
            assertEquals(6, count2)
            assertEquals("Warm reload should hit existing CKRD cache without recompiling", 0, streamOpens)
            assertEquals(firstCacheName, RadicalDictIndex.activeCacheFileNameForTest())
            assertTrue(RadicalDictIndex.isUsingMappedDictForTest())
            assertEquals("lín", RadicalDictIndex.lookupPinyin("林"))
            assertEquals("焚", RadicalDictIndex.search("linhuo", emptyMap(), settings = strictSettings).firstOrNull()?.symbol)

            // Source size change allocates a new versioned file (anti-SIGBUS)
            val gzV2 = gzipBytes(sampleV1 + "森\tmu'mu'mu\t950\tsēn\n")
            val count3 = RadicalDictIndex.loadOrBuildCkrdCacheForTest(cacheDir, gzV2.size) { gzV2.inputStream() }
            assertEquals(7, count3)
            val secondCacheName = RadicalDictIndex.activeCacheFileNameForTest()
            assertNotNull(secondCacheName)
            assertNotEquals("Updated source must allocate new versioned cache filename", firstCacheName, secondCacheName)
            assertEquals("sēn", RadicalDictIndex.lookupPinyin("森"))

            // Concurrent thread-safe queries over ByteBuffer.duplicate()
            val gate = CountDownLatch(1)
            val futures = (0 until 8).map {
                executor.submit(Callable {
                    gate.await(5, TimeUnit.SECONDS)
                    repeat(200) { iter ->
                        assertEquals("lín", RadicalDictIndex.lookupPinyin("林"))
                        assertEquals("cuàn", RadicalDictIndex.lookupPinyin("爨"))
                        val q = when (iter % 4) {
                            0 -> "linhuo"
                            1 -> "2chong"
                            2 -> "muvlin"
                            else -> "xingmu"
                        }
                        val res = RadicalDictIndex.search(q, emptyMap(), settings = strictSettings)
                        assertTrue("Expected non-empty result for $q", res.isNotEmpty())
                    }
                })
            }
            gate.countDown()
            futures.forEach { it.get(15, TimeUnit.SECONDS) }
        } finally {
            executor.shutdownNow()
            RadicalDictIndex.release()
            cleanupTempDir(tmpDir)
        }
    }

    private fun cleanupTempDir(dir: File) {
        dir.walkBottomUp().forEach { it.deleteOnExit() }
        dir.deleteRecursively()
    }
}
