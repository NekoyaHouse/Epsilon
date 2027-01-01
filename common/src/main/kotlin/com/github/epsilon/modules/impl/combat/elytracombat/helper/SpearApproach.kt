package com.github.epsilon.modules.impl.combat.elytracombat.helper

import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.Vec3

internal class SpearApproach(target: LivingEntity) {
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
    fun plan(spear: SpearCharge.Spear, boosted: Boolean, chargeLead: Int): Plan {
        if (!boosted) inheritedBoost = false
        val player = nn.player
        val space = SpearAirspace(player)
        val from = player.position()
        val eye = from.add(0.0, space.eyeHeight, 0.0)
        val range = player.getAttackRangeWith(spear.stack)
        val near = range.effectiveMinRange(player).toDouble()
        val far = range.effectiveMaxRange(player).toDouble()
        val latency = nn.connection.getPlayerInfo(player.uuid)?.latency ?: 0
        // 巡航速度只用于估算交会时间，实际位移由原版滑翔和烟花决定。
        val speed = maxOf(1.6, player.deltaMovement.length())
        val prediction = intercept.predict(eye, speed, far, latency, player.tickCount)
        val distance = eye.distanceTo(prediction.aim)
        if (stalled(distance)) return Blocked

        val center = prediction.meet.subtract(0.0, space.eyeHeight, 0.0)
        val goal = if (space.sweep(center, center)) center else center.add(0.0, 0.5, 0.0)
        val waypoint = navigator.waypoint(space, from, goal) ?: return Blocked
        if (waypoint == from && player.onGround()) return Waiting

        val delay = spear.weapon.delayTicks()
        val used = if (player.isUsingItem) player.ticksUsingItem else 0
        val wait = (delay + 1 - used).coerceAtLeast(0)
        if (!committed && waypoint == goal) {
            updateRunUp(from, goal, distance, near + speed * (wait - 1), far + speed * (wait + 1))
        }
        val pilot = space.pilot(boosted || !player.isFallFlying)
        val away = outbound
        val cruise = when {
            away != null -> pilot.escape(away)
            waypoint == from -> pilot.escape(player.deltaMovement)
            waypoint == goal -> pilot.follow(goal)
            else -> pilot.follow(waypoint, navigator.following ?: goal)
        }
        if (!player.isFallFlying) return Fly(cruise)

        val charge = away != null || distance <= far + speed * (delay + chargeLead)
        if (away != null || distance > far + speed * 4 || wait > 2) {
            // 上一轮的烟花随时可能耗尽。等能滑行接敌或补过烟花再切矛，避免刚蓄力就被续火打断。
            val canCoast = away == null && player.deltaMovement.lengthSqr() > 1.0 &&
                    distance < far + speed * (delay + 2)
            val refuel = !boosted && (used == 0 || !canCoast)
            return Fly(cruise, canBoost = refuel, charge = charge && (!inheritedBoost || canCoast))
        }

        // 只在最后几刻改瞄刺击点，先验算这一刻的位移和下一刻的拉起空间。
        if (contactTicks >= MAX_CONTACT_TICKS) return BreakOff
        val aim = strikeAim(prediction, eye, pilot, cruise, near)
        val step = pilot.next(aim)
        val nextEye = eye.add(step)
        val gap = prediction.aim.distanceTo(nextEye)
        val direct = waypoint == goal
        val visible = space.visible(nextEye, prediction.aim)
        val aligned = (direct || visible) && pilot.canPullOut(aim, step)
        if (direct && (gap < near || !aligned)) return BreakOff
        if (aligned && visible && wait == 0) {
            val look = prediction.aim.subtract(nextEye).normalize()
            val closing = step.dot(look)
            val relative = maxOf(0.0, closing - prediction.motion.dot(look))
            // 烟花提前耗尽且已经飞过目标时，立即脱离，避免在射程外逆着惯性继续蓄力。
            if (!boosted && direct && gap > far && relative == 0.0) return BreakOff
            if (gap <= far + maxOf(0.0, closing)) {
                if (!spear.damage.test(used - delay, closing * 20, relative * 20, 1.0)) return BreakOff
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
            outbound = null
            committed = true
        }
    }

    private fun strikeAim(
        prediction: SpearIntercept.Prediction, eye: Vec3, pilot: SpearPilot, cruise: Rotation, near: Double,
    ): Rotation {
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
    }
}
