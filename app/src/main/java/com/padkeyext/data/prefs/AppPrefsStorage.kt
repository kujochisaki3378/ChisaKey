package com.padkeyext.data.prefs

import android.content.SharedPreferences
import com.padkeyext.data.pinyin.ShuangpinScheme

internal object AppPrefsStorage {

    fun readSettings(sp: SharedPreferences): PadKeySettings {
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
            sp.getBoolean(KEY_LANDSCAPE_COMPACT_RAIL, AppPrefs.DEFAULT_LANDSCAPE_PROFILE.compactLeftSymbolRail)
        } else {
            legacyRail
        }
        val portRail = if (sp.contains(KEY_PORTRAIT_COMPACT_RAIL)) {
            sp.getBoolean(KEY_PORTRAIT_COMPACT_RAIL, AppPrefs.DEFAULT_PORTRAIT_PROFILE.compactLeftSymbolRail)
        } else {
            AppPrefs.DEFAULT_PORTRAIT_PROFILE.compactLeftSymbolRail
        }
        val legacyChinEnabled = sp.getBoolean(KEY_SOFT_BOTTOM_CHIN_ENABLED, true)
        val legacyChinHeight = sp.getInt(KEY_SOFT_BOTTOM_CHIN_HEIGHT_DP, AppPrefs.DEFAULT_BOTTOM_CHIN_HEIGHT_DP)
            .coerceIn(AppPrefs.MIN_BOTTOM_CHIN_HEIGHT_DP, AppPrefs.MAX_BOTTOM_CHIN_HEIGHT_DP)
        val legacyChinPad = sp.getInt(KEY_SOFT_BOTTOM_CHIN_HORIZ_PADDING_DP, AppPrefs.DEFAULT_BOTTOM_CHIN_HORIZ_PADDING_DP)
            .coerceIn(AppPrefs.MIN_BOTTOM_CHIN_HORIZ_PADDING_DP, AppPrefs.MAX_BOTTOM_CHIN_HORIZ_PADDING_DP)
        val legacyNumberRow = sp.getBoolean(KEY_SOFT_SHOW_NUMBER_ROW, false)
        val legacyPinnedPinyin = sp.getBoolean(KEY_SOFT_PINNED_PINYIN_ROW, false)
        val legacyTrackpadEnabled = sp.getBoolean(KEY_ENABLE_CANDIDATE_TRACKPAD, true)
        val legacyTrackpadLeft = sp.getBoolean(KEY_CANDIDATE_TRACKPAD_ON_LEFT, false)
        val legacyTrackpadW = sp.getInt(KEY_CANDIDATE_TRACKPAD_WIDTH_DP, AppPrefs.DEFAULT_CANDIDATE_TRACKPAD_WIDTH_DP)
            .coerceIn(AppPrefs.MIN_CANDIDATE_TRACKPAD_WIDTH_DP, AppPrefs.MAX_CANDIDATE_TRACKPAD_WIDTH_DP)
        val legacyBottomOrder = SoftBottomKey.normalizeOrder(
            sp.getString(KEY_SOFT_BOTTOM_ROW_ORDER, null)?.split(',') ?: SoftBottomKey.defaultOrderIds
        )
        val legacyBottomHidden = SoftBottomKey.normalizeHidden(
            sp.getStringSet(KEY_SOFT_BOTTOM_ROW_HIDDEN, emptySet())?.toSet() ?: emptySet()
        )
        fun readBool(key: String, fallback: Boolean) = if (sp.contains(key)) sp.getBoolean(key, fallback) else fallback
        fun readIntClamped(key: String, fallback: Int, minV: Int, maxV: Int) =
            (if (sp.contains(key)) sp.getInt(key, fallback) else fallback).coerceIn(minV, maxV)
        fun readOrder(key: String, fallback: List<String>) =
            sp.getString(key, null)?.let { SoftBottomKey.normalizeOrder(it.split(',')) } ?: fallback
        fun readHidden(key: String, fallback: Set<String>) =
            if (sp.contains(key)) SoftBottomKey.normalizeHidden(sp.getStringSet(key, fallback)?.toSet() ?: fallback) else fallback
        return PadKeySettings(
            clipboardHotkey = TriggerHotkey.fromId(
                sp.getString(KEY_CLIPBOARD_HOTKEY, null),
                TriggerHotkey.ALT_V
            ),
            symbolHotkey = TriggerHotkey.fromId(
                sp.getString(KEY_SYMBOL_HOTKEY, null),
                TriggerHotkey.ALT_S
            ),
            ignoreSensitiveClips = sp.getBoolean(KEY_IGNORE_SENSITIVE, true),
            ignoredPackages = sp.getStringSet(KEY_IGNORED_PACKAGES, AppPrefs.DEFAULT_IGNORED_PACKAGES)?.toSet()
                ?: AppPrefs.DEFAULT_IGNORED_PACKAGES,
            enableSymbolLongPress = sp.getBoolean(KEY_SYMBOL_LONG_PRESS, true),
            enableLetterLongPress = sp.getBoolean(KEY_LETTER_LONG_PRESS, false),
            chinesePunctuation = sp.getBoolean(KEY_CHINESE_PUNCT, true),
            fuzzyRetroflex = sp.getBoolean(KEY_FUZZY_RETROFLEX, true),
            fuzzyNasal = sp.getBoolean(KEY_FUZZY_NASAL, true),
            fuzzyInitialNLFR = sp.getBoolean(KEY_FUZZY_NLFR, false),
            enableCloudPinyin = sp.getBoolean(KEY_CLOUD_PINYIN, false),
            enableEnglishPrediction = sp.getBoolean(KEY_ENGLISH_PREDICTION, true),
            enablePinyinEmoji = sp.getBoolean(KEY_PINYIN_EMOJI, true),
            autoSwitchImeWhenNoHardwareKeyboard = sp.getBoolean(KEY_AUTO_SWITCH_NO_HW_KB, false),
            landscapeSoftProfile = SoftKeyboardOrientationProfile(
                splitEnabled = sp.getBoolean(KEY_SOFT_KB_SPLIT_LANDSCAPE, AppPrefs.DEFAULT_LANDSCAPE_PROFILE.splitEnabled),
                splitHalfPercent = sp.getInt(KEY_SOFT_KB_SPLIT_HALF_PCT, AppPrefs.DEFAULT_LANDSCAPE_PROFILE.splitHalfPercent)
                    .coerceIn(AppPrefs.MIN_SPLIT_HALF_PERCENT, AppPrefs.MAX_SPLIT_HALF_PERCENT),
                heightLevel = sp.getInt(KEY_SOFT_KB_HEIGHT_LEVEL, AppPrefs.DEFAULT_LANDSCAPE_PROFILE.heightLevel).coerceIn(0, 2),
                numpadLeft = sp.getBoolean(KEY_SOFT_KB_NUMPAD_LEFT, AppPrefs.DEFAULT_LANDSCAPE_PROFILE.numpadLeft),
                floating = sp.getBoolean(KEY_SOFT_KB_FLOATING, AppPrefs.DEFAULT_LANDSCAPE_PROFILE.floating),
                floatingAlign = sp.getInt(KEY_SOFT_KB_FLOATING_ALIGN, AppPrefs.DEFAULT_LANDSCAPE_PROFILE.floatingAlign).coerceIn(0, 2),
                symbolTrackpadReleaseToCommit = sp.getBoolean(
                    KEY_SYMBOL_TRACKPAD_RELEASE_COMMIT,
                    AppPrefs.DEFAULT_LANDSCAPE_PROFILE.symbolTrackpadReleaseToCommit
                ),
                symbolTrackpadOnLeft = sp.getBoolean(
                    KEY_SYMBOL_TRACKPAD_ON_LEFT,
                    AppPrefs.DEFAULT_LANDSCAPE_PROFILE.symbolTrackpadOnLeft
                ),
                symbolSidebarWidthDp = sp.getInt(
                    KEY_SYMBOL_SIDEBAR_WIDTH_DP,
                    AppPrefs.DEFAULT_LANDSCAPE_PROFILE.symbolSidebarWidthDp
                ).coerceIn(AppPrefs.MIN_SYMBOL_SIDEBAR_WIDTH_DP, AppPrefs.MAX_SYMBOL_SIDEBAR_WIDTH_DP),
                symbolTrackpadWidthDp = sp.getInt(
                    KEY_SYMBOL_TRACKPAD_WIDTH_DP,
                    AppPrefs.DEFAULT_LANDSCAPE_PROFILE.symbolTrackpadWidthDp
                ).coerceIn(AppPrefs.MIN_SYMBOL_TRACKPAD_WIDTH_DP, AppPrefs.MAX_SYMBOL_TRACKPAD_WIDTH_DP),
                chineseKeyLayout = landLayout,
                compactLeftSymbolRail = landRail,
                bottomChinEnabled = readBool(KEY_LANDSCAPE_BOTTOM_CHIN_ENABLED, legacyChinEnabled),
                bottomChinHeightDp = readIntClamped(KEY_LANDSCAPE_BOTTOM_CHIN_HEIGHT_DP, legacyChinHeight, AppPrefs.MIN_BOTTOM_CHIN_HEIGHT_DP, AppPrefs.MAX_BOTTOM_CHIN_HEIGHT_DP),
                bottomChinHorizontalPaddingDp = readIntClamped(KEY_LANDSCAPE_BOTTOM_CHIN_HORIZ_PAD_DP, legacyChinPad, AppPrefs.MIN_BOTTOM_CHIN_HORIZ_PADDING_DP, AppPrefs.MAX_BOTTOM_CHIN_HORIZ_PADDING_DP),
                showNumberRow = readBool(KEY_LANDSCAPE_SHOW_NUMBER_ROW, legacyNumberRow),
                pinnedPinyinRow = readBool(KEY_LANDSCAPE_PINNED_PINYIN_ROW, legacyPinnedPinyin),
                enableCandidateTrackpad = readBool(KEY_LANDSCAPE_ENABLE_CAND_TRACKPAD, legacyTrackpadEnabled),
                candidateTrackpadOnLeft = readBool(KEY_LANDSCAPE_CAND_TRACKPAD_LEFT, legacyTrackpadLeft),
                candidateTrackpadWidthDp = readIntClamped(KEY_LANDSCAPE_CAND_TRACKPAD_W_DP, legacyTrackpadW, AppPrefs.MIN_CANDIDATE_TRACKPAD_WIDTH_DP, AppPrefs.MAX_CANDIDATE_TRACKPAD_WIDTH_DP),
                bottomRowOrder = readOrder(KEY_LANDSCAPE_BOTTOM_ROW_ORDER, legacyBottomOrder),
                bottomRowHidden = readHidden(KEY_LANDSCAPE_BOTTOM_ROW_HIDDEN, legacyBottomHidden)
            ),
            portraitSoftProfile = SoftKeyboardOrientationProfile(
                splitEnabled = sp.getBoolean(KEY_PORTRAIT_SPLIT, AppPrefs.DEFAULT_PORTRAIT_PROFILE.splitEnabled),
                splitHalfPercent = sp.getInt(KEY_PORTRAIT_SPLIT_HALF_PCT, AppPrefs.DEFAULT_PORTRAIT_PROFILE.splitHalfPercent)
                    .coerceIn(AppPrefs.MIN_SPLIT_HALF_PERCENT, AppPrefs.MAX_SPLIT_HALF_PERCENT),
                heightLevel = sp.getInt(KEY_PORTRAIT_HEIGHT_LEVEL, AppPrefs.DEFAULT_PORTRAIT_PROFILE.heightLevel).coerceIn(0, 2),
                numpadLeft = sp.getBoolean(KEY_PORTRAIT_NUMPAD_LEFT, AppPrefs.DEFAULT_PORTRAIT_PROFILE.numpadLeft),
                floating = sp.getBoolean(KEY_PORTRAIT_FLOATING, AppPrefs.DEFAULT_PORTRAIT_PROFILE.floating),
                floatingAlign = sp.getInt(KEY_PORTRAIT_FLOATING_ALIGN, AppPrefs.DEFAULT_PORTRAIT_PROFILE.floatingAlign).coerceIn(0, 2),
                symbolTrackpadReleaseToCommit = sp.getBoolean(
                    KEY_PORTRAIT_SYM_RELEASE_COMMIT,
                    AppPrefs.DEFAULT_PORTRAIT_PROFILE.symbolTrackpadReleaseToCommit
                ),
                symbolTrackpadOnLeft = sp.getBoolean(
                    KEY_PORTRAIT_SYM_ON_LEFT,
                    AppPrefs.DEFAULT_PORTRAIT_PROFILE.symbolTrackpadOnLeft
                ),
                symbolSidebarWidthDp = sp.getInt(
                    KEY_PORTRAIT_SYM_SIDEBAR_W,
                    AppPrefs.DEFAULT_PORTRAIT_PROFILE.symbolSidebarWidthDp
                ).coerceIn(AppPrefs.MIN_SYMBOL_SIDEBAR_WIDTH_DP, AppPrefs.MAX_SYMBOL_SIDEBAR_WIDTH_DP),
                symbolTrackpadWidthDp = sp.getInt(
                    KEY_PORTRAIT_SYM_TRACKPAD_W,
                    AppPrefs.DEFAULT_PORTRAIT_PROFILE.symbolTrackpadWidthDp
                ).coerceIn(AppPrefs.MIN_SYMBOL_TRACKPAD_WIDTH_DP, AppPrefs.MAX_SYMBOL_TRACKPAD_WIDTH_DP),
                chineseKeyLayout = portLayout,
                compactLeftSymbolRail = portRail,
                bottomChinEnabled = readBool(KEY_PORTRAIT_BOTTOM_CHIN_ENABLED, legacyChinEnabled),
                bottomChinHeightDp = readIntClamped(KEY_PORTRAIT_BOTTOM_CHIN_HEIGHT_DP, legacyChinHeight, AppPrefs.MIN_BOTTOM_CHIN_HEIGHT_DP, AppPrefs.MAX_BOTTOM_CHIN_HEIGHT_DP),
                bottomChinHorizontalPaddingDp = readIntClamped(KEY_PORTRAIT_BOTTOM_CHIN_HORIZ_PAD_DP, legacyChinPad, AppPrefs.MIN_BOTTOM_CHIN_HORIZ_PADDING_DP, AppPrefs.MAX_BOTTOM_CHIN_HORIZ_PADDING_DP),
                showNumberRow = readBool(KEY_PORTRAIT_SHOW_NUMBER_ROW, legacyNumberRow),
                pinnedPinyinRow = readBool(KEY_PORTRAIT_PINNED_PINYIN_ROW, legacyPinnedPinyin),
                enableCandidateTrackpad = readBool(KEY_PORTRAIT_ENABLE_CAND_TRACKPAD, legacyTrackpadEnabled),
                candidateTrackpadOnLeft = readBool(KEY_PORTRAIT_CAND_TRACKPAD_LEFT, legacyTrackpadLeft),
                candidateTrackpadWidthDp = readIntClamped(KEY_PORTRAIT_CAND_TRACKPAD_W_DP, legacyTrackpadW, AppPrefs.MIN_CANDIDATE_TRACKPAD_WIDTH_DP, AppPrefs.MAX_CANDIDATE_TRACKPAD_WIDTH_DP),
                bottomRowOrder = readOrder(KEY_PORTRAIT_BOTTOM_ROW_ORDER, legacyBottomOrder),
                bottomRowHidden = readHidden(KEY_PORTRAIT_BOTTOM_ROW_HIDDEN, legacyBottomHidden)
            ),
            enableFlickUpSubLabel = sp.getBoolean(KEY_ENABLE_FLICK_UP_SUB, true),
            enableSmartDigitPunct = sp.getBoolean(KEY_ENABLE_SMART_DIGIT_PUNCT, true),
            enableAutoPairBrackets = sp.getBoolean(KEY_ENABLE_AUTO_PAIR, true),
            enableAutoSpaceCjkLatin = sp.getBoolean(KEY_ENABLE_AUTO_SPACE_CJK_LATIN, false),
            enableAutoSpaceMathOperators = sp.getBoolean(KEY_ENABLE_AUTO_SPACE_MATH_OPS, false),
            enableCandidateTrackpad = sp.getBoolean(KEY_ENABLE_CANDIDATE_TRACKPAD, true),
            candidateTrackpadOnLeft = sp.getBoolean(KEY_CANDIDATE_TRACKPAD_ON_LEFT, false),
            candidateTrackpadWidthDp = sp.getInt(KEY_CANDIDATE_TRACKPAD_WIDTH_DP, AppPrefs.DEFAULT_CANDIDATE_TRACKPAD_WIDTH_DP)
                .coerceIn(AppPrefs.MIN_CANDIDATE_TRACKPAD_WIDTH_DP, AppPrefs.MAX_CANDIDATE_TRACKPAD_WIDTH_DP),
            enableSoftHapticFeedback = sp.getBoolean(KEY_ENABLE_SOFT_HAPTIC, true),
            enableSoftKeyPopup = sp.getBoolean(KEY_ENABLE_SOFT_KEY_POPUP, true),
            softFloatingWidthLevel = sp.getInt(KEY_SOFT_FLOATING_WIDTH_LEVEL, 1).coerceIn(0, 2),
            softFloatingOpacityPercent = sp.getInt(KEY_SOFT_FLOATING_OPACITY_PCT, 96)
                .coerceIn(AppPrefs.MIN_FLOATING_OPACITY_PERCENT, AppPrefs.MAX_FLOATING_OPACITY_PERCENT),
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
            letterLongPressMap = AppPrefsSerialization.parseLetterLongPressJson(sp.getString(KEY_LETTER_LONG_PRESS_MAP, null)),
            kbThemeId = sp.getString(KEY_KB_THEME_ID, "system") ?: "system",
            kbThemeBgColor = sp.getInt(KEY_KB_THEME_BG, 0xFF14161B.toInt()),
            kbThemeKeyColor = sp.getInt(KEY_KB_THEME_KEY, 0xFF2D3038.toInt()),
            kbThemeFnColor = sp.getInt(KEY_KB_THEME_FN, 0xFF22252D.toInt()),
            kbThemeAccentColor = sp.getInt(KEY_KB_THEME_ACCENT, 0xFF3B82F6.toInt()),
            kbThemeTextColor = sp.getInt(KEY_KB_THEME_TEXT, 0xFFF2F4F8.toInt()),
            kbKeyCornerDp = sp.getInt(KEY_KB_KEY_CORNER_DP, 9).coerceIn(4, 14),
            launcherIconStyle = sp.getString(KEY_LAUNCHER_ICON_STYLE, "dark") ?: "dark",
            lastHotwordSyncTime = sp.getLong(KEY_HOTWORD_SYNC_TIME, 0L),
            overlayWidthDp = sp.getInt(KEY_OVERLAY_WIDTH, AppPrefs.DEFAULT_OVERLAY_WIDTH_DP)
                .coerceIn(AppPrefs.MIN_OVERLAY_WIDTH_DP, AppPrefs.MAX_OVERLAY_WIDTH_DP),
            overlayHeightDp = sp.getInt(KEY_OVERLAY_HEIGHT, AppPrefs.DEFAULT_OVERLAY_HEIGHT_DP)
                .coerceIn(AppPrefs.MIN_OVERLAY_HEIGHT_DP, AppPrefs.MAX_OVERLAY_HEIGHT_DP),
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
            softKeyboardBottomChinHeightDp = sp.getInt(KEY_SOFT_BOTTOM_CHIN_HEIGHT_DP, AppPrefs.DEFAULT_BOTTOM_CHIN_HEIGHT_DP)
                .coerceIn(AppPrefs.MIN_BOTTOM_CHIN_HEIGHT_DP, AppPrefs.MAX_BOTTOM_CHIN_HEIGHT_DP),
            softBottomChinRightAction = sp.getString(KEY_SOFT_BOTTOM_CHIN_RIGHT_ACTION, AppPrefs.CHIN_ACTION_CLIPBOARD)
                ?.takeIf { it in AppPrefs.VALID_CHIN_ACTIONS } ?: AppPrefs.CHIN_ACTION_CLIPBOARD,
            enableDynamicKeyHitTarget = sp.getBoolean(KEY_ENABLE_DYNAMIC_KEY_HIT, true),
            enableDynamicKeyHitAutoLearn = sp.getBoolean(KEY_ENABLE_DYNAMIC_KEY_AUTOLEARN, true),
            keyTouchOffsetJson = sp.getString(KEY_TOUCH_OFFSET_JSON, "{}") ?: "{}",
            shuangpinScheme = ShuangpinScheme.fromId(sp.getString(KEY_SHUANGPIN_SCHEME, null)),
            shuangpinDisplayRawKeys = sp.getBoolean(KEY_SHUANGPIN_DISPLAY_RAW_KEYS, false),
            enableChineseT9 = sp.getBoolean(KEY_ENABLE_CHINESE_T9, false),
            enableNextWordPrediction = sp.getBoolean(KEY_ENABLE_NEXT_WORD_PREDICTION, true),
            enablePostDeleteCorrection = sp.getBoolean(KEY_ENABLE_POST_DELETE_CORRECTION, true),
            syncSoftHwInputSettings = sp.getBoolean(KEY_SYNC_SOFT_HW_INPUT, true),
            enableHwIdleSuggestions = sp.getBoolean(KEY_ENABLE_HW_IDLE_SUGGESTIONS, true),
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
            cursorGlideTriggerDp = sp.getInt(KEY_CURSOR_GLIDE_TRIGGER_DP, AppPrefs.DEFAULT_CURSOR_GLIDE_TRIGGER_DP)
                .coerceIn(AppPrefs.MIN_CURSOR_GLIDE_TRIGGER_DP, AppPrefs.MAX_CURSOR_GLIDE_TRIGGER_DP),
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
            softKeyFlickMap = AppPrefsSerialization.parseStringMapJson(sp.getString(KEY_SOFT_KEY_FLICK_MAP, null)),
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
            hwCandidateBarScalePercent = sp.getInt(KEY_HW_BAR_SCALE_PERCENT, AppPrefs.DEFAULT_HW_BAR_SCALE_PERCENT)
                .coerceIn(AppPrefs.MIN_HW_BAR_SCALE_PERCENT, AppPrefs.MAX_HW_BAR_SCALE_PERCENT),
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
                AppPrefs.DEFAULT_BOTTOM_CHIN_HORIZ_PADDING_DP
            ).coerceIn(AppPrefs.MIN_BOTTOM_CHIN_HORIZ_PADDING_DP, AppPrefs.MAX_BOTTOM_CHIN_HORIZ_PADDING_DP),
            softHapticCompatChannel = sp.getBoolean(KEY_SOFT_HAPTIC_COMPAT_CHANNEL, false),
            splitRepeatExtraMidlineKeys = sp.getBoolean(KEY_SPLIT_REPEAT_EXTRA_MIDLINE, true),
            splitVerticalRaiseDp = sp.getInt(KEY_SPLIT_VERTICAL_RAISE_DP, 0).coerceIn(0, 160),
            compactLeftSymbolRail = landRail,
            enableSpatialTouchGuard = sp.getBoolean(KEY_ENABLE_SPATIAL_TOUCH_GUARD, true),
            softCapsLockMode = SoftCapsLockMode.fromCode(
                sp.getInt(KEY_SOFT_CAPS_LOCK_MODE, SoftCapsLockMode.BOTH.code)
            ),
            customThemePresets = AppPrefsSerialization.parseCustomThemePresetsJson(sp.getString(KEY_CUSTOM_THEME_PRESETS, null)),
            enableDirectSymbolSuggest = sp.getBoolean(KEY_ENABLE_DIRECT_SYMBOL_SUGGEST, true),
            disabledSymbolSuggestCategories = sp.getStringSet(KEY_DISABLED_SYMBOL_SUGGEST_CATS, emptySet())
                ?.mapNotNull { it.toIntOrNull() }?.toSet() ?: emptySet(),
            blockedSuggestSymbols = sp.getStringSet(KEY_BLOCKED_SUGGEST_SYMBOLS, emptySet())?.toSet() ?: emptySet(),
            demotedSuggestSymbols = sp.getStringSet(KEY_DEMOTED_SUGGEST_SYMBOLS, emptySet())?.toSet() ?: emptySet(),
            softPinnedPinyinRow = sp.getBoolean(KEY_SOFT_PINNED_PINYIN_ROW, false),
            kbSystemLightThemeId = sp.getString(KEY_KB_SYSTEM_LIGHT_THEME_ID, "light") ?: "light",
            kbSystemDarkThemeId = sp.getString(KEY_KB_SYSTEM_DARK_THEME_ID, "dark") ?: "dark",
            cnShiftSingleTapCapsLock = sp.getBoolean(KEY_CN_SHIFT_SINGLE_TAP_CAPS, false),
            softLetterLongPressMode = if (sp.contains(KEY_SOFT_LETTER_LONG_PRESS_MODE)) {
                SoftLetterLongPressMode.fromCode(
                    sp.getInt(KEY_SOFT_LETTER_LONG_PRESS_MODE, SoftLetterLongPressMode.SUB_SYMBOL.code)
                )
            } else if (sp.getBoolean(KEY_ENABLE_LONG_PRESS_SUB, sp.getBoolean(KEY_ENABLE_FLICK_UP_SUB, true))) {
                SoftLetterLongPressMode.SUB_SYMBOL
            } else {
                SoftLetterLongPressMode.OFF
            },
            customNextWordRules = AppPrefsSerialization.parseCustomNextWordRulesJson(sp.getString(KEY_CUSTOM_NEXT_WORD_RULES, null)),
            hidePersonNameCandidates = sp.getBoolean(KEY_HIDE_PERSON_NAME_CANDS, false),
            customPersonNames = sp.getString(KEY_CUSTOM_PERSON_NAMES, null)
                ?.split('\u001F')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?: emptyList(),
            fuzzyDisabledPairs = sp.getStringSet(KEY_FUZZY_DISABLED_PAIRS, emptySet())?.toSet() ?: emptySet(),
            enablePinyinTypoCorrection = sp.getBoolean(KEY_ENABLE_PINYIN_TYPO_CORRECTION, true),
            enableSingleCharLearning = sp.getBoolean(KEY_ENABLE_SINGLE_CHAR_LEARNING, true),
            softLongPressDelayMs = sp.getInt(KEY_SOFT_LONG_PRESS_DELAY_MS, AppPrefs.DEFAULT_SOFT_LONG_PRESS_DELAY_MS)
                .coerceIn(AppPrefs.MIN_SOFT_LONG_PRESS_DELAY_MS, AppPrefs.MAX_SOFT_LONG_PRESS_DELAY_MS),
            disabledSoftHapticKinds = sp.getStringSet(KEY_DISABLED_SOFT_HAPTIC_KINDS, emptySet())?.toSet() ?: emptySet(),
            enableEnglishAutoSpace = sp.getBoolean(KEY_ENGLISH_AUTO_SPACE, true),
            enableEnglishAutoCorrect = sp.getBoolean(KEY_ENGLISH_AUTO_CORRECT, true),
            enableEnglishAutoCap = sp.getBoolean(KEY_ENGLISH_AUTO_CAP, true),
            enableEnglishDoubleSpacePeriod = sp.getBoolean(KEY_ENGLISH_DOUBLE_SPACE_PERIOD, true),
            symbolCategoryOrder = AppPrefs.normalizeSymbolCategoryOrder(
                sp.getString(KEY_SYMBOL_CATEGORY_ORDER, null)?.split(',')?.mapNotNull { it.trim().toIntOrNull() }
            ),
            symbolGroupOrder = sp.getString(KEY_SYMBOL_GROUP_ORDER, null)
                ?.split(',')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.distinct()
                ?: emptyList(),
            hiddenSymbolGroups = (sp.getStringSet(KEY_HIDDEN_SYMBOL_GROUPS, emptySet())?.toSet() ?: emptySet()) -
                com.padkeyext.data.symbol.SymbolGroupKey.builtIn(com.padkeyext.data.symbol.SymbolRepository.CAT_FREQUENT)
        )
    }
}
