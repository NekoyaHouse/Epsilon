package com.github.epsilon.gui.dropdown

import com.github.epsilon.gui.lib.compose.Bounds
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Dropdown 面板的网格与智能对齐吸附计算。
 *
 * 优先级：其他可见面板对齐 / 标准间距 > 屏幕边缘与中心参考线 > 背景网格。
 */
internal object DropdownGridSnap {

    const val GRID_MAJOR_INTERVAL = 5
    private const val TIE_EPSILON = 0.05f
    private const val BOUNDS_EPSILON = 0.01f

    enum class SnapKind {
        GRID,
        SCREEN,
        PANEL_ALIGN,
        PANEL_GAP,
    }

    data class AxisGuide(
        val position: Float,
        val kind: SnapKind,
        val spanStart: Float,
        val spanEnd: Float,
        val gapStart: Float = Float.NaN,
        val gapEnd: Float = Float.NaN,
        val gapCrossCenter: Float = Float.NaN,
    ) {
        val hasGapIndicator: Boolean
            get() = kind == SnapKind.PANEL_GAP && !gapStart.isNaN() && !gapEnd.isNaN() && !gapCrossCenter.isNaN()
    }

    data class SnapResult(
        val x: Float,
        val y: Float,
        val verticalGuide: AxisGuide?,
        val horizontalGuide: AxisGuide?,
    ) {
        fun hasAny(): Boolean = verticalGuide != null || horizontalGuide != null

        companion object {
            private val NONE = SnapResult(Float.NaN, Float.NaN, null, null)

            fun none(): SnapResult = NONE
        }
    }

    private data class AxisMatch(
        val coordinate: Float,
        val guidePosition: Float,
        val kind: SnapKind,
        val delta: Float,
        val priority: Int,
        val refRect: Bounds? = null,
        val gapStart: Float = Float.NaN,
        val gapEnd: Float = Float.NaN,
    )

    fun compute(
        draggingRect: Bounds,
        otherRects: List<Bounds>,
        viewport: Bounds,
        gridSize: Float,
        snapDistance: Float,
    ): SnapResult {
        val w = draggingRect.width
        val h = draggingRect.height
        val screenW = viewport.width
        val screenH = viewport.height
        val minX = viewport.x
        val maxX = maxOf(minX, viewport.right() - w)
        val minY = viewport.y
        val maxY = maxOf(minY, viewport.bottom() - h)
        val targetX = draggingRect.x.coerceIn(minX, maxX)
        val targetY = draggingRect.y.coerceIn(minY, maxY)
        val threshold = maxOf(0.0f, snapDistance)
        val step = maxOf(1.0f, gridSize)
        val gap = DropdownTheme.PANEL_GAP

        val xMatch = findBestX(targetX, w, otherRects, viewport, minX, maxX, threshold, gap)
        val snappedX: Float
        var rawVerticalMatch: AxisMatch? = null
        var verticalGuide: AxisGuide? = null

        if (xMatch != null) {
            snappedX = xMatch.coordinate.coerceIn(minX, maxX)
            rawVerticalMatch = xMatch
        } else {
            val gridX = (targetX / step).roundToInt() * step
            if (gridX in (minX - BOUNDS_EPSILON)..(maxX + BOUNDS_EPSILON) && abs(targetX - gridX) <= threshold) {
                snappedX = gridX.coerceIn(minX, maxX)
                verticalGuide = AxisGuide(snappedX, SnapKind.GRID, 0.0f, screenH)
            } else {
                snappedX = targetX
            }
        }

        val yMatch = findBestY(targetY, h, otherRects, viewport, minY, maxY, threshold, gap)
        val snappedY: Float
        val horizontalGuide: AxisGuide?

        if (yMatch != null) {
            snappedY = yMatch.coordinate.coerceIn(minY, maxY)
            horizontalGuide = buildHorizontalGuide(yMatch, snappedX, w, screenW)
        } else {
            val gridY = (targetY / step).roundToInt() * step
            if (gridY in (minY - BOUNDS_EPSILON)..(maxY + BOUNDS_EPSILON) && abs(targetY - gridY) <= threshold) {
                snappedY = gridY.coerceIn(minY, maxY)
                horizontalGuide = AxisGuide(snappedY, SnapKind.GRID, 0.0f, screenW)
            } else {
                snappedY = targetY
                horizontalGuide = null
            }
        }

        if (rawVerticalMatch != null) {
            verticalGuide = buildVerticalGuide(rawVerticalMatch, snappedY, h, screenH)
        }

        return SnapResult(snappedX, snappedY, verticalGuide, horizontalGuide)
    }

