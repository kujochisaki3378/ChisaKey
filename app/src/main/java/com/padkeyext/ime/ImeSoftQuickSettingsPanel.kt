package com.padkeyext.ime

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.padkeyext.data.pinyin.ShuangpinScheme
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.SoftKeyboardSettingsSlice
import com.padkeyext.data.prefs.SoftOneHandedMode

private val QUICK_SHUANGPIN_OPTIONS: List<Pair<ShuangpinScheme, String>> = listOf(
    ShuangpinScheme.OFF to "全拼",
    ShuangpinScheme.XIAOHE to "小鹤",
    ShuangpinScheme.ZIRANMA to "自然码",
    ShuangpinScheme.MSPY to "微软",
    ShuangpinScheme.SOGOU to "搜狗"
)

/**
 * Top bar shown while [ImeSoftQuickSettingsPanel] is expanded in place of the main key grid.
 * Keeps the exact 38dp height of [SoftTopBar] so toggling quick settings causes zero height jump.
 */
@Composable
internal fun SoftQuickSettingsTopBar(
    palette: SoftKbPalette,
    isLandscape: Boolean,
    isCompactPhone: Boolean,
    onOpenAllSettings: () -> Unit,
    onClose: () -> Unit
) {
    val view = LocalView.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "快捷设置",
            fontSize = if (isCompactPhone) 13.5.sp else 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.keyText,
            maxLines = 1,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
        )
        Text(
            text = if (isLandscape) "横屏" else "竖屏",
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            color = palette.subText,
            maxLines = 1,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(palette.pillBg)
                .padding(horizontal = 6.dp, vertical = 3.dp)
        )
        Spacer(modifier = Modifier.weight(1f))
        SoftToolbarPill(
            label = "全部设置 ›",
            palette = palette,
            compact = isCompactPhone,
            onClick = {
                SoftHapticFeedback.perform(view, SoftHapticKind.BACKSPACE_OR_FN)
                onOpenAllSettings()
            }
        )
        SoftToolbarPill(
            label = "返回键盘",
            palette = palette,
            accent = true,
            compact = isCompactPhone,
            onClick = {
                SoftHapticFeedback.perform(view, SoftHapticKind.BACKSPACE_OR_FN)
                onClose()
            }
        )
    }
}

/**
 * In-place soft keyboard Quick Settings panel.
 * Matches the exact [height] of the main keyboard grid so opening/closing has zero layout jump,
 * consumes only the narrow [SoftKeyboardSettingsSlice], and writes directly via [AppPrefs] setters.
 */
