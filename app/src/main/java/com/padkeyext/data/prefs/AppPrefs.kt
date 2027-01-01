package com.padkeyext.data.prefs

import android.content.Context
import android.content.SharedPreferences
import com.padkeyext.data.symbol.SymbolGroupKey
import com.padkeyext.data.symbol.SymbolRepository
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Instantiable settings store delegating domain mutations to modular files:
 * [AppPrefsPinyinOpsImpl], [AppPrefsLayoutOpsImpl], [AppPrefsInteractionOpsImpl],
 * [AppPrefsThemeOpsImpl], and [AppPrefsSymbolOpsImpl].
 *
 * Production holds a single instance inside [com.padkeyext.AppContainer]; JVM unit tests can
 * construct isolated instances directly via `AppPrefs(sharedPreferences)` with zero global mutation.
 */
class AppPrefs internal constructor(
    internal val store: AppPrefsCoreStore,
    onTransientLexiconDisabled: () -> Unit = {
        com.padkeyext.AppContainer.current.clipboardTransientLexicon.clear()
    }
) : AppPrefsPinyinOps by AppPrefsPinyinOpsImpl({ store }),
    AppPrefsLayoutOps by AppPrefsLayoutOpsImpl({ store }),
    AppPrefsInteractionOps by AppPrefsInteractionOpsImpl({ store }),
    AppPrefsThemeOps by AppPrefsThemeOpsImpl({ store }),
    AppPrefsSymbolOps by AppPrefsSymbolOpsImpl({ store }, onTransientLexiconDisabled) {

    constructor(
        onTransientLexiconDisabled: () -> Unit = {
            com.padkeyext.AppContainer.current.clipboardTransientLexicon.clear()
        }
    ) : this(AppPrefsCoreStore(), onTransientLexiconDisabled)

    constructor(
        sharedPreferences: SharedPreferences,
        onTransientLexiconDisabled: () -> Unit = {}
    ) : this(AppPrefsCoreStore(sharedPreferences), onTransientLexiconDisabled)

    val settings: StateFlow<PadKeySettings> get() = store.settings
    val softKeyboardSettings: StateFlow<SoftKeyboardSettingsSlice> get() = store.softKeyboardSettings
    val overlayPanelSettings: StateFlow<OverlayPanelSettingsSlice> get() = store.overlayPanelSettings
    val candidateBarSettings: StateFlow<CandidateBarSettingsSlice> get() = store.candidateBarSettings
    val keyTouchOffsetJsonFlow: StateFlow<String> get() = store.keyTouchOffsetJsonFlow

    fun init(context: Context) = store.init(context)

    fun init(sharedPreferences: SharedPreferences) = store.init(sharedPreferences)

    fun exportSettingsJson(
        s: PadKeySettings = store.current(),
        selection: BackupExportSelection = BackupExportSelection()
    ): JSONObject {
        val obj = AppPrefsSerialization.exportSettingsJson(s, selection)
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
        val imported = AppPrefsSerialization.importSettingsJson(obj, store.current(), store.prefs)
        val importedCatOrder = obj.optJSONArray("symbolCategoryOrder")?.let { arr ->
            buildList { for (i in 0 until arr.length()) add(arr.optInt(i, -1)) }.let { normalizeSymbolCategoryOrder(it) }
        } ?: imported.symbolCategoryOrder
        val importedGroupOrder = obj.optJSONArray("symbolGroupOrder")?.let { arr ->
            buildList {
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i).trim()
                    if (v.isNotEmpty()) add(v)
                }
            }.distinct()
        } ?: imported.symbolGroupOrder
        val freqKey = SymbolGroupKey.builtIn(SymbolRepository.CAT_FREQUENT)
        val importedHiddenGroups = obj.optJSONArray("hiddenSymbolGroups")
            ?.let { stringSetFromJsonArray(it) - freqKey } ?: imported.hiddenSymbolGroups
        val merged = imported.copy(
            fuzzyDisabledPairs = obj.optJSONArray("fuzzyDisabledPairs")?.let { stringSetFromJsonArray(it) } ?: imported.fuzzyDisabledPairs,
            enablePinyinTypoCorrection = if (obj.has("enablePinyinTypoCorrection")) obj.optBoolean("enablePinyinTypoCorrection", imported.enablePinyinTypoCorrection) else imported.enablePinyinTypoCorrection,
            enableSingleCharLearning = if (obj.has("enableSingleCharLearning")) obj.optBoolean("enableSingleCharLearning", imported.enableSingleCharLearning) else imported.enableSingleCharLearning,
            softLongPressDelayMs = if (obj.has("softLongPressDelayMs")) obj.optInt("softLongPressDelayMs", imported.softLongPressDelayMs).coerceIn(MIN_SOFT_LONG_PRESS_DELAY_MS, MAX_SOFT_LONG_PRESS_DELAY_MS) else imported.softLongPressDelayMs,
            disabledSoftHapticKinds = obj.optJSONArray("disabledSoftHapticKinds")?.let { stringSetFromJsonArray(it) } ?: imported.disabledSoftHapticKinds,
            enableEnglishAutoSpace = if (obj.has("enableEnglishAutoSpace")) obj.optBoolean("enableEnglishAutoSpace", imported.enableEnglishAutoSpace) else imported.enableEnglishAutoSpace,
            enableEnglishAutoCorrect = if (obj.has("enableEnglishAutoCorrect")) obj.optBoolean("enableEnglishAutoCorrect", imported.enableEnglishAutoCorrect) else imported.enableEnglishAutoCorrect,
            enableEnglishAutoCap = if (obj.has("enableEnglishAutoCap")) obj.optBoolean("enableEnglishAutoCap", imported.enableEnglishAutoCap) else imported.enableEnglishAutoCap,
            enableEnglishDoubleSpacePeriod = if (obj.has("enableEnglishDoubleSpacePeriod")) obj.optBoolean("enableEnglishDoubleSpacePeriod", imported.enableEnglishDoubleSpacePeriod) else imported.enableEnglishDoubleSpacePeriod,
            symbolCategoryOrder = importedCatOrder,
            symbolGroupOrder = importedGroupOrder,
            hiddenSymbolGroups = importedHiddenGroups
        )
        store.persistAndUpdate(
            {
                putStringSet(KEY_FUZZY_DISABLED_PAIRS, merged.fuzzyDisabledPairs)
                putBoolean(KEY_ENABLE_PINYIN_TYPO_CORRECTION, merged.enablePinyinTypoCorrection)
                putBoolean(KEY_ENABLE_SINGLE_CHAR_LEARNING, merged.enableSingleCharLearning)
                putInt(KEY_SOFT_LONG_PRESS_DELAY_MS, merged.softLongPressDelayMs)
                putStringSet(KEY_DISABLED_SOFT_HAPTIC_KINDS, merged.disabledSoftHapticKinds)
                putBoolean(KEY_ENGLISH_AUTO_SPACE, merged.enableEnglishAutoSpace)
                putBoolean(KEY_ENGLISH_AUTO_CORRECT, merged.enableEnglishAutoCorrect)
                putBoolean(KEY_ENGLISH_AUTO_CAP, merged.enableEnglishAutoCap)
                putBoolean(KEY_ENGLISH_DOUBLE_SPACE_PERIOD, merged.enableEnglishDoubleSpacePeriod)
                putString(KEY_SYMBOL_CATEGORY_ORDER, merged.symbolCategoryOrder.joinToString(","))
                putString(KEY_SYMBOL_GROUP_ORDER, merged.symbolGroupOrder.joinToString(","))
                putStringSet(KEY_HIDDEN_SYMBOL_GROUPS, merged.hiddenSymbolGroups)
            },
            { merged }
        )
    }

    private fun stringSetFromJsonArray(arr: JSONArray): Set<String> = buildSet {
        for (i in 0 until arr.length()) {
            val value = arr.optString(i).trim()
            if (value.isNotEmpty()) add(value)
        }
    }

    fun exportSoftLayoutProfileJson(s: PadKeySettings = store.current()): String =
        AppPrefsSerialization.exportSoftLayoutProfileJson(s)

    fun importSoftLayoutProfileJson(rawJson: String): Boolean {
        val updated = AppPrefsSerialization.importSoftLayoutProfileJson(rawJson, store.current(), store.prefs)
            ?: return false
        store.updateSettings { updated }
        return true
    }

    companion object :
        AppPrefsPinyinOps by AppPrefsPinyinOpsImpl({ com.padkeyext.AppContainer.current.appPrefs.store }),
        AppPrefsLayoutOps by AppPrefsLayoutOpsImpl({ com.padkeyext.AppContainer.current.appPrefs.store }),
        AppPrefsInteractionOps by AppPrefsInteractionOpsImpl({ com.padkeyext.AppContainer.current.appPrefs.store }),
        AppPrefsThemeOps by AppPrefsThemeOpsImpl({ com.padkeyext.AppContainer.current.appPrefs.store }),
        AppPrefsSymbolOps by AppPrefsSymbolOpsImpl({ com.padkeyext.AppContainer.current.appPrefs.store }) {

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
            'A' to "α", 'B' to "β", 'D' to "Δ", 'P' to "π", 'O' to "°",
            'C' to "℃", 'R' to "→", 'L' to "←", 'U' to "↑", 'J' to "↓"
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

        private val active: AppPrefs get() = com.padkeyext.AppContainer.current.appPrefs

        val settings: StateFlow<PadKeySettings> get() = active.settings
        val softKeyboardSettings: StateFlow<SoftKeyboardSettingsSlice> get() = active.softKeyboardSettings
        val overlayPanelSettings: StateFlow<OverlayPanelSettingsSlice> get() = active.overlayPanelSettings
        val candidateBarSettings: StateFlow<CandidateBarSettingsSlice> get() = active.candidateBarSettings
        val keyTouchOffsetJsonFlow: StateFlow<String> get() = active.keyTouchOffsetJsonFlow

        fun init(context: Context) = active.init(context)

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
            val defaultBuiltIns = DEFAULT_SYMBOL_CATEGORY_ORDER.map { SymbolGroupKey.builtIn(it) }
            val activeCustomKeys = customPrefixes
                .map { SymbolGroupKey.custom(it) }
                .filter { SymbolGroupKey.customPrefixOf(it) != null }
                .distinct()
            val activeCustomSet = activeCustomKeys.toHashSet()
            val builtInSet = defaultBuiltIns.toHashSet()

            val seeded = if (!rawOrder.isNullOrEmpty()) {
                rawOrder.map { it.trim() }.filter { it.isNotEmpty() }
            } else {
                normalizeSymbolCategoryOrder(legacyIntOrder).map { SymbolGroupKey.builtIn(it) }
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
                val legacyCustomTabKey = SymbolGroupKey.builtIn(SymbolRepository.CAT_CUSTOM)
                val insertIdx = result.indexOf(legacyCustomTabKey)
                if (insertIdx >= 0) result.addAll(insertIdx, missingCustoms) else result.addAll(missingCustoms)
            }
            return result
        }

        fun exportSettingsJson(
            s: PadKeySettings = active.store.current(),
            selection: BackupExportSelection = BackupExportSelection()
        ): JSONObject = active.exportSettingsJson(s, selection)

        fun importSettingsJson(obj: JSONObject) = active.importSettingsJson(obj)

        fun exportSoftLayoutProfileJson(s: PadKeySettings = active.store.current()): String =
            active.exportSoftLayoutProfileJson(s)

        fun importSoftLayoutProfileJson(rawJson: String): Boolean =
            active.importSoftLayoutProfileJson(rawJson)

        internal fun serializeCustomNextWordRulesJson(rules: Map<String, List<String>>): String =
            AppPrefsSerialization.serializeCustomNextWordRulesJson(rules)

        internal fun parseCustomNextWordRulesJson(raw: String?): Map<String, List<String>> =
            AppPrefsSerialization.parseCustomNextWordRulesJson(raw)

        internal fun serializeCustomThemePresetsJson(presets: List<CustomThemePreset>): String =
            AppPrefsSerialization.serializeCustomThemePresetsJson(presets)

        internal fun parseCustomThemePresetsJson(raw: String?): List<CustomThemePreset> =
            AppPrefsSerialization.parseCustomThemePresetsJson(raw)

        internal fun parseStringMapJson(raw: String?): Map<String, String> =
            AppPrefsSerialization.parseStringMapJson(raw)

        internal fun serializeStringMap(map: Map<String, String>): String =
            AppPrefsSerialization.serializeStringMap(map)
    }
}
