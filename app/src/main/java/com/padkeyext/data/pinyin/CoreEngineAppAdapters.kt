package com.padkeyext.data.pinyin

import android.content.Context
import com.padkeyext.core.AssetBinaryBufferSource
import com.padkeyext.data.db.SymbolUsageEntity
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.symbol.CustomLexiconStore
import com.padkeyext.data.symbol.SymbolAssetsIndex
import com.padkeyext.data.symbol.SymbolRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Single immutable `@Volatile` reference cache bridging `:app`'s [PadKeySettings] to
 * `:core-engine`'s [DecoderOptions] with zero torn-read race conditions.
 */
private val decoderOptionsCache = DecoderOptions.IdentityCache<PadKeySettings>()

fun DecoderOptions.Companion.from(settings: PadKeySettings): DecoderOptions =
    decoderOptionsCache.getOrBuild(settings) { s ->
        DecoderOptions(
            fuzzyRetroflex = s.fuzzyRetroflex,
            fuzzyNasal = s.fuzzyNasal,
            fuzzyInitialNLFR = s.fuzzyInitialNLFR,
            fuzzyDisabledPairs = s.fuzzyDisabledPairs,
            hidePersonNameCandidates = s.hidePersonNameCandidates,
            enablePinyinTypoCorrection = s.enablePinyinTypoCorrection
        )
    }

fun PinyinFuzzyCorrector.expandSyllable(
    syl: String,
    settings: PadKeySettings
): List<Pair<String, Double>> = expandSyllable(syl, DecoderOptions.from(settings))

fun PinyinFuzzyCorrector.expandChunkCodes(
    syllables: List<String>,
    settings: PadKeySettings,
    maxCombos: Int = 20
): List<Pair<String, Double>> = expandChunkCodes(syllables, DecoderOptions.from(settings), maxCombos)

fun PinyinDisplayFormatter.formatComposingDisplay(
    rawInput: String,
    settings: PadKeySettings
): ComposingDisplayInfo = formatComposingDisplay(
    rawInput = rawInput,
    enablePinyinTypoCorrection = settings.enablePinyinTypoCorrection,
    activeHooks = AppPinyinDisplayHooks
)

fun PinyinDisplayFormatter.expandFuzzyAbbrs(
    spanSyllables: List<String>,
    settings: PadKeySettings,
    maxKeys: Int = 4
): List<String> = expandFuzzyAbbrs(spanSyllables, DecoderOptions.from(settings), maxKeys)

fun PinyinDisplayFormatter.matchMixedSyllables(
    pyField: String,
    spanSyllables: List<String>,
    settings: PadKeySettings
): Double? = matchMixedSyllables(pyField, spanSyllables, DecoderOptions.from(settings))

fun ChinesePersonNameFilter.matchCustomPersonNames(
    cleanInput: String,
    customEntries: List<String>
): List<String> = matchCustomPersonNames(cleanInput, customEntries) { ch ->
    PinyinDictIndex.lookupPinyinsForChar(ch)
}

suspend fun PinyinCollocationLm.ensureLoaded(context: Context) {
    if (!isBuiltInLoaded()) {
        withContext(Dispatchers.IO) {
            loadBuiltInFromSource(AssetBinaryBufferSource(context, PinyinCollocationLm.ASSET_NAME))
        }
    }
    withContext(Dispatchers.IO) {
        ExternalGramManager.init(context)
    }
}

fun PinyinLatticeDecoder.composeLatticeSentences(
    rawInput: String,
    settings: PadKeySettings,
    now: Long = System.currentTimeMillis(),
    beamWidth: Int = PinyinLatticeDecoder.LATTICE_BEAM_WIDTH,
    maxResults: Int = PinyinLatticeDecoder.LATTICE_MAX_SENTENCE_RESULTS,
    allowPhraseCalibration: Boolean = true,
    contextWord: String = "",
    customPersonNameSet: Set<String> = emptySet(),
    secondaryContextWord: String = ""
): List<Pair<String, Double>> = composeLatticeSentencesDetailed(
    rawInput = rawInput,
    options = DecoderOptions.from(settings),
    now = now,
    beamWidth = beamWidth,
    maxResults = maxResults,
    allowPhraseCalibration = allowPhraseCalibration,
    contextWord = contextWord,
    customPersonNameSet = customPersonNameSet,
    secondaryContextWord = secondaryContextWord,
    backend = AppLatticeLexiconBackend
).map { it.text to it.score }

