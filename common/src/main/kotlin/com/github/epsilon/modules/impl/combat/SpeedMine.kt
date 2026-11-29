package com.github.epsilon.modules.impl.combat

import com.github.epsilon.managers.InteractionManager.C03Type
import com.github.epsilon.managers.InteractionManager.Interactions
import com.github.epsilon.managers.InteractionManager
import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
import com.github.epsilon.graphics.schedulers.render3d.Render3DScheduler
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.kernel.gameplay.inventory.EnchantmentLookup
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.kernel.gameplay.world.MiningProgress
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.movement.Blink
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action
import net.minecraft.resources.Identifier
import net.minecraft.tags.FluidTags
import net.minecraft.world.InteractionHand
import net.minecraft.world.effect.MobEffectUtil
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3
import java.awt.Color
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil
import kotlin.math.pow

object SpeedMine : Module("Speed Mine", Category.COMBAT, modulePriority = 200) {
    enum class Mode { Damage, Packet }
    enum class Grim { None, Disabler, NewDisabler, Strict, Time }

    // The old Pick inventory packet no longer exists in 26.3; Inventory uses a container SWAP.
    enum class Swap { Hotbar, Inventory, Screen }
    enum class Selection { All, Whitelist, Blacklist }
    enum class Desync { None, Normal, SetAir }
    enum class BoxMode { Both, Fill, Outline }

    private val modeSetting = enumSetting("Mode", Mode.Packet, onChanged = { clear() })
    private val mode by modeSetting
    private val speed by doubleSetting("Speed", 0.99, 0.0..2.0, 0.01)
    val noDelay by boolSetting("No Delay", false, { mode == Mode.Damage })
    val noReset by boolSetting("No Reset", false, { mode == Mode.Damage })
    val noAbort by boolSetting("No Abort", false, { mode == Mode.Damage })
    private val range by doubleSetting("Range", 5.0, 0.0..6.0, 0.1, { mode == Mode.Packet })
    private val swing by enumSetting("Swing", SwingMode.Both, { mode == Mode.Packet })
    private val priority by intSetting("Priority", 8, 0..10, 1, { mode == Mode.Packet })
    private val selection by enumSetting("Selection", Selection.All, { mode == Mode.Packet })
    private val whitelist by blockListSetting(
        "Whitelist", listOf(Blocks.OBSIDIAN, Blocks.ENDER_CHEST), { selection == Selection.Whitelist })
    private val blacklist by blockListSetting("Blacklist", listOf(Blocks.FIRE), { selection == Selection.Blacklist })
    private val swap by enumSetting("Swap Action", Swap.Hotbar, { mode == Mode.Packet }, { clear() })
    private val hold by boolSetting("Hold", false, { mode == Mode.Packet })
    private val manual by boolSetting("Manual", false, { mode == Mode.Packet && hold })
    private val holdTicks by intSetting("Hold Ticks", 2, 0..60, 1, { hold })
    private val instantMine by boolSetting("Instant Mine", false, { mode == Mode.Packet })
    private val retryTicks by intSetting("Retry Ticks", 10, 0..60, 1, { mode == Mode.Packet })
    private val doubleBreak by boolSetting("Double Break", true, { mode == Mode.Packet })
    private val miningTicks by intSetting("Mining Ticks", 10, 0..60, 1, { doubleBreak })
    private val autoSwitch by boolSetting("Auto Switch", true, { doubleBreak })
    private val startRotate by boolSetting("Start Rotate", true, { mode == Mode.Packet })
    private val endRotate by boolSetting("End Rotate", false, { mode == Mode.Packet })
    private val c03Mode by enumSetting("C03 Mode", C03Type.Rot, {
        mode == Mode.Packet && (startRotate || endRotate || placeRotate)
    })
    private val mineAir by boolSetting("Mine Air", true, { mode == Mode.Packet })
    private val checkGround by boolSetting("Check Ground", false, { mode == Mode.Packet })
    private val checkFly by boolSetting("Check Fly", true, { mode == Mode.Packet })
    private val grim by enumSetting("Grim", Grim.None, onChanged = { clear() })
    private val desync by enumSetting("Desync", Desync.None, { mode == Mode.Packet })
    private val noCollision by boolSetting("No Collision", false, { mode == Mode.Packet })
    private val ignoreBroken by boolSetting("Ignore Broken", false, { mode == Mode.Packet })
    private val strictCheck by boolSetting("Strict Check", false, { mode == Mode.Packet })
    private val onlyOnGround by boolSetting("Only On Ground", false, { mode == Mode.Packet })
    private val pauseOnFlying by boolSetting("Pause On Flying", false, { mode == Mode.Packet })
    private val pauseInFluid by boolSetting("Pause In Fluid", false, { mode == Mode.Packet })
    private val pauseOnUse by boolSetting("Pause On Use", true, { mode == Mode.Packet })
    private val pauseKey by keybindSetting("Pause", KeybindUtils.NONE, { mode == Mode.Packet })
    private val cancelKey by keybindSetting("Cancel", KeybindUtils.NONE, { mode == Mode.Packet })
    private val enderChestKey by keybindSetting("Ender Chest", KeybindUtils.NONE, { mode == Mode.Packet })
    private val placeRange by doubleSetting("Place Range", 4.5, 0.0..8.0, 0.1)
    private val placeRotate by boolSetting("Place Rotate", true)
    private val placeSwap by enumSetting("Place Swap", Swap.Hotbar)
    private val render by boolSetting("Render", true, { mode == Mode.Packet })
    private val boxMode by enumSetting("Box Mode", BoxMode.Both, { render })
    private val startSide by colorSetting("Start Side", Color(255, 0, 0, 50), visible = { render })
    private val endSide by colorSetting("End Side", Color(0, 255, 0, 50), visible = { render })
    private val startLine by colorSetting("Start Line", Color(255, 0, 0, 255), visible = { render })
    private val endLine by colorSetting("End Line", Color(0, 255, 0, 255), visible = { render })
    private val easing by enumSetting("Easing", Easing.EASE_OUT_CIRC, { render })
    private val blockOutline by boolSetting("Block Outline", true, { render })
    private val boxAnimation by boolSetting("Box Animation", true, { render })

