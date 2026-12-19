package com.github.epsilon.kernel.gameplay.entity

import net.minecraft.util.Mth
import net.minecraft.world.entity.EntityDimensions
import net.minecraft.world.phys.Vec3
import kotlin.math.*

/**
 * 所有时间均以服务端创建珍珠为第 0 刻。轨迹下标是已完成的物理 tick 数，
 * 与客户端何时开始跟踪这个实体无关。风弹后加入 EntityTickList，珍珠先移动。
 */
internal object WindChargePearlPredictor {
    private const val POWER = 1.5
    private val pearlDimensions = EntityDimensions.scalable(0.25f, 0.25f)

    /** ServerGamePacketListenerImpl 按连续上报的坐标差更新 knownMovement。 */
    class Movement {
        var feet: Vec3? = null
            private set
        var inherited = Vec3.ZERO
            private set
        private var receivedMove = false

        fun reset(position: Vec3? = null) {
            feet = position
            inherited = Vec3.ZERO
            receivedMove = false
        }

        fun move(position: Vec3?, onGround: Boolean) {
            val previous = feet
            if (position != null) feet = position
            val delta = if (position != null && previous != null) position.subtract(previous) else Vec3.ZERO
            inherited = if (onGround) Vec3(delta.x, 0.0, delta.z) else delta
            receivedMove = true
        }

        fun endTick() {
            if (!receivedMove) inherited = Vec3.ZERO
            receivedMove = false
        }

        /** Prefer the latest reported position delta for future launch points, then fall back to local velocity. */
        fun projectionMovement(localVelocity: Vec3): Vec3 =
            if (inherited.lengthSqr() > 1.0e-5) inherited else localVelocity
    }

    /**
     * 两次使用物品走同一上行链路，固定的单程延迟会抵消。仅补偿两次上行延迟之差。
     * 平稳时优先用游戏 tick，客户端卡顿或追帧超过一刻时改用实际发包间隔。
     */
    class FlightClock(private val tickMillis: Double, private val initialPing: Int) {
        val expectedSpawnTick = ceil(initialPing / tickMillis).toInt()
        private var correction = 0

        fun age(clientTicks: Int, elapsedMillis: Double, ping: Int, syncedTick: Int? = null): Int {
            val nominal = clientTicks * maxOf(50.0, tickMillis)
            val elapsed = if (abs(elapsedMillis - nominal) >= tickMillis) elapsedMillis else nominal
            val change = if (initialPing > 0 && ping > 0) (ping - initialPing) * 0.5 else 0.0
            val estimate = ((elapsed + change) / tickMillis).roundToInt()
            if (syncedTick != null && syncedTick > 0) {
                // 位置同步是独立的服务端时间样本。下行至本机再上行至服务端共约一个 RTT。
                // 保留一刻的收包相位容差，避免把每次收包都当成漂移。
                val observed = syncedTick + (ping / tickMillis).roundToInt()
                if (abs(observed - estimate - correction) > 1) correction = observed - estimate
            }
            return (estimate + correction).coerceAtLeast(0)
        }
    }

    /**
     * movement 是用于预测玩家后续位置的位移，inheritedVelocity 是服务端在投掷瞬间实际加入弹体的已知位移。
     * 二者分开处理，因为移动包和使用物品包的发送顺序可能使投掷瞬间的服务端继承量为零。
     */
    data class Launch(
        val eye: Vec3,
        val movement: Vec3,
        val inheritedVelocity: Vec3 = movement,
    ) {
        val pearlOrigin: Vec3 get() = eye.add(0.0, -0.1f.toDouble(), 0.0)

        /** Predict a later player firing point while keeping projectile velocity inheritance at zero. */
        fun afterPlayerMove(displacement: Vec3) = Launch(eye.add(displacement), displacement, Vec3.ZERO)

        /** 按原版发射方向计算，归一化并乘发射速度后，再加入独立建模的初速继承量。 */
        fun velocity(yaw: Float, pitch: Float): Vec3 {
            val y = (Mth.wrapDegrees(yaw) * Mth.DEG_TO_RAD).toDouble()
            val x = (pitch * Mth.DEG_TO_RAD).toDouble()
            val cosPitch = Mth.cos(x)
            return Vec3(
                (-Mth.sin(y) * cosPitch).toDouble(),
                -Mth.sin(x).toDouble(),
                (Mth.cos(y) * cosPitch).toDouble()
            ).normalize().scale(POWER).add(inheritedVelocity)
        }
    }

