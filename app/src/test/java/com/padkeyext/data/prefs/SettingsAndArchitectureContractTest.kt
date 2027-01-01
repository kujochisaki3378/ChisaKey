package com.padkeyext.data.prefs

import android.content.SharedPreferences
import com.padkeyext.data.pinyin.PinyinDisplayFormatter
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.pinyin.PinyinExtraRecall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Modifier

/**
 * Architectural & settings contract guardrails (JVM unit tests, no org.json dependency).
 * Catches silent regressions when adding/removing settings, slices, or Compose subscriptions.
 */
class SettingsAndArchitectureContractTest {

    private val ephemeralRuntimeFields = setOf(
        "lastHotwordSyncTime",
        "overlayPosX",
        "overlayPosY",
        "idlePillPosX",
        "idlePillPosY",
        "onboardingPlaygroundCompleted",
        "enabledExtDictPacks"
    )

    private val jsonKeyAliases = mapOf(
        "customThemePresets" to "customThemePresetsJson",
        "customNextWordRules" to "customNextWordRulesJson"
    )

    @Test
    fun moveSymbolCategoryMovesSpecificCategoryByDelta() {
        try {
            AppPrefs.resetSymbolCategoryOrder()
            val initial = AppPrefs.settings.value.symbolCategoryOrder
            val catId = initial[3] // non-zero category id whose index differs from id check edge cases

            // Move up by 1
            AppPrefs.moveSymbolCategory(catId, -1)
            val afterUp = AppPrefs.settings.value.symbolCategoryOrder
            assertEquals(2, afterUp.indexOf(catId))
            assertEquals(initial[2], afterUp[3])

            // Move down by 2
            AppPrefs.moveSymbolCategory(catId, +2)
            val afterDown = AppPrefs.settings.value.symbolCategoryOrder
            assertEquals(4, afterDown.indexOf(catId))

            // Boundary clamp at index 0
            val firstId = afterDown.first()
            AppPrefs.moveSymbolCategory(firstId, -1)
            assertEquals(0, AppPrefs.settings.value.symbolCategoryOrder.indexOf(firstId))

            // Boundary clamp at last index
            val lastId = AppPrefs.settings.value.symbolCategoryOrder.last()
            AppPrefs.moveSymbolCategory(lastId, +1)
            assertEquals(afterDown.lastIndex, AppPrefs.settings.value.symbolCategoryOrder.indexOf(lastId))
        } finally {
            AppPrefs.resetSymbolCategoryOrder()
        }
    }

    @Test
    fun narrowSlicesIsolateTouchOffsetWritesAndPropagateOwnFields() {
        val originalDelay = AppPrefs.settings.value.softLongPressDelayMs
        val originalScale = AppPrefs.settings.value.hwCandidateBarScalePercent
        val originalOffsets = AppPrefs.settings.value.keyTouchOffsetJson
        try {
            val softBefore = AppPrefs.softKeyboardSettings.value
            val overlayBefore = AppPrefs.overlayPanelSettings.value
            val barBefore = AppPrefs.candidateBarSettings.value

            AppPrefs.setKeyTouchOffsetJsonSilent("{\"a\":[0.1,-0.1]}")
            assertEquals(softBefore, AppPrefs.softKeyboardSettings.value)
            assertEquals(overlayBefore, AppPrefs.overlayPanelSettings.value)
            assertEquals(barBefore, AppPrefs.candidateBarSettings.value)

            val nextDelay = if (originalDelay == 380) 410 else 380
            AppPrefs.setSoftLongPressDelayMs(nextDelay)
            assertEquals(nextDelay, AppPrefs.softKeyboardSettings.value.softLongPressDelayMs)
            assertEquals(barBefore, AppPrefs.candidateBarSettings.value)

            val softAfterDelay = AppPrefs.softKeyboardSettings.value
            val nextScale = if (originalScale == 120) 130 else 120
            AppPrefs.setHwCandidateBarScalePercent(nextScale)
            assertEquals(nextScale, AppPrefs.candidateBarSettings.value.hwCandidateBarScalePercent)
            assertEquals(softAfterDelay, AppPrefs.softKeyboardSettings.value)
        } finally {
            AppPrefs.setSoftLongPressDelayMs(originalDelay)
            AppPrefs.setHwCandidateBarScalePercent(originalScale)
            AppPrefs.setKeyTouchOffsetJsonSilent(originalOffsets)
        }
    }

