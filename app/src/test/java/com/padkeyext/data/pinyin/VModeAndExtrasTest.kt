package com.padkeyext.data.pinyin

import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.symbol.SymbolAssetsIndex
import com.padkeyext.data.symbol.SymbolRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

class VModeAndExtrasTest {

    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpAssets() {
            val pinyinFile = listOf(
                File("src/main/assets/pinyin_dict.bin"),
                File("app/src/main/assets/pinyin_dict.bin")
            ).first { it.exists() }
            pinyinFile.inputStream().use { PinyinDictIndex.loadFromStreamForTest(it) }

            val emojiFile = listOf(
                File("src/main/assets/emoji_dict.bin"),
                File("app/src/main/assets/emoji_dict.bin")
            ).first { it.exists() }
            emojiFile.inputStream().use { SymbolAssetsIndex.loadEmojiFromStreamForTest(it) }

            val kaomojiFile = listOf(
                File("src/main/assets/kaomoji_dict.bin"),
                File("app/src/main/assets/kaomoji_dict.bin")
            ).first { it.exists() }
            kaomojiFile.inputStream().use { SymbolAssetsIndex.loadKaomojiFromStreamForTest(it) }
        }
    }

    @Test
    fun emojiAndKaomojiAssetsLoadExpectedEntries() {
        assertTrue(SymbolAssetsIndex.emojiCount.value >= 300)
        assertEquals(196, SymbolAssetsIndex.kaomojiCount.value)

        val kaomojiEntries = SymbolAssetsIndex.kaomojiEntries
        assertTrue(kaomojiEntries.all { it.aliases.isNotEmpty() })
        assertTrue(kaomojiEntries.none { "yanwenzi" in it.aliases })
        assertTrue(kaomojiEntries.all { it.name.isNotBlank() && it.name != it.symbol })

        val kaomojiValues = kaomojiEntries.map { it.symbol }.toSet()
        assertTrue("|∀ﾟ" in kaomojiValues)
        assertTrue("\u3000" in kaomojiValues)
        assertTrue("\u200B" in kaomojiValues)
        assertTrue(kaomojiEntries.any { it.name == "举高高" && it.symbol.contains('\n') })
        assertTrue(kaomojiEntries.any { it.name == "望po石" && it.symbol.contains('\n') })
        assertEquals("偷看", SymbolAssetsIndex.lookupBySymbol("|∀ﾟ")?.name)
        assertEquals("喝茶", SymbolAssetsIndex.lookupBySymbol("( ´_ゝ`)旦")?.name)
        assertEquals("QB", SymbolAssetsIndex.lookupBySymbol("/( ◕‿‿◕ )\\")?.name)
    }

    @Test
    fun vModeFormatsDateTimeNumbersAndEvaluatesMath() {
        val fixedTimeMs = 1_764_416_834_000L

        val vDate = VModeEngine.query("vdate", emptyMap(), fixedTimeMs)
        assertTrue(vDate.candidates.any { Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(it.text) })
        assertTrue(VModeEngine.query("vrq", emptyMap(), fixedTimeMs).candidates.isNotEmpty())

        val vTime = VModeEngine.query("vtime", emptyMap(), fixedTimeMs)
        assertTrue(vTime.candidates.any { Regex("^\\d{2}:\\d{2}$").matches(it.text) })
        assertTrue(VModeEngine.query("vsj", emptyMap(), fixedTimeMs).candidates.isNotEmpty())

        val calc1 = VModeEngine.query("v198*3+25", emptyMap(), fixedTimeMs)
        assertEquals("619", calc1.candidates.first().text)

        val calc2 = VModeEngine.query("v(12+8)/4", emptyMap(), fixedTimeMs)
        assertEquals("5", calc2.candidates.first().text)

        val num1234 = VModeEngine.query("v1234", emptyMap(), fixedTimeMs)
        assertTrue(num1234.candidates.any { it.text == "一千二百三十四" })
        assertTrue(num1234.candidates.any { it.text == "壹仟贰佰叁拾肆" })

        val num125 = VModeEngine.query("v12.5", emptyMap(), fixedTimeMs)
        assertTrue(num125.candidates.any { it.text == "壹拾贰元伍角" })

        val num5 = VModeEngine.query("v5", emptyMap(), fixedTimeMs)
        assertTrue(num5.candidates.any { it.text == "⑤" })
    }

    @Test
    fun vModeSearchesKaomojiAndEmojiCleanly() {
        val jgg = VModeEngine.query("vyjgg", emptyMap())
        val jggCand = jgg.candidates.firstOrNull { it.text == "举高高" }
        assertTrue("Expected 举高高 in ${jgg.candidates.map { it.text }}", jggCand != null)
        assertFalse(jggCand!!.text.contains('\n'))
        assertTrue(jggCand.commitText.contains('\n'))

        val tk = VModeEngine.query("vytk", emptyMap())
        assertTrue(tk.candidates.any { it.commitText == "|∀ﾟ" })

        val liuhan = VModeEngine.query("vyliuhan", emptyMap())
        assertTrue(liuhan.candidates.any { it.commitText == "(;´Д`)" && it.annotation == "流汗" })
        assertTrue(VModeEngine.query("vyhan", emptyMap()).candidates.any { it.commitText == "(;´Д`)" })

        val hecha = VModeEngine.query("vyhecha", emptyMap())
        assertEquals("( ´_ゝ`)旦", hecha.candidates.first().commitText)
        assertEquals("喝茶", hecha.candidates.first().annotation)
        assertEquals("( ´_ゝ`)旦", VModeEngine.query("vyhc", emptyMap()).candidates.first().commitText)

        val qb = VModeEngine.query("vyqb", emptyMap())
        assertEquals("/( ◕‿‿◕ )\\", qb.candidates.first().commitText)

        val chaofeng = VModeEngine.query("vychaofeng", emptyMap())
        assertTrue(chaofeng.candidates.any { it.commitText == "σ`∀´)" })
        assertTrue(VModeEngine.query("vycf", emptyMap()).candidates.any { it.commitText == "σ`∀´)" })

        assertTrue(VModeEngine.query("vyliule", emptyMap()).candidates.any { it.commitText == "ᕕ( ᐛ )ᕗ" })
        assertTrue(VModeEngine.query("vypao", emptyMap()).candidates.any { it.commitText == "ᕕ( ᐛ )ᕗ" })

        assertTrue(VModeEngine.query("vywulian", emptyMap()).candidates.any { it.commitText == "(つд⊂)" })
        assertTrue(VModeEngine.query("vywl", emptyMap()).candidates.any { it.commitText == "(つд⊂)" })

        assertTrue(VModeEngine.query("vyjingli", emptyMap()).candidates.any { it.commitText == "( `д´)7" })
        assertTrue(VModeEngine.query("vyjl", emptyMap()).candidates.any { it.commitText == "( `д´)7" })

        assertEquals("( ﾟ∀。)", VModeEngine.query("vyfeige", emptyMap()).candidates.first().commitText)
        assertEquals("( ﾟ∀。)", VModeEngine.query("vyfg", emptyMap()).candidates.first().commitText)

        assertTrue(VModeEngine.query("vykoushui", emptyMap()).candidates.any { it.commitText == "( ´ρ`)" })
        assertTrue(VModeEngine.query("vyfadou", emptyMap()).candidates.any { it.commitText == "(((\u3000ﾟдﾟ)))" })

        val kaixin = VModeEngine.query("vykx", emptyMap())
        assertFalse(kaixin.candidates.any { it.commitText == "|∀ﾟ" })

        assertTrue(VModeEngine.query("vybb", emptyMap()).candidates.any { it.commitText == "(;´Д`)" })
        assertTrue(VModeEngine.query("vybeibao", emptyMap()).candidates.any { it.commitText == "(;´Д`)" })
        assertTrue(VModeEngine.query("vyyygq", emptyMap()).candidates.any { it.commitText == "(\u3000^ω^)" && it.annotation == "阴阳人" })
        assertTrue(VModeEngine.query("vyxsj", emptyMap()).candidates.any { it.commitText == "(｡◕∀◕｡)" && it.annotation == "小商君" })
        assertEquals("(\u3000ﾟ 灬ﾟ)", VModeEngine.query("vyfeishu", emptyMap()).candidates.first().commitText)
        assertEquals("(\u3000ﾟ 灬ﾟ)", VModeEngine.query("vyfs", emptyMap()).candidates.first().commitText)
        assertTrue(VModeEngine.query("vyciallo", emptyMap()).candidates.any { it.commitText == "(<ゝω・) ☆" })
        assertTrue(VModeEngine.query("vyddhc", emptyMap()).candidates.any { it.commitText == "( ´_ゝ`)旦" })
        assertTrue(VModeEngine.query("vycbddl", emptyMap()).candidates.any { it.commitText == "(|||^ヮ^)" })
        assertTrue(VModeEngine.query("vyrzj", emptyMap()).candidates.any { it.commitText == "( ﾟ∀。)" })

        assertTrue(VModeEngine.query("vyshuaxin", emptyMap()).candidates.any { it.text == "F5欧拉" })
        assertTrue(VModeEngine.query("vysrkl", emptyMap()).candidates.any { it.text == "举高高" })
        assertTrue(VModeEngine.query("vysrkl", emptyMap()).candidates.any { it.text == "Happy肥肥Day" })
        assertTrue(VModeEngine.query("vylxh", emptyMap()).candidates.any { it.text == "冰箱先生" })
        assertTrue(VModeEngine.query("vyhaqi", emptyMap()).candidates.any { it.text == "喵喵酱" })
        assertTrue(VModeEngine.query("vywsyqn", emptyMap()).candidates.any { it.text == "碣石" })

        val gou = VModeEngine.query("vbgou", emptyMap())
        assertTrue(gou.candidates.any { it.commitText == "🐶" })
    }

    @Test
    fun syllableCursorJumpUrlDetectionAndPinyinEmojiWork() {
        val raw = "zhengdejiade"
        val step1 = PinyinEngine.nextSyllableCursor(raw, 0, forward = true)
        assertEquals(5, step1) // zheng|dejiade
        val step2 = PinyinEngine.nextSyllableCursor(raw, step1, forward = true)
        assertEquals(7, step2) // zhengde|jiade
        val stepBack = PinyinEngine.nextSyllableCursor(raw, step2, forward = false)
        assertEquals(5, stepBack)

        assertTrue(PinyinEngine.isUrlTriggerPrefix("www"))
        assertTrue(PinyinEngine.isUrlOrEmailRaw("abc@qq.com"))
        assertFalse(PinyinEngine.isUrlTriggerPrefix("nihao"))
        assertFalse(PinyinEngine.isUrlOrEmailRaw("nihao"))

        val kaixinCands = PinyinEngine.queryCandidates(
            rawInput = "kaixin",
            symbolUsage = emptyMap(),
            settings = PadKeySettings(enablePinyinEmoji = true)
        )
        assertTrue(kaixinCands.isNotEmpty())
        assertTrue(kaixinCands.first().text != "😊")
        assertTrue(kaixinCands.any { it.commitText == "😊" })
    }

    @Test
    fun curatedSymbolCategoriesAndVfSearchWork() {
        assertEquals(11, SymbolRepository.categories.size)

        val delta = VModeEngine.query("vfdelta", emptyMap()).candidates.map { it.commitText }
        assertTrue("Expected δ in vfdelta: $delta", "δ" in delta)

        val kelvin = VModeEngine.query("vfkew", emptyMap()).candidates.map { it.commitText }
        assertTrue("Expected K in vfkew: $kelvin", "K" in kelvin)

        val euro = VModeEngine.query("vfouyuan", emptyMap()).candidates.map { it.commitText }
        assertTrue("Expected € in vfouyuan: $euro", "€" in euro)

        val star = VModeEngine.query("vfxing", emptyMap()).candidates.map { it.commitText }
        assertTrue("Expected ☆ or ★ in vfxing: $star", "☆" in star || "★" in star)

        val tri = VModeEngine.query("vfsanjiao", emptyMap()).candidates.map { it.commitText }
        assertTrue("Expected △ in vfsanjiao: $tri", "△" in tri)
    }
}
