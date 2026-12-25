package com.padkeyext

import com.padkeyext.data.japanese.JapaneseDictIndex
import com.padkeyext.data.japanese.JapaneseEngine
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.symbol.RadicalDictIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream

/**
 * Verifies thread-safe `load -> release -> reload` lifecycle and idempotency for
 * [JapaneseDictIndex] and [RadicalDictIndex] under memory-trim unloading.
 */
class DictIndexReleaseLifecycleTest {

    private fun findAsset(name: String): File = listOf(
        File("src/main/assets/$name"),
        File("app/src/main/assets/$name")
    ).first { it.exists() }

    private fun loadRealJapaneseAssets() {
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

    private fun loadRealRadicalAsset() {
        findAsset("radical_pinyin.bin").inputStream().use {
            RadicalDictIndex.loadFromGzipStreamForTest(it)
        }
    }

    private fun gzipUtf8(text: String): ByteArray {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { it.write(text.toByteArray(Charsets.UTF_8)) }
        return baos.toByteArray()
    }

    private fun gzipConnMatrix(posCount: Int, fillCost: Short): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(GZIPOutputStream(baos)).use { dos ->
            dos.writeShort(posCount)
            repeat(posCount * posCount) { dos.writeShort(fillCost.toInt()) }
        }
        return baos.toByteArray()
    }

    @Test
    fun japaneseDictLoadReleaseReloadIsIdempotentAndRestoresQueries() {
        try {
            loadRealJapaneseAssets()
            val initialCount = JapaneseDictIndex.loadedCount.value
            assertTrue("Expected >= 200k Japanese entries, got $initialCount", initialCount >= 200_000)
            assertTrue(JapaneseDictIndex.isLoaded())
            assertTrue(JapaneseDictIndex.lookupExact("にほんご").any { it.surface == "日本語" })
            assertTrue(JapaneseDictIndex.lookupPrefix("にほん").isNotEmpty())
            assertTrue(JapaneseDictIndex.lookupSingleKanji("ち").contains("知"))
            assertTrue(JapaneseEngine.queryAll("nihongo").candidates.any { it.text == "日本語" })

            // First release clears all tables & resets loadedCount/isLoaded
            JapaneseDictIndex.release()
            assertEquals(0, JapaneseDictIndex.loadedCount.value)
            assertFalse(JapaneseDictIndex.isLoaded())
            assertTrue(JapaneseDictIndex.lookupExact("にほんご").isEmpty())
            assertTrue(JapaneseDictIndex.lookupPrefix("にほん").isEmpty())
            assertTrue(JapaneseDictIndex.lookupSingleKanji("ち").isEmpty())
            assertEquals(0, JapaneseDictIndex.connectionCost(1, 1))

            // Second release is idempotent and safe
            JapaneseDictIndex.release()
            assertEquals(0, JapaneseDictIndex.loadedCount.value)
            assertFalse(JapaneseDictIndex.isLoaded())

            // Reload restores exact counts and full query functionality (incl. Viterbi POS decoding)
            loadRealJapaneseAssets()
            assertEquals(initialCount, JapaneseDictIndex.loadedCount.value)
            assertTrue(JapaneseDictIndex.isLoaded())
            assertTrue(JapaneseDictIndex.lookupExact("にほんご").any { it.surface == "日本語" })
            assertTrue(JapaneseDictIndex.lookupPrefix("にほん").isNotEmpty())
            assertTrue(JapaneseDictIndex.lookupSingleKanji("ち").contains("知"))
            val reloadedQuery = JapaneseEngine.queryAll("nihongo").candidates.map { it.text }
            assertTrue("Expected 日本語 after reload, got $reloadedQuery", "日本語" in reloadedQuery)
            val sentence = JapaneseEngine.queryAll("watashihanihongogasuki").candidates.map { it.text }
            assertTrue(
                "Expected 私は日本語が好き in top 2 after reload, got $sentence",
                sentence.take(2).contains("私は日本語が好き")
            )
        } finally {
            if (!JapaneseDictIndex.isLoaded()) {
                loadRealJapaneseAssets()
            }
        }
    }

