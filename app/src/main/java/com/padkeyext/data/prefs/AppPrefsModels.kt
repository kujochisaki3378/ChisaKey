package com.padkeyext.data.prefs

import android.view.KeyEvent
import com.padkeyext.data.pinyin.ShuangpinScheme

enum class TriggerHotkey(
    val id: String,
    val label: String,
    val isClipboardGroup: Boolean,
    val keyCode: Int,
    val requireAlt: Boolean,
    val requireCtrl: Boolean,
    val requireShift: Boolean,
    val requireMeta: Boolean
) {
    ALT_V("alt_v", "Alt + V", true, KeyEvent.KEYCODE_V, true, false, false, false),
    ALT_C("alt_c", "Alt + C", true, KeyEvent.KEYCODE_C, true, false, false, false),
    CTRL_SHIFT_V("ctrl_shift_v", "Ctrl + Shift + V", true, KeyEvent.KEYCODE_V, false, true, true, false),
    META_V("meta_v", "Win/Cmd + V", true, KeyEvent.KEYCODE_V, false, false, false, true),

    ALT_S("alt_s", "Alt + S", false, KeyEvent.KEYCODE_S, true, false, false, false),
    ALT_X("alt_x", "Alt + X", false, KeyEvent.KEYCODE_X, true, false, false, false),
    CTRL_SHIFT_S("ctrl_shift_s", "Ctrl + Shift + S", false, KeyEvent.KEYCODE_S, false, true, true, false),
    META_S("meta_s", "Win/Cmd + S", false, KeyEvent.KEYCODE_S, false, false, false, true);

    fun matches(event: KeyEvent): Boolean {
        return event.keyCode == keyCode &&
            event.isAltPressed == requireAlt &&
            event.isCtrlPressed == requireCtrl &&
            event.isShiftPressed == requireShift &&
            event.isMetaPressed == requireMeta
    }

    companion object {
        val clipboardOptions = entries.filter { it.isClipboardGroup }
        val symbolOptions = entries.filter { !it.isClipboardGroup }

        fun fromId(id: String?, fallback: TriggerHotkey): TriggerHotkey {
            return entries.firstOrNull { it.id == id } ?: fallback
        }
    }
}

enum class InputLanguage(val shortLabel: String) {
    CHINESE("中"),
    ENGLISH("EN"),
    JAPANESE("日")
}

enum class CandidatePositionMode(val id: String, val label: String) {
    SMART_FOLLOW("smart_follow", "智能跟随光标"),
    FIXED_BOTTOM("fixed_bottom", "固定屏幕底部");

    companion object {
        fun fromId(id: String?): CandidatePositionMode =
            entries.firstOrNull { it.id == id } ?: SMART_FOLLOW
    }
}

enum class CloudPinyinProvider(val id: String, val label: String) {
    AUTO("auto", "自动(百度优先)"),
    BAIDU("baidu", "仅百度"),
    GOOGLE("google", "仅Google");

    companion object {
        fun fromId(id: String?): CloudPinyinProvider =
            entries.firstOrNull { it.id == id } ?: AUTO
    }
}

enum class SoftToolbarItem(val id: String, val label: String) {
    SPLIT("split", "合拢 / 分体"),
    CLIPBOARD("clipboard", "剪贴板"),
    T9("t9", "布局切换"),
    EMOJI("emoji", "表情"),
    EDIT("edit", "⟨I⟩ 编辑"),
    WIDTH("width", "单侧宽度 -/+"),
    HEIGHT("height", "键高"),
    FLOATING("floating", "悬浮"),
    SETTINGS("settings", "快捷设置");

    companion object {
        val defaultOrderIds: List<String> = entries.map { it.id }

        fun fromId(id: String): SoftToolbarItem? = entries.firstOrNull { it.id == id }

        fun normalizeOrder(rawIds: List<String>): List<String> {
            val valid = rawIds.mapNotNull { fromId(it)?.id }.distinct()
            val missing = defaultOrderIds.filterNot { it in valid }
            return valid + missing
        }
    }
}

enum class PostDeleteMode(val code: Int, val label: String) {
    OFF(0, "普通删字"),
    CANDIDATES_ONLY(1, "仅出候选"),
    RESTORE_PINYIN(2, "还原拼音");

    companion object {
        fun fromCode(code: Int): PostDeleteMode = entries.firstOrNull { it.code == code } ?: CANDIDATES_ONLY
    }
}

enum class CursorGlideMode(val code: Int, val label: String) {
    SPACE_ONLY(0, "仅空格键"),
    FULL_KEYBOARD(1, "全键盘"),
    BOTTOM_BAR(3, "底部长条"),
    OFF(2, "关闭");

    companion object {
        fun fromCode(code: Int): CursorGlideMode = entries.firstOrNull { it.code == code } ?: FULL_KEYBOARD
    }
}

enum class ChineseKeyLayout(val id: String, val label: String, val shortLabel: String) {
    QWERTY_26("qwerty26", "26键", "26键"),
    COMPACT_18("compact18", "18键", "18键"),
    COMPACT_14("compact14", "14键", "14键"),
    T9_9("t9", "九键", "九键");

