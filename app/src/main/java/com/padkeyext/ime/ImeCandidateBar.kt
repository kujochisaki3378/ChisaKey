package com.padkeyext.ime

import android.graphics.Rect
import android.view.MotionEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextLayoutResult
import com.padkeyext.data.input.SmartInputHelper
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.padkeyext.data.japanese.RomajiConverter
import com.padkeyext.data.pinyin.ImeCandidate
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.pinyin.ShuangpinScheme
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.CandidatePositionMode
import com.padkeyext.data.prefs.InputLanguage
import com.padkeyext.model.OverlayUiState
import com.padkeyext.model.PanelMode
import com.padkeyext.ui.overlay.DotDragGripCanvas
import com.padkeyext.ui.overlay.OverlayCallbacks
import com.padkeyext.ui.overlay.OverlayPanel
import kotlin.math.hypot
import kotlin.math.roundToInt

enum class SoftEditAction {
    UP, DOWN, LEFT, RIGHT, HOME, END, SELECT_ALL, COPY, CUT, PASTE, UNDO, DELETE, DELETE_SELECTION_ONLY, CLEAR_SELECTION
}

enum class CandidateStripMode {
    COMPOSING,
    PREDICTION,
    DELETE_CORRECTION
}

enum class InlineLexiconCategory(val label: String) {
    KAOMOJI("颜文字"),
    EMOJI("Emoji"),
    SYMBOL("符号"),
    PHRASE("短语");

    fun next(): InlineLexiconCategory = when (this) {
        KAOMOJI -> EMOJI
        EMOJI -> SYMBOL
        SYMBOL -> PHRASE
        PHRASE -> KAOMOJI
    }
}

enum class InlineLexiconField {
    TRIGGER,
    BODY,
    NOTE
}

data class InlineLexiconDraft(
    val category: InlineLexiconCategory = InlineLexiconCategory.KAOMOJI,
    val trigger: String = "",
    val body: String = "",
    val note: String = "",
    val activeField: InlineLexiconField = InlineLexiconField.BODY,
    val cursor: Int = 0,
    val originalSymbol: String? = null,
    val originalCategory: InlineLexiconCategory? = null,
    val isBuiltIn: Boolean = false
) {
    fun activeText(): String = when (activeField) {
        InlineLexiconField.TRIGGER -> trigger
        InlineLexiconField.BODY -> body
        InlineLexiconField.NOTE -> note
    }

    fun focusField(field: InlineLexiconField, cursorPos: Int? = null): InlineLexiconDraft {
        val targetText = when (field) {
            InlineLexiconField.TRIGGER -> trigger
            InlineLexiconField.BODY -> body
            InlineLexiconField.NOTE -> note
        }
        var clamped = (cursorPos ?: targetText.length).coerceIn(0, targetText.length)
        if (clamped > 0 && clamped < targetText.length &&
            Character.isLowSurrogate(targetText[clamped]) &&
            Character.isHighSurrogate(targetText[clamped - 1])
        ) {
            clamped--
        }
        return copy(activeField = field, cursor = clamped)
    }

    fun withActiveText(nextText: String, nextCursor: Int): InlineLexiconDraft {
        val c = nextCursor.coerceIn(0, nextText.length)
        return when (activeField) {
            InlineLexiconField.TRIGGER -> copy(trigger = nextText, cursor = c)
            InlineLexiconField.BODY -> copy(body = nextText, cursor = c)
            InlineLexiconField.NOTE -> copy(note = nextText, cursor = c)
        }
    }

    fun insertAtCursor(str: String): InlineLexiconDraft {
        if (str.isEmpty()) return this
        val curText = activeText()
        val pos = cursor.coerceIn(0, curText.length)
        val updated = curText.substring(0, pos) + str + curText.substring(pos)
        return withActiveText(updated, pos + str.length)
    }

    fun backspaceAtCursor(): InlineLexiconDraft {
        val curText = activeText()
        val pos = cursor.coerceIn(0, curText.length)
        if (pos > 0) {
            var delStart = pos - 1
            if (delStart > 0 && Character.isLowSurrogate(curText[delStart]) && Character.isHighSurrogate(curText[delStart - 1])) {
                delStart--
            }
            val updated = curText.removeRange(delStart, pos)
            return withActiveText(updated, delStart)
        }
        return when (activeField) {
            InlineLexiconField.NOTE -> copy(activeField = InlineLexiconField.BODY, cursor = body.length)
            InlineLexiconField.BODY -> copy(activeField = InlineLexiconField.TRIGGER, cursor = trigger.length)
            InlineLexiconField.TRIGGER -> this
        }
    }

    /** Continuous horizontal cursor glide that crosses seamlessly across 触发 <-> 本体 <-> 备注. */
    fun moveCursorHorizontal(delta: Int): InlineLexiconDraft {
        if (delta == 0) return this
        var st = this
        val step = if (delta > 0) 1 else -1
        repeat(kotlin.math.abs(delta)) {
            val curText = st.activeText()
            val pos = st.cursor.coerceIn(0, curText.length)
            if (step > 0) {
                if (pos < curText.length) {
                    var next = pos + 1
                    if (next < curText.length && Character.isLowSurrogate(curText[next]) && Character.isHighSurrogate(curText[next - 1])) {
                        next++
                    }
                    st = st.copy(cursor = next)
                } else {
                    st = when (st.activeField) {
                        InlineLexiconField.TRIGGER -> st.copy(activeField = InlineLexiconField.BODY, cursor = 0)
                        InlineLexiconField.BODY -> st.copy(activeField = InlineLexiconField.NOTE, cursor = 0)
                        InlineLexiconField.NOTE -> st
                    }
                }
            } else {
                if (pos > 0) {
                    var next = pos - 1
                    if (next > 0 && Character.isLowSurrogate(curText[next]) && Character.isHighSurrogate(curText[next - 1])) {
                        next--
                    }
                    st = st.copy(cursor = next)
                } else {
                    st = when (st.activeField) {
                        InlineLexiconField.NOTE -> st.copy(activeField = InlineLexiconField.BODY, cursor = st.body.length)
                        InlineLexiconField.BODY -> st.copy(activeField = InlineLexiconField.TRIGGER, cursor = st.trigger.length)
                        InlineLexiconField.TRIGGER -> st
                    }
                }
            }
        }
        return st
    }
}

