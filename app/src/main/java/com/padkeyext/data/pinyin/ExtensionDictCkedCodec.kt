package com.padkeyext.data.pinyin

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.CRC32

/**
 * Zero-GC read-only `mmap` binary codec (`CKED v1`) for ChisaKey's extension dictionaries
 * (full-code + initial-abbreviation indices backed by a single deduplicated UTF-16LE word pool).
 *
 * Binary Layout (all Little-Endian):
 * - Header (64 bytes):
 *   - `[0..3]`   magic `"CKED"` (`0x44454B43`)
 *   - `[4..7]`   version `1`
 *   - `[8..15]`  64-bit `fingerprintHash`
 *   - `[16..19]` `codeKeyCount`
 *   - `[20..23]` `abbrKeyCount`
 *   - `[24..27]` `codeKeyTableOff` (`64`)
 *   - `[28..31]` `codePostingTableOff`
 *   - `[32..35]` `abbrKeyTableOff`
 *   - `[36..39]` `abbrPostingTableOff`
 *   - `[40..43]` `keyPoolOff`
 *   - `[44..47]` `wordPoolOff`
 *   - `[48..51]` `totalActiveWords`
 *   - `[52..55]` `totalFileSize`
 *   - `[56..59]` CRC-32 of header bytes `[0..55]`
 *   - `[60..63]` reserved (`0`)
 * - Full-Code Key Table (`codeKeyCount * 12` bytes, sorted ascending by unsigned key bytes):
 *   `keyOff: Int`, `postingStart: Int`, `keyLen: UShort`, `postingCount: UShort`
 * - Full-Code Posting Table (`codePostingCount * 12` bytes, sorted by `weight DESC`, cap 24/bucket):
 *   `wordOff: Int` (UTF-16 char offset), `wordLen: Int` (UTF-16 char length), `weight: Int`
 * - Abbr Key Table (`abbrKeyCount * 12` bytes, sorted ascending by unsigned key bytes):
 *   `keyOff: Int`, `postingStart: Int`, `keyLen: UShort`, `postingCount: UShort`
 * - Abbr Posting Table (`abbrPostingCount * 12` bytes, sorted by `weight DESC`, cap 32/bucket):
 *   `wordOff: Int` (UTF-16 char offset), `wordLen: Int` (UTF-16 char length), `weight: Int`
 * - Key Pool (`wordPoolOff - keyPoolOff` bytes): flat ASCII/UTF-8 key byte pool.
 * - Word Pool (`(totalFileSize - 4) - wordPoolOff` bytes): deduplicated flat UTF-16LE word pool
 *   shared by both Full-Code and Abbr posting tables.
 * - Footer (4 bytes): trailing magic `"CKED"` to detect truncated writes.
 */
internal object ExtensionDictCkedCodec {

    internal const val MAGIC_CKED = 0x44454B43 // "CKED" LE
    internal const val CKED_VERSION = 1
    internal const val HEADER_SIZE = 64
    internal const val FOOTER_SIZE = 4
    internal const val KEY_RECORD_SIZE = 12
    internal const val POSTING_RECORD_SIZE = 12

    internal const val MAX_CODE_BUCKET = 24
    internal const val MAX_ABBR_BUCKET = 32
    internal const val DEFAULT_MAX_ACTIVE_WORDS = 600_000

    internal const val CACHE_FILE_PREFIX = "ext_"
    internal const val CACHE_FILE_SUFFIX = ".cked"
    private const val PACK_COUNT_META_FILE = "pack_counts.tsv"
    private const val IO_BUFFER_SIZE = 64 * 1024

    internal data class CompileResult(
        val totalActiveWords: Int,
        val codeKeyCount: Int,
        val abbrKeyCount: Int,
        val uniqueWordCount: Int,
        val perFileCounts: List<Int>,
        val fileSizeBytes: Int
    )

    internal data class Header(
        val fingerprintHash: Long,
        val codeKeyCount: Int,
        val abbrKeyCount: Int,
        val codeKeyTableOff: Int,
        val codePostingTableOff: Int,
        val abbrKeyTableOff: Int,
        val abbrPostingTableOff: Int,
        val keyPoolOff: Int,
        val wordPoolOff: Int,
        val totalActiveWords: Int,
        val totalFileSize: Int,
        val codePostingCount: Int,
        val abbrPostingCount: Int,
        val keyPoolBytes: Int,
        val wordPoolChars: Int
    )

