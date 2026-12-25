package com.github.epsilon.gui.panel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.graphics.text.IconMapping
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
internal fun panelHover(interaction: HoverState) = motion(if (interaction.hovered) 1f else 0f, 120L)

@Composable
internal fun PanelIcon(modifier: Modifier = Modifier, icon: String, active: Boolean, click: () -> Unit) {
    val interaction = rememberHoverState()
    val hover = panelHover(interaction)
    val selection = expansion(active, 140L)
    Icon(
        modifier = modifier
            .fillMaxSize()
            .hoverable(interaction)
            .clickable(click)
            .background(T.hoverLayer(T.ON_SURFACE, hover), 8.dp),
        glyph = icon,
        size = 12f,
        maxHeightFraction = 0.55f,
        color = T.lerp(T.TEXT_SECONDARY, T.TERTIARY, selection)
    )
}

@Composable
internal fun PanelSwitch(modifier: Modifier = Modifier, enabled: Boolean, click: () -> Unit) {
    val t = expansion(enabled, 160L)
    val interaction = rememberHoverState()
    val hover = panelHover(interaction)
    val position = remember { LayoutCoordinates() }
    Box(
        modifier = modifier
            .clickable(click)
            .drawBehind {
                val track = position.bounds
                fill(track, T.switchTrack(t), track.height / 2)
                val stroke = T.switchTrackOutlineWidth(t)
                if (stroke > 0f) innerOutline(track, track.height / 2, stroke, T.switchTrackOutline(t, hover))
                val size = T.SWITCH_HANDLE_SIZE_OFF + (T.SWITCH_HANDLE_SIZE_ON - T.SWITCH_HANDLE_SIZE_OFF) * t
                val inset = T.SWITCH_HANDLE_INSET_OFF + (T.SWITCH_HANDLE_INSET_ON - T.SWITCH_HANDLE_INSET_OFF) * t
                val inner = track.padSides(inset)
                val knob = ComposeLayout.box(inner, size, size, Alignment.CenterStart)
                val handle = knob.copy(x = knob.x + (inner.width - size) * t)
                if (hover > 0f) fill(
                    handle.inset((size - T.SWITCH_STATE_LAYER_SIZE) / 2),
                    T.switchHoverLayer(t, hover),
                    10f
                )
                fill(handle, T.switchKnob(t, hover), size / 2)
            },
        contentAlignment = Alignment.CenterEnd
    ) {
        Spacer(
            modifier = Modifier
                .size(T.SWITCH_WIDTH.dp, T.SWITCH_HEIGHT.dp)
                .track(position)
                .hoverable(interaction)
        )
    }
}

@Composable
internal fun PanelField(
    modifier: Modifier = Modifier,
    value: String,
    hint: String,
    id: Any? = null,
    submit: (() -> Unit)? = null,
    change: (String) -> Unit
) {
    val interaction = rememberHoverState()
    val hover = panelHover(interaction)
    Field(
        modifier = modifier
            .hoverable(interaction)
            .outset(1.dp),
        value = value,
        hint = hint,
        focusId = id,
        submit = submit,
        content = { display, cursor ->
            val focused = cursor != null
            val radius = T.CONTROL_RADIUS.dp
            FieldText(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(1.dp)
                    .background(T.filledFieldSurface(focused, hover), radius)
                    .border(if (focused) 1.dp else 0.6.dp, T.filledFieldIndicator(focused, hover), radius),
                text = display,
                cursor = cursor,
                size = 6.4f,
                largeSize = 8.3f,
                color = if (!focused && value.isEmpty()) T.TEXT_MUTED else T.filledFieldContent(focused),
                horizontalInset = 6.dp
            )
        },
        change = change
    )
}

