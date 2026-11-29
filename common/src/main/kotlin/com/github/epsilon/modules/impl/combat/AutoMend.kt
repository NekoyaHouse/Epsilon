package com.github.epsilon.modules.impl.combat

import com.github.epsilon.managers.CombatManager
import com.github.epsilon.managers.InteractionManager
import com.github.epsilon.managers.InteractionManager.Interactions
import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.assets.i18n.TranslateComponent
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
import com.github.epsilon.kernel.client.ChatUtils
import com.github.epsilon.kernel.gameplay.inventory.ContainerClicks.click
import com.github.epsilon.kernel.gameplay.inventory.ContainerClicks.shiftClick
import com.github.epsilon.kernel.gameplay.inventory.EnchantmentLookup
import com.github.epsilon.kernel.gameplay.inventory.FindItemResult
import com.github.epsilon.kernel.gameplay.inventory.InvUtils.findInHotbar
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.gameplay.world.hole.Holes.inHole
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.runSafeOrFalse
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.player.FakePlayer
import net.minecraft.util.Util
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.inventory.InventoryMenu
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.phys.AABB
import kotlin.math.ceil
import kotlin.math.roundToInt
import com.github.epsilon.assets.i18n.EpsilonTranslations.AutoMend as Text

@CombatManager.CombatModule
object AutoMend : Module("Auto Mend", Category.COMBAT, modulePriority = 100) {

    private enum class SwitchMode {
        Normal,
        Silent,
    }

    private val switchMode by enumSetting("Switch Mode", SwitchMode.Normal)
    private val swingHand by boolSetting("Swing Hand", false)
    private val takeOffArmor by boolSetting("Take Off Armor", true, onChanged = { resetRepair() })
    private val minHealth by doubleSetting("Min Health", 8.0, 0.0..20.0, 0.5, { takeOffArmor })
    private val targetDurability by intSetting("Target Durability", 85, 50..100, 1, { takeOffArmor })
    private val takeOffInHole by boolSetting("Take Off In Hole", true, { takeOffArmor })
    private val useCraftingSlot by boolSetting("Use Crafting Slot", true, { takeOffArmor })
    private val slowThreshold by doubleSetting("Slow Threshold", 0.7, 0.0..1.0, 0.01, { takeOffArmor })
    private val fastThrow by intSetting("Fast Throw", 1, 1..10, 1, { takeOffArmor })
    private val minDelay by intSetting("Min Delay", 10, 0..250, 5, { takeOffArmor })
    private val maxDelay by intSetting("Max Delay", 50, 0..250, 5, { takeOffArmor })

    internal val isManagingArmor: Boolean get() = isEnabled && takeOffArmor

    private var originalHotbarSlot: Int? = null
    private var bottleHotbarSlot: Int? = null
    private var nextActionAt = Long.MIN_VALUE
    private var bottlesRemaining = 0
    private var bottlesThrown = 0

    init {
        onDisable {
            runSafe { restoreHotbar() }
            resetSession()
        }

        handler<GameLeftEvent> {
            resetSession()
            if (takeOffArmor) isEnabled = false
        }

        handler<RespawnEvent> {
            resetSession()
            if (takeOffArmor) isEnabled = false
        }

        safeEventHandler<PlayerTickEvent.Pre> {
            if (takeOffArmor || it.isCancelled) return@safeEventHandler
            val bottles = findInHotbar(Items.EXPERIENCE_BOTTLE)
            if (bottles.found()) {
                InteractionManager.recordInteractions { throwBottles(bottles, 1) }
            }
        }

        safeEventHandler<ClientLoopEvent> {
            if (takeOffArmor && !mc.isPaused && !player.isSpectator) {
                InteractionManager.executeInteractions { repairArmor() }
            }
        }

        safeEventHandler<ClientEntityEvent.Added> { event ->
            val crystal = event.entity as? EndCrystal ?: return@safeEventHandler
            if (!takeOffArmor || event.level !== level || crystal.distanceToSqr(player) > 144.0) {
                return@safeEventHandler
            }
            val damage = CombatManager.getCrystalDamage(crystal)?.selfDamage ?: return@safeEventHandler
            if (player.health + player.absorptionAmount - damage <= minHealth) {
                stop(Text.LETHAL_CRYSTAL)
            }
        }
    }

    override fun isActive(): Boolean = isEnabled && runSafeOrFalse {
        player.isAlive && !player.isSpectator && findInHotbar(Items.EXPERIENCE_BOTTLE).found()
    }

