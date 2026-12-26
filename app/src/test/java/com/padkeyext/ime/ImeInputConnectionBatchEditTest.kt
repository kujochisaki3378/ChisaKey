package com.padkeyext.ime

import android.view.inputmethod.ExtractedText
import android.view.inputmethod.InputConnection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

/**
 * Pure-JVM tests verifying `InputConnection` batch-edit pairing (`beginBatchEdit`/`endBatchEdit`)
 * and atomic compound edits (`commitText` + `setSelection` for paired brackets,
 * `deleteSurroundingText` + `commitText` for replacements) across both immediate-apply editors
 * (EditText) and deferred-flush editors (Jetpack Compose `RecordingInputConnection`).
 */
class ImeInputConnectionBatchEditTest {

    private class FakeInputConnectionHarness(
        initialText: String = "",
        initialSelStart: Int = initialText.length,
        initialSelEnd: Int = initialText.length,
        private val deferFlushUntilBatchEnd: Boolean = false,
        private val exposeExtractedText: Boolean = true,
        var throwOnCommit: Boolean = false
    ) {
        val events = mutableListOf<String>()
        var batchDepth: Int = 0
            private set
        var maxBatchDepth: Int = 0
            private set
        var flushCount: Int = 0
            private set

        private val committedBuffer = StringBuilder(initialText)
        private var selStart: Int = initialSelStart
        private var selEnd: Int = initialSelEnd
        private val queuedOps = mutableListOf<() -> Unit>()

        val text: String get() = committedBuffer.toString()
        val selectionStart: Int get() = selStart
        val selectionEnd: Int get() = selEnd

        val connection: InputConnection = Proxy.newProxyInstance(
            InputConnection::class.java.classLoader,
            arrayOf(InputConnection::class.java)
        ) { _, method, args ->
            when (method.name) {
                "beginBatchEdit" -> {
                    batchDepth++
                    if (batchDepth > maxBatchDepth) maxBatchDepth = batchDepth
                    events.add("beginBatchEdit")
                    true
                }
                "endBatchEdit" -> {
                    batchDepth--
                    events.add("endBatchEdit")
                    if (deferFlushUntilBatchEnd && batchDepth == 0 && queuedOps.isNotEmpty()) {
                        flushQueued()
                    }
                    batchDepth > 0
                }
                "commitText" -> {
                    val commit = (args?.get(0) as? CharSequence)?.toString().orEmpty()
                    events.add("commitText:$commit")
                    if (throwOnCommit) throw IllegalStateException("simulated commit failure")
                    val op = {
                        val s = minOf(selStart, selEnd).coerceIn(0, committedBuffer.length)
                        val e = maxOf(selStart, selEnd).coerceIn(0, committedBuffer.length)
                        committedBuffer.replace(s, e, commit)
                        val next = s + commit.length
                        selStart = next
                        selEnd = next
                    }
                    applyOrQueue(op)
                    true
                }
                "deleteSurroundingText" -> {
                    val before = (args?.get(0) as? Int) ?: 0
                    val after = (args?.get(1) as? Int) ?: 0
                    events.add("deleteSurroundingText:$before,$after")
                    val op = {
                        val s = minOf(selStart, selEnd).coerceIn(0, committedBuffer.length)
                        val e = maxOf(selStart, selEnd).coerceIn(0, committedBuffer.length)
                        val delStart = (s - before).coerceAtLeast(0)
                        val delEnd = (e + after).coerceAtMost(committedBuffer.length)
                        if (delEnd > e) committedBuffer.delete(e, delEnd)
                        if (s > delStart) committedBuffer.delete(delStart, s)
                        selStart = delStart
                        selEnd = delStart
                    }
                    applyOrQueue(op)
                    true
                }
                "setSelection" -> {
                    val s = (args?.get(0) as? Int) ?: 0
                    val e = (args?.get(1) as? Int) ?: 0
                    events.add("setSelection:$s,$e")
                    val op = {
                        selStart = s.coerceIn(0, committedBuffer.length)
                        selEnd = e.coerceIn(0, committedBuffer.length)
                    }
                    applyOrQueue(op)
                    true
                }
                "getExtractedText" -> {
                    if (!exposeExtractedText) {
                        null
                    } else {
                        ExtractedText().apply {
                            text = committedBuffer.toString()
                            selectionStart = selStart
                            selectionEnd = selEnd
                        }
                    }
                }
                else -> defaultReturn(method.returnType)
            }
        } as InputConnection

        private fun applyOrQueue(op: () -> Unit) {
            if (deferFlushUntilBatchEnd && batchDepth > 0) {
                queuedOps.add(op)
            } else {
                op()
                flushCount++
            }
        }

        private fun flushQueued() {
            val copy = queuedOps.toList()
            queuedOps.clear()
            copy.forEach { it() }
            flushCount++
        }

        private fun defaultReturn(type: Class<*>): Any? = when (type) {
            Boolean::class.javaPrimitiveType -> false
            Int::class.javaPrimitiveType -> 0
            Long::class.javaPrimitiveType -> 0L
            else -> null
        }
    }

