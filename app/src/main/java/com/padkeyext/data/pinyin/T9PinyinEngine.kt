package com.padkeyext.data.pinyin

import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.PadKeySettings

data class T9QueryResult(
    val candidates: List<ImeCandidate>,
    val displayPinyin: String,
    val syllableOptions: List<String>,
    val bestPinyin: String,
    val lockedSyllables: List<String> = emptyList()
)

data class CompactKeySpec(
    val keyChar: Char,
    val label: String,
    val defaultSub: String,
    val letters: String
)

/**
 * Zero-bloat offline Chinese compact multi-letter Pinyin decoder supporting:
 * - T9 9-key (`2`..`9`)
 * - 14-key compact QWERTY (`QW`, `ER`, `TY`, `UI`, `OP` / `AS`, `DF`, `GH`, `JK`, `L` / `ZX`, `CV`, `BN`, `M`)
 * - 18-key compact QWERTY (`QW`, `E`, `RT`, `Y`, `U`, `I`, `OP` / `A`, `SD`, `FG`, `H`, `JK`, `L` / `ZX`, `C`, `VB`, `N`, `M`)
 *
 * Uses the ~415 canonical Chinese syllables from [PinyinSegmenter] to build a live key-to-syllable
 * Lattice DAG over `0..n`, then scores multi-syllable words & full sentences directly against
 * mmap [PinyinDictIndex] + [PinyinBigramIndex] with Top-K Beam Search.
 *
 * Asset footprint: +0 MB!
 */
object T9PinyinEngine {

    private const val BEAM_WIDTH = 32
    private const val MAX_SPAN_CANDS = 10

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

    val layout14Rows: List<List<CompactKeySpec>> = listOf(
        listOf(
            CompactKeySpec('q', "QW", "1", "qw"),
            CompactKeySpec('e', "ER", "2", "er"),
            CompactKeySpec('t', "TY", "3", "ty"),
            CompactKeySpec('u', "UI", "4", "ui"),
            CompactKeySpec('o', "OP", "5", "op")
        ),
        listOf(
            CompactKeySpec('a', "AS", "6", "as"),
            CompactKeySpec('d', "DF", "7", "df"),
            CompactKeySpec('g', "GH", "8", "gh"),
            CompactKeySpec('j', "JK", "9", "jk"),
            CompactKeySpec('l', "L", "0", "l")
        ),
        listOf(
            CompactKeySpec('z', "ZX", "；", "zx"),
            CompactKeySpec('c', "CV", "：", "cv"),
            CompactKeySpec('b', "BN", "？", "bn"),
            CompactKeySpec('m', "M", "！", "m")
        )
    )

    val layout18Rows: List<List<CompactKeySpec>> = listOf(
        listOf(
            CompactKeySpec('q', "QW", "1", "qw"),
            CompactKeySpec('e', "E", "2", "e"),
            CompactKeySpec('r', "RT", "3", "rt"),
            CompactKeySpec('y', "Y", "4", "y"),
            CompactKeySpec('u', "U", "5", "u"),
            CompactKeySpec('i', "I", "6", "i"),
            CompactKeySpec('o', "OP", "7", "op")
        ),
        listOf(
            CompactKeySpec('a', "A", "8", "a"),
            CompactKeySpec('s', "SD", "9", "sd"),
            CompactKeySpec('f', "FG", "0", "fg"),
            CompactKeySpec('h', "H", "~", "h"),
            CompactKeySpec('j', "JK", "·", "jk"),
            CompactKeySpec('l', "L", "？", "l")
        ),
        listOf(
            CompactKeySpec('z', "ZX", "！", "zx"),
            CompactKeySpec('c', "C", "：", "c"),
            CompactKeySpec('b', "VB", "；", "vb"),
            CompactKeySpec('n', "N", "、", "n"),
            CompactKeySpec('m', "M", "…", "m")
        )
    )

