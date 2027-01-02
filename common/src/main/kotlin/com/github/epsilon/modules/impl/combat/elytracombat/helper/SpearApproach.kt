package com.github.epsilon.modules.impl.combat.elytracombat.helper

import com.github.epsilon.kernel.gameplay.entity.prediction.TargetMotionState
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.EntityPredictionManager
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.Vec3

internal class SpearApproach(private val target: LivingEntity) {
    sealed interface Plan
    object Waiting : Plan
    object Blocked : Plan
    object BreakOff : Plan
    class Fly(val heading: Rotation, val canBoost: Boolean = false, val charge: Boolean = false) : Plan

    private val intercept = SpearIntercept(target)
    private val navigator = SpearNavigator()
    private var bestDistance = Double.MAX_VALUE
    private var stalledTicks = 0
    private var outbound: Vec3? = null
    private var inheritedBoost = true
    private var committed = false
    private var contactTicks = 0

    context(nn: NonNullContext)
    fun plan(
        spear: SpearCharge.Spear,
        boosted: Boolean,
        chargeLead: Int,
        fakeFly: Boolean = false,
        fireworkControl: Boolean = false,
    ): Plan {
        if (!boosted) inheritedBoost = false
        val player = nn.player
        val space = SpearAirspace(player, fakeFly)
        val from = player.position()
        val eye = from.add(0.0, space.eyeHeight, 0.0)
        val range = player.getAttackRangeWith(spear.stack)
        val near = range.effectiveMinRange(player).toDouble()
        val far = range.effectiveMaxRange(player).toDouble()
        val latency = nn.connection.getPlayerInfo(player.uuid)?.latency ?: 0
        // 烟花控制下巡航速度更高，准确估算交会时间。
        val baseSpeed = if (fireworkControl && boosted) 2.0 else 1.6
        val speed = maxOf(baseSpeed, player.deltaMovement.length())
        val prediction = intercept.predict(eye, speed, far, latency, player.tickCount)
        val distance = eye.distanceTo(prediction.aim)
        val directVisible = space.visible(eye, prediction.aim)
        if (outbound == null && stalled(distance)) {
            if (directVisible) {
                bestDistance = distance
                stalledTicks = 0
            } else {
                return Blocked
            }
        }

        val center = prediction.meet.subtract(0.0, space.eyeHeight, 0.0)
        val goal = if (space.sweep(center, center)) center else center.add(0.0, 0.5, 0.0)
        val waypoint = navigator.waypoint(space, from, goal) ?: return Blocked
        if (waypoint == from && player.onGround()) return Waiting

        val delay = spear.weapon.delayTicks()
        val used = if (player.isUsingItem) player.ticksUsingItem else 0
        val wait = (delay + 1 - used).coerceAtLeast(0)
        if (!committed && waypoint == goal) {
            val toTarget = prediction.meet.subtract(eye)
            val distNow = toTarget.length()
            val oppClosing = if (distNow > 0.1) maxOf(0.0, -prediction.motion.dot(toTarget) / distNow) else 0.0
            val closingSpeed = speed + oppClosing
            val startBelow = if (fireworkControl && wait == 0) near + 2.0 else near + closingSpeed * maxOf(0, wait - 1)
            val turnAt = when {
                fireworkControl && wait == 0 && prediction.action == TargetMotionState.ESCAPING -> far + 4.5
                fireworkControl && wait == 0 -> far + 6.0
                fireworkControl && prediction.action == TargetMotionState.ESCAPING ->
                    (far + speed * (wait + 1)).coerceIn(far + 6.0, far + 16.0)
                fireworkControl -> (far + closingSpeed * (wait + 1)).coerceIn(far + 8.0, far + 22.0)
                else -> far + speed * (wait + 1)
            }
            updateRunUp(from, goal, distance, startBelow, turnAt)
        }
        val pilot = space.pilot(boosted || !player.isFallFlying, fireworkControl)
        val away = outbound
        // 己方尚未蓄满且对手持矛射线指向己方时，优先侧向闪避（参考 ElytraBot 反长矛机制）。
        val spearEvade = fireworkControl && wait > 0 && distance < 14.0 &&
                EntityPredictionManager.isThreateningWithSpear(target, player.boundingBox, player.tickCount, 12.0)
        val cruise = when {
            spearEvade -> {
                val lateral = prediction.aim.subtract(eye).horizontal()
                val side = if (lateral.lengthSqr() > 1e-4) Vec3(-lateral.z, 0.25, lateral.x).normalize() else Vec3.X_AXIS
                pilot.escape(side)
            }
            away != null -> pilot.escape(away)
            waypoint == from -> pilot.escape(player.deltaMovement)
            waypoint == goal -> pilot.follow(goal)
            else -> pilot.follow(waypoint, navigator.following ?: goal)
        }
        if (!player.isFallFlying) return Fly(cruise)

        // 烟花控制下只要已有烟花助推，在助跑阶段即可提前起蓄（钻石矛蓄满后可保持 200 刻），
        // 确保接敌时 wait == 0，杜绝 used=7..9 未蓄满就掠过目标。
        val charge = if (fireworkControl) {
            boosted || (away == null && distance <= far + speed * (delay + minOf(chargeLead, 3)))
        } else {
            away == null && distance <= far + speed * (delay + chargeLead)
        }
        if (away != null || distance > far + speed * 4 || wait > 2) {
            // 上一轮的烟花随时可能耗尽。等能滑行接敌或补过烟花再切矛，避免刚蓄力就被续火打断。
            val canCoast = away == null && player.deltaMovement.lengthSqr() > 1.0 &&
                    distance < far + speed * (delay + 2)
            val refuel = !boosted && (used == 0 || !canCoast)
            return Fly(cruise, canBoost = refuel, charge = charge && (fireworkControl || !inheritedBoost || canCoast))
        }

        // 只在最后几刻改瞄刺击点，先验算这一刻的位移和下一刻的拉起空间。
        val maxContact = if (fireworkControl) MAX_CONTROL_CONTACT_TICKS else MAX_CONTACT_TICKS
        if (contactTicks >= maxContact) return BreakOff
        val aim = strikeAim(prediction, eye, pilot, cruise, near, fireworkControl && boosted)
        val step = pilot.next(aim)
        val nextEye = eye.add(step)
        val gap = prediction.aim.distanceTo(nextEye)
        val direct = waypoint == goal
        val visible = space.visible(nextEye, prediction.aim)
        val aligned = (direct || visible) && pilot.canPullOut(aim, step)
        // 空战迎面交会时（特别是烟花控制/等待蓄力完成的最后 1~2 刻），预测点与 nextEye 交错会导致 gap < near，
        // 不能在 wait > 0 或仍面向目标穿刺时提前 BreakOff；一旦已经飞过目标身位则立刻脱离，避免原地 180° 往复折返。
        val toCurrent = prediction.meet.subtract(eye)
        val currentDist = toCurrent.length()
        val passedTarget = fireworkControl && wait == 0 && contactTicks > 0 &&
                player.deltaMovement.dot(toCurrent) < 0.0
        if (passedTarget) return BreakOff
        val passingThrough = fireworkControl && direct && aligned &&
                (wait > 0 || (currentDist <= far + speed * 1.5 && player.deltaMovement.dot(toCurrent) >= 0.0))
        if (direct && ((!passingThrough && gap < near) || !aligned)) return BreakOff
        if (aligned && visible && wait == 0) {
            val look = prediction.aim.subtract(nextEye).normalize()
            val closing = step.dot(look)
            val relative = maxOf(0.0, closing - prediction.motion.dot(look))
            // 烟花提前耗尽且已经飞过目标时，立即脱离，避免在射程外逆着惯性继续蓄力。
            if (!boosted && direct && gap > far && relative == 0.0) return BreakOff
            if (gap <= far + maxOf(0.0, closing) || (fireworkControl && currentDist <= far + speed)) {
                if (!spear.damage.test(used - delay, maxOf(closing, step.length()) * 20, maxOf(relative, closing) * 20, 1.0)) {
                    if (!fireworkControl || currentDist > far) return BreakOff
                }
                contactTicks++
            }
        }
        return Fly(if (aligned) aim else cruise, charge = charge)
    }