    private fun findBestX(
        targetX: Float,
        w: Float,
        others: List<Bounds>,
        viewport: Bounds,
        minX: Float,
        maxX: Float,
        threshold: Float,
        gap: Float,
    ): AxisMatch? {
        var best: AxisMatch? = null

        fun consider(
            candidateX: Float,
            guideX: Float,
            kind: SnapKind,
            priority: Int,
            refRect: Bounds? = null,
            gapStart: Float = Float.NaN,
            gapEnd: Float = Float.NaN,
        ) {
            if (candidateX < minX - BOUNDS_EPSILON || candidateX > maxX + BOUNDS_EPSILON) return
            val delta = abs(targetX - candidateX)
            if (delta > threshold) return
            if (best == null || delta < best!!.delta - TIE_EPSILON ||
                (abs(delta - best!!.delta) <= TIE_EPSILON && priority < best!!.priority)
            ) {
                best = AxisMatch(candidateX, guideX, kind, delta, priority, refRect, gapStart, gapEnd)
            }
        }

        for (other in others) {
            val ox = other.x
            val ow = other.width
            val oRight = other.right()
            // 边与中心对齐
            consider(ox, ox, SnapKind.PANEL_ALIGN, 0, other)
            consider(oRight - w, oRight, SnapKind.PANEL_ALIGN, 0, other)
            consider(ox + (ow - w) * 0.5f, ox + ow * 0.5f, SnapKind.PANEL_ALIGN, 0, other)
            // 紧贴相邻边
            consider(oRight, oRight, SnapKind.PANEL_ALIGN, 1, other)
            consider(ox - w, ox, SnapKind.PANEL_ALIGN, 1, other)
            // 保持标准面板间距
            consider(oRight + gap, oRight + gap, SnapKind.PANEL_GAP, 2, other, oRight, oRight + gap)
            consider(ox - gap - w, ox - gap, SnapKind.PANEL_GAP, 2, other, ox - gap, ox)
        }

        val screenW = viewport.width
        val marginX = DropdownTheme.PANEL_MARGIN_X
        consider(viewport.x, viewport.x, SnapKind.SCREEN, 1)
        consider(viewport.x + marginX, viewport.x + marginX, SnapKind.SCREEN, 1)
        consider(viewport.x + (screenW - w) * 0.5f, viewport.x + screenW * 0.5f, SnapKind.SCREEN, 1)
        consider(viewport.right() - marginX - w, viewport.right() - marginX, SnapKind.SCREEN, 1)
        consider(viewport.right() - w, viewport.right(), SnapKind.SCREEN, 1)

        return best
    }

