package com.github.epsilon.modules.impl.combat.pearlcombat.helper

import com.github.epsilon.kernel.gameplay.entity.simulator.ProjectileEntitySimulator
import com.github.epsilon.kernel.jvm.NonNullContext
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.projectile.ProjectileUtil
import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.AbstractWindCharge
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.concurrent.ConcurrentHashMap

internal class PearlFlight {
    data class Sync(
        val origin: Vec3,
        val velocity: Vec3,
        val received: Long = System.nanoTime(),
        val spawned: Long = received
    ) {
        fun estimate(
            base: Vec3, current: Vec3, gravity: Double, release: Long, tickNanos: Long, pingTicks: Double,
            windTime: Long? = null
        ): InterceptSolver.Estimate? {
            val elapsed = (release - received).toDouble() / tickNanos
            val age = InterceptSolver.airTicks(origin, base, velocity, gravity, 32)
            // 玩家交互在服务端刻首处理，实体移动后才同步速度。同步已经包含的位移要扣除，
            // 但生成到同步之间的耗时仍会影响交互赶上哪一刻。
            val phase = when (age) {
                null -> 0.0
                0 -> if (received == spawned) 1.0 else 0.0
                else -> {
                    val delay = (received - spawned).toDouble() / tickNanos - (age - 1)
                    // 两包接近相隔整刻时可能是刻末生成。上下行抖动会让 50 ms 看起来只有 43 ms，优先用最近自己的风弹生成包定位刻首。没有参考时使用更窄的容差
                    when (delay) {
                        in 0.8..1.2 if windTime != null && received - windTime in 0L..3_000_000_000L ->
                            ((received - windTime).toDouble() / tickNanos % 1.0).takeIf { it < 0.9 } ?: 0.0

                        in 0.0..0.9 -> delay
                        else -> 0.0
                    }
                }
            }
            return InterceptSolver.estimate(base, velocity, current, gravity, elapsed, pingTicks + phase)
        }
    }

    private val syncs = ConcurrentHashMap<Int, Sync>()
    private val simulator = ProjectileEntitySimulator()

    fun receive(packet: Packet<*>) {
        when (packet) {
            is ClientboundAddEntityPacket -> if (packet.type === EntityTypes.ENDER_PEARL) {
                syncs[packet.id] = Sync(Vec3(packet.x, packet.y, packet.z), packet.movement)
            }

            is ClientboundSetEntityMotionPacket -> syncs.computeIfPresent(packet.id) { _, previous ->
                previous.copy(velocity = packet.movement, received = System.nanoTime())
            }
        }
    }

    fun sync(id: Int): Sync? = syncs[id]

    fun remove(id: Int) {
        syncs.remove(id)
    }

    fun clear() {
        syncs.clear()
        simulator.reset()
    }

    /** 拦截别人的珍珠优先最快命中。追自己的珍珠时，同一条轨迹可能连续多刻可接，优先散布余量。 */
    context(nn: NonNullContext)
    fun findShot(
        pearl: ThrownEnderpearl, start: Vec3, eye: Vec3, inherited: Vec3, latency: Int,
        limit: Int, range: Double = Double.POSITIVE_INFINITY, chase: Boolean = false
    ): InterceptSolver.Shot? {
        var from = start
        var best: InterceptSolver.Shot? = null
        simulator.set(pearl)
        simulator.pos.set(start.x, start.y, start.z)
        try {
            for (step in 0 until (latency + limit)) {
                val result = simulator.tick()
                if (result.shouldStop && result.hitResults.isEmpty()) break
                val to = Vec3(simulator.pos.x, simulator.pos.y, simulator.pos.z)
                val ticks = InterceptSolver.flightTicks(step, latency)
                if (ticks > 0) {
                    val shot = InterceptSolver.solve(eye, inherited, ticks, from, to, pearl.tickCount + step, chase)
                    if (shot != null && shot.position.distanceToSqr(eye) <= range * range &&
                        (best == null || shot.clearance / ticks > best.clearance / best.ticks) && nn.pathClear(
                            eye,
                            shot
                        )
                    ) {
                        if (!chase) return shot
                        best = shot
                    }
                }
                if (result.shouldStop) break
                from = to
            }
            return best
        } finally {
            simulator.reset()
        }
    }

    private fun NonNullContext.pathClear(eye: Vec3, shot: InterceptSolver.Shot): Boolean {
        val context = ClipContext(eye, shot.position, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)
        if (level.clipIncludingBorder(context).type != HitResult.Type.MISS) return false
        val velocity = shot.position.subtract(eye).scale(1.0 / shot.ticks)
        var from = eye
        for (age in 1..shot.ticks) {
            val to = from.add(velocity)
            val hit = ProjectileUtil.getEntityHitResult(
                level, player, from, to, AABB(from, to).inflate(1.0),
                { it.canBeHitByProjectile() && !it.noPhysics && it !is AbstractWindCharge && it.type !== EntityTypes.END_CRYSTAL },
                InterceptSolver.margin(age).toFloat()
            )
            if (hit != null) return false
            from = to
        }
        return true
    }
}