    private class CompactProfile(
        val validKeyChars: Set<Char>,
        val separatorChars: Set<Char>,
        val charToKey: Map<Char, Char>,
        val keyToInitials: Map<Char, List<Char>>
    ) {
        fun encodePinyin(pinyin: String): String {
            val sb = StringBuilder(pinyin.length)
            for (ch in pinyin) {
                val c = ch.lowercaseChar()
                val k = charToKey[c] ?: if (c in validKeyChars) c else null
                if (k != null) sb.append(k)
            }
            return sb.toString()
        }

        val seqToSyllables: Map<String, List<String>> by lazy {
            val map = HashMap<String, MutableList<String>>(360)
            for (syl in PinyinSegmenter.allValidSyllables()) {
                val encoded = encodePinyin(syl)
                if (encoded.isNotEmpty()) {
                    map.getOrPut(encoded) { ArrayList(3) }.add(syl)
                }
            }
            map
        }

        val seqPrefixes: Set<String> by lazy {
            val set = HashSet<String>(512)
            for (key in seqToSyllables.keys) {
                for (len in 1 until key.length) {
                    set.add(key.substring(0, len))
                }
            }
            set
        }
    }

    private fun buildCompactProfileFromRows(rows: List<List<CompactKeySpec>>): CompactProfile {
        val valid = LinkedHashSet<Char>()
        val charMap = HashMap<Char, Char>(32)
        val initMap = HashMap<Char, List<Char>>(24)
        for (row in rows) {
            for (spec in row) {
                valid.add(spec.keyChar)
                val inits = ArrayList<Char>(2)
                for (c in spec.letters) {
                    charMap[c] = spec.keyChar
                    if (c != 'u' && c != 'v' && c != 'i') {
                        inits.add(c)
                    }
                }
                if (inits.isNotEmpty()) initMap[spec.keyChar] = inits
            }
        }
        return CompactProfile(
            validKeyChars = valid,
            separatorChars = setOf('\''),
            charToKey = charMap,
            keyToInitials = initMap
        )
    }

    private val t9Profile: CompactProfile by lazy {
        val mapping = "22233344455566677778889999"
        val charMap = HashMap<Char, Char>(26)
        for (i in 0 until 26) {
            charMap[('a'.code + i).toChar()] = mapping[i]
        }
        val inits = mapOf(
            '2' to listOf('b', 'c', 'a'),
            '3' to listOf('d', 'f', 'e'),
            '4' to listOf('g', 'h'),
            '5' to listOf('j', 'k', 'l'),
            '6' to listOf('m', 'n', 'o'),
            '7' to listOf('s', 'r', 'p', 'q'),
            '8' to listOf('t'),
            '9' to listOf('w', 'y', 'z', 'x')
        )
        CompactProfile(
            validKeyChars = ('2'..'9').toSet(),
            separatorChars = setOf('\'', '1'),
            charToKey = charMap,
            keyToInitials = inits
        )
    }

    private val profile14: CompactProfile by lazy { buildCompactProfileFromRows(layout14Rows) }
    private val profile18: CompactProfile by lazy { buildCompactProfileFromRows(layout18Rows) }

    private fun profileFor(layout: ChineseKeyLayout): CompactProfile = when (layout) {
        ChineseKeyLayout.COMPACT_14 -> profile14
        ChineseKeyLayout.COMPACT_18 -> profile18
        else -> t9Profile
    }

    fun charToT9Digit(ch: Char): Char {
        val c = ch.lowercaseChar()
        return t9Profile.charToKey[c] ?: if (c in '2'..'9') c else '0'
    }

    fun pinyinToT9Digits(pinyin: String): String = t9Profile.encodePinyin(pinyin)

    fun pinyinToLayoutKeys(pinyin: String, layout: ChineseKeyLayout): String =
        profileFor(layout).encodePinyin(pinyin)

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

    private val syllableWeightCache = java.util.concurrent.ConcurrentHashMap<String, Int>(512)

    private fun syllableBaseWeight(syl: String): Int {
        syllableWeightCache[syl]?.let { return it }
        val w = PinyinDictIndex.lookupTopWeight(syl).coerceAtLeast(1)
        if (w > 1) syllableWeightCache[syl] = w
        return w
    }

    /**
     * Decodes a T9 digit sequence [rawDigits] (digits `'2'..'9'`, optional `'\''` separators).
     */
    fun query(
        rawDigits: String,
        lockedLeadingSyllable: String? = null,
        settings: PadKeySettings = AppPrefs.settings.value,
        contextBeforeCursor: CharSequence? = null
    ): T9QueryResult = queryForLayout(
        rawKeys = rawDigits,
        layout = ChineseKeyLayout.T9_9,
        lockedLeadingSyllable = lockedLeadingSyllable,
        settings = settings,
        contextBeforeCursor = contextBeforeCursor
    )

