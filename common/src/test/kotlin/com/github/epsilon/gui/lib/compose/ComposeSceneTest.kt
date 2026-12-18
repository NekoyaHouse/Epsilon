package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.*
import com.github.epsilon.graphics.text.ttf.TtfFontLoader
import com.github.epsilon.gui.lib.*
import com.github.epsilon.gui.lib.scene.LayerOffset
import com.github.epsilon.gui.lib.state.LuminSceneRoot
import java.awt.Color
import kotlin.test.*

class ComposeSceneTest {
    private val metrics = object : UiTextMetrics {
        override fun textHeight(fontSize: Float) = fontSize
        override fun textHeight(fontSize: Float, fontLoader: TtfFontLoader) = fontSize
        override fun textWidth(text: String, fontSize: Float) = text.length * fontSize
        override fun textWidth(text: String, fontSize: Float, fontLoader: TtfFontLoader) = text.length * fontSize
    }

    private fun LuminSceneRoot.frame(content: @Composable ComposeScope.() -> Unit): List<UiTree.UiNode> {
        beginFrame()
        val bounds = UiRect(10f, 12f, 180f, 80f)
        val entry = nextEntry(bounds, "screen")
        entry.bind(UiScope(entry.treeScope, metrics, LayerOffset.Same, bounds), { compose(content) })
        val nodes = entry.resolve()
        endFrame()
        return nodes
    }

    @Test
    fun keyedRowsMoveWithTheirInputAndDisposeWhenRemoved() {
        val disposed = mutableListOf<Int>()
        var rows by mutableStateOf(listOf(1, 2, 3))
        var renders = 0
        val content: @Composable ComposeScope.() -> Unit = {
            renders++
            rows.forEachIndexed { index, id ->
                key(id) {
                    DisposableEffect(Unit) { onDispose { disposed.add(id) } }
                    Positioned(index * 20f, 5f, 20f, 10f) {
                        Interaction("row") {}
                        Rect(0f, 0f, width, height, Color(id))
                    }
                }
            }
        }
        LuminSceneRoot().use { root ->
            val first = root.frame(content).filterIsInstance<UiTree.InteractionNode>()
            assertEquals(3, first.size)
            assertEquals(10f, first.first().bounds.x)
            root.frame(content)
            assertEquals(1, renders)
            rows = listOf(3, 1)
            val moved = root.frame(content).filterIsInstance<UiTree.InteractionNode>()
            assertEquals(2, moved.size)
            assertSame(first[2].subscription, moved[0].subscription)
            assertSame(first[0].subscription, moved[1].subscription)
            assertEquals(listOf(2), disposed)
            assertTrue(first[1].subscription.closed)
            root.beginFrame()
            root.endFrame()
            assertEquals(0, root.clock.taskCount)
            assertEquals(listOf(1, 2, 3), disposed.sorted())
            assertNotSame(first[2].subscription, root.frame(content).filterIsInstance<UiTree.InteractionNode>()[0].subscription)
        }
    }

    @Test
    fun layoutCentersAndKeepsScrollableRowsOutsideTheViewport() {
        val parent = UiRect(12f, 5f, 240f, 100f)
        val card = ComposeLayout.box(parent, 200f, 80f, androidx.compose.ui.Alignment.Center)
        assertEquals(UiRect(32f, 15f, 200f, 80f), card)
        val columns = ComposeLayout.row(card, listOf(50f, 142f), 8f)
        assertEquals(card.right(), columns.last().right())
        val rows = ComposeLayout.column(columns.last(), listOf(52f, 60f, 18f), 3f)
        assertEquals(133f, rows.last().y)
    }

    @Test
    fun gameStateAndFrameEffectsRefreshCachedContent() {
        val value = com.github.epsilon.kernel.state.mutableStateOf(5)
        var frames = 0
        var observed = 0
        val content: @Composable ComposeScope.() -> Unit = {
            val current = value.value
            SideEffect { observed = current }
            LaunchedEffect(Unit) { repeat(2) { withFrameNanos { frames++ } } }
        }
        LuminSceneRoot().use { root ->
            repeat(4) { root.frame(content) }
            assertEquals(2, frames)
            assertEquals(5, observed)
            value.value = 8
            root.frame(content)
            assertEquals(8, observed)
        }
    }
}
