package com.padkeyext.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.padkeyext.R
import com.padkeyext.data.db.AppDatabase
import com.padkeyext.data.pinyin.ExtensionDictManager
import com.padkeyext.data.pinyin.PinyinDictIndex
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.AppReleaseInfo
import com.padkeyext.data.prefs.AppUpdateChecker
import com.padkeyext.data.prefs.CrashGuard
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.symbol.CustomLexiconStore
import com.padkeyext.data.symbol.SymbolAssetsIndex
import com.padkeyext.ime.PadKeyImeService
import com.padkeyext.ui.theme.PadKeyExtTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class SettingsNav(
    val id: String,
    @DrawableRes val mascotRes: Int,
    val label: String,
    val subtitle: String,
    val showInPrimaryNav: Boolean = true
) {
    HOME("home", R.drawable.chisa_mascot_sparkle, "首页", "演练场 · 搜索 · 点哪改哪"),
    PINYIN("pinyin", R.drawable.chisa_nav_pinyin, "输入与候选", "双拼 · 英文 · 模糊音 · 联想 · 学习"),
    LAYOUT("layout", R.drawable.chisa_nav_layout, "软键盘布局", "竖/横屏预览 · 分体 · 数字行 · 垫高 · 底行"),
    GESTURES("gestures", R.drawable.chisa_nav_gestures, "按键与手势", "上滑 · 长按 · 退格 · 滑移光标 · 震动"),
    SYMBOLS("symbols", R.drawable.chisa_nav_symbols, "符号与表情", "联想白名单 · 分类拖拽排序 · 颜文字 · Emoji · V模式"),
    APPEARANCE("appearance", R.drawable.chisa_nav_appearance, "外观与主题", "主题 · 日夜配对 · 配色 · 工具栏"),
    HARDWARE("hardware", R.drawable.chisa_nav_hardware, "外接键盘", "候选大小 · 软键盘策略 · 热键 · 屏蔽"),
    CLIPBOARD("clipboard", R.drawable.chisa_nav_clipboard, "剪贴板与排版", "粘贴胶囊 · 隐私清理 · 智能标点 · 空格排版"),
    LEXICON("lexicon", R.drawable.chisa_nav_lexicon, "词库与备份", "云同步 · 扩展词库 · 自定义词条 · 学习词 · 备份");

    companion object {
        val primaryEntries: List<SettingsNav> = entries.filter { it.showInPrimaryNav }

        fun fromId(id: String?): SettingsNav = when (id) {
            "general" -> PINYIN
            "keyboard", "tablet", "phone" -> LAYOUT
            "symbol", "symbols" -> SYMBOLS
            else -> entries.firstOrNull { it.id == id } ?: HOME
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppPrefs.init(applicationContext)
        com.padkeyext.AppContainer.current.customLexiconStore.init(applicationContext)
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

    val container = remember { com.padkeyext.AppContainer.current }
    val database = remember { AppDatabase.getInstance(context) }
    val settings by AppPrefs.settings.collectAsState()
    val imeRunning by PadKeyImeService.isImeRunning.collectAsState()
    val pinyinDictCount by container.pinyinDictIndex.loadedCount.collectAsState()
    val extDictCount by container.extensionDictManager.totalActiveWords.collectAsState()
    val shellScope = rememberCoroutineScope()

    val currentVersionName = remember(context) {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.8.0" }
            .getOrDefault("1.8.0")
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
        updateStatusHint = "正在通过国内加速节点检查更新..."
        shellScope.launch {
            val res = container.appUpdateChecker.checkLatestRelease(currentVersionName)
            checkingUpdate = false
            res.fold(
                onSuccess = { info ->
                    val via = if (info.sourceLabel.isNotBlank()) " · ${info.sourceLabel}" else ""
                    if (info.hasUpdate) {
                        availableRelease = info
                        updateStatusHint = "发现新版本 v${info.latestVersion}$via"
                    } else {
                        updateStatusHint = "已是最新版本 (v${info.currentVersion})$via"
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
    var sectionHighlight by remember { mutableStateOf<SettingsSectionHighlight?>(null) }
    var highlightNonce by remember { mutableIntStateOf(0) }
    var canOverlay by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var imeStatus by remember { mutableStateOf(checkImeStatus(context)) }

    BackHandler(enabled = !useSidebar && currentNav != SettingsNav.HOME) {
        sectionHighlight = null
        currentNav = SettingsNav.HOME
    }

    // Lightweight startup: only load zero-GC mmap PinyinDictIndex (<2ms, 0 MB JVM heap) and enabled ext dicts.
    // Never eagerly load 280K Japanese / 196K English JVM objects in Settings Activity to avoid phone OOM/jank!
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            container.mirrorRouter.init(context)
            container.cloudSyncManager.init(context)
            container.cloudSyncManager.triggerAutoSyncIfDue(context, database)
            container.pinyinDictIndex.ensureLoaded(context)
            container.extensionDictManager.init(context)
            container.externalGramManager.init(context)
        }
    }
    LaunchedEffect(currentNav) {
        if (currentNav == SettingsNav.SYMBOLS || currentNav == SettingsNav.LEXICON) {
            withContext(Dispatchers.IO) {
                container.symbolAssetsIndex.ensureLoaded(context)
                container.symbolPackManager.init(context)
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

    val jumpToPage: (String) -> Unit = { id ->
        sectionHighlight = null
        currentNav = SettingsNav.fromId(id)
    }
    val jumpToSection: (String, String?) -> Unit = { id, sectionKey ->
        currentNav = SettingsNav.fromId(id)
        sectionHighlight = sectionKey?.let {
            highlightNonce += 1
            SettingsSectionHighlight(sectionKey = it, nonce = highlightNonce)
        }
    }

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
        val primaryMirror = rel.mirrorApkDownloadUrl.ifBlank { rel.apkDownloadUrl }
        val backupMirror = rel.backupMirrorApkUrl.ifBlank { rel.apkDownloadUrl }
        AlertDialog(
            onDismissRequest = { availableRelease = null },
            title = { Text("发现新版本 v${rel.latestVersion}") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "当前版本：v${rel.currentVersion} → 最新版本：v${rel.latestVersion}" +
                            if (rel.sourceLabel.isNotBlank()) "（${rel.sourceLabel}）" else "",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = rel.releaseNotes.take(900),
                        style = MaterialTheme.typography.bodySmall
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        OutlinedButton(onClick = {
                            availableRelease = null
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(backupMirror)))
                            }
                        }) { Text("备用镜像 (EdgeOne)") }
                        OutlinedButton(onClick = {
                            availableRelease = null
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(rel.apkDownloadUrl)))
                            }
                        }) { Text("GitHub 直连") }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    availableRelease = null
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(primaryMirror)))
                    }
                }) { Text("国内镜像下载 (免代理)") }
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
                        .padding(horizontal = 13.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Image(
                            painter = painterResource(R.drawable.chisa_mascot_avatar),
                            contentDescription = "ChisaKey",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(10.dp))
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

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        SettingsNav.primaryEntries.forEach { nav ->
                            val selected = currentNav == nav
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface.copy(alpha = 0.0f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        sectionHighlight = null
                                        currentNav = nav
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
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
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = nav.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = nav.subtitle,
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = if (selected) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "核心词库：${if (pinyinDictCount > 0) "${pinyinDictCount / 10000}万+ 词" else "就绪"}${if (extDictCount > 0) " · 扩展 +$extDictCount" else ""}",
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "悬浮窗${if (canOverlay) "已授权" else "未开"} · ${if (imeStatus.isDefault || imeRunning) "输入法就绪" else "待启用"}",
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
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
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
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
                        CompositionLocalProvider(LocalSettingsSectionHighlight provides sectionHighlight) {
                            SettingsPageBody(
                                nav = currentNav,
                                settings = settings,
                                database = database,
                                imeStatus = imeStatus,
                                imeRunning = imeRunning,
                                canOverlay = canOverlay,
                                selectedHotspot = selectedHotspot,
                                onSelectHotspot = { selectedHotspot = it },
                                onJumpToPage = jumpToPage,
                                onJumpToSection = jumpToSection
                            )
                        }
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
                        val backTarget = SettingsNav.HOME
                        val backLabel = "← 首页"
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surface,
                                modifier = Modifier.clickable {
                                    sectionHighlight = null
                                    currentNav = backTarget
                                }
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
                    CompositionLocalProvider(LocalSettingsSectionHighlight provides sectionHighlight) {
                        SettingsPageBody(
                            nav = currentNav,
                            settings = settings,
                            database = database,
                            imeStatus = imeStatus,
                            imeRunning = imeRunning,
                            canOverlay = canOverlay,
                            selectedHotspot = selectedHotspot,
                            onSelectHotspot = { selectedHotspot = it },
                            onJumpToPage = jumpToPage,
                            onJumpToSection = jumpToSection
                        )
                    }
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
    onJumpToPage: (String) -> Unit,
    onJumpToSection: (String, String?) -> Unit = { page, _ -> onJumpToPage(page) }
) {
    when (nav) {
        SettingsNav.HOME -> SettingsHomeDashboard(
            settings = settings,
            imeStatus = imeStatus,
            imeRunning = imeRunning,
            canOverlay = canOverlay,
            selectedHotspot = selectedHotspot,
            onSelectHotspot = onSelectHotspot,
            onJumpToPage = onJumpToPage,
            onJumpToSection = onJumpToSection
        )
        SettingsNav.PINYIN -> SettingsPinyinAndCandidateSection(settings, database)
        SettingsNav.LAYOUT -> SettingsSoftKeyboardLayoutSection(settings)
        SettingsNav.GESTURES -> SettingsSoftKeyboardGesturesSection(settings)
        SettingsNav.SYMBOLS -> SettingsSymbolsSection(settings, database)
        SettingsNav.HARDWARE -> SettingsHardwareSection(
            settings = settings,
            letterLongPressEditor = { LetterLongPressMappingEditor(letterMap = settings.letterLongPressMap) }
        )
        SettingsNav.CLIPBOARD -> SettingsClipboardAndFormattingSection(settings, database)
        SettingsNav.APPEARANCE -> SettingsAppearanceSection(settings = settings)
        SettingsNav.LEXICON -> SettingsLexiconAndBackupPage(
            settings = settings,
            database = database
        )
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


internal data class ImeStatus(val isEnabled: Boolean, val isDefault: Boolean)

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
