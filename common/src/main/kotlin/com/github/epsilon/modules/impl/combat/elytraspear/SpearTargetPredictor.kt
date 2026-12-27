package com.github.epsilon.modules.impl.combat.elytraspear

import com.github.epsilon.kernel.gameplay.entity.simulator.ProjectileEntitySimulator
import com.github.epsilon.kernel.gameplay.player.PlayerUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import net.minecraft.core.BlockPos
import net.minecraft.world.level.material.FluidIds
import net.minecraft.util.Mth
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 目标运动预测与末影珍珠落点重定向器。
 * 支持物理步进（碰撞/流体/鞘翅/8方向输入推断）与多阶历史外推，并叠加单程网络延迟补偿。
 */
internal class SpearTargetPredictor {

    enum class Mode {
        Physics,
        Linear,
        Quadratic,
        NV,
        Rotation,
        Accelerate,
        None,
    }

    data class Prediction(
        val position: Vec3,
        val velocity: Vec3,
        val box: AABB,
        val pose: Pose,
        val onGround: Boolean,
        val inWater: Boolean,
        val inLava: Boolean,
        val moving: Boolean,
    )

    data class PearlLanding(
        val pearl: ThrownEnderpearl,
        val landing: Vec3,
        val ticks: Int,
    )

    private data class KnownPosition(val position: Vec3, val tick: Int)

    private var clock = 0
    private var trackedTargetId = -1
    private var lastPosition: Vec3? = null
    private var velocity: Vec3 = Vec3.ZERO
    private var acceleration: Vec3 = Vec3.ZERO
    private var moving = false
    private val history = ArrayDeque<KnownPosition>()

    private var cachedPrediction: Prediction? = null
    private var cachedHorizon = Double.NaN

    var pearlEntityId = -1
        private set
    var pearlTargetId = -1
        private set
    var pearlLanding: Vec3? = null
        private set
    private var pearlGraceTicks = 0

    val trackedVelocity: Vec3 get() = velocity
    val awaitingPearlTeleport: Boolean get() = pearlLanding != null

    fun reset() {
        trackedTargetId = -1
        lastPosition = null
        velocity = Vec3.ZERO
        acceleration = Vec3.ZERO
        moving = false
        history.clear()
        invalidateCache()
        clearPearlRedirect()
    }

    fun clearPearlRedirect() {
        pearlEntityId = -1
        pearlTargetId = -1
        pearlLanding = null
        pearlGraceTicks = 0
        invalidateCache()
    }

    fun tickClock() {
        clock++
    }

    fun invalidateCache() {
        cachedPrediction = null
        cachedHorizon = Double.NaN
    }

    context(nn: NonNullContext)
    fun updateMotion(target: LivingEntity) {
        invalidateCache()
        recordHistory(target)

        val pos = target.position()
        val step = pos.subtract(Vec3(target.xo, target.yo, target.zo))
        if (trackedTargetId != target.id || lastPosition == null) {
            trackedTargetId = target.id
            lastPosition = pos
            velocity = step.scale(0.65).add(target.deltaMovement.scale(0.35))
            acceleration = Vec3.ZERO
            moving = step.horizontalDistanceSqr() > 1.0E-5 || target.deltaMovement.horizontalDistanceSqr() > 1.0E-5
            return
        }

        val observed = pos.subtract(lastPosition!!)
        lastPosition = pos
        if (observed.lengthSqr() > 16.0) {
            velocity = step.scale(0.65).add(target.deltaMovement.scale(0.35))
            acceleration = Vec3.ZERO
            moving = step.horizontalDistanceSqr() > 1.0E-5
            return
        }

        val prev = velocity
        val motion = target.deltaMovement
        var sample = observed.scale(0.45).add(step.scale(0.40)).add(motion.scale(0.15))
        moving = observed.horizontalDistanceSqr() > 1.0E-5 ||
            step.horizontalDistanceSqr() > 1.0E-5 ||
            motion.horizontalDistanceSqr() > 1.0E-5
        if (!moving && target.onGround()) {
            sample = Vec3(0.0, sample.y, 0.0)
        }
        if (target.onGround() && abs(step.y) < 0.03 && sample.y < 0.0) {
            sample = Vec3(sample.x, 0.0, sample.z)
        }
        velocity = prev.scale(0.35).add(sample.scale(0.65))
        acceleration = acceleration.scale(0.6).add(velocity.subtract(prev).scale(0.4))
    }

