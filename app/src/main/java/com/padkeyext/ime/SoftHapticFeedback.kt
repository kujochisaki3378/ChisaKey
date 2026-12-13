package com.padkeyext.ime

import android.annotation.SuppressLint
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.CrashGuard
import com.padkeyext.data.prefs.SoftHapticStrength

enum class SoftHapticKind {
    CHAR_TAP,
    BACKSPACE_OR_FN,
    LONG_PRESS_OR_FLICK,
    GLIDE_STEP,
    CANDIDATE_COMMIT
}

/**
 * Cross-OEM graded linear-motor haptic feedback for IME windows.
 *
 * All three strength levels (`LIGHT` / `STANDARD` / `STRONG`) route exclusively through
 * `View.performHapticFeedback(..., FLAG_IGNORE_VIEW_SETTING)` inside the trusted IME window
 * (zero `Vibrator.vibrate()` calls, which Android 17 / OriginOS 7 silently drops for IMEs).
 *
 * - On vivo / iQOO (OriginOS 7 / Android 17), real-device testing confirmed `KEYBOARD_TAP (3)` and
 *   `VIRTUAL_KEY (1)` are silently swallowed, whereas `CONTEXT_CLICK (6)` and `LONG_PRESS (0)`
 *   reliably fire. vivo / iQOO therefore defaults to the compatible channel (`CONTEXT_CLICK` /
 *   `LONG_PRESS`), and other custom ROMs can opt into the same channel via Settings.
 */
object SoftHapticFeedback {

    val isVivoOriginOs: Boolean by lazy {
        val m = (Build.MANUFACTURER ?: "").lowercase()
        val b = (Build.BRAND ?: "").lowercase()
        m.contains("vivo") || b.contains("vivo") || b.contains("iqoo")
    }

    @Volatile
    private var lastLoggedSignature: String? = null

