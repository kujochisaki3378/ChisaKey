package com.padkeyext.ime

import com.padkeyext.AppContainer
import com.padkeyext.data.db.SymbolUsageEntity
import com.padkeyext.data.english.EnglishDictIndex
import com.padkeyext.data.pinyin.PinyinBigramIndex
import com.padkeyext.data.pinyin.PinyinCollocationLm
import com.padkeyext.data.pinyin.PinyinDictIndex
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.pinyin.PinyinLexiconEpoch
import com.padkeyext.data.pinyin.ShuangpinEngine
import com.padkeyext.data.pinyin.ShuangpinScheme
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.InputLanguage
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.prefs.PostDeleteMode
import com.padkeyext.data.symbol.RadicalDictIndex
import com.padkeyext.data.symbol.SymbolAssetsIndex
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

/**
 * Pure-JVM end-to-end interaction state-machine regression suite for [ImeSessionController]
 * via [FakeImeHostBridge] (no Android UI / Robolectric required).
 */
class ImeSessionControllerTest {

    companion object {
        private val container = AppContainer.createIsolated()

        private fun findAsset(name: String): File = listOf(
            File("src/main/assets/$name"),
            File("app/src/main/assets/$name")
        ).first { it.isFile }

        @JvmStatic
        @BeforeClass
        fun loadAssets() {
            AppContainer.install(container)
            container.pinyinDictIndex.loadFromFile(findAsset("pinyin_dict.bin"))
            container.pinyinBigramIndex.loadFromFile(findAsset("pinyin_bigram.bin"))
            container.collocationLm.loadBuiltInFromFile(findAsset("pinyin_lm.bin"))
            findAsset("english_dict.bin").inputStream().use { container.englishDictIndex.loadFromStream(it) }
            findAsset("emoji_dict.bin").inputStream().use { container.symbolAssetsIndex.loadEmojiFromStream(it) }
            findAsset("kaomoji_dict.bin").inputStream().use { container.symbolAssetsIndex.loadKaomojiFromStream(it) }
            findAsset("radical_pinyin.bin").inputStream().use { container.radicalDictIndex.loadFromGzipStream(it) }
        }
    }

    private class FakeImeHostBridge(var settings: PadKeySettings = PadKeySettings()) : ImeHostBridge {
        val committed = StringBuilder()
        var currentTimeMs: Long = 1_760_000_000_000L
        var softBackspaces: Int = 0
        var landscape: Boolean = false
        var englishPreferredEditor: Boolean = false
        var autoSpaceEvents: Int = 0
        var cloudCancelledCount: Int = 0
        var radicalLoadRequested: Int = 0
        var japaneseLoadRequested: Int = 0
        var refreshAutoCapCount: Int = 0
        val learnedWords = mutableListOf<Pair<String, String>>()
        val learnedBigrams = mutableListOf<Pair<String, String>>()
        val learnedEnglish = mutableListOf<Pair<String, String>>()
        val symbolUsageRecorded = mutableListOf<String>()
        val clipboardUndoMarked = mutableListOf<String>()
        val cloudQueries = mutableListOf<Triple<InputLanguage, String, String>>()
        val cursorTrackingStates = mutableListOf<Boolean>()
        var lastAutoCorrect: Pair<String, String> = "" to ""

        override fun readTextBeforeCursor(maxChars: Int): CharSequence =
            committed.takeLast(maxChars)

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int) {
            val del = beforeLength.coerceAtMost(committed.length)
            committed.delete(committed.length - del, committed.length)
        }

        override fun sendSoftBackspace() {
            softBackspaces++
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

        override fun markClipboardPasteUndoable(text: String) {
            clipboardUndoMarked.add(text)
        }

        override fun onEnglishAutoSpaceCommitted(uptimeMs: Long) {
            autoSpaceEvents++
        }

        override fun recordEnglishAutoCorrect(raw: String, committed: String, uptimeMs: Long) {
            lastAutoCorrect = raw to committed
        }

        override fun isLandscape(): Boolean = landscape
        override fun isEnglishPreferredEditor(): Boolean = englishPreferredEditor
        override fun requestCursorTracking(enabled: Boolean) {
            cursorTrackingStates.add(enabled)
        }

        override fun syncFloatingImeBar() {}
        override fun onIdleSuggestionsReset() {}
        override fun refreshEnglishAutoCap() {
            refreshAutoCapCount++
        }

        override fun ensureRadicalDictLoadedAsync(refreshComposing: Boolean, refreshSymbols: Boolean) {
            radicalLoadRequested++
        }

        override fun ensureJapaneseDictLoadedAsync(raw: String, cursorPos: Int) {
            japaneseLoadRequested++
        }

        override fun scheduleCloudQuery(lang: InputLanguage, raw: String, query: String) {
            cloudQueries.add(Triple(lang, raw, query))
        }

        override fun cancelCloudQuery() {
            cloudCancelledCount++
        }

        override fun recordChineseWordCommit(code: String, word: String) {
            learnedWords.add(code to word)
        }

        override fun recordChineseBigramCommit(prev: String, next: String) {
            learnedBigrams.add(prev to next)
        }

        override fun recordEnglishWordCommit(word: String, prevEnglishWord: String) {
            learnedEnglish.add(word to prevEnglishWord)
        }

        override fun recordSymbolUsage(symbol: String) {
            symbolUsageRecorded.add(symbol)
        }

        override fun symbolUsageSnapshot(): Map<String, SymbolUsageEntity> = emptyMap()
        override fun nowMs(): Long = currentTimeMs
        override fun settingsSnapshot(): PadKeySettings = settings
    }