    private fun recordHistory(target: LivingEntity) {
        if (trackedTargetId != target.id) history.clear()
        val synced = target.positionCodec.base
        val last = history.lastOrNull()
        if (last != null) {
            if (last.position == synced) return
            if (last.position.distanceToSqr(synced) > HISTORY_RESET_DIST_SQR) history.clear()
        }
        history.addLast(KnownPosition(synced, clock))
        while (history.size > POSITION_HISTORY_LIMIT) history.removeFirst()
    }

    /**
     * 扫描目标抛出的末影珍珠，若落地早于当前预计到达时间则返回新的重定向信息。
     */
    context(nn: NonNullContext)
    fun updatePearlRedirect(
        target: LivingEntity,
        enabled: Boolean,
        eligibleFlight: Boolean,
        estimatedArrivalTicks: Int,
    ): PearlLanding? {
        if (!enabled || !eligibleFlight) {
            if (pearlLanding != null) clearPearlRedirect()
            return null
        }

        if (pearlTargetId != -1 && pearlTargetId != target.id) {
            clearPearlRedirect()
        }

        var active: PearlLanding? = null
        var best: PearlLanding? = null
        var activeAge = Int.MAX_VALUE
        var bestAge = Int.MAX_VALUE

        for (entity in nn.level.entitiesForRendering()) {
            if (entity !is ThrownEnderpearl || entity.isRemoved) continue
            val owner = entity.owner ?: continue
            if (owner.id != target.id || owner.uuid != target.uuid) continue

            val pred = simulatePearl(entity) ?: continue
            if (entity.id == pearlEntityId) {
                active = pred
                activeAge = entity.tickCount
            }
            if (pred.ticks < estimatedArrivalTicks && (best == null || entity.tickCount < bestAge)) {
                best = pred
                bestAge = entity.tickCount
            }
        }

        if (pearlEntityId != -1) {
            if (active != null) {
                pearlLanding = active.landing
                pearlGraceTicks = PEARL_TELEPORT_GRACE_TICKS
                if (best != null && best.pearl.id != pearlEntityId && bestAge < activeAge) {
                    return activatePearl(target, best)
                }
                return null
            }

            val landing = pearlLanding
            if (landing != null && target.position().distanceToSqr(landing) <= PEARL_ARRIVAL_DIST_SQR) {
                clearPearlRedirect()
                return null
            }
            if (best != null) {
                return activatePearl(target, best)
            }
            if (pearlGraceTicks-- > 0) return null
            clearPearlRedirect()
            return null
        }

        return if (best != null) activatePearl(target, best) else null
    }

    private fun activatePearl(target: LivingEntity, prediction: PearlLanding): PearlLanding {
        pearlEntityId = prediction.pearl.id
        pearlTargetId = target.id
        pearlLanding = prediction.landing
        pearlGraceTicks = PEARL_TELEPORT_GRACE_TICKS
        invalidateCache()
        return prediction
    }

    context(nn: NonNullContext)
    private fun simulatePearl(pearl: ThrownEnderpearl): PearlLanding? {
        val simulator = ProjectileEntitySimulator()
        if (!simulator.set(pearl)) return null

        var landing: Vec3? = null
        for (tick in 0 until PEARL_PREDICTION_TICKS) {
            val step = simulator.tick()
            if (step.hitResults.isNotEmpty()) {
                landing = step.hitResults.last().location
            }
            if (step.shouldStop) {
                return landing?.let { PearlLanding(pearl, it, tick + 1) }
            }
        }
        return null
    }

    context(nn: NonNullContext)
    fun networkLeadTicks(): Double {
        val ping = PlayerUtils.getPing(nn.player).coerceAtLeast(0)
        return (ping * 20.0 / 2000.0).coerceIn(0.0, 8.0)
    }