    // TEXT_HANDLE_MOVE is API 27 while minSdk is 26; the runtime guard below uses the injected
    // sdkInt parameter instead of a literal Build.VERSION.SDK_INT check, so lint cannot verify
    // the guard itself and reports InlinedApi. The constants are inlined safely at runtime.
    @SuppressLint("InlinedApi")
    internal fun resolveConstant(
        kind: SoftHapticKind,
        strength: SoftHapticStrength,
        useCompatChannel: Boolean,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): Int {
        if (useCompatChannel) {
            return when (kind) {
                SoftHapticKind.CHAR_TAP -> when (strength) {
                    SoftHapticStrength.LIGHT -> HapticFeedbackConstants.CONTEXT_CLICK
                    SoftHapticStrength.STANDARD -> HapticFeedbackConstants.CONTEXT_CLICK
                    SoftHapticStrength.STRONG -> HapticFeedbackConstants.LONG_PRESS
                }
                SoftHapticKind.BACKSPACE_OR_FN -> when (strength) {
                    SoftHapticStrength.LIGHT -> HapticFeedbackConstants.CONTEXT_CLICK
                    SoftHapticStrength.STANDARD -> HapticFeedbackConstants.CONTEXT_CLICK
                    SoftHapticStrength.STRONG -> HapticFeedbackConstants.LONG_PRESS
                }
                SoftHapticKind.LONG_PRESS_OR_FLICK -> when (strength) {
                    SoftHapticStrength.LIGHT -> HapticFeedbackConstants.CONTEXT_CLICK
                    SoftHapticStrength.STANDARD -> HapticFeedbackConstants.LONG_PRESS
                    SoftHapticStrength.STRONG -> HapticFeedbackConstants.LONG_PRESS
                }
                SoftHapticKind.GLIDE_STEP -> HapticFeedbackConstants.CONTEXT_CLICK
                SoftHapticKind.CANDIDATE_COMMIT -> when (strength) {
                    SoftHapticStrength.LIGHT -> HapticFeedbackConstants.CONTEXT_CLICK
                    SoftHapticStrength.STANDARD -> HapticFeedbackConstants.CONTEXT_CLICK
                    SoftHapticStrength.STRONG -> HapticFeedbackConstants.LONG_PRESS
                }
            }
        }

        // Regular Android / HyperOS monotonic intensity ordering:
        // TEXT_HANDLE_MOVE / CLOCK_TICK (lightest) < CONTEXT_CLICK (crisp light) < VIRTUAL_KEY (medium) < LONG_PRESS (strong)
        return when (kind) {
            SoftHapticKind.CHAR_TAP -> when (strength) {
                SoftHapticStrength.LIGHT -> HapticFeedbackConstants.CLOCK_TICK
                SoftHapticStrength.STANDARD -> HapticFeedbackConstants.VIRTUAL_KEY
                SoftHapticStrength.STRONG -> HapticFeedbackConstants.LONG_PRESS
            }
            SoftHapticKind.BACKSPACE_OR_FN -> when (strength) {
                SoftHapticStrength.LIGHT -> HapticFeedbackConstants.CONTEXT_CLICK
                SoftHapticStrength.STANDARD -> HapticFeedbackConstants.VIRTUAL_KEY
                SoftHapticStrength.STRONG -> HapticFeedbackConstants.LONG_PRESS
            }
            SoftHapticKind.LONG_PRESS_OR_FLICK -> when (strength) {
                SoftHapticStrength.LIGHT -> HapticFeedbackConstants.CONTEXT_CLICK
                SoftHapticStrength.STANDARD -> HapticFeedbackConstants.LONG_PRESS
                SoftHapticStrength.STRONG -> HapticFeedbackConstants.LONG_PRESS
            }
            SoftHapticKind.GLIDE_STEP -> when (strength) {
                SoftHapticStrength.LIGHT -> {
                    if (sdkInt >= Build.VERSION_CODES.O_MR1) HapticFeedbackConstants.TEXT_HANDLE_MOVE
                    else HapticFeedbackConstants.CLOCK_TICK
                }
                SoftHapticStrength.STANDARD -> HapticFeedbackConstants.CLOCK_TICK
                SoftHapticStrength.STRONG -> HapticFeedbackConstants.VIRTUAL_KEY
            }
            SoftHapticKind.CANDIDATE_COMMIT -> when (strength) {
                SoftHapticStrength.LIGHT -> HapticFeedbackConstants.CLOCK_TICK
                SoftHapticStrength.STANDARD -> HapticFeedbackConstants.VIRTUAL_KEY
                SoftHapticStrength.STRONG -> HapticFeedbackConstants.LONG_PRESS
            }
        }
    }

    fun perform(view: View, kind: SoftHapticKind) {
        val settings = AppPrefs.settings.value
        if (!settings.enableSoftHapticFeedback) return
        // Per-kind gating: users can disable e.g. only CHAR_TAP or only the longer
        // LONG_PRESS_OR_FLICK cue while keeping the rest (SoftHapticKind is persisted by enum name).
        if (kind.name in settings.disabledSoftHapticKinds) return
        val strength = settings.softHapticStrength
        val useCompat = settings.softHapticCompatChannel || isVivoOriginOs
        val constant = resolveConstant(kind, strength, useCompat)

        var usedConstant = constant
        var performed = view.performHapticFeedback(
            constant,
            HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING
        )
        if (!performed && constant != HapticFeedbackConstants.CONTEXT_CLICK) {
            usedConstant = HapticFeedbackConstants.CONTEXT_CLICK
            performed = view.performHapticFeedback(
                HapticFeedbackConstants.CONTEXT_CLICK,
                HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING
            )
        }

        val sig = "${strength.name}/$useCompat/$usedConstant/$performed"
        if (sig != lastLoggedSignature) {
            lastLoggedSignature = sig
            CrashGuard.logEvent(
                "HAPTIC",
                "kind=${kind.name} str=${strength.name} compat=$useCompat const=$usedConstant ok=$performed"
            )
        }
    }
}
