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
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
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
import com.padkeyext.data.pinyin.ExtDictPackSpec
import com.padkeyext.data.pinyin.ExtensionDictManager
import com.padkeyext.data.pinyin.PinyinDictIndex
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.AppReleaseInfo
import com.padkeyext.data.prefs.AppUpdateChecker
import com.padkeyext.data.prefs.BackupExportSelection
import com.padkeyext.data.prefs.ChisaBackupManager
import com.padkeyext.data.prefs.CrashGuard
import com.padkeyext.data.prefs.PadKeySettings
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
    val id: String,
    @DrawableRes val mascotRes: Int,
    val label: String,
    val subtitle: String,
    val showInPrimaryNav: Boolean = true
) {
    HOME("home", R.drawable.chisa_mascot_sparkle, "首页", "演练场 · 点哪改哪"),
    TABLET("tablet", R.drawable.chisa_mascot_keygrid, "平板软键盘", "分体 · 微触控 · 悬浮"),
    PHONE("phone", R.drawable.chisa_mascot_avatar, "手机软键盘", "26/18/14/9键 · 上滑 · 底行"),
    HARDWARE("hardware", R.drawable.chisa_mascot_sleep, "外接键盘", "候选大小 · 软键盘弹出 · 热键"),
    GENERAL("general", R.drawable.chisa_mascot_cursor_i, "通用设置", "外观 · 震动 · 联想 · 退格 · 双拼"),
    LEXICON("lexicon", R.drawable.chisa_mascot_bubble, "词库与备份", "颜文字 · 词条 · 选择性导出"),
    APPEARANCE("appearance", R.drawable.chisa_mascot_avatar, "外观与皮肤定制", "配色 · 圆角 · 工具栏", showInPrimaryNav = false);

    companion object {
        val primaryEntries: List<SettingsNav> = entries.filter { it.showInPrimaryNav }
        fun fromId(id: String?): SettingsNav = entries.firstOrNull { it.id == id } ?: HOME
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppPrefs.init(applicationContext)
        CustomLexiconStore.init(applicationContext)
        val initialPage = intent?.getStringExtra(EXTRA_START_PAGE)
        setContent {
            PadKeyExtTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    PadKeySettingsShell(initialPageId = initialPage)
                }
            }
        }
    }

    companion object {
        const val EXTRA_START_PAGE = "extra_start_page"
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PadKeySettingsShell(initialPageId: String? = null) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val config = LocalConfiguration.current
    val useSidebar = config.screenWidthDp >= 840

    val database = remember { AppDatabase.getInstance(context) }
    val settings by AppPrefs.settings.collectAsState()
    val imeRunning by PadKeyImeService.isImeRunning.collectAsState()
    val pinyinDictCount by PinyinDictIndex.loadedCount.collectAsState()
    val extDictCount by ExtensionDictManager.totalActiveWords.collectAsState()
    val shellScope = rememberCoroutineScope()

    val currentVersionName = remember(context) {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.7.1-beta.1" }
            .getOrDefault("1.7.1-beta.1")
    }
    var checkingUpdate by remember { mutableStateOf(false) }
    var updateStatusHint by remember { mutableStateOf("") }
    var availableRelease by remember { mutableStateOf<AppReleaseInfo?>(null) }
    var crashLogDialogText by remember { mutableStateOf<String?>(null) }
    var safeModeTriggeredNotice by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val safeNotice = CrashGuard.consumeSafeModeNotice(context)
        val lastCrash = CrashGuard.readLastCrashLog(context)
        if (lastCrash != null) {
            safeModeTriggeredNotice = safeNotice
            crashLogDialogText = lastCrash
        }
    }

    fun triggerUpdateCheck() {
        if (checkingUpdate) return
        checkingUpdate = true
        updateStatusHint = "正在检查 GitHub 最新版本..."
        shellScope.launch {
            val res = AppUpdateChecker.checkLatestRelease(currentVersionName)
            checkingUpdate = false
            res.fold(
                onSuccess = { info ->
                    if (info.hasUpdate) {
                        availableRelease = info
                        updateStatusHint = "发现新版本 v${info.latestVersion}"
                    } else {
                        updateStatusHint = "已是最新版本 (v${info.currentVersion})"
                    }
                },
                onFailure = { err ->
                    updateStatusHint = "检查失败：${err.message ?: "网络异常"}"
                }
            )
        }
    }

    var currentNav by remember(initialPageId) { mutableStateOf(SettingsNav.fromId(initialPageId)) }
    var selectedHotspot by remember { mutableStateOf<KeyboardHotspot?>(null) }
    var canOverlay by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var imeStatus by remember { mutableStateOf(checkImeStatus(context)) }

    BackHandler(enabled = currentNav == SettingsNav.APPEARANCE || (!useSidebar && currentNav != SettingsNav.HOME)) {
        currentNav = if (currentNav == SettingsNav.APPEARANCE) SettingsNav.GENERAL else SettingsNav.HOME
    }

    // Lightweight startup: only load zero-GC mmap PinyinDictIndex (<2ms, 0 MB JVM heap) and enabled ext dicts.
    // Never eagerly load 280K Japanese / 196K English JVM objects in Settings Activity to avoid phone OOM/jank!
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            PinyinDictIndex.ensureLoaded(context)
            ExtensionDictManager.init(context)
        }
    }
    LaunchedEffect(currentNav) {
        if (currentNav == SettingsNav.LEXICON) {
            withContext(Dispatchers.IO) {
                SymbolAssetsIndex.ensureLoaded(context)
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                canOverlay = Settings.canDrawOverlays(context)
                imeStatus = checkImeStatus(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val jumpToPage: (String) -> Unit = { id -> currentNav = SettingsNav.fromId(id) }

    crashLogDialogText?.let { logText ->
        AlertDialog(
            onDismissRequest = { crashLogDialogText = null },
            title = {
                Text(if (safeModeTriggeredNotice) "已启用安全模式保护" else "检测到上次异常闪退日志")
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (safeModeTriggeredNotice) {
                        Text(
                            text = "检测到连续闪退，已自动临时暂停扩展大词库以确保正常打开。点击下方复制崩溃日志发给开发者，可快速根治问题。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        Text(
                            text = "ChisaKey 已自动记录上次崩溃堆栈（纯本地保存，不会自动上传），可一键复制发给开发者排查：",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Text(
                        text = logText.take(2500),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("ChisaKeyCrashLog", logText))
                    Toast.makeText(context, "崩溃日志已复制到剪贴板", Toast.LENGTH_SHORT).show()
                }) { Text("复制崩溃日志") }
            },
            dismissButton = {
                TextButton(onClick = {
                    CrashGuard.clearLastCrashLog(context)
                    crashLogDialogText = null
                }) { Text("清除日志") }
            }
        )
    }

    availableRelease?.let { rel ->
        AlertDialog(
            onDismissRequest = { availableRelease = null },
            title = { Text("发现新版本 v${rel.latestVersion}") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "当前版本：v${rel.currentVersion} → 最新版本：v${rel.latestVersion}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = rel.releaseNotes.take(900),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    availableRelease = null
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(rel.apkDownloadUrl)))
                    }
                }) { Text("下载更新 (APK)") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        availableRelease = null
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(rel.releasePageUrl)))
                        }
                    }) { Text("查看详情") }
                    TextButton(onClick = { availableRelease = null }) { Text("稍后") }
                }
            }
        )
    }

    if (useSidebar) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { focusManager.clearFocus() })
                }
        ) {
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
                                    .size(42.dp)
                                    .clip(RoundedCornerShape(11.dp))
                            )
                            Column {
                                Text(
                                    text = "ChisaKey",
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = if (imeStatus.isDefault || imeRunning) "● 输入法已激活" else "○ 待开启输入法",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (imeStatus.isDefault || imeRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        SettingsNav.primaryEntries.forEach { nav ->
                            val selected = currentNav == nav || (currentNav == SettingsNav.APPEARANCE && nav == SettingsNav.GENERAL)
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface.copy(alpha = 0.0f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { currentNav = nav }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Image(
                                        painter = painterResource(nav.mascotRes),
                                        contentDescription = nav.label,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(28.dp)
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
                                text = "核心词库：${if (pinyinDictCount > 0) "${pinyinDictCount / 10000}万+ 词" else "就绪"}${if (extDictCount > 0) " · 扩展 +$extDictCount" else ""}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "悬浮窗${if (canOverlay) "已授权" else "未开"} · ${if (imeStatus.isDefault || imeRunning) "输入法就绪" else "待启用"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            HorizontalDivider(thickness = 0.5.dp)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "v$currentVersionName",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (checkingUpdate) "检查中..." else "检查更新 ›",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.clickable(enabled = !checkingUpdate) { triggerUpdateCheck() }
                                )
                            }
                            if (updateStatusHint.isNotEmpty()) {
                                Text(
                                    text = updateStatusHint,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }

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
                            OutlinedButton(onClick = { currentNav = SettingsNav.GENERAL }) { Text("← 返回通用设置") }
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
                    val tabletScrollState = rememberScrollState()
                    LaunchedEffect(currentNav) { tabletScrollState.scrollTo(0) }
                    Column(
                        modifier = Modifier
                            .widthIn(max = 960.dp)
                            .fillMaxWidth()
                            .verticalScroll(tabletScrollState)
                            .padding(horizontal = 24.dp, vertical = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text(
                            text = currentNav.label,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                        SettingsPageBody(
                            nav = currentNav,
                            settings = settings,
                            database = database,
                            imeStatus = imeStatus,
                            imeRunning = imeRunning,
                            canOverlay = canOverlay,
                            selectedHotspot = selectedHotspot,
                            onSelectHotspot = { selectedHotspot = it },
                            onJumpToPage = jumpToPage
                        )
                    }
                }
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { focusManager.clearFocus() })
                }
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                shadowElevation = 1.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (currentNav == SettingsNav.HOME) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Image(
                                painter = painterResource(R.drawable.chisa_mascot_avatar),
                                contentDescription = "ChisaKey",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(8.dp))
                            )
                            Text(
                                text = "ChisaKey",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = if (checkingUpdate) "检查中" else "v$currentVersionName 更新",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(enabled = !checkingUpdate) { triggerUpdateCheck() }
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                            )
                            Text(
                                text = if (imeStatus.isDefault || imeRunning) "● 已激活" else "○ 待启用",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (imeStatus.isDefault || imeRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                            )
                        }
                    } else {
                        val backTarget = if (currentNav == SettingsNav.APPEARANCE) SettingsNav.GENERAL else SettingsNav.HOME
                        val backLabel = if (currentNav == SettingsNav.APPEARANCE) "← 通用" else "← 首页"
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surface,
                                modifier = Modifier.clickable { currentNav = backTarget }
                            ) {
                                Text(
                                    text = backLabel,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                            Text(
                                text = currentNav.label,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(Modifier.width(1.dp))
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
                val phoneScrollState = rememberScrollState()
                LaunchedEffect(currentNav) { phoneScrollState.scrollTo(0) }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(phoneScrollState)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    SettingsPageBody(
                        nav = currentNav,
                        settings = settings,
                        database = database,
                        imeStatus = imeStatus,
                        imeRunning = imeRunning,
                        canOverlay = canOverlay,
                        selectedHotspot = selectedHotspot,
                        onSelectHotspot = { selectedHotspot = it },
                        onJumpToPage = jumpToPage
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsPageBody(
    nav: SettingsNav,
    settings: PadKeySettings,
    database: AppDatabase,
    imeStatus: ImeStatus,
    imeRunning: Boolean,
    canOverlay: Boolean,
    selectedHotspot: KeyboardHotspot?,
    onSelectHotspot: (KeyboardHotspot?) -> Unit,
    onJumpToPage: (String) -> Unit
) {
    when (nav) {
        SettingsNav.HOME -> SettingsHomeDashboard(
            settings = settings,
            imeStatus = imeStatus,
            imeRunning = imeRunning,
            canOverlay = canOverlay,
            selectedHotspot = selectedHotspot,
            onSelectHotspot = onSelectHotspot,
            onJumpToPage = onJumpToPage
        )
        SettingsNav.TABLET -> SettingsTabletSoftSection(settings = settings)
        SettingsNav.PHONE -> SettingsPhoneSoftSection(settings = settings)
        SettingsNav.HARDWARE -> SettingsHardwareSection(
            settings = settings,
            letterLongPressEditor = { LetterLongPressMappingEditor(letterMap = settings.letterLongPressMap) }
        )
        SettingsNav.GENERAL -> SettingsGeneralSection(
            settings = settings,
            onOpenAppearanceDialog = { onJumpToPage(SettingsNav.APPEARANCE.id) }
        )
        SettingsNav.APPEARANCE -> SettingsAppearanceSection(settings = settings)
        SettingsNav.LEXICON -> SettingsLexiconAndBackupPage(
            settings = settings,
            database = database
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsHomeDashboard(
    settings: PadKeySettings,
    imeStatus: ImeStatus,
    imeRunning: Boolean,
    canOverlay: Boolean,
    selectedHotspot: KeyboardHotspot?,
    onSelectHotspot: (KeyboardHotspot?) -> Unit,
    onJumpToPage: (String) -> Unit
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
                                        onJumpToPage(entry.targetPage)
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

    // 4. Clean 5 Device-Oriented Category Cards
    val categories = listOf(
        SettingsNav.TABLET,
        SettingsNav.PHONE,
        SettingsNav.HARDWARE,
        SettingsNav.GENERAL,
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
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsLexiconAndBackupPage(
    settings: PadKeySettings,
    database: AppDatabase
) {
    val customWords by database.userWordDao().observeCustomWords().collectAsState(initial = emptyList())
    val learnedWords by database.userWordDao().observeLearnedWords().collectAsState(initial = emptyList())
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var backupFeedback by remember { mutableStateOf("") }
    var exportSelection by remember { mutableStateOf(BackupExportSelection()) }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val payload = ChisaBackupManager.buildBackupJson(
            settings = settings,
            customWords = customWords.map { CustomWordRecord(it.code, it.word, it.weight) },
            selection = exportSelection
        )
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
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
                if (parsed.customVGroups.isNotEmpty()) {
                    CustomLexiconStore.restoreCustomVGroups(parsed.customVGroups)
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
                        backupFeedback = "恢复成功（已按文件包含项合并）：${parsed.customWords.size} 词条 · ${parsed.customKaomojis.size} 颜文 · ${parsed.customSymbols.size} 符号"
                    },
                    onFailure = { err -> backupFeedback = "恢复失败：${err.message}" }
                )
            }
        }
    }

    // 0. On-Demand Specialty Domain Dictionary Packs Store (keeps base APK <10 MB!)
    SettingsExtDictPacksCard()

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
                    label = { Text("符号集/颜文字/置顶") }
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
                        includeKaomojiAndSymbols = false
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
                        includeKaomojiAndSymbols = true
                    )
                }) { Text("仅选符号集与颜文字") }
            }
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
            HorizontalDivider(thickness = 0.5.dp)
            SettingSwitchRow(
                title = "自动忽略密码与敏感剪贴板",
                subtitle = "密码管理器复制的敏感内容不写入剪贴板历史",
                checked = settings.ignoreSensitiveClips,
                onCheckedChange = { AppPrefs.setIgnoreSensitiveClips(it) }
            )
        }
    }

    SettingsCustomVGroupsCard()

    SettingsLexiconSection(
        database = database,
        customWords = customWords,
        learnedWords = learnedWords
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsCustomVGroupsCard() {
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
private fun SettingsExtDictPacksCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val statuses by ExtensionDictManager.packStatuses.collectAsState()
    val totalExtWords by ExtensionDictManager.totalActiveWords.collectAsState()
    var selectedCategory by remember { mutableStateOf("全部") }
    var busyPackId by remember { mutableStateOf<String?>(null) }
    var statusMsg by remember { mutableStateOf("") }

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
            withContext(Dispatchers.Main) {
                busyPackId = null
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
