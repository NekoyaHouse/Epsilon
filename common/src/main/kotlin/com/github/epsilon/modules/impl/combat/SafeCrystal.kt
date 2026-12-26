package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.core.BlockPos
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.item.Items
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.*
import kotlin.random.Random

object SafeCrystal : Module("Safe Crystal", Category.COMBAT) {

    private val autoBreak by boolSetting("Auto Break", true)
    private val autoPlace by boolSetting("Auto Place", true)
    private val antiSuicide by doubleSetting("Anti Suicide", 2.0, 1.0..20.0, 0.5)

    private var attackCooldown = 0
    private var placeCooldown = 0

    private const val MAX_ATTACK_DISTANCE = 3.6

    override fun getInfo(): String {
        if (autoBreak && autoPlace) return "Break+Place"
        if (autoBreak) return "Break"
        if (autoPlace) return "Place"
        return "None"
    }

    init {
        safeEventHandler<PlayerTickEvent.Pre> {
            onEnable {
                attackCooldown = 0
                placeCooldown = 0
            }

            onDisable {
                attackCooldown = 0
                placeCooldown = 0
            }

            if (autoBreak) {
                if (player.health < antiSuicide.toFloat()) return@safeEventHandler
                if (attackCooldown > 0) {
                    attackCooldown--
                    return@safeEventHandler
                }

                val hit = mc.hitResult
                if (hit !is EntityHitResult) return@safeEventHandler

                val crystal = hit.entity as? EndCrystal ?: return@safeEventHandler

                if (player.distanceTo(crystal) > MAX_ATTACK_DISTANCE) return@safeEventHandler

                val playerHigherOrEqual = player.y >= crystal.y

                if (playerHigherOrEqual) {
                    val start: Vec3 = player.eyePosition
                    val end: Vec3 = crystal.position()

                    val blockHit = level.clip(
                        ClipContext(
                            start,
                            end,
                            ClipContext.Block.COLLIDER,
                            ClipContext.Fluid.NONE,
                            player
                        )
                    )

                    if (blockHit.type == HitResult.Type.MISS) {
                        return@safeEventHandler
                    }
                }

                gameMode.attack(player, crystal)
                SwingMode.Both.attackSwing(InteractionHand.MAIN_HAND)

                attackCooldown = 1 + (Random.nextDouble() * 2).toInt()
            }

            if (autoPlace) {
                if (placeCooldown > 0) {
                    placeCooldown--
                    return@safeEventHandler
                }

                val hit = mc.hitResult
                if (hit !is BlockHitResult) return@safeEventHandler

                val base: BlockPos = hit.blockPos

                if (!level.getBlockState(base).`is`(Blocks.OBSIDIAN) &&
                    !level.getBlockState(base).`is`(Blocks.BEDROCK)
                ) {
                    return@safeEventHandler
                }

                val above = base.above()

                if (!level.getBlockState(above).isAir) return@safeEventHandler

                val box = AABB(
                    above.x.toDouble(), above.y.toDouble(), above.z.toDouble(),
                    above.x + 1.0, above.y + 2.0, above.z + 1.0
                )

                if (level.getEntities(null, box).isNotEmpty()) {
                    return@safeEventHandler
                }

                val crystalHand = getCrystalHand() ?: return@safeEventHandler

                gameMode.useItemOn(player, crystalHand, hit)
                SwingMode.Both.interactSwing(crystalHand)

                placeCooldown = 1 + (Random.nextDouble() * 2).toInt()
            }
        }
    }

    private fun NonNullContext.getCrystalHand(): InteractionHand? {
        if (player.mainHandItem.`is`(Items.END_CRYSTAL)) {
            return InteractionHand.MAIN_HAND
        }

        if (player.offhandItem.`is`(Items.END_CRYSTAL)) {
            return InteractionHand.OFF_HAND
        }

        return null
    }

}
