package com.padkeyext.data.japanese

import com.padkeyext.data.pinyin.ComposingDisplayInfo
import com.padkeyext.data.pinyin.ImeCandidate

data class JapaneseQueryResult(
    val candidates: List<ImeCandidate>,
    val displayInfo: ComposingDisplayInfo,
    val commitKana: String,
    val cloudQuery: String
)

/**
 * Pure-Kotlin Japanese Kana + Kanji conversion engine with Mozc 280K lexicon,
 * POS-connection-aware Beam Viterbi multi-clause decoding, clause-prefix partial commits,
 * and Hiragana/Katakana fallbacks.
 */
class JapaneseEngine(
    private val dictIndex: JapaneseDictIndex = com.padkeyext.AppContainer.current.japaneseDictIndex
) {

    private class PathState(
        val cost: Int,
        val rid: Short,
        val prev: PathState?,
        val surface: String
    )

    fun queryAll(rawRomaji: String): JapaneseQueryResult {
        if (rawRomaji.isEmpty()) {
            return JapaneseQueryResult(
                candidates = emptyList(),
                displayInfo = ComposingDisplayInfo(""),
                commitKana = "",
                cloudQuery = ""
            )
        }

        val liveConv = RomajiConverter.convert(rawRomaji)
        val displayText = liveConv.display
        val commitKana = RomajiConverter.toCommitHiragana(rawRomaji)
        val fullLen = rawRomaji.length

        val out = ArrayList<ImeCandidate>(48)
        val seen = HashSet<String>(64)

        fun addCandidate(text: String, consumedLength: Int = fullLen) {
            if (text.isNotEmpty() && seen.add(text) && out.size < 48) {
                out.add(ImeCandidate(text = text, consumedLength = consumedLength.coerceIn(1, fullLen)))
            }
        }

        val exactMatches = dictIndex.lookupExact(commitKana)
        val viterbiPaths = decodeSentenceViterbi(commitKana, topK = 4)

        val topExactTotalCost = exactMatches.firstOrNull()?.let { e ->
            dictIndex.connectionCost(0, e.lid.toInt()) +
                e.cost +
                dictIndex.connectionCost(e.rid.toInt(), 0)
        } ?: Int.MAX_VALUE
        val topViterbi = viterbiPaths.firstOrNull()

        // 1. Place highest-scoring interpretation first (multi-clause Viterbi vs single-word exact)
        if (topViterbi != null && (exactMatches.isEmpty() || topViterbi.second < topExactTotalCost)) {
            addCandidate(topViterbi.first, fullLen)
        }

        // 2. Exact reading matches (lowest Mozc cost first)
        for (entry in exactMatches.take(16)) {
            addCandidate(entry.surface, fullLen)
        }

        // 3. Remaining Beam Viterbi alternatives
        for ((surface, _) in viterbiPaths) {
            addCandidate(surface, fullLen)
        }

        // 4. Always include Hiragana & Katakana so kana conversion is 1 keystroke away
        addCandidate(commitKana, fullLen)
        val katakana = RomajiConverter.hiraganaToKatakana(commitKana)
        if (katakana != commitKana) {
            addCandidate(katakana, fullLen)
        }

        // 5. Clause-prefix kanji candidates for multi-clause input (allows partial commit)
        if (commitKana.length >= 4 && out.size < 20) {
            for (kanaPrefixLen in (commitKana.length - 1) downTo 2) {
                val prefixKana = commitKana.substring(0, kanaPrefixLen)
                val prefixEntries = dictIndex.lookupExact(prefixKana)
                val topPrefix = prefixEntries.firstOrNull()
                if (topPrefix != null && topPrefix.surface != prefixKana && topPrefix.cost <= 7800) {
                    val rawConsumed = RomajiConverter.rawLengthForKanaPrefix(rawRomaji, kanaPrefixLen)
                    if (rawConsumed in 1 until fullLen) {
                        addCandidate(topPrefix.surface, rawConsumed)
                    }
                    break
                }
            }
        }

        // 6. Single-kanji reading table (fills full homophone pages like ち -> 智, 乳, 持, 恥, 致, 遅, 質...)
        for (kanji in dictIndex.lookupSingleKanji(commitKana)) {
            if (out.size >= 48) break
            addCandidate(kanji, fullLen)
        }

        // 7. Prefix completions when exact/single-kanji matches are sparse
        if (exactMatches.size < 2 && commitKana.length >= 2 && out.size < 48) {
            for (entry in dictIndex.lookupPrefix(commitKana, limit = 8)) {
                if (out.size >= 48) break
                addCandidate(entry.surface, fullLen)
            }
        }

        val cleanCloud = rawRomaji.lowercase().trim()
        val cloudQuery = if (cleanCloud.length >= 3) cleanCloud else ""

        return JapaneseQueryResult(
            candidates = out,
            displayInfo = ComposingDisplayInfo(displayText = displayText),
            commitKana = commitKana,
            cloudQuery = cloudQuery
        )
    }

    internal fun decodeSentenceViterbi(kana: String, topK: Int = 4): List<Pair<String, Int>> {
        val n = kana.length
        if (n < 2 || n > 36) return emptyList()

        val statesAt = Array(n + 1) { ArrayList<PathState>() }
        statesAt[0].add(PathState(cost = 0, rid = 0, prev = null, surface = ""))

        for (i in 0 until n) {
            val active = pruneBeam(statesAt[i])
            if (active.isEmpty()) continue
            statesAt[i] = active

            val maxLen = minOf(16, n - i)
            for (len in 1..maxLen) {
                val span = kana.substring(i, i + len)
                val dictEntries = dictIndex.lookupExact(span)
                val nextBucket = statesAt[i + len]

                if (dictEntries.isNotEmpty()) {
                    val limit = minOf(dictEntries.size, if (len <= 2) 20 else 8)
                    for (prevState in active) {
                        val prevRid = prevState.rid.toInt()
                        for (k in 0 until limit) {
                            val entry = dictEntries[k]
                            val trans = dictIndex.connectionCost(prevRid, entry.lid.toInt())
                            val nextCost = prevState.cost + trans + entry.cost
                            nextBucket.add(
                                PathState(
                                    cost = nextCost,
                                    rid = entry.rid,
                                    prev = prevState,
                                    surface = entry.surface
                                )
                            )
                        }
                    }
                } else if (len == 1) {
                    for (prevState in active) {
                        val prevRid = prevState.rid.toInt()
                        val trans = dictIndex.connectionCost(prevRid, 0)
                        nextBucket.add(
                            PathState(
                                cost = prevState.cost + trans + UNKNOWN_CHAR_COST,
                                rid = 0,
                                prev = prevState,
                                surface = span
                            )
                        )
                    }
                }
            }
        }

        val endStates = statesAt[n]
        if (endStates.isEmpty()) return emptyList()

        val finished = endStates.map { st ->
            val eosCost = st.cost + dictIndex.connectionCost(st.rid.toInt(), 0)
            reconstructSurface(st) to eosCost
        }.sortedBy { it.second }

        val out = ArrayList<Pair<String, Int>>(topK)
        val seen = HashSet<String>(topK * 2)
        for ((surf, cost) in finished) {
            if (surf.isNotEmpty() && seen.add(surf)) {
                out.add(surf to cost)
                if (out.size >= topK) break
            }
        }
        return out
    }

    private fun pruneBeam(list: ArrayList<PathState>): ArrayList<PathState> {
        if (list.isEmpty()) return list
        list.sortBy { it.cost }
        val kept = ArrayList<PathState>(minOf(list.size, BEAM_WIDTH))
        val perRidCount = HashMap<Short, Int>(BEAM_WIDTH)
        for (st in list) {
            val cnt = perRidCount[st.rid] ?: 0
            if (cnt >= PER_POS_KEEP) continue
            perRidCount[st.rid] = cnt + 1
            kept.add(st)
            if (kept.size >= BEAM_WIDTH) break
        }
        return kept
    }

    private fun reconstructSurface(tail: PathState): String {
        val parts = ArrayList<String>()
        var cur: PathState? = tail
        while (cur != null && cur.prev != null) {
            parts.add(cur.surface)
            cur = cur.prev
        }
        parts.reverse()
        return parts.joinToString("")
    }

    companion object {
        private const val UNKNOWN_CHAR_COST = 11_000
        private const val BEAM_WIDTH = 18
        private const val PER_POS_KEEP = 2
    }
}