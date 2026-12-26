package com.padkeyext.ime

import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection

/**
 * Shared atomic [InputConnection] batch-edit primitives for soft and hardware IME controllers.
 * Wrapping compound edits (`commitText` + `setSelection`, `deleteSurroundingText` + `commitText`)
 * in `beginBatchEdit`/`endBatchEdit` prevents Jetpack Compose editors from observing intermediate
 * selection states that can stop cursor blinking or drop focus.
 */
internal inline fun <T> InputConnection.withBatchEdit(block: () -> T): T {
    beginBatchEdit()
    return try {
        block()
    } finally {
        endBatchEdit()
    }
}

internal inline fun <T> InputConnection.deleteAndCommitInBatch(
    beforeLength: Int,
    afterLength: Int = 0,
    commitAction: () -> T
): T = withBatchEdit {
    deleteSurroundingText(beforeLength, afterLength)
    commitAction()
}

/**
 * Computes the post-commit cursor index for paired-bracket insertion (`commitText` + `setSelection`)
 * inside a `beginBatchEdit`/`endBatchEdit` block, handling both:
 * - Immediate-apply editors (e.g. Android `EditText`) where [afterText]/[afterSelectionEnd]
 *   already reflect [pairText].
 * - Deferred-flush editors (e.g. Jetpack Compose `RecordingInputConnection`) where `getExtractedText`
 *   still snapshots the pre-batch state until `endBatchEdit()` flushes queued commands.
 */
internal fun computePairCommitCursorTarget(
    beforeText: CharSequence?,
    beforeSelectionStart: Int,
    beforeSelectionEnd: Int,
    afterText: CharSequence?,
    afterSelectionEnd: Int,
    pairText: String,
    cursorBackOffset: Int,
    replacedInlineComposing: String = ""
): Int? {
    if (cursorBackOffset <= 0) return null
    val hasAfter = afterSelectionEnd >= 0
    val hasBefore = beforeSelectionStart >= 0 && beforeSelectionEnd >= 0
    val afterChanged = hasAfter && (
        !hasBefore ||
            afterSelectionEnd != beforeSelectionEnd ||
            afterText?.length != beforeText?.length ||
            (beforeText != null && afterText != null && beforeText.toString() != afterText.toString())
        )
    if (afterChanged) {
        return if (afterSelectionEnd >= cursorBackOffset) {
            afterSelectionEnd - cursorBackOffset
        } else {
            null
        }
    }
    if (!hasBefore) return null
    val minSel = minOf(beforeSelectionStart, beforeSelectionEnd)
    val maxSel = maxOf(beforeSelectionStart, beforeSelectionEnd)
    val baseStart = if (
        replacedInlineComposing.isNotEmpty() &&
        minSel == maxSel &&
        beforeText != null &&
        minSel >= replacedInlineComposing.length &&
        beforeText.subSequence(minSel - replacedInlineComposing.length, minSel).toString() == replacedInlineComposing
    ) {
        minSel - replacedInlineComposing.length
    } else {
        minSel
    }
    val postCommitEnd = baseStart + pairText.length
    return if (postCommitEnd >= cursorBackOffset) {
        postCommitEnd - cursorBackOffset
    } else {
        null
    }
}

/**
 * Atomically commits [pairText] and repositions the cursor back by [cursorBackOffset] inside a
 * single `beginBatchEdit`/`endBatchEdit` block.
 *
 * @return `true` if cursor repositioning succeeded via `setSelection` (or was not needed),
 *         `false` if the host did not expose selection metadata so the caller should fall back to DPAD_LEFT.
 */
internal fun InputConnection.commitPairAndMoveCursorInBatch(
    pairText: String,
    cursorBackOffset: Int,
    replacedInlineComposing: String = ""
): Boolean {
    val before: ExtractedText? = if (cursorBackOffset > 0) {
        try {
            getExtractedText(ExtractedTextRequest(), 0)
        } catch (_: Exception) {
            null
        }
    } else {
        null
    }
    return withBatchEdit {
        commitText(pairText, 1)
        if (cursorBackOffset <= 0) {
            true
        } else {
            val after: ExtractedText? = try {
                getExtractedText(ExtractedTextRequest(), 0)
            } catch (_: Exception) {
                null
            }
            val target = computePairCommitCursorTarget(
                beforeText = before?.text,
                beforeSelectionStart = before?.selectionStart ?: -1,
                beforeSelectionEnd = before?.selectionEnd ?: -1,
                afterText = after?.text,
                afterSelectionEnd = after?.selectionEnd ?: -1,
                pairText = pairText,
                cursorBackOffset = cursorBackOffset,
                replacedInlineComposing = replacedInlineComposing
            )
            if (target != null) {
                setSelection(target, target)
                true
            } else {
                false
            }
        }
    }
}
