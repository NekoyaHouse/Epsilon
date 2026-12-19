package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.graphics.schedulers.Render2DScheduler
import com.github.epsilon.gui.panel.utils.IMEFocusHelper
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.kernel.client.KeybindUtils
import com.mojang.blaze3d.platform.InputConstants
import java.awt.Color

internal val Accent = staticCompositionLocalOf { MD3Theme.PRIMARY }
internal val Surface = staticCompositionLocalOf { MD3Theme.SURFACE }
internal val Ink = staticCompositionLocalOf { MD3Theme.TEXT_PRIMARY }

internal fun Render2DScheduler.Canvas.fill(area: Bounds, color: Color, radius: Float = 5f) {
    addRoundRect(area.x, area.y, area.width, area.height, minOf(radius, area.height / 2, area.width / 2), color)
}

internal fun Render2DScheduler.Canvas.label(area: Bounds, value: String, color: Color, size: Float = 7f) {
    val font = minOf(size, area.height * 0.43f)
    addText(value, area.x + minOf(5f, area.width * 0.12f), area.y + (area.height - font) / 2f, font, color)
}

@Composable
internal fun Button(area: Bounds, title: String, active: Boolean = false, click: (Int) -> Unit) {
    val bg = if (active) Accent.current else MD3Theme.SURFACE_CONTAINER
    val fg = if (active) MD3Theme.ON_PRIMARY else Ink.current
    Element(area, Events(press = { _, button -> click(button) }), { fill(it, bg); label(it, title, fg) })
}

@Composable
internal fun Field(
    area: Bounds, value: String, hint: String, focusId: Any? = null,
    paint: (Render2DScheduler.Canvas.(Bounds, String, Int?) -> Unit)? = null,
    change: (String) -> Unit,
) {
    val host = LocalScene.current
    var focused by remember { mutableStateOf(false) }
    var cursor by remember { mutableIntStateOf(value.length) }
    val index = cursor.coerceIn(0, value.length)
    val color = if (focused) Accent.current else Ink.current
    Element(area, Events(
        focusId = focusId,
        press = { _, _ -> cursor = value.length },
        focus = {
            focused = it
            if (it) IMEFocusHelper.activate() else IMEFocusHelper.deactivate()
        },
        key = { event ->
            when (event.key()) {
                InputConstants.KEY_ESCAPE, InputConstants.KEY_RETURN -> host.focus(null)
                InputConstants.KEY_LEFT -> if (index > 0) cursor = value.offsetByCodePoints(index, -1)
                InputConstants.KEY_RIGHT -> if (index < value.length) cursor = value.offsetByCodePoints(index, 1)
                InputConstants.KEY_HOME -> cursor = 0
                InputConstants.KEY_END -> cursor = value.length
                InputConstants.KEY_BACKSPACE -> if (index > 0) {
                    cursor = value.offsetByCodePoints(index, -1)
                    change(value.removeRange(cursor, index))
                }
                InputConstants.KEY_DELETE -> if (index < value.length) {
                    change(value.removeRange(index, value.offsetByCodePoints(index, 1)))
                }
            }
            true
        },
        text = {
            change(value.take(index) + it + value.drop(index))
            cursor = index + it.length
        }
    ), {
        val display = if (focused) value.take(index) + "|" + value.drop(index) else value.ifBlank { hint }
        if (paint != null) paint(it, display, if (focused) index else null) else {
            fill(it, MD3Theme.SURFACE_DIM)
            label(it, display, color)
        }
    })
}

