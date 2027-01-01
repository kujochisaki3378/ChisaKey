package com.padkeyext

import com.padkeyext.data.english.EnglishBigramIndex
import com.padkeyext.data.english.EnglishDictIndex
import com.padkeyext.data.english.EnglishEngine
import com.padkeyext.data.pinyin.ExtensionDictManager
import com.padkeyext.data.pinyin.PinyinBigramIndex
import com.padkeyext.data.pinyin.PinyinCollocationLm
import com.padkeyext.data.pinyin.PinyinDictIndex
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.prefs.PadKeySettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

/**
 * Targeted regression suite for v1.8.1 Wave 1 (A1-A5 + offline English next-word bigram).
 */
class Wave1DecoderAndBigramTest {

    companion object {
        private fun locateAsset(name: String): File = listOf(
            File("src/main/assets/$name"),
            File("app/src/main/assets/$name")
        ).firstOrNull { it.exists() }
            ?: error("Cannot locate $name from ${File(".").absolutePath}")

        private val container = AppContainer.createIsolated()

        @JvmStatic
        @BeforeClass
        fun loadRealAssets() {
            AppContainer.install(container)
            container.pinyinDictIndex.loadFromFile(locateAsset("pinyin_dict.bin"))
            container.pinyinBigramIndex.loadFromFile(locateAsset("pinyin_bigram.bin"))
            container.collocationLm.loadBuiltInFromFile(locateAsset("pinyin_lm.bin"))
            locateAsset("english_dict.bin").inputStream().use { container.englishDictIndex.loadFromStream(it) }
            locateAsset("english_bigram.bin").inputStream().use { container.englishBigramIndex.loadFromStream(it) }
        }
    }

    private val engine get() = container.pinyinEngine
    private val extDict get() = container.extensionDictManager
    private val enBigram get() = container.englishBigramIndex
    private val enEngine get() = container.englishEngine
    private val lm get() = container.collocationLm

    @Before
    fun resetState() {
        AppContainer.install(container)
        engine.clearAllDemotions()
        container.pinyinBigramIndex.clearUserBigrams()
        extDict.setInMemoryEntries(emptyMap(), emptyMap())
    }

    @Test
    fun a1_rawInputPrefixEscapeHatchPreservedWhenTypoRewriteFires() {
        val soliyo = engine.queryAll("soliyo", emptyMap(), PadKeySettings()).candidates
        val soPrefixIdx = soliyo.indexOfFirst { it.text.length == 1 && it.consumedLength == 2 }
        val sSingleIdx = soliyo.indexOfFirst { it.text.length == 1 && it.consumedLength == 1 }
        assertTrue(
            "Raw 'so'/'s' escape hatch must appear promptly for 'soliyo': ${soliyo.take(18).map { "${it.text}(${it.consumedLength})" }}",
            soPrefixIdx in 0..12 && sSingleIdx in 0..15
        )

        val haxilei = engine.queryAll("haxileisoliyo", emptyMap(), PadKeySettings()).candidates
        val hasRawPrefix = haxilei.take(12).any { it.text == "哈希" || it.text == "哈" }
        assertTrue(
            "Raw prefix words ('哈希'/'哈') must surface promptly in top-12 for 'haxileisoliyo': ${haxilei.take(16).map { it.text }}",
            hasRawPrefix
        )
    }

    @Test
    fun a2_invalidRawCarvedOAndNoisyFullLengthSentencesDoNotBuryPrefixWords() {
        val cands = engine.queryAll("dingdonhji", emptyMap(), PadKeySettings()).candidates
        val top12 = cands.take(12).map { it.text }
        val dingdongIdx = top12.indexOf("叮咚")
        assertTrue(
            "'叮咚' should surface in top-12 instead of being buried behind carved '订单哦...' noise: $top12",
            dingdongIdx in 0..9
        )
        assertTrue(
            "Carved mid-sentence '哦' garbage should not dominate top-5: ${top12.take(5)}",
            top12.take(5).count { '哦' in it } <= 1
        )
    }

