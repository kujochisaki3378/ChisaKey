package com.padkeyext.data.pinyin

import com.padkeyext.AppContainer
import com.padkeyext.data.prefs.PadKeySettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

class PinyinEngineTest {

    companion object {
        private val container = AppContainer.createIsolated()

        @JvmStatic
        @BeforeClass
        fun setUpDict() {
            AppContainer.install(container)
            val dictFile = listOf(
                File("src/main/assets/pinyin_dict.bin"),
                File("app/src/main/assets/pinyin_dict.bin")
            ).first { it.exists() }
            dictFile.inputStream().use { stream ->
                container.pinyinDictIndex.loadFromStream(stream)
            }
            val bigramFile = listOf(
                File("src/main/assets/pinyin_bigram.bin"),
                File("app/src/main/assets/pinyin_bigram.bin")
            ).firstOrNull { it.exists() }
            if (bigramFile != null) {
                container.pinyinBigramIndex.loadFromFile(bigramFile)
            }
            val lmFile = listOf(
                File("src/main/assets/pinyin_lm.bin"),
                File("app/src/main/assets/pinyin_lm.bin")
            ).firstOrNull { it.exists() }
            if (lmFile != null) {
                container.collocationLm.loadBuiltInFromFile(lmFile)
            }
        }
    }

    private val engine get() = container.pinyinEngine

    private fun topWord(raw: String): String {
        val candidates = engine.queryCandidates(
            rawInput = raw,
            symbolUsage = emptyMap(),
            settings = PadKeySettings(),
            now = 1_700_000_000_000L
        )
        return candidates.firstOrNull()?.text ?: ""
    }

    @Test
    fun fuzzyPhraseBeatsChunkSplit() {
        assertEquals("真的假的", topWord("zhengdejiade"))
    }

    @Test
    fun transpositionTypoBeatsExactAndChunkSplit() {
        assertEquals("真的假的", topWord("zhnegdejiade"))
    }

    @Test
    fun adjacentSwapShenme() {
        assertEquals("什么", topWord("shenem"))
    }

    @Test
    fun qwertyAdjacentSubstitutionShenme() {
        assertEquals("什么", topWord("shwnme"))
    }

    @Test
    fun transpositionRuleBeijing() {
        assertEquals("北京", topWord("beijnig"))
    }

    @Test
    fun accidentalDuplicateKeyDeletionBeijing() {
        assertEquals("北京", topWord("beijjing"))
    }

    @Test
    fun exactMatchNotHijackedByFuzzy() {
        assertEquals("真的", topWord("zhende"))
        val topZhengde = topWord("zhengde")
        assertTrue("Expected exact zhengde match ('整的'/'正的'), not fuzzy '$topZhengde'", topZhengde == "整的" || topZhengde == "正的")
    }

    @Test
    fun sentenceDpComposition() {
        assertEquals("我要去北京", topWord("woyaoqubeijing"))
    }

    @Test
    fun composingDisplaySegmentationAndHint() {
        val cleanInfo = engine.formatComposingDisplay("zhengdejiade")
        assertEquals("zheng'de'jia'de", cleanInfo.displayText)
        assertEquals("", cleanInfo.correctedHint)

        val typoInfo = engine.formatComposingDisplay("zhnegdejiade")
        assertEquals("zheng'de'jia'de", typoInfo.correctedHint)
    }

    @Test
    fun repeatedKeyHoldDoesNotLag() {
        val settings = PadKeySettings()
        val startNs = System.nanoTime()
        for (ch in listOf('z', 'i', 'a')) {
            for (len in 1..30) {
                engine.queryAll(ch.toString().repeat(len), emptyMap(), settings)
            }
        }
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000
        val maxElapsedMs = if (System.getenv("CI") == "true") 800L else 250L
        assertTrue("Expected < ${maxElapsedMs}ms for 90 repeated-key queries, got ${elapsedMs}ms", elapsedMs < maxElapsedMs)

        val z10 = engine.queryAll("z".repeat(10), emptyMap(), settings)
        assertEquals("zzzzzzzzzz", z10.displayInfo.displayText)
        assertEquals("", z10.cloudQuery)
    }

