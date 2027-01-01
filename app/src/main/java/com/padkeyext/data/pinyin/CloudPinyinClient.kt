package com.padkeyext.data.pinyin

import android.util.Log
import com.padkeyext.core.Clock
import com.padkeyext.data.net.HttpTransport
import com.padkeyext.data.net.NetworkClient
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.CloudPinyinProvider
import com.padkeyext.data.prefs.CrashGuard
import com.padkeyext.data.prefs.SimpleJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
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
    val activeSource: String = "",
    val lastErrorReason: String = "",
    val lastAttemptAtMs: Long = 0L,
    val lastSuccessAtMs: Long = 0L,
    val lastFailureAtMs: Long = 0L
) {
    val isDegraded: Boolean
        get() = health == CloudPinyinHealth.DEGRADED
}

/**
 * Lightweight direct cloud pinyin client supporting Baidu (`olimenew.baidu.com`) and
 * Google China Input Tools (`www.google.cn/inputtools`) with configurable provider selection
 * and automatic fallback in [CloudPinyinProvider.AUTO] mode.
 *
 * Tracks lightweight connectivity state ([status]) with privacy-safe error reasons and
 * throttled state-transition logging / candidate-bar hints so repeated failures are visible
 * in Settings and diagnostic reports without spamming on every keystroke.
 */
