package com.padkeyext.data.pinyin

import com.padkeyext.data.db.SymbolUsageEntity
import com.padkeyext.data.english.EnglishDictIndex
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.symbol.RadicalDictIndex
import com.padkeyext.data.symbol.SymbolAssetsIndex
import com.padkeyext.data.symbol.SymbolEntry
import com.padkeyext.data.symbol.SymbolRepository

/**
 * Pluggable non-core-pinyin recall sources (URL/email detection, inline `u` radical lookup,
 * bilingual English bonus, direct symbols, chemical formulas, Emoji & Kaomoji) extracted from
 * [PinyinEngine] so adding or removing auxiliary recall sources stays isolated.
 */
internal object PinyinExtraRecall {

    fun isUrlOrEmailRaw(raw: String): Boolean = PinyinUrlDetector.isUrlOrEmailRaw(raw)

    fun isUrlTriggerPrefix(raw: String): Boolean = PinyinUrlDetector.isUrlTriggerPrefix(raw)

    fun formatRadicalComposingDisplay(
        rawInput: String,
        radicalDictIndex: RadicalDictIndex = com.padkeyext.AppContainer.current.radicalDictIndex
    ): ComposingDisplayInfo {
        val q = rawInput.substring(1)
        val combined = radicalDictIndex.parseCombinedQuery(q)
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

    fun queryRadicalCandidates(
        rawInput: String,
        symbolUsage: Map<String, SymbolUsageEntity>,
        now: Long,
        settings: PadKeySettings = AppPrefs.settings.value,
        radicalDictIndex: RadicalDictIndex = com.padkeyext.AppContainer.current.radicalDictIndex
    ): List<ImeCandidate> {
        val radicalQuery = rawInput.substring(1)
        val entries = radicalDictIndex.search(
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
     * Appends secondary auxiliary candidates (bilingual English, direct symbols, chemistry formulas,
     * Emoji, and Kaomoji) without hijacking core Chinese Top-1 ranking.
     */
    fun appendAuxiliaryCandidates(
        rawInput: String,
        clean: String,
        rawInvalid: Int,
        settings: PadKeySettings,
        out: MutableList<ImeCandidate>,
        seen: MutableSet<String>,
        now: Long = System.currentTimeMillis(),
        isNoLearningField: Boolean = false,
        transientLexicon: ClipboardTransientLexicon = com.padkeyext.AppContainer.current.clipboardTransientLexicon,
        englishDictIndex: EnglishDictIndex = com.padkeyext.AppContainer.current.englishDictIndex,
        symbolRepository: SymbolRepository = com.padkeyext.AppContainer.current.symbolRepository,
        symbolAssetsIndex: SymbolAssetsIndex = com.padkeyext.AppContainer.current.symbolAssetsIndex
    ) {
        fun addUnique(candidate: ImeCandidate): Boolean {
            if (out.size >= 160) return false
            if (seen.add(candidate.text)) {
                out.add(candidate)
                return true
            }
            return false
        }

        // 6b. Clipboard transient lexicon: borrow just-copied rare names for a short in-memory window.
        //     Never recalls inside no-learning (password/incognito) fields and respects the setting switch.
        if (settings.enableClipboardTransientLexicon && clean.length >= 3 && !isNoLearningField) {
            val clipHits = transientLexicon.lookup(clean, nowMs = now, limit = 2)
            if (clipHits.isNotEmpty()) {
                val isPureAbbr = PinyinSegmenter.segment(clean).all { !PinyinSegmenter.isValidSyllable(it) }
                var insertIdx = when {
                    out.isEmpty() -> 0
                    out[0].isFromUserDict && out[0].consumedLength == rawInput.length -> 1
                    isPureAbbr -> minOf(1, out.size)
                    else -> 0
                }
                for (term in clipHits) {
                    // Already in the top two slots: leave the better-ranked candidate untouched.
                    if (out.size > 0 && out[0].text == term) continue
                    if (out.size > 1 && out[1].text == term) continue
                    val existingIdx = out.indexOfFirst { it.text == term }
                    if (existingIdx >= 2) {
                        out.removeAt(existingIdx)
                        out.add(
                            minOf(insertIdx, out.size),
                            ImeCandidate(
                                text = term,
                                annotation = "剪贴板",
                                consumedLength = rawInput.length,
                                isSymbol = false
                            )
                        )
                        insertIdx++
                    } else if (existingIdx < 0) {
                        seen.add(term)
                        out.add(
                            minOf(insertIdx, out.size),
                            ImeCandidate(
                                text = term,
                                annotation = "剪贴板",
                                consumedLength = rawInput.length,
                                isSymbol = false
                            )
                        )
                        insertIdx++
                    }
                }
                if (out.size > 160) {
                    out.subList(160, out.size).clear()
                }
            }
        }

        // 7. Bilingual bonus: valid English word typed in Chinese mode as secondary candidate
        if (clean.length >= 3 && englishDictIndex.isExactWord(clean)) {
            addUnique(ImeCandidate(text = clean, consumedLength = rawInput.length))
        }

        // 8. Direct non-v math / physics / Greek / unit symbol association (respects master switch, category filter, block & demote)
        val directSymbols = symbolRepository.matchDirectSymbols(clean, englishMode = false, settings = settings)
        if (directSymbols.isNotEmpty()) {
            val demotedSet = settings.demotedSuggestSymbols
            // Never insert a direct symbol at slot 0 when Chinese candidates already exist. A raw
            // input with invalid syllables is not a Chinese pinyin stream (e.g. `delta`), so symbol
            // matches may lead there.
            val isNonChineseToken = rawInvalid > 0
            var normalIdx = if (out.isEmpty() || isNonChineseToken) 0 else minOf(3, out.size)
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

        val isTwoLetterAbbrev = clean.length == 2 && !PinyinSegmenter.isValidSyllable(clean)
        val isSingleSyllable = PinyinSegmenter.segment(clean).size == 1

        // 9. Optional Pinyin -> Emoji secondary association:
        //    - Skip 2-letter non-syllable abbreviations (e.g. my/gg/dx/wx/xh/lb) to prevent spam
        //    - Cap count: single-syllable <= 1; multi-syllable <= 2 (2nd only when anchored to a distinct word)
        //    - Anchor directly behind the matching Chinese word/char (anchorIdx + 1)
        if (settings.enablePinyinEmoji &&
            SymbolRepository.CAT_EMOJI !in settings.disabledSymbolSuggestCategories &&
            clean.length >= 2 &&
            !isTwoLetterAbbrev
        ) {
            val emojiHits = symbolAssetsIndex.matchEmojisForPinyin(clean, limit = 6)
                .filter { it.symbol !in settings.blockedSuggestSymbols && it.symbol !in seen }
            if (emojiHits.isNotEmpty()) {
                val maxEmojis = if (isSingleSyllable) 1 else 2
                val minSlot = if (out.isNotEmpty()) 1 else 0
                val usedAnchorWords = HashSet<String>(4)
                var emittedCount = 0

                // Pass 1: anchor matching emojis immediately after their corresponding Chinese word/char
                for (emojiEntry in emojiHits) {
                    if (emittedCount >= maxEmojis) break
                    val anchorIdx = findEmojiAnchorIndex(
                        out = out,
                        emojiEntry = emojiEntry,
                        clean = clean,
                        rawInputLen = rawInput.length,
                        isSingleSyllable = isSingleSyllable,
                        usedAnchorWords = usedAnchorWords
                    )
                    if (anchorIdx < 0) continue
                    if (!seen.add(emojiEntry.symbol)) continue
                    val anchorWord = out[anchorIdx].text
                    val isDemoted = emojiEntry.symbol in settings.demotedSuggestSymbols
                    val insertIdx = if (isDemoted) {
                        maxOf(minSlot, minOf(10, out.size))
                    } else {
                        minOf(anchorIdx + 1, out.size)
                    }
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
                    usedAnchorWords.add(anchorWord)
                    emittedCount++
                }

                // Pass 2: if no emoji anchored to a Chinese candidate, allow at most 1 unanchored fallback
                if (emittedCount == 0) {
                    val fallback = if (isSingleSyllable) {
                        emojiHits.firstOrNull {
                            it.aliases.firstOrNull() == clean || it.emojiGroup == "custom"
                        }
                    } else {
                        emojiHits.firstOrNull()
                    }
                    if (fallback != null && seen.add(fallback.symbol)) {
                        val isDemoted = fallback.symbol in settings.demotedSuggestSymbols
                        val unanchoredSlot = if (isSingleSyllable) 8 else 6
                        val insertIdx = if (isDemoted) {
                            maxOf(minSlot, minOf(10, out.size))
                        } else {
                            maxOf(minSlot, minOf(unanchoredSlot, out.size))
                        }
                        out.add(
                            insertIdx,
                            ImeCandidate(
                                text = fallback.symbol,
                                commitText = fallback.symbol,
                                annotation = fallback.name,
                                consumedLength = rawInput.length,
                                isSymbol = true
                            )
                        )
                    }
                }
                if (out.size > 160) {
                    out.subList(160, out.size).clear()
                }
            }
        }

        // 9b. Optional Pinyin -> Kaomoji secondary association (respects category whitelist, block & demote; never hijacks Top-1)
        //     - Skip 2-letter non-syllable abbreviations
        //     - Emit at most 1 kaomoji
        //     - Multiline ASCII art is restricted to multi-syllable/dedicated triggers and shown as compact "[画]name"
        if (settings.enableDirectSymbolSuggest &&
            SymbolRepository.CAT_KAOMOJI !in settings.disabledSymbolSuggestCategories &&
            clean.length >= 2 &&
            !isTwoLetterAbbrev
        ) {
            val kaomojiHits = symbolAssetsIndex.matchKaomojisForPinyin(clean, limit = 4)
            val minSlot = if (out.isNotEmpty()) 1 else 0
            val defaultSlot = if (isSingleSyllable) 7 else 5
            for (kEntry in kaomojiHits) {
                if (kEntry.symbol in settings.blockedSuggestSymbols) continue
                val isMultiline = kEntry.symbol.contains('\n')
                if (isMultiline && isSingleSyllable) continue

                val displayText = if (isMultiline) {
                    val label = kEntry.name.trimStart { it.isWhitespace() || it == '\u3000' }
                        .ifEmpty {
                            kEntry.symbol.lineSequence()
                                .map { it.trimStart { ch -> ch.isWhitespace() || ch == '\u3000' } }
                                .firstOrNull { it.isNotEmpty() }
                                ?: "字符画"
                        }
                    "[画]$label"
                } else {
                    kEntry.symbol
                }
                if (!seen.add(displayText)) continue

                val isDemoted = kEntry.symbol in settings.demotedSuggestSymbols
                val insertIdx = if (isDemoted) {
                    maxOf(minSlot, minOf(11, out.size))
                } else {
                    maxOf(minSlot, minOf(defaultSlot, out.size))
                }
                out.add(
                    insertIdx,
                    ImeCandidate(
                        text = displayText,
                        commitText = kEntry.symbol,
                        annotation = if (isMultiline) "多行" else kEntry.name,
                        consumedLength = rawInput.length,
                        isSymbol = true
                    )
                )
                break
            }
            if (out.size > 160) {
                out.subList(160, out.size).clear()
            }
        }
    }

    private val singleSyllableSemanticAnchors: Map<String, Set<String>> = mapOf(
        "miao" to setOf("喵", "猫")
    )

    private fun findEmojiAnchorIndex(
        out: List<ImeCandidate>,
        emojiEntry: SymbolEntry,
        clean: String,
        rawInputLen: Int,
        isSingleSyllable: Boolean,
        usedAnchorWords: Set<String>
    ): Int {
        if (out.isEmpty()) return -1
        val name = emojiEntry.name

        fun isEligibleAnchor(cand: ImeCandidate): Boolean {
            if (cand.isSymbol) return false
            if (cand.text in usedAnchorWords) return false
            return cand.consumedLength == rawInputLen
        }

        // 1. Exact Chinese word/char match (e.g. 开心->😃, 椰子->🥥, 耶->✌️)
        for (i in out.indices) {
            val cand = out[i]
            if (isEligibleAnchor(cand) && cand.text == name) {
                return i
            }
        }

        // 2. Single-syllable reduplication / semantic anchor / containment (e.g. 猫->猫猫, 喵->🐱, 羊->公羊)
        if (isSingleSyllable) {
            val semanticChars = singleSyllableSemanticAnchors[clean]
            if (semanticChars != null && (name.contains("猫") || name.contains("喵") || emojiEntry.symbol == "🐱")) {
                for (i in out.indices) {
                    val cand = out[i]
                    if (isEligibleAnchor(cand) && cand.text in semanticChars) {
                        return i
                    }
                }
            }
            for (i in out.indices) {
                val cand = out[i]
                if (isEligibleAnchor(cand) && cand.text.length == 1 && name == cand.text + cand.text) {
                    return i
                }
            }
            for (i in out.indices) {
                val cand = out[i]
                if (isEligibleAnchor(cand) && cand.text.length == 1 && name.contains(cand.text)) {
                    return i
                }
            }
            return -1
        }

        // 3. Multi-syllable containment or 2-char suffix stem match (e.g. 加油->加油肌肉, 叶子->风吹叶落)
        for (i in out.indices) {
            val cand = out[i]
            if (isEligibleAnchor(cand) && cand.text.length >= 2 && name.contains(cand.text)) {
                return i
            }
        }
        for (i in out.indices) {
            val cand = out[i]
            if (isEligibleAnchor(cand) &&
                cand.text.length == 2 &&
                (cand.text[1] == '子' || cand.text[1] == '儿' || cand.text[1] == '头') &&
                name.contains(cand.text[0])
            ) {
                return i
            }
        }

        // 4. Multi-syllable primary-alias exact match anchored to top-1 Chinese candidate
        //    (e.g. kaixin -> 😊 笑脸 anchored right after 开心; aixin -> ❤️ 红心 right after 爱心)
        if (emojiEntry.aliases.firstOrNull() == clean) {
            val topChineseIdx = out.indexOfFirst { !it.isSymbol && it.consumedLength == rawInputLen }
            if (topChineseIdx >= 0 && out[topChineseIdx].text !in usedAnchorWords) {
                return topChineseIdx
            }
        }

        return -1
    }
}
