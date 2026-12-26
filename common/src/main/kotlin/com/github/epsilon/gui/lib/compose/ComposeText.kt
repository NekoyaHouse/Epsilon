package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.github.epsilon.graphics.render2d.Canvas2D
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.graphics.text.ttf.TtfFontLoader
import com.github.epsilon.kernel.render.animation.Easing
import java.awt.Color

internal val textMetrics by lazy { com.github.epsilon.graphics.render2d.TextMetrics() }

internal fun Canvas2D.caption(
    area: Bounds, text: String, size: Float, color: Color,
    alignment: Alignment = Alignment.Center, icon: Boolean = false, shadow: Boolean = false,
    fontLoader: TtfFontLoader? = null,
) {
    val font = if (icon) StaticFontLoader.ICONS else fontLoader
    val width = if (font == null) textMetrics.getWidth(text, size) else textMetrics.getWidth(text, size, font)
    val height = if (font == null) textMetrics.getHeight(size) else textMetrics.getHeight(size, font)
    val line = ComposeLayout.box(area, width, height, alignment)
    if (shadow) addText(text, line.x + 0.75f, line.y + 0.75f, size, Color(0, 0, 0, color.alpha / 2), font)
    addText(text, line.x, line.y, size, color, font)
}

/** 由宿主的 Compose 帧时钟推进，退出组合时自动取消。 */
@Composable
internal fun motion(
    target: Float, duration: Long, delay: Long = 0L, start: Float = 0f, easing: Easing = Easing.EASE_OUT_CUBIC,
): Float {
    var value by remember { mutableFloatStateOf(start) }
    LaunchedEffect(target, duration, delay, easing) {
        val from = value
        if (from != target) {
            val origin = withFrameNanos { it } + delay * 1_000_000L
            do {
                val elapsed = withFrameNanos { it } - origin
                val t = (elapsed / (duration.coerceAtLeast(1) * 1_000_000f)).coerceIn(0f, 1f)
                value = if (t >= 1f) target else from + (target - from) * easing.function.apply(t)
            } while (t < 1f)
        }
    }
    return value
}

@Composable
internal fun expansion(open: Boolean, duration: Long, easing: Easing = Easing.EASE_IN_OUT_CUBIC): Float {
    val target = if (open) 1f else 0f
    return motion(target, duration, start = target, easing = easing)
}

/** 仅在单行文字溢出时启动往返滚动，首尾各停留 800 毫秒。 */
@Composable
internal fun MarqueeText(
    modifier: Modifier = Modifier,
    text: String,
    size: Float,
    color: Color,
    scale: Float = 1f,
    fontLoader: TtfFontLoader = StaticFontLoader.DEFAULT_REGULAR,
) {
    val width = remember { WidthState() }
    val textWidth = observe { textMetrics.getWidth(text, size, fontLoader) }
    val overflow = (textWidth - width.width).coerceAtLeast(0f)
    val hasOverflow = overflow > 0.5f * scale
    var offset by remember(text, fontLoader, hasOverflow) { mutableFloatStateOf(0f) }
    if (hasOverflow) {
        LaunchedEffect(text, fontLoader, overflow, scale) {
            val pauseNs = 800_000_000L
            val speed = (22f * scale).coerceAtLeast(1f)
            val scrollNs = ((overflow / speed) * 1_000_000_000L).toLong().coerceAtLeast(400_000_000L)
            val halfCycleNs = pauseNs + scrollNs
            val cycleNs = halfCycleNs * 2L
            val origin = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                val elapsed = (now - origin) % cycleNs
                val t = when {
                    elapsed < pauseNs -> 0f
                    elapsed < halfCycleNs -> (elapsed - pauseNs).toFloat() / scrollNs
                    elapsed < halfCycleNs + pauseNs -> 1f
                    else -> 1f - (elapsed - halfCycleNs - pauseNs).toFloat() / scrollNs
                }
                val smooth = 0.5f - 0.5f * kotlin.math.cos(Math.PI * t).toFloat()
                offset = overflow * smooth
            }
        }
    }
    Canvas(
        modifier = modifier.then(width.modifier),
        paint = {
            if (hasOverflow) {
                val line = it.copy(x = it.x - offset, width = textWidth + 2f)
                caption(line, text, size, color, Alignment.CenterStart, fontLoader = fontLoader)
            } else {
                caption(it, text, size, color, Alignment.CenterStart, fontLoader = fontLoader)
            }
        }
    )
}
