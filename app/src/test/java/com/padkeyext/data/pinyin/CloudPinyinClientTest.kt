package com.padkeyext.data.pinyin

import com.padkeyext.data.prefs.CrashGuard
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

class CloudPinyinClientTest {

    @Before
    fun setUp() {
        CloudPinyinClient.transportForTest = null
        CloudPinyinClient.clockForTest = null
        CloudPinyinClient.resetStatus(clearCaches = true)
        CrashGuard.clearEvents()
    }

    @After
    fun tearDown() {
        CloudPinyinClient.transportForTest = null
        CloudPinyinClient.clockForTest = null
        CloudPinyinClient.resetStatus(clearCaches = true)
        CrashGuard.clearEvents()
    }

    @Test
    fun parsesGoogleInputToolsJsonPayloadsCleanly() {
        val okJson = """["SUCCESS",[["nihao",["你好","拟好","你号"],[],{"candidate_type":[0,0,0]}]]]"""
        assertEquals(listOf("你好", "拟好", "你号"), CloudPinyinClient.parseGoogleInputToolsResponse(okJson))

        val escapedJson = """["SUCCESS",[["test",["\u4F60\u597D","a\"b"]]]]"""
        assertEquals(listOf("你好", "a\"b"), CloudPinyinClient.parseGoogleInputToolsResponse(escapedJson))

        assertNull(CloudPinyinClient.parseGoogleInputToolsResponse("""["FAILED_TO_PARSE_INPUT",[]]"""))
        assertNull(CloudPinyinClient.parseGoogleInputToolsResponse("<html>502 Bad Gateway</html>"))
        assertNull(CloudPinyinClient.parseGoogleInputToolsResponse(""))
    }

    @Test
    fun classifiesNetworkErrorsWithoutLeakingUserQuery() {
        assertEquals("请求超时", CloudPinyinClient.classifyError(SocketTimeoutException("connect timed out")))
        assertTrue(CloudPinyinClient.classifyError(UnknownHostException("www.google.cn")).contains("域名"))
        assertTrue(CloudPinyinClient.classifyError(ConnectException("failed to connect")).contains("google.cn"))
        assertTrue(CloudPinyinClient.classifyError(SSLException("handshake")).contains("TLS"))
    }

    @Test
    fun consecutiveFailuresTransitionToDegradedWithThrottledHintAndLogsThenRecoverOnSuccess() = runBlocking {
        var fakeNow = 10_000L
        CloudPinyinClient.clockForTest = { fakeNow }
        CloudPinyinClient.transportForTest = { CloudPinyinClient.FetchOutcome.Failure("请求超时") }

        // Failure #1 & #2: record failure reason & count, not yet degraded, no candidate hint, no CrashGuard spam
        assertTrue(CloudPinyinClient.fetchCandidates("nihaoma").isEmpty())
        assertEquals(1, CloudPinyinClient.status.value.consecutiveFailures)
        assertFalse(CloudPinyinClient.status.value.isDegraded)
        assertNull(CloudPinyinClient.consumeCandidateFailureHint())
        assertTrue(CrashGuard.getRecentEvents().isEmpty())

        fakeNow += 500L
        assertTrue(CloudPinyinClient.fetchCandidates("zaima").isEmpty())
        assertEquals(2, CloudPinyinClient.status.value.consecutiveFailures)
        assertFalse(CloudPinyinClient.status.value.isDegraded)
        assertNull(CloudPinyinClient.consumeCandidateFailureHint())
        assertTrue(CrashGuard.getRecentEvents().isEmpty())

        // Failure #3: enters DEGRADED, logs once to CrashGuard, emits one candidate-bar hint
        fakeNow += 500L
        assertTrue(CloudPinyinClient.fetchCandidates("shenme").isEmpty())
        val degraded = CloudPinyinClient.status.value
        assertTrue(degraded.isDegraded)
        assertEquals(CloudPinyinHealth.DEGRADED, degraded.health)
        assertEquals(3, degraded.consecutiveFailures)
        assertEquals("请求超时", degraded.lastErrorReason)
        assertEquals(1, CrashGuard.getRecentEvents().size)
        assertTrue(CrashGuard.getRecentEvents().single().contains("[CLOUD] degraded streak=3"))

        val firstHint = CloudPinyinClient.consumeCandidateFailureHint()
        assertNotNull(firstHint)
        // Next keystrokes within cooldown must NOT spam candidate bar or CrashGuard
        fakeNow += 1_000L
        assertTrue(CloudPinyinClient.fetchCandidates("keyima").isEmpty())
        assertEquals(4, CloudPinyinClient.status.value.consecutiveFailures)
        assertNull(CloudPinyinClient.consumeCandidateFailureHint())
        assertEquals(1, CrashGuard.getRecentEvents().size)

        // Diagnostic summary exposes concise state without leaking user queries
        val summary = CloudPinyinClient.diagnosticSummary()
        assertTrue(summary.contains("health=DEGRADED"))
        assertTrue(summary.contains("streak=4"))
        assertTrue(summary.contains("lastErr=请求超时"))
        assertFalse(summary.contains("nihaoma"))
        assertFalse(summary.contains("keyima"))

        // Recovery on success clears consecutiveFailures, restores OK, and logs recovery transition
        CloudPinyinClient.transportForTest = {
            CloudPinyinClient.FetchOutcome.Success("""["SUCCESS",[["woshishui",["我是谁"]]]]""")
        }
        fakeNow += 2_000L
        val recoveredWords = CloudPinyinClient.fetchCandidates("woshishui")
        assertEquals(listOf("我是谁"), recoveredWords)
        val okStatus = CloudPinyinClient.status.value
        assertEquals(CloudPinyinHealth.OK, okStatus.health)
        assertFalse(okStatus.isDegraded)
        assertEquals(0, okStatus.consecutiveFailures)
        assertEquals(1, okStatus.totalSuccesses)
        assertEquals("", okStatus.lastErrorReason)
        assertEquals(2, CrashGuard.getRecentEvents().size)
        assertTrue(CrashGuard.getRecentEvents().last().contains("[CLOUD] recovered"))
    }

    @Test
    fun probeConnectivityBypassesCacheAndUpdatesStatus() = runBlocking {
        var calls = 0
        CloudPinyinClient.transportForTest = {
            calls++
            if (calls == 1) {
                CloudPinyinClient.FetchOutcome.Success("""["SUCCESS",[["nihao",["你好"]]]]""")
            } else {
                CloudPinyinClient.FetchOutcome.Failure("HTTP 503")
            }
        }

        val first = CloudPinyinClient.probeConnectivity()
        assertEquals(CloudPinyinHealth.OK, first.health)
        assertEquals(1, calls)

        // Second probe must hit network again instead of returning cached "nihao"
        val second = CloudPinyinClient.probeConnectivity()
        assertEquals(2, calls)
        assertEquals(1, second.consecutiveFailures)
        assertEquals("HTTP 503", second.lastErrorReason)
    }
}
