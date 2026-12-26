package com.github.epsilon.gui.dropdown

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.elements.HudModule
import com.github.epsilon.graphics.text.IconMapping
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.modules.Module
import com.mojang.blaze3d.platform.InputConstants
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr

private val DropdownPanel.padding get() = if (isModuleList) 2f else 5f
private val DropdownPanel.headerHeight
    get() = if (id == "hud") DropdownTheme.HUD_HEADER_HEIGHT else DropdownTheme.PANEL_HEADER_HEIGHT
private val DropdownPanel.topPadding get() = if (id == "hud") 0f else DropdownTheme.PANEL_TOP_PADDING

internal fun Rows.dropdownHeight(
    panel: DropdownPanel,
    limit: Float,
    progress: Float,
    contentReveal: Float = 1f,
): Float {
    val header = panel.headerHeight * scale
    val reveal = contentReveal.coerceIn(0f, 1f)
    if (progress <= 0f || (entries.isEmpty() && panel.page == null && reveal <= 0.001f)) return header
    val divider = if (panel.id == "hud") 0f else DropdownTheme.DIVIDER_THICKNESS
    // 返回行固定在滚动区外，收藏为空时也要留出返回主面板的空间。
    val back = if (panel.page == null) 0f else DropdownTheme.PAGE_HEADER_HEIGHT
    val chrome = (divider + panel.topPadding + DropdownTheme.PANEL_BOTTOM_PADDING) * scale * reveal
    val frame = header + back * scale + chrome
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
    openProgress: Float,
    searchMatch: Float = 0f,
    titleMatch: Float = 0f,
) {
    val scale = rows.scale
    val header = Modifier
        .fillMaxWidth()
        .height((panel.headerHeight * scale).dp)
    val title = observe { panel.title }
    val icon = panel.icon
    val radius = DropdownTheme.PANEL_RADIUS * scale
    val blur = DropdownTheme.PANEL_SHADOW_BLUR * scale
    val cardHover = rememberHoverState()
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
                .hoverable(cardHover)
                .events(Events(press = { _, _ -> }, scroll = {}))
                .background(DropdownTheme.panelBackground(), radius.dp)
                .then(
                    if (searchMatch > 0.01f) Modifier.border(
                        (0.8f * scale).dp,
                        MD3Theme.withAlpha(MD3Theme.PRIMARY, (115 * searchMatch).toInt()),
                        radius.dp
                    ) else Modifier
                )
                .clipToBounds()
        ) {
            Row(modifier = header.events(events)) {
                if (icon == null) Spacer(modifier = Modifier.width((10f * scale).dp))
                else Icon(
                    modifier = Modifier
                        .width((24f * scale).dp)
                        .fillMaxHeight(),
                    glyph = icon,
                    size = (if (panel.id == "main") 13f else DropdownTheme.HEADER_ICON_SCALE) * scale,
                    color = if (panel.id == "hud") MD3Theme.TEXT_PRIMARY else MD3Theme.PRIMARY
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
                    } else Text(
                        modifier = Modifier.fillMaxSize(),
                        text = title,
                        size = size,
                        color = MD3Theme.lerp(MD3Theme.TEXT_PRIMARY, MD3Theme.PRIMARY, titleMatch),
                        fontLoader = StaticFontLoader.DEFAULT_BOLD,
                        alignment = Alignment.CenterStart,
                        ellipsis = true
                    )
                }
                val arrow = Modifier.width((20f * scale).dp).fillMaxHeight()
                if (panel.id == "hud") {
                    Chevron(
                        modifier = arrow,
                        size = (3f * scale).dp,
                        progress = openProgress,
                        color = MD3Theme.TEXT_MUTED
                    )
                } else {
                    Icon(
                        modifier = arrow,
                        glyph = if (panel.isOpened) IconMapping.EXPAND_MORE else IconMapping.CHEVRON_RIGHT,
                        size = 10f * scale,
                        color = MD3Theme.ON_SURFACE_VARIANT
                    )
                }
            }
            if (openProgress > 0f) {
                if (panel.id != "hud") {
                    HorizontalDivider(
                        modifier = Modifier
                            .offset(y = (DropdownTheme.DIVIDER_OFFSET * scale).dp)
                            .padding(horizontal = (DropdownTheme.DIVIDER_INSET * scale).dp),
                        color = MD3Theme.OUTLINE_VARIANT,
                        thickness = (DropdownTheme.DIVIDER_THICKNESS * scale).dp
                    )
                }
                val page = panel.page
                if (page != null) {
                    PageHeader(page, rows) { panel.page = null }
                }
                PlaceRows(
                    modifier = Modifier
                        .weight(1f)
                        .padding(
                            0.dp, (panel.topPadding * scale).dp, 0.dp,
                            (DropdownTheme.PANEL_BOTTOM_PADDING * scale).dp
                        ),
                    rows = rows,
                    scrollbarSpace = 0f,
                    scrollKey = if (panel.group != null) query else page,
                    scrollDuration = 160L,
                    scrollStep = DropdownTheme.SCROLL_SPEED,
                    contentHorizontalPadding = panel.padding * scale,
                    overlayScrollbar = true,
                    scrollbarVisible = cardHover.hovered,
                    edgeFadeColor = DropdownTheme.panelBackground()
                )
            }
        }
    }
}

