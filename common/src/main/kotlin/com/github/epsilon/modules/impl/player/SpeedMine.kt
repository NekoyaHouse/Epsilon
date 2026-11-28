package com.github.epsilon.modules.impl.player

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.BlockCollisionEvent
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.KeyPressEvent
import com.github.epsilon.events.impl.MousePressEvent
import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.events.impl.Render3DEvent
import com.github.epsilon.events.impl.StartDestroyBlockEvent
import com.github.epsilon.graphics.schedulers.render3d.Render3DScheduler
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.kernel.gameplay.inventory.EnchantmentLookup
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.group
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.VoxelShape
import java.awt.Color
import java.util.LinkedHashMap

/**
 * 移植自 OpenHachimi 的 BlockPosBoxMultitask（SpeedMine）。
 *
 * 发包模式在本地按原版破坏公式累计进度，并通过与原版相同的预测序列直接发送
 * START/STOP/ABORT 方块动作；伤害模式只加速原版 [net.minecraft.client.multiplayer.MultiPlayerGameMode]
 * 的破坏流程。Bypass 时序、Double Break 与 Desync 使用共享实现，末影箱副流程仍未耦合进公共模块。
 */
object SpeedMine : Module("Speed Mine", Category.PLAYER) {

    private enum class Mode {
        Packet,
        Damage,
    }

    private enum class Selection {
        All,
        Whitelist,
        Blacklist,
    }

    private enum class SwapAction {
        Hotbar,
        None,
    }

    private enum class BoxMode {
        Both,
        Fill,
        Outline,
    }

    private enum class BypassMode {
        Disabler,
        NewDisabler,
        Strict,
        Time,
        None,
    }

    private enum class DesyncMode {
        None,
        Normal,
        SetAir,
    }

    private val generalGroup = settingGroup("General")
    private val packetGroup = settingGroup("Packet")
    private val pauseGroup = settingGroup("Pause")
    private val renderGroup = settingGroup("Render")

    private val mode by enumSetting("Mode", Mode.Packet).group(generalGroup)
    private val speed by doubleSetting("Speed", 0.99, 0.01..2.0, 0.01).group(generalGroup)
    private val range by doubleSetting("Range", 5.0, 0.0..6.0, 0.1).group(generalGroup)
    private val priority by intSetting("Priority", 8, 0..10, 1).group(generalGroup)
    private val selection by enumSetting("Selection", Selection.All).group(generalGroup)
    private val whitelist by blockListSetting(
        "Whitelist",
        listOf(Blocks.OBSIDIAN, Blocks.ENDER_CHEST),
        visible = { selection == Selection.Whitelist },
    ).group(generalGroup)
    private val blacklist by blockListSetting(
        "Blacklist",
        listOf(Blocks.FIRE),
        visible = { selection == Selection.Blacklist },
    ).group(generalGroup)

    private val noDelay by boolSetting("No Delay", false, { mode == Mode.Damage }).group(generalGroup)
    private val noReset by boolSetting("No Reset", false, { mode == Mode.Damage }).group(generalGroup)
    private val noAbort by boolSetting("No Abort", false, { mode == Mode.Damage }).group(generalGroup)