    context(nn: NonNullContext)
    fun predictionHorizon(baseTicks: Int): Double =
        (baseTicks.toDouble() + networkLeadTicks()).coerceIn(0.0, 16.0)

    context(nn: NonNullContext)
    fun predictedPosition(target: LivingEntity, mode: Mode, baseTicks: Int, historyTicks: Int): Vec3 {
        pearlLanding?.let { return it }
        return predictState(target, mode, predictionHorizon(baseTicks), historyTicks).position
    }

    context(nn: NonNullContext)
    fun predictedBox(target: LivingEntity, mode: Mode, baseTicks: Int, historyTicks: Int): AABB {
        pearlLanding?.let { landing ->
            val pose = if (target.isFallFlying) Pose.FALL_FLYING else target.pose
            return target.getDimensions(pose).makeBoundingBox(landing)
        }
        return predictState(target, mode, predictionHorizon(baseTicks), historyTicks).box
    }

    context(nn: NonNullContext)
    fun predictState(target: LivingEntity, mode: Mode, ticks: Double, historyTicks: Int): Prediction {
        val cached = cachedPrediction
        if (cached != null && abs(cachedHorizon - ticks) < 1.0E-6) return cached

        val result = when (mode) {
            Mode.Physics -> simulatePhysics(target, ticks)
            else -> simulateHistory(target, mode, ticks, historyTicks)
        }
        cachedPrediction = result
        cachedHorizon = ticks
        return result
    }

    context(nn: NonNullContext)
    private fun simulatePhysics(target: LivingEntity, ticks: Double): Prediction {
        var state = initialState(target)
        val whole = floor(ticks).toInt()
        repeat(whole) {
            state = stepPhysics(target, state)
        }

        val partial = ticks - whole
        if (partial > 1.0E-4) {
            val requested = state.velocity.scale(partial)
            val resolved = resolveCollision(target, state.box, requested)
            val position = state.position.add(resolved)
            val box = target.getDimensions(state.pose).makeBoundingBox(position)
            state = state.copy(
                position = position,
                box = box,
                inWater = touchesFluid(box, false),
                inLava = touchesFluid(box, true),
            )
        }
        return state
    }

    context(nn: NonNullContext)
    private fun initialState(target: LivingEntity): Prediction {
        val pos = target.position()
        val step = pos.subtract(Vec3(target.xo, target.yo, target.zo))
        val motion = target.deltaMovement
        var vel = velocity.scale(0.55).add(step.scale(0.30)).add(motion.scale(0.15))
        val isMoving = moving || step.horizontalDistanceSqr() > 1.0E-5 || motion.horizontalDistanceSqr() > 1.0E-5
        if (!isMoving && target.onGround()) vel = Vec3(0.0, vel.y, 0.0)
        if (target.onGround() && abs(step.y) < 0.03 && vel.y < 0.0) vel = Vec3(vel.x, 0.0, vel.z)

        val pose = if (target.isFallFlying) Pose.FALL_FLYING else target.pose
        val box = target.getDimensions(pose).makeBoundingBox(pos)
        return Prediction(
            position = pos,
            velocity = vel,
            box = box,
            pose = pose,
            onGround = target.onGround(),
            inWater = touchesFluid(box, false),
            inLava = touchesFluid(box, true),
            moving = isMoving,
        )
    }

