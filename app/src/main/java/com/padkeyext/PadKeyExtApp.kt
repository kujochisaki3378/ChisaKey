package com.padkeyext

import android.app.Application
import android.content.ComponentCallbacks2
import com.padkeyext.core.AndroidEngineLogger
import com.padkeyext.core.EngineLog
import com.padkeyext.data.db.AppDatabase
import com.padkeyext.data.english.EnglishBigramIndex
import com.padkeyext.data.english.EnglishDictIndex
import com.padkeyext.data.japanese.JapaneseDictIndex
import com.padkeyext.data.pinyin.AppLatticeLexiconBackend
import com.padkeyext.data.pinyin.AppPinyinDisplayHooks
import com.padkeyext.data.pinyin.AppVModeDataProvider
import com.padkeyext.data.pinyin.ChineseScriptConverter
import com.padkeyext.data.pinyin.PinyinDisplayFormatter
import com.padkeyext.data.pinyin.PinyinLatticeDecoder
import com.padkeyext.data.pinyin.VModeEngine
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.CrashGuard
import com.padkeyext.data.symbol.RadicalDictIndex
import com.padkeyext.ime.PadKeyImeService

class PadKeyExtApp : Application() {

    val database: AppDatabase by lazy { AppDatabase.getInstance(this) }

    override fun onCreate() {
        super.onCreate()
        instance = this
        EngineLog.logger = AndroidEngineLogger
        PinyinDisplayFormatter.hooks = AppPinyinDisplayHooks
        VModeEngine.dataProvider = AppVModeDataProvider
        PinyinLatticeDecoder.defaultBackend = AppLatticeLexiconBackend
        CrashGuard.install(this)
        runCatching { AppPrefs.init(this) }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level < ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) return
        EnglishDictIndex.clearPrefixCache()
        PinyinLatticeDecoder.clearPrefixCache()
        if (!PadKeyImeService.isSessionActive) {
            if (JapaneseDictIndex.loadedCount.value > 0) JapaneseDictIndex.release()
            if (RadicalDictIndex.loadedCount.value > 0) RadicalDictIndex.release()
            if (EnglishBigramIndex.isLoaded()) EnglishBigramIndex.release()
            if (!AppPrefs.settings.value.enableTraditionalChinese && ChineseScriptConverter.isLoaded) {
                ChineseScriptConverter.release()
            }
            if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW &&
                !AppPrefs.settings.value.enableMixedCnEnInput &&
                EnglishDictIndex.isLoaded()
            ) {
                EnglishDictIndex.release()
            }
        }
    }

    companion object {
        @Volatile
        lateinit var instance: PadKeyExtApp
            private set
    }
}
