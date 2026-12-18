package com.github.epsilon.gui.lib.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.unit.*
import androidx.compose.ui.geometry.Offset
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

    /** 以 1280 宽的逻辑视口为基准，小窗口缩至可读下限后换行。 */
    fun dropdownScale(bounds: Bounds) = (bounds.width / 1280f).coerceIn(0.75f, 1f)

    /** 根据内容和可用空间排列，再尝试应用保存的拖动位置。碰撞时回到默认列序。 */
    fun windows(
        parent: Bounds, heights: List<Float>, positions: List<Offset?>,
        scale: Float = 1f, mainIndex: Int = 0,
    ): List<Bounds> {
        if (heights.isEmpty()) return emptyList()
        // 小窗口优先让同一行容纳更多面板，避免多次换行吃掉滚动视口。
        val desired = if (mainIndex in heights.indices) 160f else 130f
        val minimum = 96f * scale
        val columns = ((parent.width + 5f) / (minimum + 5f)).toInt().coerceIn(1, heights.size)
        val naturalWidth = (desired + (columns - 1) * 144f) * scale
        val fit = ((parent.width - 0.25f) / naturalWidth).coerceIn(0.65f, 1f)
        val gap = minOf(14f * scale * fit, parent.height / heights.size / 4f)
        val widths = heights.indices.map { (if (it == mainIndex) 160f else 130f) * scale * fit }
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
        val cellHeight = ((parent.height - gap * (lines.size - 1)) / lines.size).coerceAtLeast(0f)
        val rows = column(parent, List(lines.size) { cellHeight }, gap)
        val cells = lines.flatMapIndexed { line, indices ->
            val tracks = row(rows[line], indices.map { widths[it].coerceAtMost(parent.width) }, gap)
            tracks.mapIndexed { column, track ->
                val size = box(track, track.width, heights[indices[column]], Alignment.TopStart)
                size.copy(height = minOf(size.height, (parent.bottom() - size.y).coerceAtLeast(0f)))
            }
        }
        if (positions.all { it == null }) return cells
        val preferred = cells.mapIndexed { i, cell -> positions[i]?.let { cell.at(it, parent) } ?: cell }
        for ((i, a) in preferred.withIndex()) {
            for (j in 0 until i) {
                val b = preferred[j]
                if (a.right() > b.x && b.right() > a.x && a.bottom() > b.y && b.bottom() > a.y) return cells
            }
        }
        return preferred
    }

    fun box(parent: Bounds, width: Float, height: Float, alignment: Alignment): Bounds {
        val available = IntSize(parent.width.px(), parent.height.px())
        val constraints = Constraints.fitPrioritizingWidth(minWidth = 0, minHeight = 0, maxWidth = available.width, maxHeight = available.height)
        val size = constraints.constrain(IntSize(width.px(), height.px()))
        val offset = alignment.align(size, available, layoutDirection)
        return Bounds(parent.x + offset.x.dpValue(), parent.y + offset.y.dpValue(), size.width.dpValue(), size.height.dpValue())
    }

    fun row(parent: Bounds, widths: List<Float>, gap: Float, alignment: Alignment.Horizontal = Alignment.Start): List<Bounds> {
        val sizes = IntArray(widths.size) { widths[it].px() }
        val offsets = IntArray(sizes.size)
        with(Arrangement.spacedBy(gap.dp, alignment)) {
            arrange(parent.width.px(), sizes, layoutDirection, offsets)
        }
        return sizes.indices.map { Bounds(parent.x + offsets[it].dpValue(), parent.y, sizes[it].dpValue(), parent.height) }
    }

    fun column(parent: Bounds, heights: List<Float>, gap: Float = 0f, alignment: Alignment.Vertical = Alignment.Top): List<Bounds> {
        val sizes = IntArray(heights.size) { heights[it].px() }
        val offsets = IntArray(sizes.size)
        // 滚动内容可以超过视口，裁剪由 Viewport 负责。
        val total = maxOf(parent.height.px(), sizes.sum() + gap.px() * (sizes.size - 1))
        with(Arrangement.spacedBy(gap.dp, alignment)) { arrange(total, sizes, offsets) }
        return sizes.indices.map { Bounds(parent.x, parent.y + offsets[it].dpValue(), parent.width, sizes[it].dpValue()) }
    }
}

internal data class Bounds(val x: Float, val y: Float, val width: Float, val height: Float) {
    fun right() = x + width
    fun bottom() = y + height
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
