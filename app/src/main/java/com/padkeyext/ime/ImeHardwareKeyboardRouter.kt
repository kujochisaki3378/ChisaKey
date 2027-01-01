package com.padkeyext.ime

import android.content.res.Configuration
import android.hardware.input.InputManager
import android.os.Build
import android.provider.Settings
import android.view.InputDevice
import android.view.KeyEvent
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import com.padkeyext.data.japanese.RomajiConverter
import com.padkeyext.data.pinyin.ChemFormulaEngine
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.pinyin.ShuangpinEngine
import com.padkeyext.data.pinyin.VModeEngine
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.HwSoftKeyboardPolicy
import com.padkeyext.data.prefs.InputLanguage
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.model.PanelMode
import kotlinx.coroutines.flow.update

internal val SYMBOL_LONG_PRESS_MAP = mapOf(
        KeyEvent.KEYCODE_1 to "！",
        KeyEvent.KEYCODE_2 to "@",
        KeyEvent.KEYCODE_3 to "#",
        KeyEvent.KEYCODE_4 to "￥",
        KeyEvent.KEYCODE_5 to "%",
        KeyEvent.KEYCODE_6 to "……",
        KeyEvent.KEYCODE_7 to "&",
        KeyEvent.KEYCODE_8 to "×",
        KeyEvent.KEYCODE_9 to "（",
        KeyEvent.KEYCODE_0 to "）",
        KeyEvent.KEYCODE_MINUS to "—",
        KeyEvent.KEYCODE_EQUALS to "≈",
        KeyEvent.KEYCODE_COMMA to "≤",
        KeyEvent.KEYCODE_PERIOD to "≥",
        KeyEvent.KEYCODE_SLASH to "÷",
        KeyEvent.KEYCODE_SEMICOLON to "℃",
        KeyEvent.KEYCODE_APOSTROPHE to "「」"
    )

/**
 * ImeHardwareKeyboardRouter: extracted from PadKeyImeService (Wave 2 modularization).
 * All logic is delegated to the IME service receiver via `service.run { }`, preserving behavior 1:1.
 */
internal class ImeHardwareKeyboardRouter(private val service: PadKeyImeService) {

    internal val swallowedKeyCodes = mutableSetOf<Int>()

    internal var shiftAloneCandidate = false

    internal var pendingLongPressKey: Int? = null

    internal var longPressTriggeredKey: Int? = null

    internal var longPressFromComposing: Boolean = false

    internal val longPressRunnable = service.run {
        Runnable {
        val key = pendingLongPressKey ?: return@Runnable
        val secondary = resolveLongPressSymbol(key) ?: return@Runnable
        val ic = currentInputConnection ?: return@Runnable
        if (longPressFromComposing && _uiState.value.composingRaw.isNotEmpty()) {
            val raw = _uiState.value.composingRaw
            val cur = _uiState.value.composingCursor.coerceIn(0, raw.length)
            val trimmed = if (cur > 0) raw.removeRange(cur - 1, cur) else raw.dropLast(1)
            resetComposingOnly()
            if (trimmed.isNotEmpty()) {
                service.softGesture.commitDirectText(trimmed, applySmartRules = false)
            }
            service.softGesture.commitDirectText(secondary)
        } else {
            ic.deleteAndCommitInBatch(1, 0) {
                service.softGesture.commitDirectText(secondary)
            }
        }
        longPressTriggeredKey = key
        pendingLongPressKey = null
        longPressFromComposing = false
    }
    }

    internal val inputDeviceListener = service.run {
        object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) {
            mainHandler.post { refreshHardwareKeyboardState() }
        }

        override fun onInputDeviceRemoved(deviceId: Int) {
            mainHandler.post { refreshHardwareKeyboardState() }
        }

