package com.github.epsilon.gui.screen.theme

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.gui.dropdown.dropdownOutline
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
import com.github.epsilon.assets.i18n.EpsilonTranslations.ThemeEditor as Text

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
    area: Bounds, editor: ThemeEditorState, chrome: MD3ColorScheme, channel: Channel? = null,
) {
    val host = LocalScene.current
    val textInput = LocalThemeTextInput.current
    val color = editor.currentColor
    val id = channel ?: HexField
    val hex = channel == null
    var buffer by remember { mutableStateOf<String?>(null) }
    var cursor by remember { mutableIntStateOf(0) }
    var selectAll by remember { mutableStateOf(false) }
    val hover = hoverAt(area)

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
    Element(
        area, Events(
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
        ), {
            val outline = when {
                invalid -> chrome[ERROR]
                buffer != null -> chrome[PRIMARY]
                else -> MD3Theme.lerp(chrome[OUTLINE], chrome[ON_SURFACE], hover)
            }
            dropdownOutline(it, 6f, if (buffer != null) 1f else 0.6f, outline)
            val line = if (hex) area.copy(x = area.x + 29f, width = area.width - 54f) else area
            val display = if (hex) "#$value" else value
            val ink = chrome[if (selectAll) ON_PRIMARY_CONTAINER else ON_SURFACE]
            if (selectAll) fill(line.inset(3f), chrome[PRIMARY_CONTAINER], 4f)
            caption(line, display, 8f, ink)
            if (buffer != null && !selectAll) {
                val left = line.x + (line.width - textMetrics.getWidth(display, 8f)) / 2
                val prefix = display.take(cursor + if (hex) 1 else 0)
                val x = left + textMetrics.getWidth(prefix, 8f)
                fill(Bounds(x, line.y + 5f, 0.9f, line.height - 10f), chrome[PRIMARY], 0f)
            }
            if (hex) {
                caption(area.copy(width = 31f), Text.HEX.getTranslatedName(), 6.7f, chrome[ON_SURFACE_VARIANT])
            }
        }) {
        if (hex) {
            val copy = area.copy(x = area.right() - 25f, width = 25f)
            val copyHover = hoverAt(copy)
            Element(copy, pickerClick { textInput.clipboard = editor.currentColor.toHex() }, {
                fill(it.inset(2f), MD3Theme.hoverLayer(chrome[ON_SURFACE], copyHover), 10f)
                caption(it, IconChars.CONTENT_COPY, 10f, chrome[PRIMARY], icon = true)
            })
        }
    }
    if (hex) {
        Element(Bounds(area.right() + 8f, area.y, 94f, area.height), paint = {
            if (invalid) {
                fill(it, chrome[ERROR_CONTAINER], 6f)
                val hint = Text.INVALID.getTranslatedName()
                val size = minOf(6.4f, (it.width - 8f) / textMetrics.getWidth(hint, 1f))
                caption(it, hint, size, chrome[ON_ERROR_CONTAINER])
            } else {
                caption(it.copy(width = 56f), Text.OPACITY.getTranslatedName(), 7.4f, chrome[ON_SURFACE_VARIANT])
                val percent = (color.alpha * 100f / 255).roundToInt()
                caption(it, "$percent%", 8f, chrome[ON_SURFACE], Alignment.CenterEnd)
            }
        })
    }
}
