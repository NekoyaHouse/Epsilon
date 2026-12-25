package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.settings.impl.ColorSetting
import java.awt.Color
import kotlin.math.roundToInt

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
    Row(
        modifier = Modifier.fillMaxWidth().height((18f * scale).dp).clickable { setting.rainbow = !setting.rainbow },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            text = EpsilonTranslations.Gui.RAINBOW.getTranslatedName(),
            size = size, color = ink, alignment = Alignment.CenterStart
        )
        Canvas(modifier = Modifier.size((18f * scale).dp, (10f * scale).dp)) { bounds ->
            fill(bounds, if (enabled) accent else track, 5f * scale)
            val x = bounds.x + (if (enabled) 9f else 1f) * scale
            fill(
                Bounds(x, bounds.y + scale, 8f * scale, 8f * scale),
                if (enabled) MD3Theme.ON_PRIMARY else ink, 4f * scale
            )
        }
    }
    if (!enabled) return
    val speed = observe { setting.rainbowSpeed }
    val span = ColorSetting.MAX_SPEED - ColorSetting.MIN_SPEED
    Row(modifier = Modifier.fillMaxWidth().height((14f * scale).dp)) {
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
        modifier = Modifier.fillMaxWidth().height((16f * scale).dp),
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
