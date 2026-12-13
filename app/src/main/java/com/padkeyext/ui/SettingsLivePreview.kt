package com.padkeyext.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.padkeyext.R
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.CursorGlideMode
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.prefs.SoftKeyboardOrientationProfile
import com.padkeyext.data.prefs.SoftToolbarItem
import com.padkeyext.ime.KeyboardThemePresets
import com.padkeyext.ime.ResolvedKeyboardPalette
import androidx.compose.runtime.snapshots.SnapshotStateMap

internal enum class PreviewLayoutMode(val label: String) {
    SPLIT_ABC("分体字母"),
    SPLIT_123("123 九宫格"),
    FULL("全宽 / 手机"),
    CLIPBOARD("剪贴板"),
    SYMBOL("符号面板")
}

@Composable
internal fun LiveSoftKeyboardPreview(
    palette: ResolvedKeyboardPalette,
    mode: PreviewLayoutMode,
    settings: PadKeySettings,
    activeProfile: SoftKeyboardOrientationProfile,
    editingLandscape: Boolean
) {
    val splitHalfPct = activeProfile.splitHalfPercent
    val heightLevel = activeProfile.heightLevel
    val numpadLeft = activeProfile.numpadLeft
    val toolbarOrder = settings.softToolbarOrder
    val toolbarHidden = settings.softToolbarHidden
    val toolbarAlign = settings.softToolbarAlign
    val isFloatingKb = activeProfile.floating && mode != PreviewLayoutMode.CLIPBOARD && mode != PreviewLayoutMode.SYMBOL
    val effectiveMode = if (isFloatingKb) PreviewLayoutMode.FULL else mode

    val keyH = when (heightLevel) {
        0 -> 23.dp
        2 -> 30.dp
        else -> 26.dp
    }
    val halfW = splitHalfPct.coerceIn(AppPrefs.MIN_SPLIT_HALF_PERCENT, AppPrefs.MAX_SPLIT_HALF_PERCENT).toFloat()
    val gapW = (100f - halfW * 2f).coerceAtLeast(10f)
    val gap = 4.dp

    val visibleToolbar = toolbarOrder.filterNot { it in toolbarHidden }.filter { id ->
        if (id == SoftToolbarItem.WIDTH.id) effectiveMode != PreviewLayoutMode.FULL else true
    }

    val floatFraction = when (settings.softFloatingWidthLevel) {
        0 -> 0.56f
        2 -> 0.78f
        else -> 0.66f
    }
    val floatAlpha = if (isFloatingKb) (settings.softFloatingOpacityPercent.coerceIn(75, 100) / 100f) else 1f
    val containerAlign = if (isFloatingKb) {
        when (activeProfile.floatingAlign) {
            0 -> Alignment.CenterStart
            2 -> Alignment.CenterEnd
            else -> Alignment.Center
        }
    } else {
        Alignment.Center
    }

    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = containerAlign
    ) {
    Column(
        modifier = Modifier
            .then(if (isFloatingKb) Modifier.fillMaxWidth(floatFraction) else Modifier.fillMaxWidth())
            .graphicsLayer { alpha = floatAlpha }
            .clip(RoundedCornerShape(12.dp))
            .background(palette.panelBg)
            .border(1.dp, palette.borderColor, RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // Preview Top Bar (only for keyboard layouts; clipboard/symbol previews render their own panel header)
        PreviewKeyboardTopBar(
            palette = palette, effectiveMode = effectiveMode, isFloatingKb = isFloatingKb,
            toolbarAlign = toolbarAlign, visibleToolbar = visibleToolbar,
            splitHalfPct = splitHalfPct, settings = settings
        )

        PreviewKeyPopup(palette = palette, settings = settings, effectiveMode = effectiveMode)

        when (effectiveMode) {
            PreviewLayoutMode.FULL -> {
                PreviewFullKeyboard(palette = palette, keyH = keyH, gap = gap)
            }
            PreviewLayoutMode.SPLIT_ABC -> {
                PreviewSplitAbcKeyboard(
                    palette = palette, keyH = keyH, gap = gap,
                    halfW = halfW, gapW = gapW, splitHalfPct = splitHalfPct
                )
            }
            PreviewLayoutMode.SPLIT_123 -> {
                PreviewSplit123Keyboard(
                    palette = palette, keyH = keyH, gap = gap,
                    halfW = halfW, gapW = gapW, numpadLeft = numpadLeft
                )
            }
            PreviewLayoutMode.CLIPBOARD -> {
                PreviewClipboardPanel(palette = palette, settings = settings, editingLandscape = editingLandscape)
            }
            PreviewLayoutMode.SYMBOL -> {
                PreviewSymbolPanel(
                    palette = palette, settings = settings,
                    activeProfile = activeProfile, editingLandscape = editingLandscape
                )
            }
        }

        // Live Bottom Chin preview (reflects enabled, height, right quick action & bottom cursor bar!)
        PreviewBottomChin(
            palette = palette, settings = settings, effectiveMode = effectiveMode, isFloatingKb = isFloatingKb
        )
    }
    }
}

