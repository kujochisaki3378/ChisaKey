package com.padkeyext.data.pinyin

import android.content.Context
import android.util.Log
import com.padkeyext.core.AssetBinaryBufferSource
import com.padkeyext.core.BinaryBufferSource
import com.padkeyext.core.Clock
import com.padkeyext.core.FileBinaryBufferSource
import com.padkeyext.data.db.AppDatabase
import com.padkeyext.data.db.UserBigramEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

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
class PinyinBigramIndex(
    private val clock: Clock = Clock.SYSTEM
) {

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

    /** Zero-GC O(1) dictionary membership probe over the mmap bigram vocabulary (used for BMM swipe-delete). */
    fun containsWord(word: String): Boolean = resolveWordId(word) >= 0

    suspend fun ensureLoaded(context: Context) {
        if (mapped != null) return
        withContext(Dispatchers.IO) {
            synchronized(loadLock) {
                if (mapped != null) return@synchronized
                val startMs = System.currentTimeMillis()
                try {
                    loadFromSource(AssetBinaryBufferSource(context, ASSET_NAME))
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

    /** Loads a `CKBG` binary buffer from a platform-neutral [BinaryBufferSource]. */
    fun loadFromSource(source: BinaryBufferSource): Boolean = synchronized(loadLock) {
        val buf = source.openReadOnlyBuffer() ?: return@synchronized false
        val parsed = parseMapped(buf)
        mapped = parsed
        PinyinLexiconEpoch.bump()
        parsed != null
    }

    /** Loads a `CKBG` bigram file directly via mmap. */
    fun loadFromFile(file: File): Boolean = loadFromSource(FileBinaryBufferSource(file))

    /** Loads a `CKBG` bigram table from an [InputStream]. */
    fun loadFromStream(input: InputStream): Boolean = synchronized(loadLock) {
        val bytes = input.readBytes()
        val parsed = parseMapped(ByteBuffer.wrap(bytes))
        mapped = parsed
        PinyinLexiconEpoch.bump()
        parsed != null
    }

    /** Clears the live session user-bigram memory (the static mmap Bigram table is untouched). */
    fun clearUserBigrams() {
        synchronized(userBigramLock) {
            userBigrams.clear()
        }
        PinyinLexiconEpoch.bump()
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
        PinyinLexiconEpoch.bump()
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
        PinyinLexiconEpoch.bump()
        if (scope != null && database != null) {
            val now = clock.nowMs()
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

    /** Records an ASCII English consecutive word transition (`prevWord` -> `nextWord`) into `user_bigrams`. */
    fun recordUserEnglishBigram(
        prevWord: String,
        nextWord: String,
        scope: CoroutineScope? = null,
        database: AppDatabase? = null
    ) {
        val prev = prevWord.trim().lowercase()
        val next = nextWord.trim()
        if (prev.isEmpty() || next.isEmpty() || prev.length > 24 || next.length > 24) return
        synchronized(userBigramLock) {
            val set = userBigrams.getOrPut(prev) { LinkedHashSet(8) }
            set.remove(next)
            set.add(next)
            if (set.size > 12) {
                val it = set.iterator()
                if (it.hasNext()) {
                    it.next()
                    it.remove()
                }
            }
        }
        PinyinLexiconEpoch.bump()
        if (scope != null && database != null) {
            val now = clock.nowMs()
            scope.launch(Dispatchers.IO) {
                try {
                    val dao = database.userBigramDao()
                    val existing = dao.findExact(prev, next)
                    if (existing != null) {
                        dao.upsert(existing.copy(useCount = existing.useCount + 1, lastUsedAt = now))
                    } else {
                        dao.upsert(UserBigramEntity(prevWord = prev, nextWord = next, useCount = 1, lastUsedAt = now))
                        dao.trimToLimit()
                    }
                } catch (_: Exception) {
                }
            }
        }
    }

    /** Returns user-learned next words (most recent first) for the given context key. */
    fun lookupUserNextWords(prevWord: String, limit: Int = 10): List<Pair<String, Int>> {
        if (prevWord.isEmpty()) return emptyList()
        synchronized(userBigramLock) {
            val set = userBigrams[prevWord] ?: return emptyList()
            val list = set.toList().asReversed()
            return list.take(limit).mapIndexed { idx, w -> w to (limit - idx) }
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
     * Dual-anchor variant of [extractContextWord]: when the primary anchor is a lone function char
     * (的/了/是/...), also extract the word immediately before it as a weaker secondary anchor.
     * Returns `primary to secondary`; `secondary` is empty when no dual anchor applies.
     */
    fun extractContextAnchors(textBeforeCursor: CharSequence?): Pair<String, String> {
        val primary = extractContextWord(textBeforeCursor)
        if (primary.length != 1 || primary[0] !in FUNCTION_CONTEXT_CHARS || textBeforeCursor == null) {
            return primary to ""
        }
        // Mirror extractContextWord's trailing zero-width handling, then drop the function char itself
        // so the preceding word (e.g. "方案" in "…方案的") becomes the secondary anchor.
        var prefix = textBeforeCursor.toString()
        while (prefix.isNotEmpty() && prefix[prefix.length - 1] == '\u200B') {
            prefix = prefix.substring(0, prefix.length - 1)
        }
        if (prefix.isEmpty()) return primary to ""
        val secondary = extractContextWord(prefix.substring(0, prefix.length - 1))
        return primary to secondary
    }

    internal fun resolveWordId(word: String): Int = mapped?.findWordId(word) ?: -1

    internal fun resolveLastCharId(word: String): Int =
        if (word.length >= 2) mapped?.findWordId(word[word.length - 1].toString()) ?: -1 else -1

    /**
     * Fast path for [bigramBonus] using pre-resolved vocabulary IDs inside beam search loops.
     */
    internal fun bigramBonusFast(
        prevWord: String,
        prevWordId: Int,
        prevLastCharId: Int,
        nextWord: String,
        nextWordId: Int
    ): Double {
        if (prevWord.isEmpty() || nextWord.isEmpty()) return 0.0
        var bonus = 0.0
        synchronized(userBigramLock) {
            val userSet = userBigrams[prevWord]
            if (userSet != null && nextWord in userSet) {
                bonus = USER_BIGRAM_BONUS
            }
        }
        val m = mapped ?: return bonus
        if (nextWordId >= 0) {
            if (prevWordId >= 0) {
                val q = m.lookupEdgeByte(prevWordId, nextWordId)
                if (q > 0) {
                    val staticBonus = (q / 255.0) * MAX_BIGRAM_BONUS
                    return maxOf(bonus, staticBonus)
                }
            }
            if (prevWord.length >= 2 && prevLastCharId >= 0) {
                val lastChar = prevWord[prevWord.length - 1]
                val isFuncTail = lastChar in FUNCTION_CONTEXT_CHARS
                val skipParticleLeak = !isFuncTail && (nextWord == "得" || nextWord == "地")
                if (!skipParticleLeak) {
                    val qBackoff = m.lookupEdgeByte(prevLastCharId, nextWordId)
                    if (qBackoff > 0) {
                        val scale = if (isFuncTail) 0.65 else 0.72
                        val backoffBonus = (qBackoff / 255.0) * (MAX_BIGRAM_BONUS * scale)
                        return maxOf(bonus, backoffBonus)
                    }
                }
            }
        }
        return bonus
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
            // Context-aware 1-char suffix backoff:
            // - Trailing function char (e.g. "我们的" -> "的" -> "方案") uses moderate backoff (65%).
            // - Trailing content char preserves verb-object collocations (e.g. "我要去" -> "北京" at 72%),
            //   while blocking particle leaks ("好看" must NOT inherit lone verb "看 -> 得/地").
            if (prevWord.length >= 2) {
                val lastChar = prevWord[prevWord.length - 1]
                val isFuncTail = lastChar in FUNCTION_CONTEXT_CHARS
                val skipParticleLeak = !isFuncTail && (nextWord == "得" || nextWord == "地")
                if (!skipParticleLeak) {
                    val lastCharId = m.findWordId(lastChar.toString())
                    if (lastCharId >= 0) {
                        val qBackoff = m.lookupEdgeByte(lastCharId, nextId)
                        if (qBackoff > 0) {
                            val scale = if (isFuncTail) 0.65 else 0.72
                            val backoffBonus = (qBackoff / 255.0) * (MAX_BIGRAM_BONUS * scale)
                            return maxOf(bonus, backoffBonus)
                        }
                    }
                }
            }
        }
        return bonus
    }

    /**
     * Contextual Bigram bonus using both anchors from [extractContextAnchors]: the primary anchor
     * keeps full weight, while the secondary (word before a function char) is discounted to 78% so
     * it can only refine ties instead of overriding the primary transition.
     */
    fun contextualBigramBonus(primaryCtx: String, secondaryCtx: String, nextWord: String): Double {
        val b1 = bigramBonus(primaryCtx, nextWord)
        val b2 = if (secondaryCtx.isNotEmpty()) bigramBonus(secondaryCtx, nextWord) * 0.78 else 0.0
        return maxOf(b1, b2)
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

    companion object {
        private const val TAG = "PadKeyExtBigram"
        private const val ASSET_NAME = "pinyin_bigram.bin"
        private const val MAGIC_CKBG = 0x47424B43 // "CKBG" LE
        private const val MAX_BIGRAM_BONUS = 3.10
        private const val USER_BIGRAM_BONUS = 1.95
        private const val MAX_USER_BIGRAM_KEYS = 256

        private fun fnv1a64Utf16(s: String): Long {
            var h = -3750763034362895579L // 0xCBF29CE484222325UL
            for (i in s.indices) {
                val c = s[i].code
                h = (h xor (c and 0xFF).toLong()) * 1099511628211L
                h = (h xor ((c ushr 8) and 0xFF).toLong()) * 1099511628211L
            }
            return h
        }

        /**
         * High-frequency function/particle chars with no lexical payload of their own. When the trailing
         * context resolves to a lone function char (e.g. "...方案" + "的"), the word before it becomes a
         * weaker secondary Bigram anchor so predictions like "的 -> 实现" / "的 -> 问题" still get context.
         */
        private val FUNCTION_CONTEXT_CHARS = setOf(
            '的', '了', '是', '在', '和', '与', '地', '得', '着', '过', '很', '也', '都', '就', '还',
            '吗', '呢', '呀', '啊', '把', '被', '给', '让', '对', '向', '从', '到', '为', '于', '以', '之'
        )

        fun fromSource(source: BinaryBufferSource): PinyinBigramIndex =
            PinyinBigramIndex().apply { loadFromSource(source) }

        fun fromFile(file: File): PinyinBigramIndex =
            PinyinBigramIndex().apply { loadFromFile(file) }

        fun fromStream(input: InputStream): PinyinBigramIndex =
            PinyinBigramIndex().apply { loadFromStream(input) }
    }
}
