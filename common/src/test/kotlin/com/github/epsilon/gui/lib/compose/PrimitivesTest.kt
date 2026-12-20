package com.github.epsilon.gui.lib.compose

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import com.mojang.blaze3d.platform.InputConstants
import java.awt.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PrimitivesTest {
    @Test
    fun ellipsisKeepsWholeCodePoints() {
        fun fit(value: String, width: Float) = ellipsize(value, width) {
            it.codePointCount(0, it.length).toFloat()
        }
        assertEquals("", fit("", 2f))
        assertEquals("", fit("abc", 0.5f))
        assertEquals("…", fit("abc", 1f))
        assertEquals("A😀…", fit("A😀中B", 3f))
        assertEquals("A😀中B", fit("A😀中B", 4f))
    }

    @Test
    fun sliderContentTracksUncommittedDrag() = ComposeScene().use { scene ->
        scene.viewport = Bounds(0f, 0f, 110f, 28f)
        val commits = mutableListOf<Float>()
        val fill = LayoutCoordinates()
        scene.setContent {
            Slider(
                progress = 0.5f,
                deferred = true,
                trackInset = 5f,
                update = { commits.add(it) }
            ) { amount ->
                RoundRect(
                    modifier = Modifier
                        .fillMaxWidth(amount)
                        .fillMaxHeight()
                        .track(fill),
                    color = Color.BLUE,
                    radius = 3.dp
                )
            }
        }
        val left = InputConstants.MOUSE_BUTTON_LEFT
        scene.frame(1)
        assertEquals(55f, fill.bounds.width)
        assertTrue(scene.press(Offset(30f, 10f), left))
        scene.frame(2)
        assertEquals(27.5f, fill.bounds.width)
        assertTrue(scene.drag(Offset(80f, 10f), Offset(50f, 0f), left))
        scene.frame(3)
        assertEquals(82.5f, fill.bounds.width)
        assertTrue(commits.isEmpty())
        assertTrue(scene.release(left))
        assertEquals(listOf(0.75f), commits)
    }

    @Test
    fun glyphsFollowPlacementAndHitTesting() = ComposeScene().use { scene ->
        scene.viewport = Bounds(0f, 0f, 160f, 80f)
        val frame = Bounds(12.3f, 15.8f, 82.4f, 18.6f)
        val text = LayoutCoordinates()
        val icon = LayoutCoordinates()
        var clicks = 0
        scene.setContent {
            Box(
                modifier = Modifier
                    .offset(frame.x.dp, frame.y.dp)
                    .size(frame.width.dp, frame.height.dp)
                    .alignToPixels(1.5)
                    .outset(1.dp)
            ) {
                Text(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(1.dp)
                        .track(text)
                        .clickable { clicks++ },
                    text = "Title",
                    size = 7f,
                    color = Color.BLACK
                )
                Icon(
                    modifier = Modifier
                        .size(8.dp)
                        .track(icon),
                    glyph = "+",
                    size = 6f,
                    color = Color.BLACK
                )
            }
        }
        scene.frame(1)
        val snapped = frame.alignToPixels(1.5)
        assertEquals(snapped, text.bounds)
        assertEquals(Bounds(snapped.x - 1, snapped.y - 1, 8f, 8f), icon.bounds)
        val left = InputConstants.MOUSE_BUTTON_LEFT
        assertTrue(scene.press(Offset(snapped.right() - 0.1f, snapped.y + 1), left))
        assertFalse(scene.press(Offset(snapped.right() + 0.1f, snapped.y + 1), left))
        assertEquals(1, clicks)
    }
}
