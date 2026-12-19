package com.github.epsilon.kernel.gameplay.entity

import com.github.epsilon.kernel.gameplay.entity.WindChargePearlPredictor.PearlState
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.tags.FluidTags
import net.minecraft.util.Mth
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.projectile.ProjectileUtil
import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.AbstractWindCharge
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.BubbleColumnBlock
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.CollisionContext

internal enum class ReachFailure {
    EARLIER_PEARL_COLLISION,
    AIM_MISSED_PEARL,
    ABOVE_BUILD_LIMIT,
    WORLD_OBSTRUCTION,
    NO_INTERCEPT,
}

internal data class ReachCheck(
    val reached: Boolean,
    val failure: ReachFailure? = null,
    val tick: Int? = null,
    val obstruction: Vec3? = null,
)

/** 仅在客户端主线程读取方块、流体和实体，不移动真实实体或触发方块回调。 */
internal class WindPearlWorld(private val level: Level, private val owner: Entity) {
    private var trackedPearl: Entity? = null

    fun trackPearl(pearl: Entity?) {
        trackedPearl = pearl
    }

    private fun box(pos: Vec3, wind: Boolean): AABB {
        return if (wind) EntityTypes.WIND_CHARGE.dimensions.makeBoundingBox(pos).move(0.0, -0.15f.toDouble(), 0.0)
        else EntityTypes.ENDER_PEARL.dimensions.makeBoundingBox(pos)
    }

    /** ProjectileUtil 先裁剪到方块或边界，再在剩余线段上选最近的实体。 */
    fun clip(from: Vec3, to: Vec3, tick: Int, wind: Boolean): Vec3? {
        if (to.y < level.minY - 64 ||
            !level.chunkSource.hasChunk(SectionPos.posToSectionCoord(to.x), SectionPos.posToSectionCoord(to.z))
        ) return from
        val result = level.clipIncludingBorder(
            ClipContext(
                from,
                to,
                ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,
                CollisionContext.positionContext(from.y)
            )
        )
        val block = result.location.takeUnless { result.type == HitResult.Type.MISS }
        val search = box(from, wind).expandTowards(to.subtract(from)).inflate(1.0)
        val entity = ProjectileUtil.getEntityHitResult(level, owner, from, block ?: to, search, {
            it !== trackedPearl && it.canBeHitByProjectile() && !owner.isPassengerOfSameVehicle(it) &&
                    (!wind || (!it.noPhysics && it !is AbstractWindCharge && !it.`is`(EntityTypes.END_CRYSTAL)))
        }, WindChargePearlPredictor.margin(tick).toFloat())
        return entity?.location ?: block
    }

    /** 逐刻按服务器实体顺序复核。珍珠先移动，风弹再扫过珍珠的新碰撞箱。 */
    fun inspectReach(states: List<PearlState>, delay: Int, eye: Vec3, initial: Vec3, hit: Int): ReachCheck {
        var pos = eye
        var velocity = initial
        for (tick in delay + 1..hit) {
            if (Mth.floor(pos.y) > level.maxY + 30) {
                return ReachCheck(false, ReachFailure.ABOVE_BUILD_LIMIT, tick)
            }
            val windAge = tick - delay
            val next = pos.add(velocity)
            val pearlHit = WindChargePearlPredictor.windHitPosition(pos, next, windAge, states[tick].pos)
            val obstruction = clip(pos, next, windAge, wind = true)
            if (obstruction != null && (pearlHit == null || pos.distanceToSqr(obstruction) <= pos.distanceToSqr(pearlHit))) {
                return ReachCheck(false, ReachFailure.WORLD_OBSTRUCTION, tick, obstruction)
            }
            if (pearlHit != null) {
                return if (tick == hit) ReachCheck(true, tick = tick)
                else ReachCheck(false, ReachFailure.EARLIER_PEARL_COLLISION, tick)
            }
            if (tick == hit) return ReachCheck(false, ReachFailure.AIM_MISSED_PEARL, tick)
            velocity = applyBubbles(pos, next, velocity, wind = true)
            waterImpulse(next, wind = true)?.let { velocity = velocity.add(it) }
            pos = next
        }
        return ReachCheck(false, ReachFailure.NO_INTERCEPT, hit)
    }

    fun reaches(states: List<PearlState>, delay: Int, eye: Vec3, initial: Vec3, hit: Int): Boolean =
        inspectReach(states, delay, eye, initial, hit).reached

    /** 与 EntityFluidInteraction 一致，非玩家实体按合流方向施加水流。null 表示没有入水。 */
    fun waterImpulse(pos: Vec3, wind: Boolean): Vec3? {
        val bounds = box(pos, wind).deflate(0.001)
        var depth = 0.0
        var current = Vec3.ZERO
        for (block in BlockPos.betweenClosed(bounds)) {
            val fluid = level.getFluidState(block)
            if (!fluid.`is`(FluidTags.WATER)) continue
            val surface = block.y.toDouble() + fluid.getHeight(level, block)
            if (surface < bounds.minY) continue
            depth = maxOf(depth, surface - (bounds.minY - 0.001))
            val flow = fluid.getFlow(level, block)
            current = current.add(if (depth < 0.4) flow.scale(depth) else flow)
        }
        if (depth == 0.0) return null
        return if (current.lengthSqr() < 1.0e-5f) Vec3.ZERO else current.normalize().scale(0.014)
    }

    /** 末影珍珠覆盖了 Projectile 的气泡回调，使用 Entity 的垂直速度上限。 */
    fun applyBubbles(from: Vec3, to: Vec3, velocity: Vec3, wind: Boolean = false): Vec3 {
        val target = box(to, wind).deflate(1.0e-5f.toDouble())
        var y = velocity.y
        fun visit(pos: BlockPos) {
            val state = level.getBlockState(pos)
            if (!state.`is`(Blocks.BUBBLE_COLUMN)) return
            val above = level.getBlockState(pos.above())
            val surface = above.fluidState.isEmpty && above.getCollisionShape(level, pos).isEmpty
            y = when {
                wind && state.getValue(BubbleColumnBlock.DRAG_DOWN) -> y - 0.03
                state.getValue(BubbleColumnBlock.DRAG_DOWN) -> maxOf(if (surface) -0.9 else -0.3, y - 0.03)
                wind -> y + if (surface) 0.1 else 0.06
                surface -> minOf(1.8, y + 0.1)
                else -> minOf(0.7, y + 0.06)
            }
        }
        // BubbleColumnBlock 只响应精确接触。短距离移动时原版只计终点仍然覆盖的方块。
        if (from.distanceToSqr(to) > Mth.square(0.9999900000002526)) {
            BlockGetter.forEachBlockIntersectedBetween(from, to, target) { pos, _ ->
                visit(pos)
                true
            }
        } else {
            for (pos in BlockPos.betweenClosed(target)) visit(pos)
        }
        return if (y == velocity.y) velocity else Vec3(velocity.x, y, velocity.z)
    }
}
