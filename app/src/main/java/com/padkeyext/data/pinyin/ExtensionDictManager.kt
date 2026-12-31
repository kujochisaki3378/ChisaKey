package com.padkeyext.data.pinyin

import android.content.Context
import com.padkeyext.data.prefs.AppPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.Normalizer
import java.util.Locale

data class ExtDictPackSpec(
    val id: String,
    val title: String,
    val category: String,
    val description: String,
    val sizeHint: String,
    val rawUrls: List<String> = emptyList(),
    val githubReleaseApiUrl: String? = null,
    val releaseAssetName: String? = null
)

data class ExtDictPackStatus(
    val downloaded: Boolean,
    val enabled: Boolean,
    val wordCount: Int
)

/**
 * On-demand downloadable specialty dictionary pack manager (2026 active sources: Wanxiang, Rime-Frost,
 * Rime-Ice, Moegirlpedia) + native local `.dict.yaml` / `.txt` / Sogou `.scel` binary import!
 *
 * Supports:
 * - 2/3-column Rime `.dict.yaml` (including tone-marked Wanxiang pinyin & `;aux` codes)
 * - 1-column word-only Rime `.dict.yaml` / THUOCL `.txt` (auto-synthesizes pinyin via [PinyinDictIndex])
 * - Native Sogou `.scel` cell-dictionary binary format (zero desktop conversion required!)
 * - Full-code (`lookup`) AND initial-abbreviation (`lookupAbbr`) O(1) indexing up to 450,000 words
 */
object ExtensionDictManager {

    val catalog: List<ExtDictPackSpec> = listOf(
        // ── 理工学科 ──
        ExtDictPackSpec(
            id = "frost_computer",
            title = "白霜 · 计算机与编程词库",
            category = "理工学科",
            description = "来自 gaboolic/rime-frost 现役细胞库：AI、大模型、编程、算法与硬件术语",
            sizeHint = "~420 KB",
            rawUrls = listOf("https://raw.githubusercontent.com/gaboolic/rime-frost/master/cn_dicts_cell/computer.dict.yaml")
        ),
        ExtDictPackSpec(
            id = "frost_shulihua",
            title = "白霜 · 数理化综合词库",
            category = "理工学科",
            description = "数学、物理、化学高频学科名词（白霜现代语料重校）",
            sizeHint = "~350 KB",
            rawUrls = listOf("https://raw.githubusercontent.com/gaboolic/rime-frost/master/cn_dicts_cell/shulihua.dict.yaml")
        ),
        ExtDictPackSpec(
            id = "wanxiang_huaxue",
            title = "万象 · 化学与化工全库",
            category = "理工学科",
            description = "来自 amzxyz/rime-wanxiang-data 日更表：化合物、试剂与有机/无机化学",
            sizeHint = "~1.4 MB",
            rawUrls = listOf("https://raw.githubusercontent.com/amzxyz/rime-wanxiang-data/main/dicts/huaxue.dict.yaml")
        ),
        ExtDictPackSpec(
            id = "frost_geography",
            title = "白霜 · 地理与地质词库",
            category = "理工学科",
            description = "地貌、地质、气候与地理专业名词（白霜现役细胞库）",
            sizeHint = "~260 KB",
            rawUrls = listOf("https://raw.githubusercontent.com/gaboolic/rime-frost/master/cn_dicts_cell/geography.dict.yaml")
        ),
        // ── 医学健康 ──
        ExtDictPackSpec(
            id = "wanxiang_medicine",
            title = "万象 · 医学与药品专业全库",
            category = "医学健康",
            description = "万象日更医学表 + 药品表：临床病症、解剖、西药/中成药名称",
            sizeHint = "~1.9 MB",
            rawUrls = listOf(
                "https://raw.githubusercontent.com/amzxyz/rime-wanxiang-data/main/dicts/yixue.dict.yaml",
                "https://raw.githubusercontent.com/amzxyz/rime-wanxiang-data/main/dicts/yaopin.dict.yaml"
            )
        ),
        ExtDictPackSpec(
            id = "frost_medication",
            title = "白霜 · 医药轻享细胞库",
            category = "医学健康",
            description = "白霜精校医药高频词（体积更轻、日常看病/查药够用）",
            sizeHint = "~460 KB",
            rawUrls = listOf("https://raw.githubusercontent.com/gaboolic/rime-frost/master/cn_dicts_cell/medication.dict.yaml")
        ),
        // ── 动漫游戏 ──
        ExtDictPackSpec(
            id = "moegirl",
            title = "萌娘百科（动漫 · 新番 · 声优 · 热梗）",
            category = "动漫游戏",
            description = "自动拉取 outloudvi/mw2fcitx 最新 Release，涵盖新番、角色与 ACGN 梗",
            sizeHint = "~4.2 MB",
            githubReleaseApiUrl = "https://api.github.com/repos/outloudvi/mw2fcitx/releases/latest",
            releaseAssetName = "moegirl.dict.yaml"
        ),
        ExtDictPackSpec(
            id = "frost_game",
            title = "白霜 · 游戏综合 + 二游词库（原神 · 星铁）",
            category = "动漫游戏",
            description = "白霜现役游戏细胞库 + 原神 / 崩坏：星穹铁道专有名词",
            sizeHint = "~1.1 MB",
            rawUrls = listOf(
                "https://raw.githubusercontent.com/gaboolic/rime-frost/master/cn_dicts_cell/game.dict.yaml",
                "https://raw.githubusercontent.com/akass-org/mict/master/genshin_impact.dict.yaml",
                "https://raw.githubusercontent.com/akass-org/mict/master/honkai_star_rail.dict.yaml"
            )
        ),
        // ── 热词百科 ──
        ExtDictPackSpec(
            id = "frost_exthot",
            title = "白霜 · 现代网络热词与影视传媒",
            category = "热词百科",
            description = "白霜持续维护的社区流行语、新梗、影视综艺与媒体词汇",
            sizeHint = "~850 KB",
            rawUrls = listOf(
                "https://raw.githubusercontent.com/gaboolic/rime-frost/master/cn_dicts_cell/exthot.dict.yaml",
                "https://raw.githubusercontent.com/gaboolic/rime-frost/master/cn_dicts_cell/media.dict.yaml"
            )
        ),
        ExtDictPackSpec(
            id = "frost_life",
            title = "白霜 · 美食 · 体育 · 音乐 · 历史文史",
            category = "热词百科",
            description = "涵盖日常美食、体育赛事、音乐、成语与文史精选细胞词库",
            sizeHint = "~1.2 MB",
            rawUrls = listOf(
                "https://raw.githubusercontent.com/gaboolic/rime-frost/master/cn_dicts_cell/food.dict.yaml",
                "https://raw.githubusercontent.com/gaboolic/rime-frost/master/cn_dicts_cell/sport.dict.yaml",
                "https://raw.githubusercontent.com/gaboolic/rime-frost/master/cn_dicts_cell/music.dict.yaml",
                "https://raw.githubusercontent.com/gaboolic/rime-frost/master/cn_dicts_cell/idiom.dict.yaml"
            )
        ),
        ExtDictPackSpec(
            id = "wanxiang_diming",
            title = "万象 · 全国地名与古诗词词库",
            category = "热词百科",
            description = "万象日更全国省市县乡地名 + 生物物种 + 名人表",
            sizeHint = "~6.2 MB",
            rawUrls = listOf(
                "https://raw.githubusercontent.com/amzxyz/rime-wanxiang-data/main/dicts/diming.dict.yaml",
                "https://raw.githubusercontent.com/amzxyz/rime-wanxiang-data/main/dicts/mingren.dict.yaml"
            )
        ),
        ExtDictPackSpec(
            id = "frost_tencent",
            title = "白霜 · 腾讯大模型语料大词库",
            category = "热词百科",
            description = "来自 gaboolic/rime-frost 的高质量现代互联网词频扩展大表",
            sizeHint = "~12.5 MB",
            rawUrls = listOf("https://raw.githubusercontent.com/gaboolic/rime-frost/master/cn_dicts/tencent.dict.yaml")
        ),
        ExtDictPackSpec(
            id = "rime_ext",
            title = "雾凇 · 全学科长尾扩展大词库",
            category = "热词百科",
            description = "来自 iDvel/rime-ice 扩展表，覆盖物理、科技与长尾百科词",
            sizeHint = "~11.9 MB",
            rawUrls = listOf("https://raw.githubusercontent.com/iDvel/rime-ice/main/cn_dicts/ext.dict.yaml")
        )
    )

