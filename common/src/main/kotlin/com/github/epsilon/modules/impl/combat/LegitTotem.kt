package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.kernel.gameplay.inventory.ClickSlotUtils
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.minecraft.world.item.Items

object LegitTotem : Module("Legit Totem", Category.COMBAT) {

    private val autoSwitchToTotem by boolSetting("Auto Switch To Totem", true)
    private val hotbarTotem by boolSetting("Hotbar Totem", true)
    private val hotbarSlot by intSetting("Hotbar Slot", 9, 1..9, 1, { autoSwitchToTotem || hotbarTotem })
    private val tickDelay by intSetting("Tick Delay", 1, 0..20, 1)

    private var remainingDelay = 0

    init {
        onEnable {
            resetDelay()
        }

        onDisable {
            resetDelay()
        }

        safeEventHandler<ClientTickEvent.Pre> {
            val screen = mc.gui.screen()
            if (screen !is InventoryScreen) {
                resetDelay()
                return@safeEventHandler
            }

            val focusedSlot = screen.hoveredSlot?.slot() ?: return@safeEventHandler
            if (focusedSlot.container !== player.inventory || focusedSlot.containerSlot !in 0..35) {
                return@safeEventHandler
            }

            val targetHotbarIndex = hotbarSlot - 1
            if (autoSwitchToTotem) {
                player.inventory.selectedSlot = targetHotbarIndex
            }

            if (!focusedSlot.item.`is`(Items.TOTEM_OF_UNDYING)) {
                return@safeEventHandler
            }

            if (remainingDelay > 0) {
                remainingDelay--
                return@safeEventHandler
            }

            val menuSlot = focusedSlot.index
            val containerId = screen.menu.containerId
            if (!player.offhandItem.`is`(Items.TOTEM_OF_UNDYING)) {
                ClickSlotUtils.swap(containerId, menuSlot, 40)
                resetDelay()
                return@safeEventHandler
            }

            if (hotbarTotem && !player.inventory.getItem(targetHotbarIndex).`is`(Items.TOTEM_OF_UNDYING)) {
                ClickSlotUtils.swap(containerId, menuSlot, targetHotbarIndex)
                resetDelay()
            }
        }
    }

    private fun resetDelay() {
        remainingDelay = tickDelay
    }

}
