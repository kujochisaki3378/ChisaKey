package com.padkeyext.data.prefs

interface AppPrefsThemeOps {
    fun setKeyboardThemePreset(
        themeId: String,
        bgColor: Int? = null,
        keyColor: Int? = null,
        fnColor: Int? = null,
        accentColor: Int? = null,
        textColor: Int? = null
    )
    fun setKeyboardKeyCornerDp(cornerDp: Int)
    fun setLauncherIconStyle(style: String)
    fun setSystemLightThemeId(themeId: String)
    fun setSystemDarkThemeId(themeId: String)
    fun saveCustomThemePreset(
        name: String,
        bgColor: Int,
        keyColor: Int,
        fnColor: Int,
        accentColor: Int,
        textColor: Int,
        keyCornerDp: Int
    ): CustomThemePreset
    fun applyCustomThemePreset(preset: CustomThemePreset)
    fun renameCustomThemePreset(id: String, newName: String)
    fun deleteCustomThemePreset(id: String)
}

internal class AppPrefsThemeOpsImpl(
    private val storeProvider: () -> AppPrefsCoreStore
) : AppPrefsThemeOps {

    private val store: AppPrefsCoreStore get() = storeProvider()

    override fun setKeyboardThemePreset(
        themeId: String,
        bgColor: Int?,
        keyColor: Int?,
        fnColor: Int?,
        accentColor: Int?,
        textColor: Int?
    ) {
        val cur = store.current()
        val effBg = bgColor ?: cur.kbThemeBgColor
        val effKey = keyColor ?: cur.kbThemeKeyColor
        val effFn = fnColor ?: cur.kbThemeFnColor
        val effAccent = accentColor ?: cur.kbThemeAccentColor
        val effText = textColor ?: cur.kbThemeTextColor
        store.persistAndUpdate(
            {
                putString(KEY_KB_THEME_ID, themeId)
                putInt(KEY_KB_THEME_BG, effBg)
                putInt(KEY_KB_THEME_KEY, effKey)
                putInt(KEY_KB_THEME_FN, effFn)
                putInt(KEY_KB_THEME_ACCENT, effAccent)
                putInt(KEY_KB_THEME_TEXT, effText)
            },
            {
                it.copy(
                    kbThemeId = themeId,
                    kbThemeBgColor = effBg,
                    kbThemeKeyColor = effKey,
                    kbThemeFnColor = effFn,
                    kbThemeAccentColor = effAccent,
                    kbThemeTextColor = effText
                )
            }
        )
    }

    override fun setKeyboardKeyCornerDp(cornerDp: Int) {
        val clamped = cornerDp.coerceIn(4, 14)
        store.persistAndUpdate(
            { putInt(KEY_KB_KEY_CORNER_DP, clamped) },
            { it.copy(kbKeyCornerDp = clamped) }
        )
    }

    override fun setLauncherIconStyle(style: String) {
        val normalized = if (style == "pink") "pink" else "dark"
        store.persistAndUpdate(
            { putString(KEY_LAUNCHER_ICON_STYLE, normalized) },
            { it.copy(launcherIconStyle = normalized) }
        )
    }

    override fun setSystemLightThemeId(themeId: String) {
        val clean = themeId.trim().ifEmpty { "light" }
        store.persistAndUpdate(
            { putString(KEY_KB_SYSTEM_LIGHT_THEME_ID, clean) },
            { it.copy(kbSystemLightThemeId = clean) }
        )
    }

    override fun setSystemDarkThemeId(themeId: String) {
        val clean = themeId.trim().ifEmpty { "dark" }
        store.persistAndUpdate(
            { putString(KEY_KB_SYSTEM_DARK_THEME_ID, clean) },
            { it.copy(kbSystemDarkThemeId = clean) }
        )
    }

    override fun saveCustomThemePreset(
        name: String,
        bgColor: Int,
        keyColor: Int,
        fnColor: Int,
        accentColor: Int,
        textColor: Int,
        keyCornerDp: Int
    ): CustomThemePreset {
        val cleanName = name.trim().ifEmpty { "自定义预设" }.take(20)
        val id = "user_${System.currentTimeMillis()}"
        val preset = CustomThemePreset(
            id = id,
            name = cleanName,
            bgColor = bgColor,
            keyColor = keyColor,
            fnColor = fnColor,
            accentColor = accentColor,
            textColor = textColor,
            keyCornerDp = keyCornerDp.coerceIn(4, 14)
        )
        store.updateSettings { cur ->
            val next = (listOf(preset) + cur.customThemePresets.filterNot { it.name == cleanName }).take(24)
            store.editPrefs {
                putString(KEY_CUSTOM_THEME_PRESETS, AppPrefsSerialization.serializeCustomThemePresetsJson(next))
            }
            cur.copy(
                customThemePresets = next,
                kbThemeId = preset.id,
                kbThemeBgColor = preset.bgColor,
                kbThemeKeyColor = preset.keyColor,
                kbThemeFnColor = preset.fnColor,
                kbThemeAccentColor = preset.accentColor,
                kbThemeTextColor = preset.textColor,
                kbKeyCornerDp = preset.keyCornerDp
            )
        }
        store.editPrefs {
            putString(KEY_KB_THEME_ID, preset.id)
            putInt(KEY_KB_THEME_BG, preset.bgColor)
            putInt(KEY_KB_THEME_KEY, preset.keyColor)
            putInt(KEY_KB_THEME_FN, preset.fnColor)
            putInt(KEY_KB_THEME_ACCENT, preset.accentColor)
            putInt(KEY_KB_THEME_TEXT, preset.textColor)
            putInt(KEY_KB_KEY_CORNER_DP, preset.keyCornerDp)
        }
        return preset
    }

    override fun applyCustomThemePreset(preset: CustomThemePreset) = store.persistAndUpdate(
        {
            putString(KEY_KB_THEME_ID, preset.id)
            putInt(KEY_KB_THEME_BG, preset.bgColor)
            putInt(KEY_KB_THEME_KEY, preset.keyColor)
            putInt(KEY_KB_THEME_FN, preset.fnColor)
            putInt(KEY_KB_THEME_ACCENT, preset.accentColor)
            putInt(KEY_KB_THEME_TEXT, preset.textColor)
            putInt(KEY_KB_KEY_CORNER_DP, preset.keyCornerDp)
        },
        {
            it.copy(
                kbThemeId = preset.id,
                kbThemeBgColor = preset.bgColor,
                kbThemeKeyColor = preset.keyColor,
                kbThemeFnColor = preset.fnColor,
                kbThemeAccentColor = preset.accentColor,
                kbThemeTextColor = preset.textColor,
                kbKeyCornerDp = preset.keyCornerDp
            )
        }
    )

    override fun renameCustomThemePreset(id: String, newName: String) {
        val clean = newName.trim().take(20)
        if (clean.isEmpty()) return
        store.updateSettings { cur ->
            val next = cur.customThemePresets.map { if (it.id == id) it.copy(name = clean) else it }
            store.editPrefs {
                putString(KEY_CUSTOM_THEME_PRESETS, AppPrefsSerialization.serializeCustomThemePresetsJson(next))
            }
            cur.copy(customThemePresets = next)
        }
    }

    override fun deleteCustomThemePreset(id: String) {
        store.updateSettings { cur ->
            val next = cur.customThemePresets.filterNot { it.id == id }
            val nextThemeId = if (cur.kbThemeId == id) "custom" else cur.kbThemeId
            val nextLightId = if (cur.kbSystemLightThemeId == id) "light" else cur.kbSystemLightThemeId
            val nextDarkId = if (cur.kbSystemDarkThemeId == id) "dark" else cur.kbSystemDarkThemeId
            store.editPrefs {
                putString(KEY_CUSTOM_THEME_PRESETS, AppPrefsSerialization.serializeCustomThemePresetsJson(next))
                if (nextThemeId != cur.kbThemeId) putString(KEY_KB_THEME_ID, nextThemeId)
                if (nextLightId != cur.kbSystemLightThemeId) putString(KEY_KB_SYSTEM_LIGHT_THEME_ID, nextLightId)
                if (nextDarkId != cur.kbSystemDarkThemeId) putString(KEY_KB_SYSTEM_DARK_THEME_ID, nextDarkId)
            }
            cur.copy(
                customThemePresets = next,
                kbThemeId = nextThemeId,
                kbSystemLightThemeId = nextLightId,
                kbSystemDarkThemeId = nextDarkId
            )
        }
    }
}
