package com.github.epsilon.kernel.gameplay.entity

import com.github.epsilon.kernel.gameplay.entity.WindChargePearlPredictor.FlightClock
import com.github.epsilon.kernel.gameplay.entity.WindChargePearlPredictor.Launch
import com.github.epsilon.kernel.gameplay.entity.WindChargePearlPredictor.Movement
import com.github.epsilon.kernel.gameplay.entity.WindChargePearlPredictor.candidateAimPoints
import com.github.epsilon.kernel.gameplay.entity.WindChargePearlPredictor.firstHit
import com.github.epsilon.kernel.gameplay.entity.WindChargePearlPredictor.findBestPlan
import com.github.epsilon.kernel.gameplay.entity.WindChargePearlPredictor.simulatePearl
import io.netty.buffer.Unpooled
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WindChargePearlPredictorTest {
    private val eye = Vec3(172.0, 80.62, -603.0)

    @Test
    fun inheritsReportedDisplacementOnlyOnceAndClearsItWhenStopped() {
        val tracker = Movement()
        tracker.reset(Vec3.ZERO)
        tracker.move(Vec3(0.25, 0.5, -0.125), onGround = true)
        tracker.endTick()
        assertEquals(Vec3(0.25, 0.0, -0.125), tracker.inherited)
        tracker.move(Vec3(0.5, 0.875, 0.125), onGround = false)
        tracker.endTick()
        assertEquals(Vec3(0.25, 0.375, 0.25), tracker.inherited)
        tracker.endTick()
        assertEquals(Vec3.ZERO, tracker.inherited)
        tracker.move(Vec3(0.5, 1.0, 0.25), onGround = false)
        tracker.move(null, onGround = false)
        tracker.endTick()
        assertEquals(Vec3.ZERO, tracker.inherited)
        assertEquals(Vec3(0.5, 1.0, 0.25), tracker.feet)
    }

    @Test
    fun futureLaunchProjectionUsesReportedMovementBeforeLocalVelocity() {
        val tracker = Movement()
        val reported = Vec3(0.28, 0.0, 0.02)
        val localVelocity = Vec3(0.15, 0.0, 0.01)
        tracker.reset(Vec3.ZERO)
        tracker.move(reported, onGround = true)

        assertEquals(reported, tracker.projectionMovement(localVelocity))

        tracker.endTick()
        tracker.endTick()
        assertEquals(localVelocity, tracker.projectionMovement(localVelocity))
    }

    @Test
    fun accountsForPingChangesAndClientStallsWithoutAddingTheRoundTripTwice() {
        val clock = FlightClock(50.0, 180)
        assertEquals(4, clock.expectedSpawnTick)
        assertEquals(4, clock.age(4, 202.0, 180))
        assertEquals(5, clock.age(4, 202.0, 280))
        assertEquals(3, clock.age(4, 202.0, 80))
        assertEquals(6, clock.age(4, 304.0, 180))
        assertEquals(2, clock.age(4, 102.0, 180))
        assertEquals(4, FlightClock(100.0, 160).age(4, 405.0, 160))
    }

    @Test
    fun synchronizesLongFlightsOnlyFromAnUnambiguousServerPosition() {
        val states = simulatePearl(eye, Vec3(0.3, 0.9, 1.1), 200)
        val observed = WindChargePearlPredictor.syncedTick(states, states[10].pos.add(0.0002, 0.0, 0.0))
        assertEquals(10, observed)
        assertNull(WindChargePearlPredictor.syncedTick(states, Vec3.ZERO))
        val clock = FlightClock(50.0, 100)
        assertEquals(12, clock.age(16, 802.0, 100, observed))
        assertEquals(13, clock.age(17, 850.0, 100))
    }

    @Test
    fun pearlMatchesClosedFormAirTrajectory() {
        val launch = Launch(eye, Vec3(0.2, 0.3, -0.15))
        val initial = launch.velocity(0f, 0f)
        assertEquals(Vec3(0.2, 0.3, 1.35), initial)
        val states = simulatePearl(launch.pearlOrigin, initial, 200)
        val drag = 0.99f.toDouble()
        val terminalY = -0.03 * drag / (1 - drag)
        for (tick in listOf(1, 2, 23, 79, 200)) {
            val decay = Math.pow(drag, tick.toDouble())
            val scale = drag * (1 - decay) / (1 - drag)
            val expected = launch.pearlOrigin.add(
                initial.x * scale, (initial.y - terminalY) * scale + terminalY * tick, initial.z * scale
            )
            assertEquals(0.0, expected.distanceTo(states[tick].pos), 1e-10)
            assertEquals((initial.y - terminalY) * decay + terminalY, states[tick].vel.y, 1e-12)
        }
    }

    @Test
    fun windCollisionUsesThePearlsHitboxAndRequiresEnteringIt() {
        val pearl = Vec3.ZERO
        val from = Vec3(-1.0, 0.35, 0.0)
        val to = Vec3(1.0, 0.35, 0.0)
        assertNull(WindChargePearlPredictor.windHitPosition(from, to, 1, pearl))
        assertNull(WindChargePearlPredictor.windHitPosition(from, to, 2, pearl))
        assertNotNull(WindChargePearlPredictor.windHitPosition(from, to, 8, pearl))
        assertNull(WindChargePearlPredictor.windHitPosition(pearl, to, 8, pearl))
        assertNull(findBestPlan(simulatePearl(eye, Vec3.Z_AXIS, 5), 4, { Launch(eye, Vec3.ZERO) }, 30.0, true, 0))
    }

    @Test
    fun delayedWindMarginUsesWindAgeInsteadOfPearlFlightAge() {
        val from = Vec3(-1.0, 0.35, 0.0)
        val to = Vec3(1.0, 0.35, 0.0)
        assertNull(WindChargePearlPredictor.windHitPosition(from, to, 1, Vec3.ZERO))
        assertNotNull(WindChargePearlPredictor.windHitPosition(from, to, 8, Vec3.ZERO))
    }

    @Test
    fun aimingSearchFindsPointsInsideTheWindTickReachShell() {
        val pearl = Vec3(3.0, 0.0, 0.0)
        val points = candidateAimPoints(pearl, Vec3.ZERO, windAge = 2, minRadius = 1.5, maxRadius = 3.0)

        assertTrue(points.isNotEmpty())
        assertTrue(points.all { it.distanceTo(Vec3.ZERO) in 1.5..3.0 })
        val pearlBox = AABB(pearl.x - 0.125, pearl.y, pearl.z - 0.125, pearl.x + 0.125, pearl.y + 0.25, pearl.z + 0.125)
        assertTrue(points.all(pearlBox::contains))
    }

    @Test
    fun movingPlansPreferAnExecutableCurrentThrowWhenFutureMotionChanges() {
        val directions = listOf(
            Vec3(1.0, 0.0, 0.0), Vec3(-1.0, 0.0, 0.0),
            Vec3(0.0, 0.0, 1.0), Vec3(0.0, 0.0, -1.0),
        )
        val random = Random(8128)
        val statesByTrial = ArrayList<List<WindChargePearlPredictor.PearlState>>(32)
        repeat(32) {
            val yaw = random.nextFloat() * 360.0f
            val pitch = -18.0f - random.nextFloat() * 28.0f
            val pearlLaunch = Launch(eye, Vec3.ZERO, Vec3.ZERO)
            val pearlVelocity = pearlLaunch.velocity(yaw, pitch)
                .add((random.nextDouble() - random.nextDouble()) * 0.02, (random.nextDouble() - random.nextDouble()) * 0.02, (random.nextDouble() - random.nextDouble()) * 0.02)
            statesByTrial.add(simulatePearl(pearlLaunch.pearlOrigin, pearlVelocity, 80))
        }
        val baselineDelays = ArrayList<Int>()
        val urgentDelays = ArrayList<Int>()

        fun firstExecutableThrowAge(states: List<WindChargePearlPredictor.PearlState>, trial: Int, delayPenalty: Double): Int? {
            val initialMove = directions[trial % directions.size].scale(0.28)
            val turnMove = directions[(trial + 1) % directions.size].scale(0.28)
            var position = Vec3.ZERO

            for (age in 1..24) {
                val move = if (age <= 3) initialMove else turnMove
                position = position.add(move)
                val now = Launch(eye.add(position), move, Vec3.ZERO)
                fun launchAt(delay: Int) = Launch(
                    now.eye.add(move.scale((delay - age).toDouble())), move, Vec3.ZERO
                )
                val plan = findBestPlan(
                    states, age, ::launchAt, 30.0, true, 1,
                    delayPenaltyPerTick = delayPenalty,
                    preferEarliestLaunch = delayPenalty > 0.0,
                ) ?: continue
                if (plan.throwDelay == age) {
                    val actual = now.velocity(plan.aimYaw, plan.aimPitch)
                    return age.takeIf {
                        WindChargePearlPredictor.firstHit(states, age, now.eye, actual, plan.interceptTick) == plan.interceptTick
                    }
                }
            }
            return null
        }

        repeat(32) { trial ->
            val states = statesByTrial[trial]
            firstExecutableThrowAge(states, trial, 0.0)?.let(baselineDelays::add)
            firstExecutableThrowAge(states, trial, 0.9)?.let(urgentDelays::add)
        }

        println("Dynamic movement routes with a current-tick feasible plan: baseline=${baselineDelays.size}/32 at avg ${baselineDelays.average()} ticks, delay-prioritized=${urgentDelays.size}/32 at avg ${urgentDelays.average()} ticks")
        assertTrue(urgentDelays.size >= baselineDelays.size, "Delay priority reduced executable moving plans")
        assertTrue(urgentDelays.average() <= baselineDelays.average(), "Delay priority increased average launch age")
    }

    @Test
    fun replaysMovingShotsIncludingLateSpawnsAndDirectionChanges() {
        val strafe = Vec3(0.28, 0.0, 0.0)
        val sprint = Vec3(0.0, 0.0, 0.28)
        val cases = listOf(
            Vec3.ZERO to Vec3.ZERO,
            sprint to sprint,
            strafe to strafe,
            strafe to Vec3.ZERO,
            strafe to strafe.scale(-1.0),
            Vec3(0.12, 0.42, 0.15) to Vec3(0.14, 0.16, 0.18),
            Vec3(0.12, -0.2, 0.15) to Vec3(0.14, -0.36, 0.18)
        )
        for ((pearlMove, windMove) in cases) {
            val pearl = Launch(eye, pearlMove, Vec3.ZERO)
            val actual = pearl.velocity(0f, -31f).add(0.009, -0.007, 0.012)
            val states = simulatePearl(pearl.pearlOrigin, actual, 80)
            fun launchAt(tick: Int) = Launch(eye.add(windMove.scale(tick.toDouble())), windMove, Vec3.ZERO)
            for (age in listOf(1, 4)) {
                val plan = assertNotNull(
                    findBestPlan(
                        states, age, ::launchAt, 30.0, true, age,
                        preferEarliestLaunch = windMove.lengthSqr() > 0.0,
                    ),
                    "$pearlMove -> $windMove",
                )
                assertTrue(plan.throwDelay >= age)
                val wind = launchAt(plan.throwDelay)
                val velocity = wind.velocity(plan.aimYaw, plan.aimPitch)
                assertEquals(plan.interceptTick, replay(pearl.pearlOrigin, actual, wind.eye, velocity, plan.throwDelay))
                assertEquals(states[plan.interceptTick - 1].pos.subtract(eye).horizontalDistance(), plan.distance, 1e-9)
                if (pearlMove == windMove && age == 1) assertTrue(abs(plan.distance - 30.0) < 3.0, plan.toString())
            }
        }
    }

    @Test
    fun predictedPlayerMovementNeverBecomesProjectileVelocityInheritance() {
        val playerMove = Vec3(0.285, 0.0, -0.12)
        val current = Launch(eye, playerMove, Vec3.ZERO)
        assertEquals(Vec3(0.0, 0.0, 1.5), current.velocity(0f, 0f))

        val nextTick = current.afterPlayerMove(playerMove)
        assertEquals(eye.add(playerMove), nextTick.eye)
        assertEquals(playerMove, nextTick.movement)
        assertEquals(Vec3.ZERO, nextTick.inheritedVelocity)
        assertEquals(Vec3(0.0, 0.0, 1.5), nextTick.velocity(0f, 0f))

        val twoTicksAhead = nextTick.afterPlayerMove(playerMove)
        assertEquals(eye.add(playerMove.scale(2.0)), twoTicksAhead.eye)
        assertEquals(Vec3.ZERO, twoTicksAhead.inheritedVelocity)

        val pearlVelocity = Launch(eye, playerMove, Vec3.ZERO).velocity(0f, -30f)
        val pearl = simulatePearl(Launch(eye, playerMove, Vec3.ZERO).pearlOrigin, pearlVelocity, 80)
        fun windAt(delay: Int) = Launch(eye.add(playerMove.scale(delay.toDouble())), playerMove, Vec3.ZERO)
        val plan = assertNotNull(findBestPlan(pearl, 1, ::windAt, 30.0, true, 1, preferEarliestLaunch = true))
        val wind = windAt(plan.throwDelay)
        assertEquals(
            plan.interceptTick,
            replay(pearl.first().pos, pearlVelocity, wind.eye, wind.velocity(plan.aimYaw, plan.aimPitch), plan.throwDelay)
        )
    }

    @Test
    fun movingPlansChooseAnExecutableCurrentLaunchBeforeProjectedLaunches() {
        val movement = Vec3(0.28, 0.0, -0.04)
        val pearlLaunch = Launch(eye, Vec3.ZERO, Vec3.ZERO)
        val pearlVelocity = pearlLaunch.velocity(12f, -30f)
        val states = simulatePearl(pearlLaunch.pearlOrigin, pearlVelocity, 80)
        fun launchAt(delay: Int) = Launch(eye.add(movement.scale(delay.toDouble())), movement, Vec3.ZERO)
        val targetDistance = 13.5

        val plan = assertNotNull(
            findBestPlan(
                states,
                firstDelay = 1,
                launchAt = ::launchAt,
                targetDistance = targetDistance,
                knownPearl = true,
                expectedSpawnTick = 1,
                preferEarliestLaunch = true,
            )
        )

        assertEquals(1, plan.throwDelay, "A feasible moving shot should use the current launch point")
        assertTrue(abs(plan.distance - targetDistance) <= 3.0, "Immediate plan should stay near the requested range: $plan")
        val launch = launchAt(plan.throwDelay)
        assertEquals(
            plan.interceptTick,
            replay(states.first().pos, pearlVelocity, launch.eye, launch.velocity(plan.aimYaw, plan.aimPitch), plan.throwDelay),
        )
    }

    @Test
    fun delayedSpawnFallbackRecomputesTheWindLaunchAfterStopping() {
        val move = Vec3(0.28, 0.0, 0.0)
        val pearl = Launch(eye, move, Vec3.ZERO)
        val initial = pearl.velocity(0f, -29f)
        val states = simulatePearl(pearl.pearlOrigin, initial, 80)
        val stopped = Launch(eye.add(move), Vec3.ZERO)
        val plan = assertNotNull(findBestPlan(states, 2, { stopped }, 30.0, false, 8))
        assertTrue(plan.throwDelay < 8)
        val wind = stopped.velocity(plan.aimYaw, plan.aimPitch)
        assertEquals(plan.interceptTick, replay(pearl.pearlOrigin, initial, stopped.eye, wind, plan.throwDelay))
        assertNull(replay(pearl.pearlOrigin, initial, stopped.eye, wind.add(move), plan.throwDelay))
    }

    @Test
    fun highPitchAndLongHorizonsStillSelectARealFirstCollision() {
        val move = Vec3(-0.19, 0.0, 0.19)
        val pearl = Launch(eye, move, Vec3.ZERO)
        fun launchAt(delay: Int) = Launch(eye.add(move.scale(delay.toDouble())), move, Vec3.ZERO)
        for ((pitch, distance) in listOf(-72f to 20.0, -45f to 55.0, -89f to 14.0)) {
            val initial = pearl.velocity(31f, pitch)
            val states = simulatePearl(pearl.pearlOrigin, initial, 200)
            val plan = assertNotNull(findBestPlan(states, 3, ::launchAt, distance, true, 3))
            val wind = launchAt(plan.throwDelay)
            val velocity = wind.velocity(plan.aimYaw, plan.aimPitch)
            assertEquals(plan.interceptTick, replay(pearl.pearlOrigin, initial, wind.eye, velocity, plan.throwDelay))
        }
    }

    @Test
    fun replaysDelayedSpawnPacketsUsingVanillaVelocityCodec() {
        val bytes = Unpooled.buffer()
        try {
            for (arrival in listOf(1, 3, 6)) {
                val random = Random(2630)
                fun noise() = (random.nextDouble() - random.nextDouble()) * 0.0172275 * 1.5
                var hits = 0
                var observed = 0
                repeat(64) { i ->
                    val move = if (i % 2 == 0) Vec3(0.28, 0.0, 0.0) else Vec3(0.0, 0.0, 0.28)
                    val pearl = Launch(eye, move, Vec3.ZERO)
                    val predicted = pearl.velocity(0f, -30f)
                    val actual = predicted.add(noise(), noise(), noise())
                    Vec3.LP_STREAM_CODEC.encode(bytes.clear(), actual)
                    val received = Vec3.LP_STREAM_CODEC.decode(bytes)
                    val windNoise = Vec3(noise(), noise(), noise())
                    fun launchAt(delay: Int) = Launch(eye.add(move.scale(delay.toDouble())), move, Vec3.ZERO)
                    var states = simulatePearl(pearl.pearlOrigin, predicted, 60)
                    for (age in 1..58) {
                        if (age == arrival) states = simulatePearl(pearl.pearlOrigin, received, 60)
                        val plan = findBestPlan(
                            states, age, ::launchAt, 30.0, age >= arrival, arrival,
                            preferEarliestLaunch = move.lengthSqr() > 0.0,
                        ) ?: continue
                        if (plan.throwDelay != age) continue
                        if (age >= arrival) observed++
                        val launch = launchAt(age)
                        val wind = launch.velocity(plan.aimYaw, plan.aimPitch).add(windNoise)
                        if (replay(pearl.pearlOrigin, actual, launch.eye, wind, age) != null) hits++
                        break
                    }
                }
                println("Spawn received at tick $arrival, observed before shot $observed/64, hits $hits/64")
                assertTrue(hits >= 36, "Only $hits/64 at tick $arrival")
            }
        } finally {
            bytes.release()
        }
    }

    @Test
    fun movingAimSurvivesIndependentWindSpread() {
        val random = Random(263)
        fun noise() = (random.nextDouble() - random.nextDouble()) * 0.0172275 * 1.5
        var hits = 0
        repeat(128) { i ->
            val move = if (i % 2 == 0) Vec3(0.28, 0.0, 0.0) else Vec3(0.0, 0.0, 0.28)
            val pearl = Launch(eye, move, Vec3.ZERO)
            val actual = pearl.velocity(0f, -30f).add(noise(), noise(), noise())
            val states = simulatePearl(pearl.pearlOrigin, actual, 60)
            fun launchAt(tick: Int) = Launch(eye.add(move.scale(tick.toDouble())), move, Vec3.ZERO)
            val plan = assertNotNull(findBestPlan(states, 1, ::launchAt, 30.0, true, 1, preferEarliestLaunch = true))
            val wind = launchAt(plan.throwDelay)
            val velocity = wind.velocity(plan.aimYaw, plan.aimPitch).add(noise(), noise(), noise())
            if (replay(pearl.pearlOrigin, actual, wind.eye, velocity, plan.throwDelay) != null) hits++
        }
        println("Moving shots at 30 blocks with independent spread: $hits/128")
        assertTrue(hits >= 90, "Only $hits/128 hit")
    }

    @Test
    fun movingAndTurningRoutesFindImmediatePlansThatSurviveProjectileSpread() {
        data class RouteResult(val immediate: Int, val hits: Int, val expectedTickHits: Int, val phaseHits: Int)

        fun evaluate(robustnessPenalty: Double): RouteResult {
            val random = Random(2632026)
            fun noise() = (random.nextDouble() - random.nextDouble()) * 0.0172275 * 1.5
            var immediatePlans = 0
            var spreadHits = 0
            var expectedTickHits = 0
            var phaseHits = 0

            repeat(512) { trial ->
                fun movement(): Vec3 {
                    val angle = random.nextDouble() * Math.PI * 2.0
                    return Vec3(kotlin.math.cos(angle) * 0.28, 0.0, kotlin.math.sin(angle) * 0.28)
                }

                val initialMove = movement()
                val nextMove = if (trial % 4 == 0) Vec3.ZERO else movement()
                val turnAt = 3 + random.nextInt(7)
                val pearlLaunch = Launch(eye, initialMove, Vec3.ZERO)
                val pearlVelocity = pearlLaunch.velocity(random.nextFloat() * 360f, -18f - random.nextFloat() * 30f)
                    .add(noise(), noise(), noise())
                val states = simulatePearl(pearlLaunch.pearlOrigin, pearlVelocity, 64)
                var playerEye = eye

                for (age in 1..24) {
                    val currentMove = if (age < turnAt) initialMove else nextMove
                    playerEye = playerEye.add(currentMove)
                    val launch = Launch(playerEye, currentMove, Vec3.ZERO)
                    fun launchAt(delay: Int) = Launch(
                        playerEye.add(currentMove.scale((delay - age).toDouble())), currentMove, Vec3.ZERO
                    )

                    val plan = findBestPlan(
                        states,
                        firstDelay = age,
                        launchAt = ::launchAt,
                        targetDistance = 24.0,
                        knownPearl = true,
                        expectedSpawnTick = 1,
                        delayPenaltyPerTick = 1.0,
                        preferEarliestLaunch = true,
                        robustnessPenalty = robustnessPenalty,
                    ) ?: continue
                    if (plan.throwDelay != age) continue

                    immediatePlans++
                    val windVelocity = launch.velocity(plan.aimYaw, plan.aimPitch).add(noise(), noise(), noise())
                    val actualHit = replayFromAge(states, playerEye, windVelocity, age)
                    if (actualHit != null) spreadHits++
                    if (actualHit == plan.interceptTick) expectedTickHits++
                    for (jitter in -1..1) {
                        val shiftedEye = playerEye.add(currentMove.scale(jitter.toDouble()))
                        if (replayFromAge(states, shiftedEye, windVelocity, age + jitter) != null) phaseHits++
                    }
                    break
                }
            }
            return RouteResult(immediatePlans, spreadHits, expectedTickHits, phaseHits)
        }

        val penalties = listOf(12.0, 24.0, 48.0)
        val results = penalties.associateWith(::evaluate)
        results.forEach { (penalty, result) ->
            println("Turning routes with robustness=$penalty: immediate=${result.immediate}/512, hits=${result.hits}/512, expectedTickHits=${result.expectedTickHits}/512, phaseHits=${result.phaseHits}/1536")
        }
        assertTrue(results.values.all { it.immediate >= 448 }, "A robustness setting reduced immediate plan coverage")
        assertTrue(results.values.maxOf { it.hits } >= 438, "Best robustness weight only hit ${results.values.maxOf { it.hits }}/512")
    }

    /** 独立按服务端顺序重放，不复用规划器的碰撞或位置计算。 */
    private fun replay(start: Vec3, initial: Vec3, eye: Vec3, windVelocity: Vec3, delay: Int): Int? {
        var pearl = start
        var velocity = initial
        var wind = eye
        for (tick in 1..200) {
            velocity = velocity.add(0.0, -0.03, 0.0).scale(0.99f.toDouble())
            val next = pearl.add(velocity)
            if (tick > delay) {
                val nextWind = wind.add(windVelocity)
                val margin = ((tick - delay - 2) / 20f).coerceIn(0f, 0.3f).toDouble()
                val pearlBox = AABB(
                    next.x - 0.125, next.y, next.z - 0.125,
                    next.x + 0.125, next.y + 0.25, next.z + 0.125,
                ).inflate(margin)
                if (pearlBox.clip(wind, nextWind).isPresent) return tick
                wind = nextWind
            }
            pearl = next
        }
        return null
    }

    private fun replayFromAge(
        states: List<WindChargePearlPredictor.PearlState>,
        eye: Vec3,
        windVelocity: Vec3,
        delay: Int,
    ): Int? {
        var wind = eye
        for (tick in delay + 1..states.lastIndex) {
            val nextWind = wind.add(windVelocity)
            val margin = ((tick - delay - 2) / 20f).coerceIn(0f, 0.3f).toDouble()
            val pearl = states[tick].pos
            val pearlBox = AABB(
                pearl.x - 0.125, pearl.y, pearl.z - 0.125,
                pearl.x + 0.125, pearl.y + 0.25, pearl.z + 0.125,
            ).inflate(margin)
            if (pearlBox.clip(wind, nextWind).isPresent) return tick
            wind = nextWind
        }
        return null
    }
}
