package com.github.epsilon.modules.impl.combat.elytracombat.helper

import com.github.epsilon.kernel.gameplay.entity.movement.FlightPhysics
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import net.minecraft.world.phys.Vec3

/** 推演候选视角。普通模式按原版滑翔与烟花惯性推演，烟花控制模式按瞬时转向速度推演。 */
internal class SpearPilot(
    private val space: FlightSpace,
    private val from: Vec3,
    private val motion: Vec3,
    private val gravity: Double,
    private val boosted: Boolean,
    private val fireworkControl: Boolean = false,
) {
    private val instantControl get() = fireworkControl && boosted
    private val controlSpeed get() = maxOf(1.9, motion.length())

    // LivingEntity.travelFallFlying 先移动，随后 FireworkRocketEntity.tick 沿视线加速。
    private fun afterRocket(glide: Vec3, look: Vec3) = when {
        instantControl -> look.scale(controlSpeed)
        boosted -> FlightPhysics.boost(glide, look)
        else -> glide
    }

    fun next(aim: Rotation): Vec3 =
        if (instantControl) aim.look().scale(controlSpeed)
        else FlightPhysics.glide(motion, aim.look(), gravity, FlightPhysics.lift(aim.pitch))

    fun clearAhead(look: Vec3, ticks: Int): Boolean {
        var pos = from
        var velocity = motion
        repeat(ticks) {
            val step = if (instantControl) look.scale(controlSpeed) else FlightPhysics.glide(velocity, look, gravity)
            val next = pos.add(step)
            if (!space.sweep(pos, next)) return false
            pos = next
            velocity = afterRocket(step, look)
        }
        return true
    }

    fun canHandBack(look: Vec3): Boolean {
        if (boosted && look.y < -0.1) return false
        return space.clear(from, from.add(0.0, 2.5, 0.0)) && clearAhead(look, 10)
    }

    /** 刺击需要对准目标，但不能为此牺牲下一刻的拉起空间。 */
    fun canPullOut(aim: Rotation, step: Vec3 = next(aim)): Boolean {
        val pos = from.add(step)
        if (!space.sweep(from, pos)) return false
        val velocity = afterRocket(step, aim.look())
        for (pitch in PULL_OUT_PITCHES) {
            val look = Vec3.directionFromRotation(pitch, aim.yaw)
            val escape = if (instantControl) look.scale(controlSpeed)
            else FlightPhysics.glide(velocity, look, gravity, FlightPhysics.lift(pitch))
            if (space.sweep(pos, pos.add(escape))) return true
        }
        return false
    }

    /**
     * 以未来四刻在折线上的期望位置为参照。先试惯性补偿后的航向，接近拐角或障碍时
     * 再评估其他朝向。已经来不及完全避开时，优先争取更多无碰撞时间。
     */
    fun follow(waypoint: Vec3, following: Vec3? = null): Rotation {
        val delta = waypoint.subtract(from)
        val distance = delta.length()
        val direction = delta.normalize()
        val forward = following?.subtract(waypoint)?.normalize() ?: direction
        fun along(d: Double) = if (d <= distance) from.add(direction.scale(d))
        else waypoint.add(forward.scale(d - distance))

        val stepScale = if (instantControl) controlSpeed else 1.55
        val expected = Array(4) { along((it + 1) * stepScale) }
        val target = along(if (instantControl) minOf(distance, 6.0) else 5.8)
        // 烟花控制无原版惯性滞后，不能叠加 motion*1.65 过冲补偿，否则近身会大幅偏航。
        val correction = if (boosted && !fireworkControl) motion.scale(1.65) else Vec3.ZERO
        val base = RotationUtils.calculate(from.add(correction), target.add(0.0, if (instantControl) 0.0 else 0.14, 0.0))
        var best = base
        var bestScore = Double.MAX_VALUE

        fun trial(yaw: Float, pitch: Float) {
            val aim = Rotation(yaw, pitch.coerceIn(-89f, 89f))
            val look = aim.look()
            val lift = FlightPhysics.lift(aim.pitch)
            var velocity = motion
            var pos = from
            var cost = 0.0
            for (tick in expected.indices) {
                val step = if (instantControl) look.scale(controlSpeed) else FlightPhysics.glide(velocity, look, gravity, lift)
                val next = pos.add(step)
                cost += next.distanceToSqr(expected[tick])
                if (cost >= bestScore) return
                if (!space.sweep(pos, next)) {
                    cost += 1000.0 * (expected.size - tick)
                    break
                }
                // 峡谷内优先走廊道中央，为下一次转向留空间，窄缝仍可通过。
                if (space.nearWall(next)) cost += 2.5
                if (cost >= bestScore) return
                pos = next
                velocity = afterRocket(step, look)
            }
            if (cost < bestScore) {
                bestScore = cost
                best = aim
            }
        }

        trial(base.yaw, base.pitch)
        if (bestScore < 0.4) return best
        val straight = RotationUtils.calculate(from, waypoint)
        trial(straight.yaw, straight.pitch)
        trial(base.yaw, -1.2f)
        if (bestScore < 1.0) return best
        for (offset in STEERING_OFFSETS) {
            trial(base.yaw + offset, base.pitch)
            trial(base.yaw, base.pitch + offset)
        }
        if (bestScore > 50.0) {
            for (offset in ESCAPE_YAWS) {
                for (pitch in ESCAPE_PITCHES) trial(base.yaw + offset, pitch)
            }
        }
        return best
    }

    private fun Vec3.horizontalDirection() =
        if (horizontalDistance() < 0.05) Vec3.Z_AXIS else horizontal().normalize()

    fun exitDirection(): Vec3 {
        val forward = motion.horizontalDirection()
        val side = forward.cross(Vec3.Y_AXIS)
        for (dir in listOf(forward, side, side.reverse(), forward.reverse())) {
            val ahead = from.add(dir.scale(12.0))
            if (space.clear(from, ahead.add(0.0, 12.0, 0.0)) || space.clear(from, ahead)) return dir
        }
        return forward
    }

    fun escape(direction: Vec3): Rotation {
        val forward = direction.horizontalDirection()
        val climb = from.add(forward.scale(3.5)).add(0.0, 5.0, 0.0)
        if (space.clear(from, climb)) return follow(climb)
        // 低顶棚下先从前方脱离，在有净空的位置再抬头。
        val exit = from.add(forward.scale(6.0))
        for (rise in EXIT_HEIGHTS) {
            val point = exit.add(0.0, rise, 0.0)
            if (space.clear(from, point)) return follow(point)
        }
        return follow(climb)
    }

    private fun Rotation.look() = Vec3.directionFromRotation(pitch, yaw)

    private companion object {
        val PULL_OUT_PITCHES = floatArrayOf(-60f, -12f, 0f, 24f)
        val STEERING_OFFSETS = floatArrayOf(-10f, 10f, -25f, 25f, -50f, 50f, -85f, 85f)
        val ESCAPE_YAWS = floatArrayOf(0f, 45f, -45f, 90f, -90f, 135f, -135f, 180f)
        val ESCAPE_PITCHES = floatArrayOf(-1.2f, -35f, 32f, -70f)
        val EXIT_HEIGHTS = doubleArrayOf(3.0, 1.5, 0.7, 0.25, 0.0)
    }
}
