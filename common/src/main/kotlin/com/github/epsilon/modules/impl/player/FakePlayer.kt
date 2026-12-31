package com.github.epsilon.modules.impl.player

import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.LevelUpdateEvent
import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.events.impl.SendPositionEvent
import com.github.epsilon.kernel.gameplay.player.DamageUtils
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.kernel.state.getValue
import com.github.epsilon.kernel.state.mutableStateOf
import com.github.epsilon.kernel.state.setValue
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.mojang.authlib.GameProfile
import net.minecraft.client.player.RemotePlayer
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket
import net.minecraft.network.protocol.game.ClientboundExplodePacket
import net.minecraft.world.InteractionHand
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityEvent
import net.minecraft.world.entity.EquipmentSlotGroup
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.phys.Vec3
import java.util.*

object FakePlayer : Module("Fake Player", Category.PLAYER) {

    private val recordButton by buttonSetting(
        "Record / Stop",
        {
            if (isEnabled) {
                recording = !recording
                if (recording) {
                    positions.clear()
                    playbackIndex = 0
                }
            }
        },
        { !playing },
    )
    private val playButton by buttonSetting(
        "Play / Stop",
        {
            if (isEnabled) {
                playing = !playing
            }
        },
        { !recording }
    )
    private val copyInventory by boolSetting("Copy Inventory", true)
    private val playerName by stringSetting("Name", "BC_zxy")

    var fakePlayer: RemotePlayer? = null

    private val positions = ArrayList<PlayerState>()
    private var playbackIndex = 0
    private var recording by mutableStateOf(false)
    private var playing by mutableStateOf(false)

    init {
        onEnable {
            recording = false
            playing = false
            playbackIndex = 0
            positions.clear()

            runSafe {
                val fake = RemotePlayer(
                    level,
                    GameProfile(UUID.fromString("66123666-6666-6666-6666-613376666600"), playerName)
                )
                fake.copyPosition(player)
                fake.yHeadRot = player.yHeadRot
                fake.yHeadRotO = player.yHeadRot
                fake.yBodyRot = player.yBodyRot
                fake.yBodyRotO = player.yBodyRot
                fake.setOldPosAndRot()
                fake.id = 4204204

                if (copyInventory) {
                    fake.setItemInHand(InteractionHand.MAIN_HAND, player.mainHandItem.copy())
                    fake.setItemInHand(InteractionHand.OFF_HAND, player.offhandItem.copy())
                    for (slot in EquipmentSlotGroup.ARMOR) {
                        fake.setItemSlot(slot, player.getItemBySlot(slot).copy())
                    }
                    fake.attributes.assignAllValues(player.attributes)
                }

                level.addEntity(fake)
                fake.addEffect(MobEffectInstance(MobEffects.REGENERATION, 9999, 2))
                fake.addEffect(MobEffectInstance(MobEffects.ABSORPTION, 9999, 4))
                fake.addEffect(MobEffectInstance(MobEffects.RESISTANCE, 9999, 1))
                fakePlayer = fake
            }
        }

        onDisable {
            removeFakePlayer()
            positions.clear()
            playbackIndex = 0
            recording = false
            playing = false
        }

        handler<GameLeftEvent> {
            if (isEnabled) isEnabled = false
        }

        handler<LevelUpdateEvent> {
            if (isEnabled) isEnabled = false
        }

        safeEventHandler<PacketEvent.Receive> { event ->
            val packet = event.packet as? ClientboundExplodePacket ?: return@safeEventHandler
            mc.execute {
                if (!isEnabled) return@execute
                runSafe {
                    val fake = fakePlayer ?: return@runSafe
                    if (fake.hurtTime != 0) return@runSafe

                    val damage = DamageUtils.crystalDamage(fake, packet.center())
                    if (damage <= 0f) return@runSafe

                    fake.handleDamageEvent(level.damageSources().generic())
                    val remaining = damage - fake.absorptionAmount
                    if (remaining > 0f) {
                        fake.absorptionAmount = 0f
                        fake.health -= remaining
                    } else {
                        fake.absorptionAmount -= damage
                    }

                    if (fake.isDeadOrDying) {
                        fake.health = 10.0f
                        val totemPacket = ClientboundEntityEventPacket(fake, EntityEvent.PROTECTED_FROM_DEATH)
                        val receiveEvent = PacketEvent.Receive(totemPacket)
                        receiveEvent.post()
                        if (!receiveEvent.isCancelled) {
                            connection.handleEntityEvent(totemPacket)
                        }
                    }
                }
            }
        }

        safeEventHandler<SendPositionEvent> {
            if (recording) {
                positions.add(PlayerState(player.x, player.y, player.z, player.yRot, player.xRot))
                return@safeEventHandler
            }

            val fake = fakePlayer
            if (fake == null) {
                isEnabled = false
                return@safeEventHandler
            }

            if (fake.tickCount % 8 == 0) {
                fake.health += 0.5f
            }

            if (fake.position().distanceToSqr(player.position()) > 400.0) {
                isEnabled = false
                return@safeEventHandler
            }

            if (playing && positions.isNotEmpty()) {
                if (playbackIndex >= positions.size) {
                    playbackIndex = 0
                }
                val state = positions[playbackIndex++]
                fake.yRot = state.yaw
                fake.xRot = state.pitch
                fake.yHeadRot = state.yaw
                fake.syncPacketPositionCodec(state.x, state.y, state.z)
                fake.moveOrInterpolateTo(Vec3(state.x, state.y, state.z), state.yaw, state.pitch)
            } else {
                playbackIndex = 0
            }

            if (fake.offhandItem.item != Items.TOTEM_OF_UNDYING) {
                fake.setItemInHand(InteractionHand.OFF_HAND, ItemStack(Items.TOTEM_OF_UNDYING))
            }
        }
    }

    private fun removeFakePlayer() {
        val fake = fakePlayer ?: return
        val currentLevel = mc.level
        if (currentLevel != null) {
            currentLevel.removeEntity(fake.id, Entity.RemovalReason.DISCARDED)
        } else {
            fake.setRemoved(Entity.RemovalReason.DISCARDED)
            fake.onClientRemoval()
        }
        fakePlayer = null
    }

    private data class PlayerState(
        val x: Double,
        val y: Double,
        val z: Double,
        val yaw: Float,
        val pitch: Float,
    )

}
