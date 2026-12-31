package com.padkeyext.ime

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.padkeyext.data.prefs.SoftOneHandedMode

/**
 * Phone-portrait one-handed keyboard frame: keeps the keyboard body at ~82% width against the
 * chosen thumb side and uses the spare ~18% strip for two compact controls (swap hand / exit).
 *
 * Only the keyboard body is narrowed; the caller supplies the full-width panel background on the
 * [modifier] so every panel (pinyin/T9/symbols/clipboard/edit/quick-settings) stays height-aligned
 * inside the same frame. When [mode] is [SoftOneHandedMode.OFF] the content renders directly with
 * zero extra layout nodes.
 */
@Composable
internal fun SoftOneHandedContainer(
    mode: SoftOneHandedMode,
    palette: SoftKbPalette,
    onSwapHand: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    if (mode == SoftOneHandedMode.OFF) {
        content()
        return
    }
    val view = LocalView.current
    val sideBar: @Composable () -> Unit = {
        Column(
            modifier = Modifier.padding(horizontal = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            OneHandedActionButton(label = "⇄", description = "切换左右手", palette = palette) {
                SoftHapticFeedback.perform(view, SoftHapticKind.BACKSPACE_OR_FN)
                onSwapHand()
            }
            OneHandedActionButton(label = "⤢", description = "恢复全宽键盘", palette = palette) {
                SoftHapticFeedback.perform(view, SoftHapticKind.BACKSPACE_OR_FN)
                onExit()
            }
        }
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (mode == SoftOneHandedMode.LEFT) {
            // Keyboard flush to the left edge, controls on the right side.
            Box(modifier = Modifier.weight(0.82f)) { content() }
            Box(modifier = Modifier.weight(0.18f), contentAlignment = Alignment.Center) { sideBar() }
        } else {
            // Keyboard flush to the right edge, controls on the left side.
            Box(modifier = Modifier.weight(0.18f), contentAlignment = Alignment.Center) { sideBar() }
            Box(modifier = Modifier.weight(0.82f)) { content() }
        }
    }
}

@Composable
private fun OneHandedActionButton(
    label: String,
    description: String,
    palette: SoftKbPalette,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = Modifier
            .widthIn(min = 42.dp)
            .height(44.dp)
            .clip(shape)
            .background(palette.fnBg)
            .border(0.7.dp, palette.borderColor, shape)
            .semantics { contentDescription = description }
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = palette.keyText,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
        )
    }
}
