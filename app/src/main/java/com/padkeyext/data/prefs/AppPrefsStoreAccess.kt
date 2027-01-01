package com.padkeyext.data.prefs

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Shared backing store for [AppPrefs] and its domain-scoped delegated modules.
 * Every settings mutation flows through [updateSettings] so derived UI slices stay consistent.
 */
internal class AppPrefsCoreStore(initialPrefs: SharedPreferences? = null) {

    @Volatile
    var prefs: SharedPreferences? = initialPrefs

    val _settings = MutableStateFlow(
        if (initialPrefs != null) AppPrefsStorage.readSettings(initialPrefs) else PadKeySettings()
    )
    val settings: StateFlow<PadKeySettings> = _settings.asStateFlow()

    val _softKeyboardSettings = MutableStateFlow(_settings.value.toSoftKeyboardSlice())
    val softKeyboardSettings: StateFlow<SoftKeyboardSettingsSlice> = _softKeyboardSettings.asStateFlow()

    val _overlayPanelSettings = MutableStateFlow(_settings.value.toOverlayPanelSlice())
    val overlayPanelSettings: StateFlow<OverlayPanelSettingsSlice> = _overlayPanelSettings.asStateFlow()

    val _candidateBarSettings = MutableStateFlow(_settings.value.toCandidateBarSlice())
    val candidateBarSettings: StateFlow<CandidateBarSettingsSlice> = _candidateBarSettings.asStateFlow()

    val _keyTouchOffsetJson = MutableStateFlow(_settings.value.keyTouchOffsetJson)
    val keyTouchOffsetJsonFlow: StateFlow<String> = _keyTouchOffsetJson.asStateFlow()

    fun current(): PadKeySettings = _settings.value

    private fun syncDerivedSlices(next: PadKeySettings) {
        _softKeyboardSettings.value = next.toSoftKeyboardSlice()
        _overlayPanelSettings.value = next.toOverlayPanelSlice()
        _candidateBarSettings.value = next.toCandidateBarSlice()
        _keyTouchOffsetJson.value = next.keyTouchOffsetJson
    }

    inline fun updateSettings(transform: (PadKeySettings) -> PadKeySettings) {
        _settings.update(transform)
        syncDerivedSlices(_settings.value)
    }

    inline fun editPrefs(block: SharedPreferences.Editor.() -> Unit) {
        prefs?.edit()?.apply {
            block()
            apply()
        }
    }

    inline fun persistAndUpdate(
        edit: SharedPreferences.Editor.() -> Unit,
        transform: (PadKeySettings) -> PadKeySettings
    ) {
        editPrefs(edit)
        updateSettings(transform)
    }

    fun updateSoftProfile(
        isLandscape: Boolean,
        transform: (SoftKeyboardOrientationProfile) -> SoftKeyboardOrientationProfile
    ): SoftKeyboardOrientationProfile {
        val current = _settings.value
        val updated = transform(current.softProfile(isLandscape))
        updateSettings {
            if (isLandscape) {
                current.copy(landscapeSoftProfile = updated)
            } else {
                current.copy(portraitSoftProfile = updated)
            }
        }
        return updated
    }

    fun init(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs != null) return
            val sp = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            prefs = sp
            val loaded = AppPrefsStorage.readSettings(sp)
            updateSettings { loaded }
        }
    }

    fun init(sharedPreferences: SharedPreferences) {
        synchronized(this) {
            prefs = sharedPreferences
            val loaded = AppPrefsStorage.readSettings(sharedPreferences)
            updateSettings { loaded }
        }
    }
}
