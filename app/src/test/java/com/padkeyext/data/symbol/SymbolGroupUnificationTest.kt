package com.padkeyext.data.symbol

import com.padkeyext.AppContainer
import com.padkeyext.data.pinyin.VModeEngine
import com.padkeyext.data.prefs.AppPrefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Pure-Kotlin unit tests for Scheme B unified symbol groups + V-mode + optional subgroups.
 * Note: JVM tests run with isReturnDefaultValues=true and without org.json, so assertions target
 * pure Kotlin models, TSV serialization, and repository/engine behavior directly.
 */
class SymbolGroupUnificationTest {

    private lateinit var container: AppContainer
    private val store get() = container.customLexiconStore
    private val appPrefs get() = container.appPrefs
    private val symbolRepo get() = container.symbolRepository

    @Before
    fun setUp() {
        container = AppContainer.createIsolated()
        AppContainer.install(container)
    }

    @After
    fun tearDown() {
        store.clearInMemory()
    }

    @Test
    fun normalizeSymbolGroupOrderSeedsLegacyAndAppendsCustomBeforeLegacyCustomTab() {
        val legacy = listOf(0, 9, 8, 1, 2, 3, 4, 5, 6, 7, 10, 11)
        val merged = AppPrefs.normalizeSymbolGroupOrder(
            rawOrder = null,
            legacyIntOrder = legacy,
            customPrefixes = listOf("m", "tex")
        )
        assertEquals("builtin:0", merged[0])
        assertEquals("builtin:9", merged[1])
        assertEquals("builtin:8", merged[2])
        val idxM = merged.indexOf("custom:m")
        val idxTex = merged.indexOf("custom:tex")
        val idxLegacyCustom = merged.indexOf("builtin:11")
        assertTrue(idxM in 0 until idxLegacyCustom)
        assertTrue(idxTex in 0 until idxLegacyCustom)

        // Deleted custom group is pruned cleanly when not in customPrefixes
        val afterDelete = AppPrefs.normalizeSymbolGroupOrder(
            rawOrder = merged,
            legacyIntOrder = legacy,
            customPrefixes = listOf("tex")
        )
        assertFalse("custom:m" in afterDelete)
        assertTrue("custom:tex" in afterDelete)
    }

    @Test
    fun setSymbolGroupOrderSyncsLegacyIntsAndProtectsFrequentVisibility() {
        val newOrder = listOf(
            "builtin:0", "custom:m", "builtin:9", "builtin:8", "builtin:2",
            "builtin:1", "builtin:3", "builtin:4", "builtin:5", "builtin:6",
            "builtin:7", "builtin:10", "builtin:11"
        )
        AppPrefs.setSymbolGroupOrder(newOrder)
        assertEquals(newOrder, AppPrefs.settings.value.symbolGroupOrder)
        assertEquals(listOf(0, 9, 8, 2, 1, 3, 4, 5, 6, 7, 10, 11), AppPrefs.settings.value.symbolCategoryOrder)

        // Frequent tab (builtin:0) cannot be hidden
        AppPrefs.setSymbolGroupVisible("builtin:0", visible = false)
        assertFalse("builtin:0" in AppPrefs.settings.value.hiddenSymbolGroups)

        // Other built-in & custom tabs can be hidden and restored
        AppPrefs.toggleSymbolGroupVisible("builtin:10")
        assertTrue("builtin:10" in AppPrefs.settings.value.hiddenSymbolGroups)
        AppPrefs.toggleSymbolGroupVisible("builtin:10")
        assertFalse("builtin:10" in AppPrefs.settings.value.hiddenSymbolGroups)
    }

    @Test
    fun customSymbolTsvRoundTripsSubGroupAndStaysBackwardCompatible() {
        val records = listOf(
            CustomSymbolRecord(symbol = "(ﾟ∀。)", name = "开心", triggers = listOf("kaixin", "kx"), subGroup = "开心"),
            CustomSymbolRecord(symbol = "Ω", name = "欧姆", triggers = listOf("ohm"), subGroup = "")
        )
        val tsv = store.formatSymbolsTsv(records)
        val parsed = store.parseSymbolText(tsv)
        assertEquals(2, parsed.size)
        assertEquals("开心", parsed[0].subGroup)
        assertEquals("", parsed[1].subGroup)

        // Legacy 2-col and 3-col TSV still parse cleanly
        val legacy = "aa\t★\nbb\t☆\t空心星"
        val legacyParsed = store.parseSymbolText(legacy)
        assertEquals(2, legacyParsed.size)
        assertEquals("", legacyParsed[0].subGroup)
        assertEquals("空心星", legacyParsed[1].name)
        assertEquals("", legacyParsed[1].subGroup)
    }

    @Test
    fun customVGroupTsvRoundTripsMultiTriggersSubGroupAndDirectSuggest() {
        val groups = listOf(
            CustomVGroupRecord(
                prefix = "m",
                title = "常用语",
                allowDirectSuggest = false,
                items = listOf(
                    CustomVGroupItem(
                        content = "name@example.com",
                        label = "公司邮箱",
                        key = "yx",
                        triggers = listOf("yx", "mail"),
                        subGroup = "联系方式"
                    )
                )
            )
        )
        val tsv = store.formatCustomVGroupsTsv(groups)
        val parsed = store.parseCustomVGroupsTsv(tsv)
        assertEquals(1, parsed.size)
        assertEquals("常用语", parsed[0].title)
        assertFalse(parsed[0].allowDirectSuggest)
        assertEquals(listOf("yx", "mail"), parsed[0].items[0].effectiveTriggers())
        assertEquals("联系方式", parsed[0].items[0].subGroup)

        // Legacy 5-column TSV defaults allowDirectSuggest=true and subGroup=""
        val legacyTsv = "tex\t公式\tal\tAlpha\t\\alpha\n"
        val legacyParsed = store.parseCustomVGroupsTsv(legacyTsv)
        assertEquals(1, legacyParsed.size)
        assertTrue(legacyParsed[0].allowDirectSuggest)
        assertEquals(listOf("al"), legacyParsed[0].items[0].effectiveTriggers())
        assertEquals("", legacyParsed[0].items[0].subGroup)
    }

    @Test
    fun searchByGroupKeyVModeAndDirectSuggestHonorUnifiedModel() {
        store.upsertVGroup("m", "常用语", allowDirectSuggest = true)
        store.addVGroupItem(
            "m",
            CustomVGroupItem(
                content = "name@example.com",
                label = "工作邮箱",
                key = "yx",
                triggers = listOf("yx", "workmail"),
                subGroup = "联系"
            )
        )

        val entries = symbolRepo.searchByGroupKey("", "custom:m", emptyMap())
        assertEquals(1, entries.size)
        assertEquals("name@example.com", entries[0].symbol)
        assertEquals("联系", entries[0].subGroup)

        val vRes = VModeEngine.query("vmworkmail", emptyMap())
        assertTrue(vRes.candidates.any { it.commitText == "name@example.com" && it.annotation.contains("联系") })

        val directOn = symbolRepo.matchDirectSymbols("workmail", englishMode = false)
        assertTrue(directOn.any { it.symbol == "name@example.com" })

        store.setVGroupAllowDirectSuggest("m", false)
        val directOff = symbolRepo.matchDirectSymbols("workmail", englishMode = false)
        assertFalse(directOff.any { it.symbol == "name@example.com" })
    }
}
