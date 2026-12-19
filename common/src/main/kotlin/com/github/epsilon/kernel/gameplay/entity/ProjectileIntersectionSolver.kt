package com.github.epsilon.kernel.gameplay.entity

import com.github.epsilon.kernel.gameplay.rotation.Rotation
import net.minecraft.util.Mth
import net.minecraft.util.RandomSource
import net.minecraft.world.phys.Vec3
import java.util.function.DoubleUnaryOperator
import kotlin.math.*

object ProjectileIntersectionSolver {

    data class ProjectileType(
        val power: Float,
        val gravity: Double,
        val airDrag: Float,
        val waterDrag: Float,
        val roll: Float,
    )

    data class EntityMotion(
        val gravity: Double,
        val verticalDrag: Double,
        val horizontalDrag: Double,
    ) {
        companion object {
            val LIVING_ENTITY = EntityMotion(0.08, 0.98, 0.91)
        }
    }

    data class EntityAimResult(val angle: Rotation, val hitTick: Int, val hitPos: Vec3, val missDist: Double)

    data class PreciseInterceptResult(val angle: Rotation, val hitTime: Double, val hitPos: Vec3, val missDist: Double)

    data class PreciseEntityAimResult(val angle: Rotation, val hitTime: Double, val hitPos: Vec3, val missDist: Double)

    data class DelayPitchResult(val delayTicks: Int, val pitchDeg: Float, val yawDeg: Float, val yawErrorDeg: Double)

    fun interface FirstProjectilePositions {
        fun at(tick: Double): Vec3
    }

    // ThrownEntity
    val ENDER_PEARL = ProjectileType(1.5f, 0.03, 0.99f, 0.8f, 0f)
    val EGG = ProjectileType(1.5f, 0.03, 0.99f, 0.8f, 0f)
    val SNOWBALL = ProjectileType(1.5f, 0.03, 0.99f, 0.8f, 0f)
    val XP_BOTTLE = ProjectileType(0.7f, 0.07, 0.99f, 0.8f, -20f)
    val SPLASH_POTION = ProjectileType(0.5f, 0.05, 0.99f, 0.8f, -20f)
    val LINGERING_POTION = ProjectileType(0.5f, 0.05, 0.99f, 0.8f, -20f)

    // PersistentProjectileEntity
    val ARROW = ProjectileType(3.0f, 0.05, 0.99f, 0.6f, 0f)
    val TRIDENT = ProjectileType(2.5f, 0.05, 0.99f, 0.99f, 0f)

    // ExplosiveProjectileEntity & other
    val WIND_CHARGE = ProjectileType(1.5f, 0.0, 1.0f, 1.0f, 0f)
    val FIREWORK = ProjectileType(0f, 0.0, 1.0f, 1.0f, 0f)
    val FISHING_BOBBER = ProjectileType(0f, 0.03, 0.92f, 0f, 0f)

    const val ENTITY_GRAVITY = 0.08
    const val ENTITY_VERTICAL_DRAG = 0.98
    const val ENTITY_HORIZONTAL_DRAG = 0.91
    const val PROJECTILE_RADIUS = 0.125
    const val BOW_SPREAD_FACTOR = 0.0075

    private const val ROOT_SCAN_STEP = 0.20
    private const val ROOT_BISECTION_ITERATIONS = 36
    private const val ROOT_TOLERANCE = 1.0E-6

    fun arrowWithCharge(charge: Float): ProjectileType =
        ProjectileType(charge * 3f, 0.05, 0.99f, 0.6f, 0f)

    /**
     * 已知投掷物从 [origin] 出发，在 [flightTicks] tick 后到达 [target]，反解投掷角度。
     */
    fun solveAngleToPosition(
        origin: Vec3,
        target: Vec3,
        type: ProjectileType,
        flightTicks: Int,
    ): Rotation? {
        if (flightTicks < 1) return null

        val s = geometricSum(type.airDrag.toDouble(), flightTicks)
        if (s < 1e-12) return null

        val g = gravityIntegral(type.gravity, type.airDrag.toDouble(), flightTicks)
        val vx = (target.x - origin.x) / s
        val vz = (target.z - origin.z) / s
        val vy = (target.y - origin.y + g) / s

        return anglesFromDirection(Vec3(vx, vy, vz), type)
    }

