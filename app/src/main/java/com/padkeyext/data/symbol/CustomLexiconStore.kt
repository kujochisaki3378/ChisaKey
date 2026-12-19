package com.padkeyext.data.symbol

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.Normalizer

data class CustomWordRecord(
    val code: String,
    val word: String,
    val weight: Int = 80_000
)

data class WordParseSummary(
    val records: List<CustomWordRecord>,
    val skippedLines: Int = 0,
    val detectedFormat: String = "TSV"
)

data class CustomSymbolRecord(
    val symbol: String,
    val name: String,
    val triggers: List<String>,
    val subGroup: String = ""
)

data class CustomVGroupItem(
    val content: String,
    val label: String = "",
    val key: String = "",
    val triggers: List<String> = emptyList(),
    val subGroup: String = ""
) {
    fun effectiveTriggers(): List<String> =
        (listOf(key) + triggers).map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
}

data class CustomVGroupRecord(
    val prefix: String,
    val title: String,
    val items: List<CustomVGroupItem> = emptyList(),
    val allowDirectSuggest: Boolean = true
)

data class CustomVSearchHit(
    val groupTitle: String,
    val groupPrefix: String,
    val item: CustomVGroupItem,
    val score: Int
)

/**
 * Pure-Kotlin storage + TSV/JSON import-export store for user-customized:
 * 1) Custom dictionary words (stored via Room UserWordDao; parsed/exported here)
 * 2) Custom / overridden Kaomoji entries (persisted in filesDir, merged into SymbolAssetsIndex)
 * 3) Custom / overridden direct math/physics symbols (persisted in filesDir, merged into SymbolRepository)
 */
object CustomLexiconStore {

    private const val FILE_CUSTOM_KAOMOJI = "custom_kaomoji.tsv"
    private const val FILE_HIDDEN_KAOMOJI = "hidden_kaomoji.txt"
    private const val FILE_CUSTOM_EMOJI = "custom_emoji.tsv"
    private const val FILE_HIDDEN_EMOJI = "hidden_emoji.txt"
    private const val FILE_CUSTOM_SYMBOLS = "custom_symbols.tsv"
    private const val FILE_HIDDEN_SYMBOLS = "hidden_symbols.txt"
    private const val FILE_CUSTOM_V_GROUPS = "custom_v_groups.tsv"

    const val WORDS_TXT_TEMPLATE = "# 每行一条：编码<Tab>词条（兼容 Rime / 搜狗纯文本）\nck\tChisaKey\nyx\tname@example.com\ndz\t上海市徐汇区xx路xx号"
    const val KAOMOJI_TXT_TEMPLATE = "# 触发词(逗号分隔)<Tab>颜文字<Tab>备注(可选)\nyygq,yyr\t(\u3000^ω^)\t阴阳人\ncl,ciallo\t(<ゝω・) ☆\tCiallo\nhh,haha\t(ﾟ∀。)\t哈哈"
    const val EMOJI_TXT_TEMPLATE = "# 触发词(逗号分隔)<Tab>Emoji<Tab>名称(可选)\nliuhan,ganga\t😅\t流汗黄豆\nchigua,cg\t🍉\t吃瓜\nshandian,sd\t⚡\t闪电"
    const val SYMBOLS_TXT_TEMPLATE = "# 编码(逗号分隔)<Tab>符号<Tab>名称(可选)\nohm,oumu\tΩ\t欧姆\nangstrom,ai\tÅ\t埃\ndelta,sj\tΔ\t增量"

    @Volatile
    private var appFilesDir: File? = null

    private val _customKaomojis = MutableStateFlow<List<CustomSymbolRecord>>(emptyList())
    val customKaomojis: StateFlow<List<CustomSymbolRecord>> = _customKaomojis.asStateFlow()

    private val _hiddenKaomojis = MutableStateFlow<Set<String>>(emptySet())
    val hiddenKaomojis: StateFlow<Set<String>> = _hiddenKaomojis.asStateFlow()

    private val _customEmojis = MutableStateFlow<List<CustomSymbolRecord>>(emptyList())
    val customEmojis: StateFlow<List<CustomSymbolRecord>> = _customEmojis.asStateFlow()

    private val _hiddenEmojis = MutableStateFlow<Set<String>>(emptySet())
    val hiddenEmojis: StateFlow<Set<String>> = _hiddenEmojis.asStateFlow()

    private val _customSymbols = MutableStateFlow<List<CustomSymbolRecord>>(emptyList())
    val customSymbols: StateFlow<List<CustomSymbolRecord>> = _customSymbols.asStateFlow()

    private val _hiddenSymbols = MutableStateFlow<Set<String>>(emptySet())
    val hiddenSymbols: StateFlow<Set<String>> = _hiddenSymbols.asStateFlow()

    private val _customVGroups = MutableStateFlow<List<CustomVGroupRecord>>(emptyList())
    val customVGroups: StateFlow<List<CustomVGroupRecord>> = _customVGroups.asStateFlow()

    fun init(context: Context) {
        val dir = context.applicationContext.filesDir
        if (appFilesDir == dir) return
        synchronized(this) {
            if (appFilesDir == dir) return
            appFilesDir = dir
            reloadFromDisk()
        }
    }

    private fun reloadFromDisk() {
        val dir = appFilesDir ?: return
        runCatching {
            val kaoFile = File(dir, FILE_CUSTOM_KAOMOJI)
            if (kaoFile.exists()) {
                _customKaomojis.value = parseSymbolText(kaoFile.readText(Charsets.UTF_8))
            }
        }
        runCatching {
            val hidKaoFile = File(dir, FILE_HIDDEN_KAOMOJI)
            if (hidKaoFile.exists()) {
                _hiddenKaomojis.value = hidKaoFile.readLines(Charsets.UTF_8)
                    .map { unescape(it.trim()) }.filter { it.isNotEmpty() }.toSet()
            }
        }
        runCatching {
            val emojiFile = File(dir, FILE_CUSTOM_EMOJI)
            if (emojiFile.exists()) {
                _customEmojis.value = parseSymbolText(emojiFile.readText(Charsets.UTF_8))
            }
        }
        runCatching {
            val hidEmojiFile = File(dir, FILE_HIDDEN_EMOJI)
            if (hidEmojiFile.exists()) {
                _hiddenEmojis.value = hidEmojiFile.readLines(Charsets.UTF_8)
                    .map { unescape(it.trim()) }.filter { it.isNotEmpty() }.toSet()
            }
        }
        runCatching {
            val symFile = File(dir, FILE_CUSTOM_SYMBOLS)
            if (symFile.exists()) {
                _customSymbols.value = parseSymbolText(symFile.readText(Charsets.UTF_8))
            }
        }
        runCatching {
            val hidSymFile = File(dir, FILE_HIDDEN_SYMBOLS)
            if (hidSymFile.exists()) {
                _hiddenSymbols.value = hidSymFile.readLines(Charsets.UTF_8)
                    .map { unescape(it.trim()) }.filter { it.isNotEmpty() }.toSet()
            }
        }
        runCatching {
            val vFile = File(dir, FILE_CUSTOM_V_GROUPS)
            if (vFile.exists()) {
                _customVGroups.value = parseCustomVGroupsTsv(vFile.readText(Charsets.UTF_8))
            }
        }
    }

