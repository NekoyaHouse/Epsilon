// Adapted from open-zio's AutoMaceStrikePlanner (MIT). See NOTICE.md.
package com.github.epsilon.modules.impl.combat.automace

import com.github.epsilon.kernel.gameplay.rotation.Rotation
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.minecraft.core.BlockPos
import net.minecraft.util.Mth
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** 只跨 tick 保存航点和搜索进度。方块碰撞形状、玩家和目标数据仅在本轮计算中有效。 */
internal class AutoMaceStrikePlanner {
    data class Control(val speed: Double, val verticalSpeed: Double, val glide: Double)

    data class Flight(
        val position: Vec3,
        val velocity: Vec3,
        val fallDistance: Double,
        val lastRotation: Rotation,
        val body: AABB,
        val eyeHeight: Double,
        val gravity: Double,
        val target: Vec3,
        val targetBox: AABB,
        val targetVelocity: Vec3,
        val range: Double,
        val strikeEyeHeight: Double = eyeHeight,
        val swapLeadTicks: Int = 2,
        val control: Control? = null,
        val rocket: Boolean = false,
        val boostCutoff: Double = Double.POSITIVE_INFINITY,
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
        val current = prior?.let { simulation.simulate(it.waypoint) }
        if (current?.acceptable == true) {
            previous = current
            return current.plan
        }

        val direct = if (prior != null && prior.waypoint == null) current else simulation.simulate(null)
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
            if (!simulation.clearWaypoint(offset)) continue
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

    private class Simulation(val flight: Flight, val boxesAt: (BlockPos) -> List<AABB>) {
        private val cache = Long2ObjectOpenHashMap<List<AABB>>()
        private val bearing = Mth.atan2(flight.position.z - flight.target.z, flight.position.x - flight.target.x)
        private val motion = flight.targetVelocity.let {
            Vec3(it.x, 0.0, it.z).scale(1.0 / maxOf(1.0, it.horizontalDistance()))
        }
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
            val delta = to.subtract(from)
            val count = maxOf(1, Mth.ceil(delta.length() / 0.25))
            for (i in 0 until count) {
                val point = from.add(delta.scale(i.toDouble() / count))
                val x = Mth.floor(point.x)
                val y = Mth.floor(point.y)
                val z = Mth.floor(point.z)
                for (yy in y - 1..y) {
                    if (boxes(x, yy, z).any { it.intersects(point, point) }) return false
                }
            }
            return true
        }

        fun clearWaypoint(offset: Vec3): Boolean {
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
            val box = flight.targetBox.move(motion.scale(tick.toDouble()))
            return box.distanceToSqr(eye) <= flight.range * flight.range && lineClear(eye, box.nearest(eye))
        }

        // 换下鞘翅后按站立视点和自由落体验算 6 tick，换装当刻不能挥锤。
        private fun canFinish(hitTicks: Int): Boolean {
            val release = maxOf(0, hitTicks - flight.swapLeadTicks)
            val index = release % flight.swapLeadTicks
            var position = positions[index]
            var velocity = velocities[index]
            repeat(6) {
                if (!movementClear(position, velocity)) return false
                position = position.add(velocity)
                if (it > 0 && inRange(position, release + it + 1, flight.strikeEyeHeight)) return true
                velocity = velocity.add(0.0, -flight.gravity, 0.0).multiply(0.91f.toDouble(), 0.98f.toDouble(), 0.91f.toDouble())
            }
            return false
        }

        fun simulate(offset: Vec3?): Trial? {
            var position = flight.position
            var velocity = flight.velocity
            var fallDistance = flight.fallDistance
            var previousRotation = flight.lastRotation
            var waypoint = offset
            var limited = false
            var descending = flight.control?.let { velocity.y < -it.glide - 0.01 } ?: false
            var firstWaypoint: Vec3? = null
            lateinit var first: Plan
            val alreadyInRange = inRange(position, 0)
            for (tick in 0 until 80) {
                val target = flight.target.add(motion.scale(tick.toDouble()))
                if (waypoint != null && (alreadyInRange || position.y < flight.target.y + waypoint.y ||
                        position.distanceToSqr(target.add(waypoint)) <= 9.0)
                ) waypoint = null
                val delta = target.add(waypoint ?: AIM_OFFSET).subtract(position)
                val boosted = flight.rocket && position.distanceToSqr(target) > flight.boostCutoff * flight.boostCutoff
                val control = flight.control
                val rotation: Rotation
                var controlled: Vec3? = null
                if (control != null) {
                    rotation = aim(delta)
                    val horizontal = delta.horizontalDistance()
                    val speed = minOf(control.speed, target.subtract(position).horizontalDistance(), 1.0)
                    descending = delta.y < 0 && control.verticalSpeed > 0 &&
                        (descending || horizontal <= -delta.y / control.verticalSpeed * speed)
                    val scale = if (horizontal < 1.0e-4) 0.0 else speed / horizontal
                    val dy = if (descending) -control.verticalSpeed else -control.glide
                    controlled = Vec3(delta.x * scale, dy, delta.z * scale)
                } else {
                    rotation = correctedAim(delta, velocity, boosted)
                }
                if (tick == 0) {
                    firstWaypoint = waypoint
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
                val look = rotation.look()
                velocity = controlled ?: glide(velocity, rotation, look)
                if (boosted) velocity = velocity.add(boost(rotation, previousRotation, velocity))
                previousRotation = rotation
                if (!movementClear(position, velocity)) return null
                position = position.add(velocity)
                if (velocity.y < 0) fallDistance -= velocity.y
                if (flight.rocket && !boosted) {
                    velocity = velocity.add(look.scale(0.1)).add(look.scale(1.5).subtract(velocity).scale(0.5))
                }
                if (inRange(position, tick + 1)) {
                    val clear = canFinish(tick + 1)
                    val score = fallDistance - 0.15 * (tick + 1) - if (clear) 0.0 else 10.0
                    return Trial(firstWaypoint, first.copy(hitTicks = tick + 1), score, !limited && clear)
                }
            }
            return Trial(firstWaypoint, first, fallDistance - 100.0, false)
        }

        private fun aim(delta: Vec3, downOnly: Boolean = true): Rotation {
            val yaw = Math.toDegrees(Mth.atan2(delta.z, delta.x)).toFloat() - 90f
            val pitch = Math.toDegrees(Mth.atan2(-delta.y, delta.horizontalDistance())).toFloat()
            return Rotation(Mth.wrapDegrees(yaw), if (downOnly) maxOf(0f, pitch) else pitch)
        }

        private fun correctedAim(delta: Vec3, velocity: Vec3, boosted: Boolean): Rotation {
            val desired = if (delta.length() < 1.0e-4) Vec3(0.0, -1.0, 0.0) else delta.normalize()
            if (!flight.rocket) return aim(desired)
            var adjusted = desired
            val gain = if (boosted) 0.8 else 0.85
            repeat(2) {
                val rotation = aim(adjusted, false)
                val projected = glide(velocity, rotation, rotation.look()).scale(if (boosted) 1.0 else 0.5)
                val side = projected.subtract(desired.scale(projected.dot(desired)))
                val ratio = side.length() / gain
                adjusted = if (ratio >= 1) side.scale(-1.0)
                else desired.scale(sqrt(1 - ratio * ratio)).subtract(side.scale(1 / gain))
            }
            return aim(adjusted)
        }

        // 与 26.4.1 LivingEntity.updateFallFlyingMovement 的顺序及浮点阻力系数保持一致。
        private fun glide(current: Vec3, rotation: Rotation, look: Vec3): Vec3 {
            val angle = rotation.pitch * (Math.PI / 180.0).toFloat()
            val lift = cos(angle.toDouble()).let { it * it }
            val horizontal = look.horizontalDistance()
            val speed = current.horizontalDistance()
            var next = current.add(0.0, flight.gravity * (-1 + lift * 0.75), 0.0)
            if (horizontal > 0) {
                if (next.y < 0) {
                    val amount = -next.y * 0.1 * lift
                    next = next.add(look.x * amount / horizontal, amount, look.z * amount / horizontal)
                }
                if (angle < 0) {
                    val amount = -speed * Mth.sin(angle.toDouble()) * 0.04
                    next = next.add(-look.x * amount / horizontal, amount * 3.2, -look.z * amount / horizontal)
                }
                next = next.add((look.x / horizontal * speed - next.x) * 0.1, 0.0, (look.z / horizontal * speed - next.z) * 0.1)
            }
            return next.multiply(0.99f.toDouble(), 0.98f.toDouble(), 0.99f.toDouble())
        }
    }

    companion object {
        private const val STEP_BUDGET = 3000
        private const val CANDIDATES = 2 + 16 * 4 * 3
        private val RADII = doubleArrayOf(2.5, 4.5, 7.0, 10.0)
        private val HEIGHTS = doubleArrayOf(0.5, 2.0, 4.0)
        private val AIM_OFFSET = Vec3(0.0, 0.25, 0.0)

        private fun AABB.nearest(p: Vec3) =
            Vec3(p.x.coerceIn(minX, maxX), p.y.coerceIn(minY, maxY), p.z.coerceIn(minZ, maxZ))

        private fun Rotation.look() = Vec3.directionFromRotation(pitch, yaw)

        // open-zio 的火箭预测使用相邻两次转向决定各轴的加速上限。
        private fun boost(rotation: Rotation, previous: Rotation, movement: Vec3): Vec3 {
            val look = rotation.look()
            val last = previous.look()
            val fraction = ((rotation.yaw % 45f + 45f) % 45f) / 45f
            var scale = when {
                rotation.pitch < -35f -> 1.63
                rotation.pitch < -15f -> 1.62
                rotation.pitch < -10f -> 1.61
                else -> 1.54
            }
            if (fraction > 0.1f && fraction < 0.9f) scale -= 0.05
            fun lower(a: Double, b: Double, v: Double) =
                minOf(0.0, maxOf(-1.0, minOf(0.0, a) + minOf(0.0, b)) * scale - v)
            fun upper(a: Double, b: Double, v: Double) =
                maxOf(0.0, minOf(1.0, maxOf(0.0, a) + maxOf(0.0, b)) * scale - v)
            val bounds = AABB(
                lower(look.x, last.x, movement.x), lower(look.y, last.y, movement.y), lower(look.z, last.z, movement.z),
                upper(look.x, last.x, movement.x), upper(look.y, last.y, movement.y), upper(look.z, last.z, movement.z),
            )
            return bounds.contract(0.0, 0.0231, 0.0).nearest(look.scale(0.8))
        }
    }
}
