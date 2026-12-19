package com.padkeyext.data.pinyin

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * Zero-GC memory-mapped offline Chinese Collocation Language Model (`pinyin_lm.bin`, magic "CKLM" v2).
 *
 * Distilled from CC-BY-4.0 `wanxiang-lts-zh-hans.gram`, this table stores ~5.5M high-signal
 * cross-boundary collocations (2..5 chars) plus trailing sentence-end markers (`*$`) using a
 * 16-bit prefix bucket index and 24-bit domain-tagged FNV-1a key (40-bit effective hash) with a
 * 7-bit quantized score packed into 4 bytes per entry (~21.2 MB uncompressed).
 */
object PinyinCollocationLm {

    private const val TAG = "PadKeyExtCollocLm"
    private const val ASSET_NAME = "pinyin_lm.bin"
    private const val MAGIC_CKLM = 0x4D4C4B43 // "CKLM" LE
    private const val VERSION = 2
    private const val HEADER_SIZE = 32
    private const val BUCKET_COUNT = 65536

    // Aligned with wanxiang.schema.yaml (collocation_penalty=-14, non_collocation=-6, rear=-18)
    internal const val SCORE_FLOOR = 8.0
    internal const val COLLOCATION_SCALE = 0.42
    internal const val SENTENCE_END_FLOOR = 10.2
    internal const val SENTENCE_END_SCALE = 0.24
    internal const val SENTENCE_END_CAP = 1.45
    private const val WORD_COHERENCE_FLOOR = 12.0
    private const val WORD_COHERENCE_SCALE = 0.20
    private const val WORD_COHERENCE_CAP = 1.25

