package com.padkeyext.data.pinyin

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

data class ExternalLmPackSpec(
    val id: String,
    val title: String,
    val badge: String,
    val description: String,
    val fileName: String,
    val url: String,
    val approxBytes: Long,
    val minFreeSpaceBytes: Long
)

data class ExternalGramState(
    val installed: Boolean = false,
    val enabled: Boolean = false,
    val installedPackId: String = "",
    val displayName: String = "",
    val fileSizeBytes: Long = 0L,
    val entryCount: Int = 0,
    val isBusy: Boolean = false,
    val busyPackId: String = "",
    val busyAction: String = "",
    val progressBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val partialPackId: String = "",
    val partialBytes: Long = 0L,
    val statusMessage: String = ""
)

/**
 * Manages an optional external Collocation Language Model stored in `filesDir/lm/external.lm`.
 *
 * Supports:
 * - Online resumable (HTTP `Range`) downloads of compact `CKBF v1` Binary Fuse 16 packs
 *   (`~60 MB` light tier / `~130 MB` full 60.2M tier, CC-BY-4.0 from `amzxyz/rime-wanxiang-data`).
 * - Local SAF import of either `.ckbf` (`CKBF v1`) or native Rime `.gram` (`Rime::Grammar/1.0`).
 * - Instant zero-GC read-only `mmap` mount, pause/resume toggle, and clean uninstall fallback to
 *   the built-in `22.4 MB` `CKBF v1` model (`10.38M` entries).
 */
object ExternalGramManager {

    private const val TAG = "PadKeyExtExternalGram"
    private const val LM_DIR_NAME = "lm"
    private const val LM_FILE_NAME = "external.lm"
    private const val LEGACY_GRAM_FILE_NAME = "external.gram"
    private const val LEGACY_GRAM_TMP_NAME = "external.gram.tmp"
    private const val IMPORT_TMP_NAME = "external.import.tmp"
    private const val LM_PART_NAME = "external.lm.part"
    private const val PART_META_NAME = "external.part.meta"
    private const val META_FILE_NAME = "external.meta"
    private const val MIN_IMPORT_BUFFER_BYTES = 32L * 1024L * 1024L
    private const val MAX_LM_FILE_BYTES = 1_500L * 1024L * 1024L

    private const val RELEASE_BASE =
        "https://github.com/kujochisaki3378/ChisaKey/releases/download/models-v1"

    val catalog: List<ExternalLmPackSpec> = listOf(
        ExternalLmPackSpec(
            id = "ckbf_60m",
            title = "轻量增强版（~60 MB）",
            badge = "推荐",
            description = "2,776 万条搭配（全量 2/3 字 + 头部 50% 4 字）· 整 App 约 180 MB · 零 GC O(1)",
            fileName = "chisakey-lm-wanxiang-60m.ckbf",
            url = "$RELEASE_BASE/chisakey-lm-wanxiang-60m.ckbf",
            approxBytes = 62_783_584L,
            minFreeSpaceBytes = 96L * 1024L * 1024L
        ),
        ExternalLmPackSpec(
            id = "ckbf_full",
            title = "全量满血版（~130 MB）",
            badge = "最强离线",
            description = "6,023 万条 100% 全量搭配 · 精度超越 366 MB 原版 .gram、体积省 65% · 整 App 约 245 MB",
            fileName = "chisakey-lm-wanxiang-full.ckbf",
            url = "$RELEASE_BASE/chisakey-lm-wanxiang-full.ckbf",
            approxBytes = 136_314_976L,
            minFreeSpaceBytes = 180L * 1024L * 1024L
        )
    )

    private val lock = Any()

    private val _state = MutableStateFlow(ExternalGramState())
    val state: StateFlow<ExternalGramState> = _state.asStateFlow()

    private fun lmDir(context: Context): File =
        File(context.applicationContext.filesDir, LM_DIR_NAME).apply { mkdirs() }

    private fun lmFile(context: Context): File = File(lmDir(context), LM_FILE_NAME)
    private fun legacyGramFile(context: Context): File = File(lmDir(context), LEGACY_GRAM_FILE_NAME)
    private fun legacyTmpFile(context: Context): File = File(lmDir(context), LEGACY_GRAM_TMP_NAME)
    private fun importTmpFile(context: Context): File = File(lmDir(context), IMPORT_TMP_NAME)
    private fun partFile(context: Context): File = File(lmDir(context), LM_PART_NAME)
    private fun partMetaFile(context: Context): File = File(lmDir(context), PART_META_NAME)
    private fun metaFile(context: Context): File = File(lmDir(context), META_FILE_NAME)