    context(nn: NonNullContext)
    private fun stepPhysics(target: LivingEntity, state: Prediction): Prediction {
        var vel = state.velocity
        val inWater = state.inWater || touchesFluid(state.box, false)
        val inLava = state.inLava || touchesFluid(state.box, true)
        val gliding = target.isFallFlying && !inWater && !inLava

        vel = if (gliding) {
            val gravity = effectiveGravity(target, vel.y)
            ElytraSpearFlightBoost.stepVanillaElytra(vel, target.lookAngle, target.xRot, gravity)
        } else {
            vel.add(inferredInput(target, vel, state.onGround, state.box, state.moving, inWater, inLava))
        }

        val resolved = resolveCollision(target, state.box, vel)
        val nextPos = state.position.add(resolved)
        val collideX = abs(resolved.x - vel.x) > 1.0E-7
        val collideY = abs(resolved.y - vel.y) > 1.0E-7
        val collideZ = abs(resolved.z - vel.z) > 1.0E-7
        val onGround = collideY && vel.y < 0.0

        val pose = if (gliding) Pose.FALL_FLYING else target.pose
        val nextBox = target.getDimensions(pose).makeBoundingBox(nextPos)
        val nextWater = touchesFluid(nextBox, false)
        val nextLava = touchesFluid(nextBox, true)

        val nextVel = when {
            gliding -> Vec3(
                if (collideX) 0.0 else resolved.x,
                if (collideY) 0.0 else resolved.y,
                if (collideZ) 0.0 else resolved.z,
            )

            inWater || nextWater -> {
                var slowDown = if (target.isSprinting) 0.9 else 0.8
                var waterEff = target.getAttributeValue(Attributes.WATER_MOVEMENT_EFFICIENCY)
                if (!state.onGround) waterEff *= 0.5
                slowDown += (0.54600006 - slowDown) * waterEff
                if (target.hasEffect(MobEffects.DOLPHINS_GRACE)) slowDown = 0.96
                var y = (if (collideY) 0.0 else resolved.y) * 0.8
                if (!target.isSprinting) y -= effectiveGravity(target, y) / 16.0
                Vec3(
                    (if (collideX) 0.0 else resolved.x) * slowDown,
                    y,
                    (if (collideZ) 0.0 else resolved.z) * slowDown,
                )
            }

            inLava || nextLava -> {
                val g = effectiveGravity(target, resolved.y)
                val y = (if (collideY) 0.0 else resolved.y) * 0.8 - g / 16.0 - g / 4.0
                Vec3(
                    (if (collideX) 0.0 else resolved.x) * 0.5,
                    y,
                    (if (collideZ) 0.0 else resolved.z) * 0.5,
                )
            }

            else -> {
                var y = if (collideY) 0.0 else resolved.y
                val levitation = target.getEffect(MobEffects.LEVITATION)
                if (levitation != null) {
                    y += (0.05 * (levitation.amplifier + 1) - y) * 0.2
                } else {
                    y -= effectiveGravity(target, y)
                }
                val blockFriction = nn.level.getBlockState(
                    BlockPos.containing(nextBox.center.x, nextBox.minY - 0.5, nextBox.center.z)
                ).block.friction
                val drag = if (onGround) blockFriction * 0.91 else 0.91
                Vec3(
                    (if (collideX) 0.0 else resolved.x) * drag,
                    y * AIR_VERTICAL_DRAG,
                    (if (collideZ) 0.0 else resolved.z) * drag,
                )
            }
        }

        val stillMoving = state.moving && (resolved.horizontalDistanceSqr() > 1.0E-6 || nextVel.horizontalDistanceSqr() > 1.0E-6)
        return Prediction(nextPos, nextVel, nextBox, pose, onGround, nextWater, nextLava, stillMoving)
    }

    context(nn: NonNullContext)
    private fun inferredInput(
        target: LivingEntity,
        vel: Vec3,
        onGround: Boolean,
        box: AABB,
        isMoving: Boolean,
        inWater: Boolean,
        inLava: Boolean,
    ): Vec3 {
        if (!isMoving) return Vec3.ZERO
        val hor = Vec3(vel.x, 0.0, vel.z)
        if (hor.lengthSqr() <= 0.0025) return Vec3.ZERO

        val moveYaw = Math.toDegrees(atan2(-hor.x, hor.z))
        val relative = Mth.wrapDegrees(moveYaw - target.yRot)
        val inferredYaw = target.yRot + Math.rint(relative / 45.0) * 45.0
        val rad = Math.toRadians(inferredYaw)
        val dir = Vec3(-sin(rad), 0.0, cos(rad))

        val accel = when {
            inWater -> {
                var eff = target.getAttributeValue(Attributes.WATER_MOVEMENT_EFFICIENCY)
                if (!onGround) eff *= 0.5
                0.02 + (target.speed - 0.02) * eff
            }
            inLava -> 0.02
            onGround -> {
                val friction = nn.level.getBlockState(
                    BlockPos.containing(box.center.x, box.minY - 0.5, box.center.z)
                ).block.friction
                target.speed * 0.21600002 / max(0.05, (friction * friction * friction).toDouble())
            }
            else -> if (hor.lengthSqr() >= 0.121 * 0.121) 0.026 else 0.02
        }

        val correction = if (inWater || inLava) {
            Vec3.ZERO
        } else {
            clampLength(acceleration, 0.08).multiply(1.0, 0.0, 1.0).scale(0.2)
        }
        return dir.scale(accel).add(correction)
    }

