package com.github.epsilon.modules.impl.combat.elytracombat.helper

import com.github.epsilon.events.api.AlwaysListening
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.kernel.gameplay.inventory.ClickSlotUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.jvm.NonNullContext
import net.minecraft.ChatFormatting
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import net.minecraft.network.protocol.game.*
import net.minecraft.tags.ItemTags
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.entity.projectile.FireworkRocketEntity
import net.minecraft.world.inventory.InventoryMenu
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents
import net.minecraft.world.item.enchantment.EnchantmentHelper

// 烟花随玩家移动，局部查询即可，避免扫描所有已加载实体。
internal fun NonNullContext.hasAttachedRocket() = level.getEntitiesOfClass(
    FireworkRocketEntity::class.java, player.boundingBox.inflate(6.0)
) { it.isAlive && it.attachedToEntity === player }.isNotEmpty()

/**
 * Via <= 1.20.6 允许同刻发送 PosRot -> interact -> PosRot 瞬时切视角并还原，
 * 无需通过 MovementFix 强行改变移动朝向即可完成精准交互/攻击/烟花发射。
 */
context(nn: NonNullContext)
internal inline fun <T> withViaPosRot(aim: Rotation, restore: Rotation, action: () -> T): T {
    val player = nn.player
    val yaw = aim.yaw
    val pitch = aim.pitch.coerceIn(-90f, 90f)
    val backYaw = restore.yaw
    val backPitch = restore.pitch.coerceIn(-90f, 90f)
    if (yaw == backYaw && pitch == backPitch) return action()
    nn.connection.send(
        ServerboundMovePlayerPacket.PosRot(
            player.x, player.y, player.z,
            yaw, pitch,
            player.onGround(), player.horizontalCollision
        )
    )
    return try {
        action()
    } finally {
        nn.connection.send(
            ServerboundMovePlayerPacket.PosRot(
                player.x, player.y, player.z,
                backYaw, backPitch,
                player.onGround(), player.horizontalCollision
            )
        )
    }
}

