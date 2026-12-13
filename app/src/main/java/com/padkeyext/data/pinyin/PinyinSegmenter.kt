package com.padkeyext.data.pinyin

/**
 * Splits continuous lowercase pinyin strings into syllables AND constructs a full-coverage
 * character-indexed syllable lattice (DAG over `0..n`) supporting:
 * - Ambiguous full-syllable alternatives simultaneously (e.g. `xian` -> `xi+an` & `xian`, `fangan` -> `fan+gan` & `fang+an`)
 * - Explicit apostrophe hard boundaries (e.g. `xi'an` blocks edges crossing `'`)
 * - Mixed initial-consonant abbreviation edges (e.g. `zgren` -> `z+g+ren`)
 * - Trailing incomplete syllable prefix edges while mid-word typing
 */
object PinyinSegmenter {

    data class LatticeEdge(
        val start: Int,
        val end: Int,
        val text: String,
        val isFullSyllable: Boolean,
        val isInitialAbbr: Boolean,
        val isPrefix: Boolean = false
    )

    data class SyllableLattice(
        val cleanInput: String,
        val hardBoundaries: BooleanArray,
        val edgesFrom: Array<List<LatticeEdge>>
    ) {
        val length: Int get() = cleanInput.length
    }

    internal val syllables: Set<String> = hashSetOf(
        "a", "ai", "an", "ang", "ao",
        "ba", "bai", "ban", "bang", "bao", "bei", "ben", "beng", "bi", "bian", "biao", "bie", "bin", "bing", "bo", "bu",
        "ca", "cai", "can", "cang", "cao", "ce", "cen", "ceng", "cha", "chai", "chan", "chang", "chao", "che", "chen", "cheng", "chi", "chong", "chou", "chu", "chua", "chuai", "chuan", "chuang", "chui", "chun", "chuo", "ci", "cong", "cou", "cu", "cuan", "cui", "cun", "cuo",
        "da", "dai", "dan", "dang", "dao", "de", "dei", "den", "deng", "di", "dia", "dian", "diao", "die", "ding", "diu", "dong", "dou", "du", "duan", "dui", "dun", "duo",
        "e", "ei", "en", "eng", "er",
        "fa", "fan", "fang", "fei", "fen", "feng", "fo", "fou", "fu",
        "ga", "gai", "gan", "gang", "gao", "ge", "gei", "gen", "geng", "gong", "gou", "gu", "gua", "guai", "guan", "guang", "gui", "gun", "guo",
        "ha", "hai", "han", "hang", "hao", "he", "hei", "hen", "heng", "hong", "hou", "hu", "hua", "huai", "huan", "huang", "hui", "hun", "huo",
        "ji", "jia", "jian", "jiang", "jiao", "jie", "jin", "jing", "jiong", "jiu", "ju", "juan", "jue", "jun",
        "ka", "kai", "kan", "kang", "kao", "ke", "kei", "ken", "keng", "kong", "kou", "ku", "kua", "kuai", "kuan", "kuang", "kui", "kun", "kuo",
        "la", "lai", "lan", "lang", "lao", "le", "lei", "leng", "li", "lia", "lian", "liang", "liao", "lie", "lin", "ling", "liu", "lo", "long", "lou", "lu", "luan", "lue", "lun", "luo", "lv", "lve",
        "ma", "mai", "man", "mang", "mao", "me", "mei", "men", "meng", "mi", "mian", "miao", "mie", "min", "ming", "miu", "mo", "mou", "mu",
        "na", "nai", "nan", "nang", "nao", "ne", "nei", "nen", "neng", "ng", "ni", "nian", "niang", "niao", "nie", "nin", "ning", "niu", "nong", "nou", "nu", "nuan", "nue", "nun", "nuo", "nv", "nve",
        "o", "ou",
        "pa", "pai", "pan", "pang", "pao", "pei", "pen", "peng", "pi", "pian", "piao", "pie", "pin", "ping", "po", "pou", "pu",
        "qi", "qia", "qian", "qiang", "qiao", "qie", "qin", "qing", "qiong", "qiu", "qu", "quan", "que", "qun",
        "ran", "rang", "rao", "re", "ren", "reng", "ri", "rong", "rou", "ru", "rua", "ruan", "rui", "run", "ruo",
        "sa", "sai", "san", "sang", "sao", "se", "sen", "seng", "sha", "shai", "shan", "shang", "shao", "she", "shei", "shen", "sheng", "shi", "shou", "shu", "shua", "shuai", "shuan", "shuang", "shui", "shun", "shuo", "si", "song", "sou", "su", "suan", "sui", "sun", "suo",
        "ta", "tai", "tan", "tang", "tao", "te", "tei", "teng", "ti", "tian", "tiao", "tie", "ting", "tong", "tou", "tu", "tuan", "tui", "tun", "tuo",
        "wa", "wai", "wan", "wang", "wei", "wen", "weng", "wo", "wu",
        "xi", "xia", "xian", "xiang", "xiao", "xie", "xin", "xing", "xiong", "xiu", "xu", "xuan", "xue", "xun",
        "ya", "yan", "yang", "yao", "ye", "yi", "yin", "ying", "yo", "yong", "you", "yu", "yuan", "yue", "yun",
        "za", "zai", "zan", "zang", "zao", "ze", "zei", "zen", "zeng", "zha", "zhai", "zhan", "zhang", "zhao", "zhe", "zhei", "zhen", "zheng", "zhi", "zhong", "zhou", "zhu", "zhua", "zhuai", "zhuan", "zhuang", "zhui", "zhun", "zhuo", "zi", "zong", "zou", "zu", "zuan", "zui", "zun", "zuo"
    )

