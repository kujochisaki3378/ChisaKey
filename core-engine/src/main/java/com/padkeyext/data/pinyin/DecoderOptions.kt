package com.padkeyext.data.pinyin

/**
 * Lightweight immutable decoder configuration subset extracted from host settings.
 * Contains only the ~9 fields needed by lattice decoding, fuzzy expansion, and candidate filtering.
 */
data class DecoderOptions(
    val fuzzyRetroflex: Boolean = false,
    val fuzzyNasal: Boolean = false,
    val fuzzyInitialNLFR: Boolean = false,
    val fuzzyDisabledPairs: Set<String> = emptySet(),
    val hidePersonNameCandidates: Boolean = true,
    val enablePinyinTypoCorrection: Boolean = true,
    val allowPhraseCalibration: Boolean = true,
    val enableMixedAbbr: Boolean = true,
    val enableFullSentence: Boolean = true
) {
    val hasAnyFuzzy: Boolean = fuzzyRetroflex || fuzzyNasal || fuzzyInitialNLFR

    private val disabledMask: Int = if (fuzzyDisabledPairs.isEmpty()) {
        0
    } else {
        var mask = 0
        if ("z_zh" in fuzzyDisabledPairs) mask = mask or MASK_Z_ZH
        if ("c_ch" in fuzzyDisabledPairs) mask = mask or MASK_C_CH
        if ("s_sh" in fuzzyDisabledPairs) mask = mask or MASK_S_SH
        if ("an_ang" in fuzzyDisabledPairs) mask = mask or MASK_AN_ANG
        if ("en_eng" in fuzzyDisabledPairs) mask = mask or MASK_EN_ENG
        if ("in_ing" in fuzzyDisabledPairs) mask = mask or MASK_IN_ING
        if ("n_l" in fuzzyDisabledPairs) mask = mask or MASK_N_L
        if ("r_l" in fuzzyDisabledPairs) mask = mask or MASK_R_L
        if ("f_h" in fuzzyDisabledPairs) mask = mask or MASK_F_H
        mask
    }

    @Volatile
    private var cachedNonFuzzy: DecoderOptions? = null

    fun isFuzzyPairEnabled(pairId: String): Boolean {
        if (fuzzyDisabledPairs.isEmpty()) return true
        return when (pairId) {
            "z_zh" -> (disabledMask and MASK_Z_ZH) == 0
            "c_ch" -> (disabledMask and MASK_C_CH) == 0
            "s_sh" -> (disabledMask and MASK_S_SH) == 0
            "an_ang" -> (disabledMask and MASK_AN_ANG) == 0
            "en_eng" -> (disabledMask and MASK_EN_ENG) == 0
            "in_ing" -> (disabledMask and MASK_IN_ING) == 0
            "n_l" -> (disabledMask and MASK_N_L) == 0
            "r_l" -> (disabledMask and MASK_R_L) == 0
            "f_h" -> (disabledMask and MASK_F_H) == 0
            else -> pairId !in fuzzyDisabledPairs
        }
    }

    fun withoutFuzzy(): DecoderOptions {
        if (!hasAnyFuzzy) return this
        cachedNonFuzzy?.let { return it }
        val built = copy(
            fuzzyRetroflex = false,
            fuzzyNasal = false,
            fuzzyInitialNLFR = false,
            fuzzyDisabledPairs = emptySet()
        )
        cachedNonFuzzy = built
        return built
    }

    /**
     * Thread-safe single-reference identity cache (`@Volatile` immutable entry) so callers mapping
     * arbitrary settings snapshots to [DecoderOptions] never experience dual-volatile torn reads.
     */
    class IdentityCache<K : Any> {
        private class Entry<K : Any>(val key: K, val options: DecoderOptions)

        @Volatile
        private var cached: Entry<K>? = null

        fun getOrBuild(key: K, builder: (K) -> DecoderOptions): DecoderOptions {
            val snapshot = cached
            if (snapshot != null && snapshot.key === key) {
                return snapshot.options
            }
            val built = builder(key)
            cached = Entry(key, built)
            return built
        }

        fun clear() {
            cached = null
        }
    }

    companion object {
        private const val MASK_Z_ZH = 1 shl 0
        private const val MASK_C_CH = 1 shl 1
        private const val MASK_S_SH = 1 shl 2
        private const val MASK_AN_ANG = 1 shl 3
        private const val MASK_EN_ENG = 1 shl 4
        private const val MASK_IN_ING = 1 shl 5
        private const val MASK_N_L = 1 shl 6
        private const val MASK_R_L = 1 shl 7
        private const val MASK_F_H = 1 shl 8
    }
}
