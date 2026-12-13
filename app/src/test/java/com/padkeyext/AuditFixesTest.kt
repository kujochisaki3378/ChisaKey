package com.padkeyext

import com.padkeyext.data.db.ClipEntity
import com.padkeyext.data.db.ClipboardRepository
import com.padkeyext.data.pinyin.PinyinBigramIndex
import com.padkeyext.data.pinyin.PinyinDictIndex
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.pinyin.T9PinyinEngine
import com.padkeyext.data.pinyin.readTextBounded
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.AppUpdateChecker
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.prefs.toOverlayPanelSlice
import com.padkeyext.data.prefs.toSoftKeyboardSlice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException

/**
 * Regression tests for the v1.7.1-beta.1 audit fixes (batches A/B/C):
 * - SemVer pre-release ordering for the update checker
 * - 5-6 syllable main-dictionary direct recall in the 26-key pinyin engine
 * - Custom person-name whitelist inside the multi-word Lattice DAG
 * - T9 person-name filtering + backspace-demotion parity with the 26-key engine
 * - Offline-first Cloud Pinyin default
 * - Bounded HTTP/asset text reads
 *
 * Runs against the REAL production mmap assets (`pinyin_dict.bin` + `pinyin_bigram.bin`).
 */
class AuditFixesTest {

    companion object {
        @JvmStatic
        @BeforeClass
        fun loadRealMmapAssets() {
            val dictFile = listOf(
                File("src/main/assets/pinyin_dict.bin"),
                File("app/src/main/assets/pinyin_dict.bin")
            ).firstOrNull { it.exists() }
                ?: error("Cannot locate pinyin_dict.bin from ${File(".").absolutePath}")
            PinyinDictIndex.loadFromFileForTest(dictFile)

            val bigramFile = listOf(
                File("src/main/assets/pinyin_bigram.bin"),
                File("app/src/main/assets/pinyin_bigram.bin")
            ).firstOrNull { it.exists() }
                ?: error("Cannot locate pinyin_bigram.bin from ${File(".").absolutePath}")
            PinyinBigramIndex.loadFromFileForTest(bigramFile)
        }
    }

    @Before
    fun resetSessionState() {
        PinyinEngine.clearAllDemotionsForTest()
        PinyinBigramIndex.clearUserBigramsForTest()
    }

    private fun query26(code: String, settings: PadKeySettings = PadKeySettings()): List<String> =
        PinyinEngine.queryAll(code, emptyMap(), settings).candidates.map { it.text }

    private fun queryT9(code: String, settings: PadKeySettings = PadKeySettings()): List<String> =
        T9PinyinEngine.query(T9PinyinEngine.pinyinToT9Digits(code), settings = settings).candidates.map { it.text }

    // ---------------------------------------------------------------- A2

    @Test
    fun appUpdateCheckerSemVerPrereleaseOrdering() {
        // Numeric core comparison wins first.
        assertTrue(AppUpdateChecker.isNewerVersion("1.7.1", "1.7.0"))
        assertTrue(AppUpdateChecker.isNewerVersion("1.7.1-beta.1", "1.7.0"))
        assertFalse(AppUpdateChecker.isNewerVersion("1.7.0", "1.7.1-beta.1"))
        assertFalse(AppUpdateChecker.isNewerVersion("1.6.1", "1.7.1"))
        assertFalse(AppUpdateChecker.isNewerVersion("1.7.1", "1.7.1"))

        // Equal core: stable (no '-') beats pre-release.
        assertTrue(AppUpdateChecker.isNewerVersion("1.7.1", "1.7.1-beta.1"))
        assertFalse(AppUpdateChecker.isNewerVersion("1.7.1-beta.1", "1.7.1"))

        // Equal core, both pre-release: numeric tokens compare numerically.
        assertTrue(AppUpdateChecker.isNewerVersion("1.7.1-beta.2", "1.7.1-beta.1"))
        assertFalse(AppUpdateChecker.isNewerVersion("1.7.1-beta.1", "1.7.1-beta.2"))

        // Equal core, both pre-release: rc > beta > alpha.
        assertTrue(AppUpdateChecker.isNewerVersion("1.7.1-rc.1", "1.7.1-beta.1"))
        assertTrue(AppUpdateChecker.isNewerVersion("1.7.1-beta.1", "1.7.1-alpha.1"))
        assertFalse(AppUpdateChecker.isNewerVersion("1.7.1-beta.1", "1.7.1-rc.1"))
    }