@Composable
internal fun ImeSoftQuickSettingsPanel(
    settings: SoftKeyboardSettingsSlice,
    palette: SoftKbPalette,
    height: Dp,
    isLandscape: Boolean,
    isWideScreen: Boolean,
    isFloating: Boolean,
    onToggleSplit: () -> Unit,
    onToggleFloating: () -> Unit
) {
    val view = LocalView.current
    val profile = settings.softProfile(isLandscape)
    val activeLayout = profile.chineseKeyLayout
    val fuzzyMasterEnabled = settings.fuzzyRetroflex || settings.fuzzyNasal || settings.fuzzyInitialNLFR
    val twoColumn = isWideScreen && !isFloating
    val showSplitToggle = isWideScreen && !isFloating

    val languageAndModeCard: @Composable () -> Unit = {
        QuickSectionCard(
            title = "语言与模式",
            trailing = if (isLandscape) "当前横屏" else "当前竖屏",
            palette = palette
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                QuickSegmentedScriptToggle(
                    isTraditional = settings.enableTraditionalChinese,
                    palette = palette,
                    modifier = Modifier.weight(1.1f),
                    onSelectTraditional = { trad ->
                        SoftHapticFeedback.perform(view, SoftHapticKind.CHAR_TAP)
                        AppPrefs.setEnableTraditionalChinese(trad)
                    }
                )
                if (showSplitToggle) {
                    QuickToggleChip(
                        label = "分体",
                        checked = profile.splitEnabled,
                        palette = palette,
                        modifier = Modifier.weight(0.95f),
                        onClick = {
                            SoftHapticFeedback.perform(view, SoftHapticKind.CHAR_TAP)
                            onToggleSplit()
                        }
                    )
                }
                QuickToggleChip(
                    label = "悬浮",
                    checked = profile.floating,
                    palette = palette,
                    modifier = Modifier.weight(0.95f),
                    onClick = {
                        SoftHapticFeedback.perform(view, SoftHapticKind.CHAR_TAP)
                        onToggleFloating()
                    }
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ChineseKeyLayout.entries.forEach { layout ->
                    val selected = activeLayout == layout
                    QuickChoicePill(
                        label = layout.shortLabel,
                        selected = selected,
                        palette = palette,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            SoftHapticFeedback.perform(view, SoftHapticKind.CHAR_TAP)
                            AppPrefs.setChineseKeyLayout(isLandscape, layout)
                        }
                    )
                }
            }
            if (!isWideScreen && !isLandscape && !isFloating) {
                val oneHanded = settings.softPortraitOneHandedMode
                val oneHandedLabel = when (oneHanded) {
                    SoftOneHandedMode.OFF -> "关"
                    SoftOneHandedMode.LEFT -> "左"
                    SoftOneHandedMode.RIGHT -> "右"
                }
                QuickToggleChip(
                    label = "单手: $oneHandedLabel",
                    checked = oneHanded != SoftOneHandedMode.OFF,
                    palette = palette,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        SoftHapticFeedback.perform(view, SoftHapticKind.CHAR_TAP)
                        AppPrefs.cycleSoftPortraitOneHandedMode()
                    }
                )
            }
        }
    }

    val pinyinSchemeCard: @Composable () -> Unit = {
        QuickSectionCard(
            title = "拼音方案",
            trailing = settings.shuangpinScheme.label,
            palette = palette
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                QUICK_SHUANGPIN_OPTIONS.forEach { (scheme, shortLabel) ->
                    val selected = settings.shuangpinScheme == scheme
                    FilterChip(
                        selected = selected,
                        onClick = {
                            SoftHapticFeedback.perform(view, SoftHapticKind.CHAR_TAP)
                            AppPrefs.setShuangpinScheme(scheme)
                        },
                        label = {
                            Text(
                                text = shortLabel,
                                fontSize = 11.5.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                            )
                        },
                        modifier = Modifier.height(30.dp),
                        shape = RoundedCornerShape(8.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = palette.keyBg,
                            labelColor = palette.keyText,
                            selectedContainerColor = palette.accentBg,
                            selectedLabelColor = palette.accentText
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = selected,
                            borderColor = palette.borderColor,
                            selectedBorderColor = palette.enterBg.copy(alpha = 0.7f),
                            borderWidth = 0.7.dp,
                            selectedBorderWidth = 1.dp
                        )
                    )
                }
            }
        }
    }

    val quickSwitchesCard: @Composable () -> Unit = {
        val inlineComposing = settings.enableInlineComposing
        val chinesePunctuation = settings.chinesePunctuation
        val cloudPinyin = settings.enableCloudPinyin
        val hapticFeedback = settings.enableSoftHapticFeedback
        val showNumberRow = profile.showNumberRow
        val switchSpecs = remember(
            fuzzyMasterEnabled,
            inlineComposing,
            chinesePunctuation,
            cloudPinyin,
            hapticFeedback,
            isLandscape,
            showNumberRow
        ) {
            listOf(
                QuickSwitchItem("模糊音", fuzzyMasterEnabled) { AppPrefs.setFuzzyMasterEnabled(!fuzzyMasterEnabled) },
                QuickSwitchItem("内联预编辑", inlineComposing) { AppPrefs.setEnableInlineComposing(!inlineComposing) },
                QuickSwitchItem("中文标点", chinesePunctuation) { AppPrefs.setChinesePunctuation(!chinesePunctuation) },
                QuickSwitchItem("云拼音", cloudPinyin) { AppPrefs.setEnableCloudPinyin(!cloudPinyin) },
                QuickSwitchItem("按键震动", hapticFeedback) { AppPrefs.setEnableSoftHapticFeedback(!hapticFeedback) },
                QuickSwitchItem("数字顶行", showNumberRow) { AppPrefs.setSoftShowNumberRow(isLandscape, !showNumberRow) }
            )
        }
        QuickSectionCard(
            title = "高频开关",
            trailing = null,
            palette = palette
        ) {
            val cols = if (twoColumn) 3 else 2
            switchSpecs.chunked(cols).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    rowItems.forEach { item ->
                        QuickToggleChip(
                            label = item.label,
                            checked = item.checked,
                            palette = palette,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                SoftHapticFeedback.perform(view, SoftHapticKind.CHAR_TAP)
                                item.onToggle()
                            }
                        )
                    }
                    repeat(cols - rowItems.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }

    val themeQuickPickCard: @Composable () -> Unit = {
        val activeThemeLabel = when {
            settings.kbThemeId == KeyboardThemePresets.ID_SYSTEM -> "跟随系统"
            else -> KeyboardThemePresets.presetById(settings.kbThemeId)?.label
                ?: settings.customThemePresets.firstOrNull { it.id == settings.kbThemeId }?.name
                ?: "自定义"
        }
        QuickSectionCard(
            title = "快捷换肤",
            trailing = activeThemeLabel,
            palette = palette
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                KeyboardThemePresets.selectablePresets.forEach { preset ->
                    val selected = settings.kbThemeId == preset.id
                    QuickThemeSwatchDot(
                        preset = preset,
                        selected = selected,
                        palette = palette,
                        onClick = {
                            SoftHapticFeedback.perform(view, SoftHapticKind.CHAR_TAP)
                            AppPrefs.setKeyboardThemePreset(
                                themeId = preset.id,
                                bgColor = preset.bgArgb,
                                keyColor = preset.keyArgb,
                                fnColor = preset.fnArgb,
                                accentColor = preset.accentArgb,
                                textColor = preset.textArgb
                            )
                        }
                    )
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (twoColumn) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.Top
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    languageAndModeCard()
                    pinyinSchemeCard()
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    quickSwitchesCard()
                    themeQuickPickCard()
                }
            }
        } else {
            languageAndModeCard()
            pinyinSchemeCard()
            quickSwitchesCard()
            themeQuickPickCard()
        }
    }
}