    private class Target(val pos: BlockPos, val face: Direction, val priority: Int) : MiningProgress()

    private data class ToolLease(
        val slot: Int, val selected: Int, val container: Int, val mode: Swap, val target: Target, val acquiredTick: Int
    )

    private var primary: Target? = null
    private var secondary: Target? = null
    private var lease: ToolLease? = null
    private var trackedLevel: ClientLevel? = null
    private var paused = false
    private var lastStop = 0L
    private var lastStart = 0L
    private var sending = false
    private val predictedBroken = ConcurrentHashMap<BlockPos, Long>()

    init {
        onEnable {
            clear()
            InteractionManager.executeInteractions { if (mode == Mode.Packet) stopDestroy() }
        }
        onDisable { clear() }
        handler<GameLeftEvent> { clear(false) }
        handler<LevelUpdateEvent> { clear(false) }
        handler<RespawnEvent> { clear(false) }
        safeEventHandler<KeyPressEvent> { if (it.action == InputConstants.PRESS) handleKey(it.getKey()) }
        safeEventHandler<MousePressEvent> {
            if (it.action == InputConstants.PRESS) handleKey(
                KeybindUtils.encodeMouseButton(
                    it.button
                )
            )
        }
        safeEventHandler<StartDestroyBlockEvent>(EventPriority.HIGHEST) { event ->
            if (mode == Mode.Packet && !player.abilities.instabuild && !player.isSpectator) {
                InteractionManager.executeInteractions { request(event.blockPos, event.direction, priority) }
                event.cancel()
            }
        }
        // Mining sends its rotation and actions immediately after the vanilla position packet.
        safeEventHandler<AfterSendPositionEvent> {
            InteractionManager.executeInteractions {
                if (trackedLevel !== level) {
                    clear(false)
                    trackedLevel = level
                }
                predictedBroken.entries.removeIf { System.nanoTime() - it.value > 125_000_000L || level.getBlockState(it.key).isAir }
                if (mode != Mode.Packet) return@executeInteractions
                if (player.abilities.instabuild || player.isSpectator || !player.isAlive) {
                    clear()
                    return@executeInteractions
                }
                val isPaused = shouldPause()
                if (lease != null && (isPaused || lease!!.target !== primary && lease!!.target !== secondary)) releaseTool()
                val held = lease
                if (held != null && held.target === primary && level.getBlockState(held.target.pos).isAir && player.tickCount - held.acquiredTick >= holdTicks) releaseTool()
                primary?.let { target ->
                    if (!inRange(target.pos) || !level.worldBorder.isWithinBounds(target.pos)) {
                        abort(target)
                        if (lease?.target === target) releaseTool()
                        primary = null
                    } else {
                        if (!Blink.isEnabled && !target.started && !coolingDown() && (!isPaused || !strictCheck)) start(
                            target
                        )
                        update(target, false)
                        if (!isPaused && target.started && target.progress >= 1f && !level.getBlockState(target.pos).isAir) finish(
                            target
                        )
                    }
                }
                secondary?.let { target ->
                    update(target, true)
                    if (!doubleBreak || !inRange(target.pos) || target.broken || target.stops > miningTicks) {
                        if (lease?.target === target) releaseTool()
                        secondary = null
                    } else if (!isPaused && target.progress >= 1f) {
                        val slot = bestTool(level.getBlockState(target.pos), target.pos, swap)
                        if (slot == -1 || toolIsHeld(slot, swap)) target.stops++
                        else if (autoSwitch && lease == null) acquireTool(slot, swap, target)
                    }
                }
                if (!isPaused && mc.gui.screen() == null && KeybindUtils.isPressed(enderChestKey)) placeChest()
            }
        }
        safeEventHandler<PacketEvent.Send> { event ->
            val packet = event.packet as? ServerboundPlayerActionPacket ?: return@safeEventHandler
            if (sending) return@safeEventHandler
            when (packet.action) {
                Action.START_DESTROY_BLOCK -> {
                    lastStart = System.nanoTime()
                    if (mode == Mode.Damage && packet.pos.y != -999) {
                        InteractionManager.executeInteractions {
                            if (grim == Grim.Disabler) sendAction(Action.STOP_DESTROY_BLOCK, packet.pos, packet.direction)
                            if (grim == Grim.NewDisabler) sendAction(
                                Action.START_DESTROY_BLOCK, BlockPos(0, -999, 0), Direction.UP
                            )
                        }
                    }
                }

                Action.STOP_DESTROY_BLOCK -> {
                    lastStop = System.nanoTime()
                    if (grim != Grim.Time) lastStart = lastStop
                }

                else -> Unit
            }
        }
        safeEventHandler<Render3DEvent> {
            if (mode == Mode.Packet && render) {
                primary?.let { draw(it) }
                secondary?.takeIf { it.pos != primary?.pos && !it.broken }?.let { draw(it) }
            }
        }
    }

