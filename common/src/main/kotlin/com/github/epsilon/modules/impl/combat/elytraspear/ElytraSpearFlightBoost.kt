package com.github.epsilon.modules.impl.combat.elytraspear

import com.github.epsilon.kernel.jvm.hooks.ViaFabricPlusHooks
import net.minecraft.util.Mth
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 鞘翅拉升仰角优化与烟花加速约束（支持 Grim 激活烟花移动盒与新版 Grim 离散起速模型）。
 */
internal object ElytraSpearFlightBoost {

    const val MAX_SPEED = 1.65
    private const val ANTI_TICK_SKIP = 0.05
    private const val BOUNDARY_MARGIN = 0.002
    private const val EPSILON = 1.0E-7
    private const val V5_PITCH = -89.9f
    private const val V5_YAW_CANDIDATES = 360
    private val V5_EXTRA_YAWS = doubleArrayOf(0.0, 90.0, 180.0, 270.0)
    private const val V5_EPSILON = 1.0E-9
    const val MAX_NEW_GRIM_FIREWORKS = 16

    enum class GlideAngle {
        Direct,
        Sine36,
        Sine54,
        SlidingV3,
        SlidingV4,
        SlidingV5,
    }

    data class PullUpAngles(val pitch: Float, val yaw: Float, val extraYaw: Float = 0.0f)

    /**
     * 计算拉升时的最优俯仰/偏航角，使滑翔矢量贴近 Grim 烟花盒边界。
     */
    fun calculatePullUpAngles(player: Player, defaultPitch: Float, yaw: Float, mode: GlideAngle): PullUpAngles {
        return when (mode) {
            GlideAngle.Direct -> PullUpAngles(defaultPitch, yaw)
            GlideAngle.Sine36 -> PullUpAngles(-36.0f, yaw)
            GlideAngle.Sine54 -> PullUpAngles(-54.5f, yaw)
            GlideAngle.SlidingV3 -> calculateSlidingV3(yaw)
            GlideAngle.SlidingV4 -> calculateSlidingV4(yaw)
            GlideAngle.SlidingV5 -> calculateSlidingV5(player, yaw)
        }
    }

    fun calculateSlidingV3(yaw: Float): PullUpAngles {
        val m = horizontalMajor(yaw)
        val pitch = (-Math.toDegrees(acos((0.5 / m).coerceIn(-1.0, 1.0)))).toFloat()
        return PullUpAngles(pitch, yaw)
    }

    fun calculateSlidingV4(yaw: Float): PullUpAngles {
        val m = horizontalMajor(yaw)
        val cosPitch = if (ViaFabricPlusHooks.supportsDupRot) {
            (1.0 / m - 1.0).coerceIn(-1.0, 1.0)
        } else {
            (0.5 / m).coerceIn(-1.0, 1.0)
        }
        val pitch = (-Math.toDegrees(acos(cosPitch))).toFloat().coerceIn(-88.0f, 88.0f)
        return PullUpAngles(pitch, yaw)
    }

    fun calculateSlidingV5(player: Player, yaw: Float): PullUpAngles {
        if (!ViaFabricPlusHooks.supportsDupRot) {
            return calculateSlidingV3(yaw)
        }

        val lastVelocity = player.deltaMovement
        val requestSpeed = max(V5_EPSILON, MAX_SPEED)
        val anchorYaw = if (lastVelocity.horizontalDistanceSqr() > V5_EPSILON) {
            Math.toDegrees(atan2(-lastVelocity.x, lastVelocity.z))
        } else {
            yaw.toDouble()
        }

        val baseYaw = wrapPositiveYaw(yaw.toDouble())
        var bestYaw = baseYaw
        var bestExtraYaw = 0.0f
        var bestScore = Double.NEGATIVE_INFINITY

        for (index in 0 until V5_YAW_CANDIDATES) {
            val inputYaw = wrapPositiveYaw(anchorYaw + index)
            for (extraYaw in V5_EXTRA_YAWS) {
                val score = scoreV5Candidate(player, lastVelocity, inputYaw, extraYaw.toFloat(), V5_PITCH, requestSpeed)
                val yawDelta = absoluteYawDelta(inputYaw.toDouble(), baseYaw.toDouble())
                val bestYawDelta = absoluteYawDelta(bestYaw.toDouble(), baseYaw.toDouble())
                if (score > bestScore + V5_EPSILON ||
                    (abs(score - bestScore) <= V5_EPSILON &&
                        (yawDelta < bestYawDelta - V5_EPSILON ||
                            (abs(yawDelta - bestYawDelta) <= V5_EPSILON && extraYaw < bestExtraYaw)))
                ) {
                    bestYaw = inputYaw
                    bestExtraYaw = extraYaw.toFloat()
                    bestScore = score
                }
            }
        }
        return PullUpAngles(V5_PITCH, bestYaw, bestExtraYaw)
    }

