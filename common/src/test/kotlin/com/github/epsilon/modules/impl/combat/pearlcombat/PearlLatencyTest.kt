package com.github.epsilon.modules.impl.combat.pearlcombat

import net.minecraft.world.phys.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PearlLatencyTest {
    @Test
    fun crossingPearlUsesMeasuredRoundTripWhenTabStillShowsZero() {
        // 35 ms 往返测试中的横穿样本。收包后 34.86 ms 出手，服务端此时已多走一步。
        val latency = PearlLatency()
        assertTrue(latency.request(1000))
        latency.receive(1000, 1035)
        val velocity = Vec3(0.00366233, 0.246475, 1.45138253)
        val measured = latency.millis(1100, 0)
        val estimate = assertNotNull(InterceptSolver.estimate(
            Vec3.ZERO, velocity, velocity, 0.03, 34.86 / 50, measured / 50.0
        ))
        // 同步时珍珠年龄为 1，风弹走完 1 步时服务端记录珍珠年龄为 3。
        assertEquals(1, InterceptSolver.flightTicks(2, estimate.lead))
    }

    @Test
    fun rejectUnmatchedRepliesAndExpireMeasurements() {
        val latency = PearlLatency()
        assertTrue(latency.request(1000))
        assertFalse(latency.request(1050))
        latency.receive(999, 1090)
        assertEquals(25L, latency.millis(1090, 25))
        latency.receive(1000, 1095)
        latency.receive(1000, 1195)
        assertEquals(95L, latency.millis(1200, 25))
        assertEquals(25L, latency.millis(4200, 25))
        assertTrue(latency.request(4300))
        latency.clear()
        latency.receive(4300, 4335)
        assertEquals(15L, latency.millis(4400, 15))
    }

    @Test
    fun ignoreOneSpikeButFollowASustainedChange() {
        val latency = PearlLatency()
        fun sample(time: Long, delay: Long): Long {
            assertTrue(latency.request(time))
            latency.receive(time, time + delay)
            return latency.millis(time + delay, 0)
        }
        sample(1000, 35)
        sample(2000, 36)
        assertEquals(36L, sample(3000, 165))
        assertEquals(36L, sample(4000, 34))
        assertEquals(35L, sample(5000, 35))
        assertEquals(35L, sample(6000, 80))
        assertEquals(80L, sample(7000, 81))
    }
}
