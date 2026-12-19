package com.github.epsilon.gui.panel

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.gui.dropdown.dropdownOutline
import com.github.epsilon.gui.dropdown.dropdownText
import com.github.epsilon.gui.dropdown.padSides
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.managers.sound.SoundKey
import com.github.epsilon.managers.sound.SoundManager
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.ClientSetting
import com.mojang.blaze3d.platform.InputConstants
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr
import com.github.epsilon.gui.theme.MD3Theme as T

@Composable
internal fun panelHover(area: Bounds) = motion(if (pointerPosition() in area) 1f else 0f, 120L)

@Composable
internal fun PanelIcon(area: Bounds, icon: String, active: Boolean, click: () -> Unit) {
    val hover = panelHover(area)
    val selection = expansion(active, 140L)
    Element(area, pickerClick(click), {
        fill(it, T.stateLayer(T.TEXT_PRIMARY, hover, 20), 8f)
        val color = T.lerp(T.TEXT_SECONDARY, T.TERTIARY, selection)
        caption(it, icon, minOf(12f, it.height * 0.55f), color, icon = true)
    })
}

@Composable
internal fun PanelSwitch(line: Bounds, enabled: Boolean, click: () -> Unit) {
    val track = ComposeLayout.box(line, T.SWITCH_WIDTH, T.SWITCH_HEIGHT, Alignment.CenterEnd)
    val t = expansion(enabled, 160L)
    val hover = panelHover(track)
    Element(line, pickerClick(click), {
        fill(track, T.switchTrack(t), track.height / 2)
        val stroke = T.switchTrackOutlineWidth(t)
        if (stroke > 0f) dropdownOutline(track, track.height / 2, stroke, T.switchTrackOutline(t, hover))
        val size = T.SWITCH_HANDLE_SIZE_OFF + (T.SWITCH_HANDLE_SIZE_ON - T.SWITCH_HANDLE_SIZE_OFF) * t
        val inset = T.SWITCH_HANDLE_INSET_OFF + (T.SWITCH_HANDLE_INSET_ON - T.SWITCH_HANDLE_INSET_OFF) * t
        val inner = track.padSides(inset)
        val knob = ComposeLayout.box(inner, size, size, Alignment.CenterStart)
        val handle = knob.copy(x = knob.x + (inner.width - size) * t)
        if (hover > 0f) fill(
            handle.inset((size - T.SWITCH_STATE_LAYER_SIZE) / 2),
            T.stateLayer(T.TEXT_PRIMARY, hover, 20),
            10f
        )
        fill(handle, T.switchKnob(t), size / 2)
    })
}

@Composable
internal fun PanelField(
    area: Bounds, value: String, hint: String, id: Any? = null, submit: (() -> Unit)? = null,
    change: (String) -> Unit
) {
    val hover = panelHover(area)
    Field(area.inset(-1f), value, hint, id, submit = submit, paint = { padded, display, cursor ->
        val box = padded.inset(1f)
        val focused = cursor != null
        fill(box, T.filledFieldSurface(focused, hover), T.CONTROL_RADIUS)
        dropdownOutline(box, T.CONTROL_RADIUS, if (focused) 1f else 0.6f, T.filledFieldIndicator(focused, hover))
        val inner = box.padSides(6f)
        val size = if (box.height > 24f) 8.3f else 6.4f
        val color = if (!focused && value.isEmpty()) T.TEXT_MUTED else T.filledFieldContent(focused)
        if (cursor == null) dropdownText(inner, display, size, color)
        else {
            val offset = (textMetrics.getWidth(display.take(cursor + 1), size) - inner.width).coerceAtLeast(0f)
            caption(
                inner.copy(x = inner.x - offset, width = inner.width + offset),
                display,
                size,
                color,
                Alignment.CenterStart
            )
        }
    }, change = change)
}

