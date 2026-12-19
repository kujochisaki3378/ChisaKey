package com.padkeyext.data.prefs

import com.padkeyext.data.pinyin.PinyinDisplayFormatter
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.pinyin.PinyinExtraRecall
import org.junit.Assert.assertEquals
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
        val softFields = SoftKeyboardSettingsSlice::class.java.declaredFields
            .filter { !it.isSynthetic && !Modifier.isStatic(it.modifiers) }
            .map { it.name }
            .toSet()
        val overlayFields = OverlayPanelSettingsSlice::class.java.declaredFields
            .filter { !it.isSynthetic && !Modifier.isStatic(it.modifiers) }
            .map { it.name }
            .toSet()

        assertTrue(
            "Dead shadow fields re-added to SoftKeyboardSettingsSlice: ${softFields intersect prunedShadows}",
            (softFields intersect prunedShadows).isEmpty()
        )
        assertTrue(
            "Dead shadow fields re-added to OverlayPanelSettingsSlice: ${overlayFields intersect prunedShadows}",
            (overlayFields intersect prunedShadows).isEmpty()
        )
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
        val dataDir = resolveProjectFile("src/main/java/com/padkeyext/data")
        val violations = mutableListOf<String>()
        dataDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                file.readLines(Charsets.UTF_8).forEachIndexed { idx, line ->
                    val trimmed = line.trim()
                    if (trimmed.startsWith("import com.padkeyext.ime.") ||
                        trimmed.startsWith("import com.padkeyext.ui.")
                    ) {
                        violations.add("${file.name}:${idx + 1} -> $trimmed")
                    }
                }
            }
        assertTrue(
            "Unidirectional layering violation (data/* must not import ime/* or ui/*): $violations",
            violations.isEmpty()
        )
    }

    @Test
    fun refactoredFilesRespectLineCeiling() {
        // Explicit shrinking debt list for legacy files > 900 lines (entries can only shrink, never grow).
        val legacyCeilings = mapOf(
            "ime/ImeSoftTopBarAndBars.kt" to 2081,
            "ime/ImeSoftSplitLayouts.kt" to 1696,
            "ui/overlay/OverlaySymbolPanel.kt" to 1516,
            "ui/MainActivity.kt" to 1388,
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
            "data/prefs/AppPrefsSerialization.kt" to 953,
            "data/pinyin/PinyinDictIndex.kt" to 945,
            "ui/overlay/OverlayPanel.kt" to 936,
            "ui/SettingsAppearanceSection.kt" to 934,
            "data/prefs/AppPrefsLayout.kt" to 935,
            "data/english/EnglishEngine.kt" to 929,
            "ui/SettingsVisualHub.kt" to 920,
            "ime/ImeSoftBodySections.kt" to 915
        )
        val rootDir = resolveProjectFile("src/main/java/com/padkeyext")
        val violations = mutableListOf<String>()
        rootDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val rel = file.relativeTo(rootDir).path.replace('\\', '/')
                val lines = file.readLines(Charsets.UTF_8).size
                val ceiling = legacyCeilings[rel] ?: 900
                if (lines > ceiling) {
                    violations.add("$rel ($lines lines > ceiling $ceiling)")
                }
            }
        assertTrue(
            "File line ceiling exceeded (split into focused modules): $violations",
            violations.isEmpty()
        )
    }

    private fun resolveProjectFile(appRelativePath: String): File {
        val direct = File(appRelativePath)
        if (direct.exists()) return direct
        val fromRoot = File("app", appRelativePath)
        if (fromRoot.exists()) return fromRoot
        error("Could not locate $appRelativePath from working directory ${File(".").absolutePath}")
    }
}
