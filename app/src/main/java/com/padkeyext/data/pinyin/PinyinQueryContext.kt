package com.padkeyext.data.pinyin

import com.padkeyext.data.prefs.PadKeySettings

/**
 * Mutable accumulator + immutable request inputs shared by the staged recall passes of
 * [PinyinEngine].
 */
internal class CandidateQueryContext(
    val rawInput: String,
    val clean: String,
    val typoVariants: List<Pair<String, Double>>,
    val settings: PadKeySettings,
    val decoderOptions: DecoderOptions = DecoderOptions.from(settings),
    val now: Long,
    val contextWord: String,
    val secondaryContextWord: String,
    precomputedRawSeg: List<String>?,
    precomputedRawInvalid: Int,
    val isNoLearningField: Boolean
) {
    val scoredFull = ArrayList<PinyinCandidatePruner.ScoredFullCandidate>(32)
    val demotedPersonNames = ArrayList<ImeCandidate>(6)
    val seen = HashSet<String>(64)
    val out = ArrayList<ImeCandidate>(54)
    val customPersonNameSet: Set<String> = if (settings.customPersonNames.isEmpty()) {
        emptySet()
    } else {
        settings.customPersonNames.mapTo(HashSet(settings.customPersonNames.size)) {
            ChinesePersonNameFilter.parseCustomNameEntry(it).first
        }
    }
    val rawHasApostrophe: Boolean = rawInput.contains('\'')
    val rawSeg: List<String> = precomputedRawSeg ?: PinyinSegmenter.segment(rawInput)
    val rawInvalid: Int = if (precomputedRawInvalid >= 0) {
        precomputedRawInvalid
    } else {
        PinyinSegmenter.countInvalidFragments(rawSeg)
    }
    val trailingIncomplete: Boolean = PinyinDisplayFormatter.isTrailingIncompletePrefix(rawSeg)
    val isValidMixed: Boolean = PinyinSegmenter.isValidMixedSegmentation(rawSeg)
    val segmentedVariants: List<Pair<Pair<String, Double>, Pair<List<String>, Int>>> =
        typoVariants.map { (variantCode, typoPenalty) ->
            val segSource = if (variantCode == clean && rawHasApostrophe) rawInput else variantCode
            val syllables = PinyinSegmenter.segment(segSource)
            val inv = PinyinSegmenter.countInvalidFragments(syllables)
            Pair(variantCode to typoPenalty, syllables to inv)
        }
    val minInvalid: Int = segmentedVariants.minOfOrNull { it.second.second } ?: 0
    val hasAdjacentDuplicate: Boolean = clean.length >= 4 && clean.zipWithNext().any { (a, b) -> a == b }
    // Mutated (typo-corrected) codes get at most 2 full Lattice DAG runs to keep each keystroke cheap.
    var mutatedLatticeRuns = 0

    fun addScored(
        candidate: ImeCandidate,
        score: Double,
        isComposedOrMutated: Boolean = false,
        isUncollocatedGlue: Boolean = false
    ) {
        scoredFull.add(
            PinyinCandidatePruner.ScoredFullCandidate(
                candidate, score, isComposedOrMutated, isUncollocatedGlue
            )
        )
    }

    fun recordDemotedName(candidate: ImeCandidate) {
        if (demotedPersonNames.size < 6 && demotedPersonNames.none { it.text == candidate.text }) {
            demotedPersonNames.add(candidate)
        }
    }

    fun isFilteredPersonName(word: String, weight: Int): Boolean {
        return settings.hidePersonNameCandidates &&
            word !in customPersonNameSet &&
            ChinesePersonNameFilter.isLikelyPersonName(word, weight)
    }

    fun addUnique(candidate: ImeCandidate): Boolean {
        if (out.size >= 160) return false
        if (seen.add(candidate.text)) {
            out.add(candidate)
            return true
        }
        return false
    }
}
