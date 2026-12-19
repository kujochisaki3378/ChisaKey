package com.padkeyext.ime

import com.padkeyext.data.db.SymbolUsageEntity
import com.padkeyext.data.pinyin.PinyinBigramIndex
import com.padkeyext.data.pinyin.PinyinCollocationLm
import com.padkeyext.data.pinyin.PinyinDictIndex
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.prefs.PostDeleteMode
import com.padkeyext.data.prefs.InputLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

/**
 * Pure-JVM end-to-end tests for [ImeSessionController] via [FakeImeHostBridge] (no Android UI / Robolectric).
 */
class ImeSessionControllerTest {

    companion object {
        @JvmStatic
        @BeforeClass
        fun loadAssets() {
            val dict = listOf(File("src/main/assets/pinyin_dict.bin"), File("app/src/main/assets/pinyin_dict.bin")).first { it.isFile }
            val bigram = listOf(File("src/main/assets/pinyin_bigram.bin"), File("app/src/main/assets/pinyin_bigram.bin")).first { it.isFile }
            val lm = listOf(File("src/main/assets/pinyin_lm.bin"), File("app/src/main/assets/pinyin_lm.bin")).firstOrNull { it.isFile }
            PinyinDictIndex.loadFromFileForTest(dict)
            PinyinBigramIndex.loadFromFileForTest(bigram)
            if (lm != null) PinyinCollocationLm.loadFromFileForTest(lm)
        }
    }

    private class FakeImeHostBridge(var settings: PadKeySettings = PadKeySettings()) : ImeHostBridge {
        val committed = StringBuilder()
        var currentTimeMs: Long = 1_760_000_000_000L
        var softBackspaces: Int = 0
        val learnedWords = mutableListOf<Pair<String, String>>()
        val learnedBigrams = mutableListOf<Pair<String, String>>()
        val learnedEnglish = mutableListOf<String>()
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

        override fun commitDirectText(text: String, applySmartRules: Boolean) {
            committed.append(text)
        }

        override fun commitDirectSymbolOrPair(symbol: String) {
            committed.append(symbol)
        }

        override fun markClipboardPasteUndoable(text: String) {}
        override fun onEnglishAutoSpaceCommitted(uptimeMs: Long) {}
        override fun recordEnglishAutoCorrect(raw: String, committed: String, uptimeMs: Long) {
            lastAutoCorrect = raw to committed
        }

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

        override fun recordChineseWordCommit(code: String, word: String) {
            learnedWords.add(code to word)
        }

        override fun recordChineseBigramCommit(prev: String, next: String) {
            learnedBigrams.add(prev to next)
        }

        override fun recordEnglishWordCommit(word: String, prevEnglishWord: String) {
            learnedEnglish.add(word)
        }

        override fun recordSymbolUsage(symbol: String) {}
        override fun symbolUsageSnapshot(): Map<String, SymbolUsageEntity> = emptyMap()
        override fun nowMs(): Long = currentTimeMs
        override fun settingsSnapshot(): PadKeySettings = settings
    }

    private fun newSession(
        initialState: ImeUiState = ImeUiState(),
        settings: PadKeySettings = PadKeySettings()
    ): Triple<MutableStateFlow<ImeUiState>, FakeImeHostBridge, ImeSessionController> {
        PinyinEngine.clearAllDemotionsForTest()
        val state = MutableStateFlow(initialState)
        val host = FakeImeHostBridge(settings)
        return Triple(state, host, ImeSessionController(state, host))
    }

    @Test
    fun chineseFullComposeAndCommitTriggersPredictionAndLearning() {
        val (state, host, session) = newSession(
            settings = PadKeySettings(enableNextWordPrediction = true)
        )
        session.updateComposing("nihao")
        assertTrue(state.value.candidates.isNotEmpty())
        assertEquals("你好", state.value.candidates.first().text)

        session.commitCandidateAt(0)
        assertEquals("你好", host.committed.toString())
        assertEquals("", state.value.composingRaw)
        assertEquals(CandidateStripMode.PREDICTION, state.value.candidateStripMode)
        assertTrue("Expected Chinese prediction chips after commit", state.value.candidates.isNotEmpty())
        assertTrue(host.learnedWords.contains("nihao" to "你好"))
    }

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

        // Backspace at cursor 0 pops staged segment back into composing raw
        assertTrue(session.handleBackspaceInPreEdit(0, state.value.composingRaw))
        assertEquals("", state.value.preEditCommittedText)
        assertEquals("womendefangan", state.value.composingRaw)

        // Commit full word cleanly
        session.updateComposing("womendefangan")
        val fullIdx = state.value.candidates.indexOfFirst { it.text == "我们的方案" }
        assertTrue("Expected 我们的方案 in candidates", fullIdx >= 0)
        session.commitCandidateAt(fullIdx)
        assertEquals("我们的方案", host.committed.toString())
    }

    @Test
    fun mixedCnEnInjectsBrandAndExactEnglishWord() {
        val (state, _, session) = newSession(
            settings = PadKeySettings(enableMixedCnEnInput = true)
        )
        session.updateComposing("github")
        assertTrue(
            "Expected GitHub injected in Chinese mixed mode, got ${state.value.candidates.take(6).map { it.text }}",
            state.value.candidates.take(4).any { it.commitText == "GitHub" }
        )
    }

    @Test
    fun incognitoFieldSuppressesContextAndLearning() {
        val (state, host, session) = newSession(
            initialState = ImeUiState(isIncognitoField = true),
            settings = PadKeySettings(enableNextWordPrediction = true)
        )
        host.committed.append("我明天想去")
        session.updateComposing("nihao")
        session.commitCandidateAt(0)
        assertTrue("Incognito must not learn words", host.learnedWords.isEmpty())
        assertTrue("Incognito must not learn bigrams", host.learnedBigrams.isEmpty())
        assertEquals(CandidateStripMode.COMPOSING, state.value.candidateStripMode)
    }

    @Test
    fun idleBackspaceRestoreAndDeleteCorrectionModes() {
        // RESTORE_PINYIN mode restores recently committed word back to composing
        val (sRestore, hRestore, cRestore) = newSession(
            settings = PadKeySettings(softPostDeleteMode = PostDeleteMode.RESTORE_PINYIN)
        )
        cRestore.updateComposing("nihao")
        cRestore.commitCandidateAt(0)
        assertEquals("你好", hRestore.committed.toString())
        assertTrue(cRestore.prepareIdleBackspaceCorrection(sendSoftDel = true))
        assertEquals("", hRestore.committed.toString())
        assertEquals("nihao", sRestore.value.composingRaw)

        // CANDIDATES_ONLY mode deletes 1 char and surfaces homophone correction chips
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
        assertEquals(1, host.learnedEnglish.size)

        session.updateComposing("abc")
        session.commitRawComposing()
        assertEquals("hello abc", host.committed.toString())
        assertEquals("", state.value.composingRaw)
    }
}
