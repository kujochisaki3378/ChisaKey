package com.padkeyext.data.pinyin

import com.padkeyext.data.db.SymbolUsageEntity
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.InputLanguage
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.prefs.PostDeleteMode
import com.padkeyext.ime.CandidateStripMode
import com.padkeyext.ime.ImeHostBridge
import com.padkeyext.ime.ImeSessionController
import com.padkeyext.ime.ImeUiState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

class ChineseScriptConverterTest {

    companion object {
        private fun findAsset(name: String): File = listOf(
            File("src/main/assets/$name"),
            File("app/src/main/assets/$name")
        ).first { it.isFile }

        @JvmStatic
        @BeforeClass
        fun loadAssets() {
            findAsset("s2t_dict.bin").inputStream().use { ChineseScriptConverter.loadFromStreamForTest(it) }
            PinyinDictIndex.loadFromFileForTest(findAsset("pinyin_dict.bin"))
            PinyinBigramIndex.loadFromFileForTest(findAsset("pinyin_bigram.bin"))
            PinyinCollocationLm.loadFromFileForTest(findAsset("pinyin_lm.bin"))
        }
    }

    @Test
    fun convertPhraseDisambiguatesOneToManyPhrases() {
        val cases = mapOf(
            "拉面" to "拉麵",
            "面包" to "麵包",
            "前面" to "前面",
            "头发" to "頭髮",
            "发展" to "發展",
            "干净" to "乾淨",
            "干活" to "幹活",
            "饼干" to "餅乾",
            "皇后" to "皇后",
            "后面" to "後面",
            "里面" to "裡面",
            "里程" to "里程",
            "台湾" to "臺灣",
            "台风" to "颱風",
            "后台" to "後臺"
        )
        for ((src, expected) in cases) {
            assertEquals("Unexpected S2T phrase conversion for $src", expected, ChineseScriptConverter.convertPhrase(src))
        }
        assertEquals(
            "前面的皇后喜歡吃拉麵和麵包",
            ChineseScriptConverter.convertPhrase("前面的皇后喜欢吃拉面和面包")
        )
    }

    @Test
    fun expandSingleCharVariantsReturnsExpectedTraditionalVariants() {
        assertEquals(listOf("面", "麵"), ChineseScriptConverter.expandSingleCharVariants("面"))
        assertEquals(listOf("發", "髮"), ChineseScriptConverter.expandSingleCharVariants("发"))
        assertEquals(listOf("後", "后"), ChineseScriptConverter.expandSingleCharVariants("后"))
        assertEquals(listOf("臺", "台", "檯", "颱"), ChineseScriptConverter.expandSingleCharVariants("台"))
        assertEquals(listOf("幹", "乾", "干"), ChineseScriptConverter.expandSingleCharVariants("干").take(3))
        assertEquals(listOf("裡", "里"), ChineseScriptConverter.expandSingleCharVariants("里").take(2))
        assertEquals(listOf("國"), ChineseScriptConverter.expandSingleCharVariants("国"))
        assertEquals(listOf("H"), ChineseScriptConverter.expandSingleCharVariants("H"))
    }

    @Test
    fun convertPhrasePreservesEnglishNumbersChemicalFormulasAndSymbols() {
        val untouched = listOf(
            "ChisaKey",
            "2026-12-26",
            "H₂O",
            "H₂SO₄",
            "CO₂",
            "CuSO₄·5H₂O",
            "Fe³⁺",
            "[Al(OH)₄]⁻",
            "2H₂ + O₂ ⟶ 2H₂O",
            "N₂ + 3H₂ ⇌ 2NH₃",
            "℃",
            "α+β=γ",
            "😊"
        )
        for (raw in untouched) {
            assertEquals("Non-Chinese token must not be altered: $raw", raw, ChineseScriptConverter.convertPhrase(raw))
        }
        assertEquals("CO₂濃度與H₂SO₄溶液", ChineseScriptConverter.convertPhrase("CO₂浓度与H₂SO₄溶液"))
    }

