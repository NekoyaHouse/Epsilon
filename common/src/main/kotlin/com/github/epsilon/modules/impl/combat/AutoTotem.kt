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
import com.github.epsilon.kernel.time.TickTimer
import com.github.epsilon.managers.MultiActionsManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.world.item.Item
import net.minecraft.world.item.Items

object AutoTotem : Module("Auto Totem", Category.COMBAT) {

    private val delay by intSetting("Delay", 250, 0..1000, 10)
    private val health by doubleSetting("Health", 16.0, 0.0..36.0, 0.5)
    private val checkGapple by boolSetting("Check Gapple", true)
    private val stopSprinting by boolSetting("Stop Sprinting", true)
    private val cancelInput by boolSetting("Cancel Input", true)

    private val timer = TickTimer()
    private var waitingToEquip = false
    private var requestedThisTick = false

    init {
        onEnable {
            resetState()
            releaseMultiActions()
        }

        onDisable {
            resetState()
            releaseMultiActions()
        }

        handler<GameLeftEvent>(alwaysListening = true) {
            resetState()
            MultiActionsManager.cancel(this)
        }

        handler<LevelUpdateEvent>(alwaysListening = true) {
            resetState()
            MultiActionsManager.cancel(this)
        }

        handler<RespawnEvent>(alwaysListening = true) {
            resetState()
            MultiActionsManager.cancel(this)
        }

        safeEventHandler<PlayerTickEvent.Pre> {
            requestedThisTick = false
            try {
                if (!shouldHoldTotem() || player.offhandItem.`is`(Items.TOTEM_OF_UNDYING)) {
                    waitingToEquip = false
                    return@safeEventHandler
                }

                val slot = getItemSlot(Items.TOTEM_OF_UNDYING)
                if (slot == -1) {
                    waitingToEquip = false
                    return@safeEventHandler
                }

                if (!waitingToEquip) {
                    timer.reset()
                    waitingToEquip = true
                }

                if (!timer.tick(delay) || !prepareInventoryClick()) {
                    return@safeEventHandler
                }

                waitingToEquip = false
                moveItemToOffhand(slot)
            } finally {
                if (!requestedThisTick) {
                    releaseMultiActions()
                }
            }
        }
    }

    private fun resetState() {
        waitingToEquip = false
        requestedThisTick = false
    }

    private fun NonNullContext.prepareInventoryClick(): Boolean {
        if (!stopSprinting && !cancelInput) return true

        if (MultiActionsManager.isReadyForAction(player, stopSprinting, cancelInput)) {
            if (stopSprinting) {
                MultiActionsManager.holdSprintUntilTickEnd(this@AutoTotem)
            }
            return true
        }

        requestedThisTick = true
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
