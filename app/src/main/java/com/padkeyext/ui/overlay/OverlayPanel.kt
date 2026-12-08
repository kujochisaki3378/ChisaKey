package com.padkeyext.ui.overlay

import android.content.res.Configuration
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntSize
import com.padkeyext.R
import com.padkeyext.ime.SoftHapticFeedback
import com.padkeyext.ime.SoftHapticKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.padkeyext.data.input.SmartInputHelper
import com.padkeyext.data.pinyin.PinyinDictIndex
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.CursorGlideMode
import com.padkeyext.data.symbol.CustomLexiconStore
import com.padkeyext.data.symbol.SymbolEntry
import com.padkeyext.data.symbol.SymbolRepository
import com.padkeyext.ime.KeyboardThemePresets
import com.padkeyext.ime.ResolvedKeyboardPalette
import com.padkeyext.model.ClipPreviewItem
import com.padkeyext.model.OverlayUiState
import com.padkeyext.model.PanelMode

fun effectiveSymbolPanelWidthDp(overlayWidthDp: Int): Int =
    (overlayWidthDp * 0.72f).toInt().coerceIn(390, 580)

fun effectiveSymbolPanelHeightDp(overlayHeightDp: Int): Int =
    (overlayHeightDp * 0.82f).toInt().coerceIn(176, 360)

fun computeSymbolColumns(
    widthDp: Int,
    activeTabIndex: Int = 0,
    isQueryEmpty: Boolean = true
): Int {
    val gridW = effectiveSymbolPanelWidthDp(widthDp) - 48 - 16
    if (isQueryEmpty && activeTabIndex == SymbolRepository.CAT_KAOMOJI) {
        return (gridW / 138).coerceIn(2, 3)
    }
    return (gridW / 60).coerceIn(5, 10)
}

@Composable
fun DotDragGripCanvas(modifier: Modifier = Modifier) {
    val dotColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    Canvas(modifier = modifier.size(width = 9.dp, height = 18.dp)) {
        val r = 1.1.dp.toPx()
        val colGap = 4.2.dp.toPx()
        val rowGap = 4.3.dp.toPx()
        val cx = size.width / 2f
        val cy = size.height / 2f
        for (row in listOf(-1.5f, -0.5f, 0.5f, 1.5f)) {
            for (col in listOf(-0.5f, 0.5f)) {
                drawCircle(
                    color = dotColor,
                    radius = r,
                    center = Offset(cx + col * colGap, cy + row * rowGap)
                )
            }
        }
    }
}

data class OverlayCallbacks(
    val onClose: () -> Unit = {},
    val onSwitchMode: (PanelMode) -> Unit = {},
    val onSwitchTo123: () -> Unit = {},
    val onSwitchIme: () -> Unit = {},
    val onDismissKeyboard: () -> Unit = {},
    val onCommitCustomText: (String) -> Unit = {},
    val onSelectClipTab: (Int) -> Unit = {},
    val onSelectClip: (index: Int, cleanPaste: Boolean) -> Unit = { _, _ -> },
    val onTogglePinClip: (id: Long) -> Unit = {},
    val onDeleteClip: (id: Long) -> Unit = {},
    val onToggleQueueClip: (id: Long) -> Unit = {},
    val onPasteNextQueue: () -> Unit = {},
    val onSelectSymbolTab: (Int) -> Unit = {},
    val onToggleSymbolLock: () -> Unit = {},
    val onSelectSymbol: (String) -> Unit = {},
    val onTogglePinSymbol: (String) -> Unit = {},
    val onEditSymbolEntry: (SymbolEntry) -> Unit = {},
    val onNewSymbolEntry: (activeTabIndex: Int) -> Unit = {},
    val onCopySymbol: (String) -> Unit = {},
    val onDeleteSymbolEntry: (SymbolEntry) -> Unit = {},
    val onUndoClipboardPaste: () -> Unit = {},
    val onBatchCommitClips: (List<Long>) -> Unit = {},
    val onBatchPinClips: (List<Long>) -> Unit = {},
    val onBatchDeleteClips: (List<Long>) -> Unit = {},
    val onEditClip: (ClipPreviewItem) -> Unit = {},
    val onQuickAddCustomSymbol: (text: String, isKaomoji: Boolean) -> Unit = { _, _ -> },
    val onOpenLexiconSettings: () -> Unit = {},
    val onDragMove: (dxPx: Int, dyPx: Int) -> Unit = { _, _ -> },
    val onDragEnd: () -> Unit = {},
    val onResizeDelta: (dWidthDp: Int, dHeightDp: Int) -> Unit = { _, _ -> },
    val onResizeEnd: () -> Unit = {},
    val onResetBounds: () -> Unit = {}
)

