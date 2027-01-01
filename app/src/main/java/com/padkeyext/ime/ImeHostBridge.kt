package com.padkeyext.ime

import com.padkeyext.data.db.SymbolUsageEntity
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.prefs.InputLanguage

/**
 * Minimal host abstraction decoupling [ImeSessionController] from Android's [android.inputmethodservice.InputMethodService],
 * [android.view.inputmethod.InputConnection], Coroutine scopes, and Room DAOs so core typing/selection flows
 * can be exercised directly in fast JVM unit tests.
 */
internal interface ImeHostBridge {
    fun readTextBeforeCursor(maxChars: Int = 16): CharSequence?
    fun readComposingContextBeforeCursor(maxChars: Int = 16): CharSequence? =
        readTextBeforeCursor(maxChars)
    fun excludesInlineComposingFromContextRead(): Boolean = false
    fun setInlineComposingText(text: CharSequence) {}
    fun finishInlineComposing() {}
    fun invalidateComposingContextCache() {}
    fun supportsAsyncComposing(): Boolean = false
    fun currentComposingQuerySeq(): Long = 0L
    fun beginComposingQuery(): Long = 0L
    fun cancelComposingQuery() {}
    fun cancelComposingJobOnly(expectedSeq: Long) {}
    fun dispatchComposingQuery(
        request: ComposingQueryRequest,
        compute: (ComposingQueryRequest) -> ComposingQueryResult,
        onResult: (ComposingQueryRequest, ComposingQueryResult) -> Unit
    ) {
        val result = compute(request)
        onResult(request, result)
    }
    fun awaitComposingQuery(seq: Long): ComposingQueryResult? = null
    fun <T> withBatchEdit(block: () -> T): T = block()
    fun deleteSurroundingText(beforeLength: Int, afterLength: Int)
    fun sendSoftBackspace()
    fun commitDirectText(text: String, applySmartRules: Boolean = true): Boolean
    fun commitDirectSymbolOrPair(symbol: String): Boolean
    fun markClipboardPasteUndoable(text: String)
    fun onEnglishAutoSpaceCommitted(uptimeMs: Long)
    fun recordEnglishAutoCorrect(raw: String, committed: String, uptimeMs: Long)
    fun isLandscape(): Boolean
    fun isEnglishPreferredEditor(): Boolean
    fun requestCursorTracking(enabled: Boolean)
    fun syncFloatingImeBar()
    fun onIdleSuggestionsReset()
    fun refreshEnglishAutoCap()
    fun ensureRadicalDictLoadedAsync(refreshComposing: Boolean, refreshSymbols: Boolean)
    fun ensureJapaneseDictLoadedAsync(raw: String, cursorPos: Int)
    fun ensureEnglishDictLoadedAsync() {}
    fun scheduleCloudQuery(lang: InputLanguage, raw: String, query: String)
    fun cancelCloudQuery()
    fun recordChineseWordCommit(code: String, word: String)
    fun recordChineseBigramCommit(prev: String, next: String)
    fun recordEnglishWordCommit(word: String, prevEnglishWord: String)
    fun recordSymbolUsage(symbol: String)
    fun symbolUsageSnapshot(): Map<String, SymbolUsageEntity>
    fun nowMs(): Long = System.currentTimeMillis()
    fun uptimeMs(): Long = nowMs()
    fun settingsSnapshot(): PadKeySettings = AppPrefs.settings.value
}
