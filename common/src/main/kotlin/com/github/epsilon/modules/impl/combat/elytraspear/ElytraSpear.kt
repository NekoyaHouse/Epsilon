package com.github.epsilon.modules.impl.combat.elytraspear

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.AfterSendPositionEvent
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.events.impl.FallFlyingEvent
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.HandleKeybindsEvent
import com.github.epsilon.events.impl.KeyboardInputEvent
import com.github.epsilon.events.impl.LevelUpdateEvent
import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.events.impl.Render3DEvent
import com.github.epsilon.events.impl.RespawnEvent
import com.github.epsilon.events.impl.SendPositionEvent
import com.github.epsilon.events.impl.StartUseItemEvent
import com.github.epsilon.graphics.render3d.Renderer3D
import com.github.epsilon.kernel.client.ChatUtils
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.managers.MultiActionsManager
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.managers.TargetManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.group
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket
import net.minecraft.network.protocol.game.ClientboundExplodePacket
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
import net.minecraft.tags.BlockTags
import net.minecraft.util.Mth
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.AgeableMob
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.NeutralMob
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.animal.fish.AbstractFish
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.Enemy
import net.minecraft.world.entity.monster.piglin.Piglin
import net.minecraft.world.entity.npc.villager.Villager
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.FireworkRocketEntity
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.KineticWeapon
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.awt.Color
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

object ElytraSpear : Module("Elytra Spear", Category.COMBAT) {
    enum class State {
        Takeoff,
        Climb,
        Approach,
        Strike,
        PullOut,
    }

    enum class SpearUseMode {
        Auto,
        Manual,
    }

    enum class SwapMode {
        Silent,
        Legit,
    }

    enum class TargetSorting {
        Distance,
        Crosshair,
        Health,
    }

    private enum class HeldUseAction {
        Firework,
        Elytra,
    }


    private val sgTargets = settingGroup("Targets")
    private val sgPrediction = settingGroup("Prediction")
    private val sgFlight = settingGroup("Flight")
    private val sgAvoidance = settingGroup("Avoidance")
    private val sgRender = settingGroup("Render")

    private val targetRange by doubleSetting("Target Range", 64.0, 8.0..128.0, 1.0)
    private val climbHeight by doubleSetting("Climb Height", 15.0, 6.0..48.0, 1.0)
    private val stagingDistance by doubleSetting("Staging Distance", 18.0, 6.0..36.0, 1.0)
    private val diagonalClimb by boolSetting("Diagonal Climb", true)
    private val climbTimeout by intSetting("Climb Timeout", 25, 0..80, 1)
    private val spearUseMode by enumSetting("Spear Use", SpearUseMode.Auto)
    private val spearStartDistance by doubleSetting("Spear Start Distance", 14.0, 5.0..40.0, 0.5)
    private val swapMode by enumSetting("Swap Mode", SwapMode.Silent)
    private val autoEquipElytra by boolSetting("Auto Equip Elytra", true)
    private val restoreChestOnDisable by boolSetting("Restore Chest", true, { autoEquipElytra })
    private val antiCrash by boolSetting("Anti Crash", true)
    private val debug by boolSetting("Debug", false)

    private val targetSorting by enumSetting("Sorting", TargetSorting.Distance).group(sgTargets)
    private val targetPlayers by boolSetting("Players", true).group(sgTargets)
    private val targetNakeds by boolSetting("Nakeds", true, { targetPlayers }).group(sgTargets)
    private val targetHostiles by boolSetting("Hostiles", false).group(sgTargets)
    private val targetAnimals by boolSetting("Animals", false).group(sgTargets)
    private val targetNeutrals by boolSetting("Neutrals", false).group(sgTargets)

    private val predictionMode by enumSetting("Prediction Mode", SpearTargetPredictor.Mode.Physics).group(sgPrediction)
    private val predictionTicks by intSetting("Prediction Ticks", 4, 0..12, 1).group(sgPrediction)
    private val predictionHistory by intSetting(
        "Prediction History",
        5,
        2..20,
        1,
        { predictionMode != SpearTargetPredictor.Mode.Physics && predictionMode != SpearTargetPredictor.Mode.None },
    ).group(sgPrediction)
    private val predictPearlLanding by boolSetting("Predict Pearl Landing", true).group(sgPrediction)

    private val rocketDelay by intSetting("Rocket Delay", 15, 5..40, 1).group(sgFlight)
    private val smartFireworkDelay by boolSetting("Smart Firework Delay", true).group(sgFlight)
    private val diveFirework by boolSetting("Dive Firework", true).group(sgFlight)
    private val pullOutFirework by boolSetting("Pull Out Firework", true).group(sgFlight)
    private val glideAngle by enumSetting("Glide Angle", ElytraSpearFlightBoost.GlideAngle.SlidingV3).group(sgFlight)
    private val faster by boolSetting("Faster", false).group(sgFlight)
    private val extremeSpeed by boolSetting("Extreme Speed", false, { faster }).group(sgFlight)
    private val newGrim by boolSetting(
        "New Grim",
        false,
        { faster && extremeSpeed },
        onChanged = { if (isEnabled) resetNewGrim() },
    ).group(sgFlight)
    private val extremeMaxSpeed by doubleSetting(
        "Extreme Max Speed",
        1.2,
        0.1..1.65,
        0.05,
        { faster && extremeSpeed && !newGrim },
    ).group(sgFlight)
    private val rotationSpeed by doubleSetting("Rotation Speed", 110.0, 20.0..180.0, 5.0).group(sgFlight)

    private val obstacleAvoidance by boolSetting("Obstacle Avoidance", true).group(sgAvoidance)
    private val asyncPathfinding by boolSetting("Async Pathfinding", true, { obstacleAvoidance }).group(sgAvoidance)
    private val coveredTargetApproach by boolSetting("Covered Target Approach", true, { obstacleAvoidance }).group(sgAvoidance)
    private val obstacleLookahead by doubleSetting("Obstacle Lookahead", 10.0, 3.0..20.0, 0.5, { obstacleAvoidance }).group(sgAvoidance)
    private val obstacleClearance by doubleSetting("Obstacle Clearance", 1.5, 0.5..5.0, 0.25, { obstacleAvoidance }).group(sgAvoidance)
    private val pathNodeSpacing by doubleSetting(
        "Path Node Spacing",
        0.5,
        0.25..1.0,
        0.05,
        { obstacleAvoidance && asyncPathfinding },
    ).group(sgAvoidance)
    private val pathMaxNodes by intSetting(
        "Path Max Nodes",
        8000,
        1000..25000,
        500,
        { obstacleAvoidance && asyncPathfinding },
    ).group(sgAvoidance)

    private val renderFlight by boolSetting("Render", true).group(sgRender)
    private val renderRoute by boolSetting("Render Route", true, { renderFlight }).group(sgRender)
    private val renderSimulation by boolSetting("Render Simulation", true, { renderFlight }).group(sgRender)
    private val renderPoints by boolSetting("Render Points", true, { renderFlight }).group(sgRender)
    private val renderPredictedTarget by boolSetting("Render Predicted Target", true, { renderFlight }).group(sgRender)
    private val routeColor by colorSetting("Route Color", Color(55, 205, 255, 220), visible = { renderFlight && renderRoute }).group(sgRender)
    private val simulationColor by colorSetting("Simulation Color", Color(255, 170, 55, 230), visible = { renderFlight && renderSimulation }).group(sgRender)
    private val waypointColor by colorSetting("Waypoint Color", Color(90, 255, 125, 230), visible = { renderFlight && renderPoints }).group(sgRender)
    private val predictedTargetColor by colorSetting("Predicted Target Color", Color(255, 80, 80, 210), visible = { renderFlight && renderPredictedTarget }).group(sgRender)

    private val predictor = SpearTargetPredictor()
    private val pathfinder = ElytraSpearPathfinder()
    private val equipment = SpearEquipmentHelper { prepareInventoryClick() }
    private val newGrimTracker = ElytraSpearFlightBoost.NewGrimTracker()

    private val kineticHitSignal = AtomicBoolean(false)
    private val newGrimInvalidated = AtomicBoolean(false)

    var currentState: State = State.Takeoff
        private set
    var currentTarget: LivingEntity? = null
        private set
    var totalHitsConfirmed: Int = 0
        private set

    private var aimPoint: Vec3? = null
    private var desiredRotation: Rotation? = null
    private var pathRotationActive = false
    private var pathYaw = 0.0f
    private var pathPitch = 0.0f

    private var jumpOverride: Boolean? = null
    private var multiActionRequestedThisTick = false

    private var rocketTicks = 0
    private var flightBoostTicks = 0
    private var takeoffAirTicks = 0
    private var climbTicks = 0
    private var approachTicks = 0
    private var strikeTicks = 0
    private var pullOutTicks = 0
    private var pullOutYaw = 0.0f
    private var diveFireworkUsed = false

    // 长矛蓄力与命中状态
    private var spearUseStarted = false
    private var pendingSpearSlot = -1
    private var pendingSpearUse = false
    private var spearReleaseCooldown = 0
    private var minStrikeDistance = Double.POSITIVE_INFINITY
    private var lastTargetHurtTime = 0
    private var activePrepDistance = 14.0

    // 快捷栏延迟动作队列（紧贴 SendPositionEvent 前执行，Post-Tick 切回）
    private var pendingHotbarAction: HeldUseAction? = null
    private var pendingHotbarSlot = -1
    private var pendingSwapBackSlot = -1
    private var pendingSwapBackFromSlot = -1

    // Faster / NewGrim 加速状态
    private var fasterFireworkGraceTicks = 0
    private var fasterLastPosition: Vec3? = null
    private var fasterMotionOverride: Vec3? = null
    private var newGrimFrameOpen = false
    private var newGrimPositionSent = false
    private var newGrimFrameWorld: Any? = null
    private var newGrimSentPosition: Vec3? = null
    private var newGrimWireYaw = Float.NaN
    private var newGrimWirePitch = Float.NaN

    // 避障与攻击通道缓存
    private var avoidancePoint: Vec3? = null
    private var avoidanceDestination: Vec3? = null
    private var avoidanceTicks = 0
    private var approachOffset: Vec3? = null
    private var approachColumn: BlockPos? = null
    private var approachTargetId = -1

    // 渲染缓存
    private var renderedRoute: List<Vec3> = emptyList()
    private var renderedSimulation: List<Vec3> = emptyList()
    private var renderedPredictedBox: AABB? = null

    private var lastDebugState: State? = null
    private var lastDebugTargetId = Int.MIN_VALUE