    /**
     * Decodes a compact-keyboard key sequence [rawKeys] for [layout] (9-key, 14-key, or 18-key).
     */
    /** Normalized compact-key request state shared by the staged queryForLayout pipeline. */
    private data class CompactNormalizedInput(
        val seq: String,
        val n: Int,
        val hardBoundaries: BooleanArray,
        val validLockedSpans: List<Triple<Int, Int, String>>,
        val validLockedNames: List<String>,
        val lockOffset: Int,
        val syllableChips: List<String>
    )

    fun queryForLayout(
        rawKeys: String,
        layout: ChineseKeyLayout,
        lockedLeadingSyllable: String? = null,
        settings: PadKeySettings = AppPrefs.settings.value,
        contextBeforeCursor: CharSequence? = null,
        lockedSyllables: List<String> = emptyList(),
        now: Long = System.currentTimeMillis()
    ): T9QueryResult {
        if (rawKeys.isEmpty()) {
            return T9QueryResult(emptyList(), "", emptyList(), "", emptyList())
        }
        val profile = profileFor(layout)
        val input = normalizeCompactInput(rawKeys, profile, lockedLeadingSyllable, lockedSyllables)
            ?: return T9QueryResult(emptyList(), "", emptyList(), "", emptyList())
        val edgesFrom = buildCompactSyllableLattice(input, profile)
        val (contextWord, secondaryContextWord) = PinyinBigramIndex.extractContextAnchors(contextBeforeCursor)
        val wordEdgesFrom = buildCompactWordEdges(input, edgesFrom, settings, now, contextWord)
        val beams = runCompactBeamSearch(input, wordEdgesFrom, contextWord, secondaryContextWord)
        return assembleCompactCandidates(input, beams, settings, rawKeys, layout, profile)
    }

    private fun normalizeCompactInput(
        rawKeys: String,
        profile: CompactProfile,
        lockedLeadingSyllable: String?,
        lockedSyllables: List<String>
    ): CompactNormalizedInput? {
        // Normalize into clean key tokens + hard boundaries from explicit '\''
        val cleanSb = StringBuilder(rawKeys.length)
        val hardBoundariesList = ArrayList<Boolean>(rawKeys.length + 1)
        hardBoundariesList.add(true)
        var pendingBoundary = false
        for (ch in rawKeys) {
            val c = ch.lowercaseChar()
            if (c in profile.separatorChars) {
                if (cleanSb.isNotEmpty()) pendingBoundary = true
            } else {
                val mapped = profile.charToKey[c] ?: if (c in profile.validKeyChars) c else null
                if (mapped != null) {
                    if (cleanSb.isNotEmpty()) hardBoundariesList.add(pendingBoundary)
                    pendingBoundary = false
                    cleanSb.append(mapped)
                }
            }
        }
        hardBoundariesList.add(true)
        val seq = cleanSb.toString()
        val n = seq.length
        if (n == 0) {
            return null
        }
        val hardBoundaries = BooleanArray(n + 1) { idx -> hardBoundariesList.getOrElse(idx) { false } }

        // 0. Validate progressive locked syllable prefix (supports continuous multi-syllable selection!)
        val requestedLocks = when {
            lockedSyllables.isNotEmpty() -> lockedSyllables
            !lockedLeadingSyllable.isNullOrEmpty() -> listOf(lockedLeadingSyllable)
            else -> emptyList()
        }
        val validLockedSpans = ArrayList<Triple<Int, Int, String>>(requestedLocks.size)
        val validLockedNames = ArrayList<String>(requestedLocks.size)
        var lockOffset = 0
        for (syl in requestedLocks) {
            val enc = profile.encodePinyin(syl)
            if (enc.isEmpty() || lockOffset + enc.length > n) break
            val end = lockOffset + enc.length
            val crossesHard = (lockOffset + 1 until end).any { hardBoundaries[it] }
            if (crossesHard || seq.substring(lockOffset, end) != enc) break
            validLockedSpans.add(Triple(lockOffset, end, syl))
            validLockedNames.add(syl)
            lockOffset = end
        }

        // 1. Collect selectable syllable filter options starting at the NEXT unlocked offset (`lockOffset`)
        val nextOptions = ArrayList<Pair<String, Int>>(16)
        val seenNext = HashSet<String>(16)
        if (lockOffset < n) {
            val maxLead = minOf(6, n - lockOffset)
            for (len in maxLead downTo 1) {
                val end = lockOffset + len
                val crossesHard = (lockOffset + 1 until end).any { hardBoundaries[it] }
                if (crossesHard) continue
                val sub = seq.substring(lockOffset, end)
                val syls = profile.seqToSyllables[sub] ?: continue
                for (syl in syls) {
                    if (seenNext.add(syl)) {
                        nextOptions.add(syl to syllableBaseWeight(syl))
                    }
                }
            }
            nextOptions.sortWith(
                compareByDescending<Pair<String, Int>> { it.first.length == (n - lockOffset) }
                    .thenByDescending { it.second }
            )
        }
        val syllableChips = nextOptions.map { it.first }.take(12)
        return CompactNormalizedInput(
            seq = seq,
            n = n,
            hardBoundaries = hardBoundaries,
            validLockedSpans = validLockedSpans,
            validLockedNames = validLockedNames,
            lockOffset = lockOffset,
            syllableChips = syllableChips
        )
    }