    private fun Interactions.repairArmor() {
        if (player.health + player.absorptionAmount <= minHealth) {
            stop(Text.LOW_HEALTH)
            return
        }
        val now = Util.getMillis()
        if (now < nextActionAt) return
        val menu = player.inventoryMenu
        if (player.containerMenu !== menu || !menu.carried.isEmpty) return

        val nearby = AABB(
            player.x - 0.5, player.y - 0.5, player.z - 0.5,
            player.x + 0.5, player.y + 2.5, player.z + 0.5,
        )
        val hasNearbyPlayer = level.players().any {
            it !== player && it !== FakePlayer.fakePlayer && !it.isSpectator && it.boundingBox.intersects(nearby)
        }
        if (hasNearbyPlayer) {
            stop(Text.PLAYERS_NEARBY)
            return
        }

        val armor = (InventoryMenu.ARMOR_SLOT_START until InventoryMenu.ARMOR_SLOT_END)
            .map(menu::getSlot)
            .filter { slot ->
                val stack = slot.item
                slot.isActive && stack.isDamageableItem && EnchantmentLookup.hasEnchantment(stack, Enchantments.MENDING)
            }
        if (armor.isEmpty()) {
            stop(Text.NO_ARMOR)
            return
        }
        val unfinished = armor.filter { excessDamage(it.item) > 0 }
        if (unfinished.isEmpty()) {
            stop(Text.FINISHED)
            return
        }

        val bottles = findInHotbar(Items.EXPERIENCE_BOTTLE)
        if (!bottles.found()) {
            stop(Text.NO_BOTTLES)
            return
        }

        val finished = armor.firstOrNull { excessDamage(it.item) <= 0 && it.mayPickup(player) }
        if (finished != null) {
            if (takeOffInHole && !inHole(player)) {
                stop(Text.NOT_IN_HOLE)
            } else if (moveArmor(menu, finished)) {
                bottlesRemaining = 0
                bottlesThrown = 0
                nextActionAt = now + 50
            } else {
                stop(Text.NO_SPACE)
            }
            return
        }

        val closest = unfinished.maxOf { 100.0 * (it.item.maxDamage - it.item.damageValue) / it.item.maxDamage }
        val threshold = targetDurability * slowThreshold
        val slowing = closest >= threshold
        val delay = if (slowing && threshold < targetDurability) {
            val progress = (closest - threshold) / (targetDurability - threshold)
            (minDelay + (maxDelay.coerceAtLeast(minDelay) - minDelay) * progress).roundToInt()
        } else {
            minDelay
        }
        // A bottle can repair up to 22 durability. Near the target, wait for server-side Mending after each bottle.
        val batchLimit = if (slowing) 1 else {
            ceil(unfinished.minOf { excessDamage(it.item) } / 22.0).toInt().coerceAtMost(10)
        }
        if (bottlesRemaining == 0) bottlesRemaining = batchLimit
        val thrown = throwBottles(bottles, minOf(bottlesRemaining, batchLimit, fastThrow))
        if (thrown == 0) return

        bottlesRemaining = minOf(bottlesRemaining, batchLimit) - thrown
        bottlesThrown += thrown
        if (bottlesRemaining == 0 || thrown == bottles.count) {
            // Give released orbs time to reach the player and update the equipped stacks.
            nextActionAt = now + delay + 200 + 100 * bottlesThrown
            bottlesRemaining = 0
            bottlesThrown = 0
        } else {
            nextActionAt = now + delay
        }
    }

    private fun excessDamage(stack: ItemStack): Int {
        val allowedDamage = stack.maxDamage.toLong() * (100 - targetDurability) / 100
        return stack.damageValue - allowedDamage.toInt()
    }

    private fun NonNullContext.moveArmor(menu: InventoryMenu, slot: Slot): Boolean {
        val stack = slot.item
        val emptyInventorySlot = (InventoryMenu.INV_SLOT_START until InventoryMenu.USE_ROW_SLOT_END)
            .any { !menu.getSlot(it).hasItem() && menu.getSlot(it).mayPlace(stack) }
        if (emptyInventorySlot) {
            shiftClick(slot.index)
        } else if (useCraftingSlot) {
            val craftingSlot = menu.inputGridSlots.firstOrNull { !it.hasItem() && it.mayPlace(stack) } ?: return false
            click(slot.index)
            if (!menu.carried.isEmpty) click(craftingSlot.index)
        }
        return !slot.hasItem() && menu.carried.isEmpty
    }

    private fun Interactions.throwBottles(bottles: FindItemResult, limit: Int): Int {
        if (player.isSpectator || player.isDeadOrDying) return 0
        silentRotate(Rotation(player.yRot, 90f), 180.0, RotationPriority.High)
        if (RotationManager.getPitch() < 85f) return 0
        val silent = switchMode == SwitchMode.Silent
        if (silent) restoreHotbar()
        val hand = bottles.getHand()
        val selected = player.inventory.selectedSlot
        if (!silent && bottles.isMainHand() && selected != bottles.slot) {
            if (selected != bottleHotbarSlot) originalHotbarSlot = selected
            bottleHotbarSlot = bottles.slot
        }
        val mode = if (silent) InteractionManager.SwitchMode.Restore else InteractionManager.SwitchMode.Keep
        return switch(bottles.slot, mode) {
            var thrown = 0
            while (thrown < limit && player.getItemInHand(hand).`is`(Items.EXPERIENCE_BOTTLE)) {
                if (!use(hand).consumesAction()) break
                SwingMode.of(swingHand).interactSwing(hand)
                thrown++
            }
            thrown
        } ?: 0
    }

    private fun NonNullContext.restoreHotbar() {
        val original = originalHotbarSlot
        if (original != null && player.inventory.selectedSlot == bottleHotbarSlot) {
            InteractionManager.executeInteractions { select(original, sync = false) }
        }
        originalHotbarSlot = null
        bottleHotbarSlot = null
    }

    private fun resetRepair() {
        nextActionAt = Long.MIN_VALUE
        bottlesRemaining = 0
        bottlesThrown = 0
    }

    private fun resetSession() {
        originalHotbarSlot = null
        bottleHotbarSlot = null
        resetRepair()
    }

    private fun stop(reason: TranslateComponent) {
        ChatUtils.sendMessage(EpsilonTranslations.component(reason, translatedName))
        isEnabled = false
    }
}
