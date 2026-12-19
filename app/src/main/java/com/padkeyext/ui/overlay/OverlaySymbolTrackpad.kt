package com.padkeyext.ui.overlay

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import com.padkeyext.ime.SoftHapticFeedback
import com.padkeyext.ime.SoftHapticKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.padkeyext.data.symbol.SymbolEntry
import com.padkeyext.ime.ResolvedKeyboardPalette
import com.padkeyext.model.ClipPreviewItem

@Composable
internal fun QuickAddCustomSymbolPanel(
    clipboardItems: List<ClipPreviewItem>,
    palette: ResolvedKeyboardPalette,
    onAdd: (text: String, isKaomoji: Boolean) -> Unit,
    onOpenAppManager: () -> Unit,
    onClose: () -> Unit
) {
    val recentClips = remember(clipboardItems) {
        clipboardItems.map { it.text.trim() }.filter { it.isNotEmpty() && it.length <= 64 }.distinct().take(12)
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "从剪贴板一键收藏",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.keyText,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "管理全部",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.accentText,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(palette.accentBg)
                        .clickable(onClick = onOpenAppManager)
                        .padding(horizontal = 9.dp, vertical = 5.dp)
                )
                Text(
                    text = "关闭",
                    fontSize = 11.5.sp,
                    color = palette.pillText,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(palette.pillBg)
                        .clickable(onClick = onClose)
                        .padding(horizontal = 9.dp, vertical = 5.dp)
                )
            }
        }
        if (recentClips.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.keyBg.copy(alpha = 0.65f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "复制颜文字或符号后，即可在这里一键收藏",
                    fontSize = 12.sp,
                    color = palette.subText
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                itemsIndexed(recentClips) { _, clipText ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.keyBg)
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = clipText.replace('\n', ' '),
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontSize = 13.sp,
                            color = palette.keyText
                        )
                        Text(
                            text = "+ 颜文字",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.enterText,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(palette.enterBg)
                                .clickable { onAdd(clipText, true) }
                                .padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                        Text(
                            text = "+ 符号",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.accentText,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(palette.accentBg)
                                .clickable { onAdd(clipText, false) }
                                .padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }
    }
}


