package com.github.epsilon.gui.dropdown

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.epsilon.Constants
import com.github.epsilon.elements.HudModule
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.graphics.text.StaticFontLoader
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
    modifier: Modifier = Modifier,
    panel: DropdownPanel,
    rows: Rows,
    query: String,
    events: Events,
    openProgress: Float
) {
    val scale = rows.scale
    val header = Modifier
        .fillMaxWidth()
        .height((DropdownTheme.PANEL_HEADER_HEIGHT * scale).dp)
    val title = observe { panel.title }
    val icon = if (panel.isModuleList) panel.icon else null
    val arrow = openProgress
    val radius = DropdownTheme.PANEL_RADIUS * scale
    val blur = DropdownTheme.PANEL_SHADOW_BLUR * scale
    Box(modifier = modifier) {
        Shadow(
            modifier = Modifier.fillMaxSize(),
            color = DropdownTheme.panelShadow(),
            radius = radius.dp,
            blur = blur.dp
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .events(Events(press = { _, _ -> }, scroll = {}))
                .background(DropdownTheme.panelBackground(), radius.dp)
                .clipToBounds()
        ) {
            Row(modifier = header.events(events)) {
                if (panel.id == "main") Spacer(modifier = Modifier.width((8f * scale).dp))
                else if (icon == null) Spacer(modifier = Modifier.width((10f * scale).dp))
                else Icon(
                    modifier = Modifier
                        .width((24f * scale).dp)
                        .fillMaxHeight(),
                    glyph = icon,
                    size = DropdownTheme.HEADER_ICON_SCALE * scale,
                    color = MD3Theme.TEXT_PRIMARY
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clipToBounds()
                ) {
                    val size = DropdownTheme.HEADER_TEXT_SCALE * scale
                    if (panel.id == "main") {
                        val brand = rememberHoverState()
                        val hover = motion(if (brand.hovered) 1f else 0f, DropdownTheme.ANIM_HOVER)
                        Text(
                            modifier = Modifier.align(Alignment.CenterStart)
                                .height((16f * scale).dp)
                                .hoverable(brand)
                                .onPlaced { panel.titleBounds = it }
                                .background(MD3Theme.hoverLayer(MD3Theme.ON_SURFACE, hover), (4f * scale).dp),
                            text = title,
                            size = size,
                            color = MD3Theme.TEXT_PRIMARY,
                            fontLoader = StaticFontLoader.DEFAULT_BOLD,
                            horizontalInset = (2f * scale).dp,
                            alignment = Alignment.CenterStart
                        )
                        val leading = observe {
                            textMetrics.getWidth(title, size, StaticFontLoader.DEFAULT_BOLD)
                        } + 5f * scale
                        Text(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .widthAtMost(Dp.Infinity, 1f, outside = (-leading).dp)
                                .fillMaxHeight(0.45f),
                            text = Constants.VERSION,
                            size = 5.1f * scale,
                            color = MD3Theme.TEXT_MUTED,
                            alignment = Alignment.BottomStart,
                            ellipsis = true
                        )
                    } else Text(
                        modifier = Modifier.fillMaxSize(),
                        text = title,
                        size = size,
                        color = MD3Theme.TEXT_PRIMARY,
                        fontLoader = StaticFontLoader.DEFAULT_BOLD,
                        alignment = Alignment.CenterStart,
                        ellipsis = true
                    )
                }
                Chevron(
                    modifier = Modifier
                        .width((20f * scale).dp)
                        .fillMaxHeight(),
                    size = (3f * scale).dp,
                    progress = arrow,
                    color = MD3Theme.TEXT_MUTED
                )
            }
            if (openProgress > 0f) {
                val padding = (panel.padding * scale).dp
                PlaceRows(
                    modifier = Modifier
                        .weight(1f)
                        .padding(
                            padding, (panel.topPadding * scale).dp, padding,
                            (DropdownTheme.PANEL_BOTTOM_PADDING * scale).dp
                        ),
                    rows = rows,
                    scrollbarSpace = 0f,
                    scrollKey = if (panel.group != null) query else null,
                    scrollDuration = 160L,
                    scrollStep = DropdownTheme.SCROLL_SPEED
                )
            }
        }
    }
}

