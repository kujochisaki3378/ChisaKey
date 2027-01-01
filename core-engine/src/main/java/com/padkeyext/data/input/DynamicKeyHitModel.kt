package com.padkeyext.data.input

import com.padkeyext.data.prefs.InputLanguage
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Measured layout rectangle of a single interactive keycap in keyboard-grid local coordinates.
 */
data class KeyHitBounds(
    val id: String,
    val char: Char? = null,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(1f)
    val height: Float get() = (bottom - top).coerceAtLeast(1f)
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f

    fun contains(x: Float, y: Float): Boolean = x in left..right && y in top..bottom

    /** Inner 54% core where direct touches always keep exact intent without stealing. */
    fun containsInnerCore(x: Float, y: Float): Boolean {
        val mx = width * 0.23f
        val my = height * 0.23f
        return x in (left + mx)..(right - mx) && y in (top + my)..(bottom - my)
    }
}

/**
 * Learned personal finger touch-offset relative to a keycap center, normalized by key width/height.
 * Clamped to [-MAX_OFFSET_FRAC, +MAX_OFFSET_FRAC] so touch centers never drift onto neighboring keys.
 */
data class LearnedKeyOffset(
    val dxFrac: Float = 0f,
    val dyFrac: Float = 0f,
    val samples: Int = 0
)

/**
 * Zero-gap Voronoi + Next-Letter Predictive + Personal Finger-Offset Auto-Learning hit-target engine.
 *
 * Pure offline, O(26) per touch (~0.01ms), zero visual jitter (keycaps stay still while invisible
 * touch boundaries adapt to the user's thumb posture and predicted next character).
 */
object DynamicKeyHitModel {

    const val MAX_OFFSET_FRAC = 0.22f
    private const val POSITIVE_EMA_ALPHA = 0.06f
    private const val CORRECTION_EMA_ALPHA = 0.16f
    private const val PREDICTIVE_DISCOUNT = 0.36f

    // High-frequency English bigram continuations (top likely next letters for each previous letter).
    private val ENGLISH_BIGRAMS: Map<Char, String> = mapOf(
        'a' to "ntrsldcmivp",
        'b' to "eoulairys",
        'c' to "ohaeitrluk",
        'd' to "eioarsuyg",
        'e' to "rnsdtalcmvpi",
        'f' to "oeraitul",
        'g' to "eohraui",
        'h' to "eaiotur",
        'i' to "nstcrldmogv",
        'j' to "uoeai",
        'k' to "einosay",
        'l' to "eialoydu",
        'm' to "eaoipub",
        'n' to "gdtesoica",
        'o' to "nrufmwtlsdv",
        'p' to "erolaipht",
        'q' to "u",
        'r' to "eioatnsdc",
        's' to "tehaoiupcm",
        't' to "heioarsul",
        'u' to "rnsltcgpm",
        'v' to "eiaou",
        'w' to "haeioinr",
        'x' to "pticeao",
        'y' to "oesiat",
        'z' to "eaioz"
    )

    private val PINYIN_INITIALS = "zcsbpmfdtnlgkhjqxrwyaeo"

