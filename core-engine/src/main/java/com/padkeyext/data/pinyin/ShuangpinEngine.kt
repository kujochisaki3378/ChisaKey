package com.padkeyext.data.pinyin

/**
 * Zero-bloat offline Double Pinyin (双拼) decoder supporting the 4 most popular Chinese schemes:
 * - 小鹤双拼 (Xiaohe)
 * - 自然码双拼 (Ziranma)
 * - 微软双拼 (Microsoft Pinyin)
 * - 搜狗双拼 (Sogou)
 *
 * Converts raw double-pinyin keystrokes into apostrophe-delimited full pinyin so the existing
 * Lattice DAG + Bigram LM + Fuzzy + UserDict pipeline works seamlessly with +0 MB assets.
 */
enum class ShuangpinScheme(val id: String, val label: String) {
    OFF("off", "全拼"),
    XIAOHE("xiaohe", "小鹤双拼"),
    ZIRANMA("ziranma", "自然码双拼"),
    MSPY("mspy", "微软双拼"),
    SOGOU("sogou", "搜狗双拼");

    companion object {
        fun fromId(id: String?): ShuangpinScheme =
            entries.firstOrNull { it.id == id } ?: OFF
    }
}

data class ShuangpinTokenSpan(
    val rawStart: Int,
    val rawEnd: Int,
    val fullSyllable: String,
    val rawKeyChunk: String
)

data class ShuangpinDecoded(
    val fullPinyin: String,
    val displayPinyin: String,
    val rawKeyDisplay: String = displayPinyin,
    val spans: List<ShuangpinTokenSpan> = emptyList()
)

object ShuangpinEngine {

    private val xiaoheFinals: Map<Char, List<String>> = mapOf(
        'q' to listOf("iu"),
        'w' to listOf("ei"),
        'e' to listOf("e"),
        'r' to listOf("uan"),
        't' to listOf("ue", "ve"),
        'y' to listOf("un"),
        'u' to listOf("u"),
        'i' to listOf("i"),
        'o' to listOf("uo", "o"),
        'p' to listOf("ie"),
        'a' to listOf("a"),
        's' to listOf("ong", "iong"),
        'd' to listOf("ai"),
        'f' to listOf("en"),
        'g' to listOf("eng"),
        'h' to listOf("ang"),
        'j' to listOf("an"),
        'k' to listOf("ing", "uai"),
        'l' to listOf("iang", "uang"),
        'z' to listOf("ou"),
        'x' to listOf("ia", "ua"),
        'c' to listOf("ao"),
        'v' to listOf("ui", "v"),
        'b' to listOf("in"),
        'n' to listOf("iao"),
        'm' to listOf("ian")
    )

    private val ziranmaFinals: Map<Char, List<String>> = mapOf(
        'q' to listOf("iu"),
        'w' to listOf("ia", "ua"),
        'e' to listOf("e"),
        'r' to listOf("uan", "er"),
        't' to listOf("ue", "ve"),
        'y' to listOf("ing", "uai"),
        'u' to listOf("u"),
        'i' to listOf("i"),
        'o' to listOf("uo", "o"),
        'p' to listOf("un"),
        'a' to listOf("a"),
        's' to listOf("ong", "iong"),
        'd' to listOf("iang", "uang"),
        'f' to listOf("en"),
        'g' to listOf("eng"),
        'h' to listOf("ang"),
        'j' to listOf("an"),
        'k' to listOf("ao"),
        'l' to listOf("ai"),
        'z' to listOf("ei"),
        'x' to listOf("ie"),
        'c' to listOf("iao"),
        'v' to listOf("ui", "v"),
        'b' to listOf("ou"),
        'n' to listOf("in"),
        'm' to listOf("ian")
    )

    private val mspyFinals: Map<Char, List<String>> = ziranmaFinals + mapOf(
        ';' to listOf("ing"),
        'y' to listOf("uai", "ing"),
        'v' to listOf("ui", "v", "ve", "ue"),
        't' to listOf("ue", "ve")
    )

    private val sogouFinals: Map<Char, List<String>> = ziranmaFinals + mapOf(
        ';' to listOf("ing"),
        'y' to listOf("uai", "ing"),
        'v' to listOf("ui", "v", "ve")
    )

    private val zeroInitialAE: Map<String, String> = mapOf(
        "aa" to "a", "ai" to "ai", "an" to "an", "ah" to "ang", "ao" to "ao",
        "ee" to "e", "ei" to "ei", "en" to "en", "eg" to "eng", "er" to "er",
        "oo" to "o", "ou" to "ou"
    )

    private fun finalsMapFor(scheme: ShuangpinScheme): Map<Char, List<String>> = when (scheme) {
        ShuangpinScheme.XIAOHE -> xiaoheFinals
        ShuangpinScheme.ZIRANMA -> ziranmaFinals
        ShuangpinScheme.MSPY -> mspyFinals
        ShuangpinScheme.SOGOU -> sogouFinals
        ShuangpinScheme.OFF -> emptyMap()
    }