    companion object {
        fun fromId(id: String?): ChineseKeyLayout = entries.firstOrNull { it.id == id } ?: QWERTY_26
    }
}

enum class SoftBottomKey(val id: String, val label: String, val canHide: Boolean) {
    SYMBOL("symbol", "符", false),
    NUM123("num123", "123", false),
    COMMA("comma", "，", true),
    SPACE("space", "空格", false),
    PERIOD("period", "。", true),
    LANG("lang", "中/EN", false),
    ENTER("enter", "回车", false);

    companion object {
        val defaultOrderIds: List<String> = entries.map { it.id }

        fun fromId(id: String): SoftBottomKey? = entries.firstOrNull { it.id == id }

        fun normalizeOrder(rawIds: List<String>): List<String> {
            val valid = rawIds.mapNotNull { fromId(it)?.id }.distinct()
            val missing = defaultOrderIds.filterNot { it in valid }
            return valid + missing
        }

        fun normalizeHidden(rawIds: Set<String>): Set<String> =
            rawIds.filter { fromId(it)?.canHide == true }.toSet()
    }
}

enum class HwSoftKeyboardPolicy(val code: Int, val label: String) {
    AUTO_HIDE(0, "仅无物理键盘时"),
    SMART_ON_DEMAND(1, "智能按需切换"),
    ALWAYS_ALLOW(2, "始终允许弹出");

    companion object {
        fun fromCode(code: Int): HwSoftKeyboardPolicy = entries.firstOrNull { it.code == code } ?: SMART_ON_DEMAND
    }
}

enum class SoftHapticStrength(val code: Int, val label: String) {
    LIGHT(0, "轻柔"),
    STANDARD(1, "标准"),
    STRONG(2, "强劲");

    companion object {
        fun fromCode(code: Int): SoftHapticStrength = entries.firstOrNull { it.code == code } ?: STANDARD
    }
}

enum class SoftCapsLockMode(val code: Int, val label: String) {
    LONG_PRESS(0, "长按 Shift"),
    DOUBLE_TAP(1, "双击 Shift"),
    BOTH(2, "长按或双击");

    companion object {
        fun fromCode(code: Int): SoftCapsLockMode = entries.firstOrNull { it.code == code } ?: BOTH
    }
}

enum class SoftLetterLongPressMode(val code: Int, val label: String) {
    SUB_SYMBOL(0, "顶角符号"),
    UPPERCASE_LETTER(1, "对应大写字母"),
    OFF(2, "关闭"),
    POPUP_PICKER(3, "弹窗选符号/大写");

    companion object {
        fun fromCode(code: Int): SoftLetterLongPressMode = entries.firstOrNull { it.code == code } ?: SUB_SYMBOL
    }
}

enum class SoftOneHandedMode(val prefValue: String, val label: String) {
    OFF("off", "关"),
    LEFT("left", "左手"),
    RIGHT("right", "右手");

    companion object {
        fun fromPref(value: String?): SoftOneHandedMode =
            entries.firstOrNull { it.prefValue.equals(value, ignoreCase = true) } ?: OFF
    }
}

data class CustomThemePreset(
    val id: String,
    val name: String,
    val bgColor: Int,
    val keyColor: Int,
    val fnColor: Int,
    val accentColor: Int,
    val textColor: Int,
    val keyCornerDp: Int = 9
)

data class BackupExportSelection(
    val includeAppearance: Boolean = true,
    val includeSoftLayout: Boolean = true,
    val includeInputPrefs: Boolean = true,
    val includeHardwarePrefs: Boolean = true,
    val includeShortcuts: Boolean = true,
    val includeCustomWords: Boolean = true,
    val includeKaomojiAndSymbols: Boolean = true,
    val includeLearningHabits: Boolean = true
) {
    val hasAnySettings: Boolean
        get() = includeAppearance || includeSoftLayout || includeInputPrefs ||
            includeHardwarePrefs || includeShortcuts || includeKaomojiAndSymbols
    val hasAnything: Boolean
        get() = hasAnySettings || includeCustomWords || includeKaomojiAndSymbols || includeLearningHabits
}

data class SoftKeyboardOrientationProfile(
    val splitEnabled: Boolean,
    val splitHalfPercent: Int,
    val heightLevel: Int,
    val numpadLeft: Boolean,
    val floating: Boolean,
    val floatingAlign: Int,
    val symbolTrackpadReleaseToCommit: Boolean,
    val symbolTrackpadOnLeft: Boolean,
    val symbolSidebarWidthDp: Int,
    val symbolTrackpadWidthDp: Int,
    val chineseKeyLayout: ChineseKeyLayout = ChineseKeyLayout.QWERTY_26,
    val compactLeftSymbolRail: Boolean = true,
    val bottomChinEnabled: Boolean = true,
    val bottomChinHeightDp: Int = AppPrefs.DEFAULT_BOTTOM_CHIN_HEIGHT_DP,
    val bottomChinHorizontalPaddingDp: Int = AppPrefs.DEFAULT_BOTTOM_CHIN_HORIZ_PADDING_DP,
    val showNumberRow: Boolean = false,
    val pinnedPinyinRow: Boolean = false,
    val enableCandidateTrackpad: Boolean = true,
    val candidateTrackpadOnLeft: Boolean = false,
    val candidateTrackpadWidthDp: Int = AppPrefs.DEFAULT_CANDIDATE_TRACKPAD_WIDTH_DP,
    val bottomRowOrder: List<String> = SoftBottomKey.defaultOrderIds,
    val bottomRowHidden: Set<String> = emptySet()
)

