package com.github.epsilon.gui.lib.compose

import com.github.epsilon.gui.panel.panelBounds
import com.github.epsilon.gui.panel.panelColumns
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PanelLayoutTest {
    @Test
    fun railAnimationKeepsListWidthAndClientPageAligned() {
        for (width in listOf(480f, 800f, 977f, 1280f)) {
            val panel = panelBounds(Bounds(0f, 0f, width, 540f))
            val initial = panelColumns(panel, 0f, false)
            for (step in 0..20) {
                val progress = step / 20f
                val (rail, list, detail) = panelColumns(panel, progress, false)
                val (clientRail, page) = panelColumns(panel, progress, true)
                assertEquals(initial[1].width, list.width)
                assertEquals(rail, clientRail)
                assertEquals(rail.right() + 3f, list.x, 0.13f)
                assertEquals(list.right() + 3f, detail.x, 0.13f)
                assertEquals(list.x, page.x)
                assertEquals(detail.right(), page.right(), 0.13f)
                assertEquals(panel.right() - 5f, detail.right(), 0.13f)
                assertTrue(detail.width > 180f)
            }
        }
    }
}
