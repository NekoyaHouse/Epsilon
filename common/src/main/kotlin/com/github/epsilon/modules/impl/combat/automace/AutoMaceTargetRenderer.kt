// Adapted from open-zio's AutoMaceTargetRenderer (MIT). See NOTICE.md.
package com.github.epsilon.modules.impl.combat.automace

import com.github.epsilon.graphics.render3d.Renderer3D
import net.minecraft.world.entity.Entity
import java.awt.Color
import kotlin.math.cos
import kotlin.math.sin

/** 标记的生成间隔和生命周期相同，同时最多存在一个圆环。 */
internal class AutoMaceTargetRenderer {
    private var target: Entity? = null
    private var started = 0L
    private var radius = 0.0

    fun reset() {
        target = null
    }

    fun mark(entity: Entity, now: Long) {
        if (target != null && now - started < LIFETIME) return
        target = entity
        started = now
        radius = entity.bbWidth * 2.0
    }

    fun render(renderer: Renderer3D, partialTick: Float, color: Color, now: Long) {
        val entity = target ?: return
        val progress = (now - started).toDouble() / LIFETIME
        if (progress >= 1.0) return reset()
        val center = entity.getPosition(partialTick)
        val r = radius * progress
        val argb = (color.rgb and 0xFFFFFF) or ((color.alpha * (1.0 - progress)).toInt() shl 24)
        for (i in 0 until SEGMENTS) {
            renderer.line(
                center.x + X[i] * r, center.y, center.z + Z[i] * r,
                center.x + X[i + 1] * r, center.y, center.z + Z[i + 1] * r, argb,
            )
        }
    }

    private companion object {
        const val LIFETIME = 1500L
        const val SEGMENTS = 32
        val X = DoubleArray(SEGMENTS + 1) { cos(it * 2 * Math.PI / SEGMENTS) }
        val Z = DoubleArray(SEGMENTS + 1) { sin(it * 2 * Math.PI / SEGMENTS) }
    }
}