    fun entityHorizontalSum(dh: Double, t: Int): Double {
        if (t <= 0) return 0.0
        if (abs(dh - 1.0) < 1e-12) return t * dh
        return dh * (1.0 - dh.pow(t.toDouble())) / (1.0 - dh)
    }

    fun entityPositionAtTick(
        origin: Vec3,
        vel: Vec3,
        motion: EntityMotion = EntityMotion.LIVING_ENTITY,
        tick: Int,
    ): Vec3 {
        if (tick <= 0) return origin

        val dh = motion.horizontalDrag
        val dv = motion.verticalDrag
        val g = motion.gravity

        val sh = entityHorizontalSum(dh, tick)
        val sv = entityHorizontalSum(dv, tick)

        val term1 = (vel.y - g) * sv
        val correction = dv * g / (1.0 - dv) * (tick - sv / dv)
        val dy = term1 - correction

        return Vec3(
            origin.x + vel.x * sh,
            origin.y + dy,
            origin.z + vel.z * sh,
        )
    }

    fun entityPositionAtTime(
        origin: Vec3,
        velocity: Vec3,
        onGround: Boolean,
        time: Double,
    ): Vec3 {
        if (time <= 0.0) return origin
        val horizontal = if (onGround) time else geometricSum(ENTITY_HORIZONTAL_DRAG, time)
        val y = if (onGround) {
            origin.y
        } else {
            val vertical = geometricSum(ENTITY_VERTICAL_DRAG, time)
            val correction = ENTITY_VERTICAL_DRAG * ENTITY_GRAVITY /
                    (1.0 - ENTITY_VERTICAL_DRAG) *
                    (time - vertical / ENTITY_VERTICAL_DRAG)
            origin.y + (velocity.y - ENTITY_GRAVITY) * vertical - correction
        }
        return Vec3(
            origin.x + velocity.x * horizontal,
            y,
            origin.z + velocity.z * horizontal,
        )
    }

    /**
     * 连续时间定速解析求解器：考虑投掷者继承速度，求解击中目标点/移动实体的最早物理根。
     */
    fun solvePreciseAimAtEntity(
        projectileOrigin: Vec3,
        projectileType: ProjectileType,
        shooterVelocity: Vec3,
        shooterOnGround: Boolean,
        entityCenter: Vec3,
        entityVelocity: Vec3,
        entityOnGround: Boolean,
        maxTimeTicks: Double,
    ): PreciseEntityAimResult? {
        val inherited = inheritedShooterVelocity(shooterVelocity, shooterOnGround)
        val speedError = DoubleUnaryOperator { time ->
            val target = entityPositionAtTime(entityCenter, entityVelocity, entityOnGround, time)
            val s = geometricSum(projectileType.airDrag.toDouble(), time)
            if (s < 1.0E-9) return@DoubleUnaryOperator Double.NaN
            val g = gravityIntegral(projectileType.gravity, projectileType.airDrag.toDouble(), time)
            val requiredVelocity = Vec3(
                (target.x - projectileOrigin.x) / s,
                (target.y - projectileOrigin.y + g) / s,
                (target.z - projectileOrigin.z) / s,
            )
            requiredVelocity.subtract(inherited).length() - projectileType.power
        }

        val time = findEarliestRoot(speedError, 1.0E-4, maxTimeTicks)
        if (!time.isFinite()) return null

        val target = entityPositionAtTime(entityCenter, entityVelocity, entityOnGround, time)
        val s = geometricSum(projectileType.airDrag.toDouble(), time)
        val g = gravityIntegral(projectileType.gravity, projectileType.airDrag.toDouble(), time)
        val requiredVelocity = Vec3(
            (target.x - projectileOrigin.x) / s,
            (target.y - projectileOrigin.y + g) / s,
            (target.z - projectileOrigin.z) / s,
        ).subtract(inherited)
        val angle = anglesFromDirection(requiredVelocity, projectileType)
        if (angle == null || angle.pitch < -90f || angle.pitch > 90f) return null

        val actual = positionAtTime(
            projectileOrigin,
            launchVelocity(angle.yaw, angle.pitch, projectileType, shooterVelocity, shooterOnGround),
            projectileType,
            time,
        )
        return PreciseEntityAimResult(angle, time, target, actual.distanceTo(target))
    }

