package com.padkeyext.ime

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.padkeyext.data.input.SmartInputHelper
import com.padkeyext.data.pinyin.ShuangpinScheme
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.InputLanguage
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

internal enum class SoftShiftMode { OFF, SINGLE, LOCKED }

internal val LocalSoftHapticEnabled = compositionLocalOf { true }

internal val LocalSoftKeyPopupEnabled = compositionLocalOf { true }

internal val LocalSoftSpaceGraphic = compositionLocalOf { true }

internal val LocalSoftShiftHeld = compositionLocalOf { false }

internal val LocalSoftSelecting2D = compositionLocalOf { false }

internal val LocalSoftComposingActiveProvider = staticCompositionLocalOf<() -> Boolean> { { false } }

internal val LocalSoftLongPressDelayMs = compositionLocalOf { AppPrefs.DEFAULT_SOFT_LONG_PRESS_DELAY_MS.toLong() }

/**
 * Runtime-configurable soft-key long-press delay (PadKeySettings.softLongPressDelayMs, default 320 ms).
 * Sourced from [LocalSoftLongPressDelayMs] (provided once at keyboard root from the narrow
 * `SoftKeyboardSettingsSlice`) so individual keys never subscribe to the full `AppPrefs.settings`.
 */
@Composable
internal fun rememberSoftLongPressDelayMs(): Long = LocalSoftLongPressDelayMs.current

internal typealias SoftKbPalette = ResolvedKeyboardPalette

