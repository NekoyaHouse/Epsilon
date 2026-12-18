package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.gui.dropdown.DropdownScreen
import com.github.epsilon.gui.hudeditor.HudEditorScreen
import com.github.epsilon.gui.panel.PanelScreen
import com.github.epsilon.gui.troll.TrollGuiScreen
import kotlin.test.*

class ComposeSceneTest {
    @Test
    fun dropdownKeepsReferenceProportionsAcrossGuiScales() {
        for (width in listOf(1280f, 1024f)) {
            val bounds = Bounds(0f, 0f, width, 680f)
            val scale = ComposeLayout.dropdownScale(bounds)
            val panels = ComposeLayout.windows(bounds.inset(20f * scale), List(7) { 300f }, List(7) { null }, scale)
            assertEquals(1, panels.map { it.y }.distinct().size)
            assertEquals(width / 8, panels.first().width, 0.125f)
            assertEquals(0.815625f, panels.last().right() / width, 0.001f)
            val rows = Rows(scale, compact = true)
            repeat(20) { rows.item(it) {} }
            assertEquals(414f * scale, rows.windowHeight(true), 0.125f)
        }
    }

    @Test
    fun legacyWindowPositionsReflowWithoutCoveringOtherPanelsOrTheToolbar() {
        val positions = listOf(
            Offset(606f, 136f), Offset(18f, 26f), Offset(295f, 25f), Offset(156f, 25f),
            Offset(434f, 22f), Offset(829f, 394f), Offset(811f, 77f),
        )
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

    @Test
    fun screenClassesLoadWithoutStartingMinecraft() {
        // 让 JVM 校验字节码，避免在测试中初始化依赖 Minecraft 的界面单例。
        val screens = listOf(
            HudEditorScreen::class.java,
            DropdownScreen::class.java,
            PanelScreen::class.java,
            TrollGuiScreen::class.java,
        )
        for (screen in screens) {
            assertTrue(ComposeScreen::class.java.isAssignableFrom(screen))
        }
        // 顶层设置函数只在展开模块后加载。
        Class.forName("${javaClass.packageName}.SettingsKt", false, javaClass.classLoader)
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
            assertTrue(scene.press(Offset(12f, 8f), 0))
            rows = listOf(3, 1)
            scene.frame(2)
            assertTrue(scene.drag(Offset.Zero, Offset.Zero, 0))
            assertEquals(listOf(1, 1), hits)
            assertEquals(listOf(2), disposed)
            rows = listOf(3)
            scene.frame(3)
            assertFalse(scene.release(0))
            assertTrue(scene.press(Offset(12f, 8f), 0))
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
