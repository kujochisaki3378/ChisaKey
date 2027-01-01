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

    private val validInitials: Set<String> = hashSetOf(
        "b", "p", "m", "f", "d", "t", "n", "l",
        "g", "k", "h", "j", "q", "x",
        "zh", "ch", "sh", "r", "z", "c", "s", "y", "w"
    )

    // Compact flat ASCII Trie (~30 KB) for zero-allocation slice validation and canonical string reuse.
    private val trieChildren: ShortArray
    private val trieIsSyllable: BooleanArray
    private val trieIsPrefix: BooleanArray
    private val trieIsInitial: BooleanArray
    private val trieCanonical: Array<String?>

    init {
        var cap = 1024
        var children = ShortArray(cap * 26)
        var isSyl = BooleanArray(cap)
        var isPref = BooleanArray(cap)
        var isInit = BooleanArray(cap)
        var canonical = arrayOfNulls<String>(cap)
        var nodeCount = 1

        fun ensureNodeCapacity(nextNode: Int) {
            if (nextNode < cap) return
            val newCap = cap * 2
            children = children.copyOf(newCap * 26)
            isSyl = isSyl.copyOf(newCap)
            isPref = isPref.copyOf(newCap)
            isInit = isInit.copyOf(newCap)
            canonical = canonical.copyOf(newCap)
            cap = newCap
        }

        fun insertWord(word: String, markSyllable: Boolean, markPrefix: Boolean, markInitial: Boolean) {
            var node = 0
            for (i in 0 until word.length) {
                val ci = word[i].code - 'a'.code
                if (ci !in 0..25) return
                val slot = node * 26 + ci
                var child = children[slot].toInt()
                if (child == 0) {
                    ensureNodeCapacity(nodeCount + 1)
                    child = nodeCount++
                    children[slot] = child.toShort()
                }
                node = child
                if (markPrefix) isPref[node] = true
            }
            if (markSyllable) isSyl[node] = true
            if (markInitial) isInit[node] = true
            if (canonical[node] == null) canonical[node] = word
        }

        for (syl in syllables) insertWord(syl, markSyllable = true, markPrefix = true, markInitial = false)
        for (initStr in validInitials) insertWord(initStr, markSyllable = false, markPrefix = false, markInitial = true)

        trieChildren = children.copyOf(nodeCount * 26)
        trieIsSyllable = isSyl.copyOf(nodeCount)
        trieIsPrefix = isPref.copyOf(nodeCount)
        trieIsInitial = isInit.copyOf(nodeCount)
        trieCanonical = canonical.copyOf(nodeCount)
    }

    private fun lookupTrieNode(seq: CharSequence, start: Int, end: Int): Int {
        val len = end - start
        if (len !in 1..6 || start < 0 || end > seq.length) return 0
        var node = 0
        for (i in start until end) {
            val ci = seq[i].code - 'a'.code
            if (ci !in 0..25) return 0
            node = trieChildren[node * 26 + ci].toInt()
            if (node == 0) return 0
        }
        return node
    }

    fun isValidSyllable(s: String): Boolean = isValidSyllable(s, 0, s.length)

    /** Zero-allocation slice overload for hot lattice & DP loops. */
    fun isValidSyllable(seq: CharSequence, start: Int, end: Int): Boolean {
        val node = lookupTrieNode(seq, start, end)
        return node != 0 && trieIsSyllable[node]
    }

    fun isValidPrefix(prefix: String): Boolean = isValidPrefix(prefix, 0, prefix.length)

    /** Zero-allocation slice overload for checking valid syllable prefixes. */
    fun isValidPrefix(seq: CharSequence, start: Int, end: Int): Boolean {
        val node = lookupTrieNode(seq, start, end)
        return node != 0 && trieIsPrefix[node]
    }

    fun isValidInitial(s: String): Boolean = isValidInitial(s, 0, s.length)

    /** Zero-allocation slice overload for checking valid consonant initials. */
    fun isValidInitial(seq: CharSequence, start: Int, end: Int): Boolean {
        val node = lookupTrieNode(seq, start, end)
        return node != 0 && trieIsInitial[node]
    }

    fun allValidSyllables(): Set<String> = syllables

    fun isValidMixedSegmentation(segmented: List<String>): Boolean {
        return segmented.isNotEmpty() && segmented.all { isValidSyllable(it) || isValidInitial(it) }
    }

    fun countInvalidFragments(segmented: List<String>): Int {
        var count = 0
        for (i in segmented.indices) {
            if (!isValidSyllable(segmented[i])) count++
        }
        return count
    }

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
        val norm = normalizeJqxyV(raw)
        if (!norm.contains('\'')) {
            val lower = toLowerAsciiFast(norm)
            return if (lower.isEmpty()) emptyList() else segmentContiguous(lower)
        }
        val lower = toLowerAsciiFast(norm)
        val result = ArrayList<String>(8)
        var start = 0
        for (i in 0..lower.length) {
            if (i == lower.length || lower[i] == '\'') {
                if (i > start) {
                    result.addAll(segmentContiguous(lower.substring(start, i)))
                }
                start = i + 1
            }
        }
        return result
    }

    private fun toLowerAsciiFast(s: String): String {
        for (i in 0 until s.length) {
            val c = s[i]
            if (c in 'A'..'Z' || c.code >= 0x80) return s.lowercase()
        }
        return s
    }

    /**
     * Builds a complete syllable lattice DAG over character indices `0..cleanInput.length`.
     * Explicit apostrophes in [raw] are encoded as interior hard boundaries so edges never
     * merge across a user-specified separator (e.g. `xi'an` strictly separates `xi` and `an`).
     */
    fun buildSyllableLattice(raw: String): SyllableLattice {
        val lower = toLowerAsciiFast(normalizeJqxyV(raw))
        var isAlreadyClean = true
        for (i in 0 until lower.length) {
            val ch = lower[i]
            if (ch !in 'a'..'z') {
                isAlreadyClean = false
                break
            }
        }
        val clean: String
        val hardBoundaries: BooleanArray
        if (isAlreadyClean) {
            clean = lower
            val n = clean.length
            hardBoundaries = BooleanArray(n + 1)
            hardBoundaries[0] = true
            hardBoundaries[n] = true
        } else {
            val sb = StringBuilder(lower.length)
            val boundaryPositions = ArrayList<Int>(4)
            for (i in 0 until lower.length) {
                val ch = lower[i]
                if (ch == '\'') {
                    if (sb.isNotEmpty()) boundaryPositions.add(sb.length)
                } else if (ch in 'a'..'z') {
                    sb.append(ch)
                }
            }
            clean = sb.toString()
            val n = clean.length
            hardBoundaries = BooleanArray(n + 1)
            hardBoundaries[0] = true
            hardBoundaries[n] = true
            for (pIdx in boundaryPositions.indices) {
                val pos = boundaryPositions[pIdx]
                if (pos in 1 until n) hardBoundaries[pos] = true
            }
        }
        val n = clean.length
        val edgesFrom = Array<List<LatticeEdge>>(n) { emptyList() }
        for (i in 0 until n) {
            val out = ArrayList<LatticeEdge>(6)
            val maxLen = minOf(6, n - i)
            var foundFullOrInit = false
            var node = 0
            for (len in 1..maxLen) {
                val end = i + len
                // Never cross an interior user-specified apostrophe boundary
                if (len > 1 && hardBoundaries[end - 1]) break
                val ci = clean[end - 1].code - 'a'.code
                if (ci !in 0..25) break
                node = trieChildren[node * 26 + ci].toInt()
                if (node == 0) break
                val isSyl = trieIsSyllable[node]
                val isInit = !isSyl && trieIsInitial[node]
                if (isSyl) {
                    out.add(
                        LatticeEdge(
                            start = i,
                            end = end,
                            text = trieCanonical[node] ?: clean.substring(i, end),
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
                            text = trieCanonical[node] ?: clean.substring(i, end),
                            isFullSyllable = false,
                            isInitialAbbr = true
                        )
                    )
                    foundFullOrInit = true
                } else if (end == n && len >= 2 && trieIsPrefix[node]) {
                    // Trailing incomplete syllable prefix (e.g. "zhongguor" / "niha")
                    out.add(
                        LatticeEdge(
                            start = i,
                            end = end,
                            text = clean.substring(i, end),
                            isFullSyllable = false,
                            isInitialAbbr = false,
                            isPrefix = true
                        )
                    )
                }
            }
            if (!foundFullOrInit && out.isEmpty()) {
                // Fallback single character edge so DAG never dead-ends on unusual input
                val n1 = lookupTrieNode(clean, i, i + 1)
                val sub = if (n1 != 0) trieCanonical[n1] ?: clean.substring(i, i + 1) else clean.substring(i, i + 1)
                out.add(
                    LatticeEdge(
                        start = i,
                        end = i + 1,
                        text = sub,
                        isFullSyllable = false,
                        isInitialAbbr = n1 != 0 && trieIsInitial[n1],
                        isPrefix = n1 != 0 && trieIsPrefix[n1]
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
                val end = i + len
                val node = lookupTrieNode(s, i, end)
                val isSyl = node != 0 && trieIsSyllable[node]
                val validBonus = if (isSyl) 10 else if (len == 1) 1 else 0
                if (!isSyl && len > 1 && (node == 0 || !trieIsPrefix[node])) continue

                val candCount = dpCount[i] + 1
                val candValid = dpValid[i] + validBonus
                if (candCount < dpCount[end] || (candCount == dpCount[end] && candValid > dpValid[end])) {
                    dpCount[end] = candCount
                    dpValid[end] = candValid
                    prevIdx[end] = i
                }
            }
        }

        val out = ArrayList<String>(8)
        var cur = n
        while (cur > 0) {
            val p = prevIdx[cur].let { if (it < 0) cur - 1 else it }
            val node = lookupTrieNode(s, p, cur)
            out.add((if (node != 0) trieCanonical[node] else null) ?: s.substring(p, cur))
            cur = p
        }
        out.reverse()
        return out
    }
}
