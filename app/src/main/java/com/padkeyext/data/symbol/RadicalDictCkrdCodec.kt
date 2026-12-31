package com.padkeyext.data.symbol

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
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.CRC32
import java.util.zip.GZIPInputStream

/**
 * Zero-GC read-only `mmap` binary codec (`CKRD v1`) for ChisaKey's ~132K radical-pinyin dictionary.
 *
 * Binary Layout (all Little-Endian):
 * - Header (64 bytes): magic `"CKRD"` (`0x44524B43`), version `1`, `sourceAssetSize`,
 *   counts (`record`, `exact`, `part`, `prefix2`, `plainPinyin`, `charToPinyin`, `posting`),
 *   pool offsets (`postingPoolOff`, `asciiPoolOff`, `utf16PoolOff`), `totalFileSize`,
 *   CRC-32 of `[0..55]`, reserved `0`.
 * - Record Table (`recordCount * 24` B): `charOff`, `pinyinOff`, `codeOff`, `weight`,
 *   `charLen: UShort`, `pinyinLen: UShort`, `codeLen: UShort`, `partCount: UShort`.
 * - 4 Sorted Key Tables (`exact`, `part`, `prefix2`, `plainPinyin`; `16` B/entry, unsigned UTF-8 asc):
 *   `keyOff`, `keyLen`, `postingStart`, `postingCount`.
 * - `charToPinyin` Table (`12` B/entry, UTF-16 asc): `charOff`, `pinyinOff`, `charLen: UShort`, `pinyinLen: UShort`.
 * - Shared Posting Pool (`postingCount * 4` B): flat `Int` record indices.
 * - ASCII/UTF-8 Pool + UTF-16LE Pool (deduplicated) + 4-byte trailing magic `"CKRD"` footer.
 */
internal object RadicalDictCkrdCodec {

    internal const val MAGIC_CKRD = 0x44524B43 // "CKRD" LE
    internal const val CKRD_VERSION = 1
    internal const val HEADER_SIZE = 64
    internal const val FOOTER_SIZE = 4
    internal const val RECORD_SIZE = 24
    internal const val KEY_RECORD_SIZE = 16
    internal const val CHAR_PINYIN_RECORD_SIZE = 12
    internal const val CACHE_FILE_PREFIX = "radical_v1_"
    internal const val CACHE_FILE_SUFFIX = ".ckrd"
    private const val IO_BUFFER_SIZE = 64 * 1024

    internal data class CompileResult(
        val recordCount: Int,
        val exactCount: Int,
        val partCount: Int,
        val prefix2Count: Int,
        val plainPinyinCount: Int,
        val charToPinyinCount: Int,
        val totalFileSize: Int
    )

    internal data class Header(
        val sourceAssetSize: Int,
        val recordCount: Int,
        val exactCount: Int,
        val partCount: Int,
        val prefix2Count: Int,
        val plainPinyinCount: Int,
        val charToPinyinCount: Int,
        val postingCount: Int,
        val recordTableOff: Int,
        val exactTableOff: Int,
        val partTableOff: Int,
        val prefix2TableOff: Int,
        val plainPinyinTableOff: Int,
        val charToPinyinTableOff: Int,
        val postingPoolOff: Int,
        val asciiPoolOff: Int,
        val utf16PoolOff: Int,
        val asciiPoolBytes: Int,
        val utf16PoolChars: Int,
        val totalFileSize: Int
    )

    internal class MappedRadicalDict(
        private val baseBuf: ByteBuffer,
        internal val header: Header
    ) : RadicalLookupSource {
        val sourceAssetSize: Int get() = header.sourceAssetSize
        override val recordCount: Int get() = header.recordCount
        val exactCount: Int get() = header.exactCount
        val partKeyCount: Int get() = header.partCount
        val prefix2Count: Int get() = header.prefix2Count
        override val plainPinyinCount: Int get() = header.plainPinyinCount
        override val charToPinyinCount: Int get() = header.charToPinyinCount

        private fun dupBuf(): ByteBuffer = baseBuf.duplicate().order(ByteOrder.LITTLE_ENDIAN)

        override fun lookupPinyin(ch: String): String {
            if (ch.isEmpty() || header.charToPinyinCount == 0) return ""
            val buf = dupBuf()
            var lo = 0
            var hi = header.charToPinyinCount - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val base = header.charToPinyinTableOff + mid * CHAR_PINYIN_RECORD_SIZE
                val cmp = compareUtf16(buf, buf.getInt(base), buf.getShort(base + 8).toInt() and 0xFFFF, ch)
                when {
                    cmp < 0 -> lo = mid + 1
                    cmp > 0 -> hi = mid - 1
                    else -> {
                        val pyLen = buf.getShort(base + 10).toInt() and 0xFFFF
                        return if (pyLen > 0) readUtf16(buf, buf.getInt(base + 4), pyLen) else ""
                    }
                }
            }
            return ""
        }

        override fun partCount(part: String): Int {
            if (part.isEmpty() || header.partCount == 0) return 0
            val buf = dupBuf()
            val idx = findKeyIndex(buf, header.partTableOff, header.partCount, part)
            return if (idx < 0) 0 else buf.getInt(header.partTableOff + idx * KEY_RECORD_SIZE + 12)
        }

