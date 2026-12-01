package com.padkeyext.data.english

import com.padkeyext.data.pinyin.ComposingDisplayInfo
import com.padkeyext.data.pinyin.ImeCandidate
import com.padkeyext.data.symbol.SymbolRepository
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln

data class EnglishQueryResult(
    val candidates: List<ImeCandidate>,
    val displayInfo: ComposingDisplayInfo
)

/**
 * Pure-Kotlin English word completion & weighted QWERTY typo correction engine:
 * - Full-alphabet 1-edit O(1) generation (transposition, deletion, insertion, QWERTY distance sub)
 * - Fast binary-sliced Weighted Damerau-Levenshtein 2-edit word recovery (length >= 5)
 * - 1-edit fuzzy prefix completion when exact prefix completions are sparse (e.g. sedment -> sedimentary)
 */
object EnglishEngine {

    private data class QwertyCoord(val x: Float, val y: Float)

    private val qwertyCoords: Array<QwertyCoord?> = arrayOfNulls<QwertyCoord>(26).apply {
        fun putRow(rowChars: String, rowY: Float, xOffset: Float) {
            rowChars.forEachIndexed { idx, ch ->
                this[ch - 'a'] = QwertyCoord(idx + xOffset, rowY)
            }
        }
        putRow("qwertyuiop", 0f, 0f)
        putRow("asdfghjkl", 1f, 0.35f)
        putRow("zxcvbnm", 2f, 0.85f)
    }

    private data class CorrectionCandidate(
        val word: String,
        val freq: Int,
        val editCost: Double,
        val extraLen: Int,
        val score: Double
    )

    fun qwertySubCost(a: Char, b: Char): Double {
        if (a == b) return 0.0
        val ia = a - 'a'
        val ib = b - 'a'
        if (ia !in 0..25 || ib !in 0..25) return 1.55
        val ca = qwertyCoords[ia] ?: return 1.55
        val cb = qwertyCoords[ib] ?: return 1.55
        val dist = hypot((ca.x - cb.x).toDouble(), (ca.y - cb.y).toDouble())
        return when {
            dist <= 1.35 -> 0.75
            dist <= 2.25 -> 1.15
            else -> 1.55
        }
    }

    fun applyCasing(template: String, word: String): String {
        if (word.isEmpty()) return word
        if (template.length >= 2 && template.all { !it.isLetter() || it.isUpperCase() } && template.any { it.isLetter() }) {
            return word.uppercase()
        }
        if (template.firstOrNull()?.isUpperCase() == true) {
            return word.replaceFirstChar { if (it.isLowerCase()) it.titlecaseChar() else it }
        }
        return word
    }

    fun queryAll(rawInput: String): EnglishQueryResult {
        if (rawInput.isEmpty()) {
            return EnglishQueryResult(emptyList(), ComposingDisplayInfo(""))
        }

        val lower = rawInput.lowercase()
        val consumed = rawInput.length
        val out = ArrayList<ImeCandidate>(16)
        val seen = HashSet<String>(24)

        fun addCandidate(text: String) {
            if (text.isNotEmpty() && seen.add(text) && out.size < 16) {
                out.add(ImeCandidate(text = text, consumedLength = consumed))
            }
        }

        if (rawInput == "i") {
            addCandidate("i")
            addCandidate("I")
        } else {
            addCandidate(rawInput)
        }

        val exactFreq = EnglishDictIndex.frequencyOf(lower)
        val completions = EnglishDictIndex.lookupPrefix(lower, limit = 16)
        val allowCorrections = exactFreq < 2_500 && lower.length in 3..24 && lower.all { it in 'a'..'z' }
        val corrections = if (allowCorrections) {
            val minCorrectionFreq = maxOf(exactFreq * 20, 1)
            findCorrections(
                lower = lower,
                minFreq = minCorrectionFreq,
                sparseExactCompletions = completions.size < 4
            )
        } else {
            emptyList()
        }

        var correctedHint = ""
        if (completions.isNotEmpty()) {
            val topCorr = corrections.firstOrNull()
            val topCompletionFreq = completions.first().freq.toLong()
            val shouldPromoteCorrection = topCorr != null &&
                topCorr.editCost <= 0.95 &&
                topCorr.extraLen == 0 &&
                topCorr.freq.toLong() > topCompletionFreq * 20L

            if (shouldPromoteCorrection) {
                correctedHint = applyCasing(rawInput, topCorr!!.word)
                for (c in corrections.take(4)) {
                    addCandidate(applyCasing(rawInput, c.word))
                }
                for (item in completions) {
                    if (out.size >= 16) break
                    addCandidate(applyCasing(rawInput, item.word))
                }
            } else {
                for (item in completions) {
                    if (out.size >= 16) break
                    addCandidate(applyCasing(rawInput, item.word))
                }
                for (c in corrections.take(4)) {
                    if (out.size >= 16) break
                    addCandidate(applyCasing(rawInput, c.word))
                }
            }
        } else if (corrections.isNotEmpty()) {
            correctedHint = applyCasing(rawInput, corrections[0].word)
            for (c in corrections.take(6)) {
                addCandidate(applyCasing(rawInput, c.word))
            }
        }

        val directSymbols = SymbolRepository.matchDirectSymbols(lower, englishMode = true)
        if (directSymbols.isNotEmpty()) {
            var insertIdx = minOf(2, out.size)
            for (sym in directSymbols.take(2)) {
                if (seen.add(sym.symbol)) {
                    out.add(
                        insertIdx,
                        ImeCandidate(
                            text = sym.symbol,
                            commitText = sym.symbol,
                            annotation = sym.name,
                            consumedLength = consumed,
                            isSymbol = true
                        )
                    )
                    insertIdx++
                }
            }
            if (out.size > 16) {
                out.subList(16, out.size).clear()
            }
        }

        return EnglishQueryResult(
            candidates = out,
            displayInfo = ComposingDisplayInfo(
                displayText = rawInput,
                correctedHint = correctedHint
            )
        )
    }

