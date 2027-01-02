package com.github.epsilon.modules.impl.movement.elytrafly

import com.github.epsilon.kernel.gameplay.entity.movement.FlightPhysics
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

internal object GrimFireworkBox {
    private const val RESCALE = 1.65

    /**
     * 计算 GrimFireworkBox 下对应偏航角的峰值垂直爬升俯仰角（约 -57° ~ -59°）。
     * 该角度使水平分量顶满盒边界并保留气动抬升，稳态爬升可达 ~2.88~3.07 格/刻，
     * 远高于 -75°~-90° 的 ~1.55~1.61 格/刻。
     */
    fun optimalClimbPitch(yaw: Float): Float {
        val rad = Math.toRadians(yaw.toDouble())
        val axisMax = maxOf(abs(sin(rad)), abs(cos(rad)))
        return (-59.0 + (1.0 - axisMax) * 6.8).toFloat()
    }

    fun velocity(
        previous: Vec3,
        look: Vec3,
        lastLook: Vec3,
        includedPosition: Boolean,
        gravity: Double,
        maxSpeed: Double,
    ): Vec3 {
        val glide = FlightPhysics.glide(previous, look, gravity)
        val margin = if (includedPosition) 0.05 else 0.0
        val direction = look.normalize()
        val last = lastLook.normalize()
        var distance = Double.POSITIVE_INFINITY

        // 射线从盒子中心出发，各轴半宽除以投影长度的最小值就是出口距离。
        fun center(speed: Double, aim: Double, oldAim: Double): Double {
            val low = maxOf(-1.0, minOf(-margin, aim) + minOf(-margin, oldAim)) * RESCALE
            val high = minOf(1.0, maxOf(margin, aim) + maxOf(margin, oldAim)) * RESCALE
            val min = minOf(0.0, low - speed)
            val max = maxOf(0.0, high - speed)
            if (abs(aim) > 1e-12) distance = minOf(distance, (max - min) / (2.0 * abs(aim)))
            return (min + max) * 0.5
        }

        val origin = glide.add(
            center(previous.x, direction.x, last.x),
            center(previous.y, direction.y, last.y),
            center(previous.z, direction.z, last.z),
        )
        val target = if (distance.isFinite()) origin.add(direction.scale(distance)) else glide
        val length = target.length()
        return if (length > maxSpeed) target.scale(maxSpeed / length) else target
    }
}