fun PinyinLatticeDecoder.composeLatticeSentencesDetailed(
    rawInput: String,
    settings: PadKeySettings,
    now: Long = System.currentTimeMillis(),
    beamWidth: Int = PinyinLatticeDecoder.LATTICE_BEAM_WIDTH,
    maxResults: Int = PinyinLatticeDecoder.LATTICE_MAX_SENTENCE_RESULTS,
    allowPhraseCalibration: Boolean = true,
    contextWord: String = "",
    customPersonNameSet: Set<String> = emptySet(),
    secondaryContextWord: String = ""
): List<PinyinLatticeDecoder.LatticeSentence> = composeLatticeSentencesDetailed(
    rawInput = rawInput,
    options = DecoderOptions.from(settings),
    now = now,
    beamWidth = beamWidth,
    maxResults = maxResults,
    allowPhraseCalibration = allowPhraseCalibration,
    contextWord = contextWord,
    customPersonNameSet = customPersonNameSet,
    secondaryContextWord = secondaryContextWord,
    backend = AppLatticeLexiconBackend
)

/**
 * `:app` implementation of [PinyinDisplayHooks], auto-discovered by `:core-engine` via
 * `ServiceLoader` (and explicitly wired in `PadKeyExtApp.onCreate`).
 */
class AppPinyinDisplayHooks : PinyinDisplayHooks {
    override fun formatRadicalComposingDisplay(rawInput: String): ComposingDisplayInfo =
        PinyinExtraRecall.formatRadicalComposingDisplay(rawInput)

    override fun hasFullDictMatch(code: String): Boolean =
        PinyinDictIndex.lookupFull(code).isNotEmpty()

    override fun defaultTypoCorrectionEnabled(): Boolean =
        AppPrefs.settings.value.enablePinyinTypoCorrection

    companion object : PinyinDisplayHooks {
        private val instance = AppPinyinDisplayHooks()
        override fun formatRadicalComposingDisplay(rawInput: String): ComposingDisplayInfo =
            instance.formatRadicalComposingDisplay(rawInput)
        override fun hasFullDictMatch(code: String): Boolean = instance.hasFullDictMatch(code)
        override fun defaultTypoCorrectionEnabled(): Boolean = instance.defaultTypoCorrectionEnabled()
    }
}

/**
 * `:app` implementation of [VModeDataProvider], bridging [VModeEngine] in `:core-engine` to
 * [CustomLexiconStore], [SymbolAssetsIndex], and [SymbolRepository].
 */
class AppVModeDataProvider : VModeDataProvider {
    @Suppress("UNCHECKED_CAST")
    private fun toUsageMap(raw: Map<String, Any>): Map<String, SymbolUsageEntity> =
        if (raw.isEmpty()) emptyMap() else raw as Map<String, SymbolUsageEntity>

    override fun searchCustomVByPrefix(sub: String, limit: Int): List<VModeCustomHit> =
        CustomLexiconStore.searchCustomVByPrefix(sub, limit).map {
            VModeCustomHit(it.groupTitle, it.groupPrefix, it.item)
        }

    override fun searchAllCustomVItems(query: String, limit: Int): List<VModeCustomHit> =
        CustomLexiconStore.searchAllCustomVItems(query, limit).map {
            VModeCustomHit(it.groupTitle, it.groupPrefix, it.item)
        }

