package com.github.epsilon.modules.impl.render

import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.Render3DEvent
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.AABB
import java.awt.Color
import kotlin.math.roundToInt

object BreakIndicators : Module("Break Indicators", Category.RENDER) {

    private val startSideColor by colorSetting(
        "Start Side Color",
        Color(25, 252, 25, 150)
    )
    private val startLineColor by colorSetting(
        "Start Line Color",
        Color(25, 252, 25, 150)
    )
    private val endSideColor by colorSetting(
        "End Side Color",
        Color(255, 25, 25, 150)
    )
    private val endLineColor by colorSetting(
        "End Line Color",
        Color(255, 25, 25, 150)
    )
    private val lineWidth by intSetting("Line Width", 2, 1..3, 1)

    init {
        safeEventHandler<Render3DEvent> { event ->
            val ownBreakingStage = gameMode.destroyProgress
            val ownBreakingPos = gameMode.destroyBlockPos

            if (ownBreakingStage > 0f) {
                val state = level.getBlockState(ownBreakingPos)
                val shape = state.getShape(level, ownBreakingPos)
                if (!shape.isEmpty) {
                    val orig = shape.bounds()
                    val progress = ownBreakingStage.toDouble()
                    val shrinkFactor = 1.0 - progress

                    renderBlock(event, orig, ownBreakingPos, shrinkFactor, progress)
                }
            }

            for (progresses in level.destructionProgress().values) {
                if (progresses.isEmpty()) continue

                val info = progresses.last()
                val pos = info.pos
                val stage = info.progress
                if (ownBreakingStage > 0f && pos == ownBreakingPos) continue

                val state = level.getBlockState(pos)
                val shape = state.getShape(level, pos)
                if (shape.isEmpty) continue

                val orig = shape.bounds()
                val shrinkFactor = (9 - (stage + 1)) / 9.0
                val progress = 1.0 - shrinkFactor

                renderBlock(event, orig, pos, shrinkFactor, progress)
            }
        }
    }

    private fun renderBlock(event: Render3DEvent, orig: AABB, pos: BlockPos, shrinkFactor: Double, progress: Double) {
        val box = orig.contract(
            orig.xsize * shrinkFactor,
            orig.ysize * shrinkFactor,
            orig.zsize * shrinkFactor,
        )

        val xShrink = (orig.xsize * shrinkFactor) / 2.0
        val yShrink = (orig.ysize * shrinkFactor) / 2.0
        val zShrink = (orig.zsize * shrinkFactor) / 2.0

        val x1 = pos.x + box.minX + xShrink
        val y1 = pos.y + box.minY + yShrink
        val z1 = pos.z + box.minZ + zShrink
        val x2 = pos.x + box.maxX + xShrink
        val y2 = pos.y + box.maxY + yShrink
        val z2 = pos.z + box.maxZ + zShrink

        val sideColor = lerpColor(
            startSideColor.red, startSideColor.green, startSideColor.blue, startSideColor.alpha / 2,
            endSideColor.red, endSideColor.green, endSideColor.blue, endSideColor.alpha / 2,
            progress,
        )

        val lineColor = lerpColor(
            startLineColor.red, startLineColor.green, startLineColor.blue, startLineColor.alpha,
            endLineColor.red, endLineColor.green, endLineColor.blue, endLineColor.alpha,
            progress,
        )
        event.renderer.box(x1, y1, z1, x2, y2, z2, sideColor, lineColor, lineWidth.toFloat())
    }

    private fun lerpColor(
        r1: Int, g1: Int, b1: Int, a1: Int,
        r2: Int, g2: Int, b2: Int, a2: Int,
        progress: Double,
    ): Int {
        val r = (r1 + (r2 - r1) * progress).roundToInt().coerceIn(0, 255)
        val g = (g1 + (g2 - g1) * progress).roundToInt().coerceIn(0, 255)
        val b = (b1 + (b2 - b1) * progress).roundToInt().coerceIn(0, 255)
        val a = (a1 + (a2 - a1) * progress).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

}
