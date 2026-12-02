package com.padkeyext.ime

import android.os.Build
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
 * Zero-permission graded haptic feedback tuned for linear resonant actuators (X-axis linear motors):
 * differentiates character taps, firmer backspace/fn presses, crisp long-press/flick triggers,
 * and ultra-subtle cursor/selection/swipe-delete detents.
 */
object SoftHapticFeedback {

    fun perform(view: View, kind: SoftHapticKind) {
        val settings = AppPrefs.settings.value
        if (!settings.enableSoftHapticFeedback) return
        val strength = settings.softHapticStrength
        val constant = when (kind) {
            SoftHapticKind.CHAR_TAP -> when (strength) {
                SoftHapticStrength.LIGHT -> HapticFeedbackConstants.CLOCK_TICK
                SoftHapticStrength.STANDARD -> HapticFeedbackConstants.KEYBOARD_TAP
                SoftHapticStrength.STRONG -> HapticFeedbackConstants.VIRTUAL_KEY
            }
            SoftHapticKind.BACKSPACE_OR_FN -> when (strength) {
                SoftHapticStrength.LIGHT -> HapticFeedbackConstants.KEYBOARD_TAP
                SoftHapticStrength.STANDARD -> HapticFeedbackConstants.VIRTUAL_KEY
                SoftHapticStrength.STRONG -> HapticFeedbackConstants.CONTEXT_CLICK
            }
            SoftHapticKind.LONG_PRESS_OR_FLICK -> when (strength) {
                SoftHapticStrength.LIGHT -> HapticFeedbackConstants.VIRTUAL_KEY
                SoftHapticStrength.STANDARD -> HapticFeedbackConstants.LONG_PRESS
                SoftHapticStrength.STRONG -> HapticFeedbackConstants.LONG_PRESS
            }
            SoftHapticKind.GLIDE_STEP -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    when (strength) {
                        SoftHapticStrength.LIGHT -> HapticFeedbackConstants.CLOCK_TICK
                        SoftHapticStrength.STANDARD -> HapticFeedbackConstants.TEXT_HANDLE_MOVE
                        SoftHapticStrength.STRONG -> HapticFeedbackConstants.KEYBOARD_TAP
                    }
                } else {
                    HapticFeedbackConstants.CLOCK_TICK
                }
            }
            SoftHapticKind.CANDIDATE_COMMIT -> when (strength) {
                SoftHapticStrength.LIGHT -> HapticFeedbackConstants.CLOCK_TICK
                SoftHapticStrength.STANDARD -> HapticFeedbackConstants.KEYBOARD_TAP
                SoftHapticStrength.STRONG -> HapticFeedbackConstants.VIRTUAL_KEY
            }
        }
        view.performHapticFeedback(constant)
    }
}
