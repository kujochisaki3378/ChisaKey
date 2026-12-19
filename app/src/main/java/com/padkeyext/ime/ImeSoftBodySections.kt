package com.padkeyext.ime

import com.padkeyext.data.input.KeyHitBounds
import com.padkeyext.data.input.LearnedKeyOffset
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.InputLanguage
import com.padkeyext.data.prefs.SoftKeyboardSettingsSlice

/**
 * Shared render inputs passed from [ImeSoftKeyboard] to the extracted split & full-width body
 * composables so each layout section stays compact and easy to navigate.
 */
internal data class SoftKeyboardBodyConfig(
    val state: ImeUiState,
    val themeSettings: SoftKeyboardSettingsSlice,
    val palette: ResolvedKeyboardPalette,
    val punctPack: SoftPunctPack,
    val activeCnLayout: ChineseKeyLayout,
    val showCompactRail: Boolean,
    val isLandscape: Boolean,
    val isFloating: Boolean,
    val isCompactPhone: Boolean,
    val is123Page: Boolean,
    val halfPct: Int,
    val halfWeight: Float,
    val gapWeight: Float,
    val shiftMode: SoftShiftMode,
    val keyHeight: Dp,
    val keyGap: Dp,
    val gridRowGap: Dp,
    val enableFlick: Boolean,
    val enableLongPressSub: Boolean,
    val longPressUppercase: Boolean,
    val langLabel: String,
    val enterLabel: String,
    val isParentTrackpadActive: Boolean
)

internal class SoftKeyboardBodyCallbacks(
    val softInputActions: ImeSoftInputActions,
    val layoutPanelActions: ImeLayoutAndPanelActions,
    val onLetterTap: (Char) -> Unit,
    val onTrackedBackspace: () -> Unit,
    val onSwipeDeleteStepsChange: (Int) -> Unit,
    val onBackspaceActiveChange: (Boolean) -> Unit,
    val onLetterLongPressUpper: (Char) -> Unit,
    val onRecordTouchSample: (Char, Float, Float, KeyHitBounds) -> Unit,
    val learnedOffsetsProvider: () -> Map<Char, LearnedKeyOffset>,
    val onSubSymbolInput: (String, Boolean) -> Unit,
    val onShiftTap: () -> Unit,
    val onShiftLongPress: () -> Unit,
    val onShiftPressedChanged: (Boolean) -> Unit,
    val onEnterVMode: () -> Unit,
    val onSpaceLongPress: () -> Unit,
    val onSpaceLongPressForSide: (Int) -> Unit,
    val onSpacePressedChangedForSide: (Int, Boolean) -> Unit,
    val onLangLongPress: () -> Unit,
    val onLongPressStateChange: (Boolean) -> Unit
)

/**
 * Split-thumb keyboard body (equal-width 5-5-5 ABC, split T9, split compact 14/18, and split 123).
 * Extracted verbatim from [ImeSoftKeyboard].
 */
