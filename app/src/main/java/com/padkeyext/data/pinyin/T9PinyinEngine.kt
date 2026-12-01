package com.padkeyext.data.pinyin

import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.PadKeySettings
import kotlin.math.ln

data class T9QueryResult(
    val candidates: List<ImeCandidate>,
    val displayPinyin: String,
    val syllableOptions: List<String>,
    val bestPinyin: String
)

/**
 * Zero-bloat offline Chinese T9 (九键拼音) decoder.
 *
 * Uses the ~415 canonical Chinese syllables from [PinyinSegmenter] to build a live digit-to-syllable
 * Lattice DAG over `0..n`, then scores multi-syllable words & full sentences directly against
 * mmap [PinyinDictIndex] + [PinyinBigramIndex] with Top-K Beam Search.
 *
 * Asset footprint: +0 MB!
 */
object T9PinyinEngine {

    private const val LOG_CORPUS_TOTAL = 19.2
    private const val CHUNK_BOUNDARY_COST = 1.15
    private const val BEAM_WIDTH = 28
    private const val MAX_SPAN_CANDS = 6

    private val charToDigitMap = IntArray(26).apply {
        val mapping = "22233344455566677778889999"
        for (i in 0 until 26) this[i] = mapping[i] - '0'
    }

    val digitLabels: Map<Char, String> = mapOf(
        '2' to "ABC",
        '3' to "DEF",
        '4' to "GHI",
        '5' to "JKL",
        '6' to "MNO",
        '7' to "PQRS",
        '8' to "TUV",
        '9' to "WXYZ"
    )

    private val digitToInitialChars: Map<Char, List<Char>> = mapOf(
        '2' to listOf('b', 'c', 'a'),
        '3' to listOf('d', 'f', 'e'),
        '4' to listOf('g', 'h'),
        '5' to listOf('j', 'k', 'l'),
        '6' to listOf('m', 'n', 'o'),
        '7' to listOf('s', 'r', 'p', 'q'),
        '8' to listOf('t'),
        '9' to listOf('w', 'y', 'z', 'x')
    )

    fun charToT9Digit(ch: Char): Char {
        val c = ch.lowercaseChar()
        if (c in 'a'..'z') return ('0'.code + charToDigitMap[c - 'a']).toChar()
        return if (c in '2'..'9') c else '0'
    }

    fun pinyinToT9Digits(pinyin: String): String {
        val sb = StringBuilder(pinyin.length)
        for (ch in pinyin) {
            val d = charToT9Digit(ch)
            if (d in '2'..'9') sb.append(d)
        }
        return sb.toString()
    }

    // Lazily built from PinyinSegmenter's canonical valid syllables (415 entries -> ~1ms, ~12KB RAM)
    private val digitToSyllables: Map<String, List<String>> by lazy {
        val map = HashMap<String, MutableList<String>>(320)
        for (syl in PinyinSegmenter.allValidSyllables()) {
            val digits = pinyinToT9Digits(syl)
            if (digits.isNotEmpty()) {
                map.getOrPut(digits) { ArrayList(3) }.add(syl)
            }
        }
        map
    }

    private val digitPrefixes: Set<String> by lazy {
        val set = HashSet<String>(512)
        for (key in digitToSyllables.keys) {
            for (len in 1 until key.length) {
                set.add(key.substring(0, len))
            }
        }
        set
    }

    private data class T9Edge(
        val start: Int,
        val end: Int,
        val syllable: String,
        val isFull: Boolean,
        val isInitial: Boolean
    )

    private data class SpanWord(
        val end: Int,
        val word: String,
        val pinyinPath: String,
        val score: Double
    )

    private data class BeamNode(
        val text: String,
        val pinyinPath: String,
        val lastWord: String,
        val score: Double
    )

    private fun syllableBaseWeight(syl: String): Int {
        return PinyinDictIndex.lookupFull(syl).firstOrNull()?.weight ?: 1
    }

