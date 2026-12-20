package com.github.epsilon.gui.lib.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import com.github.epsilon.gui.screen.accounts.AccountColumns
import com.github.epsilon.gui.screen.accounts.AccountLayout
import com.mojang.blaze3d.platform.InputConstants
import kotlin.test.*

class LuminLayoutTest {
    @Test
    fun nestedLayoutResizesInSameFrame() = ComposeScene().use { scene ->
        scene.viewport = Bounds(10f, 20f, 200f, 100f)
        val expanded = mutableStateOf(false)
        scene.setContent {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(5.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Spacer(modifier = Modifier.height(16.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Spacer(
                        modifier = Modifier
                            .width(if (expanded.value) 60.dp else 20.dp)
                            .fillMaxHeight()
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(30.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Spacer(modifier = Modifier.size(10.dp))
                    }
                }
            }
        }
        scene.frame(1)
        val row = scene.root.children.single().children[1]
        assertEquals(Bounds(15f, 45f, 190f, 70f), row.bounds)
        assertEquals(Bounds(41f, 65f, 164f, 30f), row.children[1].bounds)
        assertEquals(Bounds(118f, 75f, 10f, 10f), row.children[1].children.single().bounds)
        expanded.value = true
        scene.frame(2)
        assertEquals(Bounds(81f, 65f, 124f, 30f), row.children[1].bounds)
        scene.viewport = scene.viewport.copy(width = 160f)
        scene.frame(3)
        assertEquals(Bounds(81f, 65f, 84f, 30f), row.children[1].bounds)
    }

    @Test
    fun orderedModifiersAndClipping() = ComposeScene().use { scene ->
        scene.viewport = Bounds(0f, 0f, 120f, 80f)
        val clicks = mutableListOf<String>()
        scene.setContent {
            Box(
                modifier = Modifier
                    .offset(10.dp, 10.dp)
                    .size(52.dp, 50.dp)
                    .clipToBounds()
            ) {
                Box(
                    modifier = Modifier
                        .size(50.dp)
                        .clickable { clicks.add("outer") }
                        .padding(5.dp)
                        .clickable { clicks.add("inner") }
                        .clipToBounds()
                ) {
                    Spacer(
                        modifier = Modifier
                            .size(20.dp)
                            .offset(x = 32.dp)
                            .clickable { clicks.add("child") }
                    )
                }
            }
        }
        scene.frame(1)
        assertTrue(scene.press(Offset(12f, 12f), InputConstants.MOUSE_BUTTON_LEFT))
        assertTrue(scene.press(Offset(16f, 16f), InputConstants.MOUSE_BUTTON_LEFT))
        assertTrue(scene.press(Offset(49f, 17f), InputConstants.MOUSE_BUTTON_LEFT))
        assertTrue(scene.press(Offset(56f, 17f), InputConstants.MOUSE_BUTTON_LEFT))
        assertFalse(scene.press(Offset(63f, 17f), InputConstants.MOUSE_BUTTON_LEFT))
        assertFalse(scene.press(Offset(16f, 16f), InputConstants.MOUSE_BUTTON_RIGHT))
        assertEquals(listOf("outer", "inner", "child", "outer"), clicks)
    }

    @Test
    fun transformedDragSurvivesRecompositionAndStopsOnRemoval() = ComposeScene().use { scene ->
        val visible = mutableStateOf(true)
        val size = mutableStateOf(20)
        scene.viewport = Bounds(0f, 0f, 100f, 100f)
        var delta = Offset.Zero
        scene.setContent {
            CompositionLocalProvider(LocalEntrance provides Entrance(0.5f, 30f, 25f)) {
                if (visible.value) Box(
                    modifier = Modifier
                        .size(size.value.dp)
                        .events(
                            Events(
                                press = { _, _ -> size.value = 30 }, drag = { _, d -> delta = d }
                            ))
                )
            }
        }
        scene.frame(1)
        assertFalse(scene.press(Offset(5f, 5f), InputConstants.MOUSE_BUTTON_LEFT))
        assertTrue(scene.press(Offset(35f, 30f), InputConstants.MOUSE_BUTTON_LEFT))
        scene.frame(2)
        assertTrue(scene.drag(Offset(80f, 90f), Offset(5f, 4f), InputConstants.MOUSE_BUTTON_LEFT))
        assertEquals(Offset(10f, 8f), delta)
        visible.value = false
        scene.frame(3)
        assertFalse(scene.release(InputConstants.MOUSE_BUTTON_LEFT))
    }

    @Test
    fun accountsKeepDesignCoordinates() {
        for (width in listOf(319.25f, 512f, 930.75f, 1920f)) {
            val layout = AccountLayout(AccountLayout.initial(Bounds(0f, 0f, width, width * 0.7f)))
            val list = LayoutCoordinates()
            val preview = LayoutCoordinates()
            val login = LayoutCoordinates()
            val delete = LayoutCoordinates()
            val menu = LayoutCoordinates()
            ComposeScene().use { scene ->
                scene.viewport = Bounds(0f, 0f, width, width * 0.7f)
                scene.setContent {
                    layout.Surface {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Spacer(modifier = Modifier.height(92.dp))
                            AccountColumns(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                list = {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(46.dp)
                                    ) {
                                        Spacer(modifier = Modifier.weight(1f))
                                        Spacer(
                                            modifier = Modifier
                                                .width(148.dp)
                                                .fillMaxHeight()
                                                .track(layout.sortAnchor)
                                        )
                                    }
                                    Spacer(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .weight(1f)
                                            .track(list)
                                    )
                                },
                                preview = {
                                    Spacer(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .track(preview)
                                    )
                                },
                                actions = {
                                    Spacer(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .track(login)
                                    )
                                    Spacer(
                                        modifier = Modifier
                                            .width(52.dp)
                                            .fillMaxHeight()
                                            .track(delete)
                                    )
                                }
                            )
                        }
                    }
                    layout.Surface {
                        BelowAnchor(
                            anchor = layout.sortAnchor,
                            gap = 6.dp
                        ) {
                            Spacer(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(132.dp)
                                    .track(menu)
                            )
                        }
                    }
                }
                scene.frame(1)
                assertEquals(Bounds(32f, 178f, 520f, 432f), list.bounds)
                assertEquals(Bounds(580f, 118f, 324f, 412f), preview.bounds)
                assertEquals(Bounds(580f, 548f, 260f, 62f), login.bounds)
                assertEquals(Bounds(852f, 548f, 52f, 62f), delete.bounds)
                assertEquals(Bounds(404f, 170f, 148f, 132f), menu.bounds)
                val scale = layout.scale
                val expected = Bounds(
                    (width - 936f * scale) / 2 + 32f * scale,
                    (width * 0.7f - 640f * scale) / 2 + 178f * scale, 520f * scale, 432f * scale
                )
                assertEquals(expected, scene.root.children.first().entrance.map(list.bounds))
            }
        }
    }

