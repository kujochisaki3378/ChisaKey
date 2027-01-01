package com.padkeyext.data.pinyin

import android.content.Context
import com.padkeyext.data.net.HttpTransport
import com.padkeyext.data.net.NetworkClient
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.GithubMirrorRouter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.Normalizer
import java.util.Locale

data class ExtDictPackStatus(
    val downloaded: Boolean,
    val enabled: Boolean,
    val wordCount: Int
)

/**
 * On-demand downloadable specialty dictionary pack manager (pinned upstream snapshots with
 * mandatory SHA-256 verification and bounded streaming/parsing) + native local `.dict.yaml` /
 * `.txt` / Sogou `.scel` binary import.
 *
 * Supports:
 * - 2/3-column Rime `.dict.yaml` (including tone-marked Wanxiang pinyin & `;aux` codes)
 * - 1-column word-only Rime `.dict.yaml` / THUOCL `.txt` (auto-synthesizes pinyin via [PinyinDictIndex])
 * - Native Sogou `.scel` cell-dictionary binary format (zero desktop conversion required!)
 * - Full-code (`lookup`) AND initial-abbreviation (`lookupAbbr`) O(1) indexing up to 450,000 words
 */
class ExtensionDictManager(
    private val httpTransport: HttpTransport = NetworkClient.defaultTransport,
    private val mirrorRouter: GithubMirrorRouter = GithubMirrorRouter(),
    private val pinyinDictIndex: PinyinDictIndex = com.padkeyext.AppContainer.current.pinyinDictIndex,
    private val appPrefs: AppPrefs = com.padkeyext.AppContainer.current.appPrefs,
    initialAppDir: File? = null,
    initialCacheDir: File? = null
) {

    val catalog: List<ExtDictPackSpec> = ExtensionDictCatalog.packs

    private val reloadLock = Any()

    @Volatile
    private var appDir: File? = initialAppDir?.apply { mkdirs() }

    @Volatile
    private var cacheDir: File? = initialCacheDir?.apply { mkdirs() }

    @Volatile
    private var initialized = initialAppDir != null && initialCacheDir != null

    @Volatile
    private var mappedExtDict: ExtensionDictCkedCodec.MappedExtDict? = null

    @Volatile
    private var activeCacheFileName: String? = null

    @Volatile
    private var activeWordsByCode: Map<String, List<Pair<String, Int>>> = emptyMap()

    @Volatile
    private var activeWordsByAbbr: Map<String, List<Pair<String, Int>>> = emptyMap()

    private val _packStatuses = MutableStateFlow<Map<String, ExtDictPackStatus>>(emptyMap())
    val packStatuses: StateFlow<Map<String, ExtDictPackStatus>> = _packStatuses.asStateFlow()

    private val _totalActiveWords = MutableStateFlow(0)
    val totalActiveWords: StateFlow<Int> = _totalActiveWords.asStateFlow()

    fun init(context: Context) {
        synchronized(reloadLock) {
            val appCtx = context.applicationContext
            val dir = File(appCtx.filesDir, "ext_dicts").apply { mkdirs() }
            val cDir = File(appCtx.noBackupFilesDir, CACHE_DIR_NAME).apply { mkdirs() }
            appDir = dir
            cacheDir = cDir
            if (initialized) return
            initialized = true
            reloadEnabledPacksFromDisk()
        }
    }

    fun lookup(cleanCode: String): List<Pair<String, Int>> {
        val mapped = mappedExtDict
        if (mapped != null) return mapped.lookup(cleanCode)
        val map = activeWordsByCode
        if (map.isEmpty()) return emptyList()
        return map[cleanCode] ?: emptyList()
    }

    fun lookupAbbr(abbr: String): List<Pair<String, Int>> {
        if (abbr.length !in 2..8) return emptyList()
        val mapped = mappedExtDict
        if (mapped != null) return mapped.lookupAbbr(abbr)
        val map = activeWordsByAbbr
        if (map.isEmpty()) return emptyList()
        return map[abbr] ?: emptyList()
    }

    fun setInMemoryEntries(
        entries: Map<String, List<Pair<String, Int>>>,
        abbrEntries: Map<String, List<Pair<String, Int>>> = emptyMap()
    ) {
        mappedExtDict = null
        activeCacheFileName = null
        activeWordsByCode = entries
        activeWordsByAbbr = abbrEntries
        _totalActiveWords.value = entries.values.sumOf { it.size }
        PinyinLexiconEpoch.bump()
    }

    fun initDirs(dictDir: File, ckedCacheDir: File) = synchronized(reloadLock) {
        appDir = dictDir.apply { mkdirs() }
        cacheDir = ckedCacheDir.apply { mkdirs() }
        initialized = true
    }

    fun reset() = synchronized(reloadLock) {
        appDir = null; cacheDir = null; initialized = false
        mappedExtDict = null; activeCacheFileName = null
        activeWordsByCode = emptyMap(); activeWordsByAbbr = emptyMap()
        _packStatuses.value = emptyMap(); _totalActiveWords.value = 0
    }

    val isUsingMappedDict: Boolean get() = mappedExtDict != null
    val activeCacheFileNameSnapshot: String? get() = activeCacheFileName

    fun reloadEnabledPacksFromDisk() = synchronized(reloadLock) {
        val dir = appDir ?: return@synchronized
        val cDir = cacheDir ?: File(dir, CACHE_DIR_NAME).apply { mkdirs(); cacheDir = this }
        val enabledIds = appPrefs.settings.value.enabledExtDictPacks

        val activeSources = ArrayList<Pair<File, Int>>()
        val activePackSourceIndices = HashMap<String, Int>()
        val packFiles = LinkedHashMap<String, Pair<File, Boolean>>(catalog.size)
        for (spec in catalog) {
            val file = File(dir, "${spec.id}.tsv")
            val isEnabled = file.isFile && file.length() > 0L && spec.id in enabledIds
            packFiles[spec.id] = file to isEnabled
            if (isEnabled) {
                activePackSourceIndices[spec.id] = activeSources.size
                activeSources.add(file to 400)
            }
        }
        val customFile = File(dir, "local_custom.tsv")
        if (customFile.isFile && customFile.length() > 0L) activeSources.add(customFile to 600)

        val countCache = ExtensionDictCkedCodec.loadPackCountCache(cDir)
        var countCacheDirty = false
        fun finishStatuses(perFileCounts: List<Int>?): LinkedHashMap<String, ExtDictPackStatus> {
            val statusMap = LinkedHashMap<String, ExtDictPackStatus>(packFiles.size)
            for ((packId, pair) in packFiles) {
                val (file, isEnabled) = pair
                val exists = file.isFile && file.length() > 0L
                val count = if (!exists) 0 else ExtensionDictCkedCodec.resolvePackWordCount(
                    file, activePackSourceIndices[packId]?.let { perFileCounts?.getOrNull(it) },
                    countCache
                ) { countCacheDirty = true }
                statusMap[packId] = ExtDictPackStatus(downloaded = exists, enabled = isEnabled, wordCount = count)
            }
            if (countCacheDirty) ExtensionDictCkedCodec.savePackCountCache(cDir, countCache)
            return statusMap
        }

        if (activeSources.isEmpty()) {
            mappedExtDict = null; activeCacheFileName = null
            activeWordsByCode = emptyMap(); activeWordsByAbbr = emptyMap()
            ExtensionDictCkedCodec.cleanupStaleCacheFiles(cDir, activeFileName = null)
            _packStatuses.value = finishStatuses(null)
            _totalActiveWords.value = 0
            PinyinLexiconEpoch.bump()
            return@synchronized
        }

        val fingerprint = ExtensionDictCkedCodec.computeFingerprint(enabledIds, activeSources)
        var mapped: ExtensionDictCkedCodec.MappedExtDict? = null
        var mountedFile: File? = null
        var compiledPerFileCounts: List<Int>? = null

        // Fast cold start: directly mmap an existing valid versioned `.cked` matching fingerprint
        for (cand in ExtensionDictCkedCodec.findMatchingCacheFiles(cDir, fingerprint)) {
            val opened = ExtensionDictCkedCodec.openMapped(cand, expectedFingerprint = fingerprint)
            if (opened != null) { mapped = opened; mountedFile = cand; break }
        }
        // Cache miss: compile into a brand-new versioned `.cked` file (never overwrite an active mmap)
        if (mapped == null) {
            val targetFile = ExtensionDictCkedCodec.allocateVersionedCacheFile(cDir, fingerprint)
            val compileRes = runCatching {
                ExtensionDictCkedCodec.compileToFile(activeSources, fingerprint, targetFile, MAX_ACTIVE_WORDS)
            }.getOrNull()
            if (compileRes != null) {
                compiledPerFileCounts = compileRes.perFileCounts
                val opened = ExtensionDictCkedCodec.openMapped(targetFile, expectedFingerprint = fingerprint)
                if (opened != null) { mapped = opened; mountedFile = targetFile }
            }
        }

        if (mapped != null && mountedFile != null) {
            mappedExtDict = mapped
            activeCacheFileName = mountedFile.name
            activeWordsByCode = emptyMap()
            activeWordsByAbbr = emptyMap()
            ExtensionDictCkedCodec.cleanupStaleCacheFiles(cDir, activeFileName = mountedFile.name)
            _packStatuses.value = finishStatuses(compiledPerFileCounts)
            _totalActiveWords.value = mapped.totalActiveWords
            PinyinLexiconEpoch.bump()
            return@synchronized
        }

        // Fallback if CKED cache compilation/mapping failed due to extreme I/O error
        val ingested = ExtensionDictCkedCodec.ingestTsvSources(activeSources, MAX_ACTIVE_WORDS)
        mappedExtDict = null; activeCacheFileName = null
        activeWordsByCode = ingested.codeMap; activeWordsByAbbr = ingested.abbrMap
        _packStatuses.value = finishStatuses(ingested.perFileCounts)
        _totalActiveWords.value = ingested.totalWords
        PinyinLexiconEpoch.bump()
    }

    fun setPackEnabled(packId: String, enabled: Boolean) {
        val cur = appPrefs.settings.value.enabledExtDictPacks
        val next = if (enabled) cur + packId else cur - packId
        appPrefs.setEnabledExtDictPacks(next)
        reloadEnabledPacksFromDisk()
    }

    fun deletePack(packId: String) {
        val dir = appDir ?: return
        synchronized(reloadLock) {
            File(dir, "$packId.tsv").delete()
        }
        val cur = appPrefs.settings.value.enabledExtDictPacks
        if (packId in cur) appPrefs.setEnabledExtDictPacks(cur - packId)
        reloadEnabledPacksFromDisk()
    }

    /**
     * Fast line count of the imported local custom dictionary (`local_custom.tsv`); 0 when absent.
     */
    fun localCustomWordCount(): Int {
        val dir = appDir ?: return 0
        val file = File(dir, "local_custom.tsv")
        if (!file.exists() || file.length() <= 0L) return 0
        return countLinesFast(file)
    }

    /** Deletes the imported local custom dictionary (`local_custom.tsv`) and reloads enabled packs. */
    fun clearLocalCustomDict() {
        val dir = appDir ?: return
        synchronized(reloadLock) {
            File(dir, "local_custom.tsv").delete()
        }
        reloadEnabledPacksFromDisk()
    }

    suspend fun downloadAndInstallPack(context: Context, spec: ExtDictPackSpec): Result<Int> =
        withContext(Dispatchers.IO) {
            runCatching {
                pinyinDictIndex.ensureLoaded(context)
                val dir = appDir ?: File(context.applicationContext.filesDir, "ext_dicts").apply {
                    mkdirs()
                    appDir = this
                }
                if (cacheDir == null) {
                    cacheDir = File(context.applicationContext.noBackupFilesDir, CACHE_DIR_NAME).apply { mkdirs() }
                }
                if (spec.sources.isEmpty()) error("未配置下载地址")

                val parsedMap = LinkedHashMap<String, Pair<Int, String>>(4096) // "code\tword" -> (weight, abbr)
                for (source in spec.sources) {
                    val rawBytes = downloadVerifiedSource(source)
                    val rawText = rawBytes.toString(Charsets.UTF_8)
                    parseRimeOrWordListIntoWithAbbr(rawText, parsedMap)
                }
                if (parsedMap.isEmpty()) error("下载成功但未解析到有效词条")

                val writtenCount = parsedMap.size
                val outFile = File(dir, "${spec.id}.tsv")
                val tmpFile = File(dir, "${spec.id}.tsv.tmp")
                tmpFile.bufferedWriter(Charsets.UTF_8).use { bw ->
                    for ((key, pair) in parsedMap) {
                        bw.write(key)
                        bw.write('\t'.code)
                        bw.write(pair.first.toString())
                        if (pair.second.length in 2..8) {
                            bw.write('\t'.code)
                            bw.write(pair.second)
                        }
                        bw.newLine()
                    }
                }
                // Free large parsedMap BEFORE reloading all packs from disk to cut peak heap by ~50%!
                parsedMap.clear()
                synchronized(reloadLock) {
                    if (!tmpFile.renameTo(outFile)) {
                        tmpFile.copyTo(outFile, overwrite = true)
                        tmpFile.delete()
                    }
                }

                val cur = appPrefs.settings.value.enabledExtDictPacks
                appPrefs.setEnabledExtDictPacks(cur + spec.id)
                reloadEnabledPacksFromDisk()
                writtenCount
            }
        }

    /**
     * Auto-detects Sogou `.scel` binary cell dictionary vs UTF-8 text (`.dict.yaml` / `.txt` / `.tsv`)
     * and merges parsed entries directly into `local_custom.tsv`.
     */
    suspend fun importLocalDictBytes(context: Context, bytes: ByteArray): Result<Int> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (bytes.size > MAX_DOWNLOAD_TEXT_BYTES) {
                    throw IOException("本地词库体积超过 ${MAX_DOWNLOAD_TEXT_BYTES / (1024 * 1024)} MB 上限，已拒绝导入")
                }
                pinyinDictIndex.ensureLoaded(context)
                if (isSogouScelBytes(bytes)) {
                    val parsed = LinkedHashMap<String, Pair<Int, String>>(2048)
                    parseScelBytesInto(bytes, parsed)
                    if (parsed.isEmpty()) error("未从搜狗 .scel 中解析到有效词条")
                    mergeIntoLocalCustom(context, parsed)
                } else {
                    val rawText = bytes.toString(Charsets.UTF_8)
                    importLocalRimeDictText(context, rawText).getOrThrow()
                }
            }
        }

    suspend fun importLocalRimeDictText(context: Context, rawText: String): Result<Int> =
        withContext(Dispatchers.IO) {
            runCatching {
                pinyinDictIndex.ensureLoaded(context)
                val parsed = LinkedHashMap<String, Pair<Int, String>>(2048)
                parseRimeOrWordListIntoWithAbbr(rawText, parsed)
                if (parsed.isEmpty()) error("未解析到有效 Rime / 文本词条")
                mergeIntoLocalCustom(context, parsed)
            }
        }

    private fun mergeIntoLocalCustom(context: Context, parsed: LinkedHashMap<String, Pair<Int, String>>): Int {
        val dir = appDir ?: File(context.applicationContext.filesDir, "ext_dicts").apply {
            mkdirs()
            appDir = this
        }
        if (cacheDir == null) {
            cacheDir = File(context.applicationContext.noBackupFilesDir, CACHE_DIR_NAME).apply { mkdirs() }
        }
        val outFile = File(dir, "local_custom.tsv")
        if (outFile.exists()) {
            outFile.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { line ->
                    val parts = line.split('\t')
                    if (parts.size >= 2) {
                        val k = "${parts[0]}\t${parts[1]}"
                        val w = parts.getOrNull(2)?.toIntOrNull() ?: 8000
                        val ab = parts.getOrNull(3).orEmpty()
                        parsed.putIfAbsent(k, w to ab)
                    }
                }
            }
        }
        outFile.bufferedWriter(Charsets.UTF_8).use { bw ->
            for ((key, pair) in parsed) {
                bw.write(key)
                bw.write('\t'.code)
                bw.write(pair.first.toString())
                if (pair.second.length in 2..8) {
                    bw.write('\t'.code)
                    bw.write(pair.second)
                }
                bw.newLine()
            }
        }
        reloadEnabledPacksFromDisk()
        return parsed.size
    }

    /**
     * Checks the standard Sogou `.scel` cell-dictionary binary header magic:
     * `0x40 0x15 0x00 0x00 0x44/0x45 0x43 0x53 0x01`.
     */
    fun isSogouScelBytes(bytes: ByteArray): Boolean {
        if (bytes.size < 0x2630) return false
        return (bytes[0].toInt() and 0xFF) == 0x40 &&
            (bytes[1].toInt() and 0xFF) == 0x15 &&
            bytes[2].toInt() == 0 &&
            bytes[3].toInt() == 0 &&
            ((bytes[4].toInt() and 0xFF) == 0x44 || (bytes[4].toInt() and 0xFF) == 0x45) &&
            (bytes[5].toInt() and 0xFF) == 0x43 &&
            (bytes[6].toInt() and 0xFF) == 0x53 &&
            (bytes[7].toInt() and 0xFF) == 0x01
    }

    /**
     * Pure-Kotlin zero-dependency Sogou `.scel` binary parser.
     * Reads the UTF-16LE pinyin table at `0x1540` and Chinese phrase table starting at `0x2628`.
     */
    internal fun parseScelBytesInto(
        bytes: ByteArray,
        out: MutableMap<String, Pair<Int, String>>
    ) {
        if (!isSogouScelBytes(bytes)) return
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

        // 1. Parse Pinyin index table at 0x1540 (4-byte magic 0x9D 0x01 0x00 0x00)
        val pyTable = HashMap<Int, String>(512)
        var pos = 0x1540
        if (pos + 4 <= bytes.size &&
            (bytes[pos].toInt() and 0xFF) == 0x9D &&
            (bytes[pos + 1].toInt() and 0xFF) == 0x01
        ) {
            pos += 4
        }
        while (pos + 4 <= 0x2628 && pos + 4 <= bytes.size) {
            val idx = buf.getShort(pos).toInt() and 0xFFFF
            val byteLen = buf.getShort(pos + 2).toInt() and 0xFFFF
            pos += 4
            if (byteLen <= 0 || pos + byteLen > bytes.size) break
            val pyRaw = String(bytes, pos, byteLen, Charsets.UTF_16LE)
            pos += byteLen
            val pyClean = normalizeSingleSyllable(pyRaw)
            if (pyClean.isNotEmpty()) {
                pyTable[idx] = pyClean
            }
            if (pyRaw == "zuo") break
        }
        if (pyTable.isEmpty()) return

        // 2. Parse Chinese word groups starting at 0x2628
        pos = 0x2628
        while (pos + 4 <= bytes.size) {
            val sameCount = buf.getShort(pos).toInt() and 0xFFFF
            val pyIdxBytes = buf.getShort(pos + 2).toInt() and 0xFFFF
            pos += 4
            if (sameCount <= 0 || pyIdxBytes <= 0 || pyIdxBytes % 2 != 0 || pos + pyIdxBytes > bytes.size) break
            val pyCount = pyIdxBytes / 2
            val syls = ArrayList<String>(pyCount)
            var validPy = true
            for (k in 0 until pyCount) {
                val pIdx = buf.getShort(pos + k * 2).toInt() and 0xFFFF
                val syl = pyTable[pIdx]
                if (syl.isNullOrEmpty()) {
                    validPy = false
                } else {
                    syls.add(syl)
                }
            }
            pos += pyIdxBytes

            val fullCode = if (validPy) syls.joinToString("") else ""
            val abbrCode = if (validPy && syls.size in 2..8) {
                buildString(syls.size) { syls.forEach { append(it[0]) } }
            } else ""

            for (i in 0 until sameCount) {
                if (pos + 2 > bytes.size) return
                val wordByteLen = buf.getShort(pos).toInt() and 0xFFFF
                pos += 2
                if (wordByteLen <= 0 || pos + wordByteLen > bytes.size) return
                val word = String(bytes, pos, wordByteLen, Charsets.UTF_16LE).trim()
                pos += wordByteLen

                if (pos + 2 > bytes.size) return
                val extLen = buf.getShort(pos).toInt() and 0xFFFF
                pos += 2
                if (pos + extLen > bytes.size) return
                val freq = if (extLen >= 2) (buf.getShort(pos).toInt() and 0xFFFF) else 100
                pos += extLen

                if (validPy && fullCode.length in 2..64 && word.length in 1..24 && word.any { it.code in 0x4E00..0x9FFF }) {
                    val weight = (freq * 12 + 8000).coerceIn(1000, 300_000)
                    val key = "$fullCode\t$word"
                    val prev = out[key]
                    if (prev == null || weight > prev.first) {
                        out[key] = weight to abbrCode
                    }
                }
            }
        }
    }

    /**
     * Backward-compatible overload used by unit tests.
     */
    internal fun parseRimeOrWordListInto(
        rawText: String,
        out: MutableMap<String, Int>,
        charPinyinLookup: (Char) -> String? = { ch -> pinyinDictIndex.lookupPinyinsForChar(ch).firstOrNull() }
    ) {
        val withAbbr = LinkedHashMap<String, Pair<Int, String>>(256)
        parseRimeOrWordListIntoWithAbbr(rawText, withAbbr, charPinyinLookup)
        for ((k, v) in withAbbr) {
            val prev = out[k]
            if (prev == null || v.first > prev) out[k] = v.first
        }
    }

    internal fun parseRimeOrWordListIntoWithAbbr(
        rawText: String,
        out: MutableMap<String, Pair<Int, String>>,
        charPinyinLookup: (Char) -> String? = { ch -> pinyinDictIndex.lookupPinyinsForChar(ch).firstOrNull() },
        maxLines: Int = MAX_PARSED_LINES,
        maxLineLength: Int = MAX_LINE_LENGTH,
        maxEntries: Int = MAX_PARSED_ENTRIES
    ) {
        var inYamlHeader = false
        var sawYamlStart = false
        var lineCount = 0
        for (rawLine in rawText.lineSequence()) {
            lineCount++
            if (lineCount > maxLines) {
                throw IOException("词库行数超过 $maxLines 行上限，已中止解析")
            }
            if (rawLine.length > maxLineLength) {
                throw IOException("词库第 $lineCount 行超过 $maxLineLength 字符上限，已中止解析")
            }
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (line == "---") {
                inYamlHeader = true
                sawYamlStart = true
                continue
            }
            if (line == "..." && inYamlHeader) {
                inYamlHeader = false
                continue
            }
            if (inYamlHeader) continue
            if (!sawYamlStart && (line.startsWith("name:") || line.startsWith("version:") || line.startsWith("sort:"))) {
                continue
            }

            val parts = line.split('\t')
            val col0 = parts[0].trim()
            if (col0.isEmpty() || col0.length > 24) continue
            if (!col0.any { it.code in 0x4E00..0x9FFF }) continue

            var pinyinCode = ""
            var abbrCode = ""
            var weight = 400

            if (parts.size >= 2) {
                val col1 = parts[1].trim()
                val col1Digits = col1.toIntOrNull()
                if (col1Digits != null) {
                    weight = col1Digits.coerceIn(1, 500_000)
                } else {
                    val syls = parseNormalizedSyllables(col1)
                    if (syls.isNotEmpty()) {
                        pinyinCode = syls.joinToString("")
                        if (syls.size in 2..8) {
                            abbrCode = buildString(syls.size) { syls.forEach { append(it[0]) } }
                        }
                    }
                    if (parts.size >= 3) {
                        weight = parts[2].trim().replace("%", "").toIntOrNull()?.coerceIn(1, 500_000) ?: 400
                    }
                }
            }

            if (pinyinCode.isEmpty()) {
                val synth = synthesizePinyinSyllables(col0, charPinyinLookup)
                if (synth.isNotEmpty()) {
                    pinyinCode = synth.joinToString("")
                    if (synth.size in 2..8) {
                        abbrCode = buildString(synth.size) { synth.forEach { append(it[0]) } }
                    }
                }
            }
            if (pinyinCode.length in 2..64) {
                val key = "$pinyinCode\t$col0"
                val prev = out[key]
                if (prev == null) {
                    if (out.size >= maxEntries) continue
                    out[key] = weight to abbrCode
                } else if (weight > prev.first) {
                    out[key] = weight to abbrCode
                }
            }
        }
    }

    /**
     * Tier-3 extension-dict weight normalization: raw Rime pack weights (up to 500K, and up to 15K
     * for weightless rows) would otherwise outrank the whole base 45万-word dictionary, so cap them
     * by word length — 1-2 chars ~500, 3 chars ~3.5K, longer phrases ~6K. Ext packs stay a *bonus*
     * tier that can top up candidates without hijacking the base dict's #1.
     */
    fun normalizedExtWeight(word: String, rawWeight: Int): Int = when {
        word.length <= 2 -> rawWeight.coerceIn(1, 500)
        word.length == 3 -> rawWeight.coerceIn(1, 3_500)
        else -> rawWeight.coerceIn(1, 6_000)
    }

    private fun normalizeSingleSyllable(raw: String): String {
        val base = raw.trim().lowercase(Locale.ROOT).substringBefore(';')
        if (base.isEmpty()) return ""
        val sb = StringBuilder(base.length)
        for (ch in base) {
            when {
                ch in "ǖǘǚǜü" -> sb.append('v')
                ch in 'a'..'z' -> sb.append(ch)
                else -> {
                    val decomp = Normalizer.normalize(ch.toString(), Normalizer.Form.NFD)
                    for (c in decomp) {
                        if (c in 'a'..'z') sb.append(c)
                    }
                }
            }
        }
        val res = sb.toString()
        return if (res.isNotEmpty() && res[0] in "jqxy" && 'v' in res) res.replace('v', 'u') else res
    }

    private val WHITESPACE_REGEX = Regex("\\s+")

    private fun parseNormalizedSyllables(raw: String): List<String> {
        val tokens = raw.trim().split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<String>(tokens.size)
        for (t in tokens) {
            val s = normalizeSingleSyllable(t)
            if (s.isNotEmpty()) out.add(s)
        }
        return out
    }

    private fun synthesizePinyinSyllables(word: String, lookup: (Char) -> String?): List<String> {
        val out = ArrayList<String>(word.length)
        for (ch in word) {
            if (ch.code in 0x4E00..0x9FFF) {
                val py = lookup(ch) ?: return emptyList()
                out.add(py)
            } else if (ch in 'a'..'z' || ch in 'A'..'Z') {
                out.add(ch.lowercaseChar().toString())
            }
        }
        return out
    }

    internal fun buildMirrorCandidates(urlStr: String): List<String> =
        mirrorRouter.buildUrlCandidates(urlStr)

    internal fun downloadVerifiedSource(
        source: ExtDictSource,
        candidates: List<String> = buildMirrorCandidates(source.url),
        fetcher: (String, Int) -> ByteArray = { url, maxBytes ->
            downloadBytes(url, maxBytes = maxBytes, connectTimeoutMs = 7_500, readTimeoutMs = 22_000)
        }
    ): ByteArray {
        var lastErr: Throwable? = null
        for (cand in candidates) {
            val res = runCatching {
                val bytes = fetcher(cand, source.maxBytes)
                if (bytes.size > source.maxBytes) {
                    throw IOException("扩展词库响应超过 ${source.maxBytes} 字节上限，已拒绝")
                }
                ExtensionDictCatalog.verifySha256(bytes, source.expectedSha256, requireHash = true)
                bytes
            }
            if (res.isSuccess) return res.getOrThrow()
            lastErr = res.exceptionOrNull()
        }
        throw (lastErr ?: IOException("所有镜像源均下载或校验失败"))
    }

    private fun downloadBytes(
        urlStr: String,
        maxBytes: Int = MAX_DOWNLOAD_TEXT_BYTES,
        connectTimeoutMs: Int = 8_000,
        readTimeoutMs: Int = 22_000
    ): ByteArray {
        val resp = httpTransport.get(
            url = urlStr,
            headers = mapOf("Accept" to "text/plain, */*"),
            maxBytes = maxBytes,
            connectTimeoutMs = connectTimeoutMs,
            readTimeoutMs = readTimeoutMs,
            requireHttps = true
        )
        if (!resp.isSuccessful) {
            error("HTTP ${resp.code}")
        }
        return resp.body
    }

    private fun countLinesFast(file: File): Int = ExtensionDictCkedCodec.countLinesZeroGc(file)

    companion object {
        private const val MAX_ACTIVE_WORDS = ExtensionDictCkedCodec.DEFAULT_MAX_ACTIVE_WORDS
        internal const val MAX_DOWNLOAD_TEXT_BYTES = ExtensionDictCatalog.MAX_DOWNLOAD_TEXT_BYTES
        internal const val MAX_PARSED_LINES = ExtensionDictCatalog.MAX_PARSED_LINES
        internal const val MAX_LINE_LENGTH = ExtensionDictCatalog.MAX_LINE_LENGTH
        internal const val MAX_PARSED_ENTRIES = ExtensionDictCatalog.MAX_PARSED_ENTRIES
        private const val CACHE_DIR_NAME = "ext_dict_cache"

        fun normalizedExtWeight(word: String, rawWeight: Int): Int = when {
            word.length <= 2 -> rawWeight.coerceIn(1, 500)
            word.length == 3 -> rawWeight.coerceIn(1, 3_500)
            else -> rawWeight.coerceIn(1, 6_000)
        }
    }
}

/**
 * Reads at most [maxBytes] bytes from [input] and decodes them as UTF-8 text.
 */
internal fun readTextBounded(input: InputStream, maxBytes: Int): String =
    ExtensionDictCatalog.readBytesBounded(input, maxBytes).toString(Charsets.UTF_8)