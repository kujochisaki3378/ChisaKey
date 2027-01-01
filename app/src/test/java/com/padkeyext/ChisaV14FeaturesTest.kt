package com.padkeyext

import com.padkeyext.data.input.SmartInputHelper
import com.padkeyext.data.pinyin.PinyinBigramIndex
import com.padkeyext.data.pinyin.PinyinDictIndex
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.pinyin.PinyinSegmenter
import com.padkeyext.data.pinyin.ShuangpinEngine
import com.padkeyext.data.pinyin.ShuangpinScheme
import com.padkeyext.data.pinyin.T9PinyinEngine
import com.padkeyext.data.prefs.PadKeySettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

class ChisaV14FeaturesTest {

    companion object {
        private val container = AppContainer.createIsolated()

        @JvmStatic
        @BeforeClass
        fun loadRealMmapAssets() {
            AppContainer.install(container)
            val dictFile = listOf(
                File("src/main/assets/pinyin_dict.bin"),
                File("app/src/main/assets/pinyin_dict.bin")
            ).firstOrNull { it.exists() }
                ?: error("Cannot locate pinyin_dict.bin from ${File(".").absolutePath}")
            container.pinyinDictIndex.loadFromFile(dictFile)
            assertTrue("Mmap base dictionary should be loaded", container.pinyinDictIndex.loadedCount.value > 50_000)

            val bigramFile = listOf(
                File("src/main/assets/pinyin_bigram.bin"),
                File("app/src/main/assets/pinyin_bigram.bin")
            ).firstOrNull { it.exists() }
                ?: error("Cannot locate pinyin_bigram.bin from ${File(".").absolutePath}")
            container.pinyinBigramIndex.loadFromFile(bigramFile)
            assertTrue("Mmap Bigram index should be loaded", container.pinyinBigramIndex.isLoaded())

            val lmFile = listOf(
                File("src/main/assets/pinyin_lm.bin"),
                File("app/src/main/assets/pinyin_lm.bin")
            ).firstOrNull { it.exists() }
            if (lmFile != null) {
                container.collocationLm.loadBuiltInFromFile(lmFile)
            }
        }
    }

    private val dict get() = container.pinyinDictIndex
    private val bigram get() = container.pinyinBigramIndex
    private val engine get() = container.pinyinEngine
    private val t9Engine get() = container.t9PinyinEngine

    @Before
    fun resetSessionState() {
        AppContainer.install(container)
        engine.clearAllDemotions()
        bigram.clearUserBigrams()
    }

    @Test
    fun cleanUrl_stripsTwitterAndXStatusTrackingParams() {
        val rawX = "https://x.com/simonluosa/status/2127289022615621940/video/1?a=vb6C-xgYGo0gYkaiF5c&s=19"
        assertEquals(
            "https://x.com/simonluosa/status/2127289022615621940/video/1",
            SmartInputHelper.cleanUrlTrackingParams(rawX)
        )
        assertEquals(
            "https://x.com/simonluosa/status/2127289022615621940/video/1",
            SmartInputHelper.cleanTextForPaste(rawX)
        )

        val rawTwitter = "快看这个视频 https://twitter.com/user/status/123456789?t=abcDEF&s=20&ref_src=twsrc，太厉害了！"
        assertEquals(
            "快看这个视频 https://twitter.com/user/status/123456789，太厉害了！",
            SmartInputHelper.cleanTextForPaste(rawTwitter)
        )
    }

    @Test
    fun cleanUrl_preservesFunctionalParamsOnBilibiliAndYoutube() {
        val bili = "https://www.bilibili.com/video/BV1xx411c7mD?p=2&spm_id_from=333.999.0.0&vd_source=deadbeef"
        assertEquals(
            "https://www.bilibili.com/video/BV1xx411c7mD?p=2",
            SmartInputHelper.cleanUrlTrackingParams(bili)
        )

        val yt = "https://www.youtube.com/watch?v=dQw4w9WgXcQ&si=abcdef12345&t=42"
        assertEquals(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42",
            SmartInputHelper.cleanUrlTrackingParams(yt)
        )
    }

