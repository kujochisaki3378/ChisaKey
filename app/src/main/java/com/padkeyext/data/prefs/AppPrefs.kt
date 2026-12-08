package com.padkeyext.data.prefs

import android.content.Context
import android.content.SharedPreferences
import android.view.KeyEvent
import com.padkeyext.data.pinyin.ShuangpinScheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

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

enum class SoftToolbarItem(val id: String, val label: String) {
    SPLIT("split", "合拢 / 分体"),
    CLIPBOARD("clipboard", "剪贴板"),
    T9("t9", "布局切换"),
    EMOJI("emoji", "表情"),
    EDIT("edit", "⟨I⟩ 编辑"),
    WIDTH("width", "单侧宽度 -/+"),
    HEIGHT("height", "键高"),
    FLOATING("floating", "悬浮");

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
    val includeKaomojiAndSymbols: Boolean = true
) {
    val hasAnySettings: Boolean
        get() = includeAppearance || includeSoftLayout || includeInputPrefs ||
            includeHardwarePrefs || includeShortcuts || includeKaomojiAndSymbols
    val hasAnything: Boolean
        get() = hasAnySettings || includeCustomWords || includeKaomojiAndSymbols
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
    val compactLeftSymbolRail: Boolean = true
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
    val enableCloudPinyin: Boolean = true,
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
    val enableCandidateTrackpad: Boolean = true,
    val candidateTrackpadOnLeft: Boolean = false,
    val candidateTrackpadWidthDp: Int = AppPrefs.DEFAULT_CANDIDATE_TRACKPAD_WIDTH_DP,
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
    val letterLongPressMap: Map<Char, String> = AppPrefs.DEFAULT_LETTER_LONG_PRESS_MAP,
    val kbThemeId: String = "system",
    val kbThemeBgColor: Int = 0xFF14161B.toInt(),
    val kbThemeKeyColor: Int = 0xFF2D3038.toInt(),
    val kbThemeFnColor: Int = 0xFF22252D.toInt(),
    val kbThemeAccentColor: Int = 0xFF3B82F6.toInt(),
    val kbThemeTextColor: Int = 0xFFF2F4F8.toInt(),
    val kbKeyCornerDp: Int = 9,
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
    val softKeyboardBottomChinEnabled: Boolean = true,
    val softKeyboardBottomChinHeightDp: Int = AppPrefs.DEFAULT_BOTTOM_CHIN_HEIGHT_DP,
    val softBottomChinRightAction: String = AppPrefs.CHIN_ACTION_CLIPBOARD,
    val enableDynamicKeyHitTarget: Boolean = true,
    val enableDynamicKeyHitAutoLearn: Boolean = true,
    val keyTouchOffsetJson: String = "{}",
    // v1.4.0: Shuangpin, T9 Chinese 9-key, offline next-word prediction & post-delete correction
    val shuangpinScheme: ShuangpinScheme = ShuangpinScheme.OFF,
    val enableChineseT9: Boolean = false,
    val enableNextWordPrediction: Boolean = true,
    val enablePostDeleteCorrection: Boolean = true,
    // v1.5.0: Soft/HW split prediction & delete correction, safe cursor glide, 14/18-key, deep customization
    val syncSoftHwInputSettings: Boolean = true,
    val hwNextWordPrediction: Boolean = true,
    val softPostDeleteMode: PostDeleteMode = PostDeleteMode.CANDIDATES_ONLY,
    val hwPostDeleteMode: PostDeleteMode = PostDeleteMode.CANDIDATES_ONLY,
    val cursorGlideMode: CursorGlideMode = CursorGlideMode.FULL_KEYBOARD,
    val cursorGlideTriggerDp: Int = AppPrefs.DEFAULT_CURSOR_GLIDE_TRIGGER_DP,
    val chineseKeyLayout: ChineseKeyLayout = ChineseKeyLayout.QWERTY_26,
    val softShowNumberRow: Boolean = false,
    val softKeyFlickMap: Map<String, String> = emptyMap(),
    val softBottomRowOrder: List<String> = SoftBottomKey.defaultOrderIds,
    val softBottomRowHidden: Set<String> = emptySet(),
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
    // v1.6.4: Force soft keyboard (ignore OEM ghost HW keyboard detection) & customizable bottom chin inset
    val forceSoftKeyboardIgnoreHw: Boolean = false,
    val softBottomChinHorizontalPaddingDp: Int = AppPrefs.DEFAULT_BOTTOM_CHIN_HORIZ_PADDING_DP,
    // v1.7.0: Compatible haptic channel (CONTEXT_CLICK / LONG_PRESS for OriginOS 7 / custom ROMs)
    val softHapticCompatChannel: Boolean = false,
    // v1.7.0 Phase 1: Equal-width 5-5-5 split with optional inward-growing Y/T/B, split vertical raise,
    // 14/18-key left quick symbol rail, and 0.25-core spatial touch guard
    val splitRepeatExtraMidlineKeys: Boolean = true,
    val splitVerticalRaiseDp: Int = 0,
    val compactLeftSymbolRail: Boolean = true,
    val enableSpatialTouchGuard: Boolean = true,
    // v1.7.1: Caps lock trigger mode, custom theme presets, symbol suggestion filter/demote/block, pinned pinyin row
    val softCapsLockMode: SoftCapsLockMode = SoftCapsLockMode.BOTH,
    val customThemePresets: List<CustomThemePreset> = emptyList(),
    val enableDirectSymbolSuggest: Boolean = true,
    val disabledSymbolSuggestCategories: Set<Int> = emptySet(),
    val blockedSuggestSymbols: Set<String> = emptySet(),
    val demotedSuggestSymbols: Set<String> = emptySet(),
    val softPinnedPinyinRow: Boolean = false
) {
    fun effectiveNextWordPrediction(isSoft: Boolean): Boolean =
        if (syncSoftHwInputSettings || isSoft) enableNextWordPrediction else hwNextWordPrediction

    fun effectivePostDeleteMode(isSoft: Boolean): PostDeleteMode =
        if (syncSoftHwInputSettings || isSoft) softPostDeleteMode else hwPostDeleteMode

    fun effectiveChineseKeyLayout(): ChineseKeyLayout =
        if (chineseKeyLayout != ChineseKeyLayout.QWERTY_26) chineseKeyLayout
        else if (enableChineseT9) ChineseKeyLayout.T9_9
        else ChineseKeyLayout.QWERTY_26

    fun effectiveChineseKeyLayout(isLandscape: Boolean): ChineseKeyLayout =
        softProfile(isLandscape).chineseKeyLayout

    fun effectiveCompactLeftSymbolRail(isLandscape: Boolean): Boolean =
        softProfile(isLandscape).compactLeftSymbolRail

    fun softProfile(isLandscape: Boolean): SoftKeyboardOrientationProfile =
        if (isLandscape) landscapeSoftProfile else portraitSoftProfile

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
    const val CHIN_ACTION_CLIPBOARD = "clipboard"
    const val CHIN_ACTION_EMOJI = "emoji"
    const val CHIN_ACTION_SYMBOL = "symbol"
    const val CHIN_ACTION_EDIT = "edit"
    const val CHIN_ACTION_NONE = "none"
    val VALID_CHIN_ACTIONS = setOf(CHIN_ACTION_CLIPBOARD, CHIN_ACTION_EMOJI, CHIN_ACTION_SYMBOL, CHIN_ACTION_EDIT, CHIN_ACTION_NONE)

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

    private const val PREF_NAME = "padkeyext_prefs"
    private const val KEY_CLIPBOARD_HOTKEY = "clipboard_hotkey"
    private const val KEY_SYMBOL_HOTKEY = "symbol_hotkey"
    private const val KEY_IGNORE_SENSITIVE = "ignore_sensitive"
    private const val KEY_IGNORED_PACKAGES = "ignored_packages"
    private const val KEY_SYMBOL_LONG_PRESS = "symbol_long_press"
    private const val KEY_LETTER_LONG_PRESS = "letter_long_press"
    private const val KEY_CHINESE_PUNCT = "chinese_punctuation"
    private const val KEY_FUZZY_RETROFLEX = "fuzzy_retroflex"
    private const val KEY_FUZZY_NASAL = "fuzzy_nasal"
    private const val KEY_FUZZY_NLFR = "fuzzy_nlfr"
    private const val KEY_CLOUD_PINYIN = "cloud_pinyin"
    private const val KEY_ENGLISH_PREDICTION = "english_prediction"
    private const val KEY_PINYIN_EMOJI = "pinyin_emoji"
    private const val KEY_AUTO_SWITCH_NO_HW_KB = "auto_switch_ime_no_hw_kb"
    private const val KEY_SOFT_KB_SPLIT_LANDSCAPE = "soft_kb_split_landscape"
    private const val KEY_SOFT_KB_NUMPAD_LEFT = "soft_kb_numpad_left"
    private const val KEY_SOFT_KB_SPLIT_HALF_PCT = "soft_kb_split_half_pct"
    private const val KEY_SOFT_KB_HEIGHT_LEVEL = "soft_kb_height_level"
    private const val KEY_SOFT_KB_FLOATING = "soft_kb_floating"
    private const val KEY_SOFT_KB_FLOATING_ALIGN = "soft_kb_floating_align"
    private const val KEY_PORTRAIT_SPLIT = "portrait_soft_kb_split"
    private const val KEY_PORTRAIT_NUMPAD_LEFT = "portrait_soft_kb_numpad_left"
    private const val KEY_PORTRAIT_SPLIT_HALF_PCT = "portrait_soft_kb_split_half_pct"
    private const val KEY_PORTRAIT_HEIGHT_LEVEL = "portrait_soft_kb_height_level"
    private const val KEY_PORTRAIT_FLOATING = "portrait_soft_kb_floating"
    private const val KEY_PORTRAIT_FLOATING_ALIGN = "portrait_soft_kb_floating_align"
    private const val KEY_PORTRAIT_SYM_RELEASE_COMMIT = "portrait_sym_trackpad_release_commit"
    private const val KEY_PORTRAIT_SYM_ON_LEFT = "portrait_sym_trackpad_on_left"
    private const val KEY_PORTRAIT_SYM_SIDEBAR_W = "portrait_sym_sidebar_width_dp"
    private const val KEY_PORTRAIT_SYM_TRACKPAD_W = "portrait_sym_trackpad_width_dp"
    private const val KEY_ENABLE_FLICK_UP_SUB = "enable_flick_up_sub"
    private const val KEY_ENABLE_SMART_DIGIT_PUNCT = "enable_smart_digit_punct"
    private const val KEY_ENABLE_AUTO_PAIR = "enable_auto_pair_brackets"
    private const val KEY_ENABLE_AUTO_SPACE_CJK_LATIN = "enable_auto_space_cjk_latin"
    private const val KEY_ENABLE_AUTO_SPACE_MATH_OPS = "enable_auto_space_math_ops"
    private const val KEY_ENABLE_CANDIDATE_TRACKPAD = "enable_candidate_trackpad"
    private const val KEY_CANDIDATE_TRACKPAD_ON_LEFT = "candidate_trackpad_on_left"
    private const val KEY_CANDIDATE_TRACKPAD_WIDTH_DP = "candidate_trackpad_width_dp"
    private const val KEY_ENABLE_SOFT_HAPTIC = "enable_soft_haptic"
    private const val KEY_ENABLE_SOFT_KEY_POPUP = "enable_soft_key_popup"
    private const val KEY_SOFT_FLOATING_WIDTH_LEVEL = "soft_floating_width_level"
    private const val KEY_SOFT_FLOATING_OPACITY_PCT = "soft_floating_opacity_pct"
    private const val KEY_ENABLE_MIXED_CN_EN = "enable_mixed_cn_en"
    private const val KEY_SOFT_TOOLBAR_ORDER = "soft_toolbar_order"
    private const val KEY_SOFT_TOOLBAR_HIDDEN = "soft_toolbar_hidden"
    private const val KEY_SOFT_TOOLBAR_ALIGN = "soft_toolbar_align"
    private const val KEY_ENABLE_SHIFT_RIGHT_SWIPE_SELECT = "enable_shift_right_swipe_select"
    private const val KEY_ENABLE_SPLIT_SPACE_SELECT = "enable_split_space_select"
    private const val KEY_SPLIT_SPACE_SELECT_ON_RIGHT = "split_space_select_on_right"
    private const val KEY_ENABLE_TOPBAR_CLIP_SUGGESTION = "enable_topbar_clip_suggestion"
    private const val KEY_LETTER_LONG_PRESS_MAP = "letter_long_press_map_json"
    private const val KEY_KB_THEME_ID = "kb_theme_id"
    private const val KEY_KB_THEME_BG = "kb_theme_bg"
    private const val KEY_KB_THEME_KEY = "kb_theme_key"
    private const val KEY_KB_THEME_FN = "kb_theme_fn"
    private const val KEY_KB_THEME_ACCENT = "kb_theme_accent"
    private const val KEY_KB_THEME_TEXT = "kb_theme_text"
    private const val KEY_KB_KEY_CORNER_DP = "kb_key_corner_dp"
    private const val KEY_LAUNCHER_ICON_STYLE = "launcher_icon_style"
    private const val KEY_SYMBOL_TRACKPAD_RELEASE_COMMIT = "symbol_trackpad_release_commit"
    private const val KEY_SYMBOL_TRACKPAD_ON_LEFT = "symbol_trackpad_on_left"
    private const val KEY_SYMBOL_SIDEBAR_WIDTH_DP = "symbol_sidebar_width_dp"
    private const val KEY_SYMBOL_TRACKPAD_WIDTH_DP = "symbol_trackpad_width_dp"
    private const val KEY_HOTWORD_SYNC_TIME = "hotword_sync_time"
    private const val KEY_OVERLAY_WIDTH = "overlay_width_dp"
    private const val KEY_OVERLAY_HEIGHT = "overlay_height_dp"
    private const val KEY_OVERLAY_POS_X = "overlay_pos_x"
    private const val KEY_OVERLAY_POS_Y = "overlay_pos_y"
    private const val KEY_CANDIDATE_POS_MODE = "candidate_position_mode"
    private const val KEY_IDLE_PILL_COMPACT = "idle_pill_compact"
    private const val KEY_IDLE_PILL_DOCKED_RIGHT = "idle_pill_docked_right"
    private const val KEY_IDLE_PILL_POS_X = "idle_pill_pos_x"
    private const val KEY_IDLE_PILL_POS_Y = "idle_pill_pos_y"
    private const val KEY_SYM_TRACKPAD_SAME_SIDE = "symbol_trackpad_same_side"
    private const val KEY_SYM_SHOW_TRACKPAD_PHONE = "symbol_show_trackpad_phone"
    private const val KEY_PHONE_CLIP_PREVIEW_EXPANDED = "phone_clip_preview_expanded"
    private const val KEY_SOFT_BOTTOM_CHIN_ENABLED = "soft_bottom_chin_enabled"
    private const val KEY_SOFT_BOTTOM_CHIN_HEIGHT_DP = "soft_bottom_chin_height_dp"
    private const val KEY_SOFT_BOTTOM_CHIN_RIGHT_ACTION = "soft_bottom_chin_right_action"
    private const val KEY_ENABLE_DYNAMIC_KEY_HIT = "enable_dynamic_key_hit"
    private const val KEY_ENABLE_DYNAMIC_KEY_AUTOLEARN = "enable_dynamic_key_autolearn"
    private const val KEY_TOUCH_OFFSET_JSON = "key_touch_offset_json"
    private const val KEY_SHUANGPIN_SCHEME = "shuangpin_scheme"
    private const val KEY_ENABLE_CHINESE_T9 = "enable_chinese_t9"
    private const val KEY_ENABLE_NEXT_WORD_PREDICTION = "enable_next_word_prediction"
    private const val KEY_ENABLE_POST_DELETE_CORRECTION = "enable_post_delete_correction"
    private const val KEY_SYNC_SOFT_HW_INPUT = "sync_soft_hw_input_settings"
    private const val KEY_HW_NEXT_WORD_PREDICTION = "hw_next_word_prediction"
    private const val KEY_SOFT_POST_DELETE_MODE = "soft_post_delete_mode"
    private const val KEY_HW_POST_DELETE_MODE = "hw_post_delete_mode"
    private const val KEY_CURSOR_GLIDE_MODE = "cursor_glide_mode"
    private const val KEY_CURSOR_GLIDE_TRIGGER_DP = "cursor_glide_trigger_dp"
    private const val KEY_CHINESE_KEY_LAYOUT = "chinese_key_layout"
    private const val KEY_SOFT_SHOW_NUMBER_ROW = "soft_show_number_row"
    private const val KEY_SOFT_KEY_FLICK_MAP = "soft_key_flick_map_json"
    private const val KEY_SOFT_BOTTOM_ROW_ORDER = "soft_bottom_row_order"
    private const val KEY_SOFT_BOTTOM_ROW_HIDDEN = "soft_bottom_row_hidden"
    private const val KEY_ENABLE_LONG_PRESS_SUB = "enable_long_press_sub"
    private const val KEY_HW_BAR_SCALE_PERCENT = "hw_bar_scale_percent"
    private const val KEY_HW_SOFT_KB_POLICY = "hw_soft_kb_policy"
    private const val KEY_SOFT_HAPTIC_STRENGTH = "soft_haptic_strength"
    private const val KEY_ONBOARDING_PLAYGROUND_DONE = "onboarding_playground_done"
    private const val KEY_SOFT_SPACEBAR_GRAPHIC = "soft_spacebar_graphic"
    private const val KEY_ENABLE_CHEM_PINYIN_SUGGEST = "enable_chem_pinyin_suggest"
    private const val KEY_ENABLED_EXT_DICT_PACKS = "enabled_ext_dict_packs"
    private const val KEY_PINNED_SYMBOLS = "pinned_symbols_tsv"
    private const val KEY_FORCE_SOFT_IGNORE_HW = "force_soft_keyboard_ignore_hw"
    private const val KEY_SOFT_BOTTOM_CHIN_HORIZ_PADDING_DP = "soft_bottom_chin_horiz_padding_dp"
    private const val KEY_SOFT_HAPTIC_COMPAT_CHANNEL = "soft_haptic_compat_channel"
    private const val KEY_SPLIT_REPEAT_EXTRA_MIDLINE = "split_repeat_extra_midline_keys"
    private const val KEY_SPLIT_VERTICAL_RAISE_DP = "split_vertical_raise_dp"
    private const val KEY_COMPACT_LEFT_SYMBOL_RAIL = "compact_left_symbol_rail"
    private const val KEY_ENABLE_SPATIAL_TOUCH_GUARD = "enable_spatial_touch_guard"
    private const val KEY_LANDSCAPE_CHINESE_LAYOUT = "landscape_chinese_key_layout"
    private const val KEY_PORTRAIT_CHINESE_LAYOUT = "portrait_chinese_key_layout"
    private const val KEY_LANDSCAPE_COMPACT_RAIL = "landscape_compact_left_symbol_rail"
    private const val KEY_PORTRAIT_COMPACT_RAIL = "portrait_compact_left_symbol_rail"
    private const val KEY_SOFT_CAPS_LOCK_MODE = "soft_caps_lock_mode"
    private const val KEY_CUSTOM_THEME_PRESETS = "custom_theme_presets_json"
    private const val KEY_ENABLE_DIRECT_SYMBOL_SUGGEST = "enable_direct_symbol_suggest"
    private const val KEY_DISABLED_SYMBOL_SUGGEST_CATS = "disabled_symbol_suggest_cats"
    private const val KEY_BLOCKED_SUGGEST_SYMBOLS = "blocked_suggest_symbols"
    private const val KEY_DEMOTED_SUGGEST_SYMBOLS = "demoted_suggest_symbols"
    private const val KEY_SOFT_PINNED_PINYIN_ROW = "soft_pinned_pinyin_row"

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

    fun init(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs != null) return
            val sp = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            prefs = sp
            val legacyLayout = run {
                val savedLayout = sp.getString(KEY_CHINESE_KEY_LAYOUT, null)
                if (savedLayout != null) {
                    ChineseKeyLayout.fromId(savedLayout)
                } else if (sp.getBoolean(KEY_ENABLE_CHINESE_T9, false)) {
                    ChineseKeyLayout.T9_9
                } else {
                    ChineseKeyLayout.QWERTY_26
                }
            }
            val legacyRail = sp.getBoolean(KEY_COMPACT_LEFT_SYMBOL_RAIL, true)
            val landLayout = sp.getString(KEY_LANDSCAPE_CHINESE_LAYOUT, null)
                ?.let { ChineseKeyLayout.fromId(it) } ?: legacyLayout
            val portLayout = sp.getString(KEY_PORTRAIT_CHINESE_LAYOUT, null)
                ?.let { ChineseKeyLayout.fromId(it) } ?: legacyLayout
            val landRail = if (sp.contains(KEY_LANDSCAPE_COMPACT_RAIL)) {
                sp.getBoolean(KEY_LANDSCAPE_COMPACT_RAIL, DEFAULT_LANDSCAPE_PROFILE.compactLeftSymbolRail)
            } else {
                legacyRail
            }
            val portRail = if (sp.contains(KEY_PORTRAIT_COMPACT_RAIL)) {
                sp.getBoolean(KEY_PORTRAIT_COMPACT_RAIL, DEFAULT_PORTRAIT_PROFILE.compactLeftSymbolRail)
            } else {
                DEFAULT_PORTRAIT_PROFILE.compactLeftSymbolRail
            }
            _settings.value = PadKeySettings(
                clipboardHotkey = TriggerHotkey.fromId(
                    sp.getString(KEY_CLIPBOARD_HOTKEY, null),
                    TriggerHotkey.ALT_V
                ),
                symbolHotkey = TriggerHotkey.fromId(
                    sp.getString(KEY_SYMBOL_HOTKEY, null),
                    TriggerHotkey.ALT_S
                ),
                ignoreSensitiveClips = sp.getBoolean(KEY_IGNORE_SENSITIVE, true),
                ignoredPackages = sp.getStringSet(KEY_IGNORED_PACKAGES, DEFAULT_IGNORED_PACKAGES)?.toSet()
                    ?: DEFAULT_IGNORED_PACKAGES,
                enableSymbolLongPress = sp.getBoolean(KEY_SYMBOL_LONG_PRESS, true),
                enableLetterLongPress = sp.getBoolean(KEY_LETTER_LONG_PRESS, false),
                chinesePunctuation = sp.getBoolean(KEY_CHINESE_PUNCT, true),
                fuzzyRetroflex = sp.getBoolean(KEY_FUZZY_RETROFLEX, true),
                fuzzyNasal = sp.getBoolean(KEY_FUZZY_NASAL, true),
                fuzzyInitialNLFR = sp.getBoolean(KEY_FUZZY_NLFR, false),
                enableCloudPinyin = sp.getBoolean(KEY_CLOUD_PINYIN, true),
                enableEnglishPrediction = sp.getBoolean(KEY_ENGLISH_PREDICTION, true),
                enablePinyinEmoji = sp.getBoolean(KEY_PINYIN_EMOJI, true),
                autoSwitchImeWhenNoHardwareKeyboard = sp.getBoolean(KEY_AUTO_SWITCH_NO_HW_KB, false),
                landscapeSoftProfile = SoftKeyboardOrientationProfile(
                    splitEnabled = sp.getBoolean(KEY_SOFT_KB_SPLIT_LANDSCAPE, DEFAULT_LANDSCAPE_PROFILE.splitEnabled),
                    splitHalfPercent = sp.getInt(KEY_SOFT_KB_SPLIT_HALF_PCT, DEFAULT_LANDSCAPE_PROFILE.splitHalfPercent)
                        .coerceIn(MIN_SPLIT_HALF_PERCENT, MAX_SPLIT_HALF_PERCENT),
                    heightLevel = sp.getInt(KEY_SOFT_KB_HEIGHT_LEVEL, DEFAULT_LANDSCAPE_PROFILE.heightLevel).coerceIn(0, 2),
                    numpadLeft = sp.getBoolean(KEY_SOFT_KB_NUMPAD_LEFT, DEFAULT_LANDSCAPE_PROFILE.numpadLeft),
                    floating = sp.getBoolean(KEY_SOFT_KB_FLOATING, DEFAULT_LANDSCAPE_PROFILE.floating),
                    floatingAlign = sp.getInt(KEY_SOFT_KB_FLOATING_ALIGN, DEFAULT_LANDSCAPE_PROFILE.floatingAlign).coerceIn(0, 2),
                    symbolTrackpadReleaseToCommit = sp.getBoolean(
                        KEY_SYMBOL_TRACKPAD_RELEASE_COMMIT,
                        DEFAULT_LANDSCAPE_PROFILE.symbolTrackpadReleaseToCommit
                    ),
                    symbolTrackpadOnLeft = sp.getBoolean(
                        KEY_SYMBOL_TRACKPAD_ON_LEFT,
                        DEFAULT_LANDSCAPE_PROFILE.symbolTrackpadOnLeft
                    ),
                    symbolSidebarWidthDp = sp.getInt(
                        KEY_SYMBOL_SIDEBAR_WIDTH_DP,
                        DEFAULT_LANDSCAPE_PROFILE.symbolSidebarWidthDp
                    ).coerceIn(MIN_SYMBOL_SIDEBAR_WIDTH_DP, MAX_SYMBOL_SIDEBAR_WIDTH_DP),
                    symbolTrackpadWidthDp = sp.getInt(
                        KEY_SYMBOL_TRACKPAD_WIDTH_DP,
                        DEFAULT_LANDSCAPE_PROFILE.symbolTrackpadWidthDp
                    ).coerceIn(MIN_SYMBOL_TRACKPAD_WIDTH_DP, MAX_SYMBOL_TRACKPAD_WIDTH_DP),
                    chineseKeyLayout = landLayout,
                    compactLeftSymbolRail = landRail
                ),
                portraitSoftProfile = SoftKeyboardOrientationProfile(
                    splitEnabled = sp.getBoolean(KEY_PORTRAIT_SPLIT, DEFAULT_PORTRAIT_PROFILE.splitEnabled),
                    splitHalfPercent = sp.getInt(KEY_PORTRAIT_SPLIT_HALF_PCT, DEFAULT_PORTRAIT_PROFILE.splitHalfPercent)
                        .coerceIn(MIN_SPLIT_HALF_PERCENT, MAX_SPLIT_HALF_PERCENT),
                    heightLevel = sp.getInt(KEY_PORTRAIT_HEIGHT_LEVEL, DEFAULT_PORTRAIT_PROFILE.heightLevel).coerceIn(0, 2),
                    numpadLeft = sp.getBoolean(KEY_PORTRAIT_NUMPAD_LEFT, DEFAULT_PORTRAIT_PROFILE.numpadLeft),
                    floating = sp.getBoolean(KEY_PORTRAIT_FLOATING, DEFAULT_PORTRAIT_PROFILE.floating),
                    floatingAlign = sp.getInt(KEY_PORTRAIT_FLOATING_ALIGN, DEFAULT_PORTRAIT_PROFILE.floatingAlign).coerceIn(0, 2),
                    symbolTrackpadReleaseToCommit = sp.getBoolean(
                        KEY_PORTRAIT_SYM_RELEASE_COMMIT,
                        DEFAULT_PORTRAIT_PROFILE.symbolTrackpadReleaseToCommit
                    ),
                    symbolTrackpadOnLeft = sp.getBoolean(
                        KEY_PORTRAIT_SYM_ON_LEFT,
                        DEFAULT_PORTRAIT_PROFILE.symbolTrackpadOnLeft
                    ),
                    symbolSidebarWidthDp = sp.getInt(
                        KEY_PORTRAIT_SYM_SIDEBAR_W,
                        DEFAULT_PORTRAIT_PROFILE.symbolSidebarWidthDp
                    ).coerceIn(MIN_SYMBOL_SIDEBAR_WIDTH_DP, MAX_SYMBOL_SIDEBAR_WIDTH_DP),
                    symbolTrackpadWidthDp = sp.getInt(
                        KEY_PORTRAIT_SYM_TRACKPAD_W,
                        DEFAULT_PORTRAIT_PROFILE.symbolTrackpadWidthDp
                    ).coerceIn(MIN_SYMBOL_TRACKPAD_WIDTH_DP, MAX_SYMBOL_TRACKPAD_WIDTH_DP),
                    chineseKeyLayout = portLayout,
                    compactLeftSymbolRail = portRail
                ),
                enableFlickUpSubLabel = sp.getBoolean(KEY_ENABLE_FLICK_UP_SUB, true),
                enableSmartDigitPunct = sp.getBoolean(KEY_ENABLE_SMART_DIGIT_PUNCT, true),
                enableAutoPairBrackets = sp.getBoolean(KEY_ENABLE_AUTO_PAIR, true),
                enableAutoSpaceCjkLatin = sp.getBoolean(KEY_ENABLE_AUTO_SPACE_CJK_LATIN, false),
                enableAutoSpaceMathOperators = sp.getBoolean(KEY_ENABLE_AUTO_SPACE_MATH_OPS, false),
                enableCandidateTrackpad = sp.getBoolean(KEY_ENABLE_CANDIDATE_TRACKPAD, true),
                candidateTrackpadOnLeft = sp.getBoolean(KEY_CANDIDATE_TRACKPAD_ON_LEFT, false),
                candidateTrackpadWidthDp = sp.getInt(KEY_CANDIDATE_TRACKPAD_WIDTH_DP, DEFAULT_CANDIDATE_TRACKPAD_WIDTH_DP)
                    .coerceIn(MIN_CANDIDATE_TRACKPAD_WIDTH_DP, MAX_CANDIDATE_TRACKPAD_WIDTH_DP),
                enableSoftHapticFeedback = sp.getBoolean(KEY_ENABLE_SOFT_HAPTIC, true),
                enableSoftKeyPopup = sp.getBoolean(KEY_ENABLE_SOFT_KEY_POPUP, true),
                softFloatingWidthLevel = sp.getInt(KEY_SOFT_FLOATING_WIDTH_LEVEL, 1).coerceIn(0, 2),
                softFloatingOpacityPercent = sp.getInt(KEY_SOFT_FLOATING_OPACITY_PCT, 96)
                    .coerceIn(MIN_FLOATING_OPACITY_PERCENT, MAX_FLOATING_OPACITY_PERCENT),
                enableMixedCnEnInput = sp.getBoolean(KEY_ENABLE_MIXED_CN_EN, true),
                softToolbarOrder = SoftToolbarItem.normalizeOrder(
                    sp.getString(KEY_SOFT_TOOLBAR_ORDER, null)?.split(',') ?: SoftToolbarItem.defaultOrderIds
                ),
                softToolbarHidden = sp.getStringSet(KEY_SOFT_TOOLBAR_HIDDEN, emptySet())?.toSet() ?: emptySet(),
                softToolbarAlign = sp.getInt(KEY_SOFT_TOOLBAR_ALIGN, 0).coerceIn(0, 3),
                enableShiftRightSwipeSelect = sp.getBoolean(KEY_ENABLE_SHIFT_RIGHT_SWIPE_SELECT, true),
                enableSplitSpaceSelect = sp.getBoolean(KEY_ENABLE_SPLIT_SPACE_SELECT, false),
                splitSpaceSelectOnRight = sp.getBoolean(KEY_SPLIT_SPACE_SELECT_ON_RIGHT, false),
                enableTopBarClipboardSuggestion = sp.getBoolean(KEY_ENABLE_TOPBAR_CLIP_SUGGESTION, true),
                letterLongPressMap = parseLetterLongPressJson(sp.getString(KEY_LETTER_LONG_PRESS_MAP, null)),
                kbThemeId = sp.getString(KEY_KB_THEME_ID, "system") ?: "system",
                kbThemeBgColor = sp.getInt(KEY_KB_THEME_BG, 0xFF14161B.toInt()),
                kbThemeKeyColor = sp.getInt(KEY_KB_THEME_KEY, 0xFF2D3038.toInt()),
                kbThemeFnColor = sp.getInt(KEY_KB_THEME_FN, 0xFF22252D.toInt()),
                kbThemeAccentColor = sp.getInt(KEY_KB_THEME_ACCENT, 0xFF3B82F6.toInt()),
                kbThemeTextColor = sp.getInt(KEY_KB_THEME_TEXT, 0xFFF2F4F8.toInt()),
                kbKeyCornerDp = sp.getInt(KEY_KB_KEY_CORNER_DP, 9).coerceIn(4, 14),
                launcherIconStyle = sp.getString(KEY_LAUNCHER_ICON_STYLE, "dark") ?: "dark",
                lastHotwordSyncTime = sp.getLong(KEY_HOTWORD_SYNC_TIME, 0L),
                overlayWidthDp = sp.getInt(KEY_OVERLAY_WIDTH, DEFAULT_OVERLAY_WIDTH_DP)
                    .coerceIn(MIN_OVERLAY_WIDTH_DP, MAX_OVERLAY_WIDTH_DP),
                overlayHeightDp = sp.getInt(KEY_OVERLAY_HEIGHT, DEFAULT_OVERLAY_HEIGHT_DP)
                    .coerceIn(MIN_OVERLAY_HEIGHT_DP, MAX_OVERLAY_HEIGHT_DP),
                overlayPosX = sp.getInt(KEY_OVERLAY_POS_X, Int.MIN_VALUE),
                overlayPosY = sp.getInt(KEY_OVERLAY_POS_Y, Int.MIN_VALUE),
                candidatePositionMode = CandidatePositionMode.fromId(
                    sp.getString(KEY_CANDIDATE_POS_MODE, null)
                ),
                idlePillCompact = sp.getBoolean(KEY_IDLE_PILL_COMPACT, true),
                idlePillDockedRight = sp.getBoolean(KEY_IDLE_PILL_DOCKED_RIGHT, true),
                idlePillPosX = sp.getInt(KEY_IDLE_PILL_POS_X, Int.MIN_VALUE),
                idlePillPosY = sp.getInt(KEY_IDLE_PILL_POS_Y, Int.MIN_VALUE),
                symbolTrackpadSameSideAsTabs = sp.getBoolean(KEY_SYM_TRACKPAD_SAME_SIDE, false),
                symbolShowTrackpadOnPhone = sp.getBoolean(KEY_SYM_SHOW_TRACKPAD_PHONE, false),
                phoneClipboardPreviewExpanded = sp.getBoolean(KEY_PHONE_CLIP_PREVIEW_EXPANDED, false),
                softKeyboardBottomChinEnabled = sp.getBoolean(KEY_SOFT_BOTTOM_CHIN_ENABLED, true),
                softKeyboardBottomChinHeightDp = sp.getInt(KEY_SOFT_BOTTOM_CHIN_HEIGHT_DP, DEFAULT_BOTTOM_CHIN_HEIGHT_DP)
                    .coerceIn(MIN_BOTTOM_CHIN_HEIGHT_DP, MAX_BOTTOM_CHIN_HEIGHT_DP),
                softBottomChinRightAction = sp.getString(KEY_SOFT_BOTTOM_CHIN_RIGHT_ACTION, CHIN_ACTION_CLIPBOARD)
                    ?.takeIf { it in VALID_CHIN_ACTIONS } ?: CHIN_ACTION_CLIPBOARD,
                enableDynamicKeyHitTarget = sp.getBoolean(KEY_ENABLE_DYNAMIC_KEY_HIT, true),
                enableDynamicKeyHitAutoLearn = sp.getBoolean(KEY_ENABLE_DYNAMIC_KEY_AUTOLEARN, true),
                keyTouchOffsetJson = sp.getString(KEY_TOUCH_OFFSET_JSON, "{}") ?: "{}",
                shuangpinScheme = ShuangpinScheme.fromId(sp.getString(KEY_SHUANGPIN_SCHEME, null)),
                enableChineseT9 = sp.getBoolean(KEY_ENABLE_CHINESE_T9, false),
                enableNextWordPrediction = sp.getBoolean(KEY_ENABLE_NEXT_WORD_PREDICTION, true),
                enablePostDeleteCorrection = sp.getBoolean(KEY_ENABLE_POST_DELETE_CORRECTION, true),
                syncSoftHwInputSettings = sp.getBoolean(KEY_SYNC_SOFT_HW_INPUT, true),
                hwNextWordPrediction = sp.getBoolean(
                    KEY_HW_NEXT_WORD_PREDICTION,
                    sp.getBoolean(KEY_ENABLE_NEXT_WORD_PREDICTION, true)
                ),
                softPostDeleteMode = PostDeleteMode.fromCode(
                    sp.getInt(
                        KEY_SOFT_POST_DELETE_MODE,
                        if (sp.getBoolean(KEY_ENABLE_POST_DELETE_CORRECTION, true)) PostDeleteMode.CANDIDATES_ONLY.code else PostDeleteMode.OFF.code
                    )
                ),
                hwPostDeleteMode = PostDeleteMode.fromCode(
                    sp.getInt(
                        KEY_HW_POST_DELETE_MODE,
                        if (sp.getBoolean(KEY_ENABLE_POST_DELETE_CORRECTION, true)) PostDeleteMode.CANDIDATES_ONLY.code else PostDeleteMode.OFF.code
                    )
                ),
                cursorGlideMode = CursorGlideMode.fromCode(
                    sp.getInt(KEY_CURSOR_GLIDE_MODE, CursorGlideMode.FULL_KEYBOARD.code)
                ),
                cursorGlideTriggerDp = sp.getInt(KEY_CURSOR_GLIDE_TRIGGER_DP, DEFAULT_CURSOR_GLIDE_TRIGGER_DP)
                    .coerceIn(MIN_CURSOR_GLIDE_TRIGGER_DP, MAX_CURSOR_GLIDE_TRIGGER_DP),
                chineseKeyLayout = run {
                    val savedLayout = sp.getString(KEY_CHINESE_KEY_LAYOUT, null)
                    if (savedLayout != null) {
                        ChineseKeyLayout.fromId(savedLayout)
                    } else if (sp.getBoolean(KEY_ENABLE_CHINESE_T9, false)) {
                        ChineseKeyLayout.T9_9
                    } else {
                        ChineseKeyLayout.QWERTY_26
                    }
                },
                softShowNumberRow = sp.getBoolean(KEY_SOFT_SHOW_NUMBER_ROW, false),
                softKeyFlickMap = parseStringMapJson(sp.getString(KEY_SOFT_KEY_FLICK_MAP, null)),
                softBottomRowOrder = SoftBottomKey.normalizeOrder(
                    sp.getString(KEY_SOFT_BOTTOM_ROW_ORDER, null)?.split(',') ?: SoftBottomKey.defaultOrderIds
                ),
                softBottomRowHidden = SoftBottomKey.normalizeHidden(
                    sp.getStringSet(KEY_SOFT_BOTTOM_ROW_HIDDEN, emptySet())?.toSet() ?: emptySet()
                ),
                enableLongPressSubLabel = sp.getBoolean(
                    KEY_ENABLE_LONG_PRESS_SUB,
                    sp.getBoolean(KEY_ENABLE_FLICK_UP_SUB, true)
                ),
                hwCandidateBarScalePercent = sp.getInt(KEY_HW_BAR_SCALE_PERCENT, DEFAULT_HW_BAR_SCALE_PERCENT)
                    .coerceIn(MIN_HW_BAR_SCALE_PERCENT, MAX_HW_BAR_SCALE_PERCENT),
                hwSoftKeyboardPolicy = HwSoftKeyboardPolicy.fromCode(
                    sp.getInt(KEY_HW_SOFT_KB_POLICY, HwSoftKeyboardPolicy.SMART_ON_DEMAND.code)
                ),
                softHapticStrength = SoftHapticStrength.fromCode(
                    sp.getInt(KEY_SOFT_HAPTIC_STRENGTH, SoftHapticStrength.STANDARD.code)
                ),
                onboardingPlaygroundCompleted = sp.getBoolean(KEY_ONBOARDING_PLAYGROUND_DONE, false),
                softSpacebarGraphic = sp.getBoolean(KEY_SOFT_SPACEBAR_GRAPHIC, true),
                enableChemPinyinSuggest = sp.getBoolean(KEY_ENABLE_CHEM_PINYIN_SUGGEST, true),
                enabledExtDictPacks = sp.getStringSet(KEY_ENABLED_EXT_DICT_PACKS, emptySet())?.toSet() ?: emptySet(),
                pinnedSymbols = sp.getString(KEY_PINNED_SYMBOLS, null)
                    ?.split('\u001F')
                    ?.filter { it.isNotEmpty() }
                    ?: emptyList(),
                forceSoftKeyboardIgnoreHw = sp.getBoolean(KEY_FORCE_SOFT_IGNORE_HW, false),
                softBottomChinHorizontalPaddingDp = sp.getInt(
                    KEY_SOFT_BOTTOM_CHIN_HORIZ_PADDING_DP,
                    DEFAULT_BOTTOM_CHIN_HORIZ_PADDING_DP
                ).coerceIn(MIN_BOTTOM_CHIN_HORIZ_PADDING_DP, MAX_BOTTOM_CHIN_HORIZ_PADDING_DP),
                softHapticCompatChannel = sp.getBoolean(KEY_SOFT_HAPTIC_COMPAT_CHANNEL, false),
                splitRepeatExtraMidlineKeys = sp.getBoolean(KEY_SPLIT_REPEAT_EXTRA_MIDLINE, true),
                splitVerticalRaiseDp = sp.getInt(KEY_SPLIT_VERTICAL_RAISE_DP, 0).coerceIn(0, 160),
                compactLeftSymbolRail = landRail,
                enableSpatialTouchGuard = sp.getBoolean(KEY_ENABLE_SPATIAL_TOUCH_GUARD, true),
                softCapsLockMode = SoftCapsLockMode.fromCode(
                    sp.getInt(KEY_SOFT_CAPS_LOCK_MODE, SoftCapsLockMode.BOTH.code)
                ),
                customThemePresets = parseCustomThemePresetsJson(sp.getString(KEY_CUSTOM_THEME_PRESETS, null)),
                enableDirectSymbolSuggest = sp.getBoolean(KEY_ENABLE_DIRECT_SYMBOL_SUGGEST, true),
                disabledSymbolSuggestCategories = sp.getStringSet(KEY_DISABLED_SYMBOL_SUGGEST_CATS, emptySet())
                    ?.mapNotNull { it.toIntOrNull() }?.toSet() ?: emptySet(),
                blockedSuggestSymbols = sp.getStringSet(KEY_BLOCKED_SUGGEST_SYMBOLS, emptySet())?.toSet() ?: emptySet(),
                demotedSuggestSymbols = sp.getStringSet(KEY_DEMOTED_SUGGEST_SYMBOLS, emptySet())?.toSet() ?: emptySet(),
                softPinnedPinyinRow = sp.getBoolean(KEY_SOFT_PINNED_PINYIN_ROW, false)
            )
        }
    }

    fun setClipboardHotkey(hotkey: TriggerHotkey) {
        prefs?.edit()?.putString(KEY_CLIPBOARD_HOTKEY, hotkey.id)?.apply()
        _settings.update { it.copy(clipboardHotkey = hotkey) }
    }

    fun setSymbolHotkey(hotkey: TriggerHotkey) {
        prefs?.edit()?.putString(KEY_SYMBOL_HOTKEY, hotkey.id)?.apply()
        _settings.update { it.copy(symbolHotkey = hotkey) }
    }

    fun setIgnoreSensitiveClips(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_IGNORE_SENSITIVE, enabled)?.apply()
        _settings.update { it.copy(ignoreSensitiveClips = enabled) }
    }

    fun setEnableSymbolLongPress(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_SYMBOL_LONG_PRESS, enabled)?.apply()
        _settings.update { it.copy(enableSymbolLongPress = enabled) }
    }

    fun setEnableLetterLongPress(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_LETTER_LONG_PRESS, enabled)?.apply()
        _settings.update { it.copy(enableLetterLongPress = enabled) }
    }

    fun setChinesePunctuation(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_CHINESE_PUNCT, enabled)?.apply()
        _settings.update { it.copy(chinesePunctuation = enabled) }
    }

    fun setFuzzyRetroflex(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_FUZZY_RETROFLEX, enabled)?.apply()
        _settings.update { it.copy(fuzzyRetroflex = enabled) }
    }

    fun setFuzzyNasal(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_FUZZY_NASAL, enabled)?.apply()
        _settings.update { it.copy(fuzzyNasal = enabled) }
    }

    fun setFuzzyInitialNLFR(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_FUZZY_NLFR, enabled)?.apply()
        _settings.update { it.copy(fuzzyInitialNLFR = enabled) }
    }

    fun setEnableCloudPinyin(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_CLOUD_PINYIN, enabled)?.apply()
        _settings.update { it.copy(enableCloudPinyin = enabled) }
    }

    fun setEnableEnglishPrediction(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENGLISH_PREDICTION, enabled)?.apply()
        _settings.update { it.copy(enableEnglishPrediction = enabled) }
    }

    fun setEnablePinyinEmoji(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_PINYIN_EMOJI, enabled)?.apply()
        _settings.update { it.copy(enablePinyinEmoji = enabled) }
    }

    fun setAutoSwitchImeWhenNoHardwareKeyboard(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_AUTO_SWITCH_NO_HW_KB, enabled)?.apply()
        _settings.update { it.copy(autoSwitchImeWhenNoHardwareKeyboard = enabled) }
    }

    private fun updateSoftProfile(
        isLandscape: Boolean,
        transform: (SoftKeyboardOrientationProfile) -> SoftKeyboardOrientationProfile
    ): SoftKeyboardOrientationProfile {
        val current = _settings.value
        val updated = transform(current.softProfile(isLandscape))
        _settings.value = if (isLandscape) {
            current.copy(landscapeSoftProfile = updated)
        } else {
            current.copy(portraitSoftProfile = updated)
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
        _settings.update { it.copy(enableFlickUpSubLabel = enabled) }
    }

    fun setEnableSmartDigitPunct(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_SMART_DIGIT_PUNCT, enabled)?.apply()
        _settings.update { it.copy(enableSmartDigitPunct = enabled) }
    }

    fun setEnableAutoPairBrackets(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_AUTO_PAIR, enabled)?.apply()
        _settings.update { it.copy(enableAutoPairBrackets = enabled) }
    }

    fun setEnableAutoSpaceCjkLatin(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_AUTO_SPACE_CJK_LATIN, enabled)?.apply()
        _settings.update { it.copy(enableAutoSpaceCjkLatin = enabled) }
    }

    fun setEnableAutoSpaceMathOperators(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_AUTO_SPACE_MATH_OPS, enabled)?.apply()
        _settings.update { it.copy(enableAutoSpaceMathOperators = enabled) }
    }

    fun setEnableCandidateTrackpad(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_CANDIDATE_TRACKPAD, enabled)?.apply()
        _settings.update { it.copy(enableCandidateTrackpad = enabled) }
    }

    fun setCandidateTrackpadOnLeft(onLeft: Boolean) {
        prefs?.edit()?.putBoolean(KEY_CANDIDATE_TRACKPAD_ON_LEFT, onLeft)?.apply()
        _settings.update { it.copy(candidateTrackpadOnLeft = onLeft) }
    }

    fun setCandidateTrackpadWidthDp(widthDp: Int) {
        val clamped = widthDp.coerceIn(MIN_CANDIDATE_TRACKPAD_WIDTH_DP, MAX_CANDIDATE_TRACKPAD_WIDTH_DP)
        prefs?.edit()?.putInt(KEY_CANDIDATE_TRACKPAD_WIDTH_DP, clamped)?.apply()
        _settings.update { it.copy(candidateTrackpadWidthDp = clamped) }
    }

    fun setEnableSoftHapticFeedback(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_SOFT_HAPTIC, enabled)?.apply()
        _settings.update { it.copy(enableSoftHapticFeedback = enabled) }
    }

    fun setEnableSoftKeyPopup(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_SOFT_KEY_POPUP, enabled)?.apply()
        _settings.update { it.copy(enableSoftKeyPopup = enabled) }
    }

    fun setSoftFloatingWidthLevel(level: Int) {
        val clamped = level.coerceIn(0, 2)
        prefs?.edit()?.putInt(KEY_SOFT_FLOATING_WIDTH_LEVEL, clamped)?.apply()
        _settings.update { it.copy(softFloatingWidthLevel = clamped) }
    }

    fun setSoftFloatingOpacityPercent(percent: Int) {
        val clamped = percent.coerceIn(MIN_FLOATING_OPACITY_PERCENT, MAX_FLOATING_OPACITY_PERCENT)
        prefs?.edit()?.putInt(KEY_SOFT_FLOATING_OPACITY_PCT, clamped)?.apply()
        _settings.update { it.copy(softFloatingOpacityPercent = clamped) }
    }

    fun setEnableMixedCnEnInput(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_MIXED_CN_EN, enabled)?.apply()
        _settings.update { it.copy(enableMixedCnEnInput = enabled) }
    }

    fun setSoftToolbarOrder(orderIds: List<String>) {
        val norm = SoftToolbarItem.normalizeOrder(orderIds)
        prefs?.edit()?.putString(KEY_SOFT_TOOLBAR_ORDER, norm.joinToString(","))?.apply()
        _settings.update { it.copy(softToolbarOrder = norm) }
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
        _settings.update { it.copy(softToolbarHidden = updated) }
    }

    fun setSoftToolbarAlign(align: Int) {
        val clamped = align.coerceIn(0, 3)
        prefs?.edit()?.putInt(KEY_SOFT_TOOLBAR_ALIGN, clamped)?.apply()
        _settings.update { it.copy(softToolbarAlign = clamped) }
    }

    fun resetSoftToolbarDefaults() {
        prefs?.edit()
            ?.putString(KEY_SOFT_TOOLBAR_ORDER, SoftToolbarItem.defaultOrderIds.joinToString(","))
            ?.putStringSet(KEY_SOFT_TOOLBAR_HIDDEN, emptySet())
            ?.putInt(KEY_SOFT_TOOLBAR_ALIGN, 0)
            ?.apply()
        _settings.value = _settings.value.copy(
            softToolbarOrder = SoftToolbarItem.defaultOrderIds,
            softToolbarHidden = emptySet(),
            softToolbarAlign = 0
        )
    }

    fun setEnableShiftRightSwipeSelect(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_SHIFT_RIGHT_SWIPE_SELECT, enabled)?.apply()
        _settings.update { it.copy(enableShiftRightSwipeSelect = enabled) }
    }

    fun setEnableSplitSpaceSelect(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_SPLIT_SPACE_SELECT, enabled)?.apply()
        _settings.update { it.copy(enableSplitSpaceSelect = enabled) }
    }

    fun setSplitSpaceSelectOnRight(onRight: Boolean) {
        prefs?.edit()?.putBoolean(KEY_SPLIT_SPACE_SELECT_ON_RIGHT, onRight)?.apply()
        _settings.update { it.copy(splitSpaceSelectOnRight = onRight) }
    }

    fun setEnableTopBarClipboardSuggestion(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_TOPBAR_CLIP_SUGGESTION, enabled)?.apply()
        _settings.update { it.copy(enableTopBarClipboardSuggestion = enabled) }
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
        _settings.update { it.copy(letterLongPressMap = updated) }
    }

    fun resetLetterLongPressMappings() {
        val defaults = LinkedHashMap(DEFAULT_LETTER_LONG_PRESS_MAP)
        prefs?.edit()?.putString(KEY_LETTER_LONG_PRESS_MAP, serializeLetterLongPressMap(defaults))?.apply()
        _settings.update { it.copy(letterLongPressMap = defaults) }
    }

    private fun serializeLetterLongPressMap(map: Map<Char, String>): String {
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k.toString(), v) }
        return obj.toString()
    }

    private fun parseLetterLongPressJson(raw: String?): Map<Char, String> {
        if (raw == null) return LinkedHashMap(DEFAULT_LETTER_LONG_PRESS_MAP)
        return runCatching {
            val obj = JSONObject(raw)
            val result = LinkedHashMap<Char, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next().uppercase()
                val v = obj.optString(k).trim()
                if (k.length == 1 && k[0] in 'A'..'Z' && v.isNotEmpty()) {
                    result[k[0]] = v
                }
            }
            result
        }.getOrElse { LinkedHashMap(DEFAULT_LETTER_LONG_PRESS_MAP) }
    }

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
        _settings.value = _settings.value.copy(
            kbThemeId = themeId,
            kbThemeBgColor = bgColor,
            kbThemeKeyColor = keyColor,
            kbThemeFnColor = fnColor,
            kbThemeAccentColor = accentColor,
            kbThemeTextColor = textColor
        )
    }

    fun setKeyboardKeyCornerDp(cornerDp: Int) {
        val clamped = cornerDp.coerceIn(4, 14)
        prefs?.edit()?.putInt(KEY_KB_KEY_CORNER_DP, clamped)?.apply()
        _settings.update { it.copy(kbKeyCornerDp = clamped) }
    }

    fun setLauncherIconStyle(style: String) {
        val normalized = if (style == "pink") "pink" else "dark"
        prefs?.edit()?.putString(KEY_LAUNCHER_ICON_STYLE, normalized)?.apply()
        _settings.update { it.copy(launcherIconStyle = normalized) }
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
        _settings.update { it.copy(lastHotwordSyncTime = timestamp) }
    }

    fun setOverlaySize(widthDp: Int, heightDp: Int) {
        val w = widthDp.coerceIn(MIN_OVERLAY_WIDTH_DP, MAX_OVERLAY_WIDTH_DP)
        val h = heightDp.coerceIn(MIN_OVERLAY_HEIGHT_DP, MAX_OVERLAY_HEIGHT_DP)
        prefs?.edit()?.putInt(KEY_OVERLAY_WIDTH, w)?.putInt(KEY_OVERLAY_HEIGHT, h)?.apply()
        _settings.update { it.copy(overlayWidthDp = w, overlayHeightDp = h) }
    }

    fun setOverlayPosition(xPx: Int, yPx: Int) {
        prefs?.edit()?.putInt(KEY_OVERLAY_POS_X, xPx)?.putInt(KEY_OVERLAY_POS_Y, yPx)?.apply()
        _settings.update { it.copy(overlayPosX = xPx, overlayPosY = yPx) }
    }

    fun resetOverlayBounds() {
        prefs?.edit()
            ?.putInt(KEY_OVERLAY_WIDTH, DEFAULT_OVERLAY_WIDTH_DP)
            ?.putInt(KEY_OVERLAY_HEIGHT, DEFAULT_OVERLAY_HEIGHT_DP)
            ?.putInt(KEY_OVERLAY_POS_X, Int.MIN_VALUE)
            ?.putInt(KEY_OVERLAY_POS_Y, Int.MIN_VALUE)
            ?.apply()
        _settings.value = _settings.value.copy(
            overlayWidthDp = DEFAULT_OVERLAY_WIDTH_DP,
            overlayHeightDp = DEFAULT_OVERLAY_HEIGHT_DP,
            overlayPosX = Int.MIN_VALUE,
            overlayPosY = Int.MIN_VALUE
        )
    }

    fun setCandidatePositionMode(mode: CandidatePositionMode) {
        prefs?.edit()?.putString(KEY_CANDIDATE_POS_MODE, mode.id)?.apply()
        _settings.update { it.copy(candidatePositionMode = mode) }
    }

    fun setIdlePillCompact(compact: Boolean) {
        prefs?.edit()?.putBoolean(KEY_IDLE_PILL_COMPACT, compact)?.apply()
        _settings.update { it.copy(idlePillCompact = compact) }
    }

    fun setIdlePillPosition(edgeMarginPx: Int, yPx: Int, dockedRight: Boolean = _settings.value.idlePillDockedRight) {
        prefs?.edit()
            ?.putInt(KEY_IDLE_PILL_POS_X, edgeMarginPx)
            ?.putInt(KEY_IDLE_PILL_POS_Y, yPx)
            ?.putBoolean(KEY_IDLE_PILL_DOCKED_RIGHT, dockedRight)
            ?.apply()
        _settings.value = _settings.value.copy(
            idlePillPosX = edgeMarginPx,
            idlePillPosY = yPx,
            idlePillDockedRight = dockedRight
        )
    }

    fun resetIdlePillPosition() {
        prefs?.edit()
            ?.putInt(KEY_IDLE_PILL_POS_X, Int.MIN_VALUE)
            ?.putInt(KEY_IDLE_PILL_POS_Y, Int.MIN_VALUE)
            ?.putBoolean(KEY_IDLE_PILL_DOCKED_RIGHT, true)
            ?.apply()
        _settings.value = _settings.value.copy(
            idlePillPosX = Int.MIN_VALUE,
            idlePillPosY = Int.MIN_VALUE,
            idlePillDockedRight = true
        )
    }

    fun toggleIgnoredPackage(packageName: String) {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return
        val current = _settings.value.ignoredPackages
        val updated = if (pkg in current) current - pkg else current + pkg
        prefs?.edit()?.putStringSet(KEY_IGNORED_PACKAGES, updated)?.apply()
        _settings.update { it.copy(ignoredPackages = updated) }
    }

    fun addIgnoredPackage(packageName: String) {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return
        val updated = _settings.value.ignoredPackages + pkg
        prefs?.edit()?.putStringSet(KEY_IGNORED_PACKAGES, updated)?.apply()
        _settings.update { it.copy(ignoredPackages = updated) }
    }

    private fun profileToJson(p: SoftKeyboardOrientationProfile): JSONObject = JSONObject().apply {
        put("splitEnabled", p.splitEnabled)
        put("splitHalfPercent", p.splitHalfPercent)
        put("heightLevel", p.heightLevel)
        put("numpadLeft", p.numpadLeft)
        put("floating", p.floating)
        put("floatingAlign", p.floatingAlign)
        put("symbolTrackpadReleaseToCommit", p.symbolTrackpadReleaseToCommit)
        put("symbolTrackpadOnLeft", p.symbolTrackpadOnLeft)
        put("symbolSidebarWidthDp", p.symbolSidebarWidthDp)
        put("symbolTrackpadWidthDp", p.symbolTrackpadWidthDp)
        put("chineseKeyLayout", p.chineseKeyLayout.id)
        put("compactLeftSymbolRail", p.compactLeftSymbolRail)
    }

    private fun profileFromJson(obj: JSONObject?, fallback: SoftKeyboardOrientationProfile): SoftKeyboardOrientationProfile {
        if (obj == null) return fallback
        return SoftKeyboardOrientationProfile(
            splitEnabled = obj.optBoolean("splitEnabled", fallback.splitEnabled),
            splitHalfPercent = obj.optInt("splitHalfPercent", fallback.splitHalfPercent)
                .coerceIn(MIN_SPLIT_HALF_PERCENT, MAX_SPLIT_HALF_PERCENT),
            heightLevel = obj.optInt("heightLevel", fallback.heightLevel).coerceIn(0, 2),
            numpadLeft = obj.optBoolean("numpadLeft", fallback.numpadLeft),
            floating = obj.optBoolean("floating", fallback.floating),
            floatingAlign = obj.optInt("floatingAlign", fallback.floatingAlign).coerceIn(0, 2),
            symbolTrackpadReleaseToCommit = obj.optBoolean(
                "symbolTrackpadReleaseToCommit",
                fallback.symbolTrackpadReleaseToCommit
            ),
            symbolTrackpadOnLeft = obj.optBoolean("symbolTrackpadOnLeft", fallback.symbolTrackpadOnLeft),
            symbolSidebarWidthDp = obj.optInt("symbolSidebarWidthDp", fallback.symbolSidebarWidthDp)
                .coerceIn(MIN_SYMBOL_SIDEBAR_WIDTH_DP, MAX_SYMBOL_SIDEBAR_WIDTH_DP),
            symbolTrackpadWidthDp = obj.optInt("symbolTrackpadWidthDp", fallback.symbolTrackpadWidthDp)
                .coerceIn(MIN_SYMBOL_TRACKPAD_WIDTH_DP, MAX_SYMBOL_TRACKPAD_WIDTH_DP),
            chineseKeyLayout = ChineseKeyLayout.fromId(obj.optString("chineseKeyLayout", fallback.chineseKeyLayout.id)),
            compactLeftSymbolRail = obj.optBoolean("compactLeftSymbolRail", fallback.compactLeftSymbolRail)
        )
    }

    fun exportSettingsJson(
        s: PadKeySettings = _settings.value,
        selection: BackupExportSelection = BackupExportSelection()
    ): JSONObject = JSONObject().apply {
        if (selection.includeHardwarePrefs) {
            put("clipboardHotkey", s.clipboardHotkey.id)
            put("symbolHotkey", s.symbolHotkey.id)
            put("enableSymbolLongPress", s.enableSymbolLongPress)
            put("enableLetterLongPress", s.enableLetterLongPress)
            put("autoSwitchImeWhenNoHardwareKeyboard", s.autoSwitchImeWhenNoHardwareKeyboard)
            put("letterLongPressMap", JSONObject().apply {
                s.letterLongPressMap.forEach { (k, v) -> put(k.toString(), v) }
            })
            put("overlayWidthDp", s.overlayWidthDp)
            put("overlayHeightDp", s.overlayHeightDp)
            put("candidatePositionMode", s.candidatePositionMode.id)
            put("idlePillCompact", s.idlePillCompact)
            put("idlePillDockedRight", s.idlePillDockedRight)
            put("hwCandidateBarScalePercent", s.hwCandidateBarScalePercent)
            put("hwSoftKeyboardPolicy", s.hwSoftKeyboardPolicy.code)
            put("forceSoftKeyboardIgnoreHw", s.forceSoftKeyboardIgnoreHw)
        }
        if (selection.includeShortcuts) {
            put("clipboardHotkey", s.clipboardHotkey.id)
            put("symbolHotkey", s.symbolHotkey.id)
            put("enableSymbolLongPress", s.enableSymbolLongPress)
            put("enableLetterLongPress", s.enableLetterLongPress)
            put("enableFlickUpSubLabel", s.enableFlickUpSubLabel)
            put("enableLongPressSubLabel", s.enableLongPressSubLabel)
            put("letterLongPressMap", JSONObject().apply {
                s.letterLongPressMap.forEach { (k, v) -> put(k.toString(), v) }
            })
            put("softKeyFlickMap", JSONObject().apply {
                s.softKeyFlickMap.forEach { (k, v) -> put(k, v) }
            })
        }
        if (selection.includeInputPrefs) {
            put("ignoreSensitiveClips", s.ignoreSensitiveClips)
            put("ignoredPackages", JSONArray(s.ignoredPackages.toList()))
            put("chinesePunctuation", s.chinesePunctuation)
            put("fuzzyRetroflex", s.fuzzyRetroflex)
            put("fuzzyNasal", s.fuzzyNasal)
            put("fuzzyInitialNLFR", s.fuzzyInitialNLFR)
            put("enableCloudPinyin", s.enableCloudPinyin)
            put("enableEnglishPrediction", s.enableEnglishPrediction)
            put("enablePinyinEmoji", s.enablePinyinEmoji)
            put("enableSmartDigitPunct", s.enableSmartDigitPunct)
            put("enableAutoPairBrackets", s.enableAutoPairBrackets)
            put("enableAutoSpaceCjkLatin", s.enableAutoSpaceCjkLatin)
            put("enableAutoSpaceMathOperators", s.enableAutoSpaceMathOperators)
            put("enableMixedCnEnInput", s.enableMixedCnEnInput)
            put("enableTopBarClipboardSuggestion", s.enableTopBarClipboardSuggestion)
            put("enableDynamicKeyHitTarget", s.enableDynamicKeyHitTarget)
            put("enableDynamicKeyHitAutoLearn", s.enableDynamicKeyHitAutoLearn)
            put("shuangpinScheme", s.shuangpinScheme.id)
            put("enableNextWordPrediction", s.enableNextWordPrediction)
            put("enablePostDeleteCorrection", s.enablePostDeleteCorrection)
            put("syncSoftHwInputSettings", s.syncSoftHwInputSettings)
            put("hwNextWordPrediction", s.hwNextWordPrediction)
            put("softPostDeleteMode", s.softPostDeleteMode.code)
            put("hwPostDeleteMode", s.hwPostDeleteMode.code)
            put("cursorGlideMode", s.cursorGlideMode.code)
            put("cursorGlideTriggerDp", s.cursorGlideTriggerDp)
            put("enableFlickUpSubLabel", s.enableFlickUpSubLabel)
            put("enableLongPressSubLabel", s.enableLongPressSubLabel)
            put("enableSoftHapticFeedback", s.enableSoftHapticFeedback)
            put("softHapticStrength", s.softHapticStrength.code)
            put("softHapticCompatChannel", s.softHapticCompatChannel)
            put("splitRepeatExtraMidlineKeys", s.splitRepeatExtraMidlineKeys)
            put("splitVerticalRaiseDp", s.splitVerticalRaiseDp)
            put("compactLeftSymbolRail", s.compactLeftSymbolRail)
            put("enableSpatialTouchGuard", s.enableSpatialTouchGuard)
            put("enableSoftKeyPopup", s.enableSoftKeyPopup)
        }
        if (selection.includeSoftLayout) {
            put("landscapeSoftProfile", profileToJson(s.landscapeSoftProfile))
            put("portraitSoftProfile", profileToJson(s.portraitSoftProfile))
            put("enableCandidateTrackpad", s.enableCandidateTrackpad)
            put("candidateTrackpadOnLeft", s.candidateTrackpadOnLeft)
            put("candidateTrackpadWidthDp", s.candidateTrackpadWidthDp)
            put("softFloatingWidthLevel", s.softFloatingWidthLevel)
            put("softFloatingOpacityPercent", s.softFloatingOpacityPercent)
            put("softToolbarOrder", JSONArray(s.softToolbarOrder))
            put("softToolbarHidden", JSONArray(s.softToolbarHidden.toList()))
            put("softToolbarAlign", s.softToolbarAlign)
            put("enableShiftRightSwipeSelect", s.enableShiftRightSwipeSelect)
            put("enableSplitSpaceSelect", s.enableSplitSpaceSelect)
            put("splitSpaceSelectOnRight", s.splitSpaceSelectOnRight)
            put("symbolTrackpadSameSideAsTabs", s.symbolTrackpadSameSideAsTabs)
            put("symbolShowTrackpadOnPhone", s.symbolShowTrackpadOnPhone)
            put("phoneClipboardPreviewExpanded", s.phoneClipboardPreviewExpanded)
            put("softKeyboardBottomChinEnabled", s.softKeyboardBottomChinEnabled)
            put("softKeyboardBottomChinHeightDp", s.softKeyboardBottomChinHeightDp)
            put("softBottomChinRightAction", s.softBottomChinRightAction)
            put("enableChineseT9", s.enableChineseT9)
            put("chineseKeyLayout", s.chineseKeyLayout.id)
            put("softShowNumberRow", s.softShowNumberRow)
            put("softKeyFlickMap", JSONObject().apply {
                s.softKeyFlickMap.forEach { (k, v) -> put(k, v) }
            })
            put("softBottomRowOrder", JSONArray(s.softBottomRowOrder))
            put("softBottomRowHidden", JSONArray(s.softBottomRowHidden.toList()))
        }
        if (selection.includeAppearance) {
            put("kbThemeId", s.kbThemeId)
            put("kbThemeBgColor", s.kbThemeBgColor)
            put("kbThemeKeyColor", s.kbThemeKeyColor)
            put("kbThemeFnColor", s.kbThemeFnColor)
            put("kbThemeAccentColor", s.kbThemeAccentColor)
            put("kbThemeTextColor", s.kbThemeTextColor)
            put("kbKeyCornerDp", s.kbKeyCornerDp)
            put("launcherIconStyle", s.launcherIconStyle)
            put("softSpacebarGraphic", s.softSpacebarGraphic)
            put("customThemePresetsJson", serializeCustomThemePresetsJson(s.customThemePresets))
        }
        if (selection.includeSoftLayout) {
            put("softBottomChinHorizontalPaddingDp", s.softBottomChinHorizontalPaddingDp)
            put("softCapsLockMode", s.softCapsLockMode.code)
            put("softPinnedPinyinRow", s.softPinnedPinyinRow)
        }
        if (selection.includeInputPrefs) {
            put("enableChemPinyinSuggest", s.enableChemPinyinSuggest)
            put("enableDirectSymbolSuggest", s.enableDirectSymbolSuggest)
            put("disabledSymbolSuggestCategories", JSONArray(s.disabledSymbolSuggestCategories.map { it.toString() }))
            put("blockedSuggestSymbols", JSONArray(s.blockedSuggestSymbols.toList()))
            put("demotedSuggestSymbols", JSONArray(s.demotedSuggestSymbols.toList()))
        }
        if (selection.includeKaomojiAndSymbols) {
            put("pinnedSymbols", JSONArray(s.pinnedSymbols))
        }
    }

    fun importSettingsJson(obj: JSONObject) {
        val cur = _settings.value
        val pkgs = obj.optJSONArray("ignoredPackages")?.let { arr ->
            buildSet {
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i).trim()
                    if (v.isNotEmpty()) add(v)
                }
            }
        } ?: cur.ignoredPackages
        val land = profileFromJson(obj.optJSONObject("landscapeSoftProfile"), cur.landscapeSoftProfile)
        val port = profileFromJson(obj.optJSONObject("portraitSoftProfile"), cur.portraitSoftProfile)
        val toolbarOrder = obj.optJSONArray("softToolbarOrder")?.let { arr ->
            val list = mutableListOf<String>()
            for (i in 0 until arr.length()) list.add(arr.optString(i))
            SoftToolbarItem.normalizeOrder(list)
        } ?: cur.softToolbarOrder
        val toolbarHidden = obj.optJSONArray("softToolbarHidden")?.let { arr ->
            buildSet {
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i).trim()
                    if (v.isNotEmpty()) add(v)
                }
            }
        } ?: cur.softToolbarHidden
        val letterMap = obj.optJSONObject("letterLongPressMap")?.let { mObj ->
            parseLetterLongPressJson(mObj.toString())
        } ?: cur.letterLongPressMap
        val updated = cur.copy(
            clipboardHotkey = TriggerHotkey.fromId(obj.optString("clipboardHotkey", cur.clipboardHotkey.id), cur.clipboardHotkey),
            symbolHotkey = TriggerHotkey.fromId(obj.optString("symbolHotkey", cur.symbolHotkey.id), cur.symbolHotkey),
            ignoreSensitiveClips = obj.optBoolean("ignoreSensitiveClips", cur.ignoreSensitiveClips),
            ignoredPackages = pkgs,
            enableSymbolLongPress = obj.optBoolean("enableSymbolLongPress", cur.enableSymbolLongPress),
            enableLetterLongPress = obj.optBoolean("enableLetterLongPress", cur.enableLetterLongPress),
            chinesePunctuation = obj.optBoolean("chinesePunctuation", cur.chinesePunctuation),
            fuzzyRetroflex = obj.optBoolean("fuzzyRetroflex", cur.fuzzyRetroflex),
            fuzzyNasal = obj.optBoolean("fuzzyNasal", cur.fuzzyNasal),
            fuzzyInitialNLFR = obj.optBoolean("fuzzyInitialNLFR", cur.fuzzyInitialNLFR),
            enableCloudPinyin = obj.optBoolean("enableCloudPinyin", cur.enableCloudPinyin),
            enableEnglishPrediction = obj.optBoolean("enableEnglishPrediction", cur.enableEnglishPrediction),
            enablePinyinEmoji = obj.optBoolean("enablePinyinEmoji", cur.enablePinyinEmoji),
            autoSwitchImeWhenNoHardwareKeyboard = obj.optBoolean(
                "autoSwitchImeWhenNoHardwareKeyboard",
                cur.autoSwitchImeWhenNoHardwareKeyboard
            ),
            landscapeSoftProfile = land,
            portraitSoftProfile = port,
            enableFlickUpSubLabel = obj.optBoolean("enableFlickUpSubLabel", cur.enableFlickUpSubLabel),
            enableSmartDigitPunct = obj.optBoolean("enableSmartDigitPunct", cur.enableSmartDigitPunct),
            enableAutoPairBrackets = obj.optBoolean("enableAutoPairBrackets", cur.enableAutoPairBrackets),
            enableAutoSpaceCjkLatin = obj.optBoolean("enableAutoSpaceCjkLatin", cur.enableAutoSpaceCjkLatin),
            enableAutoSpaceMathOperators = obj.optBoolean("enableAutoSpaceMathOperators", cur.enableAutoSpaceMathOperators),
            enableCandidateTrackpad = obj.optBoolean("enableCandidateTrackpad", cur.enableCandidateTrackpad),
            candidateTrackpadOnLeft = obj.optBoolean("candidateTrackpadOnLeft", cur.candidateTrackpadOnLeft),
            candidateTrackpadWidthDp = obj.optInt("candidateTrackpadWidthDp", cur.candidateTrackpadWidthDp)
                .coerceIn(MIN_CANDIDATE_TRACKPAD_WIDTH_DP, MAX_CANDIDATE_TRACKPAD_WIDTH_DP),
            enableSoftHapticFeedback = obj.optBoolean("enableSoftHapticFeedback", cur.enableSoftHapticFeedback),
            enableSoftKeyPopup = obj.optBoolean("enableSoftKeyPopup", cur.enableSoftKeyPopup),
            softFloatingWidthLevel = obj.optInt("softFloatingWidthLevel", cur.softFloatingWidthLevel).coerceIn(0, 2),
            softFloatingOpacityPercent = obj.optInt("softFloatingOpacityPercent", cur.softFloatingOpacityPercent)
                .coerceIn(MIN_FLOATING_OPACITY_PERCENT, MAX_FLOATING_OPACITY_PERCENT),
            enableMixedCnEnInput = obj.optBoolean("enableMixedCnEnInput", cur.enableMixedCnEnInput),
            softToolbarOrder = toolbarOrder,
            softToolbarHidden = toolbarHidden,
            softToolbarAlign = obj.optInt("softToolbarAlign", cur.softToolbarAlign).coerceIn(0, 3),
            enableShiftRightSwipeSelect = obj.optBoolean("enableShiftRightSwipeSelect", cur.enableShiftRightSwipeSelect),
            enableSplitSpaceSelect = obj.optBoolean("enableSplitSpaceSelect", cur.enableSplitSpaceSelect),
            splitSpaceSelectOnRight = obj.optBoolean("splitSpaceSelectOnRight", cur.splitSpaceSelectOnRight),
            enableTopBarClipboardSuggestion = obj.optBoolean("enableTopBarClipboardSuggestion", cur.enableTopBarClipboardSuggestion),
            letterLongPressMap = letterMap,
            kbThemeId = obj.optString("kbThemeId", cur.kbThemeId),
            kbThemeBgColor = obj.optInt("kbThemeBgColor", cur.kbThemeBgColor),
            kbThemeKeyColor = obj.optInt("kbThemeKeyColor", cur.kbThemeKeyColor),
            kbThemeFnColor = obj.optInt("kbThemeFnColor", cur.kbThemeFnColor),
            kbThemeAccentColor = obj.optInt("kbThemeAccentColor", cur.kbThemeAccentColor),
            kbThemeTextColor = obj.optInt("kbThemeTextColor", cur.kbThemeTextColor),
            kbKeyCornerDp = obj.optInt("kbKeyCornerDp", cur.kbKeyCornerDp).coerceIn(4, 14),
            launcherIconStyle = if (obj.optString("launcherIconStyle", cur.launcherIconStyle) == "pink") "pink" else "dark",
            overlayWidthDp = obj.optInt("overlayWidthDp", cur.overlayWidthDp).coerceIn(MIN_OVERLAY_WIDTH_DP, MAX_OVERLAY_WIDTH_DP),
            overlayHeightDp = obj.optInt("overlayHeightDp", cur.overlayHeightDp).coerceIn(MIN_OVERLAY_HEIGHT_DP, MAX_OVERLAY_HEIGHT_DP),
            candidatePositionMode = CandidatePositionMode.fromId(obj.optString("candidatePositionMode", cur.candidatePositionMode.id)),
            idlePillCompact = obj.optBoolean("idlePillCompact", cur.idlePillCompact),
            idlePillDockedRight = obj.optBoolean("idlePillDockedRight", cur.idlePillDockedRight),
            symbolTrackpadSameSideAsTabs = obj.optBoolean("symbolTrackpadSameSideAsTabs", cur.symbolTrackpadSameSideAsTabs),
            symbolShowTrackpadOnPhone = obj.optBoolean("symbolShowTrackpadOnPhone", cur.symbolShowTrackpadOnPhone),
            phoneClipboardPreviewExpanded = obj.optBoolean("phoneClipboardPreviewExpanded", cur.phoneClipboardPreviewExpanded),
            softKeyboardBottomChinEnabled = obj.optBoolean("softKeyboardBottomChinEnabled", cur.softKeyboardBottomChinEnabled),
            softKeyboardBottomChinHeightDp = obj.optInt("softKeyboardBottomChinHeightDp", cur.softKeyboardBottomChinHeightDp)
                .coerceIn(MIN_BOTTOM_CHIN_HEIGHT_DP, MAX_BOTTOM_CHIN_HEIGHT_DP),
            softBottomChinRightAction = obj.optString("softBottomChinRightAction", cur.softBottomChinRightAction)
                .takeIf { it in VALID_CHIN_ACTIONS } ?: cur.softBottomChinRightAction,
            enableDynamicKeyHitTarget = obj.optBoolean("enableDynamicKeyHitTarget", cur.enableDynamicKeyHitTarget),
            enableDynamicKeyHitAutoLearn = obj.optBoolean("enableDynamicKeyHitAutoLearn", cur.enableDynamicKeyHitAutoLearn),
            shuangpinScheme = ShuangpinScheme.fromId(obj.optString("shuangpinScheme", cur.shuangpinScheme.id)),
            enableChineseT9 = obj.optBoolean("enableChineseT9", cur.enableChineseT9),
            enableNextWordPrediction = obj.optBoolean("enableNextWordPrediction", cur.enableNextWordPrediction),
            enablePostDeleteCorrection = obj.optBoolean("enablePostDeleteCorrection", cur.enablePostDeleteCorrection),
            syncSoftHwInputSettings = obj.optBoolean("syncSoftHwInputSettings", cur.syncSoftHwInputSettings),
            hwNextWordPrediction = obj.optBoolean("hwNextWordPrediction", cur.hwNextWordPrediction),
            softPostDeleteMode = PostDeleteMode.fromCode(obj.optInt("softPostDeleteMode", cur.softPostDeleteMode.code)),
            hwPostDeleteMode = PostDeleteMode.fromCode(obj.optInt("hwPostDeleteMode", cur.hwPostDeleteMode.code)),
            cursorGlideMode = CursorGlideMode.fromCode(obj.optInt("cursorGlideMode", cur.cursorGlideMode.code)),
            cursorGlideTriggerDp = obj.optInt("cursorGlideTriggerDp", cur.cursorGlideTriggerDp)
                .coerceIn(MIN_CURSOR_GLIDE_TRIGGER_DP, MAX_CURSOR_GLIDE_TRIGGER_DP),
            chineseKeyLayout = ChineseKeyLayout.fromId(obj.optString("chineseKeyLayout", cur.chineseKeyLayout.id)),
            softShowNumberRow = obj.optBoolean("softShowNumberRow", cur.softShowNumberRow),
            softKeyFlickMap = obj.optJSONObject("softKeyFlickMap")?.let { parseStringMapJson(it.toString()) }
                ?: cur.softKeyFlickMap,
            softBottomRowOrder = obj.optJSONArray("softBottomRowOrder")?.let { arr ->
                val list = mutableListOf<String>()
                for (i in 0 until arr.length()) list.add(arr.optString(i))
                SoftBottomKey.normalizeOrder(list)
            } ?: cur.softBottomRowOrder,
            softBottomRowHidden = obj.optJSONArray("softBottomRowHidden")?.let { arr ->
                SoftBottomKey.normalizeHidden(buildSet {
                    for (i in 0 until arr.length()) add(arr.optString(i))
                })
            } ?: cur.softBottomRowHidden,
            enableLongPressSubLabel = obj.optBoolean("enableLongPressSubLabel", cur.enableLongPressSubLabel),
            hwCandidateBarScalePercent = obj.optInt("hwCandidateBarScalePercent", cur.hwCandidateBarScalePercent)
                .coerceIn(MIN_HW_BAR_SCALE_PERCENT, MAX_HW_BAR_SCALE_PERCENT),
            hwSoftKeyboardPolicy = HwSoftKeyboardPolicy.fromCode(
                obj.optInt("hwSoftKeyboardPolicy", cur.hwSoftKeyboardPolicy.code)
            ),
            softHapticStrength = SoftHapticStrength.fromCode(
                obj.optInt("softHapticStrength", cur.softHapticStrength.code)
            ),
            softHapticCompatChannel = obj.optBoolean("softHapticCompatChannel", cur.softHapticCompatChannel),
            splitRepeatExtraMidlineKeys = obj.optBoolean("splitRepeatExtraMidlineKeys", cur.splitRepeatExtraMidlineKeys),
            splitVerticalRaiseDp = obj.optInt("splitVerticalRaiseDp", cur.splitVerticalRaiseDp).coerceIn(0, 160),
            compactLeftSymbolRail = obj.optBoolean("compactLeftSymbolRail", cur.compactLeftSymbolRail),
            enableSpatialTouchGuard = obj.optBoolean("enableSpatialTouchGuard", cur.enableSpatialTouchGuard),
            softSpacebarGraphic = obj.optBoolean("softSpacebarGraphic", cur.softSpacebarGraphic),
            enableChemPinyinSuggest = obj.optBoolean("enableChemPinyinSuggest", cur.enableChemPinyinSuggest),
            forceSoftKeyboardIgnoreHw = obj.optBoolean("forceSoftKeyboardIgnoreHw", cur.forceSoftKeyboardIgnoreHw),
            softBottomChinHorizontalPaddingDp = obj.optInt(
                "softBottomChinHorizontalPaddingDp",
                cur.softBottomChinHorizontalPaddingDp
            ).coerceIn(MIN_BOTTOM_CHIN_HORIZ_PADDING_DP, MAX_BOTTOM_CHIN_HORIZ_PADDING_DP),
            pinnedSymbols = obj.optJSONArray("pinnedSymbols")?.let { arr ->
                buildList {
                    for (i in 0 until arr.length()) {
                        val v = arr.optString(i).trim()
                        if (v.isNotEmpty() && v !in this) add(v)
                    }
                }.take(60)
            } ?: cur.pinnedSymbols,
            softCapsLockMode = SoftCapsLockMode.fromCode(obj.optInt("softCapsLockMode", cur.softCapsLockMode.code)),
            customThemePresets = obj.optString("customThemePresetsJson", "").takeIf { it.isNotBlank() }
                ?.let { parseCustomThemePresetsJson(it) } ?: cur.customThemePresets,
            enableDirectSymbolSuggest = obj.optBoolean("enableDirectSymbolSuggest", cur.enableDirectSymbolSuggest),
            disabledSymbolSuggestCategories = obj.optJSONArray("disabledSymbolSuggestCategories")?.let { arr ->
                buildSet {
                    for (i in 0 until arr.length()) {
                        arr.optString(i).toIntOrNull()?.let { add(it) }
                    }
                }
            } ?: cur.disabledSymbolSuggestCategories,
            blockedSuggestSymbols = obj.optJSONArray("blockedSuggestSymbols")?.let { arr ->
                buildSet {
                    for (i in 0 until arr.length()) {
                        val v = arr.optString(i).trim()
                        if (v.isNotEmpty()) add(v)
                    }
                }
            } ?: cur.blockedSuggestSymbols,
            demotedSuggestSymbols = obj.optJSONArray("demotedSuggestSymbols")?.let { arr ->
                buildSet {
                    for (i in 0 until arr.length()) {
                        val v = arr.optString(i).trim()
                        if (v.isNotEmpty()) add(v)
                    }
                }
            } ?: cur.demotedSuggestSymbols,
            softPinnedPinyinRow = obj.optBoolean("softPinnedPinyinRow", cur.softPinnedPinyinRow)
        )
        prefs?.edit()?.apply {
            putString(KEY_CLIPBOARD_HOTKEY, updated.clipboardHotkey.id)
            putString(KEY_SYMBOL_HOTKEY, updated.symbolHotkey.id)
            putBoolean(KEY_IGNORE_SENSITIVE, updated.ignoreSensitiveClips)
            putStringSet(KEY_IGNORED_PACKAGES, updated.ignoredPackages)
            putBoolean(KEY_SYMBOL_LONG_PRESS, updated.enableSymbolLongPress)
            putBoolean(KEY_LETTER_LONG_PRESS, updated.enableLetterLongPress)
            putBoolean(KEY_CHINESE_PUNCT, updated.chinesePunctuation)
            putBoolean(KEY_FUZZY_RETROFLEX, updated.fuzzyRetroflex)
            putBoolean(KEY_FUZZY_NASAL, updated.fuzzyNasal)
            putBoolean(KEY_FUZZY_NLFR, updated.fuzzyInitialNLFR)
            putBoolean(KEY_CLOUD_PINYIN, updated.enableCloudPinyin)
            putBoolean(KEY_ENGLISH_PREDICTION, updated.enableEnglishPrediction)
            putBoolean(KEY_PINYIN_EMOJI, updated.enablePinyinEmoji)
            putBoolean(KEY_AUTO_SWITCH_NO_HW_KB, updated.autoSwitchImeWhenNoHardwareKeyboard)
            putBoolean(KEY_SOFT_KB_SPLIT_LANDSCAPE, land.splitEnabled)
            putInt(KEY_SOFT_KB_SPLIT_HALF_PCT, land.splitHalfPercent)
            putInt(KEY_SOFT_KB_HEIGHT_LEVEL, land.heightLevel)
            putBoolean(KEY_SOFT_KB_NUMPAD_LEFT, land.numpadLeft)
            putBoolean(KEY_SOFT_KB_FLOATING, land.floating)
            putInt(KEY_SOFT_KB_FLOATING_ALIGN, land.floatingAlign)
            putBoolean(KEY_SYMBOL_TRACKPAD_RELEASE_COMMIT, land.symbolTrackpadReleaseToCommit)
            putBoolean(KEY_SYMBOL_TRACKPAD_ON_LEFT, land.symbolTrackpadOnLeft)
            putInt(KEY_SYMBOL_SIDEBAR_WIDTH_DP, land.symbolSidebarWidthDp)
            putInt(KEY_SYMBOL_TRACKPAD_WIDTH_DP, land.symbolTrackpadWidthDp)
            putBoolean(KEY_PORTRAIT_SPLIT, port.splitEnabled)
            putInt(KEY_PORTRAIT_SPLIT_HALF_PCT, port.splitHalfPercent)
            putInt(KEY_PORTRAIT_HEIGHT_LEVEL, port.heightLevel)
            putBoolean(KEY_PORTRAIT_NUMPAD_LEFT, port.numpadLeft)
            putBoolean(KEY_PORTRAIT_FLOATING, port.floating)
            putInt(KEY_PORTRAIT_FLOATING_ALIGN, port.floatingAlign)
            putBoolean(KEY_PORTRAIT_SYM_RELEASE_COMMIT, port.symbolTrackpadReleaseToCommit)
            putBoolean(KEY_PORTRAIT_SYM_ON_LEFT, port.symbolTrackpadOnLeft)
            putInt(KEY_PORTRAIT_SYM_SIDEBAR_W, port.symbolSidebarWidthDp)
            putInt(KEY_PORTRAIT_SYM_TRACKPAD_W, port.symbolTrackpadWidthDp)
            putBoolean(KEY_ENABLE_FLICK_UP_SUB, updated.enableFlickUpSubLabel)
            putBoolean(KEY_ENABLE_SMART_DIGIT_PUNCT, updated.enableSmartDigitPunct)
            putBoolean(KEY_ENABLE_AUTO_PAIR, updated.enableAutoPairBrackets)
            putBoolean(KEY_ENABLE_AUTO_SPACE_CJK_LATIN, updated.enableAutoSpaceCjkLatin)
            putBoolean(KEY_ENABLE_AUTO_SPACE_MATH_OPS, updated.enableAutoSpaceMathOperators)
            putBoolean(KEY_ENABLE_CANDIDATE_TRACKPAD, updated.enableCandidateTrackpad)
            putBoolean(KEY_CANDIDATE_TRACKPAD_ON_LEFT, updated.candidateTrackpadOnLeft)
            putInt(KEY_CANDIDATE_TRACKPAD_WIDTH_DP, updated.candidateTrackpadWidthDp)
            putBoolean(KEY_ENABLE_SOFT_HAPTIC, updated.enableSoftHapticFeedback)
            putBoolean(KEY_ENABLE_SOFT_KEY_POPUP, updated.enableSoftKeyPopup)
            putInt(KEY_SOFT_FLOATING_WIDTH_LEVEL, updated.softFloatingWidthLevel)
            putInt(KEY_SOFT_FLOATING_OPACITY_PCT, updated.softFloatingOpacityPercent)
            putBoolean(KEY_ENABLE_MIXED_CN_EN, updated.enableMixedCnEnInput)
            putString(KEY_SOFT_TOOLBAR_ORDER, updated.softToolbarOrder.joinToString(","))
            putStringSet(KEY_SOFT_TOOLBAR_HIDDEN, updated.softToolbarHidden)
            putInt(KEY_SOFT_TOOLBAR_ALIGN, updated.softToolbarAlign)
            putBoolean(KEY_ENABLE_SHIFT_RIGHT_SWIPE_SELECT, updated.enableShiftRightSwipeSelect)
            putBoolean(KEY_ENABLE_SPLIT_SPACE_SELECT, updated.enableSplitSpaceSelect)
            putBoolean(KEY_SPLIT_SPACE_SELECT_ON_RIGHT, updated.splitSpaceSelectOnRight)
            putBoolean(KEY_ENABLE_TOPBAR_CLIP_SUGGESTION, updated.enableTopBarClipboardSuggestion)
            putString(KEY_LETTER_LONG_PRESS_MAP, serializeLetterLongPressMap(updated.letterLongPressMap))
            putString(KEY_KB_THEME_ID, updated.kbThemeId)
            putInt(KEY_KB_THEME_BG, updated.kbThemeBgColor)
            putInt(KEY_KB_THEME_KEY, updated.kbThemeKeyColor)
            putInt(KEY_KB_THEME_FN, updated.kbThemeFnColor)
            putInt(KEY_KB_THEME_ACCENT, updated.kbThemeAccentColor)
            putInt(KEY_KB_THEME_TEXT, updated.kbThemeTextColor)
            putInt(KEY_KB_KEY_CORNER_DP, updated.kbKeyCornerDp)
            putString(KEY_LAUNCHER_ICON_STYLE, updated.launcherIconStyle)
            putInt(KEY_OVERLAY_WIDTH, updated.overlayWidthDp)
            putInt(KEY_OVERLAY_HEIGHT, updated.overlayHeightDp)
            putString(KEY_CANDIDATE_POS_MODE, updated.candidatePositionMode.id)
            putBoolean(KEY_IDLE_PILL_COMPACT, updated.idlePillCompact)
            putBoolean(KEY_IDLE_PILL_DOCKED_RIGHT, updated.idlePillDockedRight)
            putBoolean(KEY_SYM_TRACKPAD_SAME_SIDE, updated.symbolTrackpadSameSideAsTabs)
            putBoolean(KEY_SYM_SHOW_TRACKPAD_PHONE, updated.symbolShowTrackpadOnPhone)
            putBoolean(KEY_PHONE_CLIP_PREVIEW_EXPANDED, updated.phoneClipboardPreviewExpanded)
            putBoolean(KEY_SOFT_BOTTOM_CHIN_ENABLED, updated.softKeyboardBottomChinEnabled)
            putInt(KEY_SOFT_BOTTOM_CHIN_HEIGHT_DP, updated.softKeyboardBottomChinHeightDp)
            putString(KEY_SOFT_BOTTOM_CHIN_RIGHT_ACTION, updated.softBottomChinRightAction)
            putBoolean(KEY_ENABLE_DYNAMIC_KEY_HIT, updated.enableDynamicKeyHitTarget)
            putBoolean(KEY_ENABLE_DYNAMIC_KEY_AUTOLEARN, updated.enableDynamicKeyHitAutoLearn)
            putString(KEY_SHUANGPIN_SCHEME, updated.shuangpinScheme.id)
            putBoolean(KEY_ENABLE_CHINESE_T9, updated.enableChineseT9)
            putBoolean(KEY_ENABLE_NEXT_WORD_PREDICTION, updated.enableNextWordPrediction)
            putBoolean(KEY_ENABLE_POST_DELETE_CORRECTION, updated.enablePostDeleteCorrection)
            putBoolean(KEY_SYNC_SOFT_HW_INPUT, updated.syncSoftHwInputSettings)
            putBoolean(KEY_HW_NEXT_WORD_PREDICTION, updated.hwNextWordPrediction)
            putInt(KEY_SOFT_POST_DELETE_MODE, updated.softPostDeleteMode.code)
            putInt(KEY_HW_POST_DELETE_MODE, updated.hwPostDeleteMode.code)
            putInt(KEY_CURSOR_GLIDE_MODE, updated.cursorGlideMode.code)
            putInt(KEY_CURSOR_GLIDE_TRIGGER_DP, updated.cursorGlideTriggerDp)
            putString(KEY_CHINESE_KEY_LAYOUT, updated.chineseKeyLayout.id)
            putBoolean(KEY_SOFT_SHOW_NUMBER_ROW, updated.softShowNumberRow)
            putString(KEY_SOFT_KEY_FLICK_MAP, serializeStringMap(updated.softKeyFlickMap))
            putString(KEY_SOFT_BOTTOM_ROW_ORDER, updated.softBottomRowOrder.joinToString(","))
            putStringSet(KEY_SOFT_BOTTOM_ROW_HIDDEN, updated.softBottomRowHidden)
            putBoolean(KEY_ENABLE_LONG_PRESS_SUB, updated.enableLongPressSubLabel)
            putInt(KEY_HW_BAR_SCALE_PERCENT, updated.hwCandidateBarScalePercent)
            putInt(KEY_HW_SOFT_KB_POLICY, updated.hwSoftKeyboardPolicy.code)
            putInt(KEY_SOFT_HAPTIC_STRENGTH, updated.softHapticStrength.code)
            putBoolean(KEY_SOFT_HAPTIC_COMPAT_CHANNEL, updated.softHapticCompatChannel)
            putBoolean(KEY_SPLIT_REPEAT_EXTRA_MIDLINE, updated.splitRepeatExtraMidlineKeys)
            putInt(KEY_SPLIT_VERTICAL_RAISE_DP, updated.splitVerticalRaiseDp)
            putBoolean(KEY_COMPACT_LEFT_SYMBOL_RAIL, updated.compactLeftSymbolRail)
            putBoolean(KEY_ENABLE_SPATIAL_TOUCH_GUARD, updated.enableSpatialTouchGuard)
            putBoolean(KEY_SOFT_SPACEBAR_GRAPHIC, updated.softSpacebarGraphic)
            putBoolean(KEY_ENABLE_CHEM_PINYIN_SUGGEST, updated.enableChemPinyinSuggest)
            putBoolean(KEY_FORCE_SOFT_IGNORE_HW, updated.forceSoftKeyboardIgnoreHw)
            putInt(KEY_SOFT_BOTTOM_CHIN_HORIZ_PADDING_DP, updated.softBottomChinHorizontalPaddingDp)
            putString(KEY_PINNED_SYMBOLS, updated.pinnedSymbols.joinToString("\u001F"))
            putString(KEY_LANDSCAPE_CHINESE_LAYOUT, land.chineseKeyLayout.id)
            putString(KEY_PORTRAIT_CHINESE_LAYOUT, port.chineseKeyLayout.id)
            putBoolean(KEY_LANDSCAPE_COMPACT_RAIL, land.compactLeftSymbolRail)
            putBoolean(KEY_PORTRAIT_COMPACT_RAIL, port.compactLeftSymbolRail)
            putInt(KEY_SOFT_CAPS_LOCK_MODE, updated.softCapsLockMode.code)
            putString(KEY_CUSTOM_THEME_PRESETS, serializeCustomThemePresetsJson(updated.customThemePresets))
            putBoolean(KEY_ENABLE_DIRECT_SYMBOL_SUGGEST, updated.enableDirectSymbolSuggest)
            putStringSet(KEY_DISABLED_SYMBOL_SUGGEST_CATS, updated.disabledSymbolSuggestCategories.map { it.toString() }.toSet())
            putStringSet(KEY_BLOCKED_SUGGEST_SYMBOLS, updated.blockedSuggestSymbols)
            putStringSet(KEY_DEMOTED_SUGGEST_SYMBOLS, updated.demotedSuggestSymbols)
            putBoolean(KEY_SOFT_PINNED_PINYIN_ROW, updated.softPinnedPinyinRow)
            apply()
        }
        _settings.value = updated
    }

    fun setSymbolTrackpadSameSideAsTabs(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_SYM_TRACKPAD_SAME_SIDE, enabled)?.apply()
        _settings.update { it.copy(symbolTrackpadSameSideAsTabs = enabled) }
    }

    fun setSymbolShowTrackpadOnPhone(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_SYM_SHOW_TRACKPAD_PHONE, enabled)?.apply()
        _settings.update { it.copy(symbolShowTrackpadOnPhone = enabled) }
    }

    fun setPhoneClipboardPreviewExpanded(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_PHONE_CLIP_PREVIEW_EXPANDED, enabled)?.apply()
        _settings.update { it.copy(phoneClipboardPreviewExpanded = enabled) }
    }

    fun setSoftKeyboardBottomChinEnabled(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_SOFT_BOTTOM_CHIN_ENABLED, enabled)?.apply()
        _settings.update { it.copy(softKeyboardBottomChinEnabled = enabled) }
    }

    fun setSoftKeyboardBottomChinHeightDp(heightDp: Int) {
        val clamped = heightDp.coerceIn(MIN_BOTTOM_CHIN_HEIGHT_DP, MAX_BOTTOM_CHIN_HEIGHT_DP)
        prefs?.edit()?.putInt(KEY_SOFT_BOTTOM_CHIN_HEIGHT_DP, clamped)?.apply()
        _settings.update { it.copy(softKeyboardBottomChinHeightDp = clamped) }
    }

    fun setSoftBottomChinRightAction(action: String) {
        val safe = action.takeIf { it in VALID_CHIN_ACTIONS } ?: CHIN_ACTION_CLIPBOARD
        prefs?.edit()?.putString(KEY_SOFT_BOTTOM_CHIN_RIGHT_ACTION, safe)?.apply()
        _settings.update { it.copy(softBottomChinRightAction = safe) }
    }

    fun setEnableDynamicKeyHitTarget(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_DYNAMIC_KEY_HIT, enabled)?.apply()
        _settings.update { it.copy(enableDynamicKeyHitTarget = enabled) }
    }

    fun setEnableDynamicKeyHitAutoLearn(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_DYNAMIC_KEY_AUTOLEARN, enabled)?.apply()
        _settings.update { it.copy(enableDynamicKeyHitAutoLearn = enabled) }
    }

    fun setKeyTouchOffsetJson(json: String) {
        prefs?.edit()?.putString(KEY_TOUCH_OFFSET_JSON, json)?.apply()
        _settings.update { it.copy(keyTouchOffsetJson = json) }
    }

    fun resetKeyTouchOffsets() {
        setKeyTouchOffsetJson("{}")
    }

    fun setShuangpinScheme(scheme: ShuangpinScheme) {
        prefs?.edit()?.putString(KEY_SHUANGPIN_SCHEME, scheme.id)?.apply()
        _settings.update { it.copy(shuangpinScheme = scheme) }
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
        _settings.update {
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
        _settings.update { cur ->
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
        _settings.update { cur ->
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
        _settings.update { it.copy(softCapsLockMode = mode) }
    }

    fun setSoftPinnedPinyinRow(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_SOFT_PINNED_PINYIN_ROW, enabled)?.apply()
        _settings.update { it.copy(softPinnedPinyinRow = enabled) }
    }

    fun setEnableDirectSymbolSuggest(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_DIRECT_SYMBOL_SUGGEST, enabled)?.apply()
        _settings.update { it.copy(enableDirectSymbolSuggest = enabled) }
    }

    fun toggleSymbolSuggestCategory(categoryId: Int) {
        _settings.update { cur ->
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
        _settings.update { cur ->
            val next = cur.blockedSuggestSymbols + s
            prefs?.edit()?.putStringSet(KEY_BLOCKED_SUGGEST_SYMBOLS, next)?.apply()
            cur.copy(blockedSuggestSymbols = next)
        }
    }

    fun unblockSuggestSymbol(symbol: String) {
        _settings.update { cur ->
            val next = cur.blockedSuggestSymbols - symbol
            prefs?.edit()?.putStringSet(KEY_BLOCKED_SUGGEST_SYMBOLS, next)?.apply()
            cur.copy(blockedSuggestSymbols = next)
        }
    }

    fun demoteSuggestSymbol(symbol: String) {
        val s = symbol.trim()
        if (s.isEmpty()) return
        _settings.update { cur ->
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
        _settings.update {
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
        _settings.update { cur ->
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
        _settings.update {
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
        _settings.update { cur ->
            val next = cur.customThemePresets.map { if (it.id == id) it.copy(name = clean) else it }
            prefs?.edit()?.putString(KEY_CUSTOM_THEME_PRESETS, serializeCustomThemePresetsJson(next))?.apply()
            cur.copy(customThemePresets = next)
        }
    }

    fun deleteCustomThemePreset(id: String) {
        _settings.update { cur ->
            val next = cur.customThemePresets.filterNot { it.id == id }
            prefs?.edit()?.putString(KEY_CUSTOM_THEME_PRESETS, serializeCustomThemePresetsJson(next))?.apply()
            val nextThemeId = if (cur.kbThemeId == id) "custom" else cur.kbThemeId
            if (nextThemeId != cur.kbThemeId) {
                prefs?.edit()?.putString(KEY_KB_THEME_ID, nextThemeId)?.apply()
            }
            cur.copy(customThemePresets = next, kbThemeId = nextThemeId)
        }
    }

    internal fun serializeCustomThemePresetsJson(presets: List<CustomThemePreset>): String {
        val sb = StringBuilder("[")
        presets.forEachIndexed { idx, p ->
            if (idx > 0) sb.append(',')
            sb.append("{\"id\":\"").append(SimpleJson.escapeString(p.id))
                .append("\",\"name\":\"").append(SimpleJson.escapeString(p.name))
                .append("\",\"bg\":").append(p.bgColor)
                .append(",\"key\":").append(p.keyColor)
                .append(",\"fn\":").append(p.fnColor)
                .append(",\"accent\":").append(p.accentColor)
                .append(",\"text\":").append(p.textColor)
                .append(",\"corner\":").append(p.keyCornerDp)
                .append('}')
        }
        sb.append(']')
        return sb.toString()
    }

    internal fun parseCustomThemePresetsJson(raw: String?): List<CustomThemePreset> {
        if (raw.isNullOrBlank()) return emptyList()
        val arr = SimpleJson.parseArray(raw) ?: return emptyList()
        val out = ArrayList<CustomThemePreset>(arr.size)
        for (item in arr) {
            @Suppress("UNCHECKED_CAST")
            val obj = item as? Map<String, Any?> ?: continue
            val id = (obj["id"] as? String).orEmpty().trim()
            val name = (obj["name"] as? String).orEmpty().trim()
            if (id.isEmpty() || name.isEmpty()) continue
            out.add(
                CustomThemePreset(
                    id = id,
                    name = name,
                    bgColor = (obj["bg"] as? Number)?.toInt() ?: 0xFF14161B.toInt(),
                    keyColor = (obj["key"] as? Number)?.toInt() ?: 0xFF2D3038.toInt(),
                    fnColor = (obj["fn"] as? Number)?.toInt() ?: 0xFF22252D.toInt(),
                    accentColor = (obj["accent"] as? Number)?.toInt() ?: 0xFF3B82F6.toInt(),
                    textColor = (obj["text"] as? Number)?.toInt() ?: 0xFFF2F4F8.toInt(),
                    keyCornerDp = ((obj["corner"] as? Number)?.toInt() ?: 9).coerceIn(4, 14)
                )
            )
        }
        return out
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
        _settings.value = cur.copy(
            syncSoftHwInputSettings = sync,
            hwNextWordPrediction = nextHwPred,
            hwPostDeleteMode = nextHwDel
        )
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
            _settings.value = cur.copy(enableNextWordPrediction = enabled, hwNextWordPrediction = enabled)
        } else if (isSoft) {
            prefs?.edit()?.putBoolean(KEY_ENABLE_NEXT_WORD_PREDICTION, enabled)?.apply()
            _settings.value = cur.copy(enableNextWordPrediction = enabled)
        } else {
            prefs?.edit()?.putBoolean(KEY_HW_NEXT_WORD_PREDICTION, enabled)?.apply()
            _settings.value = cur.copy(hwNextWordPrediction = enabled)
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
            _settings.value = cur.copy(
                softPostDeleteMode = mode,
                hwPostDeleteMode = mode,
                enablePostDeleteCorrection = anyOn
            )
        } else if (isSoft) {
            prefs?.edit()
                ?.putInt(KEY_SOFT_POST_DELETE_MODE, mode.code)
                ?.putBoolean(KEY_ENABLE_POST_DELETE_CORRECTION, anyOn)
                ?.apply()
            _settings.value = cur.copy(softPostDeleteMode = mode, enablePostDeleteCorrection = anyOn)
        } else {
            prefs?.edit()?.putInt(KEY_HW_POST_DELETE_MODE, mode.code)?.apply()
            _settings.value = cur.copy(hwPostDeleteMode = mode)
        }
    }

    fun setCursorGlideMode(mode: CursorGlideMode) {
        prefs?.edit()?.putInt(KEY_CURSOR_GLIDE_MODE, mode.code)?.apply()
        _settings.update { it.copy(cursorGlideMode = mode) }
    }

    fun setCursorGlideTriggerDp(dp: Int) {
        val clamped = dp.coerceIn(MIN_CURSOR_GLIDE_TRIGGER_DP, MAX_CURSOR_GLIDE_TRIGGER_DP)
        prefs?.edit()?.putInt(KEY_CURSOR_GLIDE_TRIGGER_DP, clamped)?.apply()
        _settings.update { it.copy(cursorGlideTriggerDp = clamped) }
    }

    fun setSoftShowNumberRow(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_SOFT_SHOW_NUMBER_ROW, enabled)?.apply()
        _settings.update { it.copy(softShowNumberRow = enabled) }
    }

    fun setEnableLongPressSubLabel(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_LONG_PRESS_SUB, enabled)?.apply()
        _settings.update { it.copy(enableLongPressSubLabel = enabled) }
    }

    fun setHwCandidateBarScalePercent(percent: Int) {
        val clamped = percent.coerceIn(MIN_HW_BAR_SCALE_PERCENT, MAX_HW_BAR_SCALE_PERCENT)
        prefs?.edit()?.putInt(KEY_HW_BAR_SCALE_PERCENT, clamped)?.apply()
        _settings.update { it.copy(hwCandidateBarScalePercent = clamped) }
    }

    fun setHwSoftKeyboardPolicy(policy: HwSoftKeyboardPolicy) {
        prefs?.edit()?.putInt(KEY_HW_SOFT_KB_POLICY, policy.code)?.apply()
        _settings.update { it.copy(hwSoftKeyboardPolicy = policy) }
    }

    fun setSoftHapticStrength(strength: SoftHapticStrength) {
        prefs?.edit()?.putInt(KEY_SOFT_HAPTIC_STRENGTH, strength.code)?.apply()
        _settings.update { it.copy(softHapticStrength = strength) }
    }

    fun setSoftHapticCompatChannel(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_SOFT_HAPTIC_COMPAT_CHANNEL, enabled)?.apply()
        _settings.update { it.copy(softHapticCompatChannel = enabled) }
    }

    fun setSplitRepeatExtraMidlineKeys(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_SPLIT_REPEAT_EXTRA_MIDLINE, enabled)?.apply()
        _settings.update { it.copy(splitRepeatExtraMidlineKeys = enabled) }
    }

    fun setSplitVerticalRaiseDp(dp: Int) {
        val clamped = dp.coerceIn(0, 160)
        prefs?.edit()?.putInt(KEY_SPLIT_VERTICAL_RAISE_DP, clamped)?.apply()
        _settings.update { it.copy(splitVerticalRaiseDp = clamped) }
    }

    fun setCompactLeftSymbolRail(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_COMPACT_LEFT_SYMBOL_RAIL, enabled)?.apply()
        _settings.update { it.copy(compactLeftSymbolRail = enabled) }
    }

    fun setEnableSpatialTouchGuard(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_SPATIAL_TOUCH_GUARD, enabled)?.apply()
        _settings.update { it.copy(enableSpatialTouchGuard = enabled) }
    }

    fun setOnboardingPlaygroundCompleted(completed: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ONBOARDING_PLAYGROUND_DONE, completed)?.apply()
        _settings.update { it.copy(onboardingPlaygroundCompleted = completed) }
    }

    fun setSoftSpacebarGraphic(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_SOFT_SPACEBAR_GRAPHIC, enabled)?.apply()
        _settings.update { it.copy(softSpacebarGraphic = enabled) }
    }

    fun setEnableChemPinyinSuggest(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLE_CHEM_PINYIN_SUGGEST, enabled)?.apply()
        _settings.update { it.copy(enableChemPinyinSuggest = enabled) }
    }

    fun setEnabledExtDictPacks(packIds: Set<String>) {
        prefs?.edit()?.putStringSet(KEY_ENABLED_EXT_DICT_PACKS, packIds)?.apply()
        _settings.update { it.copy(enabledExtDictPacks = packIds) }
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
        _settings.update { it.copy(pinnedSymbols = next) }
        return nowPinned
    }

    fun setForceSoftKeyboardIgnoreHw(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_FORCE_SOFT_IGNORE_HW, enabled)?.apply()
        _settings.update { it.copy(forceSoftKeyboardIgnoreHw = enabled) }
    }

    fun setSoftBottomChinHorizontalPaddingDp(paddingDp: Int) {
        val clamped = paddingDp.coerceIn(MIN_BOTTOM_CHIN_HORIZ_PADDING_DP, MAX_BOTTOM_CHIN_HORIZ_PADDING_DP)
        prefs?.edit()?.putInt(KEY_SOFT_BOTTOM_CHIN_HORIZ_PADDING_DP, clamped)?.apply()
        _settings.update { it.copy(softBottomChinHorizontalPaddingDp = clamped) }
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
        _settings.update { it.copy(softKeyFlickMap = updated) }
    }

    fun resetSoftKeyFlickMap() {
        prefs?.edit()?.putString(KEY_SOFT_KEY_FLICK_MAP, "{}")?.apply()
        _settings.update { it.copy(softKeyFlickMap = emptyMap()) }
    }

    fun setSoftBottomRowOrder(orderIds: List<String>) {
        val normalized = SoftBottomKey.normalizeOrder(orderIds)
        prefs?.edit()?.putString(KEY_SOFT_BOTTOM_ROW_ORDER, normalized.joinToString(","))?.apply()
        _settings.update { it.copy(softBottomRowOrder = normalized) }
    }

    fun toggleSoftBottomKeyVisible(keyId: String) {
        val spec = SoftBottomKey.fromId(keyId) ?: return
        if (!spec.canHide) return
        val cur = _settings.value.softBottomRowHidden
        val next = if (keyId in cur) cur - keyId else cur + keyId
        prefs?.edit()?.putStringSet(KEY_SOFT_BOTTOM_ROW_HIDDEN, next)?.apply()
        _settings.update { it.copy(softBottomRowHidden = next) }
    }

    fun resetSoftBottomRow() {
        prefs?.edit()
            ?.putString(KEY_SOFT_BOTTOM_ROW_ORDER, SoftBottomKey.defaultOrderIds.joinToString(","))
            ?.putStringSet(KEY_SOFT_BOTTOM_ROW_HIDDEN, emptySet())
            ?.apply()
        _settings.value = _settings.value.copy(
            softBottomRowOrder = SoftBottomKey.defaultOrderIds,
            softBottomRowHidden = emptySet()
        )
    }

    private fun jsonEscape(raw: String): String = buildString(raw.length + 4) {
        for (ch in raw) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }

    private fun jsonUnescape(raw: String): String {
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            if (ch == '\\' && i + 1 < raw.length) {
                when (val nxt = raw[i + 1]) {
                    '\\' -> sb.append('\\')
                    '"' -> sb.append('"')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    else -> sb.append(nxt)
                }
                i += 2
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }

    fun exportSoftLayoutProfileJson(s: PadKeySettings = _settings.value): String = buildString {
        appendLine("{")
        appendLine("  \"format\": \"chisakey_layout_v1\",")
        appendLine("  \"chineseKeyLayout\": \"${jsonEscape(s.effectiveChineseKeyLayout().id)}\",")
        appendLine("  \"softShowNumberRow\": ${s.softShowNumberRow},")
        appendLine("  \"enableFlickUpSubLabel\": ${s.enableFlickUpSubLabel},")
        appendLine("  \"cursorGlideMode\": ${s.cursorGlideMode.code},")
        appendLine("  \"cursorGlideTriggerDp\": ${s.cursorGlideTriggerDp},")
        append("  \"softBottomRowOrder\": [")
        append(s.softBottomRowOrder.joinToString(", ") { "\"${jsonEscape(it)}\"" })
        appendLine("],")
        append("  \"softBottomRowHidden\": [")
        append(s.softBottomRowHidden.joinToString(", ") { "\"${jsonEscape(it)}\"" })
        appendLine("],")
        append("  \"softKeyFlickMap\": {")
        append(s.softKeyFlickMap.entries.joinToString(", ") { (k, v) -> "\"${jsonEscape(k)}\": \"${jsonEscape(v)}\"" })
        appendLine("}")
        append("}")
    }

    /** Persists learned touch offsets to disk without emitting a hot StateFlow recomposition across the entire keyboard. */
    fun setKeyTouchOffsetJsonSilent(json: String) {
        prefs?.edit()?.putString(KEY_TOUCH_OFFSET_JSON, json)?.apply()
    }

    fun importSoftLayoutProfileJson(rawJson: String): Boolean {
        val trimmed = rawJson.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return false
        return try {
            val obj = SimpleJson.parseObject(trimmed) ?: return false
            val cur = _settings.value

            fun optStrList(key: String): List<String>? {
                val arr = obj[key] as? List<*> ?: return null
                return arr.mapNotNull { it as? String }
            }

            fun optStrMap(key: String): Map<String, String>? {
                @Suppress("UNCHECKED_CAST")
                val mObj = obj[key] as? Map<String, Any?> ?: return null
                val out = LinkedHashMap<String, String>()
                for ((rawK, rawV) in mObj) {
                    val k = rawK.trim().lowercase()
                    val v = (rawV as? String).orEmpty().take(24)
                    if (k.isNotEmpty()) out[k] = v
                }
                return out
            }

            val layout = ChineseKeyLayout.fromId((obj["chineseKeyLayout"] as? String) ?: cur.chineseKeyLayout.id)
            val showNum = (obj["softShowNumberRow"] as? Boolean) ?: cur.softShowNumberRow
            val flickOn = (obj["enableFlickUpSubLabel"] as? Boolean) ?: cur.enableFlickUpSubLabel
            val glideMode = CursorGlideMode.fromCode((obj["cursorGlideMode"] as? Number)?.toInt() ?: cur.cursorGlideMode.code)
            val glideDp = ((obj["cursorGlideTriggerDp"] as? Number)?.toInt() ?: cur.cursorGlideTriggerDp)
                .coerceIn(MIN_CURSOR_GLIDE_TRIGGER_DP, MAX_CURSOR_GLIDE_TRIGGER_DP)
            val bottomOrder = optStrList("softBottomRowOrder")?.let { SoftBottomKey.normalizeOrder(it) }
                ?: cur.softBottomRowOrder
            val bottomHidden = optStrList("softBottomRowHidden")?.let { SoftBottomKey.normalizeHidden(it.toSet()) }
                ?: cur.softBottomRowHidden
            val flickMap = optStrMap("softKeyFlickMap") ?: cur.softKeyFlickMap

            prefs?.edit()?.apply {
                putString(KEY_CHINESE_KEY_LAYOUT, layout.id)
                putBoolean(KEY_ENABLE_CHINESE_T9, layout == ChineseKeyLayout.T9_9)
                putBoolean(KEY_SOFT_SHOW_NUMBER_ROW, showNum)
                putBoolean(KEY_ENABLE_FLICK_UP_SUB, flickOn)
                putInt(KEY_CURSOR_GLIDE_MODE, glideMode.code)
                putInt(KEY_CURSOR_GLIDE_TRIGGER_DP, glideDp)
                putString(KEY_SOFT_BOTTOM_ROW_ORDER, bottomOrder.joinToString(","))
                putStringSet(KEY_SOFT_BOTTOM_ROW_HIDDEN, bottomHidden)
                putString(KEY_SOFT_KEY_FLICK_MAP, serializeStringMap(flickMap))
                apply()
            }
            _settings.update {
                it.copy(
                    chineseKeyLayout = layout,
                    enableChineseT9 = layout == ChineseKeyLayout.T9_9,
                    softShowNumberRow = showNum,
                    enableFlickUpSubLabel = flickOn,
                    cursorGlideMode = glideMode,
                    cursorGlideTriggerDp = glideDp,
                    softBottomRowOrder = bottomOrder,
                    softBottomRowHidden = bottomHidden,
                    softKeyFlickMap = flickMap
                )
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    internal fun parseStringMapJson(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        val obj = SimpleJson.parseObject(raw) ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        for ((rawK, rawV) in obj) {
            val k = rawK.trim().lowercase()
            val v = (rawV as? String).orEmpty().take(24)
            if (k.isNotEmpty()) out[k] = v
        }
        return out
    }

    internal fun serializeStringMap(map: Map<String, String>): String =
        map.entries.joinToString(prefix = "{", postfix = "}", separator = ",") { (k, v) ->
            "\"${jsonEscape(k)}\":\"${jsonEscape(v)}\""
        }
}
