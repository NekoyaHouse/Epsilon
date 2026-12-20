package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import com.github.epsilon.graphics.render2d.Canvas2D
import com.mojang.blaze3d.platform.InputConstants
import com.github.epsilon.gui.theme.MD3Theme as T

private const val HEADER_HEIGHT = 13f

/** 面板和弹窗共用的浮动窗口。为顶部拖动条预留空间，视口变小时同时约束尺寸和位置。 */
internal class FloatingWindow(
    requested: Bounds, viewport: Bounds, private val minimum: Size,
    private val lockAspectRatio: Boolean = false, private val update: (Bounds) -> Unit,
) {
    private val space = minOf(HEADER_HEIGHT, viewport.height)
    private val limit = viewport.copy(y = viewport.y + space, height = viewport.height - space)
    val area = requested.fit(limit.width, limit.height).at(Offset(requested.x, requested.y), limit)
    private val dragZone = Bounds(area.x, area.y - space, area.width, space)
    val bounds = area.copy(y = dragZone.y, height = area.height + space)

    // 固定比例时以最小尺寸为基准，视口不足时允许继续缩小。
    private fun Bounds.fit(maxWidth: Float, maxHeight: Float): Bounds {
        if (!lockAspectRatio) return copy(width = minOf(width, maxWidth), height = minOf(height, maxHeight))
        val ratio = minimum.width / minimum.height
        val fittedWidth = minOf(width, maxWidth, maxHeight * ratio)
        return copy(width = fittedWidth, height = minOf(fittedWidth / ratio, maxHeight))
    }

    private fun Bounds.resize(delta: Offset): Bounds {
        val target = if (lockAspectRatio) {
            // 将指针位移投影到窗口对角线，水平、垂直拖动都能等比缩放。
            val (w, h) = minimum
            val change = (delta.x * w + delta.y * h) / (w * w + h * h)
            copy(width = (width + w * change).coerceAtLeast(w))
        } else copy(
            width = (width + delta.x).coerceAtLeast(minimum.width),
            height = (height + delta.y).coerceAtLeast(minimum.height)
        )
        return target.fit(limit.right() - x, limit.bottom() - y)
    }

    /** 动画只扩展外框，内容始终按 area 布局。手柄放在内容上层以优先接收左键。 */
    @Composable
    fun Content(
        shadow: Float,
        background: Canvas2D.(Bounds) -> Unit,
        modal: Boolean = false,
        content: @Composable () -> Unit
    ) {
        var moving by remember { mutableStateOf(false) }
        val headerHover = rememberHoverState()
        val gripHover = rememberHoverState()
        val move = motion(if (headerHover.hovered || moving) 1f else 0f, 120L)
        val rise = space * move
        val frame = area.copy(y = area.y - rise, height = area.height + rise)

        // 从按下时的窗口和指针计算总位移，越过边界再拖回时保持抓取点。
        var start by remember { mutableStateOf(area) }
        var pointer by remember { mutableStateOf(Offset.Zero) }
        fun handle(resize: Boolean) = Events(
            acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT },
            press = { at, _ ->
                start = area
                pointer = at
                moving = !resize
            },
            release = { moving = false },
            drag = { at, _ ->
                val delta = at - pointer
                update(
                    if (resize) start.resize(delta)
                    else start.at(Offset(start.x, start.y) + delta, limit)
                )
            },
        )

        val resize = motion(if (gripHover.hovered) 1f else 0f, 120L)
        val events = if (modal) Events(press = { _, _ -> }) else null
        Box(
            modifier = Modifier
                .offset(bounds.x.dp, bounds.y.dp)
                .size(bounds.width.dp, bounds.height.dp),
            events = events
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(frame.height.dp)
                    .offset(y = (space - rise).dp)
                    .outset(shadow.dp)
            ) {
                background(frame)
            }
            val body = Modifier
                .fillMaxSize()
                .padding(0.dp, space.dp, 0.dp, 0.dp)
            Box(
                modifier = if (modal) body.clipToBounds() else body,
                content = content
            )
            Control(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(space.dp)
                    .hoverable(headerHover),
                events = handle(false)
            ) {
                if (move > 0f) {
                    val height = it.height * move
                    val header = it.copy(y = area.y - height, height = height)
                    val bar = ComposeLayout.box(header, 36f * move, 2.5f, Alignment.Center)
                    fill(bar, T.withAlpha(T.OUTLINE, (220 * move).toInt()), 1.25f)
                }
            }
            Control(
                modifier = Modifier
                    .size(10.dp)
                    .align(Alignment.BottomEnd)
                    .hoverable(gripHover),
                events = handle(true)
            ) {
                if (resize > 0f) {
                    val color = T.withAlpha(T.OUTLINE, (240 * resize).toInt())
                    for (i in -1..1) {
                        val offset = i * 2.5f * resize
                        fill(Bounds(it.right() - 6.5f - offset, it.y + 3.5f + offset, 2f, 2f), color, 1f)
                    }
                }
            }
        }
    }
}
