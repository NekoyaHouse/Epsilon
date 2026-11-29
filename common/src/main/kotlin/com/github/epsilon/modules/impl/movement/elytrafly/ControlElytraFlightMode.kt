package com.github.epsilon.modules.impl.movement.elytrafly

import com.github.epsilon.modules.impl.movement.elytraflylite.ElytraFlyLite
import com.github.epsilon.events.impl.*
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.kernel.gameplay.inventory.InvUtils.find
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.jvm.hooks.ViaFabricPlusHooks
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.managers.InteractionManager
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.impl.combat.elytra_combat.ElytraCombat
import com.github.epsilon.modules.impl.combat.elytra_combat.combat.CombatWeaponController
import com.github.epsilon.modules.impl.movement.ElytraGrimAccelerate
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.component.DataComponents
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket
import net.minecraft.world.InteractionHand
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.projectile.FireworkRocketEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.phys.Vec2
import net.minecraft.world.phys.Vec3
import kotlin.math.abs

/**
 * SlimefunHelper ElytraFlight + ElytraExtra 的空中飞控。
 * Control/Rotation 共用一个实例：先生成 motion，再按 VOID 或烟花窗口应用速度；
 * 轴限结果仅在滑翔方程返回处消费一次，战斗模块不再并行覆盖速度。
 */
class ControlElytraFlightMode(elytraFly: ElytraFly) : ElytraFlightMode(elytraFly) {
    private val limiter = ElytraAxisLimiter()
    private val rockets = FireworkFlightClock()
    private var rotation: Rotation? = null
    private var requestedMotion: Vec3? = null
    private var finalVelocity: Vec3? = null
    private var extraRotation: Vec2? = null
    private var noGravity = false
    private var shouldJump = false
    private var hadFlight = false
    private var heldJumpTicks = 0
    private var lastTakeoffTick: Int? = null
    private var lastGlideStart = 0
    private var planTick = -1
    private var sessionPlayer: LocalPlayer? = null
    private var armorBaseSwap: FlightChestSwap? = null
    private var automaticEquipSwap: FlightChestSwap? = null
    private var unbreakingSwap: FlightChestSwap? = null
    private var pendingSwap: FlightChestSwap? = null
    private var waitingReset = false
    private var serverReset = false
    private var resetTick = 0
    private var cleanup = false

    override fun onEnable() {
        finishCleanup()
        clearMotion()
        rockets.reset()
        sessionPlayer = mc.player
        hadFlight = false
        heldJumpTicks = 0
        lastTakeoffTick = null
        lastGlideStart = mc.player?.tickCount ?: 0
        limiter.lastPitch = mc.player?.xRot ?: 0f
        limiter.lastYaw = mc.player?.yRot ?: 0f
        waitingReset = false
        serverReset = false
    }

    override fun onDisable() {
        clearMotion()
        if (!elytraFly.continueFlyOnDisable) {
            waitingReset = false
            serverReset = false
        }
        cleanup = true
        finishCleanup()
        rockets.reset()
    }

    override fun onWorldChanged() {
        // 丢弃旧世界事务，不能向新玩家或新容器发还原点击。
        clearMotion()
        armorBaseSwap = null
        automaticEquipSwap = null
        unbreakingSwap = null
        pendingSwap = null
        waitingReset = false
        serverReset = false
        sessionPlayer = null
        cleanup = false
        rockets.reset()
        hadFlight = false
    }

    /** 关闭时容器被占用的还原只在原会话菜单恢复可用后执行。 */
    fun finishCleanup() {
        if (!cleanup) return
        if (mc.player !== sessionPlayer) { onWorldChanged(); return }
        for (transaction in listOf(pendingSwap, unbreakingSwap, automaticEquipSwap, armorBaseSwap)) {
            if (transaction != null && !transaction.restore()) return
        }
        pendingSwap = null
        unbreakingSwap = null
        automaticEquipSwap = null
        armorBaseSwap = null
        val player = mc.player
        if (player != null && elytraFly.continueFlyOnDisable &&
            !ElytraFlyLite.isEnabled && canContinue(player) && hadFlight) {
            if (!equippedGlider(player)) {
                val slot = findGlider(player)
                if (slot >= 0 && FlightChestSwap.begin(player, slot) == null) return
            }
            if (serverReset && equippedGlider(player)) {
                player.stopFallFlying()
                startFallFlying()
                waitingReset = false
                serverReset = false
            }
            if (waitingReset && player.tickCount - resetTick <= elytraFly.glideSyncTimeout) return
        }
        waitingReset = false
        serverReset = false
        cleanup = false
    }

