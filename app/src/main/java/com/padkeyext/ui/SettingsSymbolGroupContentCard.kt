package com.padkeyext.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.padkeyext.AppContainer
import com.padkeyext.data.symbol.CustomSymbolRecord
import com.padkeyext.data.symbol.CustomVGroupItem
import com.padkeyext.data.symbol.CustomVGroupRecord
import com.padkeyext.data.symbol.SymbolGroupKey
import com.padkeyext.data.symbol.SymbolRepository

private data class UnifiedEntryRow(
    val body: String,
    val name: String,
    val triggers: List<String>,
    val subGroup: String,
    val isBuiltIn: Boolean
)

private data class UnifiedEditDialogState(
    val groupKey: String,
    val originalBody: String,
    val isBuiltIn: Boolean,
    val body: String,
    val name: String,
    val triggersRaw: String,
    val subGroup: String
)

private val BUILTIN_KAOMOJI_SUBGROUP_SUGGESTIONS = listOf("开心", "卖萌", "委屈", "无语", "动作")
private val BUILTIN_EMOJI_SUBGROUP_SUGGESTIONS = listOf("笑脸", "人物", "动物", "美食", "旅行", "活动", "物品", "符号")

/**
 * Unified content editor for BOTH built-in V-mode symbol groups (`vy` 颜文字, `vb` Emoji, `vf` 直出符号)
 * and user-created custom V-mode groups (`v<prefix>`).
 *
 * Every entry shares the exact same 4-field schema:
 * 1) 本体 (body)  2) 名称 (name)  3) 触发词 (triggers)  4) 二级分组（可选, subGroup）
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsSymbolGroupContentCard(
    selectedGroupKey: String,
    onSelectGroupKey: (String) -> Unit,
    onRequestCreateGroup: () -> Unit,
    onGroupDeleted: (String) -> Unit
) {
    val context = LocalContext.current
    val container = remember { AppContainer.current }
    val customKaomojis by container.customLexiconStore.customKaomojis.collectAsState()
    val hiddenKaomojis by container.customLexiconStore.hiddenKaomojis.collectAsState()
    val customEmojis by container.customLexiconStore.customEmojis.collectAsState()
    val hiddenEmojis by container.customLexiconStore.hiddenEmojis.collectAsState()
    val customSymbols by container.customLexiconStore.customSymbols.collectAsState()
    val hiddenSymbols by container.customLexiconStore.hiddenSymbols.collectAsState()
    val customGroups by container.customLexiconStore.customVGroups.collectAsState()

    val kaomojiKey = SymbolGroupKey.builtIn(SymbolRepository.CAT_KAOMOJI)
    val emojiKey = SymbolGroupKey.builtIn(SymbolRepository.CAT_EMOJI)
    val mathKey = SymbolGroupKey.builtIn(SymbolRepository.CAT_MATH)

    val activeCustomGroup = remember(selectedGroupKey, customGroups) {
        val prefix = SymbolGroupKey.customPrefixOf(selectedGroupKey) ?: return@remember null
        customGroups.firstOrNull { it.prefix == prefix }
    }
    val effectiveGroupKey = when {
        selectedGroupKey == kaomojiKey || selectedGroupKey == emojiKey || selectedGroupKey == mathKey -> selectedGroupKey
        activeCustomGroup != null -> selectedGroupKey
        else -> kaomojiKey
    }

    var searchQuery by remember { mutableStateOf("") }
    var activeSubFilter by remember(effectiveGroupKey) { mutableStateOf("全部") }
    var bodyInput by remember { mutableStateOf("") }
    var nameInput by remember { mutableStateOf("") }
    var triggersInput by remember { mutableStateOf("") }
    var subGroupInput by remember { mutableStateOf("") }
    var showBulkBox by remember { mutableStateOf(false) }
    var bulkText by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf("") }
    var editDialog by remember { mutableStateOf<UnifiedEditDialogState?>(null) }
    var showEditGroupDialog by remember { mutableStateOf(false) }
    var showDeleteGroupConfirm by remember { mutableStateOf(false) }

    val allRows: List<UnifiedEntryRow> = remember(
        effectiveGroupKey,
        customKaomojis,
        hiddenKaomojis,
        customEmojis,
        hiddenEmojis,
        customSymbols,
        hiddenSymbols,
        activeCustomGroup
    ) {
        when (effectiveGroupKey) {
            kaomojiKey -> {
                val builtInSet = container.symbolAssetsIndex.kaomojiEntries.map { it.symbol }.toHashSet()
                container.customLexiconStore.mergeKaomojiEntries(container.symbolAssetsIndex.kaomojiEntries).map { e ->
                    UnifiedEntryRow(
                        body = e.symbol,
                        name = e.name.takeUnless { it == e.symbol }.orEmpty(),
                        triggers = e.aliases,
                        subGroup = e.subGroup,
                        isBuiltIn = e.symbol in builtInSet
                    )
                }
            }
            emojiKey -> {
                val builtInSet = container.symbolAssetsIndex.emojiEntries.map { it.symbol }.toHashSet()
                container.customLexiconStore.mergeEmojiEntries(container.symbolAssetsIndex.emojiEntries).map { e ->
                    UnifiedEntryRow(
                        body = e.symbol,
                        name = e.name.takeUnless { it == e.symbol }.orEmpty(),
                        triggers = e.aliases,
                        subGroup = e.subGroup,
                        isBuiltIn = e.symbol in builtInSet
                    )
                }
            }
            mathKey -> {
                val builtInPool = SymbolRepository.allSymbols.filter { it.category == SymbolRepository.CAT_MATH }
                val builtInSet = builtInPool.map { it.symbol }.toHashSet()
                container.customLexiconStore.mergeCuratedSymbols(builtInPool).map { e ->
                    UnifiedEntryRow(
                        body = e.symbol,
                        name = e.name.takeUnless { it == e.symbol }.orEmpty(),
                        triggers = e.aliases,
                        subGroup = e.subGroup,
                        isBuiltIn = e.symbol in builtInSet
                    )
                }
            }
            else -> activeCustomGroup?.items.orEmpty().map { item ->
                UnifiedEntryRow(
                    body = item.content,
                    name = item.label,
                    triggers = item.effectiveTriggers(),
                    subGroup = item.subGroup,
                    isBuiltIn = false
                )
            }
        }
    }

    val existingSubGroups = remember(allRows) {
        allRows.map { it.subGroup.trim() }.filter { it.isNotEmpty() }.distinct()
    }
    val subGroupQuickSuggestions = remember(effectiveGroupKey, existingSubGroups) {
        val base = when (effectiveGroupKey) {
            kaomojiKey -> BUILTIN_KAOMOJI_SUBGROUP_SUGGESTIONS
            emojiKey -> BUILTIN_EMOJI_SUBGROUP_SUGGESTIONS
            else -> emptyList()
        }
        (base + existingSubGroups).distinct()
    }
    val filteredRows = remember(allRows, searchQuery, activeSubFilter) {
        val q = searchQuery.trim().lowercase()
        allRows.filter { row ->
            val subOk = activeSubFilter == "全部" || row.subGroup.trim() == activeSubFilter
            val queryOk = q.isEmpty() ||
                row.body.lowercase().contains(q) ||
                row.name.lowercase().contains(q) ||
                row.subGroup.lowercase().contains(q) ||
                row.triggers.any { it.contains(q) }
            subOk && queryOk
        }
    }

    fun groupTitle(): String = when (effectiveGroupKey) {
        kaomojiKey -> "颜文字"
        emojiKey -> "Emoji 表情"
        mathKey -> "直出符号"
        else -> activeCustomGroup?.title ?: "自定义分组"
    }

    fun groupVPrefix(): String = when (effectiveGroupKey) {
        kaomojiKey -> "vy"
        emojiKey -> "vb"
        mathKey -> "vf"
        else -> activeCustomGroup?.let { "v${it.prefix}" } ?: "v"
    }

    fun buildExportContent(): String = when (effectiveGroupKey) {
        kaomojiKey -> container.customLexiconStore.formatSymbolsTsv(
            allRows.map { CustomSymbolRecord(it.body, it.name.ifEmpty { it.body }, it.triggers, it.subGroup) },
            "# ChisaKey 颜文字 (vy) — 触发词(逗号分隔)<Tab>本体<Tab>名称<Tab>二级分组(可选)"
        )
        emojiKey -> container.customLexiconStore.formatSymbolsTsv(
            (if (customEmojis.isNotEmpty()) customEmojis else allRows.take(80).map {
                CustomSymbolRecord(it.body, it.name.ifEmpty { it.body }, it.triggers, it.subGroup)
            }),
            "# ChisaKey Emoji (vb) — 触发词(逗号分隔)<Tab>本体<Tab>名称<Tab>二级分组(可选)"
        )
        mathKey -> container.customLexiconStore.formatSymbolsTsv(
            allRows.take(80).map { CustomSymbolRecord(it.body, it.name.ifEmpty { it.body }, it.triggers, it.subGroup) },
            "# ChisaKey 直出符号 (vf) — 触发词(逗号分隔)<Tab>本体<Tab>名称<Tab>二级分组(可选)"
        )
        else -> activeCustomGroup?.let { container.customLexiconStore.exportVGroupItemsTsv(it.prefix) }.orEmpty()
    }

    fun currentTemplate(): String = when (effectiveGroupKey) {
        kaomojiKey -> "# 触发词(逗号分隔)<Tab>本体<Tab>名称<Tab>二级分组(可选)\nkaixin,kx\t(ﾟ∀。)\t开心\t开心\ncl,ciallo\t(<ゝω・) ☆\tCiallo\t卖萌"
        emojiKey -> "# 触发词(逗号分隔)<Tab>本体<Tab>名称<Tab>二级分组(可选)\nliuhan,ganga\t😅\t流汗黄豆\t笑脸\nchigua,cg\t🍉\t吃瓜\t美食"
        mathKey -> "# 触发词(逗号分隔)<Tab>本体<Tab>名称<Tab>二级分组(可选)\nohm,oumu\tΩ\t欧姆\t物理\ndelta,sj\tΔ\t增量\t数学"
        else -> "# 触发词(逗号分隔)<Tab>本体<Tab>名称<Tab>二级分组(可选)\nyx,mail\tname@example.com\t工作邮箱\t联系方式\ndz\t上海市徐汇区xx路xx号\t收货地址\t常用"
    }

    fun applyImportRaw(raw: String) {
        val count = when (effectiveGroupKey) {
            kaomojiKey -> container.customLexiconStore.importCustomKaomojis(raw)
            emojiKey -> container.customLexiconStore.importCustomEmojis(raw)
            mathKey -> container.customLexiconStore.importCustomSymbols(raw)
            else -> activeCustomGroup?.let { container.customLexiconStore.importVGroupItems(it.prefix, raw) } ?: 0
        }
        feedback = if (count > 0) "已导入 $count 条到「${groupTitle()}」" else "未解析到有效条目，请检查格式"
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        }.onSuccess { text ->
            applyImportRaw(text)
        }.onFailure {
            feedback = "读取导入文件失败：${it.message}"
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val content = buildExportContent()
            context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(content) }
        }.onSuccess {
            feedback = "已导出「${groupTitle()}」"
        }.onFailure {
            feedback = "导出失败：${it.message}"
        }
    }

    fun parseTriggers(raw: String): List<String> = raw
        .split(',', '，', ';', '；', ' ')
        .map { it.trim().lowercase() }
        .filter { it.isNotEmpty() }
        .distinct()

    fun saveEntry(
        groupKey: String,
        body: String,
        name: String,
        triggersRaw: String,
        subGroup: String,
        originalBody: String? = null
    ): Boolean {
        val cleanBody = if (body.contains('\n')) body.trimEnd() else body.trim()
        val trigs = parseTriggers(triggersRaw)
        if (cleanBody.isBlank()) {
            feedback = "请填写本体内容"
            return false
        }
        when (groupKey) {
            kaomojiKey -> {
                if (trigs.isEmpty()) {
                    feedback = "内置颜文字需要至少一个触发词（逗号分隔）"
                    return false
                }
                if (originalBody != null && originalBody != cleanBody) {
                    val origBuiltIn = container.symbolAssetsIndex.kaomojiEntries.any { it.symbol == originalBody }
                    container.customLexiconStore.removeOrHideKaomoji(originalBody, origBuiltIn); if (!origBuiltIn) container.cloudSyncManager.recordDeletedSymbol(context, com.padkeyext.data.sync.SyncSymbolCategory.KAOMOJI, originalBody)
                }
                container.customLexiconStore.upsertCustomKaomoji(
                    CustomSymbolRecord(cleanBody, name.trim().ifEmpty { cleanBody.lineSequence().firstOrNull().orEmpty() }, trigs, subGroup.trim())
                )
            }
            emojiKey -> {
                if (trigs.isEmpty()) {
                    feedback = "Emoji 需要至少一个触发词（逗号分隔）"
                    return false
                }
                if (originalBody != null && originalBody != cleanBody) {
                    val origBuiltIn = container.symbolAssetsIndex.emojiEntries.any { it.symbol == originalBody }
                    container.customLexiconStore.removeOrHideEmoji(originalBody, origBuiltIn); if (!origBuiltIn) container.cloudSyncManager.recordDeletedSymbol(context, com.padkeyext.data.sync.SyncSymbolCategory.EMOJI, originalBody)
                }
                container.customLexiconStore.upsertCustomEmoji(
                    CustomSymbolRecord(cleanBody, name.trim().ifEmpty { cleanBody }, trigs, subGroup.trim())
                )
            }
            mathKey -> {
                if (trigs.isEmpty()) {
                    feedback = "直出符号需要至少一个触发词（逗号分隔）"
                    return false
                }
                if (originalBody != null && originalBody != cleanBody) {
                    val origBuiltIn = SymbolRepository.allSymbols.any { it.symbol == originalBody }
                    container.customLexiconStore.removeOrHideSymbol(originalBody, origBuiltIn); if (!origBuiltIn) container.cloudSyncManager.recordDeletedSymbol(context, com.padkeyext.data.sync.SyncSymbolCategory.SYMBOL, originalBody)
                }
                container.customLexiconStore.upsertCustomSymbol(
                    CustomSymbolRecord(cleanBody, name.trim().ifEmpty { cleanBody }, trigs, subGroup.trim())
                )
            }
            else -> {
                val prefix = SymbolGroupKey.customPrefixOf(groupKey) ?: return false
                container.customLexiconStore.addVGroupItem(
                    rawPrefix = prefix,
                    item = CustomVGroupItem(
                        content = cleanBody,
                        label = name.trim(),
                        key = trigs.firstOrNull().orEmpty(),
                        triggers = trigs,
                        subGroup = subGroup.trim()
                    ),
                    replaceOriginalContent = originalBody
                )
            }
        }
        return true
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "分组内容与 V 模式管理",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "内置与自定义分组共用同一套结构：本体 · 名称 · 触发词 · 二级分组（可选）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Unified group switcher chips
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = effectiveGroupKey == kaomojiKey,
                    onClick = { onSelectGroupKey(kaomojiKey) },
                    label = { Text("颜文字 · vy") }
                )
                FilterChip(
                    selected = effectiveGroupKey == emojiKey,
                    onClick = { onSelectGroupKey(emojiKey) },
                    label = { Text("Emoji · vb") }
                )
                FilterChip(
                    selected = effectiveGroupKey == mathKey,
                    onClick = { onSelectGroupKey(mathKey) },
                    label = { Text("直出符号 · vf") }
                )
                customGroups.forEach { g ->
                    val key = SymbolGroupKey.custom(g.prefix)
                    FilterChip(
                        selected = effectiveGroupKey == key,
                        onClick = { onSelectGroupKey(key) },
                        label = { Text("${g.title} · v${g.prefix} (${g.items.size})") }
                    )
                }
                OutlinedButton(onClick = onRequestCreateGroup) {
                    Text("+ 新建分组")
                }
            }

            HorizontalDivider(thickness = 0.5.dp)

            // Active group metadata bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = groupTitle(),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            text = groupVPrefix(),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = "共 ${allRows.size} 条",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (activeCustomGroup != null) {
                    Row {
                        TextButton(onClick = { showEditGroupDialog = true }) { Text("编辑分组") }
                        TextButton(onClick = { showDeleteGroupConfirm = true }) {
                            Text("删除", color = MaterialTheme.colorScheme.error)
                        }
                    }
                } else {
                    val hasChanges = when (effectiveGroupKey) {
                        kaomojiKey -> customKaomojis.isNotEmpty() || hiddenKaomojis.isNotEmpty()
                        emojiKey -> customEmojis.isNotEmpty() || hiddenEmojis.isNotEmpty()
                        mathKey -> customSymbols.isNotEmpty() || hiddenSymbols.isNotEmpty()
                        else -> false
                    }
                    if (hasChanges) {
                        TextButton(onClick = {
                            when (effectiveGroupKey) {
                                kaomojiKey -> container.customLexiconStore.resetKaomojiDefaults()
                                emojiKey -> container.customLexiconStore.resetEmojiDefaults()
                                mathKey -> container.customLexiconStore.resetSymbolDefaults()
                            }
                            feedback = "已恢复「${groupTitle()}」默认词库"
                        }) {
                            Text("恢复默认")
                        }
                    }
                }
            }

            // 4-field Add form: 本体 / 名称 / 触发词 / 二级分组（可选）
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "新增条目到「${groupTitle()}」",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    OutlinedTextField(
                        value = bodyInput,
                        onValueChange = { bodyInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = false,
                        minLines = 1,
                        maxLines = 6,
                        label = { Text("本体（符号 / 颜文字 / 多行字符画 / 常用语）") }
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = nameInput,
                            onValueChange = { nameInput = it },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            label = { Text("名称（如 开心 / 邮箱）") }
                        )
                        OutlinedTextField(
                            value = subGroupInput,
                            onValueChange = { subGroupInput = it },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            label = { Text("二级分组（可选）") }
                        )
                    }
                    if (subGroupQuickSuggestions.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            subGroupQuickSuggestions.forEach { sg ->
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (subGroupInput == sg) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                                    },
                                    modifier = Modifier.clickable { subGroupInput = if (subGroupInput == sg) "" else sg }
                                ) {
                                    Text(
                                        text = sg,
                                        fontSize = 11.sp,
                                        color = if (subGroupInput == sg) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = triggersInput,
                            onValueChange = { triggersInput = it },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            label = {
                                Text(
                                    if (activeCustomGroup != null) "触发词（逗号分隔，如 yx, mail）"
                                    else "触发词（逗号分隔，如 kaixin, kx）"
                                )
                            }
                        )
                        Button(
                            onClick = {
                                if (saveEntry(effectiveGroupKey, bodyInput, nameInput, triggersInput, subGroupInput)) {
                                    val savedBody = bodyInput.trim()
                                    bodyInput = ""
                                    nameInput = ""
                                    triggersInput = ""
                                    subGroupInput = ""
                                    feedback = "已保存到「${groupTitle()}」：${savedBody.lineSequence().firstOrNull().orEmpty()}"
                                }
                            }
                        ) {
                            Text("添加")
                        }
                    }
                }
            }

            // Import / Export / Bulk paste / Template bar
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(onClick = { importLauncher.launch(arrayOf("text/*", "application/json", "*/*")) }) {
                    Text("导入文件")
                }
                OutlinedButton(onClick = {
                    val safeName = "chisakey_${groupVPrefix()}.tsv"
                    exportLauncher.launch(safeName)
                }) {
                    Text("导出 TSV")
                }
                OutlinedButton(onClick = { showBulkBox = !showBulkBox }) {
                    Text(if (showBulkBox) "收起批量粘贴" else "批量粘贴")
                }
                TextButton(onClick = {
                    val cm = context.getSystemService(ClipboardManager::class.java)
                    cm?.setPrimaryClip(ClipData.newPlainText("ChisaKey Template", currentTemplate()))
                    Toast.makeText(context, "已复制 4 列导入模板", Toast.LENGTH_SHORT).show()
                }) {
                    Text("复制模板")
                }
            }

            if (showBulkBox) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "每行格式：触发词(逗号分隔)<Tab>本体<Tab>名称<Tab>二级分组(可选)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = bulkText,
                        onValueChange = { bulkText = it },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3,
                        maxLines = 8,
                        label = { Text("粘贴 TSV 或 JSON 内容") }
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            applyImportRaw(bulkText)
                            bulkText = ""
                        }) { Text("导入以上内容") }
                        TextButton(onClick = { showBulkBox = false }) { Text("取消") }
                    }
                }
            }

            if (feedback.isNotEmpty()) {
                Text(
                    text = feedback,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            // Search + Subgroup filter row
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("搜索「${groupTitle()}」（本体 / 名称 / 触发词 / 二级分组）") }
            )

            if (existingSubGroups.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    (listOf("全部") + existingSubGroups).forEach { sg ->
                        FilterChip(
                            selected = activeSubFilter == sg,
                            onClick = { activeSubFilter = sg },
                            label = { Text(sg) }
                        )
                    }
                }
            }

            // Entries list (capped at 60 rows for smooth scrolling, with count notice)
            val displayRows = filteredRows.take(60)
            if (displayRows.isEmpty()) {
                Text(
                    text = if (allRows.isEmpty()) "当前分组暂无条目，请在上方添加。" else "没有匹配的条目",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    displayRows.forEach { row ->
                        Surface(
                            shape = RoundedCornerShape(9.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 10.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = row.body,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 3,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (row.name.isNotEmpty() && row.name != row.body) {
                                            Text(
                                                text = row.name,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        verticalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        if (row.subGroup.isNotEmpty()) {
                                            Surface(
                                                shape = RoundedCornerShape(5.dp),
                                                color = MaterialTheme.colorScheme.secondaryContainer
                                            ) {
                                                Text(
                                                    text = row.subGroup,
                                                    fontSize = 10.5.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                        if (row.triggers.isNotEmpty()) {
                                            Surface(
                                                shape = RoundedCornerShape(5.dp),
                                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                                            ) {
                                                Text(
                                                    text = row.triggers.joinToString(", "),
                                                    fontSize = 10.5.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    TextButton(onClick = {
                                        editDialog = UnifiedEditDialogState(
                                            groupKey = effectiveGroupKey,
                                            originalBody = row.body,
                                            isBuiltIn = row.isBuiltIn,
                                            body = row.body,
                                            name = row.name,
                                            triggersRaw = row.triggers.joinToString(", "),
                                            subGroup = row.subGroup
                                        )
                                    }) { Text("改") }
                                    TextButton(onClick = {
                                        when (effectiveGroupKey) {
                                            kaomojiKey -> { container.customLexiconStore.removeOrHideKaomoji(row.body, row.isBuiltIn); if (!row.isBuiltIn) container.cloudSyncManager.recordDeletedSymbol(context, com.padkeyext.data.sync.SyncSymbolCategory.KAOMOJI, row.body) }
                                            emojiKey -> { container.customLexiconStore.removeOrHideEmoji(row.body, row.isBuiltIn); if (!row.isBuiltIn) container.cloudSyncManager.recordDeletedSymbol(context, com.padkeyext.data.sync.SyncSymbolCategory.EMOJI, row.body) }
                                            mathKey -> { container.customLexiconStore.removeOrHideSymbol(row.body, row.isBuiltIn); if (!row.isBuiltIn) container.cloudSyncManager.recordDeletedSymbol(context, com.padkeyext.data.sync.SyncSymbolCategory.SYMBOL, row.body) }
                                            else -> activeCustomGroup?.let {
                                                container.customLexiconStore.removeVGroupItem(it.prefix, row.body)
                                            }
                                        }
                                        feedback = "已移除「${row.body.lineSequence().firstOrNull().orEmpty().take(12)}」"
                                    }) { Text("删", color = MaterialTheme.colorScheme.error) }
                                }
                            }
                        }
                    }
                    if (filteredRows.size > displayRows.size) {
                        Text(
                            text = "仅显示前 ${displayRows.size} / ${filteredRows.size} 条，可通过搜索或二级分组筛选",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    // In-place 4-field edit dialog
    editDialog?.let { dlg ->
        AlertDialog(
            onDismissRequest = { editDialog = null },
            title = { Text("编辑「${groupTitle()}」条目") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = dlg.body,
                        onValueChange = { editDialog = dlg.copy(body = it) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2,
                        maxLines = 8,
                        label = { Text("本体") }
                    )
                    OutlinedTextField(
                        value = dlg.name,
                        onValueChange = { editDialog = dlg.copy(name = it) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("名称") }
                    )
                    OutlinedTextField(
                        value = dlg.triggersRaw,
                        onValueChange = { editDialog = dlg.copy(triggersRaw = it) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("触发词（逗号分隔）") }
                    )
                    OutlinedTextField(
                        value = dlg.subGroup,
                        onValueChange = { editDialog = dlg.copy(subGroup = it) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("二级分组（可选）") }
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (saveEntry(dlg.groupKey, dlg.body, dlg.name, dlg.triggersRaw, dlg.subGroup, dlg.originalBody)) {
                        feedback = "已更新「${dlg.body.lineSequence().firstOrNull().orEmpty().take(12)}」"
                        editDialog = null
                    }
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { editDialog = null }) { Text("取消") }
            }
        )
    }

    // Edit custom group metadata dialog
    if (showEditGroupDialog && activeCustomGroup != null) {
        var titleEdit by remember(activeCustomGroup.prefix) { mutableStateOf(activeCustomGroup.title) }
        var allowSuggestEdit by remember(activeCustomGroup.prefix) { mutableStateOf(activeCustomGroup.allowDirectSuggest) }
        AlertDialog(
            onDismissRequest = { showEditGroupDialog = false },
            title = { Text("编辑分组 v${activeCustomGroup.prefix}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = titleEdit,
                        onValueChange = { titleEdit = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("分组名称（面板左侧显示）") }
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("允许候选栏拼音直出", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = allowSuggestEdit, onCheckedChange = { allowSuggestEdit = it })
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    container.customLexiconStore.upsertVGroup(activeCustomGroup.prefix, titleEdit, allowSuggestEdit)
                    feedback = "已更新分组 v${activeCustomGroup.prefix}"
                    showEditGroupDialog = false
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showEditGroupDialog = false }) { Text("取消") }
            }
        )
    }

    // Delete custom group confirmation dialog
    if (showDeleteGroupConfirm && activeCustomGroup != null) {
        AlertDialog(
            onDismissRequest = { showDeleteGroupConfirm = false },
            title = { Text("删除分组「${activeCustomGroup.title}」？") },
            text = { Text("将同时删除 v${activeCustomGroup.prefix} 下的 ${activeCustomGroup.items.size} 条内容，且无法撤销。") },
            confirmButton = {
                Button(onClick = {
                    val deletedPrefix = activeCustomGroup.prefix
                    container.customLexiconStore.deleteVGroup(deletedPrefix); container.cloudSyncManager.recordDeletedSymbol(context, com.padkeyext.data.sync.SyncSymbolCategory.VGROUP, deletedPrefix)
                    showDeleteGroupConfirm = false
                    feedback = "已删除分组 v$deletedPrefix"
                    onGroupDeleted(SymbolGroupKey.custom(deletedPrefix))
                }) { Text("确认删除") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteGroupConfirm = false }) { Text("取消") }
            }
        )
    }
}