    override fun getInfo(): String = primary?.let { "${(it.progress * 100).toInt()}%" } ?: modeSetting.translatedValue

    /** Accepts explicit priorities for other mining modules; callers must run on the client thread. */
    fun mine(pos: BlockPos, face: Direction, requestedPriority: Int = priority): Boolean =
        isEnabled && mode == Mode.Packet && (InteractionManager.executeInteractions { request(pos, face, requestedPriority) } ?: false)

    internal data class MiningTargets(val primary: BlockPos?, val secondary: BlockPos?, val doubleBreak: Boolean)

    /** Client-thread snapshot for modules that coordinate requests with the delayed mining slot. */
    internal fun packetMiningTargets(level: ClientLevel): MiningTargets? {
        if (!isEnabled || mode != Mode.Packet) return null
        if (trackedLevel !== level) return MiningTargets(null, null, doubleBreak)
        val delayed = secondary?.takeIf { doubleBreak && !it.broken }
        return MiningTargets(primary?.pos, delayed?.pos, doubleBreak)
    }

    private fun Interactions.request(pos: BlockPos, face: Direction, requestedPriority: Int): Boolean {
        if (trackedLevel !== level) {
            clear(false)
            trackedLevel = level
        }
        if (player.isSpectator || player.abilities.instabuild || player.blockActionRestricted(
                level, pos, gameMode.playerMode
            ) || !level.worldBorder.isWithinBounds(pos) || !inRange(pos)
        ) return false
        val state = level.getBlockState(pos)
        if (state.getDestroySpeed(level, pos) < 0f || state.isAir && !mineAir || !selected(state)) return false
        if (primary?.pos == pos || secondary?.pos == pos) return true
        if (primary?.let { !it.broken && it.priority > requestedPriority && inRange(it.pos) } == true) return false
        releaseTool()
        // A STOP sent at start owns the server's delayed mining slot. Do not abort it on retarget.
        primary?.takeIf { it.pos != secondary?.pos }?.let { abort(it) }
        primary = Target(pos.immutable(), face, requestedPriority)
        return true
    }

