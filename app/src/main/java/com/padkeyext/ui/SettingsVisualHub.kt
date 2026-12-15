package com.padkeyext.ui

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.padkeyext.data.input.SmartInputHelper
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.CursorGlideMode
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.prefs.PostDeleteMode
import com.padkeyext.data.prefs.SoftLetterLongPressMode
import com.padkeyext.ime.KeyboardThemePresets
import kotlin.math.roundToInt
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import com.padkeyext.data.pinyin.ExtensionDictManager
import com.padkeyext.data.symbol.CustomLexiconStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    // ── 首页 ──
    SettingsQuickSearchEntry("新手演练场 & 点哪改哪：直接点击键盘区域快速调整", "演练场 新手 点哪改哪 键盘区域 快速 调整 yanlianchang diandangai", "home"),
    SettingsQuickSearchEntry("问题排查与诊断日志（一键复制机型环境与最近崩溃日志）", "问题排查 诊断日志 崩溃 闪退 复制诊断 机型 环境 日志 wenanti zhenduan rizhi", "home"),
    // ── 拼音与候选 ──
    SettingsQuickSearchEntry("双拼方案（小鹤 / 自然码 / 微软 / 搜狗）、显示拼音/显示键位与模糊音总开关", "拼音 双拼 方案 小鹤 自然码 微软 搜狗 显示键位 显示拼音 编码 模糊音 shuangpin fangan jianwei xianshi mohuyin pinyin", "pinyin"),
    SettingsQuickSearchEntry("模糊音单对精细调整（z↔zh / c↔ch / s↔sh / an↔ang / en↔eng / in↔ing / n↔l / f↔h / r↔l）", "模糊音 单对 精细 调整 平舌 翘舌 前后鼻音 南方 mohuyin danhui jingxi", "pinyin"),
    SettingsQuickSearchEntry("拼音按键自动纠错（相邻键误触 / 漏键自动改写）", "拼音 自动纠错 误触 漏键 改写 相邻键 zidong jiucuo wuchu", "pinyin"),
    SettingsQuickSearchEntry("单字自动调频学习 & 一键清空已学习词频与二元习惯", "单字 学习 调频 清空学习 词频 二元 习惯 danzi xuexi qingkong", "pinyin"),
    SettingsQuickSearchEntry("下一词联想与自定义联想规则（如 呢 → ？）", "联想 下一词 自定义联想规则 关联 预测 问号 lianxiang guize yuce", "pinyin"),
    SettingsQuickSearchEntry("人名候选过滤 & 自定义人名", "人名 屏蔽 过滤 姓名 自定义人名 renming xingming", "pinyin"),
    SettingsQuickSearchEntry("中英混输 / 英文预测 / 云拼音", "中英 混输 英文 预测 云拼音 联网 zhongying hunshu yunpinyin", "pinyin"),
    SettingsQuickSearchEntry("符号联想 / Emoji 联想 / 化学式快速输入 (vc 模式)", "符号 联想 emoji 颜文字 化学 化学式 离子 上标 下标 vc fuhao huaxue", "pinyin"),
    // ── 软键盘与手势 ──
    SettingsQuickSearchEntry("竖屏 / 横屏独立布局（26 / 18 / 14 / 九键）、分体宽度、悬浮小键盘", "竖屏 横屏 布局 26 18 14 九键 t9 分体 宽度 悬浮 小键盘 shuping hengping fenti xuanfu", "keyboard"),
    SettingsQuickSearchEntry("顶部独立数字行 & 底部快捷垫高条 & 底行按键管理", "数字行 5行 底行 按键 管理 垫高条 小窗 shuzi dihang diangao", "keyboard"),
    SettingsQuickSearchEntry("逐键上滑自定义 & 字母长按行为 & 长按触发延时", "逐键 上滑 自定义 长按 行为 延时 触发 shanghua changan yanshi", "keyboard"),
    SettingsQuickSearchEntry("大写锁定触发方式 & 中文模式单击 Shift 连续大写", "大写 锁定 shift 双击 长按 caps 连续大写 字母大写 daxie suoding", "keyboard"),
    SettingsQuickSearchEntry("退格删字后行为 & 左滑快删", "退格 删除 撤回 改选 切词 左滑 快删 tuige shanchu", "keyboard"),
    SettingsQuickSearchEntry("滑移光标（仅空格 / 全键盘 / 底部长条 / 触发距离）", "光标 滑动 空格 吞键 灵敏度 距离 跨行 底部长条 guangbiao huadong", "keyboard"),
    SettingsQuickSearchEntry("分体双空格分工 & Shift 拖动 2D 跨行选区", "分体 双空格 分工 选区 2d 跨行 拖动 fenti shuangkongge", "keyboard"),
    SettingsQuickSearchEntry("按键震动 / 场景细分震动 / 按键气泡弹窗", "震动 马达 触感 场景 细分 气泡 弹窗 originos zhendong qipao", "keyboard"),
    SettingsQuickSearchEntry("触控护栏 / 动态热区 / 热区自学习 / 重置触控偏移校准", "触控 护栏 动态 热区 自学习 偏移 校准 重置 chukong hrequ", "keyboard"),
    // ── 外观与主题 ──
    SettingsQuickSearchEntry("外观主题 & 主题预设 & 跟随系统日夜配对 & 自定义配色与圆角", "皮肤 主题 预设 配色 圆角 跟随系统 日夜 浅色 深色 zhuti pifu yushe peise riye", "appearance"),
    SettingsQuickSearchEntry("工具栏按钮顺序与对齐", "工具栏 顺序 排列 对齐 按钮 gongjulan shunxu duiqi", "appearance"),
    SettingsQuickSearchEntry("桌面应用图标样式切换", "桌面 图标 样式 应用图标 launcher tubiao", "appearance"),
    SettingsQuickSearchEntry("拼音候选单独顶行 & 空格键极简图形", "拼音 候选 单独 一行 顶出 空格 图形 极简 图标 pinyin houxuan kongge", "appearance"),
    // ── 剪贴板与排版 ──
    SettingsQuickSearchEntry("顶栏快捷粘贴 / 验证码胶囊 & 自动忽略敏感剪贴板 & 手机剪贴板默认展开", "粘贴 胶囊 验证码 隐私 敏感 剪贴板 忽略 手机 展开 zhantie jiandban yinsi", "clipboard"),
    SettingsQuickSearchEntry("一键清空非置顶剪贴板历史", "清空 剪贴板 历史 置顶 qingkong jiandban lishi", "clipboard"),
    SettingsQuickSearchEntry("符号面板微触控（松手即上屏 / 同侧 / 靠左 / 侧栏宽度 / 触控宽度）", "符号 微触控 松手 上屏 同侧 靠左 侧栏 宽度 触控 fuhao weichukong", "clipboard"),
    SettingsQuickSearchEntry("智能标点与排版（全角 / 智能半角 / 成对括号 / 中英空格 / 数学运算符空格）", "标点 全角 半角 智能 括号 成对 中英 空格 数学 运算符 biaodian quanjuo", "clipboard"),
    // ── 外接键盘 ──
    SettingsQuickSearchEntry("外接键盘候选条大小调整（80%–150%）", "外接 物理 候选条 大小 缩放 字号 waijie wuli houxuan daxiao", "hardware"),
    SettingsQuickSearchEntry("外接键盘猜词功能（输入后联想下一词 / 删除后改选）", "外接 物理 键盘 猜词 联想 下一词 删除 改选 开关 waijie wuli caici lianxiang shanchu", "hardware"),
    SettingsQuickSearchEntry("外接物理键盘时弹出虚拟键盘（软键盘策略）", "物理键盘 虚拟键盘 软键盘 策略 一体壳 弹出 ruanjianpan wuli", "hardware"),
    SettingsQuickSearchEntry("外接键盘快捷键、热键、浮条与字母长按", "实体 物理 蓝牙 快捷键 热键 alt+v alt+s 浮条 角落 长按 kuaijiejian", "hardware"),
    SettingsQuickSearchEntry("应用屏蔽 / 直通列表（Moonlight 串流 / Termux 终端 / 密码管理器）", "屏蔽 直通 moonlight termux parsec steam 串流 终端 密码 pingbi zhitong", "hardware"),
    // ── 词库与备份 ──
    SettingsQuickSearchEntry("扩展专业词库（白霜 / 万象 / 萌娘 / 搜狗直导）与 Tier-3 权重归一化", "专业词库 ext dict 扩展 词库 tier-3 归一化 权重 白霜 万象 萌娘 搜狗 ciku", "lexicon"),
    SettingsQuickSearchEntry("本地导入词库（.scel / .yaml）与一键清空本地导入词库", "本地 导入 词库 scel yaml 清空 bendi daoru", "lexicon"),
    SettingsQuickSearchEntry("颜文字 / 自定义符号库 / Emoji 触发词 / 自定义 V 模式（vm / vtex 分组）", "颜文字 emoji 表情 符号库 自定义 v 模式 分组 快捷语 yanwenzi biaoqing fuhaoku", "lexicon"),
    SettingsQuickSearchEntry("自定义词条与学习词条 & 选择性配置导出与备份恢复", "词条 自定义 学习 导出 导入 备份 恢复 选择性 cikao beifen", "lexicon")
)

