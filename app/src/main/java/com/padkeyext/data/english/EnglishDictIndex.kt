package com.padkeyext.data.english

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.file.Files
import java.util.Locale
import java.util.zip.GZIPInputStream

data class EnglishWord(
    val word: String,
    val freq: Int
)

/**
 * Zero-GC read-only `mmap` index (`CKEN v1`) over 152K+ frequency-ranked English words.
 *
 * APK keeps `assets/english_dict.bin` (0.608 MB gzip) untouched for zero APK bloat.
 * On first load or SHA-256 source change, `english_dict.bin` is stream-compiled into
 * `noBackupFilesDir/dict_cache/english_dict.cken` via sibling temp file + header/footer
 * verification + atomic rename, then mapped read-only (`FileChannel.map(READ_ONLY)`,
 * `< 1 MB` JVM heap). Falls back gracefully to a compact in-memory array index on I/O failure.
 */
class EnglishDictIndex {

    private val loadLock = Any()
    private val prefixCacheLock = Any()

    @Volatile
    private var isLoaded = false

    @Volatile
    private var mappedDict: EnglishDictCkenCodec.MappedEnglishDict? = null

    @Volatile
    private var fallbackDict: InMemoryFallback? = null

    private val shortPrefixLru = object : LinkedHashMap<String, List<EnglishWord>>(PREFIX_LRU_MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<EnglishWord>>?): Boolean =
            size > PREFIX_LRU_MAX_ENTRIES
    }

    private val _loadedCount = MutableStateFlow(0)
    val loadedCount: StateFlow<Int> = _loadedCount.asStateFlow()

    fun isLoaded(): Boolean = isLoaded

    internal fun isUsingMappedDict(): Boolean = mappedDict != null

    suspend fun ensureLoaded(context: Context) {
        if (isLoaded) return
        withContext(Dispatchers.IO) {
            synchronized(loadLock) {
                if (isLoaded) return@synchronized
                val startMs = System.currentTimeMillis()
                val cacheFile = File(File(context.noBackupFilesDir, CACHE_DIR_NAME), CACHE_FILE_NAME)
                var loadedViaMmap = false
                try {
                    val sourceSha = context.assets.open(ASSET_NAME).use {
                        EnglishDictCkenCodec.computeSha256(it)
                    }
                    val total = loadOrBuildCkenCacheLocked(
                        cacheFile = cacheFile,
                        expectedSourceSha256 = sourceSha,
                        openGzipStream = { context.assets.open(ASSET_NAME) }
                    )
                    loadedViaMmap = true
                    val elapsed = System.currentTimeMillis() - startMs
                    Log.i(TAG, "Loaded $total English words (CKEN mmap) in ${elapsed}ms")
                } catch (e: Exception) {
                    Log.w(TAG, "CKEN mmap load/build failed, falling back to stream load", e)
                }
                if (!loadedViaMmap) {
                    val fallbackStartMs = System.currentTimeMillis()
                    try {
                        val total = context.assets.open(ASSET_NAME).use { raw ->
                            loadFallbackFromStreamLocked(raw)
                        }
                        val elapsed = System.currentTimeMillis() - fallbackStartMs
                        Log.i(TAG, "Loaded $total English words (stream fallback) in ${elapsed}ms")
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to load $ASSET_NAME", e)
                    }
                }
            }
        }
    }

    /** Clears the small bounded 1-2 char prefix LRU cache (safe to call on `onTrimMemory`). */
    fun clearPrefixCache() {
        synchronized(prefixCacheLock) {
            shortPrefixLru.clear()
        }
    }

    /**
     * Releases mmap / fallback index references and prefix caches under memory pressure.
     * Subsequent [ensureLoaded] calls transparently re-mmap `english_dict.cken` in `< 2ms`.
     */
    fun release() {
        synchronized(loadLock) {
            if (!isLoaded && _loadedCount.value == 0 && mappedDict == null && fallbackDict == null) {
                clearPrefixCache()
                return
            }
            isLoaded = false
            mappedDict = null
            fallbackDict = null
            clearPrefixCache()
            _loadedCount.value = 0
            Log.i(TAG, "Released English dictionary index")
        }
    }

    /**
     * Compiles a gzipped word stream into a temp `CKEN v1` file and mmaps it so callers
     * exercise the exact production zero-GC lookup path (with stream fallback if temp I/O fails).
     */
    fun loadFromStream(inputStream: InputStream) {
        synchronized(loadLock) {
            try {
                val tmp = Files.createTempFile("chisakey_en_dict_", ".cken").toFile()
                tmp.deleteOnExit()
                EnglishDictCkenCodec.compileFromGzipStream(inputStream, tmp)
                val mapped = EnglishDictCkenCodec.openMapped(tmp)
                    ?: throw IOException("Failed to map compiled temp CKEN file: ${tmp.absolutePath}")
                mountMappedLocked(mapped)
            } catch (_: Exception) {
                loadFallbackFromStreamLocked(inputStream)
            }
        }
    }

    fun loadOrBuildCkenCache(
        cacheFile: File,
        expectedSourceSha256: ByteArray? = null,
        openGzipStream: () -> InputStream
    ): Int = synchronized(loadLock) {
        loadOrBuildCkenCacheLocked(cacheFile, expectedSourceSha256, openGzipStream)
    }

    internal fun loadFromMapped(mapped: EnglishDictCkenCodec.MappedEnglishDict) {
        synchronized(loadLock) {
            mountMappedLocked(mapped)
        }
    }

    private fun loadOrBuildCkenCacheLocked(
        cacheFile: File,
        expectedSourceSha256: ByteArray?,
        openGzipStream: () -> InputStream
    ): Int {
        val existing = EnglishDictCkenCodec.openMapped(cacheFile, expectedSourceSha256)
        if (existing != null) {
            mountMappedLocked(existing)
            return existing.wordCount
        }
        val compiled = openGzipStream().use { raw ->
            EnglishDictCkenCodec.compileFromGzipStream(raw, cacheFile, expectedSourceSha256)
        }
        val mapped = EnglishDictCkenCodec.openMapped(cacheFile, compiled.sourceSha256)
            ?: throw IOException("Failed to mmap freshly compiled CKEN cache: ${cacheFile.absolutePath}")
        mountMappedLocked(mapped)
        return mapped.wordCount
    }

    private fun mountMappedLocked(mapped: EnglishDictCkenCodec.MappedEnglishDict) {
        mappedDict = mapped
        fallbackDict = null
        clearPrefixCache()
        _loadedCount.value = mapped.wordCount
        isLoaded = true
    }

    private fun loadFallbackFromStreamLocked(raw: InputStream): Int {
        val map = HashMap<String, Pair<String, Int>>(16_384)
        GZIPInputStream(raw).use { gz ->
            BufferedReader(InputStreamReader(gz, Charsets.UTF_8)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    val tab = line.indexOf('\t')
                    if (tab > 0) {
                        val rawWord = line.substring(0, tab).trim()
                        if (rawWord.isNotEmpty()) {
                            val lower = rawWord.lowercase(Locale.ROOT)
                            val freq = line.substring(tab + 1).trim().toIntOrNull() ?: 1
                            val prev = map[lower]
                            if (prev == null || freq > prev.second) {
                                map[lower] = rawWord to freq
                            }
                        }
                    }
                    line = reader.readLine()
                }
            }
        }
        val sortedLower = map.keys.toTypedArray()
        sortedLower.sort()
        val total = sortedLower.size
        val rawWords = Array(total) { map.getValue(sortedLower[it]).first }
        val freqs = IntArray(total) { map.getValue(sortedLower[it]).second }
        mappedDict = null
        fallbackDict = InMemoryFallback(sortedLower, rawWords, freqs)
        clearPrefixCache()
        _loadedCount.value = total
        isLoaded = true
        return total
    }

    fun isExactWord(word: String): Boolean {
        if (word.isEmpty()) return false
        mappedDict?.let { return it.isExactWord(word) }
        return fallbackDict?.isExactWord(word) ?: false
    }

    fun frequencyOf(word: String): Int {
        if (word.isEmpty()) return 0
        mappedDict?.let { return it.frequencyOf(word) }
        return fallbackDict?.frequencyOf(word) ?: 0
    }

    fun lookupExact(word: String): EnglishWord? {
        if (word.isEmpty()) return null
        mappedDict?.let { return it.lookupExact(word) }
        return fallbackDict?.lookupExact(word)
    }

    fun lookupPrefix(prefix: String, limit: Int = 16): List<EnglishWord> {
        if (prefix.isEmpty() || limit <= 0) return emptyList()
        val clean = prefix.lowercase(Locale.ROOT)
        if (clean.length <= 2 && limit <= PREFIX_LRU_LIMIT) {
            synchronized(prefixCacheLock) {
                shortPrefixLru[clean]?.let { cached ->
                    return if (cached.size > limit) cached.subList(0, limit) else cached
                }
            }
            val computed = queryPrefixUncached(clean, PREFIX_LRU_LIMIT)
            if (isLoaded) {
                synchronized(prefixCacheLock) {
                    shortPrefixLru[clean] = computed
                }
            }
            return if (computed.size > limit) computed.subList(0, limit) else computed
        }
        return queryPrefixUncached(clean, limit)
    }

    private fun queryPrefixUncached(cleanPrefix: String, limit: Int): List<EnglishWord> {
        mappedDict?.let { return it.lookupPrefix(cleanPrefix, limit) }
        return fallbackDict?.lookupPrefix(cleanPrefix, limit) ?: emptyList()
    }

    fun forEachInPrefixRange(
        prefix: String,
        maxScan: Int = 12_000,
        action: (word: String, freq: Int) -> Unit
    ) {
        if (prefix.isEmpty() || maxScan <= 0) return
        mappedDict?.let {
            it.forEachInPrefixRange(prefix, maxScan, action)
            return
        }
        fallbackDict?.forEachInPrefixRange(prefix, maxScan, action)
    }

    private class InMemoryFallback(
        private val sortedLower: Array<String>,
        private val rawWords: Array<String>,
        private val freqs: IntArray
    ) {
        fun isExactWord(word: String): Boolean = findIndex(word.lowercase(Locale.ROOT)) >= 0

        fun frequencyOf(word: String): Int {
            val idx = findIndex(word.lowercase(Locale.ROOT))
            return if (idx >= 0) freqs[idx] else 0
        }

        fun lookupExact(word: String): EnglishWord? {
            val idx = findIndex(word.lowercase(Locale.ROOT))
            return if (idx >= 0) EnglishWord(rawWords[idx], freqs[idx]) else null
        }

        fun lookupPrefix(clean: String, limit: Int): List<EnglishWord> {
            val range = prefixRange(clean)
            if (range.isEmpty()) return emptyList()
            val collected = ArrayList<EnglishWord>(minOf(range.last - range.first + 1, 256))
            for (i in range) collected.add(EnglishWord(rawWords[i], freqs[i]))
            collected.sortWith { a, b ->
                val fc = b.freq.compareTo(a.freq)
                if (fc != 0) fc else a.word.lowercase(Locale.ROOT).compareTo(b.word.lowercase(Locale.ROOT))
            }
            return if (collected.size > limit) collected.subList(0, limit) else collected
        }

        fun forEachInPrefixRange(prefix: String, maxScan: Int, action: (String, Int) -> Unit) {
            val clean = prefix.lowercase(Locale.ROOT)
            val range = prefixRange(clean)
            if (range.isEmpty()) return
            val end = minOf(range.last, range.first + maxScan - 1)
            for (i in range.first..end) action(sortedLower[i], freqs[i])
        }

        private fun findIndex(lower: String): Int {
            var lo = 0
            var hi = sortedLower.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val cmp = sortedLower[mid].compareTo(lower)
                when {
                    cmp < 0 -> lo = mid + 1
                    cmp > 0 -> hi = mid - 1
                    else -> return mid
                }
            }
            return -1
        }

        private fun prefixRange(prefix: String): IntRange {
            if (sortedLower.isEmpty()) return IntRange.EMPTY
            val start = lowerBound(prefix)
            if (start >= sortedLower.size || !sortedLower[start].startsWith(prefix)) return IntRange.EMPTY
            val upper = prefix.dropLast(1) + (prefix.last() + 1)
            val endExclusive = lowerBound(upper, start)
            return start until endExclusive
        }

        private fun lowerBound(target: String, fromIndex: Int = 0): Int {
            var lo = fromIndex
            var hi = sortedLower.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (sortedLower[mid] < target) lo = mid + 1 else hi = mid
            }
            return lo
        }
    }

    companion object {
        private const val TAG = "PadKeyExtEnglish"
        private const val ASSET_NAME = "english_dict.bin"
        private const val CACHE_DIR_NAME = "dict_cache"
        private const val CACHE_FILE_NAME = "english_dict.cken"
        private const val PREFIX_LRU_MAX_ENTRIES = 64
        private const val PREFIX_LRU_LIMIT = 24

        fun fromStream(inputStream: InputStream): EnglishDictIndex =
            EnglishDictIndex().apply { loadFromStream(inputStream) }
    }
}
