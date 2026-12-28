package com.padkeyext.data.pinyin

import com.padkeyext.data.prefs.PadKeySettings

/**
 * Full-coverage Syllable Lattice DAG + Top-K Beam Search sentence decoder extracted from
 * [PinyinEngine] so sentence decoding and Bigram transition scoring evolve independently.
 */
internal object PinyinLatticeDecoder {

    internal const val LATTICE_BEAM_WIDTH = 35
    private const val LATTICE_MAX_SPAN_CANDS = 8
    internal const val LATTICE_MAX_SENTENCE_RESULTS = 8
    private const val SYLLABLE_CARVE_PENALTY = -4.2
    private const val CLEAN_FULL_CARVE_PENALTY = -7.5
    private const val CARVED_MID_O_PENALTY = -4.5
    private const val UNCOLLOCATED_FUZZY_SINGLE_CHAR_PENALTY = -0.85
    private const val FLAG_FUZZY_SINGLE = 1
    private const val FLAG_FUZZY_EDGE = 2
    private const val CARVE_COUNT_SHIFT = 2

    private data class PrefixCacheKey(
        val version: Long,
        val allowPhraseCalibration: Boolean,
        val hasApostrophe: Boolean,
        val fuzzyRetroflex: Boolean,
        val fuzzyNasal: Boolean,
        val fuzzyInitialNLFR: Boolean,
        val fuzzyDisabledPairs: Set<String>,
        val hidePersonNameCandidates: Boolean,
        val customPersonNameSet: Set<String>,
        val hasLm: Boolean,
        val hasBigram: Boolean
    )

    private class PrefixCacheEntry(
        val cleanInput: String,
        val hardBoundaries: BooleanArray,
        val key: PrefixCacheKey,
        val isCleanFull: Boolean,
        val isCleanLongFull: Boolean,
        val wordEdgesFrom: Array<List<SpanWordCand>>,
        val maxPathEndFrom: IntArray
    )

    private val prefixCacheLock = Any()

    @Volatile
    private var cachedPrefix: PrefixCacheEntry? = null

    @Volatile
    internal var lastReusedPrefixPositionsForTest: Int = 0

    internal fun invalidatePrefixCache() {
        PinyinLexiconEpoch.bump()
        synchronized(prefixCacheLock) {
            cachedPrefix = null
            lastReusedPrefixPositionsForTest = 0
        }
    }

    private fun commonBoundaryPrefixLength(
        prevClean: String,
        prevHard: BooleanArray,
        curClean: String,
        curHard: BooleanArray
    ): Int {
        val limit = minOf(prevClean.length, curClean.length)
        var k = 0
        while (k < limit && prevClean[k] == curClean[k] && prevHard[k] == curHard[k]) {
            k++
        }
        return k
    }

    private fun isCarvingValidSyllable(
        clean: String,
        edge: PinyinSegmenter.LatticeEdge,
        hardBoundaries: BooleanArray
    ): Boolean {
        if (!edge.isInitialAbbr) return false
        val s = edge.start
        val e = edge.end
        val n = clean.length
        // Left-merge: e.g. `jin` + `g` = `jing`, `guan` + `g` = `guang`, `a` + `n` = `an`
        if (s > 0 && !hardBoundaries[s]) {
            val maxLeft = minOf(5, s)
            for (lLen in 1..maxLeft) {
                val ls = s - lLen
                if (lLen > 1 && hardBoundaries[ls + 1]) break
                if (PinyinSegmenter.isValidSyllable(clean.substring(ls, s)) &&
                    PinyinSegmenter.isValidSyllable(clean.substring(ls, e))
                ) {
                    return true
                }
            }
        }
        // Right-merge: e.g. `z` + `hu` = `zhu`, `z` + `hen` = `zhen`, `c` + `an` = `can`
        if (e < n && !hardBoundaries[e]) {
            val maxRight = minOf(5, n - e)
            for (rLen in 1..maxRight) {
                val re = e + rLen
                if (rLen > 1 && hardBoundaries[re - 1]) break
                if (PinyinSegmenter.isValidSyllable(clean.substring(e, re)) &&
                    PinyinSegmenter.isValidSyllable(clean.substring(s, re))
                ) {
                    return true
                }
            }
        }
        return false
    }

