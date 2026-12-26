package com.github.epsilon.gui.dropdown

import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.graphics.text.IconMapping
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr

@Composable
internal fun DropdownSearch(
    modifier: Modifier,
    value: String,
    focusId: Any,
    change: (String) -> Unit,
) {
    val host = LocalScene.current
    val interaction = rememberHoverState()
    val hover = motion(if (interaction.hovered) 1f else 0f, DropdownTheme.ANIM_HOVER)
    val radius = (DropdownTheme.SEARCH_HEIGHT / 2f).dp
    Field(
        modifier = modifier.hoverable(interaction),
        value = value,
        hint = observe { Tr.Gui.SEARCH.getTranslatedName() },
        focusId = focusId,
        content = { display, cursor ->
            val surface = if (cursor == null) MD3Theme.SURFACE_CONTAINER_HIGH else MD3Theme.SURFACE_CONTAINER_HIGHEST
            Row(
                modifier = Modifier.fillMaxSize()
                    .background(MD3Theme.hoverSurface(surface, MD3Theme.ON_SURFACE, hover), radius)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    modifier = Modifier.size(18.dp),
                    glyph = IconMapping.SEARCH,
                    size = 11f,
                    color = if (cursor == null) MD3Theme.ON_SURFACE else MD3Theme.PRIMARY
                )
                FieldText(
                    modifier = Modifier.weight(1f).fillMaxHeight().clipToBounds(),
                    text = display,
                    cursor = cursor,
                    size = 7.6f,
                    color = if (cursor == null && value.isEmpty()) MD3Theme.ON_SURFACE_VARIANT else MD3Theme.ON_SURFACE,
                    horizontalInset = 3.dp
                )
                if (value.isEmpty()) {
                    val keySurface = if (cursor == null) MD3Theme.SURFACE_CONTAINER_HIGHEST else MD3Theme.SECONDARY_CONTAINER
                    Text(
                        modifier = Modifier.height(15.dp).background(keySurface, 5.dp),
                        text = observe { Tr.Gui.DROPDOWN_HINT_SEARCH.getTranslatedName() },
                        size = 5.8f,
                        color = if (cursor == null) MD3Theme.ON_SURFACE_VARIANT else MD3Theme.ON_SECONDARY_CONTAINER,
                        horizontalInset = 6.dp,
                        ellipsis = true
                    )
                } else {
                    Icon(
                        modifier = Modifier.size(18.dp).clickable {
                            change("")
                            host.focus(host.root.findFocus(focusId))
                        },
                        glyph = IconMapping.CLOSE,
                        size = 10f,
                        color = MD3Theme.ON_SURFACE_VARIANT
                    )
                }
            }
        },
        change = change
    )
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
    moduleRow: Boolean = false,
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
            val bound = moduleRow && code != KeybindUtils.NONE
            val emphasis = if (bound) 1f else active
            val base = MD3Theme.lerp(MD3Theme.SURFACE_CONTAINER, MD3Theme.SURFACE_CONTAINER_HIGHEST, emphasis)
            val surface = if (listening) DropdownTheme.keybindSurface(true)
            else MD3Theme.lerp(base, MD3Theme.TEXT_PRIMARY, 0.1f * hover)
            val outline =
                if (listening) MD3Theme.PRIMARY else MD3Theme.withAlpha(MD3Theme.OUTLINE, 38 + (92 * hover).toInt())
            val key = if (!listening && KeybindUtils.isMouseButton(code)) "M${KeybindUtils.decodeMouseButton(code)}"
            else text.uppercase()
            val font = (if (key.length >= 3) 4.9f else 5.5f) * scale
            val color = if (moduleRow && !bound && !listening) MD3Theme.ON_SURFACE_VARIANT
            else DropdownTheme.keybindText(listening)
            val face = if (bound && !listening) StaticFontLoader.DEFAULT_BOLD else StaticFontLoader.DEFAULT_REGULAR
            Text(
                modifier = Modifier
                    .fillMaxSize()
                    .background(surface, radius)
                    .border((0.65f * scale).dp, outline, radius),
                text = key,
                size = font,
                fontLoader = face,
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
                        modifier = Modifier.size(textMetrics.getWidth(key, font, face).dp, (0.75f * scale).dp),
                        color = color,
                        radius = 5.dp
                    )
                }
            }
        },
        update = update
    )
}