    fun upsertCustomKaomoji(record: CustomSymbolRecord) {
        val sym = if (record.symbol.contains('\n')) record.symbol.trimEnd() else record.symbol.trim()
        val triggers = record.triggers.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
        if (sym.isBlank() || triggers.isEmpty()) return
        val clean = CustomSymbolRecord(
            symbol = sym,
            name = record.name.trim().ifEmpty { sym.lineSequence().firstOrNull().orEmpty() },
            triggers = triggers,
            subGroup = record.subGroup.trim()
        )
        val updated = listOf(clean) + _customKaomojis.value.filterNot { it.symbol == sym }
        _customKaomojis.value = updated
        if (sym in _hiddenKaomojis.value) {
            _hiddenKaomojis.value = _hiddenKaomojis.value - sym
            saveHiddenKaomojis()
        }
        saveCustomKaomojis()
    }

    fun importCustomKaomojis(raw: String): Int {
        val parsed = parseSymbolText(raw)
        if (parsed.isEmpty()) return 0
        val map = LinkedHashMap<String, CustomSymbolRecord>()
        for (item in parsed) map[item.symbol] = item
        for (existing in _customKaomojis.value) map.putIfAbsent(existing.symbol, existing)
        _customKaomojis.value = map.values.toList()
        _hiddenKaomojis.value = _hiddenKaomojis.value - parsed.map { it.symbol }.toSet()
        saveCustomKaomojis()
        saveHiddenKaomojis()
        return parsed.size
    }

    fun removeOrHideKaomoji(symbol: String, isBuiltIn: Boolean) {
        _customKaomojis.value = _customKaomojis.value.filterNot { it.symbol == symbol }
        saveCustomKaomojis()
        if (isBuiltIn) {
            _hiddenKaomojis.value = _hiddenKaomojis.value + symbol
            saveHiddenKaomojis()
        }
    }

    fun resetKaomojiDefaults() {
        _customKaomojis.value = emptyList()
        _hiddenKaomojis.value = emptySet()
        saveCustomKaomojis()
        saveHiddenKaomojis()
    }

    fun upsertCustomEmoji(record: CustomSymbolRecord) {
        val sym = record.symbol.trim()
        val triggers = record.triggers.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
        if (sym.isEmpty() || triggers.isEmpty()) return
        val clean = CustomSymbolRecord(sym, record.name.trim().ifEmpty { sym }, triggers, record.subGroup.trim())
        val updated = listOf(clean) + _customEmojis.value.filterNot { it.symbol == sym }
        _customEmojis.value = updated
        if (sym in _hiddenEmojis.value) {
            _hiddenEmojis.value = _hiddenEmojis.value - sym
            saveHiddenEmojis()
        }
        saveCustomEmojis()
    }

    fun importCustomEmojis(raw: String): Int {
        val parsed = parseSymbolText(raw)
        if (parsed.isEmpty()) return 0
        val map = LinkedHashMap<String, CustomSymbolRecord>()
        for (item in parsed) map[item.symbol] = item
        for (existing in _customEmojis.value) map.putIfAbsent(existing.symbol, existing)
        _customEmojis.value = map.values.toList()
        _hiddenEmojis.value = _hiddenEmojis.value - parsed.map { it.symbol }.toSet()
        saveCustomEmojis()
        saveHiddenEmojis()
        return parsed.size
    }

    fun removeOrHideEmoji(symbol: String, isBuiltIn: Boolean) {
        _customEmojis.value = _customEmojis.value.filterNot { it.symbol == symbol }
        saveCustomEmojis()
        if (isBuiltIn) {
            _hiddenEmojis.value = _hiddenEmojis.value + symbol
            saveHiddenEmojis()
        }
    }

    fun resetEmojiDefaults() {
        _customEmojis.value = emptyList()
        _hiddenEmojis.value = emptySet()
        saveCustomEmojis()
        saveHiddenEmojis()
    }

    fun upsertCustomSymbol(record: CustomSymbolRecord) {
        val sym = record.symbol.trim()
        val triggers = record.triggers.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
        if (sym.isEmpty() || triggers.isEmpty()) return
        val clean = CustomSymbolRecord(sym, record.name.trim().ifEmpty { sym }, triggers, record.subGroup.trim())
        val updated = listOf(clean) + _customSymbols.value.filterNot { it.symbol == sym }
        _customSymbols.value = updated
        if (sym in _hiddenSymbols.value) {
            _hiddenSymbols.value = _hiddenSymbols.value - sym
            saveHiddenSymbols()
        }
        saveCustomSymbols()
    }

    fun importCustomSymbols(raw: String): Int {
        val parsed = parseSymbolText(raw)
        if (parsed.isEmpty()) return 0
        val map = LinkedHashMap<String, CustomSymbolRecord>()
        for (item in parsed) map[item.symbol] = item
        for (existing in _customSymbols.value) map.putIfAbsent(existing.symbol, existing)
        _customSymbols.value = map.values.toList()
        _hiddenSymbols.value = _hiddenSymbols.value - parsed.map { it.symbol }.toSet()
        saveCustomSymbols()
        saveHiddenSymbols()
        return parsed.size
    }

    fun removeOrHideSymbol(symbol: String, isBuiltIn: Boolean) {
        _customSymbols.value = _customSymbols.value.filterNot { it.symbol == symbol }
        saveCustomSymbols()
        if (isBuiltIn) {
            _hiddenSymbols.value = _hiddenSymbols.value + symbol
            saveHiddenSymbols()
        }
    }

    fun resetSymbolDefaults() {
        _customSymbols.value = emptyList()
        _hiddenSymbols.value = emptySet()
        saveCustomSymbols()
        saveHiddenSymbols()
    }

