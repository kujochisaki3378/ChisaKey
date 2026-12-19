package com.padkeyext.data.prefs

interface AppPrefsLayoutOps {
    fun setAutoSwitchImeWhenNoHardwareKeyboard(enabled: Boolean)
    fun setForceSoftKeyboardIgnoreHw(enabled: Boolean)
    fun setHwSoftKeyboardPolicy(policy: HwSoftKeyboardPolicy)
    fun setHwCandidateBarScalePercent(percent: Int)
    fun setEnableHwIdleSuggestions(enabled: Boolean)
    fun setCandidatePositionMode(mode: CandidatePositionMode)
    fun setIdlePillCompact(compact: Boolean)
    fun setIdlePillPosition(edgeMarginPx: Int, yPx: Int, dockedRight: Boolean = AppPrefsCoreStore.current().idlePillDockedRight)
    fun resetIdlePillPosition()
    fun setOverlaySize(widthDp: Int, heightDp: Int)
    fun setOverlayPosition(xPx: Int, yPx: Int)
    fun resetOverlayBounds()

    fun setSoftSplitEnabled(isLandscape: Boolean, enabled: Boolean)
    fun setSoftNumpadLeft(isLandscape: Boolean, left: Boolean)
    fun setSoftSplitHalfPercent(isLandscape: Boolean, percent: Int)
    fun setSoftHeightLevel(isLandscape: Boolean, level: Int)
    fun setSoftFloating(isLandscape: Boolean, floating: Boolean)
    fun setSoftFloatingAlign(isLandscape: Boolean, align: Int)
    fun setSoftKeyboardSplitLandscape(enabled: Boolean)
    fun setSoftKeyboardNumpadLeft(left: Boolean)
    fun setSoftKeyboardSplitHalfPercent(percent: Int)
    fun setSoftKeyboardHeightLevel(level: Int)
    fun setSoftKeyboardFloating(floating: Boolean)
    fun setSoftKeyboardFloatingAlign(align: Int)
    fun setSoftFloatingWidthLevel(level: Int)
    fun setSoftFloatingOpacityPercent(percent: Int)
    fun setSplitRepeatExtraMidlineKeys(enabled: Boolean)
    fun setSplitVerticalRaiseDp(dp: Int)
    fun setEnableSplitSpaceSelect(enabled: Boolean)
    fun setSplitSpaceSelectOnRight(onRight: Boolean)

    fun setEnableFlickUpSubLabel(enabled: Boolean)
    fun setEnableCandidateTrackpad(enabled: Boolean)
    fun setEnableCandidateTrackpad(isLandscape: Boolean, enabled: Boolean)
    fun setCandidateTrackpadOnLeft(onLeft: Boolean)
    fun setCandidateTrackpadOnLeft(isLandscape: Boolean, onLeft: Boolean)
    fun setCandidateTrackpadWidthDp(widthDp: Int)
    fun setCandidateTrackpadWidthDp(isLandscape: Boolean, widthDp: Int)
    fun setEnableSoftHapticFeedback(enabled: Boolean)
    fun setSoftHapticStrength(strength: SoftHapticStrength)
    fun setSoftHapticCompatChannel(enabled: Boolean)
    fun setDisabledSoftHapticKinds(kinds: Set<String>)
    fun setSoftHapticKindEnabled(kindName: String, enabled: Boolean)
    fun setEnableSoftKeyPopup(enabled: Boolean)
    fun setSoftLongPressDelayMs(ms: Int)
    fun setEnableShiftRightSwipeSelect(enabled: Boolean)
    fun setEnableTopBarClipboardSuggestion(enabled: Boolean)
    fun setSoftToolbarOrder(orderIds: List<String>)
    fun moveSoftToolbarItem(id: String, delta: Int)
    fun setSoftToolbarItemVisible(id: String, visible: Boolean)
    fun setSoftToolbarAlign(align: Int)
    fun resetSoftToolbarDefaults()
    fun setEnableLetterLongPress(enabled: Boolean)
    fun setEnableSymbolLongPress(enabled: Boolean)
    fun setEnableLongPressSubLabel(enabled: Boolean)
    fun setSoftLetterLongPressMode(mode: SoftLetterLongPressMode)
    fun setLetterLongPressMapping(letter: Char, value: String)
    fun resetLetterLongPressMappings()
    fun setSoftKeyFlickOutput(keyId: String, output: String?)
    fun resetSoftKeyFlickMap()
    fun setCursorGlideMode(mode: CursorGlideMode)
    fun setCursorGlideTriggerDp(dp: Int)

    fun setSoftKeyboardBottomChinEnabled(enabled: Boolean)
    fun setSoftKeyboardBottomChinEnabled(isLandscape: Boolean, enabled: Boolean)
    fun setSoftKeyboardBottomChinHeightDp(heightDp: Int)
    fun setSoftKeyboardBottomChinHeightDp(isLandscape: Boolean, heightDp: Int)
    fun setSoftBottomChinHorizontalPaddingDp(paddingDp: Int)
    fun setSoftBottomChinHorizontalPaddingDp(isLandscape: Boolean, paddingDp: Int)
    fun setSoftBottomChinRightAction(action: String)
    fun setSoftShowNumberRow(enabled: Boolean)
    fun setSoftShowNumberRow(isLandscape: Boolean, enabled: Boolean)
    fun setSoftPinnedPinyinRow(enabled: Boolean)
    fun setSoftPinnedPinyinRow(isLandscape: Boolean, enabled: Boolean)
    fun setSoftBottomRowOrder(orderIds: List<String>)
    fun setSoftBottomRowOrder(isLandscape: Boolean, orderIds: List<String>)
    fun toggleSoftBottomKeyVisible(keyId: String)
    fun toggleSoftBottomKeyVisible(isLandscape: Boolean, keyId: String)
    fun resetSoftBottomRow()
    fun resetSoftBottomRow(isLandscape: Boolean)