    private val swapAction by enumSetting(
        "Swap Action",
        SwapAction.Hotbar,
        { mode == Mode.Packet },
    ).group(packetGroup)
    private val manual by boolSetting(
        "Manual",
        false,
        { mode == Mode.Packet && swapAction == SwapAction.Hotbar },
    ).group(packetGroup)
    private val hold by boolSetting(
        "Hold",
        false,
        { mode == Mode.Packet && swapAction == SwapAction.Hotbar && !manual },
    ).group(packetGroup)
    private val holdTicks by intSetting(
        "Hold Ticks",
        2,
        0..60,
        1,
        { mode == Mode.Packet && hold && !manual },
    ).group(packetGroup)
    private val instantMine by boolSetting("Instant Mine", false, { mode == Mode.Packet }).group(packetGroup)
    private val retryTicks by intSetting("Retry Ticks", 10, 0..60, 1, { mode == Mode.Packet }).group(packetGroup)
    private val doubleBreak by boolSetting("Double Break", true, { mode == Mode.Packet }).group(packetGroup)
    private val miningTicks by intSetting("Mining Ticks", 10, 0..60, 1, { mode == Mode.Packet }).group(packetGroup)
    private val autoSwitch by boolSetting("Auto Switch", true, { mode == Mode.Packet }).group(packetGroup)
    private val startRotate by boolSetting("Start Rotate", true, { mode == Mode.Packet }).group(packetGroup)
    private val endRotate by boolSetting("End Rotate", false, { mode == Mode.Packet }).group(packetGroup)
    private val mineAir by boolSetting("Mine Air", false, { mode == Mode.Packet }).group(packetGroup)
    private val swing by enumSetting(
        "Swing",
        SwingMode.Both,
        { mode == Mode.Packet },
    ).group(packetGroup)
    private val checkGround by boolSetting("Check Ground", false, { mode == Mode.Packet }).group(packetGroup)
    private val checkFly by boolSetting("Check Fly", true, { mode == Mode.Packet }).group(packetGroup)
    private val bypass by enumSetting("Bypass", BypassMode.None, { mode == Mode.Packet }).group(packetGroup)
    private val desync by enumSetting("Desync", DesyncMode.None, { mode == Mode.Packet }).group(packetGroup)

    private val onlyOnGround by boolSetting("Only On Ground", false, { mode == Mode.Packet }).group(pauseGroup)
    private val pauseOnFlying by boolSetting("Pause On Flying", false, { mode == Mode.Packet }).group(pauseGroup)
    private val pauseInFluid by boolSetting("Pause In Fluid", false, { mode == Mode.Packet }).group(pauseGroup)
    private val noCollision by boolSetting("No Collision", false, { mode == Mode.Packet }).group(pauseGroup)
    private val pauseKey by keybindSetting("Pause Key", InputConstants.UNKNOWN.value).group(pauseGroup)
    private val cancelKey by keybindSetting("Cancel Key", InputConstants.UNKNOWN.value).group(pauseGroup)

    private val render by boolSetting("Render", true).group(renderGroup)
    private val boxMode by enumSetting("Box Mode", BoxMode.Both, { render }).group(renderGroup)
    private val blockOutline by boolSetting("Block Outline", true, { render }).group(renderGroup)
    private val boxAnimation by boolSetting("Box Animation", true, { render }).group(renderGroup)
    private val easing by enumSetting("Easing", Easing.EASE_OUT_CIRC, { render }).group(renderGroup)
    private val startSide by colorSetting(
        "Start Side",
        Color(255, 0, 0, 80),
        visible = { render },
    ).group(renderGroup)
    private val endSide by colorSetting(
        "End Side",
        Color(0, 255, 0, 80),
        visible = { render },
    ).group(renderGroup)
    private val startLine by colorSetting(
        "Start Line",
        Color(255, 0, 0, 80),
        visible = { render },
    ).group(renderGroup)
    private val endLine by colorSetting(
        "End Line",
        Color(0, 255, 0, 80),
        visible = { render },
    ).group(renderGroup)

    private var task: MineTask? = null
    private var doubleBreakTask: MineTask? = null
    private var paused = false
    private var forceAbort = false
    private var savedHotbarSlot = -1
    private var restoreAtTick = -1
    private var lastStopAt = 0L
    private var lastBypassReferenceAt = 0L
    private val recentBlocks = LinkedHashMap<BlockPos, Long>()

    private const val FAKE_START_Y = -999
    private const val BYPASS_COOLDOWN_MILLIS = 280L
    private const val BYPASS_STOP_MARGIN_MILLIS = 25.0

