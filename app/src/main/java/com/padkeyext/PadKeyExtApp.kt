package com.padkeyext

import android.app.Application
import com.padkeyext.data.db.AppDatabase
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.CrashGuard

class PadKeyExtApp : Application() {

    val database: AppDatabase by lazy { AppDatabase.getInstance(this) }

    override fun onCreate() {
        super.onCreate()
        instance = this
        CrashGuard.install(this)
        runCatching { AppPrefs.init(this) }
    }

    companion object {
        @Volatile
        lateinit var instance: PadKeyExtApp
            private set
    }
}
