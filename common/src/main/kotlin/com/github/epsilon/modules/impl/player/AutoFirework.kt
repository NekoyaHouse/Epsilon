package com.github.epsilon.modules.impl.player

import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.world.item.Items

object AutoFirework : Module("Auto Firework", Category.PLAYER) {

    private val activateKey by keybindSetting("Activate Key", -1)
    private val delay by intSetting("Delay", 0, 0..20, 1)
    private val switchBack by boolSetting("Switch Back", true)
    private val switchDelay by intSetting("Switch Delay", 0, 0..20, 1)

    private var hasUsedFirework = false
    private var useDelayCounter = 0
    private var previousSelectedSlot = -1
    private var switchDelayCounter = 0
    private var cooldownCounter = 0
    private var isKeyDown = false

    init {
        onEnable {
            resetState()
            isKeyDown = false
        }

        safeEventHandler<PlayerTickEvent.Pre> {
            val pressed = KeybindUtils.isPressed(activateKey)
            if (!pressed) {
                isKeyDown = false
            }

            if (cooldownCounter > 0) {
                --cooldownCounter
                return@safeEventHandler
            }

            if (pressed) {
                if (isKeyDown && previousSelectedSlot == -1) return@safeEventHandler
                isKeyDown = true

                if (previousSelectedSlot == -1) {
                    previousSelectedSlot = player.inventory.selectedSlot
                }

                val result = InvUtils.findInHotbar(Items.FIREWORK_ROCKET)
                if (!result.found()) {
                    resetState()
                    return@safeEventHandler
                }

                player.inventory.selectedSlot = result.slot

                if (useDelayCounter < delay) {
                    ++useDelayCounter
                    return@safeEventHandler
                }

                if (!hasUsedFirework) {
                    gameMode.useItem(player, result.getHand())
                    hasUsedFirework = true
                    if (!switchBack) {
                        resetState()
                    }
                }

                if (hasUsedFirework && switchBack) {
                    if (switchDelayCounter < switchDelay) {
                        ++switchDelayCounter
                        return@safeEventHandler
                    }

                    if (previousSelectedSlot != -1) {
                        player.inventory.selectedSlot = previousSelectedSlot
                    }

                    resetState()
                }
            }
        }
    }

    private fun resetState() {
        previousSelectedSlot = -1
        useDelayCounter = 0
        switchDelayCounter = 0
        cooldownCounter = 4
        hasUsedFirework = false
    }

}
