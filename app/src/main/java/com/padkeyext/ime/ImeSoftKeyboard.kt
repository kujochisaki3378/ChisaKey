package com.padkeyext.ime

import com.padkeyext.data.input.KeyHitBounds
import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.CursorGlideMode
import com.padkeyext.data.prefs.InputLanguage
import com.padkeyext.data.prefs.SoftOneHandedMode
import com.padkeyext.data.prefs.SoftCapsLockMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs

/**
 * Tablet & phone borderless soft keyboard featuring:
 * - Landscape split thumb layout duplicating T/Y/G/V/B with live adjustable width (26%..44%)
 * - Flick-up + long-press top corner digits (1-0) and CN/EN/JP punctuation + auto-pair brackets
 * - 2D cursor trackpad mode (horizontal swipe or hold spacebar -> left/right char + up/down line)
 * - Backspace left-swipe batch word/chunk delete with live selection preview & top-bar Undo
 * - Built-in split/full Text Edit panel (arrows, selection toggle, select-all/copy/cut/paste/undo)
 * - 3 height tiers (compact/standard/comfort) + One-handed floating mini keyboard mode
 */
@Composable
fun ImeSoftKeyboard(
    layoutState: SoftKeyboardLayoutState,
    composingState: State<SoftKeyboardComposingState>,
    candidateActions: ImeCandidateActions = ImeCandidateActions(),
    softInputActions: ImeSoftInputActions = ImeSoftInputActions(),
    layoutPanelActions: ImeLayoutAndPanelActions = ImeLayoutAndPanelActions(),
    inlineLexiconActions: ImeInlineLexiconActions = ImeInlineLexiconActions()
) {
    val onChar = softInputActions.onChar
    val onText = softInputActions.onText
    val onPairSymbol = softInputActions.onPairSymbol
    val onBackspace = softInputActions.onBackspace
    val onCursorMove = softInputActions.onCursorMove
    val onSetComposingRaw = softInputActions.onSetComposingRaw
    val onSet123Page = softInputActions.onSet123Page
    val onSelectionDrag = softInputActions.onSelectionDrag
    val onSelectionDragEnd = softInputActions.onSelectionDragEnd
    val onEditAction = softInputActions.onEditAction
    val onSelectCandidate = candidateActions.onSelectCandidate
    val onToggleJapaneseMode = layoutPanelActions.onToggleJapaneseMode
    val onFloatingDrag = layoutPanelActions.onFloatingDrag
    val onFloatingDragEnd = layoutPanelActions.onFloatingDragEnd
    val onOpenClipboard = layoutPanelActions.onOpenClipboard
    val onOpenSymbol = layoutPanelActions.onOpenSymbol
    val onOpenEmoji = layoutPanelActions.onOpenEmoji
    val onSwitchIme = layoutPanelActions.onSwitchIme
    val onDismiss = layoutPanelActions.onDismiss
    val themeSettings by AppPrefs.softKeyboardSettings.collectAsState()
    val isDarkTheme = isSystemInDarkTheme()
    val palette = remember(themeSettings, isDarkTheme) {
        KeyboardThemePresets.resolve(themeSettings, isDarkTheme)
    }
    val config = LocalConfiguration.current
    val density = LocalDensity.current
    val view = LocalView.current

    val isFloating = layoutState.softKeyboardFloating
    val isLandscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
    val isWideScreen = config.screenWidthDp >= 640 && !isFloating
    val isCompactPhone = !isWideScreen && !isFloating
    val isSplit = isWideScreen && layoutState.softKeyboardSplitLandscape
    val activeOneHandedMode = if (isCompactPhone && !isLandscape && !isFloating && !isSplit) {
        themeSettings.softPortraitOneHandedMode
    } else {
        SoftOneHandedMode.OFF
    }
    val activeCnLayoutNow = themeSettings.effectiveChineseKeyLayout(isLandscape)
    val showCompactRailNow = themeSettings.effectiveCompactLeftSymbolRail(isLandscape)

    val is123Page = layoutState.isSoft123Page
    LaunchedEffect(layoutState.inputSessionId, layoutState.isNumericField) {
        onSet123Page(layoutState.isNumericField)
    }

    val isComposingActiveState = remember(composingState) {
        derivedStateOf { composingState.value.composingRaw.isNotEmpty() }
    }
    val composingRawProvider: () -> String = remember(composingState) {
        { composingState.value.composingRaw }
    }
    val composingActiveProvider: () -> Boolean = remember(isComposingActiveState) {
        { isComposingActiveState.value }
    }

    // Auto-learning personal finger touch-offset state (strictly disabled on password/incognito fields!)
    // Isolated in SoftTouchAutoLearnHolder so silent offset writes never recompose the keyboard tree.
    val touchAutoLearn = rememberSoftTouchAutoLearnHolder(
        isComposingActiveState = isComposingActiveState,
        isNoLearningField = layoutState.isNoLearningField,
        enableAutoLearn = themeSettings.enableDynamicKeyHitAutoLearn
    )
    val recordLetterTouchSample: (Char, Float, Float, KeyHitBounds) -> Unit = remember(touchAutoLearn) {
        { ch, tx, ty, b -> touchAutoLearn.recordLetterTouchSample(ch, tx, ty, b) }
    }
    val onTrackedBackspace: () -> Unit = remember(touchAutoLearn, onBackspace) {
        {
            touchAutoLearn.onBackspacePressed()
            onBackspace()
        }
    }
    var isEditPanelOpen by remember { mutableStateOf(false) }
    var isQuickSettingsOpen by remember { mutableStateOf(false) }
    var isCandidateGridExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(layoutState.inputSessionId) {
        isQuickSettingsOpen = false
    }
    var isSelectingInEdit by remember { mutableStateOf(false) }
    val autoShiftMode = when {
        layoutState.inputLanguage != InputLanguage.ENGLISH -> SoftShiftMode.OFF
        layoutState.englishAutoCapCapsLock -> SoftShiftMode.LOCKED
        layoutState.englishAutoCapRequested -> SoftShiftMode.SINGLE
        else -> SoftShiftMode.OFF
    }
    var manualShiftOverride by remember { mutableStateOf<SoftShiftMode?>(null) }
    LaunchedEffect(layoutState.inputLanguage, layoutState.inputSessionId, autoShiftMode) {
        manualShiftOverride = null
    }
    val shiftMode = manualShiftOverride ?: autoShiftMode
    var lastShiftTapMs by remember { mutableStateOf(0L) }
    var isGlidingCursor by remember { mutableStateOf(false) }
    var isSelecting2D by remember { mutableStateOf(false) }
    var isSelecting2DDelete by remember { mutableStateOf(false) }
    var spaceTrackpadRequested by remember { mutableStateOf(false) }
    var activeSpaceSide by remember { mutableIntStateOf(-1) } // -1 none, 0 left/full space, 1 right space
    var isShiftHeld by remember { mutableStateOf(false) }
    var shiftConsumedBySelect by remember { mutableStateOf(false) }
    val swipeDeleteStepsState = remember { mutableIntStateOf(0) }
    var isBackspaceActive by remember { mutableStateOf(false) }
    var isLongPressActive by remember { mutableStateOf(false) }
    val statusBannerState = remember { mutableStateOf("") }
    val showStatusBanner: (String) -> Unit = remember { { msg -> statusBannerState.value = msg } }

    val latestOnCursorMove by rememberUpdatedState(onCursorMove)
    val latestOnSelectionDrag by rememberUpdatedState(onSelectionDrag)
    val latestOnSelectionDragEnd by rememberUpdatedState(onSelectionDragEnd)
    val latestOnEditAction by rememberUpdatedState(onEditAction)
    val latestBackspaceActive by rememberUpdatedState(isBackspaceActive)
    val latestLongPressActive by rememberUpdatedState(isLongPressActive)
    val latestSpaceTrackpad by rememberUpdatedState(spaceTrackpadRequested)
    val latestActiveSpaceSide by rememberUpdatedState(activeSpaceSide)
    val latestShiftHeld by rememberUpdatedState(isShiftHeld)
    val latestEnableShiftSelect by rememberUpdatedState(themeSettings.enableShiftRightSwipeSelect)
    val latestEnableSplitSpaceSelect by rememberUpdatedState(isSplit && themeSettings.enableSplitSpaceSelect)
    val latestSplitSpaceSelectOnRight by rememberUpdatedState(themeSettings.splitSpaceSelectOnRight)
    val latestCursorGlideMode by rememberUpdatedState(themeSettings.cursorGlideMode)
    val latestShiftMode by rememberUpdatedState(shiftMode)
    val latestInputLanguage by rememberUpdatedState(layoutState.inputLanguage)
    val latestThemeSettings by rememberUpdatedState(themeSettings)
    val latestIsSplit by rememberUpdatedState(isSplit)
    val latestIsSelecting2D by rememberUpdatedState(isSelecting2D)
    val latestIsGlidingCursor by rememberUpdatedState(isGlidingCursor)

    LaunchedEffect(Unit) {
        snapshotFlow { statusBannerState.value }.collectLatest { banner ->
            if (banner.isNotEmpty()) {
                delay(850L)
                if (statusBannerState.value == banner) {
                    statusBannerState.value = ""
                }
            }
        }
    }

    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val tappableBottom = WindowInsets.tappableElement.asPaddingValues().calculateBottomPadding()
    val showBottomChin = !isFloating && themeSettings.effectiveBottomChinEnabled(isLandscape)
    val safeBottom = when {
        isFloating -> 8.dp
        showBottomChin && tappableBottom < 20.dp -> navBottom.coerceIn(6.dp, 16.dp)
        showBottomChin -> maxOf(navBottom, 6.dp)
        else -> maxOf(navBottom, 10.dp)
    }
    val keyHeight = when (layoutState.softKeyboardHeightLevel) {
        0 -> when {
            isFloating -> 38.dp
            isCompactPhone -> 46.dp
            else -> 42.dp
        }
        2 -> when {
            isFloating -> 46.dp
            isCompactPhone -> 58.dp
            else -> 54.dp
        }
        else -> when {
            isFloating -> 42.dp
            isCompactPhone -> 52.dp
            else -> 48.dp
        }
    }
    val sideMargin = when {
        isFloating -> 8.dp
        isCompactPhone -> 4.dp
        isSplit -> 10.dp
        else -> 8.dp
    }
    val halfPct = layoutState.softKeyboardSplitHalfPercent.coerceIn(
        AppPrefs.MIN_SPLIT_HALF_PERCENT,
        AppPrefs.MAX_SPLIT_HALF_PERCENT
    )
    val halfWeight = halfPct.toFloat()
    val gapWeight = (100 - halfPct * 2).coerceAtLeast(10).toFloat()
    val keyGap = when {
        isFloating -> 3.dp
        isCompactPhone -> 3.dp
        isSplit && halfPct <= 36 -> 4.dp
        else -> 5.dp
    }
    val punctPack = punctPackFor(layoutState.inputLanguage)
    val enterLabel = layoutState.softEnterLabel.ifEmpty { "↵" }
    val enableFlick = themeSettings.enableFlickUpSubLabel
    val letterLongPressMode = themeSettings.softLetterLongPressMode
    val onLetterLongPressUpper: (Char) -> Unit = remember(onChar) {
        { ch ->
            val up = ch.uppercaseChar()
            onChar(up)
            statusBannerState.value = "大写 $up"
        }
    }

    val spaceGlideSlopPx = with(density) { 18.dp.toPx() }
    val glideSlopPx = with(density) {
        themeSettings.cursorGlideTriggerDp.coerceIn(
            AppPrefs.MIN_CURSOR_GLIDE_TRIGGER_DP,
            AppPrefs.MAX_CURSOR_GLIDE_TRIGGER_DP
        ).dp.toPx()
    }
    val glideStepXPx = with(density) { 14.dp.toPx() }
    val glideStepYPx = with(density) { 22.dp.toPx() }

    val onLetterTap: (Char) -> Unit = remember(onChar) {
        { lower ->
            val curShift = latestShiftMode
            val out = if (curShift != SoftShiftMode.OFF) lower.uppercaseChar() else lower
            onChar(out)
            if (curShift == SoftShiftMode.SINGLE) {
                manualShiftOverride = SoftShiftMode.OFF
            }
        }
    }

    val onSubSymbolInput: (String, Boolean) -> Unit = remember(onPairSymbol) {
        { sym, isFlick ->
            onPairSymbol(sym)
            statusBannerState.value = if (isFlick) "上滑 $sym" else "长按 $sym"
        }
    }

    val onShiftTap: () -> Unit = remember {
        {
            val nowMs = System.currentTimeMillis()
            val curShift = latestShiftMode
            val curSettings = latestThemeSettings
            if (shiftConsumedBySelect) {
                shiftConsumedBySelect = false
                manualShiftOverride = SoftShiftMode.OFF
                lastShiftTapMs = 0L
            } else if (latestInputLanguage == InputLanguage.CHINESE && curSettings.cnShiftSingleTapCapsLock) {
                val next = if (curShift == SoftShiftMode.OFF) SoftShiftMode.LOCKED else SoftShiftMode.OFF
                manualShiftOverride = next
                statusBannerState.value = if (next == SoftShiftMode.LOCKED) "连续大写已开启" else "连续大写已关闭"
                lastShiftTapMs = 0L
            } else {
                val allowDoubleTap = curSettings.softCapsLockMode != SoftCapsLockMode.LONG_PRESS
                if (allowDoubleTap && curShift == SoftShiftMode.SINGLE && (nowMs - lastShiftTapMs) <= 360L) {
                    manualShiftOverride = SoftShiftMode.LOCKED
                    statusBannerState.value = "大写锁定已开启"
                    lastShiftTapMs = 0L
                } else {
                    val next = when (curShift) {
                        SoftShiftMode.OFF -> SoftShiftMode.SINGLE
                        SoftShiftMode.SINGLE -> SoftShiftMode.OFF
                        SoftShiftMode.LOCKED -> SoftShiftMode.OFF
                    }
                    manualShiftOverride = next
                    lastShiftTapMs = if (next == SoftShiftMode.SINGLE) nowMs else 0L
                }
            }
        }
    }

    val onShiftLongPress: () -> Unit = remember {
        {
            if (!shiftConsumedBySelect && !latestIsSelecting2D && !latestIsGlidingCursor &&
                latestThemeSettings.softCapsLockMode != SoftCapsLockMode.DOUBLE_TAP
            ) {
                val next = if (latestShiftMode == SoftShiftMode.LOCKED) SoftShiftMode.OFF else SoftShiftMode.LOCKED
                manualShiftOverride = next
                statusBannerState.value = if (next == SoftShiftMode.LOCKED) "大写锁定已开启" else "大写锁定已关闭"
            }
        }
    }

    val onShiftPressedChanged: (Boolean) -> Unit = remember {
        { held ->
            isShiftHeld = held
            if (held) {
                shiftConsumedBySelect = false
            } else if (shiftConsumedBySelect) {
                // Do NOT clear shiftConsumedBySelect here: SoftKeyCap invokes onPressedChanged(false)
                // immediately before onTap(), so onShiftTap() must still see true and stay OFF.
                manualShiftOverride = SoftShiftMode.OFF
            }
        }
    }

    val onLangLongPress: () -> Unit = remember(onToggleJapaneseMode) {
        {
            val wasJapanese = latestInputLanguage == InputLanguage.JAPANESE
            onToggleJapaneseMode()
            statusBannerState.value = if (wasJapanese) "已切回中文" else "已切换日语"
        }
    }

    val onSpaceLongPressForSide: (Int) -> Unit = remember {
        { side ->
            activeSpaceSide = side
            spaceTrackpadRequested = true
            val curSettings = latestThemeSettings
            val useSelect = latestIsSplit && curSettings.enableSplitSpaceSelect &&
                ((side == 1) == curSettings.splitSpaceSelectOnRight)
            if (useSelect) {
                isSelecting2D = true
                isGlidingCursor = false
            } else {
                isGlidingCursor = true
                isSelecting2D = false
            }
        }
    }
    val onSpaceLongPress: () -> Unit = remember(onSpaceLongPressForSide) {
        { onSpaceLongPressForSide(-1) }
    }
    val enterVModeAction: () -> Unit = remember(onSetComposingRaw) { { onSetComposingRaw("v") } }
    val onInlineLexiconGlideMove: (Int) -> Unit = remember(onCursorMove) { { steps -> onCursorMove(steps, 0) } }
    val onCursorGlidingChange: (Boolean) -> Unit = remember { { isGlidingCursor = it } }
    val onToggleEditPanel: () -> Unit = remember {
        {
            isEditPanelOpen = !isEditPanelOpen
            if (isEditPanelOpen) isQuickSettingsOpen = false else isSelectingInEdit = false
        }
    }
    val onToggleQuickSettings: () -> Unit = remember {
        {
            isQuickSettingsOpen = !isQuickSettingsOpen
            if (isQuickSettingsOpen) {
                isEditPanelOpen = false
                isSelectingInEdit = false
                isCandidateGridExpanded = false
            }
        }
    }
    val onCollapseCandidateGrid: () -> Unit = remember { { isCandidateGridExpanded = false } }
    val onSelectExpandedCandidate: (Int) -> Unit = remember(onSelectCandidate) {
        { idx ->
            isCandidateGridExpanded = false
            onSelectCandidate(idx)
        }
    }
    val topBarLocalActions = remember(onEditAction, onToggleEditPanel, onToggleQuickSettings) {
        SoftTopBarLocalActions(
            onToggleCandidateGrid = { isCandidateGridExpanded = !isCandidateGridExpanded },
            onQuickSelectionAction = { act -> onEditAction(act, false) },
            onToggleEditPanel = onToggleEditPanel,
            onToggleQuickSettings = onToggleQuickSettings
        )
    }

    val langLabel = when (layoutState.inputLanguage) {
        InputLanguage.CHINESE -> "中/EN"
        InputLanguage.ENGLISH -> "EN/中"
        InputLanguage.JAPANESE -> "日/中"
    }

    val outerModifier = if (isFloating) {
        val targetFloatW = when (themeSettings.softFloatingWidthLevel) {
            0 -> 310
            2 -> 420
            else -> 360
        }
        val floatingWidth = (config.screenWidthDp - 20).coerceAtMost(targetFloatW).dp
        val floatAlpha = (themeSettings.softFloatingOpacityPercent.coerceIn(75, 100) / 100f)
        Modifier
            .width(floatingWidth)
            .shadow(10.dp, RoundedCornerShape(16.dp))
            .clip(RoundedCornerShape(16.dp))
            .background(palette.panelBg.copy(alpha = floatAlpha))
            .padding(start = sideMargin, end = sideMargin, top = 6.dp, bottom = safeBottom)
    } else {
        Modifier
            .fillMaxWidth()
            .background(palette.panelBg)
            .padding(start = sideMargin, end = sideMargin, top = 6.dp, bottom = safeBottom)
    }
    val keyboardColumnModifier = if (activeOneHandedMode == SoftOneHandedMode.OFF) {
        outerModifier
    } else {
        Modifier
            .fillMaxWidth()
            .padding(start = sideMargin, end = sideMargin, top = 6.dp, bottom = safeBottom)
    }

    CompositionLocalProvider(
        LocalSoftHapticEnabled provides themeSettings.enableSoftHapticFeedback,
        LocalSoftKeyPopupEnabled provides themeSettings.enableSoftKeyPopup,
        LocalSoftSpaceGraphic provides themeSettings.softSpacebarGraphic,
        LocalSoftShiftHeld provides isShiftHeld,
        LocalSoftSelecting2D provides isSelecting2D,
        LocalSoftComposingActiveProvider provides composingActiveProvider,
        LocalSoftLongPressDelayMs provides themeSettings.softLongPressDelayMs.toLong()
    ) {
    SoftOneHandedContainer(
        mode = activeOneHandedMode,
        palette = palette,
        onSwapHand = {
            AppPrefs.setSoftPortraitOneHandedMode(
                if (activeOneHandedMode == SoftOneHandedMode.LEFT) SoftOneHandedMode.RIGHT else SoftOneHandedMode.LEFT
            )
        },
        onExit = { AppPrefs.setSoftPortraitOneHandedMode(SoftOneHandedMode.OFF) },
        modifier = Modifier.fillMaxWidth().background(palette.panelBg)
    ) {
    Column(
        modifier = keyboardColumnModifier,
        verticalArrangement = Arrangement.spacedBy(if (isFloating) 4.dp else 6.dp)
    ) {
        if (isFloating) {
            val latestDrag by rememberUpdatedState(onFloatingDrag)
            val latestDragEnd by rememberUpdatedState(onFloatingDragEnd)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(22.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.fnBg)
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragEnd = { latestDragEnd() },
                            onDragCancel = { latestDragEnd() }
                        ) { change, dragAmount ->
                            change.consume()
                            latestDrag(dragAmount.x, dragAmount.y)
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(38.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(palette.subText.copy(alpha = 0.45f))
                )
            }
        }

        // On wide screen, show inline 4-field editor above SoftTopBar; on compact phone, show it BELOW SoftTopBar
        // so the floating pinyin Popup above SoftTopBar NEVER covers the 触发/本体/备注 input boxes!
        if (!isCompactPhone) {
            SoftInlineLexiconSlot(
                composingState = composingState,
                isCompactPhone = false,
                palette = palette,
                onGlideMove = onInlineLexiconGlideMove,
                inlineLexiconActions = inlineLexiconActions
            )
        }

        // Isolated top strip: Pinned Pinyin Row + SoftTopBar (reads high-frequency composingState only here)
        SoftTopStripSlot(
            composingState = composingState,
            statusBannerState = statusBannerState,
            swipeDeleteStepsState = swipeDeleteStepsState,
            layoutState = layoutState,
            settings = themeSettings,
            palette = palette,
            screenWidthDp = config.screenWidthDp,
            isLandscape = isLandscape,
            isWideScreen = isWideScreen,
            isCompactPhone = isCompactPhone,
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
            splitHalfPercent = halfPct,
            onShowStatusBanner = showStatusBanner,
            candidateActions = candidateActions,
            softInputActions = softInputActions,
            layoutPanelActions = layoutPanelActions,
            topBarLocalActions = topBarLocalActions
        )

        if (isCompactPhone) {
            SoftInlineLexiconSlot(
                composingState = composingState,
                isCompactPhone = true,
                palette = palette,
                onGlideMove = onInlineLexiconGlideMove,
                inlineLexiconActions = inlineLexiconActions
            )
        }

        val gridRowGap = if (isFloating) 4.dp else if (isCompactPhone) 5.dp else 6.dp
        val activeCnLayoutForHeight = activeCnLayoutNow
        val showNumberRowNow = !isFloating && !is123Page && themeSettings.effectiveShowNumberRow(isLandscape) &&
            (layoutState.inputLanguage != InputLanguage.CHINESE || activeCnLayoutForHeight != ChineseKeyLayout.T9_9)
        val numberRowExtraHeight = if (showNumberRowNow) {
            (keyHeight * 0.72f).coerceAtLeast(32.dp) + gridRowGap
        } else {
            0.dp
        }
        val splitRaiseExtraHeight = if (isSplit && themeSettings.splitVerticalRaiseDp > 0) {
            (themeSettings.splitVerticalRaiseDp + 5).dp
        } else {
            0.dp
        }
        val baseGridHeight = keyHeight * 4 + gridRowGap * 3 + numberRowExtraHeight
        val gridAreaHeight = baseGridHeight + splitRaiseExtraHeight

        if (isEditPanelOpen) {
            SoftTextEditPanel(
                isSplit = isSplit,
                halfWeight = halfWeight,
                gapWeight = gapWeight,
                contentHeight = baseGridHeight,
                bottomRaiseHeight = splitRaiseExtraHeight,
                rowGap = gridRowGap,
                keyGap = keyGap,
                palette = palette,
                selecting = isSelectingInEdit,
                onToggleSelecting = { isSelectingInEdit = !isSelectingInEdit },
                onEditAction = { act -> onEditAction(act, isSelectingInEdit) },
                onBackspace = onBackspace,
                onClose = {
                    isEditPanelOpen = false
                    isSelectingInEdit = false
                }
            )
        } else if (isQuickSettingsOpen) {
            ImeSoftQuickSettingsPanel(
                settings = themeSettings,
                palette = palette,
                height = gridAreaHeight,
                isLandscape = isLandscape,
                isWideScreen = isWideScreen,
                isFloating = isFloating,
                onToggleSplit = layoutPanelActions.onToggleSplit,
                onToggleFloating = layoutPanelActions.onToggleFloating
            )
        } else if (isCandidateGridExpanded) {
            SoftExpandedCandidateGridSlot(
                composingState = composingState,
                height = gridAreaHeight,
                palette = palette,
                onSelectCandidate = onSelectExpandedCandidate,
                onCollapse = onCollapseCandidateGrid
            )
        } else {
        // Place ChemQuickOpsStrip & VModeQuickStrip OUTSIDE the 2D cursor-glide pointerInput container
        // so horizontally scrolling the chemical/V-mode ops bar NEVER triggers cursor glide!
        SoftChemVModeStripSlot(
            composingState = composingState,
            palette = palette,
            onInsert = onText,
            onSetComposingRaw = onSetComposingRaw
        )
        // Interactive Key Area:
        // - 2D Cursor trackpad via horizontal swipe OR hold cursor-spacebar
        // - Scheme C: Hold Shift (left thumb) + 2D swipe anywhere on right half -> 2D batch selection
        // - Scheme D: Split spacebar role division -> designated spacebar 2D swipe -> 2D batch selection
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(glideSlopPx, glideStepXPx, glideStepYPx) {
                    awaitPointerEventScope {
                        var trackId: PointerId? = null
                        var shiftSelectAnchorId: PointerId? = null
                        var shiftSelectDragId: PointerId? = null
                        var shiftSelectDeleteOnRelease = false
                        var downX = 0f
                        var downY = 0f
                        var lastX = 0f
                        var lastY = 0f
                        var accumX = 0f
                        var accumY = 0f
                        var multiTouchSeen = false
                        var gliding = false
                        var selecting = false

                        fun finishSelectionIfActive() {
                            if (!selecting) return
                            selecting = false
                            isSelecting2D = false
                            val shouldDelete = shiftSelectDeleteOnRelease
                            shiftSelectDeleteOnRelease = false
                            isSelecting2DDelete = false
                            latestOnSelectionDragEnd()
                            if (shouldDelete) {
                                latestOnEditAction(SoftEditAction.DELETE_SELECTION_ONLY, false)
                                SoftHapticFeedback.perform(view, SoftHapticKind.BACKSPACE_OR_FN)
                            }
                        }

                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pressedChanges = event.changes.filter { it.pressed }

                            if (pressedChanges.isEmpty()) {
                                finishSelectionIfActive()
                                if (gliding || latestSpaceTrackpad) {
                                    gliding = false
                                    isGlidingCursor = false
                                    spaceTrackpadRequested = false
                                }
                                trackId = null
                                shiftSelectAnchorId = null
                                shiftSelectDragId = null
                                shiftSelectDeleteOnRelease = false
                                isSelecting2DDelete = false
                                multiTouchSeen = false
                                accumX = 0f
                                accumY = 0f
                                continue
                            }

                            // Scheme C: Left thumb holding Shift + second finger (right thumb) 2D drag selects text.
                            // If the second finger starts on Backspace, promote to 2D cross-line select-and-delete!
                            if (latestEnableShiftSelect && latestShiftHeld && pressedChanges.size == 2) {
                                if (shiftSelectAnchorId == null) {
                                    // First finger is the Shift pointer; second is the dragging pointer
                                    val first = pressedChanges.firstOrNull { it.id == trackId } ?: pressedChanges[0]
                                    val second = pressedChanges.first { it.id != first.id }
                                    shiftSelectAnchorId = first.id
                                    shiftSelectDragId = second.id
                                    shiftSelectDeleteOnRelease = latestBackspaceActive
                                    downX = second.position.x
                                    downY = second.position.y
                                    lastX = downX
                                    lastY = downY
                                    accumX = 0f
                                    accumY = 0f
                                    gliding = false
                                    isGlidingCursor = false
                                    continue
                                }
                                val dragCh = pressedChanges.firstOrNull { it.id == shiftSelectDragId }
                                if (dragCh != null) {
                                    if (!selecting && latestBackspaceActive) {
                                        shiftSelectDeleteOnRelease = true
                                    }
                                    val tdx = dragCh.position.x - downX
                                    val tdy = dragCh.position.y - downY
                                    if (!selecting && (abs(tdx) > glideSlopPx * 0.72f || abs(tdy) > glideSlopPx * 0.72f)) {
                                        selecting = true
                                        isSelecting2D = true
                                        isSelecting2DDelete = shiftSelectDeleteOnRelease
                                        shiftConsumedBySelect = true
                                        manualShiftOverride = SoftShiftMode.OFF
                                        lastX = dragCh.position.x
                                        lastY = dragCh.position.y
                                        accumX = 0f
                                        accumY = 0f
                                        dragCh.consume()
                                        SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                        continue
                                    }
                                    if (selecting) {
                                        dragCh.consume()
                                        val deltaX = dragCh.position.x - lastX
                                        val deltaY = dragCh.position.y - lastY
                                        lastX = dragCh.position.x
                                        lastY = dragCh.position.y
                                        accumX += deltaX
                                        accumY += deltaY
                                        while (accumX >= glideStepXPx) {
                                            accumX -= glideStepXPx
                                            latestOnSelectionDrag(+1, 0)
                                            SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                        }
                                        while (accumX <= -glideStepXPx) {
                                            accumX += glideStepXPx
                                            latestOnSelectionDrag(-1, 0)
                                            SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                        }
                                        while (accumY >= glideStepYPx) {
                                            accumY -= glideStepYPx
                                            latestOnSelectionDrag(0, +1)
                                            SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                        }
                                        while (accumY <= -glideStepYPx) {
                                            accumY += glideStepYPx
                                            latestOnSelectionDrag(0, -1)
                                            SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                        }
                                    }
                                    continue
                                }
                            } else if (shiftSelectDragId != null) {
                                // Right thumb or Shift lifted -> finalize selection (and delete if started from Backspace)
                                finishSelectionIfActive()
                                shiftSelectAnchorId = null
                                shiftSelectDragId = null
                                shiftSelectDeleteOnRelease = false
                                isSelecting2DDelete = false
                                multiTouchSeen = true
                                continue
                            }

                            if (pressedChanges.size > 1) {
                                multiTouchSeen = true
                                if (gliding) {
                                    gliding = false
                                    isGlidingCursor = false
                                    spaceTrackpadRequested = false
                                }
                                finishSelectionIfActive()
                                continue
                            }

                            val ch = pressedChanges.first()
                            if (trackId == null) {
                                trackId = ch.id
                                downX = ch.position.x
                                downY = ch.position.y
                                lastX = downX
                                lastY = downY
                                accumX = 0f
                                accumY = 0f
                                multiTouchSeen = false
                                gliding = false
                                selecting = false
                                continue
                            }

                            if (ch.id != trackId) {
                                multiTouchSeen = true
                                continue
                            }

                            val isOnSelectSpace = latestEnableSplitSpaceSelect && latestActiveSpaceSide >= 0 &&
                                ((latestActiveSpaceSide == 1) == latestSplitSpaceSelectOnRight)

                            // Promote into 2D trackpad (cursor OR Scheme D selection) when user long-pressed Spacebar
                            if (!gliding && !selecting && latestSpaceTrackpad && !multiTouchSeen) {
                                if (isOnSelectSpace) {
                                    selecting = true
                                    isSelecting2D = true
                                } else {
                                    gliding = true
                                    isGlidingCursor = true
                                }
                                lastX = ch.position.x
                                lastY = ch.position.y
                                accumX = 0f
                                accumY = 0f
                            }

                            if (multiTouchSeen || latestBackspaceActive || (latestLongPressActive && !gliding && !selecting)) {
                                continue
                            }

                            val totalDx = ch.position.x - downX
                            val totalDy = ch.position.y - downY

                            // Scheme D: swiping in ANY direction from the designated selection spacebar starts 2D selection
                            if (!gliding && !selecting && isOnSelectSpace &&
                                (abs(totalDx) > spaceGlideSlopPx * 0.85f || abs(totalDy) > spaceGlideSlopPx * 0.85f)
                            ) {
                                selecting = true
                                isSelecting2D = true
                                lastX = ch.position.x
                                lastY = ch.position.y
                                accumX = 0f
                                accumY = 0f
                                ch.consume()
                                SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                continue
                            }

                            val glideMode = latestCursorGlideMode
                            val startedOnSpace = latestActiveSpaceSide >= 0
                            val canTriggerHorizGlide = when (glideMode) {
                                CursorGlideMode.OFF -> false
                                CursorGlideMode.SPACE_ONLY -> startedOnSpace
                                CursorGlideMode.FULL_KEYBOARD -> true
                                CursorGlideMode.BOTTOM_BAR -> false
                            }
                            val effectiveGlideSlop = if (startedOnSpace) spaceGlideSlopPx else glideSlopPx
                            val effectiveHorizRatio = if (startedOnSpace) 1.55f else 2.1f
                            if (!gliding && !selecting && canTriggerHorizGlide &&
                                abs(totalDx) > effectiveGlideSlop &&
                                abs(totalDx) > abs(totalDy) * effectiveHorizRatio
                            ) {
                                gliding = true
                                isGlidingCursor = true
                                if (latestShiftHeld) {
                                    shiftConsumedBySelect = true
                                    manualShiftOverride = SoftShiftMode.OFF
                                }
                                lastX = ch.position.x
                                lastY = ch.position.y
                                accumX = 0f
                                accumY = 0f
                                ch.consume()
                                SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                continue
                            }

                            if (gliding || selecting) {
                                ch.consume()
                                val deltaX = ch.position.x - lastX
                                val deltaY = ch.position.y - lastY
                                lastX = ch.position.x
                                lastY = ch.position.y
                                accumX += deltaX
                                accumY += deltaY

                                val dispatch: (Int, Int) -> Unit = if (selecting) latestOnSelectionDrag else latestOnCursorMove
                                while (accumX >= glideStepXPx) {
                                    accumX -= glideStepXPx
                                    dispatch(+1, 0)
                                    SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                }
                                while (accumX <= -glideStepXPx) {
                                    accumX += glideStepXPx
                                    dispatch(-1, 0)
                                    SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                }
                                while (accumY >= glideStepYPx) {
                                    accumY -= glideStepYPx
                                    dispatch(0, +1)
                                    SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                }
                                while (accumY <= -glideStepYPx) {
                                    accumY += glideStepYPx
                                    dispatch(0, -1)
                                    SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                }
                            }
                        }
                    }
                }
        ) {
            val bodyConfig = SoftKeyboardBodyConfig(
                layoutState = layoutState,
                themeSettings = themeSettings,
                palette = palette,
                punctPack = punctPack,
                activeCnLayout = activeCnLayoutNow,
                showCompactRail = showCompactRailNow,
                isLandscape = isLandscape,
                isFloating = isFloating,
                isCompactPhone = isCompactPhone,
                is123Page = is123Page,
                halfPct = halfPct,
                halfWeight = halfWeight,
                gapWeight = gapWeight,
                shiftMode = shiftMode,
                keyHeight = keyHeight,
                keyGap = keyGap,
                gridRowGap = gridRowGap,
                enableFlick = enableFlick,
                letterLongPressMode = letterLongPressMode,
                langLabel = langLabel,
                enterLabel = enterLabel,
                isParentTrackpadActive = isGlidingCursor || isSelecting2D
            )
            val bodyCallbacks = remember(
                softInputActions,
                layoutPanelActions,
                touchAutoLearn,
                onLetterTap,
                onTrackedBackspace,
                onLetterLongPressUpper,
                recordLetterTouchSample,
                onSubSymbolInput,
                onShiftTap,
                onShiftLongPress,
                onShiftPressedChanged,
                enterVModeAction,
                onSpaceLongPress,
                onSpaceLongPressForSide,
                onLangLongPress
            ) {
                SoftKeyboardBodyCallbacks(
                    softInputActions = softInputActions,
                    layoutPanelActions = layoutPanelActions,
                    onLetterTap = onLetterTap,
                    onTrackedBackspace = onTrackedBackspace,
                    onSwipeDeleteStepsChange = { swipeDeleteStepsState.intValue = it },
                    onBackspaceActiveChange = { active ->
                        isBackspaceActive = active
                        softInputActions.onBackspaceHoldChange(active)
                    },
                    onLetterLongPressUpper = onLetterLongPressUpper,
                    onRecordTouchSample = recordLetterTouchSample,
                    learnedOffsetsProvider = { touchAutoLearn.currentOffsets() },
                    onSubSymbolInput = onSubSymbolInput,
                    onShiftTap = onShiftTap,
                    onShiftLongPress = onShiftLongPress,
                    onShiftPressedChanged = onShiftPressedChanged,
                    onEnterVMode = enterVModeAction,
                    onSpaceLongPress = onSpaceLongPress,
                    onSpaceLongPressForSide = onSpaceLongPressForSide,
                    onSpacePressedChangedForSide = { side, held ->
                        activeSpaceSide = if (held) side else if (activeSpaceSide == side) -1 else activeSpaceSide
                    },
                    onLangLongPress = onLangLongPress,
                    onLongPressStateChange = { isLongPressActive = it }
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (isSplit) {
                    SoftSplitKeyboardBody(
                        cfg = bodyConfig,
                        cb = bodyCallbacks,
                        composingState = composingState,
                        isComposingActiveState = isComposingActiveState,
                        composingRawProvider = composingRawProvider
                    )
                } else {
                    SoftFullWidthKeyboardBody(
                        cfg = bodyConfig,
                        cb = bodyCallbacks,
                        composingState = composingState,
                        isComposingActiveState = isComposingActiveState,
                        composingRawProvider = composingRawProvider
                    )
                }
            }
        }
        }

        val isBottomBarCursorEnabled = themeSettings.cursorGlideMode == CursorGlideMode.BOTTOM_BAR
        if (showBottomChin) {
            SoftBottomChinBar(
                heightDp = themeSettings.effectiveBottomChinHeightDp(isLandscape),
                horizontalPaddingDp = themeSettings.effectiveBottomChinHorizontalPaddingDp(isLandscape),
                rightActionId = themeSettings.softBottomChinRightAction,
                palette = palette,
                enableCursorTrackpad = isBottomBarCursorEnabled,
                onCursorMove = onCursorMove,
                onCursorGlidingChange = onCursorGlidingChange,
                onSwitchIme = onSwitchIme,
                onOpenClipboard = onOpenClipboard,
                onOpenEmoji = onOpenEmoji,
                onOpenSymbol = onOpenSymbol,
                onToggleEditPanel = onToggleEditPanel,
                onDismiss = onDismiss
            )
        } else if (isBottomBarCursorEnabled && !isFloating) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .padding(horizontal = 24.dp, vertical = 3.dp),
                contentAlignment = Alignment.Center
            ) {
                BottomCursorTouchStrip(
                    modifier = Modifier
                        .fillMaxWidth(0.84f)
                        .fillMaxHeight(),
                    palette = palette,
                    onCursorMove = onCursorMove,
                    onGlidingChange = onCursorGlidingChange
                )
            }
        }
    }
    }
    }
}
