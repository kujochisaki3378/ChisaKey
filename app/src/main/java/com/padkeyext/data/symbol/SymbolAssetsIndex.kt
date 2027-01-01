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
import java.io.InputStream
import java.io.InputStreamReader
import java.util.zip.GZIPInputStream

/**
 * In-memory index over gzipped assets/emoji_dict.bin and assets/kaomoji_dict.bin.
 */
class SymbolAssetsIndex(
    private val customLexiconStoreProvider: () -> CustomLexiconStore = {
        com.padkeyext.AppContainer.current.customLexiconStore
    }
) {

    private val customLexiconStore: CustomLexiconStore get() = customLexiconStoreProvider()

    private val loadLock = Any()

    @Volatile
    private var emojiLoaded = false

    @Volatile
    private var kaomojiLoaded = false

    @Volatile
    private var baseEmojiEntries: List<SymbolEntry> = emptyList()

    @Volatile
    private var baseKaomojiEntries: List<SymbolEntry> = emptyList()

    @Volatile
    private var extEmojiEntries: List<SymbolEntry> = emptyList()

    @Volatile
    private var extKaomojiEntries: List<SymbolEntry> = emptyList()

    @Volatile
    var emojiEntries: List<SymbolEntry> = emptyList()
        private set

    @Volatile
    var kaomojiEntries: List<SymbolEntry> = emptyList()
        private set

    @Volatile
    private var bySymbolMap: Map<String, SymbolEntry> = emptyMap()

    @Volatile
    private var pinyinToEmojiMap: Map<String, List<SymbolEntry>> = emptyMap()

    @Volatile
    private var pinyinToKaomojiMap: Map<String, List<SymbolEntry>> = emptyMap()

    private val shortEmojiAliases: Set<String> = setOf(
        "ye", "ok", "ku", "nu", "tu", "yu", "ai", "ha", "wa", "bi", "qi"
    )

    private val _emojiCount = MutableStateFlow(0)
    val emojiCount: StateFlow<Int> = _emojiCount.asStateFlow()

    private val _kaomojiCount = MutableStateFlow(0)
    val kaomojiCount: StateFlow<Int> = _kaomojiCount.asStateFlow()

    private val preferredPinyinEmojis: Map<String, String> = mapOf(
        "kaixin" to "😊",
        "xiaolian" to "😊",
        "xiaoku" to "😂",
        "weixiao" to "🙂",
        "goutou" to "🐶",
        "duihao" to "✅",
        "cuohao" to "❌",
        "aixin" to "❤️",
        "jiayou" to "💪",
        "dianzan" to "👍",
        "zan" to "👍",
        "daku" to "😭"
    )

    suspend fun ensureLoaded(context: Context) {
        if (emojiLoaded && kaomojiLoaded) return
        withContext(Dispatchers.IO) {
            synchronized(loadLock) {
                if (!emojiLoaded) {
                    try {
                        val count = context.assets.open(EMOJI_ASSET).use { loadEmojiFromStreamInternal(it) }
                        _emojiCount.value = count
                        Log.i(TAG, "Loaded $count emoji entries")
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to load $EMOJI_ASSET", e)
                    }
                }
                if (!kaomojiLoaded) {
                    try {
                        val count = context.assets.open(KAOMOJI_ASSET).use { loadKaomojiFromStreamInternal(it) }
                        _kaomojiCount.value = count
                        Log.i(TAG, "Loaded $count kaomoji entries")
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to load $KAOMOJI_ASSET", e)
                    }
                }
            }
        }
    }

    fun loadEmojiFromStream(inputStream: InputStream): Int = synchronized(loadLock) {
        val count = loadEmojiFromStreamInternal(inputStream)
        _emojiCount.value = count
        count
    }

    fun loadKaomojiFromStream(inputStream: InputStream): Int = synchronized(loadLock) {
        val count = loadKaomojiFromStreamInternal(inputStream)
        _kaomojiCount.value = count
        count
    }

    fun setExternalPackEntries(extraEmojis: List<SymbolEntry>, extraKaomojis: List<SymbolEntry>) {
        synchronized(loadLock) {
            extEmojiEntries = extraEmojis
            extKaomojiEntries = extraKaomojis
            rebuildCombinedEntriesLocked()
        }
    }

    private fun rebuildCombinedEntriesLocked() {
        val mergedEmoji = ArrayList<SymbolEntry>(baseEmojiEntries.size + extEmojiEntries.size)
        val emojiIdxBySym = HashMap<String, Int>(baseEmojiEntries.size + extEmojiEntries.size + 16)
        for (e in baseEmojiEntries) {
            emojiIdxBySym[e.symbol] = mergedEmoji.size
            mergedEmoji.add(e)
        }
        for (ext in extEmojiEntries) {
            val existingIdx = emojiIdxBySym[ext.symbol]
            if (existingIdx != null) {
                val base = mergedEmoji[existingIdx]
                val combinedAliases = (base.aliases + ext.aliases).distinct()
                mergedEmoji[existingIdx] = base.copy(aliases = combinedAliases)
            } else {
                emojiIdxBySym[ext.symbol] = mergedEmoji.size
                mergedEmoji.add(ext)
            }
        }
        emojiEntries = mergedEmoji
        _emojiCount.value = mergedEmoji.size

        val mergedKaomoji = ArrayList<SymbolEntry>(baseKaomojiEntries.size + extKaomojiEntries.size)
        val seenK = HashSet<String>(baseKaomojiEntries.size + extKaomojiEntries.size + 16)
        for (k in baseKaomojiEntries) {
            if (seenK.add(k.symbol)) mergedKaomoji.add(k)
        }
        for (k in extKaomojiEntries) {
            if (seenK.add(k.symbol)) mergedKaomoji.add(k)
        }
        kaomojiEntries = mergedKaomoji
        _kaomojiCount.value = mergedKaomoji.size

        rebuildLookupMaps()
    }

    private fun loadEmojiFromStreamInternal(raw: InputStream): Int {
        val list = ArrayList<SymbolEntry>(1700)
        GZIPInputStream(raw).use { gz ->
            BufferedReader(InputStreamReader(gz, Charsets.UTF_8)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    val cols = line.split('\t')
                    if (cols.size >= 2) {
                        val emoji = cols[0].trim()
                        val name = cols[1].trim()
                        val aliases = cols.getOrNull(2)
                            ?.split(',')
                            ?.map { it.trim().lowercase() }
                            ?.filter { it.isNotEmpty() }
                            ?: emptyList()
                        val group = cols.getOrNull(3)?.trim().orEmpty()
                        if (emoji.isNotEmpty()) {
                            list.add(
                                SymbolEntry(
                                    symbol = emoji,
                                    name = name.ifEmpty { emoji },
                                    category = SymbolRepository.CAT_EMOJI,
                                    aliases = aliases,
                                    emojiGroup = group
                                )
                            )
                        }
                    }
                    line = reader.readLine()
                }
            }
        }
        baseEmojiEntries = list
        emojiLoaded = true
        rebuildCombinedEntriesLocked()
        return emojiEntries.size
    }

    private fun loadKaomojiFromStreamInternal(raw: InputStream): Int {
        val list = ArrayList<SymbolEntry>(220)
        GZIPInputStream(raw).use { gz ->
            BufferedReader(InputStreamReader(gz, Charsets.UTF_8)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    val cols = line.split('\t')
                    if (cols.size >= 2) {
                        val value = unescapeValue(cols[0])
                        val label = cols[1].trim()
                        val aliases = cols.getOrNull(2)
                            ?.split(',')
                            ?.map { it.trim().lowercase() }
                            ?.filter { it.isNotEmpty() }
                            ?: emptyList()
                        if (value.isNotEmpty()) {
                            list.add(
                                SymbolEntry(
                                    symbol = value,
                                    name = label.ifEmpty { value.lineSequence().firstOrNull().orEmpty() },
                                    category = SymbolRepository.CAT_KAOMOJI,
                                    aliases = aliases
                                )
                            )
                        }
                    }
                    line = reader.readLine()
                }
            }
        }
        baseKaomojiEntries = list
        kaomojiLoaded = true
        rebuildCombinedEntriesLocked()
        return kaomojiEntries.size
    }

    private fun rebuildLookupMaps() {
        val symMap = HashMap<String, SymbolEntry>(emojiEntries.size + kaomojiEntries.size + 16)
        for (e in emojiEntries) symMap[e.symbol] = e
        for (k in kaomojiEntries) symMap.putIfAbsent(k.symbol, k)
        bySymbolMap = symMap

        val pyEmojiLists = HashMap<String, MutableList<SymbolEntry>>(emojiEntries.size * 2)
        fun addEmojiAlias(alias: String, entry: SymbolEntry) {
            val bucket = pyEmojiLists.getOrPut(alias) { ArrayList(3) }
            if (bucket.none { it.symbol == entry.symbol } && bucket.size < 6) {
                bucket.add(entry)
            }
        }
        // Preferred defaults always lead their alias bucket while preserving secondary matches (e.g. yezi -> 🥥 & 🍃).
        for ((py, sym) in preferredPinyinEmojis) {
            symMap[sym]?.let { addEmojiAlias(py, it) }
        }
        for (e in emojiEntries) {
            val primaryAlias = e.aliases.firstOrNull()
            if (primaryAlias != null &&
                (primaryAlias.length >= 3 || primaryAlias in shortEmojiAliases) &&
                primaryAlias.all { it in 'a'..'z' }
            ) {
                addEmojiAlias(primaryAlias, e)
            }
        }
        for (e in emojiEntries) {
            for (alias in e.aliases) {
                if ((alias.length >= 3 || alias in shortEmojiAliases) && alias.all { it in 'a'..'z' }) {
                    addEmojiAlias(alias, e)
                }
            }
        }
        pinyinToEmojiMap = pyEmojiLists

        val pyKaomojiLists = HashMap<String, MutableList<SymbolEntry>>(kaomojiEntries.size * 2)
        fun addKaomojiAlias(alias: String, entry: SymbolEntry) {
            val bucket = pyKaomojiLists.getOrPut(alias) { ArrayList(3) }
            if (bucket.none { it.symbol == entry.symbol } && bucket.size < 4) {
                bucket.add(entry)
            }
        }
        for (k in kaomojiEntries) {
            val primaryAlias = k.aliases.firstOrNull()
            if (primaryAlias != null && primaryAlias.length >= 3 && primaryAlias.all { it in 'a'..'z' }) {
                addKaomojiAlias(primaryAlias, k)
            }
        }
        for (k in kaomojiEntries) {
            for (alias in k.aliases) {
                if (alias.length >= 3 && alias.all { it in 'a'..'z' }) {
                    addKaomojiAlias(alias, k)
                }
            }
        }
        pinyinToKaomojiMap = pyKaomojiLists
    }

    private fun unescapeValue(raw: String): String {
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '\\' && i + 1 < raw.length) {
                when (val next = raw[i + 1]) {
                    'n' -> { sb.append('\n'); i += 2 }
                    't' -> { sb.append('\t'); i += 2 }
                    '\\' -> { sb.append('\\'); i += 2 }
                    else -> { sb.append(c).append(next); i += 2 }
                }
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    fun lookupBySymbol(symbol: String): SymbolEntry? {
        customLexiconStore.customEmojis.value.firstOrNull { it.symbol == symbol }?.let {
            return SymbolEntry(it.symbol, it.name, SymbolRepository.CAT_EMOJI, it.triggers, emojiGroup = "custom")
        }
        return bySymbolMap[symbol]
    }

    fun matchEmojiForPinyin(cleanPinyin: String): SymbolEntry? =
        matchEmojisForPinyin(cleanPinyin, limit = 1).firstOrNull()

    fun matchEmojisForPinyin(cleanPinyin: String, limit: Int = 3): List<SymbolEntry> {
        if (cleanPinyin.length < 2 || limit <= 0) return emptyList()
        val low = cleanPinyin.lowercase()
        val out = ArrayList<SymbolEntry>(limit)
        val seen = HashSet<String>(limit * 2)
        for (custom in customLexiconStore.matchCustomEmojisForPinyin(low, limit)) {
            if (seen.add(custom.symbol)) {
                out.add(custom)
                if (out.size >= limit) return out
            }
        }
        val hidden = customLexiconStore.hiddenEmojis.value
        val builtIns = pinyinToEmojiMap[low].orEmpty()
        for (entry in builtIns) {
            if (entry.symbol !in hidden && seen.add(entry.symbol)) {
                out.add(entry)
                if (out.size >= limit) break
            }
        }
        return out
    }

    fun matchKaomojisForPinyin(cleanPinyin: String, limit: Int = 2): List<SymbolEntry> {
        if (cleanPinyin.length < 2 || limit <= 0) return emptyList()
        val low = cleanPinyin.lowercase()
        val out = ArrayList<SymbolEntry>(limit)
        val seen = HashSet<String>(limit * 2)
        for (custom in customLexiconStore.matchCustomKaomojisForPinyin(low, limit)) {
            if (seen.add(custom.symbol)) {
                out.add(custom)
                if (out.size >= limit) return out
            }
        }
        val hidden = customLexiconStore.hiddenKaomojis.value
        val builtIns = pinyinToKaomojiMap[low].orEmpty()
        for (entry in builtIns) {
            if (entry.symbol !in hidden && seen.add(entry.symbol)) {
                out.add(entry)
                if (out.size >= limit) break
            }
        }
        return out
    }

    fun searchEmoji(
        query: String,
        usageMap: Map<String, SymbolUsageEntity>,
        now: Long = System.currentTimeMillis(),
        limit: Int = 24,
        compactLayout: com.padkeyext.data.prefs.ChineseKeyLayout = com.padkeyext.data.prefs.ChineseKeyLayout.QWERTY_26
    ): List<SymbolEntry> {
        val merged = customLexiconStore.mergeEmojiEntries(emojiEntries)
        return searchEntries(merged, query, usageMap, now, limit, compactLayout)
    }

    fun searchKaomoji(
        query: String,
        usageMap: Map<String, SymbolUsageEntity>,
        now: Long = System.currentTimeMillis(),
        limit: Int = 24,
        compactLayout: com.padkeyext.data.prefs.ChineseKeyLayout = com.padkeyext.data.prefs.ChineseKeyLayout.QWERTY_26
    ): List<SymbolEntry> {
        val merged = customLexiconStore.mergeKaomojiEntries(kaomojiEntries)
        return searchEntries(merged, query, usageMap, now, limit, compactLayout)
    }

    fun searchEntries(
        source: List<SymbolEntry>,
        query: String,
        usageMap: Map<String, SymbolUsageEntity>,
        now: Long = System.currentTimeMillis(),
        limit: Int = 32,
        compactLayout: com.padkeyext.data.prefs.ChineseKeyLayout = com.padkeyext.data.prefs.ChineseKeyLayout.QWERTY_26
    ): List<SymbolEntry> {
        if (source.isEmpty()) return emptyList()
        val trimmed = query.trim().lowercase()
        val noSpaces = trimmed.replace(" ", "")
        val compactQuery = if (compactLayout != com.padkeyext.data.prefs.ChineseKeyLayout.QWERTY_26 && noSpaces.isNotEmpty()) {
            com.padkeyext.data.pinyin.T9PinyinEngine.pinyinToLayoutKeys(noSpaces, compactLayout)
        } else ""

        if (trimmed.isEmpty()) {
            return source.sortedWith(
                compareByDescending<SymbolEntry> { entry ->
                    val u = usageMap[entry.symbol]
                    if (u != null) SymbolRepository.frecencyScore(u.useCount, u.lastUsedAt, now) else 0.0
                }
            ).take(limit)
        }

        return source.mapNotNull { entry ->
            val matchScore = scoreEntry(entry, trimmed, noSpaces, compactQuery, compactLayout)
            if (matchScore <= 0.0) return@mapNotNull null
            val u = usageMap[entry.symbol]
            val frecency = if (u != null) SymbolRepository.frecencyScore(u.useCount, u.lastUsedAt, now) else 0.0
            entry to (matchScore + frecency * 35.0)
        }.sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
    }

    private fun scoreEntry(
        entry: SymbolEntry,
        rawLower: String,
        noSpaces: String,
        compactQuery: String = "",
        compactLayout: com.padkeyext.data.prefs.ChineseKeyLayout = com.padkeyext.data.prefs.ChineseKeyLayout.QWERTY_26
    ): Double {
        val primaryAlias = entry.aliases.getOrNull(0)
        val primaryInitials = entry.aliases.getOrNull(1)
        if (entry.symbol.equals(rawLower, ignoreCase = true) ||
            entry.name.equals(rawLower, ignoreCase = true) ||
            (primaryAlias != null && primaryAlias.equals(noSpaces, ignoreCase = true)) ||
            (primaryInitials != null && primaryInitials.equals(noSpaces, ignoreCase = true))
        ) {
            return 1100.0
        }
        if (entry.aliases.any { it.equals(noSpaces, ignoreCase = true) }) {
            return 1000.0
        }
        if (entry.name.lowercase().startsWith(rawLower) ||
            (primaryAlias != null && primaryAlias.startsWith(noSpaces, ignoreCase = true)) ||
            (primaryInitials != null && primaryInitials.startsWith(noSpaces, ignoreCase = true))
        ) {
            return 650.0
        }
        if (entry.aliases.any { it.startsWith(noSpaces, ignoreCase = true) }) {
            return 600.0
        }
        if (entry.name.contains(rawLower, ignoreCase = true) ||
            entry.subGroup.contains(rawLower, ignoreCase = true) ||
            entry.aliases.any { it.contains(noSpaces, ignoreCase = true) }
        ) {
            return 250.0
        }
        // Compact 14-key / 18-key / T9 multi-letter alias matching so `vy` / `vb` work seamlessly!
        if (compactQuery.isNotEmpty() && compactLayout != com.padkeyext.data.prefs.ChineseKeyLayout.QWERTY_26) {
            var bestCompact = 0.0
            for (alias in entry.aliases) {
                val enc = com.padkeyext.data.pinyin.T9PinyinEngine.pinyinToLayoutKeys(alias, compactLayout)
                if (enc.isEmpty()) continue
                when {
                    enc == compactQuery -> bestCompact = maxOf(bestCompact, 900.0)
                    enc.startsWith(compactQuery) -> bestCompact = maxOf(bestCompact, 520.0)
                }
            }
            if (bestCompact > 0.0) return bestCompact
        }
        return 0.0
    }

    companion object {
        private const val TAG = "PadKeyExtSymAssets"
        private const val EMOJI_ASSET = "emoji_dict.bin"
        private const val KAOMOJI_ASSET = "kaomoji_dict.bin"
    }
}
