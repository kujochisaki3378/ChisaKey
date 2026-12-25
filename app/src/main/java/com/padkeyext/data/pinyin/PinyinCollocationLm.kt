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
    private const val MAGIC_CKBF = 0x46424B43 // "CKBF" LE (Binary Fuse 16 Static Retrieval)
    private const val VERSION_V2 = 2
    private const val VERSION_BF1 = 1
    private const val HEADER_SIZE = 32
    private const val BF_HEADER_SIZE = 96
    private const val BUCKET_COUNT = 65536
    private const val GRAM_HEADER_MIN_SIZE = 44
    private const val GRAM_MAGIC_PREFIX = "Rime::Grammar/1.0"

    // Aligned with wanxiang.schema.yaml (collocation_penalty=-14, non_collocation=-6, rear=-18)
    internal const val SCORE_FLOOR = 8.0
    internal const val COLLOCATION_SCALE = 0.42
    /** Higher weight when full 60M+ external `.gram` is mounted (no pruning holes). */
    internal const val GRAM_COLLOCATION_SCALE = 0.55
    internal const val SENTENCE_END_FLOOR = 10.2
    internal const val SENTENCE_END_SCALE = 0.24
    internal const val SENTENCE_END_CAP = 1.45
    private const val WORD_COHERENCE_FLOOR = 12.0
    private const val WORD_COHERENCE_SCALE = 0.20
    private const val WORD_COHERENCE_CAP = 1.25

    @Volatile
    internal var gramScaleOverrideForTest: Double? = null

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

    /**
     * Zero-GC memory-mapped `Rime::Grammar/1.0` (`.gram`) Double-Array Trie reader.
     * Supports external full-coverage language models (e.g. CC-BY-4.0 `wanxiang-lts-zh-hans.gram`)
     * with incremental prefix traversal and zero heap allocations per lookup.
     */
    internal class MappedRimeGram(
        val buf: ByteBuffer,
        val daSize: Int,
        val daStart: Int
    ) {
        private fun stepByte(node: Int, b: Int): Int {
            if (b <= 0 || b > 255) return -1
            val u = buf.getInt(daStart + node * 4)
            val base = node xor ((u ushr 10) shl ((u and 0x200) ushr 6))
            val nxt = base xor b
            if (nxt < 0 || nxt >= daSize) return -1
            if ((buf.getInt(daStart + nxt * 4) and 0x800000FF.toInt()) != b) return -1
            return nxt
        }

        private fun stepChar(node: Int, ch: Char): Int {
            val cp = ch.code
            if (cp == 0) return -1
            if (cp < 0x80) return stepByte(node, cp)
            val hi = (cp ushr 8) and 0xFF
            val lo = cp and 0xFF
            return if (lo == 0) {
                val n1 = stepByte(node, 0xE1)
                if (n1 < 0) -1 else stepByte(n1, (hi + 0x40) and 0xFF)
            } else {
                val n1 = stepByte(node, (hi + 0x40) and 0xFF)
                if (n1 < 0) -1 else stepByte(n1, lo)
            }
        }

        private fun walk(s: String, start: Int, end: Int, startNode: Int = 0): Int {
            var node = startNode
            for (i in start until end) {
                node = stepChar(node, s[i])
                if (node < 0) return -1
            }
            return node
        }

        private fun leafScore(node: Int): Double {
            if (node < 0 || node >= daSize) return 0.0
            val u = buf.getInt(daStart + node * 4)
            if ((u and 0x100) == 0) return 0.0
            val base = node xor ((u ushr 10) shl ((u and 0x200) ushr 6))
            if (base < 0 || base >= daSize) return 0.0
            return (buf.getInt(daStart + base * 4) and 0x7FFFFFFF) / 10000.0
        }

        fun lookup(text: String): Double {
            if (text.isEmpty()) return 0.0
            val node = walk(text, 0, text.length, 0)
            return if (node < 0) 0.0 else leafScore(node)
        }

        fun lookupConcat(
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
            var node = walk(left, leftStart, leftEnd, 0)
            if (node < 0) return 0.0
            node = walk(right, rightStart, rightEnd, node)
            if (node < 0) return 0.0
            if (appendDollar) {
                node = stepByte(node, '$'.code)
                if (node < 0) return 0.0
            }
            return leafScore(node)
        }

        fun transitionBonus(prevText: String, word: String, isSentenceEnd: Boolean, collocScale: Double): Double {
            if (word.isEmpty()) return 0.0
            var bestCross = 0.0
            val pLen = prevText.length
            val wLen = word.length
            if (pLen > 0) {
                val maxL = minOf(3, pLen)
                val maxR = minOf(3, wLen)
                for (lLen in 1..maxL) {
                    var node = walk(prevText, pLen - lLen, pLen, 0)
                    if (node < 0) continue
                    val rCap = minOf(maxR, 5 - lLen)
                    for (rIdx in 0 until rCap) {
                        node = stepChar(node, word[rIdx])
                        if (node < 0) break
                        val sc = leafScore(node)
                        if (sc > 0.0) {
                            val winBonus = (sc - SCORE_FLOOR).coerceAtLeast(0.4) * collocScale
                            if (winBonus > bestCross) bestCross = winBonus
                        }
                    }
                }
            }

            var endBonus = 0.0
            if (isSentenceEnd) {
                var bestEndSc = 0.0
                if (wLen in 1..4) {
                    val wNode = walk(word, 0, wLen, 0)
                    if (wNode >= 0) {
                        val dNode = stepByte(wNode, '$'.code)
                        if (dNode >= 0) {
                            val sc = leafScore(dNode)
                            if (sc > bestEndSc) bestEndSc = sc
                        }
                    }
                }
                if (pLen > 0 && wLen in 1..3) {
                    val maxTail = minOf(2, pLen, 4 - wLen)
                    for (tLen in 1..maxTail) {
                        val sc = lookupConcat(prevText, pLen - tLen, pLen, word, 0, wLen, true)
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
    }

    /**
     * Zero-GC O(1) 3-wise Binary Fuse 16 Static Retrieval reader (`CKBF` v1).
     * Each 16-bit slot packs an 11-bit fingerprint (0.0488% FPR) + 5-bit per-stratum score (31 levels).
     */
    private class MappedBinaryFuseLm(
        val buf: ByteBuffer,
        val entryCount: Int,
        val arrayLength: Int,
        val seed: Long,
        val segmentLength: Int,
        val segmentCountLength: Int,
        val maxWinLen: Int,
        val dataOff: Int,
        val stratumMin: DoubleArray,
        val stratumSpan: DoubleArray
    ) {
        private val segLenMask: Int = segmentLength - 1
        private val segLen2: Int = segmentLength * 2
        private val sclLong: Long = segmentCountLength.toLong()

        private fun mix64(k0: Long): Long {
            var k = k0
            k = (k xor (k ushr 33)) * -49064778989728563L
            k = (k xor (k ushr 33)) * -4265267296055464877L
            return k xor (k ushr 33)
        }

        fun lookupByHash(key: Long, stratum: Int): Double {
            if (entryCount <= 0 || stratum !in 0..4) return 0.0
            val hash = mix64(key + seed)
            val hi = (hash ushr 32) * sclLong
            val lo = (hash and 0xFFFFFFFFL) * sclLong
            val h0 = ((hi + (lo ushr 32)) ushr 32).toInt()
            val h1 = (h0 + segmentLength) xor ((hash ushr 18).toInt() and segLenMask)
            val h2 = (h0 + segLen2) xor (hash.toInt() and segLenMask)
            val v = (buf.getShort(dataOff + h0 * 2).toInt() xor
                buf.getShort(dataOff + h1 * 2).toInt() xor
                buf.getShort(dataOff + h2 * 2).toInt()) and 0xFFFF
            val fp11 = (mix64(hash) ushr 53).toInt()
            if ((v ushr 5) != fp11) return 0.0
            val s5 = v and 0x1F
            if (s5 == 0) return 0.0
            return stratumMin[stratum] + ((s5 - 1) / 30.0) * stratumSpan[stratum]
        }
    }

    private val loadLock = Any()

    @Volatile
    private var mapped: MappedLm? = null

    @Volatile
    private var mappedBuiltInBf: MappedBinaryFuseLm? = null

    @Volatile
    private var mappedExternalBf: MappedBinaryFuseLm? = null

    @Volatile
    private var mappedGram: MappedRimeGram? = null

    @Volatile
    private var externalGramPath: String? = null

    fun isLoaded(): Boolean = mappedGram != null || mappedExternalBf != null || mappedBuiltInBf != null || mapped != null

    fun isExternalGramLoaded(): Boolean = mappedGram != null || mappedExternalBf != null

    fun externalGramPath(): String? = externalGramPath

    fun externalGramDaUnits(): Int = mappedGram?.daSize ?: mappedExternalBf?.entryCount ?: 0

    /**
     * Fast header + file-size validation for either `CKBF v1` (`.ckbf`) or `Rime::Grammar/1.0`
     * (`.gram`) without mapping the full file into memory. Returns entry/unit count if valid, else `null`.
     */
    fun validateExternalLmFile(file: File): Int? {
        if (!file.isFile) return null
        val len = file.length()
        if (len < GRAM_HEADER_MIN_SIZE || len > Int.MAX_VALUE.toLong()) return null
        val hdr = ByteArray(BF_HEADER_SIZE)
        val read = runCatching {
            FileInputStream(file).use { fis ->
                var off = 0
                while (off < hdr.size) {
                    val r = fis.read(hdr, off, hdr.size - off)
                    if (r < 0) break
                    off += r
                }
                off
            }
        }.getOrDefault(0)
        if (read < GRAM_HEADER_MIN_SIZE) return null
        val buf = ByteBuffer.wrap(hdr, 0, read).order(ByteOrder.LITTLE_ENDIAN)

        // 1. CKBF v1 (Binary Fuse 16)
        if (read >= BF_HEADER_SIZE && buf.getInt(0) == MAGIC_CKBF && buf.getInt(4) == VERSION_BF1) {
            val entryCount = buf.getInt(8)
            val arrayLength = buf.getInt(12)
            val segmentLength = buf.getInt(24)
            val segmentCountLength = buf.getInt(32)
            val dataOff = buf.getInt(40)
            return if (
                isValidBinaryFuseHeader(
                    entryCount = entryCount,
                    arrayLength = arrayLength,
                    segmentLength = segmentLength,
                    segmentCountLength = segmentCountLength,
                    dataOff = dataOff,
                    totalBytes = len
                )
            ) {
                entryCount
            } else {
                null
            }
        }

        // 2. Rime::Grammar/1.0 (.gram)
        for (i in GRAM_MAGIC_PREFIX.indices) {
            if ((hdr[i].toInt() and 0xFF) != GRAM_MAGIC_PREFIX[i].code) return null
        }
        val daSize = buf.getInt(36)
        val relOff = buf.getInt(40)
        val daStart = 40 + relOff
        if (daSize <= 0 || daStart < GRAM_HEADER_MIN_SIZE) return null
        val expectedEnd = daStart.toLong() + daSize.toLong() * 4L
        if (expectedEnd > len || expectedEnd > Int.MAX_VALUE.toLong()) return null
        return daSize
    }

    fun validateGramFile(file: File): Int? = validateExternalLmFile(file)

    fun loadExternalGram(file: File): Boolean {
        synchronized(loadLock) {
            if (!file.isFile) return false
            val len = file.length()
            if (len < GRAM_HEADER_MIN_SIZE || len > Int.MAX_VALUE.toLong()) return false
            return try {
                val startMs = System.currentTimeMillis()
                val mb = FileInputStream(file).use { fis ->
                    fis.channel.map(FileChannel.MapMode.READ_ONLY, 0, len)
                }
                val parsedBf = parseMappedBinaryFuse(mb)
                if (parsedBf != null) {
                    mappedExternalBf = parsedBf
                    mappedGram = null
                    externalGramPath = file.absolutePath
                    PinyinLexiconEpoch.bump()
                    val elapsed = System.currentTimeMillis() - startMs
                    Log.i(TAG, "Mapped external CKBF v1 (${parsedBf.entryCount} entries) in ${elapsed}ms: ${file.name}")
                    return true
                }
                val parsedGram = parseMappedGram(mb)
                if (parsedGram != null) {
                    mappedGram = parsedGram
                    mappedExternalBf = null
                    externalGramPath = file.absolutePath
                    PinyinLexiconEpoch.bump()
                    val elapsed = System.currentTimeMillis() - startMs
                    Log.i(TAG, "Mapped external Rime .gram (${parsedGram.daSize} DA units) in ${elapsed}ms: ${file.name}")
                    return true
                }
                false
            } catch (e: Exception) {
                Log.w(TAG, "Failed to map external LM: ${file.absolutePath}", e)
                false
            }
        }
    }

    fun clearExternalGram() {
        synchronized(loadLock) {
            if (mappedGram != null || mappedExternalBf != null || externalGramPath != null) {
                mappedGram = null
                mappedExternalBf = null
                externalGramPath = null
                PinyinLexiconEpoch.bump()
            }
        }
    }

    internal fun parseMappedGram(rawBuf: ByteBuffer): MappedRimeGram? {
        val buf = rawBuf.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        if (buf.capacity() < GRAM_HEADER_MIN_SIZE) return null
        for (i in GRAM_MAGIC_PREFIX.indices) {
            if ((buf.get(i).toInt() and 0xFF) != GRAM_MAGIC_PREFIX[i].code) return null
        }
        val daSize = buf.getInt(36)
        val relOff = buf.getInt(40)
        val daStart = 40 + relOff
        if (daSize <= 0 || daStart < GRAM_HEADER_MIN_SIZE) return null
        val expectedEnd = daStart.toLong() + daSize.toLong() * 4L
        if (expectedEnd > buf.capacity().toLong() || expectedEnd > Int.MAX_VALUE.toLong()) return null
        return MappedRimeGram(buf = buf, daSize = daSize, daStart = daStart)
    }

    suspend fun ensureLoaded(context: Context) {
        if (mappedBuiltInBf == null && mapped == null) {
            withContext(Dispatchers.IO) {
                synchronized(loadLock) {
                    if (mappedBuiltInBf != null || mapped != null) return@synchronized
                    val startMs = System.currentTimeMillis()
                    try {
                        val buf = mapAssetOrRead(context, ASSET_NAME)
                        val bf = parseMappedBinaryFuse(buf)
                        if (bf != null) {
                            mappedBuiltInBf = bf
                            mapped = null
                            PinyinLexiconEpoch.bump()
                            val elapsed = System.currentTimeMillis() - startMs
                            Log.i(TAG, "Mapped ${bf.entryCount} collocations in ${elapsed}ms (zero-GC O(1) CKBF v1)")
                        } else {
                            mapped = parseMapped(buf)
                            PinyinLexiconEpoch.bump()
                            val elapsed = System.currentTimeMillis() - startMs
                            val m = mapped
                            if (m != null) {
                                Log.i(TAG, "Mapped ${m.entryCount} collocations in ${elapsed}ms (zero-GC mmap v2)")
                            }
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to map $ASSET_NAME", e)
                    }
                }
            }
        }
        withContext(Dispatchers.IO) {
            ExternalGramManager.init(context)
        }
    }

    internal fun loadFromFileForTest(file: File) {
        synchronized(loadLock) {
            FileInputStream(file).use { fis ->
                val ch = fis.channel
                val mb = ch.map(FileChannel.MapMode.READ_ONLY, 0, file.length())
                val bf = parseMappedBinaryFuse(mb)
                if (bf != null) {
                    mappedBuiltInBf = bf
                    mapped = null
                } else {
                    mappedBuiltInBf = null
                    mapped = parseMapped(mb)
                }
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
        if (magic != MAGIC_CKLM || version != VERSION_V2) return null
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

    private fun isValidBinaryFuseHeader(
        entryCount: Int,
        arrayLength: Int,
        segmentLength: Int,
        segmentCountLength: Int,
        dataOff: Int,
        totalBytes: Long
    ): Boolean {
        if (entryCount <= 0 || arrayLength <= 0) return false
        if (segmentLength <= 0 || (segmentLength and (segmentLength - 1)) != 0) return false
        if (segmentCountLength <= 0 || (segmentCountLength and (segmentLength - 1)) != 0) return false
        val minArrayLen = segmentCountLength.toLong() + segmentLength.toLong() * 2L
        if (minArrayLen > arrayLength.toLong()) return false
        if (dataOff < BF_HEADER_SIZE) return false
        val expectedEnd = dataOff.toLong() + arrayLength.toLong() * 2L
        return expectedEnd <= totalBytes && expectedEnd <= Int.MAX_VALUE.toLong()
    }

    private fun parseMappedBinaryFuse(rawBuf: ByteBuffer): MappedBinaryFuseLm? {
        val buf = rawBuf.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        if (buf.capacity() < BF_HEADER_SIZE) return null
        if (buf.getInt(0) != MAGIC_CKBF || buf.getInt(4) != VERSION_BF1) return null
        val entryCount = buf.getInt(8)
        val arrayLength = buf.getInt(12)
        val seed = buf.getLong(16)
        val segmentLength = buf.getInt(24)
        val segmentCountLength = buf.getInt(32)
        val maxWinLen = buf.getInt(36).coerceIn(4, 5)
        val dataOff = buf.getInt(40)
        if (
            !isValidBinaryFuseHeader(
                entryCount = entryCount,
                arrayLength = arrayLength,
                segmentLength = segmentLength,
                segmentCountLength = segmentCountLength,
                dataOff = dataOff,
                totalBytes = buf.capacity().toLong()
            )
        ) {
            return null
        }
        val mins = DoubleArray(5)
        val spans = DoubleArray(5)
        for (s in 0 until 5) {
            val lo = buf.getInt(48 + s * 8) / 1000.0
            val hi = buf.getInt(52 + s * 8) / 1000.0
            mins[s] = lo
            spans[s] = (hi - lo).coerceAtLeast(0.0)
        }
        return MappedBinaryFuseLm(
            buf = buf,
            entryCount = entryCount,
            arrayLength = arrayLength,
            seed = seed,
            segmentLength = segmentLength,
            segmentCountLength = segmentCountLength,
            maxWinLen = maxWinLen,
            dataOff = dataOff,
            stratumMin = mins,
            stratumSpan = spans
        )
    }

    fun lookupScore(text: String): Double {
        if (text.isEmpty()) return 0.0
        val g = mappedGram
        if (g != null) return g.lookup(text)
        val bf = mappedExternalBf ?: mappedBuiltInBf
        if (bf != null) {
            val isEnd = text[text.length - 1] == '$'
            val stratum = if (isEnd) 0 else (text.length - 1)
            return if (stratum in 0..4) bf.lookupByHash(fnv1a64WithDomain(text, isEnd), stratum) else 0.0
        }
        val m = mapped ?: return 0.0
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
        val g = mappedGram
        if (g != null) return g.lookupConcat(left, leftStart, leftEnd, right, rightStart, rightEnd, appendDollar)
        val bf = mappedExternalBf ?: mappedBuiltInBf
        if (bf != null) {
            return lookupConcatScoreBf(bf, left, leftStart, leftEnd, right, rightStart, rightEnd, appendDollar)
        }
        val m = mapped ?: return 0.0
        return lookupConcatScoreInternal(m, left, leftStart, leftEnd, right, rightStart, rightEnd, appendDollar)
    }

    /**
     * Computes a log-probability transition bonus across the `(prevText | word)` boundary by
     * probing concatenated character windows (length 2..5 when external `.gram`/full CKBF is loaded,
     * length 2..4 on built-in `CKBF v1` / `CKLM v2`) plus optional sentence-end (`*$`) cues.
     */
    fun transitionBonus(prevText: String, word: String, isSentenceEnd: Boolean): Double {
        val g = mappedGram
        if (g != null) {
            return g.transitionBonus(prevText, word, isSentenceEnd, gramScaleOverrideForTest ?: GRAM_COLLOCATION_SCALE)
        }
        val bf = mappedExternalBf ?: mappedBuiltInBf
        if (bf != null) {
            if (word.isEmpty()) return 0.0
            val defaultScale = if (bf.entryCount >= 20_000_000) GRAM_COLLOCATION_SCALE else COLLOCATION_SCALE
            val scale = gramScaleOverrideForTest ?: defaultScale
            var bestCross = 0.0
            val pLen = prevText.length
            val wLen = word.length
            if (pLen > 0) {
                val maxR = minOf(3, wLen)
                val maxL = minOf(3, pLen)
                for (rLen in 1..maxR) {
                    for (lLen in 1..maxL) {
                        val winLen = lLen + rLen
                        if (winLen < 2 || winLen > bf.maxWinLen) continue
                        val sc = lookupConcatScoreBf(bf, prevText, pLen - lLen, pLen, word, 0, rLen, false)
                        if (sc > 0.0) {
                            val winBonus = (sc - SCORE_FLOOR).coerceAtLeast(0.4) * scale
                            if (winBonus > bestCross) bestCross = winBonus
                        }
                    }
                }
            }
            var endBonus = 0.0
            if (isSentenceEnd) {
                var bestEndSc = 0.0
                if (wLen in 1..4) {
                    val sc = lookupConcatScoreBf(bf, "", 0, 0, word, 0, wLen, true)
                    if (sc > bestEndSc) bestEndSc = sc
                }
                if (pLen > 0 && wLen in 1..3) {
                    val maxTail = minOf(2, pLen, 4 - wLen)
                    for (tLen in 1..maxTail) {
                        val sc = lookupConcatScoreBf(bf, prevText, pLen - tLen, pLen, word, 0, wLen, true)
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
     * Gentle coherence lift for whole 3-4 char words present in CKLM / external `.gram` so intact
     * multi-char dictionary words are not out-farmed by shredded multi-boundary splits.
     */
    fun wordCoherenceBonus(word: String): Double {
        if (word.length !in 3..4 || !isLoaded()) return 0.0
        val sc = lookupScore(word)
        if (sc <= WORD_COHERENCE_FLOOR) return 0.0
        return ((sc - WORD_COHERENCE_FLOOR) * WORD_COHERENCE_SCALE).coerceAtMost(WORD_COHERENCE_CAP)
    }

    private fun lookupConcatScoreBf(
        bf: MappedBinaryFuseLm,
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
        val stratum = if (appendDollar) 0 else (totalLen - 1)
        if (stratum !in 0..4) return 0.0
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
        return bf.lookupByHash(h, stratum)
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