    init {
        onEnable {
            resetAll(State.Takeoff)
            totalHitsConfirmed = 0
            lastDebugState = null
            lastDebugTargetId = Int.MIN_VALUE
            debugLog("Enabled")
        }

        onDisable {
            debugLog("Disabled at state=%s hits=%d", currentState, totalHitsConfirmed)
            runSafe {
                releaseSpearUse()
                forcePendingSwapBack()
                if (restoreChestOnDisable) {
                    equipment.restoreBackpackChestIfNeeded()
                }
            }
            resetAll(State.Takeoff)
            releaseMultiActions()
        }

        handler<GameLeftEvent>(alwaysListening = true) {
            clearWorld()
        }

        handler<LevelUpdateEvent>(alwaysListening = true) {
            clearWorld()
        }

        handler<RespawnEvent>(alwaysListening = true) {
            clearWorld()
        }

        // Netty 线程：接收服务端长矛动能命中回执（EntityEvent 2）以及 NewGrim 失效包
        handler<PacketEvent.Receive>(EventPriority.LOWEST) { event ->
            if (event.isCancelled) return@handler
            val player = mc.player ?: return@handler
            val packet = event.packet
            if (packet is ClientboundEntityEventPacket) {
                if (packet.entityId == player.id && packet.eventId == 2.toByte()) {
                    kineticHitSignal.set(true)
                }
            }
            if (isNewGrimEnabled()) {
                if (packet is ClientboundPlayerPositionPacket ||
                    packet is ClientboundExplodePacket ||
                    (packet is ClientboundSetEntityMotionPacket && packet.id == player.id)
                ) {
                    newGrimInvalidated.set(true)
                }
            }
        }

        // 记录发往服务端的真实位移/视角包，供 NewGrim 冻结起速使用
        handler<PacketEvent.Send>(EventPriority.LOWEST) { event ->
            if (event.isCancelled || !isNewGrimEnabled()) return@handler
            val player = mc.player ?: return@handler
            val move = event.packet as? ServerboundMovePlayerPacket ?: return@handler
            val last = RotationManager.getLastRotation()
            val baseYaw = if (newGrimWireYaw.isFinite()) newGrimWireYaw else last.yaw
            val basePitch = if (newGrimWirePitch.isFinite()) newGrimWirePitch else last.pitch
            newGrimWireYaw = move.getYRot(baseYaw)
            newGrimWirePitch = move.getXRot(basePitch)
            if (newGrimFrameOpen && move.hasPosition()) {
                newGrimPositionSent = true
                newGrimSentPosition = Vec3(
                    move.getX(player.x),
                    move.getY(player.y),
                    move.getZ(player.z),
                )
            }
        }

        // 防止原版 handleKeybinds 在玩家未物理按住右键时释放自动蓄力的长矛
        safeEventHandler<HandleKeybindsEvent>(EventPriority.HIGH) { event ->
            if (isOwningAutoSpearCharge() || pendingHotbarAction != null) {
                event.cancel()
            }
        }

        // 当本模块排队了快捷栏动作时拦截原版右键使用，避免同 tick 乱序（PacketOrderE）
        safeEventHandler<StartUseItemEvent>(EventPriority.HIGH) { event ->
            if (pendingHotbarAction != null || pendingSpearSlot >= 0 || pendingSpearUse) {
                event.cancel()
            }
        }

        // 起飞阶段通过原版按键输入产生合法跳跃边沿，驱动 LocalPlayer 自动发 START_FALL_FLYING
        handler<KeyboardInputEvent>(EventPriority.HIGH) { event ->
            jumpOverride?.let { event.jump = it }
        }

        // 将 Faster / NewGrim 加速向量注入到原版 updateFallFlyingMovement 返回值
        handler<FallFlyingEvent.Movement>(EventPriority.HIGH) { event ->
            val override = consumeFasterMotionOverride() ?: return@handler
            event.movement = override
        }

        // 主决策循环（在 RotationManager 的 -1000 fallback 之前运行）
        safeEventHandler<PlayerTickEvent.Pre>(EventPriority.HIGH) { event ->
            jumpOverride = null
            multiActionRequestedThisTick = false
            fasterMotionOverride = null
            try {
                if (event.isCancelled) return@safeEventHandler
                if (newGrimInvalidated.getAndSet(false)) resetNewGrim()
                predictor.tickClock()

                if (!player.isAlive || player.isDeadOrDying || player.isSpectator) {
                    releaseSpearUse()
                    resetAll(State.Takeoff)
                    return@safeEventHandler
                }
                if (mc.gui.screen() != null || player.isPassenger || player.abilities.flying) {
                    releaseSpearUse()
                    return@safeEventHandler
                }

                val previousFasterMotion = samplePreviousFasterMotion()

                if (rocketTicks > 0) rocketTicks--
                if (flightBoostTicks > 0) flightBoostTicks--
                if (avoidanceTicks > 0) avoidanceTicks--
                tickFasterFireworkState()
                if (!obstacleAvoidance || !asyncPathfinding) pathfinder.clear()
                pathfinder.tickCooldown()
                pathRotationActive = false
                renderedRoute = emptyList()
                renderedSimulation = emptyList()

                if (lastDebugState != currentState) {
                    debugLog("State -> %s (pos=%.1f,%.1f,%.1f speed=%.2f)", currentState, player.x, player.y, player.z, player.deltaMovement.length())
                    lastDebugState = currentState
                }

                updateTarget()
                val target = currentTarget
                if (target == null) {
                    renderedPredictedBox = null
                    aimPoint = null
                    desiredRotation = null
                    if (lastDebugTargetId != -1) {
                        debugLog("No valid target")
                        lastDebugTargetId = -1
                    }
                    releaseSpearUse()
                    if (currentState == State.PullOut && player.isFallFlying) {
                        tickPullOut(null)
                        applyRotation()
                    } else {
                        currentState = if (player.isFallFlying) State.Climb else State.Takeoff
                    }
                    return@safeEventHandler
                }

                // 末影珍珠落点重定向
                val pearlRedirect = predictor.updatePearlRedirect(
                    target = target,
                    enabled = predictPearlLanding,
                    eligibleFlight = (currentState == State.Climb || currentState == State.Approach) &&
                        player.isFallFlying && equipment.isWearingUsableElytra(),
                    estimatedArrivalTicks = estimateArrivalTicks(target),
                )
                if (pearlRedirect != null) {
                    onPearlRedirect(pearlRedirect)
                }

                predictor.updateMotion(target)
                renderedPredictedBox = predictedBox(target)

                climbTicks = if (currentState == State.Climb) climbTicks + 1 else 0
                when (currentState) {
                    State.Takeoff -> tickTakeoff(target)
                    State.Climb -> tickClimb(target)
                    State.Approach -> tickApproach(target)
                    State.Strike -> tickStrike(target)
                    State.PullOut -> tickPullOut(target)
                }

                applyRotation()
                applyFasterAcceleration(previousFasterMotion)
            } finally {
                if (!multiActionRequestedThisTick) {
                    releaseMultiActions()
                }
            }
        }

        // 紧贴发位置包前执行快捷栏切换与右键使用，保证服务端同 tick 顺序一致
        safeEventHandler<SendPositionEvent>(EventPriority.HIGH) {
            if (isNewGrimEnabled()) {
                newGrimFrameOpen = true
                newGrimPositionSent = false
                newGrimFrameWorld = level
                newGrimSentPosition = null
            }

            if (spearReleaseCooldown > 0) {
                spearReleaseCooldown--
                return@safeEventHandler
            }

            // 1. 待执行的长矛切槽与右键蓄力
            if (pendingSpearSlot >= 0 || pendingSpearUse) {
                if (pendingSpearSlot >= 0) {
                    val previous = player.inventory.selectedSlot
                    if (previous != pendingSpearSlot) {
                        player.inventory.selectedSlot = pendingSpearSlot
                        if (swapMode == SwapMode.Silent && pendingSpearUse) {
                            pendingSwapBackSlot = previous
                            pendingSwapBackFromSlot = pendingSpearSlot
                        }
                    }
                    debugLog("Spear slot selected: slot=%d prev=%d mode=%s", pendingSpearSlot, previous, swapMode)
                    pendingSpearSlot = -1
                }
                if (pendingSpearUse &&
                    spearUseMode == SpearUseMode.Auto &&
                    equipment.isKineticSpear(player.mainHandItem) &&
                    !player.isUsingItem
                ) {
                    val result = gameMode.useItem(player, InteractionHand.MAIN_HAND)
                    if (result is InteractionResult.Success) {
                        spearUseStarted = true
                        debugLog("Spear charge started (dist=%.2f speed=%.2f)",
                            currentTarget?.let { playerPoseEyePosition().distanceTo(it.boundingBox.center) } ?: -1.0,
                            player.deltaMovement.length())
                    }
                }
                pendingSpearUse = false
                return@safeEventHandler
            }

            // 2. 待执行的烟花 / 鞘翅快捷栏动作
            val action = pendingHotbarAction ?: return@safeEventHandler
            val slot = pendingHotbarSlot
            pendingHotbarAction = null
            pendingHotbarSlot = -1
            if (slot !in 0 until Inventory.SELECTION_SIZE) return@safeEventHandler

            if (player.isUsingItem) {
                // 避免释放与切换同 tick 冲突，先释放，下 tick 补执行
                releaseSpearUse()
                pendingHotbarAction = action
                pendingHotbarSlot = slot
                return@safeEventHandler
            }

            val previous = player.inventory.selectedSlot
            if (previous != slot) {
                player.inventory.selectedSlot = slot
            }
            performHeldUse(InteractionHand.MAIN_HAND, action, slot)
            if (previous != slot && swapMode == SwapMode.Silent) {
                pendingSwapBackSlot = previous
                pendingSwapBackFromSlot = slot
            }
        }

        // 发包后：NewGrim 捕获当前附着烟花并冻结下一 tick 起始速度
        safeEventHandler<AfterSendPositionEvent>(EventPriority.HIGHEST) {
            if (!isNewGrimEnabled()) return@safeEventHandler
            val sent = newGrimFrameOpen && newGrimPositionSent
            newGrimFrameOpen = false
            if (newGrimInvalidated.get() || newGrimFrameWorld !== level ||
                !player.isFallFlying || player.isInWater || player.isInLava
            ) {
                newGrimTracker.reset()
                return@safeEventHandler
            }
            if (!sent) return@safeEventHandler
            val sentPos = newGrimSentPosition
            if (sentPos == null || sentPos.distanceToSqr(player.position()) > 1.0E-10) {
                newGrimTracker.reset()
                return@safeEventHandler
            }
            var rockets = 0
            for (entity in level.entitiesForRendering()) {
                if (entity is FireworkRocketEntity && !entity.isRemoved &&
                    entity.tickCount > 0 && entity.attachedToEntity === player
                ) {
                    rockets++
                }
            }
            newGrimTracker.capture(level, player.tickCount, player.deltaMovement, newGrimWireYaw, newGrimWirePitch, rockets)
        }

        // Tick 末尾：安全切回 Silent 模式的原快捷栏槽位（仅在未蓄力物品时）
        safeEventHandler<ClientTickEvent.Post> {
            processPendingSwapBack()
        }

        // 3D 路径/轨迹/目标预测渲染
        handler<Render3DEvent> { event ->
            if (!renderFlight || mc.player == null || mc.level == null) return@handler
            val renderer = event.renderer
            if (renderRoute) renderPolyline(renderer, renderedRoute, routeColor)
            if (renderSimulation) renderPolyline(renderer, renderedSimulation, simulationColor)
            if (renderPoints) {
                aimPoint?.let { renderPoint(renderer, it, 0.14, waypointColor) }
                avoidancePoint?.let { renderPoint(renderer, it, 0.11, Color(255, 85, 200, 220)) }
            }
            if (renderPredictedTarget) {
                renderedPredictedBox?.let { box ->
                    val fill = Color(predictedTargetColor.red, predictedTargetColor.green, predictedTargetColor.blue, min(predictedTargetColor.alpha, 45))
                    renderer.box(box, fill, predictedTargetColor, 1.5f)
                }
            }
        }
    }

