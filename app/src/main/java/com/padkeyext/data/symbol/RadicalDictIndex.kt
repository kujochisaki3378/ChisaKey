package com.padkeyext.data.symbol

import android.content.Context
import android.util.Log
import com.padkeyext.data.db.SymbolUsageEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.BufferedReader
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

/**
 * In-memory index over the Rime radical_pinyin dictionary (~132K entries with tone-marked pinyin).
 * Bucketed by exact compact code and 2-char prefix for <5ms lookup on every keystroke.
 */
object RadicalDictIndex {

    private const val TAG = "PadKeyExtDict"
    private const val ASSET_NAME = "radical_pinyin.bin"

    private val loadLock = Any()

    @Volatile
    private var isLoaded = false

    @Volatile
    private var records: List<RadicalRecord> = emptyList()

    @Volatile
    private var exactMap: Map<String, List<RadicalRecord>> = emptyMap()

    @Volatile
    private var prefix2Map: Map<String, List<RadicalRecord>> = emptyMap()

    @Volatile
    private var charToPinyin: Map<String, String> = emptyMap()

    private val _loadedCount = MutableStateFlow(0)
    val loadedCount: StateFlow<Int> = _loadedCount.asStateFlow()

    private val numericRegex = Regex("^([234])([a-z]+)$")
    private val prefixNumRegex = Regex("^(shuang|san|si)([a-z]+)$")

    suspend fun ensureLoaded(context: Context) {
        if (isLoaded) return
        withContext(Dispatchers.IO) {
            synchronized(loadLock) {
                if (isLoaded) return@synchronized
                val startMs = System.currentTimeMillis()
                val loadedRecords = ArrayList<RadicalRecord>(135_000)
                val exact = HashMap<String, MutableList<RadicalRecord>>(65_536)
                val prefix2 = HashMap<String, MutableList<RadicalRecord>>(1024)
                val pinyinLookup = HashMap<String, String>(32_768)

                try {
                    context.assets.open(ASSET_NAME).use { raw ->
                        GZIPInputStream(raw).use { gz ->
                            BufferedReader(InputStreamReader(gz, Charsets.UTF_8)).use { reader ->
                                var line = reader.readLine()
                                while (line != null) {
                                    val cols = line.split('\t')
                                    if (cols.size >= 2) {
                                        val ch = cols[0]
                                        val code = cols[1]
                                        val weight = cols.getOrNull(2)?.toIntOrNull() ?: 1
                                        val pinyin = cols.getOrNull(3).orEmpty()
                                        if (pinyin.isNotEmpty() && !pinyinLookup.containsKey(ch)) {
                                            pinyinLookup[ch] = pinyin
                                        }
                                        val parts = code.split('\'').filter { it.isNotEmpty() }
                                        val compact = parts.joinToString("")
                                        if (compact.isNotEmpty()) {
                                            val display = parts.joinToString("·")
                                            val rec = RadicalRecord(
                                                char = ch,
                                                displayCode = display,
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
                                        }
                                    }
                                    line = reader.readLine()
                                }
                            }
                        }
                    }

                    records = loadedRecords
                    exactMap = exact
                    prefix2Map = prefix2
                    charToPinyin = pinyinLookup
                    _loadedCount.value = loadedRecords.size
                    isLoaded = true
                    val elapsed = System.currentTimeMillis() - startMs
                    Log.i(TAG, "Loaded ${loadedRecords.size} radical entries (${pinyinLookup.size} chars w/ pinyin) in ${elapsed}ms")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to load $ASSET_NAME", e)
                }
            }
        }
    }

    fun lookupPinyin(ch: String): String = charToPinyin[ch].orEmpty()

    fun expandNumericShorthand(rawNoSpace: String): List<String> {
        val out = LinkedHashSet<String>(3)
        out.add(rawNoSpace)

        numericRegex.matchEntire(rawNoSpace)?.let { m ->
            val count = m.groupValues[1].toInt()
            val rad = m.groupValues[2]
            out.add(rad.repeat(count))
        }

        prefixNumRegex.matchEntire(rawNoSpace)?.let { m ->
            val count = when (m.groupValues[1]) {
                "shuang" -> 2
                "san" -> 3
                "si" -> 4
                else -> 1
            }
            val rad = m.groupValues[2]
            if (count > 1) out.add(rad.repeat(count))
        }

        return out.toList()
    }

    fun search(
        query: String,
        usageMap: Map<String, SymbolUsageEntity>,
        now: Long = System.currentTimeMillis(),
        maxResults: Int = 48
    ): List<SymbolEntry> {
        if (!isLoaded) return emptyList()
        val trimmed = query.trim().lowercase()
        if (trimmed.isEmpty()) return emptyList()

        val tokens = trimmed.split(Regex("[\\s']+")).filter { it.isNotEmpty() }
        val noSpaces = tokens.joinToString("")
        if (noSpaces.isEmpty()) return emptyList()

        val variants = expandNumericShorthand(noSpaces)
        val bestByChar = HashMap<String, Pair<RadicalRecord, Double>>(64)

        fun consider(rec: RadicalRecord, baseScore: Double) {
            val usage = usageMap[rec.char]
            val frecency = if (usage != null) {
                SymbolRepository.frecencyScore(usage.useCount, usage.lastUsedAt, now)
            } else 0.0
            val total = baseScore + frecency * 60.0 + ln(rec.weight.toDouble() + 1.0) * 8.0
            val existing = bestByChar[rec.char]
            if (existing == null || total > existing.second) {
                bestByChar[rec.char] = rec to total
            }
        }

        for (variant in variants) {
            exactMap[variant]?.forEach { rec ->
                consider(rec, 1000.0)
            }
        }

        if (noSpaces.length >= 2) {
            for (variant in variants) {
                if (variant.length < 2) continue
                val bucket = prefix2Map[variant.substring(0, 2)] ?: continue
                var scanned = 0
                for (rec in bucket) {
                    if (tokens.size >= 2 && variant == noSpaces) {
                        if (matchesTokensInOrder(rec.parts, tokens)) {
                            consider(rec, if (rec.parts.size == tokens.size) 860.0 else 760.0)
                        }
                    } else if (rec.compactCode.startsWith(variant)) {
                        val exactnessPenalty = (rec.compactCode.length - variant.length).coerceAtMost(20)
                        consider(rec, 680.0 - exactnessPenalty * 4.0)
                    }
                    scanned++
                    if (scanned >= 4000 && bestByChar.size >= maxResults * 2) break
                }
            }
        } else {
            for (rec in records) {
                if (rec.compactCode.startsWith(noSpaces)) {
                    consider(rec, 620.0)
                    if (bestByChar.size >= maxResults) break
                }
            }
        }

        return bestByChar.values
            .sortedByDescending { it.second }
            .take(maxResults)
            .map { (rec, _) ->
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

    private fun matchesTokensInOrder(parts: List<String>, tokens: List<String>): Boolean {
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
