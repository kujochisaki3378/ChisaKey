package com.padkeyext.data.prefs

import com.padkeyext.data.db.SymbolUsageEntity
import com.padkeyext.data.db.UserBigramEntity
import com.padkeyext.data.db.UserWordEntity
import com.padkeyext.data.symbol.CustomLexiconStore
import com.padkeyext.data.symbol.CustomSymbolRecord
import com.padkeyext.data.symbol.CustomVGroupItem
import com.padkeyext.data.symbol.CustomVGroupRecord
import com.padkeyext.data.symbol.CustomWordRecord
import com.padkeyext.data.sync.SyncMergeEngine
import org.json.JSONArray
import org.json.JSONObject

data class FullBackupSummary(
    val settingsRestored: Boolean,
    val wordsRestored: Int,
    val kaomojisRestored: Int,
    val symbolsRestored: Int,
    val launcherIconStyle: String
)

data class LearningProfilePayload(
    val learnedWords: List<LearnedWordRecord> = emptyList(),
    val userBigrams: List<UserBigramRecord> = emptyList(),
    val symbolUsage: List<SymbolUsageRecord> = emptyList(),
    val customNextWordRules: Map<String, List<String>> = emptyMap(),
    val customPersonNames: List<String> = emptyList(),
    val keyTouchOffsetJson: String = ""
)

data class ParsedBackupPayload(
    val settingsJson: JSONObject?,
    val customWords: List<CustomWordRecord>,
    val customKaomojis: List<CustomSymbolRecord>,
    val hiddenKaomojis: Set<String>,
    val customSymbols: List<CustomSymbolRecord>,
    val hiddenSymbols: Set<String>,
    val customVGroups: List<CustomVGroupRecord> = emptyList(),
    val customEmojis: List<CustomSymbolRecord> = emptyList(),
    val hiddenEmojis: Set<String> = emptySet(),
    val hasEmojiSection: Boolean = false,
    val learningProfile: LearningProfilePayload? = null
)

/**
 * Single-file full JSON backup/restore for ChisaKey:
 * bundles AppPrefs (including theme + independent landscape/portrait keyboard layouts),
 * custom dictionary words, custom/hidden kaomojis/emojis/symbols, custom v-groups,
 * and portable user learning habits (learned words, bigrams, symbol usage, custom rules).
 */
object ChisaBackupManager {

    const val BACKUP_VERSION = 2
    const val LEARNING_SCHEMA = "learning-v1"

    fun buildBackupJson(
        settings: PadKeySettings = AppPrefs.settings.value,
        customWords: List<CustomWordRecord>,
        customKaomojis: List<CustomSymbolRecord> = com.padkeyext.AppContainer.current.customLexiconStore.customKaomojis.value,
        hiddenKaomojis: Set<String> = com.padkeyext.AppContainer.current.customLexiconStore.hiddenKaomojis.value,
        customSymbols: List<CustomSymbolRecord> = com.padkeyext.AppContainer.current.customLexiconStore.customSymbols.value,
        hiddenSymbols: Set<String> = com.padkeyext.AppContainer.current.customLexiconStore.hiddenSymbols.value,
        selection: BackupExportSelection = BackupExportSelection(),
        customEmojis: List<CustomSymbolRecord> = com.padkeyext.AppContainer.current.customLexiconStore.customEmojis.value,
        hiddenEmojis: Set<String> = com.padkeyext.AppContainer.current.customLexiconStore.hiddenEmojis.value,
        learningProfile: LearningProfilePayload? = null
    ): String {
        val root = JSONObject().apply {
            put("app", "ChisaKey")
            put("version", BACKUP_VERSION)
            put("exportedAt", System.currentTimeMillis())
            if (selection.hasAnySettings) {
                put("settings", AppPrefs.exportSettingsJson(settings, selection))
            }
            if (selection.includeCustomWords) {
                put("customWords", JSONArray().apply {
                    customWords.forEach { w ->
                        put(JSONObject().apply {
                            put("code", w.code)
                            put("word", w.word)
                            put("weight", w.weight)
                        })
                    }
                })
            }
            if (selection.includeKaomojiAndSymbols) {
                put("customKaomojis", symbolListToJson(customKaomojis))
                put("hiddenKaomojis", JSONArray(hiddenKaomojis.toList()))
                put("customEmojis", symbolListToJson(customEmojis))
                put("hiddenEmojis", JSONArray(hiddenEmojis.toList()))
                put("customSymbols", symbolListToJson(customSymbols))
                put("hiddenSymbols", JSONArray(hiddenSymbols.toList()))
                put("customVGroups", vGroupsToJson(com.padkeyext.AppContainer.current.customLexiconStore.customVGroups.value))
            }
            if (selection.includeLearningHabits && learningProfile != null) {
                put("learningProfile", JSONObject(buildLearningProfileJson(learningProfile)))
            }
        }
        return root.toString(2)
    }