    internal data class PackCountCacheEntry(
        val fileSize: Long,
        val lastModified: Long,
        val wordCount: Int
    )

    internal class MappedExtDict(
        private val baseBuf: ByteBuffer,
        internal val header: Header
    ) {
        val fingerprintHash: Long get() = header.fingerprintHash
        val totalActiveWords: Int get() = header.totalActiveWords
        val codeKeyCount: Int get() = header.codeKeyCount
        val abbrKeyCount: Int get() = header.abbrKeyCount

        fun lookup(cleanCode: String): List<Pair<String, Int>> {
            if (cleanCode.isEmpty() || header.codeKeyCount == 0) return emptyList()
            val buf = baseBuf.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            return binarySearchAndReadPostings(
                buf = buf,
                keyTableOff = header.codeKeyTableOff,
                keyCount = header.codeKeyCount,
                postingTableOff = header.codePostingTableOff,
                target = cleanCode
            )
        }

        fun lookupAbbr(abbr: String): List<Pair<String, Int>> {
            if (abbr.length !in 2..8 || header.abbrKeyCount == 0) return emptyList()
            val buf = baseBuf.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            return binarySearchAndReadPostings(
                buf = buf,
                keyTableOff = header.abbrKeyTableOff,
                keyCount = header.abbrKeyCount,
                postingTableOff = header.abbrPostingTableOff,
                target = abbr
            )
        }

        private fun binarySearchAndReadPostings(
            buf: ByteBuffer,
            keyTableOff: Int,
            keyCount: Int,
            postingTableOff: Int,
            target: String
        ): List<Pair<String, Int>> {
            var lo = 0
            var hi = keyCount - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val recBase = keyTableOff + mid * KEY_RECORD_SIZE
                val keyOff = buf.getInt(recBase)
                val keyLen = buf.getShort(recBase + 8).toInt() and 0xFFFF
                val cmp = compareKey(buf, keyOff, keyLen, target)
                when {
                    cmp < 0 -> lo = mid + 1
                    cmp > 0 -> hi = mid - 1
                    else -> {
                        val postingStart = buf.getInt(recBase + 4)
                        val postingCount = buf.getShort(recBase + 10).toInt() and 0xFFFF
                        if (postingCount <= 0) return emptyList()
                        val out = ArrayList<Pair<String, Int>>(postingCount)
                        var pBase = postingTableOff + postingStart * POSTING_RECORD_SIZE
                        for (i in 0 until postingCount) {
                            val wordCharOff = buf.getInt(pBase)
                            val wordCharLen = buf.getInt(pBase + 4)
                            val weight = buf.getInt(pBase + 8)
                            out.add(readWord(buf, wordCharOff, wordCharLen) to weight)
                            pBase += POSTING_RECORD_SIZE
                        }
                        return out
                    }
                }
            }
            return emptyList()
        }

        private fun compareKey(buf: ByteBuffer, keyOff: Int, keyLen: Int, target: String): Int {
            val minLen = minOf(keyLen, target.length)
            var bytePos = header.keyPoolOff + keyOff
            for (i in 0 until minLen) {
                val tc = target[i].code
                if (tc >= 0x80) {
                    return compareKeyUtf8(buf, keyOff, keyLen, target.toByteArray(Charsets.UTF_8))
                }
                val kb = buf.get(bytePos).toInt() and 0xFF
                if (kb != tc) return kb - tc
                bytePos++
            }
            return keyLen - target.length
        }

        private fun compareKeyUtf8(buf: ByteBuffer, keyOff: Int, keyLen: Int, targetBytes: ByteArray): Int {
            val minLen = minOf(keyLen, targetBytes.size)
            var bytePos = header.keyPoolOff + keyOff
            for (i in 0 until minLen) {
                val kb = buf.get(bytePos).toInt() and 0xFF
                val tb = targetBytes[i].toInt() and 0xFF
                if (kb != tb) return kb - tb
                bytePos++
            }
            return keyLen - targetBytes.size
        }

