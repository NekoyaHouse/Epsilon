package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.events.impl.KeyboardInputEvent
import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.movement.Velocity
import net.minecraft.client.player.LocalPlayer
import net.minecraft.network.protocol.game.ServerboundAttackPacket
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
import net.minecraft.world.entity.LivingEntity

object Criticals : Module("Criticals", Category.COMBAT) {

    private enum class Mode {
        Packet,
        Legit
    }

    private val modeSetting = enumSetting("Mode", Mode.Legit, onChanged = { resetState() })
    private val mode by modeSetting

    var fallTicks = 0

    private var stopSprinting = false
    private var positionSent = true

    override fun getInfo(): String = modeSetting.translatedValue

    init {
        onDisable {
            resetState()
        }

        safeEventHandler<PacketEvent.Send>(EventPriority.LOWEST) { event ->
            if (event.isCancelled || !mc.isSameThread || mode != Mode.Packet) return@safeEventHandler

            when (val packet = event.packet) {
                is ServerboundClientTickEndPacket -> positionSent = false
                is ServerboundMovePlayerPacket -> if (packet.hasPosition()) positionSent = true
                is ServerboundAttackPacket -> sendCriticalPackets(packet)
            }
        }

        safeEventHandler<ClientTickEvent.Pre>(EventPriority.HIGHEST) {
            if (mode != Mode.Legit) return@safeEventHandler
            if (!canCrit(player) || player.fallDistance >= 1.0) {
                fallTicks = 0
            } else {
                fallTicks++
            }
        }

        safeEventHandler<ClientTickEvent.Pre>(EventPriority.LOWEST) {
            if (mode != Mode.Legit) return@safeEventHandler
            stopSprinting = fallTicks in 1..<3 &&
                    player.isSprinting &&
                    KillAura.target != null &&
                    Velocity.attackQueue == 0
        }

        safeEventHandler<KeyboardInputEvent>(EventPriority.LOWEST) { event ->
            if (mode != Mode.Legit || !stopSprinting) return@safeEventHandler
            stopSprinting = false

            if (fallTicks in 1..<3 &&
                canCrit(player) &&
                player.isSprinting &&
                KillAura.target != null &&
                Velocity.attackQueue == 0 &&
                event.forward > 0.0f
            ) {
                event.apply { sprint = false }
                player.isSprinting = false
                mc.options.keySprint.isDown = false
            }
        }
    }

    private fun resetState() {
        fallTicks = 0
        stopSprinting = false
        positionSent = true
    }

    private fun NonNullContext.sendCriticalPackets(attack: ServerboundAttackPacket) {
        if (!player.onGround() || player.isInWater || player.isInLava || player.onClimbable()) return
        if (level.getEntity(attack.entityId) !is LivingEntity) return

        val pos = player.position()
        if (positionSent) connection.send(ServerboundClientTickEndPacket.INSTANCE)
        connection.send(ServerboundMovePlayerPacket.Pos(pos.x, pos.y + 0.0625, pos.z, false, false))
        connection.send(ServerboundClientTickEndPacket.INSTANCE) // for 26.3
        connection.send(ServerboundMovePlayerPacket.Pos(pos, false, false))
        connection.send(ServerboundClientTickEndPacket.INSTANCE) // for 26.3
    }

    private fun canCrit(player: LocalPlayer): Boolean {
        return player.fallDistance > 0.0 && !player.onGround() && !player.onClimbable() && !player.isInWater && !player.isMobilityRestricted && !player.isPassenger
    }

}