data class PadKeySettings(
    val clipboardHotkey: TriggerHotkey = TriggerHotkey.ALT_V,
    val symbolHotkey: TriggerHotkey = TriggerHotkey.ALT_S,
    val ignoreSensitiveClips: Boolean = true,
    val ignoredPackages: Set<String> = AppPrefs.DEFAULT_IGNORED_PACKAGES,
    val enableSymbolLongPress: Boolean = true,
    val enableLetterLongPress: Boolean = false,
    val chinesePunctuation: Boolean = true,
    val fuzzyRetroflex: Boolean = true,
    val fuzzyNasal: Boolean = true,
    val fuzzyInitialNLFR: Boolean = false,
    val enableCloudPinyin: Boolean = false,
    val cloudPinyinProvider: CloudPinyinProvider = CloudPinyinProvider.AUTO,
    val enableEnglishPrediction: Boolean = true,
    val enablePinyinEmoji: Boolean = true,
    val autoSwitchImeWhenNoHardwareKeyboard: Boolean = false,
    val landscapeSoftProfile: SoftKeyboardOrientationProfile = AppPrefs.DEFAULT_LANDSCAPE_PROFILE,
    val portraitSoftProfile: SoftKeyboardOrientationProfile = AppPrefs.DEFAULT_PORTRAIT_PROFILE,
    val enableFlickUpSubLabel: Boolean = true,
    val enableSmartDigitPunct: Boolean = true,
    val enableAutoPairBrackets: Boolean = true,
    val enableAutoSpaceCjkLatin: Boolean = false,
    val enableAutoSpaceMathOperators: Boolean = false,
    val enableSoftHapticFeedback: Boolean = true,
    val enableSoftKeyPopup: Boolean = true,
    val softFloatingWidthLevel: Int = 1, // 0=small(310dp), 1=medium(360dp), 2=large(420dp)
    val softFloatingOpacityPercent: Int = 96, // 75..100
    val enableMixedCnEnInput: Boolean = true,
    val softToolbarOrder: List<String> = SoftToolbarItem.defaultOrderIds,
    val softToolbarHidden: Set<String> = emptySet(),
    val softToolbarAlign: Int = 0, // 0 = left, 1 = right, 2 = split both sides
    val enableShiftRightSwipeSelect: Boolean = true, // Scheme C
    val enableSplitSpaceSelect: Boolean = false,     // Scheme D
    val splitSpaceSelectOnRight: Boolean = false,    // false: left space selects; true: right space selects
    val enableTopBarClipboardSuggestion: Boolean = true,
    val enableClipboardTransientLexicon: Boolean = true,
    val letterLongPressMap: Map<Char, String> = AppPrefs.DEFAULT_LETTER_LONG_PRESS_MAP,
    override val kbThemeId: String = "system",
    override val kbThemeBgColor: Int = 0xFF14161B.toInt(),
    override val kbThemeKeyColor: Int = 0xFF2D3038.toInt(),
    override val kbThemeFnColor: Int = 0xFF22252D.toInt(),
    override val kbThemeAccentColor: Int = 0xFF3B82F6.toInt(),
    override val kbThemeTextColor: Int = 0xFFF2F4F8.toInt(),
    override val kbKeyCornerDp: Int = 9,
    val launcherIconStyle: String = "dark",
    val lastHotwordSyncTime: Long = 0L,
    val overlayWidthDp: Int = AppPrefs.DEFAULT_OVERLAY_WIDTH_DP,
    val overlayHeightDp: Int = AppPrefs.DEFAULT_OVERLAY_HEIGHT_DP,
    val overlayPosX: Int = Int.MIN_VALUE,
    val overlayPosY: Int = Int.MIN_VALUE,
    val candidatePositionMode: CandidatePositionMode = CandidatePositionMode.SMART_FOLLOW,
    val idlePillCompact: Boolean = true,
    val idlePillDockedRight: Boolean = true,
    val idlePillPosX: Int = Int.MIN_VALUE,
    val idlePillPosY: Int = Int.MIN_VALUE,
    // v1.3.0: Symbol panel same-side layout & phone optimizations & auto-learning dynamic hit targets
    val symbolTrackpadSameSideAsTabs: Boolean = false,
    val symbolShowTrackpadOnPhone: Boolean = false,
    val phoneClipboardPreviewExpanded: Boolean = false,
    val softBottomChinRightAction: String = AppPrefs.CHIN_ACTION_CLIPBOARD,
    val enableDynamicKeyHitTarget: Boolean = true,
    val enableDynamicKeyHitAutoLearn: Boolean = true,
    val keyTouchOffsetJson: String = "{}",
    // v1.4.0: Shuangpin, T9 Chinese 9-key, offline next-word prediction & post-delete correction
    val shuangpinScheme: ShuangpinScheme = ShuangpinScheme.OFF,
    val shuangpinDisplayRawKeys: Boolean = false,
    val enableNextWordPrediction: Boolean = true,
    val enablePostDeleteCorrection: Boolean = true,
    // v1.5.0: Soft/HW split prediction & delete correction, safe cursor glide, 14/18-key, deep customization
    val syncSoftHwInputSettings: Boolean = true,
    val enableHwIdleSuggestions: Boolean = true,
    val hwNextWordPrediction: Boolean = true,
    val softPostDeleteMode: PostDeleteMode = PostDeleteMode.CANDIDATES_ONLY,
    val hwPostDeleteMode: PostDeleteMode = PostDeleteMode.CANDIDATES_ONLY,
    val cursorGlideMode: CursorGlideMode = CursorGlideMode.FULL_KEYBOARD,
    val cursorGlideTriggerDp: Int = AppPrefs.DEFAULT_CURSOR_GLIDE_TRIGGER_DP,
    val softKeyFlickMap: Map<String, String> = emptyMap(),
    // v1.6.0: Split flick vs long-press, HW bar scale, smart HW/soft keyboard policy, graded haptics, onboarding
    val enableLongPressSubLabel: Boolean = true,
    val hwCandidateBarScalePercent: Int = AppPrefs.DEFAULT_HW_BAR_SCALE_PERCENT,
    val hwSoftKeyboardPolicy: HwSoftKeyboardPolicy = HwSoftKeyboardPolicy.SMART_ON_DEMAND,
    val softHapticStrength: SoftHapticStrength = SoftHapticStrength.STANDARD,
    val onboardingPlaygroundCompleted: Boolean = false,
    // v1.6.1: Minimalist spacebar graphic, chemical compound pinyin assist & on-demand domain dict packs
    val softSpacebarGraphic: Boolean = true,
    val enableChemPinyinSuggest: Boolean = true,
    val enabledExtDictPacks: Set<String> = emptySet(),
    // v1.6.3: Long-press pinned favorite symbols (ordered, newest pin first)
    val pinnedSymbols: List<String> = emptyList(),
    // v1.6.4: Force soft keyboard (ignore OEM ghost HW keyboard detection)
    val forceSoftKeyboardIgnoreHw: Boolean = false,
    // v1.7.0: Compatible haptic channel (CONTEXT_CLICK / LONG_PRESS for OriginOS 7 / custom ROMs)
    val softHapticCompatChannel: Boolean = false,
    // v1.7.0 Phase 1: Equal-width 5-5-5 split with optional inward-growing Y/T/B, split vertical raise,
    // and 0.25-core spatial touch guard
    val splitRepeatExtraMidlineKeys: Boolean = true,
    val splitVerticalRaiseDp: Int = 0,
    val enableSpatialTouchGuard: Boolean = true,
    // v1.7.1: Caps lock trigger mode, custom theme presets, symbol suggestion filter/demote/block
    val softCapsLockMode: SoftCapsLockMode = SoftCapsLockMode.BOTH,
    override val customThemePresets: List<CustomThemePreset> = emptyList(),
    val enableDirectSymbolSuggest: Boolean = true,
    val disabledSymbolSuggestCategories: Set<Int> = emptySet(),
    val blockedSuggestSymbols: Set<String> = emptySet(),
    val demotedSuggestSymbols: Set<String> = emptySet(),
    // v1.7.1 Batch 2: System day/night theme pairing, Chinese uppercase ergonomics, custom next-word prediction rules
    override val kbSystemLightThemeId: String = "light",
    override val kbSystemDarkThemeId: String = "dark",
    val cnShiftSingleTapCapsLock: Boolean = false,
    val softLetterLongPressMode: SoftLetterLongPressMode = SoftLetterLongPressMode.SUB_SYMBOL,
    val customNextWordRules: Map<String, List<String>> = emptyMap(),
    // v1.7.1 Batch 3: Person-name candidate filter & custom person names
    val hidePersonNameCandidates: Boolean = false,
    val customPersonNames: List<String> = emptyList(),
    // settings-s1: per-pair fuzzy gating, pinyin typo correction, single-char learning,
    // soft-keyboard long-press delay and per-kind haptic muting
    val fuzzyDisabledPairs: Set<String> = emptySet(),
    val enablePinyinTypoCorrection: Boolean = true,
    val enableSingleCharLearning: Boolean = true,
    val softLongPressDelayMs: Int = AppPrefs.DEFAULT_SOFT_LONG_PRESS_DELAY_MS,
    val disabledSoftHapticKinds: Set<String> = emptySet(),
    // v1.7.3: English input ergonomics + customizable symbol panel left-rail category order
    val enableEnglishAutoSpace: Boolean = true,
    val enableEnglishAutoCorrect: Boolean = true,
    val enableEnglishAutoCap: Boolean = true,
    val enableEnglishDoubleSpacePeriod: Boolean = true,
    val symbolCategoryOrder: List<Int> = AppPrefs.DEFAULT_SYMBOL_CATEGORY_ORDER,
    val symbolGroupOrder: List<String> = emptyList(),
    val hiddenSymbolGroups: Set<String> = emptySet(),
    val enableInlineComposing: Boolean = false,
    val enableTraditionalChinese: Boolean = false,
    val softPortraitOneHandedMode: SoftOneHandedMode = SoftOneHandedMode.OFF
) : ThemeSettingsSource {
    fun effectiveNextWordPrediction(isSoft: Boolean): Boolean =
        if (isSoft) enableNextWordPrediction
        else enableHwIdleSuggestions && (if (syncSoftHwInputSettings) enableNextWordPrediction else hwNextWordPrediction)

    fun effectivePostDeleteMode(isSoft: Boolean): PostDeleteMode =
        if (isSoft) softPostDeleteMode
        else if (!enableHwIdleSuggestions) PostDeleteMode.OFF
        else if (syncSoftHwInputSettings) softPostDeleteMode else hwPostDeleteMode

    fun effectiveChineseKeyLayout(isLandscape: Boolean): ChineseKeyLayout =
        softProfile(isLandscape).chineseKeyLayout

    fun effectiveCompactLeftSymbolRail(isLandscape: Boolean): Boolean =
        softProfile(isLandscape).compactLeftSymbolRail

    fun softProfile(isLandscape: Boolean): SoftKeyboardOrientationProfile =
        if (isLandscape) landscapeSoftProfile else portraitSoftProfile

    fun effectiveBottomChinEnabled(isLandscape: Boolean): Boolean = softProfile(isLandscape).bottomChinEnabled
    fun effectiveBottomChinHeightDp(isLandscape: Boolean): Int = softProfile(isLandscape).bottomChinHeightDp
    fun effectiveBottomChinHorizontalPaddingDp(isLandscape: Boolean): Int = softProfile(isLandscape).bottomChinHorizontalPaddingDp
    fun effectiveShowNumberRow(isLandscape: Boolean): Boolean = softProfile(isLandscape).showNumberRow
    fun effectivePinnedPinyinRow(isLandscape: Boolean): Boolean = softProfile(isLandscape).pinnedPinyinRow
    fun effectiveEnableCandidateTrackpad(isLandscape: Boolean): Boolean = softProfile(isLandscape).enableCandidateTrackpad
    fun effectiveCandidateTrackpadOnLeft(isLandscape: Boolean): Boolean = softProfile(isLandscape).candidateTrackpadOnLeft
    fun effectiveCandidateTrackpadWidthDp(isLandscape: Boolean): Int = softProfile(isLandscape).candidateTrackpadWidthDp
    fun effectiveBottomRowOrder(isLandscape: Boolean): List<String> = softProfile(isLandscape).bottomRowOrder
    fun effectiveBottomRowHidden(isLandscape: Boolean): Set<String> = softProfile(isLandscape).bottomRowHidden

    /**
     * Fine-grained fuzzy-pair gate: a pair is active only when its master group toggle is on and the
     * pair itself was not explicitly disabled via [fuzzyDisabledPairs]. Unknown ids are always off.
     */
    fun isFuzzyPairEnabled(pairId: String): Boolean {
        if (pairId in fuzzyDisabledPairs) return false
        return when (pairId) {
            "z_zh", "c_ch", "s_sh" -> fuzzyRetroflex
            "an_ang", "en_eng", "in_ing" -> fuzzyNasal
            "n_l", "f_h", "r_l" -> fuzzyInitialNLFR
            else -> false
        }
    }

    // Convenience accessors mapped to landscape profile for legacy call sites
    val softKeyboardSplitLandscape: Boolean get() = landscapeSoftProfile.splitEnabled
    val softKeyboardNumpadLeft: Boolean get() = landscapeSoftProfile.numpadLeft
    val softKeyboardSplitHalfPercent: Int get() = landscapeSoftProfile.splitHalfPercent
    val softKeyboardHeightLevel: Int get() = landscapeSoftProfile.heightLevel
    val softKeyboardFloating: Boolean get() = landscapeSoftProfile.floating
    val softKeyboardFloatingAlign: Int get() = landscapeSoftProfile.floatingAlign
    val symbolTrackpadReleaseToCommit: Boolean get() = landscapeSoftProfile.symbolTrackpadReleaseToCommit
    val symbolTrackpadOnLeft: Boolean get() = landscapeSoftProfile.symbolTrackpadOnLeft
    val symbolSidebarWidthDp: Int get() = landscapeSoftProfile.symbolSidebarWidthDp
    val symbolTrackpadWidthDp: Int get() = landscapeSoftProfile.symbolTrackpadWidthDp
}