        override fun plainPinyinKeysWithPrefix(prefix: String): List<String> {
            if (prefix.isEmpty() || header.plainPinyinCount == 0) return emptyList()
            val buf = dupBuf()
            val start = lowerBoundKey(buf, header.plainPinyinTableOff, header.plainPinyinCount, prefix)
            val out = ArrayList<String>(8)
            for (i in start until header.plainPinyinCount) {
                val base = header.plainPinyinTableOff + i * KEY_RECORD_SIZE
                val kOff = buf.getInt(base)
                val kLen = buf.getInt(base + 4)
                if (!asciiKeyStartsWith(buf, kOff, kLen, prefix)) break
                out.add(readAscii(buf, kOff, kLen))
            }
            return out
        }

        fun lookupExact(compactCode: String): List<RadicalRecord> =
            collectKeyBucket(header.exactTableOff, header.exactCount, compactCode)

        fun lookupPart(part: String): List<RadicalRecord> =
            collectKeyBucket(header.partTableOff, header.partCount, part)

        fun lookupPrefix2(prefix2: String): List<RadicalRecord> =
            collectKeyBucket(header.prefix2TableOff, header.prefix2Count, prefix2)

        fun lookupPlainPinyin(plainPinyin: String): List<RadicalRecord> =
            collectKeyBucket(header.plainPinyinTableOff, header.plainPinyinCount, plainPinyin)

        private inline fun withPostingRange(
            tableOff: Int,
            keyCount: Int,
            key: String,
            block: (buf: ByteBuffer, pStart: Int, pCount: Int) -> Unit
        ) {
            if (key.isEmpty() || keyCount == 0) return
            val buf = dupBuf()
            val idx = findKeyIndex(buf, tableOff, keyCount, key)
            if (idx < 0) return
            val keyBase = tableOff + idx * KEY_RECORD_SIZE
            block(buf, buf.getInt(keyBase + 8), buf.getInt(keyBase + 12))
        }

        override fun forEachExact(compactCode: String, action: (RadicalRecord) -> Unit) =
            forEachKeyBucket(header.exactTableOff, header.exactCount, compactCode, action)

        override fun forEachPlainPinyin(plainPinyin: String, action: (RadicalRecord) -> Unit) =
            forEachKeyBucket(header.plainPinyinTableOff, header.plainPinyinCount, plainPinyin, action)

        override fun forEachPartAllTokens(
            part: String, tokens: List<String>, maxScan: Int, shouldStop: () -> Boolean, action: (RadicalRecord) -> Unit
        ) = withPostingRange(header.partTableOff, header.partCount, part) { buf, pStart, pCount ->
            val minParts = tokens.size
            var scanned = 0
            for (i in 0 until pCount) {
                val rBase = header.recordTableOff + buf.getInt(header.postingPoolOff + (pStart + i) * 4) * RECORD_SIZE
                if ((buf.getShort(rBase + 22).toInt() and 0xFFFF) < minParts) continue
                if (codeHasEveryToken(buf, buf.getInt(rBase + 8), buf.getShort(rBase + 20).toInt() and 0xFFFF, tokens)) {
                    action(readRecordAtBase(buf, rBase))
                }
                if (maxScan > 0 && ++scanned >= maxScan && shouldStop()) break
            }
        }

        override fun forEachPartTokensInOrder(
            part: String, tokens: List<String>, maxScan: Int, shouldStop: () -> Boolean, action: (RadicalRecord) -> Unit
        ) = withPostingRange(header.partTableOff, header.partCount, part) { buf, pStart, pCount ->
            val minParts = tokens.size
            var scanned = 0
            for (i in 0 until pCount) {
                val rBase = header.recordTableOff + buf.getInt(header.postingPoolOff + (pStart + i) * 4) * RECORD_SIZE
                if ((buf.getShort(rBase + 22).toInt() and 0xFFFF) >= minParts &&
                    codeMatchesTokensInOrder(buf, buf.getInt(rBase + 8), buf.getShort(rBase + 20).toInt() and 0xFFFF, tokens)
                ) {
                    action(readRecordAtBase(buf, rBase))
                }
                if (++scanned >= maxScan && shouldStop()) break
            }
        }

        override fun forEachPartSingle(
            part: String, maxScan: Int, shouldStop: () -> Boolean, action: (RadicalRecord) -> Unit
        ) = withPostingRange(header.partTableOff, header.partCount, part) { buf, pStart, pCount ->
            var scanned = 0
            for (i in 0 until pCount) {
                val rBase = header.recordTableOff + buf.getInt(header.postingPoolOff + (pStart + i) * 4) * RECORD_SIZE
                action(readRecordAtBase(buf, rBase))
                if (++scanned >= maxScan && shouldStop()) break
            }
        }

        override fun forEachPrefix2(
            prefix2: String, variant: String, maxScan: Int, shouldStop: () -> Boolean, action: (RadicalRecord) -> Unit
        ) = withPostingRange(header.prefix2TableOff, header.prefix2Count, prefix2) { buf, pStart, pCount ->
            var scanned = 0
            for (i in 0 until pCount) {
                val rBase = header.recordTableOff + buf.getInt(header.postingPoolOff + (pStart + i) * 4) * RECORD_SIZE
                if (compactStartsWith(buf, buf.getInt(rBase + 8), buf.getShort(rBase + 20).toInt() and 0xFFFF, variant)) {
                    action(readRecordAtBase(buf, rBase))
                }
                if (++scanned >= maxScan && shouldStop()) break
            }
        }

