package com.padkeyext.data.pinyin

import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.PadKeySettings
import kotlin.math.ln

/**
 * Post-delete correction and offline Bigram next-word prediction helpers extracted from
 * [PinyinEngine].
 */
internal object PinyinContextPredictor {

    /**
     * Generates post-delete replacement candidates after deleting a Chinese character:
     * whole-word re-rankings, segmented tail alternatives, incomplete-spelling single-char
     * alternatives, and homophone replacements.
     */
    fun queryPostDeleteCorrections(
        deletedChar: Char,
        textBeforeCursor: CharSequence? = null,
        limit: Int = 18,
        recentWord: String = "",
        recentPinyinCode: String = "",
        settings: PadKeySettings = AppPrefs.settings.value,
        pinyinEngine: PinyinEngine = com.padkeyext.AppContainer.current.pinyinEngine,
        dictIndex: PinyinDictIndex = com.padkeyext.AppContainer.current.pinyinDictIndex,
        bigramIndex: PinyinBigramIndex = com.padkeyext.AppContainer.current.pinyinBigramIndex,
        scriptConverter: ChineseScriptConverter = com.padkeyext.AppContainer.current.chineseScriptConverter
    ): List<ImeCandidate> {
        val out = ArrayList<ImeCandidate>(limit)
        val seen = HashSet<String>(limit * 2)
        val tradOn = settings.enableTraditionalChinese
        val ctxTextForBigram: CharSequence? = if (tradOn) scriptConverter.toSimplifiedForContext(textBeforeCursor) else textBeforeCursor
        val ctx = bigramIndex.extractContextWord(ctxTextForBigram)

        // 1. Multi-char phrase & segmented replacement candidates (replaceBeforeCount = remaining chars of recentWord)
        if (recentWord.length >= 2 && recentPinyinCode.isNotEmpty() && recentWord.last() == deletedChar) {
            val remainingPrefix = recentWord.dropLast(1)
            val remainingLen = remainingPrefix.length
            val prefixStillPresent = textBeforeCursor != null && textBeforeCursor.endsWith(remainingPrefix)
            if (prefixStillPresent) {
                val cleanCode = recentPinyinCode.lowercase().replace("'", "")
                val querySettings = if (tradOn) settings.copy(enableTraditionalChinese = false) else settings
                val multiCands = pinyinEngine.queryAll(
                    rawInput = cleanCode,
                    symbolUsage = emptyMap(),
                    settings = querySettings,
                    contextBeforeCursor = textBeforeCursor.subSequence(0, (textBeforeCursor.length - remainingLen).coerceAtLeast(0))
                ).candidates

                // Whole-word replacements with the same pinyin (excluding the word user just started deleting)
                for (cand in multiCands) {
                    if (out.size >= (limit * 2) / 3) break
                    val surface = if (tradOn) scriptConverter.convertPhrase(cand.commitText) else cand.commitText
                    if (cand.commitText.length >= 2 && surface != recentWord && seen.add(cand.commitText)) {
                        out.add(
                            ImeCandidate(
                                text = cand.commitText,
                                commitText = cand.commitText,
                                canonicalWord = cand.canonicalWord,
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
                        for (dw in dictIndex.lookupFull(tailCode).take(6)) {
                            if (out.size >= limit - 4) break
                            val surfaceTail = if (tradOn) scriptConverter.convertPhrase(dw.word) else dw.word
                            if (surfaceTail != tailWord && dw.word.length == 2 && seen.add(dw.word)) {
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
                    dictIndex.lookupInitialSingleChars(cleanCode[0], limit = limit * 2)
                cleanCode.length in 2..5 && !PinyinSegmenter.isValidSyllable(cleanCode) ->
                    dictIndex.lookupPrefix(cleanCode, limit = limit * 2).filter { it.word.length == 1 }
                else -> emptyList()
            }
            if (initPool.isNotEmpty()) {
                val rankedInit = initPool
                    .filter { tradOn || it.word != deletedChar.toString() }
                    .map { dw ->
                        val base = ln(dw.weight.toDouble() + 1.0)
                        val bg = if (ctx.isNotEmpty()) bigramIndex.bigramBonus(ctx, dw.word) * 1.45 else 0.0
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
        val lookupChar = if (tradOn) scriptConverter.toSimplifiedChar(deletedChar) else deletedChar
        val homophones = dictIndex.lookupHomophonesForChar(
            lookupChar,
            excludeSelf = !tradOn && lookupChar == deletedChar,
            limit = limit * 2
        )
        if (homophones.isNotEmpty()) {
            val ranked = homophones.map { dw ->
                val base = ln(dw.weight.toDouble() + 1.0)
                val bg = if (ctx.isNotEmpty()) bigramIndex.bigramBonus(ctx, dw.word) * 1.45 else 0.0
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
        if (!tradOn) return out
        val deletedStr = deletedChar.toString()
        return scriptConverter.convertCandidates(out, enabled = true)
            .filterNot { (it.replaceBeforeCount == 0 && it.commitText == deletedStr) || (it.replaceBeforeCount > 0 && it.commitText == recentWord) }
            .take(limit)
    }

    /**
     * Generates offline next-word predictions from the mmap Bigram table & live user transitions
     * right after committing a word or when idle with Chinese context before the cursor.
     */
    fun queryNextWordPredictions(
        contextText: CharSequence?,
        limit: Int = 14,
        settings: PadKeySettings = AppPrefs.settings.value,
        appPrefs: AppPrefs = com.padkeyext.AppContainer.current.appPrefs,
        bigramIndex: PinyinBigramIndex = com.padkeyext.AppContainer.current.pinyinBigramIndex,
        scriptConverter: ChineseScriptConverter = com.padkeyext.AppContainer.current.chineseScriptConverter
    ): List<ImeCandidate> {
        val normCtx = if (settings.enableTraditionalChinese) {
            scriptConverter.toSimplifiedForContext(contextText)
        } else {
            contextText
        }
        val ctx = bigramIndex.extractContextWord(normCtx)
        if (ctx.isEmpty()) return emptyList()
        val words = bigramIndex.predictNextWords(ctx, limit = limit)
        val base = words.map { w ->
            ImeCandidate(
                text = w,
                commitText = w,
                consumedLength = 0
            )
        }
        return scriptConverter.convertCandidates(base, settings.enableTraditionalChinese).take(limit)
    }

    /**
     * Checks whether a predicted next word [word] matches the active lowercase pinyin input [clean]:
     * returns 2 for exact full/abbr match, 1 for prefix/initial match, 0 for no match.
     */
    fun matchWordToInputPrefix(
        word: String,
        clean: String,
        dictIndex: PinyinDictIndex = com.padkeyext.AppContainer.current.pinyinDictIndex
    ): Int {
        if (word.isEmpty() || clean.isEmpty()) return 0
        val charReadings = ArrayList<List<String>>(word.length)
        for (ch in word) {
            val pys = dictIndex.lookupPinyinsForChar(ch)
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
}
