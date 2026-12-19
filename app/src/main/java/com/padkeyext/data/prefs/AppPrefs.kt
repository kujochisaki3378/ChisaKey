package com.padkeyext.data.prefs

import android.content.Context
import android.content.SharedPreferences
import com.padkeyext.data.pinyin.ShuangpinScheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

object AppPrefs {

    const val DEFAULT_OVERLAY_WIDTH_DP = 660
    const val DEFAULT_OVERLAY_HEIGHT_DP = 260
    const val MIN_OVERLAY_WIDTH_DP = 460
    const val MAX_OVERLAY_WIDTH_DP = 920
    const val MIN_OVERLAY_HEIGHT_DP = 200
    const val MAX_OVERLAY_HEIGHT_DP = 520
    const val DEFAULT_SPLIT_HALF_PERCENT = 33
    const val MIN_SPLIT_HALF_PERCENT = 26
    const val MAX_SPLIT_HALF_PERCENT = 44
    const val DEFAULT_SYMBOL_SIDEBAR_WIDTH_DP = 96
    const val MIN_SYMBOL_SIDEBAR_WIDTH_DP = 68
    const val MAX_SYMBOL_SIDEBAR_WIDTH_DP = 140
    const val DEFAULT_SYMBOL_TRACKPAD_WIDTH_DP = 176
    const val MIN_SYMBOL_TRACKPAD_WIDTH_DP = 110
    const val MAX_SYMBOL_TRACKPAD_WIDTH_DP = 260
    const val DEFAULT_CANDIDATE_TRACKPAD_WIDTH_DP = 168
    const val MIN_CANDIDATE_TRACKPAD_WIDTH_DP = 104
    const val MAX_CANDIDATE_TRACKPAD_WIDTH_DP = 260
    const val MIN_FLOATING_OPACITY_PERCENT = 75
    const val MAX_FLOATING_OPACITY_PERCENT = 100
    const val DEFAULT_BOTTOM_CHIN_HEIGHT_DP = 40
    const val MIN_BOTTOM_CHIN_HEIGHT_DP = 28
    const val MAX_BOTTOM_CHIN_HEIGHT_DP = 56
    const val DEFAULT_BOTTOM_CHIN_HORIZ_PADDING_DP = 56
    const val MIN_BOTTOM_CHIN_HORIZ_PADDING_DP = 8
    const val MAX_BOTTOM_CHIN_HORIZ_PADDING_DP = 96
    const val DEFAULT_CURSOR_GLIDE_TRIGGER_DP = 42
    const val MIN_CURSOR_GLIDE_TRIGGER_DP = 28
    const val MAX_CURSOR_GLIDE_TRIGGER_DP = 64
    const val DEFAULT_HW_BAR_SCALE_PERCENT = 100
    const val MIN_HW_BAR_SCALE_PERCENT = 80
    const val MAX_HW_BAR_SCALE_PERCENT = 150
    const val MIN_SOFT_LONG_PRESS_DELAY_MS = 200
    const val MAX_SOFT_LONG_PRESS_DELAY_MS = 600
    const val DEFAULT_SOFT_LONG_PRESS_DELAY_MS = 320
    const val CHIN_ACTION_CLIPBOARD = "clipboard"
    const val CHIN_ACTION_EMOJI = "emoji"
    const val CHIN_ACTION_SYMBOL = "symbol"
    const val CHIN_ACTION_EDIT = "edit"
    const val CHIN_ACTION_NONE = "none"
    val VALID_CHIN_ACTIONS = setOf(CHIN_ACTION_CLIPBOARD, CHIN_ACTION_EMOJI, CHIN_ACTION_SYMBOL, CHIN_ACTION_EDIT, CHIN_ACTION_NONE)
    val DEFAULT_SYMBOL_CATEGORY_ORDER: List<Int> = (0..11).toList()

    fun normalizeSymbolCategoryOrder(raw: List<Int>?): List<Int> {
        if (raw.isNullOrEmpty()) return DEFAULT_SYMBOL_CATEGORY_ORDER
        val valid = raw.filter { it in DEFAULT_SYMBOL_CATEGORY_ORDER }.distinct()
        val missing = DEFAULT_SYMBOL_CATEGORY_ORDER.filterNot { it in valid }
        return valid + missing
    }

    fun normalizeSymbolGroupOrder(
        rawOrder: List<String>?,
        legacyIntOrder: List<Int> = DEFAULT_SYMBOL_CATEGORY_ORDER,
        customPrefixes: List<String> = emptyList()
    ): List<String> {
        val defaultBuiltIns = DEFAULT_SYMBOL_CATEGORY_ORDER.map { com.padkeyext.data.symbol.SymbolGroupKey.builtIn(it) }
        val activeCustomKeys = customPrefixes
            .map { com.padkeyext.data.symbol.SymbolGroupKey.custom(it) }
            .filter { com.padkeyext.data.symbol.SymbolGroupKey.customPrefixOf(it) != null }
            .distinct()
        val activeCustomSet = activeCustomKeys.toHashSet()
        val builtInSet = defaultBuiltIns.toHashSet()

        val seeded = if (!rawOrder.isNullOrEmpty()) {
            rawOrder.map { it.trim() }.filter { it.isNotEmpty() }
        } else {
            normalizeSymbolCategoryOrder(legacyIntOrder).map { com.padkeyext.data.symbol.SymbolGroupKey.builtIn(it) }
        }

        val result = ArrayList<String>(defaultBuiltIns.size + activeCustomKeys.size)
        val seen = HashSet<String>()
        for (key in seeded) {
            if ((key in builtInSet || key in activeCustomSet) && seen.add(key)) {
                result.add(key)
            }
        }
        for (key in defaultBuiltIns) {
            if (seen.add(key)) result.add(key)
        }
        val missingCustoms = activeCustomKeys.filter { it !in seen }
        if (missingCustoms.isNotEmpty()) {
            val legacyCustomTabKey = com.padkeyext.data.symbol.SymbolGroupKey.builtIn(
                com.padkeyext.data.symbol.SymbolRepository.CAT_CUSTOM
            )
            val insertIdx = result.indexOf(legacyCustomTabKey)
            if (insertIdx >= 0) {
                result.addAll(insertIdx, missingCustoms)
            } else {
                result.addAll(missingCustoms)
            }
        }
        return result
    }

    /** Pair-id groups sharing one master fuzzy toggle (settings-s1 fine-grained fuzzy gating). */
    private val FUZZY_RETROFLEX_PAIR_IDS = setOf("z_zh", "c_ch", "s_sh")
    private val FUZZY_NASAL_PAIR_IDS = setOf("an_ang", "en_eng", "in_ing")
    private val FUZZY_INITIAL_PAIR_IDS = setOf("n_l", "f_h", "r_l")

    val DEFAULT_LANDSCAPE_PROFILE = SoftKeyboardOrientationProfile(
        splitEnabled = true,
        splitHalfPercent = DEFAULT_SPLIT_HALF_PERCENT,
        heightLevel = 1,
        numpadLeft = false,
        floating = false,
        floatingAlign = 2,
        symbolTrackpadReleaseToCommit = true,
        symbolTrackpadOnLeft = false,
        symbolSidebarWidthDp = DEFAULT_SYMBOL_SIDEBAR_WIDTH_DP,
        symbolTrackpadWidthDp = DEFAULT_SYMBOL_TRACKPAD_WIDTH_DP,
        chineseKeyLayout = ChineseKeyLayout.QWERTY_26,
        compactLeftSymbolRail = true
    )

    val DEFAULT_PORTRAIT_PROFILE = SoftKeyboardOrientationProfile(
        splitEnabled = false,
        splitHalfPercent = 40,
        heightLevel = 1,
        numpadLeft = false,
        floating = false,
        floatingAlign = 2,
        symbolTrackpadReleaseToCommit = true,
        symbolTrackpadOnLeft = false,
        symbolSidebarWidthDp = 82,
        symbolTrackpadWidthDp = 148,
        chineseKeyLayout = ChineseKeyLayout.QWERTY_26,
        compactLeftSymbolRail = false
    )

    val DEFAULT_LETTER_LONG_PRESS_MAP: Map<Char, String> = linkedMapOf(
        'A' to "α",
        'B' to "β",
        'D' to "Δ",
        'P' to "π",
        'O' to "°",
        'C' to "℃",
        'R' to "→",
        'L' to "←",
        'U' to "↑",
        'J' to "↓"
    )

    val DEFAULT_IGNORED_PACKAGES = setOf(
        "com.x8bit.bitwarden",
        "com.agilebits.onepassword",
        "keepass2android.keepass2android",
        "com.lastpass.lpandroid",
        "com.dashlane"
    )

    val QUICK_TOGGLE_APPS: List<Pair<String, String>> = listOf(
        "com.limelight" to "Moonlight 串流",
        "com.termux" to "Termux 终端",
        "tv.parsec.client" to "Parsec 串流",
        "com.valvesoftware.steamlink" to "Steam Link",
        "com.x8bit.bitwarden" to "Bitwarden",
        "com.agilebits.onepassword" to "1Password"
    )

    @Volatile
    private var prefs: SharedPreferences? = null

    private val _settings = MutableStateFlow(PadKeySettings())
    val settings: StateFlow<PadKeySettings> = _settings.asStateFlow()

    private val _softKeyboardSettings = MutableStateFlow(_settings.value.toSoftKeyboardSlice())

    /**
     * Keyboard-only settings slice. Collected by the soft keyboard composable so that writes to
     * fields the keyboard never reads (e.g. learned touch offsets) cannot recompose it.
     */
    val softKeyboardSettings: StateFlow<SoftKeyboardSettingsSlice> = _softKeyboardSettings.asStateFlow()

    private val _overlayPanelSettings = MutableStateFlow(_settings.value.toOverlayPanelSlice())

    /** Overlay-panel-only settings slice. */
    val overlayPanelSettings: StateFlow<OverlayPanelSettingsSlice> = _overlayPanelSettings.asStateFlow()

    private val _candidateBarSettings = MutableStateFlow(_settings.value.toCandidateBarSlice())

    /** Candidate-bar / idle-pill / idle-drawer settings slice. */
    val candidateBarSettings: StateFlow<CandidateBarSettingsSlice> = _candidateBarSettings.asStateFlow()

    private val _keyTouchOffsetJson = MutableStateFlow(_settings.value.keyTouchOffsetJson)

    /** Learned touch-offset JSON only, so offset auto-learning stays out of the main settings flow. */
    val keyTouchOffsetJsonFlow: StateFlow<String> = _keyTouchOffsetJson.asStateFlow()

    /**
     * Rebuilds the derived slices from [next]. Assigning on a MutableStateFlow is a no-op when the
     * value is equal, so slices that did not change never emit; they can never go stale either.
     */
    private fun syncDerivedSlices(next: PadKeySettings) {
        _softKeyboardSettings.value = next.toSoftKeyboardSlice()
        _overlayPanelSettings.value = next.toOverlayPanelSlice()
        _candidateBarSettings.value = next.toCandidateBarSlice()
        _keyTouchOffsetJson.value = next.keyTouchOffsetJson
    }

    /**
     * The single write path for settings state: atomically applies [transform] with the same
     * compare-and-set retry semantics as [MutableStateFlow.update], then refreshes the derived
     * slices. Every setter must go through here so consumers of the slices never observe stale data.
     */
    private inline fun updateSettings(transform: (PadKeySettings) -> PadKeySettings) {
        _settings.update(transform)
        syncDerivedSlices(_settings.value)
    }

