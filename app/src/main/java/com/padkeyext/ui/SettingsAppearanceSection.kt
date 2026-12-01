package com.padkeyext.ui

import android.content.res.Configuration
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.padkeyext.R
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.prefs.SoftToolbarItem
import com.padkeyext.ime.KeyboardThemePresets
import com.padkeyext.ime.ResolvedKeyboardPalette

private enum class PreviewLayoutMode(val label: String) {
    SPLIT_ABC("分体字母"),
    SPLIT_123("123 九宫格"),
    FULL("全宽 / 手机")
}

private enum class ColorChannel(val label: String) {
    BG("键盘底色"),
    KEY("字符键"),
    FN("功能键"),
    ACCENT("强调/回车"),
    TEXT("文字颜色")
}

private val QUICK_SWATCH_COLORS: List<Int> = listOf(
    0xFF281F26.toInt(), 0xFF3E313B.toInt(), 0xFFF29BB3.toInt(), 0xFFFAEBF0.toInt(),
    0xFFE26D8A.toInt(), 0xFF4A3544.toInt(), 0xFF14161B.toInt(), 0xFF2D3038.toInt(),
    0xFF22252D.toInt(), 0xFFECEEF3.toInt(), 0xFFFFFFFF.toInt(), 0xFFDCE1EA.toInt(),
    0xFF1C1F26.toInt(), 0xFF0F1B2D.toInt(), 0xFF1C2E4A.toInt(), 0xFF3B82F6.toInt(),
    0xFF38BDF8.toInt(), 0xFF18211D.toInt(), 0xFF27352E.toInt(), 0xFF34D399.toInt(),
    0xFFF7EEF2.toInt(), 0xFFEC4899.toInt(), 0xFFF3EFE6.toInt(), 0xFFD97706.toInt()
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsAppearanceSection(
    settings: PadKeySettings,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val systemDark = isSystemInDarkTheme()
    val palette = KeyboardThemePresets.resolve(settings, systemDark)

    var editingLandscape by remember { mutableStateOf(config.orientation == Configuration.ORIENTATION_LANDSCAPE) }
    val activeProfile = settings.softProfile(editingLandscape)
    var currentIconStyle by remember { mutableStateOf(LauncherIconSwitcher.currentStyle(context)) }
    var showPhysicalBarPreview by remember { mutableStateOf(false) }

    var previewMode by remember(editingLandscape, activeProfile.splitEnabled) {
        mutableStateOf(
            if (activeProfile.splitEnabled) PreviewLayoutMode.SPLIT_ABC else PreviewLayoutMode.FULL
        )
    }
    var editingChannel by remember { mutableStateOf<ColorChannel?>(null) }
    var hexDraft by remember { mutableStateOf("") }

    fun currentChannelColor(channel: ColorChannel): Int {
        val base = when (settings.kbThemeId) {
            KeyboardThemePresets.ID_CUSTOM -> null
            KeyboardThemePresets.ID_SYSTEM -> if (systemDark) KeyboardThemePresets.DARK else KeyboardThemePresets.LIGHT
            else -> KeyboardThemePresets.presetById(settings.kbThemeId)
        }
        return when (channel) {
            ColorChannel.BG -> base?.bgArgb ?: settings.kbThemeBgColor
            ColorChannel.KEY -> base?.keyArgb ?: settings.kbThemeKeyColor
            ColorChannel.FN -> base?.fnArgb ?: settings.kbThemeFnColor
            ColorChannel.ACCENT -> base?.accentArgb ?: settings.kbThemeAccentColor
            ColorChannel.TEXT -> base?.textArgb ?: settings.kbThemeTextColor
        }
    }

    fun updateCustomChannel(channel: ColorChannel, argb: Int) {
        val bg = if (channel == ColorChannel.BG) argb else currentChannelColor(ColorChannel.BG)
        val key = if (channel == ColorChannel.KEY) argb else currentChannelColor(ColorChannel.KEY)
        val fn = if (channel == ColorChannel.FN) argb else currentChannelColor(ColorChannel.FN)
        val accent = if (channel == ColorChannel.ACCENT) argb else currentChannelColor(ColorChannel.ACCENT)
        val text = if (channel == ColorChannel.TEXT) argb else currentChannelColor(ColorChannel.TEXT)
        AppPrefs.setKeyboardThemePreset(
            themeId = KeyboardThemePresets.ID_CUSTOM,
            bgColor = bg,
            keyColor = key,
            fnColor = fn,
            accentColor = accent,
            textColor = text
        )
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. PINNED Sticky Live Interactive Preview Card (never scrolls away while tweaking below!)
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
                        onClick = { editingLandscape = true },
                        label = { Text("横屏") }
                    )
                    FilterChip(
                        selected = !editingLandscape,
                        onClick = { editingLandscape = false },
                        label = { Text("竖屏") }
                    )
                    PreviewLayoutMode.entries.forEach { mode ->
                        FilterChip(
                            selected = previewMode == mode,
                            onClick = { previewMode = mode },
                            label = { Text(mode.label) }
                        )
                    }
                    FilterChip(
                        selected = showPhysicalBarPreview,
                        onClick = { showPhysicalBarPreview = !showPhysicalBarPreview },
                        label = { Text("物理候选条") }
                    )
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

                // Live Soft Keyboard Preview (synced with theme, size, AND custom top toolbar!)
                LiveSoftKeyboardPreview(
                    palette = palette,
                    mode = previewMode,
                    splitHalfPct = activeProfile.splitHalfPercent,
                    heightLevel = activeProfile.heightLevel,
                    numpadLeft = activeProfile.numpadLeft,
                    toolbarOrder = settings.softToolbarOrder,
                    toolbarHidden = settings.softToolbarHidden,
                    toolbarAlign = settings.softToolbarAlign
                )
            }
        }

        // Scrollable controls pane underneath the pinned live preview
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
        // 2. Theme Presets & 5-Channel Custom Color Picker
        Card(
            modifier = Modifier.fillMaxWidth(),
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
                        text = "外观主题与自定义配色",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    TextButton(
                        onClick = {
                            editingChannel = null
                            AppPrefs.setKeyboardThemePreset(KeyboardThemePresets.ID_SYSTEM)
                            AppPrefs.setKeyboardKeyCornerDp(9)
                        }
                    ) {
                        Text("恢复默认配色")
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = settings.kbThemeId == KeyboardThemePresets.ID_SYSTEM,
                        onClick = {
                            editingChannel = null
                            AppPrefs.setKeyboardThemePreset(KeyboardThemePresets.ID_SYSTEM)
                        },
                        label = { Text("跟随系统") }
                    )
                    KeyboardThemePresets.selectablePresets.forEach { preset ->
                        FilterChip(
                            selected = settings.kbThemeId == preset.id,
                            onClick = {
                                editingChannel = null
                                AppPrefs.setKeyboardThemePreset(
                                    themeId = preset.id,
                                    bgColor = preset.bgArgb,
                                    keyColor = preset.keyArgb,
                                    fnColor = preset.fnArgb,
                                    accentColor = preset.accentArgb,
                                    textColor = preset.textArgb
                                )
                            },
                            leadingIcon = {
                                Box(
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clip(CircleShape)
                                        .background(Color(preset.accentArgb))
                                        .border(2.dp, Color(preset.bgArgb), CircleShape)
                                )
                            },
                            label = { Text(preset.label) }
                        )
                    }
                }

                Text(
                    text = "自定义细调（点击任一项展开色板与 RGB / HEX 调节）",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ColorChannel.entries.forEach { channel ->
                        val argb = currentChannelColor(channel)
                        val selected = editingChannel == channel
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier.clickable {
                                if (selected) {
                                    editingChannel = null
                                } else {
                                    editingChannel = channel
                                    hexDraft = String.format("%06X", argb and 0xFFFFFF)
                                }
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(Color(argb))
                                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                )
                                Column {
                                    Text(channel.label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium)
                                    Text(
                                        text = String.format("#%06X", argb and 0xFFFFFF),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                editingChannel?.let { channel ->
                    val curArgb = currentChannelColor(channel)
                    var rVal by remember(channel, curArgb) { mutableIntStateOf((curArgb shr 16) and 0xFF) }
                    var gVal by remember(channel, curArgb) { mutableIntStateOf((curArgb shr 8) and 0xFF) }
                    var bVal by remember(channel, curArgb) { mutableIntStateOf(curArgb and 0xFF) }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "正在调整：${channel.label}",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedTextField(
                                        value = hexDraft,
                                        onValueChange = { raw ->
                                            val clean = raw.uppercase().filter { it in "0123456789ABCDEF" }.take(6)
                                            hexDraft = clean
                                            if (clean.length == 6) {
                                                val parsed = clean.toIntOrNull(16)
                                                if (parsed != null) {
                                                    updateCustomChannel(channel, (0xFF shl 24) or parsed)
                                                }
                                            }
                                        },
                                        prefix = { Text("#") },
                                        singleLine = true,
                                        modifier = Modifier.width(126.dp)
                                    )
                                    TextButton(onClick = { editingChannel = null }) { Text("收起") }
                                }
                            }

                            // Quick swatches
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                QUICK_SWATCH_COLORS.forEach { sw ->
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(CircleShape)
                                            .background(Color(sw))
                                            .border(
                                                width = if (sw == curArgb) 2.5.dp else 1.dp,
                                                color = if (sw == curArgb) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                                shape = CircleShape
                                            )
                                            .clickable {
                                                hexDraft = String.format("%06X", sw and 0xFFFFFF)
                                                updateCustomChannel(channel, sw)
                                            }
                                    )
                                }
                            }

                            // RGB fine sliders
                            RgbChannelSlider("R", rVal, Color(0xFFEF4444)) { nv ->
                                rVal = nv
                                val argb = (0xFF shl 24) or (rVal shl 16) or (gVal shl 8) or bVal
                                hexDraft = String.format("%06X", argb and 0xFFFFFF)
                                updateCustomChannel(channel, argb)
                            }
                            RgbChannelSlider("G", gVal, Color(0xFF22C55E)) { nv ->
                                gVal = nv
                                val argb = (0xFF shl 24) or (rVal shl 16) or (gVal shl 8) or bVal
                                hexDraft = String.format("%06X", argb and 0xFFFFFF)
                                updateCustomChannel(channel, argb)
                            }
                            RgbChannelSlider("B", bVal, Color(0xFF3B82F6)) { nv ->
                                bVal = nv
                                val argb = (0xFF shl 24) or (rVal shl 16) or (gVal shl 8) or bVal
                                hexDraft = String.format("%06X", argb and 0xFFFFFF)
                                updateCustomChannel(channel, argb)
                            }
                        }
                    }
                }

                // Corner radius slider
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "按键圆角：${settings.kbKeyCornerDp} dp",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.width(120.dp)
                    )
                    Slider(
                        value = settings.kbKeyCornerDp.toFloat(),
                        onValueChange = { AppPrefs.setKeyboardKeyCornerDp(it.toInt()) },
                        valueRange = 4f..14f,
                        steps = 9,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // 3. Independent Landscape / Portrait Layout, Width, Height & Floating Mode Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "软键盘尺寸与布局（横屏 / 竖屏独立配置）",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "横屏与竖屏各自保存分体、宽度、高度、符号区与悬浮状态，旋转屏幕时自动无缝切换",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = editingLandscape,
                        onClick = { editingLandscape = true },
                        label = { Text("当前编辑：横屏软键盘") }
                    )
                    FilterChip(
                        selected = !editingLandscape,
                        onClick = { editingLandscape = false },
                        label = { Text("当前编辑：竖屏软键盘") }
                    )
                    TextButton(
                        onClick = {
                            val defaults = if (editingLandscape) AppPrefs.DEFAULT_LANDSCAPE_PROFILE else AppPrefs.DEFAULT_PORTRAIT_PROFILE
                            AppPrefs.setSoftSplitEnabled(editingLandscape, defaults.splitEnabled)
                            AppPrefs.setSoftSplitHalfPercent(editingLandscape, defaults.splitHalfPercent)
                            AppPrefs.setSoftHeightLevel(editingLandscape, defaults.heightLevel)
                            AppPrefs.setSoftNumpadLeft(editingLandscape, defaults.numpadLeft)
                            AppPrefs.setSoftFloating(editingLandscape, defaults.floating)
                            AppPrefs.setSoftFloatingAlign(editingLandscape, defaults.floatingAlign)
                            AppPrefs.setSymbolTrackpadReleaseToCommit(editingLandscape, defaults.symbolTrackpadReleaseToCommit)
                            AppPrefs.setSymbolTrackpadOnLeft(editingLandscape, defaults.symbolTrackpadOnLeft)
                            AppPrefs.setSymbolSidebarWidthDp(editingLandscape, defaults.symbolSidebarWidthDp)
                            AppPrefs.setSymbolTrackpadWidthDp(editingLandscape, defaults.symbolTrackpadWidthDp)
                        }
                    ) {
                        Text(if (editingLandscape) "恢复横屏默认" else "恢复竖屏默认")
                    }
                }

                SettingSwitchRow(
                    title = if (editingLandscape) "横屏分体拇指软键盘（双侧 T/Y/G/V/B）" else "竖屏分体拇指软键盘（大屏竖屏可用）",
                    subtitle = "也可随时在软键盘顶栏一键切换合拢/分体，仅影响当前方向配置",
                    checked = activeProfile.splitEnabled,
                    onCheckedChange = { AppPrefs.setSoftSplitEnabled(editingLandscape, it) }
                )

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${if (editingLandscape) "横屏" else "竖屏"}分体单侧宽度",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "${activeProfile.splitHalfPercent}%（越小大拇指越轻松）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = activeProfile.splitHalfPercent.toFloat(),
                        onValueChange = { AppPrefs.setSoftSplitHalfPercent(editingLandscape, it.toInt()) },
                        valueRange = AppPrefs.MIN_SPLIT_HALF_PERCENT.toFloat()..AppPrefs.MAX_SPLIT_HALF_PERCENT.toFloat(),
                        steps = AppPrefs.MAX_SPLIT_HALF_PERCENT - AppPrefs.MIN_SPLIT_HALF_PERCENT - 1
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("${if (editingLandscape) "横屏" else "竖屏"}按键高度档位", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text("兼顾视野与手指点击面积", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0 to "紧凑", 1 to "标准", 2 to "舒适").forEach { (lvl, label) ->
                            FilterChip(
                                selected = activeProfile.heightLevel == lvl,
                                onClick = { AppPrefs.setSoftHeightLevel(editingLandscape, lvl) },
                                label = { Text(label) }
                            )
                        }
                    }
                }

                SettingSwitchRow(
                    title = "123 数字符号页九宫格靠左",
                    subtitle = "开启后左侧为九宫格数字、右侧为三语同步标点；123 顶栏亦可随时一键换边",
                    checked = activeProfile.numpadLeft,
                    onCheckedChange = { AppPrefs.setSoftNumpadLeft(editingLandscape, it) }
                )

                SettingSwitchRow(
                    title = "符号触控区：松手即上屏（关闭则为滑停+轻点上屏）",
                    subtitle = "开启：小框内滑选并松手直接输出（上拖到取消条可撤回）；关闭：滑停后轻点或点「上屏」输出",
                    checked = activeProfile.symbolTrackpadReleaseToCommit,
                    onCheckedChange = { AppPrefs.setSymbolTrackpadReleaseToCommit(editingLandscape, it) }
                )

                SettingSwitchRow(
                    title = "符号面板：拇指触控区与分类栏同侧并排",
                    subtitle = "开启：[分类 | 微触控 | 网格]（同侧单手操作）；关闭：分类与微触控分置两侧",
                    checked = settings.symbolTrackpadSameSideAsTabs,
                    onCheckedChange = { AppPrefs.setSymbolTrackpadSameSideAsTabs(it) }
                )

                SettingSwitchRow(
                    title = "符号面板：拇指触控区靠左（同侧或对侧均生效）",
                    subtitle = "控制触控区位于左侧或右侧；开启同侧模式时分类栏随触控区一起靠左/靠右",
                    checked = activeProfile.symbolTrackpadOnLeft,
                    onCheckedChange = { AppPrefs.setSymbolTrackpadOnLeft(editingLandscape, it) }
                )

                SettingSwitchRow(
                    title = "手机窄屏显示符号微触控区",
                    subtitle = "默认关闭以释放手机全宽大符号网格；如需在手机上使用微触控可手动开启",
                    checked = settings.symbolShowTrackpadOnPhone,
                    onCheckedChange = { AppPrefs.setSymbolShowTrackpadOnPhone(it) }
                )

                SettingSwitchRow(
                    title = "手机剪贴板默认展开全文预览",
                    subtitle = "默认关闭保持紧凑列表（支持左右滑单条展开或收起全文预览）",
                    checked = settings.phoneClipboardPreviewExpanded,
                    onCheckedChange = { AppPrefs.setPhoneClipboardPreviewExpanded(it) }
                )

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${if (editingLandscape) "横屏" else "竖屏"}符号分类选项卡宽度",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "${activeProfile.symbolSidebarWidthDp} dp",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = activeProfile.symbolSidebarWidthDp.toFloat(),
                        onValueChange = { AppPrefs.setSymbolSidebarWidthDp(editingLandscape, it.toInt()) },
                        valueRange = AppPrefs.MIN_SYMBOL_SIDEBAR_WIDTH_DP.toFloat()..AppPrefs.MAX_SYMBOL_SIDEBAR_WIDTH_DP.toFloat()
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${if (editingLandscape) "横屏" else "竖屏"}符号拇指触控区宽度",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "${activeProfile.symbolTrackpadWidthDp} dp",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = activeProfile.symbolTrackpadWidthDp.toFloat(),
                        onValueChange = { AppPrefs.setSymbolTrackpadWidthDp(editingLandscape, it.toInt()) },
                        valueRange = AppPrefs.MIN_SYMBOL_TRACKPAD_WIDTH_DP.toFloat()..AppPrefs.MAX_SYMBOL_TRACKPAD_WIDTH_DP.toFloat()
                    )
                }

                SettingSwitchRow(
                    title = "单手悬浮迷你软键盘模式",
                    subtitle = "缩成紧凑浮窗，可按住顶栏 ⋮⋮ 自由 2D 拖动；横竖屏独立记录",
                    checked = activeProfile.floating,
                    onCheckedChange = { AppPrefs.setSoftFloating(editingLandscape, it) }
                )

                if (activeProfile.floating) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("悬浮键盘默认停靠位置", style = MaterialTheme.typography.bodyMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(0 to "靠左", 1 to "居中", 2 to "靠右").forEach { (align, label) ->
                                FilterChip(
                                    selected = activeProfile.floatingAlign == align,
                                    onClick = { AppPrefs.setSoftFloatingAlign(editingLandscape, align) },
                                    label = { Text(label) }
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("悬浮键盘宽度档位", style = MaterialTheme.typography.bodyMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(0 to "小", 1 to "中", 2 to "大").forEach { (lvl, label) ->
                                FilterChip(
                                    selected = settings.softFloatingWidthLevel == lvl,
                                    onClick = { AppPrefs.setSoftFloatingWidthLevel(lvl) },
                                    label = { Text(label) }
                                )
                            }
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("悬浮键盘背景不透明度", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = "${settings.softFloatingOpacityPercent}%",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Slider(
                            value = settings.softFloatingOpacityPercent.toFloat(),
                            onValueChange = { AppPrefs.setSoftFloatingOpacityPercent(it.toInt()) },
                            valueRange = AppPrefs.MIN_FLOATING_OPACITY_PERCENT.toFloat()..AppPrefs.MAX_FLOATING_OPACITY_PERCENT.toFloat()
                        )
                    }
                }

                HorizontalDivider()

                SettingSwitchRow(
                    title = "软键盘按键震动反馈",
                    subtitle = "关闭后夜间打字保持静音无震动",
                    checked = settings.enableSoftHapticFeedback,
                    onCheckedChange = { AppPrefs.setEnableSoftHapticFeedback(it) }
                )

                SettingSwitchRow(
                    title = "按键按压放大弹泡提示",
                    subtitle = "按下字符键时上方浮现醒目字母弹泡，提升分体盲打命中感",
                    checked = settings.enableSoftKeyPopup,
                    onCheckedChange = { AppPrefs.setEnableSoftKeyPopup(it) }
                )

                HorizontalDivider()

                SettingSwitchRow(
                    title = "键盘底部抬高栏（含切换输入法 / 剪贴板 / 收起）",
                    subtitle = "在最底行按键下方留出舒适抬高条，手机单手打字远离屏幕底边和手势条",
                    checked = settings.softKeyboardBottomChinEnabled,
                    onCheckedChange = { AppPrefs.setSoftKeyboardBottomChinEnabled(it) }
                )

                if (settings.softKeyboardBottomChinEnabled) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("底部抬高栏高度", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = "${settings.softKeyboardBottomChinHeightDp} dp",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Slider(
                            value = settings.softKeyboardBottomChinHeightDp.toFloat(),
                            onValueChange = { AppPrefs.setSoftKeyboardBottomChinHeightDp(it.toInt()) },
                            valueRange = AppPrefs.MIN_BOTTOM_CHIN_HEIGHT_DP.toFloat()..AppPrefs.MAX_BOTTOM_CHIN_HEIGHT_DP.toFloat()
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("底栏右下角快捷功能", style = MaterialTheme.typography.bodyMedium)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(
                                AppPrefs.CHIN_ACTION_CLIPBOARD to "剪贴板",
                                AppPrefs.CHIN_ACTION_EMOJI to "表情",
                                AppPrefs.CHIN_ACTION_SYMBOL to "符号",
                                AppPrefs.CHIN_ACTION_EDIT to "编辑",
                                AppPrefs.CHIN_ACTION_NONE to "隐藏"
                            ).forEach { (id, label) ->
                                FilterChip(
                                    selected = settings.softBottomChinRightAction == id,
                                    onClick = { AppPrefs.setSoftBottomChinRightAction(id) },
                                    label = { Text(label) }
                                )
                            }
                        }
                    }
                }
            }
        }

        // 4. Candidate Micro-Trackpad (蓝框) & Custom Top Toolbar Card
        Card(
            modifier = Modifier.fillMaxWidth(),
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
                    onCheckedChange = { AppPrefs.setEnableCandidateTrackpad(it) }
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
                                onClick = { AppPrefs.setCandidateTrackpadOnLeft(false) },
                                label = { Text("右侧（默认）") }
                            )
                            FilterChip(
                                selected = settings.candidateTrackpadOnLeft,
                                onClick = { AppPrefs.setCandidateTrackpadOnLeft(true) },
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
                            onValueChange = { AppPrefs.setCandidateTrackpadWidthDp(it.toInt()) },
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
                                onClick = { AppPrefs.setSoftToolbarAlign(align) },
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

        // 5. Desktop App Icon Switcher (图一 深炭主标 vs 图二 柔粉备选)
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "桌面应用图标切换",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "切换后系统桌面会在 1–2 秒内自动刷新为对应图标（支持与「千纱炭灰 / 千纱柔粉」主题搭配）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    DesktopIconChoiceCard(
                        drawableRes = R.drawable.chisa_icon_dark,
                        title = "千纱炭灰（默认主标）",
                        subtitle = "深炭底扒键盘",
                        selected = currentIconStyle == LauncherIconSwitcher.STYLE_DARK,
                        onClick = {
                            LauncherIconSwitcher.switchTo(context, LauncherIconSwitcher.STYLE_DARK)
                            currentIconStyle = LauncherIconSwitcher.STYLE_DARK
                            Toast.makeText(context, "已切换为「千纱炭灰」桌面图标", Toast.LENGTH_SHORT).show()
                        }
                    )
                    DesktopIconChoiceCard(
                        drawableRes = R.drawable.chisa_icon_pink,
                        title = "千纱柔粉（浅色备选）",
                        subtitle = "柔粉斜键盘 + ✦",
                        selected = currentIconStyle == LauncherIconSwitcher.STYLE_PINK,
                        onClick = {
                            LauncherIconSwitcher.switchTo(context, LauncherIconSwitcher.STYLE_PINK)
                            currentIconStyle = LauncherIconSwitcher.STYLE_PINK
                            Toast.makeText(context, "已切换为「千纱柔粉」桌面图标", Toast.LENGTH_SHORT).show()
                        }
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun DesktopIconChoiceCard(
    drawableRes: Int,
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Image(
                painter = painterResource(drawableRes),
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(54.dp)
                    .clip(RoundedCornerShape(13.dp))
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (selected) {
                    Text(
                        text = "● 当前使用",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@Composable
private fun RgbChannelSlider(label: String, value: Int, tint: Color, onChange: (Int) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "$label $value",
            style = MaterialTheme.typography.labelMedium,
            fontFamily = FontFamily.Monospace,
            color = tint,
            modifier = Modifier.width(52.dp)
        )
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.toInt().coerceIn(0, 255)) },
            valueRange = 0f..255f,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun LiveSoftKeyboardPreview(
    palette: ResolvedKeyboardPalette,
    mode: PreviewLayoutMode,
    splitHalfPct: Int,
    heightLevel: Int,
    numpadLeft: Boolean,
    toolbarOrder: List<String> = SoftToolbarItem.defaultOrderIds,
    toolbarHidden: Set<String> = emptySet(),
    toolbarAlign: Int = 0
) {
    val keyH = when (heightLevel) {
        0 -> 24.dp
        2 -> 31.dp
        else -> 27.dp
    }
    val halfW = splitHalfPct.coerceIn(AppPrefs.MIN_SPLIT_HALF_PERCENT, AppPrefs.MAX_SPLIT_HALF_PERCENT).toFloat()
    val gapW = (100f - halfW * 2f).coerceAtLeast(10f)
    val gap = 4.dp

    val visibleToolbar = toolbarOrder.filterNot { it in toolbarHidden }.filter { id ->
        if (id == SoftToolbarItem.WIDTH.id) mode != PreviewLayoutMode.FULL else true
    }

    fun previewLabelFor(id: String): Pair<String, Boolean> = when (id) {
        SoftToolbarItem.SPLIT.id -> (if (mode == PreviewLayoutMode.FULL) "◫ 分体" else "◫ 合拢") to false
        SoftToolbarItem.CLIPBOARD.id -> "剪贴板" to false
        SoftToolbarItem.EMOJI.id -> "表情" to false
        SoftToolbarItem.EDIT.id -> "⟨I⟩ 编辑" to false
        SoftToolbarItem.WIDTH.id -> "－ 宽${splitHalfPct}% ＋" to true
        SoftToolbarItem.HEIGHT.id -> "高" to false
        SoftToolbarItem.FLOATING.id -> "悬浮" to false
        else -> id to false
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(palette.panelBg)
            .border(1.dp, palette.borderColor, RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // Preview Top Bar (live reflects toolbar order, visibility & alignment!)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (mode != PreviewLayoutMode.FULL && toolbarAlign == 2) {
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
                    horizontalArrangement = if (toolbarAlign == 1) {
                        Arrangement.spacedBy(5.dp, Alignment.End)
                    } else {
                        Arrangement.spacedBy(5.dp)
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

        when (mode) {
            PreviewLayoutMode.FULL -> {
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
            PreviewLayoutMode.SPLIT_ABC -> {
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
            PreviewLayoutMode.SPLIT_123 -> {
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
