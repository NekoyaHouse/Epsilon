package com.github.epsilon.modules.impl.combat.automace

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
import com.github.epsilon.kernel.gameplay.inventory.ClickSlotUtils
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.kernel.time.TickTimer
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.managers.TargetManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.group
import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket
import net.minecraft.tags.ItemTags
import net.minecraft.util.Mth
import net.minecraft.world.InteractionHand
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.*
import net.minecraft.world.entity.animal.dolphin.Dolphin
import net.minecraft.world.entity.animal.fish.AbstractFish
import net.minecraft.world.entity.animal.polarbear.PolarBear
import net.minecraft.world.entity.animal.squid.Squid
import net.minecraft.world.entity.animal.wolf.Wolf
import net.minecraft.world.entity.monster.Enderman
import net.minecraft.world.entity.monster.Enemy
import net.minecraft.world.entity.monster.piglin.AbstractPiglin
import net.minecraft.world.entity.monster.piglin.Piglin
import net.minecraft.world.entity.monster.piglin.PiglinArmPose
import net.minecraft.world.entity.monster.piglin.PiglinBrute
import net.minecraft.world.entity.npc.villager.Villager
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.FireworkRocketEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.awt.Color
import kotlin.math.abs
import kotlin.math.hypot

object AutoMace : Module("AutoMace", Category.COMBAT) {

    enum class EntitySortChoice {
        Distance,
        Crosshair,
        Health,
    }

    private enum class ExternalSwapBack {
        None,
        Hotbar,
        Inventory,
    }

    private data class SwapSlot(
        val slot: Int,
        val hotbar: Boolean,
        val hand: InteractionHand,
    ) {
        val isFound: Boolean get() = slot != -1
    }

    private const val CHEST_MENU_SLOT = 6
    private const val UNLIMITED_RANGE_THRESHOLD = 256.0
    private const val UNLIMITED_RANGE_VALUE = 2048.0

    // Via Mace
    private val maceCompatName: Component =
        Component.literal("1.21 Mace").setStyle(Style.EMPTY.withItalic(false).withColor(ChatFormatting.WHITE))

    private val sorting by enumSetting("Sorting", EntitySortChoice.Crosshair)
    private val range by doubleSetting("Range", 64.0, 16.0..256.0, 1.0)
    private val smart by boolSetting("Smart", true)
    private val height by doubleSetting("Height", 15.0, 5.0..30.0, 0.5)
    private val angle by doubleSetting("Angle", 75.0, 45.0..90.0, 1.0)
    private val autoBoost by boolSetting("Auto Boost", true)
    private val strictSwap by boolSetting("Strict Swap", false)
    private val render by boolSetting("Render", false)
    private val color by colorSetting("Color", Color(-4351489, true), true, { render })

    private val attackGroup = settingGroup("Attack")
    private val autoAttack by boolSetting("Auto Attack", true).group(attackGroup)
    private val attackRange by doubleSetting("Attack Range", 3.0, 1.0..6.0, 0.1).group(attackGroup)
    private val wallRange by doubleSetting("Wall Range", 3.0, 1.0..6.0, 0.1).group(attackGroup)
    private val swingMode by enumSetting("Swing Mode", SwingMode.Both, { autoAttack }).group(attackGroup)

    private val targetsGroup = settingGroup("Targets")
    private val players by boolSetting("Players", true).group(targetsGroup)
    private val nakeds by boolSetting("Nakeds", false, { players }).group(targetsGroup)
    private val animals by boolSetting("Animals", false).group(targetsGroup)
    private val hostiles by boolSetting("Hostiles", false).group(targetsGroup)
    private val neutrals by boolSetting("Neutrals", false).group(targetsGroup)

    private val targetRenderer = AutoMaceTargetRenderer()
    private val strikePlanner = AutoMaceStrikePlanner()
    private val boostTimer = TickTimer().apply { time = 0L }
    private val strikeTimer = TickTimer().apply { time = 0L }
    private val recentFlightTimer = TickTimer().apply { time = 0L }

    private var verticalDisplacement = 0.0f
    private var tickDisplacement = Vec3.ZERO
    private var trackedFallDistance = 0.0
    private var savedChestplateInvSlot = -1
    private var pendingChestSwapMenuSlot = -1
    private var externalSwapBack = ExternalSwapBack.None
    private var internalAttacking = false
    private var striking = false
    private var maceAvailable = false
    private var pendingJump = false
    private var wantsStartGliding = false
    private var lastSentOnGround = true
    private var lastGlidePacketTick = -10
    private var target: Entity? = null

