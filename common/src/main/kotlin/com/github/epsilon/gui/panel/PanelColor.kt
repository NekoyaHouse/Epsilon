package com.github.epsilon.gui.panel

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.settings.impl.ColorSetting
import com.mojang.blaze3d.platform.InputConstants
import java.awt.Color

private val LocalOpenColor = staticCompositionLocalOf<(ColorSetting, Bounds) -> Unit> { error("Missing color popup host") }

@Composable
internal fun ColorPopupHost(viewport: Bounds, panel: Bounds, content: @Composable () -> Unit) {
    var popup by remember { mutableStateOf<Pair<ColorSetting, Bounds>?>(null) }
    val scene = LocalScene.current
    val open = remember { { setting: ColorSetting, anchor: Bounds -> popup = setting to anchor } }
    CompositionLocalProvider(LocalOpenColor provides open) { content() }
    val (setting, anchor) = popup ?: return
    DisposableEffect(scene) {
        val previous = scene.shortcuts
        scene.shortcuts = {
            if (it.key() == InputConstants.KEY_ESCAPE) popup = null
            true
        }
        onDispose { scene.shortcuts = previous }
    }
    Element(viewport, Events(press = { _, _ -> popup = null }, scroll = {}))
    val editor = remember(setting) { ColorEditor(setting) }
    val progress = motion(1f, 160L)
    val limit = panel.inset(MD3Theme.PANEL_VIEWPORT_INSET)
    val size = ComposeLayout.box(limit, 156f, 58f + editor.channels.size * 24f, Alignment.TopStart)
    val below = anchor.bottom() + 4f
    val top = if (below + size.height <= limit.bottom()) below else anchor.y - size.height - 4f
    val card = size.at(Offset(anchor.right() - size.width, top - (1f - progress) * 6f), limit)
    val radius = MD3Theme.CARD_RADIUS.toFloat()
    val blur = MD3Theme.POPUP_SHADOW_BLUR
    Element(card.inset(-blur), paint = {
        addShadow(card.x, card.y, card.width, card.height, radius, blur,
            MD3Theme.withAlpha(MD3Theme.SHADOW, (MD3Theme.POPUP_SHADOW_ALPHA * progress).toInt()))
        fill(card, MD3Theme.withAlpha(MD3Theme.SURFACE_CONTAINER_LOW, 255), radius)
    })
    Element(card, Events(press = { _, _ -> })) {
        val inner = card.inset(8f)
        val (preview, body) = ComposeLayout.column(inner, listOf(34f, inner.height - 42f), 8f)
        val color = observe { editor.color }
        ColorPreview(preview, editor.channels, color)
        val rows = ComposeLayout.column(body, List(editor.channels.size) { 20f }, 4f)
        for ((index, channel) in editor.channels.withIndex()) {
            PanelChannel(rows[index], editor, channel, channel.read(color))
        }
    }
}

@Composable
internal fun PanelColorRow(area: Bounds, name: String, setting: ColorSetting) {
    val open = LocalOpenColor.current
    val hover = motion(if (pointerPosition() in area) 1f else 0f, 120L)
    val line = ComposeLayout.box(area, area.width - MD3Theme.ROW_TRAILING_INSET, area.height, Alignment.CenterStart)
    val swatch = ComposeLayout.box(line, 12f, 12f, Alignment.CenterEnd)
    val color = observe { setting.value }
    Element(area, Events(
        acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT },
        press = { _, _ -> open(setting, swatch) },
    ), {
        fill(it, MD3Theme.rowSurface(hover))
        label(it, name, MD3Theme.TEXT_PRIMARY, 7.2f)
        fill(swatch, MD3Theme.SURFACE_CONTAINER_HIGHEST)
        fill(swatch, color)
        fill(swatch, MD3Theme.withAlpha(MD3Theme.OUTLINE_SOFT, 58))
    })
}

