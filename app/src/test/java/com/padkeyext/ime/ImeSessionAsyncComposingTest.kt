package com.padkeyext.ime

import com.padkeyext.AppContainer
import com.padkeyext.data.db.SymbolUsageEntity
import com.padkeyext.data.english.EnglishDictIndex
import com.padkeyext.data.pinyin.PinyinBigramIndex
import com.padkeyext.data.pinyin.PinyinCollocationLm
import com.padkeyext.data.pinyin.PinyinDictIndex
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.pinyin.ShuangpinScheme
import com.padkeyext.data.prefs.InputLanguage
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.symbol.RadicalDictIndex
import com.padkeyext.data.symbol.SymbolAssetsIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Pure-JVM unit tests verifying off-main-thread composing query dispatch, monotonic sequence
 * staleness rejection, cancellation, per-word context caching, and fast-commit settle fallback.
 */
class ImeSessionAsyncComposingTest {

    companion object {
        private val container = AppContainer.createIsolated()

        private fun findAsset(name: String): File = listOf(
            File("src/main/assets/$name"),
            File("app/src/main/assets/$name")
        ).first { it.isFile }

        @JvmStatic
        @BeforeClass
        fun loadAssets() {
            AppContainer.install(container)
            container.pinyinDictIndex.loadFromFile(findAsset("pinyin_dict.bin"))
            container.pinyinBigramIndex.loadFromFile(findAsset("pinyin_bigram.bin"))
            container.collocationLm.loadBuiltInFromFile(findAsset("pinyin_lm.bin"))
            findAsset("english_dict.bin").inputStream().use { container.englishDictIndex.loadFromStream(it) }
            findAsset("emoji_dict.bin").inputStream().use { container.symbolAssetsIndex.loadEmojiFromStream(it) }
            findAsset("kaomoji_dict.bin").inputStream().use { container.symbolAssetsIndex.loadKaomojiFromStream(it) }
            findAsset("radical_pinyin.bin").inputStream().use { container.radicalDictIndex.loadFromGzipStream(it) }
        }
    }

    private data class QueuedAsyncQuery(
        val request: ComposingQueryRequest,
        val compute: (ComposingQueryRequest) -> ComposingQueryResult,
        val onResult: (ComposingQueryRequest, ComposingQueryResult) -> Unit,
        var cancelled: Boolean = false
    )

