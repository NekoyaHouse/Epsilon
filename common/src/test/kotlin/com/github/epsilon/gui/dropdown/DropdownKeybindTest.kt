package com.github.epsilon.gui.dropdown

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.modules.Module
import com.mojang.blaze3d.platform.InputConstants.*
import net.minecraft.client.input.KeyEvent
import kotlin.test.*

class DropdownKeybindTest {
    private val scene = ComposeScene()
    private val initial = KeybindUtils.encodeMouseButton(MOUSE_BUTTON_4)
    private val module = Module("", null).apply { keyBind = initial }
    private var setting = initial
    private var guiKeybind by mutableIntStateOf(KEY_RCONTROL)
    private var closes = 0

    @BeforeTest
    fun setup() {
        val panel = DropdownPanel("category:test")
        val reaction = CompanionState()
        scene.viewport = Bounds(0f, 0f, 160f, 50f)
        scene.shortcuts = { it.handleDropdownClose(guiKeybind) { closes++ } }
        scene.setContent {
            CompositionLocalProvider(LocalScene provides scene) {
                DropdownMouseShortcut(scene.viewport, guiKeybind, { closes++ }) {
                    Column(scene.viewport) {
                        dropdownModules(panel, listOf(module), reaction)
                        item("setting") { DropdownBinding(it, setting, 1f) { code -> setting = code } }
                    }
                }
            }
        }
        scene.frame(0L)
    }

    @AfterTest
    fun close() = scene.close()

    private fun listen(y: Float = 10f) {
        assertTrue(scene.press(Offset(140f, y), MOUSE_BUTTON_LEFT))
        scene.release(MOUSE_BUTTON_LEFT)
        assertNotNull(scene.focused)
    }

    private fun key(code: Int, repeat: Boolean = false): Boolean {
        val event = KeyEvent(code, 0, 0, repeat)
        return scene.focused?.input?.key?.invoke(event) == true || scene.shortcuts?.invoke(event) == true
    }

    @Test
    fun escapeClearsModuleAndDoesNotCloseOnRepeat() {
        listen()
        assertTrue(key(KEY_ESCAPE))
        assertEquals(KeybindUtils.NONE, module.keyBind)
        assertNull(scene.focused)
        assertTrue(key(KEY_ESCAPE, repeat = true))
        assertEquals(0, closes)
        assertFalse(key(KEY_ESCAPE)) // 再按一次交给原版界面关闭。
    }

    @Test
    fun escapeStillCancelsOrdinaryBinding() {
        listen(y = 34f)
        assertTrue(key(KEY_ESCAPE))
        assertEquals(initial, setting)
        assertNull(scene.focused)
    }

    @Test
    fun deleteAndBackspaceStillClearBindings() {
        for (code in listOf(KEY_DELETE, KEY_BACKSPACE)) {
            module.keyBind = initial
            listen()
            assertTrue(key(code))
            assertEquals(KeybindUtils.NONE, module.keyBind)
            assertNull(scene.focused)
        }
    }

    @Test
    fun captureTakesPriorityOverGuiKeybind() {
        listen()
        assertTrue(key(guiKeybind))
        assertEquals(guiKeybind, module.keyBind)
        assertNull(scene.focused)
        assertTrue(key(guiKeybind, repeat = true))
        assertEquals(0, closes)
        assertTrue(key(guiKeybind))
        assertEquals(1, closes)
    }

    @Test
    fun onlyTheCurrentGuiKeybindCloses() {
        guiKeybind = KEY_G
        assertFalse(key(KEY_RCONTROL))
        assertTrue(key(KEY_G))
        guiKeybind = KeybindUtils.NONE
        assertFalse(key(KEY_G))
        assertEquals(1, closes)
    }

    @Test
    fun mouseShortcutRespectsBindingCaptureAndPanelClicks() {
        guiKeybind = KeybindUtils.encodeMouseButton(MOUSE_BUTTON_5)
        scene.frame(1L)
        listen()
        val row = Offset(140f, 10f)
        assertTrue(scene.press(row, MOUSE_BUTTON_5))
        assertEquals(guiKeybind, module.keyBind)
        assertEquals(0, closes)
        assertTrue(scene.press(row, MOUSE_BUTTON_5))
        scene.release(MOUSE_BUTTON_5)
        assertEquals(1, closes)

        guiKeybind = KeybindUtils.encodeMouseButton(MOUSE_BUTTON_LEFT)
        scene.frame(2L)
        listen(y = 34f)
        assertTrue(key(KEY_ESCAPE))
        assertEquals(1, closes)
        assertTrue(scene.press(Offset(5f, 48f), MOUSE_BUTTON_LEFT))
        assertEquals(2, closes)
    }
}
