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
import androidx.compose.material3.Switch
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
import androidx.compose.ui.unit.Dp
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
            AppearanceLayoutCard(
                settings = settings, editingLandscape = editingLandscape, onEditingLandscapeChange = { editingLandscape = it },
                previewMode = previewMode, onPreviewModeChange = { previewMode = it },
                activeProfile = activeProfile, kbModeForProfile = { prof -> kbModeForProfile(prof) }, sectionAnchors = sectionAnchors
            )
            AppearanceSymbolCard(
                settings = settings, previewMode = previewMode, onPreviewModeChange = { previewMode = it },
                editingLandscape = editingLandscape, onEditingLandscapeChange = { editingLandscape = it },
                activeProfile = activeProfile, sectionAnchors = sectionAnchors
            )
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppearanceLayoutCard(
    settings: PadKeySettings,
    editingLandscape: Boolean,
    onEditingLandscapeChange: (Boolean) -> Unit,
    previewMode: PreviewLayoutMode,
    onPreviewModeChange: (PreviewLayoutMode) -> Unit,
    activeProfile: SoftKeyboardOrientationProfile,
    kbModeForProfile: (SoftKeyboardOrientationProfile) -> PreviewLayoutMode,
    sectionAnchors: SnapshotStateMap<String, Int>
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { sectionAnchors["SOFT_KB"] = it.positionInParent().y.toInt() },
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
                    onClick = {
                        onEditingLandscapeChange(true)
                        onPreviewModeChange(kbModeForProfile(settings.softProfile(true)))
                    },
                    label = { Text("当前编辑：横屏软键盘") }
                )
                FilterChip(
                    selected = !editingLandscape,
                    onClick = {
                        onEditingLandscapeChange(false)
                        onPreviewModeChange(kbModeForProfile(settings.softProfile(false)))
                    },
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
                        onPreviewModeChange(kbModeForProfile(defaults))
                    }
                ) {
                    Text(if (editingLandscape) "恢复横屏默认" else "恢复竖屏默认")
                }
            }

            SettingSwitchRow(
                title = if (editingLandscape) "横屏分体拇指软键盘（双侧 T/Y/G/V/B）" else "竖屏分体拇指软键盘（大屏竖屏可用）",
                subtitle = "也可随时在软键盘顶栏一键切换合拢/分体，仅影响当前方向配置",
                checked = activeProfile.splitEnabled,
                onCheckedChange = { enabled ->
                    AppPrefs.setSoftSplitEnabled(editingLandscape, enabled)
                    onPreviewModeChange(if (enabled && !activeProfile.floating) PreviewLayoutMode.SPLIT_ABC else PreviewLayoutMode.FULL)
                }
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
                    onValueChange = {
                        AppPrefs.setSoftSplitHalfPercent(editingLandscape, it.toInt())
                        if (previewMode != PreviewLayoutMode.SPLIT_ABC && previewMode != PreviewLayoutMode.SPLIT_123) {
                            onPreviewModeChange(PreviewLayoutMode.SPLIT_ABC)
                        }
                    },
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
                            onClick = {
                                AppPrefs.setSoftHeightLevel(editingLandscape, lvl)
                                if (previewMode == PreviewLayoutMode.CLIPBOARD || previewMode == PreviewLayoutMode.SYMBOL) {
                                    onPreviewModeChange(kbModeForProfile(activeProfile))
                                }
                            },
                            label = { Text(label) }
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { coords ->
                        val softKbY = sectionAnchors["SOFT_KB"] ?: 0
                        sectionAnchors["NUMPAD_123"] = softKbY + coords.positionInParent().y.toInt()
                    }
            ) {
                SettingSwitchRow(
                    title = "123 数字符号页九宫格靠左",
                    subtitle = "开启后左侧为九宫格数字、右侧为三语同步标点；123 顶栏亦可随时一键换边",
                    checked = activeProfile.numpadLeft,
                    onCheckedChange = {
                        AppPrefs.setSoftNumpadLeft(editingLandscape, it)
                        onPreviewModeChange(PreviewLayoutMode.SPLIT_123)
                    }
                )
            }

            SettingSwitchRow(
                title = "单手悬浮迷你软键盘模式",
                subtitle = "缩成紧凑浮窗，可按住顶栏 ⋮⋮ 自由 2D 拖动；横竖屏独立记录",
                checked = activeProfile.floating,
                onCheckedChange = {
                    AppPrefs.setSoftFloating(editingLandscape, it)
                    onPreviewModeChange(if (it) PreviewLayoutMode.FULL else kbModeForProfile(activeProfile))
                }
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
                                onClick = {
                                    AppPrefs.setSoftFloatingAlign(editingLandscape, align)
                                    onPreviewModeChange(PreviewLayoutMode.FULL)
                                },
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
                                onClick = {
                                    AppPrefs.setSoftFloatingWidthLevel(lvl)
                                    onPreviewModeChange(PreviewLayoutMode.FULL)
                                },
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
                        onValueChange = {
                            AppPrefs.setSoftFloatingOpacityPercent(it.toInt())
                            onPreviewModeChange(PreviewLayoutMode.FULL)
                        },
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
                onCheckedChange = {
                    AppPrefs.setEnableSoftKeyPopup(it)
                    if (previewMode == PreviewLayoutMode.CLIPBOARD || previewMode == PreviewLayoutMode.SYMBOL) {
                        onPreviewModeChange(kbModeForProfile(activeProfile))
                    }
                }
            )

            HorizontalDivider()

            SettingSwitchRow(
                title = "键盘底部抬高栏（含切换输入法 / 快捷功能）",
                subtitle = "在最底行按键下方留出舒适抬高条，远离屏幕底边和手势条（分体与合拢均生效）",
                checked = settings.softKeyboardBottomChinEnabled,
                onCheckedChange = {
                    AppPrefs.setSoftKeyboardBottomChinEnabled(it)
                    if (previewMode == PreviewLayoutMode.SYMBOL) {
                        onPreviewModeChange(kbModeForProfile(activeProfile))
                    }
                }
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
                        onValueChange = {
                            AppPrefs.setSoftKeyboardBottomChinHeightDp(it.toInt())
                            if (previewMode == PreviewLayoutMode.SYMBOL) {
                                onPreviewModeChange(kbModeForProfile(activeProfile))
                            }
                        },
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
                                onClick = {
                                    AppPrefs.setSoftBottomChinRightAction(id)
                                    if (previewMode == PreviewLayoutMode.SYMBOL) {
                                        onPreviewModeChange(kbModeForProfile(activeProfile))
                                    }
                                },
                                label = { Text(label) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppearanceSymbolCard(
    settings: PadKeySettings,
    previewMode: PreviewLayoutMode,
    onPreviewModeChange: (PreviewLayoutMode) -> Unit,
    editingLandscape: Boolean,
    onEditingLandscapeChange: (Boolean) -> Unit,
    activeProfile: SoftKeyboardOrientationProfile,
    sectionAnchors: SnapshotStateMap<String, Int>
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { sectionAnchors["SYMBOL"] = it.positionInParent().y.toInt() },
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
                    text = "符号面板与 2D 拇指触控区",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                TextButton(onClick = { onPreviewModeChange(PreviewLayoutMode.SYMBOL) }) {
                    Text("预览符号面板")
                }
            }

            SettingSwitchRow(
                title = "符号触控区：松手即上屏（关闭则为滑停+轻点上屏）",
                subtitle = "开启：小框内滑选并松手直接输出（上拖到取消条可撤回）；关闭：滑停后轻点或点「上屏」输出",
                checked = activeProfile.symbolTrackpadReleaseToCommit,
                onCheckedChange = {
                    AppPrefs.setSymbolTrackpadReleaseToCommit(editingLandscape, it)
                    onPreviewModeChange(PreviewLayoutMode.SYMBOL)
                }
            )

            SettingSwitchRow(
                title = "符号面板：拇指触控区与分类栏同侧并排",
                subtitle = "开启：[分类 | 微触控 | 网格]（同侧单手操作）；关闭：分类与微触控分置两侧",
                checked = settings.symbolTrackpadSameSideAsTabs,
                onCheckedChange = {
                    AppPrefs.setSymbolTrackpadSameSideAsTabs(it)
                    onPreviewModeChange(PreviewLayoutMode.SYMBOL)
                }
            )

            SettingSwitchRow(
                title = "符号面板：拇指触控区靠左（同侧或对侧均生效）",
                subtitle = "控制触控区位于左侧或右侧；开启同侧模式时分类栏随触控区一起靠左/靠右",
                checked = activeProfile.symbolTrackpadOnLeft,
                onCheckedChange = {
                    AppPrefs.setSymbolTrackpadOnLeft(editingLandscape, it)
                    onPreviewModeChange(PreviewLayoutMode.SYMBOL)
                }
            )

            SettingSwitchRow(
                title = "手机窄屏显示符号微触控区",
                subtitle = "默认关闭以释放手机全宽大符号网格；如需在手机上使用微触控可手动开启",
                checked = settings.symbolShowTrackpadOnPhone,
                onCheckedChange = {
                    AppPrefs.setSymbolShowTrackpadOnPhone(it)
                    onEditingLandscapeChange(false)
                    onPreviewModeChange(PreviewLayoutMode.SYMBOL)
                }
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
                    onValueChange = {
                        AppPrefs.setSymbolSidebarWidthDp(editingLandscape, it.toInt())
                        onPreviewModeChange(PreviewLayoutMode.SYMBOL)
                    },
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
                    onValueChange = {
                        AppPrefs.setSymbolTrackpadWidthDp(editingLandscape, it.toInt())
                        onPreviewModeChange(PreviewLayoutMode.SYMBOL)
                    },
                    valueRange = AppPrefs.MIN_SYMBOL_TRACKPAD_WIDTH_DP.toFloat()..AppPrefs.MAX_SYMBOL_TRACKPAD_WIDTH_DP.toFloat()
                )
            }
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
