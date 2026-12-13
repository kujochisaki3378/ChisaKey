package com.padkeyext.benchmark

/**
 * Conservative, deterministic attribution for Top-1 misses.
 *
 * Rules follow `docs/BENCHMARK_0_1_PLAN.md` §5 and are evaluated strictly in order (first match
 * wins). Evidence is collected by the runner from the real dictionaries / segmenter / lattice; the
 * classifier itself is pure so it can be unit-tested deterministically. Anything that cannot be
 * attributed to exactly one evidence chain falls back to [ErrorCategory.NEEDS_MANUAL_REVIEW] with a
 * diagnostic detail — the benchmark never guesses.
 */
data class ClassifierEvidence(
    /** 1-based rank of the first accepted target in the returned candidates; 0 = not recalled. */
    val matchedRank: Int,
    /** True when the dataset marks this case as a typo case (`error_type` in the typo family). */
    val typoLike: Boolean,
    /** Valid typo-correction variants produced by `PinyinFuzzyCorrector.correctRawInput(input)` (excluding the raw input). */
    val typoVariants: List<String> = emptyList(),
    /** True when querying the engine with a real dictionary pinyin reading of `expected` returns it. */
    val directExpectedHit: Boolean = false,
    /** True when the expected word/character exists in `pinyin_dict.bin`. */
    val expectedInDict: Boolean,
    /** True when every character of `expected` has at least one recorded pinyin reading. */
    val expectedCharsKnown: Boolean,
    /** True when `PinyinSegmenter` splits the raw input into 100% valid syllables. */
    val inputLegallySegmentable: Boolean,
    /** True for multi-word sentence cases. */
    val sentenceLike: Boolean,
    /** True when `composeLatticeSentences()` produced a sentence containing `expected`. */
    val latticeContainsExpected: Boolean = false,
    /** Segmenter output for the raw input (diagnostic only). */
    val inputSyllables: List<String> = emptyList()
)

object BenchmarkErrorClassifier {

    private val TYPO_ERROR_TYPES = setOf(
        "adjacent_swap", "wrong_key", "missing_letter", "extra_letter"
    )

    fun isTypoCase(case: BenchmarkCase): Boolean =
        case.errorType.lowercase() in TYPO_ERROR_TYPES

    /**
     * Returns `errorCategory to diagnosisDetail`. [ErrorCategory.NONE] is returned only when the
     * case is actually a Top-1 hit (defensive; the runner only classifies misses).
     */
    fun classify(case: BenchmarkCase, evidence: ClassifierEvidence): Pair<ErrorCategory, String> {
        if (evidence.matchedRank == 1) {
            return ErrorCategory.NONE to "Top-1 hit"
        }
        val facts = buildString {
            append("matchedRank=${evidence.matchedRank}")
            append("; typoLike=${evidence.typoLike}")
            append("; typoVariants=").append(evidence.typoVariants.take(4))
            append("; directExpectedHit=${evidence.directExpectedHit}")
            append("; expectedInDict=${evidence.expectedInDict}")
            append("; expectedCharsKnown=${evidence.expectedCharsKnown}")
            append("; inputLegallySegmentable=${evidence.inputLegallySegmentable}")
            append("; segment=").append(evidence.inputSyllables.take(8))
            append("; sentenceLike=${evidence.sentenceLike}")
            append("; latticeContainsExpected=${evidence.latticeContainsExpected}")
        }

        // Rule 1 — RANKING_ERROR: expected appears in the candidate list but at rank >= 2.
        if (evidence.matchedRank >= 2) {
            return ErrorCategory.RANKING_ERROR to
                "expected recalled at rank ${evidence.matchedRank} (>=2); ranking/scoring pushed it below Top-1. [$facts]"
        }

        // Rule 2 — TYPO_CORRECTION_FAILED: typo case, corrector produced no valid variant, but a
        // real dictionary reading of expected can be queried directly and hits.
        if (evidence.typoLike && evidence.typoVariants.isEmpty() && evidence.directExpectedHit) {
            return ErrorCategory.TYPO_CORRECTION_FAILED to
                "typo input produced no legal correction variant while the expected reading hits when queried directly. [$facts]"
        }

        // Rule 3 — DICT_MISSING: expected word/character is not in pinyin_dict.bin (or a sentence
        // contains at least one character with no recorded reading).
        if (!evidence.expectedCharsKnown || (!evidence.expectedInDict && !evidence.sentenceLike)) {
            return ErrorCategory.DICT_MISSING to
                "expected word/character is absent from pinyin_dict.bin (or a sentence char has no reading). [$facts]"
        }

        // Rule 4 — CANDIDATE_RECALL_FAILED: the word exists and the input is a legal syllable path,
        // yet no candidate recalled it (length caps, bucket truncation, filter over-kill, ...).
        if (evidence.expectedInDict && evidence.inputLegallySegmentable && !evidence.sentenceLike) {
            return ErrorCategory.CANDIDATE_RECALL_FAILED to
                "expected exists in dict and input is legally segmentable, but candidates never recalled it. [$facts]"
        }

        // Rule 5 — PINYIN_MATCH_FAILED: the word exists but the input cannot be segmented into a
        // valid pinyin path (even with fuzzy expansion) leading to its reading.
        if (evidence.expectedInDict && !evidence.inputLegallySegmentable) {
            return ErrorCategory.PINYIN_MATCH_FAILED to
                "expected exists in dict, but the raw input has no legal syllable segmentation. [$facts]"
        }

        // Rule 6 — SENTENCE_DECODE_ERROR: sentence case where all characters are known and the
        // input is legally segmentable, but the lattice decoder never produced the expected sentence.
        if (evidence.sentenceLike && evidence.expectedCharsKnown && evidence.inputLegallySegmentable &&
            !evidence.latticeContainsExpected
        ) {
            return ErrorCategory.SENTENCE_DECODE_ERROR to
                "sentence chars are all known and input is legal, but composeLatticeSentences() did not produce the expected sentence. [$facts]"
        }

        // Fallback — never guess: multiple/ambiguous causes or special input modes.
        return ErrorCategory.NEEDS_MANUAL_REVIEW to
            "no single evidence chain uniquely explains this miss; needs manual review. [$facts]"
    }
}