    private fun scoreV5Candidate(
        player: Player,
        lastVelocity: Vec3,
        inputYaw: Float,
        extraYaw: Float,
        pitch: Float,
        requestSpeed: Double,
    ): Double {
        val currentLook = Vec3.directionFromRotation(pitch, inputYaw).normalize()
        val extraLook = Vec3.directionFromRotation(0.0f, extraYaw).normalize()
        val request = currentLook.scale(requestSpeed)
        val simulated = simulateElytra(player, lastVelocity, currentLook, pitch)

        val threshold = min(MAX_SPEED, request.length())
        val minX = componentMin(currentLook.x, extraLook.x, threshold)
        val maxX = componentMax(currentLook.x, extraLook.x, threshold)
        val minZ = componentMin(currentLook.z, extraLook.z, threshold)
        val maxZ = componentMax(currentLook.z, extraLook.z, threshold)

        val uMinX = simulated.x + min(0.0, minX - lastVelocity.x) + BOUNDARY_MARGIN
        val uMaxX = simulated.x + max(0.0, maxX - lastVelocity.x) - BOUNDARY_MARGIN
        val uMinZ = simulated.z + min(0.0, minZ - lastVelocity.z) + BOUNDARY_MARGIN
        val uMaxZ = simulated.z + max(0.0, maxZ - lastVelocity.z) - BOUNDARY_MARGIN

        return max(uMinX * uMinX, uMaxX * uMaxX) + max(uMinZ * uMinZ, uMaxZ * uMaxZ)
    }

    /**
     * 在 Grim 激活烟花的合法速度盒内约束目标速度向量。
     */
    fun constrainFaster(
        player: Player,
        desiredMotion: Vec3,
        previousMotion: Vec3?,
        yaw: Float,
        pitch: Float,
        lastYaw: Float,
        lastPitch: Float,
        extreme: Boolean,
        maxLength: Double,
    ): Vec3? {
        if (desiredMotion.lengthSqr() < EPSILON || previousMotion == null) return null

        val currentLook = Vec3.directionFromRotation(pitch, yaw).normalize()
        val lastLook = Vec3.directionFromRotation(lastPitch, lastYaw).normalize()
        val simulated = simulateElytra(player, previousMotion, currentLook, pitch)
        val threshold = min(MAX_SPEED, desiredMotion.length())

        val fwMinX = componentMin(currentLook.x, lastLook.x, threshold)
        val fwMinY = componentMin(currentLook.y, lastLook.y, threshold)
        val fwMinZ = componentMin(currentLook.z, lastLook.z, threshold)
        val fwMaxX = componentMax(currentLook.x, lastLook.x, threshold)
        val fwMaxY = componentMax(currentLook.y, lastLook.y, threshold)
        val fwMaxZ = componentMax(currentLook.z, lastLook.z, threshold)

        val minX = simulated.x + min(0.0, fwMinX - previousMotion.x) + BOUNDARY_MARGIN
        val minY = simulated.y + min(0.0, fwMinY - previousMotion.y) + BOUNDARY_MARGIN
        val minZ = simulated.z + min(0.0, fwMinZ - previousMotion.z) + BOUNDARY_MARGIN
        val maxX = simulated.x + max(0.0, fwMaxX - previousMotion.x) - BOUNDARY_MARGIN
        val maxY = simulated.y + max(0.0, fwMaxY - previousMotion.y) - BOUNDARY_MARGIN
        val maxZ = simulated.z + max(0.0, fwMaxZ - previousMotion.z) - BOUNDARY_MARGIN

        if (!validBounds(minX, maxX) || !validBounds(minY, maxY) || !validBounds(minZ, maxZ)) return null

        if (extreme) {
            return constrainExtreme(desiredMotion, minX, maxX, minY, maxY, minZ, maxZ, maxLength)
        }

        val scaleX = axisScale(desiredMotion.x, minX, maxX)
        val scaleZ = axisScale(desiredMotion.z, minZ, maxZ)
        if (!scaleX.isFinite() || !scaleZ.isFinite() || scaleX <= 0.0 || scaleZ <= 0.0) return null

        val result = Vec3(
            (desiredMotion.x * scaleX).coerceIn(minX, maxX),
            desiredMotion.y.coerceIn(minY, maxY),
            (desiredMotion.z * scaleZ).coerceIn(minZ, maxZ),
        )
        return result.takeIf(::isFinite)
    }

