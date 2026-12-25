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
import java.io.File
import java.io.IOException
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
 * Zero-heap mmap index (`CKJD v1`) over ~280K Mozc Japanese reading->surface entries,
 * plus POS connection matrix and single-kanji table.
 *
 * APK keeps `assets/japanese_dict.bin` (3.07 MB gzip) untouched for zero APK bloat.
 * On first load, `japanese_dict.bin` is stream-compiled into
 * `noBackupFilesDir/dict_cache/japanese_dict_v1.ckjd` via temp file + header/footer verification
 * + atomic rename, then mapped read-only via `FileChannel.map(READ_ONLY)` (<5ms warm load,
 * ~0 MB JVM heap). Falls back gracefully to in-memory gzip stream load on I/O failure.
 */
object JapaneseDictIndex {

    private const val TAG = "PadKeyExtJapanese"
    private const val ASSET_NAME = "japanese_dict.bin"
    private const val CONN_ASSET_NAME = "japanese_conn.bin"
    private const val SINGLE_KANJI_ASSET_NAME = "japanese_single_kanji.bin"

    private const val CACHE_DIR_NAME = "dict_cache"
    private const val CACHE_FILE_NAME = "japanese_dict_v1.ckjd"

    internal const val HEADER_SIZE = JapaneseDictCkjdCodec.HEADER_SIZE

    private val loadLock = Any()

    @Volatile
    private var isLoaded = false

    @Volatile
    private var isConnLoaded = false

    @Volatile
    private var isSingleKanjiLoaded = false

