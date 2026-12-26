package com.github.epsilon.gui.lib.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.unit.*
import com.github.epsilon.gui.dropdown.DropdownTheme
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Lumin 的逻辑单位对应 dp。按八分之一单位测量，保留字体、滚动和展开动画的亚像素位置。
 * 布局结果同时用于命中、模糊区域和绘制，不需要另建桌面窗口。
 */
internal object ComposeLayout : MeasureScope {
    override val density = 8f
    override val fontScale = 1f
    override val layoutDirection = LayoutDirection.Ltr

    private fun Float.px() = (this * density).roundToInt().coerceAtLeast(0)
    private fun Int.dpValue() = this / density
    fun quantize(length: Float) = length.px().dpValue()

    /**
     * Lumin 已按 Render Scale 换算视口。面板、行和文字使用原始逻辑尺寸。
     * 自动列逐行居中，列宽由面板身份决定。拖动过的面板独立定位，保留标题栏避让。
     */
    fun windows(
        parent: Bounds,
        heights: List<Float>,
        positions: List<Offset?>,
        mainIndex: Int,
        viewport: Bounds = parent,
    ): List<Bounds> {
        if (heights.isEmpty()) return emptyList()
        val widths = heights.indices.map {
            minOf(parent.width, if (it == mainIndex) DropdownTheme.MAIN_PANEL_WIDTH else DropdownTheme.PANEL_WIDTH)
        }
        val placed = heights.indices.map { i ->
            val cell = Bounds(parent.x, parent.y, widths[i], minOf(heights[i], viewport.height))
            positions[i]?.let { cell.at(it, viewport) } ?: cell
        }.toMutableList()
        val automatic = heights.indices.filter { positions[it] == null }
        if (automatic.isEmpty()) return placed
        val pinned = positions.indices.filter { positions[it] != null }
        val autoWidths = automatic.map { widths[it] }
        val spare = parent.width - autoWidths.sum()
        val gaps = automatic.size - 1
        var gap = if (gaps > 0 && spare >= 2f * gaps) {
            minOf(DropdownTheme.PANEL_GAP, floor(spare * density / gaps) / density)
        } else DropdownTheme.PANEL_GAP
        // 收紧间距后若会压到浮动面板，保留正常间距并换行。
        if (gap < DropdownTheme.PANEL_GAP && pinned.isNotEmpty()) {
            val tracks = row(parent, autoWidths, gap, Alignment.CenterHorizontally)
            if (automatic.indices.any { i ->
                    val cell = tracks[i].copy(height = minOf(parent.height, heights[automatic[i]]))
                    pinned.any { cell.overlaps(placed[it]) }
                }) gap = DropdownTheme.PANEL_GAP
        }
        val lines = mutableListOf<MutableList<Int>>()
        var occupied = 0f
        for (index in automatic) {
            if (lines.isEmpty() || occupied + widths[index] > parent.width) {
                lines.add(mutableListOf())
                occupied = 0f
            }
            lines.last().add(index)
            occupied += widths[index] + gap
        }
        val verticalGap = minOf(DropdownTheme.PANEL_GAP, parent.height / lines.size / 8f)
        val cellHeight = ((parent.height - verticalGap * (lines.size - 1)) / lines.size).coerceAtLeast(0f)
        val rows = column(parent, List(lines.size) { cellHeight }, verticalGap)
        lines.forEachIndexed { line, indices ->
            val tracks = row(rows[line], indices.map { widths[it] }, gap, Alignment.CenterHorizontally)
            indices.forEachIndexed { column, i ->
                val track = tracks[column]
                val size = box(track, track.width, heights[i], Alignment.TopStart)
                placed[i] = size.copy(height = minOf(size.height, (parent.bottom() - size.y).coerceAtLeast(0f)))
            }
        }
        // 浮动面板可能遮住自动列的标题，优先尝试相邻空位。
        if (pinned.isEmpty()) return placed
        for (i in automatic) {
            val cell = placed[i]
            val center =
                Offset(cell.x + cell.width / 2, cell.y + minOf(cell.height, DropdownTheme.PANEL_HEADER_HEIGHT) / 2)
            if (pinned.none { center in placed[it] }) continue
            val free = placed.asSequence().flatMap { slot ->
                sequenceOf(
                    Offset(slot.right() + gap, cell.y),
                    Offset(slot.x - gap - cell.width, cell.y),
                    Offset(slot.x, slot.bottom() + verticalGap)
                )
            }.map { cell.at(it, parent) }.firstOrNull { candidate ->
                placed.indices.none { j -> i != j && candidate.overlaps(placed[j]) }
            }
            if (free != null) placed[i] = free
        }
        return placed
    }

