package com.padkeyext.data.pinyin

import java.util.ServiceLoader
import kotlin.math.ln

/**
 * Zero-allocation callback-based lexicon & bigram backend decoupling [PinyinLatticeDecoder] in
 * `:core-engine` from `:app`-layer mmap dictionaries, Room user-word tables, and extension dicts.
 */
interface LatticeLexiconBackend {
    fun isBigramLoaded(): Boolean = false
    fun resolveWordId(word: String): Int = -1
    fun resolveLastCharId(word: String): Int = -1
    fun contextualBigramBonus(contextWord: String, secondaryContextWord: String, word: String): Double = 0.0
    fun bigramBonusFast(
        prevWord: String,
        prevWordId: Int,
        prevLastCharId: Int,
        word: String,
        wordId: Int
    ): Double = 0.0

    fun forEachUserWord(
        code: String,
        now: Long,
        extraPenalty: Double,
        minWordLen: Int,
        visitor: (word: String, score: Double) -> Unit
    ) {}

    fun forEachExtWord(
        code: String,
        limit: Int,
        visitor: (word: String, weight: Int) -> Unit
    ) {}

    fun normalizedExtWeight(word: String, rawWeight: Int): Int = rawWeight

    fun forEachFullWord(
        code: String,
        syllableLen: Int,
        visitor: (word: String, weight: Int) -> Boolean
    ) {}

    fun forEachAbbrWord(
        abbr: String,
        visitor: (word: String, weight: Int, pyField: String) -> Boolean
    ) {}

    fun forEachInitialSingleChar(
        initial: Char,
        limit: Int,
        visitor: (word: String, weight: Int) -> Unit
    ) {}

    fun forEachPrefixWord(
        prefix: String,
        limit: Int,
        visitor: (word: String, weight: Int, syllableCount: Int) -> Boolean
    ) {}

    fun dictChunkScore(
        weight: Int,
        extraPenalty: Double,
        exactMultiSyllableBonus: Boolean = false
    ): Double {
        val base = ln(weight.coerceAtLeast(1).toDouble()) - 14.5
        val multiBonus = if (exactMultiSyllableBonus) 0.55 else 0.0
        return base + multiBonus + extraPenalty
    }
}

object EmptyLatticeLexiconBackend : LatticeLexiconBackend

/**
 * Full-coverage Syllable Lattice DAG + Top-K Beam Search sentence decoder.
 * Runs in pure JVM `:core-engine` via [LatticeLexiconBackend] and [PinyinCollocationLm].
 */
object PinyinLatticeDecoder {

    const val LATTICE_BEAM_WIDTH = 35
    private const val LATTICE_MAX_SPAN_CANDS = 8
    const val LATTICE_MAX_SENTENCE_RESULTS = 8
    private const val SYLLABLE_CARVE_PENALTY = -4.2
    private const val CLEAN_FULL_CARVE_PENALTY = -7.5
    private const val CARVED_MID_O_PENALTY = -4.5
    private const val UNCOLLOCATED_FUZZY_SINGLE_CHAR_PENALTY = -0.85
    private const val FLAG_FUZZY_SINGLE = 1
    private const val FLAG_FUZZY_EDGE = 2
    private const val CARVE_COUNT_SHIFT = 2

    @Volatile
    var defaultBackend: LatticeLexiconBackend =
        ServiceLoader.load(LatticeLexiconBackend::class.java).firstOrNull() ?: EmptyLatticeLexiconBackend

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
        val hasBigram: Boolean,
        val backendIdentity: Int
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
    var lastReusedPrefixPositionsForTest: Int = 0

    fun invalidatePrefixCache() {
        PinyinLexiconEpoch.bump()
        clearPrefixCache()
    }

    fun clearPrefixCache() {
        synchronized(prefixCacheLock) {
            cachedPrefix = null
            lastReusedPrefixPositionsForTest = 0
        }
    }

