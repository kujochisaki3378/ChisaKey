package com.padkeyext.ime

import com.padkeyext.data.pinyin.ImeCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidatePaginatorTest {

    @Test
    fun singleCharsPackUpTo8PerPage() {
        val list = List(14) { i -> ImeCandidate(text = "字", consumedLength = 1) }
        val pages = CandidatePaginator.buildPages(list)
        assertEquals(2, pages.size)
        assertEquals(0..7, pages[0])
        assertEquals(8..13, pages[1])
    }

    @Test
    fun longPhrasesShrinkItemsPerPageWithinWidthBudget() {
        val list = List(12) { ImeCandidate(text = "真的假的啊", consumedLength = 12) }
        val pages = CandidatePaginator.buildPages(list)
        assertTrue("Expected at least 3 pages for 12 5-char phrases, got ${pages.size}", pages.size >= 3)
        for (range in pages) {
            val count = range.last - range.first + 1
            assertTrue("Expected < 8 long phrases on page $range", count < 8)
            val totalW = range.sumOf { idx -> CandidatePaginator.estimateChipWidthDp(list[idx]).toDouble() }.toFloat() +
                (count - 1) * 5f
            if (count > 1) {
                assertTrue("Expected page width $totalW <= 540dp", totalW <= 540f)
            }
        }
    }

    @Test
    fun pageIndexForItemMapsVariablePages() {
        val list = listOf(
            ImeCandidate(text = "一二三四五六", consumedLength = 6),
            ImeCandidate(text = "一二三四五六", consumedLength = 6),
            ImeCandidate(text = "一二三四五六", consumedLength = 6),
            ImeCandidate(text = "一二三四五六", consumedLength = 6),
            ImeCandidate(text = "你", consumedLength = 2),
            ImeCandidate(text = "好", consumedLength = 2)
        )
        val pages = CandidatePaginator.buildPages(list)
        assertEquals(0, CandidatePaginator.pageIndexForItem(pages, 0))
        assertEquals(pages.lastIndex, CandidatePaginator.pageIndexForItem(pages, list.lastIndex))
    }
}
