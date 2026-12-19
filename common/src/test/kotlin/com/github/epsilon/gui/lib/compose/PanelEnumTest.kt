package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.gui.panel.PanelEnumNavigation
import com.github.epsilon.gui.panel.PanelEnumRow
import com.github.epsilon.gui.panel.panelHover
import com.github.epsilon.settings.impl.EnumSetting
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.input.KeyEvent
import kotlin.test.*

class PanelEnumTest {
    private enum class Mode { First, Second, Third }
    private enum class Preset { A, B, C, D, E, F, G }
    private enum class Choice {
        A, B, C, D, E;
        override fun toString() = if (this == C) B.name else name
    }
    private var time = 0L

    private fun ComposeScene.advance(frames: Int = 16) = repeat(frames) {
        time += 16_000_000L
        frame(time)
    }

    private fun ComposeScene.click(box: Bounds) {
        val point = Offset(box.x + box.width / 2, box.y + box.height / 2)
        assertTrue(press(point, InputConstants.MOUSE_BUTTON_LEFT))
        release(InputConstants.MOUSE_BUTTON_LEFT)
        advance()
    }

    private fun ComposeScene.key(code: Int, modifiers: Int = 0) {
        val event = KeyEvent(code, 0, modifiers, false)
        assertTrue(focused?.input?.key?.invoke(event) == true || shortcuts?.invoke(event) == true)
        advance()
    }

    @Composable
    private fun Row(setting: EnumSetting<*>, y: Float, width: Float = 260f, glyphWidth: Float = 3f) {
        val row = Bounds(10f, y, width, 28f)
        PanelEnumRow(row, setting.name, setting, observe { setting.value }) { text, _ -> text.length * glyphWidth }
    }

    private fun ComposeScene.panel(content: @Composable () -> Unit) {
        viewport = Bounds(0f, 0f, 320f, 240f)
        setContent {
            CompositionLocalProvider(LocalScene provides this) {
                SettingPopupHost(viewport, viewport) {
                    PanelEnumNavigation()
                    content()
                }
            }
        }
        advance()
    }

    @Test
    fun buttonsSelectOnceAndKeepTheirPositions() {
        val changes = mutableListOf<Mode>()
        val mode = EnumSetting("Mode", Mode.First, null) { changes.add(it) }
        ComposeScene().use { scene ->
            scene.panel { Row(mode, 10f) }
            fun buttons() = scene.root.findFocus(mode)!!.children.map { it.bounds }
            val original = buttons()
            assertEquals(3, original.size)
            assertEquals(1f, original[1].x - original[0].right())
            assertFalse(scene.press(Offset(original[1].x + 2f, 20f), InputConstants.MOUSE_BUTTON_RIGHT))
            scene.click(original[1])
            scene.click(original[1])
            assertEquals(listOf(Mode.Second), changes)
            assertEquals(original, buttons())
            scene.key(InputConstants.KEY_RIGHT)
            assertEquals(Mode.Second, mode.value)
            scene.key(InputConstants.KEY_SPACE)
            assertEquals(Mode.Third, mode.value)
            assertEquals(original, buttons())
        }
    }

    @Test
    fun fiveOptionsUseEnumIdentityAndSkipClippedGroupsOnTab() {
        val hidden = EnumSetting("Hidden", Mode.First, null, null)
        val changes = mutableListOf<Choice>()
        val choice = EnumSetting("Choice", Choice.E, null) { changes.add(it) }
        ComposeScene().use { scene ->
            scene.panel {
                Element(Bounds(10f, 0f, 260f, 12f)) { Row(hidden, 10f) }
                Row(choice, 40f)
            }
            scene.key(InputConstants.KEY_TAB)
            val group = assertNotNull(scene.focused)
            assertSame(choice, group.input?.focusId)
            assertEquals(5, group.children.size)
            scene.key(InputConstants.KEY_RIGHT)
            scene.key(InputConstants.KEY_RETURN)
            assertEquals(listOf(Choice.B), changes)
            scene.click(group.children[2].bounds)
            assertEquals(listOf(Choice.B, Choice.C), changes)
        }
    }

