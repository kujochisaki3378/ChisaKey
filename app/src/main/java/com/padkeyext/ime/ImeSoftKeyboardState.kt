package com.padkeyext.ime

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.IntState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.padkeyext.data.pinyin.ChemFormulaEngine
import com.padkeyext.data.pinyin.ImeCandidate
import com.padkeyext.data.pinyin.ShuangpinScheme
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.InputLanguage
import com.padkeyext.data.prefs.SoftKeyboardSettingsSlice

/**
 * Low-frequency keyboard layout & session state consumed by [ImeSoftKeyboard] and its key grid.
 * Deliberately excludes high-frequency per-keystroke fields (`composingRaw`, `candidates`,
 * `pageIndex`, etc.) so typing never recomposes the 26-key main keyboard area.
 */
@Immutable
data class SoftKeyboardLayoutState(
    val inputLanguage: InputLanguage = InputLanguage.CHINESE,
    val softKeyboardSplitLandscape: Boolean = true,
    val softKeyboardNumpadLeft: Boolean = false,
    val softKeyboardSplitHalfPercent: Int = AppPrefs.DEFAULT_SPLIT_HALF_PERCENT,
    val softKeyboardHeightLevel: Int = 1,
    val softKeyboardFloating: Boolean = false,
    val softKeyboardFloatingAlign: Int = 2,
    val softEnterLabel: String = "↵",
    val isNumericField: Boolean = false,
    val isSoft123Page: Boolean = false,
    val isNoLearningField: Boolean = false,
    val inputSessionId: Int = 0,
    val englishAutoCapRequested: Boolean = false,
    val englishAutoCapCapsLock: Boolean = false
)

/**
 * High-frequency composing, candidate, and transient toolbar state read ONLY inside isolated
 * top-bar, pinned-pinyin, auxiliary-strip, expanded-grid, and T9/compact syllable slots.
 */
@Immutable
data class SoftKeyboardComposingState(
    val inputLanguage: InputLanguage = InputLanguage.CHINESE,
    val composingRaw: String = "",
    val composingDisplay: String = "",
    val composingHint: String = "",
    val cloudStatusHint: String = "",
    val composingCursor: Int = 0,
    val composingSwipeDeleteCount: Int = 0,
    val candidates: List<ImeCandidate> = emptyList(),
    val candidateStripMode: CandidateStripMode = CandidateStripMode.COMPOSING,
    val selectedCandidateIndex: Int = 0,
    val pageIndex: Int = 0,
    val canUndoSoftDelete: Boolean = false,
    val canUndoClipboardPaste: Boolean = false,
    val hasActiveSoftSelection: Boolean = false,
    val recentClipSuggestion: String? = null,
    val recentClipKind: Int = 0,
    val t9SyllableOptions: List<String> = emptyList(),
    val t9LockedSyllable: String? = null,
    val t9LockedSyllables: List<String> = emptyList(),
    val inlineLexiconDraft: InlineLexiconDraft? = null,
    val preEditCommittedText: String = ""
)

internal fun ImeUiState.toSoftKeyboardLayoutState(): SoftKeyboardLayoutState =
    SoftKeyboardLayoutState(
        inputLanguage = inputLanguage,
        softKeyboardSplitLandscape = softKeyboardSplitLandscape,
        softKeyboardNumpadLeft = softKeyboardNumpadLeft,
        softKeyboardSplitHalfPercent = softKeyboardSplitHalfPercent,
        softKeyboardHeightLevel = softKeyboardHeightLevel,
        softKeyboardFloating = softKeyboardFloating,
        softKeyboardFloatingAlign = softKeyboardFloatingAlign,
        softEnterLabel = softEnterLabel,
        isNumericField = isNumericField,
        isSoft123Page = isSoft123Page,
        isNoLearningField = isNoLearningField,
        inputSessionId = inputSessionId,
        englishAutoCapRequested = englishAutoCapRequested,
        englishAutoCapCapsLock = englishAutoCapCapsLock
    )