    private fun stalled(distance: Double): Boolean {
        if (distance < bestDistance - 0.5) {
            bestDistance = distance
            stalledTicks = 0
        } else stalledTicks++
        return stalledTicks > MAX_STALLED_TICKS
    }

    // 近身起飞只沿一个方向拉开一次蓄力距离，折返后不再因距离变化而掉头。
    private fun updateRunUp(from: Vec3, goal: Vec3, distance: Double, startBelow: Double, turnAt: Double) {
        if (outbound == null && distance < startBelow) {
            val away = from.subtract(goal).horizontal().normalize()
            outbound = if (away.lengthSqr() < 0.01) Vec3.Z_AXIS else away
        }
        if (outbound == null || distance >= turnAt) {
            if (outbound != null) {
                bestDistance = distance
                stalledTicks = 0
            }
            outbound = null
            committed = true
        }
    }

    private fun strikeAim(
        prediction: SpearIntercept.Prediction,
        eye: Vec3,
        pilot: SpearPilot,
        cruise: Rotation,
        near: Double,
        instantControl: Boolean = false,
    ): Rotation {
        if (instantControl) {
            // 烟花控制下位移与视线共线；但服务端 ProjectileUtil.getHitEntitiesAlong 使用 getHeadLookAngle()
            // （上一刻 yHeadRot + 本刻 xRot），因此 pitch 瞄准下一刻交会点，yaw 仍需提前一刻预瞄未来位置。
            val aim = RotationUtils.calculate(eye, prediction.aim)
            val futureEye = eye.add(pilot.next(aim))
            val future = prediction.aim.add(prediction.motion)
            if (future.subtract(futureEye).horizontalDistance() >= near * 0.5) {
                aim.yaw = RotationUtils.calculate(futureEye, future).yaw
            }
            return aim
        }
        val aim = RotationUtils.calculate(eye.add(pilot.next(cruise)), prediction.aim)
        // ProjectileUtil 使用上一刻的头部 yaw 和本刻的 pitch。垂直俯冲时不反向助推。
        val futureEye = eye.add(pilot.next(aim).scale(2.0))
        val future = prediction.aim.add(prediction.motion)
        if (future.subtract(futureEye).horizontalDistance() >= near) {
            aim.yaw = RotationUtils.calculate(futureEye, future).yaw
        }
        return aim
    }

    private companion object {
        const val MAX_STALLED_TICKS = 32
        const val MAX_CONTACT_TICKS = 2
        const val MAX_CONTROL_CONTACT_TICKS = 4
    }
}