    private fun constrainExtreme(
        desiredMotion: Vec3,
        minX: Double,
        maxX: Double,
        minY: Double,
        maxY: Double,
        minZ: Double,
        maxZ: Double,
        maxLength: Double,
    ): Vec3? {
        val sx = axisScale(desiredMotion.x, minX, maxX)
        val sy = axisScale(desiredMotion.y, minY, maxY)
        val sz = axisScale(desiredMotion.z, minZ, maxZ)
        if (!sx.isFinite() || !sy.isFinite() || !sz.isFinite()) return null

        var maxScale = max(0.0, max(sx, max(sy, sz)))
        if (maxScale <= 0.0) return null

        val baseLen = desiredMotion.length()
        if (maxLength.isFinite() && maxLength > 0.0 && baseLen > EPSILON) {
            val scaledLen = baseLen * maxScale
            if (scaledLen > maxLength) {
                maxScale = maxLength / baseLen
            }
        }

        val clamped = Vec3(
            (desiredMotion.x * maxScale).coerceIn(minX, maxX),
            (desiredMotion.y * maxScale).coerceIn(minY, maxY),
            (desiredMotion.z * maxScale).coerceIn(minZ, maxZ),
        )
        return clamped.takeIf(::isFinite)
    }

    fun simulateElytra(player: Player, velocity: Vec3, look: Vec3, pitch: Float): Vec3 {
        val gravity = if (velocity.y <= 0.0 && player.hasEffect(MobEffects.SLOW_FALLING)) {
            min(player.gravity, 0.01)
        } else {
            player.gravity
        }
        return stepVanillaElytra(velocity, look, pitch, gravity)
    }

    /**
     * 精确复刻 26.4.1 `LivingEntity#updateFallFlyingMovement`。
     */
    fun stepVanillaElytra(velocity: Vec3, look: Vec3, pitch: Float, gravity: Double): Vec3 {
        var x = velocity.x
        var y = velocity.y
        var z = velocity.z
        val leanAngle = pitch * (Math.PI.toFloat() / 180.0f)
        val lookHorLen = sqrt(look.x * look.x + look.z * look.z)
        val moveHorLen = sqrt(x * x + z * z)
        val lift = Mth.square(cos(leanAngle.toDouble()))

        y += gravity * (-1.0 + lift * 0.75)
        if (y < 0.0 && lookHorLen > 0.0) {
            val convert = y * -0.1 * lift
            x += look.x * convert / lookHorLen
            y += convert
            z += look.z * convert / lookHorLen
        }
        if (leanAngle < 0.0f && lookHorLen > 0.0) {
            val convert = moveHorLen * -Mth.sin(leanAngle.toDouble()) * 0.04
            x -= look.x * convert / lookHorLen
            y += convert * 3.2
            z -= look.z * convert / lookHorLen
        }
        if (lookHorLen > 0.0) {
            x += (look.x / lookHorLen * moveHorLen - x) * 0.1
            z += (look.z / lookHorLen * moveHorLen - z) * 0.1
        }
        return Vec3(x * 0.99f, y * 0.98f, z * 0.99f)
    }