internal fun ImeUiState.toSoftKeyboardComposingState(): SoftKeyboardComposingState =
    SoftKeyboardComposingState(
        inputLanguage = inputLanguage,
        composingRaw = composingRaw,
        composingDisplay = composingDisplay,
        composingHint = composingHint,
        cloudStatusHint = cloudStatusHint,
        composingCursor = composingCursor,
        composingSwipeDeleteCount = composingSwipeDeleteCount,
        candidates = candidates,
        candidateStripMode = candidateStripMode,
        selectedCandidateIndex = selectedCandidateIndex,
        pageIndex = pageIndex,
        canUndoSoftDelete = canUndoSoftDelete,
        canUndoClipboardPaste = canUndoClipboardPaste,
        hasActiveSoftSelection = hasActiveSoftSelection,
        recentClipSuggestion = recentClipSuggestion,
        recentClipKind = recentClipKind,
        t9SyllableOptions = t9SyllableOptions,
        t9LockedSyllable = t9LockedSyllable,
        t9LockedSyllables = t9LockedSyllables,
        inlineLexiconDraft = inlineLexiconDraft,
        preEditCommittedText = preEditCommittedText
    )

@Composable
internal fun SoftInlineLexiconSlot(
    composingState: State<SoftKeyboardComposingState>,
    isCompactPhone: Boolean,
    palette: ResolvedKeyboardPalette,
    onGlideMove: (Int) -> Unit,
    inlineLexiconActions: ImeInlineLexiconActions
) {
    composingState.value.inlineLexiconDraft?.let { draft ->
        InlineLexiconEditorBar(
            draft = draft,
            isCompactPhone = isCompactPhone,
            palette = palette,
            onCycleCategory = inlineLexiconActions.onCycleCategory,
            onSelectField = inlineLexiconActions.onSelectField,
            onGlideMove = onGlideMove,
            onSave = inlineLexiconActions.onSaveDraft,
            onCancel = inlineLexiconActions.onCancelDraft
        )
    }
}