    data class PearlState(val pos: Vec3, val vel: Vec3, val spreadScale: Double)

    /** 只接受能唯一匹配轨迹的服务端坐标。位置与出生速度均存在网络量化误差。 */
    fun syncedTick(states: List<PearlState>, position: Vec3): Int? =
        states.indices.singleOrNull { states[it].pos.distanceToSqr(position) < 0.05 * 0.05 }

    data class Plan(
        val throwDelay: Int,
        val interceptTick: Int,
        val aimYaw: Float,
        val aimPitch: Float,
        val distance: Double,
    )

    /** Per-search counters used by WindPearl's debug log to identify where plans are rejected. */
    class SearchDiagnostics {
        var interceptSegments = 0
            internal set
        var launchTimes = 0
            internal set
        var reachSphereRejects = 0
            internal set
        var aimCandidates = 0
            internal set
        var windBoxRejects = 0
            internal set
        var earlierHitRejects = 0
            internal set
        var worldRejects = 0
            internal set
        var worldPasses = 0
            internal set
        var earlyWorldHits = 0
            internal set
        var worldAimMisses = 0
            internal set
        var worldObstructions = 0
            internal set
        var worldHeightRejects = 0
            internal set
        var otherWorldRejects = 0
            internal set

        internal fun reset() {
            interceptSegments = 0
            launchTimes = 0
            reachSphereRejects = 0
            aimCandidates = 0
            windBoxRejects = 0
            earlierHitRejects = 0
            worldRejects = 0
            worldPasses = 0
            earlyWorldHits = 0
            worldAimMisses = 0
            worldObstructions = 0
            worldHeightRejects = 0
            otherWorldRejects = 0
        }

        internal fun recordWorldFailure(failure: ReachFailure?) {
            when (failure) {
                ReachFailure.EARLIER_PEARL_COLLISION -> earlyWorldHits++
                ReachFailure.AIM_MISSED_PEARL -> worldAimMisses++
                ReachFailure.WORLD_OBSTRUCTION -> worldObstructions++
                ReachFailure.ABOVE_BUILD_LIMIT -> worldHeightRejects++
                else -> otherWorldRejects++
            }
        }

        override fun toString() =
            "segments=$interceptSegments launches=$launchTimes reach=$reachSphereRejects aims=$aimCandidates " +
                    "box=$windBoxRejects earlier=$earlierHitRejects world=$worldRejects clear=$worldPasses " +
                    "worldEarly=$earlyWorldHits worldMiss=$worldAimMisses worldBlocked=$worldObstructions " +
                    "worldHigh=$worldHeightRejects worldOther=$otherWorldRejects"
    }

    /**
     * ThrowableProjectile 先施加重力再乘 float 惯性，最后移动。入水状态和水流在位移后更新，
     * 出生时还没有执行过 Entity.baseTick。world 为空表示无遮挡的空气环境。
     */
    fun simulatePearl(
        start: Vec3,
        initialVelocity: Vec3,
        maxTicks: Int,
        world: WindPearlWorld? = null
    ): List<PearlState> {
        val states = ArrayList<PearlState>(maxTicks + 1)
        var pos = start
        var velocity = initialVelocity
        var inWater = false
        var decay = 1.0
        var spreadScale = 0.0
        states.add(PearlState(pos, velocity, spreadScale))
        if (world != null) velocity = world.applyBubbles(pos, pos, velocity)
        for (tick in 1..maxTicks) {
            val drag = if (inWater) 0.8f.toDouble() else 0.99f.toDouble()
            velocity = velocity.add(0.0, -0.03, 0.0).scale(drag)
            decay *= drag
            spreadScale += decay
            val target = pos.add(velocity)
            val hit = world?.clip(pos, target, tick, wind = false)
            val next = hit ?: target
            if (world != null && hit == null) {
                velocity = world.applyBubbles(pos, next, velocity)
                val water = world.waterImpulse(next, wind = false)
                inWater = water != null
                if (water != null) velocity = velocity.add(water)
            }
            states.add(PearlState(next, velocity, spreadScale))
            if (hit != null) break
            pos = next
        }
        return states
    }