    private fun Interactions.start(target: Target) {
        val state = level.getBlockState(target.pos)
        if (state.isAir && !mineAir || state.getDestroySpeed(level, target.pos) < 0f) return
        withMiningRotation(startRotate, target.pos, target.face) {
            if (grim == Grim.Disabler) sendAction(Action.STOP_DESTROY_BLOCK, target.pos, target.face)
            sendAction(Action.START_DESTROY_BLOCK, target.pos, target.face)
            if (grim == Grim.NewDisabler) sendAction(Action.START_DESTROY_BLOCK, BlockPos(0, -999, 0), Direction.UP)
            target.begin(System.nanoTime())
            if (doubleBreak) {
                sendAction(Action.STOP_DESTROY_BLOCK, target.pos, target.face)
                if (secondary == null || secondary!!.broken) {
                    secondary = Target(target.pos, target.face, target.priority).also {
                        it.started = true
                        it.startedAt = target.startedAt
                    }
                }
            }
            swing.attackSwing(InteractionHand.MAIN_HAND)
        }
    }

    private fun NonNullContext.update(target: Target, extra: Boolean) {
        if (target.lastTick == player.tickCount) return
        target.lastTick = player.tickCount
        target.previousProgress = target.progress
        val state = level.getBlockState(target.pos)
        if (state.isAir) {
            target.observeAir(instantMine && !extra)
            return
        }
        if (!target.started || state.getDestroySpeed(level, target.pos) < 0f) return
        val slot = bestTool(state, target.pos, swap)
        val stack = if (slot == -1) player.mainHandItem else stackAt(slot, swap)
        val delta = delta(state, target.pos, stack, checkGround, checkFly)
        val actualDelta = delta(state, target.pos, stack, true, true)
        val multiplier = if (extra) 1.0 else speed.coerceAtLeast(0.0001)
        target.advance(delta, actualDelta, multiplier)
    }

    private fun Interactions.finish(target: Target) {
        val state = level.getBlockState(target.pos)
        if (!selected(state)) return
        if (grim == Grim.Strict || grim == Grim.Time) {
            val requiredNanos = ceil(1.0 / target.maxDelta.coerceAtLeast(0.000001f)) * 50_000_000.0
            if (System.nanoTime() - maxOf(target.startedAt, lastStart) < requiredNanos - 25_000_000.0) return
        }
        val slot = bestTool(state, target.pos, swap)
        if (slot != -1 && !toolIsHeld(slot, swap)) {
            if (hold && manual || lease != null) return
            if (!acquireTool(slot, swap, target)) return
        }
        withMiningRotation(endRotate, target.pos, target.face) {
            sendAction(Action.STOP_DESTROY_BLOCK, target.pos, target.face, desync)
            swing.attackSwing(InteractionHand.MAIN_HAND)
        }
        predictedBroken[target.pos] = System.nanoTime()
        target.stops++
        if (!hold && lease?.target === target) releaseTool()
        if (target.stops > retryTicks && !(instantMine && target.broken)) {
            target.started = false
            target.progress = 0f
            target.ticks = 0
        }
    }