/** 每个模块独立持有换装记录。只在原槽位和身上装备仍匹配时执行还原。 */
internal class ElytraEquipment(
    private val prepareClick: NonNullContext.() -> Boolean = { true },
) {
    private class Exchange(val slot: Int, chest: ItemStack, source: ItemStack) {
        val stored = chest.copy()
        private val equipped = source.copy()

        // 胸甲和鞘翅都可能在一次俯冲中损耗，名称、附魔等其他组件仍须吻合。
        private fun matches(inSlot: ItemStack, onChest: ItemStack): Boolean =
            ItemStack.matchesIgnoringComponents(stored, inSlot) { it == DataComponents.DAMAGE } &&
                    ItemStack.matchesIgnoringComponents(equipped, onChest) { it == DataComponents.DAMAGE }

        context(nn: NonNullContext)
        fun intact() = matches(nn.player.inventory.getItem(slot), nn.player.getItemBySlot(EquipmentSlot.CHEST))
    }

    private class HotbarSwap(val original: Int, val selected: Int)

    private var original: Exchange? = null
    private var temporary: Exchange? = null
    private var swappedAt = 0
    private var hotbar: HotbarSwap? = null
    val hasSwap get() = original != null || temporary != null
    val chestSwapped get() = temporary != null

    fun clear() {
        original = null
        temporary = null
        hotbar = null
    }

    context(nn: NonNullContext)
    fun originalHotbarSlot(): Int {
        val selected = nn.player.inventory.selectedSlot
        return hotbar?.takeIf { it.selected == selected }?.original ?: selected
    }

    context(nn: NonNullContext)
    fun selectHotbarSlot(slot: Int): Boolean {
        if (!canSwap() || nn.player.isUsingItem || !Inventory.isHotbarSlot(slot)) return false
        if (slot != nn.player.inventory.selectedSlot) {
            switchHotbar(slot)
            nn.gameMode.ensureHasSentCarriedItem()
        }
        return true
    }

    context(nn: NonNullContext)
    private fun switchHotbar(slot: Int) {
        val original = originalHotbarSlot()
        hotbar = if (slot == original) null else HotbarSwap(original, slot)
        nn.player.inventory.selectedSlot = slot
    }

    context(nn: NonNullContext)
    fun restoreHotbarSlot(): Boolean {
        val swap = hotbar ?: return false
        hotbar = null
        val inventory = nn.player.inventory
        if (inventory.selectedSlot != swap.selected) return false
        inventory.selectedSlot = swap.original
        return true
    }

    context(nn: NonNullContext)
    fun canSwap() = nn.player.containerMenu === nn.player.inventoryMenu && nn.player.inventoryMenu.carried.isEmpty

    context(nn: NonNullContext)
    fun wearingElytra(): Boolean {
        val stack = nn.player.getItemBySlot(EquipmentSlot.CHEST)
        return stack.`is`(Items.ELYTRA) && LivingEntity.canGlideUsing(stack, EquipmentSlot.CHEST)
    }

    context(nn: NonNullContext)
    fun hasUsableElytra(temporaryWear: Boolean = false): Boolean {
        if (!temporaryWear && wearingElytra()) return true
        return findStorage(hotbarFirst = temporaryWear) { stack ->
            stack.`is`(Items.ELYTRA) && LivingEntity.canGlideUsing(stack, EquipmentSlot.CHEST) &&
                    (stack.maxDamage - stack.damageValue) * 100L >= 2L * stack.maxDamage &&
                    (!temporaryWear || nn.player.isCreative || !EnchantmentHelper.has(
                        stack,
                        EnchantmentEffectComponents.PREVENT_ARMOR_CHANGE
                    ))
        } != null
    }

    /** 临时换装时优先用快捷栏，且不能穿上无法脱下的鞘翅。战斗模块仍按原顺序查找。 */
    context(nn: NonNullContext)
    fun equipElytra(temporaryWear: Boolean = false): Boolean {
        if (wearingElytra()) return true
        if (hasSwap) return false
        val slot = findStorage(hotbarFirst = temporaryWear) { stack ->
            stack.`is`(Items.ELYTRA) && LivingEntity.canGlideUsing(stack, EquipmentSlot.CHEST) &&
                    (stack.maxDamage - stack.damageValue) * 100L >= 2L * stack.maxDamage &&
                    (!temporaryWear || nn.player.isCreative || !EnchantmentHelper.has(
                        stack,
                        EnchantmentEffectComponents.PREVENT_ARMOR_CHANGE
                    ))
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

    // 仅表示本地换装后经过的刻数，是否已经退出滑翔由攻击方单独检查。
    context(nn: NonNullContext)
    fun ticksSinceSwap() = if (temporary?.intact() == true) nn.player.tickCount - swappedAt else 0

    context(nn: NonNullContext)
    fun restoreElytra(): Boolean {
        val swap = temporary ?: return false
        if (!canSwap()) return false
        if (!swap.intact()) {
            temporary = null
            original = null
            return false
        }
        if (exchangeChest(swap.slot) == null) return false
        temporary = null
        return true
    }

    context(nn: NonNullContext)
    fun restoreOriginal() {
        if (!hasSwap || !canSwap()) return
        // 俯冲时可能已穿回最初的胸甲，不能再交换一次。
        if (temporary?.slot != original?.slot) {
            if (temporary != null && !restoreElytra()) return
            val orig = original
            if (orig != null && orig.intact() && exchangeChest(orig.slot) == null) return
        }
        original = null
        temporary = null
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
    private inline fun findStorage(hotbarFirst: Boolean = false, matches: (ItemStack) -> Boolean): Int? {
        val slots = 0 until Inventory.INVENTORY_SIZE
        for (slot in if (hotbarFirst) slots else slots.reversed()) {
            if (matches(nn.player.inventory.getItem(slot))) return slot
        }
        return null
    }

    context(nn: NonNullContext)
    fun maceSlot() = findItem(matches = ::isMace)

    context(nn: NonNullContext)
    fun rocketSlot() = findItem(matches = ::isRocket)

    context(nn: NonNullContext)
    fun useRocket(slot: Int, matches: (ItemStack) -> Boolean = ::isRocket) =
        withItem(slot, mainHandOnly = false) { hand ->
            val player = nn.player
            if (!matches(player.getItemInHand(hand))) return@withItem false
            val result = nn.gameMode.useItem(player, hand) as? InteractionResult.Success ?: return@withItem false
            if (result.swingSource() == InteractionResult.SwingSource.PREDICTED) SwingMode.Both.interactSwing(hand)
            player.itemUsed(hand)
            true
        }

    context(nn: NonNullContext)
    inline fun findItem(offhandFirst: Boolean = false, matches: (ItemStack) -> Boolean): Int? {
        val inventory = nn.player.inventory
        val first = if (offhandFirst) Inventory.SLOT_OFFHAND else inventory.selectedSlot
        val second = if (offhandFirst) inventory.selectedSlot else Inventory.SLOT_OFFHAND
        if (matches(inventory.getItem(first))) return first
        if (matches(inventory.getItem(second))) return second
        for (slot in 0 until Inventory.INVENTORY_SIZE) {
            if (slot != inventory.selectedSlot && matches(inventory.getItem(slot))) return slot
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
            switchHotbar(slot)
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

    companion object : AlwaysListening {
        var handActionThisTick = false
            private set

        init {
            handler<PacketEvent.Send>(Int.MIN_VALUE) { event ->
                when (val packet = event.packet) {
                    is ServerboundClientTickEndPacket -> handActionThisTick = false
                    is ServerboundAttackPacket, is ServerboundInteractPacket,
                    is ServerboundUseItemPacket, is ServerboundUseItemOnPacket -> handActionThisTick = true

                    is ServerboundPlayerActionPacket -> when (packet.action) {
                        ServerboundPlayerActionPacket.Action.STAB,
                        ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM -> handActionThisTick = true

                        else -> Unit
                    }
                }
            }
        }

        private const val CHEST_SLOT = InventoryMenu.ARMOR_SLOT_START + 1
        private val compatibilityName by lazy {
            Component.literal("1.21 Mace").setStyle(Style.EMPTY.withItalic(false).withColor(ChatFormatting.WHITE))
        }

        private fun isRocket(stack: ItemStack) = stack.`is`(Items.FIREWORK_ROCKET)

        fun isMace(stack: ItemStack) =
            stack.`is`(Items.MACE) || stack.get(DataComponents.CUSTOM_NAME) == compatibilityName
    }
}