@Composable
internal fun ModuleList(
    modifier: Modifier = Modifier,
    title: String,
    query: String,
    search: (String) -> Unit,
    modules: List<Module>,
    selected: Module?,
    select: (Module) -> Unit
) {
    val mode = observe { ClientSetting.moduleSort }
    val sortHover = rememberHoverState()
    val hovered = sortHover.hovered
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
    val icon = when (mode) {
        ClientSetting.ModuleSort.Name -> IconMapping.SORT_BY_ALPHA
        ClientSetting.ModuleSort.EnabledFirst -> IconMapping.TOGGLE_ON
        ClientSetting.ModuleSort.FavoriteFirst -> IconMapping.STAR
    }
    val rows = Rows(itemHeight = 34f)
    for (module in modules) rows.item(module) { slot ->
        val enabled = observe { module.isEnabled }
        val favorite = observe { module.isFavorite }
        val name = observe { module.translatedName }
        val bind = observe { module.keyBind }
        val interaction = rememberHoverState()
        val hover = panelHover(interaction)
        val active = expansion(module === selected, 180L)
        val reveal = expansion(favorite || interaction.hovered, 140L)
        val events = Events(press = { _, code ->
            if (code == InputConstants.MOUSE_BUTTON_MIDDLE) {
                module.isFavorite = !favorite
                SoundManager.playInUi(if (module.isFavorite) SoundKey.SETTINGS_OPEN else SoundKey.SETTINGS_CLOSE)
            } else {
                SoundManager.playInUi(SoundKey.SETTINGS_OPEN)
                select(module)
            }
        })
        Row(
            modifier = slot
                .hoverable(interaction)
                .events(events)
                .background(T.rowSurface(hover), T.CARD_RADIUS.dp)
                .background(T.stateLayer(T.PRIMARY, active, 42), T.CARD_RADIUS.dp)
                .padding(horizontal = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                val shortcut = KeybindUtils.format(bind)
                val width = minOf(40f, textMetrics.getWidth(shortcut, 6.4f))
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Spacer(modifier = Modifier.width((14f * reveal).dp))
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)
                    ) {
                        Text(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(10.dp),
                            text = name,
                            size = 7.4f,
                            color = T.lerp(T.TEXT_PRIMARY, T.ON_PRIMARY_CONTAINER, active),
                            alignment = Alignment.CenterStart,
                            ellipsis = true
                        )
                        Text(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(9.dp),
                            text = title,
                            size = 6.4f,
                            color = T.TEXT_SECONDARY,
                            alignment = Alignment.CenterStart,
                            ellipsis = true
                        )
                    }
                    Text(
                        modifier = Modifier
                            .width(width.dp)
                            .fillMaxHeight(),
                        text = shortcut,
                        size = 6.4f,
                        color = T.TEXT_MUTED,
                        alignment = Alignment.CenterEnd,
                        ellipsis = true
                    )
                }
                if (reveal > 0.01f) Icon(
                    modifier = Modifier
                        .size(16.dp)
                        .align(Alignment.CenterStart)
                        .clickable {
                            module.isFavorite = !favorite
                            SoundManager.playInUi(if (module.isFavorite) SoundKey.SETTINGS_OPEN else SoundKey.SETTINGS_CLOSE)
                        }
                        .then(if (favorite) Modifier.background(T.TERTIARY_CONTAINER, 5.dp) else Modifier),
                    glyph = IconMapping.STAR,
                    size = 8f,
                    color = T.withAlpha(if (favorite) T.TERTIARY else T.TEXT_MUTED, (255 * reveal).toInt())
                )
            }
            PanelSwitch(
                modifier = Modifier
                    .width(30.dp)
                    .fillMaxHeight(),
                enabled = enabled
            ) {
                module.toggle()
                SoundManager.playInUi(if (module.isEnabled) SoundKey.SETTINGS_OPEN else SoundKey.SETTINGS_CLOSE)
            }
        }
    }
    Column(modifier = modifier.padding(horizontal = T.PANEL_VIEWPORT_INSET.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(horizontal = 3.dp),
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(12.dp),
                    text = title,
                    size = 8.3f,
                    color = T.TEXT_PRIMARY,
                    alignment = Alignment.CenterStart,
                    ellipsis = true
                )
                val subtitle = observe {
                    if (hovered || mode != ClientSetting.ModuleSort.Name) ClientSetting.moduleSortSetting.translatedValue
                    else Tr.Gui.MODULES.getTranslatedName()
                }
                Text(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(9.dp),
                    text = subtitle,
                    size = 5.9f,
                    color = T.TEXT_SECONDARY,
                    alignment = Alignment.CenterStart,
                    ellipsis = true
                )
            }
            PanelField(
                modifier = Modifier.size(64.dp, 18.dp),
                value = query,
                hint = observe { Tr.Gui.SEARCH.getTranslatedName() },
                id = id,
                change = search
            )
            Box(
                modifier = Modifier
                    .width(20.dp)
                    .fillMaxHeight()
                    .hoverable(sortHover),
                contentAlignment = Alignment.Center
            ) {
                PanelIcon(
                    modifier = Modifier.size(20.dp),
                    icon = icon,
                    active = mode == ClientSetting.ModuleSort.FavoriteFirst
                ) {
                    ClientSetting.cycleModuleSort()
                }
            }
        }
        PlaceRows(
            modifier = Modifier.weight(1f),
            rows = rows,
            scrollKey = query,
            scrollStep = 24f,
            scrollDuration = 150L
        )
        Spacer(modifier = Modifier.height(4.dp))
    }
}