    /** 26.3 Player#getDestroySpeed + BlockBehaviour#getDestroyProgress, evaluated for a candidate tool. */
    private fun NonNullContext.delta(
        state: BlockState, pos: BlockPos, stack: ItemStack, ground: Boolean, fly: Boolean
    ): Float {
        if (state.isAir) return 0f
        val hardness = state.getDestroySpeed(level, pos)
        if (hardness < 0f) return 0f
        var value = stack.getDestroySpeed(state)
        if (value > 1f) {
            val attribute = player.getAttribute(Attributes.MINING_EFFICIENCY)!!
            // Equipment attributes can lag a local hotbar change until the next equipment tick.
            // Remove the applied modifier rather than assuming it already matches the held stack.
            val appliedEfficiency =
                attribute.getModifier(Identifier.withDefaultNamespace("enchantment.efficiency"))?.amount() ?: 0.0
            value += (attribute.value - appliedEfficiency + efficiency(stack)).toFloat().coerceAtLeast(0f)
        }
        if (MobEffectUtil.hasDigSpeed(player)) value *= 1f + (MobEffectUtil.getDigSpeedAmplification(player) + 1) * 0.2f
        player.getEffect(MobEffects.MINING_FATIGUE)?.let { value *= 0.3.pow(it.amplifier + 1).toFloat() }
        value *= player.getAttributeValue(Attributes.BLOCK_BREAK_SPEED).toFloat()
        if (player.isEyeInFluid(FluidTags.WATER)) value *= player.getAttributeValue(Attributes.SUBMERGED_MINING_SPEED)
            .toFloat()
        if (!player.onGround() && (ground || fly && player.isFallFlying)) value /= 5f
        val divisor = if (!state.requiresCorrectToolForDrops() || stack.isCorrectToolForDrops(state)) 30 else 100
        return value / hardness / divisor
    }

    private fun efficiency(stack: ItemStack): Float {
        val level = EnchantmentLookup.getEnchantmentLevel(stack, Enchantments.EFFICIENCY)
        return if (level > 0) (level * level + 1).toFloat() else 0f
    }

    private fun NonNullContext.bestTool(state: BlockState, pos: BlockPos, action: Swap): Int {
        val slots = when (action) {
            Swap.Hotbar -> (0..8).toList()
            Swap.Inventory -> (0..35).toList()
            Swap.Screen -> player.containerMenu.slots.filter { it.container === player.inventory }.map { it.index }
        }
        var best = -1
        var bestSpeed = delta(state, pos, player.mainHandItem, true, true)
        for (slot in slots) {
            val stack = stackAt(slot, action)
            if (stack.isEmpty) continue
            val progress = delta(state, pos, stack, true, true)
            if (progress > bestSpeed) {
                best = slot
                bestSpeed = progress
            }
        }
        return best
    }

    private fun NonNullContext.stackAt(slot: Int, action: Swap): ItemStack =
        if (action == Swap.Screen) player.containerMenu.getSlot(slot).item else player.inventory.getItem(slot)

    private fun NonNullContext.toolIsHeld(slot: Int, action: Swap): Boolean =
        stackAt(slot, action) === player.mainHandItem