    private fun computeScore(word: String, freq: Int, editCost: Double, extraLen: Int, inputFirst: Char): Double {
        val firstPenalty = if (word[0] != inputFirst) 1.1 else 0.0
        return ln(freq + 1.0) * 1.15 - editCost * 5.2 - extraLen * 0.35 - firstPenalty
    }

    private fun findCorrections(
        lower: String,
        minFreq: Int,
        sparseExactCompletions: Boolean
    ): List<CorrectionCandidate> {
        val best = HashMap<String, CorrectionCandidate>(32)
        val inputFirst = lower[0]

        fun record(word: String, freq: Int, editCost: Double, extraLen: Int) {
            if (word == lower || freq < minFreq) return
            val existing = best[word]
            if (existing != null && (existing.editCost < editCost || (existing.editCost == editCost && existing.extraLen <= extraLen))) {
                return
            }
            val score = computeScore(word, freq, editCost, extraLen, inputFirst)
            best[word] = CorrectionCandidate(word, freq, editCost, extraLen, score)
        }

        fun checkOneEdit(cand: String, editCost: Double) {
            if (cand == lower) return
            val freq = EnglishDictIndex.frequencyOf(cand)
            if (freq >= minFreq) {
                record(cand, freq, editCost, extraLen = 0)
            }
        }

        val chars = lower.toCharArray()
        val len = chars.size

        // 1. Adjacent character transposition (cost 0.80)
        for (i in 0 until len - 1) {
            if (chars[i] == chars[i + 1]) continue
            val swapped = chars.copyOf().apply {
                val tmp = this[i]
                this[i] = this[i + 1]
                this[i + 1] = tmp
            }.concatToString()
            checkOneEdit(swapped, editCost = 0.80)
        }

        // 2. Single extra character deletion (0.70 if duplicate, 0.90 otherwise)
        if (len >= 3) {
            for (i in 0 until len) {
                val isDup = (i > 0 && chars[i] == chars[i - 1]) || (i + 1 < len && chars[i] == chars[i + 1])
                val deleted = buildString(len - 1) {
                    append(chars, 0, i)
                    if (i + 1 < len) append(chars, i + 1, len - (i + 1))
                }
                checkOneEdit(deleted, editCost = if (isDup) 0.70 else 0.90)
            }
        }

        // 3. Full alphabet a..z single character insertion at every index 0..len
        for (i in 0..len) {
            for (ch in 'a'..'z') {
                val isDup = (i > 0 && ch == chars[i - 1]) || (i < len && ch == chars[i])
                val inserted = buildString(len + 1) {
                    append(chars, 0, i)
                    append(ch)
                    if (i < len) append(chars, i, len - i)
                }
                checkOneEdit(inserted, editCost = if (isDup) 0.65 else 0.85)
            }
        }

        // 4. Full alphabet a..z single character substitution with QWERTY distance cost
        for (i in 0 until len) {
            val orig = chars[i]
            for (ch in 'a'..'z') {
                if (ch == orig) continue
                val replaced = chars.copyOf().apply { this[i] = ch }.concatToString()
                checkOneEdit(replaced, editCost = qwertySubCost(orig, ch))
            }
        }

        // 5. Prefix-slice Weighted Damerau-Levenshtein (2-edit full words for len >= 5 + 1-edit fuzzy prefixes for len >= 4)
        if (len >= 4) {
            val maxColsCap = 28
            val rowPrev2 = DoubleArray(maxColsCap)
            val rowPrev1 = DoubleArray(maxColsCap)
            val rowCurr = DoubleArray(maxColsCap)

            fun scanSlice(prefix2: String) {
                EnglishDictIndex.forEachInPrefixRange(prefix2, maxScan = 16_000) { word, freq ->
                    if (freq < minFreq || word == lower) return@forEachInPrefixRange
                    val wLen = word.length
                    val canFull2Edit = len >= 5 && abs(wLen - len) <= 2
                    val canFuzzyPrefix = sparseExactCompletions && wLen > len
                    if (!canFull2Edit && !canFuzzyPrefix) return@forEachInPrefixRange

                    val cols = minOf(wLen, len + 2, maxColsCap - 1)
                    if (cols < len - 1) return@forEachInPrefixRange

                    rowPrev1[0] = 0.0
                    for (j in 1..cols) {
                        val isDup = j >= 2 && word[j - 1] == word[j - 2]
                        rowPrev1[j] = rowPrev1[j - 1] + (if (isDup) 0.65 else 0.85)
                    }

                    var p2 = rowPrev2
                    var p1 = rowPrev1
                    var cur = rowCurr

                    for (i in 1..len) {
                        val ai = lower[i - 1]
                        val isDelDup = i >= 2 && ai == lower[i - 2]
                        val delCost = if (isDelDup) 0.70 else 0.90
                        cur[0] = p1[0] + delCost

                        var rowMin = cur[0]
                        for (j in 1..cols) {
                            val bj = word[j - 1]
                            val subCost = qwertySubCost(ai, bj)
                            val isInsDup = j >= 2 && bj == word[j - 2]
                            val insCost = if (isInsDup) 0.65 else 0.85

                            var v = p1[j - 1] + subCost
                            val delV = p1[j] + delCost
                            if (delV < v) v = delV
                            val insV = cur[j - 1] + insCost
                            if (insV < v) v = insV

                            if (i >= 2 && j >= 2 && ai == word[j - 2] && lower[i - 2] == bj && ai != bj) {
                                val transV = p2[j - 2] + 0.80
                                if (transV < v) v = transV
                            }
                            cur[j] = v
                            if (v < rowMin) rowMin = v
                        }

                        if (rowMin > 2.35 && i < len) {
                            return@forEachInPrefixRange
                        }

                        val tmp = p2
                        p2 = p1
                        p1 = cur
                        cur = tmp
                    }

                    // p1 now holds DP row `len`
                    if (canFull2Edit && wLen <= cols) {
                        val fullCost = p1[wLen]
                        if (fullCost <= 2.2) {
                            record(word, freq, editCost = fullCost, extraLen = 0)
                            return@forEachInPrefixRange
                        }
                    }

                    if (canFuzzyPrefix) {
                        val jStart = maxOf(1, len - 1)
                        val jEnd = minOf(cols, len + 1, wLen - 1)
                        var bestPrefCost = Double.POSITIVE_INFINITY
                        var bestJ = -1
                        for (j in jStart..jEnd) {
                            val c = p1[j]
                            if (c < bestPrefCost) {
                                bestPrefCost = c
                                bestJ = j
                            }
                        }
                        if (bestJ > 0 && bestPrefCost <= 1.20) {
                            record(word, freq, editCost = bestPrefCost, extraLen = wLen - bestJ)
                        }
                    }
                }
            }

            scanSlice(lower.substring(0, 2))
            if (lower[0] != lower[1] && best.size < 4) {
                scanSlice(charArrayOf(lower[1], lower[0]).concatToString())
            }
        }

        return best.values.sortedWith(
            compareByDescending<CorrectionCandidate> { it.score }
                .thenBy { it.editCost }
                .thenByDescending { it.freq }
                .thenBy { it.word }
        )
    }
}