        override fun forEachAllStartingWith(prefix: String, shouldStop: () -> Boolean, action: (RadicalRecord) -> Unit) {
            if (prefix.isEmpty() || header.recordCount == 0) return
            val buf = dupBuf()
            var rBase = header.recordTableOff
            for (i in 0 until header.recordCount) {
                if (compactStartsWith(buf, buf.getInt(rBase + 8), buf.getShort(rBase + 20).toInt() and 0xFFFF, prefix)) {
                    action(readRecordAtBase(buf, rBase))
                    if (shouldStop()) break
                }
                rBase += RECORD_SIZE
            }
        }

        private fun forEachKeyBucket(tableOff: Int, keyCount: Int, key: String, action: (RadicalRecord) -> Unit) =
            withPostingRange(tableOff, keyCount, key) { buf, pStart, pCount ->
                for (i in 0 until pCount) {
                    val rBase = header.recordTableOff + buf.getInt(header.postingPoolOff + (pStart + i) * 4) * RECORD_SIZE
                    action(readRecordAtBase(buf, rBase))
                }
            }

        private fun collectKeyBucket(tableOff: Int, keyCount: Int, key: String): List<RadicalRecord> {
            val out = ArrayList<RadicalRecord>()
            forEachKeyBucket(tableOff, keyCount, key) { out.add(it) }
            return out
        }