    private fun Bounds.overlaps(other: Bounds) = intersect(other).let { it.width > 0f && it.height > 0f }

    fun alignVertical(slot: Bounds, height: Float, align: Alignment.Vertical): Bounds {
        val h = height.px()
        return slot.copy(
            y = slot.y + align
                .align(h, slot.height.px())
                .dpValue(), height = h.dpValue()
        )
    }

    fun alignHorizontal(slot: Bounds, width: Float, align: Alignment.Horizontal): Bounds {
        val w = width.px()
        return slot.copy(
            x = slot.x + align
                .align(w, slot.width.px(), layoutDirection)
                .dpValue(), width = w.dpValue()
        )
    }

    fun box(parent: Bounds, width: Float, height: Float, alignment: Alignment): Bounds {
        val available = IntSize(parent.width.px(), parent.height.px())
        val constraints = Constraints.fitPrioritizingWidth(
            minWidth = 0,
            minHeight = 0,
            maxWidth = available.width,
            maxHeight = available.height
        )
        val size = constraints.constrain(IntSize(width.px(), height.px()))
        val offset = alignment.align(size, available, layoutDirection)
        return Bounds(
            parent.x + offset.x.dpValue(),
            parent.y + offset.y.dpValue(),
            size.width.dpValue(),
            size.height.dpValue()
        )
    }

    fun row(
        parent: Bounds,
        widths: List<Float>,
        gap: Float,
        alignment: Alignment.Horizontal = Alignment.Start
    ): List<Bounds> = row(parent, widths, Arrangement.spacedBy(gap.dp, alignment))

    fun row(parent: Bounds, widths: List<Float>, arrangement: Arrangement.Horizontal): List<Bounds> {
        val sizes = IntArray(widths.size) { widths[it].px() }
        val offsets = IntArray(sizes.size)
        with(arrangement) {
            arrange(parent.width.px(), sizes, layoutDirection, offsets)
        }
        return sizes.indices.map {
            Bounds(
                parent.x + offsets[it].dpValue(),
                parent.y,
                sizes[it].dpValue(),
                parent.height
            )
        }
    }

    fun column(
        parent: Bounds,
        heights: List<Float>,
        gap: Float = 0f,
        alignment: Alignment.Vertical = Alignment.Top
    ): List<Bounds> = column(parent, heights, Arrangement.spacedBy(gap.dp, alignment))

    fun column(parent: Bounds, heights: List<Float>, arrangement: Arrangement.Vertical): List<Bounds> {
        val gap = arrangement.spacing.value
        val sizes = IntArray(heights.size) { heights[it].px() }
        val offsets = IntArray(sizes.size)
        // 滚动内容可以超过视口，裁剪由列表节点负责。
        val total = maxOf(parent.height.px(), sizes.sum() + gap.px() * (sizes.size - 1))
        with(arrangement) { arrange(total, sizes, offsets) }
        return sizes.indices.map {
            Bounds(
                parent.x,
                parent.y + offsets[it].dpValue(),
                parent.width,
                sizes[it].dpValue()
            )
        }
    }
}

internal data class Bounds(val x: Float, val y: Float, val width: Float, val height: Float) {
    fun right() = x + width
    fun bottom() = y + height

    /** 与帧缓冲裁剪对齐四条边，纵轴从底部取整，避免半像素处的描边被截断。 */
    fun alignToPixels(scale: Double): Bounds {
        fun snap(value: Float) = ((value * scale).roundToInt() / scale).toFloat()
        val left = snap(x)
        val top = -snap(-y)
        return Bounds(left, top, snap(right()) - left, -snap(-bottom()) - top)
    }

    fun at(position: Offset, parent: Bounds) = copy(
        x = position.x.coerceIn(parent.x, maxOf(parent.x, parent.right() - width)),
        y = position.y.coerceIn(parent.y, maxOf(parent.y, parent.bottom() - height)),
    )

    operator fun contains(p: Offset) = p.x >= x && p.x < right() && p.y >= y && p.y < bottom()
    fun inset(p: Float) = Bounds(x + p, y + p, (width - p * 2).coerceAtLeast(0f), (height - p * 2).coerceAtLeast(0f))
    fun intersect(other: Bounds): Bounds {
        val left = maxOf(x, other.x)
        val top = maxOf(y, other.y)
        return Bounds(left, top, minOf(right(), other.right()) - left, minOf(bottom(), other.bottom()) - top)
    }
}