    /**
     * 连续时间定速双投掷物拦截求解：已知第一发以 `(yaw1Deg, pitch1Deg)` 发射，
     * 延迟 [delayTicks] 后从同一起点发射第二发，求使两发在空中相遇的最早物理根与角度。
     */
    fun solvePreciseInterceptMixed(
        yaw1Deg: Float,
        pitch1Deg: Float,
        type1: ProjectileType,
        type2: ProjectileType,
        shooterVelocity: Vec3,
        shooterOnGround: Boolean,
        delayTicks: Double,
        maxTimeTicks: Double,
    ): PreciseInterceptResult? {
        val origin = Vec3.ZERO
        val firstVelocity = launchVelocity(yaw1Deg, pitch1Deg, type1, shooterVelocity, shooterOnGround)
        val inherited = inheritedShooterVelocity(shooterVelocity, shooterOnGround)
        val speedError = DoubleUnaryOperator { time ->
            val secondTime = time - delayTicks
            val s2 = geometricSum(type2.airDrag.toDouble(), secondTime)
            if (s2 < 1.0E-9) return@DoubleUnaryOperator Double.NaN

            val target = positionAtTime(origin, firstVelocity, type1, time)
            val g2 = gravityIntegral(type2.gravity, type2.airDrag.toDouble(), secondTime)
            val requiredVelocity = Vec3(
                target.x / s2,
                (target.y + g2) / s2,
                target.z / s2,
            )
            requiredVelocity.subtract(inherited).length() - type2.power
        }

        val time = findEarliestRoot(speedError, delayTicks + 1.0E-4, maxTimeTicks)
        if (!time.isFinite()) return null

        val secondTime = time - delayTicks
        val s2 = geometricSum(type2.airDrag.toDouble(), secondTime)
        val target = positionAtTime(origin, firstVelocity, type1, time)
        val g2 = gravityIntegral(type2.gravity, type2.airDrag.toDouble(), secondTime)
        val requiredVelocity = Vec3(
            target.x / s2,
            (target.y + g2) / s2,
            target.z / s2,
        ).subtract(inherited)
        val angle = anglesFromDirection(requiredVelocity, type2)
        if (angle == null || angle.pitch < -90f || angle.pitch > 90f) return null

        val actual = positionAtTime(
            origin,
            launchVelocity(angle.yaw, angle.pitch, type2, shooterVelocity, shooterOnGround),
            type2,
            secondTime,
        )
        return PreciseInterceptResult(angle, time, target, target.distanceTo(actual))
    }

    fun solvePreciseInterceptFromState(
        firstPositions: FirstProjectilePositions,
        secondOrigin: Vec3,
        secondType: ProjectileType,
        shooterVelocity: Vec3,
        shooterOnGround: Boolean,
        firstLeadTicks: Double,
        maxFlightTicks: Double,
    ): PreciseInterceptResult? {
        val inherited = inheritedShooterVelocity(shooterVelocity, shooterOnGround)
        val speedError = DoubleUnaryOperator { flightTime ->
            val target = firstPositions.at(firstLeadTicks + flightTime)
            val s = geometricSum(secondType.airDrag.toDouble(), flightTime)
            if (s < 1.0E-9) return@DoubleUnaryOperator Double.NaN
            val g = gravityIntegral(secondType.gravity, secondType.airDrag.toDouble(), flightTime)
            val requiredVelocity = Vec3(
                (target.x - secondOrigin.x) / s,
                (target.y - secondOrigin.y + g) / s,
                (target.z - secondOrigin.z) / s,
            )
            requiredVelocity.subtract(inherited).length() - secondType.power
        }

        val flightTime = findEarliestRoot(speedError, 1.0E-4, maxFlightTicks)
        if (!flightTime.isFinite()) return null

        val target = firstPositions.at(firstLeadTicks + flightTime)
        val s = geometricSum(secondType.airDrag.toDouble(), flightTime)
        val g = gravityIntegral(secondType.gravity, secondType.airDrag.toDouble(), flightTime)
        val requiredVelocity = Vec3(
            (target.x - secondOrigin.x) / s,
            (target.y - secondOrigin.y + g) / s,
            (target.z - secondOrigin.z) / s,
        )
        val launchVel = requiredVelocity.subtract(inherited)
        val angle = anglesFromDirection(launchVel, secondType)
        if (angle == null || angle.pitch < -90f || angle.pitch > 90f) return null
        return PreciseInterceptResult(angle, flightTime, target, 0.0)
    }

