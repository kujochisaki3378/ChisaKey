package com.padkeyext.data.pinyin

import android.util.Log
import com.padkeyext.data.prefs.CrashGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import javax.net.ssl.SSLException

enum class CloudPinyinHealth {
    IDLE,
    OK,
    DEGRADED
}

data class CloudPinyinStatus(
    val health: CloudPinyinHealth = CloudPinyinHealth.IDLE,
    val consecutiveFailures: Int = 0,
    val totalFailures: Int = 0,
    val totalSuccesses: Int = 0,
    val lastErrorReason: String = "",
    val lastAttemptAtMs: Long = 0L,
    val lastSuccessAtMs: Long = 0L,
    val lastFailureAtMs: Long = 0L
) {
    val isDegraded: Boolean
        get() = health == CloudPinyinHealth.DEGRADED
}

/**
 * Lightweight direct cloud pinyin client using Google China's Input Tools endpoint
 * (verified reachable directly in mainland China without proxy).
 *
 * Tracks lightweight connectivity state ([status]) with privacy-safe error reasons and
 * throttled state-transition logging / candidate-bar hints so repeated failures are visible
 * in Settings and diagnostic reports without spamming on every keystroke.
 */
object CloudPinyinClient {

    private const val TAG = "PadKeyExtCloud"
    private const val MAX_RESPONSE_BYTES = 64 * 1024
    private const val CACHE_CAPACITY = 256
    private const val ENDPOINT_BASE = "https://www.google.cn/inputtools/request"
    const val FAILURE_NOTICE_THRESHOLD = 3
    private const val CANDIDATE_HINT_COOLDOWN_MS = 120_000L
    private const val LOG_REPEAT_COOLDOWN_MS = 60_000L

    private class SimpleLruCache<K, V>(private val maxSize: Int) {
        private val map = object : LinkedHashMap<K, V>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean =
                size > maxSize
        }

        @Synchronized
        fun get(key: K): V? = map[key]

        @Synchronized
        fun put(key: K, value: V) {
            map[key] = value
        }

