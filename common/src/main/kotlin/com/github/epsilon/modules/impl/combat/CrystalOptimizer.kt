package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.AttackEntityEvent
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.group
import net.minecraft.core.BlockPos
import net.minecraft.network.protocol.game.ServerboundAttackPacket
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.item.Items
import net.minecraft.world.item.context.UseOnContext
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.phys.Vec3
import java.util.concurrent.ThreadLocalRandom

object CrystalOptimizer : Module("Crystal Optimizer", Category.COMBAT) {
    private val removeEntities by boolSetting("Remove Entities", true)
    private val fastCrystal by boolSetting("Fast Crystal", false)
    private val fastCrystalChance by intSetting("Chance", 100, 0..100, 1, { fastCrystal })
    private val stopBobbing by boolSetting("Stop Bobbing", true, { fastCrystal })

    init {
        safeEventHandler<PlayerTickEvent.Pre> {
            if (!fastCrystal) return@safeEventHandler
            if (!rollChance(fastCrystalChance)) return@safeEventHandler

            val holdingCrystal = player.mainHandItem.`is`(Items.END_CRYSTAL) ||
                    player.offhandItem.`is`(Items.END_CRYSTAL)
            if (!holdingCrystal) return@safeEventHandler
            if (!mc.options.keyUse.isDown) return@safeEventHandler

            val hit = mc.hitResult
            if (hit is EntityHitResult && hit.entity is EndCrystal) {
                val crystal = hit.entity
                connection.send(ServerboundAttackPacket(crystal.id))
                SwingMode.Both.attackSwing(InteractionHand.MAIN_HAND)

                if (removeEntities) {
                    crystal.setRemoved(Entity.RemovalReason.KILLED)
                }
            }
        }

        safeEventHandler<AttackEntityEvent> { event ->
            if (event.entity is EndCrystal && removeEntities) {
                event.entity.setRemoved(Entity.RemovalReason.KILLED)
            }
        }
    }

    fun isFastCrystal(): Boolean = isEnabled && fastCrystal

    fun shouldStopBobbing(): Boolean = isEnabled && fastCrystal && stopBobbing

    fun onEndCrystalUseOn(context: UseOnContext) {
        if (!context.level.isClientSide || !isFastCrystal()) return
        runSafe {
            if (!player.mainHandItem.`is`(Items.END_CRYSTAL)) return@runSafe

            val lookBlock = level.getBlockState(generalLookPos().blockPos)
            if (!lookBlock.`is`(Blocks.OBSIDIAN) && !lookBlock.`is`(Blocks.BEDROCK)) return@runSafe

            val hitResult = mc.hitResult
            if (hitResult is BlockHitResult && canPlaceCrystalServer(hitResult.blockPos)) {
                context.itemInHand.shrink(-1)
            }
        }
    }

    private fun NonNullContext.generalLookPos(): BlockHitResult {
        val eyePos = player.eyePosition
        val lookVec = Vec3.directionFromRotation(player.xRot, player.yRot)
        return level.clip(
            ClipContext(
                eyePos,
                eyePos.add(lookVec.scale(4.5)),
                ClipContext.Block.OUTLINE,
                ClipContext.Fluid.NONE,
                player,
            )
        )
    }

    private fun NonNullContext.canPlaceCrystalServer(pos: BlockPos): Boolean {
        val state = level.getBlockState(pos)
        if (!state.`is`(Blocks.OBSIDIAN) && !state.`is`(Blocks.BEDROCK)) return false
        val above = pos.above()
        if (!level.isEmptyBlock(above)) return false
        val x = above.x.toDouble()
        val y = above.y.toDouble()
        val z = above.z.toDouble()
        return level.getEntities(null, AABB(x, y, z, x + 1.0, y + 2.0, z + 1.0)).isEmpty()
    }

    private fun rollChance(percent: Int): Boolean {
        if (percent <= 0) return false
        if (percent >= 100) return true
        return ThreadLocalRandom.current().nextDouble(100.0) < percent.toDouble()
    }

}
