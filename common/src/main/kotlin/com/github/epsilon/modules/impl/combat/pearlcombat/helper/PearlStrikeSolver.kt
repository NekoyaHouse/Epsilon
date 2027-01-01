package com.github.epsilon.modules.impl.combat.pearlcombat.helper

import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import net.minecraft.world.item.EnderpearlItem
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

internal object PearlStrikeSolver {
    private const val POWER = EnderpearlItem.PROJECTILE_SHOOT_POWER.toDouble()
    private const val DRAG = 0.99f.toDouble()
    private const val GRAVITY = 0.03


    private fun advance(velocity: Vec3) = velocity.subtract(0.0, GRAVITY, 0.0).scale(DRAG)

    /**
     * boxes[0] 是珍珠第一次移动时的目标碰撞箱。将投掷者速度与重力产生的位移
     * 单独积分，剩余的射程只与初速度和阻力有关。在线段上求最接近箱中心的瞄点。
     */
    fun aim(origin: Vec3, inherited: Vec3, boxes: List<AABB>): Rotation? {
        var base = origin
        var velocity = inherited
        var radius = 0.0
        var speed = POWER
        for ((index, box) in boxes.withIndex()) {
            velocity = advance(velocity)
            speed *= DRAG
            val offset = box.center.subtract(base)
            val startError = offset.length() - radius
            val endError = offset.subtract(velocity).length() - (radius + speed)
            // 在某一刻仅能触及碰撞箱近侧时，中心可能仍在射程外。
            val safe = safeBox(box, index + 1)
            val reach = safe.center.distanceTo(Vec3(safe.maxX, safe.maxY, safe.maxZ))
            if (endError < reach && startError > -reach) {
                val fraction =
                    if (startError > endError) (startError / (startError - endError)).coerceIn(0.0, 1.0) else 0.5
                val direction = offset.subtract(velocity.scale(fraction)).normalize()
                val from = base.add(direction.scale(radius))
                val to = base.add(velocity).add(direction.scale(radius + speed))
                if (safe.clip(from, to).isPresent && box.inflate(InterceptSolver.margin(index + 1))
                        .clip(from, to).isPresent
                ) {
                    return RotationUtils.calculate(Vec3.ZERO, direction)
                }
            }
            base = base.add(velocity)
            radius += speed
        }
        return null
    }

    // 留出约两倍单轴散布标准差，并按珍珠真实年龄计算原版碰撞容差。
    private fun safeBox(box: AABB, age: Int) =
        box.inflate(InterceptSolver.margin(age) - 0.021 * age)

    /** 按最终转角逐段复核，只检查到进入目标碰撞箱的位置，允许目标身后有墙。 */
    fun hits(
        origin: Vec3, inherited: Vec3, boxes: List<AABB>, rotation: Rotation,
        clear: (Vec3, Vec3, Int) -> Boolean
    ): Boolean {
        var velocity = Vec3.directionFromRotation(rotation.pitch, rotation.yaw).normalize().scale(POWER).add(inherited)
        var from = origin
        for ([index, box] in boxes.withIndex()) {
            val age = index + 1
            velocity = advance(velocity)
            val to = from.add(velocity)
            val hit = box.inflate(InterceptSolver.margin(age)).clip(from, to)
            if (!clear(from, hit.orElse(to), age)) return false
            if (hit.isPresent && safeBox(box, age).clip(from, to).isPresent) return true
            from = to
        }
        return false
    }
}
