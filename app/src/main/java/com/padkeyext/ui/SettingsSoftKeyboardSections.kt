package com.padkeyext.ui

import android.content.res.Configuration
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.CursorGlideMode
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.prefs.PostDeleteMode
import com.padkeyext.data.prefs.SoftBottomKey
import com.padkeyext.data.prefs.SoftCapsLockMode
import com.padkeyext.data.prefs.SoftHapticStrength
import com.padkeyext.data.prefs.SoftLetterLongPressMode
import com.padkeyext.ime.KeyboardThemePresets
import com.padkeyext.ime.SoftHapticFeedback
import com.padkeyext.ime.SoftHapticKind
import kotlin.math.roundToInt

@Composable
private fun PreviewSpacebarGlyph(
    color: Color,
    widthDp: Int = 22
) {
    Canvas(
        modifier = Modifier
            .width(widthDp.dp)
            .height(5.dp)
    ) {
        val strokePx = 1.6.dp.toPx()
        val half = strokePx / 2f
        val path = Path().apply {
            moveTo(half, half)
            lineTo(half, size.height - half)
            lineTo(size.width - half, size.height - half)
            lineTo(size.width - half, half)
        }
        drawPath(
            path = path,
            color = color.copy(alpha = 0.8f),
            style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

@Composable
private fun TabletSoftLivePreview(settings: PadKeySettings) {
    val palette = KeyboardThemePresets.resolve(settings, isSystemInDarkTheme())
    val land = settings.landscapeSoftProfile
    val layout = settings.effectiveChineseKeyLayout(isLandscape = true)
    val keyH = when (land.heightLevel) {
        0 -> 18.dp
        2 -> 24.dp
        else -> 21.dp
    }
    val halfPct = land.splitHalfPercent.coerceIn(AppPrefs.MIN_SPLIT_HALF_PERCENT, AppPrefs.MAX_SPLIT_HALF_PERCENT)
    val halfWeight = halfPct / 100f
    val gapWeight = (1f - halfWeight * 2f).coerceAtLeast(0.08f)

    @Composable
    fun RowScope.MiniKey(label: String, weight: Float = 1f, isFn: Boolean = false, isEnter: Boolean = false, isSpace: Boolean = false, sub: String = "") {
        Box(
            modifier = Modifier
                .weight(weight)
                .height(keyH)
                .clip(RoundedCornerShape((palette.keyCornerDp.value * 0.55f).dp))
                .background(when { isEnter -> palette.enterBg; isFn -> palette.fnBg; else -> palette.keyBg }),
            contentAlignment = Alignment.Center
        ) {
            if (isSpace && settings.softSpacebarGraphic) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    PreviewSpacebarGlyph(color = palette.keyText, widthDp = 18)
                    if (sub.isNotEmpty()) {
                        Text(sub, fontSize = 7.sp, color = palette.subText, maxLines = 1, style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
                    }
                }
            } else {
                Text(
                    text = if (sub.isNotEmpty()) "$label·$sub" else label,
                    fontSize = if (label.length >= 3) 8.sp else 9.sp,
                    color = when { isEnter -> palette.enterText; isFn -> palette.fnText; else -> palette.keyText },
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            }
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("横屏键盘实时预览", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    text = "${if (land.splitEnabled) "分体 ${halfPct}%" else "合拢全宽"} · ${layout.label}${if (layout in setOf(ChineseKeyLayout.COMPACT_14, ChineseKeyLayout.COMPACT_18) && land.compactLeftSymbolRail) " · 左侧符号栏" else ""}${if (land.pinnedPinyinRow) " · 独立拼音行" else ""}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.panelBg)
                    .padding(7.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // Top bar preview (candidates + optional micro-trackpad)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (land.splitEnabled && land.enableCandidateTrackpad && land.candidateTrackpadOnLeft) {
                        Box(
                            modifier = Modifier
                                .weight(halfWeight)
                                .height(20.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(palette.accentBg)
                                .border(0.8.dp, palette.enterBg, RoundedCornerShape(6.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("‹ 滑选微触控 ›", fontSize = 8.5.sp, color = palette.accentText, style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
                        }
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(20.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(palette.pillBg)
                            .padding(horizontal = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("你好", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = palette.accentText, style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
                        Text("泥嚎", fontSize = 9.sp, color = palette.pillText, style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
                        Text("霓虹", fontSize = 9.sp, color = palette.pillText, style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
                    }
                    if (land.splitEnabled && land.enableCandidateTrackpad && !land.candidateTrackpadOnLeft) {
                        Box(
                            modifier = Modifier
                                .weight(halfWeight)
                                .height(20.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(palette.accentBg)
                                .border(0.8.dp, palette.enterBg, RoundedCornerShape(6.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("‹ 滑选微触控 ›", fontSize = 8.5.sp, color = palette.accentText, style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
                        }
                    }
                }

                if (land.splitEnabled) {
                    val showLeftRail = land.compactLeftSymbolRail &&
                        layout in setOf(ChineseKeyLayout.COMPACT_14, ChineseKeyLayout.COMPACT_18)
                    val leftRow1 = when (layout) {
                        ChineseKeyLayout.QWERTY_26 -> listOf("Q", "W", "E", "R", "T", "Y")
                        ChineseKeyLayout.COMPACT_18 -> if (showLeftRail) listOf("，", "QW", "E", "RT", "Y") else listOf("QW", "E", "RT", "Y")
                        ChineseKeyLayout.COMPACT_14 -> if (showLeftRail) listOf("，", "QW", "ER", "TY") else listOf("QW", "ER", "TY")
                        ChineseKeyLayout.T9_9 -> listOf("，", "@", "ABC", "DEF")
                    }
                    val leftRow2 = when (layout) {
                        ChineseKeyLayout.QWERTY_26 -> listOf("A", "S", "D", "F", "G")
                        ChineseKeyLayout.COMPACT_18 -> if (showLeftRail) listOf("。", "A", "SD", "FG", "H") else listOf("A", "SD", "FG", "H")
                        ChineseKeyLayout.COMPACT_14 -> if (showLeftRail) listOf("。", "AS", "DF", "GH") else listOf("AS", "DF", "GH")
                        ChineseKeyLayout.T9_9 -> listOf("。", "GHI", "JKL", "MNO")
                    }
                    val rightRow1 = when (layout) {
                        ChineseKeyLayout.QWERTY_26 -> listOf("T", "Y", "U", "I", "O", "P")
                        ChineseKeyLayout.COMPACT_18 -> listOf("RT", "Y", "U", "I", "OP")
                        ChineseKeyLayout.COMPACT_14 -> listOf("TY", "UI", "OP")
                        ChineseKeyLayout.T9_9 -> listOf("@", "ABC", "DEF", "⌫")
                    }
                    val rightRow2 = when (layout) {
                        ChineseKeyLayout.QWERTY_26 -> listOf("G", "H", "J", "K", "L")
                        ChineseKeyLayout.COMPACT_18 -> listOf("FG", "H", "JK", "L")
                        ChineseKeyLayout.COMPACT_14 -> listOf("GH", "JK", "L")
                        ChineseKeyLayout.T9_9 -> listOf("GHI", "JKL", "MNO", "，")
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                        Column(Modifier.weight(halfWeight), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                leftRow1.forEachIndexed { i, k ->
                                    MiniKey(k, weight = if (showLeftRail && i == 0) 0.78f else 1f, isFn = (layout == ChineseKeyLayout.T9_9 || showLeftRail) && i == 0)
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                leftRow2.forEachIndexed { i, k ->
                                    MiniKey(k, weight = if (showLeftRail && i == 0) 0.78f else 1f, isFn = (layout == ChineseKeyLayout.T9_9 || showLeftRail) && i == 0)
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                MiniKey("符", 1f, isFn = true)
                                MiniKey("123", 1.1f, isFn = true)
                                MiniKey("空格", 2.4f, isSpace = true, sub = if (settings.enableSplitSpaceSelect && !settings.splitSpaceSelectOnRight) "选区" else "")
                            }
                        }
                        Spacer(Modifier.weight(gapWeight))
                        Column(Modifier.weight(halfWeight), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                rightRow1.forEachIndexed { i, k -> MiniKey(k, isFn = layout == ChineseKeyLayout.T9_9 && i == 3) }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                rightRow2.forEachIndexed { i, k -> MiniKey(k, isFn = layout == ChineseKeyLayout.T9_9 && i == 3) }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                MiniKey("空格", 2.1f, isSpace = true, sub = if (settings.enableSplitSpaceSelect && settings.splitSpaceSelectOnRight) "选区" else "")
                                MiniKey("中", 1f, isFn = true)
                                MiniKey("↵", 1.1f, isEnter = true)
                            }
                        }
                    }
                } else {
                    if (land.showNumberRow && layout != ChineseKeyLayout.T9_9) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0").forEach { MiniKey(it) }
                        }
                    }
                    val showLeftRail = land.compactLeftSymbolRail &&
                        layout in setOf(ChineseKeyLayout.COMPACT_14, ChineseKeyLayout.COMPACT_18)
                    val fullRow1 = when (layout) {
                        ChineseKeyLayout.QWERTY_26 -> listOf("Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P")
                        ChineseKeyLayout.COMPACT_18 -> if (showLeftRail) listOf("，", "QW", "E", "RT", "Y", "U", "I", "OP") else listOf("QW", "E", "RT", "Y", "U", "I", "OP")
                        ChineseKeyLayout.COMPACT_14 -> if (showLeftRail) listOf("，", "QW", "ER", "TY", "UI", "OP") else listOf("QW", "ER", "TY", "UI", "OP")
                        ChineseKeyLayout.T9_9 -> listOf("，", "@", "ABC", "DEF", "⌫")
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        fullRow1.forEachIndexed { i, k ->
                            MiniKey(k, weight = if (showLeftRail && i == 0) 0.78f else 1f, isFn = (layout == ChineseKeyLayout.T9_9 || showLeftRail) && i == 0)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        val bottomOrder = SoftBottomKey.normalizeOrder(land.bottomRowOrder)
                            .filterNot { it in land.bottomRowHidden }
                        bottomOrder.forEach { keyId ->
                            when (keyId) {
                                SoftBottomKey.SYMBOL.id -> MiniKey("符", 1.1f, isFn = true)
                                SoftBottomKey.NUM123.id -> MiniKey("123", 1.2f, isFn = true)
                                SoftBottomKey.COMMA.id -> MiniKey("，", 0.8f)
                                SoftBottomKey.SPACE.id -> MiniKey("空格", 3.4f, isSpace = true)
                                SoftBottomKey.PERIOD.id -> MiniKey("。", 0.8f)
                                SoftBottomKey.LANG.id -> MiniKey("中/EN", 1.3f, isFn = true)
                                SoftBottomKey.ENTER.id -> MiniKey("↵", 1.3f, isEnter = true)
                            }
                        }
                    }
                }
                if (land.bottomChinEnabled && !land.floating) {
                    val previewChinH = (land.bottomChinHeightDp * 0.42f).dp.coerceIn(10.dp, 24.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(previewChinH)
                            .padding(horizontal = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("切换键盘", fontSize = 8.sp, color = palette.subText, style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
                        if (settings.cursorGlideMode == CursorGlideMode.BOTTOM_BAR) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 14.dp)
                                    .height(10.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(palette.accentBg.copy(alpha = 0.8f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("◀ 光标条 ▶", fontSize = 7.sp, color = palette.accentText, style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
                            }
                        }
                        Text(
                            if (settings.cursorGlideMode == CursorGlideMode.BOTTOM_BAR) "剪贴板" else "底部抬高栏 ${land.bottomChinHeightDp}dp",
                            fontSize = 8.sp,
                            color = palette.subText,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PhoneSoftLivePreview(settings: PadKeySettings) {
    val palette = KeyboardThemePresets.resolve(settings, isSystemInDarkTheme())
    val port = settings.portraitSoftProfile
    val layout = settings.effectiveChineseKeyLayout(isLandscape = false)
    val keyH = when (port.heightLevel) {
        0 -> 19.dp
        2 -> 25.dp
        else -> 22.dp
    }
    val bottomOrder = SoftBottomKey.normalizeOrder(port.bottomRowOrder).filterNot { it in port.bottomRowHidden }

    @Composable
    fun RowScope.MiniPhoneKey(label: String, weight: Float = 1f, isFn: Boolean = false, isEnter: Boolean = false, isSpace: Boolean = false) {
        Box(
            modifier = Modifier
                .weight(weight)
                .height(keyH)
                .clip(RoundedCornerShape((palette.keyCornerDp.value * 0.55f).dp))
                .background(when { isEnter -> palette.enterBg; isFn -> palette.fnBg; else -> palette.keyBg }),
            contentAlignment = Alignment.Center
        ) {
            if (isSpace && settings.softSpacebarGraphic) {
                PreviewSpacebarGlyph(color = palette.keyText, widthDp = 20)
            } else {
                Text(
                    text = label,
                    fontSize = if (label.length >= 3) 8.sp else 9.5.sp,
                    color = when { isEnter -> palette.enterText; isFn -> palette.fnText; else -> palette.keyText },
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            }
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("竖屏键盘实时预览", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    text = "${layout.label}${if (layout in setOf(ChineseKeyLayout.COMPACT_14, ChineseKeyLayout.COMPACT_18) && port.compactLeftSymbolRail) " · 左侧符号栏" else ""}${if (port.showNumberRow && layout != ChineseKeyLayout.T9_9) " · 5行" else " · 4行"}${if (port.pinnedPinyinRow) " · 独立拼音行" else ""}${if (port.bottomChinEnabled) " · 垫高 ${port.bottomChinHeightDp}dp" else ""}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.panelBg)
                    .padding(7.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                if (port.showNumberRow && layout != ChineseKeyLayout.T9_9) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0").forEach { MiniPhoneKey(it) }
                    }
                }
                val showLeftRail = port.compactLeftSymbolRail &&
                    layout in setOf(ChineseKeyLayout.COMPACT_14, ChineseKeyLayout.COMPACT_18)
                val r1 = when (layout) {
                    ChineseKeyLayout.QWERTY_26 -> listOf("Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P")
                    ChineseKeyLayout.COMPACT_18 -> if (showLeftRail) listOf("，", "QW", "E", "RT", "Y", "U", "I", "OP") else listOf("QW", "E", "RT", "Y", "U", "I", "OP")
                    ChineseKeyLayout.COMPACT_14 -> if (showLeftRail) listOf("，", "QW", "ER", "TY", "UI", "OP") else listOf("QW", "ER", "TY", "UI", "OP")
                    ChineseKeyLayout.T9_9 -> listOf("，", "@ /", "ABC", "DEF", "⌫")
                }
                val r2 = when (layout) {
                    ChineseKeyLayout.QWERTY_26 -> listOf("A", "S", "D", "F", "G", "H", "J", "K", "L")
                    ChineseKeyLayout.COMPACT_18 -> if (showLeftRail) listOf("。", "A", "SD", "FG", "H", "JK", "L") else listOf("A", "SD", "FG", "H", "JK", "L")
                    ChineseKeyLayout.COMPACT_14 -> if (showLeftRail) listOf("。", "AS", "DF", "GH", "JK", "L") else listOf("AS", "DF", "GH", "JK", "L")
                    ChineseKeyLayout.T9_9 -> listOf("。", "GHI", "JKL", "MNO", "重输")
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    r1.forEachIndexed { i, k ->
                        MiniPhoneKey(
                            k,
                            weight = if (showLeftRail && i == 0) 0.78f else 1f,
                            isFn = (layout == ChineseKeyLayout.T9_9 && (i == 0 || i == 4)) || (showLeftRail && i == 0)
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    r2.forEachIndexed { i, k ->
                        MiniPhoneKey(
                            k,
                            weight = if (showLeftRail && i == 0) 0.78f else 1f,
                            isFn = (layout == ChineseKeyLayout.T9_9 && (i == 0 || i == 4)) || (showLeftRail && i == 0)
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    bottomOrder.forEach { keyId ->
                        when (keyId) {
                            SoftBottomKey.SYMBOL.id -> MiniPhoneKey("符", 1.1f, isFn = true)
                            SoftBottomKey.NUM123.id -> MiniPhoneKey("123", 1.2f, isFn = true)
                            SoftBottomKey.COMMA.id -> MiniPhoneKey("，", 0.8f)
                            SoftBottomKey.SPACE.id -> MiniPhoneKey("空格", 3.2f, isSpace = true)
                            SoftBottomKey.PERIOD.id -> MiniPhoneKey("。", 0.8f)
                            SoftBottomKey.LANG.id -> MiniPhoneKey("中/EN", 1.3f, isFn = true)
                            SoftBottomKey.ENTER.id -> MiniPhoneKey("↵", 1.3f, isEnter = true)
                        }
                    }
                }
                if (port.bottomChinEnabled) {
                    val previewChinH = (port.bottomChinHeightDp * 0.42f).dp.coerceIn(10.dp, 26.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(previewChinH)
                            .padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("切换键盘", fontSize = 8.sp, color = palette.subText, style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
                        if (settings.cursorGlideMode == CursorGlideMode.BOTTOM_BAR) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 8.dp)
                                    .height(10.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(palette.accentBg.copy(alpha = 0.8f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("◀ 光标条 ▶", fontSize = 7.sp, color = palette.accentText, style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
                            }
                        }
                        Text(
                            if (settings.cursorGlideMode == CursorGlideMode.BOTTOM_BAR) "剪贴板" else "底部防误触垫高",
                            fontSize = 8.sp,
                            color = palette.subText,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                    }
                } else if (settings.cursorGlideMode == CursorGlideMode.BOTTOM_BAR) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(14.dp)
                            .padding(horizontal = 24.dp, vertical = 2.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(palette.accentBg.copy(alpha = 0.8f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("◀ 底部长条光标 ▶", fontSize = 7.sp, color = palette.accentText, style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
                    }
                }
            }
        }
    }
}

/* ---------------------------------------------------------------------------------------------
 * LAYOUT TAB — soft-keyboard orientation-independent layout, split, floating, chin & bottom row.
 * GESTURES TAB — flick/long-press, caps lock, post-delete, cursor glide, haptics & touch guard.
 * ------------------------------------------------------------------------------------------- */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsSoftKeyboardLayoutSection(settings: PadKeySettings) {
    val config = LocalConfiguration.current
    val isWideScreen = config.screenWidthDp >= 640
    var editingLandscape by remember { mutableStateOf(config.orientation == Configuration.ORIENTATION_LANDSCAPE) }

    val profile = if (editingLandscape) settings.landscapeSoftProfile else settings.portraitSoftProfile
    val activeLayout = settings.effectiveChineseKeyLayout(isLandscape = editingLandscape)
    val isCompact14Or18 = activeLayout in setOf(ChineseKeyLayout.COMPACT_14, ChineseKeyLayout.COMPACT_18)
    val chinActions = listOf(
        AppPrefs.CHIN_ACTION_CLIPBOARD to "剪贴板",
        AppPrefs.CHIN_ACTION_EMOJI to "表情",
        AppPrefs.CHIN_ACTION_SYMBOL to "符号",
        AppPrefs.CHIN_ACTION_EDIT to "编辑",
        AppPrefs.CHIN_ACTION_NONE to "无"
    )

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // ───────────────────────────── CARD 1 · 竖屏 / 横屏独立布局 ─────────────────────────────
        SoftKeyboardHubCard {
            SoftKeyboardSectionHeader(
                title = "竖屏 / 横屏独立布局",
                badge = if (editingLandscape) "横屏独立" else "竖屏独立",
                subtitle = "竖屏与横屏各自保存布局、高度、分体与垫高设置，旋转屏幕后自动切换"
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !editingLandscape,
                    onClick = { editingLandscape = false },
                    label = { Text("竖屏") }
                )
                FilterChip(
                    selected = editingLandscape,
                    onClick = { editingLandscape = true },
                    label = { Text("横屏") }
                )
            }
            Text(
                text = "正在编辑：${if (editingLandscape) "横屏" else "竖屏"} · 下方布局、高度、数字行与垫高开关仅写入该方向配置",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (editingLandscape) {
                TabletSoftLivePreview(settings = settings)
            } else {
                PhoneSoftLivePreview(settings = settings)
            }
            HorizontalDivider(thickness = 0.5.dp)
            Text("中文按键布局（竖屏 / 横屏独立）", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ChineseKeyLayout.entries.forEach { layout ->
                    FilterChip(
                        selected = activeLayout == layout,
                        onClick = { AppPrefs.setChineseKeyLayout(isLandscape = editingLandscape, layout = layout) },
                        label = { Text(layout.label) }
                    )
                }
            }
            Text(
                text = softLayoutDescription(activeLayout, editingLandscape),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (isCompact14Or18) {
                SettingSwitchRow(
                    title = "${if (editingLandscape) "横屏" else "竖屏"} 14 / 18 键左侧快捷符号栏",
                    subtitle = "在 14 键与 18 键左侧显示高频标点竖栏，上方预览会同步更新",
                    checked = profile.compactLeftSymbolRail,
                    onCheckedChange = { AppPrefs.setCompactLeftSymbolRail(isLandscape = editingLandscape, enabled = it) }
                )
            }
            HorizontalDivider(thickness = 0.5.dp)
            SettingSwitchRow(
                title = "${if (editingLandscape) "横屏" else "竖屏"}开启拇指分体键盘",
                subtitle = "26 / 18 / 14 / 九键均支持左右分体并可调单侧宽度（大屏或横屏生效）",
                checked = profile.splitEnabled,
                onCheckedChange = { AppPrefs.setSoftSplitEnabled(isLandscape = editingLandscape, enabled = it) }
            )
            if (profile.splitEnabled) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "单侧核心 5 键宽度：${profile.splitHalfPercent}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = profile.splitHalfPercent.toFloat(),
                        onValueChange = { AppPrefs.setSoftSplitHalfPercent(isLandscape = editingLandscape, percent = it.roundToInt()) },
                        valueRange = AppPrefs.MIN_SPLIT_HALF_PERCENT.toFloat()..AppPrefs.MAX_SPLIT_HALF_PERCENT.toFloat()
                    )
                    SettingSwitchRow(
                        title = "等宽 5-5-5 外扩重复键（Y / T / B · 横竖屏共用）",
                        subtitle = "开启时在中间空白区等宽外扩双手共用键，不压缩也不偏移任何主键位；关闭为纯 5-5-5（仅留 G/V）",
                        checked = settings.splitRepeatExtraMidlineKeys,
                        onCheckedChange = { AppPrefs.setSplitRepeatExtraMidlineKeys(it) }
                    )
                    Text(
                        text = "分体垂直抬升高度（横竖屏共用）：${settings.splitVerticalRaiseDp} dp（双手捧握可上移至中下部，不硌掌心）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = settings.splitVerticalRaiseDp.toFloat(),
                        onValueChange = { AppPrefs.setSplitVerticalRaiseDp(it.roundToInt()) },
                        valueRange = 0f..160f
                    )
                }
            }
            Text("键盘高度", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0 to "紧凑", 1 to "标准", 2 to "舒适").forEach { (lvl, lbl) ->
                    FilterChip(
                        selected = profile.heightLevel == lvl,
                        onClick = { AppPrefs.setSoftHeightLevel(isLandscape = editingLandscape, level = lvl) },
                        label = { Text(lbl) }
                    )
                }
            }
            if (isWideScreen || editingLandscape) {
                SettingSwitchRow(
                    title = "123 九宫格放左侧",
                    subtitle = "宽屏 / 横屏下切换数字九宫格在左侧或右侧（另一侧为符号区）",
                    checked = profile.numpadLeft,
                    onCheckedChange = { AppPrefs.setSoftNumpadLeft(isLandscape = editingLandscape, left = it) }
                )
            }
            HorizontalDivider(thickness = 0.5.dp)
            SettingSwitchRow(
                title = "单手悬浮小键盘",
                subtitle = "开启后该方向键盘变为可拖拽的悬浮迷你键盘（单指单手输入）",
                checked = profile.floating,
                onCheckedChange = { AppPrefs.setSoftFloating(isLandscape = editingLandscape, floating = it) }
            )
            if (profile.floating) {
                Text("悬浮宽度（横竖屏共用）", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0 to "窄(310dp)", 1 to "中(360dp)", 2 to "宽(420dp)").forEach { (lvl, lbl) ->
                        FilterChip(
                            selected = settings.softFloatingWidthLevel == lvl,
                            onClick = { AppPrefs.setSoftFloatingWidthLevel(lvl) },
                            label = { Text(lbl) }
                        )
                    }
                }
                Column {
                    Text(
                        text = "悬浮不透明度（横竖屏共用）：${settings.softFloatingOpacityPercent}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = settings.softFloatingOpacityPercent.toFloat(),
                        onValueChange = { AppPrefs.setSoftFloatingOpacityPercent(it.roundToInt()) },
                        valueRange = AppPrefs.MIN_FLOATING_OPACITY_PERCENT.toFloat()..AppPrefs.MAX_FLOATING_OPACITY_PERCENT.toFloat()
                    )
                }
            }
            if (profile.splitEnabled || isWideScreen || editingLandscape) {
                HorizontalDivider(thickness = 0.5.dp)
                Text("候选栏微触控（${if (editingLandscape) "横屏独立" else "竖屏独立"}）", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                SettingSwitchRow(
                    title = "候选栏微触控选词条",
                    subtitle = "分体或宽屏打字时拇指直接滑选候选词，无需抬手点顶部",
                    checked = profile.enableCandidateTrackpad,
                    onCheckedChange = { AppPrefs.setEnableCandidateTrackpad(editingLandscape, it) }
                )
                if (profile.enableCandidateTrackpad) {
                    SettingSwitchRow(
                        title = "微触控条放左侧",
                        subtitle = "左手习惯用户可移到左侧拇指区",
                        checked = profile.candidateTrackpadOnLeft,
                        onCheckedChange = { AppPrefs.setCandidateTrackpadOnLeft(editingLandscape, it) }
                    )
                    Text(
                        text = "微触控条宽度：${profile.candidateTrackpadWidthDp} dp",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = profile.candidateTrackpadWidthDp.toFloat(),
                        onValueChange = { AppPrefs.setCandidateTrackpadWidthDp(editingLandscape, it.roundToInt()) },
                        valueRange = AppPrefs.MIN_CANDIDATE_TRACKPAD_WIDTH_DP.toFloat()..AppPrefs.MAX_CANDIDATE_TRACKPAD_WIDTH_DP.toFloat()
                    )
                }
            }
        }

        // ───────────────────────────── CARD 2 · 本方向数字行、拼音行与垫高 ─────────────────────────────
        SoftKeyboardHubCard {
            SoftKeyboardSectionHeader(
                title = "本方向数字行、拼音行与垫高",
                badge = if (editingLandscape) "横屏独立保存" else "竖屏独立保存",
                subtitle = "数字行、独立拼音行、底部垫高条按横/竖屏分别保存，横屏不再挤占屏幕"
            )
            if (activeLayout != ChineseKeyLayout.T9_9 && !profile.splitEnabled) {
                SettingSwitchRow(
                    title = "顶部独立数字行",
                    subtitle = "在合拢 26 / 18 / 14 键上方常驻 1–0 数字行（${if (editingLandscape) "仅横屏" else "仅竖屏"}）",
                    checked = profile.showNumberRow,
                    onCheckedChange = { AppPrefs.setSoftShowNumberRow(editingLandscape, it) }
                )
            }
            SettingSwitchRow(
                title = "拼音候选条：拼音单独顶出一行",
                subtitle = "开启后在候选条上方独立占一行显示拼音，不遮挡输入框（${if (editingLandscape) "仅横屏" else "仅竖屏"}）",
                checked = profile.pinnedPinyinRow,
                onCheckedChange = { AppPrefs.setSoftPinnedPinyinRow(isLandscape = editingLandscape, enabled = it) }
            )
            SettingSwitchRow(
                title = "底部快捷垫高条",
                subtitle = "抬高键盘防误触底部手势条，支持切换输入法、快捷入口与底部长条光标（${if (editingLandscape) "仅横屏" else "仅竖屏"}）",
                checked = profile.bottomChinEnabled,
                onCheckedChange = { AppPrefs.setSoftKeyboardBottomChinEnabled(editingLandscape, it) }
            )
            if (profile.bottomChinEnabled) {
                Text(
                    text = "垫高条高度：${profile.bottomChinHeightDp} dp",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = profile.bottomChinHeightDp.toFloat(),
                    onValueChange = { AppPrefs.setSoftKeyboardBottomChinHeightDp(editingLandscape, it.roundToInt()) },
                    valueRange = AppPrefs.MIN_BOTTOM_CHIN_HEIGHT_DP.toFloat()..AppPrefs.MAX_BOTTOM_CHIN_HEIGHT_DP.toFloat()
                )
                Text(
                    text = "底栏两侧避让间隔：${profile.bottomChinHorizontalPaddingDp} dp（主键盘/剪贴板/符号面板同步）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = profile.bottomChinHorizontalPaddingDp.toFloat(),
                    onValueChange = { AppPrefs.setSoftBottomChinHorizontalPaddingDp(editingLandscape, it.roundToInt()) },
                    valueRange = AppPrefs.MIN_BOTTOM_CHIN_HORIZ_PADDING_DP.toFloat()..AppPrefs.MAX_BOTTOM_CHIN_HORIZ_PADDING_DP.toFloat()
                )
                Text("底栏右侧快捷入口（横竖屏共用）", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    chinActions.forEach { (action, label) ->
                        FilterChip(
                            selected = settings.softBottomChinRightAction == action,
                            onClick = { AppPrefs.setSoftBottomChinRightAction(action) },
                            label = { Text(label) }
                        )
                    }
                }
            }
        }

        if (!profile.splitEnabled) {
            SoftBottomRowOrderCard(
                settings = settings,
                isLandscape = editingLandscape,
                subtitle = "调整合拢 26 / 18 / 14 键底行按键顺序与显示隐藏（${if (editingLandscape) "横屏独立" else "竖屏独立"}）"
            )
        }

        SoftLayoutJsonShareCard(settings = settings)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsSoftKeyboardGesturesSection(settings: PadKeySettings) {
    val context = LocalContext.current
    val view = LocalView.current
    val config = LocalConfiguration.current
    val isLandscapeNow = config.orientation == Configuration.ORIENTATION_LANDSCAPE
    val activeLayout = settings.effectiveChineseKeyLayout(isLandscape = isLandscapeNow)
    val anySplitEnabled = settings.landscapeSoftProfile.splitEnabled || settings.portraitSoftProfile.splitEnabled

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // ───────────────────────────── CARD 1 · 按键与编辑手势 ─────────────────────────────
        SoftKeyboardHubCard {
            SoftKeyboardSectionHeader(
                title = "按键与编辑手势",
                subtitle = "上滑、长按、大小写、退格修正与滑移光标手感"
            )
            SettingSwitchRow(
                title = "按键上滑快捷输入",
                subtitle = "轻上滑键帽直接输出顶角符号或自定义内容",
                checked = settings.enableFlickUpSubLabel,
                onCheckedChange = { AppPrefs.setEnableFlickUpSubLabel(it) }
            )
            HorizontalDivider(thickness = 0.5.dp)
            Text("字母键长按行为（26键）", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SoftLetterLongPressMode.entries.forEach { mode ->
                    FilterChip(
                        selected = settings.softLetterLongPressMode == mode,
                        onClick = { AppPrefs.setSoftLetterLongPressMode(mode) },
                        label = { Text(mode.label) }
                    )
                }
            }
            Text(
                text = when (settings.softLetterLongPressMode) {
                    SoftLetterLongPressMode.SUB_SYMBOL -> "长按字母键输出顶角数字/符号（与上滑互不影响）"
                    SoftLetterLongPressMode.UPPERCASE_LETTER -> "长按任意字母键直接输出对应大写字母（中文下无需切 Shift），上滑仍出顶角符号"
                    SoftLetterLongPressMode.POPUP_PICKER -> "长按弹出浮窗：默认松手输出顶角符号，手指微滑切换对应大写字母"
                    SoftLetterLongPressMode.OFF -> "关闭字母键长按输出，仅保留上滑手势"
                },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Column {
                Text(
                    text = "长按触发延时：${settings.softLongPressDelayMs} ms（${AppPrefs.MIN_SOFT_LONG_PRESS_DELAY_MS}–${AppPrefs.MAX_SOFT_LONG_PRESS_DELAY_MS} ms）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = settings.softLongPressDelayMs.toFloat(),
                    onValueChange = { AppPrefs.setSoftLongPressDelayMs(it.roundToInt()) },
                    valueRange = AppPrefs.MIN_SOFT_LONG_PRESS_DELAY_MS.toFloat()..AppPrefs.MAX_SOFT_LONG_PRESS_DELAY_MS.toFloat()
                )
                Text(
                    text = "调小更灵敏、调大更防误触；软键盘长按/上滑与退格连删共用该延时",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            HorizontalDivider(thickness = 0.5.dp)
            Text("大写锁定开启方式", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SoftCapsLockMode.entries.forEach { mode ->
                    FilterChip(
                        selected = settings.softCapsLockMode == mode,
                        onClick = { AppPrefs.setSoftCapsLockMode(mode) },
                        label = { Text(mode.label) }
                    )
                }
            }
            SettingSwitchRow(
                title = "中文模式单击 Shift 进入连续大写",
                subtitle = "开启后中文输入时点一下 Shift 直接连续输大写字母，再点退出；英文模式仍保持单击单字大写",
                checked = settings.cnShiftSingleTapCapsLock,
                onCheckedChange = { AppPrefs.setCnShiftSingleTapCapsLock(it) }
            )
            HorizontalDivider(thickness = 0.5.dp)
            Text("退格删字后行为（软键盘）", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PostDeleteMode.entries.forEach { mode ->
                    FilterChip(
                        selected = settings.softPostDeleteMode == mode,
                        onClick = { AppPrefs.setPostDeleteMode(isSoft = true, mode = mode) },
                        label = { Text(mode.label) }
                    )
                }
            }
            Text(
                text = when (settings.softPostDeleteMode) {
                    PostDeleteMode.OFF -> "仅逐字删除，不弹替换候选"
                    PostDeleteMode.CANDIDATES_ONLY -> "单字（含 d 等不完全拼写）出同声母/同音候选；多字出切词/换词候选"
                    PostDeleteMode.RESTORE_PINYIN -> "刚打完的词或单字母误选（如 l→乐）按退格直接还原回拼音重改"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "外接键盘的删除后改选请前往「外接键盘」页独立配置",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            HorizontalDivider(thickness = 0.5.dp)
            Text("滑移光标触发范围", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CursorGlideMode.entries.forEach { mode ->
                    FilterChip(
                        selected = settings.cursorGlideMode == mode,
                        onClick = { AppPrefs.setCursorGlideMode(mode) },
                        label = { Text(mode.label) }
                    )
                }
            }
            Text(
                text = when (settings.cursorGlideMode) {
                    CursorGlideMode.FULL_KEYBOARD ->
                        "在主字母区与空格键均可横向滑移光标（触发后自由上下左右跨行）。注意：主字母区滑移光标与快速手写互斥，后续使用叠写手写可切换为「底部长条」或「仅空格键」。"
                    CursorGlideMode.BOTTOM_BAR ->
                        "在底部垫高条中间长条区域左右/上下滑动精调光标（轻点左右两端可单字微调），不占主字母区，与快速手写完全兼容。"
                    CursorGlideMode.SPACE_ONLY ->
                        "仅在空格键左右滑动移动光标，不占主字母区，与快速手写完全兼容。"
                    CursorGlideMode.OFF ->
                        "已关闭滑移光标手势（空格长按触控板仍可按需使用）。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (settings.cursorGlideMode == CursorGlideMode.FULL_KEYBOARD) {
                Column {
                    Text(
                        text = "全键盘触发距离：${settings.cursorGlideTriggerDp} dp（触发后自由上下左右跨行）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = settings.cursorGlideTriggerDp.toFloat(),
                        onValueChange = { AppPrefs.setCursorGlideTriggerDp(it.roundToInt()) },
                        valueRange = AppPrefs.MIN_CURSOR_GLIDE_TRIGGER_DP.toFloat()..AppPrefs.MAX_CURSOR_GLIDE_TRIGGER_DP.toFloat()
                    )
                }
            }
            HorizontalDivider(thickness = 0.5.dp)
            AnimatedVisibility(visible = anySplitEnabled) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingSwitchRow(
                        title = "分体双空格分工（一侧移光标、一侧 2D 选区）",
                        subtitle = "无需按住 Shift，用指定侧空格直接滑选跨行文本",
                        checked = settings.enableSplitSpaceSelect,
                        onCheckedChange = { AppPrefs.setEnableSplitSpaceSelect(it) }
                    )
                    if (settings.enableSplitSpaceSelect) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = !settings.splitSpaceSelectOnRight,
                                onClick = { AppPrefs.setSplitSpaceSelectOnRight(false) },
                                label = { Text("左空格选区") }
                            )
                            FilterChip(
                                selected = settings.splitSpaceSelectOnRight,
                                onClick = { AppPrefs.setSplitSpaceSelectOnRight(true) },
                                label = { Text("右空格选区") }
                            )
                        }
                    }
                }
            }
            SettingSwitchRow(
                title = "按住 Shift + 拖动 2D 跨行选区",
                subtitle = "适合平板双手快速框选文字",
                checked = settings.enableShiftRightSwipeSelect,
                onCheckedChange = { AppPrefs.setEnableShiftRightSwipeSelect(it) }
            )
        }

        // 逐键自定义上滑 / 长按内容（随当前方向的中文布局同步）
        SoftKeyFlickEditorCard(settings = settings, activeLayout = activeLayout)

        // ───────────────────────────── CARD 2 · 触感与触控纠偏 ─────────────────────────────
        SoftKeyboardHubCard {
            SoftKeyboardSectionHeader(
                title = "触感与触控纠偏",
                subtitle = "分级线性马达、分场景震动与落点校准"
            )
            SettingSwitchRow(
                title = "按键震动反馈（线性马达分级调校）",
                subtitle = "区分字符轻点、退格/功能键、长按上滑与滑移光标的细腻触感",
                checked = settings.enableSoftHapticFeedback,
                onCheckedChange = { AppPrefs.setEnableSoftHapticFeedback(it) }
            )
            if (settings.enableSoftHapticFeedback) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SoftHapticStrength.entries.forEach { st ->
                        FilterChip(
                            selected = settings.softHapticStrength == st,
                            onClick = {
                                AppPrefs.setSoftHapticStrength(st)
                                SoftHapticFeedback.perform(view, SoftHapticKind.CHAR_TAP)
                            },
                            label = { Text(st.label) }
                        )
                    }
                }
                SettingSwitchRow(
                    title = "兼容震动通道（OriginOS / 魔改系统）",
                    subtitle = if (SoftHapticFeedback.isVivoOriginOs) {
                        "当前为 vivo / iQOO 机型，已默认走 CONTEXT_CLICK / LONG_PRESS 兼容通道"
                    } else {
                        "若当前机型无震感可开启，强制改走 CONTEXT_CLICK / LONG_PRESS 通道"
                    },
                    checked = settings.softHapticCompatChannel || SoftHapticFeedback.isVivoOriginOs,
                    onCheckedChange = { enabled ->
                        AppPrefs.setSoftHapticCompatChannel(enabled)
                        SoftHapticFeedback.perform(view, SoftHapticKind.CHAR_TAP)
                    }
                )
                SoftHapticSceneChips(settings = settings)
                SoftHapticDiagnosticBlock()
            }
            HorizontalDivider(thickness = 0.5.dp)
            SettingSwitchRow(
                title = "按键按下气泡弹窗",
                subtitle = "按下字符键时上方浮现放大的字母提示",
                checked = settings.enableSoftKeyPopup,
                onCheckedChange = { AppPrefs.setEnableSoftKeyPopup(it) }
            )
            HorizontalDivider(thickness = 0.5.dp)
            Text("触控热区与防误触", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            SettingSwitchRow(
                title = "0.25 键心豁免 + 边缘邻键触控护栏",
                subtitle = "键心精准点击绝不误纠人名/网址，仅在边缘打滑且拼不出合法音节时拉回紧邻键，并分姿态本地校准落点偏移",
                checked = settings.enableSpatialTouchGuard,
                onCheckedChange = { AppPrefs.setEnableSpatialTouchGuard(it) }
            )
            SettingSwitchRow(
                title = "动态按键触控热区",
                subtitle = "根据拼音预测自动放大下一个可能字母的点击范围",
                checked = settings.enableDynamicKeyHitTarget,
                onCheckedChange = { AppPrefs.setEnableDynamicKeyHitTarget(it) }
            )
            SettingSwitchRow(
                title = "触控偏移自学习",
                subtitle = "自动贴合个人拇指按压习惯（密码框与无痕输入框停用）",
                checked = settings.enableDynamicKeyHitAutoLearn,
                onCheckedChange = { AppPrefs.setEnableDynamicKeyHitAutoLearn(it) }
            )
            OutlinedButton(onClick = {
                AppPrefs.resetKeyTouchOffsets()
                Toast.makeText(context, "已重置触控偏移校准数据", Toast.LENGTH_SHORT).show()
            }) { Text("重置触控偏移校准") }
        }
    }
}

/** Orientation-aware one-line description of the selected Chinese key layout. */
private fun softLayoutDescription(layout: ChineseKeyLayout, landscape: Boolean): String = when (layout) {
    ChineseKeyLayout.QWERTY_26 ->
        if (landscape) "分体 26 键：中间重叠 T/Y/G/V/B，左右拇指各顾半边"
        else "经典 26 键全键盘，支持动态触控热区与防误触"
    ChineseKeyLayout.COMPACT_18 ->
        if (landscape) "分体 18 键：中间重叠 RT/Y/FG/H/VB，大键帽更不容易误触"
        else "18 键精简布局（7+6+5），保留常用单韵母大按键"
    ChineseKeyLayout.COMPACT_14 ->
        if (landscape) "分体 14 键：中间重叠 TY/GH/CV/BN，宽大双字母键"
        else "14 键双字母大按键（5+5+4），按 QWERTY 习惯排布"
    ChineseKeyLayout.T9_9 ->
        if (landscape) "双手分体九键：左右两侧各配完整 3×3 九宫格（左侧带标点/音节列，右侧带退格/回车）"
        else "经典九宫格，左侧实时拼音筛选"
}

/* ------------------------------------ bottom-row order card --------------------------------- */

@Composable
private fun SoftBottomRowOrderCard(
    settings: PadKeySettings,
    isLandscape: Boolean,
    subtitle: String? = null
) {
    var expanded by remember { mutableStateOf(false) }
    val activeOrder = settings.effectiveBottomRowOrder(isLandscape)
    val activeHidden = settings.effectiveBottomRowHidden(isLandscape)
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("底行按键排布", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (!subtitle.isNullOrEmpty()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (expanded) {
                        TextButton(onClick = { AppPrefs.resetSoftBottomRow(isLandscape) }) { Text("恢复默认") }
                    }
                    Text(
                        text = if (expanded) "收起 ▴" else "展开 ▾",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            if (expanded) {
                val order = SoftBottomKey.normalizeOrder(activeOrder)
                Text(
                    text = "按住右侧 ☰ 上下拖动即可调整从左到右的排布顺序",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                DragReorderColumn(
                    items = order,
                    keySelector = { it },
                    onCommitOrder = { next -> AppPrefs.setSoftBottomRowOrder(isLandscape, next) },
                    rowHeight = 46.dp,
                    rowGap = 6.dp
                ) { idx, keyId, isDragging, isHighlighted ->
                    val spec = SoftBottomKey.fromId(keyId)
                    val visible = keyId !in activeHidden
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (isDragging || isHighlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                    ) {
                        Text(
                            text = "${idx + 1}",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isDragging || isHighlighted) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = spec?.label ?: keyId,
                        fontWeight = if (isDragging || isHighlighted) FontWeight.Bold else FontWeight.Medium,
                        color = if (visible) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 10.dp)
                    )
                    if (spec?.canHide == true) {
                        FilterChip(
                            selected = visible,
                            onClick = { AppPrefs.toggleSoftBottomKeyVisible(isLandscape, keyId) },
                            label = { Text(if (visible) "显示" else "隐藏") }
                        )
                    }
                }
            }
        }
    }
}
