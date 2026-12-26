package com.github.epsilon.modules.impl.combat.pearlcombat.helper

import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.EnderpearlItem
import net.minecraft.world.item.WindChargeItem
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

internal object InterceptSolver {
    private const val HALF_SIZE = 0.3125 / 2
    private const val CENTER_Y = HALF_SIZE - 0.15f
    private const val SPEED = WindChargeItem.PROJECTILE_SHOOT_POWER.toDouble()

    // Projectile.getMovementToShoot 每轴标准差约 0.01055 格/刻，短程留两倍标准差
    private const val SPREAD_PER_TICK = 0.021

    data class Shot(val rotation: Rotation, val position: Vec3, val ticks: Int, val clearance: Double) {
        // 用实际转头造成的落点偏移检查命中余量，允许灵敏度量化，避免沿其他模块的方向发射。
        fun canHit(actual: Rotation): Boolean {
            val expected = Vec3.directionFromRotation(rotation.pitch, rotation.yaw)
            val direction = Vec3.directionFromRotation(actual.pitch, actual.yaw)
            return expected.distanceTo(direction) * SPEED * ticks <= clearance * 0.5
        }
    }

    data class Estimate(val position: Vec3?, val lead: Int, val remainingTicks: Double)

    fun inherited(displacement: Vec3, grounded: Boolean): Vec3 = when {
        displacement.lengthSqr() <= 4.0e-8 -> Vec3.ZERO
        grounded -> Vec3(displacement.x, 0.0, displacement.z)
        else -> displacement
    }

    /** 服务端可能在客户端落地前一刻就清零投射物继承的竖直速度。此时等下一刻重新取样。 */
    fun launchMotion(player: Player): Vec3? {
        val motion = inherited(player.position().subtract(player.oldPosition()), player.onGround())
        val next = player.deltaMovement
        if (motion.y < 0.0 && next.y < 0.0 &&
            Entity.collideBoundingBox(player, next, player.boundingBox, player.level(), emptyList()).y > next.y
        ) return null
        return motion
    }

    fun margin(age: Int): Double = ((age - 2) / 20f).coerceIn(0f, 0.3f).toDouble()

    /** lead 包含出手前珍珠已走的步数，以及新风弹首次移动前珍珠先走的一步。 */
    fun flightTicks(step: Int, latencyTicks: Int): Int = step + 1 - latencyTicks

    /** 以落地后的眼高为原点，预检下落中投出的珍珠能否在触地前被地面风弹追上。 */
    fun canCatchAfterLanding(look: Vec3, motion: Vec3, drop: Double, eyeHeight: Double, delayTicks: Int): Boolean {
        val windMotion = inherited(motion, true)
        val eye = windMotion.scale(delayTicks.toDouble())
        var position = Vec3(0.0, drop - 0.1f, 0.0)
        var velocity = look.scale(EnderpearlItem.PROJECTILE_SHOOT_POWER.toDouble()).add(motion)
        for (age in 0..delayTicks + 60) {
            velocity = velocity.subtract(0.0, 0.03, 0.0).scale(0.99f.toDouble())
            val next = position.add(velocity)
            if (next.y <= -eyeHeight) return false
            val ticks = age - delayTicks
            if (ticks > 0) {
                val shot = solve(eye, windMotion, ticks, position, next, age, chase = true)
                if (shot != null && shot.position.y > -eyeHeight + SPREAD_PER_TICK * ticks) return true
            }
            position = next
        }
        return false
    }

    /**
     * 首次同步可能已经包含一段飞行，而客户端 tickCount 仍为 0。
     * 从同一次同步的位置和速度反推，回到出生点即可确定已模拟的步数。
     */
    fun airTicks(origin: Vec3, position: Vec3, current: Vec3, gravity: Double, limit: Int): Int? {
        var pos = position
        var velocity = current
        for (age in 0..limit) {
            if (pos.distanceToSqr(origin) < 0.0025) return age
            pos = pos.subtract(velocity)
            velocity = velocity.scale(1.0 / 0.99f).add(0.0, gravity, 0.0)
        }
        return null
    }

    data class ChaseTiming(val age: Int, val lead: Int)