    context(nn: NonNullContext)
    private fun simulateHistory(target: LivingEntity, mode: Mode, ticks: Double, historyTicks: Int): Prediction {
        val current = initialState(target)
        if (ticks <= 1.0E-4 || mode == Mode.None) return current

        val floorTicks = floor(ticks).toInt()
        val floorPos = extrapolateHistory(target, mode, floorTicks, historyTicks)
        val predicted = if (abs(ticks - floorTicks) < 1.0E-2) {
            floorPos
        } else {
            floorPos.lerp(extrapolateHistory(target, mode, floorTicks + 1, historyTicks), ticks - floorTicks)
        }

        val requested = predicted.subtract(current.position)
        val resolved = resolveCollision(target, current.box, requested)
        val nextPos = current.position.add(resolved)
        val collideY = abs(resolved.y - requested.y) > 1.0E-7
        val onGround = (collideY && requested.y < 0.0) || (current.onGround && abs(requested.y) < 1.0E-4)
        val nextBox = target.getDimensions(current.pose).makeBoundingBox(nextPos)
        return Prediction(
            position = nextPos,
            velocity = resolved.scale(1.0 / ticks),
            box = nextBox,
            pose = current.pose,
            onGround = onGround,
            inWater = touchesFluid(nextBox, false),
            inLava = touchesFluid(nextBox, true),
            moving = current.moving || resolved.horizontalDistanceSqr() > 1.0E-5,
        )
    }

    private fun extrapolateHistory(target: LivingEntity, mode: Mode, ticksLater: Int, historyTicks: Int): Vec3 {
        val currentPos = target.position()
        if (ticksLater == 0 || mode == Mode.None) return currentPos
        val startTick = clock - historyTicks

        val records = ArrayList<KnownPosition>()
        var lastKnown: KnownPosition? = null
        var inWindow = false
        for (known in history) {
            if (known.tick >= startTick) {
                inWindow = true
                if (lastKnown != null) records.add(lastKnown)
            }
            lastKnown = known
        }
        if (lastKnown != null && inWindow) records.add(lastKnown)
        if (records.isEmpty()) return currentPos

        val firstTick = records.first().tick
        val lastTick = records.last().tick
        if (clock + ticksLater < firstTick) return records.first().position
        if (startTick >= lastTick) return currentPos
        if (firstTick > startTick) records.add(0, KnownPosition(records.first().position, startTick))

        val usable = lastTick - startTick + 1
        if (usable < 2) return currentPos
        val samples = Array(usable) { Vec3.ZERO }
        var recordIdx = 0
        var next = records.first()
        var previous: KnownPosition? = null

        for (i in 0 until usable) {
            val tick = startTick + i
            while (next.tick != tick) {
                if (previous != null && previous.tick < tick && next.tick > tick) break
                previous = next
                if (++recordIdx >= records.size) return currentPos
                next = records[recordIdx]
            }
            samples[i] = if (next.tick == tick) {
                next.position
            } else {
                previous!!.position.lerp(next.position, (tick - previous.tick) / (next.tick - previous.tick).toDouble())
            }
        }

        val futureSteps = clock - lastTick + ticksLater
        if (futureSteps <= 0) return samples[(usable - 1 + futureSteps).coerceAtLeast(0)]

        return when (mode) {
            Mode.Linear -> regressionPrediction(samples, futureSteps, quadratic = false)
            Mode.Quadratic -> regressionPrediction(samples, futureSteps, quadratic = true)
            Mode.NV -> nvPrediction(samples, futureSteps)
            Mode.Rotation -> rotationalPrediction(samples, futureSteps)
            Mode.Accelerate -> acceleratePrediction(samples, futureSteps)
            else -> currentPos
        }
    }

