package com.github.epsilon.modules.impl.combat.automace

import net.minecraft.world.entity.Entity
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.atan2

internal object AutoMaceFlight {
    fun targetMotion(target: Entity): Vec3 {
        val motion = Vec3(target.x - target.xo, 0.0, target.z - target.zo)
        return if (motion.lengthSqr() > 1.0) motion.normalize() else motion
    }

    fun shouldDive(
        distance: Double,
        altitude: Double,
        height: Double,
        striking: Boolean,
        range: Double,
        overhead: Boolean,
    ): Boolean {
        // 俯冲时留出转弯余量，目标拉开距离后重新爬升。
        if (striking) return distance <= altitude.coerceAtLeast(0.0) * 1.5 + range
        // 头顶受阻时允许提前攻击近处的目标，远处仍需先水平接近。
        if (overhead) return distance <= maxOf(altitude, range)
        return altitude >= height && distance <= altitude
    }

    fun approachPitch(altitude: Double, height: Double, angle: Double): Float {
        // 接近设定高度时逐渐改平，微抬头抵消滑翔损失。
        val rise = (height - altitude).coerceAtLeast(0.0) + 0.1
        return -Math.toDegrees(atan2(rise, 3.0)).coerceAtMost(angle).toFloat()
    }

    fun canSwap(
        position: Vec3,
        velocity: Vec3,
        gravity: Double,
        eyeHeight: Double,
        target: AABB,
        targetMotion: Vec3,
        range: Double,
        strict: Boolean,
    ): Boolean {
        if (velocity.y >= 0.0) return false
        // 换装后保留当前惯性，按退出滑翔后的眼高和空中阻力检查能否进入攻击范围。
        var feet = position
        var movement = velocity
        // 预留一刻退出滑翔，普通和严格换装分别再提前两刻和三刻。
        val ticks = if (strict) 4 else 3
        for (tick in 1..ticks) {
            feet = feet.add(movement)
            if (feet.y <= target.minY) return false
            val movingTarget = target.move(targetMotion.scale(tick.toDouble()))
            if (movingTarget.distanceToSqr(feet.add(0.0, eyeHeight, 0.0)) <= range * range) return true
            movement = nextAirVelocity(movement, gravity)
        }
        return false
    }

    fun nextAirVelocity(velocity: Vec3, gravity: Double): Vec3 =
        Vec3(velocity.x * 0.91f, (velocity.y - gravity) * 0.98f, velocity.z * 0.91f)
}