    /** 自投的两次交互走同一条连接，通常只差出手间隔，无需再加一次往返延迟。 */
    fun chaseTiming(origin: Vec3, position: Vec3, current: Vec3, gravity: Double, elapsed: Int): ChaseTiming? =
        airTicks(origin, position, current, gravity, elapsed + 2)?.let { ChaseTiming(it, elapsed + 1 - it) }

    /**
     * 同一帧可能先收完包再补算多个客户端刻。用同步速度匹配已经算过的空气阻力步数，
     * 从同步位置重放到当前刻，避免把客户端碰撞造成的位置误差带进后续预判。
     * 在按键阶段出手时，客户端可能刚收到同步，还没从该速度开始计算第一步。
     * 入水、受外力或速度不匹配时沿用普通延迟补偿。
     */
    fun estimate(
        base: Vec3, synced: Vec3, current: Vec3, gravity: Double, elapsedTicks: Double, pingTicks: Double
    ): Estimate? {
        if (elapsedTicks !in 0.0..11.0) return null
        var position = base
        var velocity = synced
        // 零步时沿用实体实际位置。珍珠在新风弹之前更新，因此还需多预测一段。
        val arrival = elapsedTicks + pingTicks
        val serverSteps = arrival.toInt()
        val remaining = serverSteps + 1 - arrival
        if (synced.distanceToSqr(current) < 1.0e-8) return Estimate(null, serverSteps + 1, remaining)
        for (step in 0..10) {
            velocity = velocity.subtract(0.0, gravity, 0.0).scale(0.99f.toDouble())
            position = position.add(velocity)
            if (velocity.distanceToSqr(current) < 1.0e-8) {
                return Estimate(position, serverSteps - step, remaining)
            }
        }
        return null
    }

    /**
     * 横穿时，风弹中心可能无法落在珍珠轨迹上，但碰撞箱的侧面仍然能接到。
     * 先尝试中心交点，再沿该刻的线段寻找有足够散布余量的入射位置。
     */
    fun intercept(eye: Vec3, inherited: Vec3, ticks: Int, from: Vec3, to: Vec3, age: Int): Shot? {
        if (ticks <= 0) return null
        val segment = to.subtract(from)
        if (segment.lengthSqr() < 1.0e-10) return null
        val direct = solve(eye, inherited, ticks, from, to, age)
        val center = eye.add(inherited.scale(ticks.toDouble())).add(0.0, CENTER_Y, 0.0)
        val offset = from.subtract(center)
        val radius = SPEED * ticks
        val half = HALF_SIZE + margin(age + 1)
        // 碰撞箱每轴单独判定，侧面交点按每轴约 1.5 倍标准差留出余量。
        val spread = minOf(SPREAD_PER_TICK * 0.75 * ticks, 0.235)
        if (direct != null && direct.clearance >= half - spread) return direct
        val safe = half - spread
        val reach = safe * sqrt(3.0)
        if (safe <= 0.0 || abs(offset.length() - radius) > segment.length() + reach) return direct

        var best = direct
        for (i in 1..12) {
            val target = offset.add(segment.scale(i / 12.0))
            val distance = target.length()
            if (distance < 1.0e-6 || abs(distance - radius) > reach) continue
            // 在目标点周围的安全范围内找离发射点最远或最近的角点，再沿这段线求球面交点。
            fun edge(x: Double): Double {
                val magnitude = if (distance > radius) max(0.0, abs(x) - safe) else abs(x) + safe
                return if (x < 0.0) -magnitude else magnitude
            }
            // 低空横穿时优先沿水平方向补足射程，避免把风弹压到珍珠下方而提前撞地。
            val horizontal = Vec3(edge(target.x), target.y, edge(target.z))
            val corner = if (target.y < 0.0 && distance < radius && horizontal.lengthSqr() >= radius * radius) {
                horizontal
            } else {
                Vec3(horizontal.x, edge(target.y), horizontal.z)
            }
            if ((distance - radius) * (corner.lengthSqr() - radius * radius) > 0.0) continue
            val delta = corner.subtract(target)
            val a = delta.lengthSqr()
            val b = target.dot(delta)
            val c = target.lengthSqr() - radius * radius
            val root = sqrt(max(0.0, b * b - a * c))
            val aim = target.add(delta.scale((if (b < 0.0) -root - b else root - b) / a))
            val entry = offset.subtract(aim)
            val error = target.subtract(aim)
            val clearance = minOf(
                maxOf(abs(entry.x), abs(entry.y), abs(entry.z)) - half,
                half - maxOf(abs(error.x), abs(error.y), abs(error.z))
            )
            if (clearance < spread || clearance <= (best?.clearance ?: 0.0)) continue
            val point = center.add(aim)
            if (AABB.ofSize(point, half * 2, half * 2, half * 2).clip(from, to).isEmpty) continue
            best = Shot(RotationUtils.calculate(Vec3.ZERO, aim), point.subtract(0.0, CENTER_Y, 0.0), ticks, clearance)
        }
        return best
    }

