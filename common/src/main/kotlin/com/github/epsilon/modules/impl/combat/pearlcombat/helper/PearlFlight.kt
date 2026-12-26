package com.github.epsilon.modules.impl.combat.pearlcombat.helper

import com.github.epsilon.kernel.gameplay.entity.simulator.ProjectileEntitySimulator
import com.github.epsilon.kernel.jvm.NonNullContext
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.projectile.ProjectileUtil
import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.AbstractWindCharge
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3

internal class PearlFlight {
    private val simulator = ProjectileEntitySimulator()

    /** 拦截别人的珍珠优先最快命中。追自己的珍珠时，同一条轨迹可能连续多刻可接，优先散布余量。 */
    context(nn: NonNullContext)
    fun findShot(
        pearl: ThrownEnderpearl, start: Vec3, eye: Vec3, inherited: Vec3, lead: Int,
        limit: Int, range: Double = Double.POSITIVE_INFINITY, chase: Boolean = false, startAge: Int = pearl.tickCount
    ): InterceptSolver.Shot? {
        var from = start
        var best: InterceptSolver.Shot? = null
        simulator.set(pearl)
        simulator.pos.set(start.x, start.y, start.z)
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