    /** ProjectileUtil.computeMargin uses the wind charge's own tickCount. */
    fun margin(windAge: Int) = ((windAge - 2) / 20.0f).coerceIn(0f, 0.3f).toDouble()

    /** WindCharge ticks after the already-existing pearl, so it tests the pearl's new position. */
    fun windHitPosition(windFrom: Vec3, windTo: Vec3, windAge: Int, pearlPosition: Vec3): Vec3? {
        val hitMargin = margin(windAge).toFloat().toDouble()
        return pearlDimensions.makeBoundingBox(pearlPosition).inflate(hitMargin).clip(windFrom, windTo).orElse(null)
    }

    /** Candidate points inside the pearl box that the wind can cross during this tick's movement. */
    internal fun candidateAimPoints(
        pearlPosition: Vec3,
        origin: Vec3,
        windAge: Int,
        minRadius: Double,
        maxRadius: Double,
    ): List<Vec3> {
        if (minRadius > maxRadius || maxRadius < 0.0) return emptyList()

        val box = pearlDimensions.makeBoundingBox(pearlPosition).inflate(margin(windAge).toFloat().toDouble())
        val center = Vec3(
            (box.minX + box.maxX) * 0.5,
            (box.minY + box.maxY) * 0.5,
            (box.minZ + box.maxZ) * 0.5,
        )
        val closest = Vec3(
            origin.x.coerceIn(box.minX, box.maxX),
            origin.y.coerceIn(box.minY, box.maxY),
            origin.z.coerceIn(box.minZ, box.maxZ),
        )
        val farthest = Vec3(
            if (abs(origin.x - box.minX) > abs(origin.x - box.maxX)) box.minX else box.maxX,
            if (abs(origin.y - box.minY) > abs(origin.y - box.maxY)) box.minY else box.maxY,
            if (abs(origin.z - box.minZ) > abs(origin.z - box.maxZ)) box.minZ else box.maxZ,
        )
        val points = ArrayList<Vec3>(12)
        fun add(point: Vec3) {
            val radius = point.distanceTo(origin)
            if (radius < minRadius - 1.0e-7 || radius > maxRadius + 1.0e-7) return
            if (points.none { it.distanceToSqr(point) < 1.0e-10 }) points.add(point)
        }

        add(center)
        add(closest)
        add(farthest)

        val faceCenters = arrayOf(
            Vec3(box.minX, center.y, center.z), Vec3(box.maxX, center.y, center.z),
            Vec3(center.x, box.minY, center.z), Vec3(center.x, box.maxY, center.z),
            Vec3(center.x, center.y, box.minZ), Vec3(center.x, center.y, box.maxZ),
        )
        faceCenters.forEach(::add)

        val centerRadius = center.distanceTo(origin)
        val shellInset = minOf(0.01, (maxRadius - minRadius) * 0.01)
        if (centerRadius < minRadius && farthest.distanceTo(origin) >= minRadius) {
            val targetRadius = minOf(maxRadius, minRadius + shellInset)
            add(pointAtRadius(center, farthest, origin, targetRadius, increasing = true))
        } else if (centerRadius > maxRadius && closest.distanceTo(origin) <= maxRadius) {
            val targetRadius = maxOf(minRadius, maxRadius - shellInset)
            add(pointAtRadius(center, closest, origin, targetRadius, increasing = false))
        }

        return points.sortedBy { it.distanceToSqr(center) }
    }

