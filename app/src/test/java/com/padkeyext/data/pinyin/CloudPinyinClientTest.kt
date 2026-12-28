package com.padkeyext.data.pinyin

import com.padkeyext.data.prefs.CloudPinyinProvider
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
    fun parsesBaiduCloudJsonPayloadsCleanly() {
        val sushiJson = """{"status":"T","errno":"0","errmsg":"","result":[[["滨寿司",9,{"pinyin":"bin'shou'si","type":"IMEDICT"}],["宾寿司",9,{"pinyin":"bin'shou'si","type":"IMEDICT"}]]]}"""
        assertEquals(listOf("滨寿司", "宾寿司"), CloudPinyinClient.parseBaiduCloudResponse(sushiJson))

        val teaJson = """{"status":"T","errno":"0","errmsg":"","result":[[["霸王茶姬",12,{"pinyin":"ba'wang'cha'ji","type":"IMEDICT"}],["霸王茶姬",12,{}],["  ",1,{}],["非法\u0000词",3,{}],["换\n行",2,{}],["霸王茶机",12,{}],["霸王茶积",12,{}],["霸王查记",12,{}],["霸王茶记",12,{}],["超出第六项",12,{}]]]}"""
        assertEquals(
            listOf("霸王茶姬", "霸王茶机", "霸王茶积", "霸王查记", "霸王茶记"),
            CloudPinyinClient.parseBaiduCloudResponse(teaJson)
        )

        val errJson = """{"status":"F","errno":"19","errmsg":"invalid input","result":[]}"""
        assertNull(CloudPinyinClient.parseBaiduCloudResponse(errJson))

        val nonZeroErrno = """{"status":"T","errno":"1","errmsg":"err","result":[]}"""
        assertNull(CloudPinyinClient.parseBaiduCloudResponse(nonZeroErrno))

        assertNull(CloudPinyinClient.parseBaiduCloudResponse("""{"status":"T","errno":"0","result":[["""))
        assertNull(CloudPinyinClient.parseBaiduCloudResponse("<html>502 Bad Gateway</html>"))
        assertNull(CloudPinyinClient.parseBaiduCloudResponse(""))
        assertNull(CloudPinyinClient.parseBaiduCloudResponse("""["SUCCESS",[["nihao",["你好"]]]]"""))
    }

    @Test
    fun classifiesNetworkErrorsWithoutLeakingUserQuery() {
        assertEquals("请求超时", CloudPinyinClient.classifyError(SocketTimeoutException("connect timed out")))
        assertTrue(CloudPinyinClient.classifyError(UnknownHostException("olimenew.baidu.com")).contains("域名"))
        assertTrue(CloudPinyinClient.classifyError(ConnectException("failed to connect"), CloudPinyinClient.SOURCE_BAIDU).contains("baidu"))
        assertTrue(CloudPinyinClient.classifyError(ConnectException("failed to connect"), CloudPinyinClient.SOURCE_GOOGLE).contains("google.cn"))
        assertTrue(CloudPinyinClient.classifyError(SSLException("handshake")).contains("TLS"))
    }

    @Test
    fun autoModeReturnsBaiduDirectlyWithoutCallingGoogle() = runBlocking {
        val visited = mutableListOf<String>()
        CloudPinyinClient.transportForTest = { url ->
            visited.add(url)
            CloudPinyinClient.FetchOutcome.Success(
                """{"status":"T","errno":"0","errmsg":"","result":[[["滨寿司",9,{"pinyin":"bin'shou'si","type":"IMEDICT"}]]]}"""
            )
        }

        val words = CloudPinyinClient.fetchCandidates("binshousi", CloudPinyinProvider.AUTO)
        assertEquals(listOf("滨寿司"), words)
        assertEquals(1, visited.size)
        assertTrue(visited[0].startsWith("https://olimenew.baidu.com/py?"))

        val st = CloudPinyinClient.status.value
        assertEquals(CloudPinyinHealth.OK, st.health)
        assertEquals(CloudPinyinClient.SOURCE_BAIDU, st.activeSource)
        assertEquals(1, st.totalSuccesses)
        assertEquals(0, st.totalFailures)
        assertEquals(0, st.consecutiveFailures)
        assertTrue(CloudPinyinClient.diagnosticSummary().contains("source=baidu"))
    }

    @Test
    fun autoModeFallsBackToGoogleWhenBaiduFailsOrReturnsEmpty() = runBlocking {
        val visited = mutableListOf<String>()
        CloudPinyinClient.transportForTest = { url ->
            visited.add(url)
            if (url.contains("olimenew.baidu.com")) {
                CloudPinyinClient.FetchOutcome.Failure("HTTP 502")
            } else {
                CloudPinyinClient.FetchOutcome.Success("""["SUCCESS",[["bawangchaji",["霸王茶姬"]]]]""")
            }
        }

        val words = CloudPinyinClient.fetchCandidates("bawangchaji", CloudPinyinProvider.AUTO)
        assertEquals(listOf("霸王茶姬"), words)
        assertEquals(2, visited.size)
        assertTrue(visited[0].contains("olimenew.baidu.com"))
        assertTrue(visited[1].contains("www.google.cn/inputtools"))

        val st = CloudPinyinClient.status.value
        assertEquals(CloudPinyinHealth.OK, st.health)
        assertEquals(CloudPinyinClient.SOURCE_GOOGLE, st.activeSource)
        assertEquals(1, st.totalSuccesses)
        assertEquals(0, st.totalFailures)
        assertEquals(0, st.consecutiveFailures)

        // Baidu returns valid empty result -> still falls back to Google
        visited.clear()
        CloudPinyinClient.transportForTest = { url ->
            visited.add(url)
            if (url.contains("olimenew.baidu.com")) {
                CloudPinyinClient.FetchOutcome.Success("""{"status":"T","errno":"0","errmsg":"","result":[[]]}""")
            } else {
                CloudPinyinClient.FetchOutcome.Success("""["SUCCESS",[["nihaoma",["你好吗"]]]]""")
            }
        }
        val emptyFallback = CloudPinyinClient.fetchCandidates("nihaoma", CloudPinyinProvider.AUTO)
        assertEquals(listOf("你好吗"), emptyFallback)
        assertEquals(2, visited.size)
        assertEquals(0, CloudPinyinClient.status.value.totalFailures)
        assertEquals(CloudPinyinClient.SOURCE_GOOGLE, CloudPinyinClient.status.value.activeSource)
    }

    @Test
    fun consecutiveFailuresTransitionToDegradedWithThrottledHintAndLogsThenRecoverOnSuccess() = runBlocking {
        var fakeNow = 10_000L
        CloudPinyinClient.clockForTest = { fakeNow }
        CloudPinyinClient.transportForTest = { CloudPinyinClient.FetchOutcome.Failure("请求超时") }

        // Failure #1 & #2 in AUTO: both sources fail, each call counts as 1 failure (not 2)
        assertTrue(CloudPinyinClient.fetchCandidates("nihaoma", CloudPinyinProvider.AUTO).isEmpty())
        assertEquals(1, CloudPinyinClient.status.value.consecutiveFailures)
        assertEquals(1, CloudPinyinClient.status.value.totalFailures)
        assertFalse(CloudPinyinClient.status.value.isDegraded)
        assertNull(CloudPinyinClient.consumeCandidateFailureHint())
        assertTrue(CrashGuard.getRecentEvents().isEmpty())

        fakeNow += 500L
        assertTrue(CloudPinyinClient.fetchCandidates("zaima", CloudPinyinProvider.AUTO).isEmpty())
        assertEquals(2, CloudPinyinClient.status.value.consecutiveFailures)
        assertFalse(CloudPinyinClient.status.value.isDegraded)
        assertNull(CloudPinyinClient.consumeCandidateFailureHint())
        assertTrue(CrashGuard.getRecentEvents().isEmpty())

        // Failure #3: enters DEGRADED, logs once to CrashGuard, emits one candidate-bar hint
        fakeNow += 500L
        assertTrue(CloudPinyinClient.fetchCandidates("shenme", CloudPinyinProvider.AUTO).isEmpty())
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
        assertTrue(CloudPinyinClient.fetchCandidates("keyima", CloudPinyinProvider.AUTO).isEmpty())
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
        CloudPinyinClient.transportForTest = { url ->
            if (url.contains("olimenew.baidu.com")) {
                CloudPinyinClient.FetchOutcome.Success(
                    """{"status":"T","errno":"0","errmsg":"","result":[[["我是谁",9,{}]]]}"""
                )
            } else {
                CloudPinyinClient.FetchOutcome.Failure("unused")
            }
        }
        fakeNow += 2_000L
        val recoveredWords = CloudPinyinClient.fetchCandidates("woshishui", CloudPinyinProvider.AUTO)
        assertEquals(listOf("我是谁"), recoveredWords)
        val okStatus = CloudPinyinClient.status.value
        assertEquals(CloudPinyinHealth.OK, okStatus.health)
        assertEquals(CloudPinyinClient.SOURCE_BAIDU, okStatus.activeSource)
        assertFalse(okStatus.isDegraded)
        assertEquals(0, okStatus.consecutiveFailures)
        assertEquals(1, okStatus.totalSuccesses)
        assertEquals("", okStatus.lastErrorReason)
        assertEquals(2, CrashGuard.getRecentEvents().size)
        assertTrue(CrashGuard.getRecentEvents().last().contains("[CLOUD] recovered"))
    }

    @Test
    fun switchingProviderDoesNotReuseCachedResultsFromPreviousProvider() = runBlocking {
        var baiduCalls = 0
        var googleCalls = 0
        CloudPinyinClient.transportForTest = { url ->
            if (url.contains("olimenew.baidu.com")) {
                baiduCalls++
                CloudPinyinClient.FetchOutcome.Success(
                    """{"status":"T","errno":"0","errmsg":"","result":[[["滨寿司",9,{}]]]}"""
                )
            } else {
                googleCalls++
                CloudPinyinClient.FetchOutcome.Success("""["SUCCESS",[["binshousi",["宾寿司"]]]]""")
            }
        }

        assertEquals(listOf("滨寿司"), CloudPinyinClient.fetchCandidates("binshousi", CloudPinyinProvider.BAIDU))
        assertEquals(1, baiduCalls)
        assertEquals(0, googleCalls)

        // Switching to GOOGLE must NOT return Baidu's cached ["滨寿司"]
        assertEquals(listOf("宾寿司"), CloudPinyinClient.fetchCandidates("binshousi", CloudPinyinProvider.GOOGLE))
        assertEquals(1, baiduCalls)
        assertEquals(1, googleCalls)

        // Repeated calls with same provider hit their own cache
        assertEquals(listOf("滨寿司"), CloudPinyinClient.fetchCandidates("binshousi", CloudPinyinProvider.BAIDU))
        assertEquals(listOf("宾寿司"), CloudPinyinClient.fetchCandidates("binshousi", CloudPinyinProvider.GOOGLE))
        assertEquals(1, baiduCalls)
        assertEquals(1, googleCalls)
    }

    @Test
    fun probeConnectivityRespectsProviderAndBypassesCache() = runBlocking {
        val urls = mutableListOf<String>()
        var calls = 0
        CloudPinyinClient.transportForTest = { url ->
            urls.add(url)
            calls++
            when {
                url.contains("olimenew.baidu.com") && calls == 1 ->
                    CloudPinyinClient.FetchOutcome.Success("""{"status":"T","errno":"0","errmsg":"","result":[[["你好",5,{}]]]}""")
                url.contains("www.google.cn") && calls == 2 ->
                    CloudPinyinClient.FetchOutcome.Success("""["SUCCESS",[["nihao",["你好"]]]]""")
                else ->
                    CloudPinyinClient.FetchOutcome.Failure("HTTP 503")
            }
        }

        val first = CloudPinyinClient.probeConnectivity(CloudPinyinProvider.BAIDU)
        assertEquals(CloudPinyinHealth.OK, first.health)
        assertEquals(CloudPinyinClient.SOURCE_BAIDU, first.activeSource)
        assertEquals(1, calls)
        assertTrue(urls.last().contains("olimenew.baidu.com"))

        val second = CloudPinyinClient.probeConnectivity(CloudPinyinProvider.GOOGLE)
        assertEquals(CloudPinyinHealth.OK, second.health)
        assertEquals(CloudPinyinClient.SOURCE_GOOGLE, second.activeSource)
        assertEquals(2, calls)
        assertTrue(urls.last().contains("www.google.cn/inputtools"))

        // Subsequent probe must hit network again instead of returning cached "nihao"
        val third = CloudPinyinClient.probeConnectivity(CloudPinyinProvider.BAIDU)
        assertEquals(3, calls)
        assertEquals(1, third.consecutiveFailures)
        assertEquals("HTTP 503", third.lastErrorReason)
    }

    @Test
    fun japaneseCandidatesAlwaysUseGoogleInputTools() = runBlocking {
        val visited = mutableListOf<String>()
        CloudPinyinClient.transportForTest = { url ->
            visited.add(url)
            CloudPinyinClient.FetchOutcome.Success("""["SUCCESS",[["nihongo",["日本語"]]]]""")
        }

        val words = CloudPinyinClient.fetchJapaneseCandidates("nihongo")
        assertEquals(listOf("日本語"), words)
        assertEquals(1, visited.size)
        assertTrue(visited[0].contains("www.google.cn/inputtools"))
        assertTrue(visited[0].contains("itc=ja-t-i0-und"))
        assertEquals(CloudPinyinClient.SOURCE_GOOGLE, CloudPinyinClient.status.value.activeSource)
    }
}
