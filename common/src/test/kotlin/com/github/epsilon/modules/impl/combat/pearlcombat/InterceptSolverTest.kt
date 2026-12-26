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
    fun interceptCrossingBeforeThePearlReachesTheGround() {
        val eye = Vec3(0.5, 129.62, 0.5)
        // 实测横穿及斜上抛。根据原版发射方向重建风弹位置，核对对应刻的入射线段。
        fun check(ticks: Int, age: Int, from: Vec3, to: Vec3) {
            val shot = assertNotNull(InterceptSolver.intercept(eye, Vec3.ZERO, ticks, from, to, age))
            val velocity = Vec3.directionFromRotation(shot.rotation.pitch, shot.rotation.yaw).normalize().scale(1.5)
            val center = eye.add(velocity.scale(ticks.toDouble())).add(0.0, 0.00625, 0.0)
            val margin = ((age - 1) / 20.0).coerceIn(0.0, 0.3)
            val box = AABB.ofSize(center, 0.3125, 0.3125, 0.3125).inflate(margin)
            assertTrue(box.clip(from, to).isPresent, "age=$age center=$center")
            assertFalse(box.contains(from))
        }
        check(4, 6, Vec3(5.70689, 128.94597, -2.83357), Vec3(5.708, 128.75054, -1.4393))
        check(6, 8, Vec3(9.78815, 128.46597, 0.01805), Vec3(9.79868, 128.20799, 1.39377))
        check(7, 8, Vec3(10.52930, 128.40765, -1.46622), Vec3(10.52683, 128.14271, -0.08861))
        check(9, 15, Vec3(12.48547, 129.55587, 4.68230), Vec3(12.48458, 129.24000, 5.95340))
        check(11, 17, Vec3(8.35376, 129.36070, 14.39061), Vec3(8.34591, 129.01687, 15.61918))
    }

    @Test
    fun keepTheWindAboveGroundAtALowCrossing() {
        val eye = Vec3(0.5, 129.62, 0.5)
        val from = Vec3(7.477768, 128.452070, -1.625197)
        val to = Vec3(7.469140, 128.192432, -0.266580)
        val shot = assertNotNull(InterceptSolver.intercept(eye, Vec3.ZERO, 5, from, to, 8))
        val direction = Vec3.directionFromRotation(shot.rotation.pitch, shot.rotation.yaw).normalize()
        // 复现服务端向下的散布。风弹须保持在地面上方，且下一段珍珠能进入碰撞箱。
        val wind = eye.add(direction.scale(1.5).add(0.0, -0.024, 0.0).scale(5.0))
        assertTrue(wind.y > 128.0)
        val box = AABB.ofSize(wind.add(0.0, 0.00625, 0.0), 0.3125, 0.3125, 0.3125).inflate(0.3)
        assertTrue(box.clip(from, to).isPresent)
    }

    @Test
    fun rejectAPearlBetweenTwoReachableWindDistances() {
        val from = Vec3(10.11888, 128.56474, 0.04361)
        val to = Vec3(10.12114, 128.31856, 1.42239)
        for (ticks in 6..7) {
            assertNull(InterceptSolver.intercept(Vec3(0.5, 129.62, 0.5), Vec3.ZERO, ticks, from, to, 8))
        }
    }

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
    fun existingPearlMovesOnceBeforeTheFirstWindStep() {
        // 直接以当前实体为起点。风弹第一步对应珍珠接下来第二段轨迹。
        assertEquals(0, InterceptSolver.flightTicks(0, lead = 1))
        assertEquals(1, InterceptSolver.flightTicks(1, lead = 1))
        assertEquals(6, InterceptSolver.flightTicks(6, lead = 1))
    }

    @Test
    fun recoverCrossingAfterClientClipsAgainstInterpolatedThrower() {
        // 内置服务器横穿样本。第三刻客户端撞到插值中的玩家，第四刻恢复移动但仍落后 1.4 格。
        val base = Vec3(10.5185546875, 129.760498046875, -8.04541015625)
        val initial = Vec3(0.0184337423, 0.2404931942, 1.4546786303)
        val current = Vec3(0.0178862422, 0.1451383409, 1.4114732611)
        val local = Vec3(10.555029885, 130.117343761, -5.167009805)
        val corrected = assertNotNull(InterceptSolver.recoverPosition(base, initial, local, current, 0.03))
        assertTrue(corrected.distanceTo(Vec3(10.572757, 130.290629, -3.768074)) < 0.001)
        assertTrue(corrected.distanceTo(local) > 1.4)
        assertNull(InterceptSolver.recoverPosition(base, initial, local, current.scale(0.8), 0.03))
    }

    @Test
    fun keepObservedPositionWhenOnlyVanillaRoundingDiffers() {
        // 移动中迎面拦截。原版速度和位置分别取整，第二步产生约 0.00014 格的偏差。
        val origin = Vec3(18.50743812, 129.52000000, -0.66610553)
        val initial = Vec3(-1.46883965, 0.26063603, -0.00256363)
        val position = Vec3(15.61357423, 129.94471444, -0.67123917)
        val velocity = Vec3(-1.43964843, 0.19642342, -0.00253800)
        assertEquals(2, InterceptSolver.airTicks(origin, position, velocity, 0.03, 64))
        assertNull(InterceptSolver.recoverPosition(origin, initial, position, velocity, 0.03))
    }

    @Test
    fun interceptFromTheCurrentPositionOfAnAirbornePearl() {
        // 内置服务器实测。出手时这颗珍珠已经飞过三步。
        val eye = Vec3(0.5, 129.62, 0.5)
        val origin = Vec3(16.5, 129.52, 3.5)
        var pos = origin
        var velocity = Vec3(-1.46744649, 0.26975471, 0.01011123)
        val path = List(10) {
            velocity = velocity.subtract(0.0, 0.03, 0.0).scale(0.99f.toDouble())
            pos = pos.add(velocity)
            pos
        }
        val age = assertNotNull(InterceptSolver.airTicks(origin, path[2], path[2].subtract(path[1]), 0.03, 64))
        assertEquals(3, age)
        // 珍珠进入第八段时风弹刚走完第四步。
        val step = 7 - age
        val flight = InterceptSolver.flightTicks(step, lead = 1)
        assertEquals(4, flight)
        val shot = assertNotNull(InterceptSolver.solve(eye, Vec3.ZERO, flight, path[6], path[7], age + step))
        assertTrue(shot.position.distanceTo(eye) in 5.999..6.001)
    }
}