@Composable
internal fun ModuleDetail(modifier: Modifier = Modifier, module: Module?, pixelScale: Double) {
    val name = observe { module?.translatedName ?: Tr.Gui.NO_MODULE.getTranslatedName() }
    Column(modifier = modifier.padding(horizontal = 3.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .padding(horizontal = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                text = name,
                size = 8.3f,
                color = T.TEXT_PRIMARY,
                alignment = Alignment.CenterStart,
                ellipsis = true
            )
            if (module == null) Spacer(modifier = Modifier.width(20.dp))
            else PanelIcon(
                modifier = Modifier.size(20.dp),
                icon = IconMapping.STAR,
                active = observe { module.isFavorite }
            ) {
                module.isFavorite = !module.isFavorite
                SoundManager.playInUi(if (module.isFavorite) SoundKey.SETTINGS_OPEN else SoundKey.SETTINGS_CLOSE)
            }
        }
        if (module == null) return@Column
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(36.dp)
                .background(T.SURFACE_CONTAINER, T.CARD_RADIUS.dp)
                .padding(horizontal = T.ROW_CONTENT_INSET.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(T.CONTROL_HEIGHT.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val segment = Modifier
                    .widthAtMost(72.dp, 0.34f)
                    .fillMaxHeight()
                    .alignToPixels(pixelScale)
                val interaction = rememberHoverState()
                val hover = panelHover(interaction)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
                    Binding(
                        modifier = Modifier
                            .width(84.dp)
                            .fillMaxHeight()
                            .alignToPixels(pixelScale)
                            .hoverable(interaction),
                        code = observe { module.keyBind },
                        content = { text, listening ->
                            val radius = T.CONTROL_RADIUS.dp
                            val surface = if (listening) T.PRIMARY_CONTAINER else T.SURFACE_CONTAINER_HIGHEST
                            val stroke = if (listening) T.PRIMARY else T.controlOutline(hover)
                            Text(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(surface, radius)
                                    .border(if (listening) 1.dp else 0.6.dp, stroke, radius),
                                text = text,
                                size = 6.4f,
                                color = if (listening) T.ON_PRIMARY_CONTAINER else T.TEXT_PRIMARY,
                                ellipsis = true,
                                horizontalInset = 5.dp
                            )
                        }
                    ) { module.keyBind = it }
                }
                Segment(
                    modifier = segment,
                    first = observe { Tr.Keybind.TOGGLE.getTranslatedName() },
                    second = observe { Tr.Keybind.HOLD.getTranslatedName() },
                    selected = observe { module.bindMode == Module.BindMode.Hold }
                ) {
                    module.bindMode = if (it) Module.BindMode.Hold else Module.BindMode.Toggle
                }
                Segment(
                    modifier = segment,
                    first = observe { Tr.Module.VISIBLE.getTranslatedName() },
                    second = observe { Tr.Module.HIDDEN.getTranslatedName() },
                    selected = observe { module.isHidden }
                ) { module.isHidden = it }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        PanelSettings(
            modifier = Modifier.weight(1f),
            module = module
        )
        Spacer(modifier = Modifier.height(4.dp))
    }
}

@Composable
private fun Segment(
    modifier: Modifier = Modifier,
    first: String,
    second: String,
    selected: Boolean,
    update: (Boolean) -> Unit
) {
    val t = expansion(selected, 160L)
    val interaction = rememberHoverState()
    val hover = panelHover(interaction)
    val firstHalf = remember { LayoutCoordinates() }
    val secondHalf = remember { LayoutCoordinates() }
    Row(
        modifier = modifier
            .hoverable(interaction)
            .events(Events(press = { p, _ -> update(p.x >= secondHalf.bounds.x) }))
            .drawBehind {
                val left = firstHalf.bounds
                val right = secondHalf.bounds
                fill(it, T.segmentedControlSurface(), T.CONTROL_RADIUS)
                fill(
                    left.copy(x = left.x + (right.x - left.x) * t),
                    T.segmentedControlIndicator(),
                    T.CONTROL_RADIUS - 1f
                )
                innerOutline(it, T.CONTROL_RADIUS, 0.6f, T.controlOutline(hover))
            }
            .padding(1.dp)
    ) {
        val off = T.segmentedControlInactiveLabel()
        val on = T.segmentedControlActiveLabel()
        val half = Modifier
            .weight(1f)
            .fillMaxHeight()
        Text(
            modifier = half.track(firstHalf),
            text = first,
            size = 5.8f,
            color = T.lerp(on, off, t),
            ellipsis = true
        )
        Text(
            modifier = half.track(secondHalf),
            text = second,
            size = 5.8f,
            color = T.lerp(off, on, t),
            ellipsis = true
        )
    }
}