    private val syllablePrefixes: Set<String> = HashSet<String>(1024).apply {
        for (syl in syllables) {
            for (len in 1..syl.length) {
                add(syl.substring(0, len))
            }
        }
    }

    private val validInitials: Set<String> = hashSetOf(
        "b", "p", "m", "f", "d", "t", "n", "l",
        "g", "k", "h", "j", "q", "x",
        "zh", "ch", "sh", "r", "z", "c", "s", "y", "w"
    )

    fun isValidSyllable(s: String): Boolean = s in syllables

    fun isValidPrefix(prefix: String): Boolean = prefix in syllablePrefixes

    fun isValidInitial(s: String): Boolean = s in validInitials

    fun allValidSyllables(): Set<String> = syllables

    fun isValidMixedSegmentation(segmented: List<String>): Boolean {
        return segmented.isNotEmpty() && segmented.all { it in syllables || it in validInitials }
    }

    fun countInvalidFragments(segmented: List<String>): Int = segmented.count { it !in syllables }

    /**
     * Normalizes user-typed `v` as `ü` after `j`/`q`/`x`/`y` (e.g. `jve` -> `jue`, `xve` -> `xue`,
     * `qvan` -> `quan`, `yvn` -> `yun`, `jv` -> `ju`) while preserving `nv`/`lv`/`nve`/`lve` and
     * leading `v`-mode prefixes unchanged.
     */
    fun normalizeJqxyV(raw: String): String {
        if (raw.length < 2 || (!raw.contains('v') && !raw.contains('V'))) return raw
        val sb = StringBuilder(raw.length)
        for (i in raw.indices) {
            val ch = raw[i]
            if ((ch == 'v' || ch == 'V') && i > 0) {
                val prev = raw[i - 1].lowercaseChar()
                if (prev == 'j' || prev == 'q' || prev == 'x' || prev == 'y') {
                    sb.append(if (ch == 'V') 'U' else 'u')
                    continue
                }
            }
            sb.append(ch)
        }
        return sb.toString()
    }

    fun segment(raw: String): List<String> {
        val parts = normalizeJqxyV(raw).lowercase().split('\'').filter { it.isNotEmpty() }
        val result = ArrayList<String>()
        for (part in parts) {
            result.addAll(segmentContiguous(part))
        }
        return result
    }

