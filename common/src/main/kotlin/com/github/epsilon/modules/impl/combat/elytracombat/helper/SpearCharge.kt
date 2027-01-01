package com.github.epsilon.modules.impl.combat.elytracombat.helper

import com.github.epsilon.kernel.jvm.NonNullContext
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.component.DataComponents
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.KineticWeapon

internal class SpearCharge {
    class Spear(
        val slot: Int,
        val stack: ItemStack,
        val weapon: KineticWeapon,
        val damage: KineticWeapon.Condition,
    ) {
        val hand = if (slot == Inventory.SLOT_OFFHAND) InteractionHand.OFF_HAND else InteractionHand.MAIN_HAND
    }

    private var active: Spear? = null
    private var previous = -1
    private var pendingRestore = -1
    private var releasedAt = Int.MIN_VALUE

    fun clear() {
        active = null
        previous = -1
        pendingRestore = -1
        releasedAt = Int.MIN_VALUE
    }

    fun releasedThisTick(player: LocalPlayer) = releasedAt == player.tickCount

    fun holding(player: LocalPlayer): Boolean {
        val spear = active ?: return false
        return player.isUsingItem && player.usedItemHand == spear.hand &&
                ItemStack.isSameItem(player.useItem, spear.stack) &&
                ItemStack.isSameItem(player.getItemInHand(spear.hand), spear.stack)
    }

    context(nn: NonNullContext)
    fun find(): Spear? {
        val player = nn.player
        active?.let {
            if (holding(player) && player.ticksUsingItem < it.weapon.computeDamageUseDuration()) return it
            release()
        }
        if (player.isUsingItem || player.isHandsBusy) return null
        val inventory = player.inventory
        fun candidate(slot: Int): Spear? {
            val stack = inventory.getItem(slot)
            val weapon = stack.get(DataComponents.KINETIC_WEAPON) ?: return null
            val damage = weapon.damageConditions().orElse(null) ?: return null
            if (!stack.isItemEnabled(nn.level.enabledFeatures()) || player.cooldowns.isOnCooldown(stack)) return null
            return Spear(slot, stack, weapon, damage)
        }

        val selected = inventory.selectedSlot
        candidate(selected)?.let { return it }
        candidate(Inventory.SLOT_OFFHAND)?.let { return it }
        var best: Spear? = null
        for (slot in 0 until Inventory.SELECTION_SIZE) {
            if (slot == selected) continue
            val spear = candidate(slot) ?: continue
            if (best == null || spear.weapon.damageMultiplier() > best.weapon.damageMultiplier()) best = spear
        }
        return best
    }

    context(nn: NonNullContext)
    fun start(spear: Spear) {
        val player = nn.player
        if (active != null || releasedThisTick(player) || player.isUsingItem || player.cooldowns.isOnCooldown(spear.stack)) return
        val inventory = player.inventory
        if (spear.hand == InteractionHand.MAIN_HAND && spear.slot != inventory.selectedSlot) {
            previous = inventory.selectedSlot
            inventory.selectedSlot = spear.slot
        }
        nn.gameMode.useItem(player, spear.hand)
        active = spear
        if (!holding(player)) release()
    }

    context(nn: NonNullContext)
    fun release() {
        val spear = active ?: return
        val player = nn.player
        if (holding(player)) {
            nn.gameMode.releaseUsingItem(player)
            releasedAt = player.tickCount
        }
        if (previous >= 0 && player.inventory.selectedSlot == spear.slot) {
            pendingRestore = previous
        }
        active = null
        previous = -1
    }

    context(nn: NonNullContext)
    fun restoreHotbarSlot() {
        val slot = pendingRestore
        if (slot < 0) return
        pendingRestore = -1
        if (active == null && !nn.player.isUsingItem && Inventory.isHotbarSlot(slot)) {
            nn.player.inventory.selectedSlot = slot
        }
    }
}
