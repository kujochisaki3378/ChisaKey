package com.padkeyext.data.symbol

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomLexiconStoreTest {

    private val store = CustomLexiconStore()
    private val symbolRepo = SymbolRepository(
        customLexiconStore = store,
        symbolAssetsIndex = SymbolAssetsIndex(),
        radicalDictIndex = RadicalDictIndex(),
        symbolPackManager = SymbolPackManager()
    )

    @After
    fun tearDown() {
        store.clearInMemory()
    }

    @Test
    fun parsesAndRoundTripsWordsInTsvAndJson() {
        val tsv = """
            # comment line
            pkx	PadKeyExt
            yx	hello@example.com
            dz 上海市徐汇区
        """.trimIndent()

        val parsed = store.parseWordText(tsv)
        assertEquals(3, parsed.size)
        assertEquals(CustomWordRecord("pkx", "PadKeyExt"), parsed[0])
        assertEquals(CustomWordRecord("yx", "hello@example.com"), parsed[1])
        assertEquals(CustomWordRecord("dz", "上海市徐汇区"), parsed[2])

        val json = store.formatWordsJson(parsed)
        val reparsed = store.parseWordText(json)
        assertEquals(parsed, reparsed)
    }

    @Test
    fun parsesAndRoundTripsSymbolsAndKaomojiInTsvAndJson() {
        val tsv = """
            # triggers<Tab>symbol<Tab>name
            ohm,oumu	Ω	欧姆
            yygq,yyr	(　^ω^)	阴阳人
        """.trimIndent()

        val parsed = store.parseSymbolText(tsv)
        assertEquals(2, parsed.size)
        assertEquals(listOf("ohm", "oumu"), parsed[0].triggers)
        assertEquals("Ω", parsed[0].symbol)
        assertEquals("欧姆", parsed[0].name)

        val json = store.formatSymbolsJson(parsed)
        val reparsed = store.parseSymbolText(json)
        assertEquals(parsed, reparsed)
    }

    @Test
    fun customSymbolsIntegrateWithDirectSymbolLookupAndCuratedSearch() {
        store.upsertCustomSymbol(
            CustomSymbolRecord(symbol = "ℏ", name = "约化普朗克常数", triggers = listOf("hbar", "pulangke"))
        )
        val directEn = symbolRepo.matchDirectSymbols("hbar", englishMode = true)
        assertTrue("Expected ℏ in direct match: $directEn", directEn.any { it.symbol == "ℏ" })

        val directCn = symbolRepo.matchDirectSymbols("pulangke", englishMode = false)
        assertTrue("Expected ℏ in CN direct match: $directCn", directCn.any { it.symbol == "ℏ" })

        val vf = symbolRepo.searchCuratedSymbols("hbar", emptyMap())
        assertTrue("Expected ℏ in curated search: $vf", vf.any { it.symbol == "ℏ" })
    }
}
