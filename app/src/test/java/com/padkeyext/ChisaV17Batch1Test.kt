package com.padkeyext

import android.view.HapticFeedbackConstants
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.CrashGuard
import com.padkeyext.data.prefs.CursorGlideMode
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.prefs.SoftHapticStrength
import com.padkeyext.data.symbol.CombinedRadicalQuery
import com.padkeyext.data.symbol.RadicalDictIndex
import com.padkeyext.ime.SoftHapticFeedback
import com.padkeyext.ime.SoftHapticKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

class ChisaV17Batch1Test {

    companion object {
        @JvmStatic
        @BeforeClass
        fun loadRealRadicalDict() {
            val candidates = listOf(
                File("app/src/main/assets/radical_pinyin.bin"),
                File("src/main/assets/radical_pinyin.bin")
            )
            val asset = candidates.firstOrNull { it.exists() }
                ?: error("Could not locate radical_pinyin.bin in ${File(".").absolutePath}")
            asset.inputStream().use { RadicalDictIndex.loadFromGzipStreamForTest(it) }
        }
    }

    @Test
    fun compatHapticChannel_onlyUsesContextClickOrLongPress() {
        val allowed = setOf(
            HapticFeedbackConstants.CONTEXT_CLICK,
            HapticFeedbackConstants.LONG_PRESS
        )
        for (kind in SoftHapticKind.entries) {
            for (strength in SoftHapticStrength.entries) {
                val c = SoftHapticFeedback.resolveConstant(
                    kind = kind,
                    strength = strength,
                    useCompatChannel = true,
                    sdkInt = 37
                )
                assertTrue(
                    "Compat channel must only use CONTEXT_CLICK or LONG_PRESS for $kind/$strength, got $c",
                    c in allowed
                )
            }
        }
        // STRONG char tap distinguishes from LIGHT/STANDARD via LONG_PRESS
        assertEquals(
            HapticFeedbackConstants.CONTEXT_CLICK,
            SoftHapticFeedback.resolveConstant(SoftHapticKind.CHAR_TAP, SoftHapticStrength.STANDARD, true, 37)
        )
        assertEquals(
            HapticFeedbackConstants.LONG_PRESS,
            SoftHapticFeedback.resolveConstant(SoftHapticKind.CHAR_TAP, SoftHapticStrength.STRONG, true, 37)
        )
    }

    @Test
    fun standardHapticChannel_neverUsesKeyboardTapAndIsGraded() {
        for (kind in SoftHapticKind.entries) {
            for (strength in SoftHapticStrength.entries) {
                val c = SoftHapticFeedback.resolveConstant(
                    kind = kind,
                    strength = strength,
                    useCompatChannel = false,
                    sdkInt = 35
                )
                assertFalse(
                    "Must never emit KEYBOARD_TAP(3) for $kind/$strength",
                    c == HapticFeedbackConstants.KEYBOARD_TAP
                )
            }
        }
        assertEquals(
            HapticFeedbackConstants.CLOCK_TICK,
            SoftHapticFeedback.resolveConstant(SoftHapticKind.CHAR_TAP, SoftHapticStrength.LIGHT, false, 35)
        )
        assertEquals(
            HapticFeedbackConstants.VIRTUAL_KEY,
            SoftHapticFeedback.resolveConstant(SoftHapticKind.CHAR_TAP, SoftHapticStrength.STANDARD, false, 35)
        )
        assertEquals(
            HapticFeedbackConstants.LONG_PRESS,
            SoftHapticFeedback.resolveConstant(SoftHapticKind.CHAR_TAP, SoftHapticStrength.STRONG, false, 35)
        )
        assertEquals(
            HapticFeedbackConstants.CONTEXT_CLICK,
            SoftHapticFeedback.resolveConstant(SoftHapticKind.BACKSPACE_OR_FN, SoftHapticStrength.LIGHT, false, 35)
        )
        assertEquals(
            HapticFeedbackConstants.VIRTUAL_KEY,
            SoftHapticFeedback.resolveConstant(SoftHapticKind.BACKSPACE_OR_FN, SoftHapticStrength.STANDARD, false, 35)
        )
        assertEquals(
            HapticFeedbackConstants.LONG_PRESS,
            SoftHapticFeedback.resolveConstant(SoftHapticKind.BACKSPACE_OR_FN, SoftHapticStrength.STRONG, false, 35)
        )
    }

