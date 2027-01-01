package com.github.epsilon.modules.impl.player.notebot

import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.RotationManager
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3

/** 在原版交互距离内找可见面。密排的音符盒可能只露出顶面，朝中心的射线会先碰到前排。 */
internal fun NonNullContext.visibleNoteHit(pos: BlockPos): BlockHitResult? {
    val center = Vec3.atCenterOf(pos)
    val eyes = player.eyePosition
    fun towards(point: Vec3) = traceNote(eyes, point.subtract(eyes).normalize(), pos)

    if (eyes.y > pos.y + 1.0) towards(center.relative(Direction.UP, 0.5))?.let { return it }
    return towards(center) ?: Direction.entries.firstNotNullOfOrNull { towards(center.relative(it, 0.5)) }
}

/** 自动转向时使用托管准星，手动瞄准时使用玩家当前的命中结果。 */
internal fun NonNullContext.currentNoteHit(autoRotate: Boolean): BlockHitResult? {
    val result = if (autoRotate) RotationManager.getHitResult() else player.raycastHitResult(1f, player)
    return (result as? BlockHitResult)?.takeIf { it.isUsable() }
}

private fun NonNullContext.traceNote(eyes: Vec3, direction: Vec3, pos: BlockPos): BlockHitResult? {
    val end = eyes.add(direction.scale(player.blockInteractionRange()))
    val hit = level.clip(ClipContext(eyes, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player))
    return hit.takeIf { it.isUsable() && it.blockPos == pos }
}

private fun BlockHitResult.isUsable() = type == HitResult.Type.BLOCK && !isInside && !isWorldBorderHit