    // ---------------------------------------------------------------- A6

    @Test
    fun appPrefsDefaultDisablesCloudPinyin() {
        assertFalse(
            "Cloud Pinyin must be offline-first (disabled by default)",
            PadKeySettings().enableCloudPinyin
        )
    }

    @Test
    fun extensionDictReadTextBoundedEnforcesByteCapCleanly() {
        val payload = "输入法".repeat(30) // 270 UTF-8 bytes
        val bytes = payload.toByteArray(Charsets.UTF_8)
        assertEquals(payload, readTextBounded(ByteArrayInputStream(bytes), 1024))

        val error = assertThrows(IOException::class.java) {
            readTextBounded(ByteArrayInputStream(bytes), 100)
        }
        assertNotNull("Bounded reader should throw a clear IOException", error.message)
        assertTrue(
            "Exception message should mention the byte cap: ${error.message}",
            error.message?.contains("100") == true
        )
    }

    // ---------------------------------------------------------------- B7

    @Test
    fun pinyinEngineRecallsFiveAndSixSyllableMainDictWords() {
        // Real 5-6 syllable entries of pinyin_dict.bin (verified via lookupFull below).
        val cases = listOf(
            "xinxiwangruye" to "新希望乳业",
            "xinxiwangliuhe" to "新希望六和",
            "shenbuzhiguibujue" to "神不知鬼不觉",
            "yilixiangshihui" to "一力降十会"
        )
        val present = cases.filter { (code, word) ->
            PinyinDictIndex.lookupFull(code).any { it.word == word && it.syllableCount in 5..6 }
        }
        assertTrue(
            "Real pinyin_dict.bin must contain 5-6 syllable main-dict entries",
            present.isNotEmpty()
        )
        for ((code, word) in present) {
            val candidates = query26(code)
            assertTrue(
                "5-6 syllable dict word '$word' should be directly recalled for '$code', top5=${candidates.take(5)}",
                candidates.take(5).contains(word)
            )
        }
    }

    @Test
    fun customPersonNamePreservedInsideSentenceDagWhenFilterOn() {
        // 诸葛亮 is a real low-weight dict entry classified as a person name.
        assertNotNull(
            "Real dict should contain 诸葛亮",
            PinyinDictIndex.lookupFull("zhugeliang").firstOrNull { it.word == "诸葛亮" }
        )
        val sentenceInput = "wohezhugelianghenhao"
        val whitelisted = PinyinEngine.queryAll(
            sentenceInput,
            emptyMap(),
            PadKeySettings(
                hidePersonNameCandidates = true,
                customPersonNames = listOf("诸葛亮")
            )
        ).candidates.map { it.text }
        assertTrue(
            "Custom person name must survive the multi-word sentence DAG: ${whitelisted.take(8)}",
            whitelisted.any { it.contains("诸葛亮") }
        )

        val filtered = PinyinEngine.queryAll(
            sentenceInput,
            emptyMap(),
            PadKeySettings(hidePersonNameCandidates = true, customPersonNames = emptyList())
        ).candidates.map { it.text }
        assertFalse(
            "Filtered person name must not appear in the multi-word sentence DAG: ${filtered.take(8)}",
            filtered.any { it.contains("诸葛亮") }
        )
    }

    // ---------------------------------------------------------------- B9

