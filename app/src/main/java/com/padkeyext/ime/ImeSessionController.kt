package com.padkeyext.ime

import com.padkeyext.data.english.EnglishBigramIndex
import com.padkeyext.data.english.EnglishDictIndex
import com.padkeyext.data.english.EnglishEngine
import com.padkeyext.data.japanese.JapaneseDictIndex
import com.padkeyext.data.pinyin.ChineseScriptConverter
import com.padkeyext.data.pinyin.PinyinBigramIndex
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.pinyin.PreEditBuffer
import com.padkeyext.data.prefs.InputLanguage
import com.padkeyext.data.prefs.PostDeleteMode
import com.padkeyext.data.symbol.RadicalDictIndex
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * Pure-Kotlin IME composing, candidate selection, pre-edit staging, next-word prediction,
 * and post-delete correction state machine extracted from [PadKeyImeService].
 */
internal class ImeSessionController(
    private val uiState: MutableStateFlow<ImeUiState>,
    private val host: ImeHostBridge,
    private val containerProvider: () -> com.padkeyext.AppContainer = { com.padkeyext.AppContainer.current }
) {
    private val c: com.padkeyext.AppContainer get() = containerProvider()
    internal var preEditBuffer = PreEditBuffer()
    internal var pendingPhraseCode = ""
    internal var pendingPhraseWord = ""
    internal var pendingPhraseCanonicalWord = ""
    internal var lastCommittedPinyinCode = ""
    internal var lastCommittedWord = ""
    internal var lastCommittedCanonicalWord = ""
    internal var lastCommittedAtMs = 0L
    @Volatile
    internal var pendingComposingRequest: ComposingQueryRequest? = null
    @Volatile
    internal var activeInlineComposingText: String = ""
        private set
    private val recentCommitHistory = ArrayDeque<String>(24)

    private fun canSyncInlineComposing(
        settings: com.padkeyext.data.prefs.PadKeySettings = host.settingsSnapshot(),
        state: ImeUiState = uiState.value
    ): Boolean = settings.enableInlineComposing &&
        !state.isPasswordField &&
        !state.isNoLearningField &&
        state.inlineLexiconDraft == null

    private fun syncInlineComposing(
        text: String,
        settings: com.padkeyext.data.prefs.PadKeySettings,
        state: ImeUiState
    ): String {
        if (!canSyncInlineComposing(settings, state) || text.isEmpty()) {
            clearInlineComposingIfActive()
            return ""
        }
        if (text != activeInlineComposingText) {
            activeInlineComposingText = text
            host.setInlineComposingText(text)
        }
        return activeInlineComposingText
    }

    private fun clearInlineComposingIfActive() {
        if (activeInlineComposingText.isNotEmpty()) {
            activeInlineComposingText = ""
            host.setInlineComposingText("")
            host.finishInlineComposing()
        }
    }

    private fun finishInlineComposingAfterCommit(wasActive: Boolean, committedViaIc: Boolean) {
        if (!wasActive) return
        activeInlineComposingText = ""
        // Per Android InputConnection spec, commitText() atomically replaces and finishes the
        // active composing span; only call finishComposingText() when commitText did not execute
        // so Jetpack Compose editors do not receive a redundant finishComposingText() that can
        // interrupt cursor blinking.
        if (!committedViaIc) {
            host.finishInlineComposing()
        }
    }

    private fun readCommittedComposingContextBeforeCursor(
        maxChars: Int,
        activeInline: String = activeInlineComposingText
    ): CharSequence? {
        if (activeInline.isEmpty() || host.excludesInlineComposingFromContextRead()) {
            return host.readComposingContextBeforeCursor(maxChars)
        }
        val raw = host.readComposingContextBeforeCursor(maxChars + activeInline.length)
        return ImeSessionHelpers.stripActiveInlineComposing(raw, activeInline, maxChars)
    }

    private fun readCommittedTextBeforeCursor(
        maxChars: Int,
        activeInline: String = activeInlineComposingText
    ): CharSequence? {
        if (activeInline.isEmpty() || host.excludesInlineComposingFromContextRead()) {
            return host.readTextBeforeCursor(maxChars)
        }
        val raw = host.readTextBeforeCursor(maxChars + activeInline.length)
        return ImeSessionHelpers.stripActiveInlineComposing(raw, activeInline, maxChars)
    }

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
        val request = prepareComposingUpdate(raw, cursorPos, lockedT9Syllables)
        if (host.supportsAsyncComposing()) {
            host.dispatchComposingQuery(
                request = request,
                compute = ::computeComposingQuery,
                onResult = ::applyComposingQueryResult
            )
        } else {
            val result = computeComposingQuery(request)
            applyComposingQueryResult(request, result)
        }
    }

    /**
     * Lightweight main-thread composing update: advances request sequence (cancelling any prior
     * in-flight query), updates composing raw/cursor/pre-edit text and immediate display text
     * without dictionary lookups or Binder IPC so keystrokes incur zero input latency.
     */
    internal fun prepareComposingUpdate(
        raw: String,
        cursorPos: Int = raw.length,
        lockedT9Syllables: List<String>? = null
    ): ComposingQueryRequest {
        val currentState = uiState.value
        val wasIdle = currentState.composingRaw.isEmpty()
        val settings = host.settingsSnapshot()
        val lang = currentState.inputLanguage
        val incomingLocks = lockedT9Syllables ?: currentState.t9LockedSyllables
        val safeCursor = cursorPos.coerceIn(0, raw.length)

        host.cancelCloudQuery()
        if (wasIdle) {
            host.invalidateComposingContextCache()
        }
        val seq = host.beginComposingQuery()

        val baseRequest = ComposingQueryRequest(
            seq = seq,
            raw = raw,
            cursorPos = safeCursor,
            inputLanguage = lang,
            isNoLearningField = currentState.isNoLearningField,
            showSoftKeyboard = currentState.showSoftKeyboard,
            explicitVMode = currentState.explicitVMode,
            lockedT9Syllables = incomingLocks,
            preEditCommittedText = preEditBuffer.committedText,
            settings = settings,
            isLandscape = host.isLandscape(),
            symbolUsage = host.symbolUsageSnapshot(),
            nowMs = host.nowMs()
        )

        when (lang) {
            InputLanguage.CHINESE -> {
                if (raw.length >= 2 && raw.startsWith("u") && c.radicalDictIndex.loadedCount.value == 0) {
                    host.ensureRadicalDictLoadedAsync(refreshComposing = true, refreshSymbols = false)
                } else if (settings.enableMixedCnEnInput && raw.length >= 2 &&
                    (!c.englishDictIndex.isLoaded() || !c.englishBigramIndex.isLoaded())
                ) {
                    host.ensureEnglishDictLoadedAsync()
                }
            }
            InputLanguage.JAPANESE -> {
                if (c.japaneseDictIndex.loadedCount.value == 0) {
                    host.ensureJapaneseDictLoadedAsync(raw, safeCursor)
                }
            }
            InputLanguage.ENGLISH -> {
                if (!c.englishDictIndex.isLoaded() || !c.englishBigramIndex.isLoaded()) {
                    host.ensureEnglishDictLoadedAsync()
                }
            }
        }

        val immediateDisplay = ImeSessionHelpers.computeImmediateDisplay(baseRequest)
        uiState.update {
            it.copy(
                composingRaw = raw,
                composingDisplay = immediateDisplay,
                composingHint = "",
                cloudStatusHint = "",
                composingCursor = safeCursor,
                preEditCommittedText = baseRequest.preEditCommittedText,
                candidates = if (wasIdle) emptyList() else it.candidates,
                candidateStripMode = CandidateStripMode.COMPOSING,
                t9SyllableOptions = if (wasIdle) emptyList() else it.t9SyllableOptions,
                t9LockedSyllable = incomingLocks.firstOrNull(),
                t9LockedSyllables = incomingLocks,
                selectedCandidateIndex = 0,
                pageIndex = 0,
                isIdleExpanded = false
            )
        }
        val syncedInline = if (raw.isNotEmpty()) {
            syncInlineComposing(
                preEditBuffer.committedText + immediateDisplay.ifEmpty { raw },
                settings,
                uiState.value
            )
        } else {
            clearInlineComposingIfActive()
            ""
        }
        val request = if (syncedInline.isEmpty()) baseRequest else baseRequest.copy(inlineComposingText = syncedInline)
        pendingComposingRequest = request
        if (wasIdle && raw.isNotEmpty()) {
            host.requestCursorTracking(true)
        }
        if (host.supportsAsyncComposing()) {
            host.syncFloatingImeBar()
        }
        return request
    }

    /**
     * Thread-safe, offloadable candidate decoding stage (`Dispatchers.Default` in production,
     * synchronous in JVM unit tests and settle fallbacks). Operates solely on immutable [request]
     * plus cached host context before cursor.
     */
    internal fun computeComposingQuery(request: ComposingQueryRequest): ComposingQueryResult =
        ImeSessionHelpers.computeComposingQuery(request) {
            readCommittedComposingContextBeforeCursor(16, request.inlineComposingText)
        }

    /**
     * Main-thread result commit with strict staleness guard (`seq == currentSeq && currentRaw == queryRaw`).
     * Stale results from superseded keystrokes are discarded without touching [uiState].
     */
    internal fun applyComposingQueryResult(
        request: ComposingQueryRequest,
        result: ComposingQueryResult
    ): Boolean {
        val currentSeq = host.currentComposingQuerySeq()
        val latest = uiState.value
        if (result.seq != currentSeq ||
            latest.composingRaw != result.raw ||
            latest.inputLanguage != result.inputLanguage
        ) {
            return false
        }
        if (pendingComposingRequest?.seq == result.seq) {
            pendingComposingRequest = null
        }

        uiState.update {
            it.copy(
                composingDisplay = result.displayText,
                composingHint = result.correctedHint,
                candidates = result.candidates,
                candidateStripMode = CandidateStripMode.COMPOSING,
                t9SyllableOptions = result.t9Options,
                t9LockedSyllable = result.effectiveLockedT9List.firstOrNull(),
                t9LockedSyllables = result.effectiveLockedT9List,
                selectedCandidateIndex = 0,
                pageIndex = 0,
                isIdleExpanded = false
            )
        }
        if (result.raw.isNotEmpty()) {
            syncInlineComposing(
                preEditBuffer.committedText + result.displayText.ifEmpty { result.raw },
                request.settings,
                uiState.value
            )
        }
        host.syncFloatingImeBar()

        val englishPreferred = host.isEnglishPreferredEditor()
        if (ImeSessionHelpers.shouldScheduleChineseCloudQuery(request, result, englishPreferred)) {
            host.scheduleCloudQuery(InputLanguage.CHINESE, result.raw, result.zhCloudQuery)
        } else if (ImeSessionHelpers.shouldScheduleJapaneseCloudQuery(request, result, englishPreferred)) {
            host.scheduleCloudQuery(InputLanguage.JAPANESE, result.raw, result.jaCloudQuery)
        }
        return true
    }

    /**
     * Ensures any in-flight async composing query matching the current composing raw is settled
     * before Space / Number / Punctuation / candidate commit reads [ImeUiState.candidates],
     * eliminating fast-typing race commits of stale candidates.
     */
    fun ensureComposingQuerySettled(): ImeUiState {
        val pending = pendingComposingRequest ?: return uiState.value
        val currentSeq = host.currentComposingQuerySeq()
        val currentState = uiState.value
        if (pending.seq != currentSeq ||
            currentState.composingRaw != pending.raw ||
            currentState.inputLanguage != pending.inputLanguage
        ) {
            pendingComposingRequest = null
            return currentState
        }
        val awaited = host.awaitComposingQuery(pending.seq)
        val result = if (awaited != null &&
            awaited.seq == pending.seq &&
            awaited.raw == pending.raw &&
            awaited.inputLanguage == pending.inputLanguage
        ) {
            awaited
        } else {
            host.cancelComposingJobOnly(pending.seq)
            computeComposingQuery(pending)
        }
        applyComposingQueryResult(pending, result)
        return uiState.value
    }

    fun commitSelectedOrRaw(
        trailingPunct: String? = null,
        appendPunctOnRawFallback: Boolean = trailingPunct != null
    ): Boolean {
        val state = ensureComposingQuerySettled()
        if (state.composingRaw.isEmpty()) return false
        if (state.candidates.isNotEmpty()) {
            commitCandidateAt(state.selectedCandidateIndex, trailingPunct = trailingPunct)
        } else {
            commitRawComposing()
            if (appendPunctOnRawFallback && trailingPunct != null) {
                host.commitDirectText(trailingPunct)
            }
        }
        return true
    }

    fun commitCandidateOnCurrentPage(localSlot: Int): Boolean {
        val state = ensureComposingQuerySettled()
        val pages = CandidatePaginator.buildPages(state.candidates)
        val safePage = state.pageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        val pageRange = pages.getOrNull(safePage) ?: return false
        val idx = pageRange.first + localSlot
        if (idx !in pageRange.first..pageRange.last) return false
        commitCandidateAt(idx)
        return true
    }

    fun resetComposingOnly() {
        clearInlineComposingIfActive()
        resetComposingStateOnly()
    }

    private fun resetComposingStateOnly() {
        pendingComposingRequest = null
        host.cancelComposingQuery()
        host.cancelCloudQuery()
        pendingPhraseCode = ""
        pendingPhraseWord = ""
        pendingPhraseCanonicalWord = ""
        preEditBuffer.clear()
        uiState.update {
            it.copy(
                composingRaw = "",
                composingDisplay = "",
                composingHint = "",
                cloudStatusHint = "",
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
        val preds = ImeSessionHelpers.buildNextWordPredictions(
            inputLanguage = st.inputLanguage,
            contextText = contextText,
            settings = settings,
            isEnglishPreferredEditor = host.isEnglishPreferredEditor()
        )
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
            c.pinyinEngine.recordBackspaceDemotion(
                lastCommittedPinyinCode,
                lastCommittedCanonicalWord.ifEmpty { lastCommittedWord },
                now
            )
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
            lastCommittedCanonicalWord = ""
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
            lastCommittedCanonicalWord = ""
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
        if (!ImeSessionHelpers.isCjkChar(deletedChar)) {
            clearIdleSuggestions()
            return sendSoftDel
        }
        val ctxBeforeDeleted = before.subSequence(0, before.length - 1)
        val corrections = c.pinyinEngine.queryPostDeleteCorrections(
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
            pendingPhraseCanonicalWord = preEditBuffer.committedCanonicalText
            updateComposing(popped.rawCode + raw, popped.rawCode.length)
            return true
        }
        val next = raw.removeRange(cursor - 1, cursor)
        if (next.isEmpty()) {
            val popped = preEditBuffer.popLast() ?: return false
            pendingPhraseCode = preEditBuffer.committedCanonicalCode
            pendingPhraseWord = preEditBuffer.committedText
            pendingPhraseCanonicalWord = preEditBuffer.committedCanonicalText
            updateComposing(popped.rawCode, popped.rawCode.length)
            return true
        }
        return false
    }

    fun commitRawComposing() {
        val raw = uiState.value.composingRaw
        val combined = preEditBuffer.combineForRawCommit(raw)
        if (combined.isNotEmpty()) {
            val hadInline = activeInlineComposingText.isNotEmpty()
            resetComposingStateOnly()
            val committedViaIc = host.commitDirectText(combined)
            finishInlineComposingAfterCommit(hadInline, committedViaIc)
        } else {
            resetComposingOnly()
        }
    }

    fun commitCandidateAt(index: Int, trailingPunct: String? = null) {
        val state = ensureComposingQuerySettled()
        val candidate = state.candidates.getOrNull(index) ?: return
        val raw = state.composingRaw
        val settingsNow = host.settingsSnapshot()
        val prevCtxWord = if (state.inputLanguage == InputLanguage.CHINESE && !state.isNoLearningField) {
            val rawCtx = preEditBuffer.buildCanonicalQueryContext(readCommittedComposingContextBeforeCursor(12))
            val normCtx = if (settingsNow.enableTraditionalChinese) {
                c.chineseScriptConverter.toSimplifiedForContext(rawCtx)
            } else {
                rawCtx
            }
            c.pinyinBigramIndex.extractContextWord(normCtx)
        } else ""
        val enTextBeforeCursor = if (state.inputLanguage == InputLanguage.ENGLISH && !state.isPasswordField) {
            readCommittedTextBeforeCursor(32)
        } else null
        val prevEnglishWord = if (enTextBeforeCursor != null && !state.isNoLearningField) {
            c.englishEngine.extractLastEnglishWord(enTextBeforeCursor)
        } else ""

        if (raw.isEmpty()) {
            val commitValue = candidate.commitText
            val canonicalWord = candidate.canonicalWord
            val isEmailDomainChip = candidate.annotation == "邮箱"
            val contextBeforeReplace = if (candidate.replaceBeforeCount > 0 && enTextBeforeCursor != null) {
                if (enTextBeforeCursor.length > candidate.replaceBeforeCount) {
                    enTextBeforeCursor.subSequence(0, enTextBeforeCursor.length - candidate.replaceBeforeCount)
                } else ""
            } else {
                enTextBeforeCursor
            }
            val appendEnSpace = ImeSessionHelpers.shouldAppendEnglishAutoSpace(
                state = state,
                candidate = candidate,
                remainingEmpty = true,
                trailingPunct = trailingPunct,
                enableEnglishAutoSpace = settingsNow.enableEnglishAutoSpace,
                isEnglishPreferredEditor = host.isEnglishPreferredEditor(),
                textBeforeCursor = contextBeforeReplace
            )
            val performCommit = {
                if (candidate.replaceBeforeCount > 0) {
                    host.deleteSurroundingText(candidate.replaceBeforeCount, 0)
                }
                if (appendEnSpace) {
                    host.commitDirectText("$commitValue ", applySmartRules = false)
                    host.onEnglishAutoSpaceCommitted(host.uptimeMs())
                } else {
                    host.commitDirectText(commitValue, applySmartRules = !isEmailDomainChip)
                }
            }
            if (candidate.replaceBeforeCount > 0) {
                host.withBatchEdit { performCommit() }
            } else {
                performCommit()
            }
            if (state.inputLanguage == InputLanguage.CHINESE && !state.isNoLearningField) {
                if (prevCtxWord.isNotEmpty() && candidate.replaceBeforeCount == 0 && !isEmailDomainChip) {
                    host.recordChineseBigramCommit(prevCtxWord, canonicalWord)
                }
                lastCommittedPinyinCode = ""
                lastCommittedWord = commitValue
                lastCommittedCanonicalWord = canonicalWord
                lastCommittedAtMs = host.nowMs()
                recordCommittedPhrase(commitValue)
                clearIdleSuggestions()
                if (trailingPunct != null) {
                    host.commitDirectText(trailingPunct)
                } else if (!isEmailDomainChip) {
                    showNextWordPredictions(if (candidate.replaceBeforeCount > 0) canonicalWord else (prevCtxWord + canonicalWord))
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
        val canonicalWord = candidate.canonicalWord
        val stageAsPreEdit = remaining.isNotEmpty() &&
            trailingPunct == null &&
            state.inputLanguage == InputLanguage.CHINESE
        val shouldAppendEnglishAutoSpace = ImeSessionHelpers.shouldAppendEnglishAutoSpace(
            state = state,
            candidate = candidate,
            remainingEmpty = remaining.isEmpty(),
            trailingPunct = trailingPunct,
            enableEnglishAutoSpace = settingsNow.enableEnglishAutoSpace,
            isEnglishPreferredEditor = host.isEnglishPreferredEditor(),
            textBeforeCursor = enTextBeforeCursor
        )

        val atomicCommitValue = if (stageAsPreEdit) commitValue else preEditBuffer.combineForFinalCommit(commitValue)
        if (!stageAsPreEdit) {
            val hadInline = activeInlineComposingText.isNotEmpty()
            if (atomicCommitValue.isEmpty()) {
                clearInlineComposingIfActive()
            } else {
                val committedViaIc = if (candidate.isSymbol && preEditBuffer.isEmpty && trailingPunct == null && remaining.isEmpty()) {
                    if (commitValue.contains('\n') || commitValue.length >= 4) {
                        host.markClipboardPasteUndoable(commitValue)
                    }
                    host.commitDirectSymbolOrPair(commitValue)
                } else if (shouldAppendEnglishAutoSpace) {
                    val committed = host.commitDirectText("$atomicCommitValue ", applySmartRules = false)
                    host.onEnglishAutoSpaceCommitted(host.uptimeMs())
                    committed
                } else {
                    if (atomicCommitValue.contains('\n')) {
                        host.markClipboardPasteUndoable(atomicCommitValue)
                    }
                    host.commitDirectText(atomicCommitValue, applySmartRules = '@' !in atomicCommitValue && candidate.annotation != "邮箱")
                }
                finishInlineComposingAfterCommit(hadInline, committedViaIc)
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
                c.pinyinEngine.clearBackspaceDemotion(canonicalCode, canonicalWord)
                host.recordChineseWordCommit(canonicalCode, canonicalWord)
            }
            if (prevCtxWord.isNotEmpty()) {
                host.recordChineseBigramCommit(prevCtxWord, canonicalWord)
            }
        } else if (canLearn && state.inputLanguage == InputLanguage.ENGLISH && !state.explicitVMode &&
            '@' !in commitValue && c.englishEngine.isAsciiEnglishWord(commitValue)
        ) {
            host.recordEnglishWordCommit(commitValue, prevEnglishWord)
        }

        if (remaining.isNotEmpty()) {
            if (stageAsPreEdit) {
                preEditBuffer.push(
                    rawCode = consumedCode,
                    canonicalCode = canonicalCode,
                    word = commitValue,
                    canonicalWord = canonicalWord
                )
                pendingPhraseCode = preEditBuffer.committedCanonicalCode
                pendingPhraseWord = preEditBuffer.committedText
                pendingPhraseCanonicalWord = preEditBuffer.committedCanonicalText
            } else if (canonicalCode.isNotEmpty()) {
                pendingPhraseCode += canonicalCode
                pendingPhraseWord += commitValue
                pendingPhraseCanonicalWord += canonicalWord
            }
            if (trailingPunct != null) {
                host.commitDirectText(remaining + trailingPunct)
                resetComposingOnly()
            } else {
                updateComposing(remaining, remaining.length, lockedT9Syllables = emptyList())
            }
        } else {
            val fullCode = (if (preEditBuffer.isNotEmpty) preEditBuffer.committedCanonicalCode else pendingPhraseCode) + canonicalCode
            val fullWord = if (preEditBuffer.isNotEmpty) preEditBuffer.combineForFinalCommit(commitValue) else (pendingPhraseWord + commitValue)
            val fullCanonicalWord = if (preEditBuffer.isNotEmpty) {
                preEditBuffer.combineCanonicalForFinalCommit(canonicalWord)
            } else {
                pendingPhraseCanonicalWord + canonicalWord
            }
            val hadPrefixPhrase = preEditBuffer.isNotEmpty || pendingPhraseWord.isNotEmpty()
            if (canLearn &&
                hadPrefixPhrase &&
                fullCode.isNotEmpty() &&
                !candidate.isRadical &&
                !candidate.isSymbol &&
                state.inputLanguage == InputLanguage.CHINESE &&
                !PinyinEngine.isUrlOrEmailRaw(raw)
            ) {
                if (fullCanonicalWord.length in 2..6) {
                    host.recordChineseWordCommit(fullCode, fullCanonicalWord)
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
                lastCommittedCanonicalWord = fullCanonicalWord
                lastCommittedAtMs = host.nowMs()
            }
            resetComposingOnly()
            if (trailingPunct != null) {
                host.commitDirectText(trailingPunct)
            } else if (shouldPredictNext) {
                showNextWordPredictions(if (state.inputLanguage == InputLanguage.ENGLISH) commitValue else fullCanonicalWord)
            }
            host.refreshEnglishAutoCap()
        }
    }

    fun resolveCanonicalPinyinCode(rawSegment: String, state: ImeUiState, isFullComposing: Boolean): String =
        ImeSessionHelpers.resolveCanonicalPinyinCode(
            rawSegment = rawSegment,
            state = state,
            settings = host.settingsSnapshot(),
            isLandscape = host.isLandscape(),
            isFullComposing = isFullComposing
        )
}
