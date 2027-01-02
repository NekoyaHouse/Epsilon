package com.github.epsilon.modules.impl.combat.elytracombat

import com.github.epsilon.debugbridge.ModuleDebugBuilder
import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
import com.github.epsilon.kernel.gameplay.player.PlayerUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.RaycastUtils
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.managers.EntityPredictionManager
import com.github.epsilon.managers.MultiActionsManager
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.combat.elytracombat.helper.*
import com.github.epsilon.modules.impl.movement.elytrafly.ElytraFly
import com.github.epsilon.modules.impl.movement.elytrafly.GrimFireworkBox
import com.github.epsilon.settings.ViaVersionComparison
import com.github.epsilon.settings.group
import com.github.epsilon.settings.viaOnly
import net.minecraft.SharedConstants
import net.minecraft.core.component.DataComponents
import net.minecraft.network.protocol.game.ServerboundAttackPacket
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket
import net.minecraft.tags.ItemTags
import net.minecraft.util.Mth
import net.minecraft.util.Util
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.MaceItem
import net.minecraft.world.item.component.AttackRange
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.CollisionContext
import java.util.*
import kotlin.math.acos

object ElytraMace : Module("Elytra Mace", Category.COMBAT) {

    private val targets = MaceTargets(this)

    private val smart by boolSetting("Smart", true)
    private val breakShield by boolSetting("Break Shield", true)
    private val height by doubleSetting("Height", 15.0, 5.0..30.0, 0.5)
    private val angle by doubleSetting("Angle", 75.0, 45.0..90.0, 1.0)
    private val rotationSpeed by intSetting("Rotation Speed", 180, 10..180, 10)
    private val stopSprinting by boolSetting("Stop Sprinting", true)
    private val cancelInput by boolSetting("Cancel Input", true)

    private val flight = settingGroup("Flight")
    private val fakeFly by boolSetting("Fake Fly", false).group(flight)
    private val fireworkControl by boolSetting("Firework Control", false, { !control }).group(flight)
    private val noSwap by boolSetting("No Swap", false, { !fakeFly }).group(flight)
    private val viaPosRot by boolSetting("Via PosRot", true).viaOnly(
        ViaVersionComparison.LESS_OR_EQUAL, "1.20.6"
    ).group(flight)
    private val control by boolSetting("Control", false).group(flight)
    private val speed by doubleSetting("Speed", 1.6, 0.1..10.0, 0.1, { control }).group(flight)
    private val verticalSpeed by doubleSetting("VSpeed", 0.6, 0.0..15.0, 0.1, { control }).group(flight)
    private val glide by doubleSetting("Glide", 0.0, 0.0..5.0, 0.01, { control }).group(flight)
    private val earlySwap by boolSetting("Early Swap", false, { !fakeFly && !noSwap }).group(flight)

    private val useFakeFly get() = fakeFly || (ElytraFly.isEnabled && ElytraFly.isFakeFlySettingEnabled())
    private val useFireworkControl get() = !control && (fireworkControl || (ElytraFly.isEnabled && ElytraFly.usesGrimBoost()))
    private val useNoSwap get() = !useFakeFly && noSwap

    fun wantsFakeFly() = isEnabled && fakeFly
    fun wantsFireworkControl() = isEnabled && !control && fireworkControl
    fun wantsViaPosRot() = isEnabled && viaPosRot
    fun isPiloting() = isEnabled && target != null

    // 手动输入和配置导入可以超出滑块范围，转向和轨迹推演都需要正的角速度。
    private val turnRate get() = rotationSpeed.coerceAtLeast(1).toDouble()

    private enum class Stage {
        CLIMB,
        DIVE,
        FOLLOW_UP
    }

    private const val RESTORE_GLIDE_TICKS = 3
    private const val STRIKE_RECOVERY_MS = 500L
    private const val FLIGHT_GRACE_MS = 100L
    private const val BOOST_INTERVAL_MS = 400L
    private const val BOOST_GRACE_MS = 500L

    private val equipment = ElytraEquipment { prepareInventoryClick() }
    private val planner = MaceStrikePlanner()
    private var target: LivingEntity? = null
    internal var attacking: LivingEntity? = null
        private set
    private var stage = Stage.CLIMB
    internal val striking get() = stage != Stage.CLIMB
    private var retrySwapLeadTicks = 0
    private var intercept: MaceIntercept? = null
    private var lastSentY = Double.NaN
    private var sentFallDistance = 0.0
    private var movement: Vec3? = null
    private var jumpOverride: Boolean? = null
    private var pendingGlideTicks = 0
    private var waitingForImpact = false
    private var waitingForGlideEnd = false
    private var recoveryUntil = 0L
    private var climbStartTick = 0

    // 烟花实体可能在换装后才同步。一次攻击结束不应清空助推冷却。
    private var lastBoost = -1000L
    private var lastFlight = -1000L
    private var postBoostSlot: Int? = null
    private var multiActionRequestedThisTick = false

    override fun getInfo(): String? {
        val entity = target as? Player ?: return null
        return runSafe {
            String.format(
                Locale.ROOT,
                "%s, %.1f",
                entity.name.string,
                RotationUtils.getEyeDistanceToEntity(entity)
            )
        }
    }

