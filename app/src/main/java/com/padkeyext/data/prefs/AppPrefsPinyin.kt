package com.padkeyext.data.prefs

import com.padkeyext.data.pinyin.ShuangpinScheme

interface AppPrefsPinyinOps {
    fun setChinesePunctuation(enabled: Boolean)
    fun setFuzzyRetroflex(enabled: Boolean)
    fun setFuzzyNasal(enabled: Boolean)
    fun setFuzzyInitialNLFR(enabled: Boolean)
    fun setFuzzyMasterEnabled(enabled: Boolean)
    fun setFuzzyDisabledPairs(pairs: Set<String>)
    fun setFuzzyPairEnabled(pairId: String, enabled: Boolean)
    fun setEnableCloudPinyin(enabled: Boolean)
    fun setCloudPinyinProvider(provider: CloudPinyinProvider)
    fun setEnableEnglishPrediction(enabled: Boolean)
    fun setEnableEnglishAutoSpace(enabled: Boolean)
    fun setEnableEnglishAutoCorrect(enabled: Boolean)
    fun setEnableEnglishAutoCap(enabled: Boolean)
    fun setEnableEnglishDoubleSpacePeriod(enabled: Boolean)
    fun setEnablePinyinEmoji(enabled: Boolean)
    fun setEnablePinyinTypoCorrection(enabled: Boolean)
    fun setEnableInlineComposing(enabled: Boolean)
    fun setEnableTraditionalChinese(enabled: Boolean)
    fun setEnableSingleCharLearning(enabled: Boolean)
    fun setEnableMixedCnEnInput(enabled: Boolean)
    fun setEnableAutoPairBrackets(enabled: Boolean)
    fun setEnableAutoSpaceCjkLatin(enabled: Boolean)
    fun setEnableAutoSpaceMathOperators(enabled: Boolean)
    fun setEnableSmartDigitPunct(enabled: Boolean)
    fun setEnableChemPinyinSuggest(enabled: Boolean)
    fun setShuangpinScheme(scheme: ShuangpinScheme)
    fun setShuangpinDisplayRawKeys(enabled: Boolean)
    fun upsertCustomNextWordRule(trigger: String, candidates: List<String>)
    fun removeCustomNextWordRule(trigger: String)
    fun setHidePersonNameCandidates(enabled: Boolean)
    fun addCustomPersonName(entry: String)
    fun removeCustomPersonName(entry: String)
    fun resolveCustomNextWordCandidates(
        contextText: CharSequence?,
        rules: Map<String, List<String>>? = null
    ): List<String>
    fun setSyncSoftHwInputSettings(sync: Boolean)
    fun setHwNextWordPredictionIndependent(enabled: Boolean)
    fun setHwPostDeleteModeIndependent(mode: PostDeleteMode)
    fun setEnableNextWordPrediction(enabled: Boolean)
    fun setNextWordPrediction(isSoft: Boolean, enabled: Boolean)
    fun setEnablePostDeleteCorrection(enabled: Boolean)
    fun setPostDeleteMode(isSoft: Boolean, mode: PostDeleteMode)
    fun setLastHotwordSyncTime(timestamp: Long)
    fun setEnabledExtDictPacks(packIds: Set<String>)
}