    @Test
    fun withBatchEditAlwaysBalancesBeginAndEndEvenWhenBlockThrows() {
        val harness = FakeInputConnectionHarness(initialText = "abc", deferFlushUntilBatchEnd = true)

        val result = harness.connection.withBatchEdit {
            harness.connection.commitText("d", 1)
            42
        }
        assertEquals(42, result)
        assertEquals(0, harness.batchDepth)
        assertEquals("abcd", harness.text)
        assertEquals(listOf("beginBatchEdit", "commitText:d", "endBatchEdit"), harness.events)

        harness.events.clear()
        harness.throwOnCommit = true
        var caught = false
        try {
            harness.connection.withBatchEdit {
                harness.connection.commitText("x", 1)
            }
        } catch (_: IllegalStateException) {
            caught = true
        }
        assertTrue("Expected exception to propagate", caught)
        assertEquals("endBatchEdit must still execute in finally", 0, harness.batchDepth)
        assertEquals(listOf("beginBatchEdit", "commitText:x", "endBatchEdit"), harness.events)
    }

    @Test
    fun pairedBracketsCommitAndCenterCursorInSingleBatchOnEditTextAndCompose() {
        // 1. Immediate-apply EditText model
        val editText = FakeInputConnectionHarness(initialText = "ab", deferFlushUntilBatchEnd = false)
        assertTrue(editText.connection.commitPairAndMoveCursorInBatch("()", cursorBackOffset = 1))
        assertEquals("ab()", editText.text)
        assertEquals(3, editText.selectionStart)
        assertEquals(3, editText.selectionEnd)
        assertEquals(0, editText.batchDepth)
        assertEquals(
            listOf("beginBatchEdit", "commitText:()", "setSelection:3,3", "endBatchEdit"),
            editText.events
        )

        // 2. Deferred-flush Jetpack Compose RecordingInputConnection model (with prefix)
        val compose = FakeInputConnectionHarness(initialText = "ab", deferFlushUntilBatchEnd = true)
        assertTrue(compose.connection.commitPairAndMoveCursorInBatch("()", cursorBackOffset = 1))
        assertEquals("ab()", compose.text)
        assertEquals(3, compose.selectionStart)
        assertEquals(3, compose.selectionEnd)
        assertEquals(0, compose.batchDepth)
        assertEquals("Compose must flush commitText + setSelection atomically once", 1, compose.flushCount)
        assertEquals(
            listOf("beginBatchEdit", "commitText:()", "setSelection:3,3", "endBatchEdit"),
            compose.events
        )

        // 3. Deferred-flush Compose model starting from empty field
        val composeEmpty = FakeInputConnectionHarness(initialText = "", deferFlushUntilBatchEnd = true)
        assertTrue(composeEmpty.connection.commitPairAndMoveCursorInBatch("（）", cursorBackOffset = 1))
        assertEquals("（）", composeEmpty.text)
        assertEquals(1, composeEmpty.selectionStart)
        assertEquals(1, composeEmpty.selectionEnd)
        assertEquals(1, composeEmpty.flushCount)

        // 4. Deferred-flush Compose model replacing an active selection
        val composeSelection = FakeInputConnectionHarness(
            initialText = "hello",
            initialSelStart = 1,
            initialSelEnd = 4,
            deferFlushUntilBatchEnd = true
        )
        assertTrue(composeSelection.connection.commitPairAndMoveCursorInBatch("[]", cursorBackOffset = 1))
        assertEquals("h[]o", composeSelection.text)
        assertEquals(2, composeSelection.selectionStart)
        assertEquals(2, composeSelection.selectionEnd)
    }

    @Test
    fun pairedBracketsReplacingInlineComposingComputesExactCursorTarget() {
        val target = computePairCommitCursorTarget(
            beforeText = "前kh",
            beforeSelectionStart = 3,
            beforeSelectionEnd = 3,
            afterText = "前kh",
            afterSelectionEnd = 3,
            pairText = "（）",
            cursorBackOffset = 1,
            replacedInlineComposing = "kh"
        )
        assertEquals(2, target)
    }

    @Test
    fun pairedBracketsReturnsFalseForDpadFallbackWhenHostHidesExtractedText() {
        val noExtract = FakeInputConnectionHarness(
            initialText = "ab",
            deferFlushUntilBatchEnd = true,
            exposeExtractedText = false
        )
        assertFalse(noExtract.connection.commitPairAndMoveCursorInBatch("()", cursorBackOffset = 1))
        assertEquals("ab()", noExtract.text)
        assertEquals(0, noExtract.batchDepth)
        assertEquals(listOf("beginBatchEdit", "commitText:()", "endBatchEdit"), noExtract.events)
    }

    @Test
    fun deleteAndCommitInBatchExecutesAtomicallyAndBalancesOnFailure() {
        val compose = FakeInputConnectionHarness(initialText = "teh ", deferFlushUntilBatchEnd = true)
        compose.connection.deleteAndCommitInBatch(4, 0) {
            compose.connection.commitText("the", 1)
        }
        assertEquals("the", compose.text)
        assertEquals(3, compose.selectionEnd)
        assertEquals(0, compose.batchDepth)
        assertEquals(1, compose.flushCount)
        assertEquals(
            listOf("beginBatchEdit", "deleteSurroundingText:4,0", "commitText:the", "endBatchEdit"),
            compose.events
        )

        // Exception mid-batch still closes batch cleanly
        compose.events.clear()
        compose.throwOnCommit = true
        var threw = false
        try {
            compose.connection.deleteAndCommitInBatch(1, 0) {
                compose.connection.commitText("!", 1)
            }
        } catch (_: IllegalStateException) {
            threw = true
        }
        assertTrue(threw)
        assertEquals(0, compose.batchDepth)
        assertEquals("endBatchEdit", compose.events.last())
    }
}