data class ImeUiState(
    val inputLanguage: InputLanguage = InputLanguage.CHINESE,
    val composingRaw: String = "",
    val composingDisplay: String = "",
    val composingHint: String = "",
    val composingCursor: Int = 0,
    val composingSwipeDeleteCount: Int = 0,
    val candidates: List<ImeCandidate> = emptyList(),
    val candidateStripMode: CandidateStripMode = CandidateStripMode.COMPOSING,
    val selectedCandidateIndex: Int = 0,
    val pageIndex: Int = 0,
    val overlayState: OverlayUiState = OverlayUiState(),
    val showInlineOverlay: Boolean = false,
    val clipboardHotkeyLabel: String = "Alt + V",
    val symbolHotkeyLabel: String = "Alt + S",
    val useFloatingImeBar: Boolean = false,
    val idlePillCompact: Boolean = true,
    val isIdleExpanded: Boolean = false,
    val isIdleDockedRight: Boolean = true,
    val candidatePositionMode: CandidatePositionMode = CandidatePositionMode.SMART_FOLLOW,
    val showSoftKeyboard: Boolean = false,
    val softKeyboardSplitLandscape: Boolean = true,
    val softKeyboardNumpadLeft: Boolean = false,
    val softKeyboardSplitHalfPercent: Int = com.padkeyext.data.prefs.AppPrefs.DEFAULT_SPLIT_HALF_PERCENT,
    val softKeyboardHeightLevel: Int = 1,
    val softKeyboardFloating: Boolean = false,
    val softKeyboardFloatingAlign: Int = 2,
    val enableFlickUpSubLabel: Boolean = true,
    val canUndoSoftDelete: Boolean = false,
    val canUndoClipboardPaste: Boolean = false,
    val hasActiveSoftSelection: Boolean = false,
    val recentClipSuggestion: String? = null,
    val recentClipKind: Int = 0, // 0=normal, 1=OTP verification code, 2=cleanable tracking URL
    val t9SyllableOptions: List<String> = emptyList(),
    val t9LockedSyllable: String? = null,
    val t9LockedSyllables: List<String> = emptyList(),
    val isCapsLockOn: Boolean = false,
    val softEnterLabel: String = "↵",
    val isNumericField: Boolean = false,
    val isSoft123Page: Boolean = false,
    val isPasswordField: Boolean = false,
    val isIncognitoField: Boolean = false,
    val inputSessionId: Int = 0,
    val inlineLexiconDraft: InlineLexiconDraft? = null,
    val explicitVMode: Boolean = false,
    val englishAutoCapRequested: Boolean = false,
    val englishAutoCapCapsLock: Boolean = false,
    val preEditCommittedText: String = ""
) {
    val isChineseMode: Boolean get() = inputLanguage == InputLanguage.CHINESE

    /** Password OR incognito (IME_FLAG_NO_PERSONALIZED_LEARNING) fields: no learning/prediction/undo. */
    val isNoLearningField: Boolean get() = isPasswordField || isIncognitoField
}

