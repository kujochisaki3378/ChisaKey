package com.padkeyext.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.unit.dp
import com.padkeyext.data.pinyin.ExternalGramManager
import com.padkeyext.data.pinyin.ExternalLmPackSpec
import com.padkeyext.data.prefs.GithubMirrorRouter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsExternalGramCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by ExternalGramManager.state.collectAsState()
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var pendingDownloadSpec by remember { mutableStateOf<ExternalLmPackSpec?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showMirrorDialog by remember { mutableStateOf(false) }
    var customMirrorInput by remember { mutableStateOf(GithubMirrorRouter.getCustomMirrorPrefix()) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            GithubMirrorRouter.init(context)
            ExternalGramManager.init(context)
        }
        customMirrorInput = GithubMirrorRouter.getCustomMirrorPrefix()
    }

    val importLmLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        activeJob?.cancel()
        activeJob = scope.launch {
            val (name, size) = withContext(Dispatchers.IO) { queryUriMeta(context, uri) }
            val res = withContext(Dispatchers.IO) {
                val input = context.contentResolver.openInputStream(uri)
                    ?: return@withContext Result.failure<Unit>(IllegalStateException("无法打开所选文件"))
                input.use { stream ->
                    ExternalGramManager.importFromStream(context, stream, name, size)
                }
            }
            res.onSuccess {
                Toast.makeText(context, "导入成功（已复制到应用内部，原下载目录文件可自行删除）", Toast.LENGTH_LONG).show()
            }
        }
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
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "高阶语言模型（Binary Fuse / Rime .gram）",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = when {
                            state.installed && state.enabled ->
                                "已启用：${state.displayName}（${ExternalGramManager.formatMb(state.fileSizeBytes)} · 零 GC mmap 生效中）"
                            state.installed ->
                                "已安装未启用：${state.displayName}（当前回退内置 22.4 MB Binary Fuse 模型）"
                            else ->
                                "当前内置：22.4 MB Binary Fuse 16（1,038 万条搭配）· 按需挂载更大模型可进一步强化长句与口语"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.installed && state.enabled) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
                if (state.installed && !state.isBusy) {
                    Switch(
                        checked = state.enabled,
                        onCheckedChange = { checked ->
                            scope.launch(Dispatchers.IO) {
                                ExternalGramManager.setEnabled(context, checked)
                            }
                        }
                    )
                }
            }

            if (state.isBusy) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = state.busyAction.ifEmpty { "正在处理语言模型..." },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium
                    )
                    if (state.totalBytes > 0L) {
                        val fraction = (state.progressBytes.toFloat() / state.totalBytes.toFloat()).coerceIn(0f, 1f)
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier.fillMaxWidth()
                        )
                        val pct = (fraction * 100f).toInt()
                        Text(
                            text = "${ExternalGramManager.formatMb(state.progressBytes)} / ${ExternalGramManager.formatMb(state.totalBytes)} ($pct%)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    OutlinedButton(onClick = { activeJob?.cancel() }) {
                        Text("暂停 / 取消")
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExternalGramManager.catalog.forEach { spec ->
                        val isCurrentPack = state.installed && state.installedPackId == spec.id
                        val hasPartial = state.partialPackId == spec.id && state.partialBytes > 0L
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(
                                width = if (isCurrentPack) 1.2.dp else 0.7.dp,
                                color = if (isCurrentPack) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                            )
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
                                        text = "${spec.title} · ${spec.badge}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = spec.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (isCurrentPack) {
                                        Text(
                                            text = if (state.enabled) "当前已挂载生效" else "已下载（已暂停）",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    } else if (hasPartial) {
                                        Text(
                                            text = "已缓存 ${ExternalGramManager.formatMb(state.partialBytes)}，点击继续断点续传",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                if (isCurrentPack) {
                                    TextButton(onClick = { showDeleteConfirm = true }) {
                                        Text("卸载", color = MaterialTheme.colorScheme.error)
                                    }
                                } else {
                                    Button(onClick = { pendingDownloadSpec = spec }) {
                                        Text(if (hasPartial) "续传" else "下载")
                                    }
                                }
                            }
                        }
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(onClick = { importLmLauncher.launch(arrayOf("*/*")) }) {
                        Text(if (state.installed) "导入替换本地 .ckbf / .gram" else "本地导入 .ckbf / .gram")
                    }
                    OutlinedButton(onClick = {
                        customMirrorInput = GithubMirrorRouter.getCustomMirrorPrefix()
                        showMirrorDialog = true
                    }) {
                        Text(if (customMirrorInput.isNotBlank()) "镜像源（已自定义）" else "国内镜像源设置")
                    }
                    if (state.installed && ExternalGramManager.catalog.none { it.id == state.installedPackId }) {
                        TextButton(onClick = { showDeleteConfirm = true }) {
                            Text("卸载删除", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }

            Text(
                text = "语料源自 amzxyz/rime-wanxiang-data（CC-BY-4.0）· 自动免代理国内多节点轮询 + HTTP 断点续传",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (state.statusMessage.isNotEmpty()) {
                Text(
                    text = state.statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }

    pendingDownloadSpec?.let { spec ->
        val hasPartial = state.partialPackId == spec.id && state.partialBytes > 0L
        AlertDialog(
            onDismissRequest = { pendingDownloadSpec = null },
            title = { Text(if (hasPartial) "继续下载「${spec.title}」？" else "下载「${spec.title}」？") },
            text = {
                Text(
                    "${spec.description}\n\n" +
                        "• 语料遵循 CC-BY-4.0 协议，自动优先走国内镜像源\n" +
                        "• 支持断点续传，中途取消不丢进度\n" +
                        "• 运行时按页只读 mmap 零 GC，随时可暂停或卸载回退内置 22.4 MB 模型"
                )
            },
            confirmButton = {
                Button(onClick = {
                    val target = spec
                    pendingDownloadSpec = null
                    activeJob?.cancel()
                    activeJob = scope.launch {
                        val res = ExternalGramManager.downloadPack(context, target)
                        res.onSuccess {
                            Toast.makeText(context, "「${target.title}」已生效", Toast.LENGTH_SHORT).show()
                        }
                    }
                }) { Text(if (hasPartial) "继续续传" else "开始下载") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDownloadSpec = null }) { Text("取消") }
            }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("卸载外挂语言模型？") },
            text = {
                Text(
                    String.format(
                        Locale.US,
                        "将删除 ChisaKey 内部保存的 %s（释放 %s 存储空间），并立即回退至内置 22.4 MB Binary Fuse 语言模型。（不影响手机「下载」目录中的原文件）",
                        state.displayName.ifEmpty { "外挂模型" },
                        ExternalGramManager.formatMb(state.fileSizeBytes)
                    )
                )
            },
            confirmButton = {
                Button(onClick = {
                    showDeleteConfirm = false
                    scope.launch(Dispatchers.IO) {
                        ExternalGramManager.deleteInstalled(context)
                    }
                }) { Text("卸载删除") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("取消") }
            }
        )
    }

    if (showMirrorDialog) {
        AlertDialog(
            onDismissRequest = { showMirrorDialog = false },
            title = { Text("免代理下载镜像源") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "默认自动按序尝试免代理国内节点：\n• 模型/APK：gh-proxy.org → EdgeOne → gh-proxy.com → ghproxy.net\n• 词库/符号包/更新检查：Gcore / jsDelivr / Fastly CDN\n\n如有自建反代/Cloudflare Worker，可填在下方作为最优先节点（留空则使用默认多节点）：",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = customMirrorInput,
                        onValueChange = { customMirrorInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("自定义加速前缀（可选）") },
                        placeholder = { Text("例如 https://gh-proxy.org/") }
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    GithubMirrorRouter.setCustomMirrorPrefix(context, customMirrorInput)
                    customMirrorInput = GithubMirrorRouter.getCustomMirrorPrefix()
                    showMirrorDialog = false
                    Toast.makeText(
                        context,
                        if (customMirrorInput.isNotBlank()) "已保存自定义镜像前缀" else "已恢复默认国内多节点",
                        Toast.LENGTH_SHORT
                    ).show()
                }) { Text("保存") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (customMirrorInput.isNotBlank()) {
                        TextButton(onClick = {
                            customMirrorInput = ""
                            GithubMirrorRouter.setCustomMirrorPrefix(context, "")
                            showMirrorDialog = false
                            Toast.makeText(context, "已清空自定义镜像，恢复默认节点", Toast.LENGTH_SHORT).show()
                        }) { Text("清空") }
                    }
                    TextButton(onClick = { showMirrorDialog = false }) { Text("取消") }
                }
            }
        )
    }
}

private fun queryUriMeta(context: Context, uri: Uri): Pair<String, Long> {
    var name = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "custom.ckbf"
    var size = -1L
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nIdx >= 0 && !c.isNull(nIdx)) {
                    c.getString(nIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
                }
                val sIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (sIdx >= 0 && !c.isNull(sIdx)) {
                    size = c.getLong(sIdx)
                }
            }
        }
    }
    return name to size
}
