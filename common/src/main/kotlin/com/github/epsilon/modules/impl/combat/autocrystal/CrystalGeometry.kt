package com.github.epsilon.modules.impl.combat.autocrystal

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.Shapes
import net.minecraft.world.phys.shapes.VoxelShape

internal object CrystalGeometry {
    // EndCrystalItem#useOn in 26.3 checks a one-wide, two-high column, not the crystal's two-wide bounds.
    fun placementBox(base: BlockPos, lower: Boolean): AABB = AABB(base.above()).expandTowards(0.0, if (lower) 0.0 else 1.0, 0.0)

    fun predict(level: ClientLevel, entity: LivingEntity, ticks: Int, motion: Vec3): AABB {
        var bounds = entity.boundingBox
        if (motion.lengthSqr() > 4.0) return bounds // A teleport is not a velocity sample.
        repeat(ticks) {
            val movement = Entity.collideBoundingBox(entity, motion, bounds, level, emptyList())
            bounds = bounds.move(movement)
        }
        return bounds
    }

    fun visible(level: ClientLevel, player: Entity, point: Vec3, ignored: Set<BlockPos>): Boolean =
        clip(level, player, point, ignored).type == HitResult.Type.MISS

    fun hit(
        level: ClientLevel, player: Entity, base: BlockPos, range: Double, wallRange: Double,
        strict: Boolean, multipoint: Boolean, ignored: Set<BlockPos>, requiredFace: Direction? = null,
    ): BlockHitResult? {
        val eyes = player.eyePosition
        var best: BlockHitResult? = null
        var bestDistance = Double.MAX_VALUE
        for (face in Direction.entries) {
            if (requiredFace != null && face != requiredFace) continue
            if (strict && !faces(eyes, base, face)) continue
            val center = Vec3.atCenterOf(base).relative(face, 0.5)
            val points = if (multipoint) buildList {
                add(center)
                for (a in listOf(-0.4, 0.4)) for (b in listOf(-0.4, 0.4)) add(when (face.axis) {
                    Direction.Axis.X -> center.add(0.0, a, b)
                    Direction.Axis.Y -> center.add(a, 0.0, b)
                    Direction.Axis.Z -> center.add(a, b, 0.0)
                })
            } else listOf(center)
            for (point in points) {
                val distance = eyes.distanceToSqr(point)
                if (distance > range * range || distance >= bestDistance) continue
                // Trace just inside the face to avoid endpoint rounding at integral block coordinates.
                val ray = clip(level, player, point.relative(face, -0.001), ignored)
                val seen = ray.type == HitResult.Type.MISS || ray.blockPos == base && ray.direction == face
                if (!seen && distance > wallRange * wallRange) continue
                best = BlockHitResult(point, face, base, false)
                bestDistance = distance
            }
        }
        return best
    }

    private fun faces(eyes: Vec3, base: BlockPos, face: Direction): Boolean = when (face) {
        Direction.UP -> eyes.y >= base.y + 1.0
        Direction.DOWN -> eyes.y <= base.y.toDouble()
        Direction.NORTH -> eyes.z <= base.z.toDouble()
        Direction.SOUTH -> eyes.z >= base.z + 1.0
        Direction.WEST -> eyes.x <= base.x.toDouble()
        Direction.EAST -> eyes.x >= base.x + 1.0
    }

    private fun clip(level: ClientLevel, player: Entity, point: Vec3, ignored: Set<BlockPos>): BlockHitResult =
        level.clip(object : ClipContext(player.eyePosition, point, Block.COLLIDER, Fluid.NONE, player) {
            override fun getBlockShape(state: BlockState, getter: BlockGetter, pos: BlockPos): VoxelShape =
                if (pos in ignored) Shapes.empty() else super.getBlockShape(state, getter, pos)
        })
}