    override fun getInfo(): String? {
        val t = currentTarget ?: return currentState.name
        return runSafe {
            String.format(Locale.ROOT, "%s | %s | %.1f", t.name.string, currentState.name, player.distanceTo(t))
        } ?: "${t.name.string} | ${currentState.name}"
    }

    fun isOwningAutoSpearCharge(): Boolean {
        val player = mc.player ?: return false
        return isEnabled &&
            spearUseMode == SpearUseMode.Auto &&
            (currentState == State.Strike || pendingSpearUse || (spearUseStarted && player.isUsingItem && equipment.isKineticSpear(player.useItem)))
    }

    // ==================== 状态机实现 ====================

    private fun NonNullContext.tickTakeoff(target: LivingEntity) {
        releaseSpearUse()
        aimPoint = target.position().add(0.0, climbHeight, 0.0)

        if (!ensureElytraEquipped()) return

        if (player.isFallFlying) {
            takeoffAirTicks = 0
            currentState = State.Climb
            climbTicks = 0
            return
        }

        if (player.onGround()) {
            takeoffAirTicks = 0
            jumpOverride = true
            return
        }

        takeoffAirTicks++
        // 在跳跃接近顶点（滞空 >= 3 tick 且垂直速度下降）时产生合法跳跃上升沿，避免贴地开翅立刻触地反弹
        if (takeoffAirTicks >= 3 && player.deltaMovement.y < 0.08) {
            val jumpHeld = player.input.keyPresses.jump() || player.lastSentInput.jump()
            jumpOverride = !jumpHeld
        }
    }

    private fun NonNullContext.tickClimb(target: LivingEntity) {
        releaseSpearUse()
        if (!player.isFallFlying) {
            currentState = State.Takeoff
            return
        }

        val predicted = predictedTargetPos(target)
        val targetBox = predictedBox(target)
        val heightAbove = player.y - predicted.y
        val horizontalDist = horizontalDistanceTo(predicted)

        // 计算理想爬升/拉距点：
        // - 目标头顶有遮挡（屋顶）时改为低空侧翼拉距（约 +2.2 格高、水平拉开 16~20 格），以便水平高速掠入屋檐下方穿刺
        // - 否则与目标保持 stagingDistance 水平距离 + climbHeight 高度，形成 35°~45° 高速下滑角
        val terrainRise = nearbyTerrainRise(targetBox)
        val airborneTarget = isTrulyAirborne(target)
        val coveredTarget = obstacleAvoidance && coveredTargetApproach && hasTargetCover(targetBox)
        val needsHorizontalStandoff = (terrainRise <= 0.75 && !airborneTarget) || coveredTarget
        val stagingGoal = if (coveredTarget) {
            computeCoveredStagingPoint(predicted)
        } else {
            computeClimbStagingPoint(predicted, needsHorizontalStandoff)
        }
        var desiredAim = stagingGoal
        var usingDiagonal = false

        if (diagonalClimb && !coveredTarget) {
            val eye = playerPoseEyePosition()
            val vGap = desiredAim.y - eye.y
            if (vGap > 2.0) {
                val verticalProbe = Vec3(eye.x, desiredAim.y, eye.z)
                val overhead = findPathObstacle(verticalProbe, min(vGap, flightLookaheadDistance()))
                if (overhead != null) {
                    desiredAim = getAvoidancePoint(desiredAim, overhead)
                    usingDiagonal = true
                }
            }
        }
        aimPoint = desiredAim

        // 检查是否达到切入俯冲条件（在跟随寻路前检查，防止寻路滞留在 Climb）
        val timedOut = climbTimeout > 0 && heightAbove > 4.0 && climbTicks > climbTimeout + climbHeight.toInt()
        // 对地面目标保证足够水平拉距，使俯冲角保持在 ~35°~45°，既高速又能给命中后的拉起留足离地净空
        val minStandoff = if (needsHorizontalStandoff) max(11.0, min(stagingDistance * 0.78, heightAbove * 0.95)) else 0.0
        val maxApproachHor = max(28.0, stagingDistance * 2.2)
        val airborneTargetReady = airborneTarget && heightAbove >= -2.0 && horizontalDist in 10.0..maxApproachHor && player.deltaMovement.length() >= 1.15
        val coveredReady = coveredTarget &&
            heightAbove in 0.8..5.0 &&
            horizontalDist in 12.0..maxApproachHor &&
            attackRayClear(playerPoseEyePosition(), selectCoreAimPoint(playerPoseEyePosition(), targetBox))
        val climbComplete = !predictor.awaitingPearlTeleport && (
            if (coveredTarget) {
                coveredReady || (climbTimeout > 0 && climbTicks > climbTimeout + 20 && horizontalDist in 10.0..maxApproachHor)
            } else {
                (heightAbove >= climbHeight - 2.0 || timedOut || airborneTargetReady) &&
                    horizontalDist <= maxApproachHor &&
                    (horizontalDist >= minStandoff || timedOut || !needsHorizontalStandoff)
            }
        )

        if (climbComplete) {
            if (timedOut && heightAbove < climbHeight - 2.0) {
                debugLog("Climb timeout at height=%.2f hor=%.2f; entering Approach", heightAbove, horizontalDist)
            }
            enterApproach(target)
            return
        }

        if (obstacleAvoidance) {
            val obstacle = findFlightObstacle(desiredAim, flightLookaheadDistance())
            if (asyncPathfinding && (obstacle != null || pathfinder.isActive) &&
                applyPathGuidance(desiredAim, target, ElytraSpearPathfinder.Phase.Climb)
            ) {
                return
            }
            if (obstacle != null) {
                aimPoint = getAvoidancePoint(desiredAim, obstacle)
                if (rocketTicks == 0 && player.deltaMovement.length() < 1.15) useFirework()
                return
            }
        }
        if (!usingDiagonal) clearAvoidancePoint()

        val speed = player.deltaMovement.length()
        val vGap = desiredAim.y - player.eyeY
        if (rocketTicks == 0 && (speed < 1.15 || shouldBoostClimb(vGap, horizontalDist) || (coveredTarget && speed < 1.35))) {
            useFirework()
        }
    }

    private fun NonNullContext.tickApproach(target: LivingEntity) {
        approachTicks++
        if (!player.isFallFlying) {
            currentState = State.Takeoff
            return
        }

        val targetBox = predictedBox(target)
        val coveredTarget = obstacleAvoidance && coveredTargetApproach && hasTargetCover(targetBox)
        val eye = playerPoseEyePosition()
        val targetCore = selectCoreAimPoint(eye, targetBox)
        val desiredAim = if (coveredTarget && attackRayClear(eye, targetCore)) {
            targetCore
        } else {
            selectStrikeAim(target, targetBox)
        }
        aimPoint = desiredAim
        val distance = eye.distanceTo(targetCore)

        // 先确定可用的动能长矛，计算动态起手蓄力距离
        val spear = equipment.findBestHotbarSpear()
        if (spear == null) {
            debugLog("No kinetic spear found in hotbar; staying in Climb")
            currentState = State.Climb
            return
        }
        activePrepDistance = computeSpearPrepDistance(spear, target, targetCore)

        var obstacle = if (obstacleAvoidance) findFlightObstacle(desiredAim, flightLookaheadDistance()) else null
        if (obstacleAvoidance && asyncPathfinding && distance <= activePrepDistance + 4.0 &&
            findPathObstacle(desiredAim, eye.distanceTo(desiredAim)) == null
        ) {
            pathfinder.clear()
            obstacle = null
            clearAvoidancePoint()
        }

        // 在进入长矛蓄力窗口前提前补一次俯冲/水平突袭烟花，把相对速度拉满到 30~45 b/s
        val directCoreClear = attackRayClear(eye, targetCore)
        if (diveFirework && !diveFireworkUsed && approachTicks > 1 &&
            (distance > activePrepDistance + 2.5 || (coveredTarget && player.deltaMovement.length() < 1.35)) &&
            player.deltaMovement.length() < 1.55 &&
            rocketTicks == 0
        ) {
            if (useFirework()) {
                diveFireworkUsed = true
                debugLog("Dive firework queued at dist=%.2f speed=%.2f", distance, player.deltaMovement.length())
            }
        }

        // 若目标头顶有遮挡且当前仍高于屋顶平面导致无法直视目标核心，继续绕行降高至侧翼入口，绝不穿顶进入 Strike
        if (coveredTarget && !directCoreClear && player.y > targetBox.maxY + 2.5) {
            val lowEntry = computeCoveredEntryPoint(eye, targetBox)
            aimPoint = lowEntry
            if (obstacleAvoidance) {
                val entryObs = findFlightObstacle(lowEntry, flightLookaheadDistance())
                if (asyncPathfinding && (entryObs != null || pathfinder.isActive) &&
                    applyPathGuidance(lowEntry, target, ElytraSpearPathfinder.Phase.Approach)
                ) {
                    return
                }
                if (entryObs != null) {
                    aimPoint = getAvoidancePoint(lowEntry, entryObs)
                    return
                }
            }
            if (rocketTicks == 0 && player.deltaMovement.length() < 1.2) useFirework()
            return
        }

        // 障碍物绕行
        if (obstacleAvoidance && (distance > activePrepDistance || !directCoreClear)) {
            if (asyncPathfinding && (obstacle != null || pathfinder.isActive) &&
                applyPathGuidance(desiredAim, target, ElytraSpearPathfinder.Phase.Approach)
            ) {
                return
            }
            if (obstacle != null) {
                aimPoint = getAvoidancePoint(desiredAim, obstacle)
                return
            }
        }
        clearAvoidancePoint()

        // 接近至蓄力准备距离且到目标真实核心的射线通畅：转入 Strike 蓄力突刺
        if (distance <= activePrepDistance && directCoreClear) {
            enterStrike(target, spear)
            return
        }

        // 若已经跌落到目标下方且距离很远，拉起重新爬升
        if (player.y < navigationTargetY(target) - 2.5 || distance > targetRange * 1.35) {
            enterPullOut(target, "approach-undershoot")
        }
    }

