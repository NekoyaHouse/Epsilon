package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.gui.dropdown.DropdownScreen
import com.github.epsilon.gui.dropdown.dropdownSettings
import com.github.epsilon.gui.dropdown.moduleRowEvents
import com.github.epsilon.gui.hudeditor.HudEditorScreen
import com.github.epsilon.gui.panel.PanelScreen
import com.github.epsilon.gui.panel.panelBounds
import com.github.epsilon.settings.SettingGroup
import com.github.epsilon.settings.group
import com.github.epsilon.settings.impl.EnumSetting
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.client.input.MouseButtonInfo
import kotlin.test.*

class ComposeSceneTest {
    @Test
    fun renderScaleControlsPanelPixelsWithoutASecondViewportMultiplier() {
        for (scale in listOf(1f, 2f, 2.5f, 3f, 4f, 6f)) {
            val bounds = Bounds(0f, 0f, 2560f / scale, 1440f / scale)
            val panels = ComposeLayout.windows(bounds.inset(20f), List(7) { 300f }, List(7) { null })
            assertEquals(160f, panels.first().width)
            assertTrue(panels.drop(1).all { it.width == 130f })
            if (scale <= 2.5f) assertEquals(1, panels.map { it.y }.distinct().size)
            if (scale == 2f) assertEquals(1044f, panels.last().right())
            if (scale == 2.5f) assertEquals(325f, panels[1].width * scale)
        }
    }

    @Test
    fun panelUsesReferenceSizeLimitsAndFitsSmallWindows() {
        val large = panelBounds(Bounds(0f, 0f, 1280f, 720f))
        assertEquals(584f, large.width)
        assertEquals(324f, large.height)
        val medium = panelBounds(Bounds(0f, 0f, 800f, 450f))
        assertEquals(528f, medium.width)
        assertEquals(300f, medium.height)
        val small = panelBounds(Bounds(0f, 0f, 480f, 270f))
        assertTrue(small.width <= 480f && small.height <= 270f)
    }

    @Test
    fun automaticWindowsReflowWithoutCoveringOtherPanelsOrTheToolbar() {
        val positions = List<Offset?>(7) { null }
        val heights = listOf(77f, 350f, 350f, 350f, 350f, 53f, 220f)
        for (width in listOf(1016f, 720f, 380f, 200f)) {
            val parent = Bounds(4f, 4f, width, 564f)
            val windows = ComposeLayout.windows(parent, heights, positions)
            assertEquals(positions.size, windows.size)
            for ((i, a) in windows.withIndex()) {
                assertTrue(a.x >= parent.x && a.y >= parent.y && a.bottom() <= parent.bottom() && a.right() <= parent.right())
                assertTrue(a.height in 24f..heights[i])
                for (b in windows.take(i)) {
                    val overlap = a.intersect(b)
                    assertTrue(overlap.width <= 0f || overlap.height <= 0f, "$a overlaps $b")
                }
            }
        }
    }

    @Test
    fun manualDropCanOverlapAndMoveAgainWithoutResettingOtherColumns() {
        val viewport = Bounds(0f, 0f, 800f, 500f)
        val positions = listOf(Offset(100f, 15f), null, Offset(430f, 35f))
        val first = ComposeLayout.windows(viewport, listOf(300f, 300f, 300f), positions)
        assertEquals(100f, first[0].x)
        assertTrue(first[0].intersect(first[1]).width > 0f)
        val next = ComposeLayout.windows(viewport, listOf(300f, 300f, 300f),
            listOf(Offset(120f, 45f), null, positions.last()))
        assertEquals(120f, next[0].x)
        assertEquals(45f, next[0].y)
        assertEquals(first.drop(1), next.drop(1))
    }

    @Test
    fun savedUtilityPanelDoesNotHideAnAutomaticHeaderAfterScaling() {
        val parent = Bounds(20f, 20f, 984f, 512f)
        val position = Offset(580f, 21f)
        val panels = ComposeLayout.windows(parent, List(7) { 250f }, List(5) { null } + listOf(position, null))
        assertEquals(position, Offset(panels[5].x, panels[5].y))
        assertTrue(panels[4].x >= panels[5].right())
        assertTrue(panels[4].right() <= panels[6].x)
    }

