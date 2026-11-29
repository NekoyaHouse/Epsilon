package com.github.epsilon.kernel.gameplay.world

import com.github.epsilon.kernel.jvm.NonNullContext
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.phys.Vec3

object BlockInteraction {

    /**
     * 判断指定位置是否为有碰撞体积的实心方块。
     */
    fun NonNullContext.isSolidBlock(pos: BlockPos): Boolean {
        val state = level.getBlockState(pos)
        if (state.isAir || state.canBeReplaced()) return false
        return !state.getCollisionShape(level, pos).isEmpty
    }

    /**
     * 计算方块朝向玩家一侧的大致方向。
     */
    fun NonNullContext.getVisibleFace(pos: BlockPos): Direction {
        return Direction.getApproximateNearest(player.position().subtract(Vec3.atCenterOf(pos)))
    }

}
