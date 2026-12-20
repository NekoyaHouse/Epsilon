package com.github.epsilon.gui.panel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
internal fun panelHover(interaction: HoverState) = motion(if (interaction.hovered) 1f else 0f, 120L)

@Composable
internal fun PanelIcon(modifier: Modifier = Modifier, icon: String, active: Boolean, click: () -> Unit) {
    val interaction = rememberHoverState()
    val hover = panelHover(interaction)
    val selection = expansion(active, 140L)
    Control(
        modifier = modifier.hoverable(interaction),
        events = pickerClick(click),
        paint = {
            fill(it, T.hoverLayer(T.ON_SURFACE, hover), 8f)
            val color = T.lerp(T.TEXT_SECONDARY, T.TERTIARY, selection)
            caption(it, icon, minOf(12f, it.height * 0.55f), color, icon = true)
        }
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
                if (stroke > 0f) dropdownOutline(track, track.height / 2, stroke, T.switchTrackOutline(t, hover))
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
        paint = { padded, display, cursor ->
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
        ClientSetting.ModuleSort.Name -> IconChars.SORT_BY_ALPHA
        ClientSetting.ModuleSort.EnabledFirst -> IconChars.TOGGLE_ON
        ClientSetting.ModuleSort.FavoriteFirst -> IconChars.STAR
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
                .drawBehind {
                    fill(it, T.rowSurface(hover), T.CARD_RADIUS.toFloat())
                    fill(it, T.stateLayer(T.PRIMARY, active, 42), T.CARD_RADIUS.toFloat())
                }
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
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(10.dp)
                        ) {
                            dropdownText(it, name, 7.4f, T.lerp(T.TEXT_PRIMARY, T.ON_PRIMARY_CONTAINER, active))
                        }
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(9.dp)
                        ) { dropdownText(it, title, 6.4f, T.TEXT_SECONDARY) }
                    }
                    Canvas(
                        modifier = Modifier
                            .width(width.dp)
                            .fillMaxHeight()
                    ) {
                        dropdownText(it, shortcut, 6.4f, T.TEXT_MUTED, Alignment.CenterEnd)
                    }
                }
                if (reveal > 0.01f) Canvas(
                    modifier = Modifier
                        .size(16.dp)
                        .align(Alignment.CenterStart)
                        .clickable {
                            module.isFavorite = !favorite
                            SoundManager.playInUi(if (module.isFavorite) SoundKey.SETTINGS_OPEN else SoundKey.SETTINGS_CLOSE)
                        }
                ) {
                    if (favorite) fill(it, T.TERTIARY_CONTAINER)
                    caption(
                        it, IconChars.STAR, 8f, T.withAlpha(
                            if (favorite) T.TERTIARY else T.TEXT_MUTED,
                            (255 * reveal).toInt()
                        ), icon = true
                    )
                }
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
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(12.dp)
                ) { dropdownText(it, title, 8.3f, T.TEXT_PRIMARY) }
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(9.dp)
                ) {
                    val subtitle = if (hovered || mode != ClientSetting.ModuleSort.Name)
                        ClientSetting.moduleSortSetting.translatedValue else Tr.Gui.MODULES.getTranslatedName()
                    dropdownText(it, subtitle, 5.9f, T.TEXT_SECONDARY)
                }
            }
            PanelField(
                modifier = Modifier.size(64.dp, 18.dp),
                value = query,
                hint = Tr.Gui.SEARCH.getTranslatedName(),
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
            Canvas(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) { dropdownText(it, name, 8.3f, T.TEXT_PRIMARY) }
            if (module == null) Spacer(modifier = Modifier.width(20.dp))
            else PanelIcon(
                modifier = Modifier.size(20.dp),
                icon = IconChars.STAR,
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
                        paint = { box, text, listening ->
                            fill(
                                box,
                                if (listening) T.PRIMARY_CONTAINER else T.SURFACE_CONTAINER_HIGHEST,
                                T.CONTROL_RADIUS
                            )
                            dropdownOutline(
                                box,
                                T.CONTROL_RADIUS,
                                if (listening) 1f else 0.6f,
                                if (listening) T.PRIMARY else T.controlOutline(hover)
                            )
                            dropdownText(
                                box.padSides(5f),
                                text,
                                6.4f,
                                if (listening) T.ON_PRIMARY_CONTAINER else T.TEXT_PRIMARY,
                                Alignment.Center
                            )
                        }
                    ) { module.keyBind = it }
                }
                Segment(
                    modifier = segment,
                    first = Tr.Keybind.TOGGLE.getTranslatedName(),
                    second = Tr.Keybind.HOLD.getTranslatedName(),
                    selected = observe { module.bindMode == Module.BindMode.Hold }
                ) {
                    module.bindMode = if (it) Module.BindMode.Hold else Module.BindMode.Toggle
                }
                Segment(
                    modifier = segment,
                    first = Tr.Module.VISIBLE.getTranslatedName(),
                    second = Tr.Module.HIDDEN.getTranslatedName(),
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
                dropdownOutline(it, T.CONTROL_RADIUS, 0.6f, T.controlOutline(hover))
                val off = T.segmentedControlInactiveLabel()
                val on = T.segmentedControlActiveLabel()
                dropdownText(left, first, 5.8f, T.lerp(on, off, t), Alignment.Center)
                dropdownText(right, second, 5.8f, T.lerp(off, on, t), Alignment.Center)
            }
            .padding(1.dp)
    ) {
        Spacer(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .track(firstHalf)
        )
        Spacer(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .track(secondHalf)
        )
    }
}