    init {
        onEnable {
            runSafe {
                selectTarget()
                targetRenderer.reset()
                strikePlanner.reset()
                strikeTimer.time = 0L
                savedChestplateInvSlot = -1
                pendingChestSwapMenuSlot = -1
                externalSwapBack = ExternalSwapBack.None
                internalAttacking = false
                striking = false
                pendingJump = false
                wantsStartGliding = false
            }
        }

        onDisable {
            runSafe {
                flushExternalSwapBack()

                var savedSlotInvalid = false
                if (savedChestplateInvSlot != -1) {
                    val savedStack = player.inventory.getItem(savedChestplateInvSlot)
                    savedSlotInvalid = !isChestArmor(savedStack)
                }

                if (!savedSlotInvalid) {
                    if (savedChestplateInvSlot != -1) {
                        pendingChestSwapMenuSlot = toMenuSlot(savedChestplateInvSlot)
                        savedChestplateInvSlot = -1
                    }
                    restoreChestSwap()
                } else {
                    savedChestplateInvSlot = -1
                    pendingChestSwapMenuSlot = -1
                }
                striking = false
                pendingJump = false
                wantsStartGliding = false
                strikePlanner.reset()
            }
        }

        safeEventHandler<PacketEvent.Send>(EventPriority.LOWEST, alwaysListening = true) { event ->
            if (event.isCancelled) return@safeEventHandler
            when (val packet = event.packet) {
                is ServerboundMovePlayerPacket -> {
                    lastSentOnGround = packet.isOnGround
                }

                is ServerboundPlayerCommandPacket -> {
                    if (packet.action == ServerboundPlayerCommandPacket.Action.START_FALL_FLYING) {
                        lastGlidePacketTick = player.tickCount
                    }
                }
            }
        }

        safeEventHandler<PlayerTickEvent.Post>(alwaysListening = true) {
            flushExternalSwapBack()

            val verticalDelta = player.yo - player.y
            verticalDisplacement = abs(verticalDelta).toFloat()
            tickDisplacement = Vec3(player.x - player.xo, player.y - player.yo, player.z - player.zo)

            if (!player.onGround() && !isInLiquid(player)) {
                if (verticalDelta > 0.0) {
                    trackedFallDistance += verticalDelta
                }
            } else {
                trackedFallDistance = 0.0
            }

            if (player.isFallFlying) {
                recentFlightTimer.reset()
            }
        }

        safeEventHandler<PlayerTickEvent.Pre>(EventPriority.HIGH) {
            flushExternalSwapBack()
            wantsStartGliding = false
            refreshMaceAvailability()
            refreshTarget()

            val currentTarget = target
            if (currentTarget != null && maceAvailable) {
                if (!isWearingElytra(player) && !striking && pendingChestSwapMenuSlot == -1) {
                    equipElytra()
                    if (canRequestGlide()) {
                        wantsStartGliding = true
                    }
                } else {
                    if (render) {
                        targetRenderer.addTargetMarker(currentTarget)
                    }

                    if (autoBoost && pendingChestSwapMenuSlot == -1) {
                        boostWithRocket()
                    }

                    val heightAboveTarget = player.y - currentTarget.boundingBox.maxY
                    if (!striking) {
                        restoreChestSwap()

                        if (canRequestGlide()) {
                            wantsStartGliding = true
                        }

                        if (!player.isFallFlying && player.onGround() && !strikeTimer.tick(500L)) {
                            pendingJump = true
                        }
                    } else {
                        if (player.onGround()) {
                            striking = false
                            strikeTimer.reset()
                            return@safeEventHandler
                        }

                        if (player.y < currentTarget.y - currentTarget.bbHeight) {
                            striking = false
                            return@safeEventHandler
                        }

                        val visibleTarget = if (attackRange == wallRange) {
                            true
                        } else {
                            hasVisibleEntitySample(currentTarget)
                        }

                        val baseRange = if (visibleTarget) attackRange else wallRange
                        var effectiveRange = baseRange + verticalDisplacement * 2.0
                        if (strictSwap) {
                            effectiveRange += verticalDisplacement
                        }

                        val inDirectRange = getEntityDistance(currentTarget) <= baseRange
                        val hitTickThreshold = if (strictSwap) 3 else 2
                        val withinAttackRange = inDirectRange || heightAboveTarget <= effectiveRange || (
                                strikePlanner.isActive() && strikePlanner.hitTicks() <= hitTickThreshold
                                )

                        if (withinAttackRange && pendingChestSwapMenuSlot == -1 && isWearingElytra(player)) {
                            val chestplateInvSlot = findChestArmorOrEmptySlot()
                            if (chestplateInvSlot != -1 && player.containerMenu === player.inventoryMenu) {
                                pendingChestSwapMenuSlot = toMenuSlot(chestplateInvSlot)
                                swapMenuSlots(pendingChestSwapMenuSlot, CHEST_MENU_SLOT)
                            }
                        }

                        // 必须等待服务端退出滑翔 (!player.isFallFlying)，否则 MaceItem.canSmashAttack 为 false 无法触发重击暴击
                        if (autoAttack && striking && inDirectRange && !player.isFallFlying) {
                            performMaceAttack(currentTarget)
                        }
                    }
                }
            } else {
                restoreChestSwap()
            }
        }

        safeEventHandler<PlayerTickEvent.Pre>(EventPriority.LOW) {
            val currentTarget = target
            if (!isFlightControlActive() || currentTarget == null) {
                strikePlanner.reset()
                return@safeEventHandler
            }

            val heightAboveTarget = player.y - currentTarget.boundingBox.maxY
            if (heightAboveTarget > height || hasOverheadCollision()) {
                striking = true
            }

            if (striking && smart && (isWearingElytra(player) || player.isFallFlying)) {
                val lastRot = RotationManager.getLastRotation()
                val displacement = if (tickDisplacement.lengthSqr() > 0.0) tickDisplacement else player.deltaMovement
                strikePlanner.updateNormal(
                    target = currentTarget,
                    range = attackRange,
                    rockets = autoBoost || hasAttachedFirework(player),
                    budget = Double.POSITIVE_INFINITY,
                    tickDisplacement = displacement,
                    trackedFallDistance = trackedFallDistance,
                    packetYaw = lastRot.yaw,
                    packetPitch = lastRot.pitch
                )
            } else {
                strikePlanner.reset()
            }

            RotationManager.setRotations(getFlightRotation(), 360.0, RotationPriority.Highest)
        }

        safeEventHandler<FallFlyingEvent>(EventPriority.LOW) { event ->
            if (isFlightControlActive()) {
                val rotation = getFlightRotation()
                event.yaw = rotation.yaw
                event.pitch = rotation.pitch.coerceIn(-90.0f, 90.0f)
            }
        }

        safeEventHandler<FireworkRotationEvent>(EventPriority.LOW) { event ->
            if (isFlightControlActive()) {
                val rotation = getFlightRotation()
                event.yaw = rotation.yaw
                event.pitch = rotation.pitch.coerceIn(-90.0f, 90.0f)
            }
        }

        safeEventHandler<KeyboardInputEvent>(EventPriority.LOW) { event ->
            if (striking && pendingChestSwapMenuSlot != -1) {
                event.sprint = false
            }
            if (wantsStartGliding) {
                wantsStartGliding = false
                if (canRequestGlide()) {
                    val jumpHeld = player.input.keyPresses.jump() || player.lastSentInput.jump()
                    if (jumpHeld) {
                        event.jump = false
                    } else if (!lastSentOnGround && player.tickCount - lastGlidePacketTick >= 2) {
                        event.jump = true
                    }
                }
            } else if (pendingJump) {
                event.jump = true
                pendingJump = false
            }
        }

        safeEventHandler<AttackEntityEvent>(EventPriority.LOW) { event ->
            if (internalAttacking || event.isCancelled || event.player !== player) return@safeEventHandler
            refreshMaceAvailability()
            if (striking && maceAvailable && target != null) {
                if (!isMace(player.mainHandItem)) {
                    val maceSlot = findMaceSlot(includeInventory = true)
                    if (maceSlot.isFound) {
                        if (maceSlot.hotbar) {
                            InvUtils.previousSlot = -1
                            InvUtils.swap(maceSlot.slot, true)
                            externalSwapBack = ExternalSwapBack.Hotbar
                        } else if (player.containerMenu === player.inventoryMenu) {
                            InvUtils.invSwap(maceSlot.slot)
                            externalSwapBack = ExternalSwapBack.Inventory
                        }
                    }
                }
                striking = false
                strikeTimer.reset()
            }
        }

        handler<Render3DEvent>(alwaysListening = true) { event ->
            targetRenderer.render(event, color)
        }

        handler<GameLeftEvent>(alwaysListening = true) {
            resetOnDisconnect()
        }

        handler<LevelUpdateEvent>(alwaysListening = true) {
            resetOnDisconnect()
        }

        handler<RespawnEvent>(alwaysListening = true) {
            resetOnDisconnect()
        }
    }

