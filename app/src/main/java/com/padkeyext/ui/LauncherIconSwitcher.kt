package com.padkeyext.ui

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.padkeyext.data.prefs.AppPrefs

object LauncherIconSwitcher {
    const val STYLE_DARK = "dark"
    const val STYLE_PINK = "pink"

    private const val ALIAS_DARK = "com.padkeyext.ui.LauncherDark"
    private const val ALIAS_PINK = "com.padkeyext.ui.LauncherPink"

    fun currentStyle(context: Context): String {
        val pm = context.packageManager
        val pinkState = pm.getComponentEnabledSetting(ComponentName(context.packageName, ALIAS_PINK))
        return if (pinkState == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) STYLE_PINK else STYLE_DARK
    }

    fun switchTo(context: Context, style: String) {
        val normalized = if (style == STYLE_PINK) STYLE_PINK else STYLE_DARK
        val pm = context.packageManager
        val darkComp = ComponentName(context.packageName, ALIAS_DARK)
        val pinkComp = ComponentName(context.packageName, ALIAS_PINK)

        if (normalized == STYLE_PINK) {
            pm.setComponentEnabledSetting(
                pinkComp,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )
            pm.setComponentEnabledSetting(
                darkComp,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP
            )
        } else {
            pm.setComponentEnabledSetting(
                darkComp,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )
            pm.setComponentEnabledSetting(
                pinkComp,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP
            )
        }
        AppPrefs.setLauncherIconStyle(normalized)
    }
}