internal class AppPrefsPinyinOpsImpl(
    private val storeProvider: () -> AppPrefsCoreStore
) : AppPrefsPinyinOps {

    private val store: AppPrefsCoreStore get() = storeProvider()

    private val fuzzyRetroflexPairIds = setOf("z_zh", "c_ch", "s_sh")
    private val fuzzyNasalPairIds = setOf("an_ang", "en_eng", "in_ing")
    private val fuzzyInitialPairIds = setOf("n_l", "f_h", "r_l")

    override fun setChinesePunctuation(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_CHINESE_PUNCT, enabled) },
        { it.copy(chinesePunctuation = enabled) }
    )

    override fun setFuzzyRetroflex(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_FUZZY_RETROFLEX, enabled) },
        { it.copy(fuzzyRetroflex = enabled) }
    )

    override fun setFuzzyNasal(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_FUZZY_NASAL, enabled) },
        { it.copy(fuzzyNasal = enabled) }
    )

    override fun setFuzzyInitialNLFR(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_FUZZY_NLFR, enabled) },
        { it.copy(fuzzyInitialNLFR = enabled) }
    )

    override fun setFuzzyMasterEnabled(enabled: Boolean) = store.persistAndUpdate(
        {
            putBoolean(KEY_FUZZY_RETROFLEX, enabled)
            putBoolean(KEY_FUZZY_NASAL, enabled)
            if (!enabled) putBoolean(KEY_FUZZY_NLFR, false)
        },
        {
            it.copy(
                fuzzyRetroflex = enabled,
                fuzzyNasal = enabled,
                fuzzyInitialNLFR = if (enabled) it.fuzzyInitialNLFR else false
            )
        }
    )

    override fun setFuzzyDisabledPairs(pairs: Set<String>) = store.persistAndUpdate(
        { putStringSet(KEY_FUZZY_DISABLED_PAIRS, pairs) },
        { it.copy(fuzzyDisabledPairs = pairs) }
    )

    override fun setFuzzyPairEnabled(pairId: String, enabled: Boolean) {
        val cur = store.current()
        val updatedPairs = if (enabled) cur.fuzzyDisabledPairs - pairId else cur.fuzzyDisabledPairs + pairId
        val forceRetroflex = enabled && pairId in fuzzyRetroflexPairIds
        val forceNasal = enabled && pairId in fuzzyNasalPairIds
        val forceInitial = enabled && pairId in fuzzyInitialPairIds
        store.persistAndUpdate(
            {
                putStringSet(KEY_FUZZY_DISABLED_PAIRS, updatedPairs)
                putBoolean(KEY_FUZZY_RETROFLEX, cur.fuzzyRetroflex || forceRetroflex)
                putBoolean(KEY_FUZZY_NASAL, cur.fuzzyNasal || forceNasal)
                putBoolean(KEY_FUZZY_NLFR, cur.fuzzyInitialNLFR || forceInitial)
            },
            {
                it.copy(
                    fuzzyDisabledPairs = updatedPairs,
                    fuzzyRetroflex = it.fuzzyRetroflex || forceRetroflex,
                    fuzzyNasal = it.fuzzyNasal || forceNasal,
                    fuzzyInitialNLFR = it.fuzzyInitialNLFR || forceInitial
                )
            }
        )
    }

    override fun setEnableCloudPinyin(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_CLOUD_PINYIN, enabled) },
        { it.copy(enableCloudPinyin = enabled) }
    )

    override fun setCloudPinyinProvider(provider: CloudPinyinProvider) = store.persistAndUpdate(
        { putString(KEY_CLOUD_PINYIN_PROVIDER, provider.id) },
        { it.copy(cloudPinyinProvider = provider) }
    )

    override fun setEnableEnglishPrediction(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_ENGLISH_PREDICTION, enabled) },
        { it.copy(enableEnglishPrediction = enabled) }
    )

    override fun setEnableEnglishAutoSpace(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_ENGLISH_AUTO_SPACE, enabled) },
        { it.copy(enableEnglishAutoSpace = enabled) }
    )

    override fun setEnableEnglishAutoCorrect(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_ENGLISH_AUTO_CORRECT, enabled) },
        { it.copy(enableEnglishAutoCorrect = enabled) }
    )

    override fun setEnableEnglishAutoCap(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_ENGLISH_AUTO_CAP, enabled) },
        { it.copy(enableEnglishAutoCap = enabled) }
    )

    override fun setEnableEnglishDoubleSpacePeriod(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_ENGLISH_DOUBLE_SPACE_PERIOD, enabled) },
        { it.copy(enableEnglishDoubleSpacePeriod = enabled) }
    )

    override fun setEnablePinyinEmoji(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_PINYIN_EMOJI, enabled) },
        { it.copy(enablePinyinEmoji = enabled) }
    )

    override fun setEnablePinyinTypoCorrection(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_ENABLE_PINYIN_TYPO_CORRECTION, enabled) },
        { it.copy(enablePinyinTypoCorrection = enabled) }
    )

    override fun setEnableInlineComposing(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_ENABLE_INLINE_COMPOSING, enabled) },
        { it.copy(enableInlineComposing = enabled) }
    )

    override fun setEnableTraditionalChinese(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_ENABLE_TRADITIONAL_CHINESE, enabled) },
        { it.copy(enableTraditionalChinese = enabled) }
    )

    override fun setEnableSingleCharLearning(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_ENABLE_SINGLE_CHAR_LEARNING, enabled) },
        { it.copy(enableSingleCharLearning = enabled) }
    )

    override fun setEnableMixedCnEnInput(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_ENABLE_MIXED_CN_EN, enabled) },
        { it.copy(enableMixedCnEnInput = enabled) }
    )

    override fun setEnableAutoPairBrackets(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_ENABLE_AUTO_PAIR, enabled) },
        { it.copy(enableAutoPairBrackets = enabled) }
    )

    override fun setEnableAutoSpaceCjkLatin(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_ENABLE_AUTO_SPACE_CJK_LATIN, enabled) },
        { it.copy(enableAutoSpaceCjkLatin = enabled) }
    )

    override fun setEnableAutoSpaceMathOperators(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_ENABLE_AUTO_SPACE_MATH_OPS, enabled) },
        { it.copy(enableAutoSpaceMathOperators = enabled) }
    )

    override fun setEnableSmartDigitPunct(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_ENABLE_SMART_DIGIT_PUNCT, enabled) },
        { it.copy(enableSmartDigitPunct = enabled) }
    )

    override fun setEnableChemPinyinSuggest(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_ENABLE_CHEM_PINYIN_SUGGEST, enabled) },
        { it.copy(enableChemPinyinSuggest = enabled) }
    )

    override fun setShuangpinScheme(scheme: ShuangpinScheme) = store.persistAndUpdate(
        { putString(KEY_SHUANGPIN_SCHEME, scheme.id) },
        { it.copy(shuangpinScheme = scheme) }
    )

    override fun setShuangpinDisplayRawKeys(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_SHUANGPIN_DISPLAY_RAW_KEYS, enabled) },
        { it.copy(shuangpinDisplayRawKeys = enabled) }
    )

    override fun upsertCustomNextWordRule(trigger: String, candidates: List<String>) {
        val cleanTrigger = trigger.trim().take(16)
        val cleanCands = candidates.map { it.trim().take(24) }.filter { it.isNotEmpty() }.distinct().take(12)
        if (cleanTrigger.isEmpty() || cleanCands.isEmpty()) return
        store.updateSettings { cur ->
            val updated = LinkedHashMap(cur.customNextWordRules)
            updated[cleanTrigger] = cleanCands
            store.editPrefs {
                putString(KEY_CUSTOM_NEXT_WORD_RULES, AppPrefsSerialization.serializeCustomNextWordRulesJson(updated))
            }
            cur.copy(customNextWordRules = updated)
        }
    }

    override fun removeCustomNextWordRule(trigger: String) {
        store.updateSettings { cur ->
            if (trigger !in cur.customNextWordRules) return@updateSettings cur
            val updated = LinkedHashMap(cur.customNextWordRules)
            updated.remove(trigger)
            store.editPrefs {
                putString(KEY_CUSTOM_NEXT_WORD_RULES, AppPrefsSerialization.serializeCustomNextWordRulesJson(updated))
            }
            cur.copy(customNextWordRules = updated)
        }
    }

    override fun setHidePersonNameCandidates(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_HIDE_PERSON_NAME_CANDS, enabled) },
        { it.copy(hidePersonNameCandidates = enabled) }
    )

    override fun addCustomPersonName(entry: String) {
        val clean = entry.trim().take(48)
        if (clean.isEmpty()) return
        store.updateSettings { cur ->
            val next = (listOf(clean) + cur.customPersonNames.filterNot { it == clean }).take(120)
            store.editPrefs { putString(KEY_CUSTOM_PERSON_NAMES, next.joinToString("\u001F")) }
            cur.copy(customPersonNames = next)
        }
    }

    override fun removeCustomPersonName(entry: String) {
        store.updateSettings { cur ->
            val next = cur.customPersonNames.filterNot { it == entry }
            store.editPrefs { putString(KEY_CUSTOM_PERSON_NAMES, next.joinToString("\u001F")) }
            cur.copy(customPersonNames = next)
        }
    }

    override fun resolveCustomNextWordCandidates(
        contextText: CharSequence?,
        rules: Map<String, List<String>>?
    ): List<String> = AppPrefsSerialization.resolveCustomNextWordCandidates(
        contextText,
        rules ?: store.current().customNextWordRules
    )

    override fun setSyncSoftHwInputSettings(sync: Boolean) {
        val cur = store.current()
        val nextHwPred = if (sync) cur.enableNextWordPrediction else cur.hwNextWordPrediction
        val nextHwDel = if (sync) cur.softPostDeleteMode else cur.hwPostDeleteMode
        store.persistAndUpdate(
            {
                putBoolean(KEY_SYNC_SOFT_HW_INPUT, sync)
                putBoolean(KEY_HW_NEXT_WORD_PREDICTION, nextHwPred)
                putInt(KEY_HW_POST_DELETE_MODE, nextHwDel.code)
            },
            {
                cur.copy(
                    syncSoftHwInputSettings = sync,
                    hwNextWordPrediction = nextHwPred,
                    hwPostDeleteMode = nextHwDel
                )
            }
        )
    }

    override fun setHwNextWordPredictionIndependent(enabled: Boolean) {
        val cur = store.current()
        val nextHwDel = if (cur.syncSoftHwInputSettings) cur.softPostDeleteMode else cur.hwPostDeleteMode
        store.persistAndUpdate(
            {
                putBoolean(KEY_SYNC_SOFT_HW_INPUT, false)
                putBoolean(KEY_HW_NEXT_WORD_PREDICTION, enabled)
                putInt(KEY_HW_POST_DELETE_MODE, nextHwDel.code)
            },
            {
                cur.copy(
                    syncSoftHwInputSettings = false,
                    hwNextWordPrediction = enabled,
                    hwPostDeleteMode = nextHwDel
                )
            }
        )
    }

    override fun setHwPostDeleteModeIndependent(mode: PostDeleteMode) {
        val cur = store.current()
        val nextHwPred = if (cur.syncSoftHwInputSettings) cur.enableNextWordPrediction else cur.hwNextWordPrediction
        store.persistAndUpdate(
            {
                putBoolean(KEY_SYNC_SOFT_HW_INPUT, false)
                putBoolean(KEY_HW_NEXT_WORD_PREDICTION, nextHwPred)
                putInt(KEY_HW_POST_DELETE_MODE, mode.code)
            },
            {
                cur.copy(
                    syncSoftHwInputSettings = false,
                    hwNextWordPrediction = nextHwPred,
                    hwPostDeleteMode = mode
                )
            }
        )
    }

    override fun setEnableNextWordPrediction(enabled: Boolean) = setNextWordPrediction(isSoft = true, enabled = enabled)

    override fun setNextWordPrediction(isSoft: Boolean, enabled: Boolean) {
        val cur = store.current()
        when {
            cur.syncSoftHwInputSettings -> store.persistAndUpdate(
                {
                    putBoolean(KEY_ENABLE_NEXT_WORD_PREDICTION, enabled)
                    putBoolean(KEY_HW_NEXT_WORD_PREDICTION, enabled)
                },
                { cur.copy(enableNextWordPrediction = enabled, hwNextWordPrediction = enabled) }
            )
            isSoft -> store.persistAndUpdate(
                { putBoolean(KEY_ENABLE_NEXT_WORD_PREDICTION, enabled) },
                { cur.copy(enableNextWordPrediction = enabled) }
            )
            else -> store.persistAndUpdate(
                { putBoolean(KEY_HW_NEXT_WORD_PREDICTION, enabled) },
                { cur.copy(hwNextWordPrediction = enabled) }
            )
        }
    }

    override fun setEnablePostDeleteCorrection(enabled: Boolean) =
        setPostDeleteMode(isSoft = true, mode = if (enabled) PostDeleteMode.CANDIDATES_ONLY else PostDeleteMode.OFF)

    override fun setPostDeleteMode(isSoft: Boolean, mode: PostDeleteMode) {
        val cur = store.current()
        val anyOn = mode != PostDeleteMode.OFF
        when {
            cur.syncSoftHwInputSettings -> store.persistAndUpdate(
                {
                    putInt(KEY_SOFT_POST_DELETE_MODE, mode.code)
                    putInt(KEY_HW_POST_DELETE_MODE, mode.code)
                    putBoolean(KEY_ENABLE_POST_DELETE_CORRECTION, anyOn)
                },
                {
                    cur.copy(
                        softPostDeleteMode = mode,
                        hwPostDeleteMode = mode,
                        enablePostDeleteCorrection = anyOn
                    )
                }
            )
            isSoft -> store.persistAndUpdate(
                {
                    putInt(KEY_SOFT_POST_DELETE_MODE, mode.code)
                    putBoolean(KEY_ENABLE_POST_DELETE_CORRECTION, anyOn)
                },
                { cur.copy(softPostDeleteMode = mode, enablePostDeleteCorrection = anyOn) }
            )
            else -> store.persistAndUpdate(
                { putInt(KEY_HW_POST_DELETE_MODE, mode.code) },
                { cur.copy(hwPostDeleteMode = mode) }
            )
        }
    }

    override fun setLastHotwordSyncTime(timestamp: Long) = store.persistAndUpdate(
        { putLong(KEY_HOTWORD_SYNC_TIME, timestamp) },
        { it.copy(lastHotwordSyncTime = timestamp) }
    )

    override fun setEnabledExtDictPacks(packIds: Set<String>) = store.persistAndUpdate(
        { putStringSet(KEY_ENABLED_EXT_DICT_PACKS, packIds) },
        { it.copy(enabledExtDictPacks = packIds) }
    )
}
