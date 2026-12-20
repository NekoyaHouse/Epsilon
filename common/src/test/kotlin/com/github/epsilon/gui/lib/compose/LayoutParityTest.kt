package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import com.github.epsilon.gui.panel.PanelColumns
import com.github.epsilon.gui.panel.panelBounds
import kotlin.test.Test
import kotlin.test.assertEquals

class LayoutParityTest {
    @Test
    fun panelAndRailAnimation() {
        assertEquals(Bounds(220f, 138f, 560f, 324f), panelBounds(Bounds(0f, 0f, 1000f, 600f)))
        for (width in listOf(320f, 468f, 528f, 543.3125f, 584f, 723.2f)) {
            val area = Bounds(1.1f, 2.9f, width, 303.27f)
            val inner = area.inset(5f)
            val list = minOf(164f, area.width * 0.292f)
            val animation = mutableStateOf(0f)
            val settings = mutableStateOf(false)
            ComposeScene().use { scene ->
                scene.viewport = area
                scene.setContent {
                    PanelColumns(
                        modifier = Modifier.fillMaxSize(),
                        reveal = animation.value
                    ) { navigation, modules, detail ->
                        Box(modifier = navigation)
                        if (!settings.value) Box(modifier = modules)
                        Box(modifier = detail)
                    }
                }
                for (frame in 0..120) {
                    val reveal = frame / 120f
                    val rail = minOf(42f + 78f * reveal, inner.width * 0.32f)
                    val rest = inner.width - 3f - rail
                    for (client in listOf(false, true)) {
                        val widths = if (client) listOf(rail, rest) else listOf(rail, list, rest - 3f - list)
                        animation.value = reveal
                        settings.value = client
                        scene.frame((frame * 2L + if (client) 1 else 0) * 16_000_000L)
                        val row = scene.root.children.single()
                        assertEquals(ComposeLayout.row(inner, widths, 3f), row.children.map { it.bounds })
                    }
                }
            }
        }
    }

    @Test
    fun windowLimitsAndAnimatedDropdownRows() {
        for (width in listOf(0f, 16.5f, 52f, 342.3f, 960.31f, 1536f)) {
            val screen = Bounds(0f, 0f, width, width * 0.64f)
            assertEquals(
                ComposeLayout.box(
                    screen.inset(6f), (width * 0.56f).coerceIn(528f, 584f),
                    (screen.height * 0.56f).coerceIn(300f, 324f), Alignment.Center
                ), panelBounds(screen)
            )
            val area = screen.copy(height = 16.2f)
            val shift = mutableStateOf(0f)
            ComposeScene().use { scene ->
                scene.viewport = area
                scene.setContent {
                    Row(modifier = Modifier.fillMaxSize()) {
                        Spacer(
                            modifier = Modifier
                                .width(shift.value.dp)
                                .fillMaxHeight()
                        )
                        Spacer(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                        Spacer(
                            modifier = Modifier
                                .width(16.dp)
                                .fillMaxHeight()
                        )
                        Spacer(
                            modifier = Modifier
                                .widthAtMost(42.dp, 0.32f)
                                .fillMaxHeight()
                        )
                    }
                }
                for (frame in 0..120) {
                    shift.value = 11f * frame / 120f
                    scene.frame(frame * 16_000_000L)
                    val eye = minOf(16f, width)
                    val bind = minOf(42f, width * 0.32f)
                    val title = (width - shift.value - eye - bind).coerceAtLeast(0f)
                    assertEquals(
                        ComposeLayout.row(area, listOf(minOf(shift.value, width), title, eye, bind), 0f),
                        scene.root.children.single().children.map { it.bounds }
                    )
                }
            }
        }
    }

    @Test
    fun scrollAndColumnFractions() {
        val area = Bounds(11.2f, -9.55f, 121.27f, 12f)
        val slots = ComposeLayout.column(area, listOf(10.06f, 20.07f, 3.99f), 2.31f)
        assertEquals(listOf(10f, 20.125f, 4f), slots.map { it.height })
        assertEquals(listOf(area.y, area.y + 12.25f, area.y + 34.625f), slots.map { it.y })
        assertEquals(area.width, slots.last().width)
    }

    @Test
    fun floatingFavoritesDoNotShrinkAutomaticPanels() {
        val area = Bounds(20f, 20f, 984f, 540f)
        val heights = listOf(480f, 420f, 390f, 370f, 484f)
        val positions = List<Offset?>(5) { null }
        val utilities = listOf(Offset(766f, 40f), Offset(766f, 140f))
        val before = ComposeLayout.windows(area, heights + listOf(90f, 240f), positions + utilities)
        val after = ComposeLayout.windows(
            area, heights + listOf(28f, 90f, 240f), positions + Offset(766f, 410f) + utilities
        )
        assertEquals(heights, after.take(5).map { it.height })
        assertEquals(before, after.filterIndexed { i, _ -> i != 5 })
        assertEquals(Bounds(766f, 410f, 130f, 28f), after[5])
    }

    @Test
    fun automaticPanelCanMovePastFloatingHeader() {
        val area = Bounds(0f, 0f, 500f, 300f)
        val slots = ComposeLayout.windows(area, listOf(250f, 240f, 60f), listOf(null, null, Offset(174f, 0f)))
        assertEquals(Bounds(318f, 0f, 130f, 240f), slots[1])
    }

    @Test
    fun dropdownWrapAndPinnedHeight() {
        val viewport = Bounds(0f, 0f, 320f, 240f)
        val slots = ComposeLayout.windows(
            viewport.inset(10f), listOf(80f, 86f, 170f),
            listOf(null, null, Offset(190f, 160f)), viewport
        )
        assertEquals(
            listOf(
                Bounds(10f, 10f, 160f, 80f), Bounds(10f, 126.875f, 130f, 86f),
                Bounds(190f, 70f, 130f, 170f)
            ), slots
        )
    }
}
