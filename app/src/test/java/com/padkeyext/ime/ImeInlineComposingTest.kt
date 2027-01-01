package com.padkeyext.ime

import com.padkeyext.AppContainer
import com.padkeyext.data.db.SymbolUsageEntity
import com.padkeyext.data.english.EnglishDictIndex
import com.padkeyext.data.pinyin.PinyinBigramIndex
import com.padkeyext.data.pinyin.PinyinCollocationLm
import com.padkeyext.data.pinyin.PinyinDictIndex
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.InputLanguage
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.symbol.RadicalDictIndex
import com.padkeyext.data.symbol.SymbolAssetsIndex
import com.padkeyext.ui.searchSettingsIndex
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * Pure-JVM end-to-end tests for optional inline composing (`InputConnection.setComposingText`),
 * using a fake host that faithfully models Android `InputConnection` composing/commit/finish
 * semantics so any residual un-committed pinyin or context pollution is caught immediately.
 */
class ImeInlineComposingTest {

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

    /**
     * Faithfully models Android's `InputConnection`:
     * - `setInlineComposingText(t)` replaces the active composing span with `t`.
     * - `finishInlineComposing()` drops the composing span WITHOUT deleting its text (just like
     *   real `InputConnection.finishComposingText()`), so forgetting to clear before finish leaves
     *   residual text in [editorText].
     * - `commitDirectText(t)` atomically replaces the active composing span with `t`.
     * - `readTextBeforeCursor(n)` returns the tail of `committed + activeComposing` (just like
     *   real `InputConnection.getTextBeforeCursor()`).
     */
    private class RecordingInlineComposingHostBridge(
        var settings: PadKeySettings = PadKeySettings(),
        private val asyncMode: Boolean = false
    ) : ImeHostBridge {
        val committed = StringBuilder()
        var activeComposing: String = ""
        val events = mutableListOf<String>()
        val learnedBigrams = mutableListOf<Pair<String, String>>()
        val learnedEnglish = mutableListOf<Pair<String, String>>()
        var simulateCommitSkipped: Boolean = false
        var batchEditDepth: Int = 0
            private set

        private val seq = AtomicLong(0L)
        val pendingAsync = mutableListOf<Triple<ComposingQueryRequest, (ComposingQueryRequest) -> ComposingQueryResult, (ComposingQueryRequest, ComposingQueryResult) -> Unit>>()

        val editorText: String get() = committed.toString() + activeComposing

        override fun <T> withBatchEdit(block: () -> T): T {
            events.add("beginBatchEdit")
            batchEditDepth++
            return try {
                block()
            } finally {
                batchEditDepth--
                events.add("endBatchEdit")
            }
        }

        override fun supportsAsyncComposing(): Boolean = asyncMode
        override fun currentComposingQuerySeq(): Long = seq.get()
        override fun beginComposingQuery(): Long = seq.incrementAndGet()
        override fun cancelComposingQuery() {
            seq.incrementAndGet()
        }

        override fun dispatchComposingQuery(
            request: ComposingQueryRequest,
            compute: (ComposingQueryRequest) -> ComposingQueryResult,
            onResult: (ComposingQueryRequest, ComposingQueryResult) -> Unit
        ) {
            if (asyncMode) {
                pendingAsync.add(Triple(request, compute, onResult))
            } else {
                onResult(request, compute(request))
            }
        }

        override fun readTextBeforeCursor(maxChars: Int): CharSequence =
            editorText.takeLast(maxChars)

        override fun setInlineComposingText(text: CharSequence) {
            events.add("setComposing:$text")
            activeComposing = text.toString()
        }

        override fun finishInlineComposing() {
            events.add("finishComposing")
            if (activeComposing.isNotEmpty()) {
                committed.append(activeComposing)
                activeComposing = ""
            }
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int) {
            events.add("deleteSurrounding:$beforeLength,$afterLength")
            val del = beforeLength.coerceAtMost(committed.length)
            committed.delete(committed.length - del, committed.length)
        }

        override fun sendSoftBackspace() {
            if (committed.isNotEmpty()) committed.deleteCharAt(committed.length - 1)
        }

        override fun commitDirectText(text: String, applySmartRules: Boolean): Boolean {
            if (simulateCommitSkipped || text.isEmpty()) {
                events.add("commitSkipped:$text")
                return false
            }
            events.add("commit:$text")
            activeComposing = ""
            committed.append(text)
            return true
        }

        override fun commitDirectSymbolOrPair(symbol: String): Boolean {
            if (simulateCommitSkipped || symbol.isEmpty()) {
                events.add("commitSymbolSkipped:$symbol")
                return false
            }
            events.add("commitSymbol:$symbol")
            activeComposing = ""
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
        override fun recordChineseWordCommit(code: String, word: String) {}
        override fun recordChineseBigramCommit(prev: String, next: String) {
            learnedBigrams.add(prev to next)
        }

        override fun recordEnglishWordCommit(word: String, prevEnglishWord: String) {
            learnedEnglish.add(word to prevEnglishWord)
        }

        override fun recordSymbolUsage(symbol: String) {}
        override fun symbolUsageSnapshot(): Map<String, SymbolUsageEntity> = emptyMap()
        override fun settingsSnapshot(): PadKeySettings = settings
    }

    private fun newSession(
        initialState: ImeUiState = ImeUiState(),
        settings: PadKeySettings = PadKeySettings(enableInlineComposing = true),
        asyncMode: Boolean = false
    ): Triple<MutableStateFlow<ImeUiState>, RecordingInlineComposingHostBridge, ImeSessionController> {
        AppContainer.install(container)
        container.pinyinEngine.clearAllDemotions()
        val state = MutableStateFlow(initialState)
        val host = RecordingInlineComposingHostBridge(settings = settings, asyncMode = asyncMode)
        return Triple(state, host, ImeSessionController(state, host))
    }

    @Test
    fun disabledByDefaultEmitsNoInlineComposingCalls() {
        assertFalse("enableInlineComposing must default to false", PadKeySettings().enableInlineComposing)
        val (state, host, session) = newSession(
            settings = PadKeySettings(enableInlineComposing = false)
        )
        session.updateComposing("ni")
        session.updateComposing("nihao")
        assertTrue(session.commitSelectedOrRaw())
        assertEquals("你好", host.editorText)
        assertEquals("", state.value.composingRaw)
        assertEquals(listOf("commit:你好"), host.events)

        session.updateComposing("test")
        session.commitRawComposing()
        session.updateComposing("abc")
        session.resetComposingOnly()
        assertTrue(
            "No setComposing or finishComposing should ever fire when disabled: ${host.events}",
            host.events.none { it.startsWith("setComposing:") || it == "finishComposing" }
        )
    }

    @Test
    fun enabledComposingAndSpaceCommitLeavesNoResidualPinyin() {
        val (state, host, session) = newSession()
        session.updateComposing("n")
        session.updateComposing("ni")
        session.updateComposing("nih")
        session.updateComposing("niha")
        session.updateComposing("nihao")
        assertEquals("ni'hao", host.activeComposing)
        assertEquals("ni'hao", host.editorText)

        assertTrue(session.commitSelectedOrRaw())
        assertEquals("", state.value.composingRaw)
        assertEquals("", host.activeComposing)
        assertEquals("你好", host.editorText)
        assertEquals(
            listOf(
                "setComposing:n",
                "setComposing:ni",
                "setComposing:ni'h",
                "setComposing:ni'ha",
                "setComposing:ni'hao",
                "commit:你好"
            ),
            host.events
        )
    }

    @Test
    fun enterRawCommitAndTrailingPunctCommitLeaveNoResidualPinyin() {
        val (_, host, session) = newSession()
        session.updateComposing("nihao")
        assertEquals("ni'hao", host.editorText)
        session.commitRawComposing()
        assertEquals("", host.activeComposing)
        assertEquals("nihao", host.editorText)
        assertEquals(
            listOf("setComposing:ni'hao", "commit:nihao"),
            host.events
        )

        host.events.clear()
        session.updateComposing("nihao")
        assertTrue(session.commitSelectedOrRaw(trailingPunct = "，"))
        assertEquals("", host.activeComposing)
        assertEquals("nihao你好，", host.editorText)
        assertEquals(
            listOf("setComposing:ni'hao", "commit:你好", "commit:，"),
            host.events
        )
    }

    @Test
    fun preEditBufferPartialSelectionSyncsInlineTextAndCommitsCleanly() {
        val (state, host, session) = newSession()
        session.updateComposing("womendefangan")
        val fullDisplay = state.value.composingDisplay
        assertTrue("Expected segmented pinyin display, got $fullDisplay", fullDisplay.startsWith("wo'men'de'"))
        assertEquals(fullDisplay, host.activeComposing)

        val partialIdx = state.value.candidates.indexOfFirst {
            it.text == "我们" && it.consumedLength == 5
        }
        assertTrue("Expected partial candidate 我们", partialIdx >= 0)

        session.commitCandidateAt(partialIdx)
        val remainingDisplay = state.value.composingDisplay
        assertEquals("我们", state.value.preEditCommittedText)
        assertEquals("defangan", state.value.composingRaw)
        assertEquals("我们$remainingDisplay", host.activeComposing)
        assertEquals("", host.committed.toString())

        // Backspace at cursor 0 pops PreEditBuffer back into full pinyin composing
        assertTrue(session.handleBackspaceInPreEdit(0, state.value.composingRaw))
        assertEquals("", state.value.preEditCommittedText)
        assertEquals(fullDisplay, host.activeComposing)

        // Stage again and finish full phrase
        val partialIdx2 = state.value.candidates.indexOfFirst {
            it.text == "我们" && it.consumedLength == 5
        }
        assertTrue(partialIdx2 >= 0)
        session.commitCandidateAt(partialIdx2)
        assertEquals("我们$remainingDisplay", host.activeComposing)

        val restIdx = state.value.candidates.indexOfFirst { it.text == "的方案" }
        assertTrue("Expected 的方案 in remaining candidates", restIdx >= 0)
        session.commitCandidateAt(restIdx)

        assertEquals("", host.activeComposing)
        assertEquals("", state.value.composingRaw)
        assertEquals("我们的方案", host.editorText)
        assertEquals(
            listOf(
                "setComposing:$fullDisplay",
                "setComposing:我们$remainingDisplay",
                "setComposing:$fullDisplay",
                "setComposing:我们$remainingDisplay",
                "commit:我们的方案"
            ),
            host.events
        )
    }

    @Test
    fun backspaceClearAndInputSwitchEraseInlineComposingWithoutResidual() {
        val (_, host, session) = newSession()
        host.committed.append("前文")

        session.updateComposing("ni")
        assertEquals("前文ni", host.editorText)
        session.updateComposing("n")
        assertEquals("前文n", host.editorText)
        // Deleting the last char calls resetComposingOnly()
        session.resetComposingOnly()

        assertEquals("", host.activeComposing)
        assertEquals("前文", host.editorText)
        assertEquals(
            listOf(
                "setComposing:ni",
                "setComposing:n",
                "setComposing:",
                "finishComposing"
            ),
            host.events
        )

        // Switching input boxes (onFinishInput / onStartInput -> resetComposingOnly)
        host.events.clear()
        session.updateComposing("nihao")
        assertEquals("前文ni'hao", host.editorText)
        session.resetComposingOnly()
        assertEquals("", host.activeComposing)
        assertEquals("前文", host.editorText)
        assertEquals(
            listOf("setComposing:ni'hao", "setComposing:", "finishComposing"),
            host.events
        )
    }

    @Test
    fun passwordIncognitoAndBlacklistedEditorsAreShielded() {
        val (_, pwdHost, pwdSession) = newSession(
            initialState = ImeUiState(isPasswordField = true),
            settings = PadKeySettings(enableInlineComposing = true)
        )
        pwdSession.updateComposing("secret")
        pwdSession.commitRawComposing()
        assertEquals("secret", pwdHost.editorText)
        assertTrue(
            "Password field must never call setComposing/finishComposing: ${pwdHost.events}",
            pwdHost.events.none { it.startsWith("setComposing:") || it == "finishComposing" }
        )

        val (_, incHost, incSession) = newSession(
            initialState = ImeUiState(isIncognitoField = true),
            settings = PadKeySettings(enableInlineComposing = true)
        )
        incSession.updateComposing("nihao")
        incSession.resetComposingOnly()
        assertEquals("", incHost.editorText)
        assertTrue(
            "Incognito / no-learning field must never call setComposing/finishComposing: ${incHost.events}",
            incHost.events.none { it.startsWith("setComposing:") || it == "finishComposing" }
        )

        assertTrue(ImeSessionHelpers.isInlineComposingBlockedPackage("com.termux", AppPrefs.DEFAULT_IGNORED_PACKAGES))
        assertTrue(ImeSessionHelpers.isInlineComposingBlockedPackage("com.limelight", AppPrefs.DEFAULT_IGNORED_PACKAGES))
        assertTrue(ImeSessionHelpers.isInlineComposingBlockedPackage("com.x8bit.bitwarden", AppPrefs.DEFAULT_IGNORED_PACKAGES))
        assertFalse(ImeSessionHelpers.isInlineComposingBlockedPackage("com.tencent.mm", AppPrefs.DEFAULT_IGNORED_PACKAGES))
    }

    @Test
    fun contextBeforeCursorExcludesActiveInlineComposingText() {
        // Chinese bigram context must see "今天", not "今天tian'qi"
        val (zhState, zhHost, zhSession) = newSession()
        zhHost.committed.append("今天")
        zhSession.updateComposing("tianqi")
        assertEquals("今天tian'qi", zhHost.editorText)
        val tqIdx = zhState.value.candidates.indexOfFirst { it.text == "天气" }
        assertTrue(tqIdx >= 0)
        zhSession.commitCandidateAt(tqIdx)
        assertEquals("今天天气", zhHost.editorText)
        assertTrue(
            "Expected bigram recorded against committed context '今天', got ${zhHost.learnedBigrams}",
            zhHost.learnedBigrams.any { it.first.endsWith("今天") && it.second == "天气" }
        )

        // English context must see "say", not the composing word "hello" itself
        val (enState, enHost, enSession) = newSession(
            initialState = ImeUiState(inputLanguage = InputLanguage.ENGLISH),
            settings = PadKeySettings(enableInlineComposing = true, enableEnglishAutoSpace = true)
        )
        enHost.committed.append("say ")
        enSession.updateComposing("hello")
        assertEquals("say hello", enHost.editorText)
        val helloIdx = enState.value.candidates.indexOfFirst { it.commitText.equals("hello", ignoreCase = true) }
        assertTrue(helloIdx >= 0)
        enSession.commitCandidateAt(helloIdx)
        assertEquals("say hello ", enHost.editorText)
        assertTrue(
            "Expected previous English word 'say', got ${enHost.learnedEnglish}",
            enHost.learnedEnglish.any { it.first.equals("hello", ignoreCase = true) && it.second.equals("say", ignoreCase = true) }
        )

        // Pure helper edge cases: long composing pushing committed text beyond base maxChars
        assertEquals(
            "今天",
            ImeSessionHelpers.stripActiveInlineComposing("今天wo'men'de'fang'an", "wo'men'de'fang'an", 12)
        )
        assertEquals(
            "今天",
            ImeSessionHelpers.stripActiveInlineComposing("今天", "ni'hao", 12)
        )
    }

    @Test
    fun asyncComposingUpdatesInlineTextFromImmediateToDecodedDisplay() {
        val (state, host, session) = newSession(asyncMode = true)
        session.updateComposing("64426")
        assertEquals(listOf("setComposing:64426"), host.events)
        assertEquals(1, host.pendingAsync.size)

        val (req, compute, onResult) = host.pendingAsync.removeAt(0)
        onResult(req, compute(req))
        assertEquals("ni'hao", state.value.composingDisplay)
        assertEquals(listOf("setComposing:64426", "setComposing:ni'hao"), host.events)

        assertTrue(session.commitSelectedOrRaw())
        assertEquals("你好", host.editorText)
        assertEquals("", host.activeComposing)
        assertEquals(
            listOf("setComposing:64426", "setComposing:ni'hao", "commit:你好"),
            host.events
        )
    }

    @Test
    fun finishComposingFiresOnlyWhenCommitTextSkippedOrEmpty() {
        // Case 1: commitText did not execute -> must fall back to finishComposing
        val (_, skippedHost, skippedSession) = newSession()
        skippedSession.updateComposing("nihao")
        skippedHost.simulateCommitSkipped = true
        assertTrue(skippedSession.commitSelectedOrRaw())
        assertEquals(
            listOf("setComposing:ni'hao", "commitSkipped:你好", "finishComposing"),
            skippedHost.events
        )

        // Case 2: raw fallback when commitText did not execute -> must fall back to finishComposing
        skippedHost.events.clear()
        skippedHost.committed.clear()
        skippedHost.activeComposing = ""
        skippedSession.updateComposing("zzzzz")
        skippedSession.commitRawComposing()
        assertEquals(
            listOf("setComposing:zzzzz", "commitSkipped:zzzzz", "finishComposing"),
            skippedHost.events
        )

        // Case 3: candidate with empty commitText -> clears and finishes inline composing
        val (emptyState, emptyHost, emptySession) = newSession()
        emptySession.updateComposing("ni")
        emptyState.value = emptyState.value.copy(
            candidates = listOf(com.padkeyext.data.pinyin.ImeCandidate(text = "", commitText = "", consumedLength = 2))
        )
        emptySession.commitCandidateAt(0)
        assertEquals("", emptyHost.activeComposing)
        assertEquals(
            listOf("setComposing:ni", "setComposing:", "finishComposing"),
            emptyHost.events
        )
    }

    @Test
    fun idleReplaceBeforeCandidateWrapsDeleteAndCommitInBalancedBatchEdit() {
        val (state, host, session) = newSession(
            settings = PadKeySettings(enableInlineComposing = false)
        )
        host.committed.append("你号")
        state.value = state.value.copy(
            composingRaw = "",
            candidates = listOf(
                com.padkeyext.data.pinyin.ImeCandidate(
                    text = "你好",
                    commitText = "你好",
                    consumedLength = 0,
                    replaceBeforeCount = 2
                )
            ),
            candidateStripMode = CandidateStripMode.DELETE_CORRECTION
        )

        session.commitCandidateAt(0)
        assertEquals("你好", host.editorText)
        assertEquals(0, host.batchEditDepth)
        assertEquals(
            listOf(
                "beginBatchEdit",
                "deleteSurrounding:2,0",
                "commit:你好",
                "endBatchEdit"
            ),
            host.events
        )
    }

    @Test
    fun settingsToggleAndSearchIndexExposeInlineComposing() {
        val orig = AppPrefs.settings.value.enableInlineComposing
        try {
            AppPrefs.setEnableInlineComposing(true)
            assertTrue(AppPrefs.settings.value.enableInlineComposing)
            AppPrefs.setEnableInlineComposing(false)
            assertFalse(AppPrefs.settings.value.enableInlineComposing)
        } finally {
            AppPrefs.setEnableInlineComposing(orig)
        }

        val hits = searchSettingsIndex("内联")
        assertTrue("Expected SETTINGS_SEARCH_INDEX hit for 内联", hits.any { it.targetPage == "pinyin" })
    }
}
