package com.padkeyext.data.symbol

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

data class CustomWordRecord(
    val code: String,
    val word: String,
    val weight: Int = 80_000
)

data class CustomSymbolRecord(
    val symbol: String,
    val name: String,
    val triggers: List<String>
)

data class CustomVGroupItem(
    val content: String,
    val label: String = "",
    val key: String = ""
)

data class CustomVGroupRecord(
    val prefix: String,
    val title: String,
    val items: List<CustomVGroupItem> = emptyList()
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
    private const val FILE_CUSTOM_SYMBOLS = "custom_symbols.tsv"
    private const val FILE_HIDDEN_SYMBOLS = "hidden_symbols.txt"
    private const val FILE_CUSTOM_V_GROUPS = "custom_v_groups.tsv"

    const val WORDS_TXT_TEMPLATE = "# 每行一条：编码<Tab>词条（兼容 Rime / 搜狗纯文本）\nck\tChisaKey\nyx\tname@example.com\ndz\t上海市徐汇区xx路xx号"
    const val KAOMOJI_TXT_TEMPLATE = "# 触发词(逗号分隔)<Tab>颜文字<Tab>备注(可选)\nyygq,yyr\t(\u3000^ω^)\t阴阳人\ncl,ciallo\t(<ゝω・) ☆\tCiallo\nhh,haha\t(ﾟ∀。)\t哈哈"
    const val SYMBOLS_TXT_TEMPLATE = "# 编码(逗号分隔)<Tab>符号<Tab>名称(可选)\nohm,oumu\tΩ\t欧姆\nangstrom,ai\tÅ\t埃\ndelta,sj\tΔ\t增量"

    @Volatile
    private var appFilesDir: File? = null

    private val _customKaomojis = MutableStateFlow<List<CustomSymbolRecord>>(emptyList())
    val customKaomojis: StateFlow<List<CustomSymbolRecord>> = _customKaomojis.asStateFlow()

    private val _hiddenKaomojis = MutableStateFlow<Set<String>>(emptySet())
    val hiddenKaomojis: StateFlow<Set<String>> = _hiddenKaomojis.asStateFlow()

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
        val sym = record.symbol.trim()
        val triggers = record.triggers.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
        if (sym.isEmpty() || triggers.isEmpty()) return
        val clean = CustomSymbolRecord(sym, record.name.trim().ifEmpty { sym }, triggers)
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

    fun upsertCustomSymbol(record: CustomSymbolRecord) {
        val sym = record.symbol.trim()
        val triggers = record.triggers.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
        if (sym.isEmpty() || triggers.isEmpty()) return
        val clean = CustomSymbolRecord(sym, record.name.trim().ifEmpty { sym }, triggers)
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
        hiddenSymbols: Set<String>
    ) {
        _customKaomojis.value = customKaomojis
        _hiddenKaomojis.value = hiddenKaomojis
        _customSymbols.value = customSymbols
        _hiddenSymbols.value = hiddenSymbols
        saveCustomKaomojis()
        saveHiddenKaomojis()
        saveCustomSymbols()
        saveHiddenSymbols()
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
                aliases = it.triggers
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
                    aliases = rec.triggers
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
                aliases = it.triggers
            )
        }
        val filteredBuiltIn = builtIn.filter { it.symbol !in customMap && it.symbol !in hidden }
        return customEntries + filteredBuiltIn
    }

    // ---- Pure-Kotlin Parsers & Serializers (TSV + JSON, JVM-testable) ----

    fun parseWordText(raw: String): List<CustomWordRecord> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        if (trimmed.startsWith("[") || trimmed.startsWith("{")) {
            val fromJson = parseWordsFromJson(trimmed)
            if (fromJson.isNotEmpty()) return fromJson
        }
        val out = mutableListOf<CustomWordRecord>()
        val seen = HashSet<String>()
        for (line in trimmed.lineSequence()) {
            val s = line.trim()
            if (s.isEmpty() || s.startsWith("#") || s.startsWith("//")) continue
            val parts = if ('\t' in s) s.split('\t') else s.split(Regex("\\s+"), limit = 2)
            if (parts.size < 2) continue
            val code = parts[0].trim().lowercase().replace(" ", "")
            val word = unescape(parts[1].trim())
            if (code.isEmpty() || word.isEmpty()) continue
            val key = "$code|$word"
            if (seen.add(key)) {
                out.add(CustomWordRecord(code = code, word = word))
            }
        }
        return out
    }

    fun formatWordsTsv(words: List<CustomWordRecord>): String {
        val sb = StringBuilder()
        sb.appendLine("# ChisaKey 自定义词库（每行：编码<Tab>词条）")
        for (w in words) {
            sb.append(w.code).append('\t').append(escape(w.word)).append('\n')
        }
        return sb.toString()
    }

    fun formatWordsJson(words: List<CustomWordRecord>): String {
        val sb = StringBuilder("[\n")
        words.forEachIndexed { idx, w ->
            sb.append("  {\"code\":\"").append(jsonEsc(w.code))
                .append("\",\"word\":\"").append(jsonEsc(w.word)).append("\"}")
            if (idx < words.lastIndex) sb.append(',')
            sb.append('\n')
        }
        sb.append("]")
        return sb.toString()
    }

    fun parseSymbolText(raw: String): List<CustomSymbolRecord> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        if (trimmed.startsWith("[") || trimmed.startsWith("{")) {
            val fromJson = parseSymbolsFromJson(trimmed)
            if (fromJson.isNotEmpty()) return fromJson
        }
        val out = mutableListOf<CustomSymbolRecord>()
        val seen = HashSet<String>()
        for (line in trimmed.lineSequence()) {
            val s = line.trim()
            if (s.isEmpty() || s.startsWith("#") || s.startsWith("//")) continue
            val parts = if ('\t' in s) s.split('\t') else s.split(Regex("\\s+"), limit = 3)
            if (parts.size < 2) continue
            val triggers = parts[0].split(',', '，', ';', '；')
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() }
                .distinct()
            val symbol = unescape(parts[1].trim())
            val name = if (parts.size >= 3) unescape(parts[2].trim()) else symbol
            if (triggers.isEmpty() || symbol.isEmpty()) continue
            if (seen.add(symbol)) {
                out.add(CustomSymbolRecord(symbol = symbol, name = name.ifEmpty { symbol }, triggers = triggers))
            }
        }
        return out
    }

    fun formatSymbolsTsv(items: List<CustomSymbolRecord>, headerComment: String = "# 触发词(逗号分隔)<Tab>符号<Tab>名称"): String {
        val sb = StringBuilder()
        sb.appendLine(headerComment)
        for (it in items) {
            sb.append(it.triggers.joinToString(","))
                .append('\t')
                .append(escape(it.symbol))
                .append('\t')
                .append(escape(it.name))
                .append('\n')
        }
        return sb.toString()
    }

    fun formatSymbolsJson(items: List<CustomSymbolRecord>): String {
        val sb = StringBuilder("[\n")
        items.forEachIndexed { idx, it ->
            val trigJson = it.triggers.joinToString(",") { t -> "\"${jsonEsc(t)}\"" }
            sb.append("  {\"triggers\":[").append(trigJson)
                .append("],\"symbol\":\"").append(jsonEsc(it.symbol))
                .append("\",\"name\":\"").append(jsonEsc(it.name)).append("\"}")
            if (idx < items.lastIndex) sb.append(',')
            sb.append('\n')
        }
        sb.append("]")
        return sb.toString()
    }

    private fun parseWordsFromJson(json: String): List<CustomWordRecord> {
        val out = mutableListOf<CustomWordRecord>()
        val objRegex = Regex("\\{[^{}]*\\}")
        val codeRegex = Regex("\"code\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
        val wordRegex = Regex("\"word\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
        for (m in objRegex.findAll(json)) {
            val block = m.value
            val code = codeRegex.find(block)?.groupValues?.getOrNull(1)?.let { jsonUnesc(it) }?.trim()?.lowercase()
            val word = wordRegex.find(block)?.groupValues?.getOrNull(1)?.let { jsonUnesc(it) }?.trim()
            if (!code.isNullOrEmpty() && !word.isNullOrEmpty()) {
                out.add(CustomWordRecord(code = code, word = word))
            }
        }
        return out.distinctBy { "${it.code}|${it.word}" }
    }

    private fun parseSymbolsFromJson(json: String): List<CustomSymbolRecord> {
        val out = mutableListOf<CustomSymbolRecord>()
        val objRegex = Regex("\\{[^{}]*\\}")
        val symRegex = Regex("\"symbol\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
        val nameRegex = Regex("\"name\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
        val trigArrRegex = Regex("\"triggers\"\\s*:\\s*\\[([^\\]]*)\\]")
        val strRegex = Regex("\"((?:\\\\.|[^\"\\\\])*)\"")
        for (m in objRegex.findAll(json)) {
            val block = m.value
            val symbol = symRegex.find(block)?.groupValues?.getOrNull(1)?.let { jsonUnesc(it) }?.trim()
            val name = nameRegex.find(block)?.groupValues?.getOrNull(1)?.let { jsonUnesc(it) }?.trim()
            val arrBody = trigArrRegex.find(block)?.groupValues?.getOrNull(1)
            val triggers = if (arrBody != null) {
                strRegex.findAll(arrBody).map { jsonUnesc(it.groupValues[1]).trim().lowercase() }
                    .filter { it.isNotEmpty() }.distinct().toList()
            } else {
                emptyList()
            }
            if (!symbol.isNullOrEmpty() && triggers.isNotEmpty()) {
                out.add(CustomSymbolRecord(symbol = symbol, name = name?.ifEmpty { symbol } ?: symbol, triggers = triggers))
            }
        }
        return out.distinctBy { it.symbol }
    }

    private fun saveCustomKaomojis() {
        val dir = appFilesDir ?: return
        runCatching {
            File(dir, FILE_CUSTOM_KAOMOJI).writeText(formatSymbolsTsv(_customKaomojis.value), Charsets.UTF_8)
        }
    }

    private fun saveHiddenKaomojis() {
        val dir = appFilesDir ?: return
        runCatching {
            File(dir, FILE_HIDDEN_KAOMOJI).writeText(
                _hiddenKaomojis.value.joinToString("\n") { escape(it) },
                Charsets.UTF_8
            )
        }
    }

    private fun saveCustomSymbols() {
        val dir = appFilesDir ?: return
        runCatching {
            File(dir, FILE_CUSTOM_SYMBOLS).writeText(formatSymbolsTsv(_customSymbols.value), Charsets.UTF_8)
        }
    }

    private fun saveHiddenSymbols() {
        val dir = appFilesDir ?: return
        runCatching {
            File(dir, FILE_HIDDEN_SYMBOLS).writeText(
                _hiddenSymbols.value.joinToString("\n") { escape(it) },
                Charsets.UTF_8
            )
        }
    }

    private fun saveCustomVGroups() {
        val dir = appFilesDir ?: return
        runCatching {
            File(dir, FILE_CUSTOM_V_GROUPS).writeText(formatCustomVGroupsTsv(_customVGroups.value), Charsets.UTF_8)
        }
    }

    fun normalizeVPrefix(raw: String): String =
        raw.trim().lowercase().removePrefix("v").filter { it in 'a'..'z' || it in '0'..'9' }.take(8)

    fun upsertVGroup(rawPrefix: String, title: String): Boolean {
        val prefix = normalizeVPrefix(rawPrefix)
        if (prefix.isEmpty()) return false
        val cleanTitle = title.trim().ifEmpty { "v$prefix 分组" }
        val cur = _customVGroups.value
        val existing = cur.firstOrNull { it.prefix == prefix }
        val next = if (existing != null) {
            cur.map { if (it.prefix == prefix) it.copy(title = cleanTitle) else it }
        } else {
            cur + CustomVGroupRecord(prefix = prefix, title = cleanTitle, items = emptyList())
        }
        _customVGroups.value = next
        saveCustomVGroups()
        return true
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
                map[g.prefix] = prev.copy(title = g.title.ifEmpty { prev.title }, items = mergedItems)
            }
        }
        _customVGroups.value = map.values.toList()
        saveCustomVGroups()
    }

    fun addVGroupItem(rawPrefix: String, item: CustomVGroupItem): Boolean {
        val prefix = normalizeVPrefix(rawPrefix)
        val content = item.content.trim()
        if (prefix.isEmpty() || content.isEmpty()) return false
        val cleanItem = CustomVGroupItem(
            content = content,
            label = item.label.trim(),
            key = item.key.trim().lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.take(12)
        )
        val cur = _customVGroups.value
        val hasGroup = cur.any { it.prefix == prefix }
        val next = if (hasGroup) {
            cur.map { g ->
                if (g.prefix == prefix) {
                    val deduped = listOf(cleanItem) + g.items.filterNot { it.content == content }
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
        val k = item.key.lowercase()
        val l = item.label.lowercase()
        val c = item.content.lowercase()
        return when {
            k == q -> 2000 - orderIdx
            k.isNotEmpty() && k.startsWith(q) -> 1600 - orderIdx
            l == q -> 1500 - orderIdx
            l.startsWith(q) -> 1200 - orderIdx
            c.startsWith(q) -> 1000 - orderIdx
            k.contains(q) || l.contains(q) || c.contains(q) -> 700 - orderIdx
            else -> 0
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
                        if (item.key.isNotEmpty()) {
                            add(item.key)
                            add("v${g.prefix}${item.key}")
                        }
                        if (item.label.isNotEmpty()) add(item.label)
                    }
                    val displayName = if (item.label.isNotEmpty()) "${g.title}·${item.label}" else g.title
                    out.add(
                        SymbolEntry(
                            symbol = item.content,
                            name = displayName,
                            category = SymbolRepository.CAT_CUSTOM,
                            aliases = aliases
                        )
                    )
                }
            }
        }
        for (sym in _customSymbols.value) {
            if (seen.add(sym.symbol)) {
                out.add(
                    SymbolEntry(
                        symbol = sym.symbol,
                        name = sym.name,
                        category = SymbolRepository.CAT_CUSTOM,
                        aliases = sym.triggers
                    )
                )
            }
        }
        return out
    }

    fun formatCustomVGroupsTsv(groups: List<CustomVGroupRecord>): String {
        val sb = StringBuilder()
        for (g in groups) {
            if (g.items.isEmpty()) {
                sb.append(escape(g.prefix)).append('\t')
                    .append(escape(g.title)).append("\t\t\t\n")
            } else {
                for (item in g.items) {
                    sb.append(escape(g.prefix)).append('\t')
                        .append(escape(g.title)).append('\t')
                        .append(escape(item.key)).append('\t')
                        .append(escape(item.label)).append('\t')
                        .append(escape(item.content)).append('\n')
                }
            }
        }
        return sb.toString()
    }

    fun parseCustomVGroupsTsv(raw: String): List<CustomVGroupRecord> {
        val map = LinkedHashMap<String, Pair<String, MutableList<CustomVGroupItem>>>()
        for (line in raw.lineSequence()) {
            if (line.isBlank()) continue
            val parts = line.split('\t')
            if (parts.size < 2) continue
            val prefix = normalizeVPrefix(unescape(parts[0]))
            if (prefix.isEmpty()) continue
            val title = unescape(parts[1]).ifEmpty { "v$prefix 分组" }
            val entry = map.getOrPut(prefix) { title to ArrayList() }
            val content = parts.getOrNull(4)?.let { unescape(it) }.orEmpty()
            if (content.isNotEmpty()) {
                val key = parts.getOrNull(2)?.let { unescape(it) }.orEmpty()
                val label = parts.getOrNull(3)?.let { unescape(it) }.orEmpty()
                if (entry.second.none { it.content == content }) {
                    entry.second.add(CustomVGroupItem(content = content, label = label, key = key))
                }
            }
        }
        return map.entries.map { (p, pair) -> CustomVGroupRecord(prefix = p, title = pair.first, items = pair.second) }
    }

    internal fun clearInMemoryForTest() {
        appFilesDir = null
        _customKaomojis.value = emptyList()
        _hiddenKaomojis.value = emptySet()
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
