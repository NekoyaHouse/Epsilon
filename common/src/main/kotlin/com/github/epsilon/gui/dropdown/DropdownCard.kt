package com.github.epsilon.gui.dropdown

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
    val title = panel.title
    val icon = if (panel.isModuleList) panel.icon else null
    val arrow = openProgress
    val radius = DropdownTheme.PANEL_RADIUS * scale
    val blur = DropdownTheme.PANEL_SHADOW_BLUR * scale
    Box(modifier = modifier) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .outset(blur.dp)
        ) {
            val area = it.inset(blur)
            addShadow(area.x, area.y, area.width, area.height, radius, blur, DropdownTheme.panelShadow())
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .events(Events(press = { _, _ -> }, scroll = {}))
                .background(DropdownTheme.panelBackground(), radius.dp)
                .clipToBounds()
        ) {
            Row(modifier = header.events(events)) {
                val leading = (if (icon == null) 10f else 24f) * scale
                Canvas(
                    modifier = Modifier
                        .width(leading.dp)
                        .fillMaxHeight()
                ) {
                    if (icon != null) caption(
                        it, icon, DropdownTheme.HEADER_ICON_SCALE * scale,
                        MD3Theme.TEXT_PRIMARY, icon = true
                    )
                }
                Canvas(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) { label ->
                    val size = DropdownTheme.HEADER_TEXT_SCALE * scale
                    dropdownText(label, title, size, MD3Theme.TEXT_PRIMARY)
                    if (panel.id == "main") {
                        val available = label.width - textMetrics.getWidth(title, size) - 3f * scale
                        val version = ComposeLayout.box(label, available, label.height * 0.45f, Alignment.CenterEnd)
                        dropdownText(
                            version,
                            Constants.VERSION,
                            5.1f * scale,
                            MD3Theme.TEXT_MUTED,
                            Alignment.BottomStart
                        )
                    }
                }
                Canvas(
                    modifier = Modifier
                        .width((20f * scale).dp)
                        .fillMaxHeight()
                ) {
                    addChevronTriangle(
                        it.x + it.width / 2,
                        it.y + it.height / 2,
                        3f * scale,
                        arrow,
                        MD3Theme.TEXT_MUTED
                    )
                }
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
                    scrollKey = if (panel.category != null) query else null,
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
        Canvas(
            modifier = area.padding(horizontal = (2f * scale).dp),
            paint = {
                val line = ComposeLayout.box(
                    it, it.width, 0.7f * scale,
                    if (isTop) Alignment.TopStart else Alignment.Center
                )
                fill(line, MD3Theme.withAlpha(MD3Theme.OUTLINE, 55), 0f)
            }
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
                    val label = target?.title ?: Tr.Gui.DROPDOWN_COLLAPSE_ALL.getTranslatedName()
                    val bg = MD3Theme.lerp(
                        if (active) MD3Theme.PRIMARY_CONTAINER else MD3Theme.SURFACE_CONTAINER_HIGH,
                        MD3Theme.PRIMARY_CONTAINER,
                        if (hovered) 0.5f else 0f
                    )
                    Box(modifier = tile) {
                        Control(
                            modifier = Modifier
                                .fillMaxSize()
                                .hoverable(interaction),
                            events = Events(press = { _, _ ->
                                if (target == null) targets.forEach { it.isVisible = false; it.isOpened = false }
                                else {
                                    target.isVisible = !target.isVisible; target.isOpened = false
                                }
                                reaction.show(if (target?.isVisible == true) "00" else "04")
                            }),
                            paint = {
                                fill(it, bg, DropdownTheme.BUTTON_RADIUS * unit)
                                caption(
                                    it, target?.icon ?: IconChars.CLOSE, 10.3f * unit,
                                    if (active) MD3Theme.ON_PRIMARY_CONTAINER else MD3Theme.TEXT_PRIMARY, icon = true
                                )
                            }
                        )
                        if (hovered) {
                            Canvas(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height((6f * scale).dp)
                                    .offset(y = (30f * unit + scale).dp)
                                    .outset((10f * scale).dp)
                            ) {
                                dropdownText(
                                    it.copy(y = it.y + 10f * scale, height = 6f * scale), label, 4.5f * scale,
                                    MD3Theme.TEXT_MUTED, Alignment.TopCenter
                                )
                            }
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
    val pointer = pointerPosition()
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
            if (eye > 0f) Control(
                modifier = Modifier.width(eye.dp),
                events = Events(acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT }, press = { _, _ ->
                    module.isHidden = !hidden
                    reaction.show("05")
                }),
                paint = {
                    val icon = if (hidden) IconChars.VISIBILITY_OFF else IconChars.VISIBILITY
                    caption(
                        it,
                        icon,
                        6.8f * scale,
                        if (pointer in it) MD3Theme.PRIMARY else MD3Theme.TEXT_SECONDARY,
                        icon = true
                    )
                }
            )
            else Spacer(modifier = Modifier.width(0.dp))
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
        if (reveal > 0.01f) Control(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .size(starSize.dp)
                .offset(x = (2f * scale).dp)
                .hoverable(star)
                .offset(x = (-(1f - reveal) * 4f * scale).dp),
            events = Events(acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT }, press = { _, _ ->
                module.isFavorite = !favorite
            }),
            paint = {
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
            }
        )
    }
}

internal fun moduleRowEvents(expand: () -> Unit, toggle: () -> Unit) = Events(press = { _, button ->
    when (button) {
        InputConstants.MOUSE_BUTTON_LEFT -> toggle()
        InputConstants.MOUSE_BUTTON_RIGHT -> expand()
    }
})

@Composable
private fun MarqueeText(
    modifier: Modifier = Modifier,
    text: String,
    size: Float,
    color: java.awt.Color,
    scale: Float
) {
    val width = remember { WidthState() }
    val textWidth = textMetrics.getWidth(text, size)
    val overflow = (textWidth - width.width).coerceAtLeast(0f)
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
    Canvas(
        modifier = modifier.then(width.modifier),
        paint = {
            if (hasOverflow) {
                caption(it.copy(x = it.x - offset, width = textWidth + 2f), text, size, color, Alignment.CenterStart)
            } else {
                caption(it, text, size, color, Alignment.CenterStart)
            }
        }
    )
}
