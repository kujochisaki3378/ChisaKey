package com.padkeyext.ime

import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import androidx.compose.runtime.getValue
import com.padkeyext.data.input.SmartInputHelper
import com.padkeyext.data.japanese.RomajiConverter
import com.padkeyext.data.pinyin.ChemFormulaEngine
import com.padkeyext.data.pinyin.PinyinBigramIndex
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.pinyin.ShuangpinEngine
import com.padkeyext.data.pinyin.VModeEngine
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.InputLanguage
import kotlinx.coroutines.flow.update

/**
 * ImeSoftGestureEditController: extracted from PadKeyImeService (Wave 2 modularization).
 * All logic is delegated to the IME service receiver via `service.run { }`, preserving behavior 1:1.
 */
internal class ImeSoftGestureEditController(private val service: PadKeyImeService) {

    internal var swipeDeleteAnchorEnd = -1

    internal var swipeClearedComposingLock = false

    internal var backspaceHoldActive = false

    internal var backspaceHoldStartedComposing = false

    internal var backspaceHoldPausedAfterClear = false

    internal var editSelectionAnchor = -1

    internal var lastDeletedUndoText = ""

    internal val clearUndoRunnable = service.run {
        Runnable {
        lastDeletedUndoText = ""
        _uiState.update { it.copy(canUndoSoftDelete = false) }
    }
    }

    internal var quoteOpenSingle = true

    internal var quoteOpenDouble = true

    internal var lastEnglishAutoSpaceAtMs = 0L

    internal var lastEnglishSpaceTapAtMs = 0L

    internal var lastEnglishAutoCorrectRaw = ""

    internal var lastEnglishAutoCorrectCommitted = ""

    internal var lastEnglishAutoCorrectAtMs = 0L

    fun clearCrossSessionTransientState() : Unit = service.run {
        swipeDeleteAnchorEnd = -1
        swipeClearedComposingLock = false
        backspaceHoldActive = false
        backspaceHoldStartedComposing = false
        backspaceHoldPausedAfterClear = false
        editSelectionAnchor = -1
        lastEnglishAutoSpaceAtMs = 0L
        lastEnglishSpaceTapAtMs = 0L
        lastEnglishAutoCorrectRaw = ""
        lastEnglishAutoCorrectCommitted = ""
        lastEnglishAutoCorrectAtMs = 0L
        service.clipboard.clearClipboardPasteUndo()
        lastCommittedPinyinCode = ""
        lastCommittedWord = ""
        lastCommittedAtMs = 0L
        service.hwRouter.swallowedKeyCodes.clear()
        service.hwRouter.hwDelPausedAfterClearComposing = false
        service.hwRouter.idleSuggestionNavigated = false
    }

    fun handleT9Digit(ch: Char) : Unit = service.run {
        val state = _uiState.value
        if (state.inputLanguage != InputLanguage.CHINESE) return
        if (ch == '\'' && state.composingRaw.isEmpty()) return
        val cur = state.composingCursor.coerceIn(0, state.composingRaw.length)
        val next = StringBuilder(state.composingRaw).insert(cur, ch).toString()
        updateComposing(next, cur + 1)
    }

    fun handleT9SelectSyllable(syl: String) : Unit = service.run {
        val state = _uiState.value
        if (state.composingRaw.isEmpty()) return
        val nextLocks = if (syl.startsWith("__unlock__:")) {
            val idx = syl.removePrefix("__unlock__:").toIntOrNull() ?: 0
            state.t9LockedSyllables.take(idx.coerceAtLeast(0))
        } else {
            state.t9LockedSyllables + syl
        }
        updateComposing(state.composingRaw, state.composingCursor, lockedT9Syllables = nextLocks)
    }

    fun commitDirectText(text: String, applySmartRules: Boolean = true): Boolean = service.run {
        if (text.isEmpty()) return false
        val inlineDraft = _uiState.value.inlineLexiconDraft
        if (inlineDraft != null) {
            _uiState.update { st ->
                val d = st.inlineLexiconDraft ?: return@update st
                st.copy(inlineLexiconDraft = d.insertAtCursor(text))
            }
            return false
        }
        val ic = currentInputConnection ?: return false
        if (!applySmartRules) {
            ic.commitText(text, 1)
            activeInlineComposingText = ""
            return true
        }
        val settings = AppPrefs.settings.value
        val before = if (settings.enableSmartDigitPunct || settings.enableAutoSpaceCjkLatin || settings.enableAutoSpaceMathOperators) {
            readContextBeforeCursor(48)
        } else {
            null
        }
        var out = SmartInputHelper.resolveSmartDigitPunctuation(
            textBeforeCursor = before,
            punct = text,
            enabled = settings.enableSmartDigitPunct
        )
        out = SmartInputHelper.applyAutoSpaceAroundMathOperators(
            textBeforeCursor = before,
            commitText = out,
            enabled = settings.enableAutoSpaceMathOperators
        )
        out = SmartInputHelper.applyAutoSpaceBetweenCjkAndLatin(
            textBeforeCursor = before,
            commitText = out,
            enabled = settings.enableAutoSpaceCjkLatin
        )
        ic.commitText(out, 1)
        activeInlineComposingText = ""
        if (_uiState.value.hasActiveSoftSelection) {
            editSelectionAnchor = -1
            _uiState.update { it.copy(hasActiveSoftSelection = false) }
        }
        if (lastDeletedUndoText.isNotEmpty()) {
            clearSoftUndo()
        }
        return true
    }

