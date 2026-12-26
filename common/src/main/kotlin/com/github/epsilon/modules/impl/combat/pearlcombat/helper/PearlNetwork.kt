package com.github.epsilon.modules.impl.combat.pearlcombat.helper

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.ListenerOwner
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
import com.github.epsilon.kernel.jvm.NonNullContext
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket
import net.minecraft.network.protocol.game.ClientboundSetTimePacket
import net.minecraft.network.protocol.ping.ClientboundPongResponsePacket
import net.minecraft.network.protocol.ping.ServerboundPingRequestPacket
import net.minecraft.util.Util
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl
import net.minecraft.world.phys.Vec3
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.floor
import kotlin.math.roundToInt

/** 原版列表延迟每次保活只混入 1/4 的新样本。只接收本次探测的回包，过期后退回列表延迟。 */
internal class PearlLatency {
    private var sent: Long? = null
    private var received: Long? = null
    private val samples = ArrayDeque<Int>(3)

    @Synchronized
    fun request(now: Long): Boolean {
        if (sent?.let { now - it < 1_000 } == true) return false
        sent = now
        return true
    }

    @Synchronized
    fun reply(time: Long, now: Long) {
        if (time != sent || now - time !in 0..1_000 || (received ?: Long.MIN_VALUE) >= time) return
        if (measured(now) == null) samples.clear()
        if (samples.size == 3) samples.removeFirst()
        samples.addLast((now - time).toInt())
        received = now
    }

    @Synchronized
    fun measured(now: Long): Int? {
        val last = received ?: return null
        if (now - last !in 0..4_000) return null
        return samples.sorted()[(samples.size - 1) / 2]
    }
}

/** 从收到服务端快照到出手包抵达，包含快照下行、客户端等待和出手上行。 */
internal class PearlTiming(
    private val now: Long,
    private val tickMs: Double,
    val roundTripMs: Int,
    private val serverTick: Long?
) {
    private val networkTicks: Int get() = (roundTripMs / tickMs).roundToInt()

    // 自投的两次使用包走同一条上行链路。卡帧补 tick 时，用实际出手间隔避免多算或漏算。
    fun throwInterval(sent: Long): Int = ((now - sent).coerceAtLeast(0) / tickMs).roundToInt()

    /** 将网络快照和客户端正在模拟的珍珠放到同一时间轴。age 已包含本地飞行和位置同步。 */
    fun remainingTicks(spawn: PearlNetwork.Spawn?, age: Int?, gravity: Double): Int {
        if (spawn == null || age == null) return networkTicks
        val sync = spawn.motion
        if (sync == null) {
            if (now - spawn.received > 12 * tickMs) return networkTicks
            return sinceSpawn(spawn.received) - age
        }
        if (now - sync.received > 12 * tickMs) return networkTicks

        // 首次速度同步通常在第 1 刻，此后每 10 刻同步。按实际速度识别步数，兼容提前同步。
        var velocity = spawn.initial
        for (step in 1..64) {
            velocity = PearlChaseSolver.advance(velocity, gravity = gravity)
            // 生成和速度包都使用 LpVec3，各自有量化误差。
            if (velocity.distanceToSqr(sync.velocity) < InterceptSolver.MOTION_TOLERANCE_SQR) {
                return step + sinceUpdate(sync.received) - age
            }
        }
        return networkTicks
    }

    // 刻末生成的珍珠要到下一刻才首次移动。给首个速度包留出一刻和半刻抖动余量，
    // 没有速度同步的服务器随后仍可通过出生点推算。
    fun awaitingMotion(spawn: PearlNetwork.Spawn): Boolean =
        spawn.motion == null && now - spawn.received < tickMs * 1.5

    // 快照变更或跨刻才需要重新瞄准，避免把本地 tickCount 当作回推成功的飞行步数。
    fun snapshotTick(spawn: PearlNetwork.Spawn?): Int = when {
        spawn == null -> networkTicks
        spawn.motion == null -> sinceSpawn(spawn.received)
        else -> sinceUpdate(spawn.motion.received)
    }

    // 服务端在 tick 开头处理使用物品包，末尾才发出移动快照。优先在前半刻出手，
    // 较高延迟下给收发抖动多留一点余量。迟到的帧只重排一次，避免低帧率时一直等待。
    fun retryDelay(received: Long): Long {
        val elapsed = now - received + roundTripMs
        if (elapsed < 0 || elapsed > 12 * tickMs) return 0
        val phase = elapsed % tickMs
        val jitter = minOf(tickMs * 0.2, roundTripMs * 0.25)
        val padding = jitter * 0.25
        val wait = when {
            phase < padding -> padding - phase
            phase > tickMs * 0.5 - jitter -> tickMs - phase + padding
            else -> return 0
        }
        return wait.toLong() + 1
    }

    // 实体移动在服务端 tick 末尾同步。只计已经跨过的整刻，避免在临界点提前一刻。
    fun sinceUpdate(received: Long): Int =
        floor((now - received + roundTripMs).coerceAtLeast(0) / tickMs).toInt()

    // 生成包可在两刻之间单独到达。用最近的时间同步包定位下一刻，过期时按最近整刻估算。
    fun sinceSpawn(spawned: Long): Int {
        val reference = serverTick
        if (reference == null || spawned - reference !in 0..1_500) {
            return ((now - spawned + roundTripMs).coerceAtLeast(0) / tickMs).roundToInt()
        }
        return sinceUpdate(reference) - floor((spawned - reference) / tickMs).toInt()
    }
}