    private fun findEarliestRoot(function: DoubleUnaryOperator, start: Double, end: Double): Double {
        if (!start.isFinite() || !end.isFinite() || end <= start) return Double.NaN

        var low = start
        var fLow = function.applyAsDouble(low)
        if (fLow.isFinite() && abs(fLow) <= ROOT_TOLERANCE) return low

        while (low < end) {
            val high = minOf(low + ROOT_SCAN_STEP, end)
            val fHigh = function.applyAsDouble(high)
            if (fHigh.isFinite()) {
                if (abs(fHigh) <= ROOT_TOLERANCE) return high
                if (fLow.isFinite() && sign(fLow) != sign(fHigh)) {
                    return bisectRoot(function, low, high, fLow)
                }
            }
            low = high
            fLow = fHigh
        }
        return Double.NaN
    }

    private fun bisectRoot(
        function: DoubleUnaryOperator,
        startLow: Double,
        startHigh: Double,
        startFLow: Double
    ): Double {
        var low = startLow
        var high = startHigh
        var fLow = startFLow
        for (i in 0 until ROOT_BISECTION_ITERATIONS) {
            val mid = (low + high) * 0.5
            val fMid = function.applyAsDouble(mid)
            if (!fMid.isFinite()) return Double.NaN
            if (abs(fMid) <= ROOT_TOLERANCE) return mid
            if (sign(fLow) == sign(fMid)) {
                low = mid
                fLow = fMid
            } else {
                high = mid
            }
        }
        return (low + high) * 0.5
    }

    /** 由 yaw/pitch（度）计算原版投掷方向单位向量，已计入 roll 偏移。 */
    fun direction(yawDeg: Float, pitchDeg: Float, type: ProjectileType): Vec3 {
        val yaw = Math.toRadians(yawDeg.toDouble())
        val pitch = Math.toRadians((pitchDeg + type.roll).toDouble())
        return Vec3(
            -sin(yaw) * cos(pitch),
            -sin(pitch),
            cos(yaw) * cos(pitch),
        )
    }

    /** 由角度计算初速度向量 = power × 方向。 */
    fun initialVelocity(yawDeg: Float, pitchDeg: Float, type: ProjectileType): Vec3 =
        direction(yawDeg, pitchDeg, type).scale(type.power.toDouble())

    fun inheritedShooterVelocity(shooterVelocity: Vec3, shooterOnGround: Boolean): Vec3 =
        Vec3(shooterVelocity.x, if (shooterOnGround) 0.0 else shooterVelocity.y, shooterVelocity.z)

    fun launchVelocity(
        yawDeg: Float,
        pitchDeg: Float,
        type: ProjectileType,
        shooterVelocity: Vec3,
        shooterOnGround: Boolean,
    ): Vec3 = initialVelocity(yawDeg, pitchDeg, type).add(inheritedShooterVelocity(shooterVelocity, shooterOnGround))

    /** `S(t) = d(1 - d^t) / (1 - d)`，移动前应用阻力时 `d¹` 到 `dᵗ` 的几何级数和。 */
    fun geometricSum(d: Double, t: Int): Double {
        if (t <= 0) return 0.0
        if (abs(d - 1.0) < 1e-12) return t.toDouble()
        return d * (1.0 - d.pow(t.toDouble())) / (1.0 - d)
    }

    fun geometricSum(d: Double, t: Double): Double {
        if (t <= 0.0) return 0.0
        if (abs(d - 1.0) < 1e-12) return t
        return d * (1.0 - d.pow(t)) / (1.0 - d)
    }

    /** `G(t) = dg/(1-d) · [t - S(t)]`，重力在 t tick 内的累积下沉量。 */
    fun gravityIntegral(g: Double, d: Double, t: Int): Double {
        if (t <= 0 || g == 0.0) return 0.0
        val s = geometricSum(d, t)
        return d * g * (t - s) / (1.0 - d)
    }

    fun gravityIntegral(g: Double, d: Double, t: Double): Double {
        if (t <= 0.0 || g == 0.0) return 0.0
        val s = geometricSum(d, t)
        return d * g * (t - s) / (1.0 - d)
    }