    /**
     * 已存在的珍珠先于新风弹 tick。风弹走完 k 步后，珍珠的第 k+1 条线段必须
     * 从外部进入风弹的碰撞箱。age 是该线段开始前的珍珠年龄。
     */
    fun solve(eye: Vec3, inherited: Vec3, ticks: Int, from: Vec3, to: Vec3, age: Int, chase: Boolean = false): Shot? {
        val segment = to.subtract(from)
        val lengthSq = segment.lengthSqr()
        if (ticks <= 0 || lengthSq < 1.0e-10) return null

        // 扣除继承位移后，所有可能的风弹中心落在半径 1.5*k 的球面上。
        val center = eye.add(inherited.scale(ticks.toDouble())).add(0.0, CENTER_Y, 0.0)
        val radius = SPEED * ticks
        val half = HALF_SIZE + margin(age + 1)
        val offset = from.subtract(center)
        val reach = if (chase) half * sqrt(3.0) else half
        if (abs(offset.length() - radius) > sqrt(lengthSq) + reach) return null
        val closest = -offset.dot(segment) / lengthSq
        val radialSq = offset.add(segment.scale(closest)).lengthSqr()
        val delta = sqrt(max(0.0, (radius * radius - radialSq) / lengthSq))

        // 球面擦过线段端点或切线时，碰撞箱仍可能覆盖珍珠。用原版 clip 复核，
        // 并为风弹随机散布预留空间，避免恰好在箱内起步而漏判。
        fun candidate(t: Double): Shot? {
            val aim = offset.add(segment.scale(t.coerceIn(0.0, 1.0)))
            val length = aim.length()
            if (length < 1.0e-6 || abs(length - radius) > reach) return null
            val direction = aim.scale(1.0 / length)
            val point = center.add(direction.scale(radius))
            val box = AABB.ofSize(point, half * 2, half * 2, half * 2)
            if (box.clip(from, to).isEmpty) return null

            val entry = from.subtract(point)
            val outside = maxOf(abs(entry.x), abs(entry.y), abs(entry.z)) - half
            val projection = point.subtract(from).dot(segment) / lengthSq
            val error = point.subtract(from.lerp(to, projection.coerceIn(0.0, 1.0)))
            val miss = if (chase) maxOf(abs(error.x), abs(error.y), abs(error.z)) else error.length()
            val clearance = minOf(outside, half - miss)
            // 同向追逐通常只有一次机会。保留至少约一倍标准差，再跨多刻选择余量最大的解。
            val spread = if (chase) SPREAD_PER_TICK * 0.5 else SPREAD_PER_TICK
            if (clearance < minOf(spread * ticks, 0.235)) return null
            return Shot(
                RotationUtils.calculate(Vec3.ZERO, direction),
                point.subtract(0.0, CENTER_Y, 0.0),
                ticks,
                clearance
            )
        }

        val first = candidate(closest - delta)
        val second = if (delta == 0.0) null else candidate(closest + delta)
        var best = if (second != null && (first == null || second.clearance > first.clearance)) second else first
        if (chase) {
            // 斜向下落时球面交点可能离线段起点过近，沿线段偏移瞄点以留出入射空间。
            for (i in 1..4) {
                val shot = candidate(i * 0.25) ?: continue
                if (best == null || shot.clearance > best.clearance) best = shot
            }
        }
        return best
    }
}
