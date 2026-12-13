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
    SettingsQuickSearchEntry("平板横屏布局（26 / 18 / 14 / 九键）与分体宽度、微触控板", "平板 横屏 分体 宽度 微触控 悬浮 符号触控 fenti pingban hengping 18 14 26", "tablet"),
    SettingsQuickSearchEntry("手机竖屏布局（26 / 18 / 14 / 九键）与左侧符号栏、逐键上滑", "手机 竖屏 26 18 14 九键 t9 布局 上滑 符号栏 shouji shuping buju", "phone", KeyboardHotspot.LETTERS),
    SettingsQuickSearchEntry("顶部独立数字行 & 底行按键排布 & 垫高条", "数字行 5行 底行 逗号 句号 垫高条 小窗 shuzi dihang xiaochuang", "phone", KeyboardHotspot.BOTTOM_ROW),
    SettingsQuickSearchEntry("外接键盘候选条大小调整（80%–150%）", "外接 物理 候选条 大小 缩放 字号 waijie wuli houxuan daxiao", "hardware"),
    SettingsQuickSearchEntry("外接物理键盘时弹出虚拟键盘（智能按需切换）", "物理键盘 虚拟键盘 软键盘 一体壳 弹出 ruanjianpan wuli", "hardware"),
    SettingsQuickSearchEntry("应用屏蔽 / 直通列表（Moonlight 串流 / Termux 终端 / 密码管理器）", "屏蔽 直通 moonlight termux parsec steam 串流 终端 密码 pingbi zhitong", "hardware"),
    SettingsQuickSearchEntry("外接键盘快捷键、浮条与字母长按", "实体 物理 蓝牙 快捷键 alt+v alt+s 浮条 角落 长按 kuaijiejian", "hardware"),
    SettingsQuickSearchEntry("线性马达分级震动 & OriginOS 触感反馈检测 & 兼容通道", "震动 马达 触感反馈 originos vivo 轻柔 强劲 没震动 zhendong zd mada chugan", "general"),
    SettingsQuickSearchEntry("外观皮肤 & 跟随系统日夜配对 & 自定义主题预设", "皮肤 主题 配色 圆角 预设 自定义主题 跟随系统 日夜 浅色 深色 zhuti pifu yushe peise riye", "appearance"),
    SettingsQuickSearchEntry("大写锁定 / 中文单击连续大写 / 长按字母输出大写", "大写 锁定 shift 双击 长按 caps 连续大写 字母大写 daxie suoding", "general"),
    SettingsQuickSearchEntry("自定义下一词联想规则（如 呢 → ？）", "联想 自定义 下一词 规则 问号 呢 吗 标点 lianxiang guize", "general"),
    SettingsQuickSearchEntry("人名候选开关 & 自定义人名", "人名 屏蔽 过滤 姓名 自定义人名 renming xingming", "general"),
    SettingsQuickSearchEntry("拼音候选栏样式（独立顶出一行 / 悬浮拼音胶囊）", "拼音 候选 单独 一行 顶出 悬浮 遮挡 pinyin houxuan yihang", "general", KeyboardHotspot.TOOLBAR),
    SettingsQuickSearchEntry("符号联想开关 & 分组白名单 & 长按降频/屏蔽", "符号 联想 屏蔽 降频 数学 希腊 箭头 颜文字 emoji fuhao lianxiang", "general"),
    SettingsQuickSearchEntry("上滑 / 长按快捷输入独立开关", "上滑 长按 快捷 分开 开关 shanghua changan", "general"),
    SettingsQuickSearchEntry("退格删字后行为 & 左滑快删 & 软/硬键盘独立设置", "退格 删除 撤回 改选 切词 拼音 同步 联想 预测 tuige shanchu", "general", KeyboardHotspot.BACKSPACE),
    SettingsQuickSearchEntry("滑移光标（仅空格 / 全键盘 / 底部长条 / 触发距离）", "光标 滑动 空格 吞键 灵敏度 距离 跨行 底部长条 guangbiao huadong", "general", KeyboardHotspot.SPACE),
    SettingsQuickSearchEntry("双拼方案与模糊音", "双拼 小鹤 自然码 微软 搜狗 模糊音 纠错 云拼音 shuangpin mohuyin", "general"),
    SettingsQuickSearchEntry("化学式 & 化合物快速输入 (vc 模式)", "化学 化学式 离子 上标 下标 化合物 vc huaxue", "general"),
    SettingsQuickSearchEntry("空格键图形样式（极简线条 / 文字）", "空格 图形 图标 样式 space kongge", "general"),
    SettingsQuickSearchEntry("扩展专业词库（化学/地质/医学/萌娘/游戏/热词）与备份", "导出 导入 备份 词库 化学 物理 地质 医学 动漫 游戏 新番 热词 萌娘 ciku beifen", "lexicon")
)

val SETTINGS_SUGGESTED_QUERIES: List<String> = listOf(
    "震动", "横竖屏", "主题预设", "Moonlight", "符号联想", "独立拼音行", "大写锁定", "退格"
)

fun searchSettingsIndex(rawQuery: String): List<SettingsQuickSearchEntry> {
    val q = rawQuery.trim().lowercase()
    if (q.isEmpty()) return emptyList()
    val tokens = q.split(Regex("\\s+")).filter { it.isNotEmpty() }

    fun isSubsequence(needle: String, haystack: String): Boolean {
        if (needle.length < 2) return false
        var ni = 0
        for (ch in haystack) {
            if (ch == needle[ni]) {
                ni++
                if (ni == needle.length) return true
            }
        }
        return false
    }

    return SETTINGS_SEARCH_INDEX.mapNotNull { entry ->
        val titleLow = entry.title.lowercase()
        val kwLow = entry.keywords.lowercase()
        val combined = "$titleLow $kwLow"
        var score = 0
        if (titleLow.contains(q)) score += 120
        if (kwLow.contains(q)) score += 90
        if (tokens.size >= 2 && tokens.all { combined.contains(it) }) score += 85
        for (t in tokens) {
            if (titleLow.contains(t)) score += 35
            else if (kwLow.contains(t)) score += 25
            else if (isSubsequence(t, titleLow) || isSubsequence(t, kwLow)) score += 12
        }
        if (score == 0 && isSubsequence(q, combined)) score = 10
        if (score > 0) entry to score else null
    }.sortedByDescending { it.second }.map { it.first }
}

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
                                Text("字母键长按行为", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    SoftLetterLongPressMode.entries.forEach { mode ->
                                        FilterChip(
                                            selected = settings.softLetterLongPressMode == mode,
                                            onClick = { AppPrefs.setSoftLetterLongPressMode(mode) },
                                            label = { Text(mode.label) }
                                        )
                                    }
                                }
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
