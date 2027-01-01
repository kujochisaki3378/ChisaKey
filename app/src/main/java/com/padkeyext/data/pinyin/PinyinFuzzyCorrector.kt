package com.padkeyext.data.pinyin

import com.padkeyext.data.prefs.PadKeySettings

/**
 * Handles physical-keyboard typing transpositions (e.g. zhneg -> zheng)
 * and configurable Chinese fuzzy-pinyin expansion (en<->eng, an<->ang, z<->zh, n<->l, f<->h).
 */
object PinyinFuzzyCorrector {

    private val typoRules: List<Pair<Regex, String>> = listOf(
        Regex("neg") to "eng",
        Regex("egn") to "eng",
        Regex("nig") to "ing",
        Regex("ign") to "ing",
        Regex("nag") to "ang",
        Regex("agn") to "ang",
        Regex("nog") to "ong",
        Regex("ogn") to "ong",
        Regex("([bpmfdtnlgkhjqxzcsr])ain") to "$1ian",
        Regex("([dtnlgkhzcsr])aun") to "$1uan",
        Regex("([bpmfdtnljqx])aio") to "$1iao",
        Regex("hz(?=[aeiou])") to "zh",
        Regex("hc(?=[aeiou])") to "ch",
        Regex("hs(?=[aeiou])") to "sh",
        Regex("uei") to "ui",
        Regex("uen") to "un",
        Regex("iou") to "iu"
    )

    private val qwertyNeighbors: Map<Char, String> = mapOf(
        'q' to "wa", 'w' to "qeas", 'e' to "wrsd", 'r' to "etdf", 't' to "ryfg",
        'y' to "tugh", 'u' to "yihj", 'i' to "uojk", 'o' to "ipkl", 'p' to "ol",
        'a' to "qwsz", 's' to "awedxz", 'd' to "serfcx", 'f' to "drtgvc", 'g' to "ftyhbv",
        'h' to "gyujnb", 'j' to "huikmn", 'k' to "jiolm", 'l' to "kop",
        'z' to "asx", 'x' to "zsdc", 'c' to "xdfv", 'v' to "cfgb", 'b' to "vghn",
        'n' to "bhjm", 'm' to "njk"
    )

    internal fun hasTripleRepeat(s: String): Boolean {
        if (s.length < 3) return false
        for (i in 2 until s.length) {
            if (s[i] == s[i - 1] && s[i] == s[i - 2]) return true
        }
        return false
    }