    private data class InstalledMeta(val displayName: String, val enabled: Boolean, val packId: String)

    private fun readMeta(file: File): InstalledMeta {
        if (!file.isFile) return InstalledMeta("external.lm", enabled = true, packId = "")
        return runCatching {
            val parts = file.readText(Charsets.UTF_8).trim().split('\t')
            val name = parts.getOrNull(0)?.takeIf { it.isNotBlank() } ?: "external.lm"
            val enabled = parts.getOrNull(1)?.toBooleanStrictOrNull() ?: true
            val packId = parts.getOrNull(2).orEmpty()
            InstalledMeta(name, enabled, packId)
        }.getOrDefault(InstalledMeta("external.lm", enabled = true, packId = ""))
    }

    private fun writeMeta(file: File, displayName: String, enabled: Boolean, packId: String) {
        val cleanName = displayName.replace('\t', ' ').replace('\n', ' ').trim().ifEmpty { "external.lm" }
        val cleanPack = packId.replace('\t', ' ').replace('\n', ' ').trim()
        file.writeText("$cleanName\t$enabled\t$cleanPack", Charsets.UTF_8)
    }

    private fun readPartialInfo(context: Context): Pair<String, Long> {
        val pFile = partFile(context)
        val pmFile = partMetaFile(context)
        if (!pFile.isFile || !pmFile.isFile) return "" to 0L
        val len = pFile.length()
        if (len <= 0L) return "" to 0L
        val packId = runCatching { pmFile.readText(Charsets.UTF_8).trim() }.getOrDefault("")
        return if (packId.isNotEmpty()) packId to len else "" to 0L
    }

    private fun clearPartial(context: Context) {
        partFile(context).delete()
        partMetaFile(context).delete()
    }

    /**
     * Scans `filesDir/lm/external.lm` (migrating legacy `external.gram` if present) and mounts it
     * into [PinyinCollocationLm] if installed and enabled.
     */
    fun init(context: Context) {
        synchronized(lock) {
            if (!_state.value.isBusy) {
                legacyTmpFile(context).delete()
                importTmpFile(context).delete()
            }
            val out = lmFile(context)
            val legacy = legacyGramFile(context)
            if (!out.isFile && legacy.isFile) {
                legacy.renameTo(out)
            }
            val mFile = metaFile(context)
            val (partId, partBytes) = readPartialInfo(context)
            if (out.isFile) {
                val count = PinyinCollocationLm.validateExternalLmFile(out)
                if (count == null) {
                    Log.w(TAG, "Removing corrupted external LM file")
                    PinyinCollocationLm.clearExternalGram()
                    out.delete()
                    mFile.delete()
                    publishIdle(context, installed = false, partialPackId = partId, partialBytes = partBytes)
                } else {
                    val meta = readMeta(mFile)
                    if (meta.enabled && !PinyinCollocationLm.isExternalGramLoaded()) {
                        PinyinCollocationLm.loadExternalGram(out)
                    } else if (!meta.enabled && PinyinCollocationLm.isExternalGramLoaded()) {
                        PinyinCollocationLm.clearExternalGram()
                    }
                    publishIdle(
                        context = context,
                        installed = true,
                        enabled = meta.enabled && PinyinCollocationLm.isExternalGramLoaded(),
                        packId = meta.packId,
                        displayName = meta.displayName,
                        fileSizeBytes = out.length(),
                        entryCount = count,
                        partialPackId = partId,
                        partialBytes = partBytes
                    )
                }
            } else {
                if (PinyinCollocationLm.isExternalGramLoaded()) {
                    PinyinCollocationLm.clearExternalGram()
                }
                publishIdle(context, installed = false, partialPackId = partId, partialBytes = partBytes)
            }
        }
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        synchronized(lock) {
            if (!_state.value.isBusy) {
                legacyTmpFile(context).delete()
                importTmpFile(context).delete()
            }
            val out = lmFile(context)
            val mFile = metaFile(context)
            if (!out.isFile) {
                PinyinCollocationLm.clearExternalGram()
                publishIdle(context, installed = false, statusMessage = "未安装外挂语言模型")
                return
            }
            val meta = readMeta(mFile)
            val count = PinyinCollocationLm.validateExternalLmFile(out)
            if (count == null) {
                PinyinCollocationLm.clearExternalGram()
                out.delete()
                mFile.delete()
                publishIdle(context, installed = false, statusMessage = "外挂模型文件损坏，已清理并回退内置模型")
                return
            }
            writeMeta(mFile, meta.displayName, enabled, meta.packId)
            val active = if (enabled) {
                PinyinCollocationLm.loadExternalGram(out)
            } else {
                PinyinCollocationLm.clearExternalGram()
                false
            }
            publishIdle(
                context = context,
                installed = true,
                enabled = active,
                packId = meta.packId,
                displayName = meta.displayName,
                fileSizeBytes = out.length(),
                entryCount = count,
                statusMessage = if (active) {
                    "已启用外挂语言模型：${meta.displayName}（已即时生效）"
                } else {
                    "已暂停外挂模型，当前使用内置 22.4 MB Binary Fuse 模型"
                }
            )
        }
    }

