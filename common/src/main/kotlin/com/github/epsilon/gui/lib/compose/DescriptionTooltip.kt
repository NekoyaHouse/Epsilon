package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.kernel.render.animation.Easing
import java.awt.Color

internal data class TooltipEntry(
    val owner: Any,
    val title: String?,
    val text: String,
)

internal class TooltipController {
    private val active = ArrayList<TooltipEntry>()
    var current by mutableStateOf<TooltipEntry?>(null)
        private set

    fun show(owner: Any, title: String?, text: String) {
        active.removeAll { it.owner === owner }
        active.add(TooltipEntry(owner, title, text))
        current = active.lastOrNull()
    }

    fun hide(owner: Any) {
        if (active.removeAll { it.owner === owner }) {
            current = active.lastOrNull()
        }
    }
}

internal val LocalTooltip = staticCompositionLocalOf<TooltipController?> { null }

@Composable
internal fun BindTooltip(
    owner: Any,
    hovered: Boolean,
    description: String?,
    title: String? = null,
) {
    val controller = LocalTooltip.current ?: return
    val text = description?.takeIf { it.isNotBlank() }
    DisposableEffect(controller, owner, hovered, text, title) {
        if (hovered && text != null) {
            controller.show(owner, title, text)
        } else {
            controller.hide(owner)
        }
        onDispose {
            controller.hide(owner)
        }
    }
}

/**
 * 仅在存在非空说明文本时附加悬停检测并绑定说明浮层；无说明时不增加任何节点或状态开销。
 */
@Composable
internal fun Modifier.descriptionTooltip(
    owner: Any,
    description: String?,
    title: String? = null,
): Modifier {
    val text = description?.takeIf { it.isNotBlank() } ?: return this
    val hover = rememberHoverState()
    BindTooltip(owner = owner, hovered = hover.hovered, description = text, title = title)
    return this.hoverable(hover)
}

private const val TOOLTIP_MAX_WIDTH = 176f
private const val TOOLTIP_PADDING_X = 7f
private const val TOOLTIP_PADDING_Y = 5.5f
private const val TOOLTIP_RADIUS = 7f
private const val TOOLTIP_TITLE_SIZE = 6.2f
private const val TOOLTIP_BODY_SIZE = 5.8f
private const val TOOLTIP_TITLE_GAP = 2.5f
private const val TOOLTIP_LINE_GAP = 2f
private const val TOOLTIP_SHOW_DELAY_MS = 220L
private const val TOOLTIP_FADE_IN_MS = 130L
private const val TOOLTIP_FADE_OUT_MS = 90L
private const val TOOLTIP_CURSOR_OFFSET_X = 10f
private const val TOOLTIP_CURSOR_OFFSET_Y = 12f
private const val TOOLTIP_VIEWPORT_MARGIN = 6f

/**
 * 在屏幕顶层渲染模块的悬停说明气泡，脱离列表裁剪区域与面板入场变换。
 */
