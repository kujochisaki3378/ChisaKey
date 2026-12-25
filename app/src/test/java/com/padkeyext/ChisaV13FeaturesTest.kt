package com.padkeyext

import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.InputLanguage
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.input.DynamicKeyHitModel
import com.padkeyext.data.input.KeyHitBounds
import com.padkeyext.data.input.LearnedKeyOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChisaV13FeaturesTest {

    private val sampleRow = listOf(
        KeyHitBounds(id = "ch_a", char = 'a', left = 0f, top = 0f, right = 100f, bottom = 100f),
        KeyHitBounds(id = "ch_s", char = 's', left = 112f, top = 0f, right = 212f, bottom = 100f),
        KeyHitBounds(id = "ch_d", char = 'd', left = 224f, top = 0f, right = 324f, bottom = 100f)
    )

    @Test
    fun resolveKeyHit_eliminatesDeadGapBetweenKeys() {
        // Touch squarely inside the 12px gap between 'a' (right=100) and 's' (left=112)
        val hitLeftSide = DynamicKeyHitModel.resolveKeyHit(
            x = 104f,
            y = 50f,
            keys = sampleRow,
            enablePredictive = false,
            enableAutoLearn = false
        )
        val hitRightSide = DynamicKeyHitModel.resolveKeyHit(
            x = 108f,
            y = 50f,
            keys = sampleRow,
            enablePredictive = false,
            enableAutoLearn = false
        )
        assertNotNull(hitLeftSide)
        assertNotNull(hitRightSide)
        assertEquals('a', hitLeftSide?.char)
        assertEquals('s', hitRightSide?.char)
    }

    @Test
    fun resolveKeyHit_predictiveExpansionFavorsExpectedPinyinVowel() {
        // After typing "zh", 'a' is a high-probability pinyin continuation while 's' is invalid.
        val weights = DynamicKeyHitModel.predictNextLetterWeights("zh", InputLanguage.CHINESE)
        assertTrue((weights['a'] ?: 0f) > 0.8f)
        assertEquals(0f, weights['s'] ?: 0f, 0.01f)

        // Touch slightly inside 's' left edge (x = 116f, outside inner core [135..189]) should resolve to 'a'!
        val hit = DynamicKeyHitModel.resolveKeyHit(
            x = 116f,
            y = 50f,
            keys = sampleRow,
            nextWeights = weights,
            enablePredictive = true,
            enableAutoLearn = false
        )
        assertEquals('a', hit?.char)

        // Direct hit inside 's' inner core (x = 162f) must ALWAYS remain 's' (never stolen!)
        val exactHit = DynamicKeyHitModel.resolveKeyHit(
            x = 162f,
            y = 50f,
            keys = sampleRow,
            nextWeights = weights,
            enablePredictive = true,
            enableAutoLearn = false
        )
        assertEquals('s', exactHit?.char)
    }

    @Test
    fun predictNextLetterWeights_boostsUserLearnedVocabularyPrefix() {
        val weights = DynamicKeyHitModel.predictNextLetterWeights(
            composingRaw = "q",
            language = InputLanguage.CHINESE,
            userLearnedPinyins = listOf("qwq", "qiansha")
        )
        assertTrue("Expected learned word 'qwq' to boost 'w'", (weights['w'] ?: 0f) >= 0.5f)
    }

    @Test
    fun autoLearning_emaUpdatesAndClampsOffsetAndRoundTripsJson() {
        val keyA = sampleRow[0] // center = (50, 50), width = 100
        var offset: LearnedKeyOffset? = null
        // User consistently taps 35px right of center
        repeat(40) {
            offset = DynamicKeyHitModel.updateLearnedOffset(offset, touchX = 85f, touchY = 55f, bounds = keyA)
        }
        assertNotNull(offset)
        assertTrue(offset!!.dxFrac > 0.15f)
        assertTrue("Must clamp within MAX_OFFSET_FRAC", offset!!.dxFrac <= DynamicKeyHitModel.MAX_OFFSET_FRAC + 0.0001f)

        val serialized = DynamicKeyHitModel.serializeOffsets(mapOf('a' to offset!!))
        val parsed = DynamicKeyHitModel.parseOffsets(serialized)
        assertEquals(1, parsed.size)
        assertEquals(offset!!.samples, parsed['a']?.samples)
        assertEquals(offset!!.dxFrac, parsed['a']!!.dxFrac, 0.002f)
    }

    @Test
    fun autoLearning_backspaceCorrectionAdaptsFasterThanPositiveSample() {
        val keyA = sampleRow[0]
        val pos = DynamicKeyHitModel.updateLearnedOffset(null, touchX = 80f, touchY = 50f, bounds = keyA, isCorrection = false)
        val corr = DynamicKeyHitModel.updateLearnedOffset(null, touchX = 80f, touchY = 50f, bounds = keyA, isCorrection = true)
        assertTrue("Correction step should learn faster", corr.dxFrac > pos.dxFrac * 2f)
    }

    @Test
    fun appPrefs_v13SettingsDefaultsAndSettersWorkCleanly() {
        val defaults = PadKeySettings()
        assertFalse(defaults.symbolTrackpadSameSideAsTabs)
        assertFalse(defaults.symbolShowTrackpadOnPhone)
        assertFalse(defaults.phoneClipboardPreviewExpanded)
        assertTrue(defaults.effectiveBottomChinEnabled(isLandscape = true))
        assertTrue(defaults.effectiveBottomChinEnabled(isLandscape = false))
        assertEquals(AppPrefs.DEFAULT_BOTTOM_CHIN_HEIGHT_DP, defaults.effectiveBottomChinHeightDp(isLandscape = true))
        assertEquals(AppPrefs.DEFAULT_BOTTOM_CHIN_HEIGHT_DP, defaults.effectiveBottomChinHeightDp(isLandscape = false))
        assertTrue(defaults.enableDynamicKeyHitTarget)
        assertTrue(defaults.enableDynamicKeyHitAutoLearn)

        AppPrefs.setSymbolTrackpadSameSideAsTabs(true)
        AppPrefs.setSoftKeyboardBottomChinHeightDp(999)
        AppPrefs.setKeyTouchOffsetJson("a:120,20,5")
        val updated = AppPrefs.settings.value
        assertTrue(updated.symbolTrackpadSameSideAsTabs)
        assertEquals(AppPrefs.MAX_BOTTOM_CHIN_HEIGHT_DP, updated.effectiveBottomChinHeightDp(isLandscape = true))
        assertEquals(AppPrefs.MAX_BOTTOM_CHIN_HEIGHT_DP, updated.effectiveBottomChinHeightDp(isLandscape = false))
        assertEquals("a:120,20,5", updated.keyTouchOffsetJson)

        AppPrefs.resetKeyTouchOffsets()
        assertEquals("{}", AppPrefs.settings.value.keyTouchOffsetJson)
    }
}