    @Test
    fun narrowRowsAndLongLabelsUseAMenuWithoutChangingTheSelection() {
        val mode = EnumSetting("Mode", Mode.Second, null, null)
        var width by mutableFloatStateOf(260f)
        var glyphWidth by mutableFloatStateOf(3f)
        ComposeScene().use { scene ->
            scene.panel { Row(mode, 16f, width, glyphWidth) }
            fun control() = scene.root.findFocus(mode)!!
            assertEquals(3, control().children.size)
            width = 128f
            scene.advance()
            assertTrue(control().children.isEmpty())
            scene.click(control().bounds)
            val menu = scene.root.children.last()
            assertTrue(menu.bounds.y >= control().bounds.bottom())
            width = 260f
            scene.advance()
            assertTrue(control().children.isEmpty())
            scene.click(menu.children.single().children.last().bounds)
            assertEquals(Mode.Third, mode.value)
            assertEquals(3, control().children.size)
            glyphWidth = 12f
            scene.advance()
            assertTrue(control().children.isEmpty())
            glyphWidth = 3f
            scene.advance()
            assertEquals(3, control().children.size)
            assertEquals(Mode.Third, mode.value)
        }
    }

    @Test
    fun tabAndMenuNavigationRestoreFocusAndShortcuts() {
        val mode = EnumSetting("Mode", Mode.Third, null, null)
        val preset = EnumSetting("Preset", Preset.B, null, null)
        ComposeScene().use { scene ->
            var shortcuts = 0
            scene.shortcuts = { shortcuts++; true }
            scene.panel {
                Row(mode, 12f)
                Row(preset, 104f)
            }
            scene.key(InputConstants.KEY_TAB)
            assertSame(mode, scene.focused?.input?.focusId)
            scene.key(InputConstants.KEY_TAB, InputConstants.MOD_SHIFT)
            assertSame(preset, scene.focused?.input?.focusId)
            scene.key(InputConstants.KEY_RETURN)
            val menu = scene.root.children.last()
            assertTrue(menu.bounds.bottom() <= 104f || menu.bounds.y >= 132f)
            scene.key(InputConstants.KEY_END)
            assertEquals(Preset.B, preset.value)
            scene.key(InputConstants.KEY_F)
            assertEquals(0, shortcuts)
            scene.key(InputConstants.KEY_ESCAPE)
            assertSame(preset, scene.focused?.input?.focusId)
            assertEquals(Preset.B, preset.value)
            scene.key(InputConstants.KEY_SPACE)
            scene.key(InputConstants.KEY_END)
            scene.key(InputConstants.KEY_UP)
            scene.key(InputConstants.KEY_NUMPADENTER)
            assertEquals(Preset.F, preset.value)
            scene.key(InputConstants.KEY_F)
            assertEquals(1, shortcuts)
            scene.key(InputConstants.KEY_TAB)
            assertSame(mode, scene.focused?.input?.focusId)
        }
    }

    @Test
    fun menuBlocksHoverOnlyOverTheCoveredPartOfARow() {
        val preset = EnumSetting("Preset", Preset.A, null, null)
        val row = Bounds(10f, 86f, 260f, 28f)
        ComposeScene().use { scene ->
            var hover = 0f
            scene.panel {
                val highlight = panelHover(row)
                SideEffect { hover = highlight }
                Row(preset, 200f)
            }
            scene.click(scene.root.findFocus(preset)!!.bounds)
            val options = scene.root.children.last().children.single().children
            val second = options[1].bounds
            val overOption = Offset(second.x + second.width / 2, second.y + second.height / 2)
            assertTrue(overOption in row)
            scene.pointer = overOption
            scene.advance()
            assertEquals(0f, hover)
            scene.pointer = Offset(row.x + 4f, overOption.y)
            scene.advance()
            assertEquals(1f, hover)
            scene.pointer = Offset(overOption.x, (options[0].bounds.bottom() + second.y) / 2f)
            scene.advance()
            assertEquals(0f, hover)
            scene.pointer = overOption
            assertTrue(scene.press(overOption, InputConstants.MOUSE_BUTTON_LEFT))
            scene.release(InputConstants.MOUSE_BUTTON_LEFT)
            assertEquals(Preset.B, preset.value)
            scene.advance(12)
            assertEquals(0f, hover)
            scene.advance(20)
            assertEquals(1f, hover)
        }
    }

