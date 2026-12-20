package com.github.epsilon.gui.dropdown

import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.kernel.client.KeybindUtils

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
        content = { display, cursor ->
            val focused = cursor != null
            val radius = (DropdownTheme.INPUT_RADIUS * scale).dp
            FieldText(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MD3Theme.filledFieldSurface(focused, hover), radius)
                    .border(
                        ((if (focused) 1f else 0.65f) * scale).dp,
                        MD3Theme.filledFieldIndicator(focused, hover),
                        radius
                    ),
                text = display,
                cursor = cursor,
                size = 6.7f * scale,
                color = if (!focused && value.isBlank()) MD3Theme.TEXT_MUTED else DropdownTheme.inputText(),
                horizontalInset = (5f * scale).dp
            )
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
    val bg = if (active) DropdownTheme.moduleEnabled(hover)
    else MD3Theme.hoverSurface(MD3Theme.SURFACE_CONTAINER_HIGH, MD3Theme.ON_SURFACE, hover)
    Text(
        modifier = modifier
            .fillMaxSize()
            .hoverable(interaction)
            .events(Events(press = { _, button -> click(button) }))
            .background(bg, (DropdownTheme.BUTTON_RADIUS * scale).dp),
        text = title,
        size = size * scale,
        color = if (active) MD3Theme.ON_PRIMARY_CONTAINER else MD3Theme.TEXT_PRIMARY,
        alignment = align,
        ellipsis = true,
        horizontalInset = (4f * scale).dp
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
        content = { text, listening ->
            val radius = (DropdownTheme.KEYBIND_RADIUS * scale).dp
            val base = MD3Theme.lerp(MD3Theme.SURFACE_CONTAINER, MD3Theme.SURFACE_CONTAINER_HIGHEST, active)
            val surface = if (listening) DropdownTheme.keybindSurface(true)
            else MD3Theme.lerp(base, MD3Theme.TEXT_PRIMARY, 0.1f * hover)
            val outline =
                if (listening) MD3Theme.PRIMARY else MD3Theme.withAlpha(MD3Theme.OUTLINE, 38 + (92 * hover).toInt())
            val key = if (!listening && KeybindUtils.isMouseButton(code)) "M${KeybindUtils.decodeMouseButton(code) + 1}"
            else text.uppercase()
            val font = (if (key.length >= 3) 4.9f else 5.5f) * scale
            val color = DropdownTheme.keybindText(listening)
            Text(
                modifier = Modifier
                    .fillMaxSize()
                    .background(surface, radius)
                    .border((0.65f * scale).dp, outline, radius),
                text = key,
                size = font,
                color = color,
                ellipsis = true,
                horizontalInset = (2f * scale).dp
            )
            if (hold && !listening) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding((2f * scale).dp),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    RoundRect(
                        modifier = Modifier.size(textMetrics.getWidth(key, font).dp, (0.75f * scale).dp),
                        color = color,
                        radius = 5.dp
                    )
                }
            }
        },
        update = update
    )
}