@Composable
private fun PageHeader(page: DropdownPage, rows: Rows, back: () -> Unit) {
    val scale = rows.scale
    val interaction = rememberHoverState()
    val hover = motion(if (interaction.hovered) 1f else 0f, DropdownTheme.ANIM_HOVER)
    Row(
        modifier = Modifier.fillMaxWidth()
            .height((DropdownTheme.PAGE_HEADER_HEIGHT * scale).dp)
            .padding(horizontal = (4f * scale).dp)
            .hoverable(interaction)
            .clickable(back)
            .background(MD3Theme.hoverLayer(MD3Theme.PRIMARY, hover), (6f * scale).dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            modifier = Modifier.width((16f * scale).dp).fillMaxHeight(),
            glyph = IconMapping.ARROW_BACK,
            size = 9f * scale,
            color = MD3Theme.PRIMARY
        )
        Text(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            text = observe { page.title },
            size = 7f * scale,
            color = MD3Theme.PRIMARY,
            alignment = Alignment.CenterStart,
            fontLoader = StaticFontLoader.DEFAULT_BOLD,
            ellipsis = true
        )
        if (page == DropdownPage.Favorites) {
            Text(
                text = rows.entries.count { it.id is Module }.toString(),
                size = 6f * scale,
                color = MD3Theme.ON_SURFACE_VARIANT,
                horizontalInset = (5f * scale).dp
            )
        }
    }
}

@Composable
@NonRestartableComposable
internal fun Rows.Shortcuts(panels: List<DropdownPanel>, open: (DropdownPage) -> Unit) {
    val categories = panels.filterNot { it.id == "main" }
    shortcutRow("categories") { unit ->
        for (panel in categories) {
            Shortcut(unit, requireNotNull(panel.icon), observe { panel.title }, panel.isVisible) {
                panel.isVisible = !panel.isVisible
                panel.isOpened = panel.isVisible
            }
        }
    }
    shortcutRow("utilities") { unit ->
        for (page in DropdownPage.entries) {
            Shortcut(unit, page.icon, observe { page.title }) { open(page) }
        }
        Shortcut(unit, IconMapping.CLOSE, observe { Tr.Gui.DROPDOWN_COLLAPSE_ALL.getTranslatedName() }) {
            for (panel in categories) {
                panel.isVisible = false
                panel.isOpened = false
            }
        }
    }
}

private fun Rows.shortcutRow(id: String, content: @Composable (Float) -> Unit) {
    item(id, 33f) { area ->
        val width = remember { WidthState() }
        val unit = minOf(scale, width.width / 124f)
        Row(
            modifier = area.then(width.modifier),
            horizontalArrangement = Arrangement.spacedBy((4f * unit).dp, Alignment.CenterHorizontally)
        ) {
            content(unit)
        }
    }
}