    private fun Interactions.acquireTool(slot: Int, action: Swap, target: Target): Boolean {
        if (lease != null) return false
        val selected = player.inventory.selectedSlot
        if (action == Swap.Hotbar) {
            select(slot)
        } else {
            if (action == Swap.Inventory && player.containerMenu !== player.inventoryMenu) return false
            val menuSlot = if (action == Swap.Screen) slot else if (slot < 9) slot + 36 else slot
            clickSlot(
                player.containerMenu.containerId, menuSlot, selected, ContainerInput.SWAP
            )
        }
        lease = ToolLease(slot, selected, player.containerMenu.containerId, action, target, player.tickCount)
        return true
    }

    private fun Interactions.releaseTool() {
        val held = lease ?: return
        lease = null
        if (held.mode == Swap.Hotbar) {
            // A user's scroll/number-key change takes ownership of the selected slot.
            if (player.inventory.selectedSlot == held.slot) {
                select(held.selected)
            }
        } else if (player.containerMenu.containerId == held.container) {
            val menuSlot = if (held.mode == Swap.Screen) held.slot else if (held.slot < 9) held.slot + 36 else held.slot
            clickSlot(held.container, menuSlot, held.selected, ContainerInput.SWAP)
        }
    }

    private fun Interactions.sendAction(
        action: Action, pos: BlockPos, face: Direction, prediction: Desync = Desync.None
    ) {
        sending = true
        try {
            // Each action receives a sequence from the same handler as vanilla interactions.
            sendSequenced { sequence ->
                when (prediction) {
                    Desync.Normal -> destroy(pos)
                    Desync.SetAir -> level.removeBlock(pos, false)
                    Desync.None -> Unit
                }
                ServerboundPlayerActionPacket(action, pos, face, sequence)
            }
            val now = System.nanoTime()
            if (action == Action.START_DESTROY_BLOCK) lastStart = now
            if (action == Action.STOP_DESTROY_BLOCK) {
                lastStop = now
                if (grim != Grim.Time) lastStart = now
            }
        } finally {
            sending = false
        }
    }

    private fun Interactions.withMiningRotation(enabled: Boolean, pos: BlockPos, face: Direction, action: () -> Unit) {
        if (!enabled) {
            action()
            return
        }
        val rotation = RotationUtils.calculate(player.eyePosition, aim(pos, face))
        silentRotate(rotation, 180.0, RotationPriority.Low)
        // Mining runs after the vanilla position send, so the action needs its own rotation packet.
        c03Rotate(c03Mode, rotation) { action() }
    }

    private fun aim(pos: BlockPos, face: Direction): Vec3 =
        Vec3.atCenterOf(pos).add(face.stepX * 0.5, face.stepY * 0.5, face.stepZ * 0.5)

    private fun NonNullContext.inRange(pos: BlockPos): Boolean =
        AABB(pos).distanceToSqr(player.eyePosition) <= range * range

    private fun selected(state: BlockState): Boolean = when (selection) {
        Selection.All -> true
        Selection.Whitelist -> state.block in whitelist
        Selection.Blacklist -> state.block !in blacklist
    }

    private fun coolingDown(): Boolean =
        grim in listOf(Grim.Strict, Grim.Time, Grim.NewDisabler) && System.nanoTime() - lastStop <= 280_000_000L

    private fun NonNullContext.shouldPause(): Boolean =
        paused || Blink.isEnabled || mc.gui.screen() != null || onlyOnGround && !player.onGround() && !player.onClimbable() || pauseOnFlying && player.isFallFlying || pauseInFluid && (player.isInWater || player.isInLava) || pauseOnUse && player.isUsingItem

    private fun handleKey(key: Int) {
        if (key == KeybindUtils.NONE || mc.gui.screen() != null) return
        if (key == pauseKey) paused = !paused
        if (key == cancelKey) clear()
    }

    private fun Interactions.abort(target: Target) {
        if (target.started && !target.broken) sendAction(Action.ABORT_DESTROY_BLOCK, target.pos, target.face)
    }

