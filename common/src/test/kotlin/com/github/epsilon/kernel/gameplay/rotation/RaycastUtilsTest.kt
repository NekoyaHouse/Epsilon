package com.github.epsilon.kernel.gameplay.rotation

import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RaycastUtilsTest {
    private val eye = Vec3(0.0, 1.62, 0.0)

    @Test
    fun `configured attack range includes both end faces at six blocks`() {
        val front = AABB(-0.3, 0.0, 6.0, 0.3, 1.8, 6.6)
        val back = AABB(-0.3, 0.0, -6.6, 0.3, 1.8, -6.0)
        assertEquals(6.0, RaycastUtils.clipBox(eye, Vec3.Z_AXIS, front, 6.0)?.z)
        assertEquals(-6.0, RaycastUtils.clipBox(eye, Vec3.Z_AXIS.reverse(), back, 6.0)?.z)
        assertNull(RaycastUtils.clipBox(eye, Vec3.Z_AXIS, front, 5.99999))
    }

    @Test
    fun `a target inside search range still needs an in-range ray intersection`() {
        val target = AABB(-0.3, 0.0, 5.7, 0.3, 1.8, 6.3)
        assertNull(RaycastUtils.clipBox(eye, Vec3.Z_AXIS, target, 3.0))
        assertNull(RaycastUtils.clipBox(eye, Vec3.X_AXIS, target, 6.0))
        assertEquals(5.7, RaycastUtils.clipBox(eye, Vec3.Z_AXIS, target, 6.0)?.z)
    }

    @Test
    fun `closest point can be in reach even when the center ray falls short`() {
        val box = AABB(1.0, 0.0, 5.9, 1.6, 1.8, 6.5)
        val near = RaycastUtils.nearestPoint(eye, box)
        assertNull(RaycastUtils.clipBox(eye, box.center.subtract(eye), box, 6.0))
        assertNotNull(RaycastUtils.clipBox(eye, near.subtract(eye), box, 6.0))
        assertNull(RaycastUtils.clipBox(eye, near.subtract(eye), box, 5.98))
    }
}