    fun mapSoftPunctuation(ch: Char, language: InputLanguage): String = service.run {
        return when (language) {
            InputLanguage.CHINESE -> if (AppPrefs.settings.value.chinesePunctuation) {
                when (ch) {
                    ',' -> "，"
                    '.' -> "。"
                    '?' -> "？"
                    '!' -> "！"
                    ':' -> "："
                    ';' -> "；"
                    '(' -> "（"
                    ')' -> "）"
                    else -> ch.toString()
                }
            } else {
                ch.toString()
            }
            InputLanguage.JAPANESE -> when (ch) {
                ',' -> "、"
                '.' -> "。"
                '?' -> "？"
                '!' -> "！"
                '(' -> "（"
                ')' -> "）"
                else -> ch.toString()
            }
            InputLanguage.ENGLISH -> ch.toString()
        }
    }

    fun handleSoftChar(ch: Char) : Unit = service.run {
        service.clipboard.clearClipboardPasteUndo()
        if (ch == ' ') {
            handleSoftSpace()
            return
        }
        val state = _uiState.value
        val activeDraft = state.inlineLexiconDraft
        if (activeDraft != null && activeDraft.activeField == InlineLexiconField.TRIGGER &&
            state.composingRaw.isEmpty() &&
            (ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == ',' || ch == '_' || ch == '-')
        ) {
            commitDirectText(ch.lowercaseChar().toString(), applySmartRules = false)
            return
        }
        if (state.inputLanguage == InputLanguage.CHINESE) {
            if (PinyinEngine.isUrlOrEmailRaw(state.composingRaw) && ch in PadKeyImeService.URL_EMAIL_CHARS) {
                insertComposingChar(ch)
                return
            }
            if (VModeEngine.shouldAcceptDigitOrMathKey(state.composingRaw, ch)) {
                insertComposingChar(ch)
                return
            }
            if (!state.composingRaw.startsWith("u") && !state.composingRaw.startsWith("v", ignoreCase = true)) {
                val isUrlDot = ch == '.' && PinyinEngine.isUrlTriggerPrefix(state.composingRaw)
                if (ch == '@' || isUrlDot) {
                    insertComposingChar(ch)
                    return
                }
            }
            if (state.composingRaw.startsWith("u") && ch in '2'..'4') {
                insertComposingChar(ch)
                return
            }
            if (ch == ';' && ShuangpinEngine.shouldAcceptSemicolon(
                    state.composingRaw,
                    state.composingCursor,
                    AppPrefs.settings.value.shuangpinScheme
                )
            ) {
                insertComposingChar(';')
                return
            }
            if (ch in 'a'..'z' || (ch == '\'' && state.composingRaw.isNotEmpty())) {
                insertComposingChar(ch)
                return
            }
        } else if (state.inputLanguage == InputLanguage.JAPANESE) {
            if (ch in 'a'..'z') {
                insertComposingChar(ch)
                return
            }
            if (ch == '-' || ch == 'ー') {
                if (state.composingRaw.isNotEmpty()) {
                    insertComposingChar('-')
                } else {
                    commitDirectText("ー", applySmartRules = false)
                }
                return
            }
        } else {
            val settings = AppPrefs.settings.value
            val isEmail = isEmailField(currentInputEditorInfo)
            if (state.explicitVMode && state.composingRaw.startsWith("v", ignoreCase = true) &&
                (ch in 'a'..'z' || ch in 'A'..'Z' || VModeEngine.shouldAcceptDigitOrMathKey(state.composingRaw, ch))
            ) {
                insertComposingChar(ch)
                return
            }
            if (ChemFormulaEngine.isChemModeRaw(state.composingRaw) &&
                ChemFormulaEngine.shouldAcceptChemChar(state.composingRaw, ch)
            ) {
                insertComposingChar(ch)
                return
            }
            if (!state.isPasswordField &&
                ((state.composingRaw.contains('@') && ch in PadKeyImeService.URL_EMAIL_CHARS) ||
                    (ch == '@' && state.composingRaw.isNotEmpty()))
            ) {
                insertComposingChar(ch)
                return
            }
            if (settings.enableEnglishPrediction &&
                (!isEnglishPreferredField(currentInputEditorInfo) || isEmail) &&
                !state.isPasswordField &&
                (ch in 'a'..'z' || ch in 'A'..'Z' ||
                    (ch == '\'' && state.composingRaw.isNotEmpty()) ||
                    (isEmail && ch in PadKeyImeService.URL_EMAIL_CHARS))
            ) {
                insertComposingChar(ch)
                return
            }
            // English dictionary candidates disabled -> commit directly with zero candidate bar!
            if (state.composingRaw.isNotEmpty()) {
                commitRawComposing()
            }
            commitDirectText(ch.toString())
            if (ch == '@') showEmailDomainSuggestionsIfApplicable()
            refreshEnglishAutoCap()
            return
        }

        val out = mapSoftPunctuation(ch, state.inputLanguage)
        if (state.composingRaw.isNotEmpty()) {
            session.commitSelectedOrRaw(trailingPunct = out)
        } else {
            clearIdleSuggestions()
            commitDirectText(out)
        }
    }

    fun handleSoftBackspaceHoldChange(active: Boolean) : Unit = service.run {
        if (active) {
            backspaceHoldActive = true
            backspaceHoldStartedComposing = _uiState.value.composingRaw.isNotEmpty()
            backspaceHoldPausedAfterClear = false
        } else {
            backspaceHoldActive = false
            backspaceHoldStartedComposing = false
            backspaceHoldPausedAfterClear = false
        }
    }

