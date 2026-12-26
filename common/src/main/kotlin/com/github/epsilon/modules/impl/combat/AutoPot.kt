package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.events.impl.RespawnEvent
import com.github.epsilon.kernel.gameplay.inventory.ClickSlotUtils
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.group
import net.minecraft.core.component.DataComponents
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket
import net.minecraft.network.protocol.game.ServerboundUseItemPacket
import net.minecraft.world.InteractionHand
import net.minecraft.world.effect.MobEffect
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.SplashPotionItem
import net.minecraft.world.item.alchemy.PotionContents

object AutoPot : Module("Auto Pot", Category.COMBAT) {

    enum class SwitchMode {
        Normal,
        Silent,
        InvSwitch,
    }

    enum class RegenTrigger {
        LackOfRegen,
        Health,
    }

    enum class AbsorptionTrigger {
        LackOfAbsorption,
        Health,
    }

    private data class PreparedPotion(
        val mode: SwitchMode,
        val originalSlot: Int,
        val sourceSlot: Int,
    )

    private data class PendingRestore(
        val mode: SwitchMode,
        val originalSlot: Int,
        val sourceSlot: Int,
    )

    private val sgGeneral = settingGroup("General")
    private val sgHealing = settingGroup("Healing")

    private val effectsSetting = mobEffectListSetting(
        "Effects",
        listOf(
            MobEffects.STRENGTH.value(),
            MobEffects.SPEED.value(),
            MobEffects.FIRE_RESISTANCE.value(),
            MobEffects.INSTANT_HEALTH.value(),
            MobEffects.REGENERATION.value(),
            MobEffects.HEALTH_BOOST.value(),
            MobEffects.ABSORPTION.value(),
        ),
    ).group(sgGeneral)

    private val switchMode by enumSetting("Switch Mode", SwitchMode.Normal).group(sgGeneral)
    private val delay by intSetting("Delay", 50, 0..1000, 10).group(sgGeneral)
    private val effectRetryDelay by intSetting("Effect Retry Delay", 750, 100..2000, 50).group(sgGeneral)
    private val pauseAura by boolSetting("Pause Aura", true).group(sgGeneral)
    private val onlyOnGround by boolSetting("Only On Ground", true).group(sgGeneral)
    private val rotate by boolSetting("Rotate", true).group(sgGeneral)
    private val blatantRotation by boolSetting("Blatant Rotation", true).group(sgGeneral)
    private val stopMotion by boolSetting("Stop Motion", true).group(sgGeneral)

    private val healHealth by intSetting(
        "Heal Health",
        8,
        0..100,
        1,
        { effectsSetting.contains(MobEffects.INSTANT_HEALTH.value()) },
    ).group(sgHealing)

    private val regenTrigger by enumSetting(
        "Regen Trigger",
        RegenTrigger.LackOfRegen,
        { effectsSetting.contains(MobEffects.REGENERATION.value()) },
    ).group(sgHealing)

    private val regenHealth by intSetting(
        "Regen Health",
        8,
        0..100,
        1,
        { effectsSetting.contains(MobEffects.REGENERATION.value()) && regenTrigger == RegenTrigger.Health },
    ).group(sgHealing)

    private val absorptionTrigger by enumSetting(
        "Absorption Trigger",
        AbsorptionTrigger.Health,
        { effectsSetting.contains(MobEffects.ABSORPTION.value()) },
    ).group(sgHealing)

    private val absorptionHealth by intSetting(
        "Absorption Health",
        8,
        0..100,
        1,
        { effectsSetting.contains(MobEffects.ABSORPTION.value()) && absorptionTrigger == AbsorptionTrigger.Health },
    ).group(sgHealing)

    private var lastThrowTime = 0L
    private var rotationPrepared = false
    private var activePause = false
    private var pendingRestore: PendingRestore? = null
    private var restoreReady = false
    private val effectRetryUntil = HashMap<MobEffect, Long>()

    val isPausingAura: Boolean
        get() = isEnabled && pauseAura && (activePause || rotationPrepared || pendingRestore != null)

    override fun getInfo(): String? = runSafe { countAvailablePotions().toString() }

