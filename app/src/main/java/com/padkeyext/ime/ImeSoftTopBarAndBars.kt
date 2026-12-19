package com.padkeyext.ime

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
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
import com.padkeyext.data.pinyin.ImeCandidate
import com.padkeyext.data.pinyin.ShuangpinScheme
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.InputLanguage
import com.padkeyext.data.prefs.SoftKeyboardSettingsSlice
import com.padkeyext.data.prefs.SoftToolbarItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

@Composable
internal fun InlineLexiconEditorBar(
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

        val isMultilineBody = field == InlineLexiconField.BODY && (value.contains('\n') || value.length > 24)
        Row(
            modifier = modifier
                .then(
                    if (isMultilineBody) Modifier.heightIn(min = 44.dp, max = 96.dp)
                    else Modifier.height(34.dp)
                )
                .clip(shape)
                .background(if (active) palette.accentBg else palette.keyBg)
                .border(
                    width = if (active) 1.5.dp else 0.7.dp,
                    color = if (active) palette.enterBg else palette.borderColor,
                    shape = shape
                )
                .clickable { onSelectField(field, null) }
                .padding(horizontal = 7.dp, vertical = if (isMultilineBody) 4.dp else 0.dp),
            verticalAlignment = if (isMultilineBody) Alignment.Top else Alignment.CenterVertically,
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
                    .then(
                        if (isMultilineBody) Modifier.verticalScroll(fieldScroll)
                        else Modifier.horizontalScroll(fieldScroll)
                    )
            ) {
                Text(
                    text = displayAnnotated,
                    fontSize = 12.sp,
                    maxLines = if (isMultilineBody) 6 else 1,
                    softWrap = isMultilineBody,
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
internal fun ChemQuickOpsStrip(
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
internal fun VModeQuickStrip(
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
internal fun SoftBottomChinBar(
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
internal fun BottomCursorTouchStrip(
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
internal fun SoftTopBar(
    state: ImeUiState,
    settings: SoftKeyboardSettingsSlice,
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
    isGlidingCursor: Boolean,
    isSelecting2D: Boolean,
    isSelecting2DDelete: Boolean = false,
    swipeDeleteSteps: Int,
    statusBanner: String,
    splitHalfPercent: Int,
    candidateActions: ImeCandidateActions,
    softInputActions: ImeSoftInputActions,
    layoutPanelActions: ImeLayoutAndPanelActions,
    topBarLocalActions: SoftTopBarLocalActions
) {
    // Wave A2 aliases: body below is byte-identical to the previous lambda-parameter version.
    val onToggleCandidateGrid = topBarLocalActions.onToggleCandidateGrid; val onToggleT9 = softInputActions.onToggleT9
    val onSelectCandidate = candidateActions.onSelectCandidate; val onDismissSuggestions = candidateActions.onDismissSuggestions
    val onSetComposingCursor = softInputActions.onSetComposingCursor; val onForgetCandidate = candidateActions.onForgetCandidate
    val onPinCandidateTop = candidateActions.onPinCandidateTop; val onDemoteSymbolCandidate = candidateActions.onDemoteSymbolCandidate
    val onBlockSymbolCandidate = candidateActions.onBlockSymbolCandidate; val onEditSymbolCandidate = candidateActions.onEditSymbolCandidate
    val onPrevPage = candidateActions.onPrevPage; val onNextPage = candidateActions.onNextPage
    val onUndo = softInputActions.onUndo; val onUndoClipboardPaste = softInputActions.onUndoClipboardPaste
    val onQuickSelectionAction = topBarLocalActions.onQuickSelectionAction; val onCommitRecentClip = softInputActions.onCommitRecentClip
    val onDismissRecentClip = softInputActions.onDismissRecentClip; val onToggleSplit = layoutPanelActions.onToggleSplit
    val onToggleNumpadSide = layoutPanelActions.onToggleNumpadSide; val onAdjustSplitWidth = layoutPanelActions.onAdjustSplitWidth
    val onToggleEditPanel = topBarLocalActions.onToggleEditPanel; val onToggleFloating = layoutPanelActions.onToggleFloating
    val onCycleFloatingAlign = layoutPanelActions.onCycleFloatingAlign; val onCycleHeight = layoutPanelActions.onCycleHeight
    val onFloatingDrag = layoutPanelActions.onFloatingDrag; val onFloatingDragEnd = layoutPanelActions.onFloatingDragEnd
    val onOpenClipboard = layoutPanelActions.onOpenClipboard; val onOpenEmoji = layoutPanelActions.onOpenEmoji
    val onSwitchIme = layoutPanelActions.onSwitchIme; val onDismiss = layoutPanelActions.onDismiss
    // Dedicated phone composing bar: fixed 38dp height (ZERO input-box jumping!),
    // with pinyin floating in a sleek Popup tab directly above the top-left of the candidate strip (图一 style)!
    // Keep visible during cursor glide so user can watch the `|` caret move inside the pinyin!
    if (isCompactPhone && (swipeDeleteSteps == 0 || hideInlinePinyin) && !isSelecting2D &&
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
            val effectiveSpScheme = if (state.inputLanguage == InputLanguage.CHINESE) {
                settings.shuangpinScheme
            } else {
                ShuangpinScheme.OFF
            }
            val caretOffset = SmartInputHelper.mapRawCursorToDisplayIndex(
                display = rawDisplay,
                rawCursor = state.composingCursor,
                rawInput = state.composingRaw,
                shuangpinScheme = effectiveSpScheme,
                shuangpinShowRawKeys = settings.shuangpinDisplayRawKeys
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
        if (swipeDeleteSteps > 0 && !(hideInlinePinyin && state.composingRaw.isNotEmpty())) {
            if (state.composingRaw.isNotEmpty()) {
                val rawDisplay = state.composingDisplay.ifEmpty { state.composingRaw }
                val effectiveSpScheme = if (state.inputLanguage == InputLanguage.CHINESE) {
                    settings.shuangpinScheme
                } else {
                    ShuangpinScheme.OFF
                }
                val caretOffset = SmartInputHelper.mapRawCursorToDisplayIndex(
                    display = rawDisplay,
                    rawCursor = state.composingCursor,
                    rawInput = state.composingRaw,
                    shuangpinScheme = effectiveSpScheme,
                    shuangpinShowRawKeys = settings.shuangpinDisplayRawKeys
                ).coerceIn(0, rawDisplay.length)
                val delCount = state.composingSwipeDeleteCount.coerceIn(0, state.composingCursor)
                val delStartDisp = if (delCount > 0) {
                    SmartInputHelper.mapRawCursorToDisplayIndex(
                        display = rawDisplay,
                        rawCursor = (state.composingCursor - delCount).coerceAtLeast(0),
                        rawInput = state.composingRaw,
                        shuangpinScheme = effectiveSpScheme,
                        shuangpinShowRawKeys = settings.shuangpinDisplayRawKeys
                    ).coerceIn(0, caretOffset)
                } else -1
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.dangerBg.copy(alpha = 0.55f))
                        .border(1.dp, palette.dangerText.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    BlinkingComposingText(
                        rawDisplay = rawDisplay,
                        composingRawLength = state.composingRaw.length,
                        caretOffset = caretOffset,
                        fontSize = 16.sp,
                        letterSpacing = 0.6.sp,
                        textColor = palette.accentText,
                        caretColor = palette.enterBg,
                        deleteHighlightStartDisplay = delStartDisp,
                        deleteHighlightEndDisplay = if (delCount > 0) caretOffset else -1,
                        dangerBg = palette.dangerBg,
                        dangerText = palette.dangerText,
                        onSetComposingCursor = {}
                    )
                    Text(
                        text = if (delCount > 0) "松手删 ${delCount} 字 · 右滑微调" else "已取消（右滑）",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.dangerText,
                        maxLines = 1,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
            } else {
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

            val showMicroTrackpad = isSplit && settings.effectiveEnableCandidateTrackpad(isLandscape) && allCandidates.isNotEmpty()
            val maxAllowedW = ((screenWidthDp * splitHalfPercent / 100f) - 24f).coerceAtLeast(AppPrefs.MIN_CANDIDATE_TRACKPAD_WIDTH_DP.toFloat())
            val trackpadWidthDp = settings.effectiveCandidateTrackpadWidthDp(isLandscape)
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

            if (showMicroTrackpad && settings.effectiveCandidateTrackpadOnLeft(isLandscape)) {
                microTrackpadSlot()
            }

            // Isolated blinking pinyin pill (hidden when dedicated pinned pinyin row is active!)
            if (!hideInlinePinyin) {
            var tabletPinyinTappedEditing by remember(state.composingRaw.isEmpty()) { mutableStateOf(false) }
            val isEditingTabletPinyin = tabletPinyinTappedEditing || isGlidingCursor || state.composingCursor < state.composingRaw.length
            val rawDisplay = state.composingDisplay.ifEmpty { state.composingRaw }
            val effectiveSpScheme = if (state.inputLanguage == InputLanguage.CHINESE) {
                settings.shuangpinScheme
            } else {
                ShuangpinScheme.OFF
            }
            val caretOffset = SmartInputHelper.mapRawCursorToDisplayIndex(
                display = rawDisplay,
                rawCursor = state.composingCursor,
                rawInput = state.composingRaw,
                shuangpinScheme = effectiveSpScheme,
                shuangpinShowRawKeys = settings.shuangpinDisplayRawKeys
            ).coerceIn(0, rawDisplay.length)
            Row(
                verticalAlignment = Alignment.CenterVertically,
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
                        vertical = 5.dp
                    )
            ) {
                if (state.preEditCommittedText.isNotEmpty()) {
                    Text(
                        text = state.preEditCommittedText,
                        fontSize = if (isEditingTabletPinyin) 17.5.sp else 13.sp,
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
                    fontSize = if (isEditingTabletPinyin) 17.5.sp else 13.sp,
                    textColor = palette.accentText,
                    caretColor = palette.enterBg,
                    composingRaw = state.composingRaw,
                    shuangpinScheme = effectiveSpScheme,
                    shuangpinShowRawKeys = settings.shuangpinDisplayRawKeys,
                    onSetComposingCursor = { pos ->
                        tabletPinyinTappedEditing = true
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

            if (showMicroTrackpad && !settings.effectiveCandidateTrackpadOnLeft(isLandscape)) {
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
            // Clean bare post-delete correction / next-word prediction candidates
            // Always keep Undo pills visible on the left so post-delete correction NEVER hides Undo!
            if (state.canUndoSoftDelete) {
                SoftToolbarPill("↶ 撤销", palette, accent = true, compact = isCompactPhone, onClick = onUndo)
            }
            if (state.canUndoClipboardPaste) {
                SoftToolbarPill("↶ 撤回输出", palette, accent = true, compact = isCompactPhone, onClick = onUndoClipboardPaste)
            }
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
                if (state.canUndoClipboardPaste) {
                    SoftToolbarPill("↶ 撤回输出", palette, accent = true, onClick = onUndoClipboardPaste)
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
                // Split both sides: fixed left buttons stay anchored on left; transient undo/clip pills appear in center gap!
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
                    leftItems.forEach { renderToolbarItem(it) }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    leadBadges()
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
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    rightItems.forEach { renderToolbarItem(it) }
                }
            } else {
                // Place transient undo/clip pills on the opposite (empty) side of toolbar alignment
                // so fixed toolbar buttons NEVER shift position and cause mistaps:
                // - Right-aligned (1): leadBadges stay on the empty LEFT side.
                // - Left-aligned (0) / Centered (3): fixed buttons stay anchored on the left; leadBadges appear on the empty RIGHT side.
                val badgesOnRight = settings.softToolbarAlign != 1
                if (!badgesOnRight) {
                    leadBadges()
                }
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
                if (badgesOnRight) {
                    leadBadges()
                }
            }

            if (!showBottomChin) {
                SoftToolbarPill("切换", palette, compact = isCompactPhone, onClick = onSwitchIme)
            }
            SoftToolbarPill("收起", palette, compact = isCompactPhone, onClick = onDismiss)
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
internal fun SoftTextEditPanel(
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
