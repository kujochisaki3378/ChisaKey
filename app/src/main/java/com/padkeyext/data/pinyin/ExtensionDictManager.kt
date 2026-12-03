package com.padkeyext.data.pinyin

import android.content.Context
import com.padkeyext.data.prefs.AppPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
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
 * On-demand downloadable specialty dictionary pack manager (keeps base APK strictly <10 MB!).
 *
 * Supports:
 * - 2/3-column Rime `.dict.yaml` (`word\tpinyin[\tweight]`)
 * - 1-column word-only Rime `.dict.yaml` / THUOCL `.txt` (auto-synthesizes pinyin via [PinyinDictIndex.lookupPinyinsForChar])
 * - Local storage in `filesDir/ext_dicts/<id>.tsv` + zero-allocation O(1) lookup for [PinyinEngine]
 */
object ExtensionDictManager {

    val catalog: List<ExtDictPackSpec> = listOf(
        ExtDictPackSpec(
            id = "chemistry",
            title = "化学与化工专业词库",
            category = "理工学科",
            description = "化合物、有机/无机化学、试剂与化工术语",
            sizeHint = "~188 KB",
            rawUrls = listOf("https://raw.githubusercontent.com/ziyunch/Rime/master/dict/c_chemistry.dict.yaml")
        ),
        ExtDictPackSpec(
            id = "geology",
            title = "地质与地理专业词库",
            category = "理工学科",
            description = "地质年代、岩石矿物、构造地貌与地理名词",
            sizeHint = "~41 KB",
            rawUrls = listOf("https://raw.githubusercontent.com/ziyunch/Rime/master/dict/c_geology.dict.yaml")
        ),
        ExtDictPackSpec(
            id = "medicine",
            title = "医学与药学专业词库",
            category = "医学健康",
            description = "中西医病症、解剖、药品与临床名词",
            sizeHint = "~962 KB",
            rawUrls = listOf("https://raw.githubusercontent.com/ziyunch/Rime/master/dict/c_medicine.dict.yaml")
        ),
        ExtDictPackSpec(
            id = "computer",
            title = "计算机与理工术语词库",
            category = "理工学科",
            description = "编程、算法、硬件、通信与工程术语",
            sizeHint = "~135 KB",
            rawUrls = listOf("https://raw.githubusercontent.com/ziyunch/Rime/master/dict/luna_pinyin.computer.dict.yaml")
        ),
        ExtDictPackSpec(
            id = "moegirl",
            title = "萌娘百科（动漫 · 新番 · 声优 · 热词）",
            category = "动漫游戏",
            description = "自动拉取最新 Release，涵盖新番、角色、声优与 ACGN 梗",
            sizeHint = "~4.1 MB",
            githubReleaseApiUrl = "https://api.github.com/repos/outloudvi/mw2fcitx/releases/latest",
            releaseAssetName = "moegirl.dict.yaml"
        ),
        ExtDictPackSpec(
            id = "anime_lite",
            title = "动漫精选轻享词库",
            category = "动漫游戏",
            description = "经典番剧、角色与二次元常用词（体积小、加载快）",
            sizeHint = "~448 KB",
            rawUrls = listOf("https://raw.githubusercontent.com/ziyunch/Rime/master/dict/luna_pinyin.anime.dict.yaml")
        ),
        ExtDictPackSpec(
            id = "game_all",
            title = "游戏综合 + 二游词库（原神 · 星铁）",
            category = "动漫游戏",
            description = "主机/网游术语 + 原神、崩坏：星穹铁道专有名词",
            sizeHint = "~990 KB",
            rawUrls = listOf(
                "https://raw.githubusercontent.com/ziyunch/Rime/master/dict/luna_pinyin.game.dict.yaml",
                "https://raw.githubusercontent.com/akass-org/mict/master/genshin_impact.dict.yaml",
                "https://raw.githubusercontent.com/akass-org/mict/master/honkai_star_rail.dict.yaml"
            )
        ),
        ExtDictPackSpec(
            id = "net_hot",
            title = "网络热词与流行语词库",
            category = "热词百科",
            description = "贴吧/弹幕/社区流行语与搜狗网络新词",
            sizeHint = "~550 KB",
            rawUrls = listOf(
                "https://raw.githubusercontent.com/ziyunch/Rime/master/dict/luna_pinyin.net.dict.yaml",
                "https://raw.githubusercontent.com/fkxxyz/rime-cloverpinyin/master/src/sogou_new_words.dict.yaml"
            )
        ),
        ExtDictPackSpec(
            id = "rime_ext",
            title = "雾凇全学科大词库（物理/百科/专名）",
            category = "热词百科",
            description = "来自 iDvel/rime-ice 扩展表，覆盖物理、科技与长尾百科词",
            sizeHint = "~11.9 MB",
            rawUrls = listOf("https://raw.githubusercontent.com/iDvel/rime-ice/main/cn_dicts/ext.dict.yaml")
        )
    )

