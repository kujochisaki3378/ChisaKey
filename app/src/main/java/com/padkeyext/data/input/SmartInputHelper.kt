package com.padkeyext.data.input

/**
 * Pure Kotlin (JVM/desktop-portable) text editing & smart-typing utilities:
 * - Smart digit-context punctuation (e.g. 12:30, 3.14)
 * - Optional CJK-Latin auto-spacing (Pangu spacing)
 * - Auto-paired brackets/quotes with cursor placement inside
 * - Boundary-safe vertical line cursor calculation
 * - Velocity/step-based swipe-delete word/chunk span calculation
 */
object SmartInputHelper {

    data class PairCommit(
        val text: String,
        val cursorBackOffset: Int
    )

    private val AUTO_PAIR_MAP: Map<String, PairCommit> = mapOf(
        "(" to PairCommit("()", 1),
        "（" to PairCommit("（）", 1),
        "[" to PairCommit("[]", 1),
        "【" to PairCommit("【】", 1),
        "{" to PairCommit("{}", 1),
        "<" to PairCommit("<>", 1),
        "《" to PairCommit("《》", 1),
        "「" to PairCommit("「」", 1),
        "『" to PairCommit("『』", 1),
        "“" to PairCommit("“”", 1),
        "\"" to PairCommit("\"\"", 1)
    )

    /**
     * Converts Chinese fullwidth `。` and `：` right after an ASCII digit into ASCII `.` and `:`
     * so typing `3.14` or `17:30` works effortlessly in Chinese mode.
     */
    fun resolveSmartDigitPunctuation(
        textBeforeCursor: CharSequence?,
        punct: String,
        enabled: Boolean
    ): String {
        if (!enabled || textBeforeCursor.isNullOrEmpty()) return punct
        val prev = textBeforeCursor[textBeforeCursor.length - 1]
        if (prev !in '0'..'9') return punct
        return when (punct) {
            "。" -> "."
            "：" -> ":"
            else -> punct
        }
    }

    /**
     * Resolves an opening bracket/quote into a matched pair with cursor offset inside, if enabled.
     */
    fun resolveAutoPair(symbol: String, enabled: Boolean): PairCommit? {
        if (!enabled) return null
        return AUTO_PAIR_MAP[symbol]
    }

    /**
     * Applies optional CJK <-> Latin/Digit boundary spacing ("Pangu spacing").
     */
    fun applyAutoSpaceBetweenCjkAndLatin(
        textBeforeCursor: CharSequence?,
        commitText: String,
        enabled: Boolean
    ): String {
        if (!enabled || textBeforeCursor.isNullOrEmpty() || commitText.isEmpty()) return commitText
        val prev = textBeforeCursor[textBeforeCursor.length - 1]
        val next = commitText[0]
        val needSpace = (isCjk(prev) && isAsciiAlphaNum(next)) ||
            (isAsciiAlphaNum(prev) && isCjk(next))
        return if (needSpace) " $commitText" else commitText
    }

    private val MATH_OPERATORS = setOf('+', '-', '*', '/', '=', '×', '÷')

    /**
     * Automatically inserts spaces around binary math operators (+, -, *, /, =, ×, ÷),
     * e.g. `1+2*3=7` -> `1 + 2 * 3 = 7`, while safely skipping unary minus (`-5`, `(-3)`, `x = -5`),
     * compound operators (`++`, `--`, `!=`, `<=`, `>=`, `//`), and URLs (`https://...`).
     */
    fun applyAutoSpaceAroundMathOperators(
        textBeforeCursor: CharSequence?,
        commitText: String,
        enabled: Boolean
    ): String {
        if (!enabled || commitText.isEmpty() || textBeforeCursor.isNullOrEmpty()) return commitText

        // Never inject spaces while typing inside a URL token (e.g. https://a.b/c-d?x=1)
        val curTokenStart = findLastWhitespaceIndex(textBeforeCursor) + 1
        val curToken = textBeforeCursor.subSequence(curTokenStart, textBeforeCursor.length)
        if (curToken.contains("://")) return commitText

        val prev = textBeforeCursor[textBeforeCursor.length - 1]

        // Case 1: Committing a single math operator right after an operand,
        // OR committing unary '-' right after a binary operator like '=' / '*' / '/' (e.g. `x = -5`)
        if (commitText.length == 1 && commitText[0] in MATH_OPERATORS) {
            if (isMathOperandEnd(prev)) {
                return " $commitText"
            }
            if (commitText[0] == '-' && prev != '-' && isBinaryOperatorAtEnd(textBeforeCursor)) {
                return " $commitText"
            }
            return commitText
        }

        // Case 2: Committing an operand right after a binary math operator (e.g. "1 +" + "2" -> "1 + 2")
        val nextFirst = commitText[0]
        if (prev in MATH_OPERATORS && isMathOperandStart(nextFirst)) {
            if (isBinaryOperatorAtEnd(textBeforeCursor)) {
                return " $commitText"
            }
        }
        return commitText
    }

    /**
     * Maps raw pinyin cursor index [rawCursor] (excluding visual syllable apostrophes `'`)
     * to the exact character offset inside [display] (e.g. `nin'h`).
     */
    fun mapRawCursorToDisplayIndex(display: String, rawCursor: Int): Int {
        if (display.isEmpty() || rawCursor <= 0) return 0
        var seen = 0
        for (i in display.indices) {
            if (display[i] == '\'') continue
            if (seen == rawCursor) return i
            seen++
        }
        return display.length
    }

    private fun findLastWhitespaceIndex(seq: CharSequence): Int {
        for (i in seq.length - 1 downTo 0) {
            if (seq[i].isWhitespace()) return i
        }
        return -1
    }

