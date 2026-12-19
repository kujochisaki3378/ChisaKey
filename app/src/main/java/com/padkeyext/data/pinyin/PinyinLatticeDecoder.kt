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
        val score: Double
    )

    private data class BeamState(
        val text: String,
        val lastWord: String,
        val score: Double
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
    ): List<Pair<String, Double>> {
        val lattice = PinyinSegmenter.buildSyllableLattice(rawInput)
        val n = lattice.length
        if (n == 0) return emptyList()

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

        for (i in 0 until n) {
            fullPathBuffer.clear()
            mixedPathBuffer.clear()
            dfsAcc.clear()
            collectFullPaths(i, 0, dfsAcc)
            dfsAcc.clear()
            collectMixedPaths(i, 0, dfsAcc, 0, hasNonFull = false)
            if (fullPathBuffer.isEmpty() && mixedPathBuffer.isEmpty()) continue

            perEndBest.clear()
            fun recordSpanWord(end: Int, word: String, score: Double) {
                val map = perEndBest.getOrPut(end) { HashMap(8) }
                val prev = map[word]
                if (prev == null || score > prev) {
                    map[word] = score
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
                        // scale negative fuzzy acoustic penalties by 1.80 so exact syllables (~3.9 nats)
                        // reliably stay ahead of high-frequency fuzzy homophones (e.g. 天坛 vs 天堂).
                        val latticeFuzzyPenalty = if (fuzzyPenalty < 0.0) fuzzyPenalty * 1.80 else 0.0
                        PinyinEngine.lookupUserWords(code).takeIf { it.isNotEmpty() }?.forEach { uw ->
                            if (!crossesInteriorHardBoundary || uw.word.length >= len) {
                                recordSpanWord(end, uw.word, PinyinEngine.userChunkScore(uw, now, latticeFuzzyPenalty))
                            }
                        }
                        ExtensionDictManager.lookup(code).take(6).forEach { (extWord, extWeight) ->
                            // Tier-3 ext words only join the multi-word DAG as 3+ char words; obscure
                            // 2-char ext entries must not hijack everyday 2-char main-dict words.
                            if (extWord.length == len && extWord.length >= 3 && !isFilteredName(extWord, extWeight)) {
                                val normWt = ExtensionDictManager.normalizedExtWeight(extWord, extWeight)
                                val tier3Discount = if (extWeight < 1_500) -1.5 else 0.0
                                val exactPhrase = allowPhraseCalibration && fuzzyPenalty == 0.0 && len >= 2
                                recordSpanWord(
                                    end,
                                    extWord,
                                    PinyinEngine.dictChunkScore(normWt, latticeFuzzyPenalty + tier3Discount, exactMultiSyllableBonus = exactPhrase)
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
                                recordSpanWord(
                                    end,
                                    dw.word,
                                    PinyinEngine.dictChunkScore(dw.weight, latticeFuzzyPenalty + splitSyllablePenalty, exactMultiSyllableBonus = dw.syllableCount >= 2)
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
                    val carvePenalty = path.count { e ->
                        e.isInitialAbbr && (
                            (e.end == e.start + 1 && carvedInitialAt[e.start]) ||
                                (e.end > e.start + 1 && isCarvingValidSyllable(lattice.cleanInput, e, lattice.hardBoundaries))
                            )
                    } * SYLLABLE_CARVE_PENALTY
                    var taken = 0
                    for (spanAbbr in PinyinDisplayFormatter.expandFuzzyAbbrs(spanSyllables, settings)) {
                        val abbrMatches = PinyinDictIndex.lookupAbbr(spanAbbr)
                        for (dw in abbrMatches) {
                            val mixPenalty = PinyinDisplayFormatter.matchMixedSyllables(dw.pyField, spanSyllables, settings)
                            if (mixPenalty != null) {
                                // Slightly extra penalty when ALL edges are 1-letter initials so full parses always win ties
                                val allAbbrExtra = if (path.all { it.isInitialAbbr }) -0.9 else -0.35
                                recordSpanWord(
                                    end,
                                    dw.word,
                                    PinyinEngine.dictChunkScore(dw.weight, mixPenalty + allAbbrExtra + carvePenalty)
                                )
                                taken++
                                if (taken >= 14) break
                            }
                        }
                        if (taken >= 14) break
                    }
                } else if (len == 1 && path[0].isInitialAbbr && path[0].text.length == 1) {
                    val carvePenalty = if (carvedInitialAt[path[0].start]) SYLLABLE_CARVE_PENALTY else 0.0
                    val initPenalty = (if (end == n) -1.65 else -2.75) + carvePenalty
                    PinyinDictIndex.lookupInitialSingleChars(path[0].text[0], limit = 6).forEach { dw ->
                        recordSpanWord(end, dw.word, PinyinEngine.dictChunkScore(dw.weight, initPenalty))
                    }
                } else if (len == 1 && path[0].isPrefix && end == n) {
                    PinyinDictIndex.lookupPrefix(path[0].text, limit = 3).forEach { dw ->
                        recordSpanWord(end, dw.word, PinyinEngine.dictChunkScore(dw.weight, -2.1))
                    }
                }
            }

            for (path in fullPathBuffer) processSpanPath(path)
            for (path in mixedPathBuffer) processSpanPath(path)

            if (perEndBest.isNotEmpty()) {
                val cands = ArrayList<SpanWordCand>(perEndBest.size * 3)
                for ((end, wordScores) in perEndBest) {
                    val sorted = wordScores.entries
                        .sortedByDescending { it.value }
                        .take(LATTICE_MAX_SPAN_CANDS)
                    for (entry in sorted) {
                        cands.add(SpanWordCand(end = end, word = entry.key, score = entry.value))
                    }
                }
                wordEdgesFrom[i] = cands
            }
        }

        // Step 2: Top-K Beam Search over character indices 0..n with Bigram LM transitions
        val beams = Array<MutableList<BeamState>>(n + 1) { ArrayList() }
        beams[0].add(BeamState(text = "", lastWord = contextWord, score = 0.0))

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

            for (state in pruned) {
                for (edge in edges) {
                    val nextList = beams[edge.end]
                    val bgBonus = if (state.lastWord.isNotEmpty()) {
                        if (pos == 0) {
                            // Dual-anchor context only prefixes the sentence start; deeper transitions
                            // keep the in-sentence word bigram exactly as before.
                            PinyinBigramIndex.contextualBigramBonus(contextWord, secondaryContextWord, edge.word)
                        } else {
                            PinyinBigramIndex.bigramBonus(state.lastWord, edge.word)
                        }
                    } else {
                        0.0
                    }
                    nextList.add(
                        BeamState(
                            text = state.text + edge.word,
                            lastWord = edge.word,
                            score = state.score + edge.score + bgBonus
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
        val results = ArrayList<Pair<String, Double>>(maxResults)
        val seenOut = HashSet<String>(maxResults * 2)
        for (st in finalBeam) {
            if (st.text.isNotEmpty() && seenOut.add(st.text)) {
                results.add(st.text to st.score)
                if (results.size >= maxResults) break
            }
        }
        return results
    }
}
