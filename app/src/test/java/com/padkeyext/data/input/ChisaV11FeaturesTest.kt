package com.padkeyext.data.input

import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.SoftToolbarItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChisaV11FeaturesTest {

    @Test
    fun mathOperatorAutoSpaceFormatsEquationsWithoutBreakingNegativesOrUrls() {
        // Simulate typing: 1 + 2 * 3 = 7
        val buf = StringBuilder()
        for (ch in listOf("1", "+", "2", "*", "3", "=", "7")) {
            val out = SmartInputHelper.applyAutoSpaceAroundMathOperators(buf.toString(), ch, enabled = true)
            buf.append(out)
        }
        assertEquals("1 + 2 * 3 = 7", buf.toString())

        // Negative number at start of line: -5
        val negStart = StringBuilder()
        for (ch in listOf("-", "5")) {
            negStart.append(SmartInputHelper.applyAutoSpaceAroundMathOperators(negStart.toString(), ch, enabled = true))
        }
        assertEquals("-5", negStart.toString())

        // Negative number after = : x = -5
        val negAfterEq = StringBuilder()
        for (ch in listOf("x", "=", "-", "5")) {
            negAfterEq.append(SmartInputHelper.applyAutoSpaceAroundMathOperators(negAfterEq.toString(), ch, enabled = true))
        }
        assertEquals("x = -5", negAfterEq.toString())

        // URL must remain untouched: https://a.b/c-d?k=1
        val url = StringBuilder()
        for (ch in "https://a.b/c-d?k=1".map { it.toString() }) {
            url.append(SmartInputHelper.applyAutoSpaceAroundMathOperators(url.toString(), ch, enabled = true))
        }
        assertEquals("https://a.b/c-d?k=1", url.toString())

        // Compound operator ++ stays together
        assertEquals("+", SmartInputHelper.applyAutoSpaceAroundMathOperators("i +", "+", enabled = true))
    }

    @Test
    fun pinyinCursorMapsCleanlyOverApostrophes() {
        assertEquals(0, SmartInputHelper.mapRawCursorToDisplayIndex("nin'h", 0))
        assertEquals(1, SmartInputHelper.mapRawCursorToDisplayIndex("nin'h", 1))
        assertEquals(4, SmartInputHelper.mapRawCursorToDisplayIndex("nin'h", 3))
        assertEquals(5, SmartInputHelper.mapRawCursorToDisplayIndex("nin'h", 4))
    }

    @Test
    fun customLetterLongPressAndToolbarCustomizationPersistInState() {
        AppPrefs.setLetterLongPressMapping('k', "λ")
        assertEquals("λ", AppPrefs.settings.value.letterLongPressMap['K'])

        AppPrefs.setLetterLongPressMapping('K', "")
        assertNull(AppPrefs.settings.value.letterLongPressMap['K'])

        AppPrefs.resetLetterLongPressMappings()
        assertEquals("α", AppPrefs.settings.value.letterLongPressMap['A'])

        AppPrefs.resetSoftToolbarDefaults()
        AppPrefs.moveSoftToolbarItem(SoftToolbarItem.CLIPBOARD.id, -1)
        assertEquals(SoftToolbarItem.CLIPBOARD.id, AppPrefs.settings.value.softToolbarOrder[0])

        AppPrefs.setSoftToolbarItemVisible(SoftToolbarItem.WIDTH.id, false)
        assertTrue(SoftToolbarItem.WIDTH.id in AppPrefs.settings.value.softToolbarHidden)

        AppPrefs.setSoftToolbarAlign(2)
        assertEquals(2, AppPrefs.settings.value.softToolbarAlign)

        AppPrefs.setEnableShiftRightSwipeSelect(true)
        AppPrefs.setEnableSplitSpaceSelect(true)
        AppPrefs.setSplitSpaceSelectOnRight(true)
        assertTrue(AppPrefs.settings.value.enableShiftRightSwipeSelect)
        assertTrue(AppPrefs.settings.value.enableSplitSpaceSelect)
        assertTrue(AppPrefs.settings.value.splitSpaceSelectOnRight)

        AppPrefs.setEnableCandidateTrackpad(true)
        AppPrefs.setCandidateTrackpadOnLeft(true)
        AppPrefs.setCandidateTrackpadWidthDp(142)
        AppPrefs.setEnableSoftHapticFeedback(false)
        AppPrefs.setEnableSoftKeyPopup(false)
        AppPrefs.setSoftFloatingWidthLevel(2)
        AppPrefs.setSoftFloatingOpacityPercent(84)
        AppPrefs.setEnableMixedCnEnInput(false)
        AppPrefs.setEnableEnglishPrediction(false)

        assertTrue(AppPrefs.settings.value.effectiveEnableCandidateTrackpad(true))
        assertTrue(AppPrefs.settings.value.effectiveEnableCandidateTrackpad(false))
        assertTrue(AppPrefs.settings.value.effectiveCandidateTrackpadOnLeft(true))
        assertTrue(AppPrefs.settings.value.effectiveCandidateTrackpadOnLeft(false))
        assertEquals(142, AppPrefs.settings.value.effectiveCandidateTrackpadWidthDp(true))
        assertEquals(142, AppPrefs.settings.value.effectiveCandidateTrackpadWidthDp(false))
        assertFalse(AppPrefs.settings.value.enableSoftHapticFeedback)
        assertFalse(AppPrefs.settings.value.enableSoftKeyPopup)
        assertEquals(2, AppPrefs.settings.value.softFloatingWidthLevel)
        assertEquals(84, AppPrefs.settings.value.softFloatingOpacityPercent)
        assertFalse(AppPrefs.settings.value.enableMixedCnEnInput)
        assertFalse(AppPrefs.settings.value.enableEnglishPrediction)

        // Clamp bounds check
        AppPrefs.setCandidateTrackpadWidthDp(999)
        assertEquals(AppPrefs.MAX_CANDIDATE_TRACKPAD_WIDTH_DP, AppPrefs.settings.value.effectiveCandidateTrackpadWidthDp(true))
        assertEquals(AppPrefs.MAX_CANDIDATE_TRACKPAD_WIDTH_DP, AppPrefs.settings.value.effectiveCandidateTrackpadWidthDp(false))
        AppPrefs.setSoftFloatingOpacityPercent(10)
        assertEquals(AppPrefs.MIN_FLOATING_OPACITY_PERCENT, AppPrefs.settings.value.softFloatingOpacityPercent)

        AppPrefs.resetSoftToolbarDefaults()
        assertFalse(SoftToolbarItem.WIDTH.id in AppPrefs.settings.value.softToolbarHidden)
    }
}
