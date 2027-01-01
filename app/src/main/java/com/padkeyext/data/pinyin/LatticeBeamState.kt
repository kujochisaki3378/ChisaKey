package com.padkeyext.data.pinyin

/**
 * Lightweight parent-pointer beam search state and span-edge containers used by
 * [PinyinLatticeDecoder]. Eliminates per-step `state.text + word` string concatenation by
 * materializing full sentences only once for the final Top-K candidates.
 */
internal class SpanWordCand(
    val end: Int,
    val word: String,
    val score: Double,
    val wordId: Int,
    val lastCharId: Int,
    val isFuzzySingleChar: Boolean = false,
    val isFuzzyEdge: Boolean = false,
    val carveCount: Int = 0
)

internal class LatticeEndBucket {
    val scores = HashMap<String, Double>(12)
    val flags = HashMap<String, Int>(6)
    fun clear() {
        scores.clear()
        flags.clear()
    }
}

internal class LatticeBeamState(
    val prev: LatticeBeamState?,
    val word: String,
    val textLen: Int,
    val textHash: Long,
    val lastWordId: Int,
    val lastCharId: Int,
    val score: Double,
    val wordCount: Int = 0,
    val collocatedTransitions: Int = 0,
    val carveCount: Int = 0,
    val hasFuzzyEdge: Boolean = false,
    val pendingUncollocatedFuzzySingle: Boolean = false
) {
    fun buildText(): String {
        if (textLen == 0) return ""
        if (prev == null || prev.textLen == 0) return word
        val chars = CharArray(textLen)
        var cursor = textLen
        var cur: LatticeBeamState? = this
        while (cur != null && cur.word.isNotEmpty()) {
            val w = cur.word
            val wLen = w.length
            cursor -= wLen
            w.toCharArray(chars, cursor, 0, wLen)
            cur = cur.prev
        }
        return String(chars)
    }

    companion object {
        val scoreDescComparator: Comparator<LatticeBeamState> = Comparator { a, b ->
            b.score.compareTo(a.score)
        }

        fun appendTextHash(prevHash: Long, word: String): Long {
            var h = prevHash
            for (i in 0 until word.length) {
                h = h * 31L + word[i].code.toLong()
            }
            return h
        }

        fun sameText(a: LatticeBeamState, b: LatticeBeamState): Boolean {
            if (a === b) return true
            if (a.textLen != b.textLen || a.textHash != b.textHash) return false
            var rem = a.textLen
            var na: LatticeBeamState? = a
            var nb: LatticeBeamState? = b
            var ia = a.word.length - 1
            var ib = b.word.length - 1
            while (rem > 0) {
                while (ia < 0) {
                    na = na!!.prev
                    ia = na!!.word.length - 1
                }
                while (ib < 0) {
                    nb = nb!!.prev
                    ib = nb!!.word.length - 1
                }
                if (na!!.word[ia] != nb!!.word[ib]) return false
                ia--
                ib--
                rem--
            }
            return true
        }

        fun extractTail3Key(state: LatticeBeamState): Long {
            val len = minOf(3, state.textLen)
            var c0 = 0L
            var c1 = 0L
            var c2 = 0L
            var needed = len
            var cur: LatticeBeamState? = state
            while (needed > 0 && cur != null) {
                val w = cur.word
                var i = w.length - 1
                while (i >= 0 && needed > 0) {
                    val ch = w[i].code.toLong()
                    when (needed) {
                        3 -> c2 = ch
                        2 -> c1 = ch
                        1 -> c0 = ch
                    }
                    needed--
                    i--
                }
                cur = cur.prev
            }
            return (len.toLong() shl 48) or (c0 shl 32) or (c1 shl 16) or c2
        }

        fun tail3StringFromKey(key: Long, state: LatticeBeamState): String {
            val len = (key ushr 48).toInt()
            if (state.word.length == len && state.textLen == len) return state.word
            if (len == 3 && state.word.length == 3) return state.word
            val chars = CharArray(len)
            if (len >= 1) chars[0] = ((key ushr 32) and 0xFFFFL).toInt().toChar()
            if (len >= 2) chars[1] = ((key ushr 16) and 0xFFFFL).toInt().toChar()
            if (len >= 3) chars[2] = (key and 0xFFFFL).toInt().toChar()
            return String(chars)
        }
    }
}