    fun restoreAll(
        customKaomojis: List<CustomSymbolRecord>,
        hiddenKaomojis: Set<String>,
        customSymbols: List<CustomSymbolRecord>,
        hiddenSymbols: Set<String>,
        customEmojis: List<CustomSymbolRecord>? = null,
        hiddenEmojis: Set<String>? = null
    ) {
        _customKaomojis.value = customKaomojis
        _hiddenKaomojis.value = hiddenKaomojis
        _customSymbols.value = customSymbols
        _hiddenSymbols.value = hiddenSymbols
        saveCustomKaomojis()
        saveHiddenKaomojis()
        saveCustomSymbols()
        saveHiddenSymbols()
        if (customEmojis != null || hiddenEmojis != null) {
            if (customEmojis != null) {
                _customEmojis.value = customEmojis
                saveCustomEmojis()
            }
            if (hiddenEmojis != null) {
                _hiddenEmojis.value = hiddenEmojis
                saveHiddenEmojis()
            }
        }
    }

    /** Merged emoji entries for SymbolAssetsIndex & SymbolRepository (custom overrides first, hidden excluded). */
    fun mergeEmojiEntries(builtIn: List<SymbolEntry>): List<SymbolEntry> {
        val customs = _customEmojis.value
        val hidden = _hiddenEmojis.value
        if (customs.isEmpty() && hidden.isEmpty()) return builtIn
        val customMap = customs.associateBy { it.symbol }
        val builtInGroupMap = builtIn.associate { it.symbol to it.emojiGroup }
        val customEntries = customs.map {
            SymbolEntry(
                symbol = it.symbol,
                name = it.name,
                category = SymbolRepository.CAT_EMOJI,
                aliases = it.triggers,
                emojiGroup = builtInGroupMap[it.symbol].orEmpty().ifEmpty { "custom" },
                subGroup = it.subGroup
            )
        }
        val filteredBuiltIn = builtIn.filter { it.symbol !in customMap && it.symbol !in hidden }
        return customEntries + filteredBuiltIn
    }

    fun matchCustomEmojiForPinyin(cleanLowerCode: String): SymbolEntry? =
        matchCustomEmojisForPinyin(cleanLowerCode, limit = 1).firstOrNull()

    fun matchCustomEmojisForPinyin(cleanLowerCode: String, limit: Int = 3): List<SymbolEntry> {
        val customs = _customEmojis.value
        if (customs.isEmpty() || limit <= 0) return emptyList()
        return customs.filter { rec -> rec.triggers.any { it == cleanLowerCode } }
            .take(limit)
            .map { hit ->
                SymbolEntry(
                    symbol = hit.symbol,
                    name = hit.name,
                    category = SymbolRepository.CAT_EMOJI,
                    aliases = hit.triggers,
                    emojiGroup = "custom",
                    subGroup = hit.subGroup
                )
            }
    }

    fun matchCustomKaomojisForPinyin(cleanLowerCode: String, limit: Int = 2): List<SymbolEntry> {
        val customs = _customKaomojis.value
        if (customs.isEmpty() || limit <= 0) return emptyList()
        return customs.filter { rec -> rec.triggers.any { it == cleanLowerCode } }
            .take(limit)
            .map { hit ->
                SymbolEntry(
                    symbol = hit.symbol,
                    name = hit.name,
                    category = SymbolRepository.CAT_KAOMOJI,
                    aliases = hit.triggers,
                    subGroup = hit.subGroup
                )
            }
    }

    /**
     * Resolve user-defined name/metadata for any custom symbol, kaomoji, emoji, or V-group item
     * (including multiline ASCII art) so "常用" and "置顶" tabs display the custom name instead of
     * falling back to "常用·N次" / "置顶".
     */
    fun lookupCustomEntryBySymbol(symbol: String): SymbolEntry? {
        for (g in _customVGroups.value) {
            val item = g.items.firstOrNull { it.content == symbol }
            if (item != null) {
                val aliases = buildList {
                    add("v${g.prefix}")
                    for (t in item.effectiveTriggers()) {
                        add(t)
                        add("v${g.prefix}$t")
                    }
                    if (item.label.isNotEmpty()) add(item.label)
                }.distinct()
                val displayName = item.label.ifEmpty { g.title }
                return SymbolEntry(
                    symbol = item.content,
                    name = displayName,
                    category = SymbolRepository.CAT_CUSTOM,
                    aliases = aliases,
                    subGroup = item.subGroup
                )
            }
        }
        _customKaomojis.value.firstOrNull { it.symbol == symbol }?.let {
            return SymbolEntry(it.symbol, it.name, SymbolRepository.CAT_KAOMOJI, it.triggers, subGroup = it.subGroup)
        }
        _customEmojis.value.firstOrNull { it.symbol == symbol }?.let {
            return SymbolEntry(it.symbol, it.name, SymbolRepository.CAT_EMOJI, it.triggers, emojiGroup = "custom", subGroup = it.subGroup)
        }
        _customSymbols.value.firstOrNull { it.symbol == symbol }?.let {
            return SymbolEntry(it.symbol, it.name, SymbolRepository.CAT_MATH, it.triggers, subGroup = it.subGroup)
        }
        return null
    }

    /** Merged kaomoji entries for SymbolAssetsIndex (custom overrides first, hidden excluded). */
    fun mergeKaomojiEntries(builtIn: List<SymbolEntry>): List<SymbolEntry> {
        val customs = _customKaomojis.value
        val hidden = _hiddenKaomojis.value
        if (customs.isEmpty() && hidden.isEmpty()) return builtIn
        val customMap = customs.associateBy { it.symbol }
        val customEntries = customs.map {
            SymbolEntry(
                symbol = it.symbol,
                name = it.name,
                category = SymbolRepository.CAT_KAOMOJI,
                aliases = it.triggers,
                subGroup = it.subGroup
            )
        }
        val filteredBuiltIn = builtIn.filter { it.symbol !in customMap && it.symbol !in hidden }
        return customEntries + filteredBuiltIn
    }

    /** Custom direct symbol lookup for SymbolRepository.matchDirectSymbols. */
    fun matchCustomDirectSymbols(cleanLowerCode: String): List<SymbolEntry> {
        val customs = _customSymbols.value
        if (customs.isEmpty()) return emptyList()
        return customs.filter { rec -> rec.triggers.any { it == cleanLowerCode } }
            .map { rec ->
                SymbolEntry(
                    symbol = rec.symbol,
                    name = rec.name,
                    category = SymbolRepository.CAT_MATH,
                    aliases = rec.triggers,
                    subGroup = rec.subGroup
                )
            }
    }

