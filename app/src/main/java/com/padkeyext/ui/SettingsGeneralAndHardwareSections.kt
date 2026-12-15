package com.padkeyext.ui

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.padkeyext.data.db.AppDatabase
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.CandidatePositionMode
import com.padkeyext.data.prefs.HwSoftKeyboardPolicy
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.prefs.PostDeleteMode
import com.padkeyext.data.prefs.TriggerHotkey
import com.padkeyext.ime.KeyboardThemePresets
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * CLIPBOARD tab: 剪贴板与隐私, 符号面板微触控, 智能标点与排版.
 *
 * All settings values arrive through [settings] (never read a StateFlow in composition); every write
 * goes through the existing [AppPrefs] setters so the rest of the app stays in sync.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsClipboardAndFormattingSection(
    settings: PadKeySettings,
    database: AppDatabase
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showClearClipboardDialog by remember { mutableStateOf(false) }
    var editingLandscape by remember { mutableStateOf(false) }
    val activeProfile = settings.softProfile(editingLandscape)

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // ────────────────────────────── 剪贴板与隐私 ──────────────────────────────
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "剪贴板与隐私",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "顶栏快捷粘贴、敏感内容保护与历史清理",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                SettingSwitchRow(
                    title = "顶栏快捷粘贴 / 验证码胶囊",
                    subtitle = "在候选条上方直接显示最近剪贴板与验证码，一键粘贴",
                    checked = settings.enableTopBarClipboardSuggestion,
                    onCheckedChange = { AppPrefs.setEnableTopBarClipboardSuggestion(it) }
                )
                SettingSwitchRow(
                    title = "自动忽略密码与敏感剪贴板",
                    subtitle = "密码框、验证码与敏感字段不计入剪贴板历史",
                    checked = settings.ignoreSensitiveClips,
                    onCheckedChange = { AppPrefs.setIgnoreSensitiveClips(it) }
                )
                SettingSwitchRow(
                    title = "手机剪贴板默认展开选中条目全文",
                    subtitle = "手机窄屏打开剪贴板时优先展示选中条目的完整内容",
                    checked = settings.phoneClipboardPreviewExpanded,
                    onCheckedChange = { AppPrefs.setPhoneClipboardPreviewExpanded(it) }
                )

                HorizontalDivider(thickness = 0.5.dp)

                OutlinedButton(onClick = { showClearClipboardDialog = true }) {
                    Text("一键清空非置顶剪贴板历史")
                }
                Text(
                    text = "置顶条目不会被删除",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // ────────────────────────────── 符号面板微触控 ──────────────────────────────
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "符号面板微触控",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
                }
                Text(
                    text = "符号分类栏与 2D 拇指触控区的布局；下方开关与滑杆作用于${if (editingLandscape) "横屏" else "竖屏"}配置",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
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
            }
        }

        // ────────────────────────────── 智能标点与排版 ──────────────────────────────
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "智能标点与排版",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "中文标点转换、智能半角与空格排版",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                SettingSwitchRow(
                    title = "中文标点自动转换",
                    subtitle = "中文模式下输入英文标点自动转为 ，。？！",
                    checked = settings.chinesePunctuation,
                    onCheckedChange = { AppPrefs.setChinesePunctuation(it) }
                )
                SettingSwitchRow(
                    title = "数字后标点智能半角",
                    subtitle = "如 3.14、12:30 自动使用英文小数点与冒号",
                    checked = settings.enableSmartDigitPunct,
                    onCheckedChange = { AppPrefs.setEnableSmartDigitPunct(it) }
                )
                SettingSwitchRow(
                    title = "成对括号光标自动回中",
                    subtitle = "输入 ()「」“” 时光标落到中间",
                    checked = settings.enableAutoPairBrackets,
                    onCheckedChange = { AppPrefs.setEnableAutoPairBrackets(it) }
                )
                SettingSwitchRow(
                    title = "中英文之间自动加空格",
                    subtitle = "排版强迫症友好",
                    checked = settings.enableAutoSpaceCjkLatin,
                    onCheckedChange = { AppPrefs.setEnableAutoSpaceCjkLatin(it) }
                )
                SettingSwitchRow(
                    title = "数学运算符前后自动加空格",
                    subtitle = "如 a+b=c 自动排版为 a + b = c",
                    checked = settings.enableAutoSpaceMathOperators,
                    onCheckedChange = { AppPrefs.setEnableAutoSpaceMathOperators(it) }
                )
            }
        }
    }

    if (showClearClipboardDialog) {
        AlertDialog(
            onDismissRequest = { showClearClipboardDialog = false },
            title = { Text("清空非置顶剪贴板历史？") },
            text = {
                Text("将删除所有未置顶的剪贴板记录，置顶条目会保留。此操作不可撤销。")
            },
            confirmButton = {
                TextButton(onClick = {
                    showClearClipboardDialog = false
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            database.clipDao().clearNonPinned()
                        }
                    }
                    Toast.makeText(context, "已清空非置顶剪贴板历史（置顶项已保留）", Toast.LENGTH_SHORT).show()
                }) {
                    Text("确认清空", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearClipboardDialog = false }) { Text("取消") }
            }
        )
    }
}

