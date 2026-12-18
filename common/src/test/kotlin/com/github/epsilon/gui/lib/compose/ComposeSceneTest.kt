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
