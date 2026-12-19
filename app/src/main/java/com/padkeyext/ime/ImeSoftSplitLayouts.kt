package com.padkeyext.ime

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import com.padkeyext.data.prefs.InputLanguage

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
internal fun EqualWidthSplitAbcKeyboard(
    config: SoftAbcSplitConfig,
    softInputActions: ImeSoftInputActions,
    layoutPanelActions: ImeLayoutAndPanelActions,
    gestureActions: SoftAbcGestureActions
) {
    // Wave A2 aliases: body below is byte-identical to the previous lambda-parameter version.
    val halfPct = config.halfPct
    val showExtraMidlineKeys = config.showExtraMidlineKeys
    val showNumberRow = config.showNumberRow
    val enableSpatialGuard = config.enableSpatialGuard
    val composingRaw = config.composingRaw
    val palette = config.palette
    val punct = config.punct
    val inputLanguage = config.inputLanguage
    val shiftMode = config.shiftMode
    val keyHeight = config.keyHeight
    val keyGap = config.keyGap
    val enableFlick = config.enableFlick
    val enableLongPress = config.enableLongPress
    val longPressUppercase = config.longPressUppercase
    val customFlickMap = config.customFlickMap
    val leftSpaceIsSelectRole = config.leftSpaceIsSelectRole
    val rightSpaceIsSelectRole = config.rightSpaceIsSelectRole
    val langLabel = config.langLabel
    val enterLabel = config.enterLabel
    val onLetterLongPressUpper = gestureActions.onLetterLongPressUpper
    val onSubSymbol = gestureActions.onSubSymbol
    val onShiftTap = gestureActions.onShiftTap
    val onShiftLongPress = gestureActions.onShiftLongPress
    val onShiftPressedChanged = gestureActions.onShiftPressedChanged
    val onBackspaceActiveChange = gestureActions.onBackspaceActiveChange
    val onEnterVMode = gestureActions.onEnterVMode
    val onTo123 = gestureActions.onTo123
    val onSpaceLongPress = gestureActions.onSpaceLongPress
    val onSpacePressedChanged = gestureActions.onSpacePressedChanged
    val onLangLongPress = gestureActions.onLangLongPress
    val onLongPressStateChange = gestureActions.onLongPressStateChange
    val onLeftSpaceLongPress = gestureActions.onLeftSpaceLongPress
    val onRightSpaceLongPress = gestureActions.onRightSpaceLongPress
    val onLeftSpacePressedChanged = gestureActions.onLeftSpacePressedChanged
    val onRightSpacePressedChanged = gestureActions.onRightSpacePressedChanged
    val onLetterTap = softInputActions.onChar
    val onText = softInputActions.onText
    val onBackspace = softInputActions.onBackspace
    val onBackspaceSwipeSteps = softInputActions.onBackspaceSwipePreview
    val onBackspaceSwipeCommit = softInputActions.onBackspaceSwipeCommit
    val onSpace = softInputActions.onSpace
    val onEnter = softInputActions.onEnter
    val onOpenSymbol = layoutPanelActions.onOpenSymbol
    val onToggleChineseMode = layoutPanelActions.onToggleChineseMode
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
                            onLongPress = when {
                                longPressUppercase -> ({ onLetterLongPressUpper(ch) })
                                enableLongPress && sub.isNotEmpty() -> ({ onSubSymbol(sub, false) })
                                else -> null
                            },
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
                            onLongPress = when {
                                longPressUppercase -> ({ onLetterLongPressUpper(ch) })
                                enableLongPress && sub.isNotEmpty() -> ({ onSubSymbol(sub, false) })
                                else -> null
                            },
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
                            onLongPress = when {
                                longPressUppercase -> ({ onLetterLongPressUpper(ch) })
                                enableLongPress && sub.isNotEmpty() -> ({ onSubSymbol(sub, false) })
                                else -> null
                            },
                            onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                            onLongPressStateChange = onLongPressStateChange
                        )
                    }
                }
                Row(
                    modifier = Modifier.padding(end = if (inputLanguage == InputLanguage.JAPANESE) 0.dp else staggerIndent),
                    horizontalArrangement = Arrangement.spacedBy(keyGap)
                ) {
                    val rightR2 = if (inputLanguage == InputLanguage.JAPANESE) {
                        listOf('g', 'h', 'j', 'k', 'l', 'ー')
                    } else {
                        listOf('g', 'h', 'j', 'k', 'l')
                    }
                    rightR2.forEachIndexed { idx, ch ->
                        val sub = if (ch == 'ー') "" else resolveSoftSub(ch.toString(), punct.abcR2[idx + 4], customFlickMap)
                        SoftKeyCap(
                            label = if (ch == 'ー') "ー" else if (isUpper) ch.uppercaseChar().toString() else ch.toString(),
                            subTop = formatSubLabelDisplay(sub),
                            height = keyHeight,
                            weight = 1f,
                            fixedWidth = if (inputLanguage == InputLanguage.JAPANESE) (keyUnit * 0.90f) else keyUnit,
                            palette = palette,
                            enableFlickUp = enableFlick && sub.isNotEmpty(),
                            onTap = { onLetterTap(ch) },
                            onTapWithCoords = if (ch == 'ー') null else ({ tx, ty, w, h -> guardedTap(ch, TouchPosture.TABLET_SPLIT_RIGHT, tx, ty, w, h) }),
                            onLongPress = when {
                                ch == 'ー' -> null
                                longPressUppercase -> ({ onLetterLongPressUpper(ch) })
                                enableLongPress && sub.isNotEmpty() -> ({ onSubSymbol(sub, false) })
                                else -> null
                            },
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
                            onLongPress = when {
                                longPressUppercase -> ({ onLetterLongPressUpper(ch) })
                                enableLongPress && sub.isNotEmpty() -> ({ onSubSymbol(sub, false) })
                                else -> null
                            },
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
                            onLongPress = when {
                                longPressUppercase -> ({ onLetterLongPressUpper(ch) })
                                enableLongPress && sub.isNotEmpty() -> ({ onSubSymbol(sub, false) })
                                else -> null
                            },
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
                        subTop = if (inputLanguage == InputLanguage.CHINESE || inputLanguage == InputLanguage.ENGLISH) "V" else "",
                        height = keyHeight,
                        weight = 1f,
                        kind = SoftKeyKind.FN,
                        palette = palette,
                        onTap = onOpenSymbol,
                        onLongPress = if (inputLanguage == InputLanguage.CHINESE || inputLanguage == InputLanguage.ENGLISH) onEnterVMode else null,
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
internal fun SplitAbcLeftHalf(
    config: SoftAbcLayoutConfig,
    inputLanguage: InputLanguage,
    spaceIsSelectRole: Boolean = false,
    softInputActions: ImeSoftInputActions,
    layoutPanelActions: ImeLayoutAndPanelActions,
    gestureActions: SoftAbcGestureActions
) {
    // Wave A2 aliases (no behavior change).
    val palette = config.palette
    val punct = config.punct
    val shiftMode = config.shiftMode
    val keyHeight = config.keyHeight
    val keyGap = config.keyGap
    val compact = config.compact
    val enableFlick = config.enableFlick
    val enableLongPress = config.enableLongPress
    val longPressUppercase = config.longPressUppercase
    val customFlickMap = config.customFlickMap
    val onLetterLongPressUpper = gestureActions.onLetterLongPressUpper
    val onSubSymbol = gestureActions.onSubSymbol
    val onShiftTap = gestureActions.onShiftTap
    val onShiftLongPress = gestureActions.onShiftLongPress
    val onShiftPressedChanged = gestureActions.onShiftPressedChanged
    val onEnterVMode = gestureActions.onEnterVMode
    val onTo123 = gestureActions.onTo123
    val onSpaceLongPress = gestureActions.onSpaceLongPress
    val onSpacePressedChanged = gestureActions.onSpacePressedChanged
    val onLongPressStateChange = gestureActions.onLongPressStateChange
    val onLetterTap = softInputActions.onChar
    val onText = softInputActions.onText
    val onSpace = softInputActions.onSpace
    val onOpenSymbol = layoutPanelActions.onOpenSymbol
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
                onLongPress = when {
                    longPressUppercase -> ({ onLetterLongPressUpper(ch) })
                    enableLongPress && sub.isNotEmpty() -> ({ onSubSymbol(sub, false) })
                    else -> null
                },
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
                onLongPress = when {
                    longPressUppercase -> ({ onLetterLongPressUpper(ch) })
                    enableLongPress && sub.isNotEmpty() -> ({ onSubSymbol(sub, false) })
                    else -> null
                },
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
                onLongPress = when {
                    longPressUppercase -> ({ onLetterLongPressUpper(ch) })
                    enableLongPress && sub.isNotEmpty() -> ({ onSubSymbol(sub, false) })
                    else -> null
                },
                onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                onLongPressStateChange = onLongPressStateChange
            )
        }
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        val commaSub = resolveSoftSub(",", punct.commaSub, customFlickMap)
        SoftKeyCap(
            label = "符",
            subTop = if (inputLanguage == InputLanguage.CHINESE || inputLanguage == InputLanguage.ENGLISH) "V" else "",
            height = keyHeight,
            weight = 1f,
            kind = SoftKeyKind.FN,
            palette = palette,
            onTap = onOpenSymbol,
            onLongPress = if (inputLanguage == InputLanguage.CHINESE || inputLanguage == InputLanguage.ENGLISH) onEnterVMode else null,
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
internal fun SplitAbcRightHalf(
    config: SoftAbcLayoutConfig,
    inputLanguage: InputLanguage,
    spaceIsSelectRole: Boolean = false,
    langLabel: String,
    enterLabel: String,
    softInputActions: ImeSoftInputActions,
    layoutPanelActions: ImeLayoutAndPanelActions,
    gestureActions: SoftAbcGestureActions
) {
    // Wave A2 aliases (no behavior change).
    val palette = config.palette
    val punct = config.punct
    val shiftMode = config.shiftMode
    val keyHeight = config.keyHeight
    val keyGap = config.keyGap
    val compact = config.compact
    val enableFlick = config.enableFlick
    val enableLongPress = config.enableLongPress
    val longPressUppercase = config.longPressUppercase
    val customFlickMap = config.customFlickMap
    val onLetterLongPressUpper = gestureActions.onLetterLongPressUpper
    val onSubSymbol = gestureActions.onSubSymbol
    val onShiftTap = gestureActions.onShiftTap
    val onShiftLongPress = gestureActions.onShiftLongPress
    val onShiftPressedChanged = gestureActions.onShiftPressedChanged
    val onBackspaceActiveChange = gestureActions.onBackspaceActiveChange
    val onSpaceLongPress = gestureActions.onSpaceLongPress
    val onSpacePressedChanged = gestureActions.onSpacePressedChanged
    val onLangLongPress = gestureActions.onLangLongPress
    val onLongPressStateChange = gestureActions.onLongPressStateChange
    val onLetterTap = softInputActions.onChar
    val onText = softInputActions.onText
    val onBackspace = softInputActions.onBackspace
    val onBackspaceSwipeSteps = softInputActions.onBackspaceSwipePreview
    val onBackspaceSwipeCommit = softInputActions.onBackspaceSwipeCommit
    val onSpace = softInputActions.onSpace
    val onEnter = softInputActions.onEnter
    val onToggleChineseMode = layoutPanelActions.onToggleChineseMode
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
                onLongPress = when {
                    longPressUppercase -> ({ onLetterLongPressUpper(ch) })
                    enableLongPress && sub.isNotEmpty() -> ({ onSubSymbol(sub, false) })
                    else -> null
                },
                onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                onLongPressStateChange = onLongPressStateChange
            )
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = if (compact) 4.dp else 8.dp,
                end = if (inputLanguage == InputLanguage.JAPANESE) 0.dp else if (compact) 10.dp else 18.dp
            ),
        horizontalArrangement = Arrangement.spacedBy(keyGap)
    ) {
        val rightR2Chars = if (inputLanguage == InputLanguage.JAPANESE) {
            listOf('g', 'h', 'j', 'k', 'l', 'ー')
        } else {
            listOf('g', 'h', 'j', 'k', 'l')
        }
        rightR2Chars.forEachIndexed { idx, ch ->
            val sub = if (ch == 'ー') "" else resolveSoftSub(ch.toString(), punct.abcR2[idx + 4], customFlickMap)
            SoftKeyCap(
                label = if (ch == 'ー') "ー" else if (isUpper) ch.uppercaseChar().toString() else ch.toString(),
                subTop = formatSubLabelDisplay(sub),
                height = keyHeight,
                weight = 1f,
                palette = palette,
                enableFlickUp = enableFlick && sub.isNotEmpty(),
                onTap = { onLetterTap(ch) },
                onLongPress = when {
                    ch == 'ー' -> null
                    longPressUppercase -> ({ onLetterLongPressUpper(ch) })
                    enableLongPress && sub.isNotEmpty() -> ({ onSubSymbol(sub, false) })
                    else -> null
                },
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
                onLongPress = when {
                    longPressUppercase -> ({ onLetterLongPressUpper(ch) })
                    enableLongPress && sub.isNotEmpty() -> ({ onSubSymbol(sub, false) })
                    else -> null
                },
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
