package com.padkeyext.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.padkeyext.data.input.SmartInputHelper
import com.padkeyext.data.pinyin.ShuangpinScheme
import com.padkeyext.data.pinyin.T9PinyinEngine
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.CandidatePositionMode
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.CursorGlideMode
import com.padkeyext.data.prefs.HwSoftKeyboardPolicy
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.prefs.PostDeleteMode
import com.padkeyext.data.prefs.SoftBottomKey
import com.padkeyext.data.prefs.SoftCapsLockMode
import com.padkeyext.data.prefs.SoftHapticStrength
import com.padkeyext.data.prefs.SoftLetterLongPressMode
import com.padkeyext.data.prefs.TriggerHotkey
import com.padkeyext.data.symbol.SymbolRepository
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
                Text("平板键盘实时预览", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    text = "${if (land.splitEnabled) "分体 ${halfPct}%" else "合拢全宽"} · ${layout.label}",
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
                    if (land.splitEnabled && settings.enableCandidateTrackpad && settings.candidateTrackpadOnLeft) {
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
                    if (land.splitEnabled && settings.enableCandidateTrackpad && !settings.candidateTrackpadOnLeft) {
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
                    val leftRow1 = when (layout) {
                        ChineseKeyLayout.QWERTY_26 -> listOf("Q", "W", "E", "R", "T", "Y")
                        ChineseKeyLayout.COMPACT_18 -> listOf("QW", "E", "RT", "Y")
                        ChineseKeyLayout.COMPACT_14 -> listOf("QW", "ER", "TY")
                        ChineseKeyLayout.T9_9 -> listOf("，", "@", "ABC", "DEF")
                    }
                    val leftRow2 = when (layout) {
                        ChineseKeyLayout.QWERTY_26 -> listOf("A", "S", "D", "F", "G")
                        ChineseKeyLayout.COMPACT_18 -> listOf("A", "SD", "FG", "H")
                        ChineseKeyLayout.COMPACT_14 -> listOf("AS", "DF", "GH")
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
                                leftRow1.forEachIndexed { i, k -> MiniKey(k, isFn = layout == ChineseKeyLayout.T9_9 && i == 0) }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                leftRow2.forEachIndexed { i, k -> MiniKey(k, isFn = layout == ChineseKeyLayout.T9_9 && i == 0) }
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
                    if (settings.softShowNumberRow && layout != ChineseKeyLayout.T9_9) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0").forEach { MiniKey(it) }
                        }
                    }
                    val fullRow1 = when (layout) {
                        ChineseKeyLayout.QWERTY_26 -> listOf("Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P")
                        ChineseKeyLayout.COMPACT_18 -> listOf("QW", "E", "RT", "Y", "U", "I", "OP")
                        ChineseKeyLayout.COMPACT_14 -> listOf("QW", "ER", "TY", "UI", "OP")
                        ChineseKeyLayout.T9_9 -> listOf("，", "@", "ABC", "DEF", "⌫")
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        fullRow1.forEach { MiniKey(it) }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        val bottomOrder = SoftBottomKey.normalizeOrder(settings.softBottomRowOrder)
                            .filterNot { it in settings.softBottomRowHidden }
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
                if (settings.softKeyboardBottomChinEnabled && !land.floating) {
                    val previewChinH = (settings.softKeyboardBottomChinHeightDp * 0.42f).dp.coerceIn(10.dp, 24.dp)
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
                            if (settings.cursorGlideMode == CursorGlideMode.BOTTOM_BAR) "剪贴板" else "底部抬高栏 ${settings.softKeyboardBottomChinHeightDp}dp",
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

/**
 * Dedicated Tablet Soft Keyboard settings page:
 * live preview, 26/18/14/9-key split layout selector, side width, candidate micro-trackpad, symbol trackpad, floating mode, height & number row.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsTabletSoftSection(settings: PadKeySettings) {
    val land = settings.landscapeSoftProfile
    val activeLayout = settings.effectiveChineseKeyLayout(isLandscape = true)
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        TabletSoftLivePreview(settings = settings)

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("平板分体与布局形态", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("横屏中文按键布局（与竖屏独立，旋转自动切换）", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ChineseKeyLayout.entries.forEach { layout ->
                        FilterChip(
                            selected = activeLayout == layout,
                            onClick = { AppPrefs.setChineseKeyLayout(isLandscape = true, layout = layout) },
                            label = { Text(layout.label) }
                        )
                    }
                }
                Text(
                    text = when (activeLayout) {
                        ChineseKeyLayout.QWERTY_26 -> "分体 26 键：中间重叠 T/Y/G/V/B，左右拇指各顾半边"
                        ChineseKeyLayout.COMPACT_18 -> "分体 18 键：中间重叠 RT/Y/FG/H/VB，大键帽更不容易误触"
                        ChineseKeyLayout.COMPACT_14 -> "分体 14 键：中间重叠 TY/GH/CV/BN，宽大双字母键"
                        ChineseKeyLayout.T9_9 -> "双手分体九键：左右两侧各配完整 3×3 九宫格（左侧带标点/音节列，右侧带退格/回车）"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                HorizontalDivider(thickness = 0.5.dp)
                SettingSwitchRow(
                    title = "横屏默认开启拇指分体键盘",
                    subtitle = "26 / 18 / 14 / 九键均支持左右分体并可调单侧宽度",
                    checked = land.splitEnabled,
                    onCheckedChange = { AppPrefs.setSoftSplitEnabled(isLandscape = true, enabled = it) }
                )
                if (land.splitEnabled) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "单侧核心 5 键宽度：${land.splitHalfPercent}%",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Slider(
                            value = land.splitHalfPercent.toFloat(),
                            onValueChange = { AppPrefs.setSoftSplitHalfPercent(isLandscape = true, percent = it.roundToInt()) },
                            valueRange = AppPrefs.MIN_SPLIT_HALF_PERCENT.toFloat()..AppPrefs.MAX_SPLIT_HALF_PERCENT.toFloat()
                        )
                        SettingSwitchRow(
                            title = "等宽 5-5-5 外扩重复键（Y / T / B）",
                            subtitle = "开启时在中间空白区等宽外扩双手共用键，不压缩也不偏移任何主键位；关闭为纯 5-5-5（仅留 G/V）",
                            checked = settings.splitRepeatExtraMidlineKeys,
                            onCheckedChange = { AppPrefs.setSplitRepeatExtraMidlineKeys(it) }
                        )
                        Text(
                            text = "分体垂直抬升高度：${settings.splitVerticalRaiseDp} dp（双手捧握可上移至中下部，不硌掌心）",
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
                SettingSwitchRow(
                    title = "0.25 键心豁免 + 边缘邻键触控护栏",
                    subtitle = "键心点击绝不误纠人名/网址，仅在边缘打滑且拼不出合法音节时拉回紧邻键，并分姿态本地校准落点偏移",
                    checked = settings.enableSpatialTouchGuard,
                    onCheckedChange = { AppPrefs.setEnableSpatialTouchGuard(it) }
                )
                SettingSwitchRow(
                    title = "横屏 14 / 18 键左侧快捷符号栏",
                    subtitle = "在横屏 14 键与 18 键左侧显示高频标点竖栏（与竖屏独立开关）",
                    checked = land.compactLeftSymbolRail,
                    onCheckedChange = { AppPrefs.setCompactLeftSymbolRail(isLandscape = true, enabled = it) }
                )
                Text("平板键盘高度", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0 to "紧凑", 1 to "标准", 2 to "舒适").forEach { (lvl, lbl) ->
                        FilterChip(
                            selected = land.heightLevel == lvl,
                            onClick = { AppPrefs.setSoftHeightLevel(isLandscape = true, level = lvl) },
                            label = { Text(lbl) }
                        )
                    }
                }
                SettingSwitchRow(
                    title = "123 九宫格放左侧",
                    subtitle = "关闭时数字九宫格在右侧，符号区在左侧",
                    checked = land.numpadLeft,
                    onCheckedChange = { AppPrefs.setSoftNumpadLeft(isLandscape = true, left = it) }
                )
                SettingSwitchRow(
                    title = "顶部独立数字行",
                    subtitle = "在合拢 26 / 18 / 14 键顶部固定显示 1–0 数字行",
                    checked = settings.softShowNumberRow,
                    onCheckedChange = { AppPrefs.setSoftShowNumberRow(it) }
                )
                HorizontalDivider(thickness = 0.5.dp)
                SettingSwitchRow(
                    title = "底部快捷垫高条（分体与合拢均生效）",
                    subtitle = "抬高键盘防误触底部手势条，支持切换输入法、快捷入口与底部长条光标",
                    checked = settings.softKeyboardBottomChinEnabled,
                    onCheckedChange = { AppPrefs.setSoftKeyboardBottomChinEnabled(it) }
                )
                if (settings.softKeyboardBottomChinEnabled) {
                    Text(
                        text = "垫高条高度：${settings.softKeyboardBottomChinHeightDp} dp",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = settings.softKeyboardBottomChinHeightDp.toFloat(),
                        onValueChange = { AppPrefs.setSoftKeyboardBottomChinHeightDp(it.roundToInt()) },
                        valueRange = AppPrefs.MIN_BOTTOM_CHIN_HEIGHT_DP.toFloat()..AppPrefs.MAX_BOTTOM_CHIN_HEIGHT_DP.toFloat()
                    )
                    Text(
                        text = "底栏两侧避让间隔：${settings.softBottomChinHorizontalPaddingDp} dp（主键盘/剪贴板/符号面板同步）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = settings.softBottomChinHorizontalPaddingDp.toFloat(),
                        onValueChange = { AppPrefs.setSoftBottomChinHorizontalPaddingDp(it.roundToInt()) },
                        valueRange = AppPrefs.MIN_BOTTOM_CHIN_HORIZ_PADDING_DP.toFloat()..AppPrefs.MAX_BOTTOM_CHIN_HORIZ_PADDING_DP.toFloat()
                    )
                }
            }
        }

        SoftBottomRowOrderCard(
            settings = settings,
            subtitle = "调整合拢 26 / 18 / 14 键底行按键顺序与显示隐藏（与手机软键盘同步）"
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("平板拇指微触控与选区", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                SettingSwitchRow(
                    title = "候选栏微触控选词条",
                    subtitle = "分体打字时右手拇指直接滑选候选词，无需抬手点顶部",
                    checked = settings.enableCandidateTrackpad,
                    onCheckedChange = { AppPrefs.setEnableCandidateTrackpad(it) }
                )
                if (settings.enableCandidateTrackpad) {
                    SettingSwitchRow(
                        title = "微触控条放左侧",
                        subtitle = "左手习惯用户可移到左侧拇指区",
                        checked = settings.candidateTrackpadOnLeft,
                        onCheckedChange = { AppPrefs.setCandidateTrackpadOnLeft(it) }
                    )
                }
                SettingSwitchRow(
                    title = "符号面板触控板松手即上屏",
                    subtitle = "滑动高亮目标符号后松开手指直接输入",
                    checked = land.symbolTrackpadReleaseToCommit,
                    onCheckedChange = { AppPrefs.setSymbolTrackpadReleaseToCommit(isLandscape = true, releaseToCommit = it) }
                )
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

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("单手悬浮小键盘", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("悬浮宽度", style = MaterialTheme.typography.labelLarge)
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
                        text = "悬浮不透明度：${settings.softFloatingOpacityPercent}%",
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
        }
    }
}

@Composable
private fun SoftBottomRowOrderCard(
    settings: PadKeySettings,
    subtitle: String? = null
) {
    var expanded by remember { mutableStateOf(false) }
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
                        TextButton(onClick = { AppPrefs.resetSoftBottomRow() }) { Text("恢复默认") }
                    }
                    Text(
                        text = if (expanded) "收起 ▴" else "展开 ▾",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            if (expanded) {
                val order = SoftBottomKey.normalizeOrder(settings.softBottomRowOrder)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    order.forEachIndexed { idx, keyId ->
                        val spec = SoftBottomKey.fromId(keyId) ?: return@forEachIndexed
                        val visible = keyId !in settings.softBottomRowHidden
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = spec.label,
                                fontWeight = FontWeight.Medium,
                                color = if (visible) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (spec.canHide) {
                                    FilterChip(
                                        selected = visible,
                                        onClick = { AppPrefs.toggleSoftBottomKeyVisible(keyId) },
                                        label = { Text(if (visible) "显示" else "隐藏") }
                                    )
                                }
                                OutlinedButton(
                                    enabled = idx > 0,
                                    onClick = {
                                        val next = order.toMutableList()
                                        val tmp = next[idx - 1]
                                        next[idx - 1] = next[idx]
                                        next[idx] = tmp
                                        AppPrefs.setSoftBottomRowOrder(next)
                                    }
                                ) { Text("←") }
                                OutlinedButton(
                                    enabled = idx < order.lastIndex,
                                    onClick = {
                                        val next = order.toMutableList()
                                        val tmp = next[idx + 1]
                                        next[idx + 1] = next[idx]
                                        next[idx] = tmp
                                        AppPrefs.setSoftBottomRowOrder(next)
                                    }
                                ) { Text("→") }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Dedicated Phone Soft Keyboard settings page:
 * 26/18/14/9-key layout selector, layout-SYNCED per-key flick/long-press editor,
 * bottom-row customizer, bottom chin bar, phone height & clipboard preview, plus layout JSON share.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsPhoneSoftSection(settings: PadKeySettings) {
    val context = LocalContext.current
    val port = settings.portraitSoftProfile
    val activeLayout = settings.effectiveChineseKeyLayout(isLandscape = false)
    var editingKeyId by remember(activeLayout) { mutableStateOf<String?>(null) }
    var editingKeyDisplay by remember(activeLayout) { mutableStateOf("") }
    var draftFlick by remember { mutableStateOf("") }
    var showFlickEditor by remember { mutableStateOf(false) }
    var showBottomRowEditor by remember { mutableStateOf(false) }
    var showJsonBox by remember { mutableStateOf(false) }
    var jsonDraft by remember { mutableStateOf("") }

    data class FlickCellSpec(val keyId: String, val mainLabel: String, val defaultSub: String)

    val default26Subs = remember {
        mapOf(
            "q" to "1", "w" to "2", "e" to "3", "r" to "4", "t" to "5",
            "y" to "6", "u" to "7", "i" to "8", "o" to "9", "p" to "0",
            "a" to "~", "s" to "！", "d" to "@", "f" to "#", "g" to "%",
            "h" to "“", "j" to "”", "k" to "*", "l" to "？",
            "z" to "（", "x" to "）", "c" to "-", "v" to "_", "b" to "：",
            "n" to "；", "m" to "、", "," to "、", "." to "…"
        )
    }

    // Dynamically synchronize the per-key flick editor grid with the selected layout (26/18/14/9)!
    val editorRows: List<List<FlickCellSpec>> = remember(activeLayout) {
        when (activeLayout) {
            ChineseKeyLayout.QWERTY_26 -> listOf(
                listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p").map {
                    FlickCellSpec(it, it.uppercase(), default26Subs[it].orEmpty())
                },
                listOf("a", "s", "d", "f", "g", "h", "j", "k", "l").map {
                    FlickCellSpec(it, it.uppercase(), default26Subs[it].orEmpty())
                },
                listOf("z", "x", "c", "v", "b", "n", "m", ",", ".").map {
                    FlickCellSpec(it, it.uppercase(), default26Subs[it].orEmpty())
                }
            )
            ChineseKeyLayout.COMPACT_18 -> T9PinyinEngine.layout18Rows.mapIndexed { rowIdx, row ->
                val base = row.map { FlickCellSpec(it.keyChar.toString(), it.label, it.defaultSub) }
                if (rowIdx == 2) base + listOf(
                    FlickCellSpec(",", "，", "、"),
                    FlickCellSpec(".", "。", "…")
                ) else base
            }
            ChineseKeyLayout.COMPACT_14 -> T9PinyinEngine.layout14Rows.mapIndexed { rowIdx, row ->
                val base = row.map { FlickCellSpec(it.keyChar.toString(), it.label, it.defaultSub) }
                if (rowIdx == 2) base + listOf(
                    FlickCellSpec(",", "，", "、"),
                    FlickCellSpec(".", "。", "…")
                ) else base
            }
            ChineseKeyLayout.T9_9 -> listOf(
                listOf(FlickCellSpec("t9_1", "@ /", "1"), FlickCellSpec("t9_2", "ABC", "2"), FlickCellSpec("t9_3", "DEF", "3")),
                listOf(FlickCellSpec("t9_4", "GHI", "4"), FlickCellSpec("t9_5", "JKL", "5"), FlickCellSpec("t9_6", "MNO", "6")),
                listOf(FlickCellSpec("t9_7", "PQRS", "7"), FlickCellSpec("t9_8", "TUV", "8"), FlickCellSpec("t9_9", "WXYZ", "9"))
            )
        }
    }

    @Composable
    fun PhoneSoftLivePreview(settings: PadKeySettings) {
        val palette = KeyboardThemePresets.resolve(settings, isSystemInDarkTheme())
        val port = settings.portraitSoftProfile
        val layout = settings.effectiveChineseKeyLayout(isLandscape = false)
        val keyH = when (port.heightLevel) {
            0 -> 19.dp
            2 -> 25.dp
            else -> 22.dp
        }
        val bottomOrder = SoftBottomKey.normalizeOrder(settings.softBottomRowOrder).filterNot { it in settings.softBottomRowHidden }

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
                Text("手机键盘实时预览", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    text = "${layout.label}${if (settings.softShowNumberRow && layout != ChineseKeyLayout.T9_9) " · 5行" else " · 4行"}${if (settings.softKeyboardBottomChinEnabled) " · 垫高 ${settings.softKeyboardBottomChinHeightDp}dp" else ""}",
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
                if (settings.softShowNumberRow && layout != ChineseKeyLayout.T9_9) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0").forEach { MiniPhoneKey(it) }
                    }
                }
                val r1 = when (layout) {
                    ChineseKeyLayout.QWERTY_26 -> listOf("Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P")
                    ChineseKeyLayout.COMPACT_18 -> listOf("QW", "E", "RT", "Y", "U", "I", "OP")
                    ChineseKeyLayout.COMPACT_14 -> listOf("QW", "ER", "TY", "UI", "OP")
                    ChineseKeyLayout.T9_9 -> listOf("，", "@ /", "ABC", "DEF", "⌫")
                }
                val r2 = when (layout) {
                    ChineseKeyLayout.QWERTY_26 -> listOf("A", "S", "D", "F", "G", "H", "J", "K", "L")
                    ChineseKeyLayout.COMPACT_18 -> listOf("A", "SD", "FG", "H", "JK", "L")
                    ChineseKeyLayout.COMPACT_14 -> listOf("AS", "DF", "GH", "JK", "L")
                    ChineseKeyLayout.T9_9 -> listOf("。", "GHI", "JKL", "MNO", "重输")
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    r1.forEachIndexed { i, k -> MiniPhoneKey(k, isFn = layout == ChineseKeyLayout.T9_9 && (i == 0 || i == 4)) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    r2.forEachIndexed { i, k -> MiniPhoneKey(k, isFn = layout == ChineseKeyLayout.T9_9 && (i == 0 || i == 4)) }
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
                if (settings.softKeyboardBottomChinEnabled) {
                    val previewChinH = (settings.softKeyboardBottomChinHeightDp * 0.42f).dp.coerceIn(10.dp, 26.dp)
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

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PhoneSoftLivePreview(settings = settings)

        // 1. Layout & Top Number Row & Separate Flick/Long-press
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("竖屏中文按键布局（与横屏独立，旋转自动切换）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ChineseKeyLayout.entries.forEach { layout ->
                        FilterChip(
                            selected = activeLayout == layout,
                            onClick = { AppPrefs.setChineseKeyLayout(isLandscape = false, layout = layout) },
                            label = { Text(layout.label) }
                        )
                    }
                }
                Text(
                    text = when (activeLayout) {
                        ChineseKeyLayout.QWERTY_26 -> "经典 26 键全键盘，支持动态触控热区与防误触"
                        ChineseKeyLayout.COMPACT_18 -> "18 键精简布局（7+6+5），保留常用单韵母大按键"
                        ChineseKeyLayout.COMPACT_14 -> "14 键双字母大按键（5+5+4），按 QWERTY 习惯排布"
                        ChineseKeyLayout.T9_9 -> "经典九宫格，左侧实时拼音筛选"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                HorizontalDivider(thickness = 0.5.dp)
                SettingSwitchRow(
                    title = "顶部独立数字行",
                    subtitle = "在 26 / 18 / 14 键上方常驻 1–0 数字行",
                    checked = settings.softShowNumberRow,
                    onCheckedChange = { AppPrefs.setSoftShowNumberRow(it) }
                )
                SettingSwitchRow(
                    title = "按键上滑快捷输入",
                    subtitle = "轻上滑键帽直接输出顶角符号或自定义内容",
                    checked = settings.enableFlickUpSubLabel,
                    onCheckedChange = { AppPrefs.setEnableFlickUpSubLabel(it) }
                )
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
                        SoftLetterLongPressMode.SUB_SYMBOL -> "长按键帽 0.32 秒输出顶角符号（与上滑互不影响）"
                        SoftLetterLongPressMode.UPPERCASE_LETTER -> "长按任意字母键直接输出对应大写字母（中文模式下也能单手快速输单个大写），上滑仍输出顶角符号"
                        SoftLetterLongPressMode.OFF -> "关闭长按快捷输出，仅保留上滑手势"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // 2. Layout-Synchronized Per-Key Custom Flick / Long-press Output Editor (collapsed by default for 120fps phone scroll)
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showFlickEditor = !showFlickEditor },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "逐键自定义上滑 / 长按内容（当前：${activeLayout.label}）",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "已自定义 ${settings.softKeyFlickMap.size} 键 · 键盘已随布局同步",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (showFlickEditor && settings.softKeyFlickMap.isNotEmpty()) {
                            TextButton(onClick = {
                                AppPrefs.resetSoftKeyFlickMap()
                                editingKeyId = null
                            }) { Text("全部还原") }
                        }
                        Text(
                            text = if (showFlickEditor) "收起 ▴" else "展开 ▾",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                if (showFlickEditor) {
                editorRows.forEach { rowCells ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        rowCells.forEach { cell ->
                            val isCustom = settings.softKeyFlickMap.containsKey(cell.keyId)
                            val shownSub = if (isCustom) settings.softKeyFlickMap[cell.keyId].orEmpty() else cell.defaultSub
                            val selected = editingKeyId == cell.keyId
                            Surface(
                                shape = RoundedCornerShape(7.dp),
                                color = when {
                                    selected -> MaterialTheme.colorScheme.primaryContainer
                                    isCustom -> MaterialTheme.colorScheme.secondaryContainer
                                    else -> MaterialTheme.colorScheme.surface
                                },
                                border = BorderStroke(
                                    width = if (selected || isCustom) 1.2.dp else 0.6.dp,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(46.dp)
                                    .clickable {
                                        if (selected) {
                                            editingKeyId = null
                                        } else {
                                            editingKeyId = cell.keyId
                                            editingKeyDisplay = cell.mainLabel
                                            draftFlick = shownSub
                                        }
                                    }
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Text(
                                        text = shownSub.ifEmpty { "空" }.take(3),
                                        fontSize = 9.sp,
                                        color = if (isCustom) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                    )
                                    Text(
                                        text = cell.mainLabel,
                                        fontSize = if (cell.mainLabel.length >= 3) 11.sp else 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                    )
                                }
                            }
                        }
                    }
                }

                editingKeyId?.let { keyId ->
                    HorizontalDivider(thickness = 0.5.dp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = draftFlick,
                            onValueChange = { draftFlick = it },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            label = { Text("「$editingKeyDisplay」上滑/长按输出（留空=禁用）") },
                            placeholder = { Text("如：1 / ？ / (ﾟ∀。) / 常用短语") }
                        )
                        Button(onClick = {
                            AppPrefs.setSoftKeyFlickOutput(keyId, draftFlick)
                            editingKeyId = null
                        }) { Text("保存") }
                        OutlinedButton(onClick = {
                            AppPrefs.setSoftKeyFlickOutput(keyId, null)
                            editingKeyId = null
                        }) { Text("默认") }
                    }
                }
                }
            }
        }

        // 3. Phone Height, Bottom Chin & Clipboard
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("手机尺寸与底部垫高条", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("手机键盘高度", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0 to "紧凑", 1 to "标准", 2 to "舒适").forEach { (lvl, lbl) ->
                        FilterChip(
                            selected = port.heightLevel == lvl,
                            onClick = { AppPrefs.setSoftHeightLevel(isLandscape = false, level = lvl) },
                            label = { Text(lbl) }
                        )
                    }
                }
                SettingSwitchRow(
                    title = "底部快捷垫高条",
                    subtitle = "抬高键盘防误触底部手势条，提供切换输入法与快捷入口",
                    checked = settings.softKeyboardBottomChinEnabled,
                    onCheckedChange = { AppPrefs.setSoftKeyboardBottomChinEnabled(it) }
                )
                if (settings.softKeyboardBottomChinEnabled) {
                    Text(
                        text = "垫高条高度：${settings.softKeyboardBottomChinHeightDp} dp",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = settings.softKeyboardBottomChinHeightDp.toFloat(),
                        onValueChange = { AppPrefs.setSoftKeyboardBottomChinHeightDp(it.roundToInt()) },
                        valueRange = AppPrefs.MIN_BOTTOM_CHIN_HEIGHT_DP.toFloat()..AppPrefs.MAX_BOTTOM_CHIN_HEIGHT_DP.toFloat()
                    )
                    Text(
                        text = "底栏两侧避让间隔：${settings.softBottomChinHorizontalPaddingDp} dp（主键盘/剪贴板/符号面板同步）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = settings.softBottomChinHorizontalPaddingDp.toFloat(),
                        onValueChange = { AppPrefs.setSoftBottomChinHorizontalPaddingDp(it.roundToInt()) },
                        valueRange = AppPrefs.MIN_BOTTOM_CHIN_HORIZ_PADDING_DP.toFloat()..AppPrefs.MAX_BOTTOM_CHIN_HORIZ_PADDING_DP.toFloat()
                    )
                }
                SettingSwitchRow(
                    title = "竖屏 14 / 18 键左侧快捷符号栏",
                    subtitle = "手机窄屏默认关闭以留出更宽字母键，需要时可单独开启（与横屏独立）",
                    checked = port.compactLeftSymbolRail,
                    onCheckedChange = { AppPrefs.setCompactLeftSymbolRail(isLandscape = false, enabled = it) }
                )
                SettingSwitchRow(
                    title = "0.25 键心豁免 + 边缘邻键触控护栏",
                    subtitle = "键心精准点击绝不误纠，边缘打滑自动拉回紧邻键",
                    checked = settings.enableSpatialTouchGuard,
                    onCheckedChange = { AppPrefs.setEnableSpatialTouchGuard(it) }
                )
                SettingSwitchRow(
                    title = "手机剪贴板默认展开选中条目全文",
                    subtitle = "关闭时点选条目后再点「全文」查看",
                    checked = settings.phoneClipboardPreviewExpanded,
                    onCheckedChange = { AppPrefs.setPhoneClipboardPreviewExpanded(it) }
                )
            }
        }

        // 4. Bottom-Row Key Order & Visibility Editor (shared with Tablet page)
        SoftBottomRowOrderCard(settings = settings)

        // 5. Shareable Layout JSON Export / Import
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("单布局配置导入 / 导出（分享方案）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = {
                        val json = AppPrefs.exportSoftLayoutProfileJson(settings)
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("ChisaKeyLayout", json))
                        Toast.makeText(context, "布局配置已复制到剪贴板", Toast.LENGTH_SHORT).show()
                    }) { Text("复制当前布局配置") }
                    OutlinedButton(onClick = { showJsonBox = !showJsonBox }) {
                        Text(if (showJsonBox) "收起导入框" else "粘贴导入布局")
                    }
                }
                AnimatedVisibility(visible = showJsonBox) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = jsonDraft,
                            onValueChange = { jsonDraft = it },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 3,
                            maxLines = 6,
                            label = { Text("粘贴布局配置 JSON") }
                        )
                        Button(onClick = {
                            val ok = AppPrefs.importSoftLayoutProfileJson(jsonDraft)
                            Toast.makeText(context, if (ok) "布局方案已导入" else "格式不对，导入失败", Toast.LENGTH_SHORT).show()
                            if (ok) {
                                jsonDraft = ""
                                showJsonBox = false
                            }
                        }) { Text("确认导入") }
                    }
                }
            }
        }
    }
}
