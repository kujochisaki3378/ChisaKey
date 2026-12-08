package com.padkeyext.ime

import android.content.res.Configuration
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.padkeyext.data.input.SmartInputHelper
import com.padkeyext.data.pinyin.ChemFormulaEngine
import com.padkeyext.data.pinyin.CompactKeySpec
import com.padkeyext.data.pinyin.ImeCandidate
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.pinyin.T9PinyinEngine
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.CursorGlideMode
import com.padkeyext.data.prefs.InputLanguage
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.prefs.SoftBottomKey
import com.padkeyext.data.prefs.SoftCapsLockMode
import com.padkeyext.data.prefs.SoftToolbarItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

private enum class SoftShiftMode { OFF, SINGLE, LOCKED }

private val LocalSoftHapticEnabled = compositionLocalOf { true }
private val LocalSoftKeyPopupEnabled = compositionLocalOf { true }
private val LocalSoftSpaceGraphic = compositionLocalOf { true }
private val LocalSoftShiftHeld = compositionLocalOf { false }
private val LocalSoftSelecting2D = compositionLocalOf { false }

private typealias SoftKbPalette = ResolvedKeyboardPalette

private data class SoftPunctPack(
    val comma: String,
    val commaSub: String,
    val period: String,
    val periodSub: String,
    val abcR2: List<String>, // A S D F G H J K L
    val abcR3: List<String>, // Z X C V B N M
    val p1: List<String>,    // 5 keys
    val p2: List<String>,    // 6 keys
    val p3: List<String>     // 6 keys
)

private fun punctPackFor(lang: InputLanguage): SoftPunctPack = when (lang) {
    InputLanguage.CHINESE -> SoftPunctPack(
        comma = "，", commaSub = "、", period = "。", periodSub = "…",
        abcR2 = listOf("~", "！", "@", "#", "%", "“", "”", "*", "？"),
        abcR3 = listOf("（", "）", "-", "_", "：", "；", "、"),
        p1 = listOf("！", "？", "：", "；", "、"),
        p2 = listOf("（", "）", "“", "”", "《", "》"),
        p3 = listOf("～", "@", "#", "￥", "%", "……")
    )
    InputLanguage.ENGLISH -> SoftPunctPack(
        comma = ",", commaSub = ";", period = ".", periodSub = "...",
        abcR2 = listOf("~", "!", "@", "#", "%", "\"", "\"", "*", "?"),
        abcR3 = listOf("(", ")", "-", "_", ":", ";", "/"),
        p1 = listOf("!", "?", ":", ";", "/"),
        p2 = listOf("(", ")", "\"", "\"", "<", ">"),
        p3 = listOf("~", "@", "#", "$", "%", "&")
    )
    InputLanguage.JAPANESE -> SoftPunctPack(
        comma = "、", commaSub = "，", period = "。", periodSub = "…",
        abcR2 = listOf("〜", "！", "@", "#", "%", "「", "」", "*", "？"),
        abcR3 = listOf("（", "）", "ー", "_", "：", "；", "・"),
        p1 = listOf("！", "？", "：", "；", "・"),
        p2 = listOf("（", "）", "「", "」", "『", "』"),
        p3 = listOf("〜", "@", "#", "¥", "%", "…")
    )
}

