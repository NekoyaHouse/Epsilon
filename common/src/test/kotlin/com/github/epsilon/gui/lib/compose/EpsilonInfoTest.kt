package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.gui.dropdown.CompanionState
import com.github.epsilon.gui.dropdown.DropdownPanel
import com.github.epsilon.gui.dropdown.headerEvents
import com.mojang.blaze3d.platform.InputConstants
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EpsilonInfoTest {
    @Test
    fun repositoryRowOnlyOpensOnLeftClick() = ComposeScene().use { scene ->
        val opened = mutableListOf<String>()
        scene.viewport = Bounds(0f, 0f, 270f, 24f)
        scene.setContent {
            CompositionLocalProvider(LocalScene provides scene) {
                Column(Modifier.fillMaxSize()) {
                    RepositoryLink { opened.add(it.toString()) }
                }
            }
        }
        scene.frame(1)
        val point = Offset(260f, 12f)
        scene.press(point, InputConstants.MOUSE_BUTTON_RIGHT)
        scene.release(InputConstants.MOUSE_BUTTON_RIGHT)
        assertTrue(opened.isEmpty())
        assertTrue(scene.press(point, InputConstants.MOUSE_BUTTON_LEFT))
        scene.release(InputConstants.MOUSE_BUTTON_LEFT)
        assertEquals(listOf("https://github.com/NekoyaHouse/Epsilon"), opened)
    }

    @Test
    fun titleClickDoesNotInterfereWithDraggingOrCollapse() = ComposeScene().use { scene ->
        val area = Bounds(0f, 0f, 160f, 28f)
        val workspace = Bounds(0f, 0f, 500f, 300f)
        val panel = DropdownPanel("main")
        panel.titleBounds = Bounds(8f, 6f, 34f, 16f)
        val reaction = CompanionState()
        var clicks = 0
        scene.viewport = workspace
        scene.setContent {
            CompositionLocalProvider(LocalScene provides scene) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    events = panel.headerEvents(area, workspace, reaction, onTitleClick = { clicks++ })
                )
            }
        }
        scene.frame(1)
        val title = Offset(16f, 12f)
        val left = InputConstants.MOUSE_BUTTON_LEFT
        assertTrue(scene.press(title, left))
        scene.drag(title + Offset(0.5f, 0f), Offset(0.5f, 0f), left)
        scene.release(left)
        assertEquals(1, clicks)
        assertNull(panel.position)
        scene.press(Offset(16f, 3f), left)
        scene.release(left)
        scene.press(Offset(145f, 12f), left)
        scene.release(left)
        scene.press(title, InputConstants.MOUSE_BUTTON_RIGHT)
        scene.release(InputConstants.MOUSE_BUTTON_RIGHT)
        assertFalse(panel.isOpened)
        scene.press(title, left)
        val delta = Offset(20f, 30f)
        scene.drag(title + delta, delta, left)
        scene.release(left)
        assertEquals(delta, panel.position)
        assertEquals(1, clicks)
    }
}