@Composable
internal fun ThumbSymbolTrackpad(
    widthDp: Int,
    items: List<SymbolEntry>,
    columns: Int,
    gridState: LazyGridState,
    palette: ResolvedKeyboardPalette,
    releaseToCommit: Boolean,
    highlightedIndex: Int,
    pinnedSymbols: Set<String> = emptySet(),
    isEditMode: Boolean = false,
    editTargetLocked: Boolean = false,
    onHighlightIndexChanged: (Int) -> Unit,
    onCommitSymbol: (String) -> Unit,
    onLockEditTarget: () -> Unit = {},
    onUnlockEditTarget: () -> Unit = {},
    onPinEntry: (SymbolEntry) -> Unit = {},
    onEditEntry: (SymbolEntry) -> Unit = {},
    onCopyEntry: (SymbolEntry) -> Unit = {},
    onNewEntry: () -> Unit = {},
    onDeleteEntry: (SymbolEntry) -> Unit = {},
    onCancelEdit: () -> Unit = {}
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val selectedEntry = items.getOrNull(highlightedIndex)

    // In Edit Mode once a symbol is selected via trackpad or grid tap,
    // transform the entire trackpad area into the 6-button Edit Action Pad!
    if (isEditMode && editTargetLocked) {
        val isPinned = selectedEntry != null && selectedEntry.symbol in pinnedSymbols
        Column(
            modifier = Modifier
                .width(widthDp.dp)
                .fillMaxHeight()
                .background(palette.fnBg.copy(alpha = 0.55f))
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = selectedEntry?.symbol?.replace('\n', ' ')?.take(8) ?: "未选中",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.accentText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
                Text(
                    text = "重选",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.subText,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(palette.keyBg)
                        .clickable(onClick = onUnlockEditTarget)
                        .padding(horizontal = 6.dp, vertical = 3.dp)
                )
            }

            @Composable
            fun EditPadButton(
                label: String,
                bg: Color,
                fg: Color,
                bold: Boolean = false,
                enabled: Boolean = true,
                modifier: Modifier = Modifier,
                onClick: () -> Unit
            ) {
                Box(
                    modifier = modifier
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (enabled) bg else bg.copy(alpha = 0.45f))
                        .clickable(enabled = enabled) {
                            SoftHapticFeedback.perform(view, SoftHapticKind.BACKSPACE_OR_FN)
                            onClick()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        fontSize = 12.5.sp,
                        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (enabled) fg else fg.copy(alpha = 0.45f),
                        maxLines = 1,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
            }

            Row(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                EditPadButton(
                    label = if (isPinned) "取顶" else "置顶",
                    bg = palette.keyBg,
                    fg = palette.keyText,
                    enabled = selectedEntry != null,
                    modifier = Modifier.weight(1f)
                ) { selectedEntry?.let(onPinEntry) }
                EditPadButton(
                    label = "编辑",
                    bg = palette.enterBg,
                    fg = palette.enterText,
                    bold = true,
                    enabled = selectedEntry != null,
                    modifier = Modifier.weight(1f)
                ) { selectedEntry?.let(onEditEntry) }
            }
            Row(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                EditPadButton(
                    label = "复制",
                    bg = palette.keyBg,
                    fg = palette.keyText,
                    enabled = selectedEntry != null,
                    modifier = Modifier.weight(1f)
                ) { selectedEntry?.let(onCopyEntry) }
                EditPadButton(
                    label = "新增",
                    bg = palette.accentBg,
                    fg = palette.accentText,
                    bold = true,
                    modifier = Modifier.weight(1f)
                ) { onNewEntry() }
            }
            Row(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                EditPadButton(
                    label = "删除",
                    bg = palette.dangerBg,
                    fg = palette.dangerText,
                    bold = true,
                    enabled = selectedEntry != null,
                    modifier = Modifier.weight(1f)
                ) { selectedEntry?.let(onDeleteEntry) }
                EditPadButton(
                    label = "取消",
                    bg = palette.pillBg,
                    fg = palette.pillText,
                    modifier = Modifier.weight(1f)
                ) { onCancelEdit() }
            }
        }
        return
    }

    var padSize by remember { mutableStateOf(IntSize.Zero) }
    var isScrubbing by remember { mutableStateOf(false) }
    var isInCancelZone by remember { mutableStateOf(false) }
    var scrollVelocityPx by remember { mutableFloatStateOf(0f) }
    var dotNx by remember { mutableFloatStateOf(0.5f) }
    var dotNy by remember { mutableFloatStateOf(0.5f) }

    val latestItems by rememberUpdatedState(items)
    val latestColumns by rememberUpdatedState(columns)
    val latestRelease by rememberUpdatedState(releaseToCommit)
    val latestEditMode by rememberUpdatedState(isEditMode)
    val latestHighlighted by rememberUpdatedState(highlightedIndex)
    val latestOnHighlight by rememberUpdatedState(onHighlightIndexChanged)
    val latestOnCommit by rememberUpdatedState(onCommitSymbol)
    val latestOnLockEdit by rememberUpdatedState(onLockEditTarget)

    val quickStripHeightPx = with(density) { 26.dp.toPx() }
    val tapSlopPx = with(density) { 8.dp.toPx() }

    fun mapNormalizedToGridIndex(nx: Float, ny: Float): Int {
        val list = latestItems
        if (list.isEmpty()) return 0
        val cols = latestColumns.coerceAtLeast(1)
        val visible = gridState.layoutInfo.visibleItemsInfo
        if (visible.isEmpty()) {
            return (ny * list.size).toInt().coerceIn(0, list.lastIndex)
        }
        val firstRow = visible.first().index / cols
        val lastRow = visible.last().index / cols
        val rowCount = (lastRow - firstRow + 1).coerceAtLeast(1)
        val targetRow = firstRow + (ny * rowCount).toInt().coerceIn(0, rowCount - 1)
        val targetCol = (nx * cols).toInt().coerceIn(0, cols - 1)
        return (targetRow * cols + targetCol).coerceIn(0, list.lastIndex)
    }

    // Continuous smooth scroll while finger rests on topmost/bottommost row or quick-scroll strips
    LaunchedEffect(isScrubbing, scrollVelocityPx) {
        if (!isScrubbing || scrollVelocityPx == 0f) return@LaunchedEffect
        while (isScrubbing && scrollVelocityPx != 0f) {
            gridState.scrollBy(scrollVelocityPx)
            val nextIdx = mapNormalizedToGridIndex(dotNx, dotNy)
            if (nextIdx != latestHighlighted) {
                latestOnHighlight(nextIdx)
            }
            delay(45L)
        }
    }

    val currentSymbol = items.getOrNull(highlightedIndex)?.symbol.orEmpty()

    Column(
        modifier = Modifier
            .width(widthDp.dp)
            .fillMaxHeight()
            .background(palette.fnBg.copy(alpha = 0.45f))
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // 1. Top Action / Cancel Bar (above the trackpad)
        if (isEditMode) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(30.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.accentBg)
                        .clickable(onClick = onNewEntry),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "+ 新增",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.accentText,
                        maxLines = 1,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(0.8f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.pillBg)
                        .clickable(onClick = onCancelEdit),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "取消",
                        fontSize = 11.sp,
                        color = palette.pillText,
                        maxLines = 1,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
            }
        } else if (releaseToCommit) {
            val bg = when {
                isScrubbing && isInCancelZone -> palette.dangerBg
                isScrubbing -> palette.accentBg
                else -> palette.pillBg
            }
            val fg = when {
                isScrubbing && isInCancelZone -> palette.dangerText
                isScrubbing -> palette.accentText
                else -> palette.subText
            }
            val text = when {
                isScrubbing && isInCancelZone -> "✕ 松手取消发送"
                isScrubbing -> "✕ 拖到此处取消发送"
                else -> "松手即上屏"
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(bg),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = text,
                    fontSize = 10.5.sp,
                    fontWeight = if (isScrubbing) FontWeight.SemiBold else FontWeight.Normal,
                    color = fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.enterBg)
                    .clickable(enabled = currentSymbol.isNotEmpty()) {
                        SoftHapticFeedback.perform(view, SoftHapticKind.CANDIDATE_COMMIT)
                        onCommitSymbol(currentSymbol)
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (currentSymbol.isNotEmpty()) "上屏 $currentSymbol" else "上屏",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.enterText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            }
        }

        // 2. Top Fast-Scroll Strip (tap or hold to fast-scroll UP)
        FastScrollStrip(
            label = "▲ 快滚",
            active = isScrubbing && scrollVelocityPx < -30f,
            palette = palette,
            onStepScroll = {
                scope.launch { gridState.scrollBy(-180f) }
            },
            onHoldTick = {
                scope.launch { gridState.scrollBy(-56f) }
            }
        )

        // 3. Main 2D Micro-Trackpad (maps small thumb glide across all visible symbols + edge auto-scroll)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(10.dp))
                .background(palette.keyBg)
                .border(
                    width = 1.dp,
                    color = if (isScrubbing && !isInCancelZone) palette.enterBg.copy(alpha = 0.75f) else palette.borderColor,
                    shape = RoundedCornerShape(10.dp)
                )
                .onSizeChanged { padSize = it }
                .pointerInput(releaseToCommit) {
                    awaitPointerEventScope {
                        while (true) {
                            val down = awaitFirstDown(requireUnconsumed = true)
                            val downX = down.position.x
                            val downY = down.position.y
                            var moved = false
                            isScrubbing = true
                            isInCancelZone = false
                            scrollVelocityPx = 0f

                            fun processPos(x: Float, y: Float) {
                                val w = padSize.width.coerceAtLeast(1).toFloat()
                                val h = padSize.height.coerceAtLeast(1).toFloat()
                                val nx = (x / w).coerceIn(0f, 0.999f)
                                val ny = (y / h).coerceIn(0f, 0.999f)
                                dotNx = nx
                                dotNy = ny

                                // Check cancel bar above top fast-scroll strip (Mode A, normal send mode only)
                                if (!latestEditMode && latestRelease && y < -quickStripHeightPx) {
                                    if (!isInCancelZone) {
                                        isInCancelZone = true
                                        SoftHapticFeedback.perform(view, SoftHapticKind.LONG_PRESS_OR_FLICK)
                                    }
                                    scrollVelocityPx = 0f
                                    return
                                }
                                isInCancelZone = false

                                // Update scrolling velocity for edge rows & top/bottom fast-scroll strips
                                scrollVelocityPx = when {
                                    y < 0f -> -48f                       // Slid into top ▲ fast-scroll strip
                                    y > h -> +48f                        // Slid into bottom ▼ fast-scroll strip
                                    ny < 0.14f -> -18f                   // Topmost row gentle auto-scroll
                                    ny > 0.86f -> +18f                   // Bottommost row gentle auto-scroll
                                    else -> 0f
                                }

                                val nextIdx = mapNormalizedToGridIndex(nx, ny)
                                if (nextIdx != latestHighlighted) {
                                    latestOnHighlight(nextIdx)
                                    SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                }
                            }

                            if (latestRelease) {
                                processPos(downX, downY)
                            }

                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Main)
                                val ch = ev.changes.firstOrNull { it.id == down.id }
                                if (ch == null || !ch.pressed) break
                                ch.consume()
                                if (!moved && hypot(ch.position.x - downX, ch.position.y - downY) > tapSlopPx) {
                                    moved = true
                                }
                                if (moved || latestRelease) {
                                    processPos(ch.position.x, ch.position.y)
                                }
                            }

                            val cancelled = isInCancelZone
                            isScrubbing = false
                            isInCancelZone = false
                            scrollVelocityPx = 0f

                            val targetSym = latestItems.getOrNull(latestHighlighted)?.symbol
                            if (!targetSym.isNullOrEmpty()) {
                                if (latestEditMode) {
                                    // In Edit Mode: selecting via trackpad NEVER sends — it locks target and flips trackpad into the 6 action keys!
                                    SoftHapticFeedback.perform(view, SoftHapticKind.LONG_PRESS_OR_FLICK)
                                    latestOnLockEdit()
                                } else if (latestRelease) {
                                    if (!cancelled) {
                                        SoftHapticFeedback.perform(view, SoftHapticKind.CANDIDATE_COMMIT)
                                        latestOnCommit(targetSym)
                                    }
                                } else if (!moved) {
                                    // Mode B: quick tap inside trackpad commits current highlighted symbol
                                    SoftHapticFeedback.perform(view, SoftHapticKind.CANDIDATE_COMMIT)
                                    latestOnCommit(targetSym)
                                }
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            // Subtle dot indicator following thumb
            if (isScrubbing && padSize.width > 0 && padSize.height > 0 && !isInCancelZone) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawCircle(
                        color = palette.enterBg.copy(alpha = 0.65f),
                        radius = 7.dp.toPx(),
                        center = Offset(dotNx * size.width, dotNy * size.height)
                    )
                }
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.padding(horizontal = 4.dp)
            ) {
                Text(
                    text = if (isEditMode) "编辑选词区" else "拇指触控区",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.accentText,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
                Text(
                    text = when {
                        isEditMode -> "滑动选中 · 松手操作"
                        releaseToCommit -> "滑动选 · 松手发"
                        else -> "滑动选 · 轻点发"
                    },
                    fontSize = 9.5.sp,
                    color = palette.subText,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            }
        }

        // 4. Bottom Fast-Scroll Strip (tap or hold to fast-scroll DOWN)
        FastScrollStrip(
            label = "▼ 快滚",
            active = isScrubbing && scrollVelocityPx > 30f,
            palette = palette,
            onStepScroll = {
                scope.launch { gridState.scrollBy(+180f) }
            },
            onHoldTick = {
                scope.launch { gridState.scrollBy(+56f) }
            }
        )
    }
}

