package com.padkeyext.data.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SmartInputHelperTest {

    @Test
    fun smartDigitPunctuationHandlesTimeAndDecimals() {
        assertEquals(".", SmartInputHelper.resolveSmartDigitPunctuation("3", "。", enabled = true))
        assertEquals(":", SmartInputHelper.resolveSmartDigitPunctuation("17", "：", enabled = true))
        assertEquals("。", SmartInputHelper.resolveSmartDigitPunctuation("你好", "。", enabled = true))
        assertEquals("。", SmartInputHelper.resolveSmartDigitPunctuation("3", "。", enabled = false))
    }

    @Test
    fun autoSpaceBetweenCjkAndLatinWorksBothDirections() {
        assertEquals(" PadKey", SmartInputHelper.applyAutoSpaceBetweenCjkAndLatin("使用", "PadKey", enabled = true))
        assertEquals(" 输入法", SmartInputHelper.applyAutoSpaceBetweenCjkAndLatin("PadKey", "输入法", enabled = true))
        assertEquals("输入法", SmartInputHelper.applyAutoSpaceBetweenCjkAndLatin("你好", "输入法", enabled = true))
        assertEquals("world", SmartInputHelper.applyAutoSpaceBetweenCjkAndLatin("hello", "world", enabled = true))
        assertEquals("PadKey", SmartInputHelper.applyAutoSpaceBetweenCjkAndLatin("使用", "PadKey", enabled = false))
    }

    @Test
    fun autoPairBracketsReturnsMatchedPairWithInnerOffset() {
        val cn = SmartInputHelper.resolveAutoPair("（", enabled = true)
        assertEquals(SmartInputHelper.PairCommit("（）", 1), cn)

        val jp = SmartInputHelper.resolveAutoPair("「", enabled = true)
        assertEquals(SmartInputHelper.PairCommit("「」", 1), jp)

        assertNull(SmartInputHelper.resolveAutoPair("（", enabled = false))
        assertNull(SmartInputHelper.resolveAutoPair("！", enabled = true))
    }

    @Test
    fun logicalVerticalCursorMovesAcrossLinesAndClampsColumn() {
        val text = "abcdef\n12\nhello world"
        // Line 0: 0..6 ("abcdef"), Line 1: 7..9 ("12"), Line 2: 10..21 ("hello world")
        assertEquals(9, SmartInputHelper.computeLogicalVerticalCursor(text, 4, +1)) // col 4 -> clamped to end of "12" (9)
        assertEquals(12, SmartInputHelper.computeLogicalVerticalCursor(text, 9, +1)) // col 2 -> line 2 col 2 (12)
        assertEquals(2, SmartInputHelper.computeLogicalVerticalCursor(text, 9, -1)) // col 2 -> line 0 col 2 (2)
        assertNull(SmartInputHelper.computeLogicalVerticalCursor(text, 3, -1)) // already first line -> null
        assertNull(SmartInputHelper.computeLogicalVerticalCursor(text, 15, +1)) // already last line -> null
        assertNull(SmartInputHelper.computeLogicalVerticalCursor("single line", 5, -1))
    }

    @Test
    fun swipeDeleteLengthSelectsWordsAndCjkChunks() {
        assertEquals(5, SmartInputHelper.computeSwipeDeleteLength("hello world", 1))
        assertEquals(11, SmartInputHelper.computeSwipeDeleteLength("hello world", 2))
        assertEquals(2, SmartInputHelper.computeSwipeDeleteLength("今天天气很好", 1))
        assertEquals(4, SmartInputHelper.computeSwipeDeleteLength("今天天气很好", 2))
        assertEquals(6, SmartInputHelper.computeSwipeDeleteLength("今天天气很好", 3))
    }

    @Test
    fun lineStartAndEndBoundariesWork() {
        val text = "first\nsecond\nthird"
        assertEquals(6, SmartInputHelper.findLineStart(text, 9))
        assertEquals(12, SmartInputHelper.findLineEnd(text, 9))
        assertEquals(0, SmartInputHelper.findLineStart(text, 2))
        assertEquals(18, SmartInputHelper.findLineEnd(text, 15))
    }
}
