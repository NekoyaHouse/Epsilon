package com.github.epsilon.modules.impl.combat.automace

import com.github.epsilon.events.impl.Render3DEvent
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.kernel.time.TickTimer
import net.minecraft.util.ARGB
import net.minecraft.world.entity.Entity
import net.minecraft.world.phys.Vec3
import java.awt.Color
import kotlin.math.cos
import kotlin.math.sin

internal class AutoMaceTargetRenderer {

    private val markers = ArrayList<TargetMarker>()
    private val markerTimer = TickTimer().apply { time = 0L }

    fun addTargetMarker(target: Entity?) {
        if (target == null) return
        if (markerTimer.tickAndReset(MARKER_LIFETIME_MILLIS)) {
            val radius = target.bbWidth * 2.0f
            markers.add(
                TargetMarker(
                    target = target,
                    lastPos = target.position(),
                    radius = radius,
                    expiresAtMillis = System.currentTimeMillis() + MARKER_LIFETIME_MILLIS
                )
            )
        }
    }

    fun reset() {
        markers.clear()
        markerTimer.time = 0L
    }

    fun render(event: Render3DEvent, configuredColor: Color) {
        val now = System.currentTimeMillis()
        markers.removeIf { now >= it.expiresAtMillis }
        if (markers.isEmpty()) return

        val partialTick = mc.deltaTracker.getGameTimeDeltaPartialTick(true)
        val baseArgb = configuredColor.rgb

        for (marker in markers) {
            val markerPos = if (marker.target.isAlive) {
                marker.target.getPosition(partialTick).also { marker.lastPos = it }
            } else {
                marker.lastPos
            }

            val remainingRatio = (marker.expiresAtMillis - now).toFloat() / MARKER_LIFETIME_MILLIS.toFloat()
            val progress = 1.0f - remainingRatio.coerceIn(0.0f, 1.0f)
            val radius = (progress * marker.radius).toDouble()
            val alpha = 1.0f - progress
            val color = ARGB.multiplyAlpha(baseArgb, alpha)

            drawCircle(event, markerPos.x, markerPos.y, markerPos.z, radius, CIRCLE_SEGMENTS, color)
        }
    }

    private fun drawCircle(
        event: Render3DEvent,
        centerX: Double,
        centerY: Double,
        centerZ: Double,
        radius: Double,
        segments: Int,
        argb: Int,
    ) {
        if (radius <= 1.0e-5) return
        var prevX = centerX + radius
        var prevZ = centerZ
        for (segment in 1..segments) {
            val angle = (Math.PI * 2.0) * segment / segments
            val nextX = centerX + radius * cos(angle)
            val nextZ = centerZ + radius * sin(angle)
            event.renderer.line(prevX, centerY, prevZ, nextX, centerY, nextZ, argb, 1.0f)
            prevX = nextX
            prevZ = nextZ
        }
    }

    private data class TargetMarker(
        val target: Entity,
        var lastPos: Vec3,
        val radius: Float,
        val expiresAtMillis: Long,
    )

    companion object {
        private const val MARKER_LIFETIME_MILLIS = 1500L
        private const val CIRCLE_SEGMENTS = 32
    }

}
