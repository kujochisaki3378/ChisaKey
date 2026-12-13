package com.padkeyext.data.db

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.util.Log
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.symbol.SymbolRepository
import com.padkeyext.model.ClipPreviewItem
import com.padkeyext.model.formatRelativeTime

/**
 * Single source of truth for clipboard capture, persistence and overlay filtering.
 *
 * Before this object existed the IME ([com.padkeyext.ime.ImeClipboardController]) and the
 * accessibility overlay ([com.padkeyext.service.KeyInterceptAccessibilityService]) each carried
 * their own copy of `isSensitiveClip` / `extractSafeClipboardText` / `saveClipboardText` /
 * `buildFilteredClipItems`. The two copies were behaviorally identical; this repository is the
 * union of them, so both callers keep the exact same ordering/filtering/trim semantics.
 */
object ClipboardRepository {

    private const val TAG = "ClipboardRepository"

    /** Legacy (pre-Android-13) private extras key still used by a few apps. */
    private const val LEGACY_SENSITIVE_EXTRA = "android.content.extra.IS_SENSITIVE"

    /** Hard cap of non-pinned history rows; pinned rows never count toward it. */
    const val MAX_NON_PINNED_CLIPS = 200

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
        settings: PadKeySettings = AppPrefs.settings.value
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
     */
    suspend fun saveClipboardText(
        clipDao: ClipDao,
        text: String,
        now: Long = System.currentTimeMillis()
    ) {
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
