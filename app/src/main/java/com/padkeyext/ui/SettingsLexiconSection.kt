package com.padkeyext.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.padkeyext.AppContainer
import com.padkeyext.R
import com.padkeyext.data.db.AppDatabase
import com.padkeyext.data.db.UserWordEntity
import com.padkeyext.data.symbol.CustomLexiconStore
import com.padkeyext.data.symbol.CustomSymbolRecord
import com.padkeyext.data.symbol.CustomWordRecord
import com.padkeyext.data.symbol.SymbolRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class LexiconSectionMode {
    WORDS_ONLY,
    SYMBOLS_ONLY
}

private enum class LexiconTab(val label: String) {
    WORDS("自定义词库 / 短语"),
    LEARNED("自动学习词条"),
    KAOMOJI("颜文字触发词"),
    EMOJI("Emoji 触发词"),
    SYMBOLS("直出符号库")
}

private data class LexiconEditModalState(
    val tab: LexiconTab,
    val wordId: Long? = null,
    val originalSymbol: String? = null,
    val isBuiltIn: Boolean = false,
    val code: String,
    val value: String,
    val name: String
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsLexiconSection(
    database: AppDatabase,
    customWords: List<UserWordEntity> = emptyList(),
    learnedWords: List<UserWordEntity> = emptyList(),
    mode: LexiconSectionMode = LexiconSectionMode.WORDS_ONLY
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val container = remember { AppContainer.current }
    val customKaomojis by container.customLexiconStore.customKaomojis.collectAsState()
    val hiddenKaomojis by container.customLexiconStore.hiddenKaomojis.collectAsState()
    val customEmojis by container.customLexiconStore.customEmojis.collectAsState()
    val hiddenEmojis by container.customLexiconStore.hiddenEmojis.collectAsState()
    val customSymbols by container.customLexiconStore.customSymbols.collectAsState()
    val hiddenSymbols by container.customLexiconStore.hiddenSymbols.collectAsState()

    val visibleTabs = remember(mode) {
        when (mode) {
            LexiconSectionMode.WORDS_ONLY -> listOf(LexiconTab.WORDS, LexiconTab.LEARNED)
            LexiconSectionMode.SYMBOLS_ONLY -> listOf(LexiconTab.KAOMOJI, LexiconTab.EMOJI, LexiconTab.SYMBOLS)
        }
    }
    var activeTab by remember(mode) { mutableStateOf(visibleTabs.first()) }
    var searchQuery by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf("") }

    // Manual Add inputs
    var codeInput by remember { mutableStateOf("") }
    var valueInput by remember { mutableStateOf("") }
    var nameInput by remember { mutableStateOf("") }
    var editingWordId by remember { mutableStateOf<Long?>(null) }
    // In-place Edit Modal Dialog (keeps list scroll position intact + full multiline editing)
    var editModal by remember { mutableStateOf<LexiconEditModalState?>(null) }

    // Bulk paste area
    var bulkText by remember { mutableStateOf("") }
    var showBulkBox by remember { mutableStateOf(false) }

    fun currentTemplate(): String = when (activeTab) {
        LexiconTab.WORDS, LexiconTab.LEARNED -> CustomLexiconStore.WORDS_TXT_TEMPLATE
        LexiconTab.KAOMOJI -> CustomLexiconStore.KAOMOJI_TXT_TEMPLATE
        LexiconTab.EMOJI -> CustomLexiconStore.EMOJI_TXT_TEMPLATE
        LexiconTab.SYMBOLS -> CustomLexiconStore.SYMBOLS_TXT_TEMPLATE
    }

    fun currentFormatHint(): String = when (activeTab) {
        LexiconTab.WORDS -> "自动兼容：ChisaKey TSV（编码<Tab>词条[<Tab>权重]）、Rime .dict.yaml、搜狗/百度/QQ短语（编码,1=词条 / 编码=词条）、Gboard 词典与 JSON"
        LexiconTab.LEARNED -> "自动学习词条记录你高频打出的新词，可在此搜索/删除错学词或升级为常驻词；完整学习习惯（含联词与符号频次）可在上方整机备份中一键迁移。"
        LexiconTab.KAOMOJI -> "格式：每行 触发词1,触发词2<Tab>颜文字<Tab>备注（支持 .txt / .json，会覆盖同颜文字内置触发词）"
        LexiconTab.EMOJI -> "格式：每行 触发词1,触发词2<Tab>Emoji<Tab>名称（支持自定义新增任意 Emoji/组合表情，vb 与拼音联想即时生效）"
        LexiconTab.SYMBOLS -> "格式：每行 编码1,编码2<Tab>符号<Tab>名称（支持 .txt / .json，中英文免 v 模式与 vf 均即时生效）"
    }

    fun buildExportContent(): String = when (activeTab) {
        LexiconTab.WORDS -> container.customLexiconStore.formatWordsTsv(
            customWords.map { CustomWordRecord(it.code, it.word, it.weight) }
        )
        LexiconTab.LEARNED -> container.customLexiconStore.formatWordsTsv(
            learnedWords.map { CustomWordRecord(it.code, it.word, it.weight) }
        )
        LexiconTab.KAOMOJI -> {
            val merged = container.customLexiconStore.mergeKaomojiEntries(container.symbolAssetsIndex.kaomojiEntries)
            container.customLexiconStore.formatSymbolsTsv(
                merged.map { CustomSymbolRecord(it.symbol, it.name, it.aliases) },
                "# ChisaKey 颜文字触发词（每行：触发词(逗号分隔)<Tab>颜文字<Tab>备注）"
            )
        }
        LexiconTab.EMOJI -> {
            val all = if (customEmojis.isNotEmpty()) {
                customEmojis
            } else {
                container.symbolAssetsIndex.emojiEntries.take(80).map { CustomSymbolRecord(it.symbol, it.name, it.aliases) }
            }
            container.customLexiconStore.formatSymbolsTsv(
                all,
                "# ChisaKey Emoji 触发词（每行：触发词(逗号分隔)<Tab>Emoji<Tab>名称）"
            )
        }
        LexiconTab.SYMBOLS -> {
            val all = customSymbols + container.symbolRepository.searchCuratedSymbols("", emptyMap(), limit = 40)
                .filter { e -> customSymbols.none { it.symbol == e.symbol } }
                .map { CustomSymbolRecord(it.symbol, it.name, it.aliases) }
            container.customLexiconStore.formatSymbolsTsv(
                all,
                "# ChisaKey 直出符号库（每行：编码(逗号分隔)<Tab>符号<Tab>名称）"
            )
        }
    }

    fun applyImportRaw(raw: String) {
        when (activeTab) {
            LexiconTab.WORDS, LexiconTab.LEARNED -> {
                val summary = container.customLexiconStore.parseWordTextDetailed(raw)
                val parsed = summary.records
                if (parsed.isEmpty()) {
                    feedback = "未解析到有效词条，支持 TSV、Rime .dict.yaml、搜狗/百度短语（编码,1=词条）或 JSON"
                    return
                }
                scope.launch(Dispatchers.IO) {
                    parsed.forEach { rec ->
                        database.userWordDao().upsert(
                            UserWordEntity(code = rec.code, word = rec.word, weight = rec.weight, isCustom = true)
                        )
                    }
                    withContext(Dispatchers.Main) {
                        val skipHint = if (summary.skippedLines > 0) "（跳过 ${summary.skippedLines} 行无效内容）" else ""
                        feedback = "已识别「${summary.detectedFormat}」并导入 ${parsed.size} 条自定义词库$skipHint，即时生效"
                    }
                }
            }
            LexiconTab.KAOMOJI -> {
                val count = container.customLexiconStore.importCustomKaomojis(raw)
                feedback = if (count > 0) "已导入 $count 条颜文字触发词（vy 与符号面板即时生效）" else "未解析到有效颜文字条目"
            }
            LexiconTab.EMOJI -> {
                val count = container.customLexiconStore.importCustomEmojis(raw)
                feedback = if (count > 0) "已导入 $count 条自定义 Emoji（vb、符号面板与拼音联想即时生效）" else "未解析到有效 Emoji 条目"
            }
            LexiconTab.SYMBOLS -> {
                val count = container.customLexiconStore.importCustomSymbols(raw)
                feedback = if (count > 0) "已导入 $count 条直出符号（中英文直出与 vf 即时生效）" else "未解析到有效符号条目"
            }
        }
    }

    val openDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val text = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            }.getOrNull()
            withContext(Dispatchers.Main) {
                if (text.isNullOrBlank()) {
                    feedback = "读取文件失败或文件为空"
                } else {
                    applyImportRaw(text)
                }
            }
        }
    }

    val createDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val payload = buildExportContent()
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(payload) }
            }.isSuccess
            withContext(Dispatchers.Main) {
                feedback = if (ok) "导出成功，文件已保存" else "导出失败，请检查存储权限"
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // 1. Sub-tab switcher + Import/Export Bar
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (LexiconTab.WORDS in visibleTabs) {
                        FilterChip(
                            selected = activeTab == LexiconTab.WORDS,
                            onClick = {
                                activeTab = LexiconTab.WORDS
                                editingWordId = null; codeInput = ""; valueInput = ""; nameInput = ""; feedback = ""
                            },
                            label = { Text("${LexiconTab.WORDS.label} (${customWords.size})") }
                        )
                    }
                    if (LexiconTab.LEARNED in visibleTabs) {
                        FilterChip(
                            selected = activeTab == LexiconTab.LEARNED,
                            onClick = {
                                activeTab = LexiconTab.LEARNED
                                editingWordId = null; codeInput = ""; valueInput = ""; nameInput = ""; feedback = ""
                            },
                            label = { Text("${LexiconTab.LEARNED.label} (${learnedWords.size})") }
                        )
                    }
                    if (LexiconTab.KAOMOJI in visibleTabs) {
                        FilterChip(
                            selected = activeTab == LexiconTab.KAOMOJI,
                            onClick = {
                                activeTab = LexiconTab.KAOMOJI
                                editingWordId = null; codeInput = ""; valueInput = ""; nameInput = ""; feedback = ""
                            },
                            label = { Text("${LexiconTab.KAOMOJI.label} (+${customKaomojis.size})") }
                        )
                    }
                    if (LexiconTab.EMOJI in visibleTabs) {
                        FilterChip(
                            selected = activeTab == LexiconTab.EMOJI,
                            onClick = {
                                activeTab = LexiconTab.EMOJI
                                editingWordId = null; codeInput = ""; valueInput = ""; nameInput = ""; feedback = ""
                            },
                            label = { Text("${LexiconTab.EMOJI.label} (+${customEmojis.size})") }
                        )
                    }
                    if (LexiconTab.SYMBOLS in visibleTabs) {
                        FilterChip(
                            selected = activeTab == LexiconTab.SYMBOLS,
                            onClick = {
                                activeTab = LexiconTab.SYMBOLS
                                editingWordId = null; codeInput = ""; valueInput = ""; nameInput = ""; feedback = ""
                            },
                            label = { Text("${LexiconTab.SYMBOLS.label} (+${customSymbols.size})") }
                        )
                    }
                }

                // Inline Import Format Guide & Template Box right next to controls
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "导入格式说明与模板",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = currentFormatHint(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = currentTemplate(),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
                                .padding(8.dp)
                        )
                    }
                }

                // Import / Export / Restore action buttons (FlowRow wraps cleanly, zero horizontal scroll!)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            openDocLauncher.launch(arrayOf("text/*", "application/json", "*/*"))
                        }
                    ) {
                        Text("📥 从文件导入 (.txt/.json)")
                    }
                    OutlinedButton(
                        onClick = {
                            showBulkBox = !showBulkBox
                            if (showBulkBox && bulkText.isBlank()) {
                                bulkText = currentTemplate()
                            }
                        }
                    ) {
                        Text(if (showBulkBox) "收起粘贴导入框" else "📋 粘贴批量导入")
                    }
                    OutlinedButton(
                        onClick = {
                            val fileName = when (activeTab) {
                                LexiconTab.WORDS -> "chisakey_words.txt"
                                LexiconTab.LEARNED -> "chisakey_learned_words.txt"
                                LexiconTab.KAOMOJI -> "chisakey_kaomoji.txt"
                                LexiconTab.EMOJI -> "chisakey_emoji.txt"
                                LexiconTab.SYMBOLS -> "chisakey_symbols.txt"
                            }
                            createDocLauncher.launch(fileName)
                        }
                    ) {
                        Text("📤 导出为文件")
                    }
                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(ClipboardManager::class.java)
                            cm?.setPrimaryClip(ClipData.newPlainText("ChisaKey Export", buildExportContent()))
                            Toast.makeText(context, "已复制导出内容到剪贴板", Toast.LENGTH_SHORT).show()
                        }
                    ) {
                        Text("📋 复制导出内容")
                    }
                    if (activeTab == LexiconTab.LEARNED && learnedWords.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                scope.launch(Dispatchers.IO) { database.userWordDao().clearLearnedWords() }
                                feedback = "已清空全部自动学习词条"
                            }
                        ) { Text("清空全部学习词") }
                    }
                    if (activeTab == LexiconTab.KAOMOJI && (customKaomojis.isNotEmpty() || hiddenKaomojis.isNotEmpty())) {
                        TextButton(
                            onClick = {
                                container.customLexiconStore.resetKaomojiDefaults()
                                feedback = "已恢复全部内置颜文字默认触发词"
                            }
                        ) { Text("恢复默认") }
                    }
                    if (activeTab == LexiconTab.EMOJI && (customEmojis.isNotEmpty() || hiddenEmojis.isNotEmpty())) {
                        TextButton(
                            onClick = {
                                container.customLexiconStore.resetEmojiDefaults()
                                feedback = "已恢复全部内置 Emoji 默认触发词"
                            }
                        ) { Text("恢复默认") }
                    }
                    if (activeTab == LexiconTab.SYMBOLS && (customSymbols.isNotEmpty() || hiddenSymbols.isNotEmpty())) {
                        TextButton(
                            onClick = {
                                container.customLexiconStore.resetSymbolDefaults()
                                feedback = "已恢复全部内置直出符号默认映射"
                            }
                        ) { Text("恢复默认") }
                    }
                }

                if (showBulkBox) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = bulkText,
                            onValueChange = { bulkText = it },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 4,
                            maxLines = 8,
                            label = { Text("粘贴 TSV 或 JSON 文本（可直接按模板修改后导入）") }
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    applyImportRaw(bulkText)
                                    showBulkBox = false
                                }
                            ) { Text("确认导入") }
                            OutlinedButton(onClick = { bulkText = currentTemplate() }) {
                                Text("填入示例模板")
                            }
                            TextButton(onClick = { bulkText = "" }) { Text("清空") }
                        }
                    }
                }

                if (feedback.isNotEmpty()) {
                    Text(
                        text = feedback,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        // 2. Manual Add / Edit Card (with template quick-fill button)
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (editingWordId != null) "修改条目" else "手动新增 / 修改",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    TextButton(
                        onClick = {
                            when (activeTab) {
                                LexiconTab.WORDS, LexiconTab.LEARNED -> { codeInput = "ck"; valueInput = "ChisaKey"; nameInput = "" }
                                LexiconTab.KAOMOJI -> { codeInput = "yygq, yyr"; valueInput = "(\u3000^ω^)"; nameInput = "阴阳人" }
                                LexiconTab.EMOJI -> { codeInput = "chigua, cg"; valueInput = "🍉"; nameInput = "吃瓜" }
                                LexiconTab.SYMBOLS -> { codeInput = "ohm, oumu"; valueInput = "Ω"; nameInput = "欧姆" }
                            }
                        }
                    ) { Text("填入填写示例") }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = codeInput,
                        onValueChange = { codeInput = it },
                        modifier = Modifier.weight(0.35f),
                        singleLine = true,
                        label = {
                            Text(
                                when (activeTab) {
                                    LexiconTab.WORDS, LexiconTab.LEARNED -> "编码 (如 ck)"
                                    LexiconTab.KAOMOJI -> "触发拼音 (逗号分隔)"
                                    LexiconTab.EMOJI -> "触发拼音 (逗号分隔)"
                                    LexiconTab.SYMBOLS -> "直出编码 (逗号分隔)"
                                }
                            )
                        }
                    )
                    OutlinedTextField(
                        value = valueInput,
                        onValueChange = { valueInput = it },
                        modifier = Modifier.weight(0.38f),
                        singleLine = false,
                        minLines = 1,
                        maxLines = 6,
                        label = {
                            Text(
                                when (activeTab) {
                                    LexiconTab.WORDS, LexiconTab.LEARNED -> "词条 / 常用语"
                                    LexiconTab.KAOMOJI -> "颜文字 / 多行字符画"
                                    LexiconTab.EMOJI -> "Emoji 本体 (如 🍉)"
                                    LexiconTab.SYMBOLS -> "符号本体 (如 Ω)"
                                }
                            )
                        }
                    )
                    if (activeTab != LexiconTab.WORDS && activeTab != LexiconTab.LEARNED) {
                        OutlinedTextField(
                            value = nameInput,
                            onValueChange = { nameInput = it },
                            modifier = Modifier.weight(0.27f),
                            singleLine = true,
                            label = { Text("备注/名称") }
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val rawCode = codeInput.trim()
                            val rawVal = valueInput.trim()
                            if (rawCode.isEmpty() || rawVal.isEmpty()) {
                                feedback = "请先填写编码与对应内容"
                                return@Button
                            }
                            when (activeTab) {
                                LexiconTab.WORDS, LexiconTab.LEARNED -> {
                                    val cleanCode = rawCode.lowercase().replace(" ", "")
                                    val oldId = editingWordId
                                    scope.launch(Dispatchers.IO) {
                                        if (oldId != null) {
                                            database.userWordDao().deleteById(oldId)
                                        }
                                        database.userWordDao().upsert(
                                            UserWordEntity(code = cleanCode, word = rawVal, weight = 80_000, lastUsedAt = System.currentTimeMillis(), isCustom = true)
                                        )
                                        withContext(Dispatchers.Main) {
                                            feedback = "已保存词条：$cleanCode → $rawVal"
                                            editingWordId = null; codeInput = ""; valueInput = ""
                                        }
                                    }
                                }
                                LexiconTab.KAOMOJI -> {
                                    val trigs = rawCode.split(',', '，', ';', '；').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
                                    container.customLexiconStore.upsertCustomKaomoji(CustomSymbolRecord(rawVal, nameInput.trim().ifEmpty { rawVal }, trigs))
                                    feedback = "已保存颜文字：${trigs.joinToString(",")} → $rawVal"
                                    codeInput = ""; valueInput = ""; nameInput = ""
                                }
                                LexiconTab.EMOJI -> {
                                    val trigs = rawCode.split(',', '，', ';', '；').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
                                    container.customLexiconStore.upsertCustomEmoji(CustomSymbolRecord(rawVal, nameInput.trim().ifEmpty { rawVal }, trigs))
                                    feedback = "已保存 Emoji：${trigs.joinToString(",")} → $rawVal"
                                    codeInput = ""; valueInput = ""; nameInput = ""
                                }
                                LexiconTab.SYMBOLS -> {
                                    val trigs = rawCode.split(',', '，', ';', '；').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
                                    container.customLexiconStore.upsertCustomSymbol(CustomSymbolRecord(rawVal, nameInput.trim().ifEmpty { rawVal }, trigs))
                                    feedback = "已保存直出符号：${trigs.joinToString(",")} → $rawVal"
                                    codeInput = ""; valueInput = ""; nameInput = ""
                                }
                            }
                        }
                    ) {
                        Text(if (editingWordId != null) "保存修改" else "＋ 保存到库")
                    }
                    if (editingWordId != null || codeInput.isNotEmpty() || valueInput.isNotEmpty()) {
                        TextButton(onClick = { editingWordId = null; codeInput = ""; valueInput = ""; nameInput = "" }) {
                            Text("取消")
                        }
                    }
                }
            }
        }

        // 3. Searchable Item List with Edit / Delete
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("搜索已有编码、词条、颜文字或符号（可点右侧「改」「删」直接调整）") }
                )

                val q = searchQuery.trim().lowercase()
                when (activeTab) {
                    LexiconTab.WORDS -> {
                        val filtered = customWords.filter {
                            q.isEmpty() || it.code.contains(q, true) || it.word.contains(q, true)
                        }.take(80)
                        if (filtered.isEmpty()) {
                            LexiconEmptyMascot("暂无匹配的自定义词条，可在上方新增或批量导入")
                        } else {
                            filtered.forEach { item ->
                                LexiconItemRow(
                                    code = item.code,
                                    value = item.word,
                                    tag = "自定义",
                                    onEdit = {
                                        editModal = LexiconEditModalState(
                                            tab = LexiconTab.WORDS,
                                            wordId = item.id,
                                            code = item.code,
                                            value = item.word,
                                            name = ""
                                        )
                                    },
                                    onDelete = {
                                        scope.launch(Dispatchers.IO) { database.userWordDao().deleteById(item.id); container.cloudSyncManager.recordDeletedWord(context, item.code, item.word) }
                                        feedback = "已删除词条：${item.word}"
                                    }
                                )
                            }
                        }
                    }
                    LexiconTab.LEARNED -> {
                        val filtered = learnedWords.filter {
                            q.isEmpty() || it.code.contains(q, true) || it.word.contains(q, true)
                        }.take(50)
                        if (filtered.isEmpty()) {
                            LexiconEmptyMascot("暂无自动学习词条（打字选中高频新词后会自动出现在这里）")
                        } else {
                            filtered.forEach { item ->
                                LexiconItemRow(
                                    code = item.code,
                                    value = item.word,
                                    tag = "已用 ${item.useCount} 次 · 自动学习",
                                    onEdit = {
                                        editModal = LexiconEditModalState(
                                            tab = LexiconTab.LEARNED,
                                            wordId = item.id,
                                            code = item.code,
                                            value = item.word,
                                            name = ""
                                        )
                                    },
                                    onDelete = {
                                        scope.launch(Dispatchers.IO) { database.userWordDao().deleteById(item.id); container.cloudSyncManager.recordDeletedWord(context, item.code, item.word) }
                                        feedback = "已忘词删除：${item.word}"
                                    }
                                )
                            }
                        }
                    }
                    LexiconTab.KAOMOJI -> {
                        val customSet = customKaomojis.map { it.symbol }.toHashSet()
                        val merged = container.customLexiconStore.mergeKaomojiEntries(container.symbolAssetsIndex.kaomojiEntries)
                            .filter { e ->
                                q.isEmpty() || e.symbol.contains(q, true) || e.name.contains(q, true) ||
                                    e.aliases.any { it.contains(q, true) }
                            }
                            .take(80)
                        if (merged.isEmpty()) {
                            LexiconEmptyMascot("暂无匹配的颜文字")
                        } else {
                            merged.forEach { entry ->
                                val isCustom = entry.symbol in customSet
                                val isBuiltIn = container.symbolAssetsIndex.kaomojiEntries.any { it.symbol == entry.symbol }
                                LexiconItemRow(
                                    code = entry.aliases.take(4).joinToString(", "),
                                    value = entry.symbol,
                                    tag = if (isCustom) "${entry.name} · 已修改" else entry.name,
                                    onEdit = {
                                        editModal = LexiconEditModalState(
                                            tab = LexiconTab.KAOMOJI,
                                            originalSymbol = entry.symbol,
                                            isBuiltIn = isBuiltIn,
                                            code = entry.aliases.joinToString(", "),
                                            value = entry.symbol,
                                            name = entry.name
                                        )
                                    },
                                    onDelete = {
                                        container.customLexiconStore.removeOrHideKaomoji(entry.symbol, isBuiltIn); if (!isBuiltIn) container.cloudSyncManager.recordDeletedSymbol(context, com.padkeyext.data.sync.SyncSymbolCategory.KAOMOJI, entry.symbol)
                                        feedback = if (isBuiltIn) "已隐藏内置颜文字：${entry.symbol}" else "已删除自定义颜文字：${entry.symbol}"
                                    }
                                )
                            }
                        }
                    }
                    LexiconTab.EMOJI -> {
                        val customSet = remember(customEmojis) { customEmojis.map { it.symbol }.toHashSet() }
                        val builtInSet = remember(container.symbolAssetsIndex.emojiEntries) {
                            container.symbolAssetsIndex.emojiEntries.map { it.symbol }.toHashSet()
                        }
                        val merged = remember(customEmojis, hiddenEmojis, container.symbolAssetsIndex.emojiEntries, q) {
                            container.customLexiconStore.mergeEmojiEntries(container.symbolAssetsIndex.emojiEntries)
                                .filter { e ->
                                    q.isEmpty() || e.symbol.contains(q, true) || e.name.contains(q, true) ||
                                        e.aliases.any { it.contains(q, true) }
                                }
                                .take(80)
                        }
                        if (merged.isEmpty()) {
                            LexiconEmptyMascot("暂无匹配的 Emoji（共内置 ${container.symbolAssetsIndex.emojiEntries.size} 个，可在上方新增或导入）")
                        } else {
                            merged.forEach { entry ->
                                val isCustom = entry.symbol in customSet
                                val isBuiltIn = entry.symbol in builtInSet
                                LexiconItemRow(
                                    code = entry.aliases.take(4).joinToString(", "),
                                    value = entry.symbol,
                                    tag = if (isCustom) "${entry.name} · 自定义" else entry.name,
                                    onEdit = {
                                        editModal = LexiconEditModalState(
                                            tab = LexiconTab.EMOJI,
                                            originalSymbol = entry.symbol,
                                            isBuiltIn = isBuiltIn,
                                            code = entry.aliases.joinToString(", "),
                                            value = entry.symbol,
                                            name = entry.name
                                        )
                                    },
                                    onDelete = {
                                        container.customLexiconStore.removeOrHideEmoji(entry.symbol, isBuiltIn); if (!isBuiltIn) container.cloudSyncManager.recordDeletedSymbol(context, com.padkeyext.data.sync.SyncSymbolCategory.EMOJI, entry.symbol)
                                        feedback = if (isBuiltIn) "已隐藏内置 Emoji：${entry.symbol}" else "已删除自定义 Emoji：${entry.symbol}"
                                    }
                                )
                            }
                        }
                    }
                    LexiconTab.SYMBOLS -> {
                        val customSet = remember(customSymbols) { customSymbols.map { it.symbol }.toHashSet() }
                        val builtInAllSet = remember { SymbolRepository.allSymbols.map { it.symbol }.toHashSet() }
                        val builtInPool = remember(q) { container.symbolRepository.searchCuratedSymbols(q, emptyMap(), limit = 80) }
                        val customFiltered = remember(customSymbols, q) {
                            customSymbols.filter { rec ->
                                q.isEmpty() || rec.symbol.contains(q, true) || rec.name.contains(q, true) ||
                                    rec.triggers.any { it.contains(q, true) }
                            }
                        }
                        data class SymRowData(val displayTrigs: String, val fullTrigs: String, val sym: String, val tag: String)
                        val combined = remember(customFiltered, builtInPool, customSet, hiddenSymbols) {
                            (customFiltered.map {
                                val full = it.triggers.joinToString(", ")
                                SymRowData(full, full, it.symbol, "${it.name} · 自定义")
                            } + builtInPool.filter { it.symbol !in customSet && it.symbol !in hiddenSymbols }.map {
                                SymRowData(
                                    displayTrigs = it.aliases.take(4).joinToString(", "),
                                    fullTrigs = it.aliases.joinToString(", "),
                                    sym = it.symbol,
                                    tag = it.name
                                )
                            }).take(80)
                        }

                        if (combined.isEmpty()) {
                            LexiconEmptyMascot("暂无匹配的符号")
                        } else {
                            combined.forEach { row ->
                                val isBuiltIn = row.sym in builtInAllSet
                                LexiconItemRow(
                                    code = row.displayTrigs,
                                    value = row.sym,
                                    tag = row.tag,
                                    onEdit = {
                                        editModal = LexiconEditModalState(
                                            tab = LexiconTab.SYMBOLS,
                                            originalSymbol = row.sym,
                                            isBuiltIn = isBuiltIn,
                                            code = row.fullTrigs,
                                            value = row.sym,
                                            name = row.tag.substringBefore(" ·")
                                        )
                                    },
                                    onDelete = {
                                        container.customLexiconStore.removeOrHideSymbol(row.sym, isBuiltIn); if (!isBuiltIn) container.cloudSyncManager.recordDeletedSymbol(context, com.padkeyext.data.sync.SyncSymbolCategory.SYMBOL, row.sym)
                                        feedback = "已移除符号：${row.sym}"
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val activeModal = editModal
    if (activeModal != null) {
        AlertDialog(
            onDismissRequest = { editModal = null },
            title = {
                Text(
                    when (activeModal.tab) {
                        LexiconTab.WORDS -> "编辑自定义词条"
                        LexiconTab.LEARNED -> "编辑并升为常驻词条"
                        LexiconTab.KAOMOJI -> "编辑颜文字 / 字符画"
                        LexiconTab.EMOJI -> "编辑 Emoji 触发词"
                        LexiconTab.SYMBOLS -> "编辑直出符号"
                    }
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = activeModal.code,
                        onValueChange = { editModal = activeModal.copy(code = it) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = {
                            Text(
                                when (activeModal.tab) {
                                    LexiconTab.WORDS, LexiconTab.LEARNED -> "编码（如 ck）"
                                    LexiconTab.KAOMOJI, LexiconTab.EMOJI -> "触发拼音（逗号分隔）"
                                    LexiconTab.SYMBOLS -> "直出编码（逗号分隔）"
                                }
                            )
                        }
                    )
                    OutlinedTextField(
                        value = activeModal.value,
                        onValueChange = { editModal = activeModal.copy(value = it) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = false,
                        minLines = 2,
                        maxLines = 8,
                        label = {
                            Text(
                                when (activeModal.tab) {
                                    LexiconTab.WORDS, LexiconTab.LEARNED -> "词条 / 多行常用语"
                                    LexiconTab.KAOMOJI -> "颜文字 / 多行字符画本体"
                                    LexiconTab.EMOJI -> "Emoji 本体"
                                    LexiconTab.SYMBOLS -> "符号本体"
                                }
                            )
                        }
                    )
                    if (activeModal.tab != LexiconTab.WORDS && activeModal.tab != LexiconTab.LEARNED) {
                        OutlinedTextField(
                            value = activeModal.name,
                            onValueChange = { editModal = activeModal.copy(name = it) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("备注 / 自定义名称") }
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val rawCode = activeModal.code.trim()
                        val rawVal = activeModal.value.trimEnd()
                        if (rawCode.isEmpty() || rawVal.isBlank()) {
                            Toast.makeText(context, "编码与内容不能为空", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        when (activeModal.tab) {
                            LexiconTab.WORDS, LexiconTab.LEARNED -> {
                                val cleanCode = rawCode.lowercase().replace(" ", "")
                                val oldId = activeModal.wordId
                                scope.launch(Dispatchers.IO) {
                                    if (oldId != null) {
                                        database.userWordDao().deleteById(oldId)
                                    }
                                    database.userWordDao().upsert(
                                        UserWordEntity(code = cleanCode, word = rawVal, weight = 80_000, lastUsedAt = System.currentTimeMillis(), isCustom = true)
                                    )
                                    withContext(Dispatchers.Main) {
                                        feedback = "已保存词条：$cleanCode → ${rawVal.lineSequence().firstOrNull().orEmpty()}"
                                    }
                                }
                            }
                            LexiconTab.KAOMOJI -> {
                                val trigs = rawCode.split(',', '，', ';', '；').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
                                if (activeModal.originalSymbol != null && activeModal.originalSymbol != rawVal) {
                                    container.customLexiconStore.removeOrHideKaomoji(activeModal.originalSymbol, activeModal.isBuiltIn); if (!activeModal.isBuiltIn) container.cloudSyncManager.recordDeletedSymbol(context, com.padkeyext.data.sync.SyncSymbolCategory.KAOMOJI, activeModal.originalSymbol)
                                }
                                container.customLexiconStore.upsertCustomKaomoji(
                                    CustomSymbolRecord(rawVal, activeModal.name.trim().ifEmpty { rawVal.lineSequence().firstOrNull().orEmpty() }, trigs)
                                )
                                feedback = "已保存颜文字：${trigs.joinToString(",")}"
                            }
                            LexiconTab.EMOJI -> {
                                val trigs = rawCode.split(',', '，', ';', '；').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
                                if (activeModal.originalSymbol != null && activeModal.originalSymbol != rawVal) {
                                    container.customLexiconStore.removeOrHideEmoji(activeModal.originalSymbol, activeModal.isBuiltIn); if (!activeModal.isBuiltIn) container.cloudSyncManager.recordDeletedSymbol(context, com.padkeyext.data.sync.SyncSymbolCategory.EMOJI, activeModal.originalSymbol)
                                }
                                container.customLexiconStore.upsertCustomEmoji(
                                    CustomSymbolRecord(rawVal, activeModal.name.trim().ifEmpty { rawVal }, trigs)
                                )
                                feedback = "已保存 Emoji：${trigs.joinToString(",")} → $rawVal"
                            }
                            LexiconTab.SYMBOLS -> {
                                val trigs = rawCode.split(',', '，', ';', '；').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
                                if (activeModal.originalSymbol != null && activeModal.originalSymbol != rawVal) {
                                    container.customLexiconStore.removeOrHideSymbol(activeModal.originalSymbol, activeModal.isBuiltIn); if (!activeModal.isBuiltIn) container.cloudSyncManager.recordDeletedSymbol(context, com.padkeyext.data.sync.SyncSymbolCategory.SYMBOL, activeModal.originalSymbol)
                                }
                                container.customLexiconStore.upsertCustomSymbol(
                                    CustomSymbolRecord(rawVal, activeModal.name.trim().ifEmpty { rawVal }, trigs)
                                )
                                feedback = "已保存直出符号：${trigs.joinToString(",")} → $rawVal"
                            }
                        }
                        editModal = null
                    }
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { editModal = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun LexiconItemRow(
    code: String,
    value: String,
    tag: String,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Line 1: Left content+tag group fills 100% of remaining width so Edit/Delete stay flush right
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = value,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (tag.isNotBlank()) {
                        Text(
                            text = tag,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Text(
                    text = "改",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f))
                        .clickable(onClick = onEdit)
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                )
                Text(
                    text = "删",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.error.copy(alpha = 0.10f))
                        .clickable(onClick = onDelete)
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
            // Line 2: Full-width trigger code pill (wraps cleanly on narrow screens)
            Text(
                text = code.ifEmpty { "-" },
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f))
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            )
        }
    }
}

@Composable
private fun LexiconEmptyMascot(message: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Image(
            painter = painterResource(R.drawable.chisa_mascot_sleep),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(12.dp))
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
