package com.github.epsilon.modules.impl.combat.pearlcombat

import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.PearlFlashSolver
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PearlFlashSolverTest {
    private val origin = Vec3(0.5, 129.52, 0.5)

    @Test
    fun reconstructLatestVerticalDisplacementAcrossSkippedUpdates() {
        for (initial in listOf(0.42, 0.84, -0.16, -0.72)) {
            var dy = initial
            var distance = 0.0
            for (step in 1..4) {
                distance += dy
                assertEquals(dy, PearlFlashSolver.lastVerticalStep(distance, step, 0.08), 1e-8)
                dy = (dy - 0.08) * 0.98f
            }
        }
    }

    @Test
    fun hitRunningJumperBeforeLandingFromDifferentLaunchVelocities() {
        // 先独立构造跑跳路径，前三刻为收包与出手时间，落地后不再提供命中窗口。
        var pos = Vec3(7.5, 128.0, 0.5)
        var dy = 0.42
        val boxes = buildList {
            for (step in 1..15) {
                pos = pos.add(0.0, dy, 0.28)
                if (pos.y <= 128.0) break
                if (step > 3) add(AABB.ofSize(pos.add(0.0, 0.9, 0.0), 0.6, 1.8, 0.6))
                dy = (dy - 0.08) * 0.98f
            }
        }
        for (motion in listOf(Vec3.ZERO, Vec3(0.0, 0.3332, 0.28), Vec3(0.0, -0.53, -0.15))) {
            val aim = assertNotNull(PearlFlashSolver.aim(origin, motion, boxes))
            var speed = Vec3.directionFromRotation(aim.pitch, aim.yaw).normalize().scale(1.5).add(motion)
            var from = origin
            val hit = boxes.withIndex().any { (index, box) ->
                speed = speed.subtract(0.0, 0.03, 0.0).scale(0.99f.toDouble())
                val to = from.add(speed)
                val intersects = box.inflate(((index - 1) / 20.0).coerceIn(0.0, 0.3)).clip(from, to).isPresent
                from = to
                intersects
            }
            assertTrue(hit, "motion=$motion")
        }
    }

    @Test
    fun reachTheLastAirborneSegmentOfASprintingJump() {
        var feet = Vec3(10.5, 128.7532, 1.06)
        var dy = 0.3332
        val boxes = buildList {
            repeat(9) { step ->
                dy = (dy - 0.08) * 0.98f
                feet = feet.add(0.0, dy, 0.28)
                if (step > 0) add(AABB.ofSize(feet.add(0.0, 0.9, 0.0), 0.6, 1.8, 0.6))
            }
        }
        val aim = assertNotNull(PearlFlashSolver.aim(origin, Vec3.ZERO, boxes))
        assertTrue(PearlFlashSolver.hits(origin, Vec3.ZERO, boxes, aim) { _, _, _ -> true })
    }

    @Test
    fun refuseLateBlockedAndMisdirectedShots() {
        val boxes = List(12) { AABB.ofSize(Vec3(10.5, 131.0, 0.5), 0.6, 1.8, 0.6) }
        assertNull(PearlFlashSolver.aim(origin, Vec3.ZERO, boxes.take(4)))
        val rotation = assertNotNull(PearlFlashSolver.aim(origin, Vec3.ZERO, boxes))
        fun hits(angle: Rotation, wall: Double) =
            PearlFlashSolver.hits(origin, Vec3.ZERO, boxes, angle) { _, to, _ -> to.x < wall }
        assertTrue(hits(rotation, 11.0))
        assertFalse(hits(rotation, 5.0))
        assertFalse(hits(Rotation(0f, 0f), 11.0))
    }
}
