package com.padkeyext.data.prefs

import org.json.JSONArray
import org.json.JSONObject

/**
 * JSON serialization & legacy top-level migration helpers for [SoftKeyboardOrientationProfile].
 * Kept separate from [AppPrefsSerialization] to keep serialization modules concise and testable.
 */
internal object AppPrefsProfileCodec {

    fun profileToJson(p: SoftKeyboardOrientationProfile): JSONObject = JSONObject().apply {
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

    fun profileFromJson(obj: JSONObject?, fallback: SoftKeyboardOrientationProfile): SoftKeyboardOrientationProfile {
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
     * Backward-compatible migration of the 13 legacy top-level backup keys into an orientation
     * profile fallback. Any key explicitly present inside `landscapeSoftProfile` /
     * `portraitSoftProfile` still overrides this fallback when parsed by [profileFromJson].
     */
    fun applyLegacyTopLevelProfileOverrides(
        base: SoftKeyboardOrientationProfile,
        legacyLayoutId: String? = null,
        legacyEnableChineseT9: Boolean? = null,
        legacyCompactLeftSymbolRail: Boolean? = null,
        legacyBottomChinEnabled: Boolean? = null,
        legacyBottomChinHeightDp: Int? = null,
        legacyBottomChinHorizPadDp: Int? = null,
        legacyShowNumberRow: Boolean? = null,
        legacyPinnedPinyinRow: Boolean? = null,
        legacyEnableCandidateTrackpad: Boolean? = null,
        legacyCandidateTrackpadOnLeft: Boolean? = null,
        legacyCandidateTrackpadWidthDp: Int? = null,
        legacyBottomRowOrder: List<String>? = null,
        legacyBottomRowHidden: Set<String>? = null
    ): SoftKeyboardOrientationProfile {
        val migratedLayout = when {
            legacyLayoutId != null -> ChineseKeyLayout.fromId(legacyLayoutId)
            legacyEnableChineseT9 != null -> if (legacyEnableChineseT9) ChineseKeyLayout.T9_9 else ChineseKeyLayout.QWERTY_26
            else -> base.chineseKeyLayout
        }
        return base.copy(
            chineseKeyLayout = migratedLayout,
            compactLeftSymbolRail = legacyCompactLeftSymbolRail ?: base.compactLeftSymbolRail,
            bottomChinEnabled = legacyBottomChinEnabled ?: base.bottomChinEnabled,
            bottomChinHeightDp = (legacyBottomChinHeightDp ?: base.bottomChinHeightDp)
                .coerceIn(AppPrefs.MIN_BOTTOM_CHIN_HEIGHT_DP, AppPrefs.MAX_BOTTOM_CHIN_HEIGHT_DP),
            bottomChinHorizontalPaddingDp = (legacyBottomChinHorizPadDp ?: base.bottomChinHorizontalPaddingDp)
                .coerceIn(AppPrefs.MIN_BOTTOM_CHIN_HORIZ_PADDING_DP, AppPrefs.MAX_BOTTOM_CHIN_HORIZ_PADDING_DP),
            showNumberRow = legacyShowNumberRow ?: base.showNumberRow,
            pinnedPinyinRow = legacyPinnedPinyinRow ?: base.pinnedPinyinRow,
            enableCandidateTrackpad = legacyEnableCandidateTrackpad ?: base.enableCandidateTrackpad,
            candidateTrackpadOnLeft = legacyCandidateTrackpadOnLeft ?: base.candidateTrackpadOnLeft,
            candidateTrackpadWidthDp = (legacyCandidateTrackpadWidthDp ?: base.candidateTrackpadWidthDp)
                .coerceIn(AppPrefs.MIN_CANDIDATE_TRACKPAD_WIDTH_DP, AppPrefs.MAX_CANDIDATE_TRACKPAD_WIDTH_DP),
            bottomRowOrder = legacyBottomRowOrder?.let { SoftBottomKey.normalizeOrder(it) } ?: base.bottomRowOrder,
            bottomRowHidden = legacyBottomRowHidden?.let { SoftBottomKey.normalizeHidden(it) } ?: base.bottomRowHidden
        )
    }

    fun applyLegacyTopLevelJsonToProfile(
        obj: JSONObject,
        base: SoftKeyboardOrientationProfile
    ): SoftKeyboardOrientationProfile {
        val legacyLayoutId = if (obj.has("chineseKeyLayout")) obj.optString("chineseKeyLayout") else null
        val legacyT9 = if (obj.has("enableChineseT9")) obj.optBoolean("enableChineseT9") else null
        val legacyRail = if (obj.has("compactLeftSymbolRail")) obj.optBoolean("compactLeftSymbolRail") else null
        val legacyChinEnabled = if (obj.has("softKeyboardBottomChinEnabled")) obj.optBoolean("softKeyboardBottomChinEnabled") else null
        val legacyChinHeight = if (obj.has("softKeyboardBottomChinHeightDp")) obj.optInt("softKeyboardBottomChinHeightDp") else null
        val legacyChinPad = if (obj.has("softBottomChinHorizontalPaddingDp")) obj.optInt("softBottomChinHorizontalPaddingDp") else null
        val legacyNumberRow = if (obj.has("softShowNumberRow")) obj.optBoolean("softShowNumberRow") else null
        val legacyPinnedPinyin = if (obj.has("softPinnedPinyinRow")) obj.optBoolean("softPinnedPinyinRow") else null
        val legacyTrackpadEnabled = if (obj.has("enableCandidateTrackpad")) obj.optBoolean("enableCandidateTrackpad") else null
        val legacyTrackpadLeft = if (obj.has("candidateTrackpadOnLeft")) obj.optBoolean("candidateTrackpadOnLeft") else null
        val legacyTrackpadWidth = if (obj.has("candidateTrackpadWidthDp")) obj.optInt("candidateTrackpadWidthDp") else null
        val legacyBottomOrder = obj.optJSONArray("softBottomRowOrder")?.let { arr ->
            buildList(arr.length()) { for (i in 0 until arr.length()) add(arr.optString(i)) }
        }
        val legacyBottomHidden = obj.optJSONArray("softBottomRowHidden")?.let { arr ->
            buildSet { for (i in 0 until arr.length()) add(arr.optString(i)) }
        }
        return applyLegacyTopLevelProfileOverrides(
            base = base,
            legacyLayoutId = legacyLayoutId,
            legacyEnableChineseT9 = legacyT9,
            legacyCompactLeftSymbolRail = legacyRail,
            legacyBottomChinEnabled = legacyChinEnabled,
            legacyBottomChinHeightDp = legacyChinHeight,
            legacyBottomChinHorizPadDp = legacyChinPad,
            legacyShowNumberRow = legacyNumberRow,
            legacyPinnedPinyinRow = legacyPinnedPinyin,
            legacyEnableCandidateTrackpad = legacyTrackpadEnabled,
            legacyCandidateTrackpadOnLeft = legacyTrackpadLeft,
            legacyCandidateTrackpadWidthDp = legacyTrackpadWidth,
            legacyBottomRowOrder = legacyBottomOrder,
            legacyBottomRowHidden = legacyBottomHidden
        )
    }
}