val SETTINGS_SUGGESTED_QUERIES: List<String> = listOf(
    "双拼", "模糊音", "震动", "主题预设", "分体", "符号微触控", "标点", "Tier-3"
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

            Text(
                text = "快速前往",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = { onJumpToPage("pinyin") }) { Text("拼音与候选 →") }
                TextButton(onClick = { onJumpToPage("keyboard") }) { Text("软键盘与手势 →") }
                TextButton(onClick = { onJumpToPage("appearance") }) { Text("外观与主题 →") }
                TextButton(onClick = { onJumpToPage("clipboard") }) { Text("剪贴板与排版 →") }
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
                                TextButton(onClick = { onJumpToPage("appearance") }) {
                                    Text("去外观与主题调整工具栏与皮肤 →")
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
                                TextButton(onClick = { onJumpToPage("keyboard") }) {
                                    Text("去软键盘与手势逐键自定义上滑内容 →")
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
                                TextButton(onClick = { onJumpToPage("keyboard") }) {
                                    Text("去软键盘与手势分开调软/硬键盘 →")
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
                                TextButton(onClick = { onJumpToPage("keyboard") }) {
                                    Text("去软键盘与手势调整底行按键排布 →")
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


@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsCustomVGroupsCard() {
    val groups by CustomLexiconStore.customVGroups.collectAsState()
    var prefixInput by remember { mutableStateOf("") }
    var titleInput by remember { mutableStateOf("") }
    var selectedPrefix by remember { mutableStateOf<String?>(null) }
    var itemContent by remember { mutableStateOf("") }
    var itemKey by remember { mutableStateOf("") }
    var itemLabel by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }

    val activeGroup = groups.firstOrNull { it.prefix == selectedPrefix } ?: groups.firstOrNull()

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("自定义符号库 & 自定义 V 模式（快速检索）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                text = "自定义 v<前缀> 分组（如 vm 常用语 / vtex 公式），打 v<前缀><简码> 秒出候选，并同步显示在符号面板「自定」分类中。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = prefixInput,
                    onValueChange = { prefixInput = it },
                    modifier = Modifier.weight(0.9f),
                    singleLine = true,
                    label = { Text("前缀(如 m)") },
                    prefix = { Text("v") }
                )
                OutlinedTextField(
                    value = titleInput,
                    onValueChange = { titleInput = it },
                    modifier = Modifier.weight(1.3f),
                    singleLine = true,
                    label = { Text("分组名(如 常用语)") }
                )
                Button(
                    onClick = {
                        val norm = CustomLexiconStore.normalizeVPrefix(prefixInput)
                        if (CustomLexiconStore.upsertVGroup(prefixInput, titleInput)) {
                            selectedPrefix = norm
                            prefixInput = ""
                            titleInput = ""
                            msg = "已保存分组 v$norm"
                        } else {
                            msg = "请输入英文字母/数字前缀"
                        }
                    }
                ) { Text("新建") }
            }

            if (groups.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    groups.forEach { g ->
                        FilterChip(
                            selected = activeGroup?.prefix == g.prefix,
                            onClick = { selectedPrefix = g.prefix },
                            label = { Text("v${g.prefix} · ${g.title} (${g.items.size})") }
                        )
                    }
                }
            }

            if (activeGroup != null) {
                HorizontalDivider(thickness = 0.5.dp)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "当前分组：v${activeGroup.prefix}（${activeGroup.title}）",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium
                    )
                    TextButton(
                        onClick = {
                            CustomLexiconStore.deleteVGroup(activeGroup.prefix)
                            selectedPrefix = null
                            msg = "已删除分组 v${activeGroup.prefix}"
                        }
                    ) { Text("删除分组") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = itemKey,
                        onValueChange = { itemKey = it },
                        modifier = Modifier.weight(0.8f),
                        singleLine = true,
                        label = { Text("简码(如 yx)") }
                    )
                    OutlinedTextField(
                        value = itemLabel,
                        onValueChange = { itemLabel = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("说明(可选)") }
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = itemContent,
                        onValueChange = { itemContent = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("符号或常用语内容") }
                    )
                    Button(
                        onClick = {
                            val ok = CustomLexiconStore.addVGroupItem(
                                activeGroup.prefix,
                                com.padkeyext.data.symbol.CustomVGroupItem(
                                    content = itemContent,
                                    label = itemLabel,
                                    key = itemKey
                                )
                            )
                            if (ok) {
                                itemContent = ""
                                itemKey = ""
                                itemLabel = ""
                                msg = "已添加到 v${activeGroup.prefix}"
                            } else {
                                msg = "请填写符号或常用语内容"
                            }
                        }
                    ) { Text("添加") }
                }

                if (activeGroup.items.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        activeGroup.items.forEach { item ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(item.content, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                                        val meta = buildString {
                                            append("v${activeGroup.prefix}${item.key}")
                                            if (item.label.isNotEmpty()) append(" · ${item.label}")
                                        }
                                        Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    }
                                    TextButton(
                                        onClick = { CustomLexiconStore.removeVGroupItem(activeGroup.prefix, item.content) }
                                    ) { Text("删") }
                                }
                            }
                        }
                    }
                }
            }

            if (msg.isNotEmpty()) {
                Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsExtDictPacksCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val statuses by ExtensionDictManager.packStatuses.collectAsState()
    val totalExtWords by ExtensionDictManager.totalActiveWords.collectAsState()
    var selectedCategory by remember { mutableStateOf("全部") }
    var busyPackId by remember { mutableStateOf<String?>(null) }
    var statusMsg by remember { mutableStateOf("") }
    var localImportedCount by remember { mutableStateOf(0) }
    var showClearLocalDialog by remember { mutableStateOf(false) }

    fun refreshLocalImportedCount() {
        scope.launch {
            localImportedCount = withContext(Dispatchers.IO) { ExtensionDictManager.localCustomWordCount() }
        }
    }
    LaunchedEffect(Unit) { refreshLocalImportedCount() }

    val importLocalRimeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busyPackId = "_local_"
        statusMsg = "正在解析本地词库（支持 .scel / .dict.yaml / .txt）..."
        scope.launch(Dispatchers.IO) {
            val res = runCatching {
                val bytes = context.contentResolver.openInputStream(uri)
                    ?.use { it.readBytes() }
                    ?: error("无法读取文件")
                val isScel = ExtensionDictManager.isSogouScelBytes(bytes)
                val count = ExtensionDictManager.importLocalDictBytes(context, bytes).getOrThrow()
                count to isScel
            }
            val newLocalCount = ExtensionDictManager.localCustomWordCount()
            withContext(Dispatchers.Main) {
                busyPackId = null
                localImportedCount = newLocalCount
                statusMsg = res.fold(
                    onSuccess = { (n, isScel) ->
                        if (isScel) "搜狗 .scel 细胞词库导入成功（共 $n 词，已即时生效）"
                        else "本地 Rime / 文本词库导入成功（共 $n 词，已即时生效）"
                    },
                    onFailure = { e -> "导入失败：${e.message}" }
                )
            }
        }
    }

    val categories = remember { listOf("全部", "理工学科", "医学健康", "动漫游戏", "热词百科") }
    val filteredPacks = remember(selectedCategory) {
        if (selectedCategory == "全部") ExtensionDictManager.catalog
        else ExtensionDictManager.catalog.filter { it.category == selectedCategory }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("扩展专业词库（白霜 · 万象 · 萌娘 · 搜狗直导）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "全线升级 2026 现役词库源，支持简拼命中，手机/平板均可在本地原生直读搜狗 .scel 细胞词库" +
                            if (totalExtWords > 0) " · 当前已加载 $totalExtWords 扩展词" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "扩展词库已按 Tier-3 自动归一化权重，不会污染日常高频词",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "本地导入词库：$localImportedCount 词",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (localImportedCount > 0) {
                            OutlinedButton(onClick = { showClearLocalDialog = true }) {
                                Text("清空本地导入词库")
                            }
                        }
                    }
                }
                OutlinedButton(
                    enabled = busyPackId == null,
                    onClick = { importLocalRimeLauncher.launch(arrayOf("*/*")) }
                ) { Text("导入 .scel / .yaml") }
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                categories.forEach { cat ->
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = cat },
                        label = { Text(cat) }
                    )
                }
            }

            if (statusMsg.isNotEmpty()) {
                Text(statusMsg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                filteredPacks.forEach { pack ->
                    val st = statuses[pack.id]
                    val isBusy = busyPackId == pack.id
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(0.7.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "${pack.title}  (${pack.sizeHint})",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = pack.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (st?.downloaded == true) {
                                    Text(
                                        text = if (st.enabled) "已启用 · ${st.wordCount} 词" else "已下载未启用 · ${st.wordCount} 词",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (st.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            if (st?.downloaded == true) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Switch(
                                        checked = st.enabled,
                                        onCheckedChange = { enabled ->
                                            scope.launch(Dispatchers.IO) {
                                                ExtensionDictManager.setPackEnabled(pack.id, enabled)
                                            }
                                        }
                                    )
                                    TextButton(
                                        enabled = busyPackId == null,
                                        onClick = {
                                            scope.launch(Dispatchers.IO) {
                                                ExtensionDictManager.deletePack(pack.id)
                                            }
                                            statusMsg = "已删除「${pack.title}」"
                                        }
                                    ) { Text("删") }
                                }
                            } else {
                                Button(
                                    enabled = busyPackId == null,
                                    onClick = {
                                        busyPackId = pack.id
                                        statusMsg = "正在下载并编译「${pack.title}」..."
                                        scope.launch {
                                            val res = ExtensionDictManager.downloadAndInstallPack(context, pack)
                                            busyPackId = null
                                            statusMsg = res.fold(
                                                onSuccess = { n -> "「${pack.title}」安装成功（$n 词已启用）" },
                                                onFailure = { e -> "下载失败：${e.message ?: "请检查网络或代理"}" }
                                            )
                                        }
                                    }
                                ) {
                                    Text(if (isBusy) "下载中..." else "下载")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showClearLocalDialog) {
        AlertDialog(
            onDismissRequest = { showClearLocalDialog = false },
            title = { Text("清空本地导入词库？") },
            text = { Text("将删除本机导入的 .scel / .yaml 本地词库（不影响已下载的线上扩展词库包），确定清空吗？") },
            confirmButton = {
                Button(onClick = {
                    showClearLocalDialog = false
                    scope.launch {
                        withContext(Dispatchers.IO) { ExtensionDictManager.clearLocalCustomDict() }
                        localImportedCount = 0
                        statusMsg = "已清空本地导入词库"
                        Toast.makeText(context, "已清空本地导入词库", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("清空") }
            },
            dismissButton = {
                TextButton(onClick = { showClearLocalDialog = false }) { Text("取消") }
            }
        )
    }
}
