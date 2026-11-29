package com.github.epsilon.modules.impl.player

import com.github.epsilon.managers.InteractionManager
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.StartUseItemEvent
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet
import net.minecraft.core.BlockPos
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3

object GhostHand : Module("Ghost Hand", Category.PLAYER) {

    private val posList: MutableSet<BlockPos> = ObjectOpenHashSet()

    init {
        safeEventHandler<StartUseItemEvent> { event ->
            if (!mc.options.keyUse.isDown) return@safeEventHandler

            val partialTick = mc.deltaTracker.getGameTimeDeltaPartialTick(true)
            val normalHit = player.pick(player.blockInteractionRange(), partialTick, false)
            if (level.getBlockState(BlockPos.containing(normalHit.location)).hasBlockEntity()) {
                return@safeEventHandler
            }

            val direction = Vec3(0.0, 0.0, 0.1)
                .xRot(-Math.toRadians(player.xRot.toDouble()).toFloat())
                .yRot(-Math.toRadians(player.yRot.toDouble()).toFloat())

            posList.clear()

            var i = 1
            while (i < player.blockInteractionRange() * 10) {
                val pos = BlockPos.containing(player.getEyePosition(partialTick).add(direction.scale(i.toDouble())))

                if (posList.contains(pos)) {
                    i++
                    continue
                }
                posList.add(pos)

                if (level.getBlockState(pos).hasBlockEntity()) {
                    for (hand in InteractionHand.entries) {
                        val result = InteractionManager.executeInteractions {
                            place(BlockHitResult(Vec3.atCenterOf(pos), RotationUtils.getDirection(pos), pos, true), hand)
                        }
                        if (result is InteractionResult.Success || result is InteractionResult.Fail) {
                            SwingMode.Both.interactSwing(hand)
                            event.cancel()
                            return@safeEventHandler
                        }
                    }
                }
                i++
            }
        }
    }

}
