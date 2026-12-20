package com.github.epsilon.gui.dropdown

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import com.github.epsilon.Constants
import com.github.epsilon.elements.HudModule
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.modules.Module
import com.mojang.blaze3d.platform.InputConstants
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr

private val DropdownPanel.padding
    get() = when {
        isModuleList -> 2f
        id == "main" -> 5f
        else -> 6f
    }

private val DropdownPanel.topPadding get() = if (isModuleList || id == "main") 0f else padding

internal fun Rows.dropdownHeight(panel: DropdownPanel, limit: Float, progress: Float): Float {
    val header = DropdownTheme.PANEL_HEADER_HEIGHT * scale
    if (progress <= 0f || entries.isEmpty()) return header
    val frame = header + (panel.topPadding + DropdownTheme.PANEL_BOTTOM_PADDING) * scale
    val full = minOf(frame + height(), limit).coerceAtLeast(header)
    return header + (full - header) * progress
}

@Composable
internal fun DropdownCard(
    area: Bounds,
    panel: DropdownPanel,
    rows: Rows,
    query: String,
    events: Events,
    openProgress: Float
) {
    val scale = rows.scale
    val header = ComposeLayout.box(area, area.width, DropdownTheme.PANEL_HEADER_HEIGHT * scale, Alignment.TopStart)
    val title = panel.title
    val icon = if (panel.isModuleList) panel.icon else null
    val arrow = openProgress
    val radius = DropdownTheme.PANEL_RADIUS * scale
    val blur = DropdownTheme.PANEL_SHADOW_BLUR * scale
    Element(area.inset(-blur), paint = {
        addShadow(area.x, area.y, area.width, area.height, radius, blur, DropdownTheme.panelShadow())
    })
    Element(area, Events(press = { _, _ -> }, scroll = {}), { fill(it, DropdownTheme.panelBackground(), radius) }) {
        Element(header, events, {
            val leading = (if (icon == null) 10f else 24f) * scale
            val trailing = 20f * scale
            val (symbol, label, toggle) = ComposeLayout.row(
                it,
                listOf(leading, it.width - leading - trailing, trailing),
                0f
            )
            if (icon != null) caption(
                symbol,
                icon,
                DropdownTheme.HEADER_ICON_SCALE * scale,
                MD3Theme.TEXT_PRIMARY,
                icon = true
            )
            val size = DropdownTheme.HEADER_TEXT_SCALE * scale
            dropdownText(label, title, size, MD3Theme.TEXT_PRIMARY)
            if (panel.id == "main") {
                val available = label.width - textMetrics.getWidth(title, size) - 3f * scale
                val version = ComposeLayout.box(label, available, label.height * 0.45f, Alignment.CenterEnd)
                dropdownText(version, Constants.VERSION, 5.1f * scale, MD3Theme.TEXT_MUTED, Alignment.BottomStart)
            }
            addChevronTriangle(
                toggle.x + toggle.width / 2,
                it.y + it.height / 2,
                3f * scale,
                arrow,
                MD3Theme.TEXT_MUTED
            )
        })
        if (openProgress > 0f && area.height > header.height) {
            val padding = panel.padding * scale
            val slot = ComposeLayout.box(area, area.width, area.height - header.height, Alignment.BottomStart)
            val content = ComposeLayout.box(
                slot.padSides(padding), slot.width,
                slot.height - panel.topPadding * scale, Alignment.BottomStart
            )
            val body = ComposeLayout.box(
                content, content.width,
                content.height - DropdownTheme.PANEL_BOTTOM_PADDING * scale, Alignment.TopStart
            )
            PlaceRows(
                body, rows, scrollbarSpace = 0f, scrollKey = if (panel.category != null) query else null,
                scrollDuration = 160L, scrollStep = DropdownTheme.SCROLL_SPEED
            )
        }
    }
}

@Composable
@NonRestartableComposable
internal fun Rows.mainDivider(id: String) {
    val isTop = id == "top"
    item("divider-$id", if (isTop) 4.7f else 1f) { area ->
        Element(area.padSides(2f * scale), paint = {
            val line = ComposeLayout.box(
                it, it.width, 0.7f * scale,
                if (isTop) Alignment.TopStart else Alignment.Center
            )
            fill(line, MD3Theme.withAlpha(MD3Theme.OUTLINE, 55), 0f)
        })
    }
}

