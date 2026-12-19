package com.padkeyext.data.pinyin

import android.content.Context
import android.util.Log
import com.padkeyext.data.prefs.AppPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.zip.GZIPInputStream

data class DictWord(
    val word: String,
    val fullCode: String,
    val abbrCode: String,
    val syllableCount: Int,
    val weight: Int,
    val pyField: String = ""
)

/**
 * Zero-GC memory-mapped index over ~100K rime-ice single characters, base phrases, and idioms
 * (`pinyin_dict.bin`, magic "CKPD" v2), plus optional local hotwords cache.
 *
 * On Android, `pinyin_dict.bin` is stored uncompressed (`noCompress += "bin"`) and mapped directly
 * via `AssetFileDescriptor` + `FileChannel.map(READ_ONLY)` so base dictionary queries allocate
 * ZERO permanent JVM HashMaps and load in <2 ms.
 */
object PinyinDictIndex {

    private const val TAG = "PadKeyExtPinyin"
    private const val ASSET_NAME = "pinyin_dict.bin"
    private const val MAGIC_CKPD = 0x44504B43 // "CKPD" LE
    private const val HOTWORDS_CACHE_FILE = "hotwords_cache.tsv"
    private const val HOTWORDS_URL = "https://raw.githubusercontent.com/iDvel/rime-ice/main/cn_dicts/ext.dict.yaml"