    fun setEnableChineseT9(enabled: Boolean)
    fun setChineseKeyLayout(layout: ChineseKeyLayout)
    fun setChineseKeyLayout(isLandscape: Boolean, layout: ChineseKeyLayout)
    fun cycleChineseKeyLayout(isLandscape: Boolean? = null): ChineseKeyLayout
    fun setCompactLeftSymbolRail(enabled: Boolean)
    fun setCompactLeftSymbolRail(isLandscape: Boolean, enabled: Boolean)
    fun setSoftCapsLockMode(mode: SoftCapsLockMode)
    fun setCnShiftSingleTapCapsLock(enabled: Boolean)
    fun setEnableDynamicKeyHitTarget(enabled: Boolean)
    fun setEnableDynamicKeyHitAutoLearn(enabled: Boolean)
    fun setKeyTouchOffsetJson(json: String)
    fun setKeyTouchOffsetJsonSilent(json: String)
    fun resetKeyTouchOffsets()
    fun setEnableSpatialTouchGuard(enabled: Boolean)
    fun setOnboardingPlaygroundCompleted(completed: Boolean)
    fun setSoftSpacebarGraphic(enabled: Boolean)
    fun setPhoneClipboardPreviewExpanded(enabled: Boolean)
}

internal class AppPrefsLayoutOpsImpl : AppPrefsLayoutOps {

    private val store: AppPrefsCoreStore get() = AppPrefsCoreStore

