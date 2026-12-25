package com.github.epsilon.gui.lib.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.epsilon.graphics.render2d.Canvas2D
import java.awt.Color

/** 在 Lumin 逻辑坐标中传递约束。保留浮点尺寸，直到父布局排列子项时才按 1/8 dp 取整。 */
internal data class Limits(
    val width: Float, val height: Float,
    val minWidth: Float = 0f, val minHeight: Float = 0f,
) {
    fun loose() = Limits(width, height)
    fun fixedWidth(value: Float) = value.coerceIn(minWidth, width).let { copy(minWidth = it, width = it) }
    fun fixedHeight(value: Float) = value.coerceIn(minHeight, height).let { copy(minHeight = it, height = it) }
    fun size(w: Float, h: Float) = Size(w.coerceIn(minWidth, width), h.coerceIn(minHeight, height))
}

internal class Measured(val size: Size, val place: (Bounds) -> Unit)

internal interface Measurable {
    val modifier: Modifier
    fun measure(limits: Limits): Measured
}

internal fun interface MeasurePolicy {
    // 锚点可能位于兄弟分支，父区域不变时也要重新读取它的位置。
    val dependsOnAnchor: Boolean get() = false

    fun measure(limits: Limits, children: List<Measurable>): Measured
}

private data class Weight(val value: Float) : Modifier.Element
private data class Align(val value: Alignment) : Modifier.Element
private data class Dimension(val width: Float?, val height: Float?, val fraction: Boolean) : Modifier.Element
private data class Range(val minWidth: Float, val minHeight: Float, val maxWidth: Float, val maxHeight: Float) :
    Modifier.Element

private data class Padding(val left: Float, val top: Float, val right: Float, val bottom: Float) : Modifier.Element
private data class FractionWidth(val fraction: Float, val maxWidth: Float, val outside: Float) : Modifier.Element
private data class RequiredHeight(val height: Float) : Modifier.Element
private data class Outset(val value: Float) : Modifier.Element
private data class Snap(val scale: Double) : Modifier.Element
private data class Translation(val x: Float, val y: Float) : Modifier.Element
internal class Decoration(val paint: Canvas2D.(Bounds) -> Unit, val foreground: Boolean = false) : Modifier.Element
internal class Interaction(val events: Events) : Modifier.Element
internal object DrawLayer : Modifier.Element
internal object InputLayer : Modifier.Element

internal fun Modifier.width(width: Dp) = then(Dimension(width.value, null, false))
internal fun Modifier.height(height: Dp) = then(Dimension(null, height.value, false))
internal fun Modifier.size(width: Dp, height: Dp = width) = then(Dimension(width.value, height.value, false))
internal fun Modifier.sizeIn(
    minWidth: Dp = 0.dp, minHeight: Dp = 0.dp,
    maxWidth: Dp = Dp.Infinity, maxHeight: Dp = Dp.Infinity,
): Modifier {
    require(minWidth.value in 0f..maxWidth.value && minHeight.value in 0f..maxHeight.value)
    return then(Range(minWidth.value, minHeight.value, maxWidth.value, maxHeight.value))
}

internal fun Modifier.fillMaxWidth(fraction: Float = 1f) = then(Dimension(fraction, null, true))
internal fun Modifier.fillMaxHeight(fraction: Float = 1f) = then(Dimension(null, fraction, true))
internal fun Modifier.fillMaxSize(fraction: Float = 1f) = then(Dimension(fraction, fraction, true))
internal fun Modifier.padding(all: Dp) = padding(all, all)
internal fun Modifier.padding(horizontal: Dp = 0.dp, vertical: Dp = 0.dp): Modifier {
    require(horizontal.value >= 0f && vertical.value >= 0f)
    return padding(horizontal, vertical, horizontal, vertical)
}