    @Test
    fun pinyinEngineRecallsTraditionalPhrasesExpandedSingleCharsAndUntouchedChemFormulas() {
        val tradSettings = PadKeySettings(enableTraditionalChinese = true, enableChemPinyinSuggest = true)
        val simpSettings = PadKeySettings(enableTraditionalChinese = false, enableChemPinyinSuggest = true)

        val phraseQueries = mapOf(
            "lamian" to "拉麵",
            "qianmian" to "前面",
            "toufa" to "頭髮",
            "fazhan" to "發展",
            "ganjing" to "乾淨",
            "ganhuo" to "幹活",
            "huanghou" to "皇后",
            "houmian" to "後面"
        )
        for ((py, expectedTrad) in phraseQueries) {
            val cands = PinyinEngine.queryAll(py, emptyMap(), tradSettings).candidates
            assertTrue(
                "Expected '$expectedTrad' in top candidates for '$py', got ${cands.take(6).map { it.text }}",
                cands.take(6).any { it.text == expectedTrad && it.commitText == expectedTrad }
            )
        }

        // Single-char `mian` recalls BOTH `面` and `麵` without duplicates
        val mianCands = PinyinEngine.queryAll("mian", emptyMap(), tradSettings).candidates
        val mianTexts = mianCands.map { it.commitText }
        assertTrue("Expected 面 for mian: ${mianTexts.take(10)}", "面" in mianTexts)
        assertTrue("Expected 麵 for mian: ${mianTexts.take(10)}", "麵" in mianTexts)
        assertEquals("No duplicate commitText allowed", mianTexts.size, mianTexts.toSet().size)
        val mianTraditional = mianCands.first { it.commitText == "麵" }
        assertEquals("面", mianTraditional.canonicalWord)

        // Single-char `fa` recalls BOTH `發` and `髮` without duplicates
        val faCands = PinyinEngine.queryAll("fa", emptyMap(), tradSettings).candidates
        val faTexts = faCands.map { it.commitText }
        assertTrue("Expected 發 for fa: ${faTexts.take(10)}", "發" in faTexts)
        assertTrue("Expected 髮 for fa: ${faTexts.take(10)}", "髮" in faTexts)
        assertEquals("No duplicate commitText allowed", faTexts.size, faTexts.toSet().size)
        assertEquals("发", faCands.first { it.commitText == "髮" }.canonicalWord)

        // Chemical formulas remain untouched while Chinese compound names convert cleanly
        val chemPinyinCands = PinyinEngine.queryAll("guoyanghuaqing", emptyMap(), tradSettings).candidates
        assertTrue(
            "Expected H₂O₂ untouched in guoyanghuaqing candidates: ${chemPinyinCands.take(5).map { it.text }}",
            chemPinyinCands.any { it.text == "H₂O₂" && it.commitText == "H₂O₂" }
        )
        assertTrue(
            "Expected 過氧化氫 converted in guoyanghuaqing candidates: ${chemPinyinCands.take(5).map { it.text }}",
            chemPinyinCands.any { it.text == "過氧化氫" && it.canonicalWord == "过氧化氢" }
        )

        val vcCands = PinyinEngine.queryAll("vch2so4", emptyMap(), tradSettings).candidates
        assertTrue(
            "Expected H₂SO₄ untouched in vc mode: ${vcCands.map { it.text }}",
            vcCands.any { it.text == "H₂SO₄" && it.commitText == "H₂SO₄" }
        )

        // Simplified mode remains unchanged when toggle is off
        val simpLamian = PinyinEngine.queryAll("lamian", emptyMap(), simpSettings).candidates
        assertTrue(simpLamian.take(4).any { it.text == "拉面" })
        assertFalse(simpLamian.take(4).any { it.text == "拉麵" })
    }

    @Test
    fun t9AndSessionCommitOutputTraditionalWhileLearningCanonicalSimplified() {
        val tradSettings = PadKeySettings(
            enableTraditionalChinese = true,
            enableNextWordPrediction = true,
            softPostDeleteMode = PostDeleteMode.CANDIDATES_ONLY
        )

        // T9 `32` -> `fa` expands to both `發` and `髮`
        val t9Fa = T9PinyinEngine.queryForLayout("32", ChineseKeyLayout.T9_9, settings = tradSettings)
        val t9Texts = t9Fa.candidates.map { it.commitText }
        assertTrue("Expected 發 in T9 32: ${t9Texts.take(15)}", "發" in t9Texts)
        assertTrue("Expected 髮 in T9 32: ${t9Texts.take(15)}", "髮" in t9Texts)

        // End-to-end session commit: outputs Traditional to editor, records Simplified for learning & bigrams
        val committed = StringBuilder()
        val learnedWords = mutableListOf<Pair<String, String>>()
        val learnedBigrams = mutableListOf<Pair<String, String>>()
        val uiState = MutableStateFlow(ImeUiState(inputLanguage = InputLanguage.CHINESE))
        val host = object : ImeHostBridge {
            override fun readTextBeforeCursor(maxChars: Int): CharSequence = committed.takeLast(maxChars)
            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int) {
                val del = beforeLength.coerceAtMost(committed.length)
                committed.delete(committed.length - del, committed.length)
            }
            override fun sendSoftBackspace() {
                if (committed.isNotEmpty()) committed.deleteCharAt(committed.length - 1)
            }
            override fun commitDirectText(text: String, applySmartRules: Boolean): Boolean {
                committed.append(text)
                return true
            }
            override fun commitDirectSymbolOrPair(symbol: String): Boolean {
                committed.append(symbol)
                return true
            }
            override fun markClipboardPasteUndoable(text: String) {}
            override fun onEnglishAutoSpaceCommitted(uptimeMs: Long) {}
            override fun recordEnglishAutoCorrect(raw: String, committed: String, uptimeMs: Long) {}
            override fun isLandscape(): Boolean = false
            override fun isEnglishPreferredEditor(): Boolean = false
            override fun requestCursorTracking(enabled: Boolean) {}
            override fun syncFloatingImeBar() {}
            override fun onIdleSuggestionsReset() {}
            override fun refreshEnglishAutoCap() {}
            override fun ensureRadicalDictLoadedAsync(refreshComposing: Boolean, refreshSymbols: Boolean) {}
            override fun ensureJapaneseDictLoadedAsync(raw: String, cursorPos: Int) {}
            override fun scheduleCloudQuery(lang: InputLanguage, raw: String, query: String) {}
            override fun cancelCloudQuery() {}
            override fun recordChineseWordCommit(code: String, word: String) { learnedWords.add(code to word) }
            override fun recordChineseBigramCommit(prev: String, next: String) { learnedBigrams.add(prev to next) }
            override fun recordEnglishWordCommit(word: String, prevEnglishWord: String) {}
            override fun recordSymbolUsage(symbol: String) {}
            override fun symbolUsageSnapshot(): Map<String, SymbolUsageEntity> = emptyMap()
            override fun settingsSnapshot(): PadKeySettings = tradSettings
        }
        val session = ImeSessionController(uiState, host)

