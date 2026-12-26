package com.padkeyext.data.pinyin

/**
 * A single confirmed segment inside a segmented composing session (e.g. `自动` consumed from `zidong`
 * while `da'xiao'xie` remains active in the composing bubble: `自动da'xiao'xie`).
 */
data class PreEditSegment(
    val rawCode: String,
    val canonicalCode: String,
    val word: String,
    val canonicalWord: String = word
)

/**
 * Pure-Kotlin state machine for segmented composing pre-edit staging:
 * - Selecting a prefix candidate pushes `(rawCode, canonicalCode, word)` instead of immediately
 *   committing into the host editor, displaying `自动da'xiao'xie` in the composing bubble.
 * - Completing the last segment commits `自动大小写` atomically and yields the combined phrase for
 *   whole-phrase user learning & bigram updates.
 * - Backspace past the start of the remaining pinyin pops the last segment back into editable
 *   composing pinyin (`zi'dong`) so the user can re-select without deleting from the host field.
 */
class PreEditBuffer {

    private val _segments = ArrayList<PreEditSegment>(4)

    val segments: List<PreEditSegment> get() = _segments

    val isEmpty: Boolean get() = _segments.isEmpty()

    val isNotEmpty: Boolean get() = _segments.isNotEmpty()

    val committedText: String
        get() = if (_segments.isEmpty()) "" else _segments.joinToString("") { it.word }

    val committedCanonicalText: String
        get() = if (_segments.isEmpty()) "" else _segments.joinToString("") { it.canonicalWord }

    val committedCanonicalCode: String
        get() = if (_segments.isEmpty()) "" else _segments.joinToString("") { it.canonicalCode }

    val committedRawCode: String
        get() = if (_segments.isEmpty()) "" else _segments.joinToString("") { it.rawCode }

    fun push(rawCode: String, canonicalCode: String, word: String, canonicalWord: String = word) {
        if (word.isEmpty()) return
        _segments.add(PreEditSegment(rawCode = rawCode, canonicalCode = canonicalCode, word = word, canonicalWord = canonicalWord))
    }

    fun popLast(): PreEditSegment? {
        if (_segments.isEmpty()) return null
        return _segments.removeAt(_segments.lastIndex)
    }

    fun clear() {
        _segments.clear()
    }

    /** Combines staged segments with the final selected candidate for atomic commit. */
    fun combineForFinalCommit(finalWord: String): String = committedText + finalWord

    /** Combines staged canonical simplified segments with the final canonical word for learning. */
    fun combineCanonicalForFinalCommit(finalCanonicalWord: String): String =
        committedCanonicalText + finalCanonicalWord

    /** Combines staged segments with remaining raw input when user presses Enter / aborts composing. */
    fun combineForRawCommit(remainingRaw: String): String = committedText + remainingRaw

    /** Appends staged Chinese text to host context so Bigram scores the remaining pinyin accurately. */
    fun buildQueryContext(hostContextBeforeCursor: CharSequence?): String {
        val base = hostContextBeforeCursor?.toString().orEmpty()
        return if (_segments.isEmpty()) base else base + committedText
    }

    /** Appends staged canonical simplified text to host context for internal Bigram learning. */
    fun buildCanonicalQueryContext(hostContextBeforeCursor: CharSequence?): String {
        val base = hostContextBeforeCursor?.toString().orEmpty()
        return if (_segments.isEmpty()) base else base + committedCanonicalText
    }
}