        @Synchronized
        fun clear() {
            map.clear()
        }
    }

    internal sealed class FetchOutcome {
        data class Success(val body: String) : FetchOutcome()
        data class Failure(val reason: String) : FetchOutcome()
    }

    private val cache = SimpleLruCache<String, List<String>>(CACHE_CAPACITY)
    private val jaCache = SimpleLruCache<String, List<String>>(CACHE_CAPACITY)

    private val statusLock = Any()
    private val _status = MutableStateFlow(CloudPinyinStatus())
    val status: StateFlow<CloudPinyinStatus> = _status.asStateFlow()

    private var lastHintShownAtMs: Long = 0L
    private var hintShownInCurrentOutage: Boolean = false
    private var lastFailureLogAtMs: Long = 0L
    private var loggedOutageActive: Boolean = false

    @Volatile
    internal var transportForTest: ((String) -> FetchOutcome)? = null

    @Volatile
    internal var clockForTest: (() -> Long)? = null

    private fun nowMs(): Long = clockForTest?.invoke() ?: System.currentTimeMillis()

    suspend fun fetchCandidates(pinyin: String): List<String> {
        val clean = pinyin.trim().lowercase()
        if (clean.length < 4) return emptyList()
        return fetchFromGoogleInputTools(clean, "zh-t-i0-pinyin", cache, bypassCache = false)
    }

    suspend fun fetchJapaneseCandidates(romaji: String): List<String> {
        val clean = romaji.trim().lowercase()
        if (clean.length < 3) return emptyList()
        return fetchFromGoogleInputTools(clean, "ja-t-i0-und", jaCache, bypassCache = false)
    }

    /**
     * Explicit connectivity check using a fixed privacy-safe probe (`nihao`) for the Settings UI.
     */
    suspend fun probeConnectivity(): CloudPinyinStatus {
        fetchFromGoogleInputTools("nihao", "zh-t-i0-pinyin", cache, bypassCache = true)
        return _status.value
    }

    /**
     * Returns a short candidate-bar hint at most once per consecutive-failure outage (and subject
     * to [CANDIDATE_HINT_COOLDOWN_MS]) so typing is never spammed with repeated banners.
     */
    fun consumeCandidateFailureHint(now: Long = nowMs()): String? {
        synchronized(statusLock) {
            val cur = _status.value
            if (cur.consecutiveFailures < FAILURE_NOTICE_THRESHOLD) return null
            if (hintShownInCurrentOutage && (now - lastHintShownAtMs) < CANDIDATE_HINT_COOLDOWN_MS) {
                return null
            }
            hintShownInCurrentOutage = true
            lastHintShownAtMs = now
            return "云拼音暂不可达"
        }
    }

    fun resetStatus(clearCaches: Boolean = false) {
        synchronized(statusLock) {
            _status.value = CloudPinyinStatus()
            lastHintShownAtMs = 0L
            hintShownInCurrentOutage = false
            lastFailureLogAtMs = 0L
            loggedOutageActive = false
        }
        if (clearCaches) {
            cache.clear()
            jaCache.clear()
        }
    }

    fun diagnosticSummary(): String {
        val s = _status.value
        val err = s.lastErrorReason.ifEmpty { "none" }
        return "health=${s.health.name}, streak=${s.consecutiveFailures}, ok=${s.totalSuccesses}, fail=${s.totalFailures}, lastErr=$err"
    }

    private suspend fun fetchFromGoogleInputTools(
        clean: String,
        itc: String,
        targetCache: SimpleLruCache<String, List<String>>,
        bypassCache: Boolean
    ): List<String> {
        if (!bypassCache) {
            targetCache.get(clean)?.let { return it }
        }

        return withContext(Dispatchers.IO) {
            val encoded = URLEncoder.encode(clean, "UTF-8")
            val requestUrl = "$ENDPOINT_BASE?text=$encoded&itc=$itc&num=5"
            val outcome = transportForTest?.invoke(requestUrl) ?: executeHttpGet(requestUrl)
            when (outcome) {
                is FetchOutcome.Failure -> {
                    recordFailure(outcome.reason)
                    Log.d(TAG, "Cloud input ($itc) skipped: ${outcome.reason}")
                    emptyList()
                }
                is FetchOutcome.Success -> {
                    val parsed = parseGoogleInputToolsResponse(outcome.body)
                    if (parsed == null) {
                        recordFailure("服务响应异常")
                        Log.d(TAG, "Cloud input ($itc) skipped: invalid response payload")
                        emptyList()
                    } else {
                        recordSuccess()
                        if (parsed.isNotEmpty()) {
                            targetCache.put(clean, parsed)
                        }
                        parsed
                    }
                }
            }
        }
    }

    private fun executeHttpGet(requestUrl: String): FetchOutcome {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(requestUrl)
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 900
                readTimeout = 900
                setRequestProperty("User-Agent", "Mozilla/5.0")
            }
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                FetchOutcome.Failure("HTTP $code")
            } else {
                val body = readTextBounded(conn.inputStream, MAX_RESPONSE_BYTES)
                FetchOutcome.Success(body)
            }
        } catch (e: Exception) {
            FetchOutcome.Failure(classifyError(e))
        } finally {
            conn?.disconnect()
        }
    }

    private fun recordSuccess() {
        val ts = nowMs()
        var recovered = false
        synchronized(statusLock) {
            val prev = _status.value
            recovered = loggedOutageActive || prev.isDegraded
            _status.value = prev.copy(
                health = CloudPinyinHealth.OK,
                consecutiveFailures = 0,
                totalSuccesses = prev.totalSuccesses + 1,
                lastErrorReason = "",
                lastAttemptAtMs = ts,
                lastSuccessAtMs = ts
            )
            hintShownInCurrentOutage = false
            loggedOutageActive = false
        }
        if (recovered) {
            CrashGuard.logEvent("CLOUD", "recovered")
        }
    }

    private fun recordFailure(reason: String) {
        val safeReason = reason.trim().ifEmpty { "连接失败" }.take(40)
        val ts = nowMs()
        var shouldLog = false
        var newStreak = 0
        synchronized(statusLock) {
            val prev = _status.value
            newStreak = prev.consecutiveFailures + 1
            val nextHealth = if (newStreak >= FAILURE_NOTICE_THRESHOLD) {
                CloudPinyinHealth.DEGRADED
            } else if (prev.totalSuccesses > 0) {
                prev.health
            } else {
                CloudPinyinHealth.IDLE
            }
            _status.value = prev.copy(
                health = nextHealth,
                consecutiveFailures = newStreak,
                totalFailures = prev.totalFailures + 1,
                lastErrorReason = safeReason,
                lastAttemptAtMs = ts,
                lastFailureAtMs = ts
            )
            if (newStreak >= FAILURE_NOTICE_THRESHOLD) {
                val firstOutageLog = !loggedOutageActive
                val periodicLog = (newStreak == 10 || newStreak % 25 == 0) &&
                    (ts - lastFailureLogAtMs) >= LOG_REPEAT_COOLDOWN_MS
                if (firstOutageLog || periodicLog) {
                    loggedOutageActive = true
                    lastFailureLogAtMs = ts
                    shouldLog = true
                }
            }
        }
        if (shouldLog) {
            CrashGuard.logEvent("CLOUD", "degraded streak=$newStreak reason=$safeReason")
        }
    }

    internal fun classifyError(e: Throwable): String = when (e) {
        is SocketTimeoutException -> "请求超时"
        is UnknownHostException -> "域名无法解析（可能断网或受限）"
        is ConnectException, is NoRouteToHostException -> "无法连接 google.cn"
        is SSLException -> "TLS 握手失败"
        is IOException -> "网络读取失败"
        else -> "请求异常"
    }

    /**
     * Pure Kotlin parser for Google Input Tools JSON array response:
     * `["SUCCESS",[["nihao",["你好","拟好",...]]]]`
     *
     * Returns `null` if the payload is malformed or status != `"SUCCESS"`.
     */
    internal fun parseGoogleInputToolsResponse(body: String): List<String>? {
        var idx = skipWs(body, 0)
        if (idx >= body.length || body[idx] != '[') return null
        idx = skipWs(body, idx + 1)

        val statusPair = readJsonString(body, idx) ?: return null
        if (statusPair.first != "SUCCESS") return null
        idx = skipWs(body, statusPair.second)
        if (idx >= body.length || body[idx] != ',') return null
        idx = skipWs(body, idx + 1)

        // Outer entries array: [ [ "input", [ "cand1", "cand2", ... ], ... ] ]
        if (idx >= body.length || body[idx] != '[') return null
        idx = skipWs(body, idx + 1)
        if (idx < body.length && body[idx] == ']') return emptyList()
        if (idx >= body.length || body[idx] != '[') return null
        idx = skipWs(body, idx + 1)

        // First element of entry is the echoed query string
        val queryPair = readJsonString(body, idx) ?: return null
        idx = skipWs(body, queryPair.second)
        if (idx >= body.length || body[idx] != ',') return null
        idx = skipWs(body, idx + 1)

        // Second element of entry is the candidates string array
        if (idx >= body.length || body[idx] != '[') return null
        idx = skipWs(body, idx + 1)
        val out = ArrayList<String>(5)
        if (idx < body.length && body[idx] == ']') return out

        while (idx < body.length) {
            val candPair = readJsonString(body, idx) ?: return null
            val word = candPair.first.trim()
            if (word.isNotEmpty()) out.add(word)
            idx = skipWs(body, candPair.second)
            if (idx >= body.length) return null
            when (body[idx]) {
                ',' -> idx = skipWs(body, idx + 1)
                ']' -> return out
                else -> return null
            }
        }
        return null
    }

    private fun skipWs(s: String, start: Int): Int {
        var i = start
        while (i < s.length && s[i].isWhitespace()) i++
        return i
    }

    private fun readJsonString(s: String, start: Int): Pair<String, Int>? {
        if (start >= s.length || s[start] != '"') return null
        val sb = StringBuilder()
        var i = start + 1
        while (i < s.length) {
            val c = s[i]
            when (c) {
                '"' -> return sb.toString() to (i + 1)
                '\\' -> {
                    if (i + 1 >= s.length) return null
                    when (val esc = s[i + 1]) {
                        '"', '\\', '/' -> { sb.append(esc); i += 2 }
                        'b' -> { sb.append('\b'); i += 2 }
                        'f' -> { sb.append('\u000C'); i += 2 }
                        'n' -> { sb.append('\n'); i += 2 }
                        'r' -> { sb.append('\r'); i += 2 }
                        't' -> { sb.append('\t'); i += 2 }
                        'u' -> {
                            if (i + 6 > s.length) return null
                            val hex = s.substring(i + 2, i + 6).toIntOrNull(16) ?: return null
                            sb.append(hex.toChar())
                            i += 6
                        }
                        else -> return null
                    }
                }
                else -> {
                    sb.append(c)
                    i++
                }
            }
        }
        return null
    }
}
