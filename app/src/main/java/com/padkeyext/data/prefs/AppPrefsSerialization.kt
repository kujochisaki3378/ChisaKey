package com.padkeyext.data.prefs

import android.content.SharedPreferences
import com.padkeyext.data.pinyin.ShuangpinScheme
import com.padkeyext.data.input.DynamicKeyHitModel
import org.json.JSONArray
import org.json.JSONObject

internal object AppPrefsSerialization {

    internal fun profileToJson(p: SoftKeyboardOrientationProfile): JSONObject = JSONObject().apply {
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
        put("bottomChinEnabled", p.bottomChinEnabled)
        put("bottomChinHeightDp", p.bottomChinHeightDp)
        put("bottomChinHorizontalPaddingDp", p.bottomChinHorizontalPaddingDp)
        put("showNumberRow", p.showNumberRow)
        put("pinnedPinyinRow", p.pinnedPinyinRow)
        put("enableCandidateTrackpad", p.enableCandidateTrackpad)
        put("candidateTrackpadOnLeft", p.candidateTrackpadOnLeft)
        put("candidateTrackpadWidthDp", p.candidateTrackpadWidthDp)
        put("bottomRowOrder", JSONArray(p.bottomRowOrder))
        put("bottomRowHidden", JSONArray(p.bottomRowHidden.toList()))
    }

    internal fun profileFromJson(obj: JSONObject?, fallback: SoftKeyboardOrientationProfile): SoftKeyboardOrientationProfile {
        if (obj == null) return fallback
        val bOrder = obj.optJSONArray("bottomRowOrder")?.let { arr ->
            val list = mutableListOf<String>()
            for (i in 0 until arr.length()) list.add(arr.optString(i))
            SoftBottomKey.normalizeOrder(list)
        } ?: fallback.bottomRowOrder
        val bHidden = obj.optJSONArray("bottomRowHidden")?.let { arr ->
            SoftBottomKey.normalizeHidden(
                buildSet {
                    for (i in 0 until arr.length()) {
                        val v = arr.optString(i).trim()
                        if (v.isNotEmpty()) add(v)
                    }
                }
            )
        } ?: fallback.bottomRowHidden
        return SoftKeyboardOrientationProfile(
            splitEnabled = obj.optBoolean("splitEnabled", fallback.splitEnabled),
            splitHalfPercent = obj.optInt("splitHalfPercent", fallback.splitHalfPercent)
                .coerceIn(AppPrefs.MIN_SPLIT_HALF_PERCENT, AppPrefs.MAX_SPLIT_HALF_PERCENT),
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
                .coerceIn(AppPrefs.MIN_SYMBOL_SIDEBAR_WIDTH_DP, AppPrefs.MAX_SYMBOL_SIDEBAR_WIDTH_DP),
            symbolTrackpadWidthDp = obj.optInt("symbolTrackpadWidthDp", fallback.symbolTrackpadWidthDp)
                .coerceIn(AppPrefs.MIN_SYMBOL_TRACKPAD_WIDTH_DP, AppPrefs.MAX_SYMBOL_TRACKPAD_WIDTH_DP),
            chineseKeyLayout = ChineseKeyLayout.fromId(obj.optString("chineseKeyLayout", fallback.chineseKeyLayout.id)),
            compactLeftSymbolRail = obj.optBoolean("compactLeftSymbolRail", fallback.compactLeftSymbolRail),
            bottomChinEnabled = obj.optBoolean("bottomChinEnabled", fallback.bottomChinEnabled),
            bottomChinHeightDp = obj.optInt("bottomChinHeightDp", fallback.bottomChinHeightDp)
                .coerceIn(AppPrefs.MIN_BOTTOM_CHIN_HEIGHT_DP, AppPrefs.MAX_BOTTOM_CHIN_HEIGHT_DP),
            bottomChinHorizontalPaddingDp = obj.optInt("bottomChinHorizontalPaddingDp", fallback.bottomChinHorizontalPaddingDp)
                .coerceIn(AppPrefs.MIN_BOTTOM_CHIN_HORIZ_PADDING_DP, AppPrefs.MAX_BOTTOM_CHIN_HORIZ_PADDING_DP),
            showNumberRow = obj.optBoolean("showNumberRow", fallback.showNumberRow),
            pinnedPinyinRow = obj.optBoolean("pinnedPinyinRow", fallback.pinnedPinyinRow),
            enableCandidateTrackpad = obj.optBoolean("enableCandidateTrackpad", fallback.enableCandidateTrackpad),
            candidateTrackpadOnLeft = obj.optBoolean("candidateTrackpadOnLeft", fallback.candidateTrackpadOnLeft),
            candidateTrackpadWidthDp = obj.optInt("candidateTrackpadWidthDp", fallback.candidateTrackpadWidthDp)
                .coerceIn(AppPrefs.MIN_CANDIDATE_TRACKPAD_WIDTH_DP, AppPrefs.MAX_CANDIDATE_TRACKPAD_WIDTH_DP),
            bottomRowOrder = bOrder,
            bottomRowHidden = bHidden
        )
    }

