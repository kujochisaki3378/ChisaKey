package com.padkeyext.data.prefs

import android.os.Build

/**
 * Lightweight device / OEM ROM compatibility checks shared across `data/`, `ime/`, and `ui/`.
 *
 * Kept in `data/prefs` so lower-layer diagnostics ([CrashGuard]) and IME haptics
 * (`SoftHapticFeedback`) can share the same ROM detection without reversing layer dependencies.
 */
object DeviceRomCompat {

    /**
     * True on vivo / iQOO devices (OriginOS), where IME windows require the compatible
     * haptic channel (`CONTEXT_CLICK` / `LONG_PRESS`).
     */
    val isVivoOriginOs: Boolean by lazy {
        val m = (Build.MANUFACTURER ?: "").lowercase()
        val b = (Build.BRAND ?: "").lowercase()
        m.contains("vivo") || b.contains("vivo") || b.contains("iqoo")
    }
}