    fun applyFireworkBoost(velocity: Vec3, look: Vec3): Vec3 {
        return velocity.add(
            look.x * 0.1 + (look.x * 1.5 - velocity.x) * 0.5,
            look.y * 0.1 + (look.y * 1.5 - velocity.y) * 0.5,
            look.z * 0.1 + (look.z * 1.5 - velocity.z) * 0.5,
        )
    }

    private fun componentMin(current: Double, previous: Double, threshold: Double): Double =
        max(-threshold, (min(-ANTI_TICK_SKIP, current) + min(-ANTI_TICK_SKIP, previous)) * threshold)

    private fun componentMax(current: Double, previous: Double, threshold: Double): Double =
        min(threshold, (max(ANTI_TICK_SKIP, current) + max(ANTI_TICK_SKIP, previous)) * threshold)

    private fun axisScale(desired: Double, min: Double, max: Double): Double = when {
        desired > EPSILON -> max / desired
        desired < -EPSILON -> min / desired
        min <= 0.0 && max >= 0.0 -> 1.0
        else -> Double.NaN
    }

    private fun validBounds(min: Double, max: Double): Boolean =
        min.isFinite() && max.isFinite() && min <= max

    private fun horizontalMajor(yaw: Float): Double {
        val rad = Math.toRadians(yaw.toDouble())
        return max(abs(sin(rad)), abs(cos(rad)))
    }

    private fun wrapPositiveYaw(yaw: Double): Float {
        var wrapped = yaw % 360.0
        if (wrapped < 0.0) wrapped += 360.0
        return wrapped.toFloat()
    }

    private fun absoluteYawDelta(left: Double, right: Double): Double {
        val delta = ((left - right + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
        return abs(delta)
    }

    fun isFinite(vec: Vec3?): Boolean =
        vec != null && vec.x.isFinite() && vec.y.isFinite() && vec.z.isFinite()

    /**
     * 新版 Grim 离散烟花起速状态机。
     */
    class NewGrimTracker {
        private var world: Any? = null
        private var snapshotTick: Int = 0
        private var startVelocity: Vec3? = null

        fun capture(
            world: Any?,
            tick: Int,
            clientVelocity: Vec3,
            packetYaw: Float,
            packetPitch: Float,
            rockets: Int,
        ): Boolean {
            if (world == null || !isFinite(clientVelocity) || !packetYaw.isFinite() || !packetPitch.isFinite()) {
                reset()
                return false
            }
            if (this.world === world && startVelocity != null && snapshotTick == tick) {
                return false
            }
            val boosted = computeStartVelocity(clientVelocity, packetYaw, packetPitch, rockets)
            if (boosted == null) {
                reset()
                return false
            }
            this.world = world
            this.snapshotTick = tick
            this.startVelocity = boosted
            return true
        }

        fun motion(
            world: Any?,
            tick: Int,
            yaw: Float,
            pitch: Float,
            gravity: Double,
            slowFalling: Boolean,
        ): Vec3? {
            val base = startVelocity ?: return null
            val age = tick.toLong() - snapshotTick.toLong()
            if (this.world !== world || age < 0L || age > 1L) return null
            val effGravity = if (base.y <= 0.0 && slowFalling) min(gravity, 0.01) else gravity
            val look = Vec3.directionFromRotation(pitch, yaw)
            val result = stepVanillaElytra(base, look, pitch, effGravity)
            return result.takeIf(::isFinite)
        }

        fun reset() {
            world = null
            snapshotTick = 0
            startVelocity = null
        }

        companion object {
            fun computeStartVelocity(velocity: Vec3, yaw: Float, pitch: Float, rockets: Int): Vec3? {
                if (!isFinite(velocity) || !yaw.isFinite() || !pitch.isFinite()) return null
                val look = Vec3.directionFromRotation(pitch, yaw)
                var current = velocity
                val count = rockets.coerceIn(0, MAX_NEW_GRIM_FIREWORKS)
                repeat(count) {
                    current = applyFireworkBoost(current, look)
                }
                return current.takeIf(::isFinite)
            }
        }
    }
}
