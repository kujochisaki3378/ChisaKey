package com.padkeyext.data.pinyin

import android.content.Context
import android.util.Log
import com.padkeyext.data.db.AppDatabase
import com.padkeyext.data.db.UserBigramEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * Zero-GC memory-mapped offline Chinese Bigram Language Model (`pinyin_bigram.bin`, magic "CKBG").
 *
 * Uses a single unified CSR adjacency table on a read-only [ByteBuffer] (direct mmap on Android via
 * `AssetFileDescriptor`) to serve BOTH:
 * - O(log W) Bigram transition scoring `bigramBonus(prevWord, nextWord)` for Lattice Beam Search
 *   and `textBeforeCursor` contextual reranking
 * - O(log W + K) Next-word prediction `predictNextWords(prevContext, limit)` for post-commit
 *   predictive candidate bar suggestions
 */
object PinyinBigramIndex {

    private const val TAG = "PadKeyExtBigram"
    private const val ASSET_NAME = "pinyin_bigram.bin"
    private const val MAGIC_CKBG = 0x47424B43 // "CKBG" LE
    private const val MAX_BIGRAM_BONUS = 3.10
    private const val USER_BIGRAM_BONUS = 1.95
    private const val MAX_USER_BIGRAM_KEYS = 256

    private class MappedBigram(
        val buf: ByteBuffer,
        val wordCount: Int,
        val edgeCount: Int,
        val wordOffsetsOff: Int,
        val wordPoolOff: Int,
        val hashTableOff: Int,
        val csrOffsetsOff: Int,
        val edgesOff: Int
    ) {
        fun findWordId(word: String): Int {
            if (word.isEmpty() || wordCount <= 0) return -1
            val targetHash = fnv1a64Utf16(word)
            var lo = 0
            var hi = wordCount - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val recOff = hashTableOff + mid * 10
                val midHash = buf.getLong(recOff)
                when {
                    midHash < targetHash -> lo = mid + 1
                    midHash > targetHash -> hi = mid - 1
                    else -> {
                        val wid = buf.getShort(recOff + 8).toInt() and 0xFFFF
                        return if (matchesWordAt(wid, word)) wid else -1
                    }
                }
            }
            return -1
        }

        private fun matchesWordAt(wid: Int, word: String): Boolean {
            if (wid < 0 || wid >= wordCount) return false
            val cStart = buf.getInt(wordOffsetsOff + wid * 4)
            val cEnd = buf.getInt(wordOffsetsOff + (wid + 1) * 4)
            val len = cEnd - cStart
            if (len != word.length) return false
            var byteOff = wordPoolOff + cStart * 2
            for (i in 0 until len) {
                if (buf.getChar(byteOff) != word[i]) return false
                byteOff += 2
            }
            return true
        }

        fun readWord(wid: Int): String {
            if (wid < 0 || wid >= wordCount) return ""
            val cStart = buf.getInt(wordOffsetsOff + wid * 4)
            val cEnd = buf.getInt(wordOffsetsOff + (wid + 1) * 4)
            val len = (cEnd - cStart).coerceAtLeast(0)
            if (len == 0) return ""
            val chars = CharArray(len)
            var byteOff = wordPoolOff + cStart * 2
            for (i in 0 until len) {
                chars[i] = buf.getChar(byteOff)
                byteOff += 2
            }
            return String(chars)
        }

        fun lookupEdgeByte(prevId: Int, nextId: Int): Int {
            if (prevId < 0 || prevId >= wordCount || nextId < 0 || nextId >= wordCount) return 0
            val eStart = buf.getInt(csrOffsetsOff + prevId * 4)
            val eEnd = buf.getInt(csrOffsetsOff + (prevId + 1) * 4)
            var off = edgesOff + eStart * 3
            for (e in eStart until eEnd) {
                val candNext = buf.getShort(off).toInt() and 0xFFFF
                if (candNext == nextId) {
                    return buf.get(off + 2).toInt() and 0xFF
                }
                off += 3
            }
            return 0
        }