    override fun getInfo(): String? {
        val currentTarget = target
        if (currentTarget is Player) {
            val distance = runSafe { getEntityDistance(currentTarget) } ?: return null
            return "%s, %.1f".format(currentTarget.name.string, distance)
        }
        return null
    }

    fun isStrikingTarget(): Boolean = target != null && striking

    fun isFlightControlActive(): Boolean {
        return target != null && !recentFlightTimer.tick(100L) && maceAvailable
    }

    context(nn: NonNullContext)
    fun shouldSuppressGrimBoost(): Boolean {
        val currentTarget = target ?: return false
        if (!isEnabled || !maceAvailable || currentTarget.distanceTo(nn.player) > 10.0f) {
            return false
        }
        val movingTarget = if (currentTarget.isPassenger) currentTarget.vehicle ?: currentTarget else currentTarget
        return getHorizontalSpeedKmh(movingTarget) <= 60.0
    }

    context(nn: NonNullContext)
    fun getFlightRotation(): Rotation {
        val currentTarget = target ?: return Rotation(nn.player.yRot, nn.player.xRot)
        val eyePosition = nn.player.eyePosition
        val targetPos = currentTarget.position()
        val horizontalDist = horizontalDistance(targetPos, eyePosition)
        val reverseYaw = horizontalDist < 12.0
        val targetTop = targetPos.add(0.0, currentTarget.bbHeight.toDouble(), 0.0)
        val targetRotation = RotationUtils.calculate(targetTop)

        if (striking) {
            return strikePlanner.rotation() ?: targetRotation
        }

        val yawOffset = if (reverseYaw) 180.0f else 0.0f
        val yaw = Mth.wrapDegrees(targetRotation.yaw + yawOffset)
        val pitch = -angle.toFloat()
        return Rotation(yaw, pitch)
    }

