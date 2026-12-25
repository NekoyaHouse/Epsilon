package com.github.epsilon.kernel.gameplay.entity

import net.minecraft.world.phys.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WindChargeInterceptSolverTest {
    @Test
    fun solvesIntersectionsWhileShooterIsStationaryMovingJumpingGlidingAndFalling() {
        val movementCases = listOf(
            "stationary" to Vec3.ZERO,
            "moving" to Vec3(0.18, 0.0, -0.07),
            "jumping" to Vec3(0.08, 0.42, 0.02),
            "gliding" to Vec3(0.42, -0.06, 0.16),
            "falling" to Vec3(-0.04, -0.62, 0.03),
        )
        val origin = Vec3(0.0, 80.0, 0.0)
        val direction = Vec3(0.31, 0.22, 0.925).normalize()

        for ((name, inherited) in movementCases) {
            val chargeSteps = 5
            val crossing = origin
                .add(inherited.scale(chargeSteps.toDouble()))
                .add(direction.scale(WindChargeInterceptSolver.CHARGE_SPEED * chargeSteps))
            val initialPearlVelocity = Vec3(1.2, 0.28, 0.16)
            val unshifted = ArrayList<Vec3>(9)
            var simulatedPosition = Vec3.ZERO
            var simulatedVelocity = initialPearlVelocity
            unshifted.add(simulatedPosition)
            repeat(8) {
                val next = WindChargeInterceptSolver.advancePearl(simulatedPosition, simulatedVelocity, false)
                simulatedPosition = next.first
                simulatedVelocity = next.second
                unshifted.add(simulatedPosition)
            }
            val shift = crossing.subtract(unshifted[chargeSteps])
            val samples = unshifted.mapIndexed { tick, position ->
                WindChargeInterceptSolver.PearlSample(position.add(shift), tick + 4)
            }

            val plan = WindChargeInterceptSolver.solve(origin, inherited, samples, maxFlightTicks = 10)
            assertNotNull(plan, "expected an intercept for $name movement")
            assertEquals(chargeSteps, plan.flightTicks, "unexpected flight for $name movement")
            assertTrue(plan.pearlTick in 4..6, "unexpected pearl timing for $name movement")

            val yaw = Math.toRadians(plan.yaw.toDouble())
            val pitch = Math.toRadians(plan.pitch.toDouble())
            val aim = Vec3(-kotlin.math.sin(yaw) * kotlin.math.cos(pitch), -kotlin.math.sin(pitch),
                kotlin.math.cos(yaw) * kotlin.math.cos(pitch)).normalize()
            val random = kotlin.random.Random(0x51A7 + name.hashCode())
            repeat(500) {
                val spread = Vec3(
                    (random.nextDouble() - random.nextDouble()) * 0.0172275,
                    (random.nextDouble() - random.nextDouble()) * 0.0172275,
                    (random.nextDouble() - random.nextDouble()) * 0.0172275,
                )
                val launchVelocity = aim.add(spread).scale(WindChargeInterceptSolver.CHARGE_SPEED).add(inherited)
                val chargeStart = origin.add(launchVelocity.scale((plan.flightTicks - 1).toDouble()))
                val chargeEnd = chargeStart.add(launchVelocity)
                val pearlStart = samples[plan.pearlTick - 1].position
                val pearlEnd = samples[plan.pearlTick].position
                val pearlMargin = ((samples[plan.pearlTick - 1].age - 2) / 20.0).coerceIn(0.0, 0.3)
                val windMargin = ((plan.flightTicks - 3) / 20.0).coerceIn(0.0, 0.3)
                val chargeSweepHit = segmentIntersectsBox(
                    chargeStart, chargeEnd,
                    pearlStart.x - 0.125 - windMargin, pearlStart.y - 0.125 - windMargin,
                    pearlStart.z - 0.125 - windMargin, pearlStart.x + 0.125 + windMargin,
                    pearlStart.y + 0.125 + windMargin, pearlStart.z + 0.125 + windMargin,
                ) || segmentIntersectsBox(
                    chargeStart, chargeEnd,
                    pearlEnd.x - 0.125 - windMargin, pearlEnd.y - 0.125 - windMargin,
                    pearlEnd.z - 0.125 - windMargin, pearlEnd.x + 0.125 + windMargin,
                    pearlEnd.y + 0.125 + windMargin, pearlEnd.z + 0.125 + windMargin,
                )
                val pearlSweepHit = segmentIntersectsBox(
                    pearlStart, pearlEnd,
                    chargeStart.x - 0.15625 - pearlMargin, chargeStart.y - 0.15 - pearlMargin,
                    chargeStart.z - 0.15625 - pearlMargin, chargeStart.x + 0.15625 + pearlMargin,
                    chargeStart.y + 0.1625 + pearlMargin, chargeStart.z + 0.15625 + pearlMargin,
                ) || segmentIntersectsBox(
                    pearlStart, pearlEnd,
                    chargeEnd.x - 0.15625 - pearlMargin, chargeEnd.y - 0.15 - pearlMargin,
                    chargeEnd.z - 0.15625 - pearlMargin, chargeEnd.x + 0.15625 + pearlMargin,
                    chargeEnd.y + 0.1625 + pearlMargin, chargeEnd.z + 0.15625 + pearlMargin,
                )
                assertTrue(chargeSweepHit || pearlSweepHit, "wind-charge spread missed $name swept hitboxes")
            }
        }
    }

    @Test
    fun pearlPredictionUsesVanillaGravityAndWaterDragOrder() {
        val air = WindChargeInterceptSolver.advancePearl(Vec3.ZERO, Vec3(1.0, 0.5, 0.0), inWater = false)
        assertEquals(Vec3(0.99, 0.4653, 0.0), air.first)
        assertEquals(Vec3(0.99, 0.4653, 0.0), air.second)

        val water = WindChargeInterceptSolver.advancePearl(Vec3.ZERO, Vec3(1.0, 0.5, 0.0), inWater = true)
        assertEquals(Vec3(0.8, 0.376, 0.0), water.first)
        assertEquals(Vec3(0.8, 0.376, 0.0), water.second)
    }

    @Test
    fun rejectsWhenAllPearlSegmentsMissTheWindChargeShell() {
        val samples = (0..12).map { tick ->
            WindChargeInterceptSolver.PearlSample(Vec3(40.0, 80.0 + tick, 40.0), tick)
        }
        assertEquals(null, WindChargeInterceptSolver.solve(Vec3.ZERO, Vec3.ZERO, samples, maxFlightTicks = 8))
    }

    @Test
    fun acceptsPointBlankCrossingBeforeTheChargeHasMoved() {
        val samples = listOf(
            WindChargeInterceptSolver.PearlSample(Vec3(-0.4, 80.0, 0.0), 4),
            WindChargeInterceptSolver.PearlSample(Vec3(0.4, 80.0, 0.0), 5),
        )
        val plan = WindChargeInterceptSolver.solve(Vec3(0.0, 80.0, 0.0), Vec3.ZERO, samples)
        assertNotNull(plan)
        assertEquals(0, plan.flightTicks)
    }

    @Test
    fun respectsActualTravelDistanceWhenInheritedMovementIsLarge() {
        val inherited = Vec3(0.8, 0.0, 0.0)
        val direction = Vec3(0.0, 0.0, 1.0)
        val crossing = inherited.scale(6.0).add(direction.scale(9.0))
        val path = listOf(
            WindChargeInterceptSolver.PearlSample(crossing.add(Vec3(0.0, 0.0, -1.0)), 8),
            WindChargeInterceptSolver.PearlSample(crossing, 9),
        )
        assertEquals(null, WindChargeInterceptSolver.solve(Vec3.ZERO, inherited, path, 8, maxRange = 9.0))
    }

    @Test
    fun inheritedMovementCanCancelMostOfTheChargeFlightDistance() {
        val origin = Vec3.ZERO
        val inherited = Vec3(-1.4, 0.0, 0.0)
        val target = Vec3(0.8, 80.0, 0.0)
        val samples = (0..7).map { WindChargeInterceptSolver.PearlSample(Vec3(0.8, 100.0, 0.0), it) } +
            listOf(
                WindChargeInterceptSolver.PearlSample(target.add(Vec3(0.0, 0.0, -1.0)), 8),
                WindChargeInterceptSolver.PearlSample(target, 9),
            )
        val plan = WindChargeInterceptSolver.solve(Vec3(0.0, 80.0, 0.0), inherited, samples, 10, maxRange = 2.0)
        assertNotNull(plan)
        assertTrue(plan.flightTicks >= 7)
    }

    private fun segmentIntersectsBox(
        from: Vec3, to: Vec3,
        minX: Double, minY: Double, minZ: Double,
        maxX: Double, maxY: Double, maxZ: Double,
    ): Boolean {
        val delta = to.subtract(from)
        var enter = 0.0
        var exit = 1.0
        val starts = doubleArrayOf(from.x, from.y, from.z)
        val changes = doubleArrayOf(delta.x, delta.y, delta.z)
        val mins = doubleArrayOf(minX, minY, minZ)
        val maxs = doubleArrayOf(maxX, maxY, maxZ)
        for (axis in 0..2) {
            if (kotlin.math.abs(changes[axis]) < 1.0E-12) {
                if (starts[axis] !in mins[axis]..maxs[axis]) return false
                continue
            }
            var near = (mins[axis] - starts[axis]) / changes[axis]
            var far = (maxs[axis] - starts[axis]) / changes[axis]
            if (near > far) near = far.also { far = near }
            enter = maxOf(enter, near)
            exit = minOf(exit, far)
            if (enter > exit) return false
        }
        return true
    }
}
