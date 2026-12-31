package com.padkeyext.data.prefs

import com.padkeyext.data.sync.SyncSettingsSanitizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests for phone-portrait one-handed mode: preference parsing, narrow-slice propagation,
 * cloud-sync layout isolation and the OFF -> RIGHT -> LEFT -> OFF cycle.
 */
class SoftOneHandedModeTest {

    @Test
    fun fromPrefParsesKnownValuesAndFallsBackToOff() {
        assertEquals(SoftOneHandedMode.LEFT, SoftOneHandedMode.fromPref("left"))
        assertEquals(SoftOneHandedMode.RIGHT, SoftOneHandedMode.fromPref("RIGHT"))
        assertEquals(SoftOneHandedMode.OFF, SoftOneHandedMode.fromPref("off"))
        assertEquals(SoftOneHandedMode.OFF, SoftOneHandedMode.fromPref(null))
        assertEquals(SoftOneHandedMode.OFF, SoftOneHandedMode.fromPref("garbage"))
    }

    @Test
    fun softKeyboardSlicePropagatesOneHandedMode() {
        assertEquals(
            SoftOneHandedMode.OFF,
            PadKeySettings().toSoftKeyboardSlice().softPortraitOneHandedMode
        )
        val settings = PadKeySettings(softPortraitOneHandedMode = SoftOneHandedMode.LEFT)
        assertEquals(SoftOneHandedMode.LEFT, settings.toSoftKeyboardSlice().softPortraitOneHandedMode)
    }

    @Test
    fun syncSanitizerTreatsOneHandedModeAsLayoutOnly() {
        val raw = mapOf(
            "softPortraitOneHandedMode" to "left",
            "chinesePunctuation" to true
        )
        val general = SyncSettingsSanitizer.sanitizeGeneralSettings(raw)
        assertFalse("softPortraitOneHandedMode" in general)
        assertTrue("chinesePunctuation" in general)

        val layout = SyncSettingsSanitizer.sanitizeLayoutSettings(raw)
        assertEquals("left", layout["softPortraitOneHandedMode"])
    }

    @Test
    fun appPrefsCycleGoesOffRightLeftOffAndPropagatesToSlice() {
        val original = AppPrefs.settings.value.softPortraitOneHandedMode
        try {
            AppPrefs.setSoftPortraitOneHandedMode(SoftOneHandedMode.OFF)
            assertEquals(SoftOneHandedMode.OFF, AppPrefs.settings.value.softPortraitOneHandedMode)

            assertEquals(SoftOneHandedMode.RIGHT, AppPrefs.cycleSoftPortraitOneHandedMode())
            assertEquals(SoftOneHandedMode.RIGHT, AppPrefs.softKeyboardSettings.value.softPortraitOneHandedMode)

            assertEquals(SoftOneHandedMode.LEFT, AppPrefs.cycleSoftPortraitOneHandedMode())
            assertEquals(SoftOneHandedMode.LEFT, AppPrefs.softKeyboardSettings.value.softPortraitOneHandedMode)

            assertEquals(SoftOneHandedMode.OFF, AppPrefs.cycleSoftPortraitOneHandedMode())
            assertEquals(SoftOneHandedMode.OFF, AppPrefs.settings.value.softPortraitOneHandedMode)
        } finally {
            AppPrefs.setSoftPortraitOneHandedMode(original)
        }
    }
}