private enum class SoftKeyKind { CHAR, FN, ENTER }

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
    onChar: (Char) -> Unit,
    onText: (String) -> Unit,
    onPairSymbol: (String) -> Unit,
    onBackspace: () -> Unit,
    onBackspaceSwipePreview: (Int) -> Unit,
    onBackspaceSwipeCommit: (Int) -> Unit,
    onUndo: () -> Unit,
    onSpace: () -> Unit,
    onEnter: () -> Unit,
    onCursorMove: (Int, Int) -> Unit,
    onSetComposingCursor: (Int) -> Unit = {},
    onSetComposingRaw: (String) -> Unit = {},
    onSet123Page: (Boolean) -> Unit = {},
    onSelectionDrag: (Int, Int) -> Unit = { _, _ -> },
    onSelectionDragEnd: () -> Unit = {},
    onCommitRecentClip: () -> Unit = {},
    onDismissRecentClip: () -> Unit = {},
    onEditAction: (SoftEditAction, Boolean) -> Unit,
    onSelectCandidate: (Int) -> Unit,
    onDismissSuggestions: () -> Unit = {},
    onForgetCandidate: (Int) -> Unit = {},
    onPinCandidateTop: (Int) -> Unit = {},
    onDemoteSymbolCandidate: (Int) -> Unit = {},
    onBlockSymbolCandidate: (Int) -> Unit = {},
    onEditSymbolCandidate: (Int) -> Unit = {},
    onPrevPage: () -> Unit,
    onNextPage: () -> Unit,
    onToggleChineseMode: () -> Unit,
    onToggleJapaneseMode: () -> Unit,
    onToggleSplit: () -> Unit,
    onToggleNumpadSide: () -> Unit,
    onAdjustSplitWidth: (Int) -> Unit,
    onToggleFloating: () -> Unit,
    onCycleFloatingAlign: () -> Unit,
    onCycleHeight: () -> Unit,
    onFloatingDrag: (Float, Float) -> Unit = { _, _ -> },
    onFloatingDragEnd: () -> Unit = {},
    onOpenClipboard: () -> Unit,
    onOpenSymbol: () -> Unit,
    onOpenEmoji: () -> Unit,
    onSwitchIme: () -> Unit,
    onDismiss: () -> Unit,
    onT9Digit: (Char) -> Unit = {},
    onT9SelectSyllable: (String) -> Unit = {},
    onT9Clear: () -> Unit = {},
    onToggleT9: () -> Unit = {},
    onCycleInlineLexiconCategory: () -> Unit = {},
    onSelectInlineLexiconField: (InlineLexiconField, Int?) -> Unit = { _, _ -> },
    onSaveInlineLexiconDraft: () -> Unit = {},
    onCancelInlineLexiconDraft: () -> Unit = {}
) {
    val themeSettings by AppPrefs.settings.collectAsState()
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

    // Auto-learning personal finger touch-offset state (strictly disabled on password fields!)
    var learnedOffsets by remember(themeSettings.keyTouchOffsetJson) {
        mutableStateOf(DynamicKeyHitModel.parseOffsets(themeSettings.keyTouchOffsetJson))
    }
    data class PendingTouchSample(val ch: Char, val x: Float, val y: Float, val bounds: KeyHitBounds, val timeMs: Long)
    val pendingWordSamples = remember { ArrayList<PendingTouchSample>(16) }
    var lastDeletedSample by remember { mutableStateOf<PendingTouchSample?>(null) }
    var lastDeletedAtMs by remember { mutableStateOf(0L) }
    var prevComposingLen by remember { mutableIntStateOf(0) }

    LaunchedEffect(state.composingRaw, state.isPasswordField, themeSettings.enableDynamicKeyHitAutoLearn) {
        val curLen = state.composingRaw.length
        if (prevComposingLen > 0 && curLen == 0) {
            // Word committed -> apply positive EMA learning if allowed
            if (!state.isPasswordField && themeSettings.enableDynamicKeyHitAutoLearn && pendingWordSamples.isNotEmpty()) {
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
        if (!state.isPasswordField && themeSettings.enableDynamicKeyHitAutoLearn) {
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
    val showBottomChin = !isFloating && themeSettings.softKeyboardBottomChinEnabled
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
    val enableLongPressSub = themeSettings.enableLongPressSubLabel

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
        LocalSoftSelecting2D provides isSelecting2D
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

        // Optional dedicated pinned pinyin row above candidate strip (user toggle: softPinnedPinyinRow)
        val usePinnedPinyinRow = themeSettings.softPinnedPinyinRow &&
            state.composingRaw.isNotEmpty() &&
            !isEditPanelOpen &&
            swipeDeleteSteps == 0 &&
            !isSelecting2D
        if (usePinnedPinyinRow) {
            val rawDisplay = state.composingDisplay.ifEmpty { state.composingRaw }
            val caretOffset = SmartInputHelper.mapRawCursorToDisplayIndex(rawDisplay, state.composingCursor)
                .coerceIn(0, rawDisplay.length)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(24.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(palette.fnBg.copy(alpha = 0.55f))
                    .padding(horizontal = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                BlinkingComposingText(
                    rawDisplay = rawDisplay,
                    composingRawLength = state.composingRaw.length,
                    caretOffset = caretOffset,
                    fontSize = 14.sp,
                    textColor = palette.accentText,
                    caretColor = palette.enterBg,
                    onSetComposingCursor = onSetComposingCursor
                )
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
            onToggleCandidateGrid = { isCandidateGridExpanded = !isCandidateGridExpanded },
            onToggleT9 = onToggleT9,
            isGlidingCursor = isGlidingCursor,
            isSelecting2D = isSelecting2D,
            isSelecting2DDelete = isSelecting2DDelete,
            swipeDeleteSteps = swipeDeleteSteps,
            statusBanner = statusBanner,
            splitHalfPercent = halfPct,
            onSelectCandidate = onSelectCandidate,
            onDismissSuggestions = onDismissSuggestions,
            onSetComposingCursor = onSetComposingCursor,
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
            onNextPage = onNextPage,
            onUndo = onUndo,
            onQuickSelectionAction = { act -> onEditAction(act, false) },
            onCommitRecentClip = onCommitRecentClip,
            onDismissRecentClip = onDismissRecentClip,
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
            onToggleEditPanel = {
                isEditPanelOpen = !isEditPanelOpen
                if (!isEditPanelOpen) isSelectingInEdit = false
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
            onOpenClipboard = onOpenClipboard,
            onOpenEmoji = onOpenEmoji,
            onSwitchIme = onSwitchIme,
            onDismiss = onDismiss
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
        val showNumberRowNow = !isFloating && !is123Page && themeSettings.softShowNumberRow &&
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
                                latestOnBackspace()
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
                            halfPct = halfPct,
                            showExtraMidlineKeys = themeSettings.splitRepeatExtraMidlineKeys,
                            showNumberRow = themeSettings.softShowNumberRow,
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
                            customFlickMap = themeSettings.softKeyFlickMap,
                            leftSpaceIsSelectRole = themeSettings.enableSplitSpaceSelect && !themeSettings.splitSpaceSelectOnRight,
                            rightSpaceIsSelectRole = themeSettings.enableSplitSpaceSelect && themeSettings.splitSpaceSelectOnRight,
                            langLabel = langLabel,
                            enterLabel = enterLabel,
                            onLetterTap = onLetterTap,
                            onSubSymbol = onSubSymbolInput,
                            onText = onText,
                            onShiftTap = onShiftTap,
                            onShiftLongPress = onShiftLongPress,
                            onShiftPressedChanged = onShiftPressedChanged,
                            onBackspace = onTrackedBackspace,
                            onBackspaceActiveChange = { isBackspaceActive = it },
                            onBackspaceSwipeSteps = { steps ->
                                swipeDeleteSteps = steps
                                onBackspaceSwipePreview(steps)
                            },
                            onBackspaceSwipeCommit = { steps ->
                                swipeDeleteSteps = 0
                                onBackspaceSwipeCommit(steps)
                            },
                            onOpenSymbol = onOpenSymbol,
                            onEnterVMode = enterVModeAction,
                            onTo123 = { onSet123Page(true) },
                            onSpace = onSpace,
                            onLeftSpaceLongPress = { onSpaceLongPressForSide(0) },
                            onRightSpaceLongPress = { onSpaceLongPressForSide(1) },
                            onLeftSpacePressedChanged = { held ->
                                activeSpaceSide = if (held) 0 else if (activeSpaceSide == 0) -1 else activeSpaceSide
                            },
                            onRightSpacePressedChanged = { held ->
                                activeSpaceSide = if (held) 1 else if (activeSpaceSide == 1) -1 else activeSpaceSide
                            },
                            onToggleChineseMode = onToggleChineseMode,
                            onLangLongPress = onLangLongPress,
                            onEnter = onEnter,
                            onLongPressStateChange = { isLongPressActive = it }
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
                                    palette = palette,
                                    keyHeight = keyHeight,
                                    keyGap = keyGap,
                                    rowGap = 6.dp,
                                    enableFlick = enableFlick,
                                    enableLongPress = enableLongPressSub,
                                    customFlickMap = themeSettings.softKeyFlickMap,
                                    composingRaw = state.composingRaw,
                                    syllableOptions = state.t9SyllableOptions,
                                    lockedSyllables = state.t9LockedSyllables,
                                    langLabel = langLabel,
                                    spaceIsSelectRole = themeSettings.enableSplitSpaceSelect && !themeSettings.splitSpaceSelectOnRight,
                                    onT9Digit = onT9Digit,
                                    onT9SelectSyllable = onT9SelectSyllable,
                                    onText = onText,
                                    onSubSymbol = onSubSymbolInput,
                                    onOpenSymbol = onOpenSymbol,
                                    onEnterVMode = enterVModeAction,
                                    onTo123 = { onSet123Page(true) },
                                    onSpace = onSpace,
                                    onSpaceLongPress = { onSpaceLongPressForSide(0) },
                                    onSpacePressedChanged = { held ->
                                        activeSpaceSide = if (held) 0 else if (activeSpaceSide == 0) -1 else activeSpaceSide
                                    },
                                    onToggleChineseMode = onToggleChineseMode,
                                    onLangLongPress = onLangLongPress,
                                    onLongPressStateChange = { isLongPressActive = it }
                                )
                            } else if (splitIsCompactAlpha) {
                                SplitCompactAlphaLeftHalf(
                                    layout = activeSplitCnLayout,
                                    palette = palette,
                                    punct = punctPack,
                                    shiftMode = shiftMode,
                                    keyHeight = keyHeight,
                                    keyGap = keyGap,
                                    rowGap = 6.dp,
                                    showNumberRow = themeSettings.softShowNumberRow,
                                    showLeftSymbolRail = showCompactRailNow,
                                    enableFlick = enableFlick,
                                    enableLongPress = enableLongPressSub,
                                    customFlickMap = themeSettings.softKeyFlickMap,
                                    composingRaw = state.composingRaw,
                                    spaceIsSelectRole = themeSettings.enableSplitSpaceSelect && !themeSettings.splitSpaceSelectOnRight,
                                    onKeyTap = { ch -> onChar(ch) },
                                    onShiftTap = onShiftTap,
                                    onShiftLongPress = onShiftLongPress,
                                    onShiftPressedChanged = onShiftPressedChanged,
                                    onSubSymbol = onSubSymbolInput,
                                    onText = onText,
                                    onPairSymbol = onPairSymbol,
                                    onOpenSymbol = onOpenSymbol,
                                    onEnterVMode = enterVModeAction,
                                    onTo123 = { onSet123Page(true) },
                                    onSpace = onSpace,
                                    onSpaceLongPress = { onSpaceLongPressForSide(0) },
                                    onSpacePressedChanged = { held ->
                                        activeSpaceSide = if (held) 0 else if (activeSpaceSide == 0) -1 else activeSpaceSide
                                    },
                                    onLongPressStateChange = { isLongPressActive = it }
                                )
                            } else if (!is123Page) {
                                SplitAbcLeftHalf(
                                    palette = palette,
                                    punct = punctPack,
                                    inputLanguage = state.inputLanguage,
                                    shiftMode = shiftMode,
                                    keyHeight = keyHeight,
                                    keyGap = keyGap,
                                    compact = halfPct <= 36,
                                    enableFlick = enableFlick,
                                    enableLongPress = enableLongPressSub,
                                    customFlickMap = themeSettings.softKeyFlickMap,
                                    spaceIsSelectRole = themeSettings.enableSplitSpaceSelect && !themeSettings.splitSpaceSelectOnRight,
                                    onLetterTap = onLetterTap,
                                    onSubSymbol = onSubSymbolInput,
                                    onText = onText,
                                    onShiftTap = onShiftTap,
                                    onShiftLongPress = onShiftLongPress,
                                    onShiftPressedChanged = onShiftPressedChanged,
                                    onOpenSymbol = onOpenSymbol,
                                    onEnterVMode = enterVModeAction,
                                    onTo123 = { onSet123Page(true) },
                                    onSpace = onSpace,
                                    onSpaceLongPress = { onSpaceLongPressForSide(0) },
                                    onSpacePressedChanged = { held ->
                                        activeSpaceSide = if (held) 0 else if (activeSpaceSide == 0) -1 else activeSpaceSide
                                    },
                                    onLongPressStateChange = { isLongPressActive = it }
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
                                    onBackspaceActiveChange = { isBackspaceActive = it },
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
                                    palette = palette,
                                    punct = punctPack,
                                    keyHeight = keyHeight,
                                    keyGap = keyGap,
                                    rowGap = 6.dp,
                                    enableFlick = enableFlick,
                                    enableLongPress = enableLongPressSub,
                                    customFlickMap = themeSettings.softKeyFlickMap,
                                    composingRaw = state.composingRaw,
                                    langLabel = langLabel,
                                    enterLabel = enterLabel,
                                    spaceIsSelectRole = themeSettings.enableSplitSpaceSelect && themeSettings.splitSpaceSelectOnRight,
                                    onT9Digit = onT9Digit,
                                    onT9Clear = onT9Clear,
                                    onText = onText,
                                    onSubSymbol = onSubSymbolInput,
                                    onBackspace = onBackspace,
                                    onBackspaceActiveChange = { isBackspaceActive = it },
                                    onBackspaceSwipeSteps = { steps ->
                                        swipeDeleteSteps = steps
                                        onBackspaceSwipePreview(steps)
                                    },
                                    onBackspaceSwipeCommit = { steps ->
                                        swipeDeleteSteps = 0
                                        onBackspaceSwipeCommit(steps)
                                    },
                                    onTo123 = { onSet123Page(true) },
                                    onSpace = onSpace,
                                    onSpaceLongPress = { onSpaceLongPressForSide(1) },
                                    onSpacePressedChanged = { held ->
                                        activeSpaceSide = if (held) 1 else if (activeSpaceSide == 1) -1 else activeSpaceSide
                                    },
                                    onToggleChineseMode = onToggleChineseMode,
                                    onLangLongPress = onLangLongPress,
                                    onEnter = onEnter,
                                    onLongPressStateChange = { isLongPressActive = it }
                                )
                            } else if (splitIsCompactAlpha) {
                                SplitCompactAlphaRightHalf(
                                    layout = activeSplitCnLayout,
                                    palette = palette,
                                    punct = punctPack,
                                    keyHeight = keyHeight,
                                    keyGap = keyGap,
                                    showNumberRow = themeSettings.softShowNumberRow,
                                    enableFlick = enableFlick,
                                    enableLongPress = enableLongPressSub,
                                    customFlickMap = themeSettings.softKeyFlickMap,
                                    spaceIsSelectRole = themeSettings.enableSplitSpaceSelect && themeSettings.splitSpaceSelectOnRight,
                                    langLabel = langLabel,
                                    enterLabel = enterLabel,
                                    onKeyTap = { ch -> onChar(ch) },
                                    onSubSymbol = onSubSymbolInput,
                                    onText = onText,
                                    onBackspace = onBackspace,
                                    onBackspaceActiveChange = { isBackspaceActive = it },
                                    onBackspaceSwipeSteps = { steps ->
                                        swipeDeleteSteps = steps
                                        onBackspaceSwipePreview(steps)
                                    },
                                    onBackspaceSwipeCommit = { steps ->
                                        swipeDeleteSteps = 0
                                        onBackspaceSwipeCommit(steps)
                                    },
                                    onSpace = onSpace,
                                    onSpaceLongPress = { onSpaceLongPressForSide(1) },
                                    onSpacePressedChanged = { held ->
                                        activeSpaceSide = if (held) 1 else if (activeSpaceSide == 1) -1 else activeSpaceSide
                                    },
                                    onToggleChineseMode = onToggleChineseMode,
                                    onLangLongPress = onLangLongPress,
                                    onEnter = onEnter,
                                    onLongPressStateChange = { isLongPressActive = it }
                                )
                            } else if (!is123Page) {
                                SplitAbcRightHalf(
                                    palette = palette,
                                    punct = punctPack,
                                    inputLanguage = state.inputLanguage,
                                    shiftMode = shiftMode,
                                    keyHeight = keyHeight,
                                    keyGap = keyGap,
                                    compact = halfPct <= 36,
                                    enableFlick = enableFlick,
                                    enableLongPress = enableLongPressSub,
                                    customFlickMap = themeSettings.softKeyFlickMap,
                                    spaceIsSelectRole = themeSettings.enableSplitSpaceSelect && themeSettings.splitSpaceSelectOnRight,
                                    langLabel = langLabel,
                                    enterLabel = enterLabel,
                                    onLetterTap = onLetterTap,
                                    onSubSymbol = onSubSymbolInput,
                                    onText = onText,
                                    onBackspace = onBackspace,
                                    onBackspaceActiveChange = { isBackspaceActive = it },
                                    onBackspaceSwipeSteps = { steps ->
                                        swipeDeleteSteps = steps
                                        onBackspaceSwipePreview(steps)
                                    },
                                    onBackspaceSwipeCommit = { steps ->
                                        swipeDeleteSteps = 0
                                        onBackspaceSwipeCommit(steps)
                                    },
                                    onSpace = onSpace,
                                    onSpaceLongPress = { onSpaceLongPressForSide(1) },
                                    onSpacePressedChanged = { held ->
                                        activeSpaceSide = if (held) 1 else if (activeSpaceSide == 1) -1 else activeSpaceSide
                                    },
                                    onToggleChineseMode = onToggleChineseMode,
                                    onLangLongPress = onLangLongPress,
                                    onEnter = onEnter,
                                    onLongPressStateChange = { isLongPressActive = it }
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
                                    onBackspaceActiveChange = { isBackspaceActive = it },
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
                            palette = palette,
                            punct = punctPack,
                            keyHeight = keyHeight,
                            keyGap = keyGap,
                            rowGap = gridRowGap,
                            enableFlick = enableFlick,
                            enableLongPress = enableLongPressSub,
                            customFlickMap = themeSettings.softKeyFlickMap,
                            composingRaw = state.composingRaw,
                            syllableOptions = state.t9SyllableOptions,
                            lockedSyllables = state.t9LockedSyllables,
                            langLabel = langLabel,
                            enterLabel = enterLabel,
                            onT9Digit = onT9Digit,
                            onT9SelectSyllable = onT9SelectSyllable,
                            onT9Clear = onT9Clear,
                            onText = onText,
                            onSubSymbol = onSubSymbolInput,
                            onBackspace = onTrackedBackspace,
                            onBackspaceActiveChange = { isBackspaceActive = it },
                            onBackspaceSwipeSteps = { steps ->
                                swipeDeleteSteps = steps
                                onBackspaceSwipePreview(steps)
                            },
                            onBackspaceSwipeCommit = { steps ->
                                swipeDeleteSteps = 0
                                onBackspaceSwipeCommit(steps)
                            },
                            onOpenSymbol = onOpenSymbol,
                            onEnterVMode = enterVModeAction,
                            onTo123 = { onSet123Page(true) },
                            onSpace = onSpace,
                            onSpaceLongPress = onSpaceLongPress,
                            onSpacePressedChanged = { held ->
                                activeSpaceSide = if (held) 0 else if (activeSpaceSide == 0) -1 else activeSpaceSide
                            },
                            onToggleChineseMode = onToggleChineseMode,
                            onLangLongPress = onLangLongPress,
                            onEnter = onEnter,
                            onLongPressStateChange = { isLongPressActive = it }
                        )
                    } else if (!is123Page && state.inputLanguage == InputLanguage.CHINESE &&
                        (activeCnLayout == ChineseKeyLayout.COMPACT_14 || activeCnLayout == ChineseKeyLayout.COMPACT_18)
                    ) {
                        ChineseCompactAlphaRows(
                            layout = activeCnLayout,
                            palette = palette,
                            punct = punctPack,
                            shiftMode = shiftMode,
                            keyHeight = keyHeight,
                            keyGap = keyGap,
                            showNumberRow = themeSettings.softShowNumberRow,
                            showLeftSymbolRail = showCompactRailNow,
                            customFlickMap = themeSettings.softKeyFlickMap,
                            bottomRowOrder = themeSettings.softBottomRowOrder,
                            bottomRowHidden = themeSettings.softBottomRowHidden,
                            enableFlick = enableFlick,
                            enableLongPress = enableLongPressSub,
                            composingRaw = state.composingRaw,
                            syllableOptions = state.t9SyllableOptions,
                            lockedSyllables = state.t9LockedSyllables,
                            langLabel = langLabel,
                            enterLabel = enterLabel,
                            onKeyTap = { ch -> onChar(ch) },
                            onShiftTap = onShiftTap,
                            onShiftLongPress = onShiftLongPress,
                            onShiftPressedChanged = onShiftPressedChanged,
                            onSelectSyllable = onT9SelectSyllable,
                            onText = onText,
                            onPairSymbol = onPairSymbol,
                            onSubSymbol = onSubSymbolInput,
                            onBackspace = onTrackedBackspace,
                            onBackspaceActiveChange = { isBackspaceActive = it },
                            onBackspaceSwipeSteps = { steps ->
                                swipeDeleteSteps = steps
                                onBackspaceSwipePreview(steps)
                            },
                            onBackspaceSwipeCommit = { steps ->
                                swipeDeleteSteps = 0
                                onBackspaceSwipeCommit(steps)
                            },
                            onOpenSymbol = onOpenSymbol,
                            onEnterVMode = enterVModeAction,
                            onTo123 = { onSet123Page(true) },
                            onSpace = onSpace,
                            onSpaceLongPress = onSpaceLongPress,
                            onSpacePressedChanged = { held ->
                                activeSpaceSide = if (held) 0 else if (activeSpaceSide == 0) -1 else activeSpaceSide
                            },
                            onToggleChineseMode = onToggleChineseMode,
                            onLangLongPress = onLangLongPress,
                            onEnter = onEnter,
                            onLongPressStateChange = { isLongPressActive = it }
                        )
                    } else if (!is123Page) {
                        FullWidthAbcRows(
                            palette = palette,
                            punct = punctPack,
                            shiftMode = shiftMode,
                            keyHeight = keyHeight,
                            keyGap = keyGap,
                            compact = isFloating || isCompactPhone,
                            isCompactPhone = isCompactPhone,
                            enableFlick = enableFlick,
                            enableLongPress = enableLongPressSub,
                            showNumberRow = themeSettings.softShowNumberRow,
                            customFlickMap = themeSettings.softKeyFlickMap,
                            bottomRowOrder = themeSettings.softBottomRowOrder,
                            bottomRowHidden = themeSettings.softBottomRowHidden,
                            composingRaw = state.composingRaw,
                            inputLanguage = state.inputLanguage,
                            isPasswordField = state.isPasswordField,
                            enableDynamicHitTarget = themeSettings.enableDynamicKeyHitTarget,
                            enableDynamicAutoLearn = themeSettings.enableDynamicKeyHitAutoLearn && !state.isPasswordField,
                            learnedOffsets = learnedOffsets,
                            isParentTrackpadActive = isGlidingCursor || isSelecting2D,
                            langLabel = langLabel,
                            enterLabel = enterLabel,
                            onLetterTap = onLetterTap,
                            onRecordTouchSample = recordLetterTouchSample,
                            onSubSymbol = onSubSymbolInput,
                            onText = onText,
                            onShiftTap = onShiftTap,
                            onShiftLongPress = onShiftLongPress,
                            onShiftPressedChanged = onShiftPressedChanged,
                            onBackspace = onTrackedBackspace,
                            onBackspaceActiveChange = { isBackspaceActive = it },
                            onBackspaceSwipeSteps = { steps ->
                                swipeDeleteSteps = steps
                                onBackspaceSwipePreview(steps)
                            },
                            onBackspaceSwipeCommit = { steps ->
                                swipeDeleteSteps = 0
                                onBackspaceSwipeCommit(steps)
                            },
                            onOpenSymbol = onOpenSymbol,
                            onEnterVMode = enterVModeAction,
                            onTo123 = { onSet123Page(true) },
                            onSpace = onSpace,
                            onSpaceLongPress = onSpaceLongPress,
                            onSpacePressedChanged = { held ->
                                activeSpaceSide = if (held) 0 else if (activeSpaceSide == 0) -1 else activeSpaceSide
                            },
                            onToggleChineseMode = onToggleChineseMode,
                            onLangLongPress = onLangLongPress,
                            onEnter = onEnter,
                            onLongPressStateChange = { isLongPressActive = it }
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
                            onBackspaceActiveChange = { isBackspaceActive = it },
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
                            onBackspaceActiveChange = { isBackspaceActive = it },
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
                heightDp = themeSettings.softKeyboardBottomChinHeightDp,
                horizontalPaddingDp = themeSettings.softBottomChinHorizontalPaddingDp,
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

@Composable
private fun InlineLexiconEditorBar(
    draft: InlineLexiconDraft,
    isCompactPhone: Boolean,
    palette: SoftKbPalette,
    onCycleCategory: () -> Unit,
    onSelectField: (InlineLexiconField, Int?) -> Unit,
    onGlideMove: (Int) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val stepPx = with(density) { 14.dp.toPx() }
    val latestOnGlide by rememberUpdatedState(onGlideMove)

    @Composable
    fun FieldBox(
        field: InlineLexiconField,
        title: String,
        value: String,
        placeholder: String,
        modifier: Modifier = Modifier
    ) {
        val active = draft.activeField == field
        val shape = RoundedCornerShape(8.dp)
        var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
        val displayAnnotated = remember(value, active, draft.cursor, palette.keyText, palette.enterBg, palette.subText) {
            if (value.isEmpty() && !active) {
                buildAnnotatedString {
                    withStyle(SpanStyle(color = palette.subText.copy(alpha = 0.72f))) {
                        append(placeholder)
                    }
                }
            } else if (!active) {
                buildAnnotatedString {
                    withStyle(SpanStyle(color = palette.keyText)) { append(value) }
                }
            } else {
                val pos = draft.cursor.coerceIn(0, value.length)
                buildAnnotatedString {
                    withStyle(SpanStyle(color = palette.keyText)) {
                        append(value.substring(0, pos))
                    }
                    withStyle(SpanStyle(color = palette.enterBg, fontWeight = FontWeight.ExtraBold)) {
                        append("|")
                    }
                    withStyle(SpanStyle(color = palette.keyText)) {
                        append(value.substring(pos))
                    }
                }
            }
        }

        Row(
            modifier = modifier
                .height(34.dp)
                .clip(shape)
                .background(if (active) palette.accentBg else palette.keyBg)
                .border(
                    width = if (active) 1.5.dp else 0.7.dp,
                    color = if (active) palette.enterBg else palette.borderColor,
                    shape = shape
                )
                .clickable { onSelectField(field, null) }
                .padding(horizontal = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = title,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (active) palette.enterBg else palette.subText,
                maxLines = 1,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
            )
            val fieldScroll = rememberScrollState()
            LaunchedEffect(active, value, draft.cursor) {
                if (active) {
                    val ratio = if (value.isEmpty()) 1f else (draft.cursor.toFloat() / value.length.toFloat()).coerceIn(0f, 1f)
                    fieldScroll.scrollTo((fieldScroll.maxValue * ratio).toInt())
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(fieldScroll)
            ) {
                Text(
                    text = displayAnnotated,
                    fontSize = 12.sp,
                    maxLines = 1,
                    softWrap = false,
                    onTextLayout = { textLayout = it },
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    modifier = Modifier.pointerInput(field, value, active, draft.cursor) {
                        detectTapGestures { offset ->
                            val layout = textLayout
                            val charPos = if (layout != null && value.isNotEmpty()) {
                                val rawIdx = layout.getOffsetForPosition(offset)
                                val adjusted = if (active && rawIdx > draft.cursor) rawIdx - 1 else rawIdx
                                adjusted.coerceIn(0, value.length)
                            } else {
                                value.length
                            }
                            onSelectField(field, charPos)
                        }
                    }
                )
            }
        }
    }

    val barModifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(10.dp))
        .background(palette.fnBg.copy(alpha = 0.78f))
        .border(0.8.dp, palette.enterBg.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
        .pointerInput(stepPx) {
            awaitPointerEventScope {
                while (true) {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val downX = down.position.x
                    val downY = down.position.y
                    var gliding = false
                    var accumX = 0f
                    var lastX = downX
                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) {
                            if (gliding) ch.consume()
                            break
                        }
                        val dx = ch.position.x - downX
                        val dy = ch.position.y - downY
                        if (!gliding && abs(dx) > stepPx && abs(dx) > abs(dy) * 1.6f) {
                            gliding = true
                            lastX = ch.position.x
                            accumX = 0f
                        }
                        if (gliding) {
                            ch.consume()
                            accumX += ch.position.x - lastX
                            lastX = ch.position.x
                            val steps = (accumX / stepPx).toInt()
                            if (steps != 0) {
                                accumX -= steps * stepPx
                                SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                latestOnGlide(steps)
                            }
                        }
                    }
                }
            }
        }
        .padding(horizontal = 6.dp, vertical = 4.dp)

    if (isCompactPhone) {
        Column(modifier = barModifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${draft.category.label}▾",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.accentText,
                    maxLines = 1,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    modifier = Modifier
                        .height(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.accentBg)
                        .clickable(onClick = onCycleCategory)
                        .padding(horizontal = 8.dp, vertical = 9.dp)
                )
                FieldBox(
                    field = InlineLexiconField.TRIGGER,
                    title = "触发",
                    value = draft.trigger,
                    placeholder = "拼音编码(逗号分隔)",
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "保存",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.enterText,
                    maxLines = 1,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    modifier = Modifier
                        .height(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.enterBg)
                        .clickable(onClick = onSave)
                        .padding(horizontal = 10.dp, vertical = 9.dp)
                )
                Text(
                    text = "✕",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.subText,
                    maxLines = 1,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    modifier = Modifier
                        .height(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.pillBg)
                        .clickable(onClick = onCancel)
                        .padding(horizontal = 9.dp, vertical = 9.dp)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FieldBox(
                    field = InlineLexiconField.BODY,
                    title = "本体",
                    value = draft.body,
                    placeholder = "颜文字/符号/短语",
                    modifier = Modifier.weight(1.25f)
                )
                FieldBox(
                    field = InlineLexiconField.NOTE,
                    title = "备注",
                    value = draft.note,
                    placeholder = "名称备注",
                    modifier = Modifier.weight(0.85f)
                )
            }
        }
    } else {
        Row(
            modifier = barModifier,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "分类:${draft.category.label}▾",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                color = palette.accentText,
                maxLines = 1,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                modifier = Modifier
                    .height(34.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.accentBg)
                    .clickable(onClick = onCycleCategory)
                    .padding(horizontal = 9.dp, vertical = 9.dp)
            )
            FieldBox(
                field = InlineLexiconField.TRIGGER,
                title = "触发",
                value = draft.trigger,
                placeholder = "编码(如 kuku, ku)",
                modifier = Modifier.weight(0.95f)
            )
            FieldBox(
                field = InlineLexiconField.BODY,
                title = "本体",
                value = draft.body,
                placeholder = "颜文字 / 符号 / 短语本体",
                modifier = Modifier.weight(1.35f)
            )
            FieldBox(
                field = InlineLexiconField.NOTE,
                title = "备注",
                value = draft.note,
                placeholder = "说明名称",
                modifier = Modifier.weight(0.85f)
            )
            Text(
                text = "保存同步",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                color = palette.enterText,
                maxLines = 1,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                modifier = Modifier
                    .height(34.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.enterBg)
                    .clickable(onClick = onSave)
                    .padding(horizontal = 11.dp, vertical = 9.dp)
            )
            Text(
                text = "取消",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                color = palette.subText,
                maxLines = 1,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                modifier = Modifier
                    .height(34.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.pillBg)
                    .clickable(onClick = onCancel)
                    .padding(horizontal = 9.dp, vertical = 9.dp)
            )
        }
    }
}

@Composable
private fun ChemQuickOpsStrip(
    palette: SoftKbPalette,
    onInsert: (String) -> Unit,
    onExit: () -> Unit
) {
    val ops = remember {
        listOf(
            "+" to "+",
            "-" to "-",
            "^" to "^",
            "(" to "(",
            ")" to ")",
            "⟶" to "->",
            "⇌" to "==",
            "·" to ".",
            "2" to "2",
            "3" to "3",
            "4" to "4",
            "5" to "5",
            "6" to "6",
            "7" to "7",
            "8" to "8",
            "9" to "9",
            "0" to "0",
            "1" to "1"
        )
    }
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .height(32.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        item {
            Text(
                text = "化学",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = palette.enterText,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(palette.enterBg)
                    .clickable(onClick = onExit)
                    .padding(horizontal = 8.dp, vertical = 5.dp)
            )
        }
        items(ops) { (label, token) ->
            val isPrimaryOp = token in setOf("+", "-", "^", "->", "==")
            Text(
                text = label,
                fontSize = 13.sp,
                fontWeight = if (isPrimaryOp) FontWeight.Bold else FontWeight.Medium,
                color = if (isPrimaryOp) palette.accentText else palette.keyText,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (isPrimaryOp) palette.accentBg else palette.keyBg)
                    .clickable { onInsert(token) }
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            )
        }
    }
}

@Composable
private fun VModeQuickStrip(
    composingRaw: String,
    palette: SoftKbPalette,
    onSelectPrefix: (String) -> Unit
) {
    val customGroups by com.padkeyext.data.symbol.CustomLexiconStore.customVGroups.collectAsState()
    val modes = remember(customGroups) {
        buildList {
            add("颜文字" to "vy")
            add("表情" to "vb")
            add("化学式" to "vc")
            add("符号" to "vf")
            add("日期" to "vrq")
            add("时间" to "vsj")
            for (g in customGroups) {
                add(g.title to "v${g.prefix}")
            }
        }
    }
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .height(30.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items(modes) { (label, prefix) ->
            val active = composingRaw.startsWith(prefix, ignoreCase = true)
            Text(
                text = label,
                fontSize = 11.5.sp,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                color = if (active) palette.enterText else palette.accentText,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (active) palette.enterBg else palette.accentBg)
                    .clickable { onSelectPrefix(prefix) }
                    .padding(horizontal = 9.dp, vertical = 4.dp)
            )
        }
        item {
            Text(
                text = "退出",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                color = palette.fnText,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(palette.fnBg)
                    .clickable { onSelectPrefix("") }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun SoftBottomChinBar(
    heightDp: Int,
    horizontalPaddingDp: Int,
    rightActionId: String,
    palette: SoftKbPalette,
    enableCursorTrackpad: Boolean = false,
    onCursorMove: (Int, Int) -> Unit = { _, _ -> },
    onCursorGlidingChange: (Boolean) -> Unit = {},
    onSwitchIme: () -> Unit,
    onOpenClipboard: () -> Unit,
    onOpenEmoji: () -> Unit,
    onOpenSymbol: () -> Unit,
    onToggleEditPanel: () -> Unit,
    onDismiss: () -> Unit
) {
    val safeHorizPad = horizontalPaddingDp.coerceIn(
        AppPrefs.MIN_BOTTOM_CHIN_HORIZ_PADDING_DP,
        AppPrefs.MAX_BOTTOM_CHIN_HORIZ_PADDING_DP
    ).dp
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(heightDp.coerceIn(AppPrefs.MIN_BOTTOM_CHIN_HEIGHT_DP, AppPrefs.MAX_BOTTOM_CHIN_HEIGHT_DP).dp)
            // Customizable inset to stay clear of Android's edge-to-edge bottom-left 🌐 & bottom-right ⌄ icons
            .padding(horizontal = safeHorizPad),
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
                .clickable(onClick = onSwitchIme)
                .padding(horizontal = 10.dp, vertical = 7.dp)
        )
        if (enableCursorTrackpad) {
            BottomCursorTouchStrip(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                palette = palette,
                onCursorMove = onCursorMove,
                onGlidingChange = onCursorGlidingChange
            )
        } else {
            Spacer(modifier = Modifier.weight(1f))
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val rightAction: Pair<String, () -> Unit>? = when (rightActionId) {
                AppPrefs.CHIN_ACTION_CLIPBOARD -> "剪贴板" to onOpenClipboard
                AppPrefs.CHIN_ACTION_EMOJI -> "表情" to onOpenEmoji
                AppPrefs.CHIN_ACTION_SYMBOL -> "符号" to onOpenSymbol
                AppPrefs.CHIN_ACTION_EDIT -> "编辑" to onToggleEditPanel
                else -> null
            }
            if (rightAction != null) {
                Text(
                    text = rightAction.first,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.subText,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = rightAction.second)
                        .padding(horizontal = 10.dp, vertical = 7.dp)
                )
            }
        }
    }
}

@Composable
private fun BottomCursorTouchStrip(
    modifier: Modifier = Modifier,
    palette: SoftKbPalette,
    onCursorMove: (Int, Int) -> Unit,
    onGlidingChange: (Boolean) -> Unit
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val latestOnMove by rememberUpdatedState(onCursorMove)
    val latestOnGliding by rememberUpdatedState(onGlidingChange)
    var isTouching by remember { mutableStateOf(false) }
    var boxWidthPx by remember { mutableStateOf(1f) }

    val deadzonePx = with(density) { 6.dp.toPx() }
    val stepXPx = with(density) { 14.dp.toPx() }
    val stepYPx = with(density) { 22.dp.toPx() }

    Box(
        modifier = modifier
            .onSizeChanged { boxWidthPx = it.width.toFloat().coerceAtLeast(1f) }
            .clip(RoundedCornerShape(12.dp))
            .background(if (isTouching) palette.accentBg else palette.fnBg.copy(alpha = 0.65f))
            .border(
                width = if (isTouching) 1.dp else 0.5.dp,
                color = if (isTouching) palette.accentText.copy(alpha = 0.5f) else palette.borderColor.copy(alpha = 0.65f),
                shape = RoundedCornerShape(12.dp)
            )
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val downEvent = awaitPointerEvent(PointerEventPass.Main)
                        val down = downEvent.changes.firstOrNull { it.pressed && !it.previousPressed } ?: continue
                        down.consume()
                        isTouching = true
                        val startX = down.position.x
                        val startY = down.position.y
                        var lastX = startX
                        var lastY = startY
                        var accumX = 0f
                        var accumY = 0f
                        var moved = false

                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Main)
                            val ch = ev.changes.firstOrNull { it.id == down.id }
                            if (ch == null || !ch.pressed) {
                                break
                            }
                            ch.consume()
                            val totalDx = ch.position.x - startX
                            val totalDy = ch.position.y - startY
                            if (!moved && (abs(totalDx) >= deadzonePx || abs(totalDy) >= deadzonePx)) {
                                moved = true
                                latestOnGliding(true)
                                lastX = ch.position.x
                                lastY = ch.position.y
                                accumX = totalDx
                                accumY = totalDy
                            } else if (moved) {
                                accumX += ch.position.x - lastX
                                accumY += ch.position.y - lastY
                                lastX = ch.position.x
                                lastY = ch.position.y
                            }

                            if (moved) {
                                while (accumX >= stepXPx) {
                                    accumX -= stepXPx
                                    latestOnMove(+1, 0)
                                    SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                }
                                while (accumX <= -stepXPx) {
                                    accumX += stepXPx
                                    latestOnMove(-1, 0)
                                    SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                }
                                while (accumY >= stepYPx) {
                                    accumY -= stepYPx
                                    latestOnMove(0, +1)
                                    SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                }
                                while (accumY <= -stepYPx) {
                                    accumY += stepYPx
                                    latestOnMove(0, -1)
                                    SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                }
                            }
                        }

                        if (!moved) {
                            // Single-char nudge when tapping left or right edge of the cursor bar
                            val frac = startX / boxWidthPx
                            if (frac <= 0.28f) {
                                latestOnMove(-1, 0)
                                SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                            } else if (frac >= 0.72f) {
                                latestOnMove(+1, 0)
                                SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                            }
                        }

                        isTouching = false
                        latestOnGliding(false)
                    }
                }
            }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "◀",
                fontSize = 9.sp,
                color = if (isTouching) palette.accentText else palette.subText.copy(alpha = 0.72f),
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
            )
            Box(
                modifier = Modifier
                    .width(if (isTouching) 44.dp else 32.dp)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(
                        if (isTouching) palette.accentText.copy(alpha = 0.85f)
                        else palette.subText.copy(alpha = 0.42f)
                    )
            )
            Text(
                text = "▶",
                fontSize = 9.sp,
                color = if (isTouching) palette.accentText else palette.subText.copy(alpha = 0.72f),
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SoftTopBar(
    state: ImeUiState,
    settings: PadKeySettings,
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
    isCandidateGridExpanded: Boolean = false,
    onToggleCandidateGrid: () -> Unit = {},
    onToggleT9: () -> Unit = {},
    isGlidingCursor: Boolean,
    isSelecting2D: Boolean,
    isSelecting2DDelete: Boolean = false,
    swipeDeleteSteps: Int,
    statusBanner: String,
    splitHalfPercent: Int,
    onSelectCandidate: (Int) -> Unit,
    onDismissSuggestions: () -> Unit = {},
    onSetComposingCursor: (Int) -> Unit = {},
    onForgetCandidate: (Int) -> Unit = {},
    onPinCandidateTop: (Int) -> Unit = {},
    onDemoteSymbolCandidate: (Int) -> Unit = {},
    onBlockSymbolCandidate: (Int) -> Unit = {},
    onEditSymbolCandidate: (Int) -> Unit = {},
    onPrevPage: () -> Unit,
    onNextPage: () -> Unit,
    onUndo: () -> Unit,
    onQuickSelectionAction: (SoftEditAction) -> Unit,
    onCommitRecentClip: () -> Unit,
    onDismissRecentClip: () -> Unit,
    onToggleSplit: () -> Unit,
    onToggleNumpadSide: () -> Unit,
    onAdjustSplitWidth: (Int) -> Unit,
    onToggleEditPanel: () -> Unit,
    onToggleFloating: () -> Unit,
    onCycleFloatingAlign: () -> Unit,
    onCycleHeight: () -> Unit,
    onFloatingDrag: (Float, Float) -> Unit = { _, _ -> },
    onFloatingDragEnd: () -> Unit = {},
    onOpenClipboard: () -> Unit,
    onOpenEmoji: () -> Unit,
    onSwitchIme: () -> Unit,
    onDismiss: () -> Unit
) {
    // Dedicated phone composing bar: fixed 38dp height (ZERO input-box jumping!),
    // with pinyin floating in a sleek Popup tab directly above the top-left of the candidate strip (图一 style)!
    // Keep visible during cursor glide so user can watch the `|` caret move inside the pinyin!
    if (isCompactPhone && swipeDeleteSteps == 0 && !isSelecting2D &&
        state.composingRaw.isNotEmpty() && !isEditPanelOpen
    ) {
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
            val caretOffset = SmartInputHelper.mapRawCursorToDisplayIndex(rawDisplay, state.composingCursor)
                .coerceIn(0, rawDisplay.length)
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
                    BlinkingComposingText(
                        rawDisplay = rawDisplay,
                        composingRawLength = state.composingRaw.length,
                        caretOffset = caretOffset,
                        fontSize = if (isEditingPinyin) 19.sp else 14.sp,
                        textColor = palette.keyText,
                        caretColor = palette.enterBg,
                        onSetComposingCursor = { pos ->
                            pinyinTappedEditing = true
                            onSetComposingCursor(pos)
                        }
                    )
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
                            text = "「${targetCand.text}」",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.keyText,
                            maxLines = 1,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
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
                            Text(
                                text = cand.text,
                                fontSize = 16.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) palette.accentText else palette.keyText,
                                maxLines = 1,
                                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) palette.accentBg else Color.Transparent)
                                    .combinedClickable(
                                        onClick = { onSelectCandidate(globalIdx) },
                                        onLongClick = {
                                            SoftHapticFeedback.perform(view, SoftHapticKind.LONG_PRESS_OR_FLICK)
                                            longPressedCandIdx = globalIdx
                                        }
                                    )
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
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
        return
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (swipeDeleteSteps > 0) {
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

            val showMicroTrackpad = isSplit && settings.enableCandidateTrackpad && allCandidates.isNotEmpty()
            val maxAllowedW = ((screenWidthDp * splitHalfPercent / 100f) - 24f).coerceAtLeast(AppPrefs.MIN_CANDIDATE_TRACKPAD_WIDTH_DP.toFloat())
            val trackpadWidthDp = settings.candidateTrackpadWidthDp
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

            if (showMicroTrackpad && settings.candidateTrackpadOnLeft) {
                microTrackpadSlot()
            }

            // Isolated blinking pinyin pill (hidden when dedicated pinned pinyin row is active!)
            if (!hideInlinePinyin) {
            var tabletPinyinTappedEditing by remember(state.composingRaw.isEmpty()) { mutableStateOf(false) }
            val isEditingTabletPinyin = tabletPinyinTappedEditing || isGlidingCursor || state.composingCursor < state.composingRaw.length
            val rawDisplay = state.composingDisplay.ifEmpty { state.composingRaw }
            val caretOffset = SmartInputHelper.mapRawCursorToDisplayIndex(rawDisplay, state.composingCursor)
                .coerceIn(0, rawDisplay.length)
            BlinkingComposingText(
                rawDisplay = rawDisplay,
                composingRawLength = state.composingRaw.length,
                caretOffset = caretOffset,
                fontSize = if (isEditingTabletPinyin) 17.5.sp else 13.sp,
                textColor = palette.accentText,
                caretColor = palette.enterBg,
                onSetComposingCursor = { pos ->
                    tabletPinyinTappedEditing = true
                    onSetComposingCursor(pos)
                },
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
                        vertical = if (isEditingTabletPinyin) 5.dp else 5.dp
                    )
            )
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

            if (showMicroTrackpad && !settings.candidateTrackpadOnLeft) {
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
            // Clean bare post-delete correction / next-word prediction candidates (no redundant text badges!)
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
                }
            }

            val recentClip = if (settings.enableTopBarClipboardSuggestion && !isEditPanelOpen) {
                state.recentClipSuggestion
            } else null

            val leadBadges: @Composable () -> Unit = {
                if (state.canUndoSoftDelete) {
                    SoftToolbarPill("↶ 撤销", palette, accent = true, onClick = onUndo)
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
                        label = when (state.softKeyboardFloatingAlign) {
                            0 -> "靠左"
                            1 -> "居中"
                            else -> "靠右"
                        },
                        palette = palette,
                        onClick = onCycleFloatingAlign
                    )
                } else if (is123Page && !isCompactPhone) {
                    SoftToolbarPill(
                        label = if (state.softKeyboardNumpadLeft) "⇄ 移右" else "⇄ 移左",
                        palette = palette,
                        accent = true,
                        onClick = onToggleNumpadSide
                    )
                }
            }

            if (isSplit && settings.softToolbarAlign == 2) {
                // Split both sides: half on left thumb side, half on right thumb side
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
                    leadBadges()
                    leftItems.forEach { renderToolbarItem(it) }
                }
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
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    rightItems.forEach { renderToolbarItem(it) }
                }
            } else {
                // BoxWithConstraints + widthIn(min = maxWidth) ensures Alignment.End ("靠右")
                // and Alignment.CenterHorizontally ("居中") work properly even inside horizontalScroll!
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
                        leadBadges()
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
            }

            if (!showBottomChin) {
                SoftToolbarPill("切换", palette, compact = isCompactPhone, onClick = onSwitchIme)
            }
            SoftToolbarPill("收起", palette, compact = isCompactPhone, onClick = onDismiss)
        }
    }
}

