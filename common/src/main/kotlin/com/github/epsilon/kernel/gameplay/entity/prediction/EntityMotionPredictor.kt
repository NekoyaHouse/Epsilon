package com.github.epsilon.kernel.gameplay.entity.prediction

import net.minecraft.core.component.DataComponents
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.acos
import kotlin.math.max
import kotlin.math.min

/** 目标相对观察者的实时运动行为分类。 */
enum class TargetMotionState {
    AFK,
    SLOW_SPEED,
    TOWARDS,
    ESCAPING,
    CIRCLING
}

/** 位置预判算法模式。 */
enum class MotionPredictionMode {
    NONE,
    LINEAR_REGRESSION,
    NV_EMA
}

data class MotionSample(val position: Vec3, val tick: Int)

/**
 * 单个实体的服务端同步轨迹追踪器。
 *
 * 直接记录未插值的服务端同步位置历史，按同步间隔线性重采样后提供：
 * - NV 风格指数移动平均速度（EMA, α = 0.5）与线性回归外推
 * - 甲飞/鞘翅空中飞行状态持续识别
 * - 相对观察者的运动行为分类（AFK / SLOW_SPEED / TOWARDS / ESCAPING / CIRCLING）
 * - 持矛迎面穿刺威胁射线检测
 */
class EntityMotionTrack(private val maxHistory: Int = 80) {
    private val samples = ArrayDeque<MotionSample>()
    private var lastGlideTick = Int.MIN_VALUE / 2
    private var lastPosition: Vec3? = null
    private var lastUpdateTick = 0
    private var rawVelocity = Vec3.ZERO

    val lastTick: Int get() = lastUpdateTick

    fun syncedPosition(fallback: Vec3): Vec3 = lastPosition ?: fallback

    fun blankTicks(currentTick: Int): Int =
        if (samples.isEmpty()) 0 else (currentTick - samples.last().tick).coerceAtLeast(0)

    fun update(entity: LivingEntity, currentTick: Int) {
        val sync = entity.interpolation.target()
        val pos = sync?.position() ?: entity.position()
        val previous = lastPosition
        val elapsed = currentTick - lastUpdateTick
        if (pos != previous) {
            val delta = if (previous != null && elapsed in 1..5) {
                pos.subtract(previous).scale(1.0 / elapsed)
            } else {
                entity.position().subtract(entity.xOld, entity.yOld, entity.zOld)
            }
            rawVelocity = if (delta.lengthSqr() > MAX_VALID_SPEED_SQR) Vec3.ZERO else delta
            lastPosition = pos
            lastUpdateTick = currentTick
            appendSample(MotionSample(pos, currentTick))
        } else if (elapsed > STALE_VELOCITY_TICKS) {
            rawVelocity = Vec3.ZERO
        }

        val airborneFlight = entity.isFallFlying ||
                (!entity.onGround() && !entity.isInLiquid && !entity.onClimbable() &&
                        (rawVelocity.lengthSqr() > AIRBORNE_SPEED_SQR || rawVelocity.y > AIRBORNE_RISE_SPEED))
        if (airborneFlight) lastGlideTick = currentTick
    }

    fun isAirborneFlying(entity: LivingEntity, currentTick: Int): Boolean {
        if (entity.isFallFlying) return true
        if (entity.onGround() || entity.isInLiquid || entity.onClimbable()) return false
        return currentTick - lastGlideTick <= FAKE_FLY_GRACE_TICKS ||
                rawVelocity.lengthSqr() > AIRBORNE_SPEED_SQR ||
                rawVelocity.y > AIRBORNE_RISE_SPEED
    }

    /**
     * 对窗口内历史同步点线性重采样为逐刻位置后，按 α = 0.5 计算指数移动平均速度（NVPredictor）。
     * 越新的位移权重越高，既能压平 3 刻同步包抖动，又能在目标急转时迅速响应。
     */
    fun emaVelocity(currentTick: Int, windowTicks: Int = 8): Vec3 {
        if (samples.size < 2 || currentTick - lastUpdateTick > STALE_VELOCITY_TICKS) return Vec3.ZERO
        val history = resample(currentTick, windowTicks) ?: return rawVelocity
        if (history.size < 2) return rawVelocity
        var ema = history[1].subtract(history[0])
        if (ema.lengthSqr() > MAX_VALID_SPEED_SQR) ema = Vec3.ZERO
        for (i in 2 until history.size) {
            val step = history[i].subtract(history[i - 1])
            if (step.lengthSqr() > MAX_VALID_SPEED_SQR) continue
            ema = ema.add(step).scale(0.5)
        }
        return if (ema.lengthSqr() > MAX_VALID_SPEED_SQR) Vec3.ZERO else ema
    }