/**
 * Read-only theme surface shared by [PadKeySettings] and the lightweight per-surface slices so
 * theme resolution can accept either the full settings object or a narrow slice.
 */
interface ThemeSettingsSource {
    val kbThemeId: String
    val kbThemeBgColor: Int
    val kbThemeKeyColor: Int
    val kbThemeFnColor: Int
    val kbThemeAccentColor: Int
    val kbThemeTextColor: Int
    val kbKeyCornerDp: Int
    val customThemePresets: List<CustomThemePreset>
    val kbSystemLightThemeId: String
    val kbSystemDarkThemeId: String
}

/**
 * Narrow settings slice consumed by the soft keyboard composable. Deliberately excludes
 * high-frequency-only fields (most importantly [PadKeySettings.keyTouchOffsetJson]) so learned
 * touch-offset writes never recompose the whole keyboard.
 */
data class SoftKeyboardSettingsSlice(
    override val kbThemeId: String,
    override val kbThemeBgColor: Int,
    override val kbThemeKeyColor: Int,
    override val kbThemeFnColor: Int,
    override val kbThemeAccentColor: Int,
    override val kbThemeTextColor: Int,
    override val kbKeyCornerDp: Int,
    override val customThemePresets: List<CustomThemePreset>,
    override val kbSystemLightThemeId: String,
    override val kbSystemDarkThemeId: String,
    val landscapeSoftProfile: SoftKeyboardOrientationProfile,
    val portraitSoftProfile: SoftKeyboardOrientationProfile,
    val enableFlickUpSubLabel: Boolean,
    val enableSoftHapticFeedback: Boolean,
    val enableSoftKeyPopup: Boolean,
    val softFloatingWidthLevel: Int,
    val softFloatingOpacityPercent: Int,
    val softToolbarOrder: List<String>,
    val softToolbarHidden: Set<String>,
    val softToolbarAlign: Int,
    val enableShiftRightSwipeSelect: Boolean,
    val enableSplitSpaceSelect: Boolean,
    val splitSpaceSelectOnRight: Boolean,
    val enableTopBarClipboardSuggestion: Boolean,
    val softBottomChinRightAction: String,
    val enableDynamicKeyHitTarget: Boolean,
    val enableDynamicKeyHitAutoLearn: Boolean,
    val cursorGlideMode: CursorGlideMode,
    val cursorGlideTriggerDp: Int,
    val softKeyFlickMap: Map<String, String>,
    val softSpacebarGraphic: Boolean,
    val softCapsLockMode: SoftCapsLockMode,
    val cnShiftSingleTapCapsLock: Boolean,
    val splitRepeatExtraMidlineKeys: Boolean,
    val splitVerticalRaiseDp: Int,
    val enableSpatialTouchGuard: Boolean,
    val softLetterLongPressMode: SoftLetterLongPressMode,
    val shuangpinScheme: ShuangpinScheme = ShuangpinScheme.OFF,
    val shuangpinDisplayRawKeys: Boolean = false,
    val softLongPressDelayMs: Int = AppPrefs.DEFAULT_SOFT_LONG_PRESS_DELAY_MS,
    val enableTraditionalChinese: Boolean = false,
    val fuzzyRetroflex: Boolean = true,
    val fuzzyNasal: Boolean = true,
    val fuzzyInitialNLFR: Boolean = false,
    val enableInlineComposing: Boolean = false,
    val chinesePunctuation: Boolean = true,
    val enableCloudPinyin: Boolean = false,
    val softPortraitOneHandedMode: SoftOneHandedMode = SoftOneHandedMode.OFF
) : ThemeSettingsSource {
    fun softProfile(isLandscape: Boolean): SoftKeyboardOrientationProfile =
        if (isLandscape) landscapeSoftProfile else portraitSoftProfile

    fun effectiveBottomChinEnabled(isLandscape: Boolean): Boolean = softProfile(isLandscape).bottomChinEnabled
    fun effectiveBottomChinHeightDp(isLandscape: Boolean): Int = softProfile(isLandscape).bottomChinHeightDp
    fun effectiveBottomChinHorizontalPaddingDp(isLandscape: Boolean): Int = softProfile(isLandscape).bottomChinHorizontalPaddingDp
    fun effectiveShowNumberRow(isLandscape: Boolean): Boolean = softProfile(isLandscape).showNumberRow
    fun effectivePinnedPinyinRow(isLandscape: Boolean): Boolean = softProfile(isLandscape).pinnedPinyinRow
    fun effectiveEnableCandidateTrackpad(isLandscape: Boolean): Boolean = softProfile(isLandscape).enableCandidateTrackpad
    fun effectiveCandidateTrackpadOnLeft(isLandscape: Boolean): Boolean = softProfile(isLandscape).candidateTrackpadOnLeft
    fun effectiveCandidateTrackpadWidthDp(isLandscape: Boolean): Int = softProfile(isLandscape).candidateTrackpadWidthDp
    fun effectiveBottomRowOrder(isLandscape: Boolean): List<String> = softProfile(isLandscape).bottomRowOrder
    fun effectiveBottomRowHidden(isLandscape: Boolean): Set<String> = softProfile(isLandscape).bottomRowHidden

    fun effectiveChineseKeyLayout(isLandscape: Boolean): ChineseKeyLayout =
        softProfile(isLandscape).chineseKeyLayout

    fun effectiveCompactLeftSymbolRail(isLandscape: Boolean): Boolean =
        softProfile(isLandscape).compactLeftSymbolRail
}

