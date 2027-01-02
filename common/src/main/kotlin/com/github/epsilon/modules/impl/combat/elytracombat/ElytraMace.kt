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
import com.github.epsilon.managers.MultiActionsManager
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.combat.elytracombat.helper.ElytraEquipment
import com.github.epsilon.modules.impl.combat.elytracombat.helper.MaceStrikePlanner
import com.github.epsilon.modules.impl.combat.elytracombat.helper.MaceTargets
import com.github.epsilon.modules.impl.combat.elytracombat.helper.hasAttachedRocket
import com.github.epsilon.settings.group
import net.minecraft.SharedConstants
import net.minecraft.core.component.DataComponents
import net.minecraft.network.protocol.game.ServerboundAttackPacket
import net.minecraft.tags.ItemTags
import net.minecraft.util.Mth
import net.minecraft.util.Util
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.effect.MobEffects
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
import kotlin.math.hypot

object ElytraMace : Module("Elytra Mace", Category.COMBAT) {

    private val targets = MaceTargets(this)

    private val smart by boolSetting("Smart", true)
    private val breakShield by boolSetting("Break Shield", true)
    private val height by doubleSetting("Height", 15.0, 5.0..30.0, 0.5)
    private val angle by doubleSetting("Angle", 75.0, 45.0..90.0, 1.0)
    private val stopSprinting by boolSetting("Stop Sprinting", true)
    private val cancelInput by boolSetting("Cancel Input", true)

    private val flight = settingGroup("Flight")
    private val control by boolSetting("Control", false).group(flight)
    private val speed by doubleSetting("Speed", 1.6, 0.1..10.0, 0.1, { control }).group(flight)
    private val verticalSpeed by doubleSetting("VSpeed", 0.6, 0.0..15.0, 0.1, { control }).group(flight)
    private val glide by doubleSetting("Glide", 0.0, 0.0..5.0, 0.01, { control }).group(flight)
    private val earlySwap by boolSetting("Early Swap", false).group(flight)

    private enum class Stage {
        CLIMB,
        DIVE,
        FOLLOW_UP
    }

    private const val RECOVERY_TICKS = 3
    // 换装后的轨迹只推演六刻，最后一刻留给破盾后的重锤。
    private const val MAX_SWAP_LEAD_TICKS = 5