    private fun buildCompactSyllableLattice(
        input: CompactNormalizedInput,
        profile: CompactProfile
    ): Array<MutableList<T9Edge>> {
        val seq = input.seq
        val n = input.n
        val hardBoundaries = input.hardBoundaries
        val lockOffset = input.lockOffset
        val lockedSpanByStart = HashMap<Int, Triple<Int, Int, String>>(input.validLockedSpans.size)
        for (sp in input.validLockedSpans) lockedSpanByStart[sp.first] = sp

        // 2. Build Syllable Lattice over 0..n (locked prefix spans are pinned deterministically!)
        val edgesFrom = Array<MutableList<T9Edge>>(n) { ArrayList(6) }
        for (i in 0 until n) {
            if (i < lockOffset) {
                val locked = lockedSpanByStart[i]
                if (locked != null) {
                    edgesFrom[i].add(T9Edge(locked.first, locked.second, locked.third, isFull = true, isInitial = false))
                }
                continue
            }
            val maxSpan = minOf(6, n - i)
            for (len in maxSpan downTo 1) {
                val end = i + len
                val crossesHard = (i + 1 until end).any { hardBoundaries[it] }
                if (crossesHard) continue
                val sub = seq.substring(i, end)
                val syls = profile.seqToSyllables[sub]
                if (syls != null) {
                    val ordered = syls.sortedByDescending { syllableBaseWeight(it) }.take(5)
                    for (syl in ordered) {
                        edgesFrom[i].add(T9Edge(i, end, syl, isFull = true, isInitial = false))
                    }
                }
            }
            val inits = profile.keyToInitials[seq[i]].orEmpty()
            for (initCh in inits) {
                edgesFrom[i].add(T9Edge(i, i + 1, initCh.toString(), isFull = false, isInitial = true))
            }
        }
        return edgesFrom
    }