    override fun searchKaomoji(
        query: String,
        usageMap: Map<String, Any>,
        nowMs: Long,
        limit: Int,
        compactLayout: ChineseKeyLayout
    ): List<VModeSymbolItem> =
        SymbolAssetsIndex.searchKaomoji(query, toUsageMap(usageMap), nowMs, limit, compactLayout)
            .map { VModeSymbolItem(it.symbol, it.name) }

    override fun searchEmoji(
        query: String,
        usageMap: Map<String, Any>,
        nowMs: Long,
        limit: Int,
        compactLayout: ChineseKeyLayout
    ): List<VModeSymbolItem> =
        SymbolAssetsIndex.searchEmoji(query, toUsageMap(usageMap), nowMs, limit, compactLayout)
            .map { VModeSymbolItem(it.symbol, it.name) }

    override fun searchCuratedSymbols(
        query: String,
        usageMap: Map<String, Any>,
        nowMs: Long,
        limit: Int
    ): List<VModeSymbolItem> =
        SymbolRepository.searchCuratedSymbols(query, toUsageMap(usageMap), nowMs, limit)
            .map { VModeSymbolItem(it.symbol, it.name) }

    companion object : VModeDataProvider {
        private val instance = AppVModeDataProvider()
        override fun searchCustomVByPrefix(sub: String, limit: Int) = instance.searchCustomVByPrefix(sub, limit)
        override fun searchAllCustomVItems(query: String, limit: Int) = instance.searchAllCustomVItems(query, limit)
        override fun searchKaomoji(query: String, usageMap: Map<String, Any>, nowMs: Long, limit: Int, compactLayout: ChineseKeyLayout) =
            instance.searchKaomoji(query, usageMap, nowMs, limit, compactLayout)
        override fun searchEmoji(query: String, usageMap: Map<String, Any>, nowMs: Long, limit: Int, compactLayout: ChineseKeyLayout) =
            instance.searchEmoji(query, usageMap, nowMs, limit, compactLayout)
        override fun searchCuratedSymbols(query: String, usageMap: Map<String, Any>, nowMs: Long, limit: Int) =
            instance.searchCuratedSymbols(query, usageMap, nowMs, limit)
    }
}

/**
 * Zero-allocation `:app` backend bridging [PinyinLatticeDecoder] in `:core-engine` to
 * [PinyinDictIndex], [PinyinBigramIndex], [ExtensionDictManager], and [PinyinEngine].
 */
class AppLatticeLexiconBackend : LatticeLexiconBackend {
    override fun isBigramLoaded(): Boolean = PinyinBigramIndex.isLoaded()
    override fun resolveWordId(word: String): Int = PinyinBigramIndex.resolveWordId(word)
    override fun resolveLastCharId(word: String): Int = PinyinBigramIndex.resolveLastCharId(word)
    override fun contextualBigramBonus(contextWord: String, secondaryContextWord: String, word: String): Double =
        PinyinBigramIndex.contextualBigramBonus(contextWord, secondaryContextWord, word)

    override fun bigramBonusFast(
        prevWord: String,
        prevWordId: Int,
        prevLastCharId: Int,
        word: String,
        wordId: Int
    ): Double = PinyinBigramIndex.bigramBonusFast(prevWord, prevWordId, prevLastCharId, word, wordId)

    override fun forEachUserWord(
        code: String,
        now: Long,
        extraPenalty: Double,
        minWordLen: Int,
        visitor: (word: String, score: Double) -> Unit
    ) {
        val userWords = PinyinEngine.lookupUserWords(code)
        for (ui in userWords.indices) {
            val uw = userWords[ui]
            if (uw.word.length >= minWordLen) {
                visitor(uw.word, PinyinEngine.userChunkScore(uw, now, extraPenalty))
            }
        }
    }

    override fun forEachExtWord(
        code: String,
        limit: Int,
        visitor: (word: String, weight: Int) -> Unit
    ) {
        val extWords = ExtensionDictManager.lookup(code)
        val extLimit = minOf(limit, extWords.size)
        for (ei in 0 until extLimit) {
            val pair = extWords[ei]
            visitor(pair.first, pair.second)
        }
    }

