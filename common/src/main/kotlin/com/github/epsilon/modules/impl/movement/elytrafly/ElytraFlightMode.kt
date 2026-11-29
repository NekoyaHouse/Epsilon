package com.github.epsilon.modules.impl.movement.elytrafly

import com.github.epsilon.events.impl.*
import com.github.epsilon.kernel.MinecraftWrapper
import com.github.epsilon.managers.InteractionManager
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket

/** Slimefun 飞控在 Epsilon 客户端 tick、物理和网络阶段的接入边界。Lite 使用自己的旧接口。 */
abstract class ElytraFlightMode(protected val elytraFly: ElytraFly) {
    protected val mc get() = MinecraftWrapper.mc
    open fun onEnable() {}
    open fun onDisable() {}
    open fun onWorldChanged() {}
    open fun onPlayerTick() {}
    open fun onPostTick() {}
    open fun onTravel(event: TravelEvent) {}
    open fun onMovement(event: FallFlyingMovementEvent) {}
    open fun onKeyboardInput(event: KeyboardInputEvent) {}
    open fun onFallFlying(event: FallFlyingEvent) {}
    open fun onFireworkUpdate(event: FireworkRotationEvent) {}
    open fun onSendPosition(event: SendPositionEvent) {}
    open fun onPacket(event: PacketEvent.ReceiveMain) {}
    open fun afterEntityData(entityId: Int) {}

    protected fun startFallFlying(): Boolean = InteractionManager.executeInteractions {
        if (!player.tryToStartFallFlying()) return@executeInteractions false
        sendPacket(ServerboundPlayerCommandPacket(player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING))
        true
    } ?: false
}
