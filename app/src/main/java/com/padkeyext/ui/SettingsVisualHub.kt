package com.padkeyext.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import com.padkeyext.data.prefs.SoftHapticStrength
import com.padkeyext.data.prefs.TriggerHotkey
import com.padkeyext.ime.KeyboardThemePresets
import com.padkeyext.ime.SoftHapticFeedback
import com.padkeyext.ime.SoftHapticKind
import kotlin.math.roundToInt

enum class KeyboardHotspot(val label: String) {
    TOOLBAR("候选栏与工具栏"),
    LETTERS("字母区与上滑"),
    BACKSPACE("退格删字"),
    SPACE("空格与光标滑动"),
    BOTTOM_ROW("底行功能键")
}

data class SettingsQuickSearchEntry(
    val title: String,
    val keywords: String,
    val targetPage: String,
    val hotspot: KeyboardHotspot? = null
)

val SETTINGS_SEARCH_INDEX: List<SettingsQuickSearchEntry> = listOf(
    SettingsQuickSearchEntry("平板分体宽度、微触控板与悬浮窗", "平板 分体 宽度 微触控 悬浮 符号触控", "tablet"),
    SettingsQuickSearchEntry("手机键盘布局（26 / 18 / 14 / 九键）与逐键上滑", "手机 26 18 14 九键 t9 布局 上滑", "phone", KeyboardHotspot.LETTERS),
    SettingsQuickSearchEntry("顶部独立数字行 & 底行按键排布", "数字行 5行 底行 逗号 句号 垫高条", "phone", KeyboardHotspot.BOTTOM_ROW),
    SettingsQuickSearchEntry("外接键盘候选条大小调整（80%–150%）", "外接 物理 候选条 大小 缩放 字号", "hardware"),
    SettingsQuickSearchEntry("外接物理键盘时弹出虚拟键盘（智能按需切换）", "物理键盘 虚拟键盘 软键盘 一体壳 弹出", "hardware"),
    SettingsQuickSearchEntry("外接键盘快捷键、浮条与字母长按", "实体 物理 蓝牙 快捷键 alt+v alt+s 浮条 角落 长按", "hardware"),
    SettingsQuickSearchEntry("上滑 / 长按快捷输入独立开关", "上滑 长按 快捷 分开 开关", "general"),
    SettingsQuickSearchEntry("退格删字后行为 & 软/硬键盘独立设置", "退格 删除 撤回 改选 切词 拼音 同步 联想 预测", "general", KeyboardHotspot.BACKSPACE),
    SettingsQuickSearchEntry("滑移光标（仅空格 / 全键盘 / 触发距离）", "光标 滑动 空格 吞键 灵敏度 距离 跨行", "general", KeyboardHotspot.SPACE),
    SettingsQuickSearchEntry("线性马达分级震动 & 外观皮肤", "震动 马达 轻柔 强劲 皮肤 主题 配色 圆角", "general"),
    SettingsQuickSearchEntry("双拼方案与模糊音", "双拼 小鹤 自然码 微软 搜狗 模糊音 纠错 云拼音", "general"),
    SettingsQuickSearchEntry("化学式 & 化合物快速输入 (vc 模式)", "化学 化学式 离子 上标 下标 化合物 vc", "general"),
    SettingsQuickSearchEntry("空格键图形样式（极简线条 / 文字）", "空格 图形 图标 样式 space", "general"),
    SettingsQuickSearchEntry("扩展专业词库（化学/地质/医学/萌娘/游戏/热词）与备份", "导出 导入 备份 词库 化学 物理 地质 医学 动漫 游戏 新番 热词 萌娘", "lexicon")
)

