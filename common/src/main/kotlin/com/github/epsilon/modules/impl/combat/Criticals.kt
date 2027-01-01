package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.MultiActionsManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.client.player.LocalPlayer
import net.minecraft.network.protocol.game.ServerboundAttackPacket
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.LivingEntity

object Criticals : Module("Criticals", Category.COMBAT) {

    private enum class Mode {
        Packet,
        Legit
    }

    private val modeSetting = enumSetting("Mode", Mode.Legit, onChanged = { resetState() })
    private val mode by modeSetting

    internal val isHitSelectTick: Boolean
        get() = fallTicks == 2

    private var fallTicks = 0
    private var lastWaitTick = -1
    private var waitTicks = 0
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

        safeEventHandler<PlayerTickEvent.Pre>(EventPriority.HIGHEST) {
            val falling = player.fallDistance > 0.0 && player.fallDistance < 1.0 && !player.onGround()
            fallTicks = if (falling && canPrepareCrit(player)) fallTicks + 1 else 0
        }
    }

    private fun resetState() {
        fallTicks = 0
        lastWaitTick = -1
        waitTicks = 0
        positionSent = true
    }

    internal fun prepareSprintForCrit(player: LocalPlayer) {
        if (player.onGround() || player.fallDistance >= 1.0 || fallTicks > 2) return
        if (isDescending(player) && canPrepareCrit(player)) {
            MultiActionsManager.holdSprintUntilTickEnd(this)
        }
    }

    internal fun shouldWaitForCrit(player: LocalPlayer, charged: Boolean): Boolean {
        if (!canPrepareCrit(player)) return false
        if (player.onGround()) {
            if (!mc.options.keyJump.isDown) return false
        } else {
            if (charged && player.fallDistance > 0.0 && MultiActionsManager.isSprintStopped(player)) return false
            if (isDescending(player)) MultiActionsManager.holdSprintUntilTickEnd(this)
        }

        if (!charged) return true
        if (player.tickCount != lastWaitTick + 1) waitTicks = 0
        if (waitTicks >= 10) return false
        lastWaitTick = player.tickCount
        waitTicks++
        return true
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

    private fun isDescending(player: LocalPlayer): Boolean = player.fallDistance > 0.0 || player.deltaMovement.y < 0.0

    private fun canPrepareCrit(player: LocalPlayer): Boolean =
        isEnabled && mode == Mode.Legit &&
                !player.onClimbable() && !player.isInWater && !player.isInLava &&
                !player.isMobilityRestricted && !player.isPassenger &&
                !player.abilities.flying && !player.isFallFlying &&
                !player.hasEffect(MobEffects.LEVITATION) && !player.hasEffect(MobEffects.SLOW_FALLING)

}
