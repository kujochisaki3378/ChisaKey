package com.padkeyext.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.padkeyext.data.pinyin.T9PinyinEngine
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.ime.SoftHapticFeedback
import com.padkeyext.ime.SoftHapticKind
import kotlin.math.roundToInt

/* ---------------------------------------------------------------------------------------------
 * KEYBOARD hub helpers (settings-s2 T1).
 * Extracted here so the main SettingsSoftKeyboardSections.kt stays comfortably under the 1600
 * line/file cap while the unified hub keeps every tablet + phone feature.
 * ------------------------------------------------------------------------------------------- */

/** Shared card chrome so every hub card looks identical to the legacy tablet/phone sections. */
@Composable
internal fun SoftKeyboardHubCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            content()
        }
    }
}

/** Card header with an optional badge (e.g. 「仅当前方向生效」 / 「竖屏与横屏共用」). */
@Composable
internal fun SoftKeyboardSectionHeader(
    title: String,
    badge: String? = null,
    subtitle: String? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (badge != null) {
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
    }
}

/* ---------------------------------- per-key flick/long-press editor -------------------------- */

private data class FlickCellSpec(val keyId: String, val mainLabel: String, val defaultSub: String)

private val DEFAULT_FLICK_SUBS_26: Map<String, String> = mapOf(
    "q" to "1", "w" to "2", "e" to "3", "r" to "4", "t" to "5",
    "y" to "6", "u" to "7", "i" to "8", "o" to "9", "p" to "0",
    "a" to "~", "s" to "！", "d" to "@", "f" to "#", "g" to "%",
    "h" to "“", "j" to "”", "k" to "*", "l" to "？",
    "z" to "（", "x" to "）", "c" to "-", "v" to "_", "b" to "：",
    "n" to "；", "m" to "、", "," to "、", "." to "…"
)

private fun buildFlickEditorRows(activeLayout: ChineseKeyLayout): List<List<FlickCellSpec>> = when (activeLayout) {
    ChineseKeyLayout.QWERTY_26 -> listOf(
        listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p").map {
            FlickCellSpec(it, it.uppercase(), DEFAULT_FLICK_SUBS_26[it].orEmpty())
        },
        listOf("a", "s", "d", "f", "g", "h", "j", "k", "l").map {
            FlickCellSpec(it, it.uppercase(), DEFAULT_FLICK_SUBS_26[it].orEmpty())
        },
        listOf("z", "x", "c", "v", "b", "n", "m", ",", ".").map {
            FlickCellSpec(it, it.uppercase(), DEFAULT_FLICK_SUBS_26[it].orEmpty())
        }
    )
    ChineseKeyLayout.COMPACT_18 -> T9PinyinEngine.layout18Rows.mapIndexed { rowIdx, row ->
        val base = row.map { FlickCellSpec(it.keyChar.toString(), it.label, it.defaultSub) }
        if (rowIdx == 2) {
            base + listOf(FlickCellSpec(",", "，", "、"), FlickCellSpec(".", "。", "…"))
        } else {
            base
        }
    }
    ChineseKeyLayout.COMPACT_14 -> T9PinyinEngine.layout14Rows.mapIndexed { rowIdx, row ->
        val base = row.map { FlickCellSpec(it.keyChar.toString(), it.label, it.defaultSub) }
        if (rowIdx == 2) {
            base + listOf(FlickCellSpec(",", "，", "、"), FlickCellSpec(".", "。", "…"))
        } else {
            base
        }
    }
    ChineseKeyLayout.T9_9 -> listOf(
        listOf(FlickCellSpec("t9_1", "@ /", "1"), FlickCellSpec("t9_2", "ABC", "2"), FlickCellSpec("t9_3", "DEF", "3")),
        listOf(FlickCellSpec("t9_4", "GHI", "4"), FlickCellSpec("t9_5", "JKL", "5"), FlickCellSpec("t9_6", "MNO", "6")),
        listOf(FlickCellSpec("t9_7", "PQRS", "7"), FlickCellSpec("t9_8", "TUV", "8"), FlickCellSpec("t9_9", "WXYZ", "9"))
    )
}