    private fun clearMotion() {
        rotation = null
        requestedMotion = null
        finalVelocity = null
        extraRotation = null
        noGravity = false
        planTick = -1
        shouldJump = false
    }

    override fun onPlayerTick() {
        clearMotion()
        if (cleanup) { finishCleanup(); if (cleanup) return }
        runSafe {
            if (sessionPlayer !== player) {
                onWorldChanged()
                sessionPlayer = player
            }
            val tick = player.tickCount
            rockets.update(level.entitiesForRendering().filterIsInstance<FireworkRocketEntity>()
                .filter { !it.isRemoved && (it as FireworkAttachment).epsilonAttachedEntityId() == player.id }.map { it.id }.toSet(), tick)
            if (mc.options.keyJump.isDown) heldJumpTicks++ else heldJumpTicks = 0
            if (pendingSwap?.restore() == true) pendingSwap = null
            if (waitingReset && tick - resetTick > elytraFly.glideSyncTimeout) {
                unbreakingSwap?.let { if (it.restore()) unbreakingSwap = null }
                waitingReset = false
                serverReset = false
                player.stopFallFlying()
            }
            if (serverReset && canContinue(player)) {
                serverReset = false
                waitingReset = false
                if (unbreakingSwap?.restore() == false) { serverReset = true; return@runSafe }
                unbreakingSwap = null
                if (elytraFly.armored) startArmored(player) else {
                    player.stopFallFlying()
                    if (startFallFlying()) lastGlideStart = tick
                }
            }
            if (hadFlight && player.onGround() && !player.isFallFlying) {
                hadFlight = false
                waitingReset = false
                serverReset = false
                if (automaticEquipSwap?.restore() == true) automaticEquipSwap = null
                if (elytraFly.autoFlyLandClose) elytraFly.autoFly = false
                if (elytraFly.landAutoClose) { elytraFly.isEnabled = false; return@runSafe }
            }
            if (player.isInWater || player.isInLava || player.isPassenger || player.hasEffect(MobEffects.LEVITATION)) return@runSafe
            if (elytraFly.armored && equippedGlider(player) && armorBaseSwap == null && !waitingReset) {
                val slot = findArmorOrEmpty(player)
                if (slot >= 0) {
                    armorBaseSwap = FlightChestSwap.begin(player, slot)
                    if (armorBaseSwap != null && player.isFallFlying) beginReset(tick)
                }
            }
            if (!elytraFly.armored && armorBaseSwap != null) {
                if (armorBaseSwap?.restore() == true) armorBaseSwap = null
                waitingReset = false
                serverReset = false
            }
            if (!player.isFallFlying) {
                val mayTakeoff = (elytraFly.autoTakeoff || ElytraCombat.isDrivingFlight() ||
                    elytraFly.holdJumpTakeoff && heldJumpTicks >= elytraFly.holdJumpTicks) &&
                    (equippedGlider(player) || (elytraFly.armored || elytraFly.autoSwitchElytra) && findGlider(player) >= 0)
                if (mayTakeoff) {
                    if (player.onGround()) shouldJump = true
                    else if (lastTakeoffTick?.let { tick - it >= elytraFly.takeoffRetryTicks } != false) {
                        lastTakeoffTick = tick
                        if (elytraFly.armored) startArmored(player) else {
                            if (!equippedGlider(player) && elytraFly.autoSwitchElytra && automaticEquipSwap == null) {
                                val slot = findGlider(player)
                                if (slot >= 0) automaticEquipSwap = FlightChestSwap.begin(player, slot)
                            }
                            if (startFallFlying()) {
                                lastGlideStart = tick
                                if (elytraFly.fireworkOnFirstOff) launchRocket(player)
                            }
                        }
                    }
                }
                if (!player.isFallFlying) return@runSafe
            }
            hadFlight = true
            if (elytraFly.pauseWhenAccelerate && ElytraGrimAccelerate.isEnabled) return@runSafe
            if (elytraFly.maintainElytra && !elytraFly.armored && !waitingReset) maintainGlider(player)
            if (!elytraFly.armored && elytraFly.unbreaking && !waitingReset && tick - lastGlideStart >= elytraFly.unbreakingPeriod) {
                val slot = findArmorOrEmpty(player)
                unbreakingSwap = if (slot >= 0) FlightChestSwap.begin(player, slot) else null
                if (unbreakingSwap == null) InteractionManager.executeInteractions {
                    sendPacket(ServerboundPlayerCommandPacket(player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING))
                }
                beginReset(tick)
            }
            prepareMotion(player)
            if (elytraFly.motionMode == ElytraFly.MotionMode.Fireworks && requestedMotion != Vec3.ZERO) launchRocket(player)
        }
    }