    private fun clear(sendAbort: Boolean = true) {
        InteractionManager.executeInteractions {
            if (trackedLevel === level) {
                releaseTool()
                if (sendAbort) {
                    primary?.let { abort(it) }
                    secondary?.takeIf { it.pos != primary?.pos }?.let { abort(it) }
                }
            }
        }
        primary = null
        secondary = null
        lease = null
        trackedLevel = null
        predictedBroken.clear()
        paused = false
        lastStop = 0L
        lastStart = 0L
    }

    fun isPacketMining(): Boolean = isEnabled && mode == Mode.Packet && primary != null

    /** Blocks awaiting a server response to a mining finish, or still eligible for an instant re-mine. */
    internal fun predictedAirPositions(): Set<BlockPos> {
        if (!isEnabled || mode != Mode.Packet) return emptySet()
        val recent = predictedBroken.keys.toMutableSet()
        val target = primary
        if (instantMine && target != null && target.broken) recent.add(target.pos)
        return recent
    }

    fun preserveDamage(): Boolean = isEnabled && mode == Mode.Damage
    fun damageIncrement(progress: Float, increment: Float): Float =
        if (preserveDamage()) MiningProgress.damageIncrement(progress, increment, speed) else increment

    fun ignoreCollision(pos: BlockPos): Boolean =
        isEnabled && mode == Mode.Packet && noCollision && primary?.let { it.pos == pos && it.stops > 0 } == true

    fun ignoreOutline(pos: BlockPos): Boolean =
        isEnabled && mode == Mode.Packet && ignoreBroken && predictedBroken.containsKey(pos)

    private fun Interactions.placeChest() {
        val target = primary ?: return
        if (!level.getBlockState(target.pos).canBeReplaced() || lease != null) return
        val sides = Direction.entries.map { target.pos.relative(it) to it.opposite }
        val support = sides.firstOrNull { (pos, face) ->
            !level.getBlockState(pos).isAir && player.eyePosition.distanceToSqr(
                aim(
                    pos, face
                )
            ) <= placeRange * placeRange
        } ?: return
        val slot = when (placeSwap) {
            Swap.Screen -> player.containerMenu.slots.firstOrNull {
                it.container === player.inventory && it.item.`is`(
                    Items.ENDER_CHEST
                )
            }?.index

            else -> (0 until if (placeSwap == Swap.Hotbar) 9 else 36).firstOrNull {
                player.inventory.getItem(it).`is`(Items.ENDER_CHEST)
            }
        } ?: return
        if (!acquireTool(slot, placeSwap, target)) return
        try {
            val (pos, face) = support
            withMiningRotation(placeRotate, pos, face) {
                place(BlockHitResult(aim(pos, face), face, pos, false))
                swing.interactSwing(InteractionHand.MAIN_HAND)
            }
        } finally {
            releaseTool()
        }
    }

    private fun NonNullContext.draw(target: Target) {
        val partialTick = mc.deltaTracker.getGameTimeDeltaPartialTick(true)
        val progress = easing.function.apply(
            (target.previousProgress + (target.progress - target.previousProgress) * partialTick).coerceIn(
                0f, 1f
            )
        ).coerceIn(0f, 1f)
        val shape = level.getBlockState(target.pos).getShape(level, target.pos)
        var box = if (blockOutline && !shape.isEmpty) shape.bounds().move(target.pos) else AABB(target.pos)
        if (boxAnimation) box =
            box.deflate(box.xsize * (1 - progress) / 2, box.ysize * (1 - progress) / 2, box.zsize * (1 - progress) / 2)
        fun mix(from: Color, to: Color) = Color(
            (from.red + (to.red - from.red) * progress).toInt(),
            (from.green + (to.green - from.green) * progress).toInt(),
            (from.blue + (to.blue - from.blue) * progress).toInt(),
            (from.alpha + (to.alpha - from.alpha) * progress).toInt()
        )
        if (boxMode != BoxMode.Outline) Render3DScheduler.addFilledBox(box, mix(startSide, endSide))
        if (boxMode != BoxMode.Fill) Render3DScheduler.addOutlineBox(box, mix(startLine, endLine))
    }
}
