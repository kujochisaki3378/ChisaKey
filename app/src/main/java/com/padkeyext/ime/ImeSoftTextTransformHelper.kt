package com.padkeyext.ime

import android.content.Context
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.widget.Toast
import com.padkeyext.data.pinyin.ChineseScriptConverter

internal data class SelectionTransformOutcome(
    val applied: Boolean,
    val statusMessage: String,
    val reselected: Boolean = false
)

/**
 * Pure-Kotlin text transforms (简⇄繁 / Aa case cycling) plus the InputConnection application
 * helpers used by the built-in edit panel.
 *
 * The controller ([ImeSoftGestureEditController]) only delegates here so it stays under its
 * architectural line ceiling; the pure functions ([toggleChineseScript], [cycleLatinCase]) are
 * covered by JVM unit tests without any Android input connection.
 */
internal object ImeSoftTextTransformHelper {

    /**
     * Toggles between Simplified and Traditional Chinese using injected converters (pure, testable).
     *
     * Strategy: if converting to Simplified changes the text (i.e. it contains Traditional
     * characters, including mixed text) unify to Simplified this tap; otherwise convert to
     * Traditional. No-op text is returned untouched.
     */
    fun toggleChineseScript(
        selected: String,
        isTraditionalChar: (Char) -> Boolean,
        toSimplified: (String) -> String,
        toTraditional: (String) -> String
    ): String {
        if (selected.isEmpty()) return selected
        val simplified = toSimplified(selected)
        if (simplified != selected) return simplified
        if (selected.any(isTraditionalChar)) return selected
        val traditional = toTraditional(selected)
        return if (traditional != selected) traditional else selected
    }

    /** [toggleChineseScript] wired to the offline OpenCC-backed [ChineseScriptConverter]. */
    fun toggleChineseScriptWithConverter(
        selected: String,
        context: Context? = null,
        converter: ChineseScriptConverter = com.padkeyext.AppContainer.current.chineseScriptConverter
    ): String {
        if (selected.isEmpty()) return selected
        if (context != null && !converter.isLoaded) {
            runCatching { converter.ensureLoaded(context) }
        }
        return toggleChineseScript(
            selected = selected,
            isTraditionalChar = { ch -> converter.toSimplifiedChar(ch) != ch },
            toSimplified = { converter.toSimplifiedForContext(it) },
            toTraditional = { converter.convertPhrase(it) }
        )
    }

    private fun isLatinLetter(ch: Char): Boolean =
        ch in 'A'..'Z' || ch in 'a'..'z' || (ch in '\u00C0'..'\u024F' && ch.isLetter())

    private fun toLatinLower(text: String): String = buildString(text.length) {
        for (ch in text) append(if (isLatinLetter(ch) && ch.isUpperCase()) ch.lowercaseChar() else ch)
    }

    private fun toLatinUpper(text: String): String = buildString(text.length) {
        for (ch in text) append(if (isLatinLetter(ch) && ch.isLowerCase()) ch.uppercaseChar() else ch)
    }

    /**
     * Upper-cases the first Latin letter of every word and lower-cases the rest. A new word starts
     * at the beginning or after any non-Latin character (space, `_`, `-`, punctuation, CJK, digits).
     */
    private fun toLatinTitleCase(text: String): String = buildString(text.length) {
        var previousWasLatin = false
        for (ch in text) {
            val latin = isLatinLetter(ch)
            if (latin) {
                val upper = if (!previousWasLatin) {
                    ch.uppercaseChar()
                } else {
                    ch.lowercaseChar()
                }
                append(upper)
            } else {
                append(ch)
            }
            previousWasLatin = latin
        }
    }

    /**
     * Cycles Latin letter casing: lower -> Title Case -> UPPER -> lower. Texts without any Latin
     * letters (pure Chinese / digits / symbols / empty) are returned unchanged. Single-letter words
     * collapse Title Case into UPPER so the cycle never stalls (`a -> A -> a`).
     */
    fun cycleLatinCase(selected: String): String {
        if (selected.isEmpty()) return selected
        var hasLower = false
        var hasUpper = false
        for (ch in selected) {
            if (isLatinLetter(ch) && ch.isLowerCase()) hasLower = true
            else if (isLatinLetter(ch) && ch.isUpperCase()) hasUpper = true
        }
        if (!hasLower && !hasUpper) return selected
        val lower = toLatinLower(selected)
        val upper = toLatinUpper(selected)
        val title = toLatinTitleCase(selected)
        return when {
            !hasUpper -> if (title != upper) title else upper
            !hasLower -> lower
            else -> upper
        }
    }

