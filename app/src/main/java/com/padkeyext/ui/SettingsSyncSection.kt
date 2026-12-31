package com.padkeyext.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.padkeyext.data.db.AppDatabase
import com.padkeyext.data.sync.CloudSyncManager
import com.padkeyext.data.sync.CloudSyncStatus
import com.padkeyext.data.sync.SyncDeviceFormFactor
import com.padkeyext.data.sync.SyncRollbackEntry
import com.padkeyext.data.sync.WebDavPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsCloudSyncCard(
    database: AppDatabase
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val uiState by CloudSyncManager.uiState.collectAsState()

    var preset by remember { mutableStateOf(uiState.preset) }
    var baseUrl by remember { mutableStateOf(uiState.baseUrl) }
    var remoteDir by remember { mutableStateOf(uiState.remoteDir) }
    var username by remember { mutableStateOf(uiState.username) }
    var password by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var showPassphrase by remember { mutableStateOf(false) }
    var showJianguoyunGuide by remember { mutableStateOf(false) }
    var showConfigForm by remember { mutableStateOf(false) }
    var showRollbackHistory by remember { mutableStateOf(false) }
    var pendingRollbackEntry by remember { mutableStateOf<SyncRollbackEntry?>(null) }
    var hydrated by remember { mutableStateOf(false) }
    var localFeedback by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        val (loaded, savedPwd, savedPass) = withContext(Dispatchers.IO) {
            val st = CloudSyncManager.init(context)
            Triple(
                st,
                CloudSyncManager.readSavedWebDavPassword(context),
                CloudSyncManager.readSavedPassphrase(context)
            )
        }
        preset = loaded.preset
        baseUrl = loaded.baseUrl
        remoteDir = loaded.remoteDir
        username = loaded.username
        password = savedPwd
        passphrase = savedPass
        showConfigForm = !loaded.enabled || loaded.username.isBlank()
        hydrated = true
    }

    val isBusy = uiState.status != CloudSyncStatus.IDLE
    val isJianguoyun = preset == WebDavPreset.JIANGUOYUN || baseUrl.contains("jianguoyun.com", ignoreCase = true)
    val formFactorLabel = if (uiState.formFactor == SyncDeviceFormFactor.TABLET) "平板" else "手机"

    fun persistDraft(enableSync: Boolean? = null) {
        CloudSyncManager.updateConfiguration(
            context = context,
            enabled = enableSync,
            preset = preset,
            baseUrl = baseUrl,
            remoteDir = remoteDir,
            username = username,
            password = password,
            passphrase = passphrase
        )
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.58f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Header & Status Overview
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "多端云同步（WebDAV）",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "本机形态：$formFactorLabel · ${uiState.deviceName.ifBlank { "当前设备" }}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        text = formFactorLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            // Last sync status banner
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val lastTimeText = if (uiState.lastSyncedAtMs > 0L) {
                        formatSyncTimestamp(uiState.lastSyncedAtMs)
                    } else {
                        "尚未同步"
                    }
                    Text(
                        text = "上次同步：$lastTimeText",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val summary = localFeedback.ifEmpty { uiState.lastResultSummary }
                    if (summary.isNotEmpty()) {
                        val isError = uiState.lastResultSuccess == false && localFeedback.isEmpty()
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                        )
                    }
                    if (uiState.knownDevices.isNotEmpty()) {
                        HorizontalDivider(thickness = 0.5.dp)
                        Text(
                            text = "已发现同步设备（${uiState.knownDevices.size}）",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            uiState.knownDevices.forEach { dev ->
                                val tag = if (dev.formFactor == SyncDeviceFormFactor.TABLET) "平板" else "手机"
                                val selfMark = if (dev.deviceId == uiState.deviceId) "（本机）" else ""
                                val devTime = if (dev.lastSyncedAt > 0L) formatSyncTimestamp(dev.lastSyncedAt) else ""
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                                ) {
                                    Text(
                                        text = "$tag · ${dev.deviceName}$selfMark${if (devTime.isNotEmpty()) " · $devTime" else ""}",
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. Toggleable WebDAV Connection Form
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showConfigForm = !showConfigForm },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "WebDAV 服务器与加密配置",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = if (showConfigForm) "收起 ▲" else "展开编辑 ▼",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            if (showConfigForm && hydrated) {
                // Provider Presets
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    WebDavPreset.entries.forEach { item ->
                        FilterChip(
                            selected = preset == item,
                            onClick = {
                                preset = item
                                if (item == WebDavPreset.JIANGUOYUN) {
                                    baseUrl = WebDavPreset.JIANGUOYUN.defaultBaseUrl
                                } else if (item == WebDavPreset.NEXTCLOUD && baseUrl == WebDavPreset.JIANGUOYUN.defaultBaseUrl) {
                                    baseUrl = ""
                                }
                                persistDraft()
                            },
                            label = { Text(item.displayName) }
                        )
                    }
                }

                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("WebDAV 服务器地址") },
                    placeholder = {
                        Text(
                            when (preset) {
                                WebDavPreset.JIANGUOYUN -> WebDavPreset.JIANGUOYUN.defaultBaseUrl
                                WebDavPreset.NEXTCLOUD -> "https://你的域名/remote.php/dav/files/用户名/"
                                WebDavPreset.CUSTOM -> "https://... 或局域网 http://192.168.x.x:5244/dav/"
                            }
                        )
                    }
                )

                OutlinedTextField(
                    value = remoteDir,
                    onValueChange = { remoteDir = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("云端同步目录（默认 ChisaKeySync）") }
                )

                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(if (isJianguoyun) "坚果云账号（邮箱）" else "WebDAV 账号") }
                )

                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    label = {
                        Text(if (isJianguoyun) "坚果云应用密码（非登录密码）" else "WebDAV 密码")
                    },
                    trailingIcon = {
                        TextButton(onClick = { showPassword = !showPassword }) {
                            Text(if (showPassword) "隐藏" else "显示")
                        }
                    }
                )

                if (isJianguoyun) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showJianguoyunGuide = !showJianguoyunGuide },
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "30 秒获取坚果云应用密码步骤",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                Text(
                                    text = if (showJianguoyunGuide) "收起" else "展开",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            if (showJianguoyunGuide) {
                                Text(
                                    text = "在坚果云客户端（手机或电脑 App）登录后进入『设置 → 第三方应用管理』生成应用密码，填入 ChisaKey 即可（生成并填完后无需常驻坚果云客户端，甚至可卸载）。\n" +
                                        "提示：请勿填写账号登录密码，否则会返回 401 认证失败。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    visualTransformation = if (showPassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                    label = { Text("端到端加密口令（可选，AES-256-GCM）") },
                    supportingText = {
                        Text("两台设备填写同一口令即可端到端加密，网盘侧全密文不可读；留空则仅 GZIP 压缩。")
                    },
                    trailingIcon = {
                        TextButton(onClick = { showPassphrase = !showPassphrase }) {
                            Text(if (showPassphrase) "隐藏" else "显示")
                        }
                    }
                )
            }

            // 3. Sync Scope Selection Chips
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "同步内容范围",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val sc = uiState.scope
                    FilterChip(
                        selected = sc.includeCustomWords,
                        onClick = {
                            CloudSyncManager.updateConfiguration(
                                context = context,
                                scope = sc.copy(includeCustomWords = !sc.includeCustomWords)
                            )
                        },
                        label = { Text("自定义词库") }
                    )
                    FilterChip(
                        selected = sc.includeSymbolsAndKaomoji,
                        onClick = {
                            CloudSyncManager.updateConfiguration(
                                context = context,
                                scope = sc.copy(includeSymbolsAndKaomoji = !sc.includeSymbolsAndKaomoji)
                            )
                        },
                        label = { Text("符号/颜文字/Emoji/V分组") }
                    )
                    FilterChip(
                        selected = sc.includeLearningHabits,
                        onClick = {
                            CloudSyncManager.updateConfiguration(
                                context = context,
                                scope = sc.copy(includeLearningHabits = !sc.includeLearningHabits)
                            )
                        },
                        label = { Text("输入学习习惯") }
                    )
                    FilterChip(
                        selected = sc.includeGeneralSettings,
                        onClick = {
                            CloudSyncManager.updateConfiguration(
                                context = context,
                                scope = sc.copy(includeGeneralSettings = !sc.includeGeneralSettings)
                            )
                        },
                        label = { Text("通用输入设置") }
                    )
                    FilterChip(
                        selected = sc.includeSameFormFactorLayout,
                        onClick = {
                            CloudSyncManager.updateConfiguration(
                                context = context,
                                scope = sc.copy(includeSameFormFactorLayout = !sc.includeSameFormFactorLayout)
                            )
                        },
                        label = { Text("同形态键盘布局（仅$formFactorLabel）") }
                    )
                }
                Text(
                    text = "隐私与隔离：手机与平板布局严格隔离互不覆盖；剪贴板历史与触控热区永不上传。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // 4. Auto Sync Switches
            HorizontalDivider(thickness = 0.5.dp)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("自动静默同步（每 6 小时）", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text(
                        text = "仅在打开设置或收起键盘空闲时低频检查，不阻塞打字",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = uiState.autoSyncEnabled,
                    onCheckedChange = { checked ->
                        persistDraft(enableSync = if (checked) true else uiState.enabled)
                        CloudSyncManager.updateConfiguration(context = context, autoSyncEnabled = checked)
                    }
                )
            }
            if (uiState.autoSyncEnabled) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("仅在 Wi-Fi 网络下自动同步", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = uiState.autoSyncWifiOnly,
                        onCheckedChange = { checked ->
                            CloudSyncManager.updateConfiguration(context = context, autoSyncWifiOnly = checked)
                        }
                    )
                }
            }

            // 5. Action Buttons
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    enabled = !isBusy,
                    onClick = {
                        localFeedback = ""
                        persistDraft(enableSync = true)
                        coroutineScope.launch {
                            val res = CloudSyncManager.testConnection(
                                context = context,
                                baseUrl = baseUrl,
                                remoteDir = remoteDir,
                                username = username,
                                password = password
                            )
                            localFeedback = res.fold(
                                onSuccess = { "WebDAV 连接测试成功，可以开始同步" },
                                onFailure = { it.message ?: "连接失败，请检查配置" }
                            )
                        }
                    }
                ) {
                    if (uiState.status == CloudSyncStatus.TESTING) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("测试中...")
                    } else {
                        Text("测试连接")
                    }
                }

                Button(
                    enabled = !isBusy,
                    onClick = {
                        localFeedback = ""
                        persistDraft(enableSync = true)
                        coroutineScope.launch {
                            val runRes = CloudSyncManager.syncNow(context, database)
                            if (runRes.success) {
                                localFeedback = ""
                            } else {
                                localFeedback = runRes.errorMessage ?: "同步失败，请稍后重试"
                            }
                        }
                    }
                ) {
                    if (uiState.status == CloudSyncStatus.SYNCING) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("同步中...")
                    } else {
                        Text("立即同步")
                    }
                }
            }

            // 6. Collapsible Local Rollback History
            HorizontalDivider(thickness = 0.5.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showRollbackHistory = !showRollbackHistory },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "本地回滚历史（最近 ${uiState.rollbackSnapshots.size} 份）",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = if (showRollbackHistory) "收起 ▲" else "展开 ▼",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            if (showRollbackHistory) {
                if (uiState.rollbackSnapshots.isEmpty()) {
                    Text(
                        text = "暂无本地快照。每次同步引发数据变更前会自动留档，最多滚动保留 10 份。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        uiState.rollbackSnapshots.forEach { entry ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text(
                                                text = formatRollbackTimestamp(entry.createdAtMs),
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                                            ) {
                                                Text(
                                                    text = entry.reason,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                            Text(
                                                text = formatSnapshotSizeKb(entry.sizeBytes),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Text(
                                            text = entry.changeSummary,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                        TextButton(
                                            enabled = !isBusy,
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                            onClick = { pendingRollbackEntry = entry }
                                        ) {
                                            Text("恢复")
                                        }
                                        TextButton(
                                            enabled = !isBusy,
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                            onClick = {
                                                coroutineScope.launch {
                                                    CloudSyncManager.deleteRollbackSnapshot(context, entry.id)
                                                }
                                            }
                                        ) {
                                            Text("删除", color = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val confirmTarget = pendingRollbackEntry
    if (confirmTarget != null) {
        AlertDialog(
            onDismissRequest = { pendingRollbackEntry = null },
            title = { Text("确认恢复该本地快照？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "时间：${formatRollbackTimestamp(confirmTarget.createdAtMs)}（${confirmTarget.reason}）",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "变更摘要：${confirmTarget.changeSummary}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "恢复前会自动将当前本机状态存为一条「回滚前自动备份」快照（支持反悔）。恢复完成后，可点击「立即同步」同步至其他设备。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = !isBusy,
                    onClick = {
                        val targetId = confirmTarget.id
                        pendingRollbackEntry = null
                        localFeedback = ""
                        coroutineScope.launch {
                            val res = CloudSyncManager.rollbackToSnapshot(context, database, targetId)
                            res.onFailure { err ->
                                localFeedback = err.message ?: "恢复本地快照失败，请稍后重试"
                            }
                        }
                    }
                ) {
                    Text("确认恢复")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRollbackEntry = null }) {
                    Text("取消")
                }
            }
        )
    }
}

private fun formatSyncTimestamp(epochMs: Long): String {
    if (epochMs <= 0L) return "尚未同步"
    return SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(epochMs))
}

private fun formatRollbackTimestamp(epochMs: Long): String {
    if (epochMs <= 0L) return "未知时间"
    return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(epochMs))
}

private fun formatSnapshotSizeKb(sizeBytes: Long): String {
    if (sizeBytes <= 0L) return "0 KB"
    val kb = sizeBytes / 1024.0
    return if (kb < 1.0) "< 1 KB" else String.format(Locale.US, "%.1f KB", kb)
}
