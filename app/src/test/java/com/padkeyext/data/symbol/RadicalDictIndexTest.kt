package com.padkeyext.data.symbol

import com.padkeyext.data.prefs.PadKeySettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class RadicalDictIndexTest {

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

    @Before
    fun setUp() {
        RadicalDictIndex.glyphChecker = null
        if (!RadicalDictIndex.isLoaded()) {
            findAsset("radical_pinyin.bin").inputStream().use {
                RadicalDictIndex.loadFromGzipStreamForTest(it)
            }
        }
    }

    @After
    fun tearDown() {
        RadicalDictIndex.glyphChecker = null
    }

    @Test
    fun invertedIndexQueries_hitCuanAcrossSkipFirstVisualAndUnordered() {
        // 1. Arbitrary-position ordered subsequence: `lin + huo` -> 焚 (exact) above 爨 (subseq)
        val linHuo = RadicalDictIndex.search("linhuo", emptyMap(), settings = strictSettings).map { it.symbol }
        assertTrue("Expected 爨 in linhuo results, got ${linHuo.take(15)}", "爨" in linHuo.take(15))
        assertEquals("Exact lin+huo char 焚 should stay #1", "焚", linHuo.firstOrNull())
        assertTrue(linHuo.indexOf("焚") < linHuo.indexOf("爨"))

        // 2. First-part-anchored ordered subsequence: `jiu + huo` -> 爨
        val jiuHuo = RadicalDictIndex.search("jiuhuo", emptyMap(), settings = strictSettings).map { it.symbol }
        assertTrue("Expected 爨 in jiuhuo results, got ${jiuHuo.take(15)}", "爨" in jiuHuo.take(15))

        // 3. Skip-first-part ordered subsequence: `tong + lin` -> 爨
        val tongLin = RadicalDictIndex.search("tonglin", emptyMap(), settings = strictSettings).map { it.symbol }
        assertTrue("Expected 爨 in tonglin top results, got ${tongLin.take(5)}", "爨" in tongLin.take(5))

        // 4. Visual-similarity `xing` -> `jiu+tong`: `xingmu` & `xinghuo` hit 爨 even with fuzzyNasal enabled,
        // and visual-similarity match outranks fuzzy `xing -> xin` exact hits (e.g. 𢘃 / 愯)
        val xingMuFuzzy = RadicalDictIndex.search("xingmu", emptyMap(), settings = fuzzyAllSettings).map { it.symbol }
        assertTrue("Expected 爨 in xingmu results, got ${xingMuFuzzy.take(10)}", "爨" in xingMuFuzzy.take(10))
        val cuanIdxMu = xingMuFuzzy.indexOf("爨")
        val fuzzyXinMuIdx = xingMuFuzzy.indexOf("𢘃")
        if (fuzzyXinMuIdx >= 0) {
            assertTrue("Visual match 爨 ($cuanIdxMu) must rank before fuzzy xin'mu 𢘃 ($fuzzyXinMuIdx)", cuanIdxMu < fuzzyXinMuIdx)
        }

        val xingHuoFuzzy = RadicalDictIndex.search("xinghuo", emptyMap(), settings = fuzzyAllSettings).map { it.symbol }
        assertTrue("Expected 爨 in xinghuo results, got ${xingHuoFuzzy.take(10)}", "爨" in xingHuoFuzzy.take(10))
        val cuanIdxHuo = xingHuoFuzzy.indexOf("爨")
        val fuzzyXinHuoIdx = xingHuoFuzzy.indexOf("愯")
        if (fuzzyXinHuoIdx >= 0) {
            assertTrue("Visual match 爨 ($cuanIdxHuo) must rank before fuzzy xin'huo 愯 ($fuzzyXinHuoIdx)", cuanIdxHuo < fuzzyXinHuoIdx)
        }

        // 5. Unordered containment: `huo + lin` hits 爨, ranked below ordered exact `huo'lin` (燐)
        val huoLin = RadicalDictIndex.search("huolin", emptyMap(), settings = strictSettings).map { it.symbol }
        assertTrue("Expected 爨 in unordered huolin results, got ${huoLin.take(20)}", "爨" in huoLin.take(20))
        assertTrue(
            "Ordered huo'lin 燐 should rank above unordered 爨, got ${huoLin.take(20)}",
            huoLin.indexOf("燐") in 0 until huoLin.indexOf("爨")
        )
    }

    @Test
    fun duplicatePartQueriesAndShorthand_hitZhuo() {
        val chongChong = RadicalDictIndex.search("chongchong", emptyMap(), settings = strictSettings).map { it.symbol }
        assertTrue("Expected 蠿 in chongchong results, got count=${chongChong.size}", "蠿" in chongChong)

        val twoChong = RadicalDictIndex.search("2chong", emptyMap(), settings = strictSettings).map { it.symbol }
        assertTrue("Expected 蠿 in 2chong results, got count=${twoChong.size}", "蠿" in twoChong)

        val shuangChong = RadicalDictIndex.search("shuangchong", emptyMap(), settings = strictSettings).map { it.symbol }
        assertTrue("Expected 蠿 in shuangchong results, got count=${shuangChong.size}", "蠿" in shuangChong)

        val fuzzyTwoChong = RadicalDictIndex.search("2chong", emptyMap(), settings = fuzzyAllSettings).map { it.symbol }
        assertTrue("Expected 蠿 in fuzzy 2chong results, got count=${fuzzyTwoChong.size}: $fuzzyTwoChong", "蠿" in fuzzyTwoChong)
    }

    @Test
    fun colloquialAndVisualAliases_matchExpectedCharacters() {
        assertTrue(
            "sandianshuike -> 河",
            "河" in RadicalDictIndex.search("sandianshuike", emptyMap(), settings = strictSettings).take(5).map { it.symbol }
        )
        assertTrue(
            "tishouding -> 打",
            "打" in RadicalDictIndex.search("tishouding", emptyMap(), settings = strictSettings).take(5).map { it.symbol }
        )
        assertTrue(
            "shuxinbai -> 怕",
            "怕" in RadicalDictIndex.search("shuxinbai", emptyMap(), settings = strictSettings).take(5).map { it.symbol }
        )
        assertTrue(
            "caotouzao -> 草",
            "草" in RadicalDictIndex.search("caotouzao", emptyMap(), settings = strictSettings).take(5).map { it.symbol }
        )
        assertTrue(
            "yanzipangshe -> 话",
            "话" in RadicalDictIndex.search("yanzipangshe", emptyMap(), settings = strictSettings).take(5).map { it.symbol }
        )
        assertTrue(
            "jinzipangshi -> 铁",
            "铁" in RadicalDictIndex.search("jinzipangshi", emptyMap(), settings = strictSettings).take(5).map { it.symbol }
        )
        assertTrue(
            "bingbing (bing<->ne) -> 病",
            "病" in RadicalDictIndex.search("bingbing", emptyMap(), settings = strictSettings).take(5).map { it.symbol }
        )
        assertTrue(
            "mumuhuo (mu+mu<->lin) -> 焚",
            "焚" in RadicalDictIndex.search("mumuhuo", emptyMap(), settings = strictSettings).take(5).map { it.symbol }
        )
    }

    @Test
    fun glyphCheckerFalse_neverRanksUnrenderableAheadOfRenderable() {
        val extGChar = "\uD886\uDCD2" // U+318D2 (xing'mu), typically missing glyph on Android devices

        // Mock: U+318D2 and all supplementary plane characters are unrenderable tofu
        RadicalDictIndex.glyphChecker = { ch -> ch != extGChar && ch.length == 1 }

        val xingMu = RadicalDictIndex.search("xingmu", emptyMap(), settings = fuzzyAllSettings).map { it.symbol }
        assertTrue("Expected renderable 爨 in xingmu top 5, got $xingMu", "爨" in xingMu.take(5))
        assertFalse("Unrenderable U+318D2 must never be #1 when renderable chars exist", xingMu.first() == extGChar)
        val firstUnrenderableIdx = xingMu.indexOfFirst { it == extGChar || it.length > 1 }
        val lastRenderableIdx = xingMu.indexOfLast { it != extGChar && it.length == 1 }
        if (firstUnrenderableIdx >= 0) {
            assertTrue(
                "All renderable chars (last=$lastRenderableIdx) must precede unrenderable tofu (first=$firstUnrenderableIdx)",
                lastRenderableIdx < firstUnrenderableIdx
            )
        }

        // When ample renderable results exist (>= 6), unrenderable tofu characters are hidden completely
        val huoLin = RadicalDictIndex.search("huolin", emptyMap(), settings = strictSettings).map { it.symbol }
        assertTrue("Expected >= 6 renderable BMP results for huolin, got ${huoLin.size}", huoLin.size >= 6)
        assertFalse(
            "Unrenderable supplementary chars should be hidden when ample renderable results exist",
            huoLin.any { it.length > 1 }
        )
    }
}
