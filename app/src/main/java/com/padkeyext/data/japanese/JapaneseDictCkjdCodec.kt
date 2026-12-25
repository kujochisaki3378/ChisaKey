package com.padkeyext.data.japanese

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
import java.util.zip.CRC32
import java.util.zip.GZIPInputStream

/**
 * Compact read-only binary codec (`CKJD v1`) for ChisaKey's 280K Japanese dictionary.
 *
 * Layout (all Little-Endian):
 * - Header (64 bytes): magic `"CKJD"`, version `1`, `readingCount`, `entryCount`,
 *   table/pool byte offsets, UTF-16 char counts, exact `totalFileSize`, `sourceAssetSize`,
 *   and CRC-32 of bytes `[0..47]`.
 * - Reading Table (`readingCount * 12` bytes, sorted strictly ascending in UTF-16 order):
 *   `readingCharOff: Int`, `entryStart: Int`, `readingCharLen: UShort`, `entryCount: UShort`.
 * - Entry Table (`entryCount * 16` bytes, sorted by `(cost, surface)` per reading):
 *   `surfaceCharOff: Int`, `surfaceCharLen: Int`, `cost: Int`, `lid: Short`, `rid: Short`.
 * - Reading Pool (`readingPoolChars * 2` bytes, flat UTF-16LE).
 * - Surface Pool (`surfacePoolChars * 2` bytes, flat UTF-16LE).
 * - Footer (4 bytes): trailing magic `"CKJD"` to detect truncated writes.
 */
internal object JapaneseDictCkjdCodec {

    internal const val MAGIC_CKJD = 0x444A4B43 // "CKJD" LE
    internal const val CKJD_VERSION = 1
    internal const val HEADER_SIZE = 64
    internal const val FOOTER_SIZE = 4
    private const val READING_RECORD_SIZE = 12
    private const val ENTRY_RECORD_SIZE = 16
    private const val IO_BUFFER_SIZE = 64 * 1024

    internal val entryComparator = Comparator<JapaneseEntry> { a, b ->
        val cc = a.cost.compareTo(b.cost)
        if (cc != 0) cc else a.surface.compareTo(b.surface)
    }

    internal data class Header(
        val readingCount: Int,
        val entryCount: Int,
        val readingTableOff: Int,
        val entryTableOff: Int,
        val readingPoolOff: Int,
        val surfacePoolOff: Int,
        val readingPoolChars: Int,
        val surfacePoolChars: Int,
        val totalFileSize: Int,
        val sourceAssetSize: Int
    )

    internal class MappedDict(
        private val buf: ByteBuffer,
        private val header: Header
    ) {
        val entryCount: Int get() = header.entryCount

        private fun readingCharOff(idx: Int): Int =
            buf.getInt(header.readingTableOff + idx * READING_RECORD_SIZE)

        private fun readingEntryStart(idx: Int): Int =
            buf.getInt(header.readingTableOff + idx * READING_RECORD_SIZE + 4)

        private fun readingCharLen(idx: Int): Int =
            buf.getShort(header.readingTableOff + idx * READING_RECORD_SIZE + 8).toInt() and 0xFFFF

        private fun readingEntryCount(idx: Int): Int =
            buf.getShort(header.readingTableOff + idx * READING_RECORD_SIZE + 10).toInt() and 0xFFFF

        private fun compareReading(idx: Int, target: String): Int {
            val rOff = readingCharOff(idx)
            val rLen = readingCharLen(idx)
            val minLen = minOf(rLen, target.length)
            var byteOff = header.readingPoolOff + rOff * 2
            for (i in 0 until minLen) {
                val c = buf.getChar(byteOff)
                val t = target[i]
                if (c != t) return c.code - t.code
                byteOff += 2
            }
            return rLen - target.length
        }

        private fun startsWithReading(idx: Int, prefix: String): Boolean {
            val rLen = readingCharLen(idx)
            if (rLen < prefix.length) return false
            var byteOff = header.readingPoolOff + readingCharOff(idx) * 2
            for (i in 0 until prefix.length) {
                if (buf.getChar(byteOff) != prefix[i]) return false
                byteOff += 2
            }
            return true
        }

        private fun readSurface(sCharOff: Int, sCharLen: Int): String {
            val chars = CharArray(sCharLen)
            var byteOff = header.surfacePoolOff + sCharOff * 2
            for (i in 0 until sCharLen) {
                chars[i] = buf.getChar(byteOff)
                byteOff += 2
            }
            return String(chars)
        }

        private fun readEntry(entryIdx: Int): JapaneseEntry {
            val base = header.entryTableOff + entryIdx * ENTRY_RECORD_SIZE
            return JapaneseEntry(
                surface = readSurface(buf.getInt(base), buf.getInt(base + 4)),
                cost = buf.getInt(base + 8),
                lid = buf.getShort(base + 12),
                rid = buf.getShort(base + 14)
            )
        }

        private fun lowerBound(target: String): Int {
            var lo = 0
            var hi = header.readingCount
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (compareReading(mid, target) < 0) lo = mid + 1 else hi = mid
            }
            return lo
        }

