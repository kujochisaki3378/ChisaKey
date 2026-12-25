package com.padkeyext.data.japanese

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

class JapaneseDictIndexCkjdTest {

    private fun findAsset(name: String): File = listOf(
        File("src/main/assets/$name"),
        File("app/src/main/assets/$name")
    ).first { it.exists() }

    private fun gzipUtf8(text: String): ByteArray {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { it.write(text.toByteArray(Charsets.UTF_8)) }
        return baos.toByteArray()
    }

    private fun restoreRealJapaneseAssets() {
        findAsset("japanese_dict.bin").inputStream().use {
            JapaneseDictIndex.loadFromStreamForTest(it)
        }
        findAsset("japanese_conn.bin").inputStream().use {
            JapaneseDictIndex.loadConnectionFromStreamForTest(it)
        }
        findAsset("japanese_single_kanji.bin").inputStream().use {
            JapaneseDictIndex.loadSingleKanjiFromStreamForTest(it)
        }
    }

    private fun sampleReadingsFromAsset(dictFile: File, maxSamples: Int): List<String> {
        val unique = ArrayList<String>(maxSamples)
        var lineIdx = 0
        var lastReading = ""
        GZIPInputStream(dictFile.inputStream()).use { gz ->
            gz.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    val tab = line.indexOf('\t')
                    if (tab <= 0) continue
                    val reading = line.substring(0, tab).trim()
                    if (reading.isEmpty() || reading == lastReading) continue
                    lastReading = reading
                    if (lineIdx % 397 == 0) {
                        unique.add(reading)
                        if (unique.size >= maxSamples) break
                    }
                    lineIdx++
                }
            }
        }
        return unique
    }

    @Test
    fun ckjdMmapMatchesLegacyStreamIndex100PercentForExactPrefixAndViterbi() {
        val dictFile = findAsset("japanese_dict.bin")
        val connFile = findAsset("japanese_conn.bin")
        val singleKanjiFile = findAsset("japanese_single_kanji.bin")
        val tmpDir = Files.createTempDirectory("ckjd_parity_").toFile()
        val ckjdFile = File(tmpDir, "japanese_dict_v1.ckjd")

        try {
            // 1. Load legacy in-memory stream index and capture baseline results
            dictFile.inputStream().use { JapaneseDictIndex.loadFromStreamForTest(it) }
            connFile.inputStream().use { JapaneseDictIndex.loadConnectionFromStreamForTest(it) }
            singleKanjiFile.inputStream().use { JapaneseDictIndex.loadSingleKanjiFromStreamForTest(it) }
            assertFalse(JapaneseDictIndex.isUsingMappedDictForTest())
            val legacyCount = JapaneseDictIndex.loadedCount.value
            assertTrue("Expected >= 200k entries, got $legacyCount", legacyCount >= 200_000)

            val fixedExactReadings = listOf(
                "",
                "ぁ",
                "あ",
                "あぁ",
                "にほん",
                "にほんご",
                "とうきょう",
                "ありがとう",
                "こんぴゅーたー",
                "かいぎしつ",
                "わたし",
                "べんきょう",
                "ち",
                "ん",
                "存在しないよみ"
            )
            val sampledReadings = sampleReadingsFromAsset(dictFile, maxSamples = 500)
            val allExactReadings = (fixedExactReadings + sampledReadings).distinct()
            val expectedExact = allExactReadings.associateWith { JapaneseDictIndex.lookupExact(it) }

            val prefixQueries = listOf(
                "あ" to 12,
                "あぁ" to 12,
                "ああ" to 12,
                "にほん" to 12,
                "にほん" to 4,
                "とう" to 12,
                "あり" to 8,
                "かい" to 12,
                "わた" to 12,
                "こんぴゅ" to 8,
                "べんき" to 12,
                "にほん" to 0,
                "zzzz" to 12
            )
            val expectedPrefix = prefixQueries.map { (p, lim) ->
                Triple(p, lim, JapaneseDictIndex.lookupPrefix(p, lim))
            }

            val romajiQueries = listOf(
                "nihongo",
                "toukyou",
                "watashihanihongogasuki",
                "taberarenakatta",
                "benkyoushiteimasu",
                "konpyu-ta-",
                "kaigishitsu"
            )
            val expectedEngine = romajiQueries.associateWith { JapaneseEngine.queryAll(it).candidates }

            // 2. Build CKJD v1 file from real gzip asset and mmap it
            val builtCount = dictFile.inputStream().use { stream ->
                JapaneseDictIndex.buildCkjdFile(stream, ckjdFile, sourceAssetSize = dictFile.length().toInt())
            }
            assertEquals(legacyCount, builtCount)
            assertTrue(ckjdFile.isFile && ckjdFile.length() > JapaneseDictIndex.HEADER_SIZE)
            // Ensure no temporary section files leaked
            assertEquals(listOf("japanese_dict_v1.ckjd"), tmpDir.list()?.toList())

            val mapStartNs = System.nanoTime()
            val mappedCount = JapaneseDictIndex.loadFromCkjdFileForTest(
                ckjdFile,
                expectedSourceAssetSize = dictFile.length().toInt()
            )
            val mapElapsedMs = (System.nanoTime() - mapStartNs) / 1_000_000.0
            assertEquals(legacyCount, mappedCount)
            assertEquals(legacyCount, JapaneseDictIndex.loadedCount.value)
            assertTrue(JapaneseDictIndex.isUsingMappedDictForTest())
            assertTrue("Expected fast mmap load, took ${mapElapsedMs}ms", mapElapsedMs < 500.0)

            // 3. Assert 100% exact parity across all exact, prefix, and Viterbi engine queries
            for ((reading, expected) in expectedExact) {
                assertEquals(
                    "Exact mismatch for reading='$reading'",
                    expected,
                    JapaneseDictIndex.lookupExact(reading)
                )
            }
            for ((prefix, limit, expected) in expectedPrefix) {
                assertEquals(
                    "Prefix mismatch for prefix='$prefix', limit=$limit",
                    expected,
                    JapaneseDictIndex.lookupPrefix(prefix, limit)
                )
            }
            for ((romaji, expected) in expectedEngine) {
                assertEquals(
                    "JapaneseEngine mismatch for romaji='$romaji'",
                    expected,
                    JapaneseEngine.queryAll(romaji).candidates
                )
            }

            // 4. Verify release() clears mmap references cleanly and reload restores queries
            JapaneseDictIndex.release()
            assertFalse(JapaneseDictIndex.isUsingMappedDictForTest())
            assertEquals(0, JapaneseDictIndex.loadedCount.value)
            assertTrue(JapaneseDictIndex.lookupExact("にほんご").isEmpty())
            assertTrue(JapaneseDictIndex.lookupPrefix("にほん").isEmpty())

            val reloadedCount = JapaneseDictIndex.loadFromCkjdFileForTest(
                ckjdFile,
                expectedSourceAssetSize = dictFile.length().toInt()
            )
            assertEquals(legacyCount, reloadedCount)
            assertTrue(JapaneseDictIndex.isUsingMappedDictForTest())
            assertEquals(expectedExact["にほんご"], JapaneseDictIndex.lookupExact("にほんご"))
        } finally {
            restoreRealJapaneseAssets()
            tmpDir.listFiles()?.forEach { it.deleteOnExit() }
            tmpDir.deleteOnExit()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun corruptedHeaderFooterTruncationAndStaleSizeAutoRebuildCkjdCache() {
        val miniGzip = gzipUtf8(
            "とうきょう\t東京\t2900\t10\t10\n" +
                "にほん\t日本\t2800\t11\t11\n" +
                "にほんご\t日本語\t3200\t12\t12\n" +
                "にほんご\tにほん語\t4100\t13\t13\n"
        )
        val expectedAssetSize = miniGzip.size
        val tmpDir = Files.createTempDirectory("ckjd_corrupt_").toFile()

        try {
            // Case 1: Cold build + warm cache hit skips stream open completely
            val warmFile = File(tmpDir, "warm.ckjd")
            var openCalls = 0
            val firstCount = JapaneseDictIndex.loadOrBuildCkjdCacheForTest(
                cacheFile = warmFile,
                openGzipStream = {
                    openCalls++
                    ByteArrayInputStream(miniGzip)
                },
                expectedSourceAssetSize = expectedAssetSize
            )
            assertEquals(4, firstCount)
            assertEquals(1, openCalls)
            assertTrue(JapaneseDictIndex.isUsingMappedDictForTest())

            val secondCount = JapaneseDictIndex.loadOrBuildCkjdCacheForTest(
                cacheFile = warmFile,
                openGzipStream = {
                    openCalls++
                    ByteArrayInputStream(miniGzip)
                },
                expectedSourceAssetSize = expectedAssetSize
            )
            assertEquals(4, secondCount)
            assertEquals("Warm cache hit should not re-open gzip stream", 1, openCalls)

            // Helper to test a corruption mutation on a fresh unmapped file
            fun assertCorruptFileRebuilds(
                name: String,
                expectedSizeCheck: Int = expectedAssetSize,
                mutate: (File) -> Unit
            ) {
                val target = File(tmpDir, "$name.ckjd")
                JapaneseDictIndex.buildCkjdFile(
                    ByteArrayInputStream(miniGzip),
                    target,
                    sourceAssetSize = expectedAssetSize
                )
                mutate(target)

                // Direct mmap load must reject the corrupted/stale file (without leaving it mapped)
                try {
                    JapaneseDictIndex.loadFromCkjdFileForTest(target, expectedSourceAssetSize = expectedSizeCheck)
                    fail("Expected loadFromCkjdFileForTest to reject corrupted case '$name'")
                } catch (_: IllegalArgumentException) {
                    // expected
                }

                // Cache loader must detect corruption, rebuild atomically, and return valid data
                var rebuildOpens = 0
                val count = JapaneseDictIndex.loadOrBuildCkjdCacheForTest(
                    cacheFile = target,
                    openGzipStream = {
                        rebuildOpens++
                        ByteArrayInputStream(miniGzip)
                    },
                    expectedSourceAssetSize = expectedSizeCheck
                )
                assertEquals("Rebuild count mismatch for '$name'", 4, count)
                assertEquals("Expected exactly 1 stream open to rebuild '$name'", 1, rebuildOpens)
                assertTrue(JapaneseDictIndex.isUsingMappedDictForTest())
                assertEquals(
                    listOf(
                        JapaneseEntry("日本語", 3200, 12, 12),
                        JapaneseEntry("にほん語", 4100, 13, 13)
                    ),
                    JapaneseDictIndex.lookupExact("にほんご")
                )
                assertEquals(
                    listOf(
                        JapaneseEntry("日本", 2800, 11, 11),
                        JapaneseEntry("日本語", 3200, 12, 12),
                        JapaneseEntry("にほん語", 4100, 13, 13)
                    ),
                    JapaneseDictIndex.lookupPrefix("にほん")
                )
            }

            // Case 2: Wrong magic bytes
            assertCorruptFileRebuilds("bad_magic") { f ->
                RandomAccessFile(f, "rw").use { raf ->
                    raf.seek(0)
                    raf.writeInt(0x12345678)
                }
            }

            // Case 3: Unsupported version
            assertCorruptFileRebuilds("bad_version") { f ->
                RandomAccessFile(f, "rw").use { raf ->
                    raf.seek(4)
                    val le = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(99).array()
                    raf.write(le)
                }
            }

            // Case 4: Header CRC32 bit flip
            assertCorruptFileRebuilds("bad_crc") { f ->
                RandomAccessFile(f, "rw").use { raf ->
                    raf.seek(48)
                    val b = raf.read()
                    raf.seek(48)
                    raf.write(b xor 0xFF)
                }
            }

            // Case 5: Truncated file
            assertCorruptFileRebuilds("truncated") { f ->
                RandomAccessFile(f, "rw").use { raf ->
                    raf.setLength(32L)
                }
            }

            // Case 6: Corrupted footer magic
            assertCorruptFileRebuilds("bad_footer") { f ->
                RandomAccessFile(f, "rw").use { raf ->
                    raf.seek(raf.length() - 4)
                    raf.write(byteArrayOf(0, 0, 0, 0))
                }
            }

            // Case 7: Stale sourceAssetSize (simulates APK japanese_dict.bin update)
            assertCorruptFileRebuilds(
                name = "stale_asset_size",
                mutate = { /* keep valid file with old sourceAssetSize */ },
                expectedSizeCheck = expectedAssetSize + 123
            )
        } finally {
            restoreRealJapaneseAssets()
            tmpDir.listFiles()?.forEach { it.deleteOnExit() }
            tmpDir.deleteOnExit()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun buildCkjdFileHandlesUnsortedStreamsAndMatchesLegacyExactAndPrefix() {
        val unsortedGzip = gzipUtf8(
            "にほんご\tにほん語\t4100\t13\t13\n" +
                "とうきょう\t東京\t2900\t10\t10\n" +
                "あ\t亜\t3356\t5\t6\n" +
                "にほんご\t日本語\t3200\t12\t12\n" +
                "にほん\t日本\t2800\t11\t11\n" +
                "あ\tあ\t1824\t1\t2\n" +
                "bad_line_without_tabs\n" +
                "\tmissing_reading\t100\n" +
                "にほんご\t日本語\t3200\t20\t21\n"
        )
        val tmpDir = Files.createTempDirectory("ckjd_unsorted_").toFile()
        val ckjdFile = File(tmpDir, "unsorted.ckjd")

        try {
            JapaneseDictIndex.loadFromStreamForTest(ByteArrayInputStream(unsortedGzip))
            val legacyCount = JapaneseDictIndex.loadedCount.value
            val legacyA = JapaneseDictIndex.lookupExact("あ")
            val legacyNihongo = JapaneseDictIndex.lookupExact("にほんご")
            val legacyTokyo = JapaneseDictIndex.lookupExact("とうきょう")
            val legacyPrefix = JapaneseDictIndex.lookupPrefix("にほん")

            val builtCount = JapaneseDictIndex.buildCkjdFile(ByteArrayInputStream(unsortedGzip), ckjdFile)
            assertEquals(legacyCount, builtCount)

            JapaneseDictIndex.loadFromCkjdFileForTest(ckjdFile)
            assertTrue(JapaneseDictIndex.isUsingMappedDictForTest())
            assertEquals(legacyCount, JapaneseDictIndex.loadedCount.value)
            assertEquals(legacyA, JapaneseDictIndex.lookupExact("あ"))
            assertEquals(legacyNihongo, JapaneseDictIndex.lookupExact("にほんご"))
            assertEquals(legacyTokyo, JapaneseDictIndex.lookupExact("とうきょう"))
            assertEquals(legacyPrefix, JapaneseDictIndex.lookupPrefix("にほん"))
        } finally {
            restoreRealJapaneseAssets()
            tmpDir.listFiles()?.forEach { it.deleteOnExit() }
            tmpDir.deleteOnExit()
            tmpDir.deleteRecursively()
        }
    }
}
