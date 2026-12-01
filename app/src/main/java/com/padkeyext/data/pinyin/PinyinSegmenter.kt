package com.padkeyext.data.pinyin

/**
 * Splits continuous lowercase pinyin strings into likely syllables using dynamic programming,
 * supporting apostrophe separators (e.g. "xi'an") and abbreviated initials (e.g. "zg").
 */
object PinyinSegmenter {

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

    fun isValidMixedSegmentation(segmented: List<String>): Boolean {
        return segmented.isNotEmpty() && segmented.all { it in syllables || it in validInitials }
    }

    fun countInvalidFragments(segmented: List<String>): Int = segmented.count { it !in syllables }

    fun segment(raw: String): List<String> {
        val parts = raw.lowercase().split('\'').filter { it.isNotEmpty() }
        val result = ArrayList<String>()
        for (part in parts) {
            result.addAll(segmentContiguous(part))
        }
        return result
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