@Composable
private fun Shortcut(unit: Float, glyph: String, label: String, active: Boolean = false, click: () -> Unit) {
    val interaction = rememberHoverState()
    val content = if (active) MD3Theme.ON_PRIMARY_CONTAINER else MD3Theme.ON_SURFACE_VARIANT
    val bg = MD3Theme.hoverSurface(
        if (active) MD3Theme.PRIMARY_CONTAINER else MD3Theme.SURFACE_CONTAINER_HIGH,
        content, if (interaction.hovered) 1f else 0f
    )
    Box(modifier = Modifier.size((28f * unit).dp)) {
        Icon(
            modifier = Modifier.fillMaxSize()
                .hoverable(interaction)
                .clickable(click)
                .background(bg, (14f * unit).dp),
            glyph = glyph,
            size = 11.5f * unit,
            color = content
        )
        if (interaction.hovered) {
            Text(
                modifier = Modifier.fillMaxWidth()
                    .height((6f * unit).dp)
                    .offset(y = (29f * unit).dp)
                    .outset((10f * unit).dp)
                    .padding(vertical = (10f * unit).dp),
                text = label,
                size = 4.5f * unit,
                color = MD3Theme.TEXT_MUTED,
                alignment = Alignment.TopCenter,
                ellipsis = true
            )
        }
    }
}

@Composable
@NonRestartableComposable
internal fun Rows.DropdownModules(panel: DropdownPanel, modules: List<Module>, query: String = "") {
    val expanded = panel.expandedModules
    for (module in modules) key(module) {
        val matched = observe { module.matchesQuery(query) }
        val visibility = motion(
            if (matched) 1f else 0f,
            DropdownTheme.ANIM_SEARCH,
            start = if (matched) 1f else 0f,
            easing = Easing.EASE_OUT_CUBIC
        )
        if (visibility <= 0.001f) continue
        val progress = expansion(module in expanded, DropdownTheme.ANIM_EXPAND)
        if (module is HudModule) {
            item(module) { area ->
                ModuleRow(
                    modifier = area,
                    module = module,
                    expansion = progress,
                    scale = scale
                ) {
                    panel.toggleModule(module)
                }
            }
            if (progress > 0f) {
                val children = Rows(scale, spacing, DropdownTheme.SETTING_HEIGHT)
                children.DropdownSettings(module)
                reveal(children, progress)
            }
            continue
        }
        val children = if (progress > 0f) {
            Rows(scale, DropdownTheme.SETTING_GAP * scale, DropdownTheme.SETTING_HEIGHT)
        } else null
        if (children != null) {
            children.DropdownSettings(module)
            children.item("actions" to module, 20f) { area ->
                ModuleActions(area, module, scale)
            }
        }
        val collapsedInset = 0.5f * scale
        val expandedMarginY = DropdownTheme.MODULE_CARD_MARGIN_Y * scale
        val cardMarginY = collapsedInset + (expandedMarginY - collapsedInset) * progress
        val cardHeaderHeight = (DropdownTheme.MODULE_HEIGHT - 1f) * scale
        val bodyPaddingX = DropdownTheme.MODULE_CARD_INSET_X * scale
        val bodyPaddingY = DropdownTheme.MODULE_CARD_INSET_Y * scale
        val bodyHeight = if (children == null) 0f else children.height() + bodyPaddingY * 2f
        val totalHeight =
            DropdownTheme.MODULE_HEIGHT * scale + (bodyHeight + (expandedMarginY - collapsedInset) * 2f) * progress
        val animatedHeight = totalHeight * visibility
        // 保持 item.id 为 Module 以兼容收藏计数和稳定键，仅把说明气泡绑定在标题行避免设置项误触发。
        append(Rows.Item(module, animatedHeight) { area ->
            val description = observe { module.translatedDescription }
            val title = if (description != null) observe { module.translatedName } else null
            val cardRadius = DropdownTheme.moduleCardRadius(progress) * scale
            val content: @Composable (Modifier) -> Unit = { slot ->
                Column(
                    modifier = slot
                        .padding(horizontal = collapsedInset.dp, vertical = cardMarginY.dp)
                        .clipToBounds()
                        .drawBehind {
                            if (progress > 0.001f) {
                                fill(it, DropdownTheme.moduleCardBackground(progress), cardRadius)
                            }
                        }
                ) {
                    ModuleRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(cardHeaderHeight.dp)
                            .descriptionTooltip(module, description, title),
                        module = module,
                        expansion = progress,
                        scale = scale,
                        searchQuery = if (matched) query else ""
                    ) {
                        panel.toggleModule(module)
                    }
                    if (children != null) RowGroup(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(bodyPaddingX.dp, bodyPaddingY.dp),
                        rows = children
                    )
                }
            }
            if (visibility >= 0.999f) {
                content(area)
            } else {
                val parentEntrance = LocalEntrance.current
                val rowEntrance = parentEntrance.copy(
                    y = parentEntrance.y - (1f - visibility) * 4f * scale * parentEntrance.scale,
                    alpha = parentEntrance.alpha * visibility
                )
                Box(modifier = area.clipToBounds()) {
                    CompositionLocalProvider(LocalEntrance provides rowEntrance) {
                        content(Modifier.fillMaxWidth().requiredHeight(totalHeight.dp))
                    }
                }
            }
        })
    }
}