    /** Custom curated symbols merged into SymbolRepository.searchCuratedSymbols. */
    fun mergeCuratedSymbols(builtIn: List<SymbolEntry>): List<SymbolEntry> {
        val customs = _customSymbols.value
        val hidden = _hiddenSymbols.value
        if (customs.isEmpty() && hidden.isEmpty()) return builtIn
        val customMap = customs.associateBy { it.symbol }
        val customEntries = customs.map {
            SymbolEntry(
                symbol = it.symbol,
                name = it.name,
                category = SymbolRepository.CAT_MATH,
                aliases = it.triggers,
                subGroup = it.subGroup
            )
        }
        val filteredBuiltIn = builtIn.filter { it.symbol !in customMap && it.symbol !in hidden }
        return customEntries + filteredBuiltIn
    }

    // ---- Pure-Kotlin Parsers & Serializers (TSV + JSON + Sogou/Baidu/Rime/Gboard, JVM-testable) ----

    fun parseWordText(raw: String): List<CustomWordRecord> = parseWordTextDetailed(raw).records

    /**
     * Universal word/phrase importer supporting:
     * - ChisaKey TSV (`code<Tab>word[<Tab>weight]`) & whitespace-separated 2-col text
     * - JSON array `[{"code","word","weight"}]` or `{"customWords":[...]}`
     * - Rime `.dict.yaml` (skips YAML `--- ...` header; flips `word<Tab>pin yin[<Tab>freq]` automatically)
     * - Sogou custom phrase (`code,pos=word`) & Baidu/QQ custom phrase (`pos,code=word` or `code=word`)
     * - Gboard personal dictionary TSV (`code<Tab>word<Tab>zh-CN`)
     */
    fun parseWordTextDetailed(raw: String): WordParseSummary {
        val trimmed = raw.removePrefix("\uFEFF").trim()
        if (trimmed.isEmpty()) return WordParseSummary(emptyList(), 0, "空内容")
        if (trimmed.startsWith("[") || trimmed.startsWith("{")) {
            val fromJson = parseWordsFromJson(trimmed)
            if (fromJson.isNotEmpty()) return WordParseSummary(fromJson, 0, "JSON")
        }
        val out = mutableListOf<CustomWordRecord>()
        val seen = HashSet<String>()
        var skipped = 0
        var inYamlHeader = false
        val formatHits = LinkedHashMap<String, Int>()
        fun bumpFmt(name: String) {
            formatHits[name] = (formatHits[name] ?: 0) + 1
        }

        for (line in trimmed.lineSequence()) {
            val s = line.trim()
            if (s.isEmpty()) continue
            if (s == "---") {
                inYamlHeader = true
                continue
            }
            if (inYamlHeader) {
                if (s == "...") inYamlHeader = false
                continue
            }
            if (s.startsWith("#") || s.startsWith("//") || s.startsWith(";") || s.startsWith("[")) continue

            var code = ""
            var word = ""
            var weight = 80_000

            if ('\t' !in s && '=' in s) {
                val eqIdx = s.indexOf('=')
                val lhs = s.substring(0, eqIdx).trim()
                val rhs = unescape(s.substring(eqIdx + 1).trim())
                if (lhs.isNotEmpty() && rhs.isNotEmpty()) {
                    word = rhs
                    if (',' in lhs) {
                        val commaParts = lhs.split(',', limit = 2).map { it.trim() }
                        val p0 = commaParts[0]
                        val p1 = commaParts[1]
                        val pos1 = p1.toIntOrNull()
                        val pos0 = p0.toIntOrNull()
                        when {
                            pos1 != null && p0.isNotEmpty() -> {
                                // Sogou: code,pos=word
                                code = normalizeCustomCode(p0)
                                weight = positionToWeight(pos1)
                                bumpFmt("搜狗短语")
                            }
                            pos0 != null && p1.isNotEmpty() -> {
                                // Baidu/QQ: pos,code=word
                                code = normalizeCustomCode(p1)
                                weight = positionToWeight(pos0)
                                bumpFmt("百度/QQ短语")
                            }
                            else -> {
                                code = normalizeCustomCode(p0)
                                bumpFmt("自定义短语(=)")
                            }
                        }
                    } else {
                        code = normalizeCustomCode(lhs)
                        bumpFmt("短语(=)")
                    }
                }
            } else {
                val parts = if ('\t' in s) s.split('\t') else s.split(Regex("\\s+"), limit = 3)
                if (parts.size < 2) {
                    skipped++
                    continue
                }
                val c0 = parts[0].trim()
                val c1 = parts[1].trim()
                val c2 = parts.getOrNull(2)?.trim().orEmpty()
                if (containsCjk(c0) && isRimePinyinColumn(c1)) {
                    // Rime .dict.yaml: word<Tab>pin yin[<Tab>freq]
                    word = unescape(c0)
                    code = normalizeRimePinyin(c1)
                    weight = parseOptionalWeight(c2, 80_000)
                    bumpFmt("Rime 词库")
                } else {
                    // ChisaKey / Gboard TSV: code<Tab>word[<Tab>weight_or_locale]
                    code = normalizeCustomCode(c0)
                    word = unescape(c1)
                    if (isBcp47LocaleTag(c2)) {
                        weight = 80_000
                        bumpFmt("Gboard 词典")
                    } else {
                        weight = parseOptionalWeight(c2, 80_000)
                        bumpFmt("TSV")
                    }
                }
            }

            if (code.isEmpty() || word.isEmpty()) {
                skipped++
                continue
            }
            val key = "$code|$word"
            if (seen.add(key)) {
                out.add(CustomWordRecord(code = code, word = word, weight = weight))
            }
        }
        val detected = formatHits.maxByOrNull { it.value }?.key ?: "TSV"
        return WordParseSummary(records = out, skippedLines = skipped, detectedFormat = detected)
    }

    private fun positionToWeight(pos: Int): Int {
        if (pos <= 0) return 80_000
        return (90_000 - ((pos - 1).coerceIn(0, 15) * 1_000)).coerceAtLeast(60_000)
    }

    private fun normalizeCustomCode(raw: String): String =
        stripDiacritics(raw.trim().lowercase())
            .replace(" ", "")
            .replace("'", "")
            .filter { it in 'a'..'z' || it in '0'..'9' }

    private fun normalizeRimePinyin(raw: String): String {
        val sb = StringBuilder()
        for (token in raw.trim().lowercase().split(Regex("[\\s']+"))) {
            if (token.isEmpty()) continue
            val beforeAux = token.substringBefore(';')
            val clean = stripDiacritics(beforeAux).filter { it in 'a'..'z' }
            sb.append(clean)
        }
        return sb.toString()
    }

    private fun stripDiacritics(s: String): String {
        val replaced = s.replace('ü', 'v').replace('ǖ', 'v').replace('ǘ', 'v').replace('ǚ', 'v').replace('ǜ', 'v')
        val nfd = Normalizer.normalize(replaced, Normalizer.Form.NFD)
        return nfd.filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
    }