    /**
     * Builds a complete syllable lattice DAG over character indices `0..cleanInput.length`.
     * Explicit apostrophes in [raw] are encoded as interior hard boundaries so edges never
     * merge across a user-specified separator (e.g. `xi'an` strictly separates `xi` and `an`).
     */
    fun buildSyllableLattice(raw: String): SyllableLattice {
        val lower = normalizeJqxyV(raw).lowercase()
        val sb = StringBuilder(lower.length)
        val boundaryPositions = ArrayList<Int>(4)
        for (ch in lower) {
            if (ch == '\'') {
                if (sb.isNotEmpty()) boundaryPositions.add(sb.length)
            } else if (ch in 'a'..'z') {
                sb.append(ch)
            }
        }
        val clean = sb.toString()
        val n = clean.length
        val hardBoundaries = BooleanArray(n + 1)
        hardBoundaries[0] = true
        hardBoundaries[n] = true
        for (pos in boundaryPositions) {
            if (pos in 1 until n) hardBoundaries[pos] = true
        }

        val edgesFrom = Array<List<LatticeEdge>>(n) { emptyList() }
        for (i in 0 until n) {
            val out = ArrayList<LatticeEdge>(6)
            val maxLen = minOf(6, n - i)
            var foundFullOrInit = false
            for (len in 1..maxLen) {
                val end = i + len
                // Never cross an interior user-specified apostrophe boundary
                if (len > 1 && hardBoundaries[end - 1]) break
                val sub = clean.substring(i, end)
                val isSyl = sub in syllables
                val isInit = !isSyl && (sub in validInitials)
                if (isSyl) {
                    out.add(
                        LatticeEdge(
                            start = i,
                            end = end,
                            text = sub,
                            isFullSyllable = true,
                            isInitialAbbr = false
                        )
                    )
                    foundFullOrInit = true
                } else if (isInit) {
                    out.add(
                        LatticeEdge(
                            start = i,
                            end = end,
                            text = sub,
                            isFullSyllable = false,
                            isInitialAbbr = true
                        )
                    )
                    foundFullOrInit = true
                } else if (end == n && len >= 2 && sub in syllablePrefixes) {
                    // Trailing incomplete syllable prefix (e.g. "zhongguor" / "niha")
                    out.add(
                        LatticeEdge(
                            start = i,
                            end = end,
                            text = sub,
                            isFullSyllable = false,
                            isInitialAbbr = false,
                            isPrefix = true
                        )
                    )
                }
            }
            if (!foundFullOrInit && out.isEmpty()) {
                // Fallback single character edge so DAG never dead-ends on unusual input
                val sub = clean.substring(i, i + 1)
                out.add(
                    LatticeEdge(
                        start = i,
                        end = i + 1,
                        text = sub,
                        isFullSyllable = false,
                        isInitialAbbr = sub in validInitials,
                        isPrefix = sub in syllablePrefixes
                    )
                )
            }
            edgesFrom[i] = out
        }
        return SyllableLattice(clean, hardBoundaries, edgesFrom)
    }

    private fun segmentContiguous(s: String): List<String> {
        val n = s.length
        if (n == 0) return emptyList()

        // DP minimizing syllable count, with tie-breaker favoring valid full syllables & longer leads
        val dpCount = IntArray(n + 1) { Int.MAX_VALUE / 4 }
        val dpValid = IntArray(n + 1) { -1 }
        val prevIdx = IntArray(n + 1) { -1 }
        dpCount[0] = 0
        dpValid[0] = 0

        for (i in 0 until n) {
            val maxLen = minOf(6, n - i)
            for (len in maxLen downTo 1) {
                val sub = s.substring(i, i + len)
                val isSyl = sub in syllables
                val validBonus = if (isSyl) 10 else if (len == 1) 1 else 0
                if (!isSyl && len > 1 && !hasSyllableWithPrefix(sub)) continue

                val candCount = dpCount[i] + 1
                val candValid = dpValid[i] + validBonus
                val next = i + len
                if (candCount < dpCount[next] || (candCount == dpCount[next] && candValid > dpValid[next])) {
                    dpCount[next] = candCount
                    dpValid[next] = candValid
                    prevIdx[next] = i
                }
            }
        }

        val out = ArrayList<String>()
        var cur = n
        while (cur > 0) {
            val p = prevIdx[cur].let { if (it < 0) cur - 1 else it }
            out.add(s.substring(p, cur))
            cur = p
        }
        out.reverse()
        return out
    }

    private fun hasSyllableWithPrefix(prefix: String): Boolean = prefix in syllablePrefixes
}
