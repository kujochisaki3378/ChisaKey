package com.padkeyext.overlay

import com.padkeyext.data.prefs.CandidatePositionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidatePositionCalculatorTest {

    private val screenW = 2560
    private val screenH = 1600
    private val density = 2.5f
    private val barW = 1000
    private val barH = 120

    @Test
    fun upperCursorPlacesBarBelow() {
        val cursor = CursorRectF(left = 400f, top = 300f, right = 402f, bottom = 350f)
        val pos = CandidatePositionCalculator.computeComposingPosition(
            mode = CandidatePositionMode.SMART_FOLLOW,
            cursor = cursor,
            barW = barW,
            barH = barH,
            screenW = screenW,
            screenH = screenH,
            density = density
        )
        assertTrue("Expected bar below cursor bottom (350), got y=${pos.y}", pos.y > cursor.bottom)
        assertTrue("Expected bar near cursor x, got x=${pos.x}", pos.x in 300..420)
    }

    @Test
    fun bottomCursorFlipsBarAboveInputBox() {
        val cursor = CursorRectF(left = 700f, top = 1470f, right = 702f, bottom = 1510f)
        val pos = CandidatePositionCalculator.computeComposingPosition(
            mode = CandidatePositionMode.SMART_FOLLOW,
            cursor = cursor,
            barW = barW,
            barH = barH,
            screenW = screenW,
            screenH = screenH,
            density = density
        )
        assertTrue("Expected bar bottom (${pos.y + barH}) above cursor top (${cursor.top})", pos.y + barH < cursor.top)
    }

    @Test
    fun nearRightEdgeClampsInsideScreen() {
        val cursor = CursorRectF(left = 2400f, top = 500f, right = 2402f, bottom = 540f)
        val pos = CandidatePositionCalculator.computeComposingPosition(
            mode = CandidatePositionMode.SMART_FOLLOW,
            cursor = cursor,
            barW = barW,
            barH = barH,
            screenW = screenW,
            screenH = screenH,
            density = density
        )
        val marginX = (8 * density).toInt()
        assertTrue("Expected x + barW <= screenW - marginX, got ${pos.x + barW}", pos.x + barW <= screenW - marginX)
    }

    @Test
    fun invalidCursorsRejectedAndFallbackElevated() {
        assertFalse(CandidatePositionCalculator.isValidCursorRect(CursorRectF(0f, 0f, 0f, 0f), screenW, screenH))
        assertFalse(CandidatePositionCalculator.isValidCursorRect(CursorRectF(Float.NaN, 100f, 10f, 120f), screenW, screenH))
        assertFalse(CandidatePositionCalculator.isValidCursorRect(CursorRectF(2700f, 100f, 2702f, 120f), screenW, screenH))

        val pos = CandidatePositionCalculator.computeComposingPosition(
            mode = CandidatePositionMode.SMART_FOLLOW,
            cursor = CursorRectF(0f, 0f, 0f, 0f),
            barW = barW,
            barH = barH,
            screenW = screenW,
            screenH = screenH,
            density = density
        )
        val maxThreshold = screenH - barH - (60 * density).toInt()
        assertTrue("Expected fallback y <= $maxThreshold, got ${pos.y}", pos.y <= maxThreshold)
        assertEquals((screenW - barW) / 2, pos.x)
    }

    @Test
    fun fixedBottomModeIgnoresCursor() {
        val cursor = CursorRectF(left = 400f, top = 300f, right = 402f, bottom = 350f)
        val pos = CandidatePositionCalculator.computeComposingPosition(
            mode = CandidatePositionMode.FIXED_BOTTOM,
            cursor = cursor,
            barW = barW,
            barH = barH,
            screenW = screenW,
            screenH = screenH,
            density = density
        )
        assertEquals((screenW - barW) / 2, pos.x)
        assertEquals(screenH - barH - (14 * density).toInt(), pos.y)
    }

    @Test
    fun idlePlacementPreservesEdgeAcrossExpandAndCollapse() {
        val rightCollapsed = CandidatePositionCalculator.computeIdlePlacement(
            compact = true,
            dockedRight = true,
            savedEdgeX = 40,
            savedY = 1400,
            barW = 150,
            barH = 85,
            screenW = screenW,
            screenH = screenH,
            density = density
        )
        val rightExpanded = CandidatePositionCalculator.computeIdlePlacement(
            compact = true,
            dockedRight = true,
            savedEdgeX = 40,
            savedY = 1400,
            barW = 900,
            barH = 85,
            screenW = screenW,
            screenH = screenH,
            density = density
        )
        assertTrue(rightCollapsed.alignRight)
        assertTrue(rightExpanded.alignRight)
        assertEquals(rightCollapsed.x, rightExpanded.x)
        assertEquals(rightCollapsed.y, rightExpanded.y)

        val leftCollapsed = CandidatePositionCalculator.computeIdlePlacement(
            compact = true,
            dockedRight = false,
            savedEdgeX = 40,
            savedY = 1400,
            barW = 150,
            barH = 85,
            screenW = screenW,
            screenH = screenH,
            density = density
        )
        val leftExpanded = CandidatePositionCalculator.computeIdlePlacement(
            compact = true,
            dockedRight = false,
            savedEdgeX = 40,
            savedY = 1400,
            barW = 900,
            barH = 85,
            screenW = screenW,
            screenH = screenH,
            density = density
        )
        assertFalse(leftCollapsed.alignRight)
        assertFalse(leftExpanded.alignRight)
        assertEquals(leftCollapsed.x, leftExpanded.x)
        assertEquals(leftCollapsed.y, leftExpanded.y)
    }

    @Test
    fun composingMinReservedWidthShiftsLeftNearRightEdge() {
        val cursor = CursorRectF(left = 1800f, top = 500f, right = 1802f, bottom = 540f)
        val pos = CandidatePositionCalculator.computeComposingPosition(
            mode = CandidatePositionMode.SMART_FOLLOW,
            cursor = cursor,
            barW = 400,
            barH = 120,
            screenW = screenW,
            screenH = screenH,
            density = density,
            minReservedWidthPx = 1400
        )
        val marginX = (8 * density).toInt()
        assertTrue("Expected screenW - pos.x >= 1400 + marginX, got ${screenW - pos.x}", screenW - pos.x >= 1400 + marginX)
    }

    @Test
    fun drawerPositionStaysFlushBesideEdgePill() {
        val pillW = 240
        val pillH = 150
        val drawerW = 730
        val drawerH = 150
        val edgeMargin = (8 * density).toInt()

        val rightPill = CandidatePositionCalculator.computeEdgeDockedPillPosition(
            dockedRight = true,
            savedY = 1200,
            pillW = pillW,
            pillH = pillH,
            screenW = screenW,
            screenH = screenH,
            density = density
        )
        val rightDrawer = CandidatePositionCalculator.computeDrawerPosition(
            dockedRight = true,
            pillY = rightPill.y,
            pillW = pillW,
            pillH = pillH,
            drawerW = drawerW,
            drawerH = drawerH,
            screenW = screenW,
            screenH = screenH,
            density = density
        )
        assertTrue("Right drawer should sit to left of pill without overlap", rightDrawer.x + drawerW < rightPill.x)
        assertTrue("Right drawer stays inside left margin", rightDrawer.x >= edgeMargin)

        val leftPill = CandidatePositionCalculator.computeEdgeDockedPillPosition(
            dockedRight = false,
            savedY = 1200,
            pillW = pillW,
            pillH = pillH,
            screenW = screenW,
            screenH = screenH,
            density = density
        )
        val leftDrawer = CandidatePositionCalculator.computeDrawerPosition(
            dockedRight = false,
            pillY = leftPill.y,
            pillW = pillW,
            pillH = pillH,
            drawerW = drawerW,
            drawerH = drawerH,
            screenW = screenW,
            screenH = screenH,
            density = density
        )
        assertTrue("Left drawer should sit to right of pill without overlap", leftDrawer.x > leftPill.x + pillW)
        assertTrue("Left drawer stays inside right margin", leftDrawer.x + drawerW <= screenW - edgeMargin)
    }
}