    private fun buildCompactWordEdges(
        input: CompactNormalizedInput,
        edgesFrom: Array<MutableList<T9Edge>>,
        settings: PadKeySettings,
        now: Long,
        contextWord: String
    ): Array<List<SpanWord>> {
        val n = input.n
        val seq = input.seq
        val lockOffset = input.lockOffset

        // 3. Collect multi-candidate word spans from 1..4 edges per start position
        // Person-name filtering parity with PinyinEngine: hide noisy dict names unless user-defined.
        val customPersonNameSet: Set<String> = if (settings.customPersonNames.isEmpty()) {
            emptySet()
        } else {
            settings.customPersonNames.mapTo(HashSet(settings.customPersonNames.size)) {
                ChinesePersonNameFilter.parseCustomNameEntry(it).first
            }
        }
        fun isFilteredName(word: String, weight: Int): Boolean =
            settings.hidePersonNameCandidates &&
                word !in customPersonNameSet &&
                ChinesePersonNameFilter.isLikelyPersonName(word, weight)
        val wordEdgesFrom = Array<List<SpanWord>>(n) { emptyList() }
        val pathBuf = ArrayList<List<T9Edge>>(48)
        val dfsAcc = ArrayList<T9Edge>(4)
        val perEndBest = HashMap<Int, HashMap<String, Pair<Double, String>>>(16)

        for (i in 0 until n) {
            pathBuf.clear()
            dfsAcc.clear()
            collectCompactFullPaths(edgesFrom, n, pathBuf, dfsAcc, i, 0)
            if (i == 0 && n <= 4) {
                dfsAcc.clear()
                collectCompactInitialPaths(edgesFrom, n, pathBuf, dfsAcc, i, 0)
            } else {
                // Allow 1-key initial fallback at ANY position so a stray/mis-tapped key never breaks the DAG!
                for (edge in edgesFrom[i]) {
                    if (edge.isInitial) pathBuf.add(listOf(edge))
                }
            }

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
                    val syls = path.map { it.syllable }
                    val fuzzyCombos = PinyinFuzzyCorrector.expandChunkCodes(
                        syls,
                        settings,
                        maxCombos = if (len <= 2) 6 else 8
                    )
                    for ((code, fuzzyPenalty) in fuzzyCombos) {
                        PinyinEngine.lookupUserWords(code).forEach { uw ->
                            val demote = PinyinEngine.demotionPenalty(code, uw.word, now)
                            val sc = PinyinEngine.userChunkScore(uw, now, fuzzyPenalty + demote)
                            record(end, uw.word, pyJoined, sc)
                        }
                        ExtensionDictManager.lookup(code).take(6).forEach { (extWord, extWeight) ->
                            if (extWord.length == len) {
                                if (!isFilteredName(extWord, extWeight) && (len >= 3 || (i == 0 && end == n))) {
                                    val normWt = ExtensionDictManager.normalizedExtWeight(extWord, extWeight)
                                    val demote = PinyinEngine.demotionPenalty(code, extWord, now)
                                    val sc = PinyinEngine.dictChunkScore(
                                        normWt,
                                        fuzzyPenalty + demote,
                                        exactMultiSyllableBonus = false
                                    )
                                    record(end, extWord, pyJoined, sc)
                                }
                            }
                        }
                        val limit = when {
                            len == 1 && fuzzyPenalty == 0.0 -> 10
                            fuzzyPenalty == 0.0 -> 6
                            else -> 4
                        }
                        PinyinDictIndex.lookupFull(code)
                            .asSequence()
                            .filter { it.syllableCount == len && !isFilteredName(it.word, it.weight) }
                            .take(limit)
                            .forEach { dw ->
                                val demote = PinyinEngine.demotionPenalty(code, dw.word, now)
                                val sc = PinyinEngine.dictChunkScore(
                                    dw.weight,
                                    fuzzyPenalty + demote,
                                    exactMultiSyllableBonus = dw.syllableCount >= 2 && fuzzyPenalty == 0.0
                                )
                                record(end, dw.word, pyJoined, sc)
                            }
                    }
                } else if (allInit && len in 2..4 && i == 0 && end == n) {
                    val abbr = buildString(len) { path.forEach { append(it.syllable[0]) } }
                    PinyinDictIndex.lookupAbbr(abbr).take(6).forEach { dw ->
                        if (isFilteredName(dw.word, dw.weight)) return@forEach
                        val demote = PinyinEngine.demotionPenalty(abbr, dw.word, now)
                        val sc = PinyinEngine.dictChunkScore(dw.weight, -2.2 + demote)
                        record(end, dw.word, pyJoined, sc)
                    }
                    ExtensionDictManager.lookupAbbr(abbr).take(3).forEach { (extWord, extWeight) ->
                        if (isFilteredName(extWord, extWeight)) return@forEach
                        val normWt = ExtensionDictManager.normalizedExtWeight(extWord, extWeight)
                        val sc = PinyinEngine.dictChunkScore(normWt, -2.0)
                        record(end, extWord, pyJoined, sc)
                    }
                } else if (len == 1 && path[0].isInitial) {
                    val initPenalty = if (end == n) -3.1 else -4.6
                    val singleLimit = if (n == 1) 120 else 4
                    val list = if (n == 1) {
                        PinyinDictIndex.lookupInitialSingleCharsRich(path[0].syllable[0], limit = singleLimit)
                    } else {
                        PinyinDictIndex.lookupInitialSingleChars(path[0].syllable[0], limit = singleLimit)
                    }
                    list.forEach { dw ->
                        val demote = PinyinEngine.demotionPenalty(path[0].syllable, dw.word, now)
                        val sc = PinyinEngine.dictChunkScore(dw.weight, initPenalty + demote)
                        record(end, dw.word, pyJoined, sc)
                    }
                }
            }

            // Anti-dead-end recovery bridge: if a mis-tapped key (e.g. `qw` in 14/18-key) yields zero valid edges,
            // add a high-penalty skip edge so the user NEVER gets locked out and can keep typing smoothly!
            if (perEndBest.isEmpty() && i >= lockOffset) {
                record(i + 1, "", seq[i].toString(), -14.5)
            }