    @Test
    fun t9PersonNameFilterAndBackspaceDemotionParity() {
        // Person-name filter parity with the 26-key engine.
        val zhugeliang = T9PinyinEngine.pinyinToT9Digits("zhugeliang")
        val filterOn = T9PinyinEngine.query(
            zhugeliang,
            settings = PadKeySettings(hidePersonNameCandidates = true)
        ).candidates.map { it.text }
        assertFalse("T9 must hide noisy person names when filter is ON: ${filterOn.take(6)}", filterOn.contains("诸葛亮"))

        val filterOff = queryT9("zhugeliang")
        assertTrue("T9 must still offer the dict word when filter is OFF: ${filterOff.take(6)}", filterOff.contains("诸葛亮"))

        // Backspace demotion parity: 王位 is top-1 in both engines, and a recorded demotion must drop it.
        val before26 = query26("wangwei")
        val beforeT9 = queryT9("wangwei")
        assertEquals("王位 should be 26-key top-1 before demotion: ${before26.take(5)}", "王位", before26.firstOrNull())
        assertEquals("王位 should be T9 top-1 before demotion: ${beforeT9.take(5)}", "王位", beforeT9.firstOrNull())

        PinyinEngine.recordBackspaceDemotion("wangwei", "王位")

        val after26 = query26("wangwei")
        val afterT9 = queryT9("wangwei")
        assertTrue(
            "Demoted word must lose 26-key top-1: ${after26.take(5)}",
            after26.firstOrNull() != "王位"
        )
        assertTrue(
            "Demoted word must lose T9 top-1: ${afterT9.take(5)}",
            afterT9.firstOrNull() != "王位"
        )
        assertTrue(
            "Demoted word must rank lower in T9: before=${beforeT9.indexOf("王位")} after=${afterT9.indexOf("王位")}",
            afterT9.indexOf("王位") > beforeT9.indexOf("王位") || afterT9.indexOf("王位") < 0
        )
    }

    // ---------------------------------------------------------------- Part 3 (arch split): sliced settings

    @Test
    fun softKeyboardAndOverlaySlicesIgnorePersistenceOnlyFields() {
        val base = PadKeySettings()
        val persistenceOnlyChanged = base.copy(
            keyTouchOffsetJson = """{"a":{"dx":1.0,"dy":2.0}}""",
            lastHotwordSyncTime = 123_456L,
            overlayPosX = 40,
            overlayPosY = 50,
            idlePillPosX = 7,
            idlePillPosY = 9,
            enabledExtDictPacks = setOf("chem"),
            onboardingPlaygroundCompleted = true,
            launcherIconStyle = "light",
            customPersonNames = listOf("林千纱")
        )
        assertEquals(
            "keyTouchOffsetJson & other persistence-only fields must NOT change the keyboard slice",
            base.toSoftKeyboardSlice(),
            persistenceOnlyChanged.toSoftKeyboardSlice()
        )
        assertEquals(
            "persistence-only fields must NOT change the overlay-panel slice",
            base.toOverlayPanelSlice(),
            persistenceOnlyChanged.toOverlayPanelSlice()
        )
    }

    @Test
    fun slicesReactToThemeAndLayoutChanges() {
        val base = PadKeySettings()

        assertNotEquals(
            "theme color must change the keyboard slice",
            base.toSoftKeyboardSlice(),
            base.copy(kbThemeAccentColor = 0xFF123456.toInt()).toSoftKeyboardSlice()
        )
        assertNotEquals(
            "number-row flag must change the keyboard slice",
            base.toSoftKeyboardSlice(),
            base.copy(softShowNumberRow = true).toSoftKeyboardSlice()
        )
        assertNotEquals(
            "orientation profile must change the keyboard slice",
            base.toSoftKeyboardSlice(),
            base.copy(
                landscapeSoftProfile = base.landscapeSoftProfile.copy(splitHalfPercent = 30)
            ).toSoftKeyboardSlice()
        )
        assertNotEquals(
            "theme color must change the overlay-panel slice",
            base.toOverlayPanelSlice(),
            base.copy(kbThemeKeyColor = 0xFF010203.toInt()).toOverlayPanelSlice()
        )
        assertNotEquals(
            "symbol-panel flag must change the overlay-panel slice",
            base.toOverlayPanelSlice(),
            base.copy(symbolTrackpadSameSideAsTabs = true).toOverlayPanelSlice()
        )
        assertNotEquals(
            "chinese layout must change the overlay-panel slice",
            base.toOverlayPanelSlice(),
            base.copy(chineseKeyLayout = ChineseKeyLayout.T9_9).toOverlayPanelSlice()
        )
    }

    // ---------------------------------------------------------------- Part 3 (arch split): shared clipboard repository

