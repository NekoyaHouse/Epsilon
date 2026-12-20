package com.github.epsilon.gui.lib.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ComposeNode
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.epsilon.graphics.render2d.Canvas2D
import java.awt.Color

/** 在 DrawApplier 原有的树中组合，测量放在重组之后、命中和绘制之前。 */
@Composable
internal fun Layout(
    modifier: Modifier = Modifier,
    measurePolicy: MeasurePolicy,
    paint: (Canvas2D.(Bounds) -> Unit)? = null,
    events: Events? = null,
    content: @Composable () -> Unit = {},
) {
    val entrance = LocalEntrance.current
    ComposeNode<Node, DrawApplier>(::Node, {
        set(modifier) {
            this.modifier = it
            requestLayout()
        }
        set(measurePolicy) {
            policy = it
            requestLayout()
        }
        set(entrance) {
            this.entrance = it
            requestLayout()
        }
        set(paint) { this.paint = it }
        set(events) { input = it }
    }, content)
}

/** 叶节点按父布局分配的空间绘制，事件与绘制共用一次放置。 */
internal val Fill = MeasurePolicy { limits, _ -> Measured(Size(limits.width, limits.height)) {} }

@Composable
internal fun Control(modifier: Modifier = Modifier, events: Events?, paint: Canvas2D.(Bounds) -> Unit) =
    Layout(
        modifier = modifier,
        measurePolicy = Fill,
        paint = paint,
        events = events
    )

/** 只在悬停样式需要动画时订阅命中状态，位置由布局节点维护。 */
@Composable
internal fun rememberHoverState(): HoverState {
    val pointer = pointerPosition()
    return remember { HoverState() }.also { it.pointer = pointer }
}

/** 零间距排列也保留窄视口下末项向内收拢的行为。 */
@Composable
internal fun Row(
    modifier: Modifier = Modifier,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(0.dp),
    verticalAlignment: Alignment.Vertical = Alignment.Top,
    content: @Composable () -> Unit,
) = Layout(
    modifier = modifier,
    measurePolicy = Linear(horizontal = horizontalArrangement, alignY = verticalAlignment),
    content = content
)

@Composable
internal fun Column(
    modifier: Modifier = Modifier,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    content: @Composable () -> Unit,
) = Layout(
    modifier = modifier,
    measurePolicy = Linear(vertical = verticalArrangement, alignX = horizontalAlignment),
    content = content
)

@Composable
internal fun Box(
    modifier: Modifier = Modifier,
    contentAlignment: Alignment = Alignment.TopStart,
    events: Events? = null,
    content: @Composable () -> Unit = {},
) = Layout(
    modifier = modifier,
    measurePolicy = Stack(contentAlignment),
    events = events,
    content = content
)

private val Empty = MeasurePolicy { limits, _ -> Measured(Size(limits.minWidth, limits.minHeight)) {} }

@Composable
internal fun Spacer(modifier: Modifier = Modifier) = Layout(
    modifier = modifier,
    measurePolicy = Empty
)

@Composable
internal fun Canvas(
    modifier: Modifier = Modifier,
    paint: Canvas2D.(Bounds) -> Unit
) = Layout(
    modifier = modifier,
    measurePolicy = Empty,
    paint = paint
)

@Composable
internal fun Text(
    text: String,
    size: Float,
    color: Color,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.Center,
    shadow: Boolean = false,
) {
    Layout(
        modifier = modifier,
        measurePolicy = MeasurePolicy { limits, _ ->
            val width = if (limits.minWidth == limits.width) limits.width else textMetrics.getWidth(text, size)
            val height = if (limits.minHeight == limits.height) limits.height else textMetrics.getHeight(size)
            Measured(limits.size(width, height)) {}
        },
        paint = { caption(it, text, size, color, alignment, shadow = shadow) }
    )
}

/** 最后一项贴底，其他项从顶部等距排列。指示器与按钮共享测量结果。 */
@Composable
internal fun RailItems(modifier: Modifier = Modifier, selected: Int, count: Int, content: @Composable () -> Unit) {
    val state = remember { mutableStateOf<List<Bounds>>(emptyList()) }
    val positions = state.value
    val indicator = positions.getOrNull(selected)
    val top = if (indicator != null) motion(indicator.y, 200L, start = indicator.y) else 0f
    val layout = modifier
        .then(Placement {
            val bounds = it.copy(x = 0f, y = 0f)
            val h = minOf(34f, ((bounds.height - 4f * (count - 1)) / count).coerceAtLeast(0f))
            val next = ComposeLayout.column(bounds, List(count - 1) { h }, 4f) +
                    ComposeLayout.box(bounds, bounds.width, h, Alignment.BottomStart)
            (next != state.value).also { changed -> if (changed) state.value = next }
        })
        .drawBehind { area ->
            if (indicator != null) fill(
                indicator.copy(x = area.x, y = area.y + top),
                com.github.epsilon.gui.theme.MD3Theme.SECONDARY_CONTAINER,
                com.github.epsilon.gui.theme.MD3Theme.CARD_RADIUS.toFloat()
            )
        }
    Layout(
        modifier = layout,
        measurePolicy = MeasurePolicy { limits, children ->
            val measured = children.mapIndexed { i, child ->
                val h = positions.getOrNull(i)?.height ?: 0f
                child.measure(Limits(limits.width, h, limits.width, h))
            }
            Measured(Size(limits.width, limits.height)) { area ->
                measured.forEachIndexed { i, item ->
                    val slot = positions.getOrNull(i) ?: Bounds(0f, 0f, 0f, 0f)
                    item.place(slot.copy(x = area.x, y = area.y + slot.y))
                }
            }
        },
        content = content
    )
}

/** 弹层跟随同一坐标系中先放置的锚点，不在组合期间读取上一帧的位置。 */
@Composable
internal fun BelowAnchor(
    modifier: Modifier = Modifier,
    anchor: LayoutCoordinates,
    gap: Dp,
    content: @Composable () -> Unit,
) {
    Layout(
        modifier = modifier.fillMaxSize(),
        measurePolicy = MeasurePolicy { limits, children ->
            Measured(Size(limits.width, limits.height)) {
                val origin = anchor.bounds
                val child = children.single().measure(limits.loose().fixedWidth(origin.width))
                child.place(Bounds(origin.x, origin.bottom() + gap.value, child.size.width, child.size.height))
            }
        },
        content = content
    )
}
