package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.github.epsilon.graphics.schedulers.Render2DTransform
import com.github.epsilon.gui.lib.*
import com.github.epsilon.gui.lib.render.UiContentBuffer
import com.github.epsilon.gui.lib.scene.LayerOffset
import com.github.epsilon.gui.lib.state.LuminAnimatable
import java.awt.Color

/** 组合阶段只做布局。提交阶段在同一坐标系内展开图元、裁剪及输入订阅。 */
class ComposeScope internal constructor(val metrics: UiTextMetrics, val origin: UiRect, val layer: LayerOffset) {
    val width get() = origin.width
    val height get() = origin.height
    val size get() = origin.atOrigin()

    fun animate(animation: LuminAnimatable, target: Boolean) = animate(animation, if (target) 1f else 0f)

    fun animate(animation: LuminAnimatable, target: Float): Float {
        animation.target = target
        return animation.value
    }

    @Composable
    fun Layer(offset: LayerOffset, block: @Composable ComposeScope.() -> Unit) {
        Draw({ node -> this.Layer(offset) { node.drawChildren(this) } }) {
            ComposeScope(metrics, origin, layer + offset).block()
        }
    }

    @Composable
    fun Positioned(x: Float, y: Float, width: Float, height: Float, block: @Composable ComposeScope.() -> Unit) {
        val target = UiRect(origin.x + x, origin.y + y, width, height)
        Draw({ node -> this.Positioned(x, y, width, height) { node.drawChildren(this) } }) {
            ComposeScope(metrics, target, layer).block()
        }
    }

    @Composable
    fun Clip(x: Float, y: Float, width: Float, height: Float, block: @Composable ComposeScope.() -> Unit) {
        Draw({ node -> this.Clip(x, y, width, height) { node.drawChildren(this) } }) { block() }
    }

    @Composable
    fun ClipIf(required: Boolean, x: Float, y: Float, width: Float, height: Float, block: @Composable ComposeScope.() -> Unit) {
        if (required) Clip(x, y, width, height, block) else block()
    }

    @Composable
    fun Clip(value: () -> UiRect, block: @Composable ComposeScope.() -> Unit) {
        Draw({ node -> this.Clip(value) { node.drawChildren(this) } }) { block() }
    }

    @Composable
    fun Transform(value: () -> Render2DTransform, block: @Composable ComposeScope.() -> Unit) {
        Draw({ node -> this.Transform(value) { node.drawChildren(this) } }) { block() }
    }

    @Composable
    fun Paint(value: () -> Color, block: @Composable ComposeScope.() -> Unit) {
        Draw({ node -> this.Paint(value) { node.drawChildren(this) } }) { block() }
    }

    @Composable
    fun Viewport(
        buffer: UiContentBuffer, bounds: UiRect, scroll: Float, maxScroll: Float, contentHeight: Float,
        mouseX: Int = Int.MIN_VALUE, mouseY: Int = Int.MIN_VALUE, block: @Composable ComposeScope.() -> Unit,
    ) {
        val target = UiRect(origin.x + bounds.x, origin.y + bounds.y - scroll, bounds.width, contentHeight)
        Draw({ node ->
            this.Viewport(buffer, bounds, scroll, maxScroll, contentHeight, mouseX, mouseY) { node.drawChildren(this) }
        }) { ComposeScope(metrics, target, layer).block() }
    }

    @Composable
    fun Interaction(key: Any, bounds: UiRect = size, enabled: Boolean = true, block: UiInteraction.() -> Unit) {
        val identity = remember(key) { ComposeInputKey(key) }
        Draw({ this.Interaction(identity, bounds, enabled, block) })
    }

    @Composable
    fun Canvas(draw: UiScope.() -> Unit) {
        Draw({ draw() })
    }
}
