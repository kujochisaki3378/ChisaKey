package com.padkeyext.ime

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.padkeyext.data.prefs.InputLanguage
import com.padkeyext.data.prefs.SoftLetterLongPressMode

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
    isComposingActiveState: State<Boolean>,
    composingRawProvider: () -> String,
    softInputActions: ImeSoftInputActions,
    layoutPanelActions: ImeLayoutAndPanelActions,
    gestureActions: SoftAbcGestureActions
) {
    // Wave A2 aliases: body below is byte-identical to the previous lambda-parameter version.
    val halfPct = config.halfPct
    val showExtraMidlineKeys = config.showExtraMidlineKeys
    val showNumberRow = config.showNumberRow
    val enableSpatialGuard = config.enableSpatialGuard
    val palette = config.palette
    val punct = config.punct
    val inputLanguage = config.inputLanguage
    val shiftMode = config.shiftMode
    val keyHeight = config.keyHeight
    val keyGap = config.keyGap
    val enableFlick = config.enableFlick
    val letterLongPressMode = config.letterLongPressMode
    val enableLongPress = letterLongPressMode == SoftLetterLongPressMode.SUB_SYMBOL
    val longPressUppercase = letterLongPressMode == SoftLetterLongPressMode.UPPERCASE_LETTER
    val isPopupPicker = letterLongPressMode == SoftLetterLongPressMode.POPUP_PICKER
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
    val isCnPinyin = inputLanguage == InputLanguage.CHINESE
    val latestComposingRawProvider by rememberUpdatedState(composingRawProvider)
    val latestIsCnPinyin by rememberUpdatedState(isCnPinyin)
    val latestEnableSpatialGuard by rememberUpdatedState(enableSpatialGuard)
    val latestOnLetterTap by rememberUpdatedState(onLetterTap)

    val guardedTap: (Char, TouchPosture, Float, Float, Int, Int) -> Unit = remember {
        { ch, posture, tx, ty, w, h ->
            val resolved = com.padkeyext.AppContainer.current.softTouchSpatialGuard.resolveLetterTap(
                tappedChar = ch,
                tapX = tx,
                tapY = ty,
                keyWidthPx = w,
                keyHeightPx = h,
                posture = posture,
                composingRaw = latestComposingRawProvider(),
                isChinesePinyinMode = latestIsCnPinyin,
                enabled = latestEnableSpatialGuard
            )
            latestOnLetterTap(resolved)
        }
    }
    val onInsertApostrophe = remember(onLetterTap) { { onLetterTap('\'') } }
    val numLeft = remember { listOf("1", "2", "3", "4", "5") }
    val numRight = remember { listOf("6", "7", "8", "9", "0") }
    val leftR2 = remember { listOf('a', 's', 'd', 'f', 'g') }
    val rightR2 = remember(inputLanguage) {
        if (inputLanguage == InputLanguage.JAPANESE) {
            listOf('g', 'h', 'j', 'k', 'l', 'ー')
        } else {
            listOf('g', 'h', 'j', 'k', 'l')
        }
    }
    val rightR3 = remember { listOf('v', 'b', 'n', 'm') }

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
        val leftR1 = remember(canFitExtra) {
            if (canFitExtra) {
                listOf('q' to "1", 'w' to "2", 'e' to "3", 'r' to "4", 't' to "5", 'y' to "6")
            } else {
                listOf('q' to "1", 'w' to "2", 'e' to "3", 'r' to "4", 't' to "5")
            }
        }
        val rightR1 = remember(canFitExtra) {
            if (canFitExtra) {
                listOf('t' to "5", 'y' to "6", 'u' to "7", 'i' to "8", 'o' to "9", 'p' to "0")
            } else {
                listOf('y' to "6", 'u' to "7", 'i' to "8", 'o' to "9", 'p' to "0")
            }
        }
        val leftR3 = remember(canFitExtra) {
            if (canFitExtra) {
                listOf('z', 'x', 'c', 'v', 'b')
            } else {
                listOf('z', 'x', 'c', 'v')
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (showNumberRow) {
                val numRowH = (keyHeight * 0.72f).coerceAtLeast(32.dp)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Row(horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                        numLeft.forEach { d ->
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
                        numRight.forEach { d ->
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
                                isPopupPicker && sub.isEmpty() -> ({ onLetterLongPressUpper(ch) })
                                else -> null
                            },
                            popupPickerSub = if (isPopupPicker && sub.isNotEmpty()) sub else null,
                            popupPickerUpper = if (isPopupPicker && sub.isNotEmpty()) ch.uppercaseChar().toString() else null,
                            popupPickerNearRight = isRightEdgeLetterKey(ch),
                            onPopupPickerCommit = if (isPopupPicker && sub.isNotEmpty()) ({ upper ->
                                if (upper) onLetterLongPressUpper(ch) else onSubSymbol(sub, false)
                            }) else null,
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
                                isPopupPicker && sub.isEmpty() -> ({ onLetterLongPressUpper(ch) })
                                else -> null
                            },
                            popupPickerSub = if (isPopupPicker && sub.isNotEmpty()) sub else null,
                            popupPickerUpper = if (isPopupPicker && sub.isNotEmpty()) ch.uppercaseChar().toString() else null,
                            popupPickerNearRight = isRightEdgeLetterKey(ch),
                            onPopupPickerCommit = if (isPopupPicker && sub.isNotEmpty()) ({ upper ->
                                if (upper) onLetterLongPressUpper(ch) else onSubSymbol(sub, false)
                            }) else null,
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
                    leftR2.forEachIndexed { idx, ch ->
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
                                isPopupPicker && sub.isEmpty() -> ({ onLetterLongPressUpper(ch) })
                                else -> null
                            },
                            popupPickerSub = if (isPopupPicker && sub.isNotEmpty()) sub else null,
                            popupPickerUpper = if (isPopupPicker && sub.isNotEmpty()) ch.uppercaseChar().toString() else null,
                            popupPickerNearRight = isRightEdgeLetterKey(ch),
                            onPopupPickerCommit = if (isPopupPicker && sub.isNotEmpty()) ({ upper ->
                                if (upper) onLetterLongPressUpper(ch) else onSubSymbol(sub, false)
                            }) else null,
                            onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                            onLongPressStateChange = onLongPressStateChange
                        )
                    }
                }
                Row(
                    modifier = Modifier.padding(end = if (inputLanguage == InputLanguage.JAPANESE) 0.dp else staggerIndent),
                    horizontalArrangement = Arrangement.spacedBy(keyGap)
                ) {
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
                                isPopupPicker && sub.isEmpty() -> ({ onLetterLongPressUpper(ch) })
                                else -> null
                            },
                            popupPickerSub = if (isPopupPicker && ch != 'ー' && sub.isNotEmpty()) sub else null,
                            popupPickerUpper = if (isPopupPicker && ch != 'ー' && sub.isNotEmpty()) ch.uppercaseChar().toString() else null,
                            popupPickerNearRight = isRightEdgeLetterKey(ch),
                            onPopupPickerCommit = if (isPopupPicker && ch != 'ー' && sub.isNotEmpty()) ({ upper ->
                                if (upper) onLetterLongPressUpper(ch) else onSubSymbol(sub, false)
                            }) else null,
                            onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                            onLongPressStateChange = onLongPressStateChange
                        )
                    }
                }
            }

            // Row 3: Wide Shift + Z X C V (+ optional inward B) | V B N M + Wide Backspace
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Row(horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                    SoftShiftOrSegmentKey(
                        isComposingActiveState = isComposingActiveState,
                        isChineseMode = isCnPinyin,
                        shiftMode = shiftMode,
                        height = keyHeight,
                        weight = 1f,
                        fixedWidth = modKeyW,
                        palette = palette,
                        onInsertApostrophe = onInsertApostrophe,
                        onShiftTap = onShiftTap,
                        onShiftLongPress = onShiftLongPress,
                        onShiftPressedChanged = onShiftPressedChanged,
                        onLongPressStateChange = onLongPressStateChange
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
                                isPopupPicker && sub.isEmpty() -> ({ onLetterLongPressUpper(ch) })
                                else -> null
                            },
                            popupPickerSub = if (isPopupPicker && sub.isNotEmpty()) sub else null,
                            popupPickerUpper = if (isPopupPicker && sub.isNotEmpty()) ch.uppercaseChar().toString() else null,
                            popupPickerNearRight = isRightEdgeLetterKey(ch),
                            onPopupPickerCommit = if (isPopupPicker && sub.isNotEmpty()) ({ upper ->
                                if (upper) onLetterLongPressUpper(ch) else onSubSymbol(sub, false)
                            }) else null,
                            onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                            onLongPressStateChange = onLongPressStateChange
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                    rightR3.forEachIndexed { idx, ch ->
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
                                isPopupPicker && sub.isEmpty() -> ({ onLetterLongPressUpper(ch) })
                                else -> null
                            },
                            popupPickerSub = if (isPopupPicker && sub.isNotEmpty()) sub else null,
                            popupPickerUpper = if (isPopupPicker && sub.isNotEmpty()) ch.uppercaseChar().toString() else null,
                            popupPickerNearRight = isRightEdgeLetterKey(ch),
                            onPopupPickerCommit = if (isPopupPicker && sub.isNotEmpty()) ({ upper ->
                                if (upper) onLetterLongPressUpper(ch) else onSubSymbol(sub, false)
                            }) else null,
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
    val letterLongPressMode = config.letterLongPressMode
    val enableLongPress = letterLongPressMode == SoftLetterLongPressMode.SUB_SYMBOL
    val longPressUppercase = letterLongPressMode == SoftLetterLongPressMode.UPPERCASE_LETTER
    val isPopupPicker = letterLongPressMode == SoftLetterLongPressMode.POPUP_PICKER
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
                    isPopupPicker && sub.isEmpty() -> ({ onLetterLongPressUpper(ch) })
                    else -> null
                },
                popupPickerSub = if (isPopupPicker && sub.isNotEmpty()) sub else null,
                popupPickerUpper = if (isPopupPicker && sub.isNotEmpty()) ch.uppercaseChar().toString() else null,
                popupPickerNearRight = isRightEdgeLetterKey(ch),
                onPopupPickerCommit = if (isPopupPicker && sub.isNotEmpty()) ({ upper ->
                    if (upper) onLetterLongPressUpper(ch) else onSubSymbol(sub, false)
                }) else null,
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
                    isPopupPicker && sub.isEmpty() -> ({ onLetterLongPressUpper(ch) })
                    else -> null
                },
                popupPickerSub = if (isPopupPicker && sub.isNotEmpty()) sub else null,
                popupPickerUpper = if (isPopupPicker && sub.isNotEmpty()) ch.uppercaseChar().toString() else null,
                popupPickerNearRight = isRightEdgeLetterKey(ch),
                onPopupPickerCommit = if (isPopupPicker && sub.isNotEmpty()) ({ upper ->
                    if (upper) onLetterLongPressUpper(ch) else onSubSymbol(sub, false)
                }) else null,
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
                    isPopupPicker && sub.isEmpty() -> ({ onLetterLongPressUpper(ch) })
                    else -> null
                },
                popupPickerSub = if (isPopupPicker && sub.isNotEmpty()) sub else null,
                popupPickerUpper = if (isPopupPicker && sub.isNotEmpty()) ch.uppercaseChar().toString() else null,
                popupPickerNearRight = isRightEdgeLetterKey(ch),
                onPopupPickerCommit = if (isPopupPicker && sub.isNotEmpty()) ({ upper ->
                    if (upper) onLetterLongPressUpper(ch) else onSubSymbol(sub, false)
                }) else null,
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
    val letterLongPressMode = config.letterLongPressMode
    val enableLongPress = letterLongPressMode == SoftLetterLongPressMode.SUB_SYMBOL
    val longPressUppercase = letterLongPressMode == SoftLetterLongPressMode.UPPERCASE_LETTER
    val isPopupPicker = letterLongPressMode == SoftLetterLongPressMode.POPUP_PICKER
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
                    isPopupPicker && sub.isEmpty() -> ({ onLetterLongPressUpper(ch) })
                    else -> null
                },
                popupPickerSub = if (isPopupPicker && sub.isNotEmpty()) sub else null,
                popupPickerUpper = if (isPopupPicker && sub.isNotEmpty()) ch.uppercaseChar().toString() else null,
                popupPickerNearRight = isRightEdgeLetterKey(ch),
                onPopupPickerCommit = if (isPopupPicker && sub.isNotEmpty()) ({ upper ->
                    if (upper) onLetterLongPressUpper(ch) else onSubSymbol(sub, false)
                }) else null,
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
                    isPopupPicker && sub.isEmpty() -> ({ onLetterLongPressUpper(ch) })
                    else -> null
                },
                popupPickerSub = if (isPopupPicker && ch != 'ー' && sub.isNotEmpty()) sub else null,
                popupPickerUpper = if (isPopupPicker && ch != 'ー' && sub.isNotEmpty()) ch.uppercaseChar().toString() else null,
                popupPickerNearRight = isRightEdgeLetterKey(ch),
                onPopupPickerCommit = if (isPopupPicker && ch != 'ー' && sub.isNotEmpty()) ({ upper ->
                    if (upper) onLetterLongPressUpper(ch) else onSubSymbol(sub, false)
                }) else null,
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
                    isPopupPicker && sub.isEmpty() -> ({ onLetterLongPressUpper(ch) })
                    else -> null
                },
                popupPickerSub = if (isPopupPicker && sub.isNotEmpty()) sub else null,
                popupPickerUpper = if (isPopupPicker && sub.isNotEmpty()) ch.uppercaseChar().toString() else null,
                popupPickerNearRight = isRightEdgeLetterKey(ch),
                onPopupPickerCommit = if (isPopupPicker && sub.isNotEmpty()) ({ upper ->
                    if (upper) onLetterLongPressUpper(ch) else onSubSymbol(sub, false)
                }) else null,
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
