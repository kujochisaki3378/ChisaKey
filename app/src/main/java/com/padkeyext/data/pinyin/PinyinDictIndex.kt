package com.padkeyext.data.pinyin

import android.content.Context
import android.util.Log
import com.padkeyext.data.prefs.AppPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

data class DictWord(
    val word: String,
    val fullCode: String,
    val abbrCode: String,
    val syllableCount: Int,
    val weight: Int,
    val pyField: String = ""
)

/**
 * In-memory index over ~118K rime-ice single characters, base phrases, ext spoken phrases,
 * plus optional live-synced hotwords cached locally in filesDir.
 */
object PinyinDictIndex {

    private const val TAG = "PadKeyExtPinyin"
    private const val ASSET_NAME = "pinyin_dict.bin"
    private const val HOTWORDS_CACHE_FILE = "hotwords_cache.tsv"
    private const val HOTWORDS_URL = "https://raw.githubusercontent.com/iDvel/rime-ice/main/cn_dicts/ext.dict.yaml"

    private val loadLock = Any()

    @Volatile
    private var isLoaded = false

    @Volatile
    private var baseTotalCount = 0

    @Volatile
    private var fullMap: Map<String, List<DictWord>> = emptyMap()

    @Volatile
    private var abbrMap: Map<String, List<DictWord>> = emptyMap()

    @Volatile
    private var prefix2Map: Map<String, List<DictWord>> = emptyMap()

    @Volatile
    private var prefix1Map: Map<Char, List<DictWord>> = emptyMap()

    @Volatile
    private var hotFullMap: Map<String, List<DictWord>> = emptyMap()

    @Volatile
    private var hotAbbrMap: Map<String, List<DictWord>> = emptyMap()

    private val _loadedCount = MutableStateFlow(0)
    val loadedCount: StateFlow<Int> = _loadedCount.asStateFlow()

    suspend fun ensureLoaded(context: Context) {
        if (isLoaded) return
        withContext(Dispatchers.IO) {
            synchronized(loadLock) {
                if (isLoaded) return@synchronized
                val startMs = System.currentTimeMillis()
                try {
                    val total = context.assets.open(ASSET_NAME).use { raw ->
                        loadBaseFromStream(raw)
                    }

                    val hotCount = loadCachedHotwordsInternal(context)
                    _loadedCount.value = baseTotalCount + hotCount
                    val elapsed = System.currentTimeMillis() - startMs
                    Log.i(TAG, "Loaded $total base + $hotCount hotword pinyin entries in ${elapsed}ms")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to load $ASSET_NAME", e)
                }
            }
        }
    }

    internal fun loadFromStreamForTest(inputStream: java.io.InputStream) {
        synchronized(loadLock) {
            val total = loadBaseFromStream(inputStream)
            hotFullMap = emptyMap()
            hotAbbrMap = emptyMap()
            _loadedCount.value = total
        }
    }

    private fun loadBaseFromStream(raw: java.io.InputStream): Int {
        val full = HashMap<String, MutableList<DictWord>>(32_768)
        val abbr = HashMap<String, MutableList<DictWord>>(16_384)
        val p2 = HashMap<String, MutableList<DictWord>>(512)
        val p1 = HashMap<Char, MutableList<DictWord>>(32)
        var total = 0

        GZIPInputStream(raw).use { gz ->
            BufferedReader(InputStreamReader(gz, Charsets.UTF_8)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    val dw = parseTsvLine(line)
                    if (dw != null) {
                        full.getOrPut(dw.fullCode) { ArrayList(4) }.add(dw)
                        if (dw.syllableCount == 1 && dw.fullCode.isNotEmpty()) {
                            p1.getOrPut(dw.fullCode[0]) { ArrayList(64) }.add(dw)
                        }
                        if (dw.syllableCount in 2..6) {
                            val abbrList = abbr.getOrPut(dw.abbrCode) { ArrayList(4) }
                            if (abbrList.size < 24) abbrList.add(dw)
                        }
                        if (dw.fullCode.length >= 2) {
                            val pList = p2.getOrPut(dw.fullCode.substring(0, 2)) { ArrayList(32) }
                            if (pList.size < 120) pList.add(dw)
                        }
                        total++
                    }
                    line = reader.readLine()
                }
            }
        }

