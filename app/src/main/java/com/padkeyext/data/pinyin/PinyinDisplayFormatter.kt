package com.padkeyext.data.pinyin

import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.PadKeySettings

/**
 * Pure formatting, syllable-cursor mapping, and fuzzy/mixed-initial matching helpers extracted from
 * [PinyinEngine] so composing display logic stays decoupled from candidate recall and ranking.
 */
internal object PinyinDisplayFormatter {

    fun formatComposingDisplay(
        rawInput: String,
        settings: PadKeySettings = AppPrefs.settings.value
    ): ComposingDisplayInfo {
        if (rawInput.isEmpty()) return ComposingDisplayInfo("")
        if (rawInput.startsWith("u") && rawInput.length >= 2) {
            return PinyinExtraRecall.formatRadicalComposingDisplay(rawInput)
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

    fun formatComposingDisplayInternal(
        rawInput: String,
        clean: String,
        typoVariants: List<Pair<String, Double>>,
        precomputedRawSeg: List<String>? = null,
        precomputedRawInvalid: Int = -1
    ): ComposingDisplayInfo {
        if (rawInput.isEmpty()) return ComposingDisplayInfo("")
        if (rawInput.startsWith("u") && rawInput.length >= 2) {
            return PinyinExtraRecall.formatRadicalComposingDisplay(rawInput)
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

    fun isTrailingIncompletePrefix(rawSeg: List<String>): Boolean {
        return rawSeg.size >= 2 &&
            PinyinSegmenter.countInvalidFragments(rawSeg) == 1 &&
            !PinyinSegmenter.isValidSyllable(rawSeg.last()) &&
            PinyinSegmenter.isValidPrefix(rawSeg.last())
    }

    fun expandFuzzyAbbrs(
        spanSyllables: List<String>,
        settings: PadKeySettings,
        maxKeys: Int = 4
    ): List<String> = expandFuzzyAbbrs(spanSyllables, DecoderOptions.from(settings), maxKeys)

    internal fun expandFuzzyAbbrs(
        spanSyllables: List<String>,
        options: DecoderOptions,
        maxKeys: Int = 4
    ): List<String> {
        val base = buildString(spanSyllables.size) {
            for (i in spanSyllables.indices) append(spanSyllables[i][0])
        }
        if (!options.fuzzyInitialNLFR) return listOf(base)
        val nLEnabled = options.isFuzzyPairEnabled("n_l")
        val rLEnabled = options.isFuzzyPairEnabled("r_l")
        val fhEnabled = options.isFuzzyPairEnabled("f_h")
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

    fun matchMixedSyllables(
        pyField: String,
        spanSyllables: List<String>,
        settings: PadKeySettings
    ): Double? = matchMixedSyllables(pyField, spanSyllables, DecoderOptions.from(settings))

    internal fun matchMixedSyllables(
        pyField: String,
        spanSyllables: List<String>,
        options: DecoderOptions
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
                val fuzzyMatch = PinyinFuzzyCorrector.expandSyllable(input, options)
                    .firstOrNull { it.first == target } ?: return null
                penalty += fuzzyMatch.second
            } else if (PinyinSegmenter.isValidInitial(input)) {
                val exactInitial = target.startsWith(input)
                if (exactInitial) {
                    penalty += if (input.length == 2) -0.75 else -0.85
                } else {
                    val retroflexFuzzy = options.fuzzyRetroflex && (
                        (input == "zh" && target.startsWith("z") && options.isFuzzyPairEnabled("z_zh")) ||
                            (input == "ch" && target.startsWith("c") && options.isFuzzyPairEnabled("c_ch")) ||
                            (input == "sh" && target.startsWith("s") && options.isFuzzyPairEnabled("s_sh")) ||
                            (input == "z" && target.startsWith("zh") && options.isFuzzyPairEnabled("z_zh")) ||
                            (input == "c" && target.startsWith("ch") && options.isFuzzyPairEnabled("c_ch")) ||
                            (input == "s" && target.startsWith("sh") && options.isFuzzyPairEnabled("s_sh"))
                        )
                    val southernFuzzy = options.fuzzyInitialNLFR && (
                        (input == "n" && target.startsWith("l") && options.isFuzzyPairEnabled("n_l")) ||
                            (input == "l" && target.startsWith("n") && options.isFuzzyPairEnabled("n_l")) ||
                            (input == "l" && target.startsWith("r") && options.isFuzzyPairEnabled("r_l")) ||
                            (input == "r" && target.startsWith("l") && options.isFuzzyPairEnabled("r_l")) ||
                            (input == "f" && target.startsWith("h") && options.isFuzzyPairEnabled("f_h")) ||
                            (input == "h" && target.startsWith("f") && options.isFuzzyPairEnabled("f_h"))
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

    fun lengthForFirstSyllables(raw: String, syllables: List<String>, takeCount: Int): Int {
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
}
