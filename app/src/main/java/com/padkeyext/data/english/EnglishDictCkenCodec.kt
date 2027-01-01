package com.padkeyext.data.english

import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.GZIPInputStream

/**
 * Zero-GC read-only `mmap` binary codec (`CKEN v1`) for ChisaKey's 152K+ English dictionary.
 *
 * Binary Layout (all Little-Endian):
 * - Header (64 bytes):
 *   - `[0..3]`   magic `"CKEN"` (`0x4E454B43`)
 *   - `[4..7]`   version `1`
 *   - `[8..39]`  `sourceSha256` (32 bytes raw SHA-256 of source `english_dict.bin`)
 *   - `[40..43]` `wordCount`
 *   - `[44..47]` `recordTableOff` (`64`)
 *   - `[48..51]` `wordPoolOff`
 *   - `[52..55]` `wordPoolBytes`
 *   - `[56..59]` `totalFileSize`
 *   - `[60..63]` CRC-32 of header bytes `[0..59]`
 * - Record Table (`wordCount * 12` bytes, sorted strictly ascending by lowercase ASCII/UTF-8 order):
 *   - `[0..3]`   `wordOff: Int` (byte offset into `wordPool`)
 *   - `[4..5]`   `wordLen: UShort` (byte length, `1..65535`)
 *   - `[6..7]`   `flags: UShort` (bit 0 = `FLAG_HAS_UPPERCASE`, remaining bits reserved `0`)
 *   - `[8..11]`  `freq: Int`
 * - Word Pool (`wordPoolBytes` bytes): flat ASCII/UTF-8 byte pool preserving original word casing.
 * - Footer (4 bytes): trailing magic `"CKEN"` to detect truncated writes.
 */
internal object EnglishDictCkenCodec {

    internal const val MAGIC_CKEN = 0x4E454B43 // "CKEN" LE
    internal const val CKEN_VERSION = 1
    internal const val HEADER_SIZE = 64
    internal const val FOOTER_SIZE = 4
    internal const val RECORD_SIZE = 12
    internal const val SHA256_SIZE = 32
    internal const val FLAG_HAS_UPPERCASE = 1
    private const val IO_BUFFER_SIZE = 64 * 1024

    internal data class CompileResult(
        val wordCount: Int,
        val wordPoolBytes: Int,
        val totalFileSize: Int,
        val sourceSha256: ByteArray
    )

    internal data class Header(
        val sourceSha256: ByteArray,
        val wordCount: Int,
        val recordTableOff: Int,
        val wordPoolOff: Int,
        val wordPoolBytes: Int,
        val totalFileSize: Int
    )

