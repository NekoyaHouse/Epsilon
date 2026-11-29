package com.github.epsilon.modules.impl.movement.elytrafly

import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.managers.InteractionManager
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.component.DataComponents
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.item.ItemStack

/** 保存一次换胸甲事务的玩家、菜单和两端物品；跨世界或用户改槽后放弃恢复。 */
internal class FlightChestSwap private constructor(
    private val player: LocalPlayer,
    private val source: Int,
    private val chestBefore: ItemStack,
    private val sourceBefore: ItemStack,
) {
    private var restored = false

    /** false 仅表示容器占用，可在下一 tick 重试；用户改物品则视为事务结束。 */
    fun restore(): Boolean {
        if (restored) return true
        if (mc.player !== player || mc.level !== player.level()) { restored = true; return true }
        val menu = player.inventoryMenu
        if (!sameIgnoringDamage(menu.getSlot(6).item, sourceBefore) || !sameIgnoringDamage(menu.getSlot(source).item, chestBefore)) {
            restored = true
            return true
        }
        if (player.containerMenu !== menu || !menu.carried.isEmpty) return false
        clickSwap(player, source)
        restored = true
        return true
    }

    companion object {
        fun begin(player: LocalPlayer, inventorySlot: Int): FlightChestSwap? {
            val menu = player.inventoryMenu
            if (player.containerMenu !== menu || !menu.carried.isEmpty) return null
            val source = menu.slots.indexOfFirst { it.container === player.inventory && it.containerSlot == inventorySlot }
            if (source < 0 || source == 6) return null
            val transaction = FlightChestSwap(player, source, menu.getSlot(6).item.copy(), menu.getSlot(source).item.copy())
            clickSwap(player, source)
            return transaction
        }

        private fun clickSwap(player: LocalPlayer, source: Int) {
            InteractionManager.executeInteractions {
                if (this.player !== player) return@executeInteractions
                clickSlot(player.inventoryMenu.containerId, source, 0, ContainerInput.PICKUP)
                clickSlot(player.inventoryMenu.containerId, 6, 0, ContainerInput.PICKUP)
                clickSlot(player.inventoryMenu.containerId, source, 0, ContainerInput.PICKUP)
            }
        }

        private fun sameIgnoringDamage(left: ItemStack, right: ItemStack): Boolean {
            val a = left.copy(); val b = right.copy()
            a.remove(DataComponents.DAMAGE); b.remove(DataComponents.DAMAGE)
            return a.count == b.count && ItemStack.isSameItemSameComponents(a, b)
        }
    }
}