    @Test
    fun shortWindowsWrapContentAndKeepNonOverlappingPositions() {
        val rows = Rows()
        rows.item("first") {}
        rows.item("second") {}
        val windows = ComposeLayout.windows(
            Bounds(4f, 4f, 600f, 300f), listOf(rows.windowHeight(true), rows.windowHeight(false)),
            listOf(Offset(48f, 24f), Offset(48f, 120f)),
        )
        assertEquals(24f, windows.first().y)
        assertTrue(windows.first().bottom() < windows.last().y)
        assertEquals(120f, windows.last().y)
        assertEquals(48f, windows.last().x)
    }

    private enum class Mode { First, Second, Third }

    @Test
    fun dropdownOptionsStayInsideFieldWidthAndOnlyOfferOtherModes() {
        val setting = EnumSetting("Mode", Mode.First, null, null)
        ComposeScene().use { scene ->
            scene.viewport = Bounds(0f, 0f, 126f, 120f)
            scene.setContent {
                CompositionLocalProvider(LocalScene provides scene) {
                    val rows = Rows(spacing = 0f)
                    rows.item("module", 19f) {}
                    rows.dropdownSettings(listOf(setting), emptyList())
                    PlaceRows(scene.viewport, rows)
                }
            }
            var time = 0L
            fun advance() {
                time += 16_000_000L
                scene.frame(time)
            }
            advance()
            val panel = scene.root.children.single()
            val field = panel.children.single { it.input != null }
            fun click(bounds: Bounds) {
                assertTrue(scene.press(Offset(50f, bounds.y + bounds.height / 2), 0))
                scene.release(0)
            }
            repeat(2) {
                click(field.bounds)
                repeat(20) frame@{
                    advance()
                    val list = panel.children.firstOrNull { it.children.isNotEmpty() } ?: return@frame
                    assertEquals(field.bounds.x, list.bounds.x)
                    assertEquals(field.bounds.right(), list.bounds.right())
                    assertTrue(list.bounds.y >= field.bounds.bottom())
                    assertTrue(list.children.single().bounds.bottom() < list.bounds.bottom())
                }
                val list = panel.children.single { it.children.isNotEmpty() }
                val options = list.children.single().children
                assertEquals(2, options.size)
                assertEquals(2f, options.first().bounds.y - list.bounds.y)
                assertEquals(2f, list.bounds.bottom() - options.last().bounds.bottom())
                assertFalse(scene.press(Offset(50f, list.bounds.bottom() - 1f), 0))
                click(options.last().bounds)
                assertEquals(if (it == 0) Mode.Third else Mode.Second, setting.value)
                repeat(20) { advance() }
                assertTrue(panel.children.none { it.children.isNotEmpty() })
            }
        }
    }

    @Test
    fun nestedGroupKeepsItsBottomInsetWhenExpandedAndScrolled() {
        val parent = SettingGroup("Parent").apply { isCollapsed = false }
        val child = parent.child("Child")
        val setting = EnumSetting("Mode", Mode.First, null, null).group(child)
        ComposeScene().use { scene ->
            scene.viewport = Bounds(0f, 0f, 150f, 48f)
            scene.setContent {
                CompositionLocalProvider(LocalScene provides scene) {
                    val rows = Rows()
                    rows.dropdownSettings(listOf(setting), listOf(parent))
                    PlaceRows(scene.viewport, rows, scrollbarSpace = 0f)
                }
            }
            scene.frame(1L)
            val panel = scene.root.children.single()
            val card = panel.children.single()
            val nested = card.children.last().children.single()
            fun checkInsets() {
                assertEquals(8f, nested.bounds.x - card.bounds.x)
                assertEquals(8f, card.bounds.right() - nested.bounds.right())
                assertEquals(7f, card.bounds.bottom() - nested.bounds.bottom())
            }
            checkInsets()
            assertTrue(scene.press(Offset(50f, nested.bounds.y + 5f), 0))
            scene.release(0)
            repeat(20) { scene.frame((it + 1) * 16_000_000L) }
            assertFalse(child.isCollapsed)
            checkInsets()
            panel.input!!.scroll!!(-10f)
            scene.frame(350_000_000L)
            assertEquals(scene.viewport.bottom(), card.bounds.bottom())
            checkInsets()
            assertFalse(scene.press(Offset(50f, card.bounds.bottom() - 1f), 0))
        }
    }