    internal class MappedEnglishDict(
        private val baseBuf: ByteBuffer,
        internal val header: Header
    ) {
        val wordCount: Int get() = header.wordCount

        private fun dupBuf(): ByteBuffer = baseBuf.duplicate().order(ByteOrder.LITTLE_ENDIAN)

        fun isExactWord(word: String): Boolean {
            if (word.isEmpty() || header.wordCount == 0) return false
            val buf = dupBuf()
            return findExactIndex(buf, word) >= 0
        }

        fun frequencyOf(word: String): Int {
            if (word.isEmpty() || header.wordCount == 0) return 0
            val buf = dupBuf()
            val idx = findExactIndex(buf, word)
            return if (idx < 0) 0 else buf.getInt(header.recordTableOff + idx * RECORD_SIZE + 8)
        }

        fun lookupExact(word: String): EnglishWord? {
            if (word.isEmpty() || header.wordCount == 0) return null
            val buf = dupBuf()
            val idx = findExactIndex(buf, word)
            if (idx < 0) return null
            val recBase = header.recordTableOff + idx * RECORD_SIZE
            val freq = buf.getInt(recBase + 8)
            return EnglishWord(readWordRaw(buf, recBase), freq)
        }

        fun lookupPrefix(prefix: String, limit: Int = 16): List<EnglishWord> {
            if (prefix.isEmpty() || limit <= 0 || header.wordCount == 0) return emptyList()
            val clean = toLowerAsciiIfNeeded(prefix)
            val buf = dupBuf()
            val start = lowerBoundPrefix(buf, clean)
            if (start >= header.wordCount || !startsWithCaseInsensitive(buf, start, clean)) {
                return emptyList()
            }
            val endExclusive = upperBoundPrefix(buf, clean, start)
            if (endExclusive <= start) return emptyList()

            val rangeSize = endExclusive - start
            val cap = minOf(limit, rangeSize)
            val topIndices = IntArray(cap)
            val topFreqs = IntArray(cap)
            var topCount = 0
            var worstSlot = 0
            var worstFreq = Int.MAX_VALUE
            var worstIdx = -1

            // Records are sorted strictly ascending by lowercase word, so for equal frequency,
            // earlier indices always win tie-breaks. Track the worst entry (lowest freq, highest idx).
            var recBase = header.recordTableOff + start * RECORD_SIZE
            for (i in start until endExclusive) {
                val freq = buf.getInt(recBase + 8)
                if (topCount < cap) {
                    topIndices[topCount] = i
                    topFreqs[topCount] = freq
                    topCount++
                    if (topCount == cap) {
                        var wSlot = 0
                        var wFreq = topFreqs[0]
                        var wIdx = topIndices[0]
                        for (k in 1 until cap) {
                            val fk = topFreqs[k]
                            val ik = topIndices[k]
                            if (fk < wFreq || (fk == wFreq && ik > wIdx)) {
                                wFreq = fk
                                wIdx = ik
                                wSlot = k
                            }
                        }
                        worstSlot = wSlot
                        worstFreq = wFreq
                        worstIdx = wIdx
                    }
                } else if (freq > worstFreq) {
                    topIndices[worstSlot] = i
                    topFreqs[worstSlot] = freq
                    var wSlot = 0
                    var wFreq = topFreqs[0]
                    var wIdx = topIndices[0]
                    for (k in 1 until cap) {
                        val fk = topFreqs[k]
                        val ik = topIndices[k]
                        if (fk < wFreq || (fk == wFreq && ik > wIdx)) {
                            wFreq = fk
                            wIdx = ik
                            wSlot = k
                        }
                    }
                    worstSlot = wSlot
                    worstFreq = wFreq
                    worstIdx = wIdx
                }
                recBase += RECORD_SIZE
            }

            // Insertion sort the <= limit winners by (freq DESC, recIdx ASC) — zero comparator boxing
            for (i in 1 until topCount) {
                val keyIdx = topIndices[i]
                val keyFreq = topFreqs[i]
                var j = i - 1
                while (j >= 0 && (topFreqs[j] < keyFreq || (topFreqs[j] == keyFreq && topIndices[j] > keyIdx))) {
                    topIndices[j + 1] = topIndices[j]
                    topFreqs[j + 1] = topFreqs[j]
                    j--
                }
                topIndices[j + 1] = keyIdx
                topFreqs[j + 1] = keyFreq
            }

            val out = ArrayList<EnglishWord>(topCount)
            for (k in 0 until topCount) {
                val rBase = header.recordTableOff + topIndices[k] * RECORD_SIZE
                out.add(EnglishWord(readWordRaw(buf, rBase), topFreqs[k]))
            }
            return out
        }

        fun forEachInPrefixRange(
            prefix: String,
            maxScan: Int = 12_000,
            action: (word: String, freq: Int) -> Unit
        ) {
            if (prefix.isEmpty() || maxScan <= 0 || header.wordCount == 0) return
            val clean = toLowerAsciiIfNeeded(prefix)
            val buf = dupBuf()
            val start = lowerBoundPrefix(buf, clean)
            if (start >= header.wordCount || !startsWithCaseInsensitive(buf, start, clean)) return
            val endExclusive = upperBoundPrefix(buf, clean, start)
            val limitEnd = minOf(endExclusive, start + maxScan)
            var recBase = header.recordTableOff + start * RECORD_SIZE
            for (i in start until limitEnd) {
                val freq = buf.getInt(recBase + 8)
                action(readWordLower(buf, recBase), freq)
                recBase += RECORD_SIZE
            }
        }

        private fun findExactIndex(buf: ByteBuffer, target: String): Int {
            var lo = 0
            var hi = header.wordCount - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val cmp = compareWordLower(buf, mid, target)
                when {
                    cmp < 0 -> lo = mid + 1
                    cmp > 0 -> hi = mid - 1
                    else -> return mid
                }
            }
            return -1
        }