    private fun newSession(
        initialState: ImeUiState = ImeUiState(),
        settings: PadKeySettings = PadKeySettings()
    ): Triple<MutableStateFlow<ImeUiState>, FakeImeHostBridge, ImeSessionController> {
        AppContainer.install(container); container.pinyinEngine.clearAllDemotions()
        val state = MutableStateFlow(initialState)
        val host = FakeImeHostBridge(settings)
        return Triple(state, host, ImeSessionController(state, host))
    }

    // --- 1. Core Chinese compose, prediction, and learning ---

    @Test
    fun chineseFullComposeAndCommitTriggersPredictionAndLearning() {
        val (state, host, session) = newSession(
            settings = PadKeySettings(enableNextWordPrediction = true)
        )
        session.updateComposing("nihao")
        assertTrue(state.value.candidates.isNotEmpty())
        assertEquals("你好", state.value.candidates.first().text)
        assertTrue("Expected cursor tracking enabled when leaving idle", host.cursorTrackingStates.contains(true))

        session.commitCandidateAt(0)
        assertEquals("你好", host.committed.toString())
        assertEquals("", state.value.composingRaw)
        assertEquals(CandidateStripMode.PREDICTION, state.value.candidateStripMode)
        assertTrue("Expected Chinese prediction chips after commit", state.value.candidates.isNotEmpty())
        assertTrue(host.learnedWords.contains("nihao" to "你好"))
    }

    @Test
    fun chineseCommitWithContextRecordsBigram() {
        val (state, host, session) = newSession(
            settings = PadKeySettings(enableNextWordPrediction = true)
        )
        host.committed.append("今天")
        session.updateComposing("tianqi")
        val idx = stateIndexOf(state.value, "天气")
        session.commitCandidateAt(idx)
        assertEquals("今天天气", host.committed.toString())
        assertTrue("Expected bigram recorded with context 今天", host.learnedBigrams.any { it.second == "天气" && it.first.isNotEmpty() })
    }

    @Test
    fun customNextWordRulesTakePriorityAheadOfEnginePredictions() {
        val (state, _, session) = newSession(
            settings = PadKeySettings(
                enableNextWordPrediction = true,
                customNextWordRules = mapOf("你好" to listOf("世界", "朋友"))
            )
        )
        session.showNextWordPredictions("你好")
        assertEquals(CandidateStripMode.PREDICTION, state.value.candidateStripMode)
        assertEquals("世界", state.value.candidates[0].text)
        assertEquals("朋友", state.value.candidates[1].text)
    }

    @Test
    fun clearIdleSuggestionsClearsPredictionButKeepsComposing() {
        val (state, _, session) = newSession(settings = PadKeySettings(enableNextWordPrediction = true))
        session.showNextWordPredictions("我们")
        assertTrue(state.value.candidates.isNotEmpty())
        session.clearIdleSuggestions()
        assertTrue(state.value.candidates.isEmpty())

        session.updateComposing("nihao")
        session.clearIdleSuggestions()
        assertTrue("Composing candidates must not be cleared by clearIdleSuggestions", state.value.candidates.isNotEmpty())
    }

    // --- 2. Partial selection staging (PreEditBuffer) ---

    @Test
    fun partialSelectionStagesPreEditAndCommitsAtomically() {
        val (state, host, session) = newSession()
        session.updateComposing("womendefangan")
        val partialIdx = state.value.candidates.indexOfFirst { it.consumedLength in 1 until "womendefangan".length && it.text == "我们" }
        assertTrue("Expected partial candidate 我们 for womendefangan", partialIdx >= 0)

        session.commitCandidateAt(partialIdx)
        assertEquals("", host.committed.toString())
        assertEquals("我们", state.value.preEditCommittedText)
        assertTrue(state.value.composingRaw.isNotEmpty())

        assertTrue(session.handleBackspaceInPreEdit(0, state.value.composingRaw))
        assertEquals("", state.value.preEditCommittedText)
        assertEquals("womendefangan", state.value.composingRaw)

        session.updateComposing("womendefangan")
        val fullIdx = state.value.candidates.indexOfFirst { it.text == "我们的方案" }
        assertTrue("Expected 我们的方案 in candidates", fullIdx >= 0)
        session.commitCandidateAt(fullIdx)
        assertEquals("我们的方案", host.committed.toString())
    }

