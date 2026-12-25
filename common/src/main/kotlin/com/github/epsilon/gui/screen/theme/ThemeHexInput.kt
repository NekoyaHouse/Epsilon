package com.github.epsilon.gui.screen.theme

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.graphics.text.IconMapping
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.panel.utils.IMEFocusHelper
import com.github.epsilon.gui.theme.MD3ColorScheme
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.gui.theme.ThemeRole.*
import com.github.epsilon.gui.theme.parseThemeColor
import com.github.epsilon.gui.theme.toHex
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.mojang.blaze3d.platform.InputConstants
import java.awt.Color
import kotlin.math.roundToInt
import com.github.epsilon.assets.i18n.EpsilonTranslations.ThemeEditor as Tr

internal interface ThemeTextInput {
    var clipboard: String
    fun focus(active: Boolean)
}

internal val LocalThemeTextInput = staticCompositionLocalOf<ThemeTextInput> {
    object : ThemeTextInput {
        override var clipboard: String
            get() = mc.keyboardHandler.clipboard
            set(value) {
                mc.keyboardHandler.clipboard = value
            }

        override fun focus(active: Boolean) {
            if (active) IMEFocusHelper.activate() else IMEFocusHelper.deactivate()
        }
    }
}

private object HexField

private val fieldOrder = Channel.entries + HexField