    fun pruneLatticeSentences(
        results: List<Pair<String, Double>>,
        isMutatedOrInvalid: Boolean
    ): List<Pair<String, Double>> {
        if (results.size <= 1) return results
        val bestScore = results[0].second
        val maxGap = if (isMutatedOrInvalid) 3.4 else 11.0
        val out = ArrayList<Pair<String, Double>>(results.size)
        out.add(results[0])
        for (i in 1 until results.size) {
            val item = results[i]
            if (bestScore - item.second <= maxGap) {
                out.add(item)
            }
        }
        return out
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
        if (s > 0 && !hardBoundaries[s]) {
            val maxLeft = minOf(5, s)
            for (lLen in 1..maxLeft) {
                val ls = s - lLen
                if (lLen > 1 && hardBoundaries[ls + 1]) break
                if (PinyinSegmenter.isValidSyllable(clean, ls, s) &&
                    PinyinSegmenter.isValidSyllable(clean, ls, e)
                ) {
                    return true
                }
            }
        }
        if (e < n && !hardBoundaries[e]) {
            val maxRight = minOf(5, n - e)
            for (rLen in 1..maxRight) {
                val re = e + rLen
                if (rLen > 1 && hardBoundaries[re - 1]) break
                if (PinyinSegmenter.isValidSyllable(clean, e, re) &&
                    PinyinSegmenter.isValidSyllable(clean, s, re)
                ) {
                    return true
                }
            }
        }
        return false
    }

    data class LatticeSentence(
        val text: String,
        val score: Double,
        val isUncollocatedGlue: Boolean
    )