    context(nn: NonNullContext)
    private fun resolveCollision(target: LivingEntity, box: AABB, requested: Vec3): Vec3 {
        val entities = nn.level.getEntityCollisions(target, box.expandTowards(requested))
        return Entity.collideBoundingBox(target, requested, box, nn.level, entities)
    }

    context(nn: NonNullContext)
    private fun touchesFluid(sourceBox: AABB, lava: Boolean): Boolean {
        val box = sourceBox.deflate(0.001)
        val pos = BlockPos.MutableBlockPos()
        for (x in Mth.floor(box.minX) until Mth.ceil(box.maxX)) {
            for (y in Mth.floor(box.minY) until Mth.ceil(box.maxY)) {
                for (z in Mth.floor(box.minZ) until Mth.ceil(box.maxZ)) {
                    pos.set(x, y, z)
                    val fluid = nn.level.getFluidState(pos)
                    if (!fluid.typeHolder().`is`(if (lava) FluidIds.LAVA else FluidIds.WATER)) continue
                    if (y + fluid.getHeight(nn.level, pos) >= box.minY) return true
                }
            }
        }
        return false
    }

    private fun effectiveGravity(target: LivingEntity, vy: Double): Double =
        if (target.hasEffect(MobEffects.SLOW_FALLING) && vy <= 0.0) min(target.gravity, 0.01) else target.gravity

    private fun clampLength(vec: Vec3, maximum: Double): Vec3 {
        val len = vec.length()
        return if (len > maximum && len > 1.0E-8) vec.scale(maximum / len) else vec
    }