    private fun NonNullContext.tickStrike(target: LivingEntity) {
        strikeTicks++
        if (!player.isFallFlying) {
            releaseSpearUse()
            currentState = State.Takeoff
            return
        }

        val spear = equipment.findBestHotbarSpear()
        if (spear == null) {
            releaseSpearUse()
            enterPullOut(target, "no-spear")
            return
        }

        // 蓄力突刺阶段严格瞄准按到达时间动态缩放的预测目标中心（上胸），最大化 look.dot(velocity) 与命中率
        val eye = playerPoseEyePosition()
        val targetBox = strikePredictedBox(target, eye)
        val strikeTargetPoint = selectCoreAimPoint(eye, targetBox)
        aimPoint = strikeTargetPoint
        pathfinder.clear()
        clearAvoidancePoint()

        val distance = eye.distanceTo(strikeTargetPoint)
        minStrikeDistance = min(minStrikeDistance, distance)

        val attackRange = player.getAttackRangeWith(spear.stack)
        val minReach = attackRange.effectiveMinRange(player).toDouble()
        val maxReach = attackRange.effectiveMaxRange(player).toDouble() + attackRange.hitboxMargin()
        val kinetic = spear.kinetic

        // 检测命中确认（优先服务端 EntityEvent 2，次选目标 hurtTime 跳变）
        val hitPacket = kineticHitSignal.getAndSet(false)
        val chargeReady = player.isUsingItem &&
            equipment.isKineticSpear(player.useItem) &&
            player.ticksUsingItem >= kinetic.delayTicks
        val hurtSpike = chargeReady &&
            target.hurtTime > lastTargetHurtTime &&
            target.hurtTime >= 8 &&
            distance <= maxReach + player.deltaMovement.length() + 3.0
        lastTargetHurtTime = target.hurtTime

        if (hitPacket || hurtSpike) {
            totalHitsConfirmed++
            val approxSpeed = player.lookAngle.dot(KineticWeapon.getMotion(player))
            debugLog("Spear HIT #%d! (packet=%s hurtSpike=%s dist=%.2f projSpeed=%.1f b/s)",
                totalHitsConfirmed, hitPacket, hurtSpike, distance, approxSpeed)
            releaseSpearUse()
            enterPullOut(target, "hit-confirmed")
            return
        }

        // 防撞地 / 防撞墙保护：结合地面净空制动高度，避免高速俯冲砸地
        val vel = player.deltaMovement
        val toTarget = strikeTargetPoint.subtract(eye)
        val passedTarget = (distance > minStrikeDistance + 1.6 && minStrikeDistance < maxReach + 1.5) ||
            (toTarget.dot(vel) < -0.15 && distance < maxReach + 3.0)
        val tooClosePastMinReach = distance < max(1.9, minReach - 0.05) && strikeTicks > 2
        val ticksToCharge = if (player.isUsingItem && equipment.isKineticSpear(player.useItem)) {
            (kinetic.delayTicks - player.ticksUsingItem).coerceAtLeast(0)
        } else {
            kinetic.delayTicks
        }
        val floorClearance = groundClearanceBelow(player.position(), 8.0)
        val steepFloorDanger = antiCrash && vel.y < -0.55 && floorClearance < (abs(vel.y) * 2.5 + 1.1)
        val imminent2 = antiCrash && isCrashImminent(2)
        val imminent3 = antiCrash && isCrashImminent(3)
        val aboutToHit = ticksToCharge <= 1 && distance <= maxReach + vel.length() * 1.6 && distance >= minReach - 0.15
        val crashSoon = imminent2 || steepFloorDanger || (imminent3 && !aboutToHit && (vel.y < -0.8 || distance > maxReach + vel.length() * 1.8))

        if (passedTarget || tooClosePastMinReach || crashSoon) {
            debugLog("Strike pull-out: passed=%s tooClose=%s crash=%s floor=%.2f vy=%.2f dist=%.2f minDist=%.2f useTicks=%d/%d",
                passedTarget, tooClosePastMinReach, crashSoon, floorClearance, vel.y, distance, minStrikeDistance,
                player.ticksUsingItem, kinetic.delayTicks)
            releaseSpearUse()
            enterPullOut(target, if (crashSoon) "anti-crash" else "pass-complete")
            return
        }

        // 若超时或远离目标，退出突刺
        val maxHold = kinetic.delayTicks + 45
        if (strikeTicks > maxHold || distance > activePrepDistance + 8.0 || player.y < navigationTargetY(target) - 2.0) {
            debugLog("Strike timeout: ticks=%d dist=%.2f", strikeTicks, distance)
            releaseSpearUse()
            enterPullOut(target, "strike-timeout")
            return
        }

        // 确保手持长矛并处于蓄力状态
        if (!equipment.isKineticSpear(player.mainHandItem)) {
            if (pendingSpearSlot < 0) {
                pendingSpearSlot = spear.slot
                if (spearUseMode == SpearUseMode.Auto) pendingSpearUse = true
            }
        } else if (!player.isUsingItem && spearUseMode == SpearUseMode.Auto && !pendingSpearUse && spearReleaseCooldown <= 0) {
            pendingSpearUse = true
        }
    }

    private fun NonNullContext.tickPullOut(target: LivingEntity?) {
        releaseSpearUse()
        pullOutTicks++

        if (!player.isFallFlying) {
            currentState = State.Takeoff
            return
        }

        // 沿脱离偏航角抬升脱离地面与障碍物；若仍在快速下坠则大仰角急拉止跌
        val eye = playerPoseEyePosition()
        val vel = player.deltaMovement
        val flarePitch = if (vel.y < -0.35) -62.0f else -42.0f
        val pullDir = Vec3.directionFromRotation(flarePitch, pullOutYaw)
        var pullAim = eye.add(pullDir.scale(14.0))

        if (obstacleAvoidance) {
            val obstacle = findFlightObstacle(pullAim, min(obstacleLookahead, 10.0))
            if (obstacle != null) {
                pullAim = getAvoidancePoint(pullAim, obstacle)
            }
        }
        aimPoint = pullAim

        val emergencyFlare = vel.y < -0.35 && !hasAttachedFirework()
        if (pullOutFirework && (rocketTicks == 0 || (emergencyFlare && rocketTicks <= 8)) &&
            (vel.length() < 1.25 || vel.y < 0.12)
        ) {
            if (emergencyFlare) rocketTicks = 0
            useFirework()
        }

        val safeHeight = target == null || player.y >= target.y + 4.5
        val enoughSeparation = pullOutTicks >= 10 && vel.y > 0.05 && safeHeight
        if (enoughSeparation || pullOutTicks >= 24) {
            if (target == null) {
                currentState = State.Climb
            } else {
                currentState = State.Climb
                climbTicks = 0
                debugLog("PullOut complete (ticks=%d y=%.1f vy=%.2f) -> Climb", pullOutTicks, player.y, vel.y)
            }
        }
    }

    // ==================== 状态切换辅助 ====================

    private fun NonNullContext.enterApproach(target: LivingEntity) {
        clearAvoidancePoint()
        approachOffset = null
        approachColumn = null
        pathfinder.clear()
        currentState = State.Approach
        approachTicks = 0
        diveFireworkUsed = false
        aimPoint = selectStrikeAim(target, predictedBox(target))
        debugLog("Entering Approach: dist=%.2f height=%.2f",
            playerPoseEyePosition().distanceTo(aimPoint!!), player.y - target.y)
    }

    private fun NonNullContext.enterStrike(target: LivingEntity, spear: SpearEquipmentHelper.SpearCandidate) {
        currentState = State.Strike
        strikeTicks = 0
        spearUseStarted = false
        minStrikeDistance = Double.POSITIVE_INFINITY
        lastTargetHurtTime = target.hurtTime
        kineticHitSignal.set(false)
        pathfinder.clear()
        clearAvoidancePoint()

        // 排队切矛并立即开始蓄力
        if (player.inventory.selectedSlot != spear.slot) {
            pendingSpearSlot = spear.slot
        }
        if (spearUseMode == SpearUseMode.Auto) {
            pendingSpearUse = true
        }
        debugLog("Entering Strike: slot=%d delay=%d prep=%.2f dist=%.2f",
            spear.slot, spear.kinetic.delayTicks, activePrepDistance,
            playerPoseEyePosition().distanceTo(predictedBox(target).center))
    }

    private fun NonNullContext.enterPullOut(target: LivingEntity, reason: String) {
        releaseSpearUse()
        currentState = State.PullOut
        pullOutTicks = 0
        pathfinder.clear()
        clearAvoidancePoint()
        approachOffset = null
        approachColumn = null

        val vel = player.deltaMovement
        pullOutYaw = if (vel.horizontalDistanceSqr() > 0.04) {
            Mth.wrapDegrees((Math.toDegrees(atan2(vel.z, vel.x)) - 90.0).toFloat())
        } else {
            val away = player.position().subtract(target.position())
            if (away.horizontalDistanceSqr() > 1.0E-4) {
                Mth.wrapDegrees((Math.toDegrees(atan2(away.z, away.x)) - 90.0).toFloat())
            } else {
                RotationManager.getYaw()
            }
        }
        debugLog("Entering PullOut (%s): pullYaw=%.1f y=%.1f", reason, pullOutYaw, player.y)
    }