    @Test
    fun accountPreviewAndHitAreaFollowWindow() = ComposeScene().use { scene ->
        val request = mutableStateOf(Bounds(20f, 40f, 468f, 320f))
        var clicked = false
        lateinit var layout: AccountLayout
        scene.viewport = Bounds(0f, 0f, 900f, 650f)
        scene.setContent {
            CompositionLocalProvider(LocalScene provides scene) {
                val window = FloatingWindow(request.value, scene.viewport, AccountLayout.minimum, true) {
                    request.value = it
                }
                layout = AccountLayout(window.area)
                window.Content(0f, {}) {
                    layout.Surface {
                        Box(modifier = Modifier.size(100.dp, 80.dp).track(layout.modelSlot).clickable { clicked = true })
                    }
                }
            }
        }
        scene.frame(1)
        val left = InputConstants.MOUSE_BUTTON_LEFT
        assertTrue(scene.press(Offset(60f, 35f), left))
        assertTrue(scene.drag(Offset(160f, 85f), Offset(100f, 50f), left))
        assertTrue(scene.release(left))
        scene.frame(2)
        assertTrue(scene.press(Offset(584f, 406f), left))
        assertTrue(scene.drag(Offset(818f, 566f), Offset(234f, 160f), left))
        assertTrue(scene.release(left))
        scene.frame(3)
        assertEquals(433.5f, layout.model.x, 0.001f)
        assertEquals(300f, layout.model.y, 0.001f)
        assertEquals(75f, layout.model.width, 0.001f)
        assertFalse(scene.press(Offset(254f, 200f), left))
        assertTrue(scene.press(Offset(471f, 330f), left))
        assertTrue(clicked)
    }