internal fun Modifier.padding(start: Dp, top: Dp, end: Dp, bottom: Dp): Modifier {
    require(minOf(start.value, top.value, end.value, bottom.value) >= 0f)
    return then(Padding(start.value, top.value, end.value, bottom.value))
}

internal object Clip : Modifier.Element

internal fun Modifier.clipToBounds() = then(Clip)
internal class Placement(val update: (Bounds) -> Boolean) : Modifier.Element

internal fun Modifier.onPlaced(update: (Bounds) -> Unit) = then(Placement { update(it); false })

/** 位置仅用于绘制、拖动与弹窗锚点，读取不会订阅重组。 */
internal class LayoutCoordinates {
    lateinit var bounds: Bounds
    val modifier = Modifier.onPlaced { bounds = it }
}

/** 按修饰符顺序保存局部命中范围，只有进入或离开才通知组合。 */
internal class HoverState : Modifier.Element {
    var hovered by mutableStateOf(false)
    var blocker: Bounds? = null
    var area = Bounds(0f, 0f, 0f, 0f)
}

internal fun Modifier.hoverable(state: HoverState) = then(state)
internal fun Modifier.track(position: LayoutCoordinates) = then(position.modifier)
internal fun Modifier.widthAtMost(width: Dp, fraction: Float, outside: Dp = 0.dp) =
    then(FractionWidth(fraction, width.value, outside.value))

/** 文本溢出、紧凑模式等只依赖可用宽度的选择，位置变化不触发重组。 */
internal class WidthState {
    var width by mutableFloatStateOf(0f)
        private set
    val modifier = Placement { area ->
        (width != area.width).also { if (it) width = area.width }
    }
}

internal fun Modifier.requiredHeight(height: Dp) = then(RequiredHeight(height.value))
internal fun Modifier.outset(value: Dp) = then(Outset(value.value))
internal fun Modifier.alignToPixels(scale: Double) = then(Snap(scale))
internal fun Modifier.offset(x: Dp = 0.dp, y: Dp = 0.dp) = then(Translation(x.value, y.value))
internal fun Modifier.weight(weight: Float): Modifier {
    require(weight > 0f && weight.isFinite())
    return then(Weight(weight))
}

internal fun Modifier.align(alignment: Alignment) = then(Align(alignment))
internal fun Modifier.drawBehind(paint: Canvas2D.(Bounds) -> Unit) = then(Decoration(paint))
internal fun Modifier.background(color: Color, radius: Dp = 0.dp) = drawBehind { fill(it, color, radius.value) }
internal fun Modifier.events(events: Events) = then(Interaction(events))
internal fun Modifier.clickable(click: () -> Unit) = events(pickerClick(click))