    private class MappedDict(
        val buf: ByteBuffer,
        val version: Int,
        val totalEntries: Int,
        val fullKeyCount: Int,
        val fullKeysOff: Int,
        val entriesOff: Int,
        val wordPoolOff: Int,
        val codePoolOff: Int,
        val abbrKeyCount: Int,
        val abbrKeysOff: Int,
        val abbrPostingsOff: Int,
        val initOffsetsOff: Int,
        val initPostingsOff: Int,
        val c2pCount: Int,
        val c2pOff: Int
    ) {
        private val isV3: Boolean = version >= 3
        private val fkStride: Int = if (version == 3) 12 else 8
        private val akStride: Int = if (version == 3) 12 else 8

        private fun fkCodeOff(idx: Int): Int {
            val base = fullKeysOff + idx * fkStride
            return when (version) {
                3 -> buf.getInt(base) and 0x3FFFFFF
                4 -> (buf.getLong(base) and 0xFFFFFFL).toInt()
                else -> (buf.getLong(base) and 0x1FFFFFL).toInt()
            }
        }

        private fun fkCodeLen(idx: Int): Int {
            val base = fullKeysOff + idx * fkStride
            return when (version) {
                3 -> (buf.getInt(base) ushr 26) and 0x3F
                4 -> ((buf.getLong(base) ushr 24) and 0x3FL).toInt()
                else -> ((buf.getLong(base) ushr 21) and 0x3FL).toInt()
            }
        }

        private fun fkEntryStart(idx: Int): Int {
            val base = fullKeysOff + idx * fkStride
            return when (version) {
                3 -> buf.getInt(base + 4)
                4 -> ((buf.getLong(base) ushr 30) and 0x1FFFFFL).toInt()
                else -> ((buf.getLong(base) ushr 38) and 0x3FFFFL).toInt()
            }
        }

        private fun fkEntryCount(idx: Int): Int {
            val base = fullKeysOff + idx * fkStride
            return when (version) {
                3 -> buf.getInt(base + 8)
                4 -> ((buf.getLong(base) ushr 51) and 0x1FFFL).toInt()
                else -> ((buf.getLong(base) ushr 27) and 0x7FFL).toInt()
            }
        }

        private fun akCodeOff(idx: Int): Int {
            val base = abbrKeysOff + idx * akStride
            return when (version) {
                3 -> buf.getInt(base) and 0x3FFFFFF
                4 -> (buf.getLong(base) and 0xFFFFFFL).toInt()
                else -> (buf.getLong(base) and 0x1FFFFFL).toInt()
            }
        }

        private fun akCodeLen(idx: Int): Int {
            val base = abbrKeysOff + idx * akStride
            return when (version) {
                3 -> (buf.getInt(base) ushr 26) and 0x3F
                4 -> ((buf.getLong(base) ushr 24) and 0x1FL).toInt()
                else -> ((buf.getLong(base) ushr 21) and 0xFL).toInt()
            }
        }

        private fun akPostingStart(idx: Int): Int {
            val base = abbrKeysOff + idx * akStride
            return when (version) {
                3 -> buf.getInt(base + 4)
                4 -> ((buf.getLong(base) ushr 29) and 0x1FFFFFL).toInt()
                else -> ((buf.getLong(base) ushr 31) and 0xFFFFFL).toInt()
            }
        }

        private fun akPostingCount(idx: Int): Int {
            val base = abbrKeysOff + idx * akStride
            return when (version) {
                3 -> buf.getInt(base + 8)
                4 -> ((buf.getLong(base) ushr 50) and 0x3FFFL).toInt()
                else -> ((buf.getLong(base) ushr 25) and 0x3FL).toInt()
            }
        }

        private fun entryWOff(packed: Long): Int =
            if (isV3) (packed and 0x7FFFFFL).toInt() else (packed and 0xFFFFFL).toInt()

        private fun entryWLen(packed: Long): Int =
            if (isV3) ((packed ushr 23) and 0xFL).toInt() else ((packed ushr 20) and 0xFL).toInt()

        private fun entryWF16(packed: Long): Int =
            if (isV3) ((packed ushr 27) and 0xFFFFL).toInt() else ((packed ushr 24) and 0xFFFFL).toInt()

        private fun entrySylPack(packed: Long): Int =
            if (isV3) ((packed ushr 43) and 0x1FFFFFL).toInt() else ((packed ushr 40) and 0x1FFFFFL).toInt()
        private fun read5BitChar(byteBase: Int, charIdx: Int): Char {
            val bitPos = charIdx * 5
            val bOff = byteBase + (bitPos ushr 3)
            val shift = bitPos and 7
            val lo = buf.get(bOff).toInt() and 0xFF
            val v = if (shift <= 3) {
                (lo ushr shift) and 0x1F
            } else {
                val hi = buf.get(bOff + 1).toInt() and 0xFF
                ((lo or (hi shl 8)) ushr shift) and 0x1F
            }
            return ('a'.code + v - 1).toChar()
        }

        private fun decode5BitCode(codeByteOff: Int, codeLen: Int): String {
            val chars = CharArray(codeLen)
            val base = codePoolOff + codeByteOff
            for (i in 0 until codeLen) {
                chars[i] = read5BitChar(base, i)
            }
            return String(chars)
        }

        private fun compare5BitCode(codeByteOff: Int, codeLen: Int, target: String): Int {
            val minLen = minOf(codeLen, target.length)
            val base = codePoolOff + codeByteOff
            for (i in 0 until minLen) {
                val c = read5BitChar(base, i)
                val t = target[i]
                if (c != t) return c.code - t.code
            }
            return codeLen - target.length
        }

        private fun startsWith5BitCode(codeByteOff: Int, codeLen: Int, prefix: String): Boolean {
            if (codeLen < prefix.length) return false
            val base = codePoolOff + codeByteOff
            for (i in prefix.indices) {
                if (read5BitChar(base, i) != prefix[i]) return false
            }
            return true
        }

        private fun readWord(wordCharOff: Int, wordCharLen: Int): String {
            val chars = CharArray(wordCharLen)
            var byteOff = wordPoolOff + wordCharOff * 2
            for (i in 0 until wordCharLen) {
                chars[i] = buf.getChar(byteOff)
                byteOff += 2
            }
            return String(chars)
        }

        private fun decodeWeightF16(code: Int): Int {
            val shift = (code ushr 11) and 0x1F
            val mant = code and 0x7FF
            return mant shl shift
        }

        private fun unpackDictWord(entryIdx: Int, fullCode: String): DictWord {
            val packed = buf.getLong(entriesOff + entryIdx * 8)
            val wOff = entryWOff(packed)
            val wLen = entryWLen(packed)
            val wF16 = entryWF16(packed)
            val sylPack = entrySylPack(packed)
            val sylCount = sylPack and 0x7

            val word = readWord(wOff, wLen)
            val weight = decodeWeightF16(wF16)

            if (sylCount <= 1) {
                val abbr = if (fullCode.isNotEmpty()) fullCode.substring(0, 1) else ""
                return DictWord(
                    word = word,
                    fullCode = fullCode,
                    abbrCode = abbr,
                    syllableCount = 1,
                    weight = weight,
                    pyField = fullCode
                )
            }

            val pySb = StringBuilder(fullCode.length + sylCount)
            val abbrSb = StringBuilder(sylCount)
            var pos = 0
            for (k in 0 until sylCount) {
                val sLen = (sylPack ushr (3 + k * 3)) and 0x7
                if (k > 0) pySb.append(' ')
                val end = (pos + sLen).coerceAtMost(fullCode.length)
                if (pos < end) {
                    pySb.append(fullCode, pos, end)
                    abbrSb.append(fullCode[pos])
                }
                pos = end
            }
            return DictWord(
                word = word,
                fullCode = fullCode,
                abbrCode = abbrSb.toString(),
                syllableCount = sylCount,
                weight = weight,
                pyField = pySb.toString()
            )
        }

        private fun findFullKeyIndex(code: String): Int {
            var lo = 0
            var hi = fullKeyCount - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val cOff = fkCodeOff(mid)
                val cLen = fkCodeLen(mid)
                val cmp = compare5BitCode(cOff, cLen, code)
                when {
                    cmp < 0 -> lo = mid + 1
                    cmp > 0 -> hi = mid - 1
                    else -> return mid
                }
            }
            return -1
        }

