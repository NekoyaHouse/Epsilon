package com.github.epsilon.modules.impl.combat.pearlcombat.helper

import com.github.epsilon.kernel.gameplay.entity.simulator.ProjectileEntitySimulator
import com.github.epsilon.kernel.jvm.NonNullContext
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.ProjectileUtil
import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.AbstractWindCharge
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3

internal data class PearlObservation(val position: Vec3, val velocity: Vec3, val age: Int, val remainingTicks: Int)

/** 追珠和拦截使用相同的起点。只在计时上补偿网络延迟，飞行模拟仍逐段检查沿途碰撞。 */
internal fun NonNullContext.observePearl(
    pearl: ThrownEnderpearl, owner: Player, timing: PearlTiming?
): PearlObservation? {
    val spawn = PearlNetwork.spawn(pearl.id)
    val start = predictionStart(pearl, owner, spawn) ?: return null
    val velocity = spawn?.velocityAt(start, pearl.deltaMovement, pearl.gravity) ?: pearl.deltaMovement
    val age = spawn?.let { InterceptSolver.airTicks(it.origin, start, velocity, pearl.gravity, 64) }
    val remaining = timing?.remainingTicks(spawn, age, pearl.gravity) ?: 0
    return PearlObservation(start, velocity, age ?: pearl.tickCount, remaining)
}

private fun NonNullContext.predictionStart(pearl: ThrownEnderpearl, owner: Player, spawn: PearlNetwork.Spawn?): Vec3? {
    val actual = pearl.position()
    if (pearl.tickCount == 0 || pearl.isInWater || actual == pearl.positionCodec.base) return actual
    val next = pearl.oldPosition().add(pearl.deltaMovement)
    val expected = spawn?.let {
        InterceptSolver.recoverPosition(it.origin, it.initial, actual, pearl.deltaMovement, pearl.gravity)
    } ?: next
    if (expected.distanceToSqr(actual) < 1.0e-8) return actual
    val clipped = next.distanceToSqr(actual) >= 1.0e-8
    val from = if (clipped) pearl.oldPosition() else actual
    val margin = InterceptSolver.margin(pearl.tickCount)
    val ownerBox = owner.boundingBox.inflate(margin)
    if (clipped && !ownerBox.inflate(1.0e-5).contains(actual)) return null
    if (expected.subtract(actual).dot(pearl.deltaMovement) <= 0.0) return null
    val synced = ownerBox.move(owner.positionCodec.base.subtract(owner.position()))
    if (synced.clip(from, expected).isPresent) return null
    val context = ClipContext(from, expected, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, pearl)
    if (level.clipIncludingBorder(context).type != HitResult.Type.MISS) return null
    val hit = ProjectileUtil.getEntityHitResult(
        level, pearl, from, expected, AABB(from, expected).inflate(1.0),
        { it !== owner && it.canBeHitByProjectile() }, margin.toFloat()
    )
    return if (hit == null) expected else null
}

internal class PearlFlight {
    private val simulator = ProjectileEntitySimulator()

    /** 拦截别人的珍珠优先最快命中。追自己的珍珠时，同一条轨迹可能连续多刻可接，优先散布余量。 */
    context(nn: NonNullContext)
    fun findShot(
        pearl: ThrownEnderpearl, observed: PearlObservation, eye: Vec3, inherited: Vec3,
        limit: Int, range: Double = Double.POSITIVE_INFINITY, chase: Boolean = false
    ): InterceptSolver.Shot? {
        var from = observed.position
        val startAge = observed.age
        val lead = 1 + observed.remainingTicks
        var best: InterceptSolver.Shot? = null
        simulator.set(pearl, from, observed.velocity, startAge)
        try {
            for (step in 0 until (lead + limit)) {
                val result = simulator.tick()
                if (result.shouldStop && result.hitResults.isEmpty()) break
                val to = Vec3(simulator.pos.x, simulator.pos.y, simulator.pos.z)
                val ticks = InterceptSolver.flightTicks(step, lead)
                if (ticks > 0) {
                    val shot = if (chase) {
                        InterceptSolver.solve(eye, inherited, ticks, from, to, startAge + step, chase = true)
                    } else {
                        InterceptSolver.intercept(eye, inherited, ticks, from, to, startAge + step)
                    }
                    if (shot != null && shot.position.distanceToSqr(eye) <= range * range &&
                        (best == null || shot.clearance / ticks > best.clearance / best.ticks) &&
                        nn.pathClear(eye, shot)
                    ) {
                        if (!chase) {
                            if (!result.shouldStop && inherited == Vec3.ZERO && shot.clearance < shot.spread &&
                                nn.betterNextTick(eye, shot, to, startAge + step + 1, range)
                            ) return null
                            return nn.avoidGround(eye, inherited, shot, range)
                        }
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

    // 静止且只能擦边时，检查晚一刻出手是否能以相同的飞行时间获得更大的命中余量。
    private fun NonNullContext.betterNextTick(
        eye: Vec3, shot: InterceptSolver.Shot, from: Vec3, age: Int, range: Double
    ): Boolean {
        val next = simulator.tick()
        if (next.shouldStop && next.hitResults.isEmpty()) return false
        val end = Vec3(simulator.pos.x, simulator.pos.y, simulator.pos.z)
        val later = InterceptSolver.intercept(eye, Vec3.ZERO, shot.ticks, from, end, age) ?: return false
        return later.clearance > shot.clearance * 1.5 && later.position.distanceToSqr(eye) <= range * range &&
                pathClear(eye, later)
    }

    private fun NonNullContext.avoidGround(
        eye: Vec3, inherited: Vec3, shot: InterceptSolver.Shot, range: Double
    ): InterceptSolver.Shot {
        if (shot.position.y >= eye.y || shot.clearance < shot.spread) return shot
        val low = shot.position.subtract(0.0, shot.spread, 0.0)
        val context = ClipContext(eye, low, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)
        if (level.clipIncludingBorder(context).type == HitResult.Type.MISS) return shot
        val raised = shot.raised(eye, inherited)
        return if (raised.position.distanceToSqr(eye) <= range * range && pathClear(eye, raised)) raised else shot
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