/** 外层先约束内层，放置时按原顺序记录绘制和命中区域，保留 padding 前后的区别。 */
internal fun Modifier.measureChain(
    limits: Limits,
    onLayer: (Modifier.Element, Bounds) -> Unit,
    content: (Limits) -> Measured,
): Measured = foldOut(content) { element, next ->
    when (element) {
        is Weight, is Align -> next
        is Dimension -> { outer ->
            var inner = outer
            element.width?.let { inner = inner.fixedWidth(if (element.fraction) it * outer.width else it) }
            element.height?.let { inner = inner.fixedHeight(if (element.fraction) it * outer.height else it) }
            next(inner)
        }

        is Range -> { outer ->
            next(
                Limits(
                    element.maxWidth.coerceIn(outer.minWidth, outer.width),
                    element.maxHeight.coerceIn(outer.minHeight, outer.height),
                    element.minWidth.coerceIn(outer.minWidth, outer.width),
                    element.minHeight.coerceIn(outer.minHeight, outer.height)
                )
            )
        }

        is Padding -> { outer ->
            val dx = element.left + element.right
            val dy = element.top + element.bottom
            val inner = next(
                Limits(
                    (outer.width - dx).coerceAtLeast(0f), (outer.height - dy).coerceAtLeast(0f),
                    (outer.minWidth - dx).coerceAtLeast(0f), (outer.minHeight - dy).coerceAtLeast(0f)
                )
            )
            Measured(outer.size(inner.size.width + dx, inner.size.height + dy)) { area ->
                inner.place(
                    Bounds(
                        area.x + element.left, area.y + element.top,
                        (area.width - dx).coerceAtLeast(0f), (area.height - dy).coerceAtLeast(0f)
                    )
                )
            }
        }

        is FractionWidth -> { outer ->
            next(outer.fixedWidth(minOf(element.maxWidth, (outer.width + element.outside) * element.fraction)))
        }

        is RequiredHeight -> { outer ->
            next(outer.copy(minHeight = element.height, height = element.height))
        }

        is Outset -> { outer ->
            val inner = next(outer)
            Measured(inner.size) { area -> inner.place(area.inset(-element.value)) }
        }

        is Snap -> { outer ->
            val inner = next(outer)
            Measured(inner.size) { area -> inner.place(area.alignToPixels(element.scale)) }
        }

        is Translation -> { outer ->
            val inner = next(outer)
            Measured(inner.size) { area -> inner.place(area.copy(x = area.x + element.x, y = area.y + element.y)) }
        }

        DrawLayer, InputLayer, is Placement, is HoverState, Clip -> { outer ->
            val inner = next(outer)
            Measured(inner.size) { area -> onLayer(element, area); inner.place(area) }
        }

        else -> error("Unsupported Lumin modifier: $element")
    }
}(limits)

internal data class Stack(val alignment: Alignment) : MeasurePolicy {
    override fun measure(limits: Limits, children: List<Measurable>): Measured {
        val items = children.map { it.measure(limits.loose()) }
        val size = limits.size(items.maxOfOrNull { it.size.width } ?: 0f, items.maxOfOrNull { it.size.height } ?: 0f)
        return Measured(size) { area ->
            items.forEachIndexed { i, child ->
                val align = children[i].modifier.foldIn(alignment) { a, e -> (e as? Align)?.value ?: a }
                // 父级像素对齐或扩展绘制边界后，铺满的子项继续贴合实际放置区域。
                val width = if (child.size.width == size.width) area.width else child.size.width
                val height = if (child.size.height == size.height) area.height else child.size.height
                val target = if (align == Alignment.TopStart) Bounds(area.x, area.y, width, height)
                else ComposeLayout.box(area, width, height, align)
                child.place(target)
            }
        }
    }
}