    private const val MAX_ACTIVE_WORDS = 160_000
    private val reloadLock = Any()

    @Volatile
    private var appDir: File? = null

    @Volatile
    private var initialized = false

    @Volatile
    private var activeWordsByCode: Map<String, List<Pair<String, Int>>> = emptyMap()

    private val _packStatuses = MutableStateFlow<Map<String, ExtDictPackStatus>>(emptyMap())
    val packStatuses: StateFlow<Map<String, ExtDictPackStatus>> = _packStatuses.asStateFlow()

    private val _totalActiveWords = MutableStateFlow(0)
    val totalActiveWords: StateFlow<Int> = _totalActiveWords.asStateFlow()

    fun init(context: Context) {
        synchronized(reloadLock) {
            val dir = File(context.applicationContext.filesDir, "ext_dicts").apply { mkdirs() }
            appDir = dir
            if (initialized) return
            initialized = true
            reloadEnabledPacksFromDisk()
        }
    }

    fun lookup(cleanCode: String): List<Pair<String, Int>> {
        val map = activeWordsByCode
        if (map.isEmpty()) return emptyList()
        return map[cleanCode] ?: emptyList()
    }

    internal fun setEntriesForTest(entries: Map<String, List<Pair<String, Int>>>) {
        activeWordsByCode = entries
        _totalActiveWords.value = entries.values.sumOf { it.size }
    }

