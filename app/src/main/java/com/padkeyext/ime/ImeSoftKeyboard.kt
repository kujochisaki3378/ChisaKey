package com.padkeyext.ime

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
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.padkeyext.data.input.SmartInputHelper
import com.padkeyext.data.pinyin.ChemFormulaEngine
import com.padkeyext.data.pinyin.ShuangpinScheme
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.CursorGlideMode
import com.padkeyext.data.prefs.InputLanguage
import com.padkeyext.data.prefs.SoftCapsLockMode
import com.padkeyext.data.prefs.SoftKeyboardSettingsSlice
import com.padkeyext.data.prefs.SoftLetterLongPressMode
import com.padkeyext.data.prefs.toSoftKeyboardSlice
import kotlinx.coroutines.delay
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
    state: ImeUiState,
    candidateActions: ImeCandidateActions = ImeCandidateActions(),
    softInputActions: ImeSoftInputActions = ImeSoftInputActions(),
    layoutPanelActions: ImeLayoutAndPanelActions = ImeLayoutAndPanelActions(),
    inlineLexiconActions: ImeInlineLexiconActions = ImeInlineLexiconActions()
) {
    // Wave A2: source every callback from the immutable action bundles; the body below is unchanged.
    val onChar = softInputActions.onChar
    val onText = softInputActions.onText
    val onPairSymbol = softInputActions.onPairSymbol
    val onBackspace = softInputActions.onBackspace
    val onBackspaceSwipePreview = softInputActions.onBackspaceSwipePreview
    val onBackspaceSwipeCommit = softInputActions.onBackspaceSwipeCommit
    val onUndo = softInputActions.onUndo
    val onUndoClipboardPaste = softInputActions.onUndoClipboardPaste
    val onSpace = softInputActions.onSpace
    val onEnter = softInputActions.onEnter
    val onCursorMove = softInputActions.onCursorMove
    val onSetComposingCursor = softInputActions.onSetComposingCursor
    val onSetComposingRaw = softInputActions.onSetComposingRaw
    val onSet123Page = softInputActions.onSet123Page
    val onSelectionDrag = softInputActions.onSelectionDrag
    val onSelectionDragEnd = softInputActions.onSelectionDragEnd
    val onCommitRecentClip = softInputActions.onCommitRecentClip
    val onDismissRecentClip = softInputActions.onDismissRecentClip
    val onEditAction = softInputActions.onEditAction
    val onT9Digit = softInputActions.onT9Digit
    val onT9SelectSyllable = softInputActions.onT9SelectSyllable
    val onT9Clear = softInputActions.onT9Clear
    val onToggleT9 = softInputActions.onToggleT9
    val onSelectCandidate = candidateActions.onSelectCandidate
    val onDismissSuggestions = candidateActions.onDismissSuggestions
    val onForgetCandidate = candidateActions.onForgetCandidate
    val onPinCandidateTop = candidateActions.onPinCandidateTop
    val onDemoteSymbolCandidate = candidateActions.onDemoteSymbolCandidate
    val onBlockSymbolCandidate = candidateActions.onBlockSymbolCandidate
    val onEditSymbolCandidate = candidateActions.onEditSymbolCandidate
    val onPrevPage = candidateActions.onPrevPage
    val onNextPage = candidateActions.onNextPage
    val onToggleChineseMode = layoutPanelActions.onToggleChineseMode
    val onToggleJapaneseMode = layoutPanelActions.onToggleJapaneseMode
    val onToggleSplit = layoutPanelActions.onToggleSplit
    val onToggleNumpadSide = layoutPanelActions.onToggleNumpadSide
    val onAdjustSplitWidth = layoutPanelActions.onAdjustSplitWidth
    val onToggleFloating = layoutPanelActions.onToggleFloating
    val onCycleFloatingAlign = layoutPanelActions.onCycleFloatingAlign
    val onCycleHeight = layoutPanelActions.onCycleHeight
    val onFloatingDrag = layoutPanelActions.onFloatingDrag
    val onFloatingDragEnd = layoutPanelActions.onFloatingDragEnd
    val onOpenClipboard = layoutPanelActions.onOpenClipboard
    val onOpenSymbol = layoutPanelActions.onOpenSymbol
    val onOpenEmoji = layoutPanelActions.onOpenEmoji
    val onSwitchIme = layoutPanelActions.onSwitchIme
    val onDismiss = layoutPanelActions.onDismiss
    val onCycleInlineLexiconCategory = inlineLexiconActions.onCycleCategory
    val onSelectInlineLexiconField = inlineLexiconActions.onSelectField
    val onSaveInlineLexiconDraft = inlineLexiconActions.onSaveDraft
    val onCancelInlineLexiconDraft = inlineLexiconActions.onCancelDraft
    val themeSettings by AppPrefs.softKeyboardSettings.collectAsState()
    val keyTouchOffsetJson by AppPrefs.keyTouchOffsetJsonFlow.collectAsState()
    val palette = KeyboardThemePresets.resolve(themeSettings, isSystemInDarkTheme())
    val config = LocalConfiguration.current
    val density = LocalDensity.current
    val view = LocalView.current

    val isFloating = state.softKeyboardFloating
    val isLandscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
    val isWideScreen = config.screenWidthDp >= 640 && !isFloating
    val isCompactPhone = !isWideScreen && !isFloating
    val isSplit = isWideScreen && state.softKeyboardSplitLandscape
    val activeCnLayoutNow = themeSettings.effectiveChineseKeyLayout(isLandscape)
    val showCompactRailNow = themeSettings.effectiveCompactLeftSymbolRail(isLandscape)

    val is123Page = state.isSoft123Page
    LaunchedEffect(state.inputSessionId, state.isNumericField) {
        onSet123Page(state.isNumericField)
    }

    // Auto-learning personal finger touch-offset state (strictly disabled on password/incognito fields!)
    var learnedOffsets by remember(keyTouchOffsetJson) {
        mutableStateOf(DynamicKeyHitModel.parseOffsets(keyTouchOffsetJson))
    }
    data class PendingTouchSample(val ch: Char, val x: Float, val y: Float, val bounds: KeyHitBounds, val timeMs: Long)
    val pendingWordSamples = remember { ArrayList<PendingTouchSample>(16) }
    var lastDeletedSample by remember { mutableStateOf<PendingTouchSample?>(null) }
    var lastDeletedAtMs by remember { mutableStateOf(0L) }
    var prevComposingLen by remember { mutableIntStateOf(0) }

    LaunchedEffect(state.composingRaw, state.isNoLearningField, themeSettings.enableDynamicKeyHitAutoLearn) {
        val curLen = state.composingRaw.length
        if (prevComposingLen > 0 && curLen == 0) {
            // Word committed -> apply positive EMA learning if allowed
            if (!state.isNoLearningField && themeSettings.enableDynamicKeyHitAutoLearn && pendingWordSamples.isNotEmpty()) {
                val updated = HashMap(learnedOffsets)
                for (s in pendingWordSamples) {
                    updated[s.ch] = DynamicKeyHitModel.updateLearnedOffset(
                        current = updated[s.ch],
                        touchX = s.x,
                        touchY = s.y,
                        bounds = s.bounds,
                        isCorrection = false
                    )
                }
                learnedOffsets = updated
                AppPrefs.setKeyTouchOffsetJsonSilent(DynamicKeyHitModel.serializeOffsets(updated))
            }
            pendingWordSamples.clear()
        }
        prevComposingLen = curLen
    }

    val recordLetterTouchSample: (Char, Float, Float, KeyHitBounds) -> Unit = { ch, tx, ty, b ->
        if (!state.isNoLearningField && themeSettings.enableDynamicKeyHitAutoLearn) {
            val now = System.currentTimeMillis()
            val del = lastDeletedSample
            if (del != null && (now - lastDeletedAtMs) <= 1300L && del.ch != ch) {
                // User just deleted an adjacent mistaken key and tapped `ch`: strong corrective sample!
                val updated = HashMap(learnedOffsets)
                updated[ch] = DynamicKeyHitModel.updateLearnedOffset(
                    current = updated[ch],
                    touchX = del.x,
                    touchY = del.y,
                    bounds = b,
                    isCorrection = true
                )
                learnedOffsets = updated
                AppPrefs.setKeyTouchOffsetJsonSilent(DynamicKeyHitModel.serializeOffsets(updated))
                lastDeletedSample = null
            }
            if (pendingWordSamples.size < 24) {
                pendingWordSamples.add(PendingTouchSample(ch, tx, ty, b, now))
            }
        }
    }

    val onTrackedBackspace: () -> Unit = {
        if (pendingWordSamples.isNotEmpty()) {
            lastDeletedSample = pendingWordSamples.removeAt(pendingWordSamples.lastIndex)
            lastDeletedAtMs = System.currentTimeMillis()
        }
        onBackspace()
    }
    var isEditPanelOpen by remember { mutableStateOf(false) }
    var isCandidateGridExpanded by remember { mutableStateOf(false) }
    var isSelectingInEdit by remember { mutableStateOf(false) }
    LaunchedEffect(state.composingRaw.isEmpty()) {
        if (state.composingRaw.isEmpty()) isCandidateGridExpanded = false
    }
    var shiftMode by remember { mutableStateOf(SoftShiftMode.OFF) }
    var lastShiftTapMs by remember { mutableStateOf(0L) }
    var isGlidingCursor by remember { mutableStateOf(false) }
    var isSelecting2D by remember { mutableStateOf(false) }
    var isSelecting2DDelete by remember { mutableStateOf(false) }
    var spaceTrackpadRequested by remember { mutableStateOf(false) }
    var activeSpaceSide by remember { mutableIntStateOf(-1) } // -1 none, 0 left/full space, 1 right space
    var isShiftHeld by remember { mutableStateOf(false) }
    var shiftConsumedBySelect by remember { mutableStateOf(false) }
    var swipeDeleteSteps by remember { mutableIntStateOf(0) }
    var isBackspaceActive by remember { mutableStateOf(false) }
    var isLongPressActive by remember { mutableStateOf(false) }
    var statusBanner by remember { mutableStateOf("") }

    val latestOnCursorMove by rememberUpdatedState(onCursorMove)
    val latestOnSelectionDrag by rememberUpdatedState(onSelectionDrag)
    val latestOnSelectionDragEnd by rememberUpdatedState(onSelectionDragEnd)
    val latestOnEditAction by rememberUpdatedState(onEditAction)
    val latestOnBackspace by rememberUpdatedState(onBackspace)
    val latestBackspaceActive by rememberUpdatedState(isBackspaceActive)
    val latestLongPressActive by rememberUpdatedState(isLongPressActive)
    val latestSpaceTrackpad by rememberUpdatedState(spaceTrackpadRequested)
    val latestActiveSpaceSide by rememberUpdatedState(activeSpaceSide)
    val latestShiftHeld by rememberUpdatedState(isShiftHeld)
    val latestEnableShiftSelect by rememberUpdatedState(themeSettings.enableShiftRightSwipeSelect)
    val latestEnableSplitSpaceSelect by rememberUpdatedState(isSplit && themeSettings.enableSplitSpaceSelect)
    val latestSplitSpaceSelectOnRight by rememberUpdatedState(themeSettings.splitSpaceSelectOnRight)
    val latestCursorGlideMode by rememberUpdatedState(themeSettings.cursorGlideMode)

    LaunchedEffect(statusBanner) {
        if (statusBanner.isNotEmpty()) {
            delay(850L)
            statusBanner = ""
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
    val keyHeight = when (state.softKeyboardHeightLevel) {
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
    val halfPct = state.softKeyboardSplitHalfPercent.coerceIn(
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
    val punctPack = punctPackFor(state.inputLanguage)
    val enterLabel = state.softEnterLabel.ifEmpty { "↵" }
    val enableFlick = themeSettings.enableFlickUpSubLabel
    val letterLongPressMode = themeSettings.softLetterLongPressMode
    val enableLongPressSub = letterLongPressMode == SoftLetterLongPressMode.SUB_SYMBOL
    val longPressUppercase = letterLongPressMode == SoftLetterLongPressMode.UPPERCASE_LETTER
    val onLetterLongPressUpper: (Char) -> Unit = { ch ->
        val up = ch.uppercaseChar()
        onChar(up)
        statusBanner = "大写 $up"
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

    val onLetterTap: (Char) -> Unit = { lower ->
        val out = if (shiftMode != SoftShiftMode.OFF) lower.uppercaseChar() else lower
        onChar(out)
        if (shiftMode == SoftShiftMode.SINGLE) {
            shiftMode = SoftShiftMode.OFF
        }
    }

    val onSubSymbolInput: (String, Boolean) -> Unit = { sym, isFlick ->
        onPairSymbol(sym)
        statusBanner = if (isFlick) "上滑 $sym" else "长按 $sym"
    }

    val onShiftTap: () -> Unit = {
        val nowMs = System.currentTimeMillis()
        if (shiftConsumedBySelect) {
            shiftConsumedBySelect = false
            shiftMode = SoftShiftMode.OFF
            lastShiftTapMs = 0L
        } else if (state.inputLanguage == InputLanguage.CHINESE && themeSettings.cnShiftSingleTapCapsLock) {
            shiftMode = if (shiftMode == SoftShiftMode.OFF) SoftShiftMode.LOCKED else SoftShiftMode.OFF
            statusBanner = if (shiftMode == SoftShiftMode.LOCKED) "连续大写已开启" else "连续大写已关闭"
            lastShiftTapMs = 0L
        } else {
            val allowDoubleTap = themeSettings.softCapsLockMode != SoftCapsLockMode.LONG_PRESS
            if (allowDoubleTap && shiftMode == SoftShiftMode.SINGLE && (nowMs - lastShiftTapMs) <= 360L) {
                shiftMode = SoftShiftMode.LOCKED
                statusBanner = "大写锁定已开启"
                lastShiftTapMs = 0L
            } else {
                shiftMode = when (shiftMode) {
                    SoftShiftMode.OFF -> SoftShiftMode.SINGLE
                    SoftShiftMode.SINGLE -> SoftShiftMode.OFF
                    SoftShiftMode.LOCKED -> SoftShiftMode.OFF
                }
                lastShiftTapMs = if (shiftMode == SoftShiftMode.SINGLE) nowMs else 0L
            }
        }
    }

    val onShiftLongPress: () -> Unit = {
        if (!shiftConsumedBySelect && !isSelecting2D && !isGlidingCursor &&
            themeSettings.softCapsLockMode != SoftCapsLockMode.DOUBLE_TAP
        ) {
            shiftMode = if (shiftMode == SoftShiftMode.LOCKED) SoftShiftMode.OFF else SoftShiftMode.LOCKED
            statusBanner = if (shiftMode == SoftShiftMode.LOCKED) "大写锁定已开启" else "大写锁定已关闭"
        }
    }

    val onShiftPressedChanged: (Boolean) -> Unit = { held ->
        isShiftHeld = held
        if (held) {
            shiftConsumedBySelect = false
        } else if (shiftConsumedBySelect) {
            // Do NOT clear shiftConsumedBySelect here: SoftKeyCap invokes onPressedChanged(false)
            // immediately before onTap(), so onShiftTap() must still see true and stay OFF.
            shiftMode = SoftShiftMode.OFF
        }
    }

    val onLangLongPress: () -> Unit = {
        onToggleJapaneseMode()
        statusBanner = if (state.inputLanguage == InputLanguage.JAPANESE) "已切回中文" else "已切换日语"
    }

    val onSpaceLongPressForSide: (Int) -> Unit = { side ->
        activeSpaceSide = side
        spaceTrackpadRequested = true
        val useSelect = isSplit && themeSettings.enableSplitSpaceSelect &&
            ((side == 1) == themeSettings.splitSpaceSelectOnRight)
        if (useSelect) {
            isSelecting2D = true
            isGlidingCursor = false
        } else {
            isGlidingCursor = true
            isSelecting2D = false
        }
    }
    val onSpaceLongPress: () -> Unit = { onSpaceLongPressForSide(-1) }

    val langLabel = when (state.inputLanguage) {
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

    CompositionLocalProvider(
        LocalSoftHapticEnabled provides themeSettings.enableSoftHapticFeedback,
        LocalSoftKeyPopupEnabled provides themeSettings.enableSoftKeyPopup,
        LocalSoftSpaceGraphic provides themeSettings.softSpacebarGraphic,
        LocalSoftShiftHeld provides isShiftHeld,
        LocalSoftSelecting2D provides isSelecting2D,
        LocalSoftComposingActive provides state.composingRaw.isNotEmpty()
    ) {
    Column(
        modifier = outerModifier,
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
            state.inlineLexiconDraft?.let { draft ->
                InlineLexiconEditorBar(
                    draft = draft,
                    isCompactPhone = false,
                    palette = palette,
                    onCycleCategory = onCycleInlineLexiconCategory,
                    onSelectField = onSelectInlineLexiconField,
                    onGlideMove = { steps -> onCursorMove(steps, 0) },
                    onSave = onSaveInlineLexiconDraft,
                    onCancel = onCancelInlineLexiconDraft
                )
            }
        }

        // Optional dedicated pinned pinyin row above candidate strip (independent per orientation)
        val usePinnedPinyinRow = themeSettings.effectivePinnedPinyinRow(isLandscape) &&
            state.composingRaw.isNotEmpty() &&
            !isEditPanelOpen &&
            !isSelecting2D
        if (usePinnedPinyinRow) {
            val rawDisplay = state.composingDisplay.ifEmpty { state.composingRaw }
            val effectiveSpScheme = if (state.inputLanguage == InputLanguage.CHINESE) {
                themeSettings.shuangpinScheme
            } else {
                ShuangpinScheme.OFF
            }
            val caretOffset = SmartInputHelper.mapRawCursorToDisplayIndex(
                display = rawDisplay,
                rawCursor = state.composingCursor,
                rawInput = state.composingRaw,
                shuangpinScheme = effectiveSpScheme,
                shuangpinShowRawKeys = themeSettings.shuangpinDisplayRawKeys
            ).coerceIn(0, rawDisplay.length)
            val delStartRaw = (state.composingCursor - state.composingSwipeDeleteCount).coerceAtLeast(0)
            val delStartDisp = if (state.composingSwipeDeleteCount > 0) {
                SmartInputHelper.mapRawCursorToDisplayIndex(
                    display = rawDisplay,
                    rawCursor = delStartRaw,
                    rawInput = state.composingRaw,
                    shuangpinScheme = effectiveSpScheme,
                    shuangpinShowRawKeys = themeSettings.shuangpinDisplayRawKeys
                ).coerceIn(0, caretOffset)
            } else -1
            var pinnedPinyinEditing by remember(state.composingRaw.isEmpty()) { mutableStateOf(false) }
            val isSwipeDelPinyin = state.composingSwipeDeleteCount > 0
            val isEditingPinned = pinnedPinyinEditing || isGlidingCursor || isSwipeDelPinyin || state.composingCursor < state.composingRaw.length
            val pinnedShape = RoundedCornerShape(8.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (isEditingPinned) 44.dp else 34.dp)
                    .clip(pinnedShape)
                    .background(
                        when {
                            isSwipeDelPinyin -> palette.dangerBg.copy(alpha = 0.45f)
                            isEditingPinned -> palette.accentBg.copy(alpha = 0.55f)
                            else -> palette.fnBg.copy(alpha = 0.62f)
                        }
                    )
                    .then(
                        if (isEditingPinned) {
                            Modifier.border(1.2.dp, if (isSwipeDelPinyin) palette.dangerText else palette.enterBg, pinnedShape)
                        } else Modifier
                    )
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                BlinkingComposingText(
                    rawDisplay = rawDisplay,
                    composingRawLength = state.composingRaw.length,
                    caretOffset = caretOffset,
                    fontSize = if (isEditingPinned) 25.sp else 19.sp,
                    letterSpacing = if (isEditingPinned) 3.2.sp else 1.2.sp,
                    textColor = palette.accentText,
                    caretColor = palette.enterBg,
                    deleteHighlightStartDisplay = delStartDisp,
                    deleteHighlightEndDisplay = if (isSwipeDelPinyin) caretOffset else -1,
                    dangerBg = palette.dangerBg,
                    dangerText = palette.dangerText,
                    touchPadHorizontal = 8.dp,
                    composingRaw = state.composingRaw,
                    shuangpinScheme = effectiveSpScheme,
                    shuangpinShowRawKeys = themeSettings.shuangpinDisplayRawKeys,
                    modifier = Modifier.fillMaxHeight(),
                    onSetComposingCursor = { pos ->
                        pinnedPinyinEditing = pos < state.composingRaw.length
                        onSetComposingCursor(pos)
                    }
                )
                // Full trailing blank area clickable to jump cursor straight back to end of pinyin
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable {
                            pinnedPinyinEditing = false
                            onSetComposingCursor(state.composingRaw.length)
                        },
                    contentAlignment = Alignment.CenterEnd
                ) {
                    when {
                        isSwipeDelPinyin -> Text(
                            text = "松手删 ${state.composingSwipeDeleteCount} 字 · 右滑微调",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.dangerText,
                            maxLines = 1,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                        isGlidingCursor -> Text(
                            text = "◀▶ 滑移中",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.accentText,
                            maxLines = 1,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                        state.composingCursor < state.composingRaw.length -> Text(
                            text = "点此回末尾 ⇥",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.accentText.copy(alpha = 0.88f),
                            maxLines = 1,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                        state.composingHint.isNotEmpty() -> Text(
                            text = "→${state.composingHint}",
                            fontSize = 11.5.sp,
                            color = palette.subText,
                            maxLines = 1,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                    }
                }
            }
        }

        // Top Strip: Cursor 2D trackpad / 2D Selection / Swipe-delete / Candidates + Blue Micro-Trackpad / Recent Clip / Custom Toolbar
        SoftTopBar(
            state = state,
            settings = themeSettings,
            palette = palette,
            screenWidthDp = config.screenWidthDp,
            isLandscape = isLandscape,
            isWideScreen = isWideScreen,
            isCompactPhone = isCompactPhone,
            hideInlinePinyin = usePinnedPinyinRow,
            showBottomChin = showBottomChin,
            isSplit = isSplit,
            isFloating = isFloating,
            is123Page = is123Page,
            isEditPanelOpen = isEditPanelOpen,
            isCandidateGridExpanded = isCandidateGridExpanded,
            isGlidingCursor = isGlidingCursor,
            isSelecting2D = isSelecting2D,
            isSelecting2DDelete = isSelecting2DDelete,
            swipeDeleteSteps = swipeDeleteSteps,
            statusBanner = statusBanner,
            splitHalfPercent = halfPct,
            candidateActions = candidateActions.copy(
                onSelectCandidate = onSelectCandidate,
                onDismissSuggestions = onDismissSuggestions,
                onForgetCandidate = { idx ->
                    onForgetCandidate(idx)
                    statusBanner = "已忘词删除"
                },
                onPinCandidateTop = { idx ->
                    onPinCandidateTop(idx)
                    statusBanner = "已置顶为首选"
                },
                onDemoteSymbolCandidate = { idx ->
                    onDemoteSymbolCandidate(idx)
                    statusBanner = "已降低符号联想频率"
                },
                onBlockSymbolCandidate = { idx ->
                    onBlockSymbolCandidate(idx)
                    statusBanner = "已屏蔽该符号联想"
                },
                onEditSymbolCandidate = onEditSymbolCandidate,
                onPrevPage = onPrevPage,
                onNextPage = onNextPage
            ),
            softInputActions = softInputActions.copy(
                onSetComposingCursor = onSetComposingCursor,
                onUndo = onUndo,
                onUndoClipboardPaste = onUndoClipboardPaste,
                onCommitRecentClip = onCommitRecentClip,
                onDismissRecentClip = onDismissRecentClip,
                onToggleT9 = onToggleT9
            ),
            layoutPanelActions = layoutPanelActions.copy(
                onToggleSplit = onToggleSplit,
                onToggleNumpadSide = {
                    onToggleNumpadSide()
                    statusBanner = if (state.softKeyboardNumpadLeft) "九宫格已移至右侧" else "九宫格已移至左侧"
                },
                onAdjustSplitWidth = { delta ->
                    onAdjustSplitWidth(delta)
                    val nextPct = (halfPct + delta).coerceIn(
                        AppPrefs.MIN_SPLIT_HALF_PERCENT,
                        AppPrefs.MAX_SPLIT_HALF_PERCENT
                    )
                    statusBanner = "单侧宽度 $nextPct%"
                },
                onToggleFloating = onToggleFloating,
                onCycleFloatingAlign = {
                    onCycleFloatingAlign()
                    val nextLabel = when ((state.softKeyboardFloatingAlign + 1) % 3) {
                        0 -> "靠左"
                        1 -> "居中"
                        else -> "靠右"
                    }
                    statusBanner = "浮窗$nextLabel"
                },
                onCycleHeight = {
                    onCycleHeight()
                    val nextLabel = when ((state.softKeyboardHeightLevel + 1) % 3) {
                        0 -> "紧凑"
                        1 -> "标准"
                        else -> "舒适"
                    }
                    statusBanner = "键高：$nextLabel"
                },
                onFloatingDrag = onFloatingDrag,
                onFloatingDragEnd = onFloatingDragEnd,
                onOpenClipboard = onOpenClipboard,
                onOpenEmoji = onOpenEmoji,
                onSwitchIme = onSwitchIme,
                onDismiss = onDismiss
            ),
            topBarLocalActions = SoftTopBarLocalActions(
                onToggleCandidateGrid = { isCandidateGridExpanded = !isCandidateGridExpanded },
                onQuickSelectionAction = { act -> onEditAction(act, false) },
                onToggleEditPanel = {
                    isEditPanelOpen = !isEditPanelOpen
                    if (!isEditPanelOpen) isSelectingInEdit = false
                }
            )
        )

        if (isCompactPhone) {
            state.inlineLexiconDraft?.let { draft ->
                InlineLexiconEditorBar(
                    draft = draft,
                    isCompactPhone = true,
                    palette = palette,
                    onCycleCategory = onCycleInlineLexiconCategory,
                    onSelectField = onSelectInlineLexiconField,
                    onGlideMove = { steps -> onCursorMove(steps, 0) },
                    onSave = onSaveInlineLexiconDraft,
                    onCancel = onCancelInlineLexiconDraft
                )
            }
        }

        val gridRowGap = if (isFloating) 4.dp else if (isCompactPhone) 5.dp else 6.dp
        val activeCnLayoutForHeight = activeCnLayoutNow
        val showNumberRowNow = !isFloating && !is123Page && themeSettings.effectiveShowNumberRow(isLandscape) &&
            (state.inputLanguage != InputLanguage.CHINESE || activeCnLayoutForHeight != ChineseKeyLayout.T9_9)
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
        } else if (isCandidateGridExpanded && state.composingRaw.isNotEmpty() && state.candidates.isNotEmpty()) {
            ExpandedCandidateGridPanel(
                candidates = state.candidates,
                selectedIndex = state.selectedCandidateIndex,
                height = gridAreaHeight,
                palette = palette,
                onSelectCandidate = { idx ->
                    isCandidateGridExpanded = false
                    onSelectCandidate(idx)
                },
                onCollapse = { isCandidateGridExpanded = false }
            )
        } else {
        // Place ChemQuickOpsStrip & VModeQuickStrip OUTSIDE the 2D cursor-glide pointerInput container
        // so horizontally scrolling the chemical/V-mode ops bar NEVER triggers cursor glide!
        val isChemModeActive = ChemFormulaEngine.isChemModeRaw(state.composingRaw)
        val isVModeStripActive = !isChemModeActive &&
            state.inputLanguage == InputLanguage.CHINESE &&
            state.composingRaw.startsWith("v", ignoreCase = true)
        if (isChemModeActive) {
            ChemQuickOpsStrip(
                palette = palette,
                onInsert = onText,
                onExit = { onSetComposingRaw("") }
            )
        } else if (isVModeStripActive) {
            VModeQuickStrip(
                composingRaw = state.composingRaw,
                palette = palette,
                onSelectPrefix = onSetComposingRaw
            )
        }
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
                                        shiftMode = SoftShiftMode.OFF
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
                                    shiftMode = SoftShiftMode.OFF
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
            val enterVModeAction: () -> Unit = { onSetComposingRaw("v") }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (isSplit) {
                val activeSplitCnLayout = activeCnLayoutNow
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
                                onChar = onLetterTap,
                                onText = onText,
                                onBackspace = onTrackedBackspace,
                                onBackspaceSwipePreview = { steps ->
                                    swipeDeleteSteps = steps
                                    onBackspaceSwipePreview(steps)
                                },
                                onBackspaceSwipeCommit = { steps ->
                                    swipeDeleteSteps = 0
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
                                onLetterLongPressUpper = onLetterLongPressUpper,
                                onSubSymbol = onSubSymbolInput,
                                onShiftTap = onShiftTap,
                                onShiftLongPress = onShiftLongPress,
                                onShiftPressedChanged = onShiftPressedChanged,
                                onBackspaceActiveChange = { active ->
                        isBackspaceActive = active
                        softInputActions.onBackspaceHoldChange(active)
                    },
                                onEnterVMode = enterVModeAction,
                                onTo123 = { onSet123Page(true) },
                                onLeftSpaceLongPress = { onSpaceLongPressForSide(0) },
                                onRightSpaceLongPress = { onSpaceLongPressForSide(1) },
                                onLeftSpacePressedChanged = { held ->
                                    activeSpaceSide = if (held) 0 else if (activeSpaceSide == 0) -1 else activeSpaceSide
                                },
                                onRightSpacePressedChanged = { held ->
                                    activeSpaceSide = if (held) 1 else if (activeSpaceSide == 1) -1 else activeSpaceSide
                                },
                                onLangLongPress = onLangLongPress,
                                onLongPressStateChange = { isLongPressActive = it }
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
                                        onSubSymbol = onSubSymbolInput,
                                        onEnterVMode = enterVModeAction,
                                        onTo123 = { onSet123Page(true) },
                                        onSpaceLongPress = { onSpaceLongPressForSide(0) },
                                        onSpacePressedChanged = { held ->
                                            activeSpaceSide = if (held) 0 else if (activeSpaceSide == 0) -1 else activeSpaceSide
                                        },
                                        onLangLongPress = onLangLongPress,
                                        onLongPressStateChange = { isLongPressActive = it }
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
                                        onShiftTap = onShiftTap,
                                        onShiftLongPress = onShiftLongPress,
                                        onShiftPressedChanged = onShiftPressedChanged,
                                        onSubSymbol = onSubSymbolInput,
                                        onEnterVMode = enterVModeAction,
                                        onTo123 = { onSet123Page(true) },
                                        onSpaceLongPress = { onSpaceLongPressForSide(0) },
                                        onSpacePressedChanged = { held ->
                                            activeSpaceSide = if (held) 0 else if (activeSpaceSide == 0) -1 else activeSpaceSide
                                        },
                                        onLongPressStateChange = { isLongPressActive = it }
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
                                        onChar = onLetterTap,
                                        onText = onText,
                                        onSpace = onSpace
                                    ),
                                    layoutPanelActions = layoutPanelActions.copy(
                                        onOpenSymbol = onOpenSymbol
                                    ),
                                    gestureActions = SoftAbcGestureActions(
                                        onLetterLongPressUpper = onLetterLongPressUpper,
                                        onSubSymbol = onSubSymbolInput,
                                        onShiftTap = onShiftTap,
                                        onShiftLongPress = onShiftLongPress,
                                        onShiftPressedChanged = onShiftPressedChanged,
                                        onEnterVMode = enterVModeAction,
                                        onTo123 = { onSet123Page(true) },
                                        onSpaceLongPress = { onSpaceLongPressForSide(0) },
                                        onSpacePressedChanged = { held ->
                                            activeSpaceSide = if (held) 0 else if (activeSpaceSide == 0) -1 else activeSpaceSide
                                        },
                                        onLongPressStateChange = { isLongPressActive = it }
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
                                    onBackspaceActiveChange = { active ->
                        isBackspaceActive = active
                        softInputActions.onBackspaceHoldChange(active)
                    },
                                    onBackspaceSwipeSteps = { steps ->
                                        swipeDeleteSteps = steps
                                        onBackspaceSwipePreview(steps)
                                    },
                                    onBackspaceSwipeCommit = { steps ->
                                        swipeDeleteSteps = 0
                                        onBackspaceSwipeCommit(steps)
                                    },
                                    onOpenSymbol = onOpenSymbol,
                                    onToAbc = { onSet123Page(false) },
                                    onSpace = onSpace,
                                    onSpaceLongPress = onSpaceLongPress,
                                    onEnter = onEnter,
                                    onToggleChineseMode = onToggleChineseMode,
                                    onLangLongPress = onLangLongPress,
                                    onLongPressStateChange = { isLongPressActive = it }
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
                                    onSpaceLongPress = onSpaceLongPress,
                                    onEnter = onEnter,
                                    onToggleChineseMode = onToggleChineseMode,
                                    onLangLongPress = onLangLongPress,
                                    onLongPressStateChange = { isLongPressActive = it }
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
                                            swipeDeleteSteps = steps
                                            onBackspaceSwipePreview(steps)
                                        },
                                        onBackspaceSwipeCommit = { steps ->
                                            swipeDeleteSteps = 0
                                            onBackspaceSwipeCommit(steps)
                                        },
                                        onSpace = onSpace,
                                        onEnter = onEnter
                                    ),
                                    layoutPanelActions = layoutPanelActions.copy(
                                        onToggleChineseMode = onToggleChineseMode
                                    ),
                                    gestureActions = SoftAbcGestureActions(
                                        onSubSymbol = onSubSymbolInput,
                                        onBackspaceActiveChange = { active ->
                        isBackspaceActive = active
                        softInputActions.onBackspaceHoldChange(active)
                    },
                                        onTo123 = { onSet123Page(true) },
                                        onSpaceLongPress = { onSpaceLongPressForSide(1) },
                                        onSpacePressedChanged = { held ->
                                            activeSpaceSide = if (held) 1 else if (activeSpaceSide == 1) -1 else activeSpaceSide
                                        },
                                        onLangLongPress = onLangLongPress,
                                        onLongPressStateChange = { isLongPressActive = it }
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
                                            swipeDeleteSteps = steps
                                            onBackspaceSwipePreview(steps)
                                        },
                                        onBackspaceSwipeCommit = { steps ->
                                            swipeDeleteSteps = 0
                                            onBackspaceSwipeCommit(steps)
                                        },
                                        onSpace = onSpace,
                                        onEnter = onEnter
                                    ),
                                    layoutPanelActions = layoutPanelActions.copy(
                                        onToggleChineseMode = onToggleChineseMode
                                    ),
                                    gestureActions = SoftAbcGestureActions(
                                        onSubSymbol = onSubSymbolInput,
                                        onBackspaceActiveChange = { active ->
                        isBackspaceActive = active
                        softInputActions.onBackspaceHoldChange(active)
                    },
                                        onTo123 = { onSet123Page(true) },
                                        onSpaceLongPress = { onSpaceLongPressForSide(1) },
                                        onSpacePressedChanged = { held ->
                                            activeSpaceSide = if (held) 1 else if (activeSpaceSide == 1) -1 else activeSpaceSide
                                        },
                                        onLangLongPress = onLangLongPress,
                                        onLongPressStateChange = { isLongPressActive = it }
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
                                        onChar = onLetterTap,
                                        onText = onText,
                                        onBackspace = onBackspace,
                                        onBackspaceSwipePreview = { steps ->
                                            swipeDeleteSteps = steps
                                            onBackspaceSwipePreview(steps)
                                        },
                                        onBackspaceSwipeCommit = { steps ->
                                            swipeDeleteSteps = 0
                                            onBackspaceSwipeCommit(steps)
                                        },
                                        onSpace = onSpace,
                                        onEnter = onEnter
                                    ),
                                    layoutPanelActions = layoutPanelActions.copy(
                                        onToggleChineseMode = onToggleChineseMode
                                    ),
                                    gestureActions = SoftAbcGestureActions(
                                        onLetterLongPressUpper = onLetterLongPressUpper,
                                        onSubSymbol = onSubSymbolInput,
                                        onShiftTap = onShiftTap,
                                        onShiftLongPress = onShiftLongPress,
                                        onShiftPressedChanged = onShiftPressedChanged,
                                        onBackspaceActiveChange = { active ->
                        isBackspaceActive = active
                        softInputActions.onBackspaceHoldChange(active)
                    },
                                        onSpaceLongPress = { onSpaceLongPressForSide(1) },
                                        onSpacePressedChanged = { held ->
                                            activeSpaceSide = if (held) 1 else if (activeSpaceSide == 1) -1 else activeSpaceSide
                                        },
                                        onLangLongPress = onLangLongPress,
                                        onLongPressStateChange = { isLongPressActive = it }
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
                                    onSpaceLongPress = onSpaceLongPress,
                                    onEnter = onEnter,
                                    onToggleChineseMode = onToggleChineseMode,
                                    onLangLongPress = onLangLongPress,
                                    onLongPressStateChange = { isLongPressActive = it }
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
                                    onBackspaceActiveChange = { active ->
                        isBackspaceActive = active
                        softInputActions.onBackspaceHoldChange(active)
                    },
                                    onBackspaceSwipeSteps = { steps ->
                                        swipeDeleteSteps = steps
                                        onBackspaceSwipePreview(steps)
                                    },
                                    onBackspaceSwipeCommit = { steps ->
                                        swipeDeleteSteps = 0
                                        onBackspaceSwipeCommit(steps)
                                    },
                                    onOpenSymbol = onOpenSymbol,
                                    onToAbc = { onSet123Page(false) },
                                    onSpace = onSpace,
                                    onSpaceLongPress = onSpaceLongPress,
                                    onEnter = onEnter,
                                    onToggleChineseMode = onToggleChineseMode,
                                    onLangLongPress = onLangLongPress,
                                    onLongPressStateChange = { isLongPressActive = it }
                                )
                            }
                        }
                    }
                    if (themeSettings.splitVerticalRaiseDp > 0) {
                        Spacer(modifier = Modifier.height(themeSettings.splitVerticalRaiseDp.dp))
                    }
                }
            } else {
                // Full-width layout (phone portrait, merged landscape, or floating one-handed mini)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .systemGestureExclusion(),
                    verticalArrangement = Arrangement.spacedBy(if (isFloating) 4.dp else if (isCompactPhone) 5.dp else 6.dp)
                ) {
                    val activeCnLayout = activeCnLayoutNow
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
                                onBackspace = onTrackedBackspace,
                                onBackspaceSwipePreview = { steps ->
                                    swipeDeleteSteps = steps
                                    onBackspaceSwipePreview(steps)
                                },
                                onBackspaceSwipeCommit = { steps ->
                                    swipeDeleteSteps = 0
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
                                onSubSymbol = onSubSymbolInput,
                                onBackspaceActiveChange = { active ->
                        isBackspaceActive = active
                        softInputActions.onBackspaceHoldChange(active)
                    },
                                onEnterVMode = enterVModeAction,
                                onTo123 = { onSet123Page(true) },
                                onSpaceLongPress = onSpaceLongPress,
                                onSpacePressedChanged = { held ->
                                    activeSpaceSide = if (held) 0 else if (activeSpaceSide == 0) -1 else activeSpaceSide
                                },
                                onLangLongPress = onLangLongPress,
                                onLongPressStateChange = { isLongPressActive = it }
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
                                onBackspace = onTrackedBackspace,
                                onBackspaceSwipePreview = { steps ->
                                    swipeDeleteSteps = steps
                                    onBackspaceSwipePreview(steps)
                                },
                                onBackspaceSwipeCommit = { steps ->
                                    swipeDeleteSteps = 0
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
                                onShiftTap = onShiftTap,
                                onShiftLongPress = onShiftLongPress,
                                onShiftPressedChanged = onShiftPressedChanged,
                                onSubSymbol = onSubSymbolInput,
                                onBackspaceActiveChange = { active ->
                        isBackspaceActive = active
                        softInputActions.onBackspaceHoldChange(active)
                    },
                                onEnterVMode = enterVModeAction,
                                onTo123 = { onSet123Page(true) },
                                onSpaceLongPress = onSpaceLongPress,
                                onSpacePressedChanged = { held ->
                                    activeSpaceSide = if (held) 0 else if (activeSpaceSide == 0) -1 else activeSpaceSide
                                },
                                onLangLongPress = onLangLongPress,
                                onLongPressStateChange = { isLongPressActive = it }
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
                            learnedOffsets = learnedOffsets,
                            isParentTrackpadActive = isGlidingCursor || isSelecting2D,
                            langLabel = langLabel,
                            enterLabel = enterLabel,
                            softInputActions = softInputActions.copy(
                                onChar = onLetterTap,
                                onText = onText,
                                onBackspace = onTrackedBackspace,
                                onBackspaceSwipePreview = { steps ->
                                    swipeDeleteSteps = steps
                                    onBackspaceSwipePreview(steps)
                                },
                                onBackspaceSwipeCommit = { steps ->
                                    swipeDeleteSteps = 0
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
                                onLetterLongPressUpper = onLetterLongPressUpper,
                                onRecordTouchSample = recordLetterTouchSample,
                                onSubSymbol = onSubSymbolInput,
                                onShiftTap = onShiftTap,
                                onShiftLongPress = onShiftLongPress,
                                onShiftPressedChanged = onShiftPressedChanged,
                                onBackspaceActiveChange = { active ->
                        isBackspaceActive = active
                        softInputActions.onBackspaceHoldChange(active)
                    },
                                onEnterVMode = enterVModeAction,
                                onTo123 = { onSet123Page(true) },
                                onSpaceLongPress = onSpaceLongPress,
                                onSpacePressedChanged = { held ->
                                    activeSpaceSide = if (held) 0 else if (activeSpaceSide == 0) -1 else activeSpaceSide
                                },
                                onLangLongPress = onLangLongPress,
                                onLongPressStateChange = { isLongPressActive = it }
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
                            onSubSymbol = onSubSymbolInput,
                            onBackspace = onTrackedBackspace,
                            onBackspaceActiveChange = { active ->
                        isBackspaceActive = active
                        softInputActions.onBackspaceHoldChange(active)
                    },
                            onBackspaceSwipeSteps = { steps ->
                                swipeDeleteSteps = steps
                                onBackspaceSwipePreview(steps)
                            },
                            onBackspaceSwipeCommit = { steps ->
                                swipeDeleteSteps = 0
                                onBackspaceSwipeCommit(steps)
                            },
                            onOpenSymbol = onOpenSymbol,
                            onToAbc = { onSet123Page(false) },
                            onSpace = onSpace,
                            onSpaceLongPress = onSpaceLongPress,
                            onEnter = onEnter,
                            onLongPressStateChange = { isLongPressActive = it }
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
                            onBackspace = onTrackedBackspace,
                            onBackspaceActiveChange = { active ->
                        isBackspaceActive = active
                        softInputActions.onBackspaceHoldChange(active)
                    },
                            onBackspaceSwipeSteps = { steps ->
                                swipeDeleteSteps = steps
                                onBackspaceSwipePreview(steps)
                            },
                            onBackspaceSwipeCommit = { steps ->
                                swipeDeleteSteps = 0
                                onBackspaceSwipeCommit(steps)
                            },
                            onOpenSymbol = onOpenSymbol,
                            onToAbc = { onSet123Page(false) },
                            onSpace = onSpace,
                            onSpaceLongPress = onSpaceLongPress,
                            onToggleChineseMode = onToggleChineseMode,
                            onLangLongPress = onLangLongPress,
                            onEnter = onEnter,
                            onLongPressStateChange = { isLongPressActive = it }
                        )
                    }
                }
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
                onCursorGlidingChange = { isGlidingCursor = it },
                onSwitchIme = onSwitchIme,
                onOpenClipboard = onOpenClipboard,
                onOpenEmoji = onOpenEmoji,
                onOpenSymbol = onOpenSymbol,
                onToggleEditPanel = {
                    isEditPanelOpen = !isEditPanelOpen
                    if (!isEditPanelOpen) isSelectingInEdit = false
                },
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
                    onGlidingChange = { isGlidingCursor = it }
                )
            }
        }
    }
    }
}
