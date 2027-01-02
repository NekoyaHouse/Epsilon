package com.github.epsilon.modules.impl.combat.elytracombat.helper

import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.impl.movement.elytrafly.ElytraFly
import net.minecraft.core.component.DataComponents
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

internal class SpearBoost(private val equipment: ElytraEquipment) {
    private var retryAt = 0

    fun reset() {
        retryAt = 0
    }

    context(nn: NonNullContext)
    fun active() = nn.player.tickCount < retryAt || nn.hasAttachedRocket()

    context(nn: NonNullContext)
    fun hasRocket() = slot() != null

    context(nn: NonNullContext)
    private fun slot() = equipment.findItem(offhandFirst = true) { usable(it) }

    context(nn: NonNullContext)
    fun prepare(): Int? {
        val player = nn.player
        if (player.onGround() || player.isInLiquid || player.isUsingItem || active()) return null
        val slot = slot() ?: return null
        if (Inventory.isHotbarSlot(slot) && !equipment.selectHotbarSlot(slot)) return null
        return slot
    }

    context(nn: NonNullContext)
    fun fireInFakeFly(useViaPosRot: Boolean = false) {
        val player = nn.player
        if (player.onGround() || player.isInLiquid || player.isUsingItem || active()) return
        val slot = slot() ?: return
        if (!ElytraFly.fireRocketInFakeFly(slot, useViaPosRot = useViaPosRot)) return
        val ping = nn.connection.getPlayerInfo(player.uuid)?.latency ?: 0
        retryAt = player.tickCount + 5 + (ping / 50).coerceIn(0, 8)
    }

    context(nn: NonNullContext)
    fun fire(slot: Int, useViaPosRot: Boolean = false) {
        val player = nn.player
        if (!player.isFallFlying || player.onGround() || player.isInLiquid || player.isUsingItem || active()) return
        if (Inventory.isHotbarSlot(slot) && slot != player.inventory.selectedSlot) return
        val fired = if (useViaPosRot && RotationManager.isActive()) {
            withViaPosRot(RotationManager.getRotation(), RotationManager.getLastRotation()) {
                equipment.useRocket(slot) { usable(it) }
            }
        } else {
            equipment.useRocket(slot) { usable(it) }
        }
        if (!fired) return
        // 发射到收到服务端实体之间有延迟，不重复消耗烟花。
        val ping = nn.connection.getPlayerInfo(player.uuid)?.latency ?: 0
        retryAt = player.tickCount + 5 + (ping / 50).coerceIn(0, 8)
    }

    // 带烟火之星的火箭爆炸时会伤害佩戴鞘翅的玩家。
    context(nn: NonNullContext)
    private fun usable(stack: ItemStack) = stack.`is`(Items.FIREWORK_ROCKET) &&
            stack.get(DataComponents.FIREWORKS)?.explosions()
                .isNullOrEmpty() && !nn.player.cooldowns.isOnCooldown(stack)
}