        private fun readWord(buf: ByteBuffer, wordCharOff: Int, wordCharLen: Int): String {
            val chars = CharArray(wordCharLen)
            var byteOff = header.wordPoolOff + wordCharOff * 2
            for (i in 0 until wordCharLen) {
                chars[i] = buf.getChar(byteOff)
                byteOff += 2
            }
            return String(chars)
        }
    }

    internal data class IngestedSources(
        val codeMap: Map<String, List<Pair<String, Int>>>,
        val abbrMap: Map<String, List<Pair<String, Int>>>,
        val totalWords: Int,
        val perFileCounts: List<Int>
    )

    internal fun ingestTsvSources(
        sourceFiles: List<Pair<File, Int>>,
        maxWords: Int = DEFAULT_MAX_ACTIVE_WORDS
    ): IngestedSources {
        val mergedCode = HashMap<String, MutableList<Pair<String, Int>>>(16384)
        val mergedAbbr = HashMap<String, MutableList<Pair<String, Int>>>(8192)
        val perFileCounts = ArrayList<Int>(sourceFiles.size)
        var totalWords = 0

        for ((file, defaultWeight) in sourceFiles) {
            var count = 0
            if (file.isFile && file.length() > 0L && totalWords < maxWords) {
                runCatching {
                    file.bufferedReader(Charsets.UTF_8).useLines { lines ->
                        for (line in lines) {
                            if (totalWords + count >= maxWords) break
                            val parts = line.split('\t')
                            if (parts.size < 2) continue
                            val code = parts[0]
                            val word = parts[1]
                            val weight = parts.getOrNull(2)?.toIntOrNull() ?: defaultWeight
                            val abbr = parts.getOrNull(3).orEmpty()
                            if (code.isNotEmpty() && word.isNotEmpty()) {
                                val bucket = mergedCode.getOrPut(code) { ArrayList(2) }
                                if (bucket.none { it.first == word } && bucket.size < MAX_CODE_BUCKET) {
                                    bucket.add(word to weight)
                                }
                                if (abbr.length in 2..8) {
                                    val aBucket = mergedAbbr.getOrPut(abbr) { ArrayList(4) }
                                    if (aBucket.none { it.first == word } && aBucket.size < MAX_ABBR_BUCKET) {
                                        aBucket.add(word to weight)
                                    }
                                }
                                count++
                            }
                        }
                    }
                }
            }
            totalWords += count
            perFileCounts.add(count)
        }

        mergedCode.values.forEach { if (it.size > 1) it.sortByDescending { p -> p.second } }
        mergedAbbr.values.forEach { if (it.size > 1) it.sortByDescending { p -> p.second } }
        return IngestedSources(mergedCode, mergedAbbr, totalWords, perFileCounts)
    }

    /**
     * Compiles ordered `(tsvFile, defaultWeight)` sources into a self-contained `CKED v1` file
     * via a sibling `.tmp` file, header/footer verification, `fsync`, and atomic rename.
     */
    internal fun compileToFile(
        sourceFiles: List<Pair<File, Int>>,
        fingerprint: Long,
        targetFile: File,
        maxWords: Int = DEFAULT_MAX_ACTIVE_WORDS
    ): CompileResult {
        val target = targetFile.absoluteFile
        val parentDir = target.parentFile ?: File(".")
        if (!parentDir.exists() && !parentDir.mkdirs() && !parentDir.exists()) {
            throw IOException("Failed to create CKED cache directory: ${parentDir.absolutePath}")
        }

        val ingested = ingestTsvSources(sourceFiles, maxWords)
        val totalWords = ingested.totalWords
        val perFileCounts = ingested.perFileCounts
        val codeEntries = buildSortedKeyEntries(ingested.codeMap)
        val abbrEntries = buildSortedKeyEntries(ingested.abbrMap)

        // Shared deduplicated Key Pool (flat ASCII/UTF-8 bytes)
        val keyOffsets = HashMap<String, Int>(maxOf((codeEntries.size + abbrEntries.size) * 2, 16))
        val keyPoolChunks = ArrayList<ByteArray>(codeEntries.size + abbrEntries.size)
        var keyPoolBytesLong = 0L

        fun internKey(key: String, bytes: ByteArray): Int {
            val existing = keyOffsets[key]
            if (existing != null) return existing
            val off = keyPoolBytesLong.toInt()
            keyOffsets[key] = off
            keyPoolChunks.add(bytes)
            keyPoolBytesLong += bytes.size.toLong()
            return off
        }

        // Shared deduplicated Word Pool (flat UTF-16LE chars) — full-code & abbr share single copy
        val wordOffsets = HashMap<String, Int>(maxOf(totalWords, 16))
        val wordPoolStrings = ArrayList<String>(maxOf(totalWords / 2, 16))
        var wordPoolCharsLong = 0L

        fun internWord(word: String): Int {
            val existing = wordOffsets[word]
            if (existing != null) return existing
            val off = wordPoolCharsLong.toInt()
            wordOffsets[word] = off
            wordPoolStrings.add(word)
            wordPoolCharsLong += word.length.toLong()
            return off
        }

        var codePostingCount = 0
        for (entry in codeEntries) {
            internKey(entry.key, entry.bytes)
            for (posting in entry.postings) internWord(posting.first)
            codePostingCount += entry.postings.size
        }
        var abbrPostingCount = 0
        for (entry in abbrEntries) {
            internKey(entry.key, entry.bytes)
            for (posting in entry.postings) internWord(posting.first)
            abbrPostingCount += entry.postings.size
        }

        val codeKeyCount = codeEntries.size
        val abbrKeyCount = abbrEntries.size
        val codeKeyTableOffLong = HEADER_SIZE.toLong()
        val codePostingTableOffLong = codeKeyTableOffLong + codeKeyCount.toLong() * KEY_RECORD_SIZE
        val abbrKeyTableOffLong = codePostingTableOffLong + codePostingCount.toLong() * POSTING_RECORD_SIZE
        val abbrPostingTableOffLong = abbrKeyTableOffLong + abbrKeyCount.toLong() * KEY_RECORD_SIZE
        val keyPoolOffLong = abbrPostingTableOffLong + abbrPostingCount.toLong() * POSTING_RECORD_SIZE
        val wordPoolOffLong = keyPoolOffLong + keyPoolBytesLong
        val totalFileSizeLong = wordPoolOffLong + wordPoolCharsLong * 2L + FOOTER_SIZE

        if (totalFileSizeLong > Int.MAX_VALUE.toLong() || wordPoolCharsLong > Int.MAX_VALUE.toLong()) {
            throw IOException("CKED output exceeds 2 GiB limit: $totalFileSizeLong")
        }

        val headerBytes = ByteArray(HEADER_SIZE)
        val hb = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)
        hb.putInt(0, MAGIC_CKED)
        hb.putInt(4, CKED_VERSION)
        hb.putLong(8, fingerprint)
        hb.putInt(16, codeKeyCount)
        hb.putInt(20, abbrKeyCount)
        hb.putInt(24, codeKeyTableOffLong.toInt())
        hb.putInt(28, codePostingTableOffLong.toInt())
        hb.putInt(32, abbrKeyTableOffLong.toInt())
        hb.putInt(36, abbrPostingTableOffLong.toInt())
        hb.putInt(40, keyPoolOffLong.toInt())
        hb.putInt(44, wordPoolOffLong.toInt())
        hb.putInt(48, totalWords)
        hb.putInt(52, totalFileSizeLong.toInt())
        val crc = CRC32()
        crc.update(headerBytes, 0, 56)
        hb.putInt(56, crc.value.toInt())
        hb.putInt(60, 0)

        val nonce = "${System.nanoTime()}_${Thread.currentThread().id}"
        val tmpFile = File(parentDir, "${target.name}.$nonce.tmp")

        try {
            FileOutputStream(tmpFile).use { rawFos ->
                val bos = BufferedOutputStream(rawFos, IO_BUFFER_SIZE)
                bos.write(headerBytes)

                // Full-Code Key Table
                var postingCursor = 0
                for (entry in codeEntries) {
                    writeIntLE(bos, keyOffsets.getValue(entry.key))
                    writeIntLE(bos, postingCursor)
                    writeShortLE(bos, entry.bytes.size)
                    writeShortLE(bos, entry.postings.size)
                    postingCursor += entry.postings.size
                }

                // Full-Code Posting Table
                for (entry in codeEntries) {
                    for ((word, weight) in entry.postings) {
                        writeIntLE(bos, wordOffsets.getValue(word))
                        writeIntLE(bos, word.length)
                        writeIntLE(bos, weight)
                    }
                }

                // Abbr Key Table
                var abbrPostingCursor = 0
                for (entry in abbrEntries) {
                    writeIntLE(bos, keyOffsets.getValue(entry.key))
                    writeIntLE(bos, abbrPostingCursor)
                    writeShortLE(bos, entry.bytes.size)
                    writeShortLE(bos, entry.postings.size)
                    abbrPostingCursor += entry.postings.size
                }

                // Abbr Posting Table
                for (entry in abbrEntries) {
                    for ((word, weight) in entry.postings) {
                        writeIntLE(bos, wordOffsets.getValue(word))
                        writeIntLE(bos, word.length)
                        writeIntLE(bos, weight)
                    }
                }

                // Key Pool
                for (chunk in keyPoolChunks) {
                    bos.write(chunk)
                }

                // Shared Deduplicated Word Pool (UTF-16LE)
                for (word in wordPoolStrings) {
                    writeUtf16LE(bos, word)
                }

                // Footer magic
                writeIntLE(bos, MAGIC_CKED)
                bos.flush()
                rawFos.fd.sync()
            }

            val valid = FileInputStream(tmpFile).use { fis ->
                readAndValidateHeader(fis.channel, expectedFingerprint = fingerprint) != null
            }
            if (!valid) {
                throw IOException("Assembled CKED temp file failed header/footer verification")
            }

            atomicReplace(tmpFile, target)
            return CompileResult(
                totalActiveWords = totalWords,
                codeKeyCount = codeKeyCount,
                abbrKeyCount = abbrKeyCount,
                uniqueWordCount = wordPoolStrings.size,
                perFileCounts = perFileCounts,
                fileSizeBytes = totalFileSizeLong.toInt()
            )
        } finally {
            if (tmpFile.exists()) tmpFile.delete()
        }
    }

    /**
     * Validates header magic, version, CRC-32, section bounds, footer magic, and optional
     * fingerprint, then maps the file read-only via `FileChannel.map`. Returns `null` on any
     * corruption, truncation, or mismatch (never throws).
     */
    internal fun openMapped(file: File, expectedFingerprint: Long? = null): MappedExtDict? {
        if (!file.isFile) return null
        return try {
            FileInputStream(file).use { fis ->
                val channel = fis.channel
                val header = readAndValidateHeader(channel, expectedFingerprint) ?: return null
                val mapped = channel.map(FileChannel.MapMode.READ_ONLY, 0L, header.totalFileSize.toLong())
                MappedExtDict(
                    baseBuf = mapped.duplicate().order(ByteOrder.LITTLE_ENDIAN),
                    header = header
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    internal fun computeFingerprint(
        enabledPackIds: Set<String>,
        activeSources: List<Pair<File, Int>>
    ): Long {
        val md = MessageDigest.getInstance("SHA-256")
        md.update("CKED_v$CKED_VERSION|$MAX_CODE_BUCKET|$MAX_ABBR_BUCKET|$DEFAULT_MAX_ACTIVE_WORDS\n".toByteArray(Charsets.UTF_8))
        for (id in enabledPackIds.sorted()) {
            md.update("P:$id\n".toByteArray(Charsets.UTF_8))
        }
        for ((file, defaultWeight) in activeSources) {
            md.update("F:${file.name}|${file.length()}|${file.lastModified()}|$defaultWeight\n".toByteArray(Charsets.UTF_8))
        }
        val digest = md.digest()
        return ByteBuffer.wrap(digest, 0, 8).order(ByteOrder.LITTLE_ENDIAN).long
    }

    internal fun formatFingerprintHex(fingerprint: Long): String =
        "%016x".format(Locale.ROOT, fingerprint)

    internal fun findMatchingCacheFiles(cacheDir: File, fingerprint: Long): List<File> {
        if (!cacheDir.isDirectory) return emptyList()
        val prefix = "$CACHE_FILE_PREFIX${formatFingerprintHex(fingerprint)}_"
        return cacheDir.listFiles { f ->
            f.isFile && f.name.startsWith(prefix) && f.name.endsWith(CACHE_FILE_SUFFIX)
        }?.sortedByDescending { it.lastModified() } ?: emptyList()
    }

    internal fun allocateVersionedCacheFile(cacheDir: File, fingerprint: Long): File {
        if (!cacheDir.exists()) cacheDir.mkdirs()
        val hex = formatFingerprintHex(fingerprint)
        var ts = System.currentTimeMillis()
        while (true) {
            val cand = File(cacheDir, "$CACHE_FILE_PREFIX${hex}_$ts$CACHE_FILE_SUFFIX")
            if (!cand.exists()) return cand
            ts++
        }
    }

    /**
     * Safely removes stale `.cked` / `.tmp` cache files in [cacheDir], strictly skipping
     * [activeFileName] so an actively `mmap`-ed file is never overwritten, truncated, or unlinked.
     */
    internal fun cleanupStaleCacheFiles(cacheDir: File, activeFileName: String?) {
        if (!cacheDir.isDirectory) return
        val files = cacheDir.listFiles() ?: return
        for (f in files) {
            if (!f.isFile) continue
            val name = f.name
            if (name == activeFileName) continue
            if (name.startsWith(CACHE_FILE_PREFIX) &&
                (name.endsWith(CACHE_FILE_SUFFIX) || name.endsWith(".tmp"))
            ) {
                runCatching { f.delete() }
            }
        }
    }

    internal fun loadPackCountCache(cacheDir: File): MutableMap<String, PackCountCacheEntry> {
        val out = LinkedHashMap<String, PackCountCacheEntry>()
        val metaFile = File(cacheDir, PACK_COUNT_META_FILE)
        if (!metaFile.isFile) return out
        runCatching {
            metaFile.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    val parts = line.split('\t')
                    if (parts.size < 4) continue
                    val name = parts[0]
                    val size = parts[1].toLongOrNull() ?: continue
                    val mtime = parts[2].toLongOrNull() ?: continue
                    val count = parts[3].toIntOrNull() ?: continue
                    if (name.isNotEmpty() && count >= 0) {
                        out[name] = PackCountCacheEntry(size, mtime, count)
                    }
                }
            }
        }
        return out
    }

    internal fun savePackCountCache(cacheDir: File, entries: Map<String, PackCountCacheEntry>) {
        runCatching {
            if (!cacheDir.exists()) cacheDir.mkdirs()
            val target = File(cacheDir, PACK_COUNT_META_FILE)
            val tmp = File(cacheDir, "$PACK_COUNT_META_FILE.${System.nanoTime()}.tmp")
            try {
                tmp.bufferedWriter(Charsets.UTF_8).use { bw ->
                    for ((name, entry) in entries) {
                        bw.write(name)
                        bw.write('\t'.code)
                        bw.write(entry.fileSize.toString())
                        bw.write('\t'.code)
                        bw.write(entry.lastModified.toString())
                        bw.write('\t'.code)
                        bw.write(entry.wordCount.toString())
                        bw.newLine()
                    }
                }
                atomicReplace(tmp, target)
            } finally {
                if (tmp.exists()) tmp.delete()
            }
        }
    }

    internal fun resolvePackWordCount(
        file: File,
        compiledCount: Int?,
        countCache: MutableMap<String, PackCountCacheEntry>,
        onDirty: () -> Unit
    ): Int {
        val size = file.length()
        val mtime = file.lastModified()
        val cached = countCache[file.name]
        if (compiledCount != null) {
            if (cached == null || cached.fileSize != size || cached.lastModified != mtime || cached.wordCount != compiledCount) {
                countCache[file.name] = PackCountCacheEntry(size, mtime, compiledCount)
                onDirty()
            }
            return compiledCount
        }
        if (cached != null && cached.fileSize == size && cached.lastModified == mtime) return cached.wordCount
        val counted = countLinesZeroGc(file)
        countCache[file.name] = PackCountCacheEntry(size, mtime, counted)
        onDirty()
        return counted
    }

    internal fun countLinesZeroGc(file: File): Int = runCatching {
        if (!file.isFile || file.length() <= 0L) return@runCatching 0
        val buf = ByteArray(16 * 1024)
        var lines = 0
        var lastByte = -1
        FileInputStream(file).use { fis ->
            while (true) {
                val read = fis.read(buf)
                if (read <= 0) break
                for (i in 0 until read) {
                    if (buf[i] == '\n'.code.toByte()) lines++
                }
                lastByte = buf[read - 1].toInt() and 0xFF
            }
        }
        if (lastByte != -1 && lastByte != '\n'.code) lines++
        lines
    }.getOrDefault(0)

    private data class SortedKeyEntry(
        val key: String,
        val bytes: ByteArray,
        val postings: List<Pair<String, Int>>
    )

    private fun buildSortedKeyEntries(
        map: Map<String, List<Pair<String, Int>>>
    ): List<SortedKeyEntry> {
        val list = ArrayList<SortedKeyEntry>(map.size)
        for ((k, postings) in map) {
            if (postings.isEmpty() || postings.size > 0xFFFF) continue
            val bytes = k.toByteArray(Charsets.UTF_8)
            if (bytes.isEmpty() || bytes.size > 0xFFFF) continue
            list.add(SortedKeyEntry(k, bytes, postings))
        }
        list.sortWith { a, b -> compareUnsignedBytes(a.bytes, b.bytes) }
        return list
    }

    private fun compareUnsignedBytes(a: ByteArray, b: ByteArray): Int {
        val minLen = minOf(a.size, b.size)
        for (i in 0 until minLen) {
            val av = a[i].toInt() and 0xFF
            val bv = b[i].toInt() and 0xFF
            if (av != bv) return av - bv
        }
        return a.size - b.size
    }

    private fun readAndValidateHeader(
        channel: FileChannel,
        expectedFingerprint: Long?
    ): Header? {
        val fileSize = channel.size()
        if (fileSize < (HEADER_SIZE + FOOTER_SIZE).toLong() || fileSize > Int.MAX_VALUE.toLong()) {
            return null
        }

        val headerBytes = readFullyAt(channel, 0L, HEADER_SIZE) ?: return null
        val hb = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)
        if (hb.getInt(0) != MAGIC_CKED || hb.getInt(4) != CKED_VERSION) return null

        val crc = CRC32()
        crc.update(headerBytes, 0, 56)
        if (crc.value.toInt() != hb.getInt(56)) return null
        if (hb.getInt(60) != 0) return null

        val fingerprintHash = hb.getLong(8)
        if (expectedFingerprint != null && fingerprintHash != expectedFingerprint) return null

        val codeKeyCount = hb.getInt(16)
        val abbrKeyCount = hb.getInt(20)
        val codeKeyTableOff = hb.getInt(24)
        val codePostingTableOff = hb.getInt(28)
        val abbrKeyTableOff = hb.getInt(32)
        val abbrPostingTableOff = hb.getInt(36)
        val keyPoolOff = hb.getInt(40)
        val wordPoolOff = hb.getInt(44)
        val totalActiveWords = hb.getInt(48)
        val totalFileSize = hb.getInt(52)

        if (codeKeyCount < 0 || abbrKeyCount < 0 || totalActiveWords < 0) return null
        if (totalFileSize.toLong() != fileSize) return null
        if (codeKeyTableOff != HEADER_SIZE) return null

        val expCodePostingOff = HEADER_SIZE.toLong() + codeKeyCount.toLong() * KEY_RECORD_SIZE
        if (codePostingTableOff.toLong() != expCodePostingOff) return null

        val codePostingBytes = abbrKeyTableOff.toLong() - codePostingTableOff.toLong()
        if (codePostingBytes < 0L || codePostingBytes % POSTING_RECORD_SIZE != 0L) return null
        val codePostingCount = (codePostingBytes / POSTING_RECORD_SIZE).toInt()

        val expAbbrPostingOff = abbrKeyTableOff.toLong() + abbrKeyCount.toLong() * KEY_RECORD_SIZE
        if (abbrPostingTableOff.toLong() != expAbbrPostingOff) return null

        val abbrPostingBytes = keyPoolOff.toLong() - abbrPostingTableOff.toLong()
        if (abbrPostingBytes < 0L || abbrPostingBytes % POSTING_RECORD_SIZE != 0L) return null
        val abbrPostingCount = (abbrPostingBytes / POSTING_RECORD_SIZE).toInt()

        val keyPoolBytesLong = wordPoolOff.toLong() - keyPoolOff.toLong()
        if (keyPoolBytesLong < 0L) return null
        val keyPoolBytes = keyPoolBytesLong.toInt()

        val wordPoolBytesLong = (totalFileSize - FOOTER_SIZE).toLong() - wordPoolOff.toLong()
        if (wordPoolBytesLong < 0L || wordPoolBytesLong % 2L != 0L) return null
        val wordPoolChars = (wordPoolBytesLong / 2L).toInt()

        val footerBytes = readFullyAt(channel, fileSize - FOOTER_SIZE, FOOTER_SIZE) ?: return null
        if (ByteBuffer.wrap(footerBytes).order(ByteOrder.LITTLE_ENDIAN).getInt(0) != MAGIC_CKED) {
            return null
        }

        if (!validateKeyTableEdges(channel, codeKeyTableOff, codeKeyCount, keyPoolBytes, codePostingCount)) {
            return null
        }
        if (!validateKeyTableEdges(channel, abbrKeyTableOff, abbrKeyCount, keyPoolBytes, abbrPostingCount)) {
            return null
        }
        if (!validatePostingTableEdges(channel, codePostingTableOff, codePostingCount, wordPoolChars)) {
            return null
        }
        if (!validatePostingTableEdges(channel, abbrPostingTableOff, abbrPostingCount, wordPoolChars)) {
            return null
        }

        return Header(
            fingerprintHash = fingerprintHash,
            codeKeyCount = codeKeyCount,
            abbrKeyCount = abbrKeyCount,
            codeKeyTableOff = codeKeyTableOff,
            codePostingTableOff = codePostingTableOff,
            abbrKeyTableOff = abbrKeyTableOff,
            abbrPostingTableOff = abbrPostingTableOff,
            keyPoolOff = keyPoolOff,
            wordPoolOff = wordPoolOff,
            totalActiveWords = totalActiveWords,
            totalFileSize = totalFileSize,
            codePostingCount = codePostingCount,
            abbrPostingCount = abbrPostingCount,
            keyPoolBytes = keyPoolBytes,
            wordPoolChars = wordPoolChars
        )
    }

    private fun validateKeyTableEdges(
        channel: FileChannel,
        tableOff: Int,
        keyCount: Int,
        keyPoolBytes: Int,
        totalPostings: Int
    ): Boolean {
        if (keyCount == 0) return true
        if (!validateKeyRecordAt(channel, tableOff.toLong(), keyPoolBytes, totalPostings)) return false
        if (keyCount > 1) {
            val lastOff = tableOff.toLong() + (keyCount - 1).toLong() * KEY_RECORD_SIZE
            if (!validateKeyRecordAt(channel, lastOff, keyPoolBytes, totalPostings)) return false
        }
        return true
    }

    private fun validateKeyRecordAt(
        channel: FileChannel,
        offset: Long,
        keyPoolBytes: Int,
        totalPostings: Int
    ): Boolean {
        val bytes = readFullyAt(channel, offset, KEY_RECORD_SIZE) ?: return false
        val rb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val keyOff = rb.getInt(0)
        val postingStart = rb.getInt(4)
        val keyLen = rb.getShort(8).toInt() and 0xFFFF
        val postingCount = rb.getShort(10).toInt() and 0xFFFF
        if (keyOff < 0 || postingStart < 0 || keyLen <= 0 || postingCount <= 0) return false
        if (keyOff.toLong() + keyLen.toLong() > keyPoolBytes.toLong()) return false
        if (postingStart.toLong() + postingCount.toLong() > totalPostings.toLong()) return false
        return true
    }

    private fun validatePostingTableEdges(
        channel: FileChannel,
        tableOff: Int,
        postingCount: Int,
        wordPoolChars: Int
    ): Boolean {
        if (postingCount == 0) return true
        if (!validatePostingRecordAt(channel, tableOff.toLong(), wordPoolChars)) return false
        if (postingCount > 1) {
            val lastOff = tableOff.toLong() + (postingCount - 1).toLong() * POSTING_RECORD_SIZE
            if (!validatePostingRecordAt(channel, lastOff, wordPoolChars)) return false
        }
        return true
    }

    private fun validatePostingRecordAt(
        channel: FileChannel,
        offset: Long,
        wordPoolChars: Int
    ): Boolean {
        val bytes = readFullyAt(channel, offset, POSTING_RECORD_SIZE) ?: return false
        val pb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val wordOff = pb.getInt(0)
        val wordLen = pb.getInt(4)
        if (wordOff < 0 || wordLen <= 0) return false
        if (wordOff.toLong() + wordLen.toLong() > wordPoolChars.toLong()) return false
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

    private fun writeUtf16LE(out: OutputStream, s: String) {
        for (i in 0 until s.length) {
            val c = s[i].code
            out.write(c and 0xFF)
            out.write((c ushr 8) and 0xFF)
        }
    }
}