    /**
     * Deterministic manual async host bridge: captures every dispatched composing query so tests
     * can complete/deliver them in arbitrary out-of-order sequences or simulate fast commits while
     * queries are still in-flight.
     */
    private class ManualAsyncHostBridge(
        var settings: PadKeySettings = PadKeySettings()
    ) : ImeHostBridge {
        val committed = StringBuilder()
        val seq = AtomicLong(0L)
        val dispatched = mutableListOf<QueuedAsyncQuery>()
        val cloudQueries = mutableListOf<Triple<InputLanguage, String, String>>()
        val contextReads = AtomicInteger(0)
        var currentTimeMs: Long = 1_760_000_000_000L
        var contextInvalidations: Int = 0
        var cancelJobOnlyCalls = mutableListOf<Long>()
        var precomputedAwaitResults = mutableMapOf<Long, ComposingQueryResult>()

        override fun supportsAsyncComposing(): Boolean = true
        override fun currentComposingQuerySeq(): Long = seq.get()
        override fun beginComposingQuery(): Long {
            dispatched.forEach { it.cancelled = true }
            return seq.incrementAndGet()
        }

        override fun cancelComposingQuery() {
            seq.incrementAndGet()
            dispatched.forEach { it.cancelled = true }
        }

        override fun cancelComposingJobOnly(expectedSeq: Long) {
            cancelJobOnlyCalls.add(expectedSeq)
            dispatched.filter { it.request.seq == expectedSeq }.forEach { it.cancelled = true }
        }

        override fun invalidateComposingContextCache() {
            contextInvalidations++
        }

        override fun dispatchComposingQuery(
            request: ComposingQueryRequest,
            compute: (ComposingQueryRequest) -> ComposingQueryResult,
            onResult: (ComposingQueryRequest, ComposingQueryResult) -> Unit
        ) {
            dispatched.add(QueuedAsyncQuery(request, compute, onResult))
        }

        override fun awaitComposingQuery(seq: Long): ComposingQueryResult? =
            precomputedAwaitResults.remove(seq)

        override fun readTextBeforeCursor(maxChars: Int): CharSequence {
            contextReads.incrementAndGet()
            return committed.takeLast(maxChars)
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int) {
            val del = beforeLength.coerceAtMost(committed.length)
            committed.delete(committed.length - del, committed.length)
        }

        override fun sendSoftBackspace() {
            if (committed.isNotEmpty()) committed.deleteCharAt(committed.length - 1)
        }

        override fun commitDirectText(text: String, applySmartRules: Boolean): Boolean {
            committed.append(text)
            return true
        }

        override fun commitDirectSymbolOrPair(symbol: String): Boolean {
            committed.append(symbol)
            return true
        }

        override fun markClipboardPasteUndoable(text: String) {}
        override fun onEnglishAutoSpaceCommitted(uptimeMs: Long) {}
        override fun recordEnglishAutoCorrect(raw: String, committed: String, uptimeMs: Long) {}
        override fun isLandscape(): Boolean = false
        override fun isEnglishPreferredEditor(): Boolean = false
        override fun requestCursorTracking(enabled: Boolean) {}
        override fun syncFloatingImeBar() {}
        override fun onIdleSuggestionsReset() {}
        override fun refreshEnglishAutoCap() {}
        override fun ensureRadicalDictLoadedAsync(refreshComposing: Boolean, refreshSymbols: Boolean) {}
        override fun ensureJapaneseDictLoadedAsync(raw: String, cursorPos: Int) {}
        override fun scheduleCloudQuery(lang: InputLanguage, raw: String, query: String) {
            cloudQueries.add(Triple(lang, raw, query))
        }

        override fun cancelCloudQuery() {}
        override fun recordChineseWordCommit(code: String, word: String) {}
        override fun recordChineseBigramCommit(prev: String, next: String) {}
        override fun recordEnglishWordCommit(word: String, prevEnglishWord: String) {}
        override fun recordSymbolUsage(symbol: String) {}
        override fun symbolUsageSnapshot(): Map<String, SymbolUsageEntity> = emptyMap()
        override fun nowMs(): Long = currentTimeMs
        override fun settingsSnapshot(): PadKeySettings = settings
    }

    private fun newManualSession(
        initialState: ImeUiState = ImeUiState(),
        settings: PadKeySettings = PadKeySettings()
    ): Triple<MutableStateFlow<ImeUiState>, ManualAsyncHostBridge, ImeSessionController> {
        AppContainer.install(container); container.pinyinEngine.clearAllDemotions()
        val state = MutableStateFlow(initialState)
        val host = ManualAsyncHostBridge(settings)
        return Triple(state, host, ImeSessionController(state, host))
    }

    @Test
    fun lightweightSyncStageUpdatesDisplayAndCursorBeforeAsyncQueryFinishes() {
        // Chinese full pinyin
        val (zhState, zhHost, zhSession) = newManualSession()
        zhSession.updateComposing("nihao", cursorPos = 3)
        assertEquals("nihao", zhState.value.composingRaw)
        assertEquals("ni'hao", zhState.value.composingDisplay)
        assertEquals(3, zhState.value.composingCursor)
        assertTrue("Candidates stay empty until async result lands from idle", zhState.value.candidates.isEmpty())
        assertEquals(0, zhHost.contextReads.get())
        assertEquals(1, zhHost.dispatched.size)

        // Shuangpin expanded display
        val (spState, _, spSession) = newManualSession(
            settings = PadKeySettings(shuangpinScheme = ShuangpinScheme.XIAOHE, shuangpinDisplayRawKeys = false)
        )
        spSession.updateComposing("nihc")
        assertEquals("nihc", spState.value.composingRaw)
        assertTrue("Expected immediate expanded shuangpin display", spState.value.composingDisplay.contains("hao"))

        // English
        val (enState, _, enSession) = newManualSession(
            initialState = ImeUiState(inputLanguage = InputLanguage.ENGLISH)
        )
        enSession.updateComposing("hello", cursorPos = 2)
        assertEquals("hello", enState.value.composingRaw)
        assertEquals("hello", enState.value.composingDisplay)
        assertEquals(2, enState.value.composingCursor)

        // Japanese immediate kana display
        val (jaState, _, jaSession) = newManualSession(
            initialState = ImeUiState(inputLanguage = InputLanguage.JAPANESE)
        )
        jaSession.updateComposing("nihongo")
        assertEquals("nihongo", jaState.value.composingRaw)
        assertEquals("にほんご", jaState.value.composingDisplay)
    }