    private fun NonNullContext.onPearlRedirect(prediction: SpearTargetPredictor.PearlLanding) {
        currentState = State.Climb
        climbTicks = 0
        approachTicks = 0
        diveFireworkUsed = false
        releaseSpearUse()
        clearAvoidancePoint()
        approachOffset = null
        approachColumn = null
        pathfinder.clear()
        aimPoint = prediction.landing.add(0.0, climbHeight, 0.0)
        debugLog("Pearl redirect: pearl=%d ticks=%d landing=(%.1f,%.1f,%.1f)",
            prediction.pearl.id, prediction.ticks, prediction.landing.x, prediction.landing.y, prediction.landing.z)
    }

    // ==================== 旋转控制 ====================

    private fun NonNullContext.applyRotation() {
        val point = aimPoint ?: return
        var rot = if (pathRotationActive) {
            Rotation(pathYaw, pathPitch)
        } else {
            angleTo(playerPoseEyePosition(), point)
        }

        // 爬升/拉起阶段且处于烟花推进中：套用拉升仰角优化（低空侧翼对顶棚目标拉距时不强行大仰角拉高）
        val lowCoveredStaging = currentState == State.Climb && currentTarget?.let {
            obstacleAvoidance && coveredTargetApproach && hasTargetCover(predictedBox(it))
        } == true
        if ((currentState == State.Climb || currentState == State.PullOut) &&
            !lowCoveredStaging &&
            player.isFallFlying &&
            flightBoostTicks > 0 &&
            glideAngle != ElytraSpearFlightBoost.GlideAngle.Direct &&
            !pathRotationActive
        ) {
            val solved = ElytraSpearFlightBoost.calculatePullUpAngles(player, rot.pitch, rot.yaw, glideAngle)
            rot = Rotation(solved.yaw, solved.pitch)
        }

        // 拉起阶段保证仰角向上，防止继续俯冲贴地（Strike 阶段不人为抬角，避免长矛射线从目标头顶掠过脱靶）
        if (currentState == State.PullOut && player.isFallFlying && !pathRotationActive) {
            val maxPullPitch = if (player.deltaMovement.y < -0.25) -58.0f else -28.0f
            rot = Rotation(rot.yaw, rot.pitch.coerceIn(-68.0f, maxPullPitch))
        }

        desiredRotation = rot
        // Strike 与紧急拉起阶段采用高角速度保证精准锁死目标与即时止跌
        val speed = when {
            currentState == State.PullOut && player.deltaMovement.y < -0.25 -> 180.0
            currentState == State.Strike -> max(rotationSpeed, 145.0)
            else -> rotationSpeed
        }
        RotationManager.setRotations(rot, speed, RotationPriority.Highest)
    }

    private fun NonNullContext.ensureElytraEquipped(): Boolean {
        if (equipment.isWearingUsableElytra()) return true
        if (!autoEquipElytra) return false

        val hotbarSlot = equipment.findHotbarElytraSlot()
        if (hotbarSlot >= 0) {
            queueHotbarAction(HeldUseAction.Elytra, hotbarSlot)
            return false
        }
        return equipment.equipBackpackElytra()
    }

    private fun NonNullContext.useFirework(): Boolean {
        if (rocketTicks > 0) return false
        if (currentState == State.Strike || player.isUsingItem || player.onGround()) return false

        val (hand, slot) = equipment.findFirework() ?: return false
        if (hand == InteractionHand.OFF_HAND || slot == player.inventory.selectedSlot) {
            performHeldUse(hand, HeldUseAction.Firework, slot)
            return true
        }
        return queueHotbarAction(HeldUseAction.Firework, slot)
    }

    private fun NonNullContext.hasAttachedFirework(): Boolean =
        level.entitiesForRendering().any { it is FireworkRocketEntity && !it.isRemoved && it.attachedToEntity === player }

    private fun queueHotbarAction(action: HeldUseAction, slot: Int): Boolean {
        if (slot !in 0 until Inventory.SELECTION_SIZE || pendingHotbarAction != null) return false
        pendingHotbarAction = action
        pendingHotbarSlot = slot
        return true
    }

    private fun NonNullContext.performHeldUse(hand: InteractionHand, action: HeldUseAction, slot: Int) {
        val stack = player.getItemInHand(hand)
        if (action == HeldUseAction.Firework) {
            if (!stack.`is`(Items.FIREWORK_ROCKET)) return
            flightBoostTicks = max(flightBoostTicks, equipment.fireworkFlightDurationTicks(stack))
            rocketTicks = max(rocketTicks, equipment.fireworkDelayTicks(stack, rocketDelay, smartFireworkDelay))
            val animation = stack.interactAnimation
            val result = gameMode.useItem(player, hand)
            if (result is InteractionResult.Success && result.swingSource() == InteractionResult.SwingSource.PREDICTED) {
                player.swing(hand, animation, false)
            }
            debugLog("Firework used: hand=%s slot=%d delay=%d state=%s", hand, slot, rocketTicks, currentState)
        } else {
            gameMode.useItem(player, hand)
            debugLog("Elytra equipped via hotbar use: slot=%d", slot)
        }
    }

    private fun NonNullContext.releaseSpearUse() {
        pendingSpearUse = false
        pendingSpearSlot = -1
        if (player.isUsingItem && equipment.isKineticSpear(player.useItem)) {
            gameMode.releaseUsingItem(player)
            spearReleaseCooldown = 1
            debugLog("Spear use released")
        }
        spearUseStarted = false
    }

    private fun NonNullContext.processPendingSwapBack() {
        if (swapMode != SwapMode.Silent || pendingSwapBackSlot < 0) return
        if (player.isUsingItem) return
        if (pendingSwapBackFromSlot >= 0 && player.inventory.selectedSlot != pendingSwapBackFromSlot) {
            pendingSwapBackSlot = -1
            pendingSwapBackFromSlot = -1
            return
        }
        if (Inventory.isHotbarSlot(pendingSwapBackSlot)) {
            player.inventory.selectedSlot = pendingSwapBackSlot
        }
        pendingSwapBackSlot = -1
        pendingSwapBackFromSlot = -1
    }

    private fun NonNullContext.forcePendingSwapBack() {
        if (swapMode != SwapMode.Silent || pendingSwapBackSlot < 0) return
        if (Inventory.isHotbarSlot(pendingSwapBackSlot)) {
            player.inventory.selectedSlot = pendingSwapBackSlot
        }
        pendingSwapBackSlot = -1
        pendingSwapBackFromSlot = -1
    }

    private fun NonNullContext.prepareInventoryClick(): Boolean {
        if (MultiActionsManager.isReadyForAction(player, stopSprinting = true, cancelInput = true)) {
            MultiActionsManager.holdSprintUntilTickEnd(this@ElytraSpear)
            return true
        }
        multiActionRequestedThisTick = true
        MultiActionsManager.requestStopSprinting(this@ElytraSpear)
        MultiActionsManager.requestCancelInput(this@ElytraSpear)
        return false
    }

    private fun releaseMultiActions() {
        MultiActionsManager.releaseStopSprinting(this)
        MultiActionsManager.releaseCancelInput(this)
    }

    private fun isNewGrimEnabled(): Boolean = faster && extremeSpeed && newGrim

    private fun NonNullContext.samplePreviousFasterMotion(): Vec3 {
        val pos = player.position()
        val prev = fasterLastPosition?.let { pos.subtract(it) } ?: player.deltaMovement
        fasterLastPosition = pos
        return if (!ElytraSpearFlightBoost.isFinite(prev) || prev.lengthSqr() > 16.0) {
            player.deltaMovement
        } else {
            prev
        }
    }

    private fun NonNullContext.tickFasterFireworkState() {
        if (!faster || flightBoostTicks <= 0 || !player.isFallFlying) {
            fasterFireworkGraceTicks = 0
            return
        }
        val attached = level.entitiesForRendering().any {
            it is FireworkRocketEntity && !it.isRemoved && it.attachedToEntity === player
        }
        if (attached) fasterFireworkGraceTicks = 3
        else if (fasterFireworkGraceTicks > 0) fasterFireworkGraceTicks--
    }

    private fun NonNullContext.applyFasterAcceleration(previousMotion: Vec3) {
        if (isNewGrimEnabled()) {
            applyNewGrimAcceleration()
            return
        }
        if (!faster || fasterFireworkGraceTicks <= 0 || flightBoostTicks <= 0 ||
            !player.isFallFlying || player.isInWater || player.isInLava ||
            currentState == State.Takeoff || aimPoint == null
        ) return

        val rot = RotationManager.getRotation()
        val prevRot = RotationManager.getLastRotation()
        val desired = Vec3.directionFromRotation(rot.pitch, rot.yaw).normalize().scale(ElytraSpearFlightBoost.MAX_SPEED)
        val constrained = ElytraSpearFlightBoost.constrainFaster(
            player = player,
            desiredMotion = desired,
            previousMotion = previousMotion,
            yaw = rot.yaw,
            pitch = rot.pitch,
            lastYaw = prevRot.yaw,
            lastPitch = prevRot.pitch,
            extreme = extremeSpeed,
            maxLength = extremeMaxSpeed,
        ) ?: return

        fasterMotionOverride = constrained
        player.deltaMovement = constrained
    }

    private fun NonNullContext.applyNewGrimAcceleration() {
        if (newGrimInvalidated.get() || !player.isFallFlying || player.isInWater || player.isInLava ||
            currentState == State.Takeoff || aimPoint == null
        ) return
        val rot = RotationManager.getRotation()
        val motion = newGrimTracker.motion(
            world = level,
            tick = player.tickCount,
            yaw = rot.yaw,
            pitch = rot.pitch,
            gravity = player.gravity,
            slowFalling = player.hasEffect(MobEffects.SLOW_FALLING),
        )
        if (motion != null) {
            fasterMotionOverride = motion
        }
    }

    private fun consumeFasterMotionOverride(): Vec3? {
        if (isNewGrimEnabled() && newGrimInvalidated.get()) {
            fasterMotionOverride = null
            return null
        }
        val override = fasterMotionOverride
        fasterMotionOverride = null
        return if (isEnabled && faster) override else null
    }

    private fun resetNewGrim() {
        newGrimTracker.reset()
        fasterMotionOverride = null
        newGrimFrameOpen = false
        newGrimPositionSent = false
        newGrimFrameWorld = null
        newGrimSentPosition = null
        newGrimWireYaw = Float.NaN
        newGrimWirePitch = Float.NaN
    }

    // ==================== 目标选择与预测辅助 ====================

