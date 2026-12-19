package com.padkeyext.data.pinyin

import com.padkeyext.data.db.AppDatabase
import com.padkeyext.data.db.SymbolUsageEntity
import com.padkeyext.data.db.UserWordEntity
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.symbol.SymbolRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.math.ln

data class ImeCandidate(
    val text: String,
    val annotation: String = "",
    val consumedLength: Int,
    val isFromUserDict: Boolean = false,
    val isRadical: Boolean = false,
    val isCloud: Boolean = false,
    val commitText: String = text,
    val isSymbol: Boolean = false,
    val replaceBeforeCount: Int = 0
)

data class ComposingDisplayInfo(
    val displayText: String,
    val correctedHint: String = ""
)

data class PinyinQueryResult(
    val candidates: List<ImeCandidate>,
    val displayInfo: ComposingDisplayInfo,
    val cloudQuery: String
)

/**
 * Pure-Kotlin Pinyin Engine with:
 * - Physical-keyboard noisy-channel typo correction (transpositions, adjacent QWERTY hits, duplicates)
 * - Configurable Fuzzy Pinyin lattice expansion (z/zh, en/eng, an/ang, n/l, f/h)
 * - Negative log-probability DP sentence decoding + Custom User Dictionary + Inline 'u' Radical Lookup
 */
object PinyinEngine {

    internal const val LOG_CORPUS_TOTAL = 20.65
    internal const val CHUNK_BOUNDARY_COST = 1.25

    private const val DEMOTION_TTL_MS = 12_000L
    private const val DEMOTION_PENALTY = -3.8
    private val demotionLock = Any()
    // cleanCode -> (demotedWord, expiresAtMs)
    private val sessionDemotions = LinkedHashMap<String, Pair<String, Long>>(24, 0.75f, true)
    // word -> expiresAtMs (catches backspace-and-retype even when user changes spelling slightly)
    private val sessionDemotedWords = LinkedHashMap<String, Long>(24, 0.75f, true)

    fun recordBackspaceDemotion(
        rawCode: String,
        deletedWord: String,
        now: Long = System.currentTimeMillis()
    ) {
        if (deletedWord.isEmpty()) return
        val clean = rawCode.lowercase().replace("'", "")
        val exp = now + DEMOTION_TTL_MS
        synchronized(demotionLock) {
            if (clean.isNotEmpty()) {
                sessionDemotions[clean] = deletedWord to exp
                if (sessionDemotions.size > 24) {
                    val it = sessionDemotions.entries.iterator()
                    if (it.hasNext()) { it.next(); it.remove() }
                }
            }
            sessionDemotedWords[deletedWord] = exp
            if (sessionDemotedWords.size > 24) {
                val it = sessionDemotedWords.entries.iterator()
                if (it.hasNext()) { it.next(); it.remove() }
            }
        }
        PinyinLatticeDecoder.invalidatePrefixCache()
    }

    fun clearBackspaceDemotion(rawCode: String, word: String) {
        val clean = rawCode.lowercase().replace("'", "")
        synchronized(demotionLock) {
            if (clean.isNotEmpty() && sessionDemotions[clean]?.first == word) {
                sessionDemotions.remove(clean)
            }
            sessionDemotedWords.remove(word)
        }
        PinyinLatticeDecoder.invalidatePrefixCache()
    }

    internal fun clearAllDemotionsForTest() {
        synchronized(demotionLock) {
            sessionDemotions.clear()
            sessionDemotedWords.clear()
        }
        PinyinLatticeDecoder.invalidatePrefixCache()
    }

    internal fun demotionPenalty(cleanCode: String, word: String, now: Long): Double {
        synchronized(demotionLock) {
            val byCode = sessionDemotions[cleanCode]
            if (byCode != null) {
                if (byCode.second >= now && byCode.first == word) return DEMOTION_PENALTY
                if (byCode.second < now) sessionDemotions.remove(cleanCode)
            }
            val byWordExp = sessionDemotedWords[word]
            if (byWordExp != null) {
                if (byWordExp >= now) return DEMOTION_PENALTY * 0.85
                sessionDemotedWords.remove(word)
            }
        }
        return 0.0
    }

    @Volatile
    private var userWordsByCode: Map<String, List<UserWordEntity>> = emptyMap()

    @Volatile
    private var customWordsList: List<UserWordEntity> = emptyList()

    internal fun dictChunkScore(
        weight: Int,
        penalty: Double,
        exactMultiSyllableBonus: Boolean = false
    ): Double {
        val phraseCalibration = if (exactMultiSyllableBonus) 0.25 else 0.0
        return ln(weight.toDouble() + 1.0) - LOG_CORPUS_TOTAL - CHUNK_BOUNDARY_COST + phraseCalibration + penalty
    }

    internal fun userChunkScore(uw: UserWordEntity, now: Long, penalty: Double): Double {
        val frecency = SymbolRepository.frecencyScore(uw.useCount, uw.lastUsedAt, now)
        if (uw.isCustom) {
            return 30.0 + frecency * 2.0 + penalty
        }
        return if (uw.word.length == 1) {
            // Single-char learned words lean on their main-dict base weight so thin evidence never
            // lets them outrank real single-char dictionary entries.
            val baseWt = PinyinDictIndex.lookupFull(uw.code)
                .firstOrNull { it.word == uw.word }
                ?.weight ?: minOf(uw.weight, 2_000)
            val boost = if (uw.useCount <= 1) 0.35 else minOf(2.2, 0.85 * ln(1.0 + frecency))
            ln(baseWt.toDouble() + 1.0) - LOG_CORPUS_TOTAL - CHUNK_BOUNDARY_COST + boost + penalty
        } else {
            // Multi-char learned words keep their own (already ≥ 8k) weight, with a capped frecency boost.
            val baseWt = maxOf(uw.weight, 8_000)
            val boost = minOf(5.0, 2.0 * ln(1.0 + frecency))
            ln(baseWt.toDouble() + 1.0) - LOG_CORPUS_TOTAL - CHUNK_BOUNDARY_COST + boost + penalty
        }
    }

    fun formatComposingDisplay(
        rawInput: String,
        settings: PadKeySettings = AppPrefs.settings.value
    ): ComposingDisplayInfo = PinyinDisplayFormatter.formatComposingDisplay(rawInput, settings)

    fun splitDisplayAtCursor(
        raw: String,
        displayText: String,
        cursorPos: Int,
        shuangpinScheme: ShuangpinScheme = ShuangpinScheme.OFF,
        shuangpinShowRawKeys: Boolean = false
    ): Pair<String, String> = PinyinDisplayFormatter.splitDisplayAtCursor(
        raw, displayText, cursorPos, shuangpinScheme, shuangpinShowRawKeys
    )

    fun updateUserWords(words: List<UserWordEntity>) {
        val grouped = HashMap<String, MutableList<UserWordEntity>>()
        val customOnly = ArrayList<UserWordEntity>()
        for (w in words) {
            grouped.getOrPut(w.code) { ArrayList(2) }.add(w)
            if (w.isCustom) customOnly.add(w)
        }
        userWordsByCode = grouped
        customWordsList = customOnly
        PinyinLatticeDecoder.invalidatePrefixCache()
    }

    fun learnedPinyinCodes(): Set<String> = userWordsByCode.keys

    fun lookupUserWords(cleanCode: String): List<UserWordEntity> =
        userWordsByCode[cleanCode].orEmpty()

