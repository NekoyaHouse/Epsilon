package com.github.epsilon.modules.impl.combat.elytracombat.helper

import com.github.epsilon.kernel.gameplay.entity.movement.FlightPhysics
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.minecraft.core.BlockPos
import net.minecraft.util.Mth
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal class MaceStrikePlanner {
    data class Control(val speed: Double, val verticalSpeed: Double, val glide: Double)

    data class Flight(
        val position: Vec3,
        val velocity: Vec3,
        val fallDistance: Double,
        val lastRotation: Rotation,
        val rotationSpeed: Double,
        val body: AABB,
        val eyeHeight: Double,
        val gravity: Double,
        val target: Vec3,
        val targetBox: AABB,
        val targetVelocity: Vec3,
        val range: Double,
        val needsAxe: Boolean = false,
        val strikeEyeHeight: Double = eyeHeight,
        val swapLeadTicks: Int = 2,
        val control: Control? = null,
        val rocket: Boolean = false,
    )

    data class Plan(val rotation: Rotation, val hitTicks: Int, val controlVelocity: Vec3?)

    private data class Trial(
        val waypoint: Vec3?,
        val plan: Plan,
        val score: Double,
        val acceptable: Boolean,
    )

    private var previous: Trial? = null
    private var refreshTicks = 0
    private var searchCursor = 0

    fun reset() {
        previous = null
        refreshTicks = 0
        searchCursor = 0
    }

    fun update(flight: Flight, boxesAt: (BlockPos) -> List<AABB>): Plan? {
        val simulation = Simulation(flight, boxesAt)
        val prior = previous
        // 旧路线的中转点可能已经飞过。此时它就是直飞路线，只推演一次。
        val waypoint = prior?.waypoint?.takeIf { simulation.needsWaypoint(it) }
        val current = prior?.let { simulation.simulate(waypoint) }
        if (current?.acceptable == true) {
            previous = current
            return current.plan
        }

        val direct = if (prior != null && waypoint == null) current else simulation.simulate(null)
        if (direct?.acceptable == true) {
            reset()
            previous = direct
            return direct.plan
        }

        // 新目标先直飞 5 tick。有可用但次优的路线时，每 10 tick 才重新搜索。
        val delay = when {
            current != null -> 10
            prior == null && searchCursor == 0 -> 5
            else -> 0
        }
        if (++refreshTicks < delay) {
            previous = current
            return current?.plan
        }
        refreshTicks = 0
        var best = current
        var score = current?.let { it.score + 1.0 } ?: Double.NEGATIVE_INFINITY
        if (direct != null && direct.score > score) {
            best = direct
            score = direct.score
        }
        val start = searchCursor
        searchCursor = 0
        for (i in 0 until CANDIDATES) {
            val index = (start + i) % CANDIDATES
            if (simulation.steps >= STEP_BUDGET) {
                searchCursor = index
                break
            }
            val offset = simulation.offset(index)
            if (offset == waypoint || !simulation.clearWaypoint(offset)) continue
            val trial = simulation.simulate(offset) ?: continue
            if (trial.score > score) {
                best = trial
                score = trial.score
                if (trial.acceptable) break
            }
        }
        previous = best
        return best?.plan
    }

    private class Simulation(private val flight: Flight, private val boxesAt: (BlockPos) -> List<AABB>) {
        private val cache = Long2ObjectOpenHashMap<List<AABB>>()
        private val bearing = Mth.atan2(flight.position.z - flight.target.z, flight.position.x - flight.target.x)
        private val motion = flight.targetVelocity.takeIf { it.horizontalDistanceSqr() > 0.0 }?.let {
            it.horizontal().scale(1.0 / maxOf(1.0, it.horizontalDistance()))
        }
        private val alreadyInRange = inRange(flight.position, 0)

        // 破盾要多留一刻下落空间，接近目标时瞄准碰撞箱上沿。
        private val aimOffset = if (flight.needsAxe) Vec3(0.0, flight.targetBox.ysize, 0.0) else AIM_OFFSET

        // 同一轮搜索共用一个短环形缓冲，记录预测换装时的起点和惯性。
        private val positions = Array(flight.swapLeadTicks) { flight.position }
        private val velocities = Array(flight.swapLeadTicks) { flight.velocity }
        var steps = 0
            private set

        // 中心两个高度，外圈以飞来方向为起点，左右交替枚举 16 个方位。
        fun offset(index: Int): Vec3 {
            if (index < 2) return Vec3(0.0, if (index == 0) 5.0 else 9.0, 0.0)
            val i = index - 2
            val sector = i / (RADII.size * HEIGHTS.size)
            val turn = (sector + 1) / 2 * if (sector % 2 == 1) 1 else -1
            val angle = bearing + turn * Math.PI / 8.0
            val radius = RADII[i / HEIGHTS.size % RADII.size]
            return Vec3(cos(angle) * radius, HEIGHTS[i % HEIGHTS.size], sin(angle) * radius)
        }

        private fun boxes(x: Int, y: Int, z: Int): List<AABB> {
            val key = BlockPos.asLong(x, y, z)
            return cache.get(key) ?: boxesAt(BlockPos(x, y, z)).also { cache.put(key, it) }
        }

        private fun bodyClear(position: Vec3): Boolean {
            val bounds = flight.body.move(position)
            for (x in Mth.floor(bounds.minX) until Mth.ceil(bounds.maxX)) {
                for (z in Mth.floor(bounds.minZ) until Mth.ceil(bounds.maxZ)) {
                    for (y in Mth.floor(bounds.minY) - 1 until Mth.ceil(bounds.maxY)) {
                        if (boxes(x, y, z).any { it.intersects(bounds) }) return false
                    }
                }
            }
            return true
        }

        private fun lineClear(from: Vec3, to: Vec3): Boolean {
            val count = maxOf(1, Mth.ceil(from.distanceTo(to) / 0.25))
            for (i in 0 until count) {
                val point = if (i == 0) from else from.lerp(to, i.toDouble() / count)
                val x = Mth.floor(point.x)
                val y = Mth.floor(point.y)
                val z = Mth.floor(point.z)
                for (yy in y - 1..y) {
                    if (boxes(x, yy, z).any { it.intersects(point, point) }) return false
                }
            }
            return true
        }

        // 一开始就会被舍弃的中转点与直飞完全相同，不占用搜索预算。
        fun needsWaypoint(offset: Vec3, position: Vec3 = flight.position, target: Vec3 = flight.target): Boolean =
            !alreadyInRange && position.y >= target.y + offset.y && position.distanceToSqr(target.add(offset)) > 9.0

        fun clearWaypoint(offset: Vec3): Boolean {
            if (!needsWaypoint(offset)) return false
            val waypoint = flight.target.add(offset)
            return bodyClear(waypoint) && lineClear(waypoint.add(0.0, flight.eyeHeight, 0.0), flight.targetBox.center)
        }

        private fun movementClear(position: Vec3, velocity: Vec3): Boolean {
            val count = maxOf(1, Mth.ceil(velocity.length() / 0.5))
            for (i in 1..count) {
                if (!bodyClear(position.add(velocity.scale(i.toDouble() / count)))) return false
            }
            return true
        }

        private fun inRange(position: Vec3, tick: Int, eyeHeight: Double = flight.eyeHeight): Boolean {
            val eye = position.add(0.0, eyeHeight, 0.0)
            val box = if (motion == null || tick == 0) flight.targetBox
            else flight.targetBox.move(motion.x * tick, 0.0, motion.z * tick)
            return box.distanceToSqr(eye) <= flight.range * flight.range && lineClear(eye, box.nearest(eye))
        }

        // 以换装后的站立视点验算。破盾需要连续两刻可命中，并给连击中断后的滑翔留一刻。
        private fun canFinish(hitTicks: Int): Boolean {
            val release = maxOf(0, hitTicks - flight.swapLeadTicks)
            val index = release % flight.swapLeadTicks
            var position = positions[index]
            var velocity = velocities[index]
            var previousInRange = false
            repeat(FINISH_TICKS) {
                if (!movementClear(position, velocity)) return false
                position = position.add(velocity)
                val reachable =
                    (it > 0 || flight.needsAxe) && inRange(position, release + it + 1, flight.strikeEyeHeight)
                if (reachable && !flight.needsAxe) return true
                if (reachable && previousInRange) return movementClear(position, velocity)
                previousInRange = reachable
                velocity = velocity.add(0.0, -flight.gravity, 0.0)
                    .multiply(0.91f.toDouble(), 0.98f.toDouble(), 0.91f.toDouble())
            }
            return false
        }

        fun simulate(offset: Vec3?): Trial? {
            var position = flight.position
            var velocity = flight.velocity
            var fallDistance = flight.fallDistance
            var facing = flight.lastRotation
            var waypoint = offset
            var limited = false
            var descending = flight.control?.let { velocity.y < -it.glide - 0.01 } ?: false
            lateinit var first: Plan
            for (tick in 0 until 80) {
                val target = if (motion == null || tick == 0) flight.target
                else flight.target.add(motion.x * tick, 0.0, motion.z * tick)
                if (tick > 0 && waypoint != null && !needsWaypoint(waypoint, position, target)) waypoint = null
                val delta = target.add(waypoint ?: aimOffset).subtract(position)
                val control = flight.control
                val rotation: Rotation
                var controlled: Vec3? = null
                if (control != null) {
                    rotation = aim(delta, facing.yaw)
                    val horizontal = delta.horizontalDistance()
                    val speed = minOf(control.speed, target.subtract(position).horizontalDistance(), 1.0)
                    descending = delta.y < 0 && control.verticalSpeed > 0 &&
                            (descending || horizontal <= -delta.y / control.verticalSpeed * speed)
                    val scale = if (horizontal < 1.0e-4) 0.0 else speed / horizontal
                    val dy = if (descending) -control.verticalSpeed else -control.glide
                    controlled = Vec3(delta.x * scale, dy, delta.z * scale)
                } else {
                    rotation = correctedAim(delta, velocity, facing)
                }
                if (tick == 0) {
                    first = Plan(rotation, if (alreadyInRange) 0 else Int.MAX_VALUE, controlled)
                    if (alreadyInRange) return Trial(null, first, fallDistance, true)
                }
                steps++
                if (velocity.y > -0.5 && fallDistance > 1.0) {
                    fallDistance = 1.0
                    limited = true
                }
                val index = tick % flight.swapLeadTicks
                positions[index] = position
                velocities[index] = velocity
                // 给转向管理器保留完整的目标角度，飞行和烟花只按这一刻能转到的方向推演。
                facing = turn(facing, rotation)
                val look = facing.look()
                velocity = controlled ?: FlightPhysics.glide(
                    velocity,
                    look,
                    flight.gravity,
                    FlightPhysics.lift(facing.pitch)
                )
                if (!movementClear(position, velocity)) return null
                position = position.add(velocity)
                if (velocity.y < 0) fallDistance -= velocity.y
                if (flight.rocket) velocity = FlightPhysics.boost(velocity, look)
                if (inRange(position, tick + 1)) {
                    val clear = canFinish(tick + 1)
                    val score = fallDistance - 0.15 * (tick + 1) - if (clear) 0.0 else 10.0
                    return Trial(offset, first.copy(hitTicks = tick + 1), score, !limited && clear)
                }
            }
            return Trial(offset, first, fallDistance - 100.0, false)
        }

        private fun turn(from: Rotation, to: Rotation): Rotation {
            val yaw = Mth.wrapDegrees(to.yaw - from.yaw)
            val pitch = to.pitch - from.pitch
            if (yaw * yaw + pitch * pitch <= flight.rotationSpeed * flight.rotationSpeed) return to
            val step = RotationUtils.move(from, to, flight.rotationSpeed)
            return Rotation(from.yaw + step.yaw, from.pitch + step.pitch)
        }

        private fun correctedAim(delta: Vec3, velocity: Vec3, previous: Rotation): Rotation {
            val desired = if (delta.lengthSqr() < 1.0e-8) Vec3(0.0, -1.0, 0.0) else delta.normalize()
            val fallbackYaw = previous.yaw
            val direct = aim(desired, fallbackYaw, downOnly = false)
            // 还在从爬升转向俯冲时，按瞬时转向抵消惯性会让烟花把玩家带离目标。
            val divePitch = maxOf(0f, direct.pitch)
            if (!flight.rocket || abs(divePitch - previous.pitch) > flight.rotationSpeed) {
                direct.pitch = divePitch
                return direct
            }
            var adjusted = desired
            repeat(2) {
                val rotation = if (it == 0) direct else aim(adjusted, fallbackYaw, downOnly = false)
                val lift = FlightPhysics.lift(rotation.pitch)
                val projected = FlightPhysics.glide(velocity, rotation.look(), flight.gravity, lift)
                    .scale(FlightPhysics.ROCKET_INERTIA)
                val side = projected.subtract(desired.scale(projected.dot(desired)))
                val ratio = side.length() / FlightPhysics.ROCKET_GAIN
                adjusted = if (ratio >= 1.0) side.scale(-1.0)
                else desired.scale(sqrt(1.0 - ratio * ratio)).subtract(side.scale(1.0 / FlightPhysics.ROCKET_GAIN))
            }
            return aim(adjusted, fallbackYaw)
        }
    }

    companion object {
        private const val FINISH_TICKS = 6

        // 换装后只推演这些刻，最后一刻留给破盾后的重锤。
        const val MAX_SWAP_LEAD_TICKS = FINISH_TICKS - 1
        private const val STEP_BUDGET = 3000
        private const val NEAR_VERTICAL_COS = 0.005
        private val RADII = doubleArrayOf(2.5, 4.5, 7.0, 10.0)
        private val HEIGHTS = doubleArrayOf(0.5, 2.0, 4.0)
        private val AIM_OFFSET = Vec3(0.0, 0.25, 0.0)
        private val CANDIDATES = 2 + 16 * RADII.size * HEIGHTS.size

        // 接近垂直俯冲时沿用上一次 yaw，避免水平误差造成大幅转向。
        fun aim(delta: Vec3, fallbackYaw: Float, downOnly: Boolean = true): Rotation {
            val horizontal = delta.horizontalDistance()
            val yaw = if (horizontal < 1.0e-4 || horizontal < delta.length() * NEAR_VERTICAL_COS) {
                Mth.wrapDegrees(fallbackYaw)
            } else {
                Mth.wrapDegrees(Math.toDegrees(Mth.atan2(delta.z, delta.x)).toFloat() - 90f)
            }
            val pitch = Math.toDegrees(Mth.atan2(-delta.y, horizontal)).toFloat()
            return Rotation(yaw, if (downOnly) maxOf(0f, pitch) else pitch)
        }

        private fun AABB.nearest(p: Vec3) =
            Vec3(p.x.coerceIn(minX, maxX), p.y.coerceIn(minY, maxY), p.z.coerceIn(minZ, maxZ))

        private fun Rotation.look() = Vec3.directionFromRotation(pitch, yaw)
    }
}