    private class MappedLm(
        val buf: ByteBuffer,
        val entryCount: Int,
        val minScore: Double,
        val scoreSpan: Double,
        val bucketTableOff: Int,
        val entriesOff: Int
    ) {
        fun lookupByHash(h: Long): Double {
            if (entryCount <= 0) return 0.0
            val bucket = (h ushr 48).toInt() and 0xFFFF
            val targetKey = (h ushr 24).toInt() and 0xFFFFFF
            val bOff = bucketTableOff + bucket * 4
            var lo = buf.getInt(bOff)
            var hi = buf.getInt(bOff + 4) - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val val32 = buf.getInt(entriesOff + mid * 4)
                val midKey = val32 ushr 7
                when {
                    midKey < targetKey -> lo = mid + 1
                    midKey > targetKey -> hi = mid - 1
                    else -> {
                        val score7 = val32 and 0x7F
                        if (score7 <= 0) return 0.0
                        return minScore + ((score7 - 1) / 126.0) * scoreSpan
                    }
                }
            }
            return 0.0
        }
    }

    private val loadLock = Any()

    @Volatile
    private var mapped: MappedLm? = null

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
                    PinyinLexiconEpoch.bump()
                    val elapsed = System.currentTimeMillis() - startMs
                    val m = mapped
                    if (m != null) {
                        Log.i(TAG, "Mapped ${m.entryCount} collocations in ${elapsed}ms (zero-GC mmap v2)")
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
                PinyinLexiconEpoch.bump()
            }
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

    private fun parseMapped(rawBuf: ByteBuffer): MappedLm? {
        val buf = rawBuf.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        if (buf.capacity() < HEADER_SIZE) return null
        val magic = buf.getInt(0)
        val version = buf.getInt(4)
        if (magic != MAGIC_CKLM || version != VERSION) return null
        val entryCount = buf.getInt(8)
        val minScore = buf.getInt(12) / 1000.0
        val maxScore = buf.getInt(16) / 1000.0
        val bucketTableOff = buf.getInt(20)
        val entriesOff = buf.getInt(24)
        if (entryCount < 0) return null
        val expectedBucketEnd = bucketTableOff.toLong() + (BUCKET_COUNT + 1).toLong() * 4L
        val expectedEntriesEnd = entriesOff.toLong() + entryCount.toLong() * 4L
        if (expectedBucketEnd > buf.capacity().toLong() || expectedEntriesEnd > buf.capacity().toLong()) {
            return null
        }
        return MappedLm(
            buf = buf,
            entryCount = entryCount,
            minScore = minScore,
            scoreSpan = (maxScore - minScore).coerceAtLeast(1e-6),
            bucketTableOff = bucketTableOff,
            entriesOff = entriesOff
        )
    }

    fun lookupScore(text: String): Double {
        val m = mapped ?: return 0.0
        if (text.isEmpty()) return 0.0
        val isEnd = text[text.length - 1] == '$'
        return m.lookupByHash(fnv1a64WithDomain(text, isEnd))
    }

    /**
     * Zero-allocation lookup of `left[leftStart until leftEnd] + right[rightStart until rightEnd]`
     * (optionally followed by `'$'` for sentence-end collocations).
     */
    fun lookupConcatScore(
        left: String,
        leftStart: Int,
        leftEnd: Int,
        right: String,
        rightStart: Int,
        rightEnd: Int,
        appendDollar: Boolean = false
    ): Double {
        val m = mapped ?: return 0.0
        return lookupConcatScoreInternal(m, left, leftStart, leftEnd, right, rightStart, rightEnd, appendDollar)
    }

    /**
     * Computes a log-probability transition bonus across the `(prevText | word)` boundary by
     * probing concatenated character windows (length 2..5) plus optional sentence-end (`*$`) cues.
     */
    fun transitionBonus(prevText: String, word: String, isSentenceEnd: Boolean): Double {
        val m = mapped ?: return 0.0
        if (word.isEmpty()) return 0.0

        var bestCross = 0.0
        val pLen = prevText.length
        val wLen = word.length
        if (pLen > 0) {
            val maxR = minOf(3, wLen)
            val maxL = minOf(3, pLen)
            for (rLen in 1..maxR) {
                for (lLen in 1..maxL) {
                    val winLen = lLen + rLen
                    if (winLen < 2 || winLen > 4) continue
                    val sc = lookupConcatScoreInternal(m, prevText, pLen - lLen, pLen, word, 0, rLen, false)
                    if (sc > 0.0) {
                        val winBonus = (sc - SCORE_FLOOR).coerceAtLeast(0.4) * COLLOCATION_SCALE
                        if (winBonus > bestCross) bestCross = winBonus
                    }
                }
            }
        }

        var endBonus = 0.0
        if (isSentenceEnd) {
            var bestEndSc = 0.0
            if (wLen in 1..4) {
                val sc = lookupConcatScoreInternal(m, "", 0, 0, word, 0, wLen, true)
                if (sc > bestEndSc) bestEndSc = sc
            }
            if (pLen > 0 && wLen in 1..3) {
                val maxTail = minOf(2, pLen, 4 - wLen)
                for (tLen in 1..maxTail) {
                    val sc = lookupConcatScoreInternal(m, prevText, pLen - tLen, pLen, word, 0, wLen, true)
                    if (sc > bestEndSc) bestEndSc = sc
                }
            }
            if (bestEndSc > 0.0) {
                endBonus = ((bestEndSc - SENTENCE_END_FLOOR).coerceAtLeast(0.0) * SENTENCE_END_SCALE)
                    .coerceAtMost(SENTENCE_END_CAP)
            }
        }

        return bestCross + endBonus
    }

    /**
     * Gentle coherence lift for whole 3-4 char words present in CKLM so intact multi-char
     * dictionary words are not out-farmed by shredded multi-boundary splits.
     */
    fun wordCoherenceBonus(word: String): Double {
        if (word.length !in 3..4 || mapped == null) return 0.0
        val sc = lookupScore(word)
        if (sc <= WORD_COHERENCE_FLOOR) return 0.0
        return ((sc - WORD_COHERENCE_FLOOR) * WORD_COHERENCE_SCALE).coerceAtMost(WORD_COHERENCE_CAP)
    }

    private fun lookupConcatScoreInternal(
        m: MappedLm,
        left: String,
        leftStart: Int,
        leftEnd: Int,
        right: String,
        rightStart: Int,
        rightEnd: Int,
        appendDollar: Boolean
    ): Double {
        val totalLen = (leftEnd - leftStart) + (rightEnd - rightStart) + if (appendDollar) 1 else 0
        if (totalLen < 2 || totalLen > 63) return 0.0
        var h = -3750763034362895579L // 0xCBF29CE484222325UL
        for (i in leftStart until leftEnd) {
            val c = left[i].code
            h = (h xor (c and 0xFF).toLong()) * 1099511628211L
            h = (h xor ((c ushr 8) and 0xFF).toLong()) * 1099511628211L
        }
        for (i in rightStart until rightEnd) {
            val c = right[i].code
            h = (h xor (c and 0xFF).toLong()) * 1099511628211L
            h = (h xor ((c ushr 8) and 0xFF).toLong()) * 1099511628211L
        }
        if (appendDollar) {
            val c = '$'.code
            h = (h xor (c and 0xFF).toLong()) * 1099511628211L
            h = (h xor ((c ushr 8) and 0xFF).toLong()) * 1099511628211L
        }
        val domain = (if (appendDollar) 64 else 0) or (totalLen and 0x3F)
        h = (h xor domain.toLong()) * 1099511628211L
        return m.lookupByHash(h)
    }

    private fun fnv1a64WithDomain(s: String, isEnd: Boolean): Long {
        var h = -3750763034362895579L // 0xCBF29CE484222325UL
        for (i in s.indices) {
            val c = s[i].code
            h = (h xor (c and 0xFF).toLong()) * 1099511628211L
            h = (h xor ((c ushr 8) and 0xFF).toLong()) * 1099511628211L
        }
        val domain = (if (isEnd) 64 else 0) or (s.length and 0x3F)
        h = (h xor domain.toLong()) * 1099511628211L
        return h
    }
}
