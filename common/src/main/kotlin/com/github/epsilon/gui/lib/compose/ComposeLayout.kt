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

    /**
     * Lumin 已按 Render Scale 换算视口。面板、行和文字使用原始逻辑尺寸。
     * 空间不足时先收紧列间距再换行，手动拖动的位置只受视口边界限制。
     */
    fun windows(
        parent: Bounds,
        heights: List<Float>,
        positions: List<Offset?>,
        viewport: Bounds = parent,
    ): List<Bounds> {
        if (heights.isEmpty()) return emptyList()
        val widths = heights.indices.map {
            minOf(parent.width, if (it == 0) DropdownTheme.MAIN_PANEL_WIDTH else DropdownTheme.PANEL_WIDTH)
        }
        val spare = parent.width - widths.sum()
        val gap = if (widths.size > 1 && spare >= 4f * (widths.size - 1)) {
            minOf(DropdownTheme.PANEL_GAP, floor(spare * density / (widths.size - 1)) / density)
        } else DropdownTheme.PANEL_GAP
        val lines = mutableListOf<MutableList<Int>>()
        var occupied = 0f
        for (index in widths.indices) {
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
        val cells = lines.flatMapIndexed { line, indices ->
            val tracks = row(rows[line], indices.map { widths[it].coerceAtMost(parent.width) }, gap)
            tracks.mapIndexed { column, track ->
                val size = box(track, track.width, heights[indices[column]], Alignment.TopStart)
                size.copy(height = minOf(size.height, (parent.bottom() - size.y).coerceAtLeast(0f)))
            }
        }
        val placed = cells.mapIndexed { i, cell ->
            positions[i]?.let {
                cell.copy(height = minOf(heights[i], viewport.height)).at(it, viewport)
            } ?: cell
        }.toMutableList()
        // 缩放后已保存的浮动面板可能盖住整列标题。只给被遮住的自动列寻找空位。
        val pinned = positions.indices.filter { positions[it] != null }
        if (pinned.isEmpty()) return placed
        for (i in cells.indices) {
            if (positions[i] != null) continue
            val cell = cells[i]
            val center =
                Offset(cell.x + cell.width / 2, cell.y + minOf(cell.height, DropdownTheme.PANEL_HEADER_HEIGHT) / 2)
            if (pinned.none { center in placed[it] }) continue
            val free = pinned.asSequence().map { index ->
                val slot = cells[index]
                cell.at(Offset(slot.x, slot.y), parent)
            }.firstOrNull { candidate ->
                placed.indices.none { j ->
                    val overlap = candidate.intersect(placed[j])
                    i != j && overlap.width > 0f && overlap.height > 0f
                }
            }
            if (free != null) placed[i] = free
        }
        return placed
    }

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
