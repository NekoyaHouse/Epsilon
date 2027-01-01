package com.github.epsilon.kernel.gameplay.movement

import com.github.epsilon.kernel.gameplay.entity.movement.FlightPhysics
import net.minecraft.world.phys.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals

class FlightPhysicsTest {
    @Test
    fun levelFlightConvertsSomeDescentToForwardSpeedBeforeDrag() {
        val step = FlightPhysics.glide(Vec3.X_AXIS, Vec3.X_AXIS, 0.08)
        assertEquals(1.0018 * 0.99f, step.x, 1e-10)
        assertEquals(-0.018 * 0.98f, step.y, 1e-10)
        assertEquals(0.0, step.z)
    }

    @Test
    fun rocketRedirectsInertiaTowardsView() {
        val velocity = FlightPhysics.boost(Vec3(1.6, -0.5, 0.0), Vec3.Z_AXIS)
        assertEquals(Vec3(0.8, -0.25, 0.85), velocity)
    }

    @Test
    fun recoversVerticalVelocityAcrossJumpApexAndFall() {
        for (initial in listOf(0.15, -0.6)) {
            var step = initial
            var distance = 0.0
            for (ticks in 1..5) {
                distance += step
                assertEquals(step, FlightPhysics.lastVerticalStep(distance, ticks, 0.08), 1e-10)
                step = (step - 0.08) * 0.98f
            }
        }
    }
}