@Composable
internal fun DescriptionTooltipHost(
    viewport: Bounds,
    content: @Composable () -> Unit,
) {
    val controller = remember { TooltipController() }
    CompositionLocalProvider(LocalTooltip provides controller) {
        content()
    }

    val active = controller.current
    var displayed by remember { mutableStateOf<TooltipEntry?>(null) }
    var wasVisible by remember { mutableStateOf(false) }

    val target = if (active != null) 1f else 0f
    val delay = if (active != null && !wasVisible) TOOLTIP_SHOW_DELAY_MS else 0L
    val duration = if (active != null) TOOLTIP_FADE_IN_MS else TOOLTIP_FADE_OUT_MS
    val alpha = motion(target, duration, delay = delay, easing = Easing.EASE_OUT_CUBIC)

    SideEffect {
        if (active != null) {
            displayed = active
        } else if (alpha <= 0.01f) {
            displayed = null
        }
        wasVisible = alpha > 0.05f
    }

    val entry = active ?: displayed ?: return
    if (alpha <= 0.01f) return

    val pointer = LocalScene.current.pointer
    if (!pointer.x.isFinite() || !pointer.y.isFinite() || pointer.x < 0f || pointer.y < 0f) return

    val title = entry.title?.takeIf { it.isNotBlank() }
    val innerMaxWidth =
        (minOf(TOOLTIP_MAX_WIDTH, viewport.width - TOOLTIP_VIEWPORT_MARGIN * 2f) - TOOLTIP_PADDING_X * 2f)
            .coerceAtLeast(48f)

    val lines = observe {
        wrapText(entry.text, innerMaxWidth) { textMetrics.getWidth(it, TOOLTIP_BODY_SIZE) }
    }
    if (lines.isEmpty()) return

    val titleWidth = if (title != null) {
        observe { textMetrics.getWidth(title, TOOLTIP_TITLE_SIZE, StaticFontLoader.DEFAULT_BOLD) }
            .coerceAtMost(innerMaxWidth)
    } else 0f
    val bodyWidth = observe {
        lines.maxOfOrNull { textMetrics.getWidth(it, TOOLTIP_BODY_SIZE) } ?: 0f
    }.coerceAtMost(innerMaxWidth)
    val contentWidth = maxOf(titleWidth, bodyWidth)

    val titleHeight = if (title != null) {
        observe { textMetrics.getHeight(TOOLTIP_TITLE_SIZE, StaticFontLoader.DEFAULT_BOLD) }
    } else 0f
    val lineHeight = observe { textMetrics.getHeight(TOOLTIP_BODY_SIZE) }
    val bodyHeight = lines.size * lineHeight + (lines.size - 1).coerceAtLeast(0) * TOOLTIP_LINE_GAP
    val totalHeight = TOOLTIP_PADDING_Y * 2f +
            (if (title != null) titleHeight + TOOLTIP_TITLE_GAP else 0f) +
            bodyHeight
    val totalWidth = contentWidth + TOOLTIP_PADDING_X * 2f

    val safe = viewport.inset(TOOLTIP_VIEWPORT_MARGIN)
    val preferredX = if (pointer.x + TOOLTIP_CURSOR_OFFSET_X + totalWidth <= safe.right()) {
        pointer.x + TOOLTIP_CURSOR_OFFSET_X
    } else {
        pointer.x - totalWidth - 8f
    }
    val preferredY = if (pointer.y + TOOLTIP_CURSOR_OFFSET_Y + totalHeight <= safe.bottom()) {
        pointer.y + TOOLTIP_CURSOR_OFFSET_Y
    } else {
        pointer.y - totalHeight - 8f
    }
    val clampedX = preferredX.coerceIn(safe.x, maxOf(safe.x, safe.right() - totalWidth))
    val clampedY = preferredY.coerceIn(safe.y, maxOf(safe.y, safe.bottom() - totalHeight))
    val lift = (1f - alpha) * 3f
    val card = Bounds(clampedX, clampedY + lift, totalWidth, totalHeight)

    CompositionLocalProvider(LocalEntrance provides Entrance.None) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val shadowColor = MD3Theme.shadow(MD3Theme.FLOATING_LABEL_SHADOW_ALPHA, alpha)
            addShadow(
                card.x, card.y, card.width, card.height,
                TOOLTIP_RADIUS, MD3Theme.FLOATING_LABEL_SHADOW_BLUR, shadowColor
            )
            val surface = MD3Theme.withAlpha(MD3Theme.SURFACE_CONTAINER_HIGHEST, (242 * alpha).toInt())
            fill(card, surface, TOOLTIP_RADIUS)
            val outline = MD3Theme.withAlpha(MD3Theme.OUTLINE_VARIANT, (175 * alpha).toInt())
            innerOutline(card, TOOLTIP_RADIUS, 0.7f, outline)

            var y = card.y + TOOLTIP_PADDING_Y
            val textX = card.x + TOOLTIP_PADDING_X
            if (title != null) {
                val titleColor = MD3Theme.withAlpha(MD3Theme.TEXT_PRIMARY, (255 * alpha).toInt())
                val titleText = ellipsize(title, contentWidth) {
                    textMetrics.getWidth(it, TOOLTIP_TITLE_SIZE, StaticFontLoader.DEFAULT_BOLD)
                }
                caption(
                    Bounds(textX, y, contentWidth, titleHeight),
                    titleText,
                    TOOLTIP_TITLE_SIZE,
                    titleColor,
                    Alignment.CenterStart,
                    fontLoader = StaticFontLoader.DEFAULT_BOLD
                )
                y += titleHeight + TOOLTIP_TITLE_GAP
            }

            val bodyColor = MD3Theme.withAlpha(MD3Theme.TEXT_SECONDARY, (240 * alpha).toInt())
            for (line in lines) {
                caption(
                    Bounds(textX, y, contentWidth, lineHeight),
                    line,
                    TOOLTIP_BODY_SIZE,
                    bodyColor,
                    Alignment.CenterStart
                )
                y += lineHeight + TOOLTIP_LINE_GAP
            }
        }
    }
}

