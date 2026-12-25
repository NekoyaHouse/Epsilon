package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.settings.impl.ColorSetting
import com.mojang.blaze3d.platform.InputConstants
import java.awt.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RainbowPopupTest {
    @Test
    fun repeatedClicksKeepPopupHeight() {
        for (alpha in listOf(false, true)) ComposeScene().use { scene ->
            val setting = ColorSetting("test", Color.WHITE, alpha, null)
            scene.viewport = Bounds(0f, 0f, 500f, 500f)
            lateinit var open: (com.github.epsilon.settings.Setting<*>, Bounds) -> Unit
            scene.setContent {
                CompositionLocalProvider(LocalScene provides scene) {
                    SettingPopupHost(scene.viewport) { open = LocalOpenPicker.current }
                }
            }
            var time = 0L
            fun frames(count: Int) = repeat(count) { scene.frame(time); time += 16_000_000L }
            frames(2)
            open(setting, Bounds(200f, 50f, 12f, 12f))
            frames(20)
            val button = InputConstants.MOUSE_BUTTON_LEFT
            fun click() {
                assertTrue(scene.press(Offset(180f, 125f), button))
                scene.release(button)
            }
            fun height() = scene.root.children.last().bounds.height
            val full = height()
            click()
            click()
            frames(20)
            assertEquals(false, setting.rainbow)
            assertEquals(full, height())
            click()
            frames(6)
            assertTrue(setting.rainbow)
            assertEquals(full, height())
            click()
            frames(20)
            assertEquals(full, height())
            repeat(2) {
                click()
                frames(20)
                assertTrue(setting.rainbow)
                assertEquals(full, height())
                click()
                frames(20)
                assertEquals(Color.WHITE, setting.value)
                assertEquals(full, height())
            }
        }
    }
}