    /**
     * Decodes a T9 digit sequence [rawDigits] (digits `'2'..'9'`, optional `'\''` separators),
     * optionally filtered by [lockedLeadingSyllable] (when user taps a syllable chip on the T9 sidebar).
     */
    fun query(
        rawDigits: String,
        lockedLeadingSyllable: String? = null,
        settings: PadKeySettings = AppPrefs.settings.value,
        contextBeforeCursor: CharSequence? = null
    ): T9QueryResult {
        if (rawDigits.isEmpty()) {
            return T9QueryResult(emptyList(), "", emptyList(), "")
        }

        // Normalize into clean digits + hard boundaries from explicit '\''
        val cleanSb = StringBuilder(rawDigits.length)
        val hardBoundariesList = ArrayList<Boolean>(rawDigits.length + 1)
        hardBoundariesList.add(true)
        var pendingBoundary = false
        for (ch in rawDigits) {
            if (ch == '\'' || ch == '1') {
                if (cleanSb.isNotEmpty()) pendingBoundary = true
            } else if (ch in '2'..'9') {
                if (cleanSb.isNotEmpty()) hardBoundariesList.add(pendingBoundary)
                pendingBoundary = false
                cleanSb.append(ch)
            }
        }
        hardBoundariesList.add(true)
        val digits = cleanSb.toString()
        val n = digits.length
        if (n == 0) {
            return T9QueryResult(emptyList(), "", emptyList(), "")
        }
        val hardBoundaries = BooleanArray(n + 1) { idx -> hardBoundariesList.getOrElse(idx) { false } }

        // 1. Collect leading syllable filter options for the T9 left sidebar
        val leadingOptions = ArrayList<Pair<String, Int>>(16)
        val seenLeading = HashSet<String>(16)
        val maxLead = minOf(6, n)
        for (len in maxLead downTo 1) {
            val crossesHard = (1 until len).any { hardBoundaries[it] }
            if (crossesHard) continue
            val sub = digits.substring(0, len)
            val syls = digitToSyllables[sub] ?: continue
            for (syl in syls) {
                if (seenLeading.add(syl)) {
                    leadingOptions.add(syl to syllableBaseWeight(syl))
                }
            }
        }
        leadingOptions.sortWith(compareByDescending<Pair<String, Int>> { it.first.length == n }.thenByDescending { it.second })
        val syllableChips = leadingOptions.map { it.first }.take(12)

        // 2. Build T9 Syllable Lattice over 0..n
        val edgesFrom = Array<MutableList<T9Edge>>(n) { ArrayList(6) }
        for (i in 0 until n) {
            val maxSpan = minOf(6, n - i)
            for (len in maxSpan downTo 1) {
                val end = i + len
                val crossesHard = (i + 1 until end).any { hardBoundaries[it] }
                if (crossesHard) continue
                val sub = digits.substring(i, end)
                val syls = digitToSyllables[sub]
                if (syls != null) {
                    val ordered = syls.sortedByDescending { syllableBaseWeight(it) }.take(5)
                    for (syl in ordered) {
                        if (i == 0 && lockedLeadingSyllable != null && syl != lockedLeadingSyllable) continue
                        edgesFrom[i].add(T9Edge(i, end, syl, isFull = true, isInitial = false))
                    }
                }
            }
            // Add single-digit initial consonant edges for T9 abbreviation & fallback
            val inits = digitToInitialChars[digits[i]].orEmpty()
            for (initCh in inits) {
                if (i == 0 && lockedLeadingSyllable != null && !lockedLeadingSyllable.startsWith(initCh)) continue
                edgesFrom[i].add(T9Edge(i, i + 1, initCh.toString(), isFull = false, isInitial = true))
            }
        }

        // 3. Collect multi-candidate word spans from 1..4 edges per start position
        val contextWord = PinyinBigramIndex.extractContextWord(contextBeforeCursor)
        val wordEdgesFrom = Array<List<SpanWord>>(n) { emptyList() }
        val pathBuf = ArrayList<List<T9Edge>>(48)
        val dfsAcc = ArrayList<T9Edge>(4)
        val perEndBest = HashMap<Int, HashMap<String, Pair<Double, String>>>(16)

        fun collectPaths(pos: Int, depth: Int, abbrUsed: Int) {
            if (pathBuf.size >= 44) return
            if (depth > 0) pathBuf.add(ArrayList(dfsAcc))
            if (depth >= 4 || pos >= n) return
            // Full edges first, then initial edges
            for (pass in 0..1) {
                for (edge in edgesFrom[pos]) {
                    if ((pass == 0 && !edge.isFull) || (pass == 1 && edge.isFull)) continue
                    val nextAbbr = abbrUsed + if (edge.isInitial) 1 else 0
                    // Allow initial-only paths up to length 4 for T9 abbr (e.g. "94" -> 中国/什么)
                    if (edge.isInitial && n > 6 && nextAbbr > 2) continue
                    dfsAcc.add(edge)
                    collectPaths(edge.end, depth + 1, nextAbbr)
                    dfsAcc.removeAt(dfsAcc.lastIndex)
                }
            }
        }

        for (i in 0 until n) {
            pathBuf.clear()
            dfsAcc.clear()
            collectPaths(i, 0, 0)
            if (pathBuf.isEmpty()) continue

            perEndBest.clear()
            fun record(end: Int, word: String, pyPath: String, score: Double) {
                val m = perEndBest.getOrPut(end) { HashMap(8) }
                val prev = m[word]
                if (prev == null || score > prev.first) {
                    m[word] = score to pyPath
                }
            }

            for (path in pathBuf) {
                val end = path.last().end
                val len = path.size
                val allFull = path.all { it.isFull }
                val allInit = path.all { it.isInitial }
                val pyJoined = path.joinToString("'") { it.syllable }

                if (allFull) {
                    val code = buildString { path.forEach { append(it.syllable) } }
                    val limit = if (len == 1) 6 else 5
                    PinyinDictIndex.lookupFull(code)
                        .asSequence()
                        .filter { it.syllableCount == len }
                        .take(limit)
                        .forEach { dw ->
                            val phraseBonus = if (dw.syllableCount >= 2) 1.55 else 0.0
                            val sc = ln(dw.weight.toDouble() + 1.0) - LOG_CORPUS_TOTAL - CHUNK_BOUNDARY_COST + phraseBonus
                            record(end, dw.word, pyJoined, sc)
                        }
                } else if (allInit && len in 2..4 && i == 0 && end == n) {
                    // T9 pure initial abbreviation (e.g. "94" -> "zg" -> 中国)
                    val abbr = buildString(len) { path.forEach { append(it.syllable[0]) } }
                    PinyinDictIndex.lookupAbbr(abbr).take(4).forEach { dw ->
                        val sc = ln(dw.weight.toDouble() + 1.0) - LOG_CORPUS_TOTAL - CHUNK_BOUNDARY_COST - 2.2
                        record(end, dw.word, pyJoined, sc)
                    }
                } else if (len == 1 && path[0].isInitial && end == n) {
                    // Trailing single-digit prefix fallback
                    PinyinDictIndex.lookupInitialSingleChars(path[0].syllable[0], limit = 3).forEach { dw ->
                        val sc = ln(dw.weight.toDouble() + 1.0) - LOG_CORPUS_TOTAL - CHUNK_BOUNDARY_COST - 3.4
                        record(end, dw.word, pyJoined, sc)
                    }
                }
            }

            if (perEndBest.isNotEmpty()) {
                val cands = ArrayList<SpanWord>(perEndBest.size * 3)
                for ((end, wm) in perEndBest) {
                    wm.entries
                        .sortedByDescending { it.value.first }
                        .take(MAX_SPAN_CANDS)
                        .forEach { (w, pair) ->
                            cands.add(SpanWord(end = end, word = w, pinyinPath = pair.second, score = pair.first))
                        }
                }
                wordEdgesFrom[i] = cands
            }
        }

        // 4. Beam Search with Bigram LM transitions
        val beams = Array<MutableList<BeamNode>>(n + 1) { ArrayList() }
        beams[0].add(BeamNode(text = "", pinyinPath = "", lastWord = contextWord, score = 0.0))

        for (pos in 0 until n) {
            val cur = beams[pos]
            if (cur.isEmpty()) continue
            val edges = wordEdgesFrom[pos]
            if (edges.isEmpty()) continue

            cur.sortByDescending { it.score }
            val pruned = ArrayList<BeamNode>(minOf(BEAM_WIDTH, cur.size))
            val seenT = HashSet<String>(BEAM_WIDTH * 2)
            for (st in cur) {
                if (seenT.add(st.text)) {
                    pruned.add(st)
                    if (pruned.size >= BEAM_WIDTH) break
                }
            }

            for (st in pruned) {
                for (edge in edges) {
                    val bg = if (st.lastWord.isNotEmpty()) {
                        PinyinBigramIndex.bigramBonus(st.lastWord, edge.word)
                    } else 0.0
                    val nextPy = if (st.pinyinPath.isEmpty()) edge.pinyinPath else "${st.pinyinPath}'${edge.pinyinPath}"
                    val nextList = beams[edge.end]
                    nextList.add(
                        BeamNode(
                            text = st.text + edge.word,
                            pinyinPath = nextPy,
                            lastWord = edge.word,
                            score = st.score + edge.score + bg
                        )
                    )
                    if (nextList.size > BEAM_WIDTH * 4) {
                        nextList.sortByDescending { it.score }
                        nextList.subList(BEAM_WIDTH * 2, nextList.size).clear()
                    }
                }
            }
        }

        val out = ArrayList<ImeCandidate>(48)
        val seenOut = HashSet<String>(64)

        fun addCand(text: String, consumedRawLen: Int) {
            if (out.size >= 80) return
            if (seenOut.add(text)) {
                out.add(ImeCandidate(text = text, commitText = text, consumedLength = consumedRawLen))
            }
        }

        val finalBeam = beams[n]
        finalBeam.sortByDescending { it.score }
        val bestPinyin = finalBeam.firstOrNull()?.pinyinPath
            ?: lockedLeadingSyllable
            ?: syllableChips.firstOrNull()
            ?: digits

        for (st in finalBeam.take(18)) {
            if (st.text.isNotEmpty()) addCand(st.text, rawDigits.length)
        }

        // Also enrich with full single-syllable & leading-syllable candidates so user can pick partial chars/words
        val leadSylsToExpand = if (lockedLeadingSyllable != null) {
            listOf(lockedLeadingSyllable)
        } else {
            syllableChips.take(4)
        }
        for (syl in leadSylsToExpand) {
            val consumedDigits = syl.length
            val consumedRaw = rawLenForCleanDigits(rawDigits, consumedDigits)
            PinyinDictIndex.lookupFull(syl).take(18).forEach { dw ->
                if (dw.syllableCount == 1) addCand(dw.word, consumedRaw)
            }
        }

        // Incomplete prefix fallback when no full beam hit (e.g. typing "946" for "zhong")
        if (out.isEmpty() && digits in digitPrefixes) {
            val matchedSyls = digitToSyllables.entries
                .asSequence()
                .filter { it.key.startsWith(digits) }
                .flatMap { it.value.asSequence() }
                .take(4)
                .toList()
            for (syl in matchedSyls) {
                PinyinDictIndex.lookupFull(syl).take(6).forEach { dw ->
                    if (dw.syllableCount == 1) addCand(dw.word, rawDigits.length)
                }
            }
        }

        return T9QueryResult(
            candidates = out,
            displayPinyin = bestPinyin,
            syllableOptions = syllableChips,
            bestPinyin = bestPinyin
        )
    }

    private fun rawLenForCleanDigits(rawDigits: String, targetDigitCount: Int): Int {
        var seen = 0
        for (i in rawDigits.indices) {
            if (rawDigits[i] in '2'..'9') {
                seen++
                if (seen >= targetDigitCount) {
                    var end = i + 1
                    while (end < rawDigits.length && (rawDigits[end] == '\'' || rawDigits[end] == '1')) end++
                    return end
                }
            }
        }
        return rawDigits.length
    }
}