    @Test
    fun singleConsonantInitialCandidates() {
        assertEquals("的", topWord("d"))
        assertEquals("我", topWord("w"))
        assertEquals("啊", topWord("a"))
    }

    @Test
    fun tripleRepeatAbbrAndVowelsPreserved() {
        val hhh = engine.queryAll("hhh", emptyMap(), PadKeySettings()).candidates
        assertTrue("Expected hhh to suggest 哈哈哈, got ${hhh.map { it.text }}", hhh.any { it.text == "哈哈哈" })
        assertEquals("啊啊啊", topWord("aaa"))
    }

    @Test
    fun niNinPoliteAssociation() {
        val settings = PadKeySettings()
        val nihao = engine.queryCandidates("nihao", emptyMap(), settings).map { it.text }
        assertTrue("Expected nihao top 2 [你好, 您好], got ${nihao.take(5)}", nihao.size >= 2 && nihao[0] == "你好" && nihao[1] == "您好")

        val ni = engine.queryCandidates("ni", emptyMap(), settings).map { it.text }
        assertTrue("Expected ni top 2 [你, 您], got ${ni.take(5)}", ni.size >= 2 && ni[0] == "你" && ni[1] == "您")

        val nin = engine.queryCandidates("nin", emptyMap(), settings).map { it.text }
        assertTrue("Expected nin top 2 [您, 你], got ${nin.take(5)}", nin.size >= 2 && nin[0] == "您" && nin[1] == "你")

        val ninhao = engine.queryCandidates("ninhao", emptyMap(), settings).map { it.text }
        assertTrue("Expected ninhao top 2 [您好, 你好], got ${ninhao.take(5)}", ninhao.size >= 2 && ninhao[0] == "您好" && ninhao[1] == "你好")
    }

    @Test
    fun composingCursorMappingInSegmentedDisplay() {
        assertEquals("zheng" to "'de'jia'de", PinyinEngine.splitDisplayAtCursor("zhengdejiade", "zheng'de'jia'de", 5))
        assertEquals("zhe" to "ng'de'jia'de", PinyinEngine.splitDisplayAtCursor("zhengdejiade", "zheng'de'jia'de", 3))
        assertEquals("" to "zheng'de'jia'de", PinyinEngine.splitDisplayAtCursor("zhengdejiade", "zheng'de'jia'de", 0))
        assertEquals("zheng'de'jia'de" to "", PinyinEngine.splitDisplayAtCursor("zhengdejiade", "zheng'de'jia'de", 12))
    }

    @Test
    fun trailingIncompletePrefixNotScrambled() {
        val info = engine.formatComposingDisplay("zhengdejiad")
        assertEquals("", info.correctedHint)
        val top = topWord("zhengdejiad")
        assertTrue("Expected zhengdejiad not to scramble into 正的极大, got $top", top != "正的极大")
    }

    @Test
    fun mixedFullAndAbbreviatedPinyin() {
        val settings = PadKeySettings()
        assertEquals("在做什么呢", topWord("zaizuosmne"))
        assertEquals("", engine.formatComposingDisplay("zaizuosmne").correctedHint)
        assertEquals("zaizuosmne", engine.bestCloudQuery("zaizuosmne", settings))

        assertEquals("不知道", topWord("bzdao"))
        assertEquals("我要去北京", topWord("woyaoqubj"))
    }

    @Test
    fun shiIncludesHistoryAndYaciExposesFullSingleChars() {
        val settings = PadKeySettings()
        val shiCands = engine.queryCandidates("shi", emptyMap(), settings).map { it.text }
        for (expected in listOf("史", "诗", "食", "适", "释")) {
            assertTrue("Expected $expected in shi candidates ($shiCands)", expected in shiCands)
        }

        val yaciCands = engine.queryCandidates("yaci", emptyMap(), settings).map { it.text }
        assertTrue(
            "Expected >= 25 candidates for yaci, got ${yaciCands.size}: $yaciCands",
            yaciCands.size >= 25
        )
    }