    /**
     * 预测目标在 [ticksLater] 刻后的位置。
     * 自动补足距最近一次同步包的空白刻数，避免因 3 刻同步周期造成滞后。
     */
    fun predict(
        currentTick: Int,
        ticksLater: Double,
        fallback: Vec3,
        mode: MotionPredictionMode = MotionPredictionMode.NV_EMA,
        windowTicks: Int = 8,
        includeBlankTicks: Boolean = true,
    ): Vec3 {
        val base = syncedPosition(fallback)
        if (mode == MotionPredictionMode.NONE || ticksLater <= 0.0 || samples.size < 2) return base
        val blank = if (includeBlankTicks) blankTicks(currentTick).coerceAtMost(MAX_BLANK_TICKS) else 0
        if (currentTick - lastUpdateTick > STALE_VELOCITY_TICKS) return base
        val futureSteps = ticksLater + blank
        return when (mode) {
            MotionPredictionMode.NONE -> base
            MotionPredictionMode.NV_EMA -> base.add(emaVelocity(currentTick, windowTicks).scale(futureSteps))
            MotionPredictionMode.LINEAR_REGRESSION -> {
                val history = resample(currentTick, windowTicks) ?: return base
                linearPredict(history, futureSteps)
            }
        }
    }

    /** 基于最近 3 个同步点判别目标相对观察者的运动行为。 */
    fun classifyAction(observerPos: Vec3, currentTick: Int, onGround: Boolean): TargetMotionState {
        if (onGround) return TargetMotionState.SLOW_SPEED
        if (samples.size < 2) return TargetMotionState.CIRCLING
        val count = min(3, samples.size)
        val start = samples.size - count
        val oldest = samples[start]
        if (currentTick - oldest.tick > AFK_WINDOW_TICKS) return TargetMotionState.AFK

        val pos0 = samples[start].position
        val pos1 = samples[start + 1].position
        if (count == 2) {
            val dist01 = pos0.distanceTo(pos1)
            return when {
                dist01 < 1e-6 -> TargetMotionState.AFK
                dist01 < SLOW_STEP_THRESHOLD -> TargetMotionState.SLOW_SPEED
                else -> {
                    val dir = pos1.subtract(pos0).normalize()
                    val toObserver = observerPos.subtract(pos1)
                    if (toObserver.lengthSqr() < 1e-6 || dir.dot(toObserver.normalize()) > 0.0) {
                        TargetMotionState.TOWARDS
                    } else {
                        TargetMotionState.ESCAPING
                    }
                }
            }
        }

        val pos2 = samples[start + 2].position
        val dist01 = pos0.distanceTo(pos1)
        val dist12 = pos1.distanceTo(pos2)
        if (dist01 < 1e-6 && dist12 < 1e-6) return TargetMotionState.AFK
        if (dist01 < SLOW_STEP_THRESHOLD && dist12 < SLOW_STEP_THRESHOLD) return TargetMotionState.SLOW_SPEED

        val ab = pos1.subtract(pos0)
        val bc = pos2.subtract(pos1)
        val mag = ab.length() * bc.length()
        if (mag < 1e-8) return TargetMotionState.SLOW_SPEED
        val angleDeg = Math.toDegrees(acos((ab.dot(bc) / mag).coerceIn(-1.0, 1.0)))
        if (angleDeg >= CIRCLING_ANGLE_DEG) return TargetMotionState.CIRCLING

        val toObserver = observerPos.subtract(pos2)
        if (toObserver.lengthSqr() < 1e-6) return TargetMotionState.TOWARDS
        return if (bc.normalize().dot(toObserver.normalize()) > 0.0) {
            TargetMotionState.TOWARDS
        } else {
            TargetMotionState.ESCAPING
        }
    }

