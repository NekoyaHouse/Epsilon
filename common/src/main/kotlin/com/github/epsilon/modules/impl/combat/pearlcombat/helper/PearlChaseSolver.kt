package com.github.epsilon.modules.impl.combat.pearlcombat.helper

import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import net.minecraft.world.item.EnderpearlItem
import net.minecraft.world.phys.Vec3
import kotlin.math.abs

internal object PearlChaseSolver {
    private const val POWER = EnderpearlItem.PROJECTILE_SHOOT_POWER.toDouble()
    private const val DRAG = 0.99f.toDouble()

    data class Landing(val position: Vec3, val impact: Vec3, val ticks: Int)
    data class Aim(val rotation: Rotation, val errorSq: Double, val ticks: Int)

    fun launch(rotation: Rotation, inherited: Vec3): Vec3 =
        Vec3.directionFromRotation(rotation.pitch, rotation.yaw).normalize().scale(POWER).add(inherited)

    fun advance(velocity: Vec3, water: Boolean = false, gravity: Double = 0.03): Vec3 =
        velocity.subtract(0.0, gravity, 0.0).scale(if (water) 0.8f.toDouble() else DRAG)

    /**
     * 把继承速度和重力单独积分，剩余位移的长度只与飞行时间有关。
     * 球面先后两次经过目标，分别给出低抛和高抛方向。用实际碰撞结果筛选角度。
     */
    fun solve(
        origin: Vec3, inherited: Vec3, target: Landing, limit: Int, maxError: Double, timeWeight: Double,
        trace: (Rotation) -> Landing?
    ): Aim? {
        var best: Aim? = null
        var bestScore = Double.POSITIVE_INFINITY
        fun evaluate(rotation: Rotation) {
            val landing = trace(rotation) ?: return
            val error = target.position.distanceToSqr(landing.position)
            val score = error + landing.ticks * timeWeight
            if (error <= maxError * maxError && score < bestScore) {
                best = Aim(rotation, error, landing.ticks)
                bestScore = score
            }
        }

        var center = origin
        var velocity = inherited
        var speed = POWER
        var radius = 0.0
        var nearest = Double.POSITIVE_INFINITY
        var closest: Vec3? = null
        for (tick in 1..limit) {
            velocity = advance(velocity)
            speed *= DRAG
            val offset = target.impact.subtract(center)
            val before = offset.length() - radius
            val next = offset.subtract(velocity)
            val after = next.length() - (radius + speed)
            if (abs(after) < nearest) {
                nearest = abs(after)
                closest = next
            }
            if (before * after <= 0.0 && before != after) {
                val fraction = (before / (before - after)).coerceIn(0.0, 1.0)
                val aim = RotationUtils.calculate(Vec3.ZERO, offset.subtract(velocity.scale(fraction)))
                evaluate(aim)
                // 目标与投掷者的入射角不同，相同的碰撞点也可能相差一整步。
                for (pitch in floatArrayOf(-0.25f, 0.25f, -0.8f, 0.8f, -1.8f, 1.8f)) {
                    if (best?.errorSq?.let { it < 0.04 } == true) break
                    evaluate(Rotation(aim.yaw, (aim.pitch + pitch).coerceIn(-90f, 90f)))
                }
                if (bestScore <= tick * timeWeight + 0.04) break
            }
            center = center.add(velocity)
            radius += speed
        }
        // 最大射程附近可能只有切点，或仅能落在容许误差内。
        if (best == null && nearest <= maxError && closest != null) evaluate(
            RotationUtils.calculate(
                Vec3.ZERO,
                closest
            )
        )
        return best
    }
}
