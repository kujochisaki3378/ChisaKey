package com.padkeyext

import com.padkeyext.data.db.ClipEntity
import com.padkeyext.data.db.SymbolUsageEntity
import com.padkeyext.data.db.UserBigramEntity
import com.padkeyext.data.db.UserWordEntity
import com.padkeyext.data.db.ClipboardRepository
import com.padkeyext.data.english.EnglishDictIndex
import com.padkeyext.data.english.EnglishEngine
import com.padkeyext.data.input.SmartInputHelper
import com.padkeyext.data.pinyin.ExtensionDictManager
import com.padkeyext.data.pinyin.PinyinFuzzyCorrector
import com.padkeyext.data.pinyin.expandSyllable
import com.padkeyext.data.pinyin.PinyinBigramIndex
import com.padkeyext.data.pinyin.PinyinDictIndex
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.pinyin.ShuangpinEngine
import com.padkeyext.data.pinyin.ShuangpinScheme
import com.padkeyext.data.pinyin.T9PinyinEngine
import com.padkeyext.data.pinyin.readTextBounded
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.AppUpdateChecker
import com.padkeyext.data.prefs.ChisaBackupManager
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.LearnedWordRecord
import com.padkeyext.data.prefs.LearningProfilePayload
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.prefs.PostDeleteMode
import com.padkeyext.data.prefs.SoftBottomKey
import com.padkeyext.data.prefs.SymbolUsageRecord
import com.padkeyext.data.prefs.UserBigramRecord
import com.padkeyext.data.prefs.toOverlayPanelSlice
import com.padkeyext.data.prefs.toSoftKeyboardSlice
import com.padkeyext.data.symbol.CustomLexiconStore
import com.padkeyext.data.symbol.CustomSymbolRecord
import com.padkeyext.data.symbol.SymbolAssetsIndex
import com.padkeyext.data.symbol.SymbolRepository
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

    private val dict get() = container.pinyinDictIndex
    private val bigram get() = container.pinyinBigramIndex
    private val engine get() = container.pinyinEngine
    private val t9Engine get() = container.t9PinyinEngine
    private val extDict get() = container.extensionDictManager
    private val lexiconStore get() = container.customLexiconStore
    private val symbolAssets get() = container.symbolAssetsIndex
    private val symbolRepo get() = container.symbolRepository
    private val enDict get() = container.englishDictIndex
    private val enEngine get() = container.englishEngine
    private val clipRepo get() = container.clipboardRepository

    @Before
    fun resetSessionState() {
        AppContainer.install(container)
        engine.clearAllDemotions()
        bigram.clearUserBigrams()
    }

    private fun query26(code: String, settings: PadKeySettings = PadKeySettings()): List<String> =
        engine.queryAll(code, emptyMap(), settings).candidates.map { it.text }

    private fun queryT9(code: String, settings: PadKeySettings = PadKeySettings()): List<String> =
        t9Engine.query(T9PinyinEngine.pinyinToT9Digits(code), settings = settings).candidates.map { it.text }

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
            dict.lookupFull(code).any { it.word == word && it.syllableCount in 5..6 }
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
            dict.lookupFull("zhugeliang").firstOrNull { it.word == "诸葛亮" }
        )
        val sentenceInput = "wohezhugelianghenhao"
        val whitelisted = engine.queryAll(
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

        val filtered = engine.queryAll(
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
        val filterOn = t9Engine.query(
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

        engine.recordBackspaceDemotion("wangwei", "王位")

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
            base.copy(
                portraitSoftProfile = base.portraitSoftProfile.copy(showNumberRow = true)
            ).toSoftKeyboardSlice()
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
            base.copy(
                portraitSoftProfile = base.portraitSoftProfile.copy(chineseKeyLayout = ChineseKeyLayout.T9_9)
            ).toOverlayPanelSlice()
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
        val all = clipRepo.buildFilteredClipItems(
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
        val filtered = clipRepo.buildFilteredClipItems(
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
        val pinnedTab = clipRepo.buildFilteredClipItems(
            cachedClips = clips,
            query = "",
            tabIndex = 1,
            pasteQueueOrderById = emptyMap(),
            now = now
        )
        assertEquals("Pin tab must contain only pinned rows", listOf(3L), pinnedTab.map { it.id })
        assertTrue(
            "Pin tab stays pinned-only even when the query matches unpinned rows",
            clipRepo.buildFilteredClipItems(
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
        val originalLandNumberRow = AppPrefs.settings.value.effectiveShowNumberRow(isLandscape = true)
        val originalPortNumberRow = AppPrefs.settings.value.effectiveShowNumberRow(isLandscape = false)
        val originalOffsetJson = AppPrefs.settings.value.keyTouchOffsetJson
        try {
            AppPrefs.setSoftShowNumberRow(true)
            assertTrue(
                "A keyboard-field setter must be visible in AppPrefs.softKeyboardSettings synchronously",
                AppPrefs.softKeyboardSettings.value.effectiveShowNumberRow(isLandscape = true) &&
                    AppPrefs.softKeyboardSettings.value.effectiveShowNumberRow(isLandscape = false)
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
            AppPrefs.setSoftShowNumberRow(isLandscape = true, enabled = originalLandNumberRow)
            AppPrefs.setSoftShowNumberRow(isLandscape = false, enabled = originalPortNumberRow)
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
            extDict.setInMemoryEntries(codeMap, HashMap())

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
            extDict.setInMemoryEntries(emptyMap(), emptyMap())
        }
    }

    @Test
    fun dualAnchorContextExtractionFollowsFunctionWord() {
        val (primary, secondary) = bigram.extractContextAnchors("那天广州的")
        assertEquals("Primary anchor should be the trailing function char", "的", primary)
        assertEquals("Secondary anchor should be the word before it", "广州", secondary)

        assertEquals("" to "", bigram.extractContextAnchors(null))
        val (_, nonFunctionSecondary) = bigram.extractContextAnchors("今天天气")
        assertTrue("Non-function trailing word must not produce a secondary anchor", nonFunctionSecondary.isEmpty())
    }

    @Test
    fun singleClickLearningOfLowFrequencyCharDoesNotBeatCommonChar() {
        try {
            engine.updateUserWords(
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
            engine.updateUserWords(emptyList())
        }
    }

    @Test
    fun pureInitialPartialSelectionAndSymbolSlotGating() {
        val sm = engine.queryAll("sm", emptyMap(), PadKeySettings()).candidates
        val smTop = sm.firstOrNull() ?: error("No candidates for 'sm'")
        assertFalse(
            "Top-1 for 'sm' must be a Chinese word, not a direct-symbol alias: ${sm.take(8).map { it.text }}",
            smTop.isSymbol
        )
        assertTrue(
            "'sm' must expose consumedLength=1 single chars for partial selection: ${sm.take(12).map { it.text to it.consumedLength }}",
            sm.any { it.consumedLength == 1 && it.text.length == 1 && !it.isSymbol }
        )

        val smf = engine.queryAll("smf", emptyMap(), PadKeySettings()).candidates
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
        val fullDisplayResult = engine.queryAll(
            rawInput = raw,
            symbolUsage = emptyMap(),
            settings = PadKeySettings(shuangpinScheme = scheme, shuangpinDisplayRawKeys = false)
        )
        val rawKeyDisplayResult = engine.queryAll(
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

    @Test
    fun expandedEmojiDictAndCustomEmojiLifecycle() {
        val emojiFile = listOf(
            File("src/main/assets/emoji_dict.bin"),
            File("app/src/main/assets/emoji_dict.bin")
        ).firstOrNull { it.exists() }
            ?: error("Cannot locate emoji_dict.bin from ${File(".").absolutePath}")

        lexiconStore.clearInMemory()
        try {
            emojiFile.inputStream().use { symbolAssets.loadEmojiFromStream(it) }
            val loaded = symbolAssets.emojiEntries
            assertTrue("Expanded emoji_dict.bin must contain >= 1400 emojis, got ${loaded.size}", loaded.size >= 1400)

            val groups = loaded.map { it.emojiGroup }.filter { it.isNotEmpty() }.toSet()
            assertTrue("Must populate all 8 Unicode emoji groups: $groups", groups.containsAll(setOf("smileys", "people", "animals", "food", "travel", "activities", "objects", "symbols")))

            // Hand-curated aliases remain intact
            assertEquals("😊", symbolAssets.matchEmojiForPinyin("kaixin")?.symbol)
            assertEquals("😂", symbolAssets.matchEmojiForPinyin("xiaoku")?.symbol)
            assertEquals("🐶", symbolAssets.matchEmojiForPinyin("goutou")?.symbol)

            // User can optionally add custom Emoji with custom trigger and it merges into search + pinyin match
            lexiconStore.upsertCustomEmoji(
                CustomSymbolRecord(symbol = "🍉✨", name = "超级吃瓜", triggers = listOf("chaojichigua", "cjcg"))
            )
            assertEquals("🍉✨", symbolAssets.matchEmojiForPinyin("chaojichigua")?.symbol)
            val panelEntries = symbolRepo.search("", SymbolRepository.CAT_EMOJI, emptyMap())
            assertEquals("Custom emoji must surface at top of CAT_EMOJI", "🍉✨", panelEntries.firstOrNull()?.symbol)

            // Hiding a built-in emoji excludes it from match and panel until reset
            lexiconStore.removeOrHideEmoji("🐶", isBuiltIn = true)
            assertTrue("Hidden built-in emoji must not match pinyin", symbolAssets.matchEmojiForPinyin("goutou") == null)
            lexiconStore.resetEmojiDefaults()
            assertEquals("🐶", symbolAssets.matchEmojiForPinyin("goutou")?.symbol)
        } finally {
            lexiconStore.clearInMemory()
        }
    }

    @Test
    fun hardwareIdleSuggestionsMasterSwitchAndIndependentControls() {
        val disabledHw = PadKeySettings(
            syncSoftHwInputSettings = true,
            enableNextWordPrediction = true,
            softPostDeleteMode = PostDeleteMode.CANDIDATES_ONLY,
            enableHwIdleSuggestions = false
        )
        assertTrue("Soft keyboard prediction stays enabled", disabledHw.effectiveNextWordPrediction(isSoft = true))
        assertEquals(PostDeleteMode.CANDIDATES_ONLY, disabledHw.effectivePostDeleteMode(isSoft = true))
        assertFalse("HW prediction must turn off when enableHwIdleSuggestions is false", disabledHw.effectiveNextWordPrediction(isSoft = false))
        assertEquals(PostDeleteMode.OFF, disabledHw.effectivePostDeleteMode(isSoft = false))

        val origSettings = AppPrefs.settings.value
        try {
            AppPrefs.setSyncSoftHwInputSettings(true)
            AppPrefs.setEnableHwIdleSuggestions(true)
            AppPrefs.setHwNextWordPredictionIndependent(false)
            val afterPred = AppPrefs.settings.value
            assertFalse("Toggling HW prediction independently unsyncs soft/HW", afterPred.syncSoftHwInputSettings)
            assertFalse(afterPred.effectiveNextWordPrediction(isSoft = false))
            assertTrue("Soft prediction remains untouched", afterPred.effectiveNextWordPrediction(isSoft = true))

            AppPrefs.setHwPostDeleteModeIndependent(PostDeleteMode.RESTORE_PINYIN)
            assertEquals(PostDeleteMode.RESTORE_PINYIN, AppPrefs.settings.value.effectivePostDeleteMode(isSoft = false))
        } finally {
            AppPrefs.setEnableHwIdleSuggestions(origSettings.enableHwIdleSuggestions)
            AppPrefs.setSyncSoftHwInputSettings(origSettings.syncSoftHwInputSettings)
            AppPrefs.setNextWordPrediction(isSoft = true, enabled = origSettings.enableNextWordPrediction)
            AppPrefs.setPostDeleteMode(isSoft = true, mode = origSettings.softPostDeleteMode)
        }
    }

    @Test
    fun customLexiconRestoreAllPreservesOrReplacesCustomEmojis() {
        lexiconStore.clearInMemory()
        try {
            val initialEmoji = CustomSymbolRecord(symbol = "🧋✨", name = "快乐水", triggers = listOf("kuaileshui"))
            lexiconStore.upsertCustomEmoji(initialEmoji)
            lexiconStore.removeOrHideEmoji("🐶", isBuiltIn = true)
            assertEquals(listOf(initialEmoji), lexiconStore.customEmojis.value)
            assertEquals(setOf("🐶"), lexiconStore.hiddenEmojis.value)

            // Legacy backup without emoji keys passes null -> existing custom/hidden emojis must be preserved.
            lexiconStore.restoreAll(
                customKaomojis = emptyList(),
                hiddenKaomojis = emptySet(),
                customSymbols = emptyList(),
                hiddenSymbols = emptySet(),
                customEmojis = null,
                hiddenEmojis = null
            )
            assertEquals(
                "Legacy backup restore (null emoji section) must preserve existing custom emojis",
                listOf(initialEmoji),
                lexiconStore.customEmojis.value
            )
            assertEquals(
                "Legacy backup restore (null emoji section) must preserve existing hidden emojis",
                setOf("🐶"),
                lexiconStore.hiddenEmojis.value
            )

            // v1.7.2 backup with explicit emoji lists replaces both custom & hidden emojis cleanly.
            val restoredEmoji = CustomSymbolRecord(symbol = "🦊🔥", name = "火狐", triggers = listOf("huohu"))
            lexiconStore.restoreAll(
                customKaomojis = emptyList(),
                hiddenKaomojis = emptySet(),
                customSymbols = emptyList(),
                hiddenSymbols = emptySet(),
                customEmojis = listOf(restoredEmoji),
                hiddenEmojis = setOf("😂")
            )
            assertEquals(listOf(restoredEmoji), lexiconStore.customEmojis.value)
            assertEquals(setOf("😂"), lexiconStore.hiddenEmojis.value)
        } finally {
            lexiconStore.clearInMemory()
        }
    }

    @Test
    fun softKeyboardOrientationProfileSplitsP0AndP1Independently() {
        val orig = AppPrefs.settings.value
        val origLand = orig.landscapeSoftProfile
        val origPort = orig.portraitSoftProfile
        try {
            // Configure distinct landscape vs portrait values across all 10 split P0+P1 settings
            AppPrefs.setSoftKeyboardBottomChinEnabled(isLandscape = true, enabled = false)
            AppPrefs.setSoftKeyboardBottomChinEnabled(isLandscape = false, enabled = true)
            AppPrefs.setSoftKeyboardBottomChinHeightDp(isLandscape = true, heightDp = 30)
            AppPrefs.setSoftKeyboardBottomChinHeightDp(isLandscape = false, heightDp = 46)
            AppPrefs.setSoftBottomChinHorizontalPaddingDp(isLandscape = true, paddingDp = 12)
            AppPrefs.setSoftBottomChinHorizontalPaddingDp(isLandscape = false, paddingDp = 28)

            AppPrefs.setSoftShowNumberRow(isLandscape = true, enabled = true)
            AppPrefs.setSoftShowNumberRow(isLandscape = false, enabled = false)
            AppPrefs.setSoftPinnedPinyinRow(isLandscape = true, enabled = false)
            AppPrefs.setSoftPinnedPinyinRow(isLandscape = false, enabled = true)

            AppPrefs.setEnableCandidateTrackpad(isLandscape = true, enabled = true)
            AppPrefs.setEnableCandidateTrackpad(isLandscape = false, enabled = false)
            AppPrefs.setCandidateTrackpadOnLeft(isLandscape = true, onLeft = true)
            AppPrefs.setCandidateTrackpadOnLeft(isLandscape = false, onLeft = false)
            AppPrefs.setCandidateTrackpadWidthDp(isLandscape = true, widthDp = 192)
            AppPrefs.setCandidateTrackpadWidthDp(isLandscape = false, widthDp = 136)

            val customLandOrder = SoftBottomKey.defaultOrderIds.reversed()
            AppPrefs.setSoftBottomRowOrder(isLandscape = true, orderIds = customLandOrder)
            AppPrefs.setSoftBottomRowOrder(isLandscape = false, orderIds = SoftBottomKey.defaultOrderIds)
            AppPrefs.resetSoftBottomRow(isLandscape = false)
            val hideableKey = SoftBottomKey.entries.first { it.canHide }.id
            if (hideableKey !in AppPrefs.settings.value.effectiveBottomRowHidden(isLandscape = true)) {
                AppPrefs.toggleSoftBottomKeyVisible(isLandscape = true, keyId = hideableKey)
            }

            val s = AppPrefs.settings.value
            val softSlice = s.toSoftKeyboardSlice()
            val overlaySlice = s.toOverlayPanelSlice()

            // Landscape assertions
            assertFalse(s.effectiveBottomChinEnabled(true))
            assertEquals(30, s.effectiveBottomChinHeightDp(true))
            assertEquals(12, s.effectiveBottomChinHorizontalPaddingDp(true))
            assertTrue(s.effectiveShowNumberRow(true))
            assertFalse(s.effectivePinnedPinyinRow(true))
            assertTrue(s.effectiveEnableCandidateTrackpad(true))
            assertTrue(s.effectiveCandidateTrackpadOnLeft(true))
            assertEquals(192, s.effectiveCandidateTrackpadWidthDp(true))
            assertEquals(SoftBottomKey.normalizeOrder(customLandOrder), s.effectiveBottomRowOrder(true))
            assertTrue(hideableKey in s.effectiveBottomRowHidden(true))

            // Portrait assertions (completely independent of landscape)
            assertTrue(s.effectiveBottomChinEnabled(false))
            assertEquals(46, s.effectiveBottomChinHeightDp(false))
            assertEquals(28, s.effectiveBottomChinHorizontalPaddingDp(false))
            assertFalse(s.effectiveShowNumberRow(false))
            assertTrue(s.effectivePinnedPinyinRow(false))
            assertFalse(s.effectiveEnableCandidateTrackpad(false))
            assertFalse(s.effectiveCandidateTrackpadOnLeft(false))
            assertEquals(136, s.effectiveCandidateTrackpadWidthDp(false))
            assertEquals(SoftBottomKey.defaultOrderIds, s.effectiveBottomRowOrder(false))
            assertFalse(hideableKey in s.effectiveBottomRowHidden(false))

            // Slice parity checks
            assertEquals(s.effectiveBottomChinEnabled(true), softSlice.effectiveBottomChinEnabled(true))
            assertEquals(s.effectiveBottomChinEnabled(false), softSlice.effectiveBottomChinEnabled(false))
            assertEquals(s.effectiveShowNumberRow(true), softSlice.effectiveShowNumberRow(true))
            assertEquals(s.effectiveShowNumberRow(false), softSlice.effectiveShowNumberRow(false))
            assertEquals(s.effectivePinnedPinyinRow(true), overlaySlice.effectivePinnedPinyinRow(true))
            assertEquals(s.effectivePinnedPinyinRow(false), overlaySlice.effectivePinnedPinyinRow(false))
            assertEquals(s.effectiveEnableCandidateTrackpad(true), overlaySlice.effectiveEnableCandidateTrackpad(true))
            assertEquals(s.effectiveEnableCandidateTrackpad(false), overlaySlice.effectiveEnableCandidateTrackpad(false))
        } finally {
            AppPrefs.setSoftKeyboardBottomChinEnabled(true, origLand.bottomChinEnabled)
            AppPrefs.setSoftKeyboardBottomChinEnabled(false, origPort.bottomChinEnabled)
            AppPrefs.setSoftKeyboardBottomChinHeightDp(true, origLand.bottomChinHeightDp)
            AppPrefs.setSoftKeyboardBottomChinHeightDp(false, origPort.bottomChinHeightDp)
            AppPrefs.setSoftBottomChinHorizontalPaddingDp(true, origLand.bottomChinHorizontalPaddingDp)
            AppPrefs.setSoftBottomChinHorizontalPaddingDp(false, origPort.bottomChinHorizontalPaddingDp)
            AppPrefs.setSoftShowNumberRow(true, origLand.showNumberRow)
            AppPrefs.setSoftShowNumberRow(false, origPort.showNumberRow)
            AppPrefs.setSoftPinnedPinyinRow(true, origLand.pinnedPinyinRow)
            AppPrefs.setSoftPinnedPinyinRow(false, origPort.pinnedPinyinRow)
            AppPrefs.setEnableCandidateTrackpad(true, origLand.enableCandidateTrackpad)
            AppPrefs.setEnableCandidateTrackpad(false, origPort.enableCandidateTrackpad)
            AppPrefs.setCandidateTrackpadOnLeft(true, origLand.candidateTrackpadOnLeft)
            AppPrefs.setCandidateTrackpadOnLeft(false, origPort.candidateTrackpadOnLeft)
            AppPrefs.setCandidateTrackpadWidthDp(true, origLand.candidateTrackpadWidthDp)
            AppPrefs.setCandidateTrackpadWidthDp(false, origPort.candidateTrackpadWidthDp)
            AppPrefs.resetSoftBottomRow(true)
            AppPrefs.resetSoftBottomRow(false)
            AppPrefs.setSoftBottomRowOrder(true, origLand.bottomRowOrder)
            AppPrefs.setSoftBottomRowOrder(false, origPort.bottomRowOrder)
        }
    }

    @Test
    fun universalWordImporterSupportsSogouBaiduRimeGboardAndJson() {
        // 1. UTF-8 BOM + ChisaKey TSV (2-col & 3-col) + Gboard locale tag
        val tsvRaw = "\uFEFF# comment\nck\tChisaKey\nyx\tname@example.com\t95000\ngb\tGboard词典\tzh-CN\nbadline\n"
        val tsvSummary = lexiconStore.parseWordTextDetailed(tsvRaw)
        assertEquals(3, tsvSummary.records.size)
        assertEquals(1, tsvSummary.skippedLines)
        assertEquals("ck" to "ChisaKey", tsvSummary.records[0].code to tsvSummary.records[0].word)
        assertEquals(95_000, tsvSummary.records[1].weight)
        assertEquals("gb" to "Gboard词典", tsvSummary.records[2].code to tsvSummary.records[2].word)
        assertEquals(80_000, tsvSummary.records[2].weight)

        // 2. Sogou (code,pos=word) + Baidu/QQ (pos,code=word & code=word)
        val phraseRaw = "; sogou ini comment\n[Custom]\nyx,1=a@b.com\n2,dz=上海市徐汇区\nhw=Hello World"
        val phraseSummary = lexiconStore.parseWordTextDetailed(phraseRaw)
        assertEquals(3, phraseSummary.records.size)
        assertEquals("yx" to 90_000, phraseSummary.records[0].code to phraseSummary.records[0].weight)
        assertEquals("a@b.com", phraseSummary.records[0].word)
        assertEquals("dz" to 89_000, phraseSummary.records[1].code to phraseSummary.records[1].weight)
        assertEquals("上海市徐汇区", phraseSummary.records[1].word)
        assertEquals("hw" to "Hello World", phraseSummary.records[2].code to phraseSummary.records[2].word)

        // 3. Rime .dict.yaml with YAML header + inverted columns + tone/aux codes
        val rimeRaw = """
            ---
            name: custom_test
            version: "1.0"
            ...
            千纱键盘	qiān shā jiàn pán;ab	5200
            绿色	lv se	1800
        """.trimIndent()
        val rimeSummary = lexiconStore.parseWordTextDetailed(rimeRaw)
        assertEquals("Rime 词库", rimeSummary.detectedFormat)
        assertEquals(2, rimeSummary.records.size)
        assertEquals("qianshajianpan" to "千纱键盘", rimeSummary.records[0].code to rimeSummary.records[0].word)
        assertEquals(5200, rimeSummary.records[0].weight)
        assertEquals("lvse" to "绿色", rimeSummary.records[1].code to rimeSummary.records[1].word)

        // 4. JSON wrapped object + array
        val jsonWrapped = """{"customWords":[{"code":"qq1","word":"123456","weight":88000}]}"""
        val jsonRecs = lexiconStore.parseWordText(jsonWrapped)
        assertEquals(1, jsonRecs.size)
        assertEquals("qq1", jsonRecs[0].code)
        assertEquals("123456", jsonRecs[0].word)
        assertEquals(88_000, jsonRecs[0].weight)
    }

    @Test
    fun learningProfileJsonRoundTripAndDeterministicMerge() {
        val payload = LearningProfilePayload(
            learnedWords = listOf(
                LearnedWordRecord("chisakey", "ChisaKey", weight = 62_000, useCount = 8, lastUsedAt = 1000L)
            ),
            userBigrams = listOf(
                UserBigramRecord("今天", "吃什么", useCount = 5, lastUsedAt = 2000L)
            ),
            symbolUsage = listOf(
                SymbolUsageRecord("😅", useCount = 23, lastUsedAt = 3000L)
            ),
            customNextWordRules = mapOf("呢" to listOf("？", "吧")),
            customPersonNames = listOf("林千纱"),
            keyTouchOffsetJson = """{"a":{"dx":1.5,"dy":-0.5}}"""
        )

        val serialized = ChisaBackupManager.buildLearningProfileJson(payload, exportedAt = 9999L)
        val parsed = ChisaBackupManager.parseLearningProfileJson("\uFEFF$serialized")
        assertNotNull("Pure-Kotlin learningProfile JSON must round-trip cleanly", parsed)
        assertEquals(payload.learnedWords, parsed!!.learnedWords)
        assertEquals(payload.userBigrams, parsed.userBigrams)
        assertEquals(payload.symbolUsage, parsed.symbolUsage)
        assertEquals(payload.customNextWordRules, parsed.customNextWordRules)
        assertEquals(payload.customPersonNames, parsed.customPersonNames)
        assertEquals(payload.keyTouchOffsetJson, parsed.keyTouchOffsetJson)

        // Deterministic merge: never downgrades existing custom word; takes max(weight, useCount, lastUsedAt).
        val existingCustom = UserWordEntity(
            id = 7L,
            code = "chisakey",
            word = "ChisaKey",
            weight = 80_000,
            useCount = 3,
            lastUsedAt = 500L,
            isCustom = true
        )
        val mergedWord = ChisaBackupManager.mergeLearnedWord(existingCustom, payload.learnedWords[0])
        assertEquals(7L, mergedWord.id)
        assertTrue("Custom word must NEVER be downgraded to learned word", mergedWord.isCustom)
        assertEquals(80_000, mergedWord.weight)
        assertEquals(8, mergedWord.useCount)
        assertEquals(1000L, mergedWord.lastUsedAt)

        val mergedBigram = ChisaBackupManager.mergeUserBigram(
            UserBigramEntity(id = 4L, prevWord = "今天", nextWord = "吃什么", useCount = 9, lastUsedAt = 1500L),
            payload.userBigrams[0]
        )
        assertEquals(4L, mergedBigram.id)
        assertEquals(9, mergedBigram.useCount)
        assertEquals(2000L, mergedBigram.lastUsedAt)

        val mergedSym = ChisaBackupManager.mergeSymbolUsage(
            SymbolUsageEntity(symbol = "😅", useCount = 10, lastUsedAt = 4000L),
            payload.symbolUsage[0]
        )
        assertEquals(23, mergedSym.useCount)
        assertEquals(4000L, mergedSym.lastUsedAt)
    }

    @Test
    fun englishEngineUpgradesContractionsAutoCorrectEmailAutoCapAndNextWords() {
        val engFile = listOf(
            File("src/main/assets/english_dict.bin"),
            File("app/src/main/assets/english_dict.bin")
        ).firstOrNull { it.exists() }
            ?: error("Cannot locate english_dict.bin")
        engFile.inputStream().use { enDict.loadFromStream(it) }

        // 1. Standalone "i" & unambiguous contractions promote to Top-1 when auto-correct is ON, preserving raw at #2
        val iOn = enEngine.queryAll("i", enableAutoCorrect = true).candidates.map { it.text }
        assertEquals("I", iOn.firstOrNull())
        assertTrue("i" in iOn)
        val iOff = enEngine.queryAll("i", enableAutoCorrect = false).candidates.map { it.text }
        assertEquals("i", iOff.firstOrNull())

        val dont = enEngine.queryAll("dont", enableAutoCorrect = true).candidates.map { it.text }
        assertEquals("don't", dont.firstOrNull())
        assertEquals("dont", dont.getOrNull(1))
        val imCap = enEngine.queryAll("Im", enableAutoCorrect = true).candidates.map { it.text }
        assertEquals("I'm", imCap.firstOrNull())

        // Ambiguous real word ("well", "were") must NOT be hijacked at Top-1, while contraction appears right behind
        val well = enEngine.queryAll("well", enableAutoCorrect = true).candidates.map { it.text }
        assertEquals("well", well.firstOrNull())
        assertTrue("we'll" in well)

        // 2. High-confidence typo promotes to Top-1 when auto-correct ON, keeps raw at #2
        val teh = enEngine.queryAll("teh", enableAutoCorrect = true).candidates.map { it.text }
        assertEquals("the", teh.firstOrNull())
        assertEquals("teh", teh.getOrNull(1))
        val tehOff = enEngine.queryAll("teh", enableAutoCorrect = false).candidates.map { it.text }
        assertEquals("teh", tehOff.firstOrNull())

        // 3. Email domain completions work in BOTH EnglishEngine and PinyinEngine
        val emailEn = enEngine.queryAll("alice@").candidates.map { it.text }
        assertTrue("alice@qq.com" in emailEn)
        assertTrue("alice@gmail.com" in emailEn)
        val emailFilter = enEngine.queryAll("alice@g").candidates.map { it.text }
        assertEquals("alice@gmail.com", emailFilter.firstOrNull())
        val emailZh = engine.queryAll("bob@16", emptyMap(), PadKeySettings()).candidates.map { it.text }
        assertEquals("bob@163.com", emailZh.firstOrNull())

        // 4. Sentence-start auto-capitalization rules
        assertTrue(enEngine.shouldAutoCapitalize(""))
        assertTrue(enEngine.shouldAutoCapitalize("Hello. "))
        assertTrue(enEngine.shouldAutoCapitalize("Really? "))
        assertTrue(enEngine.shouldAutoCapitalize("Line1\n"))
        assertFalse(enEngine.shouldAutoCapitalize("Hello, "))
        assertFalse(enEngine.shouldAutoCapitalize("Hello"))

        // 5. Built-in & user-learned English next-word predictions
        val thankPreds = enEngine.queryNextWordPredictions("Thank ").map { it.text }
        assertEquals("you", thankPreds.firstOrNull())
        val goodPreds = enEngine.queryNextWordPredictions("Good ").map { it.text }
        assertTrue("morning" in goodPreds)

        bigram.recordUserEnglishBigram("chisakey", "rocks")
        val customEnPreds = enEngine.queryNextWordPredictions("ChisaKey ").map { it.text }
        assertEquals("rocks", customEnPreds.firstOrNull())
    }

    @Test
    fun userFeedbackBatch2SymbolRecallFrequentNamesAndCategoryOrder() {
        val emojiFile = listOf(
            File("src/main/assets/emoji_dict.bin"),
            File("app/src/main/assets/emoji_dict.bin")
        ).firstOrNull { it.exists() } ?: error("Cannot locate emoji_dict.bin")
        val kaomojiFile = listOf(
            File("src/main/assets/kaomoji_dict.bin"),
            File("app/src/main/assets/kaomoji_dict.bin")
        ).firstOrNull { it.exists() } ?: error("Cannot locate kaomoji_dict.bin")

        lexiconStore.clearInMemory()
        try {
            emojiFile.inputStream().use { symbolAssets.loadEmojiFromStream(it) }
            kaomojiFile.inputStream().use { symbolAssets.loadKaomojiFromStream(it) }

            // #6a: 2-letter emoji alias `ye` -> ✌️ and multi-emoji `yezi` -> both 🥥 & 🍃
            val yeEmojis = symbolAssets.matchEmojisForPinyin("ye").map { it.symbol }
            assertTrue("Expected ✌️ for 'ye', got $yeEmojis", "✌️" in yeEmojis)
            val yeziEmojis = symbolAssets.matchEmojisForPinyin("yezi").map { it.symbol }
            assertTrue("Expected 🍃 in yezi matches, got $yeziEmojis", "🍃" in yeziEmojis)
            assertTrue("Expected 🥥 in yezi matches, got $yeziEmojis", "🥥" in yeziEmojis)

            // #6b: Kaomoji direct pinyin recall `qidai` -> (*ﾟ∀ﾟ*) respecting CAT_KAOMOJI whitelist & never hijacking Top-1
            val qidaiOn = engine.queryAll("qidai", emptyMap(), PadKeySettings()).candidates
            assertTrue("qidai must recall kaomoji when enabled", qidaiOn.any { it.text == "(*ﾟ∀ﾟ*)" })
            assertFalse("Kaomoji must never hijack Top-1", qidaiOn.firstOrNull()?.isSymbol == true)

            val qidaiOff = engine.queryAll(
                "qidai",
                emptyMap(),
                PadKeySettings(disabledSymbolSuggestCategories = setOf(SymbolRepository.CAT_KAOMOJI))
            ).candidates
            assertFalse("Disabling CAT_KAOMOJI must hide direct kaomoji suggestions", qidaiOff.any { it.text == "(*ﾟ∀ﾟ*)" })

            // #7: Custom multiline ASCII art displays its custom name in Frequent & Pinned tabs
            val asciiArt = "  /\\_/\\\n ( o.o )\n  > ^ <"
            lexiconStore.upsertCustomKaomoji(
                CustomSymbolRecord(symbol = asciiArt, name = "小猫咪字符画", triggers = listOf("xiaomao"))
            )
            val frequent = symbolRepo.getFrequentSymbols(
                usageMap = mapOf(asciiArt to SymbolUsageEntity(asciiArt, useCount = 3, lastUsedAt = System.currentTimeMillis())),
                pinnedSymbols = emptyList()
            )
            assertEquals("小猫咪字符画", frequent.firstOrNull { it.symbol == asciiArt }?.name)

            val pinned = symbolRepo.getFrequentSymbols(
                usageMap = emptyMap(),
                pinnedSymbols = listOf(asciiArt)
            )
            assertEquals("小猫咪字符画", pinned.firstOrNull { it.symbol == asciiArt }?.name)

            // #3: Symbol category order normalization preserves all unique category IDs
            val normalized = AppPrefs.normalizeSymbolCategoryOrder(listOf(SymbolRepository.CAT_KAOMOJI, SymbolRepository.CAT_EMOJI, 99, SymbolRepository.CAT_KAOMOJI))
            assertEquals(SymbolRepository.categories.size, normalized.size)
            assertEquals(SymbolRepository.CAT_KAOMOJI, normalized[0])
            assertEquals(SymbolRepository.CAT_EMOJI, normalized[1])
            assertEquals(SymbolRepository.categories.indices.toSet(), normalized.toSet())
        } finally {
            lexiconStore.clearInMemory()
        }
    }

    @Test
    fun preEditBufferAndProperNounAutoCapWorkEndToEnd() {
        // 1. PreEditBuffer segmented staging (`自动da'xiao'xie` -> atomic commit `自动大小写`, Backspace undo pop)
        val buf = com.padkeyext.data.pinyin.PreEditBuffer()
        assertTrue(buf.isEmpty)
        buf.push(rawCode = "zidong", canonicalCode = "zidong", word = "自动")
        assertEquals("自动", buf.committedText)
        assertEquals("zidong", buf.committedCanonicalCode)
        assertEquals("开启自动", buf.buildQueryContext("开启"))
        assertEquals("自动大小写", buf.combineForFinalCommit("大小写"))
        assertEquals("自动daxiaoxie", buf.combineForRawCommit("daxiaoxie"))

        buf.push(rawCode = "daxiao", canonicalCode = "daxiao", word = "大小")
        assertEquals("自动大小", buf.committedText)
        val popped1 = buf.popLast()
        assertEquals("daxiao", popped1?.rawCode)
        assertEquals("自动", buf.committedText)
        val popped2 = buf.popLast()
        assertEquals("zidong", popped2?.rawCode)
        assertTrue(buf.isEmpty)

        // 2. Proper-noun auto-capitalization + developer lowercase safety
        val engFile = listOf(
            File("src/main/assets/english_dict.bin"),
            File("app/src/main/assets/english_dict.bin")
        ).firstOrNull { it.exists() } ?: error("Cannot locate english_dict.bin")
        engFile.inputStream().use { enDict.loadFromStream(it) }

        val mon = enEngine.queryAll("monday", enableAutoCorrect = true, enableAutoCap = true).candidates.map { it.text }
        assertEquals("Monday", mon.firstOrNull())
        assertEquals("monday", mon.getOrNull(1))
        val monOff = enEngine.queryAll("monday", enableAutoCorrect = true, enableAutoCap = false).candidates.map { it.text }
        assertEquals("monday", monOff.firstOrNull())

        val iphone = enEngine.queryAll("iphone", enableAutoCorrect = true, enableAutoCap = true).candidates.map { it.text }
        assertEquals("iPhone", iphone.firstOrNull())
        assertEquals("iphone", iphone.getOrNull(1))

        val gh = enEngine.queryAll("github", enableAutoCorrect = true, enableAutoCap = true).candidates.map { it.text }
        assertEquals("github", gh.firstOrNull())
        assertEquals("GitHub", gh.getOrNull(1))

        // 3. AutoCapMode (SENTENCE / WORDS / ALL_CHARS / NONE)
        assertTrue(enEngine.shouldAutoCapitalize("john ", EnglishEngine.AutoCapMode.WORDS))
        assertFalse(enEngine.shouldAutoCapitalize("john ", EnglishEngine.AutoCapMode.SENTENCE))
        assertTrue(enEngine.shouldAutoCapitalize("abc", EnglishEngine.AutoCapMode.ALL_CHARS))
        assertFalse(enEngine.shouldAutoCapitalize("", EnglishEngine.AutoCapMode.NONE))
    }
}
