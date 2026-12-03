package com.padkeyext.ime

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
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
 * Cross-OEM graded linear-motor haptic feedback for IME windows:
 *
 * - Primary path (`LIGHT` / `STANDARD`) routes through `View.performHapticFeedback(...)` inside the
 *   trusted IME window (automatically tagged `USAGE_IME` by Android 13–16 so it is NEVER dropped as
 *   background vibration!), while deliberately replacing `KEYBOARD_TAP` (constant=3, silently muted
 *   by vivo OriginOS 7) with `VIRTUAL_KEY` (constant=1, proven across OriginOS / HyperOS / MagicOS).
 * - `STRONG` uses `Vibrator` with explicit `VibrationAttributes.USAGE_TOUCH` (API 33+) /
 *   `AudioAttributes.USAGE_ASSISTANCE_SONIFICATION` (API 26–32) so Android 13+ never drops it as
 *   `USAGE_UNKNOWN`, falling back cleanly to `performHapticFeedback(LONG_PRESS)`.
 */
object SoftHapticFeedback {

    private val isVivoOriginOs: Boolean by lazy {
        val m = (Build.MANUFACTURER ?: "").lowercase()
        val b = (Build.BRAND ?: "").lowercase()
        m.contains("vivo") || b.contains("vivo") || b.contains("iqoo")
    }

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

        // STRONG mode: explicit USAGE_TOUCH vibration effect (never USAGE_UNKNOWN!)
        if (strength == SoftHapticStrength.STRONG && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val vib = resolveVibrator(view.context)
            if (vib != null) {
                val (durationMs, amp) = when (kind) {
                    SoftHapticKind.CHAR_TAP -> 14L to 195
                    SoftHapticKind.BACKSPACE_OR_FN -> 19L to 235
                    SoftHapticKind.LONG_PRESS_OR_FLICK -> 24L to 255
                    SoftHapticKind.GLIDE_STEP -> 8L to 120
                    SoftHapticKind.CANDIDATE_COMMIT -> 12L to 175
                }
                val ok = runCatching {
                    val effectiveAmp = if (vib.hasAmplitudeControl()) amp else VibrationEffect.DEFAULT_AMPLITUDE
                    val effect = VibrationEffect.createOneShot(durationMs, effectiveAmp)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val attrs = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)
                        vib.vibrate(effect, attrs)
                    } else {
                        @Suppress("DEPRECATION")
                        val audioAttrs = AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                        @Suppress("DEPRECATION")
                        vib.vibrate(effect, audioAttrs)
                    }
                    true
                }.getOrDefault(false)
                if (ok) return
            }
        }

        // Window-level IME haptic feedback: NEVER use KEYBOARD_TAP (muted on vivo OriginOS 7)!
        val constant = when (kind) {
            SoftHapticKind.CHAR_TAP -> when (strength) {
                SoftHapticStrength.LIGHT -> if (isVivoOriginOs) HapticFeedbackConstants.VIRTUAL_KEY else HapticFeedbackConstants.CLOCK_TICK
                SoftHapticStrength.STANDARD -> HapticFeedbackConstants.VIRTUAL_KEY
                SoftHapticStrength.STRONG -> HapticFeedbackConstants.VIRTUAL_KEY
            }
            SoftHapticKind.BACKSPACE_OR_FN -> when (strength) {
                SoftHapticStrength.LIGHT -> HapticFeedbackConstants.VIRTUAL_KEY
                SoftHapticStrength.STANDARD -> if (isVivoOriginOs) HapticFeedbackConstants.VIRTUAL_KEY else HapticFeedbackConstants.CONTEXT_CLICK
                SoftHapticStrength.STRONG -> HapticFeedbackConstants.LONG_PRESS
            }
            SoftHapticKind.LONG_PRESS_OR_FLICK -> when (strength) {
                SoftHapticStrength.LIGHT -> HapticFeedbackConstants.VIRTUAL_KEY
                SoftHapticStrength.STANDARD -> HapticFeedbackConstants.LONG_PRESS
                SoftHapticStrength.STRONG -> HapticFeedbackConstants.LONG_PRESS
            }
            SoftHapticKind.GLIDE_STEP -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 && !isVivoOriginOs) {
                    when (strength) {
                        SoftHapticStrength.LIGHT -> HapticFeedbackConstants.CLOCK_TICK
                        SoftHapticStrength.STANDARD -> HapticFeedbackConstants.TEXT_HANDLE_MOVE
                        SoftHapticStrength.STRONG -> HapticFeedbackConstants.VIRTUAL_KEY
                    }
                } else {
                    HapticFeedbackConstants.CLOCK_TICK
                }
            }
            SoftHapticKind.CANDIDATE_COMMIT -> when (strength) {
                SoftHapticStrength.LIGHT -> if (isVivoOriginOs) HapticFeedbackConstants.VIRTUAL_KEY else HapticFeedbackConstants.CLOCK_TICK
                SoftHapticStrength.STANDARD -> HapticFeedbackConstants.VIRTUAL_KEY
                SoftHapticStrength.STRONG -> HapticFeedbackConstants.VIRTUAL_KEY
            }
        }

        val performed = view.performHapticFeedback(
            constant,
            HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING
        )
        if (!performed && constant != HapticFeedbackConstants.VIRTUAL_KEY) {
            view.performHapticFeedback(
                HapticFeedbackConstants.VIRTUAL_KEY,
                HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING
            )
        }
    }
}