    private fun resetOnDisconnect() {
        striking = false
        target = null
        pendingJump = false
        wantsStartGliding = false
        lastSentOnGround = true
        lastGlidePacketTick = -10
        savedChestplateInvSlot = -1
        pendingChestSwapMenuSlot = -1
        externalSwapBack = ExternalSwapBack.None
        internalAttacking = false
        trackedFallDistance = 0.0
        tickDisplacement = Vec3.ZERO
        verticalDisplacement = 0.0f
        strikeTimer.time = 0L
        recentFlightTimer.time = 0L
        strikePlanner.reset()
        targetRenderer.reset()
    }

    context(nn: NonNullContext)
    private fun performMaceAttack(currentTarget: Entity) {
        val maceSlot = findMaceSlot(includeInventory = true)
        if (!maceSlot.isFound) return
        if (!maceSlot.hotbar && nn.player.containerMenu !== nn.player.inventoryMenu) return

        val aimPoint = AutoMaceStrikePlanner.clampToBounds(nn.player.eyePosition, currentTarget.boundingBox)
        RotationManager.updateSmoothed(false)
        RotationManager.setRotations(RotationUtils.calculate(aimPoint), 360.0, RotationPriority.Highest)

        val swappedHotbar = maceSlot.hotbar && nn.player.inventory.selectedSlot != maceSlot.slot
        val swappedInventory = !maceSlot.hotbar
        if (swappedHotbar) {
            InvUtils.previousSlot = -1
            InvUtils.swap(maceSlot.slot, true)
        } else if (swappedInventory) {
            InvUtils.invSwap(maceSlot.slot)
        }

        internalAttacking = true

        nn.gameMode.attack(nn.player, currentTarget)
        swingMode.attackSwing(InteractionHand.MAIN_HAND)
        striking = false
        strikeTimer.reset()

        internalAttacking = false
        if (swappedHotbar) {
            InvUtils.swapBack()
        } else if (swappedInventory) {
            InvUtils.invSwapBack()
        }
    }

    context(nn: NonNullContext)
    private fun flushExternalSwapBack() {
        when (externalSwapBack) {
            ExternalSwapBack.Hotbar -> {
                InvUtils.swapBack()
            }

            ExternalSwapBack.Inventory -> {
                if (nn.player.containerMenu === nn.player.inventoryMenu) {
                    InvUtils.invSwapBack()
                }
            }

            ExternalSwapBack.None -> return
        }
        externalSwapBack = ExternalSwapBack.None
    }