        private fun findKeyIndex(buf: ByteBuffer, tableOff: Int, keyCount: Int, target: String): Int {
            var lo = 0
            var hi = keyCount - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val base = tableOff + mid * KEY_RECORD_SIZE
                val cmp = compareAsciiKey(buf, buf.getInt(base), buf.getInt(base + 4), target)
                when {
                    cmp < 0 -> lo = mid + 1
                    cmp > 0 -> hi = mid - 1
                    else -> return mid
                }
            }
            return -1
        }

        private fun lowerBoundKey(buf: ByteBuffer, tableOff: Int, keyCount: Int, target: String): Int {
            var lo = 0
            var hi = keyCount
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                val base = tableOff + mid * KEY_RECORD_SIZE
                if (compareAsciiKey(buf, buf.getInt(base), buf.getInt(base + 4), target) < 0) lo = mid + 1 else hi = mid
            }
            return lo
        }

        private fun compareAsciiKey(buf: ByteBuffer, keyOff: Int, keyLen: Int, target: String): Int {
            val minLen = minOf(keyLen, target.length)
            var pos = header.asciiPoolOff + keyOff
            for (i in 0 until minLen) {
                val tc = target[i].code
                if (tc >= 0x80) return compareUtf8Bytes(buf, keyOff, keyLen, target.toByteArray(Charsets.UTF_8))
                val kb = buf.get(pos++).toInt() and 0xFF
                if (kb != tc) return kb - tc
            }
            return keyLen - target.length
        }

        private fun compareUtf8Bytes(buf: ByteBuffer, keyOff: Int, keyLen: Int, targetBytes: ByteArray): Int {
            val minLen = minOf(keyLen, targetBytes.size)
            var pos = header.asciiPoolOff + keyOff
            for (i in 0 until minLen) {
                val diff = (buf.get(pos++).toInt() and 0xFF) - (targetBytes[i].toInt() and 0xFF)
                if (diff != 0) return diff
            }
            return keyLen - targetBytes.size
        }

        private fun asciiKeyStartsWith(buf: ByteBuffer, keyOff: Int, keyLen: Int, prefix: String): Boolean {
            if (keyLen < prefix.length) return false
            var pos = header.asciiPoolOff + keyOff
            for (i in 0 until prefix.length) {
                val pc = prefix[i].code
                if (pc >= 0x80) return readAscii(buf, keyOff, keyLen).startsWith(prefix)
                if ((buf.get(pos++).toInt() and 0xFF) != pc) return false
            }
            return true
        }

        private fun compareUtf16(buf: ByteBuffer, charOff: Int, charLen: Int, target: String): Int {
            val minLen = minOf(charLen, target.length)
            var byteOff = header.utf16PoolOff + charOff * 2
            for (i in 0 until minLen) {
                val c = buf.getChar(byteOff)
                val t = target[i]
                if (c != t) return c.code - t.code
                byteOff += 2
            }
            return charLen - target.length
        }

        private fun readUtf16(buf: ByteBuffer, charOff: Int, charLen: Int): String {
            val chars = CharArray(charLen)
            var byteOff = header.utf16PoolOff + charOff * 2
            for (i in 0 until charLen) {
                chars[i] = buf.getChar(byteOff)
                byteOff += 2
            }
            return String(chars)
        }

        private fun readAscii(buf: ByteBuffer, keyOff: Int, keyLen: Int): String {
            val bytes = ByteArray(keyLen)
            var pos = header.asciiPoolOff + keyOff
            for (i in 0 until keyLen) bytes[i] = buf.get(pos++)
            return String(bytes, Charsets.UTF_8)
        }

        private fun compactStartsWith(buf: ByteBuffer, codeOff: Int, codeLen: Int, prefix: String): Boolean {
            val pLen = prefix.length
            if (pLen == 0) return true
            var pos = header.asciiPoolOff + codeOff
            val end = pos + codeLen
            var pi = 0
            while (pos < end && pi < pLen) {
                val b = buf.get(pos++).toInt() and 0xFF
                if (b == '\''.code) continue
                val pc = prefix[pi].code
                if (pc >= 0x80) return readAscii(buf, codeOff, codeLen).replace("'", "").startsWith(prefix)
                if (b != pc) return false
                pi++
            }
            return pi == pLen
        }

        private fun codeHasEveryToken(buf: ByteBuffer, codeOff: Int, codeLen: Int, tokens: List<String>): Boolean {
            val start = header.asciiPoolOff + codeOff
            val end = start + codeLen
            for (ti in tokens.indices) {
                val tok = tokens[ti]
                val tLen = tok.length
                var found = false
                var segStart = start
                while (segStart <= end) {
                    var segEnd = segStart
                    while (segEnd < end && (buf.get(segEnd).toInt() and 0xFF) != '\''.code) segEnd++
                    if (segEnd - segStart == tLen && bytesEqualToken(buf, segStart, tok)) {
                        found = true
                        break
                    }
                    segStart = segEnd + 1
                }
                if (!found) return false
            }
            return true
        }

        private fun codeMatchesTokensInOrder(buf: ByteBuffer, codeOff: Int, codeLen: Int, tokens: List<String>): Boolean {
            val end = header.asciiPoolOff + codeOff + codeLen
            var segStart = header.asciiPoolOff + codeOff
            for (ti in tokens.indices) {
                val tok = tokens[ti]
                val tLen = tok.length
                var matched = false
                while (segStart <= end) {
                    var segEnd = segStart
                    while (segEnd < end && (buf.get(segEnd).toInt() and 0xFF) != '\''.code) segEnd++
                    val nextSeg = segEnd + 1
                    if (segEnd - segStart >= tLen && bytesEqualToken(buf, segStart, tok)) {
                        segStart = nextSeg
                        matched = true
                        break
                    }
                    segStart = nextSeg
                }
                if (!matched) return false
            }
            return true
        }

        private fun bytesEqualToken(buf: ByteBuffer, pos: Int, tok: String): Boolean {
            for (j in 0 until tok.length) {
                val tc = tok[j].code
                if (tc >= 0x80) return true
                if ((buf.get(pos + j).toInt() and 0xFF) != tc) return false
            }
            return true
        }

        private fun readRecordAtBase(buf: ByteBuffer, rBase: Int): RadicalRecord {
            val charOff = buf.getInt(rBase)
            val pyOff = buf.getInt(rBase + 4)
            val codeOff = buf.getInt(rBase + 8)
            val weight = buf.getInt(rBase + 12)
            val charLen = buf.getShort(rBase + 16).toInt() and 0xFFFF
            val pyLen = buf.getShort(rBase + 18).toInt() and 0xFFFF
            val codeLen = buf.getShort(rBase + 20).toInt() and 0xFFFF
            val partCount = buf.getShort(rBase + 22).toInt() and 0xFFFF

            val ch = readUtf16(buf, charOff, charLen)
            val pinyin = if (pyLen > 0) readUtf16(buf, pyOff, pyLen) else ""
            val rawCode = readAscii(buf, codeOff, codeLen)

            val parts = ArrayList<String>(partCount.coerceAtLeast(1))
            val compactSb = StringBuilder(codeLen)
            val displayChars = CharArray(rawCode.length)
            var segStart = 0
            for (i in rawCode.indices) {
                val c = rawCode[i]
                if (c == '\'') {
                    displayChars[i] = '·'
                    if (i > segStart) parts.add(rawCode.substring(segStart, i))
                    segStart = i + 1
                } else {
                    displayChars[i] = c
                    compactSb.append(c)
                }
            }
            if (segStart < rawCode.length) parts.add(rawCode.substring(segStart))

            return RadicalRecord(ch, String(displayChars), compactSb.toString(), parts, weight, pinyin)
        }
    }

    internal fun extractPlainPinyins(tonePinyin: String): List<String> {
        if (tonePinyin.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>(2)
        val sb = StringBuilder(8)
        for (raw in tonePinyin.split('/', ',', ' ', ';')) {
            sb.setLength(0)
            for (c in raw.lowercase()) {
                when (c) {
                    'ā', 'á', 'ǎ', 'à' -> sb.append('a')
                    'ē', 'é', 'ě', 'è', 'ê' -> sb.append('e')
                    'ī', 'í', 'ǐ', 'ì' -> sb.append('i')
                    'ō', 'ó', 'ǒ', 'ò' -> sb.append('o')
                    'ū', 'ú', 'ǔ', 'ù' -> sb.append('u')
                    'ǖ', 'ǘ', 'ǚ', 'ǜ', 'ü' -> sb.append('v')
                    'ń', 'ň', 'ǹ' -> sb.append('n')
                    'ḿ' -> sb.append('m')
                    in 'a'..'z' -> sb.append(c)
                }
            }
            if (sb.isNotEmpty()) out.add(sb.toString())
        }
        return out.toList()
    }

    internal fun compileFromGzipStream(
        input: InputStream,
        sourceAssetSize: Int = 0,
        targetFile: File
    ): CompileResult = GZIPInputStream(input).use { gz ->
        BufferedReader(InputStreamReader(gz, Charsets.UTF_8)).use { reader ->
            compileFromLines(reader.lineSequence(), sourceAssetSize, targetFile)
        }
    }

    internal fun compileFromLines(
        lines: Sequence<String>,
        sourceAssetSize: Int = 0,
        targetFile: File
    ): CompileResult {
        val target = targetFile.absoluteFile
        val parentDir = target.parentFile ?: File(".")
        if (!parentDir.exists() && !parentDir.mkdirs() && !parentDir.exists()) {
            throw IOException("Failed to create CKRD cache directory: ${parentDir.absolutePath}")
        }

        val rawRecords = ArrayList<RawRecord>(135_000)
        val exactMap = HashMap<String, IntList>(65_536)
        val partMap = HashMap<String, IntList>(512)
        val prefix2Map = HashMap<String, IntList>(256)
        val plainPinyinMap = HashMap<String, IntList>(512)
        val charToPinyinMap = HashMap<String, String>(48_000)
        val plainCache = HashMap<String, List<String>>(4_096)
        val seenParts = HashSet<String>(16)

        for (line in lines) {
            val cols = line.split('\t')
            if (cols.size < 2) continue
            val ch = cols[0]
            val code = cols[1]
            val weight = cols.getOrNull(2)?.toIntOrNull() ?: 1
            val pinyin = cols.getOrNull(3).orEmpty()
            if (pinyin.isNotEmpty() && !charToPinyinMap.containsKey(ch)) charToPinyinMap[ch] = pinyin
            val parts = code.split('\'').filter { it.isNotEmpty() }
            val compact = parts.joinToString("")
            if (compact.isEmpty()) continue

            val recIdx = rawRecords.size
            rawRecords.add(RawRecord(ch, pinyin, parts.joinToString("'"), weight, parts.size))
            exactMap.getOrPut(compact) { IntList(2) }.add(recIdx)
            if (compact.length >= 2) prefix2Map.getOrPut(compact.substring(0, 2)) { IntList(32) }.add(recIdx)
            when (parts.size) {
                1 -> partMap.getOrPut(parts[0]) { IntList(16) }.add(recIdx)
                2 -> {
                    partMap.getOrPut(parts[0]) { IntList(16) }.add(recIdx)
                    if (parts[1] != parts[0]) partMap.getOrPut(parts[1]) { IntList(16) }.add(recIdx)
                }
                else -> {
                    seenParts.clear()
                    for (p in parts) if (seenParts.add(p)) partMap.getOrPut(p) { IntList(16) }.add(recIdx)
                }
            }
            if (pinyin.isNotEmpty()) {
                for (py in plainCache.getOrPut(pinyin) { extractPlainPinyins(pinyin) }) {
                    plainPinyinMap.getOrPut(py) { IntList(16) }.add(recIdx)
                }
            }
        }

        val exactEntries = buildSortedEntries(exactMap)
        val partEntries = buildSortedEntries(partMap)
        val prefix2Entries = buildSortedEntries(prefix2Map)
        val plainPinyinEntries = buildSortedEntries(plainPinyinMap)
        val charEntries = charToPinyinMap.entries
            .filter { it.key.isNotEmpty() && it.value.isNotEmpty() && it.key.length <= 0xFFFF && it.value.length <= 0xFFFF }
            .sortedWith { a, b -> a.key.compareTo(b.key) }

        val asciiOffsets = HashMap<String, Int>(maxOf(rawRecords.size + exactEntries.size, 64))
        val asciiChunks = ArrayList<ByteArray>(maxOf(rawRecords.size / 2, 64))
        var asciiPoolBytesLong = 0L
        fun internAscii(str: String, preBytes: ByteArray? = null): Int {
            asciiOffsets[str]?.let { return it }
            val bytes = preBytes ?: str.toByteArray(Charsets.UTF_8)
            val off = asciiPoolBytesLong.toInt()
            asciiOffsets[str] = off
            asciiChunks.add(bytes)
            asciiPoolBytesLong += bytes.size.toLong()
            return off
        }

        val utf16Offsets = HashMap<String, Int>(maxOf(charEntries.size + 4096, 64))
        val utf16Strings = ArrayList<String>(maxOf(charEntries.size + 4096, 64))
        var utf16PoolCharsLong = 0L
        fun internUtf16(str: String): Int {
            if (str.isEmpty()) return 0
            utf16Offsets[str]?.let { return it }
            val off = utf16PoolCharsLong.toInt()
            utf16Offsets[str] = off
            utf16Strings.add(str)
            utf16PoolCharsLong += str.length.toLong()
            return off
        }

        val recCodeByteLens = IntArray(rawRecords.size)
        for (i in rawRecords.indices) {
            val r = rawRecords[i]
            val codeBytes = r.normalizedCode.toByteArray(Charsets.UTF_8)
            require(r.char.length <= 0xFFFF && r.pinyin.length <= 0xFFFF && codeBytes.size <= 0xFFFF && r.partCount <= 0xFFFF)
            recCodeByteLens[i] = codeBytes.size
            internUtf16(r.char)
            internUtf16(r.pinyin)
            internAscii(r.normalizedCode, codeBytes)
        }
        for (e in charEntries) {
            internUtf16(e.key)
            internUtf16(e.value)
        }

        var postingCountLong = 0L
        val allKeyTables = listOf(exactEntries, partEntries, prefix2Entries, plainPinyinEntries)
        for (tbl in allKeyTables) {
            for (e in tbl) {
                internAscii(e.key, e.bytes)
                postingCountLong += e.postings.size.toLong()
            }
        }

        val recordTableOff = HEADER_SIZE.toLong()
        val exactTableOff = recordTableOff + rawRecords.size.toLong() * RECORD_SIZE
        val partTableOff = exactTableOff + exactEntries.size.toLong() * KEY_RECORD_SIZE
        val prefix2TableOff = partTableOff + partEntries.size.toLong() * KEY_RECORD_SIZE
        val plainPinyinTableOff = prefix2TableOff + prefix2Entries.size.toLong() * KEY_RECORD_SIZE
        val charToPinyinTableOff = plainPinyinTableOff + plainPinyinEntries.size.toLong() * KEY_RECORD_SIZE
        val postingPoolOff = charToPinyinTableOff + charEntries.size.toLong() * CHAR_PINYIN_RECORD_SIZE
        val asciiPoolOff = postingPoolOff + postingCountLong * 4L
        val utf16PoolOff = asciiPoolOff + asciiPoolBytesLong
        val totalFileSizeLong = utf16PoolOff + utf16PoolCharsLong * 2L + FOOTER_SIZE
        if (totalFileSizeLong > Int.MAX_VALUE.toLong() || postingCountLong > Int.MAX_VALUE.toLong()) {
            throw IOException("CKRD output exceeds 2 GiB limit: $totalFileSizeLong")
        }

        val headerBytes = ByteArray(HEADER_SIZE)
        val hb = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)
        hb.putInt(0, MAGIC_CKRD); hb.putInt(4, CKRD_VERSION); hb.putInt(8, sourceAssetSize)
        hb.putInt(12, rawRecords.size); hb.putInt(16, exactEntries.size); hb.putInt(20, partEntries.size)
        hb.putInt(24, prefix2Entries.size); hb.putInt(28, plainPinyinEntries.size); hb.putInt(32, charEntries.size)
        hb.putInt(36, postingCountLong.toInt()); hb.putInt(40, postingPoolOff.toInt())
        hb.putInt(44, asciiPoolOff.toInt()); hb.putInt(48, utf16PoolOff.toInt()); hb.putInt(52, totalFileSizeLong.toInt())
        val crc = CRC32().apply { update(headerBytes, 0, 56) }
        hb.putInt(56, crc.value.toInt()); hb.putInt(60, 0)

        val tmpFile = File(parentDir, "${target.name}.${System.nanoTime()}_${Thread.currentThread().id}.tmp")
        try {
            FileOutputStream(tmpFile).use { rawFos ->
                val bos = BufferedOutputStream(rawFos, IO_BUFFER_SIZE)
                bos.write(headerBytes)
                for (i in rawRecords.indices) {
                    val r = rawRecords[i]
                    writeIntLE(bos, if (r.char.isEmpty()) 0 else utf16Offsets.getValue(r.char))
                    writeIntLE(bos, if (r.pinyin.isEmpty()) 0 else utf16Offsets.getValue(r.pinyin))
                    writeIntLE(bos, asciiOffsets.getValue(r.normalizedCode))
                    writeIntLE(bos, r.weight)
                    writeShortLE(bos, r.char.length); writeShortLE(bos, r.pinyin.length)
                    writeShortLE(bos, recCodeByteLens[i]); writeShortLE(bos, r.partCount)
                }
                var postingCursor = 0
                for (tbl in allKeyTables) {
                    for (e in tbl) {
                        writeIntLE(bos, asciiOffsets.getValue(e.key)); writeIntLE(bos, e.bytes.size)
                        writeIntLE(bos, postingCursor); writeIntLE(bos, e.postings.size)
                        postingCursor += e.postings.size
                    }
                }
                for (e in charEntries) {
                    writeIntLE(bos, utf16Offsets.getValue(e.key)); writeIntLE(bos, utf16Offsets.getValue(e.value))
                    writeShortLE(bos, e.key.length); writeShortLE(bos, e.value.length)
                }
                for (tbl in allKeyTables) {
                    for (e in tbl) {
                        val arr = e.postings.data
                        for (i in 0 until e.postings.size) writeIntLE(bos, arr[i])
                    }
                }
                for (chunk in asciiChunks) bos.write(chunk)
                for (s in utf16Strings) writeUtf16LE(bos, s)
                writeIntLE(bos, MAGIC_CKRD)
                bos.flush()
                rawFos.fd.sync()
            }

            val valid = FileInputStream(tmpFile).use { readAndValidateHeader(it.channel, sourceAssetSize) != null }
            if (!valid) throw IOException("Assembled CKRD temp file failed header/footer verification")
            atomicReplace(tmpFile, target)
            return CompileResult(
                rawRecords.size, exactEntries.size, partEntries.size,
                prefix2Entries.size, plainPinyinEntries.size, charEntries.size, totalFileSizeLong.toInt()
            )
        } finally {
            if (tmpFile.exists()) tmpFile.delete()
        }
    }

    internal fun openMapped(file: File, expectedSourceSize: Int = 0): MappedRadicalDict? {
        if (!file.isFile) return null
        return try {
            FileInputStream(file).use { fis ->
                val header = readAndValidateHeader(fis.channel, expectedSourceSize) ?: return null
                val mapped = fis.channel.map(FileChannel.MapMode.READ_ONLY, 0L, header.totalFileSize.toLong())
                MappedRadicalDict(mapped.duplicate().order(ByteOrder.LITTLE_ENDIAN), header)
            }
        } catch (_: Exception) {
            null
        }
    }

    internal fun findMatchingCacheFiles(cacheDir: File, sourceAssetSize: Int): List<File> {
        if (!cacheDir.isDirectory) return emptyList()
        val prefix = if (sourceAssetSize > 0) "$CACHE_FILE_PREFIX${sourceAssetSize}_" else CACHE_FILE_PREFIX
        return cacheDir.listFiles { f ->
            f.isFile && f.name.startsWith(prefix) && f.name.endsWith(CACHE_FILE_SUFFIX)
        }?.sortedByDescending { it.lastModified() } ?: emptyList()
    }

    internal fun allocateVersionedCacheFile(cacheDir: File, sourceAssetSize: Int): File {
        if (!cacheDir.exists()) cacheDir.mkdirs()
        var ts = System.currentTimeMillis()
        while (true) {
            val cand = File(cacheDir, "$CACHE_FILE_PREFIX${sourceAssetSize}_$ts$CACHE_FILE_SUFFIX")
            if (!cand.exists()) return cand
            ts++
        }
    }

    internal fun cleanupStaleCacheFiles(cacheDir: File, activeFileName: String?) {
        if (!cacheDir.isDirectory) return
        val files = cacheDir.listFiles() ?: return
        for (f in files) {
            if (!f.isFile || f.name == activeFileName) continue
            if (f.name.startsWith("radical_") && (f.name.endsWith(CACHE_FILE_SUFFIX) || f.name.endsWith(".tmp"))) {
                runCatching { f.delete() }
            }
        }
    }

    private class RawRecord(val char: String, val pinyin: String, val normalizedCode: String, val weight: Int, val partCount: Int)

    private class IntList(initialCapacity: Int) {
        var data = IntArray(initialCapacity.coerceAtLeast(2))
        var size = 0
        fun add(value: Int) {
            if (size == data.size) data = data.copyOf(data.size * 2)
            data[size++] = value
        }
    }

    private class SortedIndexEntry(val key: String, val bytes: ByteArray, val postings: IntList)

    private fun buildSortedEntries(map: Map<String, IntList>): List<SortedIndexEntry> {
        val list = ArrayList<SortedIndexEntry>(map.size)
        for ((k, postings) in map) {
            if (postings.size <= 0) continue
            val bytes = k.toByteArray(Charsets.UTF_8)
            if (bytes.isNotEmpty()) list.add(SortedIndexEntry(k, bytes, postings))
        }
        list.sortWith { a, b ->
            val minLen = minOf(a.bytes.size, b.bytes.size)
            for (i in 0 until minLen) {
                val diff = (a.bytes[i].toInt() and 0xFF) - (b.bytes[i].toInt() and 0xFF)
                if (diff != 0) return@sortWith diff
            }
            a.bytes.size - b.bytes.size
        }
        return list
    }

    private fun readAndValidateHeader(channel: FileChannel, expectedSourceSize: Int): Header? {
        val fileSize = channel.size()
        if (fileSize < (HEADER_SIZE + FOOTER_SIZE).toLong() || fileSize > Int.MAX_VALUE.toLong()) return null

        val headerBytes = readFullyAt(channel, 0L, HEADER_SIZE) ?: return null
        val hb = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)
        if (hb.getInt(0) != MAGIC_CKRD || hb.getInt(4) != CKRD_VERSION || hb.getInt(60) != 0) return null
        val crc = CRC32().apply { update(headerBytes, 0, 56) }
        if (crc.value.toInt() != hb.getInt(56)) return null

        val sourceAssetSize = hb.getInt(8)
        if (expectedSourceSize > 0 && sourceAssetSize != expectedSourceSize) return null

        val recordCount = hb.getInt(12); val exactCount = hb.getInt(16); val partCount = hb.getInt(20)
        val prefix2Count = hb.getInt(24); val plainPinyinCount = hb.getInt(28); val charToPinyinCount = hb.getInt(32)
        val postingCount = hb.getInt(36); val postingPoolOff = hb.getInt(40); val asciiPoolOff = hb.getInt(44)
        val utf16PoolOff = hb.getInt(48); val totalFileSize = hb.getInt(52)

        if (recordCount < 0 || exactCount < 0 || partCount < 0 || prefix2Count < 0 ||
            plainPinyinCount < 0 || charToPinyinCount < 0 || postingCount < 0 || totalFileSize.toLong() != fileSize
        ) return null

        val recordTableOff = HEADER_SIZE.toLong()
        val exactTableOff = recordTableOff + recordCount.toLong() * RECORD_SIZE
        val partTableOff = exactTableOff + exactCount.toLong() * KEY_RECORD_SIZE
        val prefix2TableOff = partTableOff + partCount.toLong() * KEY_RECORD_SIZE
        val plainPinyinTableOff = prefix2TableOff + prefix2Count.toLong() * KEY_RECORD_SIZE
        val charToPinyinTableOff = plainPinyinTableOff + plainPinyinCount.toLong() * KEY_RECORD_SIZE
        val expPostingPoolOff = charToPinyinTableOff + charToPinyinCount.toLong() * CHAR_PINYIN_RECORD_SIZE
        val expAsciiPoolOff = expPostingPoolOff + postingCount.toLong() * 4L
        if (postingPoolOff.toLong() != expPostingPoolOff || asciiPoolOff.toLong() != expAsciiPoolOff) return null

        val asciiPoolBytes = utf16PoolOff.toLong() - asciiPoolOff.toLong()
        val utf16PoolBytes = (totalFileSize - FOOTER_SIZE).toLong() - utf16PoolOff.toLong()
        if (asciiPoolBytes < 0L || utf16PoolBytes < 0L || utf16PoolBytes % 2L != 0L) return null
        val utf16PoolChars = (utf16PoolBytes / 2L).toInt()

        val footerBytes = readFullyAt(channel, fileSize - FOOTER_SIZE, FOOTER_SIZE) ?: return null
        if (ByteBuffer.wrap(footerBytes).order(ByteOrder.LITTLE_ENDIAN).getInt(0) != MAGIC_CKRD) return null

        fun checkEdges(tableOff: Long, count: Int, stride: Int, verify: (ByteBuffer) -> Boolean): Boolean {
            if (count == 0) return true
            fun ok(off: Long): Boolean {
                val raw = readFullyAt(channel, off, stride) ?: return false
                return verify(ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN))
            }
            return ok(tableOff) && (count == 1 || ok(tableOff + (count - 1).toLong() * stride))
        }

        val recordOk = checkEdges(recordTableOff, recordCount, RECORD_SIZE) { rb ->
            val cOff = rb.getInt(0); val pOff = rb.getInt(4); val codeOff = rb.getInt(8)
            val cLen = rb.getShort(16).toInt() and 0xFFFF; val pLen = rb.getShort(18).toInt() and 0xFFFF
            val codeLen = rb.getShort(20).toInt() and 0xFFFF; val pCnt = rb.getShort(22).toInt() and 0xFFFF
            cOff >= 0 && pOff >= 0 && codeOff >= 0 && codeLen > 0 && pCnt > 0 &&
                cOff.toLong() + cLen <= utf16PoolChars && pOff.toLong() + pLen <= utf16PoolChars &&
                codeOff.toLong() + codeLen <= asciiPoolBytes
        }
        val keyVerify: (ByteBuffer) -> Boolean = { kb ->
            val kOff = kb.getInt(0); val kLen = kb.getInt(4); val pStart = kb.getInt(8); val pCnt = kb.getInt(12)
            kOff >= 0 && kLen > 0 && pStart >= 0 && pCnt > 0 &&
                kOff.toLong() + kLen <= asciiPoolBytes && pStart.toLong() + pCnt <= postingCount
        }
        val charVerify: (ByteBuffer) -> Boolean = { cb ->
            val cOff = cb.getInt(0); val pOff = cb.getInt(4)
            val cLen = cb.getShort(8).toInt() and 0xFFFF; val pLen = cb.getShort(10).toInt() and 0xFFFF
            cOff >= 0 && pOff >= 0 && cLen > 0 && pLen > 0 &&
                cOff.toLong() + cLen <= utf16PoolChars && pOff.toLong() + pLen <= utf16PoolChars
        }
        val postingOk = checkEdges(expPostingPoolOff, postingCount, 4) { pb -> pb.getInt(0) in 0 until recordCount }
        if (!recordOk || !postingOk ||
            !checkEdges(exactTableOff, exactCount, KEY_RECORD_SIZE, keyVerify) ||
            !checkEdges(partTableOff, partCount, KEY_RECORD_SIZE, keyVerify) ||
            !checkEdges(prefix2TableOff, prefix2Count, KEY_RECORD_SIZE, keyVerify) ||
            !checkEdges(plainPinyinTableOff, plainPinyinCount, KEY_RECORD_SIZE, keyVerify) ||
            !checkEdges(charToPinyinTableOff, charToPinyinCount, CHAR_PINYIN_RECORD_SIZE, charVerify)
        ) return null

        return Header(
            sourceAssetSize, recordCount, exactCount, partCount, prefix2Count, plainPinyinCount,
            charToPinyinCount, postingCount, recordTableOff.toInt(), exactTableOff.toInt(),
            partTableOff.toInt(), prefix2TableOff.toInt(), plainPinyinTableOff.toInt(),
            charToPinyinTableOff.toInt(), postingPoolOff, asciiPoolOff, utf16PoolOff,
            asciiPoolBytes.toInt(), utf16PoolChars, totalFileSize
        )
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

    private fun atomicReplace(tmpFile: File, targetFile: File) {
        val moved = runCatching {
            Files.move(tmpFile.toPath(), targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }.isSuccess || runCatching {
            Files.move(tmpFile.toPath(), targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }.isSuccess
        if (moved) return
        if (targetFile.exists() && !targetFile.delete()) {
            throw IOException("Failed to delete stale target file: ${targetFile.absolutePath}")
        }
        if (!tmpFile.renameTo(targetFile)) {
            throw IOException("Failed to rename ${tmpFile.name} to ${targetFile.name}")
        }
    }

    private fun writeIntLE(out: OutputStream, v: Int) {
        out.write(v and 0xFF); out.write((v ushr 8) and 0xFF)
        out.write((v ushr 16) and 0xFF); out.write((v ushr 24) and 0xFF)
    }

    private fun writeShortLE(out: OutputStream, v: Int) {
        out.write(v and 0xFF); out.write((v ushr 8) and 0xFF)
    }

    private fun writeUtf16LE(out: OutputStream, s: String) {
        for (i in 0 until s.length) {
            val c = s[i].code
            out.write(c and 0xFF); out.write((c ushr 8) and 0xFF)
        }
    }
}