/**
 * Layout-synchronised per-key flick / long-press output editor (collapsed by default for 120fps
 * phone scroll). Preserved verbatim from the legacy phone soft-keyboard page.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SoftKeyFlickEditorCard(
    settings: PadKeySettings,
    activeLayout: ChineseKeyLayout
) {
    var showFlickEditor by remember { mutableStateOf(false) }
    var editingLayout by remember(activeLayout) { mutableStateOf(activeLayout) }
    var editingKeyId by remember(editingLayout) { mutableStateOf<String?>(null) }
    var editingKeyDisplay by remember(editingLayout) { mutableStateOf("") }
    var draftFlick by remember { mutableStateOf("") }
    val editorRows = remember(editingLayout) { buildFlickEditorRows(editingLayout) }

    SoftKeyboardHubCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { showFlickEditor = !showFlickEditor },
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "逐键自定义上滑 / 长按内容（当前：${editingLayout.label}）",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "已自定义 ${settings.softKeyFlickMap.size} 键 · 可直接切换要编辑的布局",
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
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ChineseKeyLayout.entries.forEach { layout ->
                    FilterChip(
                        selected = editingLayout == layout,
                        onClick = { editingLayout = layout },
                        label = { Text(layout.label) }
                    )
                }
            }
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

/* ------------------------------------ layout JSON share ------------------------------------- */

/** Shareable per-layout JSON config export / import (preserved from the legacy phone page). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SoftLayoutJsonShareCard(settings: PadKeySettings) {
    val context = LocalContext.current
    var showJsonBox by remember { mutableStateOf(false) }
    var jsonDraft by remember { mutableStateOf("") }

    SoftKeyboardHubCard {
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
        if (showJsonBox) {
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

/* -------------------------------- haptic per-scene gating ----------------------------------- */

/** Human labels for the five [SoftHapticKind] scenes (persisted by enum name, never by label). */
internal fun softHapticKindLabel(kind: SoftHapticKind): String = when (kind) {
    SoftHapticKind.CHAR_TAP -> "字符轻点"
    SoftHapticKind.BACKSPACE_OR_FN -> "退格与功能键"
    SoftHapticKind.LONG_PRESS_OR_FLICK -> "长按与上滑"
    SoftHapticKind.GLIDE_STEP -> "滑移光标"
    SoftHapticKind.CANDIDATE_COMMIT -> "候选上屏"
}

/** Per-scene haptic FilterChips: checked == kind NOT in [PadKeySettings.disabledSoftHapticKinds]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SoftHapticSceneChips(settings: PadKeySettings) {
    val view = LocalView.current
    Text("按场景细分震动（关闭某一类不影响其他场景）", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SoftHapticKind.entries.forEach { kind ->
            val kindEnabled = kind.name !in settings.disabledSoftHapticKinds
            FilterChip(
                selected = kindEnabled,
                onClick = {
                    AppPrefs.setSoftHapticKindEnabled(kind.name, !kindEnabled)
                    if (!kindEnabled) {
                        // Re-enabling a scene previews that exact kind (existing haptic test helper).
                        SoftHapticFeedback.perform(view, kind)
                    }
                },
                label = { Text(softHapticKindLabel(kind)) }
            )
        }
    }
    Text(
        text = "已关闭 ${settings.disabledSoftHapticKinds.size} 类震动场景；字符轻点关闭后其余场景仍会震动",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/**
 * Existing haptic diagnostic helper (system haptic toggle detection + one-tap test), preserved from
 * the legacy general page so users can still troubleshoot silent motors.
 */
@Composable
internal fun SoftHapticDiagnosticBlock() {
    val context = LocalContext.current
    val view = LocalView.current
    var checkTick by remember { mutableIntStateOf(0) }
    val systemHapticEnabled = remember(context, checkTick) {
        runCatching {
            Settings.System.getInt(
                context.contentResolver,
                Settings.System.HAPTIC_FEEDBACK_ENABLED,
                1
            ) != 0
        }.getOrDefault(true)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedButton(onClick = { SoftHapticFeedback.perform(view, SoftHapticKind.CHAR_TAP) }) {
            Text("试听当前触感")
        }
        OutlinedButton(onClick = { checkTick++ }) { Text("重新检测系统触感") }
    }

    if (!systemHapticEnabled) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f),
            border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.55f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "检测到系统「触感反馈」未开启",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                Text(
                    text = "OriginOS / 部分定制系统在关闭系统触感反馈时会拦截所有输入法震动。请前往系统「声音与振动」打开「触感反馈 / 系统触感」。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                Button(onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_SOUND_SETTINGS).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                        )
                    }
                }) { Text("去开启系统触感") }
            }
        }
    }
}

