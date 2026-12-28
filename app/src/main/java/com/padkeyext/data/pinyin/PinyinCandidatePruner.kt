package com.padkeyext.data.pinyin

import com.padkeyext.data.db.UserWordEntity
import com.padkeyext.data.prefs.PadKeySettings

/**
 * Candidate scoring, score-gap pruning, raw-input prefix escape hatch, extension-abbr hygiene,
 * and demoted person-name tail handling extracted from [PinyinEngine] to keep recall modular.
 */
internal object PinyinCandidatePruner {

    internal data class ScoredFullCandidate(
        val candidate: ImeCandidate,
        val score: Double,
        val isComposedOrMutated: Boolean,
        val isUncollocatedGlue: Boolean = false
    )

    private val GRASSROOTS_ADMIN_SUFFIXES = arrayOf(
        "居委会", "村委会", "街道", "社区"
    )
    private val GRASSROOTS_ADMIN_SINGLE_SUFFIXES = charArrayOf('村', '镇', '乡')

    /**
     * Skips grassroots administrative divisions (e.g. `泽当街道`, `站东街道`) in pure-initial
     * extension-dict abbreviations (`zdjd`), while leaving full-pinyin lookup (`zedangjiedao`) intact.
     */
    fun isGrassrootsAdminPlace(word: String): Boolean {
        if (word.length < 3) return false
        for (suffix in GRASSROOTS_ADMIN_SUFFIXES) {
            if (word.endsWith(suffix)) return true
        }
        if (word.length >= 3 && word.last() in GRASSROOTS_ADMIN_SINGLE_SUFFIXES) {
            return true
        }
        return false
    }