        fun predictByWordId(prevId: Int, limit: Int): List<String> {
            if (prevId < 0 || prevId >= wordCount || limit <= 0) return emptyList()
            val eStart = buf.getInt(csrOffsetsOff + prevId * 4)
            val eEnd = buf.getInt(csrOffsetsOff + (prevId + 1) * 4)
            val count = minOf(limit, eEnd - eStart)
            if (count <= 0) return emptyList()
            val out = ArrayList<String>(count)
            var off = edgesOff + eStart * 3
            for (i in 0 until count) {
                val nextId = buf.getShort(off).toInt() and 0xFFFF
                val w = readWord(nextId)
                if (w.isNotEmpty()) out.add(w)
                off += 3
            }
            return out
        }
    }

    private val loadLock = Any()

    @Volatile
    private var mapped: MappedBigram? = null

    // Lightweight live session user bigram memory (prevWord -> recent nextWords)
    private val userBigramLock = Any()
    private val userBigrams = object : LinkedHashMap<String, LinkedHashSet<String>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LinkedHashSet<String>>?): Boolean {
            return size > MAX_USER_BIGRAM_KEYS
        }
    }

    fun isLoaded(): Boolean = mapped != null

    suspend fun ensureLoaded(context: Context) {
        if (mapped != null) return
        withContext(Dispatchers.IO) {
            synchronized(loadLock) {
                if (mapped != null) return@synchronized
                val startMs = System.currentTimeMillis()
                try {
                    val buf = mapAssetOrRead(context, ASSET_NAME)
                    mapped = parseMapped(buf)
                    val elapsed = System.currentTimeMillis() - startMs
                    val m = mapped
                    if (m != null) {
                        Log.i(TAG, "Mapped ${m.wordCount} vocab / ${m.edgeCount} bigrams in ${elapsed}ms (zero-GC mmap)")
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to map $ASSET_NAME", e)
                }
            }
        }
    }

    internal fun loadFromFileForTest(file: File) {
        synchronized(loadLock) {
            FileInputStream(file).use { fis ->
                val ch = fis.channel
                val mb = ch.map(FileChannel.MapMode.READ_ONLY, 0, file.length())
                mapped = parseMapped(mb)
            }
        }
    }

    internal fun loadFromStreamForTest(input: InputStream) {
        synchronized(loadLock) {
            val bytes = input.readBytes()
            mapped = parseMapped(ByteBuffer.wrap(bytes))
        }
    }

    internal fun clearUserBigramsForTest() {
        synchronized(userBigramLock) {
            userBigrams.clear()
        }
    }

    private fun mapAssetOrRead(context: Context, assetName: String): ByteBuffer {
        return try {
            context.assets.openFd(assetName).use { afd ->
                FileInputStream(afd.fileDescriptor).use { fis ->
                    fis.channel.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.declaredLength)
                }
            }
        } catch (_: Exception) {
            context.assets.open(assetName).use { ByteBuffer.wrap(it.readBytes()) }
        }
    }

    private fun parseMapped(rawBuf: ByteBuffer): MappedBigram? {
        val buf = rawBuf.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        if (buf.capacity() < 40) return null
        val magic = buf.getInt(0)
        val version = buf.getInt(4)
        if (magic != MAGIC_CKBG || version != 1) return null
        return MappedBigram(
            buf = buf,
            wordCount = buf.getInt(8),
            edgeCount = buf.getInt(12),
            wordOffsetsOff = buf.getInt(16),
            wordPoolOff = buf.getInt(20),
            hashTableOff = buf.getInt(24),
            csrOffsetsOff = buf.getInt(28),
            edgesOff = buf.getInt(32)
        )
    }

    /**
     * Hydrates in-memory user bigram cache from Room database (oldest -> newest so recency order holds).
     */
    fun loadUserBigrams(entities: List<UserBigramEntity>) {
        if (entities.isEmpty()) return
        synchronized(userBigramLock) {
            for (e in entities.asReversed()) {
                val set = userBigrams.getOrPut(e.prevWord) { LinkedHashSet(8) }
                set.remove(e.nextWord)
                set.add(e.nextWord)
            }
        }
    }

    /**
     * Records a live consecutive word transition committed by the user (`prevWord` -> `nextWord`)
     * and optionally persists it asynchronously to Room.
     */
    fun recordUserBigram(
        prevWord: String,
        nextWord: String,
        scope: CoroutineScope? = null,
        database: AppDatabase? = null
    ) {
        if (prevWord.isEmpty() || nextWord.isEmpty()) return
        if (prevWord.length > 4 || nextWord.length > 4) return
        if (!isAllCjk(prevWord) || !isAllCjk(nextWord)) return
        synchronized(userBigramLock) {
            val set = userBigrams.getOrPut(prevWord) { LinkedHashSet(8) }
            set.remove(nextWord)
            set.add(nextWord)
            if (set.size > 12) {
                val it = set.iterator()
                if (it.hasNext()) {
                    it.next()
                    it.remove()
                }
            }
        }
        if (scope != null && database != null) {
            val now = System.currentTimeMillis()
            scope.launch(Dispatchers.IO) {
                try {
                    val dao = database.userBigramDao()
                    val existing = dao.findExact(prevWord, nextWord)
                    if (existing != null) {
                        dao.upsert(existing.copy(useCount = existing.useCount + 1, lastUsedAt = now))
                    } else {
                        dao.upsert(UserBigramEntity(prevWord = prevWord, nextWord = nextWord, useCount = 1, lastUsedAt = now))
                        dao.trimToLimit()
                    }
                } catch (_: Exception) {
                }
            }
        }
    }

    /**
     * Extracts the most informative trailing Chinese context word from [textBeforeCursor].
     * Prefers the longest trailing CJK suffix (len 4..1) present in the Bigram vocabulary.
     */
    fun extractContextWord(textBeforeCursor: CharSequence?): String {
        if (textBeforeCursor.isNullOrEmpty()) return ""
        var end = textBeforeCursor.length
        // Ignore trailing zero-width chars, but stop on punctuation/space so context doesn't cross clauses
        while (end > 0 && textBeforeCursor[end - 1] == '\u200B') end--
        if (end <= 0 || !isCjk(textBeforeCursor[end - 1])) return ""
        var start = end - 1
        while (start > 0 && (end - start) < 4 && isCjk(textBeforeCursor[start - 1])) {
            start--
        }
        val tail = textBeforeCursor.subSequence(start, end).toString()
        val m = mapped
        if (m != null) {
            for (len in minOf(4, tail.length) downTo 1) {
                val sub = tail.substring(tail.length - len)
                if (m.findWordId(sub) >= 0) return sub
            }
        }
        return tail.takeLast(minOf(2, tail.length))
    }

    /**
     * Computes a log-probability transition bonus for `(prevWord -> nextWord)`.
     * Falls back to trailing 1-char suffix of `prevWord` when the full `prevWord` has no direct edge.
     */
    fun bigramBonus(prevWord: String, nextWord: String): Double {
        if (prevWord.isEmpty() || nextWord.isEmpty()) return 0.0
        var bonus = 0.0
        synchronized(userBigramLock) {
            val userSet = userBigrams[prevWord]
            if (userSet != null && nextWord in userSet) {
                bonus = USER_BIGRAM_BONUS
            }
        }
        val m = mapped ?: return bonus
        val nextId = m.findWordId(nextWord)
        if (nextId >= 0) {
            val prevId = m.findWordId(prevWord)
            if (prevId >= 0) {
                val q = m.lookupEdgeByte(prevId, nextId)
                if (q > 0) {
                    val staticBonus = (q / 255.0) * MAX_BIGRAM_BONUS
                    return maxOf(bonus, staticBonus)
                }
            }
            // Soft backoff to last char of prevWord (e.g. "我们的" -> "的" -> "方案")
            if (prevWord.length >= 2) {
                val lastCharId = m.findWordId(prevWord.substring(prevWord.length - 1))
                if (lastCharId >= 0) {
                    val qBackoff = m.lookupEdgeByte(lastCharId, nextId)
                    if (qBackoff > 0) {
                        val backoffBonus = (qBackoff / 255.0) * (MAX_BIGRAM_BONUS * 0.85)
                        return maxOf(bonus, backoffBonus)
                    }
                }
            }
        }
        return bonus
    }

    /**
     * Predicts top next Chinese words given [prevContext] (e.g. just-committed word or `textBeforeCursor`).
     */
    fun predictNextWords(prevContext: String, limit: Int = 12): List<String> {
        if (prevContext.isEmpty() || limit <= 0) return emptyList()
        val out = ArrayList<String>(limit)
        val seen = HashSet<String>(limit * 2)

        fun addWord(w: String) {
            if (out.size < limit && w.isNotEmpty() && seen.add(w)) {
                out.add(w)
            }
        }

        // 1. Live user-learned transitions first (most recent first)
        synchronized(userBigramLock) {
            for (len in minOf(4, prevContext.length) downTo 1) {
                val sub = prevContext.substring(prevContext.length - len)
                val userSet = userBigrams[sub]
                if (!userSet.isNullOrEmpty()) {
                    val recentFirst = userSet.toList().asReversed()
                    for (w in recentFirst) addWord(w)
                }
            }
        }

        // 2. Static mmap Bigram CSR predictions (longest context suffix first -> backoff to shorter suffix)
        val m = mapped ?: return out
        for (len in minOf(4, prevContext.length) downTo 1) {
            if (out.size >= limit) break
            val sub = prevContext.substring(prevContext.length - len)
            val pid = m.findWordId(sub)
            if (pid >= 0) {
                val preds = m.predictByWordId(pid, limit - out.size + 4)
                for (w in preds) addWord(w)
            }
        }
        return out
    }

    private fun fnv1a64Utf16(s: String): Long {
        var h = -3750763034362895579L // 0xCBF29CE484222325UL
        for (i in s.indices) {
            val c = s[i].code
            h = (h xor (c and 0xFF).toLong()) * 1099511628211L
            h = (h xor ((c ushr 8) and 0xFF).toLong()) * 1099511628211L
        }
        return h
    }

    private fun isCjk(ch: Char): Boolean {
        val cp = ch.code
        return cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF
    }

    private fun isAllCjk(s: String): Boolean {
        for (i in s.indices) {
            if (!isCjk(s[i])) return false
        }
        return s.isNotEmpty()
    }
}