@Composable
private fun ColorPreview(area: Bounds, channels: List<Channel>, color: Color) {
    val hex = channels.joinToString("", prefix = "#") { "%02X".format(it.read(color)) }
    val format = channels.joinToString("") { it.name }
    Element(area, paint = {
        val light = MD3Theme.isLightTheme()
        fill(it, if (light) MD3Theme.SURFACE_CONTAINER_HIGH else MD3Theme.SURFACE_CONTAINER, 10f)
        val (leading, details) = ComposeLayout.row(it, listOf(40f, it.width - 40f), 0f)
        val swatch = ComposeLayout.box(leading, 24f, 24f, Alignment.Center)
        fill(swatch, if (light) MD3Theme.SURFACE_CONTAINER else MD3Theme.SURFACE_CONTAINER_HIGHEST, 8f)
        if (Channel.A in channels) {
            val grid = swatch.inset(2f)
            repeat(5) { y -> repeat(5) { x ->
                val cell = if ((x + y) % 2 == 0) MD3Theme.SURFACE_CONTAINER_HIGH else MD3Theme.SURFACE_CONTAINER
                addRect(grid.x + x * 4f, grid.y + y * 4f, 4f, 4f, cell)
            } }
        }
        fill(swatch, color, 8f)
        fill(swatch, MD3Theme.withAlpha(MD3Theme.OUTLINE_SOFT, 72), 8f)
        val (code, mode) = ComposeLayout.column(details, listOf(12f, 10f), alignment = Alignment.CenterVertically)
        caption(code, hex, 6.8f, MD3Theme.TEXT_PRIMARY, Alignment.CenterStart)
        caption(mode, format, 5.5f, MD3Theme.TEXT_SECONDARY, Alignment.CenterStart)
    })
}

@Composable
private fun PanelChannel(row: Bounds, editor: ColorEditor, channel: Channel, value: Int) {
    val (label, slider, trailing) = ComposeLayout.row(row, listOf(18f, row.width - 48f, 30f), 0f)
    val track = ComposeLayout.box(slider, slider.width, 4f, Alignment.Center)
    val box = ComposeLayout.box(trailing, 18f, 16f, Alignment.Center)
    val hovered = pointerPosition() in row
    var dragging by remember { mutableStateOf(false) }
    val indicator = motion(if (hovered || dragging) 1f else 0f, 120L)
    val x = track.x + track.width * value / 255f
    Element(row, paint = {
        val light = MD3Theme.isLightTheme()
        val surface = if (!hovered) MD3Theme.SURFACE_CONTAINER else if (light)
            MD3Theme.SURFACE_CONTAINER_HIGHEST else MD3Theme.SURFACE_CONTAINER_HIGH
        fill(row, surface, 8f)
        caption(label, channel.name, 6.2f, if (light) MD3Theme.TEXT_MUTED else MD3Theme.TEXT_SECONDARY)
        val accent = when (channel) {
            Channel.R -> Color(239, 83, 80)
            Channel.G -> Color(102, 187, 106)
            Channel.B -> Color(66, 165, 245)
            Channel.A -> MD3Theme.PRIMARY
        }
        fill(track, if (light) MD3Theme.SURFACE_CONTAINER_HIGH else MD3Theme.SURFACE_CONTAINER_HIGHEST)
        if (value > 0) fill(track.copy(width = x - track.x), accent)
        fill(Bounds(x - 2f, row.y + 4f, 4f, 12f), MD3Theme.ON_PRIMARY_CONTAINER, 2f)
    }) {
        Element(ComposeLayout.box(slider, slider.width, 14f, Alignment.Center),
            editor.trackEvents(channel, track) { dragging = it })
        ChannelInput(box, editor, channel, live = false) { bounds, text, focused ->
            val base = if (MD3Theme.isLightTheme()) MD3Theme.SURFACE_CONTAINER else MD3Theme.SURFACE_CONTAINER_HIGH
            fill(bounds, if (focused) MD3Theme.INVERSE_SURFACE else MD3Theme.lerp(base, MD3Theme.SURFACE_CONTAINER_HIGHEST, 0.85f), 6f)
            caption(bounds, text, 5.5f, if (focused) MD3Theme.INVERSE_ON_SURFACE else MD3Theme.TEXT_PRIMARY)
        }
    }
    if (indicator > 0.01f) {
        Element(Bounds(x - 16f, row.y - 18f - (1f - indicator) * 4f, 32f, 16f), paint = {
            val bubble = ComposeLayout.box(it, textMetrics.getWidth(value.toString(), 5.7f) + 12f, 16f, Alignment.Center)
            val alpha = (255 * indicator).toInt()
            fill(bubble, MD3Theme.withAlpha(MD3Theme.INVERSE_SURFACE, alpha), 8f)
            caption(bubble, value.toString(), 5.7f, MD3Theme.withAlpha(MD3Theme.INVERSE_ON_SURFACE, alpha))
        })
    }
}