    private fun pointAtRadius(start: Vec3, end: Vec3, origin: Vec3, radius: Double, increasing: Boolean): Vec3 {
        var low = 0.0
        var high = 1.0
        repeat(32) {
            val fraction = (low + high) * 0.5
            val candidate = start.lerp(end, fraction)
            val distance = candidate.distanceTo(origin)
            if ((increasing && distance < radius) || (!increasing && distance > radius)) low = fraction else high =
                fraction
        }
        return start.lerp(end, (low + high) * 0.5)
    }

    /**
     * 搜索每个可出手时刻，让风弹本刻的移动线段穿过珍珠更新后的实体碰撞箱。
     * 候选点限制在该碰撞箱与风弹逐刻可达距离壳层的交集内，再按原版首个命中刻复核。
     */
    fun findBestPlan(
        states: List<PearlState>,
        firstDelay: Int,
        launchAt: (Int) -> Launch,
        targetDistance: Double,
        knownPearl: Boolean,
        expectedSpawnTick: Int,
        world: WindPearlWorld? = null,
        preflight: Boolean = false,
        delayPenaltyPerTick: Double = 0.0,
        preferEarliestLaunch: Boolean = false,
        robustnessPenalty: Double = 3.0,
        diagnostics: SearchDiagnostics? = null,
    ): Plan? {
        val last = states.lastIndex
        if (firstDelay < 1 || firstDelay + 2 > last) return null
        diagnostics?.reset()
        val origin = states.first().pos
        val distances = DoubleArray(last + 1) { tick ->
            val p = states[maxOf(0, tick - 1)].pos // ThrownEnderpearl.onHit 使用 oldPosition()
            hypot(p.x - origin.x, p.z - origin.z)
        }
        val acceptableImmediateError = maxOf(3.0, targetDistance * 0.1)
        fun search(firstLaunch: Int, lastLaunch: Int): Plan? {
            if (firstLaunch + 2 > last || firstLaunch > lastLaunch) return null
            var best: Plan? = null
            var bestCost = Double.POSITIVE_INFINITY
            var immediate: Plan? = null
            var immediateCost = Double.POSITIVE_INFINITY

            for (tick in (firstLaunch + 2..last).sortedBy { abs(distances[it] - targetDistance) }) {
                val error = abs(distances[tick] - targetDistance)
                if (preferEarliestLaunch && error > acceptableImmediateError) {
                    if (immediate != null || error >= bestCost) break
                } else if (!preferEarliestLaunch && error >= bestCost) {
                    break
                }
                diagnostics?.let { it.interceptSegments++ }
                val pearlPosition = states[tick].pos

                for (delay in firstLaunch..minOf(tick - 2, lastLaunch)) {
                    diagnostics?.let { it.launchTimes++ }
                    val launch = launchAt(delay)
                    val windAge = tick - delay
                    val steps = (windAge - 1).toDouble()
                    val aimOrigin = launch.eye.add(launch.inheritedVelocity.scale(steps + 0.5))
                    val aimPoints = candidateAimPoints(
                        pearlPosition, aimOrigin, windAge, POWER * steps, POWER * windAge
                    )
                    if (aimPoints.isEmpty()) {
                        diagnostics?.let { it.reachSphereRejects++ }
                        continue
                    }

                    for (point in aimPoints) {
                        diagnostics?.let { it.aimCandidates++ }
                        val dir = point.subtract(aimOrigin)
                        val yaw = Math.toDegrees(atan2(-dir.x, dir.z)).toFloat()
                        val pitch = Math.toDegrees(-atan2(dir.y, dir.horizontalDistance())).toFloat()
                        val velocity = launch.velocity(yaw, pitch)
                        val windFrom = launch.eye.add(velocity.scale(steps))
                        val windTo = windFrom.add(velocity)
                        if (windHitPosition(windFrom, windTo, windAge, pearlPosition) == null) {
                            diagnostics?.let { it.windBoxRejects++ }
                            continue
                        }
                        if (firstHit(states, delay, launch.eye, velocity, tick) != tick) {
                            diagnostics?.let { it.earlierHitRejects++ }
                            continue
                        }
                        if (world != null) {
                            val reach = world.inspectReach(states, delay, launch.eye, velocity, tick)
                            if (!reach.reached) {
                                diagnostics?.let {
                                    it.worldRejects++
                                    it.recordWorldFailure(reach.failure)
                                }
                                continue
                            }
                        }

                        val expectObservation =
                            knownPearl || (firstDelay < expectedSpawnTick && delay >= expectedSpawnTick)
                        val quality = if (preflight) 1.0 else robustness(
                            states,
                            delay,
                            launch.eye,
                            velocity,
                            tick,
                            expectObservation
                        )
                        diagnostics?.let { it.worldPasses++ }
                        // Moving shots favor a launch that can be executed now over a more fragile forecast.
                        val waitCost = (delay - firstDelay) * delayPenaltyPerTick
                        val cost = error + (1.0 - quality) * robustnessPenalty + waitCost
                        if (preferEarliestLaunch && delay == firstDelay && cost < immediateCost) {
                            immediateCost = cost
                            immediate = Plan(delay, tick, yaw, pitch, distances[tick])
                        }
                        if (cost >= bestCost) continue
                        bestCost = cost
                        best = Plan(delay, tick, yaw, pitch, distances[tick])
                        if (preflight) return best
                    }
                }
            }
            return if (preferEarliestLaunch && immediate != null &&
                abs(immediate.distance - targetDistance) <= acceptableImmediateError
            ) immediate else best
        }

        // While moving, favor an executable current shot when it still meets the requested teleport
        // distance. This avoids waiting on a fragile forecast without sacrificing too much range.
        return search(firstDelay, last - 2)
    }