/** 固定项先测量，权重项按未取整的剩余空间分配。纵向滚动列表的高度可以超过视口。 */
internal data class Linear(
    private val horizontal: Arrangement.Horizontal? = null,
    private val vertical: Arrangement.Vertical? = null,
    private val alignY: Alignment.Vertical = Alignment.Top,
    private val alignX: Alignment.Horizontal = Alignment.Start,
) : MeasurePolicy {
    init {
        require((horizontal == null) != (vertical == null))
    }

    private val row = horizontal != null
    private val gap = (horizontal?.spacing ?: requireNotNull(vertical).spacing).value

    override fun measure(limits: Limits, children: List<Measurable>): Measured {
        val available = if (row) limits.width else limits.height
        val spacing = gap * (children.size - 1).coerceAtLeast(0)
        val weights = FloatArray(children.size)
        val items = arrayOfNulls<Measured>(children.size)
        var totalWeight = 0f
        var fixed = 0f
        var remaining = available
        var cross = 0f
        fun measureChild(i: Int, childLimits: Limits) {
            val child = children[i].measure(childLimits)
            items[i] = child
            cross = maxOf(cross, if (row) child.size.height else child.size.width)
            if (weights[i] == 0f) {
                val length = if (row) child.size.width else child.size.height
                fixed += length
                remaining -= length
            }
        }
        for (i in children.indices) {
            val weight = children[i].modifier.foldIn(0f) { w, e -> (e as? Weight)?.value ?: w }
            weights[i] = weight
            // 按排列顺序依次扣减，避免动画临近 1/8 dp 边界时浮点舍入跳动。
            if (i < children.lastIndex) remaining -= gap
            if (weight == 0f) measureChild(i, limits.loose()) else totalWeight += weight
        }
        if (totalWeight > 0f) {
            if (fixed == 0f) remaining = available - spacing
            val unit = remaining.coerceAtLeast(0f) / totalWeight
            for (i in children.indices) if (weights[i] > 0f) {
                val size = unit * weights[i]
                val loose = limits.loose()
                measureChild(i, if (row) loose.fixedWidth(size) else loose.fixedHeight(size))
            }
        }
        val main = if (totalWeight > 0f) available else fixed + spacing
        val size = if (row) limits.size(main, cross) else limits.size(cross, main)
        return Measured(size) { area ->
            val lengths = items.map { if (row) checkNotNull(it).size.width else checkNotNull(it).size.height }
            val slots = if (row) ComposeLayout.row(area, lengths, horizontal!!)
            else ComposeLayout.column(area, lengths, vertical!!)
            slots.forEachIndexed { i, slot ->
                val child = items[i]!!
                val placed = when {
                    row && child.size.height != slot.height -> ComposeLayout.alignVertical(
                        slot,
                        child.size.height,
                        alignY
                    )

                    !row && child.size.width != slot.width -> ComposeLayout.alignHorizontal(
                        slot,
                        child.size.width,
                        alignX
                    )

                    else -> slot
                }
                child.place(placed)
            }
        }
    }
}

/** 行高和间距分别按排列精度取整。只在内容改变时构建索引，滚动保留浮点偏移。 */
internal class RowIndex(private val count: Int, val gap: Float, height: (Int) -> Float) {
    private val spacing = ComposeLayout.quantize(gap)
    private val starts = FloatArray(count + 1)

    init {
        require(gap >= 0f)
        for (i in 0 until count) starts[i + 1] = starts[i] + ComposeLayout.quantize(height(i)) + spacing
    }

    val total = if (count == 0) 0f else starts[count] - spacing
    fun top(i: Int) = starts[i]
    private fun bottom(i: Int) = starts[i + 1] - spacing
    fun height(i: Int) = bottom(i) - top(i)

    fun visible(offset: Float, height: Float): IntRange {
        if (height <= 0f) return IntRange.EMPTY
        var first = 0
        var end = count
        while (first < end) {
            val mid = (first + end) ushr 1
            if (bottom(mid) <= offset) first = mid + 1 else end = mid
        }
        end = first
        while (end < count && top(end) - offset < height) end++
        return first until end
    }
}

internal data class LazyListPolicy(private val index: RowIndex, private val height: Float, private val offset: Float) :
    MeasurePolicy {
    val visible = index.visible(offset, height)

    override fun measure(limits: Limits, children: List<Measurable>): Measured {
        val measured = children.mapIndexed { i, child ->
            val h = index.height(visible.first + i)
            child.measure(Limits(limits.width, h, limits.width, h))
        }
        return Measured(Size(limits.width, limits.height)) { area ->
            measured.forEachIndexed { i, child ->
                val row = visible.first + i
                child.place(Bounds(area.x, area.y + (index.top(row) - offset), area.width, index.height(row)))
            }
        }
    }
}

/** 自由窗口的初始尺寸需要在入场变换前确定，沿用节点约束和 1/8 dp 对齐规则。 */
internal fun Bounds.box(child: Modifier, alignment: Alignment = Alignment.TopStart): Bounds {
    val limits = Limits(width.coerceAtLeast(0f), height.coerceAtLeast(0f))
    val measured = child.measureChain(limits, { _, _ -> error("Geometry only") }) {
        Measured(Size(it.width, it.height)) {}
    }
    return ComposeLayout.box(this, measured.size.width, measured.size.height, alignment)
}
