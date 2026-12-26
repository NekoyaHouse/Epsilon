package com.github.epsilon.modules.impl.combat.automace

import com.github.epsilon.kernel.gameplay.rotation.Rotation
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AutoMaceStrikePlannerTest {
    private val planner = AutoMaceStrikePlanner()
    private val dive = AutoMaceStrikePlanner.Flight(
        position = Vec3(0.0, 16.0, 0.0),
        velocity = Vec3(0.0, -1.0, 0.0),
        fallDistance = 3.0,
        lastRotation = Rotation(0f, 90f),
        body = AABB(-0.4, -0.1, -0.4, 0.4, 0.7, 0.4),
        eyeHeight = 0.4,
        gravity = 0.08,
        target = Vec3.ZERO,
        targetBox = AABB(-0.3, 0.0, -0.3, 0.3, 1.8, 0.3),
        targetVelocity = Vec3.ZERO,
        range = 3.0,
        control = AutoMaceStrikePlanner.Control(1.6, 0.6, 0.0),
    )

    @Test
    fun directDescentUsesEyeToHitboxDistance() {
        val plan = assertNotNull(planner.update(dive) { emptyList() })
        assertEquals(20, plan.hitTicks)
        assertEquals(-0.6, assertNotNull(plan.controlVelocity).y)
        val inReach = dive.copy(position = Vec3(0.0, 4.39, 0.0))
        assertEquals(0, planner.update(inReach) { emptyList() }?.hitTicks)
    }

    @Test
    fun rejectsDiveWhenOnlyTheSwapTickIsInReach() {
        val tooFast = dive.copy(position = Vec3(0.0, 5.4, 0.0), velocity = Vec3(0.0, -2.9, 0.0))
        assertNull(planner.update(tooFast) { pos -> if (pos.y == -1) listOf(AABB(pos)) else emptyList() })
    }

    @Test
    fun validatesStandingEyeHeightAfterRemovingElytra() {
        val sideways = dive.copy(position = Vec3(0.0, 5.4, 0.0), velocity = Vec3(0.78, -0.6, 0.0))
        assertEquals(2, planner.update(sideways) { emptyList() }?.hitTicks)
        planner.reset()
        assertNull(planner.update(sideways.copy(strikeEyeHeight = 1.62)) { emptyList() })
    }

    @Test
    fun rocketAndGlideProduceDifferentArrivalTimes() {
        val freeFlight = dive.copy(control = null)
        val glide = assertNotNull(planner.update(freeFlight) { emptyList() })
        val rocket = assertNotNull(planner.update(freeFlight.copy(rocket = true)) { emptyList() })
        val boost = assertNotNull(planner.update(freeFlight.copy(rocket = true, boostCutoff = 10.0)) { emptyList() })
        assertNull(rocket.controlVelocity)
        assertTrue(rocket.hitTicks in 1 until glide.hitTicks)
        assertTrue(boost.hitTicks in 1..rocket.hitTicks)
    }

    @Test
    fun searchesForAWaypointAndResetsBetweenTargets() {
        val offset = dive.copy(position = Vec3(0.2, 16.0, 0.0))
        fun obstacle(pos: BlockPos) =
            if (pos.y == 8 && pos.x in -1..0 && pos.z in -1..0) listOf(AABB(pos)) else emptyList()
        repeat(4) { assertNull(planner.update(offset, ::obstacle)) }
        val plan = assertNotNull(planner.update(offset, ::obstacle))
        assertTrue(plan.hitTicks in 1..80)
        assertTrue(assertNotNull(plan.controlVelocity).x > 0.0)
        planner.reset()
        assertNull(planner.update(offset, ::obstacle))
    }

    @Test
    fun rejectsSolidCeilingAndRefreshesCollisionsEachTick() {
        repeat(6) {
            assertNull(planner.update(dive) { pos -> if (pos.y == 8) listOf(AABB(pos)) else emptyList() })
        }
        assertNotNull(planner.update(dive) { emptyList() })
    }

    @Test
    fun leadsMovingTarget() {
        val moving = dive.copy(position = Vec3(-5.0, 16.0, 0.0), targetVelocity = Vec3(0.35, 0.0, 0.0))
        val plan = assertNotNull(planner.update(moving) { emptyList() })
        assertTrue(plan.hitTicks in 1..80)
        assertTrue(assertNotNull(plan.controlVelocity).x > 0.0)
    }

    @Test
    fun clampsHorizontalSpeedOfAnApproachingTarget() {
        val freeFlight = dive.copy(position = Vec3(10.0, 16.0, 0.0), control = null, rocket = true, strikeEyeHeight = 1.62)
        fun hitTicks(speed: Double): Int {
            planner.reset()
            val flight = freeFlight.copy(targetVelocity = Vec3(speed, 0.0, 0.0))
            // 高速接近时卸下鞘翅后可能交错而过，允许规划器完成首轮航点搜索。
            return assertNotNull((1..5).firstNotNullOfOrNull { planner.update(flight) { emptyList() } }).hitTicks
        }
        val ticks = hitTicks(1.0)
        assertTrue(ticks in 1..80)
        assertEquals(ticks, hitTicks(8.0))
    }

    @Test
    fun doesNotReportAnImmediateHitWhenTargetOutrunsTheDive() {
        val fleeing = dive.copy(
            position = Vec3(-5.0, 16.0, 0.0),
            targetVelocity = Vec3(1.0, 0.0, 0.0),
            control = null,
            rocket = true,
        )
        repeat(4) { assertNull(planner.update(fleeing) { emptyList() }) }
        val fallback = assertNotNull(planner.update(fleeing) { emptyList() })
        assertTrue(fallback.hitTicks > 2)
        assertTrue(fallback.rotation.yaw.isFinite() && fallback.rotation.pitch in 0f..90f)
    }
}