    override fun setAutoSwitchImeWhenNoHardwareKeyboard(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_AUTO_SWITCH_NO_HW_KB, enabled) },
        { it.copy(autoSwitchImeWhenNoHardwareKeyboard = enabled) }
    )

    override fun setForceSoftKeyboardIgnoreHw(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_FORCE_SOFT_IGNORE_HW, enabled) },
        { it.copy(forceSoftKeyboardIgnoreHw = enabled) }
    )

    override fun setHwSoftKeyboardPolicy(policy: HwSoftKeyboardPolicy) = store.persistAndUpdate(
        { putInt(KEY_HW_SOFT_KB_POLICY, policy.code) },
        { it.copy(hwSoftKeyboardPolicy = policy) }
    )

    override fun setHwCandidateBarScalePercent(percent: Int) {
        val clamped = percent.coerceIn(AppPrefs.MIN_HW_BAR_SCALE_PERCENT, AppPrefs.MAX_HW_BAR_SCALE_PERCENT)
        store.persistAndUpdate(
            { putInt(KEY_HW_BAR_SCALE_PERCENT, clamped) },
            { it.copy(hwCandidateBarScalePercent = clamped) }
        )
    }

    override fun setEnableHwIdleSuggestions(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_ENABLE_HW_IDLE_SUGGESTIONS, enabled) },
        { it.copy(enableHwIdleSuggestions = enabled) }
    )

    override fun setCandidatePositionMode(mode: CandidatePositionMode) = store.persistAndUpdate(
        { putString(KEY_CANDIDATE_POS_MODE, mode.id) },
        { it.copy(candidatePositionMode = mode) }
    )

    override fun setIdlePillCompact(compact: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_IDLE_PILL_COMPACT, compact) },
        { it.copy(idlePillCompact = compact) }
    )

    override fun setIdlePillPosition(edgeMarginPx: Int, yPx: Int, dockedRight: Boolean) = store.persistAndUpdate(
        {
            putInt(KEY_IDLE_PILL_POS_X, edgeMarginPx)
            putInt(KEY_IDLE_PILL_POS_Y, yPx)
            putBoolean(KEY_IDLE_PILL_DOCKED_RIGHT, dockedRight)
        },
        { it.copy(idlePillPosX = edgeMarginPx, idlePillPosY = yPx, idlePillDockedRight = dockedRight) }
    )

    override fun resetIdlePillPosition() = store.persistAndUpdate(
        {
            putInt(KEY_IDLE_PILL_POS_X, Int.MIN_VALUE)
            putInt(KEY_IDLE_PILL_POS_Y, Int.MIN_VALUE)
            putBoolean(KEY_IDLE_PILL_DOCKED_RIGHT, true)
        },
        { it.copy(idlePillPosX = Int.MIN_VALUE, idlePillPosY = Int.MIN_VALUE, idlePillDockedRight = true) }
    )

    override fun setOverlaySize(widthDp: Int, heightDp: Int) {
        val w = widthDp.coerceIn(AppPrefs.MIN_OVERLAY_WIDTH_DP, AppPrefs.MAX_OVERLAY_WIDTH_DP)
        val h = heightDp.coerceIn(AppPrefs.MIN_OVERLAY_HEIGHT_DP, AppPrefs.MAX_OVERLAY_HEIGHT_DP)
        store.persistAndUpdate(
            { putInt(KEY_OVERLAY_WIDTH, w); putInt(KEY_OVERLAY_HEIGHT, h) },
            { it.copy(overlayWidthDp = w, overlayHeightDp = h) }
        )
    }

    override fun setOverlayPosition(xPx: Int, yPx: Int) = store.persistAndUpdate(
        { putInt(KEY_OVERLAY_POS_X, xPx); putInt(KEY_OVERLAY_POS_Y, yPx) },
        { it.copy(overlayPosX = xPx, overlayPosY = yPx) }
    )

    override fun resetOverlayBounds() = store.persistAndUpdate(
        {
            putInt(KEY_OVERLAY_WIDTH, AppPrefs.DEFAULT_OVERLAY_WIDTH_DP)
            putInt(KEY_OVERLAY_HEIGHT, AppPrefs.DEFAULT_OVERLAY_HEIGHT_DP)
            putInt(KEY_OVERLAY_POS_X, Int.MIN_VALUE)
            putInt(KEY_OVERLAY_POS_Y, Int.MIN_VALUE)
        },
        {
            it.copy(
                overlayWidthDp = AppPrefs.DEFAULT_OVERLAY_WIDTH_DP,
                overlayHeightDp = AppPrefs.DEFAULT_OVERLAY_HEIGHT_DP,
                overlayPosX = Int.MIN_VALUE,
                overlayPosY = Int.MIN_VALUE
            )
        }
    )

    override fun setSoftSplitEnabled(isLandscape: Boolean, enabled: Boolean) {
        store.editPrefs { putBoolean(if (isLandscape) KEY_SOFT_KB_SPLIT_LANDSCAPE else KEY_PORTRAIT_SPLIT, enabled) }
        store.updateSoftProfile(isLandscape) { it.copy(splitEnabled = enabled) }
    }

    override fun setSoftNumpadLeft(isLandscape: Boolean, left: Boolean) {
        store.editPrefs { putBoolean(if (isLandscape) KEY_SOFT_KB_NUMPAD_LEFT else KEY_PORTRAIT_NUMPAD_LEFT, left) }
        store.updateSoftProfile(isLandscape) { it.copy(numpadLeft = left) }
    }

    override fun setSoftSplitHalfPercent(isLandscape: Boolean, percent: Int) {
        val clamped = percent.coerceIn(AppPrefs.MIN_SPLIT_HALF_PERCENT, AppPrefs.MAX_SPLIT_HALF_PERCENT)
        store.editPrefs { putInt(if (isLandscape) KEY_SOFT_KB_SPLIT_HALF_PCT else KEY_PORTRAIT_SPLIT_HALF_PCT, clamped) }
        store.updateSoftProfile(isLandscape) { it.copy(splitHalfPercent = clamped) }
    }

    override fun setSoftHeightLevel(isLandscape: Boolean, level: Int) {
        val clamped = level.coerceIn(0, 2)
        store.editPrefs { putInt(if (isLandscape) KEY_SOFT_KB_HEIGHT_LEVEL else KEY_PORTRAIT_HEIGHT_LEVEL, clamped) }
        store.updateSoftProfile(isLandscape) { it.copy(heightLevel = clamped) }
    }

    override fun setSoftFloating(isLandscape: Boolean, floating: Boolean) {
        store.editPrefs { putBoolean(if (isLandscape) KEY_SOFT_KB_FLOATING else KEY_PORTRAIT_FLOATING, floating) }
        store.updateSoftProfile(isLandscape) { it.copy(floating = floating) }
    }

    override fun setSoftFloatingAlign(isLandscape: Boolean, align: Int) {
        val clamped = align.coerceIn(0, 2)
        store.editPrefs { putInt(if (isLandscape) KEY_SOFT_KB_FLOATING_ALIGN else KEY_PORTRAIT_FLOATING_ALIGN, clamped) }
        store.updateSoftProfile(isLandscape) { it.copy(floatingAlign = clamped) }
    }

    override fun setSoftKeyboardSplitLandscape(enabled: Boolean) = setSoftSplitEnabled(true, enabled)
    override fun setSoftKeyboardNumpadLeft(left: Boolean) = setSoftNumpadLeft(true, left)
    override fun setSoftKeyboardSplitHalfPercent(percent: Int) = setSoftSplitHalfPercent(true, percent)
    override fun setSoftKeyboardHeightLevel(level: Int) = setSoftHeightLevel(true, level)
    override fun setSoftKeyboardFloating(floating: Boolean) = setSoftFloating(true, floating)
    override fun setSoftKeyboardFloatingAlign(align: Int) = setSoftFloatingAlign(true, align)

    override fun setSoftFloatingWidthLevel(level: Int) {
        val clamped = level.coerceIn(0, 2)
        store.persistAndUpdate(
            { putInt(KEY_SOFT_FLOATING_WIDTH_LEVEL, clamped) },
            { it.copy(softFloatingWidthLevel = clamped) }
        )
    }

    override fun setSoftFloatingOpacityPercent(percent: Int) {
        val clamped = percent.coerceIn(AppPrefs.MIN_FLOATING_OPACITY_PERCENT, AppPrefs.MAX_FLOATING_OPACITY_PERCENT)
        store.persistAndUpdate(
            { putInt(KEY_SOFT_FLOATING_OPACITY_PCT, clamped) },
            { it.copy(softFloatingOpacityPercent = clamped) }
        )
    }

    override fun setSplitRepeatExtraMidlineKeys(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_SPLIT_REPEAT_EXTRA_MIDLINE, enabled) },
        { it.copy(splitRepeatExtraMidlineKeys = enabled) }
    )

    override fun setSplitVerticalRaiseDp(dp: Int) {
        val clamped = dp.coerceIn(0, 160)
        store.persistAndUpdate(
            { putInt(KEY_SPLIT_VERTICAL_RAISE_DP, clamped) },
            { it.copy(splitVerticalRaiseDp = clamped) }
        )
    }

    override fun setEnableSplitSpaceSelect(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_ENABLE_SPLIT_SPACE_SELECT, enabled) },
        { it.copy(enableSplitSpaceSelect = enabled) }
    )

    override fun setSplitSpaceSelectOnRight(onRight: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_SPLIT_SPACE_SELECT_ON_RIGHT, onRight) },
        { it.copy(splitSpaceSelectOnRight = onRight) }
    )

    override fun setEnableFlickUpSubLabel(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_ENABLE_FLICK_UP_SUB, enabled) },
        { it.copy(enableFlickUpSubLabel = enabled) }
    )

    override fun setEnableCandidateTrackpad(enabled: Boolean) = store.persistAndUpdate(
        {
            putBoolean(KEY_ENABLE_CANDIDATE_TRACKPAD, enabled)
            putBoolean(KEY_LANDSCAPE_ENABLE_CAND_TRACKPAD, enabled)
            putBoolean(KEY_PORTRAIT_ENABLE_CAND_TRACKPAD, enabled)
        },
        {
            it.copy(
                enableCandidateTrackpad = enabled,
                landscapeSoftProfile = it.landscapeSoftProfile.copy(enableCandidateTrackpad = enabled),
                portraitSoftProfile = it.portraitSoftProfile.copy(enableCandidateTrackpad = enabled)
            )
        }
    )

    override fun setEnableCandidateTrackpad(isLandscape: Boolean, enabled: Boolean) {
        val key = if (isLandscape) KEY_LANDSCAPE_ENABLE_CAND_TRACKPAD else KEY_PORTRAIT_ENABLE_CAND_TRACKPAD
        store.persistAndUpdate(
            { putBoolean(key, enabled) },
            {
                if (isLandscape) {
                    it.copy(enableCandidateTrackpad = enabled, landscapeSoftProfile = it.landscapeSoftProfile.copy(enableCandidateTrackpad = enabled))
                } else {
                    it.copy(portraitSoftProfile = it.portraitSoftProfile.copy(enableCandidateTrackpad = enabled))
                }
            }
        )
    }

    override fun setCandidateTrackpadOnLeft(onLeft: Boolean) = store.persistAndUpdate(
        {
            putBoolean(KEY_CANDIDATE_TRACKPAD_ON_LEFT, onLeft)
            putBoolean(KEY_LANDSCAPE_CAND_TRACKPAD_LEFT, onLeft)
            putBoolean(KEY_PORTRAIT_CAND_TRACKPAD_LEFT, onLeft)
        },
        {
            it.copy(
                candidateTrackpadOnLeft = onLeft,
                landscapeSoftProfile = it.landscapeSoftProfile.copy(candidateTrackpadOnLeft = onLeft),
                portraitSoftProfile = it.portraitSoftProfile.copy(candidateTrackpadOnLeft = onLeft)
            )
        }
    )

    override fun setCandidateTrackpadOnLeft(isLandscape: Boolean, onLeft: Boolean) {
        val key = if (isLandscape) KEY_LANDSCAPE_CAND_TRACKPAD_LEFT else KEY_PORTRAIT_CAND_TRACKPAD_LEFT
        store.persistAndUpdate(
            { putBoolean(key, onLeft) },
            {
                if (isLandscape) {
                    it.copy(candidateTrackpadOnLeft = onLeft, landscapeSoftProfile = it.landscapeSoftProfile.copy(candidateTrackpadOnLeft = onLeft))
                } else {
                    it.copy(portraitSoftProfile = it.portraitSoftProfile.copy(candidateTrackpadOnLeft = onLeft))
                }
            }
        )
    }

    override fun setCandidateTrackpadWidthDp(widthDp: Int) {
        val clamped = widthDp.coerceIn(AppPrefs.MIN_CANDIDATE_TRACKPAD_WIDTH_DP, AppPrefs.MAX_CANDIDATE_TRACKPAD_WIDTH_DP)
        store.persistAndUpdate(
            {
                putInt(KEY_CANDIDATE_TRACKPAD_WIDTH_DP, clamped)
                putInt(KEY_LANDSCAPE_CAND_TRACKPAD_W_DP, clamped)
                putInt(KEY_PORTRAIT_CAND_TRACKPAD_W_DP, clamped)
            },
            {
                it.copy(
                    candidateTrackpadWidthDp = clamped,
                    landscapeSoftProfile = it.landscapeSoftProfile.copy(candidateTrackpadWidthDp = clamped),
                    portraitSoftProfile = it.portraitSoftProfile.copy(candidateTrackpadWidthDp = clamped)
                )
            }
        )
    }

    override fun setCandidateTrackpadWidthDp(isLandscape: Boolean, widthDp: Int) {
        val clamped = widthDp.coerceIn(AppPrefs.MIN_CANDIDATE_TRACKPAD_WIDTH_DP, AppPrefs.MAX_CANDIDATE_TRACKPAD_WIDTH_DP)
        val key = if (isLandscape) KEY_LANDSCAPE_CAND_TRACKPAD_W_DP else KEY_PORTRAIT_CAND_TRACKPAD_W_DP
        store.persistAndUpdate(
            { putInt(key, clamped) },
            {
                if (isLandscape) {
                    it.copy(candidateTrackpadWidthDp = clamped, landscapeSoftProfile = it.landscapeSoftProfile.copy(candidateTrackpadWidthDp = clamped))
                } else {
                    it.copy(portraitSoftProfile = it.portraitSoftProfile.copy(candidateTrackpadWidthDp = clamped))
                }
            }
        )
    }

    override fun setEnableSoftHapticFeedback(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_ENABLE_SOFT_HAPTIC, enabled) },
        { it.copy(enableSoftHapticFeedback = enabled) }
    )

    override fun setSoftHapticStrength(strength: SoftHapticStrength) = store.persistAndUpdate(
        { putInt(KEY_SOFT_HAPTIC_STRENGTH, strength.code) },
        { it.copy(softHapticStrength = strength) }
    )

    override fun setSoftHapticCompatChannel(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_SOFT_HAPTIC_COMPAT_CHANNEL, enabled) },
        { it.copy(softHapticCompatChannel = enabled) }
    )

    override fun setDisabledSoftHapticKinds(kinds: Set<String>) = store.persistAndUpdate(
        { putStringSet(KEY_DISABLED_SOFT_HAPTIC_KINDS, kinds) },
        { it.copy(disabledSoftHapticKinds = kinds) }
    )

    override fun setSoftHapticKindEnabled(kindName: String, enabled: Boolean) {
        val cur = store.current().disabledSoftHapticKinds
        val updated = if (enabled) cur - kindName else cur + kindName
        store.persistAndUpdate(
            { putStringSet(KEY_DISABLED_SOFT_HAPTIC_KINDS, updated) },
            { it.copy(disabledSoftHapticKinds = updated) }
        )
    }

    override fun setEnableSoftKeyPopup(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_ENABLE_SOFT_KEY_POPUP, enabled) },
        { it.copy(enableSoftKeyPopup = enabled) }
    )

    override fun setSoftLongPressDelayMs(ms: Int) {
        val clamped = ms.coerceIn(AppPrefs.MIN_SOFT_LONG_PRESS_DELAY_MS, AppPrefs.MAX_SOFT_LONG_PRESS_DELAY_MS)
        store.persistAndUpdate(
            { putInt(KEY_SOFT_LONG_PRESS_DELAY_MS, clamped) },
            { it.copy(softLongPressDelayMs = clamped) }
        )
    }

    override fun setEnableShiftRightSwipeSelect(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_ENABLE_SHIFT_RIGHT_SWIPE_SELECT, enabled) },
        { it.copy(enableShiftRightSwipeSelect = enabled) }
    )

    override fun setEnableTopBarClipboardSuggestion(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_ENABLE_TOPBAR_CLIP_SUGGESTION, enabled) },
        { it.copy(enableTopBarClipboardSuggestion = enabled) }
    )

    override fun setSoftToolbarOrder(orderIds: List<String>) {
        val norm = SoftToolbarItem.normalizeOrder(orderIds)
        store.persistAndUpdate(
            { putString(KEY_SOFT_TOOLBAR_ORDER, norm.joinToString(",")) },
            { it.copy(softToolbarOrder = norm) }
        )
    }

    override fun moveSoftToolbarItem(id: String, delta: Int) {
        val list = store.current().softToolbarOrder.toMutableList()
        val idx = list.indexOf(id)
        if (idx < 0) return
        val target = (idx + delta).coerceIn(0, list.lastIndex)
        if (target == idx) return
        val item = list.removeAt(idx)
        list.add(target, item)
        setSoftToolbarOrder(list)
    }

    override fun setSoftToolbarItemVisible(id: String, visible: Boolean) {
        val cur = store.current().softToolbarHidden
        val updated = if (visible) cur - id else cur + id
        store.persistAndUpdate(
            { putStringSet(KEY_SOFT_TOOLBAR_HIDDEN, updated) },
            { it.copy(softToolbarHidden = updated) }
        )
    }

    override fun setSoftToolbarAlign(align: Int) {
        val clamped = align.coerceIn(0, 3)
        store.persistAndUpdate(
            { putInt(KEY_SOFT_TOOLBAR_ALIGN, clamped) },
            { it.copy(softToolbarAlign = clamped) }
        )
    }

    override fun resetSoftToolbarDefaults() = store.persistAndUpdate(
        {
            putString(KEY_SOFT_TOOLBAR_ORDER, SoftToolbarItem.defaultOrderIds.joinToString(","))
            putStringSet(KEY_SOFT_TOOLBAR_HIDDEN, emptySet())
            putInt(KEY_SOFT_TOOLBAR_ALIGN, 0)
        },
        { it.copy(softToolbarOrder = SoftToolbarItem.defaultOrderIds, softToolbarHidden = emptySet(), softToolbarAlign = 0) }
    )

    override fun setEnableLetterLongPress(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_LETTER_LONG_PRESS, enabled) },
        { it.copy(enableLetterLongPress = enabled) }
    )

    override fun setEnableSymbolLongPress(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_SYMBOL_LONG_PRESS, enabled) },
        { it.copy(enableSymbolLongPress = enabled) }
    )

    override fun setEnableLongPressSubLabel(enabled: Boolean) {
        val nextMode = if (enabled) SoftLetterLongPressMode.SUB_SYMBOL else SoftLetterLongPressMode.OFF
        store.persistAndUpdate(
            {
                putBoolean(KEY_ENABLE_LONG_PRESS_SUB, enabled)
                putInt(KEY_SOFT_LETTER_LONG_PRESS_MODE, nextMode.code)
            },
            { it.copy(enableLongPressSubLabel = enabled, softLetterLongPressMode = nextMode) }
        )
    }

    override fun setSoftLetterLongPressMode(mode: SoftLetterLongPressMode) {
        val legacySub = mode == SoftLetterLongPressMode.SUB_SYMBOL
        store.persistAndUpdate(
            {
                putInt(KEY_SOFT_LETTER_LONG_PRESS_MODE, mode.code)
                putBoolean(KEY_ENABLE_LONG_PRESS_SUB, legacySub)
            },
            { it.copy(softLetterLongPressMode = mode, enableLongPressSubLabel = legacySub) }
        )
    }

    override fun setLetterLongPressMapping(letter: Char, value: String) {
        val key = letter.uppercaseChar()
        if (key !in 'A'..'Z') return
        val trimmed = value.trim()
        val updated = LinkedHashMap(store.current().letterLongPressMap)
        if (trimmed.isEmpty()) updated.remove(key) else updated[key] = trimmed
        store.persistAndUpdate(
            { putString(KEY_LETTER_LONG_PRESS_MAP, AppPrefsSerialization.serializeLetterLongPressMap(updated)) },
            { it.copy(letterLongPressMap = updated) }
        )
    }

    override fun resetLetterLongPressMappings() {
        val defaults = LinkedHashMap(AppPrefs.DEFAULT_LETTER_LONG_PRESS_MAP)
        store.persistAndUpdate(
            { putString(KEY_LETTER_LONG_PRESS_MAP, AppPrefsSerialization.serializeLetterLongPressMap(defaults)) },
            { it.copy(letterLongPressMap = defaults) }
        )
    }

    override fun setSoftKeyFlickOutput(keyId: String, output: String?) {
        val normKey = keyId.trim().lowercase()
        if (normKey.isEmpty()) return
        val updated = LinkedHashMap(store.current().softKeyFlickMap)
        if (output == null) updated.remove(normKey) else updated[normKey] = output.take(24)
        store.persistAndUpdate(
            { putString(KEY_SOFT_KEY_FLICK_MAP, AppPrefsSerialization.serializeStringMap(updated)) },
            { it.copy(softKeyFlickMap = updated) }
        )
    }

    override fun resetSoftKeyFlickMap() = store.persistAndUpdate(
        { putString(KEY_SOFT_KEY_FLICK_MAP, "{}") },
        { it.copy(softKeyFlickMap = emptyMap()) }
    )

    override fun setCursorGlideMode(mode: CursorGlideMode) = store.persistAndUpdate(
        { putInt(KEY_CURSOR_GLIDE_MODE, mode.code) },
        { it.copy(cursorGlideMode = mode) }
    )

    override fun setCursorGlideTriggerDp(dp: Int) {
        val clamped = dp.coerceIn(AppPrefs.MIN_CURSOR_GLIDE_TRIGGER_DP, AppPrefs.MAX_CURSOR_GLIDE_TRIGGER_DP)
        store.persistAndUpdate(
            { putInt(KEY_CURSOR_GLIDE_TRIGGER_DP, clamped) },
            { it.copy(cursorGlideTriggerDp = clamped) }
        )
    }

    override fun setSoftKeyboardBottomChinEnabled(enabled: Boolean) = store.persistAndUpdate(
        {
            putBoolean(KEY_SOFT_BOTTOM_CHIN_ENABLED, enabled)
            putBoolean(KEY_LANDSCAPE_BOTTOM_CHIN_ENABLED, enabled)
            putBoolean(KEY_PORTRAIT_BOTTOM_CHIN_ENABLED, enabled)
        },
        {
            it.copy(
                softKeyboardBottomChinEnabled = enabled,
                landscapeSoftProfile = it.landscapeSoftProfile.copy(bottomChinEnabled = enabled),
                portraitSoftProfile = it.portraitSoftProfile.copy(bottomChinEnabled = enabled)
            )
        }
    )

    override fun setSoftKeyboardBottomChinEnabled(isLandscape: Boolean, enabled: Boolean) {
        val key = if (isLandscape) KEY_LANDSCAPE_BOTTOM_CHIN_ENABLED else KEY_PORTRAIT_BOTTOM_CHIN_ENABLED
        store.persistAndUpdate(
            { putBoolean(key, enabled) },
            {
                if (isLandscape) {
                    it.copy(softKeyboardBottomChinEnabled = enabled, landscapeSoftProfile = it.landscapeSoftProfile.copy(bottomChinEnabled = enabled))
                } else {
                    it.copy(portraitSoftProfile = it.portraitSoftProfile.copy(bottomChinEnabled = enabled))
                }
            }
        )
    }

    override fun setSoftKeyboardBottomChinHeightDp(heightDp: Int) {
        val clamped = heightDp.coerceIn(AppPrefs.MIN_BOTTOM_CHIN_HEIGHT_DP, AppPrefs.MAX_BOTTOM_CHIN_HEIGHT_DP)
        store.persistAndUpdate(
            {
                putInt(KEY_SOFT_BOTTOM_CHIN_HEIGHT_DP, clamped)
                putInt(KEY_LANDSCAPE_BOTTOM_CHIN_HEIGHT_DP, clamped)
                putInt(KEY_PORTRAIT_BOTTOM_CHIN_HEIGHT_DP, clamped)
            },
            {
                it.copy(
                    softKeyboardBottomChinHeightDp = clamped,
                    landscapeSoftProfile = it.landscapeSoftProfile.copy(bottomChinHeightDp = clamped),
                    portraitSoftProfile = it.portraitSoftProfile.copy(bottomChinHeightDp = clamped)
                )
            }
        )
    }

    override fun setSoftKeyboardBottomChinHeightDp(isLandscape: Boolean, heightDp: Int) {
        val clamped = heightDp.coerceIn(AppPrefs.MIN_BOTTOM_CHIN_HEIGHT_DP, AppPrefs.MAX_BOTTOM_CHIN_HEIGHT_DP)
        val key = if (isLandscape) KEY_LANDSCAPE_BOTTOM_CHIN_HEIGHT_DP else KEY_PORTRAIT_BOTTOM_CHIN_HEIGHT_DP
        store.persistAndUpdate(
            { putInt(key, clamped) },
            {
                if (isLandscape) {
                    it.copy(softKeyboardBottomChinHeightDp = clamped, landscapeSoftProfile = it.landscapeSoftProfile.copy(bottomChinHeightDp = clamped))
                } else {
                    it.copy(portraitSoftProfile = it.portraitSoftProfile.copy(bottomChinHeightDp = clamped))
                }
            }
        )
    }

    override fun setSoftBottomChinHorizontalPaddingDp(paddingDp: Int) {
        val clamped = paddingDp.coerceIn(AppPrefs.MIN_BOTTOM_CHIN_HORIZ_PADDING_DP, AppPrefs.MAX_BOTTOM_CHIN_HORIZ_PADDING_DP)
        store.persistAndUpdate(
            {
                putInt(KEY_SOFT_BOTTOM_CHIN_HORIZ_PADDING_DP, clamped)
                putInt(KEY_LANDSCAPE_BOTTOM_CHIN_HORIZ_PAD_DP, clamped)
                putInt(KEY_PORTRAIT_BOTTOM_CHIN_HORIZ_PAD_DP, clamped)
            },
            {
                it.copy(
                    softBottomChinHorizontalPaddingDp = clamped,
                    landscapeSoftProfile = it.landscapeSoftProfile.copy(bottomChinHorizontalPaddingDp = clamped),
                    portraitSoftProfile = it.portraitSoftProfile.copy(bottomChinHorizontalPaddingDp = clamped)
                )
            }
        )
    }

    override fun setSoftBottomChinHorizontalPaddingDp(isLandscape: Boolean, paddingDp: Int) {
        val clamped = paddingDp.coerceIn(AppPrefs.MIN_BOTTOM_CHIN_HORIZ_PADDING_DP, AppPrefs.MAX_BOTTOM_CHIN_HORIZ_PADDING_DP)
        val key = if (isLandscape) KEY_LANDSCAPE_BOTTOM_CHIN_HORIZ_PAD_DP else KEY_PORTRAIT_BOTTOM_CHIN_HORIZ_PAD_DP
        store.persistAndUpdate(
            { putInt(key, clamped) },
            {
                if (isLandscape) {
                    it.copy(softBottomChinHorizontalPaddingDp = clamped, landscapeSoftProfile = it.landscapeSoftProfile.copy(bottomChinHorizontalPaddingDp = clamped))
                } else {
                    it.copy(portraitSoftProfile = it.portraitSoftProfile.copy(bottomChinHorizontalPaddingDp = clamped))
                }
            }
        )
    }

    override fun setSoftBottomChinRightAction(action: String) {
        val safe = action.takeIf { it in AppPrefs.VALID_CHIN_ACTIONS } ?: AppPrefs.CHIN_ACTION_CLIPBOARD
        store.persistAndUpdate(
            { putString(KEY_SOFT_BOTTOM_CHIN_RIGHT_ACTION, safe) },
            { it.copy(softBottomChinRightAction = safe) }
        )
    }

    override fun setSoftShowNumberRow(enabled: Boolean) = store.persistAndUpdate(
        {
            putBoolean(KEY_SOFT_SHOW_NUMBER_ROW, enabled)
            putBoolean(KEY_LANDSCAPE_SHOW_NUMBER_ROW, enabled)
            putBoolean(KEY_PORTRAIT_SHOW_NUMBER_ROW, enabled)
        },
        {
            it.copy(
                softShowNumberRow = enabled,
                landscapeSoftProfile = it.landscapeSoftProfile.copy(showNumberRow = enabled),
                portraitSoftProfile = it.portraitSoftProfile.copy(showNumberRow = enabled)
            )
        }
    )

    override fun setSoftShowNumberRow(isLandscape: Boolean, enabled: Boolean) {
        val key = if (isLandscape) KEY_LANDSCAPE_SHOW_NUMBER_ROW else KEY_PORTRAIT_SHOW_NUMBER_ROW
        store.persistAndUpdate(
            { putBoolean(key, enabled) },
            {
                if (isLandscape) {
                    it.copy(softShowNumberRow = enabled, landscapeSoftProfile = it.landscapeSoftProfile.copy(showNumberRow = enabled))
                } else {
                    it.copy(portraitSoftProfile = it.portraitSoftProfile.copy(showNumberRow = enabled))
                }
            }
        )
    }

    override fun setSoftPinnedPinyinRow(enabled: Boolean) = store.persistAndUpdate(
        {
            putBoolean(KEY_SOFT_PINNED_PINYIN_ROW, enabled)
            putBoolean(KEY_LANDSCAPE_PINNED_PINYIN_ROW, enabled)
            putBoolean(KEY_PORTRAIT_PINNED_PINYIN_ROW, enabled)
        },
        {
            it.copy(
                softPinnedPinyinRow = enabled,
                landscapeSoftProfile = it.landscapeSoftProfile.copy(pinnedPinyinRow = enabled),
                portraitSoftProfile = it.portraitSoftProfile.copy(pinnedPinyinRow = enabled)
            )
        }
    )

    override fun setSoftPinnedPinyinRow(isLandscape: Boolean, enabled: Boolean) {
        val key = if (isLandscape) KEY_LANDSCAPE_PINNED_PINYIN_ROW else KEY_PORTRAIT_PINNED_PINYIN_ROW
        store.persistAndUpdate(
            { putBoolean(key, enabled) },
            {
                if (isLandscape) {
                    it.copy(softPinnedPinyinRow = enabled, landscapeSoftProfile = it.landscapeSoftProfile.copy(pinnedPinyinRow = enabled))
                } else {
                    it.copy(portraitSoftProfile = it.portraitSoftProfile.copy(pinnedPinyinRow = enabled))
                }
            }
        )
    }

    override fun setSoftBottomRowOrder(orderIds: List<String>) {
        val normalized = SoftBottomKey.normalizeOrder(orderIds)
        val joined = normalized.joinToString(",")
        store.persistAndUpdate(
            {
                putString(KEY_SOFT_BOTTOM_ROW_ORDER, joined)
                putString(KEY_LANDSCAPE_BOTTOM_ROW_ORDER, joined)
                putString(KEY_PORTRAIT_BOTTOM_ROW_ORDER, joined)
            },
            {
                it.copy(
                    softBottomRowOrder = normalized,
                    landscapeSoftProfile = it.landscapeSoftProfile.copy(bottomRowOrder = normalized),
                    portraitSoftProfile = it.portraitSoftProfile.copy(bottomRowOrder = normalized)
                )
            }
        )
    }

    override fun setSoftBottomRowOrder(isLandscape: Boolean, orderIds: List<String>) {
        val normalized = SoftBottomKey.normalizeOrder(orderIds)
        val key = if (isLandscape) KEY_LANDSCAPE_BOTTOM_ROW_ORDER else KEY_PORTRAIT_BOTTOM_ROW_ORDER
        store.persistAndUpdate(
            { putString(key, normalized.joinToString(",")) },
            {
                if (isLandscape) {
                    it.copy(softBottomRowOrder = normalized, landscapeSoftProfile = it.landscapeSoftProfile.copy(bottomRowOrder = normalized))
                } else {
                    it.copy(portraitSoftProfile = it.portraitSoftProfile.copy(bottomRowOrder = normalized))
                }
            }
        )
    }

    override fun toggleSoftBottomKeyVisible(keyId: String) {
        val spec = SoftBottomKey.fromId(keyId) ?: return
        if (!spec.canHide) return
        val cur = store.current().softBottomRowHidden
        val next = if (keyId in cur) cur - keyId else cur + keyId
        store.persistAndUpdate(
            {
                putStringSet(KEY_SOFT_BOTTOM_ROW_HIDDEN, next)
                putStringSet(KEY_LANDSCAPE_BOTTOM_ROW_HIDDEN, next)
                putStringSet(KEY_PORTRAIT_BOTTOM_ROW_HIDDEN, next)
            },
            {
                it.copy(
                    softBottomRowHidden = next,
                    landscapeSoftProfile = it.landscapeSoftProfile.copy(bottomRowHidden = next),
                    portraitSoftProfile = it.portraitSoftProfile.copy(bottomRowHidden = next)
                )
            }
        )
    }

    override fun toggleSoftBottomKeyVisible(isLandscape: Boolean, keyId: String) {
        val spec = SoftBottomKey.fromId(keyId) ?: return
        if (!spec.canHide) return
        val cur = store.current().effectiveBottomRowHidden(isLandscape)
        val next = if (keyId in cur) cur - keyId else cur + keyId
        val key = if (isLandscape) KEY_LANDSCAPE_BOTTOM_ROW_HIDDEN else KEY_PORTRAIT_BOTTOM_ROW_HIDDEN
        store.persistAndUpdate(
            { putStringSet(key, next) },
            {
                if (isLandscape) {
                    it.copy(softBottomRowHidden = next, landscapeSoftProfile = it.landscapeSoftProfile.copy(bottomRowHidden = next))
                } else {
                    it.copy(portraitSoftProfile = it.portraitSoftProfile.copy(bottomRowHidden = next))
                }
            }
        )
    }

    override fun resetSoftBottomRow() {
        val defOrder = SoftBottomKey.defaultOrderIds
        val joined = defOrder.joinToString(",")
        store.persistAndUpdate(
            {
                putString(KEY_SOFT_BOTTOM_ROW_ORDER, joined)
                putString(KEY_LANDSCAPE_BOTTOM_ROW_ORDER, joined)
                putString(KEY_PORTRAIT_BOTTOM_ROW_ORDER, joined)
                putStringSet(KEY_SOFT_BOTTOM_ROW_HIDDEN, emptySet())
                putStringSet(KEY_LANDSCAPE_BOTTOM_ROW_HIDDEN, emptySet())
                putStringSet(KEY_PORTRAIT_BOTTOM_ROW_HIDDEN, emptySet())
            },
            {
                it.copy(
                    softBottomRowOrder = defOrder,
                    softBottomRowHidden = emptySet(),
                    landscapeSoftProfile = it.landscapeSoftProfile.copy(bottomRowOrder = defOrder, bottomRowHidden = emptySet()),
                    portraitSoftProfile = it.portraitSoftProfile.copy(bottomRowOrder = defOrder, bottomRowHidden = emptySet())
                )
            }
        )
    }

    override fun resetSoftBottomRow(isLandscape: Boolean) {
        val defOrder = SoftBottomKey.defaultOrderIds
        val orderKey = if (isLandscape) KEY_LANDSCAPE_BOTTOM_ROW_ORDER else KEY_PORTRAIT_BOTTOM_ROW_ORDER
        val hiddenKey = if (isLandscape) KEY_LANDSCAPE_BOTTOM_ROW_HIDDEN else KEY_PORTRAIT_BOTTOM_ROW_HIDDEN
        store.persistAndUpdate(
            { putString(orderKey, defOrder.joinToString(",")); putStringSet(hiddenKey, emptySet()) },
            {
                if (isLandscape) {
                    it.copy(softBottomRowOrder = defOrder, softBottomRowHidden = emptySet(), landscapeSoftProfile = it.landscapeSoftProfile.copy(bottomRowOrder = defOrder, bottomRowHidden = emptySet()))
                } else {
                    it.copy(portraitSoftProfile = it.portraitSoftProfile.copy(bottomRowOrder = defOrder, bottomRowHidden = emptySet()))
                }
            }
        )
    }

    override fun setEnableChineseT9(enabled: Boolean) =
        setChineseKeyLayout(if (enabled) ChineseKeyLayout.T9_9 else ChineseKeyLayout.QWERTY_26)

    override fun setChineseKeyLayout(layout: ChineseKeyLayout) {
        val isT9 = layout == ChineseKeyLayout.T9_9
        store.persistAndUpdate(
            {
                putString(KEY_CHINESE_KEY_LAYOUT, layout.id)
                putString(KEY_LANDSCAPE_CHINESE_LAYOUT, layout.id)
                putString(KEY_PORTRAIT_CHINESE_LAYOUT, layout.id)
                putBoolean(KEY_ENABLE_CHINESE_T9, isT9)
            },
            {
                it.copy(
                    chineseKeyLayout = layout,
                    enableChineseT9 = isT9,
                    landscapeSoftProfile = it.landscapeSoftProfile.copy(chineseKeyLayout = layout),
                    portraitSoftProfile = it.portraitSoftProfile.copy(chineseKeyLayout = layout)
                )
            }
        )
    }

    override fun setChineseKeyLayout(isLandscape: Boolean, layout: ChineseKeyLayout) {
        val isT9 = layout == ChineseKeyLayout.T9_9
        val key = if (isLandscape) KEY_LANDSCAPE_CHINESE_LAYOUT else KEY_PORTRAIT_CHINESE_LAYOUT
        store.persistAndUpdate(
            {
                putString(key, layout.id)
                putString(KEY_CHINESE_KEY_LAYOUT, layout.id)
                putBoolean(KEY_ENABLE_CHINESE_T9, isT9)
            },
            { cur ->
                val nextLand = if (isLandscape) cur.landscapeSoftProfile.copy(chineseKeyLayout = layout) else cur.landscapeSoftProfile
                val nextPort = if (!isLandscape) cur.portraitSoftProfile.copy(chineseKeyLayout = layout) else cur.portraitSoftProfile
                cur.copy(chineseKeyLayout = layout, enableChineseT9 = isT9, landscapeSoftProfile = nextLand, portraitSoftProfile = nextPort)
            }
        )
    }

    override fun cycleChineseKeyLayout(isLandscape: Boolean?): ChineseKeyLayout {
        val order = ChineseKeyLayout.entries
        val cur = if (isLandscape != null) store.current().effectiveChineseKeyLayout(isLandscape) else store.current().effectiveChineseKeyLayout()
        val next = order[(order.indexOf(cur) + 1) % order.size]
        if (isLandscape != null) setChineseKeyLayout(isLandscape, next) else setChineseKeyLayout(next)
        return next
    }

    override fun setCompactLeftSymbolRail(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_COMPACT_LEFT_SYMBOL_RAIL, enabled) },
        { it.copy(compactLeftSymbolRail = enabled) }
    )

    override fun setCompactLeftSymbolRail(isLandscape: Boolean, enabled: Boolean) {
        val key = if (isLandscape) KEY_LANDSCAPE_COMPACT_RAIL else KEY_PORTRAIT_COMPACT_RAIL
        store.persistAndUpdate(
            { putBoolean(key, enabled) },
            { cur ->
                val nextLand = if (isLandscape) cur.landscapeSoftProfile.copy(compactLeftSymbolRail = enabled) else cur.landscapeSoftProfile
                val nextPort = if (!isLandscape) cur.portraitSoftProfile.copy(compactLeftSymbolRail = enabled) else cur.portraitSoftProfile
                cur.copy(compactLeftSymbolRail = nextLand.compactLeftSymbolRail, landscapeSoftProfile = nextLand, portraitSoftProfile = nextPort)
            }
        )
    }

    override fun setSoftCapsLockMode(mode: SoftCapsLockMode) = store.persistAndUpdate(
        { putInt(KEY_SOFT_CAPS_LOCK_MODE, mode.code) },
        { it.copy(softCapsLockMode = mode) }
    )

    override fun setCnShiftSingleTapCapsLock(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_CN_SHIFT_SINGLE_TAP_CAPS, enabled) },
        { it.copy(cnShiftSingleTapCapsLock = enabled) }
    )

    override fun setEnableDynamicKeyHitTarget(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_ENABLE_DYNAMIC_KEY_HIT, enabled) },
        { it.copy(enableDynamicKeyHitTarget = enabled) }
    )

    override fun setEnableDynamicKeyHitAutoLearn(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_ENABLE_DYNAMIC_KEY_AUTOLEARN, enabled) },
        { it.copy(enableDynamicKeyHitAutoLearn = enabled) }
    )

    override fun setKeyTouchOffsetJson(json: String) = store.persistAndUpdate(
        { putString(KEY_TOUCH_OFFSET_JSON, json) },
        { it.copy(keyTouchOffsetJson = json) }
    )

    override fun setKeyTouchOffsetJsonSilent(json: String) = store.editPrefs { putString(KEY_TOUCH_OFFSET_JSON, json) }

    override fun resetKeyTouchOffsets() = setKeyTouchOffsetJson("{}")

    override fun setEnableSpatialTouchGuard(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_ENABLE_SPATIAL_TOUCH_GUARD, enabled) },
        { it.copy(enableSpatialTouchGuard = enabled) }
    )

    override fun setOnboardingPlaygroundCompleted(completed: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_ONBOARDING_PLAYGROUND_DONE, completed) },
        { it.copy(onboardingPlaygroundCompleted = completed) }
    )

    override fun setSoftSpacebarGraphic(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_SOFT_SPACEBAR_GRAPHIC, enabled) },
        { it.copy(softSpacebarGraphic = enabled) }
    )

    override fun setPhoneClipboardPreviewExpanded(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_PHONE_CLIP_PREVIEW_EXPANDED, enabled) },
        { it.copy(phoneClipboardPreviewExpanded = enabled) }
    )
}
