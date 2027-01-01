package com.padkeyext

import android.app.Application
import android.content.ComponentCallbacks2
import com.padkeyext.data.db.AppDatabase
import com.padkeyext.data.prefs.CrashGuard
import com.padkeyext.ime.PadKeyImeService

class PadKeyExtApp : Application() {

    val database: AppDatabase by lazy { AppDatabase.getInstance(this) }

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        container = AppContainer.createProduction(this)
        CrashGuard.install(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level < ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) return
        container.englishDictIndex.clearPrefixCache()
        container.pinyinLatticeDecoder.clearPrefixCache()
        if (!PadKeyImeService.isSessionActive) {
            if (container.japaneseDictIndex.loadedCount.value > 0) container.japaneseDictIndex.release()
            if (container.radicalDictIndex.loadedCount.value > 0) container.radicalDictIndex.release()
            if (container.englishBigramIndex.isLoaded()) container.englishBigramIndex.release()
            if (!container.appPrefs.settings.value.enableTraditionalChinese && container.chineseScriptConverter.isLoaded) {
                container.chineseScriptConverter.release()
            }
            if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW &&
                !container.appPrefs.settings.value.enableMixedCnEnInput &&
                container.englishDictIndex.isLoaded()
            ) {
                container.englishDictIndex.release()
            }
        }
    }

    companion object {
        @Volatile
        lateinit var instance: PadKeyExtApp
            private set
    }
}
