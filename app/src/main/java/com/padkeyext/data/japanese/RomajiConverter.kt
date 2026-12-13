package com.padkeyext.data.japanese

data class RomajiConversion(
    val kana: String,
    val pending: String
) {
    val display: String get() = kana + pending
}

/**
 * Stateful Romaji -> Hiragana / Katakana converter supporting full 50-on, dakuten,
 * yoon, sokuon (kk -> っk, tch -> っち), hatsuon (nn/nC -> ん), small kana, and long vowel '-'.
 */
object RomajiConverter {

    private val vowels = setOf('a', 'i', 'u', 'e', 'o')

    private val table: Map<String, String> = mapOf(
        // Basic vowels
        "a" to "あ", "i" to "い", "u" to "う", "e" to "え", "o" to "お",
        // K-row
        "ka" to "か", "ki" to "き", "ku" to "く", "ke" to "け", "ko" to "こ",
        "kya" to "きゃ", "kyi" to "きぃ", "kyu" to "きゅ", "kye" to "きぇ", "kyo" to "きょ",
        // S-row
        "sa" to "さ", "si" to "し", "shi" to "し", "su" to "す", "se" to "せ", "so" to "そ",
        "sha" to "しゃ", "shu" to "しゅ", "she" to "しぇ", "sho" to "しょ",
        "sya" to "しゃ", "syi" to "しぃ", "syu" to "しゅ", "sye" to "しぇ", "syo" to "しょ",
        // T-row
        "ta" to "た", "ti" to "ち", "chi" to "ち", "tu" to "つ", "tsu" to "つ", "te" to "て", "to" to "と",
        "cha" to "ちゃ", "chu" to "ちゅ", "che" to "ちぇ", "cho" to "ちょ",
        "tya" to "ちゃ", "tyi" to "ちぃ", "tyu" to "ちゅ", "tye" to "ちぇ", "tyo" to "ちょ",
        "cya" to "ちゃ", "cyi" to "ちぃ", "cyu" to "ちゅ", "cye" to "ちぇ", "cyo" to "ちょ",
        "thi" to "てぃ", "dhi" to "でぃ", "thu" to "てゅ", "dhu" to "でゅ",
        "tsa" to "つぁ", "tsi" to "つぃ", "tse" to "つぇ", "tso" to "つぉ",
        // N-row
        "na" to "な", "ni" to "に", "nu" to "ぬ", "ne" to "ね", "no" to "の",
        "nya" to "にゃ", "nyi" to "にぃ", "nyu" to "にゅ", "nye" to "にぇ", "nyo" to "にょ",
        // H-row
        "ha" to "は", "hi" to "ひ", "hu" to "ふ", "fu" to "ふ", "he" to "へ", "ho" to "ほ",
        "hya" to "ひゃ", "hyi" to "ひぃ", "hyu" to "ひゅ", "hye" to "ひぇ", "hyo" to "ひょ",
        "fa" to "ふぁ", "fi" to "ふぃ", "fe" to "ふぇ", "fo" to "ふぉ",
        "fya" to "ふゃ", "fyu" to "ふゅ", "fyo" to "ふょ",
        // M-row
        "ma" to "ま", "mi" to "み", "mu" to "む", "me" to "め", "mo" to "も",
        "mya" to "みゃ", "myi" to "みぃ", "myu" to "みゅ", "mye" to "みぇ", "myo" to "みょ",
        // Y-row
        "ya" to "や", "yu" to "ゆ", "ye" to "いぇ", "yo" to "よ",
        // R-row
        "ra" to "ら", "ri" to "り", "ru" to "る", "re" to "れ", "ro" to "ろ",
        "rya" to "りゃ", "ryi" to "りぃ", "ryu" to "りゅ", "rye" to "りぇ", "ryo" to "りょ",
        // W-row & N
        "wa" to "わ", "wi" to "うぃ", "we" to "うぇ", "wo" to "を",
        "wyi" to "ゐ", "wye" to "ゑ",
        "nn" to "ん", "n'" to "ん", "xn" to "ん",
        // Dakuten: G, Z, D, B, V
        "ga" to "が", "gi" to "ぎ", "gu" to "ぐ", "ge" to "げ", "go" to "ご",
        "gya" to "ぎゃ", "gyi" to "ぎぃ", "gyu" to "ぎゅ", "gye" to "ぎぇ", "gyo" to "ぎょ",
        "za" to "ざ", "zi" to "じ", "ji" to "じ", "zu" to "ず", "ze" to "ぜ", "zo" to "ぞ",
        "ja" to "じゃ", "ju" to "じゅ", "je" to "じぇ", "jo" to "じょ",
        "zya" to "じゃ", "zyi" to "じぃ", "zyu" to "じゅ", "zye" to "じぇ", "zyo" to "じょ",
        "jya" to "じゃ", "jyi" to "じぃ", "jyu" to "じゅ", "jye" to "じぇ", "jyo" to "じょ",
        "da" to "だ", "di" to "ぢ", "du" to "づ", "de" to "で", "do" to "ど",
        "dya" to "ぢゃ", "dyi" to "ぢぃ", "dyu" to "ぢゅ", "dye" to "ぢぇ", "dyo" to "ぢょ",
        "ba" to "ば", "bi" to "び", "bu" to "ぶ", "be" to "べ", "bo" to "ぼ",
        "bya" to "びゃ", "byi" to "びぃ", "byu" to "びゅ", "bye" to "びぇ", "byo" to "びょ",
        "va" to "ゔぁ", "vi" to "ゔぃ", "vu" to "ゔ", "ve" to "ゔぇ", "vo" to "ゔぉ",
        // Handakuten: P
        "pa" to "ぱ", "pi" to "ぴ", "pu" to "ぷ", "pe" to "ぺ", "po" to "ぽ",
        "pya" to "ぴゃ", "pyi" to "ぴぃ", "pyu" to "ぴゅ", "pye" to "ぴぇ", "pyo" to "ぴょ",
        // Small kana (x/l prefixes)
        "xa" to "ぁ", "la" to "ぁ",
        "xi" to "ぃ", "li" to "ぃ",
        "xu" to "ぅ", "lu" to "ぅ",
        "xe" to "ぇ", "le" to "ぇ",
        "xo" to "ぉ", "lo" to "ぉ",
        "xtu" to "っ", "xtsu" to "っ", "ltu" to "っ", "ltsu" to "っ",
        "xya" to "ゃ", "lya" to "ゃ",
        "xyu" to "ゅ", "lyu" to "ゅ",
        "xyo" to "ょ", "lyo" to "ょ",
        "xwa" to "ゎ", "lwa" to "ゎ",
        // Long vowel mark
        "-" to "ー", "ー" to "ー"
    )

