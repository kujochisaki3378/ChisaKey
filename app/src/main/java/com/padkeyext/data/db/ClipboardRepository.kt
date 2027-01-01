package com.padkeyext.data.db

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.util.Log
import com.padkeyext.core.Clock
import com.padkeyext.data.pinyin.ClipboardTransientLexicon
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.symbol.SymbolRepository
import com.padkeyext.model.ClipPreviewItem
import com.padkeyext.model.formatRelativeTime
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Single source of truth for clipboard capture, persistence and overlay filtering.
 *
 * Centralizes `isSensitiveClip` / `extractSafeClipboardText` / `saveClipboardText` /
 * `buildFilteredClipItems` so IME clipboard capture and overlay display keep identical
 * ordering, filtering, and trim semantics.
 */
class ClipboardRepository(
    private val transientLexicon: ClipboardTransientLexicon = com.padkeyext.AppContainer.current.clipboardTransientLexicon,
    private val settingsProvider: () -> PadKeySettings = { AppPrefs.settings.value },
    private val clock: Clock = Clock.SYSTEM
) {

    private data class ClipSignature(
        val textHash: Int,
        val text: String,
        val timestampMs: Long
    ) {
        fun matches(candidate: String): Boolean =
            textHash == candidate.hashCode() && text == candidate
    }

    private val stateLock = Any()
    private val saveMutex = Mutex()

    private var lastInternalWrite: ClipSignature? = null
    private var lastSavedClip: ClipSignature? = null

    /**
     * Records an internal clipboard write so subsequent loopback notifications with the exact
     * same text within [INTERNAL_WRITE_ECHO_WINDOW_MS] are ignored without swallowing any
     * different text copied by the user.
     */
    fun recordInternalWrite(
        text: String,
        nowMs: Long = clock.nowMs()
    ) {
        if (text.isBlank()) return
        synchronized(stateLock) {
            lastInternalWrite = ClipSignature(
                textHash = text.hashCode(),
                text = text,
                timestampMs = nowMs
            )
        }
    }

    /** Clears the internal write marker (e.g. if `setPrimaryClip` threw an exception). */
    fun clearInternalWriteRecord(expectedText: String? = null) {
        synchronized(stateLock) {
            if (expectedText == null || lastInternalWrite?.matches(expectedText) == true) {
                lastInternalWrite = null
            }
        }
    }

    /**
     * Returns true iff [text] exactly matches the most recent internal write recorded within
     * [INTERNAL_WRITE_ECHO_WINDOW_MS]. Different texts always return false immediately.
     */
    fun shouldSkipInternalWriteEcho(
        text: String,
        nowMs: Long = clock.nowMs()
    ): Boolean {
        if (text.isBlank()) return false
        synchronized(stateLock) {
            val rec = lastInternalWrite ?: return false
            val elapsed = nowMs - rec.timestampMs
            if (elapsed !in 0L..INTERNAL_WRITE_ECHO_WINDOW_MS) {
                lastInternalWrite = null
                return false
            }
            return rec.matches(text)
        }
    }

    /** Invalidates short-term save dedupe when a clip is deleted so immediate re-copy works. */
    fun invalidateRecentSavedText(text: String) {
        if (text.isBlank()) return
        transientLexicon.removeSource(text)
        synchronized(stateLock) {
            if (lastSavedClip?.matches(text) == true) {
                lastSavedClip = null
            }
        }
    }

    fun invalidateRecentSavedTexts(texts: Collection<String>) {
        if (texts.isEmpty()) return
        transientLexicon.removeSources(texts)
        synchronized(stateLock) {
            val current = lastSavedClip ?: return
            if (texts.any { current.matches(it) }) {
                lastSavedClip = null
            }
        }
    }

    fun clearTransientState() {
        synchronized(stateLock) {
            lastInternalWrite = null
            lastSavedClip = null
        }
        transientLexicon.clear()
    }

    private fun isRecentDuplicateSave(text: String, nowMs: Long): Boolean {
        synchronized(stateLock) {
            val rec = lastSavedClip ?: return false
            val elapsed = nowMs - rec.timestampMs
            if (elapsed > DUPLICATE_SAVE_WINDOW_MS) {
                lastSavedClip = null
                return false
            }
            if (elapsed < -DUPLICATE_SAVE_WINDOW_MS) {
                return false
            }
            return rec.matches(text)
        }
    }

    /**
     * Android 13+ flags OTPs/passwords through [ClipDescription.EXTRA_IS_SENSITIVE]; older apps
     * use a private extras key, so both are checked.
     */
    fun isSensitiveClip(clip: ClipData): Boolean {
        val extras = clip.description.extras ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false)) return true
        }
        return extras.getBoolean(LEGACY_SENSITIVE_EXTRA, false)
    }

    /**
     * Reads the primary clip unless the foreground app is ignored or the clip is marked sensitive.
     * Returns the first item coerced to text, or null when there is nothing safe/usable to store.
     */
    fun extractSafeClipboardText(
        context: Context,
        clipboardManager: ClipboardManager,
        foregroundPackage: String?,
        settings: PadKeySettings = settingsProvider()
    ): String? {
        if (foregroundPackage != null && foregroundPackage in settings.ignoredPackages) {
            Log.d(TAG, "Skipped clipboard from ignored package: $foregroundPackage")
            return null
        }

        val clip = try {
            clipboardManager.primaryClip
        } catch (e: Exception) {
            Log.d(TAG, "Clipboard read skipped: ${e.message}")
            null
        } ?: return null

        if (settings.ignoreSensitiveClips && isSensitiveClip(clip)) {
            Log.i(TAG, "Skipped sensitive clipboard item")
            return null
        }

        if (clip.itemCount <= 0) return null
        return clip.getItemAt(0)
            ?.coerceToText(context)
            ?.toString()
            ?.takeIf { it.isNotBlank() }
    }

    /**
     * Inserts or refreshes a clipboard row by exact text, then trims the non-pinned history down to
     * [MAX_NON_PINNED_CLIPS] rows, evicting the lowest-value (useCount/updatedAt) entries first.
     *
     * Skips exact-match internal write echoes within [INTERNAL_WRITE_ECHO_WINDOW_MS] and serializes
     * short-term duplicate saves within [DUPLICATE_SAVE_WINDOW_MS] so concurrent services do not
     * race on Room DB. Returns true if the database was written, false if skipped.
     */
    suspend fun saveClipboardText(
        clipDao: ClipDao,
        text: String,
        now: Long = clock.nowMs()
    ): Boolean {
        if (text.isBlank()) return false
        if (shouldSkipInternalWriteEcho(text, now)) return false

        return saveMutex.withLock {
            if (shouldSkipInternalWriteEcho(text, now)) return@withLock false
            if (isRecentDuplicateSave(text, now)) return@withLock false

            val existing = clipDao.findByExactText(text)
            if (existing != null) {
                clipDao.update(existing.copy(updatedAt = now))
            } else {
                clipDao.insert(
                    ClipEntity(
                        text = text,
                        isPinned = false,
                        createdAt = now,
                        updatedAt = now
                    )
                )
                val nonPinnedCount = clipDao.countNonPinned()
                if (nonPinnedCount > MAX_NON_PINNED_CLIPS) {
                    clipDao.deleteLowestValueOverflow(nonPinnedCount - MAX_NON_PINNED_CLIPS)
                }
            }
            synchronized(stateLock) {
                lastSavedClip = ClipSignature(
                    textHash = text.hashCode(),
                    text = text,
                    timestampMs = now
                )
                if (lastInternalWrite?.matches(text) == false) {
                    lastInternalWrite = null
                }
            }
            if (settingsProvider().enableClipboardTransientLexicon) {
                transientLexicon.ingestClipboardText(text, now)
            }
            true
        }
    }

    /**
     * Builds the overlay list for [cachedClips]: pinned rows first, case-insensitive query filter,
     * `tabIndex == 1` = pinned-only tab, and 1-based paste-queue indices mapped onto [ClipPreviewItem].
     */
    fun buildFilteredClipItems(
        cachedClips: List<ClipEntity>,
        query: String,
        tabIndex: Int,
        pasteQueueOrderById: Map<Long, Int>,
        now: Long = clock.nowMs()
    ): List<ClipPreviewItem> = Companion.buildFilteredClipItems(
        cachedClips, query, tabIndex, pasteQueueOrderById, now
    )

    companion object {
        private const val TAG = "ClipboardRepository"

        /** Legacy (pre-Android-13) private extras key still used by a few apps. */
        private const val LEGACY_SENSITIVE_EXTRA = "android.content.extra.IS_SENSITIVE"

        /** Hard cap of non-pinned history rows; pinned rows never count toward it. */
        const val MAX_NON_PINNED_CLIPS = 200

        /**
         * Window within which an exact-match clip callback after [recordInternalWrite] is treated as
         * an internal loopback echo. Different text is never swallowed even within this window.
         */
        const val INTERNAL_WRITE_ECHO_WINDOW_MS = 1_500L

        /**
         * Short-term dedupe window to prevent duplicate concurrent Room writes for the exact same
         * clipboard text (e.g. when repeated system callbacks or startup sync observe the same copy).
         */
        const val DUPLICATE_SAVE_WINDOW_MS = 1_000L

        fun buildFilteredClipItems(
            cachedClips: List<ClipEntity>,
            query: String,
            tabIndex: Int,
            pasteQueueOrderById: Map<Long, Int>,
            now: Long = System.currentTimeMillis()
        ): List<ClipPreviewItem> {
            val trimmed = query.trim()
            val base = if (tabIndex == 1) cachedClips.filter { it.isPinned } else cachedClips

            val matched = if (trimmed.isEmpty()) {
                base.sortedWith(
                    compareByDescending<ClipEntity> { it.isPinned }
                        .thenByDescending { it.updatedAt }
                )
            } else {
                base.filter { it.text.contains(trimmed, ignoreCase = true) }
                    .sortedWith(
                        compareByDescending<ClipEntity> { it.isPinned }
                            .thenByDescending { it.text.startsWith(trimmed, ignoreCase = true) }
                            .thenByDescending { SymbolRepository.frecencyScore(it.useCount, it.lastUsedAt, now) }
                            .thenByDescending { it.updatedAt }
                    )
            }

            return matched.map { entity ->
                ClipPreviewItem(
                    id = entity.id,
                    text = entity.text,
                    isPinned = entity.isPinned,
                    useCount = entity.useCount,
                    queueOrder = pasteQueueOrderById[entity.id] ?: 0,
                    timestampLabel = formatRelativeTime(entity.updatedAt, now)
                )
            }
        }
    }
}