@Composable
fun OverlayPanel(
    state: OverlayUiState,
    callbacks: OverlayCallbacks = OverlayCallbacks(),
    isDockedSoftKeyboard: Boolean = false
) {
    if (state.mode == PanelMode.NONE) return

    val settings by AppPrefs.settings.collectAsState()
    val palette = KeyboardThemePresets.resolve(settings, isSystemInDarkTheme())
    val config = LocalConfiguration.current
    val screenWidthDp = config.screenWidthDp
    val isLandscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
    val softProfile = settings.softProfile(isLandscape)

    if (isDockedSoftKeyboard) {
        // Mirror ImeSoftKeyboard's exact height & bottom bar geometry so switching between
        // Main ABC / 123 / Edit / Symbol / Clipboard has ZERO vertical height jump (0.0 dp jitter)!
        val isWideScreen = screenWidthDp >= 640
        val isCompactPhone = !isWideScreen
        val isSplit = isWideScreen && softProfile.splitEnabled
        val showBottomChin = settings.softKeyboardBottomChinEnabled
        val isBottomBarCursorEnabled = settings.cursorGlideMode == CursorGlideMode.BOTTOM_BAR
        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val tappableBottom = WindowInsets.tappableElement.asPaddingValues().calculateBottomPadding()
        val safeBottom = when {
            showBottomChin && tappableBottom < 20.dp -> navBottom.coerceIn(6.dp, 16.dp)
            showBottomChin -> maxOf(navBottom, 6.dp)
            else -> maxOf(navBottom, 10.dp)
        }
        val keyHeight = when (softProfile.heightLevel) {
            0 -> if (isCompactPhone) 46.dp else 42.dp
            2 -> if (isCompactPhone) 58.dp else 54.dp
            else -> if (isCompactPhone) 52.dp else 48.dp
        }
        val rowGap = if (isCompactPhone) 5.dp else 6.dp
        val activeCnLayout = settings.effectiveChineseKeyLayout(isLandscape)
        val numberRowExtra = if (settings.softShowNumberRow && activeCnLayout != ChineseKeyLayout.T9_9) {
            (keyHeight * 0.72f).coerceAtLeast(32.dp) + rowGap
        } else {
            0.dp
        }
        val splitRaiseExtra = if (isSplit && settings.splitVerticalRaiseDp > 0) {
            (settings.splitVerticalRaiseDp + 5).dp
        } else {
            0.dp
        }
        val gridAreaHeight = keyHeight * 4 + rowGap * 3 + numberRowExtra + splitRaiseExtra

        var dockedHighlightIdx by remember(state.activeTabIndex, state.query, state.symbolItems.size) {
            mutableIntStateOf(state.selectedIndex.coerceIn(0, (state.symbolItems.size - 1).coerceAtLeast(0)))
        }
        var isSymbolEditMode by remember(state.mode) { mutableStateOf(false) }
        var editTargetLocked by remember(state.mode, state.activeTabIndex) { mutableStateOf(false) }
        var highlightedEntryOverride by remember(state.activeTabIndex, state.query, state.symbolItems) {
            mutableStateOf<SymbolEntry?>(null)
        }
        var selectedClipIds by remember(state.mode) { mutableStateOf<Set<Long>>(emptySet()) }
        val highlightedSymbol = highlightedEntryOverride ?: state.symbolItems.getOrNull(dockedHighlightIdx)

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.panelBg),
            shape = RoundedCornerShape(0.dp),
            color = palette.panelBg
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = safeBottom),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                DockedSoftPanelHeader(
                    state = state,
                    palette = palette,
                    isCompactPhone = isCompactPhone,
                    phonePreviewExpanded = settings.phoneClipboardPreviewExpanded,
                    highlightedSymbol = highlightedSymbol,
                    isSymbolEditMode = isSymbolEditMode,
                    onToggleSymbolEditMode = {
                        isSymbolEditMode = !isSymbolEditMode
                        editTargetLocked = false
                    },
                    selectedClipIds = selectedClipIds,
                    onClearSelectedClips = { selectedClipIds = emptySet() },
                    callbacks = callbacks
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(gridAreaHeight)
                ) {
                    when (state.mode) {
                        PanelMode.CLIPBOARD -> ClipboardSplitContent(
                            state = state,
                            callbacks = callbacks,
                            isDockedSoft = true,
                            palette = palette,
                            overrideWidthDp = screenWidthDp,
                            phonePreviewExpandedDefault = settings.phoneClipboardPreviewExpanded,
                            selectedClipIds = selectedClipIds,
                            onSelectedClipIdsChange = { selectedClipIds = it }
                        )
                        PanelMode.SYMBOL -> SymbolGridContent(
                            state = state,
                            callbacks = callbacks,
                            overrideWidthDp = screenWidthDp,
                            isDockedSoft = true,
                            palette = palette,
                            releaseToCommit = softProfile.symbolTrackpadReleaseToCommit,
                            trackpadOnLeft = softProfile.symbolTrackpadOnLeft,
                            trackpadSameSideAsTabs = settings.symbolTrackpadSameSideAsTabs,
                            showTrackpadOnPhone = settings.symbolShowTrackpadOnPhone,
                            dockedSidebarWidthDp = softProfile.symbolSidebarWidthDp,
                            dockedTrackpadWidthDp = softProfile.symbolTrackpadWidthDp,
                            dockedKeyHeight = keyHeight,
                            highlightedIndex = dockedHighlightIdx,
                            onHighlightIndexChanged = { dockedHighlightIdx = it },
                            onHighlightedEntryChanged = { highlightedEntryOverride = it },
                            isEditMode = isSymbolEditMode,
                            editTargetLocked = editTargetLocked,
                            onLockEditTarget = { editTargetLocked = true },
                            onUnlockEditTarget = { editTargetLocked = false },
                            onExitEditMode = {
                                editTargetLocked = false
                                isSymbolEditMode = false
                            }
                        )
                        PanelMode.NONE -> Unit
                    }
                }
                if (showBottomChin) {
                    val chinH = settings.softKeyboardBottomChinHeightDp.coerceIn(
                        AppPrefs.MIN_BOTTOM_CHIN_HEIGHT_DP,
                        AppPrefs.MAX_BOTTOM_CHIN_HEIGHT_DP
                    ).dp
                    val chinHorizPad = settings.softBottomChinHorizontalPaddingDp.coerceIn(
                        AppPrefs.MIN_BOTTOM_CHIN_HORIZ_PADDING_DP,
                        AppPrefs.MAX_BOTTOM_CHIN_HORIZ_PADDING_DP
                    ).dp
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(chinH)
                            .padding(horizontal = chinHorizPad),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "切换键盘",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.subText,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = callbacks.onSwitchIme)
                                .padding(horizontal = 10.dp, vertical = 7.dp)
                        )
                        val rightChinLabel = when (settings.softBottomChinRightAction) {
                            AppPrefs.CHIN_ACTION_CLIPBOARD -> "剪贴板" to { callbacks.onSwitchMode(PanelMode.CLIPBOARD) }
                            AppPrefs.CHIN_ACTION_EMOJI -> "表情" to {
                                callbacks.onSwitchMode(PanelMode.SYMBOL)
                                callbacks.onSelectSymbolTab(SymbolRepository.CAT_EMOJI)
                            }
                            AppPrefs.CHIN_ACTION_SYMBOL -> "符号" to { callbacks.onSwitchMode(PanelMode.SYMBOL) }
                            AppPrefs.CHIN_ACTION_EDIT -> "返回" to { callbacks.onClose() }
                            else -> null
                        }
                        if (rightChinLabel != null) {
                            Text(
                                text = rightChinLabel.first,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = palette.subText,
                                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(onClick = rightChinLabel.second)
                                    .padding(horizontal = 10.dp, vertical = 7.dp)
                            )
                        }
                    }
                } else if (isBottomBarCursorEnabled) {
                    // Match ImeSoftKeyboard's 34.dp BottomCursorTouchStrip slot so height never jumps
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(34.dp)
                            .padding(horizontal = 24.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "切换键盘",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.subText,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = callbacks.onSwitchIme)
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                        Text(
                            text = "返回键盘",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.accentText,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = callbacks.onClose)
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
        return
    }

    val panelWidthDp = if (state.mode == PanelMode.SYMBOL) {
        effectiveSymbolPanelWidthDp(state.overlayWidthDp)
    } else {
        state.overlayWidthDp
    }
    val panelHeightDp = if (state.mode == PanelMode.SYMBOL) {
        effectiveSymbolPanelHeightDp(state.overlayHeightDp)
    } else {
        state.overlayHeightDp
    }

    Box(modifier = Modifier.padding(10.dp)) {
        Surface(
            modifier = Modifier
                .width(panelWidthDp.dp)
                .height(panelHeightDp.dp),
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
            tonalElevation = 1.dp,
            shadowElevation = 5.dp,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.50f))
        ) {
        Column(modifier = Modifier.fillMaxSize()) {
            CompactHeaderBar(state, callbacks)
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when (state.mode) {
                    PanelMode.CLIPBOARD -> ClipboardSplitContent(
                        state = state,
                        callbacks = callbacks
                    )
                    PanelMode.SYMBOL -> SymbolGridContent(
                        state = state,
                        callbacks = callbacks
                    )
                    PanelMode.NONE -> Unit
                }
            }

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
            )
            CompactFooterBar(state, callbacks)
        }
        }
    }
}