    init {
        onEnable {
            paused = false
            task = null
            doubleBreakTask = null
            savedHotbarSlot = -1
            restoreAtTick = -1
            lastStopAt = 0L
            lastBypassReferenceAt = 0L
            recentBlocks.clear()
        }

        onDisable {
            runSafe {
                val active = task
                if (active != null && mode == Mode.Packet && active.startSent && !active.stopSent) {
                    sendAction(ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK, active)
                }
                if (mode == Mode.Damage && noAbort && gameMode.isDestroying) {
                    forceAbort = true
                    gameMode.stopDestroyBlock()
                    forceAbort = false
                }
                task = null
                doubleBreakTask = null
                paused = false
                restoreHotbarSlot()
                recentBlocks.clear()
            }
        }

        handler<KeyPressEvent> { event ->
            if (event.action != InputConstants.PRESS) return@handler
            handleActionKey(event.getKey())
        }

        handler<MousePressEvent> { event ->
            if (event.action != InputConstants.PRESS) return@handler
            handleActionKey(KeybindUtils.encodeMouseButton(event.button))
        }

        safeEventHandler<StartDestroyBlockEvent>(EventPriority.HIGHEST) { event ->
            if (paused) {
                event.cancel()
                return@safeEventHandler
            }

            when (mode) {
                Mode.Packet -> onPacketStart(event)
                Mode.Damage -> onDamageStart(event)
            }
        }

        safeEventHandler<PlayerTickEvent.Pre>(EventPriority.HIGH) {
            purgeRecentBlocks()
            restoreHotbarSlotIfDue()

            if (mode == Mode.Damage) {
                task?.let { tickDamage(it) }
            } else {
                task?.let { tickPacket(it) }
                doubleBreakTask?.let { tickDoubleBreak(it) }
            }
        }

        safeEventHandler<BlockCollisionEvent> { event ->
            val active = task ?: doubleBreakTask
            if (
                mode == Mode.Packet &&
                noCollision &&
                active != null &&
                active.pos == event.pos &&
                active.progress > 0.0f
            ) {
                event.state = Blocks.AIR.defaultBlockState()
            }
        }

        safeEventHandler<Render3DEvent> {
            if (!render) return@safeEventHandler
            renderTask()
        }

        safeEventHandler<GameLeftEvent> {
            task = null
            doubleBreakTask = null
            paused = false
            forceAbort = false
            savedHotbarSlot = -1
            restoreAtTick = -1
            lastStopAt = 0L
            lastBypassReferenceAt = 0L
            recentBlocks.clear()
        }

        safeEventHandler<PacketEvent.Send> { event ->
            if (mode != Mode.Damage) return@safeEventHandler
            val packet = event.packet as? ServerboundPlayerActionPacket ?: return@safeEventHandler

            when (packet.action) {
                ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK -> {
                    recordBypassAction(packet.action)
                    if (packet.pos.y == FAKE_START_Y) return@safeEventHandler

                    if (bypass == BypassMode.Disabler) {
                        sendPacketAction(
                            ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK,
                            packet.pos,
                            packet.direction,
                            applyDesync = false,
                        )
                    }
                    if (bypass == BypassMode.NewDisabler) {
                        sendFakeStart()
                    }
                }

                ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK -> recordBypassAction(packet.action)
                else -> Unit
            }
        }
    }

    override fun getInfo(): String? {
        val active = task ?: return null
        return "${(active.progress.coerceIn(0.0f, 1.0f) * 100.0f).toInt()}%"
    }

    override fun resetCustomState() {
        task = null
        doubleBreakTask = null
        paused = false
        forceAbort = false
        savedHotbarSlot = -1
        restoreAtTick = -1
        lastStopAt = 0L
        lastBypassReferenceAt = 0L
        recentBlocks.clear()
    }

    /**
     * 供 [com.github.epsilon.mixins.MixinMultiPlayerGameMode] 覆写原版破坏冷却。
     */
    fun adjustDestroyDelay(original: Int): Int {
        if (!isEnabled || mode != Mode.Damage || !noDelay) return original
        return 0
    }

    /**
     * 伤害模式下切换工具时，继续沿用同一目标的已有破坏进度。
     */
    fun shouldPreserveDestroyProgress(pos: BlockPos, currentDestroyPos: BlockPos?): Boolean {
        return isEnabled && mode == Mode.Damage && noReset && currentDestroyPos != null && pos == currentDestroyPos
    }

    /**
     * 伤害模式下阻止原版 `stopDestroyBlock` 清空进度。
     */
    fun shouldSuppressAbort(): Boolean {
        return isEnabled && mode == Mode.Damage && noAbort && !forceAbort
    }

    private fun handleActionKey(key: Int) {
        if (!isEnabled || key == InputConstants.UNKNOWN.value) return
        if (mc.gui.screen() != null) return

        if (key == pauseKey) {
            paused = !paused
        } else if (key == cancelKey) {
            runSafe { cancelTask() }
        }
    }

