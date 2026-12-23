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

        @JvmStatic
        @BeforeClass
        fun loadRealAssets() {
            PinyinDictIndex.loadFromFileForTest(locateAsset("pinyin_dict.bin"))
            PinyinBigramIndex.loadFromFileForTest(locateAsset("pinyin_bigram.bin"))
            PinyinCollocationLm.loadFromFileForTest(locateAsset("pinyin_lm.bin"))
            locateAsset("english_dict.bin").inputStream().use { EnglishDictIndex.loadFromStreamForTest(it) }
            locateAsset("english_bigram.bin").inputStream().use { EnglishBigramIndex.loadFromStreamForTest(it) }
        }
    }

    @Before
    fun resetState() {
        PinyinEngine.clearAllDemotionsForTest()
        PinyinBigramIndex.clearUserBigramsForTest()
        ExtensionDictManager.setEntriesForTest(emptyMap(), emptyMap())
    }

    @Test
    fun a1_rawInputPrefixEscapeHatchPreservedWhenTypoRewriteFires() {
        val soliyo = PinyinEngine.queryAll("soliyo", emptyMap(), PadKeySettings()).candidates
        val soPrefixIdx = soliyo.indexOfFirst { it.text.length == 1 && it.consumedLength == 2 }
        val sSingleIdx = soliyo.indexOfFirst { it.text.length == 1 && it.consumedLength == 1 }
        assertTrue(
            "Raw 'so'/'s' escape hatch must appear promptly for 'soliyo': ${soliyo.take(18).map { "${it.text}(${it.consumedLength})" }}",
            soPrefixIdx in 0..12 && sSingleIdx in 0..15
        )

        val haxilei = PinyinEngine.queryAll("haxileisoliyo", emptyMap(), PadKeySettings()).candidates
        val hasRawPrefix = haxilei.take(12).any { it.text == "哈希" || it.text == "哈" }
        assertTrue(
            "Raw prefix words ('哈希'/'哈') must surface promptly in top-12 for 'haxileisoliyo': ${haxilei.take(16).map { it.text }}",
            hasRawPrefix
        )
    }

    @Test
    fun a2_invalidRawCarvedOAndNoisyFullLengthSentencesDoNotBuryPrefixWords() {
        val cands = PinyinEngine.queryAll("dingdonhji", emptyMap(), PadKeySettings()).candidates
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
        val cands = PinyinEngine.queryAll("tuanyuanzheng", emptyMap(), settings).candidates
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
        ExtensionDictManager.setEntriesForTest(
            entries = emptyMap(),
            abbrEntries = mapOf("zdjd" to fakeStreets)
        )
        val cands = PinyinEngine.queryAll("zdjd", emptyMap(), PadKeySettings()).candidates.map { it.text }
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

        // Direct exact lookup: filtered person name is demoted strictly behind top-3, NOT hard-deleted.
        val zgl = PinyinEngine.queryAll("zhugeliang", emptyMap(), settings).candidates.map { it.text }
        assertFalse("Filtered '诸葛亮' must stay out of top-3: ${zgl.take(5)}", zgl.take(3).contains("诸葛亮"))
        assertTrue("Filtered '诸葛亮' should still be reachable at the tail: $zgl", zgl.contains("诸葛亮"))

        // Multi-word sentence: filtered person name still stays excluded from sentence DAGs.
        val sentence = PinyinEngine.queryAll("wohezhugelianghenhao", emptyMap(), settings).candidates.map { it.text }
        assertFalse("Filtered '诸葛亮' must remain excluded from multi-word sentences", sentence.any { it.contains("诸葛亮") })

        // Step-4 prefix recall includes enabled ext-dict exact lead matches (e.g. 关羽 in guanyuzhige).
        val guanyu = PinyinEngine.queryAll("guanyuzhige", emptyMap(), settings).candidates.map { it.text }
        assertTrue(
            "'关羽' should appear in Step-4 prefix candidates of 'guanyuzhige': ${guanyu.take(20)}",
            guanyu.take(24).contains("关羽")
        )
    }

    @Test
    fun englishBigramAssetLoadsAndPredictsNaturalNextWords() {
        assertTrue("Expected >= 15,000 English bigram triggers", EnglishBigramIndex.triggerCount() >= 15_000)
        val afterLooking = EnglishEngine.queryNextWordPredictions("I am looking ").map { it.text.lowercase() }
        assertTrue("Expected 'for'/'forward' after 'looking': $afterLooking", "for" in afterLooking && "forward" in afterLooking)

        val afterOpen = EnglishEngine.queryNextWordPredictions("This is an open ").map { it.text.lowercase() }
        assertTrue("Expected 'source' after 'open': $afterOpen", "source" in afterOpen)

        val afterGood = EnglishEngine.queryNextWordPredictions("good ").map { it.text.lowercase() }
        assertEquals("Conversational seed 'morning' stays #1 after 'good'", "morning", afterGood.firstOrNull())
    }
}
