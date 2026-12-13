package com.padkeyext.ui

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.padkeyext.data.db.AppDatabase
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.pinyin.ShuangpinScheme
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.symbol.SymbolRepository
import kotlinx.coroutines.launch

/**
 * PINYIN tab: 拼音方案 / 模糊音与纠错, 候选智能增强, 符号·Emoji·化学式联想, 个人学习记忆.
 *
 * All settings values arrive through [settings] (never read a StateFlow in composition); every write
 * goes through the existing [AppPrefs] setters so the rest of the app stays in sync.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsPinyinAndCandidateSection(
    settings: PadKeySettings,
    database: AppDatabase
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showFuzzyPairs by remember { mutableStateOf(false) }
    var showClearLearnedDialog by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // ────────────────────────────── 拼音方案、模糊音与纠错 ──────────────────────────────
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "拼音方案、模糊音与纠错",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "双拼方案、模糊音容错范围与按键纠错精度",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Text("拼音输入方案", style = MaterialTheme.typography.labelLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ShuangpinScheme.entries.forEach { scheme ->
                        FilterChip(
                            selected = settings.shuangpinScheme == scheme,
                            onClick = { AppPrefs.setShuangpinScheme(scheme) },
                            label = { Text(scheme.label) }
                        )
                    }
                }

                AnimatedVisibility(visible = settings.shuangpinScheme != ShuangpinScheme.OFF) {
                    val keyPreview = if (settings.shuangpinScheme == ShuangpinScheme.XIAOHE) {
                        "dc'ni'mk'bj"
                    } else {
                        "dk'ni'my'bj"
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("双拼候选栏编码显示", style = MaterialTheme.typography.labelLarge)
                        Text(
                            text = "选择输入时编码条展示展开后的全拼还是原始双拼键位（不影响候选识别与词频学习）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(
                                selected = !settings.shuangpinDisplayRawKeys,
                                onClick = { AppPrefs.setShuangpinDisplayRawKeys(false) },
                                label = { Text("显示拼音 (dao'ni'ming'ban)") }
                            )
                            FilterChip(
                                selected = settings.shuangpinDisplayRawKeys,
                                onClick = { AppPrefs.setShuangpinDisplayRawKeys(true) },
                                label = { Text("显示键位 ($keyPreview)") }
                            )
                        }
                    }
                }

                HorizontalDivider(thickness = 0.5.dp)

                SettingSwitchRow(
                    title = "前后鼻音模糊音 (an/ang · en/eng · in/ing)",
                    subtitle = "减少前后鼻音混淆",
                    checked = settings.fuzzyNasal,
                    onCheckedChange = { AppPrefs.setFuzzyNasal(it) }
                )
                SettingSwitchRow(
                    title = "平翘舌模糊音 (z/zh · c/ch · s/sh)",
                    subtitle = "平翘舌自动容错",
                    checked = settings.fuzzyRetroflex,
                    onCheckedChange = { AppPrefs.setFuzzyRetroflex(it) }
                )
                SettingSwitchRow(
                    title = "声母模糊音 (n/l · f/h · r/l)",
                    subtitle = "按个人习惯开启",
                    checked = settings.fuzzyInitialNLFR,
                    onCheckedChange = { AppPrefs.setFuzzyInitialNLFR(it) }
                )

                val fuzzyPairs = remember {
                    listOf(
                        "z_zh" to "z ↔ zh",
                        "c_ch" to "c ↔ ch",
                        "s_sh" to "s ↔ sh",
                        "an_ang" to "an ↔ ang",
                        "en_eng" to "en ↔ eng",
                        "in_ing" to "in ↔ ing",
                        "n_l" to "n ↔ l",
                        "f_h" to "f ↔ h",
                        "r_l" to "r ↔ l"
                    )
                }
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
                                .clickable { showFuzzyPairs = !showFuzzyPairs },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "按单对音节精细调整",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "总开关打开后，可单独关闭某一对音节（点亮=启用）",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = if (showFuzzyPairs) "收起 ▴" else "展开 ▾",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        AnimatedVisibility(visible = showFuzzyPairs) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                fuzzyPairs.forEach { (pairId, label) ->
                                    val pairEnabled = settings.isFuzzyPairEnabled(pairId)
                                    FilterChip(
                                        selected = pairEnabled,
                                        onClick = { AppPrefs.setFuzzyPairEnabled(pairId, !pairEnabled) },
                                        label = { Text(label) }
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(thickness = 0.5.dp)

                SettingSwitchRow(
                    title = "拼音按键自动纠错",
                    subtitle = "关闭后仅按原拼解码，不自动改写相邻键误触/漏键",
                    checked = settings.enablePinyinTypoCorrection,
                    onCheckedChange = { AppPrefs.setEnablePinyinTypoCorrection(it) }
                )
            }
        }

        // ────────────────────────────── 候选智能增强 ──────────────────────────────
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "候选智能增强",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "软硬键盘联想、自定义下一词、人名屏蔽与中英混输",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                SettingSwitchRow(
                    title = "软硬键盘输入设置同步",
                    subtitle = "软键盘与外接键盘共用同一套联想与删字设置",
                    checked = settings.syncSoftHwInputSettings,
                    onCheckedChange = { AppPrefs.setSyncSoftHwInputSettings(it) }
                )

                SettingSwitchRow(
                    title = "打完字自动联想下一词",
                    subtitle = "选完词后在软键盘候选栏给出下一词",
                    checked = settings.enableNextWordPrediction,
                    onCheckedChange = { AppPrefs.setNextWordPrediction(isSoft = true, enabled = it) }
                )
                SettingSwitchRow(
                    title = "外接键盘自动联想下一词",
                    subtitle = "物理键盘候选条同样给出下一词",
                    checked = settings.hwNextWordPrediction,
                    onCheckedChange = { AppPrefs.setNextWordPrediction(isSoft = false, enabled = it) }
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
                                                Toast.makeText(context, "已添加联想规则「$trig → ${cands.joinToString(" / ")}」", Toast.LENGTH_SHORT).show()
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
                                                Toast.makeText(context, "请填写触发字词和至少一个联想词", Toast.LENGTH_SHORT).show()
                                            } else {
                                                AppPrefs.upsertCustomNextWordRule(trig, targets)
                                                customRuleTrigger = ""
                                                customRuleTargets = ""
                                                Toast.makeText(context, "已保存联想规则「$trig」", Toast.LENGTH_SHORT).show()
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
                    subtitle = "开启后自动过滤主词典与扩展词库里的常见 2–3 字人名，避免打普通字词时被姓名占满候选（不影响常用词与下方自定义人名）",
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
                                            Toast.makeText(context, "请先输入人名", Toast.LENGTH_SHORT).show()
                                        } else {
                                            AppPrefs.addCustomPersonName(entry)
                                            customNameDraft = ""
                                            Toast.makeText(context, "已添加自定义人名「$entry」", Toast.LENGTH_SHORT).show()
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
                                                    Toast.makeText(context, "已移除「$entry」", Toast.LENGTH_SHORT).show()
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

                SettingSwitchRow(
                    title = "中英混输",
                    subtitle = "中文模式下直接打出常用英文词",
                    checked = settings.enableMixedCnEnInput,
                    onCheckedChange = { AppPrefs.setEnableMixedCnEnInput(it) }
                )
                SettingSwitchRow(
                    title = "英文词库联想",
                    subtitle = "关闭后英文模式直接上屏",
                    checked = settings.enableEnglishPrediction,
                    onCheckedChange = { AppPrefs.setEnableEnglishPrediction(it) }
                )
                SettingSwitchRow(
                    title = "云拼音补全",
                    subtitle = "长句联网补充网络新词",
                    checked = settings.enableCloudPinyin,
                    onCheckedChange = { AppPrefs.setEnableCloudPinyin(it) }
                )
            }
        }

        // ────────────────────────────── 符号 / Emoji / 化学式联想 ──────────────────────────────
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "符号 / Emoji / 化学式联想",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "候选中的符号与表情分级、分组白名单与化学式顺带输出",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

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
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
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

                HorizontalDivider(thickness = 0.5.dp)

                SettingSwitchRow(
                    title = "拼音联想 Emoji",
                    subtitle = "打情绪或物品词时靠后附带表情",
                    checked = settings.enablePinyinEmoji,
                    onCheckedChange = { AppPrefs.setEnablePinyinEmoji(it) }
                )
                SettingSwitchRow(
                    title = "化学式与化合物快速输入",
                    subtitle = "打 liusuan/eryanghuatan 等拼音顺带出 H₂SO₄/CO₂；随时打 vc 进入万能化学式",
                    checked = settings.enableChemPinyinSuggest,
                    onCheckedChange = { AppPrefs.setEnableChemPinyinSuggest(it) }
                )
            }
        }

        // ────────────────────────────── 个人学习记忆 ──────────────────────────────
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "个人学习记忆",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "引擎会按你的选词自动调整词频；这里控制学习范围，并可一键清空全部自动学习记录",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                SettingSwitchRow(
                    title = "单字自动调频学习",
                    subtitle = "关闭后仅学习 2 字及以上词组，避免误触冷门字打乱常用字顺序",
                    checked = settings.enableSingleCharLearning,
                    onCheckedChange = { AppPrefs.setEnableSingleCharLearning(it) }
                )

                HorizontalDivider(thickness = 0.5.dp)

                OutlinedButton(onClick = { showClearLearnedDialog = true }) {
                    Text("一键清空已学习词频与二元习惯")
                }
                Text(
                    text = "仅清空自动学习的词频与二元习惯；自定义短语与词库不会被删除",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    if (showClearLearnedDialog) {
        AlertDialog(
            onDismissRequest = { showClearLearnedDialog = false },
            title = { Text("清空自动学习记录？") },
            text = {
                Text("将删除所有自动学习的单字/词组词频与二元习惯（自定义短语会保留），此操作不可撤销。")
            },
            confirmButton = {
                TextButton(onClick = {
                    showClearLearnedDialog = false
                    scope.launch {
                        PinyinEngine.clearAllLearnedDataAsync(scope, database)
                    }
                    Toast.makeText(context, "已清空自动学习记录（自定义短语已保留）", Toast.LENGTH_SHORT).show()
                }) {
                    Text("确认清空", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearLearnedDialog = false }) { Text("取消") }
            }
        )
    }
}
