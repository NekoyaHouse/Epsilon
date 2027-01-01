package com.github.epsilon.modules.impl.combat.elytramace.helper

import com.github.epsilon.kernel.gameplay.inventory.ClickSlotUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import net.minecraft.ChatFormatting
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import net.minecraft.tags.ItemTags
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.inventory.InventoryMenu
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

internal class MaceInvController(
    private val prepareClick: NonNullContext.() -> Boolean = { true },
) {
    internal class Exchange(val slot: Int, chest: ItemStack, source: ItemStack) {
        val stored = chest.copy()
        private val equipped = source.copy()

        // 胸甲和鞘翅都可能在一次俯冲中损耗，名称、附魔等其他组件仍须吻合。
        fun matches(inSlot: ItemStack, onChest: ItemStack): Boolean =
            ItemStack.matchesIgnoringComponents(stored, inSlot) { it == DataComponents.DAMAGE } &&
                    ItemStack.matchesIgnoringComponents(equipped, onChest) { it == DataComponents.DAMAGE }

        context(nn: NonNullContext)
        fun intact() = matches(nn.player.inventory.getItem(slot), nn.player.getItemBySlot(EquipmentSlot.CHEST))
    }

    private var original: Exchange? = null
    private var temporary: Exchange? = null
    private var swappedAt = 0
    private var pendingHotbarSlot: Int? = null
    val hasSwap get() = original != null || temporary != null
    val chestSwapped get() = temporary != null

    fun clear() {
        original = null
        temporary = null
        pendingHotbarSlot = null
    }

    context(nn: NonNullContext)
    fun selectHotbarSlot(slot: Int): Boolean {
        if (!canSwap() || nn.player.isUsingItem || !Inventory.isHotbarSlot(slot)) return false
        val inventory = nn.player.inventory
        val selected = inventory.selectedSlot
        if (slot != selected) {
            if (pendingHotbarSlot == null) pendingHotbarSlot = selected
            inventory.selectedSlot = slot
            nn.gameMode.ensureHasSentCarriedItem()
        }
        return true
    }

    context(nn: NonNullContext)
    fun restoreHotbarSlot() {
        val slot = pendingHotbarSlot ?: return
        pendingHotbarSlot = null
        if (Inventory.isHotbarSlot(slot)) {
            nn.player.inventory.selectedSlot = slot
        }
    }

    context(nn: NonNullContext)
    fun canSwap() = nn.player.containerMenu === nn.player.inventoryMenu && nn.player.inventoryMenu.carried.isEmpty

    context(nn: NonNullContext)
    fun wearingElytra(): Boolean {
        val stack = nn.player.getItemBySlot(EquipmentSlot.CHEST)
        return stack.`is`(Items.ELYTRA) && LivingEntity.canGlideUsing(stack, EquipmentSlot.CHEST)
    }

    context(nn: NonNullContext)
    fun equipElytra(): Boolean {
        if (wearingElytra()) return true
        if (temporary != null || original != null) return false
        val slot = findStorage { stack ->
            stack.`is`(Items.ELYTRA) && LivingEntity.canGlideUsing(stack, EquipmentSlot.CHEST) &&
                    (stack.maxDamage - stack.damageValue) * 100L >= 2L * stack.maxDamage
        } ?: return false
        original = exchangeChest(slot)
        return original != null
    }

    context(nn: NonNullContext)
    fun prepareStrike(): Boolean {
        temporary?.let { return it.intact() }
        if (!wearingElytra()) return false
        val slot = original?.takeIf { it.intact() && it.stored.`is`(ItemTags.CHEST_ARMOR) }?.slot
            ?: findStorage { it.`is`(ItemTags.CHEST_ARMOR) }
            ?: findStorage { it.isEmpty }
            ?: return false
        temporary = exchangeChest(slot)
        if (temporary == null) return false
        swappedAt = nn.player.tickCount
        return true
    }

    // 服务端在 LivingEntity.updateFallFlying 中检查装备。换装当刻仍可能处于滑翔状态。
    context(nn: NonNullContext)
    fun canStrike() = nn.player.tickCount != swappedAt && temporary?.intact() == true

    context(nn: NonNullContext)
    fun restoreElytra(): Boolean {
        val swap = temporary ?: return false
        if (!canSwap()) return false
        if (!swap.intact()) {
            temporary = null
            original = null
            return false
        }
        val restored = exchangeChest(swap.slot) != null
        if (restored) {
            temporary = null
        }
        return restored
    }

    context(nn: NonNullContext)
    fun restoreOriginal() {
        if (!hasSwap || !canSwap()) return
        // 俯冲时可能已穿回最初的胸甲，不能再交换一次。
        if (temporary?.slot != original?.slot) {
            if (temporary != null && !restoreElytra()) {
                if (temporary != null) return
            }
            val orig = original
            if (orig != null && orig.intact()) {
                if (exchangeChest(orig.slot) == null) return
            }
        }
        clear()
    }

    context(nn: NonNullContext)
    private fun exchangeChest(slot: Int): Exchange? {
        if (!canSwap()) return null
        val inventory = nn.player.inventory
        val chest = nn.player.inventoryMenu.getSlot(CHEST_SLOT)
        val source = inventory.getItem(slot)
        if (!chest.mayPickup(nn.player) || !source.isEmpty && (!chest.mayPlace(source) || source.count != 1)) return null
        if (!nn.prepareClick()) return null
        val swap = Exchange(slot, chest.item, source)
        if (Inventory.isHotbarSlot(slot)) {
            ClickSlotUtils.swap(CHEST_SLOT, slot)
        } else {
            // 背包 9..35 与菜单索引相同，借一个未选中的快捷栏槽中转，不移动鼠标上的物品。
            val bridge = (inventory.selectedSlot + 1) % Inventory.SELECTION_SIZE
            ClickSlotUtils.swap(slot, bridge)
            try {
                ClickSlotUtils.swap(CHEST_SLOT, bridge)
            } finally {
                ClickSlotUtils.swap(slot, bridge)
            }
        }
        return swap.takeIf { it.intact() }
    }

    context(nn: NonNullContext)
    private inline fun findStorage(matches: (ItemStack) -> Boolean): Int? {
        for (slot in Inventory.INVENTORY_SIZE - 1 downTo 0) {
            if (matches(nn.player.inventory.getItem(slot))) return slot
        }
        return null
    }

    context(nn: NonNullContext)
    fun maceSlot() = findItem(::isMace)

    context(nn: NonNullContext)
    fun rocketSlot() = findItem { it.`is`(Items.FIREWORK_ROCKET) }

    context(nn: NonNullContext)
    private inline fun findItem(matches: (ItemStack) -> Boolean): Int? {
        val inventory = nn.player.inventory
        if (matches(nn.player.mainHandItem)) return inventory.selectedSlot
        if (matches(nn.player.offhandItem)) return Inventory.SLOT_OFFHAND
        for (slot in 0 until Inventory.INVENTORY_SIZE) {
            if (matches(inventory.getItem(slot))) return slot
        }
        return null
    }

    context(nn: NonNullContext)
    fun withItem(slot: Int, mainHandOnly: Boolean, action: (InteractionHand) -> Boolean): Boolean {
        if (!canSwap() || nn.player.isUsingItem) return false
        val inventory = nn.player.inventory
        val selected = inventory.selectedSlot
        if (slot == selected) return action(InteractionHand.MAIN_HAND)
        if (slot == Inventory.SLOT_OFFHAND && !mainHandOnly) return action(InteractionHand.OFF_HAND)
        if (Inventory.isHotbarSlot(slot)) {
            if (pendingHotbarSlot == null) pendingHotbarSlot = selected
            inventory.selectedSlot = slot
            return action(InteractionHand.MAIN_HAND)
        }
        if (!nn.prepareClick()) return false
        val menuSlot = if (slot == Inventory.SLOT_OFFHAND) InventoryMenu.SHIELD_SLOT else slot
        ClickSlotUtils.swap(menuSlot, selected)
        try {
            return action(InteractionHand.MAIN_HAND)
        } finally {
            ClickSlotUtils.swap(menuSlot, selected)
        }
    }

    companion object {
        private const val CHEST_SLOT = InventoryMenu.ARMOR_SLOT_START + 1
        private val compatibilityName by lazy {
            Component.literal("1.21 Mace").setStyle(Style.EMPTY.withItalic(false).withColor(ChatFormatting.WHITE))
        }

        fun isMace(stack: ItemStack) =
            stack.`is`(Items.MACE) || stack.get(DataComponents.CUSTOM_NAME) == compatibilityName
    }
}