class CloudPinyinClient(
    private val httpTransport: HttpTransport = NetworkClient.defaultTransport,
    private val clock: Clock = Clock.SYSTEM,
    private val providerSupplier: () -> CloudPinyinProvider = { AppPrefs.settings.value.cloudPinyinProvider }
) {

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

    private sealed class SourceAttempt {
        data class Success(val words: List<String>, val source: String) : SourceAttempt()
        data class Failure(val reason: String, val source: String) : SourceAttempt()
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

    private fun nowMs(): Long = clock.nowMs()

    suspend fun fetchCandidates(
        pinyin: String,
        provider: CloudPinyinProvider = providerSupplier()
    ): List<String> {
        val clean = pinyin.trim().lowercase()
        if (clean.length < 4) return emptyList()
        return fetchChineseInternal(clean, provider, bypassCache = false)
    }

    suspend fun fetchJapaneseCandidates(romaji: String): List<String> {
        val clean = romaji.trim().lowercase()
        if (clean.length < 3) return emptyList()
        return fetchJapaneseInternal(clean, bypassCache = false)
    }

    /**
     * Explicit connectivity check using a fixed privacy-safe probe (`nihao`) for the Settings UI.
     */
    suspend fun probeConnectivity(
        provider: CloudPinyinProvider = providerSupplier()
    ): CloudPinyinStatus {
        fetchChineseInternal("nihao", provider, bypassCache = true)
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
        val src = s.activeSource.ifEmpty { "none" }
        return "health=${s.health.name}, source=$src, streak=${s.consecutiveFailures}, ok=${s.totalSuccesses}, fail=${s.totalFailures}, lastErr=$err"
    }

    private suspend fun fetchChineseInternal(
        clean: String,
        provider: CloudPinyinProvider,
        bypassCache: Boolean
    ): List<String> {
        val cacheKey = "${provider.id}:$clean"
        if (!bypassCache) {
            cache.get(cacheKey)?.let { return it }
        }

        return withContext(Dispatchers.IO) {
            when (provider) {
                CloudPinyinProvider.BAIDU -> {
                    when (val baidu = requestBaidu(clean)) {
                        is SourceAttempt.Success -> {
                            recordSuccess(baidu.source)
                            if (baidu.words.isNotEmpty()) cache.put(cacheKey, baidu.words)
                            baidu.words
                        }
                        is SourceAttempt.Failure -> {
                            recordFailure(baidu.reason)
                            Log.d(TAG, "Cloud input ($SOURCE_BAIDU) skipped: ${baidu.reason}")
                            emptyList()
                        }
                    }
                }
                CloudPinyinProvider.GOOGLE -> {
                    when (val google = requestGoogle(clean, "zh-t-i0-pinyin")) {
                        is SourceAttempt.Success -> {
                            recordSuccess(google.source)
                            if (google.words.isNotEmpty()) cache.put(cacheKey, google.words)
                            google.words
                        }
                        is SourceAttempt.Failure -> {
                            recordFailure(google.reason)
                            Log.d(TAG, "Cloud input ($SOURCE_GOOGLE) skipped: ${google.reason}")
                            emptyList()
                        }
                    }
                }
                CloudPinyinProvider.AUTO -> {
                    val baidu = requestBaidu(clean)
                    if (baidu is SourceAttempt.Success && baidu.words.isNotEmpty()) {
                        recordSuccess(baidu.source)
                        cache.put(cacheKey, baidu.words)
                        return@withContext baidu.words
                    }
                    when (val google = requestGoogle(clean, "zh-t-i0-pinyin")) {
                        is SourceAttempt.Success -> {
                            recordSuccess(google.source)
                            if (google.words.isNotEmpty()) cache.put(cacheKey, google.words)
                            google.words
                        }
                        is SourceAttempt.Failure -> {
                            if (baidu is SourceAttempt.Success) {
                                recordSuccess(baidu.source)
                                emptyList()
                            } else {
                                val baiduErr = (baidu as SourceAttempt.Failure).reason
                                val reason = google.reason.ifEmpty { baiduErr }
                                recordFailure(reason)
                                Log.d(TAG, "Cloud input (auto) skipped: baidu=$baiduErr, google=${google.reason}")
                                emptyList()
                            }
                        }
                    }
                }
            }
        }
    }

    private suspend fun fetchJapaneseInternal(
        clean: String,
        bypassCache: Boolean
    ): List<String> {
        if (!bypassCache) {
            jaCache.get(clean)?.let { return it }
        }
        return withContext(Dispatchers.IO) {
            when (val google = requestGoogle(clean, "ja-t-i0-und")) {
                is SourceAttempt.Success -> {
                    recordSuccess(google.source)
                    if (google.words.isNotEmpty()) jaCache.put(clean, google.words)
                    google.words
                }
                is SourceAttempt.Failure -> {
                    recordFailure(google.reason)
                    Log.d(TAG, "Cloud input (ja-t-i0-und) skipped: ${google.reason}")
                    emptyList()
                }
            }
        }
    }

    private fun requestBaidu(clean: String): SourceAttempt {
        val encoded = URLEncoder.encode(clean, "UTF-8")
        val requestUrl = "$BAIDU_ENDPOINT_BASE?input=$encoded&inputtype=py&resultcoding=utf-8"
        return when (val outcome = executeHttpGet(requestUrl, SOURCE_BAIDU)) {
            is FetchOutcome.Failure -> SourceAttempt.Failure(outcome.reason, SOURCE_BAIDU)
            is FetchOutcome.Success -> {
                val parsed = parseBaiduCloudResponse(outcome.body)
                if (parsed == null) {
                    SourceAttempt.Failure("服务响应异常", SOURCE_BAIDU)
                } else {
                    SourceAttempt.Success(parsed, SOURCE_BAIDU)
                }
            }
        }
    }

    private fun requestGoogle(clean: String, itc: String): SourceAttempt {
        val encoded = URLEncoder.encode(clean, "UTF-8")
        val requestUrl = "$GOOGLE_ENDPOINT_BASE?text=$encoded&itc=$itc&num=5"
        return when (val outcome = executeHttpGet(requestUrl, SOURCE_GOOGLE)) {
            is FetchOutcome.Failure -> SourceAttempt.Failure(outcome.reason, SOURCE_GOOGLE)
            is FetchOutcome.Success -> {
                val parsed = parseGoogleInputToolsResponse(outcome.body)
                if (parsed == null) {
                    SourceAttempt.Failure("服务响应异常", SOURCE_GOOGLE)
                } else {
                    SourceAttempt.Success(parsed, SOURCE_GOOGLE)
                }
            }
        }
    }

    private fun executeHttpGet(requestUrl: String, source: String): FetchOutcome {
        return try {
            val resp = httpTransport.get(
                url = requestUrl,
                headers = mapOf("User-Agent" to "Mozilla/5.0"),
                maxBytes = MAX_RESPONSE_BYTES,
                connectTimeoutMs = 900,
                readTimeoutMs = 900,
                requireHttps = true
            )
            if (resp.code != 200) {
                FetchOutcome.Failure("HTTP ${resp.code}")
            } else {
                FetchOutcome.Success(resp.bodyAsText())
            }
        } catch (e: Exception) {
            FetchOutcome.Failure(classifyError(e, source))
        }
    }

    private fun recordSuccess(source: String) {
        val ts = nowMs()
        var recovered = false
        synchronized(statusLock) {
            val prev = _status.value
            recovered = loggedOutageActive || prev.isDegraded
            _status.value = prev.copy(
                health = CloudPinyinHealth.OK,
                consecutiveFailures = 0,
                totalSuccesses = prev.totalSuccesses + 1,
                activeSource = source,
                lastErrorReason = "",
                lastAttemptAtMs = ts,
                lastSuccessAtMs = ts
            )
            hintShownInCurrentOutage = false
            loggedOutageActive = false
        }
        if (recovered) {
            CrashGuard.logEvent("CLOUD", "recovered source=$source")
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

    companion object {
        private const val TAG = "PadKeyExtCloud"
        private const val MAX_RESPONSE_BYTES = 64 * 1024
        private const val CACHE_CAPACITY = 256
        private const val BAIDU_ENDPOINT_BASE = "https://olimenew.baidu.com/py"
        private const val GOOGLE_ENDPOINT_BASE = "https://www.google.cn/inputtools/request"
        const val SOURCE_BAIDU = "baidu"
        const val SOURCE_GOOGLE = "google.cn"
        const val FAILURE_NOTICE_THRESHOLD = 3
        private const val CANDIDATE_HINT_COOLDOWN_MS = 120_000L
        private const val LOG_REPEAT_COOLDOWN_MS = 60_000L

        internal fun classifyError(e: Throwable, source: String = "云拼音服务"): String = when (e) {
            is SocketTimeoutException -> "请求超时"
            is UnknownHostException -> "域名无法解析（可能断网或受限）"
            is ConnectException, is NoRouteToHostException -> "无法连接 $source"
            is SSLException -> "TLS 握手失败"
            is IOException -> "网络读取失败"
            else -> "请求异常"
        }

        /**
         * Pure Kotlin parser for Baidu Cloud Input (`olimenew.baidu.com/py`) JSON object response:
         * `{"status":"T","errno":"0","errmsg":"","result":[[["滨寿司",9,{"pinyin":"bin'shou'si","type":"IMEDICT"}]]]}`
         *
         * Returns `null` if the payload is malformed, `status != "T"`, or `errno != "0"`.
         */
        internal fun parseBaiduCloudResponse(body: String): List<String>? {
            if (body.isBlank()) return null
            val root = SimpleJson.parseObject(body) ?: return null
            val status = root["status"] as? String ?: return null
            if (status != "T") return null
            val errnoOk = when (val errno = root["errno"]) {
                is String -> errno == "0"
                is Number -> errno.toInt() == 0
                else -> false
            }
            if (!errnoOk) return null

            val result = root["result"] as? List<*> ?: return null
            if (result.isEmpty()) return emptyList()
            val firstGroup = result[0] as? List<*> ?: return null

            val out = ArrayList<String>(5)
            val seen = HashSet<String>(8)
            for (entry in firstGroup) {
                val tuple = entry as? List<*> ?: continue
                val rawText = tuple.firstOrNull() as? String ?: continue
                val word = sanitizeCloudCandidate(rawText) ?: continue
                if (seen.add(word)) {
                    out.add(word)
                    if (out.size >= 5) break
                }
            }
            return out
        }

        private fun sanitizeCloudCandidate(raw: String): String? {
            if (raw.any { it.isISOControl() && it != '\t' && it != '\n' && it != '\r' }) return null
            val trimmed = raw.trim { it.isWhitespace() }
            if (trimmed.isEmpty()) return null
            if (trimmed.any { it.isISOControl() }) return null
            return trimmed
        }

        /**
         * Pure Kotlin parser for Google Input Tools JSON array response powered by [SimpleJson]:
         * `["SUCCESS",[["nihao",["你好","拟好",...]]]]`
         *
         * Returns `null` if the payload is malformed or status != `"SUCCESS"`.
         */
        internal fun parseGoogleInputToolsResponse(body: String): List<String>? {
            if (body.isBlank()) return null
            val root = SimpleJson.parseArray(body) ?: return null
            if (root.size < 2 || root[0] != "SUCCESS") return null
            val entries = root[1] as? List<*> ?: return null
            if (entries.isEmpty()) return emptyList()
            val firstEntry = entries[0] as? List<*> ?: return null
            if (firstEntry.size < 2 || firstEntry[0] !is String) return null
            val rawCandidates = firstEntry[1] as? List<*> ?: return null

            val out = ArrayList<String>(rawCandidates.size)
            for (item in rawCandidates) {
                val rawText = item as? String ?: return null
                val word = rawText.trim()
                if (word.isNotEmpty()) out.add(word)
            }
            return out
        }
    }
}