    @Test
    fun rapidSequentialTypingDropsStaleOutOfOrderResults() {
        val (state, host, session) = newManualSession(
            settings = PadKeySettings(enableCloudPinyin = true)
        )
        session.updateComposing("n")
        session.updateComposing("ni")
        session.updateComposing("nih")
        session.updateComposing("niha")
        session.updateComposing("nihao")

        assertEquals(5, host.dispatched.size)
        // First 4 queries must be marked cancelled when superseded
        for (i in 0..3) {
            assertTrue("Query $i should be cancelled by newer keystroke", host.dispatched[i].cancelled)
        }
        assertFalse("Latest query should remain active", host.dispatched[4].cancelled)

        // Deliver latest ("nihao") first
        val latestTask = host.dispatched[4]
        val latestResult = latestTask.compute(latestTask.request)
        assertTrue(session.applyComposingQueryResult(latestTask.request, latestResult))
        assertEquals("nihao", state.value.composingRaw)
        assertEquals("你好", state.value.candidates.first().text)
        assertEquals(1, host.cloudQueries.size)
        assertEquals("nihao", host.cloudQueries.first().second)

        // Now deliver stale earlier queries ("ni" and "niha") out-of-order AFTER latest already landed
        for (staleIdx in listOf(1, 3)) {
            val staleTask = host.dispatched[staleIdx]
            val staleResult = staleTask.compute(staleTask.request)
            assertFalse(
                "Stale query seq=${staleTask.request.seq} raw=${staleTask.request.raw} must be dropped",
                session.applyComposingQueryResult(staleTask.request, staleResult)
            )
        }

        // Latest composing state and candidates must remain completely untouched
        assertEquals("nihao", state.value.composingRaw)
        assertEquals("你好", state.value.candidates.first().text)
        assertEquals(1, host.cloudQueries.size)
    }

    @Test
    fun sameRawAbaSequenceGuardDropsSupersededSeq() {
        val (state, host, session) = newManualSession()
        session.updateComposing("ni") // seq = 1
        session.updateComposing("nih") // seq = 2
        session.updateComposing("ni") // seq = 3 (same raw as seq = 1!)

        val staleSeq1 = host.dispatched[0]
        val staleResult = staleSeq1.compute(staleSeq1.request)
        assertFalse(
            "ABA stale result with matching raw='ni' but old seq=1 must be dropped",
            session.applyComposingQueryResult(staleSeq1.request, staleResult)
        )
        assertTrue("Candidates should not be populated by dropped seq=1 result", state.value.candidates.isEmpty())

        val activeSeq3 = host.dispatched[2]
        val activeResult = activeSeq3.compute(activeSeq3.request)
        assertTrue(session.applyComposingQueryResult(activeSeq3.request, activeResult))
        assertEquals("你", state.value.candidates.first().text)
    }

    @Test
    fun resetAndRawCommitDuringInFlightQueryDropLateResult() {
        val (state, host, session) = newManualSession()
        session.updateComposing("nihao")
        val task1 = host.dispatched[0]
        val res1 = task1.compute(task1.request)

        session.resetComposingOnly()
        assertFalse(session.applyComposingQueryResult(task1.request, res1))
        assertEquals("", state.value.composingRaw)
        assertTrue(state.value.candidates.isEmpty())

        // Enter / commitRawComposing while in-flight
        session.updateComposing("nihao")
        val task2 = host.dispatched[1]
        val res2 = task2.compute(task2.request)
        session.commitRawComposing()
        assertEquals("nihao", host.committed.toString())
        assertFalse(session.applyComposingQueryResult(task2.request, res2))
        assertEquals("", state.value.composingRaw)
        assertTrue(state.value.candidates.isEmpty())
    }

