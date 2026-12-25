package com.github.epsilon.kernel.gameplay.entity

import net.minecraft.world.phys.Vec3
import kotlin.math.sqrt

/** Pure trajectory math for matching a wind-charge launch to a pearl's swept path. */
object WindChargeInterceptSolver {
    const val CHARGE_SPEED = 1.5
    private const val CHARGE_HALF_WIDTH = 0.15625
    private const val PEARL_HALF_WIDTH = 0.125
    private const val CHARGE_MIN_Y = -0.15
    private const val CHARGE_MAX_Y = 0.1625

    data class PearlSample(val position: Vec3, val age: Int)

    data class Plan(val yaw: Float, val pitch: Float, val flightTicks: Int, val pearlTick: Int, val score: Double)

    /**
     * Finds a shot for the current tick. Inherited movement and spawn/tick ordering are included.
     * The caller must still validate block/entity collisions against the live level before firing.
     */
    fun solve(
        origin: Vec3,
        inheritedMovement: Vec3,
        pearlPath: List<PearlSample>,
        maxFlightTicks: Int = 18,
        maxRange: Double = 24.0,
    ): Plan? {
        if (pearlPath.size < 2) return null
        var best: Plan? = null

        for (pearlTick in 1 until pearlPath.size) {
            val a = pearlPath[pearlTick - 1].position
            val b = pearlPath[pearlTick].position
            val segment = b.subtract(a)
            val segmentLengthSq = segment.lengthSqr()
            if (segmentLengthSq < 1.0E-10) continue

            // Depending on server entity insertion order, the charge can have moved one fewer
            // or the same number of ticks when this pearl segment is processed.
            for (flightTicks in (pearlTick - 1)..minOf(maxFlightTicks, pearlTick)) {
                val pearlMargin = ((pearlPath[pearlTick - 1].age - 2) / 20.0).coerceIn(0.0, 0.3)
                if (flightTicks == 0) {
                    if (!segmentIntersectsChargeBox(a, b, origin, pearlMargin)) continue
                    val direction = b.subtract(origin)
                    val yaw = Math.toDegrees(kotlin.math.atan2(-direction.x, direction.z)).toFloat()
                    val pitch = -Math.toDegrees(kotlin.math.atan2(
                        direction.y, sqrt(direction.x * direction.x + direction.z * direction.z)
                    )).toFloat()
                    val score = 100.0 - pearlTick * 2.0
                    if (best == null || score > best.score) {
                        best = Plan(yaw, pitch, 0, pearlTick, score)
                    }
                    continue
                }
                val shellCenter = origin.add(inheritedMovement.scale(flightTicks.toDouble()))
                val shellRadius = CHARGE_SPEED * flightTicks
                val exactRoots = shellIntersections(a, b, shellCenter, shellRadius)
                val roots = if (exactRoots.isNotEmpty()) {
                    exactRoots
                } else {
                    listOf(shellRadius - 0.2, shellRadius + 0.2)
                        .filter { it > 0.0 }
                        .flatMap { shellIntersections(a, b, shellCenter, it) }
                        .distinctBy { Triple((it.x * 1000).toInt(), (it.y * 1000).toInt(), (it.z * 1000).toInt()) }
                }
                for (target in roots) {
                    if (target.distanceTo(origin) > maxRange) continue
                    val direction = target.subtract(shellCenter)
                    if (direction.lengthSqr() < 1.0E-10) continue
                    val normalized = direction.normalize()
                    val yaw = Math.toDegrees(kotlin.math.atan2(-normalized.x, normalized.z)).toFloat()
                    val pitch = -Math.toDegrees(kotlin.math.asin(normalized.y.coerceIn(-1.0, 1.0))).toFloat()
                    if (!yaw.isFinite() || !pitch.isFinite()) continue

                    val launchVelocity = normalized.scale(CHARGE_SPEED).add(inheritedMovement)
                    val chargeStart = origin.add(launchVelocity.scale((flightTicks - 1).toDouble()))
                    val chargeEnd = chargeStart.add(launchVelocity)
                    val windMargin = ((flightTicks - 3) / 20.0).coerceIn(0.0, 0.3)

                    // Mirror ProjectileUtil's swept source segment against the target pearl box,
                    // then also check the pearl's own sweep against a wind charge already present.
                    val pearlBoxHit = segmentIntersectsPearlBox(chargeStart, chargeEnd, a, windMargin) ||
                        segmentIntersectsPearlBox(chargeStart, chargeEnd, b, windMargin)
                    val chargeBoxHit = segmentIntersectsChargeBox(a, b, chargeStart, pearlMargin) ||
                        segmentIntersectsChargeBox(a, b, chargeEnd, pearlMargin)
                    if (!pearlBoxHit && !chargeBoxHit) continue

                    val closest = closestPointOnSegment(shellCenter, a, b)
                    val miss = closest.distanceTo(shellCenter) - shellRadius
                    val score = 100.0 - pearlTick * 2.0 - flightTicks * 1.4 - kotlin.math.abs(miss) * 4.0
                    if (best == null || score > best.score) {
                        best = Plan(yaw, pitch, flightTicks, pearlTick, score)
                    }
                }
            }
        }
        return best
    }

