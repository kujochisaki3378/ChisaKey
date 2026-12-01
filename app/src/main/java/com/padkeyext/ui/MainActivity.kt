package com.padkeyext.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.padkeyext.R
import com.padkeyext.data.db.AppDatabase
import com.padkeyext.data.db.UserWordEntity
import com.padkeyext.data.english.EnglishDictIndex
import com.padkeyext.data.japanese.JapaneseDictIndex
import com.padkeyext.data.pinyin.PinyinDictIndex
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.CandidatePositionMode
import com.padkeyext.data.prefs.ChisaBackupManager
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.prefs.TriggerHotkey
import com.padkeyext.data.symbol.CustomLexiconStore
import com.padkeyext.data.symbol.CustomWordRecord
import com.padkeyext.data.symbol.RadicalDictIndex
import com.padkeyext.data.symbol.SymbolAssetsIndex
import com.padkeyext.ime.PadKeyImeService
import com.padkeyext.service.KeyInterceptAccessibilityService
import com.padkeyext.ui.theme.PadKeyExtTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class SettingsNav(
    @DrawableRes val mascotRes: Int,
    val label: String,
    val subtitle: String
) {
    OVERVIEW(R.drawable.chisa_mascot_sparkle, "总览与快捷键", "状态 · 速查 · 备份"),
    APPEARANCE(R.drawable.chisa_mascot_keygrid, "键盘与外观", "预览 · 配色 · 横竖屏"),
    LEXICON(R.drawable.chisa_mascot_bubble, "词库与符号库", "词条 · 颜文 · 导入导出"),
    TYPING(R.drawable.chisa_mascot_cursor_i, "输入与手势", "手势 · 物理键 · 三语")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppPrefs.init(applicationContext)
        CustomLexiconStore.init(applicationContext)
        setContent {
            PadKeyExtTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    PadKeySettingsShell()
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PadKeySettingsShell() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val config = LocalConfiguration.current
    // Left sidebar only on true landscape tablets (>= 840dp); portrait tablets & phones use full-width top tabs
    val useSidebar = config.screenWidthDp >= 840
    val detailWidthDp = if (useSidebar) (config.screenWidthDp - 248).coerceAtLeast(360) else config.screenWidthDp

    val database = remember { AppDatabase.getInstance(context) }
    val clips by database.clipDao().observeAllClips().collectAsState(initial = emptyList())
    val customWords by database.userWordDao().observeCustomWords().collectAsState(initial = emptyList())
    val learnedWords by database.userWordDao().observeLearnedWords().collectAsState(initial = emptyList())
    val settings by AppPrefs.settings.collectAsState()
    val imeRunning by PadKeyImeService.isImeRunning.collectAsState()
    val accRunning by KeyInterceptAccessibilityService.isRunning.collectAsState()
    val pinyinDictCount by PinyinDictIndex.loadedCount.collectAsState()
    val radicalDictCount by RadicalDictIndex.loadedCount.collectAsState()
    val englishDictCount by EnglishDictIndex.loadedCount.collectAsState()
    val japaneseDictCount by JapaneseDictIndex.loadedCount.collectAsState()
    val emojiCount by SymbolAssetsIndex.emojiCount.collectAsState()
    val kaomojiCount by SymbolAssetsIndex.kaomojiCount.collectAsState()

    var currentNav by remember { mutableStateOf(SettingsNav.OVERVIEW) }
    var canOverlay by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var imeStatus by remember { mutableStateOf(checkImeStatus(context)) }
    var accEnabled by remember { mutableStateOf(isAccessibilitySettingEnabled(context)) }

    LaunchedEffect(Unit) {
        PinyinDictIndex.ensureLoaded(context)
        RadicalDictIndex.ensureLoaded(context)
        EnglishDictIndex.ensureLoaded(context)
        JapaneseDictIndex.ensureLoaded(context)
        SymbolAssetsIndex.ensureLoaded(context)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                canOverlay = Settings.canDrawOverlays(context)
                imeStatus = checkImeStatus(context)
                accEnabled = isAccessibilitySettingEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val totalDictWords = pinyinDictCount + englishDictCount + japaneseDictCount

    if (useSidebar) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Tablet Left Sidebar
            Surface(
                modifier = Modifier
                    .width(248.dp)
                    .fillMaxHeight(),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Image(
                                painter = painterResource(R.drawable.chisa_mascot_avatar),
                                contentDescription = "ChisaKey",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(11.dp))
                            )
                            Column {
                                Text(
                                    text = "ChisaKey",
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "轻量三语 · 物理/分体双形态",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        SettingsNav.entries.forEach { nav ->
                            val selected = currentNav == nav
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface.copy(alpha = 0.0f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { currentNav = nav }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Image(
                                        painter = painterResource(nav.mascotRes),
                                        contentDescription = nav.label,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(30.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                    )
                                    Column {
                                        Text(
                                            text = nav.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = nav.subtitle,
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            color = if (selected) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Bottom Status Summary
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = when {
                                    imeStatus.isDefault || imeRunning -> "● 输入法已激活"
                                    imeStatus.isEnabled -> "◐ 已启用，待切换默认"
                                    else -> "○ 待开启输入法"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (imeStatus.isDefault || imeRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                            )
                            Text(
                                text = "离线词库：${if (totalDictWords > 0) "${totalDictWords / 10000}万+ 词" else "加载中..."}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "悬浮窗：${if (canOverlay) "已授权" else "待授权"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Right Detail Area (Appearance uses its own pinned-preview + inner-scroll split!)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                contentAlignment = Alignment.TopCenter
            ) {
                if (currentNav == SettingsNav.APPEARANCE) {
                    Column(
                        modifier = Modifier
                            .widthIn(max = 960.dp)
                            .fillMaxSize()
                            .padding(horizontal = 24.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Image(
                                painter = painterResource(currentNav.mascotRes),
                                contentDescription = currentNav.label,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(RoundedCornerShape(8.dp))
                            )
                            Text(
                                text = currentNav.label,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        SettingsAppearanceSection(
                            settings = settings,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .widthIn(max = 960.dp)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 24.dp, vertical = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Image(
                                painter = painterResource(currentNav.mascotRes),
                                contentDescription = currentNav.label,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(9.dp))
                            )
                            Text(
                                text = currentNav.label,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        SettingsDetailContent(
                            nav = currentNav,
                            detailWidthDp = detailWidthDp,
                            settings = settings,
                            database = database,
                            clipsCount = clips.size,
                            pinnedCount = clips.count { it.isPinned },
                            customWords = customWords,
                            learnedWords = learnedWords,
                            imeStatus = imeStatus,
                            imeRunning = imeRunning,
                            canOverlay = canOverlay,
                            accRunning = accRunning,
                            accEnabled = accEnabled,
                            pinyinDictCount = pinyinDictCount,
                            radicalDictCount = radicalDictCount,
                            englishDictCount = englishDictCount,
                            japaneseDictCount = japaneseDictCount,
                            emojiCount = emojiCount,
                            kaomojiCount = kaomojiCount
                        )
                    }
                }
            }
        }
    } else {
        // Portrait tablet & phone adaptive full-width layout
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                shadowElevation = 2.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Image(
                                painter = painterResource(R.drawable.chisa_mascot_avatar),
                                contentDescription = "ChisaKey",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(9.dp))
                            )
                            Text(
                                text = "ChisaKey 输入法设置",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = if (imeStatus.isDefault || imeRunning) "● 已激活" else "○ 待启用",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (imeStatus.isDefault || imeRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SettingsNav.entries.forEach { nav ->
                            FilterChip(
                                selected = currentNav == nav,
                                onClick = { currentNav = nav },
                                leadingIcon = {
                                    Image(
                                        painter = painterResource(nav.mascotRes),
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clip(RoundedCornerShape(5.dp))
                                    )
                                },
                                label = { Text(nav.label) }
                            )
                        }
                    }
                }
            }
            if (currentNav == SettingsNav.APPEARANCE) {
                SettingsAppearanceSection(
                    settings = settings,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                )
            } else {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    SettingsDetailContent(
                        nav = currentNav,
                        detailWidthDp = detailWidthDp,
                        settings = settings,
                        database = database,
                        clipsCount = clips.size,
                        pinnedCount = clips.count { it.isPinned },
                        customWords = customWords,
                        learnedWords = learnedWords,
                        imeStatus = imeStatus,
                        imeRunning = imeRunning,
                        canOverlay = canOverlay,
                        accRunning = accRunning,
                        accEnabled = accEnabled,
                        pinyinDictCount = pinyinDictCount,
                        radicalDictCount = radicalDictCount,
                        englishDictCount = englishDictCount,
                        japaneseDictCount = japaneseDictCount,
                        emojiCount = emojiCount,
                        kaomojiCount = kaomojiCount
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsDetailContent(
    nav: SettingsNav,
    detailWidthDp: Int,
    settings: PadKeySettings,
    database: AppDatabase,
    clipsCount: Int,
    pinnedCount: Int,
    customWords: List<com.padkeyext.data.db.UserWordEntity>,
    learnedWords: List<com.padkeyext.data.db.UserWordEntity>,
    imeStatus: ImeStatus,
    imeRunning: Boolean,
    canOverlay: Boolean,
    accRunning: Boolean,
    accEnabled: Boolean,
    pinyinDictCount: Int,
    radicalDictCount: Int,
    englishDictCount: Int,
    japaneseDictCount: Int,
    emojiCount: Int,
    kaomojiCount: Int
) {
    when (nav) {
        SettingsNav.OVERVIEW -> SettingsOverviewSection(
            detailWidthDp = detailWidthDp,
            settings = settings,
            database = database,
            customWords = customWords,
            clipsCount = clipsCount,
            pinnedCount = pinnedCount,
            imeStatus = imeStatus,
            imeRunning = imeRunning,
            canOverlay = canOverlay,
            accRunning = accRunning,
            accEnabled = accEnabled,
            pinyinDictCount = pinyinDictCount,
            radicalDictCount = radicalDictCount,
            englishDictCount = englishDictCount,
            japaneseDictCount = japaneseDictCount,
            emojiCount = emojiCount,
            kaomojiCount = kaomojiCount
        )
        SettingsNav.APPEARANCE -> SettingsAppearanceSection(settings = settings)
        SettingsNav.LEXICON -> SettingsLexiconSection(
            database = database,
            customWords = customWords,
            learnedWords = learnedWords
        )
        SettingsNav.TYPING -> SettingsTypingSection(detailWidthDp = detailWidthDp, settings = settings)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsOverviewSection(
    detailWidthDp: Int,
    settings: PadKeySettings,
    database: AppDatabase,
    customWords: List<UserWordEntity>,
    clipsCount: Int,
    pinnedCount: Int,
    imeStatus: ImeStatus,
    imeRunning: Boolean,
    canOverlay: Boolean,
    accRunning: Boolean,
    accEnabled: Boolean,
    pinyinDictCount: Int,
    radicalDictCount: Int,
    englishDictCount: Int,
    japaneseDictCount: Int,
    emojiCount: Int,
    kaomojiCount: Int
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sandboxText by remember { mutableStateOf("") }
    var customPkgInput by remember { mutableStateOf("") }
    var isSyncingHotwords by remember { mutableStateOf(false) }
    var hotwordSyncFeedback by remember { mutableStateOf("") }
    var backupFeedback by remember { mutableStateOf("") }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val payload = ChisaBackupManager.buildBackupJson(
            settings = settings,
            customWords = customWords.map { CustomWordRecord(it.code, it.word, it.weight) }
        )
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(payload) }
            }.isSuccess
            withContext(Dispatchers.Main) {
                backupFeedback = if (ok) "全量备份已保存（含横竖屏配置、主题、自定义词库/颜文/符号）" else "备份保存失败，请重试"
            }
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val res = runCatching {
                val raw = context.contentResolver.openInputStream(uri)
                    ?.bufferedReader(Charsets.UTF_8)
                    ?.use { it.readText() }
                    ?: error("无法读取文件内容")
                val parsed = ChisaBackupManager.parseBackupJson(raw)
                parsed.settingsJson?.let { AppPrefs.importSettingsJson(it) }
                parsed.customWords.forEach { rec ->
                    database.userWordDao().upsert(
                        UserWordEntity(code = rec.code, word = rec.word, weight = rec.weight, isCustom = true)
                    )
                }
                if (parsed.customKaomojis.isNotEmpty() || parsed.hiddenKaomojis.isNotEmpty() ||
                    parsed.customSymbols.isNotEmpty() || parsed.hiddenSymbols.isNotEmpty()
                ) {
                    CustomLexiconStore.restoreAll(
                        customKaomojis = parsed.customKaomojis,
                        hiddenKaomojis = parsed.hiddenKaomojis,
                        customSymbols = parsed.customSymbols,
                        hiddenSymbols = parsed.hiddenSymbols
                    )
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
                        backupFeedback = "恢复成功：设置已同步，导入 ${parsed.customWords.size} 词条 · ${parsed.customKaomojis.size} 颜文 · ${parsed.customSymbols.size} 符号"
                    },
                    onFailure = { err ->
                        backupFeedback = "恢复失败：${err.message}"
                    }
                )
            }
        }
    }

    // 1. Activation & Permissions Card
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "启用引导与权限状态",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "输入法：${
                    when {
                        imeStatus.isDefault -> "已启用且为当前默认"
                        imeRunning -> "运行中"
                        imeStatus.isEnabled -> "已勾选启用（点击下方切换为默认）"
                        else -> "未开启（点击步骤 1 在系统中勾选）"
                    }
                }  ·  悬浮窗权限：${if (canOverlay) "已授权" else "未授权（手机端无需开启；仅平板外接实体键盘悬浮候选需要）"}",
                style = MaterialTheme.typography.bodyMedium
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        context.startActivity(
                            Intent(Settings.ACTION_INPUT_METHOD_SETTINGS).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                        )
                    }
                ) { Text("1. 开启输入法") }
                Button(
                    onClick = {
                        val imm = context.getSystemService(InputMethodManager::class.java)
                        imm?.showInputMethodPicker()
                    }
                ) { Text("2. 设为默认输入法") }
                OutlinedButton(
                    onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                            )
                        }
                    }
                ) { Text(if (canOverlay) "悬浮窗已授权" else "3. 授权悬浮窗") }
            }
        }
    }

    // 2. Prominent Shortcuts & Signature Features Cheat Sheet
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.38f)),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.30f))
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "⚡ 快捷键操作与特色功能速查",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )

            val blockPhysical: @Composable () -> Unit = {
                CheatSheetBlock(
                    title = "物理键盘快捷键",
                    items = listOf(
                        "Shift" to "中 / 英快速切换",
                        "Alt + J" to "切换日语（含单字表与维特比整句）",
                        settings.clipboardHotkey.label to "呼出剪贴板历史（置顶 / 连贴队列）",
                        settings.symbolHotkey.label to "呼出 11 类符号 / 拆字 / 颜文面板",
                        "Tab" to "按音节快速跳转拼音光标 / 英文补全",
                        "Shift + Del" to "一键忘词（删除误学习候选）"
                    )
                )
            }
            val blockSpecial: @Composable () -> Unit = {
                CheatSheetBlock(
                    title = "特色快捷指令（免切面板）",
                    items = listOf(
                        "delta / kelvin" to "不开 v 模式直接出 δ/Δ / K / € / △",
                        "vf<关键词>" to "快捷搜符号（vfdelta / vfkew / vfsanjiao）",
                        "vy<缩写>" to "快捷搜颜文字（vybb / vyyygq / vyciallo）",
                        "vb<关键词>" to "快捷搜 Emoji（vbgou / vbok）",
                        "v<算式/date>" to "内联计算器（v198*3+25）与日期 vdate",
                        "u<偏旁拼音>" to "生僻字拆字查字（如 umingkong → 𠀀/空）"
                    )
                )
            }
            val blockTouch: @Composable () -> Unit = {
                CheatSheetBlock(
                    title = "分体触控软键盘手势",
                    items = listOf(
                        "键帽轻上滑" to "瞬出上方数字 1-0 及常用标点（支持长按）",
                        "横滑 / 长按空格" to "进入 2D 触控板（左右按字 + 上下跨行不失焦）",
                        "退格 ⌫ 左滑" to "实时高亮批量删词，顶栏浮现 ↶ 撤销",
                        "123 页顶栏 ⇄" to "左/右九宫格一键互换 + 中英日三语标点同步",
                        "右下 中/EN" to "单击切中英 · 长按切日语（无重复按钮）",
                        "顶栏 ⟨I⟩ 编辑" to "原地展开方向键、选区、全选/复制/粘贴"
                    )
                )
            }

            if (detailWidthDp >= 780) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(Modifier.weight(1f)) { blockPhysical() }
                    Box(Modifier.weight(1f)) { blockSpecial() }
                    Box(Modifier.weight(1f)) { blockTouch() }
                }
            } else {
                blockPhysical()
                blockSpecial()
                blockTouch()
            }
        }
    }

    // 3. Sandbox Input Box
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "快捷实测输入框（改完配色与词库当场试打）",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            OutlinedTextField(
                value = sandboxText,
                onValueChange = { sandboxText = it },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
                maxLines = 6,
                placeholder = { Text("点这里测试：delta / kaierwen / 17:30 / vybb / 上滑角标 / 长按空格跨行 / 退格左滑删词...") }
            )
        }
    }

    // 4. Privacy, Ignored Apps & Engine Data Card
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "隐私保护、词库状态与维护",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "拼音 ${pinyinDictCount} 条 · 英文 ${englishDictCount} 词 · 日语 ${japaneseDictCount} 条 · 拆字 ${radicalDictCount} 条 · Emoji ${emojiCount} · 颜文 ${kaomojiCount} · 剪贴板 ${clipsCount}（置顶 $pinnedCount）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            SettingSwitchRow(
                title = "自动跳过敏感密码剪贴板",
                subtitle = "忽略系统标记 EXTRA_IS_SENSITIVE 的密码与验证码复制；全部词库纯本地离线运行",
                checked = settings.ignoreSensitiveClips,
                onCheckedChange = { AppPrefs.setIgnoreSensitiveClips(it) }
            )

            Text(text = "忽略拦截的应用（不抢热键 / 不录剪贴板）", style = MaterialTheme.typography.labelLarge)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AppPrefs.QUICK_TOGGLE_APPS.forEach { (pkg, label) ->
                    FilterChip(
                        selected = pkg in settings.ignoredPackages,
                        onClick = { AppPrefs.toggleIgnoredPackage(pkg) },
                        label = { Text(label) }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = customPkgInput,
                    onValueChange = { customPkgInput = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text("添加忽略包名，如 com.example.app") }
                )
                OutlinedButton(
                    onClick = {
                        AppPrefs.addIgnoredPackage(customPkgInput)
                        customPkgInput = ""
                    }
                ) { Text("添加") }
            }

            HorizontalDivider()

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    enabled = !isSyncingHotwords,
                    onClick = {
                        isSyncingHotwords = true
                        hotwordSyncFeedback = "正在同步开源热词库..."
                        scope.launch {
                            val res = PinyinDictIndex.syncHotwords(context)
                            isSyncingHotwords = false
                            hotwordSyncFeedback = res.fold(
                                onSuccess = { count -> "已同步 $count 条开源热词并即时生效" },
                                onFailure = { err -> "同步失败：${err.message}" }
                            )
                        }
                    }
                ) { Text(if (isSyncingHotwords) "同步中..." else "一键同步网络热词库") }

                OutlinedButton(
                    onClick = {
                        scope.launch(Dispatchers.IO) { database.clipDao().clearNonPinned() }
                    }
                ) { Text("清空非置顶剪贴板") }

                OutlinedButton(
                    onClick = {
                        context.startActivity(
                            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                        )
                    }
                ) { Text(if (accRunning || accEnabled) "无障碍伴随服务（已开）" else "无障碍设置") }
            }

            if (hotwordSyncFeedback.isNotEmpty()) {
                Text(
                    text = hotwordSyncFeedback,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            HorizontalDivider()

            // One-click Full JSON Backup & Restore
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Image(
                    painter = painterResource(R.drawable.chisa_mascot_sparkle),
                    contentDescription = "全量备份",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(7.dp))
                )
                Column {
                    Text(
                        text = "全量配置与词库一键备份 / 恢复 (.json)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "打包横/竖屏软键盘布局、主题配色、自定义词库、颜文字与直出符号为单文件，换机零痛迁移",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { exportBackupLauncher.launch("chisakey_backup.json") }
                ) { Text("📤 导出全量备份 (.json)") }
                OutlinedButton(
                    onClick = { importBackupLauncher.launch(arrayOf("application/json", "text/*", "*/*")) }
                ) { Text("📥 从备份文件恢复") }
                OutlinedButton(
                    onClick = {
                        val json = ChisaBackupManager.buildBackupJson(
                            settings = settings,
                            customWords = customWords.map { CustomWordRecord(it.code, it.word, it.weight) }
                        )
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText("ChisaKey Backup", json))
                        Toast.makeText(context, "已复制全量 JSON 备份到剪贴板", Toast.LENGTH_SHORT).show()
                    }
                ) { Text("📋 复制备份 JSON") }
            }

            if (backupFeedback.isNotEmpty()) {
                Text(
                    text = backupFeedback,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun CheatSheetBlock(title: String, items: List<Pair<String, String>>) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
            items.forEachIndexed { idx, (key, desc) ->
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = key,
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f))
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                    Text(
                        text = desc,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (idx < items.lastIndex) {
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsTypingSection(detailWidthDp: Int, settings: PadKeySettings) {
    val touchAndSmartCard: @Composable () -> Unit = {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = "触控手势与智能排版",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                SettingSwitchRow(
                    title = "键帽轻上滑直接输入角标数字/标点",
                    subtitle = "无需等长按，在字母键上轻轻上滑即可瞬出 1-0 或常用标点",
                    checked = settings.enableFlickUpSubLabel,
                    onCheckedChange = { AppPrefs.setEnableFlickUpSubLabel(it) }
                )
                SettingSwitchRow(
                    title = "数字后智能半角标点（17:30 / 3.14）",
                    subtitle = "刚输完数字再点 。 或 ： 自动输出半角 . 和 :",
                    checked = settings.enableSmartDigitPunct,
                    onCheckedChange = { AppPrefs.setEnableSmartDigitPunct(it) }
                )
                SettingSwitchRow(
                    title = "成对括号/引号自动补全并移光标居中",
                    subtitle = "上滑或长按 （ / “ / 「 / 《 等自动补全右半边并把光标放中间",
                    checked = settings.enableAutoPairBrackets,
                    onCheckedChange = { AppPrefs.setEnableAutoPairBrackets(it) }
                )
                SettingSwitchRow(
                    title = "中英文之间自动加空格（盘古之白）",
                    subtitle = "中文与英文/数字间自动留空，如「用ChisaKey打字」→「用\u00A0ChisaKey\u00A0打字」",
                    checked = settings.enableAutoSpaceCjkLatin,
                    onCheckedChange = { AppPrefs.setEnableAutoSpaceCjkLatin(it) }
                )
                SettingSwitchRow(
                    title = "运算符号前后自动加空格（+ - * / =）",
                    subtitle = "如「1+2*3=7」→「1\u00A0+\u00A02\u00A0*\u00A03\u00A0=\u00A07」，自动避开负数 -5 与网址 https://",
                    checked = settings.enableAutoSpaceMathOperators,
                    onCheckedChange = { AppPrefs.setEnableAutoSpaceMathOperators(it) }
                )
                SettingSwitchRow(
                    title = "顶栏显示最新复制内容（用完即消）",
                    subtitle = "复制新文本后在空闲顶栏弹出快捷粘贴胶囊，点一次即消或 2 分钟自动隐藏",
                    checked = settings.enableTopBarClipboardSuggestion,
                    onCheckedChange = { AppPrefs.setEnableTopBarClipboardSuggestion(it) }
                )
                HorizontalDivider()
                Text(
                    text = "2D 批量选区（支持上下跨行 + 松手顶栏弹出复制/剪切）",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                SettingSwitchRow(
                    title = "方案 C：左手按住 ⇧ + 右手 2D 滑动选区",
                    subtitle = "左手按住 ⇧ 不动，右手在右键盘任意位置上下左右滑动即可跨行框选文字",
                    checked = settings.enableShiftRightSwipeSelect,
                    onCheckedChange = { AppPrefs.setEnableShiftRightSwipeSelect(it) }
                )
                SettingSwitchRow(
                    title = "方案 D：分体左右空格分工（单手 2D 滑选）",
                    subtitle = "开启后一侧空格滑动移光标、另一侧空格上下左右滑选文字（关闭则双侧均移光标）",
                    checked = settings.enableSplitSpaceSelect,
                    onCheckedChange = { AppPrefs.setEnableSplitSpaceSelect(it) }
                )
                if (settings.enableSplitSpaceSelect) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("滑选区空格位置", style = MaterialTheme.typography.bodyMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = !settings.splitSpaceSelectOnRight,
                                onClick = { AppPrefs.setSplitSpaceSelectOnRight(false) },
                                label = { Text("左空格选区 / 右空格移光标") }
                            )
                            FilterChip(
                                selected = settings.splitSpaceSelectOnRight,
                                onClick = { AppPrefs.setSplitSpaceSelectOnRight(true) },
                                label = { Text("右空格选区 / 左空格移光标") }
                            )
                        }
                    }
                }
                HorizontalDivider()
                SettingSwitchRow(
                    title = "软键盘按键与手势震动反馈",
                    subtitle = "总开关：关闭后按键、滑选、删词与符号面板将彻底静音无震动",
                    checked = settings.enableSoftHapticFeedback,
                    onCheckedChange = { AppPrefs.setEnableSoftHapticFeedback(it) }
                )
                SettingSwitchRow(
                    title = "智能动态热区纠偏（零缝隙 + 预测扩大下一字母）",
                    subtitle = "消除手机键盘字母缝隙无响应问题；根据当前拼音/英文与个人词频隐形扩大高概率下一字母点击范围",
                    checked = settings.enableDynamicKeyHitTarget,
                    onCheckedChange = { AppPrefs.setEnableDynamicKeyHitTarget(it) }
                )
                SettingSwitchRow(
                    title = "自动学习个人手指落点偏移",
                    subtitle = "每次正常上屏与回删改字时在本地悄悄贴合你的拇指落点（密码框自动暂停学习）",
                    checked = settings.enableDynamicKeyHitAutoLearn,
                    onCheckedChange = { AppPrefs.setEnableDynamicKeyHitAutoLearn(it) }
                )
                if (settings.enableDynamicKeyHitAutoLearn) {
                    val learnedCount = remember(settings.keyTouchOffsetJson) {
                        com.padkeyext.ime.DynamicKeyHitModel.parseOffsets(settings.keyTouchOffsetJson).size
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (learnedCount > 0) "已校准 $learnedCount 个字母的个人落点" else "尚未积累足够样本，正常打字即可自动校准",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(
                            onClick = { AppPrefs.resetKeyTouchOffsets() },
                            enabled = learnedCount > 0
                        ) {
                            Text("重置落点学习")
                        }
                    }
                }
                HorizontalDivider()
                SettingSwitchRow(
                    title = "中文模式自动全角标点",
                    subtitle = "英文标点键自动输出 ，。？！；：「」《》——……",
                    checked = settings.chinesePunctuation,
                    onCheckedChange = { AppPrefs.setChinesePunctuation(it) }
                )
                SettingSwitchRow(
                    title = "无物理键盘时自动切换其他输入法",
                    subtitle = "关闭时弹出内置分体触控键盘；开启时拔下物理键盘自动切回上一输入法",
                    checked = settings.autoSwitchImeWhenNoHardwareKeyboard,
                    onCheckedChange = { AppPrefs.setAutoSwitchImeWhenNoHardwareKeyboard(it) }
                )
            }
        }
    }

    val engineAndHwCard: @Composable () -> Unit = {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = "三语引擎与物理键盘行为",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "中文拼音方案（全拼 / 四大双拼方案，+0 MB 零膨胀）",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        com.padkeyext.data.pinyin.ShuangpinScheme.entries.forEach { scheme ->
                            FilterChip(
                                selected = settings.shuangpinScheme == scheme,
                                onClick = { AppPrefs.setShuangpinScheme(scheme) },
                                label = { Text(scheme.label) }
                            )
                        }
                    }
                }
                SettingSwitchRow(
                    title = "中文九键拼音（T9 九宫格布局）",
                    subtitle = "手机/合拢态一键切换九键与 26 键，左侧自带音节过滤栏，也可在键盘顶栏随时一键切换",
                    checked = settings.enableChineseT9,
                    onCheckedChange = { AppPrefs.setEnableChineseT9(it) }
                )
                SettingSwitchRow(
                    title = "离线 Bigram 联想预测词",
                    subtitle = "上屏后自动在候选栏预测下一个常用词，并本地持久化记忆你的个人词语搭配",
                    checked = settings.enableNextWordPrediction,
                    onCheckedChange = { AppPrefs.setEnableNextWordPrediction(it) }
                )
                SettingSwitchRow(
                    title = "删字同音改选与退格撤回拼音",
                    subtitle = "删掉单字（如「的」）立刻弹出「得/地/德」改选；刚上屏多字词 3.5 秒内按退格直接还原拼音重选",
                    checked = settings.enablePostDeleteCorrection,
                    onCheckedChange = { AppPrefs.setEnablePostDeleteCorrection(it) }
                )
                HorizontalDivider()
                SettingSwitchRow(
                    title = "☁ 异步云拼音/日语整句联想（google.cn 免代理）",
                    subtitle = "本地毫秒出词，后台直连补充整句到第 2 候选位并本地学习",
                    checked = settings.enableCloudPinyin,
                    onCheckedChange = { AppPrefs.setEnableCloudPinyin(it) }
                )
                SettingSwitchRow(
                    title = "英文模式显示词典候选词（关闭则直接输出字母）",
                    subtitle = "开启后在英文模式下提供 15 万词补全与纠错；关闭后软/硬键盘打英文均直出不弹候选栏",
                    checked = settings.enableEnglishPrediction,
                    onCheckedChange = { AppPrefs.setEnableEnglishPrediction(it) }
                )
                SettingSwitchRow(
                    title = "中文模式顺带识别高频英文词（中英混输）",
                    subtitle = "不切英文模式，直接打 github / python / vscode 等即可在第 2 候选位上屏标准英文",
                    checked = settings.enableMixedCnEnInput,
                    onCheckedChange = { AppPrefs.setEnableMixedCnEnInput(it) }
                )
                SettingSwitchRow(
                    title = "中文拼音顺带联想 Emoji（如 kaixin → 😊）",
                    subtitle = "不占用前 4 候选位，匹配常用情绪/物品拼音时靠后给出表情",
                    checked = settings.enablePinyinEmoji,
                    onCheckedChange = { AppPrefs.setEnablePinyinEmoji(it) }
                )
                SettingSwitchRow(
                    title = "前后鼻音模糊音 (an/ang · en/eng · in/ing)",
                    subtitle = "打 zhengdejiade 也能自动联想出「真的假的」",
                    checked = settings.fuzzyNasal,
                    onCheckedChange = { AppPrefs.setFuzzyNasal(it) }
                )
                SettingSwitchRow(
                    title = "平翘舌模糊音 (z/zh · c/ch · s/sh)",
                    subtitle = "平翘舌混打自动容错",
                    checked = settings.fuzzyRetroflex,
                    onCheckedChange = { AppPrefs.setFuzzyRetroflex(it) }
                )
                SettingSwitchRow(
                    title = "声母模糊音 (n/l · f/h · r/l)",
                    subtitle = "按个人习惯开启南方声母模糊容错",
                    checked = settings.fuzzyInitialNLFR,
                    onCheckedChange = { AppPrefs.setFuzzyInitialNLFR(it) }
                )
                SettingSwitchRow(
                    title = "物理键盘数字 / 标点键长按出快捷符号",
                    subtitle = "按住 1..0 / - / = / , / . / ; / ' 约 0.4 秒替换为 ！@#￥……—≈≤≥℃「」",
                    checked = settings.enableSymbolLongPress,
                    onCheckedChange = { AppPrefs.setEnableSymbolLongPress(it) }
                )
                SettingSwitchRow(
                    title = "物理键盘英文模式字母长按出快捷符号",
                    subtitle = "关闭时按住字母连输 aaaa；开启后按住 0.4 秒替换为下方对照表对应内容（点击任意字母可自定义）",
                    checked = settings.enableLetterLongPress,
                    onCheckedChange = { AppPrefs.setEnableLetterLongPress(it) }
                )

                LetterLongPressMappingEditor(letterMap = settings.letterLongPressMap)
            }
        }
    }

    val hotkeysAndPositionCard: @Composable () -> Unit = {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "物理键盘悬浮候选与呼出热键",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(text = "候选栏定位模式", style = MaterialTheme.typography.labelLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CandidatePositionMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.candidatePositionMode == mode,
                            onClick = { AppPrefs.setCandidatePositionMode(mode) },
                            label = { Text(mode.label) }
                        )
                    }
                }
                SettingSwitchRow(
                    title = "非打字时收起为角落微胶囊",
                    subtitle = "平时仅在右下角显示可拖动的极小 中/EN 浮标，避免遮挡聊天输入框",
                    checked = settings.idlePillCompact,
                    onCheckedChange = { AppPrefs.setIdlePillCompact(it) }
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(text = "剪贴板呼出快捷键", style = MaterialTheme.typography.labelLarge)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        TriggerHotkey.clipboardOptions.forEach { option ->
                            FilterChip(
                                selected = settings.clipboardHotkey == option,
                                onClick = { AppPrefs.setClipboardHotkey(option) },
                                label = { Text(option.label) }
                            )
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(text = "符号面板呼出快捷键", style = MaterialTheme.typography.labelLarge)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        TriggerHotkey.symbolOptions.forEach { option ->
                            FilterChip(
                                selected = settings.symbolHotkey == option,
                                onClick = { AppPrefs.setSymbolHotkey(option) },
                                label = { Text(option.label) }
                            )
                        }
                    }
                }
                TextButton(onClick = { AppPrefs.resetIdlePillPosition() }) {
                    Text("重置角落浮标位置")
                }
            }
        }
    }

    if (detailWidthDp >= 680) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Box(Modifier.weight(1f)) { touchAndSmartCard() }
                Box(Modifier.weight(1f)) { engineAndHwCard() }
            }
            hotkeysAndPositionCard()
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            touchAndSmartCard()
            engineAndHwCard()
            hotkeysAndPositionCard()
        }
    }
}

