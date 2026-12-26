package com.github.epsilon.modules.impl.combat.pearlcombat

import com.github.epsilon.modules.impl.combat.pearlcombat.helper.InterceptSolver
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PearlCatchTest {
    @Test
    fun distinguishSpawnAndFirstSyncBeforeFirstLocalTick() {
        // 内置服务器实测。两种状态的本地 tickCount 均为 0。
        val origin = Vec3(0.5, 129.52, 2.486267)
        val velocity = Vec3(-0.006470, 0.732711, 1.553073)
        val synced = Vec3(0.493652, 130.215576, 4.023682)
        val first = Vec3(-0.006379, 0.695630, 1.537511)
        assertEquals(InterceptSolver.ChaseTiming(0, 2), InterceptSolver.chaseTiming(origin, origin, velocity, 0.03, 1))
        assertEquals(InterceptSolver.ChaseTiming(1, 1), InterceptSolver.chaseTiming(origin, synced, first, 0.03, 1))
        assertEquals(InterceptSolver.ChaseTiming(1, 3), InterceptSolver.chaseTiming(origin, synced, first, 0.03, 3))
        assertNull(InterceptSolver.chaseTiming(origin, synced, first.scale(0.8), 0.03, 3))
    }

    @Test
    fun shallowThrowOnlyBecomesReachableAfterLanding() {
        val look = Vec3.directionFromRotation(-20f, 87f)
        val falling = Vec3(-0.15598, -0.65171, 0.04395)
        val landed = Vec3(-0.15598, 0.0, 0.04395)
        assertFalse(InterceptSolver.canCatchAfterLanding(look, falling, 1.35373, 1.62, 2))
        assertTrue(InterceptSolver.canCatchAfterLanding(look, landed, 0.0, 1.62, 2))
        val steep = Vec3.directionFromRotation(-48f, 18f)
        assertTrue(InterceptSolver.canCatchAfterLanding(steep, falling, 1.35373, 1.62, 2))
    }

    @Test
    fun fastDropLosesItsOnlyWindowWhenTheWindIsOneTickLater() {
        val look = Vec3.directionFromRotation(-48f, 18f)
        val falling = Vec3(0.0, -1.302977, 0.0)
        assertTrue(InterceptSolver.canCatchAfterLanding(look, falling, 2.845859, 1.62, 3))
        assertFalse(InterceptSolver.canCatchAfterLanding(look, falling, 2.845859, 1.62, 4))
        assertTrue(InterceptSolver.canCatchAfterLanding(look, Vec3.ZERO, 0.0, 1.62, 2))
    }

    @Test
    fun replaySelfThrowsWithDifferentVelocitiesAtWindRelease() {
        // 服务端第一步的终点、速度，以及发射风弹时客户端的眼睛位置和上一刻位移。
        replay(
            Vec3(0.493621, 130.215630, 4.023778), Vec3(-0.006379, 0.695630, 1.537511),
            Vec3(0.5, 129.62, 2.765857), Vec3(0.0, 0.0, 0.279590)
        )
        replay(
            Vec3(0.508639, 131.315698, 1.952222), Vec3(0.008639, 1.042498, 1.285260),
            Vec3(0.5, 130.621336, 0.666961), Vec3(0.0, 0.248136, 0.0)
        )
        replay(
            Vec3(1.535713, 165.684725, 6.998788), Vec3(0.139706, 0.566280, 2.160418),
            Vec3(1.521092, 165.207222, 5.639681), Vec3(0.125085, -0.011223, 0.801311)
        )
        replay(
            Vec3(-0.123018, 166.005835, 1.205318), Vec3(-0.623018, 0.595387, 0.705318),
            Vec3(0.5, 164.925438, 0.5), Vec3(0.0, -0.585009, 0.0)
        )
        replay(
            Vec3(0.858778, 130.735575, 1.197036), Vec3(0.358778, 1.215575, 0.697036),
            Vec3(0.5, 129.62, 0.5), Vec3.ZERO, delay = 3
        )
    }

    @Test
    fun replayAfterLandingWithHorizontalInertia() {
        // 下落中投珠，风弹出手前落地。原版保留水平惯性，最后一小段下落位移不再计入初速度。
        val displacement = Vec3(0.08, -0.65373, 0.15)
        val motion = InterceptSolver.inherited(displacement, grounded = true)
        assertEquals(Vec3(0.08, 0.0, 0.15), motion)
        replay(
            Vec3(0.178711, 131.837891, 1.549561), Vec3(-0.321309, 0.427394, 1.049503),
            Vec3(0.74, 129.62, 0.95), motion, delay = 3
        )
    }

    private fun replay(first: Vec3, speed: Vec3, eye: Vec3, movement: Vec3, delay: Int = 1) {
        val origin = first.subtract(speed)
        var velocity = speed
        var pos = first
        val path = listOf(origin, first) + List(32) {
            velocity = velocity.subtract(0.0, 0.03, 0.0).scale(0.99f.toDouble())
            pos = pos.add(velocity)
            pos
        }
        val lead = assertNotNull(InterceptSolver.chaseTiming(origin, first, speed, 0.03, delay)).lead
        val shot = assertNotNull((1 until path.lastIndex).mapNotNull { age ->
            val ticks = InterceptSolver.flightTicks(age - 1, lead)
            InterceptSolver.solve(eye, movement, ticks, path[age], path[age + 1], age, chase = true)
        }.maxByOrNull { it.clearance / it.ticks }, "velocity=$speed")

        // 从旋转独立还原风弹。第 k 步后必须处于服务端下一段珍珠的入射路径上。
        val direction = Vec3.directionFromRotation(shot.rotation.pitch, shot.rotation.yaw).normalize()
        val wind = eye.add(direction.scale(1.5).add(movement).scale(shot.ticks.toDouble()))
        val age = delay + shot.ticks
        val margin = ((age - 1) / 20.0).coerceIn(0.0, 0.3)
        val box = AABB.ofSize(wind.add(0.0, 0.00625, 0.0), 0.3125, 0.3125, 0.3125).inflate(margin)
        assertTrue(box.clip(path[age], path[age + 1]).isPresent, "velocity=$speed, shot=$shot")
    }

    @Test
    fun cannotOvertakeLevelThrowBeforeItReachesGround() {
        val eye = Vec3(0.0, 1.62, 0.0)
        var pos = Vec3(0.0, 1.52, 0.0)
        var velocity = Vec3(0.0, 0.0, 1.5)
        for (age in 0..20) {
            velocity = velocity.subtract(0.0, 0.03, 0.0).scale(0.99f.toDouble())
            val next = pos.add(velocity)
            assertNull(InterceptSolver.solve(eye, Vec3.ZERO, age - 1, pos, next, age, chase = true))
            if (next.y <= 0.0) break
            pos = next
        }
    }
}
