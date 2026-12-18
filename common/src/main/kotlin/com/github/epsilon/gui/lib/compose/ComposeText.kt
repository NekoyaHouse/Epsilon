package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import com.github.epsilon.graphics.schedulers.Render2DScheduler
import com.github.epsilon.graphics.text.StaticFontLoader
import java.awt.Color

internal val textMetrics by lazy { com.github.epsilon.graphics.renderers.TextRenderer.create(64 * 1024L) }

internal fun Render2DScheduler.Canvas.caption(
    area: Bounds, text: String, size: Float, color: Color,
    alignment: Alignment = Alignment.Center, icon: Boolean = false, shadow: Boolean = false,
) {
    val font = if (icon) StaticFontLoader.ICONS else null
    val width = if (font == null) textMetrics.getWidth(text, size) else textMetrics.getWidth(text, size, font)
    val height = if (font == null) textMetrics.getHeight(size) else textMetrics.getHeight(size, font)
    val line = ComposeLayout.box(area, width, height, alignment)
    if (shadow) addText(text, line.x + 0.75f, line.y + 0.75f, size, Color(0, 0, 0, color.alpha / 2), font)
    addText(text, line.x, line.y, size, color, font)
}

/** 由宿主的 Compose 帧时钟推进，退出组合时自动取消。 */
@Composable
internal fun motion(target: Float, duration: Long, delay: Long = 0L, start: Float = 0f): Float {
    var value by remember { mutableFloatStateOf(start) }
    LaunchedEffect(target, duration, delay) {
        val from = value
        if (from != target) {
            val origin = withFrameNanos { it } + delay * 1_000_000L
            do {
                val elapsed = withFrameNanos { it } - origin
                val t = (elapsed / (duration.coerceAtLeast(1) * 1_000_000f)).coerceIn(0f, 1f)
                val rest = 1f - t
                value = from + (target - from) * (1f - rest * rest * rest)
            } while (t < 1f)
        }
    }
    return value
}
