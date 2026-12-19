package com.padkeyext.ime

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import com.padkeyext.data.pinyin.T9PinyinEngine
import com.padkeyext.data.prefs.ChineseKeyLayout

@Composable
internal fun SplitCompactAlphaLeftHalf(
    config: CompactAlphaLayoutConfig,
    rowGap: Dp = 6.dp,
    composingRaw: String = "",
    spaceIsSelectRole: Boolean = false,
    softInputActions: ImeSoftInputActions,
    layoutPanelActions: ImeLayoutAndPanelActions,
    gestureActions: SoftAbcGestureActions
) {
    // Wave A2 aliases (no behavior change).
    val layout = config.layout
    val palette = config.palette
    val punct = config.punct
    val shiftMode = config.shiftMode
    val keyHeight = config.keyHeight
    val keyGap = config.keyGap
    val showNumberRow = config.showNumberRow
    val showLeftSymbolRail = config.showLeftSymbolRail
    val enableFlick = config.enableFlick
    val enableLongPress = config.enableLongPress
    val customFlickMap = config.customFlickMap
    val onKeyTap = softInputActions.onChar
    val onShiftTap = gestureActions.onShiftTap
    val onShiftLongPress = gestureActions.onShiftLongPress
    val onShiftPressedChanged = gestureActions.onShiftPressedChanged
    val onSubSymbol = gestureActions.onSubSymbol
    val onEnterVMode = gestureActions.onEnterVMode
    val onTo123 = gestureActions.onTo123
    val onSpaceLongPress = gestureActions.onSpaceLongPress
    val onSpacePressedChanged = gestureActions.onSpacePressedChanged
    val onLongPressStateChange = gestureActions.onLongPressStateChange
    val onText = softInputActions.onText
    val onPairSymbol = softInputActions.onPairSymbol
    val onSpace = softInputActions.onSpace
    val onOpenSymbol = layoutPanelActions.onOpenSymbol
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
internal fun SplitCompactAlphaRightHalf(
    config: CompactAlphaLayoutConfig,
    spaceIsSelectRole: Boolean = false,
    softInputActions: ImeSoftInputActions,
    layoutPanelActions: ImeLayoutAndPanelActions,
    gestureActions: SoftAbcGestureActions
) {
    // Wave A2 aliases (no behavior change).
    val layout = config.layout
    val palette = config.palette
    val punct = config.punct
    val keyHeight = config.keyHeight
    val keyGap = config.keyGap
    val showNumberRow = config.showNumberRow
    val enableFlick = config.enableFlick
    val enableLongPress = config.enableLongPress
    val customFlickMap = config.customFlickMap
    val langLabel = config.langLabel
    val enterLabel = config.enterLabel
    val onKeyTap = softInputActions.onChar
    val onSubSymbol = gestureActions.onSubSymbol
    val onBackspaceActiveChange = gestureActions.onBackspaceActiveChange
    val onSpaceLongPress = gestureActions.onSpaceLongPress
    val onSpacePressedChanged = gestureActions.onSpacePressedChanged
    val onLangLongPress = gestureActions.onLangLongPress
    val onLongPressStateChange = gestureActions.onLongPressStateChange
    val onText = softInputActions.onText
    val onBackspace = softInputActions.onBackspace
    val onBackspaceSwipeSteps = softInputActions.onBackspaceSwipePreview
    val onBackspaceSwipeCommit = softInputActions.onBackspaceSwipeCommit
    val onSpace = softInputActions.onSpace
    val onEnter = softInputActions.onEnter
    val onToggleChineseMode = layoutPanelActions.onToggleChineseMode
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
