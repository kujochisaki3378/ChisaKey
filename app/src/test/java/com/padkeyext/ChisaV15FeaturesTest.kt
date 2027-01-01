package com.padkeyext

import com.padkeyext.data.pinyin.PinyinBigramIndex
import com.padkeyext.data.pinyin.PinyinDictIndex
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.pinyin.T9PinyinEngine
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.CursorGlideMode
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.prefs.PostDeleteMode
import com.padkeyext.data.prefs.SoftBottomKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

class ChisaV15FeaturesTest {

    companion object {
        private val container = AppContainer.createIsolated()

        @JvmStatic
        @BeforeClass
        fun loadRealMmapAssets() {
            AppContainer.install(container)
            val dictFile = listOf(
                File("src/main/assets/pinyin_dict.bin"),
                File("app/src/main/assets/pinyin_dict.bin")
            ).firstOrNull { it.exists() }
                ?: error("Cannot locate pinyin_dict.bin from ${File(".").absolutePath}")
            container.pinyinDictIndex.loadFromFile(dictFile)

            val bigramFile = listOf(
                File("src/main/assets/pinyin_bigram.bin"),
                File("app/src/main/assets/pinyin_bigram.bin")
            ).firstOrNull { it.exists() }
                ?: error("Cannot locate pinyin_bigram.bin from ${File(".").absolutePath}")
            container.pinyinBigramIndex.loadFromFile(bigramFile)

            val lmFile = listOf(
                File("src/main/assets/pinyin_lm.bin"),
                File("app/src/main/assets/pinyin_lm.bin")
            ).firstOrNull { it.exists() }
            if (lmFile != null) {
                container.collocationLm.loadBuiltInFromFile(lmFile)
            }
        }
    }

    private val engine get() = container.pinyinEngine
    private val t9Engine get() = container.t9PinyinEngine

    @Before
    fun resetSessionState() {
        AppContainer.install(container)
        engine.clearAllDemotions()
        container.pinyinBigramIndex.clearUserBigrams()
    }

    @Test
    fun compact14And18Layouts_coverAll26LettersWithDistinctKeys() {
        val keys14 = T9PinyinEngine.layout14Rows.flatten()
        assertEquals(14, keys14.size)
        assertEquals(14, keys14.map { it.keyChar }.toSet().size)
        val letters14 = keys14.flatMap { it.letters.toList() }
        assertEquals(('a'..'z').toSet(), letters14.toSet())
        assertEquals(26, letters14.size)

        val keys18 = T9PinyinEngine.layout18Rows.flatten()
        assertEquals(18, keys18.size)
        assertEquals(18, keys18.map { it.keyChar }.toSet().size)
        val letters18 = keys18.flatMap { it.letters.toList() }
        assertEquals(('a'..'z').toSet(), letters18.toSet())
        assertEquals(26, letters18.size)
    }

    @Test
    fun compact14KeyDecoder_decodesCommonChinesePhrases() {
        val nihaoKeys = T9PinyinEngine.pinyinToLayoutKeys("nihao", ChineseKeyLayout.COMPACT_14)
        val res1 = t9Engine.queryForLayout(nihaoKeys, ChineseKeyLayout.COMPACT_14)
        assertTrue(
            "14-key '$nihaoKeys' should decode 你好 in top 5: ${res1.candidates.take(8).map { it.text }}",
            res1.candidates.take(5).any { it.text == "你好" }
        )

        val zhongguoKeys = T9PinyinEngine.pinyinToLayoutKeys("zhongguo", ChineseKeyLayout.COMPACT_14)
        val res2 = t9Engine.queryForLayout(zhongguoKeys, ChineseKeyLayout.COMPACT_14)
        assertTrue(
            "14-key '$zhongguoKeys' should decode 中国 in top 5: ${res2.candidates.take(8).map { it.text }}",
            res2.candidates.take(5).any { it.text == "中国" }
        )
    }

    @Test
    fun compact18KeyDecoder_decodesCommonChinesePhrases() {
        val nihaoKeys = T9PinyinEngine.pinyinToLayoutKeys("nihao", ChineseKeyLayout.COMPACT_18)
        val res1 = t9Engine.queryForLayout(nihaoKeys, ChineseKeyLayout.COMPACT_18)
        assertTrue(
            "18-key '$nihaoKeys' should decode 你好 in top 3: ${res1.candidates.take(6).map { it.text }}",
            res1.candidates.take(3).any { it.text == "你好" }
        )

        val jintianKeys = T9PinyinEngine.pinyinToLayoutKeys("jintian", ChineseKeyLayout.COMPACT_18)
        val res2 = t9Engine.queryForLayout(jintianKeys, ChineseKeyLayout.COMPACT_18)
        assertTrue(
            "18-key '$jintianKeys' should decode 今天 in top 3: ${res2.candidates.take(6).map { it.text }}",
            res2.candidates.take(3).any { it.text == "今天" }
        )
    }