    private fun beginReset(tick: Int) { waitingReset = true; serverReset = false; resetTick = tick }

    override fun afterEntityData(entityId: Int) {
        val player = mc.player ?: return
        if (entityId != player.id || !waitingReset || player.isFallFlying) return
        if (canContinue(player)) {
            serverReset = true
            // 只保留客户端飞行连续性；下一 Pre 才发送重新起飞，服务端确认不会被吞掉。
            player.startFallFlying()
        } else {
            waitingReset = false
            serverReset = false
        }
    }

    private fun canContinue(player: LocalPlayer) = !player.onGround() && !player.isInWater && !player.isInLava &&
        !player.isPassenger && !player.hasEffect(MobEffects.LEVITATION)

    private fun startArmored(player: LocalPlayer) {
        if (!canContinue(player) || pendingSwap != null) return
        val slot = findGlider(player)
        if (slot < 0) { player.stopFallFlying(); waitingReset = false; serverReset = false; return }
        val swap = FlightChestSwap.begin(player, slot) ?: return
        player.stopFallFlying()
        val started = startFallFlying()
        if (started) {
            lastGlideStart = player.tickCount
            if (elytraFly.fireworkOnFirstOff) launchRocket(player)
        }
        if (!swap.restore()) pendingSwap = swap
        if (started) beginReset(player.tickCount)
    }

    private fun maintainGlider(player: LocalPlayer) {
        val chest = player.getItemBySlot(EquipmentSlot.CHEST)
        if (!glider(chest) || chest.maxDamage - chest.damageValue >= elytraFly.minElytraDurability) return
        val slot = (0..35).firstOrNull {
            val stack = player.inventory.getItem(it)
            glider(stack) && stack.maxDamage - stack.damageValue >= elytraFly.minElytraDurability
        } ?: return
        // 更换耐久不足的鞘翅是永久补给，不在关闭模块时把坏鞘翅换回。
        FlightChestSwap.begin(player, slot)
    }

    private fun prepareLimiter(player: LocalPlayer) {
        limiter.lastVelocity = player.deltaMovement
        limiter.gravity = if (player.deltaMovement.y <= 0.0 && player.hasEffect(MobEffects.SLOW_FALLING)) minOf(player.gravity, 0.01) else player.gravity
        limiter.amount = elytraFly.rescaleAmount
        limiter.threshold = elytraFly.rescaleThreshold
        limiter.supportsDuplicateRotation = ViaFabricPlusHooks.supportsDupRot
        limiter.upwardSpeedLimit = if (elytraFly.limitUpward) elytraFly.upwardLimit else null
        limiter.downwardSpeedLimit = if (elytraFly.limitDownward) elytraFly.downwardLimit else null
    }

    fun solveDirection(velocity: Vec3, spear: Boolean): Rotation {
        val player = mc.player ?: return Rotation(0f, 0f)
        prepareLimiter(player)
        val algorithm = if (elytraFly.autoRescale && elytraFly.motionMode == ElytraFly.MotionMode.Fireworks) elytraFly.axisLimit else null
        val raw = FlightPhysics.rotationToPitchYaw(velocity)
        if (algorithm == null) return Rotation(raw.y, raw.x)
        val direction = if (spear) limiter.calculateLookTowardsTargetV3Direction(algorithm, velocity, elytraFly.motionAmount)
            else limiter.calculateTowardsTargetV3Direction(algorithm, velocity, elytraFly.motionAmount)
        val result = if (direction.x.isFinite() && direction.y.isFinite() && direction.z.isFinite() && direction.dot(velocity) >= 0.0) direction else velocity
        val angles = FlightPhysics.rotationToPitchYaw(result)
        return Rotation(angles.y, angles.x)
    }