@Composable
@NonRestartableComposable
internal fun Rows.shortcuts(panels: List<DropdownPanel>, reaction: CompanionState) {
    val targets = panels.drop(1)
    (targets + listOf(null)).chunked(4).forEachIndexed { index, group ->
        item("shortcuts-$index", 34f) { area ->
            val unit = minOf(scale, area.width / 141f)
            val slots =
                ComposeLayout.row(area, List(group.size) { 30f * unit }, 7f * unit, Alignment.CenterHorizontally)
            group.forEachIndexed { i, target ->
                val slot = slots[i]
                val tile = ComposeLayout.box(slot, slot.width, slot.width, Alignment.TopCenter)
                val active = target?.isVisible == true
                val hovered = pointerPosition() in tile
                val label = target?.title ?: Tr.Gui.DROPDOWN_COLLAPSE_ALL.getTranslatedName()
                val bg = MD3Theme.lerp(
                    if (active) MD3Theme.PRIMARY_CONTAINER else MD3Theme.SURFACE_CONTAINER_HIGH,
                    MD3Theme.PRIMARY_CONTAINER,
                    if (hovered) 0.5f else 0f
                )
                Element(tile, Events(press = { _, _ ->
                    if (target == null) targets.forEach { it.isVisible = false; it.isOpened = false }
                    else {
                        target.isVisible = !target.isVisible; target.isOpened = false
                    }
                    reaction.show(if (target?.isVisible == true) "00" else "04")
                }), {
                    fill(it, bg, DropdownTheme.BUTTON_RADIUS * unit)
                    caption(
                        it, target?.icon ?: IconChars.CLOSE, 10.3f * unit,
                        if (active) MD3Theme.ON_PRIMARY_CONTAINER else MD3Theme.TEXT_PRIMARY, icon = true
                    )
                })
                if (hovered) {
                    val hint =
                        Bounds(slot.x - 10f * scale, tile.bottom() + 1f * scale, slot.width + 20f * scale, 6f * scale)
                    Element(
                        hint,
                        paint = { dropdownText(it, label, 4.5f * scale, MD3Theme.TEXT_MUTED, Alignment.TopCenter) })
                }
            }
        }
    }
}

@Composable
@NonRestartableComposable
internal fun Rows.dropdownModules(panel: DropdownPanel, modules: List<Module>, reaction: CompanionState) {
    val expanded = panel.expandedModules
    for (module in modules) key(module) {
        item(module) { area ->
            ModuleRow(area, module, scale, reaction) {
                reaction.show(if (panel.toggleModule(module)) "00" else "04")
            }
        }
        val progress = expansion(module in expanded, DropdownTheme.ANIM_EXPAND)
        if (progress > 0f) {
            val children = Rows(scale, spacing, DropdownTheme.SETTING_HEIGHT)
            children.dropdownSettings(module)
            reveal(children, progress)
        }
    }
}

