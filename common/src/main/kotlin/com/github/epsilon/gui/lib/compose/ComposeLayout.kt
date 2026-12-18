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
    operator fun contains(p: Offset) = p.x >= x && p.x < right() && p.y >= y && p.y < bottom()
    fun inset(p: Float) = Bounds(x + p, y + p, (width - p * 2).coerceAtLeast(0f), (height - p * 2).coerceAtLeast(0f))
    fun intersect(other: Bounds): Bounds {
        val left = maxOf(x, other.x)
        val top = maxOf(y, other.y)
        return Bounds(left, top, minOf(right(), other.right()) - left, minOf(bottom(), other.bottom()) - top)
    }
}
