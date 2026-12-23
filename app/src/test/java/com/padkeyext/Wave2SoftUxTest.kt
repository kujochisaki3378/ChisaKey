package com.padkeyext

import com.padkeyext.data.input.SmartInputHelper
import com.padkeyext.data.pinyin.PinyinBigramIndex
import com.padkeyext.data.prefs.SoftLetterLongPressMode
import com.padkeyext.ime.isRightEdgeLetterKey
import com.padkeyext.ime.resolveLongPressPickerSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

/**
 * Unit tests for v1.8.1 Wave 2 soft keyboard UX improvements (B1-B5).
 */
class Wave2SoftUxTest {

    companion object {
        @JvmStatic
        @BeforeClass
        fun loadBigramAsset() {
            val file = listOf(
                File("src/main/assets/pinyin_bigram.bin"),
                File("app/src/main/assets/pinyin_bigram.bin")
            ).firstOrNull { it.exists() }
                ?: error("Cannot locate pinyin_bigram.bin")
            PinyinBigramIndex.loadFromFileForTest(file)
        }
    }

    @Test
    fun b1_swipeDeleteMatchesRecentCommittedPhrasesThenFallsBackToBmm() {
        // Recent commit stack matches exact committed phrase lengths in LIFO order
        val commits = listOf("ChisaKey", "优于", "万象", "你好")
        val text = "ChisaKey优于万象你好"
        assertEquals(
            "Step 1 must select just-committed '你好' (2 chars)",
            2,
            SmartInputHelper.computeSwipeDeleteLength(text, steps = 1, recentCommits = commits, dictLookup = PinyinBigramIndex::containsWord)
        )
        assertEquals(
            "Step 2 must select '万象你好' (4 chars)",
            4,
            SmartInputHelper.computeSwipeDeleteLength(text, steps = 2, recentCommits = commits, dictLookup = PinyinBigramIndex::containsWord)
        )
        assertEquals(
            "Step 3 must select '优于万象你好' (6 chars)",
            6,
            SmartInputHelper.computeSwipeDeleteLength(text, steps = 3, recentCommits = commits, dictLookup = PinyinBigramIndex::containsWord)
        )

        // Single 4-char committed phrase should be highlighted in 1 clean step (never chopped 2+2)
        assertEquals(
            4,
            SmartInputHelper.computeSwipeDeleteLength(
                "今天输入法优于万象",
                steps = 1,
                recentCommits = listOf("优于万象"),
                dictLookup = PinyinBigramIndex::containsWord
            )
        )

        // Older text not in recentCommits uses dictionary BMM (e.g. '输入法' = 3 chars)
        assertTrue("Bigram vocab should contain 输入法", PinyinBigramIndex.containsWord("输入法"))
        assertEquals(
            "Dictionary BMM should select 3-char word '输入法' in 1 step",
            3,
            SmartInputHelper.computeSwipeDeleteLength(
                "我喜欢输入法",
                steps = 1,
                recentCommits = emptyList(),
                dictLookup = PinyinBigramIndex::containsWord
            )
        )
    }

    @Test
    fun b4_longPressPickerDefaultsToSymbolAndTogglesToUppercaseOnDrag() {
        assertEquals(SoftLetterLongPressMode.POPUP_PICKER, SoftLetterLongPressMode.fromCode(3))

        // Standard left/center keys: default release without drag = false (sub-symbol)
        assertFalse(resolveLongPressPickerSelection(downX = 100f, currentX = 105f, thresholdPx = 40f, nearRightEdge = false))
        assertFalse(resolveLongPressPickerSelection(downX = 100f, currentX = 80f, thresholdPx = 40f, nearRightEdge = false))
        // Drag right >= threshold -> true (uppercase letter)
        assertTrue(resolveLongPressPickerSelection(downX = 100f, currentX = 145f, thresholdPx = 40f, nearRightEdge = false))

        // Right-edge keys (p/l/m/o): flip direction so dragging left selects uppercase
        assertTrue(isRightEdgeLetterKey('p'))
        assertTrue(isRightEdgeLetterKey('l'))
        assertFalse(isRightEdgeLetterKey('a'))
        assertFalse(resolveLongPressPickerSelection(downX = 300f, currentX = 300f, thresholdPx = 40f, nearRightEdge = true))
        assertTrue(resolveLongPressPickerSelection(downX = 300f, currentX = 250f, thresholdPx = 40f, nearRightEdge = true))
    }
}