@Composable
internal fun ModuleList(
    area: Bounds, title: String, query: String, search: (String) -> Unit,
    modules: List<Module>, selected: Module?, select: (Module) -> Unit
) {
    val (top, body) = ComposeLayout.column(area.padSides(T.PANEL_VIEWPORT_INSET), listOf(34f, area.height - 38f))
    val (heading, field, sort) = ComposeLayout.row(top, listOf(top.width - 94f, 64f, 20f), 5f)
    val mode = observe { ClientSetting.moduleSort }
    val hovered = pointerPosition() in sort
    Element(heading, paint = {
        val (name, sub) = ComposeLayout.column(it.padSides(3f), listOf(12f, 9f), alignment = Alignment.CenterVertically)
        dropdownText(name, title, 8.3f, T.TEXT_PRIMARY)
        val subtitle =
            if (hovered || mode != ClientSetting.ModuleSort.Name) ClientSetting.moduleSortSetting.translatedValue
            else Tr.Gui.MODULES.getTranslatedName()
        dropdownText(sub, subtitle, 5.9f, T.TEXT_SECONDARY)
    })
    val scene = LocalScene.current
    val id = remember { Any() }
    DisposableEffect(scene) {
        scene.shortcuts = { event ->
            val focus = event.key() == InputConstants.KEY_F && event.hasControlDown()
            if (focus) scene.focus(scene.root.findFocus(id))
            focus
        }
        onDispose { scene.shortcuts = null }
    }
    PanelField(
        ComposeLayout.box(field, field.width, 18f, Alignment.Center),
        query,
        Tr.Gui.SEARCH.getTranslatedName(),
        id,
        change = search
    )
    val icon = when (mode) {
        ClientSetting.ModuleSort.Name -> IconChars.SORT_BY_ALPHA
        ClientSetting.ModuleSort.EnabledFirst -> IconChars.TOGGLE_ON
        ClientSetting.ModuleSort.FavoriteFirst -> IconChars.STAR
    }
    PanelIcon(
        ComposeLayout.box(sort, 20f, 20f, Alignment.Center),
        icon,
        mode == ClientSetting.ModuleSort.FavoriteFirst
    ) {
        ClientSetting.cycleModuleSort()
    }
    val rows = Rows(itemHeight = 34f)
    for (module in modules) rows.item(module) { slot ->
        val enabled = observe { module.isEnabled }
        val favorite = observe { module.isFavorite }
        val name = observe { module.translatedName }
        val bind = observe { module.keyBind }
        val hover = panelHover(slot)
        val active = expansion(module === selected, 180L)
        val reveal = expansion(favorite || pointerPosition() in slot, 140L)
        val line = slot.padSides(5f)
        val (info, toggle) = ComposeLayout.row(line, listOf(line.width - 34f, 30f), 4f)
        Element(slot, Events(press = { _, code ->
            if (code == InputConstants.MOUSE_BUTTON_MIDDLE) {
                module.isFavorite = !favorite
                SoundManager.playInUi(if (module.isFavorite) SoundKey.SETTINGS_OPEN else SoundKey.SETTINGS_CLOSE)
            } else {
                SoundManager.playInUi(SoundKey.SETTINGS_OPEN)
                select(module)
            }
        }), {
            fill(it, T.rowSurface(hover), T.CARD_RADIUS.toFloat())
            fill(it, T.stateLayer(T.PRIMARY, active, 42), T.CARD_RADIUS.toFloat())
            val key = KeybindUtils.format(bind)
            val width = minOf(40f, textMetrics.getWidth(key, 6.4f))
            val shift = 14f * reveal
            val (_, label, shortcut) = ComposeLayout.row(
                info,
                listOf(shift, info.width - shift - width - 8f, width),
                4f
            )
            val (first, second) = ComposeLayout.column(label, listOf(10f, 9f), 2f, Alignment.CenterVertically)
            dropdownText(first, name, 7.4f, T.lerp(T.TEXT_PRIMARY, T.ON_PRIMARY_CONTAINER, active))
            dropdownText(second, title, 6.4f, T.TEXT_SECONDARY)
            dropdownText(shortcut, key, 6.4f, T.TEXT_MUTED, Alignment.CenterEnd)
        }) {
            if (reveal > 0.01f) {
                val star = ComposeLayout.box(info, 16f, 16f, Alignment.CenterStart)
                Element(star, pickerClick {
                    module.isFavorite = !favorite
                    SoundManager.playInUi(if (module.isFavorite) SoundKey.SETTINGS_OPEN else SoundKey.SETTINGS_CLOSE)
                }, {
                    if (favorite) fill(it, T.TERTIARY_CONTAINER)
                    caption(
                        it, IconChars.STAR, 8f, T.withAlpha(
                            if (favorite) T.TERTIARY else T.TEXT_MUTED,
                            (255 * reveal).toInt()
                        ), icon = true
                    )
                })
            }
            PanelSwitch(toggle, enabled) {
                module.toggle()
                SoundManager.playInUi(if (module.isEnabled) SoundKey.SETTINGS_OPEN else SoundKey.SETTINGS_CLOSE)
            }
        }
    }
    PlaceRows(body, rows, scrollKey = query, scrollStep = 24f, scrollDuration = 150L)
}

