package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.gui.dropdown.dropdownSettings
import com.github.epsilon.gui.panel.ColorPopupHost
import com.github.epsilon.settings.impl.ColorSetting
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.input.KeyEvent
import java.awt.Color
import kotlin.test.*

class ColorPickerTest {
    private val left = InputConstants.MOUSE_BUTTON_LEFT
    private val right = InputConstants.MOUSE_BUTTON_RIGHT
    private var time = 0L

    private fun ComposeScene.advance(count: Int = 1) {
        repeat(count) {
            time += 16_000_000L
            frame(time)
        }
    }

    private fun ComposeScene.click(point: Offset, button: Int = left) {
        assertTrue(press(point, button))
        release(button)
    }

    @Test
    fun dropdownPreservesHueOnGrayAndDefersDragUntilRelease() {
        val start = Color(255, 255, 255, 87)
        val setting = ColorSetting("Tint", start, true, null).apply { isApplyWhenRelease = true }
        ComposeScene().use { scene ->
            scene.viewport = Bounds(0f, 0f, 126f, 200f)
            scene.setContent {
                CompositionLocalProvider(LocalScene provides scene) {
                    Column(scene.viewport) { dropdownSettings(listOf(setting), emptyList()) }
                }
            }
            scene.advance()
            val preview = Offset(112f, 8f)
            scene.click(preview, right)
            scene.advance(20)
            val card = scene.root.children.single().children.single()
            assertEquals(147f, card.bounds.height)
            val controls = card.children.filter { it.input?.drag != null }.sortedBy { it.bounds.y }
            val (palette, hue) = controls.map { it.bounds }
            scene.click(Offset(hue.x + hue.width / 3, hue.y + 2))
            scene.advance()
            assertTrue(scene.press(Offset(palette.x + 1, palette.y + 1), left))
            scene.advance()
            assertTrue(scene.drag(Offset(palette.right() + 4, palette.y - 4), Offset.Zero, left))
            scene.advance()
            assertEquals(start, setting.value)
            scene.release(left)
            scene.advance()
            assertEquals(Color(0, 255, 0, 87), setting.value)
            val alpha = card.children.last()
            assertTrue(alpha.bounds.bottom() <= card.bounds.bottom())
            val field = alpha.children.single { it.input?.text != null }.bounds
            scene.click(Offset(field.x + 2, field.y + 2))
            val input = assertNotNull(scene.focused?.input)
            fun key(code: Int) = input.key!!(KeyEvent(code, 0, 0, false))
            repeat(2) { key(InputConstants.KEY_BACKSPACE) }
            input.text!!("2x99")
            assertEquals(87, setting.value.alpha)
            key(InputConstants.KEY_ESCAPE)
            assertEquals(87, setting.value.alpha)
            scene.click(Offset(field.x + 2, field.y + 2))
            repeat(2) { key(InputConstants.KEY_BACKSPACE) }
            input.text("2x99")
            key(InputConstants.KEY_RETURN)
            assertEquals(255, setting.value.alpha)
            assertNull(scene.focused)
            scene.click(preview)
            scene.advance(20)
            assertEquals(16f, card.bounds.height)
        }
    }

    @Test
    fun panelOpensAboveBottomRowAndBlocksUnderlyingScrollUntilDismissed() {
        val setting = ColorSetting("Tint", Color.BLACK, false, null)
        ComposeScene().use { scene ->
            scene.viewport = Bounds(0f, 0f, 350f, 240f)
            var scrolled = false
            scene.setContent {
                CompositionLocalProvider(LocalScene provides scene) {
                    ColorPopupHost(scene.viewport, scene.viewport) {
                        Element(scene.viewport, Events(scroll = { scrolled = true }))
                        Column(Bounds(50f, 200f, 250f, 30f)) { setting(setting) }
                    }
                }
            }
            scene.advance()
            repeat(2) { pass ->
                scene.click(Offset(90f, 210f))
                scene.advance(16)
                val card = scene.root.children.last()
                val swatchTop = 200f + (21f - 12f) / 2
                assertEquals(4f, swatchTop - card.bounds.bottom())
                val channels = card.children.filter { row -> row.children.any { it.input?.drag != null } }
                assertEquals(3, channels.size)
                val track = channels.first().children.single { it.input?.drag != null }.bounds
                scene.click(Offset(track.x + track.width / 2, track.y + 1))
                assertEquals(Color(128, 0, 0), setting.value)
                val outside = Offset(30f, 30f)
                scene.root.hit(outside) { it.scroll != null }!!.input!!.scroll!!(1f)
                assertFalse(scrolled)
                if (pass == 0) scene.click(outside)
                else assertTrue(scene.shortcuts!!(KeyEvent(InputConstants.KEY_ESCAPE, 0, 0, false)))
                scene.advance()
                assertNull(scene.shortcuts)
            }
            scene.root.hit(Offset(30f, 30f)) { it.scroll != null }!!.input!!.scroll!!(1f)
            assertTrue(scrolled)
        }
    }
}