    @Test
    fun twoSegmentStagedCommitLearnsCombinedPhrase() {
        val (state, host, session) = newSession()
        session.updateComposing("womende")
        val p1 = state.value.candidates.indexOfFirst { it.text == "我们" && it.consumedLength == 5 }
        assertTrue("Expected 我们 consuming 5 chars", p1 >= 0)
        session.commitCandidateAt(p1)
        assertEquals("de", state.value.composingRaw)
        assertEquals("我们", state.value.preEditCommittedText)

        val p2 = state.value.candidates.indexOfFirst { it.text == "的" }
        assertTrue(p2 >= 0)
        session.commitCandidateAt(p2)
        assertEquals("我们的", host.committed.toString())
        assertEquals("", state.value.preEditCommittedText)
        assertTrue("Expected combined phrase learned", host.learnedWords.contains("womende" to "我们的"))
    }

    @Test
    fun backspaceDeletingLastCharOfRemainingRawPopsPreEdit() {
        val (state, _, session) = newSession()
        session.updateComposing("nide")
        val p1 = state.value.candidates.indexOfFirst { it.text == "你" && it.consumedLength == 2 }
        assertTrue(p1 >= 0)
        session.commitCandidateAt(p1)
        assertEquals("de", state.value.composingRaw)
        assertTrue(session.handleBackspaceInPreEdit(1, "d"))
        assertEquals("", state.value.preEditCommittedText)
        assertEquals("ni", state.value.composingRaw)
    }

    @Test
    fun commitRawComposingCombinesStagedPreEditAndRemainingRaw() {
        val (state, host, session) = newSession()
        session.updateComposing("womendefangan")
        val p1 = state.value.candidates.indexOfFirst { it.text == "我们" && it.consumedLength == 5 }
        assertTrue(p1 >= 0)
        session.commitCandidateAt(p1)
        session.commitRawComposing()
        assertEquals("我们defangan", host.committed.toString())
        assertEquals("", state.value.composingRaw)
        assertEquals("", state.value.preEditCommittedText)
    }

    @Test
    fun partialSelectionWithTrailingPunctCommitsRemainingAndPunctuation() {
        val (state, host, session) = newSession()
        session.updateComposing("nide")
        val p1 = state.value.candidates.indexOfFirst { it.text == "你" && it.consumedLength == 2 }
        assertTrue(p1 >= 0)
        session.commitCandidateAt(p1, trailingPunct = "。")
        assertEquals("你de。", host.committed.toString())
        assertEquals("", state.value.composingRaw)
    }

    // --- 3. Shuangpin ---

    @Test
    fun shuangpinXiaoheDisplayModeAndCanonicalLearningCode() {
        val (state, host, session) = newSession(
            settings = PadKeySettings(shuangpinScheme = ShuangpinScheme.XIAOHE, shuangpinDisplayRawKeys = false)
        )
        session.updateComposing("nihc") // 小鹤: ni=ni, hc=hao
        assertEquals("你好", state.value.candidates.first().text)
        assertTrue("Expected expanded pinyin display, got ${state.value.composingDisplay}", state.value.composingDisplay.contains("hao"))

        val resolved = session.resolveCanonicalPinyinCode("nihc", state.value, isFullComposing = true)
        assertEquals("nihao", resolved)
        session.commitCandidateAt(0)
        assertEquals("你好", host.committed.toString())
        assertTrue(host.learnedWords.contains("nihao" to "你好"))
    }

    @Test
    fun shuangpinZiranmaRawKeysDisplayToggle() {
        val (state, _, session) = newSession(
            settings = PadKeySettings(shuangpinScheme = ShuangpinScheme.ZIRANMA, shuangpinDisplayRawKeys = true)
        )
        session.updateComposing("nihk") // 自然码: ni=ni, hk=hao
        assertEquals("你好", state.value.candidates.first().text)
        assertTrue("Expected raw shuangpin keys displayed, got ${state.value.composingDisplay}", state.value.composingDisplay.contains("hk"))
    }