    private fun NonNullContext.onPacketStart(event: StartDestroyBlockEvent) {
        if (isBypassCooldownActive()) {
            event.cancel()
            return
        }

        if (recentBlocks.containsKey(event.blockPos)) {
            event.cancel()
            return
        }

        val state = level.getBlockState(event.blockPos)
        if (!isAllowed(state, event.blockPos)) return
        if (!isInRange(event.blockPos, event.direction)) return

        val active = task
        if (active != null && active.pos == event.blockPos) {
            event.cancel()
            return
        }

        if (active != null && !active.stopSent && active.priority > priority) {
            event.cancel()
            return
        }

        event.cancel()
        startTask(event.blockPos, event.direction)
    }

    private fun NonNullContext.onDamageStart(event: StartDestroyBlockEvent) {
        val state = level.getBlockState(event.blockPos)
        if (!isAllowed(state, event.blockPos)) return

        val active = task
        if (active?.pos == event.blockPos) return

        task = MineTask(
            pos = event.blockPos.immutable(),
            direction = event.direction,
            priority = priority,
            shape = state.getShape(level, event.blockPos),
        )
    }

    private fun NonNullContext.startTask(pos: BlockPos, direction: Direction) {
        if (isBypassCooldownActive()) return

        val old = task
        if (old != null && mode == Mode.Packet && old.startSent && !old.stopSent) {
            sendAction(ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK, old)
        }
        doubleBreakTask = null

        val state = level.getBlockState(pos)
        task = MineTask(
            pos = pos.immutable(),
            direction = direction,
            priority = priority,
            shape = state.getShape(level, pos),
        )

        if (startRotate) {
            RotationManager.setRotations(
                RotationUtils.calculate(pos, direction),
                180.0,
                RotationPriority.Low,
            )
        }

        ensureBestTool(state)

        val active = task!!
        if (bypass == BypassMode.Disabler) {
            sendPacketAction(
                ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK,
                active.pos,
                active.direction,
                applyDesync = false,
            )
        }

        sendAction(ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, active)
        active.startSent = true

        if (bypass == BypassMode.NewDisabler) {
            sendFakeStart()
        }

        if (doubleBreak) {
            // 上游依赖 START 后立刻追加的 STOP，再维持第二个独立进度实例。
            sendPacketAction(
                ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK,
                active.pos,
                active.direction,
                applyDesync = false,
            )
            doubleBreakTask = MineTask(
                pos = active.pos,
                direction = active.direction,
                priority = active.priority,
                shape = active.shape,
                speedMultiplier = 1.0f,
            ).also { it.startSent = true }
        }

        swing.attackSwing(InteractionHand.MAIN_HAND)
    }

    private fun NonNullContext.tickPacket(active: MineTask) {
        if (paused || shouldPause()) return
        if (!isInRange(active.pos, active.direction)) {
            cancelTask()
            return
        }

        val state = level.getBlockState(active.pos)
        if (!state.isAir && !isAllowed(state, active.pos)) {
            cancelTask()
            return
        }

        if (state.isAir) {
            active.airTicks++

            if (!active.stopSent && (instantMine || mineAir)) {
                completePacket(active)
            }

            if (active.stopSent) {
                active.postStopTicks++
                if (
                    active.postStopTicks > miningTicks ||
                    active.airTicks > retryTicks.coerceAtLeast(1)
                ) {
                    finishTask()
                }
            } else if (active.airTicks > retryTicks.coerceAtLeast(1)) {
                finishTask()
            }
            return
        }

        if (!active.startSent) {
            sendAction(ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, active)
            active.startSent = true
            swing.attackSwing(InteractionHand.MAIN_HAND)
        }

        ensureBestTool(state)

        if (!active.stopSent) {
            val gain = calculateProgress(state, active.pos, active.speedMultiplier ?: speed.toFloat())
            val oldMaxProgress = active.maxProgressPerTick
            active.maxProgressPerTick = maxOf(active.maxProgressPerTick, gain)
            if (
                active.maxProgressPerTick > oldMaxProgress &&
                (bypass == BypassMode.Strict || bypass == BypassMode.Time)
            ) {
                swing.attackSwing(InteractionHand.MAIN_HAND)
            }
            active.progress = (active.progress + gain).coerceIn(0.0f, 1.0f)

            if (active.progress >= 1.0f && !shouldDelayBypassStop(active)) {
                completePacket(active)
            }
            return
        }

        active.postStopTicks++
        if (retryTicks > 0 && active.postStopTicks % retryTicks == 0) {
            sendStop(active)
        }

        if (active.postStopTicks > miningTicks) {
            finishTask()
        }
    }