    private fun NonNullContext.updateTarget() {
        val current = currentTarget
        if (current != null && level.getEntity(current.id) === current && isValidTarget(current, targetRange * 1.35)) {
            return
        }

        val cameraYaw = mc.gameRenderer.mainCamera().yaw()
        val comparator = compareBy<LivingEntity> {
            when (targetSorting) {
                TargetSorting.Distance -> it.distanceTo(player).toDouble()
                TargetSorting.Crosshair -> Mth.degreesDifferenceAbs(cameraYaw, RotationUtils.getRotationsToEntity(it).yaw).toDouble()
                TargetSorting.Health -> (it.health + it.absorptionAmount).toDouble()
            }
        }

        val selected = level.entitiesForRendering()
            .asSequence()
            .filterIsInstance<LivingEntity>()
            .filter { isValidTarget(it, targetRange) }
            .minWithOrNull(comparator)

        currentTarget = selected
        if (selected != null && selected.id != lastDebugTargetId) {
            lastDebugTargetId = selected.id
            debugLog("Target -> %s (dist=%.1f hp=%.1f)", selected.name.string, player.distanceTo(selected), selected.health)
        }
    }

    private fun NonNullContext.isValidTarget(entity: LivingEntity, range: Double): Boolean {
        if (entity === player || entity is ArmorStand) return false
        if (!entity.isAlive || entity.isDeadOrDying || entity.isRemoved || entity.isSpectator || !entity.isAttackable) return false
        if (player.distanceTo(entity) > range) return false
        if (entity is Player) {
            if (!targetPlayers || entity.isCreative) return false
            if (FriendManager.isFriend(entity) || TargetManager.isSameTeam(entity)) return false
            return targetNakeds || ARMOR_SLOTS.any { !entity.getItemBySlot(it).isEmpty }
        }
        if (entity is Villager) return false
        if (targetAnimals && (entity is AgeableMob || entity is AbstractFish)) return true
        if (entity !is NeutralMob && entity !is Piglin) return targetHostiles && entity is Enemy
        return targetNeutrals || (targetHostiles && entity is Enemy)
    }

    private fun NonNullContext.predictedTargetPos(target: LivingEntity): Vec3 =
        predictor.predictedPosition(target, predictionMode, predictionTicks, predictionHistory)

    private fun NonNullContext.predictedBox(target: LivingEntity): AABB =
        predictor.predictedBox(target, predictionMode, predictionTicks, predictionHistory)

    private fun NonNullContext.strikePredictedBox(target: LivingEntity, eye: Vec3): AABB {
        predictor.pearlLanding?.let { landing ->
            val pose = if (target.isFallFlying) Pose.FALL_FLYING else target.pose
            return target.getDimensions(pose).makeBoundingBox(landing)
        }
        val dist = eye.distanceTo(target.boundingBox.center)
        val closing = max(0.8, player.deltaMovement.length())
        val lead = predictor.networkLeadTicks()
        val tti = ((dist - 4.0).coerceAtLeast(0.0) / closing).coerceIn(0.0, predictionTicks.toDouble())
        val horizon = (tti + lead).coerceIn(0.0, 16.0)
        return predictor.predictState(target, predictionMode, horizon, predictionHistory).box
    }

    private fun navigationTargetY(target: LivingEntity): Double =
        predictor.pearlLanding?.y ?: target.y

    private fun NonNullContext.estimateArrivalTicks(target: LivingEntity): Int {
        val box = target.boundingBox
        val start = if (currentState == State.Climb) {
            val c = box.center
            Vec3(c.x, box.maxY + climbHeight, c.z)
        } else {
            playerPoseEyePosition()
        }
        val speed = max(1.35, player.deltaMovement.length())
        return max(1, ceil(start.distanceTo(closestPoint(start, box)) / speed).toInt())
    }

    private fun NonNullContext.computeCoveredStagingPoint(predictedTarget: Vec3): Vec3 {
        val fromTarget = Vec3(player.x - predictedTarget.x, 0.0, player.z - predictedTarget.z)
        val dir = if (fromTarget.horizontalDistanceSqr() > 0.25) {
            fromTarget.normalize()
        } else {
            Vec3(0.0, 0.0, -1.0)
        }
        val dist = max(16.0, stagingDistance)
        return predictedTarget.add(dir.x * dist, 2.2, dir.z * dist)
    }

    private fun NonNullContext.computeCoveredEntryPoint(eye: Vec3, targetBox: AABB): Vec3 {
        val center = targetBox.center
        val entryY = targetBox.minY + 1.55
        val fromTarget = Vec3(eye.x - center.x, 0.0, eye.z - center.z)
        val baseAngle = if (fromTarget.horizontalDistanceSqr() < 1.0E-4) 0.0 else atan2(fromTarget.z, fromTarget.x)
        val radii = doubleArrayOf(14.0, 10.0, 7.0)
        val targetCore = selectCoreAimPoint(eye, targetBox)

        var best: Vec3? = null
        var bestScore = Double.POSITIVE_INFINITY
        for (r in radii) {
            for (i in 0 until 16) {
                val angle = baseAngle + i * Math.PI / 8.0
                val cand = Vec3(center.x + cos(angle) * r, entryY, center.z + sin(angle) * r)
                if (hasFlightCollision(playerPoseBoxAtEye(cand).inflate(0.15, 0.05, 0.15))) continue
                if (!attackRayClear(cand, targetCore)) continue
                val score = eye.distanceTo(cand)
                if (score < bestScore) {
                    bestScore = score
                    best = cand
                }
            }
            if (best != null) break
        }
        return best ?: computeCoveredStagingPoint(Vec3(center.x, targetBox.minY, center.z))
    }

    private fun NonNullContext.computeClimbStagingPoint(predictedTarget: Vec3, useHorizontalStandoff: Boolean): Vec3 {
        if (!useHorizontalStandoff) {
            return predictedTarget.add(0.0, climbHeight, 0.0)
        }
        val fromTarget = Vec3(player.x - predictedTarget.x, 0.0, player.z - predictedTarget.z)
        val horDist = fromTarget.horizontalDistance()
        // 如果已经在合适拉距范围外，直接朝目标上方爬升即可，不刻意拉得更远
        if (horDist >= stagingDistance) {
            val dir = fromTarget.normalize()
            return predictedTarget.add(dir.x * stagingDistance, climbHeight, dir.z * stagingDistance)
        }
        val dir = if (horDist > 0.25) {
            fromTarget.normalize()
        } else {
            val velHor = Vec3(player.deltaMovement.x, 0.0, player.deltaMovement.z)
            if (velHor.lengthSqr() > 1.0E-4) velHor.normalize()
            else Vec3.directionFromRotation(0.0f, player.yRot)
        }
        return predictedTarget.add(dir.x * stagingDistance, climbHeight, dir.z * stagingDistance)
    }

    private fun NonNullContext.computeSpearPrepDistance(
        spear: SpearEquipmentHelper.SpearCandidate,
        target: LivingEntity,
        aimPoint: Vec3,
    ): Double {
        val eye = playerPoseEyePosition()
        val toTarget = aimPoint.subtract(eye)
        if (toTarget.lengthSqr() < 1.0E-6) return spearStartDistance
        val dir = toTarget.normalize()
        val relVel = player.deltaMovement.subtract(target.deltaMovement)
        val closingSpeed = max(0.75, relVel.dot(dir))
        val attackRange = player.getAttackRangeWith(spear.stack)
        val maxReach = attackRange.effectiveMaxRange(player).toDouble() + attackRange.hitboxMargin()
        val lead = predictor.networkLeadTicks()
        val dynamicRequired = maxReach + closingSpeed * (spear.kinetic.delayTicks + lead + 5.5)
        return max(spearStartDistance, dynamicRequired)
    }

    private fun NonNullContext.selectCoreAimPoint(eye: Vec3, box: AABB): Vec3 {
        // 收缩到碰撞箱中心 60% 区域，避免擦边导致服务端长矛射线脱靶
        val inner = box.deflate(box.xsize * 0.2, box.ysize * 0.15, box.zsize * 0.2)
        return closestPoint(eye, inner)
    }

    private fun NonNullContext.selectStrikeAim(target: LivingEntity, targetBox: AABB): Vec3 {
        val eye = playerPoseEyePosition()
        val direct = selectCoreAimPoint(eye, targetBox)
        if (!obstacleAvoidance) {
            approachOffset = null
            approachColumn = null
            return direct
        }

        val center = targetBox.center
        val laneY = targetBox.minY + targetBox.ysize * 0.65

        if (approachColumn != null &&
            (approachColumn!!.x != Mth.floor(center.x) || approachColumn!!.z != Mth.floor(center.z))
        ) {
            approachOffset = null
            approachColumn = null
        }

        val cachedOffset = approachOffset
        if (cachedOffset != null && approachTargetId == target.id) {
            val cx = approachColumn?.let { it.x + 0.5 } ?: (center.x + cachedOffset.x)
            val cz = approachColumn?.let { it.z + 0.5 } ?: (center.z + cachedOffset.z)
            val cached = Vec3(cx, targetBox.minY + cachedOffset.y, cz)
            if (isOpenStrikeLane(cached, targetBox)) return cached
            approachOffset = null
            approachColumn = null
        }

        val terrainRise = nearbyTerrainRise(targetBox)
        val raisedApproach = terrainRise > 0.5 &&
            findFlightObstacle(direct, min(eye.distanceTo(direct), obstacleLookahead)) != null

        if (raisedApproach) {
            val blockCenter = Vec3(Mth.floor(center.x) + 0.5, targetBox.maxY + 0.45, Mth.floor(center.z) + 0.5)
            val columns = arrayOf(blockCenter, Vec3(center.x, targetBox.maxY + 0.45, center.z))
            for ((idx, lane) in columns.withIndex()) {
                if (!isOpenStrikeLane(lane, targetBox)) continue
                val pose = flightCollisionPose()
                val entryY = max(lane.y, targetBox.minY + terrainRise + player.getEyeHeight(pose) + 0.2)
                val entry = Vec3(lane.x, entryY, lane.z)
                val directClear = findPathObstacle(lane, eye.distanceTo(lane)) == null
                val chosen = if (directClear || !isOpenStrikeLane(entry, targetBox)) lane else entry
                approachOffset = Vec3(chosen.x - center.x, chosen.y - targetBox.minY, chosen.z - center.z)
                approachColumn = if (idx == 0) BlockPos.containing(lane.x, targetBox.minY, lane.z) else null
                approachTargetId = target.id
                debugLog("Raised target: centered spear entry (%.1f,%.1f,%.1f)", chosen.x, chosen.y, chosen.z)
                return chosen
            }
        }

        val covered = coveredTargetApproach && hasTargetCover(targetBox)
        if (!covered && !raisedApproach) {
            approachOffset = null
            approachColumn = null
            return direct
        }

        // 目标有顶棚时，在长矛有效距离 [2.2, 4.2] 内搜索开阔侧翼掠袭通道
        val radii = doubleArrayOf(2.4, 3.2, 4.0)
        val fromTarget = eye.subtract(center.x, eye.y, center.z)
        val baseAngle = if (fromTarget.horizontalDistanceSqr() < 1.0E-6) 0.0 else atan2(fromTarget.z, fromTarget.x)
        var heading = player.deltaMovement
        if (heading.lengthSqr() < 0.0225) heading = player.lookAngle
        heading = heading.normalize()

        var best: Vec3? = null
        var bestScore = Double.POSITIVE_INFINITY
        for (radius in radii) {
            for (i in 0 until 16) {
                val angle = baseAngle + i * Math.PI / 8.0
                val candidate = Vec3(center.x + cos(angle) * radius, laneY, center.z + sin(angle) * radius)
                if (!isOpenStrikeLane(candidate, targetBox)) continue
                val approach = candidate.subtract(eye)
                val dist = approach.length()
                if (dist < 0.2) continue
                val directClear = findPathObstacle(candidate, dist) == null
                val turnDot = heading.dot(approach.scale(1.0 / dist)).coerceIn(-1.0, 1.0)
                val score = dist + radius * 10.0 + (1.0 - turnDot) * 8.0 + if (directClear) 0.0 else 1000.0
                if (score < bestScore) {
                    best = candidate
                    bestScore = score
                }
            }
        }

        if (best == null) return direct
        approachOffset = Vec3(best.x - center.x, best.y - targetBox.minY, best.z - center.z)
        approachColumn = null
        approachTargetId = target.id
        debugLog("Covered target: side spear lane (%.1f,%.1f,%.1f)", best.x, best.y, best.z)
        return best
    }