    @Test
    fun menuSeparatesOptionsAndKeepsFullRowsAfterScrolling() {
        val preset = EnumSetting("Preset", Preset.A, null, null)
        ComposeScene().use { scene ->
            scene.panel { Row(preset, 200f) }
            scene.click(scene.root.findFocus(preset)!!.bounds)
            val list = scene.root.children.last().children.single()
            fun options() = list.children.filter { it.input?.drag == null }.map { it.bounds }
            val rows = options()
            assertEquals(5, rows.size)
            assertEquals(list.bounds.y, rows.first().y)
            assertEquals(list.bounds.bottom(), rows.last().bottom())
            rows.zipWithNext().forEach { (previous, next) ->
                assertTrue(next.y > previous.bottom())
            }
            val gap = Offset(rows[0].x + 10f, (rows[0].bottom() + rows[1].y) / 2f)
            assertTrue(scene.press(gap, InputConstants.MOUSE_BUTTON_LEFT))
            scene.release(InputConstants.MOUSE_BUTTON_LEFT)
            scene.advance()
            assertTrue(scene.root.contains(list))
            assertEquals(Preset.A, preset.value)
            list.input!!.scroll!!(-1f)
            scene.advance()
            assertEquals(rows, options())
            scene.click(rows.first())
            assertEquals(Preset.B, preset.value)
        }
    }

    @Test
    fun selectionCommitsOnceThenFadesAndShrinksTowardItsTrigger() {
        for (y in listOf(12f, 200f)) {
            val changes = mutableListOf<Preset>()
            val preset = EnumSetting("Preset", Preset.A, null) { changes.add(it) }
            ComposeScene().use { scene ->
                scene.panel { Row(preset, y) }
                val trigger = scene.root.findFocus(preset)!!.bounds
                scene.click(trigger)
                val card = scene.root.children.last()
                val list = card.children.single()
                val second = list.children[1].bounds
                val point = Offset(second.x + 8f, second.y + 12f)
                scene.pointer = point
                assertTrue(scene.press(point, InputConstants.MOUSE_BUTTON_LEFT))
                scene.release(InputConstants.MOUSE_BUTTON_LEFT)
                assertEquals(Preset.B, preset.value)
                scene.advance(5)
                assertTrue(scene.root.contains(card))
                assertEquals(1f, card.entrance.alpha)
                val next = Offset(point.x, point.y + 26f)
                assertTrue(scene.press(next, InputConstants.MOUSE_BUTTON_LEFT))
                scene.release(InputConstants.MOUSE_BUTTON_LEFT)
                scene.root.hit(next) { it.scroll != null }!!.input!!.scroll!!(-1f)
                assertTrue(scene.shortcuts!!(KeyEvent(InputConstants.KEY_ESCAPE, 0, 0, false)))
                scene.advance(7)
                assertTrue(scene.root.contains(card))
                assertTrue(card.entrance.alpha > 0f && card.entrance.alpha < 1f)
                assertTrue(card.entrance.scale < 1f)
                val animated = card.entrance.map(card.bounds)
                if (card.bounds.y > trigger.y) assertTrue(animated.y < card.bounds.y)
                else assertTrue(animated.bottom() > card.bounds.bottom())
                scene.advance()
                assertFalse(scene.root.contains(card))
                assertEquals(listOf(Preset.B), changes)
            }
        }
    }

    @Test
    fun keyboardScrollsOffscreenOptionsIntoTheMouseViewport() {
        val preset = EnumSetting("Preset", Preset.A, null, null)
        ComposeScene().use { scene ->
            scene.panel { Row(preset, 200f) }
            scene.click(scene.root.findFocus(preset)!!.bounds)
            scene.key(InputConstants.KEY_END)
            val list = scene.root.children.last().children.single().bounds
            scene.click(list.copy(y = list.bottom() - 24f, height = 24f))
            assertEquals(Preset.G, preset.value)
            scene.click(scene.root.findFocus(preset)!!.bounds)
            scene.click(Bounds(0f, 0f, 8f, 8f))
            assertEquals(Preset.G, preset.value)
            assertEquals(1, scene.root.children.size)
        }
    }
}