    @Test
    fun radicalDictLoadReleaseReloadIsIdempotentAndRestoresQueries() {
        val strictSettings = PadKeySettings(
            fuzzyRetroflex = false,
            fuzzyNasal = false,
            fuzzyInitialNLFR = false
        )
        try {
            loadRealRadicalAsset()
            val initialCount = RadicalDictIndex.loadedCount.value
            assertTrue("Expected >= 100k radical entries, got $initialCount", initialCount >= 100_000)
            assertTrue(RadicalDictIndex.isLoaded())
            assertTrue(RadicalDictIndex.lookupPinyin("林").isNotEmpty())
            assertTrue(
                RadicalDictIndex.search("mumu", emptyMap(), settings = strictSettings)
                    .any { it.symbol == "林" }
            )
            assertTrue(
                RadicalDictIndex.search("muvlin", emptyMap(), settings = strictSettings)
                    .any { it.symbol == "林" }
            )

            // First release clears all tables & resets loadedCount/isLoaded
            RadicalDictIndex.release()
            assertEquals(0, RadicalDictIndex.loadedCount.value)
            assertFalse(RadicalDictIndex.isLoaded())
            assertEquals("", RadicalDictIndex.lookupPinyin("林"))
            assertTrue(RadicalDictIndex.search("mumu", emptyMap(), settings = strictSettings).isEmpty())
            assertTrue(RadicalDictIndex.search("muvlin", emptyMap(), settings = strictSettings).isEmpty())

            // Second release is idempotent and safe
            RadicalDictIndex.release()
            assertEquals(0, RadicalDictIndex.loadedCount.value)
            assertFalse(RadicalDictIndex.isLoaded())

            // Reload restores exact counts and both radical-only and combined u<部件>v<读音> queries
            loadRealRadicalAsset()
            assertEquals(initialCount, RadicalDictIndex.loadedCount.value)
            assertTrue(RadicalDictIndex.isLoaded())
            assertTrue(RadicalDictIndex.lookupPinyin("林").isNotEmpty())
            assertTrue(
                RadicalDictIndex.search("mumu", emptyMap(), settings = strictSettings)
                    .any { it.symbol == "林" }
            )
            assertTrue(
                RadicalDictIndex.search("muvlin", emptyMap(), settings = strictSettings)
                    .any { it.symbol == "林" }
            )
        } finally {
            if (!RadicalDictIndex.isLoaded()) {
                loadRealRadicalAsset()
            }
        }
    }

    @Test
    fun concurrentReleaseAndReloadAreThreadSafeForBothIndices() {
        val miniJaDict = gzipUtf8(
            "にほんご\t日本語\t3200\t1\t1\n" +
                "にほん\t日本\t2800\t1\t1\n" +
                "とうきょう\t東京\t2900\t1\t1\n"
        )
        val miniJaConn = gzipConnMatrix(posCount = 3, fillCost = 42)
        val miniJaSingle = gzipUtf8("ち\t地血知智\n")
        val miniRadLines = listOf(
            "林\tmu'mu\t100\tlín",
            "森\tmu'mu'mu\t90\tsēn",
            "淋\tshui'mu'mu\t80\tlín"
        )
        val strictSettings = PadKeySettings(
            fuzzyRetroflex = false,
            fuzzyNasal = false,
            fuzzyInitialNLFR = false
        )

        val executor = Executors.newFixedThreadPool(4)
        val startGate = CountDownLatch(1)
        try {
            val tasks = listOf(
                Callable {
                    startGate.await(5, TimeUnit.SECONDS)
                    repeat(40) {
                        JapaneseDictIndex.loadFromStreamForTest(ByteArrayInputStream(miniJaDict))
                        JapaneseDictIndex.loadConnectionFromStreamForTest(ByteArrayInputStream(miniJaConn))
                        JapaneseDictIndex.loadSingleKanjiFromStreamForTest(ByteArrayInputStream(miniJaSingle))
                        JapaneseDictIndex.release()
                    }
                },
                Callable {
                    startGate.await(5, TimeUnit.SECONDS)
                    repeat(200) {
                        JapaneseDictIndex.lookupExact("にほんご")
                        JapaneseDictIndex.lookupPrefix("にほん")
                        JapaneseDictIndex.lookupSingleKanji("ち")
                        JapaneseDictIndex.connectionCost(1, 1)
                    }
                },
                Callable {
                    startGate.await(5, TimeUnit.SECONDS)
                    repeat(40) {
                        RadicalDictIndex.loadFromLinesForTest(miniRadLines.asSequence())
                        RadicalDictIndex.release()
                    }
                },
                Callable {
                    startGate.await(5, TimeUnit.SECONDS)
                    repeat(200) {
                        RadicalDictIndex.search("mumu", emptyMap(), settings = strictSettings)
                        RadicalDictIndex.search("muvlin", emptyMap(), settings = strictSettings)
                        RadicalDictIndex.lookupPinyin("林")
                    }
                }
            )
            val futures = tasks.map { executor.submit(it) }
            startGate.countDown()
            futures.forEach { it.get(15, TimeUnit.SECONDS) }

            // Final reload after concurrent churn must yield clean, consistent results
            JapaneseDictIndex.loadFromStreamForTest(ByteArrayInputStream(miniJaDict))
            JapaneseDictIndex.loadConnectionFromStreamForTest(ByteArrayInputStream(miniJaConn))
            JapaneseDictIndex.loadSingleKanjiFromStreamForTest(ByteArrayInputStream(miniJaSingle))
            assertEquals(3, JapaneseDictIndex.loadedCount.value)
            assertEquals(42, JapaneseDictIndex.connectionCost(1, 1))
            assertTrue(JapaneseDictIndex.lookupSingleKanji("ち").contains("知"))

            RadicalDictIndex.loadFromLinesForTest(miniRadLines.asSequence())
            assertEquals(3, RadicalDictIndex.loadedCount.value)
            assertTrue(
                RadicalDictIndex.search("muvlin", emptyMap(), settings = strictSettings)
                    .any { it.symbol == "林" }
            )
        } finally {
            executor.shutdownNow()
            // Restore full production assets so subsequent tests in the same JVM stay unaffected
            loadRealJapaneseAssets()
            loadRealRadicalAsset()
        }
    }
}