    init {
        onEnable {
            lastThrowTime = 0L
            effectRetryUntil.clear()
            resetThrowState()
        }

        onDisable {
            effectRetryUntil.clear()
            resetThrowState()
            if (mc.player == null || mc.connection == null) {
                pendingRestore = null
                restoreReady = false
            }
        }

        handler<GameLeftEvent>(alwaysListening = true) {
            clearAllState()
        }

        handler<RespawnEvent>(alwaysListening = true) {
            clearAllState()
        }

        // Wait for the protocol tick-end packet before restoring slot/inventory state so
        // anti-cheats observe USE_ITEM and the restore across a clean tick boundary.
        handler<PacketEvent.Send>(priority = EventPriority.LOWEST, alwaysListening = true) { event ->
            if (!event.isCancelled && pendingRestore != null && event.packet is ServerboundClientTickEndPacket) {
                restoreReady = true
            }
        }

        // Always-listening so an in-flight throw still restores cleanly even if the module is toggled off.
        safeEventHandler<ClientTickEvent.Pre>(priority = EventPriority.HIGHEST, alwaysListening = true) {
            if (pendingRestore != null && restoreReady) {
                restorePendingSlot()
            }
        }

        safeEventHandler<PlayerTickEvent.Pre>(priority = EventPriority.HIGHEST) {
            if (pendingRestore != null) return@safeEventHandler

            if (player.tickCount <= 80 || player.isDeadOrDying || player.isSpectator) {
                resetThrowState()
                return@safeEventHandler
            }

            if (onlyOnGround && !player.onGround()) {
                resetThrowState()
                return@safeEventHandler
            }

            if (mc.gui.screen() != null || player.containerMenu !== player.inventoryMenu) {
                resetThrowState()
                return@safeEventHandler
            }

            val now = System.currentTimeMillis()
            effectRetryUntil.entries.removeIf { now >= it.value }

            val nextEffect = findNextEffectToThrow(now)
            if (nextEffect == null) {
                resetThrowState()
                return@safeEventHandler
            }

            if (!rotationPrepared && now - lastThrowTime < delay) {
                return@safeEventHandler
            }

            val throwPitch = getThrowPitch()
            if (rotate) {
                RotationManager.setRotations(
                    Rotation(player.yRot, throwPitch),
                    180.0,
                    RotationPriority.Highest,
                )
                if (!rotationPrepared) {
                    rotationPrepared = true
                    return@safeEventHandler
                }
            }

            if (now - lastThrowTime < delay) {
                return@safeEventHandler
            }

            throwPotion(nextEffect, now)
            resetThrowState()
        }
    }

    private fun NonNullContext.findNextEffectToThrow(now: Long): MobEffect? {
        val instantHealth = MobEffects.INSTANT_HEALTH.value()
        if (shouldThrowEffect(instantHealth, now)) {
            return instantHealth
        }

        for (effect in effectsSetting.value) {
            if (effect == instantHealth) continue
            if (shouldThrowEffect(effect, now)) {
                return effect
            }
        }
        return null
    }

    private fun NonNullContext.shouldThrowEffect(effect: MobEffect, now: Long): Boolean {
        if (!effectsSetting.contains(effect)) return false
        if (!isPotionAvailable(effect)) return false
        if (now < (effectRetryUntil[effect] ?: 0L)) return false

        val totalHealth = player.health + player.absorptionAmount
        return when (effect) {
            MobEffects.INSTANT_HEALTH.value() -> totalHealth < healHealth
            MobEffects.REGENERATION.value() -> when (regenTrigger) {
                RegenTrigger.LackOfRegen -> !hasEffect(effect)
                RegenTrigger.Health -> totalHealth < regenHealth
            }

            MobEffects.ABSORPTION.value() -> when (absorptionTrigger) {
                AbsorptionTrigger.LackOfAbsorption -> !hasEffect(effect)
                AbsorptionTrigger.Health -> totalHealth < absorptionHealth
            }

            else -> !hasEffect(effect)
        }
    }

    private fun NonNullContext.hasEffect(effect: MobEffect): Boolean {
        for (instance in player.activeEffects) {
            if (instance.effect.value() == effect) return true
        }
        return false
    }