    fun correctRawInput(raw: String): List<Pair<String, Double>> {
        val hasExplicitSep = raw.contains('\'')
        val clean = raw.lowercase().replace("'", "")
        if (clean.isEmpty()) return emptyList()
        if (hasTripleRepeat(clean)) return listOf(clean to 0.0)

        // Respect explicit user apostrophe boundaries when the split is already a valid full/mixed parse
        // (e.g. `m'ming` MUST NEVER be mutated into `ming`!)
        if (hasExplicitSep && PinyinSegmenter.isValidMixedSegmentation(PinyinSegmenter.segment(raw))) {
            return listOf(clean to 0.0)
        }

        val candidates = LinkedHashMap<String, Double>(16)
        fun addCandidate(code: String, penalty: Double) {
            if (code.isEmpty()) return
            val prev = candidates[code]
            if (prev == null || penalty > prev) {
                candidates[code] = penalty
            }
        }

        addCandidate(clean, 0.0)

        // 1. Deterministic keyboard typo rules
        var cumulative = clean
        var fixCount = 0
        for ((regex, repl) in typoRules) {
            if (regex.containsMatchIn(cumulative)) {
                val fixed = regex.replace(cumulative, repl)
                if (fixed != cumulative) {
                    cumulative = fixed
                    fixCount++
                    addCandidate(fixed, -1.5 * fixCount)
                }
            }
        }

        for ((regex, repl) in typoRules) {
            if (regex.containsMatchIn(clean)) {
                val single = regex.replace(clean, repl)
                if (single != clean) {
                    addCandidate(single, -1.5)
                }
            }
        }

        // 2. Structural keyboard error recovery when invalid fragments remain
        val baseSeg = PinyinSegmenter.segment(cumulative)
        val baseInvalid = PinyinSegmenter.countInvalidFragments(baseSeg)
        val baseIsValidMixed = PinyinSegmenter.isValidMixedSegmentation(baseSeg)
        val basePenalty = candidates[cumulative] ?: 0.0

        if (baseInvalid in 1..4 && cumulative.length in 3..30) {
            // 2a-bis. High-precision missing-'n' before 'g' recovery in nasal finals:
            // og->ong, ag->ang, eg->eng, ig->ing (e.g. `zhogshangongyuanma` -> `zhongshangongyuanma`, `shagban` -> `shangban`)
            run {
                var nasalCur = cumulative
                var nasalInv = baseInvalid
                for (pass in 1..2) {
                    val nasalSeg = PinyinSegmenter.segment(nasalCur)
                    val nasalRegions = invalidRegionIndices(nasalCur, nasalSeg)
                    var bestFix: String? = null
                    var bestInv = nasalInv
                    for (i in nasalRegions) {
                        if (i >= 1 && i < nasalCur.length && nasalCur[i] == 'g' && nasalCur[i - 1] in "aeio") {
                            val inserted = buildString(nasalCur.length + 1) {
                                append(nasalCur, 0, i)
                                append('n')
                                append(nasalCur, i, nasalCur.length)
                            }
                            val inv = PinyinSegmenter.countInvalidFragments(PinyinSegmenter.segment(inserted))
                            if (inv < bestInv) {
                                bestInv = inv
                                bestFix = inserted
                                if (inv == 0) break
                            }
                        }
                    }
                    if (bestFix != null) {
                        nasalCur = bestFix
                        nasalInv = bestInv
                        addCandidate(bestFix, basePenalty - 1.35 * pass)
                        if (nasalInv == 0) break
                    } else {
                        break
                    }
                }
            }

            // 2a. Up to 2 greedy adjacent-swap passes
            var swapCur = cumulative
            var curInv = baseInvalid
            for (pass in 1..2) {
                var bestSwap: String? = null
                var bestInv = curInv
                val chars = swapCur.toCharArray()
                for (i in 0 until chars.size - 1) {
                    if (chars[i] == chars[i + 1]) continue
                    val swapped = chars.copyOf().apply {
                        val tmp = this[i]
                        this[i] = this[i + 1]
                        this[i + 1] = tmp
                    }.concatToString()
                    val inv = PinyinSegmenter.countInvalidFragments(PinyinSegmenter.segment(swapped))
                    if (inv < bestInv) {
                        bestInv = inv
                        bestSwap = swapped
                        if (inv == 0) break
                    }
                }
                if (bestSwap != null) {
                    swapCur = bestSwap
                    curInv = bestInv
                    addCandidate(bestSwap, basePenalty - 1.6 * pass)
                    if (curInv == 0) break
                } else {
                    break
                }
            }

            if (curInv > 0) {
                val regionIndices = invalidRegionIndices(cumulative, baseSeg).take(10)
                val chars = cumulative.toCharArray()

                // 2b. Accidental duplicate / adjacent extra key deletion
                // When the input is already a valid mixed initial+full parse (e.g. `mming` -> `m'ming`,
                // `sshi` -> `s'shi`), penalize deletion heavily so single-char `ming`/`shi` never hijacks #1!
                val delPenalty = if (baseIsValidMixed) -4.8 else -2.0
                for (i in regionIndices) {
                    val ch = chars[i]
                    val prev = chars.getOrNull(i - 1)
                    val next = chars.getOrNull(i + 1)
                    val isExtraHit = ch == prev ||
                        (prev != null && qwertyNeighbors[prev]?.contains(ch) == true) ||
                        (next != null && qwertyNeighbors[next]?.contains(ch) == true)
                    if (!isExtraHit) continue
                    val deleted = buildString(chars.size - 1) {
                        append(chars, 0, i)
                        if (i + 1 < chars.size) append(chars, i + 1, chars.size - (i + 1))
                    }
                    if (deleted.isNotEmpty()) {
                        val inv = PinyinSegmenter.countInvalidFragments(PinyinSegmenter.segment(deleted))
                        if (inv < baseInvalid) {
                            addCandidate(deleted, basePenalty + delPenalty)
                        }
                    }
                }

                // 2c. QWERTY adjacent-key substitution
                // Guard against overly aggressive leading-letter rewrites (e.g. consonant->vowel `so` -> `ao`,
                // or input-initial consonant rewrite `soliyo` -> `woliyo`) while keeping internal typos light.
                val subResults = ArrayList<Triple<String, Int, Double>>()
                for (i in regionIndices) {
                    val orig = chars[i]
                    val neighbors = qwertyNeighbors[orig] ?: continue
                    val isInvalidStart = i == 0 || !PinyinSegmenter.isValidSyllable(
                        cumulative.substring(i, minOf(cumulative.length, i + 2))
                    )
                    for (nb in neighbors) {
                        val mutated = chars.copyOf().apply { this[i] = nb }.concatToString()
                        val inv = PinyinSegmenter.countInvalidFragments(PinyinSegmenter.segment(mutated))
                        if (inv < baseInvalid) {
                            val baseSub = if (baseIsValidMixed) -4.8 else -2.2
                            val extra = when {
                                orig !in "aeiou" && nb in "aeiou" && isInvalidStart -> -1.2
                                i == 0 && orig !in "aeiou" -> -0.7
                                else -> 0.0
                            }
                            subResults.add(Triple(mutated, inv, baseSub + extra))
                        }
                    }
                }
                subResults
                    .sortedWith(compareBy<Triple<String, Int, Double>> { it.second }.thenByDescending { it.third })
                    .forEach { (mutated, _, pen) ->
                        addCandidate(mutated, basePenalty + pen)
                    }

                // 2d. Missing-vowel insertion for short vowel-less invalid fragments
                // Same valid-mixed guard as 2b/2c: don't let an inserted-vowel short word outrank a
                // legitimately parsed mixed long form.
                val insertPenalty = if (baseIsValidMixed) -4.2 else -2.4
                var pos = 0
                for (part in baseSeg) {
                    if (!PinyinSegmenter.isValidSyllable(part) &&
                        part.length in 1..2 &&
                        part.none { it in "aeiou" }
                    ) {
                        val insertPositions = (pos..(pos + part.length)).distinct()
                        for (insPos in insertPositions) {
                            for (v in "aeiou") {
                                val inserted = buildString(cumulative.length + 1) {
                                    append(cumulative, 0, insPos)
                                    append(v)
                                    append(cumulative, insPos, cumulative.length)
                                }
                                val inv = PinyinSegmenter.countInvalidFragments(PinyinSegmenter.segment(inserted))
                                if (inv < baseInvalid) {
                                    addCandidate(inserted, basePenalty + insertPenalty)
                                }
                            }
                        }
                    }
                    pos += part.length
                }
            }
        }

        val sorted = candidates.entries
            .map { (code, penalty) ->
                val seg = PinyinSegmenter.segment(code)
                val inv = if (code == clean && baseIsValidMixed) 0 else PinyinSegmenter.countInvalidFragments(seg)
                Triple(code, penalty, inv)
            }
            .sortedWith(
                compareBy<Triple<String, Double, Int>> { it.third }
                    .thenByDescending { it.second }
            )
            .take(8)
            .map { it.first to it.second }
            .toMutableList()

        if (sorted.none { it.first == clean }) {
            if (sorted.size >= 8) {
                sorted[sorted.lastIndex] = clean to 0.0
            } else {
                sorted.add(clean to 0.0)
            }
        }
        return sorted
    }

