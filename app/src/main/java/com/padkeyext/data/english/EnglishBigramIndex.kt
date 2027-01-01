package com.padkeyext.data.english

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.util.zip.GZIPInputStream

/**
 * Memory-compact lazy-loaded offline English next-word bigram index loaded from gzipped
 * `assets/english_bigram.bin` (16K+ trigger words, 64K+ high-frequency transitions).
 *
 * Uses four flat primitive arrays (`triggerPool`, `triggerOffsets`, `nextPool`, `nextOffsets` —
 * ~620 KB total, zero `HashMap$Node` / per-entry `String` / `Array<String>` heap bloat vs ~5.5 MB
 * previously) and loads on demand only when English input or mixed CN-EN mode is active.
 */
class EnglishBigramIndex {

    private class CompactTable(
        val triggerCount: Int,
        val triggerPool: ByteArray,
        val triggerOffsets: IntArray,
        val nextPool: ByteArray,
        val nextOffsets: IntArray
    ) {
        fun lookupNextWords(prevLower: String): Array<String>? {
            if (triggerCount == 0 || prevLower.isEmpty()) return null
            val idx = findTriggerIndex(prevLower)
            if (idx < 0) return null
            val start = nextOffsets[idx]
            val end = nextOffsets[idx + 1]
            if (end <= start) return null
            return splitSpaceSeparated(nextPool, start, end)
        }

        private fun findTriggerIndex(target: String): Int {
            var lo = 0
            var hi = triggerCount - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val cmp = compareTrigger(mid, target)
                when {
                    cmp < 0 -> lo = mid + 1
                    cmp > 0 -> hi = mid - 1
                    else -> return mid
                }
            }
            return -1
        }

        private fun compareTrigger(idx: Int, target: String): Int {
            val start = triggerOffsets[idx]
            val len = triggerOffsets[idx + 1] - start
            val minLen = minOf(len, target.length)
            for (i in 0 until minLen) {
                val tc = target[i].code
                if (tc >= 0x80) {
                    val tBytes = target.toByteArray(Charsets.UTF_8)
                    return compareTriggerBytes(start, len, tBytes)
                }
                val tb = triggerPool[start + i].toInt() and 0xFF
                if (tb != tc) return tb - tc
            }
            return len - target.length
        }

        private fun compareTriggerBytes(start: Int, len: Int, targetBytes: ByteArray): Int {
            val minLen = minOf(len, targetBytes.size)
            for (i in 0 until minLen) {
                val diff = (triggerPool[start + i].toInt() and 0xFF) - (targetBytes[i].toInt() and 0xFF)
                if (diff != 0) return diff
            }
            return len - targetBytes.size
        }