    private fun NonNullContext.tickDoubleBreak(active: MineTask) {
        if (paused || shouldPause()) return

        val state = level.getBlockState(active.pos)
        if (state.isAir || !isAllowed(state, active.pos)) {
            doubleBreakTask = null
            return
        }

        val gain = calculateProgress(state, active.pos, active.speedMultiplier ?: 1.0f)
        active.maxProgressPerTick = maxOf(active.maxProgressPerTick, gain)
        active.progress = (active.progress + gain).coerceIn(0.0f, 1.0f)

        if (active.progress >= 1.0f && !shouldDelayBypassStop(active)) {
            sendStop(active)
            doubleBreakTask = null
            scheduleToolRestore()
        }
    }

    private fun NonNullContext.tickDamage(active: MineTask) {
        if (paused) return

        if (!mc.options.keyAttack.isDown) {
            active.progress = gameMode.destroyProgress.coerceIn(0.0f, 1.0f)
            if (active.progress <= 0.0f) finishTask()
            return
        }

        val state = level.getBlockState(active.pos)
        if (state.isAir) {
            finishTask()
            return
        }

        if (!isAllowed(state, active.pos)) {
            finishTask()
            return
        }

        ensureBestTool(state)
        active.progress = gameMode.destroyProgress.coerceIn(0.0f, 1.0f)

        if (active.progress >= speed.coerceIn(0.01, 1.0)) {
            gameMode.destroyProgress = 1.0f
            active.progress = 1.0f
        }
    }

    private fun NonNullContext.completePacket(active: MineTask) {
        if (active.stopSent) return

        sendStop(active)
        active.stopSent = true
        active.progress = 1.0f
        recentBlocks[active.pos] = System.currentTimeMillis()
        scheduleToolRestore()

        if (endRotate) {
            RotationManager.setRotations(
                RotationUtils.calculate(active.pos, active.direction),
                180.0,
                RotationPriority.Low,
            )
        }
    }

    private fun NonNullContext.sendStop(active: MineTask) {
        sendAction(ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK, active)
        swing.attackSwing(InteractionHand.MAIN_HAND)
    }

    private fun NonNullContext.sendAction(
        action: ServerboundPlayerActionPacket.Action,
        active: MineTask,
    ) {
        sendPacketAction(action, active.pos, active.direction)
    }

    private fun NonNullContext.sendPacketAction(
        action: ServerboundPlayerActionPacket.Action,
        pos: BlockPos,
        direction: Direction,
        applyDesync: Boolean = true,
    ) {
        if (applyDesync && action == ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK) {
            applyDesync(pos)
        }

        gameMode.startPrediction(level) { sequence ->
            ServerboundPlayerActionPacket(action, pos, direction, sequence)
        }
        recordBypassAction(action)
    }

    private fun NonNullContext.applyDesync(pos: BlockPos) {
        when (desync) {
            DesyncMode.None -> Unit
            DesyncMode.Normal -> gameMode.destroyBlock(pos)
            DesyncMode.SetAir -> level.removeBlock(pos, false)
        }
    }

    private fun sendFakeStart() {
        runSafe {
            sendPacketAction(
                ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK,
                BlockPos(0, FAKE_START_Y, 0),
                Direction.UP,
                applyDesync = false,
            )
        }
    }

    private fun recordBypassAction(action: ServerboundPlayerActionPacket.Action) {
        val now = System.currentTimeMillis()
        when (action) {
            ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK -> lastBypassReferenceAt = now
            ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK -> {
                lastStopAt = now
                if (bypass != BypassMode.Time) {
                    lastBypassReferenceAt = now
                }
            }

            else -> Unit
        }
    }