    private fun invalidRegionIndices(str: String, segmented: List<String>): Set<Int> {
        val indices = LinkedHashSet<Int>()
        var pos = 0
        for (part in segmented) {
            if (!PinyinSegmenter.isValidSyllable(part)) {
                val start = maxOf(0, pos - 1)
                val end = minOf(str.length - 1, pos + part.length)
                for (idx in start..end) {
                    indices.add(idx)
                }
            }
            pos += part.length
        }
        return indices
    }

    fun expandSyllable(syl: String, settings: PadKeySettings): List<Pair<String, Double>> =
        expandSyllable(syl, DecoderOptions.from(settings))

    internal fun expandSyllable(syl: String, options: DecoderOptions): List<Pair<String, Double>> {
        if (syl.isEmpty()) return listOf(syl to 0.0)
        val c0 = syl[0]
        val cLast = syl[syl.length - 1]
        val mayRetro = options.fuzzyRetroflex && (c0 == 'z' || c0 == 'c' || c0 == 's')
        val mayNasal = options.fuzzyNasal && (cLast == 'n' || cLast == 'g')
        val maySouthern = options.fuzzyInitialNLFR && (c0 == 'n' || c0 == 'l' || c0 == 'r' || c0 == 'f' || c0 == 'h')
        if (!mayRetro && !mayNasal && !maySouthern) {
            return when (syl) {
                "ni" -> listOf("ni" to 0.0, "nin" to -0.55)
                "nin" -> listOf("nin" to 0.0, "ni" to -3.80)
                else -> listOf(syl to 0.0)
            }
        }
        val map = LinkedHashMap<String, Double>(6)
        map[syl] = 0.0

        fun addIfValid(candidate: String, penalty: Double) {
            if (PinyinSegmenter.isValidSyllable(candidate)) {
                val prev = map[candidate]
                if (prev == null || penalty > prev) {
                    map[candidate] = penalty
                }
            }
        }

        // Polite / frequent ni <-> nin association (你 <-> 您); explicit `nin` must never be hijacked by `ni`
        if (syl == "ni") addIfValid("nin", -0.55)
        if (syl == "nin") addIfValid("ni", -3.80)

        // Retroflex: zh <-> z, ch <-> c, sh <-> s (calibrated so exact spelling stays #1 for common words)
        if (mayRetro) {
            val baseList = map.entries.toList()
            for ((k, p) in baseList) {
                val swapped = when {
                    k.startsWith("zh") -> "z" + k.substring(2)
                    k.startsWith("ch") -> "c" + k.substring(2)
                    k.startsWith("sh") -> "s" + k.substring(2)
                    k.startsWith("z") -> "zh" + k.substring(1)
                    k.startsWith("c") -> "ch" + k.substring(1)
                    k.startsWith("s") -> "sh" + k.substring(1)
                    else -> null
                }
                if (swapped != null) {
                    val pairId = when {
                        k.startsWith("zh") || k.startsWith("z") -> "z_zh"
                        k.startsWith("ch") || k.startsWith("c") -> "c_ch"
                        k.startsWith("sh") || k.startsWith("s") -> "s_sh"
                        else -> null
                    }
                    if (pairId != null && options.isFuzzyPairEnabled(pairId)) {
                        addIfValid(swapped, p - 2.15)
                    }
                }
            }
        }

        // Nasal finals: an <-> ang, en <-> eng, in <-> ing (covers ian/iang, uan/uang)
        if (mayNasal) {
            val baseList = map.entries.toList()
            for ((k, p) in baseList) {
                val swapped = when {
                    k.endsWith("ang") -> k.dropLast(1)
                    k.endsWith("eng") -> k.dropLast(1)
                    k.endsWith("ing") -> k.dropLast(1)
                    k.endsWith("an") -> k + "g"
                    k.endsWith("en") -> k + "g"
                    k.endsWith("in") -> k + "g"
                    else -> null
                }
                if (swapped != null) {
                    val pairId = when {
                        k.endsWith("ang") || k.endsWith("an") -> "an_ang"
                        k.endsWith("eng") || k.endsWith("en") -> "en_eng"
                        k.endsWith("ing") || k.endsWith("in") -> "in_ing"
                        else -> null
                    }
                    if (pairId != null && options.isFuzzyPairEnabled(pairId)) {
                        addIfValid(swapped, p - 2.15)
                    }
                }
            }
        }

        // Southern initial fuzzies: n <-> l, f <-> h, r <-> l
        if (maySouthern) {
            val baseList = map.entries.toList()
            for ((k, p) in baseList) {
                when {
                    k.startsWith("n") -> {
                        if (options.isFuzzyPairEnabled("n_l")) {
                            addIfValid("l" + k.substring(1), p - 2.15)
                        }
                    }
                    k.startsWith("l") -> {
                        if (options.isFuzzyPairEnabled("n_l")) {
                            addIfValid("n" + k.substring(1), p - 2.15)
                        }
                        if (options.isFuzzyPairEnabled("r_l")) {
                            addIfValid("r" + k.substring(1), p - 2.30)
                        }
                    }
                    k.startsWith("r") -> {
                        if (options.isFuzzyPairEnabled("r_l")) {
                            addIfValid("l" + k.substring(1), p - 2.30)
                        }
                    }
                    k.startsWith("f") -> {
                        if (options.isFuzzyPairEnabled("f_h")) {
                            addIfValid("h" + k.substring(1), p - 2.15)
                        }
                    }
                    k.startsWith("h") -> {
                        if (options.isFuzzyPairEnabled("f_h")) {
                            addIfValid("f" + k.substring(1), p - 2.15)
                        }
                    }
                }
            }
        }

        if (map.size == 1) return listOf(syl to 0.0)
        return map.entries.sortedByDescending { it.value }.map { it.key to it.value }
    }