    @Test
    fun screenClassesLoadWithoutStartingMinecraft() {
        // 让 JVM 校验字节码，避免在测试中初始化依赖 Minecraft 的界面单例。
        val screens = listOf(
            HudEditorScreen::class.java,
            DropdownScreen::class.java,
            PanelScreen::class.java,
        )
        for (screen in screens) {
            assertTrue(ComposeScreen::class.java.isAssignableFrom(screen))
        }
        // 顶层设置函数只在展开模块后加载。
        Class.forName("${javaClass.packageName}.SettingsKt", false, javaClass.classLoader)
    }

    @Test
    fun dropdownRightClickReachesModuleThroughLeftClickControls() {
        var expanded by mutableStateOf(false)
        var enabled = false
        var favorites = 0
        val setting = Any()
        val visible = com.github.epsilon.kernel.state.mutableStateOf(true)
        ComposeScene().use { scene ->
            scene.viewport = Bounds(0f, 0f, 130f, 80f)
            scene.setContent {
                Column(scene.viewport) {
                    item("module") { row ->
                        Element(row, moduleRowEvents({ expanded = !expanded }, { enabled = !enabled })) {
                            Element(row.copy(width = 15f), Events(
                                acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT },
                                press = { _, _ -> favorites++ }
                            ))
                        }
                    }
                    // 删除带有游戏状态订阅的设置行后，模块列表仍须响应下一次展开。
                    if (expanded && observe { visible.value }) {
                        item("setting") { Element(it, Events(focusId = setting)) }
                    }
                }
            }
            var time = 1L
            scene.frame(time)
            fun click(x: Double, button: Int) {
                val event = MouseButtonEvent(x, 8.0, MouseButtonInfo(button, 0))
                assertTrue(scene.press(Offset(event.x().toFloat(), event.y().toFloat()), event.button()))
                assertTrue(scene.release(event.button()))
                scene.frame(++time)
            }
            repeat(3) {
                click(40.0, InputConstants.MOUSE_BUTTON_RIGHT)
                assertNotNull(scene.root.findFocus(setting))
                click(8.0, InputConstants.MOUSE_BUTTON_RIGHT)
                assertNull(scene.root.findFocus(setting))
            }
            assertFalse(enabled)
            assertEquals(0, favorites)
            click(8.0, InputConstants.MOUSE_BUTTON_LEFT)
            assertEquals(1, favorites)
            assertFalse(enabled)
            click(40.0, InputConstants.MOUSE_BUTTON_LEFT)
            assertTrue(enabled)
            assertNull(scene.root.findFocus(setting))
        }
    }

    @Test
    fun captureSurvivesReorderingAndStopsOnRemoval() {
        var rows by mutableStateOf(listOf(1, 2, 3))
        val hits = mutableListOf<Int>()
        val disposed = mutableListOf<Int>()
        ComposeScene().use { scene ->
            scene.viewport = Bounds(0f, 0f, 200f, 180f)
            scene.setContent {
                Column(scene.viewport) {
                    for (id in rows) item(id) {
                        DisposableEffect(Unit) { onDispose { disposed.add(id) } }
                        Element(it, Events(press = { _, _ -> hits.add(id) }, drag = { _, _ -> hits.add(id) }))
                    }
                }
            }
            scene.frame(1)
            assertTrue(scene.press(Offset(12f, 8f), InputConstants.MOUSE_BUTTON_LEFT))
            rows = listOf(3, 1)
            scene.frame(2)
            assertTrue(scene.drag(Offset.Zero, Offset.Zero, InputConstants.MOUSE_BUTTON_LEFT))
            assertEquals(listOf(1, 1), hits)
            assertEquals(listOf(2), disposed)
            rows = listOf(3)
            scene.frame(3)
            assertFalse(scene.release(InputConstants.MOUSE_BUTTON_LEFT))
            assertTrue(scene.press(Offset(12f, 8f), InputConstants.MOUSE_BUTTON_LEFT))
            assertEquals(3, hits.last())
        }
        assertEquals(listOf(1, 2, 3), disposed.sorted())
    }

    @Test
    fun scrollContentCanExceedViewport() {
        val card = ComposeLayout.box(Bounds(12f, 5f, 240f, 100f), 200f, 80f, Alignment.Center)
        assertEquals(Bounds(32f, 15f, 200f, 80f), card)
        val columns = ComposeLayout.row(card, listOf(50f, 142f), 8f)
        assertEquals(card.right(), columns.last().right())
        assertEquals(133f, ComposeLayout.column(columns.last(), listOf(52f, 60f, 18f), 3f).last().y)
    }

    @Test
    fun animatedHitAndDragUseDisplayedBounds() {
        val area = Bounds(50f, 30f, 100f, 50f)
        val transform = Entrance.centered(area, 0.8f, 30f, 0.6f)
        var clicked = Offset.Zero
        var moved = Offset.Zero
        ComposeScene().use { scene ->
            scene.viewport = Bounds(0f, 0f, 240f, 180f)
            scene.setContent {
                CompositionLocalProvider(LocalEntrance provides transform) {
                    Element(area, Events(press = { point, _ -> clicked = point }, drag = { _, delta -> moved = delta }))
                }
            }
            scene.frame(1L)
            assertFalse(scene.press(Offset(100f, 35f), InputConstants.MOUSE_BUTTON_LEFT))
            assertTrue(scene.press(Offset(100f, 85f), InputConstants.MOUSE_BUTTON_LEFT))
            assertEquals(Offset(100f, 55f), clicked)
            assertTrue(scene.drag(Offset(108f, 85f), Offset(8f, 0f), InputConstants.MOUSE_BUTTON_LEFT))
            assertEquals(Offset(10f, 0f), moved)
        }
    }

    @Test
    fun partiallyRevealedSettingOnlyAcceptsClicksInsideClip() {
        ComposeScene().use { scene ->
            scene.viewport = Bounds(0f, 0f, 100f, 100f)
            val rows = Rows(spacing = 0f)
            val settings = Rows(spacing = 0f)
            settings.item("child", 40f) { Element(it, Events(press = { _, _ -> })) }
            rows.reveal(settings, 0.5f)
            scene.setContent { PlaceRows(scene.viewport, rows) }
            scene.frame(1L)
            assertFalse(scene.press(Offset(10f, 30f), InputConstants.MOUSE_BUTTON_LEFT))
            assertTrue(scene.press(Offset(10f, 10f), InputConstants.MOUSE_BUTTON_LEFT))
        }
    }

    @Test
    fun scrollbarCanBeDraggedToMoveRows() {
        var clickedRow = -1
        ComposeScene().use { scene ->
            scene.viewport = Bounds(0f, 0f, 100f, 50f)
            scene.setContent {
                val rows = Rows(spacing = 0f)
                repeat(12) { index ->
                    rows.item(index, 20f) { area ->
                        Element(area, Events(press = { _, _ -> clickedRow = index }))
                    }
                }
                PlaceRows(scene.viewport, rows)
            }
            scene.frame(1L)
            assertTrue(scene.press(Offset(98f, 5f), InputConstants.MOUSE_BUTTON_LEFT))
            assertTrue(scene.drag(Offset(98f, 35f), Offset(0f, 30f), InputConstants.MOUSE_BUTTON_LEFT))
            scene.release(InputConstants.MOUSE_BUTTON_LEFT)
            scene.frame(2L)
            assertTrue(scene.press(Offset(10f, 20f), InputConstants.MOUSE_BUTTON_LEFT))
            assertTrue(clickedRow >= 8)
        }
    }

    @Test
    fun expansionCanReverseBeforeCompletion() {
        var open by mutableStateOf(false)
        var height = 0f
        ComposeScene().use { scene ->
            scene.setContent { height = expansion(open, 200L) }
            fun frame(ms: Long) = scene.frame(ms * 1_000_000L)
            frame(0)
            open = true
            frame(10)
            frame(20)
            frame(120)
            frame(121)
            assertTrue(height in 0.45f..0.55f)
            open = false
            frame(130)
            frame(140)
            frame(240)
            frame(241)
            assertTrue(height in 0.2f..0.3f)
            frame(350)
            frame(351)
            assertEquals(0f, height)
        }
    }

    @Test
    fun gameStateInvalidatesItsReader() {
        val game = com.github.epsilon.kernel.state.mutableStateOf(5)
        var observed = 0
        ComposeScene().use { scene ->
            scene.setContent {
                val current = observe { game.value }
                SideEffect { observed = current }
            }
            scene.frame(1)
            assertEquals(5, observed)
            game.value = 8
            scene.frame(2)
            assertEquals(8, observed)
        }
    }
}