    @Test
    fun clipboardTokenizer_segmentsChineseAndKeepsUrlsAndAsciiIntact() {
        assertTrue(dict.containsWord("输入法"))
        assertTrue(dict.containsWord("验证码"))
        assertFalse(dict.containsWord("不存在的怪词xyz"))

        val sample = "ChisaKey输入法太好用了 https://x.com/a/status/123?s=19 验证码849201"
        val tokens = SmartInputHelper.tokenizeForClipboard(sample, dict::containsWord)
        assertTrue("Should keep ChisaKey intact: $tokens", "ChisaKey" in tokens)
        assertTrue("Should segment 输入法: $tokens", "输入法" in tokens)
        assertTrue("Should keep URL intact: $tokens", "https://x.com/a/status/123?s=19" in tokens)
        assertTrue("Should segment 验证码: $tokens", "验证码" in tokens)
        assertTrue("Should keep 849201 intact: $tokens", "849201" in tokens)
    }

    @Test
    fun tapToMovePinyinCursor_mapsDisplayOffsetWithApostrophesAndCaret() {
        val rawDisplay = "ni'hao"
        val caret = SmartInputHelper.mapRawCursorToDisplayIndex(rawDisplay, 2)
        assertEquals(3, caret)

        assertEquals(1, SmartInputHelper.mapTappedDisplayOffsetToRawCursor(rawDisplay, caret, 1, 5))
        assertEquals(3, SmartInputHelper.mapTappedDisplayOffsetToRawCursor(rawDisplay, caret, 5, 5))
        assertEquals(3, SmartInputHelper.mapTappedDisplayOffsetToRawCursor(rawDisplay, -1, 4, 5))
    }

    @Test
    fun latticeSegmenter_keepsAmbiguousSplitEdgesAndRespectsApostrophe() {
        val xian = PinyinSegmenter.buildSyllableLattice("xian")
        val xianFullEdges = xian.edgesFrom.flatMap { it }.filter { it.isFullSyllable }.map { it.text to (it.start to it.end) }
        assertTrue("xian should have (xian, 0..4): $xianFullEdges", ("xian" to (0 to 4)) in xianFullEdges)
        assertTrue("xian should have (xi, 0..2): $xianFullEdges", ("xi" to (0 to 2)) in xianFullEdges)
        assertTrue("xian should have (an, 2..4): $xianFullEdges", ("an" to (2 to 4)) in xianFullEdges)

        val xiAn = PinyinSegmenter.buildSyllableLattice("xi'an")
        val xiAnFullEdges = xiAn.edgesFrom.flatMap { it }.filter { it.isFullSyllable }.map { it.text }
        assertFalse("xi'an must NOT cross explicit apostrophe with xian: $xiAnFullEdges", "xian" in xiAnFullEdges)
        assertTrue("xi'an should contain xi and an: $xiAnFullEdges", "xi" in xiAnFullEdges && "an" in xiAnFullEdges)

        val fangan = PinyinSegmenter.buildSyllableLattice("fangan")
        val fanganFull = fangan.edgesFrom.flatMap { it }.filter { it.isFullSyllable }.map { it.text to (it.start to it.end) }
        assertTrue("fangan should have fang+an: $fanganFull", ("fang" to (0 to 4)) in fanganFull && ("an" to (4 to 6)) in fanganFull)
        assertTrue("fangan should have fan+gan: $fanganFull", ("fan" to (0 to 3)) in fanganFull && ("gan" to (3 to 6)) in fanganFull)
    }