    @Test
    fun directMathPhysicsSymbolsWithoutVMode() {
        val settings = PadKeySettings()
        val delta = engine.queryCandidates("delta", emptyMap(), settings).map { it.text }
        assertTrue("Expected δ or Δ first for delta, got $delta", delta.firstOrNull() in listOf("δ", "Δ"))

        val kelvin = engine.queryCandidates("kaierwen", emptyMap(), settings).map { it.text }
        assertTrue("Expected K in kaierwen candidates: $kelvin", "K" in kelvin)

        val euro = engine.queryCandidates("ouyuan", emptyMap(), settings).map { it.text }
        assertTrue("Expected € in ouyuan candidates: $euro", "€" in euro)

        val triangle = engine.queryCandidates("sanjiao", emptyMap(), settings).map { it.text }
        assertTrue("Expected △ in sanjiao candidates: $triangle", "△" in triangle)
    }

    @Test
    fun missingNBeforeG_recoversZhongshanGongyuanAndShangban() {
        val settings = PadKeySettings()
        val info = engine.formatComposingDisplay("zhogshangongyuanma")
        assertEquals("zhong'shan'gong'yuan'ma", info.correctedHint)
        val cands = engine.queryCandidates("zhogshangongyuanma", emptyMap(), settings).map { it.text }
        assertEquals("Expected 中山公园吗 #1 for zhogshangongyuanma, got ${cands.take(5)}", "中山公园吗", cands.firstOrNull())

        val shagban = engine.queryCandidates("shagban", emptyMap(), settings).map { it.text }
        assertTrue("Expected 上班 in top 3 for shagban, got ${shagban.take(5)}", "上班" in shagban.take(3))
    }

    @Test
    fun multiFuzzyPinyin_worksForDoubleAndTripleFuzzyWhilePreservingExact() {
        val allFuzzy = PadKeySettings(
            fuzzyRetroflex = true,
            fuzzyNasal = true,
            fuzzyInitialNLFR = true
        )
        // Double retroflex fuzzy (previously killed by -3.85 threshold!): exact 自私 stays #1, 2-fuzzy 只是/知识 surface on page 1
        val zisi = engine.queryCandidates("zisi", emptyMap(), allFuzzy).map { it.text }
        assertEquals("自私", zisi.firstOrNull())
        assertTrue("Expected 知识 in top 10 for fuzzy zisi, got ${zisi.take(10)}", "知识" in zisi.take(10))

        val zongsan = engine.queryCandidates("zongsan", emptyMap(), allFuzzy).map { it.text }
        assertTrue("Expected 中山 in top 6 for fuzzy zongsan, got ${zongsan.take(8)}", "中山" in zongsan.take(6))

        // Combined single-syllable retroflex + nasal (previously truncated by .take(3) and -3.85!)
        val sen = engine.queryCandidates("sen", emptyMap(), allFuzzy).map { it.text }
        assertTrue("Expected 生 or 省 in fuzzy sen candidates, got ${sen.take(25)}", sen.any { it == "生" || it == "省" })

        // Double southern initial fuzzy (`n<->l`, `f<->h`)
        val lanhang = engine.queryCandidates("lanhang", emptyMap(), allFuzzy).map { it.text }
        assertTrue("Expected 南方 in top 8 for fuzzy lanhang, got ${lanhang.take(10)}", "南方" in lanhang.take(8))
        val fulan = engine.queryCandidates("fulan", emptyMap(), allFuzzy).map { it.text }
        assertTrue("Expected 湖南 in top 8 for fuzzy fulan, got ${fulan.take(10)}", "湖南" in fulan.take(8))

        // Triple fuzzy (`ch->c`, `eng->en`, `sh->s`)
        val censi = engine.queryCandidates("censi", emptyMap(), allFuzzy).map { it.text }
        assertTrue("Expected 城市 in top 8 for fuzzy censi, got ${censi.take(10)}", "城市" in censi.take(8))

        // Exact matches MUST still rank #1 when all fuzzy switches are enabled
        assertEquals("真的", engine.queryCandidates("zhende", emptyMap(), allFuzzy).firstOrNull()?.text)
        val topZhengdeFuzzy = engine.queryCandidates("zhengde", emptyMap(), allFuzzy).firstOrNull()?.text
        assertTrue("Expected exact zhengde ('整的'/'正的') to stay #1 under allFuzzy, got $topZhengdeFuzzy", topZhengdeFuzzy == "整的" || topZhengdeFuzzy == "正的")
    }