    fun handleSoftBackspace() : Unit = service.run {
        val state = _uiState.value
        if (state.composingRaw.isNotEmpty()) {
            val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
            if (handleBackspaceInPreEdit(cursor, state.composingRaw)) {
                return
            }
            if (cursor > 0) {
                val next = state.composingRaw.removeRange(cursor - 1, cursor)
                if (next.isEmpty()) {
                    resetComposingOnly()
                    if (backspaceHoldActive && backspaceHoldStartedComposing) {
                        backspaceHoldPausedAfterClear = true
                    }
                } else {
                    updateComposing(next, cursor - 1)
                }
            }
            return
        }
        if (backspaceHoldActive && backspaceHoldPausedAfterClear) {
            // Long-press started while composing pinyin and already cleared it: pause until finger lifts
            return
        }
        if (state.inlineLexiconDraft != null) {
            _uiState.update { st ->
                val d = st.inlineLexiconDraft ?: return@update st
                st.copy(inlineLexiconDraft = d.backspaceAtCursor())
            }
            return
        }
        val ic = currentInputConnection
        val selected = try {
            ic?.getSelectedText(0)?.toString().orEmpty()
        } catch (_: Exception) {
            ""
        }
        if (selected.isNotEmpty() && ic != null) {
            if (!state.isNoLearningField) rememberSoftUndo(selected)
            editSelectionAnchor = -1
            ic.commitText("", 1)
            clearIdleSuggestions()
            _uiState.update { it.copy(hasActiveSoftSelection = false) }
            refreshEnglishAutoCap()
            return
        }
        if (lastDeletedUndoText.isNotEmpty()) clearSoftUndo()
        // Revert recent English auto-correction in one tap of Backspace (Gboard-style UX)
        if (state.inputLanguage == InputLanguage.ENGLISH &&
            lastEnglishAutoCorrectRaw.isNotEmpty() &&
            lastEnglishAutoCorrectCommitted.isNotEmpty() &&
            (SystemClock.uptimeMillis() - lastEnglishAutoCorrectAtMs) <= 5_000L &&
            ic != null
        ) {
            val before = readContextBeforeCursor(lastEnglishAutoCorrectCommitted.length + 4)?.toString().orEmpty()
            if (before.endsWith(lastEnglishAutoCorrectCommitted)) {
                val origRaw = lastEnglishAutoCorrectRaw
                ic.deleteAndCommitInBatch(lastEnglishAutoCorrectCommitted.length, 0) {
                    ic.commitText(origRaw, 1)
                }
                lastEnglishAutoCorrectRaw = ""
                lastEnglishAutoCorrectCommitted = ""
                lastEnglishAutoSpaceAtMs = 0L
                clearIdleSuggestions()
                refreshEnglishAutoCap()
                return
            }
        }
        lastEnglishAutoCorrectRaw = ""
        lastEnglishAutoCorrectCommitted = ""
        lastEnglishAutoSpaceAtMs = 0L
        prepareIdleBackspaceCorrection(sendSoftDel = true)
        refreshEnglishAutoCap()
    }

    fun handleSoftSpace() : Unit = service.run {
        val state = _uiState.value
        val now = SystemClock.uptimeMillis()
        if (state.composingRaw.isNotEmpty()) {
            lastEnglishSpaceTapAtMs = 0L
            val settled = session.ensureComposingQuerySettled()
            if (settled.candidates.isNotEmpty()) {
                commitCandidateAt(settled.selectedCandidateIndex)
            } else {
                commitRawComposing()
                if (settled.inputLanguage == InputLanguage.ENGLISH && AppPrefs.settings.value.enableEnglishAutoSpace &&
                    !settled.isPasswordField && !isEnglishPreferredField(currentInputEditorInfo) &&
                    !ImeSessionHelpers.isUrlContextBeforeCursor(readContextBeforeCursor(32) ?: settled.composingRaw)
                ) {
                    commitDirectText(" ", applySmartRules = false)
                    lastEnglishAutoSpaceAtMs = now
                }
                refreshEnglishAutoCap()
            }
        } else {
            val settings = AppPrefs.settings.value
            if (state.inputLanguage == InputLanguage.ENGLISH &&
                settings.enableEnglishDoubleSpacePeriod &&
                !state.isPasswordField &&
                !isEnglishPreferredField(currentInputEditorInfo) &&
                (now - lastEnglishSpaceTapAtMs) in 1L..480L
            ) {
                val before = readContextBeforeCursor(3)?.toString().orEmpty()
                if (before.length >= 2 && before.endsWith(" ") &&
                    (before[before.length - 2].isLetterOrDigit() || before[before.length - 2] == '\'' || before[before.length - 2] == ')')
                ) {
                    val ic = currentInputConnection
                    if (ic != null) {
                        ic.deleteAndCommitInBatch(1, 0) {
                            commitDirectText(". ", applySmartRules = false)
                        }
                    } else {
                        commitDirectText(". ", applySmartRules = false)
                    }
                    lastEnglishSpaceTapAtMs = 0L
                    lastEnglishAutoSpaceAtMs = now
                    clearIdleSuggestions()
                    refreshEnglishAutoCap()
                    return
                }
            }
            lastEnglishSpaceTapAtMs = now
            clearIdleSuggestions()
            commitDirectText(" ")
            refreshEnglishAutoCap()
        }
    }

