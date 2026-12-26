package com.github.epsilon.modules.impl.combat.pearlcombat

import com.github.epsilon.modules.impl.combat.pearlcombat.helper.InterceptSolver
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.PearlFlashSolver
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.PearlLatency
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.PearlNetwork.Motion
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.PearlNetwork.Spawn
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.PearlTiming
import io.netty.buffer.Unpooled
import net.minecraft.network.LpVec3
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PearlNetworkTest {
    private val eye = Vec3(0.5, 129.62, 0.5)
    private val origin = Vec3(9.5, 129.52, -12.0)
    private val initial = Vec3(0.0, 0.16, 1.48)
    private val path = buildList {
        add(origin)
        var speed = initial
        repeat(40) {
            speed = speed.subtract(0.0, 0.03, 0.0).scale(0.99f.toDouble())
            add(last().add(speed))
        }
    }

    private fun packed(velocity: Vec3): Vec3 {
        val buffer = Unpooled.buffer()
        try {
            LpVec3.write(buffer, velocity)
            return LpVec3.read(buffer)
        } finally {
            buffer.release()
        }
    }

    private val spawn = Spawn(origin, packed(initial), 1_010)
    private val update = spawn.copy(motion = Motion(packed(path[1].subtract(origin)), 1_050))

    @Test
    fun rejectStaleUnmatchedAndDuplicatePongs() {
        val latency = PearlLatency()
        assertTrue(latency.request(100))
        assertFalse(latency.request(150))
        latency.reply(95, 160)
        assertNull(latency.measured(164))
        latency.reply(100, 200)
        latency.reply(100, 350)
        assertEquals(100, latency.measured(450))
        assertNull(latency.measured(4_201))
        assertTrue(latency.request(5_000))
        latency.reply(5_000, 5_045)
        assertEquals(45, latency.measured(5_050))
    }

    @Test
    fun tolerateAnIsolatedSpikeAndTrackALastingIncrease() {
        val latency = PearlLatency()
        for ((i, ms) in listOf(95, 100, 370, 182, 178, 180).withIndex()) {
            val now = 1_000L * i
            assertTrue(latency.request(now))
            latency.reply(now, now + ms)
            if (i == 2) assertEquals(100, latency.measured(now + ms))
        }
        assertEquals(180, latency.measured(5_200))
    }

    @Test
    fun useTheSameServerSegmentBeforeAndAfterLocalMovement() {
        // 1 010 ms 生成，1 050 ms 第一次移动，1 070 ms 出手，100 ms 后服务器已走了三步。
        val time = PearlTiming(1_070, 50.0, 100, 1_000)
        for ((snapshot, age) in listOf(spawn to 0, update to 0, update to 1, update to 2)) {
            val lead = time.remainingTicks(snapshot, age, 0.03)
            assertEquals(3, age + lead)
        }
        // 后续位置同步不能把已经飞过的十刻再补一次。
        val later = update.copy(motion = Motion(packed(path[11].subtract(path[10])), 1_550))
        assertEquals(2, PearlTiming(1_560, 50.0, 100, null).remainingTicks(later, 11, 0.03))
    }

    @Test
    fun neverApplyTheFirstGravityStepTwiceWhenUpdatesAreSplit() {
        val first = assertNotNull(update.motion).velocity
        val velocity = update.velocityAt(origin, first, 0.03)
        val destination = origin.add(velocity.subtract(0.0, 0.03, 0.0).scale(0.99f.toDouble()))
        assertTrue(destination.distanceTo(path[1]) < 0.0002)
        assertEquals(first, update.velocityAt(path[1], first, 0.03))
        assertEquals(Vec3.ZERO, update.velocityAt(origin, Vec3.ZERO, 0.03))
    }

    @Test
    fun selfThrowIncludesTheWaitForSpawnOnlyOnce() {
        for (rtt in listOf(0, 55, 140, 195)) {
            val timing = PearlTiming(1_201, 50.0, rtt, 1_000)
            val elapsed = timing.throwInterval(1_000)
            val first = assertNotNull(update.motion).velocity
            val chase = assertNotNull(InterceptSolver.chaseTiming(origin, path[1], first, 0.03, elapsed))
            assertEquals(4, chase.age + chase.lead - 1)
        }
    }

    @Test
    fun discardStaleTickPhaseAndRespectConfiguredTickRate() {
        assertEquals(2, PearlTiming(1_032, 50.0, 85, 1_000).sinceSpawn(1_030))
        assertEquals(1, PearlTiming(5_032, 50.0, 60, 1_000).sinceSpawn(5_030))
        assertEquals(1, PearlTiming(1_060, 100.0, 100, null).remainingTicks(update, 1, 0.03))
        assertEquals(0, PearlTiming(1_060, 50.0, 0, null).remainingTicks(update, 1, 0.03))
        val deflected = update.copy(motion = Motion(Vec3(0.0, 0.0, -0.65), 1_050))
        assertEquals(2, PearlTiming(1_060, 50.0, 100, null).remainingTicks(deflected, 4, 0.03))
    }

    @Test
    fun crossingMissesWithLocalTimingAndHitsOnTheServerTimeline() {
        // 用服务器上完整的珍珠轨迹验证风弹的实际入射段。旧逻辑固定 lead = 1。
        fun hits(localAge: Int, lead: Int): Boolean {
            val shot = assertNotNull((localAge until path.lastIndex).firstNotNullOfOrNull { age ->
                val ticks = InterceptSolver.flightTicks(age - localAge, lead)
                InterceptSolver.intercept(eye, Vec3.ZERO, ticks, path[age], path[age + 1], age)
            })
            val velocity = Vec3.directionFromRotation(shot.rotation.pitch, shot.rotation.yaw).normalize().scale(1.5)
            val center = eye.add(velocity.scale(shot.ticks.toDouble())).add(0.0, 0.00625, 0.0)
            val age = 3 + shot.ticks
            val margin = ((age - 1) / 20.0).coerceIn(0.0, 0.3)
            return AABB.ofSize(center, 0.3125, 0.3125, 0.3125).inflate(margin).clip(path[age], path[age + 1]).isPresent
        }
        val time = PearlTiming(1_060, 50.0, 100, 1_000)
        assertFalse(hits(1, 1))
        for (localAge in 0..2) {
            assertTrue(hits(localAge, 1 + time.remainingTicks(update, localAge, 0.03)), "age=$localAge")
        }
    }

    @Test
    fun leadASprintingJumperByBothNetworkTransitAndLocalWait() {
        var feet = Vec3(7.5, 128.0, 0.5)
        var dy = 0.42
        val boxes = buildList {
            repeat(11) {
                feet = feet.add(0.0, dy, 0.28)
                add(AABB.ofSize(feet.add(0.0, 0.9, 0.0), 0.6, 1.8, 0.6))
                dy = (dy - 0.08) * 0.98f
            }
        }
        val from = eye.subtract(0.0, 0.1, 0.0)
        val expected = boxes.drop(4)
        val timing = PearlTiming(1_110, 50.0, 150, null)
        fun hits(lead: Int): Boolean {
            val rotation = assertNotNull(PearlFlashSolver.aim(from, Vec3.ZERO, boxes.drop(lead)))
            return PearlFlashSolver.hits(from, Vec3.ZERO, expected, rotation) { _, _, _ -> true }
        }
        assertFalse(hits(1))
        assertTrue(hits(timing.sinceUpdate(1_050)))
    }
}