@Composable
internal fun Binding(
    area: Bounds, code: Int, size: Float = 7f, toggleMode: (() -> Unit)? = null,
    paint: (Render2DScheduler.Canvas.(Bounds, String, Boolean) -> Unit)? = null,
    update: (Int) -> Unit,
) {
    val host = LocalScene.current
    var listening by remember { mutableStateOf(false) }
    val text = if (listening) "…" else KeybindUtils.format(code)
    val color = if (listening) Accent.current else Ink.current
    Element(area, Events(
        acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT || (toggleMode != null && it == InputConstants.MOUSE_BUTTON_MIDDLE) },
        press = { _, button ->
            if (button == InputConstants.MOUSE_BUTTON_MIDDLE && toggleMode != null) {
                host.focus(null)
                toggleMode()
            } else listening = true
        },
        focus = { listening = it },
        preview = { update(KeybindUtils.encodeMouseButton(it)); host.focus(null); true },
        key = {
            when (it.key()) {
                InputConstants.KEY_ESCAPE -> Unit
                InputConstants.KEY_DELETE, InputConstants.KEY_BACKSPACE -> update(KeybindUtils.NONE)
                else -> update(it.key())
            }
            host.focus(null)
            true
        }
    ), {
        if (paint != null) paint(it, text, listening) else {
            fill(it, if (listening) MD3Theme.PRIMARY_CONTAINER else MD3Theme.SURFACE_CONTAINER_HIGHEST)
            caption(it, text, size, color)
        }
    })
}

@Composable
internal fun Slider(
    area: Bounds, title: String, progress: Float, deferred: Boolean = false,
    track: Bounds = area,
    paint: (Render2DScheduler.Canvas.(Bounds, Float) -> Unit)? = null,
    update: (Float) -> Unit,
) {
    var pending by remember { mutableStateOf<Float?>(null) }
    val apply = { point: Offset ->
        val next = ((point.x - track.x) / track.width.coerceAtLeast(1f)).coerceIn(0f, 1f)
        if (deferred) pending = next else update(next)
    }
    val fill = pending ?: progress.coerceIn(0f, 1f)
    val accent = Accent.current
    val text = Ink.current
    Element(area, Events(
        press = { point, _ -> apply(point) }, drag = { point, _ -> apply(point) },
        release = { pending?.let(update); pending = null }
    ), {
        if (paint != null) paint(it, fill) else {
            fill(it, MD3Theme.SURFACE_CONTAINER)
            label(it, title, text)
            addRect(it.x, it.bottom() - 2f, it.width * fill, 2f, accent)
        }
    })
}

internal const val ROW_GAP = 3f

internal class Rows(val scale: Float = 1f, val spacing: Float = ROW_GAP, private val itemHeight: Float = 21f) {
    internal class Item(val id: Any, val height: Float, val content: @Composable (Bounds) -> Unit)
    internal class Decoration(val y: Float, val height: Float, val paint: Render2DScheduler.Canvas.(Bounds) -> Unit)
    val entries = ArrayList<Item>()
    val decorations = ArrayList<Decoration>()
    fun height(gap: Float = spacing) =
        entries.sumOf { it.height.toDouble() }.toFloat() + gap * (entries.size - 1).coerceAtLeast(0)

    /** Adds a non-interactive background at the position where the next row will start. */
    fun background(height: Float, paint: Render2DScheduler.Canvas.(Bounds) -> Unit) {
        val y = entries.sumOf { it.height.toDouble() }.toFloat() + spacing * entries.size
        backgroundAt(y, height, paint)
    }

    fun backgroundAt(y: Float, height: Float, paint: Render2DScheduler.Canvas.(Bounds) -> Unit) {
        if (height > 0f) decorations.add(Decoration(y, height, paint))
    }

    fun appendDecorations(source: Rows, yOffset: Float) {
        source.decorations.forEach { backgroundAt(yOffset + it.y, it.height, it.paint) }
    }

    /** 从上到下揭示子列表，末行使用同一裁剪区限制绘制和点击。 */
    fun reveal(children: Rows, progress: Float) {
        val offset = entries.sumOf { it.height.toDouble() }.toFloat() + spacing * entries.size
        val visible = (children.height() * progress).coerceAtLeast(0f)
        for (decoration in children.decorations) {
            val top = decoration.y.coerceAtLeast(0f)
            val bottom = (decoration.y + decoration.height).coerceAtMost(visible)
            if (bottom > top) decorations.add(Decoration(offset + top, bottom - top, decoration.paint))
        }
        if (progress >= 1f) {
            entries.addAll(children.entries)
            return
        }
        var remaining = children.height() * progress
        for (entry in children.entries) {
            if (remaining <= 0f) break
            if (remaining >= entry.height) entries.add(entry)
            else entries.add(Item(entry.id, remaining) { slot ->
                Element(slot) { entry.content(slot.copy(height = entry.height)) }
            })
            remaining -= entry.height + children.spacing
        }
    }