    @Test
    fun clipboardRepositoryFiltersSortsAndMapsQueueOrder() {
        val now = 1_700_000_000_000L
        val pinned = ClipEntity(
            id = 3L,
            text = "Pinned Note",
            isPinned = true,
            createdAt = now - 9_000L,
            updatedAt = now - 9_000L
        )
        val older = ClipEntity(
            id = 1L,
            text = "Alpha Beta",
            createdAt = now - 5_000L,
            updatedAt = now - 3_000L
        )
        val newer = ClipEntity(
            id = 2L,
            text = "alpha gamma",
            createdAt = now - 2_000L,
            updatedAt = now - 1_000L
        )
        val clips = listOf(older, newer, pinned)

        // Empty query: pinned first, then updatedAt descending. Queue order is 1-based, 0 = absent.
        val all = ClipboardRepository.buildFilteredClipItems(
            cachedClips = clips,
            query = "",
            tabIndex = 0,
            pasteQueueOrderById = mapOf(1L to 2, 3L to 1),
            now = now
        )
        assertEquals(
            "Pinned clips must sort first, then by updatedAt descending",
            listOf(3L, 2L, 1L),
            all.map { it.id }
        )
        assertEquals(
            "Queue order must be the 1-based paste-queue index (0 when absent)",
            listOf(1, 0, 2),
            all.map { it.queueOrder }
        )

        // Query matching stays case-insensitive (and trims) while pinned-first survives filtering.
        val filtered = ClipboardRepository.buildFilteredClipItems(
            cachedClips = clips,
            query = " ALPHA ",
            tabIndex = 0,
            pasteQueueOrderById = emptyMap(),
            now = now
        )
        assertEquals(
            "Query must match case-insensitively and drop non-matching rows",
            listOf(2L, 1L),
            filtered.map { it.id }
        )
        assertTrue(
            "Filtered previews must keep their original text",
            filtered.single { it.id == 2L }.text == "alpha gamma"
        )
        assertFalse("No filtered row may be reported as pinned", filtered.any { it.isPinned })

        // tabIndex == 1 is the pinned-only tab.
        val pinnedTab = ClipboardRepository.buildFilteredClipItems(
            cachedClips = clips,
            query = "",
            tabIndex = 1,
            pasteQueueOrderById = emptyMap(),
            now = now
        )
        assertEquals("Pin tab must contain only pinned rows", listOf(3L), pinnedTab.map { it.id })
        assertTrue(
            "Pin tab stays pinned-only even when the query matches unpinned rows",
            ClipboardRepository.buildFilteredClipItems(
                cachedClips = clips,
                query = "alpha",
                tabIndex = 1,
                pasteQueueOrderById = emptyMap(),
                now = now
            ).isEmpty()
        )
    }

    // ---------------------------------------------------------------- Part 3 (arch split): sliced settings sync

    @Test
    fun softKeyboardSettingsSliceTracksSettersButIgnoresSilentTouchOffsets() {
        // AppPrefs setters only touch nullable SharedPreferences, so they run without an Android context.
        val originalNumberRow = AppPrefs.settings.value.softShowNumberRow
        val originalOffsetJson = AppPrefs.settings.value.keyTouchOffsetJson
        try {
            AppPrefs.setSoftShowNumberRow(true)
            assertTrue(
                "A keyboard-field setter must be visible in AppPrefs.softKeyboardSettings synchronously",
                AppPrefs.softKeyboardSettings.value.softShowNumberRow
            )

            val sliceBeforeSilentWrite = AppPrefs.softKeyboardSettings.value
            val offsetBeforeSilentWrite = AppPrefs.settings.value.keyTouchOffsetJson

            AppPrefs.setKeyTouchOffsetJsonSilent("""{"a":{"dx":1.0}}""")

            assertEquals(
                "Silent touch-offset persistence (B10) must not emit to AppPrefs.settings",
                offsetBeforeSilentWrite,
                AppPrefs.settings.value.keyTouchOffsetJson
            )
            assertEquals(
                "Silent touch-offset persistence must not change the keyboard slice",
                sliceBeforeSilentWrite,
                AppPrefs.softKeyboardSettings.value
            )
        } finally {
            AppPrefs.setSoftShowNumberRow(originalNumberRow)
            AppPrefs.setKeyTouchOffsetJson(originalOffsetJson)
        }
    }
}