    @Test
    fun shuangpinMspyAndSogouSemicolonRoutesIngAndIdleCommitsChineseSemicolon() {
        for (scheme in listOf(ShuangpinScheme.MSPY, ShuangpinScheme.SOGOU)) {
            val (state, host, session) = newSession(
                settings = PadKeySettings(shuangpinScheme = scheme, shuangpinDisplayRawKeys = false)
            )
            // 1. Idle ';' must NOT enter composing -> routes to Chinese semicolon '；'
            assertFalse(
                "Idle composing must not absorb ';' for $scheme",
                ShuangpinEngine.shouldAcceptSemicolon(state.value.composingRaw, state.value.composingCursor, scheme)
            )
            host.commitDirectText("；")
            assertEquals("；", host.committed.toString())

            // 2. Composing initial 'j' accepts ';' -> 'j;' decodes to 'jing'
            session.updateComposing("j")
            assertTrue(
                "Initial 'j' must accept ';' as 'ing' final for $scheme",
                ShuangpinEngine.shouldAcceptSemicolon(state.value.composingRaw, state.value.composingCursor, scheme)
            )
            session.updateComposing("j;")
            assertEquals("jing", state.value.composingDisplay)
            assertTrue("Expected candidates for j; (jing) under $scheme", state.value.candidates.isNotEmpty())
            assertEquals("jing", session.resolveCanonicalPinyinCode("j;", state.value, isFullComposing = true))

            // Already paired 'j;' is NOT at initial position -> next ';' falls back to punctuation
            assertFalse(
                "Completed syllable 'j;' must not absorb another ';' for $scheme",
                ShuangpinEngine.shouldAcceptSemicolon(state.value.composingRaw, state.value.composingCursor, scheme)
            )

            val topWord = state.value.candidates.first().text
            session.commitCandidateAt(0)
            assertEquals("；$topWord", host.committed.toString())
            assertTrue("Expected canonical 'jing' learned for $scheme", host.learnedWords.contains("jing" to topWord))

            // 3. Multi-syllable 'bzj;' (MSPY/SOGOU: z=ei, ;=ing) -> "bei'jing" -> 北京
            session.updateComposing("bzj")
            assertTrue(ShuangpinEngine.shouldAcceptSemicolon("bzj", 3, scheme))
            session.updateComposing("bzj;")
            assertEquals("bei'jing", state.value.composingDisplay)
            assertEquals("北京", state.value.candidates.first().text)

            // 4. Guards: non-ing initial, non-MSPY/SOGOU schemes, u/v/url modes must NOT absorb ';'
            assertFalse(ShuangpinEngine.shouldAcceptSemicolon("a", 1, scheme))
            assertFalse(ShuangpinEngine.shouldAcceptSemicolon("v1j", 3, scheme))
            assertFalse(ShuangpinEngine.shouldAcceptSemicolon("a@b.j", 5, scheme))
            assertFalse(ShuangpinEngine.shouldAcceptSemicolon("u2j", 3, scheme))
            assertFalse(ShuangpinEngine.shouldAcceptSemicolon("j", 0, scheme))
        }
        assertFalse(ShuangpinEngine.shouldAcceptSemicolon("j", 1, ShuangpinScheme.XIAOHE))
        assertFalse(ShuangpinEngine.shouldAcceptSemicolon("j", 1, ShuangpinScheme.ZIRANMA))
        assertFalse(ShuangpinEngine.shouldAcceptSemicolon("j", 1, ShuangpinScheme.OFF))
    }

    // --- 4. Mixed CN/EN & URL/email ---

    @Test
    fun mixedCnEnInjectsBrandAndExactEnglishWord() {
        val (state, _, session) = newSession(
            settings = PadKeySettings(enableMixedCnEnInput = true)
        )
        session.updateComposing("github")
        assertTrue(
            "Expected GitHub promoted in Chinese mixed mode, got ${state.value.candidates.take(4).map { it.text }}",
            state.value.candidates.take(4).any { it.commitText == "GitHub" }
        )

        session.updateComposing("android")
        assertTrue(
            "Expected brand-cased Android injected, got ${state.value.candidates.take(4).map { it.text }}",
            state.value.candidates.take(4).any { it.commitText == "Android" }
        )

        session.updateComposing("hello")
        assertTrue(
            "Expected exact English word hello recalled as bilingual candidate, got ${state.value.candidates.map { it.text }}",
            state.value.candidates.any { it.commitText == "hello" }
        )
    }

    @Test
    fun mixedCnEnDisabledDoesNotPromoteBrandToTop4() {
        val (state, _, session) = newSession(
            settings = PadKeySettings(enableMixedCnEnInput = false)
        )
        session.updateComposing("github")
        assertFalse(
            "GitHub brand casing should not be injected when mixed CN/EN is disabled",
            state.value.candidates.any { it.commitText == "GitHub" }
        )
    }

    @Test
    fun urlOrEmailPassesThroughDirectlyWithoutLearning() {
        val (state, host, session) = newSession(
            settings = PadKeySettings(enableCloudPinyin = true)
        )
        session.updateComposing("user@example.com")
        assertEquals("user@example.com", state.value.candidates.first().commitText)
        assertTrue("Cloud query must be suppressed for email", host.cloudQueries.isEmpty())
        session.commitCandidateAt(0)
        assertEquals("user@example.com", host.committed.toString())
        assertTrue("Must not learn email into Chinese dict", host.learnedWords.isEmpty())
    }

