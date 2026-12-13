package com.padkeyext

import com.padkeyext.data.db.ClipEntity
import com.padkeyext.data.db.UserWordEntity
import com.padkeyext.data.db.ClipboardRepository
import com.padkeyext.data.input.SmartInputHelper
import com.padkeyext.data.pinyin.ExtensionDictManager
import com.padkeyext.data.pinyin.PinyinFuzzyCorrector
import com.padkeyext.data.pinyin.PinyinBigramIndex
import com.padkeyext.data.pinyin.PinyinDictIndex
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.pinyin.ShuangpinEngine
import com.padkeyext.data.pinyin.ShuangpinScheme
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
    // ---------------------------------------------------------------- engine-refactor-01: single-ruler scoring

    @Test
    fun tier3ExtensionDictNormalizationKeepsCoreWordsAndProperNouns() {
        val codeMap = HashMap<String, MutableList<Pair<String, Int>>>()
        codeMap["meili"] = mutableListOf("镁粒" to 100)
        codeMap["fulilian"] = mutableListOf("芙莉莲" to 2_000)
        try {
            ExtensionDictManager.setEntriesForTest(codeMap, HashMap())

            val meili = query26("meili")
            assertEquals(
                "Common 2-char core word must outrank a Tier-3 normalized 2-char ext entry: $meili",
                "美丽",
                meili.firstOrNull()
            )
            assertTrue("Normalized 2-char ext entry must still be recalled: $meili", "镁粒" in meili)

            val fulilian = query26("fulilian")
            assertEquals(
                "3-char ext-dict proper noun must win #1: $fulilian",
                "芙莉莲",
                fulilian.firstOrNull()
            )
        } finally {
            ExtensionDictManager.setEntriesForTest(emptyMap(), emptyMap())
        }
    }

    @Test
    fun dualAnchorContextExtractionFollowsFunctionWord() {
        val (primary, secondary) = PinyinBigramIndex.extractContextAnchors("那天广州的")
        assertEquals("Primary anchor should be the trailing function char", "的", primary)
        assertEquals("Secondary anchor should be the word before it", "广州", secondary)

        assertEquals("" to "", PinyinBigramIndex.extractContextAnchors(null))
        val (_, nonFunctionSecondary) = PinyinBigramIndex.extractContextAnchors("今天天气")
        assertTrue("Non-function trailing word must not produce a secondary anchor", nonFunctionSecondary.isEmpty())
    }

    @Test
    fun singleClickLearningOfLowFrequencyCharDoesNotBeatCommonChar() {
        try {
            PinyinEngine.updateUserWords(
                listOf(
                    UserWordEntity(
                        code = "jian",
                        word = "键",
                        weight = 60_000,
                        useCount = 1,
                        lastUsedAt = 0L,
                        isCustom = false
                    )
                )
            )
            val cands = query26("jian")
            assertNotEquals(
                "A single learning click on low-frequency 键 must not outrank the common 见: $cands",
                "键",
                cands.firstOrNull()
            )
        } finally {
            PinyinEngine.updateUserWords(emptyList())
        }
    }

    @Test
    fun pureInitialPartialSelectionAndSymbolSlotGating() {
        val sm = PinyinEngine.queryAll("sm", emptyMap(), PadKeySettings()).candidates
        val smTop = sm.firstOrNull() ?: error("No candidates for 'sm'")
        assertFalse(
            "Top-1 for 'sm' must be a Chinese word, not a direct-symbol alias: ${sm.take(8).map { it.text }}",
            smTop.isSymbol
        )
        assertTrue(
            "'sm' must expose consumedLength=1 single chars for partial selection: ${sm.take(12).map { it.text to it.consumedLength }}",
            sm.any { it.consumedLength == 1 && it.text.length == 1 && !it.isSymbol }
        )

        val smf = PinyinEngine.queryAll("smf", emptyMap(), PadKeySettings()).candidates
        assertTrue(
            "'smf' must expose consumedLength=2 prefix words: ${smf.take(16).map { it.text to it.consumedLength }}",
            smf.any { it.consumedLength == 2 && it.text.length >= 2 && !it.isSymbol }
        )
        assertTrue(
            "'smf' must expose consumedLength=1 single chars: ${smf.take(16).map { it.text to it.consumedLength }}",
            smf.any { it.consumedLength == 1 && it.text.length == 1 && !it.isSymbol }
        )
    }
    // ---------------------------------------------------------------- settings-s1: fine-grained settings

    @Test
    fun perPairFuzzyGatingDisablesOnlySelectedNasalPair() {
        val settings = PadKeySettings(fuzzyNasal = true, fuzzyDisabledPairs = setOf("an_ang"))
        val dan = PinyinFuzzyCorrector.expandSyllable("dan", settings).map { it.first }
        assertFalse("Disabled an_ang pair must not produce 'dang': $dan", "dang" in dan)
        val den = PinyinFuzzyCorrector.expandSyllable("den", settings).map { it.first }
        assertTrue("en_eng pair must stay active: $den", "deng" in den)
    }

    @Test
    fun typoToggleDisablesTypoCorrectionCandidates() {
        val off = query26("zhnegde", PadKeySettings(enablePinyinTypoCorrection = false))
        assertFalse(
            "Typo correction disabled must not recall 真的 for 'zhnegde': ${off.take(10)}",
            "真的" in off
        )
        val on = query26("zhnegde", PadKeySettings(enablePinyinTypoCorrection = true))
        assertTrue(
            "Typo correction enabled must recall 真的 for 'zhnegde': ${on.take(10)}",
            "真的" in on
        )
    }

    @Test
    fun fuzzyPairHelperRespectsMasterToggleAndDisabledSet() {
        val defaults = PadKeySettings()
        assertTrue("z_zh follows the fuzzyRetroflex master toggle", defaults.isFuzzyPairEnabled("z_zh"))
        assertFalse(
            "z_zh must be off when the fuzzyRetroflex master toggle is off",
            PadKeySettings(fuzzyRetroflex = false).isFuzzyPairEnabled("z_zh")
        )

        val perPair = PadKeySettings(
            fuzzyNasal = true,
            fuzzyInitialNLFR = true,
            fuzzyDisabledPairs = setOf("an_ang", "f_h")
        )
        assertFalse("Explicitly disabled an_ang must be off", perPair.isFuzzyPairEnabled("an_ang"))
        assertTrue("Sibling en_eng stays on", perPair.isFuzzyPairEnabled("en_eng"))
        assertFalse("Explicitly disabled f_h must be off", perPair.isFuzzyPairEnabled("f_h"))
        assertTrue("Sibling n_l stays on", perPair.isFuzzyPairEnabled("n_l"))
        assertFalse("Unknown pair ids must be off", perPair.isFuzzyPairEnabled("unknown_pair"))
    }

    @Test
    fun softLongPressDelayClampingAndHapticKindToggling() {
        val originalDelay = AppPrefs.settings.value.softLongPressDelayMs
        val originalKinds = AppPrefs.settings.value.disabledSoftHapticKinds
        try {
            AppPrefs.setSoftLongPressDelayMs(50)
            assertEquals(
                "Values below the minimum must clamp",
                AppPrefs.MIN_SOFT_LONG_PRESS_DELAY_MS,
                AppPrefs.settings.value.softLongPressDelayMs
            )
            AppPrefs.setSoftLongPressDelayMs(9_999)
            assertEquals(
                "Values above the maximum must clamp",
                AppPrefs.MAX_SOFT_LONG_PRESS_DELAY_MS,
                AppPrefs.settings.value.softLongPressDelayMs
            )

            AppPrefs.setDisabledSoftHapticKinds(setOf("CHAR_TAP"))
            assertTrue("CHAR_TAP" in AppPrefs.settings.value.disabledSoftHapticKinds)
            AppPrefs.setSoftHapticKindEnabled("LONG_PRESS_OR_FLICK", false)
            assertTrue("LONG_PRESS_OR_FLICK" in AppPrefs.settings.value.disabledSoftHapticKinds)
            AppPrefs.setSoftHapticKindEnabled("CHAR_TAP", true)
            assertFalse("CHAR_TAP" in AppPrefs.settings.value.disabledSoftHapticKinds)
        } finally {
            AppPrefs.setSoftLongPressDelayMs(originalDelay)
            AppPrefs.setDisabledSoftHapticKinds(originalKinds)
        }
    }

    @Test
    fun shuangpinCursorAlignmentAndDisplayModeToggle() {
        // Xiaohe for "岛匿名版": d+c=dao, n+i=ni, m+k=ming, b+j=ban (8 raw keys -> 15 full-pinyin chars)
        val raw = "dcnimkbj"
        val scheme = ShuangpinScheme.XIAOHE
        val decoded = ShuangpinEngine.decode(raw, scheme)
        assertEquals("dao'ni'ming'ban", decoded.fullPinyin)
        assertEquals("dao'ni'ming'ban", decoded.displayPinyin)
        assertEquals("dc'ni'mk'bj", decoded.rawKeyDisplay)

        // End-of-input cursor (rawCursor = 8) MUST land at the end of displayText (15), never mid-word!
        assertEquals(
            decoded.displayPinyin.length,
            SmartInputHelper.mapRawCursorToDisplayIndex(
                display = decoded.displayPinyin,
                rawCursor = raw.length,
                rawInput = raw,
                shuangpinScheme = scheme,
                shuangpinShowRawKeys = false
            )
        )
        assertEquals(
            "dao'ni'ming'ban" to "",
            PinyinEngine.splitDisplayAtCursor(
                raw = raw,
                displayText = decoded.displayPinyin,
                cursorPos = raw.length,
                shuangpinScheme = scheme,
                shuangpinShowRawKeys = false
            )
        )

        // Interior cursor positions map to exact syllable/initial boundaries in full-pinyin display
        assertEquals(0, ShuangpinEngine.mapRawCursorToDisplay(raw, 0, scheme, showRawKeys = false))
        assertEquals(1, ShuangpinEngine.mapRawCursorToDisplay(raw, 1, scheme, showRawKeys = false)) // d|ao'ni'ming'ban
        assertEquals(4, ShuangpinEngine.mapRawCursorToDisplay(raw, 2, scheme, showRawKeys = false)) // dao'|ni'ming'ban
        assertEquals(7, ShuangpinEngine.mapRawCursorToDisplay(raw, 4, scheme, showRawKeys = false)) // dao'ni'|ming'ban
        assertEquals(12, ShuangpinEngine.mapRawCursorToDisplay(raw, 6, scheme, showRawKeys = false)) // dao'ni'ming'|ban
        assertEquals(15, ShuangpinEngine.mapRawCursorToDisplay(raw, 8, scheme, showRawKeys = false)) // dao'ni'ming'ban|

        // Raw-key display mode maps pair boundaries cleanly
        assertEquals(
            "dc'ni'mk'bj" to "",
            PinyinEngine.splitDisplayAtCursor(
                raw = raw,
                displayText = decoded.rawKeyDisplay,
                cursorPos = raw.length,
                shuangpinScheme = scheme,
                shuangpinShowRawKeys = true
            )
        )
        assertEquals(3, ShuangpinEngine.mapRawCursorToDisplay(raw, 2, scheme, showRawKeys = true)) // dc'|ni'mk'bj
        assertEquals(9, ShuangpinEngine.mapRawCursorToDisplay(raw, 6, scheme, showRawKeys = true)) // dc'ni'mk'|bj

        // Inverse tap-to-cursor mapping recovers raw Shuangpin boundaries cleanly
        assertEquals(
            0,
            SmartInputHelper.mapTappedDisplayOffsetToRawCursor(
                rawDisplay = decoded.displayPinyin,
                caretDisplayOffset = 15,
                tappedAnnotatedOffset = 0,
                rawLength = raw.length,
                rawInput = raw,
                shuangpinScheme = scheme,
                shuangpinShowRawKeys = false
            )
        )
        assertEquals(
            4,
            SmartInputHelper.mapTappedDisplayOffsetToRawCursor(
                rawDisplay = decoded.displayPinyin,
                caretDisplayOffset = 15,
                tappedAnnotatedOffset = 7, // right before "ming"
                rawLength = raw.length,
                rawInput = raw,
                shuangpinScheme = scheme,
                shuangpinShowRawKeys = false
            )
        )
        assertEquals(
            8,
            SmartInputHelper.mapTappedDisplayOffsetToRawCursor(
                rawDisplay = decoded.displayPinyin,
                caretDisplayOffset = 15,
                tappedAnnotatedOffset = 16,
                rawLength = raw.length,
                rawInput = raw,
                shuangpinScheme = scheme,
                shuangpinShowRawKeys = false
            )
        )

        // Tab syllable jump steps cleanly by 2-key Shuangpin pairs
        assertEquals(2, PinyinEngine.nextSyllableCursor(raw, 0, forward = true, shuangpinScheme = scheme))
        assertEquals(4, PinyinEngine.nextSyllableCursor(raw, 2, forward = true, shuangpinScheme = scheme))
        assertEquals(6, PinyinEngine.nextSyllableCursor(raw, 4, forward = true, shuangpinScheme = scheme))
        assertEquals(8, PinyinEngine.nextSyllableCursor(raw, 6, forward = true, shuangpinScheme = scheme))
        assertEquals(6, PinyinEngine.nextSyllableCursor(raw, 8, forward = false, shuangpinScheme = scheme))

        // queryAll respects shuangpinDisplayRawKeys while keeping identical decoded candidates
        val fullDisplayResult = PinyinEngine.queryAll(
            rawInput = raw,
            symbolUsage = emptyMap(),
            settings = PadKeySettings(shuangpinScheme = scheme, shuangpinDisplayRawKeys = false)
        )
        val rawKeyDisplayResult = PinyinEngine.queryAll(
            rawInput = raw,
            symbolUsage = emptyMap(),
            settings = PadKeySettings(shuangpinScheme = scheme, shuangpinDisplayRawKeys = true)
        )
        assertEquals("dao'ni'ming'ban", fullDisplayResult.displayInfo.displayText)
        assertEquals("dc'ni'mk'bj", rawKeyDisplayResult.displayInfo.displayText)
        assertEquals(
            fullDisplayResult.candidates.map { it.text },
            rawKeyDisplayResult.candidates.map { it.text }
        )
        assertTrue(
            "Shuangpin query must produce Chinese candidates for $raw",
            fullDisplayResult.candidates.isNotEmpty()
        )
    }
}