    fun resolveSoftEnterLabel(info: EditorInfo?): String = service.run {
        if (info == null) return "↵"
        val imeOptions = info.imeOptions
        val noEnterAction = (imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        val isMultiLine = (info.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0
        if (noEnterAction) return "↵"
        return when (imeOptions and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_SEND -> "发送"
            EditorInfo.IME_ACTION_SEARCH -> "搜索"
            EditorInfo.IME_ACTION_GO -> "前往"
            EditorInfo.IME_ACTION_NEXT -> "下一项"
            EditorInfo.IME_ACTION_DONE -> if (isMultiLine) "↵" else "完成"
            else -> "↵"
        }
    }

    fun handleSoftEnter() : Unit = service.run {
        val state = _uiState.value
        if (state.composingRaw.isNotEmpty()) {
            commitRawComposing()
            return
        }
        val activeDraft = state.inlineLexiconDraft
        if (activeDraft != null) {
            when (activeDraft.activeField) {
                InlineLexiconField.TRIGGER -> service.inlineLexicon.selectInlineLexiconField(InlineLexiconField.BODY, null)
                InlineLexiconField.BODY -> service.inlineLexicon.selectInlineLexiconField(InlineLexiconField.NOTE, null)
                InlineLexiconField.NOTE -> service.inlineLexicon.saveInlineLexiconDraft()
            }
            return
        }
        clearIdleSuggestions()
        val ic = currentInputConnection ?: return
        val info = currentInputEditorInfo
        val imeOptions = info?.imeOptions ?: 0
        val actionId = imeOptions and EditorInfo.IME_MASK_ACTION
        val noEnterAction = (imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        val isMultiLine = ((info?.inputType ?: 0) and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0

        if (!noEnterAction) {
            when (actionId) {
                EditorInfo.IME_ACTION_SEND,
                EditorInfo.IME_ACTION_SEARCH,
                EditorInfo.IME_ACTION_GO,
                EditorInfo.IME_ACTION_NEXT,
                EditorInfo.IME_ACTION_PREVIOUS -> {
                    if (ic.performEditorAction(actionId)) return
                }
                EditorInfo.IME_ACTION_DONE -> {
                    if (!isMultiLine && ic.performEditorAction(actionId)) return
                }
            }
        }
        // Multi-line chat boxes (QQ/WeChat) or IME_FLAG_NO_ENTER_ACTION:
        // send KEYCODE_ENTER for newline (or app's Enter-to-send listener), never close IME.
        sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
    }

    fun handleSoftText(text: String) : Unit = service.run {
        if (text.isEmpty()) return
        val state = _uiState.value
        if (ChemFormulaEngine.isChemModeRaw(state.composingRaw)) {
            val chemNorm = ChemFormulaEngine.normalizeChemInputText(text)
            if (chemNorm != null) {
                insertComposingText(chemNorm)
                return
            }
        }
        if (state.inputLanguage == InputLanguage.JAPANESE && (text == "ー" || text == "-")) {
            if (state.composingRaw.isNotEmpty()) {
                insertComposingChar('-')
            } else {
                commitDirectText("ー", applySmartRules = false)
            }
            return
        }
        if (state.composingRaw.equals("v", ignoreCase = true) && text.equals("c", ignoreCase = true)) {
            insertComposingText(text)
            return
        }
        if (text == "@" && state.composingRaw.isNotEmpty() && !state.isPasswordField &&
            !state.composingRaw.startsWith("u") && !state.composingRaw.startsWith("v", ignoreCase = true)
        ) {
            insertComposingChar('@')
            return
        }
        if (text == "'" && canInsertApostropheInComposing(state)) {
            insertComposingChar('\'')
            return
        }
        val settled = if (state.composingRaw.isNotEmpty()) session.ensureComposingQuerySettled() else state
        if (settled.composingRaw.isNotEmpty() && settled.candidates.isNotEmpty()) {
            commitCandidateAt(settled.selectedCandidateIndex, trailingPunct = text)
            if (settled.inputLanguage == InputLanguage.ENGLISH && AppPrefs.settings.value.enableEnglishAutoSpace &&
                ImeSessionHelpers.shouldAppendSpaceAfterEnglishPunct(
                    text, settled.isPasswordField, isEnglishPreferredField(currentInputEditorInfo), readContextBeforeCursor(32)
                )
            ) {
                commitDirectText(" ", applySmartRules = false)
                lastEnglishAutoSpaceAtMs = SystemClock.uptimeMillis()
            }
            refreshEnglishAutoCap()
        } else {
            if (state.composingRaw.isNotEmpty()) commitRawComposing() else clearIdleSuggestions()
            // Swallow preceding auto-inserted English space before punctuation (e.g. `hello ` + `,` -> `hello, `)
            val settings = AppPrefs.settings.value
            val beforeSwallow = readContextBeforeCursor(32)?.toString().orEmpty()
            val swallowedAutoSpace = state.inputLanguage == InputLanguage.ENGLISH &&
                settings.enableEnglishAutoSpace &&
                (SystemClock.uptimeMillis() - lastEnglishAutoSpaceAtMs) <= 4_500L &&
                text in setOf(",", ".", "!", "?", ":", ";", ")", "]") && beforeSwallow.endsWith(" ")
            lastEnglishAutoSpaceAtMs = 0L
            val appendSpace = swallowedAutoSpace && ImeSessionHelpers.shouldAppendSpaceAfterEnglishPunct(
                text, state.isPasswordField, isEnglishPreferredField(currentInputEditorInfo), beforeSwallow.dropLast(1)
            )
            val ic = currentInputConnection
            if (swallowedAutoSpace && ic != null) {
                ic.deleteAndCommitInBatch(1, 0) {
                    commitDirectText(text)
                    if (appendSpace) {
                        commitDirectText(" ", applySmartRules = false)
                        lastEnglishAutoSpaceAtMs = SystemClock.uptimeMillis()
                    }
                }
            } else {
                commitDirectText(text)
            }
            if (text == "@") showEmailDomainSuggestionsIfApplicable()
            refreshEnglishAutoCap()
        }
    }

    private fun commitResolvedAutoPair(pair: SmartInputHelper.PairCommit): Boolean = service.run {
        if (_uiState.value.inlineLexiconDraft != null) {
            _uiState.update { st ->
                val d = st.inlineLexiconDraft ?: return@update st
                val ins = d.insertAtCursor(pair.text)
                st.copy(inlineLexiconDraft = if (pair.cursorBackOffset > 0) ins.moveCursorHorizontal(-pair.cursorBackOffset) else ins)
            }
            return false
        }
        val ic = currentInputConnection ?: return false
        val prevInline = activeInlineComposingText
        val movedViaSelection = ic.commitPairAndMoveCursorInBatch(
            pairText = pair.text,
            cursorBackOffset = pair.cursorBackOffset,
            replacedInlineComposing = prevInline
        )
        activeInlineComposingText = ""
        if (lastDeletedUndoText.isNotEmpty()) clearSoftUndo()
        if (!movedViaSelection && pair.cursorBackOffset > 0) {
            repeat(pair.cursorBackOffset) { sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_LEFT) }
        }
        return true
    }

    fun commitDirectSymbolOrPair(symbol: String): Boolean = service.run {
        val pair = SmartInputHelper.resolveAutoPair(symbol, AppPrefs.settings.value.enableAutoPairBrackets)
        return if (pair == null) commitDirectText(symbol) else commitResolvedAutoPair(pair)
    }

    fun handleSoftPairSymbol(symbol: String) : Unit = service.run {
        if (symbol.isEmpty()) return
        val state = _uiState.value
        if (symbol == "@" && state.composingRaw.isNotEmpty() && !state.isPasswordField &&
            !state.composingRaw.startsWith("u") && !state.composingRaw.startsWith("v", ignoreCase = true)
        ) {
            insertComposingChar('@')
            return
        }
        if (symbol == "'" && canInsertApostropheInComposing(state)) {
            insertComposingChar('\'')
            return
        }
        val pair = SmartInputHelper.resolveAutoPair(symbol, AppPrefs.settings.value.enableAutoPairBrackets)
        if (pair == null) {
            handleSoftText(symbol)
            return
        }
        if (state.composingRaw.isNotEmpty()) {
            session.commitSelectedOrRaw(trailingPunct = null, appendPunctOnRawFallback = false)
        } else {
            clearIdleSuggestions()
        }
        commitResolvedAutoPair(pair)
    }

    fun handleSoftBackspaceSwipePreview(steps: Int) : Unit = service.run {
        val state = _uiState.value
        if (state.inlineLexiconDraft != null) return
        if (state.composingRaw.isNotEmpty()) {
            val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
            val delCount = if (steps <= 0) 0 else steps.coerceIn(0, cursor)
            if (state.composingSwipeDeleteCount != delCount) {
                _uiState.update { it.copy(composingSwipeDeleteCount = delCount) }
            }
            return
        }
        if (swipeClearedComposingLock) return
        val ic = currentInputConnection ?: return
        val extracted = try {
            ic.getExtractedText(ExtractedTextRequest(), 0)
        } catch (_: Exception) {
            null
        } ?: return
        val text = extracted.text ?: return
        if (swipeDeleteAnchorEnd < 0) {
            swipeDeleteAnchorEnd = extracted.selectionEnd.coerceIn(0, text.length)
        }
        val anchor = swipeDeleteAnchorEnd.coerceIn(0, text.length)
        if (steps <= 0) {
            ic.setSelection(anchor, anchor)
            return
        }
        val span = SmartInputHelper.computeSwipeDeleteLength(
            text.subSequence(0, anchor), steps, session.snapshotRecentCommits(), com.padkeyext.AppContainer.current.pinyinBigramIndex::containsWord
        )
        val start = (anchor - span).coerceAtLeast(0)
        ic.setSelection(start, anchor)
    }

    private fun canInsertApostropheInComposing(state: ImeUiState): Boolean {
        val raw = state.composingRaw
        if (raw.isEmpty() || state.explicitVMode) return false
        return state.inputLanguage == InputLanguage.ENGLISH ||
            (state.inputLanguage == InputLanguage.CHINESE && !raw.startsWith("u") && !raw.startsWith("v", ignoreCase = true))
    }

    fun handleSoftBackspaceSwipeCommit(steps: Int) : Unit = service.run {
        val curState = _uiState.value
        if (curState.composingRaw.isNotEmpty()) {
            val cursor = curState.composingCursor.coerceIn(0, curState.composingRaw.length)
            val delCount = if (steps <= 0) 0 else curState.composingSwipeDeleteCount.coerceIn(0, cursor)
            _uiState.update { it.copy(composingSwipeDeleteCount = 0) }
            swipeDeleteAnchorEnd = -1
            if (delCount > 0) {
                val start = (cursor - delCount).coerceAtLeast(0)
                val nextRaw = curState.composingRaw.removeRange(start, cursor)
                if (nextRaw.isEmpty()) {
                    resetComposingOnly()
                } else {
                    updateComposing(nextRaw, start)
                }
            }
            return
        }
        if (swipeClearedComposingLock) {
            swipeClearedComposingLock = false
            swipeDeleteAnchorEnd = -1
            return
        }
        if (curState.inlineLexiconDraft != null) {
            swipeDeleteAnchorEnd = -1
            return
        }
        val ic = currentInputConnection
        val anchor = swipeDeleteAnchorEnd
        swipeDeleteAnchorEnd = -1
        if (ic == null) return

        val extracted = try {
            ic.getExtractedText(ExtractedTextRequest(), 0)
        } catch (_: Exception) {
            null
        }
        val text = extracted?.text
        if (steps <= 0) {
            if (anchor >= 0 && text != null) {
                val safe = anchor.coerceIn(0, text.length)
                ic.setSelection(safe, safe)
            }
            return
        }
        if (extracted != null && text != null) {
            val s = minOf(extracted.selectionStart, extracted.selectionEnd).coerceIn(0, text.length)
            val e = maxOf(extracted.selectionStart, extracted.selectionEnd).coerceIn(0, text.length)
            if (e > s) {
                val deleted = text.subSequence(s, e).toString()
                ic.commitText("", 1)
                rememberSoftUndo(deleted)
                return
            }
        }
        // Fallback when getExtractedText wasn't supported
        val before = ic.getTextBeforeCursor(32, 0) ?: return
        val span = SmartInputHelper.computeSwipeDeleteLength(
            before, steps, session.snapshotRecentCommits(), com.padkeyext.AppContainer.current.pinyinBigramIndex::containsWord
        )
        if (span > 0) {
            val deleted = before.subSequence(before.length - span, before.length).toString()
            ic.deleteSurroundingText(span, 0)
            rememberSoftUndo(deleted)
        }
    }

    fun rememberSoftUndo(deleted: String) : Unit = service.run {
        if (deleted.isEmpty()) return
        val st = _uiState.value
        if (st.isNoLearningField || st.inlineLexiconDraft != null) return
        lastDeletedUndoText = deleted
        _uiState.update { it.copy(canUndoSoftDelete = true) }
        mainHandler.removeCallbacks(clearUndoRunnable)
        mainHandler.postDelayed(clearUndoRunnable, 6500L)
    }

    fun clearSoftUndo() : Unit = service.run {
        mainHandler.removeCallbacks(clearUndoRunnable)
        lastDeletedUndoText = ""
        if (_uiState.value.canUndoSoftDelete) {
            _uiState.update { it.copy(canUndoSoftDelete = false) }
        }
    }

    fun handleSoftUndo() : Unit = service.run {
        val ic = currentInputConnection ?: return
        if (lastDeletedUndoText.isNotEmpty()) {
            val restore = lastDeletedUndoText
            clearSoftUndo()
            clearIdleSuggestions()
            ic.commitText(restore, 1)
        } else {
            ic.performContextMenuAction(android.R.id.undo)
        }
    }

    fun handleSetComposingCursor(pos: Int) : Unit = service.run {
        val state = _uiState.value
        if (state.composingRaw.isEmpty()) return
        val clamped = pos.coerceIn(0, state.composingRaw.length)
        if (clamped != state.composingCursor) {
            _uiState.update { it.copy(composingCursor = clamped) }
        }
    }

    fun handleSoftCursorMove(dx: Int, dy: Int) : Unit = service.run {
        if (dx == 0 && dy == 0) return
        val state = _uiState.value
        if (state.composingRaw.isNotEmpty()) {
            if (dx != 0) {
                val nextPos = if (state.inputLanguage == InputLanguage.JAPANESE) {
                    RomajiConverter.stepRawCursorByKana(state.composingRaw, state.composingCursor, dx)
                } else (state.composingCursor + dx).coerceIn(0, state.composingRaw.length)
                _uiState.update { it.copy(composingCursor = nextPos) }
            }
            return
        }
        if (state.inlineLexiconDraft != null) {
            _uiState.update { st ->
                val d = st.inlineLexiconDraft ?: return@update st
                val updated = when {
                    dx != 0 -> d.moveCursorHorizontal(dx)
                    dy < 0 -> when (d.activeField) {
                        InlineLexiconField.NOTE -> d.focusField(InlineLexiconField.BODY)
                        InlineLexiconField.BODY -> d.focusField(InlineLexiconField.TRIGGER)
                        InlineLexiconField.TRIGGER -> d
                    }
                    dy > 0 -> when (d.activeField) {
                        InlineLexiconField.TRIGGER -> d.focusField(InlineLexiconField.BODY)
                        InlineLexiconField.BODY -> d.focusField(InlineLexiconField.NOTE)
                        InlineLexiconField.NOTE -> d
                    }
                    else -> d
                }
                st.copy(inlineLexiconDraft = updated)
            }
            return
        }
        val ic = currentInputConnection ?: return
        val extracted = try {
            ic.getExtractedText(ExtractedTextRequest(), 0)
        } catch (_: Exception) {
            null
        }
        val text = extracted?.text

        if (dy != 0) {
            if (extracted != null && text != null && extracted.selectionEnd >= 0) {
                val cur = extracted.selectionEnd.coerceIn(0, text.length)
                val logicalTarget = SmartInputHelper.computeLogicalVerticalCursor(text, cur, dy)
                if (logicalTarget != null) {
                    if (logicalTarget != cur) {
                        ic.setSelection(logicalTarget, logicalTarget)
                    }
                    return
                }
                // Soft-wrapped single paragraph without explicit '\n': only allow DPAD UP/DOWN
                // inside multi-line fields when safely away from top/bottom boundary to avoid focus escape.
                val isMultiLine = ((currentInputEditorInfo?.inputType ?: 0) and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0
                if (isMultiLine && text.length > 24) {
                    val safeToMoveUp = dy < 0 && cur > 12
                    val safeToMoveDown = dy > 0 && cur < text.length - 12
                    if (safeToMoveUp || safeToMoveDown) {
                        val keyCode = if (dy > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
                        sendDownUpKeyEvents(keyCode)
                    }
                }
            }
            return
        }

        // Horizontal movement (dx != 0), clamped strictly inside [0, text.length]
        if (extracted != null && text != null && extracted.selectionEnd >= 0) {
            var pos = extracted.selectionEnd.coerceIn(0, text.length)
            val step = if (dx > 0) 1 else -1
            repeat(kotlin.math.abs(dx)) {
                val next = pos + step
                if (next !in 0..text.length) return@repeat
                pos = next
                if (step < 0 && pos > 0 &&
                    Character.isLowSurrogate(text[pos]) && Character.isHighSurrogate(text[pos - 1])
                ) {
                    pos--
                } else if (step > 0 && pos < text.length &&
                    Character.isLowSurrogate(text[pos]) && Character.isHighSurrogate(text[pos - 1])
                ) {
                    pos++
                }
            }
            if (pos != extracted.selectionEnd) {
                ic.setSelection(pos, pos)
            }
            return
        }

        val step = if (dx > 0) 1 else -1
        val keyCode = if (dx > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        repeat(kotlin.math.abs(dx)) {
            val probe = if (step < 0) ic.getTextBeforeCursor(1, 0) else ic.getTextAfterCursor(1, 0)
            if (probe.isNullOrEmpty()) return
            sendDownUpKeyEvents(keyCode)
        }
    }

    fun handleSoftSelectionDrag(dx: Int, dy: Int) : Unit = service.run {
        if (dx == 0 && dy == 0) return
        if (_uiState.value.inlineLexiconDraft != null) return
        val ic = currentInputConnection ?: return
        if (_uiState.value.composingRaw.isNotEmpty()) {
            commitRawComposing()
        }
        val extracted = try {
            ic.getExtractedText(ExtractedTextRequest(), 0)
        } catch (_: Exception) {
            null
        } ?: return
        val text = extracted.text ?: return
        if (extracted.selectionEnd < 0) return

        val anchor = if (editSelectionAnchor in 0..text.length) {
            editSelectionAnchor
        } else {
            val start = extracted.selectionStart.coerceIn(0, text.length)
            editSelectionAnchor = start
            start
        }
        var focus = extracted.selectionEnd.coerceIn(0, text.length)
        if (dy != 0) {
            val vertical = SmartInputHelper.computeLogicalVerticalCursor(text, focus, dy)
            if (vertical != null) {
                focus = vertical
            } else {
                // Soft-wrapped single-line/multi-line fallback: step by ~16 chars per vertical tick within bounds
                focus = (focus + dy * 16).coerceIn(0, text.length)
                if (focus > 0 && focus < text.length &&
                    Character.isLowSurrogate(text[focus]) && Character.isHighSurrogate(text[focus - 1])
                ) {
                    focus--
                }
            }
        }
        if (dx != 0) {
            val step = if (dx > 0) 1 else -1
            repeat(kotlin.math.abs(dx)) {
                val next = focus + step
                if (next !in 0..text.length) return@repeat
                focus = next
                if (step < 0 && focus > 0 &&
                    Character.isLowSurrogate(text[focus]) && Character.isHighSurrogate(text[focus - 1])
                ) {
                    focus--
                } else if (step > 0 && focus < text.length &&
                    Character.isLowSurrogate(text[focus]) && Character.isHighSurrogate(text[focus - 1])
                ) {
                    focus++
                }
            }
        }
        ic.setSelection(anchor, focus)
        _uiState.update { it.copy(hasActiveSoftSelection = anchor != focus) }
    }

    fun handleSoftSelectionDragEnd() : Unit = service.run {
        val ic = currentInputConnection ?: return
        val selected = try {
            ic.getSelectedText(0)?.toString().orEmpty()
        } catch (_: Exception) {
            ""
        }
        if (selected.isEmpty()) {
            editSelectionAnchor = -1
            _uiState.update { it.copy(hasActiveSoftSelection = false) }
        } else {
            _uiState.update { it.copy(hasActiveSoftSelection = true) }
        }
    }
    fun handleSoftEditAction(action: SoftEditAction, selecting: Boolean) : Unit = service.run {
        val ic = currentInputConnection ?: return
        val curState = _uiState.value
        if (curState.composingRaw.isEmpty() && curState.inlineLexiconDraft != null) {
            val d = curState.inlineLexiconDraft
            when (action) {
                SoftEditAction.LEFT -> _uiState.update { st -> st.copy(inlineLexiconDraft = st.inlineLexiconDraft?.moveCursorHorizontal(-1)) }
                SoftEditAction.RIGHT -> _uiState.update { st -> st.copy(inlineLexiconDraft = st.inlineLexiconDraft?.moveCursorHorizontal(+1)) }
                SoftEditAction.UP -> handleSoftCursorMove(0, -1)
                SoftEditAction.DOWN -> handleSoftCursorMove(0, +1)
                SoftEditAction.HOME -> _uiState.update { st -> st.copy(inlineLexiconDraft = st.inlineLexiconDraft?.copy(cursor = 0)) }
                SoftEditAction.END -> _uiState.update { st ->
                    val cur = st.inlineLexiconDraft ?: return@update st
                    st.copy(inlineLexiconDraft = cur.copy(cursor = cur.activeText().length))
                }
                SoftEditAction.DELETE -> handleSoftBackspace()
                SoftEditAction.COPY -> service.clipboard.copyTextToSystemClipboard(d.activeText(), "已复制当前格内容")
                SoftEditAction.PASTE -> {
                    val clipTxt = try {
                        clipboardManager.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
                    } catch (_: Exception) {
                        ""
                    }
                    if (clipTxt.isNotEmpty()) commitDirectText(clipTxt, applySmartRules = false)
                }
                else -> ImeSoftTextTransformHelper.handleTransformEditAction(action, null, this, inlineDraft = d, onInlineDraftUpdate = { nd -> _uiState.update { st -> st.copy(inlineLexiconDraft = nd) } })
            }
            return
        }
        if (curState.composingRaw.isNotEmpty()) {
            when (action) {
                SoftEditAction.LEFT -> {
                    handleSetComposingCursor(curState.composingCursor - 1)
                    return
                }
                SoftEditAction.RIGHT -> {
                    handleSetComposingCursor(curState.composingCursor + 1)
                    return
                }
                SoftEditAction.HOME -> {
                    handleSetComposingCursor(0)
                    return
                }
                SoftEditAction.END -> {
                    handleSetComposingCursor(curState.composingRaw.length)
                    return
                }
                SoftEditAction.DELETE -> {
                    handleSoftBackspace()
                    return
                }
                SoftEditAction.DELETE_SELECTION_ONLY -> {
                    return
                }
                else -> commitRawComposing()
            }
        }
        when (action) {
            SoftEditAction.SELECT_ALL -> {
                editSelectionAnchor = -1
                ic.performContextMenuAction(android.R.id.selectAll)
                _uiState.update { it.copy(hasActiveSoftSelection = true) }
                return
            }
            SoftEditAction.COPY -> {
                val extracted = runCatching { ic.getExtractedText(ExtractedTextRequest(), 0) }.getOrNull()
                val selEnd = extracted?.selectionEnd?.coerceAtLeast(0)
                editSelectionAnchor = -1
                ic.performContextMenuAction(android.R.id.copy)
                if (selEnd != null) {
                    ic.setSelection(selEnd, selEnd)
                }
                _uiState.update { it.copy(hasActiveSoftSelection = false) }
                return
            }
            SoftEditAction.CUT -> {
                val sel = ic.getSelectedText(0)?.toString().orEmpty()
                if (sel.isNotEmpty()) rememberSoftUndo(sel)
                editSelectionAnchor = -1
                ic.performContextMenuAction(android.R.id.cut)
                _uiState.update { it.copy(hasActiveSoftSelection = false) }
                return
            }
            SoftEditAction.DELETE -> {
                val sel = ic.getSelectedText(0)?.toString().orEmpty()
                if (sel.isNotEmpty()) {
                    rememberSoftUndo(sel)
                    ic.commitText("", 1)
                } else {
                    ic.deleteSurroundingText(1, 0)
                }
                editSelectionAnchor = -1
                _uiState.update { it.copy(hasActiveSoftSelection = false) }
                return
            }
            SoftEditAction.DELETE_SELECTION_ONLY -> {
                val sel = ic.getSelectedText(0)?.toString().orEmpty()
                if (sel.isNotEmpty()) {
                    rememberSoftUndo(sel)
                    ic.commitText("", 1)
                }
                editSelectionAnchor = -1
                _uiState.update { it.copy(hasActiveSoftSelection = false) }
                return
            }
            SoftEditAction.CLEAR_SELECTION -> {
                val extracted = runCatching { ic.getExtractedText(ExtractedTextRequest(), 0) }.getOrNull()
                if (extracted != null && extracted.selectionEnd >= 0) {
                    val pos = extracted.selectionEnd.coerceIn(0, extracted.text?.length ?: 0)
                    ic.setSelection(pos, pos)
                }
                editSelectionAnchor = -1
                _uiState.update { it.copy(hasActiveSoftSelection = false) }
                return
            }
            SoftEditAction.PASTE -> {
                editSelectionAnchor = -1
                ic.performContextMenuAction(android.R.id.paste)
                _uiState.update { it.copy(hasActiveSoftSelection = false) }
                return
            }
            SoftEditAction.UNDO -> {
                editSelectionAnchor = -1
                handleSoftUndo()
                _uiState.update { it.copy(hasActiveSoftSelection = false) }
                return
            }
            SoftEditAction.TOGGLE_SCRIPT, SoftEditAction.CYCLE_CASE -> { editSelectionAnchor = -1; val r = ImeSoftTextTransformHelper.handleTransformEditAction(action, ic, this, onRememberUndo = ::rememberSoftUndo); if (r.applied) _uiState.update { it.copy(hasActiveSoftSelection = r.reselected) }; return }
            else -> Unit
        }

        val extracted = try {
            ic.getExtractedText(ExtractedTextRequest(), 0)
        } catch (_: Exception) {
            null
        }
        val text = extracted?.text
        if (extracted == null || text == null || extracted.selectionEnd < 0) {
            when (action) {
                SoftEditAction.LEFT -> handleSoftCursorMove(-1, 0)
                SoftEditAction.RIGHT -> handleSoftCursorMove(+1, 0)
                SoftEditAction.UP -> handleSoftCursorMove(0, -1)
                SoftEditAction.DOWN -> handleSoftCursorMove(0, +1)
                else -> Unit
            }
            return
        }

        val curFocus = extracted.selectionEnd.coerceIn(0, text.length)
        if (action == SoftEditAction.UP || action == SoftEditAction.DOWN) {
            // Delegate vertical movement to the host editor's real visual line layout via DPAD_UP/DOWN
            // so soft-wrapped multi-line paragraphs (without manual '\n') move accurately line-by-line!
            if (action == SoftEditAction.UP && curFocus <= 0) return
            if (action == SoftEditAction.DOWN && curFocus >= text.length) return
            val keyCode = if (action == SoftEditAction.UP) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN
            sendDpadVertical(ic, keyCode, selecting)
            if (selecting) {
                if (editSelectionAnchor !in 0..text.length) {
                    editSelectionAnchor = extracted.selectionStart.coerceIn(0, text.length)
                }
                _uiState.update { it.copy(hasActiveSoftSelection = true) }
            } else {
                editSelectionAnchor = -1
                _uiState.update { it.copy(hasActiveSoftSelection = false) }
            }
            return
        }

        val anchor = if (selecting) {
            if (editSelectionAnchor in 0..text.length) editSelectionAnchor else extracted.selectionStart.coerceIn(0, text.length)
        } else {
            -1
        }
        if (selecting) {
            editSelectionAnchor = anchor
        } else {
            editSelectionAnchor = -1
        }

        val nextPos = when (action) {
            SoftEditAction.LEFT -> {
                var p = (curFocus - 1).coerceAtLeast(0)
                if (p > 0 && Character.isLowSurrogate(text[p]) && Character.isHighSurrogate(text[p - 1])) p--
                p
            }
            SoftEditAction.RIGHT -> {
                var p = (curFocus + 1).coerceAtMost(text.length)
                if (p < text.length && Character.isLowSurrogate(text[p]) && Character.isHighSurrogate(text[p - 1])) p++
                p
            }
            SoftEditAction.HOME -> SmartInputHelper.findLineStart(text, curFocus)
            SoftEditAction.END -> SmartInputHelper.findLineEnd(text, curFocus)
            else -> curFocus
        }

        if (selecting) {
            ic.setSelection(anchor, nextPos)
        } else {
            ic.setSelection(nextPos, nextPos)
        }
    }

    fun sendDpadVertical(ic: InputConnection, keyCode: Int, selecting: Boolean) : Unit = service.run {
        val now = SystemClock.uptimeMillis()
        val meta = if (selecting) KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON else 0
        if (selecting) {
            ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, 0, meta))
        }
        ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, meta))
        ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0, meta))
        if (selecting) {
            ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0, 0))
        }
    }

    fun destroy() = service.run {
        mainHandler.removeCallbacks(clearUndoRunnable)
    }

}