    /**
     * Computes normalized [0f..1f] next-letter likelihood weights for 'a'..'z' based on:
     * 1) Pinyin / English transition rules
     * 2) User's own learned vocabulary prefix matches (e.g. nicknames, "chisa", "qwq")
     */
    fun predictNextLetterWeights(
        composingRaw: String,
        language: InputLanguage,
        userLearnedPinyins: Collection<String> = emptyList()
    ): Map<Char, Float> {
        val raw = composingRaw.lowercase()
        val scores = HashMap<Char, Float>(26)

        fun boost(ch: Char, amount: Float) {
            if (ch in 'a'..'z') {
                scores[ch] = ((scores[ch] ?: 0f) + amount).coerceAtMost(1.0f)
            }
        }

        if (language == InputLanguage.CHINESE || language == InputLanguage.JAPANESE) {
            val tail = raw.substringAfterLast('\'')
            if (tail.isEmpty()) {
                PINYIN_INITIALS.forEachIndexed { idx, c ->
                    boost(c, if (idx < 16) 0.55f else 0.35f)
                }
            } else {
                val last = tail.last()
                val last2 = if (tail.length >= 2) tail.takeLast(2) else tail
                val last3 = if (tail.length >= 3) tail.takeLast(3) else tail
                when {
                    last2 in listOf("zh", "ch", "sh") -> {
                        "aeiouv".forEach { boost(it, 0.92f) }
                    }
                    last in "zcs" -> {
                        boost('h', 0.95f)
                        "aeiouv".forEach { boost(it, 0.85f) }
                    }
                    last in "jqx" -> {
                        boost('i', 0.95f)
                        boost('u', 0.92f)
                    }
                    last in "bpmfdtnlgkhrwy" -> {
                        "aeiou".forEach { boost(it, 0.88f) }
                        if (last == 'n' || last == 'l') boost('v', 0.72f)
                        if (last == 'n') boost('g', 0.95f)
                        // After complete syllable ending with 'n' or 'g', a new initial is also possible
                        if (tail.length >= 2 && (last == 'n' || last == 'g')) {
                            PINYIN_INITIALS.forEach { boost(it, 0.40f) }
                        }
                    }
                    last == 'a' -> {
                        "ion".forEach { boost(it, 0.90f) }
                        PINYIN_INITIALS.forEach { boost(it, 0.38f) }
                    }
                    last == 'e' -> {
                        "inr".forEach { boost(it, 0.88f) }
                        PINYIN_INITIALS.forEach { boost(it, 0.38f) }
                    }
                    last == 'o' -> {
                        "un".forEach { boost(it, 0.90f) }
                        PINYIN_INITIALS.forEach { boost(it, 0.38f) }
                    }
                    last == 'i' -> {
                        "aenou".forEach { boost(it, 0.86f) }
                        PINYIN_INITIALS.forEach { boost(it, 0.42f) }
                    }
                    last == 'u' -> {
                        "aeion".forEach { boost(it, 0.86f) }
                        PINYIN_INITIALS.forEach { boost(it, 0.40f) }
                    }
                    else -> {
                        PINYIN_INITIALS.forEach { boost(it, 0.45f) }
                    }
                }
                if (last3.endsWith("an") || last3.endsWith("en") || last3.endsWith("in") || last3.endsWith("on")) {
                    boost('g', 0.98f)
                }
            }
        } else {
            // English mode: letter-level bigram transition probabilities
            if (raw.isEmpty()) {
                "tsacpwbmhfdlinoer".forEachIndexed { idx, c ->
                    boost(c, if (idx < 8) 0.65f else 0.42f)
                }
            } else {
                val follow = ENGLISH_BIGRAMS[raw.last()].orEmpty()
                follow.forEachIndexed { idx, c ->
                    val w = (0.95f - idx * 0.06f).coerceAtLeast(0.30f)
                    boost(c, w)
                }
            }
        }

        // Overlay personal vocabulary prefix boost from user's own learned words
        if (raw.isNotEmpty() && userLearnedPinyins.isNotEmpty()) {
            var matched = 0
            for (word in userLearnedPinyins) {
                if (word.length > raw.length && word.startsWith(raw)) {
                    val nextChar = word[raw.length].lowercaseChar()
                    if (nextChar in 'a'..'z') {
                        boost(nextChar, 0.55f)
                        matched++
                        if (matched >= 16) break
                    }
                }
            }
        }

        return scores
    }