        private fun splitSpaceSeparated(pool: ByteArray, start: Int, end: Int): Array<String> {
            var count = 1
            for (i in start until end) {
                if (pool[i] == ' '.code.toByte()) count++
            }
            val out = ArrayList<String>(count)
            var tokStart = start
            for (i in start..end) {
                if (i == end || pool[i] == ' '.code.toByte()) {
                    val tokLen = i - tokStart
                    if (tokLen > 0) {
                        out.add(String(pool, tokStart, tokLen, Charsets.UTF_8))
                    }
                    tokStart = i + 1
                }
            }
            return out.toTypedArray()
        }
    }

    private val EMPTY_TABLE = CompactTable(0, ByteArray(0), IntArray(1), ByteArray(0), IntArray(1))

    private val loadLock = Any()

    @Volatile
    private var isLoaded = false

    @Volatile
    private var table: CompactTable = EMPTY_TABLE

    fun isLoaded(): Boolean = isLoaded

    fun triggerCount(): Int = table.triggerCount

    fun lookupNextWords(prevLower: String): Array<String>? {
        if (prevLower.isEmpty()) return null
        return table.lookupNextWords(prevLower)
    }

    suspend fun ensureLoaded(context: Context) {
        if (isLoaded) return
        withContext(Dispatchers.IO) {
            ensureLoadedBlocking(context)
        }
    }

    internal fun ensureLoadedBlocking(context: Context) {
        if (isLoaded) return
        synchronized(loadLock) {
            if (isLoaded) return
            val startMs = System.currentTimeMillis()
            try {
                val count = context.assets.open(ASSET_NAME).use { raw ->
                    loadFromStreamInternal(raw)
                }
                val elapsed = System.currentTimeMillis() - startMs
                Log.i(TAG, "Loaded $count English bigram triggers (compact arrays) in ${elapsed}ms")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load $ASSET_NAME", e)
            }
        }
    }

    /**
     * Releases compact bigram arrays under memory pressure when English mode is inactive.
     * Subsequent [ensureLoaded] calls reload transparently on demand.
     */
    fun release() {
        synchronized(loadLock) {
            if (!isLoaded && table.triggerCount == 0) return
            isLoaded = false
            table = EMPTY_TABLE
            Log.i(TAG, "Released English bigram index")
        }
    }

    fun loadFromStream(inputStream: InputStream): Int = synchronized(loadLock) {
        loadFromStreamInternal(inputStream)
    }

    private fun loadFromStreamInternal(raw: InputStream): Int {
        val triggerBuf = ByteArrayOutputStream(128 * 1024)
        val nextBuf = ByteArrayOutputStream(400 * 1024)
        var tOffsets = IntArray(18_000)
        var nOffsets = IntArray(18_000)
        var count = 0
        var prevTriggerBytes: ByteArray? = null
        var sorted = true
        var unsortedEntries: ArrayList<Pair<ByteArray, ByteArray>>? = null

        GZIPInputStream(raw).use { gz ->
            BufferedReader(InputStreamReader(gz, Charsets.UTF_8)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    val tab = line.indexOf('\t')
                    if (tab > 0 && tab + 1 < line.length) {
                        val prevBytes = line.substring(0, tab).toByteArray(Charsets.UTF_8)
                        val restBytes = line.substring(tab + 1).toByteArray(Charsets.UTF_8)
                        if (prevBytes.isNotEmpty() && restBytes.isNotEmpty()) {
                            if (sorted) {
                                val prev = prevTriggerBytes
                                if (prev != null && compareUnsignedBytes(prev, prevBytes) >= 0) {
                                    sorted = false
                                    val hydrated = ArrayList<Pair<ByteArray, ByteArray>>(count + 16)
                                    val tRaw = triggerBuf.toByteArray()
                                    val nRaw = nextBuf.toByteArray()
                                    for (i in 0 until count) {
                                        hydrated.add(
                                            tRaw.copyOfRange(tOffsets[i], tOffsets[i + 1]) to
                                                nRaw.copyOfRange(nOffsets[i], nOffsets[i + 1])
                                        )
                                    }
                                    hydrated.add(prevBytes to restBytes)
                                    unsortedEntries = hydrated
                                } else {
                                    if (count + 1 >= tOffsets.size) {
                                        val nextCap = tOffsets.size * 2
                                        tOffsets = tOffsets.copyOf(nextCap)
                                        nOffsets = nOffsets.copyOf(nextCap)
                                    }
                                    tOffsets[count] = triggerBuf.size()
                                    nOffsets[count] = nextBuf.size()
                                    triggerBuf.write(prevBytes)
                                    nextBuf.write(restBytes)
                                    count++
                                    tOffsets[count] = triggerBuf.size()
                                    nOffsets[count] = nextBuf.size()
                                    prevTriggerBytes = prevBytes
                                }
                            } else {
                                unsortedEntries!!.add(prevBytes to restBytes)
                            }
                        }
                    }
                    line = reader.readLine()
                }
            }
        }

        val built = if (sorted) {
            CompactTable(
                triggerCount = count,
                triggerPool = triggerBuf.toByteArray(),
                triggerOffsets = tOffsets.copyOf(count + 1),
                nextPool = nextBuf.toByteArray(),
                nextOffsets = nOffsets.copyOf(count + 1)
            )
        } else {
            val list = unsortedEntries!!
            list.sortWith { a, b -> compareUnsignedBytes(a.first, b.first) }
            val dedup = ArrayList<Pair<ByteArray, ByteArray>>(list.size)
            for (item in list) {
                if (dedup.isNotEmpty() && dedup[dedup.lastIndex].first.contentEquals(item.first)) {
                    dedup[dedup.lastIndex] = item
                } else {
                    dedup.add(item)
                }
            }
            val finalCount = dedup.size
            val finalTOff = IntArray(finalCount + 1)
            val finalNOff = IntArray(finalCount + 1)
            val finalTBuf = ByteArrayOutputStream(dedup.sumOf { it.first.size })
            val finalNBuf = ByteArrayOutputStream(dedup.sumOf { it.second.size })
            for (i in 0 until finalCount) {
                val (k, v) = dedup[i]
                finalTOff[i] = finalTBuf.size()
                finalNOff[i] = finalNBuf.size()
                finalTBuf.write(k)
                finalNBuf.write(v)
            }
            finalTOff[finalCount] = finalTBuf.size()
            finalNOff[finalCount] = finalNBuf.size()
            CompactTable(
                triggerCount = finalCount,
                triggerPool = finalTBuf.toByteArray(),
                triggerOffsets = finalTOff,
                nextPool = finalNBuf.toByteArray(),
                nextOffsets = finalNOff
            )
        }

        table = built
        isLoaded = true
        return built.triggerCount
    }

    private fun compareUnsignedBytes(a: ByteArray, b: ByteArray): Int {
        val minLen = minOf(a.size, b.size)
        for (i in 0 until minLen) {
            val diff = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
            if (diff != 0) return diff
        }
        return a.size - b.size
    }

    companion object {
        private const val TAG = "PadKeyExtEnBigram"
        private const val ASSET_NAME = "english_bigram.bin"

        fun fromStream(inputStream: InputStream): EnglishBigramIndex =
            EnglishBigramIndex().apply { loadFromStream(inputStream) }
    }
}