    @Test
    fun quickSettingsToolbarDefaultVisibleAndSlicePropagatesToggles() {
        assertTrue(SoftToolbarItem.SETTINGS.id in SoftToolbarItem.defaultOrderIds)
        assertFalse(SoftToolbarItem.SETTINGS.id in PadKeySettings().softToolbarHidden)
        val normalizedLegacy = SoftToolbarItem.normalizeOrder(listOf("split", "clipboard"))
        assertTrue(SoftToolbarItem.SETTINGS.id in normalizedLegacy)

        val orig = AppPrefs.settings.value
        try {
            AppPrefs.setEnableTraditionalChinese(!orig.enableTraditionalChinese)
            assertEquals(!orig.enableTraditionalChinese, AppPrefs.softKeyboardSettings.value.enableTraditionalChinese)
            assertEquals(!orig.enableTraditionalChinese, AppPrefs.candidateBarSettings.value.enableTraditionalChinese)

            AppPrefs.setFuzzyMasterEnabled(false)
            assertFalse(AppPrefs.softKeyboardSettings.value.fuzzyRetroflex)
            assertFalse(AppPrefs.softKeyboardSettings.value.fuzzyNasal)
            assertFalse(AppPrefs.softKeyboardSettings.value.fuzzyInitialNLFR)

            AppPrefs.setFuzzyMasterEnabled(true)
            assertTrue(AppPrefs.softKeyboardSettings.value.fuzzyRetroflex)
            assertTrue(AppPrefs.softKeyboardSettings.value.fuzzyNasal)

            AppPrefs.setEnableInlineComposing(!orig.enableInlineComposing)
            assertEquals(!orig.enableInlineComposing, AppPrefs.softKeyboardSettings.value.enableInlineComposing)

            AppPrefs.setChinesePunctuation(!orig.chinesePunctuation)
            assertEquals(!orig.chinesePunctuation, AppPrefs.softKeyboardSettings.value.chinesePunctuation)

            AppPrefs.setEnableCloudPinyin(!orig.enableCloudPinyin)
            assertEquals(!orig.enableCloudPinyin, AppPrefs.softKeyboardSettings.value.enableCloudPinyin)
        } finally {
            AppPrefs.setEnableTraditionalChinese(orig.enableTraditionalChinese)
            AppPrefs.setFuzzyRetroflex(orig.fuzzyRetroflex)
            AppPrefs.setFuzzyNasal(orig.fuzzyNasal)
            AppPrefs.setFuzzyInitialNLFR(orig.fuzzyInitialNLFR)
            AppPrefs.setEnableInlineComposing(orig.enableInlineComposing)
            AppPrefs.setChinesePunctuation(orig.chinesePunctuation)
            AppPrefs.setEnableCloudPinyin(orig.enableCloudPinyin)
        }
    }

    @Test
    fun allPersistentPadKeySettingsAreCoveredBySerialization() {
        val serFile = resolveProjectFile("src/main/java/com/padkeyext/data/prefs/AppPrefsSerialization.kt")
        val content = serFile.readText(Charsets.UTF_8)

        val exportStart = content.indexOf("fun exportSettingsJson(")
        val importStart = content.indexOf("fun importSettingsJson(")
        val exportEnd = importStart
        val importEnd = content.indexOf("fun exportSoftLayoutProfileJson(")
        assertTrue("Could not locate export/import boundaries in AppPrefsSerialization.kt", exportStart >= 0 && importStart > exportStart && importEnd > importStart)

        val exportBlock = content.substring(exportStart, exportEnd)
        val importBlock = content.substring(importStart, importEnd)

        val missingExport = mutableListOf<String>()
        val missingImport = mutableListOf<String>()

        val fields = PadKeySettings::class.java.declaredFields
            .filter { !it.isSynthetic && !Modifier.isStatic(it.modifiers) && it.name != "Companion" }
            .map { it.name }
            .filterNot { it in ephemeralRuntimeFields }

        assertTrue("Expected PadKeySettings fields to be discovered", fields.size > 50)

        for (fieldName in fields) {
            val jsonKey = jsonKeyAliases[fieldName] ?: fieldName
            if (!exportBlock.contains("\"$jsonKey\"")) {
                missingExport.add("$fieldName (jsonKey=$jsonKey)")
            }
            if (!importBlock.contains("$fieldName =")) {
                missingImport.add(fieldName)
            }
        }

        assertTrue(
            "Fields missing from AppPrefsSerialization.exportSettingsJson: $missingExport",
            missingExport.isEmpty()
        )
        assertTrue(
            "Fields missing from AppPrefsSerialization.importSettingsJson: $missingImport",
            missingImport.isEmpty()
        )
    }