    private fun initialFor(ch: Char): String = when (ch) {
        'u' -> "sh"
        'i' -> "ch"
        'v' -> "zh"
        else -> ch.toString()
    }

    /**
     * Returns true when `';'` should be appended into `composingRaw` as the MSPY/SOGOU `ing` final
     * rather than committed as a Chinese semicolon `；`.
     */
    fun shouldAcceptSemicolon(
        composingRaw: String,
        cursorPos: Int,
        scheme: ShuangpinScheme
    ): Boolean {
        if (scheme != ShuangpinScheme.MSPY && scheme != ShuangpinScheme.SOGOU) return false
        if (composingRaw.isEmpty()) return false
        if (composingRaw[0] in '2'..'9') return false
        if (PinyinUrlDetector.isUrlOrEmailRaw(composingRaw)) return false
        val isExplicitVMode = composingRaw.startsWith("v", ignoreCase = true) && (
            (composingRaw.length >= 2 && composingRaw[1].isDigit()) ||
                (ChemFormulaEngine.isChemModeRaw(composingRaw) &&
                    composingRaw.length >= 3 &&
                    composingRaw.substring(2).any { !it.isLetter() })
            )
        if (isExplicitVMode) return false
        if (composingRaw.startsWith("u") && composingRaw.any { it in '2'..'4' }) return false

        val cursor = cursorPos.coerceIn(0, composingRaw.length)
        if (cursor == 0) return false
        val prefix = composingRaw.substring(0, cursor)
        if (prefix.last() == '\'') return false
        val lastSpan = decode(prefix, scheme).spans.lastOrNull() ?: return false
        if (lastSpan.rawEnd != prefix.length || lastSpan.rawEnd - lastSpan.rawStart != 1) return false
        val initialKey = prefix[lastSpan.rawStart]
        if (initialKey !in 'a'..'z' && initialKey !in 'A'..'Z') return false
        return decodePair(initialKey, ';', scheme) != null
    }

    /**
     * Decodes a 2-key Shuangpin pair `(k1, k2)` into a canonical full-pinyin syllable, or null if invalid.
     */
    fun decodePair(k1: Char, k2: Char, scheme: ShuangpinScheme): String? {
        if (scheme == ShuangpinScheme.OFF) return null
        val c1 = k1.lowercaseChar()
        val c2 = k2.lowercaseChar()
        val finalsMap = finalsMapFor(scheme)

        // Zero-initial handling
        if (c1 == 'o' && (scheme == ShuangpinScheme.MSPY || scheme == ShuangpinScheme.SOGOU)) {
            if (c2 == 'o') return "o"
            val fList = finalsMap[c2].orEmpty()
            for (f in fList) {
                if (PinyinSegmenter.isValidSyllable(f)) return f
            }
        }
        val pairStr = "$c1$c2"
        zeroInitialAE[pairStr]?.let { return it }

        // Standard initial + final
        val init = initialFor(c1)
        val candidates = finalsMap[c2] ?: return null
        for (f in candidates) {
            // Canonicalize n/l + ue/ve -> nve/lve first (pinyin_dict.bin indexes 虐/略 under nve/lve, not nue/lue)
            if ((f == "ue" || f == "ve") && (c1 == 'n' || c1 == 'l')) {
                val alt = "${c1}ve"
                if (PinyinSegmenter.isValidSyllable(alt)) return alt
            }
            val syl = init + f
            if (PinyinSegmenter.isValidSyllable(syl)) return syl
            // Handle j/q/x/y + v -> ju/qu/xu/yu and j/q/x/y + ve -> jue/que/xue/yue
            if (f == "v" && c1 in charArrayOf('j', 'q', 'x', 'y')) {
                val alt = "${c1}u"
                if (PinyinSegmenter.isValidSyllable(alt)) return alt
            }
            if (f == "ve" && c1 in charArrayOf('j', 'q', 'x', 'y')) {
                val alt = "${c1}ue"
                if (PinyinSegmenter.isValidSyllable(alt)) return alt
            }
        }
        return null
    }