    /** Vanilla throwable-pearl order is gravity, drag, then movement. */
    fun advancePearl(position: Vec3, velocity: Vec3, inWater: Boolean): Pair<Vec3, Vec3> {
        val drag = if (inWater) 0.8 else 0.99
        val nextVelocity = velocity.subtract(0.0, 0.03, 0.0).scale(drag)
        return position.add(nextVelocity) to nextVelocity
    }

    private fun shellIntersections(a: Vec3, b: Vec3, center: Vec3, radius: Double): List<Vec3> {
        val segment = b.subtract(a)
        val f = a.subtract(center)
        val aa = segment.lengthSqr()
        val bb = 2.0 * f.dot(segment)
        val cc = f.lengthSqr() - radius * radius
        val discriminant = bb * bb - 4.0 * aa * cc
        if (discriminant < 0.0) return emptyList()
        val root = sqrt(discriminant)
        val s1 = (-bb - root) / (2.0 * aa)
        val s2 = (-bb + root) / (2.0 * aa)
        val points = ArrayList<Vec3>(2)
        if (s1 in 0.0..1.0) points.add(a.add(segment.scale(s1)))
        if (s2 in 0.0..1.0 && kotlin.math.abs(s2 - s1) > 1.0E-5) points.add(a.add(segment.scale(s2)))
        return points
    }

    private fun closestPointOnSegment(point: Vec3, a: Vec3, b: Vec3): Vec3 {
        val segment = b.subtract(a)
        val lengthSq = segment.lengthSqr()
        if (lengthSq < 1.0E-10) return a
        val t = (point.subtract(a).dot(segment) / lengthSq).coerceIn(0.0, 1.0)
        return a.add(segment.scale(t))
    }

    private fun segmentIntersectsPearlBox(from: Vec3, to: Vec3, pearl: Vec3, margin: Double): Boolean {
        val half = PEARL_HALF_WIDTH + margin
        val minX = pearl.x - half
        val minY = pearl.y - half
        val minZ = pearl.z - half
        val maxX = pearl.x + half
        val maxY = pearl.y + half
        val maxZ = pearl.z + half
        return clipSegment(from, to, minX, minY, minZ, maxX, maxY, maxZ)
    }

    private fun segmentIntersectsChargeBox(from: Vec3, to: Vec3, charge: Vec3, margin: Double): Boolean {
        val half = CHARGE_HALF_WIDTH + margin
        return clipSegment(
            from, to,
            charge.x - half, charge.y + CHARGE_MIN_Y - margin, charge.z - half,
            charge.x + half, charge.y + CHARGE_MAX_Y + margin, charge.z + half,
        )
    }

    private fun clipSegment(
        from: Vec3,
        to: Vec3,
        minX: Double,
        minY: Double,
        minZ: Double,
        maxX: Double,
        maxY: Double,
        maxZ: Double,
    ): Boolean {
        val delta = to.subtract(from)
        var enter = 0.0
        var exit = 1.0
        val starts = doubleArrayOf(from.x, from.y, from.z)
        val changes = doubleArrayOf(delta.x, delta.y, delta.z)
        val mins = doubleArrayOf(minX, minY, minZ)
        val maxs = doubleArrayOf(maxX, maxY, maxZ)
        for (axis in 0..2) {
            val change = changes[axis]
            if (kotlin.math.abs(change) < 1.0E-12) {
                if (starts[axis] < mins[axis] || starts[axis] > maxs[axis]) return false
                continue
            }
            var near = (mins[axis] - starts[axis]) / change
            var far = (maxs[axis] - starts[axis]) / change
            if (near > far) near = far.also { far = near }
            enter = maxOf(enter, near)
            exit = minOf(exit, far)
            if (enter > exit) return false
        }
        return true
    }
}
