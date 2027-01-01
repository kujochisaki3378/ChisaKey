package com.padkeyext.data.pinyin

import android.content.Context
import com.padkeyext.AppContainer
import com.padkeyext.core.AssetBinaryBufferSource
import com.padkeyext.data.db.SymbolUsageEntity
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.symbol.CustomLexiconStore
import com.padkeyext.data.symbol.RadicalDictIndex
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
    activeHooks = AppContainer.current.pinyinDisplayHooks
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
    customEntries: List<String>,
    dictIndex: PinyinDictIndex = AppContainer.current.pinyinDictIndex
): List<String> = matchCustomPersonNames(cleanInput, customEntries) { ch ->
    dictIndex.lookupPinyinsForChar(ch)
}

suspend fun PinyinCollocationLm.ensureLoaded(
    context: Context,
    externalGramManager: ExternalGramManager = AppContainer.current.externalGramManager
) {
    if (!isBuiltInLoaded()) {
        withContext(Dispatchers.IO) {
            loadBuiltInFromSource(AssetBinaryBufferSource(context, PinyinCollocationLm.ASSET_NAME))
        }
    }
    withContext(Dispatchers.IO) {
        externalGramManager.init(context)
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
    secondaryContextWord: String = "",
    backend: LatticeLexiconBackend = defaultBackend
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
    backend = backend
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
    secondaryContextWord: String = "",
    backend: LatticeLexiconBackend = defaultBackend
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
    backend = backend
)

/**
 * `:app` implementation of [PinyinDisplayHooks], wired by [AppContainer] and also supporting
 * zero-arg `ServiceLoader` SPI discovery for `:core-engine` standalone tests.
 */
class AppPinyinDisplayHooks(
    private val dictIndexProvider: () -> PinyinDictIndex,
    private val appPrefsProvider: () -> AppPrefs,
    private val radicalDictIndexProvider: () -> RadicalDictIndex
) : PinyinDisplayHooks {
    constructor() : this(
        dictIndexProvider = { AppContainer.current.pinyinDictIndex },
        appPrefsProvider = { AppContainer.current.appPrefs },
        radicalDictIndexProvider = { AppContainer.current.radicalDictIndex }
    )

    constructor(
        dictIndex: PinyinDictIndex,
        appPrefs: AppPrefs,
        radicalDictIndex: RadicalDictIndex
    ) : this(
        dictIndexProvider = { dictIndex },
        appPrefsProvider = { appPrefs },
        radicalDictIndexProvider = { radicalDictIndex }
    )

    override fun formatRadicalComposingDisplay(rawInput: String): ComposingDisplayInfo =
        PinyinExtraRecall.formatRadicalComposingDisplay(rawInput, radicalDictIndexProvider())

    override fun hasFullDictMatch(code: String): Boolean =
        dictIndexProvider().lookupFull(code).isNotEmpty()

    override fun defaultTypoCorrectionEnabled(): Boolean =
        appPrefsProvider().settings.value.enablePinyinTypoCorrection
}

/**
 * `:app` implementation of [VModeDataProvider], bridging [VModeEngine] in `:core-engine` to
 * [CustomLexiconStore], [SymbolAssetsIndex], and [SymbolRepository].
 */
class AppVModeDataProvider(
    private val customLexiconStoreProvider: () -> CustomLexiconStore,
    private val symbolAssetsIndexProvider: () -> SymbolAssetsIndex,
    private val symbolRepositoryProvider: () -> SymbolRepository
) : VModeDataProvider {
    constructor() : this(
        customLexiconStoreProvider = { AppContainer.current.customLexiconStore },
        symbolAssetsIndexProvider = { AppContainer.current.symbolAssetsIndex },
        symbolRepositoryProvider = { AppContainer.current.symbolRepository }
    )

    constructor(
        customLexiconStore: CustomLexiconStore,
        symbolAssetsIndex: SymbolAssetsIndex,
        symbolRepository: SymbolRepository
    ) : this(
        customLexiconStoreProvider = { customLexiconStore },
        symbolAssetsIndexProvider = { symbolAssetsIndex },
        symbolRepositoryProvider = { symbolRepository }
    )

    @Suppress("UNCHECKED_CAST")
    private fun toUsageMap(raw: Map<String, Any>): Map<String, SymbolUsageEntity> =
        if (raw.isEmpty()) emptyMap() else raw as Map<String, SymbolUsageEntity>

    override fun searchCustomVByPrefix(sub: String, limit: Int): List<VModeCustomHit> =
        customLexiconStoreProvider().searchCustomVByPrefix(sub, limit).map {
            VModeCustomHit(it.groupTitle, it.groupPrefix, it.item)
        }

    override fun searchAllCustomVItems(query: String, limit: Int): List<VModeCustomHit> =
        customLexiconStoreProvider().searchAllCustomVItems(query, limit).map {
            VModeCustomHit(it.groupTitle, it.groupPrefix, it.item)
        }

    override fun searchKaomoji(
        query: String,
        usageMap: Map<String, Any>,
        nowMs: Long,
        limit: Int,
        compactLayout: ChineseKeyLayout
    ): List<VModeSymbolItem> =
        symbolAssetsIndexProvider().searchKaomoji(query, toUsageMap(usageMap), nowMs, limit, compactLayout)
            .map { VModeSymbolItem(it.symbol, it.name) }

    override fun searchEmoji(
        query: String,
        usageMap: Map<String, Any>,
        nowMs: Long,
        limit: Int,
        compactLayout: ChineseKeyLayout
    ): List<VModeSymbolItem> =
        symbolAssetsIndexProvider().searchEmoji(query, toUsageMap(usageMap), nowMs, limit, compactLayout)
            .map { VModeSymbolItem(it.symbol, it.name) }

    override fun searchCuratedSymbols(
        query: String,
        usageMap: Map<String, Any>,
        nowMs: Long,
        limit: Int
    ): List<VModeSymbolItem> =
        symbolRepositoryProvider().searchCuratedSymbols(query, toUsageMap(usageMap), nowMs, limit)
            .map { VModeSymbolItem(it.symbol, it.name) }
}

/**
 * Zero-allocation `:app` backend bridging [PinyinLatticeDecoder] in `:core-engine` to
 * [PinyinDictIndex], [PinyinBigramIndex], [ExtensionDictManager], and [PinyinEngine].
 */
class AppLatticeLexiconBackend(
    private val dictIndexProvider: () -> PinyinDictIndex,
    private val bigramIndexProvider: () -> PinyinBigramIndex,
    private val extensionDictManagerProvider: () -> ExtensionDictManager,
    private val pinyinEngineProvider: () -> PinyinEngine
) : LatticeLexiconBackend {
    constructor() : this(
        dictIndexProvider = { AppContainer.current.pinyinDictIndex },
        bigramIndexProvider = { AppContainer.current.pinyinBigramIndex },
        extensionDictManagerProvider = { AppContainer.current.extensionDictManager },
        pinyinEngineProvider = { AppContainer.current.pinyinEngine }
    )

    constructor(
        dictIndex: PinyinDictIndex,
        bigramIndex: PinyinBigramIndex,
        extensionDictManager: ExtensionDictManager,
        pinyinEngineProvider: () -> PinyinEngine
    ) : this(
        dictIndexProvider = { dictIndex },
        bigramIndexProvider = { bigramIndex },
        extensionDictManagerProvider = { extensionDictManager },
        pinyinEngineProvider = pinyinEngineProvider
    )

    override fun isBigramLoaded(): Boolean = bigramIndexProvider().isLoaded()
    override fun resolveWordId(word: String): Int = bigramIndexProvider().resolveWordId(word)
    override fun resolveLastCharId(word: String): Int = bigramIndexProvider().resolveLastCharId(word)
    override fun contextualBigramBonus(contextWord: String, secondaryContextWord: String, word: String): Double =
        bigramIndexProvider().contextualBigramBonus(contextWord, secondaryContextWord, word)

    override fun bigramBonusFast(
        prevWord: String,
        prevWordId: Int,
        prevLastCharId: Int,
        word: String,
        wordId: Int
    ): Double = bigramIndexProvider().bigramBonusFast(prevWord, prevWordId, prevLastCharId, word, wordId)

    override fun forEachUserWord(
        code: String,
        now: Long,
        extraPenalty: Double,
        minWordLen: Int,
        visitor: (word: String, score: Double) -> Unit
    ) {
        val engine = pinyinEngineProvider()
        val userWords = engine.lookupUserWords(code)
        for (ui in userWords.indices) {
            val uw = userWords[ui]
            if (uw.word.length >= minWordLen) {
                visitor(uw.word, engine.userChunkScore(uw, now, extraPenalty))
            }
        }
    }

    override fun forEachExtWord(
        code: String,
        limit: Int,
        visitor: (word: String, weight: Int) -> Unit
    ) {
        val extWords = extensionDictManagerProvider().lookup(code)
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
        dictIndexProvider().forEachFullWord(code, syllableLen, visitor)
    }

    override fun forEachAbbrWord(
        abbr: String,
        visitor: (word: String, weight: Int, pyField: String) -> Boolean
    ) {
        val matches = dictIndexProvider().lookupAbbr(abbr)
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
        val chars = dictIndexProvider().lookupInitialSingleChars(initial, limit = limit)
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
        val list = dictIndexProvider().lookupPrefix(prefix, limit = limit)
        for (pi in list.indices) {
            val dw = list[pi]
            if (!visitor(dw.word, dw.weight, dw.syllableCount)) break
        }
    }

    override fun dictChunkScore(
        weight: Int,
        extraPenalty: Double,
        exactMultiSyllableBonus: Boolean
    ): Double = pinyinEngineProvider().dictChunkScore(weight, extraPenalty, exactMultiSyllableBonus)
}
