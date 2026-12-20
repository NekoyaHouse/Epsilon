package com.github.epsilon.gui.screen.theme

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.epsilon.graphics.render2d.Canvas2D
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.MD3ColorScheme
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.gui.theme.ThemeRole.*
import com.mojang.blaze3d.platform.InputConstants
import java.awt.Color
import kotlin.math.roundToInt
import com.github.epsilon.assets.i18n.EpsilonTranslations.ThemeEditor as Tr

private val spectrum = listOf(Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN, Color.BLUE, Color.MAGENTA, Color.RED)

@Composable
internal fun ColorPicker(modifier: Modifier = Modifier, editor: ThemeEditorState, chrome: MD3ColorScheme) {
    val role = editor.role
    val color = editor.currentColor
    Column(
        modifier = modifier
            .background(chrome[SURFACE_CONTAINER_LOW], 14.dp)
            .padding(horizontal = 12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ColorSwatch(
                modifier = Modifier.size(18.dp),
                color = color,
                radius = 6.dp,
                chrome = chrome
            )
            Spacer(modifier = Modifier.width(7.dp))
            Text(
                modifier = Modifier
                    .weight(1f)
                    .height(24.dp),
                text = observe { Tr.roles.getValue(role).getTranslatedName() },
                size = 9.2f,
                color = chrome[ON_SURFACE],
                alignment = Alignment.CenterStart,
                ellipsis = true
            )
            Spacer(modifier = Modifier.width(6.dp))
            EditorButton(
                modifier = Modifier.width(70.dp),
                height = 22.dp,
                chrome = chrome,
                label = Tr.RESET_COLOR::getTranslatedName,
                enabled = role in editor.changes,
                click = editor::resetColor
            )
        }
        key(editor.key, role) {
            Spectrum(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(96.dp),
                editor = editor,
                color = color
            )
            Spacer(modifier = Modifier.height(9.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(100.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                for (channel in Channel.entries) {
                    ChannelRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(22.dp),
                        channel = channel,
                        editor = editor,
                        color = color,
                        chrome = chrome
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            HorizontalDivider(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(9.dp),
                alignment = Alignment.TopStart,
                color = chrome[OUTLINE_VARIANT],
                thickness = 0.6.dp
            )
            ColorInput(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(25.dp),
                editor = editor,
                chrome = chrome
            )
        }
    }
}

@Composable
private fun Spectrum(modifier: Modifier = Modifier, editor: ThemeEditorState, color: Color) {
    val paletteSlot = remember { LayoutCoordinates() }
    val hueSlot = remember { LayoutCoordinates() }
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
        val palette = paletteSlot.bounds
        val hue = hueSlot.bounds
        val current = editor.currentColor
        val (h, s, b) = components(current)
        huePosition = if (changeHue) ((point.y - hue.y) / hue.height).coerceIn(0f, 1f) else h
        saturation = if (changeHue) s else palette.fractionX(point)
        val brightness = if (changeHue) b else (1f - (point.y - palette.y) / palette.height).coerceIn(0f, 1f)
        editor.previewColor(MD3Theme.withAlpha(Color.getHSBColor(huePosition, saturation, brightness), current.alpha))
    }

    val (h, s, b) = components(color)
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Control(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .track(paletteSlot)
                .outset(6.dp),
            events = editor.dragColor { pick(it, changeHue = false) }
        ) {
            val palette = paletteSlot.bounds
            val tint = Color.getHSBColor(h, 1f, 1f)
            with(palette) {
                // 顶点色在两个三角形内分别插值，分两层绘制才能匹配 HSV 的两个独立轴。
                val clear = Color(0, 0, 0, 0)
                addRoundRectGradient(x, y, width, height, 8f, 8f, 8f, 8f, Color.WHITE, Color.WHITE, tint, tint)
                addRoundRectGradient(x, y, width, height, 8f, 8f, 8f, 8f, clear, Color.BLACK, Color.BLACK, clear)
                val marker = Bounds(x + width * s - 5f, y + height * (1f - b) - 5f, 10f, 10f)
                thumb(marker, MD3Theme.withAlpha(color, 255))
            }
        }
        Control(
            modifier = Modifier
                .width(10.dp)
                .fillMaxHeight()
                .track(hueSlot)
                .outset(6.dp),
            events = editor.dragColor { pick(it, changeHue = true) }
        ) {
            val hue = hueSlot.bounds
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
        }
    }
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
private fun ChannelRow(
    modifier: Modifier = Modifier,
    channel: Channel,
    editor: ThemeEditorState,
    color: Color,
    chrome: MD3ColorScheme,
) {
    val position = remember { LayoutCoordinates() }
    val interaction = rememberHoverState()
    val label = when (channel) {
        Channel.R -> Tr.RED
        Channel.G -> Tr.GREEN
        Channel.B -> Tr.BLUE
        Channel.A -> Tr.ALPHA
    }
    var dragging by remember { mutableStateOf(false) }
    val hover = editorHover(interaction)
    val pressed = expansion(dragging, 100L)
    val events = editor.dragColor({ dragging = it }) { point ->
        val value = (position.bounds.fractionX(point) * 255).roundToInt()
        editor.previewColor(channel.replace(editor.currentColor, value))
    }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            modifier = Modifier
                .width(12.dp)
                .fillMaxHeight(),
            text = observe { label.getTranslatedName() },
            size = 8f,
            color = chrome[ON_SURFACE_VARIANT]
        )
        Spacer(modifier = Modifier.width(8.dp))
        Control(
            modifier = Modifier
                .weight(1f)
                .height(8.dp)
                .track(position)
                .outset(8.dp)
                .hoverable(interaction),
            events = events
        ) {
            val track = position.bounds
            val y = track.y - 7f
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
        }
        Spacer(modifier = Modifier.width(12.dp))
        ColorInput(
            modifier = Modifier
                .width(42.dp)
                .fillMaxHeight(),
            editor = editor,
            chrome = chrome,
            channel = channel
        )
    }
}

@Composable
internal fun ColorSwatch(modifier: Modifier = Modifier, color: Color, radius: Dp, chrome: MD3ColorScheme) {
    RoundRect(
        modifier = modifier
            .drawBehind {
                if (color.alpha < 255) checkerboard(it, radius.value, chrome)
            }
            .border(0.6.dp, chrome[OUTLINE], radius),
        color = color,
        radius = radius
    )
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
