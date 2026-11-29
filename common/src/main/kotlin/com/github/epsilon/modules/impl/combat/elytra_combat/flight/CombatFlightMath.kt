package com.github.epsilon.modules.impl.combat.elytra_combat.flight

import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

/** SlimefunHelper ElytraBot 的球面切线和近身穿越几何；不读取游戏状态。 */
internal object CombatFlightMath {
    fun upperTangent(center: Vec3, radius: Double, eye: Vec3): Vec3 {
        val delta = eye.subtract(center)
        val unit = delta.normalize()
        var vertical = if (abs(unit.y) > 1.0E-8) {
            Vec3(unit.x, -unit.horizontalDistanceSqr() / unit.y, unit.z).normalize()
        } else Vec3(0.0, 1.0, 0.0)
        // 正上/正下方没有唯一切平面，选择固定水平轴以避免零向量。
        if (vertical.lengthSqr() < 1.0E-8) vertical = Vec3(1.0, 0.0, 0.0)
        val first: Vec3
        val second: Vec3
        if (delta.lengthSqr() <= radius * radius) {
            first = vertical
            second = vertical.scale(-1.0)
        } else {
            val cut = radius * radius / delta.length()
            val half = sqrt(maxOf(0.0, radius * radius - cut * cut))
            val midpoint = unit.scale(cut).subtract(delta)
            first = midpoint.add(vertical.scale(half))
            second = midpoint.subtract(vertical.scale(half))
        }
        return (if (first.y > second.y) first else second).add(0.0, 0.01, 0.0)
    }

    fun passthrough(direction: Vec3, velocity: Vec3): Vec3 =
        if (direction.x * velocity.x + direction.z * velocity.z < 0.0) direction.scale(-1.0) else direction

    fun sideStep(direction: Vec3, amount: Double): Vec3 {
        val horizontal = Vec3(direction.x, 0.0, direction.z).normalize()
        val side = if (horizontal.lengthSqr() < 1.0E-8) Vec3(0.0, 0.0, -1.0)
            else Vec3(horizontal.z, 0.0, -horizontal.x)
        return direction.normalize().add(side.scale(amount))
    }
}
