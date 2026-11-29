package com.github.epsilon.modules.impl.player

import com.github.epsilon.managers.InteractionManager
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.kernel.gameplay.inventory.ContainerClicks.click
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.combat.AutoTotem
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.inventory.InventoryMenu
import net.minecraft.world.item.ItemStack

object AutoReplenish : Module("Auto Replenish", Category.PLAYER, modulePriority = 15) {
    private val minCount by intSetting("Min Count", 8, 1..63, 1)
    private val delay by intSetting("Delay", 1, 0..100, 1)
    private val offhand by boolSetting("Offhand", true)
    private val unstackable by boolSetting("Unstackable", true)
    private val sameEnchants by boolSetting("Same Enchants", true, { unstackable })
    private val searchHotbar by boolSetting("Search Hotbar", false)
    private val excludedItems by itemListSetting("Excluded Items", emptyList())

    private val items = Array(Inventory.SELECTION_SIZE + 1) { ItemStack.EMPTY }
    private var trackedPlayer: LocalPlayer? = null
    private var refreshItems = true
    private var tickDelayLeft = 0

    init {
        onEnable {
            resetTracking()
        }

        onDisable {
            resetTracking()
        }

        safeEventHandler<PlayerTickEvent.Pre> {
            if (trackedPlayer !== player) {
                trackedPlayer = player
                refreshItems = true
                tickDelayLeft = delay
            }

            if (mc.gui.screen() != null || player.containerMenu !== player.inventoryMenu ||
                !player.inventoryMenu.carried.isEmpty
            ) {
                refreshItems = true
                return@safeEventHandler
            }

            if (refreshItems) {
                fillItems()
                refreshItems = false
            }

            if (tickDelayLeft > 0) {
                tickDelayLeft--
                return@safeEventHandler
            }

            InteractionManager.recordInteractions {
                for (slot in 0 until Inventory.SELECTION_SIZE) {
                    checkSlot(slot, player.inventory.getItem(slot))
                }

                if (offhand && !AutoTotem.isOffhandLocked) {
                    checkSlot(Inventory.SELECTION_SIZE, player.offhandItem)
                }

                fillItems()
                tickDelayLeft = delay
            }
        }
    }

    private fun resetTracking() {
        trackedPlayer = null
        refreshItems = true
        tickDelayLeft = delay
        items.fill(ItemStack.EMPTY)
    }

    private fun NonNullContext.checkSlot(snapshotSlot: Int, stack: ItemStack) {
        val previous = items[snapshotSlot]
        if (stack.item in excludedItems || previous.item in excludedItems) return

        val slot = if (snapshotSlot == Inventory.SELECTION_SIZE) Inventory.SLOT_OFFHAND else snapshotSlot
        val fromSlot = when {
            !stack.isEmpty && stack.isStackable && stack.count <= minCount && stack.count < stack.maxStackSize ->
                findItem(stack, slot, minCount - stack.count + 1, mustCombine = true)

            stack.isEmpty && !previous.isEmpty && (previous.isStackable || unstackable) ->
                findItem(previous, slot, if (previous.isStackable) minCount + 1 else 1, mustCombine = false)

            else -> -1
        }
        if (fromSlot == -1) return

        val source = menuSlot(fromSlot)
        click(source)
        click(menuSlot(slot))
        if (!player.inventoryMenu.carried.isEmpty) {
            click(source)
        }
    }

    private fun NonNullContext.findItem(
        lookFor: ItemStack,
        targetSlot: Int,
        goodEnoughCount: Int,
        mustCombine: Boolean,
    ): Int {
        val inventorySlot = findItemInRange(
            lookFor, targetSlot, goodEnoughCount, mustCombine,
            Inventory.INVENTORY_SIZE - 1 downTo Inventory.SELECTION_SIZE,
        )
        if (inventorySlot != -1 || !searchHotbar) return inventorySlot

        return findItemInRange(
            lookFor, targetSlot, goodEnoughCount, mustCombine,
            Inventory.SELECTION_SIZE - 1 downTo 0,
        )
    }

    private fun NonNullContext.findItemInRange(
        lookFor: ItemStack,
        targetSlot: Int,
        goodEnoughCount: Int,
        mustCombine: Boolean,
        slots: IntProgression,
    ): Int {
        var bestSlot = -1
        var bestCount = 0
        for (slot in slots) {
            if (slot == targetSlot) continue
            if (slot < Inventory.SELECTION_SIZE) {
                if (slot == player.inventory.selectedSlot) continue
                if (slot < targetSlot && targetSlot != player.inventory.selectedSlot &&
                    targetSlot != Inventory.SLOT_OFFHAND
                ) continue
            }

            val candidate = player.inventory.getItem(slot)
            if (candidate.isEmpty || candidate.item !== lookFor.item) continue
            if (mustCombine && !ItemStack.isSameItemSameComponents(lookFor, candidate)) continue
            if (sameEnchants && candidate.enchantments != lookFor.enchantments) continue

            if (candidate.count > bestCount) {
                bestSlot = slot
                bestCount = candidate.count
                if (bestCount >= goodEnoughCount) break
            }
        }
        return bestSlot
    }

    private fun menuSlot(slot: Int): Int = when {
        slot == Inventory.SLOT_OFFHAND -> InventoryMenu.SHIELD_SLOT
        slot < Inventory.SELECTION_SIZE -> InventoryMenu.USE_ROW_SLOT_START + slot
        else -> slot
    }

    private fun NonNullContext.fillItems() {
        for (slot in 0 until Inventory.SELECTION_SIZE) {
            items[slot] = player.inventory.getItem(slot).copy()
        }
        items[Inventory.SELECTION_SIZE] = player.offhandItem.copy()
    }
}