    /**
     * Resolves a touch coordinate (x, y) to the best matching key in [keys] with ZERO dead gaps.
     * - Direct hits inside a key's inner core always stay exact (never stolen by neighbors).
     * - Edge / gap hits apply learned personal finger-offset + predictive next-letter expansion.
     */
    fun resolveKeyHit(
        x: Float,
        y: Float,
        keys: List<KeyHitBounds>,
        nextWeights: Map<Char, Float> = emptyMap(),
        learnedOffsets: Map<Char, LearnedKeyOffset> = emptyMap(),
        enablePredictive: Boolean = true,
        enableAutoLearn: Boolean = true
    ): KeyHitBounds? {
        if (keys.isEmpty()) return null

        // 1. Exact inner-core match (or direct hit on non-letter functional key)
        for (k in keys) {
            if (k.char == null && k.contains(x, y)) return k
            if (k.char != null && k.containsInnerCore(x, y)) return k
        }

        // 2. Weighted Voronoi distance over all keys (eliminates 100% of visual gap dead zones)
        var best: KeyHitBounds? = null
        var bestScore = Float.MAX_VALUE

        for (k in keys) {
            // Only let letter keys steal/expand across edges; functional keys only match if close
            val maxDx = if (k.char != null) k.width * 1.45f else k.width * 0.72f
            val maxDy = if (k.char != null) k.height * 1.15f else k.height * 0.65f
            if (abs(x - k.centerX) > maxDx || abs(y - k.centerY) > maxDy) continue

            val ch = k.char
            var effCx = k.centerX
            var effCy = k.centerY
            if (enableAutoLearn && ch != null) {
                val off = learnedOffsets[ch]
                if (off != null && off.samples > 0) {
                    effCx += off.dxFrac.coerceIn(-MAX_OFFSET_FRAC, MAX_OFFSET_FRAC) * k.width
                    effCy += off.dyFrac.coerceIn(-MAX_OFFSET_FRAC, MAX_OFFSET_FRAC) * k.height
                }
            }

            val normDx = (x - effCx) / k.width
            val normDy = (y - effCy) / k.height
            val baseDist = hypot(normDx, normDy)

            val predictiveScale = if (enablePredictive && ch != null) {
                val w = (nextWeights[ch] ?: 0f).coerceIn(0f, 1f)
                1f - PREDICTIVE_DISCOUNT * w
            } else {
                1f
            }

            val score = baseDist * predictiveScale
            if (score < bestScore) {
                bestScore = score
                best = k
            }
        }

        // 3. Fallback: nearest key center if touch was slightly outside the margins
        if (best == null) {
            best = keys.minByOrNull { k -> hypot((x - k.centerX) / k.width, (y - k.centerY) / k.height) }
        }
        return best
    }

    /**
     * Updates a key's learned finger-offset with an exponential moving average sample.
     */
    fun updateLearnedOffset(
        current: LearnedKeyOffset?,
        touchX: Float,
        touchY: Float,
        bounds: KeyHitBounds,
        isCorrection: Boolean = false
    ): LearnedKeyOffset {
        val rawDx = ((touchX - bounds.centerX) / bounds.width).coerceIn(-0.45f, 0.45f)
        val rawDy = ((touchY - bounds.centerY) / bounds.height).coerceIn(-0.45f, 0.45f)
        val alpha = if (isCorrection) CORRECTION_EMA_ALPHA else POSITIVE_EMA_ALPHA
        val prevDx = current?.dxFrac ?: 0f
        val prevDy = current?.dyFrac ?: 0f
        val prevSamples = current?.samples ?: 0
        val nextDx = (prevDx * (1f - alpha) + rawDx * alpha).coerceIn(-MAX_OFFSET_FRAC, MAX_OFFSET_FRAC)
        val nextDy = (prevDy * (1f - alpha) + rawDy * alpha).coerceIn(-MAX_OFFSET_FRAC, MAX_OFFSET_FRAC)
        return LearnedKeyOffset(
            dxFrac = nextDx,
            dyFrac = nextDy,
            samples = (prevSamples + 1).coerceAtMost(10000)
        )
    }

    fun serializeOffsets(map: Map<Char, LearnedKeyOffset>): String {
        val sb = StringBuilder()
        for ((ch, off) in map) {
            if (ch in 'a'..'z' && off.samples > 0) {
                if (sb.isNotEmpty()) sb.append(';')
                val xi = (off.dxFrac * 1000f).roundToInt()
                val yi = (off.dyFrac * 1000f).roundToInt()
                sb.append(ch).append(':').append(xi).append(',').append(yi).append(',').append(off.samples)
            }
        }
        return sb.toString()
    }

    fun parseOffsets(raw: String?): Map<Char, LearnedKeyOffset> {
        if (raw.isNullOrBlank() || raw == "{}") return emptyMap()
        val out = HashMap<Char, LearnedKeyOffset>(26)
        raw.split(';').forEach { entry ->
            val colon = entry.indexOf(':')
            if (colon == 1) {
                val ch = entry[0]
                if (ch in 'a'..'z') {
                    val parts = entry.substring(2).split(',')
                    if (parts.size == 3) {
                        val xi = parts[0].toIntOrNull()
                        val yi = parts[1].toIntOrNull()
                        val n = parts[2].toIntOrNull()
                        if (xi != null && yi != null && n != null && n > 0) {
                            out[ch] = LearnedKeyOffset(
                                dxFrac = (xi / 1000f).coerceIn(-MAX_OFFSET_FRAC, MAX_OFFSET_FRAC),
                                dyFrac = (yi / 1000f).coerceIn(-MAX_OFFSET_FRAC, MAX_OFFSET_FRAC),
                                samples = n
                            )
                        }
                    }
                }
            }
        }
        return out
    }
}