    private fun isBypassCooldownActive(): Boolean {
        if (
            bypass != BypassMode.NewDisabler &&
            bypass != BypassMode.Strict &&
            bypass != BypassMode.Time
        ) {
            return false
        }
        return System.currentTimeMillis() - lastStopAt <= BYPASS_COOLDOWN_MILLIS
    }

    private fun shouldDelayBypassStop(active: MineTask): Boolean {
        if (
            bypass != BypassMode.Strict &&
            bypass != BypassMode.Time ||
            active.maxProgressPerTick <= 0.0f
        ) {
            return false
        }

        val expectedMillis = kotlin.math.ceil(1.0 / active.maxProgressPerTick) * 50.0
        val elapsedMillis = System.currentTimeMillis() - lastBypassReferenceAt
        return expectedMillis - elapsedMillis >= BYPASS_STOP_MARGIN_MILLIS
    }

    private fun NonNullContext.cancelTask() {
        val active = task
        if (mode == Mode.Packet && active != null && active.startSent && !active.stopSent) {
            sendAction(ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK, active)
        } else if (mode == Mode.Damage && gameMode.isDestroying) {
            forceAbort = true
            gameMode.stopDestroyBlock()
            forceAbort = false
        }
        task = null
        doubleBreakTask = null
        scheduleToolRestore()
    }

    private fun NonNullContext.finishTask() {
        val previous = task
        task = null
        scheduleToolRestore()

        if (mode != Mode.Packet || !autoSwitch || !mc.options.keyAttack.isDown || paused) return

        val hit = mc.hitResult as? BlockHitResult ?: return
        if (hit.blockPos == previous?.pos) return

        val nextState = level.getBlockState(hit.blockPos)
        if (!isAllowed(nextState, hit.blockPos) || !isInRange(hit.blockPos, hit.direction)) return

        startTask(hit.blockPos, hit.direction)
    }

    private fun NonNullContext.shouldPause(): Boolean {
        if (onlyOnGround && !player.onGround()) return true
        if (pauseOnFlying && player.isFallFlying) return true
        if (pauseInFluid && (player.isInWater || player.isInLava)) return true
        return mc.gui.screen() != null
    }

    private fun NonNullContext.isInRange(pos: BlockPos, direction: Direction): Boolean {
        val hitPoint = Vec3.atCenterOf(pos).relative(direction, 0.5)
        return player.eyePosition.distanceToSqr(hitPoint) <= range * range
    }

    private fun NonNullContext.isAllowed(state: BlockState, pos: BlockPos): Boolean {
        if (state.isAir) return mineAir

        val destroySpeed = state.getDestroySpeed(level, pos)
        if (destroySpeed < 0.0f || destroySpeed == Float.POSITIVE_INFINITY) return false

        return when (selection) {
            Selection.All -> true
            Selection.Whitelist -> whitelist.contains(state.block)
            Selection.Blacklist -> !blacklist.contains(state.block)
        }
    }

    private fun NonNullContext.calculateProgress(
        state: BlockState,
        pos: BlockPos,
        speedMultiplier: Float,
    ): Float {
        val hardness = state.getDestroySpeed(level, pos)
        if (hardness < 0.0f) return 0.0f
        if (hardness == 0.0f) return 1.0f

        var destroySpeed = player.getDestroySpeed(state)
        if (!checkGround && !player.onGround()) {
            // Player#getDestroySpeed 已应用离地 1/5 惩罚，这里按设置还原。
            destroySpeed *= 5.0f
        }
        if (!checkGround && player.isFallFlying && checkFly) {
            destroySpeed /= 5.0f
        }

        val modifier = if (player.hasCorrectToolForDrops(state)) 30.0f else 100.0f
        return (destroySpeed / hardness / modifier / speedMultiplier.coerceAtLeast(0.01f))
            .coerceAtLeast(0.0f)
    }