    @Test
    fun imeAndOverlayOnlyCollectNarrowSettingsSlices() {
        val imeDir = resolveProjectFile("src/main/java/com/padkeyext/ime")
        val overlayDir = resolveProjectFile("src/main/java/com/padkeyext/ui/overlay")
        val forbidden = listOf(
            "AppPrefs.settings.collectAsState",
            "AppPrefs.keyTouchOffsetJsonFlow.collectAsState"
        )
        val violations = mutableListOf<String>()

        listOf(imeDir, overlayDir).forEach { dir ->
            dir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { file ->
                    file.readLines(Charsets.UTF_8).forEachIndexed { idx, line ->
                        forbidden.forEach { pattern ->
                            if (line.contains(pattern)) {
                                violations.add("${file.name}:${idx + 1} -> ${line.trim()}")
                            }
                        }
                    }
                }
        }

        assertTrue(
            "Forbidden full-settings collection found in IME/Overlay (use narrow Slice instead): $violations",
            violations.isEmpty()
        )
    }

    @Test
    fun slicesContainNoDeadLegacyShadowFields() {
        val prunedShadows = setOf(
            "chineseKeyLayout",
            "enableChineseT9",
            "enableCandidateTrackpad",
            "candidateTrackpadOnLeft",
            "candidateTrackpadWidthDp",
            "softKeyboardBottomChinEnabled",
            "softKeyboardBottomChinHeightDp",
            "softBottomChinHorizontalPaddingDp",
            "softShowNumberRow",
            "softBottomRowOrder",
            "softBottomRowHidden",
            "compactLeftSymbolRail",
            "softPinnedPinyinRow"
        )
        val settingsFields = PadKeySettings::class.java.declaredFields
            .filter { !it.isSynthetic && !Modifier.isStatic(it.modifiers) && it.name != "Companion" }
            .map { it.name }
            .toSet()
        val softFields = SoftKeyboardSettingsSlice::class.java.declaredFields
            .filter { !it.isSynthetic && !Modifier.isStatic(it.modifiers) }
            .map { it.name }
            .toSet()
        val overlayFields = OverlayPanelSettingsSlice::class.java.declaredFields
            .filter { !it.isSynthetic && !Modifier.isStatic(it.modifiers) }
            .map { it.name }
            .toSet()

        assertTrue(
            "Dead shadow fields re-added to PadKeySettings: ${settingsFields intersect prunedShadows}",
            (settingsFields intersect prunedShadows).isEmpty()
        )
        assertTrue(
            "Dead shadow fields re-added to SoftKeyboardSettingsSlice: ${softFields intersect prunedShadows}",
            (softFields intersect prunedShadows).isEmpty()
        )
        assertTrue(
            "Dead shadow fields re-added to OverlayPanelSettingsSlice: ${overlayFields intersect prunedShadows}",
            (overlayFields intersect prunedShadows).isEmpty()
        )

        // Ensure exportSettingsJson does not re-emit duplicate top-level legacy shadow keys
        val serContent = resolveProjectFile("src/main/java/com/padkeyext/data/prefs/AppPrefsSerialization.kt")
            .readText(Charsets.UTF_8)
        val exportStart = serContent.indexOf("fun exportSettingsJson(")
        val exportEnd = serContent.indexOf("fun importSettingsJson(")
        assertTrue(exportStart >= 0 && exportEnd > exportStart)
        val exportBlock = serContent.substring(exportStart, exportEnd)
        val leakedExports = prunedShadows.filter { exportBlock.contains("\"$it\"") }
        assertTrue(
            "Legacy shadow keys must not be exported at top-level in exportSettingsJson: $leakedExports",
            leakedExports.isEmpty()
        )

        // Ensure legacy top-level keys remain supported on import migration
        val codecContent = resolveProjectFile("src/main/java/com/padkeyext/data/prefs/AppPrefsProfileCodec.kt")
            .readText(Charsets.UTF_8)
        val missingLegacyImportKeys = prunedShadows.filterNot { codecContent.contains("\"$it\"") }
        assertTrue(
            "Legacy backup JSON keys missing from AppPrefsProfileCodec migration: $missingLegacyImportKeys",
            missingLegacyImportKeys.isEmpty()
        )
        val importEnd = serContent.indexOf("fun exportSoftLayoutProfileJson(")
        val importBlock = serContent.substring(exportEnd, importEnd)
        assertTrue(
            "importSettingsJson must delegate legacy top-level key migration into landscape/portrait profiles",
            importBlock.contains("applyLegacyTopLevelJsonToProfile")
        )
    }

