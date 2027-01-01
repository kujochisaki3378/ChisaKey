package com.padkeyext.ime

import com.padkeyext.data.english.EnglishDictIndex
import com.padkeyext.data.english.EnglishEngine
import com.padkeyext.data.input.SmartInputHelper
import com.padkeyext.data.japanese.JapaneseEngine
import com.padkeyext.data.japanese.RomajiConverter
import com.padkeyext.data.pinyin.ChemFormulaEngine
import com.padkeyext.data.pinyin.ChineseScriptConverter
import com.padkeyext.data.pinyin.ImeCandidate
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.pinyin.PinyinFuzzyCorrector
import com.padkeyext.data.pinyin.PinyinSegmenter
import com.padkeyext.data.pinyin.ShuangpinEngine
import com.padkeyext.data.pinyin.ShuangpinScheme
import com.padkeyext.data.pinyin.T9PinyinEngine
import com.padkeyext.data.pinyin.VModeEngine
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.InputLanguage
import com.padkeyext.data.prefs.PadKeySettings

/**
 * Pure, side-effect-free display formatting, candidate decoding/merging, cloud-gating, and
 * canonical pinyin helpers extracted from [ImeSessionController].
 */
internal object ImeSessionHelpers {

    internal val INLINE_COMPOSING_BLOCKED_PACKAGES: Set<String> = setOf(
        "com.termux",
        "com.termux.x11",
        "com.limelight",
        "tv.parsec.client",
        "com.valvesoftware.steamlink",
        "org.connectbot",
        "com.sonelli.juicessh",
        "com.server.auditor.ssh.client"
    )

    fun isInlineComposingBlockedPackage(packageName: String?, ignoredPackages: Set<String>): Boolean {
        val pkg = packageName?.trim().orEmpty()
        if (pkg.isEmpty()) return false
        return pkg in INLINE_COMPOSING_BLOCKED_PACKAGES || pkg in ignoredPackages
    }

    fun stripActiveInlineComposing(
        textBeforeCursor: CharSequence?,
        activeInline: String,
        maxChars: Int
    ): CharSequence? {
        if (textBeforeCursor == null) return null
        val str = textBeforeCursor.toString()
        val stripped = if (activeInline.isNotEmpty() && str.endsWith(activeInline)) {
            str.substring(0, str.length - activeInline.length)
        } else {
            str
        }
        return if (stripped.length > maxChars) stripped.takeLast(maxChars) else stripped
    }

    fun computeImmediateDisplay(request: ComposingQueryRequest): String {
        val raw = request.raw
        if (raw.isEmpty()) return ""
        return when (request.inputLanguage) {
            InputLanguage.CHINESE -> {
                val activeLayout = request.settings.effectiveChineseKeyLayout(request.isLandscape)
                val isT9OrCompact = raw[0] in '2'..'9' || (
                    request.showSoftKeyboard &&
                        (activeLayout == ChineseKeyLayout.COMPACT_14 || activeLayout == ChineseKeyLayout.COMPACT_18)
                    )
                when {
                    isT9OrCompact -> raw
                    raw.startsWith("u") && raw.length >= 2 -> raw
                    raw.startsWith("v", ignoreCase = true) || PinyinEngine.isUrlOrEmailRaw(raw) -> raw
                    request.settings.shuangpinScheme != ShuangpinScheme.OFF -> {
                        if (request.settings.shuangpinDisplayRawKeys) {
                            raw
                        } else {
                            ShuangpinEngine.decode(raw, request.settings.shuangpinScheme)
                                .displayPinyin
                                .ifEmpty { raw }
                        }
                    }
                    else -> {
                        val clean = raw.lowercase().replace("'", "")
                        if (clean.isEmpty() || PinyinFuzzyCorrector.hasTripleRepeat(clean)) {
                            raw
                        } else {
                            val seg = PinyinSegmenter.segment(raw)
                            if (PinyinSegmenter.countInvalidFragments(seg) > 3) raw else seg.joinToString("'")
                        }
                    }
                }
            }
            InputLanguage.ENGLISH -> raw
            InputLanguage.JAPANESE -> RomajiConverter.convert(raw).display
        }
    }

