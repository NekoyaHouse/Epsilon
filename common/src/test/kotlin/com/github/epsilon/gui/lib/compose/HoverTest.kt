package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import kotlin.test.*

class HoverTest {
    @Test
    fun movementWithinAnItemDoesNotRecomposeIt() = ComposeScene().use { scene ->
        scene.viewport = Bounds(0f, 0f, 100f, 100f)
        var compositions = 0
        var active = false
        scene.setContent {
            CompositionLocalProvider(LocalScene provides scene) {
                val state = rememberHoverState()
                val hovered = state.hovered
                SideEffect {
                    compositions++
                    active = hovered
                }
                Box(Modifier.size(60.dp).hoverable(state))
            }
        }
        scene.frame(0L)
        scene.pointer = Offset(2f, 2f)
        scene.frame(1L)
        assertTrue(active)
        val before = compositions
        repeat(40) {
            scene.pointer = Offset(3f + it, 2f)
            scene.frame(2L + it)
        }
        assertEquals(before, compositions)
        scene.pointer = Offset(60f, 2f)
        scene.frame(42L)
        assertFalse(active)
    }

    @Test
    fun stationaryPointerTracksClippingBlockersAndTransforms() = ComposeScene().use { scene ->
        scene.viewport = Bounds(0f, 0f, 100f, 100f)
        scene.pointer = Offset(21f, 4f)
        var shift by mutableFloatStateOf(0f)
        var blocked by mutableStateOf(false)
        var show by mutableStateOf(true)
        lateinit var state: HoverState
        scene.setContent {
            CompositionLocalProvider(
                LocalScene provides scene,
                LocalEntrance provides Entrance(x = shift),
                LocalHoverBlocker provides if (blocked) Bounds(20f, 0f, 5f, 5f) else null
            ) {
                state = rememberHoverState()
                Box(Modifier.size(20.dp).clipToBounds()) {
                    if (show) Box(Modifier.size(20.dp).offset(x = 10.dp).hoverable(state))
                }
            }
        }
        scene.frame(0L)
        assertFalse(state.hovered)
        shift = 10f
        scene.frame(1L)
        assertTrue(state.hovered)
        blocked = true
        scene.frame(2L)
        assertFalse(state.hovered)
        blocked = false
        scene.frame(3L)
        assertTrue(state.hovered)
        show = false
        scene.frame(4L)
        assertFalse(state.hovered)
    }
}
