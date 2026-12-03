package com.padkeyext.data.prefs

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local zero-network crash recorder & automatic Safe-Mode recovery guard.
 *
 * - Captures uncaught exceptions into `filesDir/last_crash.txt` so remote users can copy/share
 *   exact stack traces in 1 tap.
 * - Tracks rapid consecutive crashes (2+ crashes within 15s) and automatically triggers Safe Mode
 *   on next launch (temporarily disables heavy extension dict packs that can OOM mobile devices)
 *   so ChisaKey NEVER gets stuck in an unrecoverable boot crash loop!
 */
object CrashGuard {

    private const val TAG = "ChisaCrashGuard"
    private const val FILE_LAST_CRASH = "last_crash.txt"
    private const val PREF_CRASH = "chisakey_crash_guard"
    private const val KEY_LAST_CRASH_MS = "last_crash_ms"
    private const val KEY_CRASH_STREAK = "crash_streak"
    private const val KEY_SAFE_MODE_NOTICE = "safe_mode_notice"
    private const val RAPID_CRASH_WINDOW_MS = 15_000L

    @Volatile
    private var installed = false

    @Volatile
    private var appFilesDir: File? = null

    @Volatile
    var safeModeActive: Boolean = false
        private set

    fun install(context: Context) {
        if (installed) return
        synchronized(this) {
            if (installed) return
            val appCtx = context.applicationContext
            appFilesDir = appCtx.filesDir

            val sp = runCatching {
                appCtx.getSharedPreferences(PREF_CRASH, Context.MODE_PRIVATE)
            }.getOrNull()

            if (sp != null) {
                val lastMs = sp.getLong(KEY_LAST_CRASH_MS, 0L)
                val streak = sp.getInt(KEY_CRASH_STREAK, 0)
                val now = System.currentTimeMillis()
                if (streak >= 2 && (now - lastMs) <= 60_000L) {
                    safeModeActive = true
                    sp.edit()
                        .putInt(KEY_CRASH_STREAK, 0)
                        .putBoolean(KEY_SAFE_MODE_NOTICE, true)
                        .apply()
                    // Auto-recover from OOM/corrupted heavy extension packs
                    runCatching {
                        val mainSp = appCtx.getSharedPreferences("padkeyext_prefs", Context.MODE_PRIVATE)
                        mainSp.edit().putStringSet("enabled_ext_dict_packs", emptySet()).apply()
                    }
                    Log.w(TAG, "Safe Mode activated after repeated crashes ($streak); disabled heavy ext packs")
                } else if (streak > 0 && (now - lastMs) > 60_000L) {
                    sp.edit().putInt(KEY_CRASH_STREAK, 0).apply()
                }
            }

            val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                try {
                    recordCrashSync(appCtx, thread, throwable)
                } catch (_: Throwable) {
                }
                prevHandler?.uncaughtException(thread, throwable)
            }
            installed = true
        }
    }

    private fun recordCrashSync(context: Context, thread: Thread, throwable: Throwable) {
        val now = System.currentTimeMillis()
        val sp = context.getSharedPreferences(PREF_CRASH, Context.MODE_PRIVATE)
        val prevMs = sp.getLong(KEY_LAST_CRASH_MS, 0L)
        val prevStreak = sp.getInt(KEY_CRASH_STREAK, 0)
        val nextStreak = if ((now - prevMs) <= RAPID_CRASH_WINDOW_MS) prevStreak + 1 else 1
        sp.edit()
            .putLong(KEY_LAST_CRASH_MS, now)
            .putInt(KEY_CRASH_STREAK, nextStreak)
            .commit()

        val verName = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
        }.getOrDefault("?")
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(now))
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))

        val report = buildString {
            appendLine("=== ChisaKey Crash Report ===")
            appendLine("Time: $ts")
            appendLine("Version: $verName")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT}, ${Build.DISPLAY})")
            appendLine("Thread: ${thread.name}")
            appendLine("Streak: $nextStreak")
            appendLine()
            append(sw.toString().take(8000))
        }
        val file = File(context.filesDir, FILE_LAST_CRASH)
        file.writeText(report, Charsets.UTF_8)
    }

    fun readLastCrashLog(context: Context): String? {
        val dir = appFilesDir ?: context.applicationContext.filesDir
        val file = File(dir, FILE_LAST_CRASH)
        if (!file.exists() || file.length() <= 0L) return null
        return runCatching { file.readText(Charsets.UTF_8).trim().ifEmpty { null } }.getOrNull()
    }

    fun clearLastCrashLog(context: Context) {
        val dir = appFilesDir ?: context.applicationContext.filesDir
        runCatching { File(dir, FILE_LAST_CRASH).delete() }
        runCatching {
            context.applicationContext.getSharedPreferences(PREF_CRASH, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_CRASH_STREAK, 0)
                .putBoolean(KEY_SAFE_MODE_NOTICE, false)
                .apply()
        }
        safeModeActive = false
    }

    fun consumeSafeModeNotice(context: Context): Boolean {
        val sp = runCatching {
            context.applicationContext.getSharedPreferences(PREF_CRASH, Context.MODE_PRIVATE)
        }.getOrNull() ?: return false
        val pending = sp.getBoolean(KEY_SAFE_MODE_NOTICE, false)
        if (pending) {
            sp.edit().putBoolean(KEY_SAFE_MODE_NOTICE, false).apply()
        }
        return pending
    }

    /**
     * Builds a complete, privacy-safe manual diagnostic report (device, Android/ROM info,
     * active IME settings, attached InputDevice summary, and last crash stack trace if any)
     * so users can copy & share it manually anytime in 1 tap.
     */
    fun buildDiagnosticReport(context: Context): String {
        val appCtx = context.applicationContext
        val verName = runCatching {
            appCtx.packageManager.getPackageInfo(appCtx.packageName, 0).versionName ?: "?"
        }.getOrDefault("?")
        val s = AppPrefs.settings.value
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val devicesSummary = runCatching {
            val im = appCtx.getSystemService(android.hardware.input.InputManager::class.java)
            im?.inputDeviceIds?.toList()?.mapNotNull { id ->
                val d = android.view.InputDevice.getDevice(id) ?: return@mapNotNull null
                if (d.keyboardType == android.view.InputDevice.KEYBOARD_TYPE_ALPHABETIC) {
                    val ext = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) d.isExternal else null
                    "${d.name} (virtual=${d.isVirtual}, ext=$ext, src=0x${d.sources.toString(16)})"
                } else null
            }?.joinToString("; ").orEmpty()
        }.getOrDefault("err")
        val lastCrash = readLastCrashLog(appCtx)
        return buildString {
            appendLine("=== ChisaKey Diagnostic Report ===")
            appendLine("Time: $ts")
            appendLine("Version: v$verName")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.BRAND} ${Build.MODEL}")
            appendLine("OS: Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) / ${Build.DISPLAY}")
            appendLine("Settings: layout=${s.effectiveChineseKeyLayout().id}, haptic=${s.enableSoftHapticFeedback}/${s.softHapticStrength.name}, hwPolicy=${s.hwSoftKeyboardPolicy.name}, ignoreHw=${s.forceSoftKeyboardIgnoreHw}, extPacks=${s.enabledExtDictPacks.size}")
            appendLine("AlphaInputDevices: ${devicesSummary.ifEmpty { "none" }}")
            appendLine("SafeMode: $safeModeActive")
            if (lastCrash != null) {
                appendLine()
                appendLine("--- Last Crash ---")
                append(lastCrash)
            } else {
                appendLine("LastCrash: none")
            }
        }
    }
}