    @Test
    fun crashGuardRingBuffer_capsAt80AndPreservesLatest() {
        CrashGuard.clearEvents()
        for (i in 1..105) {
            CrashGuard.logEvent("TEST", "ev=$i")
        }
        val events = CrashGuard.getRecentEvents()
        assertEquals(80, events.size)
        assertTrue(events.first().endsWith("[TEST] ev=26"))
        assertTrue(events.last().endsWith("[TEST] ev=105"))
        CrashGuard.clearEvents()
        assertTrue(CrashGuard.getRecentEvents().isEmpty())
    }

    @Test
    fun radicalTonePinyinExtraction_handlesMultiReadingsAndUmlaut() {
        assertEquals(listOf("lin"), RadicalDictIndex.extractPlainPinyins("lín/lìn"))
        assertEquals(listOf("lv", "lu"), RadicalDictIndex.extractPlainPinyins("lǜ/lù"))
        assertEquals(listOf("hao"), RadicalDictIndex.extractPlainPinyins("hǎo/hào"))
        assertEquals(listOf("nv"), RadicalDictIndex.extractPlainPinyins("nǚ"))
        assertEquals(listOf("shuo", "shui"), RadicalDictIndex.extractPlainPinyins("shuō/shuì"))
    }

    @Test
    fun radicalCombinedQueryParser_distinguishesSeparatorFromNvLv() {
        assertEquals(CombinedRadicalQuery("mu", "lin"), RadicalDictIndex.parseCombinedQuery("muvlin"))
        assertEquals(CombinedRadicalQuery("jin", "xin"), RadicalDictIndex.parseCombinedQuery("jinvxin"))
        assertEquals(CombinedRadicalQuery("ren", "ni"), RadicalDictIndex.parseCombinedQuery("renvni"))
        assertEquals(CombinedRadicalQuery("shui'mu", "lin"), RadicalDictIndex.parseCombinedQuery("shui'muvlin"))
        assertEquals(CombinedRadicalQuery("2mu", "lin"), RadicalDictIndex.parseCombinedQuery("2muvlin"))
        assertEquals(CombinedRadicalQuery("nv", "hao"), RadicalDictIndex.parseCombinedQuery("nvvhao"))
        assertEquals(CombinedRadicalQuery("lv", "lu"), RadicalDictIndex.parseCombinedQuery("lvvlu"))
        assertEquals(CombinedRadicalQuery("mu", ""), RadicalDictIndex.parseCombinedQuery("muv"))

        assertNull(RadicalDictIndex.parseCombinedQuery("nv"))
        assertNull(RadicalDictIndex.parseCombinedQuery("nvzi"))
        assertNull(RadicalDictIndex.parseCombinedQuery("shinv"))
        assertNull(RadicalDictIndex.parseCombinedQuery("lv"))
    }

    @Test
    fun radicalCombinedSearch_umuvlinAndMultiPartsAndFuzzyPinyin() {
        val strict = PadKeySettings(fuzzyRetroflex = false, fuzzyNasal = false, fuzzyInitialNLFR = false)
        val res = RadicalDictIndex.search("muvlin", emptyMap(), settings = strict)
        val chars = res.map { it.symbol }
        assertTrue("Expected 林 in top results for muvlin, got ${chars.take(10)}", "林" in chars.take(5))
        assertTrue("Expected 淋 in results for muvlin, got ${chars.take(15)}", "淋" in chars.take(15))
        assertTrue("Expected 霖 in results for muvlin, got ${chars.take(15)}", "霖" in chars.take(15))
        assertFalse("淋/林 query should not return non-mu char 磷", "磷" in chars)

        val shuiMuLin = RadicalDictIndex.search("shuimuvlin", emptyMap(), settings = strict)
        assertEquals("淋", shuiMuLin.firstOrNull()?.symbol)

        val nvHao = RadicalDictIndex.search("nvvhao", emptyMap(), settings = strict)
        assertTrue("Expected 好 in nvvhao results", "好" in nvHao.take(5).map { it.symbol })

        val jinXin = RadicalDictIndex.search("jinvxin", emptyMap(), settings = strict)
        assertTrue("Expected 鑫 in jinvxin results", "鑫" in jinXin.take(10).map { it.symbol })

        // Prefix pronunciation while still typing: `muvl` -> includes 林
        val prefixPy = RadicalDictIndex.search("muvl", emptyMap(), settings = strict)
        assertTrue("Expected 林 in muvl prefix results", "林" in prefixPy.take(15).map { it.symbol })

        // Fuzzy nasal pronunciation: `muvling` -> finds 林 when fuzzyNasal is enabled
        val fuzzyNasal = PadKeySettings(fuzzyRetroflex = false, fuzzyNasal = true, fuzzyInitialNLFR = false)
        val fuzzyRes = RadicalDictIndex.search("muvling", emptyMap(), settings = fuzzyNasal)
        assertTrue("Expected 林 in fuzzy muvling results", "林" in fuzzyRes.take(20).map { it.symbol })
    }