    private fun containsCjk(s: String): Boolean = s.any { ch ->
        val code = ch.code
        code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF
    }

    private fun isRimePinyinColumn(s: String): Boolean {
        if (s.isEmpty() || containsCjk(s)) return false
        var hasLetter = false
        for (ch in s) {
            when {
                ch in 'a'..'z' || ch in 'A'..'Z' -> hasLetter = true
                ch == ' ' || ch == '\'' || ch == ';' || ch in '0'..'9' -> Unit
                ch in "āáǎàēéěèīíǐìōóǒòūúǔùǖǘǚǜü" -> hasLetter = true
                else -> return false
            }
        }
        return hasLetter
    }

    private fun isBcp47LocaleTag(s: String): Boolean {
        if (s.isEmpty()) return false
        return Regex("^[a-zA-Z]{2,3}(-[a-zA-Z0-9]{2,8})+$").matches(s)
    }

    private fun parseOptionalWeight(raw: String?, defaultWeight: Int): Int {
        val clean = raw?.trim().orEmpty().removeSuffix("%")
        if (clean.isEmpty()) return defaultWeight
        val n = clean.toIntOrNull() ?: return defaultWeight
        return n.coerceIn(1, 500_000)
    }

    fun formatWordsTsv(words: List<CustomWordRecord>): String {
        val sb = StringBuilder()
        sb.appendLine("# ChisaKey 自定义词库（每行：编码<Tab>词条）")
        for (w in words) {
            sb.append(w.code).append('\t').append(escape(w.word))
            if (w.weight != 80_000 && w.weight > 0) {
                sb.append('\t').append(w.weight)
            }
            sb.append('\n')
        }
        return sb.toString()
    }

    fun formatWordsJson(words: List<CustomWordRecord>): String {
        val sb = StringBuilder("[\n")
        words.forEachIndexed { idx, w ->
            sb.append("  {\"code\":\"").append(jsonEsc(w.code))
                .append("\",\"word\":\"").append(jsonEsc(w.word))
                .append("\",\"weight\":").append(w.weight).append("}")
            if (idx < words.lastIndex) sb.append(',')
            sb.append('\n')
        }
        sb.append("]")
        return sb.toString()
    }

