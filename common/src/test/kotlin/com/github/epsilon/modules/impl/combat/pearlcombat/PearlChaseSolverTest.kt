package com.github.epsilon.modules.impl.combat.pearlcombat

import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.PearlChaseSolver
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.PearlChaseSolver.Landing
import net.minecraft.world.phys.Vec3
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PearlChaseSolverTest {
    private val origin = Vec3(0.5, 1.52, 0.5)

    // 独立复现原版空气运动与地面交点，传送使用碰撞前的位置。
    private fun replay(rotation: Rotation, motion: Vec3, wall: Boolean = false): Landing? {
        var speed = Vec3.directionFromRotation(rotation.pitch, rotation.yaw).normalize().scale(1.5).add(motion)
        var from = origin
        for (tick in 1..160) {
            speed = speed.subtract(0.0, 0.03, 0.0).scale(0.99f.toDouble())
            val to = from.add(speed)
            if (wall && from.z < 8.0 && to.z >= 8.0) {
                val hit = from.lerp(to, (8.0 - from.z) / speed.z)
                if (hit.y < 6.0) return Landing(from, hit, tick)
            }
            if (to.y <= 0.0) return Landing(from, from.lerp(to, -from.y / speed.y), tick)
            from = to
        }
        return null
    }

    @Test
    fun followSameTeleportPositionFromDifferentLaunchVelocities() {
        val target = assertNotNull(replay(Rotation(-15f, -8f), Vec3.ZERO))
        for (motion in listOf(Vec3.ZERO, Vec3(0.24, 0.0, 0.12), Vec3(0.0, 0.33, 0.0), Vec3(0.0, -0.58, 0.0))) {
            val aim = assertNotNull(PearlChaseSolver.solve(origin, motion, target, 160, 2.0, 0.012) { replay(it, motion) }, "motion=$motion")
            val landing = assertNotNull(replay(aim.rotation, motion))
            assertTrue(landing.position.distanceTo(target.position) <= 2.0)
        }
    }

    @Test
    fun fastFallCanMakeAReachableStandingThrowImpossible() {
        val target = assertNotNull(replay(Rotation(-15f, -17f), Vec3.ZERO))
        val fall = Vec3(0.0, -0.58, 0.0)
        assertNull(PearlChaseSolver.solve(origin, fall, target, 160, 2.0, 0.012) { replay(it, fall) })
    }

    @Test
    fun highArcClearsWallThatStopsTheDirectThrow() {
        val target = assertNotNull(replay(Rotation(0f, -12f), Vec3.ZERO))
        val aim = assertNotNull(PearlChaseSolver.solve(origin, Vec3.ZERO, target, 160, 2.0, 0.012) {
            replay(it, Vec3.ZERO, wall = true)
        })
        assertTrue(aim.rotation.pitch < -45f)
        assertTrue(aim.ticks > target.ticks)
    }

    @Test
    fun rejectUnloadedOrBlockedPathsAndOutOfRangeTargets() {
        val target = assertNotNull(replay(Rotation(0f, -12f), Vec3.ZERO))
        assertNull(PearlChaseSolver.solve(origin, Vec3.ZERO, target, 160, 2.0, 0.012) { null })
        assertNull(PearlChaseSolver.solve(origin, Vec3.ZERO, target, 160, 2.0, 0.012) {
            Landing(origin, origin, 1)
        })
        val far = Vec3(0.5, 0.0, 150.0)
        assertNull(PearlChaseSolver.solve(origin, Vec3.ZERO, Landing(far, far, 100), 160, 2.0, 0.012) {
            replay(it, Vec3.ZERO)
        })
    }
}
