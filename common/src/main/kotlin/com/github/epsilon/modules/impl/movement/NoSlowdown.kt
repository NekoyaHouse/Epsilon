package com.github.epsilon.modules.impl.movement

import com.github.epsilon.managers.InteractionManager
import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.events.impl.SendPositionEvent
import com.github.epsilon.events.impl.SlowdownEvent
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.kernel.network.ClientboundPacketDispatcher
import com.github.epsilon.managers.NotificationManager
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.component.DataComponents
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.PacketFlow
import net.minecraft.network.protocol.common.ClientboundPingPacket
import net.minecraft.network.protocol.game.*
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.ItemUseAnimation
import net.minecraft.world.item.Items
import java.util.*
import java.util.concurrent.LinkedBlockingQueue

object NoSlowdown : Module("No Slowdown", Category.MOVEMENT) {

    private enum class Mode {
        Vanilla,
        GrimBlink,
        Grim1_2,
        Grim1_3,
    }

    private val mode by enumSetting("Mode", Mode.Vanilla)
    private val food by boolSetting("Food", true)
    private val bow by boolSetting("Bow", true, { mode != Mode.GrimBlink })
    private val crossbow by boolSetting("Crossbow", true, { mode != Mode.GrimBlink })
    private val cobweb by boolSetting("Cobweb", true, { mode == Mode.Vanilla })

    private var ticks = 0
    private var eating = false
    private var useDuration = 32

    private val packets: Queue<Packet<*>> = LinkedBlockingQueue()

    init {
        onDisable { resetState() }

        safeEventHandler<SendPositionEvent> {
            InteractionManager.executeInteractions {
                if (mode != Mode.GrimBlink) {
                    return@executeInteractions
                }

                if (eating) {
                    ticks++
                    if (packets.count { it is ClientboundPingPacket } > 150 && ticks > 1) {
                        NotificationManager.error(
                            translatedName,
                            EpsilonTranslations.Notifications.TRANSACTION_COUNT_TOO_HIGH.getTranslatedName()
                        )
                        mc.options.keyUse.isDown = false
                        resetState()
                    }
                }

                if (player.isUsingItem && isFoodOrDrink(player.useItem) && !eating) {
                    eating = true
                    ticks = 0
                    val useItem = player.useItem
                    useDuration = useItem.item.getUseDuration(useItem, player)
                }

                if (eating) {
                    if (ticks == 1) {
                        sendPacket(
                            ServerboundPlayerActionPacket(
                                ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND,
                                BlockPos.ZERO,
                                Direction.DOWN
                            ),
                            bypassEvent = true
                        )
                        sendPacket(
                            ServerboundPlayerActionPacket(
                                ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM,
                                BlockPos.ZERO,
                                Direction.DOWN
                            ),
                            bypassEvent = true
                        )
                    }
                    if (ticks == 2) {
                        val hand =
                            if (player.usedItemHand == InteractionHand.OFF_HAND) InteractionHand.MAIN_HAND else InteractionHand.OFF_HAND
                        sendSequenced { sequence ->
                            ServerboundUseItemPacket(hand, sequence, RotationManager.getYaw(), RotationManager.getPitch())
                        }
                    }
                    if (ticks > useDuration + 3) {
                        sendPacket(
                            ServerboundPlayerActionPacket(
                                ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM,
                                BlockPos.ZERO,
                                Direction.DOWN
                            )
                        )
                        mc.options.keyUse.isDown = false
                        ticks = 0
                        eating = false
                    }
                }
            }
        }

        safeEventHandler<PacketEvent.ReceiveNetty> { event ->
            if (player.tickCount < 30 || !eating || mode != Mode.GrimBlink) return@safeEventHandler

            val packet = event.packet

            when (packet) {
                is ClientboundPlayerPositionPacket -> {
                    flush()
                    return@safeEventHandler
                }

                is ClientboundSetHealthPacket,
                is ClientboundSystemChatPacket,
                is ClientboundMoveEntityPacket,
                is ClientboundTeleportEntityPacket,
                is ClientboundEntityEventPacket,
                is ClientboundAddEntityPacket,
                is ClientboundBlockUpdatePacket,
                is ClientboundBlockEventPacket -> return@safeEventHandler
            }

            if (packet.type().flow() == PacketFlow.CLIENTBOUND) {
                event.cancel()
                packets.add(packet)
            }
        }

        handler<PacketEvent.Send> { event ->
            val packet = event.packet
            if (mode == Mode.GrimBlink && eating && packet is ServerboundPlayerActionPacket &&
                packet.action == ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM
            ) {
                eating = false
                ticks = 0
                flush()
                InteractionManager.executeInteractions {
                    sendPacket(
                        ServerboundPlayerActionPacket(
                            ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND,
                            BlockPos.ZERO,
                            Direction.DOWN
                        ),
                        bypassEvent = true
                    )
                }
            }
        }

        safeEventHandler<SlowdownEvent> { event ->
            if (!food && player.useItem.has(DataComponents.FOOD)) return@safeEventHandler
            if ((!bow || mode == Mode.GrimBlink) && player.useItem.`is`(Items.BOW)) return@safeEventHandler
            if ((!crossbow || mode == Mode.GrimBlink) && player.useItem.`is`(Items.CROSSBOW)) return@safeEventHandler

            when (mode) {
                Mode.Vanilla -> cancel(event)
                Mode.GrimBlink -> grimBlink(event)
                Mode.Grim1_2 -> grim50(event)
                Mode.Grim1_3 -> grim33(event)
            }
        }
    }

    fun isWorking(): Boolean {
        return isEnabled && mode == Mode.GrimBlink && eating
    }

    fun stop() {
        runSafe {
            mc.options.keyUse.isDown = false
            InteractionManager.executeInteractions { releaseUse() }
        }
    }

    private fun resetState() {
        flush()
        eating = false
        ticks = 0
        useDuration = 32
    }

    private fun NonNullContext.cancel(event: SlowdownEvent) {
        event.isSlowdown = false
        if (!player.horizontalCollision && player.input.hasForwardImpulse()) player.isSprinting = true
    }

    private fun NonNullContext.grimBlink(event: SlowdownEvent) {
        if (player.isUsingItem && player.useItemRemainingTicks < 30 &&
            !(isFoodOrDrink(player.mainHandItem) && isFoodOrDrink(player.offhandItem)) &&
            isFoodOrDrink(player.useItem)
        ) {
            event.isSlowdown = false
            player.isSprinting = true
        }
    }

    private fun NonNullContext.grim50(event: SlowdownEvent) {
        if (player.useItemRemainingTicks % 2 == 0 && player.useItemRemainingTicks <= 30) {
            event.isSlowdown = false
        }
    }

    private fun NonNullContext.grim33(event: SlowdownEvent) {
        if (player.useItemRemainingTicks % 3 == 0 && player.useItemRemainingTicks <= 30) {
            event.isSlowdown = false
        }
    }

    private fun isFoodOrDrink(stack: ItemStack): Boolean {
        val anim = stack.useAnimation
        return anim == ItemUseAnimation.EAT || anim == ItemUseAnimation.DRINK
    }

    private fun flush() {
        val connection = mc.connection
        if (connection == null) {
            packets.clear()
            return
        }

        while (true) {
            val queued = packets.poll() ?: break
            ClientboundPacketDispatcher.replay(queued, connection)
        }
    }

    fun noWeb(): Boolean {
        return isEnabled && mode == Mode.Vanilla && cobweb
    }

}