        // 1. Commit `中国` -> editor gets `中國`, learning gets `中国`
        session.updateComposing("zhongguo")
        val zgIdx = uiState.value.candidates.indexOfFirst { it.text == "中國" }
        assertTrue("Expected 中國 in zhongguo candidates", zgIdx >= 0)
        session.commitCandidateAt(zgIdx)
        assertEquals("中國", committed.toString())
        assertTrue("Learning must record simplified 中国, got $learnedWords", learnedWords.contains("zhongguo" to "中国"))
        assertEquals(CandidateStripMode.PREDICTION, uiState.value.candidateStripMode)
        assertTrue("Next-word predictions should be populated", uiState.value.candidates.isNotEmpty())

        // 2. Commit `发展` after `中國` -> editor gets `中國發展`, learning & bigram stay simplified!
        session.updateComposing("fazhan")
        val fzIdx = uiState.value.candidates.indexOfFirst { it.text == "發展" }
        assertTrue("Expected 發展 in fazhan candidates", fzIdx >= 0)
        session.commitCandidateAt(fzIdx)
        assertEquals("中國發展", committed.toString())
        assertTrue("Learning must record simplified 发展, got $learnedWords", learnedWords.contains("fazhan" to "发展"))
        assertTrue(
            "Bigram must record simplified context -> target, got $learnedBigrams",
            learnedBigrams.any { it.first == "中国" && it.second == "发展" }
        )

        // 3. Commit `拉麵` then delete `'麵'` -> post-delete corrections stay Traditional and offer `'面'`
        session.updateComposing("lamian")
        val lmIdx = uiState.value.candidates.indexOfFirst { it.text == "拉麵" }
        assertTrue("Expected 拉麵 in lamian candidates", lmIdx >= 0)
        session.commitCandidateAt(lmIdx)
        assertEquals("中國發展拉麵", committed.toString())
        assertTrue(learnedWords.contains("lamian" to "拉面"))

        session.prepareIdleBackspaceCorrection(sendSoftDel = true)
        assertEquals("中國發展拉", committed.toString())
        assertEquals(CandidateStripMode.DELETE_CORRECTION, uiState.value.candidateStripMode)
        val corrTexts = uiState.value.candidates.map { it.commitText }
        assertTrue("Expected post-delete corrections to include 面: $corrTexts", "面" in corrTexts)
        assertFalse("Deleted char 麵 must not be re-offered as single-char correction", "麵" in corrTexts)
        assertFalse("Recent word 拉麵 must not be re-offered as whole-word replacement", "拉麵" in corrTexts)
    }

    @Test
    fun releaseClearsSnapshotAndReloadRestoresConversion() {
        try {
            assertTrue("Expected converter loaded before release", ChineseScriptConverter.isLoaded)
            assertEquals("拉麵", ChineseScriptConverter.convertPhrase("拉面"))

            ChineseScriptConverter.release()
            assertFalse("Expected isLoaded == false after release()", ChineseScriptConverter.isLoaded)
            assertEquals("拉面", ChineseScriptConverter.convertPhrase("拉面"))

            // Idempotent second release
            ChineseScriptConverter.release()
            assertFalse(ChineseScriptConverter.isLoaded)

            // Reloading restores full S2T/T2S functionality
            findAsset("s2t_dict.bin").inputStream().use { ChineseScriptConverter.loadFromStreamForTest(it) }
            assertTrue("Expected isLoaded == true after reload", ChineseScriptConverter.isLoaded)
            assertEquals("拉麵", ChineseScriptConverter.convertPhrase("拉面"))
            assertEquals(listOf("面", "麵"), ChineseScriptConverter.expandSingleCharVariants("面"))
            assertEquals('面', ChineseScriptConverter.toSimplifiedChar('麵'))
        } finally {
            if (!ChineseScriptConverter.isLoaded) {
                findAsset("s2t_dict.bin").inputStream().use { ChineseScriptConverter.loadFromStreamForTest(it) }
            }
        }
    }
}
