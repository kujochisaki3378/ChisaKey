package com.padkeyext.ui.overlay

import android.content.res.Configuration
import android.view.MotionEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.CursorGlideMode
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
    val onSelectSymbolGroup: (String) -> Unit = {},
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
    isDockedSoftKeyboard: Boolean = false,
    lockedDockedHeightDp: Dp? = null
) {
    if (state.mode == PanelMode.NONE) return

    val settings by AppPrefs.overlayPanelSettings.collectAsState()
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
        val showBottomChin = softProfile.bottomChinEnabled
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
        val numberRowExtra = if (softProfile.showNumberRow && activeCnLayout != ChineseKeyLayout.T9_9) {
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
                .then(if (lockedDockedHeightDp != null) Modifier.height(lockedDockedHeightDp) else Modifier)
                .background(palette.panelBg),
            shape = RoundedCornerShape(0.dp),
            color = palette.panelBg
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (lockedDockedHeightDp != null) Modifier.fillMaxSize() else Modifier)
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
                        .then(
                            if (lockedDockedHeightDp != null) Modifier.weight(1f)
                            else Modifier.height(gridAreaHeight)
                        )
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
                            categoryOrder = settings.symbolCategoryOrder,
                            symbolGroupOrder = settings.symbolGroupOrder,
                            hiddenSymbolGroups = settings.hiddenSymbolGroups,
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
                    val chinH = softProfile.bottomChinHeightDp.coerceIn(
                        AppPrefs.MIN_BOTTOM_CHIN_HEIGHT_DP,
                        AppPrefs.MAX_BOTTOM_CHIN_HEIGHT_DP
                    ).dp
                    val chinHorizPad = softProfile.bottomChinHorizontalPaddingDp.coerceIn(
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
                                callbacks.onSelectSymbolGroup(com.padkeyext.data.symbol.SymbolGroupKey.builtIn(SymbolRepository.CAT_EMOJI))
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
                        callbacks = callbacks,
                        categoryOrder = settings.symbolCategoryOrder,
                        symbolGroupOrder = settings.symbolGroupOrder,
                        hiddenSymbolGroups = settings.hiddenSymbolGroups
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
            HeaderTab("全部", active = state.clipboardTabIndex == 0, palette = palette) { callbacks.onSelectClipTab(0) }
            HeaderTab("置顶", active = state.clipboardTabIndex == 1, palette = palette) { callbacks.onSelectClipTab(1) }
            Spacer(modifier = Modifier.weight(1f))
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
private fun HeaderTab(
    label: String,
    active: Boolean,
    palette: ResolvedKeyboardPalette? = null,
    onClick: () -> Unit
) {
    val activeBg = palette?.enterBg ?: MaterialTheme.colorScheme.primary
    val activeFg = palette?.enterText ?: MaterialTheme.colorScheme.onPrimary
    val inactiveBg = palette?.pillBg ?: MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    val inactiveFg = palette?.pillText ?: MaterialTheme.colorScheme.onSurfaceVariant
    Text(
        text = label,
        fontSize = if (palette != null) 12.sp else 10.5.sp,
        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
        color = if (active) activeFg else inactiveFg,
        modifier = Modifier
            .clip(RoundedCornerShape(if (palette != null) 8.dp else 6.dp))
            .background(if (active) activeBg else inactiveBg)
            .clickable(onClick = onClick)
            .padding(
                horizontal = if (palette != null) 8.dp else 6.dp,
                vertical = if (palette != null) 6.dp else 3.dp
            )
    )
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
