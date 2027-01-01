package com.padkeyext.data.pinyin

import com.padkeyext.data.english.EnglishDictIndex
import com.padkeyext.data.prefs.ChineseKeyLayout

/**
 * Bilingual English short-token recall helper for 14-key / 18-key compact Chinese layouts
 * (e.g. `OP+OP -> po/op`, `UI+DF -> id`, `AS+OP+OP -> app`).
 */
internal object T9CompactEnglishAssist {

    private val commonShortEnglishTokens: Map<String, Int> = mapOf(
        "po" to 920_000, "ok" to 950_000, "pc" to 880_000, "ui" to 860_000, "ux" to 820_000,
        "id" to 890_000, "ai" to 940_000, "os" to 850_000, "go" to 910_000, "no" to 930_000,
        "up" to 900_000, "hi" to 900_000, "to" to 870_000, "do" to 870_000, "so" to 860_000,
        "we" to 850_000, "me" to 860_000, "my" to 850_000, "by" to 830_000, "vs" to 840_000,
        "qq" to 900_000, "tv" to 840_000, "op" to 830_000, "gg" to 840_000, "bg" to 800_000,
        "ps" to 840_000, "pr" to 800_000, "pm" to 790_000, "am" to 790_000, "jk" to 810_000,
        "cd" to 780_000, "hd" to 800_000, "ip" to 830_000, "mv" to 800_000,
        "app" to 910_000, "bug" to 890_000, "pdf" to 860_000, "gif" to 860_000, "jpg" to 840_000,
        "png" to 840_000, "cpu" to 860_000, "gpu" to 860_000, "ram" to 820_000, "usb" to 850_000,
        "ime" to 840_000, "apk" to 860_000, "api" to 860_000, "url" to 840_000, "vip" to 860_000,
        "lol" to 840_000, "wtf" to 820_000, "omg" to 820_000, "bgm" to 840_000, "cos" to 820_000
    )

    private val keyLetters14: Map<Char, String> by lazy {
        T9PinyinEngine.layout14Rows.flatten().associate { it.keyChar to it.letters }
    }

    private val keyLetters18: Map<Char, String> by lazy {
        T9PinyinEngine.layout18Rows.flatten().associate { it.keyChar to it.letters }
    }

    fun match(seq: String, layout: ChineseKeyLayout): List<String> {
        val keyMap = if (layout == ChineseKeyLayout.COMPACT_14) keyLetters14 else keyLetters18
        val slots = ArrayList<String>(seq.length)
        var combos = 1
        for (ch in seq) {
            val letters = keyMap[ch] ?: return emptyList()
            slots.add(letters)
            combos *= letters.length
            if (combos > 256) return emptyList()
        }
        val hits = ArrayList<Pair<String, Int>>(6)
        val buf = CharArray(slots.size)
        fun dfs(idx: Int) {
            if (idx == slots.size) {
                val word = String(buf)
                val builtInScore = commonShortEnglishTokens[word] ?: 0
                val dictFreq = com.padkeyext.AppContainer.current.englishDictIndex.frequencyOf(word)
                val score = maxOf(builtInScore, dictFreq)
                if (score > 0 && (word.length >= 3 || builtInScore > 0 || dictFreq >= 120_000)) {
                    hits.add(word to score)
                }
                return
            }
            for (c in slots[idx]) {
                buf[idx] = c
                dfs(idx + 1)
            }
        }
        dfs(0)
        if (hits.isEmpty()) return emptyList()
        hits.sortByDescending { it.second }
        return hits.map { it.first }.distinct()
    }
}
