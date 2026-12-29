package com.padkeyext.ime

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.padkeyext.data.input.SmartInputHelper
import com.padkeyext.data.pinyin.ImeCandidate
import com.padkeyext.data.pinyin.ShuangpinScheme
import com.padkeyext.data.prefs.InputLanguage
import com.padkeyext.data.prefs.SoftKeyboardSettingsSlice
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Extracts a concise tone-marked pinyin header for `u`-mode radical candidates
 * (e.g. `"cuàn·jiu·tong..."` -> `"cuàn"`, `"fén/fèn·lin·huo"` -> `"fén/fèn"`).
 * Keeps at most 1-2 readings separated by `/` so candidate chips stay compact,
 * and returns empty when the annotation only contains a bare ASCII radical code.
 */
internal fun formatRadicalTopPinyin(cand: ImeCandidate): String {
    if (!cand.isRadical || cand.annotation.isEmpty()) return ""
    val head = cand.annotation.substringBefore('·').trim()
    if (head.isEmpty()) return ""
    // Guard against bare ASCII radical codes (e.g. "xing·mu") when dictionary pinyin is absent
    if (head.none { it > '\u007F' || it == '/' }) return ""
    val readings = head.split('/').map { it.trim() }.filter { it.isNotEmpty() }
    if (readings.isEmpty()) return ""
    return when {
        readings.size == 1 -> readings[0]
        readings[0].length + readings[1].length + 1 <= 11 -> "${readings[0]}/${readings[1]}"
        else -> readings[0]
    }
}

/**
 * Sanitizes candidate text for single-line candidate chips (soft top bar & hardware bar):
 * - Multiline text (e.g. ASCII art / multiline custom phrases) collapses to `"[画]${annotation}"`
 *   when annotated, or the first non-blank line otherwise.
 * - Leading half-width/full-width whitespace (`' '`, `'\t'`, `'\u3000'`) is trimmed for display only
 *   (leaving [ImeCandidate.commitText] completely intact).
 */