    /**
     * Thread-safe, offloadable candidate decoding stage (`Dispatchers.Default` in production,
     * synchronous in JVM unit tests and settle fallbacks).
     */
    fun computeComposingQuery(
        request: ComposingQueryRequest,
        readContextBeforeCursor: () -> CharSequence?
    ): ComposingQueryResult {
        val raw = request.raw
        val settings = request.settings
        val lang = request.inputLanguage
        val incomingLocks = request.lockedT9Syllables

        val candidates: List<ImeCandidate>
        val displayText: String
        val correctedHint: String
        var zhCloudQuery = ""
        var jaCloudQuery = ""
        var t9Options: List<String> = emptyList()
        var effectiveLockedT9List: List<String> = emptyList()

        when (lang) {
            InputLanguage.CHINESE -> {
                val ctxBefore = if (!request.isNoLearningField) {
                    val hostBefore = readContextBeforeCursor()?.toString().orEmpty()
                    if (request.preEditCommittedText.isEmpty()) hostBefore else hostBefore + request.preEditCommittedText
                } else null
                val activeLayout = settings.effectiveChineseKeyLayout(request.isLandscape)
                val isT9Input = raw.isNotEmpty() && raw[0] in '2'..'9'
                val isCompactAlphaLayout = request.showSoftKeyboard &&
                    (activeLayout == ChineseKeyLayout.COMPACT_14 || activeLayout == ChineseKeyLayout.COMPACT_18) &&
                    raw.isNotEmpty() &&
                    !raw.startsWith("u") &&
                    !raw.startsWith("v", ignoreCase = true) &&
                    !PinyinEngine.isUrlOrEmailRaw(raw)
                if (isT9Input || isCompactAlphaLayout) {
                    val targetLayout = if (isT9Input) ChineseKeyLayout.T9_9 else activeLayout
                    val t9Res = T9PinyinEngine.queryForLayout(
                        rawKeys = raw,
                        layout = targetLayout,
                        lockedSyllables = incomingLocks,
                        settings = settings,
                        contextBeforeCursor = ctxBefore,
                        now = request.nowMs
                    )
                    candidates = t9Res.candidates
                    displayText = t9Res.displayPinyin
                    correctedHint = ""
                    t9Options = t9Res.syllableOptions
                    effectiveLockedT9List = t9Res.lockedSyllables
                    zhCloudQuery = t9Res.bestPinyin.replace("'", "")
                } else {
        val c = com.padkeyext.AppContainer.current
        val res = c.pinyinEngine.queryAll(
                        rawInput = raw,
                        symbolUsage = request.symbolUsage,
                        settings = settings,
                        now = request.nowMs,
                        contextBeforeCursor = ctxBefore,
                        isLandscape = request.isLandscape, isNoLearningField = request.isNoLearningField
                    )
                    candidates = mergeMixedCnEnCandidates(raw, res.candidates, settings.enableMixedCnEnInput)
                    displayText = res.displayInfo.displayText
                    correctedHint = res.displayInfo.correctedHint
                    zhCloudQuery = res.cloudQuery
                }
            }
            InputLanguage.ENGLISH -> {
                val (enCands, enDisplay, enHint) = queryEnglishComposing(request)
                candidates = enCands
                displayText = enDisplay
                correctedHint = enHint
            }
            InputLanguage.JAPANESE -> {
                val res = com.padkeyext.AppContainer.current.japaneseEngine.queryAll(raw)
                candidates = res.candidates
                displayText = res.displayInfo.displayText
                correctedHint = res.displayInfo.correctedHint
                jaCloudQuery = res.cloudQuery
            }
        }

        return ComposingQueryResult(
            seq = request.seq,
            raw = raw,
            inputLanguage = lang,
            candidates = candidates,
            displayText = displayText,
            correctedHint = correctedHint,
            t9Options = t9Options,
            effectiveLockedT9List = effectiveLockedT9List,
            zhCloudQuery = zhCloudQuery,
            jaCloudQuery = jaCloudQuery
        )
    }

