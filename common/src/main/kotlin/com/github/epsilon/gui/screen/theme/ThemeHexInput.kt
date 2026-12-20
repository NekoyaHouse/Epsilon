package com.github.epsilon.gui.screen.theme

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import com.github.epsilon.assets.i18n.EpsilonTranslations.ThemeEditor as Text
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.gui.dropdown.dropdownOutline
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.panel.utils.IMEFocusHelper
import com.github.epsilon.gui.theme.*
import com.github.epsilon.gui.theme.ThemeRole.*
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.mojang.blaze3d.platform.InputConstants
import java.awt.Color

internal interface ThemeTextInput {
    var clipboard: String
    fun focus(active: Boolean)
}

internal val LocalThemeTextInput = staticCompositionLocalOf<ThemeTextInput> {
    object : ThemeTextInput {
        override var clipboard: String
            get() = mc.keyboardHandler.clipboard
            set(value) { mc.keyboardHandler.clipboard = value }

        override fun focus(active: Boolean) {
            if (active) IMEFocusHelper.activate() else IMEFocusHelper.deactivate()
        }
    }
}

/** 点击后全选。一个输入会话共用一条撤销记录，未完成的十六进制值不会提交。 */
@Composable
internal fun HexInput(area: Bounds, editor: ThemeEditorState, color: Color, chrome: MD3ColorScheme) {
    val host = LocalScene.current
    val textInput = LocalThemeTextInput.current
    var buffer by remember { mutableStateOf<String?>(null) }
    var cursor by remember { mutableIntStateOf(0) }
    var selectAll by remember { mutableStateOf(false) }
    val copy = area.copy(x = area.right() - 24f, width = 24f)
    val hover = hoverAt(copy)

    fun edit(text: String, next: Int) {
        buffer = text
        cursor = next
        selectAll = false
        editor.previewColor(parseThemeColor(text))
    }

    fun insert(value: String) {
        val input = value.trim().removePrefix("#").uppercase()
        if (input.isEmpty() || !input.all { it in '0'..'9' || it in 'A'..'F' }) return
        val before = if (selectAll) "" else buffer.orEmpty()
        val index = if (selectAll) 0 else cursor
        if (before.length + input.length <= 8) edit(before.take(index) + input + before.drop(index), index + input.length)
    }

    val value = buffer ?: color.toHex().drop(1)
    val invalid = buffer != null && parseThemeColor(value) == null
    Element(area, Events(
        acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT },
        press = { _, _ -> selectAll = true },
        focus = { focused ->
            if (focused) {
                buffer = editor.preview[editor.role].toHex().drop(1)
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
                event.isConfirmation -> if (parseThemeColor(text) != null) host.focus(null)
                event.isSelectAll -> selectAll = true
                event.isPaste -> insert(textInput.clipboard)
                event.isCopy || event.isCut -> {
                    textInput.clipboard = "#$text"
                    if (event.isCut) edit("", 0)
                }
                event.hasControlDownWithQuirk() -> return@Events false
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
        fill(it, chrome[SURFACE_CONTAINER_HIGHEST], 8f)
        val outline = when {
            invalid -> ERROR
            buffer != null -> PRIMARY
            else -> OUTLINE
        }
        dropdownOutline(it, 8f, if (buffer != null) 1f else 0.6f, chrome[outline])
        val line = area.copy(x = area.x + 7f, width = area.width - 33f)
        val code = "#$value"
        if (selectAll) fill(line.inset(2f), chrome[PRIMARY_CONTAINER], 4f)
        val display = if (buffer != null && !selectAll) code.take(cursor + 1) + "|" + code.drop(cursor + 1) else code
        caption(line, display, 7.4f, chrome[if (selectAll) ON_PRIMARY_CONTAINER else ON_SURFACE], Alignment.Center)
    }) {
        Element(copy, pickerClick { textInput.clipboard = editor.preview[editor.role].toHex() }, {
            fill(it.inset(2f), MD3Theme.hoverLayer(chrome[ON_SURFACE], hover), 6f)
            caption(it, IconChars.CONTENT_COPY, 10f, chrome[PRIMARY], icon = true)
        })
    }
    if (invalid) {
        Element(Bounds(441f, 275f, 99f, 26f), paint = {
            fill(it, chrome[ERROR_CONTAINER], 7f)
            val hint = Text.INVALID.getTranslatedName()
            val size = minOf(6.4f, 92f / textMetrics.getWidth(hint, 1f))
            caption(it, hint, size, chrome[ON_ERROR_CONTAINER])
        })
    }
}