        private fun lowerBoundPrefix(buf: ByteBuffer, lowerPrefix: String): Int {
            var lo = 0
            var hi = header.wordCount
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (compareWordLower(buf, mid, lowerPrefix) < 0) lo = mid + 1 else hi = mid
            }
            return lo
        }

        private fun upperBoundPrefix(buf: ByteBuffer, lowerPrefix: String, fromIndex: Int): Int {
            val lastChar = lowerPrefix[lowerPrefix.length - 1]
            if (lastChar.code >= 0x7F) {
                var end = fromIndex
                while (end < header.wordCount && startsWithCaseInsensitive(buf, end, lowerPrefix)) {
                    end++
                }
                return end
            }
            val nextChar = (lastChar.code + 1).toChar()
            var lo = fromIndex
            var hi = header.wordCount
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (compareWordLowerWithLastChar(buf, mid, lowerPrefix, nextChar) < 0) {
                    lo = mid + 1
                } else {
                    hi = mid
                }
            }
            return lo
        }

        private fun compareWordLower(buf: ByteBuffer, recIdx: Int, target: String): Int {
            val recBase = header.recordTableOff + recIdx * RECORD_SIZE
            val wordOff = buf.getInt(recBase)
            val wordLen = buf.getShort(recBase + 4).toInt() and 0xFFFF
            val minLen = minOf(wordLen, target.length)
            var pos = header.wordPoolOff + wordOff
            for (i in 0 until minLen) {
                val tc = toLowerAsciiCode(target[i].code)
                if (tc >= 0x80) {
                    return compareUtf8LowerFallback(buf, wordOff, wordLen, target)
                }
                val wb = toLowerAsciiCode(buf.get(pos++).toInt() and 0xFF)
                if (wb != tc) return wb - tc
            }
            return wordLen - target.length
        }

        private fun compareWordLowerWithLastChar(
            buf: ByteBuffer,
            recIdx: Int,
            lowerPrefix: String,
            replacementLastChar: Char
        ): Int {
            val recBase = header.recordTableOff + recIdx * RECORD_SIZE
            val wordOff = buf.getInt(recBase)
            val wordLen = buf.getShort(recBase + 4).toInt() and 0xFFFF
            val prefixLen = lowerPrefix.length
            val minLen = minOf(wordLen, prefixLen)
            var pos = header.wordPoolOff + wordOff
            for (i in 0 until minLen) {
                val tc = if (i == prefixLen - 1) replacementLastChar.code else lowerPrefix[i].code
                if (tc >= 0x80) {
                    val alt = lowerPrefix.dropLast(1) + replacementLastChar
                    return compareUtf8LowerFallback(buf, wordOff, wordLen, alt)
                }
                val wb = toLowerAsciiCode(buf.get(pos++).toInt() and 0xFF)
                if (wb != tc) return wb - tc
            }
            return wordLen - prefixLen
        }

        private fun startsWithCaseInsensitive(buf: ByteBuffer, recIdx: Int, lowerPrefix: String): Boolean {
            val recBase = header.recordTableOff + recIdx * RECORD_SIZE
            val wordOff = buf.getInt(recBase)
            val wordLen = buf.getShort(recBase + 4).toInt() and 0xFFFF
            if (wordLen < lowerPrefix.length) return false
            var pos = header.wordPoolOff + wordOff
            for (i in 0 until lowerPrefix.length) {
                val pc = lowerPrefix[i].code
                if (pc >= 0x80) {
                    return readWordRawByOffLen(buf, wordOff, wordLen).lowercase(Locale.ROOT).startsWith(lowerPrefix)
                }
                val wb = toLowerAsciiCode(buf.get(pos++).toInt() and 0xFF)
                if (wb != pc) return false
            }
            return true
        }

        private fun compareUtf8LowerFallback(buf: ByteBuffer, wordOff: Int, wordLen: Int, target: String): Int {
            val wLower = readWordRawByOffLen(buf, wordOff, wordLen).lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8)
            val tLower = target.lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8)
            return compareUnsignedBytes(wLower, tLower)
        }

        private fun readWordRaw(buf: ByteBuffer, recBase: Int): String {
            val wordOff = buf.getInt(recBase)
            val wordLen = buf.getShort(recBase + 4).toInt() and 0xFFFF
            return readWordRawByOffLen(buf, wordOff, wordLen)
        }

        private fun readWordRawByOffLen(buf: ByteBuffer, wordOff: Int, wordLen: Int): String {
            var pos = header.wordPoolOff + wordOff
            val chars = CharArray(wordLen)
            for (i in 0 until wordLen) {
                val b = buf.get(pos++).toInt() and 0xFF
                if (b >= 0x80) {
                    val bytes = ByteArray(wordLen)
                    var p2 = header.wordPoolOff + wordOff
                    for (j in 0 until wordLen) bytes[j] = buf.get(p2++)
                    return String(bytes, Charsets.UTF_8)
                }
                chars[i] = b.toChar()
            }
            return String(chars)
        }

        private fun readWordLower(buf: ByteBuffer, recBase: Int): String {
            val flags = buf.getShort(recBase + 6).toInt() and 0xFFFF
            val wordOff = buf.getInt(recBase)
            val wordLen = buf.getShort(recBase + 4).toInt() and 0xFFFF
            if ((flags and FLAG_HAS_UPPERCASE) == 0) {
                return readWordRawByOffLen(buf, wordOff, wordLen)
            }
            var pos = header.wordPoolOff + wordOff
            val chars = CharArray(wordLen)
            for (i in 0 until wordLen) {
                val b = buf.get(pos++).toInt() and 0xFF
                if (b >= 0x80) {
                    return readWordRawByOffLen(buf, wordOff, wordLen).lowercase(Locale.ROOT)
                }
                chars[i] = toLowerAsciiCode(b).toChar()
            }
            return String(chars)
        }
    }

    internal fun computeSha256(input: InputStream): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(IO_BUFFER_SIZE)
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            md.update(buf, 0, read)
        }
        return md.digest()
    }

    internal fun compileFromGzipStream(
        rawGzipStream: InputStream,
        targetFile: File,
        expectedSourceSha256: ByteArray? = null
    ): CompileResult {
        val md = MessageDigest.getInstance("SHA-256")
        val digestStream = DigestInputStream(rawGzipStream, md)
        val entries = LinkedHashMap<String, Pair<String, Int>>(196_608)
        val gz = GZIPInputStream(digestStream)
        val reader = BufferedReader(InputStreamReader(gz, Charsets.UTF_8))
        try {
            var line = reader.readLine()
            while (line != null) {
                parseLineInto(line, entries)
                line = reader.readLine()
            }
            // Drain any remaining trailing bytes before closing so SHA-256 covers the full stream.
            val drain = ByteArray(1024)
            while (digestStream.read(drain) > 0) {
                // no-op
            }
        } finally {
            runCatching { reader.close() }
        }
        val sha256 = expectedSourceSha256 ?: md.digest()
        return writeCompiledFile(entries, sha256, targetFile)
    }

    internal fun compileFromLines(
        lines: Sequence<String>,
        targetFile: File,
        sourceSha256: ByteArray = ByteArray(SHA256_SIZE)
    ): CompileResult {
        require(sourceSha256.size == SHA256_SIZE) { "sourceSha256 must be 32 bytes" }
        val entries = LinkedHashMap<String, Pair<String, Int>>(16_384)
        for (line in lines) {
            parseLineInto(line, entries)
        }
        return writeCompiledFile(entries, sourceSha256, targetFile)
    }

    private fun parseLineInto(line: String, out: MutableMap<String, Pair<String, Int>>) {
        val tab = line.indexOf('\t')
        if (tab <= 0) return
        val rawWord = line.substring(0, tab).trim()
        if (rawWord.isEmpty()) return
        val lower = rawWord.lowercase(Locale.ROOT)
        val freq = line.substring(tab + 1).trim().toIntOrNull() ?: 1
        val prev = out[lower]
        if (prev == null || freq > prev.second) {
            out[lower] = rawWord to freq
        }
    }

    private class CompiledRecord(
        val lowerBytes: ByteArray,
        val rawBytes: ByteArray,
        val freq: Int,
        val hasUppercase: Boolean
    )

    private fun writeCompiledFile(
        entries: Map<String, Pair<String, Int>>,
        sourceSha256: ByteArray,
        targetFile: File
    ): CompileResult {
        require(sourceSha256.size == SHA256_SIZE) { "sourceSha256 must be 32 bytes" }
        val target = targetFile.absoluteFile
        val parentDir = target.parentFile ?: File(".")
        if (!parentDir.exists() && !parentDir.mkdirs() && !parentDir.exists()) {
            throw IOException("Failed to create CKEN cache directory: ${parentDir.absolutePath}")
        }

        val records = ArrayList<CompiledRecord>(entries.size)
        var wordPoolBytesLong = 0L
        for ((lower, pair) in entries) {
            val rawWord = pair.first
            val freq = pair.second
            val rawBytes = rawWord.toByteArray(Charsets.UTF_8)
            if (rawBytes.isEmpty() || rawBytes.size > 0xFFFF) continue
            val hasUpper = rawWord != lower
            val lowerBytes = if (hasUpper) lower.toByteArray(Charsets.UTF_8) else rawBytes
            records.add(CompiledRecord(lowerBytes, rawBytes, freq, hasUpper))
            wordPoolBytesLong += rawBytes.size.toLong()
        }
        records.sortWith { a, b -> compareUnsignedBytes(a.lowerBytes, b.lowerBytes) }

        val wordCount = records.size
        val recordTableOffLong = HEADER_SIZE.toLong()
        val wordPoolOffLong = recordTableOffLong + wordCount.toLong() * RECORD_SIZE
        val totalFileSizeLong = wordPoolOffLong + wordPoolBytesLong + FOOTER_SIZE
        if (totalFileSizeLong > Int.MAX_VALUE.toLong() || wordPoolBytesLong > Int.MAX_VALUE.toLong()) {
            throw IOException("CKEN output exceeds 2 GiB limit: $totalFileSizeLong")
        }

        val headerBytes = ByteArray(HEADER_SIZE)
        val hb = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)
        hb.putInt(0, MAGIC_CKEN)
        hb.putInt(4, CKEN_VERSION)
        System.arraycopy(sourceSha256, 0, headerBytes, 8, SHA256_SIZE)
        hb.putInt(40, wordCount)
        hb.putInt(44, recordTableOffLong.toInt())
        hb.putInt(48, wordPoolOffLong.toInt())
        hb.putInt(52, wordPoolBytesLong.toInt())
        hb.putInt(56, totalFileSizeLong.toInt())
        val crc = CRC32().apply { update(headerBytes, 0, 60) }
        hb.putInt(60, crc.value.toInt())

        val nonce = "${System.nanoTime()}_${Thread.currentThread().id}"
        val tmpFile = File(parentDir, "${target.name}.$nonce.tmp")
        try {
            FileOutputStream(tmpFile).use { rawFos ->
                val bos = BufferedOutputStream(rawFos, IO_BUFFER_SIZE)
                bos.write(headerBytes)
                var poolCursor = 0
                for (rec in records) {
                    writeIntLE(bos, poolCursor)
                    writeShortLE(bos, rec.rawBytes.size)
                    writeShortLE(bos, if (rec.hasUppercase) FLAG_HAS_UPPERCASE else 0)
                    writeIntLE(bos, rec.freq)
                    poolCursor += rec.rawBytes.size
                }
                for (rec in records) {
                    bos.write(rec.rawBytes)
                }
                writeIntLE(bos, MAGIC_CKEN)
                bos.flush()
                rawFos.fd.sync()
            }

            val valid = FileInputStream(tmpFile).use { fis ->
                readAndValidateHeader(fis.channel, expectedSourceSha256 = sourceSha256) != null
            }
            if (!valid) {
                throw IOException("Assembled CKEN temp file failed header/footer verification")
            }

            atomicReplace(tmpFile, target)
            return CompileResult(
                wordCount = wordCount,
                wordPoolBytes = wordPoolBytesLong.toInt(),
                totalFileSize = totalFileSizeLong.toInt(),
                sourceSha256 = sourceSha256.copyOf()
            )
        } finally {
            if (tmpFile.exists()) tmpFile.delete()
        }
    }

    /**
     * Validates magic, version, header CRC-32, optional SHA-256, section offsets, footer magic,
     * and boundary records, then maps the file read-only. Returns `null` on any error (never throws).
     */
    internal fun openMapped(file: File, expectedSourceSha256: ByteArray? = null): MappedEnglishDict? {
        if (!file.isFile) return null
        return try {
            FileInputStream(file).use { fis ->
                val channel = fis.channel
                val header = readAndValidateHeader(channel, expectedSourceSha256) ?: return null
                val mapped = channel.map(FileChannel.MapMode.READ_ONLY, 0L, header.totalFileSize.toLong())
                MappedEnglishDict(
                    baseBuf = mapped.duplicate().order(ByteOrder.LITTLE_ENDIAN),
                    header = header
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readAndValidateHeader(
        channel: FileChannel,
        expectedSourceSha256: ByteArray?
    ): Header? {
        val fileSize = channel.size()
        if (fileSize < (HEADER_SIZE + FOOTER_SIZE).toLong() || fileSize > Int.MAX_VALUE.toLong()) {
            return null
        }

        val headerBytes = readFullyAt(channel, 0L, HEADER_SIZE) ?: return null
        val hb = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)
        if (hb.getInt(0) != MAGIC_CKEN || hb.getInt(4) != CKEN_VERSION) return null

        val crc = CRC32().apply { update(headerBytes, 0, 60) }
        if (crc.value.toInt() != hb.getInt(60)) return null

        val sourceSha256 = headerBytes.copyOfRange(8, 8 + SHA256_SIZE)
        if (expectedSourceSha256 != null) {
            if (expectedSourceSha256.size != SHA256_SIZE || !sourceSha256.contentEquals(expectedSourceSha256)) {
                return null
            }
        }

        val wordCount = hb.getInt(40)
        val recordTableOff = hb.getInt(44)
        val wordPoolOff = hb.getInt(48)
        val wordPoolBytes = hb.getInt(52)
        val totalFileSize = hb.getInt(56)

        if (wordCount < 0 || wordPoolBytes < 0) return null
        if (recordTableOff != HEADER_SIZE) return null

        val expWordPoolOff = HEADER_SIZE.toLong() + wordCount.toLong() * RECORD_SIZE
        if (wordPoolOff.toLong() != expWordPoolOff) return null

        val expTotalFileSize = expWordPoolOff + wordPoolBytes.toLong() + FOOTER_SIZE
        if (totalFileSize.toLong() != expTotalFileSize || fileSize != expTotalFileSize) return null

        val footerBytes = readFullyAt(channel, fileSize - FOOTER_SIZE, FOOTER_SIZE) ?: return null
        if (ByteBuffer.wrap(footerBytes).order(ByteOrder.LITTLE_ENDIAN).getInt(0) != MAGIC_CKEN) {
            return null
        }

        if (wordCount > 0) {
            if (!validateRecordAt(channel, recordTableOff.toLong(), wordPoolBytes)) return null
            if (wordCount > 1) {
                val lastOff = recordTableOff.toLong() + (wordCount - 1).toLong() * RECORD_SIZE
                if (!validateRecordAt(channel, lastOff, wordPoolBytes)) return null
            }
        }

        return Header(
            sourceSha256 = sourceSha256,
            wordCount = wordCount,
            recordTableOff = recordTableOff,
            wordPoolOff = wordPoolOff,
            wordPoolBytes = wordPoolBytes,
            totalFileSize = totalFileSize
        )
    }

    private fun validateRecordAt(channel: FileChannel, offset: Long, wordPoolBytes: Int): Boolean {
        val raw = readFullyAt(channel, offset, RECORD_SIZE) ?: return false
        val rb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        val wordOff = rb.getInt(0)
        val wordLen = rb.getShort(4).toInt() and 0xFFFF
        if (wordOff < 0 || wordLen <= 0) return false
        if (wordOff.toLong() + wordLen.toLong() > wordPoolBytes.toLong()) return false
        return true
    }

    private fun readFullyAt(channel: FileChannel, offset: Long, length: Int): ByteArray? {
        val out = ByteArray(length)
        val buf = ByteBuffer.wrap(out)
        var pos = offset
        while (buf.hasRemaining()) {
            val n = channel.read(buf, pos)
            if (n <= 0) return null
            pos += n
        }
        return out
    }

    private fun toLowerAsciiCode(b: Int): Int =
        if (b in 'A'.code..'Z'.code) b + 32 else b

    private fun toLowerAsciiIfNeeded(s: String): String {
        for (i in 0 until s.length) {
            val c = s[i]
            if (c in 'A'..'Z' || c.code >= 0x80) return s.lowercase(Locale.ROOT)
        }
        return s
    }

    private fun compareUnsignedBytes(a: ByteArray, b: ByteArray): Int {
        val minLen = minOf(a.size, b.size)
        for (i in 0 until minLen) {
            val diff = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
            if (diff != 0) return diff
        }
        return a.size - b.size
    }

    private fun atomicReplace(tmpFile: File, targetFile: File) {
        try {
            Files.move(
                tmpFile.toPath(),
                targetFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
            return
        } catch (_: AtomicMoveNotSupportedException) {
            // Fall through to standard replace move
        } catch (_: Exception) {
            // Fall through to standard replace move
        }
        try {
            Files.move(
                tmpFile.toPath(),
                targetFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
            return
        } catch (_: Exception) {
            // Fall through to File.renameTo
        }
        if (targetFile.exists() && !targetFile.delete()) {
            throw IOException("Failed to delete stale target file: ${targetFile.absolutePath}")
        }
        if (!tmpFile.renameTo(targetFile)) {
            throw IOException("Failed to rename ${tmpFile.name} to ${targetFile.name}")
        }
    }

    private fun writeIntLE(out: OutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 24) and 0xFF)
    }

    private fun writeShortLE(out: OutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
    }
}