    @Test
    fun multiCharPostDeleteCorrection_offersWholeWordReplacementsWithReplaceBeforeCount() {
        // User committed "事实" (shishi) and pressed backspace once -> deleted '实', '事' remains before cursor
        val corrections = engine.queryPostDeleteCorrections(
            deletedChar = '实',
            textBeforeCursor = "这件事",
            limit = 18,
            recentWord = "事实",
            recentPinyinCode = "shishi"
        )
        val multiReplacements = corrections.filter { it.replaceBeforeCount == 1 && it.commitText.length == 2 }
        assertTrue(
            "Should include multi-char same-pinyin replacement with replaceBeforeCount=1: ${corrections.map { "${it.text}(-${it.replaceBeforeCount})" }}",
            multiReplacements.isNotEmpty()
        )
        assertFalse(
            "Should NOT suggest the exact rejected word '事实'",
            corrections.any { it.commitText == "事实" }
        )
        assertTrue(
            "Should also still provide single-char homophones with replaceBeforeCount=0",
            corrections.any { it.replaceBeforeCount == 0 && it.commitText.length == 1 }
        )
    }

    @Test
    fun softAndHardwareInputSettings_respectSyncAndIndependentModes() {
        val synced = PadKeySettings(
            syncSoftHwInputSettings = true,
            enableNextWordPrediction = false,
            hwNextWordPrediction = true,
            softPostDeleteMode = PostDeleteMode.RESTORE_PINYIN,
            hwPostDeleteMode = PostDeleteMode.OFF
        )
        assertFalse(synced.effectiveNextWordPrediction(isSoft = true))
        assertFalse(synced.effectiveNextWordPrediction(isSoft = false))
        assertEquals(PostDeleteMode.RESTORE_PINYIN, synced.effectivePostDeleteMode(isSoft = true))
        assertEquals(PostDeleteMode.RESTORE_PINYIN, synced.effectivePostDeleteMode(isSoft = false))

        val split = synced.copy(syncSoftHwInputSettings = false)
        assertFalse(split.effectiveNextWordPrediction(isSoft = true))
        assertTrue(split.effectiveNextWordPrediction(isSoft = false))
        assertEquals(PostDeleteMode.RESTORE_PINYIN, split.effectivePostDeleteMode(isSoft = true))
        assertEquals(PostDeleteMode.OFF, split.effectivePostDeleteMode(isSoft = false))
    }

    @Test
    fun bottomRowNormalization_protectsCoreKeysAndPreservesOrder() {
        val hidden = SoftBottomKey.normalizeHidden(setOf("comma", "space", "enter", "period"))
        assertEquals(setOf("comma", "period"), hidden)

        val order = SoftBottomKey.normalizeOrder(listOf("num123", "symbol", "space"))
        assertEquals(SoftBottomKey.defaultOrderIds.size, order.size)
        assertEquals("num123", order[0])
        assertEquals("symbol", order[1])
        assertEquals("space", order[2])
    }

    @Test
    fun softLayoutProfileJson_roundTripsCustomLayoutAndFlickMap() {
        val customProfile = AppPrefs.DEFAULT_LANDSCAPE_PROFILE.copy(
            chineseKeyLayout = ChineseKeyLayout.COMPACT_14,
            showNumberRow = true,
            bottomRowOrder = listOf("num123", "symbol", "comma", "space", "period", "lang", "enter"),
            bottomRowHidden = setOf("comma")
        )
        val custom = PadKeySettings(
            landscapeSoftProfile = customProfile,
            portraitSoftProfile = customProfile,
            cursorGlideMode = CursorGlideMode.SPACE_ONLY,
            cursorGlideTriggerDp = 48,
            softKeyFlickMap = mapOf("q" to "(ﾟ∀。)", "l" to "？")
        )
        val json = AppPrefs.exportSoftLayoutProfileJson(custom)
        assertTrue(json.contains("chisakey_layout_v1"))
        assertTrue(json.contains("compact14"))
        assertTrue(AppPrefs.importSoftLayoutProfileJson(json))
        val imported = AppPrefs.settings.value
        assertEquals(ChineseKeyLayout.COMPACT_14, imported.effectiveChineseKeyLayout(isLandscape = true))
        assertEquals(ChineseKeyLayout.COMPACT_14, imported.effectiveChineseKeyLayout(isLandscape = false))
        assertTrue(imported.effectiveShowNumberRow(isLandscape = true))
        assertTrue(imported.effectiveShowNumberRow(isLandscape = false))
        assertEquals(CursorGlideMode.SPACE_ONLY, imported.cursorGlideMode)
        assertEquals(48, imported.cursorGlideTriggerDp)
        assertEquals("(ﾟ∀。)", imported.softKeyFlickMap["q"])
        assertEquals(setOf("comma"), imported.effectiveBottomRowHidden(isLandscape = true))
        assertEquals(setOf("comma"), imported.effectiveBottomRowHidden(isLandscape = false))
        assertEquals("num123", imported.effectiveBottomRowOrder(isLandscape = true).first())
        assertEquals("num123", imported.effectiveBottomRowOrder(isLandscape = false).first())

        // Reset global AppPrefs state back to clean default after test
        AppPrefs.setChineseKeyLayout(ChineseKeyLayout.QWERTY_26)
        AppPrefs.setSoftShowNumberRow(false)
        AppPrefs.setCursorGlideMode(CursorGlideMode.FULL_KEYBOARD)
        AppPrefs.setCursorGlideTriggerDp(AppPrefs.DEFAULT_CURSOR_GLIDE_TRIGGER_DP)
        AppPrefs.resetSoftKeyFlickMap()
        AppPrefs.resetSoftBottomRow()
    }
}