            if (perEndBest.isNotEmpty()) {
                val cands = ArrayList<SpanWord>(perEndBest.size * 3)
                val spanCap = if (n == 1) 120 else MAX_SPAN_CANDS
                for ((end, wm) in perEndBest) {
                    wm.entries
                        .sortedByDescending { it.value.first }
                        .take(spanCap)
                        .forEach { (w, pair) ->
                            cands.add(SpanWord(end = end, word = w, pinyinPath = pair.second, score = pair.first))
                        }
                }
                wordEdgesFrom[i] = cands
            }
        }
        return wordEdgesFrom
    }

    /** DFS helpers for [buildCompactWordEdges] (extracted verbatim from the former local functions). */
    private fun collectCompactFullPaths(
        edgesFrom: Array<MutableList<T9Edge>>,
        n: Int,
        pathBuf: MutableList<List<T9Edge>>,
        dfsAcc: MutableList<T9Edge>,
        pos: Int,
        depth: Int
    ) {
        if (pathBuf.size >= 120) return
        if (depth > 0) pathBuf.add(ArrayList(dfsAcc))
        if (depth >= 4 || pos >= n) return
        for (edge in edgesFrom[pos]) {
            if (!edge.isFull) continue
            dfsAcc.add(edge)
            collectCompactFullPaths(edgesFrom, n, pathBuf, dfsAcc, edge.end, depth + 1)
            dfsAcc.removeAt(dfsAcc.lastIndex)
        }
    }

    private fun collectCompactInitialPaths(
        edgesFrom: Array<MutableList<T9Edge>>,
        n: Int,
        pathBuf: MutableList<List<T9Edge>>,
        dfsAcc: MutableList<T9Edge>,
        pos: Int,
        depth: Int
    ) {
        if (pathBuf.size >= 160) return
        if (depth > 0) pathBuf.add(ArrayList(dfsAcc))
        if (depth >= 4 || pos >= n) return
        for (edge in edgesFrom[pos]) {
            if (!edge.isInitial) continue
            dfsAcc.add(edge)
            collectCompactInitialPaths(edgesFrom, n, pathBuf, dfsAcc, edge.end, depth + 1)
            dfsAcc.removeAt(dfsAcc.lastIndex)
        }
    }

    private fun runCompactBeamSearch(
        input: CompactNormalizedInput,
        wordEdgesFrom: Array<List<SpanWord>>,
        contextWord: String,
        secondaryContextWord: String
    ): Array<MutableList<BeamNode>> {
        val n = input.n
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
                        PinyinBigramIndex.contextualBigramBonus(contextWord, secondaryContextWord, edge.word)
                    } else 0.0
                    val nextPy = if (st.pinyinPath.isEmpty()) edge.pinyinPath else "${st.pinyinPath}'${edge.pinyinPath}"
                    val nextList = beams[edge.end]
                    nextList.add(
                        BeamNode(
                            text = st.text + edge.word,
                            pinyinPath = nextPy,
                            lastWord = if (edge.word.isNotEmpty()) edge.word else st.lastWord,
                            score = st.score + edge.score + bg
                        )
                    )
                    if (n > 1 && nextList.size > BEAM_WIDTH * 4) {
                        nextList.sortByDescending { it.score }
                        nextList.subList(BEAM_WIDTH * 2, nextList.size).clear()
                    }
                }
            }
        }
        return beams
    }

    private fun assembleCompactCandidates(
        input: CompactNormalizedInput,
        beams: Array<MutableList<BeamNode>>,
        settings: PadKeySettings,
        rawKeys: String,
        layout: ChineseKeyLayout,
        profile: CompactProfile
    ): T9QueryResult {
        val n = input.n
        val seq = input.seq
        val validLockedNames = input.validLockedNames
        val syllableChips = input.syllableChips
        val lockOffset = input.lockOffset
        val customPersonNameSet: Set<String> = if (settings.customPersonNames.isEmpty()) {
            emptySet()
        } else {
            settings.customPersonNames.mapTo(HashSet(settings.customPersonNames.size)) {
                ChinesePersonNameFilter.parseCustomNameEntry(it).first
            }
        }
        fun isFilteredName(word: String, weight: Int): Boolean =
            settings.hidePersonNameCandidates &&
                word !in customPersonNameSet &&
                ChinesePersonNameFilter.isLikelyPersonName(word, weight)

        val out = ArrayList<ImeCandidate>(64)
        val seenOut = HashSet<String>(96)

        fun addCand(text: String, consumedRawLen: Int) {
            if (out.size >= 160) return
            if (seenOut.add(text)) {
                out.add(ImeCandidate(text = text, commitText = text, consumedLength = consumedRawLen))
            }
        }

        val finalBeam = beams[n]
        finalBeam.sortByDescending { it.score }
        val lockedPrefixJoined = validLockedNames.joinToString("'")
        val bestPinyin = finalBeam.firstOrNull()?.pinyinPath
            ?: lockedPrefixJoined.ifEmpty { null }
            ?: syllableChips.firstOrNull()
            ?: seq

        val beamTake = if (n == 1) 120 else 18
        // Full-length exact match in user-enabled extension dicts for 5+ syllable ACG/domain titles on 9/14/18-key!
        val bestPyClean = bestPinyin.replace("'", "")
        // Custom person names always surface even when the person-name filter is ON (26-key parity).
        if (settings.customPersonNames.isNotEmpty()) {
            for (name in ChinesePersonNameFilter.matchCustomPersonNames(bestPyClean, settings.customPersonNames)) {
                addCand(name, rawKeys.length)
            }
        }
        if (bestPyClean.length >= 4) {
            ExtensionDictManager.lookup(bestPyClean).take(4).forEach { (extWord, _) ->
                if (extWord.length >= 5) addCand(extWord, rawKeys.length)
            }
        }
        for (st in finalBeam.take(beamTake)) {
            if (st.text.isNotEmpty()) addCand(st.text, rawKeys.length)
        }

        // Enrich with locked multi-syllable prefix words (e.g. user locked `ni` + `hao` out of `nihaoma`)
        if (validLockedNames.size >= 2 && lockOffset in 2 until n) {
            val lockedCode = validLockedNames.joinToString("")
            val lockedRawLen = rawLenForCleanTokens(rawKeys, lockOffset, profile)
            PinyinDictIndex.lookupFull(lockedCode).take(16).forEach { dw ->
                if (!isFilteredName(dw.word, dw.weight)) addCand(dw.word, lockedRawLen)
            }
        }

        // Enrich with leading-syllable single-char candidates (exact 26-key parity: up to 150 chars when locked!)
        val singleLockedFull = validLockedNames.size == 1 && lockOffset == n
        val leadSylsToExpand = when {
            singleLockedFull -> listOf(validLockedNames.first())
            validLockedNames.isNotEmpty() && lockOffset < n -> syllableChips.take(3)
            validLockedNames.isNotEmpty() -> listOf(validLockedNames.first())
            else -> syllableChips.take(4)
        }
        for (syl in leadSylsToExpand) {
            val consumedTokens = syl.length
            val consumedRaw = rawLenForCleanTokens(rawKeys, consumedTokens, profile)
            val charLimit = when {
                singleLockedFull -> 150
                validLockedNames.isNotEmpty() -> 64
                else -> 32
            }
            var addedForSyl = 0
            for (dw in PinyinDictIndex.lookupFull(syl)) {
                if (dw.syllableCount == 1) {
                    addCand(dw.word, consumedRaw)
                    addedForSyl++
                    if (addedForSyl >= charLimit || out.size >= 160) break
                }
            }
            if (charLimit < 150) {
                val fuzzyLeads = PinyinFuzzyCorrector.expandSyllable(syl, settings).drop(1).take(3)
                for ((fSyl, _) in fuzzyLeads) {
                    PinyinDictIndex.lookupFull(fSyl).take(8).forEach { dw ->
                        if (dw.syllableCount == 1) addCand(dw.word, consumedRaw)
                    }
                }
            }
        }

        // Incomplete prefix fallback when no full beam hit (or stray prefix)
        if (out.isEmpty() && seq in profile.seqPrefixes) {
            val matchedSyls = profile.seqToSyllables.entries
                .asSequence()
                .filter { it.key.startsWith(seq) }
                .flatMap { it.value.asSequence() }
                .take(4)
                .toList()
            for (syl in matchedSyls) {
                PinyinDictIndex.lookupFull(syl).take(10).forEach { dw ->
                    if (dw.syllableCount == 1) addCand(dw.word, rawKeys.length)
                }
            }
        }

        // 14/18-key bilingual English candidate assist (e.g. OP+OP -> `po`, `op`; UI+DF -> `id`; etc.)
        if ((layout == ChineseKeyLayout.COMPACT_14 || layout == ChineseKeyLayout.COMPACT_18) &&
            settings.enableMixedCnEnInput &&
            validLockedNames.isEmpty() &&
            seq.length in 2..8
        ) {
            val enHits = matchCompactEnglishCandidates(seq, layout)
            if (enHits.isNotEmpty()) {
                var insertPos = minOf(2, out.size)
                for (enWord in enHits.take(3)) {
                    if (seenOut.add(enWord)) {
                        out.add(insertPos, ImeCandidate(text = enWord, commitText = enWord, consumedLength = rawKeys.length))
                        insertPos++
                    }
                }
            }
        }

        // Final safety net: never return empty candidates on unparseable 14/18-key combos
        if (out.isEmpty() && rawKeys.isNotEmpty()) {
            addCand(rawKeys, rawKeys.length)
        }

        return T9QueryResult(
            candidates = out,
            displayPinyin = bestPinyin,
            syllableOptions = syllableChips,
            bestPinyin = bestPinyin,
            lockedSyllables = validLockedNames
        )
    }


    private val commonShortEnglishTokens: Map<String, Int> = mapOf(
        "po" to 920_000, "ok" to 950_000, "pc" to 880_000, "ui" to 860_000, "ux" to 820_000,
        "id" to 890_000, "ai" to 940_000, "os" to 850_000, "go" to 910_000, "no" to 930_000,
        "up" to 900_000, "hi" to 900_000, "to" to 870_000, "do" to 870_000, "so" to 860_000,
        "we" to 850_000, "me" to 860_000, "my" to 850_000, "by" to 830_000, "vs" to 840_000,
        "qq" to 900_000, "tv" to 840_000, "op" to 830_000, "gg" to 840_000, "bg" to 800_000,
        "ps" to 840_000, "pr" to 800_000, "pm" to 790_000, "am" to 790_000, "jk" to 810_000,
        "cd" to 780_000, "hd" to 800_000, "ip" to 830_000, "tv" to 820_000, "mv" to 800_000,
        "app" to 910_000, "bug" to 890_000, "pdf" to 860_000, "gif" to 860_000, "jpg" to 840_000,
        "png" to 840_000, "cpu" to 860_000, "gpu" to 860_000, "ram" to 820_000, "usb" to 850_000,
        "ime" to 840_000, "apk" to 860_000, "api" to 860_000, "url" to 840_000, "vip" to 860_000,
        "lol" to 840_000, "wtf" to 820_000, "omg" to 820_000, "bgm" to 840_000, "cos" to 820_000
    )

    private val keyLetters14: Map<Char, String> by lazy {
        layout14Rows.flatten().associate { it.keyChar to it.letters }
    }

    private val keyLetters18: Map<Char, String> by lazy {
        layout18Rows.flatten().associate { it.keyChar to it.letters }
    }

    internal fun matchCompactEnglishCandidates(seq: String, layout: ChineseKeyLayout): List<String> {
        val keyMap = if (layout == ChineseKeyLayout.COMPACT_14) keyLetters14 else keyLetters18
        val slots = ArrayList<String>(seq.length)
        var combos = 1
        for (ch in seq) {
            val letters = keyMap[ch] ?: return emptyList()
            slots.add(letters)
            combos *= letters.length
            if (combos > 256) return emptyList()
        }
        val hits = ArrayList<Pair<String, Int>>(6)
        val buf = CharArray(slots.size)
        fun dfs(idx: Int) {
            if (idx == slots.size) {
                val word = String(buf)
                val builtInScore = commonShortEnglishTokens[word] ?: 0
                val dictFreq = com.padkeyext.data.english.EnglishDictIndex.frequencyOf(word)
                val score = maxOf(builtInScore, dictFreq)
                if (score > 0 && (word.length >= 3 || builtInScore > 0 || dictFreq >= 120_000)) {
                    hits.add(word to score)
                }
                return
            }
            for (c in slots[idx]) {
                buf[idx] = c
                dfs(idx + 1)
            }
        }
        dfs(0)
        if (hits.isEmpty()) return emptyList()
        hits.sortByDescending { it.second }
        return hits.map { it.first }.distinct()
    }

    private fun rawLenForCleanTokens(rawKeys: String, targetCount: Int, profile: CompactProfile): Int {
        var seen = 0
        for (i in rawKeys.indices) {
            val c = rawKeys[i].lowercaseChar()
            if (c in profile.charToKey || c in profile.validKeyChars) {
                seen++
                if (seen >= targetCount) {
                    var end = i + 1
                    while (end < rawKeys.length && rawKeys[end].lowercaseChar() in profile.separatorChars) end++
                    return end
                }
            }
        }
        return rawKeys.length
    }
}