    private fun isMathOperandEnd(c: Char): Boolean {
        return isAsciiAlphaNum(c) || isCjk(c) || c == ')' || c == ']' || c == '}' || c == '）'
    }

    private fun isMathOperandStart(c: Char): Boolean {
        return isAsciiAlphaNum(c) || isCjk(c) || c == '(' || c == '[' || c == '{' || c == '（'
    }

    private fun isBinaryOperatorAtEnd(seq: CharSequence): Boolean {
        val opIdx = seq.length - 1
        if (opIdx <= 0) return false
        val op = seq[opIdx]
        if (op !in MATH_OPERATORS) return false
        val beforeOp = seq[opIdx - 1]
        // Preceded by another operator or punctuation like ':', '(' -> compound or unary
        if (beforeOp in MATH_OPERATORS || beforeOp == ':' || beforeOp == '!' || beforeOp == '<' || beforeOp == '>' ||
            beforeOp == '(' || beforeOp == '[' || beforeOp == '{' || beforeOp == '（'
        ) {
            return false
        }
        if (beforeOp == ' ') {
            // Check character before spaces: only binary if preceded by an operand
            var k = opIdx - 1
            while (k >= 0 && seq[k] == ' ') k--
            if (k < 0) return false
            return isMathOperandEnd(seq[k])
        }
        // Directly preceded by operand (e.g. user typed "1+" with toggle off, or pasted "1+")
        return isMathOperandEnd(beforeOp)
    }

    /**
     * Computes exact target selection index when moving up (`lineDelta < 0`) or down (`lineDelta > 0`)
     * across explicit newline (`\n`) logical lines while preserving column offset.
     *
     * Returns `null` if there is no explicit `\n` line in the requested direction.
     */
    fun computeLogicalVerticalCursor(
        text: CharSequence,
        cursor: Int,
        lineDelta: Int
    ): Int? {
        if (lineDelta == 0) return cursor.coerceIn(0, text.length)
        val safeCursor = cursor.coerceIn(0, text.length)

        // Build (start, endExclusive) ranges for each logical line separated by '\n'
        val lines = ArrayList<IntRange>()
        var lineStart = 0
        for (i in 0 until text.length) {
            if (text[i] == '\n') {
                lines.add(lineStart..i) // end index i is the '\n' position (valid cursor end of line)
                lineStart = i + 1
            }
        }
        lines.add(lineStart..text.length)

        if (lines.size <= 1) return null

        var curLineIdx = lines.indexOfFirst { safeCursor in it }
        if (curLineIdx < 0) curLineIdx = lines.lastIndex

        val targetLineIdx = curLineIdx + lineDelta
        if (targetLineIdx !in lines.indices) return null

        val curCol = safeCursor - lines[curLineIdx].first
        val targetRange = lines[targetLineIdx]
        val targetLineLen = targetRange.last - targetRange.first
        var targetPos = targetRange.first + curCol.coerceAtMost(targetLineLen)

        // Avoid landing inside a UTF-16 surrogate pair
        if (targetPos > targetRange.first && targetPos < text.length &&
            Character.isLowSurrogate(text[targetPos]) && Character.isHighSurrogate(text[targetPos - 1])
        ) {
            targetPos--
        }
        return targetPos
    }

    /**
     * Computes how many UTF-16 chars before the cursor should be selected/deleted when
     * swiping left from Backspace by [steps] (>= 1).
     *
     * Each step selects one natural unit: an English word + trailing spaces, a short CJK chunk
     * (2 chars for early steps, accelerating for larger swipes), or punctuation.
     */
    fun computeSwipeDeleteLength(textBeforeCursor: CharSequence, steps: Int): Int {
        if (steps <= 0 || textBeforeCursor.isEmpty()) return 0
        var pos = textBeforeCursor.length
        for (step in 1..steps) {
            if (pos <= 0) break
            // Skip trailing spaces first
            while (pos > 0 && textBeforeCursor[pos - 1] == ' ') {
                pos--
            }
            if (pos <= 0) break
            val ch = textBeforeCursor[pos - 1]
            when {
                ch == '\n' -> {
                    pos--
                }
                isAsciiAlphaNum(ch) || ch == '_' -> {
                    while (pos > 0 && (isAsciiAlphaNum(textBeforeCursor[pos - 1]) || textBeforeCursor[pos - 1] == '_')) {
                        pos--
                    }
                }
                isCjk(ch) -> {
                    val chunk = if (step <= 2) 2 else 3
                    var taken = 0
                    while (pos > 0 && taken < chunk && isCjk(textBeforeCursor[pos - 1])) {
                        pos--
                        taken++
                    }
                }
                else -> {
                    pos--
                    if (pos > 0 && Character.isLowSurrogate(ch) && Character.isHighSurrogate(textBeforeCursor[pos - 1])) {
                        pos--
                    }
                }
            }
        }
        return (textBeforeCursor.length - pos).coerceIn(0, textBeforeCursor.length)
    }

    fun findLineStart(text: CharSequence, cursor: Int): Int {
        val safe = cursor.coerceIn(0, text.length)
        var i = safe
        while (i > 0 && text[i - 1] != '\n') {
            i--
        }
        return i
    }

    fun findLineEnd(text: CharSequence, cursor: Int): Int {
        val safe = cursor.coerceIn(0, text.length)
        var i = safe
        while (i < text.length && text[i] != '\n') {
            i++
        }
        return i
    }

    private fun isAsciiAlphaNum(c: Char): Boolean {
        return c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'
    }

    private fun isCjk(c: Char): Boolean {
        val code = c.code
        return code in 0x4E00..0x9FFF ||
            code in 0x3400..0x4DBF ||
            code in 0x3040..0x30FF
    }
}