/* ------------------------------ collapsible advanced sections ------------------------------- */

/**
 * Collapsed-by-default fine-tuning parameters for the LAYOUT tab:
 * bottom chin height & horizontal padding sliders + candidate micro-trackpad width slider.
 */
@Composable
internal fun SoftLayoutAdvancedSection(
    settings: PadKeySettings,
    editingLandscape: Boolean
) {
    val profile = if (editingLandscape) settings.landscapeSoftProfile else settings.portraitSoftProfile
    val orientLabel = if (editingLandscape) "横屏独立" else "竖屏独立"
    CollapsibleAdvancedSection(
        title = "进阶微调",
        subtitle = "底部垫高条高度 (${profile.bottomChinHeightDp}dp) 与左右留白 (${profile.bottomChinHorizontalPaddingDp}dp) · 微触控板宽度 (${profile.candidateTrackpadWidthDp}dp)",
        badge = orientLabel,
        defaultExpanded = false,
        matchKeys = setOf(
            SettingsSectionKeys.LAYOUT_CHIN_TUNE,
            SettingsSectionKeys.LAYOUT_TRACKPAD_WIDTH
        )
    ) {
        CollapsibleAdvancedItemBlock(sectionKey = SettingsSectionKeys.LAYOUT_CHIN_TUNE) {
            Text(
                text = "底部垫高条高度与左右留白（$orientLabel）",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            if (!profile.bottomChinEnabled) {
                Text(
                    text = "当前未开启上方「底部快捷垫高条」，开启后下方参数即时生效",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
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
        }

        CollapsibleAdvancedItemBlock(sectionKey = SettingsSectionKeys.LAYOUT_TRACKPAD_WIDTH) {
            Text(
                text = "候选栏微触控板像素宽度（$orientLabel）",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            if (!profile.enableCandidateTrackpad) {
                Text(
                    text = "开启上方「候选栏微触控选词条」（分体 / 宽屏 / 横屏）后生效",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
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

/**
 * Collapsed-by-default fine-tuning parameters for the GESTURES tab:
 * long-press delay ms slider, per-scene haptic toggles, and touch hit-offset auto-learn / reset.
 */
@Composable
internal fun SoftGesturesAdvancedSection(settings: PadKeySettings) {
    val context = LocalContext.current
    CollapsibleAdvancedSection(
        title = "进阶微调",
        subtitle = "长按延时 (${settings.softLongPressDelayMs}ms) · 按场景细分震动（已关 ${settings.disabledSoftHapticKinds.size} 类） · 触控热区偏移校准",
        defaultExpanded = false,
        matchKeys = setOf(
            SettingsSectionKeys.GESTURES_LONG_PRESS_DELAY,
            SettingsSectionKeys.GESTURES_HAPTIC_SCENES,
            SettingsSectionKeys.GESTURES_TOUCH_CALIBRATION
        )
    ) {
        CollapsibleAdvancedItemBlock(sectionKey = SettingsSectionKeys.GESTURES_LONG_PRESS_DELAY) {
            Text(
                text = "长按触发延时：${settings.softLongPressDelayMs} ms（${AppPrefs.MIN_SOFT_LONG_PRESS_DELAY_MS}–${AppPrefs.MAX_SOFT_LONG_PRESS_DELAY_MS} ms）",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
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

        CollapsibleAdvancedItemBlock(sectionKey = SettingsSectionKeys.GESTURES_HAPTIC_SCENES) {
            if (!settings.enableSoftHapticFeedback) {
                Text(
                    text = "当前未开启上方「按键震动反馈」，开启后分场景设置生效",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            SoftHapticSceneChips(settings = settings)
        }

        CollapsibleAdvancedItemBlock(sectionKey = SettingsSectionKeys.GESTURES_TOUCH_CALIBRATION) {
            Text(
                text = "触控热区偏移校准",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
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
