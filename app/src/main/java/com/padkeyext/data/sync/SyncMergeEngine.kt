package com.padkeyext.data.sync

import com.padkeyext.data.db.SymbolUsageEntity
import com.padkeyext.data.db.UserBigramEntity
import com.padkeyext.data.db.UserWordEntity
import com.padkeyext.data.prefs.ChisaBackupManager
import com.padkeyext.data.prefs.LearnedWordRecord
import com.padkeyext.data.prefs.SymbolUsageRecord
import com.padkeyext.data.prefs.UserBigramRecord
import com.padkeyext.data.symbol.CustomVGroupItem

/**
 * Result of pure in-memory deterministic merging before persistence or upload.
 */
data class SyncMergeOutcome(
    val mergedState: SyncLocalState,
    val wordsAdded: Int = 0,
    val wordsUpdated: Int = 0,
    val wordsDeleted: Int = 0,
    val learnedWordsMerged: Int = 0,
    val bigramsMerged: Int = 0,
    val symbolsAdded: Int = 0,
    val symbolsUpdated: Int = 0,
    val symbolsDeleted: Int = 0,
    val generalSettingsApplied: Boolean = false,
    val layoutApplied: Boolean = false
)

/**
 * Deterministic CRDT-lite merge engine with 90-day tombstone anti-resurrection.
 * Reuses [ChisaBackupManager.mergeLearnedWord], [ChisaBackupManager.mergeUserBigram],
 * and [ChisaBackupManager.mergeSymbolUsage] so offline backup restore and cloud sync
 * obey identical idempotent, commutative convergence semantics.
 */
object SyncMergeEngine {

    const val MAX_USER_BIGRAMS = 512
    private const val MAX_CUSTOM_PERSON_NAMES = 120
    private const val MAX_NEXT_WORD_VALUES_PER_KEY = 12