@Immutable
internal data class SoftPunctPack(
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

private val CN_PUNCT_PACK = SoftPunctPack(
    comma = "，", commaSub = "、", period = "。", periodSub = "…",
    abcR2 = listOf("~", "！", "@", "#", "%", "“", "”", "*", "？"),
    abcR3 = listOf("（", "）", "-", "_", "：", "；", "、"),
    p1 = listOf("！", "？", "：", "；", "、"),
    p2 = listOf("（", "）", "“", "”", "《", "》"),
    p3 = listOf("～", "@", "#", "￥", "%", "……")
)

private val EN_PUNCT_PACK = SoftPunctPack(
    comma = ",", commaSub = ";", period = ".", periodSub = "...",
    abcR2 = listOf("~", "!", "@", "#", "%", "'", "\"", "*", "?"),
    abcR3 = listOf("(", ")", "-", "_", ":", ";", "/"),
    p1 = listOf("!", "?", ":", ";", "/"),
    p2 = listOf("(", ")", "'", "\"", "<", ">"),
    p3 = listOf("~", "@", "#", "$", "%", "&")
)

private val JP_PUNCT_PACK = SoftPunctPack(
    comma = "、", commaSub = "，", period = "。", periodSub = "…",
    abcR2 = listOf("〜", "！", "@", "#", "%", "「", "」", "*", "？"),
    abcR3 = listOf("（", "）", "ー", "_", "：", "；", "・"),
    p1 = listOf("！", "？", "：", "；", "・"),
    p2 = listOf("（", "）", "「", "」", "『", "』"),
    p3 = listOf("〜", "@", "#", "¥", "%", "…")
)

internal fun punctPackFor(lang: InputLanguage): SoftPunctPack = when (lang) {
    InputLanguage.CHINESE -> CN_PUNCT_PACK
    InputLanguage.ENGLISH -> EN_PUNCT_PACK
    InputLanguage.JAPANESE -> JP_PUNCT_PACK
}

internal enum class SoftKeyKind { CHAR, FN, ENTER }

@Composable
internal fun BlinkingComposingText(
    rawDisplay: String,
    composingRawLength: Int,
    caretOffset: Int,
    fontSize: TextUnit,
    textColor: Color,
    caretColor: Color,
    onSetComposingCursor: (Int) -> Unit,
    modifier: Modifier = Modifier,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    touchPadHorizontal: Dp = 0.dp,
    deleteHighlightStartDisplay: Int = -1,
    deleteHighlightEndDisplay: Int = -1,
    dangerBg: Color = Color.Unspecified,
    dangerText: Color = Color.Unspecified,
    composingRaw: String = "",
    shuangpinScheme: ShuangpinScheme = ShuangpinScheme.OFF,
    shuangpinShowRawKeys: Boolean = false,
    isJapanese: Boolean = false
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val padHPx = with(density) { touchPadHorizontal.toPx() }
    var caretVisible by remember { mutableStateOf(true) }
    LaunchedEffect(rawDisplay, caretOffset) {
        caretVisible = true
        while (true) {
            delay(520L)
            caretVisible = !caretVisible
        }
    }
    var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val hasDelHighlight = deleteHighlightStartDisplay in 0 until deleteHighlightEndDisplay &&
        deleteHighlightEndDisplay <= rawDisplay.length
    val annotated = buildAnnotatedString {
        if (hasDelHighlight && deleteHighlightEndDisplay <= caretOffset) {
            append(rawDisplay.substring(0, deleteHighlightStartDisplay))
            withStyle(
                SpanStyle(
                    background = dangerBg,
                    color = dangerText,
                    textDecoration = TextDecoration.LineThrough,
                    fontWeight = FontWeight.Bold
                )
            ) {
                append(rawDisplay.substring(deleteHighlightStartDisplay, deleteHighlightEndDisplay))
            }
            append(rawDisplay.substring(deleteHighlightEndDisplay, caretOffset))
        } else {
            append(rawDisplay.substring(0, caretOffset))
        }
        withStyle(
            SpanStyle(
                color = if (caretVisible) caretColor else Color.Transparent,
                fontWeight = FontWeight.ExtraBold
            )
        ) { append("|") }
        append(rawDisplay.substring(caretOffset))
    }
    Box(
        modifier = modifier
            .pointerInput(rawDisplay, caretOffset, composingRawLength, padHPx, composingRaw, shuangpinScheme, shuangpinShowRawKeys, isJapanese) {
                detectTapGestures { pos ->
                    val layout = textLayout ?: return@detectTapGestures
                    val adjX = (pos.x - padHPx).coerceIn(0f, layout.size.width.toFloat())
                    val midY = layout.size.height / 2f
                    val tappedOffset = layout.getOffsetForPosition(androidx.compose.ui.geometry.Offset(adjX, midY))
                    val targetRawCursor = SmartInputHelper.mapTappedDisplayOffsetToRawCursor(
                        rawDisplay = rawDisplay,
                        caretDisplayOffset = caretOffset,
                        tappedAnnotatedOffset = tappedOffset,
                        rawLength = composingRawLength,
                        rawInput = composingRaw,
                        shuangpinScheme = shuangpinScheme,
                        shuangpinShowRawKeys = shuangpinShowRawKeys,
                        isJapanese = isJapanese
                    )
                    SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                    onSetComposingCursor(targetRawCursor)
                }
            }
            .padding(horizontal = touchPadHorizontal),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(
            text = annotated,
            fontSize = fontSize,
            letterSpacing = letterSpacing,
            fontWeight = FontWeight.SemiBold,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
            onTextLayout = { textLayout = it }
        )
    }
}

@Composable
internal fun SoftToolbarPill(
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

internal fun resolveSoftSub(keyId: String, defaultSub: String, customFlickMap: Map<String, String>): String {
    return if (customFlickMap.containsKey(keyId)) customFlickMap[keyId].orEmpty() else defaultSub
}

internal fun formatSubLabelDisplay(output: String): String {
    if (output.length <= 3) return output
    return output.take(3)
}

/**
 * Pure visual letter keycap driven by the zero-gap unified multi-touch hit-target container.
 */
@Composable
internal fun RowScope.SoftVisualLetterKeyCap(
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
internal fun RowScope.SoftKeyCap(
    label: String,
    height: Dp,
    weight: Float,
    palette: SoftKbPalette,
    kind: SoftKeyKind = SoftKeyKind.CHAR,
    subTop: String = "",
    subBottom: String = "",
    isSpaceKey: Boolean = false,
    enableFlickUp: Boolean = false,
    // 0L = follow the runtime PadKeySettings.softLongPressDelayMs; >0L = explicit per-key override.
    longPressMs: Long = 0L,
    fixedWidth: Dp? = null,
    repeatOnHold: Boolean = false,
    onTap: () -> Unit,
    onTapWithCoords: ((Float, Float, Int, Int) -> Unit)? = null,
    onLongPress: (() -> Unit)? = null,
    onFlickUp: (() -> Unit)? = null,
    onLongPressStateChange: ((Boolean) -> Unit)? = null,
    onPressedChanged: ((Boolean) -> Unit)? = null,
    onPositioned: ((LayoutCoordinates) -> Unit)? = null,
    popupPickerSub: String? = null,
    popupPickerUpper: String? = null,
    popupPickerNearRight: Boolean = false,
    onPopupPickerCommit: ((Boolean) -> Unit)? = null
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val hapticEnabled by rememberUpdatedState(LocalSoftHapticEnabled.current)
    val popupEnabled = LocalSoftKeyPopupEnabled.current
    val softLongPressDelayMs = rememberSoftLongPressDelayMs()
    val effectiveLongPressMs = if (longPressMs > 0L) longPressMs else softLongPressDelayMs
    var pressed by remember { mutableStateOf(false) }
    var pickerVisible by remember { mutableStateOf(false) }
    var pickerSelectUpper by remember { mutableStateOf(false) }

    val latestOnTap by rememberUpdatedState(onTap)
    val latestOnTapWithCoords by rememberUpdatedState(onTapWithCoords)
    val latestOnLongPress by rememberUpdatedState(onLongPress)
    val latestOnFlickUp by rememberUpdatedState(onFlickUp)
    val latestLongState by rememberUpdatedState(onLongPressStateChange)
    val latestPressedChanged by rememberUpdatedState(onPressedChanged)
    val latestEnableFlick by rememberUpdatedState(enableFlickUp)
    val latestLongPressMs by rememberUpdatedState(effectiveLongPressMs)
    val latestRepeatOnHold by rememberUpdatedState(repeatOnHold)
    val latestPickerSub by rememberUpdatedState(popupPickerSub)
    val latestPickerNearRight by rememberUpdatedState(popupPickerNearRight)
    val latestOnPickerCommit by rememberUpdatedState(onPopupPickerCommit)

    val flickUpPx = with(density) { 26.dp.toPx() }
    val pickerDragPx = with(density) { 20.dp.toPx() }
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
                        } else if (!latestPickerSub.isNullOrEmpty() && latestOnPickerCommit != null) {
                            scope.launch {
                                delay(latestLongPressMs)
                                if (pressed && !altFired) {
                                    altFired = true
                                    pickerSelectUpper = false
                                    pickerVisible = true
                                    latestLongState?.invoke(true)
                                    SoftHapticFeedback.perform(view, SoftHapticKind.LONG_PRESS_OR_FLICK)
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
                            if (pickerVisible && ch.pressed) {
                                val nextSel = resolveLongPressPickerSelection(
                                    downX = downX,
                                    currentX = ch.position.x,
                                    thresholdPx = pickerDragPx,
                                    nearRightEdge = latestPickerNearRight
                                )
                                if (nextSel != pickerSelectUpper) {
                                    pickerSelectUpper = nextSel
                                    SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                }
                                ch.consume()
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
                        val wasPicker = pickerVisible
                        val committedUpper = pickerSelectUpper
                        pickerVisible = false
                        pickerSelectUpper = false
                        pressed = false
                        latestPressedChanged?.invoke(false)
                        if (wasPicker) {
                            latestLongState?.invoke(false)
                            if (!cancelled) {
                                latestOnPickerCommit?.invoke(committedUpper)
                            }
                        } else if (altFired) {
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
        if (pickerVisible && !popupPickerSub.isNullOrEmpty() && !popupPickerUpper.isNullOrEmpty()) {
            SoftLetterLongPressPickerPopup(
                subLabel = formatSubLabelDisplay(popupPickerSub),
                upperLabel = popupPickerUpper,
                selectUppercase = pickerSelectUpper,
                nearRightEdge = popupPickerNearRight,
                palette = palette,
                offset = IntOffset(0, popupOffsetYPx),
                alignment = Alignment.TopCenter
            )
        } else if (pressed && popupEnabled && kind == SoftKeyKind.CHAR && label.length <= 2) {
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
internal fun RowScope.SoftBackspaceKey(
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
    val composingActiveProvider by rememberUpdatedState(LocalSoftComposingActiveProvider.current)
    val softLongPressDelayMs = rememberSoftLongPressDelayMs()
    val latestRepeatStartDelayMs by rememberUpdatedState(softLongPressDelayMs)
    var pressed by remember { mutableStateOf(false) }

    val latestOnBackspace by rememberUpdatedState(onBackspace)
    val latestOnActiveChange by rememberUpdatedState(onActiveChange)
    val latestOnSwipeSteps by rememberUpdatedState(onSwipeSteps)
    val latestOnSwipeCommit by rememberUpdatedState(onSwipeCommit)

    val swipeSlopPx = with(density) { 16.dp.toPx() }
    val swipeStepPx = with(density) { 18.dp.toPx() }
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
                        val startedWhileComposing = composingActiveProvider()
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
                            // Backspace auto-repeat starts after the user-configured long-press delay
                            // (replaces the old hardcoded 350 ms hold).
                            delay(latestRepeatStartDelayMs)
                            if (!swipingDelete && pressed && !shiftHeld && !selecting2D) {
                                repeatFired = true
                                var ticks = 0
                                while (pressed && !swipingDelete && !shiftHeld && !selecting2D) {
                                    if (startedWhileComposing && !composingActiveProvider()) {
                                        // Pinyin cleared during this hold: pause until finger lifts
                                        break
                                    }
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
                                if (ch.isConsumed || selecting2D || (startedWithShift && shiftHeld && (abs(ch.position.x - downX) > 6f || abs(ch.position.y - downY) > 6f))) {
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

                        if (consumedByShiftSelect || (startedWithShift && shiftHeld)) {
                            // Parent Shift+2D selection handler already finalized & deleted the selection (or aborted empty)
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
