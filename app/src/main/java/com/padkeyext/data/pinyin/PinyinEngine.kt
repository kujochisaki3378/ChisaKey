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
    private const val LATTICE_BEAM_WIDTH = 35
    private const val LATTICE_MAX_SPAN_CANDS = 6
    private const val LATTICE_MAX_SENTENCE_RESULTS = 8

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
    }

    fun clearBackspaceDemotion(rawCode: String, word: String) {
        val clean = rawCode.lowercase().replace("'", "")
        synchronized(demotionLock) {
            if (clean.isNotEmpty() && sessionDemotions[clean]?.first == word) {
                sessionDemotions.remove(clean)
            }
            sessionDemotedWords.remove(word)
        }
    }

    internal fun clearAllDemotionsForTest() {
        synchronized(demotionLock) {
            sessionDemotions.clear()
            sessionDemotedWords.clear()
        }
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
    ): ComposingDisplayInfo {
        if (rawInput.isEmpty()) return ComposingDisplayInfo("")
        if (rawInput.startsWith("u") && rawInput.length >= 2) {
            return formatRadicalComposingDisplay(rawInput)
        }
        val clean = rawInput.lowercase().replace("'", "")
        if (clean.isEmpty() || PinyinFuzzyCorrector.hasTripleRepeat(clean)) {
            return ComposingDisplayInfo(rawInput)
        }
        val typoVariants = if (settings.enablePinyinTypoCorrection) {
            PinyinFuzzyCorrector.correctRawInput(clean)
        } else {
            listOf(clean to 0.0)
        }
        return formatComposingDisplayInternal(rawInput, clean, typoVariants)
    }

    private fun formatComposingDisplayInternal(
        rawInput: String,
        clean: String,
        typoVariants: List<Pair<String, Double>>,
        precomputedRawSeg: List<String>? = null,
        precomputedRawInvalid: Int = -1
    ): ComposingDisplayInfo {
        if (rawInput.isEmpty()) return ComposingDisplayInfo("")
        if (rawInput.startsWith("u") && rawInput.length >= 2) {
            return formatRadicalComposingDisplay(rawInput)
        }
        if (clean.isEmpty() || PinyinFuzzyCorrector.hasTripleRepeat(clean)) {
            return ComposingDisplayInfo(displayText = rawInput, correctedHint = "")
        }
        val rawSeg = precomputedRawSeg ?: PinyinSegmenter.segment(rawInput)
        val rawInvalid = if (precomputedRawInvalid >= 0) {
            precomputedRawInvalid
        } else {
            PinyinSegmenter.countInvalidFragments(rawSeg)
        }
        if (rawInvalid > 3) {
            return ComposingDisplayInfo(displayText = rawInput, correctedHint = "")
        }
        val display = rawSeg.joinToString("'")
        val trailingIncomplete = isTrailingIncompletePrefix(rawSeg)
        val isValidMixed = PinyinSegmenter.isValidMixedSegmentation(rawSeg)
        var correctedHint = ""
        // A genuinely valid mixed (initial/full pinyin) segmentation with NO invalid fragments is
        // intentional user input: never emit a typo-correction hint for a mutated variant there.
        // When the mixed segmentation still contains invalid fragments (e.g. a typo like `zhneg`),
        // the hint is useful and must be shown.
        val intentionalMixed = isValidMixed && rawInvalid == 0
        if (rawInvalid > 0 && !intentionalMixed) {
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

    private fun expandFuzzyAbbrs(
        spanSyllables: List<String>,
        settings: PadKeySettings,
        maxKeys: Int = 4
    ): List<String> {
        val base = buildString(spanSyllables.size) { spanSyllables.forEach { append(it[0]) } }
        if (!settings.fuzzyInitialNLFR) return listOf(base)
        val nLEnabled = settings.isFuzzyPairEnabled("n_l")
        val rLEnabled = settings.isFuzzyPairEnabled("r_l")
        val fhEnabled = settings.isFuzzyPairEnabled("f_h")
        var acc = listOf("")
        for (syl in spanSyllables) {
            val c = syl[0]
            val alts: String = when (c) {
                'n' -> if (nLEnabled) "nl" else "n"
                'l' -> buildString {
                    append('l')
                    if (nLEnabled) append('n')
                    if (rLEnabled) append('r')
                }
                'r' -> if (rLEnabled) "rl" else "r"
                'f' -> if (fhEnabled) "fh" else "f"
                'h' -> if (fhEnabled) "hf" else "h"
                else -> c.toString()
            }
            val next = ArrayList<String>(minOf(maxKeys, acc.size * alts.length))
            for (prefix in acc) {
                for (a in alts) {
                    next.add(prefix + a)
                    if (next.size >= maxKeys) break
                }
                if (next.size >= maxKeys) break
            }
            acc = next
        }
        return acc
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
                val exactInitial = target.startsWith(input)
                if (exactInitial) {
                    penalty += if (input.length == 2) -0.75 else -0.85
                } else {
                    val retroflexFuzzy = settings.fuzzyRetroflex && (
                        (input == "zh" && target.startsWith("z") && settings.isFuzzyPairEnabled("z_zh")) ||
                            (input == "ch" && target.startsWith("c") && settings.isFuzzyPairEnabled("c_ch")) ||
                            (input == "sh" && target.startsWith("s") && settings.isFuzzyPairEnabled("s_sh")) ||
                            (input == "z" && target.startsWith("zh") && settings.isFuzzyPairEnabled("z_zh")) ||
                            (input == "c" && target.startsWith("ch") && settings.isFuzzyPairEnabled("c_ch")) ||
                            (input == "s" && target.startsWith("sh") && settings.isFuzzyPairEnabled("s_sh"))
                        )
                    val southernFuzzy = settings.fuzzyInitialNLFR && (
                        (input == "n" && target.startsWith("l") && settings.isFuzzyPairEnabled("n_l")) ||
                            (input == "l" && target.startsWith("n") && settings.isFuzzyPairEnabled("n_l")) ||
                            (input == "l" && target.startsWith("r") && settings.isFuzzyPairEnabled("r_l")) ||
                            (input == "r" && target.startsWith("l") && settings.isFuzzyPairEnabled("r_l")) ||
                            (input == "f" && target.startsWith("h") && settings.isFuzzyPairEnabled("f_h")) ||
                            (input == "h" && target.startsWith("f") && settings.isFuzzyPairEnabled("f_h"))
                        )
                    if (!retroflexFuzzy && !southernFuzzy) return null
                    // Strong acoustic-channel cost for fuzzy initial substitution so exact initials always win
                    penalty += (if (input.length == 2) -0.75 else -0.85) - 6.60
                }
            } else {
                return null
            }
        }
        return penalty
    }

    fun splitDisplayAtCursor(
        raw: String,
        displayText: String,
        cursorPos: Int,
        shuangpinScheme: ShuangpinScheme = ShuangpinScheme.OFF,
        shuangpinShowRawKeys: Boolean = false
    ): Pair<String, String> {
        val c = cursorPos.coerceIn(0, raw.length)
        if (displayText.isEmpty()) return "" to ""

        val dispIdx = when {
            c <= 0 -> 0
            c >= raw.length -> displayText.length
            displayText == raw -> c.coerceIn(0, displayText.length)
            shuangpinScheme != ShuangpinScheme.OFF -> {
                val expected = ShuangpinEngine.decode(raw, shuangpinScheme)
                val targetDisplay = if (shuangpinShowRawKeys) expected.rawKeyDisplay else expected.displayPinyin
                if (displayText == targetDisplay) {
                    ShuangpinEngine.mapRawCursorToDisplay(
                        rawInput = raw,
                        rawCursor = c,
                        scheme = shuangpinScheme,
                        showRawKeys = shuangpinShowRawKeys
                    ).coerceIn(0, displayText.length)
                } else {
                    c.coerceIn(0, displayText.length)
                }
            }
            else -> {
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

    fun nextSyllableCursor(
        raw: String,
        cursor: Int,
        forward: Boolean,
        shuangpinScheme: ShuangpinScheme = ShuangpinScheme.OFF
    ): Int {
        if (raw.isEmpty()) return 0
        val c = cursor.coerceIn(0, raw.length)
        val boundaries = ArrayList<Int>()
        boundaries.add(0)
        if (shuangpinScheme != ShuangpinScheme.OFF) {
            val sp = ShuangpinEngine.decode(raw, shuangpinScheme)
            for (span in sp.spans) {
                var rawPos = span.rawEnd
                while (rawPos < raw.length && raw[rawPos] == '\'') rawPos++
                if (boundaries.last() != rawPos) boundaries.add(rawPos)
            }
        } else {
            val clean = raw.lowercase().replace("'", "")
            val segments = PinyinSegmenter.segment(clean)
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
            val cand = ImeCandidate(text = rawInput, annotation = "直出", consumedLength = rawInput.length)
            return PinyinQueryResult(listOf(cand), ComposingDisplayInfo(rawInput), "")
        }
        if (!isShuangpin && rawInput.startsWith("u") && rawInput.length >= 2) {
            val candidates = queryRadicalCandidates(rawInput, symbolUsage, now, settings)
            return PinyinQueryResult(candidates, formatRadicalComposingDisplay(rawInput), "")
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
        val displayInfo = formatComposingDisplayInternal(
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
            return listOf(ImeCandidate(text = rawInput, annotation = "直出", consumedLength = rawInput.length))
        }
        if (rawInput.startsWith("u") && rawInput.length >= 2) {
            return queryRadicalCandidates(rawInput, symbolUsage, now, settings)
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
    ): List<ImeCandidate> {
        val out = ArrayList<ImeCandidate>(limit)
        val seen = HashSet<String>(limit * 2)
        val ctx = PinyinBigramIndex.extractContextWord(textBeforeCursor)

        // 1. Multi-char phrase & segmented replacement candidates (replaceBeforeCount = remaining chars of recentWord)
        if (recentWord.length >= 2 && recentPinyinCode.isNotEmpty() && recentWord.last() == deletedChar) {
            val remainingPrefix = recentWord.dropLast(1)
            val remainingLen = remainingPrefix.length
            val prefixStillPresent = textBeforeCursor != null && textBeforeCursor.endsWith(remainingPrefix)
            if (prefixStillPresent) {
                val cleanCode = recentPinyinCode.lowercase().replace("'", "")
                val multiCands = queryAll(
                    rawInput = cleanCode,
                    symbolUsage = emptyMap(),
                    settings = settings,
                    contextBeforeCursor = textBeforeCursor.subSequence(0, (textBeforeCursor.length - remainingLen).coerceAtLeast(0))
                ).candidates

                // Whole-word replacements with the same pinyin (excluding the word user just started deleting)
                for (cand in multiCands) {
                    if (out.size >= (limit * 2) / 3) break
                    if (cand.commitText.length >= 2 && cand.commitText != recentWord && seen.add(cand.commitText)) {
                        out.add(
                            ImeCandidate(
                                text = cand.commitText,
                                commitText = cand.commitText,
                                consumedLength = 0,
                                replaceBeforeCount = remainingLen
                            )
                        )
                    }
                }

                // Segmented prefix alternatives for 3+ char words (e.g., last 2 chars or first 2 chars)
                if (recentWord.length >= 3) {
                    val segs = PinyinSegmenter.segment(cleanCode)
                    if (segs.size == recentWord.length) {
                        val tailCode = segs.takeLast(2).joinToString("")
                        val tailWord = recentWord.takeLast(2)
                        for (dw in PinyinDictIndex.lookupFull(tailCode).take(6)) {
                            if (out.size >= limit - 4) break
                            if (dw.word != tailWord && dw.word.length == 2 && seen.add(dw.word)) {
                                out.add(
                                    ImeCandidate(
                                        text = dw.word,
                                        commitText = dw.word,
                                        consumedLength = 0,
                                        replaceBeforeCount = 1
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        // 1b. Incomplete-spelling single-char replacement (e.g. typed `d` -> picked `的`, deleted under CANDIDATES_ONLY)
        if (recentWord.length == 1 && recentPinyinCode.isNotEmpty() && recentWord[0] == deletedChar) {
            val cleanCode = recentPinyinCode.lowercase().replace("'", "")
            val initPool = when {
                cleanCode.length == 1 && cleanCode[0] in 'a'..'z' ->
                    PinyinDictIndex.lookupInitialSingleChars(cleanCode[0], limit = limit * 2)
                cleanCode.length in 2..5 && !PinyinSegmenter.isValidSyllable(cleanCode) ->
                    PinyinDictIndex.lookupPrefix(cleanCode, limit = limit * 2).filter { it.word.length == 1 }
                else -> emptyList()
            }
            if (initPool.isNotEmpty()) {
                val rankedInit = initPool
                    .filter { it.word != deletedChar.toString() }
                    .map { dw ->
                        val base = ln(dw.weight.toDouble() + 1.0)
                        val bg = if (ctx.isNotEmpty()) PinyinBigramIndex.bigramBonus(ctx, dw.word) * 1.45 else 0.0
                        dw to (base + bg)
                    }
                    .sortedByDescending { it.second }
                for ((dw, _) in rankedInit) {
                    if (out.size >= (limit * 2) / 3) break
                    if (seen.add(dw.word)) {
                        out.add(
                            ImeCandidate(
                                text = dw.word,
                                commitText = dw.word,
                                consumedLength = 0,
                                replaceBeforeCount = 0
                            )
                        )
                    }
                }
            }
        }

        // 2. Single-char homophone replacements (appended directly at cursor, replaceBeforeCount = 0)
        val homophones = PinyinDictIndex.lookupHomophonesForChar(deletedChar, excludeSelf = true, limit = limit * 2)
        if (homophones.isNotEmpty()) {
            val ranked = homophones.map { dw ->
                val base = ln(dw.weight.toDouble() + 1.0)
                val bg = if (ctx.isNotEmpty()) PinyinBigramIndex.bigramBonus(ctx, dw.word) * 1.45 else 0.0
                dw to (base + bg)
            }.sortedByDescending { it.second }
            for ((dw, _) in ranked) {
                if (out.size >= limit) break
                if (seen.add(dw.word)) {
                    out.add(
                        ImeCandidate(
                            text = dw.word,
                            commitText = dw.word,
                            consumedLength = 0,
                            replaceBeforeCount = 0
                        )
                    )
                }
            }
        }
        return out
    }

    /**
     * Generates offline next-word predictions from the mmap Bigram table & live user transitions
     * right after committing a word or when idle with Chinese context before the cursor.
     */
    fun queryNextWordPredictions(
        contextText: CharSequence?,
        limit: Int = 14
    ): List<ImeCandidate> {
        val ctx = PinyinBigramIndex.extractContextWord(contextText)
        if (ctx.isEmpty()) return emptyList()
        val words = PinyinBigramIndex.predictNextWords(ctx, limit = limit)
        return words.map { w ->
            ImeCandidate(
                text = w,
                commitText = w,
                consumedLength = 0
            )
        }
    }

    private fun formatRadicalComposingDisplay(rawInput: String): ComposingDisplayInfo {
        val q = rawInput.substring(1)
        val combined = RadicalDictIndex.parseCombinedQuery(q)
        val hint = if (combined != null) {
            if (combined.pinyinPart.isNotEmpty()) {
                "部件 ${combined.radicalPart} · 音 ${combined.pinyinPart}"
            } else {
                "部件 ${combined.radicalPart} · 输读音"
            }
        } else {
            ""
        }
        return ComposingDisplayInfo(displayText = rawInput, correctedHint = hint)
    }

    private fun queryRadicalCandidates(
        rawInput: String,
        symbolUsage: Map<String, SymbolUsageEntity>,
        now: Long,
        settings: PadKeySettings = AppPrefs.settings.value
    ): List<ImeCandidate> {
        val radicalQuery = rawInput.substring(1)
        val entries = RadicalDictIndex.search(
            query = radicalQuery,
            usageMap = symbolUsage,
            now = now,
            maxResults = 36,
            settings = settings
        )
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
        val trailingIncomplete: Boolean = isTrailingIncompletePrefix(rawSeg)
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
                val matchKind = matchWordToInputPrefix(pw, q.clean)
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

    private fun recallSingleCharAndAbbrCandidates(q: CandidateQueryContext) {
        // L1 Single-consonant initial lookup inside unified scoring pool (e.g. `s` -> `是`, `d` -> `的`)
        // Ensures exact single-char initials compete fairly on the same log-prob ruler with Bigram context!
        if (q.clean.length == 1 && !PinyinSegmenter.isValidSyllable(q.clean)) {
            PinyinDictIndex.lookupInitialSingleCharsRich(q.clean[0], limit = 120).forEach { dw ->
                val ctxBg = if (q.contextWord.isNotEmpty()) {
                    PinyinBigramIndex.contextualBigramBonus(q.contextWord, q.secondaryContextWord, dw.word) * 1.40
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
                        PinyinBigramIndex.contextualBigramBonus(q.contextWord, q.secondaryContextWord, dw.word) * 1.35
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
                        PinyinBigramIndex.contextualBigramBonus(q.contextWord, q.secondaryContextWord, dw.word) * 1.25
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
                    PinyinBigramIndex.contextualBigramBonus(q.contextWord, q.secondaryContextWord, extWord) * 1.25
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
                    PinyinBigramIndex.contextualBigramBonus(q.contextWord, q.secondaryContextWord, extWord) * 1.20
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
                                PinyinBigramIndex.contextualBigramBonus(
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
                            PinyinBigramIndex.contextualBigramBonus(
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
                for (spanAbbr in expandFuzzyAbbrs(syllables, q.settings)) {
                    PinyinDictIndex.lookupAbbr(spanAbbr).forEach { dw ->
                        if (q.isFilteredPersonName(dw.word, dw.weight)) return@forEach
                        val mixPenalty = matchMixedSyllables(dw.pyField, syllables, q.settings)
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
                    beamWidth = LATTICE_BEAM_WIDTH,
                    maxResults = if (!isMutated) LATTICE_MAX_SENTENCE_RESULTS else 3,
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
                val subRawLen = lengthForFirstSyllables(q.rawInput, primarySyllables, takeCount)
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
                    val subRawLen = lengthForFirstSyllables(q.rawInput, listOf(edge.text), 1)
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

        // 7. Bilingual bonus: valid English word typed in Chinese mode as secondary candidate
        if (q.clean.length >= 3 && EnglishDictIndex.isExactWord(q.clean)) {
            q.addUnique(ImeCandidate(text = q.clean, consumedLength = q.rawInput.length))
        }

        // 8. Direct non-v math / physics / Greek / unit symbol association (respects master switch, category filter, block & demote)
        val directSymbols = SymbolRepository.matchDirectSymbols(q.clean, englishMode = false, settings = q.settings)
        if (directSymbols.isNotEmpty()) {
            val demotedSet = q.settings.demotedSuggestSymbols
            // Never insert a direct symbol at slot 0 when Chinese candidates already exist. A raw
            // input with invalid syllables is not a Chinese pinyin stream (e.g. `delta`), so symbol
            // matches may lead there.
            val isNonChineseToken = q.rawInvalid > 0
            var normalIdx = if (q.out.isEmpty() || isNonChineseToken) 0 else minOf(3, q.out.size)
            for (sym in directSymbols.take(2)) {
                if (q.seen.add(sym.symbol)) {
                    val isDemoted = sym.symbol in demotedSet
                    val targetIdx = if (isDemoted) minOf(8, q.out.size) else minOf(normalIdx, q.out.size)
                    q.out.add(
                        targetIdx,
                        ImeCandidate(
                            text = sym.symbol,
                            commitText = sym.symbol,
                            annotation = sym.name,
                            consumedLength = q.rawInput.length,
                            isSymbol = true
                        )
                    )
                    if (!isDemoted) normalIdx++
                }
            }
            if (q.out.size > 160) {
                q.out.subList(160, q.out.size).clear()
            }
        }

        // 8b. Optional chemical compound pinyin-to-formula assist (e.g. `liusuan` -> `H₂SO₄`)
        if (q.settings.enableChemPinyinSuggest && q.clean.length >= 3) {
            val chemHits = ChemFormulaEngine.lookupPinyinCompounds(q.clean, q.rawInput.length)
            if (chemHits.isNotEmpty()) {
                var insertIdx = minOf(1, q.out.size)
                for (chem in chemHits.take(2)) {
                    if (q.seen.add(chem.text)) {
                        q.out.add(insertIdx, chem)
                        insertIdx++
                    }
                }
            }
        }

        // 9. Optional Pinyin -> Emoji secondary association (respects category filter, block & demote)
        if (q.settings.enablePinyinEmoji &&
            SymbolRepository.CAT_EMOJI !in q.settings.disabledSymbolSuggestCategories &&
            q.clean.length >= 2
        ) {
            SymbolAssetsIndex.matchEmojiForPinyin(q.clean)?.let { emojiEntry ->
                if (emojiEntry.symbol !in q.settings.blockedSuggestSymbols && q.seen.add(emojiEntry.symbol)) {
                    val isDemoted = emojiEntry.symbol in q.settings.demotedSuggestSymbols
                    val insertIdx = if (isDemoted) minOf(10, q.out.size) else minOf(4, q.out.size)
                    q.out.add(
                        insertIdx,
                        ImeCandidate(
                            text = emojiEntry.symbol,
                            commitText = emojiEntry.symbol,
                            annotation = emojiEntry.name,
                            consumedLength = q.rawInput.length,
                            isSymbol = true
                        )
                    )
                }
            }
        }

        return q.out
    }

    /**
     * Full-coverage Syllable Lattice DAG + Top-35 Beam Search sentence decoder over raw input
     * character indices `0..n`.
     *
     * Key upgrades over single-path DP:
     * - Builds all valid syllable & mixed-initial edges simultaneously on `0..n` (solving `xian` vs `xi'an`
     *   and `fangan` (`fang'an` vs `fan'gan`) ambiguities without committing prematurely to one split)
     * - Emits up to [LATTICE_MAX_SPAN_CANDS] word candidates per `(start, end)` span instead of Top-1 only
     * - Keeps Top-[beamWidth] partial hypotheses per character position to produce multiple diverse sentences
     */
    internal fun composeLatticeSentences(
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
        val wordEdgesFrom = Array<List<SpanWordCand>>(n) { emptyList() }
        val spanPathBuffer = ArrayList<List<PinyinSegmenter.LatticeEdge>>(48)

        fun collectEdgePaths(
            pos: Int,
            depth: Int,
            acc: MutableList<PinyinSegmenter.LatticeEdge>,
            abbrUsed: Int
        ) {
            if (spanPathBuffer.size >= 48) return
            if (depth > 0) {
                spanPathBuffer.add(ArrayList(acc))
            }
            if (depth >= 4 || pos >= n) return
            val outgoing = lattice.edgesFrom[pos]
            // Prioritize full-syllable edges first so abbreviations never crowd out full parses
            for (pass in 0..1) {
                for (edge in outgoing) {
                    val isFull = edge.isFullSyllable
                    if ((pass == 0 && !isFull) || (pass == 1 && isFull)) continue
                    val nextAbbr = abbrUsed + if (edge.isInitialAbbr || edge.isPrefix) 1 else 0
                    // Allow mixed initial edges, but cap all-abbr multi-edge fanout to keep search crisp
                    if (edge.isPrefix && edge.end != n) continue
                    if (depth > 0 && edge.isInitialAbbr && nextAbbr > 4) continue
                    acc.add(edge)
                    collectEdgePaths(edge.end, depth + 1, acc, nextAbbr)
                    acc.removeAt(acc.lastIndex)
                }
            }
        }

        val perEndBest = HashMap<Int, HashMap<String, Double>>(16)
        val dfsAcc = ArrayList<PinyinSegmenter.LatticeEdge>(4)

        for (i in 0 until n) {
            spanPathBuffer.clear()
            dfsAcc.clear()
            collectEdgePaths(i, 0, dfsAcc, 0)
            if (spanPathBuffer.isEmpty()) continue

            perEndBest.clear()
            fun recordSpanWord(end: Int, word: String, score: Double) {
                val map = perEndBest.getOrPut(end) { HashMap(8) }
                val prev = map[word]
                if (prev == null || score > prev) {
                    map[word] = score
                }
            }

            for (path in spanPathBuffer) {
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
                        maxCombos = if (len <= 2) 12 else 16
                    )
                    for ((code, fuzzyPenalty) in combos) {
                        // In multi-word sentence DAGs (where the old per-syllable bonus was removed),
                        // scale negative fuzzy acoustic penalties by 1.80 so exact syllables (~3.9 nats)
                        // reliably stay ahead of high-frequency fuzzy homophones (e.g. 天坛 vs 天堂).
                        val latticeFuzzyPenalty = if (fuzzyPenalty < 0.0) fuzzyPenalty * 1.80 else 0.0
                        userWordsByCode[code]?.forEach { uw ->
                            if (!crossesInteriorHardBoundary || uw.word.length >= len) {
                                recordSpanWord(end, uw.word, userChunkScore(uw, now, latticeFuzzyPenalty))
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
                                    dictChunkScore(normWt, latticeFuzzyPenalty + tier3Discount, exactMultiSyllableBonus = exactPhrase)
                                )
                            }
                        }
                        val dictLimit = if (len == 1) 6 else 5
                        PinyinDictIndex.lookupFull(code)
                            .asSequence()
                            .filter { dw -> dw.syllableCount == len && !isFilteredName(dw.word, dw.weight) }
                            .take(dictLimit)
                            .forEach { dw ->
                                // Exact edges get 0.0 bonus; the old 1.05*len "split cheat" reward is gone.
                                // A valid single syllable split into 2 low-frequency syllables is penalized.
                                val splitSyllablePenalty = if (
                                    len == 2 &&
                                    !rawInput.contains('\'') &&
                                    PinyinSegmenter.isValidSyllable(code) &&
                                    dw.weight < 15_000
                                ) -2.4 else 0.0
                                recordSpanWord(
                                    end,
                                    dw.word,
                                    dictChunkScore(dw.weight, latticeFuzzyPenalty + splitSyllablePenalty, exactMultiSyllableBonus = dw.syllableCount >= 2)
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
                                    dictChunkScore(dw.weight, -0.85, exactMultiSyllableBonus = true)
                                )
                            }
                    }
                } else if (len in 2..4 && !hasPrefix && hasInit) {
                    var taken = 0
                    for (spanAbbr in expandFuzzyAbbrs(spanSyllables, settings)) {
                        val abbrMatches = PinyinDictIndex.lookupAbbr(spanAbbr)
                        for (dw in abbrMatches) {
                            val mixPenalty = matchMixedSyllables(dw.pyField, spanSyllables, settings)
                            if (mixPenalty != null) {
                                // Slightly extra penalty when ALL edges are 1-letter initials so full parses always win ties
                                val allAbbrExtra = if (path.all { it.isInitialAbbr }) -0.9 else -0.35
                                recordSpanWord(end, dw.word, dictChunkScore(dw.weight, mixPenalty + allAbbrExtra))
                                taken++
                                if (taken >= 14) break
                            }
                        }
                        if (taken >= 14) break
                    }
                } else if (len == 1 && path[0].isInitialAbbr && path[0].text.length == 1) {
                    val initPenalty = if (end == n) -1.65 else -2.75
                    PinyinDictIndex.lookupInitialSingleChars(path[0].text[0], limit = 6).forEach { dw ->
                        recordSpanWord(end, dw.word, dictChunkScore(dw.weight, initPenalty))
                    }
                } else if (len == 1 && path[0].isPrefix && end == n) {
                    PinyinDictIndex.lookupPrefix(path[0].text, limit = 3).forEach { dw ->
                        recordSpanWord(end, dw.word, dictChunkScore(dw.weight, -2.1))
                    }
                }
            }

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

    /**
     * Checks whether a predicted next word [word] matches the active lowercase pinyin input [clean]:
     * returns 2 for exact full/abbr match, 1 for prefix/initial match, 0 for no match.
     */
    private fun matchWordToInputPrefix(word: String, clean: String): Int {
        if (word.isEmpty() || clean.isEmpty()) return 0
        val charReadings = ArrayList<List<String>>(word.length)
        for (ch in word) {
            val pys = PinyinDictIndex.lookupPinyinsForChar(ch)
            if (pys.isEmpty()) return 0
            charReadings.add(pys.take(2))
        }
        var best = 0
        fun dfs(idx: Int, fullAcc: String, abbrAcc: String) {
            if (best == 2) return
            if (idx == charReadings.size) {
                when {
                    fullAcc == clean || abbrAcc == clean -> best = 2
                    fullAcc.startsWith(clean) || abbrAcc.startsWith(clean) -> if (best < 1) best = 1
                }
                return
            }
            for (py in charReadings[idx]) {
                if (py.isEmpty()) continue
                dfs(idx + 1, fullAcc + py, abbrAcc + py[0])
            }
        }
        dfs(0, "", "")
        return best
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
