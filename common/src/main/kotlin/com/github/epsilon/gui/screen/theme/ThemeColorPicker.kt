package com.github.epsilon.gui.screen.theme

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.assets.i18n.EpsilonTranslations.ThemeEditor as Text
import com.github.epsilon.graphics.render2d.Canvas2D
import com.github.epsilon.gui.dropdown.dropdownOutline
import com.github.epsilon.gui.dropdown.dropdownText
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.*
import com.github.epsilon.gui.theme.ThemeRole.*
import com.mojang.blaze3d.platform.InputConstants
import java.awt.Color
import java.util.Locale
import kotlin.math.roundToInt

private val spectrum = listOf(Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN, Color.BLUE, Color.MAGENTA, Color.RED)

@Composable
internal fun ColorPicker(editor: ThemeEditorState, chrome: MD3ColorScheme) {
    val card = Bounds(324f, 130f, 224f, 178f)
    val role = editor.role
    val preview = editor.preview
    val color = preview[role]
    val (background, ink) = preview.samplePair(role)
    val ratio = remember(chrome, background, ink) {
        String.format(Locale.ROOT, "%.2f:1", contrastRatio(chrome[SURFACE_CONTAINER_LOW], background, ink))
    }
    Element(card, paint = {
        fill(it, chrome[SURFACE_CONTAINER_LOW], 14f)
        val dot = Bounds(335f, 139f, 14f, 14f)
        fill(dot, color, 7f)
        dropdownOutline(dot, 7f, 0.6f, chrome[OUTLINE])
        dropdownText(Bounds(355f, 135f, 111f, 22f), Text.roles.getValue(role).getTranslatedName(), 8f, chrome[ON_SURFACE])
        val sample = Bounds(444f, 277f, 28f, 22f)
        fill(sample, background, 7f)
        caption(sample, Text.SAMPLE_TEXT.getTranslatedName(), 9.4f, ink)
        dropdownText(Bounds(476f, 276f, 61f, 12f), Text.CONTRAST.getTranslatedName(), 6.2f,
            chrome[ON_SURFACE_VARIANT], Alignment.CenterEnd)
        caption(Bounds(476f, 287f, 61f, 13f), ratio, 7.3f, chrome[ON_SURFACE], Alignment.CenterEnd)
    })
    EditorButton(Bounds(469f, 136f, 70f, 20f), chrome, null, Text.RESET_COLOR::getTranslatedName,
        enabled = role in editor.changes, click = editor::resetColor)

    key(editor.key, role) {
        Spectrum(editor, color, chrome)
        HexInput(Bounds(335f, 276f, 102f, 24f), editor, color, chrome)
    }
}

@Composable
private fun Spectrum(editor: ThemeEditorState, color: Color, chrome: MD3ColorScheme) {
    val palette = Bounds(335f, 163f, 202f, 65f)
    val hue = Bounds(335f, 237f, 202f, 8f)
    val opacity = Bounds(384f, 257f, 120f, 8f)
    // 灰色和纯黑在 RGB 中会丢失色相或饱和度，保留用户最后拖到的位置。
    var huePosition by remember { mutableFloatStateOf(0f) }
    var saturation by remember { mutableFloatStateOf(0f) }
    val hsb = remember(color) { Color.RGBtoHSB(color.red, color.green, color.blue, null) }
    val h = if (hsb[1] == 0f || (hsb[0] == 0f && huePosition == 1f)) huePosition else hsb[0]
    val s = if (hsb[2] == 0f) saturation else hsb[1]
    val b = hsb[2]

    fun pick(nextHue: Float, nextSaturation: Float, brightness: Float) {
        huePosition = nextHue
        saturation = nextSaturation
        editor.previewColor(MD3Theme.withAlpha(Color.getHSBColor(nextHue, nextSaturation, brightness), color.alpha))
    }

    fun drag(update: (Offset) -> Unit) = Events(
        acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT },
        press = { point, _ -> update(point) },
        drag = { point, _ -> update(point) },
        release = editor::finish,
    )

    Element(Bounds(329f, 157f, 214f, 117f), paint = {
        val tint = Color.getHSBColor(h, 1f, 1f)
        with(palette) {
            // 顶点色在两个三角形内分别插值，分两层绘制才能匹配 HSV 的两个独立轴。
            val clear = Color(0, 0, 0, 0)
            addRoundRectGradient(x, y, width, height, 8f, 8f, 8f, 8f, Color.WHITE, Color.WHITE, tint, tint)
            addRoundRectGradient(x, y, width, height, 8f, 8f, 8f, 8f, clear, Color.BLACK, Color.BLACK, clear)
            val marker = Bounds(x + width * s - 5f, y + height * (1f - b) - 5f, 10f, 10f)
            thumb(marker, MD3Theme.withAlpha(color, 255))
        }
        for (i in 0 until spectrum.lastIndex) {
            val start = hue.x + hue.width * i / spectrum.lastIndex
            val end = hue.x + hue.width * (i + 1) / spectrum.lastIndex
            val left = if (i == 0) 4f else 0f
            val right = if (i == spectrum.lastIndex - 1) 4f else 0f
            addRoundRectGradient(start, hue.y, end - start + if (right == 0f) 0.5f else 0f, hue.height,
                left, right, right, left, spectrum[i], spectrum[i], spectrum[i + 1], spectrum[i + 1])
        }
        thumb(Bounds(hue.x + hue.width * h - 5.5f, hue.y - 1.5f, 11f, 11f), tint)
        dropdownText(Bounds(335f, 252f, 43f, 18f), Text.OPACITY.getTranslatedName(), 6.8f, chrome[ON_SURFACE_VARIANT])
        with(opacity) {
            val solid = MD3Theme.withAlpha(color, 255)
            val transparent = MD3Theme.withAlpha(color, 0)
            fill(this, chrome[SURFACE_CONTAINER_HIGHEST], 4f)
            addRoundRectGradient(x, y, width, height, 4f, 4f, 4f, 4f, transparent, transparent, solid, solid)
            thumb(Bounds(x + width * color.alpha / 255f - 5f, y - 1f, 10f, 10f), solid)
        }
        caption(Bounds(510f, 252f, 27f, 18f), "${(color.alpha * 100f / 255).roundToInt()}%", 7f,
            chrome[ON_SURFACE], Alignment.CenterEnd)
    })
    Element(palette, drag { point ->
        pick(h, palette.fractionX(point), (1f - (point.y - palette.y) / palette.height).coerceIn(0f, 1f))
    })
    Element(hue.inset(-4f), drag { pick(hue.fractionX(it), s, b) })
    Element(opacity.inset(-4f), drag {
        editor.previewColor(MD3Theme.withAlpha(color, (opacity.fractionX(it) * 255).roundToInt()))
    })
}

private fun Canvas2D.thumb(area: Bounds, color: Color) {
    fill(area.inset(-0.6f), Color(0, 0, 0, 150), 8f)
    fill(area, Color.WHITE, 7f)
    fill(area.inset(1.4f), color, 6f)
}