/**
 * 在面板详情区等固定容器内按当前宽度自动折行绘制多行说明文本。
 */
@Composable
internal fun WrappedDescriptionText(
    modifier: Modifier = Modifier,
    text: String,
    size: Float = 6.2f,
    color: Color = MD3Theme.TEXT_SECONDARY,
    lineGap: Float = 2f,
    maxLines: Int = 4,
) {
    val widthState = remember { WidthState() }
    val availableWidth = widthState.width
    val lineHeight = observe { textMetrics.getHeight(size) }
    val rawLines = observe {
        if (availableWidth <= 1f) listOf(text)
        else wrapText(text, availableWidth) { textMetrics.getWidth(it, size) }
    }
    val lines = if (rawLines.size <= maxLines) rawLines else buildList(maxLines) {
        for (i in 0 until maxLines - 1) add(rawLines[i])
        val tail = rawLines.drop(maxLines - 1).joinToString(" ")
        add(
            if (availableWidth <= 1f) tail
            else ellipsize(tail, availableWidth) { textMetrics.getWidth(it, size) }
        )
    }
    val totalHeight = (lines.size * lineHeight + (lines.size - 1).coerceAtLeast(0) * lineGap).coerceAtLeast(lineHeight)

    Canvas(
        modifier = modifier
            .then(widthState.modifier)
            .height(totalHeight.dp)
    ) { area ->
        var y = area.y
        for (line in lines) {
            caption(
                Bounds(area.x, y, area.width, lineHeight),
                line,
                size,
                color,
                Alignment.CenterStart
            )
            y += lineHeight + lineGap
        }
    }
}

/**
 * 按最大逻辑宽度折行文本，兼容显式换行符、英文按词换行及中文/长串按 Unicode 码点折行。
 */
internal fun wrapText(
    text: String,
    maxWidth: Float,
    measure: (String) -> Float,
): List<String> {
    if (text.isBlank()) return emptyList()
    if (maxWidth <= 0f) return listOf(text.trim())

    val result = ArrayList<String>()
    val paragraphs = text.replace("\r\n", "\n").split('\n')

    for (rawParagraph in paragraphs) {
        val paragraph = rawParagraph.trim()
        if (paragraph.isEmpty()) continue
        if (measure(paragraph) <= maxWidth) {
            result.add(paragraph)
            continue
        }

        val current = StringBuilder()
        var index = 0
        while (index < paragraph.length) {
            val codePoint = paragraph.codePointAt(index)
            val charCount = Character.charCount(codePoint)

            if (Character.isWhitespace(codePoint)) {
                index += charCount
                if (current.isEmpty()) continue
                // 读取紧随其后的连续非空白词块，若整体能放下则连同空格一起追加，否则先换行。
                val nextStart = index
                while (index < paragraph.length && !Character.isWhitespace(paragraph.codePointAt(index))) {
                    index += Character.charCount(paragraph.codePointAt(index))
                }
                val token = paragraph.substring(nextStart, index)
                if (token.isEmpty()) continue
                val candidate = "$current $token"
                if (measure(candidate) <= maxWidth) {
                    current.append(' ').append(token)
                } else {
                    result.add(current.toString())
                    current.setLength(0)
                    appendTokenWrapped(token, maxWidth, measure, current, result)
                }
            } else {
                val start = index
                while (index < paragraph.length && !Character.isWhitespace(paragraph.codePointAt(index))) {
                    index += Character.charCount(paragraph.codePointAt(index))
                }
                val token = paragraph.substring(start, index)
                appendTokenWrapped(token, maxWidth, measure, current, result)
            }
        }
        if (current.isNotEmpty()) {
            result.add(current.toString())
        }
    }
    return result
}

private fun appendTokenWrapped(
    token: String,
    maxWidth: Float,
    measure: (String) -> Float,
    current: StringBuilder,
    output: MutableList<String>,
) {
    if (current.isEmpty() && measure(token) <= maxWidth) {
        current.append(token)
        return
    }
    var i = 0
    while (i < token.length) {
        val cp = token.codePointAt(i)
        val count = Character.charCount(cp)
        val ch = token.substring(i, i + count)
        val next = current.toString() + ch
        if (current.isNotEmpty() && measure(next) > maxWidth) {
            output.add(current.toString())
            current.setLength(0)
        }
        current.append(ch)
        i += count
    }
}
