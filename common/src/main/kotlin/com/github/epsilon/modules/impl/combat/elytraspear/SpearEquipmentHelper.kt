package com.github.epsilon.modules.impl.combat.elytraspear

import com.github.epsilon.kernel.gameplay.inventory.ClickSlotUtils
import com.github.epsilon.kernel.gameplay.inventory.EnchantmentUtils
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import net.minecraft.core.component.DataComponents
import net.minecraft.tags.ItemTags
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.inventory.InventoryMenu
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.KineticWeapon
import net.minecraft.world.item.enchantment.Enchantments

internal class SpearEquipmentHelper(
    private val prepareClick: NonNullContext.() -> Boolean = { true },
) {
    data class SpearCandidate(
        val slot: Int,
        val stack: ItemStack,
        val kinetic: KineticWeapon,
        val score: Double,
    )

    private var savedChestSlot = -1
    private var savedChestItem: ItemStack = ItemStack.EMPTY
    private var equippedElytraItem: ItemStack = ItemStack.EMPTY

    fun clear() {
        savedChestSlot = -1
        savedChestItem = ItemStack.EMPTY
        equippedElytraItem = ItemStack.EMPTY
    }

    context(nn: NonNullContext)
    fun isWearingUsableElytra(): Boolean =
        isUsableElytra(nn.player.getItemBySlot(EquipmentSlot.CHEST))

    fun isUsableElytra(stack: ItemStack): Boolean {
        if (stack.isEmpty || !stack.has(DataComponents.GLIDER)) return false
        return LivingEntity.canGlideUsing(stack, EquipmentSlot.CHEST)
    }

    fun isKineticSpear(stack: ItemStack): Boolean =
        !stack.isEmpty && (stack.`is`(ItemTags.SPEARS) || stack.has(DataComponents.KINETIC_WEAPON)) &&
                stack.get(DataComponents.KINETIC_WEAPON) != null

    /**
     * 查找快捷栏中最优动能长矛（按伤害倍率 + 锋利附魔 + 耐久优先，避免最后一击损毁）。
     */
    context(nn: NonNullContext)
    fun findBestHotbarSpear(): SpearCandidate? {
        val inventory = nn.player.inventory
        var best: SpearCandidate? = null
        for (slot in 0 until Inventory.SELECTION_SIZE) {
            val stack = inventory.getItem(slot)
            if (!isKineticSpear(stack)) continue
            if (!stack.isItemEnabled(nn.level.enabledFeatures())) continue
            val kinetic = stack.get(DataComponents.KINETIC_WEAPON) ?: continue
            val score = scoreSpear(stack, kinetic, slot == inventory.selectedSlot)
            if (best == null || score > best.score) {
                best = SpearCandidate(slot, stack, kinetic, score)
            }
        }
        return best
    }

    private fun scoreSpear(stack: ItemStack, kinetic: KineticWeapon, inMainHand: Boolean): Double {
        var score = kinetic.damageMultiplier * 100.0
        score -= kinetic.delayTicks * 0.8
        score += EnchantmentUtils.getEnchantmentLevel(stack, Enchantments.SHARPNESS) * 4.5
        score += EnchantmentUtils.getEnchantmentLevel(stack, Enchantments.FIRE_ASPECT) * 1.5
        if (stack.isDamageableItem && stack.nextDamageWillBreak()) {
            score -= 500.0
        }
        if (inMainHand) score += 0.5
        return score
    }

    /**
     * 查找快捷栏中可用鞘翅槽位（不含副手）。
     */
    context(nn: NonNullContext)
    fun findHotbarElytraSlot(): Int {
        val inventory = nn.player.inventory
        for (slot in 0 until Inventory.SELECTION_SIZE) {
            if (isUsableElytra(inventory.getItem(slot))) return slot
        }
        return -1
    }

    context(nn: NonNullContext)
    fun hasBackpackElytra(): Boolean {
        val inventory = nn.player.inventory
        for (i in Inventory.INVENTORY_SIZE - 1 downTo Inventory.SELECTION_SIZE) {
            if (isUsableElytra(inventory.getItem(i))) return true
        }
        return false
    }

    /**
     * 若鞘翅在背包（9..35），通过容器交换直接穿到胸甲槽；快捷栏鞘翅交由模块按发包顺序右键穿戴。
     */
    context(nn: NonNullContext)
    fun equipBackpackElytra(): Boolean {
        if (isWearingUsableElytra()) return true
        if (!canClickInventory()) return false
        val inventory = nn.player.inventory
        var slot = -1
        for (i in Inventory.INVENTORY_SIZE - 1 downTo Inventory.SELECTION_SIZE) {
            if (isUsableElytra(inventory.getItem(i))) {
                slot = i
                break
            }
        }
        if (slot < 0) return false
        if (!nn.prepareClick()) return false

        val chestSlot = nn.player.inventoryMenu.getSlot(CHEST_MENU_SLOT)
        val source = inventory.getItem(slot)
        if (!chestSlot.mayPickup(nn.player) || !chestSlot.mayPlace(source)) return false

        val previousChest = chestSlot.item.copy()
        val bridge = (inventory.selectedSlot + 1) % Inventory.SELECTION_SIZE
        ClickSlotUtils.swap(slot, bridge)
        try {
            ClickSlotUtils.swap(CHEST_MENU_SLOT, bridge)
        } finally {
            ClickSlotUtils.swap(slot, bridge)
        }
        if (isWearingUsableElytra()) {
            savedChestSlot = slot
            savedChestItem = previousChest
            equippedElytraItem = nn.player.getItemBySlot(EquipmentSlot.CHEST).copy()
            return true
        }
        return false
    }

    context(nn: NonNullContext)
    fun restoreBackpackChestIfNeeded(): Boolean {
        if (savedChestSlot < Inventory.SELECTION_SIZE || !canClickInventory()) {
            clear()
            return true
        }
        val inventory = nn.player.inventory
        val currentInSlot = inventory.getItem(savedChestSlot)
        val currentChest = nn.player.getItemBySlot(EquipmentSlot.CHEST)
        val matches =
            ItemStack.matchesIgnoringComponents(savedChestItem, currentInSlot) { it == DataComponents.DAMAGE } &&
                    ItemStack.matchesIgnoringComponents(
                        equippedElytraItem,
                        currentChest
                    ) { it == DataComponents.DAMAGE }
        if (!matches) {
            clear()
            return true
        }
        if (!nn.prepareClick()) return false
        val bridge = (inventory.selectedSlot + 1) % Inventory.SELECTION_SIZE
        ClickSlotUtils.swap(savedChestSlot, bridge)
        try {
            ClickSlotUtils.swap(CHEST_MENU_SLOT, bridge)
        } finally {
            ClickSlotUtils.swap(savedChestSlot, bridge)
        }
        clear()
        return true
    }

    context(nn: NonNullContext)
    fun findFirework(): Pair<InteractionHand, Int>? {
        val result = InvUtils.findInHotbar(Items.FIREWORK_ROCKET)
        if (!result.found()) return null
        val hand = if (result.isOffhand()) InteractionHand.OFF_HAND else InteractionHand.MAIN_HAND
        return hand to result.slot
    }

    fun fireworkFlightDurationTicks(stack: ItemStack): Int {
        val fireworks = stack.get(DataComponents.FIREWORKS)
        val level = if (fireworks == null) 1 else 1 + fireworks.flightDuration()
        return 10 * level
    }

    fun fireworkDelayTicks(stack: ItemStack, baseDelay: Int, smartDelay: Boolean): Int {
        if (!smartDelay) return baseDelay
        val fireworks = stack.get(DataComponents.FIREWORKS)
        val level = fireworks?.flightDuration()?.coerceAtLeast(1) ?: 1
        return (baseDelay * level).coerceAtLeast(baseDelay)
    }

    context(nn: NonNullContext)
    private fun canClickInventory(): Boolean =
        nn.player.containerMenu === nn.player.inventoryMenu && nn.player.inventoryMenu.carried.isEmpty

    private companion object {
        const val CHEST_MENU_SLOT = InventoryMenu.ARMOR_SLOT_START + 1
    }
}
