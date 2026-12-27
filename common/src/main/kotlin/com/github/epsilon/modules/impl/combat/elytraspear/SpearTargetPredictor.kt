package com.github.epsilon.modules.impl.combat.elytraspear

import com.github.epsilon.kernel.gameplay.entity.simulator.ProjectileEntitySimulator
import com.github.epsilon.kernel.gameplay.player.PlayerUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import net.minecraft.core.BlockPos
import net.minecraft.util.Mth
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl
import net.minecraft.world.level.material.FluidIds
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin

internal class SpearTargetPredictor {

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

    private var trackedTargetId = -1
    private var lastPosition: Vec3? = null
    private var velocity: Vec3 = Vec3.ZERO
    private var acceleration: Vec3 = Vec3.ZERO
    private var moving = false

    private var cachedPrediction: Prediction? = null
    private var cachedHorizon = Double.NaN
    private val pearlSimulator = ProjectileEntitySimulator()

    private var pearlEntityId = -1
    private var pearlTargetId = -1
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
        pearlSimulator.reset()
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

    fun invalidateCache() {
        cachedPrediction = null
        cachedHorizon = Double.NaN
    }

    fun updateMotion(target: LivingEntity) {
        invalidateCache()

        val pos = target.position()
        val step = pos.subtract(Vec3(target.xo, target.yo, target.zo))
        val prevPos = lastPosition
        if (trackedTargetId != target.id || prevPos == null) {
            trackedTargetId = target.id
            lastPosition = pos
            velocity = step.scale(0.65).add(target.deltaMovement.scale(0.35))
            acceleration = Vec3.ZERO
            moving = step.horizontalDistanceSqr() > 1.0E-5 || target.deltaMovement.horizontalDistanceSqr() > 1.0E-5
            return
        }

        val observed = pos.subtract(prevPos)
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
            if (owner.id != target.id) continue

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
        pearlSimulator.reset()
        if (!pearlSimulator.set(pearl)) return null

        var landing: Vec3? = null
        for (tick in 0 until PEARL_PREDICTION_TICKS) {
            val step = pearlSimulator.tick()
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
    fun predictedPosition(target: LivingEntity, baseTicks: Int): Vec3 {
        pearlLanding?.let { return it }
        return predictState(target, predictionHorizon(baseTicks)).position
    }

    context(nn: NonNullContext)
    fun predictedBox(target: LivingEntity, baseTicks: Int): AABB {
        pearlLanding?.let { landing ->
            val pose = if (target.isFallFlying) Pose.FALL_FLYING else target.pose
            return target.getDimensions(pose).makeBoundingBox(landing)
        }
        return predictState(target, predictionHorizon(baseTicks)).box
    }

    context(nn: NonNullContext)
    fun predictState(target: LivingEntity, ticks: Double): Prediction {
        val cached = cachedPrediction
        if (cached != null && abs(cachedHorizon - ticks) < 1.0E-6) return cached

        val result = simulatePhysics(target, ticks)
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
        val inWater = state.inWater
        val inLava = state.inLava
        val gliding = target.isFallFlying && !inWater && !inLava

        vel = if (gliding) {
            val gravity = ElytraSpearFlightBoost.effectiveGravity(target, vel.y)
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
                if (!target.isSprinting) y -= ElytraSpearFlightBoost.effectiveGravity(target, y) / 16.0
                Vec3(
                    (if (collideX) 0.0 else resolved.x) * slowDown,
                    y,
                    (if (collideZ) 0.0 else resolved.z) * slowDown,
                )
            }

            inLava || nextLava -> {
                val g = ElytraSpearFlightBoost.effectiveGravity(target, resolved.y)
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
                    y -= ElytraSpearFlightBoost.effectiveGravity(target, y)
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

        val stillMoving =
            state.moving && (resolved.horizontalDistanceSqr() > 1.0E-6 || nextVel.horizontalDistanceSqr() > 1.0E-6)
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

    private fun clampLength(vec: Vec3, maximum: Double): Vec3 {
        val len = vec.length()
        return if (len > maximum && len > 1.0E-8) vec.scale(maximum / len) else vec
    }

    private companion object {
        const val AIR_VERTICAL_DRAG = 0.98
        const val PEARL_PREDICTION_TICKS = 400
        const val PEARL_TELEPORT_GRACE_TICKS = 5
        const val PEARL_ARRIVAL_DIST_SQR = 16.0
    }
}
