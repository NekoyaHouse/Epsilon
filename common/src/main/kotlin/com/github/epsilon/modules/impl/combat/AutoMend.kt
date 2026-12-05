package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.world.item.Items

object AutoMend : Module("Auto Mend", Category.COMBAT) {

    private enum class SwitchMode {
        Normal,
        Silent,
    }

    private val switchMode by enumSetting("Switch Mode", SwitchMode.Normal)
    private val swingHand by boolSetting("Swing Hand", false)

    private var shouldSwapBack = false

    init {
        onEnable {
            shouldSwapBack = false
        }

        onDisable {
            if (shouldSwapBack) {
                runSafe { InvUtils.swapBack() }
            }
            shouldSwapBack = false
        }

        safeEventHandler<PlayerTickEvent.Pre> {
            val result = InvUtils.findInHotbar(Items.EXPERIENCE_BOTTLE)
            if (!result.found()) return@safeEventHandler

            RotationManager.setRotations(Rotation(player.yRot, 90f), 180.0, RotationPriority.High)

            InvUtils.swap(result.slot, true)

            val hand = result.getHand()
            gameMode.useItem(player, hand)
            SwingMode.of(swingHand).interactSwing(hand)

            when (switchMode) {
                SwitchMode.Normal -> shouldSwapBack = true
                SwitchMode.Silent -> InvUtils.swapBack()
            }
        }
    }

}