    private fun findBestY(
        targetY: Float,
        h: Float,
        others: List<Bounds>,
        viewport: Bounds,
        minY: Float,
        maxY: Float,
        threshold: Float,
        gap: Float,
    ): AxisMatch? {
        var best: AxisMatch? = null

        fun consider(
            candidateY: Float,
            guideY: Float,
            kind: SnapKind,
            priority: Int,
            refRect: Bounds? = null,
            gapStart: Float = Float.NaN,
            gapEnd: Float = Float.NaN,
        ) {
            if (candidateY < minY - BOUNDS_EPSILON || candidateY > maxY + BOUNDS_EPSILON) return
            val delta = abs(targetY - candidateY)
            if (delta > threshold) return
            if (best == null || delta < best!!.delta - TIE_EPSILON ||
                (abs(delta - best!!.delta) <= TIE_EPSILON && priority < best!!.priority)
            ) {
                best = AxisMatch(candidateY, guideY, kind, delta, priority, refRect, gapStart, gapEnd)
            }
        }

        for (other in others) {
            val oy = other.y
            val oh = other.height
            val oBottom = other.bottom()
            // 边与中心对齐
            consider(oy, oy, SnapKind.PANEL_ALIGN, 0, other)
            consider(oBottom - h, oBottom, SnapKind.PANEL_ALIGN, 0, other)
            consider(oy + (oh - h) * 0.5f, oy + oh * 0.5f, SnapKind.PANEL_ALIGN, 0, other)
            // 紧贴相邻边
            consider(oBottom, oBottom, SnapKind.PANEL_ALIGN, 1, other)
            consider(oy - h, oy, SnapKind.PANEL_ALIGN, 1, other)
            // 保持标准面板间距
            consider(oBottom + gap, oBottom + gap, SnapKind.PANEL_GAP, 2, other, oBottom, oBottom + gap)
            consider(oy - gap - h, oy - gap, SnapKind.PANEL_GAP, 2, other, oy - gap, oy)
        }

        val screenH = viewport.height
        val marginY = DropdownTheme.PANEL_MARGIN_Y
        consider(viewport.y, viewport.y, SnapKind.SCREEN, 1)
        consider(viewport.y + marginY, viewport.y + marginY, SnapKind.SCREEN, 1)
        consider(viewport.y + (screenH - h) * 0.5f, viewport.y + screenH * 0.5f, SnapKind.SCREEN, 1)
        consider(viewport.bottom() - marginY - h, viewport.bottom() - marginY, SnapKind.SCREEN, 1)
        consider(viewport.bottom() - h, viewport.bottom(), SnapKind.SCREEN, 1)

        return best
    }

    private fun buildVerticalGuide(match: AxisMatch, panelY: Float, panelH: Float, screenH: Float): AxisGuide {
        val ref = match.refRect ?: return AxisGuide(match.guidePosition, match.kind, 0.0f, screenH)
        val spanStart = minOf(panelY, ref.y)
        val spanEnd = maxOf(panelY + panelH, ref.bottom())
        val overlapTop = maxOf(panelY, ref.y)
        val overlapBottom = minOf(panelY + panelH, ref.bottom())
        val crossCenter = if (overlapBottom > overlapTop) {
            (overlapTop + overlapBottom) * 0.5f
        } else {
            panelY + DropdownTheme.PANEL_HEADER_HEIGHT * 0.5f
        }
        return AxisGuide(
            position = match.guidePosition,
            kind = match.kind,
            spanStart = spanStart,
            spanEnd = spanEnd,
            gapStart = match.gapStart,
            gapEnd = match.gapEnd,
            gapCrossCenter = crossCenter,
        )
    }

    private fun buildHorizontalGuide(match: AxisMatch, panelX: Float, panelW: Float, screenW: Float): AxisGuide {
        val ref = match.refRect ?: return AxisGuide(match.guidePosition, match.kind, 0.0f, screenW)
        val spanStart = minOf(panelX, ref.x)
        val spanEnd = maxOf(panelX + panelW, ref.right())
        val overlapLeft = maxOf(panelX, ref.x)
        val overlapRight = minOf(panelX + panelW, ref.right())
        val crossCenter = if (overlapRight > overlapLeft) {
            (overlapLeft + overlapRight) * 0.5f
        } else {
            panelX + panelW * 0.5f
        }
        return AxisGuide(
            position = match.guidePosition,
            kind = match.kind,
            spanStart = spanStart,
            spanEnd = spanEnd,
            gapStart = match.gapStart,
            gapEnd = match.gapEnd,
            gapCrossCenter = crossCenter,
        )
    }

}