    fun init(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs != null) return
            val sp = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            prefs = sp
            val loaded = AppPrefsStorage.readSettings(sp)
            updateSettings { loaded }
        }
    }

    fun setClipboardHotkey(hotkey: TriggerHotkey) {
        prefs?.edit()?.putString(KEY_CLIPBOARD_HOTKEY, hotkey.id)?.apply()
        updateSettings { it.copy(clipboardHotkey = hotkey) }
    }

    fun setSymbolHotkey(hotkey: TriggerHotkey) {
        prefs?.edit()?.putString(KEY_SYMBOL_HOTKEY, hotkey.id)?.apply()
        updateSettings { it.copy(symbolHotkey = hotkey) }
    }

    fun setIgnoreSensitiveClips(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_IGNORE_SENSITIVE, enabled)?.apply()
        updateSettings { it.copy(ignoreSensitiveClips = enabled) }
    }

    fun setEnableSymbolLongPress(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_SYMBOL_LONG_PRESS, enabled)?.apply()
        updateSettings { it.copy(enableSymbolLongPress = enabled) }
    }

    fun setEnableLetterLongPress(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_LETTER_LONG_PRESS, enabled)?.apply()
        updateSettings { it.copy(enableLetterLongPress = enabled) }
    }

    fun setChinesePunctuation(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_CHINESE_PUNCT, enabled)?.apply()
        updateSettings { it.copy(chinesePunctuation = enabled) }
    }

    fun setFuzzyRetroflex(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_FUZZY_RETROFLEX, enabled)?.apply()
        updateSettings { it.copy(fuzzyRetroflex = enabled) }
    }

    fun setFuzzyNasal(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_FUZZY_NASAL, enabled)?.apply()
        updateSettings { it.copy(fuzzyNasal = enabled) }
    }

    fun setFuzzyInitialNLFR(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_FUZZY_NLFR, enabled)?.apply()
        updateSettings { it.copy(fuzzyInitialNLFR = enabled) }
    }

    fun setFuzzyDisabledPairs(pairs: Set<String>) {
        prefs?.edit()?.putStringSet(KEY_FUZZY_DISABLED_PAIRS, pairs)?.apply()
        updateSettings { it.copy(fuzzyDisabledPairs = pairs) }
    }

    /**
     * Enables/disables one fuzzy pair. Enabling also forces the pair's parent master toggle on
     * (retroflex / nasal / initial n-l-f-h-r) so the pair can actually take effect; disabling only
     * records the pair in [PadKeySettings.fuzzyDisabledPairs] and leaves the group toggle alone.
     */
    fun setFuzzyPairEnabled(pairId: String, enabled: Boolean) {
        val cur = _settings.value
        val updatedPairs = if (enabled) cur.fuzzyDisabledPairs - pairId else cur.fuzzyDisabledPairs + pairId
        val forceRetroflex = enabled && pairId in FUZZY_RETROFLEX_PAIR_IDS
        val forceNasal = enabled && pairId in FUZZY_NASAL_PAIR_IDS
        val forceInitial = enabled && pairId in FUZZY_INITIAL_PAIR_IDS
        prefs?.edit()
            ?.putStringSet(KEY_FUZZY_DISABLED_PAIRS, updatedPairs)
            ?.putBoolean(KEY_FUZZY_RETROFLEX, cur.fuzzyRetroflex || forceRetroflex)
            ?.putBoolean(KEY_FUZZY_NASAL, cur.fuzzyNasal || forceNasal)
            ?.putBoolean(KEY_FUZZY_NLFR, cur.fuzzyInitialNLFR || forceInitial)
            ?.apply()
        updateSettings {
            it.copy(
                fuzzyDisabledPairs = updatedPairs,
                fuzzyRetroflex = it.fuzzyRetroflex || forceRetroflex,
                fuzzyNasal = it.fuzzyNasal || forceNasal,
                fuzzyInitialNLFR = it.fuzzyInitialNLFR || forceInitial
            )
        }
    }

    fun setEnableCloudPinyin(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_CLOUD_PINYIN, enabled)?.apply()
        updateSettings { it.copy(enableCloudPinyin = enabled) }
    }

    fun setEnableEnglishPrediction(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENGLISH_PREDICTION, enabled)?.apply()
        updateSettings { it.copy(enableEnglishPrediction = enabled) }
    }

    fun setEnableEnglishAutoSpace(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENGLISH_AUTO_SPACE, enabled)?.apply()
        updateSettings { it.copy(enableEnglishAutoSpace = enabled) }
    }

    fun setEnableEnglishAutoCorrect(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENGLISH_AUTO_CORRECT, enabled)?.apply()
        updateSettings { it.copy(enableEnglishAutoCorrect = enabled) }
    }

    fun setEnableEnglishAutoCap(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENGLISH_AUTO_CAP, enabled)?.apply()
        updateSettings { it.copy(enableEnglishAutoCap = enabled) }
    }

    fun setEnableEnglishDoubleSpacePeriod(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENGLISH_DOUBLE_SPACE_PERIOD, enabled)?.apply()
        updateSettings { it.copy(enableEnglishDoubleSpacePeriod = enabled) }
    }

    fun setSymbolCategoryOrder(order: List<Int>) {
        val norm = normalizeSymbolCategoryOrder(order)
        prefs?.edit()?.putString(KEY_SYMBOL_CATEGORY_ORDER, norm.joinToString(","))?.apply()
        updateSettings { it.copy(symbolCategoryOrder = norm) }
    }

    fun moveSymbolCategory(catId: Int, delta: Int) {
        val list = _settings.value.symbolCategoryOrder.toMutableList()
        val idx = list.indexOf(catId)
        if (idx < 0) return
        val target = (idx + delta).coerceIn(0, list.lastIndex)
        if (target == idx) return
        val item = list.removeAt(idx)
        list.add(target, item)
        setSymbolCategoryOrder(list)
    }

    fun resetSymbolCategoryOrder() {
        setSymbolCategoryOrder(DEFAULT_SYMBOL_CATEGORY_ORDER)
    }

    fun setSymbolGroupOrder(order: List<String>) {
        val cleaned = order.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val builtInInts = normalizeSymbolCategoryOrder(
            cleaned.mapNotNull { com.padkeyext.data.symbol.SymbolGroupKey.builtInIdOf(it) }
        )
        prefs?.edit()
            ?.putString(KEY_SYMBOL_GROUP_ORDER, cleaned.joinToString(","))
            ?.putString(KEY_SYMBOL_CATEGORY_ORDER, builtInInts.joinToString(","))
            ?.apply()
        updateSettings {
            it.copy(
                symbolGroupOrder = cleaned,
                symbolCategoryOrder = builtInInts
            )
        }
    }

    fun resetSymbolGroupOrder() {
        prefs?.edit()
            ?.remove(KEY_SYMBOL_GROUP_ORDER)
            ?.putString(KEY_SYMBOL_CATEGORY_ORDER, DEFAULT_SYMBOL_CATEGORY_ORDER.joinToString(","))
            ?.apply()
        updateSettings {
            it.copy(
                symbolGroupOrder = emptyList(),
                symbolCategoryOrder = DEFAULT_SYMBOL_CATEGORY_ORDER
            )
        }
    }

    fun setSymbolGroupVisible(groupKey: String, visible: Boolean) {
        val freqKey = com.padkeyext.data.symbol.SymbolGroupKey.builtIn(
            com.padkeyext.data.symbol.SymbolRepository.CAT_FREQUENT
        )
        if (groupKey == freqKey && !visible) return
        val cur = _settings.value.hiddenSymbolGroups
        val next = if (visible) cur - groupKey else cur + groupKey
        if (next == cur) return
        prefs?.edit()?.putStringSet(KEY_HIDDEN_SYMBOL_GROUPS, next)?.apply()
        updateSettings { it.copy(hiddenSymbolGroups = next) }
    }

    fun toggleSymbolGroupVisible(groupKey: String) {
        val isHidden = groupKey in _settings.value.hiddenSymbolGroups
        setSymbolGroupVisible(groupKey, visible = isHidden)
    }

    fun setEnablePinyinEmoji(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_PINYIN_EMOJI, enabled)?.apply()
        updateSettings { it.copy(enablePinyinEmoji = enabled) }
    }

    fun setEnablePinyinTypoCorrection(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_PINYIN_TYPO_CORRECTION, enabled)?.apply()
        updateSettings { it.copy(enablePinyinTypoCorrection = enabled) }
    }

    fun setEnableSingleCharLearning(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_SINGLE_CHAR_LEARNING, enabled)?.apply()
        updateSettings { it.copy(enableSingleCharLearning = enabled) }
    }

    fun setAutoSwitchImeWhenNoHardwareKeyboard(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_AUTO_SWITCH_NO_HW_KB, enabled)?.apply()
        updateSettings { it.copy(autoSwitchImeWhenNoHardwareKeyboard = enabled) }
    }

    private fun updateSoftProfile(
        isLandscape: Boolean,
        transform: (SoftKeyboardOrientationProfile) -> SoftKeyboardOrientationProfile
    ): SoftKeyboardOrientationProfile {
        val current = _settings.value
        val updated = transform(current.softProfile(isLandscape))
        updateSettings {
            if (isLandscape) {
                current.copy(landscapeSoftProfile = updated)
            } else {
                current.copy(portraitSoftProfile = updated)
            }
        }
        return updated
    }

    fun setSoftSplitEnabled(isLandscape: Boolean, enabled: Boolean) {
        prefs?.edit()?.putBoolean(if (isLandscape) KEY_SOFT_KB_SPLIT_LANDSCAPE else KEY_PORTRAIT_SPLIT, enabled)?.apply()
        updateSoftProfile(isLandscape) { it.copy(splitEnabled = enabled) }
    }

    fun setSoftNumpadLeft(isLandscape: Boolean, left: Boolean) {
        prefs?.edit()?.putBoolean(if (isLandscape) KEY_SOFT_KB_NUMPAD_LEFT else KEY_PORTRAIT_NUMPAD_LEFT, left)?.apply()
        updateSoftProfile(isLandscape) { it.copy(numpadLeft = left) }
    }

    fun setSoftSplitHalfPercent(isLandscape: Boolean, percent: Int) {
        val clamped = percent.coerceIn(MIN_SPLIT_HALF_PERCENT, MAX_SPLIT_HALF_PERCENT)
        prefs?.edit()?.putInt(if (isLandscape) KEY_SOFT_KB_SPLIT_HALF_PCT else KEY_PORTRAIT_SPLIT_HALF_PCT, clamped)?.apply()
        updateSoftProfile(isLandscape) { it.copy(splitHalfPercent = clamped) }
    }

    fun setSoftHeightLevel(isLandscape: Boolean, level: Int) {
        val clamped = level.coerceIn(0, 2)
        prefs?.edit()?.putInt(if (isLandscape) KEY_SOFT_KB_HEIGHT_LEVEL else KEY_PORTRAIT_HEIGHT_LEVEL, clamped)?.apply()
        updateSoftProfile(isLandscape) { it.copy(heightLevel = clamped) }
    }

    fun setSoftFloating(isLandscape: Boolean, floating: Boolean) {
        prefs?.edit()?.putBoolean(if (isLandscape) KEY_SOFT_KB_FLOATING else KEY_PORTRAIT_FLOATING, floating)?.apply()
        updateSoftProfile(isLandscape) { it.copy(floating = floating) }
    }

    fun setSoftFloatingAlign(isLandscape: Boolean, align: Int) {
        val clamped = align.coerceIn(0, 2)
        prefs?.edit()?.putInt(if (isLandscape) KEY_SOFT_KB_FLOATING_ALIGN else KEY_PORTRAIT_FLOATING_ALIGN, clamped)?.apply()
        updateSoftProfile(isLandscape) { it.copy(floatingAlign = clamped) }
    }

    fun setSoftKeyboardSplitLandscape(enabled: Boolean) = setSoftSplitEnabled(true, enabled)
    fun setSoftKeyboardNumpadLeft(left: Boolean) = setSoftNumpadLeft(true, left)
    fun setSoftKeyboardSplitHalfPercent(percent: Int) = setSoftSplitHalfPercent(true, percent)
    fun setSoftKeyboardHeightLevel(level: Int) = setSoftHeightLevel(true, level)
    fun setSoftKeyboardFloating(floating: Boolean) = setSoftFloating(true, floating)
    fun setSoftKeyboardFloatingAlign(align: Int) = setSoftFloatingAlign(true, align)

    fun setEnableFlickUpSubLabel(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_FLICK_UP_SUB, enabled)?.apply()
        updateSettings { it.copy(enableFlickUpSubLabel = enabled) }
    }

    fun setEnableSmartDigitPunct(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_SMART_DIGIT_PUNCT, enabled)?.apply()
        updateSettings { it.copy(enableSmartDigitPunct = enabled) }
    }

    fun setEnableAutoPairBrackets(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_AUTO_PAIR, enabled)?.apply()
        updateSettings { it.copy(enableAutoPairBrackets = enabled) }
    }

    fun setEnableAutoSpaceCjkLatin(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_AUTO_SPACE_CJK_LATIN, enabled)?.apply()
        updateSettings { it.copy(enableAutoSpaceCjkLatin = enabled) }
    }

    fun setEnableAutoSpaceMathOperators(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_AUTO_SPACE_MATH_OPS, enabled)?.apply()
        updateSettings { it.copy(enableAutoSpaceMathOperators = enabled) }
    }

    fun setEnableCandidateTrackpad(enabled: Boolean) {
        prefs?.edit()
            ?.putBoolean(KEY_ENABLE_CANDIDATE_TRACKPAD, enabled)
            ?.putBoolean(KEY_LANDSCAPE_ENABLE_CAND_TRACKPAD, enabled)
            ?.putBoolean(KEY_PORTRAIT_ENABLE_CAND_TRACKPAD, enabled)
            ?.apply()
        updateSettings {
            it.copy(
                enableCandidateTrackpad = enabled,
                landscapeSoftProfile = it.landscapeSoftProfile.copy(enableCandidateTrackpad = enabled),
                portraitSoftProfile = it.portraitSoftProfile.copy(enableCandidateTrackpad = enabled)
            )
        }
    }

    fun setEnableCandidateTrackpad(isLandscape: Boolean, enabled: Boolean) {
        val key = if (isLandscape) KEY_LANDSCAPE_ENABLE_CAND_TRACKPAD else KEY_PORTRAIT_ENABLE_CAND_TRACKPAD
        prefs?.edit()?.putBoolean(key, enabled)?.apply()
        updateSettings {
            if (isLandscape) {
                it.copy(
                    enableCandidateTrackpad = enabled,
                    landscapeSoftProfile = it.landscapeSoftProfile.copy(enableCandidateTrackpad = enabled)
                )
            } else {
                it.copy(portraitSoftProfile = it.portraitSoftProfile.copy(enableCandidateTrackpad = enabled))
            }
        }
    }

    fun setCandidateTrackpadOnLeft(onLeft: Boolean) {
        prefs?.edit()
            ?.putBoolean(KEY_CANDIDATE_TRACKPAD_ON_LEFT, onLeft)
            ?.putBoolean(KEY_LANDSCAPE_CAND_TRACKPAD_LEFT, onLeft)
            ?.putBoolean(KEY_PORTRAIT_CAND_TRACKPAD_LEFT, onLeft)
            ?.apply()
        updateSettings {
            it.copy(
                candidateTrackpadOnLeft = onLeft,
                landscapeSoftProfile = it.landscapeSoftProfile.copy(candidateTrackpadOnLeft = onLeft),
                portraitSoftProfile = it.portraitSoftProfile.copy(candidateTrackpadOnLeft = onLeft)
            )
        }
    }

    fun setCandidateTrackpadOnLeft(isLandscape: Boolean, onLeft: Boolean) {
        val key = if (isLandscape) KEY_LANDSCAPE_CAND_TRACKPAD_LEFT else KEY_PORTRAIT_CAND_TRACKPAD_LEFT
        prefs?.edit()?.putBoolean(key, onLeft)?.apply()
        updateSettings {
            if (isLandscape) {
                it.copy(
                    candidateTrackpadOnLeft = onLeft,
                    landscapeSoftProfile = it.landscapeSoftProfile.copy(candidateTrackpadOnLeft = onLeft)
                )
            } else {
                it.copy(portraitSoftProfile = it.portraitSoftProfile.copy(candidateTrackpadOnLeft = onLeft))
            }
        }
    }

    fun setCandidateTrackpadWidthDp(widthDp: Int) {
        val clamped = widthDp.coerceIn(MIN_CANDIDATE_TRACKPAD_WIDTH_DP, MAX_CANDIDATE_TRACKPAD_WIDTH_DP)
        prefs?.edit()
            ?.putInt(KEY_CANDIDATE_TRACKPAD_WIDTH_DP, clamped)
            ?.putInt(KEY_LANDSCAPE_CAND_TRACKPAD_W_DP, clamped)
            ?.putInt(KEY_PORTRAIT_CAND_TRACKPAD_W_DP, clamped)
            ?.apply()
        updateSettings {
            it.copy(
                candidateTrackpadWidthDp = clamped,
                landscapeSoftProfile = it.landscapeSoftProfile.copy(candidateTrackpadWidthDp = clamped),
                portraitSoftProfile = it.portraitSoftProfile.copy(candidateTrackpadWidthDp = clamped)
            )
        }
    }

    fun setCandidateTrackpadWidthDp(isLandscape: Boolean, widthDp: Int) {
        val clamped = widthDp.coerceIn(MIN_CANDIDATE_TRACKPAD_WIDTH_DP, MAX_CANDIDATE_TRACKPAD_WIDTH_DP)
        val key = if (isLandscape) KEY_LANDSCAPE_CAND_TRACKPAD_W_DP else KEY_PORTRAIT_CAND_TRACKPAD_W_DP
        prefs?.edit()?.putInt(key, clamped)?.apply()
        updateSettings {
            if (isLandscape) {
                it.copy(
                    candidateTrackpadWidthDp = clamped,
                    landscapeSoftProfile = it.landscapeSoftProfile.copy(candidateTrackpadWidthDp = clamped)
                )
            } else {
                it.copy(portraitSoftProfile = it.portraitSoftProfile.copy(candidateTrackpadWidthDp = clamped))
            }
        }
    }

    fun setEnableSoftHapticFeedback(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_SOFT_HAPTIC, enabled)?.apply()
        updateSettings { it.copy(enableSoftHapticFeedback = enabled) }
    }

    fun setEnableSoftKeyPopup(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_SOFT_KEY_POPUP, enabled)?.apply()
        updateSettings { it.copy(enableSoftKeyPopup = enabled) }
    }

    fun setSoftFloatingWidthLevel(level: Int) {
        val clamped = level.coerceIn(0, 2)
        prefs?.edit()?.putInt(KEY_SOFT_FLOATING_WIDTH_LEVEL, clamped)?.apply()
        updateSettings { it.copy(softFloatingWidthLevel = clamped) }
    }

    fun setSoftFloatingOpacityPercent(percent: Int) {
        val clamped = percent.coerceIn(MIN_FLOATING_OPACITY_PERCENT, MAX_FLOATING_OPACITY_PERCENT)
        prefs?.edit()?.putInt(KEY_SOFT_FLOATING_OPACITY_PCT, clamped)?.apply()
        updateSettings { it.copy(softFloatingOpacityPercent = clamped) }
    }

    fun setEnableMixedCnEnInput(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_MIXED_CN_EN, enabled)?.apply()
        updateSettings { it.copy(enableMixedCnEnInput = enabled) }
    }

    fun setSoftToolbarOrder(orderIds: List<String>) {
        val norm = SoftToolbarItem.normalizeOrder(orderIds)
        prefs?.edit()?.putString(KEY_SOFT_TOOLBAR_ORDER, norm.joinToString(","))?.apply()
        updateSettings { it.copy(softToolbarOrder = norm) }
    }

    fun moveSoftToolbarItem(id: String, delta: Int) {
        val list = _settings.value.softToolbarOrder.toMutableList()
        val idx = list.indexOf(id)
        if (idx < 0) return
        val target = (idx + delta).coerceIn(0, list.lastIndex)
        if (target == idx) return
        val item = list.removeAt(idx)
        list.add(target, item)
        setSoftToolbarOrder(list)
    }

    fun setSoftToolbarItemVisible(id: String, visible: Boolean) {
        val cur = _settings.value.softToolbarHidden
        val updated = if (visible) cur - id else cur + id
        prefs?.edit()?.putStringSet(KEY_SOFT_TOOLBAR_HIDDEN, updated)?.apply()
        updateSettings { it.copy(softToolbarHidden = updated) }
    }

    fun setSoftToolbarAlign(align: Int) {
        val clamped = align.coerceIn(0, 3)
        prefs?.edit()?.putInt(KEY_SOFT_TOOLBAR_ALIGN, clamped)?.apply()
        updateSettings { it.copy(softToolbarAlign = clamped) }
    }

    fun resetSoftToolbarDefaults() {
        prefs?.edit()
            ?.putString(KEY_SOFT_TOOLBAR_ORDER, SoftToolbarItem.defaultOrderIds.joinToString(","))
            ?.putStringSet(KEY_SOFT_TOOLBAR_HIDDEN, emptySet())
            ?.putInt(KEY_SOFT_TOOLBAR_ALIGN, 0)
            ?.apply()
        updateSettings {
            it.copy(
                softToolbarOrder = SoftToolbarItem.defaultOrderIds,
                softToolbarHidden = emptySet(),
                softToolbarAlign = 0
            )
        }
    }

    fun setEnableShiftRightSwipeSelect(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_SHIFT_RIGHT_SWIPE_SELECT, enabled)?.apply()
        updateSettings { it.copy(enableShiftRightSwipeSelect = enabled) }
    }

    fun setEnableSplitSpaceSelect(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_SPLIT_SPACE_SELECT, enabled)?.apply()
        updateSettings { it.copy(enableSplitSpaceSelect = enabled) }
    }

    fun setSplitSpaceSelectOnRight(onRight: Boolean) {
        prefs?.edit()?.putBoolean(KEY_SPLIT_SPACE_SELECT_ON_RIGHT, onRight)?.apply()
        updateSettings { it.copy(splitSpaceSelectOnRight = onRight) }
    }

    fun setEnableTopBarClipboardSuggestion(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_TOPBAR_CLIP_SUGGESTION, enabled)?.apply()
        updateSettings { it.copy(enableTopBarClipboardSuggestion = enabled) }
    }

    fun setLetterLongPressMapping(letter: Char, value: String) {
        val key = letter.uppercaseChar()
        if (key !in 'A'..'Z') return
        val trimmed = value.trim()
        val updated = LinkedHashMap(_settings.value.letterLongPressMap)
        if (trimmed.isEmpty()) {
            updated.remove(key)
        } else {
            updated[key] = trimmed
        }
        prefs?.edit()?.putString(KEY_LETTER_LONG_PRESS_MAP, serializeLetterLongPressMap(updated))?.apply()
        updateSettings { it.copy(letterLongPressMap = updated) }
    }

    fun resetLetterLongPressMappings() {
        val defaults = LinkedHashMap(DEFAULT_LETTER_LONG_PRESS_MAP)
        prefs?.edit()?.putString(KEY_LETTER_LONG_PRESS_MAP, serializeLetterLongPressMap(defaults))?.apply()
        updateSettings { it.copy(letterLongPressMap = defaults) }
    }

    private fun serializeLetterLongPressMap(map: Map<Char, String>): String =
        AppPrefsSerialization.serializeLetterLongPressMap(map)

    private fun parseLetterLongPressJson(raw: String?): Map<Char, String> =
        AppPrefsSerialization.parseLetterLongPressJson(raw)

    fun setKeyboardThemePreset(
        themeId: String,
        bgColor: Int = _settings.value.kbThemeBgColor,
        keyColor: Int = _settings.value.kbThemeKeyColor,
        fnColor: Int = _settings.value.kbThemeFnColor,
        accentColor: Int = _settings.value.kbThemeAccentColor,
        textColor: Int = _settings.value.kbThemeTextColor
    ) {
        prefs?.edit()
            ?.putString(KEY_KB_THEME_ID, themeId)
            ?.putInt(KEY_KB_THEME_BG, bgColor)
            ?.putInt(KEY_KB_THEME_KEY, keyColor)
            ?.putInt(KEY_KB_THEME_FN, fnColor)
            ?.putInt(KEY_KB_THEME_ACCENT, accentColor)
            ?.putInt(KEY_KB_THEME_TEXT, textColor)
            ?.apply()
        updateSettings {
            it.copy(
                kbThemeId = themeId,
                kbThemeBgColor = bgColor,
                kbThemeKeyColor = keyColor,
                kbThemeFnColor = fnColor,
                kbThemeAccentColor = accentColor,
                kbThemeTextColor = textColor
            )
        }
    }

    fun setKeyboardKeyCornerDp(cornerDp: Int) {
        val clamped = cornerDp.coerceIn(4, 14)
        prefs?.edit()?.putInt(KEY_KB_KEY_CORNER_DP, clamped)?.apply()
        updateSettings { it.copy(kbKeyCornerDp = clamped) }
    }

    fun setLauncherIconStyle(style: String) {
        val normalized = if (style == "pink") "pink" else "dark"
        prefs?.edit()?.putString(KEY_LAUNCHER_ICON_STYLE, normalized)?.apply()
        updateSettings { it.copy(launcherIconStyle = normalized) }
    }

    fun setSymbolTrackpadReleaseToCommit(isLandscape: Boolean, releaseToCommit: Boolean) {
        prefs?.edit()?.putBoolean(
            if (isLandscape) KEY_SYMBOL_TRACKPAD_RELEASE_COMMIT else KEY_PORTRAIT_SYM_RELEASE_COMMIT,
            releaseToCommit
        )?.apply()
        updateSoftProfile(isLandscape) { it.copy(symbolTrackpadReleaseToCommit = releaseToCommit) }
    }

    fun setSymbolTrackpadOnLeft(isLandscape: Boolean, onLeft: Boolean) {
        prefs?.edit()?.putBoolean(
            if (isLandscape) KEY_SYMBOL_TRACKPAD_ON_LEFT else KEY_PORTRAIT_SYM_ON_LEFT,
            onLeft
        )?.apply()
        updateSoftProfile(isLandscape) { it.copy(symbolTrackpadOnLeft = onLeft) }
    }

    fun setSymbolSidebarWidthDp(isLandscape: Boolean, widthDp: Int) {
        val clamped = widthDp.coerceIn(MIN_SYMBOL_SIDEBAR_WIDTH_DP, MAX_SYMBOL_SIDEBAR_WIDTH_DP)
        prefs?.edit()?.putInt(
            if (isLandscape) KEY_SYMBOL_SIDEBAR_WIDTH_DP else KEY_PORTRAIT_SYM_SIDEBAR_W,
            clamped
        )?.apply()
        updateSoftProfile(isLandscape) { it.copy(symbolSidebarWidthDp = clamped) }
    }

    fun setSymbolTrackpadWidthDp(isLandscape: Boolean, widthDp: Int) {
        val clamped = widthDp.coerceIn(MIN_SYMBOL_TRACKPAD_WIDTH_DP, MAX_SYMBOL_TRACKPAD_WIDTH_DP)
        prefs?.edit()?.putInt(
            if (isLandscape) KEY_SYMBOL_TRACKPAD_WIDTH_DP else KEY_PORTRAIT_SYM_TRACKPAD_W,
            clamped
        )?.apply()
        updateSoftProfile(isLandscape) { it.copy(symbolTrackpadWidthDp = clamped) }
    }

    fun setSymbolTrackpadReleaseToCommit(releaseToCommit: Boolean) = setSymbolTrackpadReleaseToCommit(true, releaseToCommit)
    fun setSymbolTrackpadOnLeft(onLeft: Boolean) = setSymbolTrackpadOnLeft(true, onLeft)
    fun setSymbolSidebarWidthDp(widthDp: Int) = setSymbolSidebarWidthDp(true, widthDp)
    fun setSymbolTrackpadWidthDp(widthDp: Int) = setSymbolTrackpadWidthDp(true, widthDp)

    fun setLastHotwordSyncTime(timestamp: Long) {
        prefs?.edit()?.putLong(KEY_HOTWORD_SYNC_TIME, timestamp)?.apply()
        updateSettings { it.copy(lastHotwordSyncTime = timestamp) }
    }

    fun setOverlaySize(widthDp: Int, heightDp: Int) {
        val w = widthDp.coerceIn(MIN_OVERLAY_WIDTH_DP, MAX_OVERLAY_WIDTH_DP)
        val h = heightDp.coerceIn(MIN_OVERLAY_HEIGHT_DP, MAX_OVERLAY_HEIGHT_DP)
        prefs?.edit()?.putInt(KEY_OVERLAY_WIDTH, w)?.putInt(KEY_OVERLAY_HEIGHT, h)?.apply()
        updateSettings { it.copy(overlayWidthDp = w, overlayHeightDp = h) }
    }

    fun setOverlayPosition(xPx: Int, yPx: Int) {
        prefs?.edit()?.putInt(KEY_OVERLAY_POS_X, xPx)?.putInt(KEY_OVERLAY_POS_Y, yPx)?.apply()
        updateSettings { it.copy(overlayPosX = xPx, overlayPosY = yPx) }
    }

    fun resetOverlayBounds() {
        prefs?.edit()
            ?.putInt(KEY_OVERLAY_WIDTH, DEFAULT_OVERLAY_WIDTH_DP)
            ?.putInt(KEY_OVERLAY_HEIGHT, DEFAULT_OVERLAY_HEIGHT_DP)
            ?.putInt(KEY_OVERLAY_POS_X, Int.MIN_VALUE)
            ?.putInt(KEY_OVERLAY_POS_Y, Int.MIN_VALUE)
            ?.apply()
        updateSettings {
            it.copy(
                overlayWidthDp = DEFAULT_OVERLAY_WIDTH_DP,
                overlayHeightDp = DEFAULT_OVERLAY_HEIGHT_DP,
                overlayPosX = Int.MIN_VALUE,
                overlayPosY = Int.MIN_VALUE
            )
        }
    }

    fun setCandidatePositionMode(mode: CandidatePositionMode) {
        prefs?.edit()?.putString(KEY_CANDIDATE_POS_MODE, mode.id)?.apply()
        updateSettings { it.copy(candidatePositionMode = mode) }
    }

    fun setIdlePillCompact(compact: Boolean) {
        prefs?.edit()?.putBoolean(KEY_IDLE_PILL_COMPACT, compact)?.apply()
        updateSettings { it.copy(idlePillCompact = compact) }
    }

    fun setIdlePillPosition(edgeMarginPx: Int, yPx: Int, dockedRight: Boolean = _settings.value.idlePillDockedRight) {
        prefs?.edit()
            ?.putInt(KEY_IDLE_PILL_POS_X, edgeMarginPx)
            ?.putInt(KEY_IDLE_PILL_POS_Y, yPx)
            ?.putBoolean(KEY_IDLE_PILL_DOCKED_RIGHT, dockedRight)
            ?.apply()
        updateSettings {
            it.copy(
                idlePillPosX = edgeMarginPx,
                idlePillPosY = yPx,
                idlePillDockedRight = dockedRight
            )
        }
    }

    fun resetIdlePillPosition() {
        prefs?.edit()
            ?.putInt(KEY_IDLE_PILL_POS_X, Int.MIN_VALUE)
            ?.putInt(KEY_IDLE_PILL_POS_Y, Int.MIN_VALUE)
            ?.putBoolean(KEY_IDLE_PILL_DOCKED_RIGHT, true)
            ?.apply()
        updateSettings {
            it.copy(
                idlePillPosX = Int.MIN_VALUE,
                idlePillPosY = Int.MIN_VALUE,
                idlePillDockedRight = true
            )
        }
    }

    fun toggleIgnoredPackage(packageName: String) {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return
        val current = _settings.value.ignoredPackages
        val updated = if (pkg in current) current - pkg else current + pkg
        prefs?.edit()?.putStringSet(KEY_IGNORED_PACKAGES, updated)?.apply()
        updateSettings { it.copy(ignoredPackages = updated) }
    }

    fun addIgnoredPackage(packageName: String) {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return
        val updated = _settings.value.ignoredPackages + pkg
        prefs?.edit()?.putStringSet(KEY_IGNORED_PACKAGES, updated)?.apply()
        updateSettings { it.copy(ignoredPackages = updated) }
    }

    private fun profileToJson(p: SoftKeyboardOrientationProfile): JSONObject =
        AppPrefsSerialization.profileToJson(p)

    private fun profileFromJson(
        obj: JSONObject?,
        fallback: SoftKeyboardOrientationProfile
    ): SoftKeyboardOrientationProfile = AppPrefsSerialization.profileFromJson(obj, fallback)

    /**
     * Accepts an imported learned-touch-offset payload only when it is non-blank and actually
     * decodable by DynamicKeyHitModel.parseOffsets; "{}" (explicit reset) is valid too.
     * Anything else keeps the current value unchanged.
     */
    private fun sanitizeImportedTouchOffsetJson(raw: String?, fallback: String): String =
        AppPrefsSerialization.sanitizeImportedTouchOffsetJson(raw, fallback)

    fun exportSettingsJson(
        s: PadKeySettings = _settings.value,
        selection: BackupExportSelection = BackupExportSelection()
    ): JSONObject {
        val obj = AppPrefsSerialization.exportSettingsJson(s, selection)
        // settings-s1: appended here (not inside AppPrefsSerialization) so every export path that
        // goes through AppPrefs (full backup + direct settings dump) carries these fields.
        if (selection.includeInputPrefs) {
            obj.put("fuzzyDisabledPairs", JSONArray(s.fuzzyDisabledPairs.sorted()))
            obj.put("enablePinyinTypoCorrection", s.enablePinyinTypoCorrection)
            obj.put("enableSingleCharLearning", s.enableSingleCharLearning)
            obj.put("disabledSoftHapticKinds", JSONArray(s.disabledSoftHapticKinds.sorted()))
            obj.put("enableEnglishAutoSpace", s.enableEnglishAutoSpace)
            obj.put("enableEnglishAutoCorrect", s.enableEnglishAutoCorrect)
            obj.put("enableEnglishAutoCap", s.enableEnglishAutoCap)
            obj.put("enableEnglishDoubleSpacePeriod", s.enableEnglishDoubleSpacePeriod)
        }
        if (selection.includeSoftLayout) {
            obj.put("softLongPressDelayMs", s.softLongPressDelayMs)
        }
        if (selection.includeKaomojiAndSymbols) {
            obj.put("symbolCategoryOrder", JSONArray(s.symbolCategoryOrder))
            obj.put("symbolGroupOrder", JSONArray(s.symbolGroupOrder))
            obj.put("hiddenSymbolGroups", JSONArray(s.hiddenSymbolGroups.sorted()))
        }
        return obj
    }

    fun importSettingsJson(obj: JSONObject) {
        val imported = AppPrefsSerialization.importSettingsJson(obj, _settings.value, prefs)
        val importedCatOrder = obj.optJSONArray("symbolCategoryOrder")?.let { arr ->
            buildList {
                for (i in 0 until arr.length()) add(arr.optInt(i, -1))
            }.let { normalizeSymbolCategoryOrder(it) }
        } ?: imported.symbolCategoryOrder
        val importedGroupOrder = obj.optJSONArray("symbolGroupOrder")?.let { arr ->
            buildList {
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i).trim()
                    if (v.isNotEmpty()) add(v)
                }
            }.distinct()
        } ?: imported.symbolGroupOrder
        val freqKey = com.padkeyext.data.symbol.SymbolGroupKey.builtIn(
            com.padkeyext.data.symbol.SymbolRepository.CAT_FREQUENT
        )
        val importedHiddenGroups = obj.optJSONArray("hiddenSymbolGroups")
            ?.let { stringSetFromJsonArray(it) - freqKey } ?: imported.hiddenSymbolGroups
        // settings-s1 & v1.7.3 fields are optional for backward compatibility: absent => keep current value.
        val merged = imported.copy(
            fuzzyDisabledPairs = obj.optJSONArray("fuzzyDisabledPairs")
                ?.let { stringSetFromJsonArray(it) } ?: imported.fuzzyDisabledPairs,
            enablePinyinTypoCorrection = if (obj.has("enablePinyinTypoCorrection")) {
                obj.optBoolean("enablePinyinTypoCorrection", imported.enablePinyinTypoCorrection)
            } else {
                imported.enablePinyinTypoCorrection
            },
            enableSingleCharLearning = if (obj.has("enableSingleCharLearning")) {
                obj.optBoolean("enableSingleCharLearning", imported.enableSingleCharLearning)
            } else {
                imported.enableSingleCharLearning
            },
            softLongPressDelayMs = if (obj.has("softLongPressDelayMs")) {
                obj.optInt("softLongPressDelayMs", imported.softLongPressDelayMs)
                    .coerceIn(MIN_SOFT_LONG_PRESS_DELAY_MS, MAX_SOFT_LONG_PRESS_DELAY_MS)
            } else {
                imported.softLongPressDelayMs
            },
            disabledSoftHapticKinds = obj.optJSONArray("disabledSoftHapticKinds")
                ?.let { stringSetFromJsonArray(it) } ?: imported.disabledSoftHapticKinds,
            enableEnglishAutoSpace = if (obj.has("enableEnglishAutoSpace")) {
                obj.optBoolean("enableEnglishAutoSpace", imported.enableEnglishAutoSpace)
            } else {
                imported.enableEnglishAutoSpace
            },
            enableEnglishAutoCorrect = if (obj.has("enableEnglishAutoCorrect")) {
                obj.optBoolean("enableEnglishAutoCorrect", imported.enableEnglishAutoCorrect)
            } else {
                imported.enableEnglishAutoCorrect
            },
            enableEnglishAutoCap = if (obj.has("enableEnglishAutoCap")) {
                obj.optBoolean("enableEnglishAutoCap", imported.enableEnglishAutoCap)
            } else {
                imported.enableEnglishAutoCap
            },
            enableEnglishDoubleSpacePeriod = if (obj.has("enableEnglishDoubleSpacePeriod")) {
                obj.optBoolean("enableEnglishDoubleSpacePeriod", imported.enableEnglishDoubleSpacePeriod)
            } else {
                imported.enableEnglishDoubleSpacePeriod
            },
            symbolCategoryOrder = importedCatOrder,
            symbolGroupOrder = importedGroupOrder,
            hiddenSymbolGroups = importedHiddenGroups
        )
        prefs?.edit()
            ?.putStringSet(KEY_FUZZY_DISABLED_PAIRS, merged.fuzzyDisabledPairs)
            ?.putBoolean(KEY_ENABLE_PINYIN_TYPO_CORRECTION, merged.enablePinyinTypoCorrection)
            ?.putBoolean(KEY_ENABLE_SINGLE_CHAR_LEARNING, merged.enableSingleCharLearning)
            ?.putInt(KEY_SOFT_LONG_PRESS_DELAY_MS, merged.softLongPressDelayMs)
            ?.putStringSet(KEY_DISABLED_SOFT_HAPTIC_KINDS, merged.disabledSoftHapticKinds)
            ?.putBoolean(KEY_ENGLISH_AUTO_SPACE, merged.enableEnglishAutoSpace)
            ?.putBoolean(KEY_ENGLISH_AUTO_CORRECT, merged.enableEnglishAutoCorrect)
            ?.putBoolean(KEY_ENGLISH_AUTO_CAP, merged.enableEnglishAutoCap)
            ?.putBoolean(KEY_ENGLISH_DOUBLE_SPACE_PERIOD, merged.enableEnglishDoubleSpacePeriod)
            ?.putString(KEY_SYMBOL_CATEGORY_ORDER, merged.symbolCategoryOrder.joinToString(","))
            ?.putString(KEY_SYMBOL_GROUP_ORDER, merged.symbolGroupOrder.joinToString(","))
            ?.putStringSet(KEY_HIDDEN_SYMBOL_GROUPS, merged.hiddenSymbolGroups)
            ?.apply()
        updateSettings { merged }
    }

    /** Lenient reader for the optional string-set backup fields (blank entries dropped). */
    private fun stringSetFromJsonArray(arr: JSONArray): Set<String> = buildSet {
        for (i in 0 until arr.length()) {
            val value = arr.optString(i).trim()
            if (value.isNotEmpty()) add(value)
        }
    }

    fun setSymbolTrackpadSameSideAsTabs(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_SYM_TRACKPAD_SAME_SIDE, enabled)?.apply()
        updateSettings { it.copy(symbolTrackpadSameSideAsTabs = enabled) }
    }

    fun setSymbolShowTrackpadOnPhone(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_SYM_SHOW_TRACKPAD_PHONE, enabled)?.apply()
        updateSettings { it.copy(symbolShowTrackpadOnPhone = enabled) }
    }

    fun setPhoneClipboardPreviewExpanded(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_PHONE_CLIP_PREVIEW_EXPANDED, enabled)?.apply()
        updateSettings { it.copy(phoneClipboardPreviewExpanded = enabled) }
    }

    fun setSoftKeyboardBottomChinEnabled(enabled: Boolean) {
        prefs?.edit()
            ?.putBoolean(KEY_SOFT_BOTTOM_CHIN_ENABLED, enabled)
            ?.putBoolean(KEY_LANDSCAPE_BOTTOM_CHIN_ENABLED, enabled)
            ?.putBoolean(KEY_PORTRAIT_BOTTOM_CHIN_ENABLED, enabled)
            ?.apply()
        updateSettings {
            it.copy(
                softKeyboardBottomChinEnabled = enabled,
                landscapeSoftProfile = it.landscapeSoftProfile.copy(bottomChinEnabled = enabled),
                portraitSoftProfile = it.portraitSoftProfile.copy(bottomChinEnabled = enabled)
            )
        }
    }

    fun setSoftKeyboardBottomChinEnabled(isLandscape: Boolean, enabled: Boolean) {
        val key = if (isLandscape) KEY_LANDSCAPE_BOTTOM_CHIN_ENABLED else KEY_PORTRAIT_BOTTOM_CHIN_ENABLED
        prefs?.edit()?.putBoolean(key, enabled)?.apply()
        updateSettings {
            if (isLandscape) {
                it.copy(
                    softKeyboardBottomChinEnabled = enabled,
                    landscapeSoftProfile = it.landscapeSoftProfile.copy(bottomChinEnabled = enabled)
                )
            } else {
                it.copy(portraitSoftProfile = it.portraitSoftProfile.copy(bottomChinEnabled = enabled))
            }
        }
    }

    fun setSoftKeyboardBottomChinHeightDp(heightDp: Int) {
        val clamped = heightDp.coerceIn(MIN_BOTTOM_CHIN_HEIGHT_DP, MAX_BOTTOM_CHIN_HEIGHT_DP)
        prefs?.edit()
            ?.putInt(KEY_SOFT_BOTTOM_CHIN_HEIGHT_DP, clamped)
            ?.putInt(KEY_LANDSCAPE_BOTTOM_CHIN_HEIGHT_DP, clamped)
            ?.putInt(KEY_PORTRAIT_BOTTOM_CHIN_HEIGHT_DP, clamped)
            ?.apply()
        updateSettings {
            it.copy(
                softKeyboardBottomChinHeightDp = clamped,
                landscapeSoftProfile = it.landscapeSoftProfile.copy(bottomChinHeightDp = clamped),
                portraitSoftProfile = it.portraitSoftProfile.copy(bottomChinHeightDp = clamped)
            )
        }
    }

    fun setSoftKeyboardBottomChinHeightDp(isLandscape: Boolean, heightDp: Int) {
        val clamped = heightDp.coerceIn(MIN_BOTTOM_CHIN_HEIGHT_DP, MAX_BOTTOM_CHIN_HEIGHT_DP)
        val key = if (isLandscape) KEY_LANDSCAPE_BOTTOM_CHIN_HEIGHT_DP else KEY_PORTRAIT_BOTTOM_CHIN_HEIGHT_DP
        prefs?.edit()?.putInt(key, clamped)?.apply()
        updateSettings {
            if (isLandscape) {
                it.copy(
                    softKeyboardBottomChinHeightDp = clamped,
                    landscapeSoftProfile = it.landscapeSoftProfile.copy(bottomChinHeightDp = clamped)
                )
            } else {
                it.copy(portraitSoftProfile = it.portraitSoftProfile.copy(bottomChinHeightDp = clamped))
            }
        }
    }

    fun setSoftBottomChinRightAction(action: String) {
        val safe = action.takeIf { it in VALID_CHIN_ACTIONS } ?: CHIN_ACTION_CLIPBOARD
        prefs?.edit()?.putString(KEY_SOFT_BOTTOM_CHIN_RIGHT_ACTION, safe)?.apply()
        updateSettings { it.copy(softBottomChinRightAction = safe) }
    }

    fun setEnableDynamicKeyHitTarget(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_DYNAMIC_KEY_HIT, enabled)?.apply()
        updateSettings { it.copy(enableDynamicKeyHitTarget = enabled) }
    }

    fun setEnableDynamicKeyHitAutoLearn(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_DYNAMIC_KEY_AUTOLEARN, enabled)?.apply()
        updateSettings { it.copy(enableDynamicKeyHitAutoLearn = enabled) }
    }

    fun setKeyTouchOffsetJson(json: String) {
        prefs?.edit()?.putString(KEY_TOUCH_OFFSET_JSON, json)?.apply()
        updateSettings { it.copy(keyTouchOffsetJson = json) }
    }

    fun resetKeyTouchOffsets() {
        setKeyTouchOffsetJson("{}")
    }

    fun setShuangpinScheme(scheme: ShuangpinScheme) {
        prefs?.edit()?.putString(KEY_SHUANGPIN_SCHEME, scheme.id)?.apply()
        updateSettings { it.copy(shuangpinScheme = scheme) }
    }

    fun setShuangpinDisplayRawKeys(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_SHUANGPIN_DISPLAY_RAW_KEYS, enabled)?.apply()
        updateSettings { it.copy(shuangpinDisplayRawKeys = enabled) }
    }

    fun setEnableChineseT9(enabled: Boolean) {
        val layout = if (enabled) ChineseKeyLayout.T9_9 else ChineseKeyLayout.QWERTY_26
        setChineseKeyLayout(layout)
    }

    fun setChineseKeyLayout(layout: ChineseKeyLayout) {
        val isT9 = layout == ChineseKeyLayout.T9_9
        prefs?.edit()
            ?.putString(KEY_CHINESE_KEY_LAYOUT, layout.id)
            ?.putString(KEY_LANDSCAPE_CHINESE_LAYOUT, layout.id)
            ?.putString(KEY_PORTRAIT_CHINESE_LAYOUT, layout.id)
            ?.putBoolean(KEY_ENABLE_CHINESE_T9, isT9)
            ?.apply()
        updateSettings {
            it.copy(
                chineseKeyLayout = layout,
                enableChineseT9 = isT9,
                landscapeSoftProfile = it.landscapeSoftProfile.copy(chineseKeyLayout = layout),
                portraitSoftProfile = it.portraitSoftProfile.copy(chineseKeyLayout = layout)
            )
        }
    }

    fun setChineseKeyLayout(isLandscape: Boolean, layout: ChineseKeyLayout) {
        val isT9 = layout == ChineseKeyLayout.T9_9
        val key = if (isLandscape) KEY_LANDSCAPE_CHINESE_LAYOUT else KEY_PORTRAIT_CHINESE_LAYOUT
        prefs?.edit()
            ?.putString(key, layout.id)
            ?.putString(KEY_CHINESE_KEY_LAYOUT, layout.id)
            ?.putBoolean(KEY_ENABLE_CHINESE_T9, isT9)
            ?.apply()
        updateSettings { cur ->
            val nextLand = if (isLandscape) cur.landscapeSoftProfile.copy(chineseKeyLayout = layout) else cur.landscapeSoftProfile
            val nextPort = if (!isLandscape) cur.portraitSoftProfile.copy(chineseKeyLayout = layout) else cur.portraitSoftProfile
            cur.copy(
                chineseKeyLayout = layout,
                enableChineseT9 = isT9,
                landscapeSoftProfile = nextLand,
                portraitSoftProfile = nextPort
            )
        }
    }

    fun cycleChineseKeyLayout(isLandscape: Boolean? = null): ChineseKeyLayout {
        val order = ChineseKeyLayout.entries
        val cur = if (isLandscape != null) {
            _settings.value.effectiveChineseKeyLayout(isLandscape)
        } else {
            _settings.value.effectiveChineseKeyLayout()
        }
        val next = order[(order.indexOf(cur) + 1) % order.size]
        if (isLandscape != null) {
            setChineseKeyLayout(isLandscape, next)
        } else {
            setChineseKeyLayout(next)
        }
        return next
    }

    fun setCompactLeftSymbolRail(isLandscape: Boolean, enabled: Boolean) {
        val key = if (isLandscape) KEY_LANDSCAPE_COMPACT_RAIL else KEY_PORTRAIT_COMPACT_RAIL
        prefs?.edit()?.putBoolean(key, enabled)?.apply()
        updateSettings { cur ->
            val nextLand = if (isLandscape) cur.landscapeSoftProfile.copy(compactLeftSymbolRail = enabled) else cur.landscapeSoftProfile
            val nextPort = if (!isLandscape) cur.portraitSoftProfile.copy(compactLeftSymbolRail = enabled) else cur.portraitSoftProfile
            cur.copy(
                compactLeftSymbolRail = nextLand.compactLeftSymbolRail,
                landscapeSoftProfile = nextLand,
                portraitSoftProfile = nextPort
            )
        }
    }

    fun setSoftCapsLockMode(mode: SoftCapsLockMode) {
        prefs?.edit()?.putInt(KEY_SOFT_CAPS_LOCK_MODE, mode.code)?.apply()
        updateSettings { it.copy(softCapsLockMode = mode) }
    }

    fun setSoftPinnedPinyinRow(enabled: Boolean) {
        prefs?.edit()
            ?.putBoolean(KEY_SOFT_PINNED_PINYIN_ROW, enabled)
            ?.putBoolean(KEY_LANDSCAPE_PINNED_PINYIN_ROW, enabled)
            ?.putBoolean(KEY_PORTRAIT_PINNED_PINYIN_ROW, enabled)
            ?.apply()
        updateSettings {
            it.copy(
                softPinnedPinyinRow = enabled,
                landscapeSoftProfile = it.landscapeSoftProfile.copy(pinnedPinyinRow = enabled),
                portraitSoftProfile = it.portraitSoftProfile.copy(pinnedPinyinRow = enabled)
            )
        }
    }

    fun setSoftPinnedPinyinRow(isLandscape: Boolean, enabled: Boolean) {
        val key = if (isLandscape) KEY_LANDSCAPE_PINNED_PINYIN_ROW else KEY_PORTRAIT_PINNED_PINYIN_ROW
        prefs?.edit()?.putBoolean(key, enabled)?.apply()
        updateSettings {
            if (isLandscape) {
                it.copy(
                    softPinnedPinyinRow = enabled,
                    landscapeSoftProfile = it.landscapeSoftProfile.copy(pinnedPinyinRow = enabled)
                )
            } else {
                it.copy(portraitSoftProfile = it.portraitSoftProfile.copy(pinnedPinyinRow = enabled))
            }
        }
    }

    fun setSystemLightThemeId(themeId: String) {
        val clean = themeId.trim().ifEmpty { "light" }
        prefs?.edit()?.putString(KEY_KB_SYSTEM_LIGHT_THEME_ID, clean)?.apply()
        updateSettings { it.copy(kbSystemLightThemeId = clean) }
    }

    fun setSystemDarkThemeId(themeId: String) {
        val clean = themeId.trim().ifEmpty { "dark" }
        prefs?.edit()?.putString(KEY_KB_SYSTEM_DARK_THEME_ID, clean)?.apply()
        updateSettings { it.copy(kbSystemDarkThemeId = clean) }
    }

    fun setCnShiftSingleTapCapsLock(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_CN_SHIFT_SINGLE_TAP_CAPS, enabled)?.apply()
        updateSettings { it.copy(cnShiftSingleTapCapsLock = enabled) }
    }

    fun setSoftLetterLongPressMode(mode: SoftLetterLongPressMode) {
        val legacySub = mode == SoftLetterLongPressMode.SUB_SYMBOL
        prefs?.edit()
            ?.putInt(KEY_SOFT_LETTER_LONG_PRESS_MODE, mode.code)
            ?.putBoolean(KEY_ENABLE_LONG_PRESS_SUB, legacySub)
            ?.apply()
        updateSettings { it.copy(softLetterLongPressMode = mode, enableLongPressSubLabel = legacySub) }
    }

    fun upsertCustomNextWordRule(trigger: String, candidates: List<String>) {
        val cleanTrigger = trigger.trim().take(16)
        val cleanCands = candidates.map { it.trim().take(24) }.filter { it.isNotEmpty() }.distinct().take(12)
        if (cleanTrigger.isEmpty() || cleanCands.isEmpty()) return
        updateSettings { cur ->
            val updated = LinkedHashMap(cur.customNextWordRules)
            updated[cleanTrigger] = cleanCands
            prefs?.edit()?.putString(KEY_CUSTOM_NEXT_WORD_RULES, serializeCustomNextWordRulesJson(updated))?.apply()
            cur.copy(customNextWordRules = updated)
        }
    }

    fun removeCustomNextWordRule(trigger: String) {
        updateSettings { cur ->
            if (trigger !in cur.customNextWordRules) return@updateSettings cur
            val updated = LinkedHashMap(cur.customNextWordRules)
            updated.remove(trigger)
            prefs?.edit()?.putString(KEY_CUSTOM_NEXT_WORD_RULES, serializeCustomNextWordRulesJson(updated))?.apply()
            cur.copy(customNextWordRules = updated)
        }
    }

    fun setHidePersonNameCandidates(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_HIDE_PERSON_NAME_CANDS, enabled)?.apply()
        updateSettings { it.copy(hidePersonNameCandidates = enabled) }
    }

    fun addCustomPersonName(entry: String) {
        val clean = entry.trim().take(48)
        if (clean.isEmpty()) return
        updateSettings { cur ->
            val next = (listOf(clean) + cur.customPersonNames.filterNot { it == clean }).take(120)
            prefs?.edit()?.putString(KEY_CUSTOM_PERSON_NAMES, next.joinToString("\u001F"))?.apply()
            cur.copy(customPersonNames = next)
        }
    }

    fun removeCustomPersonName(entry: String) {
        updateSettings { cur ->
            val next = cur.customPersonNames.filterNot { it == entry }
            prefs?.edit()?.putString(KEY_CUSTOM_PERSON_NAMES, next.joinToString("\u001F"))?.apply()
            cur.copy(customPersonNames = next)
        }
    }

    internal fun serializeCustomNextWordRulesJson(rules: Map<String, List<String>>): String =
        AppPrefsSerialization.serializeCustomNextWordRulesJson(rules)

    internal fun parseCustomNextWordRulesJson(raw: String?): Map<String, List<String>> =
        AppPrefsSerialization.parseCustomNextWordRulesJson(raw)

    /**
     * Resolves user-defined custom next-word prediction candidates for the given context tail.
     * Matches longest suffix first (full trimmed context, last 4..1 chars) so rules like
     * `"呢" -> ["？", "吧"]` fire on `"好呢"` and `"对呀" -> ["！"]` fire on `"对呀"`.
     */
    fun resolveCustomNextWordCandidates(
        contextText: CharSequence?,
        rules: Map<String, List<String>> = _settings.value.customNextWordRules
    ): List<String> = AppPrefsSerialization.resolveCustomNextWordCandidates(contextText, rules)

    fun setEnableDirectSymbolSuggest(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_DIRECT_SYMBOL_SUGGEST, enabled)?.apply()
        updateSettings { it.copy(enableDirectSymbolSuggest = enabled) }
    }

    fun toggleSymbolSuggestCategory(categoryId: Int) {
        updateSettings { cur ->
            val next = if (categoryId in cur.disabledSymbolSuggestCategories) {
                cur.disabledSymbolSuggestCategories - categoryId
            } else {
                cur.disabledSymbolSuggestCategories + categoryId
            }
            prefs?.edit()?.putStringSet(KEY_DISABLED_SYMBOL_SUGGEST_CATS, next.map { it.toString() }.toSet())?.apply()
            cur.copy(disabledSymbolSuggestCategories = next)
        }
    }

    fun blockSuggestSymbol(symbol: String) {
        val s = symbol.trim()
        if (s.isEmpty()) return
        updateSettings { cur ->
            val next = cur.blockedSuggestSymbols + s
            prefs?.edit()?.putStringSet(KEY_BLOCKED_SUGGEST_SYMBOLS, next)?.apply()
            cur.copy(blockedSuggestSymbols = next)
        }
    }

    fun unblockSuggestSymbol(symbol: String) {
        updateSettings { cur ->
            val next = cur.blockedSuggestSymbols - symbol
            prefs?.edit()?.putStringSet(KEY_BLOCKED_SUGGEST_SYMBOLS, next)?.apply()
            cur.copy(blockedSuggestSymbols = next)
        }
    }

    fun demoteSuggestSymbol(symbol: String) {
        val s = symbol.trim()
        if (s.isEmpty()) return
        updateSettings { cur ->
            val next = cur.demotedSuggestSymbols + s
            prefs?.edit()?.putStringSet(KEY_DEMOTED_SUGGEST_SYMBOLS, next)?.apply()
            cur.copy(demotedSuggestSymbols = next)
        }
    }

    fun resetSymbolSuggestAdjustments() {
        prefs?.edit()
            ?.putStringSet(KEY_DISABLED_SYMBOL_SUGGEST_CATS, emptySet())
            ?.putStringSet(KEY_BLOCKED_SUGGEST_SYMBOLS, emptySet())
            ?.putStringSet(KEY_DEMOTED_SUGGEST_SYMBOLS, emptySet())
            ?.apply()
        updateSettings {
            it.copy(
                disabledSymbolSuggestCategories = emptySet(),
                blockedSuggestSymbols = emptySet(),
                demotedSuggestSymbols = emptySet()
            )
        }
    }

    fun saveCustomThemePreset(
        name: String,
        bgColor: Int,
        keyColor: Int,
        fnColor: Int,
        accentColor: Int,
        textColor: Int,
        keyCornerDp: Int
    ): CustomThemePreset {
        val cleanName = name.trim().ifEmpty { "自定义预设" }.take(20)
        val id = "user_${System.currentTimeMillis()}"
        val preset = CustomThemePreset(
            id = id,
            name = cleanName,
            bgColor = bgColor,
            keyColor = keyColor,
            fnColor = fnColor,
            accentColor = accentColor,
            textColor = textColor,
            keyCornerDp = keyCornerDp.coerceIn(4, 14)
        )
        updateSettings { cur ->
            val next = (listOf(preset) + cur.customThemePresets.filterNot { it.name == cleanName }).take(24)
            prefs?.edit()?.putString(KEY_CUSTOM_THEME_PRESETS, serializeCustomThemePresetsJson(next))?.apply()
            cur.copy(
                customThemePresets = next,
                kbThemeId = preset.id,
                kbThemeBgColor = preset.bgColor,
                kbThemeKeyColor = preset.keyColor,
                kbThemeFnColor = preset.fnColor,
                kbThemeAccentColor = preset.accentColor,
                kbThemeTextColor = preset.textColor,
                kbKeyCornerDp = preset.keyCornerDp
            )
        }
        prefs?.edit()
            ?.putString(KEY_KB_THEME_ID, preset.id)
            ?.putInt(KEY_KB_THEME_BG, preset.bgColor)
            ?.putInt(KEY_KB_THEME_KEY, preset.keyColor)
            ?.putInt(KEY_KB_THEME_FN, preset.fnColor)
            ?.putInt(KEY_KB_THEME_ACCENT, preset.accentColor)
            ?.putInt(KEY_KB_THEME_TEXT, preset.textColor)
            ?.putInt(KEY_KB_KEY_CORNER_DP, preset.keyCornerDp)
            ?.apply()
        return preset
    }

    fun applyCustomThemePreset(preset: CustomThemePreset) {
        prefs?.edit()
            ?.putString(KEY_KB_THEME_ID, preset.id)
            ?.putInt(KEY_KB_THEME_BG, preset.bgColor)
            ?.putInt(KEY_KB_THEME_KEY, preset.keyColor)
            ?.putInt(KEY_KB_THEME_FN, preset.fnColor)
            ?.putInt(KEY_KB_THEME_ACCENT, preset.accentColor)
            ?.putInt(KEY_KB_THEME_TEXT, preset.textColor)
            ?.putInt(KEY_KB_KEY_CORNER_DP, preset.keyCornerDp)
            ?.apply()
        updateSettings {
            it.copy(
                kbThemeId = preset.id,
                kbThemeBgColor = preset.bgColor,
                kbThemeKeyColor = preset.keyColor,
                kbThemeFnColor = preset.fnColor,
                kbThemeAccentColor = preset.accentColor,
                kbThemeTextColor = preset.textColor,
                kbKeyCornerDp = preset.keyCornerDp
            )
        }
    }

    fun renameCustomThemePreset(id: String, newName: String) {
        val clean = newName.trim().take(20)
        if (clean.isEmpty()) return
        updateSettings { cur ->
            val next = cur.customThemePresets.map { if (it.id == id) it.copy(name = clean) else it }
            prefs?.edit()?.putString(KEY_CUSTOM_THEME_PRESETS, serializeCustomThemePresetsJson(next))?.apply()
            cur.copy(customThemePresets = next)
        }
    }

    fun deleteCustomThemePreset(id: String) {
        updateSettings { cur ->
            val next = cur.customThemePresets.filterNot { it.id == id }
            prefs?.edit()?.putString(KEY_CUSTOM_THEME_PRESETS, serializeCustomThemePresetsJson(next))?.apply()
            val nextThemeId = if (cur.kbThemeId == id) "custom" else cur.kbThemeId
            val nextLightId = if (cur.kbSystemLightThemeId == id) "light" else cur.kbSystemLightThemeId
            val nextDarkId = if (cur.kbSystemDarkThemeId == id) "dark" else cur.kbSystemDarkThemeId
            prefs?.edit()?.apply {
                if (nextThemeId != cur.kbThemeId) putString(KEY_KB_THEME_ID, nextThemeId)
                if (nextLightId != cur.kbSystemLightThemeId) putString(KEY_KB_SYSTEM_LIGHT_THEME_ID, nextLightId)
                if (nextDarkId != cur.kbSystemDarkThemeId) putString(KEY_KB_SYSTEM_DARK_THEME_ID, nextDarkId)
                apply()
            }
            cur.copy(
                customThemePresets = next,
                kbThemeId = nextThemeId,
                kbSystemLightThemeId = nextLightId,
                kbSystemDarkThemeId = nextDarkId
            )
        }
    }

    internal fun serializeCustomThemePresetsJson(presets: List<CustomThemePreset>): String =
        AppPrefsSerialization.serializeCustomThemePresetsJson(presets)

    internal fun parseCustomThemePresetsJson(raw: String?): List<CustomThemePreset> =
        AppPrefsSerialization.parseCustomThemePresetsJson(raw)

    fun setEnableHwIdleSuggestions(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_HW_IDLE_SUGGESTIONS, enabled)?.apply()
        updateSettings { it.copy(enableHwIdleSuggestions = enabled) }
    }

    fun setHwNextWordPredictionIndependent(enabled: Boolean) {
        val cur = _settings.value
        val nextHwDel = if (cur.syncSoftHwInputSettings) cur.softPostDeleteMode else cur.hwPostDeleteMode
        prefs?.edit()
            ?.putBoolean(KEY_SYNC_SOFT_HW_INPUT, false)
            ?.putBoolean(KEY_HW_NEXT_WORD_PREDICTION, enabled)
            ?.putInt(KEY_HW_POST_DELETE_MODE, nextHwDel.code)
            ?.apply()
        updateSettings {
            cur.copy(
                syncSoftHwInputSettings = false,
                hwNextWordPrediction = enabled,
                hwPostDeleteMode = nextHwDel
            )
        }
    }

    fun setHwPostDeleteModeIndependent(mode: PostDeleteMode) {
        val cur = _settings.value
        val nextHwPred = if (cur.syncSoftHwInputSettings) cur.enableNextWordPrediction else cur.hwNextWordPrediction
        prefs?.edit()
            ?.putBoolean(KEY_SYNC_SOFT_HW_INPUT, false)
            ?.putBoolean(KEY_HW_NEXT_WORD_PREDICTION, nextHwPred)
            ?.putInt(KEY_HW_POST_DELETE_MODE, mode.code)
            ?.apply()
        updateSettings {
            cur.copy(
                syncSoftHwInputSettings = false,
                hwNextWordPrediction = nextHwPred,
                hwPostDeleteMode = mode
            )
        }
    }

    fun setSyncSoftHwInputSettings(sync: Boolean) {
        val cur = _settings.value
        val nextHwPred = if (sync) cur.enableNextWordPrediction else cur.hwNextWordPrediction
        val nextHwDel = if (sync) cur.softPostDeleteMode else cur.hwPostDeleteMode
        prefs?.edit()
            ?.putBoolean(KEY_SYNC_SOFT_HW_INPUT, sync)
            ?.putBoolean(KEY_HW_NEXT_WORD_PREDICTION, nextHwPred)
            ?.putInt(KEY_HW_POST_DELETE_MODE, nextHwDel.code)
            ?.apply()
        updateSettings {
            cur.copy(
                syncSoftHwInputSettings = sync,
                hwNextWordPrediction = nextHwPred,
                hwPostDeleteMode = nextHwDel
            )
        }
    }

    fun setEnableNextWordPrediction(enabled: Boolean) {
        setNextWordPrediction(isSoft = true, enabled = enabled)
    }

    fun setNextWordPrediction(isSoft: Boolean, enabled: Boolean) {
        val cur = _settings.value
        if (cur.syncSoftHwInputSettings) {
            prefs?.edit()
                ?.putBoolean(KEY_ENABLE_NEXT_WORD_PREDICTION, enabled)
                ?.putBoolean(KEY_HW_NEXT_WORD_PREDICTION, enabled)
                ?.apply()
            updateSettings { cur.copy(enableNextWordPrediction = enabled, hwNextWordPrediction = enabled) }
        } else if (isSoft) {
            prefs?.edit()?.putBoolean(KEY_ENABLE_NEXT_WORD_PREDICTION, enabled)?.apply()
            updateSettings { cur.copy(enableNextWordPrediction = enabled) }
        } else {
            prefs?.edit()?.putBoolean(KEY_HW_NEXT_WORD_PREDICTION, enabled)?.apply()
            updateSettings { cur.copy(hwNextWordPrediction = enabled) }
        }
    }

    fun setEnablePostDeleteCorrection(enabled: Boolean) {
        setPostDeleteMode(isSoft = true, mode = if (enabled) PostDeleteMode.CANDIDATES_ONLY else PostDeleteMode.OFF)
    }

    fun setPostDeleteMode(isSoft: Boolean, mode: PostDeleteMode) {
        val cur = _settings.value
        val anyOn = mode != PostDeleteMode.OFF
        if (cur.syncSoftHwInputSettings) {
            prefs?.edit()
                ?.putInt(KEY_SOFT_POST_DELETE_MODE, mode.code)
                ?.putInt(KEY_HW_POST_DELETE_MODE, mode.code)
                ?.putBoolean(KEY_ENABLE_POST_DELETE_CORRECTION, anyOn)
                ?.apply()
            updateSettings {
                cur.copy(
                    softPostDeleteMode = mode,
                    hwPostDeleteMode = mode,
                    enablePostDeleteCorrection = anyOn
                )
            }
        } else if (isSoft) {
            prefs?.edit()
                ?.putInt(KEY_SOFT_POST_DELETE_MODE, mode.code)
                ?.putBoolean(KEY_ENABLE_POST_DELETE_CORRECTION, anyOn)
                ?.apply()
            updateSettings { cur.copy(softPostDeleteMode = mode, enablePostDeleteCorrection = anyOn) }
        } else {
            prefs?.edit()?.putInt(KEY_HW_POST_DELETE_MODE, mode.code)?.apply()
            updateSettings { cur.copy(hwPostDeleteMode = mode) }
        }
    }

    fun setCursorGlideMode(mode: CursorGlideMode) {
        prefs?.edit()?.putInt(KEY_CURSOR_GLIDE_MODE, mode.code)?.apply()
        updateSettings { it.copy(cursorGlideMode = mode) }
    }

    fun setCursorGlideTriggerDp(dp: Int) {
        val clamped = dp.coerceIn(MIN_CURSOR_GLIDE_TRIGGER_DP, MAX_CURSOR_GLIDE_TRIGGER_DP)
        prefs?.edit()?.putInt(KEY_CURSOR_GLIDE_TRIGGER_DP, clamped)?.apply()
        updateSettings { it.copy(cursorGlideTriggerDp = clamped) }
    }

    fun setSoftShowNumberRow(enabled: Boolean) {
        prefs?.edit()
            ?.putBoolean(KEY_SOFT_SHOW_NUMBER_ROW, enabled)
            ?.putBoolean(KEY_LANDSCAPE_SHOW_NUMBER_ROW, enabled)
            ?.putBoolean(KEY_PORTRAIT_SHOW_NUMBER_ROW, enabled)
            ?.apply()
        updateSettings {
            it.copy(
                softShowNumberRow = enabled,
                landscapeSoftProfile = it.landscapeSoftProfile.copy(showNumberRow = enabled),
                portraitSoftProfile = it.portraitSoftProfile.copy(showNumberRow = enabled)
            )
        }
    }

    fun setSoftShowNumberRow(isLandscape: Boolean, enabled: Boolean) {
        val key = if (isLandscape) KEY_LANDSCAPE_SHOW_NUMBER_ROW else KEY_PORTRAIT_SHOW_NUMBER_ROW
        prefs?.edit()?.putBoolean(key, enabled)?.apply()
        updateSettings {
            if (isLandscape) {
                it.copy(
                    softShowNumberRow = enabled,
                    landscapeSoftProfile = it.landscapeSoftProfile.copy(showNumberRow = enabled)
                )
            } else {
                it.copy(portraitSoftProfile = it.portraitSoftProfile.copy(showNumberRow = enabled))
            }
        }
    }

    fun setEnableLongPressSubLabel(enabled: Boolean) {
        val nextMode = if (enabled) SoftLetterLongPressMode.SUB_SYMBOL else SoftLetterLongPressMode.OFF
        prefs?.edit()
            ?.putBoolean(KEY_ENABLE_LONG_PRESS_SUB, enabled)
            ?.putInt(KEY_SOFT_LETTER_LONG_PRESS_MODE, nextMode.code)
            ?.apply()
        updateSettings { it.copy(enableLongPressSubLabel = enabled, softLetterLongPressMode = nextMode) }
    }

    fun setHwCandidateBarScalePercent(percent: Int) {
        val clamped = percent.coerceIn(MIN_HW_BAR_SCALE_PERCENT, MAX_HW_BAR_SCALE_PERCENT)
        prefs?.edit()?.putInt(KEY_HW_BAR_SCALE_PERCENT, clamped)?.apply()
        updateSettings { it.copy(hwCandidateBarScalePercent = clamped) }
    }

    fun setHwSoftKeyboardPolicy(policy: HwSoftKeyboardPolicy) {
        prefs?.edit()?.putInt(KEY_HW_SOFT_KB_POLICY, policy.code)?.apply()
        updateSettings { it.copy(hwSoftKeyboardPolicy = policy) }
    }

    fun setSoftHapticStrength(strength: SoftHapticStrength) {
        prefs?.edit()?.putInt(KEY_SOFT_HAPTIC_STRENGTH, strength.code)?.apply()
        updateSettings { it.copy(softHapticStrength = strength) }
    }

    fun setSoftHapticCompatChannel(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_SOFT_HAPTIC_COMPAT_CHANNEL, enabled)?.apply()
        updateSettings { it.copy(softHapticCompatChannel = enabled) }
    }

    fun setSoftLongPressDelayMs(ms: Int) {
        val clamped = ms.coerceIn(MIN_SOFT_LONG_PRESS_DELAY_MS, MAX_SOFT_LONG_PRESS_DELAY_MS)
        prefs?.edit()?.putInt(KEY_SOFT_LONG_PRESS_DELAY_MS, clamped)?.apply()
        updateSettings { it.copy(softLongPressDelayMs = clamped) }
    }

    fun setDisabledSoftHapticKinds(kinds: Set<String>) {
        prefs?.edit()?.putStringSet(KEY_DISABLED_SOFT_HAPTIC_KINDS, kinds)?.apply()
        updateSettings { it.copy(disabledSoftHapticKinds = kinds) }
    }

    fun setSoftHapticKindEnabled(kindName: String, enabled: Boolean) {
        val cur = _settings.value.disabledSoftHapticKinds
        val updated = if (enabled) cur - kindName else cur + kindName
        prefs?.edit()?.putStringSet(KEY_DISABLED_SOFT_HAPTIC_KINDS, updated)?.apply()
        updateSettings { it.copy(disabledSoftHapticKinds = updated) }
    }

    fun setSplitRepeatExtraMidlineKeys(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_SPLIT_REPEAT_EXTRA_MIDLINE, enabled)?.apply()
        updateSettings { it.copy(splitRepeatExtraMidlineKeys = enabled) }
    }

    fun setSplitVerticalRaiseDp(dp: Int) {
        val clamped = dp.coerceIn(0, 160)
        prefs?.edit()?.putInt(KEY_SPLIT_VERTICAL_RAISE_DP, clamped)?.apply()
        updateSettings { it.copy(splitVerticalRaiseDp = clamped) }
    }

    fun setCompactLeftSymbolRail(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_COMPACT_LEFT_SYMBOL_RAIL, enabled)?.apply()
        updateSettings { it.copy(compactLeftSymbolRail = enabled) }
    }

    fun setEnableSpatialTouchGuard(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_SPATIAL_TOUCH_GUARD, enabled)?.apply()
        updateSettings { it.copy(enableSpatialTouchGuard = enabled) }
    }

    fun setOnboardingPlaygroundCompleted(completed: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ONBOARDING_PLAYGROUND_DONE, completed)?.apply()
        updateSettings { it.copy(onboardingPlaygroundCompleted = completed) }
    }

    fun setSoftSpacebarGraphic(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_SOFT_SPACEBAR_GRAPHIC, enabled)?.apply()
        updateSettings { it.copy(softSpacebarGraphic = enabled) }
    }

    fun setEnableChemPinyinSuggest(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_CHEM_PINYIN_SUGGEST, enabled)?.apply()
        updateSettings { it.copy(enableChemPinyinSuggest = enabled) }
    }

    fun setEnabledExtDictPacks(packIds: Set<String>) {
        prefs?.edit()?.putStringSet(KEY_ENABLED_EXT_DICT_PACKS, packIds)?.apply()
        updateSettings { it.copy(enabledExtDictPacks = packIds) }
    }

    /** Toggles pin status for a symbol/kaomoji/emoji. Returns true if now pinned, false if unpinned. */
    fun togglePinnedSymbol(symbol: String): Boolean {
        if (symbol.isEmpty()) return false
        val cur = _settings.value.pinnedSymbols
        val nowPinned: Boolean
        val next = if (symbol in cur) {
            nowPinned = false
            cur.filterNot { it == symbol }
        } else {
            nowPinned = true
            (listOf(symbol) + cur).take(60)
        }
        prefs?.edit()?.putString(KEY_PINNED_SYMBOLS, next.joinToString("\u001F"))?.apply()
        updateSettings { it.copy(pinnedSymbols = next) }
        return nowPinned
    }

    fun setForceSoftKeyboardIgnoreHw(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_FORCE_SOFT_IGNORE_HW, enabled)?.apply()
        updateSettings { it.copy(forceSoftKeyboardIgnoreHw = enabled) }
    }

    fun setSoftBottomChinHorizontalPaddingDp(paddingDp: Int) {
        val clamped = paddingDp.coerceIn(MIN_BOTTOM_CHIN_HORIZ_PADDING_DP, MAX_BOTTOM_CHIN_HORIZ_PADDING_DP)
        prefs?.edit()
            ?.putInt(KEY_SOFT_BOTTOM_CHIN_HORIZ_PADDING_DP, clamped)
            ?.putInt(KEY_LANDSCAPE_BOTTOM_CHIN_HORIZ_PAD_DP, clamped)
            ?.putInt(KEY_PORTRAIT_BOTTOM_CHIN_HORIZ_PAD_DP, clamped)
            ?.apply()
        updateSettings {
            it.copy(
                softBottomChinHorizontalPaddingDp = clamped,
                landscapeSoftProfile = it.landscapeSoftProfile.copy(bottomChinHorizontalPaddingDp = clamped),
                portraitSoftProfile = it.portraitSoftProfile.copy(bottomChinHorizontalPaddingDp = clamped)
            )
        }
    }

    fun setSoftBottomChinHorizontalPaddingDp(isLandscape: Boolean, paddingDp: Int) {
        val clamped = paddingDp.coerceIn(MIN_BOTTOM_CHIN_HORIZ_PADDING_DP, MAX_BOTTOM_CHIN_HORIZ_PADDING_DP)
        val key = if (isLandscape) KEY_LANDSCAPE_BOTTOM_CHIN_HORIZ_PAD_DP else KEY_PORTRAIT_BOTTOM_CHIN_HORIZ_PAD_DP
        prefs?.edit()?.putInt(key, clamped)?.apply()
        updateSettings {
            if (isLandscape) {
                it.copy(
                    softBottomChinHorizontalPaddingDp = clamped,
                    landscapeSoftProfile = it.landscapeSoftProfile.copy(bottomChinHorizontalPaddingDp = clamped)
                )
            } else {
                it.copy(portraitSoftProfile = it.portraitSoftProfile.copy(bottomChinHorizontalPaddingDp = clamped))
            }
        }
    }

    fun setSoftKeyFlickOutput(keyId: String, output: String?) {
        val normKey = keyId.trim().lowercase()
        if (normKey.isEmpty()) return
        val updated = LinkedHashMap(_settings.value.softKeyFlickMap)
        if (output == null) {
            updated.remove(normKey)
        } else {
            updated[normKey] = output.take(24)
        }
        prefs?.edit()?.putString(KEY_SOFT_KEY_FLICK_MAP, serializeStringMap(updated))?.apply()
        updateSettings { it.copy(softKeyFlickMap = updated) }
    }

    fun resetSoftKeyFlickMap() {
        prefs?.edit()?.putString(KEY_SOFT_KEY_FLICK_MAP, "{}")?.apply()
        updateSettings { it.copy(softKeyFlickMap = emptyMap()) }
    }

    fun setSoftBottomRowOrder(orderIds: List<String>) {
        val normalized = SoftBottomKey.normalizeOrder(orderIds)
        val joined = normalized.joinToString(",")
        prefs?.edit()
            ?.putString(KEY_SOFT_BOTTOM_ROW_ORDER, joined)
            ?.putString(KEY_LANDSCAPE_BOTTOM_ROW_ORDER, joined)
            ?.putString(KEY_PORTRAIT_BOTTOM_ROW_ORDER, joined)
            ?.apply()
        updateSettings {
            it.copy(
                softBottomRowOrder = normalized,
                landscapeSoftProfile = it.landscapeSoftProfile.copy(bottomRowOrder = normalized),
                portraitSoftProfile = it.portraitSoftProfile.copy(bottomRowOrder = normalized)
            )
        }
    }

    fun setSoftBottomRowOrder(isLandscape: Boolean, orderIds: List<String>) {
        val normalized = SoftBottomKey.normalizeOrder(orderIds)
        val key = if (isLandscape) KEY_LANDSCAPE_BOTTOM_ROW_ORDER else KEY_PORTRAIT_BOTTOM_ROW_ORDER
        prefs?.edit()?.putString(key, normalized.joinToString(","))?.apply()
        updateSettings {
            if (isLandscape) {
                it.copy(
                    softBottomRowOrder = normalized,
                    landscapeSoftProfile = it.landscapeSoftProfile.copy(bottomRowOrder = normalized)
                )
            } else {
                it.copy(portraitSoftProfile = it.portraitSoftProfile.copy(bottomRowOrder = normalized))
            }
        }
    }

    fun toggleSoftBottomKeyVisible(keyId: String) {
        val spec = SoftBottomKey.fromId(keyId) ?: return
        if (!spec.canHide) return
        val cur = _settings.value.softBottomRowHidden
        val next = if (keyId in cur) cur - keyId else cur + keyId
        prefs?.edit()
            ?.putStringSet(KEY_SOFT_BOTTOM_ROW_HIDDEN, next)
            ?.putStringSet(KEY_LANDSCAPE_BOTTOM_ROW_HIDDEN, next)
            ?.putStringSet(KEY_PORTRAIT_BOTTOM_ROW_HIDDEN, next)
            ?.apply()
        updateSettings {
            it.copy(
                softBottomRowHidden = next,
                landscapeSoftProfile = it.landscapeSoftProfile.copy(bottomRowHidden = next),
                portraitSoftProfile = it.portraitSoftProfile.copy(bottomRowHidden = next)
            )
        }
    }

    fun toggleSoftBottomKeyVisible(isLandscape: Boolean, keyId: String) {
        val spec = SoftBottomKey.fromId(keyId) ?: return
        if (!spec.canHide) return
        val cur = _settings.value.effectiveBottomRowHidden(isLandscape)
        val next = if (keyId in cur) cur - keyId else cur + keyId
        val key = if (isLandscape) KEY_LANDSCAPE_BOTTOM_ROW_HIDDEN else KEY_PORTRAIT_BOTTOM_ROW_HIDDEN
        prefs?.edit()?.putStringSet(key, next)?.apply()
        updateSettings {
            if (isLandscape) {
                it.copy(
                    softBottomRowHidden = next,
                    landscapeSoftProfile = it.landscapeSoftProfile.copy(bottomRowHidden = next)
                )
            } else {
                it.copy(portraitSoftProfile = it.portraitSoftProfile.copy(bottomRowHidden = next))
            }
        }
    }

    fun resetSoftBottomRow() {
        val defOrder = SoftBottomKey.defaultOrderIds
        val joined = defOrder.joinToString(",")
        prefs?.edit()
            ?.putString(KEY_SOFT_BOTTOM_ROW_ORDER, joined)
            ?.putString(KEY_LANDSCAPE_BOTTOM_ROW_ORDER, joined)
            ?.putString(KEY_PORTRAIT_BOTTOM_ROW_ORDER, joined)
            ?.putStringSet(KEY_SOFT_BOTTOM_ROW_HIDDEN, emptySet())
            ?.putStringSet(KEY_LANDSCAPE_BOTTOM_ROW_HIDDEN, emptySet())
            ?.putStringSet(KEY_PORTRAIT_BOTTOM_ROW_HIDDEN, emptySet())
            ?.apply()
        updateSettings {
            it.copy(
                softBottomRowOrder = defOrder,
                softBottomRowHidden = emptySet(),
                landscapeSoftProfile = it.landscapeSoftProfile.copy(bottomRowOrder = defOrder, bottomRowHidden = emptySet()),
                portraitSoftProfile = it.portraitSoftProfile.copy(bottomRowOrder = defOrder, bottomRowHidden = emptySet())
            )
        }
    }

    fun resetSoftBottomRow(isLandscape: Boolean) {
        val defOrder = SoftBottomKey.defaultOrderIds
        val orderKey = if (isLandscape) KEY_LANDSCAPE_BOTTOM_ROW_ORDER else KEY_PORTRAIT_BOTTOM_ROW_ORDER
        val hiddenKey = if (isLandscape) KEY_LANDSCAPE_BOTTOM_ROW_HIDDEN else KEY_PORTRAIT_BOTTOM_ROW_HIDDEN
        prefs?.edit()
            ?.putString(orderKey, defOrder.joinToString(","))
            ?.putStringSet(hiddenKey, emptySet())
            ?.apply()
        updateSettings {
            if (isLandscape) {
                it.copy(
                    softBottomRowOrder = defOrder,
                    softBottomRowHidden = emptySet(),
                    landscapeSoftProfile = it.landscapeSoftProfile.copy(bottomRowOrder = defOrder, bottomRowHidden = emptySet())
                )
            } else {
                it.copy(portraitSoftProfile = it.portraitSoftProfile.copy(bottomRowOrder = defOrder, bottomRowHidden = emptySet()))
            }
        }
    }

    private fun jsonEscape(raw: String): String = AppPrefsSerialization.jsonEscape(raw)

    private fun jsonUnescape(raw: String): String = AppPrefsSerialization.jsonUnescape(raw)

    fun exportSoftLayoutProfileJson(s: PadKeySettings = _settings.value): String =
        AppPrefsSerialization.exportSoftLayoutProfileJson(s)

    /** Persists learned touch offsets to disk without emitting a hot StateFlow recomposition across the entire keyboard. */
    fun setKeyTouchOffsetJsonSilent(json: String) {
        prefs?.edit()?.putString(KEY_TOUCH_OFFSET_JSON, json)?.apply()
    }

    fun importSoftLayoutProfileJson(rawJson: String): Boolean {
        val updated = AppPrefsSerialization.importSoftLayoutProfileJson(rawJson, _settings.value, prefs)
            ?: return false
        updateSettings { updated }
        return true
    }

    internal fun parseStringMapJson(raw: String?): Map<String, String> =
        AppPrefsSerialization.parseStringMapJson(raw)

    internal fun serializeStringMap(map: Map<String, String>): String =
        AppPrefsSerialization.serializeStringMap(map)
}