    private fun prepareMotion(player: LocalPlayer) {
        prepareLimiter(player)
        val side = (if (mc.options.keyLeft.isDown) 1.0 else 0.0) - (if (mc.options.keyRight.isDown) 1.0 else 0.0)
        var up = (if (mc.options.keyJump.isDown) 1.0 else 0.0) - (if (mc.options.keyShift.isDown) 1.0 else 0.0)
        var forward = (if (mc.options.keyUp.isDown) 1.0 else 0.0) - (if (mc.options.keyDown.isDown) 1.0 else 0.0)
        var algorithm: AxisLimit? = if (elytraFly.autoRescale) elytraFly.axisLimit else null
        if (elytraFly.pullUpOnly && algorithm != null && abs(side) + abs(forward) < 1E-2 && up > 0.5) {
            algorithm = limiter.getPullupOnlyAl(algorithm)
            if (elytraFly.mode == ElytraFlightModes.Control) forward = 1.0
        }
        val combat = ElytraCombat.getControlInput()
        var angles = if (elytraFly.mode == ElytraFlightModes.Control) FlightPhysics.inputRotation(side, up, forward, player.yRot)
            else FlightPhysics.rotationToPitchYaw(FlightPhysics.lookRelative(player.xRot, player.yRot, side, up, forward))
        var moving = abs(side) + abs(up) + abs(forward) > 1E-6
        if (combat == null) {
            if (elytraFly.bestClimbingSpeed && algorithm != null) {
                if (up > 0 && angles.x < 0) angles = limiter.calculateBestPullupSpeed(angles.x, angles.y, algorithm)
                else if (up < 0 && angles.x > 0) angles = limiter.calculateBestDownForwardSpeed(angles.x, angles.y, algorithm, false, true)
            }
            if (elytraFly.mode == ElytraFlightModes.Control && abs(side) + abs(forward) > 1E-6) angles = Vec2(
                when { up > 0 && elytraFly.overridePullUp -> -elytraFly.pullUpAngle.toFloat()
                    up < 0 && elytraFly.overrideDownward -> elytraFly.downwardAngle.toFloat()
                    up == 0.0 && elytraFly.overrideHorizontal -> elytraFly.horizontalAngle.toFloat()
                    else -> angles.x }, angles.y)
            if (!moving && elytraFly.autoFly) { angles = Vec2(player.xRot, player.yRot); moving = true }
        } else { angles = Vec2(combat.pitch, combat.yaw); moving = true }
        val speed = if (combat != null) minOf(elytraFly.motionAmount, ElytraCombat.getCombatIntendedVelocity().length()) else elytraFly.motionAmount
        val direction = FlightPhysics.pitchYawToRotation(angles.x, angles.y)
        val desired = if (moving) direction.scale(speed) else Vec3.ZERO
        val tick = player.tickCount
        val fireworks = elytraFly.motionMode == ElytraFly.MotionMode.Fireworks
        var controlling = !fireworks || rockets.canControl(tick)
        if (combat?.directVelocity != null) controlling = true
        var rotating = if (fireworks) rockets.canControl(tick, elytraFly.fireworkRotationTicks) else elytraFly.rotateWhenVoid && combat != null
        if (elytraFly.floating && !moving) { controlling = true; rotating = false }
        if (elytraFly.freezeWhenSetup && fireworks && !controlling && player.deltaMovement.lengthSqr() < 1E-8 &&
            player.level().noBlockCollision(player, player.boundingBox.inflate(5.0))) { controlling = true; rotating = false }
        if (rotating && moving) {
            // 避免连续相同旋转导致服务端跳过旋转历史采样，与上游 offsetPitch 保持一致。
            val pitch = if (algorithm != null && angles.x == limiter.lastPitch && angles.y == limiter.lastYaw) angles.x + if (tick % 2 == 0) 0.01f else -0.01f else angles.x
            rotation = Rotation(angles.y, pitch.coerceIn(-90f, 90f))
            runSafe { RotationManager.setRotations(rotation!!, 360.0, RotationPriority.Highest) }
        }
        if (controlling) {
            noGravity = !moving || elytraFly.horizontalNoGravity && abs(angles.x) <= 0.1
            requestedMotion = desired
            if (combat?.directVelocity != null) finalVelocity = combat.directVelocity
            else if (fireworks) {
                val pitch = rotation?.pitch ?: angles.x
                finalVelocity = limiter.applyAxisLimit(algorithm, desired, pitch, angles.y, !noGravity)
                extraRotation = limiter.consumeExtraRotation()
            }
        }
        planTick = tick
    }

    override fun onTravel(event: TravelEvent) {
        val player = mc.player ?: return
        if (planTick != player.tickCount || !player.isFallFlying) return
        extraRotation?.let { extra -> InteractionManager.executeInteractions {
            sendPacket(ServerboundMovePlayerPacket.Rot(extra.y, extra.x, player.onGround(), player.horizontalCollision))
        } }
        extraRotation = null
        if (elytraFly.motionMode == ElytraFly.MotionMode.Void) requestedMotion?.let { player.deltaMovement = it }
    }

