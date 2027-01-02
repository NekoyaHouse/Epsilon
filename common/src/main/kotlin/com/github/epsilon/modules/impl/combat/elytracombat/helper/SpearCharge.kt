package com.github.epsilon.modules.impl.combat.elytracombat.helper

import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.RotationManager
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.component.DataComponents
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.KineticWeapon

internal class SpearCharge(private val equipment: ElytraEquipment) {
    class Spear(
        val slot: Int,
        val stack: ItemStack,
        val weapon: KineticWeapon,
        val damage: KineticWeapon.Condition,
    ) {
        val hand = if (slot == Inventory.SLOT_OFFHAND) InteractionHand.OFF_HAND else InteractionHand.MAIN_HAND
    }

    private var active: Spear? = null

    fun clear() {
        active = null
    }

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

        val selected = equipment.originalHotbarSlot()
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
    fun start(spear: Spear, useViaPosRot: Boolean = false) {
        val player = nn.player
        if (active != null || ElytraEquipment.handActionThisTick || player.isUsingItem || player.cooldowns.isOnCooldown(
                spear.stack
            )
        ) return
        if (spear.hand == InteractionHand.OFF_HAND) {
            // useItem 会先同步主手，副手起蓄前就还掉烟花槽。
            equipment.restoreHotbarSlot()
        } else if (!equipment.selectHotbarSlot(spear.slot)) return
        if (useViaPosRot && RotationManager.isActive()) {
            withViaPosRot(RotationManager.getRotation(), RotationManager.getLastRotation()) {
                nn.gameMode.useItem(player, spear.hand)
            }
        } else {
            nn.gameMode.useItem(player, spear.hand)
        }
        active = spear
        if (!holding(player)) release()
    }

    context(nn: NonNullContext)
    fun release() {
        if (active == null) return
        val player = nn.player
        if (holding(player)) nn.gameMode.releaseUsingItem(player)
        active = null
    }
}
