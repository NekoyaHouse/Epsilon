package com.github.epsilon.modules.impl.player

import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.LevelUpdateEvent
import com.github.epsilon.events.impl.RespawnEvent
import com.github.epsilon.kernel.gameplay.inventory.ClickSlotUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.MultiActionsManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.combat.AutoTotem
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.inventory.InventoryMenu
import net.minecraft.world.item.ItemStack

object AutoReplenish : Module("Auto Replenish", Category.PLAYER) {
    private val minCount by intSetting("Min Count", 8, 1..63, 1)
    private val delay by intSetting("Delay", 1, 0..100, 1)
    private val offhand by boolSetting("Offhand", true)
    private val unstackable by boolSetting("Unstackable", true)
    private val sameEnchants by boolSetting("Same Enchants", true, { unstackable })
    private val searchHotbar by boolSetting("Search Hotbar", false)
    private val stopSprinting by boolSetting("Stop Sprinting", true)
    private val cancelInput by boolSetting("Cancel Input", true)
    private val excludedItems by itemListSetting("Excluded Items", emptyList())

    private val items = Array(Inventory.SELECTION_SIZE + 1) { ItemStack.EMPTY }
    private var trackedPlayer: LocalPlayer? = null
    private var refreshItems = true
    private var tickDelayLeft = 0
    private var requestedThisTick = false

    init {
        onEnable {
            resetTracking()
            releaseMultiActions()
        }

        onDisable {
            resetTracking()
            releaseMultiActions()
        }

        handler<GameLeftEvent>(alwaysListening = true) {
            resetTracking()
            MultiActionsManager.cancel(this)
        }

        handler<LevelUpdateEvent>(alwaysListening = true) {
            resetTracking()
            MultiActionsManager.cancel(this)
        }

        handler<RespawnEvent>(alwaysListening = true) {
            resetTracking()
            MultiActionsManager.cancel(this)
        }

        safeEventHandler<ClientTickEvent.Pre> {
            requestedThisTick = false
            try {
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

                for (slot in 0 until Inventory.SELECTION_SIZE) {
                    if (!checkSlot(slot, player.inventory.getItem(slot))) return@safeEventHandler
                }

                if (offhand && !AutoTotem.isOffhandLocked) {
                    if (!checkSlot(Inventory.SELECTION_SIZE, player.offhandItem)) return@safeEventHandler
                }

                fillItems()
                tickDelayLeft = delay
            } finally {
                if (!requestedThisTick) {
                    releaseMultiActions()
                }
            }
        }
    }

    private fun resetTracking() {
        trackedPlayer = null
        refreshItems = true
        tickDelayLeft = delay
        requestedThisTick = false
        items.fill(ItemStack.EMPTY)
    }

    private fun NonNullContext.prepareInventoryClick(): Boolean {
        if (!stopSprinting && !cancelInput) return true

        if (MultiActionsManager.isReadyForAction(player, stopSprinting, cancelInput)) {
            if (stopSprinting) {
                MultiActionsManager.holdSprintUntilTickEnd(this@AutoReplenish)
            }
            return true
        }

        requestedThisTick = true
        if (stopSprinting) {
            MultiActionsManager.requestStopSprinting(this@AutoReplenish)
        }
        if (cancelInput) {
            MultiActionsManager.requestCancelInput(this@AutoReplenish)
        }
        return false
    }

    private fun releaseMultiActions() {
        MultiActionsManager.releaseStopSprinting(this)
        MultiActionsManager.releaseCancelInput(this)
    }

    private fun NonNullContext.checkSlot(snapshotSlot: Int, stack: ItemStack): Boolean {
        val previous = items[snapshotSlot]
        if (stack.item in excludedItems || previous.item in excludedItems) return true

        val slot = if (snapshotSlot == Inventory.SELECTION_SIZE) Inventory.SLOT_OFFHAND else snapshotSlot
        val fromSlot = when {
            !stack.isEmpty && stack.isStackable && stack.count <= minCount && stack.count < stack.maxStackSize ->
                findItem(stack, slot, minCount - stack.count + 1, mustCombine = true)

            stack.isEmpty && !previous.isEmpty && (previous.isStackable || unstackable) ->
                findItem(previous, slot, if (previous.isStackable) minCount + 1 else 1, mustCombine = false)

            else -> -1
        }
        if (fromSlot == -1) return true
        if (!prepareInventoryClick()) return false

        val source = menuSlot(fromSlot)
        ClickSlotUtils.click(source)
        ClickSlotUtils.click(menuSlot(slot))
        if (!player.inventoryMenu.carried.isEmpty) {
            ClickSlotUtils.click(source)
        }
        return true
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