    @Test
    fun legacySharedPrefsAndBackupKeysMigrateIntoOrientationProfiles() {
        val legacySp = MapSharedPreferences(
            mapOf(
                KEY_ENABLE_CHINESE_T9 to true,
                KEY_COMPACT_LEFT_SYMBOL_RAIL to false,
                KEY_SOFT_BOTTOM_CHIN_ENABLED to false,
                KEY_SOFT_BOTTOM_CHIN_HEIGHT_DP to 48,
                KEY_SOFT_BOTTOM_CHIN_HORIZ_PADDING_DP to 24,
                KEY_SOFT_SHOW_NUMBER_ROW to true,
                KEY_SOFT_PINNED_PINYIN_ROW to true,
                KEY_ENABLE_CANDIDATE_TRACKPAD to false,
                KEY_CANDIDATE_TRACKPAD_ON_LEFT to true,
                KEY_CANDIDATE_TRACKPAD_WIDTH_DP to 196,
                KEY_SOFT_BOTTOM_ROW_ORDER to "num123,symbol,comma,space,period,lang,enter",
                KEY_SOFT_BOTTOM_ROW_HIDDEN to setOf("comma")
            )
        )
        val migrated = AppPrefsStorage.readSettings(legacySp)
        for (isLand in listOf(true, false)) {
            assertEquals(ChineseKeyLayout.T9_9, migrated.effectiveChineseKeyLayout(isLand))
            assertFalse(migrated.effectiveBottomChinEnabled(isLand))
            assertEquals(48, migrated.effectiveBottomChinHeightDp(isLand))
            assertEquals(24, migrated.effectiveBottomChinHorizontalPaddingDp(isLand))
            assertTrue(migrated.effectiveShowNumberRow(isLand))
            assertTrue(migrated.effectivePinnedPinyinRow(isLand))
            assertFalse(migrated.effectiveEnableCandidateTrackpad(isLand))
            assertTrue(migrated.effectiveCandidateTrackpadOnLeft(isLand))
            assertEquals(196, migrated.effectiveCandidateTrackpadWidthDp(isLand))
            assertEquals("num123", migrated.effectiveBottomRowOrder(isLand).first())
            assertEquals(setOf("comma"), migrated.effectiveBottomRowHidden(isLand))
        }
        assertFalse(migrated.effectiveCompactLeftSymbolRail(isLandscape = true))

        // Explicit orientation keys take precedence over legacy keys
        val mixedSp = MapSharedPreferences(
            mapOf(
                KEY_CHINESE_KEY_LAYOUT to ChineseKeyLayout.COMPACT_14.id,
                KEY_LANDSCAPE_CHINESE_LAYOUT to ChineseKeyLayout.COMPACT_18.id,
                KEY_SOFT_SHOW_NUMBER_ROW to true,
                KEY_PORTRAIT_SHOW_NUMBER_ROW to false
            )
        )
        val mixed = AppPrefsStorage.readSettings(mixedSp)
        assertEquals(ChineseKeyLayout.COMPACT_18, mixed.effectiveChineseKeyLayout(isLandscape = true))
        assertEquals(ChineseKeyLayout.COMPACT_14, mixed.effectiveChineseKeyLayout(isLandscape = false))
        assertTrue(mixed.effectiveShowNumberRow(isLandscape = true))
        assertFalse(mixed.effectiveShowNumberRow(isLandscape = false))

        // Legacy backup JSON migration helper into orientation profile
        val migratedProfile = AppPrefsProfileCodec.applyLegacyTopLevelProfileOverrides(
            base = AppPrefs.DEFAULT_PORTRAIT_PROFILE,
            legacyLayoutId = null,
            legacyEnableChineseT9 = true,
            legacyCompactLeftSymbolRail = true,
            legacyBottomChinEnabled = false,
            legacyBottomChinHeightDp = 999,
            legacyBottomChinHorizPadDp = 1,
            legacyShowNumberRow = true,
            legacyPinnedPinyinRow = true,
            legacyEnableCandidateTrackpad = false,
            legacyCandidateTrackpadOnLeft = true,
            legacyCandidateTrackpadWidthDp = 999,
            legacyBottomRowOrder = listOf("num123", "space"),
            legacyBottomRowHidden = setOf("comma", "space")
        )
        assertEquals(ChineseKeyLayout.T9_9, migratedProfile.chineseKeyLayout)
        assertTrue(migratedProfile.compactLeftSymbolRail)
        assertFalse(migratedProfile.bottomChinEnabled)
        assertEquals(AppPrefs.MAX_BOTTOM_CHIN_HEIGHT_DP, migratedProfile.bottomChinHeightDp)
        assertEquals(AppPrefs.MIN_BOTTOM_CHIN_HORIZ_PADDING_DP, migratedProfile.bottomChinHorizontalPaddingDp)
        assertTrue(migratedProfile.showNumberRow)
        assertTrue(migratedProfile.pinnedPinyinRow)
        assertFalse(migratedProfile.enableCandidateTrackpad)
        assertTrue(migratedProfile.candidateTrackpadOnLeft)
        assertEquals(AppPrefs.MAX_CANDIDATE_TRACKPAD_WIDTH_DP, migratedProfile.candidateTrackpadWidthDp)
        assertEquals("num123", migratedProfile.bottomRowOrder.first())
        assertEquals(setOf("comma"), migratedProfile.bottomRowHidden)
    }

