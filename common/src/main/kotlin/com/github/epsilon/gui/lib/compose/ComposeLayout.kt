package com.github.epsilon.gui.lib.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.unit.*
import com.github.epsilon.gui.lib.UiRect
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

    fun box(parent: UiRect, width: Float, height: Float, alignment: Alignment): UiRect {
        val available = IntSize(parent.width.px(), parent.height.px())
        val constraints = Constraints.fitPrioritizingWidth(minWidth = 0, minHeight = 0, maxWidth = available.width, maxHeight = available.height)
        val size = constraints.constrain(IntSize(width.px(), height.px()))
        val offset = alignment.align(size, available, layoutDirection)
        return UiRect(parent.x + offset.x.dpValue(), parent.y + offset.y.dpValue(), size.width.dpValue(), size.height.dpValue())
    }

    fun row(parent: UiRect, widths: List<Float>, gap: Float, alignment: Alignment.Horizontal = Alignment.Start): List<UiRect> {
        val sizes = IntArray(widths.size) { widths[it].px() }
        val offsets = IntArray(sizes.size)
        with(Arrangement.spacedBy(gap.dp, alignment)) {
            arrange(parent.width.px(), sizes, layoutDirection, offsets)
        }
        return sizes.indices.map { UiRect(parent.x + offsets[it].dpValue(), parent.y, sizes[it].dpValue(), parent.height) }
    }

    fun column(parent: UiRect, heights: List<Float>, gap: Float = 0f, alignment: Alignment.Vertical = Alignment.Top): List<UiRect> {
        val sizes = IntArray(heights.size) { heights[it].px() }
        val offsets = IntArray(sizes.size)
        // 滚动内容可以超过视口，裁剪由 Viewport 负责。
        val total = maxOf(parent.height.px(), sizes.sum() + gap.px() * (sizes.size - 1))
        with(Arrangement.spacedBy(gap.dp, alignment)) { arrange(total, sizes, offsets) }
        return sizes.indices.map { UiRect(parent.x, parent.y + offsets[it].dpValue(), parent.width, sizes[it].dpValue()) }
    }
}

@Composable
internal fun <T : Any> ComposeScope.Column(
    items: List<T>, gap: Float = 0f, itemHeight: (T) -> Float,
    content: @Composable ComposeScope.(T, UiRect) -> Unit,
) {
    val placements = ComposeLayout.column(size, items.map(itemHeight), gap)
    items.forEachIndexed { index, item -> key(item) { content(item, placements[index]) } }
}