@Composable
private fun DockedSoftPanelHeader(
    state: OverlayUiState,
    palette: ResolvedKeyboardPalette,
    isCompactPhone: Boolean,
    phonePreviewExpanded: Boolean,
    highlightedSymbol: SymbolEntry?,
    isSymbolEditMode: Boolean = false,
    onToggleSymbolEditMode: () -> Unit = {},
    selectedClipIds: Set<Long> = emptySet(),
    onClearSelectedClips: () -> Unit = {},
    callbacks: OverlayCallbacks
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp)
            .padding(horizontal = if (isCompactPhone) 4.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (isCompactPhone) 5.dp else 8.dp)
    ) {
        val clipActive = state.mode == PanelMode.CLIPBOARD
        val isClipMultiSelect = clipActive && selectedClipIds.isNotEmpty()
        if (isClipMultiSelect) {
            Text(
                text = "已选 ${selectedClipIds.size} 项",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = palette.accentText,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.accentBg)
                    .padding(horizontal = 9.dp, vertical = 6.dp)
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "合并发送",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.enterText,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.enterBg)
                    .clickable {
                        callbacks.onBatchCommitClips(selectedClipIds.toList())
                        onClearSelectedClips()
                    }
                    .padding(horizontal = 9.dp, vertical = 6.dp)
            )
            Text(
                text = "置顶",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                color = palette.pillText,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.pillBg)
                    .clickable {
                        callbacks.onBatchPinClips(selectedClipIds.toList())
                        onClearSelectedClips()
                    }
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            )
            Text(
                text = "删除",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.dangerText,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.dangerBg)
                    .clickable {
                        callbacks.onBatchDeleteClips(selectedClipIds.toList())
                        onClearSelectedClips()
                    }
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            )
            Text(
                text = "取消",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                color = palette.subText,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.fnBg)
                    .clickable(onClick = onClearSelectedClips)
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            )
            return
        }

        if (clipActive) {
            Text(
                text = if (isCompactPhone) "← 返回" else "← 返回键盘",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.accentText,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.accentBg)
                    .clickable(onClick = callbacks.onClose)
                    .padding(horizontal = if (isCompactPhone) 8.dp else 11.dp, vertical = 6.dp)
            )
        }

        Text(
            text = "剪贴板",
            fontSize = 12.sp,
            fontWeight = if (clipActive) FontWeight.SemiBold else FontWeight.Normal,
            color = if (clipActive) palette.enterText else palette.pillText,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(if (clipActive) palette.enterBg else palette.pillBg)
                .clickable { callbacks.onSwitchMode(PanelMode.CLIPBOARD) }
                .padding(horizontal = if (isCompactPhone) 8.dp else 11.dp, vertical = 6.dp)
        )

        val symActive = state.mode == PanelMode.SYMBOL
        Text(
            text = if (isCompactPhone) "符号" else "符号 / 表情",
            fontSize = 12.sp,
            fontWeight = if (symActive) FontWeight.SemiBold else FontWeight.Normal,
            color = if (symActive) palette.enterText else palette.pillText,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(if (symActive) palette.enterBg else palette.pillBg)
                .clickable { callbacks.onSwitchMode(PanelMode.SYMBOL) }
                .padding(horizontal = if (isCompactPhone) 8.dp else 11.dp, vertical = 6.dp)
        )

        if (clipActive) {
            HeaderTab("全部", active = state.clipboardTabIndex == 0) { callbacks.onSelectClipTab(0) }
            HeaderTab("置顶", active = state.clipboardTabIndex == 1) { callbacks.onSelectClipTab(1) }
            Spacer(modifier = Modifier.weight(1f))
            if (state.canUndoClipboardPaste) {
                Text(
                    text = "↶ 撤回输出",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.enterText,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.enterBg)
                        .clickable(onClick = callbacks.onUndoClipboardPaste)
                        .padding(horizontal = 8.dp, vertical = 5.dp)
                )
            }
            if (isCompactPhone) {
                Text(
                    text = if (phonePreviewExpanded) "预览开" else "预览关",
                    fontSize = 11.sp,
                    fontWeight = if (phonePreviewExpanded) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (phonePreviewExpanded) palette.enterText else palette.pillText,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (phonePreviewExpanded) palette.enterBg else palette.pillBg)
                        .clickable { AppPrefs.setPhoneClipboardPreviewExpanded(!phonePreviewExpanded) }
                        .padding(horizontal = 8.dp, vertical = 5.dp)
                )
            }
        } else {
            // Centered highlighted symbol preview chip (or edit mode hint)
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.Center
            ) {
                if (highlightedSymbol != null && !isCompactPhone) {
                    val label = highlightedSymbol.name.substringAfter('·', highlightedSymbol.name)
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(palette.accentBg)
                            .clickable {
                                if (!isSymbolEditMode) callbacks.onSelectSymbol(highlightedSymbol.symbol)
                            }
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (isSymbolEditMode) {
                            Text(
                                text = "编辑选中",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.enterText,
                                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(palette.enterBg)
                                    .padding(horizontal = 5.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            text = highlightedSymbol.symbol,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.accentText,
                            maxLines = 1,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                        if (label.isNotEmpty() && label != highlightedSymbol.symbol) {
                            Text(
                                text = label,
                                fontSize = 11.sp,
                                color = palette.keyText.copy(alpha = 0.82f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                            )
                        }
                    }
                }
            }
            Text(
                text = if (isSymbolEditMode) "编辑中" else "编辑",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (isSymbolEditMode) palette.enterText else palette.accentText,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (isSymbolEditMode) palette.enterBg else palette.accentBg)
                    .clickable(onClick = onToggleSymbolEditMode)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }

        Text(
            text = "收起",
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = palette.pillText,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(palette.pillBg)
                .clickable(onClick = callbacks.onDismissKeyboard)
                .padding(horizontal = 9.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun QuickAddCustomSymbolPanel(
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

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun CompactHeaderBar(state: OverlayUiState, callbacks: OverlayCallbacks) {
    var lastRawX by remember { mutableFloatStateOf(0f) }
    var lastRawY by remember { mutableFloatStateOf(0f) }

    val targetSwitchMode = if (state.mode == PanelMode.CLIPBOARD) PanelMode.SYMBOL else PanelMode.CLIPBOARD
    val switchLabel = if (state.mode == PanelMode.CLIPBOARD) "符号" else "剪贴板"

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        // Dedicated drag grip + search pill area (drag anywhere here to move window)
        Row(
            modifier = Modifier
                .weight(1f)
                .pointerInteropFilter { ev ->
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            lastRawX = ev.rawX
                            lastRawY = ev.rawY
                            true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = (ev.rawX - lastRawX).toInt()
                            val dy = (ev.rawY - lastRawY).toInt()
                            if (dx != 0 || dy != 0) {
                                lastRawX += dx
                                lastRawY += dy
                                callbacks.onDragMove(dx, dy)
                            }
                            true
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            callbacks.onDragEnd()
                            true
                        }
                        else -> false
                    }
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            DotDragGripCanvas(modifier = Modifier.padding(horizontal = 2.dp))

            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                    .padding(horizontal = 7.dp, vertical = 3.5.dp)
            ) {
                if (state.query.isEmpty()) {
                    Text(
                        text = if (state.mode == PanelMode.CLIPBOARD) "打字过滤 (可拖动此栏)..." else "搜拼音/英文/假名/拆字...",
                        fontSize = 11.sp,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text(
                        text = "${state.query}▎",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                        maxLines = 1,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        // Inline Tabs right inside the slim header bar (clipboard only; symbol mode uses left sidebar)
        if (state.mode == PanelMode.CLIPBOARD) {
            HeaderTab("全部", active = state.clipboardTabIndex == 0) { callbacks.onSelectClipTab(0) }
            HeaderTab("置顶", active = state.clipboardTabIndex == 1) { callbacks.onSelectClipTab(1) }
            if (state.pasteQueueCount > 0) {
                Text(
                    text = "Q:${state.pasteQueueCount}",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.primary)
                        .clickable { callbacks.onPasteNextQueue() }
                        .padding(horizontal = 6.dp, vertical = 3.dp)
                )
            }
        }

        if (state.mode == PanelMode.SYMBOL) {
            Text(
                text = if (state.symbolPanelLocked) "连输" else "单输",
                fontSize = 10.5.sp,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                color = if (state.symbolPanelLocked) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(
                        if (state.symbolPanelLocked) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                    )
                    .clickable { callbacks.onToggleSymbolLock() }
                    .padding(horizontal = 6.dp, vertical = 3.dp)
            )
        }

        Text(
            text = switchLabel,
            fontSize = 10.5.sp,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                .clickable { callbacks.onSwitchMode(targetSwitchMode) }
                .padding(horizontal = 6.dp, vertical = 3.dp)
        )

        Text(
            text = "↺",
            fontSize = 11.sp,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                .clickable { callbacks.onResetBounds() }
                .padding(horizontal = 6.dp, vertical = 2.5.dp)
        )

        Text(
            text = "✕",
            fontSize = 10.5.sp,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                .clickable { callbacks.onClose() }
                .padding(horizontal = 6.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun HeaderTab(label: String, active: Boolean, onClick: () -> Unit) {
    Text(
        text = label,
        fontSize = 10.5.sp,
        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
        color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(
                if (active) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 3.dp)
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ClipboardSplitContent(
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

                        Text(
                            text = item.text.replace('\n', ' '),
                            modifier = Modifier.weight(1f),
                            maxLines = if (isPhoneCompact && !isPhonePreviewOpen) 2 else 1,
                            overflow = TextOverflow.Ellipsis,
                            fontSize = if (isDockedSoft) 13.sp else 12.sp,
                            color = primaryTextColor
                        )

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
    fillAvailableHeight: Boolean = true,
    modifier: Modifier = Modifier
) {
    val tokens = remember(text) {
        SmartInputHelper.tokenizeForClipboard(text, PinyinDictIndex::containsWord)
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
private fun DockedClipActionChip(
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SymbolGridContent(
    state: OverlayUiState,
    callbacks: OverlayCallbacks,
    overrideWidthDp: Int? = null,
    isDockedSoft: Boolean = false,
    palette: ResolvedKeyboardPalette? = null,
    releaseToCommit: Boolean = true,
    trackpadOnLeft: Boolean = false,
    trackpadSameSideAsTabs: Boolean = false,
    showTrackpadOnPhone: Boolean = false,
    dockedSidebarWidthDp: Int = AppPrefs.DEFAULT_SYMBOL_SIDEBAR_WIDTH_DP,
    dockedTrackpadWidthDp: Int = AppPrefs.DEFAULT_SYMBOL_TRACKPAD_WIDTH_DP,
    dockedKeyHeight: Dp = 48.dp,
    highlightedIndex: Int = state.selectedIndex,
    onHighlightIndexChanged: (Int) -> Unit = {},
    onHighlightedEntryChanged: (SymbolEntry?) -> Unit = {},
    isEditMode: Boolean = false,
    editTargetLocked: Boolean = false,
    onLockEditTarget: () -> Unit = {},
    onUnlockEditTarget: () -> Unit = {},
    onExitEditMode: () -> Unit = {}
) {
    val isKaomojiTab = state.query.isEmpty() && state.activeTabIndex == SymbolRepository.CAT_KAOMOJI
    val kaomojiSubTabs = remember { listOf("全部", "常用", "开心", "卖萌", "委屈", "无语", "动作", "自定义") }
    var kaomojiSubIdx by remember(state.activeTabIndex, state.query) { mutableIntStateOf(0) }
    val customKaomojis by CustomLexiconStore.customKaomojis.collectAsState()
    val customKaomojiSet = remember(customKaomojis) { customKaomojis.map { it.symbol }.toHashSet() }

    val items = remember(state.symbolItems, isKaomojiTab, kaomojiSubIdx, state.pinnedSymbols, customKaomojiSet) {
        if (!isKaomojiTab || kaomojiSubIdx == 0) {
            state.symbolItems
        } else {
            val all = state.symbolItems
            when (kaomojiSubIdx) {
                1 -> all.filter { it.symbol in state.pinnedSymbols }.ifEmpty { all.take(28) }
                2 -> all.filter { e -> matchesKaomojiGroup(e, listOf("开心", "笑", "喜", "乐", "欢", "赞", "棒", "耶", "嘿", "哈", "happy", "smile", "joy", "yay", "haha", "kaixin", "xiao")) }
                3 -> all.filter { e -> matchesKaomojiGroup(e, listOf("萌", "猫", "兔", "熊", "爱", "亲", "抱", "害羞", "星星", "乖", "cute", "love", "cat", "kiss", "hug", "shy", "meng", "mao", "ai")) }
                4 -> all.filter { e -> matchesKaomojiGroup(e, listOf("哭", "委屈", "难过", "伤心", "泪", "痛", "怕", "呜", "悲", "cry", "sad", "tear", "ku", "wei")) }
                5 -> all.filter { e -> matchesKaomojiGroup(e, listOf("无语", "汗", "晕", "呆", "惊", "怒", "气", "翻桌", "鄙视", "冷", "尴尬", "wtf", "angry", "sweat", "shock", "wuyu", "han", "nu")) }
                6 -> all.filter { e -> matchesKaomojiGroup(e, listOf("跑", "走", "挥手", "拜", "加油", "干杯", "睡", "吃", "拍", "扔", "逃", "伸手", "dance", "run", "wave", "sleep", "eat", "fight", "pa", "shen")) }
                7 -> all.filter { it.symbol in customKaomojiSet }
                else -> all
            }
        }
    }

    val categories = SymbolRepository.categories
    val totalW = overrideWidthDp ?: 800
    val isPhoneCompact = isDockedSoft && overrideWidthDp != null && overrideWidthDp < 600
    val showTrackpad = isDockedSoft && (!isPhoneCompact || showTrackpadOnPhone)
    val sidebarWidthDp = if (isDockedSoft) {
        val baseW = if (isPhoneCompact) dockedSidebarWidthDp.coerceAtMost(76) else dockedSidebarWidthDp
        baseW.coerceIn(AppPrefs.MIN_SYMBOL_SIDEBAR_WIDTH_DP, (totalW * 0.24f).toInt().coerceAtLeast(AppPrefs.MIN_SYMBOL_SIDEBAR_WIDTH_DP))
    } else 46
    val trackpadWidthDp = if (showTrackpad) {
        val maxTrackpad = (totalW - sidebarWidthDp - 190).coerceAtLeast(AppPrefs.MIN_SYMBOL_TRACKPAD_WIDTH_DP)
        dockedTrackpadWidthDp.coerceIn(AppPrefs.MIN_SYMBOL_TRACKPAD_WIDTH_DP, maxTrackpad)
    } else 0

    val columns = if (overrideWidthDp != null) {
        val gridW = (overrideWidthDp - sidebarWidthDp - trackpadWidthDp - 16).coerceAtLeast(180)
        if (isKaomojiTab) {
            if (isPhoneCompact) 2 else (gridW / 112).coerceIn(3, 6)
        } else if (isPhoneCompact) {
            4
        } else {
            (gridW / 58).coerceIn(4, 12)
        }
    } else {
        computeSymbolColumns(
            widthDp = state.overlayWidthDp,
            activeTabIndex = state.activeTabIndex,
            isQueryEmpty = state.query.isEmpty()
        )
    }
    val sidebarState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val effectiveSelectedIdx = (if (isDockedSoft) highlightedIndex else state.selectedIndex)
        .coerceIn(0, (items.size - 1).coerceAtLeast(0))

    LaunchedEffect(items, effectiveSelectedIdx) {
        onHighlightedEntryChanged(items.getOrNull(effectiveSelectedIdx))
    }

    LaunchedEffect(state.activeTabIndex, state.query.isEmpty()) {
        if (state.query.isEmpty() && state.activeTabIndex in categories.indices) {
            val visibleInfo = sidebarState.layoutInfo.visibleItemsInfo
            val targetItem = visibleInfo.firstOrNull { it.index == state.activeTabIndex }
            val viewportEnd = sidebarState.layoutInfo.viewportEndOffset
            if (targetItem == null || targetItem.offset < 0 || targetItem.offset + targetItem.size > viewportEnd) {
                sidebarState.animateScrollToItem(state.activeTabIndex)
            }
        }
    }

    LaunchedEffect(state.activeTabIndex, state.query, kaomojiSubIdx) {
        if (!isDockedSoft && state.selectedIndex in items.indices) {
            gridState.scrollToItem(state.selectedIndex)
        } else if (isDockedSoft) {
            gridState.scrollToItem(0)
            onHighlightIndexChanged(0)
        }
    }

    val categorySidebar: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .width(sidebarWidthDp.dp)
                .fillMaxHeight()
                .background(
                    palette?.fnBg?.copy(alpha = 0.55f)
                        ?: MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
                )
                .padding(horizontal = if (isDockedSoft) 4.dp else 4.dp, vertical = if (isDockedSoft) 2.dp else 5.dp),
            verticalArrangement = Arrangement.spacedBy(if (isDockedSoft) 5.dp else 3.dp)
        ) {
            LazyColumn(
                state = sidebarState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(if (isDockedSoft) 4.dp else 3.dp)
            ) {
                itemsIndexed(categories) { idx, label ->
                    val isActive = state.query.isEmpty() && state.activeTabIndex == idx
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(if (isDockedSoft) 8.dp else 6.dp))
                            .background(
                                if (isActive) (palette?.accentBg ?: MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                                else Color.Transparent
                            )
                            .clickable { callbacks.onSelectSymbolTab(idx) }
                            .padding(
                                vertical = if (isDockedSoft) 9.dp else 5.dp,
                                horizontal = if (isDockedSoft) 4.dp else 2.dp
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            fontSize = if (isDockedSoft) 13.5.sp else 10.sp,
                            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = if (isActive) (palette?.accentText ?: MaterialTheme.colorScheme.primary)
                            else (palette?.keyText?.copy(alpha = 0.78f) ?: MaterialTheme.colorScheme.onSurfaceVariant)
                        )
                    }
                }
            }

            // Fig 5 style bottom-left sidebar controls: Lock + Return pinned right in the `符` key slot!
            if (isDockedSoft && palette != null) {
                val cornerShape = RoundedCornerShape(palette.keyCornerDp)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height((dockedKeyHeight * 0.76f).coerceIn(34.dp, 44.dp))
                        .clip(cornerShape)
                        .background(if (state.symbolPanelLocked) palette.enterBg else palette.keyBg)
                        .clickable(onClick = callbacks.onToggleSymbolLock),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (state.symbolPanelLocked) "已锁" else "锁定",
                        fontSize = 12.sp,
                        fontWeight = if (state.symbolPanelLocked) FontWeight.Bold else FontWeight.Medium,
                        color = if (state.symbolPanelLocked) palette.enterText else palette.keyText,
                        maxLines = 1,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(dockedKeyHeight)
                        .clip(cornerShape)
                        .background(palette.fnBg)
                        .border(0.6.dp, palette.borderColor, cornerShape)
                        .clickable(onClick = callbacks.onClose),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "返回",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.keyText,
                        maxLines = 1,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
            }
        }
    }

    val trackpadSidebar: @Composable () -> Unit = {
        if (isDockedSoft && palette != null) {
            ThumbSymbolTrackpad(
                widthDp = trackpadWidthDp,
                items = items,
                columns = columns,
                gridState = gridState,
                palette = palette,
                releaseToCommit = releaseToCommit,
                highlightedIndex = effectiveSelectedIdx,
                pinnedSymbols = state.pinnedSymbols,
                isEditMode = isEditMode,
                editTargetLocked = editTargetLocked,
                onHighlightIndexChanged = onHighlightIndexChanged,
                onCommitSymbol = callbacks.onSelectSymbol,
                onLockEditTarget = onLockEditTarget,
                onUnlockEditTarget = onUnlockEditTarget,
                onPinEntry = { entry -> callbacks.onTogglePinSymbol(entry.symbol) },
                onEditEntry = { entry ->
                    onExitEditMode()
                    callbacks.onEditSymbolEntry(entry)
                },
                onCopyEntry = { entry -> callbacks.onCopySymbol(entry.symbol) },
                onNewEntry = {
                    onExitEditMode()
                    callbacks.onNewSymbolEntry(state.activeTabIndex)
                },
                onDeleteEntry = { entry ->
                    callbacks.onDeleteSymbolEntry(entry)
                    onUnlockEditTarget()
                },
                onCancelEdit = onExitEditMode
            )
        }
    }

    val symDividerColor = palette?.borderColor ?: MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    Row(modifier = Modifier.fillMaxSize()) {
        if (showTrackpad) {
            if (trackpadSameSideAsTabs) {
                if (trackpadOnLeft) {
                    categorySidebar()
                    VerticalDivider(thickness = 0.5.dp, color = symDividerColor)
                    trackpadSidebar()
                    VerticalDivider(thickness = 0.5.dp, color = symDividerColor)
                }
            } else if (trackpadOnLeft) {
                trackpadSidebar()
                VerticalDivider(thickness = 0.5.dp, color = symDividerColor)
            } else {
                categorySidebar()
                VerticalDivider(thickness = 0.5.dp, color = symDividerColor)
            }
        } else {
            categorySidebar()
            VerticalDivider(thickness = 0.5.dp, color = symDividerColor)
        }

        // Center / Main grid area (with optional compact kaomoji sub-tabs + phone edit action strip)
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
        ) {
            if (isKaomojiTab && isDockedSoft && palette != null) {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(28.dp)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    itemsIndexed(kaomojiSubTabs) { sIdx, label ->
                        val active = kaomojiSubIdx == sIdx
                        Text(
                            text = label,
                            fontSize = 11.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            color = if (active) palette.enterText else palette.subText,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (active) palette.enterBg else palette.fnBg.copy(alpha = 0.7f))
                                .clickable {
                                    kaomojiSubIdx = sIdx
                                    onHighlightIndexChanged(0)
                                }
                                .padding(horizontal = 8.dp, vertical = 3.5.dp)
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
            if (items.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Image(
                            painter = painterResource(R.drawable.chisa_mascot_sleep),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(if (isDockedSoft) 48.dp else 40.dp)
                                .clip(RoundedCornerShape(10.dp))
                        )
                        Text(
                            text = if (isKaomojiTab && kaomojiSubIdx == 7) "暂无自定义颜文字，点右上角「编辑」可新增" else "没有匹配的符号、假名或拆字",
                            fontSize = 12.sp,
                            color = palette?.subText ?: MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    state = gridState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = if (isPhoneCompact) 5.dp else 6.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (isPhoneCompact) 5.dp else 3.5.dp),
                    verticalArrangement = Arrangement.spacedBy(if (isPhoneCompact) 5.dp else 3.5.dp)
                ) {
                    gridItemsIndexed(items) { index, entry ->
                        val isSelected = index == effectiveSelectedIdx
                        val isPinned = entry.symbol in state.pinnedSymbols
                        val subLabel = entry.name.substringAfter('·', entry.name)
                        val tileMainColor = palette?.keyText ?: MaterialTheme.colorScheme.onSurface
                        val tileSubColor = palette?.subText ?: MaterialTheme.colorScheme.onSurfaceVariant
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(if (isPhoneCompact) 8.dp else 6.dp))
                                .background(
                                    when {
                                        isSelected -> palette?.accentBg ?: MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                        isPinned -> (palette?.accentBg ?: MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)).copy(alpha = 0.55f)
                                        else -> palette?.keyBg ?: MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                    }
                                )
                                .border(
                                    width = if (isSelected || isPinned) 1.dp else 0.5.dp,
                                    color = when {
                                        isSelected -> palette?.enterBg ?: MaterialTheme.colorScheme.primary
                                        isPinned -> (palette?.enterBg ?: MaterialTheme.colorScheme.primary).copy(alpha = 0.55f)
                                        else -> palette?.borderColor ?: MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                    },
                                    shape = RoundedCornerShape(if (isPhoneCompact) 8.dp else 6.dp)
                                )
                                .combinedClickable(
                                    onClick = {
                                        if (isEditMode) {
                                            onHighlightIndexChanged(index)
                                            onLockEditTarget()
                                        } else {
                                            callbacks.onSelectSymbol(entry.symbol)
                                        }
                                    },
                                    onLongClick = {
                                        if (isEditMode) {
                                            onHighlightIndexChanged(index)
                                            onLockEditTarget()
                                        } else {
                                            callbacks.onTogglePinSymbol(entry.symbol)
                                        }
                                    }
                                )
                        ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    vertical = when {
                                        isPhoneCompact && entry.category == SymbolRepository.CAT_KAOMOJI -> 7.dp
                                        isPhoneCompact -> 8.dp
                                        entry.category == SymbolRepository.CAT_KAOMOJI -> 3.dp
                                        else -> 2.5.dp
                                    },
                                    horizontal = if (entry.category == SymbolRepository.CAT_KAOMOJI) 4.dp else 3.dp
                                ),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            when {
                                entry.symbol.contains('\n') -> {
                                    Text(
                                        text = entry.name,
                                        fontSize = if (isPhoneCompact) 13.sp else 11.sp,
                                        fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                        color = tileMainColor
                                    )
                                    Text(
                                        text = "多行字符画",
                                        fontSize = if (isPhoneCompact) 9.5.sp else 8.sp,
                                        maxLines = 1,
                                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                        color = palette?.accentText ?: MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                                    )
                                }
                                entry.category == SymbolRepository.CAT_KAOMOJI -> {
                                    Text(
                                        text = entry.symbol,
                                        fontSize = if (isPhoneCompact) 14.sp else 11.5.sp,
                                        fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                        color = tileMainColor
                                    )
                                    if (entry.name != entry.symbol) {
                                        Text(
                                            text = entry.name,
                                            fontSize = if (isPhoneCompact) 9.5.sp else 8.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                            color = tileSubColor
                                        )
                                    }
                                }
                                entry.category == SymbolRepository.CAT_EMOJI -> {
                                    Text(
                                        text = entry.symbol,
                                        fontSize = if (isPhoneCompact) 22.sp else 16.sp,
                                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                        color = tileMainColor
                                    )
                                    Text(
                                        text = entry.name,
                                        fontSize = if (isPhoneCompact) 9.5.sp else 8.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                        color = tileSubColor
                                    )
                                }
                                else -> {
                                    Text(
                                        text = entry.symbol,
                                        fontSize = if (isPhoneCompact) 19.sp else 13.5.sp,
                                        fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                        color = tileMainColor
                                    )
                                    if (entry.pinyin.isNotEmpty()) {
                                        Text(
                                            text = entry.pinyin,
                                            fontSize = if (isPhoneCompact) 9.5.sp else 8.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                            color = palette?.accentText ?: MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            text = subLabel,
                                            fontSize = if (isPhoneCompact) 9.sp else 8.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                            color = tileSubColor
                                        )
                                    } else {
                                        Text(
                                            text = entry.name,
                                            fontSize = if (isPhoneCompact) 9.5.sp else 8.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                            color = tileSubColor
                                        )
                                    }
                                }
                            }
                        }
                        if (isPinned) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(3.dp)
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(palette?.enterBg ?: MaterialTheme.colorScheme.primary)
                            )
                        }
                        }
                    }
                }
            }
            } // end Box

            // Compact phone without trackpad: show 6-button Edit Action Strip at the bottom in edit mode
            if (!showTrackpad && isEditMode && isDockedSoft && palette != null) {
                val targetEntry = items.getOrNull(effectiveSelectedIdx)
                val targetPinned = targetEntry != null && targetEntry.symbol in state.pinnedSymbols
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.fnBg.copy(alpha = 0.72f))
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    DockedClipActionChip(
                        label = if (targetPinned) "取顶" else "置顶",
                        bg = palette.keyBg,
                        fg = palette.keyText,
                        bold = false,
                        modifier = Modifier.weight(1f)
                    ) { if (targetEntry != null) callbacks.onTogglePinSymbol(targetEntry.symbol) }
                    DockedClipActionChip(
                        label = "编辑",
                        bg = palette.enterBg,
                        fg = palette.enterText,
                        bold = true,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (targetEntry != null) {
                            onExitEditMode()
                            callbacks.onEditSymbolEntry(targetEntry)
                        }
                    }
                    DockedClipActionChip(
                        label = "复制",
                        bg = palette.keyBg,
                        fg = palette.keyText,
                        bold = false,
                        modifier = Modifier.weight(1f)
                    ) { if (targetEntry != null) callbacks.onCopySymbol(targetEntry.symbol) }
                    DockedClipActionChip(
                        label = "新增",
                        bg = palette.accentBg,
                        fg = palette.accentText,
                        bold = true,
                        modifier = Modifier.weight(1f)
                    ) {
                        onExitEditMode()
                        callbacks.onNewSymbolEntry(state.activeTabIndex)
                    }
                    DockedClipActionChip(
                        label = "删除",
                        bg = palette.dangerBg,
                        fg = palette.dangerText,
                        bold = true,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (targetEntry != null) callbacks.onDeleteSymbolEntry(targetEntry)
                    }
                    DockedClipActionChip(
                        label = "取消",
                        bg = palette.fnBg,
                        fg = palette.subText,
                        bold = false,
                        modifier = Modifier.weight(1f)
                    ) { onExitEditMode() }
                }
            }
        } // end Column

        if (showTrackpad) {
            if (trackpadSameSideAsTabs) {
                if (!trackpadOnLeft) {
                    VerticalDivider(thickness = 0.5.dp, color = symDividerColor)
                    trackpadSidebar()
                    VerticalDivider(thickness = 0.5.dp, color = symDividerColor)
                    categorySidebar()
                }
            } else {
                VerticalDivider(thickness = 0.5.dp, color = symDividerColor)
                if (trackpadOnLeft) {
                    categorySidebar()
                } else {
                    trackpadSidebar()
                }
            }
        }
    }
}

private fun matchesKaomojiGroup(entry: SymbolEntry, keywords: List<String>): Boolean {
    val nameLower = entry.name.lowercase()
    return keywords.any { kw ->
        nameLower.contains(kw) || entry.aliases.any { it.lowercase().contains(kw) }
    }
}

@Composable
private fun ThumbSymbolTrackpad(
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

@Composable
private fun FastScrollStrip(
    label: String,
    active: Boolean,
    palette: ResolvedKeyboardPalette,
    onStepScroll: () -> Unit,
    onHoldTick: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    var pressed by remember { mutableStateOf(false) }
    val latestStep by rememberUpdatedState(onStepScroll)
    val latestHold by rememberUpdatedState(onHoldTick)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(24.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (pressed || active) palette.accentBg else palette.pillBg)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val down = awaitFirstDown(requireUnconsumed = true)
                        pressed = true
                        SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                        var held = false
                        val job = scope.launch {
                            delay(220L)
                            held = true
                            while (pressed) {
                                latestHold()
                                delay(50L)
                            }
                        }
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Main)
                            val ch = ev.changes.firstOrNull { it.id == down.id }
                            if (ch == null || !ch.pressed) break
                        }
                        job.cancel()
                        pressed = false
                        if (!held) {
                            latestStep()
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            color = if (pressed || active) palette.accentText else palette.subText,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun CompactFooterBar(state: OverlayUiState, callbacks: OverlayCallbacks) {
    val density = LocalDensity.current.density
    var lastRawX by remember { mutableFloatStateOf(0f) }
    var lastRawY by remember { mutableFloatStateOf(0f) }
    var accumDx by remember { mutableFloatStateOf(0f) }
    var accumDy by remember { mutableFloatStateOf(0f) }

    val hint = when (state.mode) {
        PanelMode.CLIPBOARD -> "↑↓/1-9 · Enter原样/Shift+Enter清洗 · Alt+P置顶 · Alt+A队列 · Tab短语"
        PanelMode.SYMBOL -> "方向键 · Tab切类 · Enter/点击上屏 · Esc关闭"
        PanelMode.NONE -> ""
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = hint,
            fontSize = 9.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            modifier = Modifier.weight(1f)
        )

        val handleColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
        Box(
            modifier = Modifier
                .size(width = 28.dp, height = 20.dp)
                .pointerInteropFilter { ev ->
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            lastRawX = ev.rawX
                            lastRawY = ev.rawY
                            accumDx = 0f
                            accumDy = 0f
                            true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            accumDx += (ev.rawX - lastRawX) / density
                            accumDy += (ev.rawY - lastRawY) / density
                            lastRawX = ev.rawX
                            lastRawY = ev.rawY
                            val dw = accumDx.toInt()
                            val dh = accumDy.toInt()
                            if (dw != 0 || dh != 0) {
                                accumDx -= dw
                                accumDy -= dh
                                callbacks.onResizeDelta(dw, dh)
                            }
                            true
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            callbacks.onResizeEnd()
                            true
                        }
                        else -> false
                    }
                },
            contentAlignment = Alignment.BottomEnd
        ) {
            Canvas(
                modifier = Modifier
                    .padding(end = 1.dp, bottom = 1.dp)
                    .size(11.dp)
            ) {
                val stroke = 1.4.dp.toPx()
                val w = size.width
                val h = size.height
                drawLine(handleColor, Offset(w * 0.25f, h), Offset(w, h * 0.25f), strokeWidth = stroke, cap = StrokeCap.Round)
                drawLine(handleColor, Offset(w * 0.55f, h), Offset(w, h * 0.55f), strokeWidth = stroke, cap = StrokeCap.Round)
                drawLine(handleColor, Offset(w * 0.85f, h), Offset(w, h * 0.85f), strokeWidth = stroke, cap = StrokeCap.Round)
            }
        }
    }
}
