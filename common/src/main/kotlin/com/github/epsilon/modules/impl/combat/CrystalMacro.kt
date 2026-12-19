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
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult

object CrystalMacro : Module("Crystal Macro", Category.COMBAT) {

    private val triggerKey by keybindSetting("Trigger Key", KeybindUtils.NONE)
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

    private enum class Stage {
        IDLE,
        START,
        PLACE_CRYSTAL,
    }

    private var cachedCrystalBox: AABB? = null
    private val cachedCrystalTimer = TickTimer()
    private var stage = Stage.IDLE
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
            if (mc.gui.screen() != null || mc.gui.overlay() != null) {
                resetMacro()
            }
        }

        safeEventHandler<RightClickEvent> {
            if (mc.gui.screen() != null || !mc.isWindowActive) {
                resetMacro()
                return@safeEventHandler
            }

            val hit = mc.hitResult
            when (stage) {
                Stage.IDLE -> return@safeEventHandler

                Stage.START -> {
                    if (hit !is BlockHitResult || hit.type != HitResult.Type.BLOCK) {
                        resetMacro()
                        return@safeEventHandler
                    }

                    val crystal = InvUtils.findInHotbarNoOffhand(Items.END_CRYSTAL)
                    val obsidian = InvUtils.findInHotbarNoOffhand(Items.OBSIDIAN)
                    if (!crystal.found() || !obsidian.found() || !isSwitchable(player.mainHandItem)) {
                        resetMacro()
                        return@safeEventHandler
                    }

                    val box = cachedCrystalBox
                    if (advanced && box != null && !cachedCrystalTimer.tick(crystalBoxKeepMs) && isLookingAtCachedCrystalBox(
                            box
                        )
                    ) {
                        resetMacro()
                        return@safeEventHandler
                    }

                    val pos = hit.blockPos
                    if (!isAbleToCrystal(pos)) {
                        useHotbarItem(obsidian.slot)
                        stage = Stage.PLACE_CRYSTAL
                        crystalWaitTicks = 0
                    } else {
                        useHotbarItem(crystal.slot)
                        resetMacro()
                    }
                }

                Stage.PLACE_CRYSTAL -> {
                    if (hit is BlockHitResult && hit.type == HitResult.Type.BLOCK && isAbleToCrystal(hit.blockPos)) {
                        val crystal = InvUtils.findInHotbarNoOffhand(Items.END_CRYSTAL)
                        if (crystal.found()) {
                            useHotbarItem(crystal.slot)
                        }
                        resetMacro()
                        return@safeEventHandler
                    }

                    if (++crystalWaitTicks >= MAX_CRYSTAL_WAIT_TICKS) {
                        resetMacro()
                    }
                }
            }
        }

        safeEventHandler<UseItemOnEvent> { event ->
            if (!InvUtils.findInHotbarNoOffhand(Items.END_CRYSTAL)
                    .found() || !InvUtils.findInHotbarNoOffhand(Items.OBSIDIAN).found()
            ) {
                return@safeEventHandler
            }

            if (stage != Stage.IDLE && isAbleToCrystal(event.hitResult.blockPos) && player.mainHandItem.`is`(Items.OBSIDIAN)) {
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
        if (action == InputConstants.PRESS && mc.gui.screen() == null && stage == Stage.IDLE) {
            stage = Stage.START
            crystalWaitTicks = 0
        }
    }

    private fun resetMacro() {
        stage = Stage.IDLE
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

    private fun NonNullContext.isAbleToCrystal(pos: BlockPos): Boolean {
        val state = level.getBlockState(pos)
        if (state.canBeReplaced()) {
            val below = level.getBlockState(pos.below())
            if (below.`is`(Blocks.OBSIDIAN) || below.`is`(Blocks.BEDROCK)) {
                return true
            }
        }
        return state.`is`(Blocks.OBSIDIAN) || state.`is`(Blocks.BEDROCK)
    }

    private fun isSwitchable(stack: ItemStack): Boolean = stack.isEmpty || stack.item in switchableItems

}