        fullMap = full
        abbrMap = abbr
        prefix2Map = p2
        prefix1Map = p1.mapValues { (_, list) ->
            list.sortedByDescending { it.weight }.distinctBy { it.word }.take(18)
        }
        baseTotalCount = total
        isLoaded = true
        return total
    }

    private fun parseTsvLine(line: String): DictWord? {
        val tab1 = line.indexOf('\t')
        if (tab1 <= 0) return null
        val tab2 = line.indexOf('\t', tab1 + 1)
        val word = line.substring(0, tab1)
        val pyField = if (tab2 > tab1) line.substring(tab1 + 1, tab2) else line.substring(tab1 + 1)
        val weight = if (tab2 > tab1) line.substring(tab2 + 1).toIntOrNull() ?: 1 else 1
        val parts = pyField.split(' ').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        val fullCode = parts.joinToString("")
        val abbrCode = buildString(parts.size) { parts.forEach { append(it[0]) } }
        return DictWord(
            word = word,
            fullCode = fullCode,
            abbrCode = abbrCode,
            syllableCount = parts.size,
            weight = weight,
            pyField = pyField
        )
    }

    private fun loadCachedHotwordsInternal(context: Context): Int {
        val file = File(context.filesDir, HOTWORDS_CACHE_FILE)
        if (!file.exists()) return 0
        val hFull = HashMap<String, MutableList<DictWord>>(8192)
        val hAbbr = HashMap<String, MutableList<DictWord>>(4096)
        var count = 0
        try {
            file.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { line ->
                    val dw = parseTsvLine(line) ?: return@forEach
                    hFull.getOrPut(dw.fullCode) { ArrayList(2) }.add(dw)
                    if (dw.syllableCount in 2..6) {
                        val list = hAbbr.getOrPut(dw.abbrCode) { ArrayList(2) }
                        if (list.size < 16) list.add(dw)
                    }
                    count++
                }
            }
            hotFullMap = hFull
            hotAbbrMap = hAbbr
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load cached hotwords", e)
        }
        return count
    }

    suspend fun syncHotwords(context: Context): Result<Int> = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            val url = URL(HOTWORDS_URL)
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 12_000
                setRequestProperty("User-Agent", "PadKeyExt/1.0")
            }
            if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                return@withContext Result.failure(IllegalStateException("HTTP ${conn.responseCode}"))
            }

            val entries = ArrayList<String>(30_000)
            val pyRegex = Regex("^[a-z ]+$")
            var afterHeader = false
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                var line = reader.readLine()
                while (line != null && entries.size < 30_000) {
                    if (!afterHeader) {
                        if (line.trim() == "...") afterHeader = true
                        line = reader.readLine()
                        continue
                    }
                    if (line.isNotEmpty() && !line.startsWith("#")) {
                        val parts = line.split('\t')
                        if (parts.size >= 2) {
                            val word = parts[0].trim()
                            val py = parts[1].trim().lowercase()
                            val wt = parts.getOrNull(2)?.trim()?.toIntOrNull() ?: 500
                            if (word.length in 2..6 && pyRegex.matches(py)) {
                                entries.add("$word\t$py\t$wt")
                            }
                        }
                    }
                    line = reader.readLine()
                }
            }

            val cacheFile = File(context.filesDir, HOTWORDS_CACHE_FILE)
            cacheFile.bufferedWriter(Charsets.UTF_8).use { writer ->
                for (entry in entries) {
                    writer.write(entry)
                    writer.newLine()
                }
            }

            val loaded = loadCachedHotwordsInternal(context)
            _loadedCount.value = baseTotalCount + loaded
            AppPrefs.setLastHotwordSyncTime(System.currentTimeMillis())
            Log.i(TAG, "Synced $loaded hotwords cleanly")
            Result.success(loaded)
        } catch (e: Exception) {
            Log.e(TAG, "Hotword sync failed", e)
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    fun lookupFull(code: String): List<DictWord> {
        val base = fullMap[code]
        val hot = hotFullMap[code]
        return when {
            hot == null -> base.orEmpty()
            base == null -> hot
            else -> base + hot
        }
    }

    fun lookupAbbr(abbr: String): List<DictWord> {
        val base = abbrMap[abbr]
        val hot = hotAbbrMap[abbr]
        return when {
            hot == null -> base.orEmpty()
            base == null -> hot
            else -> base + hot
        }
    }

    fun lookupPrefix(prefix: String, limit: Int = 18): List<DictWord> {
        if (prefix.length < 2) return emptyList()
        val bucket = prefix2Map[prefix.substring(0, 2)] ?: return emptyList()
        return bucket.asSequence()
            .filter { it.fullCode.startsWith(prefix) }
            .take(limit)
            .toList()
    }

    fun lookupInitialSingleChars(initial: Char, limit: Int = 14): List<DictWord> {
        return prefix1Map[initial.lowercaseChar()]?.take(limit).orEmpty()
    }
}
