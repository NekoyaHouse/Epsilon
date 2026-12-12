package com.github.epsilon.kernel.render.effect

import com.github.epsilon.events.impl.Render3DEvent
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.kernel.jvm.NonNullContext
import net.minecraft.util.Mth
import net.minecraft.world.entity.LivingEntity
import java.awt.Color
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

object CircleESP {

    context(nn: NonNullContext)
    fun render(event: Render3DEvent, target: LivingEntity, sideColor: Color, lineColor: Color, alphaFactor: Float) {
        val renderer = if (nn.player.hasLineOfSight(target)) event.depthRenderer else event.renderer

        val ticks = (System.currentTimeMillis() % 1000000).toFloat() * 0.004f
        val alpha = 0.35f + 0.65f * ((Mth.sin((ticks * 1.8f).toDouble()) + 1.0f) * 0.5f) * alphaFactor

        val tickDelta = mc.deltaTracker.getGameTimeDeltaPartialTick(true)
        val x = Mth.lerp(tickDelta.toDouble(), target.xo, target.x)
        val y = Mth.lerp(tickDelta.toDouble(), target.yo, target.y) + sin(ticks.toDouble()) + 1.0
        val z = Mth.lerp(tickDelta.toDouble(), target.zo, target.z)

        val radius =
            ((target.boundingBox.maxX - target.boundingBox.minX) + (target.boundingBox.maxZ - target.boundingBox.minZ)) * 0.5
        val skirtOffset = -sin((ticks + 1.0f).toDouble()) / 2.7

        val topArgb = Color(
            sideColor.red,
            sideColor.green,
            sideColor.blue,
            (0.52f * alpha * 255.0f).roundToInt().coerceIn(0, 255)
        ).rgb
        val bottomArgb = Color(sideColor.red, sideColor.green, sideColor.blue, 0).rgb

        val skirtSegments = 64
        val triMesh = renderer.triangles
        triMesh.ensureCapacity(skirtSegments * 2, skirtSegments * 6)
        val topIndices = IntArray(skirtSegments)
        val bottomIndices = IntArray(skirtSegments)
        for (i in 0 until skirtSegments) {
            val angle = i * (PI * 2.0 / skirtSegments)
            val px = x + radius * cos(angle)
            val pz = z + radius * sin(angle)
            bottomIndices[i] = triMesh.vec3(px, y + skirtOffset, pz).color(bottomArgb).next()
            topIndices[i] = triMesh.vec3(px, y, pz).color(topArgb).next()
        }
        for (i in 0 until skirtSegments) {
            val next = (i + 1) % skirtSegments
            triMesh.quad(bottomIndices[i], topIndices[i], topIndices[next], bottomIndices[next])
        }

        val lineSegments = 90
        val lineArgb = Color(
            lineColor.red,
            lineColor.green,
            lineColor.blue,
            (lineColor.alpha * alpha).roundToInt().coerceIn(0, 255)
        ).rgb

        renderer.wideLines.ensureCapacity(lineSegments * 4, lineSegments * 6)
        for (j in 0 until lineSegments) {
            val a1 = j * (PI * 2.0 / lineSegments)
            val a2 = (j + 1) * (PI * 2.0 / lineSegments)
            renderer.line(
                x + radius * cos(a1), y, z + radius * sin(a1),
                x + radius * cos(a2), y, z + radius * sin(a2),
                lineArgb,
                2.0f
            )
        }
    }

}
