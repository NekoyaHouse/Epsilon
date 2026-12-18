package com.github.epsilon.gui.dropdown

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import com.github.epsilon.Constants
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.modules.Module

@Composable
internal fun DropdownCard(area: Bounds, panel: DropdownPanel, rows: Rows, events: Events) {
    val scale = rows.scale
    val header = ComposeLayout.box(area, area.width, 28f * scale, Alignment.TopStart)
    val title = panel.title
    val icon = panel.category?.icon
    val open = panel.isOpened
    val arrow = motion(if (open) 1f else 0f, 180)
    val shadow = area.inset(-20f * scale)
    Element(shadow, paint = {
        addShadow(area.x, area.y, area.width, area.height, 10f * scale, 20f * scale, MD3Theme.SHADOW)
    })
    Element(area, Events(press = { _, _ -> }, scroll = {}), { fill(it, MD3Theme.SURFACE_CONTAINER, 10f * scale) }) {
        Element(header, events, {
            val parts = ComposeLayout.row(it, listOf(if (icon == null) 5f * scale else 19f * scale,
                (it.width - (if (icon == null) 22f else 36f) * scale).coerceAtLeast(0f), 17f * scale), 0f)
            if (icon != null) caption(parts[0], icon, 10f * scale, MD3Theme.TEXT_PRIMARY, icon = true)
            label(parts[1], title, MD3Theme.TEXT_PRIMARY, 8.7f * scale)
            if (panel.id == "main") {
                val offset = textMetrics.getWidth(title, 8.7f * scale) + 12f * scale
                addText(Constants.VERSION, it.x + offset, it.y + it.height * 0.5f, 5.1f * scale, MD3Theme.TEXT_MUTED)
            }
            addChevronTriangle(parts.last().x + 6f * scale, it.y + it.height / 2, 3f * scale, arrow, MD3Theme.TEXT_MUTED)
        })
        if (open && area.height > header.height) {
            val body = ComposeLayout.box(area, area.width, area.height - header.height, Alignment.BottomStart)
            PlaceRows(body.inset(4f * scale), rows)
        }
    }
}

@Composable
@NonRestartableComposable
internal fun Rows.shortcuts(panels: List<DropdownPanel>, reaction: CompanionState) {
    val targets = panels.drop(1)
    val entries = targets + listOf(null)
    entries.chunked(4).forEachIndexed { index, group ->
        item("shortcuts-$index", 35f) { area ->
            val track = ComposeLayout.box(area, area.width, 30f * scale, Alignment.Center)
            val unit = minOf(scale, track.width / 141f)
            val slots = ComposeLayout.row(track, List(4) { 30f * unit }, 7f * unit, Alignment.CenterHorizontally)
                .map { ComposeLayout.box(it, it.width, it.width, Alignment.Center) }
            group.forEachIndexed { i, target ->
                val active = target?.isVisible ?: targets.any { it.isVisible }
                val hovered = LocalScene.current.pointer in slots[i]
                val label = target?.title ?: Tr.Gui.DROPDOWN_COLLAPSE_ALL.getTranslatedName()
                Element(slots[i], Events(press = { _, _ ->
                    if (target == null) targets.forEach { it.isVisible = false; it.isOpened = false }
                    else { target.isVisible = !target.isVisible; target.isOpened = false }
                    reaction.show(if (target?.isVisible == true) "00" else "04")
                }), {
                    fill(it, if (active || hovered) MD3Theme.PRIMARY_CONTAINER else MD3Theme.SURFACE_CONTAINER_HIGH)
                    caption(it, target?.icon ?: IconChars.CLOSE, 10.3f * scale,
                        if (active) MD3Theme.ON_PRIMARY_CONTAINER else MD3Theme.TEXT_PRIMARY, icon = true)
                })
                if (hovered) Element(area, paint = {
                    caption(it, label, 4.5f * scale, MD3Theme.TEXT_MUTED, Alignment.BottomCenter)
                })
            }
        }
    }
}

@Composable
@NonRestartableComposable
internal fun Rows.dropdownModules(modules: List<Module>, reaction: CompanionState) {
    for (module in modules) key(module) {
        var expanded by remember { mutableStateOf(false) }
        val enabled = observe { module.isEnabled }
        val favorite = observe { module.isFavorite }
        val hidden = observe { module.isHidden }
        val name = observe { module.translatedName }
        item(module) { area ->
            val hover = LocalScene.current.pointer in area
            val highlight = motion(if (hover) 1f else 0f, 120)
            val active = motion(if (enabled) 1f else 0f, 180)
            val background = MD3Theme.lerp(MD3Theme.SURFACE_CONTAINER, MD3Theme.PRIMARY_CONTAINER, active)
            val ink = if (enabled) MD3Theme.ON_PRIMARY_CONTAINER else MD3Theme.TEXT_SECONDARY
            val star = if (hover || favorite) 10f * scale else 0f
            val eye = if (hover || hidden) 11f * scale else 0f
            val bind = minOf(34f * scale, area.width * 0.31f)
            val widths = listOf((area.width - star - eye - bind).coerceAtLeast(0f), star, eye, bind)
            val parts = ComposeLayout.row(area, widths, 0f)
            Element(area, Events(press = { _, button ->
                when (button) {
                    0 -> { module.toggle(); reaction.show(if (module.isEnabled) "07" else "08") }
                    1 -> { expanded = !expanded; reaction.show(if (expanded) "00" else "04") }
                }
            }), {
                fill(it, MD3Theme.lerp(background, MD3Theme.SURFACE_CONTAINER_HIGH, highlight * 0.6f), 3f)
                addRect(it.x, it.bottom() - 0.5f, it.width, 0.5f, MD3Theme.withAlpha(MD3Theme.OUTLINE, 24))
            }) {
                Element(parts[0], paint = { label(it, name, ink, 7.4f * scale) })
                if (star > 0f) Element(parts[1], Events(press = { _, _ -> module.isFavorite = !favorite }), {
                    caption(it, IconChars.STAR, 7f * scale, if (favorite) MD3Theme.PRIMARY else MD3Theme.TEXT_MUTED, icon = true)
                })
                if (eye > 0f) Element(parts[2], Events(press = { _, _ ->
                    module.isHidden = !hidden
                    reaction.show("05")
                }), { caption(it, IconChars.VISIBILITY, 7f * scale, ink, icon = true) })
                Binding(ComposeLayout.box(parts[3], bind, 14f * scale, Alignment.Center),
                    observe { module.keyBind }, 4.8f * scale, toggleMode = {
                        module.bindMode = if (module.bindMode == Module.BindMode.Hold) Module.BindMode.Toggle else Module.BindMode.Hold
                    }) { module.keyBind = it; reaction.show("11") }
            }
        }
        if (expanded) dropdownSettings(module)
    }
}
