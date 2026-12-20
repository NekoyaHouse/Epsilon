package com.github.epsilon.gui.screen.theme

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.graphics.render2d.Canvas2D
import com.github.epsilon.gui.dropdown.dropdownOutline
import com.github.epsilon.gui.dropdown.dropdownText
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.MD3ColorScheme
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.gui.theme.ThemeRole.*
import com.mojang.blaze3d.platform.InputConstants
import java.awt.Color
import kotlin.math.roundToInt
import com.github.epsilon.assets.i18n.EpsilonTranslations.ThemeEditor as Text

private val spectrum = listOf(Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN, Color.BLUE, Color.MAGENTA, Color.RED)

@Composable
internal fun ColorPicker(editor: ThemeEditorState, chrome: MD3ColorScheme) {
    val card = Bounds(178f, 48f, 264f, 294f)
    val role = editor.role
    val color = editor.currentColor
    Element(card, paint = {
        fill(it, chrome[SURFACE_CONTAINER_LOW], 14f)
        val swatch = Bounds(190f, 58f, 18f, 18f)
        colorSwatch(swatch, color, 6f, chrome)
        dropdownOutline(swatch, 6f, 0.6f, chrome[OUTLINE])
        dropdownText(
            Bounds(215f, 55f, 139f, 24f),
            Text.roles.getValue(role).getTranslatedName(), 9.2f, chrome[ON_SURFACE]
        )
        fill(Bounds(190f, 297f, 240f, 0.6f), chrome[OUTLINE_VARIANT], 0f)
    })
    EditorButton(
        Bounds(360f, 56f, 70f, 22f), chrome, null, Text.RESET_COLOR::getTranslatedName,
        enabled = role in editor.changes, click = editor::resetColor
    )

    key(editor.key, role) {
        Spectrum(editor, color)
        for (channel in Channel.entries) {
            ChannelRow(191f + 26f * channel.ordinal, channel, editor, color, chrome)
        }
        ColorInput(Bounds(190f, 306f, 138f, 25f), editor, chrome)
    }
}

@Composable
private fun Spectrum(editor: ThemeEditorState, color: Color) {
    val palette = Bounds(190f, 86f, 218f, 96f)
    val hue = Bounds(420f, 86f, 10f, 96f)
    // 灰色和纯黑在 RGB 中会丢失色相或饱和度，保留用户最后拖到的位置。
    var huePosition by remember { mutableFloatStateOf(0f) }
    var saturation by remember { mutableFloatStateOf(0f) }
    fun components(value: Color): FloatArray {
        val hsv = Color.RGBtoHSB(value.red, value.green, value.blue, null)
        if (hsv[1] == 0f || (hsv[0] == 0f && huePosition == 1f)) hsv[0] = huePosition
        if (hsv[2] == 0f) hsv[1] = saturation
        return hsv
    }

    fun pick(point: Offset, changeHue: Boolean) {
        // 同一帧内可能先编辑通道再点色板，必须保留最新的透明度和未操作的分量。
        val current = editor.currentColor
        val (h, s, b) = components(current)
        huePosition = if (changeHue) ((point.y - hue.y) / hue.height).coerceIn(0f, 1f) else h
        saturation = if (changeHue) s else palette.fractionX(point)
        val brightness = if (changeHue) b else (1f - (point.y - palette.y) / palette.height).coerceIn(0f, 1f)
        editor.previewColor(MD3Theme.withAlpha(Color.getHSBColor(huePosition, saturation, brightness), current.alpha))
    }

    val (h, s, b) = components(color)
    Element(palette.inset(-6f), editor.dragColor { pick(it, changeHue = false) }, {
        val tint = Color.getHSBColor(h, 1f, 1f)
        with(palette) {
            // 顶点色在两个三角形内分别插值，分两层绘制才能匹配 HSV 的两个独立轴。
            val clear = Color(0, 0, 0, 0)
            addRoundRectGradient(x, y, width, height, 8f, 8f, 8f, 8f, Color.WHITE, Color.WHITE, tint, tint)
            addRoundRectGradient(x, y, width, height, 8f, 8f, 8f, 8f, clear, Color.BLACK, Color.BLACK, clear)
            val marker = Bounds(x + width * s - 5f, y + height * (1f - b) - 5f, 10f, 10f)
            thumb(marker, MD3Theme.withAlpha(color, 255))
        }
    })
    Element(hue.inset(-6f), editor.dragColor { pick(it, changeHue = true) }, {
        val step = hue.height / spectrum.lastIndex
        for (i in 0 until spectrum.lastIndex) {
            val top = if (i == 0) 5f else 0f
            val bottom = if (i == spectrum.lastIndex - 1) 5f else 0f
            addRoundRectGradient(
                hue.x, hue.y + i * step, hue.width, step + if (bottom == 0f) 0.5f else 0f,
                top, top, bottom, bottom, spectrum[i], spectrum[i + 1], spectrum[i + 1], spectrum[i]
            )
        }
        thumb(Bounds(hue.x - 1f, hue.y + hue.height * h - 6f, 12f, 12f), Color.getHSBColor(h, 1f, 1f))
    })
}