        private fun findFullKeyIndexForEntry(entryIdx: Int): Int {
            var lo = 0
            var hi = fullKeyCount - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val eCount = fkEntryCount(mid)
                val eStart = fkEntryStart(mid)
                when {
                    entryIdx < eStart -> hi = mid - 1
                    entryIdx >= eStart + eCount -> lo = mid + 1
                    else -> return mid
                }
            }
            return -1
        }

        fun getFullCodeByKeyIdx(fkIdx: Int): String {
            if (fkIdx < 0 || fkIdx >= fullKeyCount) return ""
            return decode5BitCode(fkCodeOff(fkIdx), fkCodeLen(fkIdx))
        }

        fun lookupFull(code: String): List<DictWord> {
            val fkIdx = findFullKeyIndex(code)
            if (fkIdx < 0) return emptyList()
            val eCount = fkEntryCount(fkIdx)
            val eStart = fkEntryStart(fkIdx)
            val out = ArrayList<DictWord>(eCount)
            for (i in 0 until eCount) {
                out.add(unpackDictWord(eStart + i, code))
            }
            return out
        }

        /** Zero-allocation O(1) top-weight lookup (avoids unpacking entire entry bucket). */
        fun lookupTopWeight(code: String): Int {
            val fkIdx = findFullKeyIndex(code)
            if (fkIdx < 0) return 0
            val eCount = fkEntryCount(fkIdx)
            if (eCount <= 0) return 0
            val eStart = fkEntryStart(fkIdx)
            val packed = buf.getLong(entriesOff + eStart * 8)
            return decodeWeightF16(entryWF16(packed))
        }

        fun lookupAbbr(abbr: String): List<DictWord> {
            var lo = 0
            var hi = abbrKeyCount - 1
            var akIdx = -1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val cmp = compare5BitCode(akCodeOff(mid), akCodeLen(mid), abbr)
                when {
                    cmp < 0 -> lo = mid + 1
                    cmp > 0 -> hi = mid - 1
                    else -> {
                        akIdx = mid
                        break
                    }
                }
            }
            if (akIdx < 0) return emptyList()
            val pCount = akPostingCount(akIdx)
            val pStart = akPostingStart(akIdx)
            val out = ArrayList<DictWord>(pCount)
            var pByteOff = abbrPostingsOff + pStart * 3
            for (i in 0 until pCount) {
                val b0 = buf.get(pByteOff).toInt() and 0xFF
                val b1 = buf.get(pByteOff + 1).toInt() and 0xFF
                val b2 = buf.get(pByteOff + 2).toInt() and 0xFF
                val eIdx = b0 or (b1 shl 8) or (b2 shl 16)
                pByteOff += 3
                val fkIdx = findFullKeyIndexForEntry(eIdx)
                if (fkIdx >= 0) {
                    val fullCode = getFullCodeByKeyIdx(fkIdx)
                    out.add(unpackDictWord(eIdx, fullCode))
                }
            }
            return out
        }

        fun lookupPrefix(prefix: String, limit: Int): List<DictWord> {
            if (prefix.length < 2 || fullKeyCount <= 0) return emptyList()
            // Lower-bound binary search for first fullKey >= prefix
            var lo = 0
            var hi = fullKeyCount
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (compare5BitCode(fkCodeOff(mid), fkCodeLen(mid), prefix) < 0) {
                    lo = mid + 1
                } else {
                    hi = mid
                }
            }
            val collected = ArrayList<DictWord>(limit * 2)
            val maxKeysToScan = 48
            var scanned = 0
            var idx = lo
            while (idx < fullKeyCount && scanned < maxKeysToScan) {
                val cOff = fkCodeOff(idx)
                val cLen = fkCodeLen(idx)
                if (!startsWith5BitCode(cOff, cLen, prefix)) break
                val eCount = fkEntryCount(idx)
                val eStart = fkEntryStart(idx)
                val fullCode = decode5BitCode(cOff, cLen)
                val takePerKey = minOf(eCount, 4)
                for (j in 0 until takePerKey) {
                    collected.add(unpackDictWord(eStart + j, fullCode))
                }
                idx++
                scanned++
            }
            collected.sortByDescending { it.weight }
            return collected.take(limit)
        }

        fun lookupInitialSingleChars(initial: Char, limit: Int): List<DictWord> {
            val bucket = initial.lowercaseChar() - 'a'
            if (bucket !in 0..25) return emptyList()
            val start = buf.getInt(initOffsetsOff + bucket * 8)
            val count = minOf(limit, buf.getInt(initOffsetsOff + bucket * 8 + 4))
            if (count <= 0) return emptyList()
            val out = ArrayList<DictWord>(count)
            for (i in 0 until count) {
                val eIdx = buf.getInt(initPostingsOff + (start + i) * 4)
                val fkIdx = findFullKeyIndexForEntry(eIdx)
                if (fkIdx >= 0) {
                    out.add(unpackDictWord(eIdx, getFullCodeByKeyIdx(fkIdx)))
                }
            }
            return out
        }

        fun lookupPinyinsForChar(ch: Char): List<String> {
            if (c2pCount <= 0) return emptyList()
            val target = ch.code
            // Lower-bound binary search for first record with unicodeChar == target
            var lo = 0
            var hi = c2pCount
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                val midCh = buf.getShort(c2pOff + mid * 6).toInt() and 0xFFFF
                if (midCh < target) lo = mid + 1 else hi = mid
            }
            if (lo >= c2pCount) return emptyList()
            val out = ArrayList<String>(2)
            var idx = lo
            while (idx < c2pCount) {
                val recOff = c2pOff + idx * 6
                val recCh = buf.getShort(recOff).toInt() and 0xFFFF
                if (recCh != target) break
                val fkIdx = buf.getInt(recOff + 2)
                val py = getFullCodeByKeyIdx(fkIdx)
                if (py.isNotEmpty() && py !in out) out.add(py)
                idx++
            }
            return out
        }

        fun containsMultiCharWord(word: String): Boolean {
            val len = word.length
            if (len !in 2..6) return false
            // Gather primary & secondary readings for each char via zero-RAM charToPinyin table
            val perCharPys = Array<List<String>>(len) { i ->
                lookupPinyinsForChar(word[i]).take(2)
            }
            if (perCharPys.any { it.isEmpty() }) return false

            var checked = 0
            fun dfs(pos: Int, sb: StringBuilder): Boolean {
                if (checked >= 12) return false
                if (pos == len) {
                    checked++
                    val code = sb.toString()
                    val fkIdx = findFullKeyIndex(code)
                    if (fkIdx < 0) return false
                    val eCount = fkEntryCount(fkIdx)
                    val eStart = fkEntryStart(fkIdx)
                    for (i in 0 until eCount) {
                        val packed = buf.getLong(entriesOff + (eStart + i) * 8)
                        val wLen = entryWLen(packed)
                        if (wLen != len) continue
                        val wOff = entryWOff(packed)
                        var match = true
                        var byteOff = wordPoolOff + wOff * 2
                        for (k in 0 until len) {
                            if (buf.getChar(byteOff) != word[k]) {
                                match = false
                                break
                            }
                            byteOff += 2
                        }
                        if (match) return true
                    }
                    return false
                }
                val startLen = sb.length
                for (py in perCharPys[pos]) {
                    sb.setLength(startLen)
                    sb.append(py)
                    if (dfs(pos + 1, sb)) return true
                }
                sb.setLength(startLen)
                return false
            }

            return dfs(0, StringBuilder(len * 4))
        }
    }

    private val loadLock = Any()

    @Volatile
    private var isLoaded = false

    @Volatile
    private var baseTotalCount = 0

    @Volatile
    private var mappedDict: MappedDict? = null

    // Legacy fallback maps (ONLY populated if a legacy GZIP TSV stream is fed in unit tests)
    @Volatile
    private var legacyFullMap: Map<String, List<DictWord>> = emptyMap()

    @Volatile
    private var legacyAbbrMap: Map<String, List<DictWord>> = emptyMap()

    @Volatile
    private var legacyPrefix2Map: Map<String, List<DictWord>> = emptyMap()

    @Volatile
    private var legacyPrefix1Map: Map<Char, List<DictWord>> = emptyMap()

    @Volatile
    private var hotFullMap: Map<String, List<DictWord>> = emptyMap()

    @Volatile
    private var hotAbbrMap: Map<String, List<DictWord>> = emptyMap()

    private val _loadedCount = MutableStateFlow(0)
    val loadedCount: StateFlow<Int> = _loadedCount.asStateFlow()

    suspend fun ensureLoaded(context: Context) {
        if (isLoaded) return
        withContext(Dispatchers.IO) {
            synchronized(loadLock) {
                if (isLoaded) return@synchronized
                val startMs = System.currentTimeMillis()
                try {
                    val total = loadFromAssetInternal(context)
                    val hotCount = loadCachedHotwordsInternal(context)
                    _loadedCount.value = baseTotalCount + hotCount
                    val elapsed = System.currentTimeMillis() - startMs
                    val mode = if (mappedDict != null) "zero-GC mmap" else "legacy gzip"
                    Log.i(TAG, "Loaded $total base + $hotCount hotword pinyin entries in ${elapsed}ms ($mode)")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to load $ASSET_NAME", e)
                }
            }
        }
    }

    private fun loadFromAssetInternal(context: Context): Int {
        // Fast path: direct mmap on uncompressed APK asset (0 heap HashMaps, <2ms startup!)
        try {
            context.assets.openFd(ASSET_NAME).use { afd ->
                FileInputStream(afd.fileDescriptor).use { fis ->
                    val mb = fis.channel.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.declaredLength)
                    val parsed = parseMapped(mb)
                    if (parsed != null) {
                        mappedDict = parsed
                        clearLegacyMaps()
                        baseTotalCount = parsed.totalEntries
                        isLoaded = true
                        PinyinLexiconEpoch.bump()
                        return parsed.totalEntries
                    }
                }
            }
        } catch (_: Exception) {
            // Fall through to stream loader
        }
        return context.assets.open(ASSET_NAME).use { raw ->
            loadBaseFromStream(raw)
        }
    }

    internal fun loadFromStreamForTest(inputStream: InputStream) {
        synchronized(loadLock) {
            val total = loadBaseFromStream(inputStream)
            hotFullMap = emptyMap()
            hotAbbrMap = emptyMap()
            _loadedCount.value = total
        }
    }

    internal fun loadFromFileForTest(file: File) {
        synchronized(loadLock) {
            FileInputStream(file).use { fis ->
                val mb = fis.channel.map(FileChannel.MapMode.READ_ONLY, 0, file.length())
                val parsed = parseMapped(mb)
                if (parsed != null) {
                    mappedDict = parsed
                    clearLegacyMaps()
                    baseTotalCount = parsed.totalEntries
                    isLoaded = true
                    hotFullMap = emptyMap()
                    hotAbbrMap = emptyMap()
                    _loadedCount.value = parsed.totalEntries
                    PinyinLexiconEpoch.bump()
                    return
                }
            }
            file.inputStream().use { loadFromStreamForTest(it) }
        }
    }

    private fun clearLegacyMaps() {
        legacyFullMap = emptyMap()
        legacyAbbrMap = emptyMap()
        legacyPrefix2Map = emptyMap()
        legacyPrefix1Map = emptyMap()
    }

    private fun parseMapped(rawBuf: ByteBuffer): MappedDict? {
        val buf = rawBuf.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        if (buf.capacity() < 64) return null
        val magic = buf.getInt(0)
        val version = buf.getInt(4)
        if (magic != MAGIC_CKPD || version !in 2..4) return null
        return MappedDict(
            buf = buf,
            version = version,
            totalEntries = buf.getInt(8),
            fullKeyCount = buf.getInt(12),
            fullKeysOff = buf.getInt(16),
            entriesOff = buf.getInt(20),
            wordPoolOff = buf.getInt(24),
            codePoolOff = buf.getInt(28),
            abbrKeyCount = buf.getInt(32),
            abbrKeysOff = buf.getInt(36),
            abbrPostingsOff = buf.getInt(40),
            initOffsetsOff = buf.getInt(44),
            initPostingsOff = buf.getInt(48),
            c2pCount = buf.getInt(52),
            c2pOff = buf.getInt(56)
        )
    }

    private fun loadBaseFromStream(raw: InputStream): Int {
        val bytes = raw.readBytes()
        if (bytes.size >= 64) {
            val parsed = parseMapped(ByteBuffer.wrap(bytes))
            if (parsed != null) {
                mappedDict = parsed
                clearLegacyMaps()
                baseTotalCount = parsed.totalEntries
                isLoaded = true
                PinyinLexiconEpoch.bump()
                return parsed.totalEntries
            }
        }
        // Legacy GZIP TSV fallback
        val full = HashMap<String, MutableList<DictWord>>(32_768)
        val abbr = HashMap<String, MutableList<DictWord>>(16_384)
        val p2 = HashMap<String, MutableList<DictWord>>(512)
        val p1 = HashMap<Char, MutableList<DictWord>>(32)
        var total = 0

        GZIPInputStream(bytes.inputStream()).use { gz ->
            BufferedReader(InputStreamReader(gz, Charsets.UTF_8)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    val dw = parseTsvLine(line)
                    if (dw != null) {
                        full.getOrPut(dw.fullCode) { ArrayList(4) }.add(dw)
                        if (dw.syllableCount == 1 && dw.fullCode.isNotEmpty()) {
                            p1.getOrPut(dw.fullCode[0]) { ArrayList(64) }.add(dw)
                        }
                        if (dw.syllableCount in 2..6) {
                            val abbrList = abbr.getOrPut(dw.abbrCode) { ArrayList(4) }
                            if (abbrList.size < 24) abbrList.add(dw)
                        }
                        if (dw.fullCode.length >= 2) {
                            val pList = p2.getOrPut(dw.fullCode.substring(0, 2)) { ArrayList(32) }
                            if (pList.size < 120) pList.add(dw)
                        }
                        total++
                    }
                    line = reader.readLine()
                }
            }
        }

        mappedDict = null
        legacyFullMap = full
        legacyAbbrMap = abbr
        legacyPrefix2Map = p2
        legacyPrefix1Map = p1.mapValues { (_, list) ->
            list.sortedByDescending { it.weight }.distinctBy { it.word }.take(18)
        }
        baseTotalCount = total
        isLoaded = true
        PinyinLexiconEpoch.bump()
        return total
    }

    private fun parseTsvLine(line: String): DictWord? {
        val tab1 = line.indexOf('\t')
        if (tab1 <= 0) return null
        val tab2 = line.indexOf('\t', tab1 + 1)
        val word = line.substring(0, tab1)
        val pyField = if (tab2 > tab1) line.substring(tab1 + 1, tab2) else line.substring(tab1 + 1)
        val weight = if (tab2 > tab1) line.substring(tab2 + 1).toIntOrNull() ?: 1 else 1
        val parts = pyField.split(' ').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        val fullCode = parts.joinToString("")
        val abbrCode = buildString(parts.size) { parts.forEach { append(it[0]) } }
        return DictWord(
            word = word,
            fullCode = fullCode,
            abbrCode = abbrCode,
            syllableCount = parts.size,
            weight = weight,
            pyField = pyField
        )
    }

    private fun loadCachedHotwordsInternal(context: Context): Int {
        val file = File(context.filesDir, HOTWORDS_CACHE_FILE)
        if (!file.exists()) return 0
        val hFull = HashMap<String, MutableList<DictWord>>(8192)
        val hAbbr = HashMap<String, MutableList<DictWord>>(4096)
        var count = 0
        try {
            file.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { line ->
                    val dw = parseTsvLine(line) ?: return@forEach
                    hFull.getOrPut(dw.fullCode) { ArrayList(2) }.add(dw)
                    if (dw.syllableCount in 2..6) {
                        val list = hAbbr.getOrPut(dw.abbrCode) { ArrayList(2) }
                        if (list.size < 16) list.add(dw)
                    }
                    count++
                }
            }
            hotFullMap = hFull
            hotAbbrMap = hAbbr
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load cached hotwords", e)
        }
        return count
    }

    suspend fun syncHotwords(context: Context): Result<Int> = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            val url = URL(HOTWORDS_URL)
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 12_000
                setRequestProperty("User-Agent", "ChisaKey-IME/1.7")
            }
            if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                return@withContext Result.failure(IllegalStateException("HTTP ${conn.responseCode}"))
            }

            val entries = ArrayList<String>(30_000)
            val pyRegex = Regex("^[a-z ]+$")
            var afterHeader = false
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                var line = reader.readLine()
                while (line != null && entries.size < 30_000) {
                    if (!afterHeader) {
                        if (line.trim() == "...") afterHeader = true
                        line = reader.readLine()
                        continue
                    }
                    if (line.isNotEmpty() && !line.startsWith("#")) {
                        val parts = line.split('\t')
                        if (parts.size >= 2) {
                            val word = parts[0].trim()
                            val py = parts[1].trim().lowercase()
                            val wt = parts.getOrNull(2)?.trim()?.toIntOrNull() ?: 500
                            if (word.length in 2..6 && pyRegex.matches(py)) {
                                entries.add("$word\t$py\t$wt")
                            }
                        }
                    }
                    line = reader.readLine()
                }
            }

            val cacheFile = File(context.filesDir, HOTWORDS_CACHE_FILE)
            cacheFile.bufferedWriter(Charsets.UTF_8).use { writer ->
                for (entry in entries) {
                    writer.write(entry)
                    writer.newLine()
                }
            }

            val loaded = loadCachedHotwordsInternal(context)
            richInitialCache.clear()
            _loadedCount.value = baseTotalCount + loaded
            PinyinLexiconEpoch.bump()
            AppPrefs.setLastHotwordSyncTime(System.currentTimeMillis())
            Log.i(TAG, "Synced $loaded hotwords cleanly")
            Result.success(loaded)
        } catch (e: Exception) {
            Log.e(TAG, "Hotword sync failed", e)
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    fun lookupTopWeight(code: String): Int {
        val m = mappedDict
        val baseW = m?.lookupTopWeight(code) ?: legacyFullMap[code]?.firstOrNull()?.weight ?: 0
        val hotW = hotFullMap[code]?.firstOrNull()?.weight ?: 0
        return maxOf(baseW, hotW)
    }

    fun lookupFull(code: String): List<DictWord> {
        val m = mappedDict
        val base = m?.lookupFull(code) ?: legacyFullMap[code]
        val hot = hotFullMap[code]
        return when {
            hot == null -> base.orEmpty()
            base.isNullOrEmpty() -> hot
            else -> (base + hot).sortedByDescending { it.weight }
        }
    }

    fun lookupAbbr(abbr: String): List<DictWord> {
        val m = mappedDict
        val base = m?.lookupAbbr(abbr) ?: legacyAbbrMap[abbr]
        val hot = hotAbbrMap[abbr]
        return when {
            hot == null -> base.orEmpty()
            base.isNullOrEmpty() -> hot
            else -> (base + hot).sortedByDescending { it.weight }
        }
    }

    fun lookupPrefix(prefix: String, limit: Int = 18): List<DictWord> {
        if (prefix.length < 2) return emptyList()
        val m = mappedDict
        if (m != null) {
            return m.lookupPrefix(prefix, limit)
        }
        val bucket = legacyPrefix2Map[prefix.substring(0, 2)] ?: return emptyList()
        return bucket.asSequence()
            .filter { it.fullCode.startsWith(prefix) }
            .take(limit)
            .toList()
    }

    private val richInitialCache = java.util.concurrent.ConcurrentHashMap<Char, List<DictWord>>()

    fun lookupInitialSingleChars(initial: Char, limit: Int = 14): List<DictWord> {
        val m = mappedDict
        if (m != null) {
            return m.lookupInitialSingleChars(initial, limit)
        }
        return legacyPrefix1Map[initial.lowercaseChar()]?.take(limit).orEmpty()
    }

    /**
     * Deep single-initial single-character lookup (up to 150 chars, weight-sorted & cached per initial).
     * Combines the fast pre-indexed initial bucket with all valid syllables starting with [initial]
     * so 14/18-key and 26-key single-letter queries enjoy identical rich candidate depth.
     */
    fun lookupInitialSingleCharsRich(initial: Char, limit: Int = 120): List<DictWord> {
        val ch = initial.lowercaseChar()
        if (ch !in 'a'..'z') return emptyList()
        val cached = richInitialCache[ch]
        if (cached != null) return cached.take(limit)

        val bestByWord = HashMap<String, DictWord>(256)
        fun merge(dw: DictWord) {
            if (dw.word.length != 1) return
            val prev = bestByWord[dw.word]
            if (prev == null || dw.weight > prev.weight) {
                bestByWord[dw.word] = dw
            }
        }
        lookupInitialSingleChars(ch, limit = 64).forEach(::merge)
        for (syl in PinyinSegmenter.allValidSyllables()) {
            if (syl.isNotEmpty() && syl[0] == ch) {
                lookupFull(syl).asSequence()
                    .filter { it.syllableCount == 1 && it.word.length == 1 }
                    .take(12)
                    .forEach(::merge)
            }
        }
        val sorted = bestByWord.values.sortedByDescending { it.weight }.take(150)
        if (sorted.isNotEmpty()) {
            richInitialCache[ch] = sorted
        }
        return sorted.take(limit)
    }

    /**
     * Returns all known pinyin syllable readings for a single Chinese character [ch], sorted by
     * character frequency descending (e.g., `'的' -> ["de", "di"]`). Powered by zero-GC mmap table.
     */
    fun lookupPinyinsForChar(ch: Char): List<String> {
        val m = mappedDict
        if (m != null) {
            return m.lookupPinyinsForChar(ch)
        }
        val target = ch.toString()
        val matches = ArrayList<Pair<String, Int>>(2)
        for ((code, list) in legacyFullMap) {
            for (dw in list) {
                if (dw.syllableCount == 1 && dw.word == target) {
                    matches.add(code to dw.weight)
                }
            }
        }
        return matches.sortedByDescending { it.second }.map { it.first }.distinct()
    }

    /**
     * Returns homophone replacement candidates for a just-deleted single Chinese character [ch]
     * (e.g. deleting `'的'` yields `'得'`, `'地'`, `'德'`, ...).
     */
    fun lookupHomophonesForChar(
        ch: Char,
        excludeSelf: Boolean = true,
        limit: Int = 18
    ): List<DictWord> {
        val readings = lookupPinyinsForChar(ch)
        if (readings.isEmpty()) return emptyList()
        val self = ch.toString()
        val seen = HashSet<String>(limit * 2)
        val out = ArrayList<DictWord>(limit)
        for (py in readings) {
            for (dw in lookupFull(py)) {
                if (dw.syllableCount != 1 || dw.word.length != 1) continue
                if (excludeSelf && dw.word == self) continue
                if (seen.add(dw.word)) {
                    out.add(dw)
                    if (out.size >= limit) return out
                }
            }
        }
        return out
    }

    /**
     * Zero-RAM check whether a multi-character Chinese word exists in the offline dictionary.
     * Used by clipboard auto-tokenization.
     */
    fun containsWord(word: String): Boolean {
        if (word.length < 2) return false
        val m = mappedDict
        if (m != null) {
            if (m.containsMultiCharWord(word)) return true
            for (list in hotFullMap.values) {
                if (list.any { it.word == word }) return true
            }
            return false
        }
        for (list in legacyFullMap.values) {
            if (list.any { it.word == word }) return true
        }
        return false
    }
}
