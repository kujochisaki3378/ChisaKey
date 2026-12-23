package com.padkeyext.ime

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties

/**
 * State for the 2-option drag-to-select popup shown when long-pressing a letter key under
 * `SoftLetterLongPressMode.POPUP_PICKER`.
 *
 * Default selection on release without dragging is ALWAYS the top-corner symbol (`selectUppercase = false`);
 * sliding the thumb slightly (~20 dp) switches the highlighted choice to the uppercase letter.
 */
internal data class LetterLongPressPickerState(
    val ch: Char,
    val subSymbol: String,
    val upperLabel: String,
    val anchorXInGridPx: Int,
    val anchorYInGridPx: Int,
    val nearRightEdge: Boolean,
    val selectUppercase: Boolean = false
)

/**
 * Resolves whether the thumb has slid far enough to switch from default symbol (`false`) to
 * uppercase letter (`true`). Near the right screen edge (`p`, `l`, `m`), the uppercase pill sits
 * on the left so dragging left selects uppercase cleanly without running off-screen.
 */
internal fun resolveLongPressPickerSelection(
    downX: Float,
    currentX: Float,
    thresholdPx: Float,
    nearRightEdge: Boolean
): Boolean {
    val dx = currentX - downX
    return if (nearRightEdge) dx <= -thresholdPx else dx >= thresholdPx
}

internal fun isRightEdgeLetterKey(ch: Char): Boolean = ch == 'p' || ch == 'l' || ch == 'm' || ch == 'o'

@Composable
internal fun SoftLetterLongPressPickerPopup(
    subLabel: String,
    upperLabel: String,
    selectUppercase: Boolean,
    nearRightEdge: Boolean,
    palette: SoftKbPalette,
    offset: IntOffset,
    alignment: Alignment = Alignment.TopStart
) {
    Popup(
        alignment = alignment,
        offset = offset,
        properties = PopupProperties(focusable = false, clippingEnabled = false)
    ) {
        Row(
            modifier = Modifier
                .shadow(8.dp, RoundedCornerShape(12.dp))
                .clip(RoundedCornerShape(12.dp))
                .background(palette.fnBg)
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val leftIsUpper = nearRightEdge
            val firstText = if (leftIsUpper) upperLabel else subLabel
            val firstSelected = if (leftIsUpper) selectUppercase else !selectUppercase
            val secondText = if (leftIsUpper) subLabel else upperLabel
            val secondSelected = if (leftIsUpper) !selectUppercase else selectUppercase

            PickerOptionChip(text = firstText, selected = firstSelected, palette = palette)
            PickerOptionChip(text = secondText, selected = secondSelected, palette = palette)
        }
    }
}

@Composable
private fun PickerOptionChip(
    text: String,
    selected: Boolean,
    palette: SoftKbPalette
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) palette.enterBg else palette.keyBg)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 18.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) palette.enterText else palette.keyText,
            maxLines = 1,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
        )
    }
}
