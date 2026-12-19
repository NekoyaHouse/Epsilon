package com.github.epsilon.gui.dropdown

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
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
internal fun Rows.dropdownColor(setting: ColorSetting, name: String) {
    var opened by remember { mutableStateOf(false) }
    val progress = expansion(opened, DropdownTheme.ANIM_EXPAND, Easing.EASE_OUT_CUBIC)
    val editor = remember(setting) { ColorEditor(setting) }
    val count = editor.channels.size
    val channelHeight = count * CHANNEL_HEIGHT + (count - 1) * CHANNEL_GAP
    val parts = listOf(2f, 48f, 3f, 6f, 6f, channelHeight)
    item(setting, DropdownTheme.SETTING_HEIGHT + parts.sum() * progress) { area ->
        val column = area.padSides(DropdownTheme.SETTING_PADDING_X * scale)
        val header = ComposeLayout.box(column, column.width, DropdownTheme.SETTING_HEIGHT * scale, Alignment.TopStart)
        val size = DropdownTheme.COLOR_PREVIEW_SIZE * scale
        val preview = ComposeLayout.box(header, size, size, Alignment.CenterEnd)
        val label = ComposeLayout.box(header, header.width - size - 4f * scale, header.height, Alignment.CenterStart)
        val color = observe { editor.color }
        Element(area) {
            Element(
                label,
                paint = {
                    dropdownText(
                        it,
                        name,
                        DropdownTheme.SETTING_TEXT_SCALE * scale,
                        DropdownTheme.settingLabel()
                    )
                })
            Element(
                preview.inset(-2f * scale), Events(
                    acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT || it == InputConstants.MOUSE_BUTTON_RIGHT },
                    press = { _, _ -> opened = !opened },
                ), { fill(preview, color, 2f * scale) })
            if (progress > 0.01f) {
                val body = ComposeLayout.box(column, column.width, column.height - header.height, Alignment.BottomStart)
                val slots = ComposeLayout.column(body, parts.map { it * scale * progress })
                val active = opened && progress >= 0.5f
                Palette(area, slots[1], slots[3], editor, color, scale, active)
                val rows = ComposeLayout.column(
                    slots.last(), List(count) { CHANNEL_HEIGHT * scale * progress },
                    CHANNEL_GAP * scale * progress
                )
                for ((index, channel) in editor.channels.withIndex()) {
                    DropdownChannel(rows[index], channel, editor, color, scale, progress, active)
                }
            }
        }
    }
}

@Composable
private fun Palette(
    area: Bounds, palette: Bounds, hue: Bounds, editor: ColorEditor, color: Color, scale: Float, active: Boolean,
) {
    val (h, s, b) = editor.hsb(color)
    Element(area, paint = {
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
    })
    if (active) {
        Element(palette, editor.dragEvents { point ->
            val brightness = 1f - ((point.y - palette.y) / palette.height).coerceIn(0f, 1f)
            editor.pick(editor.hsb()[0], palette.fractionX(point), brightness)
        })
        Element(hue, editor.dragEvents { point ->
            val current = editor.hsb()
            editor.pick(hue.fractionX(point), current[1], current[2])
        })
    }
}

@Composable
private fun DropdownChannel(
    row: Bounds, channel: Channel, editor: ColorEditor, color: Color, scale: Float, progress: Float, active: Boolean,
) {
    val widths = listOf(12f * scale, row.width - 41f * scale, 5f * scale, 24f * scale)
    val (label, slider, _, field) = ComposeLayout.row(row, widths, 0f)
    val track = ComposeLayout.box(slider, slider.width, 4f * scale, Alignment.Center)
    val box = ComposeLayout.box(field, field.width, 12f * scale, Alignment.Center)
    val size = 4.7f * scale
    Element(row, paint = {
        val ink = DropdownTheme.settingLabel()
        caption(
            label,
            channel.name,
            size,
            MD3Theme.withAlpha(ink, (ink.alpha * progress).toInt()),
            Alignment.CenterStart
        )
        val base = Channel.A.replace(color, 255)
        val start = channel.replace(base, 0)
        val end = channel.replace(base, 255)
        val left = MD3Theme.withAlpha(start, (start.alpha * progress).toInt())
        val right = MD3Theme.withAlpha(end, (end.alpha * progress).toInt())
        val r = track.height / 2
        addRoundRectGradient(track.x, track.y, track.width, track.height, r, r, r, r, left, left, right, right)
        val center = Bounds(track.x + track.width * channel.read(color) / 255f, track.y + r, 0f, 0f)
        fill(center.inset(-2.75f * scale), DropdownTheme.sliderKnob(), 2.75f * scale)
    }) {
        if (active) {
            Element(
                ComposeLayout.box(slider, slider.width, 10f * scale, Alignment.Center),
                editor.trackEvents(channel, track)
            )
            ChannelInput(box, editor, channel, live = true) { bounds, text, focused ->
                val radius = DropdownTheme.INPUT_RADIUS * scale
                fill(bounds, DropdownTheme.inputSurface(focused), radius)
                dropdownOutline(bounds, radius, 0.7f * scale, DropdownTheme.inputIndicator(focused))
                caption(bounds, text, size, DropdownTheme.inputText())
            }
        }
    }
}