    private class MapSharedPreferences(
        private val data: Map<String, Any?>
    ) : SharedPreferences {
        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? =
            if (key != null && data.containsKey(key)) data[key] as? String ?: defValue else defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            if (key != null && data.containsKey(key)) (data[key] as? Set<String>)?.toMutableSet() ?: defValues else defValues
        override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = key != null && data.containsKey(key)
        override fun edit(): SharedPreferences.Editor = throw UnsupportedOperationException("Read-only test prefs")
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }

    @Test
    fun pinyinModularFacadesMatchExtractedModules() {
        assertEquals(
            PinyinDisplayFormatter.formatComposingDisplay("nihao"),
            PinyinEngine.formatComposingDisplay("nihao")
        )
        assertEquals(
            PinyinDisplayFormatter.splitDisplayAtCursor("nihao", "ni'hao", 2),
            PinyinEngine.splitDisplayAtCursor("nihao", "ni'hao", 2)
        )
        assertEquals(
            PinyinDisplayFormatter.nextSyllableCursor("nihao", 0, forward = true),
            PinyinEngine.nextSyllableCursor("nihao", 0, forward = true)
        )
        assertEquals(
            PinyinExtraRecall.isUrlOrEmailRaw("a@b.com"),
            PinyinEngine.isUrlOrEmailRaw("a@b.com")
        )
        assertEquals(
            PinyinExtraRecall.isUrlTriggerPrefix("https"),
            PinyinEngine.isUrlTriggerPrefix("https")
        )
    }

    @Test
    fun dataLayerNeverDependsOnImeOrUi() {
        val forbiddenRef = Regex("""com\.padkeyext\.(ime|ui|overlay|service)\.""")
        // Self-check: ensure both imports and FQN calls are caught while comments are stripped.
        assertTrue(forbiddenRef.containsMatchIn(stripKotlinComments("import com.padkeyext.ime.Foo")))
        assertTrue(forbiddenRef.containsMatchIn(stripKotlinComments("val x = com.padkeyext.ime.SoftHapticFeedback.isVivoOriginOs")))
        assertTrue(forbiddenRef.containsMatchIn(stripKotlinComments("val y = com.padkeyext.overlay.OverlayWindowManager")))
        assertFalse(forbiddenRef.containsMatchIn(stripKotlinComments("// com.padkeyext.ime.Foo\n/* com.padkeyext.service.Bar */")))

        val dataDirs = listOf(
            resolveProjectFile("src/main/java/com/padkeyext/data"),
            resolveCoreEngineFile("src/main/java/com/padkeyext/data")
        )
        val violations = mutableListOf<String>()
        dataDirs.forEach { dataDir ->
            dataDir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { file ->
                    val stripped = stripKotlinComments(file.readText(Charsets.UTF_8))
                    stripped.lines().forEachIndexed { idx, line ->
                        if (forbiddenRef.containsMatchIn(line)) {
                            violations.add("${file.name}:${idx + 1} -> ${line.trim()}")
                        }
                    }
                }
        }
        assertTrue(
            "Unidirectional layering violation (data/* must not reference ime/*, ui/*, overlay/*, or service/*): $violations",
            violations.isEmpty()
        )
    }

