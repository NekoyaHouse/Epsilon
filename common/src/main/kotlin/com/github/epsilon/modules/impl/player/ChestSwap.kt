package com.github.epsilon.modules.impl.player

import com.github.epsilon.kernel.gameplay.inventory.ClickSlotUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.managers.NotificationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.core.component.DataComponents
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.inventory.InventoryMenu
import net.minecraft.world.item.Items

object ChestSwap : Module("Chest Swap", Category.PLAYER) {

    private enum class Chestplate {
        Diamond,
        Netherite,
        PreferDiamond,
        PreferNetherite,
    }

    private const val CHEST_ARMOR_SLOT_ID = InventoryMenu.ARMOR_SLOT_START + 1

    private val chestplate by enumSetting("Chestplate", Chestplate.PreferNetherite)
    private val stayOn by boolSetting("Stay On", false)
    private val closeInventory by boolSetting("Close Inventory", true)

    init {
        onEnable {
            swap()
            if (!stayOn) toggle()
        }

        onDisable {
            if (stayOn) swap()
        }
    }

    fun swap() {
        runSafe {
            val currentItem = player.getItemBySlot(EquipmentSlot.CHEST)

            if (currentItem.has(DataComponents.GLIDER)) {
                equipChestplate()
            } else if (currentItem.get(DataComponents.EQUIPPABLE)?.slot() == EquipmentSlot.CHEST) {
                equipElytra()
            } else {
                if (!equipChestplate()) equipElytra()
            }
        }
    }

    override fun notifyStateChange(enabled: Boolean) {
        if (stayOn) {
            super.notifyStateChange(enabled)
        } else if (enabled) {
            NotificationManager.moduleTriggered(translatedName, notificationHash)
        }
    }

    private fun NonNullContext.equipChestplate(): Boolean {
        val items = player.inventory.nonEquipmentItems
        val bestSlot = findBestChestplateSlot(
            size = items.size,
            isDiamond = { items[it].item === Items.DIAMOND_CHESTPLATE },
            isNetherite = { items[it].item === Items.NETHERITE_CHESTPLATE },
            mode = chestplate,
        )

        if (bestSlot != -1) equip(bestSlot)
        return bestSlot != -1
    }

    private fun NonNullContext.equipElytra() {
        val items = player.inventory.nonEquipmentItems
        for (i in 0 until items.size) {
            if (items[i].has(DataComponents.GLIDER)) {
                equip(i)
                break
            }
        }
    }

    private fun NonNullContext.equip(slot: Int) {
        if (player.containerMenu !== player.inventoryMenu) return

        val fromSlotId = toInventoryMenuSlotId(slot)
        val hadEmptyCursor = player.containerMenu.carried.isEmpty

        ClickSlotUtils.click(fromSlotId)
        ClickSlotUtils.click(CHEST_ARMOR_SLOT_ID)
        if (hadEmptyCursor && !player.containerMenu.carried.isEmpty) {
            ClickSlotUtils.click(fromSlotId)
        }

        if (closeInventory) {
            // 原版客户端在操作背包后即使未发送过打开容器包，也会发送容器 ID 为 0 的关闭包。
            connection.send(ServerboundContainerClosePacket(InventoryMenu.CONTAINER_ID))
        }
    }

    private fun findBestChestplateSlot(
        size: Int,
        isDiamond: (Int) -> Boolean,
        isNetherite: (Int) -> Boolean,
        mode: Chestplate,
    ): Int {
        var bestSlot = -1

        for (i in 0 until size) {
            when (mode) {
                Chestplate.Diamond -> {
                    if (isDiamond(i)) {
                        return i
                    }
                }

                Chestplate.Netherite -> {
                    if (isNetherite(i)) {
                        return i
                    }
                }

                Chestplate.PreferDiamond -> {
                    if (isDiamond(i)) {
                        return i
                    } else if (isNetherite(i)) {
                        bestSlot = i
                    }
                }

                Chestplate.PreferNetherite -> {
                    if (isDiamond(i)) {
                        bestSlot = i
                    } else if (isNetherite(i)) {
                        return i
                    }
                }
            }
        }

        return bestSlot
    }

    internal fun toInventoryMenuSlotId(inventoryIndex: Int): Int {
        return if (inventoryIndex in 0 until Inventory.SELECTION_SIZE) {
            InventoryMenu.USE_ROW_SLOT_START + inventoryIndex
        } else {
            inventoryIndex
        }
    }

}
