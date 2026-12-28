package com.padkeyext.data.japanese

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

class JapaneseEngineTest {

    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpDict() {
            val dictFile = listOf(
                File("src/main/assets/japanese_dict.bin"),
                File("app/src/main/assets/japanese_dict.bin")
            ).first { it.exists() }
            dictFile.inputStream().use { stream ->
                JapaneseDictIndex.loadFromStreamForTest(stream)
            }

            val connFile = listOf(
                File("src/main/assets/japanese_conn.bin"),
                File("app/src/main/assets/japanese_conn.bin")
            ).first { it.exists() }
            connFile.inputStream().use { stream ->
                JapaneseDictIndex.loadConnectionFromStreamForTest(stream)
            }

            val singleKanjiFile = listOf(
                File("src/main/assets/japanese_single_kanji.bin"),
                File("app/src/main/assets/japanese_single_kanji.bin")
            ).first { it.exists() }
            singleKanjiFile.inputStream().use { stream ->
                JapaneseDictIndex.loadSingleKanjiFromStreamForTest(stream)
            }
        }
    }

    @Test
    fun dictionaryLoadsExpectedEntries() {
        assertTrue(JapaneseDictIndex.loadedCount.value >= 200_000)
    }

    @Test
    fun romajiConverterHandlesSokuonYoonHatsuonAndLongVowel() {
        assertEquals("こんにちは", RomajiConverter.toCommitHiragana("konnnichiha"))
        assertEquals("こんいちは", RomajiConverter.toCommitHiragana("konnichiha"))
        assertEquals("きって", RomajiConverter.toCommitHiragana("kitte"))
        assertEquals("しゃしん", RomajiConverter.toCommitHiragana("shashin"))
        assertEquals("んあ", RomajiConverter.toCommitHiragana("n'a"))
        assertEquals("にほn", RomajiConverter.convert("nihon").display)
        assertEquals("にほん", RomajiConverter.toCommitHiragana("nihon"))
        assertEquals("こーひー", RomajiConverter.toCommitHiragana("ko-hi-"))
        assertEquals("コーヒー", RomajiConverter.hiraganaToKatakana("こーひー"))
        assertEquals("っち", RomajiConverter.toCommitHiragana("tchi"))
    }

    @Test
    fun kanjiLookupAndKanaFallbacksWork() {
        val nihongo = JapaneseEngine.queryAll("nihongo")
        assertTrue(
            "Expected 日本語 in ${nihongo.candidates.map { it.text }}",
            nihongo.candidates.any { it.text == "日本語" }
        )
        assertTrue(nihongo.candidates.any { it.text == "にほんご" })
        assertTrue(nihongo.candidates.any { it.text == "ニホンゴ" })

        val tokyo = JapaneseEngine.queryAll("toukyou")
        assertTrue(tokyo.candidates.any { it.text == "東京" })

        val arigatou = JapaneseEngine.queryAll("arigatou")
        assertTrue(arigatou.candidates.any { it.text == "ありがとう" })

        val computer = JapaneseEngine.queryAll("konpyu-ta-")
        assertTrue(
            "Expected コンピューター in ${computer.candidates.map { it.text }}",
            computer.candidates.any { it.text == "コンピューター" }
        )

        val kaigishitsu = JapaneseEngine.queryAll("kaigishitsu")
        assertTrue(
            "Expected 会議室 in ${kaigishitsu.candidates.map { it.text }}",
            kaigishitsu.candidates.any { it.text == "会議室" }
        )
    }

    @Test
    fun posViterbiDecodesConjugationsAndSentences() {
        val sentence = JapaneseEngine.queryAll("watashihanihongogasuki")
        val sentenceTexts = sentence.candidates.map { it.text }
        assertTrue(
            "Expected 私は日本語が好き in top 2 of $sentenceTexts",
            sentenceTexts.take(2).contains("私は日本語が好き")
        )

        val tabe = JapaneseEngine.queryAll("taberarenakatta")
        assertTrue(
            "Expected 食べられなかった in ${tabe.candidates.map { it.text }}",
            tabe.candidates.any { it.text == "食べられなかった" }
        )

        val benkyou = JapaneseEngine.queryAll("benkyoushiteimasu")
        assertTrue(
            "Expected 勉強しています in ${benkyou.candidates.map { it.text }}",
            benkyou.candidates.any { it.text == "勉強しています" }
        )
    }

    @Test
    fun singleKanjiExposesRichHomophonesForChi() {
        val chi = JapaneseEngine.queryAll("chi").candidates.map { it.text }
        assertTrue(
            "Expected >= 25 candidates for chi, got ${chi.size}: $chi",
            chi.size >= 25
        )
        for (expected in listOf("地", "血", "知", "智", "治", "乳", "千", "値", "痴", "恥", "遅", "持", "致", "池", "置")) {
            assertTrue("Expected $expected in chi candidates: $chi", expected in chi)
        }
    }

    @Test
    fun partialPrefixCandidateForWatashihaConsumesFullWatashiLeavingHa() {
        val res = JapaneseEngine.queryAll("watashiha")
        val watashi = res.candidates.firstOrNull { it.text == "私" }
        assertTrue("Expected partial candidate 私 in ${res.candidates.map { "${it.text}(${it.consumedLength})" }}", watashi != null)
        assertEquals(7, watashi!!.consumedLength)
        assertEquals("ha", "watashiha".substring(watashi.consumedLength))
    }
}