@Composable
private fun PreviewKeyboardTopBar(
    palette: ResolvedKeyboardPalette,
    effectiveMode: PreviewLayoutMode,
    isFloatingKb: Boolean,
    toolbarAlign: Int,
    visibleToolbar: List<String>,
    splitHalfPct: Int,
    settings: PadKeySettings
) {
    fun previewLabelFor(id: String): Pair<String, Boolean> = when (id) {
        SoftToolbarItem.SPLIT.id -> (if (effectiveMode == PreviewLayoutMode.FULL) "◫ 分体" else "◫ 合拢") to false
        SoftToolbarItem.CLIPBOARD.id -> "剪贴板" to false
        SoftToolbarItem.EMOJI.id -> "表情" to false
        SoftToolbarItem.EDIT.id -> "⟨I⟩ 编辑" to false
        SoftToolbarItem.WIDTH.id -> "－ 宽${splitHalfPct}% ＋" to true
        SoftToolbarItem.HEIGHT.id -> "高" to false
        SoftToolbarItem.FLOATING.id -> "悬浮" to false
        else -> id to false
    }
    if (effectiveMode != PreviewLayoutMode.CLIPBOARD && effectiveMode != PreviewLayoutMode.SYMBOL) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isFloatingKb) {
                PreviewPill("⋮⋮ 悬浮", palette, accent = true)
            }
            if (effectiveMode != PreviewLayoutMode.FULL && toolbarAlign == 2) {
                val splitPoint = (visibleToolbar.size + 1) / 2
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    visibleToolbar.take(splitPoint).forEach { id ->
                        val (lbl, acc) = previewLabelFor(id)
                        PreviewPill(lbl, palette, accent = acc)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    visibleToolbar.drop(splitPoint).forEach { id ->
                        val (lbl, acc) = previewLabelFor(id)
                        PreviewPill(lbl, palette, accent = acc)
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = when (toolbarAlign) {
                        1 -> Arrangement.spacedBy(5.dp, Alignment.End)
                        3 -> Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)
                        else -> Arrangement.spacedBy(5.dp)
                    }
                ) {
                    visibleToolbar.forEach { id ->
                        val (lbl, acc) = previewLabelFor(id)
                        PreviewPill(lbl, palette, accent = acc)
                    }
                }
            }
            PreviewPill("🌐", palette)
            PreviewPill("⌄", palette)
        }

        // Live Candidate Micro-Trackpad bar preview in split mode when enabled
        if (effectiveMode == PreviewLayoutMode.SPLIT_ABC && settings.enableCandidateTrackpad) {
            val trackW = (settings.candidateTrackpadWidthDp * 0.56f).dp.coerceIn(78.dp, 165.dp)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val trackChip: @Composable () -> Unit = {
                    Row(
                        modifier = Modifier
                            .width(trackW)
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.accentBg)
                            .border(0.7.dp, palette.enterBg.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("‹", fontSize = 10.sp, color = palette.accentText, style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
                        Text("滑选 1/12", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = palette.accentText, style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
                        Text("› ✕", fontSize = 9.sp, color = palette.accentText, style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
                    }
                }
                val candStrip: @Composable RowScope.() -> Unit = {
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("1 预览", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = palette.accentText, style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
                        Text("2 千纱", fontSize = 10.sp, color = palette.keyText, style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
                        Text("3 键盘", fontSize = 10.sp, color = palette.subText, style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
                    }
                }
                if (settings.candidateTrackpadOnLeft) {
                    trackChip()
                    candStrip()
                } else {
                    candStrip()
                    trackChip()
                }
            }
        }
    }
}

@Composable
private fun PreviewKeyPopup(palette: ResolvedKeyboardPalette, settings: PadKeySettings, effectiveMode: PreviewLayoutMode) {
    if (settings.enableSoftKeyPopup && effectiveMode != PreviewLayoutMode.CLIPBOARD && effectiveMode != PreviewLayoutMode.SYMBOL) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center
        ) {
            Text(
                text = "弹泡预览: G",
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                color = palette.enterText,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(palette.enterBg)
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
private fun PreviewFullKeyboard(palette: ResolvedKeyboardPalette, keyH: Dp, gap: Dp) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
        listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p").forEach { PreviewKey(it, 1f, keyH, palette) }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(gap)) {
        listOf("a", "s", "d", "f", "g", "h", "j", "k", "l").forEach { PreviewKey(it, 1f, keyH, palette) }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
        PreviewKey("⇧", 1.3f, keyH, palette, fn = true)
        listOf("z", "x", "c", "v", "b", "n", "m").forEach { PreviewKey(it, 1f, keyH, palette) }
        PreviewKey("⌫", 1.5f, keyH, palette, fn = true)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
        PreviewKey("符", 1f, keyH, palette, fn = true)
        PreviewKey("123", 1.1f, keyH, palette, fn = true)
        PreviewKey("，", 0.9f, keyH, palette)
        PreviewKey("空格", 3.8f, keyH, palette)
        PreviewKey("。", 0.9f, keyH, palette)
        PreviewKey("中/EN", 1.3f, keyH, palette, fn = true)
        PreviewKey("↵", 1.2f, keyH, palette, enter = true)
    }
}

@Composable
private fun PreviewSplitAbcKeyboard(
    palette: ResolvedKeyboardPalette, keyH: Dp, gap: Dp, halfW: Float, gapW: Float, splitHalfPct: Int
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(halfW), verticalArrangement = Arrangement.spacedBy(gap)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                listOf("q", "w", "e", "r", "t", "y").forEach { PreviewKey(it, 1f, keyH, palette) }
            }
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp), horizontalArrangement = Arrangement.spacedBy(gap)) {
                listOf("a", "s", "d", "f", "g").forEach { PreviewKey(it, 1f, keyH, palette) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                PreviewKey("⇧", 1.15f, keyH, palette, fn = true)
                listOf("z", "x", "c", "v", "b").forEach { PreviewKey(it, 1f, keyH, palette) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                PreviewKey("符", 1f, keyH, palette, fn = true)
                PreviewKey("123", 1.15f, keyH, palette, fn = true)
                PreviewKey("，", 0.95f, keyH, palette)
                PreviewKey("空格", 2.9f, keyH, palette)
            }
        }
        Box(Modifier.weight(gapW), contentAlignment = Alignment.Center) {
            Text("${splitHalfPct}%｜${splitHalfPct}%", fontSize = 10.sp, color = palette.subText, maxLines = 1)
        }
        Column(Modifier.weight(halfW), verticalArrangement = Arrangement.spacedBy(gap)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                listOf("t", "y", "u", "i", "o", "p").forEach { PreviewKey(it, 1f, keyH, palette) }
            }
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp), horizontalArrangement = Arrangement.spacedBy(gap)) {
                listOf("g", "h", "j", "k", "l").forEach { PreviewKey(it, 1f, keyH, palette) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                listOf("v", "b", "n", "m").forEach { PreviewKey(it, 1f, keyH, palette) }
                PreviewKey("⌫", 2.15f, keyH, palette, fn = true)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                PreviewKey("空格", 2.55f, keyH, palette)
                PreviewKey("。", 0.95f, keyH, palette)
                PreviewKey("中/EN", 1.3f, keyH, palette, fn = true)
                PreviewKey("↵", 1.2f, keyH, palette, enter = true)
            }
        }
    }
}

