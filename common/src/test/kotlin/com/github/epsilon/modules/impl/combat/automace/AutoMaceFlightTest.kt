package com.github.epsilon.modules.impl.combat.automace

import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AutoMaceFlightTest {
    private val target = AABB(-0.3, 0.0, -0.3, 0.3, 1.8, 0.3)

    @Test
    fun keepsAltitudeUntilCloseEnoughAndPullsUpIfTargetEscapes() {
        assertFalse(dive(55.0, 18.0))
        assertFalse(dive(55.0, 4.0, overhead = true))
        assertTrue(dive(15.0, 18.0))
        assertTrue(dive(8.0, 8.0, striking = true))
        assertFalse(dive(20.0, 8.0, striking = true))
    }

    @Test
    fun levelsOffForTheLongApproach() {
        val climb = AutoMaceFlight.approachPitch(0.0, 15.0, 60.0)
        val cruise = AutoMaceFlight.approachPitch(15.0, 15.0, 60.0)
        assertTrue(climb in -60f..-45f)
        assertTrue(cruise in -5f..0f)
    }

    @Test
    fun keepsElytraOnForShallowLongRangeMisses() {
        // 60 格和 95 格起飞时，旧逻辑在这些位置只依据高差卸下了鞘翅。
        assertFalse(canSwap(12.50, 4.76, Vec3(1.61, -0.60, 0.0)))
        assertFalse(canSwap(14.51, 4.46, Vec3(1.65, -0.51, 0.0), strict = true))
    }

    @Test
    fun requiresAnAirborneInterceptWithTheMovingBox() {
        val velocity = Vec3(1.06, -1.34, 0.0)
        assertTrue(canSwap(4.0, 5.4, velocity))
        assertFalse(canSwap(4.0, 5.4, velocity, targetMotion = Vec3(1.0, 0.0, 0.0)))
        assertFalse(canSwap(1.0, 1.0, velocity))
        assertFalse(canSwap(1.0, 1.0, Vec3(0.0, 0.5, 0.0)))
    }

    @Test
    fun strictSwapAllowsAnExtraTickOfLead() {
        val velocity = Vec3(1.0, -1.3, 0.0)
        assertFalse(canSwap(5.6, 6.9, velocity))
        assertTrue(canSwap(5.6, 6.9, velocity, strict = true))
    }

    private fun dive(distance: Double, altitude: Double, striking: Boolean = false, overhead: Boolean = false) =
        AutoMaceFlight.shouldDive(distance, altitude, 15.0, striking, 3.0, overhead)

    private fun canSwap(
        distance: Double,
        height: Double,
        velocity: Vec3,
        strict: Boolean = false,
        targetMotion: Vec3 = Vec3.ZERO,
    ) = AutoMaceFlight.canSwap(
        Vec3(-distance, height, 0.0), velocity, 0.08, 1.62, target, targetMotion, 3.0, strict
    )
}
