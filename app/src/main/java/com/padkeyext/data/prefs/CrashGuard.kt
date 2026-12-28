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
    private const val MAX_EVENT_RING_SIZE = 80

    private val eventLock = Any()
    private val eventRing = ArrayDeque<String>(MAX_EVENT_RING_SIZE)
    private val eventTimeFmt = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    }

    /**
     * Records a privacy-safe internal state event into the in-memory ring buffer (last 80 events).
     * NEVER pass user input text, composing pinyin, candidates, or clipboard contents here.
     */
    fun logEvent(tag: String, detail: String = "") {
        val ts = eventTimeFmt.get()?.format(Date()) ?: "00:00:00.000"
        val entry = if (detail.isEmpty()) "$ts [$tag]" else "$ts [$tag] $detail"
        synchronized(eventLock) {
            if (eventRing.size >= MAX_EVENT_RING_SIZE) {
                eventRing.removeFirst()
            }
            eventRing.addLast(entry)
        }
    }

    fun getRecentEvents(): List<String> = synchronized(eventLock) {
        eventRing.toList()
    }

    fun clearEvents() {
        synchronized(eventLock) {
            eventRing.clear()
        }
    }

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

        val recentEvents = getRecentEvents()
        val report = buildString {
            appendLine("=== ChisaKey Crash Report ===")
            appendLine("Time: $ts")
            appendLine("Version: $verName")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT}, ${Build.DISPLAY})")
            appendLine("Thread: ${thread.name}")
            appendLine("Streak: $nextStreak")
            if (recentEvents.isNotEmpty()) {
                appendLine()
                appendLine("--- Recent Events (last ${recentEvents.size}, privacy-safe) ---")
                recentEvents.forEach { appendLine(it) }
            }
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
        val pkgInfo = runCatching {
            appCtx.packageManager.getPackageInfo(appCtx.packageName, 0)
        }.getOrNull()
        val verName = pkgInfo?.versionName ?: "?"
        val verCode = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pkgInfo?.longVersionCode ?: -1L
            else @Suppress("DEPRECATION") (pkgInfo?.versionCode?.toLong() ?: -1L)
        }.getOrDefault(-1L)
        val s = AppPrefs.settings.value
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

        val cfg = runCatching { appCtx.resources.configuration }.getOrNull()
        val dm = runCatching { appCtx.resources.displayMetrics }.getOrNull()
        val orient = when (cfg?.orientation) {
            android.content.res.Configuration.ORIENTATION_LANDSCAPE -> "landscape"
            android.content.res.Configuration.ORIENTATION_PORTRAIT -> "portrait"
            else -> "unknown"
        }
        val displaySummary = if (cfg != null && dm != null) {
            "${cfg.screenWidthDp}x${cfg.screenHeightDp}dp (density=${"%.2f".format(Locale.US, dm.density)}, orient=$orient)"
        } else "unknown"

        val rt = Runtime.getRuntime()
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
        val maxMb = rt.maxMemory() / (1024 * 1024)

        val canDrawOverlays = runCatching { android.provider.Settings.canDrawOverlays(appCtx) }.getOrDefault(false)
        val isDefaultIme = runCatching {
            val cur = android.provider.Settings.Secure.getString(
                appCtx.contentResolver,
                android.provider.Settings.Secure.DEFAULT_INPUT_METHOD
            ).orEmpty()
            cur.startsWith(appCtx.packageName)
        }.getOrDefault(false)
        val sysHapticEnabled = runCatching {
            @Suppress("DEPRECATION")
            android.provider.Settings.System.getInt(
                appCtx.contentResolver,
                android.provider.Settings.System.HAPTIC_FEEDBACK_ENABLED,
                -1
            )
        }.getOrDefault(-1)
        val vibSummary = runCatching {
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                appCtx.getSystemService(android.os.VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                appCtx.getSystemService(android.os.Vibrator::class.java)
            }
            if (vib == null) "none"
            else "hasVib=${vib.hasVibrator()}, hasAmp=${if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) vib.hasAmplitudeControl() else false}"
        }.getOrDefault("err")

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

        val isVivo = com.padkeyext.ime.SoftHapticFeedback.isVivoOriginOs
        val compatEff = s.softHapticCompatChannel || isVivo
        val dictsSummary = runCatching {
            "pinyin=${com.padkeyext.data.pinyin.PinyinDictIndex.loadedCount.value}, " +
                "radical=${com.padkeyext.data.symbol.RadicalDictIndex.loadedCount.value}, " +
                "jp=${com.padkeyext.data.japanese.JapaneseDictIndex.loadedCount.value}, " +
                "extPacks=${s.enabledExtDictPacks.size}"
        }.getOrDefault("err")

        val lastCrash = readLastCrashLog(appCtx)
        val recentEvents = getRecentEvents()
        return buildString {
            appendLine("=== ChisaKey Diagnostic Report (Privacy-Safe) ===")
            appendLine("Time: $ts")
            appendLine("App: v$verName (code=$verCode), SafeMode=$safeModeActive")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.BRAND} ${Build.MODEL} (vivoOriginOs=$isVivo)")
            appendLine("OS: Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) / ${Build.DISPLAY}")
            appendLine("Display: $displaySummary")
            appendLine("Memory: heap=${usedMb}MB / max=${maxMb}MB")
            appendLine("System: overlay=$canDrawOverlays, isDefaultIme=$isDefaultIme, sysHaptic=$sysHapticEnabled, vibrator=($vibSummary)")
            val land = s.softProfile(isLandscape = true)
            val port = s.softProfile(isLandscape = false)
            appendLine("InputSettings: layout=${land.chineseKeyLayout.id}/${port.chineseKeyLayout.id}, shuangpin=${s.shuangpinScheme.id}, fuzzy=${s.fuzzyRetroflex}/${s.fuzzyNasal}/${s.fuzzyInitialNLFR}, pred(s/h)=${s.effectiveNextWordPrediction(true)}/${s.effectiveNextWordPrediction(false)}, del(s/h)=${s.effectivePostDeleteMode(true).name}/${s.effectivePostDeleteMode(false).name}")
            appendLine("SoftKbSettings: theme=${s.kbThemeId}, haptic=${s.enableSoftHapticFeedback}/${s.softHapticStrength.name}/compat=${s.softHapticCompatChannel}(eff=$compatEff), cursorGlide=${s.cursorGlideMode.name}(${s.cursorGlideTriggerDp}dp), landChin=${land.bottomChinEnabled}(${land.bottomChinHeightDp}dp,pad=${land.bottomChinHorizontalPaddingDp}dp), portChin=${port.bottomChinEnabled}(${port.bottomChinHeightDp}dp,pad=${port.bottomChinHorizontalPaddingDp}dp), landSplit=${land.splitEnabled}(${land.splitHalfPercent}%), portSplit=${port.splitEnabled}(${port.splitHalfPercent}%)")
            appendLine("HwSettings: policy=${s.hwSoftKeyboardPolicy.name}, ignoreHw=${s.forceSoftKeyboardIgnoreHw}, barScale=${s.hwCandidateBarScalePercent}%")
            appendLine("CloudPinyin: enabled=${s.enableCloudPinyin}, provider=${s.cloudPinyinProvider.id}, ${com.padkeyext.data.pinyin.CloudPinyinClient.diagnosticSummary()}")
            appendLine("Dicts: $dictsSummary")
            appendLine("AlphaInputDevices: ${devicesSummary.ifEmpty { "none" }}")
            if (lastCrash != null) {
                appendLine()
                appendLine("--- Last Crash ---")
                appendLine(lastCrash)
            } else {
                appendLine("LastCrash: none")
            }
            if (recentEvents.isNotEmpty()) {
                appendLine()
                appendLine("--- Recent Events (latest first, ${recentEvents.size}, privacy-safe) ---")
                recentEvents.asReversed().forEach { appendLine(it) }
            } else {
                appendLine("RecentEvents: none")
            }
        }
    }
}