    fun positionAtTick(origin: Vec3, velocity: Vec3, type: ProjectileType, tick: Int): Vec3 {
        val s = geometricSum(type.airDrag.toDouble(), tick)
        val g = gravityIntegral(type.gravity, type.airDrag.toDouble(), tick)
        return Vec3(
            origin.x + velocity.x * s,
            origin.y + velocity.y * s - g,
            origin.z + velocity.z * s,
        )
    }

    fun positionAtTime(origin: Vec3, velocity: Vec3, type: ProjectileType, time: Double): Vec3 {
        val s = geometricSum(type.airDrag.toDouble(), time)
        val g = gravityIntegral(type.gravity, type.airDrag.toDouble(), time)
        return Vec3(
            origin.x + velocity.x * s,
            origin.y + velocity.y * s - g,
            origin.z + velocity.z * s,
        )
    }

    fun positionAtTick(origin: Vec3, yawDeg: Float, pitchDeg: Float, type: ProjectileType, tick: Int): Vec3 {
        val v0 = initialVelocity(yawDeg, pitchDeg, type)
        return positionAtTick(origin, v0, type, tick)
    }

    fun anglesFromDirection(dir: Vec3, type: ProjectileType): Rotation? {
        val len = dir.length()
        if (len < 1e-12) return null
        val nx = dir.x / len
        val ny = dir.y / len
        val nz = dir.z / len

        val yaw = Mth.atan2(-nx, nz)
        val effPitch = -asin(ny.coerceIn(-1.0, 1.0))

        return Rotation(
            Math.toDegrees(yaw).toFloat(),
            Math.toDegrees(effPitch).toFloat() - type.roll,
        )
    }

    fun randomTriangleSpread(uncertainty: Float, random: RandomSource?): DoubleArray {
        if (random == null) return doubleArrayOf(0.0, 0.0, 0.0)
        val scale = 0.0172275 * maxOf(0.0, uncertainty.toDouble())
        return doubleArrayOf(
            random.triangle(0.0, scale),
            random.triangle(0.0, scale),
            random.triangle(0.0, scale),
        )
    }

    fun applyRandomSpread(direction: Vec3?, uncertainty: Float, random: RandomSource?): Vec3? {
        if (direction == null || random == null || uncertainty <= 0.0f) return direction
        val spread = randomTriangleSpread(uncertainty, random)
        return direction.add(spread[0], spread[1], spread[2]).normalize()
    }

    fun hitboxOverlap(
        projPos: Vec3,
        entityPos: Vec3,
        entityHalfWidth: Double,
        entityHalfHeight: Double,
        projRadius: Double,
    ): Boolean {
        val dx = abs(projPos.x - entityPos.x)
        val dy = abs(projPos.y - entityPos.y)
        val dz = abs(projPos.z - entityPos.z)
        val ex = entityHalfWidth + projRadius
        val ey = entityHalfHeight + projRadius
        val ez = entityHalfWidth + projRadius
        return dx <= ex && dy <= ey && dz <= ez
    }

    fun solveAimAtEntitySimple(
        origin: Vec3,
        type: ProjectileType,
        entityOrigin: Vec3,
        entityVel: Vec3,
        entityHitRadius: Double,
        searchTicks: Int,
    ): EntityAimResult? {
        val hw = entityHitRadius / sqrt(2.0)
        var best: EntityAimResult? = null
        var bestMiss = Double.MAX_VALUE
        for (t in 1..searchTicks) {
            val entityPos = entityPositionAtTick(entityOrigin, entityVel, EntityMotion.LIVING_ENTITY, t)
            val angle = solveAngleToPosition(origin, entityPos, type, t) ?: continue
            val projPos = positionAtTick(origin, angle.yaw, angle.pitch, type, t)
            val miss = projPos.distanceTo(entityPos)
            if (hitboxOverlap(projPos, entityPos, hw, hw * 3.0, PROJECTILE_RADIUS)) {
                return EntityAimResult(angle, t, entityPos, miss)
            }
            if (miss < bestMiss) {
                bestMiss = miss
                best = EntityAimResult(angle, t, entityPos, miss)
            }
        }
        return best
    }
}
