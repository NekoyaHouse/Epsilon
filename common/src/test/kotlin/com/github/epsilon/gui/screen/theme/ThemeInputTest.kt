package com.github.epsilon.gui.screen.theme

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.ThemeKey
import com.github.epsilon.gui.theme.ThemeProfile
import com.github.epsilon.modules.impl.ClientSetting.ThemeMode
import com.github.epsilon.modules.impl.ClientSetting.ThemePreset
import com.mojang.blaze3d.platform.InputConstants
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ThemeInputTest {
    @Test
    fun scaledChannelCommitsPreviewOnBlurAndSupportsUndo() = ComposeScene().use { scene ->
        val key = ThemeKey(ThemePreset.TonalSpot, ThemeMode.Dark)
        val initial = ThemeProfile(key, emptyMap())
        val editor = ThemeEditorState(initial)
        val chrome = editor.original(key)
        val focus = mutableListOf<Boolean>()
        val input = object : ThemeTextInput {
            override var clipboard = ""
            override fun focus(active: Boolean) {
                focus.add(active)
            }
        }
        scene.viewport = Bounds(0f, 0f, 320f, 200f)
        scene.setContent {
            CompositionLocalProvider(
                LocalScene provides scene,
                LocalThemeTextInput provides input,
                LocalEntrance provides Entrance(0.5f, 12f, 18f)
            ) {
                ColorInput(
                    modifier = Modifier
                        .offset(20.dp, 40.dp)
                        .size(42.dp, 22.dp),
                    editor = editor,
                    chrome = chrome,
                    channel = Channel.A
                )
            }
        }
        scene.frame(1)
        assertTrue(scene.press(Offset(32f, 42f), InputConstants.MOUSE_BUTTON_LEFT))
        assertEquals(Channel.A, scene.focused?.input?.focusId)
        assertNotNull(scene.focused?.input?.text).invoke("128")
        scene.frame(2)
        assertEquals(128, editor.currentColor.alpha)
        assertEquals(initial, editor.draft)
        scene.press(Offset.Zero, InputConstants.MOUSE_BUTTON_LEFT)
        assertEquals(listOf(true, false), focus)
        assertEquals(128, editor.draft.edits.getValue(key).getValue(editor.role).alpha)
        editor.undo()
        assertEquals(initial, editor.draft)
        editor.redo()
        assertEquals(128, editor.currentColor.alpha)
    }
}