    fun parseSymbolText(raw: String): List<CustomSymbolRecord> {
        val trimmed = raw.removePrefix("\uFEFF").trim()
        if (trimmed.isEmpty()) return emptyList()
        if (trimmed.startsWith("[") || trimmed.startsWith("{")) {
            val fromJson = parseSymbolsFromJson(trimmed)
            if (fromJson.isNotEmpty()) return fromJson
        }
        val out = mutableListOf<CustomSymbolRecord>()
        val seen = HashSet<String>()
        for (line in trimmed.lineSequence()) {
            val s = line.trim()
            if (s.isEmpty() || s.startsWith("#") || s.startsWith("//") || s.startsWith(";")) continue
            val parts = if ('\t' in s) s.split('\t') else s.split(Regex("\\s+"), limit = 3)
            if (parts.size < 2) continue
            val triggers = parts[0].split(',', '，', ';', '；')
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() }
                .distinct()
            val symbol = unescape(parts[1].trim())
            val name = if (parts.size >= 3) unescape(parts[2].trim()) else symbol
            val subGroup = if (parts.size >= 4) unescape(parts[3].trim()) else ""
            if (triggers.isEmpty() || symbol.isEmpty()) continue
            if (seen.add(symbol)) {
                out.add(
                    CustomSymbolRecord(
                        symbol = symbol,
                        name = name.ifEmpty { symbol },
                        triggers = triggers,
                        subGroup = subGroup
                    )
                )
            }
        }
        return out
    }

    fun formatSymbolsTsv(
        items: List<CustomSymbolRecord>,
        headerComment: String = "# 触发词(逗号分隔)<Tab>符号<Tab>名称<Tab>二级分组(可选)"
    ): String {
        val sb = StringBuilder()
        sb.appendLine(headerComment)
        for (it in items) {
            sb.append(it.triggers.joinToString(","))
                .append('\t')
                .append(escape(it.symbol))
                .append('\t')
                .append(escape(it.name))
            if (it.subGroup.isNotEmpty()) {
                sb.append('\t').append(escape(it.subGroup))
            }
            sb.append('\n')
        }
        return sb.toString()
    }

    fun formatSymbolsJson(items: List<CustomSymbolRecord>): String {
        val sb = StringBuilder("[\n")
        items.forEachIndexed { idx, it ->
            val trigJson = it.triggers.joinToString(",") { t -> "\"${jsonEsc(t)}\"" }
            sb.append("  {\"triggers\":[").append(trigJson)
                .append("],\"symbol\":\"").append(jsonEsc(it.symbol))
                .append("\",\"name\":\"").append(jsonEsc(it.name)).append("\"")
            if (it.subGroup.isNotEmpty()) {
                sb.append(",\"subGroup\":\"").append(jsonEsc(it.subGroup)).append("\"")
            }
            sb.append("}")
            if (idx < items.lastIndex) sb.append(',')
            sb.append('\n')
        }
        sb.append("]")
        return sb.toString()
    }

    private fun parseWordsFromJson(json: String): List<CustomWordRecord> {
        val out = mutableListOf<CustomWordRecord>()
        val parsed = com.padkeyext.data.prefs.SimpleJson.parse(json) ?: return emptyList()
        val arr = when (parsed) {
            is List<*> -> parsed
            is Map<*, *> -> (parsed["customWords"] as? List<*>) ?: (parsed["words"] as? List<*>) ?: return emptyList()
            else -> return emptyList()
        }
        for (elem in arr) {
            @Suppress("UNCHECKED_CAST")
            val obj = elem as? Map<String, Any?> ?: continue
            val code = normalizeCustomCode((obj["code"] as? String).orEmpty())
            val word = (obj["word"] as? String).orEmpty().trim()
            val weight = ((obj["weight"] as? Number)?.toInt() ?: 80_000).coerceIn(1, 500_000)
            if (code.isNotEmpty() && word.isNotEmpty()) {
                out.add(CustomWordRecord(code = code, word = word, weight = weight))
            }
        }
        return out.distinctBy { "${it.code}|${it.word}" }
    }

    private fun parseSymbolsFromJson(json: String): List<CustomSymbolRecord> {
        val out = mutableListOf<CustomSymbolRecord>()
        val parsed = com.padkeyext.data.prefs.SimpleJson.parse(json) ?: return emptyList()
        val arr = when (parsed) {
            is List<*> -> parsed
            is Map<*, *> -> (parsed["items"] as? List<*>) ?: (parsed["symbols"] as? List<*>) ?: return emptyList()
            else -> return emptyList()
        }
        for (elem in arr) {
            @Suppress("UNCHECKED_CAST")
            val obj = elem as? Map<String, Any?> ?: continue
            val symbol = (obj["symbol"] as? String).orEmpty().trim()
            val name = (obj["name"] as? String).orEmpty().trim()
            val subGroup = (obj["subGroup"] as? String).orEmpty().trim()
            val trigArr = obj["triggers"] as? List<*>
            val triggers = ArrayList<String>()
            if (trigArr != null) {
                for (item in trigArr) {
                    val t = (item as? String).orEmpty().trim().lowercase()
                    if (t.isNotEmpty()) triggers.add(t)
                }
            }
            val uniq = triggers.distinct()
            if (symbol.isNotEmpty() && uniq.isNotEmpty()) {
                out.add(
                    CustomSymbolRecord(
                        symbol = symbol,
                        name = name.ifEmpty { symbol },
                        triggers = uniq,
                        subGroup = subGroup
                    )
                )
            }
        }
        return out.distinctBy { it.symbol }
    }

    private fun writeTextAtomic(file: File, content: String) {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(content, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(content, Charsets.UTF_8)
            tmp.delete()
        }
    }

    private fun saveCustomKaomojis() {
        val dir = appFilesDir ?: return
        runCatching {
            writeTextAtomic(File(dir, FILE_CUSTOM_KAOMOJI), formatSymbolsTsv(_customKaomojis.value))
        }
    }

    private fun saveHiddenKaomojis() {
        val dir = appFilesDir ?: return
        runCatching {
            writeTextAtomic(
                File(dir, FILE_HIDDEN_KAOMOJI),
                _hiddenKaomojis.value.joinToString("\n") { escape(it) }
            )
        }
    }

    private fun saveCustomEmojis() {
        val dir = appFilesDir ?: return
        runCatching {
            writeTextAtomic(File(dir, FILE_CUSTOM_EMOJI), formatSymbolsTsv(_customEmojis.value))
        }
    }

    private fun saveHiddenEmojis() {
        val dir = appFilesDir ?: return
        runCatching {
            writeTextAtomic(
                File(dir, FILE_HIDDEN_EMOJI),
                _hiddenEmojis.value.joinToString("\n") { escape(it) }
            )
        }
    }

    private fun saveCustomSymbols() {
        val dir = appFilesDir ?: return
        runCatching {
            writeTextAtomic(File(dir, FILE_CUSTOM_SYMBOLS), formatSymbolsTsv(_customSymbols.value))
        }
    }

    private fun saveHiddenSymbols() {
        val dir = appFilesDir ?: return
        runCatching {
            writeTextAtomic(
                File(dir, FILE_HIDDEN_SYMBOLS),
                _hiddenSymbols.value.joinToString("\n") { escape(it) }
            )
        }
    }

    private fun saveCustomVGroups() {
        val dir = appFilesDir ?: return
        runCatching {
            writeTextAtomic(File(dir, FILE_CUSTOM_V_GROUPS), formatCustomVGroupsTsv(_customVGroups.value))
        }
    }

    fun normalizeVPrefix(raw: String): String =
        raw.trim().lowercase().removePrefix("v").filter { it in 'a'..'z' || it in '0'..'9' }.take(8)

    fun upsertVGroup(
        rawPrefix: String,
        title: String,
        allowDirectSuggest: Boolean? = null
    ): Boolean {
        val prefix = normalizeVPrefix(rawPrefix)
        if (prefix.isEmpty()) return false
        val cleanTitle = title.trim().ifEmpty { "v$prefix 分组" }
        val cur = _customVGroups.value
        val existing = cur.firstOrNull { it.prefix == prefix }
        val next = if (existing != null) {
            cur.map {
                if (it.prefix == prefix) {
                    it.copy(
                        title = cleanTitle,
                        allowDirectSuggest = allowDirectSuggest ?: it.allowDirectSuggest
                    )
                } else it
            }
        } else {
            cur + CustomVGroupRecord(
                prefix = prefix,
                title = cleanTitle,
                items = emptyList(),
                allowDirectSuggest = allowDirectSuggest ?: true
            )
        }
        _customVGroups.value = next
        saveCustomVGroups()
        return true
    }

    fun setVGroupAllowDirectSuggest(rawPrefix: String, enabled: Boolean) {
        val prefix = normalizeVPrefix(rawPrefix)
        _customVGroups.value = _customVGroups.value.map { g ->
            if (g.prefix == prefix) g.copy(allowDirectSuggest = enabled) else g
        }
        saveCustomVGroups()
    }

    fun deleteVGroup(rawPrefix: String) {
        val prefix = normalizeVPrefix(rawPrefix)
        _customVGroups.value = _customVGroups.value.filterNot { it.prefix == prefix }
        saveCustomVGroups()
    }

    fun restoreCustomVGroups(groups: List<CustomVGroupRecord>) {
        if (groups.isEmpty()) return
        val map = LinkedHashMap<String, CustomVGroupRecord>()
        for (g in _customVGroups.value) map[g.prefix] = g
        for (g in groups) {
            val prev = map[g.prefix]
            if (prev == null) {
                map[g.prefix] = g
            } else {
                val mergedItems = (g.items + prev.items).distinctBy { it.content }
                map[g.prefix] = prev.copy(
                    title = g.title.ifEmpty { prev.title },
                    items = mergedItems,
                    allowDirectSuggest = g.allowDirectSuggest
                )
            }
        }
        _customVGroups.value = map.values.toList()
        saveCustomVGroups()
    }

    fun addVGroupItem(
        rawPrefix: String,
        item: CustomVGroupItem,
        replaceOriginalContent: String? = null
    ): Boolean {
        val prefix = normalizeVPrefix(rawPrefix)
        val content = if (item.content.contains('\n')) item.content.trimEnd() else item.content.trim()
        if (prefix.isEmpty() || content.isBlank()) return false
        val normalizedTriggers = item.effectiveTriggers()
        val primaryKey = normalizedTriggers.firstOrNull().orEmpty()
        val cleanItem = CustomVGroupItem(
            content = content,
            label = item.label.trim(),
            key = primaryKey,
            triggers = normalizedTriggers,
            subGroup = item.subGroup.trim()
        )
        val matchOld = replaceOriginalContent ?: content
        val cur = _customVGroups.value
        val hasGroup = cur.any { it.prefix == prefix }
        val next = if (hasGroup) {
            cur.map { g ->
                if (g.prefix == prefix) {
                    val deduped = listOf(cleanItem) + g.items.filterNot { it.content == content || it.content == matchOld }
                    g.copy(items = deduped)
                } else g
            }
        } else {
            cur + CustomVGroupRecord(prefix = prefix, title = "v$prefix 分组", items = listOf(cleanItem))
        }
        _customVGroups.value = next
        saveCustomVGroups()
        return true
    }

    fun importVGroupItems(rawPrefix: String, rawText: String): Int {
        val prefix = normalizeVPrefix(rawPrefix)
        if (prefix.isEmpty()) return 0
        val parsed = parseSymbolText(rawText)
        if (parsed.isEmpty()) return 0
        val incoming = parsed.map { rec ->
            CustomVGroupItem(
                content = rec.symbol,
                label = rec.name.takeUnless { it == rec.symbol }.orEmpty(),
                key = rec.triggers.firstOrNull().orEmpty(),
                triggers = rec.triggers,
                subGroup = rec.subGroup
            )
        }
        val cur = _customVGroups.value
        val existing = cur.firstOrNull { it.prefix == prefix }
        val next = if (existing != null) {
            cur.map { g ->
                if (g.prefix == prefix) {
                    val merged = LinkedHashMap<String, CustomVGroupItem>()
                    for (it in incoming) merged[it.content] = it
                    for (it in g.items) merged.putIfAbsent(it.content, it)
                    g.copy(items = merged.values.toList())
                } else g
            }
        } else {
            cur + CustomVGroupRecord(prefix = prefix, title = "v$prefix 分组", items = incoming)
        }
        _customVGroups.value = next
        saveCustomVGroups()
        return incoming.size
    }

    fun exportVGroupItemsTsv(rawPrefix: String): String {
        val prefix = normalizeVPrefix(rawPrefix)
        val group = _customVGroups.value.firstOrNull { it.prefix == prefix } ?: return ""
        val records = group.items.map { item ->
            CustomSymbolRecord(
                symbol = item.content,
                name = item.label.ifEmpty { item.content },
                triggers = item.effectiveTriggers().ifEmpty { listOf("v$prefix") },
                subGroup = item.subGroup
            )
        }
        return formatSymbolsTsv(
            records,
            "# ChisaKey 自定义分组「${group.title}」(v$prefix) — 格式：触发词(逗号分隔)<Tab>本体<Tab>名称<Tab>二级分组(可选)"
        )
    }

    fun removeVGroupItem(rawPrefix: String, content: String) {
        val prefix = normalizeVPrefix(rawPrefix)
        _customVGroups.value = _customVGroups.value.map { g ->
            if (g.prefix == prefix) g.copy(items = g.items.filterNot { it.content == content }) else g
        }
        saveCustomVGroups()
    }

    /**
     * Matches `subAfterV` (everything after leading `'v'`) against user-defined custom V-mode groups.
     * Supports both `v<prefix>` (lists all items in group) and `v<prefix><query>` (fast key/label/content filter).
     */
    fun searchCustomVByPrefix(subAfterV: String, limit: Int = 24): List<CustomVSearchHit> {
        val low = subAfterV.trim().lowercase()
        if (low.isEmpty()) return emptyList()
        val groups = _customVGroups.value
        if (groups.isEmpty()) return emptyList()

        // Longest matching prefix first so e.g. `vcy` matches `cy` before `c`
        val matchedGroups = groups
            .filter { low.startsWith(it.prefix) }
            .sortedByDescending { it.prefix.length }
        if (matchedGroups.isEmpty()) return emptyList()

        val hits = ArrayList<CustomVSearchHit>(limit)
        for (g in matchedGroups) {
            val q = low.removePrefix(g.prefix)
            for ((idx, item) in g.items.withIndex()) {
                val sc = scoreCustomVItem(item, q, idx)
                if (sc > 0) {
                    hits.add(CustomVSearchHit(g.title, g.prefix, item, sc))
                }
            }
        }
        hits.sortByDescending { it.score }
        return hits.take(limit)
    }

    /**
     * Cross-group fast retrieval fallback when user types `v<key/keyword>` directly without group prefix.
     */
    fun searchAllCustomVItems(queryAfterV: String, limit: Int = 20): List<CustomVSearchHit> {
        val q = queryAfterV.trim().lowercase()
        val groups = _customVGroups.value
        if (groups.isEmpty()) return emptyList()
        val hits = ArrayList<CustomVSearchHit>(limit)
        for (g in groups) {
            for ((idx, item) in g.items.withIndex()) {
                val sc = if (q.isEmpty()) {
                    500 - idx
                } else {
                    val base = scoreCustomVItem(item, q, idx)
                    if (base > 0) base else if (g.title.lowercase().contains(q)) 200 - idx else 0
                }
                if (sc > 0) hits.add(CustomVSearchHit(g.title, g.prefix, item, sc))
            }
        }
        hits.sortByDescending { it.score }
        return hits.take(limit)
    }

    private fun scoreCustomVItem(item: CustomVGroupItem, q: String, orderIdx: Int): Int {
        if (q.isEmpty()) return 1000 - orderIdx
        val triggers = item.effectiveTriggers()
        val l = item.label.lowercase()
        val sg = item.subGroup.lowercase()
        val c = item.content.lowercase()
        return when {
            triggers.any { it == q } -> 2000 - orderIdx
            triggers.any { it.startsWith(q) } -> 1600 - orderIdx
            l == q -> 1500 - orderIdx
            sg == q -> 1400 - orderIdx
            l.startsWith(q) -> 1200 - orderIdx
            sg.startsWith(q) -> 1100 - orderIdx
            c.startsWith(q) -> 1000 - orderIdx
            triggers.any { it.contains(q) } || l.contains(q) || sg.contains(q) || c.contains(q) -> 700 - orderIdx
            else -> 0
        }
    }

    fun matchCustomVGroupDirectSymbols(
        cleanLowerCode: String,
        blockedSymbols: Set<String> = emptySet(),
        limit: Int = 2
    ): List<SymbolEntry> {
        if (cleanLowerCode.length < 2 || limit <= 0) return emptyList()
        val groups = _customVGroups.value
        if (groups.isEmpty()) return emptyList()
        val out = ArrayList<SymbolEntry>(limit)
        val seen = HashSet<String>(limit * 2)
        for (g in groups) {
            if (!g.allowDirectSuggest) continue
            for (item in g.items) {
                if (item.content in blockedSymbols) continue
                val triggers = item.effectiveTriggers()
                if (triggers.any { it == cleanLowerCode } && seen.add(item.content)) {
                    out.add(
                        SymbolEntry(
                            symbol = item.content,
                            name = item.label.ifEmpty { g.title },
                            category = SymbolRepository.CAT_CUSTOM,
                            aliases = triggers,
                            subGroup = item.subGroup
                        )
                    )
                    if (out.size >= limit) return out
                }
            }
        }
        return out
    }

    fun buildCustomGroupPanelEntries(rawPrefix: String): List<SymbolEntry> {
        val prefix = normalizeVPrefix(rawPrefix)
        val g = _customVGroups.value.firstOrNull { it.prefix == prefix } ?: return emptyList()
        return g.items.map { item ->
            val triggers = item.effectiveTriggers()
            val aliases = buildList {
                add("v${g.prefix}")
                for (t in triggers) {
                    add(t)
                    add("v${g.prefix}$t")
                }
                if (item.label.isNotEmpty()) add(item.label)
                if (item.subGroup.isNotEmpty()) add(item.subGroup)
            }.distinct()
            SymbolEntry(
                symbol = item.content,
                name = item.label.ifEmpty { item.content.lineSequence().firstOrNull().orEmpty() },
                category = SymbolRepository.CAT_CUSTOM,
                aliases = aliases,
                subGroup = item.subGroup
            )
        }
    }

    fun buildCustomPanelEntries(): List<SymbolEntry> {
        val out = ArrayList<SymbolEntry>()
        val seen = HashSet<String>()
        for (g in _customVGroups.value) {
            for (item in g.items) {
                if (seen.add(item.content)) {
                    val aliases = buildList {
                        add("v${g.prefix}")
                        for (t in item.effectiveTriggers()) {
                            add(t)
                            add("v${g.prefix}$t")
                        }
                        if (item.label.isNotEmpty()) add(item.label)
                        if (item.subGroup.isNotEmpty()) add(item.subGroup)
                    }.distinct()
                    val displayName = if (item.label.isNotEmpty()) "${g.title}·${item.label}" else g.title
                    out.add(
                        SymbolEntry(
                            symbol = item.content,
                            name = displayName,
                            category = SymbolRepository.CAT_CUSTOM,
                            aliases = aliases,
                            subGroup = item.subGroup
                        )
                    )
                }
            }
        }
        for (em in _customEmojis.value) {
            if (seen.add(em.symbol)) {
                out.add(
                    SymbolEntry(
                        symbol = em.symbol,
                        name = em.name,
                        category = SymbolRepository.CAT_CUSTOM,
                        aliases = em.triggers,
                        emojiGroup = "custom",
                        subGroup = em.subGroup
                    )
                )
            }
        }
        for (sym in _customSymbols.value) {
            if (seen.add(sym.symbol)) {
                out.add(
                    SymbolEntry(
                        symbol = sym.symbol,
                        name = sym.name,
                        category = SymbolRepository.CAT_CUSTOM,
                        aliases = sym.triggers,
                        subGroup = sym.subGroup
                    )
                )
            }
        }
        return out
    }

    fun formatCustomVGroupsTsv(groups: List<CustomVGroupRecord>): String {
        val sb = StringBuilder()
        for (g in groups) {
            val allowFlag = if (g.allowDirectSuggest) "1" else "0"
            if (g.items.isEmpty()) {
                sb.append(escape(g.prefix)).append('\t')
                    .append(escape(g.title)).append("\t\t\t\t\t")
                    .append(allowFlag).append('\n')
            } else {
                for (item in g.items) {
                    sb.append(escape(g.prefix)).append('\t')
                        .append(escape(g.title)).append('\t')
                        .append(escape(item.effectiveTriggers().joinToString(","))).append('\t')
                        .append(escape(item.label)).append('\t')
                        .append(escape(item.content)).append('\t')
                        .append(escape(item.subGroup)).append('\t')
                        .append(allowFlag).append('\n')
                }
            }
        }
        return sb.toString()
    }

    fun parseCustomVGroupsTsv(raw: String): List<CustomVGroupRecord> {
        val map = LinkedHashMap<String, Triple<String, Boolean, MutableList<CustomVGroupItem>>>()
        for (line in raw.lineSequence()) {
            if (line.isBlank()) continue
            val parts = line.split('\t')
            if (parts.size < 2) continue
            val prefix = normalizeVPrefix(unescape(parts[0]))
            if (prefix.isEmpty()) continue
            val title = unescape(parts[1]).ifEmpty { "v$prefix 分组" }
            val allowSuggest = parts.getOrNull(6)?.trim()?.let { it != "0" && !it.equals("false", ignoreCase = true) } ?: true
            val entry = map.getOrPut(prefix) { Triple(title, allowSuggest, ArrayList()) }
            val content = parts.getOrNull(4)?.let { unescape(it) }.orEmpty()
            if (content.isNotEmpty()) {
                val rawTriggers = parts.getOrNull(2)?.let { unescape(it) }.orEmpty()
                val triggers = rawTriggers.split(',', '，', ';', '；')
                    .map { it.trim().lowercase() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                val label = parts.getOrNull(3)?.let { unescape(it) }.orEmpty()
                val subGroup = parts.getOrNull(5)?.let { unescape(it) }.orEmpty().trim()
                if (entry.third.none { it.content == content }) {
                    entry.third.add(
                        CustomVGroupItem(
                            content = content,
                            label = label,
                            key = triggers.firstOrNull().orEmpty(),
                            triggers = triggers,
                            subGroup = subGroup
                        )
                    )
                }
            }
        }
        return map.entries.map { (p, triple) ->
            CustomVGroupRecord(
                prefix = p,
                title = triple.first,
                items = triple.third,
                allowDirectSuggest = triple.second
            )
        }
    }

    internal fun clearInMemoryForTest() {
        appFilesDir = null
        _customKaomojis.value = emptyList()
        _hiddenKaomojis.value = emptySet()
        _customEmojis.value = emptyList()
        _hiddenEmojis.value = emptySet()
        _customSymbols.value = emptyList()
        _hiddenSymbols.value = emptySet()
        _customVGroups.value = emptyList()
    }

    private fun escape(s: String): String = s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")
    private fun unescape(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            if (s[i] == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    'n' -> { sb.append('\n'); i += 2 }
                    't' -> { sb.append('\t'); i += 2 }
                    '\\' -> { sb.append('\\'); i += 2 }
                    else -> { sb.append(s[i]).append(s[i + 1]); i += 2 }
                }
            } else {
                sb.append(s[i]); i++
            }
        }
        return sb.toString()
    }

    private fun jsonEsc(s: String): String =
        s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\t", "\\t")

    private fun jsonUnesc(s: String): String =
        unescape(s.replace("\\\"", "\""))
}
