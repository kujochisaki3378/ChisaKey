package com.padkeyext.data.symbol

import android.content.Context
import android.graphics.Paint
import android.util.Log
import com.padkeyext.data.db.SymbolUsageEntity
import com.padkeyext.data.pinyin.PinyinFuzzyCorrector
import com.padkeyext.data.pinyin.expandSyllable
import com.padkeyext.data.pinyin.PinyinSegmenter
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.PadKeySettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.util.zip.GZIPInputStream
import kotlin.math.ln

data class RadicalRecord(
    val char: String,
    val displayCode: String,
    val compactCode: String,
    val parts: List<String>,
    val weight: Int,
    val pinyin: String
)

data class CombinedRadicalQuery(
    val radicalPart: String,
    val pinyinPart: String
)

/**
 * Zero-GC `mmap` index (`CKRD v1`) with in-memory fallback over ChisaKey's clean-room
 * radical-pinyin dictionary (`radical_pinyin.bin`, built from BabelStone IDS + mozillazg/pinyin-data
 * + Wanxiang single-char weights, ~140K+ entries with tone-marked pinyin).
 * Supports exact / prefix / multi-token radical lookup (<5ms), numeric shorthand (`2mu`, `3shui`,
 * `sanmu`, `shuangmu`), fuzzy component spelling, and combined `u<部件>v<读音>` lookup.
 */