    /** 每刻先推进珍珠，再让风弹沿本刻移动线段检测珍珠的新位置。 */
    fun firstHit(states: List<PearlState>, delay: Int, eye: Vec3, velocity: Vec3, last: Int): Int? {
        var wind = eye
        for (tick in delay + 1..last) {
            val nextWind = wind.add(velocity)
            if (windHitPosition(wind, nextWind, tick - delay, states[tick].pos) != null) return tick
            wind = nextWind
        }
        return null
    }

    // 同一发投掷物只在出生时抽取一次三角分布散布。固定分层样本使每刻重算结果稳定。
    private val spread = Array(48) { i ->
        fun axis(stride: Int): Double {
            val p = ((i * stride % 48) + 0.5) / 48.0
            val triangle = if (p < 0.5) sqrt(2 * p) - 1 else 1 - sqrt(2 - 2 * p)
            return triangle * 0.0172275 * POWER
        }
        Vec3(axis(1), axis(13), axis(19))
    }

    /** 用命中点附近几刻的实际箱体交会给方案排序，同时考虑发包前后错开一刻的情况。 */
    private fun robustness(
        states: List<PearlState>, delay: Int, eye: Vec3, velocity: Vec3, hit: Int, knownPearl: Boolean
    ): Double {
        var score = 0.0
        for (i in spread.indices) {
            val windVelocity = velocity.add(spread[i])
            val pearlNoise = if (knownPearl) Vec3.ZERO else spread[(i * 7 + 11) % spread.size]
            for (jitter in -1..1) {
                val start = delay + jitter
                for (tick in maxOf(start + 1, hit - 2)..minOf(hit + 2, states.lastIndex)) {
                    val b = states[tick]
                    val windFrom = eye.add(windVelocity.scale((tick - 1 - start).toDouble()))
                    val windTo = windFrom.add(windVelocity)
                    val pearlPosition = if (knownPearl) b.pos else b.pos.add(pearlNoise.scale(b.spreadScale))
                    if (windHitPosition(windFrom, windTo, tick - start, pearlPosition) != null) {
                        score += if (jitter == 0) 0.8 else 0.1
                        break
                    }
                }
            }
        }
        return score / spread.size
    }
}