    @Test
    fun accountDialogBlocksPanelAndTracksResize() = ComposeScene().use { scene ->
        val open = mutableStateOf(true)
        val hits = mutableListOf<String>()
        scene.viewport = Bounds(0f, 0f, 900f, 650f)
        scene.setContent {
            val layout = AccountLayout(AccountLayout.initial(scene.viewport))
            layout.Surface {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable { hits.add("panel") }
                )
            }
            if (open.value) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable { hits.add("scrim") }
                ) {
                    layout.Surface {
                        Box(
                            modifier = Modifier
                                .size(416.dp, 290.dp)
                                .clickable { hits.add("dialog") }
                        )
                    }
                }
            }
        }
        val left = InputConstants.MOUSE_BUTTON_LEFT
        for ([frame, width] in listOf(900f, 320f).withIndex()) {
            scene.viewport = Bounds(0f, 0f, width, 650f)
            scene.frame(frame + 1L)
            assertTrue(scene.press(Offset(width / 2, 325f), left))
            assertTrue(scene.press(Offset(width / 2 - minOf(0.65f, width / 1000f) * 215f, 325f), left))
        }
        open.value = false
        scene.frame(3)
        assertTrue(scene.press(Offset(160f, 325f), left))
        assertEquals(listOf("dialog", "scrim", "dialog", "scrim", "panel"), hits)
    }

    @Test
    fun fixedRowsClipPartialItemsAndFollowSelection() = ComposeScene().use { scene ->
        val offset = mutableStateOf(0.5f)
        var hit = -1
        scene.viewport = Bounds(0f, 0f, 540f, 460f)
        scene.setContent {
            FixedLazyColumn(
                modifier = Modifier.size(520.dp, 432.dp),
                count = 20,
                visibleCount = 5,
                itemHeight = 80.dp,
                gap = 8.dp,
                scroll = offset.value,
                scrollBy = { offset.value += it },
                itemKey = { it }
            ) { i ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable { hit = i }
                )
            }
        }
        scene.frame(1)
        val left = InputConstants.MOUSE_BUTTON_LEFT
        assertTrue(scene.press(Offset(3f, 4f), left))
        assertEquals(0, hit)
        assertFalse(scene.press(Offset(3f, 40f), left))
        assertTrue(scene.press(Offset(3f, 427f), left))
        assertEquals(5, hit)
        assertFalse(scene.press(Offset(3f, 440f), left))
        offset.value = 15f
        scene.frame(2)
        assertTrue(scene.press(Offset(3f, 427f), left))
        assertEquals(19, hit)
    }

    @Test
    fun measuredChildrenKeepCompositionAndInput() = ComposeScene().use { scene ->
        val show = mutableStateOf(true)
        val expanded = mutableStateOf(false)
        val expected = Any()
        var creates = 0
        var releases = 0
        var selected = ""
        scene.viewport = Bounds(0f, 0f, 100f, 60f)
        scene.setContent {
            CompositionLocalProvider(LocalScene provides scene) {
                Row(modifier = Modifier.fillMaxSize()) {
                    Spacer(modifier = Modifier.width(if (expanded.value) 40.dp else 20.dp))
                    if (show.value) {
                        val coordinates = remember { LayoutCoordinates() }
                        assertSame(scene, LocalScene.current)
                        remember { creates++ }
                        DisposableEffect(Unit) { onDispose { releases++ } }
                        Control(
                            modifier = Modifier
                                .weight(1f)
                                .track(coordinates),
                            events = Events(
                                focusId = expected, key = { true },
                                press = { _, _ -> selected = coordinates.bounds.toString() })
                        ) {}
                    }
                }
            }
        }
        scene.frame(1)
        assertTrue(scene.press(Offset(50f, 20f), InputConstants.MOUSE_BUTTON_LEFT))
        assertEquals(Bounds(20f, 0f, 80f, 60f).toString(), selected)
        val focus = assertNotNull(scene.focused)
        expanded.value = true
        scene.frame(2)
        assertSame(focus, scene.focused)
        assertEquals(Bounds(40f, 0f, 60f, 60f), focus.bounds)
        assertEquals(1, creates)
        show.value = false
        scene.frame(3)
        assertEquals(1, releases)
        assertNull(scene.focused)
    }

    @Test
    fun paintChangeDoesNotMeasureAgain() = ComposeScene().use { scene ->
        var measurements = 0
        val policy = MeasurePolicy { limits, _ ->
            measurements++
            Measured(limits.size(10f, 10f)) {}
        }
        val visible = mutableStateOf(false)
        scene.viewport = Bounds(0f, 0f, 80f, 60f)
        scene.setContent {
            val active = visible.value
            Layout(
                measurePolicy = policy,
                paint = { if (active) fill(it, java.awt.Color.WHITE) }
            )
        }
        scene.frame(1)
        val first = scene.root.children.single().paint
        visible.value = true
        scene.frame(2)
        assertNotSame(first, scene.root.children.single().paint)
        assertEquals(1, measurements)
    }

    @Test
    fun decorationOrderAndPadding() {
        val areas = mutableListOf<Bounds>()
        val modifier = Modifier
            .size(80.dp, 40.dp)
            .drawBehind {}
            .padding(4.dp)
            .drawBehind {}
        val result = modifier.measureChain(Limits(100f, 100f), { _, area -> areas += area }) { limits ->
            Measured(limits.size(0f, 0f)) {}
        }
        result.place(Bounds(10f, 10f, result.size.width, result.size.height))
        assertEquals(listOf(Bounds(10f, 10f, 80f, 40f), Bounds(14f, 14f, 72f, 32f)), areas)
    }

    @Test
    fun addingDecorationDoesNotStealDragOrFocus() = ComposeScene().use { scene ->
        scene.viewport = Bounds(0f, 0f, 100f, 40f)
        val highlighted = mutableStateOf(false)
        var drags = 0
        scene.setContent {
            val background = if (highlighted.value) Modifier.drawBehind {} else Modifier
            Box(
                modifier = background
                    .fillMaxSize()
                    .events(
                        Events(
                            press = { _, _ -> highlighted.value = true },
                            key = { true },
                            drag = { _, _ -> drags++ }
                        ))
            )
        }
        scene.frame(1)
        assertTrue(scene.press(Offset(20f, 10f), InputConstants.MOUSE_BUTTON_LEFT))
        val focus = assertNotNull(scene.focused)
        scene.frame(2)
        assertSame(focus, scene.root.hit(Offset(20f, 10f)) { it.key != null })
        assertTrue(scene.drag(Offset(50f, 20f), Offset(30f, 10f), InputConstants.MOUSE_BUTTON_LEFT))
        assertEquals(1, drags)
    }

    @Test
    fun nestedContentRefreshesWithoutResizing() = ComposeScene().use { scene ->
        scene.viewport = Bounds(0f, 0f, 100f, 40f)
        val model = mutableStateOf(1)
        var value = 0
        scene.setContent {
            val current = model.value
            Box(modifier = Modifier.fillMaxSize()) {
                Row(modifier = Modifier.fillMaxSize()) {
                    Control(
                        modifier = Modifier.weight(1f),
                        events = Events(press = { _, _ -> value = current })
                    ) {}
                }
            }
        }
        for (i in 1..4) {
            model.value = i
            scene.frame(i * 16_000_000L)
            assertTrue(scene.press(Offset(20f, 10f), InputConstants.MOUSE_BUTTON_LEFT))
            assertEquals(i, value)
        }
    }

    @Test
    fun offsetSupportsOrderedModifiers() = ComposeScene().use { scene ->
        val area = Bounds(33.25f, 18f, 40f, 20f)
        scene.viewport = Bounds(0f, 0f, 200f, 100f)
        scene.setContent {
            Control(
                modifier = Modifier
                    .offset(area.x.dp, area.y.dp)
                    .size(40.dp, 20.dp)
                    .padding(2.dp),
                events = Events(press = { _, _ -> })
            ) {}
        }
        scene.frame(1)
        val target = scene.root.hit(Offset(36f, 21f)) { it.press != null }
        assertEquals(area.inset(2f), target?.bounds)
        assertNull(scene.root.hit(Offset(34f, 20f)) { it.press != null })
    }

    @Test
    fun lazyColumnMeasuresAndScrollsInSameFrame() = ComposeScene().use { scene ->
        val visible = mutableSetOf<Int>()
        var hit = -1
        scene.viewport = Bounds(10f, 20f, 130f, 44f)
        scene.setContent {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                gap = 2f
            ) {
                repeat(100) { i ->
                    item(i, 20f) { modifier ->
                        DisposableEffect(i) {
                            visible.add(i)
                            onDispose { visible.remove(i) }
                        }
                        Canvas(modifier = modifier.clickable { hit = i }) {}
                    }
                }
            }
        }
        scene.frame(1)
        assertEquals(setOf(0, 1), visible)
        val at = Offset(16f, 24f)
        assertTrue(scene.press(at, InputConstants.MOUSE_BUTTON_LEFT))
        assertEquals(0, hit)
        scene.root.hit(at) { it.scroll != null }!!.input!!.scroll!!(-1f)
        scene.frame(2)
        assertEquals(setOf(1, 2, 3), visible)
        assertTrue(scene.press(at, InputConstants.MOUSE_BUTTON_LEFT))
        assertEquals(1, hit)
        scene.viewport = scene.viewport.copy(height = 15f)
        scene.frame(3)
        assertEquals(setOf(1), visible)
    }

    @Test
    fun hoverFollowsPointerAndReflow() = ComposeScene().use { scene ->
        val moved = mutableStateOf(false)
        scene.viewport = Bounds(0f, 0f, 100f, 40f)
        var active = false
        scene.pointer = Offset(2f, 3f)
        scene.setContent {
            CompositionLocalProvider(LocalScene provides scene) {
                val hover = rememberHoverState()
                active = hover.hovered
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .offset(x = if (moved.value) 40.dp else 0.dp)
                        .hoverable(hover)
                )
            }
        }
        scene.frame(1)
        assertTrue(active)
        moved.value = true
        scene.frame(2)
        assertFalse(active)
        scene.pointer = Offset(45f, 9f)
        scene.frame(3)
        assertTrue(active)
    }

    @Test
    fun floatingWindowContentAndGripsFollowDrag() = ComposeScene().use { scene ->
        val initial = Bounds(50f, 40f, 150f, 80f)
        val request = mutableStateOf(initial)
        val body = LayoutCoordinates()
        scene.viewport = Bounds(0f, 0f, 400f, 260f)
        scene.setContent {
            CompositionLocalProvider(LocalScene provides scene) {
                FloatingWindow(request.value, scene.viewport, Size(120f, 60f)) { request.value = it }
                    .Content(12f, {}, modal = true) {
                        Spacer(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(8.dp)
                                .track(body)
                        )
                    }
            }
        }
        scene.frame(1)
        assertEquals(initial.inset(8f), body.bounds)
        val left = InputConstants.MOUSE_BUTTON_LEFT
        assertTrue(scene.press(Offset(60f, 30f), left))
        assertTrue(scene.drag(Offset(80f, 50f), Offset(20f, 20f), left))
        scene.frame(2)
        assertTrue(scene.release(left))
        assertEquals(Bounds(78f, 68f, 134f, 64f), body.bounds)
        assertTrue(scene.press(Offset(218f, 138f), left))
        assertTrue(scene.drag(Offset(238f, 148f), Offset(20f, 10f), left))
        scene.frame(3)
        assertTrue(scene.release(left))
        assertEquals(Bounds(78f, 68f, 154f, 74f), body.bounds)
    }

    @Test
    fun scaledWindowKeepsAspectRatioAndFitsViewport() = ComposeScene().use { scene ->
        val request = mutableStateOf(Bounds(50f, 40f, 200f, 100f))
        scene.viewport = Bounds(0f, 0f, 400f, 180f)
        scene.setContent {
            CompositionLocalProvider(LocalScene provides scene) {
                FloatingWindow(request.value, scene.viewport, Size(100f, 50f), lockAspectRatio = true) {
                    request.value = it
                }.Content(0f, {}) {}
            }
        }
        scene.frame(1)
        val left = InputConstants.MOUSE_BUTTON_LEFT
        assertTrue(scene.press(Offset(245f, 135f), left))
        assertTrue(scene.drag(Offset(295f, 135f), Offset(50f, 0f), left))
        scene.frame(2)
        assertEquals(Bounds(50f, 40f, 240f, 120f), request.value)
        assertTrue(scene.drag(Offset(295f, 335f), Offset(0f, 200f), left))
        scene.frame(3)
        assertEquals(Bounds(50f, 40f, 280f, 140f), request.value)
        assertTrue(scene.drag(Offset.Zero, Offset(-295f, -335f), left))
        assertTrue(scene.release(left))
        assertEquals(Bounds(50f, 40f, 100f, 50f), request.value)
        val small = FloatingWindow(request.value, Bounds(0f, 0f, 90f, 53f), Size(100f, 50f), true) {}
        assertEquals(Bounds(10f, 13f, 80f, 40f), small.area)
    }

    @Test
    fun scrollbarDragsToLastItem() = ComposeScene().use { scene ->
        var hit = -1
        scene.viewport = Bounds(0f, 0f, 120f, 40f)
        scene.setContent {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                gap = 0f
            ) {
                repeat(10) { i -> item(i, 20f) { Canvas(modifier = it.clickable { hit = i }) {} } }
            }
        }
        val left = InputConstants.MOUSE_BUTTON_LEFT
        scene.frame(1)
        assertTrue(scene.press(Offset(118f, 2f), left))
        assertTrue(scene.drag(Offset(118f, 39f), Offset(0f, 37f), left))
        scene.frame(2)
        assertTrue(scene.release(left))
        assertTrue(scene.press(Offset(110f, 35f), left))
        assertEquals(9, hit)
    }
}
