package com.padkeyext.data.symbol

/**
 * Unified read-only lookup abstraction shared by [RadicalDictCkrdCodec.MappedRadicalDict]
 * (zero-GC `mmap` runtime path) and [InMemoryRadicalDict] (pure-JVM test & I/O fallback path).
 */
internal interface RadicalLookupSource {
    val recordCount: Int
    val charToPinyinCount: Int
    val plainPinyinCount: Int
    fun lookupPinyin(ch: String): String
    fun partCount(part: String): Int
    fun plainPinyinKeysWithPrefix(prefix: String): List<String>
    fun forEachExact(compactCode: String, action: (RadicalRecord) -> Unit)
    fun forEachPlainPinyin(plainPinyin: String, action: (RadicalRecord) -> Unit)
    fun forEachPartAllTokens(part: String, tokens: List<String>, maxScan: Int, shouldStop: () -> Boolean, action: (RadicalRecord) -> Unit)
    fun forEachPartTokensInOrder(part: String, tokens: List<String>, maxScan: Int, shouldStop: () -> Boolean, action: (RadicalRecord) -> Unit)
    fun forEachPartSingle(part: String, maxScan: Int, shouldStop: () -> Boolean, action: (RadicalRecord) -> Unit)
    fun forEachPrefix2(prefix2: String, variant: String, maxScan: Int, shouldStop: () -> Boolean, action: (RadicalRecord) -> Unit)
    fun forEachAllStartingWith(prefix: String, shouldStop: () -> Boolean, action: (RadicalRecord) -> Unit)
}

/**
 * In-memory fallback index used by pure-JVM tests (`loadFromGzipStreamForTest` /
 * `loadFromLinesForTest`) and as graceful degradation if `CKRD v1` cache compilation fails.
 */
internal class InMemoryRadicalDict(
    private val records: List<RadicalRecord>,
    private val exactMap: Map<String, List<RadicalRecord>>,
    private val prefix2Map: Map<String, List<RadicalRecord>>,
    private val partToRecords: Map<String, List<RadicalRecord>>,
    private val charToPinyin: Map<String, String>,
    private val plainPinyinMap: Map<String, List<RadicalRecord>>
) : RadicalLookupSource {

    override val recordCount: Int get() = records.size
    override val charToPinyinCount: Int get() = charToPinyin.size
    override val plainPinyinCount: Int get() = plainPinyinMap.size

    override fun lookupPinyin(ch: String): String = charToPinyin[ch].orEmpty()

    override fun partCount(part: String): Int = partToRecords[part]?.size ?: 0

    override fun plainPinyinKeysWithPrefix(prefix: String): List<String> =
        plainPinyinMap.keys.filter { it.startsWith(prefix) }

    override fun forEachExact(compactCode: String, action: (RadicalRecord) -> Unit) {
        exactMap[compactCode]?.forEach(action)
    }

    override fun forEachPlainPinyin(plainPinyin: String, action: (RadicalRecord) -> Unit) {
        plainPinyinMap[plainPinyin]?.forEach(action)
    }

    override fun forEachPartAllTokens(
        part: String, tokens: List<String>, maxScan: Int, shouldStop: () -> Boolean, action: (RadicalRecord) -> Unit
    ) {
        var scanned = 0
        for (rec in partToRecords[part] ?: return) {
            if (rec.parts.size < tokens.size) continue
            action(rec)
            if (maxScan > 0 && ++scanned >= maxScan && shouldStop()) break
        }
    }

    override fun forEachPartTokensInOrder(
        part: String, tokens: List<String>, maxScan: Int, shouldStop: () -> Boolean, action: (RadicalRecord) -> Unit
    ) {
        var scanned = 0
        for (rec in partToRecords[part] ?: return) {
            if (rec.parts.size >= tokens.size && RadicalDictIndex.matchesTokensInOrder(rec.parts, tokens)) {
                action(rec)
            }
            if (++scanned >= maxScan && shouldStop()) break
        }
    }

    override fun forEachPartSingle(
        part: String, maxScan: Int, shouldStop: () -> Boolean, action: (RadicalRecord) -> Unit
    ) {
        var scanned = 0
        for (rec in partToRecords[part] ?: return) {
            action(rec)
            if (++scanned >= maxScan && shouldStop()) break
        }
    }

    override fun forEachPrefix2(
        prefix2: String, variant: String, maxScan: Int, shouldStop: () -> Boolean, action: (RadicalRecord) -> Unit
    ) {
        var scanned = 0
        for (rec in prefix2Map[prefix2] ?: return) {
            if (rec.compactCode.startsWith(variant)) action(rec)
            if (++scanned >= maxScan && shouldStop()) break
        }
    }

    override fun forEachAllStartingWith(prefix: String, shouldStop: () -> Boolean, action: (RadicalRecord) -> Unit) {
        for (rec in records) {
            if (rec.compactCode.startsWith(prefix)) {
                action(rec)
                if (shouldStop()) break
            }
        }
    }

    companion object {
        fun buildFromLines(lines: Sequence<String>): InMemoryRadicalDict {
            val loadedRecords = ArrayList<RadicalRecord>(135_000)
            val exact = HashMap<String, MutableList<RadicalRecord>>(65_536)
            val prefix2 = HashMap<String, MutableList<RadicalRecord>>(1024)
            val byPart = HashMap<String, MutableList<RadicalRecord>>(512)
            val pinyinLookup = HashMap<String, String>(32_768)
            val byPlainPinyin = HashMap<String, MutableList<RadicalRecord>>(512)
            val plainCache = HashMap<String, List<String>>(32_768)
            val seenParts = HashSet<String>(16)

            for (line in lines) {
                val cols = line.split('\t')
                if (cols.size < 2) continue
                val ch = cols[0]
                val code = cols[1]
                val weight = cols.getOrNull(2)?.toIntOrNull() ?: 1
                val pinyin = cols.getOrNull(3).orEmpty()
                if (pinyin.isNotEmpty() && !pinyinLookup.containsKey(ch)) {
                    pinyinLookup[ch] = pinyin
                }
                val parts = code.split('\'').filter { it.isNotEmpty() }
                val compact = parts.joinToString("")
                if (compact.isEmpty()) continue

                val rec = RadicalRecord(
                    char = ch,
                    displayCode = parts.joinToString("·"),
                    compactCode = compact,
                    parts = parts,
                    weight = weight,
                    pinyin = pinyin
                )
                loadedRecords.add(rec)
                exact.getOrPut(compact) { ArrayList(4) }.add(rec)
                if (compact.length >= 2) {
                    prefix2.getOrPut(compact.substring(0, 2)) { ArrayList(64) }.add(rec)
                }
                when (parts.size) {
                    1 -> byPart.getOrPut(parts[0]) { ArrayList(32) }.add(rec)
                    2 -> {
                        byPart.getOrPut(parts[0]) { ArrayList(32) }.add(rec)
                        if (parts[1] != parts[0]) byPart.getOrPut(parts[1]) { ArrayList(32) }.add(rec)
                    }
                    else -> {
                        seenParts.clear()
                        for (p in parts) if (seenParts.add(p)) byPart.getOrPut(p) { ArrayList(32) }.add(rec)
                    }
                }
                if (pinyin.isNotEmpty()) {
                    val plainList = plainCache.getOrPut(pinyin) { RadicalDictCkrdCodec.extractPlainPinyins(pinyin) }
                    for (py in plainList) byPlainPinyin.getOrPut(py) { ArrayList(32) }.add(rec)
                }
            }

            return InMemoryRadicalDict(loadedRecords, exact, prefix2, byPart, pinyinLookup, byPlainPinyin)
        }
    }
}
