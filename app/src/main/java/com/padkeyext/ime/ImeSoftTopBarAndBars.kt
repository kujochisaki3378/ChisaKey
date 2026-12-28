package com.padkeyext.ime

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import com.padkeyext.data.input.SmartInputHelper
import com.padkeyext.data.pinyin.ShuangpinScheme
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.InputLanguage
import com.padkeyext.data.prefs.SoftKeyboardSettingsSlice
import com.padkeyext.data.prefs.SoftToolbarItem

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SoftTopBar(
    state: SoftKeyboardComposingState,
    floatingAlign: Int,
    numpadLeft: Boolean,
    settings: SoftKeyboardSettingsSlice,
    palette: SoftKbPalette,
    screenWidthDp: Int,
    isLandscape: Boolean,
    isWideScreen: Boolean,
    isCompactPhone: Boolean,
    hideInlinePinyin: Boolean = false,
    showBottomChin: Boolean,
    isSplit: Boolean,
    isFloating: Boolean,
    is123Page: Boolean,
    isEditPanelOpen: Boolean,
    isQuickSettingsOpen: Boolean = false,
    isCandidateGridExpanded: Boolean = false,
    isGlidingCursor: Boolean,
    isSelecting2D: Boolean,
    isSelecting2DDelete: Boolean = false,
    swipeDeleteSteps: Int,
    statusBanner: String,
    splitHalfPercent: Int,
    candidateActions: ImeCandidateActions,
    softInputActions: ImeSoftInputActions,
    layoutPanelActions: ImeLayoutAndPanelActions,
    topBarLocalActions: SoftTopBarLocalActions
) {
    // Wave A2 aliases: body below is byte-identical to the previous lambda-parameter version.
    val onToggleCandidateGrid = topBarLocalActions.onToggleCandidateGrid; val onToggleT9 = softInputActions.onToggleT9
    val onSelectCandidate = candidateActions.onSelectCandidate; val onDismissSuggestions = candidateActions.onDismissSuggestions
    val onSetComposingCursor = softInputActions.onSetComposingCursor; val onForgetCandidate = candidateActions.onForgetCandidate
    val onPinCandidateTop = candidateActions.onPinCandidateTop; val onDemoteSymbolCandidate = candidateActions.onDemoteSymbolCandidate
    val onBlockSymbolCandidate = candidateActions.onBlockSymbolCandidate; val onEditSymbolCandidate = candidateActions.onEditSymbolCandidate
    val onPrevPage = candidateActions.onPrevPage; val onNextPage = candidateActions.onNextPage
    val onUndo = softInputActions.onUndo; val onUndoClipboardPaste = softInputActions.onUndoClipboardPaste
    val onQuickSelectionAction = topBarLocalActions.onQuickSelectionAction; val onCommitRecentClip = softInputActions.onCommitRecentClip
    val onDismissRecentClip = softInputActions.onDismissRecentClip; val onToggleSplit = layoutPanelActions.onToggleSplit
    val onToggleNumpadSide = layoutPanelActions.onToggleNumpadSide; val onAdjustSplitWidth = layoutPanelActions.onAdjustSplitWidth
    val onToggleEditPanel = topBarLocalActions.onToggleEditPanel; val onToggleQuickSettings = topBarLocalActions.onToggleQuickSettings
    val onToggleFloating = layoutPanelActions.onToggleFloating
    val onCycleFloatingAlign = layoutPanelActions.onCycleFloatingAlign; val onCycleHeight = layoutPanelActions.onCycleHeight
    val onFloatingDrag = layoutPanelActions.onFloatingDrag; val onFloatingDragEnd = layoutPanelActions.onFloatingDragEnd
    val onOpenClipboard = layoutPanelActions.onOpenClipboard; val onOpenEmoji = layoutPanelActions.onOpenEmoji
    val onOpenSettings = layoutPanelActions.onOpenSettings
    val onSwitchIme = layoutPanelActions.onSwitchIme; val onDismiss = layoutPanelActions.onDismiss
    if (isQuickSettingsOpen) {
        SoftQuickSettingsTopBar(
            palette = palette,
            isLandscape = isLandscape,
            isCompactPhone = isCompactPhone,
            onOpenAllSettings = {
                onToggleQuickSettings()
                onOpenSettings()
            },
            onClose = onToggleQuickSettings
        )
        return
    }
    // Dedicated phone composing bar: fixed 38dp height (ZERO input-box jumping!),
    // with pinyin floating in a sleek Popup tab directly above the top-left of the candidate strip (图一 style)!
    // Keep visible during cursor glide so user can watch the `|` caret move inside the pinyin!
    if (isCompactPhone && (swipeDeleteSteps == 0 || hideInlinePinyin) && !isSelecting2D &&
        state.composingRaw.isNotEmpty() && !isEditPanelOpen
    ) {
        SoftTopBarCompactPhone(
            state = state,
            settings = settings,
            palette = palette,
            hideInlinePinyin = hideInlinePinyin,
            isCandidateGridExpanded = isCandidateGridExpanded,
            isGlidingCursor = isGlidingCursor,
            candidateActions = candidateActions,
            softInputActions = softInputActions,
            layoutPanelActions = layoutPanelActions,
            topBarLocalActions = topBarLocalActions
        )
        return
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (swipeDeleteSteps > 0 && !(hideInlinePinyin && state.composingRaw.isNotEmpty())) {
            if (state.composingRaw.isNotEmpty()) {
                val rawDisplay = state.composingDisplay.ifEmpty { state.composingRaw }
                val effectiveSpScheme = if (state.inputLanguage == InputLanguage.CHINESE) {
                    settings.shuangpinScheme
                } else {
                    ShuangpinScheme.OFF
                }
                val isJapanese = state.inputLanguage == InputLanguage.JAPANESE
                val caretOffset = SmartInputHelper.mapRawCursorToDisplayIndex(
                    display = rawDisplay,
                    rawCursor = state.composingCursor,
                    rawInput = state.composingRaw,
                    shuangpinScheme = effectiveSpScheme,
                    shuangpinShowRawKeys = settings.shuangpinDisplayRawKeys,
                    isJapanese = isJapanese
                ).coerceIn(0, rawDisplay.length)
                val delCount = state.composingSwipeDeleteCount.coerceIn(0, state.composingCursor)
                val delStartDisp = if (delCount > 0) {
                    SmartInputHelper.mapRawCursorToDisplayIndex(
                        display = rawDisplay,
                        rawCursor = (state.composingCursor - delCount).coerceAtLeast(0),
                        rawInput = state.composingRaw,
                        shuangpinScheme = effectiveSpScheme,
                        shuangpinShowRawKeys = settings.shuangpinDisplayRawKeys,
                        isJapanese = isJapanese
                    ).coerceIn(0, caretOffset)
                } else -1
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.dangerBg.copy(alpha = 0.55f))
                        .border(1.dp, palette.dangerText.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    BlinkingComposingText(
                        rawDisplay = rawDisplay,
                        composingRawLength = state.composingRaw.length,
                        caretOffset = caretOffset,
                        fontSize = 16.sp,
                        letterSpacing = 0.6.sp,
                        textColor = palette.accentText,
                        caretColor = palette.enterBg,
                        deleteHighlightStartDisplay = delStartDisp,
                        deleteHighlightEndDisplay = if (delCount > 0) caretOffset else -1,
                        dangerBg = palette.dangerBg,
                        dangerText = palette.dangerText,
                        composingRaw = state.composingRaw,
                        isJapanese = isJapanese,
                        onSetComposingCursor = {}
                    )
                    Text(
                        text = if (delCount > 0) "松手删 ${delCount} 字 · 右滑微调" else "已取消（右滑）",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.dangerText,
                        maxLines = 1,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
            } else {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "◀  左滑批量删（已选 ${swipeDeleteSteps} 段 · 右滑取消）",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.dangerText,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(palette.dangerBg)
                            .padding(horizontal = 14.dp, vertical = 5.dp)
                    )
                }
            }
            return@Row
        }

        if (isSelecting2D) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    text = if (isSelecting2DDelete) {
                        "◀ ▲ ▼ ▶  跨行选择删除（上下跨行 / 松手删除）"
                    } else {
                        "◀ ▲ ▼ ▶  2D 批量选区中（上下跨行 / 松手出复制剪切）"
                    },
                    fontSize = 12.sp,
                    fontWeight = if (isSelecting2DDelete) FontWeight.Medium else FontWeight.SemiBold,
                    color = if (isSelecting2DDelete) palette.dangerText else palette.enterText,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (isSelecting2DDelete) palette.dangerBg else palette.enterBg)
                        .padding(horizontal = 14.dp, vertical = 5.dp)
                )
            }
            return@Row
        }

        if (isGlidingCursor && state.composingRaw.isEmpty()) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    text = "◀ ▲ ▼ ▶  2D 光标触控板（上下跨行 / 左右微调）",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.accentText,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.accentBg)
                        .padding(horizontal = 14.dp, vertical = 5.dp)
                )
            }
            return@Row
        }

        if (state.composingRaw.isNotEmpty() && !isEditPanelOpen) {
            val allCandidates = state.candidates
            val candListState = rememberLazyListState()
            var scrubHighlightIdx by remember(state.composingRaw, allCandidates.size) {
                mutableIntStateOf(-1)
            }
            var longPressedCandIdx by remember(state.composingRaw, allCandidates.size) {
                mutableIntStateOf(-1)
            }

            // Reset continuous scroll to start whenever composing pinyin changes
            LaunchedEffect(state.composingRaw) {
                if (allCandidates.isNotEmpty()) {
                    candListState.scrollToItem(0)
                }
            }

            // Long-press candidate menu (Forget learned word / Pin to #1)
            if (longPressedCandIdx in allCandidates.indices) {
                val targetCand = allCandidates[longPressedCandIdx]
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "「${targetCand.text}」",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.keyText,
                        maxLines = 1,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                    if (targetCand.isSymbol) {
                        SoftToolbarPill("降低频率", palette) {
                            val idx = longPressedCandIdx
                            longPressedCandIdx = -1
                            onDemoteSymbolCandidate(idx)
                        }
                        Text(
                            text = "屏蔽联想",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.dangerText,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(palette.dangerBg)
                                .clickable {
                                    val idx = longPressedCandIdx
                                    longPressedCandIdx = -1
                                    onBlockSymbolCandidate(idx)
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                        SoftToolbarPill("编辑触发词", palette, accent = true) {
                            val idx = longPressedCandIdx
                            longPressedCandIdx = -1
                            onEditSymbolCandidate(idx)
                        }
                    } else {
                        Text(
                            text = "忘词删除",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.dangerText,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(palette.dangerBg)
                                .clickable {
                                    val idx = longPressedCandIdx
                                    longPressedCandIdx = -1
                                    onForgetCandidate(idx)
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                        SoftToolbarPill("置顶首位", palette, accent = true) {
                            val idx = longPressedCandIdx
                            longPressedCandIdx = -1
                            onPinCandidateTop(idx)
                        }
                    }
                    SoftToolbarPill("✕ 取消", palette) {
                        longPressedCandIdx = -1
                    }
                }
                SoftToolbarPill("⌄", palette, onClick = onDismiss)
                return@Row
            }

            val showMicroTrackpad = isSplit && settings.effectiveEnableCandidateTrackpad(isLandscape) && allCandidates.isNotEmpty()
            val maxAllowedW = ((screenWidthDp * splitHalfPercent / 100f) - 24f).coerceAtLeast(AppPrefs.MIN_CANDIDATE_TRACKPAD_WIDTH_DP.toFloat())
            val trackpadWidthDp = settings.effectiveCandidateTrackpadWidthDp(isLandscape)
                .toFloat()
                .coerceIn(AppPrefs.MIN_CANDIDATE_TRACKPAD_WIDTH_DP.toFloat(), maxAllowedW.coerceAtMost(AppPrefs.MAX_CANDIDATE_TRACKPAD_WIDTH_DP.toFloat()))
                .dp

            val microTrackpadSlot: @Composable () -> Unit = {
                CandidateMicroTrackpad(
                    allCandidates = allCandidates,
                    listState = candListState,
                    palette = palette,
                    modifier = Modifier
                        .width(trackpadWidthDp)
                        .height(34.dp),
                    onHoverIndexChanged = { scrubHighlightIdx = it },
                    onCommitIndex = { globalIdx ->
                        scrubHighlightIdx = -1
                        onSelectCandidate(globalIdx)
                    },
                    onCancel = { scrubHighlightIdx = -1 }
                )
            }

            if (showMicroTrackpad && settings.effectiveCandidateTrackpadOnLeft(isLandscape)) {
                microTrackpadSlot()
            }

            // Isolated blinking pinyin pill (hidden when dedicated pinned pinyin row is active!)
            if (!hideInlinePinyin) {
            var tabletPinyinTappedEditing by remember(state.composingRaw.isEmpty()) { mutableStateOf(false) }
            val isEditingTabletPinyin = tabletPinyinTappedEditing || isGlidingCursor || state.composingCursor < state.composingRaw.length
            val rawDisplay = state.composingDisplay.ifEmpty { state.composingRaw }
            val effectiveSpScheme = if (state.inputLanguage == InputLanguage.CHINESE) {
                settings.shuangpinScheme
            } else {
                ShuangpinScheme.OFF
            }
            val isJapanese = state.inputLanguage == InputLanguage.JAPANESE
            val caretOffset = SmartInputHelper.mapRawCursorToDisplayIndex(
                display = rawDisplay,
                rawCursor = state.composingCursor,
                rawInput = state.composingRaw,
                shuangpinScheme = effectiveSpScheme,
                shuangpinShowRawKeys = settings.shuangpinDisplayRawKeys,
                isJapanese = isJapanese
            ).coerceIn(0, rawDisplay.length)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(7.dp))
                    .background(palette.pillBg)
                    .then(
                        if (isEditingTabletPinyin) {
                            Modifier.border(1.1.dp, palette.enterBg, RoundedCornerShape(7.dp))
                        } else {
                            Modifier
                        }
                    )
                    .padding(
                        horizontal = if (isEditingTabletPinyin) 11.dp else 8.dp,
                        vertical = 5.dp
                    )
            ) {
                if (state.preEditCommittedText.isNotEmpty()) {
                    Text(
                        text = state.preEditCommittedText,
                        fontSize = if (isEditingTabletPinyin) 17.5.sp else 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.keyText,
                        maxLines = 1,
                        softWrap = false,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
                BlinkingComposingText(
                    rawDisplay = rawDisplay,
                    composingRawLength = state.composingRaw.length,
                    caretOffset = caretOffset,
                    fontSize = if (isEditingTabletPinyin) 17.5.sp else 13.sp,
                    textColor = palette.accentText,
                    caretColor = palette.enterBg,
                    composingRaw = state.composingRaw,
                    shuangpinScheme = effectiveSpScheme,
                    shuangpinShowRawKeys = settings.shuangpinDisplayRawKeys,
                    isJapanese = isJapanese,
                    onSetComposingCursor = { pos ->
                        tabletPinyinTappedEditing = true
                        onSetComposingCursor(pos)
                    }
                )
            }
            if (isGlidingCursor) {
                Text(
                    text = "◀▶",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.accentText,
                    maxLines = 1,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            } else if (state.composingHint.isNotEmpty()) {
                Text(
                    text = "→${state.composingHint}",
                    fontSize = 11.sp,
                    color = palette.subText,
                    maxLines = 1,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            } else if (state.cloudStatusHint.isNotEmpty()) {
                Text(
                    text = "☁ ${state.cloudStatusHint}",
                    fontSize = 10.5.sp,
                    color = palette.dangerText,
                    maxLines = 1,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(palette.dangerBg.copy(alpha = 0.7f))
                        .padding(horizontal = 5.dp, vertical = 2.dp)
                )
            }
            }

            val topBarView = LocalView.current
            // Continuous horizontal candidate stream (all candidates, no rigid pages!)
            LazyRow(
                state = candListState,
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                itemsIndexed(allCandidates) { globalIdx, cand ->
                    val selected = if (scrubHighlightIdx >= 0) {
                        globalIdx == scrubHighlightIdx
                    } else {
                        globalIdx == state.selectedCandidateIndex
                    }
                    Text(
                        text = cand.text,
                        fontSize = 15.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) {
                            if (scrubHighlightIdx >= 0) palette.enterText else palette.accentText
                        } else {
                            palette.keyText
                        },
                        maxLines = 1,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (selected) {
                                    if (scrubHighlightIdx >= 0) palette.enterBg else palette.accentBg
                                } else {
                                    Color.Transparent
                                }
                            )
                            .combinedClickable(
                                onClick = {
                                    SoftHapticFeedback.perform(topBarView, SoftHapticKind.CANDIDATE_COMMIT)
                                    onSelectCandidate(globalIdx)
                                },
                                onLongClick = {
                                    SoftHapticFeedback.perform(topBarView, SoftHapticKind.LONG_PRESS_OR_FLICK)
                                    longPressedCandIdx = globalIdx
                                }
                            )
                            .padding(horizontal = 9.dp, vertical = 5.dp)
                    )
                }
            }

            if (showMicroTrackpad && !settings.effectiveCandidateTrackpadOnLeft(isLandscape)) {
                microTrackpadSlot()
            }
            if (allCandidates.size > 5) {
                Text(
                    text = if (isCandidateGridExpanded) "⌃" else "⌄",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isCandidateGridExpanded) palette.accentText else palette.pillText,
                    maxLines = 1,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isCandidateGridExpanded) palette.accentBg else palette.pillBg)
                        .clickable(onClick = onToggleCandidateGrid)
                        .padding(horizontal = 13.dp, vertical = 7.dp)
                )
            } else {
                SoftToolbarPill("收起", palette, onClick = onDismiss)
            }
        } else if (state.candidates.isNotEmpty() && !isEditPanelOpen) {
            // Clean bare post-delete correction / next-word prediction candidates
            // Always keep Undo pills visible on the left so post-delete correction NEVER hides Undo!
            if (state.canUndoSoftDelete) {
                SoftToolbarPill("↶ 撤销", palette, accent = true, compact = isCompactPhone, onClick = onUndo)
            }
            if (state.canUndoClipboardPaste) {
                SoftToolbarPill("↶ 撤回输出", palette, accent = true, compact = isCompactPhone, onClick = onUndoClipboardPaste)
            }
            val isCorrection = state.candidateStripMode == CandidateStripMode.DELETE_CORRECTION
            val predListState = rememberLazyListState()
            LaunchedEffect(state.candidates) {
                if (state.candidates.isNotEmpty()) predListState.scrollToItem(0)
            }
            LazyRow(
                state = predListState,
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                itemsIndexed(state.candidates) { idx, cand ->
                    Text(
                        text = cand.text,
                        fontSize = if (isCompactPhone) 16.sp else 15.sp,
                        fontWeight = if (idx == 0 && isCorrection) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (idx == 0 && isCorrection) palette.accentText else palette.keyText,
                        maxLines = 1,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (idx == 0 && isCorrection) palette.accentBg else Color.Transparent)
                            .clickable { onSelectCandidate(idx) }
                            .padding(horizontal = 9.dp, vertical = 5.dp)
                    )
                }
            }
            SoftToolbarPill("✕", palette, onClick = onDismissSuggestions)
            SoftToolbarPill("收起", palette, onClick = onDismiss)
        } else if (state.hasActiveSoftSelection && !isEditPanelOpen) {
            // Post-2D-Selection Quick Action Bar
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SoftToolbarPill("复制", palette, accent = true) { onQuickSelectionAction(SoftEditAction.COPY) }
                SoftToolbarPill("剪切", palette, accent = true) { onQuickSelectionAction(SoftEditAction.CUT) }
                Text(
                    text = "删除",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.dangerText,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.dangerBg)
                        .clickable { onQuickSelectionAction(SoftEditAction.DELETE) }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
                SoftToolbarPill("全选", palette) { onQuickSelectionAction(SoftEditAction.SELECT_ALL) }
                SoftToolbarPill("✕", palette) { onQuickSelectionAction(SoftEditAction.CLEAR_SELECTION) }
            }
            SoftToolbarPill("收起", palette, onClick = onDismiss)
        } else {
            // Customizable Idle Toolbar + Optional One-Shot Recent Clipboard Pill
            val hidden = settings.softToolbarHidden
            val orderedVisible = settings.softToolbarOrder.filterNot { it in hidden }.filter { id ->
                when (id) {
                    SoftToolbarItem.SPLIT.id -> !isFloating && !is123Page && isWideScreen
                    SoftToolbarItem.T9.id -> !isSplit && !is123Page && state.inputLanguage == InputLanguage.CHINESE
                    SoftToolbarItem.WIDTH.id -> isSplit && !isEditPanelOpen && !isFloating
                    SoftToolbarItem.HEIGHT.id, SoftToolbarItem.FLOATING.id -> !isFloating
                    else -> true
                }
            }

            @Composable
            fun renderToolbarItem(id: String) {
                when (id) {
                    SoftToolbarItem.SPLIT.id -> SoftToolbarPill(
                        label = if (isSplit) "◫ 合拢" else "◫ 分体",
                        palette = palette,
                        compact = isCompactPhone,
                        onClick = onToggleSplit
                    )
                    SoftToolbarItem.T9.id -> {
                        val curLayout = settings.effectiveChineseKeyLayout(isLandscape)
                        SoftToolbarPill(
                            label = curLayout.shortLabel,
                            palette = palette,
                            accent = curLayout != ChineseKeyLayout.QWERTY_26,
                            compact = isCompactPhone,
                            onClick = onToggleT9
                        )
                    }
                    SoftToolbarItem.CLIPBOARD.id -> SoftToolbarPill("剪贴板", palette, compact = isCompactPhone, onClick = onOpenClipboard)
                    SoftToolbarItem.EMOJI.id -> SoftToolbarPill("表情", palette, compact = isCompactPhone, onClick = onOpenEmoji)
                    SoftToolbarItem.EDIT.id -> SoftToolbarPill(
                        label = if (isEditPanelOpen) "返回" else "编辑",
                        palette = palette,
                        accent = isEditPanelOpen,
                        compact = isCompactPhone,
                        onClick = onToggleEditPanel
                    )
                    SoftToolbarItem.WIDTH.id -> Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.pillBg),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "－",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.pillText,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            modifier = Modifier
                                .clickable { onAdjustSplitWidth(-2) }
                                .padding(horizontal = 7.dp, vertical = 6.dp)
                        )
                        Text(
                            text = "宽${splitHalfPercent}%",
                            fontSize = 11.sp,
                            color = palette.subText,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            modifier = Modifier.padding(horizontal = 2.dp)
                        )
                        Text(
                            text = "＋",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.pillText,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            modifier = Modifier
                                .clickable { onAdjustSplitWidth(+2) }
                                .padding(horizontal = 7.dp, vertical = 6.dp)
                        )
                    }
                    SoftToolbarItem.HEIGHT.id -> SoftToolbarPill("高度", palette, compact = isCompactPhone, onClick = onCycleHeight)
                    SoftToolbarItem.FLOATING.id -> SoftToolbarPill("悬浮", palette, compact = isCompactPhone, onClick = onToggleFloating)
                    SoftToolbarItem.SETTINGS.id -> SoftToolbarPill(
                        label = if (isQuickSettingsOpen) "返回" else "设置",
                        palette = palette,
                        accent = isQuickSettingsOpen,
                        compact = isCompactPhone,
                        onClick = onToggleQuickSettings
                    )
                }
            }

            val recentClip = if (settings.enableTopBarClipboardSuggestion && !isEditPanelOpen) {
                state.recentClipSuggestion
            } else null

            val leadBadges: @Composable () -> Unit = {
                if (state.canUndoSoftDelete) {
                    SoftToolbarPill("↶ 撤销", palette, accent = true, onClick = onUndo)
                }
                if (state.canUndoClipboardPaste) {
                    SoftToolbarPill("↶ 撤回输出", palette, accent = true, onClick = onUndoClipboardPaste)
                }
                if (recentClip != null) {
                    val snippet = recentClip.replace('\n', ' ').trim().let {
                        if (it.length > 10) it.take(10) + "…" else it
                    }
                    val clipPillLabel = when (state.recentClipKind) {
                        1 -> "验证码: $recentClip"
                        2 -> "洗链贴: ${recentClip.removePrefix("https://").removePrefix("http://").take(12)}…"
                        else -> "贴: $snippet"
                    }
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.accentBg)
                            .border(0.8.dp, palette.enterBg.copy(alpha = 0.55f), RoundedCornerShape(8.dp)),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = clipPillLabel,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.accentText,
                            maxLines = 1,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            modifier = Modifier
                                .clickable(onClick = onCommitRecentClip)
                                .padding(start = 9.dp, end = 6.dp, top = 5.dp, bottom = 5.dp)
                        )
                        Text(
                            text = "✕",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.subText,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            modifier = Modifier
                                .clickable(onClick = onDismissRecentClip)
                                .padding(start = 2.dp, end = 7.dp, top = 5.dp, bottom = 5.dp)
                        )
                    }
                }
                if (isFloating) {
                    SoftToolbarPill("⤢ 展开", palette, accent = true, onClick = onToggleFloating)
                    SoftToolbarPill(
                        label = when (floatingAlign) {
                            0 -> "靠左"
                            1 -> "居中"
                            else -> "靠右"
                        },
                        palette = palette,
                        onClick = onCycleFloatingAlign
                    )
                } else if (is123Page && !isCompactPhone) {
                    SoftToolbarPill(
                        label = if (numpadLeft) "⇄ 移右" else "⇄ 移左",
                        palette = palette,
                        accent = true,
                        onClick = onToggleNumpadSide
                    )
                }
            }

            if (isSplit && settings.softToolbarAlign == 2) {
                // Split both sides: fixed left buttons stay anchored on left; transient undo/clip pills appear in center gap!
                val splitPoint = (orderedVisible.size + 1) / 2
                val leftItems = orderedVisible.take(splitPoint)
                val rightItems = orderedVisible.drop(splitPoint)
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    leftItems.forEach { renderToolbarItem(it) }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    leadBadges()
                    if (statusBanner.isNotEmpty()) {
                        Text(
                            text = statusBanner,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.accentText,
                            maxLines = 1,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(palette.accentBg)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    rightItems.forEach { renderToolbarItem(it) }
                }
            } else {
                // Place transient undo/clip pills on the opposite (empty) side of toolbar alignment
                // so fixed toolbar buttons NEVER shift position and cause mistaps:
                // - Right-aligned (1): leadBadges stay on the empty LEFT side.
                // - Left-aligned (0) / Centered (3): fixed buttons stay anchored on the left; leadBadges appear on the empty RIGHT side.
                val badgesOnRight = settings.softToolbarAlign != 1
                if (!badgesOnRight) {
                    leadBadges()
                }
                BoxWithConstraints(modifier = Modifier.weight(1f)) {
                    val minScrollW = maxWidth
                    val pillGap = if (isCompactPhone) 3.5.dp else 5.dp
                    Row(
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState())
                            .widthIn(min = minScrollW),
                        horizontalArrangement = when (settings.softToolbarAlign) {
                            1 -> Arrangement.spacedBy(pillGap, Alignment.End)
                            3 -> Arrangement.spacedBy(pillGap, Alignment.CenterHorizontally)
                            else -> Arrangement.spacedBy(pillGap, Alignment.Start)
                        },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        orderedVisible.forEach { renderToolbarItem(it) }
                        if (statusBanner.isNotEmpty()) {
                            Text(
                                text = statusBanner,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = palette.accentText,
                                maxLines = 1,
                                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(palette.accentBg)
                                    .padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
                if (badgesOnRight) {
                    leadBadges()
                }
            }

            if (!showBottomChin) {
                SoftToolbarPill("切换", palette, compact = isCompactPhone, onClick = onSwitchIme)
            }
            SoftToolbarPill("收起", palette, compact = isCompactPhone, onClick = onDismiss)
        }
    }
}
