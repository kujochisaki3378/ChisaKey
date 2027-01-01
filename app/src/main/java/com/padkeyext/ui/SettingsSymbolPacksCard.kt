package com.padkeyext.ui

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.sp
import com.padkeyext.data.symbol.SymbolPackManager
import com.padkeyext.data.symbol.SymbolPackSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * On-demand Emoji, Kaomoji, and Pro Symbol extension pack downloader card inside SYMBOLS settings.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsSymbolPacksCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val packManager = remember { com.padkeyext.AppContainer.current.symbolPackManager }
    val statuses by packManager.packStatuses.collectAsState()
    val activeTotal by packManager.totalInstalledActive.collectAsState()

    var busyPackId by remember { mutableStateOf<String?>(null) }
    var statusMessage by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            packManager.init(context)
        }
    }

    fun installOne(spec: SymbolPackSpec) {
        if (busyPackId != null) return
        busyPackId = spec.id
        statusMessage = "正在通过国内 CDN 下载「${spec.title}」..."
        scope.launch {
            val res = packManager.downloadAndInstallPack(context, spec)
            busyPackId = null
            res.fold(
                onSuccess = { count ->
                    statusMessage = "已安装「${spec.title}」（$count 条，已自动同步至符号面板与 V 模式）"
                    Toast.makeText(context, "已安装 ${spec.title}（$count 条）", Toast.LENGTH_SHORT).show()
                },
                onFailure = { err ->
                    statusMessage = "下载「${spec.title}」失败：${err.message ?: "网络异常"}"
                }
            )
        }
    }

    val allDownloaded = packManager.catalog.all { statuses[it.id]?.downloaded == true }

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
                        text = "Emoji 与符号扩展包（按需下载）",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (activeTotal > 0) {
                            "当前已启用扩展条目：$activeTotal 条 · 自动融入表情/颜文字/符号面板、V 模式与拼音联想"
                        } else {
                            "不占安装包体积，走国内 CDN 免代理直下（全套仅 ~49 KB），安装即生效"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (activeTotal > 0) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
                if (!allDownloaded && busyPackId == null) {
                    OutlinedButton(onClick = {
                        scope.launch {
                            var okCount = 0
                            var failMsg = ""
                            for (spec in packManager.catalog) {
                                if (statuses[spec.id]?.downloaded == true) continue
                                busyPackId = spec.id
                                statusMessage = "正在下载「${spec.title}」..."
                                val res = packManager.downloadAndInstallPack(context, spec)
                                res.onSuccess { okCount++ }.onFailure { failMsg = it.message ?: "网络异常" }
                            }
                            busyPackId = null
                            statusMessage = if (failMsg.isEmpty()) {
                                "已全部安装完成（本次新增 $okCount 个扩展包）"
                            } else {
                                "已安装 $okCount 个扩展包，部分失败：$failMsg"
                            }
                        }
                    }) {
                        Text("全部下载")
                    }
                }
            }

            if (busyPackId != null) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                packManager.catalog.forEach { spec ->
                    val st = statuses[spec.id]
                    val downloaded = st?.downloaded == true
                    val enabled = st?.enabled == true
                    val isBusy = busyPackId == spec.id

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            width = if (enabled) 1.1.dp else 0.7.dp,
                            color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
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
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = spec.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(5.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f)
                                    ) {
                                        Text(
                                            text = "${spec.badge} · ${spec.sizeHint}",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = spec.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (downloaded) {
                                    Text(
                                        text = if (enabled) {
                                            "已启用（${st?.itemCount ?: 0} 条生效中）"
                                        } else {
                                            "已下载（已暂停 · ${st?.itemCount ?: 0} 条）"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            if (downloaded) {
                                Column(horizontalAlignment = Alignment.End) {
                                    Switch(
                                        checked = enabled,
                                        enabled = busyPackId == null,
                                        onCheckedChange = { checked ->
                                            scope.launch(Dispatchers.IO) {
                                                packManager.setPackEnabled(context, spec.id, checked)
                                            }
                                            statusMessage = if (checked) {
                                                "已启用「${spec.title}」"
                                            } else {
                                                "已暂停「${spec.title}」"
                                            }
                                        }
                                    )
                                    TextButton(
                                        enabled = busyPackId == null,
                                        onClick = {
                                            scope.launch(Dispatchers.IO) {
                                                packManager.deletePack(context, spec.id)
                                            }
                                            statusMessage = "已删除「${spec.title}」"
                                        }
                                    ) {
                                        Text("删除", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                                    }
                                }
                            } else {
                                Button(
                                    enabled = busyPackId == null,
                                    onClick = { installOne(spec) }
                                ) {
                                    Text(if (isBusy) "下载中" else "下载")
                                }
                            }
                        }
                    }
                }
            }

            if (statusMessage.isNotEmpty()) {
                Text(
                    text = statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}