@Composable
fun ImeRootView(
    state: ImeUiState,
    overlayCallbacks: OverlayCallbacks,
    candidateActions: ImeCandidateActions = ImeCandidateActions(),
    softInputActions: ImeSoftInputActions = ImeSoftInputActions(),
    layoutPanelActions: ImeLayoutAndPanelActions = ImeLayoutAndPanelActions(),
    inlineLexiconActions: ImeInlineLexiconActions = ImeInlineLexiconActions()
) {
    // Wave A2: source every callback from the immutable action bundles; the body below is unchanged.
    val onSelectCandidate = candidateActions.onSelectCandidate
    val onDismissSuggestions = candidateActions.onDismissSuggestions
    val onForgetCandidate = candidateActions.onForgetCandidate
    val onPinCandidateTop = candidateActions.onPinCandidateTop
    val onDemoteSymbolCandidate = candidateActions.onDemoteSymbolCandidate
    val onBlockSymbolCandidate = candidateActions.onBlockSymbolCandidate
    val onEditSymbolCandidate = candidateActions.onEditSymbolCandidate
    val onPrevPage = candidateActions.onPrevPage
    val onNextPage = candidateActions.onNextPage
    val onSoftChar = softInputActions.onChar
    val onSoftText = softInputActions.onText
    val onSoftPairSymbol = softInputActions.onPairSymbol
    val onSoftBackspace = softInputActions.onBackspace
    val onSoftBackspaceSwipePreview = softInputActions.onBackspaceSwipePreview
    val onSoftBackspaceSwipeCommit = softInputActions.onBackspaceSwipeCommit
    val onSoftUndo = softInputActions.onUndo
    val onUndoClipboardPaste = softInputActions.onUndoClipboardPaste
    val onSoftSpace = softInputActions.onSpace
    val onSoftEnter = softInputActions.onEnter
    val onSoftCursorMove = softInputActions.onCursorMove
    val onSetComposingCursor = softInputActions.onSetComposingCursor
    val onSetComposingRaw = softInputActions.onSetComposingRaw
    val onSetSoft123Page = softInputActions.onSet123Page
    val onSoftSelectionDrag = softInputActions.onSelectionDrag
    val onSoftSelectionDragEnd = softInputActions.onSelectionDragEnd
    val onCommitRecentClip = softInputActions.onCommitRecentClip
    val onDismissRecentClip = softInputActions.onDismissRecentClip
    val onSoftEditAction = softInputActions.onEditAction
    val onT9Digit = softInputActions.onT9Digit
    val onT9SelectSyllable = softInputActions.onT9SelectSyllable
    val onT9Clear = softInputActions.onT9Clear
    val onToggleT9 = softInputActions.onToggleT9
    val onContentBoundsChanged = layoutPanelActions.onContentBoundsChanged
    val onToggleChineseMode = layoutPanelActions.onToggleChineseMode
    val onToggleJapaneseMode = layoutPanelActions.onToggleJapaneseMode
    val onOpenClipboard = layoutPanelActions.onOpenClipboard
    val onOpenSymbol = layoutPanelActions.onOpenSymbol
    val onOpenEmoji = layoutPanelActions.onOpenEmoji
    val onSwitchIme = layoutPanelActions.onSwitchIme
    val onToggleIdleExpanded = layoutPanelActions.onToggleIdleExpanded
    val onTogglePositionMode = layoutPanelActions.onTogglePositionMode
    val onSummonSoftKeyboard = layoutPanelActions.onSummonSoftKeyboard
    val onToggleSoftSplit = layoutPanelActions.onToggleSplit
    val onToggleSoftNumpadSide = layoutPanelActions.onToggleNumpadSide
    val onAdjustSoftSplitWidth = layoutPanelActions.onAdjustSplitWidth
    val onToggleSoftFloating = layoutPanelActions.onToggleFloating
    val onCycleSoftFloatingAlign = layoutPanelActions.onCycleFloatingAlign
    val onCycleSoftHeight = layoutPanelActions.onCycleHeight
    val onSoftFloatingSettled = layoutPanelActions.onSoftFloatingSettled
    val onSoftDismiss = layoutPanelActions.onDismiss
    val onCycleInlineLexiconCategory = inlineLexiconActions.onCycleCategory
    val onSelectInlineLexiconField = inlineLexiconActions.onSelectField
    val onSaveInlineLexiconDraft = inlineLexiconActions.onSaveDraft
    val onCancelInlineLexiconDraft = inlineLexiconActions.onCancelDraft
    val showOverlay = state.showInlineOverlay && state.overlayState.mode != PanelMode.NONE
    val showInlineBar = !state.useFloatingImeBar && !state.showSoftKeyboard
    val isFloatingSoft = state.showSoftKeyboard && state.softKeyboardFloating && !showOverlay

    var floatOffsetX by remember { mutableFloatStateOf(0f) }
    var floatOffsetY by remember { mutableFloatStateOf(0f) }
    var rootSizePx by remember { mutableStateOf(IntSize.Zero) }
    var cardSizePx by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val orientation = LocalConfiguration.current.orientation
    var measuredSoftHeightPx by remember(orientation, state.softKeyboardFloating) { mutableIntStateOf(0) }
    val lockedDockedHeightDp = remember(measuredSoftHeightPx, density) {
        if (measuredSoftHeightPx > 0) with(density) { measuredSoftHeightPx.toDp() } else null
    }

    LaunchedEffect(state.softKeyboardFloating, state.softKeyboardFloatingAlign) {
        floatOffsetX = 0f
        floatOffsetY = 0f
    }

    LaunchedEffect(showOverlay, showInlineBar, state.showSoftKeyboard) {
        if (!showOverlay && !showInlineBar && !state.showSoftKeyboard) {
            onContentBoundsChanged(Rect())
        }
    }

    if (!showOverlay && !showInlineBar && !state.showSoftKeyboard) {
        return
    }

    val boxAlignment = when {
        isFloatingSoft -> when (state.softKeyboardFloatingAlign) {
            0 -> Alignment.BottomStart
            1 -> Alignment.BottomCenter
            else -> Alignment.BottomEnd
        }
        else -> Alignment.BottomCenter
    }

    Box(
        modifier = (if (isFloatingSoft) Modifier.fillMaxSize() else Modifier.fillMaxWidth())
            .onSizeChanged { rootSizePx = it }
            .then(if (!state.showSoftKeyboard) Modifier.navigationBarsPadding() else Modifier)
            .padding(
                start = if (state.showSoftKeyboard && !state.softKeyboardFloating) 0.dp else 12.dp,
                end = if (state.showSoftKeyboard && !state.softKeyboardFloating) 0.dp else 12.dp,
                top = if (state.showSoftKeyboard && !state.softKeyboardFloating) 0.dp else 6.dp,
                bottom = if (state.showSoftKeyboard && !state.softKeyboardFloating) 0.dp else 6.dp
            ),
        contentAlignment = boxAlignment
    ) {
        Column(
            modifier = Modifier
                .then(
                    if (isFloatingSoft) {
                        Modifier.offset { IntOffset(floatOffsetX.roundToInt(), floatOffsetY.roundToInt()) }
                    } else {
                        Modifier
                    }
                )
                .onSizeChanged { cardSizePx = it }
                .onGloballyPositioned { coords ->
                    val b = coords.boundsInWindow()
                    onContentBoundsChanged(
                        Rect(
                            b.left.roundToInt(),
                            b.top.roundToInt(),
                            b.right.roundToInt(),
                            b.bottom.roundToInt()
                        )
                    )
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (state.showSoftKeyboard) {
                if (showOverlay) {
                    OverlayPanel(
                        state = state.overlayState,
                        callbacks = overlayCallbacks,
                        isDockedSoftKeyboard = true,
                        lockedDockedHeightDp = lockedDockedHeightDp
                    )
                } else {
                    Box(
                        modifier = Modifier.onSizeChanged { sz ->
                            if (sz.height > 0) measuredSoftHeightPx = sz.height
                        }
                    ) {
                    ImeSoftKeyboard(
                        state = state,
                        candidateActions = candidateActions,
                        softInputActions = softInputActions,
                        layoutPanelActions = layoutPanelActions.copy(
                            onToggleSplit = onToggleSoftSplit,
                            onToggleNumpadSide = onToggleSoftNumpadSide,
                            onAdjustSplitWidth = onAdjustSoftSplitWidth,
                            onToggleFloating = onToggleSoftFloating,
                            onCycleFloatingAlign = onCycleSoftFloatingAlign,
                            onCycleHeight = onCycleSoftHeight,
                            onFloatingDrag = { dx, dy ->
                                val availW = (rootSizePx.width - cardSizePx.width).coerceAtLeast(0).toFloat()
                                val availH = (rootSizePx.height - cardSizePx.height).coerceAtLeast(0).toFloat()
                                val (minX, maxX) = when (state.softKeyboardFloatingAlign) {
                                    0 -> 0f to availW
                                    1 -> (-availW / 2f) to (availW / 2f)
                                    else -> (-availW) to 0f
                                }
                                floatOffsetX = (floatOffsetX + dx).coerceIn(minX, maxX)
                                floatOffsetY = (floatOffsetY + dy).coerceIn(-availH, 0f)
                            },
                            onFloatingDragEnd = onSoftFloatingSettled,
                            onDismiss = onSoftDismiss
                        ),
                        inlineLexiconActions = inlineLexiconActions
                    )
                    }
                }
            } else {
                if (showOverlay) {
                    OverlayPanel(state = state.overlayState, callbacks = overlayCallbacks)
                }
                if (showInlineBar) {
                    if (state.composingRaw.isNotEmpty() || state.candidates.isNotEmpty()) {
                        ComposingCandidateBar(
                            state = state,
                            isFloating = false,
                            onBarDrag = { _, _ -> },
                            onBarDragEnd = {},
                            onToggleChineseMode = onToggleChineseMode,
                            onSelectCandidate = onSelectCandidate,
                            onSetComposingCursor = onSetComposingCursor,
                            onPrevPage = onPrevPage,
                            onNextPage = onNextPage
                        )
                    } else {
                        IdleStatusBarInline(
                            state = state,
                            onToggleChineseMode = onToggleChineseMode,
                            onToggleJapaneseMode = onToggleJapaneseMode,
                            onOpenClipboard = onOpenClipboard,
                            onOpenSymbol = onOpenSymbol,
                            onSwitchIme = onSwitchIme,
                            onTogglePositionMode = onTogglePositionMode,
                            onSummonSoftKeyboard = onSummonSoftKeyboard
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ComposingCandidateBar(
    state: ImeUiState,
    isFloating: Boolean,
    onBarDrag: (Int, Int) -> Unit,
    onBarDragEnd: () -> Unit,
    onToggleChineseMode: () -> Unit,
    onSelectCandidate: (Int) -> Unit,
    onSetComposingCursor: (Int) -> Unit = {},
    onPrevPage: () -> Unit,
    onNextPage: () -> Unit
) {
    val pages = CandidatePaginator.buildPages(state.candidates)
    val safePageIndex = state.pageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
    val pageRange = pages.getOrNull(safePageIndex)
    val pageItems = if (pageRange != null) state.candidates.subList(pageRange.first, pageRange.last + 1) else emptyList()
    val startIdx = pageRange?.first ?: 0
    val isRadicalMode = state.inputLanguage == InputLanguage.CHINESE &&
        state.composingRaw.startsWith("u") &&
        state.composingRaw.length >= 2
    val isVMode = state.inputLanguage == InputLanguage.CHINESE &&
        state.composingRaw.startsWith("v", ignoreCase = true) &&
        state.composingRaw.length >= 2

    var entered by remember { mutableStateOf(!isFloating) }
    LaunchedEffect(isFloating) {
        if (isFloating) entered = true
    }
    val animProgress by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(durationMillis = 80, easing = FastOutSlowInEasing),
        label = "composingEnter"
    )

    val themeSettings by AppPrefs.candidateBarSettings.collectAsState()
    val palette = KeyboardThemePresets.resolve(themeSettings, isSystemInDarkTheme())
    val scale = (themeSettings.hwCandidateBarScalePercent.coerceIn(
        AppPrefs.MIN_HW_BAR_SCALE_PERCENT,
        AppPrefs.MAX_HW_BAR_SCALE_PERCENT
    ) / 100f)

    Surface(
        modifier = Modifier
            .widthIn(min = (220f * scale).dp, max = (620f * scale).coerceAtMost(860f).dp)
            .graphicsLayer {
                alpha = animProgress
                translationY = (1f - animProgress) * 4f
            },
        shape = RoundedCornerShape(palette.keyCornerDp),
        color = palette.panelBg.copy(alpha = 0.97f),
        tonalElevation = 1.dp,
        shadowElevation = 4.dp,
        border = BorderStroke(0.5.dp, palette.borderColor)
    ) {
        Column(
            modifier = Modifier
                .width(IntrinsicSize.Max)
                .padding(horizontal = (8f * scale).dp, vertical = (5f * scale).dp),
            verticalArrangement = Arrangement.spacedBy((3f * scale).dp)
        ) {
            // Row 1: Grip + subtle mode label + sans-serif pinyin + Hint + Right-aligned pagination
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height((22f * scale).dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy((5f * scale).dp)
                ) {
                    if (isFloating) {
                        DragGrip(onDrag = onBarDrag, onDragEnd = onBarDragEnd)
                    }
                    Text(
                        text = state.inputLanguage.shortLabel,
                        fontSize = (10f * scale).sp,
                        fontWeight = FontWeight.Medium,
                        style = TextStyle(
                            platformStyle = PlatformTextStyle(includeFontPadding = false),
                            lineHeight = (11f * scale).sp
                        ),
                        color = palette.subText,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable(onClick = onToggleChineseMode)
                            .padding(horizontal = (3f * scale).dp, vertical = (2f * scale).dp)
                    )
                    if (state.composingRaw.isEmpty() && state.candidates.isNotEmpty()) {
                        val badgeLabel = when (state.candidateStripMode) {
                            CandidateStripMode.DELETE_CORRECTION -> "删后改选"
                            CandidateStripMode.PREDICTION -> "猜词"
                            CandidateStripMode.COMPOSING -> ""
                        }
                        if (badgeLabel.isNotEmpty()) {
                            Text(
                                text = badgeLabel,
                                fontSize = (9f * scale).sp,
                                fontWeight = FontWeight.Bold,
                                style = TextStyle(
                                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                                    lineHeight = (10f * scale).sp
                                ),
                                color = palette.accentText,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(palette.accentBg)
                                    .padding(horizontal = (4f * scale).dp, vertical = 1.dp)
                            )
                        }
                    } else if (isRadicalMode || isVMode) {
                        Text(
                            text = if (isVMode) "v快捷" else "u拆字",
                            fontSize = (9f * scale).sp,
                            fontWeight = FontWeight.Bold,
                            style = TextStyle(
                                platformStyle = PlatformTextStyle(includeFontPadding = false),
                                lineHeight = (10f * scale).sp
                            ),
                            color = palette.accentText,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(palette.accentBg)
                                .padding(horizontal = (4f * scale).dp, vertical = 1.dp)
                        )
                    }

                    val rawDisplay = state.composingDisplay.ifEmpty { state.composingRaw }
                    val effectiveSpScheme = if (state.inputLanguage == InputLanguage.CHINESE) {
                        themeSettings.shuangpinScheme
                    } else {
                        ShuangpinScheme.OFF
                    }
                    val (beforeCursor, afterCursor) = if (
                        state.inputLanguage == InputLanguage.JAPANESE &&
                        state.composingCursor < state.composingRaw.length
                    ) {
                        val c = state.composingCursor.coerceIn(0, state.composingRaw.length)
                        RomajiConverter.convert(state.composingRaw.substring(0, c)).display to
                            RomajiConverter.convert(state.composingRaw.substring(c)).display
                    } else {
                        PinyinEngine.splitDisplayAtCursor(
                            raw = state.composingRaw,
                            displayText = rawDisplay,
                            cursorPos = state.composingCursor,
                            shuangpinScheme = effectiveSpScheme,
                            shuangpinShowRawKeys = themeSettings.shuangpinDisplayRawKeys
                        )
                    }
                    val primaryColor = palette.enterBg
                    val hasInlineCaret = afterCursor.isNotEmpty()
                    val annotatedComposing = buildAnnotatedString {
                        append(beforeCursor)
                        if (hasInlineCaret) {
                            withStyle(SpanStyle(color = primaryColor.copy(alpha = 0.90f), fontWeight = FontWeight.Normal)) {
                                append("|")
                            }
                            append(afterCursor)
                        }
                    }
                    var composingTextLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
                    if (state.preEditCommittedText.isNotEmpty()) {
                        Text(
                            text = state.preEditCommittedText,
                            fontSize = (12f * scale).sp,
                            fontWeight = FontWeight.Medium,
                            style = TextStyle(
                                platformStyle = PlatformTextStyle(includeFontPadding = false),
                                lineHeight = (14f * scale).sp
                            ),
                            maxLines = 1,
                            softWrap = false,
                            color = palette.keyText
                        )
                    }
                    Text(
                        text = annotatedComposing,
                        fontSize = (12f * scale).sp,
                        fontWeight = FontWeight.Normal,
                        style = TextStyle(
                            platformStyle = PlatformTextStyle(includeFontPadding = false),
                            lineHeight = (14f * scale).sp
                        ),
                        maxLines = 1,
                        softWrap = false,
                        color = palette.keyText.copy(alpha = 0.85f),
                        onTextLayout = { composingTextLayout = it },
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .padding(horizontal = 2.dp, vertical = 1.dp)
                            .pointerInput(rawDisplay, beforeCursor.length, hasInlineCaret, state.composingRaw, effectiveSpScheme, themeSettings.shuangpinDisplayRawKeys) {
                                detectTapGestures { pos ->
                                    val layout = composingTextLayout ?: return@detectTapGestures
                                    val tappedOffset = layout.getOffsetForPosition(pos)
                                    val caretIdx = if (hasInlineCaret) beforeCursor.length else -1
                                    val targetRawCursor = SmartInputHelper.mapTappedDisplayOffsetToRawCursor(
                                        rawDisplay = rawDisplay,
                                        caretDisplayOffset = caretIdx,
                                        tappedAnnotatedOffset = tappedOffset,
                                        rawLength = state.composingRaw.length,
                                        rawInput = state.composingRaw,
                                        shuangpinScheme = effectiveSpScheme,
                                        shuangpinShowRawKeys = themeSettings.shuangpinDisplayRawKeys
                                    )
                                    onSetComposingCursor(targetRawCursor)
                                }
                            }
                    )

                    if (state.composingHint.isNotEmpty()) {
                        Text(
                            text = "→ ${state.composingHint}",
                            fontSize = (9.5f * scale).sp,
                            style = TextStyle(
                                platformStyle = PlatformTextStyle(includeFontPadding = false),
                                lineHeight = (11f * scale).sp
                            ),
                            color = palette.subText,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(palette.fnBg)
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                }

                if (pages.size > 1) {
                    val canPrev = safePageIndex > 0
                    val canNext = safePageIndex < pages.lastIndex
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Spacer(modifier = Modifier.width((8f * scale).dp))
                        Box(
                            modifier = Modifier
                                .size(width = (18f * scale).dp, height = (20f * scale).dp)
                                .clip(RoundedCornerShape(4.dp))
                                .clickable(enabled = canPrev, onClick = onPrevPage),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "‹",
                                fontSize = (13f * scale).sp,
                                fontWeight = FontWeight.Normal,
                                style = TextStyle(
                                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                                    lineHeight = (13f * scale).sp
                                ),
                                maxLines = 1,
                                softWrap = false,
                                color = palette.subText.copy(alpha = if (canPrev) 0.95f else 0.25f)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(width = (18f * scale).dp, height = (20f * scale).dp)
                                .clip(RoundedCornerShape(4.dp))
                                .clickable(enabled = canNext, onClick = onNextPage),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "›",
                                fontSize = (13f * scale).sp,
                                fontWeight = FontWeight.Normal,
                                style = TextStyle(
                                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                                    lineHeight = (13f * scale).sp
                                ),
                                maxLines = 1,
                                softWrap = false,
                                color = palette.subText.copy(alpha = if (canNext) 0.95f else 0.25f)
                            )
                        }
                    }
                }
            }

            HorizontalDivider(
                thickness = 0.5.dp,
                color = palette.borderColor
            )

            // Row 2: Candidates 1..8
            if (pageItems.isEmpty()) {
                Box(
                    modifier = Modifier.height((26f * scale).dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(
                        text = "无候选 · Enter 直出原文",
                        fontSize = (11f * scale).sp,
                        style = TextStyle(
                            platformStyle = PlatformTextStyle(includeFontPadding = false),
                            lineHeight = (13f * scale).sp
                        ),
                        maxLines = 1,
                        softWrap = false,
                        color = palette.subText
                    )
                }
            } else {
                Row(
                    modifier = Modifier.height((26f * scale).dp),
                    horizontalArrangement = Arrangement.spacedBy((4f * scale).dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    pageItems.forEachIndexed { localIdx, cand ->
                        val globalIdx = startIdx + localIdx
                        val isSelected = globalIdx == state.selectedCandidateIndex
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (isSelected) palette.accentBg
                                    else Color.Transparent
                                )
                                .clickable { onSelectCandidate(globalIdx) }
                                .padding(horizontal = (6f * scale).dp, vertical = (2.5f * scale).dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy((3f * scale).dp)
                        ) {
                            Text(
                                text = "${localIdx + 1}",
                                fontSize = (10f * scale).sp,
                                fontWeight = FontWeight.Normal,
                                style = TextStyle(
                                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                                    lineHeight = (11f * scale).sp
                                ),
                                maxLines = 1,
                                softWrap = false,
                                color = if (isSelected) palette.accentText.copy(alpha = 0.90f)
                                else palette.subText
                            )
                            Text(
                                text = cand.text,
                                fontSize = (13f * scale).sp,
                                fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                                style = TextStyle(
                                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                                    lineHeight = (15f * scale).sp
                                ),
                                maxLines = 1,
                                softWrap = false,
                                color = if (isSelected) palette.accentText
                                else palette.keyText.copy(alpha = 0.92f)
                            )
                            if (cand.annotation.isNotEmpty()) {
                                Text(
                                    text = cand.annotation,
                                    fontSize = (8.5f * scale).sp,
                                    style = TextStyle(
                                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                                        lineHeight = (10f * scale).sp
                                    ),
                                    maxLines = 1,
                                    softWrap = false,
                                    color = palette.accentText
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun IdleFloatingPill(
    state: ImeUiState,
    isFloating: Boolean,
    onBarDrag: (Int, Int) -> Unit,
    onBarDragEnd: () -> Unit,
    onToggleChineseMode: () -> Unit,
    onToggleJapaneseMode: () -> Unit = {},
    onOpenClipboard: () -> Unit,
    onOpenSymbol: () -> Unit,
    onSwitchIme: () -> Unit,
    onToggleIdleExpanded: () -> Unit,
    onTogglePositionMode: () -> Unit,
    onSummonSoftKeyboard: () -> Unit = {}
) {
    if (!state.idlePillCompact) {
        IdleStatusBarInline(
            state = state,
            onToggleChineseMode = onToggleChineseMode,
            onToggleJapaneseMode = onToggleJapaneseMode,
            onOpenClipboard = onOpenClipboard,
            onOpenSymbol = onOpenSymbol,
            onSwitchIme = onSwitchIme,
            onTogglePositionMode = onTogglePositionMode,
            onSummonSoftKeyboard = onSummonSoftKeyboard
        )
        return
    }

    val dockedRight = state.isIdleDockedRight
    val chevron = when {
        dockedRight && state.isIdleExpanded -> "›"
        dockedRight && !state.isIdleExpanded -> "‹"
        !dockedRight && state.isIdleExpanded -> "‹"
        else -> "›"
    }

    var initialized by remember { mutableStateOf(false) }
    val shakeDp = remember { Animatable(0f) }
    LaunchedEffect(state.inputLanguage) {
        if (!initialized) {
            initialized = true
            return@LaunchedEffect
        }
        shakeDp.snapTo(0f)
        shakeDp.animateTo(
            targetValue = 0f,
            animationSpec = keyframes {
                durationMillis = 200
                -3.2f at 35
                2.8f at 80
                -1.5f at 125
                0.6f at 165
                0f at 200
            }
        )
    }

    val themeSettings by AppPrefs.candidateBarSettings.collectAsState()
    val palette = KeyboardThemePresets.resolve(themeSettings, isSystemInDarkTheme())

    Surface(
        modifier = Modifier
            .height(42.dp)
            .graphicsLayer { translationX = shakeDp.value.dp.toPx() },
        shape = RoundedCornerShape(13.dp),
        color = palette.panelBg.copy(alpha = 0.92f),
        tonalElevation = 3.dp,
        shadowElevation = 5.dp,
        border = BorderStroke(1.dp, palette.borderColor)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            if (dockedRight) {
                ChevronToggle(symbol = chevron, palette = palette, onClick = onToggleIdleExpanded)
                ModePill(
                    language = state.inputLanguage,
                    isCapsLockOn = state.isCapsLockOn,
                    palette = palette,
                    onClick = onToggleChineseMode,
                    enableDrag = isFloating,
                    enableShake = false,
                    onDrag = onBarDrag,
                    onDragEnd = onBarDragEnd
                )
            } else {
                ModePill(
                    language = state.inputLanguage,
                    isCapsLockOn = state.isCapsLockOn,
                    palette = palette,
                    onClick = onToggleChineseMode,
                    enableDrag = isFloating,
                    enableShake = false,
                    onDrag = onBarDrag,
                    onDragEnd = onBarDragEnd
                )
                ChevronToggle(symbol = chevron, palette = palette, onClick = onToggleIdleExpanded)
            }
        }
    }
}

@Composable
fun IdleDrawerContent(
    visible: Boolean,
    state: ImeUiState,
    onOpenClipboard: () -> Unit,
    onOpenSymbol: () -> Unit,
    onTogglePositionMode: () -> Unit,
    onToggleJapaneseMode: () -> Unit = {},
    onSummonSoftKeyboard: () -> Unit = {},
    onSwitchIme: () -> Unit
) {
    val themeSettings by AppPrefs.candidateBarSettings.collectAsState()
    val palette = KeyboardThemePresets.resolve(themeSettings, isSystemInDarkTheme())
    val dockedRight = state.isIdleDockedRight
    Box(
        modifier = Modifier
            .width(com.padkeyext.overlay.FloatingImeBarManager.IDLE_DRAWER_WIDTH_DP.dp)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        contentAlignment = if (dockedRight) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = expandHorizontally(
                expandFrom = if (dockedRight) Alignment.End else Alignment.Start,
                animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing)
            ) + fadeIn(animationSpec = tween(durationMillis = 110)),
            exit = shrinkHorizontally(
                shrinkTowards = if (dockedRight) Alignment.End else Alignment.Start,
                animationSpec = tween(durationMillis = 110, easing = FastOutSlowInEasing)
            ) + fadeOut(animationSpec = tween(durationMillis = 90))
        ) {
            Surface(
                modifier = Modifier.height(42.dp),
                shape = RoundedCornerShape(13.dp),
                color = palette.panelBg.copy(alpha = 0.96f),
                tonalElevation = 4.dp,
                shadowElevation = 5.dp,
                border = BorderStroke(1.dp, palette.borderColor)
            ) {
                Row(
                    modifier = Modifier.padding(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    StripButton(label = "软键盘", palette = palette, onClick = onSummonSoftKeyboard)
                    StripButton(label = "剪贴板", palette = palette, onClick = onOpenClipboard)
                    StripButton(label = "符号", palette = palette, onClick = onOpenSymbol)
                    StripButton(
                        label = if (state.candidatePositionMode == CandidatePositionMode.SMART_FOLLOW) "跟随" else "底栏",
                        palette = palette,
                        onClick = onTogglePositionMode
                    )
                    StripButton(
                        label = if (state.inputLanguage == InputLanguage.JAPANESE) "中" else "日",
                        palette = palette,
                        onClick = onToggleJapaneseMode
                    )
                    StripButton(label = "切输入法", palette = palette, onClick = onSwitchIme)
                }
            }
        }
    }
}

@Composable
private fun IdleStatusBarInline(
    state: ImeUiState,
    onToggleChineseMode: () -> Unit,
    onToggleJapaneseMode: () -> Unit = {},
    onOpenClipboard: () -> Unit,
    onOpenSymbol: () -> Unit,
    onSwitchIme: () -> Unit,
    onTogglePositionMode: () -> Unit,
    onSummonSoftKeyboard: () -> Unit = {}
) {
    val themeSettings by AppPrefs.candidateBarSettings.collectAsState()
    val palette = KeyboardThemePresets.resolve(themeSettings, isSystemInDarkTheme())
    Surface(
        modifier = Modifier.height(42.dp),
        shape = RoundedCornerShape(13.dp),
        color = palette.panelBg.copy(alpha = 0.96f),
        tonalElevation = 4.dp,
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, palette.borderColor)
    ) {
        Row(
            modifier = Modifier.padding(5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            ModePill(
                language = state.inputLanguage,
                isCapsLockOn = state.isCapsLockOn,
                palette = palette,
                onClick = onToggleChineseMode
            )
            StripButton(label = "软键盘", palette = palette, onClick = onSummonSoftKeyboard)
            StripButton(label = "剪贴板 ${state.clipboardHotkeyLabel}", palette = palette, onClick = onOpenClipboard)
            StripButton(label = "符号 ${state.symbolHotkeyLabel}", palette = palette, onClick = onOpenSymbol)
            StripButton(
                label = if (state.candidatePositionMode == CandidatePositionMode.SMART_FOLLOW) "跟随" else "底栏",
                palette = palette,
                onClick = onTogglePositionMode
            )
            StripButton(
                label = if (state.inputLanguage == InputLanguage.JAPANESE) "中" else "日",
                palette = palette,
                onClick = onToggleJapaneseMode
            )
            StripButton(label = "切输入法", palette = palette, onClick = onSwitchIme)
        }
    }
}

@Composable
private fun ChevronToggle(symbol: String, palette: ResolvedKeyboardPalette, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(32.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = symbol,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            color = palette.subText
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun DragGrip(
    onDrag: (Int, Int) -> Unit,
    onDragEnd: () -> Unit
) {
    var lastRawX by remember { mutableFloatStateOf(0f) }
    var lastRawY by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = Modifier
            .size(width = 12.dp, height = 20.dp)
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
                            onDrag(dx, dy)
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        onDragEnd()
                        true
                    }
                    else -> false
                }
            },
        contentAlignment = Alignment.Center
    ) {
        DotDragGripCanvas()
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ModePill(
    language: InputLanguage,
    palette: ResolvedKeyboardPalette,
    onClick: () -> Unit,
    isCapsLockOn: Boolean = false,
    enableDrag: Boolean = false,
    compactHeight: Boolean = false,
    enableShake: Boolean = true,
    onDrag: (Int, Int) -> Unit = { _, _ -> },
    onDragEnd: () -> Unit = {}
) {
    var initialized by remember { mutableStateOf(false) }
    val shakeDp = remember { Animatable(0f) }
    LaunchedEffect(language, enableShake) {
        if (!enableShake) return@LaunchedEffect
        if (!initialized) {
            initialized = true
            return@LaunchedEffect
        }
        shakeDp.snapTo(0f)
        shakeDp.animateTo(
            targetValue = 0f,
            animationSpec = keyframes {
                durationMillis = 180
                -2.2f at 35
                1.8f at 80
                -0.9f at 125
                0f at 180
            }
        )
    }

    val slopPx = with(LocalDensity.current) { 6.dp.toPx() }
    var startRawX by remember { mutableFloatStateOf(0f) }
    var startRawY by remember { mutableFloatStateOf(0f) }
    var lastRawX by remember { mutableFloatStateOf(0f) }
    var lastRawY by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }

    val interactionMod = if (enableDrag) {
        Modifier.pointerInteropFilter { ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startRawX = ev.rawX
                    startRawY = ev.rawY
                    lastRawX = ev.rawX
                    lastRawY = ev.rawY
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && hypot(ev.rawX - startRawX, ev.rawY - startRawY) > slopPx) {
                        dragging = true
                    }
                    if (dragging) {
                        val dx = (ev.rawX - lastRawX).toInt()
                        val dy = (ev.rawY - lastRawY).toInt()
                        if (dx != 0 || dy != 0) {
                            lastRawX += dx
                            lastRawY += dy
                            onDrag(dx, dy)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) onDragEnd() else onClick()
                    dragging = false
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (dragging) onDragEnd()
                    dragging = false
                    true
                }
                else -> false
            }
        }
    } else {
        Modifier.clickable(onClick = onClick)
    }

    val pillWidth = if (compactHeight) 26.dp else 36.dp
    val pillHeight = if (compactHeight) 22.dp else 32.dp
    val pillCorner = if (compactHeight) 6.dp else 8.dp
    val pillFont = if (compactHeight) 10.5.sp else 13.sp

    val showEnglishCaps = language == InputLanguage.ENGLISH && isCapsLockOn
    val pillBg = when {
        showEnglishCaps -> palette.accentBg
        language == InputLanguage.CHINESE -> palette.enterBg
        language == InputLanguage.JAPANESE -> palette.accentBg
        else -> palette.fnBg
    }
    val pillFg = when {
        showEnglishCaps -> palette.accentText
        language == InputLanguage.CHINESE -> palette.enterText
        language == InputLanguage.JAPANESE -> palette.accentText
        else -> palette.fnText
    }
    val pillText = if (showEnglishCaps) "AA" else language.shortLabel

    Box(
        modifier = Modifier
            .graphicsLayer { translationX = shakeDp.value.dp.toPx() }
            .size(width = pillWidth, height = pillHeight)
            .clip(RoundedCornerShape(pillCorner))
            .background(pillBg)
            .then(interactionMod),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = pillText,
            fontSize = pillFont,
            fontWeight = FontWeight.Bold,
            style = TextStyle(
                platformStyle = PlatformTextStyle(includeFontPadding = false),
                lineHeight = pillFont
            ),
            maxLines = 1,
            softWrap = false,
            color = pillFg
        )
    }
}

@Composable
private fun StripButton(label: String, palette: ResolvedKeyboardPalette, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(32.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(palette.accentBg)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            color = palette.accentText,
            maxLines = 1,
            softWrap = false
        )
    }
}
