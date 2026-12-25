package com.padkeyext.data.japanese

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.DataInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.util.zip.GZIPInputStream

data class JapaneseEntry(
    val surface: String,
    val cost: Int,
    val lid: Short = 0,
    val rid: Short = 0
)

/**
 * In-memory index over ~280K Mozc Japanese reading->surface entries + 6-field POS connection matrix.
 */
object JapaneseDictIndex {

    private const val TAG = "PadKeyExtJapanese"
    private const val ASSET_NAME = "japanese_dict.bin"
    private const val CONN_ASSET_NAME = "japanese_conn.bin"
    private const val SINGLE_KANJI_ASSET_NAME = "japanese_single_kanji.bin"

    private val loadLock = Any()

    @Volatile
    private var isLoaded = false

    @Volatile
    private var isConnLoaded = false

    @Volatile
    private var isSingleKanjiLoaded = false

    @Volatile
    private var readingMap: Map<String, List<JapaneseEntry>> = emptyMap()

    @Volatile
    private var sortedReadings: Array<String> = emptyArray()

    @Volatile
    private var connPosCount: Int = 0

    @Volatile
    private var connMatrix: ShortArray = ShortArray(0)

    @Volatile
    private var singleKanjiMap: Map<String, String> = emptyMap()

    private val _loadedCount = MutableStateFlow(0)
    val loadedCount: StateFlow<Int> = _loadedCount.asStateFlow()

    fun isLoaded(): Boolean = isLoaded && isConnLoaded && isSingleKanjiLoaded

    suspend fun ensureLoaded(context: Context) {
        if (isLoaded && isConnLoaded && isSingleKanjiLoaded) return
        withContext(Dispatchers.IO) {
            synchronized(loadLock) {
                if (!isLoaded) {
                    val startMs = System.currentTimeMillis()
                    try {
                        val total = context.assets.open(ASSET_NAME).use { raw ->
                            loadFromStream(raw)
                        }
                        _loadedCount.value = total
                        val elapsed = System.currentTimeMillis() - startMs
                        Log.i(TAG, "Loaded $total Japanese entries in ${elapsed}ms")
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to load $ASSET_NAME", e)
                    }
                }
                if (!isConnLoaded) {
                    val startMs = System.currentTimeMillis()
                    try {
                        val posCount = context.assets.open(CONN_ASSET_NAME).use { raw ->
                            loadConnectionFromStream(raw)
                        }
                        val elapsed = System.currentTimeMillis() - startMs
                        Log.i(TAG, "Loaded ${posCount}x$posCount Japanese POS connection matrix in ${elapsed}ms")
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to load $CONN_ASSET_NAME", e)
                    }
                }
                if (!isSingleKanjiLoaded) {
                    val startMs = System.currentTimeMillis()
                    try {
                        val readings = context.assets.open(SINGLE_KANJI_ASSET_NAME).use { raw ->
                            loadSingleKanjiFromStream(raw)
                        }
                        val elapsed = System.currentTimeMillis() - startMs
                        Log.i(TAG, "Loaded $readings Japanese single-kanji readings in ${elapsed}ms")
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to load $SINGLE_KANJI_ASSET_NAME", e)
                    }
                }
            }
        }
    }

    /**
     * Releases all in-memory Japanese lexicon tables (reading map, sorted keys, POS connection
     * matrix, single-kanji table) so GC can reclaim heap under memory pressure.
     * Subsequent calls to [ensureLoaded] transparently reload all assets.
     */
    fun release() {
        synchronized(loadLock) {
            if (!isLoaded && !isConnLoaded && !isSingleKanjiLoaded && _loadedCount.value == 0) {
                return
            }
            isLoaded = false
            isConnLoaded = false
            isSingleKanjiLoaded = false
            readingMap = emptyMap()
            sortedReadings = emptyArray()
            connPosCount = 0
            connMatrix = ShortArray(0)
            singleKanjiMap = emptyMap()
            _loadedCount.value = 0
            Log.i(TAG, "Released Japanese dictionary indices")
        }
    }

    internal fun loadFromStreamForTest(inputStream: InputStream) {
        synchronized(loadLock) {
            val total = loadFromStream(inputStream)
            _loadedCount.value = total
        }
    }

    internal fun loadConnectionFromStreamForTest(inputStream: InputStream) {
        synchronized(loadLock) {
            loadConnectionFromStream(inputStream)
        }
    }

    internal fun loadSingleKanjiFromStreamForTest(inputStream: InputStream) {
        synchronized(loadLock) {
            loadSingleKanjiFromStream(inputStream)
        }
    }