@Composable
@NonRestartableComposable
internal fun Rows.MainDivider(id: String) {
    val isTop = id == "top"
    item("divider-$id", if (isTop) 4.7f else 1f) { area ->
        HorizontalDivider(
            modifier = area.padding(horizontal = (2f * scale).dp),
            color = MD3Theme.withAlpha(MD3Theme.OUTLINE, 55),
            thickness = (0.7f * scale).dp,
            alignment = if (isTop) Alignment.TopStart else Alignment.Center
        )
    }
}

@Composable
@NonRestartableComposable
internal fun Rows.Shortcuts(panels: List<DropdownPanel>, reaction: CompanionState) {
    val targets = panels.drop(1)
    (targets + listOf(null)).chunked(4).forEachIndexed { index, group ->
        item("shortcuts-$index", 34f) { area ->
            val width = remember { WidthState() }
            val unit = minOf(scale, width.width / 141f)
            Row(
                modifier = area.then(width.modifier),
                horizontalArrangement = Arrangement.spacedBy((7f * unit).dp, Alignment.CenterHorizontally)
            ) {
                for (target in group) {
                    val tile = Modifier.size((30f * unit).dp)
                    val active = target?.isVisible == true
                    val interaction = rememberHoverState()
                    val hovered = interaction.hovered
                    val label = observe { target?.title ?: Tr.Gui.DROPDOWN_COLLAPSE_ALL.getTranslatedName() }
                    val bg = MD3Theme.lerp(
                        if (active) MD3Theme.PRIMARY_CONTAINER else MD3Theme.SURFACE_CONTAINER_HIGH,
                        MD3Theme.PRIMARY_CONTAINER,
                        if (hovered) 0.5f else 0f
                    )
                    Box(modifier = tile) {
                        Icon(
                            modifier = Modifier
                                .fillMaxSize()
                                .hoverable(interaction)
                                .events(Events(press = { _, _ ->
                                    if (target == null) targets.forEach { it.isVisible = false; it.isOpened = false }
                                    else {
                                        target.isVisible = !target.isVisible; target.isOpened = false
                                    }
                                    reaction.show(if (target?.isVisible == true) "00" else "04")
                                }))
                                .background(bg, (DropdownTheme.BUTTON_RADIUS * unit).dp),
                            glyph = target?.icon ?: IconChars.CLOSE,
                            size = 10.3f * unit,
                            color = if (active) MD3Theme.ON_PRIMARY_CONTAINER else MD3Theme.TEXT_PRIMARY
                        )
                        if (hovered) {
                            Text(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height((6f * scale).dp)
                                    .offset(y = (30f * unit + scale).dp)
                                    .outset((10f * scale).dp)
                                    .padding(vertical = (10f * scale).dp),
                                text = label,
                                size = 4.5f * scale,
                                color = MD3Theme.TEXT_MUTED,
                                alignment = Alignment.TopCenter,
                                ellipsis = true
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
@NonRestartableComposable
internal fun Rows.DropdownModules(panel: DropdownPanel, modules: List<Module>, reaction: CompanionState) {
    val expanded = panel.expandedModules
    for (module in modules) key(module) {
        item(module) { area ->
            ModuleRow(
                modifier = area,
                module = module,
                scale = scale,
                reaction = reaction
            ) {
                reaction.show(if (panel.toggleModule(module)) "00" else "04")
            }
        }
        val progress = expansion(module in expanded, DropdownTheme.ANIM_EXPAND)
        if (progress > 0f) {
            val children = Rows(scale, spacing, DropdownTheme.SETTING_HEIGHT)
            children.DropdownSettings(module)
            reveal(children, progress)
        }
    }
}

@Composable
private fun ModuleRow(
    modifier: Modifier = Modifier,
    module: Module,
    scale: Float,
    reaction: CompanionState,
    expand: () -> Unit
) {
    val enabled = observe { module.isEnabled }
    val favorite = observe { module.isFavorite }
    val hidden = observe { module.isHidden }
    val name = observe { module.translatedName }
    val interaction = rememberHoverState()
    val hover = interaction.hovered
    val highlight = motion(if (hover) 1f else 0f, DropdownTheme.ANIM_HOVER)
    val target = if (enabled) 1f else 0f
    val active = motion(target, DropdownTheme.ANIM_TOGGLE, start = target)
    val reveal = motion(if (hover || favorite) 1f else 0f, DropdownTheme.ANIM_HOVER, start = if (favorite) 1f else 0f)
    val favoriteTarget = if (favorite) 1f else 0f
    val favoriteProgress = motion(favoriteTarget, DropdownTheme.ANIM_HOVER, start = favoriteTarget)
    val nameShift = 11f * scale * reveal
    val eye = if (hover || !hidden) 16f * scale else 0f
    val starSize = 13f * scale
    val star = rememberHoverState()
    val starHover = motion(if (reveal > 0.01f && star.hovered) 1f else 0f, DropdownTheme.ANIM_HOVER)
    val ink = MD3Theme.lerp(DropdownTheme.moduleTextDisabled(highlight), DropdownTheme.moduleTextEnabled(), active)
    Box(
        modifier = modifier
            .hoverable(interaction)
            .clipToBounds()
            .events(moduleRowEvents(expand) {
                module.toggle()
                reaction.show(if (module.isEnabled) "07" else "08")
            })
            .drawBehind {
                val bg = MD3Theme.lerp(
                    DropdownTheme.moduleDisabled(highlight),
                    DropdownTheme.moduleEnabled(highlight),
                    active
                )
                addRowBackground(
                    it.x,
                    it.y,
                    it.width,
                    it.height,
                    bg,
                    DropdownTheme.moduleDivider(),
                    0.5f * scale,
                    scale
                )
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = ((DropdownTheme.MODULE_PADDING_X - 2f) * scale).dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Spacer(modifier = Modifier.width(nameShift.dp))
            MarqueeText(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(0.dp, 0.dp, (2f * scale).dp, 0.dp),
                text = name,
                size = DropdownTheme.MODULE_TEXT_SCALE * scale,
                color = ink,
                scale = scale
            )
            if (eye > 0f) {
                val visibility = rememberHoverState()
                Icon(
                    modifier = Modifier
                        .width(eye.dp)
                        .fillMaxHeight()
                        .hoverable(visibility)
                        .clickable {
                            module.isHidden = !hidden
                            reaction.show("05")
                        },
                    glyph = if (hidden) IconChars.VISIBILITY_OFF else IconChars.VISIBILITY,
                    size = 6.8f * scale,
                    color = if (visibility.hovered) MD3Theme.PRIMARY else MD3Theme.TEXT_SECONDARY
                )
            } else Spacer(modifier = Modifier.width(0.dp))
            val key = Modifier
                .widthAtMost((DropdownTheme.KEYBIND_WIDTH * scale).dp, 0.32f)
                .height((DropdownTheme.KEYBIND_HEIGHT * scale).dp)
            val hold = observe { module.bindMode == Module.BindMode.Hold }
            DropdownBinding(
                modifier = key,
                code = observe { module.keyBind },
                scale = scale,
                active = active,
                hold = hold,
                toggleMode = { module.bindMode = if (hold) Module.BindMode.Toggle else Module.BindMode.Hold },
                clearOnEscape = module !is HudModule,
            ) {
                module.keyBind = it
                reaction.show("11")
            }
        }
        if (reveal > 0.01f) {
            val background = if (starHover > 0.01f) Modifier.background(
                MD3Theme.stateLayer(MD3Theme.TERTIARY, starHover * reveal, 42), (4f * scale).dp
            ) else Modifier
            val unfavoritedColor = MD3Theme.lerp(
                MD3Theme.lerp(MD3Theme.TEXT_MUTED, MD3Theme.ON_PRIMARY_CONTAINER, active * 0.45f),
                MD3Theme.TERTIARY,
                starHover * 0.65f
            )
            val baseColor = MD3Theme.lerp(unfavoritedColor, MD3Theme.TERTIARY, favoriteProgress)
            val alphaFactor = reveal * (0.55f + 0.45f * maxOf(favoriteProgress, starHover))
            Icon(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .size(starSize.dp)
                    .offset(x = (2f * scale).dp)
                    .hoverable(star)
                    .offset(x = (-(1f - reveal) * 4f * scale).dp)
                    .clickable { module.isFavorite = !favorite }
                    .then(background),
                glyph = IconChars.STAR,
                size = (7.1f + starHover * 0.5f) * scale,
                color = MD3Theme.withAlpha(baseColor, (baseColor.alpha * alphaFactor).toInt().coerceIn(0, 255))
            )
        }
    }
}

internal fun moduleRowEvents(expand: () -> Unit, toggle: () -> Unit) = Events(press = { _, button ->
    when (button) {
        InputConstants.MOUSE_BUTTON_LEFT -> toggle()
        InputConstants.MOUSE_BUTTON_RIGHT -> expand()
    }
})