    context(nn: NonNullContext)
    private fun boostWithRocket() {
        if (target == null || !nn.player.isFallFlying || nn.player.onGround()) return
        if (hasAttachedFirework(nn.player)) return
        if (!boostTimer.tick(400L)) return

        val rocketSlot = findSwapSlot({ it.`is`(Items.FIREWORK_ROCKET) }, includeInventory = true)
        if (!rocketSlot.isFound) return

        val previousSlot = nn.player.inventory.selectedSlot
        if (!swapTo(rocketSlot)) return
        try {
            nn.gameMode.useItem(nn.player, rocketSlot.hand)
            swingMode.interactSwing(rocketSlot.hand)
            boostTimer.reset()
        } finally {
            swapBack(previousSlot, rocketSlot)
        }
    }

    context(nn: NonNullContext)
    private fun equipElytra() {
        if (savedChestplateInvSlot != -1) return
        if (nn.player.containerMenu !== nn.player.inventoryMenu) return

        val elytraInvSlot = findInventorySlot({ stack ->
            stack.`is`(Items.ELYTRA) && getDurabilityPercent(stack) > 1.0f
        }, excludeHotbar = false)
        if (elytraInvSlot == -1) return

        val elytraMenuSlot = toMenuSlot(elytraInvSlot)
        val previousChestStack = nn.player.getItemBySlot(EquipmentSlot.CHEST)
        swapMenuSlots(elytraMenuSlot, CHEST_MENU_SLOT)
        if (isChestArmor(previousChestStack)) {
            savedChestplateInvSlot = elytraInvSlot
        }
    }

    context(nn: NonNullContext)
    private fun restoreChestSwap() {
        if (pendingChestSwapMenuSlot == -1) return
        if (nn.player.containerMenu !== nn.player.inventoryMenu) return

        swapMenuSlots(pendingChestSwapMenuSlot, CHEST_MENU_SLOT)
        pendingChestSwapMenuSlot = -1
    }

    context(nn: NonNullContext)
    private fun canRequestGlide(): Boolean {
        val player = nn.player
        if (player.isFallFlying || player.onGround()) return false
        if (!isWearingElytra(player)) return false
        if (hasCollisionBelow(player)) return false
        if (player.isInWater || player.isInLava || player.onClimbable()) return false
        if (player.isPassenger || player.abilities.flying || player.hasEffect(MobEffects.LEVITATION)) return false
        return true
    }

    context(nn: NonNullContext)
    private fun refreshMaceAvailability() {
        maceAvailable = findMaceSlot(includeInventory = true).isFound
    }

    context(nn: NonNullContext)
    private fun refreshTarget() {
        val currentTarget = target
        if (currentTarget != null && isTargetInvalid(currentTarget)) {
            target = null
        }

        if (target == null) {
            selectTarget()
        }

        if (isInWater(nn.player)) {
            target = null
        }
    }

    context(nn: NonNullContext)
    private fun selectTarget() {
        val effectiveRange = effectiveSearchRange()
        val comparator = buildTargetComparator()
        var best: Entity? = null

        for (candidate in nn.level.entitiesForRendering()) {
            if (candidate === nn.player || candidate is ExperienceOrb) continue
            if (!candidate.isAlive) continue
            if (candidate is Player && FriendManager.isFriend(candidate)) continue
            if (TargetManager.isSameTeam(candidate)) continue
            if (!matchesTargetType(candidate)) continue
            if (!hasApproachPath(candidate, effectiveRange)) continue
            if (getEntityDistance(candidate) > effectiveRange) continue

            if (best == null || comparator.compare(candidate, best) < 0) {
                best = candidate
            }
        }

        target = best
    }

    context(nn: NonNullContext)
    private fun buildTargetComparator(): Comparator<Entity> {
        return when (sorting) {
            EntitySortChoice.Distance -> Comparator.comparingDouble { it.distanceTo(nn.player).toDouble() }
            EntitySortChoice.Crosshair -> Comparator.comparingDouble { entity ->
                val cameraYaw = nn.mc.gameRenderer.mainCamera().yaw()
                val targetYaw = RotationUtils.getRotationsToEntity(entity).yaw
                Mth.degreesDifferenceAbs(cameraYaw, targetYaw).toDouble()
            }

            EntitySortChoice.Health -> Comparator.comparingDouble { entity ->
                if (entity is LivingEntity) (entity.health + entity.absorptionAmount).toDouble() else 2.0
            }
        }
    }

