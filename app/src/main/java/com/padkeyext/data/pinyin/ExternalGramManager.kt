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
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

data class ExternalLmPackSpec(
    val id: String,
    val title: String,
    val badge: String,
    val description: String,
    val fileName: String,
    val url: String,
    val approxBytes: Long,
    val minFreeSpaceBytes: Long,
    val expectedSha256: String = ""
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
    private const val VERSIONED_LM_PREFIX = "external_"
    private const val VERSIONED_LM_SUFFIX = ".lm"
    private const val LEGACY_GRAM_FILE_NAME = "external.gram"
    private const val LEGACY_GRAM_TMP_NAME = "external.gram.tmp"
    private const val IMPORT_TMP_NAME = "external.import.tmp"
    private const val LM_PART_NAME = "external.lm.part"
    private const val PART_META_NAME = "external.part.meta"
    private const val META_FILE_NAME = "external.meta"
    private const val MIN_IMPORT_BUFFER_BYTES = 32L * 1024L * 1024L
    private const val MAX_LM_FILE_BYTES = 1_500L * 1024L * 1024L
    private const val RESUME_OVERLAP_BYTES = 4096L
    private val CONTENT_RANGE_REGEX = Regex("""^bytes\s+(\d+)-(\d+)/(\d+|\*)$""", RegexOption.IGNORE_CASE)

    internal class IntegrityCheckException(message: String) : IOException(message)

    private class PartialMismatchException(message: String) : IOException(message)

    internal data class ContentRangeSpec(
        val start: Long,
        val end: Long,
        val total: Long?
    )

    internal data class PartialDownloadMeta(
        val packId: String,
        val sourceUrl: String = "",
        val totalBytes: Long = 0L,
        val etag: String = ""
    )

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
            minFreeSpaceBytes = 96L * 1024L * 1024L,
            expectedSha256 = "be212c7549cdf122805817d1a738da1387d35519df2ed01c556b220c9518d2e7"
        ),
        ExternalLmPackSpec(
            id = "ckbf_full",
            title = "全量满血版（~130 MB）",
            badge = "最强离线",
            description = "6,023 万条 100% 全量搭配 · 精度超越 366 MB 原版 .gram、体积省 65% · 整 App 约 245 MB",
            fileName = "chisakey-lm-wanxiang-full.ckbf",
            url = "$RELEASE_BASE/chisakey-lm-wanxiang-full.ckbf",
            approxBytes = 136_314_976L,
            minFreeSpaceBytes = 180L * 1024L * 1024L,
            expectedSha256 = "9b167bcce382228aa154edb12989dc2122cb0e8f5e6baee4373c2e9afc886384"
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

    internal data class InstalledMeta(
        val displayName: String, val enabled: Boolean, val packId: String, val activeFileName: String = LM_FILE_NAME
    )

    internal fun readMeta(file: File): InstalledMeta {
        if (!file.isFile) return InstalledMeta("external.lm", true, "", LM_FILE_NAME)
        return runCatching {
            val p = file.readText(Charsets.UTF_8).trim().split('\t')
            val name = p.getOrNull(0)?.takeIf { it.isNotBlank() } ?: "external.lm"
            val active = p.getOrNull(3)?.trim()?.let { File(it).name }?.takeIf { it.isNotEmpty() } ?: LM_FILE_NAME
            InstalledMeta(name, p.getOrNull(1)?.toBooleanStrictOrNull() ?: true, p.getOrNull(2).orEmpty(), active)
        }.getOrDefault(InstalledMeta("external.lm", true, "", LM_FILE_NAME))
    }

    internal fun writeMeta(
        file: File, displayName: String, enabled: Boolean, packId: String, activeFileName: String = LM_FILE_NAME
    ) {
        val cleanName = displayName.replace('\t', ' ').replace('\n', ' ').trim().ifEmpty { "external.lm" }
        val cleanPack = packId.replace('\t', ' ').replace('\n', ' ').trim()
        val cleanFile = File(activeFileName.replace('\t', ' ').replace('\n', ' ').trim()).name.ifEmpty { LM_FILE_NAME }
        file.parentFile?.mkdirs()
        file.writeText("$cleanName\t$enabled\t$cleanPack\t$cleanFile", Charsets.UTF_8)
    }

    internal fun isVersionedLmFileName(name: String): Boolean =
        name.startsWith(VERSIONED_LM_PREFIX) && name.endsWith(VERSIONED_LM_SUFFIX)

    internal fun allocateVersionedLmFile(dir: File, nowMs: Long = System.currentTimeMillis()): File {
        dir.mkdirs()
        var candidate = File(dir, "$VERSIONED_LM_PREFIX$nowMs$VERSIONED_LM_SUFFIX")
        var seq = 1
        while (candidate.exists()) candidate = File(dir, "${VERSIONED_LM_PREFIX}${nowMs}_${seq++}$VERSIONED_LM_SUFFIX")
        return candidate
    }

    internal fun resolveActiveLmFile(dir: File, meta: InstalledMeta): File {
        val byMeta = File(dir, File(meta.activeFileName).name.ifEmpty { LM_FILE_NAME })
        if (byMeta.isFile) return byMeta
        val defaultFile = File(dir, LM_FILE_NAME)
        return if (defaultFile.isFile) defaultFile else byMeta
    }

    internal fun cleanupStaleLmFiles(dir: File, activeFileName: String?) {
        val loadedName = PinyinCollocationLm.externalGramPath()?.let { File(it).name }
        dir.listFiles()?.forEach { f ->
            val n = f.name
            if (f.isFile && (n == LM_FILE_NAME || n == LEGACY_GRAM_FILE_NAME || isVersionedLmFileName(n)) &&
                n != activeFileName && n != loadedName
            ) f.delete()
        }
    }

    internal fun readPartialMeta(file: File): PartialDownloadMeta {
        if (!file.isFile) return PartialDownloadMeta(packId = "")
        return runCatching {
            val parts = file.readText(Charsets.UTF_8).trim().split('\t')
            val packId = parts.getOrNull(0).orEmpty().trim()
            val sourceUrl = parts.getOrNull(1).orEmpty().trim()
            val totalBytes = parts.getOrNull(2)?.trim()?.toLongOrNull() ?: 0L
            val etag = parts.getOrNull(3).orEmpty().trim()
            PartialDownloadMeta(packId, sourceUrl, totalBytes.coerceAtLeast(0L), etag)
        }.getOrDefault(PartialDownloadMeta(packId = ""))
    }

    internal fun writePartialMeta(file: File, meta: PartialDownloadMeta) {
        fun clean(s: String): String = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim()
        file.parentFile?.mkdirs()
        file.writeText(
            "${clean(meta.packId)}\t${clean(meta.sourceUrl)}\t${meta.totalBytes.coerceAtLeast(0L)}\t${clean(meta.etag)}",
            Charsets.UTF_8
        )
    }

    internal fun parseContentRange(header: String?): ContentRangeSpec? {
        val raw = header?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val m = CONTENT_RANGE_REGEX.matchEntire(raw) ?: return null
        val start = m.groupValues[1].toLongOrNull() ?: return null
        val end = m.groupValues[2].toLongOrNull() ?: return null
        if (start < 0L || end < start) return null
        val totalToken = m.groupValues[3]
        val total = if (totalToken == "*") {
            null
        } else {
            val t = totalToken.toLongOrNull() ?: return null
            if (t <= end) return null
            t
        }
        return ContentRangeSpec(start = start, end = end, total = total)
    }

    internal fun hasValidCkbfOrGramPrefix(file: File): Boolean {
        if (!file.isFile) return true
        val len = file.length()
        if (len < 8L) return true
        val head = ByteArray(minOf(len, 17L).toInt())
        val read = runCatching {
            FileInputStream(file).use { fis ->
                var off = 0
                while (off < head.size) {
                    val r = fis.read(head, off, head.size - off)
                    if (r < 0) break
                    off += r
                }
                off
            }
        }.getOrDefault(0)
        if (read < 8) return true
        // CKBF v1 magic ("CKBF" + LE int 1)
        if (head[0] == 'C'.code.toByte() &&
            head[1] == 'K'.code.toByte() &&
            head[2] == 'B'.code.toByte() &&
            head[3] == 'F'.code.toByte() &&
            head[4] == 1.toByte() &&
            head[5] == 0.toByte() &&
            head[6] == 0.toByte() &&
            head[7] == 0.toByte()
        ) {
            return true
        }
        // Rime::Grammar/1.0 prefix
        val gramMagic = "Rime::Grammar/1.0"
        val checkLen = minOf(read, gramMagic.length)
        for (i in 0 until checkLen) {
            if ((head[i].toInt() and 0xFF) != gramMagic[i].code) return false
        }
        return true
    }

    internal fun computeFileSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        FileInputStream(file).use { fis ->
            while (true) {
                val read = fis.read(buf)
                if (read < 0) break
                if (read > 0) digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
    }

    internal fun verifyOptionalSha256(file: File, expectedSha256: String) {
        val normalizedExpected = expectedSha256.trim().lowercase(Locale.ROOT)
        if (normalizedExpected.isEmpty()) return
        val actual = computeFileSha256(file)
        if (actual != normalizedExpected) {
            throw IntegrityCheckException(
                "模型文件 SHA-256 校验失败（预期 ${normalizedExpected.take(12)}，实际 ${actual.take(12)}）"
            )
        }
    }

    private fun readPartialInfo(context: Context): Pair<String, Long> {
        val pFile = partFile(context)
        val pmFile = partMetaFile(context)
        if (!pFile.isFile || !pmFile.isFile) return "" to 0L
        val len = pFile.length()
        if (len <= 0L) return "" to 0L
        val packId = readPartialMeta(pmFile).packId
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
            val dir = lmDir(context)
            if (!_state.value.isBusy) {
                legacyTmpFile(context).delete()
                importTmpFile(context).delete()
            }
            val mFile = metaFile(context)
            val meta = readMeta(mFile)
            var out = resolveActiveLmFile(dir, meta)
            val legacy = legacyGramFile(context)
            if (!out.isFile && legacy.isFile) {
                val migrated = lmFile(context)
                if (legacy.renameTo(migrated)) out = migrated
            }
            val (partId, partBytes) = readPartialInfo(context)
            if (out.isFile) {
                val count = PinyinCollocationLm.validateExternalLmFile(out)
                if (count == null) {
                    Log.w(TAG, "Removing corrupted external LM file: ${out.name}")
                    PinyinCollocationLm.clearExternalGram()
                    out.delete()
                    mFile.delete()
                    cleanupStaleLmFiles(dir, activeFileName = null)
                    publishIdle(context, installed = false, partialPackId = partId, partialBytes = partBytes)
                } else {
                    if (meta.enabled && PinyinCollocationLm.externalGramPath() != out.absolutePath) {
                        PinyinCollocationLm.loadExternalGram(out)
                    } else if (!meta.enabled && PinyinCollocationLm.isExternalGramLoaded()) {
                        PinyinCollocationLm.clearExternalGram()
                    }
                    cleanupStaleLmFiles(dir, activeFileName = out.name)
                    publishIdle(
                        context = context, installed = true,
                        enabled = meta.enabled && PinyinCollocationLm.isExternalGramLoaded(),
                        packId = meta.packId, displayName = meta.displayName,
                        fileSizeBytes = out.length(), entryCount = count,
                        partialPackId = partId, partialBytes = partBytes
                    )
                }
            } else {
                if (PinyinCollocationLm.isExternalGramLoaded()) {
                    PinyinCollocationLm.clearExternalGram()
                }
                cleanupStaleLmFiles(dir, activeFileName = null)
                publishIdle(context, installed = false, partialPackId = partId, partialBytes = partBytes)
            }
        }
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        synchronized(lock) {
            val dir = lmDir(context)
            if (!_state.value.isBusy) {
                legacyTmpFile(context).delete()
                importTmpFile(context).delete()
            }
            val mFile = metaFile(context)
            val meta = readMeta(mFile)
            val out = resolveActiveLmFile(dir, meta)
            if (!out.isFile) {
                PinyinCollocationLm.clearExternalGram()
                publishIdle(context, installed = false, statusMessage = "未安装外挂语言模型")
                return
            }
            val count = PinyinCollocationLm.validateExternalLmFile(out)
            if (count == null) {
                PinyinCollocationLm.clearExternalGram()
                out.delete()
                mFile.delete()
                publishIdle(context, installed = false, statusMessage = "外挂模型文件损坏，已清理并回退内置模型")
                return
            }
            writeMeta(mFile, meta.displayName, enabled, meta.packId, out.name)
            val active = if (enabled) {
                PinyinCollocationLm.loadExternalGram(out)
            } else {
                PinyinCollocationLm.clearExternalGram()
                false
            }
            publishIdle(
                context = context, installed = true, enabled = active,
                packId = meta.packId, displayName = meta.displayName,
                fileSizeBytes = out.length(), entryCount = count,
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
            val dir = lmDir(context)
            PinyinCollocationLm.clearExternalGram()
            cleanupStaleLmFiles(dir, activeFileName = null)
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

            // Keep resumable progress only if the partial file belongs to the same pack and has a valid prefix
            val prevMeta = readPartialMeta(pmFile)
            if (prevMeta.packId != spec.id || (pFile.isFile && !hasValidCkbfOrGramPrefix(pFile))) {
                pFile.delete()
                writePartialMeta(pmFile, PartialDownloadMeta(packId = spec.id))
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
                        downloadResumableToFile(
                            urlStr = urlStr,
                            dest = pFile,
                            partMetaFile = pmFile,
                            packId = spec.id,
                            fallbackTotalBytes = spec.approxBytes
                        )
                        if (spec.expectedSha256.isNotBlank()) {
                            _state.value = _state.value.copy(statusMessage = "正在校验模型 SHA-256 完整性...")
                        }
                        installValidatedTmp(
                            context = context,
                            tmp = pFile,
                            displayName = spec.fileName,
                            packId = spec.id,
                            expectedSha256 = spec.expectedSha256
                        )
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
                    // If integrity/header validation failed (or completed file is corrupted), wipe part so next mirror starts fresh
                    if (err is IntegrityCheckException || (pFile.isFile && pFile.length() >= spec.approxBytes)) {
                        pFile.delete()
                        pmFile.delete()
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

    internal suspend fun downloadResumableToFile(
        urlStr: String,
        dest: File,
        partMetaFile: File,
        packId: String,
        fallbackTotalBytes: Long
    ) {
        try {
            downloadResumableOnce(
                urlStr = urlStr,
                dest = dest,
                partMetaFile = partMetaFile,
                packId = packId,
                fallbackTotalBytes = fallbackTotalBytes,
                allowResume = true
            )
        } catch (mismatch: PartialMismatchException) {
            Log.w(TAG, "Resetting mismatched partial before fresh retry from $urlStr: ${mismatch.message}")
            dest.delete()
            partMetaFile.delete()
            downloadResumableOnce(
                urlStr = urlStr,
                dest = dest,
                partMetaFile = partMetaFile,
                packId = packId,
                fallbackTotalBytes = fallbackTotalBytes,
                allowResume = false
            )
        }
    }

    private suspend fun downloadResumableOnce(
        urlStr: String,
        dest: File,
        partMetaFile: File,
        packId: String,
        fallbackTotalBytes: Long,
        allowResume: Boolean
    ) {
        var partMeta = readPartialMeta(partMetaFile)
        var existingLen = if (allowResume && dest.isFile) dest.length() else 0L
        if (existingLen > 0L && (
                (partMeta.packId.isNotEmpty() && partMeta.packId != packId) ||
                    !hasValidCkbfOrGramPrefix(dest) ||
                    (partMeta.totalBytes > 0L && existingLen > partMeta.totalBytes) ||
                    existingLen > MAX_LM_FILE_BYTES
                )
        ) {
            dest.delete()
            partMetaFile.delete()
            existingLen = 0L
            partMeta = PartialDownloadMeta(packId = packId)
        }

        val isCrossMirror = existingLen > 0L && partMeta.sourceUrl.isNotEmpty() && partMeta.sourceUrl != urlStr
        val overlapBytes = if (existingLen > 0L) minOf(RESUME_OVERLAP_BYTES, existingLen) else 0L
        val rangeStart = existingLen - overlapBytes

        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 25_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "ChisaKey-IME/1.8")
            if (existingLen > 0L) {
                setRequestProperty("Range", "bytes=$rangeStart-")
                if (!isCrossMirror && partMeta.etag.isNotEmpty()) {
                    setRequestProperty("If-Range", partMeta.etag)
                }
            }
        }
        try {
            val code = conn.responseCode
            val contentType = conn.contentType.orEmpty().lowercase(Locale.ROOT)
            if (contentType.contains("text/html")) {
                throw IOException("镜像返回 HTML 页面而非模型文件")
            }
            val respEtag = conn.getHeaderField("ETag")?.trim().orEmpty()
            when {
                code == HttpURLConnection.HTTP_PARTIAL && existingLen > 0L -> {
                    val cr = parseContentRange(conn.getHeaderField("Content-Range"))
                        ?: throw PartialMismatchException("HTTP 206 缺少有效 Content-Range 响应头")
                    if (cr.start != rangeStart) {
                        throw PartialMismatchException("Content-Range 起始偏移不匹配（${cr.start} != $rangeStart）")
                    }
                    if (cr.total != null && partMeta.totalBytes > 0L && cr.total != partMeta.totalBytes) {
                        throw PartialMismatchException("跨镜像文件总大小不一致（${cr.total} != ${partMeta.totalBytes}）")
                    }
                    val bothStrongEtags = partMeta.etag.isNotEmpty() && respEtag.isNotEmpty() &&
                        !partMeta.etag.startsWith("W/") && !respEtag.startsWith("W/")
                    if (bothStrongEtags && partMeta.etag != respEtag) {
                        throw PartialMismatchException("跨镜像 ETag 不一致（$respEtag != ${partMeta.etag}）")
                    }
                    val remaining = conn.contentLengthLong.takeIf { it > 0L }
                        ?: ((cr.end - cr.start + 1L).coerceAtLeast(0L))
                    val resolvedTotal = cr.total
                        ?: maxOf(rangeStart + remaining, fallbackTotalBytes)
                    conn.inputStream.use { input ->
                        if (overlapBytes > 0L) {
                            val overlapLen = overlapBytes.toInt()
                            val incomingOverlap = readExactBytes(input, overlapLen)
                                ?: throw PartialMismatchException("续传重叠校验窗口提前结束")
                            val existingOverlap = readFileSlice(dest, rangeStart, overlapLen)
                            if (!incomingOverlap.contentEquals(existingOverlap)) {
                                throw PartialMismatchException("跨镜像续传校验窗口字节不一致，已阻止错拼")
                            }
                        }
                        writePartialMeta(
                            partMetaFile,
                            PartialDownloadMeta(
                                packId = packId,
                                sourceUrl = urlStr,
                                totalBytes = resolvedTotal,
                                etag = respEtag.ifEmpty { partMeta.etag }
                            )
                        )
                        copyStreamWithProgress(
                            input = input,
                            dest = dest,
                            append = true,
                            startBytes = existingLen,
                            expectedTotalBytes = maxOf(resolvedTotal, fallbackTotalBytes)
                        )
                    }
                }
                code in 200..299 -> {
                    val contentLen = conn.contentLengthLong.takeIf { it > 0L } ?: 0L
                    val total = if (contentLen > 0L) contentLen else fallbackTotalBytes
                    writePartialMeta(
                        partMetaFile,
                        PartialDownloadMeta(
                            packId = packId,
                            sourceUrl = urlStr,
                            totalBytes = contentLen,
                            etag = respEtag
                        )
                    )
                    conn.inputStream.use { input ->
                        copyStreamWithProgress(input, dest, append = false, startBytes = 0L, expectedTotalBytes = total)
                    }
                }
                code == 416 && existingLen > 0L -> {
                    // Range not satisfiable -> either already complete or stale partial; let validator check or reset
                    if (PinyinCollocationLm.validateExternalLmFile(dest) == null) {
                        dest.delete()
                        partMetaFile.delete()
                        throw IOException("HTTP 416，已重置断点请重试")
                    }
                }
                else -> throw IOException("HTTP $code")
            }
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun readExactBytes(input: InputStream, count: Int): ByteArray? {
        val out = ByteArray(count)
        var offset = 0
        while (offset < count) {
            currentCoroutineContext().ensureActive()
            val read = input.read(out, offset, count - offset)
            if (read < 0) return null
            offset += read
        }
        return out
    }

    private fun readFileSlice(file: File, offset: Long, count: Int): ByteArray {
        val out = ByteArray(count)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(offset)
            raf.readFully(out)
        }
        return out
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

    internal fun commitValidatedLmFile(
        dir: File, tmp: File, displayName: String, packId: String,
        expectedSha256: String = "", nowMs: Long = System.currentTimeMillis()
    ): Pair<File, Int> {
        val count = PinyinCollocationLm.validateExternalLmFile(tmp)
            ?: throw IntegrityCheckException("不是有效的 .ckbf 或 Rime .gram 模型文件，或下载不完整")
        verifyOptionalSha256(tmp, expectedSha256)
        synchronized(lock) {
            val out = allocateVersionedLmFile(dir, nowMs)
            if (!tmp.renameTo(out)) {
                tmp.copyTo(out, overwrite = false)
                tmp.delete()
            }
            val mFile = File(dir, META_FILE_NAME)
            val prevMetaText = if (mFile.isFile) runCatching { mFile.readText(Charsets.UTF_8) }.getOrNull() else null
            writeMeta(mFile, displayName, enabled = true, packId = packId, activeFileName = out.name)
            if (!PinyinCollocationLm.loadExternalGram(out)) {
                if (prevMetaText != null) mFile.writeText(prevMetaText, Charsets.UTF_8) else mFile.delete()
                out.delete()
                throw IOException("文件头校验通过但 mmap 挂载失败")
            }
            return out to count
        }
    }

    private fun installValidatedTmp(
        context: Context, tmp: File, displayName: String, packId: String, expectedSha256: String = ""
    ) {
        val (out, count) = commitValidatedLmFile(lmDir(context), tmp, displayName, packId, expectedSha256)
        publishIdle(
            context = context, installed = true, enabled = true, packId = packId, displayName = displayName,
            fileSizeBytes = out.length(), entryCount = count, partialPackId = "", partialBytes = 0L,
            statusMessage = "已安装并挂载 $displayName（${formatMb(out.length())} · 零 GC mmap 已即时生效）"
        )
    }

    private fun restoreIdleWithMessage(context: Context, msg: String) {
        synchronized(lock) {
            val dir = lmDir(context)
            if (!_state.value.isBusy) {
                legacyTmpFile(context).delete()
                importTmpFile(context).delete()
            }
            val meta = readMeta(metaFile(context))
            val out = resolveActiveLmFile(dir, meta)
            val (partId, partBytes) = readPartialInfo(context)
            if (out.isFile) {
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
