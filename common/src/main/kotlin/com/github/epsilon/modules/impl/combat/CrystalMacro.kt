package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.time.TickTimer
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.KeyMapping
import net.minecraft.core.BlockPos
import net.minecraft.util.Util
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.context.BlockPlaceContext
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult

object CrystalMacro : Module("Crystal Macro", Category.COMBAT) {

    private val triggerKey by keybindSetting("Trigger Key", KeybindUtils.NONE)
    private val firstPlaceDelayMs by intSetting("First Place Delay MS", 0, 0..2000, 10)
    private val switchableItems by itemListSetting(
        "Switchable Items",
        listOf(
            Items.WOODEN_SWORD,
            Items.STONE_SWORD,
            Items.COPPER_SWORD,
            Items.GOLDEN_SWORD,
            Items.IRON_SWORD,
            Items.DIAMOND_SWORD,
            Items.NETHERITE_SWORD,
            Items.TOTEM_OF_UNDYING,
            Items.END_CRYSTAL,
            Items.OBSIDIAN,
        ),
    )
    private val advanced by boolSetting("Advanced", true)
    private val crystalBoxKeepMs by intSetting("Crystal Box Keep MS", 200, 0..2000, 10, { advanced })

    private var cachedCrystalBox: AABB? = null
    private val cachedCrystalTimer = TickTimer()
    private var pendingPress = false
    private var waitingForTarget = false
    private var firstPlaceTarget: BlockPos? = null
    private var firstPlaceStartedAt = 0L
    private var crystalWaitTicks = 0

    private const val MAX_CRYSTAL_WAIT_TICKS = 5

    init {
        onEnable {
            resetState()
        }

        onDisable {
            resetState()
        }

        handler<GameLeftEvent> {
            resetState()
        }

        handler<KeyPressEvent> { event ->
            handleTriggerKey(event.getKey(), event.action)
        }

        handler<MousePressEvent> { event ->
            handleTriggerKey(KeybindUtils.encodeMouseButton(event.button), event.action)
        }

        safeEventHandler<AttackEntityEvent> { event ->
            val entity = event.entity
            if (entity !is EndCrystal) return@safeEventHandler

            cachedCrystalBox = entity.boundingBox
            cachedCrystalTimer.reset()
        }

        handler<ClientTickEvent.Pre> {
            if (mc.gui.screen() != null || mc.gui.overlay() != null || !mc.isWindowActive) {
                resetMacro()
            }
        }

        safeEventHandler<RightClickEvent> {
            if (!pendingPress && !waitingForTarget && crystalWaitTicks == 0) return@safeEventHandler
            if (mc.gui.screen() != null || !mc.isWindowActive) {
                resetMacro()
                return@safeEventHandler
            }

            // 原版已更新准星并处理快捷栏切换，此时仍能在本 tick 使用物品
            val hit =
                (mc.hitResult as? BlockHitResult)?.takeIf { it.type == HitResult.Type.BLOCK && !it.isWorldBorderHit }
            if (crystalWaitTicks > 0) {
                crystalWaitTicks--
                if (hit != null && isCrystalBase(hit.blockPos) && hasCrystalSpace(hit.blockPos)) {
                    val crystal = InvUtils.findInHotbarNoOffhand(Items.END_CRYSTAL)
                    if (crystal.found()) useHotbarItem(crystal.slot)
                    resetMacro()
                }
                return@safeEventHandler
            }

            // 两个 tick 之间完成的短按也检查一次，之后只有仍按住的触发键可以继续等
            pendingPress = false
            val placement = hit?.let { findFirstPlacement(it) }
            if (placement == null) {
                firstPlaceTarget = null
                return@safeEventHandler
            }

            // 长按时只累计连续瞄准同一可放置底座的时间，后续补水晶不再等待
            if (waitingForTarget && firstPlaceDelayMs > 0) {
                val now = Util.getMillis()
                if (firstPlaceTarget != placement.base) {
                    firstPlaceTarget = placement.base
                    firstPlaceStartedAt = now
                }
                if (now - firstPlaceStartedAt < firstPlaceDelayMs) return@safeEventHandler
            }

            resetMacro()
            if (placement.placeObsidian) crystalWaitTicks = MAX_CRYSTAL_WAIT_TICKS
            useHotbarItem(placement.slot)
        }

        safeEventHandler<UseItemOnEvent> { event ->
            if (crystalWaitTicks == 0) return@safeEventHandler
            if (!InvUtils.findInHotbarNoOffhand(Items.END_CRYSTAL)
                    .found() || !InvUtils.findInHotbarNoOffhand(Items.OBSIDIAN).found()
            ) {
                return@safeEventHandler
            }

            if (isCrystalBase(event.hitResult.blockPos) && player.mainHandItem.`is`(Items.OBSIDIAN)) {
                event.cancel()
            }
        }
    }

