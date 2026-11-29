package com.github.epsilon.modules.impl.player

import com.github.epsilon.managers.InteractionManager
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.kernel.gameplay.inventory.InvUtils.findInHotbar
import com.github.epsilon.managers.InteractionManager.Interactions
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

object AutoFirework : Module("Auto Firework", Category.PLAYER, modulePriority = 350) {

    private val activateKey by keybindSetting("Activate Key", -1)
    private val delay by intSetting("Delay", 0, 0..20, 1)
    private val switchBack by boolSetting("Switch Back", true)
    private val switchDelay by intSetting("Switch Delay", 0, 0..20, 1)

    private var hasUsedFirework = false
    private var useDelayCounter = 0
    private var previousSelectedSlot = -1
    private var switchDelayCounter = 0
    private var cooldownCounter = 0
    private var previousItem: ItemStack? = null
    private var isKeyDown = false

    init {
        onEnable {
            resetState()
            isKeyDown = false
        }

        safeEventHandler<PlayerTickEvent.Pre> {
            InteractionManager.recordInteractions {
                val pressed = KeybindUtils.isPressed(activateKey)
                if (!pressed) {
                    isKeyDown = false
                }

                if (cooldownCounter > 0) {
                    --cooldownCounter
                    return@recordInteractions
                }

                if (pressed) {
                    if (isKeyDown && previousSelectedSlot == -1) return@recordInteractions
                    isKeyDown = true

                    if (previousSelectedSlot == -1) {
                        previousSelectedSlot = player.inventory.selectedSlot
                        previousItem = player.mainHandItem
                    }

                    val firework = findInHotbar(Items.FIREWORK_ROCKET)
                    if (!firework.found()) {
                        resetState()
                        return@recordInteractions
                    }

                    select(firework.slot, sync = false)

                    if (useDelayCounter < delay) {
                        ++useDelayCounter
                        return@recordInteractions
                    }

                    if (!hasUsedFirework) {
                        use(firework.getHand())
                        hasUsedFirework = true
                        if (!switchBack) {
                            resetState()
                        }
                    }

                    if (hasUsedFirework && switchBack) {
                        handleSwitchBack()
                    }
                }
            }
        }
    }

    private fun Interactions.handleSwitchBack() {
        if (switchDelayCounter < switchDelay) {
            ++switchDelayCounter
            return
        }

        if (previousSelectedSlot != -1) {
            select(previousSelectedSlot, sync = false)
        }

        resetState()
    }

    private fun resetState() {
        previousSelectedSlot = -1
        previousItem = null
        useDelayCounter = 0
        switchDelayCounter = 0
        cooldownCounter = 4
        hasUsedFirework = false
    }

}
