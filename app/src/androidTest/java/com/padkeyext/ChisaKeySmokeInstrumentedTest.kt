package com.padkeyext

import android.content.Intent
import android.content.pm.PackageManager
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.padkeyext.data.english.EnglishDictIndex
import com.padkeyext.data.pinyin.PinyinBigramIndex
import com.padkeyext.data.pinyin.PinyinCollocationLm
import com.padkeyext.data.pinyin.PinyinDictIndex
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.ime.PadKeyImeService
import com.padkeyext.ui.MainActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Lightweight on-device smoke tests verifying zero-GC mmap asset packaging,
 * IME service registration, and settings Activity launch/recreate stability.
 */
@RunWith(AndroidJUnit4::class)
class ChisaKeySmokeInstrumentedTest {

    @Test
    fun mmapAssetsOpenUncompressedAndDecodeNihao() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for (asset in listOf("pinyin_dict.bin", "pinyin_lm.bin", "pinyin_bigram.bin")) {
            context.assets.openFd(asset).use { afd ->
                assertTrue("Expected non-empty uncompressed asset $asset", afd.declaredLength > 1_000_000L)
            }
        }
        PinyinDictIndex.ensureLoaded(context)
        PinyinBigramIndex.ensureLoaded(context)
        PinyinCollocationLm.ensureLoaded(context)
        EnglishDictIndex.ensureLoaded(context)

        assertTrue("Expected full50 dict loaded", PinyinDictIndex.loadedCount.value >= 500_000)
        val result = PinyinEngine.queryAll("nihao", symbolUsage = emptyMap())
        assertTrue(result.candidates.isNotEmpty())
        assertEquals("你好", result.candidates.first().text)
    }

    @Test
    fun imeServiceDeclaredWithBindPermission() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pm = context.packageManager
        val intent = Intent("android.view.InputMethod").setPackage(context.packageName)
        @Suppress("DEPRECATION")
        val services = pm.queryIntentServices(intent, PackageManager.GET_META_DATA)
        val imeService = services.firstOrNull { it.serviceInfo.name == PadKeyImeService::class.java.name }
        assertNotNull("PadKeyImeService must handle android.view.InputMethod", imeService)
        assertEquals(
            "android.permission.BIND_INPUT_METHOD",
            imeService!!.serviceInfo.permission
        )
    }

    @Test
    fun mainActivityLaunchesAndSurvivesRecreate() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
            scenario.recreate()
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
        }
    }

    @Test
    fun mainActivityDeepLinkPagesLaunchCleanly() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for (pageId in listOf("pinyin", "symbols")) {
            val intent = Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_START_PAGE, pageId)
            ActivityScenario.launch<MainActivity>(intent).use { scenario ->
                assertEquals("Page $pageId should resume cleanly", Lifecycle.State.RESUMED, scenario.state)
            }
        }
    }
}
