package com.padkeyext.data.pinyin

import com.padkeyext.data.prefs.AppPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class ExtensionDictCkedCodecTest {

    private val isWindows = System.getProperty("os.name").orEmpty().lowercase().contains("win")

    @Test
    fun compileAndOpenMappedMatchesLegacyHashMapForLookupAndAbbr() {
        val tmpDir = Files.createTempDirectory("cked_parity_").toFile()
        try {
            val pack1 = File(tmpDir, "pack1.tsv")
            val pack2 = File(tmpDir, "pack2.tsv")

            // Build TSV data exercising weight DESC sorting, dedup, bucket caps (24 / 32),
            // defaultWeight fallback, invalid lines, and shared full-code + abbr word pool.
            val sb1 = StringBuilder()
            sb1.append("rengongzhineng\t人工智能\t5000\trgzn\n")
            sb1.append("rengongzhineng\t人工职能\t1200\trgzn\n")
            sb1.append("rengongzhineng\t人工智能\t9999\trgzn\n") // duplicate word -> ignored like legacy
            sb1.append("damoxing\t大模型\t\tdmx\n") // missing weight -> falls back to defaultWeight=400
            sb1.append("jixuexi\t机器学习\t8800\tjxx\n")
            sb1.append("onlycode\n") // invalid line (<2 cols)
            sb1.append("\tmissingcode\t100\tmc\n") // invalid empty code
            sb1.append("a\t单字\t700\ta\n") // abbr len 1 -> ignored for abbr table
            sb1.append("abcdefghij\t超长缩写词\t700\tabcdefghi\n") // abbr len 9 -> ignored for abbr table

            // 30 distinct words for one full code -> must cap at 24
            for (i in 1..30) {
                sb1.append("capcode\t满桶词$i\t${100 + (i % 7) * 50}\tmtc\n")
            }
            // 40 distinct words for one abbr -> must cap at 32
            for (i in 1..40) {
                sb1.append("abbrsrc$i\t简拼词$i\t${200 + (i % 11) * 30}\tjpc\n")
            }
            pack1.writeText(sb1.toString(), Charsets.UTF_8)

            val sb2 = StringBuilder()
            sb2.append("rengongzhineng\t人工智障\t7200\trgzn\n")
            sb2.append("damoxing\t大摩星\t\tdmx\n") // defaultWeight=600 > 400 so ranks above 大模型
            sb2.append("liangzijisuan\t量子计算\t9500\tlzjs\n")
            pack2.writeText(sb2.toString(), Charsets.UTF_8)

            val sources = listOf(pack1 to 400, pack2 to 600)
            val expected = ExtensionDictCkedCodec.ingestTsvSources(sources)
            val fp = ExtensionDictCkedCodec.computeFingerprint(setOf("pack1"), sources)
            val ckedFile = File(tmpDir, "test_v1.cked")

            val result = ExtensionDictCkedCodec.compileToFile(
                sourceFiles = sources,
                fingerprint = fp,
                targetFile = ckedFile,
                maxWords = ExtensionDictCkedCodec.DEFAULT_MAX_ACTIVE_WORDS
            )
            assertEquals(expected.totalWords, result.totalActiveWords)
            assertEquals(expected.codeMap.size, result.codeKeyCount)
            assertEquals(expected.abbrMap.size, result.abbrKeyCount)
            assertEquals(expected.perFileCounts, result.perFileCounts)

            // Verify deduplicated shared word pool: unique words across codeMap + abbrMap stored once
            val distinctWords = HashSet<String>()
            expected.codeMap.values.forEach { list -> list.forEach { distinctWords.add(it.first) } }
            expected.abbrMap.values.forEach { list -> list.forEach { distinctWords.add(it.first) } }
            assertEquals(distinctWords.size, result.uniqueWordCount)

            val mapped = ExtensionDictCkedCodec.openMapped(ckedFile, expectedFingerprint = fp)
            assertNotNull(mapped)
            mapped!!
            assertEquals(fp, mapped.fingerprintHash)
            assertEquals(expected.totalWords, mapped.totalActiveWords)
            assertEquals(distinctWords.sumOf { it.length }, mapped.header.wordPoolChars)

            // 100% parity on every full-code key
            for ((code, expectedList) in expected.codeMap) {
                assertEquals("Full-code mismatch for '$code'", expectedList, mapped.lookup(code))
            }
            // 100% parity on every abbr key
            for ((abbr, expectedList) in expected.abbrMap) {
                assertEquals("Abbr mismatch for '$abbr'", expectedList, mapped.lookupAbbr(abbr))
            }

            // Explicit bucket cap & sort assertions
            assertEquals(24, mapped.lookup("capcode").size)
            assertEquals(32, mapped.lookupAbbr("jpc").size)
            assertEquals(
                listOf("人工智障" to 7200, "人工智能" to 5000, "人工职能" to 1200),
                mapped.lookup("rengongzhineng")
            )
            assertEquals(
                listOf("人工智障" to 7200, "人工智能" to 5000, "人工职能" to 1200),
                mapped.lookupAbbr("rgzn")
            )
            assertEquals(
                listOf("大摩星" to 600, "大模型" to 400),
                mapped.lookup("damoxing")
            )

            // Missing / invalid keys safely return emptyList
            assertTrue(mapped.lookup("").isEmpty())
            assertTrue(mapped.lookup("nonexistent").isEmpty())
            assertTrue(mapped.lookupAbbr("a").isEmpty())
            assertTrue(mapped.lookupAbbr("abcdefghi").isEmpty())
            assertTrue(mapped.lookupAbbr("zz").isEmpty())

            // Verify maxWords cap is respected
            val cappedFile = File(tmpDir, "capped.cked")
            val cappedRes = ExtensionDictCkedCodec.compileToFile(
                sourceFiles = sources,
                fingerprint = fp,
                targetFile = cappedFile,
                maxWords = 5
            )
            assertEquals(5, cappedRes.totalActiveWords)
            val cappedMapped = ExtensionDictCkedCodec.openMapped(cappedFile, expectedFingerprint = fp)
            assertNotNull(cappedMapped)
            assertEquals(5, cappedMapped!!.totalActiveWords)
        } finally {
            cleanupTempDir(tmpDir)
        }
    }

    @Test
    fun corruptedOrMismatchedCkedSafelyReturnsNull() {
        val tmpDir = Files.createTempDirectory("cked_corrupt_").toFile()
        try {
            val tsv = File(tmpDir, "mini.tsv").apply {
                writeText(
                    "ceshi\t测试\t500\tcs\n" +
                        "shuju\t数据\t800\tsj\n",
                    Charsets.UTF_8
                )
            }
            val sources = listOf(tsv to 400)
            val fp = 0x1122334455667788L

            fun buildValid(name: String): File {
                val f = File(tmpDir, "$name.cked")
                ExtensionDictCkedCodec.compileToFile(sources, fp, f)
                return f
            }

            // Missing file -> null
            assertNull(ExtensionDictCkedCodec.openMapped(File(tmpDir, "missing.cked")))

            // Fingerprint mismatch -> null
            val fpFile = buildValid("fp_mismatch")
            assertNull(ExtensionDictCkedCodec.openMapped(fpFile, expectedFingerprint = fp xor 1L))
            assertNotNull(ExtensionDictCkedCodec.openMapped(fpFile, expectedFingerprint = fp))

            // Wrong header magic -> null
            val badMagic = buildValid("bad_magic")
            RandomAccessFile(badMagic, "rw").use { raf ->
                raf.seek(0)
                raf.writeInt(0x12345678)
            }
            assertNull(ExtensionDictCkedCodec.openMapped(badMagic))

            // Unsupported version -> null
            val badVersion = buildValid("bad_version")
            RandomAccessFile(badVersion, "rw").use { raf ->
                raf.seek(4)
                val le = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(99).array()
                raf.write(le)
            }
            assertNull(ExtensionDictCkedCodec.openMapped(badVersion))

            // Corrupted Header CRC-32 -> null
            val badCrc = buildValid("bad_crc")
            RandomAccessFile(badCrc, "rw").use { raf ->
                raf.seek(56)
                val b = raf.read()
                raf.seek(56)
                raf.write(b xor 0xFF)
            }
            assertNull(ExtensionDictCkedCodec.openMapped(badCrc))

            // Truncated file (smaller than header + footer, and mid-body truncation) -> null
            val truncatedShort = buildValid("truncated_short")
            RandomAccessFile(truncatedShort, "rw").use { it.setLength(32L) }
            assertNull(ExtensionDictCkedCodec.openMapped(truncatedShort))

            val truncatedBody = buildValid("truncated_body")
            RandomAccessFile(truncatedBody, "rw").use { it.setLength(it.length() - 6L) }
            assertNull(ExtensionDictCkedCodec.openMapped(truncatedBody))

            // Corrupted footer magic -> null
            val badFooter = buildValid("bad_footer")
            RandomAccessFile(badFooter, "rw").use { raf ->
                raf.seek(raf.length() - 4L)
                raf.write(byteArrayOf(0, 0, 0, 0))
            }
            assertNull(ExtensionDictCkedCodec.openMapped(badFooter))

            // Empty valid TSV compiles & opens cleanly without crashing
            val emptyTsv = File(tmpDir, "empty.tsv").apply { writeText("# invalid\n", Charsets.UTF_8) }
            val emptyCked = File(tmpDir, "empty.cked")
            val emptyRes = ExtensionDictCkedCodec.compileToFile(listOf(emptyTsv to 400), 42L, emptyCked)
            assertEquals(0, emptyRes.totalActiveWords)
            val emptyMapped = ExtensionDictCkedCodec.openMapped(emptyCked, expectedFingerprint = 42L)
            assertNotNull(emptyMapped)
            assertTrue(emptyMapped!!.lookup("ceshi").isEmpty())
            assertTrue(emptyMapped.lookupAbbr("cs").isEmpty())
        } finally {
            cleanupTempDir(tmpDir)
        }
    }

    @Test
    fun versionedHotSwapGeneratesNewCkedCleansStaleAndSupportsWarmHit() {
        val tmpDir = Files.createTempDirectory("cked_hotswap_").toFile()
        val dictDir = File(tmpDir, "ext_dicts").apply { mkdirs() }
        val cacheDir = File(tmpDir, "ext_dict_cache").apply { mkdirs() }
        val origEnabled = AppPrefs.settings.value.enabledExtDictPacks

        try {
            File(dictDir, "frost_computer.tsv").writeText(
                "suanfa\t算法\t900\tsf\n" +
                    "bianyiqi\t编译器\t850\tbyq\n",
                Charsets.UTF_8
            )
            File(dictDir, "frost_game.tsv").writeText(
                "yuanshen\t原神\t950\tys\n" +
                    "xingqiongtiedao\t星穹铁道\t920\txqtd\n",
                Charsets.UTF_8
            )
            File(dictDir, "local_custom.tsv").writeText(
                "chisakey\t千咲输入法\t1200\tcs\n",
                Charsets.UTF_8
            )

            // Pre-seed a stale unmapped `.cked` file to verify cleanup on mount
            val staleSeed = File(cacheDir, "ext_0000000000000000_1.cked").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            assertTrue(staleSeed.exists())

            ExtensionDictManager.initDirsForTest(dictDir, cacheDir)
            AppPrefs.setEnabledExtDictPacks(setOf("frost_computer"))
            ExtensionDictManager.reloadEnabledPacksFromDisk()

            assertTrue(ExtensionDictManager.isUsingMappedDictForTest())
            val firstCacheName = ExtensionDictManager.activeCacheFileNameForTest()
            assertNotNull(firstCacheName)
            assertTrue(firstCacheName!!.startsWith("ext_") && firstCacheName.endsWith(".cked"))
            assertFalse("Stale unmapped cache file should be cleaned up", staleSeed.exists())

            assertEquals(listOf("算法" to 900), ExtensionDictManager.lookup("suanfa"))
            assertEquals(listOf("编译器" to 850), ExtensionDictManager.lookupAbbr("byq"))
            assertEquals(listOf("千咲输入法" to 1200), ExtensionDictManager.lookup("chisakey"))
            assertTrue(ExtensionDictManager.lookup("yuanshen").isEmpty())
            assertEquals(3, ExtensionDictManager.totalActiveWords.value)
            assertEquals(true, ExtensionDictManager.packStatuses.value["frost_computer"]?.enabled)
            assertEquals(2, ExtensionDictManager.packStatuses.value["frost_computer"]?.wordCount)
            assertEquals(false, ExtensionDictManager.packStatuses.value["frost_game"]?.enabled)
            assertEquals(2, ExtensionDictManager.packStatuses.value["frost_game"]?.wordCount)

            // Warm reload with unchanged fingerprint must reuse the exact same `.cked` without creating a new file
            ExtensionDictManager.reloadEnabledPacksFromDisk()
            assertEquals(firstCacheName, ExtensionDictManager.activeCacheFileNameForTest())

            // Hot-swap: enable second pack -> must generate a NEW versioned `.cked` file (never overwrite in place)
            val staleBeforeSwap = File(cacheDir, "ext_deadbeefdeadbeef_9.cked").apply { writeBytes(byteArrayOf(9, 8)) }
            ExtensionDictManager.setPackEnabled("frost_game", true)

            val secondCacheName = ExtensionDictManager.activeCacheFileNameForTest()
            assertNotNull(secondCacheName)
            assertNotEquals("Hot-swap must allocate a new versioned filename", firstCacheName, secondCacheName)
            assertTrue(File(cacheDir, secondCacheName!!).isFile)
            assertFalse("Stale cache file before hot-swap should be deleted", staleBeforeSwap.exists())
            if (!isWindows) {
                assertFalse(
                    "Old active `.cked` should be unlinked after atomic swap on POSIX",
                    File(cacheDir, firstCacheName).exists()
                )
            }

            assertEquals(listOf("原神" to 950), ExtensionDictManager.lookup("yuanshen"))
            assertEquals(listOf("星穹铁道" to 920), ExtensionDictManager.lookupAbbr("xqtd"))
            assertEquals(listOf("算法" to 900), ExtensionDictManager.lookup("suanfa"))
            assertEquals(5, ExtensionDictManager.totalActiveWords.value)

            // Disabling all packs & clearing local_custom releases mmap cleanly
            ExtensionDictManager.clearLocalCustomDict()
            ExtensionDictManager.setPackEnabled("frost_computer", false)
            ExtensionDictManager.setPackEnabled("frost_game", false)
            assertFalse(ExtensionDictManager.isUsingMappedDictForTest())
            assertEquals(0, ExtensionDictManager.totalActiveWords.value)
            assertTrue(ExtensionDictManager.lookup("suanfa").isEmpty())

            // Existing JVM test compatibility: setEntriesForTest still routes through in-memory fallback
            ExtensionDictManager.setEntriesForTest(
                entries = mapOf("testkey" to listOf("测试词" to 1000)),
                abbrEntries = mapOf("tk" to listOf("测试词" to 1000))
            )
            assertEquals(listOf("测试词" to 1000), ExtensionDictManager.lookup("testkey"))
            assertEquals(listOf("测试词" to 1000), ExtensionDictManager.lookupAbbr("tk"))
        } finally {
            AppPrefs.setEnabledExtDictPacks(origEnabled)
            ExtensionDictManager.resetForTest()
            cleanupTempDir(tmpDir)
        }
    }

    @Test
    fun concurrentReadOnlyLookupsAndLiveHotSwapAreThreadSafe() {
        val tmpDir = Files.createTempDirectory("cked_conc_").toFile()
        val dictDir = File(tmpDir, "ext_dicts").apply { mkdirs() }
        val cacheDir = File(tmpDir, "ext_dict_cache").apply { mkdirs() }
        val origEnabled = AppPrefs.settings.value.enabledExtDictPacks

        val executor = Executors.newFixedThreadPool(8)
        try {
            // 1. Concurrent read-only lookups against MappedExtDict via ByteBuffer.duplicate()
            val tsv = File(tmpDir, "bulk.tsv")
            val sb = StringBuilder()
            val sampleCodes = ArrayList<String>(400)
            val sampleAbbrs = ArrayList<String>(200)
            for (i in 0 until 400) {
                val code = "code${i.toString().padStart(4, '0')}"
                val abbr = "ab${('a' + (i % 26))}${('a' + ((i / 26) % 26))}"
                sampleCodes.add(code)
                if (i < 200) sampleAbbrs.add(abbr)
                sb.append("$code\t词条甲$i\t${1000 + i}\t$abbr\n")
                sb.append("$code\t词条乙$i\t${2000 + i}\t$abbr\n")
            }
            tsv.writeText(sb.toString(), Charsets.UTF_8)

            val sources = listOf(tsv to 400)
            val expected = ExtensionDictCkedCodec.ingestTsvSources(sources)
            val fp = ExtensionDictCkedCodec.computeFingerprint(setOf("bulk"), sources)
            val ckedFile = File(tmpDir, "bulk.cked")
            ExtensionDictCkedCodec.compileToFile(sources, fp, ckedFile)
            val mapped = ExtensionDictCkedCodec.openMapped(ckedFile, expectedFingerprint = fp)!!

            val readGate = CountDownLatch(1)
            val readTasks = (0 until 8).map { tid ->
                Callable {
                    readGate.await(5, TimeUnit.SECONDS)
                    for (iter in 0 until 300) {
                        val code = sampleCodes[(tid * 37 + iter) % sampleCodes.size]
                        assertEquals(expected.codeMap[code], mapped.lookup(code))
                        val abbr = sampleAbbrs[(tid * 19 + iter) % sampleAbbrs.size]
                        assertEquals(expected.abbrMap[abbr], mapped.lookupAbbr(abbr))
                        if (iter % 17 == 0) {
                            assertTrue(mapped.lookup("missing_$iter").isEmpty())
                        }
                    }
                }
            }
            val readFutures = readTasks.map { executor.submit(it) }
            readGate.countDown()
            readFutures.forEach { it.get(15, TimeUnit.SECONDS) }

            // 2. Concurrent readers + live versioned hot-swap writer on ExtensionDictManager
            File(dictDir, "frost_computer.tsv").writeText("jisuanji\t计算机\t1000\tjsj\n", Charsets.UTF_8)
            File(dictDir, "frost_game.tsv").writeText("youxi\t游戏\t900\tyx\n", Charsets.UTF_8)
            ExtensionDictManager.initDirsForTest(dictDir, cacheDir)
            AppPrefs.setEnabledExtDictPacks(setOf("frost_computer"))
            ExtensionDictManager.reloadEnabledPacksFromDisk()

            val stopFlag = AtomicBoolean(false)
            val swapGate = CountDownLatch(1)
            val writer = executor.submit(Callable {
                swapGate.await(5, TimeUnit.SECONDS)
                repeat(10) { step ->
                    ExtensionDictManager.setPackEnabled("frost_game", step % 2 == 0)
                }
                stopFlag.set(true)
            })
            val readers = (0 until 4).map {
                executor.submit(Callable {
                    swapGate.await(5, TimeUnit.SECONDS)
                    while (!stopFlag.get()) {
                        val comp = ExtensionDictManager.lookup("jisuanji")
                        assertEquals(listOf("计算机" to 1000), comp)
                        val game = ExtensionDictManager.lookup("youxi")
                        assertTrue(game.isEmpty() || game == listOf("游戏" to 900))
                        val compAbbr = ExtensionDictManager.lookupAbbr("jsj")
                        assertEquals(listOf("计算机" to 1000), compAbbr)
                    }
                })
            }
            swapGate.countDown()
            writer.get(20, TimeUnit.SECONDS)
            readers.forEach { it.get(20, TimeUnit.SECONDS) }
        } finally {
            executor.shutdownNow()
            AppPrefs.setEnabledExtDictPacks(origEnabled)
            ExtensionDictManager.resetForTest()
            cleanupTempDir(tmpDir)
        }
    }

    private fun cleanupTempDir(dir: File) {
        dir.walkBottomUp().forEach { it.deleteOnExit() }
        dir.deleteRecursively()
    }
}