    fun item(id: Any, height: Float = itemHeight, content: @Composable (Bounds) -> Unit) {
        entries.add(Item(id, height * scale, content))
    }
}

/** 按 Compose 排列结果裁剪列表。滚动只组合可见项，焦点与拖动跟随稳定的业务键。 */
@Composable
internal inline fun Column(area: Bounds, gap: Float = ROW_GAP, rows: @Composable Rows.() -> Unit) {
    val builder = Rows()
    builder.rows()
    PlaceRows(area, builder, gap)
}

@Composable
internal fun PlaceRows(
    area: Bounds, rows: Rows, gap: Float = rows.spacing, scrollbarSpace: Float = 5f, scrollKey: Any? = null,
    scrollDuration: Long = 0L, scrollStep: Float = 26f,
) {
    val items = rows.entries
    var scroll by remember(scrollKey) { mutableFloatStateOf(0f) }
    var draggingScrollbar by remember(scrollKey) { mutableStateOf(false) }
    var scrollbarGrab by remember(scrollKey) { mutableFloatStateOf(0f) }
    val total = rows.height(gap)
    val limit = (total - area.height).takeIf { it > 1f / ComposeLayout.density } ?: 0f
    val target = scroll.coerceAtMost(limit)
    val offset = if (scrollDuration > 0L) key(scrollKey) {
        motion(target, scrollDuration, start = target).coerceIn(0f, limit)
    } else target
    val content = if (limit > 0f) area.copy(width = (area.width - scrollbarSpace).coerceAtLeast(0f)) else area
    val placements = ComposeLayout.column(content.copy(y = area.y - offset), items.map { it.height }, gap)
    Element(area, Events(scroll = { scroll = (scroll.coerceAtMost(limit) - it * scrollStep).coerceIn(0f, limit) })) {
        for (decoration in rows.decorations) {
            val bounds = Bounds(content.x, content.y - offset + decoration.y, content.width, decoration.height)
            if (bounds.bottom() > area.y && bounds.y < area.bottom()) {
                Element(bounds, paint = decoration.paint)
            }
        }
        for (index in items.indices) {
            val row = items[index]
            key(row.id) {
                val slot = placements[index]
                if (slot.bottom() > area.y && slot.y < area.bottom()) row.content(slot)
            }
        }
        if (limit > 0f && scrollbarSpace > 0f) {
            val height = area.height * area.height / total
            val y = area.y + (area.height - height) * offset / limit
            val color = MD3Theme.withAlpha(MD3Theme.OUTLINE, 64)
            val track = Bounds(area.right() - scrollbarSpace, area.y, scrollbarSpace, area.height)
            val thumb = Bounds(area.right() - 2f, y, 2f, height)
            Element(track, Events(
                acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT },
                press = { point, _ ->
                    val localThumbTop = thumb.y - track.y
                    val localThumbHeight = thumb.height
                    val localY = point.y - track.y
                    scrollbarGrab = if (localY in localThumbTop..(localThumbTop + localThumbHeight)) {
                        localY - localThumbTop
                    } else {
                        localThumbHeight / 2f
                    }
                    val targetTop = (localY - scrollbarGrab).coerceIn(0f, track.height - localThumbHeight)
                    scroll = (targetTop / (track.height - localThumbHeight) * limit).coerceIn(0f, limit)
                    draggingScrollbar = true
                },
                drag = { point, _ ->
                    if (draggingScrollbar) {
                        val localY = point.y - track.y
                        val targetTop = (localY - scrollbarGrab).coerceIn(0f, track.height - thumb.height)
                        scroll = (targetTop / (track.height - thumb.height) * limit).coerceIn(0f, limit)
                    }
                },
                release = { draggingScrollbar = false },
            )) {
                Element(thumb, paint = { fill(it, color) })
            }
        }
    }
}

internal fun Bounds.divide(vararg weights: Float, gap: Float = 3f): List<Bounds> {
    val unit = (width - gap * (weights.size - 1)).coerceAtLeast(0f) / weights.sum()
    return ComposeLayout.row(this, weights.map { it * unit }, gap)
}