    fun reloadEnabledPacksFromDisk() = synchronized(reloadLock) {
        val dir = appDir ?: return@synchronized
        val enabledIds = AppPrefs.settings.value.enabledExtDictPacks
        val statusMap = LinkedHashMap<String, ExtDictPackStatus>()
        val merged = HashMap<String, MutableList<Pair<String, Int>>>(8192)
        var totalWords = 0

        for (spec in catalog) {
            val file = File(dir, "${spec.id}.tsv")
            val exists = file.exists() && file.length() > 0L
            val isEnabled = exists && spec.id in enabledIds
            var count = 0
            if (exists) {
                if (isEnabled && totalWords < MAX_ACTIVE_WORDS) {
                    runCatching {
                        file.bufferedReader(Charsets.UTF_8).useLines { lines ->
                            for (line in lines) {
                                if (totalWords + count >= MAX_ACTIVE_WORDS) break
                                val tab1 = line.indexOf('\t')
                                if (tab1 <= 0) continue
                                val code = line.substring(0, tab1)
                                val tab2 = line.indexOf('\t', tab1 + 1)
                                val word = if (tab2 > tab1) line.substring(tab1 + 1, tab2) else line.substring(tab1 + 1)
                                val weight = if (tab2 > tab1) line.substring(tab2 + 1).toIntOrNull() ?: 5000 else 5000
                                if (code.isNotEmpty() && word.isNotEmpty()) {
                                    val bucket = merged.getOrPut(code) { ArrayList(2) }
                                    if (bucket.none { it.first == word } && bucket.size < 12) {
                                        bucket.add(word to weight)
                                    }
                                    count++
                                }
                            }
                        }
                    }
                    totalWords += count
                } else {
                    count = countLinesFast(file)
                }
            }
            statusMap[spec.id] = ExtDictPackStatus(downloaded = exists, enabled = isEnabled, wordCount = count)
        }

        // Also load any custom imported local .dict.yaml packs saved as `local_custom.tsv`
        val customFile = File(dir, "local_custom.tsv")
        if (customFile.exists() && customFile.length() > 0L && totalWords < MAX_ACTIVE_WORDS) {
            runCatching {
                customFile.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        if (totalWords >= MAX_ACTIVE_WORDS) break
                        val tab1 = line.indexOf('\t')
                        if (tab1 <= 0) continue
                        val code = line.substring(0, tab1)
                        val tab2 = line.indexOf('\t', tab1 + 1)
                        val word = if (tab2 > tab1) line.substring(tab1 + 1, tab2) else line.substring(tab1 + 1)
                        val weight = if (tab2 > tab1) line.substring(tab2 + 1).toIntOrNull() ?: 8000 else 8000
                        if (code.isNotEmpty() && word.isNotEmpty()) {
                            val bucket = merged.getOrPut(code) { ArrayList(2) }
                            if (bucket.none { it.first == word } && bucket.size < 12) {
                                bucket.add(word to weight)
                            }
                            totalWords++
                        }
                    }
                }
            }
        }

        activeWordsByCode = merged
        _packStatuses.value = statusMap
        _totalActiveWords.value = totalWords
    }

    fun setPackEnabled(packId: String, enabled: Boolean) {
        val cur = AppPrefs.settings.value.enabledExtDictPacks
        val next = if (enabled) cur + packId else cur - packId
        AppPrefs.setEnabledExtDictPacks(next)
        reloadEnabledPacksFromDisk()
    }

    fun deletePack(packId: String) {
        val dir = appDir ?: return
        File(dir, "$packId.tsv").delete()
        val cur = AppPrefs.settings.value.enabledExtDictPacks
        if (packId in cur) AppPrefs.setEnabledExtDictPacks(cur - packId)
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
                val urls = ArrayList<String>(spec.rawUrls)
                if (spec.githubReleaseApiUrl != null && spec.releaseAssetName != null) {
                    val resolved = resolveGithubReleaseAssetUrl(spec.githubReleaseApiUrl, spec.releaseAssetName)
                        ?: error("未找到最新 Release 词库资源")
                    urls.add(resolved)
                }
                if (urls.isEmpty()) error("未配置下载地址")

                val parsedMap = LinkedHashMap<String, Int>(4096) // "code\tword" -> weight
                for (u in urls) {
                    val rawText = downloadText(u)
                    parseRimeOrWordListInto(rawText, parsedMap)
                }
                if (parsedMap.isEmpty()) error("下载成功但未解析到有效词条")

                val outFile = File(dir, "${spec.id}.tsv")
                val tmpFile = File(dir, "${spec.id}.tsv.tmp")
                tmpFile.bufferedWriter(Charsets.UTF_8).use { bw ->
                    for ((key, weight) in parsedMap) {
                        bw.write(key)
                        bw.write('\t'.code)
                        bw.write(weight.toString())
                        bw.newLine()
                    }
                }
                if (outFile.exists()) outFile.delete()
                tmpFile.renameTo(outFile)

                val cur = AppPrefs.settings.value.enabledExtDictPacks
                AppPrefs.setEnabledExtDictPacks(cur + spec.id)
                reloadEnabledPacksFromDisk()
                parsedMap.size
            }
        }

    suspend fun importLocalRimeDictText(context: Context, rawText: String): Result<Int> =
        withContext(Dispatchers.IO) {
            runCatching {
                PinyinDictIndex.ensureLoaded(context)
                val dir = appDir ?: File(context.applicationContext.filesDir, "ext_dicts").apply {
                    mkdirs()
                    appDir = this
                }
                val parsed = LinkedHashMap<String, Int>(2048)
                parseRimeOrWordListInto(rawText, parsed)
                if (parsed.isEmpty()) error("未解析到有效 Rime 词条")

                val outFile = File(dir, "local_custom.tsv")
                // Merge with existing local_custom.tsv
                if (outFile.exists()) {
                    outFile.bufferedReader(Charsets.UTF_8).useLines { lines ->
                        lines.forEach { line ->
                            val lastTab = line.lastIndexOf('\t')
                            if (lastTab > 0) {
                                val k = line.substring(0, lastTab)
                                val w = line.substring(lastTab + 1).toIntOrNull() ?: 8000
                                parsed.putIfAbsent(k, w)
                            }
                        }
                    }
                }
                outFile.bufferedWriter(Charsets.UTF_8).use { bw ->
                    for ((key, weight) in parsed) {
                        bw.write(key)
                        bw.write('\t'.code)
                        bw.write(weight.toString())
                        bw.newLine()
                    }
                }
                reloadEnabledPacksFromDisk()
                parsed.size
            }
        }

    /**
     * Parses BOTH:
     * 1. Rime `.dict.yaml` with explicit pinyin (`词条\tpin yin[\tweight]`)
     * 2. Word-only Rime `.dict.yaml` or THUOCL `.txt` (`词条[\tweight]`) by auto-synthesizing pinyin from [PinyinDictIndex]
     */
    internal fun parseRimeOrWordListInto(
        rawText: String,
        out: MutableMap<String, Int>,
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
            if (col0.isEmpty() || col0.length > 16) continue
            // Skip non-Chinese metadata lines
            if (!col0.any { it.code in 0x4E00..0x9FFF }) continue

            var pinyinCode = ""
            var weight = 12_000

            if (parts.size >= 2) {
                val col1 = parts[1].trim()
                val col1Digits = col1.toIntOrNull()
                if (col1Digits != null) {
                    // THUOCL format: `词条\t频次`
                    weight = col1Digits.coerceIn(100, 500_000)
                } else {
                    // Standard Rime format: `词条\tpin yin[\tweight]`
                    val cleaned = cleanRimePinyin(col1)
                    if (cleaned.isNotEmpty()) {
                        pinyinCode = cleaned
                    }
                    if (parts.size >= 3) {
                        weight = parts[2].trim().replace("%", "").toIntOrNull()?.coerceIn(100, 500_000) ?: 12_000
                    }
                }
            }

            if (pinyinCode.isEmpty()) {
                pinyinCode = synthesizePinyinForWord(col0, charPinyinLookup)
            }
            if (pinyinCode.length in 2..36) {
                val key = "$pinyinCode\t$col0"
                val prev = out[key]
                if (prev == null || weight > prev) {
                    out[key] = weight
                }
            }
        }
    }

    private fun cleanRimePinyin(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw.lowercase(Locale.ROOT)) {
            when {
                ch in 'a'..'z' -> sb.append(ch)
                ch == 'ü' -> sb.append('v')
            }
        }
        return sb.toString()
    }

    private fun synthesizePinyinForWord(word: String, lookup: (Char) -> String?): String {
        val sb = StringBuilder(word.length * 4)
        for (ch in word) {
            if (ch.code in 0x4E00..0x9FFF) {
                val py = lookup(ch) ?: return ""
                sb.append(py)
            } else if (ch in 'a'..'z' || ch in 'A'..'Z') {
                sb.append(ch.lowercaseChar())
            }
        }
        return sb.toString()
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

    private fun downloadText(urlStr: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12_000
            readTimeout = 25_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "ChisaKey-IME/1.6.1")
            setRequestProperty("Accept", "application/vnd.github+json, text/plain, */*")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                error("HTTP $code")
            }
            return BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun countLinesFast(file: File): Int = runCatching {
        var n = 0
        file.bufferedReader(Charsets.UTF_8).useLines { lines -> lines.forEach { n++ } }
        n
    }.getOrDefault(0)
}
