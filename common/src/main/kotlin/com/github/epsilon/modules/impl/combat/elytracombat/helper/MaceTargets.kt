package com.github.epsilon.modules.impl.combat.elytracombat.helper

import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.settings.SettingHost
import net.minecraft.core.BlockPos
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.phys.AABB

internal class MaceTargets(host: SettingHost) {
    private val targets = AerialTargets(host)

    context(nn: NonNullContext)
    fun select(current: LivingEntity?): LivingEntity? {
        if (nn.player.isInWater) return null
        return targets.select(current) { hasApproachPath(it) }
    }

    // 只在锁定新目标时检查接近路线，允许绕过一格周围有空间的障碍物。
    context(nn: NonNullContext)
    private fun hasApproachPath(entity: LivingEntity): Boolean {
        val bounds = entity.boundingBox.inflate(0.5)
        var obstacle = false
        return BlockGetter.traverseBlocks(nn.player.eyePosition, entity.position(), nn.level, { level, pos ->
            when {
                bounds.intersects(pos) || level.getBlockState(pos).getCollisionShape(level, pos).isEmpty -> null
                obstacle -> false
                else -> {
                    obstacle = true
                    if (canBypass(pos)) null else false
                }
            }
        }, { true })
    }

    context(nn: NonNullContext)
    private fun canBypass(obstacle: BlockPos): Boolean {
        var open = 0
        for (pos in BlockPos.betweenClosed(AABB(obstacle).inflate(0.5, -0.5, 0.5))) {
            if (nn.level.getBlockState(pos).getCollisionShape(nn.level, pos).isEmpty && ++open == 3) return true
        }
        return false
    }

    context(nn: NonNullContext)
    fun hasOverheadCollision(): Boolean {
        val box = nn.player.boundingBox
        var solid = 0
        for (pos in BlockPos.betweenClosed(box.setMinY(box.maxY).inflate(1.0, 0.0, 1.0))) {
            val above = pos.above()
            if (!nn.level.getBlockState(above).getCollisionShape(nn.level, above).isEmpty && ++solid > 3) return true
        }
        return false
    }
}