    private fun NonNullContext.ensureBestTool(state: BlockState) {
        if (manual || swapAction != SwapAction.Hotbar || state.isAir) return

        var bestSlot = -1
        var bestSpeed = 1.0f
        for (slot in 0 until 9) {
            val stack = player.inventory.getItem(slot)
            if (stack.isEmpty) continue

            var slotSpeed = stack.getDestroySpeed(state)
            if (slotSpeed > 1.0f) {
                val efficiency = EnchantmentLookup.getEnchantmentLevel(stack, Enchantments.EFFICIENCY)
                if (efficiency > 0) {
                    slotSpeed += efficiency * efficiency + 1.0f
                }
            }

            if (slotSpeed > bestSpeed) {
                bestSpeed = slotSpeed
                bestSlot = slot
            }
        }

        val selectedSlot = player.inventory.selectedSlot
        if (bestSlot == -1 || bestSlot == selectedSlot) return

        if (savedHotbarSlot == -1) {
            savedHotbarSlot = selectedSlot
        }
        player.inventory.selectedSlot = bestSlot
        gameMode.ensureHasSentCarriedItem()
    }

    private fun NonNullContext.scheduleToolRestore() {
        if (savedHotbarSlot == -1) return
        restoreAtTick = player.tickCount + if (hold && !manual) holdTicks else 0
    }

    private fun NonNullContext.restoreHotbarSlotIfDue() {
        if (savedHotbarSlot == -1 || task != null || doubleBreakTask != null) return
        if (restoreAtTick >= 0 && player.tickCount < restoreAtTick) return
        restoreHotbarSlot()
    }

    private fun NonNullContext.restoreHotbarSlot() {
        if (savedHotbarSlot == -1) return
        player.inventory.selectedSlot = savedHotbarSlot
        gameMode.ensureHasSentCarriedItem()
        savedHotbarSlot = -1
        restoreAtTick = -1
    }

    private fun purgeRecentBlocks() {
        if (recentBlocks.isEmpty()) return
        val now = System.currentTimeMillis()
        recentBlocks.entries.removeIf { (_, time) -> now - time > 1000L }
    }

    private fun NonNullContext.renderTask() {
        val active = task ?: doubleBreakTask ?: return
        val state = level.getBlockState(active.pos)
        val shape = if (state.isAir) active.shape else state.getShape(level, active.pos)
        val baseBox = if (blockOutline) boxForShape(active.pos, shape) else AABB(active.pos)
        val eased = easing.function.apply(active.progress.coerceIn(0.0f, 1.0f))
        val box = if (boxAnimation && eased > 0.0f) {
            shrinkBox(baseBox, eased)
        } else {
            baseBox
        }

        val sideColor = lerpColor(startSide, endSide, eased).asRenderColor()
        val lineColor = lerpColor(startLine, endLine, eased).asRenderColor()

        if (boxMode == BoxMode.Both || boxMode == BoxMode.Fill) {
            Render3DScheduler.addFilledBox(box, sideColor)
        }
        if (boxMode == BoxMode.Both || boxMode == BoxMode.Outline) {
            Render3DScheduler.addOutlineBox(box, lineColor)
        }
    }

    private fun boxForShape(pos: BlockPos, shape: VoxelShape?): AABB {
        return if (shape == null || shape.isEmpty) {
            AABB(pos)
        } else {
            shape.bounds().move(pos)
        }
    }

    private fun shrinkBox(box: AABB, progress: Float): AABB {
        val center = box.center
        val halfX = box.xsize * 0.5 * progress
        val halfY = box.ysize * 0.5 * progress
        val halfZ = box.zsize * 0.5 * progress
        return AABB(
            center.x - halfX,
            center.y - halfY,
            center.z - halfZ,
            center.x + halfX,
            center.y + halfY,
            center.z + halfZ,
        )
    }

    private fun lerpColor(from: Color, to: Color, progress: Float): Color {
        val t = progress.coerceIn(0.0f, 1.0f)
        fun lerp(a: Int, b: Int): Int = (a + (b - a) * t).toInt()
        return Color(
            lerp(from.red, to.red),
            lerp(from.green, to.green),
            lerp(from.blue, to.blue),
            lerp(from.alpha, to.alpha),
        )
    }

    private fun Color.asRenderColor(): Int {
        return (alpha shl 24) or (red shl 16) or (green shl 8) or blue
    }

    private class MineTask(
        val pos: BlockPos,
        val direction: Direction,
        val priority: Int,
        val shape: VoxelShape?,
        val speedMultiplier: Float? = null,
    ) {
        var progress = 0.0f
        var maxProgressPerTick = 0.0f
        var airTicks = 0
        var postStopTicks = 0
        var startSent = false
        var stopSent = false
    }
}
