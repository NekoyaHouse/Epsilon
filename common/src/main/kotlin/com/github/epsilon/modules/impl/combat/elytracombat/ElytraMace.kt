package com.github.epsilon.modules.impl.combat.elytracombat

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
import com.github.epsilon.kernel.gameplay.player.SwingMode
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
import net.minecraft.network.protocol.game.ServerboundAttackPacket
import net.minecraft.util.Mth
import net.minecraft.util.Util
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.MaceItem
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.CollisionContext
import java.util.*
import kotlin.math.abs

object ElytraMace : Module("Elytra Mace", Category.COMBAT) {

    private val targets = MaceTargets(this)

    private val smart by boolSetting("Smart", true)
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

    private val swapLeadTicks get() = if (earlySwap) 3 else 2

    private val equipment = ElytraEquipment { prepareInventoryClick() }
    private val planner = MaceStrikePlanner()
    private var target: LivingEntity? = null
    private var striking = false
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
                while (mc.options.keyAttack.consumeClick()) Unit
            }
        }

        safeEventHandler<PlayerTickEvent.Pre>(EventPriority.HIGH, alwaysListening = true) {
            jumpOverride = null
            postBoostSlot = null
            multiActionRequestedThisTick = false
            try {
                if (it.isCancelled) return@safeEventHandler
                if (!isEnabled) {
                    if (equipment.hasSwap) restoreEquipment()
                    tickPendingGlide()
                    return@safeEventHandler
                }
                if (striking && !ElytraEquipment.handActionThisTick && equipment.canStrike()) strike()
                prepareTick()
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

        safeEventHandler<PlayerTickEvent.Post> {
            val slot = postBoostSlot
            postBoostSlot = null
            if (!player.isFallFlying) return@safeEventHandler
            val now = Util.getMillis()
            lastFlight = now
            if (slot == null) return@safeEventHandler
            if (slot != Inventory.SLOT_OFFHAND && slot != player.inventory.selectedSlot) return@safeEventHandler
            if (equipment.useRocket(slot)) lastBoost = now
        }

        safeEventHandler<ClientTickEvent.Post>(alwaysListening = true) {
            equipment.restoreHotbarSlot()
        }

        safeEventHandler<PacketEvent.Send>(Int.MIN_VALUE) { event ->
            val attack = event.packet as? ServerboundAttackPacket ?: return@safeEventHandler
            if (striking && target?.id == attack.entityId &&
                ElytraEquipment.isMace(player.mainHandItem)
            ) {
                finishStrike()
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

    private fun clearWorld() {
        resetFlight()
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
        striking = false
        movement = null
        jumpOverride = null
        pendingGlideTicks = 0
        retryUntil = 0L
        lastBoost = -1000L
        lastFlight = -1000L
        postBoostSlot = null
        planner.reset()
    }

    private fun finishStrike() {
        striking = false
        retryUntil = Util.getMillis() + 500L
        lastBoost = -1000L
        planner.reset()
    }

    private fun NonNullContext.restoreEquipment() {
        if (!player.isAlive || !equipment.canSwap()) return
        val gliding = equipment.wearingElytra()
        equipment.restoreOriginal()
        if (!gliding && equipment.wearingElytra()) pendingGlideTicks = 3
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
        if (requestGlide()) pendingGlideTicks-- else pendingGlideTicks = 0
    }

    private fun NonNullContext.prepareTick() {
        movement = null
        if (!player.isAlive || player.isSpectator || player.isPassenger || player.abilities.flying || !equipment.canSwap()) {
            striking = false
            planner.reset()
            return
        }

        val entity = targets.select(target)
        val mace = if (entity != null) equipment.maceSlot() else null
        if (entity !== target || mace == null) {
            target = entity
            striking = false
            planner.reset()
        }
        if (entity == null || mace == null) {
            if (equipment.restoreElytra()) pendingGlideTicks = 3
            return
        }

        val now = Util.getMillis()
        if (striking && (player.onGround() || player.y < entity.y - entity.bbHeight)) finishStrike()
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
            steer(aimAt(entity.position().add(0.0, entity.bbHeight / 2.0, 0.0)))
            return
        }
        if (!startingGlide && (now - lastFlight >= 100L || !equipment.wearingElytra())) {
            planner.reset()
            striking = false
            return
        }

        val above = player.y - entity.boundingBox.maxY
        if (!striking && (above > height || targets.hasOverheadCollision())) striking = true
        val attached = hasAttachedRocket()
        val canBoost = !ElytraEquipment.handActionThisTick && !attached && now - lastBoost >= 400L
        val rocket = if (canBoost && player.isFallFlying) equipment.rocketSlot() else null
        if (striking) {
            val rocketActive = attached || now - lastBoost < 500L || rocket != null
            if (prepareDive(entity, mace, above, rocketActive)) return
        } else {
            if (canBoost && startingGlide) queueLaunchRocket()
            climb(entity)
        }
        if (rocket != null && equipment.useRocket(rocket)) lastBoost = now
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
        steer(aim)
        if (control) movement = controlMovement(aim, horizontal)
    }

    private fun NonNullContext.prepareDive(
        entity: LivingEntity,
        mace: Int,
        above: Double,
        rocketActive: Boolean
    ): Boolean {
        val range = player.getAttackRangeWith(player.inventory.getItem(mace))
        val reach = range.effectiveMaxRange(player).toDouble() + range.hitboxMargin()
        val plan = if (smart) planStrike(entity, reach, rocketActive) else null
        val aim = plan?.rotation ?: aimAt(entity.position().add(0.0, entity.bbHeight.toDouble(), 0.0))
        steer(aim)

        if (!player.isUsingItem) {
            val imminent = if (plan != null) plan.hitTicks <= swapLeadTicks else {
                val descent = abs(player.deltaMovement.y) * swapLeadTicks
                above <= reach + descent + (if (control) verticalSpeed else 0.0)
            }
            if ((imminent || range.isInRange(player, entity.boundingBox, 0.0)) && equipment.prepareStrike()) {
                jumpOverride = false
                holdMultiActions()
                return true
            }
        }
        if (control) {
            movement = plan?.controlVelocity
                ?: controlMovement(aim, entity.position().subtract(player.position()).horizontalDistance())
        }
        return false
    }

    private fun NonNullContext.steer(aim: Rotation) {
        RotationManager.setRotations(aim, 360.0, RotationPriority.Highest)
    }

    private fun NonNullContext.aimAt(target: Vec3) = MaceStrikePlanner.aim(
        target.subtract(player.eyePosition), RotationManager.getLastRotation().yaw, downOnly = false
    )

    private fun NonNullContext.planStrike(
        entity: LivingEntity,
        reach: Double,
        rocketActive: Boolean,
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

    private fun NonNullContext.strike() {
        val entity = target ?: return
        if (!player.isAlive || player.onGround() || player.fallDistance <= MaceItem.SMASH_ATTACK_FALL_THRESHOLD) return
        if (!entity.isAlive || level.getEntity(entity.id) !== entity) return
        val slot = equipment.maceSlot() ?: return
        val stack = player.inventory.getItem(slot)
        if (!player.isWithinAttackRange(stack, entity.boundingBox, 0.0)) return
        equipment.withItem(slot, mainHandOnly = true) { hand ->
            val weapon = player.mainHandItem
            if (!ElytraEquipment.isMace(weapon) || !weapon.isItemEnabled(level.enabledFeatures()) ||
                player.cannotAttackWithItem(weapon, 0)
            ) {
                return@withItem false
            }
            gameMode.attack(player, entity)
            if (striking) return@withItem false
            SwingMode.Both.attackSwing(hand)
            true
        }
    }
}