/**
 * Dedicated External / Physical Keyboard settings page:
 * Candidate bar scale (80%..150%), Smart on-demand virtual keyboard policy when attached,
 * Candidate bar position, Idle corner pill, Hotkeys, and Physical long-press mapping.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsHardwareSection(
    settings: PadKeySettings,
    letterLongPressEditor: @Composable () -> Unit
) {
    var showAdvancedHw by remember { mutableStateOf(false) }

    @Composable
    fun HardwareCandidateBarLivePreview(settings: PadKeySettings) {
    val palette = KeyboardThemePresets.resolve(settings, isSystemInDarkTheme())
    val scale = (settings.hwCandidateBarScalePercent.coerceIn(AppPrefs.MIN_HW_BAR_SCALE_PERCENT, AppPrefs.MAX_HW_BAR_SCALE_PERCENT) / 100f)
    val pyFont = (12.5f * scale).sp
    val candFont = (14.5f * scale).sp
    val numFont = (10.5f * scale).sp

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
                Text("物理键盘候选条实时预览", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    text = "缩放 ${settings.hwCandidateBarScalePercent}% · ${settings.candidatePositionMode.label}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.panelBg.copy(alpha = 0.65f))
                    .padding(12.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Surface(
                    shape = RoundedCornerShape((12f * scale).dp),
                    color = palette.panelBg,
                    border = BorderStroke(1.dp, palette.borderColor),
                    shadowElevation = 4.dp
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = (10f * scale).dp, vertical = (7f * scale).dp),
                        verticalArrangement = Arrangement.spacedBy((4f * scale).dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy((6f * scale).dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape((6f * scale).dp))
                                    .background(palette.enterBg)
                                    .padding(horizontal = (6f * scale).dp, vertical = (2f * scale).dp)
                            ) {
                                Text("中", fontSize = numFont, fontWeight = FontWeight.Bold, color = palette.enterText)
                            }
                            Text(
                                text = "ni'hao|",
                                fontSize = pyFont,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.keyText
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy((8f * scale).dp)
                        ) {
                            listOf("1" to "你好", "2" to "拟好", "3" to "霓虹", "4" to "泥嚎").forEachIndexed { idx, (n, w) ->
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape((7f * scale).dp))
                                        .background(if (idx == 0) palette.accentBg else Color.Transparent)
                                        .padding(horizontal = (6f * scale).dp, vertical = (3f * scale).dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy((3f * scale).dp)
                                ) {
                                    Text(n, fontSize = numFont, color = if (idx == 0) palette.accentText else palette.subText)
                                    Text(
                                        w,
                                        fontSize = candFont,
                                        fontWeight = if (idx == 0) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (idx == 0) palette.accentText else palette.keyText
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        HardwareCandidateBarLivePreview(settings = settings)

        // 1. Virtual keyboard summon policy + Candidate Bar Scale (NEW!)
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("虚拟键盘弹出与候选条尺寸", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

                Text("连着物理键盘（如平板一体壳）时的虚拟键盘", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    HwSoftKeyboardPolicy.entries.forEach { policy ->
                        FilterChip(
                            selected = settings.hwSoftKeyboardPolicy == policy,
                            onClick = { AppPrefs.setHwSoftKeyboardPolicy(policy) },
                            label = { Text(policy.label) }
                        )
                    }
                }
                Text(
                    text = when (settings.hwSoftKeyboardPolicy) {
                        HwSoftKeyboardPolicy.AUTO_HIDE -> "检测到物理键盘时隐藏软键盘（角落浮标仍可点「软键盘」手动呼出）"
                        HwSoftKeyboardPolicy.SMART_ON_DEMAND -> "手指点输入框可弹软键盘；一旦物理键盘敲下任意键，立刻自动收起切回实体候选条"
                        HwSoftKeyboardPolicy.ALWAYS_ALLOW -> "即使接了物理键盘也保持软键盘可弹出"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                HorizontalDivider(thickness = 0.5.dp)

                SettingSwitchRow(
                    title = "始终使用软键盘（忽略物理键盘检测）",
                    subtitle = "纯手机或部分系统（如 MagicOS）未接键盘却只显示浮标时，打开此项强制恢复软键盘",
                    checked = settings.forceSoftKeyboardIgnoreHw,
                    onCheckedChange = { AppPrefs.setForceSoftKeyboardIgnoreHw(it) }
                )

                HorizontalDivider(thickness = 0.5.dp)

                Text(
                    text = "物理键盘候选条大小：${settings.hwCandidateBarScalePercent}%",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(85 to "小", 100 to "标准", 120 to "大", 140 to "特大").forEach { (pct, lbl) ->
                        FilterChip(
                            selected = settings.hwCandidateBarScalePercent == pct,
                            onClick = { AppPrefs.setHwCandidateBarScalePercent(pct) },
                            label = { Text(lbl) }
                        )
                    }
                }
                Slider(
                    value = settings.hwCandidateBarScalePercent.toFloat(),
                    onValueChange = { AppPrefs.setHwCandidateBarScalePercent(it.roundToInt()) },
                    valueRange = AppPrefs.MIN_HW_BAR_SCALE_PERCENT.toFloat()..AppPrefs.MAX_HW_BAR_SCALE_PERCENT.toFloat()
                )
            }
        }

        // 1.5 Hardware Keyboard Idle Suggestions (Next-Word Prediction & Post-Delete Correction)
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("外接键盘猜词与删后改选", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

                SettingSwitchRow(
                    title = "开启外接键盘猜词功能",
                    subtitle = "打完字自动联想下一词、退格删字后弹出同音/切词改选（关闭后物理键盘不弹出闲置猜词条）",
                    checked = settings.enableHwIdleSuggestions,
                    onCheckedChange = { AppPrefs.setEnableHwIdleSuggestions(it) }
                )

                AnimatedVisibility(visible = settings.enableHwIdleSuggestions) {
                    val effHwPred = settings.effectiveNextWordPrediction(isSoft = false)
                    val effHwDel = settings.effectivePostDeleteMode(isSoft = false)
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        HorizontalDivider(thickness = 0.5.dp)

                        SettingSwitchRow(
                            title = "输入后猜词（下一词联想）",
                            subtitle = "选词上屏后在候选浮条推荐下一词，支持自定义联想规则",
                            checked = effHwPred,
                            onCheckedChange = { AppPrefs.setHwNextWordPredictionIndependent(it) }
                        )

                        Text("删除后猜词（退格改选）", style = MaterialTheme.typography.labelLarge)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            PostDeleteMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = effHwDel == mode,
                                    onClick = { AppPrefs.setHwPostDeleteModeIndependent(mode) },
                                    label = { Text(mode.label) }
                                )
                            }
                        }

                        Text(
                            text = "键盘选词：1–9 直接选词 · -/= 翻页 · ↑/↓ 选词后 Enter 上屏 · 空格打空格并关闭 · Esc 取消",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // 2. Hotkeys & Candidate Bar Position
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("快捷键与浮条定位", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

                Text("候选栏定位模式", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    CandidatePositionMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.candidatePositionMode == mode,
                            onClick = { AppPrefs.setCandidatePositionMode(mode) },
                            label = { Text(mode.label) }
                        )
                    }
                }

                Text("剪贴板呼出热键", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TriggerHotkey.clipboardOptions.forEach { option ->
                        FilterChip(
                            selected = settings.clipboardHotkey == option,
                            onClick = { AppPrefs.setClipboardHotkey(option) },
                            label = { Text(option.label) }
                        )
                    }
                }

                Text("符号面板呼出热键", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TriggerHotkey.symbolOptions.forEach { option ->
                        FilterChip(
                            selected = settings.symbolHotkey == option,
                            onClick = { AppPrefs.setSymbolHotkey(option) },
                            label = { Text(option.label) }
                        )
                    }
                }

                SettingSwitchRow(
                    title = "非打字时收起为角落微胶囊",
                    subtitle = "避免底部常驻浮条遮挡聊天框（展开抽屉可一键唤出软键盘）",
                    checked = settings.idlePillCompact,
                    onCheckedChange = { AppPrefs.setIdlePillCompact(it) }
                )
                SettingSwitchRow(
                    title = "拔掉物理键盘时自动切回系统输入法",
                    subtitle = "仅把 ChisaKey 用于平板外接键盘时可开启",
                    checked = settings.autoSwitchImeWhenNoHardwareKeyboard,
                    onCheckedChange = { AppPrefs.setAutoSwitchImeWhenNoHardwareKeyboard(it) }
                )
                TextButton(onClick = { AppPrefs.resetIdlePillPosition() }) { Text("重置角落浮标位置") }
            }
        }

        // 2b. App Ignore / Passthrough List (Moonlight, Termux, Password Managers, custom packages)
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        ) {
            var pkgDraft by remember { mutableStateOf("") }
            val presetPkgSet = remember { AppPrefs.QUICK_TOGGLE_APPS.map { it.first }.toSet() }
            val customIgnored = settings.ignoredPackages.filter { it !in presetPkgSet }.sorted()
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("应用屏蔽 / 键盘直通列表", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "选中应用时，外接键盘按键直接透传给宿主且跳过剪贴板监听，避免与串流（Moonlight/Parsec）、终端（Termux）或密码管理器冲突。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    AppPrefs.QUICK_TOGGLE_APPS.forEach { (pkg, label) ->
                        val active = pkg in settings.ignoredPackages
                        FilterChip(
                            selected = active,
                            onClick = { AppPrefs.toggleIgnoredPackage(pkg) },
                            label = { Text(if (active) "✓ $label" else label) }
                        )
                    }
                }
                if (customIgnored.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        customIgnored.forEach { pkg ->
                            FilterChip(
                                selected = true,
                                onClick = { AppPrefs.toggleIgnoredPackage(pkg) },
                                label = { Text("$pkg ✕") }
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = pkgDraft,
                        onValueChange = { pkgDraft = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("自定义包名（如 com.example.app）") }
                    )
                    Button(
                        enabled = pkgDraft.trim().isNotEmpty(),
                        onClick = {
                            AppPrefs.addIgnoredPackage(pkgDraft.trim())
                            pkgDraft = ""
                        }
                    ) { Text("添加") }
                }
            }
        }

        // 3. Physical Long-Press Mapping (folded by default)
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showAdvancedHw = !showAdvancedHw },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("物理键长按符号映射", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = if (showAdvancedHw) "收起 ▴" else "展开 ▾",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                AnimatedVisibility(visible = showAdvancedHw) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SettingSwitchRow(
                            title = "数字 / 标点键长按出快捷符号",
                            subtitle = "长按 1..0 / - / = / , / . 等替换为常用中文/数学符号",
                            checked = settings.enableSymbolLongPress,
                            onCheckedChange = { AppPrefs.setEnableSymbolLongPress(it) }
                        )
                        SettingSwitchRow(
                            title = "英文模式字母长按出自定义符号",
                            subtitle = "开启后按住字母 0.4 秒替换为下方对照表内容",
                            checked = settings.enableLetterLongPress,
                            onCheckedChange = { AppPrefs.setEnableLetterLongPress(it) }
                        )
                        letterLongPressEditor()
                    }
                }
            }
        }
    }
}