    fun pruneExpiredTombstones(
        tombstones: Map<String, Long>,
        nowMs: Long,
        ttlMs: Long = SyncConfig.DEFAULT_TOMBSTONE_TTL_MS
    ): Map<String, Long> {
        if (tombstones.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, Long>()
        for ((k, ts) in tombstones) {
            if (k.isBlank() || ts <= 0L) continue
            if (nowMs - ts <= ttlMs) {
                out[k] = ts
            }
        }
        return out
    }

    fun merge(
        local: SyncLocalState,
        remotes: List<SyncSharedSnapshot>,
        remoteLayout: SyncLayoutSnapshot?,
        config: SyncConfig,
        nowMs: Long
    ): SyncMergeOutcome {
        val scope = config.scope
        val ttlMs = config.tombstoneTtlMs

        // 1. Merge & prune word tombstones (shared by custom words and learned words)
        val mergedWordTombstones = LinkedHashMap<String, Long>()
        if (scope.includeCustomWords || scope.includeLearningHabits) {
            mergeTombstoneMapInto(mergedWordTombstones, local.deletedWords)
            for (r in remotes) {
                mergeTombstoneMapInto(mergedWordTombstones, r.deletedWords)
            }
        } else {
            mergeTombstoneMapInto(mergedWordTombstones, local.deletedWords)
        }
        val activeWordTombstones = LinkedHashMap(pruneExpiredTombstones(mergedWordTombstones, nowMs, ttlMs))

        // 2. Merge custom words with tombstone anti-resurrection
        var wordsAdded = 0
        var wordsUpdated = 0
        var wordsDeleted = 0
        val finalCustomWords: List<SyncCustomWord> = if (scope.includeCustomWords) {
            val localMap = indexCustomWords(local.customWords)
            val candidates = LinkedHashMap(localMap)
            for (r in remotes) {
                for (incoming in r.customWords) {
                    val norm = normalizeCustomWord(incoming) ?: continue
                    val k = norm.key()
                    val existing = candidates[k]
                    candidates[k] = if (existing == null) norm else mergeCustomWordPair(existing, norm)
                }
            }
            val survived = LinkedHashMap<String, SyncCustomWord>()
            for ((k, rec) in candidates) {
                val tombTs = activeWordTombstones[k]
                if (tombTs != null && tombTs >= rec.updatedAt) {
                    // Tombstone suppresses deleted word to prevent resurrection
                    continue
                }
                if (tombTs != null && rec.updatedAt > tombTs) {
                    // Re-added after deletion: clear stale tombstone
                    activeWordTombstones.remove(k)
                }
                survived[k] = rec
            }
            for ((k, rec) in survived) {
                val prev = localMap[k]
                if (prev == null) {
                    wordsAdded++
                } else if (prev.weight != rec.weight || prev.updatedAt != rec.updatedAt) {
                    wordsUpdated++
                }
            }
            for (k in localMap.keys) {
                if (k !in survived) wordsDeleted++
            }
            survived.values.sortedWith(compareBy<SyncCustomWord>({ it.code }, { it.word }))
        } else {
            local.customWords
        }

        // 3. Merge learning habits (learnedWords, userBigrams, symbolUsage, next-word rules, person names)
        var learnedWordsMerged = 0
        var bigramsMerged = 0
        val finalLearnedWords: List<LearnedWordRecord>
        val finalBigrams: List<UserBigramRecord>
        val finalSymbolUsage: List<SymbolUsageRecord>
        val finalNextWordRules: Map<String, List<String>>
        val finalPersonNames: List<String>

        if (scope.includeLearningHabits) {
            val localLearnedSnapshot = LinkedHashMap<String, UserWordEntity>()
            for (lw in local.learnedWords) {
                val k = SyncKeys.wordKey(lw.code, lw.word)
                localLearnedSnapshot[k] = ChisaBackupManager.mergeLearnedWord(localLearnedSnapshot[k], lw)
            }
            val learnedMap = LinkedHashMap(localLearnedSnapshot)
            for (r in remotes) {
                for (lw in r.learnedWords) {
                    val normCode = SyncKeys.normalizeWordCode(lw.code)
                    val normWord = lw.word.trim()
                    if (normCode.isEmpty() || normWord.isEmpty()) continue
                    val clean = lw.copy(code = normCode, word = normWord)
                    val k = SyncKeys.wordKey(clean.code, clean.word)
                    learnedMap[k] = ChisaBackupManager.mergeLearnedWord(learnedMap[k], clean)
                }
            }
            val survivedLearned = ArrayList<LearnedWordRecord>()
            for ((k, entity) in learnedMap) {
                val tombTs = activeWordTombstones[k]
                if (tombTs != null && tombTs >= entity.lastUsedAt) {
                    continue
                }
                if (tombTs != null && entity.lastUsedAt > tombTs) {
                    activeWordTombstones.remove(k)
                }
                val prevLocal = localLearnedSnapshot[k]
                if (prevLocal == null || prevLocal != entity) {
                    learnedWordsMerged++
                }
                survivedLearned.add(
                    LearnedWordRecord(
                        code = entity.code,
                        word = entity.word,
                        weight = entity.weight,
                        useCount = entity.useCount,
                        lastUsedAt = entity.lastUsedAt
                    )
                )
            }
            finalLearnedWords = survivedLearned.sortedWith(compareBy<LearnedWordRecord>({ it.code }, { it.word }))

            val bigramMap = LinkedHashMap<String, UserBigramEntity>()
            for (b in local.userBigrams) {
                val k = SyncKeys.bigramKey(b.prevWord, b.nextWord)
                bigramMap[k] = ChisaBackupManager.mergeUserBigram(bigramMap[k], b)
            }
            for (r in remotes) {
                for (b in r.userBigrams) {
                    val prev = b.prevWord.trim()
                    val next = b.nextWord.trim()
                    if (prev.isEmpty() || next.isEmpty()) continue
                    val clean = b.copy(prevWord = prev, nextWord = next)
                    val k = SyncKeys.bigramKey(prev, next)
                    val before = bigramMap[k]
                    val merged = ChisaBackupManager.mergeUserBigram(before, clean)
                    if (before == null || before != merged) {
                        bigramsMerged++
                    }
                    bigramMap[k] = merged
                }
            }
            finalBigrams = bigramMap.values
                .sortedWith(
                    compareByDescending<UserBigramEntity> { it.lastUsedAt }
                        .thenByDescending { it.useCount }
                        .thenBy { it.prevWord }
                        .thenBy { it.nextWord }
                )
                .take(MAX_USER_BIGRAMS)
                .map { UserBigramRecord(it.prevWord, it.nextWord, it.useCount, it.lastUsedAt) }

            val usageMap = LinkedHashMap<String, SymbolUsageEntity>()
            for (u in local.symbolUsage) {
                val sym = u.symbol.trim()
                if (sym.isEmpty()) continue
                usageMap[sym] = ChisaBackupManager.mergeSymbolUsage(usageMap[sym], u.copy(symbol = sym))
            }
            for (r in remotes) {
                for (u in r.symbolUsage) {
                    val sym = u.symbol.trim()
                    if (sym.isEmpty()) continue
                    usageMap[sym] = ChisaBackupManager.mergeSymbolUsage(usageMap[sym], u.copy(symbol = sym))
                }
            }
            finalSymbolUsage = usageMap.values
                .sortedWith(compareByDescending<SymbolUsageEntity> { it.lastUsedAt }.thenBy { it.symbol })
                .map { SymbolUsageRecord(it.symbol, it.useCount, it.lastUsedAt) }

            val rulesMap = LinkedHashMap<String, LinkedHashSet<String>>()
            fun addRules(src: Map<String, List<String>>) {
                for ((k, vals) in src) {
                    val cleanK = k.trim().take(16)
                    if (cleanK.isEmpty()) continue
                    val set = rulesMap.getOrPut(cleanK) { LinkedHashSet() }
                    for (v in vals) {
                        val cleanV = v.trim().take(24)
                        if (cleanV.isNotEmpty() && set.size < MAX_NEXT_WORD_VALUES_PER_KEY) {
                            set.add(cleanV)
                        }
                    }
                }
            }
            addRules(local.customNextWordRules)
            remotes.forEach { addRules(it.customNextWordRules) }
            finalNextWordRules = rulesMap.mapValues { (_, v) -> v.toList() }

            val namesSet = LinkedHashSet<String>()
            local.customPersonNames.forEach { n -> n.trim().take(48).takeIf { it.isNotEmpty() }?.let { namesSet.add(it) } }
            remotes.forEach { r ->
                r.customPersonNames.forEach { n ->
                    n.trim().take(48).takeIf { it.isNotEmpty() && namesSet.size < MAX_CUSTOM_PERSON_NAMES }?.let { namesSet.add(it) }
                }
            }
            finalPersonNames = namesSet.take(MAX_CUSTOM_PERSON_NAMES)
        } else {
            finalLearnedWords = local.learnedWords
            finalBigrams = local.userBigrams
            finalSymbolUsage = local.symbolUsage
            finalNextWordRules = local.customNextWordRules
            finalPersonNames = local.customPersonNames
        }

        // 4. Merge custom kaomojis / emojis / symbols / V-groups & hidden built-in sets
        val mergedSymbolTombstones = LinkedHashMap<String, Long>()
        mergeTombstoneMapInto(mergedSymbolTombstones, local.deletedSymbols)
        if (scope.includeSymbolsAndKaomoji) {
            for (r in remotes) {
                mergeTombstoneMapInto(mergedSymbolTombstones, r.deletedSymbols)
            }
        }
        val activeSymbolTombstones = LinkedHashMap(pruneExpiredTombstones(mergedSymbolTombstones, nowMs, ttlMs))

        var symbolsAdded = 0
        var symbolsUpdated = 0
        var symbolsDeleted = 0
        val finalCustomKaomojis: List<SyncCustomSymbol>
        val finalCustomEmojis: List<SyncCustomSymbol>
        val finalCustomSymbols: List<SyncCustomSymbol>
        val finalCustomVGroups: List<SyncCustomVGroup>
        val finalHiddenKaomojis: Set<String>
        val finalHiddenEmojis: Set<String>
        val finalHiddenSymbols: Set<String>
        val finalHiddenLww: Map<String, SyncHiddenState>

        if (scope.includeSymbolsAndKaomoji) {
            val kaoRes = mergeCustomSymbolCategory(
                localList = local.customKaomojis,
                remoteLists = remotes.map { it.customKaomojis },
                tombstones = activeSymbolTombstones,
                typedKeyFn = SyncKeys::kaomojiKey
            )
            val emojiRes = mergeCustomSymbolCategory(
                localList = local.customEmojis,
                remoteLists = remotes.map { it.customEmojis },
                tombstones = activeSymbolTombstones,
                typedKeyFn = SyncKeys::emojiKey
            )
            val symRes = mergeCustomSymbolCategory(
                localList = local.customSymbols,
                remoteLists = remotes.map { it.customSymbols },
                tombstones = activeSymbolTombstones,
                typedKeyFn = SyncKeys::symbolKey
            )
            val vgRes = mergeCustomVGroups(
                localList = local.customVGroups,
                remoteLists = remotes.map { it.customVGroups },
                tombstones = activeSymbolTombstones
            )

            finalCustomKaomojis = kaoRes.items
            finalCustomEmojis = emojiRes.items
            finalCustomSymbols = symRes.items
            finalCustomVGroups = vgRes.items
            symbolsAdded = kaoRes.added + emojiRes.added + symRes.added + vgRes.added
            symbolsUpdated = kaoRes.updated + emojiRes.updated + symRes.updated + vgRes.updated
            symbolsDeleted = kaoRes.deleted + emojiRes.deleted + symRes.deleted + vgRes.deleted

            val lwwMerged = LinkedHashMap<String, SyncHiddenState>()
            mergeHiddenLwwInto(lwwMerged, local.hiddenSymbolLww)
            remotes.forEach { mergeHiddenLwwInto(lwwMerged, it.hiddenSymbolLww) }
            finalHiddenLww = lwwMerged

            finalHiddenKaomojis = mergeHiddenBuiltInSet(
                localSet = local.hiddenKaomojis,
                remoteSets = remotes.map { it.hiddenKaomojis },
                lwwMap = finalHiddenLww,
                prefix = SyncKeys.PREFIX_KAOMOJI,
                typedKeyFn = SyncKeys::kaomojiKey
            )
            finalHiddenEmojis = mergeHiddenBuiltInSet(
                localSet = local.hiddenEmojis,
                remoteSets = remotes.map { it.hiddenEmojis },
                lwwMap = finalHiddenLww,
                prefix = SyncKeys.PREFIX_EMOJI,
                typedKeyFn = SyncKeys::emojiKey
            )
            finalHiddenSymbols = mergeHiddenBuiltInSet(
                localSet = local.hiddenSymbols,
                remoteSets = remotes.map { it.hiddenSymbols },
                lwwMap = finalHiddenLww,
                prefix = SyncKeys.PREFIX_SYMBOL,
                typedKeyFn = SyncKeys::symbolKey
            )
        } else {
            finalCustomKaomojis = local.customKaomojis
            finalCustomEmojis = local.customEmojis
            finalCustomSymbols = local.customSymbols
            finalCustomVGroups = local.customVGroups
            finalHiddenKaomojis = local.hiddenKaomojis
            finalHiddenEmojis = local.hiddenEmojis
            finalHiddenSymbols = local.hiddenSymbols
            finalHiddenLww = local.hiddenSymbolLww
        }

        // 5. General settings (only when scope enabled & remote timestamp strictly newer)
        var generalSettingsApplied = false
        var finalGeneralSettings = SyncSettingsSanitizer.sanitizeGeneralSettings(local.generalSettings)
        var finalGeneralSettingsUpdatedAt = local.generalSettingsUpdatedAt
        if (scope.includeGeneralSettings) {
            val newestRemote = remotes
                .filter { it.generalSettings.isNotEmpty() && it.generalSettingsUpdatedAt > finalGeneralSettingsUpdatedAt }
                .maxByOrNull { it.generalSettingsUpdatedAt }
            if (newestRemote != null) {
                val sanitizedIncoming = SyncSettingsSanitizer.sanitizeGeneralSettings(newestRemote.generalSettings)
                if (sanitizedIncoming.isNotEmpty()) {
                    val combined = LinkedHashMap(finalGeneralSettings)
                    combined.putAll(sanitizedIncoming)
                    finalGeneralSettings = combined
                    finalGeneralSettingsUpdatedAt = newestRemote.generalSettingsUpdatedAt
                    generalSettingsApplied = true
                }
            }
        }

        // 6. Same-form-factor layout settings (strictly isolated: PHONE never reads TABLET, vice versa)
        var layoutApplied = false
        var finalLayoutSettings = SyncSettingsSanitizer.sanitizeLayoutSettings(local.layoutSettings)
        var finalLayoutUpdatedAt = local.layoutSettingsUpdatedAt
        if (scope.includeSameFormFactorLayout &&
            remoteLayout != null &&
            remoteLayout.formFactor == config.formFactor &&
            remoteLayout.updatedAt > finalLayoutUpdatedAt
        ) {
            val sanitizedLayout = SyncSettingsSanitizer.sanitizeLayoutSettings(remoteLayout.layoutSettings)
            if (sanitizedLayout.isNotEmpty()) {
                val combined = LinkedHashMap(finalLayoutSettings)
                combined.putAll(sanitizedLayout)
                finalLayoutSettings = combined
                finalLayoutUpdatedAt = remoteLayout.updatedAt
                layoutApplied = true
            }
        }

        val mergedState = SyncLocalState(
            customWords = finalCustomWords,
            learnedWords = finalLearnedWords,
            userBigrams = finalBigrams,
            symbolUsage = finalSymbolUsage,
            customNextWordRules = finalNextWordRules,
            customPersonNames = finalPersonNames,
            customKaomojis = finalCustomKaomojis,
            hiddenKaomojis = finalHiddenKaomojis,
            customEmojis = finalCustomEmojis,
            hiddenEmojis = finalHiddenEmojis,
            customSymbols = finalCustomSymbols,
            hiddenSymbols = finalHiddenSymbols,
            customVGroups = finalCustomVGroups,
            hiddenSymbolLww = finalHiddenLww,
            generalSettings = finalGeneralSettings,
            generalSettingsUpdatedAt = finalGeneralSettingsUpdatedAt,
            layoutSettings = finalLayoutSettings,
            layoutSettingsUpdatedAt = finalLayoutUpdatedAt,
            deletedWords = activeWordTombstones,
            deletedSymbols = activeSymbolTombstones
        )

        return SyncMergeOutcome(
            mergedState = mergedState,
            wordsAdded = wordsAdded,
            wordsUpdated = wordsUpdated,
            wordsDeleted = wordsDeleted,
            learnedWordsMerged = learnedWordsMerged,
            bigramsMerged = bigramsMerged,
            symbolsAdded = symbolsAdded,
            symbolsUpdated = symbolsUpdated,
            symbolsDeleted = symbolsDeleted,
            generalSettingsApplied = generalSettingsApplied,
            layoutApplied = layoutApplied
        )
    }

    // ---- Internal Helpers ----

    private fun mergeTombstoneMapInto(target: MutableMap<String, Long>, src: Map<String, Long>) {
        for ((k, ts) in src) {
            val clean = k.trim()
            if (clean.isEmpty() || ts <= 0L) continue
            val prev = target[clean]
            if (prev == null || ts > prev) {
                target[clean] = ts
            }
        }
    }

    private fun normalizeCustomWord(w: SyncCustomWord): SyncCustomWord? {
        val code = SyncKeys.normalizeWordCode(w.code)
        val word = w.word.trim()
        if (code.isEmpty() || word.isEmpty()) return null
        return w.copy(
            code = code,
            word = word,
            weight = w.weight.coerceIn(1, 500_000),
            updatedAt = w.updatedAt.coerceAtLeast(0L)
        )
    }

    private fun indexCustomWords(list: List<SyncCustomWord>): LinkedHashMap<String, SyncCustomWord> {
        val map = LinkedHashMap<String, SyncCustomWord>()
        for (w in list) {
            val norm = normalizeCustomWord(w) ?: continue
            val k = norm.key()
            val prev = map[k]
            map[k] = if (prev == null) norm else mergeCustomWordPair(prev, norm)
        }
        return map
    }

    private fun mergeCustomWordPair(a: SyncCustomWord, b: SyncCustomWord): SyncCustomWord = when {
        b.updatedAt > a.updatedAt -> b.copy(weight = maxOf(a.weight, b.weight))
        a.updatedAt > b.updatedAt -> a.copy(weight = maxOf(a.weight, b.weight))
        b.weight > a.weight -> b
        else -> a
    }

    private data class SymbolCategoryMergeResult<T>(
        val items: List<T>,
        val added: Int,
        val updated: Int,
        val deleted: Int
    )

    private fun mergeCustomSymbolCategory(
        localList: List<SyncCustomSymbol>,
        remoteLists: List<List<SyncCustomSymbol>>,
        tombstones: MutableMap<String, Long>,
        typedKeyFn: (String) -> String
    ): SymbolCategoryMergeResult<SyncCustomSymbol> {
        val localMap = LinkedHashMap<String, SyncCustomSymbol>()
        for (item in localList) {
            val norm = normalizeCustomSymbol(item) ?: continue
            localMap[norm.symbol] = localMap[norm.symbol]?.let { mergeCustomSymbolPair(it, norm) } ?: norm
        }
        val candidates = LinkedHashMap(localMap)
        for (rList in remoteLists) {
            for (item in rList) {
                val norm = normalizeCustomSymbol(item) ?: continue
                candidates[norm.symbol] = candidates[norm.symbol]?.let { mergeCustomSymbolPair(it, norm) } ?: norm
            }
        }
        val survived = LinkedHashMap<String, SyncCustomSymbol>()
        for ((sym, rec) in candidates) {
            val typedKey = typedKeyFn(sym)
            val tombTs = resolveSymbolTombstone(tombstones, typedKey, sym)
            if (tombTs != null && tombTs >= rec.updatedAt) {
                continue
            }
            if (tombTs != null && rec.updatedAt > tombTs) {
                tombstones.remove(typedKey)
                tombstones.remove(sym)
            }
            survived[sym] = rec
        }
        var added = 0
        var updated = 0
        var deleted = 0
        for ((sym, rec) in survived) {
            val prev = localMap[sym]
            if (prev == null) {
                added++
            } else if (prev != rec) {
                updated++
            }
        }
        for (sym in localMap.keys) {
            if (sym !in survived) deleted++
        }
        return SymbolCategoryMergeResult(
            items = survived.values.sortedBy { it.symbol },
            added = added,
            updated = updated,
            deleted = deleted
        )
    }

    private fun normalizeCustomSymbol(item: SyncCustomSymbol): SyncCustomSymbol? {
        val sym = SyncKeys.normalizeSymbolContent(item.symbol)
        val trigs = item.triggers.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
        if (sym.isEmpty() || trigs.isEmpty()) return null
        val name = item.name.trim().ifEmpty { sym.lineSequence().firstOrNull().orEmpty() }
        return SyncCustomSymbol(sym, name, trigs, item.subGroup.trim(), item.updatedAt.coerceAtLeast(0L))
    }

    private fun mergeCustomSymbolPair(a: SyncCustomSymbol, b: SyncCustomSymbol): SyncCustomSymbol = when {
        b.updatedAt > a.updatedAt -> b
        a.updatedAt > b.updatedAt -> a
        else -> {
            val triggers = (a.triggers + b.triggers).distinct().sorted()
            val name = if (a.name >= b.name) a.name else b.name
            val subGroup = when {
                a.subGroup.isEmpty() -> b.subGroup
                b.subGroup.isEmpty() -> a.subGroup
                else -> minOf(a.subGroup, b.subGroup)
            }
            a.copy(name = name, triggers = triggers, subGroup = subGroup)
        }
    }

    private fun mergeCustomVGroups(
        localList: List<SyncCustomVGroup>,
        remoteLists: List<List<SyncCustomVGroup>>,
        tombstones: MutableMap<String, Long>
    ): SymbolCategoryMergeResult<SyncCustomVGroup> {
        val localMap = LinkedHashMap<String, SyncCustomVGroup>()
        for (g in localList) {
            val norm = normalizeVGroup(g) ?: continue
            localMap[norm.prefix] = localMap[norm.prefix]?.let { mergeVGroupPair(it, norm) } ?: norm
        }
        val candidates = LinkedHashMap(localMap)
        for (rList in remoteLists) {
            for (g in rList) {
                val norm = normalizeVGroup(g) ?: continue
                candidates[norm.prefix] = candidates[norm.prefix]?.let { mergeVGroupPair(it, norm) } ?: norm
            }
        }
        val survived = LinkedHashMap<String, SyncCustomVGroup>()
        for ((prefix, group) in candidates) {
            val typedKey = SyncKeys.vGroupKey(prefix)
            val tombTs = resolveSymbolTombstone(tombstones, typedKey, prefix)
            if (tombTs != null && tombTs >= group.updatedAt) {
                continue
            }
            if (tombTs != null && group.updatedAt > tombTs) {
                tombstones.remove(typedKey)
                tombstones.remove(prefix)
            }
            survived[prefix] = group
        }
        var added = 0
        var updated = 0
        var deleted = 0
        for ((prefix, group) in survived) {
            val prev = localMap[prefix]
            if (prev == null) {
                added++
            } else if (prev != group) {
                updated++
            }
        }
        for (prefix in localMap.keys) {
            if (prefix !in survived) deleted++
        }
        return SymbolCategoryMergeResult(
            items = survived.values.sortedBy { it.prefix },
            added = added,
            updated = updated,
            deleted = deleted
        )
    }

    private fun normalizeVGroup(g: SyncCustomVGroup): SyncCustomVGroup? {
        val prefix = g.prefix.trim().lowercase().filter { it in 'a'..'z' || it in '0'..'9' }
        if (prefix.isEmpty()) return null
        val title = g.title.trim().ifEmpty { "v$prefix 分组" }
        return g.copy(prefix = prefix, title = title, updatedAt = g.updatedAt.coerceAtLeast(0L))
    }

    private fun mergeVGroupPair(a: SyncCustomVGroup, b: SyncCustomVGroup): SyncCustomVGroup {
        val winner = if (b.updatedAt > a.updatedAt) b else a
        val itemMap = LinkedHashMap<String, CustomVGroupItem>()
        for (it in a.items + b.items) {
            val content = SyncKeys.normalizeSymbolContent(it.content)
            if (content.isEmpty()) continue
            val prev = itemMap[content]
            if (prev == null) {
                val trigs = it.effectiveTriggers()
                itemMap[content] = it.copy(content = content, key = trigs.firstOrNull().orEmpty(), triggers = trigs)
            } else {
                val mergedTrigs = (prev.effectiveTriggers() + it.effectiveTriggers()).distinct()
                itemMap[content] = prev.copy(
                    label = if (winner === b && it.label.isNotEmpty()) it.label else prev.label.ifEmpty { it.label },
                    key = mergedTrigs.firstOrNull().orEmpty(),
                    triggers = mergedTrigs,
                    subGroup = prev.subGroup.ifEmpty { it.subGroup }
                )
            }
        }
        return winner.copy(
            items = itemMap.values.sortedBy { it.content },
            updatedAt = maxOf(a.updatedAt, b.updatedAt)
        )
    }

    private fun resolveSymbolTombstone(tombstones: Map<String, Long>, typedKey: String, bareKey: String): Long? {
        val a = tombstones[typedKey]
        val b = tombstones[bareKey]
        return when {
            a != null && b != null -> maxOf(a, b)
            a != null -> a
            else -> b
        }
    }

    private fun mergeHiddenLwwInto(target: MutableMap<String, SyncHiddenState>, src: Map<String, SyncHiddenState>) {
        for ((k, incoming) in src) {
            val clean = k.trim()
            if (clean.isEmpty()) continue
            val prev = target[clean]
            target[clean] = when {
                prev == null -> incoming
                incoming.updatedAt > prev.updatedAt -> incoming
                incoming.updatedAt == prev.updatedAt && incoming.hidden -> incoming
                else -> prev
            }
        }
    }

    private fun mergeHiddenBuiltInSet(
        localSet: Set<String>,
        remoteSets: List<Set<String>>,
        lwwMap: Map<String, SyncHiddenState>,
        prefix: String,
        typedKeyFn: (String) -> String
    ): Set<String> {
        val out = LinkedHashSet<String>()
        out.addAll(localSet)
        remoteSets.forEach { out.addAll(it) }
        for ((k, state) in lwwMap) {
            if (!k.startsWith(prefix)) continue
            val sym = k.removePrefix(prefix)
            if (sym.isEmpty()) continue
            if (state.hidden) out.add(sym) else out.remove(sym)
        }
        // Also respect LWW entries for any item already in out
        val iter = out.iterator()
        while (iter.hasNext()) {
            val sym = iter.next()
            val lww = lwwMap[typedKeyFn(sym)]
            if (lww != null && !lww.hidden) {
                iter.remove()
            }
        }
        return out
    }
}