    private fun isStackPotion(stack: ItemStack, wantedEffect: MobEffect): Boolean {
        if (stack.isEmpty || stack.item !is SplashPotionItem) return false
        val contents = stack.getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY)
        for (instance in contents.allEffects) {
            if (instance.effect.value() == wantedEffect) return true
        }
        return false
    }

    private fun isEnabledPotionStack(stack: ItemStack): Boolean {
        if (stack.isEmpty || stack.item !is SplashPotionItem) return false
        val contents = stack.getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY)
        for (instance in contents.allEffects) {
            if (effectsSetting.contains(instance.effect.value())) return true
        }
        return false
    }

    private fun NonNullContext.findPotionInHotbar(effect: MobEffect): Int {
        for (slot in 0..8) {
            if (isStackPotion(player.inventory.getItem(slot), effect)) return slot
        }
        return -1
    }

    private fun NonNullContext.findPotionInInventory(effect: MobEffect): Int {
        for (slot in 0..35) {
            if (isStackPotion(player.inventory.getItem(slot), effect)) return slot
        }
        return -1
    }

    private fun NonNullContext.isPotionAvailable(effect: MobEffect): Boolean = when (switchMode) {
        SwitchMode.InvSwitch -> findPotionInInventory(effect) != -1
        SwitchMode.Normal, SwitchMode.Silent -> findPotionInHotbar(effect) != -1
    }

    private fun NonNullContext.countAvailablePotions(): Int {
        val lastSlot = if (switchMode == SwitchMode.InvSwitch) 35 else 8
        var count = 0
        for (slot in 0..lastSlot) {
            val stack = player.inventory.getItem(slot)
            if (isEnabledPotionStack(stack)) {
                count += stack.count
            }
        }
        return count
    }

    private fun NonNullContext.throwPotion(effect: MobEffect, now: Long) {
        val originalSlot = player.inventory.selectedSlot

        if (stopMotion) {
            player.setDeltaMovement(0.0, player.deltaMovement.y, 0.0)
        }

        activePause = true
        try {
            val prepared = preparePotionSlot(effect, originalSlot) ?: return
            usePotionNow()
            queueRestoreAfterTick(prepared)
            effectRetryUntil[effect] = now + effectRetryDelay
            lastThrowTime = now
        } finally {
            activePause = false
        }
    }

    private fun NonNullContext.preparePotionSlot(effect: MobEffect, originalSlot: Int): PreparedPotion? {
        return when (switchMode) {
            SwitchMode.Normal -> {
                val hotbar = findPotionInHotbar(effect)
                if (hotbar == -1) return null
                if (hotbar != originalSlot) {
                    InvUtils.swap(hotbar, false)
                }
                PreparedPotion(SwitchMode.Normal, originalSlot, hotbar)
            }

            SwitchMode.Silent -> {
                val hotbar = findPotionInHotbar(effect)
                if (hotbar == -1) return null
                if (hotbar != originalSlot) {
                    connection.send(ServerboundSetCarriedItemPacket(hotbar))
                }
                PreparedPotion(SwitchMode.Silent, originalSlot, hotbar)
            }

            SwitchMode.InvSwitch -> {
                val invSlot = findPotionInInventory(effect)
                if (invSlot == -1) return null
                if (invSlot != originalSlot) {
                    ClickSlotUtils.swap(toContainerSlot(invSlot), originalSlot)
                }
                PreparedPotion(SwitchMode.InvSwitch, originalSlot, invSlot)
            }
        }
    }

    private fun NonNullContext.usePotionNow() {
        val yaw = if (rotate) RotationManager.getYaw() else player.yRot
        val pitch = (if (rotate) RotationManager.getPitch() else getThrowPitch()).coerceIn(-90.0f, 90.0f)

        level.blockStatePredictionHandler.startPredicting().use { prediction ->
            connection.send(
                ServerboundUseItemPacket(
                    InteractionHand.MAIN_HAND,
                    prediction.currentSequence(),
                    yaw,
                    pitch,
                ),
            )
        }
    }

    private fun queueRestoreAfterTick(prepared: PreparedPotion) {
        restoreReady = false
        if (prepared.sourceSlot != prepared.originalSlot) {
            pendingRestore = PendingRestore(prepared.mode, prepared.originalSlot, prepared.sourceSlot)
        }
    }

    private fun NonNullContext.restorePendingSlot() {
        val restore = pendingRestore ?: return
        pendingRestore = null
        restoreReady = false

        when (restore.mode) {
            SwitchMode.Normal -> {
                if (restore.originalSlot in 0..8 && player.inventory.selectedSlot != restore.originalSlot) {
                    InvUtils.swap(restore.originalSlot, false)
                }
            }

            SwitchMode.Silent -> {
                val targetSlot = player.inventory.selectedSlot
                if (targetSlot in 0..8) {
                    connection.send(ServerboundSetCarriedItemPacket(targetSlot))
                }
            }

            SwitchMode.InvSwitch -> {
                if (restore.originalSlot in 0..8 && player.containerMenu === player.inventoryMenu) {
                    ClickSlotUtils.swap(toContainerSlot(restore.sourceSlot), restore.originalSlot)
                }
            }
        }
    }

    private fun NonNullContext.getThrowPitch(): Float {
        return if (blatantRotation) 90.0f else maxOf(80.0f, player.xRot).coerceIn(-90.0f, 90.0f)
    }

    private fun toContainerSlot(invSlot: Int): Int = if (invSlot < 9) invSlot + 36 else invSlot

    private fun resetThrowState() {
        rotationPrepared = false
        activePause = false
    }

    private fun clearAllState() {
        lastThrowTime = 0L
        effectRetryUntil.clear()
        pendingRestore = null
        restoreReady = false
        resetThrowState()
    }

}