/**
 * 30-second hands-on interactive onboarding playground:
 * lets new users actually try swipe-delete, 2D cursor glide / micro-trackpad, and clipboard smart paste / Alt+V.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingPlaygroundCard(
    settings: PadKeySettings,
    onJumpToPage: (String) -> Unit
) {
    // Keep collapsed by default on launch to avoid mounting heavy OutlinedTextFields on phone Home first frame
    var expanded by remember { mutableStateOf(false) }
    var step by remember { mutableIntStateOf(0) }
    var tryText1 by remember { mutableStateOf("按住退格键往左滑，一口气删掉这半句试试") }
    var tryText2 by remember { mutableStateOf("第一行：按住空格左右滑移光标\n第二行：上下滑也能跨行移动哦") }
    val sampleDirtyUrl = "https://x.com/chisakey/status/123456?a=track123&s=19"
    var cleanedPreview by remember { mutableStateOf("") }

    if (!expanded) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
            border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = true }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "30 秒新手演练场（左滑快删 · 2D 滑光标 · 剪贴板洗链）",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = if (settings.onboardingPlaygroundCompleted) "再试一次 ›" else "点此体验 ›",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
        return
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.38f)),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "30 秒新手演练场 (${step + 1}/3)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                TextButton(onClick = {
                    AppPrefs.setOnboardingPlaygroundCompleted(true)
                    expanded = false
                }) { Text("先跳过") }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf("1. 左滑快删", "2. 2D 滑光标", "3. 剪贴板/热键").forEachIndexed { idx, lbl ->
                    FilterChip(
                        selected = step == idx,
                        onClick = { step = idx },
                        label = { Text(lbl) }
                    )
                }
            }

            when (step) {
                0 -> {
                    Text(
                        text = "点下面输入框调出键盘，按住 ⌫ 往左滑即可按段选中删除，松手后顶栏会出现「撤销」一键还原。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = tryText1,
                        onValueChange = { tryText1 = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { tryText1 = "按住退格键往左滑，一口气删掉这半句试试" }) { Text("重置示例") }
                        Button(onClick = { step = 1 }) { Text("试过了，下一关 →") }
                    }
                }
                1 -> {
                    Text(
                        text = "按住空格键左右滑动可逐字移光标，触发后直接上下滑还能跨行；平板分体打字时，顶栏右侧有专属「滑选微触控板」单手选词。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = tryText2,
                        onValueChange = { tryText2 = it },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2,
                        maxLines = 3,
                        shape = RoundedCornerShape(10.dp)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { step = 0 }) { Text("← 上一关") }
                        Button(onClick = { step = 2 }) { Text("下一关 →") }
                    }
                }
                else -> {
                    Text(
                        text = "复制短信验证码或带追踪参数的链接后，顶栏自动浮现一键粘贴/洗链；外接物理键盘按 ${settings.clipboardHotkey.label} 随时秒搜剪贴板，按 ${settings.symbolHotkey.label} 呼出符号面板。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("示例链接：$sampleDirtyUrl", style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedButton(onClick = {
                                    cleanedPreview = SmartInputHelper.cleanTextForPaste(sampleDirtyUrl)
                                }) { Text("试一下一键洗链") }
                                if (cleanedPreview.isNotEmpty()) {
                                    Text("→ $cleanedPreview", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { onJumpToPage("hardware") }) { Text("看外接键盘热键") }
                        Button(onClick = {
                            AppPrefs.setOnboardingPlaygroundCompleted(true)
                            expanded = false
                        }) { Text("完成演练") }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InteractiveKeyboardSettingsMap(
    settings: PadKeySettings,
    selectedHotspot: KeyboardHotspot?,
    onSelectHotspot: (KeyboardHotspot?) -> Unit,
    onJumpToPage: (String) -> Unit
) {
    val palette = KeyboardThemePresets.resolve(settings, isSystemInDarkTheme())
    val activeLayout = settings.effectiveChineseKeyLayout()

    @Composable
    fun zoneBorder(spot: KeyboardHotspot): Modifier {
        val active = selectedHotspot == spot
        return Modifier.border(
            width = if (active) 2.dp else 0.8.dp,
            color = if (active) palette.enterBg else palette.borderColor.copy(alpha = 0.7f),
            shape = RoundedCornerShape(7.dp)
        )
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("点哪改哪", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    text = selectedHotspot?.label ?: "点击键盘任意区域直接调整",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.panelBg)
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(30.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (selectedHotspot == KeyboardHotspot.TOOLBAR) palette.accentBg else palette.pillBg)
                        .then(zoneBorder(KeyboardHotspot.TOOLBAR))
                        .clickable {
                            onSelectHotspot(if (selectedHotspot == KeyboardHotspot.TOOLBAR) null else KeyboardHotspot.TOOLBAR)
                        }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "剪贴板  表情  ${activeLayout.shortLabel}  候选/联想",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (selectedHotspot == KeyboardHotspot.TOOLBAR) palette.accentText else palette.pillText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                    Text(
                        text = "收起",
                        fontSize = 10.sp,
                        color = palette.subText,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(3.8f)
                            .height(66.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (selectedHotspot == KeyboardHotspot.LETTERS) palette.accentBg else palette.keyBg)
                            .then(zoneBorder(KeyboardHotspot.LETTERS))
                            .clickable {
                                onSelectHotspot(if (selectedHotspot == KeyboardHotspot.LETTERS) null else KeyboardHotspot.LETTERS)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = when (activeLayout) {
                                    ChineseKeyLayout.QWERTY_26 -> "Q W E R T Y U I O P"
                                    ChineseKeyLayout.COMPACT_18 -> "QW E RT Y U I OP"
                                    ChineseKeyLayout.COMPACT_14 -> "QW  ER  TY  UI  OP"
                                    ChineseKeyLayout.T9_9 -> "ABC · DEF · GHI · JKL"
                                },
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (selectedHotspot == KeyboardHotspot.LETTERS) palette.accentText else palette.keyText,
                                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                            )
                            Text(
                                text = "${activeLayout.label}${if (settings.softShowNumberRow) " · 数字行" else ""}${if (settings.enableFlickUpSubLabel) " · 上滑" else ""}${if (settings.enableLongPressSubLabel) " · 长按" else ""}",
                                fontSize = 10.sp,
                                color = palette.subText,
                                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1.1f)
                            .height(66.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (selectedHotspot == KeyboardHotspot.BACKSPACE) palette.accentBg else palette.fnBg)
                            .then(zoneBorder(KeyboardHotspot.BACKSPACE))
                            .clickable {
                                onSelectHotspot(if (selectedHotspot == KeyboardHotspot.BACKSPACE) null else KeyboardHotspot.BACKSPACE)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "⌫",
                                fontSize = 16.sp,
                                color = if (selectedHotspot == KeyboardHotspot.BACKSPACE) palette.accentText else palette.fnText,
                                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                            )
                            Text(
                                text = settings.softPostDeleteMode.label,
                                fontSize = 9.5.sp,
                                color = palette.subText,
                                maxLines = 1,
                                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1.4f)
                            .height(34.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (selectedHotspot == KeyboardHotspot.BOTTOM_ROW) palette.accentBg else palette.fnBg)
                            .then(zoneBorder(KeyboardHotspot.BOTTOM_ROW))
                            .clickable {
                                onSelectHotspot(if (selectedHotspot == KeyboardHotspot.BOTTOM_ROW) null else KeyboardHotspot.BOTTOM_ROW)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "符  123",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (selectedHotspot == KeyboardHotspot.BOTTOM_ROW) palette.accentText else palette.fnText,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(2.2f)
                            .height(34.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (selectedHotspot == KeyboardHotspot.SPACE) palette.accentBg else palette.keyBg)
                            .then(zoneBorder(KeyboardHotspot.SPACE))
                            .clickable {
                                onSelectHotspot(if (selectedHotspot == KeyboardHotspot.SPACE) null else KeyboardHotspot.SPACE)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "空格 · ${settings.cursorGlideMode.label}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (selectedHotspot == KeyboardHotspot.SPACE) palette.accentText else palette.keyText,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1.4f)
                            .height(34.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (selectedHotspot == KeyboardHotspot.BOTTOM_ROW) palette.accentBg else palette.enterBg)
                            .then(zoneBorder(KeyboardHotspot.BOTTOM_ROW))
                            .clickable {
                                onSelectHotspot(if (selectedHotspot == KeyboardHotspot.BOTTOM_ROW) null else KeyboardHotspot.BOTTOM_ROW)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "中/EN  ↵",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (selectedHotspot == KeyboardHotspot.BOTTOM_ROW) palette.accentText else palette.enterText,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                    }
                }
            }

            AnimatedVisibility(visible = selectedHotspot != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        when (selectedHotspot) {
                            KeyboardHotspot.TOOLBAR -> {
                                SettingSwitchRow(
                                    title = "打完字自动联想下一词",
                                    subtitle = "选完词后在候选栏顺手给出下一词",
                                    checked = settings.enableNextWordPrediction,
                                    onCheckedChange = { AppPrefs.setNextWordPrediction(isSoft = true, enabled = it) }
                                )
                                SettingSwitchRow(
                                    title = "顶栏快捷粘贴 / 验证码胶囊",
                                    subtitle = "刚复制文字或验证码时在顶栏显示一键粘贴",
                                    checked = settings.enableTopBarClipboardSuggestion,
                                    onCheckedChange = { AppPrefs.setEnableTopBarClipboardSuggestion(it) }
                                )
                                TextButton(onClick = { onJumpToPage("general") }) {
                                    Text("去通用设置调整工具栏与皮肤 →")
                                }
                            }
                            KeyboardHotspot.LETTERS -> {
                                Text("中文按键布局", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    ChineseKeyLayout.entries.forEach { layout ->
                                        FilterChip(
                                            selected = activeLayout == layout,
                                            onClick = { AppPrefs.setChineseKeyLayout(layout) },
                                            label = { Text(layout.label) }
                                        )
                                    }
                                }
                                SettingSwitchRow(
                                    title = "按键上滑快捷输入",
                                    subtitle = "上滑键帽直接输出顶角符号/自定义内容",
                                    checked = settings.enableFlickUpSubLabel,
                                    onCheckedChange = { AppPrefs.setEnableFlickUpSubLabel(it) }
                                )
                                SettingSwitchRow(
                                    title = "按键长按快捷输入",
                                    subtitle = "长按键帽 0.32 秒输出顶角符号/自定义内容",
                                    checked = settings.enableLongPressSubLabel,
                                    onCheckedChange = { AppPrefs.setEnableLongPressSubLabel(it) }
                                )
                                TextButton(onClick = { onJumpToPage("phone") }) {
                                    Text("去手机软键盘逐键自定义上滑内容 →")
                                }
                            }
                            KeyboardHotspot.BACKSPACE -> {
                                Text("退格删字后行为", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    PostDeleteMode.entries.forEach { mode ->
                                        FilterChip(
                                            selected = settings.softPostDeleteMode == mode,
                                            onClick = { AppPrefs.setPostDeleteMode(isSoft = true, mode = mode) },
                                            label = { Text(mode.label) }
                                        )
                                    }
                                }
                                TextButton(onClick = { onJumpToPage("general") }) {
                                    Text("去通用设置分开调软/硬键盘 →")
                                }
                            }
                            KeyboardHotspot.SPACE -> {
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
                                if (settings.cursorGlideMode == CursorGlideMode.FULL_KEYBOARD) {
                                    Text(
                                        text = "全键盘触发距离：${settings.cursorGlideTriggerDp} dp",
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
                            KeyboardHotspot.BOTTOM_ROW -> {
                                SettingSwitchRow(
                                    title = "底部快捷垫高条",
                                    subtitle = "避开全面屏手势条，左右提供切换键盘与剪贴板",
                                    checked = settings.softKeyboardBottomChinEnabled,
                                    onCheckedChange = { AppPrefs.setSoftKeyboardBottomChinEnabled(it) }
                                )
                                TextButton(onClick = { onJumpToPage("phone") }) {
                                    Text("去手机软键盘调整底行按键排布 →")
                                }
                            }
                            null -> Unit
                        }
                    }
                }
            }
        }
    }
}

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
    val layout = settings.effectiveChineseKeyLayout()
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
    val activeLayout = settings.effectiveChineseKeyLayout()
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        TabletSoftLivePreview(settings = settings)

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("平板分体与布局形态", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("中文分体/全宽按键布局", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ChineseKeyLayout.entries.forEach { layout ->
                        FilterChip(
                            selected = activeLayout == layout,
                            onClick = { AppPrefs.setChineseKeyLayout(layout) },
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
                    title = "14 / 18 键左侧快捷符号栏",
                    subtitle = "在 14 键与 18 键左侧显示高频中文/英文标点竖栏，免切换面板一键输入",
                    checked = settings.compactLeftSymbolRail,
                    onCheckedChange = { AppPrefs.setCompactLeftSymbolRail(it) }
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
    val activeLayout = settings.effectiveChineseKeyLayout()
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
        val layout = settings.effectiveChineseKeyLayout()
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
                Text("中文按键布局", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ChineseKeyLayout.entries.forEach { layout ->
                        FilterChip(
                            selected = activeLayout == layout,
                            onClick = { AppPrefs.setChineseKeyLayout(layout) },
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
                SettingSwitchRow(
                    title = "按键长按快捷输入",
                    subtitle = "长按键帽 0.32 秒输出顶角符号（与上滑互不影响）",
                    checked = settings.enableLongPressSubLabel,
                    onCheckedChange = { AppPrefs.setEnableLongPressSubLabel(it) }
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
                    title = "14 / 18 键左侧快捷符号栏",
                    subtitle = "在 14 键与 18 键左侧显示高频标点竖栏，一键直出日常符号",
                    checked = settings.compactLeftSymbolRail,
                    onCheckedChange = { AppPrefs.setCompactLeftSymbolRail(it) }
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

/**
 * General Settings page:
 * Prediction & Backspace (soft/hw split + sync), Cursor glide, Shuangpin,
 * Linear-motor graded haptics, Appearance/Theme shortcut, and folded Advanced drawer.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsGeneralSection(
    settings: PadKeySettings,
    onOpenAppearanceDialog: () -> Unit
) {
    val view = LocalView.current
    var editingSoft by remember { mutableStateOf(true) }
    var showAdvanced by remember { mutableStateOf(false) }

    val effectivePred = if (settings.syncSoftHwInputSettings || editingSoft) {
        settings.enableNextWordPrediction
    } else {
        settings.hwNextWordPrediction
    }
    val effectiveDelMode = if (settings.syncSoftHwInputSettings || editingSoft) {
        settings.softPostDeleteMode
    } else {
        settings.hwPostDeleteMode
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // 1. Appearance / Theme & Graded Linear-Motor Haptics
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
                    Column(modifier = Modifier.weight(1f)) {
                        Text("外观皮肤、工具栏与手感", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "配色主题、键帽圆角、顶栏按钮排序与实时预览",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Button(onClick = onOpenAppearanceDialog) { Text("外观定制") }
                }

                HorizontalDivider(thickness = 0.5.dp)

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
                }
                SettingSwitchRow(
                    title = "按键按下气泡弹窗",
                    subtitle = "按下字符键时上方浮现放大的字母提示",
                    checked = settings.enableSoftKeyPopup,
                    onCheckedChange = { AppPrefs.setEnableSoftKeyPopup(it) }
                )
                SettingSwitchRow(
                    title = "空格键显示极简图形",
                    subtitle = "开启时显示极简空格槽线条，关闭则显示「空格 / space」文字",
                    checked = settings.softSpacebarGraphic,
                    onCheckedChange = { AppPrefs.setSoftSpacebarGraphic(it) }
                )
            }
        }

        // 2. Prediction & Post-Delete Correction (Soft / HW separate + Sync)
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
                    Text("联想与删字修正", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    FilterChip(
                        selected = settings.syncSoftHwInputSettings,
                        onClick = { AppPrefs.setSyncSoftHwInputSettings(!settings.syncSoftHwInputSettings) },
                        label = { Text(if (settings.syncSoftHwInputSettings) "软硬已同步" else "软硬独立设置") }
                    )
                }

                if (!settings.syncSoftHwInputSettings) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = editingSoft, onClick = { editingSoft = true }, label = { Text("软键盘") })
                        FilterChip(selected = !editingSoft, onClick = { editingSoft = false }, label = { Text("外接键盘") })
                    }
                }

                SettingSwitchRow(
                    title = "打完字自动联想下一词",
                    subtitle = "选完词后在候选栏给出下一词",
                    checked = effectivePred,
                    onCheckedChange = { AppPrefs.setNextWordPrediction(isSoft = editingSoft, enabled = it) }
                )

                HorizontalDivider(thickness = 0.5.dp)

                Text("退格删字后行为", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    PostDeleteMode.entries.forEach { mode ->
                        FilterChip(
                            selected = effectiveDelMode == mode,
                            onClick = { AppPrefs.setPostDeleteMode(isSoft = editingSoft, mode = mode) },
                            label = { Text(mode.label) }
                        )
                    }
                }
                Text(
                    text = when (effectiveDelMode) {
                        PostDeleteMode.OFF -> "仅逐字删除，不弹替换候选"
                        PostDeleteMode.CANDIDATES_ONLY -> "单字（含 d 等不完全拼写）出同声母/同音候选；多字出切词/换词候选"
                        PostDeleteMode.RESTORE_PINYIN -> "刚打完的词或单字母误选（如 l→乐）按退格直接还原回拼音重改"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // 3. Cursor Glide & Pinyin Scheme
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("滑移光标与双拼", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

                Text("软键盘滑移光标", style = MaterialTheme.typography.labelLarge)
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

                Text("拼音输入方案", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ShuangpinScheme.entries.forEach { scheme ->
                        FilterChip(
                            selected = settings.shuangpinScheme == scheme,
                            onClick = { AppPrefs.setShuangpinScheme(scheme) },
                            label = { Text(scheme.label) }
                        )
                    }
                }

                HorizontalDivider(thickness = 0.5.dp)

                SettingSwitchRow(
                    title = "化学式与化合物快速输入",
                    subtitle = "打 liusuan/eryanghuatan 等拼音顺带出 H₂SO₄/CO₂；随时打 vc 进入万能化学式",
                    checked = settings.enableChemPinyinSuggest,
                    onCheckedChange = { AppPrefs.setEnableChemPinyinSuggest(it) }
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "全小写 vc 万能化学式（兼容 vC / 双拼 / 符号面板 / 英文预测）",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "• 化合物/水合物：vch2so4 → H₂SO₄ · vccuso4.5h2o → CuSO₄·5H₂O",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "• 离子与精确上标：vcso42- → SO₄²⁻ · vcfe3+ → Fe³⁺ · 加 ^ 精确区分（vco2^- → O₂⁻，vco^2- → O²⁻）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "• 反应方程式：vc2h2+o2->2h2o → 2H₂ + O₂ ⟶ 2H₂O · vc== → ⇌ · vc^ → ↑ · vcv → ↓",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // 4. Collapsible Advanced Drawer
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.40f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showAdvanced = !showAdvanced },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("高级输入调整", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "模糊音、中英混输、触控热区、智能标点与 Shift 选区",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = if (showAdvanced) "收起 ▴" else "展开 ▾",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                AnimatedVisibility(visible = showAdvanced) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        HorizontalDivider(thickness = 0.5.dp)
                        SettingSwitchRow("前后鼻音模糊音 (an/ang · en/eng · in/ing)", "减少前后鼻音混淆", settings.fuzzyNasal) { AppPrefs.setFuzzyNasal(it) }
                        SettingSwitchRow("平翘舌模糊音 (z/zh · c/ch · s/sh)", "平翘舌自动容错", settings.fuzzyRetroflex) { AppPrefs.setFuzzyRetroflex(it) }
                        SettingSwitchRow("声母模糊音 (n/l · f/h · r/l)", "按个人习惯开启", settings.fuzzyInitialNLFR) { AppPrefs.setFuzzyInitialNLFR(it) }
                        HorizontalDivider(thickness = 0.5.dp)
                        SettingSwitchRow("中英混输", "中文模式下直接打出常用英文词", settings.enableMixedCnEnInput) { AppPrefs.setEnableMixedCnEnInput(it) }
                        SettingSwitchRow("英文词库联想", "关闭后英文模式直接上屏", settings.enableEnglishPrediction) { AppPrefs.setEnableEnglishPrediction(it) }
                        SettingSwitchRow("拼音联想 Emoji", "打情绪或物品词时靠后附带表情", settings.enablePinyinEmoji) { AppPrefs.setEnablePinyinEmoji(it) }
                        SettingSwitchRow("云拼音补全", "长句联网补充网络新词", settings.enableCloudPinyin) { AppPrefs.setEnableCloudPinyin(it) }
                        HorizontalDivider(thickness = 0.5.dp)
                        SettingSwitchRow("动态按键触控热区", "根据拼音预测自动放大下一个可能字母的点击范围", settings.enableDynamicKeyHitTarget) { AppPrefs.setEnableDynamicKeyHitTarget(it) }
                        SettingSwitchRow("触控偏移自学习", "自动贴合个人拇指按压习惯（密码框停用）", settings.enableDynamicKeyHitAutoLearn) { AppPrefs.setEnableDynamicKeyHitAutoLearn(it) }
                        SettingSwitchRow("数字后标点智能半角", "如 3.14、12:30 自动使用英文小数点与冒号", settings.enableSmartDigitPunct) { AppPrefs.setEnableSmartDigitPunct(it) }
                        SettingSwitchRow("成对括号光标自动回中", "输入 ()「」“” 时光标落到中间", settings.enableAutoPairBrackets) { AppPrefs.setEnableAutoPairBrackets(it) }
                        SettingSwitchRow("中英文之间自动加空格", "排版强迫症友好", settings.enableAutoSpaceCjkLatin) { AppPrefs.setEnableAutoSpaceCjkLatin(it) }
                        SettingSwitchRow("按住 Shift + 拖动 2D 跨行选区", "适合平板双手快速框选文字", settings.enableShiftRightSwipeSelect) { AppPrefs.setEnableShiftRightSwipeSelect(it) }
                    }
                }
            }
        }

        // 5. Manual Diagnostic & Crash Log Export Card (1-tap copy for troubleshooting)
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
        ) {
            val diagContext = LocalContext.current
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("问题排查与诊断日志", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "遇到闪退、震动或外接键盘异常时，可一键复制机型环境与最近崩溃日志发给开发者（纯本地生成，不含输入内容）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = {
                        val report = com.padkeyext.data.prefs.CrashGuard.buildDiagnosticReport(diagContext)
                        val cm = diagContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("ChisaKeyDiagnostic", report))
                        Toast.makeText(diagContext, "诊断日志已复制到剪贴板", Toast.LENGTH_SHORT).show()
                    }) { Text("复制诊断与崩溃日志") }
                }
            }
        }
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
