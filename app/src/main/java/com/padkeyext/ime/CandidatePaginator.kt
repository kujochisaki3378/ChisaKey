package com.padkeyext.ime

import com.padkeyext.data.pinyin.ImeCandidate

/**
 * Dynamically groups candidates into pages of up to 8 items while ensuring estimated chip widths
 * stay within the bar's horizontal width budget so no candidate or control is ever clipped.
 */
object CandidatePaginator {

    const val MAX_ITEMS_PER_PAGE = 8
    const val DEFAULT_MAX_ROW_WIDTH_DP = 540f

    fun estimateChipWidthDp(candidate: ImeCandidate): Float {
        var textWidthDp = 0f
        for (ch in candidate.text) {
            textWidthDp += if (ch.code > 0x7F) 13.5f else 8f
        }
        val annWidthDp = if (candidate.annotation.isNotEmpty()) {
            4f + candidate.annotation.length * 6.5f
        } else {
            0f
        }
        return 25f + textWidthDp + annWidthDp
    }

    fun buildPages(
        candidates: List<ImeCandidate>,
        maxItemsPerPage: Int = MAX_ITEMS_PER_PAGE,
        maxRowWidthDp: Float = DEFAULT_MAX_ROW_WIDTH_DP
    ): List<IntRange> {
        if (candidates.isEmpty()) return emptyList()
        val pages = ArrayList<IntRange>()
        var idx = 0
        while (idx < candidates.size) {
            val pageStart = idx
            var usedWidth = 0f
            var count = 0
            while (idx < candidates.size && count < maxItemsPerPage) {
                val chipW = estimateChipWidthDp(candidates[idx])
                val extraGap = if (count > 0) 4f else 0f
                if (count > 0 && usedWidth + extraGap + chipW > maxRowWidthDp) {
                    break
                }
                usedWidth += extraGap + chipW
                count++
                idx++
            }
            pages.add(pageStart until idx)
        }
        return pages
    }

    fun pageIndexForItem(pages: List<IntRange>, itemIndex: Int): Int {
        if (pages.isEmpty()) return 0
        for (pIdx in pages.indices) {
            if (itemIndex in pages[pIdx]) return pIdx
        }
        return pages.lastIndex
    }
}