    @Test
    fun latticeAndBigram_solvesAmbiguityAndDeDiDeGrammar() {
        val settings = PadKeySettings()

        val xiAnCands = engine.queryCandidates("xi'an", emptyMap(), settings).map { it.text }
        assertEquals("xi'an should rank 西安 first, got: ${xiAnCands.take(8)}", "西安", xiAnCands.firstOrNull())

        val xianCands = engine.queryCandidates("xian", emptyMap(), settings).map { it.text }
        assertTrue("xian should include 西安 alongside single-char xian, got: ${xianCands.take(15)}", "西安" in xianCands.take(15))

        val fanganCands = engine.queryCandidates("fangan", emptyMap(), settings).map { it.text }
        assertTrue("fangan should include 方案, got: ${fanganCands.take(15)}", "方案" in fanganCands.take(15))
        assertTrue("fangan should include 反感, got: ${fanganCands.take(15)}", "反感" in fanganCands.take(15))

        val sentenceCands = engine.queryCandidates("womendefangan", emptyMap(), settings).map { it.text }
        assertEquals("womendefangan should rank 我们的方案 #1 via Bigram, got: ${sentenceCands.take(6)}", "我们的方案", sentenceCands.firstOrNull())
        assertTrue("womendefangan should also include 我们的反感, got: ${sentenceCands.take(10)}", "我们的反感" in sentenceCands.take(10))

        val zuode = engine.queryCandidates("zuodehenhao", emptyMap(), settings).map { it.text }
        assertEquals("zuodehenhao should rank 做得很好 #1 via Bigram, got: ${zuode.take(6)}", "做得很好", zuode.firstOrNull())

        val gaoxing = engine.queryCandidates("gaoxingdeshuo", emptyMap(), settings).map { it.text }
        assertTrue("gaoxingdeshuo should include 高兴地说 in top 3 via Bigram, got: ${gaoxing.take(6)}", "高兴地说" in gaoxing.take(3))

        val mixedCands = engine.queryCandidates("zgren", emptyMap(), settings).map { it.text }
        assertTrue("zgren mixed abbr should include 中国人, got: ${mixedCands.take(10)}", "中国人" in mixedCands.take(10))
    }

    @Test
    fun textBeforeCursorContext_boostsMatchingNextCandidate() {
        val settings = PadKeySettings()
        val withQu = engine.queryCandidates(
            rawInput = "xian",
            symbolUsage = emptyMap(),
            settings = settings,
            contextBeforeCursor = "我明天想去"
        ).map { it.text }
        assertTrue("Context '想去' + 'xian' should boost 西安 into top 3, got: ${withQu.take(8)}", "西安" in withQu.take(3))
    }

    @Test
    fun backspaceDemotion_demotesRejectedWordOnImmediateRetype() {
        val settings = PadKeySettings()
        val before = engine.queryCandidates("de", emptyMap(), settings).map { it.text }
        assertEquals("的", before.firstOrNull())

        engine.recordBackspaceDemotion("de", "的")
        val after = engine.queryCandidates("de", emptyMap(), settings).map { it.text }
        assertTrue("After backspace demotion, '的' should no longer be #1, got: ${after.take(6)}", after.firstOrNull() != "的")
        assertTrue("得 or 地 should rise to #1 after demoting 的, got: ${after.take(6)}", after.firstOrNull() in listOf("得", "地"))
    }

    @Test
    fun postDeleteHomophoneCorrection_surfacesDeDiDeAndUsesContext() {
        val corrections = engine.queryPostDeleteCorrections('的').map { it.text }
        assertFalse("Should exclude just-deleted '的'", "的" in corrections)
        assertTrue("Should include 得, 地, 德: ${corrections.take(10)}", "得" in corrections && "地" in corrections && "德" in corrections)

        val ctxCorrections = engine.queryPostDeleteCorrections('的', textBeforeCursor = "我做").map { it.text }
        assertEquals("After '我做' deleting '的', 得 should be #1, got: ${ctxCorrections.take(6)}", "得", ctxCorrections.firstOrNull())
    }

