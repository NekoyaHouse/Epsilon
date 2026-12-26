package com.github.epsilon.modules.impl.combat.pearlcombat

import com.github.epsilon.modules.impl.combat.pearlcombat.helper.InterceptSolver
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.PearlFlight
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.PearlLatency
import net.minecraft.world.phys.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PearlLatencyTest {
    @Test
    fun splitSpawnAndMotionAgreeOnTheServerCollisionTick() {
        // 35 ms 往返实测。生成后 26.5 ms 收到第一次同步，再过 47.8 ms 发射。
        // 风弹首次移动时服务端珍珠年龄为 4，下一段才会撞到移动了一步的风弹。
        val origin = Vec3(18.7, 129.52, 3.5)
        val initial = Vec3(-1.4635903, 0.2962827, 0.0006104)
        val velocity = Vec3(-1.448941, 0.263566, 0.0006104)
        val first = origin.add(velocity)
        val secondVelocity = velocity.subtract(0.0, 0.03, 0.0).scale(0.99f.toDouble())
        val spawn = PearlFlight.Sync(origin, initial, received = 0L)
        val motion = spawn.copy(velocity = velocity, received = 26_500_000L)
        fun estimate(sync: PearlFlight.Sync, base: Vec3, current: Vec3) =
            assertNotNull(sync.estimate(base, current, 0.03, 74_300_000L, 50_000_000L, 0.7))

        val before = estimate(spawn, origin, initial)
        val synced = estimate(motion, first, velocity)
        val advanced = estimate(motion, first, secondVelocity)
        assertEquals(1, InterceptSolver.flightTicks(4, before.lead))
        assertEquals(1, InterceptSolver.flightTicks(3, synced.lead))
        assertEquals(1, InterceptSolver.flightTicks(2, advanced.lead))
        assertEquals(40.7, synced.remainingTicks * 50, 1.0e-6)
        assertEquals(before.remainingTicks, advanced.remainingTicks, 1.0e-6)
    }

    @Test
    fun nextTrackingUpdateDoesNotAddTheFirstTenTicksTwice() {
        var velocity = Vec3(0.01, 0.24, 1.47)
        var position = Vec3.ZERO
        repeat(11) {
            velocity = velocity.subtract(0.0, 0.03, 0.0).scale(0.99f.toDouble())
            position = position.add(velocity)
        }
        val sync = PearlFlight.Sync(Vec3.ZERO, velocity, received = 526_000_000L, spawned = 0L)
        val estimate = assertNotNull(sync.estimate(position, velocity, 0.03, 530_000_000L, 50_000_000L, 0.7))
        assertEquals(2, estimate.lead)
        assertEquals(35.0, estimate.remainingTicks * 50, 1.0e-6)
    }

    @Test
    fun lateSpawnUsesOnlyRecentTickReference() {
        // 整刻后才首次移动，近期风弹包比该次同步早 25 ms 加若干整刻。
        val first = Vec3(-1.46, 0.235, 0.01)
        val sync = PearlFlight.Sync(Vec3.ZERO, first, received = 5_050_000_000L, spawned = 5_000_000_000L)
        fun lead(wind: Long?) = sync.estimate(first, first, 0.03, 5_055_000_000L, 50_000_000L, 0.7, wind)?.lead
        assertEquals(2, lead(4_025_000_000L))
        assertEquals(1, lead(1_025_000_000L))
        assertEquals(1, lead(null))
    }

    @Test
    fun jitterShorteningTheFirstIntervalDoesNotAdvanceCrossingByOneTick() {
        // 抖动测试中的刻末横穿。实测两包间隔 42.79 ms，风弹第一次移动时珍珠年龄为 3。
        val first = Vec3(0.0, 0.24, 1.45)
        val sync = PearlFlight.Sync(Vec3.ZERO, first, received = 1_042_790_000L, spawned = 1_000_000_000L)
        val estimate = assertNotNull(sync.estimate(
            first, first, 0.03, 1_095_020_000L, 50_000_000L, 0.7, windTime = 493_000_000L
        ))
        assertEquals(1, InterceptSolver.flightTicks(2, estimate.lead))
    }

    @Test
    fun crossingPearlUsesMeasuredRoundTripWhenTabStillShowsZero() {
        // 35 ms 往返测试中的横穿样本。收包后 34.86 ms 出手，服务端此时已多走一步。
        val latency = PearlLatency()
        assertTrue(latency.request(1000))
        latency.receive(1000, 1035)
        val velocity = Vec3(0.00366233, 0.246475, 1.45138253)
        val measured = latency.millis(1100, 0)
        val estimate = assertNotNull(
            InterceptSolver.estimate(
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
