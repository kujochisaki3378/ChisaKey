package com.padkeyext.ui

import android.content.res.Configuration
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.padkeyext.R
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.prefs.SoftKeyboardOrientationProfile
import com.padkeyext.ime.KeyboardThemePresets
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import androidx.compose.runtime.snapshots.SnapshotStateMap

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
    var previewSystemDarkOverride by remember { mutableStateOf<Boolean?>(null) }
    val effectivePreviewDark = if (settings.kbThemeId == KeyboardThemePresets.ID_SYSTEM) {
        previewSystemDarkOverride ?: systemDark
    } else {
        systemDark
    }
    val palette = KeyboardThemePresets.resolve(settings, effectivePreviewDark)

    var editingLandscape by remember { mutableStateOf(config.orientation == Configuration.ORIENTATION_LANDSCAPE) }
    val activeProfile = settings.softProfile(editingLandscape)
    var currentIconStyle by remember { mutableStateOf(LauncherIconSwitcher.currentStyle(context)) }
    var showPhysicalBarPreview by remember { mutableStateOf(false) }

    var previewMode by remember {
        mutableStateOf(
            if (activeProfile.splitEnabled && !activeProfile.floating) PreviewLayoutMode.SPLIT_ABC else PreviewLayoutMode.FULL
        )
    }
    var editingChannel by remember { mutableStateOf<ColorChannel?>(null) }

    val controlsScrollState = rememberScrollState()
    val scrollScope = rememberCoroutineScope()
    val sectionAnchors = remember { mutableStateMapOf<String, Int>() }
    var isProgrammaticScroll by remember { mutableStateOf(false) }

    fun kbModeForProfile(prof: SoftKeyboardOrientationProfile): PreviewLayoutMode =
        if (prof.splitEnabled && !prof.floating) PreviewLayoutMode.SPLIT_ABC else PreviewLayoutMode.FULL

    fun scrollToAnchor(anchorKey: String) {
        val targetY = sectionAnchors[anchorKey] ?: return
        scrollScope.launch {
            isProgrammaticScroll = true
            try {
                controlsScrollState.animateScrollTo(targetY.coerceAtLeast(0))
            } finally {
                isProgrammaticScroll = false
            }
        }
    }

    fun selectPreviewAndJump(mode: PreviewLayoutMode) {
        previewMode = mode
        val anchorKey = when (mode) {
            PreviewLayoutMode.SPLIT_ABC, PreviewLayoutMode.FULL -> "SOFT_KB"
            PreviewLayoutMode.SPLIT_123 -> "NUMPAD_123"
            PreviewLayoutMode.SYMBOL -> "SYMBOL"
            PreviewLayoutMode.CLIPBOARD -> "CLIPBOARD"
        }
        scrollToAnchor(anchorKey)
    }

    // Reverse sync: manually scrolling the settings list automatically updates the top preview tab!
    LaunchedEffect(controlsScrollState) {
        snapshotFlow { controlsScrollState.value to controlsScrollState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { (scrollY, inProgress) ->
                if (!inProgress || isProgrammaticScroll) return@collect
                val probe = scrollY + 90
                val softKbY = sectionAnchors["SOFT_KB"] ?: Int.MAX_VALUE
                val numpadY = sectionAnchors["NUMPAD_123"] ?: Int.MAX_VALUE
                val symbolY = sectionAnchors["SYMBOL"] ?: Int.MAX_VALUE
                val clipY = sectionAnchors["CLIPBOARD"] ?: Int.MAX_VALUE
                val toolbarY = sectionAnchors["TOOLBAR"] ?: Int.MAX_VALUE
                val iconY = sectionAnchors["ICON"] ?: Int.MAX_VALUE
                val inferred = when {
                    probe >= iconY -> null
                    probe >= toolbarY -> kbModeForProfile(settings.softProfile(editingLandscape))
                    probe >= clipY -> PreviewLayoutMode.CLIPBOARD
                    probe >= symbolY -> PreviewLayoutMode.SYMBOL
                    probe >= numpadY && (symbolY - numpadY > 40) -> PreviewLayoutMode.SPLIT_123
                    probe >= softKbY -> kbModeForProfile(settings.softProfile(editingLandscape))
                    else -> null
                }
                if (inferred != null && previewMode != inferred) {
                    previewMode = inferred
                }
            }
    }

    fun currentChannelColor(channel: ColorChannel): Int {
        if (settings.kbThemeId == KeyboardThemePresets.ID_SYSTEM) {
            val pairedId = if (effectivePreviewDark) settings.kbSystemDarkThemeId else settings.kbSystemLightThemeId
            val customMatch = settings.customThemePresets.firstOrNull { it.id == pairedId }
            if (customMatch != null) {
                return when (channel) {
                    ColorChannel.BG -> customMatch.bgColor
                    ColorChannel.KEY -> customMatch.keyColor
                    ColorChannel.FN -> customMatch.fnColor
                    ColorChannel.ACCENT -> customMatch.accentColor
                    ColorChannel.TEXT -> customMatch.textColor
                }
            }
            val builtIn = KeyboardThemePresets.presetById(pairedId)
                ?: if (effectivePreviewDark) KeyboardThemePresets.DARK else KeyboardThemePresets.LIGHT
            return when (channel) {
                ColorChannel.BG -> builtIn.bgArgb
                ColorChannel.KEY -> builtIn.keyArgb
                ColorChannel.FN -> builtIn.fnArgb
                ColorChannel.ACCENT -> builtIn.accentArgb
                ColorChannel.TEXT -> builtIn.textArgb
            }
        }
        val base = when {
            settings.kbThemeId == KeyboardThemePresets.ID_CUSTOM || settings.kbThemeId.startsWith("user_") -> null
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

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {

        AppearancePinnedPreviewCard(
            settings = settings, palette = palette, previewMode = previewMode, onPreviewModeChange = { previewMode = it },
            editingLandscape = editingLandscape, onEditingLandscapeChange = { editingLandscape = it }, activeProfile = activeProfile,
            effectivePreviewDark = effectivePreviewDark, onSystemDarkOverrideChange = { previewSystemDarkOverride = it },
            showPhysicalBarPreview = showPhysicalBarPreview, onShowPhysicalBarPreviewChange = { showPhysicalBarPreview = it },
            kbModeForProfile = { prof -> kbModeForProfile(prof) }, selectPreviewAndJump = { mode -> selectPreviewAndJump(mode) },
            scrollToAnchor = { anchor -> scrollToAnchor(anchor) }
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(controlsScrollState),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {

            AppearanceThemeCard(
                settings = settings, effectivePreviewDark = effectivePreviewDark,
                onSystemDarkOverrideChange = { previewSystemDarkOverride = it },
                editingChannel = editingChannel, onEditingChannelChange = { editingChannel = it },
                currentChannelColor = { channel -> currentChannelColor(channel) }, sectionAnchors = sectionAnchors
            )
            AppearanceDetailStyleCard(settings = settings)

            AppearanceClipboardCard(
                settings = settings, previewMode = previewMode, onPreviewModeChange = { previewMode = it },
                editingLandscape = editingLandscape, onEditingLandscapeChange = { editingLandscape = it },
                sectionAnchors = sectionAnchors
            )
            AppearanceToolbarCard(
                settings = settings, previewMode = previewMode, onPreviewModeChange = { previewMode = it },
                activeProfile = activeProfile, kbModeForProfile = { prof -> kbModeForProfile(prof) },
                sectionAnchors = sectionAnchors
            )
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { sectionAnchors["ICON"] = it.positionInParent().y.toInt() },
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppearanceThemeCard(
    settings: PadKeySettings,
    effectivePreviewDark: Boolean,
    onSystemDarkOverrideChange: (Boolean?) -> Unit,
    editingChannel: ColorChannel?,
    onEditingChannelChange: (ColorChannel?) -> Unit,
    currentChannelColor: (ColorChannel) -> Int,
    sectionAnchors: SnapshotStateMap<String, Int>
) {
    val context = LocalContext.current
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { sectionAnchors["THEME"] = it.positionInParent().y.toInt() },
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
                        onEditingChannelChange(null)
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
                        onEditingChannelChange(null)
                        AppPrefs.setKeyboardThemePreset(KeyboardThemePresets.ID_SYSTEM)
                    },
                    label = { Text("跟随系统") }
                )
                KeyboardThemePresets.selectablePresets.forEach { preset ->
                    FilterChip(
                        selected = settings.kbThemeId == preset.id,
                        onClick = {
                            onEditingChannelChange(null)
                            onSystemDarkOverrideChange(null)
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

            // Separate Day / Night theme pairing when "跟随系统" is active
            if (settings.kbThemeId == KeyboardThemePresets.ID_SYSTEM) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.32f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "跟随系统 · 日夜皮肤独立配对",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = if (effectivePreviewDark) "预览：深色" else "预览：浅色",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = "☀️ 浅色模式时使用（支持内置皮肤与自定义预设）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            KeyboardThemePresets.selectablePresets.forEach { preset ->
                                FilterChip(
                                    selected = settings.kbSystemLightThemeId == preset.id,
                                    onClick = {
                                        onSystemDarkOverrideChange(false)
                                        AppPrefs.setSystemLightThemeId(preset.id)
                                    },
                                    leadingIcon = {
                                        Box(
                                            modifier = Modifier
                                                .size(12.dp)
                                                .clip(CircleShape)
                                                .background(Color(preset.accentArgb))
                                                .border(1.5.dp, Color(preset.bgArgb), CircleShape)
                                        )
                                    },
                                    label = { Text(preset.label) }
                                )
                            }
                            settings.customThemePresets.forEach { custom ->
                                FilterChip(
                                    selected = settings.kbSystemLightThemeId == custom.id,
                                    onClick = {
                                        onSystemDarkOverrideChange(false)
                                        AppPrefs.setSystemLightThemeId(custom.id)
                                    },
                                    leadingIcon = {
                                        Box(
                                            modifier = Modifier
                                                .size(12.dp)
                                                .clip(CircleShape)
                                                .background(Color(custom.accentColor))
                                                .border(1.5.dp, Color(custom.bgColor), CircleShape)
                                        )
                                    },
                                    label = { Text(custom.name) }
                                )
                            }
                        }
                        HorizontalDivider(thickness = 0.5.dp)
                        Text(
                            text = "🌙 深色模式时使用（支持内置皮肤与自定义预设）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            KeyboardThemePresets.selectablePresets.forEach { preset ->
                                FilterChip(
                                    selected = settings.kbSystemDarkThemeId == preset.id,
                                    onClick = {
                                        onSystemDarkOverrideChange(true)
                                        AppPrefs.setSystemDarkThemeId(preset.id)
                                    },
                                    leadingIcon = {
                                        Box(
                                            modifier = Modifier
                                                .size(12.dp)
                                                .clip(CircleShape)
                                                .background(Color(preset.accentArgb))
                                                .border(1.5.dp, Color(preset.bgArgb), CircleShape)
                                        )
                                    },
                                    label = { Text(preset.label) }
                                )
                            }
                            settings.customThemePresets.forEach { custom ->
                                FilterChip(
                                    selected = settings.kbSystemDarkThemeId == custom.id,
                                    onClick = {
                                        onSystemDarkOverrideChange(true)
                                        AppPrefs.setSystemDarkThemeId(custom.id)
                                    },
                                    leadingIcon = {
                                        Box(
                                            modifier = Modifier
                                                .size(12.dp)
                                                .clip(CircleShape)
                                                .background(Color(custom.accentColor))
                                                .border(1.5.dp, Color(custom.bgColor), CircleShape)
                                        )
                                    },
                                    label = { Text(custom.name) }
                                )
                            }
                        }
                    }
                }
            }

            // User Custom Theme Presets (Item 4: save / switch / rename / delete)
            var showSavePresetBox by remember { mutableStateOf(false) }
            var presetNameDraft by remember { mutableStateOf("") }
            var renamingPresetId by remember { mutableStateOf<String?>(null) }
            var renameDraft by remember { mutableStateOf("") }
            val activeCustomPreset = settings.customThemePresets.firstOrNull { it.id == settings.kbThemeId }

            HorizontalDivider(thickness = 0.5.dp)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "我的自定义主题预设 (${settings.customThemePresets.size})",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                TextButton(onClick = {
                    showSavePresetBox = !showSavePresetBox
                    if (showSavePresetBox && presetNameDraft.isBlank()) {
                        presetNameDraft = "我的配色 ${settings.customThemePresets.size + 1}"
                    }
                }) {
                    Text(if (showSavePresetBox) "收起" else "+ 保存当前为预设")
                }
            }

            if (showSavePresetBox) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = presetNameDraft,
                        onValueChange = { presetNameDraft = it.take(20) },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("预设名称") }
                    )
                    Button(onClick = {
                        val saved = AppPrefs.saveCustomThemePreset(
                            name = presetNameDraft,
                            bgColor = currentChannelColor(ColorChannel.BG),
                            keyColor = currentChannelColor(ColorChannel.KEY),
                            fnColor = currentChannelColor(ColorChannel.FN),
                            accentColor = currentChannelColor(ColorChannel.ACCENT),
                            textColor = currentChannelColor(ColorChannel.TEXT),
                            keyCornerDp = settings.kbKeyCornerDp
                        )
                        Toast.makeText(context, "已保存预设「${saved.name}」", Toast.LENGTH_SHORT).show()
                        presetNameDraft = ""
                        showSavePresetBox = false
                    }) { Text("保存") }
                }
            }

            if (settings.customThemePresets.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    settings.customThemePresets.forEach { preset ->
                        FilterChip(
                            selected = settings.kbThemeId == preset.id,
                            onClick = {
                                onEditingChannelChange(null)
                                renamingPresetId = null
                                AppPrefs.applyCustomThemePreset(preset)
                            },
                            leadingIcon = {
                                Box(
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clip(CircleShape)
                                        .background(Color(preset.accentColor))
                                        .border(2.dp, Color(preset.bgColor), CircleShape)
                                )
                            },
                            label = { Text(preset.name) }
                        )
                    }
                }
                if (activeCustomPreset != null) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(onClick = {
                            renamingPresetId = activeCustomPreset.id
                            renameDraft = activeCustomPreset.name
                        }) { Text("重命名「${activeCustomPreset.name}」") }
                        OutlinedButton(onClick = {
                            renamingPresetId = null
                            AppPrefs.deleteCustomThemePreset(activeCustomPreset.id)
                            Toast.makeText(context, "已删除预设「${activeCustomPreset.name}」", Toast.LENGTH_SHORT).show()
                        }) { Text("删除预设") }
                    }
                }
                if (renamingPresetId != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = renameDraft,
                            onValueChange = { renameDraft = it.take(20) },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            label = { Text("新预设名称") }
                        )
                        Button(onClick = {
                            AppPrefs.renameCustomThemePreset(renamingPresetId!!, renameDraft)
                            renamingPresetId = null
                        }) { Text("确定") }
                    }
                }
            }

            AppearanceColorPicker(
                settings = settings, editingChannel = editingChannel,
                onEditingChannelChange = onEditingChannelChange, currentChannelColor = currentChannelColor
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppearanceColorPicker(
    settings: PadKeySettings,
    editingChannel: ColorChannel?,
    onEditingChannelChange: (ColorChannel?) -> Unit,
    currentChannelColor: (ColorChannel) -> Int
) {
    var hexDraft by remember { mutableStateOf("") }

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

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                                onEditingChannelChange(null)
                            } else {
                                onEditingChannelChange(channel)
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
                                TextButton(onClick = { onEditingChannelChange(null) }) { Text("收起") }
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

@Composable
private fun AppearanceDetailStyleCard(settings: PadKeySettings) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "细节样式",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            SettingSwitchRow(
                title = "竖屏拼音候选条：拼音单独顶出一行",
                subtitle = "竖屏开启后在候选条上方独立占一行显示拼音，绝不遮挡上方输入框",
                checked = settings.effectivePinnedPinyinRow(isLandscape = false),
                onCheckedChange = { AppPrefs.setSoftPinnedPinyinRow(isLandscape = false, enabled = it) }
            )
            SettingSwitchRow(
                title = "横屏拼音候选条：拼音单独顶出一行",
                subtitle = "横屏独立控制（关闭时保持轻巧悬浮气泡，节省横屏竖向视野）",
                checked = settings.effectivePinnedPinyinRow(isLandscape = true),
                onCheckedChange = { AppPrefs.setSoftPinnedPinyinRow(isLandscape = true, enabled = it) }
            )
            SettingSwitchRow(
                title = "空格键显示极简图形",
                subtitle = "开启时显示极简空格槽线条，关闭则显示「空格 / space」文字",
                checked = settings.softSpacebarGraphic,
                onCheckedChange = { AppPrefs.setSoftSpacebarGraphic(it) }
            )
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