    @Test
    fun coreEngineHasZeroAndroidDependenciesAndMainHasZeroHttpUrlConnection() {
        val coreRoot = resolveCoreEngineFile("src/main/java/com/padkeyext")
        val appRoot = resolveProjectFile("src/main/java/com/padkeyext")
        val androidRef = Regex("""\bandroid(x)?\.""")
        val coreAndroidViolations = mutableListOf<String>()
        coreRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val stripped = stripKotlinComments(file.readText(Charsets.UTF_8))
                stripped.lines().forEachIndexed { idx, line ->
                    if (androidRef.containsMatchIn(line)) {
                        coreAndroidViolations.add("${file.name}:${idx + 1} -> ${line.trim()}")
                    }
                }
            }
        assertTrue(
            ":core-engine must remain pure JVM with zero android.*/androidx.* references: $coreAndroidViolations",
            coreAndroidViolations.isEmpty()
        )

        val httpUrlConnViolations = mutableListOf<String>()
        listOf(appRoot, coreRoot).forEach { root ->
            root.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { file ->
                    val stripped = stripKotlinComments(file.readText(Charsets.UTF_8))
                    stripped.lines().forEachIndexed { idx, line ->
                        if (line.contains("HttpURLConnection")) {
                            httpUrlConnViolations.add("${file.name}:${idx + 1} -> ${line.trim()}")
                        }
                    }
                }
        }
        assertTrue(
            "Legacy HttpURLConnection found in main sources (use NetworkClient / HttpTransport): $httpUrlConnViolations",
            httpUrlConnViolations.isEmpty()
        )
    }

    /**
     * Strips Kotlin single-line (`// ...`) and block (`/* ... */`, including nested) comments
     * while preserving newlines (so reported line numbers stay accurate) and string/char literals.
     */
    private fun stripKotlinComments(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        val n = source.length
        while (i < n) {
            val c = source[i]
            when {
                // Raw triple-quoted string
                c == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"' -> {
                    out.append("\"\"\"")
                    i += 3
                    while (i < n) {
                        if (source[i] == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"') {
                            out.append("\"\"\"")
                            i += 3
                            break
                        }
                        out.append(source[i])
                        i++
                    }
                }
                // Normal string literal
                c == '"' -> {
                    out.append(c)
                    i++
                    while (i < n) {
                        val sc = source[i]
                        out.append(sc)
                        i++
                        if (sc == '\\' && i < n) {
                            out.append(source[i])
                            i++
                        } else if (sc == '"') {
                            break
                        }
                    }
                }
                // Char literal
                c == '\'' -> {
                    out.append(c)
                    i++
                    while (i < n) {
                        val cc = source[i]
                        out.append(cc)
                        i++
                        if (cc == '\\' && i < n) {
                            out.append(source[i])
                            i++
                        } else if (cc == '\'') {
                            break
                        }
                    }
                }
                // Single-line comment
                c == '/' && i + 1 < n && source[i + 1] == '/' -> {
                    i += 2
                    while (i < n && source[i] != '\n') {
                        i++
                    }
                }
                // Block comment (supports Kotlin nesting)
                c == '/' && i + 1 < n && source[i + 1] == '*' -> {
                    var depth = 1
                    i += 2
                    while (i < n && depth > 0) {
                        if (source[i] == '/' && i + 1 < n && source[i + 1] == '*') {
                            depth++
                            i += 2
                        } else if (source[i] == '*' && i + 1 < n && source[i + 1] == '/') {
                            depth--
                            i += 2
                        } else {
                            if (source[i] == '\n') out.append('\n')
                            i++
                        }
                    }
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return out.toString()
    }

    @Test
    fun refactoredFilesRespectLineCeiling() {
        // Explicit shrinking debt list for legacy files > 900 lines (entries can only shrink, never grow).
        val legacyCeilings = mapOf(
            "ime/ImeSoftFullWidthLayouts.kt" to 1330,
            "data/symbol/CustomLexiconStore.kt" to 1326,
            "data/pinyin/PinyinEngine.kt" to 1316,
            "ime/ImeCandidateBar.kt" to 1310,
            "ui/SettingsLivePreview.kt" to 1245,
            "ime/PadKeyImeService.kt" to 1224,
            "ime/ImeSoftGestureEditController.kt" to 1159,
            "ui/SettingsSoftKeyboardSections.kt" to 1132,
            "ui/SettingsLexiconSection.kt" to 1054,
            "ime/ImeSoftKeyboard.kt" to 1046,
            "ime/ImeHardwareKeyboardRouter.kt" to 1032,
            "ui/overlay/OverlayClipboardPanel.kt" to 1028,
            "data/symbol/SymbolRepository.kt" to 1009,
            "ui/overlay/OverlayPanel.kt" to 936,
            "ui/SettingsAppearanceSection.kt" to 934,
            "data/english/EnglishEngine.kt" to 929,
            "ui/SettingsVisualHub.kt" to 920,
            "ime/ImeSoftBodySections.kt" to 915
        )
        val sourceRoots = listOf(
            "app" to resolveProjectFile("src/main/java/com/padkeyext"),
            "core-engine" to resolveCoreEngineFile("src/main/java/com/padkeyext")
        )
        val violations = mutableListOf<String>()
        sourceRoots.forEach { (moduleName, rootDir) ->
            rootDir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { file ->
                    val rel = file.relativeTo(rootDir).path.replace('\\', '/')
                    val lines = file.readLines(Charsets.UTF_8).size
                    val ceiling = if (moduleName == "app") (legacyCeilings[rel] ?: 900) else 900
                    if (lines > ceiling) {
                        violations.add("$moduleName/$rel ($lines lines > ceiling $ceiling)")
                    }
                }
        }
        assertTrue(
            "File line ceiling exceeded (split into focused modules): $violations",
            violations.isEmpty()
        )
    }

    @Test
    fun bundledThirdPartyNoticesMatchesRootNotice() {
        val rawNotice = resolveProjectFile("src/main/res/raw/third_party_notices.txt")
        val rootNotice = listOf(File("NOTICE"), File("../NOTICE")).firstOrNull { it.isFile }
            ?: error("Could not locate root NOTICE file")
        val normRoot = rootNotice.readText(Charsets.UTF_8).replace("\r\n", "\n").trim()
        val normRaw = rawNotice.readText(Charsets.UTF_8).replace("\r\n", "\n").trim()
        assertEquals("app/src/main/res/raw/third_party_notices.txt must stay in sync with root NOTICE", normRoot, normRaw)
        assertTrue("NOTICE must document Mozc BSD-3-Clause", normRoot.contains("BSD 3-Clause"))
        assertTrue("NOTICE must document Unicode License v3", normRoot.contains("Unicode License v3"))
        assertTrue("NOTICE must document OpenCC Apache-2.0", normRoot.contains("Apache License, Version 2.0"))
        assertTrue("NOTICE must document Wanxiang CC-BY-4.0", normRoot.contains("CC-BY-4.0"))
    }

    private fun resolveProjectFile(appRelativePath: String): File {
        val direct = File(appRelativePath)
        if (direct.exists()) return direct
        val fromRoot = File("app", appRelativePath)
        if (fromRoot.exists()) return fromRoot
        error("Could not locate $appRelativePath from working directory ${File(".").absolutePath}")
    }

    private fun resolveCoreEngineFile(coreRelativePath: String): File {
        val fromRoot = File("core-engine", coreRelativePath)
        if (fromRoot.exists()) return fromRoot
        val fromApp = File("../core-engine", coreRelativePath)
        if (fromApp.exists()) return fromApp
        error("Could not locate core-engine/$coreRelativePath from working directory ${File(".").absolutePath}")
    }
}