/**
 * Narrow settings slice consumed by the floating overlay panel.
 */
data class OverlayPanelSettingsSlice(
    override val kbThemeId: String,
    override val kbThemeBgColor: Int,
    override val kbThemeKeyColor: Int,
    override val kbThemeFnColor: Int,
    override val kbThemeAccentColor: Int,
    override val kbThemeTextColor: Int,
    override val kbKeyCornerDp: Int,
    override val customThemePresets: List<CustomThemePreset>,
    override val kbSystemLightThemeId: String,
    override val kbSystemDarkThemeId: String,
    val landscapeSoftProfile: SoftKeyboardOrientationProfile,
    val portraitSoftProfile: SoftKeyboardOrientationProfile,
    val cursorGlideMode: CursorGlideMode,
    val softBottomChinRightAction: String,
    val splitVerticalRaiseDp: Int,
    val symbolTrackpadSameSideAsTabs: Boolean,
    val symbolShowTrackpadOnPhone: Boolean,
    val phoneClipboardPreviewExpanded: Boolean,
    val symbolCategoryOrder: List<Int> = AppPrefs.DEFAULT_SYMBOL_CATEGORY_ORDER,
    val symbolGroupOrder: List<String> = emptyList(),
    val hiddenSymbolGroups: Set<String> = emptySet()
) : ThemeSettingsSource {
    fun softProfile(isLandscape: Boolean): SoftKeyboardOrientationProfile =
        if (isLandscape) landscapeSoftProfile else portraitSoftProfile

    fun effectiveBottomChinEnabled(isLandscape: Boolean): Boolean = softProfile(isLandscape).bottomChinEnabled
    fun effectiveBottomChinHeightDp(isLandscape: Boolean): Int = softProfile(isLandscape).bottomChinHeightDp
    fun effectiveBottomChinHorizontalPaddingDp(isLandscape: Boolean): Int = softProfile(isLandscape).bottomChinHorizontalPaddingDp
    fun effectiveShowNumberRow(isLandscape: Boolean): Boolean = softProfile(isLandscape).showNumberRow
    fun effectivePinnedPinyinRow(isLandscape: Boolean): Boolean = softProfile(isLandscape).pinnedPinyinRow
    fun effectiveEnableCandidateTrackpad(isLandscape: Boolean): Boolean = softProfile(isLandscape).enableCandidateTrackpad
    fun effectiveCandidateTrackpadOnLeft(isLandscape: Boolean): Boolean = softProfile(isLandscape).candidateTrackpadOnLeft
    fun effectiveCandidateTrackpadWidthDp(isLandscape: Boolean): Int = softProfile(isLandscape).candidateTrackpadWidthDp
    fun effectiveBottomRowOrder(isLandscape: Boolean): List<String> = softProfile(isLandscape).bottomRowOrder
    fun effectiveBottomRowHidden(isLandscape: Boolean): Set<String> = softProfile(isLandscape).bottomRowHidden

    fun effectiveChineseKeyLayout(isLandscape: Boolean): ChineseKeyLayout =
        softProfile(isLandscape).chineseKeyLayout
}

