package com.github.epsilon.gui.dropdown

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.settings.impl.ColorSetting
import com.mojang.blaze3d.platform.InputConstants
import java.awt.Color

private val spectrum = listOf(Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN, Color.BLUE, Color.MAGENTA, Color.RED)
private const val CHANNEL_HEIGHT = 15f
private const val CHANNEL_GAP = 2f

@Composable
@NonRestartableComposable
internal fun Rows.DropdownColor(setting: ColorSetting, name: String) {
    var opened by remember { mutableStateOf(false) }
    val progress = expansion(opened, DropdownTheme.ANIM_EXPAND, Easing.EASE_OUT_CUBIC)
    val editor = remember(setting) { ColorEditor(setting) }
    val rainbow = observe { setting.rainbow }
    val channels = if (rainbow) editor.channels.filter { it == Channel.A } else editor.channels
    val count = channels.size
    val channelHeight = count * CHANNEL_HEIGHT + (count - 1).coerceAtLeast(0) * CHANNEL_GAP
    val parts = if (rainbow) {
        listOf(0f, 0f, 0f, 0f, 0f, channelHeight, RAINBOW_CONTROLS_HEIGHT)
    } else {
        listOf(2f, 48f, 3f, 6f, 6f, channelHeight, RAINBOW_ROW_HEIGHT)
    }
    item(setting, DropdownTheme.SETTING_HEIGHT + parts.sum() * progress) { area ->
        val size = DropdownTheme.COLOR_PREVIEW_SIZE * scale
        val color = observe { editor.color }
        val palette = remember { LayoutCoordinates() }
        val hue = remember { LayoutCoordinates() }
        val active = opened && progress >= 0.5f
        Column(
            modifier = area
                .clipToBounds()
                .drawBehind {
                    if (!rainbow && progress > 0.01f) drawPalette(palette.bounds, hue.bounds, editor, color, scale)
                }
                .padding(horizontal = (DropdownTheme.SETTING_PADDING_X * scale).dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height((DropdownTheme.SETTING_HEIGHT * scale).dp),
                horizontalArrangement = Arrangement.spacedBy((4f * scale).dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    text = name,
                    size = DropdownTheme.SETTING_TEXT_SCALE * scale,
                    color = DropdownTheme.settingLabel(),
                    alignment = Alignment.CenterStart,
                    ellipsis = true
                )
                RoundRect(
                    modifier = Modifier
                        .size(size.dp)
                        .outset((2f * scale).dp)
                        .events(
                            Events(
                                acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT || it == InputConstants.MOUSE_BUTTON_RIGHT },
                                press = { _, _ -> opened = !opened }
                            ))
                        .padding((2f * scale).dp),
                    color = setting.previewColor(color, rainbow),
                    radius = (2f * scale).dp
                )
            }
            if (progress > 0.01f) {
                fun part(index: Int) = Modifier
                    .fillMaxWidth()
                    .height((parts[index] * scale * progress).dp)

                val controls = part(6)
                Column(modifier = if (progress < 1f) controls.clipToBounds() else controls.clipRainbowControls(scale)) {
                    if (active) RainbowControls(
                        setting, rainbow, scale, DropdownTheme.settingLabel(),
                        DropdownTheme.sliderTrack(), MD3Theme.PRIMARY
                    )
                }
                if (!rainbow) {
                    Spacer(modifier = part(0))
                    val pick = editor.dragEvents { point ->
                        val slot = palette.bounds
                        val brightness = 1f - ((point.y - slot.y) / slot.height).coerceIn(0f, 1f)
                        editor.pick(editor.hsb()[0], slot.fractionX(point), brightness)
                    }
                    Spacer(
                        modifier = part(1)
                            .track(palette)
                            .then(if (active) Modifier.events(pick) else Modifier)
                    )
                    Spacer(modifier = part(2))
                    val changeHue = editor.dragEvents { point ->
                        val current = editor.hsb()
                        editor.pick(hue.bounds.fractionX(point), current[1], current[2])
                    }
                    Spacer(
                        modifier = part(3)
                            .track(hue)
                            .then(if (active) Modifier.events(changeHue) else Modifier)
                    )
                    Spacer(modifier = part(4))
                }
                Column(
                    modifier = part(5),
                    verticalArrangement = Arrangement.spacedBy((CHANNEL_GAP * scale * progress).dp)
                ) {
                    for (channel in channels) key(channel) {
                        DropdownChannel(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height((CHANNEL_HEIGHT * scale * progress).dp),
                            channel = channel,
                            editor = editor,
                            color = color,
                            scale = scale,
                            progress = progress,
                            active = active
                        )
                    }
                }
            }
        }
    }
}