    private fun mergeMixedCnEnCandidates(
        raw: String,
        baseList: List<ImeCandidate>,
        enableMixedCnEnInput: Boolean
    ): List<ImeCandidate> {
        if (!enableMixedCnEnInput ||
            raw.length < 2 ||
            !raw.all { it in 'a'..'z' || it in 'A'..'Z' } ||
            raw.startsWith("u", ignoreCase = true) ||
            raw.startsWith("v", ignoreCase = true)
        ) {
            return baseList
        }
        val brandWord = SmartInputHelper.resolveMixedBrandCasing(raw)
        val exactEn: ImeCandidate? = if (brandWord != null) {
            ImeCandidate(text = brandWord, commitText = brandWord, consumedLength = raw.length)
        } else if (raw.length >= 3 && com.padkeyext.AppContainer.current.englishDictIndex.isExactWord(raw)) {
            ImeCandidate(text = raw, commitText = raw, consumedLength = raw.length)
        } else {
            null
        }
        if (exactEn == null) return baseList
        val existingIdx = baseList.indexOfFirst { it.commitText.equals(exactEn.commitText, ignoreCase = true) }
        return if (existingIdx < 0) {
            val merged = baseList.toMutableList()
            merged.add(if (merged.isNotEmpty()) 1 else 0, exactEn)
            merged
        } else if (brandWord != null) {
            val merged = baseList.toMutableList()
            merged.removeAt(existingIdx)
            merged.add(if (merged.isNotEmpty()) 1 else 0, exactEn)
            merged
        } else {
            baseList
        }
    }

    private fun queryEnglishComposing(
        request: ComposingQueryRequest
    ): Triple<List<ImeCandidate>, String, String> {
        val raw = request.raw
        val settings = request.settings
        return if (request.explicitVMode && raw.startsWith("v", ignoreCase = true)) {
            val vRes = VModeEngine.query(raw, request.symbolUsage)
            Triple(vRes.candidates, vRes.displayInfo.displayText, vRes.displayInfo.correctedHint)
        } else if (ChemFormulaEngine.isChemModeRaw(raw) && raw.length >= 3) {
            val chemList = ChemFormulaEngine.query(raw)
            val enRes = com.padkeyext.AppContainer.current.englishEngine.queryAll(raw, settings.enableEnglishAutoCorrect)
            val merged = ArrayList<ImeCandidate>(chemList.size + enRes.candidates.size)
            val seenText = HashSet<String>()
            chemList.forEach { if (seenText.add(it.text)) merged.add(it) }
            enRes.candidates.forEach { if (seenText.add(it.text)) merged.add(it) }
            Triple(merged, raw, "")
        } else {
            val res = com.padkeyext.AppContainer.current.englishEngine.queryAll(raw, settings.enableEnglishAutoCorrect)
            Triple(res.candidates, res.displayInfo.displayText, res.displayInfo.correctedHint)
        }
    }

    fun shouldScheduleChineseCloudQuery(
        request: ComposingQueryRequest,
        result: ComposingQueryResult,
        isEnglishPreferredEditor: Boolean
    ): Boolean {
        val raw = result.raw
        return result.inputLanguage == InputLanguage.CHINESE &&
            request.settings.enableCloudPinyin &&
            !request.isNoLearningField &&
            result.zhCloudQuery.isNotEmpty() &&
            !raw.startsWith("u") &&
            !raw.startsWith("v", ignoreCase = true) &&
            !PinyinEngine.isUrlOrEmailRaw(raw) &&
            raw.length >= 4 &&
            !isEnglishPreferredEditor
    }

    fun shouldScheduleJapaneseCloudQuery(
        request: ComposingQueryRequest,
        result: ComposingQueryResult,
        isEnglishPreferredEditor: Boolean
    ): Boolean = result.inputLanguage == InputLanguage.JAPANESE &&
        request.settings.enableCloudPinyin &&
        !request.isNoLearningField &&
        result.jaCloudQuery.length >= 3 &&
        !isEnglishPreferredEditor