fun PadKeySettings.toSoftKeyboardSlice(): SoftKeyboardSettingsSlice = SoftKeyboardSettingsSlice(
    kbThemeId = kbThemeId,
    kbThemeBgColor = kbThemeBgColor,
    kbThemeKeyColor = kbThemeKeyColor,
    kbThemeFnColor = kbThemeFnColor,
    kbThemeAccentColor = kbThemeAccentColor,
    kbThemeTextColor = kbThemeTextColor,
    kbKeyCornerDp = kbKeyCornerDp,
    customThemePresets = customThemePresets,
    kbSystemLightThemeId = kbSystemLightThemeId,
    kbSystemDarkThemeId = kbSystemDarkThemeId,
    landscapeSoftProfile = landscapeSoftProfile,
    portraitSoftProfile = portraitSoftProfile,
    enableFlickUpSubLabel = enableFlickUpSubLabel,
    enableSoftHapticFeedback = enableSoftHapticFeedback,
    enableSoftKeyPopup = enableSoftKeyPopup,
    softFloatingWidthLevel = softFloatingWidthLevel,
    softFloatingOpacityPercent = softFloatingOpacityPercent,
    softToolbarOrder = softToolbarOrder,
    softToolbarHidden = softToolbarHidden,
    softToolbarAlign = softToolbarAlign,
    enableShiftRightSwipeSelect = enableShiftRightSwipeSelect,
    enableSplitSpaceSelect = enableSplitSpaceSelect,
    splitSpaceSelectOnRight = splitSpaceSelectOnRight,
    enableTopBarClipboardSuggestion = enableTopBarClipboardSuggestion,
    softBottomChinRightAction = softBottomChinRightAction,
    enableDynamicKeyHitTarget = enableDynamicKeyHitTarget,
    enableDynamicKeyHitAutoLearn = enableDynamicKeyHitAutoLearn,
    cursorGlideMode = cursorGlideMode,
    cursorGlideTriggerDp = cursorGlideTriggerDp,
    softKeyFlickMap = softKeyFlickMap,
    softSpacebarGraphic = softSpacebarGraphic,
    softCapsLockMode = softCapsLockMode,
    cnShiftSingleTapCapsLock = cnShiftSingleTapCapsLock,
    splitRepeatExtraMidlineKeys = splitRepeatExtraMidlineKeys,
    splitVerticalRaiseDp = splitVerticalRaiseDp,
    enableSpatialTouchGuard = enableSpatialTouchGuard,
    softLetterLongPressMode = softLetterLongPressMode,
    shuangpinScheme = shuangpinScheme,
    shuangpinDisplayRawKeys = shuangpinDisplayRawKeys,
    softLongPressDelayMs = softLongPressDelayMs,
    enableTraditionalChinese = enableTraditionalChinese,
    fuzzyRetroflex = fuzzyRetroflex,
    fuzzyNasal = fuzzyNasal,
    fuzzyInitialNLFR = fuzzyInitialNLFR,
    enableInlineComposing = enableInlineComposing,
    chinesePunctuation = chinesePunctuation,
    enableCloudPinyin = enableCloudPinyin,
    softPortraitOneHandedMode = softPortraitOneHandedMode
)

