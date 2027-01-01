package com.padkeyext.data.english

import com.padkeyext.AppContainer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

class EnglishEngineTest {

    companion object {
        private val container = AppContainer.createIsolated()

        @JvmStatic
        @BeforeClass
        fun setUpDict() {
            AppContainer.install(container)
            val dictFile = listOf(
                File("src/main/assets/english_dict.bin"),
                File("app/src/main/assets/english_dict.bin")
            ).first { it.exists() }
            dictFile.inputStream().use { stream ->
                container.englishDictIndex.loadFromStream(stream)
            }
        }
    }

    private val dict get() = container.englishDictIndex
    private val engine get() = container.englishEngine

    @Test
    fun dictionaryLoadsAndRecognizesCommonWords() {
        assertTrue(dict.loadedCount.value >= 140_000)
        assertTrue(dict.isExactWord("android"))
        assertTrue(dict.isExactWord("keyboard"))
        assertTrue(dict.isExactWord("hello"))
        assertTrue(dict.isExactWord("sedimentary"))
    }

    @Test
    fun rawInputFirstWithPrefixCompletions() {
        val res = engine.queryAll("envir")
        assertTrue(res.candidates.isNotEmpty())
        assertEquals("envir", res.candidates[0].text)
        assertTrue(
            "Expected environment in ${res.candidates.map { it.text }}",
            res.candidates.any { it.text == "environment" }
        )

        val sed = engine.queryAll("sedimenta")
        assertEquals("sedimenta", sed.candidates[0].text)
        assertEquals("", sed.displayInfo.correctedHint)
        assertEquals("sedimentary", sed.candidates[1].text)
    }

    @Test
    fun preservesCasingAndHandlesPronounI() {
        val title = engine.queryAll("Envir")
        assertEquals("Envir", title.candidates[0].text)
        assertTrue(title.candidates.any { it.text == "Environment" })

        val upper = engine.queryAll("HELO")
        assertTrue(upper.candidates.any { it.text == "HELLO" })

        val pronounAuto = engine.queryAll("i", enableAutoCorrect = true)
        assertEquals("I", pronounAuto.candidates[0].text)
        assertEquals("i", pronounAuto.candidates[1].text)

        val pronounRaw = engine.queryAll("i", enableAutoCorrect = false)
        assertEquals("i", pronounRaw.candidates[0].text)
        assertEquals("I", pronounRaw.candidates[1].text)
    }

    @Test
    fun recoversOneEditTyposAndAdjacentKeyHits() {
        val swap = engine.queryAll("teh")
        assertEquals("the", swap.displayInfo.correctedHint)
        assertTrue(swap.candidates.any { it.text == "the" })

        val extra = engine.queryAll("helllo")
        assertTrue(extra.candidates.any { it.text == "hello" })

        val neighbor = engine.queryAll("wprld")
        assertTrue(neighbor.candidates.any { it.text == "world" })

        val sedment = engine.queryAll("sedment")
        val sedmentCands = sedment.candidates.map { it.text }
        assertTrue("Expected sediment in $sedmentCands", "sediment" in sedmentCands)
        assertTrue("Expected segment in $sedmentCands", "segment" in sedmentCands)
        assertTrue("Expected sedimentary in $sedmentCands", "sedimentary" in sedmentCands)

        val sedmentry = engine.queryAll("sedmentry")
        assertTrue(
            "Expected sedimentary in ${sedmentry.candidates.map { it.text }}",
            sedmentry.candidates.any { it.text == "sedimentary" }
        )

        val definately = engine.queryAll("definately")
        assertTrue(
            "Expected definitely in ${definately.candidates.map { it.text }}",
            definately.candidates.any { it.text == "definitely" }
        )
    }

    @Test
    fun directPhysicsGreekAndCurrencySymbolsWorkInEnglish() {
        val delta = engine.queryAll("delta").candidates.map { it.text }
        assertTrue("Expected δ and Δ in delta candidates: $delta", "δ" in delta && "Δ" in delta)

        val kelvin = engine.queryAll("kelvin").candidates.map { it.text }
        assertTrue("Expected K in kelvin candidates: $kelvin", "K" in kelvin)

        val euro = engine.queryAll("euro").candidates.map { it.text }
        assertTrue("Expected € in euro candidates: $euro", "€" in euro)

        val zeta = engine.queryAll("zeta").candidates.map { it.text }
        assertTrue("Expected ζ in zeta candidates: $zeta", "ζ" in zeta)

        val tau = engine.queryAll("tau").candidates.map { it.text }
        assertTrue("Expected τ in tau candidates: $tau", "τ" in tau)
    }
}