    private fun NonNullContext.useHotbarItem(slot: Int) {
        gameMode.ensureHasSentCarriedItem()
        InvUtils.swap(slot, false)
        KeyMapping.click(mc.options.keyUse.key)
    }

    private fun handleTriggerKey(key: Int, action: Int) {
        if (triggerKey == KeybindUtils.NONE || key != triggerKey) return
        when (action) {
            InputConstants.PRESS -> if (mc.gui.screen() == null && crystalWaitTicks == 0) {
                pendingPress = true
                waitingForTarget = true
            }

            InputConstants.RELEASE -> {
                waitingForTarget = false
                firstPlaceTarget = null
            }
        }
    }

    private fun resetMacro() {
        pendingPress = false
        waitingForTarget = false
        firstPlaceTarget = null
        crystalWaitTicks = 0
    }

    private fun resetState() {
        cachedCrystalBox = null
        resetMacro()
    }

    private fun NonNullContext.isLookingAtCachedCrystalBox(box: AABB): Boolean {
        val start = player.getEyePosition(1.0f)
        val dir = player.getViewVector(1.0f)
        val end = start.add(dir.scale(player.blockInteractionRange()))
        return box.clip(start, end).isPresent
    }

    private fun NonNullContext.isCrystalBase(pos: BlockPos): Boolean {
        val state = level.getBlockState(pos)
        return state.`is`(Blocks.OBSIDIAN) || state.`is`(Blocks.BEDROCK)
    }

    private fun NonNullContext.hasCrystalSpace(base: BlockPos): Boolean {
        val above = base.above()
        return level.isEmptyBlock(above) && level.getEntities(null, AABB(above).expandTowards(0.0, 1.0, 0.0)).isEmpty()
    }

    private data class FirstPlacement(val base: BlockPos, val slot: Int, val placeObsidian: Boolean)

    private fun NonNullContext.findFirstPlacement(hit: BlockHitResult): FirstPlacement? {
        if (!isSwitchable(player.mainHandItem)) return null
        val box = cachedCrystalBox
        if (advanced && box != null && !cachedCrystalTimer.tick(crystalBoxKeepMs) && isLookingAtCachedCrystalBox(box)) {
            return null
        }

        val crystal = InvUtils.findInHotbarNoOffhand(Items.END_CRYSTAL)
        val obsidian = InvUtils.findInHotbarNoOffhand(Items.OBSIDIAN)
        if (!crystal.found() || !obsidian.found()) return null

        if (isCrystalBase(hit.blockPos)) {
            if (!hasCrystalSpace(hit.blockPos)) return null
            return FirstPlacement(hit.blockPos, crystal.slot, placeObsidian = false)
        }

        val stack = player.inventory.getItem(obsidian.slot)
        val context = BlockPlaceContext(player, InteractionHand.MAIN_HAND, stack, hit)
        val pos = context.clickedPos
        if (level.isOutsideBuildHeight(pos) || !context.canPlace()) return null
        if ((stack.item as BlockItem).getPlacementState(context) == null || !hasCrystalSpace(pos)) return null
        return FirstPlacement(pos, obsidian.slot, placeObsidian = true)
    }

    private fun isSwitchable(stack: ItemStack): Boolean = stack.isEmpty || stack.item in switchableItems

}
