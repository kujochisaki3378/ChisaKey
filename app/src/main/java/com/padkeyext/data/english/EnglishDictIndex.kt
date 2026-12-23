package com.padkeyext.data.english

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.util.zip.GZIPInputStream

data class EnglishWord(
    val word: String,
    val freq: Int
)

/**
 * Memory-compact index over 150K+ frequency-ranked English words loaded from gzipped assets/english_dict.bin.
 * Uses HashMap for O(1) exact lookup + alphabetically sorted parallel arrays for O(log N) prefix range search.
 */
object EnglishDictIndex {

    private const val TAG = "PadKeyExtEnglish"
    private const val ASSET_NAME = "english_dict.bin"
    private const val PREFIX_CACHE_LIMIT = 24

    private val loadLock = Any()

    @Volatile
    private var isLoaded = false

    @Volatile
    private var wordFreq: Map<String, Int> = emptyMap()

    @Volatile
    private var sortedWords: Array<String> = emptyArray()

    @Volatile
    private var sortedFreqs: IntArray = IntArray(0)

    @Volatile
    private var topPrefix1: Array<List<EnglishWord>> = Array(26) { emptyList() }

    @Volatile
    private var topPrefix2: Map<String, List<EnglishWord>> = emptyMap()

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
                        loadFromStream(raw)
                    }
                    _loadedCount.value = total
                    val elapsed = System.currentTimeMillis() - startMs
                    Log.i(TAG, "Loaded $total English words in ${elapsed}ms")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to load $ASSET_NAME", e)
                }
            }
            EnglishBigramIndex.ensureLoadedBlocking(context)
        }
    }

    internal fun loadFromStreamForTest(inputStream: InputStream) {
        synchronized(loadLock) {
            val total = loadFromStream(inputStream)
            _loadedCount.value = total
        }
    }

    private fun loadFromStream(raw: InputStream): Int {
        val freqMap = HashMap<String, Int>(196_608)

        GZIPInputStream(raw).use { gz ->
            BufferedReader(InputStreamReader(gz, Charsets.UTF_8)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    val tab = line.indexOf('\t')
                    if (tab > 0) {
                        val word = line.substring(0, tab).trim().lowercase()
                        val freq = line.substring(tab + 1).trim().toIntOrNull() ?: 1
                        if (word.isNotEmpty()) {
                            val prev = freqMap[word]
                            if (prev == null || freq > prev) {
                                freqMap[word] = freq
                            }
                        }
                    }
                    line = reader.readLine()
                }
            }
        }

        val total = freqMap.size
        val keysSorted = freqMap.keys.toTypedArray()
        keysSorted.sort()
        val freqsSorted = IntArray(total)

        val p1Buckets = Array(26) { ArrayList<EnglishWord>(64) }
        val p2Buckets = HashMap<String, ArrayList<EnglishWord>>(1024)

        for (i in 0 until total) {
            val w = keysSorted[i]
            val f = freqMap[w] ?: 1
            freqsSorted[i] = f

            val c0 = w[0]
            if (c0 in 'a'..'z') {
                val b1 = p1Buckets[c0 - 'a']
                insertTopBounded(b1, EnglishWord(w, f), PREFIX_CACHE_LIMIT)
            }
            if (w.length >= 2) {
                val b2 = p2Buckets.getOrPut(w.substring(0, 2)) { ArrayList(PREFIX_CACHE_LIMIT + 1) }
                insertTopBounded(b2, EnglishWord(w, f), PREFIX_CACHE_LIMIT)
            }
        }

        val cmp = Comparator<EnglishWord> { a, b ->
            val fc = b.freq.compareTo(a.freq)
            if (fc != 0) fc else a.word.compareTo(b.word)
        }
        val finalP1 = Array(26) { idx ->
            p1Buckets[idx].apply { sortWith(cmp) }.toList()
        }
        val finalP2 = HashMap<String, List<EnglishWord>>(p2Buckets.size)
        for ((k, list) in p2Buckets) {
            list.sortWith(cmp)
            finalP2[k] = list
        }

        wordFreq = freqMap
        sortedWords = keysSorted
        sortedFreqs = freqsSorted
        topPrefix1 = finalP1
        topPrefix2 = finalP2
        isLoaded = true
        return total
    }

    private fun insertTopBounded(list: ArrayList<EnglishWord>, candidate: EnglishWord, cap: Int) {
        if (list.size < cap) {
            list.add(candidate)
            return
        }
        var minIdx = 0
        var minFreq = list[0].freq
        for (i in 1 until list.size) {
            if (list[i].freq < minFreq) {
                minFreq = list[i].freq
                minIdx = i
            }
        }
        if (candidate.freq > minFreq) {
            list[minIdx] = candidate
        }
    }

    fun isExactWord(word: String): Boolean {
        if (word.isEmpty()) return false
        return wordFreq.containsKey(word.lowercase())
    }

    fun frequencyOf(word: String): Int {
        if (word.isEmpty()) return 0
        return wordFreq[word.lowercase()] ?: 0
    }

    fun lookupPrefix(prefix: String, limit: Int = 16): List<EnglishWord> {
        val clean = prefix.lowercase()
        if (clean.isEmpty()) return emptyList()
        if (clean.length == 1) {
            val ch = clean[0]
            return if (ch in 'a'..'z') topPrefix1[ch - 'a'].take(limit) else emptyList()
        }
        if (clean.length == 2) {
            return (topPrefix2[clean] ?: emptyList()).take(limit)
        }

        val words = sortedWords
        val freqs = sortedFreqs
        val range = prefixRange(words, clean)
        if (range.isEmpty()) return emptyList()

        val collected = ArrayList<EnglishWord>(minOf(range.last - range.first + 1, 256))
        for (i in range) {
            collected.add(EnglishWord(words[i], freqs[i]))
        }
        collected.sortWith { a, b ->
            val fc = b.freq.compareTo(a.freq)
            if (fc != 0) fc else a.word.compareTo(b.word)
        }
        return if (collected.size > limit) collected.subList(0, limit) else collected
    }

    fun forEachInPrefixRange(
        prefix: String,
        maxScan: Int = 12_000,
        action: (word: String, freq: Int) -> Unit
    ) {
        val clean = prefix.lowercase()
        if (clean.isEmpty()) return
        val words = sortedWords
        val freqs = sortedFreqs
        val range = prefixRange(words, clean)
        if (range.isEmpty()) return
        val end = minOf(range.last, range.first + maxScan - 1)
        for (i in range.first..end) {
            action(words[i], freqs[i])
        }
    }

    private fun prefixRange(words: Array<String>, prefix: String): IntRange {
        if (words.isEmpty()) return IntRange.EMPTY
        val start = lowerBound(words, prefix)
        if (start >= words.size || !words[start].startsWith(prefix)) return IntRange.EMPTY
        val upperPrefix = prefix.dropLast(1) + (prefix.last() + 1)
        val endExclusive = lowerBound(words, upperPrefix, start)
        return start until endExclusive
    }

    private fun lowerBound(words: Array<String>, target: String, fromIndex: Int = 0): Int {
        var lo = fromIndex
        var hi = words.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (words[mid] < target) {
                lo = mid + 1
            } else {
                hi = mid
            }
        }
        return lo
    }
}