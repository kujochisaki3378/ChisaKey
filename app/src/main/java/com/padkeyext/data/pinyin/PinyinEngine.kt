package com.padkeyext.data.pinyin

import com.padkeyext.data.db.AppDatabase
import com.padkeyext.data.db.SymbolUsageEntity
import com.padkeyext.data.db.UserWordEntity
import com.padkeyext.data.english.EnglishDictIndex
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.symbol.RadicalDictIndex
import com.padkeyext.data.symbol.SymbolAssetsIndex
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
    val isSymbol: Boolean = false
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

    private const val LOG_CORPUS_TOTAL = 22.655
    private const val CHUNK_BOUNDARY_COST = 1.2

    @Volatile
    private var userWordsByCode: Map<String, List<UserWordEntity>> = emptyMap()

    @Volatile
    private var customWordsList: List<UserWordEntity> = emptyList()

    private fun dictChunkScore(weight: Int, penalty: Double): Double =
        ln(weight.toDouble() + 1.0) - LOG_CORPUS_TOTAL - CHUNK_BOUNDARY_COST + penalty

    private fun userChunkScore(uw: UserWordEntity, now: Long, penalty: Double): Double {
        val frecency = SymbolRepository.frecencyScore(uw.useCount, uw.lastUsedAt, now)
        return if (uw.isCustom) {
            30.0 + frecency * 2.0 + penalty
        } else {
            ln(maxOf(uw.weight, 20_000).toDouble() + 1.0) -
                LOG_CORPUS_TOTAL -
                CHUNK_BOUNDARY_COST +
                minOf(frecency * 2.5, 4.5) +
                penalty
        }
    }

    fun formatComposingDisplay(rawInput: String): ComposingDisplayInfo {
        if (rawInput.isEmpty()) return ComposingDisplayInfo("")
        if (rawInput.startsWith("u") && rawInput.length >= 2) {
            return ComposingDisplayInfo(rawInput)
        }
        val clean = rawInput.lowercase().replace("'", "")
        if (clean.isEmpty() || PinyinFuzzyCorrector.hasTripleRepeat(clean)) {
            return ComposingDisplayInfo(rawInput)
        }
        val typoVariants = PinyinFuzzyCorrector.correctRawInput(clean)
        return formatComposingDisplayInternal(rawInput, clean, typoVariants)
    }

    private fun formatComposingDisplayInternal(
        rawInput: String,
        clean: String,
        typoVariants: List<Pair<String, Double>>
    ): ComposingDisplayInfo {
        if (rawInput.isEmpty()) return ComposingDisplayInfo("")
        if (rawInput.startsWith("u") && rawInput.length >= 2) {
            return ComposingDisplayInfo(rawInput)
        }
        if (clean.isEmpty() || PinyinFuzzyCorrector.hasTripleRepeat(clean)) {
            return ComposingDisplayInfo(displayText = rawInput, correctedHint = "")
        }
        val rawSeg = PinyinSegmenter.segment(rawInput)
        val rawInvalid = PinyinSegmenter.countInvalidFragments(rawSeg)
        if (rawInvalid > 3) {
            return ComposingDisplayInfo(displayText = rawInput, correctedHint = "")
        }
        val display = rawSeg.joinToString("'")
        val trailingIncomplete = isTrailingIncompletePrefix(rawSeg)
        val isValidMixed = PinyinSegmenter.isValidMixedSegmentation(rawSeg)
        var correctedHint = ""
        if (rawInvalid > 0) {
            for ((variant, _) in typoVariants) {
                if (variant == clean) continue
                if (trailingIncomplete && PinyinDictIndex.lookupFull(variant).isEmpty()) continue
                val vSeg = PinyinSegmenter.segment(variant)
                val vInv = PinyinSegmenter.countInvalidFragments(vSeg)
                if (isValidMixed && vInv > 0) continue
                if (vInv < rawInvalid) {
                    correctedHint = vSeg.joinToString("'")
                    break
                }
            }
        }
        return ComposingDisplayInfo(displayText = display, correctedHint = correctedHint)
    }

    private fun isTrailingIncompletePrefix(rawSeg: List<String>): Boolean {
        return rawSeg.size >= 2 &&
            PinyinSegmenter.countInvalidFragments(rawSeg) == 1 &&
            !PinyinSegmenter.isValidSyllable(rawSeg.last()) &&
            PinyinSegmenter.isValidPrefix(rawSeg.last())
    }

    private fun matchMixedSyllables(
        pyField: String,
        spanSyllables: List<String>,
        settings: PadKeySettings
    ): Double? {
        if (pyField.isEmpty()) return null
        val wordSyls = pyField.split(' ')
        if (wordSyls.size != spanSyllables.size) return null
        var penalty = 0.0
        for (k in spanSyllables.indices) {
            val input = spanSyllables[k]
            val target = wordSyls[k]
            if (input == target) continue
            if (PinyinSegmenter.isValidSyllable(input)) {
                val fuzzyMatch = PinyinFuzzyCorrector.expandSyllable(input, settings)
                    .firstOrNull { it.first == target } ?: return null
                penalty += fuzzyMatch.second
            } else if (PinyinSegmenter.isValidInitial(input)) {
                val matchesInitial = target.startsWith(input) ||
                    (settings.fuzzyRetroflex && (
                        (input == "zh" && target.startsWith("z")) ||
                        (input == "ch" && target.startsWith("c")) ||
                        (input == "sh" && target.startsWith("s"))
                    )) ||
                    (settings.fuzzyInitialNLFR && (
                        (input == "n" && target.startsWith("l")) ||
                        (input == "l" && (target.startsWith("n") || target.startsWith("r"))) ||
                        (input == "r" && target.startsWith("l")) ||
                        (input == "f" && target.startsWith("h")) ||
                        (input == "h" && target.startsWith("f"))
                    ))
                if (!matchesInitial) return null
                penalty += if (input.length == 2) -0.75 else -0.85
            } else {
                return null
            }
        }
        return penalty
    }

    fun splitDisplayAtCursor(raw: String, displayText: String, cursorPos: Int): Pair<String, String> {
        val c = cursorPos.coerceIn(0, raw.length)
        if (displayText.isEmpty()) return "" to ""

        val dispIdx = if (displayText == raw) {
            c.coerceIn(0, displayText.length)
        } else {
            var rawIdx = 0
            var dIdx = 0
            while (rawIdx < c && dIdx < displayText.length) {
                val rc = raw[rawIdx].lowercaseChar()
                val dc = displayText[dIdx].lowercaseChar()
                if (rc == dc) {
                    rawIdx++
                    dIdx++
                } else if (dc == '\'' && rc != '\'') {
                    dIdx++
                } else if (rc == '\'' && dc != '\'') {
                    rawIdx++
                } else {
                    rawIdx++
                    dIdx++
                }
            }
            dIdx
        }

        val maxLen = 26
        if (displayText.length <= maxLen) {
            return displayText.substring(0, dispIdx) to displayText.substring(dispIdx)
        }

        val half = maxLen / 2
        val winStart = (dispIdx - half).coerceIn(0, displayText.length - maxLen)
        val winEnd = winStart + maxLen
        val prefixEllipsis = if (winStart > 0) "…" else ""
        val suffixEllipsis = if (winEnd < displayText.length) "…" else ""
        val before = prefixEllipsis + displayText.substring(winStart, dispIdx)
        val after = displayText.substring(dispIdx, winEnd) + suffixEllipsis
        return before to after
    }

    fun updateUserWords(words: List<UserWordEntity>) {
        val grouped = HashMap<String, MutableList<UserWordEntity>>()
        val customOnly = ArrayList<UserWordEntity>()
        for (w in words) {
            grouped.getOrPut(w.code) { ArrayList(2) }.add(w)
            if (w.isCustom) customOnly.add(w)
        }
        userWordsByCode = grouped
        customWordsList = customOnly
    }

    fun learnedPinyinCodes(): Set<String> = userWordsByCode.keys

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
        settings: PadKeySettings
    ): String {
        if (clean.isEmpty() || PinyinFuzzyCorrector.hasTripleRepeat(clean)) return ""
        val rawSeg = PinyinSegmenter.segment(clean)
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

    private val urlTriggerPrefixes = setOf(
        "www", "http", "https", "ftp", "mail", "api", "docs", "github", "localhost", "m"
    )

    fun isUrlOrEmailRaw(raw: String): Boolean {
        return raw.contains('@') || raw.contains('.') || raw.contains("://")
    }

    fun isUrlTriggerPrefix(raw: String): Boolean {
        if (raw.isEmpty()) return false
        if (isUrlOrEmailRaw(raw) || raw.any { it.isDigit() }) return true
        return raw.lowercase() in urlTriggerPrefixes
    }

    fun nextSyllableCursor(raw: String, cursor: Int, forward: Boolean): Int {
        if (raw.isEmpty()) return 0
        val c = cursor.coerceIn(0, raw.length)
        val clean = raw.lowercase().replace("'", "")
        val segments = PinyinSegmenter.segment(clean)
        val boundaries = ArrayList<Int>(segments.size + 1)
        boundaries.add(0)
        var targetClean = 0
        for (seg in segments) {
            targetClean += seg.length
            var cleanSeen = 0
            var rawPos = raw.length
            for (i in raw.indices) {
                if (raw[i] != '\'') cleanSeen++
                if (cleanSeen >= targetClean) {
                    rawPos = i + 1
                    while (rawPos < raw.length && raw[rawPos] == '\'') rawPos++
                    break
                }
            }
            if (boundaries.last() != rawPos) boundaries.add(rawPos)
        }
        if (boundaries.last() != raw.length) boundaries.add(raw.length)

        return if (forward) {
            boundaries.firstOrNull { it > c } ?: 0
        } else {
            boundaries.lastOrNull { it < c } ?: 0
        }
    }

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
        now: Long = System.currentTimeMillis()
    ): PinyinQueryResult {
        if (rawInput.isEmpty()) {
            return PinyinQueryResult(emptyList(), ComposingDisplayInfo(""), "")
        }
        if (rawInput.startsWith("v", ignoreCase = true)) {
            return VModeEngine.query(rawInput, symbolUsage, now)
        }
        if (isUrlOrEmailRaw(rawInput)) {
            val cand = ImeCandidate(text = rawInput, annotation = "直出", consumedLength = rawInput.length)
            return PinyinQueryResult(listOf(cand), ComposingDisplayInfo(rawInput), "")
        }
        if (rawInput.startsWith("u") && rawInput.length >= 2) {
            val candidates = queryRadicalCandidates(rawInput, symbolUsage, now)
            return PinyinQueryResult(candidates, ComposingDisplayInfo(rawInput), "")
        }
        val clean = rawInput.lowercase().replace("'", "")
        if (clean.isEmpty()) {
            return PinyinQueryResult(emptyList(), ComposingDisplayInfo(rawInput), "")
        }
        val typoVariants = PinyinFuzzyCorrector.correctRawInput(clean)
        val candidates = queryCandidatesInternal(rawInput, clean, typoVariants, settings, now)
        val displayInfo = formatComposingDisplayInternal(rawInput, clean, typoVariants)
        val cloudQuery = bestCloudQueryInternal(clean, typoVariants, settings)
        return PinyinQueryResult(candidates, displayInfo, cloudQuery)
    }

    fun queryCandidates(
        rawInput: String,
        symbolUsage: Map<String, SymbolUsageEntity>,
        settings: PadKeySettings = AppPrefs.settings.value,
        now: Long = System.currentTimeMillis()
    ): List<ImeCandidate> {
        if (rawInput.isEmpty()) return emptyList()
        if (rawInput.startsWith("v", ignoreCase = true)) {
            return VModeEngine.query(rawInput, symbolUsage, now).candidates
        }
        if (isUrlOrEmailRaw(rawInput)) {
            return listOf(ImeCandidate(text = rawInput, annotation = "直出", consumedLength = rawInput.length))
        }
        if (rawInput.startsWith("u") && rawInput.length >= 2) {
            return queryRadicalCandidates(rawInput, symbolUsage, now)
        }
        val clean = rawInput.lowercase().replace("'", "")
        if (clean.isEmpty()) return emptyList()
        val typoVariants = PinyinFuzzyCorrector.correctRawInput(clean)
        return queryCandidatesInternal(rawInput, clean, typoVariants, settings, now)
    }

    private fun queryRadicalCandidates(
        rawInput: String,
        symbolUsage: Map<String, SymbolUsageEntity>,
        now: Long
    ): List<ImeCandidate> {
        val radicalQuery = rawInput.substring(1)
        val entries = RadicalDictIndex.search(radicalQuery, symbolUsage, now, maxResults = 36)
        return entries.map { entry ->
            val ann = if (entry.pinyin.isNotEmpty()) "${entry.pinyin}·${entry.name}" else entry.name
            ImeCandidate(
                text = entry.symbol,
                annotation = ann,
                consumedLength = rawInput.length,
                isRadical = true
            )
        }
    }

    private fun queryCandidatesInternal(
        rawInput: String,
        clean: String,
        typoVariants: List<Pair<String, Double>>,
        settings: PadKeySettings,
        now: Long
    ): List<ImeCandidate> {
        if (clean.length > 36 || PinyinFuzzyCorrector.hasTripleRepeat(clean)) {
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

        val scoredFull = ArrayList<Pair<ImeCandidate, Double>>(32)
        val seen = HashSet<String>(64)
        val out = ArrayList<ImeCandidate>(54)

        fun addUnique(candidate: ImeCandidate) {
            if (out.size >= 160) return
            if (seen.add(candidate.text)) out.add(candidate)
        }

        // 1. Custom words exact & prefix matches first
        for ((variantCode, typoPenalty) in typoVariants) {
            userWordsByCode[variantCode]?.forEach { uw ->
                val score = userChunkScore(uw, now, typoPenalty)
                scoredFull.add(
                    ImeCandidate(
                        text = uw.word,
                        annotation = if (uw.isCustom) "自定" else "",
                        consumedLength = rawInput.length,
                        isFromUserDict = true
                    ) to score
                )
            }
        }

        if (clean.length >= 2) {
            customWordsList.asSequence()
                .filter { it.code.startsWith(clean) && it.code != clean }
                .take(4)
                .forEach { uw ->
                    scoredFull.add(
                        ImeCandidate(
                            text = uw.word,
                            annotation = "自定·${uw.code}",
                            consumedLength = rawInput.length,
                            isFromUserDict = true
                        ) to 25.0
                    )
                }
        }

        // 2. Fuzzy full-phrase + Mixed full/initial + Fuzzy Lattice DP sentence across typo variants
        val rawSeg = PinyinSegmenter.segment(clean)
        val trailingIncomplete = isTrailingIncompletePrefix(rawSeg)
        val isValidMixed = PinyinSegmenter.isValidMixedSegmentation(rawSeg)
        val segmentedVariants = typoVariants.map { (variantCode, typoPenalty) ->
            val syllables = PinyinSegmenter.segment(variantCode)
            val inv = PinyinSegmenter.countInvalidFragments(syllables)
            Pair(variantCode to typoPenalty, syllables to inv)
        }
        val minInvalid = segmentedVariants.minOfOrNull { it.second.second } ?: 0

        for ((vcAndPenalty, sylAndInv) in segmentedVariants) {
            val (variantCode, typoPenalty) = vcAndPenalty
            val (syllables, inv) = sylAndInv
            val isMutated = variantCode != clean
            if (isValidMixed && isMutated && inv > 0) continue
            if (isMutated && inv > minInvalid + 1) continue

            if (syllables.size in 1..4) {
                val fuzzyCombos = PinyinFuzzyCorrector.expandChunkCodes(syllables, settings, maxCombos = 20)
                for ((fuzzyCode, fuzzyPenalty) in fuzzyCombos) {
                    val totalPenalty = typoPenalty + fuzzyPenalty
                    userWordsByCode[fuzzyCode]?.forEach { uw ->
                        val sc = userChunkScore(uw, now, totalPenalty)
                        scoredFull.add(
                            ImeCandidate(
                                text = uw.word,
                                annotation = if (uw.isCustom) "自定" else "",
                                consumedLength = rawInput.length,
                                isFromUserDict = true
                            ) to sc
                        )
                    }
                    val fullTakeLimit = when {
                        syllables.size == 1 && fuzzyCode == variantCode && !isMutated -> 150
                        fuzzyCode == variantCode && !isMutated -> 32
                        else -> 20
                    }
                    PinyinDictIndex.lookupFull(fuzzyCode).take(fullTakeLimit).forEach { dw ->
                        val sc = dictChunkScore(dw.weight, totalPenalty)
                        scoredFull.add(
                            ImeCandidate(
                                text = dw.word,
                                consumedLength = rawInput.length
                            ) to sc
                        )
                    }
                }
            }

            if (syllables.size in 2..4 && syllables.any { !PinyinSegmenter.isValidSyllable(it) && PinyinSegmenter.isValidInitial(it) }) {
                val spanAbbr = buildString(syllables.size) { syllables.forEach { append(it[0]) } }
                PinyinDictIndex.lookupAbbr(spanAbbr).forEach { dw ->
                    val mixPenalty = matchMixedSyllables(dw.pyField, syllables, settings)
                    if (mixPenalty != null) {
                        val sc = dictChunkScore(dw.weight, typoPenalty + mixPenalty)
                        scoredFull.add(
                            ImeCandidate(
                                text = dw.word,
                                consumedLength = rawInput.length
                            ) to sc
                        )
                    }
                }
            }

            if (syllables.size >= 2 && !((trailingIncomplete || isValidMixed) && isMutated)) {
                composeFuzzySentence(syllables, settings, now)?.let { (sentence, dpScore) ->
                    scoredFull.add(
                        ImeCandidate(
                            text = sentence,
                            consumedLength = rawInput.length
                        ) to (dpScore + typoPenalty - 0.1)
                    )
                }
            }
        }

        // Rank full-length candidates by combined negative log-probability score
        scoredFull.sortByDescending { it.second }
        for ((cand, _) in scoredFull) {
            addUnique(cand)
        }

        // 3. Initial-letter abbreviations (e.g. "zg" -> "中国")
        if (clean.length in 2..6) {
            PinyinDictIndex.lookupAbbr(clean).forEach { dw ->
                addUnique(ImeCandidate(text = dw.word, consumedLength = rawInput.length))
            }
        }

        // 4. Leading syllable prefix chunks (with fuzzy expansion so partial selection always works)
        val topVariantCode = typoVariants.firstOrNull()?.first ?: clean
        val topVariantInv = PinyinSegmenter.countInvalidFragments(PinyinSegmenter.segment(topVariantCode))
        val primaryVariant = when {
            trailingIncomplete && scoredFull.isEmpty() -> clean
            isValidMixed && topVariantCode != clean && topVariantInv > 0 -> clean
            else -> topVariantCode
        }
        val primarySyllables = PinyinSegmenter.segment(primaryVariant)
        if (primarySyllables.size >= 2) {
            for (takeCount in minOf(4, primarySyllables.size - 1) downTo 1) {
                val subRawLen = lengthForFirstSyllables(rawInput, primarySyllables, takeCount)
                val leadSyllables = primarySyllables.take(takeCount)
                val leadCombos = PinyinFuzzyCorrector.expandChunkCodes(leadSyllables, settings, maxCombos = 8)
                for ((subCode, _) in leadCombos) {
                    userWordsByCode[subCode]?.take(3)?.forEach { uw ->
                        addUnique(
                            ImeCandidate(
                                text = uw.word,
                                consumedLength = subRawLen,
                                isFromUserDict = true
                            )
                        )
                    }
                    val leadLimit = if (takeCount == 1 && subCode == leadSyllables[0]) 60 else 10
                    PinyinDictIndex.lookupFull(subCode).take(leadLimit).forEach { dw ->
                        addUnique(ImeCandidate(text = dw.word, consumedLength = subRawLen))
                    }
                }
            }
        }

        // 5. Incomplete syllable prefix completion (e.g. "zhon" -> "中", "中国")
        if (out.size < 18) {
            for ((variantCode, _) in typoVariants) {
                if (variantCode.length >= 2) {
                    PinyinDictIndex.lookupPrefix(variantCode, limit = 16).forEach { dw ->
                        addUnique(ImeCandidate(text = dw.word, consumedLength = rawInput.length))
                    }
                }
            }
        }

        // 6. Single consonant initial high-frequency single chars (e.g. "d" -> "的", "w" -> "我")
        if (clean.length == 1 && !PinyinSegmenter.isValidSyllable(clean)) {
            PinyinDictIndex.lookupInitialSingleChars(clean[0], limit = 14).forEach { dw ->
                addUnique(ImeCandidate(text = dw.word, consumedLength = rawInput.length))
            }
        }

        // 7. Bilingual bonus: valid English word typed in Chinese mode as secondary candidate
        if (clean.length >= 3 && EnglishDictIndex.isExactWord(clean)) {
            addUnique(ImeCandidate(text = clean, consumedLength = rawInput.length))
        }

        // 8. Direct non-v math / physics / Greek / unit symbol association
        val directSymbols = SymbolRepository.matchDirectSymbols(clean, englishMode = false)
        if (directSymbols.isNotEmpty()) {
            val isNonChineseToken = PinyinSegmenter.countInvalidFragments(rawSeg) > 0
            var insertIdx = if (isNonChineseToken) 0 else minOf(2, out.size)
            for (sym in directSymbols.take(2)) {
                if (seen.add(sym.symbol)) {
                    out.add(
                        insertIdx,
                        ImeCandidate(
                            text = sym.symbol,
                            commitText = sym.symbol,
                            annotation = sym.name,
                            consumedLength = rawInput.length,
                            isSymbol = true
                        )
                    )
                    insertIdx++
                }
            }
            if (out.size > 160) {
                out.subList(160, out.size).clear()
            }
        }

        // 9. Optional Pinyin -> Emoji secondary association (placed after top candidates)
        if (settings.enablePinyinEmoji && clean.length >= 2) {
            SymbolAssetsIndex.matchEmojiForPinyin(clean)?.let { emojiEntry ->
                if (seen.add(emojiEntry.symbol)) {
                    val insertIdx = minOf(4, out.size)
                    out.add(
                        insertIdx,
                        ImeCandidate(
                            text = emojiEntry.symbol,
                            commitText = emojiEntry.symbol,
                            consumedLength = rawInput.length,
                            isSymbol = true
                        )
                    )
                }
            }
        }

        return out
    }

    private fun composeFuzzySentence(
        syllables: List<String>,
        settings: PadKeySettings,
        now: Long
    ): Pair<String, Double>? {
        val n = syllables.size
        val dpScore = DoubleArray(n + 1) { Double.NEGATIVE_INFINITY }
        val prevIdx = IntArray(n + 1) { -1 }
        val bestChunk = arrayOfNulls<String>(n + 1)
        dpScore[0] = 0.0

        for (i in 0 until n) {
            if (dpScore[i] == Double.NEGATIVE_INFINITY) continue
            val maxLen = minOf(4, n - i)
            for (len in 1..maxLen) {
                val spanSyllables = syllables.subList(i, i + len)
                val combos = PinyinFuzzyCorrector.expandChunkCodes(spanSyllables, settings, maxCombos = 16)

                var bestWord: String? = null
                var bestChunkScore = Double.NEGATIVE_INFINITY

                for ((code, fuzzyPenalty) in combos) {
                    userWordsByCode[code]?.forEach { uw ->
                        val sc = userChunkScore(uw, now, fuzzyPenalty)
                        if (sc > bestChunkScore) {
                            bestChunkScore = sc
                            bestWord = uw.word
                        }
                    }
                    val topDict = PinyinDictIndex.lookupFull(code).firstOrNull()
                    if (topDict != null) {
                        val sc = dictChunkScore(topDict.weight, fuzzyPenalty)
                        if (sc > bestChunkScore) {
                            bestChunkScore = sc
                            bestWord = topDict.word
                        }
                    }
                }

                if (len in 2..4 && spanSyllables.any { !PinyinSegmenter.isValidSyllable(it) && PinyinSegmenter.isValidInitial(it) }) {
                    val spanAbbr = buildString(len) { spanSyllables.forEach { append(it[0]) } }
                    PinyinDictIndex.lookupAbbr(spanAbbr).forEach { dw ->
                        val mixPenalty = matchMixedSyllables(dw.pyField, spanSyllables, settings)
                        if (mixPenalty != null) {
                            val sc = dictChunkScore(dw.weight, mixPenalty)
                            if (sc > bestChunkScore) {
                                bestChunkScore = sc
                                bestWord = dw.word
                            }
                        }
                    }
                }

                if (len == 1 && bestWord == null &&
                    !PinyinSegmenter.isValidSyllable(spanSyllables[0]) &&
                    spanSyllables[0].length == 1 &&
                    PinyinSegmenter.isValidInitial(spanSyllables[0])
                ) {
                    val topInitChar = PinyinDictIndex.lookupInitialSingleChars(spanSyllables[0][0], limit = 1).firstOrNull()
                    if (topInitChar != null) {
                        val sc = dictChunkScore(topInitChar.weight, -2.5)
                        if (sc > bestChunkScore) {
                            bestChunkScore = sc
                            bestWord = topInitChar.word
                        }
                    }
                }

                if (bestWord == null) continue
                val next = i + len
                val total = dpScore[i] + bestChunkScore
                if (total > dpScore[next]) {
                    dpScore[next] = total
                    prevIdx[next] = i
                    bestChunk[next] = bestWord
                }
            }
        }

        if (dpScore[n] == Double.NEGATIVE_INFINITY) return null
        val parts = ArrayList<String>()
        var cur = n
        while (cur > 0) {
            val chunk = bestChunk[cur] ?: return null
            parts.add(chunk)
            cur = prevIdx[cur]
        }
        parts.reverse()
        return parts.joinToString("") to dpScore[n]
    }

    private fun lengthForFirstSyllables(raw: String, syllables: List<String>, takeCount: Int): Int {
        val targetLetters = syllables.take(takeCount).sumOf { it.length }
        var seenLetters = 0
        for (idx in raw.indices) {
            if (raw[idx] != '\'') {
                seenLetters++
                if (seenLetters >= targetLetters) {
                    var end = idx + 1
                    while (end < raw.length && raw[end] == '\'') end++
                    return end
                }
            }
        }
        return raw.length
    }

    fun recordSelectionAsync(
        rawCode: String,
        word: String,
        scope: CoroutineScope,
        database: AppDatabase
    ) {
        val cleanCode = rawCode.lowercase().replace("'", "")
        if (cleanCode.isEmpty() || word.isEmpty()) return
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
}