    fun parseBackupJson(raw: String): ParsedBackupPayload {
        val trimmed = raw.removePrefix("\uFEFF").trim()
        require(trimmed.startsWith("{")) { "备份文件格式无效（需为 ChisaKey 导出的 JSON 对象）" }
        val root = JSONObject(trimmed)
        val settingsObj = root.optJSONObject("settings")

        val words = mutableListOf<CustomWordRecord>()
        val wordsArr = root.optJSONArray("customWords")
        if (wordsArr != null) {
            for (i in 0 until wordsArr.length()) {
                val obj = wordsArr.optJSONObject(i) ?: continue
                val code = obj.optString("code").trim().lowercase()
                val word = obj.optString("word").trim()
                val weight = obj.optInt("weight", 80_000)
                if (code.isNotEmpty() && word.isNotEmpty()) {
                    words.add(CustomWordRecord(code, word, weight))
                }
            }
        }

        val customKaomojis = symbolListFromJson(root.optJSONArray("customKaomojis"))
        val hiddenKaomojis = stringSetFromJson(root.optJSONArray("hiddenKaomojis"))
        val hasEmojiSection = root.has("customEmojis") || root.has("hiddenEmojis")
        val customEmojis = symbolListFromJson(root.optJSONArray("customEmojis"))
        val hiddenEmojis = stringSetFromJson(root.optJSONArray("hiddenEmojis"))
        val customSymbols = symbolListFromJson(root.optJSONArray("customSymbols"))
        val hiddenSymbols = stringSetFromJson(root.optJSONArray("hiddenSymbols"))
        val customVGroups = vGroupsFromJson(root.optJSONArray("customVGroups"))

        val learningProfile = when {
            root.has("learningProfile") -> root.optJSONObject("learningProfile")?.toString()?.let {
                parseLearningProfileJson(it)
            }
            root.optString("schema") == LEARNING_SCHEMA -> parseLearningProfileJson(trimmed)
            else -> null
        }

        return ParsedBackupPayload(
            settingsJson = settingsObj,
            customWords = words,
            customKaomojis = customKaomojis,
            hiddenKaomojis = hiddenKaomojis,
            customSymbols = customSymbols,
            hiddenSymbols = hiddenSymbols,
            customVGroups = customVGroups,
            customEmojis = customEmojis,
            hiddenEmojis = hiddenEmojis,
            hasEmojiSection = hasEmojiSection,
            learningProfile = learningProfile
        )
    }

