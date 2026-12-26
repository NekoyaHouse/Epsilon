package com.github.epsilon.gui.lib.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.settings.impl.ColorSetting
import com.mojang.blaze3d.platform.InputConstants
import java.awt.Color
import kotlin.math.roundToInt

internal const val RAINBOW_ROW_HEIGHT = 18f
private const val RAINBOW_SWITCH_SCALE = 0.75f
private const val SPEED_LABEL_HEIGHT = 14f
private const val SPEED_SLIDER_HEIGHT = 16f
internal const val RAINBOW_CONTROLS_HEIGHT = RAINBOW_ROW_HEIGHT + SPEED_LABEL_HEIGHT + SPEED_SLIDER_HEIGHT

/** 只扩展裁剪区，让右对齐的开关能完整绘制悬停光圈，布局和点击范围仍以原边界为准。 */
internal fun Modifier.clipRainbowControls(scale: Float = 1f): Modifier {
    val halo = (SWITCH_STATE_LAYER_OUTSET * RAINBOW_SWITCH_SCALE * scale).dp
    return outset(halo).clipToBounds().outset(-halo)
}

@Composable
internal fun ColorSetting.previewColor(manual: Color, enabled: Boolean): Color {
    if (!enabled) return manual
    val animated by produceState(value, this) {
        while (true) withFrameNanos { value = this@previewColor.value }
    }
    return Channel.A.replace(animated, manual.alpha)
}

@Composable
internal fun RainbowControls(
    setting: ColorSetting, enabled: Boolean, scale: Float, ink: Color, track: Color, accent: Color,
) {
    val size = 5.5f * scale
    val interaction = rememberHoverState()
    var pressed by remember(setting) { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // Dropdown 展开时由外层裁剪，保持轨道和滑钮的比例。
            .requiredHeight((RAINBOW_ROW_HEIGHT * scale).dp)
            .hoverable(interaction)
            .events(
                Events(
                    acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT },
                    press = { _, _ ->
                        pressed = true
                        setting.rainbow = !setting.rainbow
                    },
                    release = { pressed = false }
                )
            ),
        horizontalArrangement = Arrangement.spacedBy((3f * scale).dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            text = EpsilonTranslations.Gui.RAINBOW.getTranslatedName(),
            size = size, color = ink, alignment = Alignment.CenterStart, ellipsis = true
        )
        SwitchIndicator(
            checked = enabled,
            hover = motion(if (interaction.hovered) 1f else 0f, 120L),
            press = motion(if (pressed) 1f else 0f, 90L),
            scale = scale * RAINBOW_SWITCH_SCALE
        )
    }
    if (!enabled) return
    val speed = observe { setting.rainbowSpeed }
    val span = ColorSetting.MAX_SPEED - ColorSetting.MIN_SPEED
    Row(modifier = Modifier.fillMaxWidth().height((SPEED_LABEL_HEIGHT * scale).dp)) {
        Text(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            text = EpsilonTranslations.Gui.RAINBOW_SPEED.getTranslatedName(),
            size = size, color = ink, alignment = Alignment.CenterStart
        )
        Text(
            modifier = Modifier.width((26f * scale).dp).fillMaxHeight(),
            text = "${speed}x", size = size, color = ink, alignment = Alignment.CenterEnd
        )
    }
    Slider(
        modifier = Modifier.fillMaxWidth().height((SPEED_SLIDER_HEIGHT * scale).dp),
        progress = (speed - ColorSetting.MIN_SPEED) / span,
        trackInset = 3f * scale,
        update = { setting.rainbowSpeed = ((ColorSetting.MIN_SPEED + it * span) * 10).roundToInt() / 10f }
    ) { fraction ->
        Canvas(modifier = Modifier.fillMaxSize()) { area ->
            val bar = area.inset(3f * scale).copy(y = area.y + area.height / 2 - 2f * scale, height = 4f * scale)
            fill(bar, track, 2f * scale)
            val width = bar.width * fraction
            if (width > 0f) fill(bar.copy(width = width), accent, 2f * scale)
            fill(Bounds(bar.x + width, bar.y + 2f * scale, 0f, 0f).inset(-3f * scale), ink, 3f * scale)
        }
    }
}