    @Test
    fun fastSpaceNumberAndPunctCommitSettlesInFlightQueryWithoutStaleCandidateBug() {
        // Case 1: "ni" already settled -> user types "nihao" and IMMEDIATELY hits Space before async lands
        val (state, host, session) = newManualSession()
        session.updateComposing("ni")
        val niTask = host.dispatched[0]
        assertTrue(session.applyComposingQueryResult(niTask.request, niTask.compute(niTask.request)))
        assertEquals("你", state.value.candidates.first().text)

        session.updateComposing("nihao")
        // Before async finishes, UI temporarily retains previous composing candidates ("你") to avoid flicker
        assertEquals("nihao", state.value.composingRaw)
        assertEquals("你", state.value.candidates.first().text)
        assertNotNull(session.pendingComposingRequest)

        // User slams Space -> must settle "nihao" synchronously and commit "你好", NEVER stale "你"!
        assertTrue(session.commitSelectedOrRaw())
        assertEquals("你好", host.committed.toString())
        assertEquals("", state.value.composingRaw)
        assertNull(session.pendingComposingRequest)
        assertTrue(host.cancelJobOnlyCalls.contains(host.dispatched[1].request.seq))

        // Late callback from background "nihao" job arrives after commit -> must be dropped
        val lateTask = host.dispatched[1]
        assertFalse(session.applyComposingQueryResult(lateTask.request, lateTask.compute(lateTask.request)))
        assertEquals("", state.value.composingRaw)

        // Case 2: From idle (candidates temporarily empty), type "nihao" and immediately press Number 1
        host.committed.clear()
        session.updateComposing("nihao")
        assertTrue(state.value.candidates.isEmpty())
        assertTrue(session.commitCandidateOnCurrentPage(0))
        assertEquals("你好", host.committed.toString())

        // Case 3: In-flight query + immediate trailing punctuation
        host.committed.clear()
        session.updateComposing("nihao")
        assertTrue(session.commitSelectedOrRaw(trailingPunct = "，"))
        assertEquals("你好，", host.committed.toString())
    }

    @Test
    fun languageSwitchDuringInFlightQueryDropsStaleLanguageResult() {
        val (state, host, session) = newManualSession()
        session.updateComposing("hello")
        val zhTask = host.dispatched[0]
        val zhRes = zhTask.compute(zhTask.request)

        // Switch language to English (same composingRaw="hello") without touching seq
        state.value = state.value.copy(inputLanguage = InputLanguage.ENGLISH)
        assertFalse(
            "Result from CHINESE must be rejected after switching to ENGLISH",
            session.applyComposingQueryResult(zhTask.request, zhRes)
        )
    }