    private val prefixes: Set<String> = buildSet {
        for (key in table.keys) {
            for (len in 1..key.length) {
                add(key.substring(0, len))
            }
        }
    }

    fun convert(raw: String): RomajiConversion {
        if (raw.isEmpty()) return RomajiConversion("", "")
        val lower = raw.lowercase()
        val out = StringBuilder(lower.length)
        var pending = ""

        for (ch in lower) {
            if (ch == '\'') {
                if (pending == "n") {
                    out.append('ん')
                    pending = ""
                } else {
                    out.append(pending)
                    pending = ""
                }
                continue
            }
            if (ch == '-' || ch == 'ー') {
                if (pending == "n") {
                    out.append('ん')
                    pending = ""
                } else if (pending.isNotEmpty()) {
                    out.append(pending)
                    pending = ""
                }
                out.append('ー')
                continue
            }

            if (pending == "n" && ch != 'n' && ch != 'y' && ch !in vowels) {
                out.append('ん')
                pending = ""
            }

            // Sokuon: repeated non-vowel consonant (excluding 'n')
            if (pending.length == 1 && pending[0] == ch && ch in 'a'..'z' && ch !in vowels && ch != 'n') {
                out.append('っ')
                // Keep ch in pending
                continue
            }

            // Special English/Hebon sokuon: t + ch -> っち...
            if (pending == "t" && ch == 'c') {
                out.append('っ')
                pending = "c"
                continue
            }

            val combined = pending + ch
            val exact = table[combined]
            if (exact != null && !(combined == "n'" && pending == "n")) {
                // Note: 'n' is NOT in table so "na","ni",... wait; "nn" resolves to "ん" immediately.
                out.append(exact)
                pending = ""
                continue
            }

            if (combined in prefixes) {
                pending = combined
                continue
            }

            // Cannot extend combined: flush pending smartly and retry ch alone
            if (pending.isNotEmpty()) {
                out.append(pending)
                pending = ""
            }

            val singleStr = ch.toString()
            val singleExact = table[singleStr]
            if (singleExact != null) {
                out.append(singleExact)
            } else if (singleStr in prefixes) {
                pending = singleStr
            } else {
                out.append(ch)
            }
        }

        return RomajiConversion(kana = out.toString(), pending = pending)
    }

    fun toCommitHiragana(raw: String): String {
        val conv = convert(raw)
        return when (conv.pending) {
            "" -> conv.kana
            "n" -> conv.kana + "ん"
            else -> conv.kana + conv.pending
        }
    }

    fun hiraganaToKatakana(text: String): String {
        if (text.isEmpty()) return ""
        val sb = StringBuilder(text.length)
        for (ch in text) {
            if (ch in '\u3041'..'\u3096') {
                sb.append((ch.code + 0x60).toChar())
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    /**
     * Finds the shortest prefix length of [raw] whose committed hiragana length >= [targetKanaLen].
     */
    fun rawLengthForKanaPrefix(raw: String, targetKanaLen: Int): Int {
        if (targetKanaLen <= 0) return 0
        for (len in 1..raw.length) {
            val h = toCommitHiragana(raw.substring(0, len))
            if (h.length >= targetKanaLen) {
                return len
            }
        }
        return raw.length
    }
}
