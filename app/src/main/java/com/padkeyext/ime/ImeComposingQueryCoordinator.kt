package com.padkeyext.ime

import com.padkeyext.data.db.SymbolUsageEntity
import com.padkeyext.data.pinyin.ImeCandidate
import com.padkeyext.data.prefs.InputLanguage
import com.padkeyext.data.prefs.PadKeySettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Immutable snapshot captured during the lightweight main-thread phase of [ImeSessionController.updateComposing],
 * safe to pass across threads to [ImeSessionController.computeComposingQuery].
 */
internal data class ComposingQueryRequest(
    val seq: Long,
    val raw: String,
    val cursorPos: Int,
    val inputLanguage: InputLanguage,
    val isNoLearningField: Boolean,
    val showSoftKeyboard: Boolean,
    val explicitVMode: Boolean,
    val lockedT9Syllables: List<String>,
    val preEditCommittedText: String,
    val settings: PadKeySettings,
    val isLandscape: Boolean,
    val symbolUsage: Map<String, SymbolUsageEntity>,
    val nowMs: Long,
    val inlineComposingText: String = ""
)

/**
 * Immutable result produced by [ImeSessionController.computeComposingQuery] on a worker thread
 * (or synchronously in JVM tests / settle fallback) and applied back on the main thread only when
 * `seq == currentSeq && currentRaw == raw && currentLang == inputLanguage`.
 */
internal data class ComposingQueryResult(
    val seq: Long,
    val raw: String,
    val inputLanguage: InputLanguage,
    val candidates: List<ImeCandidate>,
    val displayText: String,
    val correctedHint: String,
    val t9Options: List<String> = emptyList(),
    val effectiveLockedT9List: List<String> = emptyList(),
    val zhCloudQuery: String = "",
    val jaCloudQuery: String = ""
)

/**
 * Coordinates off-main-thread candidate decoding (`Dispatchers.Default`) with:
 * - Monotonic [AtomicLong] sequence numbering ([composingQuerySeq]) to discard stale/out-of-order results
 * - Immediate cancellation of superseded [composingJob]
 * - Per-composing-session caching of `readTextBeforeCursor()` so Binder IPC runs at most once per word
 *   off the main thread and is invalidated on commit/delete/reset/selection changes
 * - Bounded [awaitResult] so fast Space / Number / Punctuation commits settle the latest in-flight
 *   query cleanly without ever committing stale candidates from the previous keystroke.
 */
internal class ImeComposingQueryCoordinator(
    private val scope: CoroutineScope,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val awaitTimeoutMs: Long = DEFAULT_AWAIT_TIMEOUT_MS,
    private val postToMain: (() -> Unit) -> Unit
) {
    internal val composingQuerySeq = AtomicLong(0L)

    @Volatile
    internal var composingJob: Job? = null
        private set

    @Volatile
    private var inFlightSeq: Long = 0L

    @Volatile
    private var inFlightFuture: CompletableFuture<ComposingQueryResult>? = null

    private val contextCacheLock = Any()
    private var contextCacheValid = false
    private var cachedContextBeforeCursor: String? = null
    private var contextEpoch = 0L

    fun currentSeq(): Long = composingQuerySeq.get()

    fun beginQuery(): Long {
        val nextSeq = composingQuerySeq.incrementAndGet()
        cancelInFlightLocked()
        return nextSeq
    }

    fun cancelActiveQuery() {
        composingQuerySeq.incrementAndGet()
        cancelInFlightLocked()
        invalidateContextCache()
    }

    /**
     * Cancels the background coroutine for [expectedSeq] without advancing [composingQuerySeq],
     * used right before a synchronous main-thread fallback computes and applies [expectedSeq].
     */
    fun cancelJobOnly(expectedSeq: Long) {
        if (inFlightSeq == expectedSeq) {
            cancelInFlightLocked()
        }
    }

    fun invalidateContextCache() {
        synchronized(contextCacheLock) {
            contextEpoch++
            contextCacheValid = false
            cachedContextBeforeCursor = null
        }
    }

    fun readCachedContextBeforeCursor(
        maxChars: Int,
        reader: (Int) -> CharSequence?
    ): CharSequence? {
        val epochBefore = synchronized(contextCacheLock) {
            if (contextCacheValid) return cachedContextBeforeCursor
            contextEpoch
        }
        val fresh = reader(maxChars)?.toString()
        synchronized(contextCacheLock) {
            if (contextEpoch == epochBefore) {
                cachedContextBeforeCursor = fresh
                contextCacheValid = true
            }
        }
        return fresh
    }

    fun dispatch(
        request: ComposingQueryRequest,
        compute: (ComposingQueryRequest) -> ComposingQueryResult,
        onMainResult: (ComposingQueryRequest, ComposingQueryResult) -> Unit
    ) {
        val future = CompletableFuture<ComposingQueryResult>()
        inFlightSeq = request.seq
        inFlightFuture = future
        val job = scope.launch(computeDispatcher) {
            if (request.seq != composingQuerySeq.get()) {
                future.cancel(false)
                return@launch
            }
            val result = try {
                compute(request)
            } catch (ce: CancellationException) {
                future.cancel(false)
                throw ce
            } catch (t: Throwable) {
                future.completeExceptionally(t)
                return@launch
            }
            future.complete(result)
            if (!isActive || request.seq != composingQuerySeq.get()) {
                return@launch
            }
            postToMain {
                if (request.seq == composingQuerySeq.get()) {
                    onMainResult(request, result)
                }
            }
        }
        composingJob = job
        // Handle the rare race where beginQuery()/cancelActiveQuery() ran on another thread before assignment.
        if (request.seq != composingQuerySeq.get()) {
            job.cancel()
            future.cancel(false)
        }
    }

    fun awaitResult(seq: Long): ComposingQueryResult? {
        val future = if (inFlightSeq == seq) inFlightFuture else null
        if (future == null || future.isCancelled) return null
        return try {
            future.get(awaitTimeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            null
        }
    }

    fun destroy() {
        cancelActiveQuery()
    }

    private fun cancelInFlightLocked() {
        composingJob?.cancel()
        composingJob = null
        inFlightFuture?.cancel(false)
        inFlightFuture = null
        inFlightSeq = 0L
    }

    companion object {
        internal const val DEFAULT_AWAIT_TIMEOUT_MS = 45L
    }
}
