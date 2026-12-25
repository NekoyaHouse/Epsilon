package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import kotlin.test.*

class IncrementalLayoutTest {
    private class Counter : MeasurePolicy {
        var measures = 0
        var placements = 0
        override fun measure(limits: Limits, children: List<Measurable>): Measured {
            measures++
            return Measured(limits.size(10f, 10f)) { placements++ }
        }
    }

    @Test
    fun siblingsOnlyMoveWhenTheirSlotChanges() = ComposeScene().use { scene ->
        val fixed = Counter()
        val trailing = Counter()
        var width by mutableIntStateOf(20)
        scene.viewport = Bounds(0f, 0f, 100f, 50f)
        scene.setContent {
            Row(Modifier.fillMaxSize()) {
                Layout(measurePolicy = fixed)
                Spacer(Modifier.width(width.dp))
                Layout(measurePolicy = trailing)
            }
        }
        scene.frame(0L)
        width = 30
        scene.frame(1L)
        assertEquals(1, fixed.measures)
        assertEquals(1, fixed.placements)
        assertEquals(1, trailing.measures)
        assertEquals(2, trailing.placements)
        assertEquals(40f, scene.root.children.single().children.last().bounds.x)
        scene.viewport = scene.viewport.copy(width = 120f)
        scene.frame(2L)
        assertEquals(2, fixed.measures)
    }

    @Test
    fun changedCallbacksAndTransformKeepCaptureWithoutLayout() = ComposeScene().use { scene ->
        val counter = Counter()
        var version by mutableIntStateOf(0)
        var dragged = -1
        scene.viewport = Bounds(0f, 0f, 100f, 50f)
        scene.setContent {
            val current = version
            CompositionLocalProvider(LocalEntrance provides Entrance(x = current * 20f)) {
                Layout(
                    Modifier.drawBehind { check(current >= 0) }.padding(2.dp)
                        .events(Events(press = { _, _ -> }, drag = { _, _ -> dragged = current })),
                    counter
                )
            }
        }
        scene.frame(0L)
        val point = Offset(4f, 4f)
        assertTrue(scene.press(point, 0))
        val layer = scene.root.hit(point) { true }
        val oldPaint = arrayListOf<Any?>()
        scene.root.visitDraw(scene.viewport) { node, _ -> oldPaint.add(node.paint) }
        version++
        scene.frame(1L)
        assertTrue(scene.drag(point, Offset.Zero, 0))
        assertEquals(1, dragged)
        assertNull(scene.root.hit(point) { true })
        assertSame(layer, scene.root.hit(Offset(24f, 4f)) { true })
        assertNull(scene.root.hit(Offset(21f, 4f)) { true })
        var clip: Bounds? = null
        scene.root.visitDraw(scene.viewport) { node, area ->
            assertNotSame(oldPaint.single(), node.paint)
            clip = area
        }
        assertEquals(Bounds(20f, 0f, 14f, 14f), clip)
        assertEquals(1, counter.measures)
        assertEquals(1, counter.placements)
    }

    @Test
    fun cachedPopupFollowsSiblingAnchor() = ComposeScene().use { scene ->
        val anchor = LayoutCoordinates()
        val popup = LayoutCoordinates()
        var x by mutableIntStateOf(0)
        scene.viewport = Bounds(0f, 0f, 100f, 50f)
        scene.setContent {
            Box(Modifier.size(20.dp).offset(x = x.dp).track(anchor))
            Box(Modifier.fillMaxSize()) {
                BelowAnchor(anchor = anchor, gap = 2.dp) {
                    Box(Modifier.fillMaxWidth().height(8.dp).track(popup))
                }
            }
        }
        scene.frame(0L)
        x = 15
        scene.frame(1L)
        assertEquals(Bounds(15f, 22f, 20f, 8f), popup.bounds)
    }
}
