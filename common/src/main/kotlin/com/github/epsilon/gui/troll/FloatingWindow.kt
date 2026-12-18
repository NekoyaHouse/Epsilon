package com.github.epsilon.gui.troll

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.Setting
import com.github.epsilon.modules.impl.GuiSetting
import com.mojang.blaze3d.platform.InputConstants

internal const val TEXT_SIZE = 10.3f

internal fun categorySlots(bounds: Bounds, widths: List<Float>, header: Float): List<Bounds> {
    val rows = mutableListOf<MutableList<Float>>()
    val gap = 3f
    var used = 0f
    for (width in widths) {
        if (rows.isEmpty() || used + width > bounds.width) {
            rows.add(mutableListOf())
            used = 0f
        }
        rows.last().add(width.coerceAtMost(bounds.width))
        used += width + gap
    }
    val height = minOf(600f, bounds.height)
    val available = (bounds.height - gap * (rows.size - 1)).coerceAtLeast(0f)
    val rowHeight = minOf(height, maxOf(header, available / rows.size))
    val lines = ComposeLayout.column(bounds, List(rows.size) { rowHeight }, gap)
    return rows.flatMapIndexed { i, row -> ComposeLayout.row(lines[i], row, gap) }
}

internal class FloatingWindow {
    var origin by mutableStateOf<Offset?>(null)
    var width by mutableStateOf<Float?>(null)
    var height by mutableStateOf<Float?>(null)

    fun resolve(slot: Bounds, bounds: Bounds): Bounds {
        val size = slot.copy(width = minOf(width ?: slot.width, bounds.width), height = minOf(height ?: slot.height, bounds.height))
        return size.at(origin ?: Offset(slot.x, slot.y), bounds)
    }

    fun resize(initial: Bounds, bounds: Bounds, grab: Offset, cursor: Offset) {
        val delta = cursor - grab
        val minWidth = minOf(80f, initial.width, bounds.width)
        val minHeight = minOf(40f, initial.height, bounds.height)
        val left = if (grab.x <= initial.x + 5f)
            (initial.x + delta.x).coerceIn(bounds.x, initial.right() - minWidth) else initial.x
        val top = if (grab.y <= initial.y + 5f)
            (initial.y + delta.y).coerceIn(bounds.y, initial.bottom() - minHeight) else initial.y
        val right = if (grab.x >= initial.right() - 5f)
            (initial.right() + delta.x).coerceIn(left + minWidth, bounds.right()) else initial.right()
        val bottom = if (grab.y >= initial.bottom() - 5f)
            (initial.bottom() + delta.y).coerceIn(top + minHeight, bounds.bottom()) else initial.bottom()
        width = right - left
        height = bottom - top
        origin = Offset(left, top)
    }
}

@Composable
internal fun TrollWindow(
    state: FloatingWindow, bounds: Bounds, slot: Bounds, title: String, headerHeight: Float,
    raise: () -> Unit, content: @Composable (Bounds) -> Unit,
) {
    val area = state.resolve(slot, bounds)
    val bar = ComposeLayout.box(area, area.width, headerHeight, Alignment.TopStart)
    val primary = Accent.current
    val ink = Ink.current
    val bg = Surface.current
    val titleBar = observe { GuiSetting.titleBar }
    val outline = observe { GuiSetting.windowOutline }
    var start by remember { mutableStateOf<Pair<Offset, Bounds>?>(null) }
    var dragOrigin by remember { mutableStateOf<Offset?>(null) }
    val progress = motion(1f, 300L, easing = Easing.EASE_OUT_QUART)
    val visible = area.copy(height = bar.height + (area.height - bar.height) * progress)
    Element(visible, Events(press = { _, _ -> raise() }, scroll = {}), {
        addRect(it.x, it.y, it.width, it.height, bg)
    }) {
        Element(bar, Events(press = { point, button ->
            raise()
            dragOrigin = if (button == InputConstants.MOUSE_BUTTON_LEFT) point - Offset(area.x, area.y) else null
        }, drag = { point, _ ->
            dragOrigin?.let {
                val moved = area.at(point - it, bounds)
                state.origin = Offset(moved.x, moved.y)
            }
        }, release = { dragOrigin = null }), {
            if (titleBar) addRect(it.x, it.y, it.width, it.height, primary)
            caption(it.inset(4.5f), title, TEXT_SIZE, ink, Alignment.CenterStart, shadow = true)
        })
        content(ComposeLayout.box(area, area.width, area.height - bar.height, Alignment.BottomStart))
        if (outline) Element(area, paint = { addRectOutline(it.x, it.y, it.width, it.height, 0.5f, MD3Theme.withAlpha(primary, 255)) })
        val edges = listOf(
            ComposeLayout.box(area, 5f, area.height, Alignment.CenterStart),
            ComposeLayout.box(area, 5f, area.height, Alignment.CenterEnd),
            ComposeLayout.box(area, area.width, 5f, Alignment.TopCenter),
            ComposeLayout.box(area, area.width, 5f, Alignment.BottomCenter),
        )
        for (edge in edges) Element(edge, Events(
            press = { p, button -> if (button == InputConstants.MOUSE_BUTTON_LEFT) { raise(); start = p to area } },
            drag = { p, _ -> start?.let { (grab, initial) -> state.resize(initial, bounds, grab, p) } },
            release = { start = null }
        ))
    }
}

@Composable
internal fun SettingsDialog(bounds: Bounds, module: Module, origin: Offset, header: Float, line: Float, gap: Float,
                            popup: (Setting<*>, Offset) -> Unit) {
    val state = remember { FloatingWindow().apply { this.origin = origin } }
    val rows = Rows(spacing = gap, itemHeight = line)
    if (module.category != null) {
        rows.item("binding") { area ->
            val (name, key, mode) = area.divide(2f, 1f, 1f)
            val hold = observe { module.bindMode == Module.BindMode.Hold }
            val ink = Ink.current
            Element(name, paint = { caption(it, Tr.TrollGui.KEYBIND.getTranslatedName(), TEXT_SIZE, ink, Alignment.CenterStart) })
            Binding(key, observe { module.keyBind }) { module.keyBind = it }
            Button(mode, (if (hold) Tr.Keybind.HOLD else Tr.Keybind.TOGGLE).getTranslatedName()) {
                module.bindMode = if (hold) Module.BindMode.Toggle else Module.BindMode.Hold
            }
        }
        rows.item("hidden") { TrollToggle(it, Tr.Module.HIDDEN.getTranslatedName(), observe { module.isHidden }) { module.isHidden = !module.isHidden } }
        rows.item("favorite") { TrollToggle(it, Tr.Module.FAVORITE.getTranslatedName(), observe { module.isFavorite }) { module.isFavorite = !module.isFavorite } }
    }
    rows.trollSettings(module, popup)
    val width = (module.settings.maxOfOrNull { textMetrics.getWidth(it.displayName, TEXT_SIZE) + 96f } ?: 180f).coerceIn(180f, 390f)
    val area = ComposeLayout.box(bounds, width, (rows.height() + header + 2 * gap).coerceIn(40f, 300f), Alignment.TopStart)
    TrollWindow(state, bounds, area, module.translatedName, header, {}) { PlaceRows(it.inset(gap), rows) }
}