internal fun formatSingleLineCandidateDisplay(cand: ImeCandidate): String {
    val raw = cand.text
    if (raw.isEmpty()) return raw
    val isLeadingSpace: (Char) -> Boolean = { ch -> ch == ' ' || ch == '\t' || ch == '\u3000' || ch.isWhitespace() }
    if (raw.contains('\n') || raw.contains('\r')) {
        val ann = cand.annotation.trimStart(isLeadingSpace)
        if (ann.isNotEmpty()) {
            return if (ann.startsWith("[画]")) ann else "[画]$ann"
        }
        val firstNonBlank = raw.lineSequence()
            .map { it.trimStart(isLeadingSpace) }
            .firstOrNull { it.isNotEmpty() }
        return firstNonBlank ?: raw.replace('\r', ' ').replace('\n', ' ').trimStart(isLeadingSpace)
    }
    if (!isLeadingSpace(raw[0])) return raw
    val trimmed = raw.trimStart(isLeadingSpace)
    return trimmed.ifEmpty { raw }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SoftTopBarCandidateChip(
    cand: ImeCandidate,
    selected: Boolean,
    textColor: Color,
    subTextColor: Color,
    bgColor: Color,
    fontSize: TextUnit,
    horizontalPad: Dp,
    verticalPad: Dp,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val radicalPinyin = formatRadicalTopPinyin(cand)
    val displayText = formatSingleLineCandidateDisplay(cand)
    val chipModifier = Modifier
        .clip(RoundedCornerShape(8.dp))
        .background(bgColor)
        .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    if (radicalPinyin.isNotEmpty()) {
        Column(
            modifier = chipModifier.padding(horizontal = horizontalPad, vertical = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = radicalPinyin,
                fontSize = 8.5.sp,
                color = subTextColor,
                maxLines = 1,
                softWrap = false,
                style = TextStyle(
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                    lineHeight = 9.5.sp
                )
            )
            Text(
                text = displayText,
                fontSize = fontSize,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = textColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                    lineHeight = (fontSize.value + 1.5f).sp
                ),
                modifier = Modifier.widthIn(max = 160.dp)
            )
        }
    } else {
        Text(
            text = displayText,
            fontSize = fontSize,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = textColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
            modifier = chipModifier
                .widthIn(max = 160.dp)
                .padding(horizontal = horizontalPad, vertical = verticalPad)
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SoftTopBarCompactPhone(
    state: SoftKeyboardComposingState,
    settings: SoftKeyboardSettingsSlice,
    palette: SoftKbPalette,
    hideInlinePinyin: Boolean,
    isCandidateGridExpanded: Boolean,
    isGlidingCursor: Boolean,
    candidateActions: ImeCandidateActions,
    softInputActions: ImeSoftInputActions,
    layoutPanelActions: ImeLayoutAndPanelActions,
    topBarLocalActions: SoftTopBarLocalActions
) {
    val onToggleCandidateGrid = topBarLocalActions.onToggleCandidateGrid
    val onSelectCandidate = candidateActions.onSelectCandidate
    val onSetComposingCursor = softInputActions.onSetComposingCursor
    val onForgetCandidate = candidateActions.onForgetCandidate
    val onPinCandidateTop = candidateActions.onPinCandidateTop
    val onDemoteSymbolCandidate = candidateActions.onDemoteSymbolCandidate
    val onBlockSymbolCandidate = candidateActions.onBlockSymbolCandidate
    val onEditSymbolCandidate = candidateActions.onEditSymbolCandidate
    val onDismiss = layoutPanelActions.onDismiss
        val allCandidates = state.candidates
        val candListState = rememberLazyListState()
        var longPressedCandIdx by remember(state.composingRaw, allCandidates.size) { mutableIntStateOf(-1) }
        val hapticOn = LocalSoftHapticEnabled.current
        val view = LocalView.current
        val density = LocalDensity.current
        var pinyinTappedEditing by remember(state.composingRaw.isEmpty()) { mutableStateOf(false) }
        val isEditingPinyin = pinyinTappedEditing || isGlidingCursor || state.composingCursor < state.composingRaw.length
        val floatingPinyinOffsetY = with(density) { (if (isEditingPinyin) (-44) else (-32)).dp.roundToPx() }
        val floatingPinyinOffsetX = with(density) { 4.dp.roundToPx() }

        LaunchedEffect(state.composingRaw) {
            if (allCandidates.isNotEmpty()) candListState.scrollToItem(0)
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp)
        ) {
            // Floating pinyin pill above top-left of candidate bar (hidden when dedicated pinned row is active)
            if (!hideInlinePinyin) {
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
            Popup(
                alignment = Alignment.TopStart,
                offset = IntOffset(floatingPinyinOffsetX, floatingPinyinOffsetY),
                properties = PopupProperties(focusable = false, clippingEnabled = false)
            ) {
                Row(
                    modifier = Modifier
                        .shadow(if (isEditingPinyin) 6.dp else 4.dp, RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp, bottomEnd = 6.dp))
                        .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp, bottomEnd = 6.dp))
                        .background(palette.panelBg)
                        .border(
                            width = if (isEditingPinyin) 1.2.dp else 0.8.dp,
                            color = if (isEditingPinyin) palette.enterBg else palette.borderColor,
                            shape = RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp, bottomEnd = 6.dp)
                        )
                        .padding(
                            horizontal = if (isEditingPinyin) 14.dp else 10.dp,
                            vertical = if (isEditingPinyin) 7.dp else 4.dp
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (state.preEditCommittedText.isNotEmpty()) {
                            Text(
                                text = state.preEditCommittedText,
                                fontSize = if (isEditingPinyin) 22.sp else 15.sp,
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
                            fontSize = if (isEditingPinyin) 22.sp else 15.sp,
                            letterSpacing = if (isEditingPinyin) 2.2.sp else 0.4.sp,
                            textColor = palette.keyText,
                            caretColor = palette.enterBg,
                            composingRaw = state.composingRaw,
                            shuangpinScheme = effectiveSpScheme,
                            shuangpinShowRawKeys = settings.shuangpinDisplayRawKeys,
                            isJapanese = isJapanese,
                            onSetComposingCursor = { pos ->
                                pinyinTappedEditing = true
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
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                }
            }
            }

            // Fixed-height 38dp full-width continuous candidate stream
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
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
                            text = "「${formatSingleLineCandidateDisplay(targetCand)}」",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.keyText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            modifier = Modifier.widthIn(max = 160.dp)
                        )
                        if (targetCand.isSymbol) {
                            SoftToolbarPill("降频", palette) {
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
                                    .padding(horizontal = 9.dp, vertical = 6.dp)
                            )
                            SoftToolbarPill("改触发词", palette, accent = true) {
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
                        SoftToolbarPill("取消", palette) { longPressedCandIdx = -1 }
                    }
                } else {
                    LazyRow(
                        state = candListState,
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        itemsIndexed(allCandidates) { globalIdx, cand ->
                            val selected = globalIdx == state.selectedCandidateIndex
                            SoftTopBarCandidateChip(
                                cand = cand,
                                selected = selected,
                                textColor = if (selected) palette.accentText else palette.keyText,
                                subTextColor = if (selected) palette.accentText.copy(alpha = 0.85f) else palette.subText,
                                bgColor = if (selected) palette.accentBg else Color.Transparent,
                                fontSize = 16.sp,
                                horizontalPad = 10.dp,
                                verticalPad = 6.dp,
                                onClick = { onSelectCandidate(globalIdx) },
                                onLongClick = {
                                    SoftHapticFeedback.perform(view, SoftHapticKind.LONG_PRESS_OR_FLICK)
                                    longPressedCandIdx = globalIdx
                                }
                            )
                        }
                    }
                }
                if (allCandidates.size > 4) {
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
            }
        }
}

/**
 * Continuous thumb micro-trackpad positioned above the split right/left cluster (图一蓝框):
 * - Left edge `‹` & right-inner edge `›`: tap OR hold thumb inside for silky continuous scrolling across all candidates
 * - Center scrub zone: maps thumb X directly onto the currently visible range of the continuous LazyRow; release commits!
 * - Far-right `✕` zone: turns danger red; releasing inside cancels without sending!
 * - Displays live `idx/total` position indicator so you always see how many candidates remain.
 */
@Composable
internal fun CandidateMicroTrackpad(
    allCandidates: List<ImeCandidate>,
    listState: LazyListState,
    palette: SoftKbPalette,
    modifier: Modifier = Modifier,
    onHoverIndexChanged: (Int) -> Unit,
    onCommitIndex: (Int) -> Unit,
    onCancel: () -> Unit
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val hapticEnabled by rememberUpdatedState(LocalSoftHapticEnabled.current)

    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var isTouching by remember { mutableStateOf(false) }
    var hoverZone by remember { mutableIntStateOf(0) } // -1 scroll left, 0 scrub, +1 scroll right, 2 cancel
    var hoveredIdx by remember { mutableIntStateOf(-1) }

    val latestItems by rememberUpdatedState(allCandidates)
    val latestOnHover by rememberUpdatedState(onHoverIndexChanged)
    val latestOnCommit by rememberUpdatedState(onCommitIndex)
    val latestOnCancel by rememberUpdatedState(onCancel)

    val scrollZoneW = with(density) { 22.dp.toPx() }
    val cancelZoneW = with(density) { 28.dp.toPx() }
    val tapScrollPx = with(density) { 120.dp.toPx() }
    val holdScrollStepPx = with(density) { 11.dp.toPx() }

    val shape = RoundedCornerShape(9.dp)
    val bgColor = when {
        isTouching && hoverZone == 2 -> palette.dangerBg
        isTouching -> palette.accentBg
        else -> palette.keyBg
    }
    val borderColor = when {
        isTouching && hoverZone == 2 -> palette.dangerText.copy(alpha = 0.7f)
        isTouching -> palette.enterBg
        else -> palette.borderColor
    }

    Box(
        modifier = modifier
            .clip(shape)
            .background(bgColor)
            .border(1.dp, borderColor, shape)
            .onSizeChanged { boxSize = it }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val down = awaitFirstDown(requireUnconsumed = true)
                        isTouching = true
                        var activeZone = 0
                        var lastGlobalIdx = -1
                        var scrollRepeatJob: Job? = null

                        fun stopAutoScroll() {
                            scrollRepeatJob?.cancel()
                            scrollRepeatJob = null
                        }

                        fun startContinuousScroll(dir: Int) {
                            stopAutoScroll()
                            scrollRepeatJob = scope.launch {
                                listState.scrollBy(dir * tapScrollPx)
                                SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                delay(220L)
                                while (isTouching) {
                                    listState.scrollBy(dir * holdScrollStepPx)
                                    delay(20L)
                                }
                            }
                        }

                        fun updatePosition(x: Float) {
                            val w = boxSize.width.toFloat().coerceAtLeast(1f)
                            val cancelStart = (w - cancelZoneW).coerceAtLeast(w * 0.76f)
                            val nextStart = (cancelStart - scrollZoneW).coerceAtLeast(w * 0.58f)
                            val prevEnd = scrollZoneW.coerceAtMost(w * 0.22f)

                            when {
                                x >= cancelStart -> {
                                    if (activeZone != 2) {
                                        stopAutoScroll()
                                        activeZone = 2
                                        hoverZone = 2
                                        hoveredIdx = -1
                                        latestOnHover(-1)
                                        SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                    }
                                }
                                x <= prevEnd -> {
                                    if (activeZone != -1) {
                                        activeZone = -1
                                        hoverZone = -1
                                        hoveredIdx = -1
                                        latestOnHover(-1)
                                        startContinuousScroll(-1)
                                    }
                                }
                                x >= nextStart -> {
                                    if (activeZone != 1) {
                                        activeZone = 1
                                        hoverZone = 1
                                        hoveredIdx = -1
                                        latestOnHover(-1)
                                        startContinuousScroll(+1)
                                    }
                                }
                                else -> {
                                    if (activeZone != 0) {
                                        stopAutoScroll()
                                        activeZone = 0
                                        hoverZone = 0
                                    }
                                    val total = latestItems.size
                                    if (total > 0) {
                                        val vis = listState.layoutInfo.visibleItemsInfo
                                        val visFirst = vis.firstOrNull()?.index?.coerceIn(0, total - 1) ?: 0
                                        val visLast = vis.lastOrNull()?.index?.coerceIn(visFirst, total - 1) ?: (total - 1)
                                        val visCount = (visLast - visFirst + 1).coerceAtLeast(1)
                                        val scrubW = (nextStart - prevEnd).coerceAtLeast(1f)
                                        val frac = ((x - prevEnd) / scrubW).coerceIn(0f, 0.9999f)
                                        val idx = (visFirst + (frac * visCount).toInt()).coerceIn(0, total - 1)
                                        if (idx != lastGlobalIdx) {
                                            lastGlobalIdx = idx
                                            hoveredIdx = idx
                                            latestOnHover(idx)
                                            SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                        }
                                    }
                                }
                            }
                        }

                        updatePosition(down.position.x)

                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Main)
                            val ch = ev.changes.firstOrNull { it.id == down.id }
                            if (ch == null || !ch.pressed) break
                            ch.consume()
                            updatePosition(ch.position.x)
                        }

                        stopAutoScroll()
                        isTouching = false
                        val commitIdx = if (activeZone == 0) lastGlobalIdx else -1
                        hoverZone = 0
                        hoveredIdx = -1
                        if (commitIdx in latestItems.indices) {
                            SoftHapticFeedback.perform(view, SoftHapticKind.CANDIDATE_COMMIT)
                            latestOnCommit(commitIdx)
                        } else {
                            latestOnCancel()
                        }
                    }
                }
            }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(22.dp)
                    .height(34.dp)
                    .background(if (isTouching && hoverZone == -1) palette.enterBg else Color.Transparent),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "‹",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isTouching && hoverZone == -1) palette.enterText else palette.subText,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp),
                contentAlignment = Alignment.Center
            ) {
                val total = allCandidates.size
                val visLast = (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) + 1
                val centerLabel = when {
                    isTouching && hoverZone == 2 -> "松手取消"
                    isTouching && hoverZone == -1 -> "‹ 左滚"
                    isTouching && hoverZone == 1 -> "右滚 ›"
                    isTouching && hoveredIdx in allCandidates.indices -> "${formatSingleLineCandidateDisplay(allCandidates[hoveredIdx])} ${hoveredIdx + 1}/$total"
                    else -> "滑选 $visLast/$total"
                }
                Text(
                    text = centerLabel,
                    fontSize = 11.sp,
                    fontWeight = if (isTouching) FontWeight.SemiBold else FontWeight.Normal,
                    color = when {
                        isTouching && hoverZone == 2 -> palette.dangerText
                        isTouching -> palette.accentText
                        else -> palette.subText
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            }

            Box(
                modifier = Modifier
                    .width(22.dp)
                    .height(34.dp)
                    .background(if (isTouching && hoverZone == 1) palette.enterBg else Color.Transparent),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "›",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isTouching && hoverZone == 1) palette.enterText else palette.subText,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            }

            Box(
                modifier = Modifier
                    .width(28.dp)
                    .height(34.dp)
                    .background(
                        if (isTouching && hoverZone == 2) palette.dangerText.copy(alpha = 0.20f)
                        else palette.fnBg.copy(alpha = 0.65f)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "✕",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isTouching && hoverZone == 2) palette.dangerText else palette.subText,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            }
        }
    }
}