@Composable
internal fun SoftTopStripSlot(
    composingState: State<SoftKeyboardComposingState>,
    statusBannerState: State<String>,
    swipeDeleteStepsState: IntState,
    layoutState: SoftKeyboardLayoutState,
    settings: SoftKeyboardSettingsSlice,
    palette: ResolvedKeyboardPalette,
    screenWidthDp: Int,
    isLandscape: Boolean,
    isWideScreen: Boolean,
    isCompactPhone: Boolean,
    showBottomChin: Boolean,
    isSplit: Boolean,
    isFloating: Boolean,
    is123Page: Boolean,
    isEditPanelOpen: Boolean,
    isQuickSettingsOpen: Boolean,
    isCandidateGridExpanded: Boolean,
    isGlidingCursor: Boolean,
    isSelecting2D: Boolean,
    isSelecting2DDelete: Boolean,
    splitHalfPercent: Int,
    onShowStatusBanner: (String) -> Unit,
    candidateActions: ImeCandidateActions,
    softInputActions: ImeSoftInputActions,
    layoutPanelActions: ImeLayoutAndPanelActions,
    topBarLocalActions: SoftTopBarLocalActions
) {
    val latestNumpadLeft by rememberUpdatedState(layoutState.softKeyboardNumpadLeft)
    val latestHalfPct by rememberUpdatedState(splitHalfPercent)
    val latestFloatingAlign by rememberUpdatedState(layoutState.softKeyboardFloatingAlign)
    val latestHeightLevel by rememberUpdatedState(layoutState.softKeyboardHeightLevel)
    val latestOnShowBanner by rememberUpdatedState(onShowStatusBanner)

    val topBarCandidateActions = remember(candidateActions) {
        candidateActions.copy(
            onForgetCandidate = { idx ->
                candidateActions.onForgetCandidate(idx)
                latestOnShowBanner("已忘词删除")
            },
            onPinCandidateTop = { idx ->
                candidateActions.onPinCandidateTop(idx)
                latestOnShowBanner("已置顶为首选")
            },
            onDemoteSymbolCandidate = { idx ->
                candidateActions.onDemoteSymbolCandidate(idx)
                latestOnShowBanner("已降低符号联想频率")
            },
            onBlockSymbolCandidate = { idx ->
                candidateActions.onBlockSymbolCandidate(idx)
                latestOnShowBanner("已屏蔽该符号联想")
            }
        )
    }
    val topBarLayoutPanelActions = remember(layoutPanelActions) {
        layoutPanelActions.copy(
            onToggleNumpadSide = {
                layoutPanelActions.onToggleNumpadSide()
                latestOnShowBanner(if (latestNumpadLeft) "九宫格已移至右侧" else "九宫格已移至左侧")
            },
            onAdjustSplitWidth = { delta ->
                layoutPanelActions.onAdjustSplitWidth(delta)
                val nextPct = (latestHalfPct + delta).coerceIn(
                    AppPrefs.MIN_SPLIT_HALF_PERCENT,
                    AppPrefs.MAX_SPLIT_HALF_PERCENT
                )
                latestOnShowBanner("单侧宽度 $nextPct%")
            },
            onCycleFloatingAlign = {
                layoutPanelActions.onCycleFloatingAlign()
                val nextLabel = when ((latestFloatingAlign + 1) % 3) {
                    0 -> "靠左"
                    1 -> "居中"
                    else -> "靠右"
                }
                latestOnShowBanner("浮窗$nextLabel")
            },
            onCycleHeight = {
                layoutPanelActions.onCycleHeight()
                val nextLabel = when ((latestHeightLevel + 1) % 3) {
                    0 -> "紧凑"
                    1 -> "标准"
                    else -> "舒适"
                }
                latestOnShowBanner("键高：$nextLabel")
            }
        )
    }

    val composing = composingState.value
    val usePinnedPinyinRow = settings.effectivePinnedPinyinRow(isLandscape) &&
        composing.composingRaw.isNotEmpty() &&
        !isEditPanelOpen &&
        !isQuickSettingsOpen &&
        !isSelecting2D

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(if (isFloating) 4.dp else 6.dp)
    ) {
        if (usePinnedPinyinRow) {
            val effectiveSpScheme = if (composing.inputLanguage == InputLanguage.CHINESE) {
                settings.shuangpinScheme
            } else {
                ShuangpinScheme.OFF
            }
            SoftPinnedPinyinRow(
                state = composing,
                palette = palette,
                shuangpinScheme = effectiveSpScheme,
                shuangpinDisplayRawKeys = settings.shuangpinDisplayRawKeys,
                isGlidingCursor = isGlidingCursor,
                onSetComposingCursor = softInputActions.onSetComposingCursor
            )
        }

        SoftTopBar(
            state = composing,
            floatingAlign = layoutState.softKeyboardFloatingAlign,
            numpadLeft = layoutState.softKeyboardNumpadLeft,
            settings = settings,
            palette = palette,
            screenWidthDp = screenWidthDp,
            isLandscape = isLandscape,
            isWideScreen = isWideScreen,
            isCompactPhone = isCompactPhone,
            hideInlinePinyin = usePinnedPinyinRow,
            showBottomChin = showBottomChin,
            isSplit = isSplit,
            isFloating = isFloating,
            is123Page = is123Page,
            isEditPanelOpen = isEditPanelOpen,
            isQuickSettingsOpen = isQuickSettingsOpen,
            isCandidateGridExpanded = isCandidateGridExpanded,
            isGlidingCursor = isGlidingCursor,
            isSelecting2D = isSelecting2D,
            isSelecting2DDelete = isSelecting2DDelete,
            swipeDeleteSteps = swipeDeleteStepsState.intValue,
            statusBanner = statusBannerState.value,
            splitHalfPercent = splitHalfPercent,
            candidateActions = topBarCandidateActions,
            softInputActions = softInputActions,
            layoutPanelActions = topBarLayoutPanelActions,
            topBarLocalActions = topBarLocalActions
        )
    }
}

@Composable
internal fun SoftChemVModeStripSlot(
    composingState: State<SoftKeyboardComposingState>,
    palette: ResolvedKeyboardPalette,
    onInsert: (String) -> Unit,
    onSetComposingRaw: (String) -> Unit
) {
    val onExitChem = remember(onSetComposingRaw) { { onSetComposingRaw("") } }
    val composing = composingState.value
    val isChemModeActive = ChemFormulaEngine.isChemModeRaw(composing.composingRaw)
    val isVModeStripActive = !isChemModeActive &&
        composing.inputLanguage == InputLanguage.CHINESE &&
        composing.composingRaw.startsWith("v", ignoreCase = true)
    if (isChemModeActive) {
        ChemQuickOpsStrip(
            palette = palette,
            onInsert = onInsert,
            onExit = onExitChem
        )
    } else if (isVModeStripActive) {
        VModeQuickStrip(
            composingRaw = composing.composingRaw,
            palette = palette,
            onSelectPrefix = onSetComposingRaw
        )
    }
}