    /**
     * Pure-Kotlin JSON serializer for [LearningProfilePayload] (works identically on Android & JVM tests).
     */
    fun buildLearningProfileJson(
        profile: LearningProfilePayload,
        exportedAt: Long = System.currentTimeMillis()
    ): String = buildString {
        append("{\n")
        append("  \"app\": \"ChisaKey\",\n")
        append("  \"schema\": \"").append(LEARNING_SCHEMA).append("\",\n")
        append("  \"exportedAt\": ").append(exportedAt).append(",\n")
        append("  \"learnedWords\": [")
        profile.learnedWords.forEachIndexed { idx, w ->
            if (idx > 0) append(",")
            append("\n    {\"code\":\"").append(SimpleJson.escapeString(w.code))
                .append("\",\"word\":\"").append(SimpleJson.escapeString(w.word))
                .append("\",\"weight\":").append(w.weight)
                .append(",\"useCount\":").append(w.useCount)
                .append(",\"lastUsedAt\":").append(w.lastUsedAt).append("}")
        }
        if (profile.learnedWords.isNotEmpty()) append("\n  ")
        append("],\n")
        append("  \"userBigrams\": [")
        profile.userBigrams.forEachIndexed { idx, b ->
            if (idx > 0) append(",")
            append("\n    {\"prev\":\"").append(SimpleJson.escapeString(b.prevWord))
                .append("\",\"next\":\"").append(SimpleJson.escapeString(b.nextWord))
                .append("\",\"useCount\":").append(b.useCount)
                .append(",\"lastUsedAt\":").append(b.lastUsedAt).append("}")
        }
        if (profile.userBigrams.isNotEmpty()) append("\n  ")
        append("],\n")
        append("  \"symbolUsage\": [")
        profile.symbolUsage.forEachIndexed { idx, u ->
            if (idx > 0) append(",")
            append("\n    {\"symbol\":\"").append(SimpleJson.escapeString(u.symbol))
                .append("\",\"useCount\":").append(u.useCount)
                .append(",\"lastUsedAt\":").append(u.lastUsedAt).append("}")
        }
        if (profile.symbolUsage.isNotEmpty()) append("\n  ")
        append("],\n")
        append("  \"customNextWordRules\": {")
        val ruleEntries = profile.customNextWordRules.entries.toList()
        ruleEntries.forEachIndexed { idx, (k, vals) ->
            if (idx > 0) append(",")
            append("\"").append(SimpleJson.escapeString(k)).append("\":[")
            vals.forEachIndexed { vi, v ->
                if (vi > 0) append(",")
                append("\"").append(SimpleJson.escapeString(v)).append("\"")
            }
            append("]")
        }
        append("},\n")
        append("  \"customPersonNames\": [")
        profile.customPersonNames.forEachIndexed { idx, n ->
            if (idx > 0) append(",")
            append("\"").append(SimpleJson.escapeString(n)).append("\"")
        }
        append("],\n")
        append("  \"keyTouchOffsetJson\": \"").append(SimpleJson.escapeString(profile.keyTouchOffsetJson)).append("\"\n")
        append("}")
    }

