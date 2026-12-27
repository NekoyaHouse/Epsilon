package com.github.epsilon.modules.impl.combat.elytraspear

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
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
import com.github.epsilon.modules.impl.movement.MovementFix
import com.github.epsilon.settings.group
import net.minecraft.core.BlockPos
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket
import net.minecraft.util.Mth
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.*
import net.minecraft.world.entity.animal.fish.AbstractFish
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.Enemy
import net.minecraft.world.entity.monster.piglin.Piglin
import net.minecraft.world.entity.npc.villager.Villager
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.FireworkRocketEntity
import net.minecraft.world.item.Items
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.*
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.*

object ElytraSpear : Module("Elytra Spear", Category.COMBAT) {

    private enum class SortMode {
        Distance,
        Crosshair,
        Health,
    }

    private val sgFlight = settingGroup("Flight")
    private val sgTargets = settingGroup("Targets")

    private val targetRange by doubleSetting("Target Range", 64.0, 8.0..128.0, 1.0)
    private val predictPearlLanding by boolSetting("Predict Pearl Landing", true)

    private val climbHeight by doubleSetting("Climb Height", 15.0, 6.0..48.0, 1.0).group(sgFlight)
    private val rocketDelay by intSetting("Rocket Delay", 15, 5..40, 1).group(sgFlight)
    private val diveFirework by boolSetting("Dive Firework", true).group(sgFlight)
    private val rotationSpeed by doubleSetting("Rotation Speed", 110.0, 20.0..180.0, 5.0).group(sgFlight)
    private val antiCrash by boolSetting("Anti Crash", true).group(sgFlight)

    private val sortMode by enumSetting("Sort Mode", SortMode.Distance).group(sgTargets)
    private val players by boolSetting("Players", true).group(sgTargets)
    private val nakeds by boolSetting("Nakeds", true, { players }).group(sgTargets)
    private val hostiles by boolSetting("Hostiles", false).group(sgTargets)
    private val animals by boolSetting("Animals", false).group(sgTargets)
    private val neutrals by boolSetting("Neutrals", false).group(sgTargets)

    private enum class State {
        Takeoff,
        Climb,
        Approach,
        Strike,
        PullOut,
    }

    private enum class HeldUseAction {
        Firework,
        Elytra,
    }

    private val predictor = SpearTargetPredictor()
    private val pathfinder = ElytraSpearPathfinder()
    private val equipment = SpearEquipmentHelper { prepareInventoryClick() }

    private val kineticHitSignal = AtomicBoolean(false)

    private var currentState: State = State.Takeoff
    private var currentTarget: LivingEntity? = null

    private var aimPoint: Vec3? = null
    private var desiredRotation: Rotation? = null
    private var pathRotationActive = false
    private var pathYaw = 0.0f
    private var pathPitch = 0.0f

    private var jumpOverride: Boolean? = null
    private var groundMoveYaw: Float? = null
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

    // 复杂地形防卡死与脱困状态
    private var stuckTicks = 0
    private var stuckAnchorPos: Vec3? = null
    private var stuckAnchorTicks = 0
    private var escapeAim: Vec3? = null
    private var escapeTicks = 0

    // 长矛蓄力与命中状态
    private var pendingSpearSlot = -1
    private var pendingSpearUse = false
    private var pendingSpearRelease = false
    private var minStrikeDistance = Double.POSITIVE_INFINITY
    private var lastTargetHurtTime = 0
    private var activePrepDistance = 14.0

    // 客户端 tick 起点统一的动作队列（每 tick 至多执行一类动作，避免同 tick 包序冲突并支持打开界面时持续运行）
    private var actedThisTick = false
    private var pendingHotbarAction: HeldUseAction? = null
    private var pendingHotbarSlot = -1
    private var pendingHotbarHand: InteractionHand = InteractionHand.MAIN_HAND
    private var pendingSwapBackSlot = -1
    private var pendingSwapBackFromSlot = -1
    private var pendingBackpackElytra = false
    private var pendingRestoreChestOnDisable = false

    // 避障与攻击通道缓存
    private var avoidancePoint: Vec3? = null
    private var avoidanceDestination: Vec3? = null
    private var avoidanceTicks = 0
    private var approachOffset: Vec3? = null
    private var approachColumn: BlockPos? = null
    private var approachTargetId = -1