    fun expandChunkCodes(
        syllables: List<String>,
        settings: PadKeySettings,
        maxCombos: Int = 20
    ): List<Pair<String, Double>> = expandChunkCodes(syllables, DecoderOptions.from(settings), maxCombos)

    internal fun expandChunkCodes(
        syllables: List<String>,
        options: DecoderOptions,
        maxCombos: Int = 20
    ): List<Pair<String, Double>> {
        if (syllables.isEmpty()) return emptyList()
        if (syllables.size == 1) {
            val single = expandSyllable(syllables[0], options)
            return if (single.size > maxCombos) single.subList(0, maxCombos) else single
        }
        if (!options.hasAnyFuzzy) {
            var hasNiOrNin = false
            for (i in syllables.indices) {
                val s = syllables[i]
                if (s == "ni" || s == "nin") {
                    hasNiOrNin = true
                    break
                }
            }
            if (!hasNiOrNin) {
                val joined = if (syllables.size == 1) syllables[0] else buildString(16) {
                    for (i in syllables.indices) append(syllables[i])
                }
                return listOf(joined to 0.0)
            }
        }
        val maxPenaltyCutoff = when (syllables.size) {
            1 -> -5.20
            else -> -7.80
        }
        var acc = listOf("" to 0.0)
        for (i in syllables.indices) {
            val syl = syllables[i]
            val variants = expandSyllable(syl, options)
            val vLimit = minOf(4, variants.size)
            val next = ArrayList<Pair<String, Double>>(acc.size * vLimit)
            for (ai in acc.indices) {
                val (prefix, p1) = acc[ai]
                for (vi in 0 until vLimit) {
                    val (v, p2) = variants[vi]
                    val totalP = p1 + p2
                    if (totalP >= maxPenaltyCutoff) {
                        next.add((prefix + v) to totalP)
                    }
                }
            }
            if (next.size > 1) next.sortByDescending { it.second }
            acc = if (next.size > maxCombos) next.subList(0, maxCombos) else next
        }
        return acc
    }
}