    @Test
    fun radicalFuzzyComponentSpelling_respectsFuzzySettings() {
        val fuzzyRetro = PadKeySettings(fuzzyRetroflex = true, fuzzyNasal = false, fuzzyInitialNLFR = false)
        val strict = PadKeySettings(fuzzyRetroflex = false, fuzzyNasal = false, fuzzyInitialNLFR = false)

        // `suisuisui` and `3sui` -> fuzzy `shuishuishui` -> 淼
        val fuzzyMiao = RadicalDictIndex.search("suisuisui", emptyMap(), settings = fuzzyRetro)
        assertTrue("Expected 淼 for fuzzy suisuisui, got ${fuzzyMiao.take(5).map { it.symbol }}", "淼" in fuzzyMiao.take(5).map { it.symbol })
        val fuzzy3Sui = RadicalDictIndex.search("3sui", emptyMap(), settings = fuzzyRetro)
        assertTrue("Expected 淼 for fuzzy 3sui, got ${fuzzy3Sui.take(5).map { it.symbol }}", "淼" in fuzzy3Sui.take(5).map { it.symbol })

        // `shanhuo`: exact `山+火` (灵) stays #1, while fuzzy shorthand `san+huo` -> 焱 also surfaces
        val fuzzyYan = RadicalDictIndex.search("shanhuo", emptyMap(), settings = fuzzyRetro)
        assertEquals("灵", fuzzyYan.firstOrNull()?.symbol)
        assertTrue("Expected 焱 for fuzzy shanhuo, got ${fuzzyYan.take(20).map { it.symbol }}", "焱" in fuzzyYan.take(20).map { it.symbol })

        // `shilu` -> fuzzy `si'lu` -> 绿
        val fuzzyLv = RadicalDictIndex.search("shilu", emptyMap(), settings = fuzzyRetro)
        assertTrue("Expected 绿 for fuzzy shilu, got ${fuzzyLv.take(10).map { it.symbol }}", "绿" in fuzzyLv.take(10).map { it.symbol })

        // Strict mode should NOT falsely expand `suisuisui` into 淼
        val strictMiao = RadicalDictIndex.search("suisuisui", emptyMap(), settings = strict)
        assertFalse("Strict mode should not match 淼 for suisuisui", "淼" in strictMiao.map { it.symbol })
    }

    @Test
    fun cursorGlideBottomBarMode_codesAndLayoutJsonRoundTrip() {
        assertEquals(CursorGlideMode.SPACE_ONLY, CursorGlideMode.fromCode(0))
        assertEquals(CursorGlideMode.FULL_KEYBOARD, CursorGlideMode.fromCode(1))
        assertEquals(CursorGlideMode.OFF, CursorGlideMode.fromCode(2))
        assertEquals(CursorGlideMode.BOTTOM_BAR, CursorGlideMode.fromCode(3))

        val s = PadKeySettings(cursorGlideMode = CursorGlideMode.BOTTOM_BAR)
        val json = AppPrefs.exportSoftLayoutProfileJson(s)
        assertTrue(json.contains("\"cursorGlideMode\": 3"))
        assertTrue(AppPrefs.importSoftLayoutProfileJson(json))
        assertEquals(CursorGlideMode.BOTTOM_BAR, AppPrefs.settings.value.cursorGlideMode)
    }
}
