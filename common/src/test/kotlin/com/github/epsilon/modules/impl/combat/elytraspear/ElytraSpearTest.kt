package com.github.epsilon.modules.impl.combat.elytraspear

import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ElytraSpearTest {

    @Test
    fun `sliding v3 pitch stays within valid glide range across all yaws`() {
        for (yawDeg in 0 until 360 step 15) {
            val result = ElytraSpearFlightBoost.calculateSlidingV3(yawDeg.toFloat())
            assertTrue(result.pitch.isFinite(), "Pitch should be finite for yaw=$yawDeg")
            assertTrue(result.pitch in -60.5f..-44.5f, "Unexpected SlidingV3 pitch ${result.pitch} for yaw=$yawDeg")
            assertEquals(yawDeg.toFloat(), result.yaw)
        }
    }

    @Test
    fun `vanilla elytra physics accelerates downward when diving and slows with air drag`() {
        val lookDown = Vec3.directionFromRotation(45.0f, 0.0f)
        val start = Vec3(0.0, 0.0, 0.8)
        val next = ElytraSpearFlightBoost.stepVanillaElytra(start, lookDown, 45.0f, 0.08)
        assertTrue(next.y < 0.0, "Diving at +45 pitch should descend")
        assertTrue(next.length() > 0.75, "Dive should maintain/build speed")

        val boosted = ElytraSpearFlightBoost.applyFireworkBoost(next, lookDown)
        assertTrue(boosted.length() > next.length(), "Firework boost should increase speed along look vector")
    }

    @Test
    fun `new grim tracker captures freezes and expires properly`() {
        val tracker = ElytraSpearFlightBoost.NewGrimTracker()
        val world = Any()
        assertTrue(tracker.capture(world, 100, Vec3(0.0, 0.0, 1.0), 0.0f, 0.0f, 1))
        // 同 tick 不重复捕获
        assertFalse(tracker.capture(world, 100, Vec3(0.0, 0.0, 1.0), 0.0f, 0.0f, 1))

        val m0 = tracker.motion(world, 100, 0.0f, 0.0f, 0.08, false)
        assertNotNull(m0)
        assertTrue(m0.z > 1.0, "Boosted motion should accelerate forward, got $m0")

        val m1 = tracker.motion(world, 101, 0.0f, 0.0f, 0.08, false)
        assertNotNull(m1)

        // 超过 1 tick 失效
        assertNull(tracker.motion(world, 102, 0.0f, 0.0f, 0.08, false))
        // 换世界失效
        assertNull(tracker.motion(Any(), 100, 0.0f, 0.0f, 0.08, false))

        tracker.reset()
        assertNull(tracker.motion(world, 100, 0.0f, 0.0f, 0.08, false))
    }

    @Test
    fun `linear and quadratic regression extrapolate constant and accelerated trajectories`() {
        val linearPts = Array(5) { i -> Vec3(i * 0.5, 64.0, -i * 0.25) }
        val linearPred = SpearTargetPredictor.regressionPrediction(linearPts, 4, quadratic = false)
        assertTrue(abs(linearPred.x - 4.0) < 1.0E-5, "Expected x=4.0, got ${linearPred.x}")
        assertTrue(abs(linearPred.y - 64.0) < 1.0E-5)
        assertTrue(abs(linearPred.z - (-2.0)) < 1.0E-5)

        val quadPts = Array(6) { i ->
            val t = i.toDouble()
            Vec3(0.1 * t * t, 64.0, 0.0)
        }
        val quadPred = SpearTargetPredictor.regressionPrediction(quadPts, 2, quadratic = true)
        // t = 5 + 2 = 7 -> 0.1 * 49 = 4.9
        assertTrue(abs(quadPred.x - 4.9) < 1.0E-4, "Expected x=4.9, got ${quadPred.x}")
    }

    @Test
    fun `nv accelerate and rotational history extrapolators produce finite forward positions`() {
        val pts = Array(5) { i -> Vec3(i * 0.3, 64.0, i * 0.1) }
        val nv = SpearTargetPredictor.nvPrediction(pts, 4)
        val acc = SpearTargetPredictor.acceleratePrediction(pts, 4)
        val rot = SpearTargetPredictor.rotationalPrediction(pts, 4)

        assertTrue(nv.x > pts.last().x)
        assertTrue(acc.x > pts.last().x)
        assertTrue(rot.x > pts.last().x)
        assertTrue(ElytraSpearFlightBoost.isFinite(nv))
        assertTrue(ElytraSpearFlightBoost.isFinite(acc))
        assertTrue(ElytraSpearFlightBoost.isFinite(rot))
    }

    @Test
    fun `segment distance calculation handles midpoint and endpoints accurately`() {
        val start = Vec3(0.0, 0.0, 0.0)
        val end = Vec3(10.0, 0.0, 0.0)
        assertEquals(9.0, ElytraSpearPathfinder.distanceToSegmentSqr(Vec3(5.0, 3.0, 0.0), start, end), 1.0E-6)
        assertEquals(25.0, ElytraSpearPathfinder.distanceToSegmentSqr(Vec3(-3.0, 4.0, 0.0), start, end), 1.0E-6)
        assertEquals(4.0, ElytraSpearPathfinder.distanceToSegmentSqr(Vec3(12.0, 0.0, 0.0), start, end), 1.0E-6)
    }
}