/**
 * Narrow settings slice consumed by candidate bar, idle pill and idle drawer composables.
 * Excludes high-frequency or unrelated fields so unrelated writes never recompose the floating bars.
 */
data class CandidateBarSettingsSlice(
    override val kbThemeId: String,
    override val kbThemeBgColor: Int,
    override val kbThemeKeyColor: Int,
    override val kbThemeFnColor: Int,
    override val kbThemeAccentColor: Int,
    override val kbThemeTextColor: Int,
    override val kbKeyCornerDp: Int,
    override val customThemePresets: List<CustomThemePreset>,
    override val kbSystemLightThemeId: String,
    override val kbSystemDarkThemeId: String,
    val hwCandidateBarScalePercent: Int = AppPrefs.DEFAULT_HW_BAR_SCALE_PERCENT,
    val shuangpinScheme: ShuangpinScheme = ShuangpinScheme.OFF,
    val shuangpinDisplayRawKeys: Boolean = false,
    val enableTraditionalChinese: Boolean = false
) : ThemeSettingsSource

fun PadKeySettings.toCandidateBarSlice(): CandidateBarSettingsSlice = CandidateBarSettingsSlice(
    kbThemeId = kbThemeId,
    kbThemeBgColor = kbThemeBgColor,
    kbThemeKeyColor = kbThemeKeyColor,
    kbThemeFnColor = kbThemeFnColor,
    kbThemeAccentColor = kbThemeAccentColor,
    kbThemeTextColor = kbThemeTextColor,
    kbKeyCornerDp = kbKeyCornerDp,
    customThemePresets = customThemePresets,
    kbSystemLightThemeId = kbSystemLightThemeId,
    kbSystemDarkThemeId = kbSystemDarkThemeId,
    hwCandidateBarScalePercent = hwCandidateBarScalePercent,
    shuangpinScheme = shuangpinScheme,
    shuangpinDisplayRawKeys = shuangpinDisplayRawKeys,
    enableTraditionalChinese = enableTraditionalChinese
)

