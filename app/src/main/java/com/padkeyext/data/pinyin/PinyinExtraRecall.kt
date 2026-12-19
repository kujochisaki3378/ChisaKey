package com.padkeyext.data.pinyin

import com.padkeyext.data.db.SymbolUsageEntity
import com.padkeyext.data.english.EnglishDictIndex
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.symbol.RadicalDictIndex
import com.padkeyext.data.symbol.SymbolAssetsIndex
import com.padkeyext.data.symbol.SymbolRepository

/**
 * Pluggable non-core-pinyin recall sources (URL/email detection, inline `u` radical lookup,
 * bilingual English bonus, direct symbols, chemical formulas, Emoji & Kaomoji) extracted from
 * [PinyinEngine] so adding or removing auxiliary recall sources stays isolated.
 */
internal object PinyinExtraRecall {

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

    fun formatRadicalComposingDisplay(rawInput: String): ComposingDisplayInfo {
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

    fun queryRadicalCandidates(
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
     * Appends secondary auxiliary candidates (bilingual English, direct symbols, chemistry formulas,
     * Emoji, and Kaomoji) without hijacking core Chinese Top-1 ranking.
     */
    fun appendAuxiliaryCandidates(
        rawInput: String,
        clean: String,
        rawInvalid: Int,
        settings: PadKeySettings,
        out: MutableList<ImeCandidate>,
        seen: MutableSet<String>
    ) {
        fun addUnique(candidate: ImeCandidate): Boolean {
            if (out.size >= 160) return false
            if (seen.add(candidate.text)) {
                out.add(candidate)
                return true
            }
            return false
        }

        // 7. Bilingual bonus: valid English word typed in Chinese mode as secondary candidate
        if (clean.length >= 3 && EnglishDictIndex.isExactWord(clean)) {
            addUnique(ImeCandidate(text = clean, consumedLength = rawInput.length))
        }

        // 8. Direct non-v math / physics / Greek / unit symbol association (respects master switch, category filter, block & demote)
        val directSymbols = SymbolRepository.matchDirectSymbols(clean, englishMode = false, settings = settings)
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

        // 9. Optional Pinyin -> Emoji secondary association (supports multi-match, e.g. yezi -> 🥥 & 🍃, ye -> ✌️)
        if (settings.enablePinyinEmoji &&
            SymbolRepository.CAT_EMOJI !in settings.disabledSymbolSuggestCategories &&
            clean.length >= 2
        ) {
            val emojiHits = SymbolAssetsIndex.matchEmojisForPinyin(clean, limit = 3)
            val minSlot = if (out.isNotEmpty()) 1 else 0
            var normalIdx = maxOf(minSlot, minOf(4, out.size))
            for (emojiEntry in emojiHits) {
                if (emojiEntry.symbol !in settings.blockedSuggestSymbols && seen.add(emojiEntry.symbol)) {
                    val isDemoted = emojiEntry.symbol in settings.demotedSuggestSymbols
                    val insertIdx = if (isDemoted) {
                        maxOf(minSlot, minOf(10, out.size))
                    } else {
                        minOf(normalIdx, out.size)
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
                    if (!isDemoted) normalIdx++
                }
            }
        }

        // 9b. Optional Pinyin -> Kaomoji secondary association (respects category whitelist, block & demote; never hijacks Top-1)
        if (settings.enableDirectSymbolSuggest &&
            SymbolRepository.CAT_KAOMOJI !in settings.disabledSymbolSuggestCategories &&
            clean.length >= 2
        ) {
            val kaomojiHits = SymbolAssetsIndex.matchKaomojisForPinyin(clean, limit = 2)
            val minSlot = if (out.isNotEmpty()) 1 else 0
            var normalIdx = maxOf(minSlot, minOf(5, out.size))
            for (kEntry in kaomojiHits) {
                if (kEntry.symbol !in settings.blockedSuggestSymbols && seen.add(kEntry.symbol)) {
                    val isDemoted = kEntry.symbol in settings.demotedSuggestSymbols
                    val insertIdx = if (isDemoted) {
                        maxOf(minSlot, minOf(11, out.size))
                    } else {
                        minOf(normalIdx, out.size)
                    }
                    out.add(
                        insertIdx,
                        ImeCandidate(
                            text = kEntry.symbol,
                            commitText = kEntry.symbol,
                            annotation = kEntry.name,
                            consumedLength = rawInput.length,
                            isSymbol = true
                        )
                    )
                    if (!isDemoted) normalIdx++
                }
            }
        }
    }
}