    context(nn: NonNullContext)
    private fun matchesTargetType(candidate: Entity): Boolean {
        if (candidate is Player && players) {
            if ((!nakeds && !hasArmor(candidate)) || !candidate.isAlive || candidate.deathTime > 0) {
                return false
            }
            return true
        }
        return (isPassive(candidate) && animals && candidate !is Villager) ||
                (isHostile(candidate) && hostiles && (!isNeutral(candidate) || isLookingAtPlayer(candidate))) ||
                (candidate !is PiglinBrute && candidate is Piglin && neutrals) ||
                (candidate is NeutralMob && neutrals)
    }

    context(nn: NonNullContext)
    private fun isTargetInvalid(candidate: Entity): Boolean {
        if (!candidate.isAlive) return true
        if (!nn.player.eyePosition.closerThan(candidate.position(), effectiveSearchRange())) return true
        if (nn.level.getEntity(candidate.id) == null) return true
        if (candidate is Player && FriendManager.isFriend(candidate)) return true
        if (TargetManager.isSameTeam(candidate)) return true
        return false
    }

    private fun effectiveSearchRange(): Double {
        return if (range >= UNLIMITED_RANGE_THRESHOLD) UNLIMITED_RANGE_VALUE else range
    }

    context(nn: NonNullContext)
    private fun hasApproachPath(candidate: Entity, maxRange: Double): Boolean {
        val eyePosition = nn.player.eyePosition
        val targetPosition = candidate.position()
        if (!eyePosition.closerThan(targetPosition, maxRange)) return false

        val targetBounds = candidate.boundingBox.inflate(0.5)
        var solidBlockCount = 0
        val blocked = BlockGetter.traverseBlocks(
            eyePosition,
            targetPosition,
            Unit,
            { _, pos ->
                val state = nn.level.getBlockState(pos)
                if (targetBounds.intersects(pos)) {
                    return@traverseBlocks null
                }
                val collisionShape = state.getCollisionShape(nn.level, pos)
                if (!collisionShape.isEmpty) {
                    if (++solidBlockCount > 1) {
                        return@traverseBlocks true
                    }
                    if (hasNearbyAirSpace(pos)) {
                        return@traverseBlocks null
                    }
                    return@traverseBlocks true
                }
                null
            },
            { false }
        )
        return !blocked
    }

    context(nn: NonNullContext)
    private fun hasNearbyAirSpace(position: BlockPos): Boolean {
        var airBlocks = 0
        val bounds = AABB(position).inflate(0.5, -0.5, 0.5)
        for (neighbor in BlockPos.betweenClosed(bounds)) {
            if (nn.level.getBlockState(neighbor).getCollisionShape(nn.level, neighbor).isEmpty) {
                airBlocks++
            }
        }
        return airBlocks > 2
    }

    context(nn: NonNullContext)
    private fun hasOverheadCollision(): Boolean {
        var solidBlocks = 0
        var bounds = nn.player.boundingBox
        bounds = bounds.setMinY(bounds.maxY).inflate(1.0, 0.0, 1.0)
        for (pos in BlockPos.betweenClosed(bounds)) {
            val above = pos.above()
            if (!nn.level.getBlockState(above).getCollisionShape(nn.level, above).isEmpty) {
                solidBlocks++
            }
        }
        return solidBlocks > 3
    }

    context(nn: NonNullContext)
    private fun hasVisibleEntitySample(entity: Entity): Boolean {
        val bounds = entity.boundingBox
        val eyePosition = nn.player.eyePosition
        var heightFraction = 0.0
        while (heightFraction <= 1.0) {
            val sampleY = bounds.minY + (bounds.maxY - bounds.minY) * heightFraction
            val corners = listOf(
                Vec3(bounds.minX, sampleY, bounds.minZ),
                Vec3(bounds.maxX, sampleY, bounds.minZ),
                Vec3(bounds.minX, sampleY, bounds.maxZ),
                Vec3(bounds.maxX, sampleY, bounds.maxZ)
            ).sortedBy { eyePosition.distanceToSqr(it) }

            for (i in 0 until corners.size - 1) {
                val clip = nn.level.clip(
                    ClipContext(eyePosition, corners[i], ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, nn.player)
                )
                if (clip.type == HitResult.Type.MISS) {
                    return true
                }
            }
            heightFraction += 0.5
        }
        return false
    }

    context(nn: NonNullContext)
    private fun getEntityDistance(entity: Entity): Double {
        val eyePos = nn.player.eyePosition
        val nearest = AutoMaceStrikePlanner.clampToBounds(eyePos, entity.boundingBox)
        return eyePos.distanceTo(nearest)
    }

    context(nn: NonNullContext)
    private fun hasAttachedFirework(entity: Entity): Boolean {
        for (candidate in nn.level.entitiesForRendering()) {
            if (candidate is FireworkRocketEntity && candidate.attachedToEntity === entity) {
                return true
            }
        }
        return false
    }