    /**
     * Prunes low-coherence Lattice sentences whose score trails the top Lattice sentence by more
     * than [maxGap] nats, preventing noisy Cartesian permutations from flooding the candidate bar.
     */
    fun pruneLatticeSentences(
        results: List<Pair<String, Double>>,
        isMutatedOrInvalid: Boolean
    ): List<Pair<String, Double>> {
        if (results.size <= 1) return results
        val bestScore = results[0].second
        // Tighten pruning on mutated/invalid inputs (stops carved garbage); keep clean full sentences
        // wide enough so homophone variants (e.g. 他/她/它, 的/地) are never dropped from Top-K.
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

    /**
     * Emits ranked full-length candidates before Step-4 prefix partials while reserving prompt slots
     * for partial prefix words on multi-syllable input. Overflow composed sentences are returned so
     * they can still be appended after the leading prefix candidates.
     */
    fun emitPrePrefixFullCandidates(
        scoredFull: MutableList<ScoredFullCandidate>,
        primarySyllables: List<String>,
        rawInvalid: Int,
        addUnique: (ImeCandidate) -> Boolean
    ): Pair<Int, List<ImeCandidate>> {
        scoredFull.sortByDescending { it.score }
        val isMultiSyllable = primarySyllables.size >= 2
        val fullLengthCap = if (isMultiSyllable) 100 else 160
        val hasDirectMatch = scoredFull.any { !it.isComposedOrMutated }
        val composedPrePrefixCap = when {
            !isMultiSyllable -> fullLengthCap
            rawInvalid > 0 -> 3
            hasDirectMatch -> 4
            else -> 5
        }
        val bestScore = scoredFull.firstOrNull()?.score ?: 0.0
        val composedGapDrop = if (rawInvalid > 0) 3.8 else 11.0

        var fullLengthAdded = 0
        var composedAdded = 0
        var uncollocatedGlueAdded = 0
        val uncollocatedGlueCap = when {
            hasDirectMatch -> 1
            rawInvalid > 0 -> 3
            else -> 4
        }
        val overflow = ArrayList<ImeCandidate>(12)
        for (item in scoredFull) {
            if (fullLengthAdded >= fullLengthCap) break
            if (item.isComposedOrMutated && isMultiSyllable) {
                val glueCapHit = item.isUncollocatedGlue && uncollocatedGlueAdded >= uncollocatedGlueCap
                if (glueCapHit || composedAdded >= composedPrePrefixCap || bestScore - item.score > composedGapDrop) {
                    if (overflow.size < 12 && (rawInvalid == 0 || bestScore - item.score <= 6.8)) {
                        overflow.add(item.candidate)
                    }
                    continue
                }
                if (addUnique(item.candidate)) {
                    fullLengthAdded++
                    composedAdded++
                    if (item.isUncollocatedGlue) uncollocatedGlueAdded++
                }
            } else {
                if (addUnique(item.candidate)) {
                    fullLengthAdded++
                }
            }
        }
        return fullLengthAdded to overflow
    }

    /**
     * Emits Step-4 leading syllable prefix chunks.
     *
     * Key guarantees:
     * 1. When typo correction rewrote the input (`primaryVariant != clean`), the user's RAW input
     *    segmentation (`rawSeg`) is ALWAYS offered as a prefix escape hatch (including raw first-letter
     *    single-char fallback when the leading fragment is invalid like `so` in `soliyo`).
     * 2. Exact lead codes also query [ExtensionDictManager.lookup] (up to 4) so enabled domain/celebrity
     *    packs participate in partial selection (e.g. `关羽` inside `guanyuzhige`).
     * 3. Fuzzy prefix variants (`subCode != exactLeadCode`) are capped to 4 so fuzzy neighbors do not
     *    crowd out exact prefix words and single characters.
     */
    fun appendStep4PrefixChunks(
        rawInput: String,
        clean: String,
        rawHasApostrophe: Boolean,
        rawSeg: List<String>,
        primaryVariant: String,
        primarySyllables: List<String>,
        settings: PadKeySettings,
        userWordsByCode: Map<String, List<UserWordEntity>>,
        isFilteredPersonName: (String, Int) -> Boolean,
        recordDemotedName: (ImeCandidate) -> Unit,
        flushDemotedBeforeSingleChars: () -> Unit,
        addUnique: (ImeCandidate) -> Boolean,
        out: List<ImeCandidate>
    ) {
        fun emitPrefixesForSegmentation(
            syllables: List<String>,
            sourceRaw: String,
            isRawFallback: Boolean,
            minTake: Int,
            maxTake: Int
        ) {
            if (syllables.size < 2) return
            val hi = minOf(maxTake, syllables.size - 1)
            val lo = maxOf(1, minTake)
            if (hi < lo) return
            for (takeCount in hi downTo lo) {
                val subRawLen = PinyinDisplayFormatter.lengthForFirstSyllables(sourceRaw, syllables, takeCount)
                val leadSyllables = syllables.take(takeCount)
                val exactLeadCode = leadSyllables.joinToString("")
                val leadCombos = if (isRawFallback) {
                    listOf(exactLeadCode to 0.0)
                } else {
                    PinyinFuzzyCorrector.expandChunkCodes(leadSyllables, settings, maxCombos = 8)
                }
                for ((subCode, _) in leadCombos) {
                    val isExactLead = subCode == exactLeadCode
                    userWordsByCode[subCode]?.take(3)?.forEach { uw ->
                        addUnique(
                            ImeCandidate(
                                text = uw.word,
                                consumedLength = subRawLen,
                                isFromUserDict = true
                            )
                        )
                    }
                    val isMutatedLeadRewrite = !isRawFallback &&
                        primaryVariant != clean &&
                        !PinyinSegmenter.isValidSyllable(rawSeg.firstOrNull().orEmpty())
                    val leadLimit = when {
                        takeCount == 1 && isRawFallback -> 16
                        takeCount == 1 && isExactLead -> 60
                        isMutatedLeadRewrite && isExactLead -> 4
                        isMutatedLeadRewrite -> 2
                        isExactLead -> 10
                        else -> 4
                    }
                    PinyinDictIndex.lookupFull(subCode).take(leadLimit).forEach { dw ->
                        val cand = ImeCandidate(text = dw.word, consumedLength = subRawLen)
                        if (!isFilteredPersonName(dw.word, dw.weight)) {
                            addUnique(cand)
                        } else if (isExactLead) {
                            recordDemotedName(cand)
                        }
                    }
                    if (isExactLead && takeCount >= 2) {
                        ExtensionDictManager.lookup(subCode).take(4).forEach { (extWord, extWeight) ->
                            val cand = ImeCandidate(text = extWord, consumedLength = subRawLen)
                            if (!isFilteredPersonName(extWord, extWeight)) {
                                addUnique(cand)
                            } else {
                                recordDemotedName(cand)
                            }
                        }
                    }
                }
                if (takeCount == 1 && leadSyllables[0] == "o") {
                    PinyinDictIndex.lookupFull("ou").take(24).forEach { dw ->
                        if (dw.word.length == 1) {
                            addUnique(ImeCandidate(text = dw.word, consumedLength = subRawLen))
                        }
                    }
                }
                val isLeadAbbr = takeCount >= 2 &&
                    leadSyllables.all { it.length == 1 } &&
                    leadSyllables.any { !PinyinSegmenter.isValidSyllable(it) && PinyinSegmenter.isValidInitial(it) }
                if (isLeadAbbr) {
                    val leadAbbr = leadSyllables.joinToString("") { it[0].toString() }
                    PinyinDictIndex.lookupAbbr(leadAbbr).take(10).forEach { dw ->
                        if (!isFilteredPersonName(dw.word, dw.weight)) {
                            addUnique(ImeCandidate(text = dw.word, consumedLength = subRawLen))
                        }
                    }
                }
                if (takeCount == 1 &&
                    !PinyinSegmenter.isValidSyllable(leadSyllables[0]) &&
                    PinyinSegmenter.isValidInitial(leadSyllables[0])
                ) {
                    val initialChars = if (leadSyllables[0].length == 1) {
                        PinyinDictIndex.lookupInitialSingleCharsRich(leadSyllables[0][0], limit = 24)
                    } else {
                        PinyinDictIndex.lookupPrefix(leadSyllables[0], limit = 40)
                            .filter { it.word.length == 1 }
                            .take(20)
                    }
                    initialChars.forEach { dw ->
                        addUnique(ImeCandidate(text = dw.word, consumedLength = subRawLen))
                    }
                }
            }
        }

        // 1. Multi-syllable prefix words (takeCount >= 2) first: raw-input prefixes (if rewritten),
        // then primary segmentation prefixes, so 2-4 char words (e.g. `叮咚`, `哈希`) always precede single chars.
        if (primaryVariant != clean) {
            emitPrefixesForSegmentation(rawSeg, rawInput, isRawFallback = true, minTake = 2, maxTake = 4)
        }
        emitPrefixesForSegmentation(primarySyllables, rawInput, isRawFallback = false, minTake = 2, maxTake = 4)

        // Place demoted person names alongside multi-char words (strictly behind top-3, NEVER buried behind 150 single chars!)
        flushDemotedBeforeSingleChars()

        // 2. Single-syllable / raw leading-consonant escape hatch (takeCount == 1).
        if (primaryVariant != clean) {
            val firstRawPart = rawSeg.firstOrNull().orEmpty()
            if (firstRawPart.length >= 2 &&
                !PinyinSegmenter.isValidSyllable(firstRawPart) &&
                PinyinSegmenter.isValidInitial(firstRawPart[0].toString())
            ) {
                PinyinDictIndex.lookupPrefix(firstRawPart, limit = 24)
                    .asSequence()
                    .filter { it.word.length == 1 }
                    .take(8)
                    .forEach { dw ->
                        addUnique(ImeCandidate(text = dw.word, consumedLength = firstRawPart.length.coerceAtMost(rawInput.length)))
                    }
                PinyinDictIndex.lookupInitialSingleCharsRich(firstRawPart[0], limit = 16).forEach { dw ->
                    addUnique(ImeCandidate(text = dw.word, consumedLength = 1))
                }
            } else {
                emitPrefixesForSegmentation(rawSeg, rawInput, isRawFallback = true, minTake = 1, maxTake = 1)
            }
        }
        emitPrefixesForSegmentation(primarySyllables, rawInput, isRawFallback = false, minTake = 1, maxTake = 1)

        // 3. Fallback prefix-word & single-char partial selection for pure-letter abbreviations or
        // invalid-fragment inputs whose leading letters merged awkwardly.
        if (clean.length >= 2 &&
            !rawHasApostrophe &&
            (primarySyllables.any { !PinyinSegmenter.isValidSyllable(it) } || rawSeg.any { !PinyinSegmenter.isValidSyllable(it) })
        ) {
            if (clean.length >= 3 &&
                out.none { !it.isSymbol && it.text.length >= 2 && it.consumedLength in 2 until rawInput.length }
            ) {
                val lead2 = clean.substring(0, 2)
                PinyinDictIndex.lookupAbbr(lead2).take(8).forEach { dw ->
                    if (!isFilteredPersonName(dw.word, dw.weight)) {
                        addUnique(ImeCandidate(text = dw.word, consumedLength = 2))
                    }
                }
            }
            val firstChar = clean[0]
            if (out.none { !it.isSymbol && it.text.length == 1 && it.consumedLength == 1 }) {
                val singleFallback = if (PinyinSegmenter.isValidSyllable(firstChar.toString())) {
                    PinyinDictIndex.lookupFull(firstChar.toString()).filter { it.word.length == 1 }.take(16)
                } else {
                    PinyinDictIndex.lookupInitialSingleCharsRich(firstChar, limit = 16)
                }
                singleFallback.forEach { dw ->
                    addUnique(ImeCandidate(text = dw.word, consumedLength = 1))
                }
            }
        }

        // 4. Alternate leading full syllable from Lattice (e.g. "xian" -> "xi"; "fangan" -> "fan" & "fang")
        val primaryLattice = PinyinSegmenter.buildSyllableLattice(if (rawHasApostrophe) rawInput else clean)
        if (primaryLattice.length >= 2) {
            val primaryFirstSyl = primarySyllables.firstOrNull().orEmpty()
            for (edge in primaryLattice.edgesFrom[0]) {
                if (edge.isFullSyllable && edge.end < primaryLattice.length && edge.text != primaryFirstSyl) {
                    val subRawLen = PinyinDisplayFormatter.lengthForFirstSyllables(rawInput, listOf(edge.text), 1)
                    PinyinDictIndex.lookupFull(edge.text).take(12).forEach { dw ->
                        addUnique(ImeCandidate(text = dw.word, consumedLength = subRawLen))
                    }
                }
            }
        }
    }
}
