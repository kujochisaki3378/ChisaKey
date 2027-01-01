package com.padkeyext.data.symbol

import com.padkeyext.data.db.SymbolUsageEntity
import com.padkeyext.data.pinyin.PinyinSegmenter
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.PadKeySettings

data class SymbolEntry(
    val symbol: String,
    val name: String,
    val category: Int,
    val aliases: List<String>,
    val radicals: List<String> = emptyList(),
    val pinyin: String = "",
    val emojiGroup: String = "",
    val subGroup: String = ""
)

class SymbolRepository(
    private val customLexiconStore: CustomLexiconStore = com.padkeyext.AppContainer.current.customLexiconStore,
    private val symbolAssetsIndex: SymbolAssetsIndex = com.padkeyext.AppContainer.current.symbolAssetsIndex,
    private val symbolPackManager: SymbolPackManager = com.padkeyext.AppContainer.current.symbolPackManager,
    private val radicalDictIndex: RadicalDictIndex = com.padkeyext.AppContainer.current.radicalDictIndex,
    private val settingsProvider: () -> PadKeySettings = { AppPrefs.settings.value }
) {

    fun matchDirectSymbols(
        code: String,
        englishMode: Boolean,
        settings: PadKeySettings = settingsProvider()
    ): List<SymbolEntry> {
        val clean = code.trim().lowercase()
        if (clean.length < 2) return emptyList()
        val blocked = settings.blockedSuggestSymbols
        val disabledCats = settings.disabledSymbolSuggestCategories
        val customMatches = if (CAT_CUSTOM !in disabledCats) {
            customLexiconStore.matchCustomDirectSymbols(clean).filter { it.symbol !in blocked }
        } else {
            emptyList()
        }
        if (customMatches.isNotEmpty()) return customMatches
        if (!settings.enableDirectSymbolSuggest) return emptyList()
        val customVMatches = customLexiconStore.matchCustomVGroupDirectSymbols(clean, blocked)
        if (customVMatches.isNotEmpty()) return customVMatches
        val raw = if (englishMode) {
            englishDirectMap[clean]
        } else {
            val safeShortAlias = clean in SAFE_SHORT_DIRECT_ALIASES
            val englishAlias = if (safeShortAlias) null else englishDirectMap[clean]
            val chineseAlias = chineseDirectMap[clean]
            val autoAlias = if (safeShortAlias || !isAutoSymbolAliasEligibleInChineseMode(clean)) {
                null
            } else {
                autoAllSymbolsDirectMap[clean] ?: symbolPackManager.matchExtraDirectSymbols(clean).ifEmpty { null }
            }
            englishAlias ?: chineseAlias ?: autoAlias
        }
        if (raw.isNullOrEmpty()) return emptyList()
        return raw.filter { it.category !in disabledCats && it.symbol !in blocked }
    }

    private fun isAutoSymbolAliasEligibleInChineseMode(clean: String): Boolean {
        val seg = PinyinSegmenter.segment(clean)
        if (seg.isEmpty()) return true
        if (PinyinSegmenter.countInvalidFragments(seg) == 0) return true
        val prefixish = PinyinSegmenter.isValidMixedSegmentation(seg) ||
            PinyinSegmenter.isValidPrefix(seg.last())
        return !prefixish
    }

    fun getFrequentSymbols(
        usageMap: Map<String, SymbolUsageEntity>,
        now: Long = System.currentTimeMillis(),
        pinnedSymbols: List<String> = settingsProvider().pinnedSymbols
    ): List<SymbolEntry> {
        val pinnedEntries = pinnedSymbols.map { sym ->
            customLexiconStore.lookupCustomEntryBySymbol(sym)
                ?: bySymbolMap[sym]
                ?: symbolPackManager.lookupExtraSymbol(sym)
                ?: symbolAssetsIndex.lookupBySymbol(sym)
                ?: SymbolEntry(sym, "置顶", CAT_FREQUENT, emptyList())
        }
        val pinnedSet = pinnedSymbols.toHashSet()
        val usedEntries = usageMap.values
            .filter { it.useCount > 0 && it.symbol !in pinnedSet }
            .sortedByDescending { frecencyScore(it.useCount, it.lastUsedAt, now) }
            .map { usage ->
                customLexiconStore.lookupCustomEntryBySymbol(usage.symbol)
                    ?: bySymbolMap[usage.symbol]
                    ?: symbolPackManager.lookupExtraSymbol(usage.symbol)
                    ?: symbolAssetsIndex.lookupBySymbol(usage.symbol)
                    ?: SymbolEntry(usage.symbol, "常用·${usage.useCount}次", CAT_FREQUENT, emptyList())
            }
            .take(24)

        val base = (pinnedEntries + usedEntries)
        if (base.size >= 18) return base.take(36).map { it.withPinyin() }

        val existing = base.mapTo(HashSet()) { it.symbol }
        val starters = starterFrequentSymbols
            .mapNotNull { bySymbolMap[it] }
            .filter { it.symbol !in existing }
        return (base + starters).take(36).map { it.withPinyin() }
    }

    private fun SymbolEntry.withPinyin(): SymbolEntry {
        if (pinyin.isNotEmpty() || category != CAT_RADICAL) return this
        val py = radicalDictIndex.lookupPinyin(symbol)
        return if (py.isNotEmpty()) copy(pinyin = py) else this
    }

    fun searchCuratedSymbols(
        query: String,
        usageMap: Map<String, SymbolUsageEntity>,
        now: Long = System.currentTimeMillis(),
        limit: Int = 24
    ): List<SymbolEntry> {
        val extraSyms = symbolPackManager.extraSymbols.value
        val pool = customLexiconStore.mergeCuratedSymbols(if (extraSyms.isEmpty()) vSymbolPool else vSymbolPool + extraSyms)
        val trimmed = query.trim().lowercase()
        val noSpaces = trimmed.replace(" ", "")
        if (trimmed.isEmpty()) {
            val priority = listOf("△", "☆", "★", "♡", "δ", "Δ", "τ", "ρ", "χ", "η", "ζ", "Φ", "Ф", "€", "K", "℃", "Ω", "∞", "√", "∫", "→")
            val priSet = priority.toHashSet()
            val starter = priority.mapNotNull { bySymbolMap[it] }
            val used = pool.filter { (usageMap[it.symbol]?.useCount ?: 0) > 0 }
                .sortedByDescending {
                    val u = usageMap[it.symbol]!!
                    frecencyScore(u.useCount, u.lastUsedAt, now)
                }
            val merged = (used + starter + pool.filter { it.symbol !in priSet }).distinctBy { it.symbol }
            return merged.take(limit)
        }

        val tokens = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return pool.mapNotNull { entry ->
            val matchScore = scoreCuratedEntry(entry, trimmed, noSpaces, tokens)
            if (matchScore <= 0.0) return@mapNotNull null
            val u = usageMap[entry.symbol]
            val frecency = if (u != null) frecencyScore(u.useCount, u.lastUsedAt, now) else 0.0
            entry to (matchScore + frecency * 35.0)
        }.sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
    }

    private fun scoreCuratedEntry(
        entry: SymbolEntry,
        rawLower: String,
        noSpaces: String,
        tokens: List<String>
    ): Double {
        val primary = entry.aliases.getOrNull(0)
        val secondary = entry.aliases.getOrNull(1)
        if (entry.symbol.equals(rawLower, ignoreCase = true) ||
            entry.name.equals(rawLower, ignoreCase = true) ||
            (primary != null && primary.equals(noSpaces, ignoreCase = true)) ||
            (secondary != null && secondary.equals(noSpaces, ignoreCase = true))
        ) {
            return 1100.0
        }
        if (entry.aliases.any { it.equals(noSpaces, ignoreCase = true) }) {
            return 1000.0
        }
        if (entry.name.lowercase().startsWith(rawLower) ||
            (primary != null && primary.startsWith(noSpaces, ignoreCase = true)) ||
            (secondary != null && secondary.startsWith(noSpaces, ignoreCase = true))
        ) {
            return 650.0
        }
        if (entry.aliases.any { it.startsWith(noSpaces, ignoreCase = true) }) {
            return 600.0
        }
        if (tokens.size >= 2 && tokens.all { t -> entry.aliases.any { it.contains(t) } || entry.name.contains(t, true) }) {
            return 400.0
        }
        if (entry.name.contains(rawLower, ignoreCase = true) ||
            entry.aliases.any { it.contains(noSpaces, ignoreCase = true) }
        ) {
            return 250.0
        }
        return 0.0
    }

    private fun prioritizePinned(items: List<SymbolEntry>, pinnedSymbols: List<String>): List<SymbolEntry> {
        if (pinnedSymbols.isEmpty() || items.isEmpty()) return items
        val pinOrder = HashMap<String, Int>(pinnedSymbols.size)
        pinnedSymbols.forEachIndexed { idx, s -> pinOrder[s] = idx }
        val pinned = ArrayList<SymbolEntry>()
        val rest = ArrayList<SymbolEntry>(items.size)
        for (it in items) {
            if (it.symbol in pinOrder) pinned.add(it) else rest.add(it)
        }
        if (pinned.isEmpty()) return items
        pinned.sortBy { pinOrder[it.symbol] ?: Int.MAX_VALUE }
        return pinned + rest
    }

    fun searchByGroupKey(
        query: String,
        activeGroupKey: String,
        usageMap: Map<String, SymbolUsageEntity>,
        now: Long = System.currentTimeMillis(),
        pinnedSymbols: List<String> = settingsProvider().pinnedSymbols
    ): List<SymbolEntry> {
        if (query.trim().isNotEmpty()) {
            return search(query, CAT_FREQUENT, usageMap, now, pinnedSymbols)
        }
        val customPrefix = SymbolGroupKey.customPrefixOf(activeGroupKey)
        if (customPrefix != null) {
            return prioritizePinned(customLexiconStore.buildCustomGroupPanelEntries(customPrefix), pinnedSymbols)
        }
        val builtInId = SymbolGroupKey.builtInIdOf(activeGroupKey) ?: CAT_FREQUENT
        return search("", builtInId, usageMap, now, pinnedSymbols)
    }

    fun search(
        query: String,
        activeTabIndex: Int,
        usageMap: Map<String, SymbolUsageEntity>,
        now: Long = System.currentTimeMillis(),
        pinnedSymbols: List<String> = settingsProvider().pinnedSymbols
    ): List<SymbolEntry> {
        val trimmed = query.trim().lowercase()
        if (trimmed.isEmpty()) {
            val base = when (activeTabIndex) {
                CAT_FREQUENT -> return getFrequentSymbols(usageMap, now, pinnedSymbols)
                CAT_EMOJI -> customLexiconStore.mergeEmojiEntries(symbolAssetsIndex.emojiEntries)
                CAT_KAOMOJI -> customLexiconStore.mergeKaomojiEntries(symbolAssetsIndex.kaomojiEntries)
                CAT_MATH -> customLexiconStore.mergeCuratedSymbols(
                    allSymbols.filter { it.category == activeTabIndex } + symbolPackManager.extraSymbolsForCategory(activeTabIndex)
                ).map { it.withPinyin() }
                CAT_CUSTOM -> customLexiconStore.buildCustomPanelEntries()
                else -> {
                    val hidden = customLexiconStore.hiddenSymbols.value
                    val customMap = customLexiconStore.customSymbols.value.associateBy { it.symbol }
                    (allSymbols.filter { it.category == activeTabIndex } + symbolPackManager.extraSymbolsForCategory(activeTabIndex))
                        .filter { it.symbol !in hidden }
                        .map { entry ->
                            val ov = customMap[entry.symbol]
                            if (ov != null) entry.copy(name = ov.name, aliases = ov.triggers, subGroup = ov.subGroup) else entry
                        }
                        .map { it.withPinyin() }
                }
            }
            return prioritizePinned(base, pinnedSymbols)
        }

        val tokens = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val noSpaces = trimmed.replace(" ", "")

        val extraSyms = symbolPackManager.extraSymbols.value
        val searchableCurated = customLexiconStore.buildCustomPanelEntries() +
            customLexiconStore.mergeCuratedSymbols(if (extraSyms.isEmpty()) allSymbols else allSymbols + extraSyms)
        val curatedMatches = searchableCurated.mapNotNull { entry ->
            val matchScore = computeMatchScore(entry, trimmed, noSpaces, tokens)
            if (matchScore <= 0.0) return@mapNotNull null

            val usage = usageMap[entry.symbol]
            val frecency = if (usage != null) frecencyScore(usage.useCount, usage.lastUsedAt, now) else 0.0
            entry.withPinyin() to (matchScore + frecency * 40.0)
        }.sortedByDescending { it.second }.map { it.first }

        val assetPool = customLexiconStore.mergeEmojiEntries(symbolAssetsIndex.emojiEntries) +
            customLexiconStore.mergeKaomojiEntries(symbolAssetsIndex.kaomojiEntries)
        val assetMatches = symbolAssetsIndex.searchEntries(assetPool, trimmed, usageMap, now, limit = 36)
        val dictMatches = radicalDictIndex.search(trimmed, usageMap, now, maxResults = 36)

        val seen = HashSet<String>(curatedMatches.size + assetMatches.size + dictMatches.size)
        val merged = ArrayList<SymbolEntry>(72)
        for (entry in curatedMatches) {
            if (seen.add(entry.symbol)) merged.add(entry)
            if (merged.size >= 72) break
        }
        if (merged.size < 72) {
            for (entry in assetMatches) {
                if (seen.add(entry.symbol)) merged.add(entry)
                if (merged.size >= 72) break
            }
        }
        if (merged.size < 72) {
            for (entry in dictMatches) {
                if (seen.add(entry.symbol)) merged.add(entry)
                if (merged.size >= 72) break
            }
        }
        return merged
    }

    private fun computeMatchScore(
        entry: SymbolEntry,
        rawLower: String,
        noSpaces: String,
        tokens: List<String>
    ): Double {
        if (entry.symbol.equals(rawLower, ignoreCase = true) ||
            entry.aliases.any { it.equals(noSpaces, ignoreCase = true) }
        ) {
            return 1000.0
        }

        val joinedRadicals = entry.radicals.joinToString("")
        if (joinedRadicals.isNotEmpty()) {
            if (joinedRadicals == noSpaces) return 900.0
            if (joinedRadicals.startsWith(noSpaces)) return 800.0
        }

        if (tokens.size >= 2 && entry.radicals.isNotEmpty()) {
            val allTokensMatch = tokens.all { token ->
                entry.radicals.any { rad -> rad.startsWith(token) }
            }
            if (allTokensMatch) return 750.0
        }

        if (entry.aliases.any { it.startsWith(noSpaces, ignoreCase = true) } ||
            entry.name.lowercase().startsWith(rawLower)
        ) {
            return 550.0
        }

        if (entry.radicals.any { it.startsWith(noSpaces) }) {
            return 450.0
        }

        if (entry.name.contains(rawLower, ignoreCase = true) ||
            entry.aliases.any { it.contains(noSpaces, ignoreCase = true) } ||
            entry.subGroup.contains(rawLower, ignoreCase = true) ||
            joinedRadicals.contains(noSpaces)
        ) {
            return 220.0
        }

        return 0.0
    }

    companion object {
        const val CAT_FREQUENT = 0
        const val CAT_PUNCT = 1
        const val CAT_MATH = 2
        const val CAT_GREEK = 3
        const val CAT_UNIT = 4
        const val CAT_SHAPE = 5
        const val CAT_ARROW = 6
        const val CAT_RADICAL = 7
        const val CAT_EMOJI = 8
        const val CAT_KAOMOJI = 9
        const val CAT_KANA = 10
        const val CAT_CUSTOM = 11

        val categories: List<String> = listOf(
            "常用", "标点", "数学", "希腊", "单位", "图形", "箭头", "拆字", "表情", "颜文", "假名", "自定"
        )

        val allSymbols: List<SymbolEntry> get() = BUILT_IN_SYMBOLS

        fun frecencyScore(useCount: Int, lastUsedAt: Long, now: Long): Double {
            if (useCount <= 0) return 0.0
            val ageHours = ((now - lastUsedAt).coerceAtLeast(0L)) / 3_600_000.0
            val recencyMultiplier = 1.0 / (1.0 + ageHours / 72.0)
            val recentBoost = if (ageHours < 1.0) 1.5 else 0.0
            return useCount * recencyMultiplier + recentBoost
        }
    }
}
