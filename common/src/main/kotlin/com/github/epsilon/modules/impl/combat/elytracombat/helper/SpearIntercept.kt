package com.github.epsilon.modules.impl.combat.elytracombat.helper

import com.github.epsilon.kernel.gameplay.entity.movement.FlightPhysics
import com.github.epsilon.kernel.gameplay.entity.prediction.TargetMotionState
import com.github.epsilon.managers.EntityPredictionManager
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.roundToInt

/** 以服务器最近同步的位置和 NV_EMA 平滑速度为基准。飞向预计交会点，同时输出行为分类。 */
internal class SpearIntercept(private val target: LivingEntity) {
    data class Prediction(
        val aim: Vec3,
        val meet: Vec3,
        val motion: Vec3,
        val action: TargetMotionState,
    )

    fun predict(eye: Vec3, speed: Double, reach: Double, ping: Int, tick: Int): Prediction {
        val track = EntityPredictionManager.track(target, tick)
        val sync = target.interpolation.target()
        val pos = track.syncedPosition(target.position())
        val action = track.classifyAction(eye, tick, target.onGround())
        val fakeOrGliding = track.isAirborneFlying(target, tick)
        val ema = track.emaVelocity(tick, windowTicks = 8)
        var box = target.boundingBox.move(pos.subtract(target.position()))
        var center = box.center
        if (target.onGround() && ema.lengthSqr() < 1e-8) return Prediction(center, center, Vec3.ZERO, action)

        val look = if (target.isFallFlying) {
            sync?.let { Vec3.directionFromRotation(it.xRot(), it.yRot()) } ?: target.lookAngle
        } else null
        val blank = track.blankTicks(tick)
        // 对高速变向/盘旋的空中目标收紧过期外推量，避免对方突然急转俯冲时预测点大幅飞过头。
        val stale = when {
            fakeOrGliding && action == TargetMotionState.CIRCLING -> (blank.coerceAtMost(2)) / 2
            fakeOrGliding -> (blank.coerceAtMost(2) + 1) / 2
            else -> blank.coerceAtMost(3)
        }
        val lead = 1 + (ping / 50.0).roundToInt().coerceIn(0, 4) + stale
        val carried = target.isInLiquid || target.isPassenger
        val risingGravity = target.gravity
        val fallingGravity = FlightPhysics.gravity(target, 0.0)
        var motion = ema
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
        return Prediction(aim, center, nextMotion, action)
    }
}