    /**
     * Replaces the current selection via [transform] and re-selects the transformed text so the
     * button can be tapped repeatedly. Never touches unselected text and never throws on hosts
     * that reject selection updates.
     */
    fun applySelectionTransform(
        ic: InputConnection,
        transform: (String) -> String,
        noSelectionMessage: String = "请先选中文本",
        unchangedMessage: String = "无需转换",
        successMessage: String = "已转换",
        onRememberUndo: ((String) -> Unit)? = null
    ): SelectionTransformOutcome {
        val selected = runCatching { ic.getSelectedText(0)?.toString() }.getOrNull().orEmpty()
        if (selected.isEmpty()) return SelectionTransformOutcome(false, noSelectionMessage)

        val transformed = transform(selected)
        if (transformed == selected) return SelectionTransformOutcome(false, unchangedMessage)

        val before = runCatching { ic.getExtractedText(ExtractedTextRequest(), 0) }.getOrNull()
        val selectionStartBefore = before?.let { extracted ->
            val start = minOf(extracted.selectionStart, extracted.selectionEnd)
            if (start >= 0) start else null
        }

        var reselected = false
        ic.beginBatchEdit()
        try {
            ic.commitText(transformed, 1)
            val newStart = selectionStartBefore ?: runCatching {
                ic.getExtractedText(ExtractedTextRequest(), 0)
            }.getOrNull()?.let { extracted ->
                val end = extracted.selectionEnd
                if (end >= transformed.length) end - transformed.length else null
            }
            if (newStart != null) {
                reselected = runCatching {
                    ic.setSelection(newStart, newStart + transformed.length)
                }.getOrDefault(false)
            }
        } finally {
            ic.endBatchEdit()
        }
        // Only record soft-delete undo when the replaced span remains selected, so Undo replaces it
        // cleanly instead of appending original text next to the transformed span.
        if (reselected) {
            onRememberUndo?.invoke(selected)
        }
        return SelectionTransformOutcome(true, successMessage, reselected)
    }

    /**
     * Single entry used by the edit controller for [SoftEditAction.TOGGLE_SCRIPT] and
     * [SoftEditAction.CYCLE_CASE]. Works on the host field selection when [inlineDraft] is null,
     * or on the inline lexicon draft's active field otherwise. Shows a short Toast when possible.
     */
    fun handleTransformEditAction(
        action: SoftEditAction,
        ic: InputConnection?,
        context: Context?,
        inlineDraft: InlineLexiconDraft? = null,
        onInlineDraftUpdate: ((InlineLexiconDraft) -> Unit)? = null,
        onRememberUndo: ((String) -> Unit)? = null
    ): SelectionTransformOutcome {
        val converter = com.padkeyext.AppContainer.current.chineseScriptConverter
        if (action == SoftEditAction.TOGGLE_SCRIPT && context != null && !converter.isLoaded) {
            runCatching { converter.ensureLoaded(context) }
        }
        val transform = transformForAction(action, context)
            ?: return SelectionTransformOutcome(false, "")
        if (inlineDraft != null) {
            val current = inlineDraft.activeText()
            if (current.isEmpty()) {
                notify(context, "当前格为空")
                return SelectionTransformOutcome(false, "当前格为空")
            }
            val transformed = transform(current)
            if (transformed == current) {
                notify(context, "无需转换")
                return SelectionTransformOutcome(false, "无需转换")
            }
            onInlineDraftUpdate?.invoke(inlineDraft.withActiveText(transformed, transformed.length))
            notify(context, "已转换")
            return SelectionTransformOutcome(true, "已转换")
        }
        val outcome = if (ic == null) {
            SelectionTransformOutcome(false, "无法编辑当前输入框")
        } else {
            applySelectionTransform(ic, transform, onRememberUndo = onRememberUndo)
        }
        notify(context, outcome.statusMessage)
        return outcome
    }

    private fun transformForAction(action: SoftEditAction, context: Context?): ((String) -> String)? =
        when (action) {
            SoftEditAction.TOGGLE_SCRIPT -> { selected -> toggleChineseScriptWithConverter(selected, context) }
            SoftEditAction.CYCLE_CASE -> { selected -> cycleLatinCase(selected) }
            else -> null
        }

    private fun notify(context: Context?, message: String) {
        if (context == null || message.isEmpty()) return
        runCatching { Toast.makeText(context, message, Toast.LENGTH_SHORT).show() }
    }
}
