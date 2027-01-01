package com.padkeyext

import android.content.SharedPreferences
import com.padkeyext.core.Clock
import com.padkeyext.data.net.HttpDownloadResult
import com.padkeyext.data.net.HttpResponse
import com.padkeyext.data.net.HttpStreamResponse
import com.padkeyext.data.net.HttpTransport
import com.padkeyext.data.net.NetworkClient
import com.padkeyext.data.pinyin.CloudPinyinClient
import com.padkeyext.data.pinyin.PinyinCollocationLm
import com.padkeyext.data.pinyin.PinyinDisplayFormatter
import com.padkeyext.data.pinyin.PinyinLatticeDecoder
import com.padkeyext.data.pinyin.VModeEngine
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.CloudPinyinProvider
import com.padkeyext.data.symbol.CustomLexiconStore
import com.padkeyext.data.symbol.CustomSymbolRecord
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Verifies lightweight manual DI isolation for [AppContainer], [AppPrefs], [CustomLexiconStore],
 * and [CloudPinyinClient] without any global static `*ForTest` backdoors.
 */
class AppContainerIsolationTest {

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()
        private val listeners = LinkedHashSet<SharedPreferences.OnSharedPreferenceChangeListener>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = key != null && key in data
        override fun edit(): SharedPreferences.Editor = EditorImpl()
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
            if (listener != null) listeners.add(listener)
        }
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
            if (listener != null) listeners.remove(listener)
        }

        private inner class EditorImpl : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {
                if (key != null) pending[key] = values?.toSet()
            }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) data.clear()
                for ((k, v) in pending) {
                    if (v == null) data.remove(k) else data[k] = v
                }
            }
        }
    }

    private class StubTransport(
        private val onGet: (String) -> HttpResponse
    ) : HttpTransport {
        override fun get(
            url: String,
            headers: Map<String, String>,
            maxBytes: Int,
            connectTimeoutMs: Int,
            readTimeoutMs: Int,
            requireHttps: Boolean
        ): HttpResponse = onGet(url)

        override fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            maxBytes: Int,
            connectTimeoutMs: Int,
            readTimeoutMs: Int,
            requireHttps: Boolean
        ): HttpResponse = error("unused")

        override fun downloadToFile(
            url: String,
            destFile: File,
            headers: Map<String, String>,
            maxBytes: Long,
            connectTimeoutMs: Int,
            readTimeoutMs: Int,
            requireHttps: Boolean,
            append: Boolean,
            onProgress: ((Long, Long) -> Unit)?
        ): HttpDownloadResult = error("unused")

        override fun openStream(
            url: String,
            headers: Map<String, String>,
            connectTimeoutMs: Int,
            readTimeoutMs: Int,
            requireHttps: Boolean
        ): HttpStreamResponse = error("unused")
    }

    @Test
    fun appPrefsInstancesWithIsolatedSharedPreferencesNeverPolluteEachOther() {
        val spA = InMemorySharedPreferences()
        val spB = InMemorySharedPreferences()

        val prefsA = AppPrefs(spA)
        val prefsB = AppPrefs(spB)

        prefsA.setChineseKeyLayout(isLandscape = false, layout = ChineseKeyLayout.T9_9)
        prefsA.setEnableTraditionalChinese(true)

        assertEquals(ChineseKeyLayout.T9_9, prefsA.settings.value.portraitSoftProfile.chineseKeyLayout)
        assertTrue(prefsA.settings.value.enableTraditionalChinese)

        assertEquals(ChineseKeyLayout.QWERTY_26, prefsB.settings.value.portraitSoftProfile.chineseKeyLayout)
        assertEquals(false, prefsB.settings.value.enableTraditionalChinese)

        // Reloading from spA restores persisted changes cleanly
        val reloadedA = AppPrefs(spA)
        assertEquals(ChineseKeyLayout.T9_9, reloadedA.settings.value.portraitSoftProfile.chineseKeyLayout)
        assertTrue(reloadedA.settings.value.enableTraditionalChinese)
    }

    @Test
    fun customLexiconStoreInstancesWithIsolatedTempDirsNeverPolluteEachOther() {
        val dirA = Files.createTempDirectory("lexicon_a_").toFile()
        val dirB = Files.createTempDirectory("lexicon_b_").toFile()
        try {
            val storeA = CustomLexiconStore(initialFilesDir = dirA)
            val storeB = CustomLexiconStore(initialFilesDir = dirB)

            storeA.upsertCustomSymbol(
                CustomSymbolRecord(symbol = "ℏ", name = "hbar", triggers = listOf("hbar"))
            )
            assertEquals(1, storeA.customSymbols.value.size)
            assertTrue(storeB.customSymbols.value.isEmpty())

            // Reloading from dirA sees persisted record while dirB stays empty
            val reloadedA = CustomLexiconStore(initialFilesDir = dirA)
            assertEquals("ℏ", reloadedA.customSymbols.value.single().symbol)
            assertTrue(CustomLexiconStore(initialFilesDir = dirB).customSymbols.value.isEmpty())
        } finally {
            dirA.deleteRecursively()
            dirB.deleteRecursively()
        }
    }

    @Test
    fun appContainerCreateTestBindsAdaptersAndInjectsHttpTransportAndClock() = runBlocking {
        var now = 123_456L
        val fakeTransport = StubTransport {
            HttpResponse(
                200,
                """{"status":"T","errno":"0","errmsg":"","result":[[["测试词",9,{}]]]}""".toByteArray(Charsets.UTF_8)
            )
        }
        val c1 = AppContainer.createIsolated(httpTransport = fakeTransport, clock = Clock { now })
        val c2 = AppContainer.createIsolated()

        assertNotSame(c1.pinyinEngine, c2.pinyinEngine)
        assertNotSame(c1.appPrefs, c2.appPrefs)
        assertNotSame(c1.cloudPinyinClient, c2.cloudPinyinClient)

        val words = c1.cloudPinyinClient.fetchCandidates("ceshici", CloudPinyinProvider.BAIDU)
        assertEquals(listOf("测试词"), words)
        assertEquals(now, c1.cloudPinyinClient.status.value.lastSuccessAtMs)

        // Verify bindRuntimeAdapters wires NetworkClient and :core-engine adapters cleanly
        val prev = AppContainer.current
        try {
            AppContainer.install(c1)
            assertSame(c1, AppContainer.current)
            assertSame(fakeTransport, NetworkClient.defaultTransport)
            assertSame(c1.collocationLm, PinyinCollocationLm.defaultInstance)
            assertSame(c1.pinyinLatticeDecoder, PinyinLatticeDecoder.defaultInstance)
            assertSame(c1.pinyinDisplayHooks, PinyinDisplayFormatter.hooks)
            assertSame(c1.vModeDataProvider, VModeEngine.dataProvider)
        } finally {
            AppContainer.install(prev)
        }
    }
}