    /**
     * Accepts an imported learned-touch-offset payload only when it is non-blank and actually
     * decodable by [DynamicKeyHitModel.parseOffsets]; "{}" (explicit reset) is valid too.
     * Anything else keeps the current value unchanged.
     */
    internal fun sanitizeImportedTouchOffsetJson(raw: String?, fallback: String): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return fallback
        if (trimmed == "{}") return "{}"
        val parsed = runCatching { DynamicKeyHitModel.parseOffsets(trimmed) }.getOrNull()
        return if (!parsed.isNullOrEmpty()) trimmed else fallback
    }

    fun exportSettingsJson(
        s: PadKeySettings,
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
            put("shuangpinDisplayRawKeys", s.shuangpinDisplayRawKeys)
            put("enableNextWordPrediction", s.enableNextWordPrediction)
            put("enablePostDeleteCorrection", s.enablePostDeleteCorrection)
            put("syncSoftHwInputSettings", s.syncSoftHwInputSettings)
            put("enableHwIdleSuggestions", s.enableHwIdleSuggestions)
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
            put("kbSystemLightThemeId", s.kbSystemLightThemeId)
            put("kbSystemDarkThemeId", s.kbSystemDarkThemeId)
        }
        if (selection.includeSoftLayout) {
            put("softBottomChinHorizontalPaddingDp", s.softBottomChinHorizontalPaddingDp)
            put("softCapsLockMode", s.softCapsLockMode.code)
            put("softPinnedPinyinRow", s.softPinnedPinyinRow)
            put("cnShiftSingleTapCapsLock", s.cnShiftSingleTapCapsLock)
            put("softLetterLongPressMode", s.softLetterLongPressMode.code)
            put("softLongPressDelayMs", s.softLongPressDelayMs)
            put("keyTouchOffsetJson", s.keyTouchOffsetJson)
        }
        if (selection.includeInputPrefs) {
            put("enableChemPinyinSuggest", s.enableChemPinyinSuggest)
            put("enableDirectSymbolSuggest", s.enableDirectSymbolSuggest)
            put("disabledSymbolSuggestCategories", JSONArray(s.disabledSymbolSuggestCategories.map { it.toString() }))
            put("blockedSuggestSymbols", JSONArray(s.blockedSuggestSymbols.toList()))
            put("demotedSuggestSymbols", JSONArray(s.demotedSuggestSymbols.toList()))
            put("customNextWordRulesJson", serializeCustomNextWordRulesJson(s.customNextWordRules))
            put("hidePersonNameCandidates", s.hidePersonNameCandidates)
            put("customPersonNames", JSONArray(s.customPersonNames))
            put("fuzzyDisabledPairs", JSONArray(s.fuzzyDisabledPairs.toList()))
            put("enablePinyinTypoCorrection", s.enablePinyinTypoCorrection)
            put("enableSingleCharLearning", s.enableSingleCharLearning)
            put("disabledSoftHapticKinds", JSONArray(s.disabledSoftHapticKinds.toList()))
            put("enableEnglishAutoSpace", s.enableEnglishAutoSpace)
            put("enableEnglishAutoCorrect", s.enableEnglishAutoCorrect)
            put("enableEnglishAutoCap", s.enableEnglishAutoCap)
            put("enableEnglishDoubleSpacePeriod", s.enableEnglishDoubleSpacePeriod)
        }
        if (selection.includeKaomojiAndSymbols) {
            put("pinnedSymbols", JSONArray(s.pinnedSymbols))
            put("symbolCategoryOrder", JSONArray(s.symbolCategoryOrder))
            put("symbolGroupOrder", JSONArray(s.symbolGroupOrder))
            put("hiddenSymbolGroups", JSONArray(s.hiddenSymbolGroups.sorted()))
        }
    }

    fun importSettingsJson(obj: JSONObject, cur: PadKeySettings, prefs: SharedPreferences?): PadKeySettings {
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
                .coerceIn(AppPrefs.MIN_CANDIDATE_TRACKPAD_WIDTH_DP, AppPrefs.MAX_CANDIDATE_TRACKPAD_WIDTH_DP),
            enableSoftHapticFeedback = obj.optBoolean("enableSoftHapticFeedback", cur.enableSoftHapticFeedback),
            enableSoftKeyPopup = obj.optBoolean("enableSoftKeyPopup", cur.enableSoftKeyPopup),
            softFloatingWidthLevel = obj.optInt("softFloatingWidthLevel", cur.softFloatingWidthLevel).coerceIn(0, 2),
            softFloatingOpacityPercent = obj.optInt("softFloatingOpacityPercent", cur.softFloatingOpacityPercent)
                .coerceIn(AppPrefs.MIN_FLOATING_OPACITY_PERCENT, AppPrefs.MAX_FLOATING_OPACITY_PERCENT),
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
            overlayWidthDp = obj.optInt("overlayWidthDp", cur.overlayWidthDp).coerceIn(AppPrefs.MIN_OVERLAY_WIDTH_DP, AppPrefs.MAX_OVERLAY_WIDTH_DP),
            overlayHeightDp = obj.optInt("overlayHeightDp", cur.overlayHeightDp).coerceIn(AppPrefs.MIN_OVERLAY_HEIGHT_DP, AppPrefs.MAX_OVERLAY_HEIGHT_DP),
            candidatePositionMode = CandidatePositionMode.fromId(obj.optString("candidatePositionMode", cur.candidatePositionMode.id)),
            idlePillCompact = obj.optBoolean("idlePillCompact", cur.idlePillCompact),
            idlePillDockedRight = obj.optBoolean("idlePillDockedRight", cur.idlePillDockedRight),
            symbolTrackpadSameSideAsTabs = obj.optBoolean("symbolTrackpadSameSideAsTabs", cur.symbolTrackpadSameSideAsTabs),
            symbolShowTrackpadOnPhone = obj.optBoolean("symbolShowTrackpadOnPhone", cur.symbolShowTrackpadOnPhone),
            phoneClipboardPreviewExpanded = obj.optBoolean("phoneClipboardPreviewExpanded", cur.phoneClipboardPreviewExpanded),
            softKeyboardBottomChinEnabled = obj.optBoolean("softKeyboardBottomChinEnabled", cur.softKeyboardBottomChinEnabled),
            softKeyboardBottomChinHeightDp = obj.optInt("softKeyboardBottomChinHeightDp", cur.softKeyboardBottomChinHeightDp)
                .coerceIn(AppPrefs.MIN_BOTTOM_CHIN_HEIGHT_DP, AppPrefs.MAX_BOTTOM_CHIN_HEIGHT_DP),
            softBottomChinRightAction = obj.optString("softBottomChinRightAction", cur.softBottomChinRightAction)
                .takeIf { it in AppPrefs.VALID_CHIN_ACTIONS } ?: cur.softBottomChinRightAction,
            enableDynamicKeyHitTarget = obj.optBoolean("enableDynamicKeyHitTarget", cur.enableDynamicKeyHitTarget),
            enableDynamicKeyHitAutoLearn = obj.optBoolean("enableDynamicKeyHitAutoLearn", cur.enableDynamicKeyHitAutoLearn),
            keyTouchOffsetJson = sanitizeImportedTouchOffsetJson(
                obj.optString("keyTouchOffsetJson", ""),
                cur.keyTouchOffsetJson
            ),
            shuangpinScheme = ShuangpinScheme.fromId(obj.optString("shuangpinScheme", cur.shuangpinScheme.id)),
            shuangpinDisplayRawKeys = obj.optBoolean("shuangpinDisplayRawKeys", cur.shuangpinDisplayRawKeys),
            enableChineseT9 = obj.optBoolean("enableChineseT9", cur.enableChineseT9),
            enableNextWordPrediction = obj.optBoolean("enableNextWordPrediction", cur.enableNextWordPrediction),
            enablePostDeleteCorrection = obj.optBoolean("enablePostDeleteCorrection", cur.enablePostDeleteCorrection),
            syncSoftHwInputSettings = obj.optBoolean("syncSoftHwInputSettings", cur.syncSoftHwInputSettings),
            enableHwIdleSuggestions = obj.optBoolean("enableHwIdleSuggestions", cur.enableHwIdleSuggestions),
            hwNextWordPrediction = obj.optBoolean("hwNextWordPrediction", cur.hwNextWordPrediction),
            softPostDeleteMode = PostDeleteMode.fromCode(obj.optInt("softPostDeleteMode", cur.softPostDeleteMode.code)),
            hwPostDeleteMode = PostDeleteMode.fromCode(obj.optInt("hwPostDeleteMode", cur.hwPostDeleteMode.code)),
            cursorGlideMode = CursorGlideMode.fromCode(obj.optInt("cursorGlideMode", cur.cursorGlideMode.code)),
            cursorGlideTriggerDp = obj.optInt("cursorGlideTriggerDp", cur.cursorGlideTriggerDp)
                .coerceIn(AppPrefs.MIN_CURSOR_GLIDE_TRIGGER_DP, AppPrefs.MAX_CURSOR_GLIDE_TRIGGER_DP),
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
                .coerceIn(AppPrefs.MIN_HW_BAR_SCALE_PERCENT, AppPrefs.MAX_HW_BAR_SCALE_PERCENT),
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
            ).coerceIn(AppPrefs.MIN_BOTTOM_CHIN_HORIZ_PADDING_DP, AppPrefs.MAX_BOTTOM_CHIN_HORIZ_PADDING_DP),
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
            softPinnedPinyinRow = obj.optBoolean("softPinnedPinyinRow", cur.softPinnedPinyinRow),
            kbSystemLightThemeId = obj.optString("kbSystemLightThemeId", cur.kbSystemLightThemeId).ifBlank { "light" },
            kbSystemDarkThemeId = obj.optString("kbSystemDarkThemeId", cur.kbSystemDarkThemeId).ifBlank { "dark" },
            cnShiftSingleTapCapsLock = obj.optBoolean("cnShiftSingleTapCapsLock", cur.cnShiftSingleTapCapsLock),
            softLetterLongPressMode = if (obj.has("softLetterLongPressMode")) {
                SoftLetterLongPressMode.fromCode(obj.optInt("softLetterLongPressMode", cur.softLetterLongPressMode.code))
            } else if (obj.has("enableLongPressSubLabel")) {
                if (obj.optBoolean("enableLongPressSubLabel", true)) SoftLetterLongPressMode.SUB_SYMBOL else SoftLetterLongPressMode.OFF
            } else {
                cur.softLetterLongPressMode
            },
            customNextWordRules = obj.optString("customNextWordRulesJson", "").takeIf { it.isNotBlank() }
                ?.let { parseCustomNextWordRulesJson(it) } ?: cur.customNextWordRules,
            hidePersonNameCandidates = obj.optBoolean("hidePersonNameCandidates", cur.hidePersonNameCandidates),
            customPersonNames = obj.optJSONArray("customPersonNames")?.let { arr ->
                buildList {
                    for (i in 0 until arr.length()) {
                        val v = arr.optString(i).trim()
                        if (v.isNotEmpty() && v !in this) add(v)
                    }
                }.take(120)
            } ?: cur.customPersonNames,
            fuzzyDisabledPairs = obj.optJSONArray("fuzzyDisabledPairs")?.let { arr ->
                buildSet {
                    for (i in 0 until arr.length()) {
                        val v = arr.optString(i).trim()
                        if (v.isNotEmpty()) add(v)
                    }
                }
            } ?: cur.fuzzyDisabledPairs,
            enablePinyinTypoCorrection = obj.optBoolean("enablePinyinTypoCorrection", cur.enablePinyinTypoCorrection),
            enableSingleCharLearning = obj.optBoolean("enableSingleCharLearning", cur.enableSingleCharLearning),
            softLongPressDelayMs = obj.optInt("softLongPressDelayMs", cur.softLongPressDelayMs)
                .coerceIn(AppPrefs.MIN_SOFT_LONG_PRESS_DELAY_MS, AppPrefs.MAX_SOFT_LONG_PRESS_DELAY_MS),
            disabledSoftHapticKinds = obj.optJSONArray("disabledSoftHapticKinds")?.let { arr ->
                buildSet {
                    for (i in 0 until arr.length()) {
                        val v = arr.optString(i).trim()
                        if (v.isNotEmpty()) add(v)
                    }
                }
            } ?: cur.disabledSoftHapticKinds,
            enableEnglishAutoSpace = obj.optBoolean("enableEnglishAutoSpace", cur.enableEnglishAutoSpace),
            enableEnglishAutoCorrect = obj.optBoolean("enableEnglishAutoCorrect", cur.enableEnglishAutoCorrect),
            enableEnglishAutoCap = obj.optBoolean("enableEnglishAutoCap", cur.enableEnglishAutoCap),
            enableEnglishDoubleSpacePeriod = obj.optBoolean("enableEnglishDoubleSpacePeriod", cur.enableEnglishDoubleSpacePeriod),
            symbolCategoryOrder = obj.optJSONArray("symbolCategoryOrder")?.let { arr ->
                AppPrefs.normalizeSymbolCategoryOrder(
                    buildList {
                        for (i in 0 until arr.length()) {
                            val v = arr.optInt(i, -1)
                            if (v >= 0) add(v)
                        }
                    }
                )
            } ?: cur.symbolCategoryOrder,
            symbolGroupOrder = obj.optJSONArray("symbolGroupOrder")?.let { arr ->
                buildList {
                    for (i in 0 until arr.length()) {
                        val v = arr.optString(i).trim()
                        if (v.isNotEmpty()) add(v)
                    }
                }.distinct()
            } ?: cur.symbolGroupOrder,
            hiddenSymbolGroups = obj.optJSONArray("hiddenSymbolGroups")?.let { arr ->
                val freqKey = com.padkeyext.data.symbol.SymbolGroupKey.builtIn(
                    com.padkeyext.data.symbol.SymbolRepository.CAT_FREQUENT
                )
                buildSet {
                    for (i in 0 until arr.length()) {
                        val v = arr.optString(i).trim()
                        if (v.isNotEmpty() && v != freqKey) add(v)
                    }
                }
            } ?: cur.hiddenSymbolGroups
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
            putString(KEY_LANDSCAPE_CHINESE_LAYOUT, land.chineseKeyLayout.id)
            putBoolean(KEY_LANDSCAPE_COMPACT_RAIL, land.compactLeftSymbolRail)
            putBoolean(KEY_LANDSCAPE_BOTTOM_CHIN_ENABLED, land.bottomChinEnabled)
            putInt(KEY_LANDSCAPE_BOTTOM_CHIN_HEIGHT_DP, land.bottomChinHeightDp)
            putInt(KEY_LANDSCAPE_BOTTOM_CHIN_HORIZ_PAD_DP, land.bottomChinHorizontalPaddingDp)
            putBoolean(KEY_LANDSCAPE_SHOW_NUMBER_ROW, land.showNumberRow)
            putBoolean(KEY_LANDSCAPE_PINNED_PINYIN_ROW, land.pinnedPinyinRow)
            putBoolean(KEY_LANDSCAPE_ENABLE_CAND_TRACKPAD, land.enableCandidateTrackpad)
            putBoolean(KEY_LANDSCAPE_CAND_TRACKPAD_LEFT, land.candidateTrackpadOnLeft)
            putInt(KEY_LANDSCAPE_CAND_TRACKPAD_W_DP, land.candidateTrackpadWidthDp)
            putString(KEY_LANDSCAPE_BOTTOM_ROW_ORDER, land.bottomRowOrder.joinToString(","))
            putStringSet(KEY_LANDSCAPE_BOTTOM_ROW_HIDDEN, land.bottomRowHidden)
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
            putString(KEY_PORTRAIT_CHINESE_LAYOUT, port.chineseKeyLayout.id)
            putBoolean(KEY_PORTRAIT_COMPACT_RAIL, port.compactLeftSymbolRail)
            putBoolean(KEY_PORTRAIT_BOTTOM_CHIN_ENABLED, port.bottomChinEnabled)
            putInt(KEY_PORTRAIT_BOTTOM_CHIN_HEIGHT_DP, port.bottomChinHeightDp)
            putInt(KEY_PORTRAIT_BOTTOM_CHIN_HORIZ_PAD_DP, port.bottomChinHorizontalPaddingDp)
            putBoolean(KEY_PORTRAIT_SHOW_NUMBER_ROW, port.showNumberRow)
            putBoolean(KEY_PORTRAIT_PINNED_PINYIN_ROW, port.pinnedPinyinRow)
            putBoolean(KEY_PORTRAIT_ENABLE_CAND_TRACKPAD, port.enableCandidateTrackpad)
            putBoolean(KEY_PORTRAIT_CAND_TRACKPAD_LEFT, port.candidateTrackpadOnLeft)
            putInt(KEY_PORTRAIT_CAND_TRACKPAD_W_DP, port.candidateTrackpadWidthDp)
            putString(KEY_PORTRAIT_BOTTOM_ROW_ORDER, port.bottomRowOrder.joinToString(","))
            putStringSet(KEY_PORTRAIT_BOTTOM_ROW_HIDDEN, port.bottomRowHidden)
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
            putString(KEY_TOUCH_OFFSET_JSON, updated.keyTouchOffsetJson)
            putString(KEY_SHUANGPIN_SCHEME, updated.shuangpinScheme.id)
            putBoolean(KEY_SHUANGPIN_DISPLAY_RAW_KEYS, updated.shuangpinDisplayRawKeys)
            putBoolean(KEY_ENABLE_CHINESE_T9, updated.enableChineseT9)
            putBoolean(KEY_ENABLE_NEXT_WORD_PREDICTION, updated.enableNextWordPrediction)
            putBoolean(KEY_ENABLE_POST_DELETE_CORRECTION, updated.enablePostDeleteCorrection)
            putBoolean(KEY_SYNC_SOFT_HW_INPUT, updated.syncSoftHwInputSettings)
            putBoolean(KEY_ENABLE_HW_IDLE_SUGGESTIONS, updated.enableHwIdleSuggestions)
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
            putString(KEY_KB_SYSTEM_LIGHT_THEME_ID, updated.kbSystemLightThemeId)
            putString(KEY_KB_SYSTEM_DARK_THEME_ID, updated.kbSystemDarkThemeId)
            putBoolean(KEY_CN_SHIFT_SINGLE_TAP_CAPS, updated.cnShiftSingleTapCapsLock)
            putInt(KEY_SOFT_LETTER_LONG_PRESS_MODE, updated.softLetterLongPressMode.code)
            putString(KEY_CUSTOM_NEXT_WORD_RULES, serializeCustomNextWordRulesJson(updated.customNextWordRules))
            putBoolean(KEY_HIDE_PERSON_NAME_CANDS, updated.hidePersonNameCandidates)
            putString(KEY_CUSTOM_PERSON_NAMES, updated.customPersonNames.joinToString("\u001F"))
            putStringSet(KEY_FUZZY_DISABLED_PAIRS, updated.fuzzyDisabledPairs)
            putBoolean(KEY_ENABLE_PINYIN_TYPO_CORRECTION, updated.enablePinyinTypoCorrection)
            putBoolean(KEY_ENABLE_SINGLE_CHAR_LEARNING, updated.enableSingleCharLearning)
            putInt(KEY_SOFT_LONG_PRESS_DELAY_MS, updated.softLongPressDelayMs)
            putStringSet(KEY_DISABLED_SOFT_HAPTIC_KINDS, updated.disabledSoftHapticKinds)
            putBoolean(KEY_ENGLISH_AUTO_SPACE, updated.enableEnglishAutoSpace)
            putBoolean(KEY_ENGLISH_AUTO_CORRECT, updated.enableEnglishAutoCorrect)
            putBoolean(KEY_ENGLISH_AUTO_CAP, updated.enableEnglishAutoCap)
            putBoolean(KEY_ENGLISH_DOUBLE_SPACE_PERIOD, updated.enableEnglishDoubleSpacePeriod)
            putString(KEY_SYMBOL_CATEGORY_ORDER, updated.symbolCategoryOrder.joinToString(","))
            putString(KEY_SYMBOL_GROUP_ORDER, updated.symbolGroupOrder.joinToString(","))
            putStringSet(KEY_HIDDEN_SYMBOL_GROUPS, updated.hiddenSymbolGroups)
            apply()
        }
        return updated
    }

    fun exportSoftLayoutProfileJson(s: PadKeySettings): String = buildString {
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

    /**
     * Imports a portable soft-layout profile. Returns the updated settings, or null when the payload
     * is not a decodable layout profile (matching the previous `false` return value).
     */
    fun importSoftLayoutProfileJson(
        rawJson: String,
        cur: PadKeySettings,
        prefs: SharedPreferences?
    ): PadKeySettings? {
        val trimmed = rawJson.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
        return try {
            val obj = SimpleJson.parseObject(trimmed) ?: return null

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
                .coerceIn(AppPrefs.MIN_CURSOR_GLIDE_TRIGGER_DP, AppPrefs.MAX_CURSOR_GLIDE_TRIGGER_DP)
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
            cur.copy(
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
        } catch (_: Exception) {
            null
        }
    }

    internal fun serializeLetterLongPressMap(map: Map<Char, String>): String {
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k.toString(), v) }
        return obj.toString()
    }

    internal fun parseLetterLongPressJson(raw: String?): Map<Char, String> {
        if (raw == null) return LinkedHashMap(AppPrefs.DEFAULT_LETTER_LONG_PRESS_MAP)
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
        }.getOrElse { LinkedHashMap(AppPrefs.DEFAULT_LETTER_LONG_PRESS_MAP) }
    }

    internal fun serializeCustomNextWordRulesJson(rules: Map<String, List<String>>): String {
        val sb = StringBuilder("{")
        var first = true
        for ((k, list) in rules) {
            if (k.isBlank() || list.isEmpty()) continue
            if (!first) sb.append(',')
            first = false
            sb.append('"').append(SimpleJson.escapeString(k)).append("\":[")
            list.forEachIndexed { idx, item ->
                if (idx > 0) sb.append(',')
                sb.append('"').append(SimpleJson.escapeString(item)).append('"')
            }
            sb.append(']')
        }
        sb.append('}')
        return sb.toString()
    }

    internal fun parseCustomNextWordRulesJson(raw: String?): Map<String, List<String>> {
        if (raw.isNullOrBlank()) return emptyMap()
        val obj = SimpleJson.parseObject(raw) ?: return emptyMap()
        val out = LinkedHashMap<String, List<String>>()
        for ((rawK, rawV) in obj) {
            val k = rawK.trim().take(16)
            val arr = rawV as? List<*> ?: continue
            val vals = arr.mapNotNull { (it as? String)?.trim()?.take(24)?.takeIf { s -> s.isNotEmpty() } }
                .distinct()
                .take(12)
            if (k.isNotEmpty() && vals.isNotEmpty()) {
                out[k] = vals
            }
        }
        return out
    }

    /**
     * Resolves user-defined custom next-word prediction candidates for the given context tail.
     * Matches longest suffix first (full trimmed context, last 4..1 chars) so rules like
     * `"呢" -> ["？", "吧"]` fire on `"好呢"` and `"对呀" -> ["！"]` fire on `"对呀"`.
     */
    fun resolveCustomNextWordCandidates(
        contextText: CharSequence?,
        rules: Map<String, List<String>>
    ): List<String> {
        if (rules.isEmpty() || contextText.isNullOrEmpty()) return emptyList()
        val tail = contextText.toString().trimEnd()
        if (tail.isEmpty()) return emptyList()
        val result = ArrayList<String>(8)
        val seen = HashSet<String>(12)
        val keysToCheck = LinkedHashSet<String>()
        if (tail.length <= 16) keysToCheck.add(tail)
        val maxLen = minOf(tail.length, 6)
        for (len in maxLen downTo 1) {
            keysToCheck.add(tail.takeLast(len))
        }
        for (key in keysToCheck) {
            val matched = rules[key] ?: continue
            for (cand in matched) {
                if (seen.add(cand)) result.add(cand)
            }
        }
        return result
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

    internal fun jsonEscape(raw: String): String = buildString(raw.length + 4) {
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

    internal fun jsonUnescape(raw: String): String {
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
}
