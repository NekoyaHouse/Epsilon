package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.LevelUpdateEvent
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.events.impl.RespawnEvent
import com.github.epsilon.kernel.gameplay.inventory.ClickSlotUtils
import com.github.epsilon.kernel.gameplay.inventory.NavenInvUtils.getItemCount
import com.github.epsilon.kernel.gameplay.inventory.NavenInvUtils.getItemSlot
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.kernel.jvm.runSafeOrFalse
import com.github.epsilon.managers.MultiActionsManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.world.item.Item
import net.minecraft.world.item.Items

object AutoTotem : Module("Auto Totem", Category.COMBAT) {

    private val health by doubleSetting("Health", 16.0, 0.0..36.0, 0.5)
    private val checkGapple by boolSetting("Check Gapple", true)
    private val stopSprinting by boolSetting("Stop Sprinting", true)
    private val cancelInput by boolSetting("Cancel Input", true)

    private var multiActionRequestedThisTick = false

    init {
        onEnable {
            multiActionRequestedThisTick = false
            releaseMultiActions()
        }

        onDisable {
            multiActionRequestedThisTick = false
            releaseMultiActions()
        }

        handler<GameLeftEvent>(alwaysListening = true) {
            multiActionRequestedThisTick = false
            MultiActionsManager.cancel(this)
        }

        handler<LevelUpdateEvent>(alwaysListening = true) {
            multiActionRequestedThisTick = false
            MultiActionsManager.cancel(this)
        }

        handler<RespawnEvent>(alwaysListening = true) {
            multiActionRequestedThisTick = false
            MultiActionsManager.cancel(this)
        }

        safeEventHandler<PlayerTickEvent.Pre> {
            multiActionRequestedThisTick = false
            try {
                if (!shouldHoldTotem()) {
                    return@safeEventHandler
                }

                if (player.offhandItem.`is`(Items.TOTEM_OF_UNDYING)) {
                    return@safeEventHandler
                }

                val slot = getItemSlot(Items.TOTEM_OF_UNDYING)
                if (slot == -1) {
                    return@safeEventHandler
                }

                if (!prepareInventoryClick()) {
                    return@safeEventHandler
                }

                moveItemToOffhand(slot)
            } finally {
                if (!multiActionRequestedThisTick) {
                    releaseMultiActions()
                }
            }
        }
    }

    private fun NonNullContext.prepareInventoryClick(): Boolean {
        if (!stopSprinting && !cancelInput) return true

        if (MultiActionsManager.isReadyForAction(player, stopSprinting, cancelInput)) {
            if (stopSprinting) {
                MultiActionsManager.holdSprintUntilTickEnd(this@AutoTotem)
            }
            return true
        }

        multiActionRequestedThisTick = true
        if (stopSprinting) {
            MultiActionsManager.requestStopSprinting(this@AutoTotem)
        }
        if (cancelInput) {
            MultiActionsManager.requestCancelInput(this@AutoTotem)
        }
        return false
    }

    private fun releaseMultiActions() {
        MultiActionsManager.releaseStopSprinting(this)
        MultiActionsManager.releaseCancelInput(this)
    }

    override fun getInfo(): String? = runSafe { getItemCount(Items.TOTEM_OF_UNDYING).toString() }

    private fun NonNullContext.shouldHoldTotem(): Boolean {
        val totalHealth = player.health + player.absorptionAmount

        if (totalHealth <= health.toFloat()) {
            return true
        }

        if (player.offhandItem.isEmpty) {
            return true
        }

        if (checkGapple) {
            val mainHandItem: Item = player.mainHandItem.item
            if (mainHandItem === Items.GOLDEN_APPLE || mainHandItem === Items.ENCHANTED_GOLDEN_APPLE) {
                return true
            }
        }

        return false
    }

    private fun NonNullContext.moveItemToOffhand(slot: Int) {
        var target = slot
        if (target < 9) {
            target += 36
        }

        ClickSlotUtils.click(target)
        ClickSlotUtils.click(45)

        if (!player.inventoryMenu.carried.isEmpty) {
            ClickSlotUtils.click(target)
        }
    }

    val isOffhandLocked: Boolean
        get() = isEnabled && runSafeOrFalse { shouldHoldTotem() }

}
