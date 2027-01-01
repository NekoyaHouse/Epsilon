package com.github.epsilon.modules.impl.combat.elytracombat.helper

import com.github.epsilon.kernel.gameplay.rotation.Rotation
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MaceStrikePlannerTest {
    private val dive = MaceStrikePlanner.Flight(
        position = Vec3(0.0, 12.0, 0.0),
        velocity = Vec3(0.0, -1.4, 0.0),
        fallDistance = 4.0,
        lastRotation = Rotation(75f, 89f),
        body = AABB(-0.3, 0.0, -0.3, 0.3, 0.6, 0.3),
        eyeHeight = 0.4,
        strikeEyeHeight = 1.62,
        gravity = 0.08,
        target = Vec3.ZERO,
        targetBox = AABB(-0.3, 0.0, -0.3, 0.3, 1.8, 0.3),
        targetVelocity = Vec3.ZERO,
        range = 3.3,
        rocket = true,
    )

    @Test
    fun verticalDiveKeepsYawAndAllowsTimeToSwap() {
        val plan = assertNotNull(MaceStrikePlanner().update(dive) { emptyList() })
        assertEquals(75f, plan.rotation.yaw)
        assertEquals(90f, plan.rotation.pitch, 0.01f)
        assertTrue(plan.hitTicks in 4..6)
        assertNull(plan.controlVelocity)
    }

    @Test
    fun rejectsPreviouslyClearDiveAfterRoofAppears() {
        val planner = MaceStrikePlanner()
        assertNotNull(planner.update(dive) { emptyList() })
        assertNull(planner.update(dive) { if (it.y == 8) listOf(AABB(it)) else emptyList() })
    }

    @Test
    fun fallbackAimCanLookUpWithoutChangingDiveConstraint() {
        val target = Vec3(0.001, 10.0, 0.001)
        assertEquals(0f, MaceStrikePlanner.aim(target, 45f).pitch)
        val aim = MaceStrikePlanner.aim(target, 45f, downOnly = false)
        assertEquals(45f, aim.yaw)
        assertTrue(aim.pitch < -89f)
    }
}
