package com.padkeyext.ime

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun SplitT9LeftHalf(
    config: T9LayoutConfig,
    composingRaw: String,
    syllableOptions: List<String>,
    lockedSyllables: List<String> = emptyList(),
    spaceIsSelectRole: Boolean = false,
    softInputActions: ImeSoftInputActions,
    layoutPanelActions: ImeLayoutAndPanelActions,
    gestureActions: SoftAbcGestureActions
) {
    // Wave A2 aliases (no behavior change).
    val palette = config.palette
    val keyHeight = config.keyHeight
    val keyGap = config.keyGap
    val rowGap = config.rowGap
    val enableFlick = config.enableFlick
    val enableLongPress = config.enableLongPress
    val customFlickMap = config.customFlickMap
    val langLabel = config.langLabel
    val onSubSymbol = gestureActions.onSubSymbol
    val onEnterVMode = gestureActions.onEnterVMode
    val onTo123 = gestureActions.onTo123
    val onSpaceLongPress = gestureActions.onSpaceLongPress
    val onSpacePressedChanged = gestureActions.onSpacePressedChanged
    val onLangLongPress = gestureActions.onLangLongPress
    val onLongPressStateChange = gestureActions.onLongPressStateChange
    val onT9Digit = softInputActions.onT9Digit
    val onT9SelectSyllable = softInputActions.onT9SelectSyllable
    val onText = softInputActions.onText
    val onSpace = softInputActions.onSpace
    val onOpenSymbol = layoutPanelActions.onOpenSymbol
    val onToggleChineseMode = layoutPanelActions.onToggleChineseMode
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
internal fun SplitT9RightHalf(
    config: T9LayoutConfig,
    composingRaw: String,
    spaceIsSelectRole: Boolean = false,
    softInputActions: ImeSoftInputActions,
    layoutPanelActions: ImeLayoutAndPanelActions,
    gestureActions: SoftAbcGestureActions
) {
    // Wave A2 aliases (no behavior change).
    val palette = config.palette
    val punct = config.punct
    val keyHeight = config.keyHeight
    val keyGap = config.keyGap
    val rowGap = config.rowGap
    val enableFlick = config.enableFlick
    val enableLongPress = config.enableLongPress
    val customFlickMap = config.customFlickMap
    val langLabel = config.langLabel
    val enterLabel = config.enterLabel
    val onSubSymbol = gestureActions.onSubSymbol
    val onBackspaceActiveChange = gestureActions.onBackspaceActiveChange
    val onTo123 = gestureActions.onTo123
    val onSpaceLongPress = gestureActions.onSpaceLongPress
    val onSpacePressedChanged = gestureActions.onSpacePressedChanged
    val onLangLongPress = gestureActions.onLangLongPress
    val onLongPressStateChange = gestureActions.onLongPressStateChange
    val onT9Digit = softInputActions.onT9Digit
    val onT9Clear = softInputActions.onT9Clear
    val onText = softInputActions.onText
    val onBackspace = softInputActions.onBackspace
    val onBackspaceSwipeSteps = softInputActions.onBackspaceSwipePreview
    val onBackspaceSwipeCommit = softInputActions.onBackspaceSwipeCommit
    val onSpace = softInputActions.onSpace
    val onEnter = softInputActions.onEnter
    val onToggleChineseMode = layoutPanelActions.onToggleChineseMode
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
internal fun Split123NumpadHalf(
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
internal fun Split123PunctHalf(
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
