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

data class ShuangpinDecoded(
    val fullPinyin: String,
    val displayPinyin: String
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
        'y' to listOf("uai", "v", "ing"),
        'v' to listOf("ui", "ve", "ue"),
        't' to listOf("ue")
    )

    private val sogouFinals: Map<Char, List<String>> = ziranmaFinals + mapOf(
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
            val syl = init + f
            if (PinyinSegmenter.isValidSyllable(syl)) return syl
            // Handle j/q/x/y + v -> ju/qu/xu/yu and n/l + ve -> nve/lve
            if (f == "v" && c1 in charArrayOf('j', 'q', 'x', 'y')) {
                val alt = "${c1}u"
                if (PinyinSegmenter.isValidSyllable(alt)) return alt
            }
            if (f == "ve" && c1 in charArrayOf('j', 'q', 'x', 'y')) {
                val alt = "${c1}ue"
                if (PinyinSegmenter.isValidSyllable(alt)) return alt
            }
            if (f == "ue" && c1 in charArrayOf('n', 'l')) {
                val alt = "${c1}ve"
                if (PinyinSegmenter.isValidSyllable(alt)) return alt
            }
        }
        return null
    }

    /**
     * Decodes a raw Shuangpin input string (respecting explicit `'`) into apostrophe-delimited full pinyin.
     */
    fun decode(rawInput: String, scheme: ShuangpinScheme): ShuangpinDecoded {
        if (scheme == ShuangpinScheme.OFF || rawInput.isEmpty()) {
            return ShuangpinDecoded(rawInput, rawInput)
        }
        val lower = rawInput.lowercase()
        val syllables = ArrayList<String>(lower.length / 2 + 1)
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
                    syllables.add(decoded)
                    i += 2
                    continue
                }
            }
            // Trailing incomplete initial (or unmatched single key)
            syllables.add(initialFor(c1))
            i++
        }
        val joined = syllables.joinToString("'")
        return ShuangpinDecoded(fullPinyin = joined, displayPinyin = joined)
    }
}