    private fun NonNullContext.isOpenStrikeLane(eyePos: Vec3, targetBox: AABB): Boolean {
        val targetPoint = closestPoint(eyePos, targetBox)
        if (eyePos.distanceTo(targetPoint) > 4.4) return false
        val laneBox = playerPoseBoxAtEye(eyePos)
        if (hasFlightCollision(laneBox.inflate(0.1, 0.05, 0.1))) return false
        return attackRayClear(eyePos, targetPoint)
    }

    private fun NonNullContext.isTrulyAirborne(entity: LivingEntity): Boolean {
        if (entity.isFallFlying) return true
        val probe = entity.boundingBox.setMinY(entity.boundingBox.minY - 4.0).setMaxY(entity.boundingBox.minY - 0.05)
        return !level.getBlockCollisions(entity, probe).iterator().hasNext()
    }

    private fun NonNullContext.groundClearanceBelow(pos: Vec3, maxCheck: Double): Double {
        val box = playerPoseBoxAtPosition(pos)
        val steps = max(1, ceil(maxCheck / 0.4).toInt())
        for (i in 1..steps) {
            val drop = maxCheck * i / steps
            val probe = box.move(0.0, -drop, 0.0).inflate(0.05, 0.0, 0.05)
            if (level.getBlockCollisions(player, probe).iterator().hasNext() ||
                ElytraSpearPathfinder.touchesHazard(level, probe)
            ) {
                return drop
            }
        }
        return maxCheck
    }

    private fun NonNullContext.isCrashImminent(lookAheadTicks: Int): Boolean {
        var box = playerPoseBox().inflate(0.08, 0.04, 0.08)
        var vel = player.deltaMovement
        val rot = desiredRotation ?: RotationManager.getRotation()
        val look = Vec3.directionFromRotation(rot.pitch, rot.yaw)
        val gravity = if (vel.y <= 0.0 && player.hasEffect(MobEffects.SLOW_FALLING)) {
            min(player.gravity, 0.01)
        } else {
            player.gravity
        }
        for (tick in 0 until lookAheadTicks) {
            vel = ElytraSpearFlightBoost.stepVanillaElytra(vel, look, rot.pitch, gravity)
            val expanded = box.expandTowards(vel)
            if (level.getBlockCollisions(player, expanded).iterator().hasNext() ||
                ElytraSpearPathfinder.touchesHazard(level, expanded)
            ) {
                return true
            }
            box = box.move(vel)
        }
        return false
    }

    private fun NonNullContext.applyPathGuidance(
        destination: Vec3,
        target: LivingEntity,
        phase: ElytraSpearPathfinder.Phase,
    ): Boolean {
        val lastRot = RotationManager.getLastRotation()
        val guidance = pathfinder.update(
            goal = destination,
            targetId = target.id,
            phase = phase,
            config = buildPathConfig(target, phase),
            currentYaw = lastRot.yaw,
            currentPitch = lastRot.pitch,
            boostTicks = flightBoostTicks,
        ) ?: return false

        aimPoint = guidance.aim
        pathYaw = guidance.yaw
        pathPitch = guidance.pitch
        renderedRoute = guidance.path
        renderedSimulation = guidance.simulation
        pathRotationActive = true

        val vGap = destination.y - player.eyeY
        val needsClimbEnergy = phase == ElytraSpearPathfinder.Phase.Climb &&
            (player.deltaMovement.length() < 1.15 || shouldBoostClimb(vGap, horizontalDistanceTo(destination)))
        if ((guidance.forceRocket || needsClimbEnergy) && rocketTicks == 0) {
            useFirework()
        }
        return true
    }

    private fun NonNullContext.buildPathConfig(target: LivingEntity, phase: ElytraSpearPathfinder.Phase): ElytraSpearPathfinder.Config {
        val targetSpeed = max(predictor.trackedVelocity.length(), target.deltaMovement.length())
        val movingTol = if (phase == ElytraSpearPathfinder.Phase.Approach) {
            (0.8 + targetSpeed * (2.0 + predictor.networkLeadTicks())).coerceIn(0.8, 3.0)
        } else {
            1.6
        }
        return ElytraSpearPathfinder.Config(
            nodeSpacing = if (phase == ElytraSpearPathfinder.Phase.Approach) min(0.5, pathNodeSpacing) else pathNodeSpacing,
            clearance = obstacleClearance,
            speedClearance = 0.35,
            maxNodes = pathMaxNodes,
            repathTicks = if (phase == ElytraSpearPathfinder.Phase.Approach) 3 else 6,
            goalMovement = movingTol,
            waypointReach = if (phase == ElytraSpearPathfinder.Phase.Approach) 0.5 else max(1.5, pathNodeSpacing),
            lookaheadDistance = max(10.0, flightLookaheadDistance()),
            simulationTicks = 12,
            turnRate = min(35.0, rotationSpeed * 0.4),
            safetyMargin = 0.12,
            pitchRange = 35.0,
            pitchStep = 3.5,
            goalRadius = if (phase == ElytraSpearPathfinder.Phase.Approach) 0.3 else 2.5,
        )
    }

    private fun NonNullContext.shouldBoostClimb(verticalGap: Double, horizontalDist: Double): Boolean {
        val vel = player.deltaMovement
        if (verticalGap <= 2.0) return false
        val losingAlt = vel.y <= 0.02
        val slowClimb = vel.y < 0.14 && verticalGap > 5.0
        val farAway = horizontalDist > 28.0 && verticalGap > 3.0
        return losingAlt || slowClimb || farAway
    }

    private fun NonNullContext.flightLookaheadDistance(): Double {
        val lead = predictor.networkLeadTicks()
        val stopping = player.deltaMovement.length() * (lead + 10.0)
        return max(obstacleLookahead, stopping + 1.5).coerceIn(4.0, 32.0)
    }

    private fun NonNullContext.hasTargetCover(targetBox: AABB): Boolean {
        val top = Vec3(targetBox.center.x, targetBox.maxY + 0.05, targetBox.center.z)
        val cover = playerPoseBoxAtPosition(top).expandTowards(0.0, 3.5, 0.0).inflate(0.08, 0.02, 0.08)
        return hasFlightCollision(cover)
    }

    private fun NonNullContext.nearbyTerrainRise(targetBox: AABB): Double {
        val radius = 3.0
        val minX = Mth.floor(targetBox.minX - radius)
        val maxX = Mth.floor(targetBox.maxX + radius)
        val minY = Mth.floor(targetBox.minY - 0.25)
        val maxY = Mth.ceil(targetBox.minY + 5.0)
        val minZ = Mth.floor(targetBox.minZ - radius)
        val maxZ = Mth.floor(targetBox.maxZ + radius)
        var highest = targetBox.minY
        val pos = BlockPos.MutableBlockPos()
        for (x in minX..maxX) {
            for (z in minZ..maxZ) {
                var colTop = targetBox.minY
                for (y in minY..maxY) {
                    pos.set(x, y, z)
                    val shape = level.getBlockState(pos).getCollisionShape(level, pos)
                    if (shape.isEmpty) continue
                    val bounds = shape.bounds().move(x.toDouble(), y.toDouble(), z.toDouble())
                    if (bounds.maxY < targetBox.minY - 0.25) continue
                    if (bounds.minY <= colTop + 0.05) {
                        colTop = max(colTop, bounds.maxY)
                    }
                }
                highest = max(highest, colTop)
            }
        }
        return max(0.0, highest - targetBox.minY)
    }

    private fun NonNullContext.attackRayClear(from: Vec3, to: Vec3): Boolean {
        val diff = to.subtract(from)
        val steps = max(1, ceil(diff.length() / 0.15).toInt())
        for (i in 1 until steps) {
            val pt = from.add(diff.scale(i / steps.toDouble()))
            val sample = AABB(pt, pt).inflate(0.02)
            if (hasFlightCollision(sample)) return false
        }
        return true
    }

    private fun NonNullContext.findFlightObstacle(destination: Vec3, maxDist: Double): PathObstacle? {
        val aimed = findPathObstacle(destination, maxDist)
        val motion = player.deltaMovement
        if (motion.lengthSqr() < 0.0025) return aimed
        val motionEnd = playerPoseEyePosition().add(motion.normalize().scale(maxDist))
        val momentum = findPathObstacle(motionEnd, maxDist)
        if (aimed == null) return momentum
        if (momentum == null) return aimed
        return if (aimed.distance <= momentum.distance) aimed else momentum
    }

    private fun NonNullContext.findPathObstacle(destination: Vec3, maxDist: Double): PathObstacle? =
        findPathObstacle(playerPoseEyePosition(), playerPoseBox(), destination, maxDist)

