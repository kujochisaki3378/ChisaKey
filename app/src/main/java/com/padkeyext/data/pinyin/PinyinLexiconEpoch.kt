package com.padkeyext.data.pinyin

import java.util.concurrent.atomic.AtomicLong

/**
 * Explicit monotonic epoch tracking changes to static mmap dictionaries, language models,
 * user-learned words/bigrams, extension dictionaries, and session demotions.
 *
 * [PinyinLatticeDecoder] embeds [current] into its prefix-cache key so callers never need
 * to reach into the decoder directly when lexicon state mutates.
 */
internal object PinyinLexiconEpoch {
    private val epoch = AtomicLong(0L)

    fun current(): Long = epoch.get()

    fun bump(): Long = epoch.incrementAndGet()
}