@Composable
internal fun SoftSplitKeyboardBody(
    cfg: SoftKeyboardBodyConfig,
    cb: SoftKeyboardBodyCallbacks
) {
    val state = cfg.state
    val themeSettings = cfg.themeSettings
    val palette = cfg.palette
    val punctPack = cfg.punctPack
    val activeSplitCnLayout = cfg.activeCnLayout
    val showCompactRailNow = cfg.showCompactRail
    val isLandscape = cfg.isLandscape
    val isCompactPhone = cfg.isCompactPhone
    val is123Page = cfg.is123Page
    val halfPct = cfg.halfPct
    val halfWeight = cfg.halfWeight
    val gapWeight = cfg.gapWeight
    val shiftMode = cfg.shiftMode
    val keyHeight = cfg.keyHeight
    val keyGap = cfg.keyGap
    val enableFlick = cfg.enableFlick
    val enableLongPressSub = cfg.enableLongPressSub
    val longPressUppercase = cfg.longPressUppercase
    val langLabel = cfg.langLabel
    val enterLabel = cfg.enterLabel

    val softInputActions = cb.softInputActions
    val layoutPanelActions = cb.layoutPanelActions
    val onChar = softInputActions.onChar
    val onText = softInputActions.onText
    val onPairSymbol = softInputActions.onPairSymbol
    val onBackspace = softInputActions.onBackspace
    val onBackspaceSwipePreview = softInputActions.onBackspaceSwipePreview
    val onBackspaceSwipeCommit = softInputActions.onBackspaceSwipeCommit
    val onSpace = softInputActions.onSpace
    val onEnter = softInputActions.onEnter
    val onSet123Page = softInputActions.onSet123Page
    val onT9Digit = softInputActions.onT9Digit
    val onT9SelectSyllable = softInputActions.onT9SelectSyllable
    val onT9Clear = softInputActions.onT9Clear
    val onOpenSymbol = layoutPanelActions.onOpenSymbol
    val onToggleChineseMode = layoutPanelActions.onToggleChineseMode

    val splitIsCompactAlpha = !is123Page && state.inputLanguage == InputLanguage.CHINESE &&
        (activeSplitCnLayout == ChineseKeyLayout.COMPACT_14 || activeSplitCnLayout == ChineseKeyLayout.COMPACT_18)
    val splitIsT9 = !is123Page && state.inputLanguage == InputLanguage.CHINESE &&
        activeSplitCnLayout == ChineseKeyLayout.T9_9
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (splitIsCompactAlpha && state.composingRaw.isNotEmpty() &&
            (state.t9LockedSyllables.isNotEmpty() || state.t9SyllableOptions.size > 1)
        ) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(26.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                itemsIndexed(state.t9LockedSyllables) { idx, syl ->
                    Text(
                        text = "✓ $syl",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.enterText,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(palette.enterBg)
                            .clickable { onT9SelectSyllable("__unlock__:$idx") }
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }
                items(state.t9SyllableOptions) { syl ->
                    Text(
                        text = syl,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.accentText,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(palette.accentBg)
                            .clickable { onT9SelectSyllable(syl) }
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }
            }
        }
        val isSplitAbcEqualWidth = !splitIsT9 && !splitIsCompactAlpha && !is123Page
        if (isSplitAbcEqualWidth) {
            EqualWidthSplitAbcKeyboard(
                config = SoftAbcSplitConfig(
                    halfPct = halfPct,
                    showExtraMidlineKeys = themeSettings.splitRepeatExtraMidlineKeys,
                    showNumberRow = themeSettings.effectiveShowNumberRow(isLandscape),
                    enableSpatialGuard = themeSettings.enableSpatialTouchGuard,
                    composingRaw = state.composingRaw,
                    palette = palette,
                    punct = punctPack,
                    inputLanguage = state.inputLanguage,
                    shiftMode = shiftMode,
                    keyHeight = keyHeight,
                    keyGap = keyGap,
                    enableFlick = enableFlick,
                    enableLongPress = enableLongPressSub,
                    longPressUppercase = longPressUppercase,
                    customFlickMap = themeSettings.softKeyFlickMap,
                    leftSpaceIsSelectRole = themeSettings.enableSplitSpaceSelect && !themeSettings.splitSpaceSelectOnRight,
                    rightSpaceIsSelectRole = themeSettings.enableSplitSpaceSelect && themeSettings.splitSpaceSelectOnRight,
                    langLabel = langLabel,
                    enterLabel = enterLabel
                ),
                softInputActions = softInputActions.copy(
                    onChar = cb.onLetterTap,
                    onText = onText,
                    onBackspace = cb.onTrackedBackspace,
                    onBackspaceSwipePreview = { steps ->
                        cb.onSwipeDeleteStepsChange(steps)
                        onBackspaceSwipePreview(steps)
                    },
                    onBackspaceSwipeCommit = { steps ->
                        cb.onSwipeDeleteStepsChange(0)
                        onBackspaceSwipeCommit(steps)
                    },
                    onSpace = onSpace,
                    onEnter = onEnter
                ),
                layoutPanelActions = layoutPanelActions.copy(
                    onOpenSymbol = onOpenSymbol,
                    onToggleChineseMode = onToggleChineseMode
                ),
                gestureActions = SoftAbcGestureActions(
                    onLetterLongPressUpper = cb.onLetterLongPressUpper,
                    onSubSymbol = cb.onSubSymbolInput,
                    onShiftTap = cb.onShiftTap,
                    onShiftLongPress = cb.onShiftLongPress,
                    onShiftPressedChanged = cb.onShiftPressedChanged,
                    onBackspaceActiveChange = cb.onBackspaceActiveChange,
                    onEnterVMode = cb.onEnterVMode,
                    onTo123 = { onSet123Page(true) },
                    onLeftSpaceLongPress = { cb.onSpaceLongPressForSide(0) },
                    onRightSpaceLongPress = { cb.onSpaceLongPressForSide(1) },
                    onLeftSpacePressedChanged = { held -> cb.onSpacePressedChangedForSide(0, held) },
                    onRightSpacePressedChanged = { held -> cb.onSpacePressedChangedForSide(1, held) },
                    onLangLongPress = cb.onLangLongPress,
                    onLongPressStateChange = cb.onLongPressStateChange
                )
            )
        } else Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom
        ) {
            Column(
                modifier = Modifier
                    .weight(halfWeight)
                    .systemGestureExclusion(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (splitIsT9) {
                    SplitT9LeftHalf(
                        config = T9LayoutConfig(
                            palette = palette,
                            punct = punctPack,
                            keyHeight = keyHeight,
                            keyGap = keyGap,
                            rowGap = 6.dp,
                            enableFlick = enableFlick,
                            enableLongPress = enableLongPressSub,
                            customFlickMap = themeSettings.softKeyFlickMap,
                            langLabel = langLabel,
                            enterLabel = enterLabel
                        ),
                        composingRaw = state.composingRaw,
                        syllableOptions = state.t9SyllableOptions,
                        lockedSyllables = state.t9LockedSyllables,
                        spaceIsSelectRole = themeSettings.enableSplitSpaceSelect && !themeSettings.splitSpaceSelectOnRight,
                        softInputActions = softInputActions.copy(
                            onT9Digit = onT9Digit,
                            onT9SelectSyllable = onT9SelectSyllable,
                            onText = onText,
                            onSpace = onSpace
                        ),
                        layoutPanelActions = layoutPanelActions.copy(
                            onOpenSymbol = onOpenSymbol,
                            onToggleChineseMode = onToggleChineseMode
                        ),
                        gestureActions = SoftAbcGestureActions(
                            onSubSymbol = cb.onSubSymbolInput,
                            onEnterVMode = cb.onEnterVMode,
                            onTo123 = { onSet123Page(true) },
                            onSpaceLongPress = { cb.onSpaceLongPressForSide(0) },
                            onSpacePressedChanged = { held -> cb.onSpacePressedChangedForSide(0, held) },
                            onLangLongPress = cb.onLangLongPress,
                            onLongPressStateChange = cb.onLongPressStateChange
                        )
                    )
                } else if (splitIsCompactAlpha) {
                    SplitCompactAlphaLeftHalf(
                        config = CompactAlphaLayoutConfig(
                            layout = activeSplitCnLayout,
                            palette = palette,
                            punct = punctPack,
                            shiftMode = shiftMode,
                            keyHeight = keyHeight,
                            keyGap = keyGap,
                            showNumberRow = themeSettings.effectiveShowNumberRow(isLandscape),
                            showLeftSymbolRail = showCompactRailNow,
                            customFlickMap = themeSettings.softKeyFlickMap,
                            bottomRowOrder = themeSettings.effectiveBottomRowOrder(isLandscape),
                            bottomRowHidden = themeSettings.effectiveBottomRowHidden(isLandscape),
                            enableFlick = enableFlick,
                            enableLongPress = enableLongPressSub,
                            langLabel = langLabel,
                            enterLabel = enterLabel
                        ),
                        rowGap = 6.dp,
                        composingRaw = state.composingRaw,
                        spaceIsSelectRole = themeSettings.enableSplitSpaceSelect && !themeSettings.splitSpaceSelectOnRight,
                        softInputActions = softInputActions.copy(
                            onChar = { ch -> onChar(ch) },
                            onText = onText,
                            onPairSymbol = onPairSymbol,
                            onSpace = onSpace
                        ),
                        layoutPanelActions = layoutPanelActions.copy(
                            onOpenSymbol = onOpenSymbol
                        ),
                        gestureActions = SoftAbcGestureActions(
                            onShiftTap = cb.onShiftTap,
                            onShiftLongPress = cb.onShiftLongPress,
                            onShiftPressedChanged = cb.onShiftPressedChanged,
                            onSubSymbol = cb.onSubSymbolInput,
                            onEnterVMode = cb.onEnterVMode,
                            onTo123 = { onSet123Page(true) },
                            onSpaceLongPress = { cb.onSpaceLongPressForSide(0) },
                            onSpacePressedChanged = { held -> cb.onSpacePressedChangedForSide(0, held) },
                            onLongPressStateChange = cb.onLongPressStateChange
                        )
                    )
                } else if (!is123Page) {
                    SplitAbcLeftHalf(
                        config = SoftAbcLayoutConfig(
                            palette = palette,
                            punct = punctPack,
                            shiftMode = shiftMode,
                            keyHeight = keyHeight,
                            keyGap = keyGap,
                            compact = halfPct <= 36,
                            isCompactPhone = isCompactPhone,
                            enableFlick = enableFlick,
                            enableLongPress = enableLongPressSub,
                            longPressUppercase = longPressUppercase,
                            showNumberRow = themeSettings.effectiveShowNumberRow(isLandscape),
                            customFlickMap = themeSettings.softKeyFlickMap,
                            bottomRowOrder = themeSettings.effectiveBottomRowOrder(isLandscape),
                            bottomRowHidden = themeSettings.effectiveBottomRowHidden(isLandscape)
                        ),
                        inputLanguage = state.inputLanguage,
                        spaceIsSelectRole = themeSettings.enableSplitSpaceSelect && !themeSettings.splitSpaceSelectOnRight,
                        softInputActions = softInputActions.copy(
                            onChar = cb.onLetterTap,
                            onText = onText,
                            onSpace = onSpace
                        ),
                        layoutPanelActions = layoutPanelActions.copy(
                            onOpenSymbol = onOpenSymbol
                        ),
                        gestureActions = SoftAbcGestureActions(
                            onLetterLongPressUpper = cb.onLetterLongPressUpper,
                            onSubSymbol = cb.onSubSymbolInput,
                            onShiftTap = cb.onShiftTap,
                            onShiftLongPress = cb.onShiftLongPress,
                            onShiftPressedChanged = cb.onShiftPressedChanged,
                            onEnterVMode = cb.onEnterVMode,
                            onTo123 = { onSet123Page(true) },
                            onSpaceLongPress = { cb.onSpaceLongPressForSide(0) },
                            onSpacePressedChanged = { held -> cb.onSpacePressedChangedForSide(0, held) },
                            onLongPressStateChange = cb.onLongPressStateChange
                        )
                    )
                } else if (state.softKeyboardNumpadLeft) {
                    Split123NumpadHalf(
                        isLeft = true,
                        palette = palette,
                        keyHeight = keyHeight,
                        keyGap = keyGap,
                        langLabel = langLabel,
                        enterLabel = enterLabel,
                        onText = onText,
                        onBackspace = onBackspace,
                        onBackspaceActiveChange = cb.onBackspaceActiveChange,
                        onBackspaceSwipeSteps = { steps ->
                            cb.onSwipeDeleteStepsChange(steps)
                            onBackspaceSwipePreview(steps)
                        },
                        onBackspaceSwipeCommit = { steps ->
                            cb.onSwipeDeleteStepsChange(0)
                            onBackspaceSwipeCommit(steps)
                        },
                        onOpenSymbol = onOpenSymbol,
                        onToAbc = { onSet123Page(false) },
                        onSpace = onSpace,
                        onSpaceLongPress = cb.onSpaceLongPress,
                        onEnter = onEnter,
                        onToggleChineseMode = onToggleChineseMode,
                        onLangLongPress = cb.onLangLongPress,
                        onLongPressStateChange = cb.onLongPressStateChange
                    )
                } else {
                    Split123PunctHalf(
                        isLeft = true,
                        palette = palette,
                        punct = punctPack,
                        keyHeight = keyHeight,
                        keyGap = keyGap,
                        langLabel = langLabel,
                        enterLabel = enterLabel,
                        onText = onText,
                        onPairSymbol = onPairSymbol,
                        onOpenSymbol = onOpenSymbol,
                        onToAbc = { onSet123Page(false) },
                        onSpace = onSpace,
                        onSpaceLongPress = cb.onSpaceLongPress,
                        onEnter = onEnter,
                        onToggleChineseMode = onToggleChineseMode,
                        onLangLongPress = cb.onLangLongPress,
                        onLongPressStateChange = cb.onLongPressStateChange
                    )
                }
            }

            // Center gap remains inside the gesture container so 2D cursor trackpad never breaks
            Spacer(modifier = Modifier.weight(gapWeight))

            Column(
                modifier = Modifier
                    .weight(halfWeight)
                    .systemGestureExclusion(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (splitIsT9) {
                    SplitT9RightHalf(
                        config = T9LayoutConfig(
                            palette = palette,
                            punct = punctPack,
                            keyHeight = keyHeight,
                            keyGap = keyGap,
                            rowGap = 6.dp,
                            enableFlick = enableFlick,
                            enableLongPress = enableLongPressSub,
                            customFlickMap = themeSettings.softKeyFlickMap,
                            langLabel = langLabel,
                            enterLabel = enterLabel
                        ),
                        composingRaw = state.composingRaw,
                        spaceIsSelectRole = themeSettings.enableSplitSpaceSelect && themeSettings.splitSpaceSelectOnRight,
                        softInputActions = softInputActions.copy(
                            onT9Digit = onT9Digit,
                            onT9Clear = onT9Clear,
                            onText = onText,
                            onBackspace = onBackspace,
                            onBackspaceSwipePreview = { steps ->
                                cb.onSwipeDeleteStepsChange(steps)
                                onBackspaceSwipePreview(steps)
                            },
                            onBackspaceSwipeCommit = { steps ->
                                cb.onSwipeDeleteStepsChange(0)
                                onBackspaceSwipeCommit(steps)
                            },
                            onSpace = onSpace,
                            onEnter = onEnter
                        ),
                        layoutPanelActions = layoutPanelActions.copy(
                            onToggleChineseMode = onToggleChineseMode
                        ),
                        gestureActions = SoftAbcGestureActions(
                            onSubSymbol = cb.onSubSymbolInput,
                            onBackspaceActiveChange = cb.onBackspaceActiveChange,
                            onTo123 = { onSet123Page(true) },
                            onSpaceLongPress = { cb.onSpaceLongPressForSide(1) },
                            onSpacePressedChanged = { held -> cb.onSpacePressedChangedForSide(1, held) },
                            onLangLongPress = cb.onLangLongPress,
                            onLongPressStateChange = cb.onLongPressStateChange
                        )
                    )
                } else if (splitIsCompactAlpha) {
                    SplitCompactAlphaRightHalf(
                        config = CompactAlphaLayoutConfig(
                            layout = activeSplitCnLayout,
                            palette = palette,
                            punct = punctPack,
                            shiftMode = shiftMode,
                            keyHeight = keyHeight,
                            keyGap = keyGap,
                            showNumberRow = themeSettings.effectiveShowNumberRow(isLandscape),
                            showLeftSymbolRail = showCompactRailNow,
                            customFlickMap = themeSettings.softKeyFlickMap,
                            bottomRowOrder = themeSettings.effectiveBottomRowOrder(isLandscape),
                            bottomRowHidden = themeSettings.effectiveBottomRowHidden(isLandscape),
                            enableFlick = enableFlick,
                            enableLongPress = enableLongPressSub,
                            langLabel = langLabel,
                            enterLabel = enterLabel
                        ),
                        spaceIsSelectRole = themeSettings.enableSplitSpaceSelect && themeSettings.splitSpaceSelectOnRight,
                        softInputActions = softInputActions.copy(
                            onChar = { ch -> onChar(ch) },
                            onText = onText,
                            onBackspace = onBackspace,
                            onBackspaceSwipePreview = { steps ->
                                cb.onSwipeDeleteStepsChange(steps)
                                onBackspaceSwipePreview(steps)
                            },
                            onBackspaceSwipeCommit = { steps ->
                                cb.onSwipeDeleteStepsChange(0)
                                onBackspaceSwipeCommit(steps)
                            },
                            onSpace = onSpace,
                            onEnter = onEnter
                        ),
                        layoutPanelActions = layoutPanelActions.copy(
                            onToggleChineseMode = onToggleChineseMode
                        ),
                        gestureActions = SoftAbcGestureActions(
                            onSubSymbol = cb.onSubSymbolInput,
                            onBackspaceActiveChange = cb.onBackspaceActiveChange,
                            onTo123 = { onSet123Page(true) },
                            onSpaceLongPress = { cb.onSpaceLongPressForSide(1) },
                            onSpacePressedChanged = { held -> cb.onSpacePressedChangedForSide(1, held) },
                            onLangLongPress = cb.onLangLongPress,
                            onLongPressStateChange = cb.onLongPressStateChange
                        )
                    )
                } else if (!is123Page) {
                    SplitAbcRightHalf(
                        inputLanguage = state.inputLanguage,
                        config = SoftAbcLayoutConfig(
                            palette = palette,
                            punct = punctPack,
                            shiftMode = shiftMode,
                            keyHeight = keyHeight,
                            keyGap = keyGap,
                            compact = halfPct <= 36,
                            isCompactPhone = isCompactPhone,
                            enableFlick = enableFlick,
                            enableLongPress = enableLongPressSub,
                            longPressUppercase = longPressUppercase,
                            showNumberRow = themeSettings.effectiveShowNumberRow(isLandscape),
                            customFlickMap = themeSettings.softKeyFlickMap,
                            bottomRowOrder = themeSettings.effectiveBottomRowOrder(isLandscape),
                            bottomRowHidden = themeSettings.effectiveBottomRowHidden(isLandscape)
                        ),
                        spaceIsSelectRole = themeSettings.enableSplitSpaceSelect && themeSettings.splitSpaceSelectOnRight,
                        langLabel = langLabel,
                        enterLabel = enterLabel,
                        softInputActions = softInputActions.copy(
                            onChar = cb.onLetterTap,
                            onText = onText,
                            onBackspace = onBackspace,
                            onBackspaceSwipePreview = { steps ->
                                cb.onSwipeDeleteStepsChange(steps)
                                onBackspaceSwipePreview(steps)
                            },
                            onBackspaceSwipeCommit = { steps ->
                                cb.onSwipeDeleteStepsChange(0)
                                onBackspaceSwipeCommit(steps)
                            },
                            onSpace = onSpace,
                            onEnter = onEnter
                        ),
                        layoutPanelActions = layoutPanelActions.copy(
                            onToggleChineseMode = onToggleChineseMode
                        ),
                        gestureActions = SoftAbcGestureActions(
                            onLetterLongPressUpper = cb.onLetterLongPressUpper,
                            onSubSymbol = cb.onSubSymbolInput,
                            onShiftTap = cb.onShiftTap,
                            onShiftLongPress = cb.onShiftLongPress,
                            onShiftPressedChanged = cb.onShiftPressedChanged,
                            onBackspaceActiveChange = cb.onBackspaceActiveChange,
                            onSpaceLongPress = { cb.onSpaceLongPressForSide(1) },
                            onSpacePressedChanged = { held -> cb.onSpacePressedChangedForSide(1, held) },
                            onLangLongPress = cb.onLangLongPress,
                            onLongPressStateChange = cb.onLongPressStateChange
                        )
                    )
                } else if (state.softKeyboardNumpadLeft) {
                    Split123PunctHalf(
                        isLeft = false,
                        palette = palette,
                        punct = punctPack,
                        keyHeight = keyHeight,
                        keyGap = keyGap,
                        langLabel = langLabel,
                        enterLabel = enterLabel,
                        onText = onText,
                        onPairSymbol = onPairSymbol,
                        onOpenSymbol = onOpenSymbol,
                        onToAbc = { onSet123Page(false) },
                        onSpace = onSpace,
                        onSpaceLongPress = cb.onSpaceLongPress,
                        onEnter = onEnter,
                        onToggleChineseMode = onToggleChineseMode,
                        onLangLongPress = cb.onLangLongPress,
                        onLongPressStateChange = cb.onLongPressStateChange
                    )
                } else {
                    Split123NumpadHalf(
                        isLeft = false,
                        palette = palette,
                        keyHeight = keyHeight,
                        keyGap = keyGap,
                        langLabel = langLabel,
                        enterLabel = enterLabel,
                        onText = onText,
                        onBackspace = onBackspace,
                        onBackspaceActiveChange = cb.onBackspaceActiveChange,
                        onBackspaceSwipeSteps = { steps ->
                            cb.onSwipeDeleteStepsChange(steps)
                            onBackspaceSwipePreview(steps)
                        },
                        onBackspaceSwipeCommit = { steps ->
                            cb.onSwipeDeleteStepsChange(0)
                            onBackspaceSwipeCommit(steps)
                        },
                        onOpenSymbol = onOpenSymbol,
                        onToAbc = { onSet123Page(false) },
                        onSpace = onSpace,
                        onSpaceLongPress = cb.onSpaceLongPress,
                        onEnter = onEnter,
                        onToggleChineseMode = onToggleChineseMode,
                        onLangLongPress = cb.onLangLongPress,
                        onLongPressStateChange = cb.onLongPressStateChange
                    )
                }
            }
        }
        if (themeSettings.splitVerticalRaiseDp > 0) {
            Spacer(modifier = Modifier.height(themeSettings.splitVerticalRaiseDp.dp))
        }
    }
}

/**
 * Full-width keyboard body (phone portrait, merged landscape, or floating one-handed mini).
 * Extracted verbatim from [ImeSoftKeyboard].
 */
@Composable
internal fun SoftFullWidthKeyboardBody(
    cfg: SoftKeyboardBodyConfig,
    cb: SoftKeyboardBodyCallbacks
) {
    val state = cfg.state
    val themeSettings = cfg.themeSettings
    val palette = cfg.palette
    val punctPack = cfg.punctPack
    val activeCnLayout = cfg.activeCnLayout
    val showCompactRailNow = cfg.showCompactRail
    val isLandscape = cfg.isLandscape
    val isFloating = cfg.isFloating
    val isCompactPhone = cfg.isCompactPhone
    val is123Page = cfg.is123Page
    val shiftMode = cfg.shiftMode
    val keyHeight = cfg.keyHeight
    val keyGap = cfg.keyGap
    val gridRowGap = cfg.gridRowGap
    val enableFlick = cfg.enableFlick
    val enableLongPressSub = cfg.enableLongPressSub
    val longPressUppercase = cfg.longPressUppercase
    val langLabel = cfg.langLabel
    val enterLabel = cfg.enterLabel

    val softInputActions = cb.softInputActions
    val layoutPanelActions = cb.layoutPanelActions
    val onChar = softInputActions.onChar
    val onText = softInputActions.onText
    val onPairSymbol = softInputActions.onPairSymbol
    val onBackspaceSwipePreview = softInputActions.onBackspaceSwipePreview
    val onBackspaceSwipeCommit = softInputActions.onBackspaceSwipeCommit
    val onSpace = softInputActions.onSpace
    val onEnter = softInputActions.onEnter
    val onSet123Page = softInputActions.onSet123Page
    val onT9Digit = softInputActions.onT9Digit
    val onT9SelectSyllable = softInputActions.onT9SelectSyllable
    val onT9Clear = softInputActions.onT9Clear
    val onOpenSymbol = layoutPanelActions.onOpenSymbol
    val onToggleChineseMode = layoutPanelActions.onToggleChineseMode

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .systemGestureExclusion(),
        verticalArrangement = Arrangement.spacedBy(if (isFloating) 4.dp else if (isCompactPhone) 5.dp else 6.dp)
    ) {
        if (!is123Page && state.inputLanguage == InputLanguage.CHINESE && activeCnLayout == ChineseKeyLayout.T9_9) {
            ChineseT9Rows(
                config = T9LayoutConfig(
                    palette = palette,
                    punct = punctPack,
                    keyHeight = keyHeight,
                    keyGap = keyGap,
                    rowGap = gridRowGap,
                    enableFlick = enableFlick,
                    enableLongPress = enableLongPressSub,
                    customFlickMap = themeSettings.softKeyFlickMap,
                    langLabel = langLabel,
                    enterLabel = enterLabel
                ),
                composingRaw = state.composingRaw,
                syllableOptions = state.t9SyllableOptions,
                lockedSyllables = state.t9LockedSyllables,
                softInputActions = softInputActions.copy(
                    onT9Digit = onT9Digit,
                    onT9SelectSyllable = onT9SelectSyllable,
                    onT9Clear = onT9Clear,
                    onText = onText,
                    onBackspace = cb.onTrackedBackspace,
                    onBackspaceSwipePreview = { steps ->
                        cb.onSwipeDeleteStepsChange(steps)
                        onBackspaceSwipePreview(steps)
                    },
                    onBackspaceSwipeCommit = { steps ->
                        cb.onSwipeDeleteStepsChange(0)
                        onBackspaceSwipeCommit(steps)
                    },
                    onSpace = onSpace,
                    onEnter = onEnter
                ),
                layoutPanelActions = layoutPanelActions.copy(
                    onOpenSymbol = onOpenSymbol,
                    onToggleChineseMode = onToggleChineseMode
                ),
                gestureActions = SoftAbcGestureActions(
                    onSubSymbol = cb.onSubSymbolInput,
                    onBackspaceActiveChange = cb.onBackspaceActiveChange,
                    onEnterVMode = cb.onEnterVMode,
                    onTo123 = { onSet123Page(true) },
                    onSpaceLongPress = cb.onSpaceLongPress,
                    onSpacePressedChanged = { held -> cb.onSpacePressedChangedForSide(0, held) },
                    onLangLongPress = cb.onLangLongPress,
                    onLongPressStateChange = cb.onLongPressStateChange
                )
            )
        } else if (!is123Page && state.inputLanguage == InputLanguage.CHINESE &&
            (activeCnLayout == ChineseKeyLayout.COMPACT_14 || activeCnLayout == ChineseKeyLayout.COMPACT_18)
        ) {
            ChineseCompactAlphaRows(
                config = CompactAlphaLayoutConfig(
                    layout = activeCnLayout,
                    palette = palette,
                    punct = punctPack,
                    shiftMode = shiftMode,
                    keyHeight = keyHeight,
                    keyGap = keyGap,
                    showNumberRow = themeSettings.effectiveShowNumberRow(isLandscape),
                    showLeftSymbolRail = showCompactRailNow,
                    customFlickMap = themeSettings.softKeyFlickMap,
                    bottomRowOrder = themeSettings.effectiveBottomRowOrder(isLandscape),
                    bottomRowHidden = themeSettings.effectiveBottomRowHidden(isLandscape),
                    enableFlick = enableFlick,
                    enableLongPress = enableLongPressSub,
                    langLabel = langLabel,
                    enterLabel = enterLabel
                ),
                composingRaw = state.composingRaw,
                syllableOptions = state.t9SyllableOptions,
                lockedSyllables = state.t9LockedSyllables,
                softInputActions = softInputActions.copy(
                    onChar = { ch -> onChar(ch) },
                    onT9SelectSyllable = onT9SelectSyllable,
                    onText = onText,
                    onPairSymbol = onPairSymbol,
                    onBackspace = cb.onTrackedBackspace,
                    onBackspaceSwipePreview = { steps ->
                        cb.onSwipeDeleteStepsChange(steps)
                        onBackspaceSwipePreview(steps)
                    },
                    onBackspaceSwipeCommit = { steps ->
                        cb.onSwipeDeleteStepsChange(0)
                        onBackspaceSwipeCommit(steps)
                    },
                    onSpace = onSpace,
                    onEnter = onEnter
                ),
                layoutPanelActions = layoutPanelActions.copy(
                    onOpenSymbol = onOpenSymbol,
                    onToggleChineseMode = onToggleChineseMode
                ),
                gestureActions = SoftAbcGestureActions(
                    onShiftTap = cb.onShiftTap,
                    onShiftLongPress = cb.onShiftLongPress,
                    onShiftPressedChanged = cb.onShiftPressedChanged,
                    onSubSymbol = cb.onSubSymbolInput,
                    onBackspaceActiveChange = cb.onBackspaceActiveChange,
                    onEnterVMode = cb.onEnterVMode,
                    onTo123 = { onSet123Page(true) },
                    onSpaceLongPress = cb.onSpaceLongPress,
                    onSpacePressedChanged = { held -> cb.onSpacePressedChangedForSide(0, held) },
                    onLangLongPress = cb.onLangLongPress,
                    onLongPressStateChange = cb.onLongPressStateChange
                )
            )
        } else if (!is123Page) {
            FullWidthAbcRows(
                config = SoftAbcLayoutConfig(
                    palette = palette,
                    punct = punctPack,
                    shiftMode = shiftMode,
                    keyHeight = keyHeight,
                    keyGap = keyGap,
                    compact = isFloating || isCompactPhone,
                    isCompactPhone = isCompactPhone,
                    enableFlick = enableFlick,
                    enableLongPress = enableLongPressSub,
                    longPressUppercase = longPressUppercase,
                    showNumberRow = themeSettings.effectiveShowNumberRow(isLandscape),
                    customFlickMap = themeSettings.softKeyFlickMap,
                    bottomRowOrder = themeSettings.effectiveBottomRowOrder(isLandscape),
                    bottomRowHidden = themeSettings.effectiveBottomRowHidden(isLandscape)
                ),
                composingRaw = state.composingRaw,
                inputLanguage = state.inputLanguage,
                isNoLearningField = state.isNoLearningField,
                enableDynamicHitTarget = themeSettings.enableDynamicKeyHitTarget,
                enableDynamicAutoLearn = themeSettings.enableDynamicKeyHitAutoLearn && !state.isNoLearningField,
                learnedOffsetsProvider = cb.learnedOffsetsProvider,
                isParentTrackpadActive = cfg.isParentTrackpadActive,
                langLabel = langLabel,
                enterLabel = enterLabel,
                softInputActions = softInputActions.copy(
                    onChar = cb.onLetterTap,
                    onText = onText,
                    onBackspace = cb.onTrackedBackspace,
                    onBackspaceSwipePreview = { steps ->
                        cb.onSwipeDeleteStepsChange(steps)
                        onBackspaceSwipePreview(steps)
                    },
                    onBackspaceSwipeCommit = { steps ->
                        cb.onSwipeDeleteStepsChange(0)
                        onBackspaceSwipeCommit(steps)
                    },
                    onSpace = onSpace,
                    onEnter = onEnter
                ),
                layoutPanelActions = layoutPanelActions.copy(
                    onOpenSymbol = onOpenSymbol,
                    onToggleChineseMode = onToggleChineseMode
                ),
                gestureActions = SoftAbcGestureActions(
                    onLetterLongPressUpper = cb.onLetterLongPressUpper,
                    onRecordTouchSample = cb.onRecordTouchSample,
                    onSubSymbol = cb.onSubSymbolInput,
                    onShiftTap = cb.onShiftTap,
                    onShiftLongPress = cb.onShiftLongPress,
                    onShiftPressedChanged = cb.onShiftPressedChanged,
                    onBackspaceActiveChange = cb.onBackspaceActiveChange,
                    onEnterVMode = cb.onEnterVMode,
                    onTo123 = { onSet123Page(true) },
                    onSpaceLongPress = cb.onSpaceLongPress,
                    onSpacePressedChanged = { held -> cb.onSpacePressedChangedForSide(0, held) },
                    onLangLongPress = cb.onLangLongPress,
                    onLongPressStateChange = cb.onLongPressStateChange
                )
            )
        } else if (isCompactPhone) {
            PhoneCompact123Rows(
                palette = palette,
                keyHeight = keyHeight,
                keyGap = keyGap,
                enterLabel = enterLabel,
                enableFlick = enableFlick,
                onText = onText,
                onSubSymbol = cb.onSubSymbolInput,
                onBackspace = cb.onTrackedBackspace,
                onBackspaceActiveChange = cb.onBackspaceActiveChange,
                onBackspaceSwipeSteps = { steps ->
                    cb.onSwipeDeleteStepsChange(steps)
                    onBackspaceSwipePreview(steps)
                },
                onBackspaceSwipeCommit = { steps ->
                    cb.onSwipeDeleteStepsChange(0)
                    onBackspaceSwipeCommit(steps)
                },
                onOpenSymbol = onOpenSymbol,
                onToAbc = { onSet123Page(false) },
                onSpace = onSpace,
                onSpaceLongPress = cb.onSpaceLongPress,
                onEnter = onEnter,
                onLongPressStateChange = cb.onLongPressStateChange
            )
        } else {
            FullWidth123Rows(
                palette = palette,
                punct = punctPack,
                numpadLeft = state.softKeyboardNumpadLeft,
                keyHeight = keyHeight,
                keyGap = keyGap,
                langLabel = langLabel,
                enterLabel = enterLabel,
                onText = onText,
                onPairSymbol = onPairSymbol,
                onBackspace = cb.onTrackedBackspace,
                onBackspaceActiveChange = cb.onBackspaceActiveChange,
                onBackspaceSwipeSteps = { steps ->
                    cb.onSwipeDeleteStepsChange(steps)
                    onBackspaceSwipePreview(steps)
                },
                onBackspaceSwipeCommit = { steps ->
                    cb.onSwipeDeleteStepsChange(0)
                    onBackspaceSwipeCommit(steps)
                },
                onOpenSymbol = onOpenSymbol,
                onToAbc = { onSet123Page(false) },
                onSpace = onSpace,
                onSpaceLongPress = cb.onSpaceLongPress,
                onToggleChineseMode = onToggleChineseMode,
                onLangLongPress = cb.onLangLongPress,
                onEnter = onEnter,
                onLongPressStateChange = cb.onLongPressStateChange
            )
        }
    }
}
