package com.padkeyext.ime

import com.padkeyext.AppContainer
import com.padkeyext.data.pinyin.ChineseScriptConverter
import org.junit.Assert.assertEquals
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

/**
 * Pure-JVM tests for the edit-panel text transforms: [ImeSoftTextTransformHelper.cycleLatinCase]
 * and [ImeSoftTextTransformHelper.toggleChineseScript] (with fake converters and with the real
 * bundled OpenCC dictionary).
 */
class ImeSoftTextTransformHelperTest {

    companion object {
        private val container = AppContainer.createIsolated()

        private fun findAsset(name: String): File = listOf(
            File("src/main/assets/$name"),
            File("app/src/main/assets/$name")
        ).first { it.isFile }

        @JvmStatic
        @BeforeClass
        fun loadConverter() {
            AppContainer.install(container)
            findAsset("s2t_dict.bin").inputStream().use { container.chineseScriptConverter.loadFromStream(it) }
        }
    }

    private val simpToTrad = mapOf('汉' to '漢', '体' to '體')
    private val tradToSimp = simpToTrad.entries.associate { it.value to it.key }

    private fun toSimplified(s: String): String = buildString {
        for (ch in s) append(tradToSimp[ch] ?: ch)
    }

    private fun toTraditional(s: String): String = buildString {
        for (ch in s) append(simpToTrad[ch] ?: ch)
    }

    private val isTraditionalChar: (Char) -> Boolean = { it in tradToSimp }

    // ────────────────────────────── cycleLatinCase ──────────────────────────────

    @Test
    fun lowerThenTitleThenUpperThenLower() {
        val title = ImeSoftTextTransformHelper.cycleLatinCase("hello world")
        assertEquals("Hello World", title)
        val upper = ImeSoftTextTransformHelper.cycleLatinCase(title)
        assertEquals("HELLO WORLD", upper)
        assertEquals("hello world", ImeSoftTextTransformHelper.cycleLatinCase(upper))
    }

    @Test
    fun separatorsPunctuationCjkAndDigitsStartNewTitleWords() {
        assertEquals("Foo_Bar-Baz", ImeSoftTextTransformHelper.cycleLatinCase("foo_bar-baz"))
        assertEquals("中文Hello World!", ImeSoftTextTransformHelper.cycleLatinCase("中文hello world!"))
        assertEquals("Hello123World", ImeSoftTextTransformHelper.cycleLatinCase("hello123world"))
        // "Hello-World" is already mixed-case -> next step is all uppercase.
        assertEquals("HELLO-WORLD", ImeSoftTextTransformHelper.cycleLatinCase("Hello-World"))
    }

    @Test
    fun singleLettersNeverStallBetweenTitleAndUpper() {
        assertEquals("A", ImeSoftTextTransformHelper.cycleLatinCase("a"))
        assertEquals("a", ImeSoftTextTransformHelper.cycleLatinCase("A"))
        assertEquals("A B", ImeSoftTextTransformHelper.cycleLatinCase("a b"))
        assertEquals("a b", ImeSoftTextTransformHelper.cycleLatinCase("A B"))
    }

    @Test
    fun mixedCaseCyclesUpperLowerTitle() {
        var text = "hElLo"
        text = ImeSoftTextTransformHelper.cycleLatinCase(text)
        assertEquals("HELLO", text)
        text = ImeSoftTextTransformHelper.cycleLatinCase(text)
        assertEquals("hello", text)
        text = ImeSoftTextTransformHelper.cycleLatinCase(text)
        assertEquals("Hello", text)
    }

    @Test
    fun accentedLatinLettersAlsoCycle() {
        val title = ImeSoftTextTransformHelper.cycleLatinCase("café")
        assertEquals("Café", title)
        val upper = ImeSoftTextTransformHelper.cycleLatinCase(title)
        assertEquals("CAFÉ", upper)
        assertEquals("café", ImeSoftTextTransformHelper.cycleLatinCase(upper))
    }

    @Test
    fun textWithoutLatinLettersIsUnchanged() {
        for (text in listOf("", "中文123!@#", "123456", "，。！？", "😀😀")) {
            assertEquals(text, ImeSoftTextTransformHelper.cycleLatinCase(text))
        }
    }

    // ────────────────────────────── toggleChineseScript ──────────────────────────────

    @Test
    fun traditionalAndMixedTextUnifyToSimplified() {
        assertEquals(
            "汉字",
            ImeSoftTextTransformHelper.toggleChineseScript("漢字", isTraditionalChar, ::toSimplified, ::toTraditional)
        )
        assertEquals(
            "汉汉",
            ImeSoftTextTransformHelper.toggleChineseScript("汉漢", isTraditionalChar, ::toSimplified, ::toTraditional)
        )
    }

    @Test
    fun simplifiedTextConvertsToTraditional() {
        assertEquals(
            "漢體",
            ImeSoftTextTransformHelper.toggleChineseScript("汉体", isTraditionalChar, ::toSimplified, ::toTraditional)
        )
    }

    @Test
    fun identicalTextIsReturnedUnchanged() {
        assertEquals(
            "abc123",
            ImeSoftTextTransformHelper.toggleChineseScript("abc123", isTraditionalChar, ::toSimplified, ::toTraditional)
        )
        assertEquals(
            "",
            ImeSoftTextTransformHelper.toggleChineseScript("", isTraditionalChar, ::toSimplified, ::toTraditional)
        )
    }

    @Test
    fun realBundledConverterTogglesBackAndForth() {
        AppContainer.install(container)
        val traditional = ImeSoftTextTransformHelper.toggleChineseScriptWithConverter("汉字")
        assertEquals("漢字", traditional)
        assertEquals("汉字", ImeSoftTextTransformHelper.toggleChineseScriptWithConverter(traditional))
    }
}