@Composable
private fun PreviewSplit123Keyboard(
    palette: ResolvedKeyboardPalette, keyH: Dp, gap: Dp, halfW: Float, gapW: Float, numpadLeft: Boolean
) {
    val numpad: @Composable (Boolean) -> Unit = { isLeft ->
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                PreviewKey("+", 1f, keyH, palette, fn = true)
                listOf("1", "2", "3").forEach { PreviewKey(it, 1f, keyH, palette) }
                PreviewKey("×", 1f, keyH, palette, fn = true)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                PreviewKey("-", 1f, keyH, palette, fn = true)
                listOf("4", "5", "6").forEach { PreviewKey(it, 1f, keyH, palette) }
                PreviewKey("÷", 1f, keyH, palette, fn = true)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                PreviewKey("=", 1f, keyH, palette, fn = true)
                listOf("7", "8", "9").forEach { PreviewKey(it, 1f, keyH, palette) }
                PreviewKey("⌫", 1f, keyH, palette, fn = true)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                if (isLeft) {
                    PreviewKey("返回", 1.2f, keyH, palette, fn = true)
                    PreviewKey("0", 1.4f, keyH, palette)
                    PreviewKey(".", 0.9f, keyH, palette)
                    PreviewKey("空格", 1.3f, keyH, palette)
                } else {
                    PreviewKey("空格", 1.2f, keyH, palette)
                    PreviewKey("0", 1.4f, keyH, palette)
                    PreviewKey(".", 0.9f, keyH, palette)
                    PreviewKey("中/EN", 1.25f, keyH, palette, fn = true)
                    PreviewKey("↵", 1.1f, keyH, palette, enter = true)
                }
            }
        }
    }
    val puncts: @Composable (Boolean) -> Unit = { isLeft ->
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                listOf("！", "？", "：", "；", "、").forEach { PreviewKey(it, 1f, keyH, palette) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                listOf("（", "）", "“", "”", "《", "》").forEach { PreviewKey(it, 1f, keyH, palette) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                listOf("～", "@", "#", "￥", "%", "…").forEach { PreviewKey(it, 1f, keyH, palette) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                if (isLeft) {
                    PreviewKey("符", 1f, keyH, palette, fn = true)
                    PreviewKey("返回", 1.2f, keyH, palette, fn = true)
                    PreviewKey("，", 0.95f, keyH, palette)
                    PreviewKey("空格", 2.2f, keyH, palette)
                } else {
                    PreviewKey("空格", 1.8f, keyH, palette)
                    PreviewKey("。", 0.95f, keyH, palette)
                    PreviewKey("中/EN", 1.3f, keyH, palette, fn = true)
                    PreviewKey("↵", 1.15f, keyH, palette, enter = true)
                }
            }
        }
    }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Box(Modifier.weight(halfW)) { if (numpadLeft) numpad(true) else puncts(true) }
        Box(Modifier.weight(gapW), contentAlignment = Alignment.Center) {
            Text(if (numpadLeft) "左九宫格" else "右九宫格", fontSize = 10.sp, color = palette.subText, maxLines = 1)
        }
        Box(Modifier.weight(halfW)) { if (numpadLeft) puncts(false) else numpad(false) }
    }
}