private fun ThemeEditorState.dragColor(onDrag: (Boolean) -> Unit = {}, update: (Offset) -> Unit) = Events(
    acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT },
    press = { point, _ ->
        onDrag(true)
        update(point)
    },
    drag = { point, _ -> update(point) },
    release = {
        onDrag(false)
        finish()
    },
)

@Composable
private fun ChannelRow(y: Float, channel: Channel, editor: ThemeEditorState, color: Color, chrome: MD3ColorScheme) {
    val track = Bounds(210f, y + 7f, 166f, 8f)
    val target = track.inset(-8f)
    val label = when (channel) {
        Channel.R -> Text.RED
        Channel.G -> Text.GREEN
        Channel.B -> Text.BLUE
        Channel.A -> Text.ALPHA
    }
    var dragging by remember { mutableStateOf(false) }
    val hover = hoverAt(target)
    val pressed = expansion(dragging, 100L)
    val events = editor.dragColor({ dragging = it }) { point ->
        val value = (track.fractionX(point) * 255).roundToInt()
        editor.previewColor(channel.replace(editor.currentColor, value))
    }
    Element(Bounds(190f, y, 12f, 22f), paint = {
        caption(it, label.getTranslatedName(), 8f, chrome[ON_SURFACE_VARIANT])
    })
    Element(target, events, {
        // RGB 轨道始终展示实色，即使 A 为零也能查看色彩变化。
        val solid = MD3Theme.withAlpha(color, 255)
        val start = channel.replace(solid, 0)
        val end = channel.replace(solid, 255)
        if (channel == Channel.A) checkerboard(track, 4f, chrome)
        with(track) {
            addRoundRectGradient(x, this.y, width, height, 4f, 4f, 4f, 4f, start, start, end, end)
        }
        val center = track.x + track.width * channel.read(color) / 255f
        val handleWidth = 2.5f - pressed
        fill(Bounds(center - 3.5f, y + 6f, 7f, 10f), chrome[SURFACE_CONTAINER_LOW], 2f)
        val ink = chrome[PRIMARY]
        fill(Bounds(center - 8f, y, 16f, 22f), MD3Theme.hoverLayer(ink, maxOf(hover, pressed)), 8f)
        fill(Bounds(center - handleWidth / 2, y + 1f, handleWidth, 20f), ink, handleWidth / 2)
    })
    ColorInput(Bounds(388f, y, 42f, 22f), editor, chrome, channel)
}

internal fun Canvas2D.colorSwatch(area: Bounds, color: Color, radius: Float, chrome: MD3ColorScheme) {
    if (color.alpha < 255) checkerboard(area, radius, chrome)
    fill(area, color, radius)
}

private fun Canvas2D.checkerboard(area: Bounds, radius: Float, chrome: MD3ColorScheme) {
    val base = chrome[SURFACE_CONTAINER_HIGHEST]
    val tile = MD3Theme.lerp(base, chrome[ON_SURFACE], 0.28f)
    fill(area, base, radius)
    // 色块用 3×3 格，透明度轨道用两行，四角留给底层圆角。
    val rows = if (area.width == area.height) 3 else 2
    val size = area.height / rows
    val columns = (area.width / size).roundToInt().coerceAtLeast(1)
    val width = area.width / columns
    for (row in 0 until rows) {
        for (column in 0 until columns) {
            if ((row + column) % 2 == 0) continue
            if ((row == 0 || row == rows - 1) && (column == 0 || column == columns - 1)) continue
            addRoundRect(area.x + column * width, area.y + row * size, width, size, 0f, tile)
        }
    }
}

private fun Canvas2D.thumb(area: Bounds, color: Color) {
    fill(area.inset(-0.6f), Color(0, 0, 0, 150), 8f)
    fill(area, Color.WHITE, 7f)
    fill(area.inset(1.4f), color, 6f)
}