    @Test
    fun a3_exactWholeWordAndCollocatedCompositionBeatUncollocatedFuzzyChar() {
        val settings = PadKeySettings(fuzzyNasal = true)
        val cands = engine.queryAll("tuanyuanzheng", emptyMap(), settings).candidates
        val top10 = cands.take(10).map { it.text }
        assertFalse(
            "Fuzzy single-char '团圆真' must not hijack #1 ahead of exact 'zheng' candidates: $top10",
            top10.firstOrNull() == "团圆真"
        )
        assertTrue(
            "Real 2-char prefix '团圆' should surface in top-8 without being drowned by random 2+1 combos: $top10",
            top10.take(8).contains("团圆")
        )
    }

    @Test
    fun a4_extDictAbbrFiltersGrassrootsAdminStreetsAndCapsSlots() {
        val fakeStreets = listOf(
            "泽当街道" to 10, "站东街道" to 10, "章党街道" to 10, "彰德街道" to 10,
            "长甸街道" to 10, "张甸街道" to 10, "彰东街道" to 10, "招堤街道" to 10,
            "镇东街道" to 10, "郑店街道" to 10, "重点解读" to 200
        )
        extDict.setInMemoryEntries(
            entries = emptyMap(),
            abbrEntries = mapOf("zdjd" to fakeStreets)
        )
        val cands = engine.queryAll("zdjd", emptyMap(), PadKeySettings()).candidates.map { it.text }
        assertFalse(
            "Pure-initial 'zdjd' must not be flooded by grassroots *街道 ext entries: ${cands.take(20)}",
            cands.take(20).any { it.endsWith("街道") }
        )
        assertTrue(
            "Non-admin ext abbr word should still be recalled: ${cands.take(20)}",
            cands.contains("重点解读")
        )
    }

    @Test
    fun a5_personNameFilterDemotesToTailAndExtPrefixIncludesGuanyu() {
        val settings = PadKeySettings(hidePersonNameCandidates = true, customPersonNames = emptyList())

        // Direct exact lookup with soft person-name penalty:
        // 1) When a normal everyday word shares the pinyin (e.g. `wangming` -> `网名`), the normal word stays #1.
        val wm = engine.queryAll("wangming", emptyMap(), settings).candidates.map { it.text }
        assertEquals("Everyday word '网名' must beat soft-penalized person names: ${wm.take(8)}", "网名", wm.firstOrNull())

        // 2) When no normal whole word exists (e.g. `zhugeliang`), well-known `诸葛亮` beats zero-collocation
        //    Frankenstein glue (`逐个两`, `祝格里昂`) instead of being buried, and uncollocated glue is capped!
        val zgl = engine.queryAll("zhugeliang", emptyMap(), settings).candidates.map { it.text }
        val zglIdx = zgl.indexOf("诸葛亮")
        assertTrue(
            "Well-known '诸葛亮' must surface promptly (top-5) ahead of Frankenstein glue: idx=$zglIdx, top12=${zgl.take(12)}",
            zglIdx in 0..4
        )
        assertFalse(
            "Uncollocated Frankenstein split '祝格里昂' must not flood top-5: ${zgl.take(5)}",
            zgl.take(5).contains("祝格里昂")
        )

        // Multi-word sentence: filtered person name still stays excluded from sentence DAGs.
        val sentence = engine.queryAll("wohezhugelianghenhao", emptyMap(), settings).candidates.map { it.text }
        assertFalse("Filtered '诸葛亮' must remain excluded from multi-word sentences", sentence.any { it.contains("诸葛亮") })

        // Step-4 prefix recall includes enabled ext-dict exact lead matches (e.g. 关羽 in guanyuzhige).
        val guanyu = engine.queryAll("guanyuzhige", emptyMap(), settings).candidates.map { it.text }
        assertTrue(
            "'关羽' should appear in Step-4 prefix candidates of 'guanyuzhige': ${guanyu.take(20)}",
            guanyu.take(24).contains("关羽")
        )
    }

    @Test
    fun englishBigramAssetLoadsAndPredictsNaturalNextWords() {
        assertTrue("Expected >= 15,000 English bigram triggers", enBigram.triggerCount() >= 15_000)
        val afterLooking = enEngine.queryNextWordPredictions("I am looking ").map { it.text.lowercase() }
        assertTrue("Expected 'for'/'forward' after 'looking': $afterLooking", "for" in afterLooking && "forward" in afterLooking)

        val afterOpen = enEngine.queryNextWordPredictions("This is an open ").map { it.text.lowercase() }
        assertTrue("Expected 'source' after 'open': $afterOpen", "source" in afterOpen)

        val afterGood = enEngine.queryNextWordPredictions("good ").map { it.text.lowercase() }
        assertEquals("Conversational seed 'morning' stays #1 after 'good'", "morning", afterGood.firstOrNull())
    }

