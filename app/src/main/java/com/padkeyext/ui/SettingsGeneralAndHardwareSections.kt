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
    val genContext = LocalContext.current
    var editingSoft by remember { mutableStateOf(true) }
    var showAdvanced by remember { mutableStateOf(false) }
    var hapticCheckTick by remember { mutableIntStateOf(0) }
    val systemHapticEnabled = remember(genContext, hapticCheckTick) {
        runCatching {
            Settings.System.getInt(genContext.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0
        }.getOrDefault(true)
    }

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
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = {
                                        runCatching {
                                            genContext.startActivity(
                                                Intent(Settings.ACTION_SOUND_SETTINGS).apply {
                                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                }
                                            )
                                        }
                                    }) { Text("去开启系统触感") }
                                    OutlinedButton(onClick = { hapticCheckTick++ }) { Text("重新检测") }
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(thickness = 0.5.dp)
                Text("大写锁定开启方式", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SoftCapsLockMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.softCapsLockMode == mode,
                            onClick = { AppPrefs.setSoftCapsLockMode(mode) },
                            label = { Text(mode.label) }
                        )
                    }
                }
                SettingSwitchRow(
                    title = "中文模式单击 Shift 进入连续大写",
                    subtitle = "开启后中文输入时点一下 Shift 直接连续输大写字母，再点退出；英文模式仍保持单击单字大写",
                    checked = settings.cnShiftSingleTapCapsLock,
                    onCheckedChange = { AppPrefs.setCnShiftSingleTapCapsLock(it) }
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
                        SoftLetterLongPressMode.SUB_SYMBOL -> "长按字母键输出顶角数字/符号"
                        SoftLetterLongPressMode.UPPERCASE_LETTER -> "长按任意字母键直接输出对应大写字母（中文下无需切 Shift），上滑仍出顶角符号"
                        SoftLetterLongPressMode.OFF -> "关闭字母键长按输出"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                SettingSwitchRow(
                    title = "拼音候选条：拼音单独顶出一行",
                    subtitle = "保留现有外观，开启后在候选条上方独立占一行显示拼音，绝不遮挡上方输入框",
                    checked = settings.softPinnedPinyinRow,
                    onCheckedChange = { AppPrefs.setSoftPinnedPinyinRow(it) }
                )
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

                var showCustomNextWordEditor by remember { mutableStateOf(false) }
                var customRuleTrigger by remember { mutableStateOf("") }
                var customRuleTargets by remember { mutableStateOf("") }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showCustomNextWordEditor = !showCustomNextWordEditor },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "自定义下一词联想规则 (${settings.customNextWordRules.size})",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "如设置「呢 → ？」，打完「好呢」后候选栏首位自动推荐「？」",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = if (showCustomNextWordEditor) "收起 ▴" else "编辑 ▾",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        AnimatedVisibility(visible = showCustomNextWordEditor) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    listOf(
                                        Triple("呢", listOf("？", "吧"), "+ 呢 → ？/吧"),
                                        Triple("吗", listOf("？"), "+ 吗 → ？"),
                                        Triple("哈哈", listOf("哈哈哈", "😂"), "+ 哈哈 → 哈哈哈")
                                    ).forEach { (trig, cands, chipLabel) ->
                                        FilterChip(
                                            selected = trig in settings.customNextWordRules,
                                            onClick = {
                                                AppPrefs.upsertCustomNextWordRule(trig, cands)
                                                Toast.makeText(genContext, "已添加联想规则「$trig → ${cands.joinToString(" / ")}」", Toast.LENGTH_SHORT).show()
                                            },
                                            label = { Text(chipLabel) }
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = customRuleTrigger,
                                        onValueChange = { customRuleTrigger = it.take(16) },
                                        modifier = Modifier.weight(0.36f),
                                        singleLine = true,
                                        label = { Text("触发字词") }
                                    )
                                    OutlinedTextField(
                                        value = customRuleTargets,
                                        onValueChange = { customRuleTargets = it.take(80) },
                                        modifier = Modifier.weight(0.64f),
                                        singleLine = true,
                                        label = { Text("联想词（逗号或空格分隔）") }
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    Button(
                                        onClick = {
                                            val trig = customRuleTrigger.trim()
                                            val targets = customRuleTargets
                                                .split(',', '，', '、', ' ')
                                                .map { it.trim() }
                                                .filter { it.isNotEmpty() }
                                            if (trig.isEmpty() || targets.isEmpty()) {
                                                Toast.makeText(genContext, "请填写触发字词和至少一个联想词", Toast.LENGTH_SHORT).show()
                                            } else {
                                                AppPrefs.upsertCustomNextWordRule(trig, targets)
                                                customRuleTrigger = ""
                                                customRuleTargets = ""
                                                Toast.makeText(genContext, "已保存联想规则「$trig」", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    ) { Text("添加规则") }
                                }
                                if (settings.customNextWordRules.isNotEmpty()) {
                                    HorizontalDivider(thickness = 0.5.dp)
                                    settings.customNextWordRules.entries.forEach { (trig, cands) ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "$trig  →  ${cands.joinToString(" · ")}",
                                                style = MaterialTheme.typography.bodyMedium,
                                                modifier = Modifier.weight(1f),
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            TextButton(onClick = { AppPrefs.removeCustomNextWordRule(trig) }) {
                                                Text("删除", color = MaterialTheme.colorScheme.error)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(thickness = 0.5.dp)

                SettingSwitchRow(
                    title = "屏蔽候选栏常见人名",
                    subtitle = "开启后自动过滤词库里的常见 2–3 字人名，避免打普通字词时被姓名占满候选（不影响常用词与下方自定义人名）",
                    checked = settings.hidePersonNameCandidates,
                    onCheckedChange = { AppPrefs.setHidePersonNameCandidates(it) }
                )

                var showCustomPersonNames by remember { mutableStateOf(false) }
                var customNameDraft by remember { mutableStateOf("") }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showCustomPersonNames = !showCustomPersonNames },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "自定义人名 (${settings.customPersonNames.size})",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "自动识别全拼与首字母简拼，即使开启人名屏蔽也始终置顶显示",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = if (showCustomPersonNames) "收起 ▴" else "管理 ▾",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        AnimatedVisibility(visible = showCustomPersonNames) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "直接填姓名即可（如「林千纱」）；遇多音姓氏可写「单田芳=shantianfang」",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = customNameDraft,
                                        onValueChange = { customNameDraft = it.take(48) },
                                        modifier = Modifier.weight(1f),
                                        singleLine = true,
                                        label = { Text("输入人名（或 姓名=拼音）") }
                                    )
                                    Button(onClick = {
                                        val entry = customNameDraft.trim()
                                        if (entry.isEmpty()) {
                                            Toast.makeText(genContext, "请先输入人名", Toast.LENGTH_SHORT).show()
                                        } else {
                                            AppPrefs.addCustomPersonName(entry)
                                            customNameDraft = ""
                                            Toast.makeText(genContext, "已添加自定义人名「$entry」", Toast.LENGTH_SHORT).show()
                                        }
                                    }) { Text("添加") }
                                }
                                if (settings.customPersonNames.isNotEmpty()) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        settings.customPersonNames.forEach { entry ->
                                            FilterChip(
                                                selected = true,
                                                onClick = {
                                                    AppPrefs.removeCustomPersonName(entry)
                                                    Toast.makeText(genContext, "已移除「$entry」", Toast.LENGTH_SHORT).show()
                                                },
                                                label = { Text("$entry  ✕") }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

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

                HorizontalDivider(thickness = 0.5.dp)

                SettingSwitchRow(
                    title = "候选栏符号联想总开关",
                    subtitle = "打 alpha/du/jiantou 等拼音时顺带推荐对应符号；候选栏长按任意符号可直接「降频 / 屏蔽 / 改触发词」",
                    checked = settings.enableDirectSymbolSuggest,
                    onCheckedChange = { AppPrefs.setEnableDirectSymbolSuggest(it) }
                )
                if (settings.enableDirectSymbolSuggest || settings.enablePinyinEmoji) {
                    Text(
                        text = "允许出现在候选中的符号分组（点亮=允许，熄灭=关闭）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val suggestCats = remember {
                        listOf(
                            SymbolRepository.CAT_PUNCT to "标点",
                            SymbolRepository.CAT_MATH to "数学",
                            SymbolRepository.CAT_GREEK to "希腊",
                            SymbolRepository.CAT_UNIT to "单位",
                            SymbolRepository.CAT_SHAPE to "图形",
                            SymbolRepository.CAT_ARROW to "箭头",
                            SymbolRepository.CAT_EMOJI to "Emoji",
                            SymbolRepository.CAT_CUSTOM to "自定义"
                        )
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        suggestCats.forEach { (catId, label) ->
                            val enabled = catId !in settings.disabledSymbolSuggestCategories
                            FilterChip(
                                selected = enabled,
                                onClick = { AppPrefs.toggleSymbolSuggestCategory(catId) },
                                label = { Text(label) }
                            )
                        }
                    }
                    if (settings.blockedSuggestSymbols.isNotEmpty() || settings.demotedSuggestSymbols.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "已屏蔽 ${settings.blockedSuggestSymbols.size} 个 · 已降频 ${settings.demotedSuggestSymbols.size} 个",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            TextButton(onClick = { AppPrefs.resetSymbolSuggestAdjustments() }) {
                                Text("全部恢复")
                            }
                        }
                    }
                }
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