    private fun loadFromStream(raw: InputStream): Int {
        val rMap = HashMap<String, MutableList<JapaneseEntry>>(96_000)
        var total = 0

        GZIPInputStream(raw).use { gz ->
            BufferedReader(InputStreamReader(gz, Charsets.UTF_8)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    val cols = line.split('\t')
                    if (cols.size >= 3) {
                        val reading = cols[0].trim()
                        val surface = cols[1].trim()
                        val cost = cols[2].trim().toIntOrNull() ?: 5000
                        val lid = cols.getOrNull(3)?.trim()?.toShortOrNull() ?: 0
                        val rid = cols.getOrNull(4)?.trim()?.toShortOrNull() ?: 0
                        if (reading.isNotEmpty() && surface.isNotEmpty()) {
                            val entry = JapaneseEntry(surface, cost, lid, rid)
                            rMap.getOrPut(reading) { ArrayList(3) }.add(entry)
                            total++
                        }
                    }
                    line = reader.readLine()
                }
            }
        }

        val cmp = Comparator<JapaneseEntry> { a, b ->
            val cc = a.cost.compareTo(b.cost)
            if (cc != 0) cc else a.surface.compareTo(b.surface)
        }
        for (list in rMap.values) {
            if (list.size > 1) list.sortWith(cmp)
        }
        val keysSorted = rMap.keys.toTypedArray()
        keysSorted.sort()

        readingMap = rMap
        sortedReadings = keysSorted
        isLoaded = true
        return total
    }

    private fun loadConnectionFromStream(raw: InputStream): Int {
        DataInputStream(BufferedInputStream(GZIPInputStream(raw))).use { dis ->
            val p = dis.readUnsignedShort()
            val len = p * p
            val arr = ShortArray(len)
            for (i in 0 until len) {
                arr[i] = dis.readShort()
            }
            connPosCount = p
            connMatrix = arr
            isConnLoaded = true
            return p
        }
    }

    private fun loadSingleKanjiFromStream(raw: InputStream): Int {
        val map = HashMap<String, String>(4_096)
        GZIPInputStream(raw).use { gz ->
            BufferedReader(InputStreamReader(gz, Charsets.UTF_8)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    val tab = line.indexOf('\t')
                    if (tab > 0) {
                        val reading = line.substring(0, tab).trim()
                        val chars = line.substring(tab + 1).trim()
                        if (reading.isNotEmpty() && chars.isNotEmpty()) {
                            map[reading] = chars
                        }
                    }
                    line = reader.readLine()
                }
            }
        }
        singleKanjiMap = map
        isSingleKanjiLoaded = true
        return map.size
    }

    fun lookupSingleKanji(reading: String): List<String> {
        if (reading.isEmpty()) return emptyList()
        val chars = singleKanjiMap[reading] ?: return emptyList()
        val out = ArrayList<String>(chars.length)
        var i = 0
        while (i < chars.length) {
            val cp = Character.codePointAt(chars, i)
            val charCount = Character.charCount(cp)
            out.add(chars.substring(i, i + charCount))
            i += charCount
        }
        return out
    }

    fun connectionCost(prevRid: Int, nextLid: Int): Int {
        val p = connPosCount
        val matrix = connMatrix
        if (p <= 0 || prevRid < 0 || nextLid < 0 || prevRid >= p || nextLid >= p) return 0
        val idx = prevRid * p + nextLid
        return if (idx in matrix.indices) matrix[idx].toInt() else 0
    }

    fun lookupExact(reading: String): List<JapaneseEntry> {
        if (reading.isEmpty()) return emptyList()
        return readingMap[reading] ?: emptyList()
    }

    fun lookupPrefix(prefix: String, limit: Int = 12): List<JapaneseEntry> {
        if (prefix.length < 2) return emptyList()
        val keys = sortedReadings
        val map = readingMap
        if (keys.isEmpty() || map.isEmpty()) return emptyList()

        val start = lowerBound(keys, prefix)
        if (start >= keys.size || !keys[start].startsWith(prefix)) return emptyList()
        val upperPrefix = prefix.dropLast(1) + (prefix.last() + 1)
        val endExclusive = lowerBound(keys, upperPrefix, start)

        val collected = ArrayList<JapaneseEntry>(limit * 2)
        val maxReadings = minOf(endExclusive, start + 64)
        for (i in start until maxReadings) {
            val list = map[keys[i]] ?: continue
            for (e in list) {
                collected.add(e)
                if (collected.size >= limit * 4) break
            }
            if (collected.size >= limit * 4) break
        }
        collected.sortWith { a, b ->
            val cc = a.cost.compareTo(b.cost)
            if (cc != 0) cc else a.surface.compareTo(b.surface)
        }
        return if (collected.size > limit) collected.subList(0, limit) else collected
    }

    private fun lowerBound(arr: Array<String>, target: String, fromIndex: Int = 0): Int {
        var lo = fromIndex
        var hi = arr.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (arr[mid] < target) {
                lo = mid + 1
            } else {
                hi = mid
            }
        }
        return lo
    }
}