    fun deleteInstalled(context: Context) {
        synchronized(lock) {
            PinyinCollocationLm.clearExternalGram()
            lmFile(context).delete()
            legacyGramFile(context).delete()
            legacyTmpFile(context).delete()
            importTmpFile(context).delete()
            metaFile(context).delete()
            clearPartial(context)
            publishIdle(context, installed = false, statusMessage = "已卸载外挂语言模型，回退内置 22.4 MB 模型")
        }
    }

    /**
     * Imports a local `.ckbf` (`CKBF v1`) or Rime `.gram` (`Rime::Grammar/1.0`) stream into
     * private storage, validates its header before swapping, and mounts it immediately.
     */
    suspend fun importFromStream(
        context: Context,
        input: InputStream,
        displayName: String,
        expectedSizeBytes: Long = -1L
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val dir = lmDir(context)
        val requiredFree = if (expectedSizeBytes > 0L) {
            expectedSizeBytes + MIN_IMPORT_BUFFER_BYTES
        } else {
            64L * 1024L * 1024L
        }
        if (dir.usableSpace in 1L until requiredFree) {
            return@withContext Result.failure(
                IOException("设备可用存储空间不足（需至少 ${formatMb(requiredFree)}）")
            )
        }
        val tmp = importTmpFile(context)
        val cleanName = displayName.ifBlank { "custom.ckbf" }
        _state.value = _state.value.copy(
            isBusy = true,
            busyPackId = "_local_",
            busyAction = "正在导入 $cleanName...",
            progressBytes = 0L,
            totalBytes = expectedSizeBytes.coerceAtLeast(0L),
            statusMessage = "正在复制并校验模型文件头（支持 .ckbf / .gram）..."
        )
        try {
            copyStreamWithProgress(input, tmp, append = false, startBytes = 0L, expectedTotalBytes = expectedSizeBytes)
            installValidatedTmp(context, tmp, cleanName, packId = "local")
            clearPartial(context)
            Result.success(Unit)
        } catch (ce: CancellationException) {
            tmp.delete()
            restoreIdleWithMessage(context, "已取消导入")
            throw ce
        } catch (e: Exception) {
            tmp.delete()
            restoreIdleWithMessage(context, "导入失败：${e.message ?: "文件无效"}")
            Result.failure(e)
        }
    }

