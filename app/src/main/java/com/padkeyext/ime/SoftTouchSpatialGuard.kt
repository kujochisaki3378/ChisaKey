package com.padkeyext.ime

import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.pinyin.PinyinSegmenter
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.pinyin.ShuangpinScheme
import kotlin.math.abs

enum class TouchPosture {
    PHONE_PORTRAIT,
    TABLET_FULL,
    TABLET_SPLIT_LEFT,
    TABLET_SPLIT_RIGHT,
    FLOATING
}

/**
 * Pure-Kotlin implementation of the three industrial soft-keyboard touch guardrails:
 * 1. **0.25 Core Exemption (Skipping Unambiguous Cases, SUC)**:
 *    If the centroid-adjusted tap lands within `|nx| < 0.25 && |ny| < 0.25` of key `k`'s center,
 *    ALWAYS return `k` untouched (protects names, URLs, abbreviations, and OOV tokens).
 * 2. **Posture-Separated Centroid Offset Learning**:
 *    Tracks a local sliding mean offset `(meanX, meanY)` per grip posture (max 400 recent taps,
 *    clamped to `±0.18` key-width, zero text stored) without overfitting covariance matrices.
 * 3. **First-Order Horizontal Neighbor Filtering**:
 *    Only when an ambiguous edge hit (`|nx| >= 0.36`) occurs mid-word in Chinese Pinyin mode,
 *    evaluates the single physical neighbor on that exact edge (`left` if `nx < 0`, `right` if `nx > 0`)
 *    and swaps ONLY if the tapped key creates an invalid fragment that the edge neighbor repairs.
 */
