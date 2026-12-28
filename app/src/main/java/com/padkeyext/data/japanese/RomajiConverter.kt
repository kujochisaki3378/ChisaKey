package com.padkeyext.data.japanese

data class RomajiSegment(
    val rawStart: Int,
    val rawEnd: Int,
    val displayStart: Int,
    val displayEnd: Int,
    val isPending: Boolean = false
)

data class RomajiConversion(
    val kana: String,
    val pending: String,
    val segments: List<RomajiSegment> = emptyList()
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
        if (raw.isEmpty()) return RomajiConversion("", "", emptyList())
        val lower = raw.lowercase()
        val out = StringBuilder(lower.length)
        val segments = ArrayList<RomajiSegment>(lower.length)
        var pending = ""
        var pendingStart = 0

        fun emit(rawStart: Int, rawEnd: Int, text: String) {
            if (text.isEmpty()) return
            val dispStart = out.length
            out.append(text)
            segments.add(RomajiSegment(rawStart, rawEnd, dispStart, out.length, isPending = false))
        }

        for (i in lower.indices) {
            val ch = lower[i]
            if (ch == '\'') {
                if (pending == "n") {
                    emit(pendingStart, i + 1, "ん")
                    pending = ""
                } else {
                    if (pending.isNotEmpty()) {
                        emit(pendingStart, i + 1, pending)
                        pending = ""
                    }
                }
                continue
            }
            if (ch == '-' || ch == 'ー') {
                if (pending == "n") {
                    emit(pendingStart, i, "ん")
                    pending = ""
                } else if (pending.isNotEmpty()) {
                    emit(pendingStart, i, pending)
                    pending = ""
                }
                emit(i, i + 1, "ー")
                continue
            }

            if (pending == "n" && ch != 'n' && ch != 'y' && ch !in vowels) {
                emit(pendingStart, i, "ん")
                pending = ""
            }

            // Sokuon: repeated non-vowel consonant (excluding 'n')
            if (pending.length == 1 && pending[0] == ch && ch in 'a'..'z' && ch !in vowels && ch != 'n') {
                emit(pendingStart, i, "っ")
                // Keep ch in pending, starting at current index
                pendingStart = i
                continue
            }

            // Special English/Hebon sokuon: t + ch -> っち...
            if (pending == "t" && ch == 'c') {
                emit(pendingStart, i, "っ")
                pending = "c"
                pendingStart = i
                continue
            }

            val combined = pending + ch
            val exact = table[combined]
            if (exact != null && !(combined == "n'" && pending == "n")) {
                val segStart = if (pending.isEmpty()) i else pendingStart
                emit(segStart, i + 1, exact)
                pending = ""
                continue
            }

            if (combined in prefixes) {
                if (pending.isEmpty()) pendingStart = i
                pending = combined
                continue
            }

            // Cannot extend combined: flush pending smartly and retry ch alone
            if (pending.isNotEmpty()) {
                emit(pendingStart, i, pending)
                pending = ""
            }

            val singleStr = ch.toString()
            val singleExact = table[singleStr]
            if (singleExact != null) {
                emit(i, i + 1, singleExact)
            } else if (singleStr in prefixes) {
                pending = singleStr
                pendingStart = i
            } else {
                emit(i, i + 1, singleStr)
            }
        }

        if (pending.isNotEmpty()) {
            val dispStart = out.length
            segments.add(
                RomajiSegment(
                    rawStart = pendingStart,
                    rawEnd = lower.length,
                    displayStart = dispStart,
                    displayEnd = dispStart + pending.length,
                    isPending = true
                )
            )
        }

        return RomajiConversion(kana = out.toString(), pending = pending, segments = segments)
    }

    /**
     * Maps a raw Romaji cursor index (`0..raw.length`) to its exact character offset inside
     * [RomajiConversion.display] (e.g. `watashi`: `2 -> 1` (`わ|たし`), `4 -> 2` (`わた|し`)).
     */
    fun mapRawCursorToDisplay(raw: String, rawCursor: Int): Int {
        if (raw.isEmpty() || rawCursor <= 0) return 0
        val conv = convert(raw)
        val displayLen = conv.display.length
        val c = rawCursor.coerceIn(0, raw.length)
        if (c >= raw.length) return displayLen
        for (seg in conv.segments) {
            if (c <= seg.rawStart) return seg.displayStart.coerceIn(0, displayLen)
            if (c < seg.rawEnd) {
                return if (seg.isPending) {
                    (seg.displayStart + (c - seg.rawStart)).coerceIn(seg.displayStart, seg.displayEnd)
                } else {
                    seg.displayStart.coerceIn(0, displayLen)
                }
            }
        }
        return displayLen
    }

    /**
     * Maps a tapped character offset inside [RomajiConversion.display] back to a complete-kana
     * boundary in raw Romaji (`0..raw.length`), never landing mid-kana (e.g. `わ|たし` offset `1` -> `2`).
     */
    fun mapDisplayOffsetToRawCursor(raw: String, displayOffset: Int): Int {
        if (raw.isEmpty() || displayOffset <= 0) return 0
        val conv = convert(raw)
        val displayLen = conv.display.length
        if (displayLen == 0) return 0
        val offset = displayOffset.coerceIn(0, displayLen)
        if (offset >= displayLen) return raw.length
        for (seg in conv.segments) {
            if (offset <= seg.displayStart) return seg.rawStart.coerceIn(0, raw.length)
            if (offset < seg.displayEnd) {
                return if (seg.isPending) {
                    (seg.rawStart + (offset - seg.displayStart)).coerceIn(seg.rawStart, seg.rawEnd)
                } else {
                    val segDispLen = seg.displayEnd - seg.displayStart
                    if ((offset - seg.displayStart) * 2 >= segDispLen) {
                        seg.rawEnd.coerceIn(0, raw.length)
                    } else {
                        seg.rawStart.coerceIn(0, raw.length)
                    }
                }
            }
        }
        return raw.length
    }

    /**
     * Steps [rawCursor] left (`delta < 0`) or right (`delta > 0`) by complete kana-unit boundaries
     * (e.g. `watashi` from `7` left 1 -> `4`, left 1 -> `2`, left 1 -> `0`).
     */
    fun stepRawCursorByKana(raw: String, rawCursor: Int, delta: Int): Int {
        if (raw.isEmpty()) return 0
        val c = rawCursor.coerceIn(0, raw.length)
        if (delta == 0) return c
        val conv = convert(raw)
        val boundaries = ArrayList<Int>(conv.segments.size + 2)
        boundaries.add(0)
        for (seg in conv.segments) {
            if (seg.isPending) {
                for (r in (seg.rawStart + 1)..seg.rawEnd) {
                    if (r > boundaries.last()) boundaries.add(r)
                }
            } else if (seg.rawEnd > boundaries.last()) {
                boundaries.add(seg.rawEnd)
            }
        }
        if (boundaries.last() < raw.length) {
            boundaries.add(raw.length)
        }

        return if (delta < 0) {
            var targetIdx = -1
            for (i in boundaries.lastIndex downTo 0) {
                if (boundaries[i] < c) {
                    targetIdx = i
                    break
                }
            }
            if (targetIdx < 0) 0 else boundaries[(targetIdx - (-delta - 1)).coerceAtLeast(0)]
        } else {
            var targetIdx = -1
            for (i in boundaries.indices) {
                if (boundaries[i] > c) {
                    targetIdx = i
                    break
                }
            }
            if (targetIdx < 0) raw.length else boundaries[(targetIdx + (delta - 1)).coerceAtMost(boundaries.lastIndex)]
        }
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
     * Finds the exact raw Romaji prefix length whose completed kana length reaches [targetKanaLen]
     * (never counting trailing incomplete pending consonants like `"watas"` -> `"わたs"` as a
     * completed kana).
     */
    fun rawLengthForKanaPrefix(raw: String, targetKanaLen: Int): Int {
        if (targetKanaLen <= 0 || raw.isEmpty()) return 0
        val conv = convert(raw)
        for (seg in conv.segments) {
            if (!seg.isPending && seg.displayEnd >= targetKanaLen) {
                return seg.rawEnd
            }
        }
        if (conv.pending == "n" && conv.kana.length + 1 >= targetKanaLen) {
            return raw.length
        }
        return raw.length
    }
}
