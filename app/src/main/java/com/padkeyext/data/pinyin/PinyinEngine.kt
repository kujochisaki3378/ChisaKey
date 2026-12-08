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

    private const val LOG_CORPUS_TOTAL = 22.655
    private const val CHUNK_BOUNDARY_COST = 1.2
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

    private fun demotionPenalty(cleanCode: String, word: String, now: Long): Double {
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

    private fun dictChunkScore(
        weight: Int,
        penalty: Double,
        exactMultiSyllableBonus: Boolean = false
    ): Double {
        val phraseCalibration = if (exactMultiSyllableBonus) 1.55 else 0.0
        return ln(weight.toDouble() + 1.0) - LOG_CORPUS_TOTAL - CHUNK_BOUNDARY_COST + phraseCalibration + penalty
    }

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
            return formatRadicalComposingDisplay(rawInput)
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
            return formatRadicalComposingDisplay(rawInput)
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

    private fun expandFuzzyAbbrs(
        spanSyllables: List<String>,
        settings: PadKeySettings,
        maxKeys: Int = 4
    ): List<String> {
        val base = buildString(spanSyllables.size) { spanSyllables.forEach { append(it[0]) } }
        if (!settings.fuzzyInitialNLFR) return listOf(base)
        var acc = listOf("")
        for (syl in spanSyllables) {
            val c = syl[0]
            val alts: String = when (c) {
                'n' -> "nl"
                'l' -> "lnr"
                'r' -> "rl"
                'f' -> "fh"
                'h' -> "hf"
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
                    val fuzzyInitial = (settings.fuzzyRetroflex && (
                        (input == "zh" && target.startsWith("z")) ||
                        (input == "ch" && target.startsWith("c")) ||
                        (input == "sh" && target.startsWith("s")) ||
                        (input == "z" && target.startsWith("zh")) ||
                        (input == "c" && target.startsWith("ch")) ||
                        (input == "s" && target.startsWith("sh"))
                    )) || (settings.fuzzyInitialNLFR && (
                        (input == "n" && target.startsWith("l")) ||
                        (input == "l" && (target.startsWith("n") || target.startsWith("r"))) ||
                        (input == "r" && target.startsWith("l")) ||
                        (input == "f" && target.startsWith("h")) ||
                        (input == "h" && target.startsWith("f"))
                    ))
                    if (!fuzzyInitial) return null
                    // Strong acoustic-channel cost for fuzzy initial substitution so exact initials always win
                    penalty += (if (input.length == 2) -0.75 else -0.85) - 6.60
                }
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
            val contextWord = PinyinBigramIndex.extractContextWord(contextBeforeCursor)
            val spSettings = settings.copy(shuangpinScheme = ShuangpinScheme.OFF)
            val baseCands = queryCandidatesInternal(sp.fullPinyin, spClean, listOf(spClean to 0.0), spSettings, now, contextWord)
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
            return PinyinQueryResult(finalCands, ComposingDisplayInfo(if (chemCands.isNotEmpty() && finalCands.firstOrNull() == chemCands.firstOrNull()) rawInput else sp.displayPinyin), cloudQuery)
        }
        val clean = rawInput.lowercase().replace("'", "")
        if (clean.isEmpty()) {
            return PinyinQueryResult(emptyList(), ComposingDisplayInfo(rawInput), "")
        }
        val contextWord = PinyinBigramIndex.extractContextWord(contextBeforeCursor)
        val typoVariants = PinyinFuzzyCorrector.correctRawInput(rawInput)
        val candidates = queryCandidatesInternal(rawInput, clean, typoVariants, settings, now, contextWord)
        val displayInfo = formatComposingDisplayInternal(rawInput, clean, typoVariants)
        val cloudQuery = bestCloudQueryInternal(clean, typoVariants, settings)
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
        val clean = rawInput.lowercase().replace("'", "")
        if (clean.isEmpty()) return emptyList()
        val contextWord = PinyinBigramIndex.extractContextWord(contextBeforeCursor)
        val typoVariants = PinyinFuzzyCorrector.correctRawInput(rawInput)
        return queryCandidatesInternal(rawInput, clean, typoVariants, settings, now, contextWord)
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

    private fun queryCandidatesInternal(
        rawInput: String,
        clean: String,
        typoVariants: List<Pair<String, Double>>,
        settings: PadKeySettings,
        now: Long,
        contextWord: String = ""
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

        val rawHasApostrophe = rawInput.contains('\'')
        // L3 Confidence-Gated Contextual Prediction (unified negative log-probability scale!)
        // Never uses arbitrary positive magic numbers; untyped completion carries an explicit channel cost
        // so single-letter inputs (e.g. `方案` + `s` -> `是`) are NEVER hijacked by 2-char predictions.
        if ((settings.enableNextWordPrediction || settings.hwNextWordPrediction) &&
            contextWord.isNotEmpty() &&
            clean.length in 1..12 &&
            !rawHasApostrophe
        ) {
            val predWords = PinyinBigramIndex.predictNextWords(contextWord, limit = 24)
            for ((rankIdx, pw) in predWords.withIndex()) {
                if (pw.length !in 1..4) continue
                val matchKind = matchWordToInputPrefix(pw, clean)
                if (matchKind > 0) {
                    val bgBoost = PinyinBigramIndex.bigramBonus(contextWord, pw)
                    // Estimate realistic dictionary prior weight so score lives on the exact same log-prob ruler
                    val priorWt = if (pw.length == 1) 120_000 else 35_000
                    val completionCost = when {
                        clean.length == 1 && pw.length == 1 -> 0.0
                        clean.length == 1 && pw.length >= 2 -> -4.85
                        matchKind == 2 -> -0.25
                        else -> -2.65
                    }
                    val demote = demotionPenalty(clean, pw, now)
                    val sc = dictChunkScore(
                        weight = priorWt,
                        penalty = completionCost + bgBoost * 1.30 - rankIdx * 0.14 + demote,
                        exactMultiSyllableBonus = (matchKind == 2 && pw.length >= 2)
                    )
                    scoredFull.add(
                        ImeCandidate(
                            text = pw,
                            consumedLength = rawInput.length
                        ) to sc
                    )
                }
            }
        }

        // L1 Single-consonant initial lookup inside unified scoring pool (e.g. `s` -> `是`, `d` -> `的`)
        // Ensures exact single-char initials compete fairly on the same log-prob ruler with Bigram context!
        if (clean.length == 1 && !PinyinSegmenter.isValidSyllable(clean)) {
            PinyinDictIndex.lookupInitialSingleCharsRich(clean[0], limit = 120).forEach { dw ->
                val ctxBg = if (contextWord.isNotEmpty()) PinyinBigramIndex.bigramBonus(contextWord, dw.word) * 1.40 else 0.0
                val demote = demotionPenalty(clean, dw.word, now)
                val sc = dictChunkScore(dw.weight, ctxBg + demote, exactMultiSyllableBonus = false)
                scoredFull.add(
                    ImeCandidate(
                        text = dw.word,
                        consumedLength = rawInput.length
                    ) to sc
                )
            }
        }

        // L1 Pure initial-letter abbreviations inside unified scoring pool (e.g. `xz` -> `现在`, `zg` -> `中国`)
        if (clean.length in 2..6 && !rawHasApostrophe) {
            val abbrChannelCost = if (clean.length == 2) -0.85 else -0.70
            PinyinDictIndex.lookupAbbr(clean).take(28).forEachIndexed { idx, dw ->
                val ctxBg = if (contextWord.isNotEmpty()) PinyinBigramIndex.bigramBonus(contextWord, dw.word) * 1.25 else 0.0
                val demote = demotionPenalty(clean, dw.word, now)
                // Preserve Wanxiang curated abbr rank gently on ties
                val rankPrior = (10 - idx).coerceAtLeast(0) * 0.08
                val sc = dictChunkScore(
                    dw.weight,
                    abbrChannelCost + rankPrior + ctxBg + demote,
                    exactMultiSyllableBonus = true
                )
                scoredFull.add(ImeCandidate(text = dw.word, consumedLength = rawInput.length) to sc)
            }
            ExtensionDictManager.lookupAbbr(clean).take(12).forEach { (extWord, extWeight) ->
                val ctxBg = if (contextWord.isNotEmpty()) PinyinBigramIndex.bigramBonus(contextWord, extWord) * 1.25 else 0.0
                val demote = demotionPenalty(clean, extWord, now)
                val sc = dictChunkScore(extWeight, abbrChannelCost + 0.15 + ctxBg + demote, exactMultiSyllableBonus = true)
                scoredFull.add(ImeCandidate(text = extWord, consumedLength = rawInput.length) to sc)
            }
        }

        // 2. Fuzzy full-phrase + Mixed full/initial + Full-coverage Lattice DAG Beam Search across typo variants
        val rawSeg = PinyinSegmenter.segment(rawInput)
        val trailingIncomplete = isTrailingIncompletePrefix(rawSeg)
        val isValidMixed = PinyinSegmenter.isValidMixedSegmentation(rawSeg)
        val segmentedVariants = typoVariants.map { (variantCode, typoPenalty) ->
            val segSource = if (variantCode == clean && rawHasApostrophe) rawInput else variantCode
            val syllables = PinyinSegmenter.segment(segSource)
            val inv = PinyinSegmenter.countInvalidFragments(syllables)
            Pair(variantCode to typoPenalty, syllables to inv)
        }
        val minInvalid = segmentedVariants.minOfOrNull { it.second.second } ?: 0

        val hasAdjacentDuplicate = clean.length >= 4 && clean.zipWithNext().any { (a, b) -> a == b }
        for ((vcAndPenalty, sylAndInv) in segmentedVariants) {
            val (variantCode, typoPenalty) = vcAndPenalty
            val (syllables, inv) = sylAndInv
            val isMutated = variantCode != clean
            if (isValidMixed && isMutated && (inv > 0 || (variantCode.length < clean.length && !hasAdjacentDuplicate))) continue
            if (isMutated && inv > minInvalid + 1) continue

            val enforceExplicitSyllableCount = !isMutated && rawHasApostrophe
            if (syllables.size in 1..4) {
                // When input is a trailing incomplete prefix (e.g. `rangl`), never compound fuzzy swaps
                // on top of a mutated variant (prevents `rangl` -> mutated `rangli` -> fuzzy `rangni` "让你")!
                val fuzzyCombos = if (isMutated && trailingIncomplete) {
                    listOf(variantCode to 0.0)
                } else {
                    PinyinFuzzyCorrector.expandChunkCodes(syllables, settings, maxCombos = 20)
                }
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
                    ExtensionDictManager.lookup(fuzzyCode).forEach { (extWord, extWeight) ->
                        val sc = dictChunkScore(extWeight, totalPenalty + 0.35, exactMultiSyllableBonus = syllables.size >= 2)
                        scoredFull.add(
                            ImeCandidate(
                                text = extWord,
                                consumedLength = rawInput.length
                            ) to sc
                        )
                    }
                    val fullTakeLimit = when {
                        syllables.size == 1 && fuzzyCode == variantCode && !isMutated -> 150
                        fuzzyCode == variantCode && !isMutated -> 36
                        else -> 20
                    }
                    PinyinDictIndex.lookupFull(fuzzyCode)
                        .asSequence()
                        .filter { dw -> !enforceExplicitSyllableCount || dw.syllableCount == syllables.size }
                        .take(fullTakeLimit)
                        .forEachIndexed { idx, dw ->
                            val isExactCode = !isMutated && fuzzyCode == variantCode
                            val demote = demotionPenalty(clean, dw.word, now)
                            // Strong anchor for exact rank-#1 match so fuzzy never hijacks exact top-1,
                            // unless the user just backspaced/rejected this word (`demote < 0`).
                            val exactBonus = when {
                                demote < 0.0 -> 0.0
                                isExactCode && idx == 0 -> 3.45
                                isExactCode -> 0.55
                                else -> 0.0
                            }
                            val ctxBg = if (contextWord.isNotEmpty()) PinyinBigramIndex.bigramBonus(contextWord, dw.word) * 1.25 else 0.0
                            val sc = dictChunkScore(
                                dw.weight,
                                totalPenalty + exactBonus + ctxBg + demote,
                                exactMultiSyllableBonus = dw.syllableCount >= 2
                            )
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
                for (spanAbbr in expandFuzzyAbbrs(syllables, settings)) {
                    PinyinDictIndex.lookupAbbr(spanAbbr).forEach { dw ->
                        val mixPenalty = matchMixedSyllables(dw.pyField, syllables, settings)
                        if (mixPenalty != null) {
                            val isFuzzyInit = mixPenalty < -2.0
                            val ctxBg = if (!isFuzzyInit && contextWord.isNotEmpty()) {
                                PinyinBigramIndex.bigramBonus(contextWord, dw.word) * 1.25
                            } else 0.0
                            val demote = demotionPenalty(clean, dw.word, now)
                            val sc = dictChunkScore(dw.weight, typoPenalty + mixPenalty + ctxBg + demote, exactMultiSyllableBonus = true)
                            scoredFull.add(
                                ImeCandidate(
                                    text = dw.word,
                                    consumedLength = rawInput.length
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
                                .filter { it.syllableCount == 2 }
                                .take(6)
                                .forEach { dw ->
                                    val ctxBg = if (contextWord.isNotEmpty()) PinyinBigramIndex.bigramBonus(contextWord, dw.word) * 1.25 else 0.0
                                    val demote = demotionPenalty(clean, dw.word, now)
                                    val sc = dictChunkScore(dw.weight, typoPenalty - 0.15 + ctxBg + demote, exactMultiSyllableBonus = true)
                                    scoredFull.add(ImeCandidate(text = dw.word, consumedLength = rawInput.length) to sc)
                                }
                        }
                    } else if (PinyinSegmenter.isValidSyllable(s0) && s1IsInitOnly) {
                        for (candS1 in PinyinSegmenter.allValidSyllables()) {
                            if (!candS1.startsWith(s1)) continue
                            val fullCode = s0 + candS1
                            PinyinDictIndex.lookupFull(fullCode)
                                .asSequence()
                                .filter { it.syllableCount == 2 }
                                .take(6)
                                .forEach { dw ->
                                    val ctxBg = if (contextWord.isNotEmpty()) PinyinBigramIndex.bigramBonus(contextWord, dw.word) * 1.25 else 0.0
                                    val demote = demotionPenalty(clean, dw.word, now)
                                    val sc = dictChunkScore(dw.weight, typoPenalty - 0.15 + ctxBg + demote, exactMultiSyllableBonus = true)
                                    scoredFull.add(ImeCandidate(text = dw.word, consumedLength = rawInput.length) to sc)
                                }
                        }
                    }
                }
            }

            val suppressMutatedLattice = isMutated && (
                trailingIncomplete ||
                    (isValidMixed && (inv > 0 || variantCode.length <= clean.length))
                )
            if (variantCode.length >= 2 && !suppressMutatedLattice) {
                val latticeInput = if (!isMutated && rawHasApostrophe) rawInput else variantCode
                val latticeResults = composeLatticeSentences(
                    rawInput = latticeInput,
                    settings = settings,
                    now = now,
                    beamWidth = LATTICE_BEAM_WIDTH,
                    maxResults = if (!isMutated) LATTICE_MAX_SENTENCE_RESULTS else 3,
                    allowPhraseCalibration = !isMutated,
                    contextWord = contextWord
                )
                for ((sentence, beamScore) in latticeResults) {
                    val demote = demotionPenalty(clean, sentence, now)
                    scoredFull.add(
                        ImeCandidate(
                            text = sentence,
                            consumedLength = rawInput.length
                        ) to (beamScore + typoPenalty + demote - 0.08)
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

        // 4. Leading syllable prefix chunks (with fuzzy + alternate lattice leading splits so partial selection always works)
        val topVariantCode = typoVariants.firstOrNull()?.first ?: clean
        val topVariantInv = PinyinSegmenter.countInvalidFragments(PinyinSegmenter.segment(topVariantCode))
        val primaryVariant = when {
            trailingIncomplete && scoredFull.isEmpty() -> clean
            isValidMixed && topVariantCode != clean && topVariantInv > 0 -> clean
            else -> topVariantCode
        }
        val primarySyllables = PinyinSegmenter.segment(
            if (primaryVariant == clean && rawHasApostrophe) rawInput else primaryVariant
        )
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
        // Alternate leading full syllable from Lattice (e.g. "xian" -> also offer "xi" partials; "fangan" -> "fan" & "fang")
        val primaryLattice = PinyinSegmenter.buildSyllableLattice(if (rawHasApostrophe) rawInput else clean)
        if (primaryLattice.length >= 2) {
            val primaryFirstSyl = primarySyllables.firstOrNull().orEmpty()
            for (edge in primaryLattice.edgesFrom[0]) {
                if (edge.isFullSyllable && edge.end < primaryLattice.length && edge.text != primaryFirstSyl) {
                    val subRawLen = lengthForFirstSyllables(rawInput, listOf(edge.text), 1)
                    PinyinDictIndex.lookupFull(edge.text).take(12).forEach { dw ->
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

        // 8. Direct non-v math / physics / Greek / unit symbol association (respects master switch, category filter, block & demote)
        val directSymbols = SymbolRepository.matchDirectSymbols(clean, englishMode = false, settings = settings)
        if (directSymbols.isNotEmpty()) {
            val isNonChineseToken = PinyinSegmenter.countInvalidFragments(rawSeg) > 0
            val demotedSet = settings.demotedSuggestSymbols
            var normalIdx = if (isNonChineseToken) 0 else minOf(2, out.size)
            for (sym in directSymbols.take(2)) {
                if (seen.add(sym.symbol)) {
                    val isDemoted = sym.symbol in demotedSet
                    val targetIdx = if (isDemoted) minOf(8, out.size) else minOf(normalIdx, out.size)
                    out.add(
                        targetIdx,
                        ImeCandidate(
                            text = sym.symbol,
                            commitText = sym.symbol,
                            annotation = sym.name,
                            consumedLength = rawInput.length,
                            isSymbol = true
                        )
                    )
                    if (!isDemoted) normalIdx++
                }
            }
            if (out.size > 160) {
                out.subList(160, out.size).clear()
            }
        }

        // 8b. Optional chemical compound pinyin-to-formula assist (e.g. `liusuan` -> `H₂SO₄`)
        if (settings.enableChemPinyinSuggest && clean.length >= 3) {
            val chemHits = ChemFormulaEngine.lookupPinyinCompounds(clean, rawInput.length)
            if (chemHits.isNotEmpty()) {
                var insertIdx = minOf(1, out.size)
                for (chem in chemHits.take(2)) {
                    if (seen.add(chem.text)) {
                        out.add(insertIdx, chem)
                        insertIdx++
                    }
                }
            }
        }

        // 9. Optional Pinyin -> Emoji secondary association (respects category filter, block & demote)
        if (settings.enablePinyinEmoji &&
            SymbolRepository.CAT_EMOJI !in settings.disabledSymbolSuggestCategories &&
            clean.length >= 2
        ) {
            SymbolAssetsIndex.matchEmojiForPinyin(clean)?.let { emojiEntry ->
                if (emojiEntry.symbol !in settings.blockedSuggestSymbols && seen.add(emojiEntry.symbol)) {
                    val isDemoted = emojiEntry.symbol in settings.demotedSuggestSymbols
                    val insertIdx = if (isDemoted) minOf(10, out.size) else minOf(4, out.size)
                    out.add(
                        insertIdx,
                        ImeCandidate(
                            text = emojiEntry.symbol,
                            commitText = emojiEntry.symbol,
                            annotation = emojiEntry.name,
                            consumedLength = rawInput.length,
                            isSymbol = true
                        )
                    )
                }
            }
        }

        return out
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
        contextWord: String = ""
    ): List<Pair<String, Double>> {
        val lattice = PinyinSegmenter.buildSyllableLattice(rawInput)
        val n = lattice.length
        if (n == 0) return emptyList()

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
                    if (depth > 0 && edge.isInitialAbbr && nextAbbr > 3) continue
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
                        userWordsByCode[code]?.forEach { uw ->
                            if (!crossesInteriorHardBoundary || uw.word.length >= len) {
                                recordSpanWord(end, uw.word, userChunkScore(uw, now, fuzzyPenalty))
                            }
                        }
                        ExtensionDictManager.lookup(code).take(4).forEach { (extWord, extWeight) ->
                            if (extWord.length == len) {
                                val exactPhrase = allowPhraseCalibration && fuzzyPenalty == 0.0 && len >= 2
                                recordSpanWord(end, extWord, dictChunkScore(extWeight, fuzzyPenalty + 0.35, exactMultiSyllableBonus = exactPhrase))
                            }
                        }
                        val dictLimit = if (len == 1) 6 else 5
                        PinyinDictIndex.lookupFull(code)
                            .asSequence()
                            .filter { dw -> dw.syllableCount == len }
                            .take(dictLimit)
                            .forEach { dw ->
                                val exactEdgeBonus = if (allowPhraseCalibration && fuzzyPenalty == 0.0) 1.05 * len else 0.0
                                recordSpanWord(
                                    end,
                                    dw.word,
                                    dictChunkScore(dw.weight, fuzzyPenalty + exactEdgeBonus, exactMultiSyllableBonus = dw.syllableCount >= 2)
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
                                if (taken >= 8) break
                            }
                        }
                        if (taken >= 8) break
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
                        PinyinBigramIndex.bigramBonus(state.lastWord, edge.word)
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
