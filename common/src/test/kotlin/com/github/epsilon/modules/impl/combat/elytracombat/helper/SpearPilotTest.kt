package com.github.epsilon.modules.impl.combat.elytracombat.helper

import com.github.epsilon.kernel.gameplay.rotation.Rotation
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpearPilotTest {
    private val body = AABB(-0.3, 0.0, -0.3, 0.3, 0.6, 0.3)
    private val start = Vec3(0.5, 0.5, 0.5)
    private val cruise = Vec3(1.65, 0.0, 0.0)

    private fun terrain(vararg obstacles: AABB) = FlightSpace { from, to ->
        val box = body.move(from).expandTowards(to.subtract(from))
        box.minY >= 0 && obstacles.none { box.intersects(it) }
    }

    @Test
    fun accountsForTheRocketAfterTheFirstGlideStep() {
        val wall = AABB(3.0, 0.0, -2.0, 4.0, 8.0, 2.0)
        val space = terrain(wall)
        val pilot = SpearPilot(space, start, Vec3.ZERO, 0.08, true)
        assertTrue(pilot.clearAhead(Vec3.X_AXIS, 2))
        assertFalse(pilot.clearAhead(Vec3.X_AXIS, 4))
        assertTrue(SpearPilot(space, start, Vec3.ZERO, 0.08, false).clearAhead(Vec3.X_AXIS, 4))
    }

    @Test
    fun rejectsDiveWhenThereIsNoRoomToRecover() {
        val pilot = SpearPilot(terrain(), start, Vec3(0.6, -0.3, 0.0), 0.08, true)
        assertFalse(pilot.canPullOut(Rotation(-90f, 60f)))
        assertTrue(SpearPilot(terrain(), start, cruise, 0.08, true).canPullOut(Rotation(-90f, 0f)))
    }

    @Test
    fun choosesAnOpenExitBeforeBoostRunsOut() {
        val space = terrain(AABB(7.0, 0.0, -8.0, 9.0, 16.0, 8.0))
        val pilot = SpearPilot(space, start, cruise, 0.08, true)
        assertTrue(pilot.exitDirection().dot(Vec3.X_AXIS) <= 0.0)
    }

    @Test
    fun holdsRecoveryWhenTheCameraPointsDownAndBoostIsActive() {
        val pilot = SpearPilot(terrain(), start.add(0.0, 18.0, 0.0), cruise, 0.08, true)
        assertFalse(pilot.canHandBack(Vec3.Y_AXIS.reverse()))
        assertTrue(pilot.canHandBack(Vec3.X_AXIS))
    }

    @Test
    fun leavesTheRoofBeforeClimbing() {
        val space = terrain(AABB(-2.0, 2.0, -4.0, 8.0, 3.0, 4.0))
        var position = start
        var motion = cruise
        repeat(10) {
            val pilot = SpearPilot(space, position, motion, 0.08, true)
            val aim = pilot.escape(Vec3.X_AXIS)
            val step = pilot.next(aim)
            val next = position.add(step)
            assertTrue(space.sweep(position, next), "Collision at $position -> $next")
            position = next
            motion = step.scale(0.5).add(Vec3.directionFromRotation(aim.pitch, aim.yaw).scale(0.85))
        }
        assertTrue(position.x > 8.0 && position.y > 3.0)
    }
}