    /** 预测持矛目标在未来若干刻内的穿刺射线是否可能穿过己方碰撞箱。 */
    fun isThreateningWithSpear(
        target: LivingEntity,
        observerBox: AABB,
        currentTick: Int,
        rayLength: Double = 12.0,
    ): Boolean {
        val holdingSpear = target.isUsingItem && target.useItem.has(DataComponents.KINETIC_WEAPON)
        if (!holdingSpear) return false
        val origin = syncedPosition(target.position())
        val predicted = predict(currentTick, 2.0, origin, MotionPredictionMode.NV_EMA, windowTicks = 8)
        val delta = predicted.subtract(origin)
        if (delta.lengthSqr() < 0.04) return false
        val eyeHeight = target.eyeHeight.toDouble()
        val originEye = origin.add(0.0, eyeHeight, 0.0)
        val predictedEye = predicted.add(0.0, eyeHeight, 0.0)
        val extended = predictedEye.add(delta.normalize().scale(rayLength))
        val expanded = observerBox.inflate(0.45)
        return expanded.clip(originEye, predictedEye).isPresent || expanded.clip(predictedEye, extended).isPresent
    }

    private fun appendSample(sample: MotionSample) {
        val tail = samples.lastOrNull()
        if (tail != null && tail.tick == sample.tick) {
            samples[samples.lastIndex] = sample
        } else {
            samples.addLast(sample)
            while (samples.size > maxHistory) samples.removeFirst()
        }
    }

    private fun resample(currentTick: Int, windowTicks: Int): Array<Vec3>? {
        val windowStart = currentTick - windowTicks
        val window = ArrayList<MotionSample>(windowTicks + 2)
        var previousBefore: MotionSample? = null
        for (sample in samples) {
            if (sample.tick >= windowStart) {
                if (window.isEmpty() && previousBefore != null) window.add(previousBefore)
                window.add(sample)
            } else {
                previousBefore = sample
            }
        }
        if (window.size < 2) return null
        val firstTick = max(windowStart, window.first().tick)
        val lastTick = window.last().tick
        val span = lastTick - firstTick + 1
        if (span < 2) return null

        val result = Array(span) { Vec3.ZERO }
        var cursor = 0
        for (i in 0 until span) {
            val tick = firstTick + i
            while (cursor + 1 < window.size && window[cursor + 1].tick <= tick) {
                cursor++
            }
            val a = window[cursor]
            if (a.tick == tick || cursor + 1 >= window.size) {
                result[i] = a.position
            } else {
                val b = window[cursor + 1]
                val ratio = (tick - a.tick).toDouble() / (b.tick - a.tick).toDouble()
                result[i] = a.position.lerp(b.position, ratio)
            }
        }
        return result
    }

    private fun linearPredict(history: Array<Vec3>, futureSteps: Double): Vec3 {
        val n = history.size
        if (n < 2) return history.last()
        var sumT = 0.0
        var sumT2 = 0.0
        var sumX = 0.0
        var sumY = 0.0
        var sumZ = 0.0
        var sumTX = 0.0
        var sumTY = 0.0
        var sumTZ = 0.0
        for (i in 0 until n) {
            val t = (i - (n - 1)).toDouble()
            val p = history[i]
            sumT += t
            sumT2 += t * t
            sumX += p.x
            sumY += p.y
            sumZ += p.z
            sumTX += t * p.x
            sumTY += t * p.y
            sumTZ += t * p.z
        }
        val denom = n * sumT2 - sumT * sumT
        if (denom < 1e-9) return history.last()
        val slopeX = (n * sumTX - sumT * sumX) / denom
        val slopeY = (n * sumTY - sumT * sumY) / denom
        val slopeZ = (n * sumTZ - sumT * sumZ) / denom
        val interceptX = (sumX - slopeX * sumT) / n
        val interceptY = (sumY - slopeY * sumT) / n
        val interceptZ = (sumZ - slopeZ * sumT) / n
        return Vec3(
            interceptX + slopeX * futureSteps,
            interceptY + slopeY * futureSteps,
            interceptZ + slopeZ * futureSteps,
        )
    }

    private companion object {
        const val MAX_VALID_SPEED_SQR = 16.0
        const val STALE_VELOCITY_TICKS = 5
        const val MAX_BLANK_TICKS = 3
        const val FAKE_FLY_GRACE_TICKS = 24
        const val AIRBORNE_SPEED_SQR = 0.25
        const val AIRBORNE_RISE_SPEED = 0.25
        const val AFK_WINDOW_TICKS = 20
        const val SLOW_STEP_THRESHOLD = 0.75
        const val CIRCLING_ANGLE_DEG = 60.0
    }
}