    /**
     * Pure-Kotlin JSON parser for [LearningProfilePayload] (works identically on Android & JVM tests).
     * Accepts either a standalone `learning-v1` object or an embedded `learningProfile` JSON object.
     */
    @Suppress("UNCHECKED_CAST")
    fun parseLearningProfileJson(raw: String): LearningProfilePayload? {
        val clean = raw.removePrefix("\uFEFF").trim()
        val parsedRoot = SimpleJson.parseObject(clean) ?: return null
        val obj = (parsedRoot["learningProfile"] as? Map<String, Any?>) ?: parsedRoot
        val hasAnyKey = obj.containsKey("learnedWords") ||
            obj.containsKey("userBigrams") ||
            obj.containsKey("symbolUsage") ||
            obj.containsKey("customNextWordRules") ||
            obj.containsKey("customPersonNames") ||
            obj.containsKey("keyTouchOffsetJson")
        if (!hasAnyKey) return null

        val learnedWords = buildList {
            val arr = obj["learnedWords"] as? List<*> ?: return@buildList
            val seen = HashSet<String>()
            for (el in arr) {
                val m = el as? Map<String, Any?> ?: continue
                val code = (m["code"] as? String).orEmpty().trim().lowercase()
                val word = (m["word"] as? String).orEmpty().trim()
                if (code.isEmpty() || word.isEmpty() || !seen.add("$code|$word")) continue
                val weight = ((m["weight"] as? Number)?.toInt() ?: 50_000).coerceIn(1, 500_000)
                val useCount = ((m["useCount"] as? Number)?.toInt() ?: 1).coerceAtLeast(0)
                val lastUsedAt = ((m["lastUsedAt"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)
                add(LearnedWordRecord(code, word, weight, useCount, lastUsedAt))
            }
        }

        val userBigrams = buildList {
            val arr = obj["userBigrams"] as? List<*> ?: return@buildList
            val seen = HashSet<String>()
            for (el in arr) {
                val m = el as? Map<String, Any?> ?: continue
                val prev = ((m["prev"] as? String) ?: (m["prevWord"] as? String)).orEmpty().trim()
                val next = ((m["next"] as? String) ?: (m["nextWord"] as? String)).orEmpty().trim()
                if (prev.isEmpty() || next.isEmpty() || !seen.add("$prev|$next")) continue
                val useCount = ((m["useCount"] as? Number)?.toInt() ?: 1).coerceAtLeast(1)
                val lastUsedAt = ((m["lastUsedAt"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)
                add(UserBigramRecord(prev, next, useCount, lastUsedAt))
            }
        }

        val symbolUsage = buildList {
            val arr = obj["symbolUsage"] as? List<*> ?: return@buildList
            val seen = HashSet<String>()
            for (el in arr) {
                val m = el as? Map<String, Any?> ?: continue
                val sym = (m["symbol"] as? String).orEmpty().trim()
                if (sym.isEmpty() || !seen.add(sym)) continue
                val useCount = ((m["useCount"] as? Number)?.toInt() ?: 1).coerceAtLeast(1)
                val lastUsedAt = ((m["lastUsedAt"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)
                add(SymbolUsageRecord(sym, useCount, lastUsedAt))
            }
        }

        val customRules = linkedMapOf<String, List<String>>()
        val rulesObj = obj["customNextWordRules"] as? Map<String, Any?>
        if (rulesObj != null) {
            for ((k, v) in rulesObj) {
                val cleanK = k.trim().take(16)
                val vals = (v as? List<*>)?.mapNotNull { (it as? String)?.trim()?.take(24)?.takeIf { s -> s.isNotEmpty() } }
                    ?.distinct()?.take(12).orEmpty()
                if (cleanK.isNotEmpty() && vals.isNotEmpty()) {
                    customRules[cleanK] = vals
                }
            }
        }

        val personNames = (obj["customPersonNames"] as? List<*>)
            ?.mapNotNull { (it as? String)?.trim()?.take(48)?.takeIf { s -> s.isNotEmpty() } }
            ?.distinct()
            ?.take(120)
            .orEmpty()

        val touchOffsetJson = (obj["keyTouchOffsetJson"] as? String).orEmpty().trim()

        return LearningProfilePayload(
            learnedWords = learnedWords,
            userBigrams = userBigrams,
            symbolUsage = symbolUsage,
            customNextWordRules = customRules,
            customPersonNames = personNames,
            keyTouchOffsetJson = touchOffsetJson
        )
    }

    /** Deterministic CRDT-lite merge for learned words (never downgrades a custom word). */
    fun mergeLearnedWord(existing: UserWordEntity?, incoming: LearnedWordRecord): UserWordEntity {
        val existingRec = existing?.let {
            LearnedWordRecord(it.code, it.word, it.weight, it.useCount, it.lastUsedAt)
        }
        val merged = SyncMergeEngine.mergeLearnedWordRecord(existingRec, incoming)
        return existing?.copy(
            weight = merged.weight,
            useCount = merged.useCount,
            lastUsedAt = merged.lastUsedAt,
            isCustom = existing.isCustom
        ) ?: UserWordEntity(
            code = merged.code,
            word = merged.word,
            weight = merged.weight,
            useCount = merged.useCount,
            lastUsedAt = merged.lastUsedAt,
            isCustom = false
        )
    }

    /** Deterministic CRDT-lite merge for user bigrams (keeps max count & latest timestamp). */
    fun mergeUserBigram(existing: UserBigramEntity?, incoming: UserBigramRecord): UserBigramEntity {
        val existingRec = existing?.let {
            UserBigramRecord(it.prevWord, it.nextWord, it.useCount, it.lastUsedAt)
        }
        val merged = SyncMergeEngine.mergeUserBigramRecord(existingRec, incoming)
        return existing?.copy(
            useCount = merged.useCount,
            lastUsedAt = merged.lastUsedAt
        ) ?: UserBigramEntity(
            prevWord = merged.prevWord,
            nextWord = merged.nextWord,
            useCount = merged.useCount,
            lastUsedAt = merged.lastUsedAt
        )
    }

    /** Deterministic CRDT-lite merge for symbol usage counts (keeps max count & latest timestamp). */
    fun mergeSymbolUsage(existing: SymbolUsageEntity?, incoming: SymbolUsageRecord): SymbolUsageEntity {
        val existingRec = existing?.let {
            SymbolUsageRecord(it.symbol, it.useCount, it.lastUsedAt)
        }
        val merged = SyncMergeEngine.mergeSymbolUsageRecord(existingRec, incoming)
        return existing?.copy(
            useCount = merged.useCount,
            lastUsedAt = merged.lastUsedAt
        ) ?: SymbolUsageEntity(
            symbol = merged.symbol,
            useCount = merged.useCount,
            lastUsedAt = merged.lastUsedAt
        )
    }

    private fun vGroupsToJson(groups: List<CustomVGroupRecord>): JSONArray = JSONArray().apply {
        groups.forEach { g ->
            put(JSONObject().apply {
                put("prefix", g.prefix)
                put("title", g.title)
                put("allowDirectSuggest", g.allowDirectSuggest)
                put("items", JSONArray().apply {
                    g.items.forEach { it ->
                        val triggers = it.effectiveTriggers()
                        put(JSONObject().apply {
                            put("content", it.content)
                            put("label", it.label)
                            put("key", triggers.firstOrNull().orEmpty())
                            put("triggers", JSONArray(triggers))
                            if (it.subGroup.isNotEmpty()) put("subGroup", it.subGroup)
                        })
                    }
                })
            })
        }
    }

    private fun vGroupsFromJson(arr: JSONArray?): List<CustomVGroupRecord> {
        if (arr == null) return emptyList()
        val out = mutableListOf<CustomVGroupRecord>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val prefix = CustomLexiconStore.normalizeVPrefix(obj.optString("prefix"))
            if (prefix.isEmpty()) continue
            val title = obj.optString("title").trim().ifEmpty { "v$prefix 分组" }
            val allowDirectSuggest = obj.optBoolean("allowDirectSuggest", true)
            val itemsArr = obj.optJSONArray("items")
            val items = mutableListOf<CustomVGroupItem>()
            if (itemsArr != null) {
                for (j in 0 until itemsArr.length()) {
                    val io = itemsArr.optJSONObject(j) ?: continue
                    val rawContent = io.optString("content")
                    val content = if (rawContent.contains('\n')) rawContent.trimEnd() else rawContent.trim()
                    if (content.isNotEmpty()) {
                        val legacyKey = io.optString("key").trim().lowercase()
                        val triggersArr = io.optJSONArray("triggers")
                        val triggers = buildList {
                            if (legacyKey.isNotEmpty()) add(legacyKey)
                            if (triggersArr != null) {
                                for (k in 0 until triggersArr.length()) {
                                    val t = triggersArr.optString(k).trim().lowercase()
                                    if (t.isNotEmpty()) add(t)
                                }
                            }
                        }.distinct()
                        items.add(
                            CustomVGroupItem(
                                content = content,
                                label = io.optString("label").trim(),
                                key = triggers.firstOrNull().orEmpty(),
                                triggers = triggers,
                                subGroup = io.optString("subGroup").trim()
                            )
                        )
                    }
                }
            }
            out.add(
                CustomVGroupRecord(
                    prefix = prefix,
                    title = title,
                    items = items,
                    allowDirectSuggest = allowDirectSuggest
                )
            )
        }
        return out
    }

    private fun symbolListToJson(list: List<CustomSymbolRecord>): JSONArray = JSONArray().apply {
        list.forEach { item ->
            put(JSONObject().apply {
                put("symbol", item.symbol)
                put("name", item.name)
                put("triggers", JSONArray(item.triggers))
                if (item.subGroup.isNotEmpty()) put("subGroup", item.subGroup)
            })
        }
    }

    private fun symbolListFromJson(arr: JSONArray?): List<CustomSymbolRecord> {
        if (arr == null) return emptyList()
        val result = mutableListOf<CustomSymbolRecord>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val symbol = obj.optString("symbol").trim()
            val name = obj.optString("name").trim().ifEmpty { symbol }
            val subGroup = obj.optString("subGroup").trim()
            val trigsArr = obj.optJSONArray("triggers")
            val trigs = mutableListOf<String>()
            if (trigsArr != null) {
                for (j in 0 until trigsArr.length()) {
                    val t = trigsArr.optString(j).trim().lowercase()
                    if (t.isNotEmpty()) trigs.add(t)
                }
            }
            if (symbol.isNotEmpty() && trigs.isNotEmpty()) {
                result.add(CustomSymbolRecord(symbol, name, trigs.distinct(), subGroup))
            }
        }
        return result
    }

    private fun stringSetFromJson(arr: JSONArray?): Set<String> {
        if (arr == null) return emptySet()
        return buildSet {
            for (i in 0 until arr.length()) {
                val v = arr.optString(i).trim()
                if (v.isNotEmpty()) add(v)
            }
        }
    }
}