    private fun NonNullContext.findPathObstacle(
        start: Vec3,
        startBox: AABB,
        destination: Vec3,
        maxDist: Double,
    ): PathObstacle? {
        val path = destination.subtract(start)
        val len = min(path.length(), max(0.0, maxDist))
        if (len < 0.1) return null
        val dir = path.normalize()
        val steps = max(1, ceil(len / 0.25).toInt())
        val pos = BlockPos.MutableBlockPos()

        for (step in 0..steps) {
            val dist = len * step / steps
            val offset = dir.scale(dist)
            val sample = startBox.move(offset.x, offset.y, offset.z).inflate(0.12, 0.05, 0.12)
            var obstacleBounds: AABB? = null

            for (shape in level.getBlockCollisions(player, sample)) {
                if (!shape.isEmpty) obstacleBounds = union(obstacleBounds, shape.bounds())
            }
            for (x in Mth.floor(sample.minX + 1.0E-7)..Mth.floor(sample.maxX - 1.0E-7)) {
                for (y in Mth.floor(sample.minY + 1.0E-7)..Mth.floor(sample.maxY - 1.0E-7)) {
                    for (z in Mth.floor(sample.minZ + 1.0E-7)..Mth.floor(sample.maxZ - 1.0E-7)) {
                        pos.set(x, y, z)
                        val state = level.getBlockState(pos)
                        if (state.`is`(Blocks.COBWEB) ||
                            state.`is`(Blocks.SCAFFOLDING) ||
                            state.`is`(Blocks.POWDER_SNOW) ||
                            state.`is`(BlockTags.CLIMBABLE) ||
                            !state.fluidState.isEmpty
                        ) {
                            obstacleBounds = union(obstacleBounds, AABB(x.toDouble(), y.toDouble(), z.toDouble(), x + 1.0, y + 1.0, z + 1.0))
                        }
                    }
                }
            }
            if (obstacleBounds != null) return PathObstacle(dist, obstacleBounds, dir)
        }
        return null
    }

    private fun NonNullContext.getAvoidancePoint(destination: Vec3, obstacle: PathObstacle): Vec3 {
        val eye = playerPoseEyePosition()
        val cached = avoidancePoint
        val cachedDest = avoidanceDestination
        if (cached != null && cachedDest != null &&
            cachedDest.distanceToSqr(destination) <= 0.25 &&
            avoidanceTicks > 0 &&
            eye.distanceToSqr(cached) > 0.64 &&
            findPathObstacle(cached, eye.distanceTo(cached)) == null
        ) {
            return cached
        }

        var hor = Vec3(obstacle.direction.x, 0.0, obstacle.direction.z)
        if (hor.lengthSqr() < 1.0E-6) hor = Vec3(destination.x - eye.x, 0.0, destination.z - eye.z)
        if (hor.lengthSqr() < 1.0E-6) hor = Vec3(0.0, 0.0, 1.0)

        val forward = hor.normalize()
        val side = Vec3(-forward.z, 0.0, forward.x)
        val approach = (obstacle.distance + 2.0).coerceIn(2.5, obstacleLookahead)
        val box = playerPoseBox()
        val eyeOffset = eye.y - player.y
        val headRoom = box.maxY - eye.y
        val clearance = obstacleClearance
        val sideDist = max(2.0, max(obstacle.bounds.xsize, obstacle.bounds.zsize) + box.xsize * 0.5 + clearance)
        val base = eye.add(forward.scale(approach))

        val above = Vec3(base.x, max(base.y, obstacle.bounds.maxY + eyeOffset + clearance), base.z)
        val below = Vec3(base.x, min(base.y, obstacle.bounds.minY - headRoom - clearance), base.z)
        val left = base.add(side.scale(sideDist))
        val right = base.subtract(side.scale(sideDist))

        val candidates = if (currentState == State.Climb || currentState == State.PullOut) {
            arrayOf(above, left, right, below, left.add(0.0, clearance, 0.0), right.add(0.0, clearance, 0.0))
        } else {
            arrayOf(left, right, above, below, left.add(0.0, clearance, 0.0), right.add(0.0, clearance, 0.0))
        }
        val penalties = if (currentState == State.Climb || currentState == State.PullOut) {
            doubleArrayOf(0.0, 24.0, 24.0, 80.0, 12.0, 12.0)
        } else {
            doubleArrayOf(0.0, 0.0, 35.0, 64.0, 12.0, 12.0)
        }

        var best: Vec3? = null
        var bestScore = Double.POSITIVE_INFINITY
        for (i in candidates.indices) {
            val cand = candidates[i]
            if (findPathObstacle(cand, eye.distanceTo(cand)) != null) continue
            val candBox = playerPoseBoxAtEye(cand)
            val toDest = destination.subtract(cand)
            val exitDist = min(obstacleLookahead * 0.75, toDest.length())
            val exit = if (exitDist < 0.1) destination else cand.add(toDest.normalize().scale(exitDist))
            if (findPathObstacle(cand, candBox, exit, exitDist) != null) continue

            val turn = cand.subtract(eye).normalize().dot(destination.subtract(eye).normalize())
            val score = cand.distanceToSqr(destination) + (1.0 - turn) * 12.0 + penalties[i]
            if (score < bestScore) {
                best = cand
                bestScore = score
            }
        }

        val chosen = best ?: run {
            val retreat = eye.subtract(forward.scale(2.0)).add(0.0, 1.0, 0.0)
            if (findPathObstacle(retreat, eye.distanceTo(retreat)) == null) retreat else eye.subtract(forward).add(0.0, 1.0, 0.0)
        }
        avoidancePoint = chosen
        avoidanceDestination = destination
        avoidanceTicks = 12
        return chosen
    }

    private fun clearAvoidancePoint() {
        avoidancePoint = null
        avoidanceDestination = null
        avoidanceTicks = 0
    }

    private fun NonNullContext.hasFlightCollision(box: AABB): Boolean =
        level.getBlockCollisions(player, box).iterator().hasNext() || ElytraSpearPathfinder.touchesHazard(level, box)

    private fun NonNullContext.flightCollisionPose(): Pose =
        if (player.isFallFlying) Pose.FALL_FLYING else player.pose

    private fun NonNullContext.playerPoseBox(): AABB =
        playerPoseBoxAtPosition(player.position())

    private fun NonNullContext.playerPoseBoxAtPosition(pos: Vec3): AABB =
        player.getDimensions(flightCollisionPose()).makeBoundingBox(pos)

    private fun NonNullContext.playerPoseEyePosition(): Vec3 {
        val pose = flightCollisionPose()
        return player.position().add(0.0, player.getEyeHeight(pose).toDouble(), 0.0)
    }

    private fun NonNullContext.playerPoseBoxAtEye(eyePos: Vec3): AABB {
        val pose = flightCollisionPose()
        val feet = Vec3(eyePos.x, eyePos.y - player.getEyeHeight(pose), eyePos.z)
        return player.getDimensions(pose).makeBoundingBox(feet)
    }

    private fun NonNullContext.horizontalDistanceTo(point: Vec3): Double {
        val dx = player.x - point.x
        val dz = player.z - point.z
        return sqrt(dx * dx + dz * dz)
    }

    // ==================== 渲染与清理 ====================

    private fun renderPolyline(renderer: Renderer3D, points: List<Vec3>, color: Color) {
        for (i in 1 until points.size) {
            renderer.line(points[i - 1], points[i], color, 2.0f)
        }
    }

    private fun renderPoint(renderer: Renderer3D, point: Vec3, radius: Double, color: Color) {
        val box = AABB(
            point.x - radius, point.y - radius, point.z - radius,
            point.x + radius, point.y + radius, point.z + radius,
        )
        val fill = Color(color.red, color.green, color.blue, min(color.alpha, 60))
        renderer.box(box, fill, color, 1.5f)
    }

    private fun clearWorld() {
        resetAll(State.Takeoff)
        equipment.clear()
        multiActionRequestedThisTick = false
        MultiActionsManager.cancel(this)
    }

    private fun resetAll(nextState: State) {
        currentState = nextState
        currentTarget = null
        aimPoint = null
        desiredRotation = null
        pathRotationActive = false
        jumpOverride = null
        rocketTicks = 0
        flightBoostTicks = 0
        takeoffAirTicks = 0
        climbTicks = 0
        approachTicks = 0
        strikeTicks = 0
        pullOutTicks = 0
        diveFireworkUsed = false
        spearUseStarted = false
        pendingSpearSlot = -1
        pendingSpearUse = false
        spearReleaseCooldown = 0
        minStrikeDistance = Double.POSITIVE_INFINITY
        lastTargetHurtTime = 0
        kineticHitSignal.set(false)
        pendingHotbarAction = null
        pendingHotbarSlot = -1
        pendingSwapBackSlot = -1
        pendingSwapBackFromSlot = -1
        fasterFireworkGraceTicks = 0
        fasterLastPosition = null
        fasterMotionOverride = null
        resetNewGrim()
        clearAvoidancePoint()
        approachOffset = null
        approachColumn = null
        approachTargetId = -1
        renderedRoute = emptyList()
        renderedSimulation = emptyList()
        renderedPredictedBox = null
        predictor.reset()
        pathfinder.clear()
    }

    private fun debugLog(fmt: String, vararg args: Any?) {
        if (!debug) return
        val msg = if (args.isEmpty()) fmt else String.format(Locale.ROOT, fmt, *args)
        ChatUtils.sendMessage("[ElytraSpear] $msg")
    }

    private fun angleTo(from: Vec3, to: Vec3): Rotation {
        val dx = to.x - from.x
        val dy = to.y - from.y
        val dz = to.z - from.z
        val yaw = (Math.toDegrees(atan2(dz, dx)) - 90.0).toFloat()
        val pitch = (-Math.toDegrees(atan2(dy, sqrt(dx * dx + dz * dz)))).toFloat()
        return Rotation(Mth.wrapDegrees(yaw), pitch.coerceIn(-90.0f, 90.0f))
    }

    private fun closestPoint(point: Vec3, box: AABB): Vec3 = Vec3(
        point.x.coerceIn(box.minX, box.maxX),
        point.y.coerceIn(box.minY, box.maxY),
        point.z.coerceIn(box.minZ, box.maxZ),
    )

    private fun union(first: AABB?, second: AABB): AABB = if (first == null) second else AABB(
        min(first.minX, second.minX), min(first.minY, second.minY), min(first.minZ, second.minZ),
        max(first.maxX, second.maxX), max(first.maxY, second.maxY), max(first.maxZ, second.maxZ),
    )

    private val ARMOR_SLOTS = arrayOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)

    private data class PathObstacle(val distance: Double, val bounds: AABB, val direction: Vec3)
}
