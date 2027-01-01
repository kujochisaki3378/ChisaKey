package com.padkeyext.ui.overlay

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import com.padkeyext.R
import com.padkeyext.ime.SoftHapticFeedback
import com.padkeyext.ime.SoftHapticKind
import kotlin.math.abs
import kotlin.math.hypot
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.padkeyext.data.input.SmartInputHelper
import com.padkeyext.data.pinyin.PinyinDictIndex
import com.padkeyext.ime.ResolvedKeyboardPalette
import com.padkeyext.model.OverlayUiState

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ClipboardSplitContent(
    state: OverlayUiState,
    callbacks: OverlayCallbacks,
    isDockedSoft: Boolean = false,
    palette: ResolvedKeyboardPalette? = null,
    overrideWidthDp: Int? = null,
    phonePreviewExpandedDefault: Boolean = false,
    selectedClipIds: Set<Long> = emptySet(),
    onSelectedClipIdsChange: (Set<Long>) -> Unit = {}
) {
    val items = state.clipboardItems
    val view = LocalView.current
    val density = LocalDensity.current
    val isMultiSelect = selectedClipIds.isNotEmpty()
    val latestSelectedClipIds by rememberUpdatedState(selectedClipIds)
    val latestOnSelectedClipIdsChange by rememberUpdatedState(onSelectedClipIdsChange)
    fun toggleClipSelected(id: Long) {
        val cur = latestSelectedClipIds
        latestOnSelectedClipIdsChange(if (id in cur) cur - id else cur + id)
    }
    if (items.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Image(
                    painter = painterResource(R.drawable.chisa_mascot_sleep),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(if (isDockedSoft) 54.dp else 44.dp)
                        .clip(RoundedCornerShape(12.dp))
                )
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = if (state.clipboardTabIndex == 1) "暂无置顶短语" else "还没有剪贴板记录",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette?.keyText ?: MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (state.clipboardTabIndex == 1) "选中记录后可点「置顶」固定常用文本" else "复制任意文字后会自动出现在这里",
                        fontSize = 11.sp,
                        color = palette?.subText ?: MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        return
    }

    val effectiveWidth = overrideWidthDp ?: state.overlayWidthDp
    val isPhoneCompact = isDockedSoft && effectiveWidth < 600
    val useSplit = if (isDockedSoft) effectiveWidth >= 600 else state.overlayWidthDp >= 540
    val showNumbers = !isDockedSoft && state.query.isEmpty()

    var dockedSelectedIdx by remember(items.size, state.clipboardTabIndex, state.query, isPhoneCompact) {
        mutableIntStateOf(
            if (isPhoneCompact) -1
            else state.selectedIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        )
    }
    var phoneExpandedId by remember(state.clipboardTabIndex, state.query, phonePreviewExpandedDefault) {
        mutableStateOf<Long?>(null)
    }
    var tokenizeClipId by remember(state.clipboardTabIndex, state.query) {
        mutableStateOf<Long?>(null)
    }
    var selectedTokenIndices by remember(tokenizeClipId) {
        mutableStateOf<Set<Int>>(emptySet())
    }
    val activeIdx = if (isDockedSoft) {
        if (isPhoneCompact) {
            if (dockedSelectedIdx in items.indices) dockedSelectedIdx else -1
        } else {
            dockedSelectedIdx.coerceIn(0, items.lastIndex)
        }
    } else {
        state.selectedIndex.coerceIn(0, items.lastIndex)
    }

    val listState = rememberLazyListState()
    LaunchedEffect(state.selectedIndex, items.size) {
        if (!isDockedSoft && state.selectedIndex in items.indices) {
            listState.scrollToItem(state.selectedIndex)
        }
    }

    val itemBgNormal = palette?.keyBg ?: MaterialTheme.colorScheme.surface
    val itemBgSelected = palette?.accentBg ?: MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
    val itemBorderSelected = palette?.enterBg ?: MaterialTheme.colorScheme.primary
    val primaryTextColor = palette?.keyText ?: MaterialTheme.colorScheme.onSurface
    val subTextColor = palette?.subText ?: MaterialTheme.colorScheme.onSurfaceVariant
    val dividerColor = palette?.borderColor ?: MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)

    val swipeOpenPx = with(density) { 30.dp.toPx() }
    val latestCallbacks by rememberUpdatedState(callbacks)

    val isTokenizingAny = tokenizeClipId != null
    val leftPaneWeight = when {
        !useSplit -> 1f
        isDockedSoft && isTokenizingAny -> 0.62f
        isDockedSoft -> 0.58f
        else -> 0.57f
    }
    val rightPaneWeight = (1f - leftPaneWeight).coerceAtLeast(0.36f)

    Row(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(leftPaneWeight)
                .fillMaxHeight()
                .padding(horizontal = if (isDockedSoft) 8.dp else 6.dp, vertical = if (isDockedSoft) 6.dp else 4.dp),
            verticalArrangement = Arrangement.spacedBy(if (isDockedSoft) 5.dp else 2.dp)
        ) {
            itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
                val isSelected = index == activeIdx
                val isChecked = item.id in selectedClipIds
                val isRowExpanded = phoneExpandedId == item.id
                val isPhonePreviewOpen = isPhoneCompact && (isRowExpanded || (phonePreviewExpandedDefault && isSelected))
                val isInlineBodyExpanded = isDockedSoft && !isMultiSelect && !useSplit &&
                    (isRowExpanded || (isPhoneCompact && isSelected)) &&
                    !(isPhoneCompact && tokenizeClipId == item.id) &&
                    (isRowExpanded || isPhonePreviewOpen)
                val cardShape = RoundedCornerShape(if (isDockedSoft) 8.dp else 6.dp)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(cardShape)
                        .background(
                            when {
                                isChecked -> itemBgSelected
                                isSelected -> itemBgSelected
                                else -> itemBgNormal
                            }
                        )
                        .border(
                            width = if (isChecked || isSelected) 1.dp else 0.dp,
                            color = if (isChecked || isSelected) itemBorderSelected else Color.Transparent,
                            shape = cardShape
                        )
                        .then(
                            if (!isPhoneCompact) {
                                Modifier.combinedClickable(
                                    onClick = {
                                        if (isMultiSelect) {
                                            SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                            toggleClipSelected(item.id)
                                        } else if (isDockedSoft && useSplit) {
                                            if (index == dockedSelectedIdx) {
                                                SoftHapticFeedback.perform(view, SoftHapticKind.CANDIDATE_COMMIT)
                                                callbacks.onSelectClip(index, false)
                                            } else {
                                                SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                                dockedSelectedIdx = index
                                            }
                                        } else {
                                            callbacks.onSelectClip(index, false)
                                        }
                                    },
                                    onLongClick = {
                                        if (isDockedSoft) {
                                            SoftHapticFeedback.perform(view, SoftHapticKind.LONG_PRESS_OR_FLICK)
                                            toggleClipSelected(item.id)
                                        }
                                    }
                                )
                            } else {
                                Modifier.combinedClickable(
                                    onClick = {
                                        if (isMultiSelect) {
                                            SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                            toggleClipSelected(item.id)
                                        } else if (index == dockedSelectedIdx) {
                                            SoftHapticFeedback.perform(view, SoftHapticKind.CANDIDATE_COMMIT)
                                            callbacks.onSelectClip(index, false)
                                        } else {
                                            SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                            dockedSelectedIdx = index
                                            if (phonePreviewExpandedDefault) phoneExpandedId = item.id
                                        }
                                    },
                                    onLongClick = {
                                        SoftHapticFeedback.perform(view, SoftHapticKind.LONG_PRESS_OR_FLICK)
                                        toggleClipSelected(item.id)
                                    }
                                )
                            }
                        )
                        .padding(
                            horizontal = if (isDockedSoft) 10.dp else 7.dp,
                            vertical = if (isDockedSoft) 8.dp else 4.dp
                        )
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val badge = when {
                            isMultiSelect -> if (isChecked) "✓" else ""
                            showNumbers && index < 9 -> "${index + 1}"
                            else -> "${index + 1}"
                        }
                        Box(
                            modifier = Modifier
                                .size(if (isDockedSoft) 22.dp else 19.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(
                                    when {
                                        isChecked -> palette?.enterBg ?: MaterialTheme.colorScheme.primary
                                        isSelected && !isMultiSelect -> palette?.enterBg ?: MaterialTheme.colorScheme.primary
                                        else -> palette?.fnBg ?: MaterialTheme.colorScheme.surfaceVariant
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (!isDockedSoft && !showNumbers && !isMultiSelect) "•" else badge,
                                fontSize = if (isDockedSoft) 10.sp else 9.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                style = TextStyle(
                                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                                    lineHeight = 10.sp
                                ),
                                color = if (isChecked || (isSelected && !isMultiSelect)) (palette?.enterText ?: MaterialTheme.colorScheme.onPrimary)
                                else subTextColor
                            )
                        }

                        Spacer(modifier = Modifier.width(6.dp))

                        if (item.queueOrder > 0) {
                            Text(
                                text = "Q${item.queueOrder}",
                                fontSize = 9.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                color = palette?.enterText ?: MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(palette?.enterBg ?: MaterialTheme.colorScheme.primary)
                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                        }

                        if (item.isPinned) {
                            Text(
                                text = "顶",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette?.accentText ?: MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(palette?.accentBg ?: MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                        }

                        if (isInlineBodyExpanded) {
                            Text(
                                text = "已展开 · ${item.text.length} 字",
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontSize = 11.5.sp,
                                color = subTextColor
                            )
                        } else {
                            Text(
                                text = item.text.replace('\n', ' '),
                                modifier = Modifier.weight(1f),
                                maxLines = if (isPhoneCompact && !isPhonePreviewOpen) 2 else 1,
                                overflow = TextOverflow.Ellipsis,
                                fontSize = if (isDockedSoft) 13.sp else 12.sp,
                                color = primaryTextColor
                            )
                        }

                        Spacer(modifier = Modifier.width(5.dp))

                        Text(
                            text = item.timestampLabel,
                            fontSize = 9.5.sp,
                            color = subTextColor
                        )

                        if (isDockedSoft && !isMultiSelect && !useSplit) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(
                                        if (isRowExpanded) (palette?.accentBg ?: MaterialTheme.colorScheme.primary.copy(alpha = 0.15f))
                                        else (palette?.fnBg?.copy(alpha = 0.7f) ?: MaterialTheme.colorScheme.surfaceVariant)
                                    )
                                    .clickable {
                                        if (isRowExpanded) {
                                            phoneExpandedId = null
                                            if (isPhoneCompact && isSelected) dockedSelectedIdx = -1
                                        } else {
                                            dockedSelectedIdx = index
                                            phoneExpandedId = item.id
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (isRowExpanded) "⌃" else "⌄",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isRowExpanded) (palette?.accentText ?: MaterialTheme.colorScheme.primary) else subTextColor,
                                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                )
                            }
                        }
                    }

                    // Inline expanded preview & actions on non-split (phone) mode
                    if (isDockedSoft && !isMultiSelect && !useSplit && (isRowExpanded || (isPhoneCompact && isSelected))) {
                        val isTokenizingThis = isPhoneCompact && tokenizeClipId == item.id
                        if (isTokenizingThis) {
                            Spacer(modifier = Modifier.height(6.dp))
                            ClipboardTokenizerSection(
                                text = item.text,
                                selectedIndices = selectedTokenIndices,
                                onToggleIndex = { idx ->
                                    selectedTokenIndices = if (idx in selectedTokenIndices) {
                                        selectedTokenIndices - idx
                                    } else {
                                        selectedTokenIndices + idx
                                    }
                                },
                                onSetSelection = { selectedTokenIndices = it },
                                onSelectAll = { count -> selectedTokenIndices = (0 until count).toSet() },
                                onClearSelection = { selectedTokenIndices = emptySet() },
                                onCommitSelected = { joined ->
                                    if (joined.isNotEmpty()) {
                                        SoftHapticFeedback.perform(view, SoftHapticKind.CANDIDATE_COMMIT)
                                        callbacks.onCommitCustomText(joined)
                                        tokenizeClipId = null
                                        selectedTokenIndices = emptySet()
                                    }
                                },
                                onExit = {
                                    tokenizeClipId = null
                                    selectedTokenIndices = emptySet()
                                },
                                palette = palette,
                                isDockedSoft = true,
                                fillAvailableHeight = false,
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else if (isRowExpanded || isPhonePreviewOpen) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(palette?.panelBg?.copy(alpha = 0.72f) ?: MaterialTheme.colorScheme.surface)
                                    .padding(8.dp)
                            ) {
                                Text(
                                    text = item.text,
                                    fontSize = 12.5.sp,
                                    lineHeight = 18.sp,
                                    maxLines = 5,
                                    overflow = TextOverflow.Ellipsis,
                                    color = primaryTextColor
                                )
                            }
                        }
                        if (!isTokenizingThis) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                DockedClipActionChip(
                                    label = "发送",
                                    bg = palette?.enterBg ?: MaterialTheme.colorScheme.primary,
                                    fg = palette?.enterText ?: MaterialTheme.colorScheme.onPrimary,
                                    bold = true,
                                    modifier = Modifier.weight(0.95f)
                                ) { callbacks.onSelectClip(index, false) }
                                DockedClipActionChip(
                                    label = "编辑",
                                    bg = palette?.accentBg ?: MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                    fg = palette?.accentText ?: MaterialTheme.colorScheme.primary,
                                    bold = true,
                                    modifier = Modifier.weight(0.85f)
                                ) { callbacks.onEditClip(item) }
                                DockedClipActionChip(
                                    label = "分词",
                                    bg = palette?.fnBg ?: MaterialTheme.colorScheme.surfaceVariant,
                                    fg = palette?.keyText ?: MaterialTheme.colorScheme.onSurface,
                                    bold = false,
                                    modifier = Modifier.weight(0.8f)
                                ) {
                                    dockedSelectedIdx = index
                                    tokenizeClipId = item.id
                                    selectedTokenIndices = emptySet()
                                }
                                DockedClipActionChip(
                                    label = if (item.isPinned) "取顶" else "置顶",
                                    bg = palette?.fnBg ?: MaterialTheme.colorScheme.surfaceVariant,
                                    fg = palette?.keyText ?: MaterialTheme.colorScheme.onSurface,
                                    bold = false,
                                    modifier = Modifier.weight(0.8f)
                                ) { callbacks.onTogglePinClip(item.id) }
                                DockedClipActionChip(
                                    label = "删",
                                    bg = palette?.dangerBg ?: Color(0xFFFEE2E2),
                                    fg = palette?.dangerText ?: Color(0xFFB91C1C),
                                    bold = true,
                                    modifier = Modifier.weight(0.55f)
                                ) { callbacks.onDeleteClip(item.id) }
                            }
                        }
                    }
                }
            }
        }

        if (useSplit) {
            VerticalDivider(
                thickness = 0.5.dp,
                color = dividerColor
            )
            val activeItem = items.getOrNull(activeIdx)
            val previewScroll = rememberScrollState()
            LaunchedEffect(activeItem?.id) {
                previewScroll.scrollTo(0)
                if (tokenizeClipId != null && tokenizeClipId != activeItem?.id) {
                    tokenizeClipId = null
                    selectedTokenIndices = emptySet()
                }
            }
            Column(
                modifier = Modifier
                    .weight(rightPaneWeight)
                    .fillMaxHeight()
                    .background(
                        palette?.fnBg?.copy(alpha = 0.48f)
                            ?: MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f)
                    )
                    .padding(if (isDockedSoft) 10.dp else 10.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                if (activeItem != null) {
                    val isTokenizingActive = tokenizeClipId == activeItem.id
                    if (isTokenizingActive) {
                        ClipboardTokenizerSection(
                            text = activeItem.text,
                            selectedIndices = selectedTokenIndices,
                            onToggleIndex = { idx ->
                                selectedTokenIndices = if (idx in selectedTokenIndices) {
                                    selectedTokenIndices - idx
                                } else {
                                    selectedTokenIndices + idx
                                }
                            },
                            onSetSelection = { selectedTokenIndices = it },
                            onSelectAll = { count -> selectedTokenIndices = (0 until count).toSet() },
                            onClearSelection = { selectedTokenIndices = emptySet() },
                            onCommitSelected = { joined ->
                                if (joined.isNotEmpty()) {
                                    SoftHapticFeedback.perform(view, SoftHapticKind.CANDIDATE_COMMIT)
                                    callbacks.onCommitCustomText(joined)
                                    tokenizeClipId = null
                                    selectedTokenIndices = emptySet()
                                }
                            },
                            onExit = {
                                tokenizeClipId = null
                                selectedTokenIndices = emptySet()
                            },
                            palette = palette,
                            isDockedSoft = isDockedSoft,
                            fillAvailableHeight = true,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        // Top metadata bar
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${activeItem.text.length}字 · ${activeItem.useCount}次${if (activeItem.isPinned) " · 已置顶" else ""}",
                                fontSize = if (isDockedSoft) 11.sp else 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette?.accentText ?: MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = activeItem.timestampLabel,
                                fontSize = if (isDockedSoft) 10.5.sp else 9.5.sp,
                                color = subTextColor
                            )
                        }

                        // Freely scrollable full-text preview (zero gesture conflict with bottom send bar!)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (isDockedSoft) (palette?.keyBg?.copy(alpha = 0.72f) ?: Color.Transparent)
                                    else Color.Transparent
                                )
                                .padding(if (isDockedSoft) 8.dp else 0.dp)
                                .verticalScroll(previewScroll)
                        ) {
                            Text(
                                text = activeItem.text,
                                fontSize = if (isDockedSoft) 13.sp else 11.5.sp,
                                lineHeight = if (isDockedSoft) 19.sp else 16.sp,
                                color = primaryTextColor
                            )
                        }

                        // Fixed bottom action bar
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(if (isDockedSoft) 5.dp else 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isDockedSoft) {
                                DockedClipActionChip(
                                    label = "发送",
                                    bg = palette?.enterBg ?: MaterialTheme.colorScheme.primary,
                                    fg = palette?.enterText ?: MaterialTheme.colorScheme.onPrimary,
                                    bold = true,
                                    modifier = Modifier.weight(1.1f)
                                ) {
                                    SoftHapticFeedback.perform(view, SoftHapticKind.CANDIDATE_COMMIT)
                                    callbacks.onSelectClip(activeIdx, false)
                                }
                                DockedClipActionChip(
                                    label = "清洗发",
                                    bg = palette?.accentBg ?: MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                    fg = palette?.accentText ?: MaterialTheme.colorScheme.primary,
                                    bold = false,
                                    modifier = Modifier.weight(1.05f)
                                ) {
                                    SoftHapticFeedback.perform(view, SoftHapticKind.CANDIDATE_COMMIT)
                                    callbacks.onSelectClip(activeIdx, true)
                                }
                                DockedClipActionChip(
                                    label = "编辑",
                                    bg = palette?.accentBg ?: MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                    fg = palette?.accentText ?: MaterialTheme.colorScheme.primary,
                                    bold = true,
                                    modifier = Modifier.weight(0.85f)
                                ) {
                                    callbacks.onEditClip(activeItem)
                                }
                                DockedClipActionChip(
                                    label = "分词",
                                    bg = palette?.keyBg ?: MaterialTheme.colorScheme.surface,
                                    fg = palette?.accentText ?: MaterialTheme.colorScheme.primary,
                                    bold = true,
                                    modifier = Modifier.weight(0.85f)
                                ) {
                                    tokenizeClipId = activeItem.id
                                    selectedTokenIndices = emptySet()
                                }
                                DockedClipActionChip(
                                    label = if (activeItem.isPinned) "取顶" else "置顶",
                                    bg = palette?.keyBg ?: MaterialTheme.colorScheme.surface,
                                    fg = primaryTextColor,
                                    bold = false,
                                    modifier = Modifier.weight(0.85f)
                                ) {
                                    callbacks.onTogglePinClip(activeItem.id)
                                }
                                DockedClipActionChip(
                                    label = "删",
                                    bg = palette?.dangerBg ?: Color(0xFFFEE2E2),
                                    fg = palette?.dangerText ?: Color(0xFFB91C1C),
                                    bold = true,
                                    modifier = Modifier.weight(0.65f)
                                ) {
                                    callbacks.onDeleteClip(activeItem.id)
                                }
                            } else {
                                MiniActionChip("原样", primary = true) { callbacks.onSelectClip(activeIdx, false) }
                                MiniActionChip("清洗") { callbacks.onSelectClip(activeIdx, true) }
                                MiniActionChip("分词") {
                                    tokenizeClipId = activeItem.id
                                    selectedTokenIndices = emptySet()
                                }
                                MiniActionChip(if (activeItem.isPinned) "取顶" else "置顶") { callbacks.onTogglePinClip(activeItem.id) }
                                MiniActionChip(if (activeItem.queueOrder > 0) "移列" else "入列") { callbacks.onToggleQueueClip(activeItem.id) }
                                MiniActionChip("删") { callbacks.onDeleteClip(activeItem.id) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClipboardTokenizerSection(
    text: String,
    selectedIndices: Set<Int>,
    onToggleIndex: (Int) -> Unit,
    onSetSelection: (Set<Int>) -> Unit,
    onSelectAll: (Int) -> Unit,
    onClearSelection: () -> Unit,
    onCommitSelected: (String) -> Unit,
    onExit: () -> Unit,
    palette: ResolvedKeyboardPalette?,
    isDockedSoft: Boolean,
    modifier: Modifier = Modifier,
    fillAvailableHeight: Boolean = true
) {
    val tokens = remember(text) {
        SmartInputHelper.tokenizeForClipboard(text, com.padkeyext.AppContainer.current.pinyinDictIndex::containsWord)
    }
    val scrollState = rememberScrollState()
    val view = LocalView.current
    val density = LocalDensity.current
    val verticalLockSlopPx = with(density) { 10.dp.toPx() }
    val horizSelectSlopPx = with(density) { 22.dp.toPx() }
    var swipeSelectEnabled by remember { mutableStateOf(true) }
    var isDragSelecting by remember { mutableStateOf(false) }

    val accentBg = palette?.accentBg ?: MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
    val accentText = palette?.accentText ?: MaterialTheme.colorScheme.primary
    val enterBg = palette?.enterBg ?: MaterialTheme.colorScheme.primary
    val enterText = palette?.enterText ?: MaterialTheme.colorScheme.onPrimary
    val chipBg = palette?.keyBg ?: MaterialTheme.colorScheme.surface
    val chipText = palette?.keyText ?: MaterialTheme.colorScheme.onSurface
    val subText = palette?.subText ?: MaterialTheme.colorScheme.onSurfaceVariant
    val borderColor = palette?.borderColor ?: MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "分词选词（已选 ${selectedIndices.size}/${tokens.size}）",
                fontSize = if (isDockedSoft) 11.sp else 9.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = accentText,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = if (swipeSelectEnabled) "横滑连选" else "仅点选",
                    fontSize = if (isDockedSoft) 10.5.sp else 9.5.sp,
                    fontWeight = if (swipeSelectEnabled) FontWeight.Medium else FontWeight.Normal,
                    color = if (swipeSelectEnabled) accentText else subText,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(if (swipeSelectEnabled) accentBg else chipBg)
                        .clickable { swipeSelectEnabled = !swipeSelectEnabled }
                        .padding(horizontal = 6.dp, vertical = 3.dp)
                )
                Text(
                    text = "全选",
                    fontSize = if (isDockedSoft) 10.5.sp else 9.5.sp,
                    color = subText,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(chipBg)
                        .clickable { onSelectAll(tokens.size) }
                        .padding(horizontal = 6.dp, vertical = 3.dp)
                )
                Text(
                    text = "清空",
                    fontSize = if (isDockedSoft) 10.5.sp else 9.5.sp,
                    color = subText,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(chipBg)
                        .clickable(onClick = onClearSelection)
                        .padding(horizontal = 6.dp, vertical = 3.dp)
                )
            }
        }

        val chipBounds = remember(tokens) { mutableStateMapOf<Int, Rect>() }
        val latestSelected by rememberUpdatedState(selectedIndices)
        val latestSetSelection by rememberUpdatedState(onSetSelection)
        val latestSwipeEnabled by rememberUpdatedState(swipeSelectEnabled)

        fun findTokenIndexAt(pos: Offset): Int? {
            chipBounds.entries.firstOrNull { it.value.contains(pos) }?.let { return it.key }
            if (chipBounds.isEmpty()) return null
            // Same-row nearest match (handles gaps between chips & empty right margin of a line)
            var bestRowIdx: Int? = null
            var bestRowDist = Float.MAX_VALUE
            for ((idx, r) in chipBounds) {
                if (pos.y >= r.top - 10f && pos.y <= r.bottom + 10f) {
                    val dx = when {
                        pos.x < r.left -> r.left - pos.x
                        pos.x > r.right -> pos.x - r.right
                        else -> 0f
                    }
                    if (dx < bestRowDist) {
                        bestRowDist = dx
                        bestRowIdx = idx
                    }
                }
            }
            if (bestRowIdx != null) return bestRowIdx
            // Nearest overall chip when finger sits in vertical spacing between lines
            var bestIdx: Int? = null
            var bestDist = Float.MAX_VALUE
            for ((idx, r) in chipBounds) {
                val dx = when {
                    pos.x < r.left -> r.left - pos.x
                    pos.x > r.right -> pos.x - r.right
                    else -> 0f
                }
                val dy = when {
                    pos.y < r.top -> r.top - pos.y
                    pos.y > r.bottom -> pos.y - r.bottom
                    else -> 0f
                }
                val d = hypot(dx, dy)
                if (d < bestDist) {
                    bestDist = d
                    bestIdx = idx
                }
            }
            return bestIdx
        }

        Box(
            modifier = Modifier
                .then(if (fillAvailableHeight) Modifier.weight(1f) else Modifier.height(148.dp))
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(palette?.panelBg?.copy(alpha = 0.65f) ?: MaterialTheme.colorScheme.surface.copy(alpha = 0.7f))
                .padding(6.dp)
                .verticalScroll(scrollState, enabled = !isDragSelecting)
        ) {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(tokens, verticalLockSlopPx, horizSelectSlopPx) {
                        awaitPointerEventScope {
                            while (true) {
                                val down = awaitFirstDown(
                                    requireUnconsumed = false,
                                    pass = PointerEventPass.Initial
                                )
                                if (!latestSwipeEnabled) continue
                                val downPos = down.position
                                val startIdx = findTokenIndexAt(downPos)
                                var dragging = false
                                var lockedVertical = false
                                var anchorIdx: Int? = startIdx
                                var baseSelection: Set<Int> = emptySet()
                                var targetSelectState = true
                                var lastHitIdx: Int? = null

                                while (true) {
                                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!ch.pressed) {
                                        if (dragging) {
                                            // Consume UP so child `.clickable` never double-toggles the chip on lift
                                            ch.consume()
                                        }
                                        break
                                    }
                                    if (lockedVertical) continue

                                    val dx = ch.position.x - downPos.x
                                    val dy = ch.position.y - downPos.y
                                    if (!dragging) {
                                        // Vertical scroll / paging wins immediately when user swipes vertically
                                        if (abs(dy) >= verticalLockSlopPx && abs(dy) >= abs(dx) * 0.8f) {
                                            lockedVertical = true
                                            continue
                                        }
                                        // Horizontal drag-select locks in range selection (cross-line continuous!)
                                        if (abs(dx) >= horizSelectSlopPx && abs(dx) > abs(dy) * 1.85f) {
                                            dragging = true
                                            isDragSelecting = true
                                            baseSelection = latestSelected
                                            anchorIdx = startIdx ?: findTokenIndexAt(ch.position)
                                            targetSelectState = anchorIdx == null || anchorIdx !in baseSelection
                                            lastHitIdx = null
                                        }
                                    }
                                    if (dragging) {
                                        ch.consume()
                                        val hitIdx = findTokenIndexAt(ch.position)
                                        val a = anchorIdx ?: hitIdx?.also { anchorIdx = it }
                                        if (a != null && hitIdx != null && hitIdx != lastHitIdx) {
                                            lastHitIdx = hitIdx
                                            val range = minOf(a, hitIdx)..maxOf(a, hitIdx)
                                            val next = if (targetSelectState) {
                                                baseSelection + range
                                            } else {
                                                baseSelection - range
                                            }
                                            latestSetSelection(next)
                                            SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                        }
                                    }
                                }
                                if (isDragSelecting) {
                                    isDragSelecting = false
                                }
                            }
                        }
                    },
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                tokens.forEachIndexed { idx, token ->
                    val chosen = idx in selectedIndices
                    val shape = RoundedCornerShape(6.dp)
                    Text(
                        text = token,
                        fontSize = if (isDockedSoft) 12.5.sp else 11.sp,
                        fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (chosen) enterText else chipText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                        modifier = Modifier
                            .onGloballyPositioned { coords -> chipBounds[idx] = coords.boundsInParent() }
                            .clip(shape)
                            .background(if (chosen) enterBg else chipBg)
                            .border(
                                width = if (chosen) 0.dp else 0.5.dp,
                                color = if (chosen) Color.Transparent else borderColor,
                                shape = shape
                            )
                            .clickable { onToggleIndex(idx) }
                            .padding(horizontal = 7.dp, vertical = 5.dp)
                    )
                }
            }
        }

        val joined = selectedIndices.sorted().mapNotNull { tokens.getOrNull(it) }.joinToString("")
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isDockedSoft) {
                DockedClipActionChip(
                    label = if (selectedIndices.isEmpty()) "请点选词块" else "发送已选(${selectedIndices.size})",
                    bg = if (selectedIndices.isEmpty()) (palette?.fnBg ?: MaterialTheme.colorScheme.surfaceVariant) else enterBg,
                    fg = if (selectedIndices.isEmpty()) subText else enterText,
                    bold = selectedIndices.isNotEmpty(),
                    modifier = Modifier.weight(1.4f)
                ) {
                    if (joined.isNotEmpty()) onCommitSelected(joined)
                }
                DockedClipActionChip(
                    label = "返回全文",
                    bg = chipBg,
                    fg = chipText,
                    bold = false,
                    modifier = Modifier.weight(0.9f),
                    onClick = onExit
                )
            } else {
                MiniActionChip(
                    label = if (selectedIndices.isEmpty()) "点选词块" else "发已选(${selectedIndices.size})",
                    primary = selectedIndices.isNotEmpty()
                ) {
                    if (joined.isNotEmpty()) onCommitSelected(joined)
                }
                MiniActionChip("返回全文", onClick = onExit)
            }
        }
    }
}

@Composable
internal fun DockedClipActionChip(
    label: String,
    bg: Color,
    fg: Color,
    bold: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .height(34.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Medium,
            color = fg,
            maxLines = 1,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
        )
    }
}

@Composable
private fun MiniActionChip(label: String, primary: Boolean = false, onClick: () -> Unit) {
    val chipShape = RoundedCornerShape(6.dp)
    Text(
        text = label,
        fontSize = 9.5.sp,
        fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Normal,
        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
        color = if (primary) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .clip(chipShape)
            .background(if (primary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface.copy(alpha = 0.9f))
            .then(
                if (!primary) Modifier.border(
                    width = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                    shape = chipShape
                ) else Modifier
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 3.5.dp)
    )
}
