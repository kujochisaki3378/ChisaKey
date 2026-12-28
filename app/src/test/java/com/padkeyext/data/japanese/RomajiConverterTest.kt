package com.padkeyext.data.japanese

import com.padkeyext.data.input.SmartInputHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RomajiConverterTest {

    @Test
    fun mapsWatashiCursorAndStepsByKana() {
        val raw = "watashi" // わ(0..2) た(2..4) し(4..7) -> "わたし"
        assertEquals("わたし", RomajiConverter.convert(raw).display)

        assertEquals(0, RomajiConverter.mapRawCursorToDisplay(raw, 0))
        assertEquals(1, RomajiConverter.mapRawCursorToDisplay(raw, 2)) // わ|たし
        assertEquals(2, RomajiConverter.mapRawCursorToDisplay(raw, 4)) // わた|し
        assertEquals(3, RomajiConverter.mapRawCursorToDisplay(raw, 7)) // わたし|

        // Tapping display boundaries never lands inside w|a or s|hi
        assertEquals(0, RomajiConverter.mapDisplayOffsetToRawCursor(raw, 0))
        assertEquals(2, RomajiConverter.mapDisplayOffsetToRawCursor(raw, 1))
        assertEquals(4, RomajiConverter.mapDisplayOffsetToRawCursor(raw, 2))
        assertEquals(7, RomajiConverter.mapDisplayOffsetToRawCursor(raw, 3))

        // Stepping left / right moves across whole kana units
        assertEquals(4, RomajiConverter.stepRawCursorByKana(raw, 7, -1))
        assertEquals(2, RomajiConverter.stepRawCursorByKana(raw, 4, -1))
        assertEquals(0, RomajiConverter.stepRawCursorByKana(raw, 2, -1))
        assertEquals(0, RomajiConverter.stepRawCursorByKana(raw, 0, -1))
        assertEquals(2, RomajiConverter.stepRawCursorByKana(raw, 0, +1))
        assertEquals(4, RomajiConverter.stepRawCursorByKana(raw, 2, +1))
        assertEquals(7, RomajiConverter.stepRawCursorByKana(raw, 4, +1))
        assertEquals(7, RomajiConverter.stepRawCursorByKana(raw, 7, +1))
        assertEquals(2, RomajiConverter.stepRawCursorByKana(raw, 7, -2))
    }

    @Test
    fun mapsKonnichiwaWithHatsuonBoundaries() {
        val raw = "konnichiwa" // こ(0..2) ん(2..4) い(4..5) ち(5..8) わ(8..10) -> "こんいちわ"
        assertEquals("こんいちわ", RomajiConverter.convert(raw).display)

        assertEquals(0, RomajiConverter.mapRawCursorToDisplay(raw, 0))
        assertEquals(1, RomajiConverter.mapRawCursorToDisplay(raw, 2))
        assertEquals(2, RomajiConverter.mapRawCursorToDisplay(raw, 4))
        assertEquals(3, RomajiConverter.mapRawCursorToDisplay(raw, 5))
        assertEquals(4, RomajiConverter.mapRawCursorToDisplay(raw, 8))
        assertEquals(5, RomajiConverter.mapRawCursorToDisplay(raw, 10))

        assertEquals(0, RomajiConverter.mapDisplayOffsetToRawCursor(raw, 0))
        assertEquals(2, RomajiConverter.mapDisplayOffsetToRawCursor(raw, 1))
        assertEquals(4, RomajiConverter.mapDisplayOffsetToRawCursor(raw, 2))
        assertEquals(5, RomajiConverter.mapDisplayOffsetToRawCursor(raw, 3))
        assertEquals(8, RomajiConverter.mapDisplayOffsetToRawCursor(raw, 4))
        assertEquals(10, RomajiConverter.mapDisplayOffsetToRawCursor(raw, 5))

        assertEquals(8, RomajiConverter.stepRawCursorByKana(raw, 10, -1))
        assertEquals(5, RomajiConverter.stepRawCursorByKana(raw, 8, -1))
        assertEquals(4, RomajiConverter.stepRawCursorByKana(raw, 5, -1))
        assertEquals(2, RomajiConverter.stepRawCursorByKana(raw, 4, -1))
        assertEquals(0, RomajiConverter.stepRawCursorByKana(raw, 2, -1))
    }

    @Test
    fun mapsGakkouWithSokuonBoundaries() {
        val raw = "gakkou" // が(0..2) っ(2..3) こ(3..5) う(5..6) -> "がっこう"
        assertEquals("がっこう", RomajiConverter.convert(raw).display)

        assertEquals(0, RomajiConverter.mapRawCursorToDisplay(raw, 0))
        assertEquals(1, RomajiConverter.mapRawCursorToDisplay(raw, 2))
        assertEquals(2, RomajiConverter.mapRawCursorToDisplay(raw, 3))
        assertEquals(3, RomajiConverter.mapRawCursorToDisplay(raw, 5))
        assertEquals(4, RomajiConverter.mapRawCursorToDisplay(raw, 6))

        assertEquals(0, RomajiConverter.mapDisplayOffsetToRawCursor(raw, 0))
        assertEquals(2, RomajiConverter.mapDisplayOffsetToRawCursor(raw, 1))
        assertEquals(3, RomajiConverter.mapDisplayOffsetToRawCursor(raw, 2))
        assertEquals(5, RomajiConverter.mapDisplayOffsetToRawCursor(raw, 3))
        assertEquals(6, RomajiConverter.mapDisplayOffsetToRawCursor(raw, 4))

        assertEquals(5, RomajiConverter.stepRawCursorByKana(raw, 6, -1))
        assertEquals(3, RomajiConverter.stepRawCursorByKana(raw, 5, -1))
        assertEquals(2, RomajiConverter.stepRawCursorByKana(raw, 3, -1))
        assertEquals(0, RomajiConverter.stepRawCursorByKana(raw, 2, -1))
        assertEquals(2, RomajiConverter.stepRawCursorByKana(raw, 0, +1))
        assertEquals(3, RomajiConverter.stepRawCursorByKana(raw, 2, +1))
        assertEquals(5, RomajiConverter.stepRawCursorByKana(raw, 3, +1))
        assertEquals(6, RomajiConverter.stepRawCursorByKana(raw, 5, +1))
    }

    @Test
    fun mapsYoonKyaWithoutLandingMidSyllable() {
        val raw = "kya" // きゃ(0..3 -> display 0..2)
        assertEquals("きゃ", RomajiConverter.convert(raw).display)

        assertEquals(0, RomajiConverter.mapRawCursorToDisplay(raw, 0))
        assertEquals(0, RomajiConverter.mapRawCursorToDisplay(raw, 1))
        assertEquals(0, RomajiConverter.mapRawCursorToDisplay(raw, 2))
        assertEquals(2, RomajiConverter.mapRawCursorToDisplay(raw, 3))

        assertEquals(0, RomajiConverter.mapDisplayOffsetToRawCursor(raw, 0))
        // Tapping between き and ゃ must snap to a valid complete-kana boundary (0 or 3), never 1 or 2
        val midTap = RomajiConverter.mapDisplayOffsetToRawCursor(raw, 1)
        assertTrue("Expected complete kana boundary (0 or 3), got $midTap", midTap == 0 || midTap == 3)
        assertEquals(3, RomajiConverter.mapDisplayOffsetToRawCursor(raw, 2))

        assertEquals(0, RomajiConverter.stepRawCursorByKana(raw, 3, -1))
        assertEquals(3, RomajiConverter.stepRawCursorByKana(raw, 0, +1))
    }

    @Test
    fun mapsIncompletePendingConsonantInWatas() {
        val raw = "watas" // わ(0..2) た(2..4) s(4..5 pending) -> "わたs"
        assertEquals("わたs", RomajiConverter.convert(raw).display)

        assertEquals(0, RomajiConverter.mapRawCursorToDisplay(raw, 0))
        assertEquals(1, RomajiConverter.mapRawCursorToDisplay(raw, 2))
        assertEquals(2, RomajiConverter.mapRawCursorToDisplay(raw, 4))
        assertEquals(3, RomajiConverter.mapRawCursorToDisplay(raw, 5))

        assertEquals(0, RomajiConverter.mapDisplayOffsetToRawCursor(raw, 0))
        assertEquals(2, RomajiConverter.mapDisplayOffsetToRawCursor(raw, 1))
        assertEquals(4, RomajiConverter.mapDisplayOffsetToRawCursor(raw, 2))
        assertEquals(5, RomajiConverter.mapDisplayOffsetToRawCursor(raw, 3))

        assertEquals(4, RomajiConverter.stepRawCursorByKana(raw, 5, -1))
        assertEquals(2, RomajiConverter.stepRawCursorByKana(raw, 4, -1))
        assertEquals(0, RomajiConverter.stepRawCursorByKana(raw, 2, -1))
        assertEquals(2, RomajiConverter.stepRawCursorByKana(raw, 0, +1))
        assertEquals(4, RomajiConverter.stepRawCursorByKana(raw, 2, +1))
        assertEquals(5, RomajiConverter.stepRawCursorByKana(raw, 4, +1))
    }

    @Test
    fun rawLengthForKanaPrefixCountsOnlyCompletedKana() {
        val raw = "watashiha" // わたしは: わ(2) た(4) し(7) は(9)
        val consumed = RomajiConverter.rawLengthForKanaPrefix(raw, 3)
        assertEquals(7, consumed)
        assertEquals("ha", raw.substring(consumed))

        assertEquals(2, RomajiConverter.rawLengthForKanaPrefix(raw, 1))
        assertEquals(4, RomajiConverter.rawLengthForKanaPrefix(raw, 2))
        assertEquals(9, RomajiConverter.rawLengthForKanaPrefix(raw, 4))
        assertEquals(3, RomajiConverter.rawLengthForKanaPrefix("gakkou", 2))
        assertEquals(3, RomajiConverter.rawLengthForKanaPrefix("kyaku", 2))
        assertEquals(5, RomajiConverter.rawLengthForKanaPrefix("nihon", 3))
    }

    @Test
    fun smartInputHelperDelegatesToRomajiConverterWhenJapanese() {
        val raw = "watashi"
        val display = RomajiConverter.convert(raw).display // "わたし"

        assertEquals(
            1,
            SmartInputHelper.mapRawCursorToDisplayIndex(
                display = display,
                rawCursor = 2,
                rawInput = raw,
                isJapanese = true
            )
        )
        assertEquals(
            2,
            SmartInputHelper.mapRawCursorToDisplayIndex(
                display = display,
                rawCursor = 4,
                rawInput = raw,
                isJapanese = true
            )
        )
        // Annotated string "わ|たし" (caretDisplayOffset=1): tap after た (annotated offset 3 -> display offset 2 -> raw 4)
        assertEquals(
            4,
            SmartInputHelper.mapTappedDisplayOffsetToRawCursor(
                rawDisplay = display,
                caretDisplayOffset = 1,
                tappedAnnotatedOffset = 3,
                rawLength = raw.length,
                rawInput = raw,
                isJapanese = true
            )
        )
        // Tap right after わ (annotated offset 1 -> display offset 1 -> raw 2)
        assertEquals(
            2,
            SmartInputHelper.mapTappedDisplayOffsetToRawCursor(
                rawDisplay = display,
                caretDisplayOffset = 3,
                tappedAnnotatedOffset = 1,
                rawLength = raw.length,
                rawInput = raw,
                isJapanese = true
            )
        )
    }
}