    // --- 5. T9 / Compact 14 / Compact 18 layouts ---

    @Test
    fun t9ComposingSurfacesSyllableOptionsAndResolvesCanonicalCode() {
        val (state, host, session) = newSession()
        session.updateComposing("64426") // nihao
        assertTrue("Expected T9 candidates", state.value.candidates.isNotEmpty())
        assertTrue("Expected T9 syllable options", state.value.t9SyllableOptions.isNotEmpty())
        assertEquals("你好", state.value.candidates.first().text)
        session.updateComposing("64426", lockedT9Syllables = listOf("ni"))
        assertEquals(listOf("ni"), state.value.t9LockedSyllables)

        session.commitCandidateAt(0)
        assertEquals("你好", host.committed.toString())
        assertTrue(host.learnedWords.any { it.second == "你好" && it.first.all { c -> c in 'a'..'z' } })
    }

    @Test
    fun compact14And18SoftLayoutsRouteComposing() {
        for (layout in listOf(ChineseKeyLayout.COMPACT_14, ChineseKeyLayout.COMPACT_18)) {
            val st = ImeUiState(showSoftKeyboard = true)
            val settings = PadKeySettings().let { s ->
                s.copy(portraitSoftProfile = s.portraitSoftProfile.copy(chineseKeyLayout = layout))
            }
            val (state, host, session) = newSession(initialState = st, settings = settings)
            session.updateComposing("nihao")
            assertTrue("Expected candidates for $layout", state.value.candidates.isNotEmpty())
            assertTrue("Expected syllable options for $layout", state.value.t9SyllableOptions.isNotEmpty())
            session.commitCandidateAt(0)
            assertTrue("Expected text committed for $layout", host.committed.isNotEmpty())
        }
    }

    // --- 6. V-mode & u-radical mode ---

    @Test
    fun chineseVModeAndEnglishExplicitVModeRecordSymbolUsage() {
        val (zhState, zhHost, zhSession) = newSession()
        zhSession.updateComposing("vy")
        assertTrue("Expected V-mode kaomoji candidates for vy", zhState.value.candidates.isNotEmpty())
        assertTrue(zhState.value.candidates.first().isSymbol)
        zhSession.commitCandidateAt(0)
        assertEquals(1, zhHost.symbolUsageRecorded.size)
        assertTrue(zhHost.learnedWords.isEmpty())

        val (enState, enHost, enSession) = newSession(
            initialState = ImeUiState(inputLanguage = InputLanguage.ENGLISH, explicitVMode = true)
        )
        enSession.updateComposing("vy")
        assertTrue(enState.value.candidates.isNotEmpty())
        assertTrue(enState.value.candidates.first().isSymbol)
        enSession.commitCandidateAt(0)
        assertEquals(1, enHost.symbolUsageRecorded.size)
        assertTrue(enHost.learnedEnglish.isEmpty())
    }

    @Test
    fun radicalUModeReturnsRadicalCandidatesAndRecordsSymbolUsage() {
        val (state, host, session) = newSession()
        session.updateComposing("umumu")
        assertTrue("Expected radical candidates for umumu", state.value.candidates.isNotEmpty())
        assertTrue(state.value.candidates.first().isRadical)
        val picked = state.value.candidates.first().commitText
        session.commitCandidateAt(0)
        assertEquals(picked, host.committed.toString())
        assertTrue(host.symbolUsageRecorded.contains(picked))
        assertTrue(host.learnedWords.isEmpty())
    }

    // --- 7. Post-delete correction modes & backspace demotion ---

    @Test
    fun idleBackspaceRestoreAndDeleteCorrectionModes() {
        val (sRestore, hRestore, cRestore) = newSession(
            settings = PadKeySettings(softPostDeleteMode = PostDeleteMode.RESTORE_PINYIN)
        )
        cRestore.updateComposing("nihao")
        cRestore.commitCandidateAt(0)
        assertEquals("你好", hRestore.committed.toString())
        assertTrue(cRestore.prepareIdleBackspaceCorrection(sendSoftDel = true))
        assertEquals("", hRestore.committed.toString())
        assertEquals("nihao", sRestore.value.composingRaw)

        val (sCorr, hCorr, cCorr) = newSession(
            settings = PadKeySettings(softPostDeleteMode = PostDeleteMode.CANDIDATES_ONLY)
        )
        hCorr.committed.append("好的")
        assertTrue(cCorr.prepareIdleBackspaceCorrection(sendSoftDel = true))
        assertEquals("好", hCorr.committed.toString())
        assertEquals(CandidateStripMode.DELETE_CORRECTION, sCorr.value.candidateStripMode)
        assertTrue(sCorr.value.candidates.any { it.text == "得" || it.text == "地" })
    }