    @Test
    fun nextWordPrediction_servesOfflineBigramAndUserTransitions() {
        val predsWomen = engine.queryNextWordPredictions("我们").map { it.text }
        assertTrue("Predictions after '我们' should include 的 & 一起, got: $predsWomen", "的" in predsWomen && "一起" in predsWomen)

        val predsToday = engine.queryNextWordPredictions("今天").map { it.text }
        assertTrue("Predictions after '今天' should include 天气, got: $predsToday", "天气" in predsToday)

        bigram.recordUserBigram("平板", "妙控键盘")
        val userPreds = engine.queryNextWordPredictions("平板").map { it.text }
        assertEquals("Live user bigram should appear first, got: $userPreds", "妙控键盘", userPreds.firstOrNull())
    }

    @Test
    fun shuangpinEngine_decodesXiaoheZiranmaAndQueriesRealCandidates() {
        val xh = ShuangpinEngine.decode("womfdefhan", ShuangpinScheme.XIAOHE)
        assertEquals("wo'men'de'fang'an", xh.fullPinyin)

        val xhSettings = PadKeySettings(shuangpinScheme = ShuangpinScheme.XIAOHE)
        val xhCands = engine.queryCandidates("womfdefhan", emptyMap(), xhSettings).map { it.text }
        assertEquals("Xiaohe 'womfdefhan' should yield 我们的方案 #1, got: ${xhCands.take(5)}", "我们的方案", xhCands.firstOrNull())

        val zrm = ShuangpinEngine.decode("nihk", ShuangpinScheme.ZIRANMA)
        assertEquals("ni'hao", zrm.fullPinyin)
        val zrmSettings = PadKeySettings(shuangpinScheme = ShuangpinScheme.ZIRANMA)
        val zrmCands = engine.queryCandidates("nihk", emptyMap(), zrmSettings).map { it.text }
        assertEquals("Ziranma 'nihk' should yield 你好 #1, got: ${zrmCands.take(5)}", "你好", zrmCands.firstOrNull())
    }

    @Test
    fun t9PinyinEngine_decodesDigitsProvidesSyllablesAndSupportsLocking() {
        val nihao = t9Engine.query("64426")
        assertTrue("T9 '64426' should include 你好 in top 5, got: ${nihao.candidates.take(8).map { it.text }}",
            "你好" in nihao.candidates.take(5).map { it.text })
        assertTrue("T9 '64426' sidebar should include 'ni', got: ${nihao.syllableOptions}", "ni" in nihao.syllableOptions)

        val locked = t9Engine.query("64426", lockedLeadingSyllable = "mi")
        assertFalse("Locking 'mi' should filter out 你好", "你好" in locked.candidates.take(3).map { it.text })

        val zhongguo = t9Engine.query("94664486")
        assertTrue("T9 '94664486' should include 中国 in top 5, got: ${zhongguo.candidates.take(8).map { it.text }}",
            "中国" in zhongguo.candidates.take(5).map { it.text })
    }

    @Test
    fun smartOtpCleanUrlAndMixedBrandCasing_workAccurately() {
        assertEquals("849201", SmartInputHelper.extractVerificationCode("【ChisaKey】您的登录验证码为849201，5分钟内有效。"))
        assertEquals("3928", SmartInputHelper.extractVerificationCode("Your verification code is 3928."))
        assertEquals(null, SmartInputHelper.extractVerificationCode("今天天气真不错，吃了30块钱午饭"))

        assertEquals(
            "https://x.com/simonluosa/status/2127289022615621940/video/1",
            SmartInputHelper.extractCleanableUrl("分享 https://x.com/simonluosa/status/2127289022615621940/video/1?a=vb6C&s=19")
        )
        assertEquals(null, SmartInputHelper.extractCleanableUrl("https://github.com/kujochisaki3378/ChisaKey"))

        assertEquals("ChisaKey", SmartInputHelper.resolveMixedBrandCasing("chisakey"))
        assertEquals("iPhone", SmartInputHelper.resolveMixedBrandCasing("iphone"))
        assertEquals("GitHub", SmartInputHelper.resolveMixedBrandCasing("github"))
        assertEquals("DeepSeek", SmartInputHelper.resolveMixedBrandCasing("deepseek"))
    }
}