    private data class SpanWordCand(
        val end: Int,
        val word: String,
        val score: Double,
        val wordId: Int,
        val lastCharId: Int,
        val isFuzzySingleChar: Boolean = false,
        val isFuzzyEdge: Boolean = false,
        val carveCount: Int = 0
    )

    internal data class LatticeSentence(
        val text: String,
        val score: Double,
        val isUncollocatedGlue: Boolean
    )

    private data class BeamState(
        val text: String,
        val lastWord: String,
        val lastWordId: Int,
        val lastCharId: Int,
        val score: Double,
        val wordCount: Int = 0,
        val collocatedTransitions: Int = 0,
        val carveCount: Int = 0,
        val hasFuzzyEdge: Boolean = false,
        val pendingUncollocatedFuzzySingle: Boolean = false
    )

    /**
     * Full-coverage Syllable Lattice DAG + Top-35 Beam Search sentence decoder over raw input
     * character indices `0..n`.
     */
    fun composeLatticeSentences(
        rawInput: String,
        settings: PadKeySettings,
        now: Long = System.currentTimeMillis(),
        beamWidth: Int = LATTICE_BEAM_WIDTH,
        maxResults: Int = LATTICE_MAX_SENTENCE_RESULTS,
        allowPhraseCalibration: Boolean = true,
        contextWord: String = "",
        customPersonNameSet: Set<String> = emptySet(),
        secondaryContextWord: String = ""
    ): List<Pair<String, Double>> = composeLatticeSentencesDetailed(
        rawInput = rawInput,
        settings = settings,
        now = now,
        beamWidth = beamWidth,
        maxResults = maxResults,
        allowPhraseCalibration = allowPhraseCalibration,
        contextWord = contextWord,
        customPersonNameSet = customPersonNameSet,
        secondaryContextWord = secondaryContextWord
    ).map { it.text to it.score }

