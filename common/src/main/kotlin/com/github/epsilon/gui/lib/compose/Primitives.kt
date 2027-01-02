package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.epsilon.graphics.render2d.Canvas2D
import com.github.epsilon.graphics.render2d.Render2DTexture
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.graphics.text.ttf.TtfFontLoader
import java.awt.Color

/** 单行文字。按实际字体测量，溢出时默认裁剪，可选末尾省略。 */
@Composable
internal fun Text(
    text: String,
    size: Float,
    color: Color,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.Center,
    shadow: Boolean = false,
    ellipsis: Boolean = false,
    horizontalInset: Dp = 0.dp,
    fontLoader: TtfFontLoader? = null,
) {
    Layout(
        modifier = modifier,
        measurePolicy = Glyphs(text, size, horizontalInset.value, fontLoader = fontLoader),
        paint = { area ->
            val line = if (horizontalInset == 0.dp) area else area.padSides(horizontalInset.value)
            if (ellipsis) ellipsizedText(line, text, size, color, alignment, shadow, fontLoader)
            else caption(line, text, size, color, alignment, shadow = shadow, fontLoader = fontLoader)
        }
    )
}

/** 与文字使用相同的对齐规则，图标的自然尺寸使用图标字体测量。 */
@Composable
internal fun Icon(
    glyph: String,
    size: Float,
    color: Color,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.Center,
    maxHeightFraction: Float? = null,
) {
    Layout(
        modifier = modifier,
        measurePolicy = Glyphs(glyph, size, icon = true),
        paint = {
            val fontSize = if (maxHeightFraction == null) size else minOf(size, it.height * maxHeightFraction)
            caption(it, glyph, fontSize, color, alignment, icon = true)
        }
    )
}

private data class Glyphs(
    val value: String,
    val size: Float,
    val inset: Float = 0f,
    val icon: Boolean = false,
    val fontLoader: TtfFontLoader? = null,
) : MeasurePolicy {
    override fun measure(limits: Limits, children: List<Measurable>): Measured {
        val width = when {
            limits.minWidth == limits.width -> limits.width
            icon -> textMetrics.getWidth(value, size, StaticFontLoader.ICONS)
            else -> textMetrics.getWidth(value, size, fontLoader ?: StaticFontLoader.DEFAULT_REGULAR) + inset * 2
        }
        val height = when {
            limits.minHeight == limits.height -> limits.height
            icon -> textMetrics.getHeight(size, StaticFontLoader.ICONS)
            else -> textMetrics.getHeight(size, fontLoader ?: StaticFontLoader.DEFAULT_REGULAR)
        }
        return Measured(limits.size(width, height)) {}
    }
}

/** 列表项按行高限制字号，保留旧版文字基线和左侧留白。 */
@Composable
internal fun ListItemText(text: String, size: Float, color: Color, modifier: Modifier = Modifier) {
    Layout(
        modifier = modifier,
        measurePolicy = Fill,
        paint = { area ->
            val font = minOf(size, area.height * 0.43f)
            val inset = minOf(5f, area.width * 0.12f)
            addText(text, area.x + inset, area.y + (area.height - font) / 2f, font, color)
        }
    )
}

@Composable
internal fun RoundRect(
    color: Color,
    radius: Dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.fillMaxSize()) { fill(it, color, radius.value) }
}

/** 在内容之上绘制内描边，支持直接修饰不透明的 RoundRect。 */
internal fun Modifier.border(width: Dp, color: Color, radius: Dp = 0.dp) =
    then(Decoration({ innerOutline(it, radius.value, width.value, color) }, foreground = true))

@Composable
internal fun Shadow(
    color: Color,
    radius: Dp,
    blur: Dp,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier
            .fillMaxSize()
            .outset(blur)
    ) {
        val area = it.inset(blur.value)
        addShadow(area.x, area.y, area.width, area.height, radius.value, blur.value, color)
    }
}

@Composable
internal fun Chevron(
    size: Dp,
    progress: Float,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.fillMaxSize()) {
        addChevronTriangle(it.x + it.width / 2, it.y + it.height / 2, size.value, progress, color)
    }
}

/** 绘制时再取纹理，异步加载的头像无需触发重组。 */
@Composable
internal fun Image(
    modifier: Modifier = Modifier,
    tint: Color = Color.WHITE,
    texture: () -> Render2DTexture?,
) {
    Canvas(modifier = modifier.fillMaxSize()) { area ->
        val image = texture() ?: return@Canvas
        addTexture(image, area.x, area.y, area.width, area.height, u0 = 0f, v0 = 0f, u1 = 1f, v1 = 1f, color = tint)
    }
}

/** 输入框在未聚焦时省略长文本，编辑时水平滚动，始终让插入符可见。 */
@Composable
internal fun FieldText(
    text: String,
    cursor: Int?,
    size: Float,
    color: Color,
    horizontalInset: Dp,
    modifier: Modifier = Modifier,
    largeSize: Float = size,
) {
    Canvas(modifier = modifier.fillMaxSize()) { box ->
        val line = box.padSides(horizontalInset.value)
        val font = if (box.height > 24f) largeSize else size
        if (cursor == null) ellipsizedText(line, text, font, color)
        else {
            val caret = textMetrics.getWidth(text.take(cursor + 1), font)
            val offset = (caret - line.width).coerceAtLeast(0f)
            caption(line.copy(x = line.x - offset), text, font, color, Alignment.CenterStart)
        }
    }
}

@Composable
internal fun HorizontalDivider(
    color: Color,
    thickness: Dp,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.Center,
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(thickness)
    ) {
        fill(ComposeLayout.box(it, it.width, thickness.value, alignment), color, 0f)
    }
}

internal fun Bounds.padSides(padding: Float) =
    ComposeLayout.box(this, width - padding * 2, height, Alignment.Center)

/** Lumin 沿路径居中描边。把路径内收半个线宽，让外沿与填充圆角重合，避免被控件裁剪。 */
internal fun Canvas2D.innerOutline(area: Bounds, radius: Float, width: Float, color: Color) {
    val half = width * 0.5f
    val path = area.inset(half)
    if (path.width <= 0f || path.height <= 0f) return
    addOutline(path.x, path.y, path.width, path.height, (radius - half).coerceAtLeast(0f), width, color)
}

/** 按 Unicode 码点截断，避免在代理对之间插入省略号。 */
internal fun ellipsize(text: String, width: Float, measure: (String) -> Float): String {
    if (text.isEmpty() || width <= 0f) return ""
    if (measure(text) <= width) return text
    if (measure("…") > width) return ""
    var low = 0
    var high = text.codePointCount(0, text.length)
    fun prefix(count: Int) = text.take(text.offsetByCodePoints(0, count)) + "…"
    while (high - low > 1) {
        val mid = (low + high) / 2
        if (measure(prefix(mid)) <= width) low = mid else high = mid
    }
    return prefix(low)
}

private fun Canvas2D.ellipsizedText(
    area: Bounds, text: String, size: Float, color: Color, align: Alignment = Alignment.CenterStart,
    shadow: Boolean = false, fontLoader: TtfFontLoader? = null,
) {
    val visible = ellipsize(text, area.width) {
        textMetrics.getWidth(it, size, fontLoader ?: StaticFontLoader.DEFAULT_REGULAR)
    }
    if (visible.isNotEmpty()) {
        caption(area, visible, size, color, align, shadow = shadow, fontLoader = fontLoader)
    }
}

internal fun Canvas2D.fill(area: Bounds, color: Color, radius: Float = 5f) {
    addRoundRect(area.x, area.y, area.width, area.height, minOf(radius, area.height / 2, area.width / 2), color)
}