@Composable
internal fun SoftExpandedCandidateGridSlot(
    composingState: State<SoftKeyboardComposingState>,
    height: Dp,
    palette: ResolvedKeyboardPalette,
    onSelectCandidate: (Int) -> Unit,
    onCollapse: () -> Unit
) {
    val composing = composingState.value
    val emptyNow = composing.composingRaw.isEmpty() || composing.candidates.isEmpty()
    LaunchedEffect(emptyNow) {
        if (emptyNow) onCollapse()
    }
    if (!emptyNow) {
        ExpandedCandidateGridPanel(
            candidates = composing.candidates,
            selectedIndex = composing.selectedCandidateIndex,
            height = height,
            palette = palette,
            onSelectCandidate = onSelectCandidate,
            onCollapse = onCollapse
        )
    }
}

/**
 * Isolates the Shift / Chinese "分词" key so flipping between idle and composing only recomposes
 * this single key instead of the surrounding 26-key letter grid.
 */
@Composable
internal fun RowScope.SoftShiftOrSegmentKey(
    isComposingActiveState: State<Boolean>,
    isChineseMode: Boolean,
    shiftMode: SoftShiftMode,
    height: Dp,
    weight: Float,
    fixedWidth: Dp? = null,
    palette: SoftKbPalette,
    onInsertApostrophe: () -> Unit,
    onShiftTap: () -> Unit,
    onShiftLongPress: () -> Unit,
    onShiftPressedChanged: (Boolean) -> Unit,
    onLongPressStateChange: (Boolean) -> Unit,
    onPositioned: ((LayoutCoordinates) -> Unit)? = null
) {
    val isCnComposing = isChineseMode && isComposingActiveState.value
    val shiftIcon = when (shiftMode) {
        SoftShiftMode.OFF -> "⇧"
        SoftShiftMode.SINGLE -> "⬆"
        SoftShiftMode.LOCKED -> "⇪"
    }
    val onTap = remember(isCnComposing, onInsertApostrophe, onShiftTap) {
        if (isCnComposing) onInsertApostrophe else onShiftTap
    }
    val onPressed = remember(isCnComposing, onShiftPressedChanged) {
        if (!isCnComposing) {
            onShiftPressedChanged
        } else {
            { held: Boolean -> if (!held) onShiftPressedChanged(false) }
        }
    }
    SoftKeyCap(
        label = if (isCnComposing) "分词" else shiftIcon,
        height = height,
        weight = weight,
        fixedWidth = fixedWidth,
        kind = if (!isCnComposing && shiftMode != SoftShiftMode.OFF) SoftKeyKind.ENTER else SoftKeyKind.FN,
        palette = palette,
        onTap = onTap,
        onLongPress = if (!isCnComposing) onShiftLongPress else null,
        onLongPressStateChange = onLongPressStateChange,
        onPressedChanged = onPressed,
        onPositioned = onPositioned
    )
}

@Composable
internal fun SoftCompactSyllableRowSlot(
    composingState: State<SoftKeyboardComposingState>,
    rowHeight: Dp,
    palette: SoftKbPalette,
    showFallbackNumberRow: Boolean,
    keyHeight: Dp,
    keyGap: Dp,
    onSelectSyllable: (String) -> Unit,
    onText: (String) -> Unit
) {
    val composing = composingState.value
    if (composing.composingRaw.isNotEmpty() &&
        (composing.t9LockedSyllables.isNotEmpty() || composing.t9SyllableOptions.size > 1)
    ) {
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .height(rowHeight),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            itemsIndexed(composing.t9LockedSyllables) { idx, syl ->
                Text(
                    text = "✓ $syl",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.enterText,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(palette.enterBg)
                        .clickable { onSelectSyllable("__unlock__:$idx") }
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                )
            }
            items(composing.t9SyllableOptions) { syl ->
                Text(
                    text = syl,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.accentText,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(palette.accentBg)
                        .clickable { onSelectSyllable(syl) }
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                )
            }
        }
    } else if (showFallbackNumberRow) {
        SoftNumberTopRow(palette = palette, keyHeight = keyHeight, keyGap = keyGap, onText = onText)
    }
}

