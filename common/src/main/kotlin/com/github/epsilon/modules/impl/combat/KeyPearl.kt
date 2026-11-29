package com.github.epsilon.modules.impl.combat

import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.KeyPressEvent
import com.github.epsilon.events.impl.MousePressEvent
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.kernel.gameplay.inventory.InvUtils.findInHotbar
import com.github.epsilon.kernel.gameplay.inventory.InvUtils.swap
import com.github.epsilon.kernel.gameplay.inventory.InvUtils.swapBack
import com.github.epsilon.kernel.gameplay.player.PlayerState.isEating
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.NotificationManager
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.movement.NoSlowdown
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.item.Items

object KeyPearl : Module("Key Pearl", Category.COMBAT) {

    private val activateKey by keybindSetting("Activate Key", InputConstants.UNKNOWN.value)
    private val pauseOnEat by boolSetting("Pause On Eat", true)
    private val degree by doubleSetting("Degree", 85.0, 0.0..90.0, 0.1)
    private val delay by intSetting("Delay", 0, 0..20, 1)
    private val switchBack by boolSetting("Switch Back", true)
    private val switchDelay by intSetting("Switch Delay", 0, 0..20, 1)
    private val swingHand by boolSetting("Swing Hand", true)

    private var pressed = false
    private var hasActivated = false
    private var clock = 0
    private var switchClock = 0

    init {
        onEnable {
            resetState()
            pressed = false
        }

        onDisable {
            resetState()
            pressed = false
        }

        handler<KeyPressEvent> { event ->
            if (event.getKey() == activateKey) {
                if (event.action == InputConstants.RELEASE) {
                    pressed = false
                } else if (mc.gui.screen() == null) {
                    pressed = true
                }
            }
        }

        handler<MousePressEvent> { event ->
            if (KeybindUtils.encodeMouseButton(event.button) == activateKey) {
                if (event.action == InputConstants.RELEASE) {
                    pressed = false
                } else if (mc.gui.screen() == null) {
                    pressed = true
                }
            }
        }

        safeEventHandler<PlayerTickEvent.Pre> {
            if (mc.gui.screen() != null) {
                pressed = false
                return@safeEventHandler
            }

            if (hasActivated) {
                if (switchBack) {
                    handleSwitchBack()
                } else {
                    resetState()
                }
            }

            if (pressed) {
                val pearl = findInHotbar(Items.ENDER_PEARL)
                if (!pearl.found()) {
                    resetState()
                    return@safeEventHandler
                }

                if (player.cooldowns.isOnCooldown(Items.ENDER_PEARL.defaultInstance)) {
                    return@safeEventHandler
                }

                if (pauseOnEat && (isEating() || NoSlowdown.isWorking())) {
                    return@safeEventHandler
                } else {
                    if (NoSlowdown.isWorking()) {
                        NotificationManager.warning(
                            NoSlowdown.translatedName,
                            EpsilonTranslations.Notifications.NO_SLOWDOWN_DISABLED_PEARL.getTranslatedName()
                        )
                        NoSlowdown.stop()
                    }
                }

                // 强制给你的转头归位
                RotationManager.setRotations(
                    Rotation(player.yRot, degree.toFloat()), 180.0, RotationPriority.Highest
                )

                swap(pearl.slot, switchBack)

                if (clock < delay) {
                    clock++
                    return@safeEventHandler
                }

                if (!hasActivated) {
                    val result: InteractionResult = gameMode.useItem(player, InteractionHand.MAIN_HAND)
                    if (result.consumesAction()) {
                        SwingMode.of(swingHand).interactSwing(InteractionHand.MAIN_HAND)
                    }
                    hasActivated = true
                }
            }
        }
    }

    private fun NonNullContext.handleSwitchBack() {
        if (switchClock < switchDelay) {
            switchClock++
            return
        }
        swapBack()
        resetState()
    }

    private fun resetState() {
        clock = 0
        switchClock = 0
        hasActivated = false
    }

}
