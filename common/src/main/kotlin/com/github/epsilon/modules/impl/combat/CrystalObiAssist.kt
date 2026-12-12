package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.AttackEntityEvent
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.events.impl.KeyPressEvent
import com.github.epsilon.events.impl.MousePressEvent
import com.github.epsilon.events.impl.UseItemOnEvent
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.time.TickTimer
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.KeyMapping
import net.minecraft.core.BlockPos
import net.minecraft.tags.ItemTags
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult

object CrystalObiAssist : Module("Crystal Obi Assist", Category.COMBAT) {

    private val triggerKey by keybindSetting("Trigger Key", KeybindUtils.NONE)
    private val advanced by boolSetting("Advanced", true)
    private val crystalBoxKeepMs by intSetting("Crystal Box Keep MS", 200, 0..2000, 10, { advanced })

    private var cachedCrystalBox: AABB? = null
    private val cachedCrystalTimer = TickTimer()
    private var keyPressed = false
    private var pendingTrigger = false

    init {
        onEnable {
            resetState()
        }

        onDisable {
            resetState()
        }

        handler<KeyPressEvent> { event ->
            updateTriggerKey(event.getKey(), event.action)
        }

        handler<MousePressEvent> { event ->
            updateTriggerKey(KeybindUtils.encodeMouseButton(event.button), event.action)
        }

        safeEventHandler<AttackEntityEvent> { event ->
            val entity = event.entity
            if (entity !is EndCrystal) return@safeEventHandler

            cachedCrystalBox = entity.boundingBox
            cachedCrystalTimer.reset()
        }

        safeEventHandler<ClientTickEvent.Pre> {
            if (mc.gui.screen() != null || !mc.isWindowActive) {
                keyPressed = false
                pendingTrigger = false
                return@safeEventHandler
            }

            if (!pendingTrigger && !keyPressed) return@safeEventHandler
            pendingTrigger = false

            val hit = mc.hitResult
            if (hit !is BlockHitResult || hit.type != HitResult.Type.BLOCK) return@safeEventHandler

            val crystal = InvUtils.findInHotbarNoOffhand(Items.END_CRYSTAL)
            val obsidian = InvUtils.findInHotbarNoOffhand(Items.OBSIDIAN)
            if (!crystal.found() || !obsidian.found()) return@safeEventHandler
            if (!isSwitchable(player.mainHandItem)) return@safeEventHandler

            val box = cachedCrystalBox
            if (advanced && box != null && !cachedCrystalTimer.tick(crystalBoxKeepMs) && isLookingAtCachedCrystalBox(box)) {
                return@safeEventHandler
            }

            val pos = hit.blockPos
            if (!isAbleToCrystal(pos)) {
                InvUtils.swap(obsidian.slot, false)
            } else {
                InvUtils.swap(crystal.slot, false)
            }
            KeyMapping.click(mc.options.keyUse.key)
        }

        safeEventHandler<UseItemOnEvent> { event ->
            if (!InvUtils.findInHotbarNoOffhand(Items.END_CRYSTAL).found() ||
                !InvUtils.findInHotbarNoOffhand(Items.OBSIDIAN).found()
            ) return@safeEventHandler

            // 触发键按住且指向黑曜石/基岩时阻止主手黑曜石的右键放置，避免重复叠放黑曜石。
            if (keyPressed && isAbleToCrystal(event.hitResult.blockPos) && player.mainHandItem.`is`(Items.OBSIDIAN)
            ) {
                event.cancel()
            }
        }
    }

    private fun updateTriggerKey(key: Int, action: Int) {
        if (triggerKey == KeybindUtils.NONE || key != triggerKey) return
        if (action == InputConstants.PRESS && mc.gui.screen() == null) {
            keyPressed = true
            pendingTrigger = true
        } else if (action == InputConstants.RELEASE) {
            keyPressed = false
        }
    }

    private fun resetState() {
        cachedCrystalBox = null
        keyPressed = false
        pendingTrigger = false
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

    private fun isSwitchable(stack: ItemStack): Boolean =
        stack.isEmpty ||
            stack.`is`(ItemTags.SWORDS) ||
            stack.`is`(Items.TOTEM_OF_UNDYING) ||
            stack.`is`(Items.END_CRYSTAL) ||
            stack.`is`(Items.OBSIDIAN)

}