    fun bestCloudQuery(
        rawInput: String,
        settings: PadKeySettings = AppPrefs.settings.value
    ): String {
        val clean = rawInput.lowercase().replace("'", "")
        if (clean.isEmpty() || PinyinFuzzyCorrector.hasTripleRepeat(clean)) return ""
        val corrected = PinyinFuzzyCorrector.correctRawInput(clean)
        return bestCloudQueryInternal(clean, corrected, settings)
    }

    private fun bestCloudQueryInternal(
        clean: String,
        typoVariants: List<Pair<String, Double>>,
        settings: PadKeySettings,
        precomputedSeg: List<String>? = null
    ): String {
        if (clean.isEmpty() || PinyinFuzzyCorrector.hasTripleRepeat(clean)) return ""
        val rawSeg = precomputedSeg ?: PinyinSegmenter.segment(clean)
        val topVariant = typoVariants.firstOrNull()?.first ?: clean
        val bestVariant = if (
            PinyinSegmenter.isValidMixedSegmentation(rawSeg) &&
            PinyinSegmenter.countInvalidFragments(PinyinSegmenter.segment(topVariant)) > 0
        ) {
            clean
        } else {
            topVariant
        }
        val syllables = PinyinSegmenter.segment(bestVariant)
        if (syllables.size in 1..4) {
            val combos = PinyinFuzzyCorrector.expandChunkCodes(syllables, settings, maxCombos = 16)
            for ((code, _) in combos) {
                if (userWordsByCode.containsKey(code) || PinyinDictIndex.lookupFull(code).isNotEmpty()) {
                    return code
                }
            }
        }
        return bestVariant
    }

    fun isUrlOrEmailRaw(raw: String): Boolean = PinyinExtraRecall.isUrlOrEmailRaw(raw)

    fun isUrlTriggerPrefix(raw: String): Boolean = PinyinExtraRecall.isUrlTriggerPrefix(raw)

    fun nextSyllableCursor(
        raw: String,
        cursor: Int,
        forward: Boolean,
        shuangpinScheme: ShuangpinScheme = ShuangpinScheme.OFF
    ): Int = PinyinDisplayFormatter.nextSyllableCursor(raw, cursor, forward, shuangpinScheme)

    fun forgetLearnedWordAsync(
        rawCode: String,
        word: String,
        scope: CoroutineScope,
        database: AppDatabase
    ) {
        val cleanCode = rawCode.lowercase().replace("'", "")
        if (word.isEmpty()) return
        val mutable = HashMap<String, List<UserWordEntity>>(userWordsByCode.size)
        for ((k, list) in userWordsByCode) {
            val filtered = list.filterNot { !it.isCustom && it.word == word }
            if (filtered.isNotEmpty()) mutable[k] = filtered
        }
        userWordsByCode = mutable
        PinyinLatticeDecoder.invalidatePrefixCache()
        scope.launch(Dispatchers.IO) {
            val dao = database.userWordDao()
            if (cleanCode.isNotEmpty()) {
                dao.deleteExact(cleanCode, word)
            }
            dao.deleteLearnedByWord(word)
        }
    }

    fun queryAll(
        rawInput: String,
        symbolUsage: Map<String, SymbolUsageEntity>,
        settings: PadKeySettings = AppPrefs.settings.value,
        now: Long = System.currentTimeMillis(),
        contextBeforeCursor: CharSequence? = null
    ): PinyinQueryResult {
        if (rawInput.isEmpty()) {
            return PinyinQueryResult(emptyList(), ComposingDisplayInfo(""), "")
        }
        val isShuangpin = settings.shuangpinScheme != ShuangpinScheme.OFF
        val isExplicitVMode = rawInput.startsWith("v", ignoreCase = true) &&
            (!isShuangpin || (rawInput.length >= 2 && rawInput[1].isDigit()) ||
                (ChemFormulaEngine.isChemModeRaw(rawInput) && rawInput.length >= 3 && rawInput.substring(2).any { !it.isLetter() }))
        if (isExplicitVMode) {
            return VModeEngine.query(rawInput, symbolUsage, now, compactLayout = settings.effectiveChineseKeyLayout())
        }
        if (isUrlOrEmailRaw(rawInput)) {
            val emailCands = if ('@' in rawInput) {
                com.padkeyext.data.english.EnglishEngine.queryEmailCompletions(rawInput)
            } else {
                emptyList()
            }
            val list = if (emailCands.isNotEmpty()) {
                emailCands
            } else {
                listOf(ImeCandidate(text = rawInput, annotation = "直出", consumedLength = rawInput.length))
            }
            return PinyinQueryResult(list, ComposingDisplayInfo(rawInput), "")
        }
        if (!isShuangpin && rawInput.startsWith("u") && rawInput.length >= 2) {
            val candidates = PinyinExtraRecall.queryRadicalCandidates(rawInput, symbolUsage, now, settings)
            return PinyinQueryResult(candidates, PinyinExtraRecall.formatRadicalComposingDisplay(rawInput), "")
        }
        // Double Pinyin (双拼) transparent expansion into canonical full pinyin
        if (isShuangpin) {
            val sp = ShuangpinEngine.decode(rawInput, settings.shuangpinScheme)
            val spClean = sp.fullPinyin.lowercase().replace("'", "")
            val chemCands = if (ChemFormulaEngine.isChemModeRaw(rawInput) && rawInput.length >= 3) {
                ChemFormulaEngine.query(rawInput)
            } else {
                emptyList()
            }
            if (spClean.isEmpty()) {
                return PinyinQueryResult(chemCands, ComposingDisplayInfo(rawInput), "")
            }
            val (contextWord, secondaryContextWord) =
                PinyinBigramIndex.extractContextAnchors(contextBeforeCursor)
            val spSettings = settings.copy(shuangpinScheme = ShuangpinScheme.OFF)
            val baseCands = queryCandidatesInternal(
                sp.fullPinyin, spClean, listOf(spClean to 0.0), spSettings, now,
                contextWord, secondaryContextWord
            )
            val fullSylCount = sp.fullPinyin.split('\'').count { it.isNotEmpty() }
            val mappedCands = baseCands.map { cand ->
                val rawConsumed = if (cand.consumedLength >= sp.fullPinyin.length) {
                    rawInput.length
                } else {
                    val prefixSyls = sp.fullPinyin.substring(0, cand.consumedLength.coerceAtMost(sp.fullPinyin.length))
                        .split('\'').count { it.isNotEmpty() }
                    (prefixSyls * 2).coerceIn(1, rawInput.length)
                }
                cand.copy(consumedLength = rawConsumed)
            }
            val finalCands = if (chemCands.isEmpty()) {
                mappedCands
            } else {
                val spInvalid = PinyinSegmenter.countInvalidFragments(PinyinSegmenter.segment(spClean)) > 0
                val hasFullSpMatch = !spInvalid && mappedCands.any { it.consumedLength >= rawInput.length && it.text.length >= fullSylCount }
                val merged = ArrayList<ImeCandidate>(mappedCands.size + chemCands.size)
                val seenText = HashSet<String>()
                if (!hasFullSpMatch) {
                    chemCands.forEach { if (seenText.add(it.text)) merged.add(it) }
                    mappedCands.forEach { if (seenText.add(it.text)) merged.add(it) }
                } else {
                    mappedCands.firstOrNull()?.let { if (seenText.add(it.text)) merged.add(it) }
                    chemCands.forEach { if (seenText.add(it.text)) merged.add(it) }
                    mappedCands.drop(1).forEach { if (seenText.add(it.text)) merged.add(it) }
                }
                merged
            }
            val cloudQuery = if (fullSylCount >= 2 && chemCands.isEmpty()) spClean else ""
            val spDisplay = if (settings.shuangpinDisplayRawKeys) sp.rawKeyDisplay else sp.displayPinyin
            return PinyinQueryResult(
                finalCands,
                ComposingDisplayInfo(if (chemCands.isNotEmpty() && finalCands.firstOrNull() == chemCands.firstOrNull()) rawInput else spDisplay),
                cloudQuery
            )
        }
        val normRaw = PinyinSegmenter.normalizeJqxyV(rawInput)
        val clean = normRaw.lowercase().replace("'", "")
        if (clean.isEmpty()) {
            return PinyinQueryResult(emptyList(), ComposingDisplayInfo(rawInput), "")
        }
        val (contextWord, secondaryContextWord) =
            PinyinBigramIndex.extractContextAnchors(contextBeforeCursor)
        val typoVariants = if (settings.enablePinyinTypoCorrection) {
            PinyinFuzzyCorrector.correctRawInput(normRaw)
        } else {
            listOf(clean to 0.0)
        }
        // Segment the raw input exactly ONCE per keystroke and share it across the three query phases.
        val rawSeg = PinyinSegmenter.segment(normRaw)
        val rawInvalid = PinyinSegmenter.countInvalidFragments(rawSeg)
        // bestCloudQuery historically segmented the apostrophe-free `clean` form; only reuse when identical.
        val cleanSeg = if (normRaw == clean) rawSeg else PinyinSegmenter.segment(clean)
        val candidates = queryCandidatesInternal(
            normRaw, clean, typoVariants, settings, now, contextWord, secondaryContextWord, rawSeg, rawInvalid
        )
        val displayInfo = PinyinDisplayFormatter.formatComposingDisplayInternal(
            normRaw, clean, typoVariants, rawSeg, rawInvalid
        )
        val cloudQuery = bestCloudQueryInternal(clean, typoVariants, settings, cleanSeg)
        return PinyinQueryResult(candidates, displayInfo, cloudQuery)
    }