        override fun onInputDeviceChanged(deviceId: Int) {
            mainHandler.post { refreshHardwareKeyboardState() }
        }
    }
    }

    internal var hwKeyboardActivelyTyping = false

    internal var manualSoftSummoned = false

    internal var lastHwKeyTimeMs = 0L

    /** Set when holding physical Backspace clears composingRaw; pauses further repeat deletes until key-up. */
    internal var hwDelPausedAfterClearComposing = false

    /** Tracks whether user explicitly navigated idle HW suggestions via Up/Down or page keys (enables Enter commit). */
    internal var idleSuggestionNavigated = false
    fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean? = service.run {
        val currentState = _uiState.value
        val settings = AppPrefs.settings.value

        // Real physical keyboard keystroke detected: auto-collapse soft keyboard into sleek HW bar
        // under SMART_ON_DEMAND or AUTO_HIDE policy (never leave mechanical keyboard stranded!).
        if (event.device != null && !event.device.isVirtual &&
            !settings.forceSoftKeyboardIgnoreHw &&
            keyCode != KeyEvent.KEYCODE_BACK &&
            keyCode != KeyEvent.KEYCODE_VOLUME_UP &&
            keyCode != KeyEvent.KEYCODE_VOLUME_DOWN
        ) {
            lastHwKeyTimeMs = System.currentTimeMillis()
            if (!hwKeyboardActivelyTyping || manualSoftSummoned || currentState.showSoftKeyboard) {
                hwKeyboardActivelyTyping = true
                manualSoftSummoned = false
                if (settings.hwSoftKeyboardPolicy != HwSoftKeyboardPolicy.ALWAYS_ALLOW &&
                    currentState.showSoftKeyboard
                ) {
                    refreshHardwareKeyboardState()
                    if (_uiState.value.showSoftKeyboard) {
                        _uiState.update { it.copy(showSoftKeyboard = false) }
                        syncImeWindowChrome()
                    }
                    service.inlineLexicon.syncFloatingImeBar()
                    // Hide soft view via state + updateInputViewShown() (onEvaluateInputViewShown()
                    // returns false when floating overlay is active, avoiding requestHideSelf(0)
                    // cursor-blink loss in Compose hosts, and stays true to preserve the inline bar
                    // when SYSTEM_ALERT_WINDOW is not granted).
                    val overlayActive = Settings.canDrawOverlays(this) && _uiState.value.useFloatingImeBar
                    com.padkeyext.data.prefs.CrashGuard.logEvent(
                        "HW",
                        if (overlayActive) {
                            "onKeyDown hideSoft overlay=true policy=${settings.hwSoftKeyboardPolicy.name}"
                        } else {
                            "onKeyDown inlineBar overlay=${Settings.canDrawOverlays(this)} policy=${settings.hwSoftKeyboardPolicy.name}"
                        }
                    )
                    updateInputViewShown()
                }
            }
        }

        if (keyCode == KeyEvent.KEYCODE_SHIFT_LEFT || keyCode == KeyEvent.KEYCODE_SHIFT_RIGHT) {
            if (event.repeatCount == 0 && !event.isAltPressed && !event.isCtrlPressed && !event.isMetaPressed) {
                shiftAloneCandidate = true
            }
            return null
        }
        shiftAloneCandidate = false

        val fgPkg = currentInputEditorInfo?.packageName
        if (fgPkg != null && fgPkg in settings.ignoredPackages && currentState.overlayState.mode == PanelMode.NONE) {
            return null
        }

        if (event.repeatCount > 0 && (keyCode == pendingLongPressKey || keyCode == longPressTriggeredKey)) {
            return true
        }
        if (pendingLongPressKey != null && keyCode != pendingLongPressKey) {
            cancelLongPress()
        }

        if (event.repeatCount == 0) {
            if (settings.clipboardHotkey.matches(event)) {
                swallowedKeyCodes.add(keyCode)
                if (currentState.overlayState.mode == PanelMode.CLIPBOARD) service.inlineLexicon.closePanel() else service.inlineLexicon.openOrSwitchPanel(PanelMode.CLIPBOARD)
                return true
            }
            if (settings.symbolHotkey.matches(event)) {
                swallowedKeyCodes.add(keyCode)
                if (currentState.overlayState.mode == PanelMode.SYMBOL) service.inlineLexicon.closePanel() else service.inlineLexicon.openOrSwitchPanel(PanelMode.SYMBOL)
                return true
            }
            if (currentState.overlayState.mode == PanelMode.NONE &&
                service.clipboard.pasteQueue.isNotEmpty() && event.isAltPressed && !event.isCtrlPressed &&
                !event.isShiftPressed && keyCode == KeyEvent.KEYCODE_Q
            ) {
                swallowedKeyCodes.add(keyCode)
                service.clipboard.pasteNextFromQueue()
                return true
            }
            if (event.isCtrlPressed && !event.isAltPressed && keyCode == KeyEvent.KEYCODE_SPACE) {
                swallowedKeyCodes.add(keyCode)
                toggleChineseMode()
                return true
            }
            if (event.isAltPressed && !event.isCtrlPressed && !event.isShiftPressed && keyCode == KeyEvent.KEYCODE_J) {
                swallowedKeyCodes.add(keyCode)
                toggleJapaneseMode()
                return true
            }
            if (event.isCtrlPressed && event.isShiftPressed && !event.isAltPressed && !event.isMetaPressed && keyCode == KeyEvent.KEYCODE_F) {
                swallowedKeyCodes.add(keyCode)
                toggleTraditionalChineseMode()
                return true
            }
        }

        val capsNow = event.isCapsLockOn
        if (currentState.isCapsLockOn != capsNow) {
            _uiState.update { it.copy(isCapsLockOn = capsNow) }
            service.inlineLexicon.syncFloatingImeBar()
        }

        if (currentState.overlayState.mode != PanelMode.NONE) {
            if (isModifierKey(keyCode)) return false
            swallowedKeyCodes.add(keyCode)
            return service.inlineLexicon.handlePanelKeyDown(event, currentState.overlayState.mode)
        }

        if (keyCode == KeyEvent.KEYCODE_DEL && event.repeatCount > 0 && hwDelPausedAfterClearComposing) {
            swallowedKeyCodes.add(keyCode)
            return true
        }
        if (keyCode != KeyEvent.KEYCODE_DEL || event.repeatCount == 0) {
            hwDelPausedAfterClearComposing = false
        }

        if (currentState.composingRaw.isNotEmpty()) {
            if (isModifierKey(keyCode)) return false
            val isForgetHotkey = currentState.inputLanguage == InputLanguage.CHINESE &&
                event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed &&
                keyCode == KeyEvent.KEYCODE_K
            if (!isForgetHotkey && (event.isCtrlPressed || event.isAltPressed || event.isMetaPressed)) {
                commitRawComposing()
                return null
            }
            swallowedKeyCodes.add(keyCode)
            return handleComposingKeyDown(keyCode, event)
        }

        // Route hardware keys cleanly into active InlineLexiconDraft so keys never leak into host App
        if (currentState.inlineLexiconDraft != null) {
            if (isModifierKey(keyCode)) return false
            swallowedKeyCodes.add(keyCode)
            when (keyCode) {
                KeyEvent.KEYCODE_ESCAPE -> {
                    service.inlineLexicon.cancelInlineLexiconDraft()
                    return true
                }
                KeyEvent.KEYCODE_DEL -> {
                    service.softGesture.handleSoftBackspace()
                    return true
                }
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    service.softGesture.handleSoftEnter()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    service.softGesture.handleSoftCursorMove(-1, 0)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    service.softGesture.handleSoftCursorMove(+1, 0)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    service.softGesture.handleSoftCursorMove(0, -1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    service.softGesture.handleSoftCursorMove(0, +1)
                    return true
                }
                KeyEvent.KEYCODE_TAB -> {
                    service.softGesture.handleSoftCursorMove(0, if (event.isShiftPressed) -1 else +1)
                    return true
                }
                else -> {
                    val u = event.unicodeChar
                    if (u > 0 && !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed) {
                        service.softGesture.handleSoftChar(u.toChar())
                        return true
                    }
                    return true
                }
            }
        }

        if (currentState.candidates.isNotEmpty()) {
            val handledIdle = handleIdleSuggestionKeyDown(keyCode, event, currentState)
            if (handledIdle != null) return handledIdle
        }

        if (!isModifierKey(keyCode) && !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed) {
            when (currentState.inputLanguage) {
                InputLanguage.CHINESE -> {
                    if (!event.isShiftPressed && keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {
                        val ch = ('a' + (keyCode - KeyEvent.KEYCODE_A))
                        swallowedKeyCodes.add(keyCode)
                        updateComposing(ch.toString())
                        return true
                    }
                    if (settings.chinesePunctuation) {
                        mapChinesePunctuation(keyCode, event.isShiftPressed)?.let { cnPunct ->
                            clearIdleSuggestions()
                            swallowedKeyCodes.add(keyCode)
                            service.softGesture.commitDirectText(cnPunct)
                            if (!event.isShiftPressed && event.repeatCount == 0 && resolveLongPressSymbol(keyCode) != null) {
                                scheduleLongPress(keyCode)
                            }
                            return true
                        }
                    }
                }
                InputLanguage.JAPANESE -> {
                    if (!event.isShiftPressed && keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {
                        val ch = ('a' + (keyCode - KeyEvent.KEYCODE_A))
                        swallowedKeyCodes.add(keyCode)
                        updateComposing(ch.toString())
                        return true
                    }
                    mapJapanesePunctuation(keyCode, event.isShiftPressed)?.let { jpPunct ->
                        clearIdleSuggestions()
                        swallowedKeyCodes.add(keyCode)
                        service.softGesture.commitDirectText(jpPunct)
                        if (!event.isShiftPressed && event.repeatCount == 0 && resolveLongPressSymbol(keyCode) != null) {
                            scheduleLongPress(keyCode)
                        }
                        return true
                    }
                }
                InputLanguage.ENGLISH -> {
                    if (settings.enableEnglishPrediction &&
                        !isEnglishPreferredField(currentInputEditorInfo) &&
                        keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z
                    ) {
                        val base = ('a' + (keyCode - KeyEvent.KEYCODE_A))
                        val autoCapMode = resolveEnglishAutoCapMode(currentInputEditorInfo, settings)
                        val autoCapNow = !event.isShiftPressed && !event.isCapsLockOn &&
                            autoCapMode != com.padkeyext.data.english.EnglishEngine.AutoCapMode.NONE &&
                            com.padkeyext.AppContainer.current.englishEngine.shouldAutoCapitalize(readContextBeforeCursor(16), autoCapMode)
                        val ch = if (event.isShiftPressed || event.isCapsLockOn || autoCapNow) base.uppercaseChar() else base
                        swallowedKeyCodes.add(keyCode)
                        updateComposing(ch.toString())
                        if (event.repeatCount == 0 && !event.isShiftPressed && resolveLongPressSymbol(keyCode) != null) {
                            scheduleLongPress(keyCode, fromComposing = true)
                        }
                        return true
                    }
                }
            }

            val idleState = _uiState.value
            if (keyCode == KeyEvent.KEYCODE_DEL && !event.isShiftPressed && event.repeatCount == 0 &&
                idleState.inputLanguage == InputLanguage.CHINESE && !idleState.isNoLearningField
            ) {
                val handledDirectly = prepareIdleBackspaceCorrection(sendSoftDel = false)
                if (handledDirectly) {
                    swallowedKeyCodes.add(keyCode)
                    return true
                }
                return null
            }
            if (idleState.candidates.isNotEmpty() &&
                (keyCode == KeyEvent.KEYCODE_ESCAPE || keyCode == KeyEvent.KEYCODE_SPACE ||
                    keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
            ) {
                clearIdleSuggestions()
            }

            if (event.repeatCount == 0 && !event.isShiftPressed) {
                val secondary = resolveLongPressSymbol(keyCode)
                if (secondary != null) {
                    val normalChar = resolveNormalPrintable(event) ?: if (keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {
                        val base = ('a' + (keyCode - KeyEvent.KEYCODE_A))
                        (if (event.isCapsLockOn) base.uppercaseChar() else base).toString()
                    } else null
                    if (normalChar != null) {
                        swallowedKeyCodes.add(keyCode)
                        service.softGesture.commitDirectText(normalChar)
                        scheduleLongPress(keyCode, fromComposing = false)
                        return true
                    }
                }
            }
        }

        return null
    }

    fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean? = service.run {
        if (keyCode == KeyEvent.KEYCODE_SHIFT_LEFT || keyCode == KeyEvent.KEYCODE_SHIFT_RIGHT) {
            if (shiftAloneCandidate) {
                shiftAloneCandidate = false
                toggleChineseMode()
            }
            return null
        }

        if (keyCode == pendingLongPressKey || keyCode == longPressTriggeredKey) {
            cancelLongPress()
            swallowedKeyCodes.remove(keyCode)
            return true
        }

        if (keyCode == KeyEvent.KEYCODE_DEL) {
            hwDelPausedAfterClearComposing = false
        }

        if (swallowedKeyCodes.remove(keyCode)) {
            return true
        }
        return null
    }

    /**
     * Handles physical keyboard shortcuts when idle Next-Word Prediction (`PREDICTION`) or
     * Post-Delete Correction (`DELETE_CORRECTION`) candidates are showing with empty `composingRaw`:
     * - `1..9` (no Shift): commit candidate directly on the current page
     * - `-` / `=` / `[` / `]` / `PageUp` / `PageDown`: turn candidate pages
     * - `Up` / `Down`: navigate candidate highlight (arms `Enter` to commit highlighted item)
     * - `Enter`: commit highlighted item if navigated, otherwise clear suggestions & pass Enter through
     * - `Space`: clear suggestions & pass Space through
     * - `Esc`: cancel & clear suggestions
     * - Letters / punctuation / `DEL`: fall through so normal typing & backspace work seamlessly
     */
    internal fun handleIdleSuggestionKeyDown(
        keyCode: Int,
        event: KeyEvent,
        state: ImeUiState
    ): Boolean? = service.run {
        if (isModifierKey(keyCode)) return false
        if (event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) {
            clearIdleSuggestions()
            return null
        }

        if (keyCode == KeyEvent.KEYCODE_ESCAPE) {
            clearIdleSuggestions()
            swallowedKeyCodes.add(keyCode)
            return true
        }

        if (keyCode == KeyEvent.KEYCODE_SPACE) {
            clearIdleSuggestions()
            return null
        }

        if (keyCode in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 && !event.isShiftPressed) {
            val localSlot = keyCode - KeyEvent.KEYCODE_1
            val pages = CandidatePaginator.buildPages(state.candidates)
            val safePage = state.pageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
            val pageRange = pages.getOrNull(safePage)
            if (pageRange != null) {
                val idx = pageRange.first + localSlot
                if (idx <= pageRange.last) {
                    swallowedKeyCodes.add(keyCode)
                    commitCandidateAt(idx)
                    return true
                }
            }
            clearIdleSuggestions()
            return null
        }

        if ((keyCode == KeyEvent.KEYCODE_MINUS || keyCode == KeyEvent.KEYCODE_LEFT_BRACKET || keyCode == KeyEvent.KEYCODE_PAGE_UP) &&
            !event.isShiftPressed
        ) {
            swallowedKeyCodes.add(keyCode)
            idleSuggestionNavigated = true
            changeCandidatePage(-1)
            return true
        }

        if ((keyCode == KeyEvent.KEYCODE_EQUALS || keyCode == KeyEvent.KEYCODE_RIGHT_BRACKET || keyCode == KeyEvent.KEYCODE_PAGE_DOWN) &&
            !event.isShiftPressed
        ) {
            swallowedKeyCodes.add(keyCode)
            idleSuggestionNavigated = true
            changeCandidatePage(+1)
            return true
        }

        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            swallowedKeyCodes.add(keyCode)
            if (!idleSuggestionNavigated) {
                idleSuggestionNavigated = true
                if (state.candidates.size > 1 && state.selectedCandidateIndex == 0) {
                    moveCandidateSelection(+1)
                }
            } else {
                moveCandidateSelection(+1)
            }
            return true
        }

        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            swallowedKeyCodes.add(keyCode)
            if (!idleSuggestionNavigated) {
                idleSuggestionNavigated = true
            } else {
                moveCandidateSelection(-1)
            }
            return true
        }

        if ((keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) && !event.isShiftPressed) {
            if (idleSuggestionNavigated) {
                swallowedKeyCodes.add(keyCode)
                commitCandidateAt(state.selectedCandidateIndex)
                return true
            }
            clearIdleSuggestions()
            return null
        }

        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            clearIdleSuggestions()
            return null
        }

        return null
    }

    fun handleComposingKeyDown(keyCode: Int, event: KeyEvent): Boolean = service.run {
        val state = _uiState.value

        if (keyCode == KeyEvent.KEYCODE_ESCAPE || keyCode == KeyEvent.KEYCODE_BACK) {
            resetComposingOnly()
            return true
        }

        if (state.inputLanguage == InputLanguage.CHINESE &&
            ((event.isShiftPressed && (keyCode == KeyEvent.KEYCODE_DEL || keyCode == KeyEvent.KEYCODE_FORWARD_DEL)) ||
                (event.isCtrlPressed && !event.isAltPressed && keyCode == KeyEvent.KEYCODE_K))
        ) {
            val settled = session.ensureComposingQuerySettled()
            val cand = settled.candidates.getOrNull(settled.selectedCandidateIndex)
            if (cand != null && cand.isFromUserDict) {
                com.padkeyext.AppContainer.current.pinyinEngine.forgetLearnedWordAsync(settled.composingRaw, cand.commitText, serviceScope, database)
                updateComposing(settled.composingRaw, settled.composingCursor)
            }
            return true
        }

        if (keyCode == KeyEvent.KEYCODE_DEL) {
            val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
            if (handleBackspaceInPreEdit(cursor, state.composingRaw)) {
                return true
            }
            if (cursor > 0) {
                val next = state.composingRaw.removeRange(cursor - 1, cursor)
                if (next.isEmpty()) {
                    resetComposingOnly()
                    hwDelPausedAfterClearComposing = true
                } else {
                    updateComposing(next, cursor - 1)
                }
            }
            return true
        }

        if (keyCode == KeyEvent.KEYCODE_FORWARD_DEL) {
            val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
            if (cursor < state.composingRaw.length) {
                val next = state.composingRaw.removeRange(cursor, cursor + 1)
                if (next.isEmpty()) resetComposingOnly() else updateComposing(next, cursor)
            }
            return true
        }

        if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (state.inputLanguage == InputLanguage.JAPANESE) {
                val kana = RomajiConverter.toCommitHiragana(state.composingRaw)
                resetComposingOnly()
                if (kana.isNotEmpty()) service.softGesture.commitDirectText(kana)
            } else {
                commitRawComposing()
            }
            return true
        }

        if (keyCode == KeyEvent.KEYCODE_TAB) {
            if (state.inputLanguage == InputLanguage.ENGLISH) {
                val settled = session.ensureComposingQuerySettled()
                if (settled.candidates.isNotEmpty()) {
                    val targetIdx = if (settled.candidates.size >= 2 && settled.candidates[0].text == settled.composingRaw) 1 else 0
                    commitCandidateAt(targetIdx, trailingPunct = " ")
                } else {
                    commitRawComposing()
                    service.softGesture.commitDirectText("\t")
                }
                return true
            }
            if (state.inputLanguage == InputLanguage.CHINESE &&
                !state.composingRaw.startsWith("u") &&
                !state.composingRaw.startsWith("v", ignoreCase = true) &&
                !PinyinEngine.isUrlOrEmailRaw(state.composingRaw)
            ) {
                val nextCursor = PinyinEngine.nextSyllableCursor(
                    raw = state.composingRaw,
                    cursor = state.composingCursor,
                    forward = !event.isShiftPressed,
                    shuangpinScheme = AppPrefs.settings.value.shuangpinScheme
                )
                _uiState.update { it.copy(composingCursor = nextCursor) }
                return true
            }
        }

        if (keyCode == KeyEvent.KEYCODE_SPACE) {
            val suffix = if (state.inputLanguage == InputLanguage.ENGLISH) " " else null
            session.commitSelectedOrRaw(trailingPunct = suffix)
            return true
        }

        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
            val delta = if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1
            _uiState.update { st ->
                val next = if (st.inputLanguage == InputLanguage.JAPANESE) {
                    RomajiConverter.stepRawCursorByKana(st.composingRaw, st.composingCursor, delta)
                } else (st.composingCursor + delta).coerceIn(0, st.composingRaw.length)
                st.copy(composingCursor = next)
            }
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_MOVE_HOME) {
            _uiState.update { it.copy(composingCursor = 0) }
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_MOVE_END) {
            _uiState.update { st -> st.copy(composingCursor = st.composingRaw.length) }
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            moveCandidateSelection(+1)
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            moveCandidateSelection(-1)
            return true
        }

        if (state.inputLanguage == InputLanguage.ENGLISH && ChemFormulaEngine.isChemModeRaw(state.composingRaw)) {
            val printableCh = resolveNormalPrintable(event)?.firstOrNull()
            if (printableCh != null && ChemFormulaEngine.shouldAcceptChemChar(state.composingRaw, printableCh)) {
                if (state.composingRaw.length >= 48) return true
                val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
                val next = state.composingRaw.substring(0, cursor) + printableCh + state.composingRaw.substring(cursor)
                updateComposing(next, cursor + 1)
                return true
            }
        }

        if (state.inputLanguage == InputLanguage.CHINESE) {
            val printableCh = resolveNormalPrintable(event)?.firstOrNull()
            if (printableCh != null) {
                if (PinyinEngine.isUrlOrEmailRaw(state.composingRaw) && printableCh in PadKeyImeService.URL_EMAIL_CHARS) {
                    if (state.composingRaw.length >= 48) return true
                    val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
                    val next = state.composingRaw.substring(0, cursor) + printableCh + state.composingRaw.substring(cursor)
                    updateComposing(next, cursor + 1)
                    return true
                }
                if (VModeEngine.shouldAcceptDigitOrMathKey(state.composingRaw, printableCh)) {
                    if (state.composingRaw.length >= 48) return true
                    val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
                    val next = state.composingRaw.substring(0, cursor) + printableCh + state.composingRaw.substring(cursor)
                    updateComposing(next, cursor + 1)
                    return true
                }
                if (!state.composingRaw.startsWith("u") && !state.composingRaw.startsWith("v", ignoreCase = true)) {
                    val isUrlDot = printableCh == '.' && PinyinEngine.isUrlTriggerPrefix(state.composingRaw)
                    if (printableCh == '@' || isUrlDot) {
                        if (state.composingRaw.length >= 48) return true
                        val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
                        val next = state.composingRaw.substring(0, cursor) + printableCh + state.composingRaw.substring(cursor)
                        updateComposing(next, cursor + 1)
                        return true
                    }
                }
            }
        }

        if (keyCode in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 && !event.isShiftPressed) {
            session.commitCandidateOnCurrentPage(keyCode - KeyEvent.KEYCODE_1)
            return true
        }

        if (keyCode == KeyEvent.KEYCODE_MINUS && state.inputLanguage == InputLanguage.JAPANESE && !event.isShiftPressed) {
            if (state.composingRaw.length >= 48) return true
            val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
            val next = state.composingRaw.substring(0, cursor) + '-' + state.composingRaw.substring(cursor)
            updateComposing(next, cursor + 1)
            return true
        }

        if (keyCode == KeyEvent.KEYCODE_MINUS || keyCode == KeyEvent.KEYCODE_LEFT_BRACKET || keyCode == KeyEvent.KEYCODE_PAGE_UP) {
            changeCandidatePage(-1)
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_EQUALS || keyCode == KeyEvent.KEYCODE_RIGHT_BRACKET || keyCode == KeyEvent.KEYCODE_PAGE_DOWN) {
            changeCandidatePage(+1)
            return true
        }

        if (state.inputLanguage == InputLanguage.ENGLISH) {
            if (keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {
                if (state.composingRaw.length >= 48) return true
                val base = ('a' + (keyCode - KeyEvent.KEYCODE_A))
                val ch = if (event.isShiftPressed || event.isCapsLockOn) base.uppercaseChar() else base
                val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
                val next = state.composingRaw.substring(0, cursor) + ch + state.composingRaw.substring(cursor)
                updateComposing(next, cursor + 1)
                if (event.repeatCount == 0 && !event.isShiftPressed && resolveLongPressSymbol(keyCode) != null) {
                    scheduleLongPress(keyCode, fromComposing = true)
                }
                return true
            }
            if (keyCode == KeyEvent.KEYCODE_APOSTROPHE && !event.isShiftPressed) {
                if (state.composingRaw.length >= 48) return true
                val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
                val next = state.composingRaw.substring(0, cursor) + '\'' + state.composingRaw.substring(cursor)
                updateComposing(next, cursor + 1)
                return true
            }
        } else if (!event.isShiftPressed) {
            val appendCh: Char? = when {
                keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> 'a' + (keyCode - KeyEvent.KEYCODE_A)
                state.inputLanguage == InputLanguage.CHINESE && keyCode == KeyEvent.KEYCODE_APOSTROPHE -> '\''
                state.inputLanguage == InputLanguage.CHINESE && keyCode == KeyEvent.KEYCODE_SEMICOLON &&
                    ShuangpinEngine.shouldAcceptSemicolon(
                        state.composingRaw, state.composingCursor, AppPrefs.settings.value.shuangpinScheme
                    ) -> ';'
                state.inputLanguage == InputLanguage.CHINESE && state.composingRaw.startsWith("u") &&
                    keyCode in KeyEvent.KEYCODE_2..KeyEvent.KEYCODE_4 -> '0' + (keyCode - KeyEvent.KEYCODE_0)
                else -> null
            }
            if (appendCh != null) {
                if (state.composingRaw.length >= 48) return true
                val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
                updateComposing(
                    state.composingRaw.substring(0, cursor) + appendCh + state.composingRaw.substring(cursor),
                    cursor + 1
                )
                return true
            }
        }

        val punct = when (state.inputLanguage) {
            InputLanguage.CHINESE -> if (AppPrefs.settings.value.chinesePunctuation) {
                mapChinesePunctuation(keyCode, event.isShiftPressed) ?: resolveNormalPrintable(event)
            } else {
                resolveNormalPrintable(event)
            }
            InputLanguage.JAPANESE -> mapJapanesePunctuation(keyCode, event.isShiftPressed) ?: resolveNormalPrintable(event)
            InputLanguage.ENGLISH -> resolveNormalPrintable(event)
        }
        if (punct != null) {
            session.commitSelectedOrRaw(trailingPunct = punct)
            return true
        }

        return true
    }

    fun scheduleLongPress(keyCode: Int, fromComposing: Boolean = false) : Unit = service.run {
        cancelLongPress()
        pendingLongPressKey = keyCode
        longPressFromComposing = fromComposing
        mainHandler.postDelayed(longPressRunnable, PadKeyImeService.LONG_PRESS_THRESHOLD_MS)
    }

    fun cancelLongPress() : Unit = service.run {
        mainHandler.removeCallbacks(longPressRunnable)
        pendingLongPressKey = null
        longPressTriggeredKey = null
        longPressFromComposing = false
    }

    fun resolveLongPressSymbol(keyCode: Int): String? = service.run {
        val settings = AppPrefs.settings.value
        if (settings.enableSymbolLongPress) {
            SYMBOL_LONG_PRESS_MAP[keyCode]?.let { return it }
        }
        if (settings.enableLetterLongPress && _uiState.value.inputLanguage == InputLanguage.ENGLISH) {
            if (keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {
                val letter = ('A'.code + (keyCode - KeyEvent.KEYCODE_A)).toChar()
                settings.letterLongPressMap[letter]?.takeIf { it.isNotEmpty() }?.let { return it }
            }
        }
        return null
    }

    fun resolveNormalPrintable(event: KeyEvent): String? = service.run {
        val u = event.unicodeChar
        if (u == 0) return null
        val ch = u.toChar()
        return if (!ch.isISOControl()) ch.toString() else null
    }

    fun mapChinesePunctuation(keyCode: Int, isShift: Boolean): String? = service.run {
        return if (!isShift) {
            when (keyCode) {
                KeyEvent.KEYCODE_COMMA -> "，"
                KeyEvent.KEYCODE_PERIOD -> "。"
                KeyEvent.KEYCODE_SEMICOLON -> "；"
                KeyEvent.KEYCODE_SLASH -> "/"
                KeyEvent.KEYCODE_BACKSLASH -> "、"
                KeyEvent.KEYCODE_LEFT_BRACKET -> "【"
                KeyEvent.KEYCODE_RIGHT_BRACKET -> "】"
                KeyEvent.KEYCODE_APOSTROPHE -> {
                    val q = if (service.softGesture.quoteOpenSingle) "‘" else "’"
                    service.softGesture.quoteOpenSingle = !service.softGesture.quoteOpenSingle
                    q
                }
                else -> null
            }
        } else {
            when (keyCode) {
                KeyEvent.KEYCODE_1 -> "！"
                KeyEvent.KEYCODE_4 -> "￥"
                KeyEvent.KEYCODE_6 -> "……"
                KeyEvent.KEYCODE_9 -> "（"
                KeyEvent.KEYCODE_0 -> "）"
                KeyEvent.KEYCODE_MINUS -> "——"
                KeyEvent.KEYCODE_SEMICOLON -> "："
                KeyEvent.KEYCODE_SLASH -> "？"
                KeyEvent.KEYCODE_COMMA -> "《"
                KeyEvent.KEYCODE_PERIOD -> "》"
                KeyEvent.KEYCODE_APOSTROPHE -> {
                    val q = if (service.softGesture.quoteOpenDouble) "“" else "”"
                    service.softGesture.quoteOpenDouble = !service.softGesture.quoteOpenDouble
                    q
                }
                else -> null
            }
        }
    }

    fun mapJapanesePunctuation(keyCode: Int, isShift: Boolean): String? = service.run {
        return if (!isShift) {
            when (keyCode) {
                KeyEvent.KEYCODE_COMMA -> "、"
                KeyEvent.KEYCODE_PERIOD -> "。"
                KeyEvent.KEYCODE_SLASH -> "・"
                KeyEvent.KEYCODE_LEFT_BRACKET -> "「"
                KeyEvent.KEYCODE_RIGHT_BRACKET -> "」"
                else -> null
            }
        } else {
            when (keyCode) {
                KeyEvent.KEYCODE_1 -> "！"
                KeyEvent.KEYCODE_9 -> "（"
                KeyEvent.KEYCODE_0 -> "）"
                KeyEvent.KEYCODE_SLASH -> "？"
                else -> null
            }
        }
    }

    fun isModifierKey(keyCode: Int): Boolean = service.run {
        return keyCode == KeyEvent.KEYCODE_ALT_LEFT ||
            keyCode == KeyEvent.KEYCODE_ALT_RIGHT ||
            keyCode == KeyEvent.KEYCODE_CTRL_LEFT ||
            keyCode == KeyEvent.KEYCODE_CTRL_RIGHT ||
            keyCode == KeyEvent.KEYCODE_SHIFT_LEFT ||
            keyCode == KeyEvent.KEYCODE_SHIFT_RIGHT ||
            keyCode == KeyEvent.KEYCODE_META_LEFT ||
            keyCode == KeyEvent.KEYCODE_META_RIGHT
    }

    fun isLikelyRealPhysicalKeyboard(dev: InputDevice): Boolean = service.run {
        if (dev.isVirtual) return false
        if (dev.keyboardType != InputDevice.KEYBOARD_TYPE_ALPHABETIC) return false
        if ((dev.sources and InputDevice.SOURCE_KEYBOARD) != InputDevice.SOURCE_KEYBOARD) return false

        // Filter OEM ghost / virtual / multi-screen / sensor / headset devices
        // (e.g., MagicOS MagicRing virtual nodes or stale sensor/audio nodes; NEVER block real "Honor/Huawei Keyboard"!)
        val lowerName = (dev.name ?: "").lowercase()
        val ghostTokens = listOf(
            "virtual", "uinput", "magicring", "magic_link", "hw_virtual",
            "gpio", "fingerprint", "touchscreen", "sensor", "avrcp", "headset",
            "stylus", "pen", "mouse", "trackpad", "gamepad", "joystick",
            "audio", "button", "power", "volume"
        )
        if (ghostTokens.any { lowerName.contains(it) }) return false

        // Verify the device actually exposes core QWERTY keys
        val hasCoreKeys = runCatching {
            dev.hasKeys(
                KeyEvent.KEYCODE_Q,
                KeyEvent.KEYCODE_A,
                KeyEvent.KEYCODE_Z,
                KeyEvent.KEYCODE_SPACE,
                KeyEvent.KEYCODE_ENTER
            ).all { it }
        }.getOrDefault(false)
        if (!hasCoreKeys) return false

        // On Android 10+ (API 29+), prefer external hardware devices; allow non-external only on tablets
        // (for built-in pogo-pin magnetic cases that occasionally report isExternal == false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !dev.isExternal) {
            val isTablet = resources.configuration.smallestScreenWidthDp >= 600
            if (!isTablet) return false
        }
        return true
    }

    fun hasPhysicalKeyboard(): Boolean = service.run {
        if (AppPrefs.settings.value.forceSoftKeyboardIgnoreHw) return false
        return try {
            inputManager.inputDeviceIds.any { id ->
                val dev = InputDevice.getDevice(id)
                dev != null && isLikelyRealPhysicalKeyboard(dev)
            }
        } catch (_: Exception) {
            val cfg = resources.configuration
            cfg.keyboard == Configuration.KEYBOARD_QWERTY &&
                cfg.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO
        }
    }

    fun computeShouldShowSoftKeyboard(
        hasHwKb: Boolean,
        settings: com.padkeyext.data.prefs.PadKeySettings
    ): Boolean = service.run {
        if (!isEditableFieldActive) return false
        if (!hasHwKb) return !settings.autoSwitchImeWhenNoHardwareKeyboard
        if (manualSoftSummoned) return true
        return when (settings.hwSoftKeyboardPolicy) {
            HwSoftKeyboardPolicy.AUTO_HIDE -> false
            HwSoftKeyboardPolicy.SMART_ON_DEMAND -> !hwKeyboardActivelyTyping
            HwSoftKeyboardPolicy.ALWAYS_ALLOW -> true
        }
    }

    fun summonSoftKeyboardFromHw() : Unit = service.run {
        manualSoftSummoned = true
        hwKeyboardActivelyTyping = false
        _uiState.update { it.copy(isIdleExpanded = false) }
        refreshHardwareKeyboardState()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            @Suppress("DEPRECATION")
            requestShowSelf(InputMethodManager.SHOW_FORCED)
        } else {
            updateInputViewShown()
        }
        // Safety fallback: if OEM Android refuses to display IME window while a mechanical keyboard is attached
        // (e.g. system "Show virtual keyboard" toggle is off), gracefully restore the HW floating pill instead of
        // leaving both soft keyboard and mechanical keyboard stuck in limbo!
        mainHandler.postDelayed({
            if (manualSoftSummoned && !isInputViewShown && isEditableFieldActive && hasPhysicalKeyboard()) {
                manualSoftSummoned = false
                refreshHardwareKeyboardState()
                service.inlineLexicon.syncFloatingImeBar()
                Toast.makeText(this, "系统已禁用外接键盘时弹出软键盘，已切回物理键盘浮标", Toast.LENGTH_SHORT).show()
            }
        }, 280L)
    }

    fun refreshHardwareKeyboardState() : Unit = service.run {
        val settings = AppPrefs.settings.value
        val hasHwKb = hasPhysicalKeyboard()
        if (!hasHwKb && isEditableFieldActive && settings.autoSwitchImeWhenNoHardwareKeyboard) {
            if (trySwitchImeOnDetach()) return
        }
        val showSoft = computeShouldShowSoftKeyboard(hasHwKb, settings)
        if (_uiState.value.showSoftKeyboard != showSoft) {
            com.padkeyext.data.prefs.CrashGuard.logEvent(
                "HW",
                "refreshHw hasHw=$hasHwKb showSoft=$showSoft policy=${settings.hwSoftKeyboardPolicy.name}"
            )
            _uiState.update { it.copy(showSoftKeyboard = showSoft) }
            updateInputViewShown()
            syncImeWindowChrome()
            service.inlineLexicon.syncFloatingImeBar()
        }
    }

    fun trySwitchImeOnDetach(): Boolean = service.run {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return false
        }
        return try {
            if (switchToPreviousInputMethod()) {
                true
            } else {
                switchToNextInputMethod(false)
            }
        } catch (_: Exception) {
            try {
                switchToNextInputMethod(false)
            } catch (_: Exception) {
                false
            }
        }
    }

    fun handleSoftDismiss() : Unit = service.run {
        manualSoftSummoned = false
        service.inlineLexicon.closePanel()
        if (hasPhysicalKeyboard() && isEditableFieldActive) {
            hwKeyboardActivelyTyping = true
            refreshHardwareKeyboardState()
            service.inlineLexicon.syncFloatingImeBar()
            if (!_uiState.value.showSoftKeyboard) {
                // Soft keyboard collapsed into HW mode: updateInputViewShown() naturally hides the
                // soft view when overlay is granted (without requestHideSelf(0) cursor-blink loss)
                // and keeps the inline single-row physical candidate bar when overlay is denied.
                updateInputViewShown()
            } else {
                requestHideSelf(0)
            }
        } else {
            requestHideSelf(0)
        }
    }

    fun destroy() {
        cancelLongPress()
    }

}