private fun com.github.epsilon.graphics.render2d.Canvas2D.drawPalette(
    palette: Bounds, hue: Bounds, editor: ColorEditor, color: Color, scale: Float,
) {
    val (h, s, b) = editor.hsb(color)
    val tint = Color.getHSBColor(h, 1f, 1f)
    val clear = Color(0, 0, 0, 0)
    fill(palette.inset(-scale), Color(255, 255, 255, 45), 0f)
    with(palette) {
        addRectGradient(x, y, width, height, Color.WHITE, Color.WHITE, tint, tint)
        addRectGradient(x, y, width, height, clear, Color.BLACK, Color.BLACK, clear)
    }
    for (i in 0 until spectrum.lastIndex) {
        val x = hue.x + hue.width * i / spectrum.lastIndex
        val right = hue.x + hue.width * (i + 1) / spectrum.lastIndex
        addRectGradient(
            x,
            hue.y,
            right - x,
            hue.height,
            spectrum[i],
            spectrum[i],
            spectrum[i + 1],
            spectrum[i + 1],
            false
        )
    }
    val marker = Bounds(hue.x + h * hue.width - 1.5f * scale, hue.y - scale, 3f * scale, hue.height + 2f * scale)
    fill(marker.inset(-scale), Color(0, 0, 0, 145), 0f)
    fill(marker, Color.WHITE, 0f)
    val point = Bounds(palette.x + s * palette.width, palette.y + (1f - b) * palette.height, 0f, 0f)
    fill(point.inset(-3f * scale), Color(0, 0, 0, 135), 0f)
    fill(point.inset(-2f * scale), Color.WHITE, 0f)
}

@Composable
private fun DropdownChannel(
    modifier: Modifier = Modifier,
    channel: Channel,
    editor: ColorEditor,
    color: Color,
    scale: Float,
    progress: Float,
    active: Boolean,
) {
    val size = 4.7f * scale
    val position = remember { LayoutCoordinates() }
    val ink = DropdownTheme.settingLabel()
    Row(
        modifier = modifier.drawBehind {
            val track = position.bounds
            val base = Channel.A.replace(color, 255)
            val start = channel.replace(base, 0)
            val end = channel.replace(base, 255)
            val left = MD3Theme.withAlpha(start, (start.alpha * progress).toInt())
            val right = MD3Theme.withAlpha(end, (end.alpha * progress).toInt())
            val r = track.height / 2
            addRoundRectGradient(track.x, track.y, track.width, track.height, r, r, r, r, left, left, right, right)
            val center = Bounds(track.x + track.width * channel.read(color) / 255f, track.y + r, 0f, 0f)
            fill(center.inset(-2.75f * scale), DropdownTheme.sliderKnob(), 2.75f * scale)
        },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            modifier = Modifier
                .width((12f * scale).dp)
                .fillMaxHeight(),
            text = channel.name,
            size = size,
            color = MD3Theme.withAlpha(ink, (ink.alpha * progress).toInt()),
            alignment = Alignment.CenterStart
        )
        val events = if (active) editor.trackEvents(channel, position) else null
        Box(
            modifier = Modifier
                .weight(1f)
                .height((10f * scale).dp),
            contentAlignment = Alignment.Center,
            events = events
        ) {
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height((4f * scale).dp)
                    .track(position)
            )
        }
        Spacer(modifier = Modifier.width((5f * scale).dp))
        val input = Modifier
            .width((24f * scale).dp)
            .height((12f * scale).dp)
        if (!active) Spacer(modifier = input) else {
            ChannelInput(
                modifier = input,
                editor = editor,
                channel = channel,
                live = true
            ) { text, focused ->
                val radius = (DropdownTheme.INPUT_RADIUS * scale).dp
                Text(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(DropdownTheme.inputSurface(focused), radius)
                        .border((0.7f * scale).dp, DropdownTheme.inputIndicator(focused), radius),
                    text = text,
                    size = size,
                    color = DropdownTheme.inputText()
                )
            }
        }
    }
}