@Composable
private fun PreviewClipboardPanel(palette: ResolvedKeyboardPalette, settings: PadKeySettings, editingLandscape: Boolean) {
    val cardShape = RoundedCornerShape(palette.keyCornerDp.coerceAtMost(8.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            PreviewPill("全部", palette, accent = true)
            PreviewPill("置顶", palette)
            PreviewPill("常用", palette)
        }
        PreviewPill("返回键盘", palette)
    }
    if (editingLandscape) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(104.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Column(
                modifier = Modifier.weight(0.58f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(cardShape)
                        .background(palette.accentBg)
                        .border(1.dp, palette.enterBg, cardShape)
                        .padding(horizontal = 7.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = "今天晚上一起去吃火锅吗？",
                        fontSize = 10.sp,
                        color = palette.keyText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(cardShape)
                        .background(palette.keyBg)
                        .padding(horizontal = 7.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = "https://github.com/kujochisaki3378/ChisaKey",
                        fontSize = 10.sp,
                        color = palette.keyText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(cardShape)
                        .background(palette.keyBg)
                        .padding(horizontal = 7.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = "验证码 849201（5分钟内有效）",
                        fontSize = 10.sp,
                        color = palette.subText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
            }
            Column(
                modifier = Modifier
                    .weight(0.42f)
                    .fillMaxHeight()
                    .clip(cardShape)
                    .background(palette.fnBg.copy(alpha = 0.52f))
                    .border(0.5.dp, palette.borderColor, cardShape)
                    .padding(6.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("今天" to true, "晚上" to true, "一起" to false).forEach { (tok, sel) ->
                        Text(
                            text = tok,
                            fontSize = 9.5.sp,
                            color = if (sel) palette.enterText else palette.keyText,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(if (sel) palette.enterBg else palette.keyBg)
                                .padding(horizontal = 5.dp, vertical = 3.dp)
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("去吃" to false, "火锅" to false, "吗？" to false).forEach { (tok, sel) ->
                        Text(
                            text = tok,
                            fontSize = 9.5.sp,
                            color = if (sel) palette.enterText else palette.keyText,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(if (sel) palette.enterBg else palette.keyBg)
                                .padding(horizontal = 5.dp, vertical = 3.dp)
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1.3f)
                            .clip(RoundedCornerShape(5.dp))
                            .background(palette.enterBg)
                            .padding(vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("发送已选", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = palette.enterText, style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
                    }
                    Box(
                        modifier = Modifier
                            .weight(0.9f)
                            .clip(RoundedCornerShape(5.dp))
                            .background(palette.keyBg)
                            .padding(vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("洗链", fontSize = 9.sp, color = palette.keyText, style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
                    }
                }
            }
        }
    } else {
        // Portrait / compact phone clipboard preview (live reflects phoneClipboardPreviewExpanded!)
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(cardShape)
                    .background(palette.accentBg)
                    .border(1.dp, palette.enterBg, cardShape)
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "今天晚上一起去吃火锅吗？",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.keyText,
                    maxLines = 1,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
                if (settings.phoneClipboardPreviewExpanded) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(5.dp))
                            .background(palette.panelBg.copy(alpha = 0.72f))
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "【已默认展开全文】今天晚上一起去吃火锅吗？顺路去中山公园逛逛。",
                            fontSize = 9.sp,
                            color = palette.keyText,
                            maxLines = 2,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    PreviewPill("发送", palette, accent = true)
                    PreviewPill("分词", palette)
                    PreviewPill(if (settings.phoneClipboardPreviewExpanded) "收起全文" else "展开全文", palette)
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(cardShape)
                    .background(palette.keyBg)
                    .padding(horizontal = 8.dp, vertical = 5.dp)
            ) {
                Text(
                    text = "验证码 849201（5分钟内有效）",
                    fontSize = 9.5.sp,
                    color = palette.subText,
                    maxLines = 1,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            }
        }
    }
}

@Composable
private fun PreviewSymbolPanel(
    palette: ResolvedKeyboardPalette, settings: PadKeySettings,
    activeProfile: SoftKeyboardOrientationProfile, editingLandscape: Boolean
) {
    val cellShape = RoundedCornerShape(palette.keyCornerDp.coerceAtMost(7.dp))
    val showTrackpad = editingLandscape || settings.symbolShowTrackpadOnPhone
    val sidebarW = (activeProfile.symbolSidebarWidthDp * 0.56f).dp.coerceIn(36.dp, 68.dp)
    val trackpadW = (activeProfile.symbolTrackpadWidthDp * 0.52f).dp.coerceIn(50.dp, 98.dp)
    val sameSide = settings.symbolTrackpadSameSideAsTabs
    val trackOnLeft = activeProfile.symbolTrackpadOnLeft
    val releaseToCommit = activeProfile.symbolTrackpadReleaseToCommit

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            PreviewPill("符号面板", palette, accent = true)
            PreviewPill("锁定连输", palette)
            PreviewPill("+ 收藏", palette)
        }
        PreviewPill("返回键盘", palette)
    }

    val sidebarBlock: @Composable () -> Unit = {
        Column(
            modifier = Modifier.width(sidebarW),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf("常用" to true, "数学" to false, "希腊" to false, "颜文字" to false).forEach { (cat, active) ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (active) palette.accentBg else palette.fnBg)
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = cat,
                        fontSize = 9.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) palette.accentText else palette.fnText,
                        maxLines = 1,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
            }
        }
    }

    val gridBlock: @Composable RowScope.() -> Unit = {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            val rows = listOf(
                listOf("∑", "∫", "√", "∞", "≠"),
                listOf("≤", "≥", "±", "×", "÷"),
                listOf("α", "β", "Δ", "Ω", "℃")
            )
            rows.forEachIndexed { rIdx, row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    row.forEachIndexed { cIdx, sym ->
                        val highlight = rIdx == 0 && cIdx == 0
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(31.dp)
                                .clip(cellShape)
                                .background(if (highlight) palette.accentBg else palette.keyBg)
                                .border(
                                    width = if (highlight) 1.dp else 0.5.dp,
                                    color = if (highlight) palette.enterBg else palette.borderColor,
                                    shape = cellShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = sym,
                                fontSize = 12.sp,
                                fontWeight = if (highlight) FontWeight.Bold else FontWeight.Normal,
                                color = if (highlight) palette.accentText else palette.keyText,
                                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                            )
                        }
                    }
                }
            }
        }
    }

    val trackpadBlock: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .width(trackpadW)
                .height(104.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (!releaseToCommit) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(palette.enterBg)
                        .padding(vertical = 3.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "上屏 ∑",
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.enterText,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(cellShape)
                    .background(palette.fnBg)
                    .border(0.8.dp, palette.borderColor, cellShape),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text("2D 触控", fontSize = 8.sp, color = palette.subText, style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
                    Text("∑", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = palette.accentText, style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
                    Text(
                        text = if (releaseToCommit) "松手上屏" else "滑停轻点",
                        fontSize = 7.5.sp,
                        color = palette.subText,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
            }
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(104.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (!showTrackpad) {
            sidebarBlock()
            gridBlock()
        } else if (sameSide) {
            if (trackOnLeft) {
                sidebarBlock()
                trackpadBlock()
                gridBlock()
            } else {
                gridBlock()
                trackpadBlock()
                sidebarBlock()
            }
        } else {
            if (trackOnLeft) {
                trackpadBlock()
                gridBlock()
                sidebarBlock()
            } else {
                sidebarBlock()
                gridBlock()
                trackpadBlock()
            }
        }
    }
}

@Composable
private fun PreviewBottomChin(palette: ResolvedKeyboardPalette, settings: PadKeySettings, effectiveMode: PreviewLayoutMode, isFloatingKb: Boolean) {
    if (!isFloatingKb && settings.softKeyboardBottomChinEnabled && effectiveMode != PreviewLayoutMode.SYMBOL) {
        val previewChinH = (settings.softKeyboardBottomChinHeightDp * 0.42f).dp.coerceIn(11.dp, 24.dp)
        val rightLabel = when (settings.softBottomChinRightAction) {
            AppPrefs.CHIN_ACTION_CLIPBOARD -> "剪贴板"
            AppPrefs.CHIN_ACTION_EMOJI -> "表情"
            AppPrefs.CHIN_ACTION_SYMBOL -> "符号"
            AppPrefs.CHIN_ACTION_EDIT -> "编辑"
            else -> ""
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(previewChinH)
                .padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("切换键盘", fontSize = 8.sp, color = palette.subText, style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
            if (settings.cursorGlideMode == CursorGlideMode.BOTTOM_BAR && effectiveMode != PreviewLayoutMode.CLIPBOARD) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp)
                        .height(10.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(palette.accentBg.copy(alpha = 0.85f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text("◀ 光标条 ▶", fontSize = 7.sp, color = palette.accentText, style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
                }
            } else {
                Spacer(Modifier.weight(1f))
            }
            if (rightLabel.isNotEmpty()) {
                Text(rightLabel, fontSize = 8.sp, color = palette.subText, style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
            }
        }
    }
}

@Composable
private fun PreviewPill(text: String, palette: ResolvedKeyboardPalette, accent: Boolean = false) {
    Text(
        text = text,
        fontSize = 10.sp,
        color = if (accent) palette.accentText else palette.pillText,
        maxLines = 1,
        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (accent) palette.accentBg else palette.pillBg)
            .padding(horizontal = 7.dp, vertical = 3.dp)
    )
}

@Composable
private fun RowScope.PreviewKey(
    label: String,
    weight: Float,
    height: Dp,
    palette: ResolvedKeyboardPalette,
    fn: Boolean = false,
    enter: Boolean = false
) {
    val bg = when {
        enter -> palette.enterBg
        fn -> palette.fnBg
        else -> palette.keyBg
    }
    val fg = when {
        enter -> palette.enterText
        fn -> palette.fnText
        else -> palette.keyText
    }
    val shape = RoundedCornerShape(palette.keyCornerDp)
    Box(
        modifier = Modifier
            .weight(weight)
            .height(height)
            .clip(shape)
            .background(palette.keyShadow)
            .padding(bottom = 1.dp)
            .clip(shape)
            .background(bg),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = if (label.length <= 2) 12.sp else 9.5.sp,
            fontWeight = if (fn || enter) FontWeight.Medium else FontWeight.Normal,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Clip,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
        )
    }
}

@Composable
internal fun AppearancePinnedPreviewCard(
    settings: PadKeySettings,
    palette: ResolvedKeyboardPalette,
    previewMode: PreviewLayoutMode,
    onPreviewModeChange: (PreviewLayoutMode) -> Unit,
    editingLandscape: Boolean,
    onEditingLandscapeChange: (Boolean) -> Unit,
    activeProfile: SoftKeyboardOrientationProfile,
    effectivePreviewDark: Boolean,
    onSystemDarkOverrideChange: (Boolean?) -> Unit,
    showPhysicalBarPreview: Boolean,
    onShowPhysicalBarPreviewChange: (Boolean) -> Unit,
    kbModeForProfile: (SoftKeyboardOrientationProfile) -> PreviewLayoutMode,
    selectPreviewAndJump: (PreviewLayoutMode) -> Unit,
    scrollToAnchor: (String) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "实时预览",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                FilterChip(
                    selected = editingLandscape,
                    onClick = {
                        onEditingLandscapeChange(true)
                        if (previewMode == PreviewLayoutMode.SPLIT_ABC || previewMode == PreviewLayoutMode.FULL) {
                            onPreviewModeChange(kbModeForProfile(settings.softProfile(true)))
                        }
                    },
                    label = { Text("横屏") }
                )
                FilterChip(
                    selected = !editingLandscape,
                    onClick = {
                        onEditingLandscapeChange(false)
                        if (previewMode == PreviewLayoutMode.SPLIT_ABC || previewMode == PreviewLayoutMode.FULL) {
                            onPreviewModeChange(kbModeForProfile(settings.softProfile(false)))
                        }
                    },
                    label = { Text("竖屏") }
                )
                PreviewLayoutMode.entries.forEach { mode ->
                    FilterChip(
                        selected = previewMode == mode,
                        onClick = { selectPreviewAndJump(mode) },
                        label = { Text(mode.label) }
                    )
                }
                FilterChip(
                    selected = showPhysicalBarPreview,
                    onClick = {
                        val nextShowPhysicalBarPreview = !showPhysicalBarPreview
                        onShowPhysicalBarPreviewChange(nextShowPhysicalBarPreview)
                        if (nextShowPhysicalBarPreview) scrollToAnchor("THEME")
                    },
                    label = { Text("物理候选条") }
                )
                if (settings.kbThemeId == KeyboardThemePresets.ID_SYSTEM) {
                    FilterChip(
                        selected = !effectivePreviewDark,
                        onClick = { onSystemDarkOverrideChange(false) },
                        label = { Text("☀️ 浅色") }
                    )
                    FilterChip(
                        selected = effectivePreviewDark,
                        onClick = { onSystemDarkOverrideChange(true) },
                        label = { Text("🌙 深色") }
                    )
                }
                if (previewMode == PreviewLayoutMode.SPLIT_123) {
                    FilterChip(
                        selected = activeProfile.numpadLeft,
                        onClick = { AppPrefs.setSoftNumpadLeft(editingLandscape, !activeProfile.numpadLeft) },
                        label = { Text(if (activeProfile.numpadLeft) "⇄ 左九宫" else "⇄ 右九宫") }
                    )
                }
            }

            if (showPhysicalBarPreview) {
                // Physical keyboard Candidate Bar + Idle Floating Pill live preview
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(palette.keyCornerDp),
                        color = palette.panelBg,
                        border = BorderStroke(0.8.dp, palette.borderColor),
                        shadowElevation = 3.dp
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("中", fontSize = 11.sp, color = palette.subText)
                                Text("shi'|jian", fontSize = 12.sp, color = palette.keyText.copy(alpha = 0.9f))
                                Text(
                                    "物理键盘候选条",
                                    fontSize = 10.sp,
                                    color = palette.accentText,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(palette.accentBg)
                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                            HorizontalDivider(thickness = 0.5.dp, color = palette.borderColor)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    "1 时间",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.accentText,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(palette.accentBg)
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                                Text("2 事件", fontSize = 13.sp, color = palette.keyText, modifier = Modifier.padding(vertical = 2.dp))
                                Text("3 实践", fontSize = 13.sp, color = palette.keyText, modifier = Modifier.padding(vertical = 2.dp))
                                Text("4 史简", fontSize = 13.sp, color = palette.keyText, modifier = Modifier.padding(vertical = 2.dp))
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(13.dp),
                        color = palette.panelBg,
                        border = BorderStroke(1.dp, palette.borderColor),
                        shadowElevation = 3.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("‹", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = palette.subText)
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(palette.enterBg)
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text("中", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = palette.enterText)
                            }
                            Text(
                                "微胶囊",
                                fontSize = 11.sp,
                                color = palette.accentText,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(palette.accentBg)
                                    .padding(horizontal = 6.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }

            // Live Soft Keyboard / Clipboard / Symbol Preview (synced live with EVERY setting below!)
            LiveSoftKeyboardPreview(
                palette = palette,
                mode = previewMode,
                settings = settings,
                activeProfile = activeProfile,
                editingLandscape = editingLandscape
            )
        }
    }
}

@Composable
internal fun AppearanceClipboardCard(
    settings: PadKeySettings,
    previewMode: PreviewLayoutMode,
    onPreviewModeChange: (PreviewLayoutMode) -> Unit,
    editingLandscape: Boolean,
    onEditingLandscapeChange: (Boolean) -> Unit,
    sectionAnchors: SnapshotStateMap<String, Int>
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { sectionAnchors["CLIPBOARD"] = it.positionInParent().y.toInt() },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "剪贴板面板样式与交互",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                TextButton(onClick = { onPreviewModeChange(PreviewLayoutMode.CLIPBOARD) }) {
                    Text("预览剪贴板")
                }
            }

            SettingSwitchRow(
                title = "手机竖屏剪贴板默认展开全文预览",
                subtitle = "默认关闭保持紧凑列表（支持左右滑单条展开或收起全文预览）；切到「竖屏」预览可实时查看效果",
                checked = settings.phoneClipboardPreviewExpanded,
                onCheckedChange = {
                    AppPrefs.setPhoneClipboardPreviewExpanded(it)
                    onEditingLandscapeChange(false)
                    onPreviewModeChange(PreviewLayoutMode.CLIPBOARD)
                }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppearanceToolbarCard(
    settings: PadKeySettings,
    previewMode: PreviewLayoutMode,
    onPreviewModeChange: (PreviewLayoutMode) -> Unit,
    activeProfile: SoftKeyboardOrientationProfile,
    kbModeForProfile: (SoftKeyboardOrientationProfile) -> PreviewLayoutMode,
    sectionAnchors: SnapshotStateMap<String, Int>
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { sectionAnchors["TOOLBAR"] = it.positionInParent().y.toInt() },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "候选词微触控区与顶栏工具自定义",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                TextButton(onClick = { AppPrefs.resetSoftToolbarDefaults() }) {
                    Text("恢复顶栏默认")
                }
            }

            SettingSwitchRow(
                title = "分体键盘：候选词微触控区（连续滚动 + 序号提示）",
                subtitle = "大拇指滑选可视候选词、松手发送；左右边缘 ‹/› 连续顺滑滚动整条候选流；最右 ✕ 取消",
                checked = settings.enableCandidateTrackpad,
                onCheckedChange = {
                    AppPrefs.setEnableCandidateTrackpad(it)
                    onPreviewModeChange(PreviewLayoutMode.SPLIT_ABC)
                }
            )

            if (settings.enableCandidateTrackpad) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("微触控区停靠侧", style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !settings.candidateTrackpadOnLeft,
                            onClick = {
                                AppPrefs.setCandidateTrackpadOnLeft(false)
                                onPreviewModeChange(PreviewLayoutMode.SPLIT_ABC)
                            },
                            label = { Text("右侧（默认）") }
                        )
                        FilterChip(
                            selected = settings.candidateTrackpadOnLeft,
                            onClick = {
                                AppPrefs.setCandidateTrackpadOnLeft(true)
                                onPreviewModeChange(PreviewLayoutMode.SPLIT_ABC)
                            },
                            label = { Text("左侧") }
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("候选词微触控区宽度", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text(
                            text = "${settings.candidateTrackpadWidthDp} dp",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = settings.candidateTrackpadWidthDp.toFloat(),
                        onValueChange = {
                            AppPrefs.setCandidateTrackpadWidthDp(it.toInt())
                            onPreviewModeChange(PreviewLayoutMode.SPLIT_ABC)
                        },
                        valueRange = AppPrefs.MIN_CANDIDATE_TRACKPAD_WIDTH_DP.toFloat()..AppPrefs.MAX_CANDIDATE_TRACKPAD_WIDTH_DP.toFloat()
                    )
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("顶栏工具停靠位置", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text("控制分体键盘上方快捷按钮的排列方式", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0 to "靠左", 3 to "居中", 1 to "靠右", 2 to "左右分散").forEach { (align, label) ->
                        FilterChip(
                            selected = settings.softToolbarAlign == align,
                            onClick = {
                                AppPrefs.setSoftToolbarAlign(align)
                                if (previewMode == PreviewLayoutMode.CLIPBOARD || previewMode == PreviewLayoutMode.SYMBOL) {
                                    onPreviewModeChange(kbModeForProfile(activeProfile))
                                }
                            },
                            label = { Text(label) }
                        )
                    }
                }
            }

            Text(
                text = "顶栏按钮显隐与排序（改动实时反映在上方预览）",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            settings.softToolbarOrder.forEachIndexed { idx, id ->
                val item = SoftToolbarItem.fromId(id) ?: return@forEachIndexed
                val visible = id !in settings.softToolbarHidden
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "${idx + 1}. ${item.label}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            enabled = idx > 0,
                            onClick = { AppPrefs.moveSoftToolbarItem(id, -1) }
                        ) { Text("↑") }
                        TextButton(
                            enabled = idx < settings.softToolbarOrder.lastIndex,
                            onClick = { AppPrefs.moveSoftToolbarItem(id, +1) }
                        ) { Text("↓") }
                        Switch(
                            checked = visible,
                            onCheckedChange = { AppPrefs.setSoftToolbarItemVisible(id, it) }
                        )
                    }
                }
            }
        }
    }
}