internal object PearlNetwork : ListenerOwner() {
    data class Motion(val velocity: Vec3, val received: Long)
    data class Spawn(val origin: Vec3, val initial: Vec3, val received: Long, val motion: Motion? = null) {
        // 原版先下发速度，再下发位置。如果首段位置尚未应用，从出生点重放时应使用初速度。
        fun velocityAt(position: Vec3, current: Vec3, gravity: Double): Vec3 {
            if (position != origin || current != motion?.velocity) return current
            val first = PearlChaseSolver.advance(initial, gravity = gravity)
            return if (first.distanceToSqr(current) < InterceptSolver.MOTION_TOLERANCE_SQR) initial else current
        }
    }

    private var users = 0

    @Volatile
    private var latency = PearlLatency()

    @Volatile
    private var serverTick: Long? = null
    private val spawns = ConcurrentHashMap<Int, Spawn>()

    init {
        safeEventHandler<ClientTickEvent.Pre>(EventPriority.HIGH) {
            if (connection.connection.isMemoryConnection || !connection.hasClientLoaded()) return@safeEventHandler
            val now = Util.getMillis()
            if (latency.request(now)) connection.send(ServerboundPingRequestPacket(now))
        }
        // 收包事件在网络线程触发，只保存包中的不可变数据。实体读取和轨迹推算都留在主线程。
        handler<PacketEvent.Receive>(EventPriority.LOWEST) { event ->
            if (event.isCancelled) return@handler
            when (val packet = event.packet) {
                is ClientboundPongResponsePacket -> latency.reply(packet.time, Util.getMillis())
                is ClientboundSetTimePacket -> serverTick = Util.getMillis()
                is ClientboundAddEntityPacket -> if (packet.type === EntityTypes.ENDER_PEARL) {
                    spawns[packet.id] = Spawn(Vec3(packet.x, packet.y, packet.z), packet.movement, Util.getMillis())
                }

                is ClientboundSetEntityMotionPacket -> spawns.computeIfPresent(packet.id) { _, spawn ->
                    spawn.copy(motion = Motion(packet.movement, Util.getMillis()))
                }
            }
        }
        handler<ClientEntityEvent.Added> {
            val pearl = it.entity as? ThrownEnderpearl ?: return@handler
            spawns.computeIfAbsent(pearl.id) { Spawn(pearl.position(), pearl.deltaMovement, Util.getMillis()) }
        }
        handler<ClientEntityEvent.Removed> { spawns.remove(it.entity.id) }
        handler<RespawnEvent> { reset() }
        handler<GameLeftEvent> { reset() }
    }

    fun acquire() {
        if (++users == 1) subscribe()
    }

    fun release() {
        if (--users == 0) {
            unsubscribe()
            reset()
        }
    }

    private fun reset() {
        latency = PearlLatency()
        serverTick = null
        spawns.clear()
    }

    fun spawn(id: Int) = spawns[id]

    context(nn: NonNullContext)
    fun timing(): PearlTiming? {
        if (nn.connection.connection.isMemoryConnection) return null
        return pearlTiming()
    }

    /** 房主使用内存连接，无网络往返时间，但客户端帧和内置服务器 tick 仍会错开。 */
    context(nn: NonNullContext)
    fun pearlTiming(): PearlTiming {
        val now = Util.getMillis()
        val tickMs = nn.level.tickRateManager().millisecondsPerTick().toDouble().coerceAtLeast(1.0)
        if (nn.connection.connection.isMemoryConnection) return PearlTiming(now, tickMs, 0, null)
        val ping = latency.measured(now) ?: nn.connection.getPlayerInfo(nn.player.uuid)?.latency?.takeIf { it > 0 }
        ?: nn.connection.serverData?.ping?.coerceIn(0L, 1_000L)?.toInt() ?: 0
        return PearlTiming(now, tickMs, ping.coerceIn(0, 1_000), serverTick)
    }
}
