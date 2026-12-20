package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.settings.Setting
import com.github.epsilon.settings.impl.ColorSetting
import com.github.epsilon.settings.impl.EnumSetting
import com.github.epsilon.settings.impl.StringListSetting
import com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT
import com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_RIGHT
import java.awt.Color
import kotlin.test.*

class SettingPopupTest {
    private val scene = ComposeScene()
    private val anchor = Bounds(300f, 120f, 20f, 20f)
    private lateinit var open: (Setting<*>, Bounds) -> Unit
    private var blocker: Bounds? = null
    private var time = 0L

    @BeforeTest
    fun setup() {
        scene.viewport = Bounds(0f, 0f, 800f, 500f)
        scene.setContent {
            CompositionLocalProvider(LocalScene provides scene) {
                SettingPopupHost(scene.viewport, Bounds(100f, 60f, 600f, 380f)) {
                    open = LocalOpenPicker.current
                    blocker = LocalHoverBlocker.current
                }
            }
        }
        settle()
    }

    @AfterTest
    fun close() = scene.close()

    private fun settle() {
        repeat(5) {
            time += 200_000_000L
            scene.frame(time)
        }
    }

    private fun show(setting: Setting<*>): Bounds {
        open(setting, anchor)
        settle()
        return assertNotNull(blocker)
    }

    private fun Bounds.grip() = Offset(right() - 4f, bottom() - 4f)

    private fun drag(start: Offset, end: Offset, via: Offset? = null) {
        scene.pointer = start
        settle()
        assertTrue(scene.press(start, MOUSE_BUTTON_LEFT))
        var previous = start
        for (point in listOfNotNull(via, end)) {
            scene.pointer = point
            assertTrue(scene.drag(point, point - previous, MOUSE_BUTTON_LEFT))
            settle()
            previous = point
        }
        assertTrue(scene.release(MOUSE_BUTTON_LEFT))
        settle()
    }

    @Test
    fun movePastEdgeAndBackThenReopen() {
        val setting = ColorSetting("Color", Color.BLACK, true, null)
        val initial = show(setting)
        val header = Offset(initial.x + 20f, initial.y + 5f)
        scene.press(header, MOUSE_BUTTON_RIGHT)
        assertFalse(scene.drag(Offset.Zero, -header, MOUSE_BUTTON_RIGHT))
        scene.release(MOUSE_BUTTON_RIGHT)
        settle()
        assertEquals(initial, blocker)
        drag(header, header + Offset(30f, 40f), via = Offset(-100f, -100f))
        assertEquals(initial.copy(x = initial.x + 30f, y = initial.y + 40f), blocker)
        assertFalse(scene.drag(header, Offset.Zero, MOUSE_BUTTON_LEFT))
        scene.press(Offset.Zero, MOUSE_BUTTON_LEFT)
        scene.release(MOUSE_BUTTON_LEFT)
        settle()
        assertNull(blocker)
        assertEquals(initial, show(setting))
    }

    @Test
    fun resizeKeepsTopLeftAndSliderStillEditsColor() {
        val setting = ColorSetting("Color", Color.BLACK, true, null)
        val initial = show(setting)
        drag(initial.grip(), initial.grip() + Offset(40f, 24f))
        val resized = initial.copy(width = initial.width + 40f, height = initial.height + 24f)
        assertEquals(resized, blocker)
        val slider = Offset(resized.x + 30f, resized.y + 13f + 63f)
        drag(slider, slider + Offset(60f, 0f))
        assertTrue(setting.value.red > 0)
        assertEquals(resized, blocker)
    }

    @Test
    fun listRemainsReachableAfterViewportShrinks() {
        val initial = show(StringListSetting("List", listOf("Item"), null))
        drag(initial.grip(), initial.grip() + Offset(100f, 60f))
        val resized = assertNotNull(blocker)
        assertEquals(initial.copy(width = initial.width + 100f, height = initial.height + 60f), resized)
        scene.viewport = Bounds(0f, 0f, 320f, 200f)
        settle()
        val fitted = scene.viewport.inset(3f)
        assertEquals(fitted, blocker)
        drag(fitted.grip(), Offset(250f, 150f))
        val small = assertNotNull(blocker)
        drag(Offset(30f, 8f), Offset(50f, 28f))
        assertEquals(small.copy(x = small.x + 20f, y = small.y + 20f), blocker)
    }

    @Test
    fun enumResizeKeepsOneRowAndFitsViewport() {
        val setting = EnumSetting("Channel", Channel.R, null, null)
        val initial = show(setting)
        drag(initial.grip(), Offset.Zero)
        val small = assertNotNull(blocker)
        assertEquals(88f, small.width)
        assertEquals(36f + 13f, small.height)
        drag(small.grip(), Offset(1000f, 800f))
        val large = assertNotNull(blocker)
        assertEquals(scene.viewport.right() - 3f, large.right())
        assertEquals(scene.viewport.bottom() - 3f, large.bottom())
        assertEquals(Channel.R, setting.value)
    }
}