    /**
     * Downloads one of the curated [catalog] `CKBF v1` packs through GitHub mirrors with HTTP
     * `Range` resumable download support and cooperative cancellation.
     */
    suspend fun downloadPack(context: Context, spec: ExternalLmPackSpec): Result<Unit> =
        withContext(Dispatchers.IO) {
            val dir = lmDir(context)
            val pFile = partFile(context)
            val pmFile = partMetaFile(context)

            // Keep resumable progress only if the partial file belongs to the same pack
            val prevPackId = if (pmFile.isFile) runCatching { pmFile.readText(Charsets.UTF_8).trim() }.getOrDefault("") else ""
            if (prevPackId != spec.id) {
                pFile.delete()
                pmFile.writeText(spec.id, Charsets.UTF_8)
            }
            val existingBytes = if (pFile.isFile) pFile.length() else 0L
            val neededFree = (spec.minFreeSpaceBytes - existingBytes).coerceAtLeast(32L * 1024L * 1024L)
            if (dir.usableSpace in 1L until neededFree) {
                return@withContext Result.failure(
                    IOException("设备可用存储空间不足（需至少 ${formatMb(neededFree)}）")
                )
            }

            val candidates = com.padkeyext.data.prefs.GithubMirrorRouter.buildReleaseCandidates(spec.url)
            var lastError: Throwable? = null
            try {
                for ((idx, urlStr) in candidates.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    val sourceLabel = com.padkeyext.data.prefs.GithubMirrorRouter.sourceLabelForUrl(urlStr)
                    val resumeOffset = if (pFile.isFile) pFile.length() else 0L
                    _state.value = _state.value.copy(
                        isBusy = true,
                        busyPackId = spec.id,
                        busyAction = if (resumeOffset > 0L) {
                            "断点续传「${spec.title}」（$sourceLabel，${idx + 1}/${candidates.size}）"
                        } else {
                            "下载「${spec.title}」（$sourceLabel，${idx + 1}/${candidates.size}）"
                        },
                        progressBytes = resumeOffset,
                        totalBytes = spec.approxBytes,
                        statusMessage = "正在连接 $sourceLabel..."
                    )
                    val attempt = runCatching {
                        downloadResumableToFile(urlStr, pFile, spec.approxBytes)
                        installValidatedTmp(context, pFile, spec.fileName, packId = spec.id)
                        pmFile.delete()
                    }
                    if (attempt.isSuccess) {
                        return@withContext Result.success(Unit)
                    }
                    val err = attempt.exceptionOrNull()
                    if (err is CancellationException) {
                        val saved = if (pFile.isFile) pFile.length() else 0L
                        val msg = if (saved > 0L) {
                            "已暂停下载（已缓存 ${formatMb(saved)}，下次点击可断点续传）"
                        } else {
                            "已取消下载"
                        }
                        restoreIdleWithMessage(context, msg)
                        throw err
                    }
                    // If validation failed on a completed file, wipe corrupted part so next mirror starts fresh
                    if (pFile.isFile && pFile.length() >= spec.approxBytes) {
                        pFile.delete()
                    }
                    lastError = err
                }
                val saved = if (pFile.isFile) pFile.length() else 0L
                val resumeHint = if (saved > 0L) "（已保留 ${formatMb(saved)} 断点，稍后可续传）" else ""
                val msg = (lastError?.message ?: "所有镜像源均连接失败") + resumeHint
                restoreIdleWithMessage(context, "下载失败：$msg")
                Result.failure(lastError ?: IOException(msg))
            } catch (ce: CancellationException) {
                val saved = if (pFile.isFile) pFile.length() else 0L
                val msg = if (saved > 0L) {
                    "已暂停下载（已缓存 ${formatMb(saved)}，下次点击可断点续传）"
                } else {
                    "已取消下载"
                }
                restoreIdleWithMessage(context, msg)
                throw ce
            }
        }

