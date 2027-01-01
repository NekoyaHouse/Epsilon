package com.github.epsilon.modules.impl.player.notebot

import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.RotationManager
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.entity.Entity
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.Shapes

private fun noteHit(pos: BlockPos, eyes: Vec3, end: Vec3): BlockHitResult? =
    Shapes.block().clip(eyes, end, pos)?.takeUnless { it.isInside }

internal fun NonNullContext.noteTarget(pos: BlockPos): BlockHitResult? {
    val center = Vec3.atCenterOf(pos)
    val eyes = player.eyePosition
    val range = player.blockInteractionRange()
    fun towards(point: Vec3) = noteHit(pos, eyes, eyes.add(point.subtract(eyes).normalize().scale(range)))

    if (eyes.y > pos.y + 1.0) towards(center.relative(Direction.UP, 0.5))?.let { return it }
    towards(center)?.let { return it }

    val origin = Vec3.atLowerCornerOf(pos)
    val nearest = Shapes.block().closestPointTo(eyes.subtract(origin)).orElseThrow()
    return towards(origin.add(nearest))
}

/** 自动转向只检查计划目标；手动瞄准选择当前朝向上最近的待调音音符盒。 */
internal fun NonNullContext.currentNoteHit(target: BlockPos?, remaining: Set<BlockPos>): BlockHitResult? {
    val eyes = player.eyePosition
    val direction = if (target != null) {
        val rotation = RotationManager.getRotation()
        Entity.calculateViewVector(rotation.pitch.coerceIn(-90f, 90f), rotation.yaw)
    } else {
        player.getViewVector(1f)
    }
    val end = eyes.add(direction.scale(player.blockInteractionRange()))
    if (target != null) return noteHit(target, eyes, end)
    return remaining.asSequence().mapNotNull { noteHit(it, eyes, end) }.minByOrNull { it.location.distanceToSqr(eyes) }
}