/** 收藏和列表可见性放在展开区，避免移入行时挤动模块名和绑键框。 */
@Composable
private fun ModuleActions(modifier: Modifier, module: Module, scale: Float) {
    val favorite = observe { module.isFavorite }
    val visible = observe { !module.isHidden }
    Row(
        modifier = modifier
            .padding(horizontal = (2f * scale).dp)
            .background(MD3Theme.SURFACE_CONTAINER, (DropdownTheme.MODULE_RADIUS * scale).dp)
            .padding((2f * scale).dp),
        horizontalArrangement = Arrangement.spacedBy((2f * scale).dp)
    ) {
        ModuleAction(
            modifier = Modifier.weight(1f),
            glyph = IconMapping.STAR,
            text = observe { Tr.Module.FAVORITE.getTranslatedName() },
            selected = favorite,
            scale = scale
        ) { module.isFavorite = !favorite }
        ModuleAction(
            modifier = Modifier.weight(1f),
            glyph = if (visible) IconMapping.VISIBILITY else IconMapping.VISIBILITY_OFF,
            text = observe { (if (visible) Tr.Module.VISIBLE else Tr.Module.HIDDEN).getTranslatedName() },
            selected = visible,
            scale = scale
        ) { module.isHidden = visible }
    }
}

@Composable
private fun ModuleAction(
    modifier: Modifier, glyph: String, text: String, selected: Boolean, scale: Float, click: () -> Unit,
) {
    val hover = rememberHoverState()
    val labelWidth = remember { WidthState() }
    val labelSize = 6f * scale
    val fittedLabelSize = if (labelWidth.width > 0f) {
        val naturalWidth = textMetrics.getWidth(text, labelSize)
        if (naturalWidth > labelWidth.width) {
            (labelSize * labelWidth.width / naturalWidth).coerceAtLeast(4.5f * scale)
        } else labelSize
    } else labelSize
    val progress = motion(if (hover.hovered) 1f else 0f, DropdownTheme.ANIM_HOVER)
    val ink = if (selected) MD3Theme.ON_SECONDARY_CONTAINER else MD3Theme.ON_SURFACE_VARIANT
    val surface = if (selected) MD3Theme.SECONDARY_CONTAINER else MD3Theme.SURFACE_CONTAINER
    Row(
        modifier = modifier.fillMaxHeight()
            .hoverable(hover)
            .clickable(click)
            .background(MD3Theme.hoverSurface(surface, ink, progress), (8f * scale).dp)
            .padding(horizontal = (3f * scale).dp),
        horizontalArrangement = Arrangement.spacedBy((2f * scale).dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(glyph, 8f * scale, ink)
        Text(
            modifier = Modifier.weight(1f).then(labelWidth.modifier),
            text = text,
            size = fittedLabelSize,
            color = ink,
            ellipsis = true
        )
    }
}

@Composable
private fun ModuleRow(
    modifier: Modifier = Modifier,
    module: Module,
    expansion: Float,
    scale: Float,
    searchQuery: String = "",
    expand: () -> Unit
) {
    val enabled = observe { module.isEnabled }
    val favorite = observe { module.isFavorite }
    val hud = module is HudModule
    val hidden = hud && observe { module.isHidden }
    val name = observe { module.translatedName }
    val searchHighlight = motion(
        if (searchQuery.isNotEmpty()) 1f else 0f,
        180L,
        start = if (searchQuery.isNotEmpty()) 1f else 0f,
        easing = Easing.EASE_OUT_CUBIC
    )
    val matchByInternalName = searchQuery.isNotEmpty() && name.indexOf(searchQuery, ignoreCase = true) < 0
    val interaction = rememberHoverState()
    val hover = interaction.hovered
    val highlight = motion(if (hover) 1f else 0f, DropdownTheme.ANIM_HOVER)
    val target = if (enabled) 1f else 0f
    val active = motion(target, DropdownTheme.ANIM_TOGGLE, start = target)
    val reveal =
        motion(if ((hud && hover) || favorite) 1f else 0f, DropdownTheme.ANIM_HOVER, start = if (favorite) 1f else 0f)
    val favoriteTarget = if (favorite) 1f else 0f
    val favoriteProgress = motion(favoriteTarget, DropdownTheme.ANIM_HOVER, start = favoriteTarget)
    val nameShift = 11f * scale * reveal
    val eye = if (hud && (hover || !hidden)) 16f * scale else 0f
    val starSize = 13f * scale
    val star = rememberHoverState()
    val starHover = motion(if (reveal > 0.01f && star.hovered) 1f else 0f, DropdownTheme.ANIM_HOVER)
    val ink = if (hud) {
        MD3Theme.lerp(DropdownTheme.moduleTextDisabled(highlight), DropdownTheme.moduleTextEnabled(), active)
    } else {
        val idle = MD3Theme.lerp(MD3Theme.ON_SURFACE, MD3Theme.PRIMARY, expansion)
        MD3Theme.lerp(idle, MD3Theme.ON_SECONDARY_CONTAINER, active)
    }
    Box(
        modifier = modifier
            .hoverable(interaction)
            .clipToBounds()
            .events(moduleRowEvents(expand) {
                module.toggle()
            })
            .drawBehind {
                if (hud) {
                    val bg = MD3Theme.lerp(
                        DropdownTheme.moduleDisabled(highlight), DropdownTheme.moduleEnabled(highlight), active
                    )
                    addRowBackground(
                        it.x, it.y, it.width, it.height, bg, DropdownTheme.moduleDivider(), 0.5f * scale, scale
                    )
                } else {
                    val radius = DropdownTheme.moduleCardRadius(expansion) * scale
                    if (expansion > 0.001f) {
                        // 外层卡片已绘制背景，展开态标题行仅叠加启用态或悬浮层，避免圆角边缘重复抗锯齿。
                        if (active >= 0.999f) {
                            fill(it, MD3Theme.hoverSurface(MD3Theme.SECONDARY_CONTAINER, ink, highlight), radius)
                        } else {
                            if (active > 0.001f) {
                                val enabled = MD3Theme.SECONDARY_CONTAINER
                                fill(it, MD3Theme.withAlpha(enabled, (enabled.alpha * active).toInt()), radius)
                            }
                            if (highlight > 0.001f) {
                                fill(it, MD3Theme.hoverLayer(ink, highlight), radius)
                            }
                        }
                    } else if (active > 0.001f || highlight > 0.001f) {
                        val surface = MD3Theme.lerp(MD3Theme.SURFACE_CONTAINER, MD3Theme.SECONDARY_CONTAINER, active)
                        fill(it, MD3Theme.hoverSurface(surface, ink, highlight), radius)
                    }
                    if (matchByInternalName && searchHighlight > 0.01f) {
                        val barH = it.height * 0.48f
                        fill(
                            Bounds(it.x + 1.5f * scale, it.y + (it.height - barH) * 0.5f, 1.5f * scale, barH),
                            MD3Theme.withAlpha(MD3Theme.PRIMARY, (210 * searchHighlight).toInt()),
                            0.75f * scale
                        )
                    }
                }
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
                scale = scale,
                fontLoader = if (enabled && !hud) StaticFontLoader.DEFAULT_BOLD else StaticFontLoader.DEFAULT_REGULAR,
                highlight = searchQuery,
                highlightAlpha = searchHighlight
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
                        },
                    glyph = if (hidden) IconMapping.VISIBILITY_OFF else IconMapping.VISIBILITY,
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
                moduleRow = !hud,
                hold = hold,
                toggleMode = { module.bindMode = if (hold) Module.BindMode.Toggle else Module.BindMode.Hold },
                clearOnEscape = !hud,
            ) {
                module.keyBind = it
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
                glyph = IconMapping.STAR,
                size = (7.1f + starHover * 0.5f) * scale,
                color = if (hud) MD3Theme.withAlpha(baseColor, (baseColor.alpha * alphaFactor).toInt().coerceIn(0, 255))
                else MD3Theme.withAlpha(MD3Theme.PRIMARY, (255 * reveal).toInt().coerceIn(0, 255))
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