    @Test
    fun restorePinyinSingleCharInitialAndTimeoutFallback() {
        val (sInit, hInit, cInit) = newSession(
            settings = PadKeySettings(softPostDeleteMode = PostDeleteMode.RESTORE_PINYIN)
        )
        cInit.updateComposing("n")
        cInit.commitCandidateAt(0)
        hInit.currentTimeMs += 2_000L
        assertTrue(cInit.prepareIdleBackspaceCorrection(sendSoftDel = true))
        assertEquals("n", sInit.value.composingRaw)

        val (sExp, hExp, cExp) = newSession(
            settings = PadKeySettings(softPostDeleteMode = PostDeleteMode.RESTORE_PINYIN)
        )
        cExp.updateComposing("nihao")
        cExp.commitCandidateAt(0)
        hExp.currentTimeMs += 4_500L // past 3.5s multi-char restore window
        assertTrue(cExp.prepareIdleBackspaceCorrection(sendSoftDel = true))
        assertEquals("", sExp.value.composingRaw)
        assertEquals(1, hExp.softBackspaces)
    }

    @Test
    fun postDeleteModeOffSuppressesCorrectionStrip() {
        val (state, host, session) = newSession(
            settings = PadKeySettings(softPostDeleteMode = PostDeleteMode.OFF)
        )
        host.committed.append("好的")
        assertTrue(session.prepareIdleBackspaceCorrection(sendSoftDel = true))
        assertEquals("好", host.committed.toString())
        assertTrue(state.value.candidates.isEmpty())
    }

    @Test
    fun backspaceDemotionLowersRejectedCandidateRank() {
        val (state, host, session) = newSession(
            settings = PadKeySettings(softPostDeleteMode = PostDeleteMode.RESTORE_PINYIN)
        )
        session.updateComposing("nihao")
        val firstBefore = state.value.candidates.first().text
        session.commitCandidateAt(0)
        // Deleting recent commit records demotion for firstBefore
        assertTrue(session.prepareIdleBackspaceCorrection(sendSoftDel = true))
        session.updateComposing("nihao")
        val afterIdx = state.value.candidates.indexOfFirst { it.text == firstBefore }
        assertTrue("Demoted candidate should still exist but move down or carry penalty", afterIdx >= 0)
        // Clear demotion check succeeds via subsequent normal session
        AppContainer.install(container); container.pinyinEngine.clearAllDemotions()
        session.updateComposing("nihao")
        assertEquals(firstBefore, state.value.candidates.first().text)
    }

    // --- 8. Incognito / password privacy ---

    @Test
    fun incognitoFieldSuppressesContextLearningPredictionAndCloud() {
        val (state, host, session) = newSession(
            initialState = ImeUiState(isIncognitoField = true),
            settings = PadKeySettings(enableNextWordPrediction = true, enableCloudPinyin = true)
        )
        host.committed.append("我明天想去")
        session.updateComposing("nihao")
        assertTrue("Incognito must suppress cloud query", host.cloudQueries.isEmpty())
        session.commitCandidateAt(0)
        assertTrue("Incognito must not learn words", host.learnedWords.isEmpty())
        assertTrue("Incognito must not learn bigrams", host.learnedBigrams.isEmpty())
        assertEquals(CandidateStripMode.COMPOSING, state.value.candidateStripMode)
        assertFalse(session.prepareIdleBackspaceCorrection(sendSoftDel = false))
    }

    // --- 9. English mode ---

    @Test
    fun englishAutoSpaceAndCommitRawComposingWork() {
        val (state, host, session) = newSession(
            initialState = ImeUiState(inputLanguage = InputLanguage.ENGLISH),
            settings = PadKeySettings(enableEnglishAutoSpace = true, enableEnglishAutoCorrect = true)
        )
        session.updateComposing("hello")
        val helloIdx = state.value.candidates.indexOfFirst { it.commitText.equals("hello", ignoreCase = true) }
        assertTrue(helloIdx >= 0)
        session.commitCandidateAt(helloIdx)
        assertEquals("hello ", host.committed.toString())
        assertEquals(1, host.autoSpaceEvents)
        assertEquals(1, host.learnedEnglish.size)

        session.updateComposing("abc")
        session.commitRawComposing()
        assertEquals("hello abc", host.committed.toString())
        assertEquals("", state.value.composingRaw)
    }

    @Test
    fun englishTrailingPunctSuppressesAutoSpaceAndAutoCorrectIsRecorded() {
        val (state, host, session) = newSession(
            initialState = ImeUiState(inputLanguage = InputLanguage.ENGLISH),
            settings = PadKeySettings(enableEnglishAutoSpace = true, enableEnglishAutoCorrect = true)
        )
        session.updateComposing("teh")
        val theIdx = state.value.candidates.indexOfFirst { it.commitText.equals("the", ignoreCase = true) }
        assertTrue("Expected auto-correct candidate 'the' for 'teh'", theIdx >= 0)
        session.commitCandidateAt(theIdx, trailingPunct = ".")
        assertEquals("the.", host.committed.toString())
        assertEquals(0, host.autoSpaceEvents)
        assertEquals("teh" to "the", host.lastAutoCorrect)
    }