@Composable
private fun BlinkingComposingText(
    rawDisplay: String,
    composingRawLength: Int,
    caretOffset: Int,
    fontSize: androidx.compose.ui.unit.TextUnit,
    textColor: Color,
    caretColor: Color,
    onSetComposingCursor: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    var caretVisible by remember { mutableStateOf(true) }
    LaunchedEffect(rawDisplay, caretOffset) {
        caretVisible = true
        while (true) {
            delay(520L)
            caretVisible = !caretVisible
        }
    }
    var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val annotated = buildAnnotatedString {
        append(rawDisplay.substring(0, caretOffset))
        withStyle(
            SpanStyle(
                color = if (caretVisible) caretColor else Color.Transparent,
                fontWeight = FontWeight.ExtraBold
            )
        ) { append("|") }
        append(rawDisplay.substring(caretOffset))
    }
    Text(
        text = annotated,
        fontSize = fontSize,
        fontWeight = FontWeight.SemiBold,
        color = textColor,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
        onTextLayout = { textLayout = it },
        modifier = modifier.pointerInput(rawDisplay, caretOffset, composingRawLength) {
            detectTapGestures { pos ->
                val layout = textLayout ?: return@detectTapGestures
                val tappedOffset = layout.getOffsetForPosition(pos)
                val targetRawCursor = SmartInputHelper.mapTappedDisplayOffsetToRawCursor(
                    rawDisplay = rawDisplay,
                    caretDisplayOffset = caretOffset,
                    tappedAnnotatedOffset = tappedOffset,
                    rawLength = composingRawLength
                )
                SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                onSetComposingCursor(targetRawCursor)
            }
        }
    )
}

/**
 * Continuous thumb micro-trackpad positioned above the split right/left cluster (图一蓝框):
 * - Left edge `‹` & right-inner edge `›`: tap OR hold thumb inside for silky continuous scrolling across all candidates
 * - Center scrub zone: maps thumb X directly onto the currently visible range of the continuous LazyRow; release commits!
 * - Far-right `✕` zone: turns danger red; releasing inside cancels without sending!
 * - Displays live `idx/total` position indicator so you always see how many candidates remain.
 */
@Composable
private fun CandidateMicroTrackpad(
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
                    isTouching && hoveredIdx in allCandidates.indices -> "${allCandidates[hoveredIdx].text} ${hoveredIdx + 1}/$total"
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

@Composable
private fun SoftTextEditPanel(
    isSplit: Boolean,
    halfWeight: Float,
    gapWeight: Float,
    contentHeight: Dp,
    bottomRaiseHeight: Dp,
    rowGap: Dp,
    keyGap: Dp,
    palette: SoftKbPalette,
    selecting: Boolean,
    onToggleSelecting: () -> Unit,
    onEditAction: (SoftEditAction) -> Unit,
    onBackspace: () -> Unit,
    onClose: () -> Unit
) {
    val editKeyHeight = ((contentHeight - rowGap * 2) / 3f).coerceIn(42.dp, 76.dp)
    val navCluster: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(rowGap)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                SoftKeyCap("行首", editKeyHeight, 1f, palette, SoftKeyKind.FN, onTap = { onEditAction(SoftEditAction.HOME) })
                SoftKeyCap("↑", editKeyHeight, 1.2f, palette, SoftKeyKind.CHAR, repeatOnHold = true, onTap = { onEditAction(SoftEditAction.UP) })
                SoftKeyCap("行尾", editKeyHeight, 1f, palette, SoftKeyKind.FN, onTap = { onEditAction(SoftEditAction.END) })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                SoftKeyCap("←", editKeyHeight, 1f, palette, SoftKeyKind.CHAR, repeatOnHold = true, onTap = { onEditAction(SoftEditAction.LEFT) })
                SoftKeyCap(
                    label = if (selecting) "选择中" else "选择",
                    height = editKeyHeight,
                    weight = 1.2f,
                    palette = palette,
                    kind = if (selecting) SoftKeyKind.ENTER else SoftKeyKind.FN,
                    onTap = onToggleSelecting
                )
                SoftKeyCap("→", editKeyHeight, 1f, palette, SoftKeyKind.CHAR, repeatOnHold = true, onTap = { onEditAction(SoftEditAction.RIGHT) })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                SoftKeyCap("全选", editKeyHeight, 1f, palette, SoftKeyKind.FN, onTap = { onEditAction(SoftEditAction.SELECT_ALL) })
                SoftKeyCap("↓", editKeyHeight, 1.2f, palette, SoftKeyKind.CHAR, repeatOnHold = true, onTap = { onEditAction(SoftEditAction.DOWN) })
                SoftKeyCap("返回", editKeyHeight, 1f, palette, SoftKeyKind.FN, onTap = onClose)
            }
        }
    }

    val actionCluster: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(rowGap)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                SoftKeyCap("复制", editKeyHeight, 1f, palette, SoftKeyKind.CHAR, onTap = { onEditAction(SoftEditAction.COPY) })
                SoftKeyCap("剪切", editKeyHeight, 1f, palette, SoftKeyKind.CHAR, onTap = { onEditAction(SoftEditAction.CUT) })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                SoftKeyCap("粘贴", editKeyHeight, 1f, palette, SoftKeyKind.CHAR, onTap = { onEditAction(SoftEditAction.PASTE) })
                SoftKeyCap("↶ 撤销", editKeyHeight, 1f, palette, SoftKeyKind.FN, onTap = { onEditAction(SoftEditAction.UNDO) })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                SoftKeyCap("⌫ 删除", editKeyHeight, 1f, palette, SoftKeyKind.FN, repeatOnHold = true, onTap = onBackspace)
                SoftKeyCap("完成", editKeyHeight, 1f, palette, SoftKeyKind.ENTER, onTap = onClose)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(contentHeight + bottomRaiseHeight)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(contentHeight),
            contentAlignment = Alignment.Center
        ) {
            if (isSplit) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(halfWeight)) { navCluster() }
                    Spacer(Modifier.weight(gapWeight))
                    Box(Modifier.weight(halfWeight)) { actionCluster() }
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1.15f)) { navCluster() }
                    Box(Modifier.weight(0.85f)) { actionCluster() }
                }
            }
        }
        if (bottomRaiseHeight > 0.dp) {
            Spacer(modifier = Modifier.height(bottomRaiseHeight))
        }
    }
}

@Composable
private fun SoftToolbarPill(
    label: String,
    palette: SoftKbPalette,
    accent: Boolean = false,
    compact: Boolean = false,
    onClick: () -> Unit
) {
    Text(
        text = label,
        fontSize = if (compact) 11.5.sp else 12.sp,
        fontWeight = if (accent) FontWeight.Medium else FontWeight.Normal,
        color = if (accent) palette.accentText else palette.pillText,
        maxLines = 1,
        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (accent) palette.accentBg else palette.pillBg)
            .clickable(onClick = onClick)
            .padding(horizontal = if (compact) 6.5.dp else 9.dp, vertical = 6.dp)
    )
}

/**
 * Anchor-preserving equal-width 5-5-5 split QWERTY keyboard with optional inward-growing
 * duplicate midline keys (`Y` on left R1, `T` on right R1, `B` on left R3).
 *
 * Key ergonomics guarantee:
 * - Every letter key across Rows 1, 2, 3 on BOTH wings shares ONE canonical physical width `keyUnit`.
 * - Outer screen edges are strictly anchored (`Q / Shift` flush left, `P / Backspace` flush right),
 *   preserving authentic diagonal QWERTY stagger (`Q-A-Z`, `W-S-X`, `U-J-M`, `I-K`, `O-L`).
 * - Extra duplicate midline keys grow *inward* into the center gap with the exact same width `keyUnit`,
 *   so toggling them NEVER compresses or shifts a single core key.
 */
