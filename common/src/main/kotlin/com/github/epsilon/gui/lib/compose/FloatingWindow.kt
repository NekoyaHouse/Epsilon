package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import com.mojang.blaze3d.platform.InputConstants
import com.github.epsilon.gui.theme.MD3Theme as T

private const val HEADER_HEIGHT = 13f

/** 面板和弹窗共用的浮动窗口。为顶部拖动条预留空间，视口变小时同时约束尺寸和位置。 */
internal class FloatingWindow(
    requested: Bounds, viewport: Bounds, private val minimum: Size, private val update: (Bounds) -> Unit,
) {
    private val space = minOf(HEADER_HEIGHT, viewport.height)
    private val limit = viewport.copy(y = viewport.y + space, height = viewport.height - space)
    val area = requested.copy(
        width = minOf(requested.width, limit.width),
        height = minOf(requested.height, limit.height)
    ).at(Offset(requested.x, requested.y), limit)
    private val dragZone = Bounds(area.x, area.y - space, area.width, space)
    val bounds = area.copy(y = dragZone.y, height = area.height + space)
    private val grip = Bounds(area.right() - 10f, area.bottom() - 10f, 10f, 10f)

    private fun Bounds.resize(delta: Offset) = copy(
        width = (width + delta.x).coerceAtLeast(minimum.width).coerceAtMost(limit.right() - x),
        height = (height + delta.y).coerceAtLeast(minimum.height).coerceAtMost(limit.bottom() - y)
    )

    /** 动画只扩展外框，内容始终按 area 布局。手柄放在内容上层以优先接收左键。 */
    @Composable
    fun Content(content: @Composable (frame: Bounds) -> Unit) {
        var moving by remember { mutableStateOf(false) }
        val move = motion(if (pointerPosition() in dragZone || moving) 1f else 0f, 120L)
        val rise = space * move
        content(area.copy(y = area.y - rise, height = area.height + rise))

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

        val resize = motion(if (pointerPosition() in grip) 1f else 0f, 120L)
        Element(dragZone, handle(false), paint = {
            if (move > 0f) {
                val height = it.height * move
                val header = it.copy(y = area.y - height, height = height)
                val bar = ComposeLayout.box(header, 36f * move, 2.5f, Alignment.Center)
                fill(bar, T.withAlpha(T.OUTLINE, (220 * move).toInt()), 1.25f)
            }
        })
        Element(grip, handle(true), paint = {
            if (resize > 0f) {
                val color = T.withAlpha(T.OUTLINE, (240 * resize).toInt())
                for (i in -1..1) {
                    val offset = i * 2.5f * resize
                    fill(Bounds(it.right() - 6.5f - offset, it.y + 3.5f + offset, 2f, 2f), color, 1f)
                }
            }
        })
    }
}
