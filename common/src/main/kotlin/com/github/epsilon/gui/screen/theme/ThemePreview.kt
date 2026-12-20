package com.github.epsilon.gui.screen.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import com.github.epsilon.assets.i18n.EpsilonTranslations.ThemeEditor as Text
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.gui.dropdown.dropdownOutline
import com.github.epsilon.gui.dropdown.dropdownText
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.*
import com.github.epsilon.gui.theme.ThemeRole.*
import com.github.epsilon.modules.impl.ClientSetting
import java.awt.Color
import kotlin.math.pow

/** 预览控件只读取草稿，不向全局主题或配置发布中间颜色。 */
@Composable
internal fun ThemePreview(editor: ThemeEditorState) {
    val colors = editor.preview
    val card = Bounds(324f, 46f, 224f, 76f)
    Element(card.inset(-6f), paint = {
        addShadow(card.x, card.y, card.width, card.height, 14f, 6f, colors[SHADOW])
        fill(card, colors[WINDOW_SURFACE], 14f)
        dropdownOutline(card, 14f, 0.7f, colors[OUTLINE_VARIANT])
        caption(Bounds(333f, 52f, 13f, 15f), IconChars.VISIBILITY, 10f, colors[ON_SURFACE_VARIANT], icon = true)
        dropdownText(Bounds(349f, 52f, 82f, 15f), Text.PREVIEW.getTranslatedName(), 7.4f, colors[ON_SURFACE_VARIANT])
        dropdownText(Bounds(433f, 52f, 104f, 15f), ClientSetting.themePresetSetting.getTranslatedValue(editor.key.preset),
            7f, colors[TEXT_MUTED], Alignment.CenterEnd)

        val sample = Bounds(331f, 71f, 210f, 44f)
        fill(sample, colors[SURFACE_CONTAINER_HIGH], 10f)
        val icon = Bounds(339f, 80f, 26f, 26f)
        fill(icon, colors[TERTIARY_CONTAINER], 13f)
        caption(icon, IconChars.TUNE, 13f, colors[ON_TERTIARY_CONTAINER], icon = true)
        dropdownText(Bounds(372f, 77f, 78f, 14f), Text.SAMPLE.getTranslatedName(), 8.2f, colors[ON_SURFACE])
        val chip = Bounds(372f, 94f, 43f, 14f)
        fill(chip, colors[SECONDARY_CONTAINER], 7f)
        caption(chip, ClientSetting.themeModeSetting.getTranslatedValue(editor.key.mode), 6.5f, colors[ON_SECONDARY_CONTAINER])
        val track = Bounds(446f, 85f, 26f, 16f)
        fill(track, colors[PRIMARY], 8f)
        fill(Bounds(458f, 87f, 12f, 12f), colors[ON_PRIMARY], 6f)
        val button = Bounds(480f, 81f, 53f, 24f)
        fill(button, colors[PRIMARY_CONTAINER], 12f)
        dropdownText(button, Text.SAMPLE_ACTION.getTranslatedName(), 7.4f, colors[ON_PRIMARY_CONTAINER], Alignment.Center)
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
