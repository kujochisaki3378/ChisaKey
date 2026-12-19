package com.padkeyext.data.english

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

class EnglishEngineTest {

    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpDict() {
            val dictFile = listOf(
                File("src/main/assets/english_dict.bin"),
                File("app/src/main/assets/english_dict.bin")
            ).first { it.exists() }
            dictFile.inputStream().use { stream ->
                EnglishDictIndex.loadFromStreamForTest(stream)
            }
        }
    }

    @Test
    fun dictionaryLoadsAndRecognizesCommonWords() {
        assertTrue(EnglishDictIndex.loadedCount.value >= 140_000)
        assertTrue(EnglishDictIndex.isExactWord("android"))
        assertTrue(EnglishDictIndex.isExactWord("keyboard"))
        assertTrue(EnglishDictIndex.isExactWord("hello"))
        assertTrue(EnglishDictIndex.isExactWord("sedimentary"))
    }

    @Test
    fun rawInputFirstWithPrefixCompletions() {
        val res = EnglishEngine.queryAll("envir")
        assertTrue(res.candidates.isNotEmpty())
        assertEquals("envir", res.candidates[0].text)
        assertTrue(
            "Expected environment in ${res.candidates.map { it.text }}",
            res.candidates.any { it.text == "environment" }
        )

        val sed = EnglishEngine.queryAll("sedimenta")
        assertEquals("sedimenta", sed.candidates[0].text)
        assertEquals("", sed.displayInfo.correctedHint)
        assertEquals("sedimentary", sed.candidates[1].text)
    }

    @Test
    fun preservesCasingAndHandlesPronounI() {
        val title = EnglishEngine.queryAll("Envir")
        assertEquals("Envir", title.candidates[0].text)
        assertTrue(title.candidates.any { it.text == "Environment" })

        val upper = EnglishEngine.queryAll("HELO")
        assertTrue(upper.candidates.any { it.text == "HELLO" })

        val pronounAuto = EnglishEngine.queryAll("i", enableAutoCorrect = true)
        assertEquals("I", pronounAuto.candidates[0].text)
        assertEquals("i", pronounAuto.candidates[1].text)

        val pronounRaw = EnglishEngine.queryAll("i", enableAutoCorrect = false)
        assertEquals("i", pronounRaw.candidates[0].text)
        assertEquals("I", pronounRaw.candidates[1].text)
    }

    @Test
    fun recoversOneEditTyposAndAdjacentKeyHits() {
        val swap = EnglishEngine.queryAll("teh")
        assertEquals("the", swap.displayInfo.correctedHint)
        assertTrue(swap.candidates.any { it.text == "the" })

        val extra = EnglishEngine.queryAll("helllo")
        assertTrue(extra.candidates.any { it.text == "hello" })

        val neighbor = EnglishEngine.queryAll("wprld")
        assertTrue(neighbor.candidates.any { it.text == "world" })

        val sedment = EnglishEngine.queryAll("sedment")
        val sedmentCands = sedment.candidates.map { it.text }
        assertTrue("Expected sediment in $sedmentCands", "sediment" in sedmentCands)
        assertTrue("Expected segment in $sedmentCands", "segment" in sedmentCands)
        assertTrue("Expected sedimentary in $sedmentCands", "sedimentary" in sedmentCands)

        val sedmentry = EnglishEngine.queryAll("sedmentry")
        assertTrue(
            "Expected sedimentary in ${sedmentry.candidates.map { it.text }}",
            sedmentry.candidates.any { it.text == "sedimentary" }
        )

        val definately = EnglishEngine.queryAll("definately")
        assertTrue(
            "Expected definitely in ${definately.candidates.map { it.text }}",
            definately.candidates.any { it.text == "definitely" }
        )
    }

    @Test
    fun directPhysicsGreekAndCurrencySymbolsWorkInEnglish() {
        val delta = EnglishEngine.queryAll("delta").candidates.map { it.text }
        assertTrue("Expected δ and Δ in delta candidates: $delta", "δ" in delta && "Δ" in delta)

        val kelvin = EnglishEngine.queryAll("kelvin").candidates.map { it.text }
        assertTrue("Expected K in kelvin candidates: $kelvin", "K" in kelvin)

        val euro = EnglishEngine.queryAll("euro").candidates.map { it.text }
        assertTrue("Expected € in euro candidates: $euro", "€" in euro)

        val zeta = EnglishEngine.queryAll("zeta").candidates.map { it.text }
        assertTrue("Expected ζ in zeta candidates: $zeta", "ζ" in zeta)

        val tau = EnglishEngine.queryAll("tau").candidates.map { it.text }
        assertTrue("Expected τ in tau candidates: $tau", "τ" in tau)
    }
}
