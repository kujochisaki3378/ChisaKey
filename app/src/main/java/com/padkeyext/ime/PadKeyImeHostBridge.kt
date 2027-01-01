package com.padkeyext.ime

import android.os.SystemClock
import android.view.KeyEvent
import com.padkeyext.data.db.SymbolUsageEntity
import com.padkeyext.data.english.EnglishEngine
import com.padkeyext.data.japanese.JapaneseDictIndex
import com.padkeyext.data.pinyin.ChineseScriptConverter
import com.padkeyext.data.pinyin.CloudPinyinClient
import com.padkeyext.data.pinyin.ImeCandidate
import com.padkeyext.data.pinyin.PinyinBigramIndex
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.InputLanguage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Production [ImeHostBridge] implementation wired to [PadKeyImeService] and its
 * [ImeComposingQueryCoordinator] so candidate decoding runs off the main thread while
 * keeping [PadKeyImeService] compact and [ImeHostBridge] pure Kotlin for JVM tests.
 */
internal fun PadKeyImeService.createImeHostBridge(): ImeHostBridge = object : ImeHostBridge {
    override fun readTextBeforeCursor(maxChars: Int): CharSequence? =
        this@createImeHostBridge.readContextBeforeCursor(maxChars)

    override fun readComposingContextBeforeCursor(maxChars: Int): CharSequence? =
        composingCoordinator.readCachedContextBeforeCursor(maxChars) {
            this@createImeHostBridge.readContextBeforeCursor(it)
        }

    override fun excludesInlineComposingFromContextRead(): Boolean = true

    override fun setInlineComposingText(text: CharSequence) {
        if (text.isEmpty()) {
            if (activeInlineComposingText.isNotEmpty()) {
                activeInlineComposingText = ""
                try {
                    currentInputConnection?.setComposingText("", 1)
                } catch (_: Exception) {
                }
            }
            return
        }
        if (!canUseInlineComposing()) {
            if (activeInlineComposingText.isNotEmpty()) {
                activeInlineComposingText = ""
                try {
                    currentInputConnection?.setComposingText("", 1)
                    currentInputConnection?.finishComposingText()
                } catch (_: Exception) {
                }
            }
            return
        }
        val nextText = text.toString()
        activeInlineComposingText = nextText
        try {
            currentInputConnection?.setComposingText(nextText, 1)
        } catch (_: Exception) {
        }
    }

    override fun finishInlineComposing() {
        activeInlineComposingText = ""
        try {
            currentInputConnection?.finishComposingText()
        } catch (_: Exception) {
        }
    }

    override fun invalidateComposingContextCache() {
        composingCoordinator.invalidateContextCache()
    }

    override fun supportsAsyncComposing(): Boolean = true

    override fun currentComposingQuerySeq(): Long = composingCoordinator.currentSeq()

    override fun beginComposingQuery(): Long = composingCoordinator.beginQuery()

    override fun cancelComposingQuery() = composingCoordinator.cancelActiveQuery()

    override fun cancelComposingJobOnly(expectedSeq: Long) =
        composingCoordinator.cancelJobOnly(expectedSeq)

    override fun dispatchComposingQuery(
        request: ComposingQueryRequest,
        compute: (ComposingQueryRequest) -> ComposingQueryResult,
        onResult: (ComposingQueryRequest, ComposingQueryResult) -> Unit
    ) = composingCoordinator.dispatch(request, compute, onResult)

    override fun awaitComposingQuery(seq: Long): ComposingQueryResult? =
        composingCoordinator.awaitResult(seq)

    override fun <T> withBatchEdit(block: () -> T): T {
        val ic = currentInputConnection ?: return block()
        return ic.withBatchEdit(block)
    }

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int) {
        composingCoordinator.invalidateContextCache()
        currentInputConnection?.deleteSurroundingText(beforeLength, afterLength)
    }

    override fun sendSoftBackspace() {
        composingCoordinator.invalidateContextCache()
        sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
    }

    override fun commitDirectText(text: String, applySmartRules: Boolean): Boolean {
        composingCoordinator.invalidateContextCache()
        return softGesture.commitDirectText(text, applySmartRules)
    }

    override fun commitDirectSymbolOrPair(symbol: String): Boolean {
        composingCoordinator.invalidateContextCache()
        return softGesture.commitDirectSymbolOrPair(symbol)
    }

    override fun markClipboardPasteUndoable(text: String) =
        clipboard.markClipboardPasteUndoable(text)

    override fun onEnglishAutoSpaceCommitted(uptimeMs: Long) {
        softGesture.lastEnglishAutoSpaceAtMs = uptimeMs
    }

    override fun recordEnglishAutoCorrect(raw: String, committed: String, uptimeMs: Long) {
        softGesture.lastEnglishAutoCorrectRaw = raw
        softGesture.lastEnglishAutoCorrectCommitted = committed
        softGesture.lastEnglishAutoCorrectAtMs = if (raw.isEmpty()) 0L else uptimeMs
    }

    override fun isLandscape(): Boolean = isCurrentlyLandscape()

    override fun isEnglishPreferredEditor(): Boolean =
        isEnglishPreferredField(currentInputEditorInfo)

    override fun requestCursorTracking(enabled: Boolean) =
        this@createImeHostBridge.requestCursorTracking(enabled)

    override fun syncFloatingImeBar() = inlineLexicon.syncFloatingImeBar()

    override fun onIdleSuggestionsReset() {
        hwRouter.idleSuggestionNavigated = false
    }

    override fun refreshEnglishAutoCap() = this@createImeHostBridge.refreshEnglishAutoCap()

    override fun ensureRadicalDictLoadedAsync(refreshComposing: Boolean, refreshSymbols: Boolean) =
        this@createImeHostBridge.ensureRadicalDictLoadedAsync(refreshComposing, refreshSymbols)

    override fun ensureJapaneseDictLoadedAsync(raw: String, cursorPos: Int) {
        serviceScope.launch {
            com.padkeyext.AppContainer.current.japaneseDictIndex.ensureLoaded(applicationContext)
            mainHandler.post {
                val latest = _uiState.value
                if (latest.inputLanguage == InputLanguage.JAPANESE && latest.composingRaw == raw) {
                    updateComposing(latest.composingRaw, latest.composingCursor)
                }
            }
        }
    }

    override fun ensureEnglishDictLoadedAsync() =
        this@createImeHostBridge.ensureEnglishDictLoadedAsync()

    override fun scheduleCloudQuery(lang: InputLanguage, raw: String, query: String) {
        val expectedSeq = composingCoordinator.currentSeq()
        cloudJob = serviceScope.launch {
            delay(130L)
            if (composingCoordinator.currentSeq() != expectedSeq) return@launch
            val c = com.padkeyext.AppContainer.current
            val cloudWords = if (lang == InputLanguage.JAPANESE) {
                c.cloudPinyinClient.fetchJapaneseCandidates(query)
            } else {
                c.cloudPinyinClient.fetchCandidates(query, c.appPrefs.settings.value.cloudPinyinProvider)
            }
            val topCloud = cloudWords.firstOrNull()
            if (topCloud == null) {
                val hint = c.cloudPinyinClient.consumeCandidateFailureHint() ?: return@launch
                mainHandler.post {
                    val current = _uiState.value
                    if (composingCoordinator.currentSeq() == expectedSeq &&
                        current.inputLanguage == lang &&
                        current.composingRaw == raw
                    ) {
                        _uiState.update { it.copy(cloudStatusHint = hint) }
                    }
                }
                return@launch
            }
            mainHandler.post {
                val current = _uiState.value
                if (composingCoordinator.currentSeq() == expectedSeq &&
                    current.inputLanguage == lang &&
                    current.composingRaw == raw
                ) {
                    val displayCloud = if (lang == InputLanguage.CHINESE && c.appPrefs.settings.value.enableTraditionalChinese) {
                        c.chineseScriptConverter.convertPhrase(topCloud)
                    } else {
                        topCloud
                    }
                    if (current.candidates.none { it.text == displayCloud }) {
                        val cloudCandidate = ImeCandidate(
                            text = displayCloud,
                            commitText = displayCloud,
                            canonicalWord = topCloud,
                            annotation = "☁",
                            consumedLength = raw.length,
                            isCloud = true
                        )
                        val updated = ArrayList<ImeCandidate>(current.candidates.size + 1).apply {
                            addAll(current.candidates)
                            add(if (isNotEmpty()) 1 else 0, cloudCandidate)
                        }
                        _uiState.update { it.copy(candidates = updated, cloudStatusHint = "") }
                    } else if (current.cloudStatusHint.isNotEmpty()) {
                        _uiState.update { it.copy(cloudStatusHint = "") }
                    }
                }
            }
        }
    }

    override fun cancelCloudQuery() {
        cloudJob?.cancel()
    }

    override fun recordChineseWordCommit(code: String, word: String) =
        com.padkeyext.AppContainer.current.pinyinEngine.recordSelectionAsync(code, word, serviceScope, database)

    override fun recordChineseBigramCommit(prev: String, next: String) =
        com.padkeyext.AppContainer.current.pinyinBigramIndex.recordUserBigram(prev, next, serviceScope, database)

    override fun recordEnglishWordCommit(word: String, prevEnglishWord: String) =
        com.padkeyext.AppContainer.current.englishEngine.recordSelectionAsync(word, prevEnglishWord, serviceScope, database)

    override fun recordSymbolUsage(symbol: String) = inlineLexicon.recordSymbolUsageAsync(symbol)

    override fun symbolUsageSnapshot(): Map<String, SymbolUsageEntity> =
        inlineLexicon.cachedSymbolUsage

    override fun uptimeMs(): Long = SystemClock.uptimeMillis()
}