    private suspend fun downloadResumableToFile(urlStr: String, dest: File, fallbackTotalBytes: Long) {
        val existingLen = if (dest.isFile) dest.length() else 0L
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 25_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "ChisaKey-IME/1.8")
            if (existingLen > 0L) {
                setRequestProperty("Range", "bytes=$existingLen-")
            }
        }
        try {
            val code = conn.responseCode
            when {
                code == HttpURLConnection.HTTP_PARTIAL && existingLen > 0L -> {
                    val remaining = conn.contentLengthLong.takeIf { it > 0L } ?: (fallbackTotalBytes - existingLen).coerceAtLeast(0L)
                    val total = maxOf(existingLen + remaining, fallbackTotalBytes)
                    conn.inputStream.use { input ->
                        copyStreamWithProgress(input, dest, append = true, startBytes = existingLen, expectedTotalBytes = total)
                    }
                }
                code in 200..299 -> {
                    val total = conn.contentLengthLong.takeIf { it > 0L } ?: fallbackTotalBytes
                    conn.inputStream.use { input ->
                        copyStreamWithProgress(input, dest, append = false, startBytes = 0L, expectedTotalBytes = total)
                    }
                }
                code == 416 && existingLen > 0L -> {
                    // Range not satisfiable -> either already complete or stale partial; let validator check or reset
                    if (PinyinCollocationLm.validateExternalLmFile(dest) == null) {
                        dest.delete()
                        throw IOException("HTTP 416，已重置断点请重试")
                    }
                }
                else -> throw IOException("HTTP $code")
            }
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun copyStreamWithProgress(
        input: InputStream,
        dest: File,
        append: Boolean,
        startBytes: Long,
        expectedTotalBytes: Long
    ) {
        val buffer = ByteArray(64 * 1024)
        var copied = startBytes
        var lastEmitMs = 0L
        val total = expectedTotalBytes.coerceAtLeast(0L)
        FileOutputStream(dest, append).use { fos ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                copied += read
                if (copied > MAX_LM_FILE_BYTES) {
                    throw IOException("文件超过 1.5 GB 上限，已中止")
                }
                fos.write(buffer, 0, read)
                val now = System.currentTimeMillis()
                if (now - lastEmitMs >= 200L) {
                    lastEmitMs = now
                    _state.value = _state.value.copy(
                        progressBytes = copied,
                        totalBytes = maxOf(total, copied)
                    )
                }
            }
            fos.fd.sync()
        }
        _state.value = _state.value.copy(
            progressBytes = copied,
            totalBytes = maxOf(total, copied)
        )
    }

    private fun installValidatedTmp(context: Context, tmp: File, displayName: String, packId: String) {
        val count = PinyinCollocationLm.validateExternalLmFile(tmp)
            ?: throw IOException("不是有效的 .ckbf 或 Rime .gram 模型文件，或下载不完整")
        synchronized(lock) {
            PinyinCollocationLm.clearExternalGram()
            val out = lmFile(context)
            if (out.exists()) out.delete()
            if (!tmp.renameTo(out)) {
                tmp.copyTo(out, overwrite = true)
                tmp.delete()
            }
            legacyGramFile(context).delete()
            writeMeta(metaFile(context), displayName, enabled = true, packId = packId)
            val mounted = PinyinCollocationLm.loadExternalGram(out)
            if (!mounted) {
                throw IOException("文件头校验通过但 mmap 挂载失败")
            }
            publishIdle(
                context = context,
                installed = true,
                enabled = true,
                packId = packId,
                displayName = displayName,
                fileSizeBytes = out.length(),
                entryCount = count,
                partialPackId = "",
                partialBytes = 0L,
                statusMessage = "已安装并挂载 $displayName（${formatMb(out.length())} · 零 GC mmap 已即时生效）"
            )
        }
    }

    private fun restoreIdleWithMessage(context: Context, msg: String) {
        synchronized(lock) {
            if (!_state.value.isBusy) {
                legacyTmpFile(context).delete()
                importTmpFile(context).delete()
            }
            val out = lmFile(context)
            val (partId, partBytes) = readPartialInfo(context)
            if (out.isFile) {
                val meta = readMeta(metaFile(context))
                val count = PinyinCollocationLm.validateExternalLmFile(out) ?: 0
                publishIdle(
                    context = context,
                    installed = count > 0,
                    enabled = meta.enabled && PinyinCollocationLm.isExternalGramLoaded(),
                    packId = meta.packId,
                    displayName = meta.displayName,
                    fileSizeBytes = out.length(),
                    entryCount = count,
                    partialPackId = partId,
                    partialBytes = partBytes,
                    statusMessage = msg
                )
            } else {
                publishIdle(
                    context = context,
                    installed = false,
                    partialPackId = partId,
                    partialBytes = partBytes,
                    statusMessage = msg
                )
            }
        }
    }

    private fun publishIdle(
        context: Context,
        installed: Boolean,
        enabled: Boolean = false,
        packId: String = "",
        displayName: String = "",
        fileSizeBytes: Long = 0L,
        entryCount: Int = 0,
        partialPackId: String? = null,
        partialBytes: Long? = null,
        statusMessage: String = _state.value.statusMessage
    ) {
        val (pId, pBytes) = if (partialPackId != null && partialBytes != null) {
            partialPackId to partialBytes
        } else {
            readPartialInfo(context)
        }
        _state.value = ExternalGramState(
            installed = installed,
            enabled = enabled,
            installedPackId = packId,
            displayName = displayName,
            fileSizeBytes = fileSizeBytes,
            entryCount = entryCount,
            isBusy = false,
            busyPackId = "",
            busyAction = "",
            progressBytes = 0L,
            totalBytes = 0L,
            partialPackId = pId,
            partialBytes = pBytes,
            statusMessage = statusMessage
        )
    }

    internal fun formatMb(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return String.format(java.util.Locale.US, "%.1f MB", mb)
    }
}