    init {
        onEnable {
            resetAll(State.Takeoff)
        }

        onDisable {
            val savedSwapBack = pendingSwapBackSlot
            val savedSwapBackFrom = pendingSwapBackFromSlot
            runSafe {
                releaseSpearUse()
            }
            val keepPendingRelease = pendingSpearRelease
            resetAll(State.Takeoff)
            pendingSpearRelease = keepPendingRelease
            pendingSwapBackSlot = savedSwapBack
            pendingSwapBackFromSlot = savedSwapBackFrom
            pendingRestoreChestOnDisable = true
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

        handler<PacketEvent.Receive>(EventPriority.LOWEST) { event ->
            if (event.isCancelled) return@handler
            val player = mc.player ?: return@handler
            val packet = event.packet
            if (packet is ClientboundEntityEventPacket &&
                packet.entityId == player.id &&
                packet.eventId == 2.toByte()
            ) {
                kineticHitSignal.set(true)
            }
        }

        safeEventHandler<ClientTickEvent.Pre>(EventPriority.HIGH, alwaysListening = true) {
            actedThisTick = false
            multiActionRequestedThisTick = false
            if (mc.isPaused) return@safeEventHandler

            try {
                processPreTickAction()
            } finally {
                if (!multiActionRequestedThisTick) {
                    releaseMultiActions()
                }
            }
        }

        safeEventHandler<ClientTickEvent.Post>(EventPriority.HIGH, alwaysListening = true) {
            if (!mc.isPaused) {
                if (pendingSwapBackSlot < 0 || player.isUsingItem || pendingSpearRelease) return@safeEventHandler
                if (pendingSwapBackFromSlot >= 0 && player.inventory.selectedSlot != pendingSwapBackFromSlot) {
                    pendingSwapBackSlot = -1
                    pendingSwapBackFromSlot = -1
                    return@safeEventHandler
                }
                val targetSlot = pendingSwapBackSlot
                pendingSwapBackSlot = -1
                pendingSwapBackFromSlot = -1
                if (Inventory.isHotbarSlot(targetSlot) && player.inventory.selectedSlot != targetSlot) {
                    player.inventory.selectedSlot = targetSlot
                }
            }
        }

        safeEventHandler<ClickEvent>(EventPriority.HIGH, alwaysListening = true) { event ->
            if (actedThisTick || (isEnabled && (hasPendingItemAction() || isHoldingAutoSpear()))) {
                event.cancel()
            }
        }

        safeEventHandler<StartUseItemEvent>(EventPriority.HIGH, alwaysListening = true) { event ->
            if (actedThisTick || (isEnabled && hasPendingItemAction())) {
                event.cancel()
            }
        }

        safeEventHandler<KeyboardInputEvent>(EventPriority.LOW) { event ->
            jumpOverride?.let { event.jump = it }
            val moveYaw = groundMoveYaw ?: return@safeEventHandler
            val baseYaw = if (MovementFix.isEnabled && RotationManager.isActive()) {
                RotationManager.getYaw()
            } else {
                player.yRot
            }
            val diffRad = Math.toRadians(Mth.wrapDegrees(moveYaw - baseYaw).toDouble())
            val rawForward = cos(diffRad)
            val rawStrafe = -sin(diffRad)
            event.forward = when {
                rawForward > 0.35 -> 1.0f
                rawForward < -0.35 -> -1.0f
                else -> 0.0f
            }
            event.strafe = when {
                rawStrafe > 0.35 -> 1.0f
                rawStrafe < -0.35 -> -1.0f
                else -> 0.0f
            }
            event.sprint = event.forward > 0.0f
        }

        safeEventHandler<PlayerTickEvent.Pre>(EventPriority.HIGH) { event ->
            jumpOverride = null
            groundMoveYaw = null
            if (event.isCancelled) return@safeEventHandler

            if (!player.isAlive || player.isDeadOrDying || player.isSpectator) {
                releaseSpearUse()
                resetAll(State.Takeoff)
                return@safeEventHandler
            }
            if (player.isPassenger || player.abilities.flying) {
                releaseSpearUse()
                return@safeEventHandler
            }

            if (rocketTicks > 0) rocketTicks--
            if (flightBoostTicks > 0) flightBoostTicks--
            if (avoidanceTicks > 0) avoidanceTicks--
            if (escapeTicks > 0) escapeTicks--
            pathfinder.tickCooldown()
            pathRotationActive = false

            updateTarget()
            val target = currentTarget
            if (target == null) {
                releaseSpearUse()
                if (player.isFallFlying) {
                    // 击杀目标或俯冲中丢失目标时绝不能直接松手砸地：先自动进入 PullOut 急拉改平脱险
                    val divingIntoGround = currentState == State.Strike ||
                            currentState == State.Approach ||
                            (player.deltaMovement.y < -0.25 && groundClearanceBelow(player.position(), 12.0) < 10.0)
                    if (currentState != State.PullOut && divingIntoGround) {
                        enterPullOut(null)
                    }
                    if (currentState == State.PullOut) {
                        tickPullOut(null)
                        applyRotation()
                    } else {
                        aimPoint = null
                        desiredRotation = null
                        currentState = State.Climb
                    }
                } else {
                    aimPoint = null
                    desiredRotation = null
                    currentState = State.Takeoff
                }
                return@safeEventHandler
            }

            // 末影珍珠落点重定向
            val pearlRedirect = predictor.updatePearlRedirect(
                target = target,
                enabled = predictPearlLanding,
                eligibleFlight = (currentState == State.Climb || currentState == State.Approach) && player.isFallFlying && equipment.isWearingUsableElytra(),
                estimatedArrivalTicks = estimateArrivalTicks(target),
            )
            if (pearlRedirect != null) {
                onPearlRedirect(pearlRedirect)
            }

            predictor.updateMotion(target)

            if (updateFlightEscape(target)) {
                applyRotation()
                return@safeEventHandler
            }

            climbTicks = if (currentState == State.Climb) climbTicks + 1 else 0
            when (currentState) {
                State.Takeoff -> tickTakeoff(target)
                State.Climb -> tickClimb(target)
                State.Approach -> tickApproach(target)
                State.Strike -> tickStrike(target)
                State.PullOut -> tickPullOut(target)
            }

            applyRotation()
        }
    }

    override fun getInfo(): String? {
        val t = currentTarget ?: return currentState.name
        return runSafe {
            String.format(Locale.ROOT, "%s | %s | %.1f", t.name.string, currentState.name, player.distanceTo(t))
        } ?: "${t.name.string} | ${currentState.name}"
    }

    // ==================== 客户端 Tick 动作调度 ====================

    private fun hasPendingItemAction(): Boolean =
        pendingHotbarAction != null || pendingSpearSlot >= 0 || pendingSpearUse || pendingSpearRelease

    private fun NonNullContext.isHoldingAutoSpear(): Boolean =
        currentState == State.Strike || (player.isUsingItem && equipment.isKineticSpear(player.useItem))

    private fun NonNullContext.processPreTickAction() {
        // 1. 释放长矛蓄力（独占本 tick，避免同 tick 再切槽或使用烟花）
        if (pendingSpearRelease) {
            if (!player.isUsingItem || !equipment.isKineticSpear(player.useItem)) {
                pendingSpearRelease = false
            } else {
                gameMode.releaseUsingItem(player)
                pendingSpearRelease = false
                actedThisTick = true
                return
            }
        }

        // 2. 切槽并蓄力长矛
        if (isEnabled && (pendingSpearSlot >= 0 || pendingSpearUse)) {
            if (player.isUsingItem) {
                if (equipment.isKineticSpear(player.useItem) &&
                    (pendingSpearSlot < 0 || player.inventory.selectedSlot == pendingSpearSlot)
                ) {
                    pendingSpearSlot = -1
                    pendingSpearUse = false
                } else {
                    return
                }
            } else {
                val targetSlot = pendingSpearSlot
                pendingSpearSlot = -1
                pendingSpearUse = false

                val swapped = if (targetSlot >= 0) swapHotbarForAction(targetSlot, recordSwapBack = true) else false
                var used = false
                if (equipment.isKineticSpear(player.mainHandItem)) {
                    gameMode.useItem(player, InteractionHand.MAIN_HAND)
                    used = true
                }
                if (swapped || used) {
                    actedThisTick = true
                    return
                }
            }
        }

        // 3. 烟花 / 快捷栏鞘翅使用
        val action = pendingHotbarAction
        if (isEnabled && action != null) {
            if (action == HeldUseAction.Firework && currentState == State.Strike) {
                clearPendingHotbarAction()
            } else if (player.isUsingItem) {
                if (equipment.isKineticSpear(player.useItem)) {
                    // 先在本 tick 释放长矛，保留快捷栏动作到下一 tick 执行
                    gameMode.releaseUsingItem(player)
                    pendingSpearRelease = false
                    actedThisTick = true
                }
                return
            } else {
                val hand = pendingHotbarHand
                val slot = pendingHotbarSlot
                clearPendingHotbarAction()

                if (hand == InteractionHand.MAIN_HAND) {
                    if (slot !in 0 until Inventory.SELECTION_SIZE) return
                    swapHotbarForAction(slot, recordSwapBack = true)
                }
                performHeldUse(hand, action)
                actedThisTick = true
                return
            }
        }

        // 4. 背包鞘翅自动穿戴
        if (isEnabled && pendingBackpackElytra) {
            if (equipment.isWearingUsableElytra()) {
                pendingBackpackElytra = false
            } else if (!player.isUsingItem && equipment.equipBackpackElytra()) {
                pendingBackpackElytra = false
                actedThisTick = true
                return
            }
        }

        // 5. 关闭模块后恢复原胸甲
        if (!isEnabled && pendingRestoreChestOnDisable && !pendingSpearRelease && pendingSwapBackSlot < 0) {
            if (!player.isUsingItem && equipment.restoreBackpackChestIfNeeded()) {
                pendingRestoreChestOnDisable = false
                actedThisTick = true
            }
        }
    }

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

        // 若身处低矮屋檐/树冠/洞穴或水中，先朝最近开阔天空处移动脱困，避免原地撞顶死循环
        val headroom = ceilingClearanceAbove(player.position(), 5.0)
        if (player.isInWater || headroom < 3.2) {
            val openSpot = findNearbyOpenTakeoffPoint()
            if (openSpot != null) {
                aimPoint = openSpot.add(0.0, 1.2, 0.0)
                groundMoveYaw = angleTo(player.position(), openSpot).yaw
                if (player.isInWater || (player.onGround() && player.horizontalCollision)) {
                    jumpOverride = true
                }
                takeoffAirTicks = 0
                return
            }
        }

        if (player.onGround()) {
            takeoffAirTicks = 0
            jumpOverride = true
            return
        }

        takeoffAirTicks++
        // 在跳跃接近顶点（滞空 >= 2 tick 且垂直速度下降）时产生合法跳跃上升沿，兼顾低净空环境起飞
        if (takeoffAirTicks >= 2 && player.deltaMovement.y < 0.08) {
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

        val eye = playerPoseEyePosition()
        val predicted = predictedTargetPos(target)
        val targetBox = predictedBox(target)
        val heightAbove = player.y - predicted.y
        val horizontalDist = horizontalDistanceTo(predicted)

        // 计算理想爬升/拉距点：
        // - 目标头顶有遮挡（屋顶）时改为低空侧翼拉距（约 +2.2 格高、水平拉开 16~20 格），以便水平高速掠入屋檐下方穿刺
        // - 否则与目标保持 stagingDistance 水平距离 + climbHeight 高度，形成 35°~45° 高速下滑角
        val terrainRise = nearbyTerrainRise(targetBox)
        val airborneTarget = isTrulyAirborne(target)
        val coveredTarget = hasTargetCover(targetBox)
        val needsHorizontalStandoff = (terrainRise <= 0.75 && !airborneTarget) || coveredTarget
        val stagingDist = stagingDistance()
        val stagingGoal = if (coveredTarget) {
            computeCoveredStagingPoint(predicted, targetBox, stagingDist)
        } else {
            computeClimbStagingPoint(predicted, targetBox, needsHorizontalStandoff, stagingDist)
        }
        var desiredAim = stagingGoal
        var usingDiagonal = false

        if (!coveredTarget) {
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
        val timedOut = heightAbove > 4.0 && climbTicks > CLIMB_TIMEOUT_TICKS + climbHeight.toInt()
        // 对地面目标保证足够水平拉距，使俯冲角保持在 ~35°~45°，既高速又能给命中后的拉起留足离地净空
        val minStandoff =
            if (needsHorizontalStandoff) max(11.0, min(stagingDist * 0.78, heightAbove * 0.95)) else 0.0
        val maxApproachHor = max(28.0, stagingDist * 2.2)
        val airborneTargetReady =
            airborneTarget && heightAbove >= -2.0 && horizontalDist in 10.0..maxApproachHor && player.deltaMovement.length() >= 1.15
        val coveredReady = coveredTarget &&
                heightAbove in 0.8..5.0 &&
                horizontalDist in 12.0..maxApproachHor &&
                attackRayClear(eye, selectCoreAimPoint(eye, targetBox))
        val climbComplete = !predictor.awaitingPearlTeleport && (
                if (coveredTarget) {
                    coveredReady || (climbTicks > CLIMB_TIMEOUT_TICKS + 20 && horizontalDist in 10.0..maxApproachHor)
                } else {
                    (heightAbove >= climbHeight - 2.0 || timedOut || airborneTargetReady) &&
                            horizontalDist <= maxApproachHor &&
                            (horizontalDist >= minStandoff || timedOut || !needsHorizontalStandoff)
                }
                )

        if (climbComplete) {
            enterApproach(target)
            return
        }

        val obstacle = findFlightObstacle(desiredAim, flightLookaheadDistance())
        if ((obstacle != null || pathfinder.isActive) &&
            applyPathGuidance(desiredAim, target, ElytraSpearPathfinder.Phase.Climb)
        ) {
            return
        }
        if (obstacle != null) {
            aimPoint = getAvoidancePoint(desiredAim, obstacle)
            if (rocketTicks == 0 && player.deltaMovement.length() < 1.15) useFirework()
            return
        }
        if (!usingDiagonal) clearAvoidancePoint()

        val speed = player.deltaMovement.length()
        val vGap = desiredAim.y - player.eyeY
        if (rocketTicks == 0 && (speed < 1.15 || shouldBoostClimb(
                vGap,
                horizontalDist
            ) || (coveredTarget && speed < 1.35))
        ) {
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
        val coveredTarget = hasTargetCover(targetBox)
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
            currentState = State.Climb
            return
        }
        activePrepDistance = computeSpearPrepDistance(spear, target, targetCore)

        // 在进入长矛蓄力窗口前提前补一次俯冲/水平突袭烟花，把相对速度拉满到 30~45 b/s
        val directCoreClear = attackRayClear(eye, targetCore)
        if (diveFirework && !diveFireworkUsed && approachTicks > 1 &&
            (distance > activePrepDistance + 2.5 || (coveredTarget && player.deltaMovement.length() < 1.35)) &&
            player.deltaMovement.length() < 1.55 &&
            rocketTicks == 0 &&
            useFirework()
        ) {
            diveFireworkUsed = true
        }

        // 若目标头顶有遮挡且当前仍高于屋顶平面导致无法直视目标核心，继续绕行降高至侧翼入口，绝不穿顶进入 Strike
        if (coveredTarget && !directCoreClear && player.y > targetBox.maxY + 2.5) {
            val lowEntry = computeCoveredEntryPoint(eye, targetBox)
            aimPoint = lowEntry
            val entryObs = findFlightObstacle(lowEntry, flightLookaheadDistance())
            if ((entryObs != null || pathfinder.isActive) &&
                applyPathGuidance(lowEntry, target, ElytraSpearPathfinder.Phase.Approach)
            ) {
                return
            }
            if (entryObs != null) {
                aimPoint = getAvoidancePoint(lowEntry, entryObs)
                if (rocketTicks == 0 && player.deltaMovement.length() < 1.15) useFirework()
                return
            }
            if (rocketTicks == 0 && player.deltaMovement.length() < 1.2) useFirework()
            return
        }

        var obstacle = findFlightObstacle(desiredAim, flightLookaheadDistance())
        if (distance <= activePrepDistance + 4.0 &&
            findPathObstacle(desiredAim, eye.distanceTo(desiredAim)) == null
        ) {
            pathfinder.clear()
            obstacle = null
            clearAvoidancePoint()
        }

        // 障碍物绕行
        if (distance > activePrepDistance || !directCoreClear) {
            if ((obstacle != null || pathfinder.isActive) &&
                applyPathGuidance(desiredAim, target, ElytraSpearPathfinder.Phase.Approach)
            ) {
                return
            }
            if (obstacle != null) {
                aimPoint = getAvoidancePoint(desiredAim, obstacle)
                if (rocketTicks == 0 && player.deltaMovement.length() < 1.15) useFirework()
                return
            }
        }
        clearAvoidancePoint()

        // 接近至蓄力准备距离且到目标真实核心的射线通畅：转入 Strike 蓄力突刺
        if (distance <= activePrepDistance && directCoreClear) {
            enterStrike(target, spear)
            return
        }

        // 复杂地形绕行速度不足时补烟花防止失速坠地
        if (rocketTicks == 0 && player.deltaMovement.length() < 0.95) {
            useFirework()
        }

        // 若已经跌落到目标下方、距离过远或长时间无法切入，拉起重新选位爬升
        if (approachTicks > APPROACH_TIMEOUT_TICKS || player.y < navigationTargetY(target) - 2.5 || distance > targetRange * 1.35) {
            enterPullOut(target)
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
            enterPullOut(target)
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
            releaseSpearUse()
            enterPullOut(target)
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
        val steepFloorDanger = antiCrash && vel.y < -0.50 && floorClearance < (abs(vel.y) * 3.0 + 1.3)
        val criticalFloorDanger = antiCrash && vel.y < -0.50 && floorClearance < (abs(vel.y) * 1.9 + 0.9)
        val imminent2 = antiCrash && isCrashImminent(2)
        val imminent3 = antiCrash && isCrashImminent(3)
        val aboutToHit = ticksToCharge <= 1 && distance <= maxReach + vel.length() * 1.6 && distance >= minReach - 0.15
        val crashSoon =
            imminent2 || criticalFloorDanger || (steepFloorDanger && !aboutToHit) ||
                (imminent3 && !aboutToHit && (vel.y < -0.8 || distance > maxReach + vel.length() * 1.8))

        if (passedTarget || tooClosePastMinReach || crashSoon) {
            releaseSpearUse()
            enterPullOut(target)
            return
        }

        // 若超时或远离目标，退出突刺
        val maxHold = kinetic.delayTicks + 45
        if (strikeTicks > maxHold || distance > activePrepDistance + 8.0 || player.y < navigationTargetY(target) - 2.0) {
            releaseSpearUse()
            enterPullOut(target)
            return
        }

        // 确保手持长矛并处于蓄力状态
        if (!equipment.isKineticSpear(player.mainHandItem)) {
            if (pendingSpearSlot < 0) {
                pendingSpearSlot = spear.slot
                pendingSpearUse = true
            }
        } else if (!player.isUsingItem && !pendingSpearUse && !pendingSpearRelease) {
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

        // 沿开阔脱离偏航角抬升；若头顶有屋顶/树冠则先水平掠出遮挡区再大仰角拉升
        val vel = player.deltaMovement
        val boosted = flightBoostTicks > 0 || hasAttachedFirework()
        aimPoint = computePullOutAim(vel, boosted)

        val floorClearance = groundClearanceBelow(player.position(), 10.0)
        val criticalDive = vel.y < -0.45 && floorClearance < (abs(vel.y) * 4.5 + 2.2) && !hasAttachedFirework()
        val emergencyFlare = vel.y < -0.35 && !hasAttachedFirework()
        if ((rocketTicks == 0 || criticalDive || (emergencyFlare && rocketTicks <= 8)) &&
            (vel.length() < 1.25 || vel.y < 0.12 || criticalDive)
        ) {
            if (criticalDive || emergencyFlare) rocketTicks = 0
            useFirework()
        }

        val safeHeight = target == null || player.y >= target.y + 4.5
        val enoughSeparation = pullOutTicks >= 10 && vel.y > 0.05 && safeHeight
        if (enoughSeparation || pullOutTicks >= 24) {
            currentState = State.Climb
            climbTicks = 0
        }
    }

    private fun NonNullContext.computePullOutAim(vel: Vec3, boosted: Boolean): Vec3 {
        val eye = playerPoseEyePosition()
        val headroom = ceilingClearanceAbove(player.position(), 5.5)
        // 无烟花推进时，-36° 俯仰角兼顾 cos²(pitch) 垂直转水平升力与 sin(|pitch|) 抬头升力，止跌效率高于过度抬头
        val flarePitch = when {
            headroom < 4.0 -> -8.0f
            boosted && vel.y < -0.25 -> -58.0f
            vel.y < -0.35 -> -36.0f
            else -> -40.0f
        }
        val pullDir = Vec3.directionFromRotation(flarePitch, pullOutYaw)
        var pullAim = eye.add(pullDir.scale(14.0))
        val obstacle = findFlightObstacle(pullAim, OBSTACLE_LOOKAHEAD)
        if (obstacle != null) {
            // 若前方有墙体（如峡谷壁/围墙），优先更新开阔拉起方向或向上越障
            val betterYaw = selectOpenPullOutYaw(pullOutYaw)
            val betterAim = eye.add(Vec3.directionFromRotation(flarePitch, betterYaw).scale(14.0))
            if (findFlightObstacle(betterAim, OBSTACLE_LOOKAHEAD) == null) {
                pullOutYaw = betterYaw
                pullAim = betterAim
            } else {
                pullAim = getAvoidancePoint(pullAim, obstacle)
            }
        }
        return pullAim
    }

    private fun NonNullContext.enterApproach(target: LivingEntity) {
        clearAvoidancePoint()
        approachOffset = null
        approachColumn = null
        pathfinder.clear()
        currentState = State.Approach
        approachTicks = 0
        diveFireworkUsed = false
        aimPoint = selectStrikeAim(target, predictedBox(target))
    }

    private fun NonNullContext.enterStrike(target: LivingEntity, spear: SpearEquipmentHelper.SpearCandidate) {
        currentState = State.Strike
        strikeTicks = 0
        minStrikeDistance = Double.POSITIVE_INFINITY
        lastTargetHurtTime = target.hurtTime
        kineticHitSignal.set(false)
        pathfinder.clear()
        clearAvoidancePoint()

        // 排队切矛并立即开始蓄力（清除尚未发出的烟花队列）
        clearPendingHotbarAction()
        if (player.inventory.selectedSlot != spear.slot) {
            pendingSpearSlot = spear.slot
        }
        pendingSpearUse = true
    }

    private fun NonNullContext.enterPullOut(target: LivingEntity?) {
        releaseSpearUse()
        currentState = State.PullOut
        pullOutTicks = 0
        pathfinder.clear()
        clearAvoidancePoint()
        approachOffset = null
        approachColumn = null

        val vel = player.deltaMovement
        val baseYaw = if (vel.horizontalDistanceSqr() > 0.04) {
            Mth.wrapDegrees((Math.toDegrees(atan2(vel.z, vel.x)) - 90.0).toFloat())
        } else {
            val away = target?.let { player.position().subtract(it.position()) }
            if (away != null && away.horizontalDistanceSqr() > 1.0E-4) {
                Mth.wrapDegrees((Math.toDegrees(atan2(away.z, away.x)) - 90.0).toFloat())
            } else {
                RotationManager.getYaw()
            }
        }
        // 在备选脱离偏航中挑选前方最开阔的方向，防止拉起时一头撞进墙体或悬崖；并立即刷新 aimPoint 避免浪费当前 tick
        pullOutYaw = selectOpenPullOutYaw(baseYaw)
        aimPoint = computePullOutAim(vel, flightBoostTicks > 0 || hasAttachedFirework())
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
    }

    private fun NonNullContext.applyRotation() {
        val point = aimPoint ?: return
        var rot = if (pathRotationActive) {
            Rotation(pathYaw, pathPitch)
        } else {
            angleTo(playerPoseEyePosition(), point)
        }

        val headroom = ceilingClearanceAbove(player.position(), 5.5)

        // 爬升/拉起阶段且处于烟花推进中：仅在头顶开阔时套用大仰角拉升优化，避免撞顶棚/树冠
        val lowCoveredStaging = currentState == State.Climb && currentTarget?.let {
            hasTargetCover(predictedBox(it))
        } == true
        if ((currentState == State.Climb || currentState == State.PullOut) &&
            escapeTicks == 0 &&
            !lowCoveredStaging &&
            headroom >= 4.5 &&
            player.isFallFlying &&
            flightBoostTicks > 0 &&
            !pathRotationActive
        ) {
            val solved = ElytraSpearFlightBoost.calculateSlidingV3(rot.yaw)
            rot = Rotation(solved.yaw, solved.pitch)
        }

        // 拉起阶段保证仰角向上（头顶有遮挡时保持水平脱出；无烟花急坠时避免仰角过大损失升力）
        if (currentState == State.PullOut && escapeTicks == 0 && player.isFallFlying && !pathRotationActive) {
            val boosted = flightBoostTicks > 0 || hasAttachedFirework()
            rot = if (headroom < 4.0) {
                Rotation(rot.yaw, rot.pitch.coerceIn(-18.0f, 10.0f))
            } else if (!boosted && player.deltaMovement.y < -0.35) {
                Rotation(rot.yaw, rot.pitch.coerceIn(-46.0f, -26.0f))
            } else {
                val maxPullPitch = if (player.deltaMovement.y < -0.25) -55.0f else -28.0f
                Rotation(rot.yaw, rot.pitch.coerceIn(-68.0f, maxPullPitch))
            }
        }

        desiredRotation = rot
        // Strike、脱困与紧急拉起阶段采用高角速度保证精准锁死目标与即时止跌
        val speed = when {
            escapeTicks > 0 -> 180.0
            currentState == State.PullOut && player.deltaMovement.y < -0.25 -> 180.0
            currentState == State.Strike -> max(rotationSpeed, 145.0)
            else -> rotationSpeed
        }
        RotationManager.setRotations(rot, speed, RotationPriority.Highest)
    }

    private fun NonNullContext.ensureElytraEquipped(): Boolean {
        if (equipment.isWearingUsableElytra()) {
            pendingBackpackElytra = false
            return true
        }

        val hotbarSlot = equipment.findHotbarElytraSlot()
        if (hotbarSlot >= 0) {
            queueHotbarAction(HeldUseAction.Elytra, hotbarSlot)
            return false
        }
        if (equipment.hasBackpackElytra()) {
            pendingBackpackElytra = true
        }
        return false
    }

    private fun NonNullContext.useFirework(): Boolean {
        if (rocketTicks > 0) return false
        if (currentState == State.Strike || player.isUsingItem || player.onGround()) return false

        val (hand, slot) = equipment.findFirework() ?: return false
        return queueHotbarAction(HeldUseAction.Firework, slot, hand)
    }

    private fun NonNullContext.hasAttachedFirework(): Boolean =
        level.entitiesForRendering()
            .any { it is FireworkRocketEntity && !it.isRemoved && it.attachedToEntity === player }

    private fun queueHotbarAction(
        action: HeldUseAction,
        slot: Int,
        hand: InteractionHand = InteractionHand.MAIN_HAND,
    ): Boolean {
        if (hand == InteractionHand.MAIN_HAND && slot !in 0 until Inventory.SELECTION_SIZE) return false
        if (pendingHotbarAction != null) return false
        pendingHotbarAction = action
        pendingHotbarSlot = slot
        pendingHotbarHand = hand
        return true
    }

    private fun clearPendingHotbarAction() {
        pendingHotbarAction = null
        pendingHotbarSlot = -1
        pendingHotbarHand = InteractionHand.MAIN_HAND
    }

    private fun NonNullContext.swapHotbarForAction(targetSlot: Int, recordSwapBack: Boolean): Boolean {
        if (targetSlot !in 0 until Inventory.SELECTION_SIZE) return false
        val current = player.inventory.selectedSlot
        if (current == targetSlot) return false
        val originalSlot = if (pendingSwapBackSlot >= 0 && pendingSwapBackFromSlot == current) {
            pendingSwapBackSlot
        } else {
            current
        }
        InvUtils.swap(targetSlot)
        if (recordSwapBack) {
            if (originalSlot == targetSlot) {
                pendingSwapBackSlot = -1
                pendingSwapBackFromSlot = -1
            } else {
                pendingSwapBackSlot = originalSlot
                pendingSwapBackFromSlot = targetSlot
            }
        }
        return true
    }

    private fun NonNullContext.performHeldUse(hand: InteractionHand, action: HeldUseAction) {
        val stack = player.getItemInHand(hand)
        if (action == HeldUseAction.Firework) {
            if (!stack.`is`(Items.FIREWORK_ROCKET)) return
            flightBoostTicks = max(flightBoostTicks, equipment.fireworkFlightDurationTicks(stack))
            rocketTicks = max(rocketTicks, equipment.fireworkDelayTicks(stack, rocketDelay))
            val animation = stack.interactAnimation
            val result = gameMode.useItem(player, hand)
            if (result is InteractionResult.Success && result.swingSource() == InteractionResult.SwingSource.PREDICTED) {
                player.swing(hand, animation, false)
            }
        } else {
            gameMode.useItem(player, hand)
        }
    }

    private fun NonNullContext.releaseSpearUse() {
        pendingSpearUse = false
        pendingSpearSlot = -1
        pendingSpearRelease = player.isUsingItem && equipment.isKineticSpear(player.useItem)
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

    // ==================== 目标选择与预测辅助 ====================

    private fun NonNullContext.updateTarget() {
        val current = currentTarget
        if (current != null && level.getEntity(current.id) === current && isValidTarget(current, targetRange * 1.35)) {
            return
        }

        val cameraYaw = mc.gameRenderer.mainCamera().yaw()
        val comparator = compareBy<LivingEntity> {
            when (sortMode) {
                SortMode.Distance -> it.distanceTo(player).toDouble()
                SortMode.Crosshair -> Mth.degreesDifferenceAbs(
                    cameraYaw,
                    RotationUtils.getRotationsToEntity(it).yaw
                ).toDouble()

                SortMode.Health -> (it.health + it.absorptionAmount).toDouble()
            }
        }

        currentTarget = level.entitiesForRendering()
            .asSequence()
            .filterIsInstance<LivingEntity>()
            .filter { isValidTarget(it, targetRange) }
            .minWithOrNull(comparator)
    }

    private fun NonNullContext.isValidTarget(entity: LivingEntity, range: Double): Boolean {
        if (entity === player || entity is ArmorStand) return false
        if (!entity.isAlive || entity.isDeadOrDying || entity.isRemoved || entity.isSpectator || !entity.isAttackable) return false
        if (player.distanceTo(entity) > range) return false
        if (entity is Player) {
            if (!players || entity.isCreative) return false
            if (FriendManager.isFriend(entity) || TargetManager.isSameTeam(entity)) return false
            return nakeds || ARMOR_SLOTS.any { !entity.getItemBySlot(it).isEmpty }
        }
        if (entity is Villager) return false
        if (animals && (entity is AgeableMob || entity is AbstractFish)) return true
        if (entity !is NeutralMob && entity !is Piglin) return hostiles && entity is Enemy
        return neutrals || (hostiles && entity is Enemy)
    }

    private fun NonNullContext.predictedTargetPos(target: LivingEntity): Vec3 =
        predictor.predictedPosition(target, PREDICTION_TICKS)

    private fun NonNullContext.predictedBox(target: LivingEntity): AABB =
        predictor.predictedBox(target, PREDICTION_TICKS)

    private fun NonNullContext.strikePredictedBox(target: LivingEntity, eye: Vec3): AABB {
        predictor.pearlLanding?.let { landing ->
            val pose = if (target.isFallFlying) Pose.FALL_FLYING else target.pose
            return target.getDimensions(pose).makeBoundingBox(landing)
        }
        val dist = eye.distanceTo(target.boundingBox.center)
        val closing = max(0.8, player.deltaMovement.length())
        val lead = predictor.networkLeadTicks()
        val tti = ((dist - 4.0).coerceAtLeast(0.0) / closing).coerceIn(0.0, PREDICTION_TICKS.toDouble())
        val horizon = (tti + lead).coerceIn(0.0, 16.0)
        return predictor.predictState(target, horizon).box
    }

    private fun stagingDistance(): Double = (climbHeight * 1.2).coerceIn(12.0, 28.0)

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

    private fun NonNullContext.computeCoveredStagingPoint(
        predictedTarget: Vec3,
        targetBox: AABB,
        stagingDist: Double,
    ): Vec3 {
        val eye = playerPoseEyePosition()
        val targetCore = selectCoreAimPoint(eye, targetBox)
        val fromTarget = Vec3(player.x - predictedTarget.x, 0.0, player.z - predictedTarget.z)
        val baseAngle = if (fromTarget.horizontalDistanceSqr() > 0.25) atan2(fromTarget.z, fromTarget.x) else -PI * 0.5
        val dist = max(16.0, stagingDist)
        val yOffsets = doubleArrayOf(2.2, 3.2, 1.5)

        var best: Vec3? = null
        var bestScore = Double.POSITIVE_INFINITY
        for (i in 0 until 16) {
            val step = if (i % 2 == 0) i / 2 else -(i / 2 + 1)
            val angle = baseAngle + step * (PI / 8.0)
            val cx = predictedTarget.x + cos(angle) * dist
            val cz = predictedTarget.z + sin(angle) * dist
            for (yOff in yOffsets) {
                val cand = Vec3(cx, predictedTarget.y + yOff, cz)
                if (hasFlightCollision(playerPoseBoxAtEye(cand).inflate(0.35, 0.2, 0.35))) continue
                val rayBonus = if (attackRayClear(cand, targetCore)) 0.0 else 18.0
                val score = eye.distanceTo(cand) + abs(step) * 2.0 + rayBonus
                if (score < bestScore) {
                    bestScore = score
                    best = cand
                }
            }
        }
        return best ?: predictedTarget.add(cos(baseAngle) * dist, 2.2, sin(baseAngle) * dist)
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
        return best ?: computeCoveredStagingPoint(Vec3(center.x, targetBox.minY, center.z), targetBox, stagingDistance())
    }

    private fun NonNullContext.computeClimbStagingPoint(
        predictedTarget: Vec3,
        targetBox: AABB,
        useHorizontalStandoff: Boolean,
        stagingDist: Double,
    ): Vec3 {
        val eye = playerPoseEyePosition()
        val targetCore = selectCoreAimPoint(eye, targetBox)
        if (!useHorizontalStandoff) {
            for (lift in doubleArrayOf(0.0, 4.0, 8.0)) {
                val cand = predictedTarget.add(0.0, climbHeight + lift, 0.0)
                if (!hasFlightCollision(playerPoseBoxAtEye(cand).inflate(0.35, 0.25, 0.35))) return cand
            }
            return predictedTarget.add(0.0, climbHeight + 8.0, 0.0)
        }

        val fromTarget = Vec3(player.x - predictedTarget.x, 0.0, player.z - predictedTarget.z)
        val baseDir = if (fromTarget.horizontalDistanceSqr() > 0.0625) {
            fromTarget.normalize()
        } else {
            val velHor = Vec3(player.deltaMovement.x, 0.0, player.deltaMovement.z)
            if (velHor.lengthSqr() > 1.0E-4) velHor.normalize()
            else Vec3.directionFromRotation(0.0f, player.yRot)
        }
        val baseAngle = atan2(baseDir.z, baseDir.x)

        // 扫描 16 个方位与备选高度，避免把拉距点落在山体、悬崖或树冠内部
        var best: Vec3? = null
        var bestScore = Double.POSITIVE_INFINITY
        for (lift in doubleArrayOf(0.0, 4.0, 8.0)) {
            val y = predictedTarget.y + climbHeight + lift
            for (i in 0 until 16) {
                val step = if (i % 2 == 0) i / 2 else -(i / 2 + 1)
                val angle = baseAngle + step * (PI / 8.0)
                val cand = Vec3(predictedTarget.x + cos(angle) * stagingDist, y, predictedTarget.z + sin(angle) * stagingDist)
                if (hasFlightCollision(playerPoseBoxAtEye(cand).inflate(0.35, 0.25, 0.35))) continue
                val losPenalty = if (attackRayClear(cand, targetCore)) 0.0 else 14.0
                val score = eye.distanceTo(cand) + abs(step) * 2.5 + lift * 1.5 + losPenalty
                if (score < bestScore) {
                    bestScore = score
                    best = cand
                }
            }
            if (best != null) return best
        }
        return predictedTarget.add(baseDir.x * stagingDist, climbHeight + 8.0, baseDir.z * stagingDist)
    }

    private fun NonNullContext.computeSpearPrepDistance(
        spear: SpearEquipmentHelper.SpearCandidate,
        target: LivingEntity,
        aimPoint: Vec3,
    ): Double {
        val eye = playerPoseEyePosition()
        val toTarget = aimPoint.subtract(eye)
        if (toTarget.lengthSqr() < 1.0E-6) return MIN_SPEAR_PREP_DISTANCE
        val dir = toTarget.normalize()
        val relVel = player.deltaMovement.subtract(target.deltaMovement)
        val closingSpeed = max(0.75, relVel.dot(dir))
        val attackRange = player.getAttackRangeWith(spear.stack)
        val maxReach = attackRange.effectiveMaxRange(player).toDouble() + attackRange.hitboxMargin()
        val lead = predictor.networkLeadTicks()
        val dynamicRequired = maxReach + closingSpeed * (spear.kinetic.delayTicks + lead + 5.5)
        return max(MIN_SPEAR_PREP_DISTANCE, dynamicRequired)
    }

    private fun selectCoreAimPoint(eye: Vec3, box: AABB): Vec3 {
        // 收缩到碰撞箱中心 60% 区域，避免擦边导致服务端长矛射线脱靶
        val inner = box.deflate(box.xsize * 0.2, box.ysize * 0.15, box.zsize * 0.2)
        return closestPoint(eye, inner)
    }

    private fun NonNullContext.selectStrikeAim(target: LivingEntity, targetBox: AABB): Vec3 {
        val eye = playerPoseEyePosition()
        val direct = selectCoreAimPoint(eye, targetBox)

        val center = targetBox.center
        val laneY = targetBox.minY + targetBox.ysize * 0.65

        val cachedColumn = approachColumn
        if (cachedColumn != null &&
            (cachedColumn.x != Mth.floor(center.x) || cachedColumn.z != Mth.floor(center.z))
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
                findFlightObstacle(direct, min(eye.distanceTo(direct), OBSTACLE_LOOKAHEAD)) != null

        if (raisedApproach) {
            val blockCenter = Vec3(Mth.floor(center.x) + 0.5, targetBox.maxY + 0.45, Mth.floor(center.z) + 0.5)
            val columns = arrayOf(blockCenter, Vec3(center.x, targetBox.maxY + 0.45, center.z))
            for ([idx, lane] in columns.withIndex()) {
                if (!isOpenStrikeLane(lane, targetBox)) continue
                val pose = flightCollisionPose()
                val entryY = max(lane.y, targetBox.minY + terrainRise + player.getEyeHeight(pose) + 0.2)
                val entry = Vec3(lane.x, entryY, lane.z)
                val directClear = findPathObstacle(lane, eye.distanceTo(lane)) == null
                val chosen = if (directClear || !isOpenStrikeLane(entry, targetBox)) lane else entry
                approachOffset = Vec3(chosen.x - center.x, chosen.y - targetBox.minY, chosen.z - center.z)
                approachColumn = if (idx == 0) BlockPos.containing(lane.x, targetBox.minY, lane.z) else null
                approachTargetId = target.id
                return chosen
            }
        }

        val covered = hasTargetCover(targetBox)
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
            if (hasFlightCollision(probe)) return drop
        }
        return maxCheck
    }

    private fun NonNullContext.isCrashImminent(lookAheadTicks: Int): Boolean {
        var box = playerPoseBox().inflate(0.08, 0.04, 0.08)
        var vel = player.deltaMovement
        val rot = desiredRotation ?: RotationManager.getRotation()
        val look = Vec3.directionFromRotation(rot.pitch, rot.yaw)
        val gravity = ElytraSpearFlightBoost.effectiveGravity(player, vel.y)
        for (tick in 0 until lookAheadTicks) {
            vel = ElytraSpearFlightBoost.stepVanillaElytra(vel, look, rot.pitch, gravity)
            val expanded = box.expandTowards(vel)
            if (hasFlightCollision(expanded)) return true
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
        pathRotationActive = true

        val vGap = destination.y - player.eyeY
        val speed = player.deltaMovement.length()
        val needsEnergy = speed < 1.05 ||
                (phase == ElytraSpearPathfinder.Phase.Climb && shouldBoostClimb(vGap, horizontalDistanceTo(destination))) ||
                (vGap > 1.5 && player.deltaMovement.y < 0.05)
        if ((guidance.forceRocket || needsEnergy) && rocketTicks == 0) {
            useFirework()
        }
        return true
    }

    private fun NonNullContext.buildPathConfig(
        target: LivingEntity,
        phase: ElytraSpearPathfinder.Phase
    ): ElytraSpearPathfinder.Config {
        val targetSpeed = max(predictor.trackedVelocity.length(), target.deltaMovement.length())
        val movingTol = if (phase == ElytraSpearPathfinder.Phase.Approach) {
            (0.8 + targetSpeed * (2.0 + predictor.networkLeadTicks())).coerceIn(0.8, 3.0)
        } else {
            1.6
        }
        return ElytraSpearPathfinder.Config(
            nodeSpacing = PATH_NODE_SPACING,
            clearance = OBSTACLE_CLEARANCE,
            maxNodes = PATH_MAX_NODES,
            repathTicks = if (phase == ElytraSpearPathfinder.Phase.Approach) 3 else 6,
            goalMovement = movingTol,
            waypointReach = if (phase == ElytraSpearPathfinder.Phase.Approach) 0.5 else 1.5,
            lookaheadDistance = max(10.0, flightLookaheadDistance()),
            turnRate = min(35.0, rotationSpeed * 0.4),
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
        return max(OBSTACLE_LOOKAHEAD, stopping + 1.5).coerceIn(4.0, 32.0)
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
                        if (ElytraSpearPathfinder.isHazard(level.getBlockState(pos))) {
                            obstacleBounds = union(
                                obstacleBounds,
                                AABB(x.toDouble(), y.toDouble(), z.toDouble(), x + 1.0, y + 1.0, z + 1.0)
                            )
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
        val approach = (obstacle.distance + 2.0).coerceIn(2.5, OBSTACLE_LOOKAHEAD)
        val box = playerPoseBox()
        val eyeOffset = eye.y - player.y
        val headRoom = box.maxY - eye.y
        val clearance = OBSTACLE_CLEARANCE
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
            val exitDist = min(OBSTACLE_LOOKAHEAD * 0.75, toDest.length())
            val exit = if (exitDist < 0.1) destination else cand.add(toDest.normalize().scale(exitDist))
            if (findPathObstacle(cand, candBox, exit, exitDist) != null) continue

            val turn = cand.subtract(eye).normalize().dot(destination.subtract(eye).normalize())
            val score = cand.distanceToSqr(destination) + (1.0 - turn) * 12.0 + penalties[i]
            if (score < bestScore) {
                best = cand
                bestScore = score
            }
        }

        val chosen = best ?: findBestEscapePoint(eye, destination)
        avoidancePoint = chosen
        avoidanceDestination = destination
        avoidanceTicks = 12
        return chosen
    }

    private fun NonNullContext.updateFlightEscape(target: LivingEntity): Boolean {
        if (!player.isFallFlying || currentState == State.Takeoff || currentState == State.Strike) {
            stuckTicks = 0
            stuckAnchorPos = null
            stuckAnchorTicks = 0
            escapeTicks = 0
            escapeAim = null
            return false
        }

        val pos = player.position()
        val speed = player.deltaMovement.length()
        if (player.horizontalCollision || player.verticalCollision || speed < 0.38) {
            stuckTicks += 2
        }

        val anchor = stuckAnchorPos
        if (anchor == null) {
            stuckAnchorPos = pos
            stuckAnchorTicks = 0
        } else if (++stuckAnchorTicks >= 12) {
            if (pos.distanceTo(anchor) < 2.2) {
                stuckTicks += 4
            } else {
                stuckTicks = (stuckTicks - 3).coerceAtLeast(0)
            }
            stuckAnchorPos = pos
            stuckAnchorTicks = 0
        }

        if (stuckTicks >= 6) {
            stuckTicks = 0
            pathfinder.clear()
            clearAvoidancePoint()
            val eye = playerPoseEyePosition()
            escapeAim = findBestEscapePoint(eye, target.position().add(0.0, climbHeight, 0.0))
            escapeTicks = 10
            if (currentState == State.Approach) {
                currentState = State.Climb
                climbTicks = 0
            }
        }

        val activeEscape = escapeAim
        if (escapeTicks > 0 && activeEscape != null) {
            aimPoint = activeEscape
            if (rocketTicks == 0 && (speed < 1.2 || player.deltaMovement.y < 0.05)) {
                useFirework()
            }
            return true
        }
        return false
    }

    private fun NonNullContext.selectOpenPullOutYaw(baseYaw: Float): Float {
        val eye = playerPoseEyePosition()
        val headroom = ceilingClearanceAbove(player.position(), 5.5)
        val probePitch = if (headroom < 4.0) -6.0f else -28.0f
        val offsets = doubleArrayOf(0.0, 25.0, -25.0, 50.0, -50.0, 80.0, -80.0, 115.0, -115.0, 150.0, -150.0, 180.0)
        var bestYaw = baseYaw
        var bestScore = -Double.MAX_VALUE
        for (offset in offsets) {
            val yaw = Mth.wrapDegrees((baseYaw + offset).toFloat())
            val climbClear = clearRayDistance(eye, Vec3.directionFromRotation(probePitch, yaw), 14.0)
            val lowClear = clearRayDistance(eye, Vec3.directionFromRotation(-6.0f, yaw), 10.0)
            val score = climbClear + lowClear * 0.65 - abs(offset) * 0.035
            if (score > bestScore) {
                bestScore = score
                bestYaw = yaw
            }
        }
        return bestYaw
    }

    private fun NonNullContext.findBestEscapePoint(eye: Vec3, preferredDestination: Vec3? = null): Vec3 {
        val headroom = ceilingClearanceAbove(player.position(), 5.5)
        val pitches = if (headroom < 3.5) {
            floatArrayOf(0.0f, -12.0f, 12.0f)
        } else {
            floatArrayOf(-35.0f, -18.0f, 0.0f, -52.0f)
        }
        val baseYaw = RotationManager.getYaw()
        val prefDir = preferredDestination?.subtract(eye)?.takeIf { it.lengthSqr() > 1.0E-4 }?.normalize()

        var bestPoint = eye.add(0.0, 3.0, 0.0)
        var bestScore = -Double.MAX_VALUE
        for (i in 0 until 12) {
            val yaw = Mth.wrapDegrees(baseYaw + i * 30.0f)
            for (pitch in pitches) {
                val dir = Vec3.directionFromRotation(pitch, yaw)
                val clear = clearRayDistance(eye, dir, 14.0)
                if (clear < 1.2) continue
                val alignBonus = if (prefDir != null) dir.dot(prefDir) * 3.5 else 0.0
                val upwardBonus = if (headroom >= 3.5 && pitch < 0.0f) -pitch * 0.06 else 0.0
                val score = clear * 2.2 + alignBonus + upwardBonus
                if (score > bestScore) {
                    bestScore = score
                    bestPoint = eye.add(dir.scale(min(10.0, max(3.5, clear * 0.85))))
                }
            }
        }
        return bestPoint
    }

    private fun NonNullContext.clearRayDistance(origin: Vec3, unitDir: Vec3, maxDist: Double): Double {
        val baseBox = playerPoseBoxAtEye(origin)
        val steps = max(1, ceil(maxDist / 0.6).toInt())
        for (i in 1..steps) {
            val dist = maxDist * i / steps
            val probe = baseBox.move(unitDir.scale(dist)).inflate(0.1, 0.05, 0.1)
            if (hasFlightCollision(probe)) return maxDist * (i - 1) / steps
        }
        return maxDist
    }

    private fun NonNullContext.ceilingClearanceAbove(pos: Vec3, maxCheck: Double): Double {
        val box = playerPoseBoxAtPosition(pos)
        val steps = max(1, ceil(maxCheck / 0.4).toInt())
        for (i in 1..steps) {
            val lift = maxCheck * i / steps
            val probe = box.move(0.0, lift, 0.0).inflate(0.05, 0.0, 0.05)
            if (hasFlightCollision(probe)) return lift
        }
        return maxCheck
    }

    private fun NonNullContext.findNearbyOpenTakeoffPoint(): Vec3? {
        val origin = player.position()
        val baseBlock = BlockPos.containing(origin)
        var best: Vec3? = null
        var bestScore = Double.POSITIVE_INFINITY
        for (radius in 2..10 step 2) {
            for (i in 0 until 12) {
                val angle = i * (PI / 6.0)
                val x = baseBlock.x + Mth.floor(cos(angle) * radius)
                val z = baseBlock.z + Mth.floor(sin(angle) * radius)
                // 在当前高度附近搜索可站立/可游出且上方净空 >= 4 格的开阔点
                for (dy in -1..2) {
                    val y = baseBlock.y + dy
                    val footPos = Vec3(x + 0.5, y.toDouble(), z + 0.5)
                    val standingBox = player.getDimensions(Pose.STANDING).makeBoundingBox(footPos)
                    if (hasFlightCollision(standingBox)) continue
                    if (ceilingClearanceAbove(footPos, 4.5) < 4.0) continue
                    val dist = origin.distanceTo(footPos)
                    if (dist < bestScore) {
                        bestScore = dist
                        best = footPos
                    }
                    break
                }
            }
            if (best != null) return best
        }
        return null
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

    private fun clearWorld() {
        resetAll(State.Takeoff)
        actedThisTick = false
        pendingRestoreChestOnDisable = false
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
        groundMoveYaw = null
        rocketTicks = 0
        flightBoostTicks = 0
        takeoffAirTicks = 0
        climbTicks = 0
        approachTicks = 0
        strikeTicks = 0
        pullOutTicks = 0
        diveFireworkUsed = false
        stuckTicks = 0
        stuckAnchorPos = null
        stuckAnchorTicks = 0
        escapeAim = null
        escapeTicks = 0
        pendingSpearSlot = -1
        pendingSpearUse = false
        pendingSpearRelease = false
        minStrikeDistance = Double.POSITIVE_INFINITY
        lastTargetHurtTime = 0
        kineticHitSignal.set(false)
        clearPendingHotbarAction()
        pendingSwapBackSlot = -1
        pendingSwapBackFromSlot = -1
        pendingBackpackElytra = false
        clearAvoidancePoint()
        approachOffset = null
        approachColumn = null
        approachTargetId = -1
        predictor.reset()
        pathfinder.clear()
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

    private const val CLIMB_TIMEOUT_TICKS = 25
    private const val APPROACH_TIMEOUT_TICKS = 90
    private const val MIN_SPEAR_PREP_DISTANCE = 14.0
    private const val PREDICTION_TICKS = 4
    private const val OBSTACLE_LOOKAHEAD = 10.0
    private const val OBSTACLE_CLEARANCE = 1.5
    private const val PATH_NODE_SPACING = 0.5
    private const val PATH_MAX_NODES = 8000

    private val ARMOR_SLOTS = arrayOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)

    private data class PathObstacle(val distance: Double, val bounds: AABB, val direction: Vec3)

}
