package com.github.epsilon.gui.screen.theme

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.graphics.text.IconMapping
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.MD3ColorScheme
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.gui.theme.ThemeRole
import com.github.epsilon.gui.theme.ThemeRole.*
import com.github.epsilon.gui.theme.ThemeSection
import com.github.epsilon.modules.impl.ClientSetting
import java.awt.Color
import java.util.*
import kotlin.math.pow
import com.github.epsilon.assets.i18n.EpsilonTranslations.ThemeEditor as Tr

/** 预览控件只读取草稿，不向全局主题或配置发布中间颜色。 */
@Composable
internal fun ThemePreview(modifier: Modifier = Modifier, editor: ThemeEditorState, chrome: MD3ColorScheme) {
    val colors = editor.preview
    val (background, ink) = colors.samplePair(editor.role)
    val ratio = remember(chrome, background, ink) {
        String.format(Locale.ROOT, "%.2f:1", contrastRatio(chrome[SURFACE_CONTAINER_LOW], background, ink))
    }
    Box(modifier = modifier) {
        Shadow(
            color = colors[SHADOW],
            radius = 14.dp,
            blur = 6.dp
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors[WINDOW_SURFACE], 14.dp)
                .border(0.7.dp, colors[OUTLINE_VARIANT], 14.dp)
                .padding(8.dp, 5.dp, 8.dp, 8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(16.dp)
                    .padding(1.dp, 0.dp, 3.dp, 0.dp)
            ) {
                Icon(
                    modifier = Modifier
                        .width(12.dp)
                        .fillMaxHeight(),
                    glyph = IconMapping.VISIBILITY,
                    size = 10f,
                    color = colors[ON_SURFACE_VARIANT]
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    text = observe { Tr.PREVIEW.getTranslatedName() },
                    size = 7.6f,
                    color = colors[ON_SURFACE_VARIANT],
                    alignment = Alignment.CenterStart,
                    ellipsis = true
                )
                Spacer(modifier = Modifier.width(2.dp))
                Text(
                    modifier = Modifier
                        .width(69.dp)
                        .fillMaxHeight(),
                    text = observe { ClientSetting.themePresetSetting.getTranslatedValue(editor.key.preset) },
                    size = 7f,
                    color = colors[TEXT_MUTED],
                    alignment = Alignment.CenterEnd,
                    ellipsis = true
                )
            }
            Spacer(modifier = Modifier.height(5.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .background(colors[SURFACE_CONTAINER_HIGH], 10.dp)
                    .padding(8.dp, 0.dp, 9.dp, 0.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    modifier = Modifier
                        .size(26.dp)
                        .background(colors[TERTIARY_CONTAINER], 13.dp),
                    glyph = IconMapping.TUNE,
                    size = 13f,
                    color = colors[ON_TERTIARY_CONTAINER]
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(0.dp, 5.dp, 0.dp, 6.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(14.dp),
                        text = observe { Tr.SAMPLE.getTranslatedName() },
                        size = 8.2f,
                        color = colors[ON_SURFACE],
                        alignment = Alignment.CenterStart,
                        ellipsis = true
                    )
                    Text(
                        modifier = Modifier
                            .size(43.dp, 14.dp)
                            .background(colors[SECONDARY_CONTAINER], 7.dp),
                        text = observe { ClientSetting.themeModeSetting.getTranslatedValue(editor.key.mode) },
                        size = 6.5f,
                        color = colors[ON_SECONDARY_CONTAINER]
                    )
                }
                Spacer(modifier = Modifier.width(7.dp))
                Box(
                    modifier = Modifier
                        .size(26.dp, 16.dp)
                        .background(colors[PRIMARY], 8.dp)
                        .padding(2.dp),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    RoundRect(
                        modifier = Modifier.size(12.dp),
                        color = colors[ON_PRIMARY],
                        radius = 6.dp
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            // 允许把正文调成全透明，对比度读数仍使用编辑器的内置配色。
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(26.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .width(89.dp)
                        .fillMaxHeight()
                        .background(chrome[SURFACE_CONTAINER_LOW], 9.dp)
                        .padding(1.dp, 0.dp, 5.dp, 0.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        modifier = Modifier
                            .size(27.dp, 24.dp)
                            .background(background, 8.dp),
                        text = observe { Tr.SAMPLE_TEXT.getTranslatedName() },
                        size = 10f,
                        color = ink
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    ) {
                        Text(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(12.dp),
                            text = observe { Tr.CONTRAST.getTranslatedName() },
                            size = 6.5f,
                            color = chrome[ON_SURFACE_VARIANT],
                            alignment = Alignment.CenterStart,
                            ellipsis = true
                        )
                        Text(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(14.dp),
                            text = ratio,
                            size = 8f,
                            color = chrome[ON_SURFACE],
                            alignment = Alignment.CenterStart
                        )
                    }
                }
                Text(
                    modifier = Modifier
                        .size(56.dp, 24.dp)
                        .background(colors[PRIMARY_CONTAINER], 12.dp),
                    text = observe { Tr.SAMPLE_ACTION.getTranslatedName() },
                    size = 7.4f,
                    color = colors[ON_PRIMARY_CONTAINER],
                    ellipsis = true
                )
            }
        }
    }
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
