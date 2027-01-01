package com.padkeyext.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.padkeyext.R
import com.padkeyext.data.db.AppDatabase
import com.padkeyext.data.db.UserWordEntity
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.BackupExportSelection
import com.padkeyext.data.prefs.ChisaBackupManager
import com.padkeyext.data.prefs.CrashGuard
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.symbol.CustomLexiconStore
import com.padkeyext.data.symbol.CustomWordRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsHomeDashboard(
    settings: PadKeySettings,
    imeStatus: ImeStatus,
    imeRunning: Boolean,
    canOverlay: Boolean,
    selectedHotspot: KeyboardHotspot?,
    onSelectHotspot: (KeyboardHotspot?) -> Unit,
    onJumpToPage: (String) -> Unit,
    onJumpToSection: (String, String?) -> Unit = { page, _ -> onJumpToPage(page) }
) {
    val context = LocalContext.current
    var searchQuery by remember { mutableStateOf("") }
    var showSandbox by remember { mutableStateOf(false) }
    var sandboxText by remember { mutableStateOf("") }

    if (!imeStatus.isDefault && !imeRunning) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("快速启用 ChisaKey", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        context.startActivity(
                            Intent(Settings.ACTION_INPUT_METHOD_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                        )
                    }) { Text("1. 开启输入法") }
                    Button(onClick = {
                        val imm = context.getSystemService(InputMethodManager::class.java)
                        imm?.showInputMethodPicker()
                    }) { Text("2. 设为默认") }
                    if (!canOverlay && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        OutlinedButton(onClick = {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                            )
                        }) { Text("平板浮窗授权") }
                    }
                }
            }
        }
    }

    // 1. 30-second interactive onboarding playground (auto-expanded for first-time users, always replayable!)
    OnboardingPlaygroundCard(settings = settings, onJumpToPage = onJumpToPage)

    // 2. Quick Search Bar (Fuzzy + Pinyin + Synonyms + "你可能想找")
    OutlinedTextField(
        value = searchQuery,
        onValueChange = { searchQuery = it },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        placeholder = { Text("搜索设置（支持拼音/模糊）：震动、横竖屏、Moonlight、符号联想...") }
    )
    val q = searchQuery.trim()
    val hits = remember(q) { searchSettingsIndex(q) }
    if (q.isEmpty() || hits.size < 2) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "你可能想找",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SETTINGS_SUGGESTED_QUERIES.forEach { tag ->
                    FilterChip(
                        selected = q.equals(tag, ignoreCase = true),
                        onClick = { searchQuery = tag },
                        label = { Text(tag) }
                    )
                }
            }
        }
    }
    if (q.isNotEmpty()) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
        ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (hits.isEmpty()) {
                    Text(
                        text = "没找到完全匹配项，试试点上方「你可能想找」标签或换个关键词",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    hits.take(8).forEach { entry ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    searchQuery = ""
                                    if (entry.hotspot != null) {
                                        onSelectHotspot(entry.hotspot)
                                    } else {
                                        onJumpToSection(entry.targetPage, entry.sectionKey)
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = entry.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f)
                                )
                                Text("前往 →", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        }
    }

    // 3. Visual Click-to-Edit Keyboard Schematic ("点哪改哪")
    InteractiveKeyboardSettingsMap(
        settings = settings,
        selectedHotspot = selectedHotspot,
        onSelectHotspot = onSelectHotspot,
        onJumpToPage = onJumpToPage
    )

    // 4. Clean Category Cards
    val categories = listOf(
        SettingsNav.PINYIN,
        SettingsNav.LAYOUT,
        SettingsNav.GESTURES,
        SettingsNav.SYMBOLS,
        SettingsNav.APPEARANCE,
        SettingsNav.HARDWARE,
        SettingsNav.CLIPBOARD,
        SettingsNav.LEXICON
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        categories.forEach { cat ->
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onJumpToPage(cat.id) },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Image(
                            painter = painterResource(cat.mascotRes),
                            contentDescription = cat.label,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(9.dp))
                        )
                        Column {
                            Text(cat.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(cat.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    // 5. Lightweight on-demand Sandbox Test Box (mounted only when tapped to keep phone Home ultra-snappy!)
    if (!showSandbox) {
        OutlinedButton(
            onClick = { showSandbox = true },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("打开试打验证输入框")
        }
    } else {
        OutlinedTextField(
            value = sandboxText,
            onValueChange = { sandboxText = it },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 4,
            shape = RoundedCornerShape(12.dp),
            label = { Text("在这里试打验证手感（试试 vc 化学式、左滑删字、滑光标）") }
        )
    }

    // 6. Manual Diagnostic & Crash Log Export Card (re-hosted here after the General tab was merged away)
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("问题排查与诊断日志", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                text = "遇到闪退、震动或外接键盘异常时，可一键复制机型环境与最近崩溃日志发给开发者（纯本地生成，不含输入内容）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = {
                    val report = com.padkeyext.data.prefs.CrashGuard.buildDiagnosticReport(context)
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("ChisaKeyDiagnostic", report))
                    Toast.makeText(context, "诊断日志已复制到剪贴板", Toast.LENGTH_SHORT).show()
                }) { Text("复制诊断与崩溃日志") }
            }
        }
    }

    // 7. About & Third-Party Open-Source Notices Card
    SettingsAboutNoticesCard()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsAboutNoticesCard() {
    val context = LocalContext.current
    val versionName = remember(context) {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.8.2" }
            .getOrDefault("1.8.2")
    }
    var showNoticesDialog by remember { mutableStateOf(false) }
    val noticesText = remember(showNoticesDialog) {
        if (!showNoticesDialog) "" else runCatching {
            context.resources.openRawResource(R.raw.third_party_notices)
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
        }.getOrElse { "无法读取开源许可声明文件：${it.message}" }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("关于与开源许可", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                text = "ChisaKey v$versionName · 源代码采用 MIT License 开源；离线词库与语言模型遵守各自上游开源协议（CC-BY-4.0 / BSD-3-Clause / IPAdic / Unicode-3.0 / Apache-2.0 / MIT）。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { showNoticesDialog = true }) {
                    Text("查看开源许可与版权声明")
                }
            }
        }
    }

    if (showNoticesDialog) {
        AlertDialog(
            onDismissRequest = { showNoticesDialog = false },
            title = { Text("第三方开源许可与版权声明") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = noticesText,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showNoticesDialog = false }) { Text("关闭") }
            },
            dismissButton = {
                TextButton(onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("ChisaKeyNotices", noticesText))
                    Toast.makeText(context, "开源许可声明已复制到剪贴板", Toast.LENGTH_SHORT).show()
                }) { Text("复制全文") }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsLexiconAndBackupPage(
    settings: PadKeySettings,
    database: AppDatabase
) {
    val customWords by database.userWordDao().observeCustomWords().collectAsState(initial = emptyList())
    val learnedWords by database.userWordDao().observeLearnedWords().collectAsState(initial = emptyList())
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var backupFeedback by remember { mutableStateOf("") }
    var exportSelection by remember { mutableStateOf(BackupExportSelection()) }
    var restoreTouchOffsetsOnImport by remember { mutableStateOf(false) }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val selectionSnapshot = exportSelection
        val settingsSnapshot = settings
        val customWordsSnapshot = customWords.map { CustomWordRecord(it.code, it.word, it.weight) }
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
                val learningProfile = if (selectionSnapshot.includeLearningHabits) {
                    val learned = database.userWordDao().getAllWords()
                        .filter { !it.isCustom }
                        .map {
                            com.padkeyext.data.prefs.LearnedWordRecord(
                                code = it.code,
                                word = it.word,
                                weight = it.weight,
                                useCount = it.useCount,
                                lastUsedAt = it.lastUsedAt
                            )
                        }
                    val bigrams = database.userBigramDao().getRecentBigrams().map {
                        com.padkeyext.data.prefs.UserBigramRecord(
                            prevWord = it.prevWord,
                            nextWord = it.nextWord,
                            useCount = it.useCount,
                            lastUsedAt = it.lastUsedAt
                        )
                    }
                    val symUsage = database.symbolUsageDao().getAllUsage().map {
                        com.padkeyext.data.prefs.SymbolUsageRecord(
                            symbol = it.symbol,
                            useCount = it.useCount,
                            lastUsedAt = it.lastUsedAt
                        )
                    }
                    com.padkeyext.data.prefs.LearningProfilePayload(
                        learnedWords = learned,
                        userBigrams = bigrams,
                        symbolUsage = symUsage,
                        customNextWordRules = settingsSnapshot.customNextWordRules,
                        customPersonNames = settingsSnapshot.customPersonNames,
                        keyTouchOffsetJson = settingsSnapshot.keyTouchOffsetJson
                    )
                } else {
                    null
                }
                val payload = ChisaBackupManager.buildBackupJson(
                    settings = settingsSnapshot,
                    customWords = customWordsSnapshot,
                    selection = selectionSnapshot,
                    learningProfile = learningProfile
                )
                context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(payload) }
            }.isSuccess
            withContext(Dispatchers.Main) {
                backupFeedback = if (ok) "所选配置已导出保存" else "备份保存失败，请重试"
            }
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val applyTouchOffsets = restoreTouchOffsetsOnImport
        scope.launch(Dispatchers.IO) {
            val res = runCatching {
                val raw = context.contentResolver.openInputStream(uri)
                    ?.bufferedReader(Charsets.UTF_8)
                    ?.use { it.readText() }
                    ?: error("无法读取文件内容")
                val parsed = ChisaBackupManager.parseBackupJson(raw)
                val prevTouchOffsets = AppPrefs.settings.value.keyTouchOffsetJson
                parsed.settingsJson?.let { AppPrefs.importSettingsJson(it) }
                if (!applyTouchOffsets) {
                    AppPrefs.setKeyTouchOffsetJson(prevTouchOffsets)
                }
                parsed.customWords.forEach { rec ->
                    database.userWordDao().upsert(
                        UserWordEntity(code = rec.code, word = rec.word, weight = rec.weight, isCustom = true)
                    )
                }
                if (parsed.customKaomojis.isNotEmpty() || parsed.hiddenKaomojis.isNotEmpty() ||
                    parsed.customSymbols.isNotEmpty() || parsed.hiddenSymbols.isNotEmpty() ||
                    parsed.hasEmojiSection
                ) {
                    com.padkeyext.AppContainer.current.customLexiconStore.restoreAll(
                        customKaomojis = parsed.customKaomojis,
                        hiddenKaomojis = parsed.hiddenKaomojis,
                        customSymbols = parsed.customSymbols,
                        hiddenSymbols = parsed.hiddenSymbols,
                        customEmojis = if (parsed.hasEmojiSection) parsed.customEmojis else null,
                        hiddenEmojis = if (parsed.hasEmojiSection) parsed.hiddenEmojis else null
                    )
                }
                if (parsed.customVGroups.isNotEmpty()) {
                    com.padkeyext.AppContainer.current.customLexiconStore.restoreCustomVGroups(parsed.customVGroups)
                }
                parsed.learningProfile?.let { lp ->
                    val wordDao = database.userWordDao()
                    lp.learnedWords.forEach { rec ->
                        val existing = wordDao.findExact(rec.code, rec.word)
                        wordDao.upsert(ChisaBackupManager.mergeLearnedWord(existing, rec))
                    }
                    val bigramDao = database.userBigramDao()
                    lp.userBigrams.forEach { rec ->
                        val existing = bigramDao.findExact(rec.prevWord, rec.nextWord)
                        bigramDao.upsert(ChisaBackupManager.mergeUserBigram(existing, rec))
                    }
                    if (lp.userBigrams.isNotEmpty()) bigramDao.trimToLimit()
                    val symDao = database.symbolUsageDao()
                    lp.symbolUsage.forEach { rec ->
                        val existing = symDao.getBySymbol(rec.symbol)
                        symDao.upsert(ChisaBackupManager.mergeSymbolUsage(existing, rec))
                    }
                    lp.customNextWordRules.forEach { (trigger, cands) ->
                        AppPrefs.upsertCustomNextWordRule(trigger, cands)
                    }
                    lp.customPersonNames.forEach { name ->
                        AppPrefs.addCustomPersonName(name)
                    }
                    if (applyTouchOffsets && lp.keyTouchOffsetJson.isNotEmpty()) {
                        val sanitized = com.padkeyext.data.prefs.AppPrefsSerialization
                            .sanitizeImportedTouchOffsetJson(lp.keyTouchOffsetJson, prevTouchOffsets)
                        AppPrefs.setKeyTouchOffsetJson(sanitized)
                    }
                }
                parsed
            }
            withContext(Dispatchers.Main) {
                res.fold(
                    onSuccess = { parsed ->
                        val iconStyle = AppPrefs.settings.value.launcherIconStyle
                        if (LauncherIconSwitcher.currentStyle(context) != iconStyle) {
                            LauncherIconSwitcher.switchTo(context, iconStyle)
                        }
                        val lp = parsed.learningProfile
                        val learnSummary = if (lp != null) {
                            " · 学习词 ${lp.learnedWords.size} · 联词 ${lp.userBigrams.size} · 符号频次 ${lp.symbolUsage.size}"
                        } else ""
                        backupFeedback = "恢复成功（已按文件包含项智能合并）：${parsed.customWords.size} 词条 · ${parsed.customKaomojis.size} 颜文 · ${parsed.customEmojis.size} Emoji · ${parsed.customSymbols.size} 符号$learnSummary"
                    },
                    onFailure = { err -> backupFeedback = "恢复失败：${err.message}" }
                )
            }
        }
    }

    // -1. Multi-device WebDAV Cloud Sync Card (BYOS, optional AES-256-GCM E2EE)
    SettingsCloudSyncCard(database = database)

    // 0. On-Demand Specialty Domain Dictionary Packs Store (keeps base APK <10 MB!)
    SettingsExtDictPacksCard()

    // 0.5 Optional External Rime .gram Full Language Model (0 MB APK overhead, zero-GC mmap)
    SettingsExternalGramCard()

    // Selective Export & Merge Import Card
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
                Text("选择性配置导出与备份", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = { exportSelection = BackupExportSelection() }) { Text("全选") }
            }
            Text(
                text = "勾选要导出的模块（导入时只合并文件里包含的模块，不会覆盖其他项）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = exportSelection.includeAppearance,
                    onClick = { exportSelection = exportSelection.copy(includeAppearance = !exportSelection.includeAppearance) },
                    label = { Text("外观与主题") }
                )
                FilterChip(
                    selected = exportSelection.includeSoftLayout,
                    onClick = { exportSelection = exportSelection.copy(includeSoftLayout = !exportSelection.includeSoftLayout) },
                    label = { Text("软键盘布局") }
                )
                FilterChip(
                    selected = exportSelection.includeShortcuts,
                    onClick = { exportSelection = exportSelection.copy(includeShortcuts = !exportSelection.includeShortcuts) },
                    label = { Text("快捷输入与快捷键") }
                )
                FilterChip(
                    selected = exportSelection.includeInputPrefs,
                    onClick = { exportSelection = exportSelection.copy(includeInputPrefs = !exportSelection.includeInputPrefs) },
                    label = { Text("输入与纠错") }
                )
                FilterChip(
                    selected = exportSelection.includeHardwarePrefs,
                    onClick = { exportSelection = exportSelection.copy(includeHardwarePrefs = !exportSelection.includeHardwarePrefs) },
                    label = { Text("外接键盘") }
                )
                FilterChip(
                    selected = exportSelection.includeCustomWords,
                    onClick = { exportSelection = exportSelection.copy(includeCustomWords = !exportSelection.includeCustomWords) },
                    label = { Text("自定义词库") }
                )
                FilterChip(
                    selected = exportSelection.includeKaomojiAndSymbols,
                    onClick = { exportSelection = exportSelection.copy(includeKaomojiAndSymbols = !exportSelection.includeKaomojiAndSymbols) },
                    label = { Text("符号集/颜文字/Emoji") }
                )
                FilterChip(
                    selected = exportSelection.includeLearningHabits,
                    onClick = { exportSelection = exportSelection.copy(includeLearningHabits = !exportSelection.includeLearningHabits) },
                    label = { Text("输入学习习惯") }
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = {
                    exportSelection = BackupExportSelection(
                        includeAppearance = false,
                        includeSoftLayout = false,
                        includeInputPrefs = false,
                        includeHardwarePrefs = false,
                        includeShortcuts = true,
                        includeCustomWords = false,
                        includeKaomojiAndSymbols = false,
                        includeLearningHabits = false
                    )
                }) { Text("仅选快捷输入快捷键") }
                TextButton(onClick = {
                    exportSelection = BackupExportSelection(
                        includeAppearance = false,
                        includeSoftLayout = false,
                        includeInputPrefs = false,
                        includeHardwarePrefs = false,
                        includeShortcuts = false,
                        includeCustomWords = false,
                        includeKaomojiAndSymbols = true,
                        includeLearningHabits = false
                    )
                }) { Text("仅选符号集与颜文字") }
                TextButton(onClick = {
                    exportSelection = BackupExportSelection(
                        includeAppearance = false,
                        includeSoftLayout = false,
                        includeInputPrefs = false,
                        includeHardwarePrefs = false,
                        includeShortcuts = false,
                        includeCustomWords = true,
                        includeKaomojiAndSymbols = false,
                        includeLearningHabits = true
                    )
                }) { Text("仅选词库与学习习惯") }
            }
            FilterChip(
                selected = restoreTouchOffsetsOnImport,
                onClick = { restoreTouchOffsetsOnImport = !restoreTouchOffsetsOnImport },
                label = { Text("导入时同步触控热区偏移（仅同机型换机建议开启）") }
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = exportSelection.hasAnything,
                    onClick = { exportBackupLauncher.launch("chisakey-backup.json") }
                ) { Text("导出已选项 JSON") }
                OutlinedButton(onClick = { importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }) {
                    Text("导入合并恢复")
                }
            }
            if (backupFeedback.isNotEmpty()) {
                Text(backupFeedback, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }

    SettingsLexiconSection(
        database = database,
        customWords = customWords,
        learnedWords = learnedWords,
        mode = LexiconSectionMode.WORDS_ONLY
    )
}


