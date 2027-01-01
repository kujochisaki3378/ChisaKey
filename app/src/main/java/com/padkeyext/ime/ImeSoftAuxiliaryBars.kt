package com.padkeyext.ime

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.padkeyext.data.prefs.AppPrefs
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
    val customGroups by com.padkeyext.AppContainer.current.customLexiconStore.customVGroups.collectAsState()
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
    val actionKeyHeight = ((contentHeight - rowGap * 3) / 4f).coerceIn(32.dp, 56.dp)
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
                SoftKeyCap("复制", actionKeyHeight, 1f, palette, SoftKeyKind.CHAR, onTap = { onEditAction(SoftEditAction.COPY) })
                SoftKeyCap("剪切", actionKeyHeight, 1f, palette, SoftKeyKind.CHAR, onTap = { onEditAction(SoftEditAction.CUT) })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                SoftKeyCap("粘贴", actionKeyHeight, 1f, palette, SoftKeyKind.CHAR, onTap = { onEditAction(SoftEditAction.PASTE) })
                SoftKeyCap("↶ 撤销", actionKeyHeight, 1f, palette, SoftKeyKind.FN, onTap = { onEditAction(SoftEditAction.UNDO) })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                SoftKeyCap("简⇄繁", actionKeyHeight, 1f, palette, SoftKeyKind.FN, onTap = { onEditAction(SoftEditAction.TOGGLE_SCRIPT) })
                SoftKeyCap("Aa", actionKeyHeight, 1f, palette, SoftKeyKind.FN, onTap = { onEditAction(SoftEditAction.CYCLE_CASE) })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                SoftKeyCap("⌫ 删除", actionKeyHeight, 1f, palette, SoftKeyKind.FN, repeatOnHold = true, onTap = onBackspace)
                SoftKeyCap("完成", actionKeyHeight, 1f, palette, SoftKeyKind.ENTER, onTap = onClose)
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