    override fun normalizedExtWeight(word: String, rawWeight: Int): Int =
        ExtensionDictManager.normalizedExtWeight(word, rawWeight)

    override fun forEachFullWord(
        code: String,
        syllableLen: Int,
        visitor: (word: String, weight: Int) -> Boolean
    ) {
        PinyinDictIndex.forEachFullWord(code, syllableLen, visitor)
    }

    override fun forEachAbbrWord(
        abbr: String,
        visitor: (word: String, weight: Int, pyField: String) -> Boolean
    ) {
        val matches = PinyinDictIndex.lookupAbbr(abbr)
        for (mi in matches.indices) {
            val dw = matches[mi]
            if (!visitor(dw.word, dw.weight, dw.pyField)) break
        }
    }

    override fun forEachInitialSingleChar(
        initial: Char,
        limit: Int,
        visitor: (word: String, weight: Int) -> Unit
    ) {
        val chars = PinyinDictIndex.lookupInitialSingleChars(initial, limit = limit)
        for (ci in chars.indices) {
            val dw = chars[ci]
            visitor(dw.word, dw.weight)
        }
    }

    override fun forEachPrefixWord(
        prefix: String,
        limit: Int,
        visitor: (word: String, weight: Int, syllableCount: Int) -> Boolean
    ) {
        val list = PinyinDictIndex.lookupPrefix(prefix, limit = limit)
        for (pi in list.indices) {
            val dw = list[pi]
            if (!visitor(dw.word, dw.weight, dw.syllableCount)) break
        }
    }

    override fun dictChunkScore(
        weight: Int,
        extraPenalty: Double,
        exactMultiSyllableBonus: Boolean
    ): Double = PinyinEngine.dictChunkScore(weight, extraPenalty, exactMultiSyllableBonus)

    companion object : LatticeLexiconBackend {
        private val instance = AppLatticeLexiconBackend()
        override fun isBigramLoaded() = instance.isBigramLoaded()
        override fun resolveWordId(word: String) = instance.resolveWordId(word)
        override fun resolveLastCharId(word: String) = instance.resolveLastCharId(word)
        override fun contextualBigramBonus(contextWord: String, secondaryContextWord: String, word: String) =
            instance.contextualBigramBonus(contextWord, secondaryContextWord, word)
        override fun bigramBonusFast(prevWord: String, prevWordId: Int, prevLastCharId: Int, word: String, wordId: Int) =
            instance.bigramBonusFast(prevWord, prevWordId, prevLastCharId, word, wordId)
        override fun forEachUserWord(code: String, now: Long, extraPenalty: Double, minWordLen: Int, visitor: (String, Double) -> Unit) =
            instance.forEachUserWord(code, now, extraPenalty, minWordLen, visitor)
        override fun forEachExtWord(code: String, limit: Int, visitor: (String, Int) -> Unit) =
            instance.forEachExtWord(code, limit, visitor)
        override fun normalizedExtWeight(word: String, rawWeight: Int) = instance.normalizedExtWeight(word, rawWeight)
        override fun forEachFullWord(code: String, syllableLen: Int, visitor: (String, Int) -> Boolean) =
            instance.forEachFullWord(code, syllableLen, visitor)
        override fun forEachAbbrWord(abbr: String, visitor: (String, Int, String) -> Boolean) =
            instance.forEachAbbrWord(abbr, visitor)
        override fun forEachInitialSingleChar(initial: Char, limit: Int, visitor: (String, Int) -> Unit) =
            instance.forEachInitialSingleChar(initial, limit, visitor)
        override fun forEachPrefixWord(prefix: String, limit: Int, visitor: (String, Int, Int) -> Boolean) =
            instance.forEachPrefixWord(prefix, limit, visitor)
        override fun dictChunkScore(weight: Int, extraPenalty: Double, exactMultiSyllableBonus: Boolean) =
            instance.dictChunkScore(weight, extraPenalty, exactMultiSyllableBonus)
    }
}