@Composable
private fun EqualWidthSplitAbcKeyboard(
    halfPct: Int,
    showExtraMidlineKeys: Boolean,
    showNumberRow: Boolean = false,
    enableSpatialGuard: Boolean,
    composingRaw: String,
    palette: SoftKbPalette,
    punct: SoftPunctPack,
    inputLanguage: InputLanguage,
    shiftMode: SoftShiftMode,
    keyHeight: Dp,
    keyGap: Dp,
    enableFlick: Boolean,
    enableLongPress: Boolean,
    customFlickMap: Map<String, String>,
    leftSpaceIsSelectRole: Boolean,
    rightSpaceIsSelectRole: Boolean,
    langLabel: String,
    enterLabel: String,
    onLetterTap: (Char) -> Unit,
    onSubSymbol: (String, Boolean) -> Unit,
    onText: (String) -> Unit,
    onShiftTap: () -> Unit,
    onShiftLongPress: () -> Unit,
    onShiftPressedChanged: (Boolean) -> Unit,
    onBackspace: () -> Unit,
    onBackspaceActiveChange: (Boolean) -> Unit,
    onBackspaceSwipeSteps: (Int) -> Unit,
    onBackspaceSwipeCommit: (Int) -> Unit,
    onOpenSymbol: () -> Unit,
    onEnterVMode: () -> Unit,
    onTo123: () -> Unit,
    onSpace: () -> Unit,
    onLeftSpaceLongPress: () -> Unit,
    onRightSpaceLongPress: () -> Unit,
    onLeftSpacePressedChanged: (Boolean) -> Unit,
    onRightSpacePressedChanged: (Boolean) -> Unit,
    onToggleChineseMode: () -> Unit,
    onLangLongPress: () -> Unit,
    onEnter: () -> Unit,
    onLongPressStateChange: (Boolean) -> Unit
) {
    val isUpper = inputLanguage == InputLanguage.CHINESE || shiftMode != SoftShiftMode.OFF
    val shiftIcon = when (shiftMode) {
        SoftShiftMode.OFF -> "⇧"
        SoftShiftMode.SINGLE -> "⬆"
        SoftShiftMode.LOCKED -> "⇪"
    }
    val isCnPinyin = inputLanguage == InputLanguage.CHINESE
    val latestComposing by rememberUpdatedState(composingRaw)

    fun guardedTap(ch: Char, posture: TouchPosture, tx: Float, ty: Float, w: Int, h: Int) {
        val resolved = SoftTouchSpatialGuard.resolveLetterTap(
            tappedChar = ch,
            tapX = tx,
            tapY = ty,
            keyWidthPx = w,
            keyHeightPx = h,
            posture = posture,
            composingRaw = latestComposing,
            isChinesePinyinMode = isCnPinyin,
            enabled = enableSpatialGuard
        )
        onLetterTap(resolved)
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .systemGestureExclusion()
    ) {
        val totalW = maxWidth
        val coreWingW = (totalW * (halfPct / 100f)).coerceAtMost(totalW * 0.44f)
        val keyUnit = ((coreWingW - keyGap * 4) / 5f).coerceAtLeast(32.dp)
        val centerGap = (totalW - coreWingW * 2).coerceAtLeast(0.dp)
        val canFitExtra = showExtraMidlineKeys && centerGap >= (keyUnit * 2 + keyGap * 4 + 14.dp)
        val staggerIndent = keyUnit * 0.40f
        val modKeyW = (coreWingW - keyUnit * 4 - keyGap * 4).coerceAtLeast(keyUnit * 1.15f)
        val leftR1 = if (canFitExtra) {
            listOf('q' to "1", 'w' to "2", 'e' to "3", 'r' to "4", 't' to "5", 'y' to "6")
        } else {
            listOf('q' to "1", 'w' to "2", 'e' to "3", 'r' to "4", 't' to "5")
        }
        val rightR1 = if (canFitExtra) {
            listOf('t' to "5", 'y' to "6", 'u' to "7", 'i' to "8", 'o' to "9", 'p' to "0")
        } else {
            listOf('y' to "6", 'u' to "7", 'i' to "8", 'o' to "9", 'p' to "0")
        }
        val leftR3 = if (canFitExtra) {
            listOf('z', 'x', 'c', 'v', 'b')
        } else {
            listOf('z', 'x', 'c', 'v')
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (showNumberRow) {
                val numRowH = (keyHeight * 0.72f).coerceAtLeast(32.dp)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Row(horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                        listOf("1", "2", "3", "4", "5").forEach { d ->
                            SoftKeyCap(
                                label = d,
                                height = numRowH,
                                weight = 1f,
                                fixedWidth = keyUnit,
                                kind = SoftKeyKind.CHAR,
                                palette = palette,
                                onTap = { onText(d) }
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                        listOf("6", "7", "8", "9", "0").forEach { d ->
                            SoftKeyCap(
                                label = d,
                                height = numRowH,
                                weight = 1f,
                                fixedWidth = keyUnit,
                                kind = SoftKeyKind.CHAR,
                                palette = palette,
                                onTap = { onText(d) }
                            )
                        }
                    }
                }
            }
            // Row 1: Outer-anchored 5-key core + optional inward-growing Y (left) / T (right)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Row(horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                    leftR1.forEach { (ch, defSub) ->
                        val sub = resolveSoftSub(ch.toString(), defSub, customFlickMap)
                        SoftKeyCap(
                            label = if (isUpper) ch.uppercaseChar().toString() else ch.toString(),
                            subTop = formatSubLabelDisplay(sub),
                            height = keyHeight,
                            weight = 1f,
                            fixedWidth = keyUnit,
                            palette = palette,
                            enableFlickUp = enableFlick && sub.isNotEmpty(),
                            onTap = { onLetterTap(ch) },
                            onTapWithCoords = { tx, ty, w, h -> guardedTap(ch, TouchPosture.TABLET_SPLIT_LEFT, tx, ty, w, h) },
                            onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                            onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                            onLongPressStateChange = onLongPressStateChange
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                    rightR1.forEach { (ch, defSub) ->
                        val sub = resolveSoftSub(ch.toString(), defSub, customFlickMap)
                        SoftKeyCap(
                            label = if (isUpper) ch.uppercaseChar().toString() else ch.toString(),
                            subTop = formatSubLabelDisplay(sub),
                            height = keyHeight,
                            weight = 1f,
                            fixedWidth = keyUnit,
                            palette = palette,
                            enableFlickUp = enableFlick && sub.isNotEmpty(),
                            onTap = { onLetterTap(ch) },
                            onTapWithCoords = { tx, ty, w, h -> guardedTap(ch, TouchPosture.TABLET_SPLIT_RIGHT, tx, ty, w, h) },
                            onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                            onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                            onLongPressStateChange = onLongPressStateChange
                        )
                    }
                }
            }

            // Row 2: Authentic QWERTY stagger (0.40U outer indent) + identical keyUnit width
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Row(
                    modifier = Modifier.padding(start = staggerIndent),
                    horizontalArrangement = Arrangement.spacedBy(keyGap)
                ) {
                    listOf('a', 's', 'd', 'f', 'g').forEachIndexed { idx, ch ->
                        val sub = resolveSoftSub(ch.toString(), punct.abcR2[idx], customFlickMap)
                        SoftKeyCap(
                            label = if (isUpper) ch.uppercaseChar().toString() else ch.toString(),
                            subTop = formatSubLabelDisplay(sub),
                            height = keyHeight,
                            weight = 1f,
                            fixedWidth = keyUnit,
                            palette = palette,
                            enableFlickUp = enableFlick && sub.isNotEmpty(),
                            onTap = { onLetterTap(ch) },
                            onTapWithCoords = { tx, ty, w, h -> guardedTap(ch, TouchPosture.TABLET_SPLIT_LEFT, tx, ty, w, h) },
                            onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                            onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                            onLongPressStateChange = onLongPressStateChange
                        )
                    }
                }
                Row(
                    modifier = Modifier.padding(end = staggerIndent),
                    horizontalArrangement = Arrangement.spacedBy(keyGap)
                ) {
                    listOf('g', 'h', 'j', 'k', 'l').forEachIndexed { idx, ch ->
                        val sub = resolveSoftSub(ch.toString(), punct.abcR2[idx + 4], customFlickMap)
                        SoftKeyCap(
                            label = if (isUpper) ch.uppercaseChar().toString() else ch.toString(),
                            subTop = formatSubLabelDisplay(sub),
                            height = keyHeight,
                            weight = 1f,
                            fixedWidth = keyUnit,
                            palette = palette,
                            enableFlickUp = enableFlick && sub.isNotEmpty(),
                            onTap = { onLetterTap(ch) },
                            onTapWithCoords = { tx, ty, w, h -> guardedTap(ch, TouchPosture.TABLET_SPLIT_RIGHT, tx, ty, w, h) },
                            onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                            onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                            onLongPressStateChange = onLongPressStateChange
                        )
                    }
                }
            }

            // Row 3: Wide Shift + Z X C V (+ optional inward B) | V B N M + Wide Backspace
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Row(horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                    SoftKeyCap(
                        label = shiftIcon,
                        height = keyHeight,
                        weight = 1f,
                        fixedWidth = modKeyW,
                        kind = if (shiftMode != SoftShiftMode.OFF) SoftKeyKind.ENTER else SoftKeyKind.FN,
                        palette = palette,
                        onTap = onShiftTap,
                        onLongPress = onShiftLongPress,
                        onLongPressStateChange = onLongPressStateChange,
                        onPressedChanged = onShiftPressedChanged
                    )
                    leftR3.forEachIndexed { idx, ch ->
                        val sub = resolveSoftSub(ch.toString(), punct.abcR3[idx], customFlickMap)
                        SoftKeyCap(
                            label = if (isUpper) ch.uppercaseChar().toString() else ch.toString(),
                            subTop = formatSubLabelDisplay(sub),
                            height = keyHeight,
                            weight = 1f,
                            fixedWidth = keyUnit,
                            palette = palette,
                            enableFlickUp = enableFlick && sub.isNotEmpty(),
                            onTap = { onLetterTap(ch) },
                            onTapWithCoords = { tx, ty, w, h -> guardedTap(ch, TouchPosture.TABLET_SPLIT_LEFT, tx, ty, w, h) },
                            onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                            onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                            onLongPressStateChange = onLongPressStateChange
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                    listOf('v', 'b', 'n', 'm').forEachIndexed { idx, ch ->
                        val sub = resolveSoftSub(ch.toString(), punct.abcR3[idx + 3], customFlickMap)
                        SoftKeyCap(
                            label = if (isUpper) ch.uppercaseChar().toString() else ch.toString(),
                            subTop = formatSubLabelDisplay(sub),
                            height = keyHeight,
                            weight = 1f,
                            fixedWidth = keyUnit,
                            palette = palette,
                            enableFlickUp = enableFlick && sub.isNotEmpty(),
                            onTap = { onLetterTap(ch) },
                            onTapWithCoords = { tx, ty, w, h -> guardedTap(ch, TouchPosture.TABLET_SPLIT_RIGHT, tx, ty, w, h) },
                            onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                            onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                            onLongPressStateChange = onLongPressStateChange
                        )
                    }
                    SoftBackspaceKey(
                        height = keyHeight,
                        weight = 1f,
                        fixedWidth = modKeyW,
                        palette = palette,
                        onBackspace = onBackspace,
                        onActiveChange = onBackspaceActiveChange,
                        onSwipeSteps = onBackspaceSwipeSteps,
                        onSwipeCommit = onBackspaceSwipeCommit
                    )
                }
            }

            // Row 4: Bottom action wings cleanly aligned to coreWingW
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Row(modifier = Modifier.width(coreWingW), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                    val commaSub = resolveSoftSub(",", punct.commaSub, customFlickMap)
                    SoftKeyCap(
                        label = "符",
                        subTop = if (inputLanguage == InputLanguage.CHINESE) "V" else "",
                        height = keyHeight,
                        weight = 1f,
                        kind = SoftKeyKind.FN,
                        palette = palette,
                        onTap = onOpenSymbol,
                        onLongPress = if (inputLanguage == InputLanguage.CHINESE) onEnterVMode else null,
                        onLongPressStateChange = onLongPressStateChange
                    )
                    SoftKeyCap("123", height = keyHeight, weight = 1.1f, kind = SoftKeyKind.FN, palette = palette, onTap = onTo123)
                    SoftKeyCap(
                        label = punct.comma,
                        subTop = formatSubLabelDisplay(commaSub),
                        height = keyHeight,
                        weight = 0.9f,
                        palette = palette,
                        enableFlickUp = enableFlick && commaSub.isNotEmpty(),
                        onTap = { onText(punct.comma) },
                        onLongPress = if (enableLongPress && commaSub.isNotEmpty()) ({ onSubSymbol(commaSub, false) }) else null,
                        onFlickUp = if (commaSub.isNotEmpty()) ({ onSubSymbol(commaSub, true) }) else null,
                        onLongPressStateChange = onLongPressStateChange
                    )
                    SoftKeyCap(
                        label = if (inputLanguage == InputLanguage.ENGLISH) "space" else "空格",
                        subBottom = if (leftSpaceIsSelectRole) "滑选区" else "",
                        height = keyHeight,
                        weight = 2.6f,
                        palette = palette,
                        isSpaceKey = true,
                        longPressMs = 260L,
                        onTap = onSpace,
                        onLongPress = onLeftSpaceLongPress,
                        onPressedChanged = onLeftSpacePressedChanged
                    )
                }
                Row(modifier = Modifier.width(coreWingW), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                    val periodSub = resolveSoftSub(".", punct.periodSub, customFlickMap)
                    SoftKeyCap(
                        label = if (inputLanguage == InputLanguage.ENGLISH) "space" else "空格",
                        subBottom = if (rightSpaceIsSelectRole) "滑选区" else "",
                        height = keyHeight,
                        weight = 2.4f,
                        palette = palette,
                        isSpaceKey = true,
                        longPressMs = 260L,
                        onTap = onSpace,
                        onLongPress = onRightSpaceLongPress,
                        onPressedChanged = onRightSpacePressedChanged
                    )
                    SoftKeyCap(
                        label = punct.period,
                        subTop = formatSubLabelDisplay(periodSub),
                        height = keyHeight,
                        weight = 0.9f,
                        palette = palette,
                        enableFlickUp = enableFlick && periodSub.isNotEmpty(),
                        onTap = { onText(punct.period) },
                        onLongPress = if (enableLongPress && periodSub.isNotEmpty()) ({ onSubSymbol(periodSub, false) }) else null,
                        onFlickUp = if (periodSub.isNotEmpty()) ({ onSubSymbol(periodSub, true) }) else null,
                        onLongPressStateChange = onLongPressStateChange
                    )
                    SoftKeyCap(
                        label = langLabel,
                        height = keyHeight,
                        weight = 1.05f,
                        kind = SoftKeyKind.FN,
                        palette = palette,
                        onTap = onToggleChineseMode,
                        onLongPress = onLangLongPress,
                        onLongPressStateChange = onLongPressStateChange
                    )
                    SoftKeyCap(
                        label = enterLabel,
                        height = keyHeight,
                        weight = 1.25f,
                        kind = SoftKeyKind.ENTER,
                        palette = palette,
                        onTap = onEnter
                    )
                }
            }
        }
    }
}

@Composable
private fun SplitAbcLeftHalf(
    palette: SoftKbPalette,
    punct: SoftPunctPack,
    inputLanguage: InputLanguage,
    shiftMode: SoftShiftMode,
    keyHeight: Dp,
    keyGap: Dp,
    compact: Boolean,
    enableFlick: Boolean,
    enableLongPress: Boolean = true,
    customFlickMap: Map<String, String> = emptyMap(),
    spaceIsSelectRole: Boolean = false,
    onLetterTap: (Char) -> Unit,
    onSubSymbol: (String, Boolean) -> Unit,
    onText: (String) -> Unit,
    onShiftTap: () -> Unit,
    onShiftLongPress: () -> Unit,
    onShiftPressedChanged: (Boolean) -> Unit = {},
    onOpenSymbol: () -> Unit,
    onEnterVMode: () -> Unit = {},
    onTo123: () -> Unit,
    onSpace: () -> Unit,
    onSpaceLongPress: () -> Unit,
    onSpacePressedChanged: (Boolean) -> Unit = {},
    onLongPressStateChange: (Boolean) -> Unit
) {
    val isUpper = inputLanguage == InputLanguage.CHINESE || shiftMode != SoftShiftMode.OFF
    val shiftIcon = when (shiftMode) {
        SoftShiftMode.OFF -> "⇧"
        SoftShiftMode.SINGLE -> "⬆"
        SoftShiftMode.LOCKED -> "⇪"
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        listOf('q' to "1", 'w' to "2", 'e' to "3", 'r' to "4", 't' to "5", 'y' to "6").forEach { (ch, defSub) ->
            val sub = resolveSoftSub(ch.toString(), defSub, customFlickMap)
            SoftKeyCap(
                label = if (isUpper) ch.uppercaseChar().toString() else ch.toString(),
                subTop = formatSubLabelDisplay(sub),
                height = keyHeight,
                weight = 1f,
                palette = palette,
                enableFlickUp = enableFlick && sub.isNotEmpty(),
                onTap = { onLetterTap(ch) },
                onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                onLongPressStateChange = onLongPressStateChange
            )
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = if (compact) 10.dp else 18.dp, end = if (compact) 4.dp else 8.dp),
        horizontalArrangement = Arrangement.spacedBy(keyGap)
    ) {
        listOf('a', 's', 'd', 'f', 'g').forEachIndexed { idx, ch ->
            val sub = resolveSoftSub(ch.toString(), punct.abcR2[idx], customFlickMap)
            SoftKeyCap(
                label = if (isUpper) ch.uppercaseChar().toString() else ch.toString(),
                subTop = formatSubLabelDisplay(sub),
                height = keyHeight,
                weight = 1f,
                palette = palette,
                enableFlickUp = enableFlick && sub.isNotEmpty(),
                onTap = { onLetterTap(ch) },
                onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                onLongPressStateChange = onLongPressStateChange
            )
        }
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        SoftKeyCap(
            label = shiftIcon,
            height = keyHeight,
            weight = 1.15f,
            kind = if (shiftMode != SoftShiftMode.OFF) SoftKeyKind.ENTER else SoftKeyKind.FN,
            palette = palette,
            onTap = onShiftTap,
            onLongPress = onShiftLongPress,
            onLongPressStateChange = onLongPressStateChange,
            onPressedChanged = onShiftPressedChanged
        )
        listOf('z', 'x', 'c', 'v', 'b').forEachIndexed { idx, ch ->
            val sub = resolveSoftSub(ch.toString(), punct.abcR3[idx], customFlickMap)
            SoftKeyCap(
                label = if (isUpper) ch.uppercaseChar().toString() else ch.toString(),
                subTop = formatSubLabelDisplay(sub),
                height = keyHeight,
                weight = 1f,
                palette = palette,
                enableFlickUp = enableFlick && sub.isNotEmpty(),
                onTap = { onLetterTap(ch) },
                onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                onLongPressStateChange = onLongPressStateChange
            )
        }
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        val commaSub = resolveSoftSub(",", punct.commaSub, customFlickMap)
        SoftKeyCap(
            label = "符",
            subTop = if (inputLanguage == InputLanguage.CHINESE) "V" else "",
            height = keyHeight,
            weight = 1f,
            kind = SoftKeyKind.FN,
            palette = palette,
            onTap = onOpenSymbol,
            onLongPress = if (inputLanguage == InputLanguage.CHINESE) onEnterVMode else null,
            onLongPressStateChange = onLongPressStateChange
        )
        SoftKeyCap("123", height = keyHeight, weight = 1.15f, kind = SoftKeyKind.FN, palette = palette, onTap = onTo123)
        SoftKeyCap(
            label = punct.comma,
            subTop = formatSubLabelDisplay(commaSub),
            height = keyHeight,
            weight = 0.95f,
            palette = palette,
            enableFlickUp = enableFlick && commaSub.isNotEmpty(),
            onTap = { onText(punct.comma) },
            onLongPress = if (enableLongPress && commaSub.isNotEmpty()) ({ onSubSymbol(commaSub, false) }) else null,
            onFlickUp = if (commaSub.isNotEmpty()) ({ onSubSymbol(commaSub, true) }) else null,
            onLongPressStateChange = onLongPressStateChange
        )
        SoftKeyCap(
            label = if (inputLanguage == InputLanguage.ENGLISH) "space" else "空格",
            subBottom = if (spaceIsSelectRole) "滑选区" else "",
            height = keyHeight,
            weight = 2.9f,
            palette = palette,
            isSpaceKey = true,
            longPressMs = 260L,
            onTap = onSpace,
            onLongPress = onSpaceLongPress,
            onPressedChanged = onSpacePressedChanged
        )
    }
}

@Composable
private fun SplitAbcRightHalf(
    palette: SoftKbPalette,
    punct: SoftPunctPack,
    inputLanguage: InputLanguage,
    shiftMode: SoftShiftMode,
    keyHeight: Dp,
    keyGap: Dp,
    compact: Boolean,
    enableFlick: Boolean,
    enableLongPress: Boolean = true,
    customFlickMap: Map<String, String> = emptyMap(),
    spaceIsSelectRole: Boolean = false,
    langLabel: String,
    enterLabel: String,
    onLetterTap: (Char) -> Unit,
    onSubSymbol: (String, Boolean) -> Unit,
    onText: (String) -> Unit,
    onBackspace: () -> Unit,
    onBackspaceActiveChange: (Boolean) -> Unit,
    onBackspaceSwipeSteps: (Int) -> Unit,
    onBackspaceSwipeCommit: (Int) -> Unit,
    onSpace: () -> Unit,
    onSpaceLongPress: () -> Unit,
    onSpacePressedChanged: (Boolean) -> Unit = {},
    onToggleChineseMode: () -> Unit,
    onLangLongPress: () -> Unit,
    onEnter: () -> Unit,
    onLongPressStateChange: (Boolean) -> Unit
) {
    val isUpper = inputLanguage == InputLanguage.CHINESE || shiftMode != SoftShiftMode.OFF

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        listOf('t' to "5", 'y' to "6", 'u' to "7", 'i' to "8", 'o' to "9", 'p' to "0").forEach { (ch, defSub) ->
            val sub = resolveSoftSub(ch.toString(), defSub, customFlickMap)
            SoftKeyCap(
                label = if (isUpper) ch.uppercaseChar().toString() else ch.toString(),
                subTop = formatSubLabelDisplay(sub),
                height = keyHeight,
                weight = 1f,
                palette = palette,
                enableFlickUp = enableFlick && sub.isNotEmpty(),
                onTap = { onLetterTap(ch) },
                onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                onLongPressStateChange = onLongPressStateChange
            )
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = if (compact) 4.dp else 8.dp, end = if (compact) 10.dp else 18.dp),
        horizontalArrangement = Arrangement.spacedBy(keyGap)
    ) {
        listOf('g', 'h', 'j', 'k', 'l').forEachIndexed { idx, ch ->
            val sub = resolveSoftSub(ch.toString(), punct.abcR2[idx + 4], customFlickMap)
            SoftKeyCap(
                label = if (isUpper) ch.uppercaseChar().toString() else ch.toString(),
                subTop = formatSubLabelDisplay(sub),
                height = keyHeight,
                weight = 1f,
                palette = palette,
                enableFlickUp = enableFlick && sub.isNotEmpty(),
                onTap = { onLetterTap(ch) },
                onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                onLongPressStateChange = onLongPressStateChange
            )
        }
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        listOf('v', 'b', 'n', 'm').forEachIndexed { idx, ch ->
            val sub = resolveSoftSub(ch.toString(), punct.abcR3[idx + 3], customFlickMap)
            SoftKeyCap(
                label = if (isUpper) ch.uppercaseChar().toString() else ch.toString(),
                subTop = formatSubLabelDisplay(sub),
                height = keyHeight,
                weight = 1f,
                palette = palette,
                enableFlickUp = enableFlick && sub.isNotEmpty(),
                onTap = { onLetterTap(ch) },
                onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                onLongPressStateChange = onLongPressStateChange
            )
        }
        SoftBackspaceKey(
            height = keyHeight,
            weight = 2.15f,
            palette = palette,
            onBackspace = onBackspace,
            onActiveChange = onBackspaceActiveChange,
            onSwipeSteps = onBackspaceSwipeSteps,
            onSwipeCommit = onBackspaceSwipeCommit
        )
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        val periodSub = resolveSoftSub(".", punct.periodSub, customFlickMap)
        SoftKeyCap(
            label = if (inputLanguage == InputLanguage.ENGLISH) "space" else "空格",
            subBottom = if (spaceIsSelectRole) "滑选区" else "",
            height = keyHeight,
            weight = 2.55f,
            palette = palette,
            isSpaceKey = true,
            longPressMs = 260L,
            onTap = onSpace,
            onLongPress = onSpaceLongPress,
            onPressedChanged = onSpacePressedChanged
        )
        SoftKeyCap(
            label = punct.period,
            subTop = formatSubLabelDisplay(periodSub),
            height = keyHeight,
            weight = 0.95f,
            palette = palette,
            enableFlickUp = enableFlick && periodSub.isNotEmpty(),
            onTap = { onText(punct.period) },
            onLongPress = if (enableLongPress && periodSub.isNotEmpty()) ({ onSubSymbol(periodSub, false) }) else null,
            onFlickUp = if (periodSub.isNotEmpty()) ({ onSubSymbol(periodSub, true) }) else null,
            onLongPressStateChange = onLongPressStateChange
        )
        SoftKeyCap(
            label = langLabel,
            height = keyHeight,
            weight = 1.3f,
            kind = SoftKeyKind.FN,
            palette = palette,
            onTap = onToggleChineseMode,
            onLongPress = onLangLongPress,
            onLongPressStateChange = onLongPressStateChange
        )
        SoftKeyCap(enterLabel, height = keyHeight, weight = 1.2f, kind = SoftKeyKind.ENTER, palette = palette, onTap = onEnter)
    }
}

/**
 * Split 14-key & 18-key compact QWERTY Left Half with overlapping middle keys (same ergonomic logic as Split 26-key):
 * - 18-key Left:  [QW, E, RT, Y] / [A, SD, FG, H] / [分词, ZX, C, VB]
 * - 14-key Left:  [QW, ER, TY]   / [AS, DF, GH]   / [分词, ZX, CV, BN]
 */
