package com.padkeyext.ime

import com.padkeyext.data.english.EnglishEngine
import com.padkeyext.data.japanese.JapaneseDictIndex
import com.padkeyext.data.japanese.JapaneseEngine
import com.padkeyext.data.pinyin.ChemFormulaEngine
import com.padkeyext.data.pinyin.ImeCandidate
import com.padkeyext.data.pinyin.PinyinBigramIndex
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.input.SmartInputHelper
import com.padkeyext.data.pinyin.PreEditBuffer
import com.padkeyext.data.symbol.RadicalDictIndex
import com.padkeyext.data.pinyin.ShuangpinEngine
import com.padkeyext.data.pinyin.ShuangpinScheme
import com.padkeyext.data.pinyin.T9PinyinEngine
import com.padkeyext.data.pinyin.VModeEngine
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.PostDeleteMode
import com.padkeyext.data.english.EnglishDictIndex
import com.padkeyext.data.prefs.InputLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * Pure-Kotlin IME composing, candidate selection, pre-edit staging, next-word prediction,
 * and post-delete correction state machine extracted from [PadKeyImeService].
 */
internal class ImeSessionController(
    private val uiState: MutableStateFlow<ImeUiState>,
    private val host: ImeHostBridge
) {
    internal var preEditBuffer = PreEditBuffer()
    internal var pendingPhraseCode = ""
    internal var pendingPhraseWord = ""
    internal var lastCommittedPinyinCode = ""
    internal var lastCommittedWord = ""
    internal var lastCommittedAtMs = 0L
    private val recentCommitHistory = ArrayDeque<String>(24)

    internal fun recordCommittedPhrase(text: String) {
        if (uiState.value.isNoLearningField) return
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.length > 12) return
        if (recentCommitHistory.size >= 24) {
            recentCommitHistory.removeFirst()
        }
        recentCommitHistory.addLast(trimmed)
    }

    internal fun snapshotRecentCommits(): List<String> =
        if (recentCommitHistory.isEmpty()) emptyList() else recentCommitHistory.toList()

    internal fun clearRecentCommits() {
        recentCommitHistory.clear()
    }

    fun updateComposing(
        raw: String,
        cursorPos: Int = raw.length,
        lockedT9Syllables: List<String>? = null
    ) {
        val currentState = uiState.value
        val wasIdle = currentState.composingRaw.isEmpty()
        val settings = host.settingsSnapshot()
        val lang = currentState.inputLanguage
        val incomingLocks = lockedT9Syllables ?: currentState.t9LockedSyllables

        val candidates: List<ImeCandidate>
        val displayText: String
        val correctedHint: String
        var zhCloudQuery = ""
        var jaCloudQuery = ""
        var t9Options: List<String> = emptyList()
        var effectiveLockedT9List: List<String> = emptyList()

        when (lang) {
            InputLanguage.CHINESE -> {
                if (raw.length >= 2 && raw.startsWith("u") && RadicalDictIndex.loadedCount.value == 0) {
                    host.ensureRadicalDictLoadedAsync(refreshComposing = true, refreshSymbols = false)
                }
                val ctxBefore = if (!currentState.isNoLearningField) {
                    preEditBuffer.buildQueryContext(host.readTextBeforeCursor())
                } else null
                val activeLayout = settings.effectiveChineseKeyLayout(host.isLandscape())
                val isT9Input = raw.isNotEmpty() && raw[0] in '2'..'9'
                val isCompactAlphaLayout = currentState.showSoftKeyboard &&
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
                        now = host.nowMs()
                    )
                    candidates = t9Res.candidates
                    displayText = t9Res.displayPinyin
                    correctedHint = ""
                    t9Options = t9Res.syllableOptions
                    effectiveLockedT9List = t9Res.lockedSyllables
                    zhCloudQuery = t9Res.bestPinyin.replace("'", "")
                } else {
                    val res = PinyinEngine.queryAll(
                        rawInput = raw,
                        symbolUsage = host.symbolUsageSnapshot(),
                        settings = settings,
                        now = host.nowMs(),
                        contextBeforeCursor = ctxBefore
                    )
                    val baseList = res.candidates
                    candidates = if (settings.enableMixedCnEnInput &&
                        raw.length >= 2 &&
                        raw.all { it in 'a'..'z' || it in 'A'..'Z' } &&
                        !raw.startsWith("u", ignoreCase = true) &&
                        !raw.startsWith("v", ignoreCase = true)
                    ) {
                        val brandWord = SmartInputHelper.resolveMixedBrandCasing(raw)
                        val exactEn: ImeCandidate? = if (brandWord != null) {
                            ImeCandidate(text = brandWord, commitText = brandWord, consumedLength = raw.length)
                        } else if (raw.length >= 3 && EnglishDictIndex.isExactWord(raw)) {
                            ImeCandidate(text = raw, commitText = raw, consumedLength = raw.length)
                        } else null
                        if (exactEn != null) {
                            val existingIdx = baseList.indexOfFirst { it.commitText.equals(exactEn.commitText, ignoreCase = true) }
                            if (existingIdx < 0) {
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
                        } else {
                            baseList
                        }
                    } else {
                        baseList
                    }
                    displayText = res.displayInfo.displayText
                    correctedHint = res.displayInfo.correctedHint
                    zhCloudQuery = res.cloudQuery
                }
            }
            InputLanguage.ENGLISH -> {
                if (currentState.explicitVMode && raw.startsWith("v", ignoreCase = true)) {
                    val vRes = VModeEngine.query(raw, host.symbolUsageSnapshot())
                    candidates = vRes.candidates
                    displayText = vRes.displayInfo.displayText
                    correctedHint = vRes.displayInfo.correctedHint
                } else if (ChemFormulaEngine.isChemModeRaw(raw) && raw.length >= 3) {
                    val chemList = ChemFormulaEngine.query(raw)
                    val enRes = EnglishEngine.queryAll(raw, settings.enableEnglishAutoCorrect)
                    val merged = ArrayList<ImeCandidate>(chemList.size + enRes.candidates.size)
                    val seenText = HashSet<String>()
                    chemList.forEach { if (seenText.add(it.text)) merged.add(it) }
                    enRes.candidates.forEach { if (seenText.add(it.text)) merged.add(it) }
                    candidates = merged
                    displayText = raw
                    correctedHint = ""
                } else {
                    val res = EnglishEngine.queryAll(raw, settings.enableEnglishAutoCorrect)
                    candidates = res.candidates
                    displayText = res.displayInfo.displayText
                    correctedHint = res.displayInfo.correctedHint
                }
            }
            InputLanguage.JAPANESE -> {
                if (JapaneseDictIndex.loadedCount.value == 0) {
                    host.ensureJapaneseDictLoadedAsync(raw, cursorPos)
                }
                val res = JapaneseEngine.queryAll(raw)
                candidates = res.candidates
                displayText = res.displayInfo.displayText
                correctedHint = res.displayInfo.correctedHint
                jaCloudQuery = res.cloudQuery
            }
        }

        uiState.update {
            it.copy(
                composingRaw = raw,
                composingDisplay = displayText,
                composingHint = correctedHint,
                composingCursor = cursorPos.coerceIn(0, raw.length),
                preEditCommittedText = preEditBuffer.committedText,
                candidates = candidates,
                candidateStripMode = CandidateStripMode.COMPOSING,
                t9SyllableOptions = t9Options,
                t9LockedSyllable = effectiveLockedT9List.firstOrNull(),
                t9LockedSyllables = effectiveLockedT9List,
                selectedCandidateIndex = 0,
                pageIndex = 0,
                isIdleExpanded = false
            )
        }
        if (wasIdle && raw.isNotEmpty()) {
            host.requestCursorTracking(true)
        }
        host.syncFloatingImeBar()

        host.cancelCloudQuery()
        val shouldFetchZh = lang == InputLanguage.CHINESE &&
            settings.enableCloudPinyin &&
            !currentState.isNoLearningField &&
            zhCloudQuery.isNotEmpty() &&
            !raw.startsWith("u") &&
            !raw.startsWith("v", ignoreCase = true) &&
            !PinyinEngine.isUrlOrEmailRaw(raw) &&
            raw.length >= 4 &&
            !host.isEnglishPreferredEditor()
        val shouldFetchJa = lang == InputLanguage.JAPANESE &&
            settings.enableCloudPinyin &&
            !currentState.isNoLearningField &&
            jaCloudQuery.length >= 3 &&
            !host.isEnglishPreferredEditor()

        if (shouldFetchZh) {
            host.scheduleCloudQuery(InputLanguage.CHINESE, raw, zhCloudQuery)
        } else if (shouldFetchJa) {
            host.scheduleCloudQuery(InputLanguage.JAPANESE, raw, jaCloudQuery)
        }
    }

    fun resetComposingOnly() {
        host.cancelCloudQuery()
        pendingPhraseCode = ""
        pendingPhraseWord = ""
        preEditBuffer.clear()
        uiState.update {
            it.copy(
                composingRaw = "",
                composingDisplay = "",
                composingHint = "",
                composingCursor = 0,
                composingSwipeDeleteCount = 0,
                preEditCommittedText = "",
                candidates = emptyList(),
                candidateStripMode = CandidateStripMode.COMPOSING,
                t9SyllableOptions = emptyList(),
                t9LockedSyllable = null,
                t9LockedSyllables = emptyList(),
                selectedCandidateIndex = 0,
                pageIndex = 0,
                explicitVMode = false
            )
        }
        host.syncFloatingImeBar()
    }

    fun clearIdleSuggestions() {
        host.onIdleSuggestionsReset()
        val st = uiState.value
        if (st.composingRaw.isEmpty() && st.candidates.isNotEmpty()) {
            uiState.update {
                it.copy(
                    candidates = emptyList(),
                    candidateStripMode = CandidateStripMode.COMPOSING,
                    selectedCandidateIndex = 0,
                    pageIndex = 0
                )
            }
            host.syncFloatingImeBar()
        }
    }

    fun showNextWordPredictions(contextText: CharSequence?) {
        val st = uiState.value
        val settings = host.settingsSnapshot()
        if (!settings.effectiveNextWordPrediction(isSoft = st.showSoftKeyboard) ||
            st.isNoLearningField ||
            st.composingRaw.isNotEmpty()
        ) {
            return
        }
        val preds: List<ImeCandidate> = when (st.inputLanguage) {
            InputLanguage.CHINESE -> {
                val customWords = AppPrefs.resolveCustomNextWordCandidates(contextText, settings.customNextWordRules)
                val enginePreds = PinyinEngine.queryNextWordPredictions(contextText, limit = 14)
                if (customWords.isEmpty()) {
                    enginePreds
                } else {
                    val seen = HashSet<String>(customWords.size + enginePreds.size)
                    buildList {
                        for (w in customWords) {
                            if (seen.add(w)) add(ImeCandidate(text = w, commitText = w, consumedLength = 0))
                        }
                        for (c in enginePreds) {
                            if (seen.add(c.commitText)) add(c)
                        }
                    }.take(16)
                }
            }
            InputLanguage.ENGLISH -> {
                if (!settings.enableEnglishPrediction || host.isEnglishPreferredEditor()) {
                    emptyList()
                } else {
                    EnglishEngine.queryNextWordPredictions(contextText, limit = 10)
                }
            }
            InputLanguage.JAPANESE -> emptyList()
        }
        if (preds.isNotEmpty()) {
            host.onIdleSuggestionsReset()
            uiState.update {
                it.copy(
                    candidates = preds,
                    candidateStripMode = CandidateStripMode.PREDICTION,
                    selectedCandidateIndex = 0,
                    pageIndex = 0
                )
            }
            host.syncFloatingImeBar()
        }
    }

    fun prepareIdleBackspaceCorrection(sendSoftDel: Boolean): Boolean {
        val st = uiState.value
        val settings = host.settingsSnapshot()
        val delMode = settings.effectivePostDeleteMode(isSoft = sendSoftDel)
        val before = if (!st.isNoLearningField) host.readTextBeforeCursor(16) else null
        val now = host.nowMs()
        val isDeletingRecentCommit = lastCommittedWord.isNotEmpty() &&
            (now - lastCommittedAtMs) <= 8_000L &&
            before != null &&
            before.endsWith(lastCommittedWord)

        if (isDeletingRecentCommit) {
            PinyinEngine.recordBackspaceDemotion(lastCommittedPinyinCode, lastCommittedWord, now)
        }

        if (delMode == PostDeleteMode.OFF) {
            if (sendSoftDel) host.sendSoftBackspace()
            clearIdleSuggestions()
            return sendSoftDel
        }

        if (delMode == PostDeleteMode.RESTORE_PINYIN &&
            isDeletingRecentCommit &&
            lastCommittedWord.length == 1 &&
            lastCommittedPinyinCode.length == 1 &&
            lastCommittedPinyinCode[0] in 'a'..'z' &&
            (now - lastCommittedAtMs) <= 4_500L &&
            st.inputLanguage == InputLanguage.CHINESE &&
            !st.isNoLearningField
        ) {
            val restoreInitial = lastCommittedPinyinCode
            lastCommittedWord = ""
            lastCommittedPinyinCode = ""
            lastCommittedAtMs = 0L
            host.deleteSurroundingText(1, 0)
            updateComposing(restoreInitial, restoreInitial.length)
            return true
        }

        if (delMode == PostDeleteMode.RESTORE_PINYIN &&
            isDeletingRecentCommit &&
            lastCommittedWord.length >= 2 &&
            lastCommittedPinyinCode.isNotEmpty() &&
            (now - lastCommittedAtMs) <= 3_500L &&
            st.inputLanguage == InputLanguage.CHINESE &&
            !st.isNoLearningField
        ) {
            val restoreCode = lastCommittedPinyinCode
            val wordLen = lastCommittedWord.length
            lastCommittedWord = ""
            lastCommittedPinyinCode = ""
            lastCommittedAtMs = 0L
            host.deleteSurroundingText(wordLen, 0)
            updateComposing(restoreCode, restoreCode.length)
            return true
        }

        if (sendSoftDel) {
            host.sendSoftBackspace()
        }

        if (st.inputLanguage != InputLanguage.CHINESE ||
            st.isNoLearningField ||
            before.isNullOrEmpty()
        ) {
            clearIdleSuggestions()
            return sendSoftDel
        }
        val deletedChar = before[before.length - 1]
        val isCjk = deletedChar.code in 0x4E00..0x9FFF || deletedChar.code in 0x3400..0x4DBF
        if (!isCjk) {
            clearIdleSuggestions()
            return sendSoftDel
        }
        val ctxBeforeDeleted = before.subSequence(0, before.length - 1)
        val corrections = PinyinEngine.queryPostDeleteCorrections(
            deletedChar = deletedChar,
            textBeforeCursor = ctxBeforeDeleted,
            limit = 18,
            recentWord = if (isDeletingRecentCommit) lastCommittedWord else "",
            recentPinyinCode = if (isDeletingRecentCommit) lastCommittedPinyinCode else "",
            settings = settings
        )
        if (corrections.isNotEmpty()) {
            host.onIdleSuggestionsReset()
            uiState.update {
                it.copy(
                    candidates = corrections,
                    candidateStripMode = CandidateStripMode.DELETE_CORRECTION,
                    selectedCandidateIndex = 0,
                    pageIndex = 0
                )
            }
            host.syncFloatingImeBar()
        } else {
            clearIdleSuggestions()
        }
        return sendSoftDel
    }

    fun handleBackspaceInPreEdit(cursor: Int, raw: String): Boolean {
        if (preEditBuffer.isEmpty) return false
        if (cursor == 0) {
            val popped = preEditBuffer.popLast() ?: return false
            pendingPhraseCode = preEditBuffer.committedCanonicalCode
            pendingPhraseWord = preEditBuffer.committedText
            updateComposing(popped.rawCode + raw, popped.rawCode.length)
            return true
        }
        val next = raw.removeRange(cursor - 1, cursor)
        if (next.isEmpty()) {
            val popped = preEditBuffer.popLast() ?: return false
            pendingPhraseCode = preEditBuffer.committedCanonicalCode
            pendingPhraseWord = preEditBuffer.committedText
            updateComposing(popped.rawCode, popped.rawCode.length)
            return true
        }
        return false
    }

    fun commitRawComposing() {
        val raw = uiState.value.composingRaw
        val combined = preEditBuffer.combineForRawCommit(raw)
        resetComposingOnly()
        if (combined.isNotEmpty()) {
            host.commitDirectText(combined)
        }
    }

    fun commitCandidateAt(index: Int, trailingPunct: String? = null) {
        val state = uiState.value
        val candidate = state.candidates.getOrNull(index) ?: return
        val raw = state.composingRaw
        val prevCtxWord = if (state.inputLanguage == InputLanguage.CHINESE && !state.isNoLearningField) {
            PinyinBigramIndex.extractContextWord(preEditBuffer.buildQueryContext(host.readTextBeforeCursor(12)))
        } else ""
        val prevEnglishWord = if (state.inputLanguage == InputLanguage.ENGLISH && !state.isNoLearningField) {
            EnglishEngine.extractLastEnglishWord(host.readTextBeforeCursor(32))
        } else ""
        val settingsNow = host.settingsSnapshot()

        if (raw.isEmpty()) {
            if (candidate.replaceBeforeCount > 0) {
                host.deleteSurroundingText(candidate.replaceBeforeCount, 0)
            }
            val commitValue = candidate.commitText
            val isEmailDomainChip = candidate.annotation == "邮箱"
            val appendEnSpace = state.inputLanguage == InputLanguage.ENGLISH &&
                !isEmailDomainChip &&
                trailingPunct == null &&
                settingsNow.enableEnglishAutoSpace &&
                EnglishEngine.isAsciiEnglishWord(commitValue)
            if (appendEnSpace) {
                host.commitDirectText("$commitValue ", applySmartRules = false)
                host.onEnglishAutoSpaceCommitted(host.uptimeMs())
            } else {
                host.commitDirectText(commitValue, applySmartRules = !isEmailDomainChip)
            }
            if (state.inputLanguage == InputLanguage.CHINESE && !state.isNoLearningField) {
                if (prevCtxWord.isNotEmpty() && candidate.replaceBeforeCount == 0 && !isEmailDomainChip) {
                    host.recordChineseBigramCommit(prevCtxWord, commitValue)
                }
                lastCommittedPinyinCode = ""
                lastCommittedWord = commitValue
                lastCommittedAtMs = host.nowMs()
                recordCommittedPhrase(commitValue)
                clearIdleSuggestions()
                if (trailingPunct != null) {
                    host.commitDirectText(trailingPunct)
                } else if (!isEmailDomainChip) {
                    showNextWordPredictions(if (candidate.replaceBeforeCount > 0) commitValue else (prevCtxWord + commitValue))
                }
            } else if (state.inputLanguage == InputLanguage.ENGLISH && !state.isNoLearningField && !isEmailDomainChip) {
                host.recordEnglishWordCommit(commitValue, prevEnglishWord)
                clearIdleSuggestions()
                if (trailingPunct != null) {
                    host.commitDirectText(trailingPunct)
                } else {
                    showNextWordPredictions(commitValue)
                }
                host.refreshEnglishAutoCap()
            } else {
                clearIdleSuggestions()
                if (trailingPunct != null) host.commitDirectText(trailingPunct)
                host.refreshEnglishAutoCap()
            }
            return
        }

        val consumed = candidate.consumedLength.coerceIn(1, raw.length)
        val consumedCode = raw.substring(0, consumed)
        val remaining = raw.substring(consumed)
        val canonicalCode = resolveCanonicalPinyinCode(consumedCode, state, isFullComposing = remaining.isEmpty())
        val canLearn = !state.isNoLearningField && state.inlineLexiconDraft == null

        val commitValue = candidate.commitText
        val stageAsPreEdit = remaining.isNotEmpty() &&
            trailingPunct == null &&
            state.inputLanguage == InputLanguage.CHINESE
        val shouldAppendEnglishAutoSpace = state.inputLanguage == InputLanguage.ENGLISH &&
            remaining.isEmpty() &&
            trailingPunct == null &&
            settingsNow.enableEnglishAutoSpace &&
            !candidate.isSymbol &&
            !state.explicitVMode &&
            candidate.annotation != "邮箱" &&
            '@' !in commitValue &&
            !PinyinEngine.isUrlOrEmailRaw(commitValue) &&
            EnglishEngine.isAsciiEnglishWord(commitValue)

        val atomicCommitValue = if (stageAsPreEdit) commitValue else preEditBuffer.combineForFinalCommit(commitValue)
        if (!stageAsPreEdit) {
            if (candidate.isSymbol && preEditBuffer.isEmpty && trailingPunct == null && remaining.isEmpty()) {
                if (commitValue.contains('\n') || commitValue.length >= 4) {
                    host.markClipboardPasteUndoable(commitValue)
                }
                host.commitDirectSymbolOrPair(commitValue)
            } else if (shouldAppendEnglishAutoSpace) {
                host.commitDirectText("$atomicCommitValue ", applySmartRules = false)
                host.onEnglishAutoSpaceCommitted(host.uptimeMs())
            } else {
                if (atomicCommitValue.contains('\n')) {
                    host.markClipboardPasteUndoable(atomicCommitValue)
                }
                host.commitDirectText(atomicCommitValue, applySmartRules = '@' !in atomicCommitValue && candidate.annotation != "邮箱")
            }
            if (!candidate.isSymbol) {
                recordCommittedPhrase(atomicCommitValue)
            }
        }

        if (state.inputLanguage == InputLanguage.ENGLISH && remaining.isEmpty() && !candidate.isSymbol && !state.explicitVMode) {
            if (commitValue != raw && raw.isNotEmpty() && candidate.annotation != "邮箱") {
                host.recordEnglishAutoCorrect(
                    raw = raw,
                    committed = if (shouldAppendEnglishAutoSpace) "$commitValue " else commitValue,
                    uptimeMs = host.uptimeMs()
                )
            } else {
                host.recordEnglishAutoCorrect(raw = "", committed = "", uptimeMs = host.uptimeMs())
            }
        }

        if (candidate.isRadical || candidate.isSymbol) {
            host.recordSymbolUsage(commitValue)
        } else if (canLearn && state.inputLanguage == InputLanguage.CHINESE && !PinyinEngine.isUrlOrEmailRaw(consumedCode)) {
            if (canonicalCode.isNotEmpty()) {
                PinyinEngine.clearBackspaceDemotion(canonicalCode, commitValue)
                host.recordChineseWordCommit(canonicalCode, commitValue)
            }
            if (prevCtxWord.isNotEmpty()) {
                host.recordChineseBigramCommit(prevCtxWord, commitValue)
            }
        } else if (canLearn && state.inputLanguage == InputLanguage.ENGLISH && !state.explicitVMode &&
            '@' !in commitValue && EnglishEngine.isAsciiEnglishWord(commitValue)
        ) {
            host.recordEnglishWordCommit(commitValue, prevEnglishWord)
        }

        if (remaining.isNotEmpty()) {
            if (stageAsPreEdit) {
                preEditBuffer.push(rawCode = consumedCode, canonicalCode = canonicalCode, word = commitValue)
                pendingPhraseCode = preEditBuffer.committedCanonicalCode
                pendingPhraseWord = preEditBuffer.committedText
            } else if (canonicalCode.isNotEmpty()) {
                pendingPhraseCode += canonicalCode
                pendingPhraseWord += commitValue
            }
            if (trailingPunct != null) {
                host.commitDirectText(remaining + trailingPunct)
                resetComposingOnly()
            } else if (state.inputLanguage == InputLanguage.CHINESE &&
                (remaining[0] in '2'..'9' ||
                    (state.showSoftKeyboard &&
                        settingsNow.effectiveChineseKeyLayout(host.isLandscape()) in setOf(ChineseKeyLayout.COMPACT_14, ChineseKeyLayout.COMPACT_18)))
            ) {
                updateComposing(remaining, remaining.length, lockedT9Syllables = emptyList())
            } else {
                val (nextCands, nextDisplay, nextHint) = when (state.inputLanguage) {
                    InputLanguage.CHINESE -> {
                        val nextCtx = if (!state.isNoLearningField) {
                            preEditBuffer.buildQueryContext(host.readTextBeforeCursor(12))
                        } else commitValue
                        val nr = PinyinEngine.queryAll(
                            rawInput = remaining,
                            symbolUsage = host.symbolUsageSnapshot(),
                            settings = settingsNow,
                            now = host.nowMs(),
                            contextBeforeCursor = nextCtx
                        )
                        Triple(nr.candidates, nr.displayInfo.displayText, nr.displayInfo.correctedHint)
                    }
                    InputLanguage.JAPANESE -> {
                        val nr = JapaneseEngine.queryAll(remaining)
                        Triple(nr.candidates, nr.displayInfo.displayText, nr.displayInfo.correctedHint)
                    }
                    InputLanguage.ENGLISH -> {
                        val nr = EnglishEngine.queryAll(remaining, settingsNow.enableEnglishAutoCorrect)
                        Triple(nr.candidates, nr.displayInfo.displayText, nr.displayInfo.correctedHint)
                    }
                }
                uiState.update {
                    it.copy(
                        composingRaw = remaining,
                        composingDisplay = nextDisplay,
                        composingHint = nextHint,
                        composingCursor = remaining.length,
                        preEditCommittedText = preEditBuffer.committedText,
                        candidates = nextCands,
                        candidateStripMode = CandidateStripMode.COMPOSING,
                        selectedCandidateIndex = 0,
                        pageIndex = 0
                    )
                }
                host.syncFloatingImeBar()
            }
        } else {
            val fullCode = (if (preEditBuffer.isNotEmpty) preEditBuffer.committedCanonicalCode else pendingPhraseCode) + canonicalCode
            val fullWord = if (preEditBuffer.isNotEmpty) preEditBuffer.combineForFinalCommit(commitValue) else (pendingPhraseWord + commitValue)
            val hadPrefixPhrase = preEditBuffer.isNotEmpty || pendingPhraseWord.isNotEmpty()
            if (canLearn &&
                hadPrefixPhrase &&
                fullCode.isNotEmpty() &&
                !candidate.isRadical &&
                !candidate.isSymbol &&
                state.inputLanguage == InputLanguage.CHINESE &&
                !PinyinEngine.isUrlOrEmailRaw(raw)
            ) {
                if (fullWord.length in 2..6) {
                    host.recordChineseWordCommit(fullCode, fullWord)
                }
            }
            val shouldPredictNext = trailingPunct == null &&
                canLearn &&
                (state.inputLanguage == InputLanguage.CHINESE ||
                    (state.inputLanguage == InputLanguage.ENGLISH && !state.explicitVMode && '@' !in commitValue)) &&
                !candidate.isRadical &&
                !candidate.isSymbol &&
                !PinyinEngine.isUrlOrEmailRaw(raw)
            if (shouldPredictNext && state.inputLanguage == InputLanguage.CHINESE) {
                lastCommittedPinyinCode = fullCode
                lastCommittedWord = fullWord
                lastCommittedAtMs = host.nowMs()
            }
            resetComposingOnly()
            if (trailingPunct != null) {
                host.commitDirectText(trailingPunct)
            } else if (shouldPredictNext) {
                showNextWordPredictions(if (state.inputLanguage == InputLanguage.ENGLISH) commitValue else fullWord)
            }
            host.refreshEnglishAutoCap()
        }
    }

    fun resolveCanonicalPinyinCode(rawSegment: String, state: ImeUiState, isFullComposing: Boolean): String {
        if (rawSegment.isEmpty() || PinyinEngine.isUrlOrEmailRaw(rawSegment)) return ""
        val lower = rawSegment.lowercase().replace("'", "")
        if (lower.isEmpty() || lower.startsWith("u") || lower.startsWith("v")) return ""
        val settings = host.settingsSnapshot()
        val isCompactOrT9 = lower.any { it in '2'..'9' } || (
            state.showSoftKeyboard &&
                settings.effectiveChineseKeyLayout(host.isLandscape()) != ChineseKeyLayout.QWERTY_26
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
