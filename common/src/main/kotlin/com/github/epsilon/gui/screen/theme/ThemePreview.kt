package com.github.epsilon.gui.screen.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.gui.dropdown.dropdownOutline
import com.github.epsilon.gui.dropdown.dropdownText
import com.github.epsilon.gui.lib.compose.Bounds
import com.github.epsilon.gui.lib.compose.Element
import com.github.epsilon.gui.lib.compose.caption
import com.github.epsilon.gui.lib.compose.fill
import com.github.epsilon.gui.theme.MD3ColorScheme
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.gui.theme.ThemeRole
import com.github.epsilon.gui.theme.ThemeRole.*
import com.github.epsilon.gui.theme.ThemeSection
import com.github.epsilon.modules.impl.ClientSetting
import java.awt.Color
import java.util.*
import kotlin.math.pow
import com.github.epsilon.assets.i18n.EpsilonTranslations.ThemeEditor as Text

/** 预览控件只读取草稿，不向全局主题或配置发布中间颜色。 */
@Composable
internal fun ThemePreview(editor: ThemeEditorState, chrome: MD3ColorScheme) {
    val colors = editor.preview
    val (background, ink) = colors.samplePair(editor.role)
    val ratio = remember(chrome, background, ink) {
        String.format(Locale.ROOT, "%.2f:1", contrastRatio(chrome[SURFACE_CONTAINER_LOW], background, ink))
    }
    val card = Bounds(450f, 48f, 170f, 108f)
    Element(card.inset(-6f), paint = {
        addShadow(card.x, card.y, card.width, card.height, 14f, 6f, colors[SHADOW])
        fill(card, colors[WINDOW_SURFACE], 14f)
        dropdownOutline(card, 14f, 0.7f, colors[OUTLINE_VARIANT])
        caption(Bounds(459f, 53f, 12f, 16f), IconChars.VISIBILITY, 10f, colors[ON_SURFACE_VARIANT], icon = true)
        dropdownText(Bounds(475f, 53f, 63f, 16f), Text.PREVIEW.getTranslatedName(), 7.6f, colors[ON_SURFACE_VARIANT])
        dropdownText(
            Bounds(540f, 53f, 69f, 16f), ClientSetting.themePresetSetting.getTranslatedValue(editor.key.preset),
            7f, colors[TEXT_MUTED], Alignment.CenterEnd
        )

        val sample = Bounds(458f, 74f, 154f, 42f)
        fill(sample, colors[SURFACE_CONTAINER_HIGH], 10f)
        val icon = Bounds(466f, 82f, 26f, 26f)
        fill(icon, colors[TERTIARY_CONTAINER], 13f)
        caption(icon, IconChars.TUNE, 13f, colors[ON_TERTIARY_CONTAINER], icon = true)
        dropdownText(Bounds(500f, 79f, 70f, 14f), Text.SAMPLE.getTranslatedName(), 8.2f, colors[ON_SURFACE])
        val chip = Bounds(500f, 96f, 43f, 14f)
        fill(chip, colors[SECONDARY_CONTAINER], 7f)
        caption(
            chip,
            ClientSetting.themeModeSetting.getTranslatedValue(editor.key.mode),
            6.5f,
            colors[ON_SECONDARY_CONTAINER]
        )
        val track = Bounds(577f, 87f, 26f, 16f)
        fill(track, colors[PRIMARY], 8f)
        fill(Bounds(589f, 89f, 12f, 12f), colors[ON_PRIMARY], 6f)

        // 允许把正文调成全透明，对比度读数仍使用编辑器的内置配色。
        fill(Bounds(458f, 122f, 89f, 26f), chrome[SURFACE_CONTAINER_LOW], 9f)
        val swatch = Bounds(459f, 123f, 27f, 24f)
        fill(swatch, background, 8f)
        caption(swatch, Text.SAMPLE_TEXT.getTranslatedName(), 10f, ink)
        dropdownText(Bounds(492f, 122f, 50f, 12f), Text.CONTRAST.getTranslatedName(), 6.5f, chrome[ON_SURFACE_VARIANT])
        caption(Bounds(492f, 134f, 50f, 14f), ratio, 8f, chrome[ON_SURFACE], Alignment.CenterStart)
        val button = Bounds(555f, 123f, 56f, 24f)
        fill(button, colors[PRIMARY_CONTAINER], 12f)
        dropdownText(
            button,
            Text.SAMPLE_ACTION.getTranslatedName(),
            7.4f,
            colors[ON_PRIMARY_CONTAINER],
            Alignment.Center
        )
    })
}

private val pairs = listOf(
    PRIMARY to ON_PRIMARY, PRIMARY_CONTAINER to ON_PRIMARY_CONTAINER,
    SECONDARY to ON_SECONDARY, SECONDARY_CONTAINER to ON_SECONDARY_CONTAINER,
    TERTIARY to ON_TERTIARY, TERTIARY_CONTAINER to ON_TERTIARY_CONTAINER,
    ERROR to ON_ERROR, ERROR_CONTAINER to ON_ERROR_CONTAINER,
    INVERSE_SURFACE to INVERSE_ON_SURFACE,
)

/** 按角色选取前景与背景，半透明色叠在编辑器底色上再计算相对亮度。 */
internal fun MD3ColorScheme.samplePair(role: ThemeRole): Pair<Color, Color> {
    val pair = pairs.firstOrNull { it.first == role || it.second == role }
    return when {
        pair != null -> this[pair.first] to this[pair.second]
        role.section == ThemeSection.SURFACES -> this[role] to this[ON_SURFACE]
        else -> this[SURFACE] to this[role]
    }
}

internal fun contrastRatio(base: Color, background: Color, foreground: Color): Double {
    fun Color.over(other: Color) = MD3Theme.lerp(other, this, alpha / 255f)
    fun channel(value: Int): Double {
        val v = value / 255.0
        return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }

    fun Color.luminance() = 0.2126 * channel(red) + 0.7152 * channel(green) + 0.0722 * channel(blue)
    val surface = background.over(base)
    val a = surface.luminance()
    val b = foreground.over(surface).luminance()
    return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
}