@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LetterLongPressMappingEditor(letterMap: Map<Char, String>) {
    var showAllLetters by remember { mutableStateOf(false) }
    var editingLetter by remember { mutableStateOf<Char?>(null) }
    var draftValue by remember { mutableStateOf("") }

    val lettersToShow = if (showAllLetters) {
        ('A'..'Z').toList()
    } else {
        ('A'..'Z').filter { letterMap[it]?.isNotEmpty() == true }
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "A–Z 字母长按映射（${letterMap.size}/26）",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { showAllLetters = !showAllLetters }) {
                        Text(if (showAllLetters) "只看已设" else "展开全部")
                    }
                    TextButton(onClick = {
                        AppPrefs.resetLetterLongPressMappings()
                        editingLetter = null
                    }) { Text("恢复默认") }
                }
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                lettersToShow.forEach { ch ->
                    val mapped = letterMap[ch].orEmpty()
                    val isEditing = editingLetter == ch
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = when {
                            isEditing -> MaterialTheme.colorScheme.primaryContainer
                            mapped.isNotEmpty() -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
                            else -> MaterialTheme.colorScheme.surface
                        },
                        border = BorderStroke(
                            width = if (isEditing) 1.5.dp else 0.8.dp,
                            color = if (isEditing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier.clickable {
                            if (isEditing) {
                                editingLetter = null
                            } else {
                                editingLetter = ch
                                draftValue = mapped
                            }
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                text = ch.toString(),
                                style = MaterialTheme.typography.labelMedium,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = if (mapped.isNotEmpty()) "→ $mapped" else "未设",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (mapped.isNotEmpty()) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                            )
                        }
                    }
                }
            }

            editingLetter?.let { ch ->
                HorizontalDivider(thickness = 0.5.dp)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = draftValue,
                        onValueChange = { draftValue = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("长按 $ch 输出") }
                    )
                    Button(onClick = {
                        AppPrefs.setLetterLongPressMapping(ch, draftValue)
                        editingLetter = null
                    }) { Text("保存") }
                    OutlinedButton(onClick = {
                        AppPrefs.setLetterLongPressMapping(ch, "")
                        editingLetter = null
                    }) { Text("清除") }
                }
            }
        }
    }
}