@Composable
private fun ModuleRow(area: Bounds, module: Module, scale: Float, reaction: CompanionState, expand: () -> Unit) {
    val enabled = observe { module.isEnabled }
    val favorite = observe { module.isFavorite }
    val hidden = observe { module.isHidden }
    val name = observe { module.translatedName }
    val pointer = pointerPosition()
    val hover = pointer in area
    val highlight = motion(if (hover) 1f else 0f, DropdownTheme.ANIM_HOVER)
    val target = if (enabled) 1f else 0f
    val active = motion(target, DropdownTheme.ANIM_TOGGLE, start = target)
    val reveal = motion(if (hover || favorite) 1f else 0f, DropdownTheme.ANIM_HOVER, start = if (favorite) 1f else 0f)
    val content = area.padSides((DropdownTheme.MODULE_PADDING_X - 2f) * scale)
    val favoriteTarget = if (favorite) 1f else 0f
    val favoriteProgress = motion(favoriteTarget, DropdownTheme.ANIM_HOVER, start = favoriteTarget)
    val nameShift = 11f * scale * reveal
    val eye = if (hover || !hidden) 16f * scale else 0f
    val bind = minOf(DropdownTheme.KEYBIND_WIDTH * scale, content.width * 0.32f)
    val title = (content.width - nameShift - eye - bind).coerceAtLeast(0f)
    val parts = ComposeLayout.row(content, listOf(nameShift, title, eye, bind), 0f)
    val starSize = 13f * scale
    val starBase =
        ComposeLayout.box(area.copy(x = area.x + 2f * scale, width = starSize), starSize, starSize, Alignment.Center)
    val starBox = starBase.copy(x = starBase.x - (1f - reveal) * 4f * scale)
    val starHover = motion(if (reveal > 0.01f && pointer in starBase) 1f else 0f, DropdownTheme.ANIM_HOVER)
    val ink = MD3Theme.lerp(DropdownTheme.moduleTextDisabled(highlight), DropdownTheme.moduleTextEnabled(), active)
    val titleBox = parts[1].copy(width = (parts[1].width - 2f * scale).coerceAtLeast(0f))
    Element(area, moduleRowEvents(expand) {
        module.toggle()
        reaction.show(if (module.isEnabled) "07" else "08")
    }, {
        val bg = MD3Theme.lerp(DropdownTheme.moduleDisabled(highlight), DropdownTheme.moduleEnabled(highlight), active)
        addRowBackground(it.x, it.y, it.width, it.height, bg, DropdownTheme.moduleDivider(), 0.5f * scale, scale)
    }) {
        MarqueeText(titleBox, name, DropdownTheme.MODULE_TEXT_SCALE * scale, ink, scale)
        if (reveal > 0.01f) Element(
            starBox,
            Events(acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT }, press = { _, _ ->
                module.isFavorite = !favorite
            }),
            {
                if (starHover > 0.01f) {
                    fill(it, MD3Theme.stateLayer(MD3Theme.TERTIARY, starHover * reveal, 42), 4f * scale)
                }
                val unfavoritedColor = MD3Theme.lerp(
                    MD3Theme.lerp(MD3Theme.TEXT_MUTED, MD3Theme.ON_PRIMARY_CONTAINER, active * 0.45f),
                    MD3Theme.TERTIARY,
                    starHover * 0.65f
                )
                val baseColor = MD3Theme.lerp(unfavoritedColor, MD3Theme.TERTIARY, favoriteProgress)
                val alphaFactor = reveal * (0.55f + 0.45f * maxOf(favoriteProgress, starHover))
                val iconColor = MD3Theme.withAlpha(baseColor, (baseColor.alpha * alphaFactor).toInt().coerceIn(0, 255))
                caption(it, IconChars.STAR, (7.1f + starHover * 0.5f) * scale, iconColor, icon = true)
            })
        if (eye > 0f) Element(
            parts[2],
            Events(acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT }, press = { _, _ ->
                module.isHidden = !hidden
                reaction.show("05")
            }),
            {
                val icon = if (hidden) IconChars.VISIBILITY_OFF else IconChars.VISIBILITY
                caption(
                    it,
                    icon,
                    6.8f * scale,
                    if (pointer in it) MD3Theme.PRIMARY else MD3Theme.TEXT_SECONDARY,
                    icon = true
                )
            })
        val key = ComposeLayout.box(parts[3], bind, DropdownTheme.KEYBIND_HEIGHT * scale, Alignment.Center)
        val hold = observe { module.bindMode == Module.BindMode.Hold }
        DropdownBinding(
            key, observe { module.keyBind }, scale, active, hold,
            toggleMode = { module.bindMode = if (hold) Module.BindMode.Toggle else Module.BindMode.Hold },
            clearOnEscape = module !is HudModule,
        ) {
            module.keyBind = it
            reaction.show("11")
        }
    }
}

internal fun moduleRowEvents(expand: () -> Unit, toggle: () -> Unit) = Events(press = { _, button ->
    when (button) {
        InputConstants.MOUSE_BUTTON_LEFT -> toggle()
        InputConstants.MOUSE_BUTTON_RIGHT -> expand()
    }
})

@Composable
private fun MarqueeText(area: Bounds, text: String, size: Float, color: java.awt.Color, scale: Float) {
    if (text.isEmpty() || area.width <= 0f) return
    val textWidth = textMetrics.getWidth(text, size)
    val overflow = (textWidth - area.width).coerceAtLeast(0f)
    val hasOverflow = overflow > 0.5f * scale
    var offset by remember(text, hasOverflow) { mutableFloatStateOf(0f) }
    if (hasOverflow) {
        LaunchedEffect(text, overflow, scale) {
            val pauseNs = 800_000_000L
            val speed = (22f * scale).coerceAtLeast(1f)
            val scrollNs = ((overflow / speed) * 1_000_000_000L).toLong().coerceAtLeast(400_000_000L)
            val halfCycleNs = pauseNs + scrollNs
            val cycleNs = halfCycleNs * 2L
            val origin = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                val elapsed = (now - origin) % cycleNs
                val t = when {
                    elapsed < pauseNs -> 0f
                    elapsed < halfCycleNs -> (elapsed - pauseNs).toFloat() / scrollNs
                    elapsed < halfCycleNs + pauseNs -> 1f
                    else -> 1f - (elapsed - halfCycleNs - pauseNs).toFloat() / scrollNs
                }
                val smooth = 0.5f - 0.5f * kotlin.math.cos(Math.PI * t).toFloat()
                offset = overflow * smooth
            }
        }
    }
    Element(area, paint = {
        if (hasOverflow) {
            caption(it.copy(x = it.x - offset, width = textWidth + 2f), text, size, color, Alignment.CenterStart)
        } else {
            caption(it, text, size, color, Alignment.CenterStart)
        }
    })
}