    @Test
    fun coordinatorOffloadsToDefaultDispatcherCachesContextPerWordAndSettlesFastCommit() {
        AppContainer.install(container); container.pinyinEngine.clearAllDemotions()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val mainQueue = ConcurrentLinkedQueue<() -> Unit>()
        val resultSignal = AtomicInteger(0)
        val latchRef = AtomicReference(CountDownLatch(1))
        val coordinator = ImeComposingQueryCoordinator(
            scope = scope,
            computeDispatcher = Dispatchers.Default,
            awaitTimeoutMs = 500L,
            postToMain = { block ->
                mainQueue.add(block)
                resultSignal.incrementAndGet()
                latchRef.get().countDown()
            }
        )
        val state = MutableStateFlow(ImeUiState())
        val committed = StringBuilder("今天")
        val binderReadCount = AtomicInteger(0)
        val workerThreads = ConcurrentLinkedQueue<String>()

        val bridge = object : ImeHostBridge {
            override fun supportsAsyncComposing(): Boolean = true
            override fun currentComposingQuerySeq(): Long = coordinator.currentSeq()
            override fun beginComposingQuery(): Long = coordinator.beginQuery()
            override fun cancelComposingQuery() = coordinator.cancelActiveQuery()
            override fun cancelComposingJobOnly(expectedSeq: Long) = coordinator.cancelJobOnly(expectedSeq)
            override fun invalidateComposingContextCache() = coordinator.invalidateContextCache()
            override fun readComposingContextBeforeCursor(maxChars: Int): CharSequence? =
                coordinator.readCachedContextBeforeCursor(maxChars) { readTextBeforeCursor(it) }

            override fun dispatchComposingQuery(
                request: ComposingQueryRequest,
                compute: (ComposingQueryRequest) -> ComposingQueryResult,
                onResult: (ComposingQueryRequest, ComposingQueryResult) -> Unit
            ) {
                coordinator.dispatch(
                    request = request,
                    compute = { req ->
                        workerThreads.add(Thread.currentThread().name)
                        compute(req)
                    },
                    onMainResult = onResult
                )
            }

            override fun awaitComposingQuery(seq: Long): ComposingQueryResult? = coordinator.awaitResult(seq)
            override fun readTextBeforeCursor(maxChars: Int): CharSequence {
                binderReadCount.incrementAndGet()
                return committed.takeLast(maxChars)
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int) {
                coordinator.invalidateContextCache()
                val del = beforeLength.coerceAtMost(committed.length)
                committed.delete(committed.length - del, committed.length)
            }

            override fun sendSoftBackspace() {
                coordinator.invalidateContextCache()
                if (committed.isNotEmpty()) committed.deleteCharAt(committed.length - 1)
            }

            override fun commitDirectText(text: String, applySmartRules: Boolean): Boolean {
                coordinator.invalidateContextCache()
                committed.append(text)
                return true
            }

            override fun commitDirectSymbolOrPair(symbol: String): Boolean {
                coordinator.invalidateContextCache()
                committed.append(symbol)
                return true
            }

            override fun markClipboardPasteUndoable(text: String) {}
            override fun onEnglishAutoSpaceCommitted(uptimeMs: Long) {}
            override fun recordEnglishAutoCorrect(raw: String, committed: String, uptimeMs: Long) {}
            override fun isLandscape(): Boolean = false
            override fun isEnglishPreferredEditor(): Boolean = false
            override fun requestCursorTracking(enabled: Boolean) {}
            override fun syncFloatingImeBar() {}
            override fun onIdleSuggestionsReset() {}
            override fun refreshEnglishAutoCap() {}
            override fun ensureRadicalDictLoadedAsync(refreshComposing: Boolean, refreshSymbols: Boolean) {}
            override fun ensureJapaneseDictLoadedAsync(raw: String, cursorPos: Int) {}
            override fun scheduleCloudQuery(lang: InputLanguage, raw: String, query: String) {}
            override fun cancelCloudQuery() {}
            override fun recordChineseWordCommit(code: String, word: String) {}
            override fun recordChineseBigramCommit(prev: String, next: String) {}
            override fun recordEnglishWordCommit(word: String, prevEnglishWord: String) {}
            override fun recordSymbolUsage(symbol: String) {}
            override fun symbolUsageSnapshot(): Map<String, SymbolUsageEntity> = emptyMap()
            override fun settingsSnapshot(): PadKeySettings = PadKeySettings()
        }

        val session = ImeSessionController(state, bridge)
        try {
            // 1. Type "tianqi" letter by letter -> verify worker offload & single cached context read
            val word = "tianqi"
            for (len in 1..word.length) {
                val stepLatch = CountDownLatch(1)
                latchRef.set(stepLatch)
                session.updateComposing(word.substring(0, len))
                assertTrue("Expected async result for prefix len=$len", stepLatch.await(3, TimeUnit.SECONDS))
                while (true) {
                    val task = mainQueue.poll() ?: break
                    task()
                }
            }
            assertEquals("tianqi", state.value.composingRaw)
            assertTrue("Expected 天气 in candidates", state.value.candidates.any { it.text == "天气" })
            assertEquals(
                "Context Binder IPC should execute only once across all 6 keystrokes of the same word",
                1,
                binderReadCount.get()
            )
            assertTrue(
                "Expected query computation to execute on Dispatchers.Default worker thread",
                workerThreads.any { it.contains("DefaultDispatcher") }
            )

            // 2. Commit 天气 -> invalidates context cache
            val tqIdx = state.value.candidates.indexOfFirst { it.text == "天气" }
            assertTrue(tqIdx >= 0)
            session.commitCandidateAt(tqIdx)
            assertEquals("今天天气", committed.toString())

            // 3. Immediately type "nihao" and hit Space WITHOUT pumping mainQueue first -> awaits worker & commits 你好!
            session.updateComposing("nihao")
            assertTrue(session.commitSelectedOrRaw())
            assertEquals("今天天气你好", committed.toString())
            assertEquals("Context cache must refresh after commit for the new word", 2, binderReadCount.get())

            // Drain any remaining posted callbacks -> must be harmless no-ops due to seq guard
            while (true) {
                val task = mainQueue.poll() ?: break
                task()
            }
            assertEquals("", state.value.composingRaw)
        } finally {
            coordinator.destroy()
            scope.cancel()
        }
    }
}