@Composable
internal fun ModuleDetail(area: Bounds, module: Module?, pixelScale: Double) {
    val (heading, header, _, body) = ComposeLayout.column(area.padSides(3f), listOf(34f, 36f, 6f, area.height - 80f))
    val (title, star) = ComposeLayout.row(heading.padSides(3f), listOf(heading.width - 26f, 20f), 0f)
    val name = observe { module?.translatedName ?: Tr.Gui.NO_MODULE.getTranslatedName() }
    Element(title, paint = { dropdownText(it, name, 8.3f, T.TEXT_PRIMARY) })
    if (module == null) return
    PanelIcon(ComposeLayout.box(star, 20f, 20f, Alignment.Center), IconChars.STAR, observe { module.isFavorite }) {
        module.isFavorite = !module.isFavorite
        SoundManager.playInUi(if (module.isFavorite) SoundKey.SETTINGS_OPEN else SoundKey.SETTINGS_CLOSE)
    }
    Element(header, paint = { fill(it, T.SURFACE_CONTAINER, T.CARD_RADIUS.toFloat()) }) {
        val line =
            ComposeLayout.box(header.padSides(T.ROW_CONTENT_INSET), header.width, T.CONTROL_HEIGHT, Alignment.Center)
        val width = minOf(72f, line.width * 0.34f)
        val (start, mode, hidden) = ComposeLayout.row(line, listOf(line.width - 2 * width - 12f, width, width), 6f)
        val bind = ComposeLayout.box(start, 84f, start.height, Alignment.CenterStart).alignToPixels(pixelScale)
        val hover = panelHover(bind)
        Binding(bind, observe { module.keyBind }, paint = { box, text, listening ->
            fill(box, if (listening) T.PRIMARY_CONTAINER else T.SURFACE_CONTAINER_HIGHEST, T.CONTROL_RADIUS)
            dropdownOutline(
                box,
                T.CONTROL_RADIUS,
                if (listening) 1f else 0.6f,
                T.filledFieldIndicator(listening, hover)
            )
            dropdownText(
                box.padSides(5f),
                text,
                6.4f,
                if (listening) T.ON_PRIMARY_CONTAINER else T.TEXT_PRIMARY,
                Alignment.Center
            )
        }) { module.keyBind = it }
        Segment(
            mode.alignToPixels(pixelScale), Tr.Keybind.TOGGLE.getTranslatedName(), Tr.Keybind.HOLD.getTranslatedName(),
            observe { module.bindMode == Module.BindMode.Hold }) {
            module.bindMode = if (it) Module.BindMode.Hold else Module.BindMode.Toggle
        }
        Segment(
            hidden.alignToPixels(pixelScale),
            Tr.Module.VISIBLE.getTranslatedName(),
            Tr.Module.HIDDEN.getTranslatedName(),
            observe { module.isHidden }) { module.isHidden = it }
    }
    PanelSettings(body, module)
}

@Composable
private fun Segment(area: Bounds, first: String, second: String, selected: Boolean, update: (Boolean) -> Unit) {
    val t = expansion(selected, 160L)
    val hover = panelHover(area)
    val (left, right) = area.inset(1f).divide(1f, 1f, gap = 0f)
    Element(area, Events(press = { p, _ -> update(p.x >= right.x) }), {
        fill(it, T.segmentedControlSurface(), T.CONTROL_RADIUS)
        fill(left.copy(x = left.x + (right.x - left.x) * t), T.segmentedControlIndicator(), T.CONTROL_RADIUS - 1f)
        dropdownOutline(it, T.CONTROL_RADIUS, 0.6f, T.filledFieldIndicator(false, hover))
        val off = T.segmentedControlInactiveLabel()
        val on = T.segmentedControlActiveLabel()
        dropdownText(left, first, 5.8f, T.lerp(on, off, t), Alignment.Center)
        dropdownText(right, second, 5.8f, T.lerp(off, on, t), Alignment.Center)
    })
}