    context(nn: NonNullContext)
    private fun hasCollisionBelow(entity: LivingEntity): Boolean {
        val expanded = entity.boundingBox.expandTowards(0.0, -0.1, 0.0)
        return !nn.level.noBlockCollision(entity, expanded)
    }

    context(nn: NonNullContext)
    private fun isInWater(player: Player): Boolean {
        val heightOffset = if (player.onGround()) 0.0 else 0.08
        val pos = BlockPos.containing(player.x, player.boundingBox.minY - heightOffset, player.z)
        return nn.level.getBlockState(pos).block === Blocks.WATER || player.isInWater
    }

    context(nn: NonNullContext)
    private fun isInLiquid(player: Player): Boolean = isInWater(player) || player.isInLava

    private fun isWearingElytra(player: Player): Boolean {
        return player.getItemBySlot(EquipmentSlot.CHEST).`is`(Items.ELYTRA)
    }

    private fun isChestArmor(stack: ItemStack): Boolean = stack.`is`(ItemTags.CHEST_ARMOR)

    private fun isMace(stack: ItemStack): Boolean {
        if (stack.isEmpty) return false
        val customName = stack.get(DataComponents.CUSTOM_NAME)
        if (customName != null && maceCompatName == customName) {
            return true
        }
        return stack.`is`(Items.MACE)
    }

    private fun getDurabilityPercent(stack: ItemStack): Float {
        if (!stack.isDamageableItem) return 100.0f
        val remaining = (stack.maxDamage - stack.damageValue).toFloat() / stack.maxDamage.toFloat()
        return (100 - ((1.0f - remaining) * 100.0f).toInt()).toFloat()
    }

    private fun hasArmor(player: Player): Boolean {
        return !player.getItemBySlot(EquipmentSlot.HEAD).isEmpty ||
                !player.getItemBySlot(EquipmentSlot.CHEST).isEmpty ||
                !player.getItemBySlot(EquipmentSlot.LEGS).isEmpty ||
                !player.getItemBySlot(EquipmentSlot.FEET).isEmpty
    }

    private fun isPassive(entity: Entity): Boolean {
        return entity is AbstractFish ||
                entity is AgeableMob ||
                entity is Squid ||
                entity is Dolphin ||
                entity is Villager
    }

    private fun isNeutral(entity: Entity): Boolean {
        return entity is NeutralMob || (entity is AbstractPiglin && entity !is PiglinBrute)
    }

    private fun isHostile(entity: Entity): Boolean {
        if (entity is Enderman) return entity.isCreepy
        if (entity is Wolf) return entity.isAngry
        if (entity is NeutralMob) return entity.isAngry
        if (entity !is AbstractPiglin) {
            return entity is PolarBear || entity is Enemy
        }
        if (entity is PiglinBrute) return true
        if (entity.isBaby) return false
        val armPose = entity.armPose
        return armPose == PiglinArmPose.CROSSBOW_CHARGE ||
                armPose == PiglinArmPose.CROSSBOW_HOLD ||
                armPose == PiglinArmPose.ATTACKING_WITH_MELEE_WEAPON
    }

    context(nn: NonNullContext)
    private fun isLookingAtPlayer(entity: Entity): Boolean {
        if (entity !is LivingEntity) return false
        val eyePos = entity.eyePosition
        val viewDir = Entity.calculateViewVector(entity.xRot, entity.yHeadRot)
        val playerAlignment = getViewAlignment(eyePos, viewDir, nn.player)
        val searchBounds = entity.boundingBox.inflate(16.0)
        for (nearby in nn.level.getEntities(
            entity,
            searchBounds
        ) { it is LivingEntity && it !== nn.player && it.isAlive }) {
            if (getViewAlignment(eyePos, viewDir, nearby) > playerAlignment) {
                return false
            }
        }
        return playerAlignment > 0.5
    }

    private fun getViewAlignment(eyePos: Vec3, viewDir: Vec3, entity: Entity): Double {
        val toEntity = Vec3(entity.x, entity.eyeY, entity.z).subtract(eyePos)
        if (toEntity.lengthSqr() < 1.0e-4) return 1.0
        return viewDir.dot(toEntity.normalize())
    }

    private fun horizontalDistance(a: Vec3, b: Vec3): Double = hypot(a.x - b.x, a.z - b.z)

    private fun getHorizontalSpeedKmh(entity: Entity): Double {
        return hypot(entity.x - entity.xo, entity.z - entity.zo) * 20.0 * 3.6
    }