    @Test
    fun rimeGramMmapParserValidatesAndLooksUpDoubleArray() {
        // 1. Rejects truncated / invalid magic headers
        val badBuf = java.nio.ByteBuffer.allocate(64).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        assertTrue(PinyinCollocationLm.parseMappedGram(badBuf) == null)

        // 2. Minimal valid synthetic Rime::Grammar/1.0 Double-Array containing "a$" -> 12.3456
        val daSize = 128
        val daStart = 44
        val buf = java.nio.ByteBuffer.allocate(daStart + daSize * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val magic = "Rime::Grammar/1.0".toByteArray(Charsets.US_ASCII)
        for (i in magic.indices) buf.put(i, magic[i])
        buf.putInt(36, daSize)
        buf.putInt(40, 4)
        // root node=0 -> offset=1 (base=1)
        buf.putInt(daStart + 0 * 4, 1 shl 10)
        // 'a' (0x61 = 97): nxt = 1 ^ 97 = 96, label=97, offset=2 (base=96^2=98)
        buf.putInt(daStart + 96 * 4, (2 shl 10) or 97)
        // '$' (0x24 = 36): nxt = 98 ^ 36 = 70, label=36, HAS_LEAF(0x100), offset=3 (base=70^3=69)
        buf.putInt(daStart + 70 * 4, (3 shl 10) or 0x100 or 36)
        // leaf at 69: IS_LEAF | 123456
        buf.putInt(daStart + 69 * 4, Int.MIN_VALUE or 123456)

        val gram = PinyinCollocationLm.parseMappedGram(buf)
        assertTrue("Synthetic valid .gram must parse", gram != null)
        assertEquals(12.3456, gram!!.lookup("a$"), 1e-4)
        assertEquals(12.3456, gram.lookupConcat("", 0, 0, "a", 0, 1, appendDollar = true), 1e-4)
        assertEquals(0.0, gram.lookup("b$"), 1e-9)

        // 3. Built-in CKBF v1 (Binary Fuse 16) asset validates and looks up collocations with O(1) XOR
        val builtInLm = locateAsset("pinyin_lm.bin")
        assertTrue(
            "Built-in CKBF v1 pinyin_lm.bin must validate > 10M entries",
            (lm.validateExternalLmFile(builtInLm) ?: 0) >= 10_000_000
        )
        assertTrue("Built-in CKBF v1 must recall '人工智能' > 17.5", lm.lookupScore("人工智能") > 17.5)
        assertTrue("Built-in CKBF v1 must recall '的$' > 14.0", lm.lookupScore("的$") > 14.0)

        // 4. If local wanxiang-lts-zh-hans.gram is present (dev machine), verify live mmap & cleanup
        val localGram = listOf(
            File("benchmark/competitors/downloads/wanxiang-lts-zh-hans.gram"),
            File("../benchmark/competitors/downloads/wanxiang-lts-zh-hans.gram")
        ).firstOrNull { it.isFile }
        if (localGram != null) {
            try {
                assertTrue("validateGramFile must accept local wanxiang .gram", (lm.validateGramFile(localGram) ?: 0) > 1_000_000)
                assertTrue(lm.loadExternalGram(localGram))
                assertTrue(lm.isExternalGramLoaded())
                assertTrue("Expected '周边餐馆' > 17.0 in wanxiang .gram", lm.lookupScore("周边餐馆") > 17.0)
                assertTrue("Expected '最佳导演奖' > 20.0 in wanxiang .gram", lm.lookupScore("最佳导演奖") > 20.0)
                assertTrue(
                    "Expected cross-boundary bonus for 周边|餐馆",
                    lm.transitionBonus("周边", "餐馆", isSentenceEnd = false) > 3.5
                )
            } finally {
                lm.clearExternalGram()
                assertFalse(lm.isExternalGramLoaded())
            }
        }
    }
}
