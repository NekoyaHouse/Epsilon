package com.github.epsilon.modules.impl.combat.elytra_combat.combat

import com.github.epsilon.managers.InteractionManager
import com.github.epsilon.managers.InteractionManager.Interactions
import com.github.epsilon.managers.InteractionManager.SwitchMode
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.kernel.gameplay.inventory.InvUtils.find
import com.github.epsilon.kernel.gameplay.inventory.InvUtils.findInHotbar
import com.github.epsilon.kernel.gameplay.inventory.NavenInvUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.jvm.runSafeOrElse
import com.github.epsilon.kernel.jvm.runSafeOrFalse
import com.github.epsilon.modules.impl.combat.elytra_combat.flight.ElytraDebug
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.component.DataComponents
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.util.function.Predicate

/**
 * ElytraCombat 独立武器控制器，不依赖 AutoWeapon、MaceAura 或 SpearKill。
 */
object CombatWeaponController {

    /**
     * 26.3 全部长矛材质；识别 kinetic 组件时不依赖具体物品名硬编码延迟。
     */
    private val SPEARS: Set<Item> = setOf(
        Items.WOODEN_SPEAR,
        Items.STONE_SPEAR,
        Items.COPPER_SPEAR,
        Items.IRON_SPEAR,
        Items.GOLDEN_SPEAR,
        Items.DIAMOND_SPEAR,
        Items.NETHERITE_SPEAR,
    )

    /**
     * 长矛蓄力期间的临时槽位状态，stopSpearUse 必须按相反顺序恢复。
     */
    private var restoreSpearSlot: (() -> Unit)? = null

    /**
     * 上次伤害窗口过期后的重新起手 tick，用于保证最短蓄力时间。
     */
    private var lastSpearRestartTick: Int = Int.MIN_VALUE
    private var spearRestartCount: Int = 0

    /**
     * 本模块是否按住右键；原版会在右键释放时中断物品使用。
     */
    private var spearKeyHeld: Boolean = false

    fun isSpearItem(stack: ItemStack): Boolean {
        return !stack.isEmpty && (stack.has(DataComponents.KINETIC_WEAPON) || SPEARS.contains(stack.item))
    }

    fun isHoldingSpear(entity: LivingEntity): Boolean = isSpearItem(entity.mainHandItem) || isSpearItem(entity.offhandItem)

    fun isUsingSpear(entity: LivingEntity?): Boolean {
        return entity != null && entity.isUsingItem && isSpearItem(entity.useItem)
    }

    fun attackMace(
        target: LivingEntity?,
        antiShield: Boolean,
        swingHand: Boolean,
        reachBuffer: Double,
        minFallDistance: Double = 1.5,
        extraAttack: Boolean = true,
        attackThreshold: Float = 0.95f,
        glideFix: Boolean = true,
    ): Boolean {
        return InteractionManager.executeInteractions {
            attackMaceImpl(target, antiShield, swingHand, reachBuffer, minFallDistance, extraAttack, attackThreshold, glideFix)
        } ?: false
    }

    private fun Interactions.attackMaceImpl(
        target: LivingEntity?,
        antiShield: Boolean,
        swingHand: Boolean,
        reachBuffer: Double,
        minFallDistance: Double,
        extraAttack: Boolean,
        attackThreshold: Float,
        glideFix: Boolean,
    ): Boolean {
        if (target == null || !target.isAlive) {
            return false
        }
        if (!player.isWithinEntityInteractionRange(target, reachBuffer)) {
            return false
        }

        val shieldSwap = antiShield &&
                target is Player &&
                target.isBlocking &&
                target.isUsingItem
        val smashing = player.fallDistance > 1.5 && player.fallDistance >= minFallDistance && (!player.isFallFlying || glideFix)
        fun hit(slot: Int, resetGlide: Boolean): Boolean {
            if (slot == -1) return false
            return switch(slot, if (slot < 9) SwitchMode.Restore else SwitchMode.Swap) {
                // 26.3: START_FALL_FLYING 在已滑翔时走 stopFallFlying 分支。
                // 与上游 PACKET 修正一致，在攻击前结束服务器滑翔、攻击后恢复；本地飞控保持连续。
                if (resetGlide) sendPacket(ServerboundPlayerCommandPacket(player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING))
                try {
                    attack(target)
                    SwingMode.of(swingHand).attackSwing(InteractionHand.MAIN_HAND)
                    true
                } finally {
                    if (resetGlide) sendPacket(ServerboundPlayerCommandPacket(player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING))
                }
            } ?: false
        }
        var attacked = false
        if (shieldSwap) {
            val axe = if (NavenInvUtils.isAxe(player.mainHandItem)) player.inventory.selectedSlot
                else find(Predicate { NavenInvUtils.isAxe(it) }, 0, 35).slot
            attacked = hit(axe, false)
        }
        if (smashing) {
            val mace = if (player.mainHandItem.`is`(Items.MACE)) player.inventory.selectedSlot
                else find(Predicate { it.`is`(Items.MACE) }, 0, 35).slot
            if (hit(mace, player.isFallFlying && glideFix)) return true
        }
        if (!attacked && extraAttack && !isUsingSpear(player) && player.getAttackStrengthScale(0.5f) >= attackThreshold) {
            attacked = hit(player.inventory.selectedSlot, false)
        }
        return attacked
    }