    context(nn: NonNullContext)
    private fun findChestArmorOrEmptySlot(): Int {
        val armorSlot = findInventorySlot({ isChestArmor(it) }, excludeHotbar = false)
        if (armorSlot != -1) return armorSlot
        return findInventorySlot({ it.isEmpty }, excludeHotbar = false)
    }

    context(nn: NonNullContext)
    private fun findInventorySlot(predicate: (ItemStack) -> Boolean, excludeHotbar: Boolean): Int {
        val minSlot = if (excludeHotbar) 9 else 0
        for (slot in 35 downTo minSlot) {
            if (predicate(nn.player.inventory.getItem(slot))) return slot
        }
        return -1
    }

    context(nn: NonNullContext)
    private fun findHotbarSlot(predicate: (ItemStack) -> Boolean): Int {
        if (predicate(nn.player.mainHandItem)) return nn.player.inventory.selectedSlot
        for (slot in 0..8) {
            if (predicate(nn.player.inventory.getItem(slot))) return slot
        }
        return -1
    }

    context(nn: NonNullContext)
    private fun findMaceSlot(includeInventory: Boolean): SwapSlot {
        val hotbarSlot = findHotbarSlot(::isMace)
        if (hotbarSlot != -1) {
            return SwapSlot(hotbarSlot, hotbar = true, hand = InteractionHand.MAIN_HAND)
        }
        if (includeInventory) {
            val invSlot = findInventorySlot(::isMace, excludeHotbar = true)
            if (invSlot != -1) {
                return SwapSlot(invSlot, hotbar = false, hand = InteractionHand.MAIN_HAND)
            }
        }
        return SwapSlot(-1, hotbar = false, hand = InteractionHand.MAIN_HAND)
    }

    context(nn: NonNullContext)
    private fun findSwapSlot(predicate: (ItemStack) -> Boolean, includeInventory: Boolean): SwapSlot {
        if (predicate(nn.player.offhandItem)) {
            return SwapSlot(-2, hotbar = false, hand = InteractionHand.OFF_HAND)
        }
        val hotbarSlot = findHotbarSlot(predicate)
        if (hotbarSlot != -1) {
            return SwapSlot(hotbarSlot, hotbar = true, hand = InteractionHand.MAIN_HAND)
        }
        if (includeInventory) {
            val invSlot = findInventorySlot(predicate, excludeHotbar = true)
            if (invSlot != -1) {
                return SwapSlot(invSlot, hotbar = false, hand = InteractionHand.MAIN_HAND)
            }
        }
        return SwapSlot(-1, hotbar = false, hand = InteractionHand.MAIN_HAND)
    }

    context(nn: NonNullContext)
    private fun swapTo(slot: SwapSlot): Boolean {
        if (!slot.isFound) return false
        if (slot.hand == InteractionHand.OFF_HAND) return true
        if (slot.hotbar) {
            if (nn.player.inventory.selectedSlot != slot.slot) {
                nn.player.inventory.selectedSlot = slot.slot
            }
            return true
        }
        if (nn.player.containerMenu !== nn.player.inventoryMenu) return false
        ClickSlotUtils.swap(toMenuSlot(slot.slot), nn.player.inventory.selectedSlot)
        return true
    }

    context(nn: NonNullContext)
    private fun swapBack(previousHotbarSlot: Int, slot: SwapSlot) {
        if (!slot.isFound || slot.hand == InteractionHand.OFF_HAND) return
        if (slot.hotbar) {
            if (nn.player.inventory.selectedSlot != previousHotbarSlot && previousHotbarSlot in 0..8) {
                nn.player.inventory.selectedSlot = previousHotbarSlot
            }
        } else if (nn.player.containerMenu === nn.player.inventoryMenu) {
            ClickSlotUtils.swap(toMenuSlot(slot.slot), nn.player.inventory.selectedSlot)
        }
    }

    context(nn: NonNullContext)
    private fun swapMenuSlots(firstSlot: Int, secondSlot: Int) {
        if (firstSlot < 0 || secondSlot < 0) return
        if (firstSlot !in 36..44) {
            ClickSlotUtils.swap(firstSlot, 0)
            ClickSlotUtils.swap(secondSlot, 0)
            ClickSlotUtils.swap(firstSlot, 0)
        } else {
            ClickSlotUtils.swap(secondSlot, firstSlot - 36)
        }
    }

    private fun toMenuSlot(invSlot: Int): Int {
        return if (invSlot in 0..8) invSlot + 36 else invSlot
    }

}
