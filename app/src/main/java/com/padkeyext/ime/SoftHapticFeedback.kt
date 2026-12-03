package com.padkeyext.ime

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.SoftHapticStrength

enum class SoftHapticKind {
    CHAR_TAP,
    BACKSPACE_OR_FN,
    LONG_PRESS_OR_FLICK,
    GLIDE_STEP,
    CANDIDATE_COMMIT
}

/**
 * Cross-OEM graded linear-motor haptic feedback:
 *
 * Uses `VibrationEffect.createOneShot` via `VibratorManager`/`Vibrator` (normal `VIBRATE` permission,
 * zero runtime prompt) so character taps vibrate reliably on ALL OEMs — including vivo OriginOS 7
 * (which silently suppresses `HapticFeedbackConstants.KEYBOARD_TAP` while vibrating `VIRTUAL_KEY`),
 * Xiaomi HyperOS, and Honor MagicOS — with millisecond-level differentiation across key types.
 */
object SoftHapticFeedback {

    @Volatile
    private var cachedVibrator: Vibrator? = null

    @Volatile
    private var vibratorResolved = false

    private fun resolveVibrator(context: Context): Vibrator? {
        if (vibratorResolved) return cachedVibrator
        synchronized(this) {
            if (vibratorResolved) return cachedVibrator
            cachedVibrator = runCatching {
                val appCtx = context.applicationContext
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    appCtx.getSystemService(VibratorManager::class.java)?.defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    appCtx.getSystemService(Vibrator::class.java)
                }?.takeIf { it.hasVibrator() }
            }.getOrNull()
            vibratorResolved = true
            return cachedVibrator
        }
    }

    fun perform(view: View, kind: SoftHapticKind) {
        val settings = AppPrefs.settings.value
        if (!settings.enableSoftHapticFeedback) return
        val strength = settings.softHapticStrength

        val vib = resolveVibrator(view.context)
        if (vib != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val (durationMs, amp) = when (kind) {
                SoftHapticKind.CHAR_TAP -> when (strength) {
                    SoftHapticStrength.LIGHT -> 6L to 75
                    SoftHapticStrength.STANDARD -> 10L to 125
                    SoftHapticStrength.STRONG -> 16L to 195
                }
                SoftHapticKind.BACKSPACE_OR_FN -> when (strength) {
                    SoftHapticStrength.LIGHT -> 9L to 105
                    SoftHapticStrength.STANDARD -> 14L to 165
                    SoftHapticStrength.STRONG -> 21L to 235
                }
                SoftHapticKind.LONG_PRESS_OR_FLICK -> when (strength) {
                    SoftHapticStrength.LIGHT -> 12L to 130
                    SoftHapticStrength.STANDARD -> 18L to 195
                    SoftHapticStrength.STRONG -> 26L to 255
                }
                SoftHapticKind.GLIDE_STEP -> when (strength) {
                    SoftHapticStrength.LIGHT -> 4L to 55
                    SoftHapticStrength.STANDARD -> 6L to 85
                    SoftHapticStrength.STRONG -> 10L to 135
                }
                SoftHapticKind.CANDIDATE_COMMIT -> when (strength) {
                    SoftHapticStrength.LIGHT -> 5L to 65
                    SoftHapticStrength.STANDARD -> 9L to 110
                    SoftHapticStrength.STRONG -> 14L to 175
                }
            }
            val vibrated = runCatching {
                val effectiveAmp = if (vib.hasAmplitudeControl()) amp else VibrationEffect.DEFAULT_AMPLITUDE
                vib.vibrate(VibrationEffect.createOneShot(durationMs, effectiveAmp))
                true
            }.getOrDefault(false)
            if (vibrated) return
        }

        // Fallback if vibrator is unavailable: use VIRTUAL_KEY (honored on OriginOS/MagicOS/HyperOS)
        val constant = when (kind) {
            SoftHapticKind.LONG_PRESS_OR_FLICK -> HapticFeedbackConstants.LONG_PRESS
            SoftHapticKind.GLIDE_STEP -> HapticFeedbackConstants.CLOCK_TICK
            else -> HapticFeedbackConstants.VIRTUAL_KEY
        }
        @Suppress("DEPRECATION")
        view.performHapticFeedback(
            constant,
            HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING or HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
        )
    }
}
