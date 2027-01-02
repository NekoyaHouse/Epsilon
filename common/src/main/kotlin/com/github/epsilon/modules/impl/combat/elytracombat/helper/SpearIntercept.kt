package com.github.epsilon.modules.impl.combat.elytracombat.helper

import com.github.epsilon.kernel.gameplay.entity.movement.FlightPhysics
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.roundToInt

/** 以服务器最近同步的位置为基准。飞向预计交会点，但瞄准下一次服务器判定时的目标。 */
internal class SpearIntercept(private val target: LivingEntity) {
    data class Prediction(val aim: Vec3, val meet: Vec3, val motion: Vec3)

    private var last: Vec3? = null
    private var updated = 0
    private var lastGlide = Int.MIN_VALUE / 2
    private var velocity = Vec3.ZERO

    private fun track(pos: Vec3, tick: Int) {
        val previous = last
        if (previous != pos) {
            val dt = tick - updated
            val delta = previous?.let(pos::subtract)
            velocity = when {
                delta == null || dt !in 1..5 -> target.position().subtract(target.oldPosition())
                delta.lengthSqr() > 16.0 * dt * dt -> Vec3.ZERO
                else -> {
                    val average = delta.scale(1.0 / dt)
                    if (target.onGround() || target.isFallFlying || target.isInLiquid) average
                    else Vec3(average.x, FlightPhysics.lastVerticalStep(delta.y, dt, target.gravity), average.z)
                }
            }
            if (velocity.lengthSqr() > 16.0) velocity = Vec3.ZERO
            last = pos
            updated = tick
        }
        if (tick - updated > 4) velocity = Vec3.ZERO
        val airborneFlight = target.isFallFlying ||
                (!target.onGround() && !target.isInLiquid && !target.onClimbable() &&
                        (velocity.lengthSqr() > 0.25 || velocity.y > 0.25))
        if (airborneFlight) lastGlide = tick
    }

    fun predict(eye: Vec3, speed: Double, reach: Double, ping: Int, tick: Int): Prediction {
        val sync = target.interpolation.target()
        val pos = sync?.position() ?: target.position()
        track(pos, tick)
        var box = target.boundingBox.move(pos.subtract(target.position()))
        var center = box.center
        if (target.onGround() && velocity.lengthSqr() < 1e-8) return Prediction(center, center, Vec3.ZERO)

        val look = if (target.isFallFlying) {
            sync?.let { Vec3.directionFromRotation(it.xRot(), it.yRot()) } ?: target.lookAngle
        } else null
        // 甲飞目标大部分刻 fallFlying 为假，按匀速外推而非自由落体预测。
        val fakeOrGliding = target.isFallFlying ||
                (!target.onGround() && !target.isInLiquid && !target.onClimbable() && tick - lastGlide <= 24)
        // 对高速变向的空中目标收紧过期外推量，避免对方突然急转俯冲时预测点大幅飞过头。
        val stale = if (fakeOrGliding) ((tick - updated).coerceAtMost(2) + 1) / 2 else (tick - updated).coerceAtMost(3)
        val lead = 1 + (ping / 50.0).roundToInt().coerceIn(0, 4) + stale
        val carried = target.isInLiquid || target.isPassenger
        val risingGravity = target.gravity
        val fallingGravity = FlightPhysics.gravity(target, 0.0)
        var motion = velocity
        var aim = center
        var nextMotion = motion
        // 对空中高速目标过度外推(12刻)会让交会点越过己方，导致双方持续同向爬升追尾。
        val maxStep = if (fakeOrGliding) lead + 3 else lead + 12
        for (step in 1..maxStep) {
            val gravity = if (motion.y > 0) risingGravity else fallingGravity
            val desired = when {
                look != null -> FlightPhysics.glide(motion, look, gravity)
                fakeOrGliding || carried -> motion
                else -> Vec3(motion.x, (motion.y - gravity) * 0.98f, motion.z)
            }
            val actual = Entity.collideBoundingBox(target, desired, box, target.level(), emptyList())
            val clipped = abs(actual.y - desired.y) > 1e-6
            box = box.move(actual)
            center = box.center
            motion = if (clipped) Vec3(actual.x, 0.0, actual.z) else actual
            if (step <= lead) {
                aim = center
                nextMotion = motion
            }
            // 落地后不再重复碰撞检测。跳跃顶点和撞到顶棚时仍要继续推演下落。
            if (clipped && desired.y < 0.0 && motion.lengthSqr() < 1e-8) break
            if (step >= lead && eye.distanceTo(center) <= reach + speed * (step - lead + 1)) break
        }
        // 快速下落时瞄准相邻两刻碰撞箱的重合区域，减少服务端判定晚一刻时从头顶擦过的情况。
        if (look == null && !fakeOrGliding && !carried && nextMotion.y < 0.0) {
            val offset = maxOf(nextMotion.y * 0.5, -target.bbHeight * 0.4)
            aim = aim.add(0.0, offset, 0.0)
        }
        return Prediction(aim, center, nextMotion)
    }
}
