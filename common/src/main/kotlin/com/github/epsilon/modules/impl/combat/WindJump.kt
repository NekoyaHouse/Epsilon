package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.kernel.math.MathUtils
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.core.BlockPos
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.SwingAnimation
import net.minecraft.util.Mth
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.abs

object WindJump : Module("WindJump", Category.COMBAT) {
    private val triggerKey by keybindSetting("Trigger Key", KeybindUtils.NONE)
    private val rotate by boolSetting("Rotate", true)
    private val rotationSpeedMin by intSetting("Rotation Speed Min", 150, 1..180, 1, { rotate })
    private val rotationSpeedMax by intSetting("Rotation Speed Max", 180, 1..180, 1, { rotate })
    private val rotationBackSpeedMin by intSetting("Rotation Back Speed Min", 60, 1..100, 1, { rotate })
    private val rotationBackSpeedMax by intSetting("Rotation Back Speed Max", 80, 1..100, 1, { rotate })
    private val lookDownAngle by doubleSetting("Look Down Angle", 80.0, 0.0..90.0, 1.0)
    private val delay by intSetting("Delay", 0, 0..20, 1)
    private val autoJump by boolSetting("Auto Jump", true)
    private val switchBack by boolSetting("Switch Back", true)
    private val switchDelay by intSetting("Switch Delay", 0, 0..20, 1)

    private var active = false
    private var hasThrown = false
    private var returningRotation = false
    private var clock = 0
    private var switchClock = 0
    private var jumpHoldTicks = 0
    private var windChargeSlot = -1
    private var previousSlot = -1
    private var targetRotation: Rotation? = null

    init {
        onEnable {
            resetState()
        }

        onDisable {
            resetState()
        }

        safeEventHandler<PlayerTickEvent.Pre>(EventPriority.HIGHEST) {
            if (mc.gui.screen() != null) return@safeEventHandler

            if (jumpHoldTicks > 0 && --jumpHoldTicks == 0) {
                mc.options.keyJump.isDown = false
            }

            if (!active) {
                if (KeybindUtils.isPressed(triggerKey) && !isWindChargeOnCooldown()) {
                    active = true
                } else {
                    return@safeEventHandler
                }
            }

            if (previousSlot == -1) previousSlot = player.inventory.selectedSlot

            if (windChargeSlot == -1) {
                windChargeSlot = findWindChargeSlot()
                if (windChargeSlot == -1) {
                    resetState()
                    return@safeEventHandler
                }
            }

            if (clock < delay) {
                clock++
                return@safeEventHandler
            }

            if (!hasThrown) {
                if (rotate) {
                    handleRotateAndThrow()
                } else {
                    if (hasGroundBelow() && !isWindChargeOnCooldown()) {
                        InvUtils.swap(windChargeSlot, false)
                        throwWindChargeAtAngle()
                    }
                    hasThrown = true
                }
            }

            if (hasThrown) {
                if (rotate && returningRotation) handleReturnRotation()
                if (!switchBack || handleSwitchBack()) {
                    if (!rotate || !returningRotation) resetState()
                }
            }
        }
    }

    private fun NonNullContext.handleRotateAndThrow() {
        if (isWindChargeOnCooldown() || !hasGroundBelow()) {
            resetState()
            return
        }
        if (targetRotation == null) {
            targetRotation = Rotation(player.yRot, lookDownAngle.toFloat())
        }
        RotationManager.setRotations(targetRotation!!, MathUtils.getRandom(rotationSpeedMin, rotationSpeedMax).toDouble(), RotationPriority.High,)
        if (rotationAimed()) {
            InvUtils.swap(windChargeSlot, false)
            throwWindCharge()
            hasThrown = true
            returningRotation = true
        }
    }

    private fun NonNullContext.handleReturnRotation() {
        targetRotation = Rotation(player.yRot, player.xRot)
        RotationManager.setRotations(targetRotation!!, MathUtils.getRandom(rotationBackSpeedMin, rotationBackSpeedMax).toDouble(), RotationPriority.High,)
        if (rotationAimed()) returningRotation = false
    }

    private fun NonNullContext.handleSwitchBack(): Boolean {
        if (switchClock < switchDelay) {
            switchClock++
            return false
        }
        if (previousSlot != -1) InvUtils.swap(previousSlot, false)
        return true
    }

    private fun NonNullContext.rotationAimed(): Boolean {
        val target = targetRotation ?: return true
        val current = if (RotationManager.isActive()) {
            RotationManager.getRotation()
        } else {
            Rotation(player.yRot, player.xRot)
        }
        val yawDiff = abs(Mth.wrapDegrees(target.yaw - current.yaw))
        val pitchDiff = abs(target.pitch - current.pitch)
        return yawDiff < 0.5f && pitchDiff < 0.5f
    }

    private fun NonNullContext.maybeAutoJump() {
        if (!autoJump) return
        mc.options.keyJump.isDown = true
        jumpHoldTicks = 1
    }

    private fun NonNullContext.throwWindCharge() {
        maybeAutoJump()
        gameMode.useItem(player, InteractionHand.MAIN_HAND)
        player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false)
    }

    private fun NonNullContext.throwWindChargeAtAngle() {
        maybeAutoJump()
        val originalPitch = player.xRot
        player.xRot = lookDownAngle.toFloat()
        try {
            gameMode.useItem(player, InteractionHand.MAIN_HAND)
        } finally {
            player.xRot = originalPitch
        }
        player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false)
    }

    private fun resetState() {
        if (jumpHoldTicks > 0) {
            runSafe { mc.options.keyJump.isDown = false }
        }
        active = false
        hasThrown = false
        returningRotation = false
        clock = 0
        switchClock = 0
        jumpHoldTicks = 0
        windChargeSlot = -1
        previousSlot = -1
        targetRotation = null
    }

    private fun NonNullContext.isWindChargeOnCooldown(): Boolean = player.cooldowns.isOnCooldown(Items.WIND_CHARGE.defaultInstance)

    private fun NonNullContext.hasGroundBelow(): Boolean {
        val pos = player.blockPosition()
        for (y in pos.y - 1 downTo pos.y - 10) {
            if (!level.getBlockState(BlockPos(pos.x, y, pos.z)).isAir) return true
        }
        return false
    }

    private fun NonNullContext.findWindChargeSlot(): Int {
        for (slot in 0..8) {
            val stack = player.inventory.getItem(slot)
            if (!stack.isEmpty && stack.item == Items.WIND_CHARGE) return slot
        }
        return -1
    }
}