        fun lookupExact(reading: String): List<JapaneseEntry> {
            if (header.readingCount == 0) return emptyList()
            var lo = 0
            var hi = header.readingCount - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val cmp = compareReading(mid, reading)
                when {
                    cmp < 0 -> lo = mid + 1
                    cmp > 0 -> hi = mid - 1
                    else -> {
                        val eStart = readingEntryStart(mid)
                        val eCount = readingEntryCount(mid)
                        if (eCount <= 0) return emptyList()
                        val out = ArrayList<JapaneseEntry>(eCount)
                        for (i in 0 until eCount) out.add(readEntry(eStart + i))
                        return out
                    }
                }
            }
            return emptyList()
        }

        fun lookupPrefix(prefix: String, limit: Int): List<JapaneseEntry> {
            if (header.readingCount == 0 || limit <= 0) return emptyList()
            val start = lowerBound(prefix)
            if (start >= header.readingCount || !startsWithReading(start, prefix)) return emptyList()

            val collected = ArrayList<JapaneseEntry>(limit * 2)
            val maxReadings = minOf(header.readingCount, start + 64)
            for (i in start until maxReadings) {
                if (!startsWithReading(i, prefix)) break
                val eStart = readingEntryStart(i)
                val eCount = readingEntryCount(i)
                for (j in 0 until eCount) {
                    collected.add(readEntry(eStart + j))
                    if (collected.size >= limit * 4) break
                }
                if (collected.size >= limit * 4) break
            }
            collected.sortWith(entryComparator)
            return if (collected.size > limit) collected.subList(0, limit) else collected
        }
    }

    internal fun parseDictLine(line: String): Pair<String, JapaneseEntry>? {
        val cols = line.split('\t')
        if (cols.size < 3) return null
        val reading = cols[0].trim()
        val surface = cols[1].trim()
        if (reading.isEmpty() || surface.isEmpty()) return null
        val cost = cols[2].trim().toIntOrNull() ?: 5000
        val lid = cols.getOrNull(3)?.trim()?.toShortOrNull() ?: 0
        val rid = cols.getOrNull(4)?.trim()?.toShortOrNull() ?: 0
        return reading to JapaneseEntry(surface, cost, lid, rid)
    }

    /**
     * Stream-compiles a gzip TSV dictionary into `outputFile` via sibling temp files,
     * header/footer verification, and atomic rename.
     */
    internal fun buildCkjdFile(
        rawGzipStream: InputStream,
        outputFile: File,
        sourceAssetSize: Int = 0
    ): Int {
        val target = outputFile.absoluteFile
        val parentDir = target.parentFile ?: File(".")
        if (!parentDir.exists() && !parentDir.mkdirs() && !parentDir.exists()) {
            throw IOException("Failed to create cache directory: ${parentDir.absolutePath}")
        }

        val nonce = "${System.nanoTime()}_${Thread.currentThread().id}"
        val readingTblTmp = File(parentDir, "${target.name}.$nonce.rtbl")
        val entryTblTmp = File(parentDir, "${target.name}.$nonce.etbl")
        val readingPoolTmp = File(parentDir, "${target.name}.$nonce.rpool")
        val surfacePoolTmp = File(parentDir, "${target.name}.$nonce.spool")
        val assembledTmp = File(parentDir, "${target.name}.$nonce.tmp")

        try {
            var readingCount = 0
            var entryCount = 0
            var readingPoolChars = 0
            var surfacePoolChars = 0

            var rTblOut = BufferedOutputStream(FileOutputStream(readingTblTmp), IO_BUFFER_SIZE)
            var eTblOut = BufferedOutputStream(FileOutputStream(entryTblTmp), IO_BUFFER_SIZE)
            var rPoolOut = BufferedOutputStream(FileOutputStream(readingPoolTmp), IO_BUFFER_SIZE)
            var sPoolOut = BufferedOutputStream(FileOutputStream(surfacePoolTmp), IO_BUFFER_SIZE)

            fun closeSectionOutputs() {
                runCatching { rTblOut.close() }
                runCatching { eTblOut.close() }
                runCatching { rPoolOut.close() }
                runCatching { sPoolOut.close() }
            }

            fun flushBucket(reading: String, bucket: MutableList<JapaneseEntry>) {
                if (bucket.isEmpty()) return
                if (bucket.size > 1) bucket.sortWith(entryComparator)
                require(reading.length <= 0xFFFF) { "Reading exceeds 65535 UTF-16 chars: ${reading.length}" }
                require(bucket.size <= 0xFFFF) { "Bucket exceeds 65535 entries: ${bucket.size}" }

                writeIntLE(rTblOut, readingPoolChars)
                writeIntLE(rTblOut, entryCount)
                writeShortLE(rTblOut, reading.length)
                writeShortLE(rTblOut, bucket.size)

                writeUtf16LE(rPoolOut, reading)
                readingPoolChars += reading.length

                for (e in bucket) {
                    writeIntLE(eTblOut, surfacePoolChars)
                    writeIntLE(eTblOut, e.surface.length)
                    writeIntLE(eTblOut, e.cost)
                    writeShortLE(eTblOut, e.lid.toInt())
                    writeShortLE(eTblOut, e.rid.toInt())

                    writeUtf16LE(sPoolOut, e.surface)
                    surfacePoolChars += e.surface.length
                    entryCount++
                }
                readingCount++
            }

            var isOutOfOrder = false
            var fallbackMap: HashMap<String, MutableList<JapaneseEntry>>? = null
            var currentReading: String? = null
            val currentBucket = ArrayList<JapaneseEntry>(16)

            try {
                GZIPInputStream(rawGzipStream).use { gz ->
                    BufferedReader(InputStreamReader(gz, Charsets.UTF_8)).use { reader ->
                        var line = reader.readLine()
                        while (line != null) {
                            val parsed = parseDictLine(line)
                            if (parsed != null) {
                                val reading = parsed.first
                                val entry = parsed.second
                                if (!isOutOfOrder) {
                                    val cur = currentReading
                                    when {
                                        cur == null -> {
                                            currentReading = reading
                                            currentBucket.add(entry)
                                        }
                                        reading == cur -> currentBucket.add(entry)
                                        reading > cur -> {
                                            flushBucket(cur, currentBucket)
                                            currentBucket.clear()
                                            currentReading = reading
                                            currentBucket.add(entry)
                                        }
                                        else -> {
                                            rTblOut.flush()
                                            eTblOut.flush()
                                            rPoolOut.flush()
                                            sPoolOut.flush()
                                            val hydrated = hydrateFlushedSections(
                                                readingCount = readingCount,
                                                readingTblFile = readingTblTmp,
                                                entryTblFile = entryTblTmp,
                                                readingPoolFile = readingPoolTmp,
                                                surfacePoolFile = surfacePoolTmp
                                            )
                                            hydrated.getOrPut(cur) { ArrayList(currentBucket.size) }
                                                .addAll(currentBucket)
                                            currentBucket.clear()
                                            currentReading = null
                                            hydrated.getOrPut(reading) { ArrayList(3) }.add(entry)
                                            fallbackMap = hydrated
                                            isOutOfOrder = true
                                        }
                                    }
                                } else {
                                    fallbackMap!!.getOrPut(reading) { ArrayList(3) }.add(entry)
                                }
                            }
                            line = reader.readLine()
                        }
                    }
                }

                if (!isOutOfOrder) {
                    val tailReading = currentReading
                    if (tailReading != null && currentBucket.isNotEmpty()) {
                        flushBucket(tailReading, currentBucket)
                        currentBucket.clear()
                    }
                    closeSectionOutputs()
                } else {
                    closeSectionOutputs()
                    readingCount = 0
                    entryCount = 0
                    readingPoolChars = 0
                    surfacePoolChars = 0

                    rTblOut = BufferedOutputStream(FileOutputStream(readingTblTmp), IO_BUFFER_SIZE)
                    eTblOut = BufferedOutputStream(FileOutputStream(entryTblTmp), IO_BUFFER_SIZE)
                    rPoolOut = BufferedOutputStream(FileOutputStream(readingPoolTmp), IO_BUFFER_SIZE)
                    sPoolOut = BufferedOutputStream(FileOutputStream(surfacePoolTmp), IO_BUFFER_SIZE)

                    val map = fallbackMap!!
                    val sortedKeys = map.keys.toTypedArray()
                    sortedKeys.sort()
                    for (k in sortedKeys) {
                        val list = map[k] ?: continue
                        flushBucket(k, list)
                    }
                    closeSectionOutputs()
                }
            } finally {
                closeSectionOutputs()
            }

            val readingTableOffLong = HEADER_SIZE.toLong()
            val entryTableOffLong = readingTableOffLong + readingCount.toLong() * READING_RECORD_SIZE
            val readingPoolOffLong = entryTableOffLong + entryCount.toLong() * ENTRY_RECORD_SIZE
            val surfacePoolOffLong = readingPoolOffLong + readingPoolChars.toLong() * 2L
            val totalFileSizeLong = surfacePoolOffLong + surfacePoolChars.toLong() * 2L + FOOTER_SIZE
            if (totalFileSizeLong > Int.MAX_VALUE.toLong()) {
                throw IOException("CKJD output exceeds 2 GiB limit: $totalFileSizeLong")
            }

            val headerBytes = ByteArray(HEADER_SIZE)
            val hb = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)
            hb.putInt(0, MAGIC_CKJD)
            hb.putInt(4, CKJD_VERSION)
            hb.putInt(8, readingCount)
            hb.putInt(12, entryCount)
            hb.putInt(16, readingTableOffLong.toInt())
            hb.putInt(20, entryTableOffLong.toInt())
            hb.putInt(24, readingPoolOffLong.toInt())
            hb.putInt(28, surfacePoolOffLong.toInt())
            hb.putInt(32, readingPoolChars)
            hb.putInt(36, surfacePoolChars)
            hb.putInt(40, totalFileSizeLong.toInt())
            hb.putInt(44, sourceAssetSize)
            val crc = CRC32()
            crc.update(headerBytes, 0, 48)
            hb.putInt(48, crc.value.toInt())

            val copyBuf = ByteArray(IO_BUFFER_SIZE)
            FileOutputStream(assembledTmp).use { rawFos ->
                val bos = BufferedOutputStream(rawFos, IO_BUFFER_SIZE)
                bos.write(headerBytes)
                copyFileToStream(readingTblTmp, bos, copyBuf)
                copyFileToStream(entryTblTmp, bos, copyBuf)
                copyFileToStream(readingPoolTmp, bos, copyBuf)
                copyFileToStream(surfacePoolTmp, bos, copyBuf)
                writeIntLE(bos, MAGIC_CKJD)
                bos.flush()
                rawFos.fd.sync()
            }

            val valid = FileInputStream(assembledTmp).use { fis ->
                readAndValidateHeader(fis.channel, expectedSourceAssetSize = sourceAssetSize) != null
            }
            if (!valid) {
                throw IOException("Assembled CKJD temp file failed header/footer verification")
            }

            atomicReplace(assembledTmp, target)
            return entryCount
        } finally {
            readingTblTmp.delete()
            entryTblTmp.delete()
            readingPoolTmp.delete()
            surfacePoolTmp.delete()
            if (assembledTmp.exists()) assembledTmp.delete()
        }
    }

    internal fun tryMapCkjdFile(file: File, expectedSourceAssetSize: Int = 0): MappedDict? {
        if (!file.isFile) return null
        return try {
            FileInputStream(file).use { fis ->
                val channel = fis.channel
                val header = readAndValidateHeader(channel, expectedSourceAssetSize) ?: return null
                val mapped = channel.map(FileChannel.MapMode.READ_ONLY, 0L, header.totalFileSize.toLong())
                MappedDict(
                    buf = mapped.duplicate().order(ByteOrder.LITTLE_ENDIAN),
                    header = header
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readAndValidateHeader(
        channel: FileChannel,
        expectedSourceAssetSize: Int
    ): Header? {
        val fileSize = channel.size()
        if (fileSize < (HEADER_SIZE + FOOTER_SIZE).toLong() || fileSize > Int.MAX_VALUE.toLong()) {
            return null
        }

        val headerBytes = readFullyAt(channel, 0L, HEADER_SIZE) ?: return null
        val hb = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)
        if (hb.getInt(0) != MAGIC_CKJD || hb.getInt(4) != CKJD_VERSION) return null

        val crc = CRC32()
        crc.update(headerBytes, 0, 48)
        if (crc.value.toInt() != hb.getInt(48)) return null

        val readingCount = hb.getInt(8)
        val entryCount = hb.getInt(12)
        val readingTableOff = hb.getInt(16)
        val entryTableOff = hb.getInt(20)
        val readingPoolOff = hb.getInt(24)
        val surfacePoolOff = hb.getInt(28)
        val readingPoolChars = hb.getInt(32)
        val surfacePoolChars = hb.getInt(36)
        val totalFileSize = hb.getInt(40)
        val sourceAssetSize = hb.getInt(44)

        if (readingCount < 0 || entryCount < 0 || readingPoolChars < 0 || surfacePoolChars < 0) {
            return null
        }
        if (readingTableOff != HEADER_SIZE) return null

        val expEntryTableOff = HEADER_SIZE.toLong() + readingCount.toLong() * READING_RECORD_SIZE
        if (entryTableOff.toLong() != expEntryTableOff) return null

        val expReadingPoolOff = expEntryTableOff + entryCount.toLong() * ENTRY_RECORD_SIZE
        if (readingPoolOff.toLong() != expReadingPoolOff) return null

        val expSurfacePoolOff = expReadingPoolOff + readingPoolChars.toLong() * 2L
        if (surfacePoolOff.toLong() != expSurfacePoolOff) return null

        val expTotalFileSize = expSurfacePoolOff + surfacePoolChars.toLong() * 2L + FOOTER_SIZE
        if (totalFileSize.toLong() != expTotalFileSize || fileSize != expTotalFileSize) return null
        if (expectedSourceAssetSize > 0 && sourceAssetSize != expectedSourceAssetSize) return null

        val footerBytes = readFullyAt(channel, fileSize - FOOTER_SIZE, FOOTER_SIZE) ?: return null
        if (ByteBuffer.wrap(footerBytes).order(ByteOrder.LITTLE_ENDIAN).getInt(0) != MAGIC_CKJD) {
            return null
        }

        if (readingCount > 0) {
            if (!validateReadingRecordAt(channel, readingTableOff.toLong(), readingPoolChars, entryCount)) {
                return null
            }
            if (readingCount > 1) {
                val lastOff = readingTableOff.toLong() + (readingCount - 1).toLong() * READING_RECORD_SIZE
                if (!validateReadingRecordAt(channel, lastOff, readingPoolChars, entryCount)) {
                    return null
                }
            }
        }

        return Header(
            readingCount = readingCount,
            entryCount = entryCount,
            readingTableOff = readingTableOff,
            entryTableOff = entryTableOff,
            readingPoolOff = readingPoolOff,
            surfacePoolOff = surfacePoolOff,
            readingPoolChars = readingPoolChars,
            surfacePoolChars = surfacePoolChars,
            totalFileSize = totalFileSize,
            sourceAssetSize = sourceAssetSize
        )
    }

    private fun validateReadingRecordAt(
        channel: FileChannel,
        offset: Long,
        readingPoolChars: Int,
        totalEntries: Int
    ): Boolean {
        val recBytes = readFullyAt(channel, offset, READING_RECORD_SIZE) ?: return false
        val rb = ByteBuffer.wrap(recBytes).order(ByteOrder.LITTLE_ENDIAN)
        val rOff = rb.getInt(0)
        val eStart = rb.getInt(4)
        val rLen = rb.getShort(8).toInt() and 0xFFFF
        val eCount = rb.getShort(10).toInt() and 0xFFFF
        if (rOff < 0 || eStart < 0 || rLen <= 0 || eCount <= 0) return false
        if (rOff.toLong() + rLen.toLong() > readingPoolChars.toLong()) return false
        if (eStart.toLong() + eCount.toLong() > totalEntries.toLong()) return false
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

    private fun hydrateFlushedSections(
        readingCount: Int,
        readingTblFile: File,
        entryTblFile: File,
        readingPoolFile: File,
        surfacePoolFile: File
    ): HashMap<String, MutableList<JapaneseEntry>> {
        val map = HashMap<String, MutableList<JapaneseEntry>>(maxOf(readingCount * 2, 16))
        if (readingCount == 0) return map
        val rTblBuf = ByteBuffer.wrap(readingTblFile.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val eTblBuf = ByteBuffer.wrap(entryTblFile.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val rPoolBuf = ByteBuffer.wrap(readingPoolFile.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val sPoolBuf = ByteBuffer.wrap(surfacePoolFile.readBytes()).order(ByteOrder.LITTLE_ENDIAN)

        for (i in 0 until readingCount) {
            val rBase = i * READING_RECORD_SIZE
            val rOff = rTblBuf.getInt(rBase)
            val eStart = rTblBuf.getInt(rBase + 4)
            val rLen = rTblBuf.getShort(rBase + 8).toInt() and 0xFFFF
            val eCount = rTblBuf.getShort(rBase + 10).toInt() and 0xFFFF
            val reading = readUtf16FromBuf(rPoolBuf, rOff, rLen)
            val list = map.getOrPut(reading) { ArrayList(eCount) }
            for (j in 0 until eCount) {
                val eBase = (eStart + j) * ENTRY_RECORD_SIZE
                val sOff = eTblBuf.getInt(eBase)
                val sLen = eTblBuf.getInt(eBase + 4)
                val cost = eTblBuf.getInt(eBase + 8)
                val lid = eTblBuf.getShort(eBase + 12)
                val rid = eTblBuf.getShort(eBase + 14)
                list.add(JapaneseEntry(readUtf16FromBuf(sPoolBuf, sOff, sLen), cost, lid, rid))
            }
        }
        return map
    }

    private fun readUtf16FromBuf(buf: ByteBuffer, charOff: Int, charLen: Int): String {
        val chars = CharArray(charLen)
        var byteOff = charOff * 2
        for (i in 0 until charLen) {
            chars[i] = buf.getChar(byteOff)
            byteOff += 2
        }
        return String(chars)
    }

    private fun copyFileToStream(src: File, out: OutputStream, buffer: ByteArray) {
        if (!src.isFile || src.length() == 0L) return
        FileInputStream(src).use { fis ->
            while (true) {
                val read = fis.read(buffer)
                if (read <= 0) break
                out.write(buffer, 0, read)
            }
        }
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