@Composable
private fun SplitCompactAlphaLeftHalf(
    layout: ChineseKeyLayout,
    palette: SoftKbPalette,
    punct: SoftPunctPack,
    shiftMode: SoftShiftMode = SoftShiftMode.OFF,
    keyHeight: Dp,
    keyGap: Dp,
    rowGap: Dp = 6.dp,
    showNumberRow: Boolean = false,
    showLeftSymbolRail: Boolean = true,
    enableFlick: Boolean,
    enableLongPress: Boolean = true,
    customFlickMap: Map<String, String> = emptyMap(),
    composingRaw: String = "",
    spaceIsSelectRole: Boolean = false,
    onKeyTap: (Char) -> Unit,
    onShiftTap: () -> Unit = {},
    onShiftLongPress: () -> Unit = {},
    onShiftPressedChanged: (Boolean) -> Unit = {},
    onSubSymbol: (String, Boolean) -> Unit,
    onText: (String) -> Unit,
    onPairSymbol: (String) -> Unit = onText,
    onOpenSymbol: () -> Unit,
    onEnterVMode: () -> Unit = {},
    onTo123: () -> Unit,
    onSpace: () -> Unit,
    onSpaceLongPress: () -> Unit,
    onSpacePressedChanged: (Boolean) -> Unit = {},
    onLongPressStateChange: (Boolean) -> Unit
) {
    val rows = if (layout == ChineseKeyLayout.COMPACT_14) T9PinyinEngine.layout14Rows else T9PinyinEngine.layout18Rows
    val leftRow1 = if (layout == ChineseKeyLayout.COMPACT_14) rows[0].take(3) else rows[0].take(4)
    val leftRow2 = if (layout == ChineseKeyLayout.COMPACT_14) rows[1].take(3) else rows[1].take(4)
    val leftRow3 = if (layout == ChineseKeyLayout.COMPACT_14) rows[2].take(3) else rows[2].take(3)

    if (showNumberRow) {
        val numRowH = (keyHeight * 0.72f).coerceAtLeast(32.dp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
            listOf("1", "2", "3", "4", "5").forEach { d ->
                SoftKeyCap(label = d, height = numRowH, weight = 1f, palette = palette, onTap = { onText(d) })
            }
        }
    }

    val compactRailSymbols = remember {
        listOf("，", "。", "？", "！", "、", "：", "；", "……", "（）", "“”", "《》", "【】", "@", "#", "-", "/", "~")
    }
    val threeRowsHeight = keyHeight * 3 + rowGap * 2

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(keyGap),
        verticalAlignment = Alignment.Top
    ) {
        if (showLeftSymbolRail) {
            LazyColumn(
                modifier = Modifier
                    .width(38.dp)
                    .height(threeRowsHeight)
                    .clip(RoundedCornerShape(palette.keyCornerDp))
                    .background(palette.fnBg.copy(alpha = 0.85f)),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                items(compactRailSymbols) { sym ->
                    val isPair = sym.length == 2 && sym != "……"
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(34.dp)
                            .clickable {
                                if (isPair) onPairSymbol(sym) else onText(sym)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = sym,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.fnText,
                            maxLines = 1,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(rowGap)
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                leftRow1.forEach { spec ->
                    val sub = resolveSoftSub(spec.keyChar.toString(), spec.defaultSub, customFlickMap)
                    SoftKeyCap(
                        label = spec.label,
                        subTop = formatSubLabelDisplay(sub),
                        height = keyHeight,
                        weight = 1f,
                        palette = palette,
                        enableFlickUp = enableFlick && sub.isNotEmpty(),
                        onTap = { onKeyTap(spec.keyChar) },
                        onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                        onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                        onLongPressStateChange = onLongPressStateChange
                    )
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                leftRow2.forEach { spec ->
                    val sub = resolveSoftSub(spec.keyChar.toString(), spec.defaultSub, customFlickMap)
                    SoftKeyCap(
                        label = spec.label,
                        subTop = formatSubLabelDisplay(sub),
                        height = keyHeight,
                        weight = 1f,
                        palette = palette,
                        enableFlickUp = enableFlick && sub.isNotEmpty(),
                        onTap = { onKeyTap(spec.keyChar) },
                        onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                        onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                        onLongPressStateChange = onLongPressStateChange
                    )
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                val shiftIcon = when (shiftMode) {
                    SoftShiftMode.OFF -> "⇧"
                    SoftShiftMode.SINGLE -> "⬆"
                    SoftShiftMode.LOCKED -> "⇪"
                }
                SoftKeyCap(
                    label = if (composingRaw.isNotEmpty()) "分词" else shiftIcon,
                    height = keyHeight,
                    weight = 0.95f,
                    kind = if (composingRaw.isEmpty() && shiftMode != SoftShiftMode.OFF) SoftKeyKind.ENTER else SoftKeyKind.FN,
                    palette = palette,
                    onTap = { if (composingRaw.isNotEmpty()) onKeyTap('\'') else onShiftTap() },
                    onLongPress = if (composingRaw.isEmpty()) onShiftLongPress else null,
                    onLongPressStateChange = onLongPressStateChange,
                    onPressedChanged = { held -> if (composingRaw.isEmpty()) onShiftPressedChanged(held) else if (!held) onShiftPressedChanged(false) }
                )
                leftRow3.forEach { spec ->
                    val sub = resolveSoftSub(spec.keyChar.toString(), spec.defaultSub, customFlickMap)
                    SoftKeyCap(
                        label = spec.label,
                        subTop = formatSubLabelDisplay(sub),
                        height = keyHeight,
                        weight = 1f,
                        palette = palette,
                        enableFlickUp = enableFlick && sub.isNotEmpty(),
                        onTap = { onKeyTap(spec.keyChar) },
                        onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                        onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                        onLongPressStateChange = onLongPressStateChange
                    )
                }
            }
        }
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        val commaSub = resolveSoftSub(",", punct.commaSub, customFlickMap)
        SoftKeyCap(
            label = "符",
            subTop = "V",
            height = keyHeight,
            weight = 1f,
            kind = SoftKeyKind.FN,
            palette = palette,
            onTap = onOpenSymbol,
            onLongPress = onEnterVMode,
            onLongPressStateChange = onLongPressStateChange
        )
        SoftKeyCap("123", height = keyHeight, weight = 1.15f, kind = SoftKeyKind.FN, palette = palette, onTap = onTo123)
        SoftKeyCap(
            label = punct.comma,
            subTop = formatSubLabelDisplay(commaSub),
            height = keyHeight,
            weight = 0.95f,
            palette = palette,
            enableFlickUp = enableFlick && commaSub.isNotEmpty(),
            onTap = { onText(punct.comma) },
            onLongPress = if (enableLongPress && commaSub.isNotEmpty()) ({ onSubSymbol(commaSub, false) }) else null,
            onFlickUp = if (commaSub.isNotEmpty()) ({ onSubSymbol(commaSub, true) }) else null,
            onLongPressStateChange = onLongPressStateChange
        )
        SoftKeyCap(
            label = "空格",
            subBottom = if (spaceIsSelectRole) "滑选区" else "",
            height = keyHeight,
            weight = 2.9f,
            palette = palette,
            isSpaceKey = true,
            longPressMs = 260L,
            onTap = onSpace,
            onLongPress = onSpaceLongPress,
            onPressedChanged = onSpacePressedChanged
        )
    }
}

/**
 * Split 14-key & 18-key compact QWERTY Right Half with overlapping middle keys:
 * - 18-key Right: [RT, Y, U, I, OP] / [FG, H, JK, L] / [VB, N, M, ⌫]
 * - 14-key Right: [TY, UI, OP]      / [GH, JK, L]    / [CV, BN, M, ⌫]
 */
@Composable
private fun SplitCompactAlphaRightHalf(
    layout: ChineseKeyLayout,
    palette: SoftKbPalette,
    punct: SoftPunctPack,
    keyHeight: Dp,
    keyGap: Dp,
    showNumberRow: Boolean = false,
    enableFlick: Boolean,
    enableLongPress: Boolean = true,
    customFlickMap: Map<String, String> = emptyMap(),
    spaceIsSelectRole: Boolean = false,
    langLabel: String,
    enterLabel: String,
    onKeyTap: (Char) -> Unit,
    onSubSymbol: (String, Boolean) -> Unit,
    onText: (String) -> Unit,
    onBackspace: () -> Unit,
    onBackspaceActiveChange: (Boolean) -> Unit,
    onBackspaceSwipeSteps: (Int) -> Unit,
    onBackspaceSwipeCommit: (Int) -> Unit,
    onSpace: () -> Unit,
    onSpaceLongPress: () -> Unit,
    onSpacePressedChanged: (Boolean) -> Unit = {},
    onToggleChineseMode: () -> Unit,
    onLangLongPress: () -> Unit,
    onEnter: () -> Unit,
    onLongPressStateChange: (Boolean) -> Unit
) {
    val rows = if (layout == ChineseKeyLayout.COMPACT_14) T9PinyinEngine.layout14Rows else T9PinyinEngine.layout18Rows
    val rightRow1 = if (layout == ChineseKeyLayout.COMPACT_14) rows[0].drop(2) else rows[0].drop(2)
    val rightRow2 = if (layout == ChineseKeyLayout.COMPACT_14) rows[1].drop(2) else rows[1].drop(2)
    val rightRow3 = if (layout == ChineseKeyLayout.COMPACT_14) rows[2].drop(1) else rows[2].drop(2)

    if (showNumberRow) {
        val numRowH = (keyHeight * 0.72f).coerceAtLeast(32.dp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
            listOf("6", "7", "8", "9", "0").forEach { d ->
                SoftKeyCap(label = d, height = numRowH, weight = 1f, palette = palette, onTap = { onText(d) })
            }
        }
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        rightRow1.forEach { spec ->
            val sub = resolveSoftSub(spec.keyChar.toString(), spec.defaultSub, customFlickMap)
            SoftKeyCap(
                label = spec.label,
                subTop = formatSubLabelDisplay(sub),
                height = keyHeight,
                weight = 1f,
                palette = palette,
                enableFlickUp = enableFlick && sub.isNotEmpty(),
                onTap = { onKeyTap(spec.keyChar) },
                onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                onLongPressStateChange = onLongPressStateChange
            )
        }
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        rightRow2.forEach { spec ->
            val sub = resolveSoftSub(spec.keyChar.toString(), spec.defaultSub, customFlickMap)
            SoftKeyCap(
                label = spec.label,
                subTop = formatSubLabelDisplay(sub),
                height = keyHeight,
                weight = 1f,
                palette = palette,
                enableFlickUp = enableFlick && sub.isNotEmpty(),
                onTap = { onKeyTap(spec.keyChar) },
                onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                onLongPressStateChange = onLongPressStateChange
            )
        }
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        rightRow3.forEach { spec ->
            val sub = resolveSoftSub(spec.keyChar.toString(), spec.defaultSub, customFlickMap)
            SoftKeyCap(
                label = spec.label,
                subTop = formatSubLabelDisplay(sub),
                height = keyHeight,
                weight = 1f,
                palette = palette,
                enableFlickUp = enableFlick && sub.isNotEmpty(),
                onTap = { onKeyTap(spec.keyChar) },
                onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                onLongPressStateChange = onLongPressStateChange
            )
        }
        SoftBackspaceKey(
            height = keyHeight,
            weight = 1.35f,
            palette = palette,
            onBackspace = onBackspace,
            onActiveChange = onBackspaceActiveChange,
            onSwipeSteps = onBackspaceSwipeSteps,
            onSwipeCommit = onBackspaceSwipeCommit
        )
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        val periodSub = resolveSoftSub(".", punct.periodSub, customFlickMap)
        SoftKeyCap(
            label = "空格",
            subBottom = if (spaceIsSelectRole) "滑选区" else "",
            height = keyHeight,
            weight = 2.55f,
            palette = palette,
            isSpaceKey = true,
            longPressMs = 260L,
            onTap = onSpace,
            onLongPress = onSpaceLongPress,
            onPressedChanged = onSpacePressedChanged
        )
        SoftKeyCap(
            label = punct.period,
            subTop = formatSubLabelDisplay(periodSub),
            height = keyHeight,
            weight = 0.95f,
            palette = palette,
            enableFlickUp = enableFlick && periodSub.isNotEmpty(),
            onTap = { onText(punct.period) },
            onLongPress = if (enableLongPress && periodSub.isNotEmpty()) ({ onSubSymbol(periodSub, false) }) else null,
            onFlickUp = if (periodSub.isNotEmpty()) ({ onSubSymbol(periodSub, true) }) else null,
            onLongPressStateChange = onLongPressStateChange
        )
        SoftKeyCap(
            label = langLabel,
            height = keyHeight,
            weight = 1.3f,
            kind = SoftKeyKind.FN,
            palette = palette,
            onTap = onToggleChineseMode,
            onLongPress = onLangLongPress,
            onLongPressStateChange = onLongPressStateChange
        )
        SoftKeyCap(enterLabel, height = keyHeight, weight = 1.2f, kind = SoftKeyKind.ENTER, palette = palette, onTap = onEnter)
    }
}

/**
 * Dual-thumb Split T9 Left Half (red box layout):
 * - Left vertical sidebar (syllable filter when composing / quick punctuation when idle)
 * - Complete 3x3 T9 keypad (1..9) reachable by left thumb
 * - Bottom row: 符 / 123 / Space / 中EN
 */
@Composable
private fun SplitT9LeftHalf(
    palette: SoftKbPalette,
    keyHeight: Dp,
    keyGap: Dp,
    rowGap: Dp,
    enableFlick: Boolean,
    enableLongPress: Boolean = true,
    customFlickMap: Map<String, String> = emptyMap(),
    composingRaw: String,
    syllableOptions: List<String>,
    lockedSyllables: List<String> = emptyList(),
    langLabel: String,
    spaceIsSelectRole: Boolean = false,
    onT9Digit: (Char) -> Unit,
    onT9SelectSyllable: (String) -> Unit,
    onText: (String) -> Unit,
    onSubSymbol: (String, Boolean) -> Unit,
    onOpenSymbol: () -> Unit,
    onEnterVMode: () -> Unit = {},
    onTo123: () -> Unit,
    onSpace: () -> Unit,
    onSpaceLongPress: () -> Unit,
    onSpacePressedChanged: (Boolean) -> Unit = {},
    onToggleChineseMode: () -> Unit,
    onLangLongPress: () -> Unit,
    onLongPressStateChange: (Boolean) -> Unit
) {
    val top3Height = keyHeight * 3 + rowGap * 2
    val quickPuncts = remember { listOf("，", "。", "？", "！", "、", "：", "~", "…") }
    val shape = RoundedCornerShape(palette.keyCornerDp)
    val t9GridRows = remember {
        listOf(
            listOf(Triple('1', "@ /", "1"), Triple('2', "ABC", "2"), Triple('3', "DEF", "3")),
            listOf(Triple('4', "GHI", "4"), Triple('5', "JKL", "5"), Triple('6', "MNO", "6")),
            listOf(Triple('7', "PQRS", "7"), Triple('8', "TUV", "8"), Triple('9', "WXYZ", "9"))
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(top3Height),
        horizontalArrangement = Arrangement.spacedBy(keyGap)
    ) {
        LazyColumn(
            modifier = Modifier
                .weight(1.25f)
                .fillMaxHeight()
                .clip(shape)
                .background(palette.fnBg.copy(alpha = 0.85f))
                .padding(3.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (composingRaw.isNotEmpty() && (lockedSyllables.isNotEmpty() || syllableOptions.isNotEmpty())) {
                itemsIndexed(lockedSyllables) { idx, syl ->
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
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.enterText,
                            maxLines = 1,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                    }
                }
                items(syllableOptions) { syl ->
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
                            fontSize = 12.5.sp,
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
                            .height(34.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(palette.keyBg.copy(alpha = 0.65f))
                            .clickable { onText(sym) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = sym,
                            fontSize = 14.sp,
                            color = palette.keyText,
                            maxLines = 1,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(4.75f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(rowGap)
        ) {
            t9GridRows.forEach { rowSpecs ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                    rowSpecs.forEach { (digitCh, defLbl, defSub) ->
                        val sub = resolveSoftSub("t9_$digitCh", defSub, customFlickMap)
                        SoftKeyCap(
                            label = if (digitCh == '1') (if (composingRaw.isNotEmpty()) "分词" else defLbl) else defLbl,
                            subTop = formatSubLabelDisplay(sub),
                            height = keyHeight,
                            weight = 1f,
                            kind = if (digitCh == '1') SoftKeyKind.FN else SoftKeyKind.CHAR,
                            palette = palette,
                            enableFlickUp = enableFlick && sub.isNotEmpty(),
                            onTap = {
                                if (digitCh == '1') {
                                    if (composingRaw.isNotEmpty()) onT9Digit('\'') else onText("@")
                                } else {
                                    onT9Digit(digitCh)
                                }
                            },
                            onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                            onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                            onLongPressStateChange = onLongPressStateChange
                        )
                    }
                }
            }
        }
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        SoftKeyCap(
            label = "符",
            subTop = "V",
            height = keyHeight,
            weight = 1.0f,
            kind = SoftKeyKind.FN,
            palette = palette,
            onTap = onOpenSymbol,
            onLongPress = onEnterVMode,
            onLongPressStateChange = onLongPressStateChange
        )
        SoftKeyCap("123", height = keyHeight, weight = 1.15f, kind = SoftKeyKind.FN, palette = palette, onTap = onTo123)
        SoftKeyCap(
            label = "空格",
            subBottom = if (spaceIsSelectRole) "滑选区" else "",
            height = keyHeight,
            weight = 2.45f,
            palette = palette,
            isSpaceKey = true,
            longPressMs = 260L,
            onTap = onSpace,
            onLongPress = onSpaceLongPress,
            onPressedChanged = onSpacePressedChanged
        )
        SoftKeyCap(
            label = langLabel,
            height = keyHeight,
            weight = 1.40f,
            kind = SoftKeyKind.FN,
            palette = palette,
            onTap = onToggleChineseMode,
            onLongPress = onLangLongPress,
            onLongPressStateChange = onLongPressStateChange
        )
    }
}

/**
 * Dual-thumb Split T9 Right Half (blue box layout):
 * - Complete 3x3 T9 keypad (1..9) reachable by right thumb
 * - Right vertical action column: Backspace, Clear/Comma, Period
 * - Bottom row: 123 / Space / 中EN / Enter
 */
@Composable
private fun SplitT9RightHalf(
    palette: SoftKbPalette,
    punct: SoftPunctPack,
    keyHeight: Dp,
    keyGap: Dp,
    rowGap: Dp,
    enableFlick: Boolean,
    enableLongPress: Boolean = true,
    customFlickMap: Map<String, String> = emptyMap(),
    composingRaw: String,
    langLabel: String,
    enterLabel: String,
    spaceIsSelectRole: Boolean = false,
    onT9Digit: (Char) -> Unit,
    onT9Clear: () -> Unit,
    onText: (String) -> Unit,
    onSubSymbol: (String, Boolean) -> Unit,
    onBackspace: () -> Unit,
    onBackspaceActiveChange: (Boolean) -> Unit,
    onBackspaceSwipeSteps: (Int) -> Unit,
    onBackspaceSwipeCommit: (Int) -> Unit,
    onTo123: () -> Unit,
    onSpace: () -> Unit,
    onSpaceLongPress: () -> Unit,
    onSpacePressedChanged: (Boolean) -> Unit = {},
    onToggleChineseMode: () -> Unit,
    onLangLongPress: () -> Unit,
    onEnter: () -> Unit,
    onLongPressStateChange: (Boolean) -> Unit
) {
    val top3Height = keyHeight * 3 + rowGap * 2
    val t9GridRows = remember {
        listOf(
            listOf(Triple('1', "@ /", "1"), Triple('2', "ABC", "2"), Triple('3', "DEF", "3")),
            listOf(Triple('4', "GHI", "4"), Triple('5', "JKL", "5"), Triple('6', "MNO", "6")),
            listOf(Triple('7', "PQRS", "7"), Triple('8', "TUV", "8"), Triple('9', "WXYZ", "9"))
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(top3Height),
        horizontalArrangement = Arrangement.spacedBy(keyGap)
    ) {
        Column(
            modifier = Modifier
                .weight(4.75f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(rowGap)
        ) {
            t9GridRows.forEach { rowSpecs ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                    rowSpecs.forEach { (digitCh, defLbl, defSub) ->
                        val sub = resolveSoftSub("t9_$digitCh", defSub, customFlickMap)
                        SoftKeyCap(
                            label = if (digitCh == '1') (if (composingRaw.isNotEmpty()) "分词" else defLbl) else defLbl,
                            subTop = formatSubLabelDisplay(sub),
                            height = keyHeight,
                            weight = 1f,
                            kind = if (digitCh == '1') SoftKeyKind.FN else SoftKeyKind.CHAR,
                            palette = palette,
                            enableFlickUp = enableFlick && sub.isNotEmpty(),
                            onTap = {
                                if (digitCh == '1') {
                                    if (composingRaw.isNotEmpty()) onT9Digit('\'') else onText("@")
                                } else {
                                    onT9Digit(digitCh)
                                }
                            },
                            onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                            onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                            onLongPressStateChange = onLongPressStateChange
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(1.25f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(rowGap)
        ) {
            Row(Modifier.fillMaxWidth()) {
                SoftBackspaceKey(
                    height = keyHeight,
                    weight = 1f,
                    palette = palette,
                    onBackspace = onBackspace,
                    onActiveChange = onBackspaceActiveChange,
                    onSwipeSteps = onBackspaceSwipeSteps,
                    onSwipeCommit = onBackspaceSwipeCommit
                )
            }
            Row(Modifier.fillMaxWidth()) {
                if (composingRaw.isNotEmpty()) {
                    SoftKeyCap("重输", height = keyHeight, weight = 1f, kind = SoftKeyKind.FN, palette = palette, onTap = onT9Clear)
                } else {
                    SoftKeyCap(
                        label = punct.comma,
                        subTop = "？",
                        height = keyHeight,
                        weight = 1f,
                        kind = SoftKeyKind.FN,
                        palette = palette,
                        enableFlickUp = enableFlick,
                        onTap = { onText(punct.comma) },
                        onLongPress = if (enableLongPress) ({ onSubSymbol("？", false) }) else null,
                        onFlickUp = { onSubSymbol("？", true) },
                        onLongPressStateChange = onLongPressStateChange
                    )
                }
            }
            Row(Modifier.fillMaxWidth()) {
                SoftKeyCap(
                    label = punct.period,
                    subTop = "！",
                    height = keyHeight,
                    weight = 1f,
                    kind = SoftKeyKind.FN,
                    palette = palette,
                    enableFlickUp = enableFlick,
                    onTap = { onText(punct.period) },
                    onLongPress = if (enableLongPress) ({ onSubSymbol("！", false) }) else null,
                    onFlickUp = { onSubSymbol("！", true) },
                    onLongPressStateChange = onLongPressStateChange
                )
            }
        }
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        SoftKeyCap("123", height = keyHeight, weight = 1.05f, kind = SoftKeyKind.FN, palette = palette, onTap = onTo123)
        SoftKeyCap(
            label = "空格",
            subBottom = if (spaceIsSelectRole) "滑选区" else "",
            height = keyHeight,
            weight = 2.35f,
            palette = palette,
            isSpaceKey = true,
            longPressMs = 260L,
            onTap = onSpace,
            onLongPress = onSpaceLongPress,
            onPressedChanged = onSpacePressedChanged
        )
        SoftKeyCap(
            label = langLabel,
            height = keyHeight,
            weight = 1.30f,
            kind = SoftKeyKind.FN,
            palette = palette,
            onTap = onToggleChineseMode,
            onLongPress = onLangLongPress,
            onLongPressStateChange = onLongPressStateChange
        )
        SoftKeyCap(enterLabel, height = keyHeight, weight = 1.30f, kind = SoftKeyKind.ENTER, palette = palette, onTap = onEnter)
    }
}

@Composable
private fun Split123NumpadHalf(
    isLeft: Boolean,
    palette: SoftKbPalette,
    keyHeight: Dp,
    keyGap: Dp,
    langLabel: String,
    enterLabel: String,
    onText: (String) -> Unit,
    onBackspace: () -> Unit,
    onBackspaceActiveChange: (Boolean) -> Unit,
    onBackspaceSwipeSteps: (Int) -> Unit,
    onBackspaceSwipeCommit: (Int) -> Unit,
    onOpenSymbol: () -> Unit,
    onToAbc: () -> Unit,
    onSpace: () -> Unit,
    onSpaceLongPress: () -> Unit,
    onEnter: () -> Unit,
    onToggleChineseMode: () -> Unit,
    onLangLongPress: () -> Unit,
    onLongPressStateChange: (Boolean) -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        SoftKeyCap("+", height = keyHeight, weight = 1f, kind = SoftKeyKind.FN, palette = palette, onTap = { onText("+") })
        SoftKeyCap("1", height = keyHeight, weight = 1f, palette = palette, onTap = { onText("1") })
        SoftKeyCap("2", height = keyHeight, weight = 1f, palette = palette, onTap = { onText("2") })
        SoftKeyCap("3", height = keyHeight, weight = 1f, palette = palette, onTap = { onText("3") })
        Row(modifier = Modifier.weight(1.35f), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            SoftKeyCap("×", height = keyHeight, weight = 1f, kind = SoftKeyKind.FN, palette = palette, onTap = { onText("×") })
            SoftKeyCap("*", height = keyHeight, weight = 1f, kind = SoftKeyKind.FN, palette = palette, onTap = { onText("*") })
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        SoftKeyCap("-", height = keyHeight, weight = 1f, kind = SoftKeyKind.FN, palette = palette, onTap = { onText("-") })
        SoftKeyCap("4", height = keyHeight, weight = 1f, palette = palette, onTap = { onText("4") })
        SoftKeyCap("5", height = keyHeight, weight = 1f, palette = palette, onTap = { onText("5") })
        SoftKeyCap("6", height = keyHeight, weight = 1f, palette = palette, onTap = { onText("6") })
        Row(modifier = Modifier.weight(1.35f), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            SoftKeyCap("÷", height = keyHeight, weight = 1f, kind = SoftKeyKind.FN, palette = palette, onTap = { onText("÷") })
            SoftKeyCap("/", height = keyHeight, weight = 1f, kind = SoftKeyKind.FN, palette = palette, onTap = { onText("/") })
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        SoftKeyCap("=", height = keyHeight, weight = 1f, kind = SoftKeyKind.FN, palette = palette, onTap = { onText("=") })
        SoftKeyCap("7", height = keyHeight, weight = 1f, palette = palette, onTap = { onText("7") })
        SoftKeyCap("8", height = keyHeight, weight = 1f, palette = palette, onTap = { onText("8") })
        SoftKeyCap("9", height = keyHeight, weight = 1f, palette = palette, onTap = { onText("9") })
        SoftBackspaceKey(
            height = keyHeight,
            weight = 1.35f,
            palette = palette,
            onBackspace = onBackspace,
            onActiveChange = onBackspaceActiveChange,
            onSwipeSteps = onBackspaceSwipeSteps,
            onSwipeCommit = onBackspaceSwipeCommit
        )
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        if (isLeft) {
            SoftKeyCap("符", height = keyHeight, weight = 1.0f, kind = SoftKeyKind.FN, palette = palette, onTap = onOpenSymbol)
            SoftKeyCap("返回", height = keyHeight, weight = 1.15f, kind = SoftKeyKind.FN, palette = palette, onTap = onToAbc)
            SoftKeyCap("0", height = keyHeight, weight = 1.50f, palette = palette, onTap = { onText("0") })
            SoftKeyCap(".", height = keyHeight, weight = 0.95f, palette = palette, onTap = { onText(".") })
            SoftKeyCap("空格", height = keyHeight, weight = 1.40f, palette = palette, isSpaceKey = true, longPressMs = 260L, onTap = onSpace, onLongPress = onSpaceLongPress)
        } else {
            SoftKeyCap("空格", height = keyHeight, weight = 1.15f, palette = palette, isSpaceKey = true, longPressMs = 260L, onTap = onSpace, onLongPress = onSpaceLongPress)
            SoftKeyCap("0", height = keyHeight, weight = 1.35f, palette = palette, onTap = { onText("0") })
            SoftKeyCap(".", height = keyHeight, weight = 0.9f, palette = palette, onTap = { onText(".") })
            SoftKeyCap(
                label = langLabel,
                height = keyHeight,
                weight = 1.25f,
                kind = SoftKeyKind.FN,
                palette = palette,
                onTap = onToggleChineseMode,
                onLongPress = onLangLongPress,
                onLongPressStateChange = onLongPressStateChange
            )
            SoftKeyCap(enterLabel, height = keyHeight, weight = 1.1f, kind = SoftKeyKind.ENTER, palette = palette, onTap = onEnter)
        }
    }
}

@Composable
private fun Split123PunctHalf(
    isLeft: Boolean,
    palette: SoftKbPalette,
    punct: SoftPunctPack,
    keyHeight: Dp,
    keyGap: Dp,
    langLabel: String,
    enterLabel: String,
    onText: (String) -> Unit,
    onPairSymbol: (String) -> Unit,
    onOpenSymbol: () -> Unit,
    onToAbc: () -> Unit,
    onSpace: () -> Unit,
    onSpaceLongPress: () -> Unit,
    onEnter: () -> Unit,
    onToggleChineseMode: () -> Unit,
    onLangLongPress: () -> Unit,
    onLongPressStateChange: (Boolean) -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        punct.p1.forEach { sym ->
            SoftKeyCap(sym, height = keyHeight, weight = 1f, palette = palette, onTap = { onText(sym) })
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        punct.p2.forEach { sym ->
            SoftKeyCap(
                label = sym,
                height = keyHeight,
                weight = 1f,
                palette = palette,
                onTap = { onText(sym) },
                onLongPress = { onPairSymbol(sym) },
                onLongPressStateChange = onLongPressStateChange
            )
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        punct.p3.forEach { sym ->
            SoftKeyCap(sym, height = keyHeight, weight = 1f, palette = palette, onTap = { onText(sym) })
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        if (isLeft) {
            SoftKeyCap("符", height = keyHeight, weight = 1.0f, kind = SoftKeyKind.FN, palette = palette, onTap = onOpenSymbol)
            SoftKeyCap("返回", height = keyHeight, weight = 1.15f, kind = SoftKeyKind.FN, palette = palette, onTap = onToAbc)
            SoftKeyCap(punct.comma, height = keyHeight, weight = 0.95f, palette = palette, onTap = { onText(punct.comma) })
            SoftKeyCap(punct.period, height = keyHeight, weight = 0.95f, palette = palette, onTap = { onText(punct.period) })
            SoftKeyCap("空格", height = keyHeight, weight = 1.95f, palette = palette, isSpaceKey = true, longPressMs = 260L, onTap = onSpace, onLongPress = onSpaceLongPress)
        } else {
            SoftKeyCap("空格", height = keyHeight, weight = 1.65f, palette = palette, isSpaceKey = true, longPressMs = 260L, onTap = onSpace, onLongPress = onSpaceLongPress)
            SoftKeyCap(punct.comma, height = keyHeight, weight = 0.9f, palette = palette, onTap = { onText(punct.comma) })
            SoftKeyCap(punct.period, height = keyHeight, weight = 0.9f, palette = palette, onTap = { onText(punct.period) })
            SoftKeyCap(
                label = langLabel,
                height = keyHeight,
                weight = 1.3f,
                kind = SoftKeyKind.FN,
                palette = palette,
                onTap = onToggleChineseMode,
                onLongPress = onLangLongPress,
                onLongPressStateChange = onLongPressStateChange
            )
            SoftKeyCap(enterLabel, height = keyHeight, weight = 1.15f, kind = SoftKeyKind.ENTER, palette = palette, onTap = onEnter)
        }
    }
}

private fun resolveSoftSub(keyId: String, defaultSub: String, customFlickMap: Map<String, String>): String {
    return if (customFlickMap.containsKey(keyId)) customFlickMap[keyId].orEmpty() else defaultSub
}

private fun formatSubLabelDisplay(output: String): String {
    if (output.length <= 3) return output
    return output.take(3)
}

@Composable
private fun SoftNumberTopRow(
    palette: SoftKbPalette,
    keyHeight: Dp,
    keyGap: Dp,
    onText: (String) -> Unit
) {
    val numRowHeight = (keyHeight * 0.72f).coerceAtLeast(32.dp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0").forEach { digit ->
            SoftKeyCap(
                label = digit,
                height = numRowHeight,
                weight = 1f,
                kind = SoftKeyKind.CHAR,
                palette = palette,
                onTap = { onText(digit) }
            )
        }
    }
}

@Composable
private fun SoftCustomBottomRow(
    orderIds: List<String>,
    hiddenIds: Set<String>,
    palette: SoftKbPalette,
    punct: SoftPunctPack,
    customFlickMap: Map<String, String>,
    inputLanguage: InputLanguage,
    keyHeight: Dp,
    keyGap: Dp,
    enableFlick: Boolean,
    enableLongPress: Boolean = true,
    langLabel: String,
    enterLabel: String,
    onText: (String) -> Unit,
    onSubSymbol: (String, Boolean) -> Unit,
    onOpenSymbol: () -> Unit,
    onEnterVMode: () -> Unit = {},
    onTo123: () -> Unit,
    onSpace: () -> Unit,
    onSpaceLongPress: () -> Unit,
    onSpacePressedChanged: (Boolean) -> Unit,
    onToggleChineseMode: () -> Unit,
    onLangLongPress: () -> Unit,
    onEnter: () -> Unit,
    onLongPressStateChange: (Boolean) -> Unit
) {
    val visibleIds = SoftBottomKey.normalizeOrder(orderIds).filterNot { it in hiddenIds }
    val hiddenWeight = hiddenIds.sumOf {
        when (it) {
            SoftBottomKey.COMMA.id, SoftBottomKey.PERIOD.id -> 0.80
            else -> 0.0
        }
    }.toFloat()
    val commaSub = resolveSoftSub(",", punct.commaSub, customFlickMap)
    val periodSub = resolveSoftSub(".", punct.periodSub, customFlickMap)

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        visibleIds.forEach { keyId ->
            when (keyId) {
                SoftBottomKey.SYMBOL.id -> SoftKeyCap(
                    label = "符",
                    subTop = if (inputLanguage == InputLanguage.CHINESE) "V" else "",
                    height = keyHeight,
                    weight = 1.20f,
                    kind = SoftKeyKind.FN,
                    palette = palette,
                    onTap = onOpenSymbol,
                    onLongPress = if (inputLanguage == InputLanguage.CHINESE) onEnterVMode else null,
                    onLongPressStateChange = onLongPressStateChange
                )
                SoftBottomKey.NUM123.id -> SoftKeyCap(
                    label = "123",
                    height = keyHeight,
                    weight = 1.35f,
                    kind = SoftKeyKind.FN,
                    palette = palette,
                    onTap = onTo123
                )
                SoftBottomKey.COMMA.id -> SoftKeyCap(
                    label = punct.comma,
                    subTop = formatSubLabelDisplay(commaSub),
                    height = keyHeight,
                    weight = 0.80f,
                    palette = palette,
                    enableFlickUp = enableFlick && commaSub.isNotEmpty(),
                    onTap = { onText(punct.comma) },
                    onLongPress = if (enableLongPress && commaSub.isNotEmpty()) ({ onSubSymbol(commaSub, false) }) else null,
                    onFlickUp = if (commaSub.isNotEmpty()) ({ onSubSymbol(commaSub, true) }) else null,
                    onLongPressStateChange = onLongPressStateChange
                )
                SoftBottomKey.SPACE.id -> SoftKeyCap(
                    label = if (inputLanguage == InputLanguage.ENGLISH) "space" else "空格",
                    height = keyHeight,
                    weight = 3.20f + hiddenWeight,
                    palette = palette,
                    isSpaceKey = true,
                    longPressMs = 260L,
                    onTap = onSpace,
                    onLongPress = onSpaceLongPress,
                    onPressedChanged = onSpacePressedChanged
                )
                SoftBottomKey.PERIOD.id -> SoftKeyCap(
                    label = punct.period,
                    subTop = formatSubLabelDisplay(periodSub),
                    height = keyHeight,
                    weight = 0.80f,
                    palette = palette,
                    enableFlickUp = enableFlick && periodSub.isNotEmpty(),
                    onTap = { onText(punct.period) },
                    onLongPress = if (enableLongPress && periodSub.isNotEmpty()) ({ onSubSymbol(periodSub, false) }) else null,
                    onFlickUp = if (periodSub.isNotEmpty()) ({ onSubSymbol(periodSub, true) }) else null,
                    onLongPressStateChange = onLongPressStateChange
                )
                SoftBottomKey.LANG.id -> SoftKeyCap(
                    label = langLabel,
                    height = keyHeight,
                    weight = 1.30f,
                    kind = SoftKeyKind.FN,
                    palette = palette,
                    onTap = onToggleChineseMode,
                    onLongPress = onLangLongPress,
                    onLongPressStateChange = onLongPressStateChange
                )
                SoftBottomKey.ENTER.id -> SoftKeyCap(
                    label = enterLabel,
                    height = keyHeight,
                    weight = 1.35f,
                    kind = SoftKeyKind.ENTER,
                    palette = palette,
                    onTap = onEnter
                )
            }
        }
    }
}

@Composable
private fun FullWidthAbcRows(
    palette: SoftKbPalette,
    punct: SoftPunctPack,
    shiftMode: SoftShiftMode,
    keyHeight: Dp,
    keyGap: Dp,
    compact: Boolean,
    isCompactPhone: Boolean = false,
    enableFlick: Boolean,
    enableLongPress: Boolean = true,
    showNumberRow: Boolean = false,
    customFlickMap: Map<String, String> = emptyMap(),
    bottomRowOrder: List<String> = SoftBottomKey.defaultOrderIds,
    bottomRowHidden: Set<String> = emptySet(),
    composingRaw: String = "",
    inputLanguage: InputLanguage = InputLanguage.CHINESE,
    isPasswordField: Boolean = false,
    enableDynamicHitTarget: Boolean = true,
    enableDynamicAutoLearn: Boolean = true,
    learnedOffsets: Map<Char, LearnedKeyOffset> = emptyMap(),
    isParentTrackpadActive: Boolean = false,
    langLabel: String,
    enterLabel: String,
    onLetterTap: (Char) -> Unit,
    onRecordTouchSample: (Char, Float, Float, KeyHitBounds) -> Unit = { _, _, _, _ -> },
    onSubSymbol: (String, Boolean) -> Unit,
    onText: (String) -> Unit,
    onShiftTap: () -> Unit,
    onShiftLongPress: () -> Unit,
    onShiftPressedChanged: (Boolean) -> Unit = {},
    onBackspace: () -> Unit,
    onBackspaceActiveChange: (Boolean) -> Unit,
    onBackspaceSwipeSteps: (Int) -> Unit,
    onBackspaceSwipeCommit: (Int) -> Unit,
    onOpenSymbol: () -> Unit,
    onEnterVMode: () -> Unit = {},
    onTo123: () -> Unit,
    onSpace: () -> Unit,
    onSpaceLongPress: () -> Unit,
    onSpacePressedChanged: (Boolean) -> Unit = {},
    onToggleChineseMode: () -> Unit,
    onLangLongPress: () -> Unit,
    onEnter: () -> Unit,
    onLongPressStateChange: (Boolean) -> Unit
) {
    val isUpper = inputLanguage == InputLanguage.CHINESE || shiftMode != SoftShiftMode.OFF
    val shiftIcon = when (shiftMode) {
        SoftShiftMode.OFF -> "⇧"
        SoftShiftMode.SINGLE -> "⬆"
        SoftShiftMode.LOCKED -> "⇪"
    }

    val view = LocalView.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val hapticEnabled by rememberUpdatedState(LocalSoftHapticEnabled.current)
    val popupEnabled = LocalSoftKeyPopupEnabled.current
    val flickUpPx = with(density) { 26.dp.toPx() }

    val row1Specs = remember {
        listOf('q' to "1", 'w' to "2", 'e' to "3", 'r' to "4", 't' to "5", 'y' to "6", 'u' to "7", 'i' to "8", 'o' to "9", 'p' to "0")
    }
    val row2Chars = remember { listOf('a', 's', 'd', 'f', 'g', 'h', 'j', 'k', 'l') }
    val row3Chars = remember { listOf('z', 'x', 'c', 'v', 'b', 'n', 'm') }
    val subByChar = remember(punct, customFlickMap) {
        buildMap<Char, String> {
            row1Specs.forEach { (c, s) -> put(c, resolveSoftSub(c.toString(), s, customFlickMap)) }
            row2Chars.forEachIndexed { idx, c -> put(c, resolveSoftSub(c.toString(), punct.abcR2[idx], customFlickMap)) }
            row3Chars.forEachIndexed { idx, c -> put(c, resolveSoftSub(c.toString(), punct.abcR3[idx], customFlickMap)) }
        }
    }

    // Measured bounds of all 26 letters + Shift/Backspace exclusions in the 3-row letter grid container
    var gridOriginInRoot by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val keyBoundsMap = remember { HashMap<String, KeyHitBounds>(32) }
    val pressedLetters = remember { mutableStateMapOf<Char, Boolean>() }

    val nextWeights = remember(composingRaw, inputLanguage, enableDynamicHitTarget, isPasswordField) {
        if (enableDynamicHitTarget && !isPasswordField) {
            DynamicKeyHitModel.predictNextLetterWeights(
                composingRaw = composingRaw,
                language = inputLanguage,
                userLearnedPinyins = PinyinEngine.learnedPinyinCodes()
            )
        } else {
            emptyMap()
        }
    }

    val latestNextWeights by rememberUpdatedState(nextWeights)
    val latestLearnedOffsets by rememberUpdatedState(learnedOffsets)
    val latestEnableDynamic by rememberUpdatedState(enableDynamicHitTarget && !isPasswordField)
    val latestEnableAutoLearn by rememberUpdatedState(enableDynamicAutoLearn && !isPasswordField)
    val latestEnableFlick by rememberUpdatedState(enableFlick)
    val latestEnableLongPress by rememberUpdatedState(enableLongPress)
    val latestSubByChar by rememberUpdatedState(subByChar)
    val latestOnLetterTap by rememberUpdatedState(onLetterTap)
    val latestOnRecordSample by rememberUpdatedState(onRecordTouchSample)
    val latestOnSubSymbol by rememberUpdatedState(onSubSymbol)
    val latestOnLongState by rememberUpdatedState(onLongPressStateChange)
    val latestParentTrackpad by rememberUpdatedState(isParentTrackpadActive)

    fun registerBounds(id: String, ch: Char?, coords: LayoutCoordinates) {
        val pos = coords.positionInRoot()
        keyBoundsMap[id] = KeyHitBounds(
            id = id,
            char = ch,
            left = pos.x,
            top = pos.y,
            right = pos.x + coords.size.width.toFloat(),
            bottom = pos.y + coords.size.height.toFloat()
        )
    }

    data class ActiveLetterPointer(
        val ch: Char,
        val bounds: KeyHitBounds,
        val downX: Float,
        val downY: Float,
        var altFired: Boolean = false,
        var cancelled: Boolean = false,
        var longJob: Job? = null
    )

    if (showNumberRow) {
        SoftNumberTopRow(palette = palette, keyHeight = keyHeight, keyGap = keyGap, onText = onText)
    }

    // Unified zero-gap, true multi-touch rollover container for rows 1..3 (all 26 letters!)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { gridOriginInRoot = it.positionInRoot() }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    val active = HashMap<PointerId, ActiveLetterPointer>(4)
                    val ignoredPointers = HashSet<PointerId>(4)
                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Main)
                        if (latestParentTrackpad && active.isNotEmpty()) {
                            active.values.forEach { st ->
                                st.longJob?.cancel()
                                st.cancelled = true
                                pressedLetters.remove(st.ch)
                            }
                            active.clear()
                        }

                        for (change in ev.changes) {
                            val pid = change.id
                            if (pid in ignoredPointers) {
                                if (!change.pressed) ignoredPointers.remove(pid)
                                continue
                            }
                            if (change.pressed && pid !in active) {
                                if (change.isConsumed || latestParentTrackpad) {
                                    ignoredPointers.add(pid)
                                    continue
                                }
                                val px = change.position.x
                                val py = change.position.y
                                val rootX = px + gridOriginInRoot.x
                                val rootY = py + gridOriginInRoot.y
                                // Do not hijack direct touches on Shift or Backspace — ignore this pointer
                                // for its entire lifetime so swiping UP off Backspace NEVER bleeds into L/M!
                                val shiftB = keyBoundsMap["fn_shift"]
                                val bkspB = keyBoundsMap["fn_bksp"]
                                if ((shiftB != null && shiftB.contains(rootX, rootY)) ||
                                    (bkspB != null && bkspB.contains(rootX, rootY))
                                ) {
                                    ignoredPointers.add(pid)
                                    continue
                                }
                                val letterKeys = keyBoundsMap.values.filter { it.char != null }
                                val hit = DynamicKeyHitModel.resolveKeyHit(
                                    x = rootX,
                                    y = rootY,
                                    keys = letterKeys,
                                    nextWeights = latestNextWeights,
                                    learnedOffsets = latestLearnedOffsets,
                                    enablePredictive = latestEnableDynamic,
                                    enableAutoLearn = latestEnableAutoLearn
                                )
                                val ch = hit?.char ?: continue
                                pressedLetters[ch] = true
                                SoftHapticFeedback.perform(view, SoftHapticKind.CHAR_TAP)
                                val ptrState = ActiveLetterPointer(ch = ch, bounds = hit, downX = rootX, downY = rootY)
                                val sub = latestSubByChar[ch].orEmpty()
                                if (latestEnableLongPress && sub.isNotEmpty()) {
                                    ptrState.longJob = scope.launch {
                                        delay(320L)
                                        if (!ptrState.altFired && !ptrState.cancelled && active[pid] === ptrState) {
                                            ptrState.altFired = true
                                            latestOnLongState(true)
                                            SoftHapticFeedback.perform(view, SoftHapticKind.LONG_PRESS_OR_FLICK)
                                            latestOnSubSymbol(sub, false)
                                        }
                                    }
                                }
                                active[pid] = ptrState
                                change.consume()
                            } else if (pid in active) {
                                val ptrState = active[pid]!!
                                if (change.isConsumed || latestParentTrackpad) {
                                    ptrState.longJob?.cancel()
                                    ptrState.cancelled = true
                                    pressedLetters.remove(ptrState.ch)
                                    active.remove(pid)
                                    continue
                                }
                                if (change.pressed) {
                                    val sub = latestSubByChar[ptrState.ch].orEmpty()
                                    if (!ptrState.altFired && latestEnableFlick && sub.isNotEmpty()) {
                                        val curRootX = change.position.x + gridOriginInRoot.x
                                        val curRootY = change.position.y + gridOriginInRoot.y
                                        val upDist = ptrState.downY - curRootY
                                        val dx = abs(curRootX - ptrState.downX)
                                        if (upDist >= flickUpPx && upDist > dx * 1.45f) {
                                            ptrState.altFired = true
                                            ptrState.longJob?.cancel()
                                            SoftHapticFeedback.perform(view, SoftHapticKind.LONG_PRESS_OR_FLICK)
                                            latestOnSubSymbol(sub, true)
                                            change.consume()
                                        }
                                    }
                                } else {
                                    ptrState.longJob?.cancel()
                                    active.remove(pid)
                                    if (active.values.none { it.ch == ptrState.ch }) {
                                        pressedLetters.remove(ptrState.ch)
                                    }
                                    if (ptrState.altFired) {
                                        latestOnLongState(false)
                                    } else if (!ptrState.cancelled) {
                                        latestOnLetterTap(ptrState.ch)
                                        latestOnRecordSample(ptrState.ch, ptrState.downX, ptrState.downY, ptrState.bounds)
                                    }
                                    change.consume()
                                }
                            }
                        }
                    }
                }
            },
        verticalArrangement = Arrangement.spacedBy(if (isCompactPhone) 5.dp else 6.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
            row1Specs.forEach { (ch, _) ->
                val sub = subByChar[ch].orEmpty()
                val lbl = if (isUpper) ch.uppercaseChar().toString() else ch.toString()
                SoftVisualLetterKeyCap(
                    label = lbl,
                    subTop = formatSubLabelDisplay(sub),
                    height = keyHeight,
                    weight = 1f,
                    palette = palette,
                    pressedProvider = { pressedLetters[ch] == true },
                    popupEnabled = popupEnabled,
                    onPositioned = { coords -> registerBounds("ch_$ch", ch, coords) }
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (isCompactPhone) 14.dp else if (compact) 10.dp else 18.dp),
            horizontalArrangement = Arrangement.spacedBy(keyGap)
        ) {
            row2Chars.forEach { ch ->
                val sub = subByChar[ch].orEmpty()
                val lbl = if (isUpper) ch.uppercaseChar().toString() else ch.toString()
                SoftVisualLetterKeyCap(
                    label = lbl,
                    subTop = formatSubLabelDisplay(sub),
                    height = keyHeight,
                    weight = 1f,
                    palette = palette,
                    pressedProvider = { pressedLetters[ch] == true },
                    popupEnabled = popupEnabled,
                    onPositioned = { coords -> registerBounds("ch_$ch", ch, coords) }
                )
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
            SoftKeyCap(
                label = shiftIcon,
                height = keyHeight,
                weight = if (isCompactPhone) 1.35f else 1.4f,
                kind = if (shiftMode != SoftShiftMode.OFF) SoftKeyKind.ENTER else SoftKeyKind.FN,
                palette = palette,
                onTap = onShiftTap,
                onLongPress = onShiftLongPress,
                onLongPressStateChange = onLongPressStateChange,
                onPressedChanged = onShiftPressedChanged,
                onPositioned = { coords -> registerBounds("fn_shift", null, coords) }
            )
            row3Chars.forEach { ch ->
                val sub = subByChar[ch].orEmpty()
                val lbl = if (isUpper) ch.uppercaseChar().toString() else ch.toString()
                SoftVisualLetterKeyCap(
                    label = lbl,
                    subTop = formatSubLabelDisplay(sub),
                    height = keyHeight,
                    weight = 1f,
                    palette = palette,
                    pressedProvider = { pressedLetters[ch] == true },
                    popupEnabled = popupEnabled,
                    onPositioned = { coords -> registerBounds("ch_$ch", ch, coords) }
                )
            }
            SoftBackspaceKey(
                height = keyHeight,
                weight = if (isCompactPhone) 1.45f else 1.6f,
                palette = palette,
                onBackspace = onBackspace,
                onActiveChange = onBackspaceActiveChange,
                onSwipeSteps = onBackspaceSwipeSteps,
                onSwipeCommit = onBackspaceSwipeCommit,
                onPositioned = { coords -> registerBounds("fn_bksp", null, coords) }
            )
        }
    }

    SoftCustomBottomRow(
        orderIds = bottomRowOrder,
        hiddenIds = bottomRowHidden,
        palette = palette,
        punct = punct,
        customFlickMap = customFlickMap,
        inputLanguage = inputLanguage,
        keyHeight = keyHeight,
        keyGap = keyGap,
        enableFlick = enableFlick,
        enableLongPress = enableLongPress,
        langLabel = langLabel,
        enterLabel = enterLabel,
        onText = onText,
        onSubSymbol = onSubSymbol,
        onOpenSymbol = onOpenSymbol,
        onEnterVMode = onEnterVMode,
        onTo123 = onTo123,
        onSpace = onSpace,
        onSpaceLongPress = onSpaceLongPress,
        onSpacePressedChanged = onSpacePressedChanged,
        onToggleChineseMode = onToggleChineseMode,
        onLangLongPress = onLangLongPress,
        onEnter = onEnter,
        onLongPressStateChange = onLongPressStateChange
    )
}

/**
 * Pure visual letter keycap driven by the zero-gap unified multi-touch hit-target container.
 */
@Composable
private fun RowScope.SoftVisualLetterKeyCap(
    label: String,
    subTop: String,
    height: Dp,
    weight: Float,
    palette: SoftKbPalette,
    pressedProvider: () -> Boolean,
    popupEnabled: Boolean,
    onPositioned: (LayoutCoordinates) -> Unit
) {
    val pressed = pressedProvider()
    val density = LocalDensity.current
    val popupOffsetYPx = with(density) { (-48).dp.roundToPx() }
    val shape = RoundedCornerShape(palette.keyCornerDp)

    Box(
        modifier = Modifier
            .weight(weight)
            .height(height)
            .onGloballyPositioned(onPositioned)
            .clip(shape)
            .background(palette.keyShadow)
            .padding(bottom = 1.dp)
            .clip(shape)
            .background(if (pressed) palette.keyPressed else palette.keyBg),
        contentAlignment = Alignment.Center
    ) {
        if (subTop.isNotEmpty()) {
            Text(
                text = subTop,
                fontSize = 10.sp,
                color = palette.subText,
                maxLines = 1,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 3.dp)
            )
        }
        Text(
            text = label,
            fontSize = 18.sp,
            fontWeight = FontWeight.Normal,
            color = palette.keyText,
            maxLines = 1,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
            modifier = Modifier.padding(top = if (subTop.isNotEmpty()) 9.dp else 0.dp)
        )
        if (pressed && popupEnabled) {
            Popup(
                alignment = Alignment.TopCenter,
                offset = IntOffset(0, popupOffsetYPx),
                properties = PopupProperties(focusable = false, clippingEnabled = false)
            ) {
                Box(
                    modifier = Modifier
                        .shadow(6.dp, RoundedCornerShape(10.dp))
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.enterBg)
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.enterText,
                        maxLines = 1,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExpandedCandidateGridPanel(
    candidates: List<ImeCandidate>,
    selectedIndex: Int,
    height: Dp,
    palette: SoftKbPalette,
    onSelectCandidate: (Int) -> Unit,
    onCollapse: () -> Unit
) {
    val shape = RoundedCornerShape(palette.keyCornerDp)
    val scrollState = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(8.dp))
            .background(palette.fnBg.copy(alpha = 0.45f))
            .padding(5.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        // Dynamic-width FlowRow inside verticalScroll so long multi-char sentences NEVER truncate
        // to "藤..." while single chars pack densely side-by-side!
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scrollState)
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                candidates.forEachIndexed { idx, cand ->
                    val isSelected = idx == selectedIndex
                    val minW = when {
                        cand.text.length <= 1 -> 46.dp
                        cand.text.length == 2 -> 64.dp
                        else -> 76.dp
                    }
                    Box(
                        modifier = Modifier
                            .widthIn(min = minW)
                            .height(38.dp)
                            .clip(shape)
                            .background(if (isSelected) palette.accentBg else palette.keyBg)
                            .border(
                                width = if (isSelected) 1.dp else 0.5.dp,
                                color = if (isSelected) palette.enterBg else palette.borderColor,
                                shape = shape
                            )
                            .clickable { onSelectCandidate(idx) }
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = cand.text,
                            fontSize = if (cand.text.length <= 2) 15.5.sp else 14.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) palette.accentText else palette.keyText,
                            maxLines = 1,
                            softWrap = false,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SoftToolbarPill("⌃ 返回", palette, accent = true, onClick = onCollapse)
        }
    }
}

/**
 * Chinese 14-key & 18-key compact QWERTY Pinyin layouts:
 * - Spacious multi-letter keys in exact QWERTY muscle-memory order
 * - Live clickable syllable filter chips strip when composing
 * - Optional top number row, custom flick-up outputs, and custom bottom row
 */
@Composable
private fun ChineseCompactAlphaRows(
    layout: ChineseKeyLayout,
    palette: SoftKbPalette,
    punct: SoftPunctPack,
    shiftMode: SoftShiftMode = SoftShiftMode.OFF,
    keyHeight: Dp,
    keyGap: Dp,
    showNumberRow: Boolean,
    showLeftSymbolRail: Boolean = true,
    customFlickMap: Map<String, String>,
    bottomRowOrder: List<String>,
    bottomRowHidden: Set<String>,
    enableFlick: Boolean,
    enableLongPress: Boolean = true,
    composingRaw: String,
    syllableOptions: List<String>,
    lockedSyllables: List<String> = emptyList(),
    langLabel: String,
    enterLabel: String,
    onKeyTap: (Char) -> Unit,
    onShiftTap: () -> Unit = {},
    onShiftLongPress: () -> Unit = {},
    onShiftPressedChanged: (Boolean) -> Unit = {},
    onSelectSyllable: (String) -> Unit,
    onText: (String) -> Unit,
    onPairSymbol: (String) -> Unit = { onText(it) },
    onSubSymbol: (String, Boolean) -> Unit,
    onBackspace: () -> Unit,
    onBackspaceActiveChange: (Boolean) -> Unit,
    onBackspaceSwipeSteps: (Int) -> Unit,
    onBackspaceSwipeCommit: (Int) -> Unit,
    onOpenSymbol: () -> Unit,
    onEnterVMode: () -> Unit = {},
    onTo123: () -> Unit,
    onSpace: () -> Unit,
    onSpaceLongPress: () -> Unit,
    onSpacePressedChanged: (Boolean) -> Unit,
    onToggleChineseMode: () -> Unit,
    onLangLongPress: () -> Unit,
    onEnter: () -> Unit,
    onLongPressStateChange: (Boolean) -> Unit
) {
    val rows: List<List<CompactKeySpec>> = if (layout == ChineseKeyLayout.COMPACT_14) {
        T9PinyinEngine.layout14Rows
    } else {
        T9PinyinEngine.layout18Rows
    }

    if (composingRaw.isNotEmpty() && (lockedSyllables.isNotEmpty() || syllableOptions.size > 1)) {
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            itemsIndexed(lockedSyllables) { idx, syl ->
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
            items(syllableOptions) { syl ->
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
    } else if (showNumberRow) {
        SoftNumberTopRow(palette = palette, keyHeight = keyHeight, keyGap = keyGap, onText = onText)
    }

    val compactRailSymbols = remember {
        listOf("，", "。", "？", "！", "、", "：", "；", "……", "（）", "“”", "《》", "【】", "@", "#", "-", "/", "~")
    }
    val threeRowsHeight = keyHeight * 3 + 12.dp

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(keyGap),
        verticalAlignment = Alignment.Top
    ) {
        if (showLeftSymbolRail) {
            LazyColumn(
                modifier = Modifier
                    .width(40.dp)
                    .height(threeRowsHeight)
                    .clip(RoundedCornerShape(palette.keyCornerDp))
                    .background(palette.fnBg.copy(alpha = 0.85f)),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                items(compactRailSymbols) { sym ->
                    val isPair = sym.length == 2 && sym != "……"
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(34.dp)
                            .clickable {
                                if (isPair) onPairSymbol(sym) else onText(sym)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = sym,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.fnText,
                            maxLines = 1,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Row 1
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                rows[0].forEach { spec ->
                    val sub = resolveSoftSub(spec.keyChar.toString(), spec.defaultSub, customFlickMap)
                    SoftKeyCap(
                        label = spec.label,
                        subTop = formatSubLabelDisplay(sub),
                        height = keyHeight,
                        weight = 1f,
                        palette = palette,
                        enableFlickUp = enableFlick && sub.isNotEmpty(),
                        onTap = { onKeyTap(spec.keyChar) },
                        onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                        onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                        onLongPressStateChange = onLongPressStateChange
                    )
                }
            }

            // Row 2
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                rows[1].forEach { spec ->
                    val sub = resolveSoftSub(spec.keyChar.toString(), spec.defaultSub, customFlickMap)
                    SoftKeyCap(
                        label = spec.label,
                        subTop = formatSubLabelDisplay(sub),
                        height = keyHeight,
                        weight = 1f,
                        palette = palette,
                        enableFlickUp = enableFlick && sub.isNotEmpty(),
                        onTap = { onKeyTap(spec.keyChar) },
                        onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                        onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                        onLongPressStateChange = onLongPressStateChange
                    )
                }
            }

            // Row 3: separator `'` (when composing) / Shift (when idle, unlocks Shift+2D selection!) + compact letters + Backspace
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                val shiftIcon = when (shiftMode) {
                    SoftShiftMode.OFF -> "⇧"
                    SoftShiftMode.SINGLE -> "⬆"
                    SoftShiftMode.LOCKED -> "⇪"
                }
                SoftKeyCap(
                    label = if (composingRaw.isNotEmpty()) "分词" else shiftIcon,
                    height = keyHeight,
                    weight = if (layout == ChineseKeyLayout.COMPACT_14) 0.95f else 1.0f,
                    kind = if (composingRaw.isEmpty() && shiftMode != SoftShiftMode.OFF) SoftKeyKind.ENTER else SoftKeyKind.FN,
                    palette = palette,
                    onTap = { if (composingRaw.isNotEmpty()) onKeyTap('\'') else onShiftTap() },
                    onLongPress = if (composingRaw.isEmpty()) onShiftLongPress else null,
                    onLongPressStateChange = onLongPressStateChange,
                    onPressedChanged = { held -> if (composingRaw.isEmpty()) onShiftPressedChanged(held) else if (!held) onShiftPressedChanged(false) }
                )
                rows[2].forEach { spec ->
                    val sub = resolveSoftSub(spec.keyChar.toString(), spec.defaultSub, customFlickMap)
                    SoftKeyCap(
                        label = spec.label,
                        subTop = formatSubLabelDisplay(sub),
                        height = keyHeight,
                        weight = 1f,
                        palette = palette,
                        enableFlickUp = enableFlick && sub.isNotEmpty(),
                        onTap = { onKeyTap(spec.keyChar) },
                        onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                        onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                        onLongPressStateChange = onLongPressStateChange
                    )
                }
                SoftBackspaceKey(
                    height = keyHeight,
                    weight = if (layout == ChineseKeyLayout.COMPACT_14) 1.25f else 1.35f,
                    palette = palette,
                    onBackspace = onBackspace,
                    onActiveChange = onBackspaceActiveChange,
                    onSwipeSteps = onBackspaceSwipeSteps,
                    onSwipeCommit = onBackspaceSwipeCommit
                )
            }
        }
    }

    SoftCustomBottomRow(
        orderIds = bottomRowOrder,
        hiddenIds = bottomRowHidden,
        palette = palette,
        punct = punct,
        customFlickMap = customFlickMap,
        inputLanguage = InputLanguage.CHINESE,
        keyHeight = keyHeight,
        keyGap = keyGap,
        enableFlick = enableFlick,
        enableLongPress = enableLongPress,
        langLabel = langLabel,
        enterLabel = enterLabel,
        onText = onText,
        onSubSymbol = onSubSymbol,
        onOpenSymbol = onOpenSymbol,
        onEnterVMode = onEnterVMode,
        onTo123 = onTo123,
        onSpace = onSpace,
        onSpaceLongPress = onSpaceLongPress,
        onSpacePressedChanged = onSpacePressedChanged,
        onToggleChineseMode = onToggleChineseMode,
        onLangLongPress = onLangLongPress,
        onEnter = onEnter,
        onLongPressStateChange = onLongPressStateChange
    )
}

/**
 * Chinese T9 9-key Pinyin layout:
 * - Left sidebar: quick punctuation when idle, live clickable T9 syllable filter chips when composing
 * - Center 3x3 grid: 1(分词/'), 2(ABC)..9(WXYZ), flick-up / long-press enters digits 1..9 directly
 * - Right column: Backspace, Clear/Space, Comma/Question
 * - Bottom row: exact 1.20f / 1.35f out of 10.0f bottom-left slot alignment with 26-key & 123!
 */
@Composable
private fun ChineseT9Rows(
    palette: SoftKbPalette,
    punct: SoftPunctPack,
    keyHeight: Dp,
    keyGap: Dp,
    rowGap: Dp,
    enableFlick: Boolean,
    enableLongPress: Boolean = true,
    customFlickMap: Map<String, String> = emptyMap(),
    composingRaw: String,
    syllableOptions: List<String>,
    lockedSyllables: List<String> = emptyList(),
    langLabel: String,
    enterLabel: String,
    onT9Digit: (Char) -> Unit,
    onT9SelectSyllable: (String) -> Unit,
    onT9Clear: () -> Unit,
    onText: (String) -> Unit,
    onSubSymbol: (String, Boolean) -> Unit,
    onBackspace: () -> Unit,
    onBackspaceActiveChange: (Boolean) -> Unit,
    onBackspaceSwipeSteps: (Int) -> Unit,
    onBackspaceSwipeCommit: (Int) -> Unit,
    onOpenSymbol: () -> Unit,
    onEnterVMode: () -> Unit = {},
    onTo123: () -> Unit,
    onSpace: () -> Unit,
    onSpaceLongPress: () -> Unit,
    onSpacePressedChanged: (Boolean) -> Unit = {},
    onToggleChineseMode: () -> Unit,
    onLangLongPress: () -> Unit,
    onEnter: () -> Unit,
    onLongPressStateChange: (Boolean) -> Unit
) {
    val top3Height = keyHeight * 3 + rowGap * 2
    val quickPuncts = remember { listOf("，", "。", "？", "！", "、", "：", "~", "…") }
    val shape = RoundedCornerShape(palette.keyCornerDp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(top3Height),
        horizontalArrangement = Arrangement.spacedBy(keyGap)
    ) {
        // Left vertical column: T9 syllable filter chips when composing, quick punctuation when idle
        LazyColumn(
            modifier = Modifier
                .weight(1.55f)
                .fillMaxHeight()
                .clip(shape)
                .background(palette.fnBg.copy(alpha = 0.85f))
                .padding(3.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (composingRaw.isNotEmpty() && (lockedSyllables.isNotEmpty() || syllableOptions.isNotEmpty())) {
                itemsIndexed(lockedSyllables) { idx, syl ->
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
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.enterText,
                            maxLines = 1,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                    }
                }
                items(syllableOptions) { syl ->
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
                            fontSize = 13.sp,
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
                            .height(36.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(palette.keyBg.copy(alpha = 0.65f))
                            .clickable { onText(sym) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = sym,
                            fontSize = 15.sp,
                            color = palette.keyText,
                            maxLines = 1,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                    }
                }
            }
        }

        // Center 3x3 T9 keypad (supports per-key custom flick/long-press overrides via "t9_1".."t9_9"!)
        val t9GridRows = remember {
            listOf(
                listOf(Triple('1', "@ /", "1"), Triple('2', "ABC", "2"), Triple('3', "DEF", "3")),
                listOf(Triple('4', "GHI", "4"), Triple('5', "JKL", "5"), Triple('6', "MNO", "6")),
                listOf(Triple('7', "PQRS", "7"), Triple('8', "TUV", "8"), Triple('9', "WXYZ", "9"))
            )
        }
        Column(
            modifier = Modifier
                .weight(6.45f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(rowGap)
        ) {
            t9GridRows.forEach { rowSpecs ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                    rowSpecs.forEach { (digitCh, defLbl, defSub) ->
                        val sub = resolveSoftSub("t9_$digitCh", defSub, customFlickMap)
                        SoftKeyCap(
                            label = if (digitCh == '1') (if (composingRaw.isNotEmpty()) "分词" else defLbl) else defLbl,
                            subTop = formatSubLabelDisplay(sub),
                            height = keyHeight,
                            weight = 1f,
                            kind = if (digitCh == '1') SoftKeyKind.FN else SoftKeyKind.CHAR,
                            palette = palette,
                            enableFlickUp = enableFlick && sub.isNotEmpty(),
                            onTap = {
                                if (digitCh == '1') {
                                    if (composingRaw.isNotEmpty()) onT9Digit('\'') else onText("@")
                                } else {
                                    onT9Digit(digitCh)
                                }
                            },
                            onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                            onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                            onLongPressStateChange = onLongPressStateChange
                        )
                    }
                }
            }
        }

        // Right column: Backspace, Clear/Space, Comma/Period
        Column(
            modifier = Modifier
                .weight(2.00f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(rowGap)
        ) {
            Row(Modifier.fillMaxWidth()) {
                SoftBackspaceKey(
                    height = keyHeight,
                    weight = 1f,
                    palette = palette,
                    onBackspace = onBackspace,
                    onActiveChange = onBackspaceActiveChange,
                    onSwipeSteps = onBackspaceSwipeSteps,
                    onSwipeCommit = onBackspaceSwipeCommit
                )
            }
            Row(Modifier.fillMaxWidth()) {
                if (composingRaw.isNotEmpty()) {
                    SoftKeyCap("重输", height = keyHeight, weight = 1f, kind = SoftKeyKind.FN, palette = palette, onTap = onT9Clear)
                } else {
                    SoftKeyCap(
                        label = punct.comma,
                        subTop = "？",
                        height = keyHeight,
                        weight = 1f,
                        kind = SoftKeyKind.FN,
                        palette = palette,
                        enableFlickUp = enableFlick,
                        onTap = { onText(punct.comma) },
                        onLongPress = { onSubSymbol("？", false) },
                        onFlickUp = { onSubSymbol("？", true) },
                        onLongPressStateChange = onLongPressStateChange
                    )
                }
            }
            Row(Modifier.fillMaxWidth()) {
                SoftKeyCap(
                    label = punct.period,
                    subTop = "！",
                    height = keyHeight,
                    weight = 1f,
                    kind = SoftKeyKind.FN,
                    palette = palette,
                    enableFlickUp = enableFlick,
                    onTap = { onText(punct.period) },
                    onLongPress = { onSubSymbol("！", false) },
                    onFlickUp = { onSubSymbol("！", true) },
                    onLongPressStateChange = onLongPressStateChange
                )
            }
        }
    }

    // Bottom row: exact 1.20f / 1.35f out of 10.0f matching 26-key & 123!
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        SoftKeyCap(
            label = "符",
            subTop = "V",
            height = keyHeight,
            weight = 1.20f,
            kind = SoftKeyKind.FN,
            palette = palette,
            onTap = onOpenSymbol,
            onLongPress = onEnterVMode,
            onLongPressStateChange = onLongPressStateChange
        )
        SoftKeyCap("123", height = keyHeight, weight = 1.35f, kind = SoftKeyKind.FN, palette = palette, onTap = onTo123)
        SoftKeyCap(
            label = "空格",
            height = keyHeight,
            weight = 3.20f,
            palette = palette,
            isSpaceKey = true,
            longPressMs = 260L,
            onTap = onSpace,
            onLongPress = onSpaceLongPress,
            onPressedChanged = onSpacePressedChanged
        )
        SoftKeyCap(
            label = langLabel,
            height = keyHeight,
            weight = 1.90f,
            kind = SoftKeyKind.FN,
            palette = palette,
            onTap = onToggleChineseMode,
            onLongPress = onLangLongPress,
            onLongPressStateChange = onLongPressStateChange
        )
        SoftKeyCap(enterLabel, height = keyHeight, weight = 2.35f, kind = SoftKeyKind.ENTER, palette = palette, onTap = onEnter)
    }
}

/**
 * Dedicated spacious phone T9 calculator-style 123 numpad (fixes cramped split spacebar on narrow phone screens).
 */
@Composable
private fun PhoneCompact123Rows(
    palette: SoftKbPalette,
    keyHeight: Dp,
    keyGap: Dp,
    enterLabel: String,
    enableFlick: Boolean,
    onText: (String) -> Unit,
    onSubSymbol: (String, Boolean) -> Unit,
    onBackspace: () -> Unit,
    onBackspaceActiveChange: (Boolean) -> Unit,
    onBackspaceSwipeSteps: (Int) -> Unit,
    onBackspaceSwipeCommit: (Int) -> Unit,
    onOpenSymbol: () -> Unit,
    onToAbc: () -> Unit,
    onSpace: () -> Unit,
    onSpaceLongPress: () -> Unit,
    onEnter: () -> Unit,
    onLongPressStateChange: (Boolean) -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        SoftKeyCap("+", subTop = "=", height = keyHeight, weight = 1.55f, kind = SoftKeyKind.FN, palette = palette, enableFlickUp = enableFlick, onTap = { onText("+") }, onLongPress = { onSubSymbol("=", false) }, onFlickUp = { onSubSymbol("=", true) }, onLongPressStateChange = onLongPressStateChange)
        SoftKeyCap("1", height = keyHeight, weight = 2.15f, palette = palette, onTap = { onText("1") })
        SoftKeyCap("2", height = keyHeight, weight = 2.15f, palette = palette, onTap = { onText("2") })
        SoftKeyCap("3", height = keyHeight, weight = 2.15f, palette = palette, onTap = { onText("3") })
        SoftBackspaceKey(
            height = keyHeight,
            weight = 2.00f,
            palette = palette,
            onBackspace = onBackspace,
            onActiveChange = onBackspaceActiveChange,
            onSwipeSteps = onBackspaceSwipeSteps,
            onSwipeCommit = onBackspaceSwipeCommit
        )
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        SoftKeyCap("-", subTop = "_", height = keyHeight, weight = 1.55f, kind = SoftKeyKind.FN, palette = palette, enableFlickUp = enableFlick, onTap = { onText("-") }, onLongPress = { onSubSymbol("_", false) }, onFlickUp = { onSubSymbol("_", true) }, onLongPressStateChange = onLongPressStateChange)
        SoftKeyCap("4", height = keyHeight, weight = 2.15f, palette = palette, onTap = { onText("4") })
        SoftKeyCap("5", height = keyHeight, weight = 2.15f, palette = palette, onTap = { onText("5") })
        SoftKeyCap("6", height = keyHeight, weight = 2.15f, palette = palette, onTap = { onText("6") })
        SoftKeyCap("空格", height = keyHeight, weight = 2.00f, kind = SoftKeyKind.FN, palette = palette, isSpaceKey = true, longPressMs = 260L, onTap = onSpace, onLongPress = onSpaceLongPress)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        SoftKeyCap("*", subTop = "×", height = keyHeight, weight = 1.55f, kind = SoftKeyKind.FN, palette = palette, enableFlickUp = enableFlick, onTap = { onText("*") }, onLongPress = { onSubSymbol("×", false) }, onFlickUp = { onSubSymbol("×", true) }, onLongPressStateChange = onLongPressStateChange)
        SoftKeyCap("7", height = keyHeight, weight = 2.15f, palette = palette, onTap = { onText("7") })
        SoftKeyCap("8", height = keyHeight, weight = 2.15f, palette = palette, onTap = { onText("8") })
        SoftKeyCap("9", height = keyHeight, weight = 2.15f, palette = palette, onTap = { onText("9") })
        SoftKeyCap("/", subTop = "@", height = keyHeight, weight = 2.00f, kind = SoftKeyKind.FN, palette = palette, enableFlickUp = enableFlick, onTap = { onText("/") }, onLongPress = { onSubSymbol("@", false) }, onFlickUp = { onSubSymbol("@", true) }, onLongPressStateChange = onLongPressStateChange)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        // Exact 1.20f / 1.35f out of 10.0f matching Main ABC's 符 / 123 left-edge positions 1:1!
        SoftKeyCap("符", height = keyHeight, weight = 1.20f, kind = SoftKeyKind.FN, palette = palette, onTap = onOpenSymbol)
        SoftKeyCap("返回", height = keyHeight, weight = 1.35f, kind = SoftKeyKind.FN, palette = palette, onTap = onToAbc)
        SoftKeyCap("0", height = keyHeight, weight = 3.20f, palette = palette, onTap = { onText("0") })
        SoftKeyCap(".", subTop = ":", height = keyHeight, weight = 1.90f, palette = palette, enableFlickUp = enableFlick, onTap = { onText(".") }, onLongPress = { onSubSymbol(":", false) }, onFlickUp = { onSubSymbol(":", true) }, onLongPressStateChange = onLongPressStateChange)
        SoftKeyCap(enterLabel, height = keyHeight, weight = 2.35f, kind = SoftKeyKind.ENTER, palette = palette, onTap = onEnter)
    }
}

@Composable
private fun FullWidth123Rows(
    palette: SoftKbPalette,
    punct: SoftPunctPack,
    numpadLeft: Boolean,
    keyHeight: Dp,
    keyGap: Dp,
    langLabel: String,
    enterLabel: String,
    onText: (String) -> Unit,
    onPairSymbol: (String) -> Unit,
    onBackspace: () -> Unit,
    onBackspaceActiveChange: (Boolean) -> Unit,
    onBackspaceSwipeSteps: (Int) -> Unit,
    onBackspaceSwipeCommit: (Int) -> Unit,
    onOpenSymbol: () -> Unit,
    onToAbc: () -> Unit,
    onSpace: () -> Unit,
    onSpaceLongPress: () -> Unit,
    onToggleChineseMode: () -> Unit,
    onLangLongPress: () -> Unit,
    onEnter: () -> Unit,
    onLongPressStateChange: (Boolean) -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (numpadLeft) {
                Split123NumpadHalf(
                    isLeft = true, palette = palette, keyHeight = keyHeight, keyGap = keyGap, langLabel = langLabel, enterLabel = enterLabel,
                    onText = onText, onBackspace = onBackspace, onBackspaceActiveChange = onBackspaceActiveChange,
                    onBackspaceSwipeSteps = onBackspaceSwipeSteps, onBackspaceSwipeCommit = onBackspaceSwipeCommit,
                    onOpenSymbol = onOpenSymbol, onToAbc = onToAbc, onSpace = onSpace, onSpaceLongPress = onSpaceLongPress,
                    onEnter = onEnter, onToggleChineseMode = onToggleChineseMode, onLangLongPress = onLangLongPress,
                    onLongPressStateChange = onLongPressStateChange
                )
            } else {
                Split123PunctHalf(
                    isLeft = true, palette = palette, punct = punct, keyHeight = keyHeight, keyGap = keyGap, langLabel = langLabel, enterLabel = enterLabel,
                    onText = onText, onPairSymbol = onPairSymbol, onOpenSymbol = onOpenSymbol, onToAbc = onToAbc,
                    onSpace = onSpace, onSpaceLongPress = onSpaceLongPress, onEnter = onEnter,
                    onToggleChineseMode = onToggleChineseMode, onLangLongPress = onLangLongPress,
                    onLongPressStateChange = onLongPressStateChange
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (numpadLeft) {
                Split123PunctHalf(
                    isLeft = false, palette = palette, punct = punct, keyHeight = keyHeight, keyGap = keyGap, langLabel = langLabel, enterLabel = enterLabel,
                    onText = onText, onPairSymbol = onPairSymbol, onOpenSymbol = onOpenSymbol, onToAbc = onToAbc,
                    onSpace = onSpace, onSpaceLongPress = onSpaceLongPress, onEnter = onEnter,
                    onToggleChineseMode = onToggleChineseMode, onLangLongPress = onLangLongPress,
                    onLongPressStateChange = onLongPressStateChange
                )
            } else {
                Split123NumpadHalf(
                    isLeft = false, palette = palette, keyHeight = keyHeight, keyGap = keyGap, langLabel = langLabel, enterLabel = enterLabel,
                    onText = onText, onBackspace = onBackspace, onBackspaceActiveChange = onBackspaceActiveChange,
                    onBackspaceSwipeSteps = onBackspaceSwipeSteps, onBackspaceSwipeCommit = onBackspaceSwipeCommit,
                    onOpenSymbol = onOpenSymbol, onToAbc = onToAbc, onSpace = onSpace, onSpaceLongPress = onSpaceLongPress,
                    onEnter = onEnter, onToggleChineseMode = onToggleChineseMode, onLangLongPress = onLangLongPress,
                    onLongPressStateChange = onLongPressStateChange
                )
            }
        }
    }
}

@Composable
private fun SoftSpacebarIcon(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier
            .width(26.dp)
            .height(6.dp)
    ) {
        val strokePx = 1.8.dp.toPx()
        val half = strokePx / 2f
        val path = Path().apply {
            moveTo(half, half)
            lineTo(half, size.height - half)
            lineTo(size.width - half, size.height - half)
            lineTo(size.width - half, half)
        }
        drawPath(
            path = path,
            color = color.copy(alpha = 0.78f),
            style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

@Composable
private fun RowScope.SoftKeyCap(
    label: String,
    height: Dp,
    weight: Float,
    palette: SoftKbPalette,
    kind: SoftKeyKind = SoftKeyKind.CHAR,
    subTop: String = "",
    subBottom: String = "",
    isSpaceKey: Boolean = false,
    enableFlickUp: Boolean = false,
    longPressMs: Long = 320L,
    fixedWidth: Dp? = null,
    repeatOnHold: Boolean = false,
    onTap: () -> Unit,
    onTapWithCoords: ((Float, Float, Int, Int) -> Unit)? = null,
    onLongPress: (() -> Unit)? = null,
    onFlickUp: (() -> Unit)? = null,
    onLongPressStateChange: ((Boolean) -> Unit)? = null,
    onPressedChanged: ((Boolean) -> Unit)? = null,
    onPositioned: ((LayoutCoordinates) -> Unit)? = null
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val hapticEnabled by rememberUpdatedState(LocalSoftHapticEnabled.current)
    val popupEnabled = LocalSoftKeyPopupEnabled.current
    var pressed by remember { mutableStateOf(false) }

    val latestOnTap by rememberUpdatedState(onTap)
    val latestOnTapWithCoords by rememberUpdatedState(onTapWithCoords)
    val latestOnLongPress by rememberUpdatedState(onLongPress)
    val latestOnFlickUp by rememberUpdatedState(onFlickUp)
    val latestLongState by rememberUpdatedState(onLongPressStateChange)
    val latestPressedChanged by rememberUpdatedState(onPressedChanged)
    val latestEnableFlick by rememberUpdatedState(enableFlickUp)
    val latestLongPressMs by rememberUpdatedState(longPressMs)
    val latestRepeatOnHold by rememberUpdatedState(repeatOnHold)

    val flickUpPx = with(density) { 26.dp.toPx() }
    val popupOffsetYPx = with(density) { (-46).dp.roundToPx() }

    val normalBg = when (kind) {
        SoftKeyKind.CHAR -> palette.keyBg
        SoftKeyKind.FN -> palette.fnBg
        SoftKeyKind.ENTER -> palette.enterBg
    }
    val activeBg = when (kind) {
        SoftKeyKind.CHAR -> palette.keyPressed
        SoftKeyKind.FN -> palette.fnPressed
        SoftKeyKind.ENTER -> palette.enterPressed
    }
    val textColor = when (kind) {
        SoftKeyKind.CHAR -> palette.keyText
        SoftKeyKind.FN -> palette.fnText
        SoftKeyKind.ENTER -> palette.enterText
    }
    val shape = RoundedCornerShape(palette.keyCornerDp)

    Box(
        modifier = Modifier
            .then(if (fixedWidth != null) Modifier.width(fixedWidth) else Modifier.weight(weight))
            .height(height)
            .then(if (onPositioned != null) Modifier.onGloballyPositioned(onPositioned) else Modifier)
            .clip(shape)
            .background(palette.keyShadow)
            .padding(bottom = 1.dp)
            .clip(shape)
            .background(if (pressed) activeBg else normalBg)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val down = awaitFirstDown(requireUnconsumed = true)
                        if (latestPressedChanged != null) {
                            // Consume in Main pass so parent letter grid (FullWidthAbcRows) never hijacks Shift/Space;
                            // root Shift+2D selection observes PointerEventPass.Initial so this never blocks it.
                            down.consume()
                        }
                        val downX = down.position.x
                        val downY = down.position.y
                        pressed = true
                        latestPressedChanged?.invoke(true)
                        SoftHapticFeedback.perform(
                            view,
                            if (kind == SoftKeyKind.CHAR) SoftHapticKind.CHAR_TAP else SoftHapticKind.BACKSPACE_OR_FN
                        )

                        var altFired = false
                        val longJob: Job? = if (latestRepeatOnHold) {
                            scope.launch {
                                delay(260L)
                                if (pressed && !altFired) {
                                    altFired = true
                                    while (pressed) {
                                        SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                        latestOnTap()
                                        delay(65L)
                                    }
                                }
                            }
                        } else {
                            latestOnLongPress?.let { lp ->
                                scope.launch {
                                    delay(latestLongPressMs)
                                    if (pressed && !altFired) {
                                        altFired = true
                                        latestLongState?.invoke(true)
                                        SoftHapticFeedback.perform(view, SoftHapticKind.LONG_PRESS_OR_FLICK)
                                        lp()
                                    }
                                }
                            }
                        }

                        var cancelled = false
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Main)
                            val ch = ev.changes.firstOrNull { it.id == down.id }
                            if (ch == null || ch.isConsumed) {
                                cancelled = true
                                break
                            }
                            // Flick-up gesture for instant top-corner digit/punctuation input
                            val flickCb = latestOnFlickUp
                            if (!altFired && latestEnableFlick && flickCb != null) {
                                val upDist = downY - ch.position.y
                                val dx = abs(ch.position.x - downX)
                                if (upDist >= flickUpPx && upDist > dx * 1.45f) {
                                    altFired = true
                                    longJob?.cancel()
                                    SoftHapticFeedback.perform(view, SoftHapticKind.LONG_PRESS_OR_FLICK)
                                    flickCb()
                                    ch.consume()
                                }
                            }
                            if (!ch.pressed) {
                                break
                            }
                        }

                        longJob?.cancel()
                        pressed = false
                        latestPressedChanged?.invoke(false)
                        if (altFired) {
                            latestLongState?.invoke(false)
                        } else if (!cancelled) {
                            val coordCb = latestOnTapWithCoords
                            if (coordCb != null) {
                                coordCb(downX, downY, size.width, size.height)
                            } else {
                                latestOnTap()
                            }
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        if (subTop.isNotEmpty()) {
            Text(
                text = subTop,
                fontSize = 10.sp,
                color = palette.subText,
                maxLines = 1,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 3.dp)
            )
        }
        if (isSpaceKey && LocalSoftSpaceGraphic.current) {
            SoftSpacebarIcon(
                color = textColor,
                modifier = Modifier.padding(
                    top = if (subTop.isNotEmpty()) 9.dp else 0.dp,
                    bottom = if (subBottom.isNotEmpty()) 8.dp else 0.dp
                )
            )
        } else {
            Text(
                text = label,
                fontSize = when {
                    kind == SoftKeyKind.CHAR && label.length <= 2 -> 17.sp
                    kind == SoftKeyKind.ENTER && label.length == 1 -> 18.sp
                    kind == SoftKeyKind.ENTER -> 13.sp
                    label.length >= 3 -> 12.sp
                    else -> 14.sp
                },
                fontWeight = if (kind == SoftKeyKind.CHAR) FontWeight.Normal else FontWeight.Medium,
                color = textColor,
                maxLines = 1,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                modifier = Modifier.padding(
                    top = if (subTop.isNotEmpty()) 9.dp else 0.dp,
                    bottom = if (subBottom.isNotEmpty()) 6.dp else 0.dp
                )
            )
        }
        if (subBottom.isNotEmpty()) {
            Text(
                text = subBottom,
                fontSize = 9.sp,
                color = palette.subText,
                maxLines = 1,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 2.dp)
            )
        }
        if (pressed && popupEnabled && kind == SoftKeyKind.CHAR && label.length <= 2) {
            Popup(
                alignment = Alignment.TopCenter,
                offset = IntOffset(0, popupOffsetYPx),
                properties = PopupProperties(focusable = false, clippingEnabled = false)
            ) {
                Box(
                    modifier = Modifier
                        .shadow(6.dp, RoundedCornerShape(10.dp))
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.enterBg)
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.enterText,
                        maxLines = 1,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
            }
        }
    }
}

@Composable
private fun RowScope.SoftBackspaceKey(
    height: Dp,
    weight: Float,
    palette: SoftKbPalette,
    fixedWidth: Dp? = null,
    onBackspace: () -> Unit,
    onActiveChange: (Boolean) -> Unit,
    onSwipeSteps: (Int) -> Unit,
    onSwipeCommit: (Int) -> Unit,
    onPositioned: ((LayoutCoordinates) -> Unit)? = null
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val hapticEnabled by rememberUpdatedState(LocalSoftHapticEnabled.current)
    val shiftHeld by rememberUpdatedState(LocalSoftShiftHeld.current)
    val selecting2D by rememberUpdatedState(LocalSoftSelecting2D.current)
    var pressed by remember { mutableStateOf(false) }

    val latestOnBackspace by rememberUpdatedState(onBackspace)
    val latestOnActiveChange by rememberUpdatedState(onActiveChange)
    val latestOnSwipeSteps by rememberUpdatedState(onSwipeSteps)
    val latestOnSwipeCommit by rememberUpdatedState(onSwipeCommit)

    val swipeSlopPx = with(density) { 16.dp.toPx() }
    val swipeStepPx = with(density) { 22.dp.toPx() }
    val shape = RoundedCornerShape(palette.keyCornerDp)

    Box(
        modifier = Modifier
            .then(if (fixedWidth != null) Modifier.width(fixedWidth) else Modifier.weight(weight))
            .height(height)
            .then(if (onPositioned != null) Modifier.onGloballyPositioned(onPositioned) else Modifier)
            .clip(shape)
            .background(palette.keyShadow)
            .padding(bottom = 1.dp)
            .clip(shape)
            .background(if (pressed) palette.fnPressed else palette.fnBg)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val down = awaitFirstDown(requireUnconsumed = true)
                        val startedWithShift = shiftHeld
                        // Always consume DOWN in Main pass so FullWidthAbcRows never hijacks Backspace in portrait;
                        // parent Shift+2D selection runs in PointerEventPass.Initial so this never blocks it.
                        down.consume()
                        val downX = down.position.x
                        val downY = down.position.y
                        pressed = true
                        latestOnActiveChange(true)
                        SoftHapticFeedback.perform(view, SoftHapticKind.BACKSPACE_OR_FN)

                        var swipingDelete = false
                        var currentSteps = 0
                        var repeatFired = false
                        var consumedByShiftSelect = false

                        val repeatJob = if (startedWithShift) null else scope.launch {
                            delay(350L)
                            if (!swipingDelete && pressed && !shiftHeld && !selecting2D) {
                                repeatFired = true
                                var ticks = 0
                                while (pressed && !swipingDelete && !shiftHeld && !selecting2D) {
                                    latestOnBackspace()
                                    ticks++
                                    delay(if (ticks > 18) 32L else 55L)
                                }
                            }
                        }

                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Main)
                            val ch = ev.changes.firstOrNull { it.id == down.id }
                            if (ch == null || !ch.pressed) {
                                if (!startedWithShift && !consumedByShiftSelect) ch?.consume()
                                break
                            }

                            if (ch.isConsumed || selecting2D || (startedWithShift && shiftHeld)) {
                                if (ch.isConsumed || selecting2D) {
                                    consumedByShiftSelect = true
                                    repeatJob?.cancel()
                                    if (swipingDelete) {
                                        swipingDelete = false
                                        currentSteps = 0
                                        latestOnSwipeSteps(0)
                                    }
                                }
                                // Yield completely to Shift + 2D cross-line select-and-delete
                                continue
                            }

                            ch.consume()

                            val leftDist = downX - ch.position.x
                            val vertDist = abs(ch.position.y - downY)
                            if (!swipingDelete && !repeatFired && leftDist >= swipeSlopPx && leftDist > vertDist * 1.25f) {
                                swipingDelete = true
                                repeatJob?.cancel()
                            }
                            if (swipingDelete) {
                                val steps = if (leftDist < swipeSlopPx * 0.65f) {
                                    0
                                } else {
                                    ((leftDist - swipeSlopPx) / swipeStepPx).toInt() + 1
                                }
                                if (steps != currentSteps) {
                                    currentSteps = steps
                                    latestOnSwipeSteps(steps)
                                    SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                }
                            }
                        }

                        repeatJob?.cancel()
                        pressed = false
                        latestOnActiveChange(false)

                        if (consumedByShiftSelect) {
                            // Parent Shift+2D selection handler already finalized & deleted the selection
                        } else if (swipingDelete) {
                            latestOnSwipeCommit(currentSteps)
                        } else if (!repeatFired) {
                            latestOnBackspace()
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "⌫",
            fontSize = 18.sp,
            fontWeight = FontWeight.Medium,
            color = palette.fnText,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
        )
    }
}
