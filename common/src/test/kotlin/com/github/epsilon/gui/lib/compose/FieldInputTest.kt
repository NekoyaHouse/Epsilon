package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.input.InputQuirks
import net.minecraft.client.input.KeyEvent
import kotlin.test.Test
import kotlin.test.assertEquals

class FieldInputTest {
    @Test
    fun commitsWholeWordBeforeNextFrame() {
        assertEquals("输入法", edit("") { commit("输入法") })
    }

    @Test
    fun insertsAtCurrentCursorAndBackspacesOneCodePoint() {
        val result = edit("前后") {
            val press = checkNotNull(key)
            press(KeyEvent(InputConstants.KEY_LEFT, 0, 0, false))
            commit("中文𠀀")
            press(KeyEvent(InputConstants.KEY_BACKSPACE, 0, 0, false))
        }
        assertEquals("前中文后", result)
    }

    @Test
    fun replacesSelectionOnlyOnce() {
        val result = edit("原文") {
            checkNotNull(key)(KeyEvent(InputConstants.KEY_A, 'a'.code, InputQuirks.EDIT_SHORTCUT_KEY_MODIFIER, false))
            commit("新内容")
        }
        assertEquals("新内容", result)
    }

    @Test
    fun rejectedCharactersDoNotSurviveIntoNextFrame() = ComposeScene().use { scene ->
        var value by mutableStateOf("已满")
        scene.setContent {
            CompositionLocalProvider(LocalScene provides scene) {
                Field(value = value, hint = "", content = { _, _ -> }) { if (it.length <= 2) value = it }
            }
        }
        fun input() = checkNotNull(scene.root.children.single().input)
        repeat(2) {
            input().commit("字")
            scene.frame(System.nanoTime())
        }
        checkNotNull(input().key)(KeyEvent(InputConstants.KEY_BACKSPACE, 0, 0, false))
        assertEquals("已", value)
    }

    private fun edit(initial: String, events: Events.() -> Unit) = ComposeScene().use { scene ->
        var value by mutableStateOf(initial)
        scene.setContent {
            CompositionLocalProvider(LocalScene provides scene) {
                Field(value = value, hint = "", content = { _, _ -> }) { value = it }
            }
        }

        checkNotNull(scene.root.children.single().input).events()
        value
    }

    private fun Events.commit(word: String) {
        val send = checkNotNull(text)
        word.codePoints().forEach { send(Character.toString(it)) }
    }
}