    private val equipment = ElytraEquipment { prepareInventoryClick() }
    private val planner = MaceStrikePlanner()
    private var target: LivingEntity? = null
    internal var attacking: LivingEntity? = null
        private set
    private var stage = Stage.CLIMB
    internal val striking get() = stage != Stage.CLIMB
    private var retrySwapLeadTicks = 0
    private var movement: Vec3? = null
    private var jumpOverride: Boolean? = null
    private var pendingGlideTicks = 0
    private var retryUntil = 0L
    private var lastBoost = -1000L
    private var lastFlight = -1000L
    private var postBoostSlot: Int? = null
    private var multiActionRequestedThisTick = false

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
            clearDebugData()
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
            if (!player.isFallFlying || (!isEnabled && slot == null)) return@safeEventHandler
            val now = Util.getMillis()
            lastFlight = now
            if (slot == null) return@safeEventHandler
            if (slot != Inventory.SLOT_OFFHAND && slot != player.inventory.selectedSlot) return@safeEventHandler
            if (equipment.useRocket(slot)) {
                lastBoost = now
                emitDebugEvent("rocket_boost") {
                    put("slot", slot)
                    put("stage", stage.name)
                    put("launch", true)
                    put("y", player.y)
                    put("vy", player.deltaMovement.y)
                }
            }
        }

        safeEventHandler<ClientTickEvent.Post>(alwaysListening = true) {
            // 斧头直接切到重锤，连击结束或中断时才还原快捷栏。
            if (stage != Stage.FOLLOW_UP) equipment.restoreHotbarSlot()
        }

        safeEventHandler<PacketEvent.Send>(Int.MIN_VALUE) { event ->
            val attack = event.packet as? ServerboundAttackPacket ?: return@safeEventHandler
            if (event.isCancelled || attacking?.id != attack.entityId) return@safeEventHandler
            when {
                ElytraEquipment.isMace(player.mainHandItem) -> finishStrike(reason = "mace_hit")
                player.mainHandItem.`is`(ItemTags.AXES) -> setStage(Stage.FOLLOW_UP, "axe_hit")
            }
        }
    }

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
            .put("striking", striking)
            .put("chestSwapped", equipment.chestSwapped)
            .put("hasSwap", equipment.hasSwap)
            .put("pendingGlideTicks", pendingGlideTicks)
            .put("retrySwapLeadTicks", retrySwapLeadTicks)
            .put("jumpOverride", jumpOverride)
            .put("smart", smart)
            .put("control", control)
            .put("climbHeight", height)
            .put("climbAngle", angle)
            .vec3("controlMovement", movement)
            .rotation("lastRotation", RotationManager.getLastRotation())

        runSafe {
            out.put("wearingElytra", equipment.wearingElytra())
                .put("ticksSinceSwap", equipment.ticksSinceSwap())
                .put("hasAttachedRocket", hasAttachedRocket())
                .put("canSmashAttack", MaceItem.canSmashAttack(player))
                .put("fallDistance", player.fallDistance)
                .put("vy", player.deltaMovement.y)
                .put("horizontalSpeed", player.deltaMovement.horizontalDistance())
                .put("pose", player.pose.name)
                .put("fallFlying", player.isFallFlying)
                .put("onGround", player.onGround())

            val t = target
            if (t != null) {
                out.obj("target") {
                    put("entityId", t.id)
                    put("name", t.scoreboardName)
                    put("distance", player.distanceTo(t).toDouble())
                    put("horizontalDistance", t.position().subtract(player.position()).horizontalDistance())
                    put("above", player.y - t.boundingBox.maxY)
                    vec3("pos", t.position())
                }
            }
        }
    }

    private fun setStage(next: Stage, reason: String) {
        val previous = stage
        if (previous == next) return
        stage = next
        emitDebugEvent("stage_change") {
            put("from", previous.name)
            put("to", next.name)
            put("reason", reason)
            runSafe {
                put("y", player.y)
                put("vy", player.deltaMovement.y)
                put("fallDistance", player.fallDistance)
                target?.let { put("above", player.y - it.boundingBox.maxY) }
            }
        }
    }

    private fun clearWorld() {
        resetFlight()
        clearDebugData()
        equipment.clear()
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
        stage = Stage.CLIMB
        retrySwapLeadTicks = 0
        movement = null
        jumpOverride = null
        pendingGlideTicks = 0
        retryUntil = 0L
        lastBoost = -1000L
        lastFlight = -1000L
        postBoostSlot = null
        planner.reset()
    }

    private fun finishStrike(retryLeadTicks: Int = 0, reason: String = "finish") {
        val previousStage = stage
        stage = Stage.CLIMB
        retrySwapLeadTicks = retryLeadTicks
        retryUntil = Util.getMillis() + 500L
        lastBoost = -1000L
        planner.reset()
        emitDebugEvent("finish_strike") {
            put("reason", reason)
            put("previousStage", previousStage.name)
            put("retryLeadTicks", retryLeadTicks)
            runSafe {
                put("fallDistance", player.fallDistance)
                put("vy", player.deltaMovement.y)
                put("onGround", player.onGround())
                put("fallFlying", player.isFallFlying)
            }
        }
    }

    private fun NonNullContext.restoreEquipment() {
        if (!player.isAlive || !equipment.canSwap()) return
        val gliding = equipment.wearingElytra()
        equipment.restoreOriginal()
        if (!gliding && equipment.wearingElytra()) pendingGlideTicks = RECOVERY_TICKS
    }

    private fun NonNullContext.requestGlide(allowNearGround: Boolean = false): Boolean {
        if (player.onGround() || player.isFallFlying || player.abilities.flying ||
            player.isPassenger || player.isInLiquid || player.onClimbable() ||
            player.hasEffect(MobEffects.LEVITATION) || !equipment.wearingElytra() ||
            (!allowNearGround && !level.noBlockCollision(player, player.boundingBox.expandTowards(0.0, -0.1, 0.0)))
        ) return false

        val jumpHeld = player.input.keyPresses.jump() || player.lastSentInput.jump()
        jumpOverride = !jumpHeld
        return true
    }

    private fun NonNullContext.tickPendingGlide() {
        if (pendingGlideTicks <= 0 || jumpOverride != null) return
        if (!player.isFallFlying && !requestGlide(allowNearGround = true)) {
            pendingGlideTicks = 0
            return
        }
        if (player.deltaMovement.y < -0.5) {
            steer(Rotation(RotationManager.getLastRotation().yaw, -angle.toFloat()))
            // 连击中断时没有重锤清除摔落距离。恢复滑翔的第一刻最多补一次烟花。
            val projectedFall = player.fallDistance - player.deltaMovement.y * RECOVERY_TICKS
            if (pendingGlideTicks == RECOVERY_TICKS && projectedFall > player.maxFallDistance &&
                !ElytraEquipment.handActionThisTick && !hasAttachedRocket()
            ) queueLaunchRocket()
        }
        pendingGlideTicks--
    }

    private fun NonNullContext.prepareTick() {
        movement = null
        if (!player.isAlive || player.isSpectator || player.isPassenger || player.abilities.flying || !equipment.canSwap()) {
            stage = Stage.CLIMB
            planner.reset()
            return
        }

        val entity = targets.select(target)
        val weapon = entity?.let { weaponSlot(it) }
        if (entity !== target || weapon == null) {
            if (striking && player.isFallFlying) pendingGlideTicks = RECOVERY_TICKS
            target = entity
            stage = Stage.CLIMB
            retrySwapLeadTicks = 0
            planner.reset()
        }
        if (entity == null || weapon == null) {
            if (equipment.restoreElytra()) pendingGlideTicks = RECOVERY_TICKS
            return
        }

        val now = Util.getMillis()
        if (striking && (player.onGround() || player.y < entity.y - entity.bbHeight)) {
            finishStrike(reason = if (player.onGround()) "touched_ground" else "below_target")
        }
        if (striking && !ElytraEquipment.handActionThisTick) strike(entity, weapon)
        var startingGlide = false
        if (!striking) {
            equipment.restoreElytra()
            if (!equipment.equipElytra()) return
            pendingGlideTicks = 0
            if (player.onGround()) {
                if (now < retryUntil || control || equipment.rocketSlot() != null) {
                    jumpOverride = !player.input.keyPresses.jump()
                }
                return
            }
            startingGlide = requestGlide(allowNearGround = now < retryUntil) && jumpOverride == true
        }

        if (player.isFallFlying) lastFlight = now
        if (equipment.chestSwapped) {
            jumpOverride = false
            holdMultiActions()
            steer(strikeAim(entity, player.inventory.getItem(weapon)))
            return
        }
        if (!startingGlide && (now - lastFlight >= 100L || !equipment.wearingElytra())) {
            planner.reset()
            stage = Stage.CLIMB
            return
        }

        val above = player.y - entity.boundingBox.maxY
        if (!striking && (above > height || targets.hasOverheadCollision())) {
            setStage(Stage.DIVE, if (above > height) "height_reached" else "overhead_collision")
        }
        val attached = hasAttachedRocket()
        val canBoost = !ElytraEquipment.handActionThisTick && !attached && now - lastBoost >= 400L
        val rocket = if (canBoost && player.isFallFlying) equipment.rocketSlot() else null
        if (striking) {
            val rocketActive = attached || now - lastBoost < 500L || rocket != null
            if (prepareDive(entity, weapon, above, rocketActive)) return
        } else {
            if (canBoost && startingGlide) queueLaunchRocket()
            climb(entity)
        }
        if (rocket != null && equipment.useRocket(rocket)) {
            lastBoost = now
            emitDebugEvent("rocket_boost") {
                put("slot", rocket)
                put("stage", stage.name)
                put("launch", false)
                put("above", above)
                put("y", player.y)
                put("vy", player.deltaMovement.y)
            }
        }
    }

    // 起飞的第一刻先切槽，等原版确认进入滑翔后再使用烟花。
    private fun NonNullContext.queueLaunchRocket() {
        val slot = equipment.rocketSlot() ?: return
        if (slot == Inventory.SLOT_OFFHAND || equipment.selectHotbarSlot(slot)) postBoostSlot = slot
    }

    private fun NonNullContext.climb(entity: LivingEntity) {
        val top = entity.position().add(0.0, entity.bbHeight.toDouble(), 0.0)
        val aim = RotationUtils.calculate(player.eyePosition, top)
        val horizontal = top.subtract(player.position()).horizontalDistance()
        if (horizontal < 12.0) aim.yaw = Mth.wrapDegrees(aim.yaw + 180f)
        aim.pitch = -angle.toFloat()
        updateDebugData {
            put("phase", "climb")
            put("climbHorizontalDistance", horizontal)
            put("turnAway", horizontal < 12.0)
        }
        steer(aim)
        if (control) movement = controlMovement(aim, horizontal)
    }

    private fun NonNullContext.prepareDive(
        entity: LivingEntity,
        weapon: Int,
        above: Double,
        rocketActive: Boolean
    ): Boolean {
        val stack = player.inventory.getItem(weapon)
        val range = player.getAttackRangeWith(stack)
        val reach = attackReach(range)
        val needsAxe = stack.`is`(ItemTags.AXES)
        // 服务端下一刻检查胸甲，再把滑翔标记同步回来。为往返延迟和上次错过的窗口预留时间。
        val latencyTicks = Math.ceilDiv(PlayerUtils.getPing(player), SharedConstants.MILLIS_PER_TICK)
        val lead = (if (earlySwap) 3 else 2) + latencyTicks
        val swapLeadTicks = maxOf(lead, retrySwapLeadTicks).coerceIn(2, MAX_SWAP_LEAD_TICKS)
        val plan = if (smart) planStrike(entity, reach, rocketActive, needsAxe, swapLeadTicks) else null
        val aim = plan?.rotation ?: aimAt(entity.position().add(0.0, entity.bbHeight.toDouble(), 0.0))
        val inRangeNow = range.isInRange(player, entity.boundingBox, 0.0)
        val imminent = if (plan != null) plan.hitTicks <= swapLeadTicks else {
            val descent = maxOf(0.0, -player.deltaMovement.y) * swapLeadTicks
            val horizontal = entity.position().subtract(player.position()).horizontalDistance()
            above <= reach + descent + (if (control) verticalSpeed else 0.0) &&
                    horizontal <= reach + player.deltaMovement.horizontalDistance() * swapLeadTicks
        }
        updateDebugData {
            put("phase", "dive")
            obj("dive") {
                put("above", above)
                put("reach", reach)
                put("needsAxe", needsAxe)
                put("latencyTicks", latencyTicks)
                put("swapLeadTicks", swapLeadTicks)
                put("rocketActive", rocketActive)
                put("hasPlan", plan != null)
                if (plan != null) {
                    put("planHitTicks", plan.hitTicks)
                    rotation("planRotation", plan.rotation)
                    vec3("planControlVelocity", plan.controlVelocity)
                }
                put("imminent", imminent)
                put("inRangeNow", inRangeNow)
            }
        }
        if (!player.isUsingItem) {
            if ((imminent || inRangeNow) && equipment.prepareStrike()) {
                jumpOverride = false
                holdMultiActions()
                val swapAim = if (needsAxe) strikeAim(entity, stack) else aim
                steer(swapAim)
                emitDebugEvent("prepare_strike") {
                    put("targetId", entity.id)
                    put("above", above)
                    put("reach", reach)
                    put("needsAxe", needsAxe)
                    put("latencyTicks", latencyTicks)
                    put("swapLeadTicks", swapLeadTicks)
                    if (plan != null) put("planHitTicks", plan.hitTicks)
                    put("fallDistance", player.fallDistance)
                    put("vy", player.deltaMovement.y)
                    rotation("swapAim", swapAim)
                }
                return true
            }
        }
        steer(aim)
        if (control) {
            movement = plan?.controlVelocity
                ?: controlMovement(aim, entity.position().subtract(player.position()).horizontalDistance())
        }
        return false
    }

    private fun NonNullContext.steer(aim: Rotation) {
        updateDebugData {
            val prev = RotationManager.getLastRotation()
            val dYaw = Mth.wrapDegrees(aim.yaw - prev.yaw).toDouble()
            val dPitch = (aim.pitch - prev.pitch).toDouble()
            rotation("desiredRotation", aim)
            put("steerDeltaYaw", dYaw)
            put("steerDeltaPitch", dPitch)
            put("steerAngularError", hypot(dYaw, dPitch))
        }
        RotationManager.setRotations(aim, 360.0, RotationPriority.Highest)
    }

    private fun NonNullContext.aimAt(target: Vec3) = MaceStrikePlanner.aim(
        target.subtract(player.eyePosition), RotationManager.getLastRotation().yaw, downOnly = false
    )

    private fun NonNullContext.standingEye() =
        player.position().add(0.0, player.getEyeHeight(Pose.STANDING).toDouble(), 0.0)

    private fun LivingEntity.nextBox() = boundingBox.move(position().subtract(oldPosition()))

    // 转向在本刻移动后同步，按下一刻的视点和目标位置瞄准。
    private fun NonNullContext.strikeAim(entity: LivingEntity, stack: ItemStack): Rotation {
        val eye = standingEye()
        val nextEye = eye.add(player.deltaMovement)
        val box = entity.nextBox()
        val yaw = RotationManager.getLastRotation().yaw
        if (stage == Stage.DIVE && stack.`is`(ItemTags.AXES)) {
            val reach = attackReach(player.getAttackRangeWith(stack))
            // 斧击前放缓俯冲，但保留向下的角度，避免烟花把下降速度降到原版的 0.5 阈值以下。
            if (box.distanceToSqr(nextEye) > reach * reach) {
                val approach = MaceStrikePlanner.aim(box.center.add(0.0, reach, 0.0).subtract(eye), yaw)
                approach.pitch = maxOf(approach.pitch, 20f)
                return approach
            }
        }
        return MaceStrikePlanner.aim(box.center.subtract(nextEye), yaw, downOnly = false)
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
            body = dimensions.makeBoundingBox(Vec3.ZERO).inflate(0.1),
            eyeHeight = dimensions.eyeHeight().toDouble(),
            strikeEyeHeight = player.getDimensions(Pose.STANDING).eyeHeight().toDouble(),
            swapLeadTicks = swapLeadTicks,
            gravity = player.gravity,
            target = entity.position(),
            targetBox = entity.boundingBox,
            targetVelocity = entity.position().subtract(entity.oldPosition()),
            range = reach,
            needsAxe = needsAxe,
            control = if (control) MaceStrikePlanner.Control(speed, verticalSpeed, glide) else null,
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
        val elapsed = equipment.ticksSinceSwap()
        if (elapsed <= 0 || player.isUsingItem) return
        val stack = player.inventory.getItem(slot)
        val range = player.getAttackRangeWith(stack)
        // 换装后要等滑翔标记同步。破盾也等到能接上重锤，避免浪费最后一刻的恢复机会。
        val ready = MaceItem.canSmashAttack(player)
        val hitReady = ready && canHit(entity, range)
        updateDebugData {
            obj("strikeCheck") {
                put("elapsedTicks", elapsed)
                put("canSmashAttack", ready)
                put("canHit", hitReady)
                put("fallDistance", player.fallDistance)
                put("vy", player.deltaMovement.y)
            }
        }
        if (!hitReady) {
            val path = player.boundingBox.expandTowards(player.deltaMovement.scale(2.0))
            if (level.noBlockCollision(player, path)) return
            // 已经退出滑翔且下一刻能直接命中时，保留落地前最后一次机会。出手前仍会重新验算射线。
            if (ready && ElytraEquipment.isMace(stack) && canReachNextTick(entity, range)) return
            val syncing = player.isFallFlying || player.pose == Pose.FALL_FLYING
            val retryLead = if (syncing) elapsed + 1 else 0
            emitDebugEvent("strike_abort") {
                put("targetId", entity.id)
                put("elapsedTicks", elapsed)
                put("canSmashAttack", ready)
                put("canHit", hitReady)
                put("syncing", syncing)
                put("retryLeadTicks", retryLead)
                put("fallDistance", player.fallDistance)
                put("vy", player.deltaMovement.y)
                put("pose", player.pose.name)
                put("fallFlying", player.isFallFlying)
            }
            finishStrike(retryLead, reason = if (syncing) "abort_syncing_near_ground" else "abort_near_ground")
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
            attacking = entity
            try {
                gameMode.attack(player, entity)
            } finally {
                attacking = null
            }
            if (stage == before) return@withItem false
            emitDebugEvent("strike_attack") {
                put("targetId", entity.id)
                put("weapon", if (ElytraEquipment.isMace(weapon)) "mace" else "axe")
                put("elapsedTicks", elapsed)
                put("fallDistance", player.fallDistance)
                put("vy", player.deltaMovement.y)
                put("stageBefore", before.name)
                put("stageAfter", stage.name)
            }
            SwingMode.Both.attackSwing(hand)
            true
        }
    }

    private fun NonNullContext.attackReach(range: AttackRange) =
        minOf(range.effectiveMaxRange(player).toDouble(), player.entityInteractionRange())

    private fun NonNullContext.canReachNextTick(entity: LivingEntity, range: AttackRange): Boolean {
        if (!level.noBlockCollision(player, player.boundingBox.expandTowards(player.deltaMovement))) return false
        val eye = standingEye().add(player.deltaMovement)
        val center = entity.nextBox().center
        return eye.closerThan(center, attackReach(range)) && RaycastUtils.canSeePointFrom(eye, center)
    }

    private fun NonNullContext.canHit(entity: LivingEntity, range: AttackRange): Boolean {
        val reach = attackReach(range)
        val minimum = range.effectiveMinRange(player)
        // 攻击在本刻的移动和转向同步前发出，只能用上一次同步的朝向。
        val rotation = RotationManager.getLastRotation()
        val ray = Entity.calculateViewVector(rotation.pitch, rotation.yaw).normalize().scale(reach)
        val box = entity.boundingBox
        fun hits(eye: Vec3): Boolean {
            if (box.contains(eye)) return minimum == 0f
            val hit = box.clip(eye, eye.add(ray)).orElse(null) ?: return false
            return hit.closerThan(eye, reach) && eye.distanceTo(hit) >= minimum &&
                    RaycastUtils.canSeePointFrom(eye, hit)
        }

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