/** RGBA 和 HEX 共用一次聚焦到离焦的预览。Esc 丢弃这一轮输入，未完成的值不会写入历史。 */
@Composable
internal fun ColorInput(
    modifier: Modifier = Modifier,
    editor: ThemeEditorState,
    chrome: MD3ColorScheme,
    channel: Channel? = null,
) {
    val host = LocalScene.current
    val textInput = LocalThemeTextInput.current
    val color = editor.currentColor
    val id = channel ?: HexField
    val hex = channel == null
    var buffer by remember { mutableStateOf<String?>(null) }
    var cursor by remember { mutableIntStateOf(0) }
    var selectAll by remember { mutableStateOf(false) }
    val interaction = rememberHoverState()
    val hover = editorHover(interaction)

    fun format(value: Color) = channel?.read(value)?.toString() ?: value.toHex().drop(1)

    fun edit(text: String, next: Int) {
        val number = if (hex) null else text.toIntOrNull()
        val normalized = if (number != null && number > 255) "255" else text
        buffer = normalized
        cursor = next.coerceAtMost(normalized.length)
        selectAll = false
        editor.previewColor(
            if (channel == null) parseThemeColor(text)
            else number?.let { channel.replace(editor.currentColor, it) }
        )
    }

    fun insert(value: String) {
        val input = if (hex) value.trim().removePrefix("#").uppercase() else value.trim()
        if (input.isEmpty() || !input.all { it in '0'..'9' || hex && it in 'A'..'F' }) return
        val before = if (selectAll) "" else buffer.orEmpty()
        val index = if (selectAll) 0 else cursor
        val limit = if (hex) 8 else 3
        if (before.length + input.length <= limit) {
            edit(before.take(index) + input + before.drop(index), index + input.length)
        }
    }

    fun valid(text: String) = if (hex) parseThemeColor(text) != null else text.isNotEmpty()

    val value = buffer ?: format(color)
    val invalid = buffer != null && !valid(value)
    val events = Events(
        focusId = id,
        acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT },
        press = { _, _ -> selectAll = true },
        focus = { focused ->
            if (focused) {
                buffer = format(editor.currentColor)
                cursor = buffer!!.length
                selectAll = true
            } else {
                editor.finish()
                buffer = null
                selectAll = false
            }
            textInput.focus(focused)
        },
        text = ::insert,
        key = { event ->
            val text = buffer.orEmpty()
            when {
                event.isEscape -> {
                    editor.previewColor(null)
                    host.focus(null)
                }

                event.isConfirmation -> if (valid(text)) host.focus(null)

                event.isCycleFocus -> {
                    val step = if (event.hasShiftDown()) -1 else 1
                    val index = (fieldOrder.indexOf(id) + step).mod(fieldOrder.size)
                    host.focus(host.root.findFocus(fieldOrder[index]))
                }

                event.isSelectAll -> selectAll = true
                event.isPaste -> insert(textInput.clipboard)
                event.isCopy || event.isCut -> {
                    textInput.clipboard = if (hex) "#$text" else text
                    if (event.isCut) edit("", 0)
                }

                event.hasControlDownWithQuirk() -> return@Events false
                channel != null && (event.isUp || event.isDown) -> {
                    val step = if (event.hasShiftDown()) 10 else 1
                    val current = text.toIntOrNull() ?: channel.read(editor.currentColor)
                    val next = (current + if (event.isUp) step else -step).coerceIn(0, 255).toString()
                    edit(next, next.length)
                }

                event.key() == InputConstants.KEY_BACKSPACE || event.key() == InputConstants.KEY_DELETE -> {
                    val start = if (event.key() == InputConstants.KEY_BACKSPACE) cursor - 1 else cursor
                    if (selectAll) edit("", 0)
                    else if (start in text.indices) edit(text.removeRange(start, start + 1), start)
                }

                event.isLeft || event.isRight || event.key() == InputConstants.KEY_HOME || event.key() == InputConstants.KEY_END -> {
                    cursor = when {
                        event.key() == InputConstants.KEY_HOME || event.isLeft && selectAll -> 0
                        event.key() == InputConstants.KEY_END || event.isRight && selectAll -> text.length
                        event.isLeft -> (cursor - 1).coerceAtLeast(0)
                        else -> (cursor + 1).coerceAtMost(text.length)
                    }
                    selectAll = false
                }
            }
            true
        },
    )
    val outline = when {
        invalid -> chrome[ERROR]
        buffer != null -> chrome[PRIMARY]
        else -> MD3Theme.lerp(chrome[OUTLINE], chrome[ON_SURFACE], hover)
    }
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .hoverable(interaction)
                .border(if (buffer != null) 1.dp else 0.6.dp, outline, 6.dp),
            events = events
        ) {
            val display = if (hex) "#$value" else value
            val ink = chrome[if (selectAll) ON_PRIMARY_CONTAINER else ON_SURFACE]
            val line = if (hex) Modifier
                .fillMaxSize()
                .padding(29.dp, 0.dp, 25.dp, 0.dp) else Modifier.fillMaxSize()
            Text(
                modifier = line.drawBehind { if (selectAll) fill(it.inset(3f), chrome[PRIMARY_CONTAINER], 4f) },
                text = display,
                size = 8f,
                color = ink
            )
            if (buffer != null && !selectAll) {
                Canvas(modifier = line) {
                    val left = it.x + (it.width - textMetrics.getWidth(display, 8f)) / 2
                    val prefix = display.take(cursor + if (hex) 1 else 0)
                    val x = left + textMetrics.getWidth(prefix, 8f)
                    fill(Bounds(x, it.y + 5f, 0.9f, it.height - 10f), chrome[PRIMARY], 0f)
                }
            }
            if (hex) {
                Text(
                    modifier = Modifier
                        .width(31.dp)
                        .fillMaxHeight(),
                    text = observe { Tr.HEX.getTranslatedName() },
                    size = 6.7f,
                    color = chrome[ON_SURFACE_VARIANT]
                )
                val copy = rememberHoverState()
                val copyHover = editorHover(copy)
                Icon(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .width(25.dp)
                        .fillMaxHeight()
                        .hoverable(copy)
                        .clickable { textInput.clipboard = editor.currentColor.toHex() }
                        .padding(2.dp)
                        .background(MD3Theme.hoverLayer(chrome[ON_SURFACE], copyHover), 10.dp),
                    glyph = IconMapping.CONTENT_COPY,
                    size = 10f,
                    color = chrome[PRIMARY]
                )
            }
        }
        if (hex) {
            val hint = Modifier
                .width(94.dp)
                .fillMaxHeight()
            if (invalid) {
                val message = observe { Tr.INVALID.getTranslatedName() }
                Text(
                    modifier = hint.background(chrome[ERROR_CONTAINER], 6.dp),
                    text = message,
                    size = minOf(6.4f, 86f / textMetrics.getWidth(message, 1f)),
                    color = chrome[ON_ERROR_CONTAINER]
                )
            } else {
                Box(modifier = hint) {
                    Text(
                        modifier = Modifier
                            .width(56.dp)
                            .fillMaxHeight(),
                        text = observe { Tr.OPACITY.getTranslatedName() },
                        size = 7.4f,
                        color = chrome[ON_SURFACE_VARIANT]
                    )
                    val percent = (color.alpha * 100f / 255).roundToInt()
                    Text(
                        modifier = Modifier.fillMaxSize(),
                        text = "$percent%",
                        size = 8f,
                        color = chrome[ON_SURFACE],
                        alignment = Alignment.CenterEnd
                    )
                }
            }
        }
    }
}
