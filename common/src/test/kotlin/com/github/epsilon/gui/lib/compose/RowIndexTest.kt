package com.github.epsilon.gui.lib.compose

import kotlin.test.*

class RowIndexTest {
    @Test
    fun fractionalRowsMatchColumnArrangementAndScrollLimit() {
        val heights = List(500) { if (it % 4 == 0) 4.7f else 20.06f }
        val gap = 1.2f
        val viewport = Bounds(0f, 0f, 60f, 73f)
        val slots = ComposeLayout.column(viewport, heights, gap)
        val index = RowIndex(heights.size, gap) { heights[it] }
        assertEquals(slots.last().bottom(), index.total)
        for (i in slots.indices) {
            assertEquals(slots[i].y, index.top(i))
            assertEquals(slots[i].height, index.height(i))
        }
        for (offset in listOf(0f, 4.75f, 5.12f, 103.3f, index.total - viewport.height)) {
            val expected = slots.indices.filter { slots[it].bottom() > offset && slots[it].y - offset < viewport.height }
            assertEquals(expected, index.visible(offset, viewport.height).toList())
        }
        assertTrue(index.visible(4.75f, 1f).isEmpty())
        assertTrue(index.visible(0f, 0f).isEmpty())
    }

    @Test
    fun appendingAndChangingSpacingInvalidateTheIndex() {
        val rows = Rows(spacing = 2f)
        assertEquals(0f, rows.height())
        rows.item(1, 10f) {}
        val initial = rows.index()
        rows.item(2, 20f) {}
        val full = rows.index()
        assertNotSame(initial, full)
        assertSame(full, rows.index())
        assertEquals(32f, full.total)
        assertEquals(35f, rows.height(5f))
        assertEquals(10f, initial.total)
    }
}
