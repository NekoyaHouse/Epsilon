package com.github.epsilon.modules.impl.player

import com.github.epsilon.events.api.handler
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.LevelUpdateEvent
import com.github.epsilon.events.impl.RespawnEvent
import com.github.epsilon.kernel.gameplay.inventory.ClickSlotUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.managers.MultiActionsManager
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
    private val stopSprinting by boolSetting("Stop Sprinting", true)
    private val cancelInput by boolSetting("Cancel Input", true)

    private enum class PendingSwap {
        NONE,
        ENABLE,
        DISABLE,
    }

    private var pendingSwap = PendingSwap.NONE

    init {
        onEnable {
            if (pendingSwap == PendingSwap.DISABLE) {
                pendingSwap = PendingSwap.NONE
                MultiActionsManager.cancelPendingAction(this)
                if (!stayOn) toggle()
                return@onEnable
            }
            triggerSwap(fromEnable = true)
        }

        onDisable {
            if (pendingSwap == PendingSwap.ENABLE) {
                pendingSwap = PendingSwap.NONE
                MultiActionsManager.cancelPendingAction(this)
                return@onDisable
            }
            if (stayOn) {
                triggerSwap(fromEnable = false)
            }
        }

        handler<GameLeftEvent>(alwaysListening = true) {
            clearPendingSwap()
        }

        handler<LevelUpdateEvent>(alwaysListening = true) {
            clearPendingSwap()
        }

        handler<RespawnEvent>(alwaysListening = true) {
            clearPendingSwap()
        }
    }

    fun swap() {
        runSafe {
            performSwap()
        }
    }

    override fun notifyStateChange(enabled: Boolean) {
        if (stayOn) {
            super.notifyStateChange(enabled)
        } else if (enabled) {
            NotificationManager.moduleTriggered(translatedName, notificationHash)
        }
    }

    private fun triggerSwap(fromEnable: Boolean) {
        val completedImmediately = runSafe {
            if (findSwapSlot() == -1) {
                return@runSafe true
            }

            if (!stopSprinting && !cancelInput) {
                performSwap()
                return@runSafe true
            }

            pendingSwap = if (fromEnable) PendingSwap.ENABLE else PendingSwap.DISABLE
            MultiActionsManager.runWhenReady(
                owner = this@ChestSwap,
                stopSprinting = stopSprinting,
                cancelInput = cancelInput,
            ) {
                pendingSwap = PendingSwap.NONE
                performSwap()
                if (fromEnable && !stayOn && isEnabled) {
                    toggle()
                }
            }
        } ?: true

        if (completedImmediately && fromEnable && !stayOn && isEnabled) {
            toggle()
        }
    }

    private fun clearPendingSwap() {
        val wasPendingEnable = pendingSwap == PendingSwap.ENABLE
        pendingSwap = PendingSwap.NONE
        MultiActionsManager.cancel(this)
        if (wasPendingEnable && !stayOn && isEnabled) {
            toggle()
        }
    }

    private fun NonNullContext.performSwap() {
        val slot = findSwapSlot()
        if (slot != -1) {
            equip(slot)
        }
    }

    private fun NonNullContext.findSwapSlot(): Int {
        if (player.containerMenu !== player.inventoryMenu) return -1

        val currentItem = player.getItemBySlot(EquipmentSlot.CHEST)

        return if (currentItem.has(DataComponents.GLIDER)) {
            findChestplateSlot()
        } else if (currentItem.get(DataComponents.EQUIPPABLE)?.slot() == EquipmentSlot.CHEST) {
            findElytraSlot()
        } else {
            val chestplateSlot = findChestplateSlot()
            if (chestplateSlot != -1) chestplateSlot else findElytraSlot()
        }
    }

    private fun NonNullContext.findChestplateSlot(): Int {
        val items = player.inventory.nonEquipmentItems
        return findBestChestplateSlot(
            size = items.size,
            isDiamond = { items[it].item === Items.DIAMOND_CHESTPLATE },
            isNetherite = { items[it].item === Items.NETHERITE_CHESTPLATE },
            mode = chestplate,
        )
    }

    private fun NonNullContext.findElytraSlot(): Int {
        val items = player.inventory.nonEquipmentItems
        for (i in 0 until items.size) {
            if (items[i].has(DataComponents.GLIDER)) {
                return i
            }
        }
        return -1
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