    fun composeLatticeSentencesDetailed(
        rawInput: String,
        settings: PadKeySettings,
        now: Long = System.currentTimeMillis(),
        beamWidth: Int = LATTICE_BEAM_WIDTH,
        maxResults: Int = LATTICE_MAX_SENTENCE_RESULTS,
        allowPhraseCalibration: Boolean = true,
        contextWord: String = "",
        customPersonNameSet: Set<String> = emptySet(),
        secondaryContextWord: String = ""
    ): List<LatticeSentence> {
        val lattice = PinyinSegmenter.buildSyllableLattice(rawInput)
        val n = lattice.length
        if (n == 0) return emptyList()

        val hasApostrophe = rawInput.contains('\'')
        val hasLm = PinyinCollocationLm.isLoaded()
        val hasBigram = PinyinBigramIndex.isLoaded()
        val primarySeg = PinyinSegmenter.segment(lattice.cleanInput)
        val primaryInvalidCount = PinyinSegmenter.countInvalidFragments(primarySeg)
        val isCleanFull = !hasApostrophe && primaryInvalidCount == 0
        val isCleanLongFull = n >= 16 && isCleanFull
        val hasIncompleteTrailingPrefix = PinyinDisplayFormatter.isTrailingIncompletePrefix(primarySeg)
        val nonFuzzySettings = if (isCleanFull) {
            settings.copy(fuzzyRetroflex = false, fuzzyNasal = false, fuzzyInitialNLFR = false)
        } else {
            settings
        }
        val cacheKey = PrefixCacheKey(
            version = PinyinLexiconEpoch.current(),
            allowPhraseCalibration = allowPhraseCalibration,
            hasApostrophe = hasApostrophe,
            fuzzyRetroflex = settings.fuzzyRetroflex,
            fuzzyNasal = settings.fuzzyNasal,
            fuzzyInitialNLFR = settings.fuzzyInitialNLFR,
            fuzzyDisabledPairs = settings.fuzzyDisabledPairs,
            hidePersonNameCandidates = settings.hidePersonNameCandidates,
            customPersonNameSet = customPersonNameSet,
            hasLm = hasLm,
            hasBigram = hasBigram
        )
        val prevSnapshot = cachedPrefix
        val matchedPrefixLen = if (
            prevSnapshot != null &&
            prevSnapshot.key == cacheKey &&
            prevSnapshot.isCleanFull == isCleanFull &&
            prevSnapshot.isCleanLongFull == isCleanLongFull &&
            prevSnapshot.cleanInput.length >= 8
        ) {
            commonBoundaryPrefixLength(
                prevSnapshot.cleanInput,
                prevSnapshot.hardBoundaries,
                lattice.cleanInput,
                lattice.hardBoundaries
            )
        } else {
            0
        }
        val safePrefixEnd = if (matchedPrefixLen >= 8) matchedPrefixLen - 6 else 0
        val canReusePrefix = safePrefixEnd > 0

        // Custom person names are ALWAYS preserved inside multi-word sentence DAGs even when the filter is ON.
        fun isFilteredName(word: String, weight: Int): Boolean =
            settings.hidePersonNameCandidates &&
                word !in customPersonNameSet &&
                ChinesePersonNameFilter.isLikelyPersonName(word, weight)

        // Step 1: Collect multi-candidate word edges starting at every character position i in 0 until n
        // Separate buffers + longest-first traversal ensure exact full-syllable spans are never
        // crowded out by initial-abbr combinations (e.g. `tian'an'men`, `guang'chang`, `xiang'gang`).
        val wordEdgesFrom = Array<List<SpanWordCand>>(n) { emptyList() }
        val fullPathBuffer = ArrayList<List<PinyinSegmenter.LatticeEdge>>(48)
        val mixedPathBuffer = ArrayList<List<PinyinSegmenter.LatticeEdge>>(24)

        fun collectFullPaths(
            pos: Int,
            depth: Int,
            acc: MutableList<PinyinSegmenter.LatticeEdge>
        ) {
            if (fullPathBuffer.size >= 48) return
            if (depth > 0) {
                fullPathBuffer.add(ArrayList(acc))
            }
            if (depth >= 4 || pos >= n) return
            val outgoing = lattice.edgesFrom[pos]
            for (idx in outgoing.lastIndex downTo 0) {
                val edge = outgoing[idx]
                if (!edge.isFullSyllable) continue
                acc.add(edge)
                collectFullPaths(edge.end, depth + 1, acc)
                acc.removeAt(acc.lastIndex)
            }
        }

        fun collectMixedPaths(
            pos: Int,
            depth: Int,
            acc: MutableList<PinyinSegmenter.LatticeEdge>,
            abbrUsed: Int,
            hasNonFull: Boolean
        ) {
            if (mixedPathBuffer.size >= 24) return
            if (depth > 0 && hasNonFull) {
                mixedPathBuffer.add(ArrayList(acc))
            }
            if (depth >= 4 || pos >= n) return
            val outgoing = lattice.edgesFrom[pos]
            for (idx in outgoing.lastIndex downTo 0) {
                val edge = outgoing[idx]
                val nextAbbr = abbrUsed + if (edge.isInitialAbbr || edge.isPrefix) 1 else 0
                if (edge.isPrefix && edge.end != n) continue
                if (depth > 0 && edge.isInitialAbbr && nextAbbr > 4) continue
                val nextHasNonFull = hasNonFull || !edge.isFullSyllable
                acc.add(edge)
                collectMixedPaths(edge.end, depth + 1, acc, nextAbbr, nextHasNonFull)
                acc.removeAt(acc.lastIndex)
            }
        }

        val perEndBest = HashMap<Int, HashMap<String, Double>>(16)
        val dfsAcc = ArrayList<PinyinSegmenter.LatticeEdge>(4)
        val carvedInitialAt = BooleanArray(n) { pos ->
            lattice.edgesFrom[pos].any { it.isInitialAbbr && it.end == pos + 1 && isCarvingValidSyllable(lattice.cleanInput, it, lattice.hardBoundaries) }
        }

        val maxPathEndFrom = IntArray(n)
        var reusedPositions = 0
        for (i in 0 until n) {
            if (canReusePrefix && i < safePrefixEnd && prevSnapshot!!.maxPathEndFrom[i] < safePrefixEnd) {
                wordEdgesFrom[i] = prevSnapshot.wordEdgesFrom[i]
                maxPathEndFrom[i] = prevSnapshot.maxPathEndFrom[i]
                reusedPositions++
                continue
            }
            fullPathBuffer.clear()
            mixedPathBuffer.clear()
            dfsAcc.clear()
            collectFullPaths(i, 0, dfsAcc)
            if (!isCleanLongFull || i >= n - 3) {
                dfsAcc.clear()
                collectMixedPaths(i, 0, dfsAcc, 0, hasNonFull = false)
            }
            if (fullPathBuffer.isEmpty() && mixedPathBuffer.isEmpty()) {
                maxPathEndFrom[i] = i
                continue
            }

            perEndBest.clear()
            val perEndFlags = HashMap<Int, HashMap<String, Int>>(8)
            fun recordSpanWord(
                end: Int,
                word: String,
                score: Double,
                isFuzzySingle: Boolean = false,
                isFuzzyEdge: Boolean = false,
                carveCount: Int = 0
            ) {
                val map = perEndBest.getOrPut(end) { HashMap(8) }
                val prev = map[word]
                if (prev == null || score > prev) {
                    map[word] = score
                    val flags = (if (isFuzzySingle) FLAG_FUZZY_SINGLE else 0) or
                        (if (isFuzzyEdge) FLAG_FUZZY_EDGE else 0) or
                        (carveCount shl CARVE_COUNT_SHIFT)
                    if (flags != 0) {
                        perEndFlags.getOrPut(end) { HashMap(4) }[word] = flags
                    } else {
                        perEndFlags[end]?.remove(word)
                    }
                }
            }

            fun processSpanPath(path: List<PinyinSegmenter.LatticeEdge>) {
                val end = path.last().end
                val len = path.size
                val allFull = path.all { it.isFullSyllable }
                val hasInit = path.any { it.isInitialAbbr }
                val hasPrefix = path.any { it.isPrefix }
                val spanSyllables = path.map { it.text }
                val crossesInteriorHardBoundary = (i + 1 until end).any { lattice.hardBoundaries[it] }

                if (allFull) {
                    val combos = PinyinFuzzyCorrector.expandChunkCodes(
                        spanSyllables,
                        settings,
                        maxCombos = if (len <= 2) 8 else 10
                    )
                    for ((code, fuzzyPenalty) in combos) {
                        // In multi-word sentence DAGs (where the old per-syllable bonus was removed),
                        // scale negative fuzzy acoustic penalties by 1.80 for multi-syllable words (~3.9 nats)
                        // and 2.95 for single-char edges (~6.3 nats) so high-frequency fuzzy function words
                        // (e.g. `并`/`是`) never hijack exact low-frequency syllables (e.g. `宾`/`滨` in
                        // `binshousi`) without genuine Bigram/CKLM collocation support.
                        val isFuzzyEdge = fuzzyPenalty < 0.0
                        val latticeFuzzyPenalty = when {
                            !isFuzzyEdge -> 0.0
                            len == 1 -> fuzzyPenalty * 2.95
                            else -> fuzzyPenalty * 1.80
                        }
                        val isFuzzySingle = (len == 1 && isFuzzyEdge)
                        // Guard against carving an isolated `"o"` interjection out of a mistyped consonant+o
                        // sequence (e.g. `donh` -> `d + o`, `so` -> `s + o`). Legitimate `o` after a vowel
                        // (`wodeoxiang`), at input start, or after explicit `'` is untouched.
                        val carvedOPenalty = if (
                            len == 1 &&
                            spanSyllables[0] == "o" &&
                            i > 0 &&
                            !lattice.hardBoundaries[i] &&
                            lattice.cleanInput[i - 1] !in "aeiou" &&
                            !PinyinSegmenter.isValidSyllable("${lattice.cleanInput[i - 1]}o")
                        ) {
                            CARVED_MID_O_PENALTY
                        } else {
                            0.0
                        }
                        PinyinEngine.lookupUserWords(code).takeIf { it.isNotEmpty() }?.forEach { uw ->
                            if (!crossesInteriorHardBoundary || uw.word.length >= len) {
                                recordSpanWord(
                                    end,
                                    uw.word,
                                    PinyinEngine.userChunkScore(uw, now, latticeFuzzyPenalty + carvedOPenalty),
                                    isFuzzySingle = isFuzzySingle,
                                    isFuzzyEdge = isFuzzyEdge
                                )
                            }
                        }
                        ExtensionDictManager.lookup(code).take(6).forEach { (extWord, extWeight) ->
                            // Tier-3 ext words only join the multi-word DAG as 3+ char words; obscure
                            // 2-char ext entries must not hijack everyday 2-char main-dict words.
                            if (extWord.length == len && extWord.length >= 3 && !isFilteredName(extWord, extWeight)) {
                                val normWt = ExtensionDictManager.normalizedExtWeight(extWord, extWeight)
                                val isFullSpanWholeWord = (i == 0 && end == n && fuzzyPenalty == 0.0)
                                val tier3Discount = when {
                                    isFullSpanWholeWord -> if (extWeight < 100) -0.4 else 0.0
                                    extWeight < 1_500 -> -1.5
                                    else -> 0.0
                                }
                                val exactPhrase = allowPhraseCalibration && fuzzyPenalty == 0.0 && len >= 2
                                val coherence = if (hasLm && fuzzyPenalty == 0.0 && len in 3..4) {
                                    PinyinCollocationLm.wordCoherenceBonus(extWord)
                                } else 0.0
                                recordSpanWord(
                                    end,
                                    extWord,
                                    PinyinEngine.dictChunkScore(normWt, latticeFuzzyPenalty + tier3Discount + coherence, exactMultiSyllableBonus = exactPhrase),
                                    isFuzzyEdge = isFuzzyEdge
                                )
                            }
                        }
                        val dictLimit = when {
                            fuzzyPenalty < 0.0 -> 3
                            len == 1 -> 10
                            else -> 6
                        }
                        PinyinDictIndex.lookupFull(code)
                            .asSequence()
                            .filter { dw -> dw.syllableCount == len && !isFilteredName(dw.word, dw.weight) }
                            .take(dictLimit)
                            .forEach { dw ->
                                // Exact edges get 0.0 bonus; the old 1.05*len "split cheat" reward is gone.
                                // A valid single syllable split into 2 syllables is penalized (harder for
                                // low-weight splits, mild inside longer sentences so `liang` doesn't split
                                // into `里昂` ahead of `两项`, while standalone `xian` -> `西安` is untouched).
                                val splitSyllablePenalty = if (
                                    len == 2 &&
                                    !rawInput.contains('\'') &&
                                    PinyinSegmenter.isValidSyllable(code)
                                ) {
                                    when {
                                        dw.weight < 15_000 -> -2.4
                                        n > code.length -> -1.35
                                        else -> 0.0
                                    }
                                } else 0.0
                                val coherence = if (hasLm && fuzzyPenalty == 0.0 && len in 3..4) {
                                    PinyinCollocationLm.wordCoherenceBonus(dw.word)
                                } else 0.0
                                recordSpanWord(
                                    end,
                                    dw.word,
                                    PinyinEngine.dictChunkScore(dw.weight, latticeFuzzyPenalty + splitSyllablePenalty + coherence + carvedOPenalty, exactMultiSyllableBonus = dw.syllableCount >= 2),
                                    isFuzzySingle = isFuzzySingle,
                                    isFuzzyEdge = isFuzzyEdge
                                )
                            }
                    }
                    // Allow shorthand `o` -> `ou` inside lattice spans (e.g. `wodeoxiang` -> `我的偶像`)
                    if (len in 2..4 && spanSyllables.any { it == "o" }) {
                        val ouSpanCode = spanSyllables.joinToString("") { if (it == "o") "ou" else it }
                        PinyinDictIndex.lookupFull(ouSpanCode)
                            .asSequence()
                            .filter { dw -> dw.syllableCount == len && !isFilteredName(dw.word, dw.weight) }
                            .take(4)
                            .forEach { dw ->
                                recordSpanWord(
                                    end,
                                    dw.word,
                                    PinyinEngine.dictChunkScore(dw.weight, -0.85, exactMultiSyllableBonus = true)
                                )
                            }
                    }
                } else if (len in 2..4 && !hasPrefix && hasInit) {
                    val carveCount = path.count { e ->
                        e.isInitialAbbr && (
                            (e.end == e.start + 1 && carvedInitialAt[e.start]) ||
                                (e.end > e.start + 1 && isCarvingValidSyllable(lattice.cleanInput, e, lattice.hardBoundaries))
                            )
                    }
                    // On clean full-pinyin input (zero invalid fragments, no explicit apostrophe),
                    // reject spans that carve 2+ valid syllables into initials (e.g. `binshousi` -> `n+s+hou`),
                    // forbid stacking fuzzy matching onto a carved span, and penalize single-carve spans strongly.
                    if (isCleanFull && carveCount >= 2) return
                    val forbidFuzzyOnCarved = isCleanFull && carveCount >= 1
                    val effectiveSettings = if (forbidFuzzyOnCarved) nonFuzzySettings else settings
                    val carveUnitPenalty = if (isCleanFull) CLEAN_FULL_CARVE_PENALTY else SYLLABLE_CARVE_PENALTY
                    val carvePenalty = carveCount * carveUnitPenalty
                    val initCount = path.count { it.isInitialAbbr }
                    val exactInitFloor = -0.85 * initCount - 0.01
                    var taken = 0
                    for (spanAbbr in PinyinDisplayFormatter.expandFuzzyAbbrs(spanSyllables, effectiveSettings)) {
                        val abbrMatches = PinyinDictIndex.lookupAbbr(spanAbbr)
                        for (dw in abbrMatches) {
                            val mixPenalty = PinyinDisplayFormatter.matchMixedSyllables(dw.pyField, spanSyllables, effectiveSettings)
                            if (mixPenalty != null) {
                                // Slightly extra penalty when ALL edges are 1-letter initials so full parses always win ties
                                val allAbbrExtra = if (path.all { it.isInitialAbbr }) -0.9 else -0.35
                                recordSpanWord(
                                    end,
                                    dw.word,
                                    PinyinEngine.dictChunkScore(dw.weight, mixPenalty + allAbbrExtra + carvePenalty),
                                    isFuzzyEdge = !forbidFuzzyOnCarved && mixPenalty < exactInitFloor,
                                    carveCount = carveCount
                                )
                                taken++
                                if (taken >= 14) break
                            }
                        }
                        if (taken >= 14) break
                    }
                } else if (len == 1 && path[0].isInitialAbbr && path[0].text.length == 1) {
                    val isCarved = carvedInitialAt[path[0].start]
                    val carveCount = if (isCarved) 1 else 0
                    val carvePenalty = if (isCarved) {
                        if (isCleanFull) CLEAN_FULL_CARVE_PENALTY else SYLLABLE_CARVE_PENALTY
                    } else 0.0
                    val initPenalty = (if (end == n) -1.65 else -2.75) + carvePenalty
                    PinyinDictIndex.lookupInitialSingleChars(path[0].text[0], limit = 6).forEach { dw ->
                        recordSpanWord(
                            end,
                            dw.word,
                            PinyinEngine.dictChunkScore(dw.weight, initPenalty),
                            carveCount = carveCount
                        )
                    }
                } else if (len == 1 && path[0].isPrefix && end == n) {
                    // Only single-syllable chars may complete a trailing incomplete syllable prefix
                    // (prevents `anqua` -> `安全部` or `duoxiaosh` -> `多小时候`).
                    PinyinDictIndex.lookupPrefix(path[0].text, limit = 24)
                        .asSequence()
                        .filter { it.syllableCount == 1 && !isFilteredName(it.word, it.weight) }
                        .take(3)
                        .forEach { dw ->
                            recordSpanWord(end, dw.word, PinyinEngine.dictChunkScore(dw.weight, -2.1))
                        }
                }
            }

            var maxPathEnd = i
            for (path in fullPathBuffer) {
                val end = path.last().end
                if (end > maxPathEnd) maxPathEnd = end
                processSpanPath(path)
            }
            for (path in mixedPathBuffer) {
                val end = path.last().end
                if (end > maxPathEnd) maxPathEnd = end
                processSpanPath(path)
            }
            maxPathEndFrom[i] = maxPathEnd

            if (perEndBest.isNotEmpty()) {
                val cands = ArrayList<SpanWordCand>(perEndBest.size * 3)
                for ((end, wordScores) in perEndBest) {
                    val sorted = wordScores.entries
                        .sortedByDescending { it.value }
                        .take(LATTICE_MAX_SPAN_CANDS)
                    val flagsMap = perEndFlags[end]
                    for (entry in sorted) {
                        val w = entry.key
                        val flags = flagsMap?.get(w) ?: 0
                        cands.add(
                            SpanWordCand(
                                end = end,
                                word = w,
                                score = entry.value,
                                wordId = PinyinBigramIndex.resolveWordId(w),
                                lastCharId = PinyinBigramIndex.resolveLastCharId(w),
                                isFuzzySingleChar = (flags and FLAG_FUZZY_SINGLE) != 0,
                                isFuzzyEdge = (flags and FLAG_FUZZY_EDGE) != 0,
                                carveCount = flags ushr CARVE_COUNT_SHIFT
                            )
                        )
                    }
                }
                wordEdgesFrom[i] = cands
            }
        }

        lastReusedPrefixPositionsForTest = reusedPositions
        if (n >= 8) {
            synchronized(prefixCacheLock) {
                cachedPrefix = PrefixCacheEntry(
                    cleanInput = lattice.cleanInput,
                    hardBoundaries = lattice.hardBoundaries,
                    key = cacheKey,
                    isCleanFull = isCleanFull,
                    isCleanLongFull = isCleanLongFull,
                    wordEdgesFrom = wordEdgesFrom,
                    maxPathEndFrom = maxPathEndFrom
                )
            }
        }

        // Step 2: Top-K Beam Search over character indices 0..n with pre-resolved Bigram & tail-cached CKLM
        val beams = Array<MutableList<BeamState>>(n + 1) { ArrayList() }
        beams[0].add(
            BeamState(
                text = "",
                lastWord = contextWord,
                lastWordId = PinyinBigramIndex.resolveWordId(contextWord),
                lastCharId = PinyinBigramIndex.resolveLastCharId(contextWord),
                score = 0.0
            )
        )
        val tailCache = if (hasLm) DoubleArray(beamWidth.coerceAtLeast(1)) else DoubleArray(0)
        val uniqueTails = if (hasLm) ArrayList<String>(beamWidth) else ArrayList(0)
        val tailIdxArr = if (hasLm) IntArray(beamWidth.coerceAtLeast(1)) else IntArray(0)

        for (pos in 0 until n) {
            val currentBeam = beams[pos]
            if (currentBeam.isEmpty()) continue
            val edges = wordEdgesFrom[pos]
            if (edges.isEmpty()) continue

            // Deduplicate and prune current position to Top-beamWidth
            val pruned = if (currentBeam.size > 1) {
                currentBeam.sortByDescending { it.score }
                val unique = ArrayList<BeamState>(minOf(beamWidth, currentBeam.size))
                val seenText = HashSet<String>(beamWidth * 2)
                for (st in currentBeam) {
                    if (seenText.add(st.text)) {
                        unique.add(st)
                        if (unique.size >= beamWidth) break
                    }
                }
                unique
            } else {
                currentBeam
            }

            if (pos == 0) {
                val ctxText = if (contextWord.length > 3) contextWord.substring(contextWord.length - 3) else contextWord
                for (edge in edges) {
                    if (isCleanFull && (edge.carveCount >= 2 || (edge.carveCount >= 1 && edge.isFuzzyEdge))) {
                        continue
                    }
                    val bgBonus = if (contextWord.isNotEmpty()) {
                        PinyinBigramIndex.contextualBigramBonus(contextWord, secondaryContextWord, edge.word)
                    } else 0.0
                    val lmBonus = if (hasLm) {
                        PinyinCollocationLm.transitionBonus(ctxText, edge.word, isSentenceEnd = (!hasIncompleteTrailingPrefix && edge.end == n))
                    } else 0.0
                    val totalLmBonus = if (lmBonus > 0.0) {
                        maxOf(bgBonus, lmBonus) + 0.20 * minOf(bgBonus, lmBonus)
                    } else {
                        bgBonus
                    }
                    val nextList = beams[edge.end]
                    nextList.add(
                        BeamState(
                            text = edge.word,
                            lastWord = edge.word,
                            lastWordId = edge.wordId,
                            lastCharId = edge.lastCharId,
                            score = edge.score + totalLmBonus,
                            wordCount = 1,
                            collocatedTransitions = if (totalLmBonus > 0.0) 1 else 0,
                            carveCount = edge.carveCount,
                            hasFuzzyEdge = edge.isFuzzyEdge,
                            pendingUncollocatedFuzzySingle = edge.isFuzzySingleChar && (hasLm || hasBigram) && totalLmBonus <= 0.0
                        )
                    )
                    if (nextList.size > beamWidth * 4) {
                        nextList.sortByDescending { it.score }
                        nextList.subList(beamWidth * 2, nextList.size).clear()
                    }
                }
                continue
            }

            // Build deduplicated 3-char tail table once per position so CKLM is queried once per (tail3, edge)
            if (hasLm) {
                uniqueTails.clear()
                for (sIdx in pruned.indices) {
                    val t = pruned[sIdx].text
                    val tail3 = if (t.length > 3) t.substring(t.length - 3) else t
                    var foundIdx = -1
                    for (uIdx in uniqueTails.indices) {
                        if (uniqueTails[uIdx] == tail3) {
                            foundIdx = uIdx
                            break
                        }
                    }
                    if (foundIdx < 0) {
                        foundIdx = uniqueTails.size
                        uniqueTails.add(tail3)
                    }
                    tailIdxArr[sIdx] = foundIdx
                }
            }
            val uCount = uniqueTails.size

            for (edge in edges) {
                val isEnd = !hasIncompleteTrailingPrefix && (edge.end == n)
                val nextList = beams[edge.end]
                if (hasLm) {
                    for (uIdx in 0 until uCount) {
                        tailCache[uIdx] = -1.0
                    }
                }
                for (sIdx in pruned.indices) {
                    val state = pruned[sIdx]
                    val nextCarveCount = state.carveCount + edge.carveCount
                    val nextHasFuzzy = state.hasFuzzyEdge || edge.isFuzzyEdge
                    if (isCleanFull && (nextCarveCount >= 2 || (nextCarveCount >= 1 && nextHasFuzzy))) {
                        continue
                    }
                    val bgBonus = PinyinBigramIndex.bigramBonusFast(
                        state.lastWord, state.lastWordId, state.lastCharId, edge.word, edge.wordId
                    )
                    val lmBonus = if (hasLm) {
                        val tIdx = tailIdxArr[sIdx]
                        var cached = tailCache[tIdx]
                        if (cached < 0.0) {
                            cached = PinyinCollocationLm.transitionBonus(uniqueTails[tIdx], edge.word, isEnd)
                            tailCache[tIdx] = cached
                        }
                        cached
                    } else 0.0
                    val totalLmBonus = if (lmBonus > 0.0) {
                        maxOf(bgBonus, lmBonus) + 0.20 * minOf(bgBonus, lmBonus)
                    } else {
                        bgBonus
                    }
                    // Penalize an uncollocated fuzzy single-char edge (e.g. `团圆` + fuzzy `真`, or
                    // sentence-initial fuzzy `并` + `寿司`) when neither Bigram nor CKLM supports it,
                    // leaving collocated fuzzy phrases untouched.
                    val uncollocatedFuzzyPenalty = if ((hasLm || hasBigram) && totalLmBonus <= 0.0) {
                        var pen = 0.0
                        if (edge.isFuzzySingleChar) pen += UNCOLLOCATED_FUZZY_SINGLE_CHAR_PENALTY
                        if (state.pendingUncollocatedFuzzySingle) pen += UNCOLLOCATED_FUZZY_SINGLE_CHAR_PENALTY
                        pen
                    } else {
                        0.0
                    }
                    nextList.add(
                        BeamState(
                            text = state.text + edge.word,
                            lastWord = edge.word,
                            lastWordId = edge.wordId,
                            lastCharId = edge.lastCharId,
                            score = state.score + edge.score + totalLmBonus + uncollocatedFuzzyPenalty,
                            wordCount = state.wordCount + 1,
                            collocatedTransitions = state.collocatedTransitions + if (totalLmBonus > 0.0) 1 else 0,
                            carveCount = nextCarveCount,
                            hasFuzzyEdge = nextHasFuzzy,
                            pendingUncollocatedFuzzySingle = false
                        )
                    )
                    if (nextList.size > beamWidth * 4) {
                        nextList.sortByDescending { it.score }
                        nextList.subList(beamWidth * 2, nextList.size).clear()
                    }
                }
            }
        }

        val finalBeam = beams[n]
        if (finalBeam.isEmpty()) return emptyList()
        finalBeam.sortByDescending { it.score }
        val rawResults = ArrayList<LatticeSentence>(maxResults)
        val seenOut = HashSet<String>(maxResults * 2)
        for (st in finalBeam) {
            if (st.text.isNotEmpty() && seenOut.add(st.text)) {
                val isGlue = (hasLm || hasBigram) && st.wordCount >= 2 && st.collocatedTransitions == 0
                rawResults.add(LatticeSentence(st.text, st.score, isGlue))
                if (rawResults.size >= maxResults) break
            }
        }
        val isNoisyInvalidInput = primaryInvalidCount > 0 &&
            !hasIncompleteTrailingPrefix &&
            !PinyinSegmenter.isValidMixedSegmentation(primarySeg)
        val kept = PinyinCandidatePruner.pruneLatticeSentences(
            results = rawResults.map { it.text to it.score },
            isMutatedOrInvalid = !allowPhraseCalibration || isNoisyInvalidInput
        )
        if (kept.size == rawResults.size) return rawResults
        val keptTexts = kept.mapTo(HashSet(kept.size)) { it.first }
        return rawResults.filter { it.text in keptTexts }
    }
}