private data class QuickSwitchItem(
    val label: String,
    val checked: Boolean,
    val onToggle: () -> Unit
)

@Composable
private fun QuickSectionCard(
    title: String,
    trailing: String?,
    palette: SoftKbPalette,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.fnBg.copy(alpha = 0.72f))
            .border(0.7.dp, palette.borderColor, shape)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = title,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.subText,
                maxLines = 1,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
            )
            if (!trailing.isNullOrEmpty()) {
                Text(
                    text = trailing,
                    fontSize = 10.5.sp,
                    color = palette.accentText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            }
        }
        content()
    }
}

@Composable
private fun QuickSegmentedScriptToggle(
    isTraditional: Boolean,
    palette: SoftKbPalette,
    modifier: Modifier = Modifier,
    onSelectTraditional: (Boolean) -> Unit
) {
    val outerShape = RoundedCornerShape(8.dp)
    Row(
        modifier = modifier
            .height(30.dp)
            .clip(outerShape)
            .background(palette.keyBg)
            .border(0.7.dp, palette.borderColor, outerShape)
            .padding(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        listOf(false to "简", true to "繁").forEach { (trad, label) ->
            val active = isTraditional == trad
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(26.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (active) palette.enterBg else Color.Transparent)
                    .clickable { onSelectTraditional(trad) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    fontSize = 11.5.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    color = if (active) palette.enterText else palette.subText,
                    maxLines = 1,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            }
        }
    }
}

@Composable
private fun QuickChoicePill(
    label: String,
    selected: Boolean,
    palette: SoftKbPalette,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = modifier
            .height(28.dp)
            .clip(shape)
            .background(if (selected) palette.accentBg else palette.keyBg)
            .border(
                width = if (selected) 1.dp else 0.7.dp,
                color = if (selected) palette.enterBg.copy(alpha = 0.75f) else palette.borderColor,
                shape = shape
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) palette.accentText else palette.keyText,
            maxLines = 1,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
        )
    }
}

@Composable
private fun QuickToggleChip(
    label: String,
    checked: Boolean,
    palette: SoftKbPalette,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = modifier
            .height(30.dp)
            .clip(shape)
            .background(if (checked) palette.accentBg else palette.keyBg)
            .border(
                width = if (checked) 1.dp else 0.7.dp,
                color = if (checked) palette.enterBg.copy(alpha = 0.7f) else palette.borderColor,
                shape = shape
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal,
            color = if (checked) palette.accentText else palette.keyText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
            modifier = Modifier.weight(1f, fill = false)
        )
        Box(
            modifier = Modifier
                .padding(start = 4.dp)
                .size(7.dp)
                .clip(CircleShape)
                .background(if (checked) palette.enterBg else palette.subText.copy(alpha = 0.32f))
        )
    }
}

@Composable
private fun QuickThemeSwatchDot(
    preset: KeyboardThemePreset,
    selected: Boolean,
    palette: SoftKbPalette,
    onClick: () -> Unit
) {
    val bgColor = Color(preset.bgArgb)
    val accentColor = Color(preset.accentArgb)
    val checkTint = if (accentColor.luminance() > 0.6f) Color(0xFF111827) else Color.White
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(CircleShape)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) palette.enterBg else palette.borderColor,
                shape = CircleShape
            )
            .padding(2.5.dp)
            .clip(CircleShape)
            .background(bgColor)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(if (selected) 16.dp else 12.dp)
                .clip(CircleShape)
                .background(accentColor),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Text(
                    text = "✓",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = checkTint,
                    maxLines = 1,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            }
        }
    }
}