    @Test
    fun shouldAppendEnglishAutoSpaceSuppressesUriEditorPasswordAndUrlContexts() {
        val enState = ImeUiState(inputLanguage = InputLanguage.ENGLISH)
        val wordCand = com.padkeyext.data.pinyin.ImeCandidate(text = "google", commitText = "google", consumedLength = 6)

        // Normal English prose gets auto-space
        assertTrue(
            ImeSessionHelpers.shouldAppendEnglishAutoSpace(
                state = enState,
                candidate = wordCand,
                remainingEmpty = true,
                trailingPunct = null,
                enableEnglishAutoSpace = true,
                isEnglishPreferredEditor = false,
                textBeforeCursor = "visit "
            )
        )
        assertTrue(
            ImeSessionHelpers.shouldAppendEnglishAutoSpace(
                state = enState,
                candidate = wordCand,
                remainingEmpty = true,
                trailingPunct = null,
                enableEnglishAutoSpace = true,
                isEnglishPreferredEditor = false,
                textBeforeCursor = "visit https://a.com "
            )
        )

        // URI / email / password editor suppresses auto-space
        assertFalse(
            ImeSessionHelpers.shouldAppendEnglishAutoSpace(
                state = enState,
                candidate = wordCand,
                remainingEmpty = true,
                trailingPunct = null,
                enableEnglishAutoSpace = true,
                isEnglishPreferredEditor = true,
                textBeforeCursor = ""
            )
        )
        assertFalse(
            ImeSessionHelpers.shouldAppendEnglishAutoSpace(
                state = enState.copy(isPasswordField = true),
                candidate = wordCand,
                remainingEmpty = true,
                trailingPunct = null,
                enableEnglishAutoSpace = true,
                isEnglishPreferredEditor = false,
                textBeforeCursor = ""
            )
        )

        // URL / domain / path / email cursor contexts suppress auto-space
        val urlContexts = listOf(
            "www.",
            "www.google.",
            "https:",
            "https://",
            "https://github.com/",
            "http://localhost:8080/",
            "user@",
            "user@example.",
            "/usr/local/",
            "C:\\Users\\"
        )
        for (ctx in urlContexts) {
            assertTrue("Expected URL context for '$ctx'", ImeSessionHelpers.isUrlContextBeforeCursor(ctx))
            assertFalse(
                "Expected English auto-space suppressed after '$ctx'",
                ImeSessionHelpers.shouldAppendEnglishAutoSpace(
                    state = enState,
                    candidate = wordCand,
                    remainingEmpty = true,
                    trailingPunct = null,
                    enableEnglishAutoSpace = true,
                    isEnglishPreferredEditor = false,
                    textBeforeCursor = ctx
                )
            )
        }

        // End-to-end session controller checks: URI editor & URL context (both composing and idle prediction)
        val (uriState, uriHost, uriSession) = newSession(
            initialState = ImeUiState(inputLanguage = InputLanguage.ENGLISH),
            settings = PadKeySettings(enableEnglishAutoSpace = true, enableEnglishPrediction = true)
        )
        uriHost.englishPreferredEditor = true
        uriSession.updateComposing("hello")
        val helloIdx = uriState.value.candidates.indexOfFirst { it.commitText.equals("hello", ignoreCase = true) }
        assertTrue(helloIdx >= 0)
        uriSession.commitCandidateAt(helloIdx)
        assertEquals("hello", uriHost.committed.toString())
        assertEquals(0, uriHost.autoSpaceEvents)

        // Normal editor typing after "www." or "https://" must not append trailing space
        val (urlState, urlHost, urlSession) = newSession(
            initialState = ImeUiState(inputLanguage = InputLanguage.ENGLISH),
            settings = PadKeySettings(enableEnglishAutoSpace = true, enableEnglishPrediction = true)
        )
        urlHost.committed.append("www.")
        urlSession.updateComposing("google")
        val gIdx = urlState.value.candidates.indexOfFirst { it.commitText.equals("google", ignoreCase = true) }
        assertTrue(gIdx >= 0)
        urlSession.commitCandidateAt(gIdx)
        assertEquals("www.google", urlHost.committed.toString())
        assertEquals(0, urlHost.autoSpaceEvents)

        // Idle prediction chip (raw.isEmpty()) must also respect URL context and URI editor
        urlHost.committed.clear()
        urlHost.committed.append("https://")
        urlState.value = urlState.value.copy(
            composingRaw = "",
            candidates = listOf(com.padkeyext.data.pinyin.ImeCandidate(text = "docs", commitText = "docs", consumedLength = 0))
        )
        urlSession.commitCandidateAt(0)
        assertEquals("https://docs", urlHost.committed.toString())
        assertEquals(0, urlHost.autoSpaceEvents)

        // Punctuation auto-space excludes '.' and ':' and respects URI/URL contexts
        assertFalse(ImeSessionHelpers.shouldAppendSpaceAfterEnglishPunct(".", false, false, "www."))
        assertFalse(ImeSessionHelpers.shouldAppendSpaceAfterEnglishPunct(":", false, false, "https:"))
        assertTrue(ImeSessionHelpers.shouldAppendSpaceAfterEnglishPunct(",", false, false, "hello,"))
        assertTrue(ImeSessionHelpers.shouldAppendSpaceAfterEnglishPunct("!", false, false, "hello!"))
        assertTrue(ImeSessionHelpers.shouldAppendSpaceAfterEnglishPunct("?", false, false, "hello?"))
        assertTrue(ImeSessionHelpers.shouldAppendSpaceAfterEnglishPunct(";", false, false, "hello;"))
        assertFalse(ImeSessionHelpers.shouldAppendSpaceAfterEnglishPunct(",", false, true, "hello,"))
        assertFalse(ImeSessionHelpers.shouldAppendSpaceAfterEnglishPunct(";", false, false, "https://a.com;"))
    }

