package com.padkeyext.ime

import com.padkeyext.data.input.KeyHitBounds
import com.padkeyext.data.input.LearnedKeyOffset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.InputLanguage
import com.padkeyext.data.prefs.SoftKeyboardSettingsSlice
import com.padkeyext.data.prefs.SoftLetterLongPressMode

/**
 * Shared render inputs passed from [ImeSoftKeyboard] to the extracted split & full-width body
 * composables so each layout section stays compact and skips recomposition on typing.
 */
@Immutable
internal data class SoftKeyboardBodyConfig(
    val layoutState: SoftKeyboardLayoutState,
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
    val letterLongPressMode: SoftLetterLongPressMode,
    val langLabel: String,
    val enterLabel: String,
    val isParentTrackpadActive: Boolean
)

@Immutable
internal data class SoftKeyboardBodyCallbacks(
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
 */
@Composable
internal fun SoftSplitKeyboardBody(
    cfg: SoftKeyboardBodyConfig,
    cb: SoftKeyboardBodyCallbacks,
    composingState: State<SoftKeyboardComposingState>,
    isComposingActiveState: State<Boolean>,
    composingRawProvider: () -> String
) {
    val layoutState = cfg.layoutState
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
    val letterLongPressMode = cfg.letterLongPressMode
    val enableLongPressSub = letterLongPressMode != SoftLetterLongPressMode.OFF
    val langLabel = cfg.langLabel
    val enterLabel = cfg.enterLabel

    val softInputActions = cb.softInputActions
    val layoutPanelActions = cb.layoutPanelActions
    val onText = softInputActions.onText
    val onPairSymbol = softInputActions.onPairSymbol
    val onBackspace = softInputActions.onBackspace
    val onBackspaceSwipePreview = softInputActions.onBackspaceSwipePreview
    val onBackspaceSwipeCommit = softInputActions.onBackspaceSwipeCommit
    val onSpace = softInputActions.onSpace
    val onEnter = softInputActions.onEnter
    val onSet123Page = softInputActions.onSet123Page
    val onT9SelectSyllable = softInputActions.onT9SelectSyllable
    val onOpenSymbol = layoutPanelActions.onOpenSymbol
    val onToggleChineseMode = layoutPanelActions.onToggleChineseMode

    val onTo123 = remember(onSet123Page) { { onSet123Page(true) } }
    val onToAbc = remember(onSet123Page) { { onSet123Page(false) } }
    val onSwipePreview = remember(cb.onSwipeDeleteStepsChange, onBackspaceSwipePreview) {
        { steps: Int ->
            cb.onSwipeDeleteStepsChange(steps)
            onBackspaceSwipePreview(steps)
        }
    }
    val onSwipeCommit = remember(cb.onSwipeDeleteStepsChange, onBackspaceSwipeCommit) {
        { steps: Int ->
            cb.onSwipeDeleteStepsChange(0)
            onBackspaceSwipeCommit(steps)
        }
    }
    val onLeftSpaceLongPress = remember(cb.onSpaceLongPressForSide) { { cb.onSpaceLongPressForSide(0) } }
    val onRightSpaceLongPress = remember(cb.onSpaceLongPressForSide) { { cb.onSpaceLongPressForSide(1) } }
    val onLeftSpacePressed = remember(cb.onSpacePressedChangedForSide) {
        { held: Boolean -> cb.onSpacePressedChangedForSide(0, held) }
    }
    val onRightSpacePressed = remember(cb.onSpacePressedChangedForSide) {
        { held: Boolean -> cb.onSpacePressedChangedForSide(1, held) }
    }

    val equalWidthInputActions = remember(softInputActions, cb.onLetterTap, cb.onTrackedBackspace, onSwipePreview, onSwipeCommit) {
        softInputActions.copy(
            onChar = cb.onLetterTap,
            onBackspace = cb.onTrackedBackspace,
            onBackspaceSwipePreview = onSwipePreview,
            onBackspaceSwipeCommit = onSwipeCommit
        )
    }
    val splitRawCharInputActions = remember(softInputActions, onSwipePreview, onSwipeCommit) {
        softInputActions.copy(
            onBackspaceSwipePreview = onSwipePreview,
            onBackspaceSwipeCommit = onSwipeCommit
        )
    }
    val splitLetterInputActions = remember(softInputActions, cb.onLetterTap, onSwipePreview, onSwipeCommit) {
        softInputActions.copy(
            onChar = cb.onLetterTap,
            onBackspaceSwipePreview = onSwipePreview,
            onBackspaceSwipeCommit = onSwipeCommit
        )
    }
    val equalWidthGestureActions = remember(cb, onTo123, onLeftSpaceLongPress, onRightSpaceLongPress, onLeftSpacePressed, onRightSpacePressed) {
        SoftAbcGestureActions(
            onLetterLongPressUpper = cb.onLetterLongPressUpper,
            onSubSymbol = cb.onSubSymbolInput,
            onShiftTap = cb.onShiftTap,
            onShiftLongPress = cb.onShiftLongPress,
            onShiftPressedChanged = cb.onShiftPressedChanged,
            onBackspaceActiveChange = cb.onBackspaceActiveChange,
            onEnterVMode = cb.onEnterVMode,
            onTo123 = onTo123,
            onLeftSpaceLongPress = onLeftSpaceLongPress,
            onRightSpaceLongPress = onRightSpaceLongPress,
            onLeftSpacePressedChanged = onLeftSpacePressed,
            onRightSpacePressedChanged = onRightSpacePressed,
            onLangLongPress = cb.onLangLongPress,
            onLongPressStateChange = cb.onLongPressStateChange
        )
    }
    val leftHalfGestureActions = remember(cb, onTo123, onLeftSpaceLongPress, onLeftSpacePressed) {
        SoftAbcGestureActions(
            onLetterLongPressUpper = cb.onLetterLongPressUpper,
            onSubSymbol = cb.onSubSymbolInput,
            onShiftTap = cb.onShiftTap,
            onShiftLongPress = cb.onShiftLongPress,
            onShiftPressedChanged = cb.onShiftPressedChanged,
            onEnterVMode = cb.onEnterVMode,
            onTo123 = onTo123,
            onSpaceLongPress = onLeftSpaceLongPress,
            onSpacePressedChanged = onLeftSpacePressed,
            onLangLongPress = cb.onLangLongPress,
            onLongPressStateChange = cb.onLongPressStateChange
        )
    }
    val rightHalfGestureActions = remember(cb, onTo123, onRightSpaceLongPress, onRightSpacePressed) {
        SoftAbcGestureActions(
            onLetterLongPressUpper = cb.onLetterLongPressUpper,
            onSubSymbol = cb.onSubSymbolInput,
            onShiftTap = cb.onShiftTap,
            onShiftLongPress = cb.onShiftLongPress,
            onShiftPressedChanged = cb.onShiftPressedChanged,
            onBackspaceActiveChange = cb.onBackspaceActiveChange,
            onTo123 = onTo123,
            onSpaceLongPress = onRightSpaceLongPress,
            onSpacePressedChanged = onRightSpacePressed,
            onLangLongPress = cb.onLangLongPress,
            onLongPressStateChange = cb.onLongPressStateChange
        )
    }

    val splitIsCompactAlpha = !is123Page && layoutState.inputLanguage == InputLanguage.CHINESE &&
        (activeSplitCnLayout == ChineseKeyLayout.COMPACT_14 || activeSplitCnLayout == ChineseKeyLayout.COMPACT_18)
    val splitIsT9 = !is123Page && layoutState.inputLanguage == InputLanguage.CHINESE &&
        activeSplitCnLayout == ChineseKeyLayout.T9_9
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (splitIsCompactAlpha) {
            SoftCompactSyllableRowSlot(
                composingState = composingState,
                rowHeight = 26.dp,
                palette = palette,
                showFallbackNumberRow = false,
                keyHeight = keyHeight,
                keyGap = keyGap,
                onSelectSyllable = onT9SelectSyllable,
                onText = onText
            )
        }
        val isSplitAbcEqualWidth = !splitIsT9 && !splitIsCompactAlpha && !is123Page
        if (isSplitAbcEqualWidth) {
            EqualWidthSplitAbcKeyboard(
                config = SoftAbcSplitConfig(
                    halfPct = halfPct,
                    showExtraMidlineKeys = themeSettings.splitRepeatExtraMidlineKeys,
                    showNumberRow = themeSettings.effectiveShowNumberRow(isLandscape),
                    enableSpatialGuard = themeSettings.enableSpatialTouchGuard,
                    palette = palette,
                    punct = punctPack,
                    inputLanguage = layoutState.inputLanguage,
                    shiftMode = shiftMode,
                    keyHeight = keyHeight,
                    keyGap = keyGap,
                    enableFlick = enableFlick,
                    letterLongPressMode = letterLongPressMode,
                    customFlickMap = themeSettings.softKeyFlickMap,
                    leftSpaceIsSelectRole = themeSettings.enableSplitSpaceSelect && !themeSettings.splitSpaceSelectOnRight,
                    rightSpaceIsSelectRole = themeSettings.enableSplitSpaceSelect && themeSettings.splitSpaceSelectOnRight,
                    langLabel = langLabel,
                    enterLabel = enterLabel
                ),
                isComposingActiveState = isComposingActiveState,
                composingRawProvider = composingRawProvider,
                softInputActions = equalWidthInputActions,
                layoutPanelActions = layoutPanelActions,
                gestureActions = equalWidthGestureActions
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
                        composingState = composingState,
                        isComposingActiveState = isComposingActiveState,
                        spaceIsSelectRole = themeSettings.enableSplitSpaceSelect && !themeSettings.splitSpaceSelectOnRight,
                        softInputActions = softInputActions,
                        layoutPanelActions = layoutPanelActions,
                        gestureActions = leftHalfGestureActions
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
                        isComposingActiveState = isComposingActiveState,
                        spaceIsSelectRole = themeSettings.enableSplitSpaceSelect && !themeSettings.splitSpaceSelectOnRight,
                        softInputActions = softInputActions,
                        layoutPanelActions = layoutPanelActions,
                        gestureActions = leftHalfGestureActions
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
                            letterLongPressMode = letterLongPressMode,
                            showNumberRow = themeSettings.effectiveShowNumberRow(isLandscape),
                            customFlickMap = themeSettings.softKeyFlickMap,
                            bottomRowOrder = themeSettings.effectiveBottomRowOrder(isLandscape),
                            bottomRowHidden = themeSettings.effectiveBottomRowHidden(isLandscape)
                        ),
                        inputLanguage = layoutState.inputLanguage,
                        spaceIsSelectRole = themeSettings.enableSplitSpaceSelect && !themeSettings.splitSpaceSelectOnRight,
                        softInputActions = splitLetterInputActions,
                        layoutPanelActions = layoutPanelActions,
                        gestureActions = leftHalfGestureActions
                    )
                } else if (layoutState.softKeyboardNumpadLeft) {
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
                        onBackspaceSwipeSteps = onSwipePreview,
                        onBackspaceSwipeCommit = onSwipeCommit,
                        onOpenSymbol = onOpenSymbol,
                        onToAbc = onToAbc,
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
                        onToAbc = onToAbc,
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
                        isComposingActiveState = isComposingActiveState,
                        spaceIsSelectRole = themeSettings.enableSplitSpaceSelect && themeSettings.splitSpaceSelectOnRight,
                        softInputActions = splitRawCharInputActions,
                        layoutPanelActions = layoutPanelActions,
                        gestureActions = rightHalfGestureActions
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
                        softInputActions = splitRawCharInputActions,
                        layoutPanelActions = layoutPanelActions,
                        gestureActions = rightHalfGestureActions
                    )
                } else if (!is123Page) {
                    SplitAbcRightHalf(
                        inputLanguage = layoutState.inputLanguage,
                        config = SoftAbcLayoutConfig(
                            palette = palette,
                            punct = punctPack,
                            shiftMode = shiftMode,
                            keyHeight = keyHeight,
                            keyGap = keyGap,
                            compact = halfPct <= 36,
                            isCompactPhone = isCompactPhone,
                            enableFlick = enableFlick,
                            letterLongPressMode = letterLongPressMode,
                            showNumberRow = themeSettings.effectiveShowNumberRow(isLandscape),
                            customFlickMap = themeSettings.softKeyFlickMap,
                            bottomRowOrder = themeSettings.effectiveBottomRowOrder(isLandscape),
                            bottomRowHidden = themeSettings.effectiveBottomRowHidden(isLandscape)
                        ),
                        spaceIsSelectRole = themeSettings.enableSplitSpaceSelect && themeSettings.splitSpaceSelectOnRight,
                        langLabel = langLabel,
                        enterLabel = enterLabel,
                        softInputActions = splitLetterInputActions,
                        layoutPanelActions = layoutPanelActions,
                        gestureActions = rightHalfGestureActions
                    )
                } else if (layoutState.softKeyboardNumpadLeft) {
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
                        onToAbc = onToAbc,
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
                        onBackspaceSwipeSteps = onSwipePreview,
                        onBackspaceSwipeCommit = onSwipeCommit,
                        onOpenSymbol = onOpenSymbol,
                        onToAbc = onToAbc,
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
 */
@Composable
internal fun SoftFullWidthKeyboardBody(
    cfg: SoftKeyboardBodyConfig,
    cb: SoftKeyboardBodyCallbacks,
    composingState: State<SoftKeyboardComposingState>,
    isComposingActiveState: State<Boolean>,
    composingRawProvider: () -> String
) {
    val layoutState = cfg.layoutState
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
    val letterLongPressMode = cfg.letterLongPressMode
    val enableLongPressSub = letterLongPressMode != SoftLetterLongPressMode.OFF
    val langLabel = cfg.langLabel
    val enterLabel = cfg.enterLabel

    val softInputActions = cb.softInputActions
    val layoutPanelActions = cb.layoutPanelActions
    val onText = softInputActions.onText
    val onPairSymbol = softInputActions.onPairSymbol
    val onBackspaceSwipePreview = softInputActions.onBackspaceSwipePreview
    val onBackspaceSwipeCommit = softInputActions.onBackspaceSwipeCommit
    val onSpace = softInputActions.onSpace
    val onEnter = softInputActions.onEnter
    val onSet123Page = softInputActions.onSet123Page
    val onOpenSymbol = layoutPanelActions.onOpenSymbol
    val onToggleChineseMode = layoutPanelActions.onToggleChineseMode

    val onTo123 = remember(onSet123Page) { { onSet123Page(true) } }
    val onToAbc = remember(onSet123Page) { { onSet123Page(false) } }
    val onSwipePreview = remember(cb.onSwipeDeleteStepsChange, onBackspaceSwipePreview) {
        { steps: Int ->
            cb.onSwipeDeleteStepsChange(steps)
            onBackspaceSwipePreview(steps)
        }
    }
    val onSwipeCommit = remember(cb.onSwipeDeleteStepsChange, onBackspaceSwipeCommit) {
        { steps: Int ->
            cb.onSwipeDeleteStepsChange(0)
            onBackspaceSwipeCommit(steps)
        }
    }
    val onFullSpacePressed = remember(cb.onSpacePressedChangedForSide) {
        { held: Boolean -> cb.onSpacePressedChangedForSide(0, held) }
    }

    val fullTrackedRawInputActions = remember(softInputActions, cb.onTrackedBackspace, onSwipePreview, onSwipeCommit) {
        softInputActions.copy(
            onBackspace = cb.onTrackedBackspace,
            onBackspaceSwipePreview = onSwipePreview,
            onBackspaceSwipeCommit = onSwipeCommit
        )
    }
    val fullAbcInputActions = remember(softInputActions, cb.onLetterTap, cb.onTrackedBackspace, onSwipePreview, onSwipeCommit) {
        softInputActions.copy(
            onChar = cb.onLetterTap,
            onBackspace = cb.onTrackedBackspace,
            onBackspaceSwipePreview = onSwipePreview,
            onBackspaceSwipeCommit = onSwipeCommit
        )
    }
    val fullGestureActions = remember(cb, onTo123, onFullSpacePressed) {
        SoftAbcGestureActions(
            onLetterLongPressUpper = cb.onLetterLongPressUpper,
            onRecordTouchSample = cb.onRecordTouchSample,
            onSubSymbol = cb.onSubSymbolInput,
            onShiftTap = cb.onShiftTap,
            onShiftLongPress = cb.onShiftLongPress,
            onShiftPressedChanged = cb.onShiftPressedChanged,
            onBackspaceActiveChange = cb.onBackspaceActiveChange,
            onEnterVMode = cb.onEnterVMode,
            onTo123 = onTo123,
            onSpaceLongPress = cb.onSpaceLongPress,
            onSpacePressedChanged = onFullSpacePressed,
            onLangLongPress = cb.onLangLongPress,
            onLongPressStateChange = cb.onLongPressStateChange
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .systemGestureExclusion(),
        verticalArrangement = Arrangement.spacedBy(if (isFloating) 4.dp else if (isCompactPhone) 5.dp else 6.dp)
    ) {
        if (!is123Page && layoutState.inputLanguage == InputLanguage.CHINESE && activeCnLayout == ChineseKeyLayout.T9_9) {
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
                composingState = composingState,
                isComposingActiveState = isComposingActiveState,
                softInputActions = fullTrackedRawInputActions,
                layoutPanelActions = layoutPanelActions,
                gestureActions = fullGestureActions
            )
        } else if (!is123Page && layoutState.inputLanguage == InputLanguage.CHINESE &&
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
                composingState = composingState,
                isComposingActiveState = isComposingActiveState,
                softInputActions = fullTrackedRawInputActions,
                layoutPanelActions = layoutPanelActions,
                gestureActions = fullGestureActions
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
                    letterLongPressMode = letterLongPressMode,
                    showNumberRow = themeSettings.effectiveShowNumberRow(isLandscape),
                    customFlickMap = themeSettings.softKeyFlickMap,
                    bottomRowOrder = themeSettings.effectiveBottomRowOrder(isLandscape),
                    bottomRowHidden = themeSettings.effectiveBottomRowHidden(isLandscape)
                ),
                isComposingActiveState = isComposingActiveState,
                composingRawProvider = composingRawProvider,
                inputLanguage = layoutState.inputLanguage,
                isNoLearningField = layoutState.isNoLearningField,
                enableDynamicHitTarget = themeSettings.enableDynamicKeyHitTarget,
                enableDynamicAutoLearn = themeSettings.enableDynamicKeyHitAutoLearn && !layoutState.isNoLearningField,
                learnedOffsetsProvider = cb.learnedOffsetsProvider,
                isParentTrackpadActive = cfg.isParentTrackpadActive,
                langLabel = langLabel,
                enterLabel = enterLabel,
                softInputActions = fullAbcInputActions,
                layoutPanelActions = layoutPanelActions,
                gestureActions = fullGestureActions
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
                onBackspaceSwipeSteps = onSwipePreview,
                onBackspaceSwipeCommit = onSwipeCommit,
                onOpenSymbol = onOpenSymbol,
                onToAbc = onToAbc,
                onSpace = onSpace,
                onSpaceLongPress = cb.onSpaceLongPress,
                onEnter = onEnter,
                onLongPressStateChange = cb.onLongPressStateChange
            )
        } else {
            FullWidth123Rows(
                palette = palette,
                punct = punctPack,
                numpadLeft = layoutState.softKeyboardNumpadLeft,
                keyHeight = keyHeight,
                keyGap = keyGap,
                langLabel = langLabel,
                enterLabel = enterLabel,
                onText = onText,
                onPairSymbol = onPairSymbol,
                onBackspace = cb.onTrackedBackspace,
                onBackspaceActiveChange = cb.onBackspaceActiveChange,
                onBackspaceSwipeSteps = onSwipePreview,
                onBackspaceSwipeCommit = onSwipeCommit,
                onOpenSymbol = onOpenSymbol,
                onToAbc = onToAbc,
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