    override fun onMovement(event: FallFlyingMovementEvent) {
        val player = mc.player ?: return
        if (planTick != player.tickCount) return
        val overriding = finalVelocity
        if (overriding != null && overriding.x.isFinite() && overriding.y.isFinite() && overriding.z.isFinite()) event.movement = overriding
        else if (requestedMotion != null && noGravity) {
            val look = rotation?.let { FlightPhysics.pitchYawToRotation(it.pitch, it.yaw) } ?: player.lookAngle
            event.movement = FlightPhysics.glide(player.deltaMovement, look, 0.0)
        }
        finalVelocity = null
        requestedMotion = null
    }

    override fun onFallFlying(event: FallFlyingEvent) { rotation?.let { event.yaw = it.yaw; event.pitch = it.pitch } }
    override fun onFireworkUpdate(event: FireworkRotationEvent) { rotation?.let { event.yaw = it.yaw; event.pitch = it.pitch } }
    override fun onSendPosition(event: SendPositionEvent) { limiter.lastPitch = event.pitch; limiter.lastYaw = event.yaw }
    override fun onKeyboardInput(event: KeyboardInputEvent) {
        if (shouldJump) { event.jump = true; shouldJump = false }
        if (elytraFly.noSprint && elytraFly.armored) { event.sprint = false; mc.player?.isSprinting = false }
        if (requestedMotion != null) event.sneak = false
    }
    override fun onPacket(event: PacketEvent.ReceiveMain) {
        if (event.packet is ClientboundPlayerPositionPacket) {
            clearMotion()
            limiter.lastVelocity = Vec3.ZERO
        }
    }

    private fun launchRocket(player: LocalPlayer) {
        if (!elytraFly.useFireworks || !player.isFallFlying) return
        val usingSpear = CombatWeaponController.isUsingSpear(player)
        if (player.isUsingItem && !usingSpear) return
        if (ElytraCombat.isDrivingFlight() && !ElytraCombat.shouldUseFirework()) return
        InteractionManager.executeInteractions {
            val offhand = elytraFly.preferOffhandFireworks && player.offhandItem.`is`(Items.FIREWORK_ROCKET)
            val result = if (offhand) null else if (elytraFly.swapMode == ElytraFly.SwapMode.Silent) find({ it.`is`(Items.FIREWORK_ROCKET) }, 0, 8)
                else find({ it.`is`(Items.FIREWORK_ROCKET) }, 0, 35)
            if (!offhand && result?.found() != true) return@executeInteractions
            val stack = if (offhand) player.offhandItem else player.inventory.getItem(result!!.slot)
            val level = (stack.get(DataComponents.FIREWORKS)?.flightDuration() ?: 0) + 1
            if (!rockets.shouldLaunch(player.tickCount, elytraFly.boostDelay, level, elytraFly.glideSyncTimeout)) return@executeInteractions
            val used = if (offhand) use(InteractionHand.OFF_HAND).consumesAction() else if (usingSpear && player.usedItemHand == InteractionHand.MAIN_HAND) {
                // 保持主手长矛蓄力：临时借用副手发射，整个事务在客户端线程同步完成。
                val menu = player.inventoryMenu
                if (player.containerMenu !== menu || !menu.carried.isEmpty) return@executeInteractions
                val index = menu.slots.indexOfFirst { it.container === player.inventory && it.containerSlot == result!!.slot }
                if (index < 0) return@executeInteractions
                clickSlot(menu.containerId, index, 40, ContainerInput.SWAP)
                try { use(InteractionHand.OFF_HAND).consumesAction() }
                finally { clickSlot(menu.containerId, index, 40, ContainerInput.SWAP) }
            } else {
                val slot = result!!.slot
                switch(slot, if (slot < 9) InteractionManager.SwitchMode.Restore else InteractionManager.SwitchMode.Swap) {
                    use(InteractionHand.MAIN_HAND).consumesAction()
                } ?: false
            }
            if (used) rockets.launched(player.tickCount)
        }
    }

    private fun glider(stack: ItemStack) = LivingEntity.canGlideUsing(stack, EquipmentSlot.CHEST)
    private fun equippedGlider(player: LocalPlayer) = EquipmentSlot.VALUES.any { LivingEntity.canGlideUsing(player.getItemBySlot(it), it) }
    private fun findGlider(player: LocalPlayer) = (0..35).firstOrNull { glider(player.inventory.getItem(it)) } ?: -1
    private fun findArmorOrEmpty(player: LocalPlayer): Int = (0..35).firstOrNull {
        val stack = player.inventory.getItem(it)
        !glider(stack) && stack.get(DataComponents.EQUIPPABLE)?.slot == EquipmentSlot.CHEST
    } ?: (0..35).firstOrNull { player.inventory.getItem(it).isEmpty } ?: -1
}