    @Volatile
    private var mappedDict: JapaneseDictCkjdCodec.MappedDict? = null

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
                    val cacheFile = File(File(context.noBackupFilesDir, CACHE_DIR_NAME), CACHE_FILE_NAME)
                    val assetSize = resolveAssetSize(context, ASSET_NAME)
                    var loadedViaMmap = false
                    try {
                        val total = loadOrBuildCkjdCache(
                            cacheFile = cacheFile,
                            openGzipStream = { context.assets.open(ASSET_NAME) },
                            expectedSourceAssetSize = assetSize
                        )
                        _loadedCount.value = total
                        loadedViaMmap = true
                        val elapsed = System.currentTimeMillis() - startMs
                        Log.i(TAG, "Loaded $total Japanese entries (CKJD mmap) in ${elapsed}ms")
                    } catch (e: Exception) {
                        Log.w(TAG, "CKJD mmap load/build failed, falling back to stream load", e)
                    }
                    if (!loadedViaMmap) {
                        val fallbackStartMs = System.currentTimeMillis()
                        try {
                            val total = context.assets.open(ASSET_NAME).use { raw ->
                                loadFromStream(raw)
                            }
                            _loadedCount.value = total
                            val elapsed = System.currentTimeMillis() - fallbackStartMs
                            Log.i(TAG, "Loaded $total Japanese entries (stream fallback) in ${elapsed}ms")
                        } catch (e: Exception) {
                            Log.e(TAG, "Failed to load $ASSET_NAME", e)
                        }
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
     * Releases all Japanese lexicon references (mmap buffer, fallback maps, POS connection
     * matrix, single-kanji table) so GC can reclaim resources under memory pressure.
     * Subsequent calls to [ensureLoaded] transparently re-mmap the cached `.ckjd` file.
     */
    fun release() {
        synchronized(loadLock) {
            if (!isLoaded && !isConnLoaded && !isSingleKanjiLoaded && _loadedCount.value == 0 && mappedDict == null) {
                return
            }
            isLoaded = false
            isConnLoaded = false
            isSingleKanjiLoaded = false
            mappedDict = null
            readingMap = emptyMap()
            sortedReadings = emptyArray()
            connPosCount = 0
            connMatrix = ShortArray(0)
            singleKanjiMap = emptyMap()
            _loadedCount.value = 0
            Log.i(TAG, "Released Japanese dictionary indices")
        }
    }

    internal fun buildCkjdFile(
        rawGzipStream: InputStream,
        outputFile: File,
        sourceAssetSize: Int = 0
    ): Int = JapaneseDictCkjdCodec.buildCkjdFile(rawGzipStream, outputFile, sourceAssetSize)

    internal fun loadFromStreamForTest(inputStream: InputStream) {
        synchronized(loadLock) {
            val total = loadFromStream(inputStream)
            _loadedCount.value = total
        }
    }

    internal fun loadFromCkjdFileForTest(file: File, expectedSourceAssetSize: Int = 0): Int {
        synchronized(loadLock) {
            val parsed = JapaneseDictCkjdCodec.tryMapCkjdFile(file, expectedSourceAssetSize)
                ?: throw IllegalArgumentException("Invalid CKJD file: ${file.absolutePath}")
            mappedDict = parsed
            readingMap = emptyMap()
            sortedReadings = emptyArray()
            isLoaded = true
            _loadedCount.value = parsed.entryCount
            return parsed.entryCount
        }
    }

    internal fun loadOrBuildCkjdCacheForTest(
        cacheFile: File,
        openGzipStream: () -> InputStream,
        expectedSourceAssetSize: Int = 0
    ): Int {
        synchronized(loadLock) {
            val total = loadOrBuildCkjdCache(cacheFile, openGzipStream, expectedSourceAssetSize)
            _loadedCount.value = total
            return total
        }
    }

    internal fun isUsingMappedDictForTest(): Boolean = mappedDict != null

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

    private fun loadOrBuildCkjdCache(
        cacheFile: File,
        openGzipStream: () -> InputStream,
        expectedSourceAssetSize: Int
    ): Int {
        if (cacheFile.isFile) {
            val existing = JapaneseDictCkjdCodec.tryMapCkjdFile(cacheFile, expectedSourceAssetSize)
            if (existing != null) {
                mappedDict = existing
                readingMap = emptyMap()
                sortedReadings = emptyArray()
                isLoaded = true
                return existing.entryCount
            }
            Log.w(TAG, "Invalid or stale CKJD cache (${cacheFile.name}), rebuilding")
            cacheFile.delete()
        }

        openGzipStream().use { raw ->
            JapaneseDictCkjdCodec.buildCkjdFile(raw, cacheFile, sourceAssetSize = expectedSourceAssetSize)
        }

        val mapped = JapaneseDictCkjdCodec.tryMapCkjdFile(cacheFile, expectedSourceAssetSize)
            ?: throw IOException("Failed to mmap freshly built CKJD cache: ${cacheFile.absolutePath}")
        mappedDict = mapped
        readingMap = emptyMap()
        sortedReadings = emptyArray()
        isLoaded = true
        return mapped.entryCount
    }

    private fun resolveAssetSize(context: Context, assetName: String): Int {
        return try {
            context.assets.openFd(assetName).use { afd ->
                val len = afd.declaredLength
                if (len in 1L..Int.MAX_VALUE.toLong()) len.toInt() else 0
            }
        } catch (_: Exception) {
            0
        }
    }

    private fun loadFromStream(raw: InputStream): Int {
        val rMap = HashMap<String, MutableList<JapaneseEntry>>(96_000)
        var total = 0

        GZIPInputStream(raw).use { gz ->
            BufferedReader(InputStreamReader(gz, Charsets.UTF_8)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    val parsed = JapaneseDictCkjdCodec.parseDictLine(line)
                    if (parsed != null) {
                        rMap.getOrPut(parsed.first) { ArrayList(3) }.add(parsed.second)
                        total++
                    }
                    line = reader.readLine()
                }
            }
        }

        for (list in rMap.values) {
            if (list.size > 1) list.sortWith(JapaneseDictCkjdCodec.entryComparator)
        }
        val keysSorted = rMap.keys.toTypedArray()
        keysSorted.sort()

        mappedDict = null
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
        val mapped = mappedDict
        if (mapped != null) return mapped.lookupExact(reading)
        return readingMap[reading] ?: emptyList()
    }

    fun lookupPrefix(prefix: String, limit: Int = 12): List<JapaneseEntry> {
        if (prefix.length < 2 || limit <= 0) return emptyList()
        val mapped = mappedDict
        if (mapped != null) return mapped.lookupPrefix(prefix, limit)

        val keys = sortedReadings
        val map = readingMap
        if (keys.isEmpty() || map.isEmpty()) return emptyList()

        val start = lowerBound(keys, prefix)
        if (start >= keys.size || !keys[start].startsWith(prefix)) return emptyList()

        val collected = ArrayList<JapaneseEntry>(limit * 2)
        val maxReadings = minOf(keys.size, start + 64)
        for (i in start until maxReadings) {
            val key = keys[i]
            if (!key.startsWith(prefix)) break
            val list = map[key] ?: continue
            for (e in list) {
                collected.add(e)
                if (collected.size >= limit * 4) break
            }
            if (collected.size >= limit * 4) break
        }
        collected.sortWith(JapaneseDictCkjdCodec.entryComparator)
        return if (collected.size > limit) collected.subList(0, limit) else collected
    }

    private fun lowerBound(arr: Array<String>, target: String, fromIndex: Int = 0): Int {
        var lo = fromIndex
        var hi = arr.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (arr[mid] < target) lo = mid + 1 else hi = mid
        }
        return lo
    }
}
