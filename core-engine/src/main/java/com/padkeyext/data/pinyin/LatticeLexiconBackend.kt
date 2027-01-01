package com.padkeyext.data.pinyin

import kotlin.math.ln

/**
 * Zero-allocation callback-based lexicon & bigram backend decoupling [PinyinLatticeDecoder] in
 * `:core-engine` from `:app`-layer mmap dictionaries, Room user-word tables, and extension dicts.
 */
interface LatticeLexiconBackend {
    fun isBigramLoaded(): Boolean = false
    fun resolveWordId(word: String): Int = -1
    fun resolveLastCharId(word: String): Int = -1
    fun contextualBigramBonus(contextWord: String, secondaryContextWord: String, word: String): Double = 0.0
    fun bigramBonusFast(
        prevWord: String,
        prevWordId: Int,
        prevLastCharId: Int,
        word: String,
        wordId: Int
    ): Double = 0.0

    fun forEachUserWord(
        code: String,
        now: Long,
        extraPenalty: Double,
        minWordLen: Int,
        visitor: (word: String, score: Double) -> Unit
    ) {}

    fun forEachExtWord(
        code: String,
        limit: Int,
        visitor: (word: String, weight: Int) -> Unit
    ) {}

    fun normalizedExtWeight(word: String, rawWeight: Int): Int = rawWeight

    fun forEachFullWord(
        code: String,
        syllableLen: Int,
        visitor: (word: String, weight: Int) -> Boolean
    ) {}

    fun forEachAbbrWord(
        abbr: String,
        visitor: (word: String, weight: Int, pyField: String) -> Boolean
    ) {}

    fun forEachInitialSingleChar(
        initial: Char,
        limit: Int,
        visitor: (word: String, weight: Int) -> Unit
    ) {}

    fun forEachPrefixWord(
        prefix: String,
        limit: Int,
        visitor: (word: String, weight: Int, syllableCount: Int) -> Boolean
    ) {}

    fun dictChunkScore(
        weight: Int,
        extraPenalty: Double,
        exactMultiSyllableBonus: Boolean = false
    ): Double {
        val base = ln(weight.coerceAtLeast(1).toDouble()) - 14.5
        val multiBonus = if (exactMultiSyllableBonus) 0.55 else 0.0
        return base + multiBonus + extraPenalty
    }
}

object EmptyLatticeLexiconBackend : LatticeLexiconBackend
