package com.github.epsilon.modules.impl.combat.pearlcombat

import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.InterceptSolver
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InterceptSolverTest {
    @Test
    fun groundSuppressesOnlyVerticalInheritance() {
        val step = Vec3(0.2, 0.5, -0.1)
        assertEquals(Vec3(0.2, 0.0, -0.1), InterceptSolver.inherited(step, true))
        assertEquals(step, InterceptSolver.inherited(step, false))
        assertEquals(Vec3.ZERO, InterceptSolver.inherited(Vec3(0.0001, 0.0, 0.0), false))
    }

    @Test
    fun replayMovingShotsAgainstVanillaBoxes() {
        // 用不同出手速度反算旋转，再从旋转独立重建风弹的实际落点。
        val eye = Vec3(12.0, 128.4, -4.0)
        val scenarios = listOf(
            Vec3.ZERO,
            Vec3(0.0, 0.0, 0.28),
            Vec3(0.0, 0.3332, 0.0),
            Vec3(0.14, -0.166, 0.914),
            Vec3(0.0, -0.78, 0.0)
        )
        for (motion in scenarios) {
            val target = eye.add(motion.scale(6.0)).add(9.0, 0.0, 0.0)
            val from = target.add(0.85, 0.1, 0.03)
            val to = target.add(-0.55, -0.1, -0.03)
            val shot = assertNotNull(InterceptSolver.solve(eye, motion, 6, from, to, 7))
            val direction = Vec3.directionFromRotation(shot.rotation.pitch, shot.rotation.yaw).normalize()
            val arrival = eye.add(direction.scale(1.5).add(motion).scale(6.0))
            val box = AABB.ofSize(arrival.add(0.0, 0.00625, 0.0), 0.3125, 0.3125, 0.3125)
            assertTrue(box.clip(from, to).isPresent, "motion=$motion arrival=$arrival")
            assertTrue(shot.position.distanceTo(arrival) < 0.003)
        }
    }

    @Test
    fun allowSensitivityRoundingButRejectAnUnrelatedRotation() {
        val shot = assertNotNull(
            InterceptSolver.solve(
            Vec3.ZERO, Vec3.ZERO, 6, Vec3(9.0, 0.00625, -0.7), Vec3(9.0, 0.00625, 0.7), 7
        ))
        assertTrue(shot.canHit(Rotation(270.05f, -0.05f)))
        assertFalse(shot.canHit(Rotation(-90f, 5f)))
        assertFalse(shot.canHit(Rotation(0f, 0f)))
    }

    @Test
    fun tangentialCrossingHitsBetweenEndpoints() {
        val from = Vec3(9.0, 0.00625, -0.7)
        val to = Vec3(9.0, 0.00625, 0.7)
        val shot = assertNotNull(InterceptSolver.solve(Vec3.ZERO, Vec3.ZERO, 6, from, to, 7))
        assertTrue(shot.position.distanceTo(Vec3(9.0, 0.0, 0.0)) < 0.001)
    }

    @Test
    fun rejectInsideStartBlockedEndpointAndUnreachableSegments() {
        val center = Vec3(9.0, 0.00625, 0.0)
        fun solve(from: Vec3, to: Vec3) = InterceptSolver.solve(Vec3.ZERO, Vec3.ZERO, 6, from, to, 7)
        assertNull(solve(center, center))
        assertNull(solve(center, center.add(1.0, 0.0, 0.0)))
        assertNull(solve(center.add(1.5, 0.0, 0.0), center.add(0.5, 0.0, 0.0)))
        assertNull(solve(center.scale(2.0), center.scale(2.1)))
    }

    @Test
    fun waitForBetterAngleWhenSpreadCouldMissTheEdge() {
        // 实测横穿。第七步的名义落点刚好擦边，实际风弹沿 X 偏了 0.12 格。
        val eye = Vec3(0.5, 129.62, 0.5)
        val from = Vec3(10.518046, 130.573336, 0.345821)
        val to = Vec3(10.520522, 130.600247, 1.696670)
        assertNull(InterceptSolver.solve(eye, Vec3.ZERO, 7, from, to, 7))
    }

    @Test
    fun accountForExtraClientTickAndDelayedSync() {
        val spawn = Vec3(-1.461637, 0.289202, -0.020021)
        val first = Vec3(-1.447021, 0.256610, -0.019821)
        val second = Vec3(-1.432551, 0.224344, -0.019622)
        fun estimate(velocity: Vec3, elapsed: Double, ping: Double) =
            InterceptSolver.estimate(Vec3.ZERO, spawn, velocity, 0.03, elapsed, ping)
        assertEquals(-1, estimate(second, 0.8, 0.0)?.lead)
        assertEquals(1, estimate(first, 1.3, 0.0)?.lead)
        val delayed = assertNotNull(estimate(first, 0.5, 1.6))
        assertEquals(2, delayed.lead)
        assertEquals(0.9, delayed.remainingTicks, 1.0e-6)
        assertEquals(0.01, assertNotNull(estimate(first, 0.39, 1.6)).remainingTicks, 1.0e-6)
        // 处理按键时刚收到同步，客户端尚未执行本刻实体更新。
        val incoming = assertNotNull(estimate(spawn, 0.01, 0.0))
        assertEquals(1, incoming.lead)
        assertNull(incoming.position)
        assertNull(estimate(Vec3.ZERO, 0.5, 0.0))
    }

    @Test
    fun beforeEntityTickTargetsTheSameSegmentAsAfterOneLocalStep() {
        val spawn = Vec3(-1.461637, 0.289202, -0.020021)
        val first = spawn.subtract(0.0, 0.03, 0.0).scale(0.99f.toDouble())
        val before = assertNotNull(InterceptSolver.estimate(Vec3.ZERO, spawn, spawn, 0.03, 0.2, 0.0))
        val after = assertNotNull(InterceptSolver.estimate(Vec3.ZERO, spawn, first, 0.03, 0.2, 0.0))
        assertEquals(0, InterceptSolver.flightTicks(0, before.lead))
        assertEquals(1, InterceptSolver.flightTicks(1, before.lead))
        assertEquals(InterceptSolver.flightTicks(5, after.lead), InterceptSolver.flightTicks(6, before.lead))
    }

    @Test
    fun recoverCrossingAfterClientClipsAgainstInterpolatedThrower() {
        // 内置服务器横穿样本。第三刻客户端撞到插值中的玩家，第四刻恢复移动但仍落后 1.4 格。
        val base = Vec3(10.5185546875, 129.760498046875, -8.04541015625)
        val synced = Vec3(0.0184337423, 0.2404931942, 1.4546786303)
        val current = Vec3(0.0178862422, 0.1451383409, 1.4114732611)
        val local = Vec3(10.555029885, 130.117343761, -5.167009805)
        val estimate = assertNotNull(InterceptSolver.estimate(base, synced, current, 0.03, 2.7, 0.0))
        assertEquals(0, estimate.lead)
        val corrected = assertNotNull(estimate.position)
        assertTrue(corrected.distanceTo(Vec3(10.572757, 130.290629, -3.768074)) < 0.001)
        assertTrue(corrected.distanceTo(local) > 1.4)
    }

    @Test
    fun replayServerCollisionAfterThreeTicksOfLatency() {
        // 取自内置服务器，珍珠从 (16.5, 129.52, 3.5) 出发。接收时客户端已模拟第一步。
        val eye = Vec3(0.5, 129.62, 0.5)
        var pos = Vec3(16.5, 129.52, 3.5)
        var velocity = Vec3(-1.46744649, 0.26975471, 0.01011123)
        val path = List(10) {
            velocity = velocity.subtract(0.0, 0.03, 0.0).scale(0.99f.toDouble())
            pos = pos.add(velocity)
            pos
        }
        // 服务端出手时珍珠已走完三步，珍珠第 8 步时风弹刚走完第 4 步。
        val flight = InterceptSolver.flightTicks(6, 3)
        assertEquals(4, flight)
        val shot = assertNotNull(InterceptSolver.solve(eye, Vec3.ZERO, flight, path[6], path[7], 7))
        assertTrue(shot.position.distanceTo(eye) in 5.999..6.001)
        assertTrue(InterceptSolver.flightTicks(0, 3) <= 0)
    }
}