    @Test
    fun cleanFullPinyinNeverCarvesSyllablesAndRetainsOovHomophones() {
        val fuzzySettings = PadKeySettings(
            fuzzyRetroflex = true,
            fuzzyNasal = true,
            fuzzyInitialNLFR = false
        )
        val cands = engine.queryCandidates(
            rawInput = "binshousi",
            symbolUsage = emptyMap(),
            settings = fuzzySettings,
            now = 1_700_000_000_000L
        ).map { it.text }
        val top5 = cands.take(5)
        assertTrue(
            "Expected #1 for fuzzy 'binshousi' to be 3-char full-pinyin '宾寿司' or '滨寿司', got $top5",
            cands.firstOrNull() == "宾寿司" || cands.firstOrNull() == "滨寿司"
        )
        assertTrue(
            "Carved 5-char garbage '比那时候是' must never appear for 'binshousi': ${cands.take(15)}",
            "比那时候是" !in cands
        )
        assertTrue(
            "Expected both '宾寿司' and '滨寿司' in top-3 for fuzzy 'binshousi', got $top5",
            "宾寿司" in cands.take(3) && "滨寿司" in cands.take(3)
        )
        assertTrue(
            "Expected both '宾寿司' and '滨寿司' in top-5 for fuzzy 'binshousi', got $top5",
            "宾寿司" in top5 && "滨寿司" in top5
        )

        val strictSettings = PadKeySettings(
            fuzzyRetroflex = false,
            fuzzyNasal = false,
            fuzzyInitialNLFR = false
        )
        val strictTop3 = engine.queryCandidates(
            rawInput = "binshousi",
            symbolUsage = emptyMap(),
            settings = strictSettings,
            now = 1_700_000_000_000L
        ).take(3).map { it.text }
        assertTrue(
            "Expected both '宾寿司' and '滨寿司' in top-3 for strict 'binshousi', got $strictTop3",
            "宾寿司" in strictTop3 && "滨寿司" in strictTop3
        )

        // Ensure trailing incomplete prefixes, explicit apostrophes, and collocated fuzzy sentences stay intact
        val beijingd = engine.queryCandidates("beijingd", emptyMap(), fuzzySettings).take(5).map { it.text }
        assertTrue("Expected '北京的' in top-3 for 'beijingd', got $beijingd", "北京的" in beijingd.take(3))

        val woshizgr = engine.queryCandidates("woshizgr", emptyMap(), fuzzySettings).take(5).map { it.text }
        assertTrue("Expected '我是中国人' in top-5 for 'woshizgr', got $woshizgr", "我是中国人" in woshizgr)

        val xian = engine.queryCandidates("xi'an", emptyMap(), fuzzySettings).take(3).map { it.text }
        assertEquals("Expected '西安' #1 for \"xi'an\", got $xian", "西安", xian.firstOrNull())

        val collocatedFuzzy = engine.queryCandidates("binbuzhidao", emptyMap(), fuzzySettings).take(3).map { it.text }
        assertEquals("Expected collocated fuzzy '并不知道' #1 for 'binbuzhidao', got $collocatedFuzzy", "并不知道", collocatedFuzzy.firstOrNull())

        val retroflexSentence = engine.queryCandidates("wosizhongguoren", emptyMap(), fuzzySettings).take(3).map { it.text }
        assertEquals("Expected collocated fuzzy '我是中国人' #1 for 'wosizhongguoren', got $retroflexSentence", "我是中国人", retroflexSentence.firstOrNull())
    }
}
