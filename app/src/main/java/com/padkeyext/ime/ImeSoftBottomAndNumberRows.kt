package com.padkeyext.ime

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.padkeyext.data.prefs.InputLanguage
import com.padkeyext.data.prefs.SoftBottomKey

@Composable
internal fun SoftNumberTopRow(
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
internal fun SoftCustomBottomRow(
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
                    subTop = if (inputLanguage == InputLanguage.CHINESE || inputLanguage == InputLanguage.ENGLISH) "V" else "",
                    height = keyHeight,
                    weight = 1.20f,
                    kind = SoftKeyKind.FN,
                    palette = palette,
                    onTap = onOpenSymbol,
                    onLongPress = if (inputLanguage == InputLanguage.CHINESE || inputLanguage == InputLanguage.ENGLISH) onEnterVMode else null,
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
