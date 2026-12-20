package com.github.epsilon.gui.dropdown

import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.github.epsilon.graphics.render2d.Canvas2D
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.kernel.client.KeybindUtils
import java.awt.Color

internal fun Bounds.padSides(padding: Float) =
    ComposeLayout.box(this, width - padding * 2, height, Alignment.Center)

/** Lumin 沿路径居中描边。把路径内收半个线宽，让外沿与填充圆角重合，避免被控件裁剪。 */
internal fun Canvas2D.dropdownOutline(area: Bounds, radius: Float, width: Float, color: Color) {
    val half = width * 0.5f
    val path = area.inset(half)
    if (path.width <= 0f || path.height <= 0f) return
    addOutline(path.x, path.y, path.width, path.height, (radius - half).coerceAtLeast(0f), width, color)
}

internal fun Canvas2D.dropdownText(
    area: Bounds, text: String, size: Float, color: Color, align: Alignment = Alignment.CenterStart,
) {
    if (text.isEmpty() || area.width <= 0f) return
    if (textMetrics.getWidth(text, size) <= area.width) {
        caption(area, text, size, color, align)
        return
    }
    if (textMetrics.getWidth("…", size) > area.width) return
    var low = 0
    var high = text.codePointCount(0, text.length)
    fun prefix(count: Int) = text.take(text.offsetByCodePoints(0, count)) + "…"
    while (high - low > 1) {
        val mid = (low + high) / 2
        if (textMetrics.getWidth(prefix(mid), size) <= area.width) low = mid else high = mid
    }
    caption(area, prefix(low), size, color, align)
}

@Composable
internal fun DropdownField(
    modifier: Modifier = Modifier,
    value: String,
    hint: String,
    scale: Float,
    focusId: Any? = null,
    change: (String) -> Unit,
) {
    val interaction = rememberHoverState()
    val hover = motion(if (interaction.hovered) 1f else 0f, DropdownTheme.ANIM_HOVER)
    Field(
        modifier = modifier.hoverable(interaction),
        value = value,
        hint = hint,
        focusId = focusId,
        paint = { box, display, cursor ->
            val focused = cursor != null
            val radius = DropdownTheme.INPUT_RADIUS * scale
            fill(box, MD3Theme.filledFieldSurface(focused, hover), radius)
            dropdownOutline(
                box,
                radius,
                (if (focused) 1f else 0.65f) * scale,
                MD3Theme.filledFieldIndicator(focused, hover)
            )
            val line = box.padSides(5f * scale)
            val color = if (!focused && value.isBlank()) MD3Theme.TEXT_MUTED else DropdownTheme.inputText()
            val size = 6.7f * scale
            if (cursor != null) {
                val caret = textMetrics.getWidth(display.take(cursor + 1), size)
                caption(
                    line.copy(x = line.x - (caret - line.width).coerceAtLeast(0f)),
                    display,
                    size,
                    color,
                    Alignment.CenterStart
                )
            } else dropdownText(line, display, size, color)
        },
        change = change
    )
}

@Composable
internal fun DropdownButton(
    modifier: Modifier = Modifier,
    title: String,
    scale: Float,
    active: Boolean = false,
    align: Alignment = Alignment.Center,
    size: Float = 6.5f,
    click: (Int) -> Unit,
) {
    val interaction = rememberHoverState()
    val hover = motion(if (interaction.hovered) 1f else 0f, DropdownTheme.ANIM_HOVER)
    Control(
        modifier = modifier.hoverable(interaction),
        events = Events(press = { _, button -> click(button) }),
        paint = {
            val bg = if (active) DropdownTheme.moduleEnabled(hover)
            else MD3Theme.hoverSurface(MD3Theme.SURFACE_CONTAINER_HIGH, MD3Theme.ON_SURFACE, hover)
            fill(it, bg, DropdownTheme.BUTTON_RADIUS * scale)
            val ink = if (active) MD3Theme.ON_PRIMARY_CONTAINER else MD3Theme.TEXT_PRIMARY
            dropdownText(it.padSides(4f * scale), title, size * scale, ink, align)
        }
    )
}

@Composable
internal fun DropdownBinding(
    modifier: Modifier = Modifier,
    code: Int,
    scale: Float,
    active: Float = 0f,
    hold: Boolean = false,
    toggleMode: (() -> Unit)? = null,
    clearOnEscape: Boolean = false,
    update: (Int) -> Unit,
) {
    val interaction = rememberHoverState()
    val hover = motion(if (interaction.hovered) 1f else 0f, DropdownTheme.ANIM_HOVER)
    Binding(
        modifier = modifier.hoverable(interaction),
        code = code,
        toggleMode = toggleMode,
        clearOnEscape = clearOnEscape,
        paint = { box, text, listening ->
            val radius = DropdownTheme.KEYBIND_RADIUS * scale
            val base = MD3Theme.lerp(MD3Theme.SURFACE_CONTAINER, MD3Theme.SURFACE_CONTAINER_HIGHEST, active)
            val surface = if (listening) DropdownTheme.keybindSurface(true)
            else MD3Theme.lerp(base, MD3Theme.TEXT_PRIMARY, 0.1f * hover)
            val outline =
                if (listening) MD3Theme.PRIMARY else MD3Theme.withAlpha(MD3Theme.OUTLINE, 38 + (92 * hover).toInt())
            fill(box, surface, radius)
            dropdownOutline(box, radius, 0.65f * scale, outline)
            val key = if (!listening && KeybindUtils.isMouseButton(code)) "M${KeybindUtils.decodeMouseButton(code) + 1}"
            else text.uppercase()
            val font = (if (key.length >= 3) 4.9f else 5.5f) * scale
            val color = DropdownTheme.keybindText(listening)
            dropdownText(box.padSides(2f * scale), key, font, color, Alignment.Center)
            if (hold && !listening) {
                val underline = ComposeLayout.box(
                    box.inset(2f * scale),
                    textMetrics.getWidth(key, font),
                    0.75f * scale,
                    Alignment.BottomCenter
                )
                fill(underline, color)
            }
        },
        update = update
    )
}
