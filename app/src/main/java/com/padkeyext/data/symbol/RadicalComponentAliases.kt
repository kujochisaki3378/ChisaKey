package com.padkeyext.data.symbol

/**
 * Lightweight colloquial radical name aliases and visual-similarity component equivalences
 * used by [RadicalDictIndex] during `u`-mode radical lookup.
 */
internal object RadicalComponentAliases {

    private val colloquialMultiAliases: Map<List<String>, String> = mapOf(
        listOf("san", "dian", "shui") to "shui",
        listOf("liang", "dian", "shui") to "bing",
        listOf("ti", "shou", "pang") to "shou",
        listOf("ti", "shou") to "shou",
        listOf("shu", "xin", "pang") to "xin",
        listOf("shu", "xin") to "xin",
        listOf("cao", "zi", "tou") to "cao",
        listOf("cao", "tou") to "cao",
        listOf("yan", "zi", "pang") to "yan",
        listOf("jin", "zi", "pang") to "jin",
        listOf("dan", "ren", "pang") to "ren",
        listOf("shuang", "ren", "pang") to "chi",
        listOf("bao", "gai", "tou") to "bao",
        listOf("zhu", "zi", "tou") to "zhu",
        listOf("jiao", "si", "pang") to "si",
        listOf("bing", "zi", "tou") to "ne",
        listOf("bing", "zi", "pang") to "ne",
        listOf("fan", "quan", "pang") to "quan",
        listOf("li", "dao", "pang") to "dao",
        listOf("er", "dao", "pang") to "er",
        listOf("zou", "zhi", "di") to "chuo",
        listOf("si", "dian", "di") to "huo",
        listOf("mu", "zi", "pang") to "mu",
        listOf("huo", "zi", "pang") to "huo",
        listOf("tu", "zi", "pang") to "tu",
        listOf("kou", "zi", "pang") to "kou",
        listOf("ri", "zi", "pang") to "ri",
        listOf("yue", "zi", "pang") to "yue",
        listOf("nv", "zi", "pang") to "nv",
        listOf("shan", "zi", "pang") to "shan",
        listOf("wang", "zi", "pang") to "wang",
        listOf("shi", "zi", "pang") to "shi",
        listOf("yi", "zi", "pang") to "yi",
        listOf("mi", "zi", "pang") to "mi",
        listOf("chong", "zi", "pang") to "chong"
    )

    private val visualPartExpansions: Map<String, List<List<String>>> = mapOf(
        "xing" to listOf(listOf("jiu", "tong")),
        "lin" to listOf(listOf("mu", "mu")),
        "sen" to listOf(listOf("mu", "mu", "mu")),
        "yan" to listOf(listOf("huo", "huo")),
        "cong" to listOf(listOf("ren", "ren")),
        "pin" to listOf(listOf("kou", "kou", "kou")),
        "jing" to listOf(listOf("ri", "ri", "ri")),
        "bing" to listOf(listOf("ne")),
        "ne" to listOf(listOf("bing"))
    )

    private val visualMultiContractions: Map<List<String>, String> = mapOf(
        listOf("mu", "mu", "mu") to "sen",
        listOf("mu", "mu") to "lin",
        listOf("huo", "huo") to "yan",
        listOf("ren", "ren") to "cong",
        listOf("kou", "kou", "kou") to "pin",
        listOf("ri", "ri", "ri") to "jing"
    )

    fun normalizeColloquial(tokens: List<String>): List<String>? {
        if (tokens.size < 2) return null
        val out = ArrayList<String>(tokens.size)
        var i = 0
        var changed = false
        while (i < tokens.size) {
            val m3 = if (i + 3 <= tokens.size) colloquialMultiAliases[tokens.subList(i, i + 3)] else null
            if (m3 != null) {
                out.add(m3); i += 3; changed = true; continue
            }
            val m2 = if (i + 2 <= tokens.size) colloquialMultiAliases[tokens.subList(i, i + 2)] else null
            if (m2 != null) {
                out.add(m2); i += 2; changed = true; continue
            }
            out.add(tokens[i]); i++
        }
        return if (changed) out else null
    }

    fun expandVisual(
        tokens: List<String>,
        basePen: Double,
        addVariant: (List<String>, Double) -> Unit
    ) {
        if (tokens.isEmpty() || tokens.size > 8) return
        for (i in tokens.indices) {
            val exps = visualPartExpansions[tokens[i]] ?: continue
            for (rep in exps) {
                val next = ArrayList<String>(tokens.size - 1 + rep.size)
                for (j in 0 until i) next.add(tokens[j])
                next.addAll(rep)
                for (j in i + 1 until tokens.size) next.add(tokens[j])
                addVariant(next, basePen - 12.0)
            }
        }
        if (tokens.size >= 2) {
            for (i in tokens.indices) {
                if (i + 3 <= tokens.size) {
                    val c3 = visualMultiContractions[tokens.subList(i, i + 3)]
                    if (c3 != null) {
                        val next = ArrayList<String>(tokens.size - 2)
                        for (j in 0 until i) next.add(tokens[j])
                        next.add(c3)
                        for (j in i + 3 until tokens.size) next.add(tokens[j])
                        addVariant(next, basePen - 12.0)
                    }
                }
                if (i + 2 <= tokens.size) {
                    val c2 = visualMultiContractions[tokens.subList(i, i + 2)]
                    if (c2 != null) {
                        val next = ArrayList<String>(tokens.size - 1)
                        for (j in 0 until i) next.add(tokens[j])
                        next.add(c2)
                        for (j in i + 2 until tokens.size) next.add(tokens[j])
                        addVariant(next, basePen - 12.0)
                    }
                }
            }
        }
    }
}