    fun composeLatticeSentencesDetailed(
        rawInput: String,
        options: DecoderOptions,
        now: Long = System.currentTimeMillis(),
        beamWidth: Int = LATTICE_BEAM_WIDTH,
        maxResults: Int = LATTICE_MAX_SENTENCE_RESULTS,
        allowPhraseCalibration: Boolean = options.allowPhraseCalibration,
        contextWord: String = "",
        customPersonNameSet: Set<String> = emptySet(),
        secondaryContextWord: String = "",
        backend: LatticeLexiconBackend = defaultBackend
    ): List<LatticeSentence> {
        val lattice = PinyinSegmenter.buildSyllableLattice(rawInput)
        val n = lattice.length
        if (n == 0) return emptyList()

        val hasApostrophe = rawInput.contains('\'')
        val hasLm = PinyinCollocationLm.isLoaded()
        val hasBigram = backend.isBigramLoaded()
        val primarySeg = PinyinSegmenter.segment(lattice.cleanInput)
        val primaryInvalidCount = PinyinSegmenter.countInvalidFragments(primarySeg)
        val isCleanFull = !hasApostrophe && primaryInvalidCount == 0
        val isCleanLongFull = n >= 16 && isCleanFull
        val hasIncompleteTrailingPrefix = PinyinDisplayFormatter.isTrailingIncompletePrefix(primarySeg)
        val nonFuzzyOptions = if (isCleanFull) options.withoutFuzzy() else options

        val cacheKey = PrefixCacheKey(
            version = PinyinLexiconEpoch.current(),
            allowPhraseCalibration = allowPhraseCalibration,
            hasApostrophe = hasApostrophe,
            fuzzyRetroflex = options.fuzzyRetroflex,
            fuzzyNasal = options.fuzzyNasal,
            fuzzyInitialNLFR = options.fuzzyInitialNLFR,
            fuzzyDisabledPairs = options.fuzzyDisabledPairs,
            hidePersonNameCandidates = options.hidePersonNameCandidates,
            customPersonNameSet = customPersonNameSet,
            hasLm = hasLm,
            hasBigram = hasBigram,
            backendIdentity = System.identityHashCode(backend)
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

        val hidePersonNames = options.hidePersonNameCandidates
        fun isFilteredName(word: String, weight: Int): Boolean =
            hidePersonNames &&
                word !in customPersonNameSet &&
                ChinesePersonNameFilter.isLikelyPersonName(word, weight)

        val wordEdgesFrom = Array<List<SpanWordCand>>(n) { emptyList() }
        val endBucketPool = Array(n + 1) { LatticeEndBucket() }
        val activeEnds = IntArray(n + 1)
        var activeEndCount = 0
        val endActiveStamp = IntArray(n + 1)
        var curStamp = 0

        val dfsAcc = ArrayList<PinyinSegmenter.LatticeEdge>(4)
        val spanSyllablesBuf = ArrayList<String>(4)
        val carvedInitialAt = BooleanArray(n) { pos ->
            val edges = lattice.edgesFrom[pos]
            var carved = false
            for (ei in edges.indices) {
                val e = edges[ei]
                if (e.isInitialAbbr && e.end == pos + 1 && isCarvingValidSyllable(lattice.cleanInput, e, lattice.hardBoundaries)) {
                    carved = true
                    break
                }
            }
            carved
        }

        val maxPathEndFrom = IntArray(n)
        var reusedPositions = 0
        val topWordsBuf = arrayOfNulls<String>(LATTICE_MAX_SPAN_CANDS)
        val topScoresBuf = DoubleArray(LATTICE_MAX_SPAN_CANDS)

        for (i in 0 until n) {
            if (canReusePrefix && i < safePrefixEnd && prevSnapshot!!.maxPathEndFrom[i] < safePrefixEnd) {
                wordEdgesFrom[i] = prevSnapshot.wordEdgesFrom[i]
                maxPathEndFrom[i] = prevSnapshot.maxPathEndFrom[i]
                reusedPositions++
                continue
            }

            curStamp++
            activeEndCount = 0
            var maxPathEnd = i

            fun recordSpanWord(
                end: Int,
                word: String,
                score: Double,
                isFuzzySingle: Boolean = false,
                isFuzzyEdge: Boolean = false,
                carveCount: Int = 0
            ) {
                val bucket = endBucketPool[end]
                if (endActiveStamp[end] != curStamp) {
                    endActiveStamp[end] = curStamp
                    bucket.clear()
                    activeEnds[activeEndCount++] = end
                }
                val prev = bucket.scores[word]
                if (prev == null || score > prev) {
                    bucket.scores[word] = score
                    val flags = (if (isFuzzySingle) FLAG_FUZZY_SINGLE else 0) or
                        (if (isFuzzyEdge) FLAG_FUZZY_EDGE else 0) or
                        (carveCount shl CARVE_COUNT_SHIFT)
                    if (flags != 0) {
                        bucket.flags[word] = flags
                    } else if (bucket.flags.isNotEmpty()) {
                        bucket.flags.remove(word)
                    }
                }
            }

            fun processSpanPath(path: ArrayList<PinyinSegmenter.LatticeEdge>) {
                val len = path.size
                val end = path[len - 1].end
                if (end > maxPathEnd) maxPathEnd = end
                var allFull = true
                var hasInit = false
                var hasPrefix = false
                spanSyllablesBuf.clear()
                for (pi in 0 until len) {
                    val pe = path[pi]
                    spanSyllablesBuf.add(pe.text)
                    if (!pe.isFullSyllable) allFull = false
                    if (pe.isInitialAbbr) hasInit = true
                    if (pe.isPrefix) hasPrefix = true
                }
                var crossesInteriorHardBoundary = false
                for (pos in i + 1 until end) {
                    if (lattice.hardBoundaries[pos]) {
                        crossesInteriorHardBoundary = true
                        break
                    }
                }

                if (allFull) {
                    val combos = PinyinFuzzyCorrector.expandChunkCodes(
                        spanSyllablesBuf,
                        options,
                        maxCombos = if (len <= 2) 8 else 10
                    )
                    val isCarvedMidO = len == 1 &&
                        spanSyllablesBuf[0] == "o" &&
                        i > 0 &&
                        !lattice.hardBoundaries[i] &&
                        lattice.cleanInput[i - 1] !in "aeiou" &&
                        !PinyinSegmenter.isValidSyllable(lattice.cleanInput, i - 1, i + 1)
                    val carvedOPenalty = if (isCarvedMidO) CARVED_MID_O_PENALTY else 0.0

                    for (ci in combos.indices) {
                        val (code, fuzzyPenalty) = combos[ci]
                        val isFuzzyEdge = fuzzyPenalty < 0.0
                        val latticeFuzzyPenalty = when {
                            !isFuzzyEdge -> 0.0
                            len == 1 -> fuzzyPenalty * 2.95
                            else -> fuzzyPenalty * 1.80
                        }
                        val isFuzzySingle = (len == 1 && isFuzzyEdge)
                        val minUserLen = if (crossesInteriorHardBoundary) len else 0
                        backend.forEachUserWord(code, now, latticeFuzzyPenalty + carvedOPenalty, minUserLen) { uwWord, uwScore ->
                            recordSpanWord(
                                end,
                                uwWord,
                                uwScore,
                                isFuzzySingle = isFuzzySingle,
                                isFuzzyEdge = isFuzzyEdge
                            )
                        }
                        backend.forEachExtWord(code, limit = 6) { extWord, extWeight ->
                            if (extWord.length == len && extWord.length >= 3 && !isFilteredName(extWord, extWeight)) {
                                val normWt = backend.normalizedExtWeight(extWord, extWeight)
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
                                    backend.dictChunkScore(normWt, latticeFuzzyPenalty + tier3Discount + coherence, exactMultiSyllableBonus = exactPhrase),
                                    isFuzzyEdge = isFuzzyEdge
                                )
                            }
                        }
                        val dictLimit = when {
                            fuzzyPenalty < 0.0 -> 3
                            len == 1 -> 10
                            else -> 6
                        }
                        val canSplitSingleSyl = len == 2 && !hasApostrophe && PinyinSegmenter.isValidSyllable(code)
                        var accepted = 0
                        backend.forEachFullWord(code, len) { dwWord, dwWeight ->
                            if (isFilteredName(dwWord, dwWeight)) return@forEachFullWord true
                            val splitSyllablePenalty = if (canSplitSingleSyl) {
                                when {
                                    dwWeight < 15_000 -> -2.4
                                    n > code.length -> -1.35
                                    else -> 0.0
                                }
                            } else 0.0
                            val coherence = if (hasLm && fuzzyPenalty == 0.0 && len in 3..4) {
                                PinyinCollocationLm.wordCoherenceBonus(dwWord)
                            } else 0.0
                            recordSpanWord(
                                end,
                                dwWord,
                                backend.dictChunkScore(
                                    dwWeight,
                                    latticeFuzzyPenalty + splitSyllablePenalty + coherence + carvedOPenalty,
                                    exactMultiSyllableBonus = len >= 2
                                ),
                                isFuzzySingle = isFuzzySingle,
                                isFuzzyEdge = isFuzzyEdge
                            )
                            accepted++
                            accepted < dictLimit
                        }
                    }
                    if (len in 2..4) {
                        var hasO = false
                        for (si in 0 until len) {
                            if (spanSyllablesBuf[si] == "o") {
                                hasO = true
                                break
                            }
                        }
                        if (hasO) {
                            val ouSpanCode = buildString(16) {
                                for (si in 0 until len) {
                                    val s = spanSyllablesBuf[si]
                                    append(if (s == "o") "ou" else s)
                                }
                            }
                            var ouAccepted = 0
                            backend.forEachFullWord(ouSpanCode, len) { dwWord, dwWeight ->
                                if (isFilteredName(dwWord, dwWeight)) return@forEachFullWord true
                                recordSpanWord(
                                    end,
                                    dwWord,
                                    backend.dictChunkScore(dwWeight, -0.85, exactMultiSyllableBonus = true)
                                )
                                ouAccepted++
                                ouAccepted < 4
                            }
                        }
                    }
                } else if (len in 2..4 && !hasPrefix && hasInit) {
                    var carveCount = 0
                    var initCount = 0
                    var allAbbr = true
                    for (pi in 0 until len) {
                        val e = path[pi]
                        if (e.isInitialAbbr) {
                            initCount++
                            if ((e.end == e.start + 1 && carvedInitialAt[e.start]) ||
                                (e.end > e.start + 1 && isCarvingValidSyllable(lattice.cleanInput, e, lattice.hardBoundaries))
                            ) {
                                carveCount++
                            }
                        } else {
                            allAbbr = false
                        }
                    }
                    if (isCleanFull && carveCount >= 2) return
                    val forbidFuzzyOnCarved = isCleanFull && carveCount >= 1
                    val effectiveOptions = if (forbidFuzzyOnCarved) nonFuzzyOptions else options
                    val carveUnitPenalty = if (isCleanFull) CLEAN_FULL_CARVE_PENALTY else SYLLABLE_CARVE_PENALTY
                    val carvePenalty = carveCount * carveUnitPenalty
                    val exactInitFloor = -0.85 * initCount - 0.01
                    val allAbbrExtra = if (allAbbr) -0.9 else -0.35
                    var taken = 0
                    val fuzzyAbbrs = PinyinDisplayFormatter.expandFuzzyAbbrs(spanSyllablesBuf, effectiveOptions)
                    for (ai in fuzzyAbbrs.indices) {
                        backend.forEachAbbrWord(fuzzyAbbrs[ai]) { dwWord, dwWeight, dwPyField ->
                            val mixPenalty = PinyinDisplayFormatter.matchMixedSyllables(dwPyField, spanSyllablesBuf, effectiveOptions)
                            if (mixPenalty != null) {
                                recordSpanWord(
                                    end,
                                    dwWord,
                                    backend.dictChunkScore(dwWeight, mixPenalty + allAbbrExtra + carvePenalty),
                                    isFuzzyEdge = !forbidFuzzyOnCarved && mixPenalty < exactInitFloor,
                                    carveCount = carveCount
                                )
                                taken++
                            }
                            taken < 14
                        }
                        if (taken >= 14) break
                    }
                } else if (len == 1 && path[0].isInitialAbbr && path[0].text.length == 1) {
                    val e0 = path[0]
                    val isCarved = carvedInitialAt[e0.start]
                    val carveCount = if (isCarved) 1 else 0
                    val carvePenalty = if (isCarved) {
                        if (isCleanFull) CLEAN_FULL_CARVE_PENALTY else SYLLABLE_CARVE_PENALTY
                    } else 0.0
                    val initPenalty = (if (end == n) -1.65 else -2.75) + carvePenalty
                    backend.forEachInitialSingleChar(e0.text[0], limit = 6) { dwWord, dwWeight ->
                        recordSpanWord(
                            end,
                            dwWord,
                            backend.dictChunkScore(dwWeight, initPenalty),
                            carveCount = carveCount
                        )
                    }
                } else if (len == 1 && path[0].isPrefix && end == n) {
                    var prefTaken = 0
                    backend.forEachPrefixWord(path[0].text, limit = 24) { dwWord, dwWeight, syllableCount ->
                        if (syllableCount == 1 && !isFilteredName(dwWord, dwWeight)) {
                            recordSpanWord(end, dwWord, backend.dictChunkScore(dwWeight, -2.1))
                            prefTaken++
                        }
                        prefTaken < 3
                    }
                }
            }

            var fullPathCount = 0
            fun traverseFullPaths(pos: Int, depth: Int) {
                if (fullPathCount >= 48) return
                if (depth > 0) {
                    fullPathCount++
                    processSpanPath(dfsAcc)
                    if (fullPathCount >= 48) return
                }
                if (depth >= 4 || pos >= n) return
                val outgoing = lattice.edgesFrom[pos]
                for (idx in outgoing.lastIndex downTo 0) {
                    val edge = outgoing[idx]
                    if (!edge.isFullSyllable) continue
                    dfsAcc.add(edge)
                    traverseFullPaths(edge.end, depth + 1)
                    dfsAcc.removeAt(dfsAcc.lastIndex)
                    if (fullPathCount >= 48) return
                }
            }

            var mixedPathCount = 0
            fun traverseMixedPaths(pos: Int, depth: Int, abbrUsed: Int, hasNonFull: Boolean) {
                if (mixedPathCount >= 24) return
                if (depth > 0 && hasNonFull) {
                    mixedPathCount++
                    processSpanPath(dfsAcc)
                    if (mixedPathCount >= 24) return
                }
                if (depth >= 4 || pos >= n) return
                val outgoing = lattice.edgesFrom[pos]
                for (idx in outgoing.lastIndex downTo 0) {
                    val edge = outgoing[idx]
                    val nextAbbr = abbrUsed + if (edge.isInitialAbbr || edge.isPrefix) 1 else 0
                    if (edge.isPrefix && edge.end != n) continue
                    if (depth > 0 && edge.isInitialAbbr && nextAbbr > 4) continue
                    val nextHasNonFull = hasNonFull || !edge.isFullSyllable
                    dfsAcc.add(edge)
                    traverseMixedPaths(edge.end, depth + 1, nextAbbr, nextHasNonFull)
                    dfsAcc.removeAt(dfsAcc.lastIndex)
                    if (mixedPathCount >= 24) return
                }
            }

            dfsAcc.clear()
            traverseFullPaths(i, 0)
            if (!isCleanLongFull || i >= n - 3) {
                dfsAcc.clear()
                traverseMixedPaths(i, 0, 0, hasNonFull = false)
            }
            maxPathEndFrom[i] = maxPathEnd

            if (activeEndCount > 0) {
                val cands = ArrayList<SpanWordCand>(activeEndCount * 4)
                for (ei in 0 until activeEndCount) {
                    val end = activeEnds[ei]
                    val bucket = endBucketPool[end]
                    val scoresMap = bucket.scores
                    var topCount = 0
                    for ((w, sc) in scoresMap) {
                        if (topCount < LATTICE_MAX_SPAN_CANDS) {
                            var ins = topCount
                            while (ins > 0 && topScoresBuf[ins - 1] < sc) {
                                topWordsBuf[ins] = topWordsBuf[ins - 1]
                                topScoresBuf[ins] = topScoresBuf[ins - 1]
                                ins--
                            }
                            topWordsBuf[ins] = w
                            topScoresBuf[ins] = sc
                            topCount++
                        } else if (sc > topScoresBuf[LATTICE_MAX_SPAN_CANDS - 1]) {
                            var ins = LATTICE_MAX_SPAN_CANDS - 1
                            while (ins > 0 && topScoresBuf[ins - 1] < sc) {
                                topWordsBuf[ins] = topWordsBuf[ins - 1]
                                topScoresBuf[ins] = topScoresBuf[ins - 1]
                                ins--
                            }
                            topWordsBuf[ins] = w
                            topScoresBuf[ins] = sc
                        }
                    }
                    val flagsMap = bucket.flags
                    for (k in 0 until topCount) {
                        val w = topWordsBuf[k]!!
                        val flags = if (flagsMap.isEmpty()) 0 else (flagsMap[w] ?: 0)
                        cands.add(
                            SpanWordCand(
                                end = end,
                                word = w,
                                score = topScoresBuf[k],
                                wordId = backend.resolveWordId(w),
                                lastCharId = backend.resolveLastCharId(w),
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

        val beams = Array<ArrayList<LatticeBeamState>?>(n + 1) { null }
        val rootBeam = ArrayList<LatticeBeamState>(1)
        rootBeam.add(
            LatticeBeamState(
                prev = null,
                word = "",
                textLen = 0,
                textHash = 0L,
                lastWordId = backend.resolveWordId(contextWord),
                lastCharId = backend.resolveLastCharId(contextWord),
                score = 0.0
            )
        )
        beams[0] = rootBeam
        val prunedBuf = ArrayList<LatticeBeamState>(beamWidth.coerceAtLeast(1))
        val tailCache = if (hasLm) DoubleArray(beamWidth.coerceAtLeast(1)) else DoubleArray(0)
        val uniqueTailKeys = if (hasLm) LongArray(beamWidth.coerceAtLeast(1)) else LongArray(0)
        val uniqueTails = if (hasLm) ArrayList<String>(beamWidth) else ArrayList(0)
        val tailIdxArr = if (hasLm) IntArray(beamWidth.coerceAtLeast(1)) else IntArray(0)

        for (pos in 0 until n) {
            val currentBeam = beams[pos] ?: continue
            if (currentBeam.isEmpty()) continue
            val edges = wordEdgesFrom[pos]
            if (edges.isEmpty()) continue

            if (pos == 0) {
                val ctxText = if (contextWord.length > 3) contextWord.substring(contextWord.length - 3) else contextWord
                for (ei in edges.indices) {
                    val edge = edges[ei]
                    if (isCleanFull && (edge.carveCount >= 2 || (edge.carveCount >= 1 && edge.isFuzzyEdge))) {
                        continue
                    }
                    val bgBonus = if (contextWord.isNotEmpty()) {
                        backend.contextualBigramBonus(contextWord, secondaryContextWord, edge.word)
                    } else 0.0
                    val lmBonus = if (hasLm) {
                        PinyinCollocationLm.transitionBonus(ctxText, edge.word, isSentenceEnd = (!hasIncompleteTrailingPrefix && edge.end == n))
                    } else 0.0
                    val totalLmBonus = if (lmBonus > 0.0) {
                        maxOf(bgBonus, lmBonus) + 0.20 * minOf(bgBonus, lmBonus)
                    } else {
                        bgBonus
                    }
                    val nextList = beams[edge.end] ?: ArrayList<LatticeBeamState>(beamWidth * 2).also { beams[edge.end] = it }
                    nextList.add(
                        LatticeBeamState(
                            prev = null,
                            word = edge.word,
                            textLen = edge.word.length,
                            textHash = LatticeBeamState.appendTextHash(0L, edge.word),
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
                        nextList.sortWith(LatticeBeamState.scoreDescComparator)
                        nextList.subList(beamWidth * 2, nextList.size).clear()
                    }
                }
                continue
            }

            prunedBuf.clear()
            if (currentBeam.size > 1) {
                currentBeam.sortWith(LatticeBeamState.scoreDescComparator)
                for (si in currentBeam.indices) {
                    val st = currentBeam[si]
                    var dup = false
                    for (ui in prunedBuf.indices) {
                        if (LatticeBeamState.sameText(prunedBuf[ui], st)) {
                            dup = true
                            break
                        }
                    }
                    if (!dup) {
                        prunedBuf.add(st)
                        if (prunedBuf.size >= beamWidth) break
                    }
                }
            } else {
                prunedBuf.add(currentBeam[0])
            }

            var uCount = 0
            if (hasLm) {
                uniqueTails.clear()
                for (sIdx in prunedBuf.indices) {
                    val st = prunedBuf[sIdx]
                    val tKey = LatticeBeamState.extractTail3Key(st)
                    var foundIdx = -1
                    for (uIdx in 0 until uCount) {
                        if (uniqueTailKeys[uIdx] == tKey) {
                            foundIdx = uIdx
                            break
                        }
                    }
                    if (foundIdx < 0) {
                        foundIdx = uCount++
                        uniqueTailKeys[foundIdx] = tKey
                        uniqueTails.add(LatticeBeamState.tail3StringFromKey(tKey, st))
                    }
                    tailIdxArr[sIdx] = foundIdx
                }
            }

            for (ei in edges.indices) {
                val edge = edges[ei]
                val isEnd = !hasIncompleteTrailingPrefix && (edge.end == n)
                val nextList = beams[edge.end] ?: ArrayList<LatticeBeamState>(beamWidth * 2).also { beams[edge.end] = it }
                if (hasLm) {
                    for (uIdx in 0 until uCount) {
                        tailCache[uIdx] = -1.0
                    }
                }
                val edgeWord = edge.word
                val edgeLen = edgeWord.length
                for (sIdx in prunedBuf.indices) {
                    val state = prunedBuf[sIdx]
                    val nextCarveCount = state.carveCount + edge.carveCount
                    val nextHasFuzzy = state.hasFuzzyEdge || edge.isFuzzyEdge
                    if (isCleanFull && (nextCarveCount >= 2 || (nextCarveCount >= 1 && nextHasFuzzy))) {
                        continue
                    }
                    val bgBonus = backend.bigramBonusFast(
                        state.word, state.lastWordId, state.lastCharId, edgeWord, edge.wordId
                    )
                    val lmBonus = if (hasLm) {
                        val tIdx = tailIdxArr[sIdx]
                        var cached = tailCache[tIdx]
                        if (cached < 0.0) {
                            cached = PinyinCollocationLm.transitionBonus(uniqueTails[tIdx], edgeWord, isEnd)
                            tailCache[tIdx] = cached
                        }
                        cached
                    } else 0.0
                    val totalLmBonus = if (lmBonus > 0.0) {
                        maxOf(bgBonus, lmBonus) + 0.20 * minOf(bgBonus, lmBonus)
                    } else {
                        bgBonus
                    }
                    val uncollocatedFuzzyPenalty = if ((hasLm || hasBigram) && totalLmBonus <= 0.0) {
                        var pen = 0.0
                        if (edge.isFuzzySingleChar) pen += UNCOLLOCATED_FUZZY_SINGLE_CHAR_PENALTY
                        if (state.pendingUncollocatedFuzzySingle) pen += UNCOLLOCATED_FUZZY_SINGLE_CHAR_PENALTY
                        pen
                    } else {
                        0.0
                    }
                    nextList.add(
                        LatticeBeamState(
                            prev = state,
                            word = edgeWord,
                            textLen = state.textLen + edgeLen,
                            textHash = LatticeBeamState.appendTextHash(state.textHash, edgeWord),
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
                        nextList.sortWith(LatticeBeamState.scoreDescComparator)
                        nextList.subList(beamWidth * 2, nextList.size).clear()
                    }
                }
            }
        }

        val finalBeam = beams[n] ?: return emptyList()
        if (finalBeam.isEmpty()) return emptyList()
        finalBeam.sortWith(LatticeBeamState.scoreDescComparator)
        val rawResults = ArrayList<LatticeSentence>(maxResults)
        val chosenStates = ArrayList<LatticeBeamState>(maxResults)
        for (si in finalBeam.indices) {
            val st = finalBeam[si]
            if (st.textLen == 0) continue
            var dup = false
            for (ci in chosenStates.indices) {
                if (LatticeBeamState.sameText(chosenStates[ci], st)) {
                    dup = true
                    break
                }
            }
            if (!dup) {
                chosenStates.add(st)
                val isGlue = (hasLm || hasBigram) && st.wordCount >= 2 && st.collocatedTransitions == 0
                rawResults.add(LatticeSentence(st.buildText(), st.score, isGlue))
                if (rawResults.size >= maxResults) break
            }
        }
        val isNoisyInvalidInput = primaryInvalidCount > 0 &&
            !hasIncompleteTrailingPrefix &&
            !PinyinSegmenter.isValidMixedSegmentation(primarySeg)
        val kept = pruneLatticeSentences(
            results = rawResults.map { it.text to it.score },
            isMutatedOrInvalid = !allowPhraseCalibration || isNoisyInvalidInput
        )
        if (kept.size == rawResults.size) return rawResults
        val keptTexts = kept.mapTo(HashSet(kept.size)) { it.first }
        return rawResults.filter { it.text in keptTexts }
    }
}