@Composable
internal fun RowScope.SoftT9SyllableOrPunctColumn(
    composingState: State<SoftKeyboardComposingState>,
    weight: Float,
    palette: SoftKbPalette,
    quickPuncts: List<String>,
    compactStyle: Boolean,
    onT9SelectSyllable: (String) -> Unit,
    onText: (String) -> Unit
) {
    val composing = composingState.value
    val shape = RoundedCornerShape(palette.keyCornerDp)
    LazyColumn(
        modifier = Modifier
            .weight(weight)
            .fillMaxHeight()
            .clip(shape)
            .background(palette.fnBg.copy(alpha = 0.85f))
            .padding(3.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (composing.composingRaw.isNotEmpty() &&
            (composing.t9LockedSyllables.isNotEmpty() || composing.t9SyllableOptions.isNotEmpty())
        ) {
            itemsIndexed(composing.t9LockedSyllables) { idx, syl ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(palette.enterBg)
                        .clickable { onT9SelectSyllable("__unlock__:$idx") },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "✓ $syl",
                        fontSize = if (compactStyle) 12.sp else 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.enterText,
                        maxLines = 1,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
            }
            items(composing.t9SyllableOptions) { syl ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(palette.keyBg.copy(alpha = 0.72f))
                        .clickable { onT9SelectSyllable(syl) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = syl,
                        fontSize = if (compactStyle) 12.5.sp else 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.keyText,
                        maxLines = 1,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
            }
        } else {
            items(quickPuncts) { sym ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (compactStyle) 34.dp else 36.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(palette.keyBg.copy(alpha = 0.65f))
                        .clickable { onText(sym) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = sym,
                        fontSize = if (compactStyle) 14.sp else 15.sp,
                        color = palette.keyText,
                        maxLines = 1,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
            }
        }
    }
}

@Composable
internal fun RowScope.SoftT9Key1(
    isComposingActiveState: State<Boolean>,
    defLbl: String,
    sub: String,
    height: Dp,
    palette: SoftKbPalette,
    enableFlick: Boolean,
    enableLongPress: Boolean,
    onT9Digit: (Char) -> Unit,
    onText: (String) -> Unit,
    onSubSymbol: (String, Boolean) -> Unit,
    onLongPressStateChange: (Boolean) -> Unit
) {
    val isComposing = isComposingActiveState.value
    val onTap = remember(isComposing, onT9Digit, onText) {
        { if (isComposing) onT9Digit('\'') else onText("@") }
    }
    SoftKeyCap(
        label = if (isComposing) "分词" else defLbl,
        subTop = formatSubLabelDisplay(sub),
        height = height,
        weight = 1f,
        kind = SoftKeyKind.FN,
        palette = palette,
        enableFlickUp = enableFlick && sub.isNotEmpty(),
        onTap = onTap,
        onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
        onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
        onLongPressStateChange = onLongPressStateChange
    )
}

@Composable
internal fun RowScope.SoftT9ClearOrCommaKey(
    isComposingActiveState: State<Boolean>,
    commaLabel: String,
    height: Dp,
    palette: SoftKbPalette,
    enableFlick: Boolean,
    enableLongPress: Boolean,
    alwaysLongPressQuestion: Boolean,
    onT9Clear: () -> Unit,
    onText: (String) -> Unit,
    onSubSymbol: (String, Boolean) -> Unit,
    onLongPressStateChange: (Boolean) -> Unit
) {
    if (isComposingActiveState.value) {
        SoftKeyCap("重输", height = height, weight = 1f, kind = SoftKeyKind.FN, palette = palette, onTap = onT9Clear)
    } else {
        SoftKeyCap(
            label = commaLabel,
            subTop = "？",
            height = height,
            weight = 1f,
            kind = SoftKeyKind.FN,
            palette = palette,
            enableFlickUp = enableFlick,
            onTap = { onText(commaLabel) },
            onLongPress = if (alwaysLongPressQuestion || enableLongPress) ({ onSubSymbol("？", false) }) else null,
            onFlickUp = { onSubSymbol("？", true) },
            onLongPressStateChange = onLongPressStateChange
        )
    }
}
