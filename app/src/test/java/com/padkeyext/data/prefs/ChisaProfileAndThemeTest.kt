package com.padkeyext.data.prefs

import com.padkeyext.ime.KeyboardThemePresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChisaProfileAndThemeTest {

    @Test
    fun landscapeAndPortraitProfilesAreIndependent() {
        AppPrefs.setSoftSplitEnabled(isLandscape = true, enabled = true)
        AppPrefs.setSoftSplitEnabled(isLandscape = false, enabled = false)
        AppPrefs.setSoftSplitHalfPercent(isLandscape = true, percent = 31)
        AppPrefs.setSoftSplitHalfPercent(isLandscape = false, percent = 41)
        AppPrefs.setSoftHeightLevel(isLandscape = true, level = 2)
        AppPrefs.setSoftHeightLevel(isLandscape = false, level = 0)
        AppPrefs.setSymbolSidebarWidthDp(isLandscape = true, widthDp = 112)
        AppPrefs.setSymbolSidebarWidthDp(isLandscape = false, widthDp = 76)
        AppPrefs.setSymbolTrackpadWidthDp(isLandscape = true, widthDp = 210)
        AppPrefs.setSymbolTrackpadWidthDp(isLandscape = false, widthDp = 140)
        AppPrefs.setSymbolTrackpadOnLeft(isLandscape = true, onLeft = false)
        AppPrefs.setSymbolTrackpadOnLeft(isLandscape = false, onLeft = true)

        val settings = AppPrefs.settings.value
        val land = settings.softProfile(isLandscape = true)
        val port = settings.softProfile(isLandscape = false)

        assertTrue(land.splitEnabled)
        assertFalse(port.splitEnabled)
        assertEquals(31, land.splitHalfPercent)
        assertEquals(41, port.splitHalfPercent)
        assertEquals(2, land.heightLevel)
        assertEquals(0, port.heightLevel)
        assertEquals(112, land.symbolSidebarWidthDp)
        assertEquals(76, port.symbolSidebarWidthDp)
        assertEquals(210, land.symbolTrackpadWidthDp)
        assertEquals(140, port.symbolTrackpadWidthDp)
        assertFalse(land.symbolTrackpadOnLeft)
        assertTrue(port.symbolTrackpadOnLeft)
    }

    @Test
    fun chisaOfficialThemesResolveDarkAndLightCorrectly() {
        val dark = KeyboardThemePresets.resolve(
            themeId = KeyboardThemePresets.ID_CHISA_DARK,
            bgArgb = 0, keyArgb = 0, fnArgb = 0, accentArgb = 0, textArgb = 0,
            cornerDp = 9, systemDark = false
        )
        val pink = KeyboardThemePresets.resolve(
            themeId = KeyboardThemePresets.ID_CHISA_PINK,
            bgArgb = 0, keyArgb = 0, fnArgb = 0, accentArgb = 0, textArgb = 0,
            cornerDp = 9, systemDark = true
        )

        assertTrue(dark.isDark)
        assertFalse(pink.isDark)
        assertNotEquals(dark.panelBg, pink.panelBg)
        assertEquals(KeyboardThemePresets.ID_CHISA_DARK, KeyboardThemePresets.selectablePresets[0].id)
        assertEquals(KeyboardThemePresets.ID_CHISA_PINK, KeyboardThemePresets.selectablePresets[1].id)
    }
}
