package com.padkeyext.data.symbol

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomLexiconStoreTest {

    @After
    fun tearDown() {
        CustomLexiconStore.clearInMemoryForTest()
    }

    @Test
    fun parsesAndRoundTripsWordsInTsvAndJson() {
        val tsv = """
            # comment line
            pkx	PadKeyExt
            yx	hello@example.com
            dz 上海市徐汇区
        """.trimIndent()

        val parsed = CustomLexiconStore.parseWordText(tsv)
        assertEquals(3, parsed.size)
        assertEquals(CustomWordRecord("pkx", "PadKeyExt"), parsed[0])
        assertEquals(CustomWordRecord("yx", "hello@example.com"), parsed[1])
        assertEquals(CustomWordRecord("dz", "上海市徐汇区"), parsed[2])

        val json = CustomLexiconStore.formatWordsJson(parsed)
        val reparsed = CustomLexiconStore.parseWordText(json)
        assertEquals(parsed, reparsed)
    }

    @Test
    fun parsesAndRoundTripsSymbolsAndKaomojiInTsvAndJson() {
        val tsv = """
            # triggers<Tab>symbol<Tab>name
            ohm,oumu	Ω	欧姆
            yygq,yyr	(　^ω^)	阴阳人
        """.trimIndent()

        val parsed = CustomLexiconStore.parseSymbolText(tsv)
        assertEquals(2, parsed.size)
        assertEquals(listOf("ohm", "oumu"), parsed[0].triggers)
        assertEquals("Ω", parsed[0].symbol)
        assertEquals("欧姆", parsed[0].name)

        val json = CustomLexiconStore.formatSymbolsJson(parsed)
        val reparsed = CustomLexiconStore.parseSymbolText(json)
        assertEquals(parsed, reparsed)
    }

    @Test
    fun customSymbolsIntegrateWithDirectSymbolLookupAndCuratedSearch() {
        CustomLexiconStore.upsertCustomSymbol(
            CustomSymbolRecord(symbol = "ℏ", name = "约化普朗克常数", triggers = listOf("hbar", "pulangke"))
        )
        val directEn = SymbolRepository.matchDirectSymbols("hbar", englishMode = true)
        assertTrue("Expected ℏ in direct match: $directEn", directEn.any { it.symbol == "ℏ" })

        val directCn = SymbolRepository.matchDirectSymbols("pulangke", englishMode = false)
        assertTrue("Expected ℏ in CN direct match: $directCn", directCn.any { it.symbol == "ℏ" })

        val vf = SymbolRepository.searchCuratedSymbols("hbar", emptyMap())
        assertTrue("Expected ℏ in curated search: $vf", vf.any { it.symbol == "ℏ" })
    }
}