    fun queryCandidates(
        rawInput: String,
        symbolUsage: Map<String, SymbolUsageEntity>,
        settings: PadKeySettings = AppPrefs.settings.value,
        now: Long = System.currentTimeMillis(),
        contextBeforeCursor: CharSequence? = null
    ): List<ImeCandidate> {
        if (rawInput.isEmpty()) return emptyList()
        val isShuangpin = settings.shuangpinScheme != ShuangpinScheme.OFF
        if (isShuangpin) {
            return queryAll(rawInput, symbolUsage, settings, now, contextBeforeCursor).candidates
        }
        if (rawInput.startsWith("v", ignoreCase = true)) {
            return VModeEngine.query(rawInput, symbolUsage, now).candidates
        }
        if (isUrlOrEmailRaw(rawInput)) {
            val emailCands = if ('@' in rawInput) {
                com.padkeyext.data.english.EnglishEngine.queryEmailCompletions(rawInput)
            } else {
                emptyList()
            }
            return if (emailCands.isNotEmpty()) {
                emailCands
            } else {
                listOf(ImeCandidate(text = rawInput, annotation = "直出", consumedLength = rawInput.length))
            }
        }
        if (rawInput.startsWith("u") && rawInput.length >= 2) {
            return PinyinExtraRecall.queryRadicalCandidates(rawInput, symbolUsage, now, settings)
        }
        val normRaw = PinyinSegmenter.normalizeJqxyV(rawInput)
        val clean = normRaw.lowercase().replace("'", "")
        if (clean.isEmpty()) return emptyList()
        val (contextWord, secondaryContextWord) =
            PinyinBigramIndex.extractContextAnchors(contextBeforeCursor)
        val typoVariants = if (settings.enablePinyinTypoCorrection) {
            PinyinFuzzyCorrector.correctRawInput(normRaw)
        } else {
            listOf(clean to 0.0)
        }
        return queryCandidatesInternal(
            normRaw, clean, typoVariants, settings, now, contextWord, secondaryContextWord
        )
    }

    /**
     * Generates post-delete replacement candidates immediately after deleting a Chinese character.
     * Supports BOTH:
     * 1) Multi-char segmented/whole-word replacement when deleting at the tail of a recently committed
     *    multi-char phrase (e.g. deleted `'实'` from `'事实'` -> offers `'试试'`, `'实施'` with
     *    `replaceBeforeCount = 1`, plus segmented prefix/tail alternatives).
     * 2) Single-char homophone correction (e.g. deleting `'的'` -> `'得'`, `'地'`, `'德'`),
     *    reranked by [textBeforeCursor] Bigram context.
     */
    fun queryPostDeleteCorrections(
        deletedChar: Char,
        textBeforeCursor: CharSequence? = null,
        limit: Int = 18,
        recentWord: String = "",
        recentPinyinCode: String = "",
        settings: PadKeySettings = AppPrefs.settings.value
    ): List<ImeCandidate> = PinyinContextPredictor.queryPostDeleteCorrections(
        deletedChar, textBeforeCursor, limit, recentWord, recentPinyinCode, settings
    )

    fun queryNextWordPredictions(
        contextText: CharSequence?,
        limit: Int = 14
    ): List<ImeCandidate> = PinyinContextPredictor.queryNextWordPredictions(contextText, limit)

