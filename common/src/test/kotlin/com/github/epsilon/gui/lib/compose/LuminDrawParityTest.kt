package com.github.epsilon.gui.lib.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.graphics.render2d.Canvas2D
import com.github.epsilon.graphics.render2d.DrawWriter
import com.github.epsilon.graphics.render2d.STRIDE
import com.github.epsilon.graphics.text.ttf.TextLayoutCache
import java.awt.Color
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LuminDrawParityTest {
    // 直接比较 Lumin 提交前的实例数据，包含裁剪、圆角、颜色、变换和绘制次序。
    private fun render(scene: ComposeScene, scale: Double): ByteArray = DrawWriter().use { writer ->
        val canvas = Canvas2D(TextLayoutCache())
        canvas.begin(writer, 1920, 1080, scale)
        scene.root.visitDraw(scene.viewport) { node, clip ->
            val x = (clip.x * scale).roundToInt()
            val y = (1080 - clip.bottom() * scale).roundToInt()
            val transform = node.entrance
            canvas.setState(
                x, y, (clip.right() * scale).roundToInt() - x,
                (1080 - clip.y * scale).roundToInt() - y, transform.scale, transform.x, transform.y, transform.alpha
            )
            node.paint!!.invoke(canvas, node.bounds)
        }
        writer.finish()
        assertEquals(4, writer.instances)
        ByteArray(writer.instances * STRIDE).also { writer[0].get(it) }
    }

    @Test
    fun panelBackgroundAndColumns() = ComposeScene().use { before ->
        ComposeScene().use { after ->
            val viewport = Bounds(0f, 0f, 600f, 360f)
            val frame = Bounds(6.37f, 8.625f, 552.22f, 315.31f)
            val colors = listOf(Color.BLUE, Color.WHITE, Color.RED)
            val entrance = Entrance(0.96f, 12f, 5.2f, 0.63f)
            before.viewport = viewport
            after.viewport = viewport
            before.setContent {
                CompositionLocalProvider(LocalEntrance provides entrance) {
                    Canvas(
                        modifier = Modifier
                            .offset(frame.x.dp, frame.y.dp)
                            .size(frame.width.dp, frame.height.dp),
                        paint = { fill(it, Color.BLACK, 12f) }
                    )
                    val inner = frame.inset(5f)
                    val columns = ComposeLayout.row(inner, listOf(67.3f, 164f, inner.width - 67.3f - 170f), 3f)
                    columns.forEachIndexed { i, slot ->
                        Canvas(
                            modifier = Modifier
                                .offset(slot.x.dp, slot.y.dp)
                                .size(slot.width.dp, slot.height.dp),
                            paint = { fill(it, colors[i], 6f) }
                        )
                    }
                }
            }
            after.setContent {
                CompositionLocalProvider(LocalEntrance provides entrance) {
                    Box(
                        modifier = Modifier
                            .offset(frame.x.dp, frame.y.dp)
                            .size(frame.width.dp, frame.height.dp)
                            .clipToBounds()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.BLACK, 12.dp)
                                .padding(5.dp),
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(67.3.dp)
                                    .fillMaxHeight()
                                    .background(colors[0], 6.dp)
                            )
                            Box(
                                modifier = Modifier
                                    .width(164.dp)
                                    .fillMaxHeight()
                                    .background(colors[1], 6.dp)
                            )
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .background(colors[2], 6.dp)
                            )
                        }
                    }
                }
            }
            before.frame(1)
            after.frame(1)
            for (scale in listOf(1.0, 1.25, 1.75, 2.0, 2.5, 3.0)) {
                assertContentEquals(render(before, scale), render(after, scale))
            }
        }
    }
}
