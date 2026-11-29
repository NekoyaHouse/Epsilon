package com.github.epsilon.modules.impl.combat

import com.github.epsilon.managers.InteractionManager
import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.KeyPressEvent
import com.github.epsilon.events.impl.MousePressEvent
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.kernel.gameplay.inventory.InvUtils.findInHotbar
import com.github.epsilon.kernel.gameplay.player.PlayerState.isEating
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.managers.NotificationManager
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.movement.NoSlowdown
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.world.item.Items

object KeyPearl : Module("Key Pearl", Category.COMBAT, modulePriority = 300) {

    private val activateKey by keybindSetting("Activate Key", InputConstants.UNKNOWN.value)
    private val freeActivateKey by keybindSetting("Free Activate Key", KeybindUtils.NONE)
    private val pauseOnEat by boolSetting("Pause On Eat", true)
    private val degree by doubleSetting("Degree", 85.0, 0.0..90.0, 0.1)
    private val delay by intSetting("Delay", 0, 0..20, 1)
    private val switchBack by boolSetting("Switch Back", true)
    private val switchDelay by intSetting("Switch Delay", 0, 0..20, 1)
    private val swingHand by boolSetting("Swing Hand", true)

    private var activatePressed = false
    private var freeActivatePressed = false
    private var hasActivated = false
    private var clock = 0
    private var switchClock = 0
    private var restoreSlot: (() -> Unit)? = null

    init {
        onEnable {
            resetState()
            clearPressedKeys()
        }

        onDisable {
            restoreSlot?.invoke()
            resetState()
            clearPressedKeys()
        }

        handler<KeyPressEvent> { event ->
            updatePressedKeys(event.getKey(), event.action)
        }

        handler<MousePressEvent> { event ->
            updatePressedKeys(KeybindUtils.encodeMouseButton(event.button), event.action)
        }

        safeEventHandler<PlayerTickEvent.Pre> {
            if (mc.gui.screen() != null) {
                clearPressedKeys()
                return@safeEventHandler
            }

            if ((activatePressed || freeActivatePressed) &&
                findInHotbar(Items.ENDER_PEARL).found() &&
                !player.cooldowns.isOnCooldown(Items.ENDER_PEARL.defaultInstance) &&
                !(pauseOnEat && (isEating() || NoSlowdown.isWorking()))
            ) {
                val pitch = if (freeActivatePressed) player.xRot else degree.toFloat()
                RotationManager.setRotations(Rotation(player.yRot, pitch), 180.0, RotationPriority.Highest)
            }
            if (!hasActivated && !activatePressed && !freeActivatePressed) return@safeEventHandler

            InteractionManager.recordInteractions {
                if (hasActivated) {
                    if (switchBack) {
                        handleSwitchBack()
                    } else {
                        resetState()
                    }
                }

                if (activatePressed || freeActivatePressed) {
                    val pearl = findInHotbar(Items.ENDER_PEARL)
                    if (!pearl.found()) {
                        restoreSlot?.invoke()
                        resetState()
                        return@recordInteractions
                    }

                    if (player.cooldowns.isOnCooldown(Items.ENDER_PEARL.defaultInstance)) {
                        return@recordInteractions
                    }

                    if (pauseOnEat && (isEating() || NoSlowdown.isWorking())) {
                        return@recordInteractions
                    } else {
                        if (NoSlowdown.isWorking()) {
                            NotificationManager.warning(
                                NoSlowdown.translatedName,
                                EpsilonTranslations.Notifications.NO_SLOWDOWN_DISABLED_PEARL.getTranslatedName()
                            )
                            NoSlowdown.stop()
                        }
                    }
                    if (switchBack && pearl.isMainHand() && player.inventory.selectedSlot != pearl.slot && restoreSlot == null) {
                        restoreSlot = beginSwitch(pearl.slot, InteractionManager.SwitchMode.Restore)
                    } else {
                        select(pearl.slot, sync = false)
                    }

                    if (clock < delay) {
                        clock++
                        return@recordInteractions
                    }

                    if (!hasActivated) {
                        val hand = pearl.getHand()
                        val result = use(hand)
                        if (result.consumesAction()) {
                            SwingMode.of(swingHand).interactSwing(hand)
                        }
                        hasActivated = true
                    }
                }
            }
        }
    }

    private fun updatePressedKeys(key: Int, action: Int) {
        if (key == KeybindUtils.NONE || key == InputConstants.UNKNOWN.value) return
        val pressed = action != InputConstants.RELEASE && mc.gui.screen() == null
        if (key == activateKey) activatePressed = pressed
        if (key == freeActivateKey) freeActivatePressed = pressed
    }

    private fun clearPressedKeys() {
        activatePressed = false
        freeActivatePressed = false
    }

    private fun handleSwitchBack() {
        if (switchClock < switchDelay) {
            switchClock++
            return
        }
        restoreSlot?.invoke()
        resetState()
    }

    private fun resetState() {
        restoreSlot = null
        clock = 0
        switchClock = 0
        hasActivated = false
    }

}
