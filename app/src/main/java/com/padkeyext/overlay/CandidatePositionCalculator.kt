package com.padkeyext.overlay

import com.padkeyext.data.prefs.CandidatePositionMode

data class CursorRectF(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

data class PointPx(
    val x: Int,
    val y: Int
)

data class IdleWindowPlacement(
    val x: Int,
    val y: Int,
    val alignRight: Boolean
)

/**
 * Computes screen coordinates for the floating IME candidate bar and idle pill:
 * - Cursor-following mode places the bar right below the caret, automatically flipping above
 *   when near bottom input boxes (e.g. chat apps) so the text field is never covered.
 * - Rejects invalid/missing CursorAnchorInfo coordinates and safely falls back to elevated bottom-center.
 */
object CandidatePositionCalculator {

    fun isValidCursorRect(rect: CursorRectF?, screenW: Int, screenH: Int): Boolean {
        if (rect == null || screenW <= 0 || screenH <= 0) return false
        if (!rect.left.isFinite() || !rect.top.isFinite() ||
            !rect.right.isFinite() || !rect.bottom.isFinite()
        ) {
            return false
        }
        if (rect.bottom < rect.top - 2f) return false
        if (rect.left < -10f || rect.left > screenW + 10f) return false
        if (rect.top < -10f || rect.bottom > screenH + 40f) return false
        if (rect.left < 2f && rect.top < 2f && rect.bottom < 2f) return false
        return true
    }

    fun computeComposingPosition(
        mode: CandidatePositionMode,
        cursor: CursorRectF?,
        barW: Int,
        barH: Int,
        screenW: Int,
        screenH: Int,
        density: Float,
        tempOffsetX: Int = 0,
        tempOffsetY: Int = 0,
        minReservedWidthPx: Int = 0
    ): PointPx {
        val marginX = (8 * density).toInt()
        val topSafe = (34 * density).toInt()
        val bottomSafe = (14 * density).toInt()
        val bottomFlipSafe = (48 * density).toInt()
        val belowGap = (10 * density).toInt()
        val aboveGap = (18 * density).toInt()
        val fallbackBottomClearance = (76 * density).toInt()
        val cursorLeadShift = (24 * density).toInt()

        val reserveW = maxOf(barW, minReservedWidthPx)
        val maxX = maxOf(marginX, screenW - reserveW - marginX)
        val maxY = maxOf(topSafe, screenH - barH - bottomSafe)

        if (mode == CandidatePositionMode.FIXED_BOTTOM) {
            val x = ((screenW - barW) / 2).coerceIn(marginX, maxX)
            val y = (screenH - barH - bottomSafe).coerceIn(topSafe, maxY)
            return PointPx(x, y)
        }

        if (isValidCursorRect(cursor, screenW, screenH)) {
            val c = cursor!!
            val rawX = (c.left - cursorLeadShift).toInt() + tempOffsetX
            val spaceBelow = screenH - bottomFlipSafe - c.bottom
            val spaceAbove = c.top - topSafe
            val baseY = when {
                spaceBelow >= barH + belowGap -> (c.bottom + belowGap).toInt()
                spaceAbove >= barH + aboveGap -> (c.top - barH - aboveGap).toInt()
                else -> screenH - barH - bottomFlipSafe
            }
            val rawY = baseY + tempOffsetY
            return PointPx(rawX.coerceIn(marginX, maxX), rawY.coerceIn(topSafe, maxY))
        }

        val fallbackX = ((screenW - barW) / 2 + tempOffsetX).coerceIn(marginX, maxX)
        val fallbackY = (screenH - barH - fallbackBottomClearance + tempOffsetY).coerceIn(topSafe, maxY)
        return PointPx(fallbackX, fallbackY)
    }

    fun computeIdlePlacement(
        compact: Boolean,
        dockedRight: Boolean,
        savedEdgeX: Int,
        savedY: Int,
        barW: Int,
        barH: Int,
        screenW: Int,
        screenH: Int,
        density: Float
    ): IdleWindowPlacement {
        val marginX = (8 * density).toInt()
        val topSafe = (34 * density).toInt()
        val bottomSafe = (14 * density).toInt()

        val maxX = maxOf(marginX, screenW - barW - marginX)
        val maxY = maxOf(topSafe, screenH - barH - bottomSafe)

        if (!compact) {
            val x = ((screenW - barW) / 2).coerceIn(marginX, maxX)
            val y = (screenH - barH - bottomSafe).coerceIn(topSafe, maxY)
            return IdleWindowPlacement(x = x, y = y, alignRight = false)
        }

        val defaultEdge = (14 * density).toInt()
        val defaultY = screenH - barH - (18 * density).toInt()
        val edgeX = (if (savedEdgeX != Int.MIN_VALUE) savedEdgeX else defaultEdge).coerceIn(marginX, maxX)
        val y = (if (savedY != Int.MIN_VALUE) savedY else defaultY).coerceIn(topSafe, maxY)
        return IdleWindowPlacement(x = edgeX, y = y, alignRight = dockedRight)
    }

    fun computeIdlePosition(
        compact: Boolean,
        savedX: Int,
        savedY: Int,
        barW: Int,
        barH: Int,
        screenW: Int,
        screenH: Int,
        density: Float
    ): PointPx {
        val marginX = (8 * density).toInt()
        val topSafe = (34 * density).toInt()
        val bottomSafe = (14 * density).toInt()

        val maxX = maxOf(marginX, screenW - barW - marginX)
        val maxY = maxOf(topSafe, screenH - barH - bottomSafe)

        if (!compact) {
            val x = ((screenW - barW) / 2).coerceIn(marginX, maxX)
            val y = (screenH - barH - bottomSafe).coerceIn(topSafe, maxY)
            return PointPx(x, y)
        }

        val defaultX = screenW - barW - (14 * density).toInt()
        val defaultY = screenH - barH - (18 * density).toInt()
        val targetX = if (savedX != Int.MIN_VALUE) savedX else defaultX
        val targetY = if (savedY != Int.MIN_VALUE) savedY else defaultY
        return PointPx(targetX.coerceIn(marginX, maxX), targetY.coerceIn(topSafe, maxY))
    }

    fun computeEdgeDockedPillPosition(
        dockedRight: Boolean,
        savedY: Int,
        pillW: Int,
        pillH: Int,
        screenW: Int,
        screenH: Int,
        density: Float
    ): PointPx {
        val edgeMargin = (8 * density).toInt()
        val topSafe = (34 * density).toInt()
        val bottomSafe = (14 * density).toInt()
        val maxY = maxOf(topSafe, screenH - pillH - bottomSafe)

        val x = if (dockedRight) {
            (screenW - pillW - edgeMargin).coerceAtLeast(edgeMargin)
        } else {
            edgeMargin
        }
        val defaultY = screenH - pillH - (28 * density).toInt()
        val y = (if (savedY != Int.MIN_VALUE) savedY else defaultY).coerceIn(topSafe, maxY)
        return PointPx(x, y)
    }

    fun computeDrawerPosition(
        dockedRight: Boolean,
        pillY: Int,
        pillW: Int,
        pillH: Int,
        drawerW: Int,
        drawerH: Int,
        screenW: Int,
        screenH: Int,
        density: Float
    ): PointPx {
        val edgeMargin = (8 * density).toInt()
        val gap = (4 * density).toInt()
        val topSafe = (34 * density).toInt()
        val bottomSafe = (14 * density).toInt()
        val maxX = maxOf(edgeMargin, screenW - drawerW - edgeMargin)
        val maxY = maxOf(topSafe, screenH - drawerH - bottomSafe)

        val x = if (dockedRight) {
            (screenW - pillW - edgeMargin - gap - drawerW).coerceAtLeast(edgeMargin)
        } else {
            (edgeMargin + pillW + gap).coerceAtMost(maxX)
        }
        val y = (pillY + (pillH - drawerH) / 2).coerceIn(topSafe, maxY)
        return PointPx(x, y)
    }
}