@Composable
internal fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LetterLongPressMappingEditor(letterMap: Map<Char, String>) {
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
                    text = "A–Z 字母长按对照表（已设 ${letterMap.size}/26 · 点击编辑）",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { showAllLetters = !showAllLetters }) {
                        Text(if (showAllLetters) "只看已设" else "展开全部 A–Z")
                    }
                    TextButton(
                        onClick = {
                            AppPrefs.resetLetterLongPressMappings()
                            editingLetter = null
                        }
                    ) {
                        Text("恢复默认")
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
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
                        label = { Text("长按字母 $ch 输出的内容（留空则清除）") },
                        placeholder = { Text("例如：α / → / λ / 常用短语") }
                    )
                    Button(
                        onClick = {
                            AppPrefs.setLetterLongPressMapping(ch, draftValue)
                            editingLetter = null
                        }
                    ) { Text("保存") }
                    OutlinedButton(
                        onClick = {
                            AppPrefs.setLetterLongPressMapping(ch, "")
                            editingLetter = null
                        }
                    ) { Text("清除") }
                }
            }
        }
    }
}

private data class ImeStatus(val isEnabled: Boolean, val isDefault: Boolean)

private fun checkImeStatus(context: Context): ImeStatus {
    val imm = context.getSystemService(InputMethodManager::class.java)
    val expectedId = ComponentName(context, PadKeyImeService::class.java).flattenToShortString()
    val enabled = imm?.enabledInputMethodList?.any {
        it.component == ComponentName(context, PadKeyImeService::class.java)
    } == true
    val defaultIme = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
    val isDefault = defaultIme.equals(expectedId, ignoreCase = true) ||
        defaultIme.equals(ComponentName(context, PadKeyImeService::class.java).flattenToString(), ignoreCase = true)
    return ImeStatus(isEnabled = enabled, isDefault = isDefault)
}

private fun isAccessibilitySettingEnabled(context: Context): Boolean {
    val enabledServices = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    ) ?: return false
    val expected = ComponentName(context, KeyInterceptAccessibilityService::class.java)
        .flattenToString()
    return enabledServices.split(':').any { it.equals(expected, ignoreCase = true) }
}
