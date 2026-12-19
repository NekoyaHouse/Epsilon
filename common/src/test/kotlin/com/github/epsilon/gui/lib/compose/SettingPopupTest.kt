package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.gui.dropdown.dropdownSettings
import com.github.epsilon.settings.impl.EnumSetting
import com.github.epsilon.settings.impl.StringListSetting
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.input.KeyEvent
import kotlin.test.*

class SettingPopupTest {
    private var time = 0L
    private enum class Mode { A, B, C, D, E, F }

    private fun ComposeScene.advance() = repeat(16) {
        time += 16_000_000L
        frame(time)
    }

    private fun ComposeScene.click(x: Float, y: Float) {
        assertTrue(press(Offset(x, y), InputConstants.MOUSE_BUTTON_LEFT))
        release(InputConstants.MOUSE_BUTTON_LEFT)
        advance()
    }

    @Test
    fun panelSelectsOffscreenModeAndReopens() {
        val setting = EnumSetting("Mode", Mode.A, null, null)
        ComposeScene().use { scene ->
            scene.viewport = Bounds(0f, 0f, 360f, 240f)
            scene.setContent {
                CompositionLocalProvider(LocalScene provides scene) {
                    SettingPopupHost(scene.viewport, scene.viewport) {
                        val open = LocalOpenPicker.current
                        val anchor = Bounds(260f, 200f, 40f, 16f)
                        Element(anchor, pickerClick { open(setting, anchor) })
                    }
                }
            }
            scene.advance()
            scene.click(280f, 210f)
            val point = Offset(220f, 180f)
            scene.root.hit(point) { it.scroll != null }!!.input!!.scroll!!(-1f)
            scene.advance()
            scene.click(point.x, point.y)
            assertEquals(Mode.F, setting.value)
            assertNull(scene.shortcuts)
            scene.click(280f, 210f)
            scene.click(220f, 80f)
            assertEquals(Mode.A, setting.value)
        }
    }

    @Test
    fun dropdownEditsListOutsidePanelAndRestoresTyping() {
        val setting = StringListSetting("Names", listOf("A", "B"), null)
        ComposeScene().use { scene ->
            var typed = ""
            scene.typeAhead = { typed += it }
            scene.viewport = Bounds(0f, 0f, 400f, 320f)
            scene.setContent {
                CompositionLocalProvider(LocalScene provides scene) {
                    SettingPopupHost(scene.viewport) {
                        val rows = Rows(spacing = 0f)
                        rows.dropdownSettings(listOf(setting), emptyList())
                        PlaceRows(Bounds(0f, 0f, 126f, 42f), rows)
                    }
                }
            }
            scene.advance()
            scene.click(40f, 21f)
            scene.typeAhead!!("x")
            assertEquals("", typed)
            fun field() = scene.root.children.last().children.single { it.input?.text != null }.input!!
            field().text!!(" C ")
            scene.advance()
            field().key!!(KeyEvent(InputConstants.KEY_RETURN, 0, 0, false))
            scene.advance()
            assertEquals(listOf("A", "B", "C"), setting.value)
            scene.click(318f, 90f)
            assertEquals(listOf("B", "A", "C"), setting.value)
            scene.click(335f, 110f)
            assertEquals(listOf("B", "C"), setting.value)
            scene.click(40f, 21f)
            scene.typeAhead!!("y")
            assertEquals("y", typed)
        }
    }
}