    /**
     * Mutable accumulator + immutable request inputs shared by the staged recall passes of
     * [queryCandidatesInternal]. Extracted verbatim from the former 650-line monolith; all ordering,
     * scoring formulas and limits are unchanged.
     */
    private class CandidateQueryContext(
        val rawInput: String,
        val clean: String,
        val typoVariants: List<Pair<String, Double>>,
        val settings: PadKeySettings,
        val now: Long,
        val contextWord: String,
        val secondaryContextWord: String,
        precomputedRawSeg: List<String>?,
        precomputedRawInvalid: Int
    ) {
        val scoredFull = ArrayList<Pair<ImeCandidate, Double>>(32)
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

    private fun queryCandidatesInternal(
        rawInput: String,
        clean: String,
        typoVariants: List<Pair<String, Double>>,
        settings: PadKeySettings,
        now: Long,
        contextWord: String = "",
        secondaryContextWord: String = "",
        precomputedRawSeg: List<String>? = null,
        precomputedRawInvalid: Int = -1
    ): List<ImeCandidate> {
        if (clean.length > 64 || PinyinFuzzyCorrector.hasTripleRepeat(clean)) {
            return queryTripleRepeatFallback(rawInput, clean)
        }

        val q = CandidateQueryContext(
            rawInput = rawInput,
            clean = clean,
            typoVariants = typoVariants,
            settings = settings,
            now = now,
            contextWord = contextWord,
            secondaryContextWord = secondaryContextWord,
            precomputedRawSeg = precomputedRawSeg,
            precomputedRawInvalid = precomputedRawInvalid
        )

        // 0-1. Custom person names, user words & custom prefix matches
        recallUserAndCustomWords(q)
        recallNextWordContextMatches(q)
        recallSingleCharAndAbbrCandidates(q)
        recallVariantCandidatesAndLattice(q)
        return appendPartialPrefixAndExtras(q)
    }

    /** Fallback recall for overlong or triple-repeat input (kept verbatim from the monolith). */
    private fun queryTripleRepeatFallback(rawInput: String, clean: String): List<ImeCandidate> {
            val out = ArrayList<ImeCandidate>(12)
            val seen = HashSet<String>(12)
            userWordsByCode[clean]
                ?.sortedWith(compareByDescending<UserWordEntity> { it.isCustom }.thenByDescending { it.weight })
                ?.forEach { uw ->
                    if (seen.add(uw.word)) {
                        out.add(
                            ImeCandidate(
                                text = uw.word,
                                annotation = if (uw.isCustom) "自定" else "",
                                consumedLength = rawInput.length,
                                isFromUserDict = true
                            )
                        )
                    }
                }
            ExtensionDictManager.lookup(clean).take(12).forEach { (extWord, _) ->
                if (seen.add(extWord)) {
                    out.add(ImeCandidate(text = extWord, consumedLength = rawInput.length))
                }
            }
            PinyinDictIndex.lookupFull(clean).take(10).forEach { dw ->
                if (seen.add(dw.word)) {
                    out.add(ImeCandidate(text = dw.word, consumedLength = rawInput.length))
                }
            }
            if (clean.length in 2..6) {
                PinyinDictIndex.lookupAbbr(clean).take(10).forEach { dw ->
                    if (seen.add(dw.word)) {
                        out.add(ImeCandidate(text = dw.word, consumedLength = rawInput.length))
                    }
                }
                if (clean.all { it == clean[0] } && clean[0] in charArrayOf('a', 'e', 'o')) {
                    PinyinDictIndex.lookupFull(clean[0].toString()).take(3).forEach { dw ->
                        val repeated = dw.word.repeat(clean.length)
                        if (seen.add(repeated)) {
                            out.add(ImeCandidate(text = repeated, consumedLength = rawInput.length))
                        }
                    }
                }
            }
            return out
    }

    private fun recallUserAndCustomWords(q: CandidateQueryContext) {
        // 0. User-defined custom person names (auto-derived pinyin & initials, ALWAYS shown even when filter is ON)
        if (q.clean.length >= 2 && q.settings.customPersonNames.isNotEmpty()) {
            ChinesePersonNameFilter.matchCustomPersonNames(q.clean, q.settings.customPersonNames).forEachIndexed { idx, personName ->
                q.scoredFull.add(
                    ImeCandidate(
                        text = personName,
                        annotation = "人名",
                        consumedLength = q.rawInput.length,
                        isFromUserDict = true
                    ) to (32.0 - idx * 0.05)
                )
            }
        }

        // 1. Custom words exact & prefix matches first
        for ((variantCode, typoPenalty) in q.typoVariants) {
            userWordsByCode[variantCode]?.forEach { uw ->
                val score = userChunkScore(uw, q.now, typoPenalty)
                q.scoredFull.add(
                    ImeCandidate(
                        text = uw.word,
                        annotation = if (uw.isCustom) "自定" else "",
                        consumedLength = q.rawInput.length,
                        isFromUserDict = true
                    ) to score
                )
            }
        }

        if (q.clean.length >= 2) {
            customWordsList.asSequence()
                .filter { it.code.startsWith(q.clean) && it.code != q.clean }
                .take(4)
                .forEach { uw ->
                    q.scoredFull.add(
                        ImeCandidate(
                            text = uw.word,
                            annotation = "自定·${uw.code}",
                            consumedLength = q.rawInput.length,
                            isFromUserDict = true
                        ) to 25.0
                    )
                }
        }
    }

    private fun recallNextWordContextMatches(q: CandidateQueryContext) {
        // L3 Confidence-Gated Contextual Prediction (unified negative log-probability scale!)
        // Never uses arbitrary positive magic numbers; untyped completion carries an explicit channel cost
        // so single-letter inputs (e.g. `方案` + `s` -> `是`) are NEVER hijacked by 2-char predictions.
        if ((q.settings.enableNextWordPrediction || q.settings.hwNextWordPrediction) &&
            q.contextWord.isNotEmpty() &&
            q.clean.length in 1..12 &&
            !q.rawHasApostrophe
        ) {
            val predWords = PinyinBigramIndex.predictNextWords(q.contextWord, limit = 24)
            for ((rankIdx, pw) in predWords.withIndex()) {
                if (pw.length !in 1..4) continue
                val matchKind = PinyinContextPredictor.matchWordToInputPrefix(pw, q.clean)
                if (matchKind > 0) {
                    val bgBoost = PinyinBigramIndex.bigramBonus(q.contextWord, pw)
                    // Estimate realistic dictionary prior weight so score lives on the exact same log-prob ruler
                    val priorWt = if (pw.length == 1) 120_000 else 35_000
                    val completionCost = when {
                        q.clean.length == 1 && pw.length == 1 -> 0.0
                        q.clean.length == 1 && pw.length >= 2 -> -4.85
                        matchKind == 2 -> -0.25
                        else -> -2.65
                    }
                    val demote = demotionPenalty(q.clean, pw, q.now)
                    val sc = dictChunkScore(
                        weight = priorWt,
                        penalty = completionCost + bgBoost * 1.30 - rankIdx * 0.14 + demote,
                        exactMultiSyllableBonus = (matchKind == 2 && pw.length >= 2)
                    )
                    q.scoredFull.add(
                        ImeCandidate(
                            text = pw,
                            consumedLength = q.rawInput.length
                        ) to sc
                    )
                }
            }
        }
    }

    private fun contextualTransitionBonus(primaryCtx: String, secondaryCtx: String, word: String): Double {
        val bg = PinyinBigramIndex.contextualBigramBonus(primaryCtx, secondaryCtx, word)
        if (!PinyinCollocationLm.isLoaded()) return bg
        val lm = PinyinCollocationLm.transitionBonus(primaryCtx, word, isSentenceEnd = false)
        return if (lm > 0.0) maxOf(bg, lm) else bg
    }

    private fun recallSingleCharAndAbbrCandidates(q: CandidateQueryContext) {
        // L1 Single-consonant initial lookup inside unified scoring pool (e.g. `s` -> `是`, `d` -> `的`)
        // Ensures exact single-char initials compete fairly on the same log-prob ruler with Bigram context!
        if (q.clean.length == 1 && !PinyinSegmenter.isValidSyllable(q.clean)) {
            PinyinDictIndex.lookupInitialSingleCharsRich(q.clean[0], limit = 120).forEach { dw ->
                val ctxBg = if (q.contextWord.isNotEmpty()) {
                    contextualTransitionBonus(q.contextWord, q.secondaryContextWord, dw.word) * 1.40
                } else 0.0
                val demote = demotionPenalty(q.clean, dw.word, q.now)
                val sc = dictChunkScore(dw.weight, ctxBg + demote, exactMultiSyllableBonus = false)
                q.scoredFull.add(
                    ImeCandidate(
                        text = dw.word,
                        consumedLength = q.rawInput.length
                    ) to sc
                )
            }
        } else if (q.clean == "o") {
            // `o` only has ~4 literal interjections (哦/噢/喔/嚄); enrich page 1 with `ou` single chars (偶/欧/区/藕...)
            PinyinDictIndex.lookupFull("ou").take(40).forEach { dw ->
                if (dw.word.length == 1) {
                    val ctxBg = if (q.contextWord.isNotEmpty()) {
                        contextualTransitionBonus(q.contextWord, q.secondaryContextWord, dw.word) * 1.35
                    } else 0.0
                    val demote = demotionPenalty(q.clean, dw.word, q.now)
                    val sc = dictChunkScore(dw.weight, -1.35 + ctxBg + demote, exactMultiSyllableBonus = false)
                    q.scoredFull.add(ImeCandidate(text = dw.word, consumedLength = q.rawInput.length) to sc)
                }
            }
        }

        // L1 Pure initial-letter abbreviations inside unified scoring pool (e.g. `xz` -> `现在`, `zg` -> `中国`)
        if (q.clean.length in 2..8 && !q.rawHasApostrophe) {
            val abbrChannelCost = if (q.clean.length == 2) -0.85 else -0.70
            if (q.clean.length <= 6) {
                PinyinDictIndex.lookupAbbr(q.clean).take(48).forEachIndexed { idx, dw ->
                    if (q.isFilteredPersonName(dw.word, dw.weight)) return@forEachIndexed
                    val ctxBg = if (q.contextWord.isNotEmpty()) {
                        contextualTransitionBonus(q.contextWord, q.secondaryContextWord, dw.word) * 1.25
                    } else 0.0
                    val demote = demotionPenalty(q.clean, dw.word, q.now)
                    // Preserve Wanxiang curated abbr rank gently on ties
                    val rankPrior = (10 - idx).coerceAtLeast(0) * 0.08
                    val sc = dictChunkScore(
                        dw.weight,
                        abbrChannelCost + rankPrior + ctxBg + demote,
                        exactMultiSyllableBonus = true
                    )
                    q.scoredFull.add(ImeCandidate(text = dw.word, consumedLength = q.rawInput.length) to sc)
                }
            }
            ExtensionDictManager.lookupAbbr(q.clean).take(16).forEach { (extWord, extWeight) ->
                if (q.isFilteredPersonName(extWord, extWeight)) return@forEach
                val ctxBg = if (q.contextWord.isNotEmpty()) {
                    contextualTransitionBonus(q.contextWord, q.secondaryContextWord, extWord) * 1.25
                } else 0.0
                val demote = demotionPenalty(q.clean, extWord, q.now)
                val normWt = ExtensionDictManager.normalizedExtWeight(extWord, extWeight)
                val sc = dictChunkScore(normWt, abbrChannelCost + ctxBg + demote, exactMultiSyllableBonus = false)
                q.scoredFull.add(ImeCandidate(text = extWord, consumedLength = q.rawInput.length) to sc)
            }
        }

        // L1b Full-length exact match in user-enabled extension dictionaries (ANY length, including 5+ char ACG/domain titles!)
        if (q.clean.length >= 2) {
            ExtensionDictManager.lookup(q.clean).take(16).forEach { (extWord, extWeight) ->
                if (q.isFilteredPersonName(extWord, extWeight)) return@forEach
                val demote = demotionPenalty(q.clean, extWord, q.now)
                val ctxBg = if (q.contextWord.isNotEmpty()) {
                    contextualTransitionBonus(q.contextWord, q.secondaryContextWord, extWord) * 1.20
                } else 0.0
                val normWt = ExtensionDictManager.normalizedExtWeight(extWord, extWeight)
                val sc = dictChunkScore(normWt, ctxBg + demote, exactMultiSyllableBonus = false)
                q.scoredFull.add(ImeCandidate(text = extWord, consumedLength = q.rawInput.length) to sc)
            }
        }
    }

    private fun recallVariantCodeCandidates(q: CandidateQueryContext, variantCode: String, typoPenalty: Double, syllables: List<String>, inv: Int, isMutated: Boolean, enforceExplicitSyllableCount: Boolean) {
            if (syllables.size in 1..4) {
                // When input is a trailing incomplete prefix (e.g. `rangl`), never compound fuzzy swaps
                // on top of a mutated variant (prevents `rangl` -> mutated `rangli` -> fuzzy `rangni` "让你")!
                val fuzzyCombos = if (isMutated && q.trailingIncomplete) {
                    listOf(variantCode to 0.0)
                } else {
                    PinyinFuzzyCorrector.expandChunkCodes(syllables, q.settings, maxCombos = 20)
                }
                for ((fuzzyCode, fuzzyPenalty) in fuzzyCombos) {
                    val totalPenalty = typoPenalty + fuzzyPenalty
                    userWordsByCode[fuzzyCode]?.forEach { uw ->
                        val sc = userChunkScore(uw, q.now, totalPenalty)
                        q.scoredFull.add(
                            ImeCandidate(
                                text = uw.word,
                                annotation = if (uw.isCustom) "自定" else "",
                                consumedLength = q.rawInput.length,
                                isFromUserDict = true
                            ) to sc
                        )
                    }
                    // Exact-code ext-dict hits are already recalled by the single/abbr pass; only fuzzy /
                    // typo-mutated codes add Tier-3 ext words here (normalized weight, no bonus).
                    if (isMutated || fuzzyCode != variantCode) {
                        ExtensionDictManager.lookup(fuzzyCode).forEach { (extWord, extWeight) ->
                            if (q.isFilteredPersonName(extWord, extWeight)) return@forEach
                            val normWt = ExtensionDictManager.normalizedExtWeight(extWord, extWeight)
                            val sc = dictChunkScore(normWt, totalPenalty, exactMultiSyllableBonus = false)
                            q.scoredFull.add(
                                ImeCandidate(
                                    text = extWord,
                                    consumedLength = q.rawInput.length
                                ) to sc
                            )
                        }
                    }
                    val fullTakeLimit = when {
                        syllables.size == 1 && fuzzyCode == variantCode && !isMutated -> 150
                        fuzzyCode == variantCode && !isMutated -> 36
                        else -> 20
                    }
                    PinyinDictIndex.lookupFull(fuzzyCode)
                        .asSequence()
                        .filter { dw -> !enforceExplicitSyllableCount || dw.syllableCount == syllables.size }
                        .filter { dw -> !q.isFilteredPersonName(dw.word, dw.weight) }
                        .take(fullTakeLimit)
                        .forEachIndexed { idx, dw ->
                            val isExactCode = !isMutated && fuzzyCode == variantCode
                            val demote = demotionPenalty(q.clean, dw.word, q.now)
                            // A single typed syllable must not be silently "split" into a lower-frequency
                            // 2-syllable word (e.g. xian -> xi+an): no bonus and an extra penalty in that case.
                            val isSplitSyllableWord =
                                syllables.size == 1 && !q.rawHasApostrophe && dw.syllableCount >= 2
                            // Anchor for exact rank-#1 match so fuzzy never hijacks exact top-1,
                            // unless the user just backspaced/rejected this word (`demote < 0`).
                            val exactBonus = if (isSplitSyllableWord) {
                                0.0
                            } else {
                                when {
                                    demote < 0.0 -> 0.0
                                    isExactCode && idx == 0 -> 3.45
                                    isExactCode -> 0.55
                                    else -> 0.0
                                }
                            }
                            val splitPenalty =
                                if (isSplitSyllableWord && dw.weight < 15_000) -2.4 else 0.0
                            val ctxBg = if (q.contextWord.isNotEmpty()) {
                                contextualTransitionBonus(
                                    q.contextWord, q.secondaryContextWord, dw.word
                                ) * 1.25
                            } else 0.0
                            val sc = dictChunkScore(
                                dw.weight,
                                totalPenalty + exactBonus + splitPenalty + ctxBg + demote,
                                exactMultiSyllableBonus = !isSplitSyllableWord && dw.syllableCount >= 2
                            )
                            q.scoredFull.add(
                                ImeCandidate(
                                    text = dw.word,
                                    consumedLength = q.rawInput.length
                                ) to sc
                            )
                        }
                }
            }

            // 5-6 syllable main-dict direct recall (idioms & 5-6 char words stored whole in pinyin_dict.bin)
            // so phrases like 6-syllable idioms are recalled directly instead of only via beam-searched splits.
            if (!isMutated && q.clean.length >= 2 && syllables.size in 5..6) {
                PinyinDictIndex.lookupFull(q.clean)
                    .asSequence()
                    .filter { dw -> !enforceExplicitSyllableCount || dw.syllableCount == syllables.size }
                    .filter { dw -> !q.isFilteredPersonName(dw.word, dw.weight) }
                    .take(24)
                    .forEachIndexed { idx, dw ->
                        val demote = demotionPenalty(q.clean, dw.word, q.now)
                        val ctxBg = if (q.contextWord.isNotEmpty()) {
                            contextualTransitionBonus(
                                q.contextWord, q.secondaryContextWord, dw.word
                            ) * 1.25
                        } else {
                            0.0
                        }
                        val exactBonus = when {
                            demote < 0.0 -> 0.0
                            idx == 0 -> 3.45
                            else -> 0.55
                        }
                        val sc = dictChunkScore(
                            dw.weight,
                            exactBonus + ctxBg + demote,
                            exactMultiSyllableBonus = true
                        )
                        q.scoredFull.add(
                            ImeCandidate(
                                text = dw.word,
                                consumedLength = q.rawInput.length
                            ) to sc
                        )
                    }
            }
    }

    private fun recallOuAndMixedInitialCandidates(q: CandidateQueryContext, variantCode: String, typoPenalty: Double, syllables: List<String>, isMutated: Boolean) {
            // Shorthand `o` -> `ou` expansion inside multi-syllable words (e.g. `oxiang` -> `ouxiang` 偶像, `ozhou` -> 欧洲)
            if (!isMutated && syllables.size in 2..4 && syllables.any { it == "o" }) {
                val ouCode = syllables.joinToString("") { if (it == "o") "ou" else it }
                if (ouCode != variantCode) {
                    userWordsByCode[ouCode]?.forEach { uw ->
                        val sc = userChunkScore(uw, q.now, typoPenalty - 0.25)
                        q.scoredFull.add(
                            ImeCandidate(
                                text = uw.word,
                                annotation = if (uw.isCustom) "自定" else "",
                                consumedLength = q.rawInput.length,
                                isFromUserDict = true
                            ) to sc
                        )
                    }
                    ExtensionDictManager.lookup(ouCode).take(8).forEach { (extWord, extWeight) ->
                        if (q.isFilteredPersonName(extWord, extWeight)) return@forEach
                        val normWt = ExtensionDictManager.normalizedExtWeight(extWord, extWeight)
                        val sc = dictChunkScore(normWt, typoPenalty - 0.35, exactMultiSyllableBonus = false)
                        q.scoredFull.add(ImeCandidate(text = extWord, consumedLength = q.rawInput.length) to sc)
                    }
                    PinyinDictIndex.lookupFull(ouCode)
                        .asSequence()
                        .filter { dw -> dw.syllableCount == syllables.size && !q.isFilteredPersonName(dw.word, dw.weight) }
                        .take(18)
                        .forEachIndexed { idx, dw ->
                            val demote = demotionPenalty(q.clean, dw.word, q.now)
                            val ctxBg = if (q.contextWord.isNotEmpty()) {
                                PinyinBigramIndex.contextualBigramBonus(
                                    q.contextWord, q.secondaryContextWord, dw.word
                                ) * 1.25
                            } else 0.0
                            val rankBonus = if (demote >= 0.0 && idx == 0) 2.20 else 0.35
                            val sc = dictChunkScore(dw.weight, typoPenalty + rankBonus + ctxBg + demote, exactMultiSyllableBonus = true)
                            q.scoredFull.add(ImeCandidate(text = dw.word, consumedLength = q.rawInput.length) to sc)
                        }
                }
            }

            if (syllables.size in 2..4 && syllables.any { !PinyinSegmenter.isValidSyllable(it) && PinyinSegmenter.isValidInitial(it) }) {
                for (spanAbbr in PinyinDisplayFormatter.expandFuzzyAbbrs(syllables, q.settings)) {
                    PinyinDictIndex.lookupAbbr(spanAbbr).forEach { dw ->
                        if (q.isFilteredPersonName(dw.word, dw.weight)) return@forEach
                        val mixPenalty = PinyinDisplayFormatter.matchMixedSyllables(dw.pyField, syllables, q.settings)
                        if (mixPenalty != null) {
                            val isFuzzyInit = mixPenalty < -2.0
                            val ctxBg = if (!isFuzzyInit && q.contextWord.isNotEmpty()) {
                                PinyinBigramIndex.contextualBigramBonus(
                                    q.contextWord, q.secondaryContextWord, dw.word
                                ) * 1.25
                            } else 0.0
                            val demote = demotionPenalty(q.clean, dw.word, q.now)
                            val sc = dictChunkScore(dw.weight, typoPenalty + mixPenalty + ctxBg + demote, exactMultiSyllableBonus = true)
                            q.scoredFull.add(
                                ImeCandidate(
                                    text = dw.word,
                                    consumedLength = q.rawInput.length
                                ) to sc
                            )
                        }
                    }
                }
                // Exhaustive zero-GC mmap expansion for 2-syllable mixed `[initial, full]` & `[full, initial]`
                // (e.g. `mming`/`m'ming` -> 明明/命名/莫名/美名, `sshi` -> 事实/实时/硕士, even when abbr bucket is capped!)
                if (!isMutated && syllables.size == 2) {
                    val s0 = syllables[0]
                    val s1 = syllables[1]
                    val s0IsInitOnly = !PinyinSegmenter.isValidSyllable(s0) && PinyinSegmenter.isValidInitial(s0)
                    val s1IsInitOnly = !PinyinSegmenter.isValidSyllable(s1) && PinyinSegmenter.isValidInitial(s1)
                    if (s0IsInitOnly && PinyinSegmenter.isValidSyllable(s1)) {
                        for (candS0 in PinyinSegmenter.allValidSyllables()) {
                            if (!candS0.startsWith(s0)) continue
                            val fullCode = candS0 + s1
                            PinyinDictIndex.lookupFull(fullCode)
                                .asSequence()
                                .filter { it.syllableCount == 2 && !q.isFilteredPersonName(it.word, it.weight) }
                                .take(6)
                                .forEach { dw ->
                                    val ctxBg = if (q.contextWord.isNotEmpty()) {
                                        PinyinBigramIndex.contextualBigramBonus(
                                            q.contextWord, q.secondaryContextWord, dw.word
                                        ) * 1.25
                                    } else 0.0
                                    val demote = demotionPenalty(q.clean, dw.word, q.now)
                                    val sc = dictChunkScore(dw.weight, typoPenalty - 0.15 + ctxBg + demote, exactMultiSyllableBonus = true)
                                    q.scoredFull.add(ImeCandidate(text = dw.word, consumedLength = q.rawInput.length) to sc)
                                }
                        }
                    } else if (PinyinSegmenter.isValidSyllable(s0) && s1IsInitOnly) {
                        for (candS1 in PinyinSegmenter.allValidSyllables()) {
                            if (!candS1.startsWith(s1)) continue
                            val fullCode = s0 + candS1
                            PinyinDictIndex.lookupFull(fullCode)
                                .asSequence()
                                .filter { it.syllableCount == 2 && !q.isFilteredPersonName(it.word, it.weight) }
                                .take(6)
                                .forEach { dw ->
                                    val ctxBg = if (q.contextWord.isNotEmpty()) {
                                        PinyinBigramIndex.contextualBigramBonus(
                                            q.contextWord, q.secondaryContextWord, dw.word
                                        ) * 1.25
                                    } else 0.0
                                    val demote = demotionPenalty(q.clean, dw.word, q.now)
                                    val sc = dictChunkScore(dw.weight, typoPenalty - 0.15 + ctxBg + demote, exactMultiSyllableBonus = true)
                                    q.scoredFull.add(ImeCandidate(text = dw.word, consumedLength = q.rawInput.length) to sc)
                                }
                        }
                    }
                }
            }
    }

    private fun runVariantLatticeStage(q: CandidateQueryContext, variantCode: String, typoPenalty: Double, inv: Int, isMutated: Boolean): Boolean {
            val suppressMutatedLattice = isMutated && (
                q.trailingIncomplete ||
                    (q.isValidMixed && (inv > 0 || variantCode.length <= q.clean.length))
                )
            if (variantCode.length >= 2 && !suppressMutatedLattice) {
                if (isMutated) {
                    // Cap typo-variant Lattice DAG runs: mutations are lower value and cost a full beam search each.
                    if (q.mutatedLatticeRuns >= 2) return true
                    q.mutatedLatticeRuns++
                }
                val latticeInput = if (!isMutated && q.rawHasApostrophe) q.rawInput else variantCode
                val latticeResults = composeLatticeSentences(
                    rawInput = latticeInput,
                    settings = q.settings,
                    now = q.now,
                    beamWidth = if (!isMutated) PinyinLatticeDecoder.LATTICE_BEAM_WIDTH else 14,
                    maxResults = if (!isMutated) PinyinLatticeDecoder.LATTICE_MAX_SENTENCE_RESULTS else 3,
                    allowPhraseCalibration = !isMutated,
                    contextWord = q.contextWord,
                    secondaryContextWord = q.secondaryContextWord,
                    customPersonNameSet = q.customPersonNameSet
                )
                for ((sentence, beamScore) in latticeResults) {
                    val demote = demotionPenalty(q.clean, sentence, q.now)
                    q.scoredFull.add(
                        ImeCandidate(
                            text = sentence,
                            consumedLength = q.rawInput.length
                        ) to (beamScore + typoPenalty + demote - 0.08)
                    )
                }
            }
        return false
    }

    private fun recallVariantCandidatesAndLattice(q: CandidateQueryContext) {
        // 2. Fuzzy full-phrase + Mixed full/initial + Full-coverage Lattice DAG Beam Search across typo variants
        for ((vcAndPenalty, sylAndInv) in q.segmentedVariants) {
            val (variantCode, typoPenalty) = vcAndPenalty
            val (syllables, inv) = sylAndInv
            val isMutated = variantCode != q.clean
            if (q.isValidMixed && isMutated && (inv > 0 || (variantCode.length < q.clean.length && !q.hasAdjacentDuplicate))) continue
            if (isMutated && inv > q.minInvalid + 1) continue

            val enforceExplicitSyllableCount = !isMutated && q.rawHasApostrophe
            recallVariantCodeCandidates(
                q, variantCode, typoPenalty, syllables, inv, isMutated, enforceExplicitSyllableCount
            )
            recallOuAndMixedInitialCandidates(q, variantCode, typoPenalty, syllables, isMutated)
            if (runVariantLatticeStage(q, variantCode, typoPenalty, inv, isMutated)) continue
        }

    }

    private fun appendPartialPrefixAndExtras(q: CandidateQueryContext): List<ImeCandidate> {
        // Resolve the primary segmentation BEFORE emitting full-length candidates so multi-syllable
        // inputs can reserve slots for prefix short words / single chars.
        val topVariantCode = q.typoVariants.firstOrNull()?.first ?: q.clean
        val topVariantInv = PinyinSegmenter.countInvalidFragments(PinyinSegmenter.segment(topVariantCode))
        val primaryVariant = when {
            q.trailingIncomplete && q.scoredFull.isEmpty() -> q.clean
            q.isValidMixed && topVariantCode != q.clean && topVariantInv > 0 -> q.clean
            else -> topVariantCode
        }
        val primarySyllables = PinyinSegmenter.segment(
            if (primaryVariant == q.clean && q.rawHasApostrophe) q.rawInput else primaryVariant
        )
        // Full-length (and step-3 abbr) candidates are capped so prefix partials / single chars are
        // never starved out of the 160 slots on long multi-syllable input.
        val fullLengthCap = if (primarySyllables.size >= 2) 100 else 160

        // Rank full-length candidates by combined negative log-probability score
        q.scoredFull.sortByDescending { it.second }
        var fullLengthAdded = 0
        for ((cand, _) in q.scoredFull) {
            if (fullLengthAdded >= fullLengthCap) break
            if (q.addUnique(cand)) fullLengthAdded++
        }

        // 3. Initial-letter abbreviations (e.g. "zg" -> "中国")
        if (q.clean.length in 2..6) {
            for (dw in PinyinDictIndex.lookupAbbr(q.clean)) {
                if (fullLengthAdded >= fullLengthCap) break
                if (!q.isFilteredPersonName(dw.word, dw.weight)) {
                    if (q.addUnique(ImeCandidate(text = dw.word, consumedLength = q.rawInput.length))) {
                        fullLengthAdded++
                    }
                }
            }
        }

        // 4. Leading syllable prefix chunks (with fuzzy + alternate lattice leading splits so partial selection always works)
        if (primarySyllables.size >= 2) {
            for (takeCount in minOf(4, primarySyllables.size - 1) downTo 1) {
                val subRawLen = PinyinDisplayFormatter.lengthForFirstSyllables(q.rawInput, primarySyllables, takeCount)
                val leadSyllables = primarySyllables.take(takeCount)
                val leadCombos = PinyinFuzzyCorrector.expandChunkCodes(leadSyllables, q.settings, maxCombos = 8)
                for ((subCode, _) in leadCombos) {
                    userWordsByCode[subCode]?.take(3)?.forEach { uw ->
                        q.addUnique(
                            ImeCandidate(
                                text = uw.word,
                                consumedLength = subRawLen,
                                isFromUserDict = true
                            )
                        )
                    }
                    val leadLimit = if (takeCount == 1 && subCode == leadSyllables[0]) 60 else 10
                    PinyinDictIndex.lookupFull(subCode).take(leadLimit).forEach { dw ->
                        if (!q.isFilteredPersonName(dw.word, dw.weight)) {
                            q.addUnique(ImeCandidate(text = dw.word, consumedLength = subRawLen))
                        }
                    }
                }
                if (takeCount == 1 && leadSyllables[0] == "o") {
                    PinyinDictIndex.lookupFull("ou").take(24).forEach { dw ->
                        if (dw.word.length == 1) {
                            q.addUnique(ImeCandidate(text = dw.word, consumedLength = subRawLen))
                        }
                    }
                }
                // Pure-initial / vowel-initial leading chunks (e.g. `smf`, `wlaq`, `azwyjlq`):
                // recall prefix abbr words & first-initial single chars for partial selection.
                val isLeadAbbr = takeCount >= 2 &&
                    leadSyllables.all { it.length == 1 } &&
                    leadSyllables.any { !PinyinSegmenter.isValidSyllable(it) && PinyinSegmenter.isValidInitial(it) }
                if (isLeadAbbr) {
                    val leadAbbr = leadSyllables.joinToString("") { it[0].toString() }
                    PinyinDictIndex.lookupAbbr(leadAbbr).take(10).forEach { dw ->
                        if (!q.isFilteredPersonName(dw.word, dw.weight)) {
                            q.addUnique(ImeCandidate(text = dw.word, consumedLength = subRawLen))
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
                        q.addUnique(ImeCandidate(text = dw.word, consumedLength = subRawLen))
                    }
                }
            }
        }
        // Fallback prefix-word & single-char partial selection for pure-letter abbreviations whose
        // leading letters merged into a vowel-ended syllable (e.g. `dam` -> `da'm` still offers
        // `d'a` prefix words and `d` single chars so partial selection never dead-ends).
        if (q.clean.length >= 2 &&
            !q.rawHasApostrophe &&
            primarySyllables.any { !PinyinSegmenter.isValidSyllable(it) }
        ) {
            if (q.clean.length >= 3 &&
                q.out.none { !it.isSymbol && it.text.length >= 2 && it.consumedLength in 2 until q.rawInput.length }
            ) {
                val lead2 = q.clean.substring(0, 2)
                PinyinDictIndex.lookupAbbr(lead2).take(8).forEach { dw ->
                    if (!q.isFilteredPersonName(dw.word, dw.weight)) {
                        q.addUnique(ImeCandidate(text = dw.word, consumedLength = 2))
                    }
                }
            }
            val firstChar = q.clean[0]
            if (q.out.none { !it.isSymbol && it.text.length == 1 && it.consumedLength == 1 }) {
                val singleFallback = if (PinyinSegmenter.isValidSyllable(firstChar.toString())) {
                    PinyinDictIndex.lookupFull(firstChar.toString()).filter { it.word.length == 1 }.take(16)
                } else {
                    PinyinDictIndex.lookupInitialSingleCharsRich(firstChar, limit = 16)
                }
                singleFallback.forEach { dw ->
                    q.addUnique(ImeCandidate(text = dw.word, consumedLength = 1))
                }
            }
        }
        // Alternate leading full syllable from Lattice (e.g. "xian" -> also offer "xi" partials; "fangan" -> "fan" & "fang")
        val primaryLattice = PinyinSegmenter.buildSyllableLattice(if (q.rawHasApostrophe) q.rawInput else q.clean)
        if (primaryLattice.length >= 2) {
            val primaryFirstSyl = primarySyllables.firstOrNull().orEmpty()
            for (edge in primaryLattice.edgesFrom[0]) {
                if (edge.isFullSyllable && edge.end < primaryLattice.length && edge.text != primaryFirstSyl) {
                    val subRawLen = PinyinDisplayFormatter.lengthForFirstSyllables(q.rawInput, listOf(edge.text), 1)
                    PinyinDictIndex.lookupFull(edge.text).take(12).forEach { dw ->
                        q.addUnique(ImeCandidate(text = dw.word, consumedLength = subRawLen))
                    }
                }
            }
        }

        // 5. Incomplete syllable prefix completion (e.g. "zhon" -> "中", "中国")
        if (q.out.size < 18) {
            for ((variantCode, _) in q.typoVariants) {
                if (variantCode.length >= 2) {
                    PinyinDictIndex.lookupPrefix(variantCode, limit = 16).forEach { dw ->
                        q.addUnique(ImeCandidate(text = dw.word, consumedLength = q.rawInput.length))
                    }
                }
            }
        }

        // 6. Single consonant initial high-frequency single chars (e.g. "d" -> "的", "w" -> "我")
        if (q.clean.length == 1 && !PinyinSegmenter.isValidSyllable(q.clean)) {
            PinyinDictIndex.lookupInitialSingleChars(q.clean[0], limit = 14).forEach { dw ->
                q.addUnique(ImeCandidate(text = dw.word, consumedLength = q.rawInput.length))
            }
        }

        PinyinExtraRecall.appendAuxiliaryCandidates(
            rawInput = q.rawInput,
            clean = q.clean,
            rawInvalid = q.rawInvalid,
            settings = q.settings,
            out = q.out,
            seen = q.seen
        )

        return q.out
    }

    internal fun composeLatticeSentences(
        rawInput: String,
        settings: PadKeySettings,
        now: Long = System.currentTimeMillis(),
        beamWidth: Int = 35,
        maxResults: Int = 8,
        allowPhraseCalibration: Boolean = true,
        contextWord: String = "",
        customPersonNameSet: Set<String> = emptySet(),
        secondaryContextWord: String = ""
    ): List<Pair<String, Double>> = PinyinLatticeDecoder.composeLatticeSentences(
        rawInput = rawInput,
        settings = settings,
        now = now,
        beamWidth = beamWidth,
        maxResults = maxResults,
        allowPhraseCalibration = allowPhraseCalibration,
        contextWord = contextWord,
        customPersonNameSet = customPersonNameSet,
        secondaryContextWord = secondaryContextWord
    )

    fun recordSelectionAsync(
        rawCode: String,
        word: String,
        scope: CoroutineScope,
        database: AppDatabase,
        settings: PadKeySettings = AppPrefs.settings.value
    ) {
        val cleanCode = rawCode.lowercase().replace("'", "")
        if (cleanCode.isEmpty() || word.isEmpty()) return
        // Single-character learning is opt-in: never persist a learned single-char word when disabled.
        if (!settings.enableSingleCharLearning && word.length == 1) return
        val now = System.currentTimeMillis()
        scope.launch(Dispatchers.IO) {
            val dao = database.userWordDao()
            val existing = dao.findExact(cleanCode, word)
            if (existing != null) {
                dao.upsert(
                    existing.copy(
                        useCount = existing.useCount + 1,
                        lastUsedAt = now
                    )
                )
            } else {
                dao.upsert(
                    UserWordEntity(
                        code = cleanCode,
                        word = word,
                        weight = 20_000,
                        useCount = 1,
                        lastUsedAt = now,
                        isCustom = false
                    )
                )
            }
        }
    }

    /** Clears every learned (non-custom) word & bigram from Room plus the in-memory caches. */
    suspend fun clearAllLearnedData(database: AppDatabase) {
        clearLearnedDataInMemory()
        database.userWordDao().clearLearnedWords()
        database.userBigramDao().clearAll()
    }

    /** Fire-and-forget variant for UI handlers; clears the in-memory view immediately. */
    fun clearAllLearnedDataAsync(scope: CoroutineScope, database: AppDatabase) {
        clearLearnedDataInMemory()
        scope.launch(Dispatchers.IO) {
            database.userWordDao().clearLearnedWords()
            database.userBigramDao().clearAll()
        }
    }

    /**
     * Drops every non-custom learned word from the in-memory engine state while preserving
     * user-created custom entries ([UserWordEntity.isCustom] == true) and their code buckets.
     */
    private fun clearLearnedDataInMemory() {
        val grouped = HashMap<String, List<UserWordEntity>>(userWordsByCode.size)
        val customs = ArrayList<UserWordEntity>()
        for ((code, list) in userWordsByCode) {
            val kept = list.filter { it.isCustom }
            if (kept.isNotEmpty()) {
                grouped[code] = kept
                customs.addAll(kept)
            }
        }
        userWordsByCode = grouped
        customWordsList = customs
        PinyinBigramIndex.clearUserBigrams()
    }
}