fun PadKeySettings.toOverlayPanelSlice(): OverlayPanelSettingsSlice = OverlayPanelSettingsSlice(
    kbThemeId = kbThemeId,
    kbThemeBgColor = kbThemeBgColor,
    kbThemeKeyColor = kbThemeKeyColor,
    kbThemeFnColor = kbThemeFnColor,
    kbThemeAccentColor = kbThemeAccentColor,
    kbThemeTextColor = kbThemeTextColor,
    kbKeyCornerDp = kbKeyCornerDp,
    customThemePresets = customThemePresets,
    kbSystemLightThemeId = kbSystemLightThemeId,
    kbSystemDarkThemeId = kbSystemDarkThemeId,
    landscapeSoftProfile = landscapeSoftProfile,
    portraitSoftProfile = portraitSoftProfile,
    cursorGlideMode = cursorGlideMode,
    softBottomChinRightAction = softBottomChinRightAction,
    splitVerticalRaiseDp = splitVerticalRaiseDp,
    symbolTrackpadSameSideAsTabs = symbolTrackpadSameSideAsTabs,
    symbolShowTrackpadOnPhone = symbolShowTrackpadOnPhone,
    phoneClipboardPreviewExpanded = phoneClipboardPreviewExpanded,
    symbolCategoryOrder = symbolCategoryOrder,
    symbolGroupOrder = symbolGroupOrder,
    hiddenSymbolGroups = hiddenSymbolGroups
)