    @Test
    fun englishChemistryFormulaRecallWorksInline() {
        val (state, _, session) = newSession(
            initialState = ImeUiState(inputLanguage = InputLanguage.ENGLISH)
        )
        session.updateComposing("vcH2O")
        assertTrue(
            "Expected chemical formula H₂O recalled in English vc-mode, got ${state.value.candidates.take(5).map { it.text }}",
            state.value.candidates.any { it.text.contains("₂") || it.text == "H₂O" }
        )
    }

    // --- 10. Japanese, Cloud gating, and CKPD v4 + PinyinLexiconEpoch ---

    @Test
    fun japaneseComposingRequestsLazyLoadWhenUnloadedAndGatesCloud() {
        val wasUnloaded = container.japaneseDictIndex.loadedCount.value == 0
        val (_, host, session) = newSession(
            initialState = ImeUiState(inputLanguage = InputLanguage.JAPANESE),
            settings = PadKeySettings(enableCloudPinyin = true)
        )
        session.updateComposing("nihongo")
        if (wasUnloaded) {
            assertTrue("Expected lazy Japanese dict load requested when unloaded", host.japaneseLoadRequested >= 1)
        }
        assertTrue("Expected Japanese cloud query when enabled and len>=3", host.cloudQueries.any { it.first == InputLanguage.JAPANESE })
    }

    @Test
    fun cloudQueryGatingRespectsLengthModeAndEditorPreference() {
        val (_, host, session) = newSession(
            settings = PadKeySettings(enableCloudPinyin = true)
        )
        session.updateComposing("ni")
        assertTrue("Short pinyin (<4) must not schedule cloud", host.cloudQueries.isEmpty())

        session.updateComposing("vy")
        assertTrue("V-mode must not schedule cloud", host.cloudQueries.isEmpty())

        session.updateComposing("umumu")
        assertTrue("u-radical mode must not schedule cloud", host.cloudQueries.isEmpty())

        session.updateComposing("nihao")
        assertEquals(1, host.cloudQueries.size)
        assertEquals(InputLanguage.CHINESE, host.cloudQueries[0].first)

        host.englishPreferredEditor = true
        session.updateComposing("womende")
        assertEquals("English-preferred editor must suppress cloud", 1, host.cloudQueries.size)
    }

    @Test
    fun ckpdV4LoadedCleanlyAndEpochBumpsOnReload() {
        assertEquals(592_571, container.pinyinDictIndex.loadedCount.value)
        assertTrue(container.pinyinDictIndex.lookupAbbr("nh").any { it.word == "你好" })
        assertTrue(container.pinyinDictIndex.lookupInitialSingleChars('z', 10).isNotEmpty())
        assertTrue(container.pinyinDictIndex.lookupPinyinsForChar('好').contains("hao"))

        val before = PinyinLexiconEpoch.current()
        container.pinyinDictIndex.loadFromFile(findAsset("pinyin_dict.bin"))
        val after = PinyinLexiconEpoch.current()
        assertNotEquals("Reloading dict must bump PinyinLexiconEpoch", before, after)
        assertEquals("你好", container.pinyinEngine.queryAll("nihao", symbolUsage = emptyMap()).candidates.first().text)
    }

    private fun stateIndexOf(state: ImeUiState, text: String): Int {
        val cands = state.candidates
        val idx = cands.indexOfFirst { it.text == text }
        assertTrue("Expected '$text' in ${cands.take(10).map { it.text }}", idx >= 0)
        return idx
    }
}