    fun ensureSpearUse(): Boolean = InteractionManager.executeInteractions { ensureSpearUseImpl() } ?: false

    private fun Interactions.ensureSpearUseImpl(): Boolean {
        if (isUsingSpear(player)) {
            if (!isSpearWindowExpired(player)) {
                holdSpearKey()
                return true
            }
            // 首次判定单独处理，避免 tickCount - Integer.MIN_VALUE 溢出。
            val tick = player.tickCount
            val restartedRecently = lastSpearRestartTick != Int.MIN_VALUE &&
                    tick - lastSpearRestartTick < maxOf(1, spearReadyTicks())
            if (restartedRecently) {
                return true
            }
            lastSpearRestartTick = tick
            ElytraDebug.log(
                ElytraDebug.SLOT_SPEAR_HIT,
                "spear.expired",
                "window over ticks=" + player.ticksUsingItem + " -> restart",
            )
            stopSpearUse()
        }

        val spear = find { stack -> isSpearItem(stack) }
        if (!spear.found()) {
            return false
        }

        if (restoreSpearSlot == null) {
            val mode = if (spear.slot < 9) SwitchMode.Restore else SwitchMode.Swap
            restoreSpearSlot = beginSwitch(spear.slot, mode) ?: return false
        }
        use(spear.getHand())
        spearRestartCount++
        // KINETIC_WEAPON 的 CONSUME 返回值不代表成功起手，必须检查实际使用状态。
        val using = isUsingSpear(player)
        if (using) {
            holdSpearKey()
        } else {
            restoreSpearSlot?.invoke()
            restoreSpearSlot = null
        }
        return using
    }

    /**
     * 是否已超过 kinetic 伤害窗口；没有伤害条件时不作过期处理。
     */
    private fun isSpearWindowExpired(player: LocalPlayer): Boolean {
        val weapon = player.useItem.get(DataComponents.KINETIC_WEAPON) ?: return false
        return !weapon.damageConditions().isEmpty && player.ticksUsingItem > weapon.computeDamageUseDuration()
    }

    fun canUseSpearAttack(): Boolean = runSafeOrFalse {
        if (!isUsingSpear(player)) {
            return@runSafeOrFalse false
        }

        val stack = player.useItem
        val weapon = stack.get(DataComponents.KINETIC_WEAPON)
        val ticksUsed = player.ticksUsingItem
        if (weapon == null) {
            return@runSafeOrFalse ticksUsed >= 8
        }

        val maxDuration = weapon.computeDamageUseDuration()
        // delayTicks 是最短蓄力；maxDuration 大于 0 时还要在超时前出手。
        ticksUsed >= weapon.delayTicks() && (weapon.damageConditions().isEmpty || ticksUsed <= maxDuration)
    }

    fun spearReadyTicks(): Int = runSafeOrElse(8) {
        if (!isUsingSpear(player)) {
            return@runSafeOrElse 8
        }
        val weapon = player.useItem.get(DataComponents.KINETIC_WEAPON)
        if (weapon != null) maxOf(1, weapon.delayTicks()) else 8
    }

    /**
     * 当前长矛伤害窗口上界（tick）；未在使用长矛或缺少组件时返回 0。
     */
    fun spearDamageWindowTicks(): Int = runSafeOrElse(0) {
        if (!isUsingSpear(player)) {
            return@runSafeOrElse 0
        }
        val weapon = player.useItem.get(DataComponents.KINETIC_WEAPON)
        if (weapon != null) weapon.computeDamageUseDuration() else 0
    }

    fun spearRestartCount(): Int {
        return spearRestartCount
    }

    /**
     * 手中物品是否仍与本次蓄力物品一致，与原版继续使用物品的判据相同。
     */
    fun isSpearChargeConsistent(): Boolean = runSafeOrFalse {
        return@runSafeOrFalse isUsingSpear(player) &&
                ItemStack.isSameItem(player.getItemInHand(player.usedItemHand), player.useItem)
    }

    fun stopSpearUse() {
        // Clear the local key and restoration handle even if the session has ended.
        releaseSpearKey()
        val restore = restoreSpearSlot
        restoreSpearSlot = null
        InteractionManager.executeInteractions {
            try {
                if (isUsingSpear(player)) releaseUse()
            } finally {
                restore?.invoke()
            }
        }
    }

    /**
     * 仅接管未被玩家按住的右键，以维持长矛蓄力。
     */
    private fun holdSpearKey() {
        if (spearKeyHeld || mc.options.keyUse.isDown) {
            return
        }
        mc.options.keyUse.isDown = true
        spearKeyHeld = true
    }

    /**
     * 只松开由本模块按住的右键；玩家自己按着的不处理。
     */
    private fun releaseSpearKey() {
        if (!spearKeyHeld) {
            return
        }
        spearKeyHeld = false
        mc.options.keyUse.isDown = false
    }

    fun canUseAntiShield(target: Player?): Boolean {
        if (target == null || !target.isUsingItem || !target.isBlocking) {
            return false
        }
        return runSafeOrFalse {
            findInHotbar { stack -> NavenInvUtils.isAxe(stack) }.found()
        }
    }

}
