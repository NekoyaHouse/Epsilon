package com.github.epsilon.gui.dropdown

import com.github.epsilon.gui.dropdown.component.DropdownPanel
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Dropdown 面板的网格与智能对齐吸附计算。
 *
 * 优先级：其他可见面板对齐 / 标准间距 > 屏幕边缘与中心参考线 > 背景网格。
 */
object DropdownGridSnap {

    const val GRID_MAJOR_INTERVAL = 5
    private const val TIE_EPSILON = 0.05f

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
        val refPanel: DropdownPanel? = null,
        val gapStart: Float = Float.NaN,
        val gapEnd: Float = Float.NaN,
    )

    fun compute(
        panel: DropdownPanel,
        targetX: Float,
        targetY: Float,
        panels: List<DropdownPanel>,
        screenW: Float,
        screenH: Float,
        gridSize: Float,
        snapDistance: Float,
    ): SnapResult {
        val w = panel.width
        val h = panel.panelHeight
        val threshold = maxOf(0.0f, snapDistance)
        val step = maxOf(1.0f, gridSize)
        val gap = DropdownTheme.PANEL_GAP

        val others = panels.filter { it !== panel && it.isVisible }

        val xMatch = findBestX(targetX, w, others, screenW, threshold, gap)
        val snappedX: Float
        var rawVerticalMatch: AxisMatch? = null
        var verticalGuide: AxisGuide? = null

        if (xMatch != null) {
            snappedX = xMatch.coordinate
            rawVerticalMatch = xMatch
        } else {
            val gridX = (targetX / step).roundToInt() * step
            if (abs(targetX - gridX) <= threshold) {
                snappedX = gridX
                verticalGuide = AxisGuide(gridX, SnapKind.GRID, 0.0f, screenH)
            } else {
                snappedX = targetX
            }
        }

        val yMatch = findBestY(targetY, h, others, screenH, threshold, gap)
        val snappedY: Float
        val horizontalGuide: AxisGuide?

        if (yMatch != null) {
            snappedY = yMatch.coordinate
            horizontalGuide = buildHorizontalGuide(yMatch, snappedX, w, screenW)
        } else {
            val gridY = (targetY / step).roundToInt() * step
            if (abs(targetY - gridY) <= threshold) {
                snappedY = gridY
                horizontalGuide = AxisGuide(gridY, SnapKind.GRID, 0.0f, screenW)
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
        others: List<DropdownPanel>,
        screenW: Float,
        threshold: Float,
        gap: Float,
    ): AxisMatch? {
        var best: AxisMatch? = null

        fun consider(
            candidateX: Float,
            guideX: Float,
            kind: SnapKind,
            priority: Int,
            refPanel: DropdownPanel? = null,
            gapStart: Float = Float.NaN,
            gapEnd: Float = Float.NaN,
        ) {
            val delta = abs(targetX - candidateX)
            if (delta > threshold) return
            if (best == null || delta < best!!.delta - TIE_EPSILON ||
                (abs(delta - best!!.delta) <= TIE_EPSILON && priority < best!!.priority)
            ) {
                best = AxisMatch(candidateX, guideX, kind, delta, priority, refPanel, gapStart, gapEnd)
            }
        }

        for (other in others) {
            val ox = other.x
            val ow = other.width
            val oRight = ox + ow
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

        val marginX = DropdownTheme.PANEL_MARGIN_X
        consider(0.0f, 0.0f, SnapKind.SCREEN, 1)
        consider(marginX, marginX, SnapKind.SCREEN, 1)
        consider((screenW - w) * 0.5f, screenW * 0.5f, SnapKind.SCREEN, 1)
        consider(screenW - marginX - w, screenW - marginX, SnapKind.SCREEN, 1)
        consider(screenW - w, screenW, SnapKind.SCREEN, 1)

        return best
    }

    private fun findBestY(
        targetY: Float,
        h: Float,
        others: List<DropdownPanel>,
        screenH: Float,
        threshold: Float,
        gap: Float,
    ): AxisMatch? {
        var best: AxisMatch? = null

        fun consider(
            candidateY: Float,
            guideY: Float,
            kind: SnapKind,
            priority: Int,
            refPanel: DropdownPanel? = null,
            gapStart: Float = Float.NaN,
            gapEnd: Float = Float.NaN,
        ) {
            val delta = abs(targetY - candidateY)
            if (delta > threshold) return
            if (best == null || delta < best!!.delta - TIE_EPSILON ||
                (abs(delta - best!!.delta) <= TIE_EPSILON && priority < best!!.priority)
            ) {
                best = AxisMatch(candidateY, guideY, kind, delta, priority, refPanel, gapStart, gapEnd)
            }
        }

        for (other in others) {
            val oy = other.y
            val oh = other.panelHeight
            val oBottom = oy + oh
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

        val marginY = DropdownTheme.PANEL_MARGIN_Y
        consider(0.0f, 0.0f, SnapKind.SCREEN, 1)
        consider(marginY, marginY, SnapKind.SCREEN, 1)
        consider((screenH - h) * 0.5f, screenH * 0.5f, SnapKind.SCREEN, 1)
        consider(screenH - marginY - h, screenH - marginY, SnapKind.SCREEN, 1)
        consider(screenH - h, screenH, SnapKind.SCREEN, 1)

        return best
    }

    private fun buildVerticalGuide(match: AxisMatch, panelY: Float, panelH: Float, screenH: Float): AxisGuide {
        val ref = match.refPanel ?: return AxisGuide(match.guidePosition, match.kind, 0.0f, screenH)
        val spanStart = minOf(panelY, ref.y)
        val spanEnd = maxOf(panelY + panelH, ref.y + ref.panelHeight)
        val overlapTop = maxOf(panelY, ref.y)
        val overlapBottom = minOf(panelY + panelH, ref.y + ref.panelHeight)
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
        val ref = match.refPanel ?: return AxisGuide(match.guidePosition, match.kind, 0.0f, screenW)
        val spanStart = minOf(panelX, ref.x)
        val spanEnd = maxOf(panelX + panelW, ref.x + ref.width)
        val overlapLeft = maxOf(panelX, ref.x)
        val overlapRight = minOf(panelX + panelW, ref.x + ref.width)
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