class SoftTouchSpatialGuard(
    private val settingsProvider: () -> PadKeySettings = { AppPrefs.settings.value }
) {

    private class PostureStats {
        var meanX: Float = 0f
        var meanY: Float = 0f
        var count: Int = 0
    }

    private val lock = Any()
    private val postureStats = HashMap<TouchPosture, PostureStats>(5)

    fun resolveLetterTap(
        tappedChar: Char,
        tapX: Float,
        tapY: Float,
        keyWidthPx: Int,
        keyHeightPx: Int,
        posture: TouchPosture,
        composingRaw: String,
        isChinesePinyinMode: Boolean,
        enabled: Boolean = true
    ): Char {
        val lower = tappedChar.lowercaseChar()
        if (!enabled || keyWidthPx <= 0 || keyHeightPx <= 0 || lower !in 'a'..'z') {
            return tappedChar
        }

        // Normalized offset from key center in [-0.5, +0.5]
        val rawNx = ((tapX / keyWidthPx.toFloat()) - 0.5f).coerceIn(-0.5f, 0.5f)
        val rawNy = ((tapY / keyHeightPx.toFloat()) - 0.5f).coerceIn(-0.5f, 0.5f)

        val (adjNx, adjNy) = synchronized(lock) {
            val st = postureStats.getOrPut(posture) { PostureStats() }
            val ox = if (st.count >= MIN_SAMPLES_FOR_OFFSET) st.meanX else 0f
            val oy = if (st.count >= MIN_SAMPLES_FOR_OFFSET) st.meanY else 0f
            // Update local posture centroid only from plausible interior taps
            if (abs(rawNx) <= 0.42f && abs(rawNy) <= 0.42f) {
                if (st.count < 25) {
                    st.count++
                    val w = 1f / st.count
                    st.meanX = (st.meanX * (1f - w) + rawNx * w).coerceIn(-MAX_OFFSET_CLAMP, MAX_OFFSET_CLAMP)
                    st.meanY = (st.meanY * (1f - w) + rawNy * w).coerceIn(-MAX_OFFSET_CLAMP, MAX_OFFSET_CLAMP)
                } else {
                    st.count = (st.count + 1).coerceAtMost(400)
                    st.meanX = (st.meanX * (1f - OFFSET_EMA_ALPHA) + rawNx * OFFSET_EMA_ALPHA)
                        .coerceIn(-MAX_OFFSET_CLAMP, MAX_OFFSET_CLAMP)
                    st.meanY = (st.meanY * (1f - OFFSET_EMA_ALPHA) + rawNy * OFFSET_EMA_ALPHA)
                        .coerceIn(-MAX_OFFSET_CLAMP, MAX_OFFSET_CLAMP)
                }
            }
            (rawNx - ox) to (rawNy - oy)
        }

        // Guardrail 1: 0.25 Core Exemption — unambiguous center tap is NEVER overridden
        if (abs(adjNx) < CORE_EXEMPTION_RADIUS && abs(adjNy) < CORE_EXEMPTION_RADIUS) {
            return tappedChar
        }

        // Guardrail 2: Word-initial, Shuangpin, URL/email & non-Chinese-pinyin exemption
        if (!isChinesePinyinMode ||
            composingRaw.isEmpty() ||
            composingRaw.startsWith("u") ||
            composingRaw.startsWith("v", ignoreCase = true) ||
            PinyinEngine.isUrlOrEmailRaw(composingRaw) ||
            settingsProvider().shuangpinScheme != ShuangpinScheme.OFF
        ) {
            return tappedChar
        }

        // Guardrail 3: First-order horizontal edge neighbor check (with split midline gap isolation)
        if (abs(adjNx) < EDGE_AMBIGUITY_THRESHOLD) {
            return tappedChar
        }

        val (leftNb, rightNb) = qwertyRowNeighbors[lower] ?: return tappedChar
        val edgeNeighbor = if (adjNx < 0f) leftNb else rightNb ?: return tappedChar
        if (edgeNeighbor == null) return tappedChar

        // Prevent rescuing across the wide center gap of a split keyboard
        if (posture == TouchPosture.TABLET_SPLIT_LEFT && adjNx > 0f && lower in "ytgb") {
            return tappedChar
        }
        if (posture == TouchPosture.TABLET_SPLIT_RIGHT && adjNx < 0f && lower in "tyhvn") {
            return tappedChar
        }

        val clean = composingRaw.lowercase().replace("'", "")
        if (clean.isEmpty() || clean.length >= 24) return tappedChar

        val withTapped = clean + lower
        val withNeighbor = clean + edgeNeighbor
        val segTapped = PinyinSegmenter.segment(withTapped)
        val segNeighbor = PinyinSegmenter.segment(withNeighbor)

        val tappedTailValid = PinyinSegmenter.isValidSyllable(segTapped.last()) ||
            PinyinSegmenter.isValidPrefix(segTapped.last())
        val neighborTailValid = PinyinSegmenter.isValidSyllable(segNeighbor.last()) ||
            PinyinSegmenter.isValidPrefix(segNeighbor.last())

        val invTapped = PinyinSegmenter.countInvalidFragments(segTapped)
        val invNeighbor = PinyinSegmenter.countInvalidFragments(segNeighbor)

        // Swap ONLY when the tapped edge letter produces an impossible fragment that the immediate edge neighbor cleanly fixes
        val shouldRescue = (!tappedTailValid && neighborTailValid && invNeighbor <= invTapped) ||
            (invTapped > invNeighbor && neighborTailValid && !PinyinSegmenter.isValidMixedSegmentation(segTapped))

        return if (shouldRescue) {
            if (tappedChar.isUpperCase()) edgeNeighbor.uppercaseChar() else edgeNeighbor
        } else {
            tappedChar
        }
    }

    fun currentCentroidOffset(posture: TouchPosture): Pair<Float, Float> = synchronized(lock) {
        val st = postureStats[posture] ?: return 0f to 0f
        if (st.count < MIN_SAMPLES_FOR_OFFSET) 0f to 0f else st.meanX to st.meanY
    }

    fun reset() = synchronized(lock) {
        postureStats.clear()
    }

    companion object {
        private const val CORE_EXEMPTION_RADIUS = 0.25f
        private const val EDGE_AMBIGUITY_THRESHOLD = 0.36f
        private const val MAX_OFFSET_CLAMP = 0.18f
        private const val OFFSET_EMA_ALPHA = 0.04f
        private const val MIN_SAMPLES_FOR_OFFSET = 12

        private val qwertyRowNeighbors: Map<Char, Pair<Char?, Char?>> = mapOf(
            // Row 1: Q W E R T Y U I O P
            'q' to (null to 'w'), 'w' to ('q' to 'e'), 'e' to ('w' to 'r'),
            'r' to ('e' to 't'), 't' to ('r' to 'y'), 'y' to ('t' to 'u'),
            'u' to ('y' to 'i'), 'i' to ('u' to 'o'), 'o' to ('i' to 'p'),
            'p' to ('o' to null),
            // Row 2: A S D F G H J K L
            'a' to (null to 's'), 's' to ('a' to 'd'), 'd' to ('s' to 'f'),
            'f' to ('d' to 'g'), 'g' to ('f' to 'h'), 'h' to ('g' to 'j'),
            'j' to ('h' to 'k'), 'k' to ('j' to 'l'), 'l' to ('k' to null),
            // Row 3: Z X C V B N M
            'z' to (null to 'x'), 'x' to ('z' to 'c'), 'c' to ('x' to 'v'),
            'v' to ('c' to 'b'), 'b' to ('v' to 'n'), 'n' to ('b' to 'm'),
            'm' to ('n' to null)
        )
    }
}