class RadicalDictIndex(
    private val settingsProvider: () -> PadKeySettings = { AppPrefs.settings.value },
    @Volatile
    var glyphChecker: ((String) -> Boolean)? = null
) {

    private val loadLock = Any()

    @Volatile
    private var isLoaded = false

    @Volatile
    private var backend: RadicalLookupSource? = null

    @Volatile
    private var activeCacheFileName: String? = null

    private val glyphPaintLock = Any()

    @Volatile
    private var paintGlyphProbed = false

    @Volatile
    private var paintGlyphAvailable = false

    private val glyphPaint by lazy { Paint() }

    private val glyphLru = object : LinkedHashMap<String, Boolean>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean =
            size > 1024
    }

    private val _loadedCount = MutableStateFlow(0)
    val loadedCount: StateFlow<Int> = _loadedCount.asStateFlow()

    fun isLoaded(): Boolean = isLoaded

    suspend fun ensureLoaded(context: Context) {
        if (isLoaded) return
        withContext(Dispatchers.IO) {
            synchronized(loadLock) {
                if (isLoaded) return@synchronized
                val startMs = System.currentTimeMillis()
                val cacheDir = File(context.noBackupFilesDir, CACHE_DIR_NAME)
                val assetSize = resolveAssetSize(context, ASSET_NAME)
                var loadedViaMmap = false
                try {
                    val mapped = loadOrBuildCkrdCacheLocked(cacheDir, assetSize) {
                        context.assets.open(ASSET_NAME)
                    }
                    loadedViaMmap = true
                    val elapsed = System.currentTimeMillis() - startMs
                    Log.i(
                        TAG,
                        "Loaded ${mapped.recordCount} radical entries (CKRD mmap: ${mapped.charToPinyinCount} chars, ${mapped.plainPinyinCount} plain pinyins) in ${elapsed}ms"
                    )
                } catch (e: Exception) {
                    Log.w(TAG, "CKRD mmap load/build failed, falling back to stream load", e)
                }
                if (!loadedViaMmap) {
                    val fallbackStartMs = System.currentTimeMillis()
                    try {
                        context.assets.open(ASSET_NAME).use { loadFromGzipStreamLocked(it) }
                        val elapsed = System.currentTimeMillis() - fallbackStartMs
                        val src = backend
                        Log.i(
                            TAG,
                            "Loaded ${src?.recordCount ?: 0} radical entries (stream fallback: ${src?.charToPinyinCount ?: 0} chars, ${src?.plainPinyinCount ?: 0} plain pinyins) in ${elapsed}ms"
                        )
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to load $ASSET_NAME", e)
                    }
                }
            }
        }
    }

    /**
     * Releases mmap and in-memory radical-pinyin index references so GC can reclaim resources
     * under memory pressure. Subsequent [ensureLoaded] calls transparently re-mmap the cache.
     */
    fun release() {
        synchronized(loadLock) {
            if (!isLoaded && _loadedCount.value == 0 && backend == null) return
            isLoaded = false
            backend = null
            activeCacheFileName = null
            synchronized(glyphPaintLock) { glyphLru.clear() }
            _loadedCount.value = 0
            Log.i(TAG, "Released radical dictionary index")
        }
    }

    /** Pure-JVM loader for gzipped `radical_pinyin.bin` streams. */
    fun loadFromGzipStream(inputStream: InputStream) {
        synchronized(loadLock) { loadFromGzipStreamLocked(inputStream) }
    }

    /** Pure-JVM loader from raw TSV lines. */
    fun loadFromLines(lines: Sequence<String>) {
        synchronized(loadLock) { buildIndexFromLines(lines) }
    }

    internal fun loadFromMapped(
        mapped: RadicalDictCkrdCodec.MappedRadicalDict,
        cacheFileName: String? = null
    ) {
        synchronized(loadLock) { mountMappedLocked(mapped, cacheFileName) }
    }

    fun loadOrBuildCkrdCache(
        cacheDir: File,
        expectedSourceSize: Int = 0,
        openGzipStream: () -> InputStream
    ): Int = synchronized(loadLock) {
        loadOrBuildCkrdCacheLocked(cacheDir, expectedSourceSize, openGzipStream).recordCount
    }

    val isUsingMappedDict: Boolean get() = backend is RadicalDictCkrdCodec.MappedRadicalDict

    val activeCacheFileNameSnapshot: String? get() = activeCacheFileName

    private fun loadOrBuildCkrdCacheLocked(
        cacheDir: File,
        expectedSourceSize: Int,
        openGzipStream: () -> InputStream
    ): RadicalDictCkrdCodec.MappedRadicalDict {
        for (cand in RadicalDictCkrdCodec.findMatchingCacheFiles(cacheDir, expectedSourceSize)) {
            val existing = RadicalDictCkrdCodec.openMapped(cand, expectedSourceSize)
            if (existing != null) {
                mountMappedLocked(existing, cand.name)
                RadicalDictCkrdCodec.cleanupStaleCacheFiles(cacheDir, cand.name)
                return existing
            }
        }

        val targetFile = RadicalDictCkrdCodec.allocateVersionedCacheFile(cacheDir, expectedSourceSize)
        openGzipStream().use { raw ->
            RadicalDictCkrdCodec.compileFromGzipStream(raw, expectedSourceSize, targetFile)
        }
        val mapped = RadicalDictCkrdCodec.openMapped(targetFile, expectedSourceSize)
            ?: throw IOException("Failed to mmap freshly compiled CKRD cache: ${targetFile.absolutePath}")
        mountMappedLocked(mapped, targetFile.name)
        RadicalDictCkrdCodec.cleanupStaleCacheFiles(cacheDir, targetFile.name)
        return mapped
    }

    private fun mountMappedLocked(
        mapped: RadicalDictCkrdCodec.MappedRadicalDict,
        cacheFileName: String?
    ) {
        backend = mapped
        activeCacheFileName = cacheFileName
        _loadedCount.value = mapped.recordCount
        isLoaded = true
    }

    private fun resolveAssetSize(context: Context, assetName: String): Int = try {
        context.assets.openFd(assetName).use { afd ->
            val len = afd.declaredLength
            if (len in 1L..Int.MAX_VALUE.toLong()) len.toInt() else 0
        }
    } catch (_: Exception) {
        0
    }

    private fun loadFromGzipStreamLocked(raw: InputStream) {
        GZIPInputStream(raw).use { gz ->
            BufferedReader(InputStreamReader(gz, Charsets.UTF_8)).use { reader ->
                buildIndexFromLines(reader.lineSequence())
            }
        }
    }

    private fun buildIndexFromLines(lines: Sequence<String>) {
        val built = InMemoryRadicalDict.buildFromLines(lines)
        backend = built
        activeCacheFileName = null
        _loadedCount.value = built.recordCount
        isLoaded = true
    }

    fun lookupPinyin(ch: String): String = backend?.lookupPinyin(ch).orEmpty()

    /**
     * Converts tone-marked pinyin strings like `"lín/lìn"` or `"lǜ/lù"` into distinct plain ASCII
     * pinyin syllables (`["lin"]`, `["lv", "lu"]`).
     */
    internal fun extractPlainPinyins(tonePinyin: String): List<String> =
        RadicalDictCkrdCodec.extractPlainPinyins(tonePinyin)

    /**
     * Parses `u<部件>v<读音>` syntax from the query string (already stripped of leading `u`).
     * Carefully preserves valid `nv` / `lv` radical syllables (`nv`, `nvzi`, `shinv`, `lv`) while
     * recognizing `v` as the pronunciation separator after complete syllables (`muvlin`, `jinvxin`,
     * `renvni`, `nvvhao`, `lvvlu`, `shui'muvlin`, `2muvlin`).
     */
    fun parseCombinedQuery(rawQuery: String): CombinedRadicalQuery? {
        val trimmed = rawQuery.trim().lowercase()
        if (trimmed.length < 2) return null

        var idx = trimmed.lastIndexOf('v')
        while (idx > 0) {
            val left = trimmed.substring(0, idx).trimEnd('\'', ' ')
            val right = trimmed.substring(idx + 1).trimStart('\'', ' ')
            if (left.isNotEmpty()) {
                val prevChar = trimmed[idx - 1]
                val isPartOfNvOrLv = if (prevChar == 'n' || prevChar == 'l') {
                    val lastToken = left.split(Regex("[\\s']+")).lastOrNull().orEmpty()
                    val stripped = lastToken.trimStart('2', '3', '4')
                    val segs = PinyinSegmenter.segment(stripped)
                    val lastSeg = segs.lastOrNull().orEmpty()
                    lastSeg == "n" || lastSeg == "l"
                } else {
                    false
                }
                if (!isPartOfNvOrLv) {
                    return CombinedRadicalQuery(radicalPart = left, pinyinPart = right)
                }
            }
            idx = trimmed.lastIndexOf('v', startIndex = idx - 1)
        }
        return null
    }

    fun expandNumericShorthand(
        rawNoSpace: String,
        fuzzyRetroflex: Boolean = false
    ): List<Pair<String, Double>> {
        val out = LinkedHashMap<String, Double>(4)
        fun add(code: String, penalty: Double) {
            if (code.isEmpty()) return
            val prev = out[code]
            if (prev == null || penalty > prev) out[code] = penalty
        }

        add(rawNoSpace, 0.0)

        numericRegex.matchEntire(rawNoSpace)?.let { m ->
            val count = m.groupValues[1].toInt()
            val rad = m.groupValues[2]
            add(rad.repeat(count), 0.0)
        }

        prefixNumRegex.matchEntire(rawNoSpace)?.let { m ->
            val prefix = m.groupValues[1]
            val rad = m.groupValues[2]
            when (prefix) {
                "shuang" -> add(rad.repeat(2), 0.0)
                "san" -> add(rad.repeat(3), 0.0)
                "si" -> add(rad.repeat(4), 0.0)
                "shan" -> if (fuzzyRetroflex) add(rad.repeat(3), -135.0)
                "shi" -> if (fuzzyRetroflex) add(rad.repeat(4), -135.0)
            }
        }

        return out.entries.map { it.key to it.value }
    }

    private fun hasAnyFuzzy(settings: PadKeySettings): Boolean =
        settings.fuzzyRetroflex || settings.fuzzyNasal || settings.fuzzyInitialNLFR

    private fun expandRadicalSyllable(
        syl: String,
        settings: PadKeySettings
    ): List<Pair<String, Double>> {
        if (syl.isEmpty() || !hasAnyFuzzy(settings)) return listOf(syl to 0.0)

        val out = LinkedHashMap<String, Double>(6)
        fun add(s: String, penalty: Double) {
            if (s.isEmpty()) return
            val prev = out[s]
            if (prev == null || penalty > prev) out[s] = penalty
        }
        add(syl, 0.0)

        if (PinyinSegmenter.isValidSyllable(syl)) {
            for ((cand, p) in PinyinFuzzyCorrector.expandSyllable(syl, settings)) {
                if (cand == syl) continue
                // Skip ni<->nin polite bias unless fuzzyNasal is actually on
                if ((syl == "ni" && cand == "nin") || (syl == "nin" && cand == "ni")) {
                    if (!settings.fuzzyNasal) continue
                }
                add(cand, p * 55.0)
            }
        } else {
            // Partial / prefix syllable fuzzy expansion (e.g. `zh` <-> `z`, `sh` <-> `s`, `ch` <-> `c`)
            if (settings.fuzzyRetroflex) {
                when {
                    syl.startsWith("zh") -> add("z" + syl.substring(2), -118.0)
                    syl.startsWith("ch") -> add("c" + syl.substring(2), -118.0)
                    syl.startsWith("sh") -> add("s" + syl.substring(2), -118.0)
                    syl.startsWith("z") -> add("zh" + syl.substring(1), -118.0)
                    syl.startsWith("c") -> add("ch" + syl.substring(1), -118.0)
                    syl.startsWith("s") -> add("sh" + syl.substring(1), -118.0)
                }
            }
            if (settings.fuzzyInitialNLFR) {
                when {
                    syl.startsWith("n") -> add("l" + syl.substring(1), -122.0)
                    syl.startsWith("l") -> {
                        add("n" + syl.substring(1), -122.0)
                        add("r" + syl.substring(1), -126.0)
                    }
                    syl.startsWith("r") -> add("l" + syl.substring(1), -126.0)
                    syl.startsWith("f") -> add("h" + syl.substring(1), -122.0)
                    syl.startsWith("h") -> add("f" + syl.substring(1), -122.0)
                }
            }
        }
        return out.entries.sortedByDescending { it.value }.map { it.key to it.value }
    }

    private fun expandTokenListFuzzy(
        tokens: List<String>,
        settings: PadKeySettings,
        maxCombos: Int = 16
    ): List<Pair<List<String>, Double>> {
        if (tokens.isEmpty()) return emptyList()
        if (!hasAnyFuzzy(settings)) return listOf(tokens to 0.0)

        var acc = listOf(emptyList<String>() to 0.0)
        for (tok in tokens) {
            val segs = PinyinSegmenter.segment(tok)
            // Expand each token as a whole syllable sequence into fuzzy token spellings
            var tokAcc = listOf("" to 0.0)
            for (seg in segs) {
                val alts = expandRadicalSyllable(seg, settings)
                val nextTok = LinkedHashMap<String, Double>(tokAcc.size * alts.size)
                for ((prefix, p1) in tokAcc) {
                    for ((alt, p2) in alts) {
                        val merged = prefix + alt
                        val pen = p1 + p2
                        if (pen < -620.0) continue
                        val prev = nextTok[merged]
                        if (prev == null || pen > prev) nextTok[merged] = pen
                    }
                }
                tokAcc = nextTok.entries
                    .sortedByDescending { it.value }
                    .take(10)
                    .map { it.key to it.value }
            }

            val next = ArrayList<Pair<List<String>, Double>>(acc.size * tokAcc.size)
            for ((listSoFar, p1) in acc) {
                for ((tokAlt, p2) in tokAcc) {
                    val pen = p1 + p2
                    if (pen < -620.0) continue
                    next.add((listSoFar + tokAlt) to pen)
                }
            }
            acc = next.sortedByDescending { it.second }.take(maxCombos)
        }
        return acc
    }

    private fun hasRenderableGlyph(ch: String, overrideChecker: ((String) -> Boolean)? = null): Boolean {
        val custom = overrideChecker ?: glyphChecker
        if (custom != null) return custom(ch)
        synchronized(glyphPaintLock) {
            if (!paintGlyphProbed) {
                paintGlyphAvailable = try { glyphPaint.hasGlyph("一") } catch (_: Throwable) { false }
                paintGlyphProbed = true
            }
            if (!paintGlyphAvailable) return true
            glyphLru[ch]?.let { return it }
            val ok = try { glyphPaint.hasGlyph(ch) } catch (_: Throwable) { true }
            glyphLru[ch] = ok
            return ok
        }
    }

    private fun rareExtPenalty(rec: RadicalRecord): Double = when {
        rec.char.length > 1 && rec.weight <= 2 -> if (rec.pinyin.isEmpty()) -105.0 else -75.0
        rec.char.length == 1 && rec.char[0] in '\u3400'..'\u4DBF' && rec.weight <= 2 -> -12.0
        else -> 0.0
    }

    private fun buildRadicalTokenVariants(
        rawRadical: String,
        settings: PadKeySettings
    ): List<Pair<List<String>, Double>> {
        val rawTokens = rawRadical.split(Regex("[\\s']+")).filter { it.isNotEmpty() }
        val noSpaces = rawTokens.joinToString("")
        if (noSpaces.isEmpty()) return emptyList()

        val variants = LinkedHashMap<List<String>, Double>(24)
        fun addVariant(toks: List<String>, pen: Double) {
            if (toks.isEmpty()) return
            val prev = variants[toks]
            if (prev == null || pen > prev) variants[toks] = pen
        }

        if (rawTokens.size >= 2) {
            addVariant(rawTokens, 0.0)
            val segExpanded = ArrayList<String>(rawTokens.size + 2)
            for (t in rawTokens) {
                val sh = expandNumericShorthand(t, settings.fuzzyRetroflex)
                val primary = sh.lastOrNull { it.second == 0.0 }?.first ?: t
                segExpanded.addAll(PinyinSegmenter.segment(primary))
            }
            addVariant(segExpanded, 0.0)
        }

        val shorthandList = expandNumericShorthand(noSpaces, settings.fuzzyRetroflex)
        for ((sv, basePen) in shorthandList) {
            addVariant(PinyinSegmenter.segment(sv), basePen)
        }
        numericRegex.matchEntire(noSpaces)?.let { m ->
            val count = m.groupValues[1].toInt()
            val radSegs = PinyinSegmenter.segment(m.groupValues[2])
            if (radSegs.size >= 2) {
                addVariant(List(count) { radSegs[0] } + radSegs.drop(1), 0.0)
            }
        }

        // Colloquial radical names (`sandianshui`->`shui`, `tishou`->`shou`, `caotou`->`cao`, ...)
        for ((toks, pen) in variants.entries.toList()) {
            if (pen >= -1.0) {
                RadicalComponentAliases.normalizeColloquial(toks)?.let { addVariant(it, pen - 8.0) }
            }
        }

        // Snapshot base + colloquial entries for fuzzy expansion before adding visual rewrites
        val fuzzySeeds = variants.entries.filter { it.value >= -10.0 }.map { it.key to it.value }

        // Lightweight visual-similarity & compound part equivalences (`xing`->`jiu+tong`, `lin`<->`mu+mu`, ...)
        for ((toks, pen) in variants.entries.toList()) {
            if (pen >= -20.0) RadicalComponentAliases.expandVisual(toks, pen, ::addVariant)
        }

        // Fuzzy component spellings (penalized more heavily than exact/visual matches)
        if (hasAnyFuzzy(settings)) {
            for ((seedToks, basePen) in fuzzySeeds) {
                if (seedToks.sumOf { it.length } <= 24) {
                    for ((fToks, fPen) in expandTokenListFuzzy(seedToks, settings, maxCombos = 10)) {
                        if (fPen < 0.0) addVariant(fToks, basePen + fPen)
                    }
                }
            }
        }

        return variants.entries.sortedByDescending { it.value }.map { it.key to it.value }
    }

    fun search(
        query: String,
        usageMap: Map<String, SymbolUsageEntity>,
        now: Long = System.currentTimeMillis(),
        maxResults: Int = 48,
        settings: PadKeySettings = settingsProvider(),
        glyphChecker: ((String) -> Boolean)? = null
    ): List<SymbolEntry> {
        if (!isLoaded) return emptyList()
        val src = backend ?: return emptyList()
        val trimmed = query.trim().lowercase()
        if (trimmed.isEmpty()) return emptyList()

        // 1. Check `u<部件>v<读音>` combined lookup syntax
        val combined = parseCombinedQuery(trimmed)
        if (combined != null) {
            if (combined.pinyinPart.isNotEmpty()) {
                return searchCombined(
                    src = src,
                    radicalPart = combined.radicalPart,
                    pinyinPart = combined.pinyinPart,
                    usageMap = usageMap,
                    now = now,
                    maxResults = maxResults,
                    settings = settings,
                    glyphCheckerOverride = glyphChecker
                )
            }
            return searchRadicalOnly(src, combined.radicalPart, usageMap, now, maxResults, settings, glyphChecker)
        }

        return searchRadicalOnly(src, trimmed, usageMap, now, maxResults, settings, glyphChecker)
    }

    private fun searchRadicalOnly(
        src: RadicalLookupSource,
        trimmed: String,
        usageMap: Map<String, SymbolUsageEntity>,
        now: Long,
        maxResults: Int,
        settings: PadKeySettings,
        glyphCheckerOverride: ((String) -> Boolean)?
    ): List<SymbolEntry> {
        val rawTokens = trimmed.split(Regex("[\\s']+")).filter { it.isNotEmpty() }
        val noSpaces = rawTokens.joinToString("")
        if (noSpaces.isEmpty()) return emptyList()

        val tokenVariants = buildRadicalTokenVariants(trimmed, settings)
        val bestByChar = HashMap<String, Pair<RadicalRecord, Double>>(64)

        fun consider(rec: RadicalRecord, baseScore: Double) {
            val usage = usageMap[rec.char]
            val frecency = if (usage != null) {
                SymbolRepository.frecencyScore(usage.useCount, usage.lastUsedAt, now)
            } else 0.0
            val total = baseScore + frecency * 60.0 + ln(rec.weight.toDouble() + 1.0) * 16.0 + rareExtPenalty(rec)
            val existing = bestByChar[rec.char]
            if (existing == null || total > existing.second) {
                bestByChar[rec.char] = rec to total
            }
        }

        // Phase 1: Exact compact hits
        val compactVariants = LinkedHashMap<String, Double>(tokenVariants.size + 2)
        fun addCompact(code: String, pen: Double) {
            if (code.isEmpty()) return
            val prev = compactVariants[code]
            if (prev == null || pen > prev) compactVariants[code] = pen
        }
        addCompact(noSpaces, 0.0)
        for ((toks, pen) in tokenVariants) addCompact(toks.joinToString(""), pen)
        for ((variant, pen) in compactVariants) {
            src.forEachExact(variant) { consider(it, 1000.0 + pen) }
        }

        // Phase 2: Inverted-index multi-part subsequence & unordered lookup (skip-first-part capable)
        for ((toks, pen) in tokenVariants) {
            if (pen < -40.0 && bestByChar.size >= maxResults / 2) continue
            if (toks.size >= 2) {
                var smallestPart: String? = null
                var smallestSize = Int.MAX_VALUE
                var allPartsIndexed = true
                for (t in toks) {
                    val sz = src.partCount(t)
                    if (sz == 0) {
                        allPartsIndexed = false
                        break
                    }
                    if (sz < smallestSize) {
                        smallestSize = sz
                        smallestPart = t
                    }
                }
                if (allPartsIndexed && smallestPart != null) {
                    val isNonFuzzy = pen >= -40.0
                    src.forEachPartAllTokens(
                        part = smallestPart,
                        tokens = toks,
                        maxScan = if (isNonFuzzy) 0 else 2500,
                        shouldStop = { bestByChar.size >= maxResults * 2 }
                    ) { rec ->
                        val extra = (rec.parts.size - toks.size).coerceAtMost(10)
                        when {
                            rec.parts.size == toks.size && rec.parts == toks -> consider(rec, 1000.0 + pen)
                            matchesExactPartsInOrder(rec.parts, toks) -> {
                                val base = if (rec.parts[0] == toks[0]) 920.0 - extra * 6.0 else 840.0 - extra * 3.0
                                consider(rec, base + pen)
                            }
                            isNonFuzzy && containsAllPartsMultiset(rec.parts, toks) -> {
                                consider(rec, 720.0 - extra * 3.0 + pen)
                            }
                        }
                    }
                } else if (pen >= -40.0) {
                    // Partial last syllable (e.g. `linh` -> `["lin", "h"]`)
                    var prefixSmallestPart: String? = null
                    var prefixSmallestSize = Int.MAX_VALUE
                    var prefixOk = true
                    for (i in 0 until toks.lastIndex) {
                        val sz = src.partCount(toks[i])
                        if (sz == 0) {
                            prefixOk = false
                            break
                        }
                        if (sz < prefixSmallestSize) {
                            prefixSmallestSize = sz
                            prefixSmallestPart = toks[i]
                        }
                    }
                    if (prefixOk && prefixSmallestPart != null) {
                        src.forEachPartTokensInOrder(
                            part = prefixSmallestPart,
                            tokens = toks,
                            maxScan = 3000,
                            shouldStop = { bestByChar.size >= maxResults * 2 }
                        ) { rec ->
                            val extra = (rec.parts.size - toks.size).coerceAtMost(10)
                            val base = if (rec.parts[0].startsWith(toks[0])) 760.0 - extra * 5.0 else 700.0 - extra * 5.0
                            consider(rec, base + pen)
                        }
                    }
                }
            } else if (toks.size == 1 && pen >= -40.0 && toks[0].length >= 2) {
                val singlePart = toks[0]
                if (src.partCount(singlePart) > 0 && bestByChar.size < maxResults * 2) {
                    src.forEachPartSingle(
                        part = singlePart,
                        maxScan = 2000,
                        shouldStop = { bestByChar.size >= maxResults * 2 }
                    ) { rec ->
                        val extra = (rec.parts.size - 1).coerceAtMost(8)
                        val base = if (rec.parts[0] == singlePart) 780.0 - extra * 8.0 else 640.0 - extra * 6.0
                        consider(rec, base + pen)
                    }
                }
            }
        }

        // Phase 3: Compact prefix hits (mid-syllable typing fallback)
        if (noSpaces.length >= 2) {
            val scannedBuckets = HashSet<String>(8)
            for ((variant, fPen) in compactVariants) {
                if (variant.length < 2 || (fPen < -40.0 && bestByChar.size >= maxResults / 2)) continue
                val p2 = variant.substring(0, 2)
                if (!scannedBuckets.add("$p2|$variant")) continue
                src.forEachPrefix2(
                    prefix2 = p2,
                    variant = variant,
                    maxScan = 4000,
                    shouldStop = { bestByChar.size >= maxResults * 2 }
                ) { rec ->
                    val exactnessPenalty = (rec.compactCode.length - variant.length).coerceAtMost(20)
                    consider(rec, 680.0 + fPen - exactnessPenalty * 4.0)
                }
            }
        } else {
            for ((sv, fPen) in expandRadicalSyllable(noSpaces, settings)) {
                src.forEachAllStartingWith(sv, { bestByChar.size >= maxResults * 2 }) {
                    consider(it, 620.0 + fPen)
                }
            }
        }

        return formatResults(bestByChar, maxResults, glyphCheckerOverride)
    }

    /**
     * Combined `u<部件>v<读音>` search:
     * Uses `plainPinyin` (~410 syllable buckets) to narrow candidate records by pronunciation first
     * (supporting exact, prefix, and fuzzy pronunciation), then filters & ranks by radical component
     * matching (exact full code, ordered multi-parts, unordered multi-parts, single part, or prefix).
     */
    private fun searchCombined(
        src: RadicalLookupSource,
        radicalPart: String,
        pinyinPart: String,
        usageMap: Map<String, SymbolUsageEntity>,
        now: Long,
        maxResults: Int,
        settings: PadKeySettings,
        glyphCheckerOverride: ((String) -> Boolean)?
    ): List<SymbolEntry> {
        val cleanPy = pinyinPart.replace("'", "").replace(" ", "")
        if (cleanPy.isEmpty()) return emptyList()

        val pyQueries = expandRadicalSyllable(cleanPy, settings)
        val radicalTokenSets = buildRadicalTokenVariants(radicalPart, settings)
        if (radicalTokenSets.isEmpty()) return emptyList()

        val radMatchers = radicalTokenSets.map { (toks, pen) ->
            Triple(toks, toks.joinToString(""), pen)
        }

        val bestByChar = HashMap<String, Pair<RadicalRecord, Double>>(64)

        fun scoreRadicalMatch(rec: RadicalRecord): Double {
            var best = Double.NEGATIVE_INFINITY
            for ((toks, compact, radPen) in radMatchers) {
                val base = when {
                    rec.compactCode == compact -> 640.0
                    toks.size == 1 -> {
                        val t = toks[0]
                        val firstExact = rec.parts.firstOrNull() == t
                        when {
                            firstExact -> 500.0 - (rec.parts.size - 1).coerceAtLeast(0) * 12.0
                            rec.parts.any { it == t } -> 450.0 - (rec.parts.size - 1).coerceAtLeast(0) * 10.0
                            rec.compactCode.startsWith(t) -> 360.0
                            rec.parts.any { it.startsWith(t) } -> 300.0
                            else -> Double.NEGATIVE_INFINITY
                        }
                    }
                    matchesExactPartsInOrder(rec.parts, toks) -> 560.0 - (rec.parts.size - toks.size).coerceAtLeast(0) * 10.0
                    matchesTokensInOrder(rec.parts, toks) -> 480.0 - (rec.parts.size - toks.size).coerceAtLeast(0) * 10.0
                    radPen >= -40.0 && containsAllPartsMultiset(rec.parts, toks) -> 430.0 - (rec.parts.size - toks.size).coerceAtLeast(0) * 10.0
                    rec.compactCode.startsWith(compact) -> 380.0
                    else -> Double.NEGATIVE_INFINITY
                }
                if (base > Double.NEGATIVE_INFINITY) {
                    val s = base + radPen
                    if (s > best) best = s
                }
            }
            return best
        }

        fun evaluateRecord(rec: RadicalRecord, pyScore: Double) {
            val radScore = scoreRadicalMatch(rec)
            if (radScore <= Double.NEGATIVE_INFINITY) return
            val usage = usageMap[rec.char]
            val frecency = if (usage != null) {
                SymbolRepository.frecencyScore(usage.useCount, usage.lastUsedAt, now)
            } else 0.0
            val total = pyScore + radScore + frecency * 60.0 + ln(rec.weight.toDouble() + 1.0) * 14.0 + rareExtPenalty(rec)
            val existing = bestByChar[rec.char]
            if (existing == null || total > existing.second) {
                bestByChar[rec.char] = rec to total
            }
        }

        val visitedPinyins = HashSet<String>(16)
        for ((py, pyPen) in pyQueries) {
            if (visitedPinyins.add(py)) {
                val score = 520.0 + pyPen
                src.forEachPlainPinyin(py) { evaluateRecord(it, score) }
            }
        }

        for ((py, pyPen) in pyQueries) {
            if (pyPen < -250.0 && bestByChar.size >= maxResults) continue
            for (key in src.plainPinyinKeysWithPrefix(py)) {
                if (key.length > py.length && visitedPinyins.add(key)) {
                    val lenPen = (key.length - py.length).coerceAtMost(6) * 18.0
                    val score = 340.0 + pyPen - lenPen
                    src.forEachPlainPinyin(key) { evaluateRecord(it, score) }
                }
            }
        }

        return formatResults(bestByChar, maxResults, glyphCheckerOverride)
    }

    private fun formatResults(
        bestByChar: HashMap<String, Pair<RadicalRecord, Double>>,
        maxResults: Int,
        glyphCheckerOverride: ((String) -> Boolean)?
    ): List<SymbolEntry> {
        val sorted = bestByChar.values.sortedByDescending { it.second }
        val renderable = ArrayList<RadicalRecord>(minOf(maxResults, sorted.size))
        val unrenderable = ArrayList<RadicalRecord>(8)
        for ((rec, _) in sorted) {
            if (hasRenderableGlyph(rec.char, glyphCheckerOverride)) {
                renderable.add(rec)
                if (renderable.size >= maxResults) break
            } else if (unrenderable.size < maxResults) {
                unrenderable.add(rec)
            }
        }
        val selected = if (renderable.size >= 6) renderable else (renderable + unrenderable).take(maxResults)
        return selected.map { rec ->
            SymbolEntry(
                symbol = rec.char,
                name = rec.displayCode,
                category = SymbolRepository.CAT_RADICAL,
                aliases = emptyList(),
                radicals = rec.parts,
                pinyin = rec.pinyin
            )
        }
    }

    private fun containsAllPartsMultiset(parts: List<String>, tokens: List<String>): Boolean {
        if (tokens.size > parts.size) return false
        if (tokens.size == 2) {
            val t0 = tokens[0]
            val t1 = tokens[1]
            if (t0 == t1) {
                var count = 0
                for (p in parts) {
                    if (p == t0 && ++count >= 2) return true
                }
                return false
            }
            var has0 = false
            var has1 = false
            for (p in parts) {
                if (!has0 && p == t0) has0 = true
                else if (!has1 && p == t1) has1 = true
                if (has0 && has1) return true
            }
            return false
        }
        val used = BooleanArray(parts.size)
        for (tok in tokens) {
            var found = false
            for (i in parts.indices) {
                if (!used[i] && parts[i] == tok) {
                    used[i] = true
                    found = true
                    break
                }
            }
            if (!found) return false
        }
        return true
    }

    private fun matchesExactPartsInOrder(parts: List<String>, tokens: List<String>): Boolean {
        if (tokens.size > parts.size) return false
        var pIdx = 0
        for (token in tokens) {
            while (pIdx < parts.size && parts[pIdx] != token) {
                pIdx++
            }
            if (pIdx >= parts.size) return false
            pIdx++
        }
        return true
    }

    companion object {
        private const val TAG = "PadKeyExtDict"
        private const val ASSET_NAME = "radical_pinyin.bin"
        private const val CACHE_DIR_NAME = "radical_dict_cache"
        private val numericRegex = Regex("^([234])([a-z]+)$")
        private val prefixNumRegex = Regex("^(shuang|san|shan|si|shi)([a-z]+)$")

        fun fromGzipStream(inputStream: InputStream): RadicalDictIndex =
            RadicalDictIndex().apply { loadFromGzipStream(inputStream) }

        fun fromLines(lines: Sequence<String>): RadicalDictIndex =
            RadicalDictIndex().apply { loadFromLines(lines) }

        fun parseCombinedQuery(rawQuery: String): CombinedRadicalQuery? =
            com.padkeyext.AppContainer.current.radicalDictIndex.parseCombinedQuery(rawQuery)

        internal fun extractPlainPinyins(tonePinyin: String): List<String> =
            RadicalDictCkrdCodec.extractPlainPinyins(tonePinyin)

        internal fun matchesTokensInOrder(parts: List<String>, tokens: List<String>): Boolean {
            if (tokens.size > parts.size) return false
            var pIdx = 0
            for (token in tokens) {
                while (pIdx < parts.size && !parts[pIdx].startsWith(token)) {
                    pIdx++
                }
                if (pIdx >= parts.size) return false
                pIdx++
            }
            return true
        }
    }
}