    companion object {
        private const val AIR_VERTICAL_DRAG = 0.98
        private const val POSITION_HISTORY_LIMIT = 30
        private const val HISTORY_RESET_DIST_SQR = 64.0
        private val MAX_HISTORY_TURN = Math.toRadians(60.0)
        private const val PEARL_PREDICTION_TICKS = 400
        private const val PEARL_TELEPORT_GRACE_TICKS = 5
        private const val PEARL_ARRIVAL_DIST_SQR = 16.0

        internal fun regressionPrediction(points: Array<Vec3>, ticksLater: Int, quadratic: Boolean): Vec3 {
            val n = points.size
            if (n < if (quadratic) 4 else 2) return points.last()
            val args = DoubleArray(n) { (it - n + 1).toDouble() }
            val xs = DoubleArray(n) { points[it].x }
            val ys = DoubleArray(n) { points[it].y }
            val zs = DoubleArray(n) { points[it].z }
            return if (quadratic) {
                Vec3(
                    quadraticRegressionAt(args, xs, ticksLater.toDouble()),
                    quadraticRegressionAt(args, ys, ticksLater.toDouble()),
                    quadraticRegressionAt(args, zs, ticksLater.toDouble()),
                )
            } else {
                Vec3(
                    linearRegressionAt(args, xs, ticksLater.toDouble()),
                    linearRegressionAt(args, ys, ticksLater.toDouble()),
                    linearRegressionAt(args, zs, ticksLater.toDouble()),
                )
            }
        }

        private fun linearRegressionAt(args: DoubleArray, values: DoubleArray, at: Double): Double {
            val n = args.size
            var sx = 0.0
            var sy = 0.0
            var sxy = 0.0
            var sxx = 0.0
            for (i in 0 until n) {
                sx += args[i]
                sy += values[i]
                sxy += args[i] * values[i]
                sxx += args[i] * args[i]
            }
            val denom = n * sxx - sx * sx
            if (abs(denom) < 1.0E-10) return sy / n
            val slope = (n * sxy - sx * sy) / denom
            return (sy - slope * sx) / n + slope * at
        }

        private fun quadraticRegressionAt(args: DoubleArray, values: DoubleArray, at: Double): Double {
            val s0 = args.size.toDouble()
            var s1 = 0.0
            var s2 = 0.0
            var s3 = 0.0
            var s4 = 0.0
            var t0 = 0.0
            var t1 = 0.0
            var t2 = 0.0
            for (i in args.indices) {
                val x = args[i]
                val x2 = x * x
                s1 += x
                s2 += x2
                s3 += x2 * x
                s4 += x2 * x2
                t0 += values[i]
                t1 += x * values[i]
                t2 += x2 * values[i]
            }
            val det = s0 * (s2 * s4 - s3 * s3) - s1 * (s1 * s4 - s3 * s2) + s2 * (s1 * s3 - s2 * s2)
            if (abs(det) <= 1.0E-6) return linearRegressionAt(args, values, at)
            val a = (t0 * (s2 * s4 - s3 * s3) - s1 * (t1 * s4 - s3 * t2) + s2 * (t1 * s3 - s2 * t2)) / det
            val b = (s0 * (t1 * s4 - s3 * t2) - t0 * (s1 * s4 - s3 * s2) + s2 * (s1 * t2 - t1 * s2)) / det
            val c = (s0 * (s2 * t2 - t1 * s3) - s1 * (s1 * t2 - t1 * s2) + t0 * (s1 * s3 - s2 * s2)) / det
            return a + b * at + c * at * at
        }

        internal fun nvPrediction(points: Array<Vec3>, ticksLater: Int): Vec3 {
            val current = points.last()
            if (points.size < 2) return current
            if (points.size == 2) return current.add(current.subtract(points[0]).scale(ticksLater.toDouble()))
            return current.add(averagedStep(points).scale(ticksLater.toDouble()))
        }

        private fun averagedStep(points: Array<Vec3>): Vec3 {
            var step = Vec3.ZERO
            for (i in 1 until points.size) {
                step = step.add(points[i].subtract(points[i - 1])).scale(0.5)
            }
            return step
        }

        internal fun acceleratePrediction(points: Array<Vec3>, ticksLater: Int): Vec3 {
            val current = points.last()
            if (points.size < 2) return current
            if (points.size < 4) return current.add(points[1].subtract(points[0]).scale(ticksLater.toDouble()))
            var step = averagedStep(points)
            var accel = Vec3.ZERO
            for (i in 2 until points.size) {
                val change = points[i].subtract(points[i - 1]).subtract(points[i - 1].subtract(points[i - 2]))
                accel = accel.add(change).scale(0.5)
            }
            var pos = current
            repeat(ticksLater) {
                step = step.add(accel)
                pos = pos.add(step)
            }
            return pos
        }

        internal fun rotationalPrediction(points: Array<Vec3>, ticksLater: Int): Vec3 {
            val last = points.size - 1
            val current = points[last]
            if (ticksLater <= 0 || points.size < 2) return current
            if (points.size < 3) return current.add(current.subtract(points[last - 1]).scale(ticksLater.toDouble()))

            val lengths = DoubleArray(last)
            val heights = DoubleArray(last)
            val angles = DoubleArray(last)
            for (i in 0 until last) {
                val delta = points[i + 1].subtract(points[i])
                lengths[i] = hypot(delta.x, delta.z)
                heights[i] = delta.y
                angles[i] = atan2(delta.z, delta.x)
            }
            var turn = 0.0
            for (i in 1 until last) {
                var delta = angles[i] - angles[i - 1]
                while (delta > Math.PI) delta -= 2.0 * Math.PI
                while (delta < -Math.PI) delta += 2.0 * Math.PI
                if (abs(delta) <= MAX_HISTORY_TURN) turn += delta
            }
            turn /= (last - 1)

            val lengthTrend = scalarTrend(lengths)
            val heightTrend = scalarTrend(heights)
            var pos = current
            for (tick in 1..ticksLater) {
                val len = max(0.0, lengths[last - 1] + lengthTrend * tick)
                val angle = angles[last - 1] + turn * tick
                pos = pos.add(cos(angle) * len, heights[last - 1] + heightTrend * tick, sin(angle) * len)
            }
            return pos
        }

        private fun scalarTrend(samples: DoubleArray): Double {
            if (samples.size == 2) return samples[1] - samples[0]
            var trend = 0.0
            for (i in 1 until samples.size) {
                trend = (trend + samples[i] - samples[i - 1]) * 0.5
            }
            return trend
        }
    }
}