    override fun collectDebugData(out: ModuleDebugBuilder) {
        out.put("stage", stage.name)
        out.put("fakeFly", useFakeFly)
        out.put("fireworkControl", useFireworkControl)
        out.put("noSwap", useNoSwap)
        out.put("viaPosRot", viaPosRot)
        out.put("chestSwapped", equipment.chestSwapped)
        out.put("sentFallDistance", sentFallDistance)
        out.put("waitingForImpact", waitingForImpact)
        out.put("waitingForGlideEnd", waitingForGlideEnd)
        out.put("hasTarget", target != null)
        target?.let { entity ->
            out.put("targetName", entity.name.string)
            runSafe {
                out.put("aboveTarget", player.y - entity.trackedBox().maxY)
                out.put("horizontalDistance", horizontalDistanceTo(entity))
            }
        }
    }

    init {
        onEnable {
            resetFlight()
            runSafe {
                equipment.restoreOriginal()
                target = targets.select(null)
            }
        }

        onDisable {
            resetFlight()
            ElytraFly.onCombatDisable()
            val waitingForRestore = runSafe {
                if (equipment.hasSwap) restoreEquipment()
                equipment.hasSwap
            } ?: false
            if (!waitingForRestore) releaseMultiActions()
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

        safeEventHandler<ClickEvent>(EventPriority.HIGH) {
            if (striking && equipment.chestSwapped) {
                while (mc.options.keyAttack.consumeClick()) {
                    // 在原版处理按键前排空本刻的左键连点。
                }
            }
        }

        safeEventHandler<PlayerTickEvent.Pre>(EventPriority.HIGH, alwaysListening = true) {
            jumpOverride = null
            postBoostSlot = null
            multiActionRequestedThisTick = false
            try {
                if (it.isCancelled) return@safeEventHandler
                if (isEnabled) prepareTick() else if (equipment.hasSwap) restoreEquipment()
                tickPendingGlide()
            } finally {
                if (!multiActionRequestedThisTick) {
                    releaseMultiActions()
                }
            }
        }

        handler<KeyboardInputEvent>(alwaysListening = true) { event ->
            jumpOverride?.let { event.jump = it }
        }

        handler<FallFlyingEvent.Movement>(EventPriority.LOW) { event ->
            movement?.let { event.movement = it }
        }

        safeEventHandler<PlayerTickEvent.Post>(alwaysListening = true) {
            val slot = postBoostSlot
            postBoostSlot = null
            if (!player.isFallFlying || player.onGround() || (!isEnabled && slot == null)) return@safeEventHandler
            val now = Util.getMillis()
            lastFlight = now
            if (slot == null || ElytraEquipment.handActionThisTick) return@safeEventHandler
            if (Inventory.isHotbarSlot(slot) && slot != player.inventory.selectedSlot) return@safeEventHandler
            // 若按当前下降速度下一刻就会触地，助推可能来不及同步。保留烟花和冷却给下次起飞。
            val dy = player.deltaMovement.y
            if (dy < 0.0 && hasGroundBelow(-dy)) return@safeEventHandler
            useRocket(slot, now)
        }

        safeEventHandler<ClientTickEvent.Post>(alwaysListening = true) {
            // 斧头直接切到重锤，连击结束或中断时才还原快捷栏。
            if (stage != Stage.FOLLOW_UP) equipment.restoreHotbarSlot()
        }

        safeEventHandler<PacketEvent.Send>(Int.MIN_VALUE) { event ->
            if (event.isCancelled) return@safeEventHandler
            val packet = event.packet
            if (packet is ServerboundMovePlayerPacket) return@safeEventHandler trackFallDistance(packet)
            if (packet !is ServerboundAttackPacket || attacking?.id != packet.entityId) return@safeEventHandler
            val weapon = player.mainHandItem
            when {
                ElytraEquipment.isMace(weapon) -> {
                    sentFallDistance = 0.0
                    finishStrike(smash = true)
                }

                weapon.`is`(ItemTags.AXES) -> stage = Stage.FOLLOW_UP
            }
        }
    }

    // 服务端收到任何上移都会清零下落距离。烟花短暂抬升时客户端仍可能保留旧值。
    private fun trackFallDistance(packet: ServerboundMovePlayerPacket) {
        val y = packet.getY(lastSentY)
        val drop = lastSentY - y
        sentFallDistance = if (!packet.isOnGround && drop >= 0.0) sentFallDistance + drop else 0.0
        lastSentY = y
    }

    private fun clearWorld() {
        resetFlight()
        equipment.clear()
        ElytraFly.onCombatDisable()
        multiActionRequestedThisTick = false
        MultiActionsManager.cancel(this)
    }

    private fun NonNullContext.prepareInventoryClick(): Boolean {
        if (!stopSprinting && !cancelInput) return true

        if (MultiActionsManager.isReadyForAction(player, stopSprinting, cancelInput)) {
            if (stopSprinting) {
                MultiActionsManager.holdSprintUntilTickEnd(this@ElytraMace)
            }
            return true
        }

        holdMultiActions()
        return false
    }

    private fun holdMultiActions() {
        if (!stopSprinting && !cancelInput) return
        multiActionRequestedThisTick = true
        if (stopSprinting) {
            MultiActionsManager.requestStopSprinting(this)
        }
        if (cancelInput) {
            MultiActionsManager.requestCancelInput(this)
        }
    }

    private fun releaseMultiActions() {
        MultiActionsManager.releaseStopSprinting(this)
        MultiActionsManager.releaseCancelInput(this)
    }

    private fun resetFlight() {
        target = null
        resetApproach()
        lastSentY = Double.NaN
        sentFallDistance = 0.0
        movement = null
        jumpOverride = null
        pendingGlideTicks = 0
        waitingForImpact = false
        waitingForGlideEnd = false
        recoveryUntil = 0L
        climbStartTick = 0
        lastBoost = -1000L
        lastFlight = -1000L
        postBoostSlot = null
    }

    private fun resetApproach() {
        intercept = null
        retrySwapLeadTicks = 0
        endDive()
    }

    private fun endDive() {
        if (stage != Stage.CLIMB) climbStartTick = 0
        stage = Stage.CLIMB
        planner.reset()
    }

    private fun finishStrike(retryLeadTicks: Int = 0, smash: Boolean = false) {
        endDive()
        intercept?.finishStrike()
        retrySwapLeadTicks = retryLeadTicks
        waitingForImpact = smash && !control && !useFakeFly && !useNoSwap
        waitingForGlideEnd = false
        recoveryUntil = Util.getMillis() + STRIKE_RECOVERY_MS
    }

    private fun NonNullContext.restoreEquipment() {
        if (!player.isAlive || !equipment.canSwap()) return
        val gliding = equipment.wearingElytra()
        equipment.restoreOriginal()
        if (!gliding && equipment.wearingElytra()) pendingGlideTicks = RESTORE_GLIDE_TICKS
    }

    private fun NonNullContext.waitingForLanding(recovering: Boolean): Boolean {
        // 两刻内就要落地时，提前开翼会被残留烟花抬起，提前起跳又会被重击回传的速度打断。
        // 重击同步后竖直速度转正。下方已有足够空间时直接开翼，不等落地。
        val dy = player.deltaMovement.y
        waitingForImpact =
            recovering && waitingForImpact && dy <= 0.0 && (player.onGround() || hasGroundBelow(-dy * 2.0))
        // 普通起飞也要等触地前的滑翔标记清除，否则会在重新开翼前点燃烟花。
        // 击后恢复期间即使被残余烟花短暂抬起，也要等旧滑翔结束。
        waitingForGlideEnd = player.isFallFlying && (player.onGround() || (recovering && waitingForGlideEnd))
        return waitingForImpact || waitingForGlideEnd
    }

    private fun NonNullContext.hasGroundBelow(distance: Double) =
        !level.noBlockCollision(player, player.boundingBox.expandTowards(0.0, -distance, 0.0))

    // 原版只在跳跃键按下的那一刻尝试开翼。按住时先松开，不能开翼时不接管输入。
    private fun NonNullContext.glideInput(allowNearGround: Boolean): Boolean? {
        if (!player.canGlide() || player.isInLiquid || player.onClimbable()) return null
        if (!allowNearGround && hasGroundBelow(0.1)) return null
        return !player.input.keyPresses.jump() && !player.lastSentInput.jump()
    }

    private fun NonNullContext.tickPendingGlide() {
        if (pendingGlideTicks <= 0 || jumpOverride != null) return
        if (!player.isFallFlying) {
            if (equipment.wearingElytra()) jumpOverride = glideInput(allowNearGround = true)
            if (jumpOverride == null) {
                pendingGlideTicks = 0
                return
            }
        }
        if (player.deltaMovement.y < -0.5) {
            steerUp()
            // 连击中断时没有重锤清除摔落距离。恢复滑翔的第一刻最多补一次烟花。
            val projectedFall = player.fallDistance - player.deltaMovement.y * RESTORE_GLIDE_TICKS
            if (pendingGlideTicks == RESTORE_GLIDE_TICKS && projectedFall > player.maxFallDistance &&
                !ElytraEquipment.handActionThisTick && !hasAttachedRocket()
            ) queueLaunchRocket()
        }
        pendingGlideTicks--
    }

    private fun NonNullContext.prepareTick() {
        movement = null
        if (!player.isAlive || player.isSpectator || player.isPassenger || player.abilities.flying || !equipment.canSwap()) {
            resetApproach()
            return
        }

        val entity = targets.select(target)
        val weapon = entity?.let { weaponSlot(it) }
        if (entity !== target || weapon == null) {
            if (striking && player.isFallFlying) pendingGlideTicks = RESTORE_GLIDE_TICKS
            target = entity
            resetApproach()
        }
        if (entity == null || weapon == null) {
            if (useFakeFly) {
                if (equipment.hasSwap) equipment.restoreOriginal()
            } else if (equipment.restoreElytra()) {
                pendingGlideTicks = RESTORE_GLIDE_TICKS
            }
            return
        }

        intercept = trackFlight(entity)
        val now = Util.getMillis()
        // 攻击包会同步切回爬升阶段。本刻就要还原鞘翅，不能等到下一刻。
        if (striking) strike(entity, weapon)
        if (!striking && !prepareLaunch(now)) return

        if (player.isFallFlying) lastFlight = now
        if (!useFakeFly && !useNoSwap && equipment.chestSwapped) {
            holdStrike(entity, player.inventory.getItem(weapon))
            return
        }
        val startingGlide = jumpOverride == true || (useFakeFly && (ElytraFly.isFakeFlyGliding() || ElytraFly.isFakeFlyEquipping()))
        if (!startingGlide && now - lastFlight >= FLIGHT_GRACE_MS) return endDive()
        if (striking && !useFakeFly && !equipment.wearingElytra()) return endDive()
        fly(entity, weapon, now, startingGlide)
    }

    private fun NonNullContext.prepareLaunch(now: Long): Boolean {
        if (useFakeFly) {
            if (equipment.hasSwap) equipment.restoreOriginal()
            if (!ElytraFly.hasFakeFlyElytra()) return false
            pendingGlideTicks = 0
            val recovering = now < recoveryUntil
            if (waitingForLanding(recovering)) {
                jumpOverride = false
                steerUp()
                return false
            }
            if (player.onGround()) {
                if (recovering || control || useFireworkControl || equipment.rocketSlot() != null) {
                    jumpOverride = !player.input.keyPresses.jump()
                }
                return false
            }
            if (!player.isFallFlying) ElytraFly.requestFakeFlyDeploy()
            return true
        }
        equipment.restoreElytra()
        if (!equipment.equipElytra()) return false
        pendingGlideTicks = 0
        val recovering = now < recoveryUntil
        if (waitingForLanding(recovering)) {
            jumpOverride = false
            steerUp()
            return false
        }
        if (player.onGround()) {
            if (recovering || control || useFireworkControl || equipment.rocketSlot() != null) {
                jumpOverride = !player.input.keyPresses.jump()
            }
            return false
        }
        if (!player.isFallFlying) jumpOverride = glideInput(allowNearGround = recovering)
        return true
    }

    private fun NonNullContext.fly(entity: LivingEntity, weapon: Int, now: Long, startingGlide: Boolean) {
        val above = player.y - entity.trackedBox().maxY
        if (!striking) {
            if (climbStartTick == 0) climbStartTick = player.tickCount
            val climbTicks = (player.tickCount - climbStartTick).coerceAtLeast(0)
            val diveHeight = intercept?.diveHeight(
                height, control, useFireworkControl, horizontalDistanceTo(entity), climbTicks
            ) ?: if (useFireworkControl) minOf(height, 7.5) else height
            // 目标尚在受击无敌帧内时多爬升数刻攒高落差，避免俯冲白打无敌帧。
            val hurtBlocked = (useFakeFly || useNoSwap) && entity.hurtTime > 4
            if (!hurtBlocked && (above > diveHeight || targets.hasOverheadCollision())) stage = Stage.DIVE
        }
        val attached = !control && (hasAttachedRocket() || (useFireworkControl && ElytraFly.hasFirework))
        val sinceBoost = now - lastBoost
        // Control 直接给出每刻位移，普通飞行只在现有惯性不够时补推。
        val canBoost = !control && !attached && !ElytraEquipment.handActionThisTick && sinceBoost >= BOOST_INTERVAL_MS
        if (striking) {
            // 甲飞俯冲临近命中且已攒够下落距离时不再补烟花，避免命中刻触发重开鞘翅。
            val closeForFakeSmash = useFakeFly && sentFallDistance > MaceItem.SMASH_ATTACK_FALL_THRESHOLD &&
                    standingEye().distanceTo(entity.trackedBox().center) < 9.0
            val rocket = if (canBoost && !closeForFakeSmash && player.isFallFlying) equipment.rocketSlot() else null
            val boosted = !control && (attached || sinceBoost < BOOST_GRACE_MS)
            val aim = prepareDive(entity, weapon, above, boosted, rocket != null) ?: return
            if (rocket != null && (useFireworkControl || intercept == null || !canCoast(aim))) useRocket(rocket, now)
        } else {
            val keepLift = !attached && now < recoveryUntil + BOOST_INTERVAL_MS
            climb(entity, keepLift, canBoost && (startingGlide || player.isFallFlying))
        }
    }

    // 沿目标方向已有足够速度且侧滑很小时先滑行。急转和侧向规避需要烟花修正惯性。
    private fun NonNullContext.canCoast(aim: Rotation): Boolean {
        val velocity = player.deltaMovement
        val forward = velocity.dot(Vec3.directionFromRotation(aim.pitch, aim.yaw))
        return forward >= 1.0 && velocity.lengthSqr() - forward * forward <= 0.8 * 0.8
    }

    private fun NonNullContext.useRocket(slot: Int, now: Long) {
        val fired = when {
            useFakeFly -> ElytraFly.fireRocketInFakeFly(slot, useViaPosRot = viaPosRot)
            viaPosRot && RotationManager.isActive() -> withViaPosRot(
                RotationManager.getRotation(), RotationManager.getLastRotation()
            ) { equipment.useRocket(slot) }

            else -> equipment.useRocket(slot)
        }
        if (fired) {
            lastBoost = now
            emitDebugEvent("rocket_boost") {
                put("stage", stage.name)
                put("fakeFly", useFakeFly)
                put("viaPosRot", viaPosRot)
            }
        }
    }

    // 爬升时先切槽，移动后仍在空中滑翔才使用烟花，避免在触地当刻消耗助推。
    private fun NonNullContext.queueLaunchRocket() {
        val slot = equipment.rocketSlot() ?: return
        if (useFakeFly) {
            useRocket(slot, Util.getMillis())
            return
        }
        if (!Inventory.isHotbarSlot(slot) || equipment.selectHotbarSlot(slot)) postBoostSlot = slot
    }

    private fun NonNullContext.trackFlight(entity: LivingEntity): MaceIntercept? {
        if (!smart || entity !is Player || entity.onGround()) return null
        val flight = intercept ?: if (EntityPredictionManager.isAirborneFlying(entity, player.tickCount)) {
            MaceIntercept(entity)
        } else return null
        return flight.takeIf { it.update(player.tickCount) }
    }

    private fun NonNullContext.climb(entity: LivingEntity, keepLift: Boolean, canBoost: Boolean) {
        val climbTicks = if (climbStartTick == 0) 0 else (player.tickCount - climbStartTick).coerceAtLeast(0)
        val air = intercept?.climb(
            if (useFakeFly) standingEye() else player.eyePosition,
            player.deltaMovement,
            RotationManager.getLastRotation().yaw,
            angle.toFloat(),
            flightControl(),
            useFireworkControl,
            climbTicks,
            player.boundingBox,
            player.tickCount,
        )
        val aim = air?.rotation ?: climbAim(entity, keepLift)
        if (air != null) movement = air.controlVelocity
        steer(aim)
        if (canBoost) {
            val needsLift = useFireworkControl || player.deltaMovement.y < -0.35 || hasGroundBelow(3.0)
            if (needsLift || (air?.keepMomentum != true && !canCoast(aim))) queueLaunchRocket()
        }
    }

    private fun NonNullContext.climbAim(entity: LivingEntity, keepLift: Boolean): Rotation {
        val aim = RotationUtils.calculate(player.eyePosition, entity.top())
        val horizontal = horizontalDistanceTo(entity)
        if (horizontal < 12.0) aim.yaw = Mth.wrapDegrees(aim.yaw + 180f)
        // 贴地起飞时烟花可能撞上目标提前消失。尚无助推时保留升力，避免补发前再次落地。
        val lowLaunch = keepLift && !control && hasGroundBelow(2.0)
        aim.pitch = when {
            lowLaunch -> -30f
            useFireworkControl -> GrimFireworkBox.optimalClimbPitch(aim.yaw)
            else -> -angle.toFloat()
        }
        if (control) movement = controlMovement(aim, horizontal)
        return aim
    }

    private fun NonNullContext.prepareDive(
        entity: LivingEntity,
        weapon: Int,
        above: Double,
        rocketActive: Boolean,
        canBoost: Boolean
    ): Rotation? {
        val stack = player.inventory.getItem(weapon)
        val range = player.getAttackRangeWith(stack)
        val reach = attackReach(range)
        val needsAxe = stack.`is`(ItemTags.AXES)
        // 服务端下一刻检查胸甲，再把滑翔标记同步回来。空战至少预留一次对方的位置更新。
        val air = intercept
        val latencyTicks = Math.ceilDiv(PlayerUtils.getPing(player), SharedConstants.MILLIS_PER_TICK)
        val lead = (if (earlySwap) 3 else 2) + maxOf(latencyTicks, air?.updateInterval ?: 0)
        val swapLeadTicks = maxOf(lead, retrySwapLeadTicks).coerceIn(2, MaceStrikePlanner.MAX_SWAP_LEAD_TICKS)
        val plan = when {
            air != null && !needsAxe && RaycastUtils.canSeePointFrom(
                if (useFakeFly) standingEye() else player.eyePosition, air.box.center
            ) ->
                air.dive(
                    player.eyePosition, standingEye(), player.deltaMovement,
                    RotationManager.getLastRotation().yaw, reach, swapLeadTicks, rocketActive, useFireworkControl
                )

            smart -> planStrike(entity, reach, rocketActive || canBoost, needsAxe, swapLeadTicks)
            else -> null
        }
        val aim = plan?.rotation ?: MaceStrikePlanner.aim(
            entity.top().subtract(player.eyePosition), RotationManager.getLastRotation().yaw, downOnly = false
        )
        if (!player.isUsingItem) {
            val imminent = if (plan != null) plan.hitTicks <= swapLeadTicks else {
                val descent = maxOf(0.0, -player.deltaMovement.y) * swapLeadTicks
                above <= reach + descent + (if (control) verticalSpeed else 0.0) &&
                        horizontalDistanceTo(entity) <= reach + player.deltaMovement.horizontalDistance() * swapLeadTicks
            }
            if (imminent || range.isInRange(player, entity.trackedBox(), 0.0)) {
                if (useFakeFly) {
                    // 甲飞模式下胸甲已穿戴，无需切甲；临近命中时抑制主动重开鞘翅，避免命中刻处于服务端滑翔状态。
                    ElytraFly.suppressFakeFlyRedeploy()
                    val strikeRotation = if (viaPosRot) aim else strikeAim(entity, stack)
                    steer(strikeRotation)
                    if (control) {
                        movement = plan?.controlVelocity ?: controlMovement(aim, horizontalDistanceTo(entity))
                    }
                    return null
                }
                if (useNoSwap) {
                    // 不切甲模式保持鞘翅飞行，命中刻通过 START_FALL_FLYING 开关包触发重锤。
                    val strikeRotation = if (viaPosRot) aim else strikeAim(entity, stack)
                    steer(strikeRotation)
                    if (control) {
                        movement = plan?.controlVelocity ?: controlMovement(aim, horizontalDistanceTo(entity))
                    }
                    return strikeRotation
                }
                if (equipment.prepareStrike()) {
                    emitDebugEvent("prepare_strike") {
                        put("swapLeadTicks", swapLeadTicks)
                        plan?.let { put("planHitTicks", it.hitTicks) }
                        put("latencyTicks", latencyTicks)
                        put("needsAxe", needsAxe)
                    }
                    holdStrike(entity, stack, aim)
                    return null
                }
            }
        }
        steer(aim)
        if (control) {
            movement = plan?.controlVelocity ?: controlMovement(aim, horizontalDistanceTo(entity))
        }
        return aim
    }

    private fun NonNullContext.steer(aim: Rotation) {
        RotationManager.setRotations(aim, turnRate, RotationPriority.Highest)
    }

    private fun NonNullContext.steerUp() = steer(Rotation(RotationManager.getLastRotation().yaw, -angle.toFloat()))

    // 换装当刻重锤沿用俯冲角，破盾则立即瞄准。后续每刻按新位置修正。
    private fun NonNullContext.holdStrike(entity: LivingEntity, stack: ItemStack, diveAim: Rotation? = null) {
        jumpOverride = false
        holdMultiActions()
        if (control && intercept != null && (diveAim != null || player.isFallFlying)) movement =
            controlledApproach(entity)
        // Via <= 1.20.6 下攻击包通过 PosRot 瞬时切视角并还原，非滑翔阶段不必覆盖转向触发 MovementFix 偏航。
        if (viaPosRot && !player.isFallFlying) return
        steer(if (diveAim != null && !stack.`is`(ItemTags.AXES)) diveAim else strikeAim(entity, stack))
    }

    private fun NonNullContext.horizontalDistanceTo(entity: LivingEntity) =
        Mth.length(entity.x - player.x, entity.z - player.z)

    private fun LivingEntity.top() = Vec3(x, getY(1.0), z)

    private fun NonNullContext.standingEye() =
        player.position().add(0.0, player.getEyeHeight(Pose.STANDING).toDouble(), 0.0)

    private fun LivingEntity.trackedBox() = intercept?.box ?: boundingBox

    private fun LivingEntity.lastStep() = position().subtract(xOld, yOld, zOld)

    private fun LivingEntity.nextBox() = intercept?.nextBox() ?: if (x == xOld && y == yOld && z == zOld) {
        boundingBox
    } else {
        boundingBox.move(lastStep())
    }

    private fun flightControl() = if (control) MaceStrikePlanner.Control(speed, verticalSpeed, glide) else null

    // 换装后到退出滑翔之间仍可能受到烟花加速，Control 模式继续按设定速度下降。
    private fun NonNullContext.controlledApproach(entity: LivingEntity): Vec3 {
        val delta = entity.nextBox().center.subtract(player.position()).horizontal()
        return delta.normalize().scale(minOf(speed, 1.0, delta.length())).add(0.0, -verticalSpeed, 0.0)
    }

    // 转向在本刻移动后同步，按下一刻的视点和目标位置瞄准。
    private fun NonNullContext.strikeAim(entity: LivingEntity, stack: ItemStack): Rotation {
        val eye = standingEye()
        val box = entity.nextBox()
        val yaw = RotationManager.getLastRotation().yaw
        // 烟花控制下本刻速度直接沿转向方向推进，从当前站立视点直指下一刻目标中心即可共线命中。
        val nextEye = if (useFireworkControl && ElytraFly.hasFirework && movement == null) {
            eye
        } else {
            eye.add(movement ?: player.deltaMovement)
        }
        // 破盾后正好掠过头顶时，垂直向下就能接锤。追着箱体中心转身会错过这一刻。
        if (stage == Stage.FOLLOW_UP && nextEye.y > box.maxY && box.contains(nextEye.x, box.minY, nextEye.z)) {
            return Rotation(yaw, 90f)
        }
        if (stage == Stage.DIVE && stack.`is`(ItemTags.AXES)) {
            val reach = attackReach(player.getAttackRangeWith(stack))
            // 斧击前放缓俯冲，但保留向下的角度，避免烟花把下降速度降到原版的 0.5 阈值以下。
            if (box.distanceToSqr(nextEye) > reach * reach) {
                val approach = MaceStrikePlanner.aim(box.center.add(0.0, reach, 0.0).subtract(eye), yaw)
                // 转速较低时，拉平后还要能在下一刻转回斧击角度。
                val center = box.center.add(entity.lastStep())
                val strike = MaceStrikePlanner.aim(center.subtract(nextEye.add(player.deltaMovement)), yaw)
                approach.pitch = maxOf(approach.pitch, 20f, strike.pitch - turnRate.toFloat())
                return approach
            }
        }
        // 滑翔俯冲阶段必须保持俯仰角 >= 0（烟花控制下至少保持轻微向下），否则任一刻 vy > 0 都会在服务端瞬间清零 fallDistance。
        val aim = MaceStrikePlanner.aim(
            box.center.subtract(nextEye),
            yaw,
            downOnly = intercept != null && player.isFallFlying
        )
        if (useFireworkControl && player.isFallFlying && aim.pitch < 6f) {
            aim.pitch = 6f
        }
        return aim
    }

    private fun NonNullContext.planStrike(
        entity: LivingEntity,
        reach: Double,
        rocketActive: Boolean,
        needsAxe: Boolean,
        swapLeadTicks: Int,
    ): MaceStrikePlanner.Plan? {
        val dimensions = player.getDimensions(Pose.FALL_FLYING)
        val input = MaceStrikePlanner.Flight(
            position = player.position(),
            velocity = player.deltaMovement,
            fallDistance = player.fallDistance,
            lastRotation = RotationManager.getLastRotation(),
            rotationSpeed = turnRate,
            body = dimensions.makeBoundingBox(Vec3.ZERO).inflate(0.1),
            eyeHeight = dimensions.eyeHeight().toDouble(),
            strikeEyeHeight = player.getDimensions(Pose.STANDING).eyeHeight().toDouble(),
            swapLeadTicks = swapLeadTicks,
            gravity = player.gravity,
            target = entity.position(),
            targetBox = entity.boundingBox,
            targetVelocity = entity.lastStep(),
            range = reach,
            needsAxe = needsAxe,
            control = flightControl(),
            rocket = !control && rocketActive,
        )
        val collision = CollisionContext.of(player)
        return planner.update(input) { pos ->
            val shape = level.getBlockState(pos).getCollisionShape(level, pos, collision)
            if (shape.isEmpty) emptyList() else shape.toAabbs().map { it.move(pos) }
        }
    }

    private fun controlMovement(aim: Rotation, horizontal: Double): Vec3 {
        val factor = 1.0 + minOf(0f, aim.pitch) / 90.0
        val step = if (striking) minOf(1.0, speed * factor, horizontal) else minOf(1.0, speed * factor)
        val motion = Vec3.directionFromRotation(0f, aim.yaw).scale(step)
        val dy = when {
            !striking -> verticalSpeed
            horizontal < speed * 3.0 -> -verticalSpeed
            else -> -glide
        }
        return motion.add(0.0, dy, 0.0)
    }

    private fun NonNullContext.strike(entity: LivingEntity, slot: Int) {
        val smashFallReady = sentFallDistance > MaceItem.SMASH_ATTACK_FALL_THRESHOLD
        val passed = intercept?.passed(standingEye(), smashFallReady) ?: (player.y < entity.y - entity.bbHeight)
        if (player.onGround() || passed) return finishStrike()
        if (ElytraEquipment.handActionThisTick || player.isUsingItem) return
        val stack = player.inventory.getItem(slot)
        val swapMode = !useFakeFly && !useNoSwap
        if (swapMode) {
            if (!equipment.chestSwapped) return
            if (equipment.ticksSinceSwap() <= 0) return
        }
        val ready = when {
            useFakeFly -> smashFallReady && (
                if (player.isFallFlying) ElytraFly.canSmashInFakeFly(player.tickCount)
                else MaceItem.canSmashAttack(player)
            )

            useNoSwap -> smashFallReady && (player.isFallFlying || MaceItem.canSmashAttack(player))
            else -> MaceItem.canSmashAttack(player) && smashFallReady
        }
        // 甲飞/不切甲空战中，目标仍处于受击无敌帧时暂不出手，避免白白清空下落距离且无伤害。
        if (!swapMode && ready && entity.hurtTime > 1 && ElytraEquipment.isMace(stack)) return
        val range = if (ready) player.getAttackRangeWith(stack) else null
        val snapAim = if (viaPosRot) instantStrikeAim(entity) else null
        val hitRotation = snapAim ?: RotationManager.getLastRotation()
        if (useFakeFly && smashFallReady && player.getAttackRangeWith(stack).isInRange(player, entity.trackedBox(), 1.5)) {
            ElytraFly.suppressFakeFlyRedeploy()
        }
        if (range == null || !canHit(entity, range, hitRotation)) {
            if (!swapMode) return
            val path = player.boundingBox.expandTowards(player.deltaMovement.scale(2.0))
            if (level.noBlockCollision(player, path)) return
            // 已经退出滑翔且下一刻能直接命中时，保留落地前最后一次机会。出手前仍会重新验算射线。
            if (range != null && ElytraEquipment.isMace(stack) && canReachNextTick(entity, range)) return
            val syncing = player.isFallFlying || player.pose == Pose.FALL_FLYING
            val elapsed = equipment.ticksSinceSwap()
            emitDebugEvent("strike_abort") {
                put("syncing", syncing)
                put("elapsed", elapsed)
                put("sentFallDistance", sentFallDistance)
            }
            finishStrike(if (syncing) elapsed + 1 else 0)
            return
        }
        val before = stage
        equipment.withItem(slot, mainHandOnly = true) { hand ->
            val weapon = player.mainHandItem
            if (!ItemStack.isSameItem(weapon, stack) || !weapon.isItemEnabled(level.enabledFeatures()) ||
                player.cannotAttackWithItem(weapon, 0)
            ) {
                return@withItem false
            }
            val fallBeforeHit = sentFallDistance
            val needsPacketToggle = useNoSwap && player.isFallFlying && ElytraEquipment.isMace(weapon)
            val performAttack = {
                if (needsPacketToggle) {
                    connection.send(
                        ServerboundPlayerCommandPacket(player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING)
                    )
                }
                attacking = entity
                try {
                    gameMode.attack(player, entity)
                } finally {
                    attacking = null
                }
                if (stage != before) {
                    SwingMode.Both.attackSwing(hand)
                }
                if (needsPacketToggle) {
                    connection.send(
                        ServerboundPlayerCommandPacket(player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING)
                    )
                }
            }
            if (snapAim != null) {
                val restore = if (RotationManager.isActive()) RotationManager.getLastRotation()
                else Rotation(player.yRot, player.xRot)
                withViaPosRot(snapAim, restore, performAttack)
            } else {
                performAttack()
            }
            if (stage == before) return@withItem false
            emitDebugEvent("strike_attack") {
                put("weapon", if (ElytraEquipment.isMace(weapon)) "mace" else "axe")
                put("sentFallDistance", fallBeforeHit)
                put("fakeFly", useFakeFly)
                put("noSwap", useNoSwap)
                put("viaPosRot", viaPosRot)
            }
            true
        }
    }

    private fun NonNullContext.instantStrikeAim(entity: LivingEntity): Rotation {
        val eye = if (useFakeFly) standingEye() else player.eyePosition
        return MaceStrikePlanner.aim(entity.trackedBox().center.subtract(eye), RotationManager.getLastRotation().yaw)
    }

    private fun NonNullContext.attackReach(range: AttackRange) =
        minOf(range.effectiveMaxRange(player).toDouble(), player.entityInteractionRange())

    private fun NonNullContext.canReachNextTick(entity: LivingEntity, range: AttackRange): Boolean {
        if (!level.noBlockCollision(player, player.boundingBox.expandTowards(player.deltaMovement))) return false
        val eye = standingEye().add(player.deltaMovement)
        val center = entity.nextBox().center
        return eye.closerThan(center, attackReach(range)) && RaycastUtils.canSeePointFrom(eye, center)
    }

    private fun NonNullContext.canHit(entity: LivingEntity, range: AttackRange, rotation: Rotation): Boolean {
        val reach = attackReach(range)
        val minimum = range.effectiveMinRange(player)
        val ray = Entity.calculateViewVector(rotation.pitch, rotation.yaw).normalize().scale(reach)
        val box = entity.trackedBox()
        fun hits(eye: Vec3): Boolean {
            if (box.contains(eye)) return minimum == 0f
            val hit = box.clip(eye, eye.add(ray)).orElse(null) ?: return false
            return hit.closerThan(eye, reach) && eye.distanceTo(hit) >= minimum &&
                    RaycastUtils.canSeePointFrom(eye, hit)
        }

        // 甲飞下服务端姿态为 STANDING，以站立视点判定命中即可，避免被客户端 0.4 高度滑翔视点误拒。
        if (useFakeFly) return hits(standingEye())
        // 脱下鞘翅后客户端可能还在使用滑翔视点，两个视点都够得着才出手。
        if (!hits(player.eyePosition)) return false
        return player.getEyeHeight(Pose.STANDING) == player.eyeHeight || hits(standingEye())
    }

    private fun NonNullContext.weaponSlot(entity: LivingEntity): Int? {
        val mace = equipment.maceSlot() ?: return null
        if (!breakShield || entity !is Player || (stage == Stage.FOLLOW_UP && entity === target)) return mace
        val shield = entity.itemBlockingWith?.get(DataComponents.BLOCKS_ATTACKS) ?: return mace
        val facing = Entity.calculateViewVector(0f, entity.yHeadRot)
        val direction = player.position().subtract(entity.position()).horizontal().normalize()
        val angle = acos(direction.dot(facing).coerceIn(-1.0, 1.0))
        fun blocks(source: DamageSource) = shield.bypassedBy().orElse(null)?.contains(source.typeHolder()) != true &&
                shield.resolveBlockedDamage(source, 1f, angle).isPresent

        // 正面猛击会被挡住时，缺斧就暂缓俯冲，避免落地时吃到完整摔伤。
        if (!blocks(player.damageSources().mace(player))) return mace
        if (shield.disableCooldownScale() <= 0f) return null
        return equipment.findItem { axe ->
            axe.`is`(ItemTags.AXES) && (axe.get(DataComponents.WEAPON)?.disableBlockingForSeconds() ?: 0f) > 0f &&
                    axe.isItemEnabled(level.enabledFeatures()) && !player.cannotAttackWithItem(axe, 0) &&
                    blocks(axe.getDamageSource(player))
        }
    }

}