    /**
     * Decodes a raw Shuangpin input string (respecting explicit `'`) into apostrophe-delimited full pinyin,
     * paired raw-key display (e.g. `dc'ni'mk'bj`), and exact per-token raw-to-display spans.
     */
    fun decode(rawInput: String, scheme: ShuangpinScheme): ShuangpinDecoded {
        if (scheme == ShuangpinScheme.OFF || rawInput.isEmpty()) {
            return ShuangpinDecoded(rawInput, rawInput, rawInput, emptyList())
        }
        val lower = rawInput.lowercase()
        val spans = ArrayList<ShuangpinTokenSpan>(lower.length / 2 + 1)
        var i = 0
        val n = lower.length
        while (i < n) {
            val c1 = lower[i]
            if (c1 == '\'') {
                i++
                continue
            }
            if (i + 1 < n && lower[i + 1] != '\'') {
                val c2 = lower[i + 1]
                val decoded = decodePair(c1, c2, scheme)
                if (decoded != null) {
                    spans.add(
                        ShuangpinTokenSpan(
                            rawStart = i,
                            rawEnd = i + 2,
                            fullSyllable = decoded,
                            rawKeyChunk = rawInput.substring(i, i + 2)
                        )
                    )
                    i += 2
                    continue
                }
            }
            // Trailing incomplete initial (or unmatched single key)
            spans.add(
                ShuangpinTokenSpan(
                    rawStart = i,
                    rawEnd = i + 1,
                    fullSyllable = initialFor(c1),
                    rawKeyChunk = rawInput.substring(i, i + 1)
                )
            )
            i++
        }
        val joinedFull = spans.joinToString("'") { it.fullSyllable }
        val joinedRawKeys = spans.joinToString("'") { it.rawKeyChunk }
        return ShuangpinDecoded(
            fullPinyin = joinedFull,
            displayPinyin = joinedFull,
            rawKeyDisplay = joinedRawKeys,
            spans = spans
        )
    }

    /**
     * Maps a raw Shuangpin cursor position (`0..rawInput.length`) to its exact character offset in
     * either the expanded full-pinyin display (`showRawKeys = false`) or the paired raw-key display
     * (`showRawKeys = true`).
     */
    fun mapRawCursorToDisplay(
        rawInput: String,
        rawCursor: Int,
        scheme: ShuangpinScheme,
        showRawKeys: Boolean
    ): Int {
        val decoded = decode(rawInput, scheme)
        val display = if (showRawKeys) decoded.rawKeyDisplay else decoded.displayPinyin
        val c = rawCursor.coerceIn(0, rawInput.length)
        if (display.isEmpty() || c <= 0) return 0
        if (c >= rawInput.length) return display.length

        var dispStart = 0
        for ((idx, span) in decoded.spans.withIndex()) {
            if (idx > 0) dispStart++ // account for '\'' separator
            val tokenText = if (showRawKeys) span.rawKeyChunk else span.fullSyllable
            val dispEnd = dispStart + tokenText.length
            if (c <= span.rawStart) {
                return dispStart.coerceIn(0, display.length)
            }
            if (c < span.rawEnd) {
                if (showRawKeys) {
                    return (dispStart + (c - span.rawStart)).coerceIn(0, dispEnd)
                }
                val initLen = initialFor(rawInput[span.rawStart].lowercaseChar()).length
                    .coerceIn(1, tokenText.length)
                return (dispStart + initLen).coerceIn(0, dispEnd)
            }
            // If c == span.rawEnd and there is a following span, continue so the caret sits
            // right before the next syllable (after the '\''), matching SmartInputHelper's convention.
            dispStart = dispEnd
        }
        return display.length
    }

    /**
     * Inverse of [mapRawCursorToDisplay]: maps a character offset inside the Shuangpin display
     * string back to the corresponding raw cursor position in `0..rawInput.length`.
     */
    fun mapDisplayOffsetToRawCursor(
        rawInput: String,
        displayOffset: Int,
        scheme: ShuangpinScheme,
        showRawKeys: Boolean
    ): Int {
        val decoded = decode(rawInput, scheme)
        val display = if (showRawKeys) decoded.rawKeyDisplay else decoded.displayPinyin
        if (rawInput.isEmpty() || display.isEmpty() || displayOffset <= 0) return 0
        val offset = displayOffset.coerceIn(0, display.length)
        if (offset >= display.length) return rawInput.length

        var dispStart = 0
        for ((idx, span) in decoded.spans.withIndex()) {
            if (idx > 0) dispStart++
            val tokenText = if (showRawKeys) span.rawKeyChunk else span.fullSyllable
            val dispEnd = dispStart + tokenText.length
            if (offset <= dispStart) {
                return span.rawStart.coerceIn(0, rawInput.length)
            }
            if (offset < dispEnd) {
                if (showRawKeys) {
                    return (span.rawStart + (offset - dispStart)).coerceIn(span.rawStart, span.rawEnd)
                }
                if (span.rawEnd - span.rawStart <= 1) {
                    return if (offset - dispStart <= tokenText.length / 2) span.rawStart else span.rawEnd
                }
                val initLen = initialFor(rawInput[span.rawStart].lowercaseChar()).length
                    .coerceIn(1, tokenText.length)
                val mid = (initLen + tokenText.length) / 2
                return if (offset - dispStart <= mid) span.rawStart + 1 else span.rawEnd
            }
            if (offset == dispEnd) {
                return span.rawEnd.coerceIn(0, rawInput.length)
            }
            dispStart = dispEnd
        }
        return rawInput.length
    }
}