    fun buildNextWordPredictions(
        inputLanguage: InputLanguage,
        contextText: CharSequence?,
        settings: PadKeySettings,
        isEnglishPreferredEditor: Boolean
    ): List<ImeCandidate> {
        val c = com.padkeyext.AppContainer.current
        return when (inputLanguage) {
            InputLanguage.CHINESE -> {
                val lookupCtx = if (settings.enableTraditionalChinese) {
                    c.chineseScriptConverter.toSimplifiedForContext(contextText)
                } else {
                    contextText
                }
                val customRaw = AppPrefs.resolveCustomNextWordCandidates(contextText, settings.customNextWordRules)
                    .ifEmpty {
                        if (lookupCtx != contextText?.toString()) {
                            AppPrefs.resolveCustomNextWordCandidates(lookupCtx, settings.customNextWordRules)
                        } else {
                            emptyList()
                        }
                    }
                val customCands = c.chineseScriptConverter.convertCandidates(
                    customRaw.map { w -> ImeCandidate(text = w, commitText = w, consumedLength = 0) },
                    settings.enableTraditionalChinese
                )
                val enginePreds = c.pinyinEngine.queryNextWordPredictions(contextText, limit = 14, settings = settings)
                if (customCands.isEmpty()) {
                    enginePreds
                } else {
                    val seen = HashSet<String>(customCands.size + enginePreds.size)
                    buildList {
                        for (cand in customCands) {
                            if (seen.add(cand.commitText)) add(cand)
                        }
                        for (cand in enginePreds) {
                            if (seen.add(cand.commitText)) add(cand)
                        }
                    }.take(16)
                }
            }
            InputLanguage.ENGLISH -> {
                if (!settings.enableEnglishPrediction || isEnglishPreferredEditor) {
                    emptyList()
                } else {
                    c.englishEngine.queryNextWordPredictions(contextText, limit = 10)
                }
            }
            InputLanguage.JAPANESE -> emptyList()
        }
    }

    fun isCjkChar(ch: Char): Boolean =
        ch.code in 0x4E00..0x9FFF || ch.code in 0x3400..0x4DBF

    fun isUrlContextBeforeCursor(textBeforeCursor: CharSequence?): Boolean {
        if (textBeforeCursor.isNullOrEmpty()) return false
        val str = textBeforeCursor.toString()
        if (str.last().isWhitespace()) return false
        val token = str.takeLastWhile { !it.isWhitespace() }
        return token.any { it == '.' || it == '/' || it == ':' || it == '@' || it == '\\' }
    }

    fun shouldAppendSpaceAfterEnglishPunct(
        punct: String,
        isPasswordField: Boolean,
        isEnglishPreferredEditor: Boolean,
        textBeforeCursor: CharSequence?
    ): Boolean = !isPasswordField &&
        !isEnglishPreferredEditor &&
        punct in setOf(",", "!", "?", ";") &&
        !isUrlContextBeforeCursor(textBeforeCursor)

    fun shouldAppendEnglishAutoSpace(
        state: ImeUiState,
        candidate: ImeCandidate,
        remainingEmpty: Boolean,
        trailingPunct: String?,
        enableEnglishAutoSpace: Boolean,
        isEnglishPreferredEditor: Boolean = false,
        textBeforeCursor: CharSequence? = null
    ): Boolean {
        val commitValue = candidate.commitText
        return state.inputLanguage == InputLanguage.ENGLISH &&
            remainingEmpty &&
            trailingPunct == null &&
            enableEnglishAutoSpace &&
            !state.isPasswordField &&
            !isEnglishPreferredEditor &&
            !candidate.isSymbol &&
            !state.explicitVMode &&
            candidate.annotation != "邮箱" &&
            '@' !in commitValue &&
            !PinyinEngine.isUrlOrEmailRaw(commitValue) &&
            !isUrlContextBeforeCursor(textBeforeCursor) &&
            com.padkeyext.AppContainer.current.englishEngine.isAsciiEnglishWord(commitValue)
    }

    fun resolveCanonicalPinyinCode(
        rawSegment: String,
        state: ImeUiState,
        settings: PadKeySettings,
        isLandscape: Boolean,
        isFullComposing: Boolean
    ): String {
        if (rawSegment.isEmpty() || PinyinEngine.isUrlOrEmailRaw(rawSegment)) return ""
        val lower = rawSegment.lowercase().replace("'", "")
        if (lower.isEmpty() || lower.startsWith("u") || lower.startsWith("v")) return ""
        val isCompactOrT9 = lower.any { it in '2'..'9' } || (
            state.showSoftKeyboard &&
                settings.effectiveChineseKeyLayout(isLandscape) != ChineseKeyLayout.QWERTY_26
            )
        if (isCompactOrT9) {
            if (!isFullComposing) return ""
            return state.composingDisplay.lowercase().filter { it in 'a'..'z' }
        }
        if (settings.shuangpinScheme != ShuangpinScheme.OFF) {
            val sp = ShuangpinEngine.decode(rawSegment, settings.shuangpinScheme)
            return sp.fullPinyin.lowercase().filter { it in 'a'..'z' }
        }
        return lower.filter { it in 'a'..'z' }
    }
}
