package com.padkeyext.data.pinyin

import com.padkeyext.core.Clock
import com.padkeyext.data.input.SmartInputHelper

/**
 * Pure in-memory "borrow words from the clipboard" pool (剪贴板瞬时借词).
 *
 * Recalling rare shop names / person names that the user just copied is a huge win over blind
 * pinyin typing, but clipboard content is privacy-sensitive and must never be persisted. This
 * component therefore keeps at most [MAX_SOURCE_CLIPS] recent clipboard texts and their extracted
 * terms only in RAM, expiring every source after [TTL_MS] (30 minutes). Nothing here touches
 * Room, SharedPreferences or cloud sync.
 */
class ClipboardTransientLexicon(
    private val defaultPinyinLookup: (Char) -> List<String> = { ch ->
        com.padkeyext.AppContainer.current.pinyinDictIndex.lookupPinyinsForChar(ch)
    },
    private val scriptConverterProvider: () -> ChineseScriptConverter = {
        com.padkeyext.AppContainer.current.chineseScriptConverter
    },
    private val clock: Clock = Clock.SYSTEM
) {

    private class TermEntry(
        val term: String,
        val fullCodes: Set<String>,
        val abbrCodes: Set<String>
    )

    private class SourceEntry(
        val text: String,
        val ingestedAtMs: Long,
        val terms: MutableList<TermEntry>
    )

    private val lock = Any()
    // Insertion order = oldest -> newest clipboard source (LRU refresh moves a source to the end).
    private val sources = LinkedHashMap<String, SourceEntry>(16)

    /**
     * Extracts plausible Chinese "borrow words" from a clipboard snippet.
     * Returns an empty list for OTPs, pure digits/symbols, suspected secrets and URLs, and never
     * emits single characters or runs longer than 10 characters.
     */
    fun extractCandidateTerms(text: String): List<String> {
        val trimmed = text.trim().take(MAX_SCAN_CHARS)
        if (trimmed.isEmpty()) return emptyList()
        if (isWholeUrl(trimmed)) return emptyList()
        if (SmartInputHelper.extractVerificationCode(trimmed) != null) return emptyList()
        if (trimmed.count { isChineseChar(it) } < 2) return emptyList()

        val stripped = INLINE_URL.replace(EMAIL.replace(trimmed, " "), " ")
        if (looksLikeSecret(stripped)) return emptyList()
        val terms = LinkedHashSet<String>()
        val segment = StringBuilder()
        for (ch in stripped) {
            if (isChineseChar(ch)) {
                segment.append(ch)
            } else if (segment.isNotEmpty()) {
                collectTerms(segment.toString(), terms)
                segment.setLength(0)
            }
        }
        if (segment.isNotEmpty()) collectTerms(segment.toString(), terms)
        return terms.toList()
    }

    /**
     * Extracts terms from [text] and indexes their full-pinyin and (for 3+ char terms) initial-letter
     * abbreviation codes. Safe to call from any thread; a repeated [text] refreshes its LRU position.
     */
    fun ingestClipboardText(
        text: String,
        nowMs: Long = clock.nowMs(),
        pinyinLookup: (Char) -> List<String> = defaultPinyinLookup
    ) {
        val terms = extractCandidateTerms(text)
        if (terms.isEmpty()) return
        synchronized(lock) {
            pruneExpiredLocked(nowMs)
            val entries = ArrayList<TermEntry>(terms.size)
            for (term in terms) {
                buildTermEntry(term, pinyinLookup)?.let { entries.add(it) }
            }
            if (entries.isEmpty()) return
            sources.remove(text)
            sources[text] = SourceEntry(text, nowMs, entries)
            while (sources.size > MAX_SOURCE_CLIPS) {
                val eldestKey = sources.keys.firstOrNull() ?: break
                sources.remove(eldestKey)
            }
            trimToMaxTermsLocked()
        }
    }

    /**
     * Looks up borrowed terms for [cleanPinyin] (full pinyin first, then >=3-letter abbreviations).
     * Newest clipboard sources win; at most [limit] unique terms are returned.
     */
    fun lookup(
        cleanPinyin: String,
        nowMs: Long = clock.nowMs(),
        limit: Int = 2
    ): List<String> {
        val clean = cleanPinyin.lowercase().replace("'", "")
        if (clean.length < 3 || limit <= 0) return emptyList()
        synchronized(lock) {
            pruneExpiredLocked(nowMs)
            val out = LinkedHashSet<String>(4)
            // Full-pinyin matches first, newest source first.
            for (src in sources.values.reversed()) {
                for (term in src.terms) {
                    if (clean in term.fullCodes) {
                        out.add(term.term)
                        if (out.size >= limit) return out.toList()
                    }
                }
            }
            // Then initial-letter abbreviation matches.
            for (src in sources.values.reversed()) {
                for (term in src.terms) {
                    if (clean in term.abbrCodes) {
                        out.add(term.term)
                        if (out.size >= limit) return out.toList()
                    }
                }
            }
            return out.toList()
        }
    }

    /** Drops the transient terms that came from one clipboard history row. */
    fun removeSource(text: String) {
        synchronized(lock) { sources.remove(text) }
    }

    /** Batch form of [removeSource] used when several history rows are deleted at once. */
    fun removeSources(texts: Collection<String>) {
        if (texts.isEmpty()) return
        synchronized(lock) {
            for (text in texts) sources.remove(text)
        }
    }

    /** Clears the whole transient pool (setting turned off, history cleared, privacy reset...). */
    fun clear() {
        synchronized(lock) {
            sources.clear()
        }
    }

    val sourceCount: Int
        get() = synchronized(lock) { sources.size }

    val termCount: Int
        get() = synchronized(lock) { sources.values.sumOf { it.terms.size } }

    // ────────────────────────────── extraction helpers ──────────────────────────────

    private fun isChineseChar(ch: Char): Boolean =
        ch in '\u4E00'..'\u9FFF' || ch in '\u3400'..'\u4DBF'

    private fun looksLikeSecret(text: String): Boolean =
        SECRET_LONG_RUN.containsMatchIn(text) || SECRET_PREFIX.containsMatchIn(text)

    private fun isWholeUrl(text: String): Boolean {
        if (text.any { it.isWhitespace() }) return false
        val lower = text.lowercase()
        return lower.startsWith("http://") ||
            lower.startsWith("https://") ||
            lower.startsWith("ftp://") ||
            lower.startsWith("www.")
    }

    private fun collectTerms(segment: String, out: MutableSet<String>) {
        val len = segment.length

        fun add(term: String) {
            if (term.length >= 2 && term !in STOPWORDS) out.add(term)
        }

        when {
            len in 2..6 -> {
                add(segment)
                if (len in 4..6 && segment.last() in PLACE_SUFFIX_CHARS) {
                    add(segment.dropLast(1))
                }
            }
            len in 7..10 -> {
                // Tail 3/4/2, then head 3/4/2 (keeps the most name-like substrings).
                add(segment.substring(len - 3))
                add(segment.substring(len - 4))
                add(segment.substring(len - 2))
                if (segment.last() in PLACE_SUFFIX_CHARS) {
                    add(segment.substring(len - 4, len - 1))
                }
                add(segment.substring(0, 3))
                add(segment.substring(0, 4))
                add(segment.substring(0, 2))
            }
            // len < 2 or len > 10: skip so we never generate junk words.
        }
    }

    // ────────────────────────────── pinyin indexing helpers ──────────────────────────────

    private fun buildTermEntry(
        term: String,
        pinyinLookup: (Char) -> List<String>
    ): TermEntry? {
        val readingsPerChar = ArrayList<List<String>>(term.length)
        for (ch in term) {
            val readings = resolveReadings(ch, pinyinLookup)
            if (readings.isEmpty()) return null
            readingsPerChar.add(readings)
        }
        val fullCodes = LinkedHashSet<String>()
        val abbrCodes = LinkedHashSet<String>()
        val full = StringBuilder(term.length * 5)
        val abbr = StringBuilder(term.length)

        fun dfs(index: Int) {
            if (fullCodes.size >= MAX_CODE_COMBOS_PER_TERM) return
            if (index == readingsPerChar.size) {
                fullCodes.add(full.toString())
                if (term.length >= 3) abbrCodes.add(abbr.toString())
                return
            }
            for (py in readingsPerChar[index]) {
                if (fullCodes.size >= MAX_CODE_COMBOS_PER_TERM) break
                val fullLen = full.length
                val abbrLen = abbr.length
                full.append(py)
                abbr.append(py[0])
                dfs(index + 1)
                full.setLength(fullLen)
                abbr.setLength(abbrLen)
            }
        }

        dfs(0)
        if (fullCodes.isEmpty()) return null
        return TermEntry(term, fullCodes, abbrCodes)
    }

    private fun resolveReadings(
        ch: Char,
        pinyinLookup: (Char) -> List<String>
    ): List<String> {
        var raw = pinyinLookup(ch)
        val converter = scriptConverterProvider()
        if (raw.isEmpty() && converter.isLoaded) {
            val simplified = converter.toSimplifiedForContext(ch.toString())
            if (simplified.length == 1 && simplified[0] != ch) {
                raw = pinyinLookup(simplified[0])
            }
        }
        if (raw.isEmpty()) return emptyList()
        val out = ArrayList<String>(MAX_PINYINS_PER_CHAR)
        for (reading in raw) {
            val normalized = reading.lowercase().filter { it in 'a'..'z' }
            if (normalized.isNotEmpty() && normalized !in out) {
                out.add(normalized)
                if (out.size >= MAX_PINYINS_PER_CHAR) break
            }
        }
        return out
    }

    // ────────────────────────────── pool maintenance ──────────────────────────────

    private fun pruneExpiredLocked(nowMs: Long) {
        if (sources.isEmpty()) return
        val iterator = sources.entries.iterator()
        while (iterator.hasNext()) {
            val src = iterator.next().value
            if (nowMs - src.ingestedAtMs > TTL_MS) iterator.remove()
        }
    }

    private fun trimToMaxTermsLocked() {
        var total = 0
        for (src in sources.values) total += src.terms.size
        // Evict whole oldest sources first.
        while (total > MAX_TOTAL_TERMS && sources.size > 1) {
            val iterator = sources.entries.iterator()
            if (!iterator.hasNext()) break
            val eldest = iterator.next().value
            total -= eldest.terms.size
            iterator.remove()
        }
        // A single oversized newest source: trim its tail terms.
        if (total > MAX_TOTAL_TERMS) {
            val newest = sources.values.lastOrNull() ?: return
            while (total > MAX_TOTAL_TERMS && newest.terms.isNotEmpty()) {
                newest.terms.removeAt(newest.terms.lastIndex)
                total--
            }
        }
    }

    companion object {
        const val MAX_SOURCE_CLIPS = 12
        const val TTL_MS = 30L * 60L * 1000L
        const val MAX_TOTAL_TERMS = 96
        const val MAX_SCAN_CHARS = 240
        private const val MAX_PINYINS_PER_CHAR = 2
        private const val MAX_CODE_COMBOS_PER_TERM = 8

        private const val PLACE_SUFFIX_CHARS = "店馆站路街区市省院楼厅室部处局行社园城村镇乡府堂轩阁坊居铺吧屋家"

        private val SECRET_LONG_RUN = Regex("""[A-Za-z0-9_\-+/=]{20,}""")
        private val SECRET_PREFIX = Regex(
            """(?:\b(?:sk-[A-Za-z0-9_\-]{8,}|ghp_[A-Za-z0-9]{12,}|gho_[A-Za-z0-9]{12,}|AIza[A-Za-z0-9_\-]{12,}|eyJ[A-Za-z0-9_\-]{12,}|AKIA[A-Z0-9]{12,})|(?i)\bbearer\s+[A-Za-z0-9_\-./+=]{12,})"""
        )
        private val INLINE_URL = Regex("""(?i)(?:https?://|ftp://|www\.)\S+""")
        private val EMAIL = Regex("""\S+@\S+\.\S+""")

        private val STOPWORDS: Set<String> = setOf(
            "的是", "了吗", "不是", "就是", "还是", "但是", "可是", "因为", "所以", "如果",
            "虽然", "而且", "或者", "然后", "这个", "那个", "这些", "那些", "一个", "一下",
            "一些", "什么", "怎么", "可以", "没有", "已经", "正在", "不要", "不能", "不会",
            "应该", "需要", "我们", "你们", "他们", "她们", "自己", "大家", "的话", "时候",
            "这样", "那样", "这么", "那么", "非常", "比较", "真的", "确实", "其实", "不过",
            "只是", "可能", "您好", "你好", "请问", "收到", "好的", "谢谢"
        )
    }
}
