package com.padkeyext.data.prefs

interface AppPrefsInteractionOps {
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

internal class AppPrefsInteractionOpsImpl(
    private val storeProvider: () -> AppPrefsCoreStore
) : AppPrefsInteractionOps {

    private val store: AppPrefsCoreStore get() = storeProvider()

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