    private const val MAX_ACTIVE_WORDS = ExtensionDictCkedCodec.DEFAULT_MAX_ACTIVE_WORDS
    private const val MAX_DOWNLOAD_TEXT_BYTES = 24 * 1024 * 1024
    private const val CACHE_DIR_NAME = "ext_dict_cache"
    private val reloadLock = Any()

    @Volatile
    private var appDir: File? = null

    @Volatile
    private var cacheDir: File? = null

    @Volatile
    private var initialized = false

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

    internal fun setEntriesForTest(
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

    internal fun initDirsForTest(dictDir: File, ckedCacheDir: File) = synchronized(reloadLock) {
        appDir = dictDir.apply { mkdirs() }
        cacheDir = ckedCacheDir.apply { mkdirs() }
        initialized = true
    }

    internal fun resetForTest() = synchronized(reloadLock) {
        appDir = null; cacheDir = null; initialized = false
        mappedExtDict = null; activeCacheFileName = null
        activeWordsByCode = emptyMap(); activeWordsByAbbr = emptyMap()
        _packStatuses.value = emptyMap(); _totalActiveWords.value = 0
    }

    internal fun isUsingMappedDictForTest(): Boolean = mappedExtDict != null
    internal fun activeCacheFileNameForTest(): String? = activeCacheFileName

    fun reloadEnabledPacksFromDisk() = synchronized(reloadLock) {
        val dir = appDir ?: return@synchronized
        val cDir = cacheDir ?: File(dir, CACHE_DIR_NAME).apply { mkdirs(); cacheDir = this }
        val enabledIds = AppPrefs.settings.value.enabledExtDictPacks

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
        val cur = AppPrefs.settings.value.enabledExtDictPacks
        val next = if (enabled) cur + packId else cur - packId
        AppPrefs.setEnabledExtDictPacks(next)
        reloadEnabledPacksFromDisk()
    }

    fun deletePack(packId: String) {
        val dir = appDir ?: return
        synchronized(reloadLock) {
            File(dir, "$packId.tsv").delete()
        }
        val cur = AppPrefs.settings.value.enabledExtDictPacks
        if (packId in cur) AppPrefs.setEnabledExtDictPacks(cur - packId)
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
                PinyinDictIndex.ensureLoaded(context)
                val dir = appDir ?: File(context.applicationContext.filesDir, "ext_dicts").apply {
                    mkdirs()
                    appDir = this
                }
                if (cacheDir == null) {
                    cacheDir = File(context.applicationContext.noBackupFilesDir, CACHE_DIR_NAME).apply { mkdirs() }
                }
                val urls = ArrayList<String>(spec.rawUrls)
                if (spec.githubReleaseApiUrl != null && spec.releaseAssetName != null) {
                    val resolved = runCatching {
                        resolveGithubReleaseAssetUrl(spec.githubReleaseApiUrl, spec.releaseAssetName)
                    }.getOrNull()
                    if (resolved != null) {
                        urls.add(resolved)
                    } else {
                        // Direct `/releases/latest/download/<asset>` fallback (works via domestic mirrors even if api.github.com is blocked)
                        val repoPath = spec.githubReleaseApiUrl
                            .removePrefix("https://api.github.com/repos/")
                            .removeSuffix("/releases/latest")
                        urls.add("https://github.com/$repoPath/releases/latest/download/${spec.releaseAssetName}")
                    }
                }
                if (urls.isEmpty()) error("未配置下载地址")

                val parsedMap = LinkedHashMap<String, Pair<Int, String>>(4096) // "code\tword" -> (weight, abbr)
                for (u in urls) {
                    val rawText = downloadTextWithMirrors(u)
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

                val cur = AppPrefs.settings.value.enabledExtDictPacks
                AppPrefs.setEnabledExtDictPacks(cur + spec.id)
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
                PinyinDictIndex.ensureLoaded(context)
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
                PinyinDictIndex.ensureLoaded(context)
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
        charPinyinLookup: (Char) -> String? = { ch -> PinyinDictIndex.lookupPinyinsForChar(ch).firstOrNull() }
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
        charPinyinLookup: (Char) -> String? = { ch -> PinyinDictIndex.lookupPinyinsForChar(ch).firstOrNull() }
    ) {
        var inYamlHeader = false
        var sawYamlStart = false
        for (rawLine in rawText.lineSequence()) {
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
                if (prev == null || weight > prev.first) {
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

    private fun resolveGithubReleaseAssetUrl(apiUrl: String, assetName: String): String? {
        val jsonStr = downloadText(apiUrl)
        val obj = JSONObject(jsonStr)
        val assets = obj.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val item = assets.optJSONObject(i) ?: continue
            if (item.optString("name").equals(assetName, ignoreCase = true)) {
                return item.optString("browser_download_url").takeIf { it.isNotBlank() }
            }
        }
        return null
    }

    internal fun buildMirrorCandidates(urlStr: String): List<String> =
        com.padkeyext.data.prefs.GithubMirrorRouter.buildUrlCandidates(urlStr)

    private fun downloadTextWithMirrors(urlStr: String): String {
        val candidates = buildMirrorCandidates(urlStr)
        var lastErr: Throwable? = null
        for (cand in candidates) {
            val res = runCatching { downloadText(cand, connectTimeoutMs = 7_500, readTimeoutMs = 22_000) }
            if (res.isSuccess) return res.getOrThrow()
            lastErr = res.exceptionOrNull()
        }
        throw (lastErr ?: IllegalStateException("所有镜像源均下载失败"))
    }

    private fun downloadText(
        urlStr: String,
        connectTimeoutMs: Int = 8_000,
        readTimeoutMs: Int = 22_000
    ): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "ChisaKey-IME/1.7")
            setRequestProperty("Accept", "application/vnd.github+json, text/plain, */*")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                error("HTTP $code")
            }
            return readTextBounded(conn.inputStream, MAX_DOWNLOAD_TEXT_BYTES)
        } finally {
            conn.disconnect()
        }
    }

    private fun countLinesFast(file: File): Int = ExtensionDictCkedCodec.countLinesZeroGc(file)
}

/**
 * Reads at most [maxBytes] bytes from [input] and decodes them as UTF-8 text.
 * Aborts with a clear [IOException] as soon as the cap is exceeded instead of buffering
 * an unbounded / hostile HTTP response into memory.
 */
internal fun readTextBounded(input: InputStream, maxBytes: Int): String {
    val buffer = ByteArray(16 * 1024)
    val out = ByteArrayOutputStream(32 * 1024)
    var total = 0
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        total += read
        if (total > maxBytes) throw IOException("响应内容超过 ${maxBytes} 字节上限，已中止读取")
        out.write(buffer, 0, read)
    }
    return out.toByteArray().toString(Charsets.UTF_8)
}