package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.kernel.gameplay.inventory.EnchantmentUtils
import com.github.epsilon.kernel.gameplay.inventory.FindItemResult
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.math.MathUtils
import com.github.epsilon.kernel.time.TickTimer
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.managers.NotificationManager
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.managers.TargetManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.player.FakePlayer
import com.github.epsilon.settings.group
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.KeyMapping
import net.minecraft.core.BlockPos
import net.minecraft.network.protocol.game.ServerboundAttackPacket
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket
import net.minecraft.tags.ItemTags
import net.minecraft.world.InteractionHand
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.ProjectileUtil
import net.minecraft.world.item.*
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.ceil
import kotlin.math.sqrt

object TriggerBot : Module("Trigger Bot", Category.COMBAT) {

    private enum class TriggerSwingMode {
        Packet,
        Legit,
        Key,
        Simulate,
    }

    private enum class PacketMode {
        PreHandSwing,
        PostHandSwing,
        None,
        Spoof,
        ClientOnly,
    }

    private enum class RaytraceMode {
        CrosshairTarget,
        Raytrace,
    }

    private enum class ShieldBreakerMode {
        StunSlam,
        Normal,
        Spam,
        TickReverse,
    }

    private enum class ShieldFailMode {
        NoAxeDouble,
        AxeSingle,
        NoAxeSingle,
        Random,
    }

    private enum class SwapKeyMode {
        Hold,
        Switch,
    }

    private const val MAX_CENTRED_WAIT_TICKS = 2

    private val sgGeneral = settingGroup("General")
    private val sgAttack = settingGroup("Attack")
    private val sgWeapons = settingGroup("Weapons")
    private val sgBypass = settingGroup("Bypass")

    // General
    private val requireMouseDown by boolSetting("Require Mouse Down", false).group(sgGeneral)
    private val tpsSync by boolSetting("TPS Sync", true).group(sgGeneral)
    private val vanillaCooldown by boolSetting("Vanilla Cooldown", false).group(sgGeneral)
    private val cooldown by doubleSetting("Cooldown", 0.9, 0.0..1.0, 0.05, { vanillaCooldown }).group(sgGeneral)
    private val allowAttributeSwap by boolSetting("Allow Attribute Swap", false, { vanillaCooldown }).group(sgGeneral)
    private val randomRange by boolSetting("Random Range", true).group(sgGeneral)
    private val minRange by doubleSetting("Min Range", 3.0, 0.0..7.0, 0.1, { randomRange }).group(sgGeneral)
    private val maxRange by doubleSetting("Max Range", 3.0, 0.0..7.0, 0.1).group(sgGeneral)
    private val minDelay by intSetting("Min Delay", 10, 0..100, 1).group(sgGeneral)
    private val maxDelay by intSetting("Max Delay", 10, 0..100, 1).group(sgGeneral)
    private val lockTarget by boolSetting("Lock Target", false).group(sgGeneral)
    private val lockTargetRange by doubleSetting("Lock Target Range", 6.0, 0.0..10.0, 0.1, { lockTarget }).group(
        sgGeneral
    )
    private val swingMode by enumSetting("Swing Mode", TriggerSwingMode.Legit).group(sgGeneral)
    private val packetMode by enumSetting(
        "Packet Mode",
        PacketMode.PostHandSwing,
        { swingMode == TriggerSwingMode.Packet },
    ).group(sgGeneral)
    private val raytraceMode by enumSetting("Raytrace Mode", RaytraceMode.CrosshairTarget).group(sgGeneral)
    private val optimizedCrit by boolSetting("Optimized Crit", false).group(sgGeneral)
    private val stunSlamDelayMs by intSetting(
        "Stun Slam Delay MS",
        120,
        0..2000,
        10,
        { breakShield && shieldBreakMode == ShieldBreakerMode.StunSlam },
    ).group(sgGeneral)

    // Attack
    private val smartCrit by boolSetting("Smart Crit", true).group(sgAttack)
    private val critDistance by doubleSetting("Crit Fall Distance", 1.14, 0.0..3.0, 0.02, { smartCrit }).group(sgAttack)
    private val onlySpace by boolSetting("Only Crit", false, { smartCrit }).group(sgAttack)
    private val autoJump by boolSetting("Auto Jump", false, { smartCrit }).group(sgAttack)
    private val ignoreWalls by boolSetting("Ignore Walls", false).group(sgAttack)
    private val ignoreTeams by boolSetting("Ignore Teams", true).group(sgAttack)
    private val pauseEating by boolSetting("Pause While Eating", false).group(sgAttack)

    // Weapons
    private val minPressDuration by intSetting("Min Press Duration", 40, 0..1000, 5).group(sgWeapons)
    private val maxPressDuration by intSetting("Max Press Duration", 55, 0..1000, 5).group(sgWeapons)
    private val fastBreak by boolSetting("Fast Break", true).group(sgWeapons)
    private val breakShield by boolSetting("Break Shield", true).group(sgWeapons)
    private val shieldBreakMode by enumSetting(
        "Shield Break Mode",
        ShieldBreakerMode.StunSlam,
        { breakShield },
    ).group(sgWeapons)
    private val randomFail by boolSetting("Random Fail", false, { breakShield }).group(sgWeapons)
    private val failChance by intSetting("Fail Chance", 10, 0..100, 1, { breakShield && randomFail }).group(sgWeapons)
    private val shieldFailMode by enumSetting(
        "Fail Mode",
        ShieldFailMode.Random,
        { breakShield && randomFail },
    ).group(sgWeapons)
    private val randomizeBreakerDelay by boolSetting("Randomize Breaker Delay", false, { breakShield }).group(sgWeapons)
    private val minBreakerDelay by intSetting(
        "Min Breaker Delay",
        100,
        0..2000,
        10,
        { breakShield && randomizeBreakerDelay },
    ).group(sgWeapons)
    private val maxBreakerDelay by intSetting(
        "Max Breaker Delay",
        250,
        0..2000,
        10,
        { breakShield && randomizeBreakerDelay },
    ).group(sgWeapons)
    private val attackCount by intSetting(
        "Attack Count",
        10,
        1..20,
        1,
        { breakShield && shieldBreakMode == ShieldBreakerMode.Spam },
    ).group(sgWeapons)
    private val swapBackDelay by doubleSetting("Swap Back Delay", 3.0, 0.0..7.0, 0.5, { breakShield }).group(sgWeapons)
    private val onlyWeapon by boolSetting("Only Weapon", false).group(sgWeapons)
    private val reswapSlot by boolSetting("Re-Swap Slot", true).group(sgWeapons)
    private val resetSlot by intSetting("Reset Slot", 1, 1..9, 1, { reswapSlot }).group(sgWeapons)
    private val minResetSlotDelay by intSetting("Min Reset Slot Delay", 100, 0..1000, 10, { reswapSlot }).group(
        sgWeapons
    )
    private val maxResetSlotDelay by intSetting("Max Reset Slot Delay", 200, 0..1000, 10, { reswapSlot }).group(
        sgWeapons
    )
    private val resetToPreviousSlot by boolSetting("Reset To Previous Slot", false, { reswapSlot }).group(sgWeapons)
    private val customItems by boolSetting("Custom Items", true).group(sgWeapons)
    private val allowedItems by itemListSetting(
        "Allowed Items",
        listOf(
            Items.DIAMOND_AXE,
            Items.DIAMOND_SWORD,
            Items.IRON_AXE,
            Items.IRON_SWORD,
            Items.WOODEN_AXE,
            Items.WOODEN_SWORD,
            Items.GOLDEN_AXE,
            Items.GOLDEN_SWORD,
            Items.STONE_AXE,
            Items.STONE_SWORD,
            Items.NETHERITE_AXE,
            Items.NETHERITE_SWORD,
            Items.MACE,
        ),
        { customItems },
    ).group(sgWeapons)
    private val useReset by boolSetting("Use Reset", false).group(sgWeapons)
    private val resetDelay by intSetting("Reset Delay", 100, 0..2000, 10, { useReset }).group(sgWeapons)
    private val swapMace by boolSetting("Swap Mace", false).group(sgWeapons)
    private val smartMace by boolSetting("Smart Mace", true, { swapMace }).group(sgWeapons)
    private val breachSwap by boolSetting("Breach Swap", true).group(sgWeapons)
    private val keybindSwap by boolSetting("Keybind Swap", false, { breachSwap }).group(sgWeapons)
    private val swapKeyMode by enumSetting(
        "Swap Key Mode",
        SwapKeyMode.Hold,
        { breachSwap && keybindSwap },
    ).group(sgWeapons)
    private val swapKeybind by keybindSetting(
        "Swap Keybind",
        KeybindUtils.NONE,
        { breachSwap && keybindSwap },
    ).group(sgWeapons)

    // Bypass
    private val minHitDelay by intSetting("Min Hit Delay", 0, 0..1000, 5).group(sgBypass)
    private val maxHitDelay by intSetting("Max Hit Delay", 0, 0..1000, 5).group(sgBypass)
    private val bypassRaytrace by boolSetting("Raytrace", false).group(sgBypass)
    private val snapRotation by boolSetting("Snap Rotation", false).group(sgBypass)
    private val accurateHitting by boolSetting("Accurate Hitting", false).group(sgBypass)
    private val aimOffset by doubleSetting("Aim Offset", 0.25, 0.0..1.0, 0.05, { accurateHitting }).group(sgBypass)

    private var shouldSwap = false
    private var swapDelay = 0
    private var swapped = false
    private var preSwapSlot = -1
    private var lockedEntity: Entity? = null
    private var killCheckTargetId = -1
    private var killCheckCentredTicks = 0
    private var delay = 0
    private var pendingLegitReleaseTicks = -1
    private var pendingResetDelayTicks = -1
    private var pendingStunSlamTicks = -1
    private var pendingStunSlamTargetId = -1
    private var pendingResetSlotTicks = -1
    private var pendingBypassTargetId = -1
    private var pendingBypassDelayMs = -1
    private var pendingBreakerTicks = -1
    private var pendingBreakerTargetId = -1
    private var manualAttributeSwapReady = false
    private var lastFallDistance = 0.0
    private var doBreachSwap = false

    private val bypassTimer = TickTimer()

    override fun getInfo(): String =
        (if (smartCrit) "Smart" else "Normal") +
                if (breachSwap && keybindSwap) {
                    if (doBreachSwap) " - Breach" else " - Standby"
                } else {
                    ""
                }

    init {
        onEnable {
            resetState()
        }

        onDisable {
            if (pendingLegitReleaseTicks > 0) {
                mc.options.keyAttack.isDown = false
            }
            resetState()
        }

        handler<GameLeftEvent> {
            resetState()
        }

        handler<LevelUpdateEvent> {
            resetState()
        }

        handler<RespawnEvent> {
            resetState()
        }

        safeEventHandler<PacketEvent.Send> { event ->
            when (val packet = event.packet) {
                is ServerboundAttackPacket -> {
                    manualAttributeSwapReady = false
                }

                is ServerboundPlayerActionPacket -> {
                    if (packet.action == ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM &&
                        useReset && player.isUsingItem
                    ) {
                        val ticks = msToTicks(resetDelay.toLong())
                        if (ticks <= 0) {
                            delay = 0
                        } else {
                            pendingResetDelayTicks = ticks
                        }
                    }
                }
            }
        }

        safeEventHandler<KeyPressEvent>(EventPriority.LOWEST) { event ->
            handleBreachKeybind(event.getKey(), event.action)

            if (!shouldResetForManualSlotChange() || event.isCancelled || event.action != InputConstants.PRESS) {
                return@safeEventHandler
            }

            val selectedSlot = player.inventory.selectedSlot
            for (slot in mc.options.keyHotbarSlots.indices) {
                if (slot != selectedSlot && mc.options.keyHotbarSlots[slot].matches(event.keyEvent)) {
                    resetCooldownForManualAttributeSwap()
                    return@safeEventHandler
                }
            }
        }

        handler<MousePressEvent> { event ->
            handleBreachKeybind(KeybindUtils.encodeMouseButton(event.button), event.action)
        }

        safeEventHandler<MouseScrollEvent>(EventPriority.LOWEST) { event ->
            if (!shouldResetForManualSlotChange() || event.isCancelled || event.value == 0.0) {
                return@safeEventHandler
            }
            resetCooldownForManualAttributeSwap()
        }

        safeEventHandler<ClientTickEvent.Pre> {
            tickTimers()
            handleShieldSwapBack()

            if (mc.gui.screen() != null || mc.gui.overlay() != null || !mc.isWindowActive) return@safeEventHandler
            if (pauseEating && player.isUsingItem) return@safeEventHandler
            if (requireMouseDown && !KeybindUtils.isPressed(KeybindUtils.encodeMouseButton(InputConstants.MOUSE_BUTTON_LEFT))) return@safeEventHandler
            if (handleBypassPending()) return@safeEventHandler
            if (!mc.options.keyJump.isDown && player.onGround() && autoJump) {
                player.jumpFromGround()
            }

            val range = rollRange()
            val ent = findAimedEntity(range)

            if (lockTarget && lockedEntity != null) {
                val locked = lockedEntity!!
                if (isLockHeld(locked)) {
                    if (ent == null || ent.id != locked.id) return@safeEventHandler
                } else {
                    lockedEntity = null
                }
            }

            if (ent is LivingEntity &&
                isBlocking(ent) &&
                ent.isOnFire &&
                ent.hurtTime > 0 &&
                breakShield &&
                shieldBreakMode == ShieldBreakerMode.TickReverse
            ) {
                delay = 0
            }

            if (!isAttackCooldownReady(ent)) return@safeEventHandler
            if (!autoCrit()) return@safeEventHandler
            if (ent !is LivingEntity) return@safeEventHandler
            if (ent === FakePlayer.fakePlayer) return@safeEventHandler
            if (!shouldAttack(ent)) return@safeEventHandler
            if (player.distanceTo(ent) > range) return@safeEventHandler

            if (ent is Player && onlyWeapon && !isWeapon(player.mainHandItem.item)) {
                return@safeEventHandler
            }

            if (killCheckBlocked(ent)) return@safeEventHandler
            if (scheduleBypass(ent)) return@safeEventHandler

            runAttackPipeline(ent)
        }
    }

    private fun resetState() {
        shouldSwap = false
        swapDelay = 0
        swapped = false
        preSwapSlot = -1
        lastFallDistance = 0.0
        lockedEntity = null
        killCheckTargetId = -1
        killCheckCentredTicks = 0
        delay = 0
        pendingLegitReleaseTicks = -1
        pendingResetDelayTicks = -1
        pendingStunSlamTicks = -1
        pendingStunSlamTargetId = -1
        pendingResetSlotTicks = -1
        pendingBypassTargetId = -1
        pendingBypassDelayMs = -1
        pendingBreakerTicks = -1
        pendingBreakerTargetId = -1
        manualAttributeSwapReady = false
        doBreachSwap = false
    }

    private fun handleBreachKeybind(key: Int, action: Int) {
        if (!breachSwap || !keybindSwap) return
        if (swapKeybind == KeybindUtils.NONE || key != swapKeybind) return

        if (swapKeyMode == SwapKeyMode.Switch) {
            if (action == InputConstants.PRESS && mc.gui.screen() == null) {
                doBreachSwap = !doBreachSwap
            }
            return
        }

        if (action == InputConstants.PRESS && mc.gui.screen() == null) {
            doBreachSwap = true
        } else if (action == InputConstants.RELEASE) {
            doBreachSwap = false
        }
    }

    private fun shouldResetForManualSlotChange(): Boolean =
        vanillaCooldown && allowAttributeSwap && mc.gui.screen() == null

    private fun resetCooldownForManualAttributeSwap() {
        delay = 0
        manualAttributeSwapReady = true
    }

    private fun rollRange(): Float = if (randomRange) {
        MathUtils.getRandom(minOf(minRange, maxRange), maxOf(minRange, maxRange)).toFloat()
    } else {
        maxRange.toFloat()
    }

    private fun NonNullContext.findAimedEntity(range: Float): Entity? = when (raytraceMode) {
        RaytraceMode.Raytrace -> getRtxTarget(player.yRot, player.xRot, range, ignoreWalls)
        RaytraceMode.CrosshairTarget -> (mc.hitResult as? EntityHitResult)?.entity
    }

    private fun NonNullContext.isStillValidTarget(entity: Entity?, range: Float): Boolean {
        if (entity == null || !entity.isAlive) return false
        if (player.distanceTo(entity) > range) return false
        return isAimedAt(entity, range) && shouldAttack(entity)
    }

    private fun NonNullContext.isLockHeld(entity: Entity): Boolean {
        if (entity !is LivingEntity) return false
        if (!entity.isAlive || entity.isDeadOrDying || entity.deathTime > 0) return false
        return player.distanceTo(entity) <= lockTargetRange
    }

    private fun NonNullContext.isAimedAt(entity: Entity, range: Float): Boolean = when (raytraceMode) {
        RaytraceMode.CrosshairTarget -> {
            val hit = mc.hitResult
            hit is EntityHitResult && hit.entity.id == entity.id
        }

        RaytraceMode.Raytrace -> {
            val aimed = getRtxTarget(player.yRot, player.xRot, range, ignoreWalls)
            aimed != null && aimed.id == entity.id
        }
    }

    private fun NonNullContext.rotationHits(target: Entity, rotation: Rotation): Boolean {
        val eye = player.eyePosition
        val dir = Vec3.directionFromRotation(rotation.pitch, rotation.yaw)
        val reach = maxOf(player.distanceTo(target).toDouble() + 1.0, maxRange)
        return target.boundingBox.inflate(0.05)
            .clip(eye, eye.add(dir.scale(reach)))
            .isPresent
    }

    private fun NonNullContext.centreMiss(target: Entity, rotation: Rotation): Double {
        val box = target.boundingBox
        val eye = player.eyePosition
        val dir = Vec3.directionFromRotation(rotation.pitch, rotation.yaw)
        val toCentre = box.center.subtract(eye)

        val along = toCentre.dot(dir)
        if (along <= 0.0) return Double.MAX_VALUE

        val miss = toCentre.subtract(dir.scale(along))
        val nx = miss.x / maxOf(box.xsize * 0.5, 1.0E-4)
        val ny = miss.y / maxOf(box.ysize * 0.5, 1.0E-4)
        val nz = miss.z / maxOf(box.zsize * 0.5, 1.0E-4)
        return sqrt(nx * nx + ny * ny + nz * nz)
    }

    private fun NonNullContext.killCheckBlocked(target: Entity): Boolean {
        if (!snapRotation && !accurateHitting) return false

        val sent = RotationManager.getLastRotation()
        if (snapRotation && !rotationHits(target, sent)) return true

        if (accurateHitting) {
            val centred = aimOffset > 0.0 && centreMiss(target, sent) < aimOffset

            if (killCheckTargetId != target.id) {
                killCheckTargetId = target.id
                killCheckCentredTicks = 0
            }

            if (!centred) {
                killCheckCentredTicks = 0
                return false
            }

            return ++killCheckCentredTicks <= MAX_CENTRED_WAIT_TICKS
        }

        return false
    }

    private fun NonNullContext.attack(entity: Entity) {
        when (swingMode) {
            TriggerSwingMode.Packet -> {
                when (packetMode) {
                    PacketMode.None, PacketMode.Spoof -> {
                        gameMode.attack(player, entity)
                        SwingMode.Packet.attackSwing(InteractionHand.MAIN_HAND)
                    }

                    PacketMode.ClientOnly, PacketMode.PostHandSwing -> {
                        gameMode.attack(player, entity)
                        SwingMode.Both.attackSwing(InteractionHand.MAIN_HAND)
                    }

                    PacketMode.PreHandSwing -> {
                        SwingMode.Packet.attackSwing(InteractionHand.MAIN_HAND)
                        gameMode.attack(player, entity)
                    }
                }
            }

            TriggerSwingMode.Key -> KeyMapping.click(mc.options.keyAttack.key)

            TriggerSwingMode.Legit -> pressLegitAttack()

            TriggerSwingMode.Simulate -> {
                if (mc.missTime == 10000) {
                    mc.missTime = 0
                }
                KeyMapping.click(mc.options.keyAttack.key)
            }
        }
    }

    private fun NonNullContext.missSwing() {
        when (swingMode) {
            TriggerSwingMode.Packet -> SwingMode.Packet.attackSwing(InteractionHand.MAIN_HAND)
            TriggerSwingMode.Key -> KeyMapping.click(mc.options.keyAttack.key)
            TriggerSwingMode.Simulate -> {
                if (mc.missTime == 10000) {
                    mc.missTime = 0
                }
                KeyMapping.click(mc.options.keyAttack.key)
            }

            TriggerSwingMode.Legit -> pressLegitAttack()
        }
    }

    private fun pressLegitAttack() {
        mc.options.keyAttack.isDown = true
        val pressMs = MathUtils.getRandom(
            minOf(minPressDuration, maxPressDuration),
            maxOf(minPressDuration, maxPressDuration)
        )
        val releaseTicks = msToTicks(pressMs.toLong())
        if (releaseTicks <= 0) {
            mc.options.keyAttack.isDown = false
        } else {
            pendingLegitReleaseTicks = releaseTicks
        }
    }

    private fun scheduleBypass(ent: Entity): Boolean {
        if (pendingBypassDelayMs >= 0) return true
        val ms = MathUtils.getRandom(minOf(minHitDelay, maxHitDelay), maxOf(minHitDelay, maxHitDelay))
        if (ms <= 0) return false
        pendingBypassTargetId = ent.id
        pendingBypassDelayMs = ms
        bypassTimer.reset()
        return true
    }

    private fun NonNullContext.handleBypassPending(): Boolean {
        if (pendingBypassDelayMs < 0) return false
        if (!bypassTimer.tick(pendingBypassDelayMs)) return true

        val target = level.getEntity(pendingBypassTargetId)
        pendingBypassDelayMs = -1
        pendingBypassTargetId = -1

        val range = rollRange()
        val onHitbox = target != null && isStillValidTarget(target, range)
        if (bypassRaytrace && !onHitbox) {
            missSwing()
            delay = getDelay()
            return true
        }

        if (target != null && shouldAttack(target) && autoCrit() && player.distanceTo(target) <= range) {
            if (killCheckBlocked(target)) {
                pendingBypassTargetId = target.id
                pendingBypassDelayMs = 1
                bypassTimer.reset()
                return true
            }
            runAttackPipeline(target)
        }
        return true
    }

    private fun NonNullContext.runAttackPipeline(ent: Entity) {
        if (ent is LivingEntity) {
            if (isBlocking(ent) && breakShield) {
                if (holdBreakerBack(ent)) return
                val failMode = rollShieldFail()
                if (failMode != null) {
                    runShieldFail(ent, failMode)
                } else {
                    shouldSwap = true
                    when (shieldBreakMode) {
                        ShieldBreakerMode.Normal, ShieldBreakerMode.StunSlam -> {
                            preSwapSlot = player.inventory.selectedSlot
                            val axe = InvUtils.findInHotbarNoOffhand { it.`is`(ItemTags.AXES) }
                            if (axe.found()) {
                                InvUtils.swap(axe.slot, false)
                            }
                            swapped = true
                            swapDelay = 0
                            attack(ent)

                            if (shieldBreakMode == ShieldBreakerMode.StunSlam) {
                                NotificationManager.info(translatedName, "Try stun slam...", hashCode())
                                lastFallDistance = player.fallDistance
                                scheduleStunSlamFollowup(ent)
                            }
                        }

                        ShieldBreakerMode.TickReverse -> {
                            val axe = InvUtils.findInHotbarNoOffhand { it.`is`(ItemTags.AXES) }
                            if (ent.isOnFire && ent.hurtTime > 0) {
                                val sword = InvUtils.findInHotbarNoOffhand { it.`is`(ItemTags.SWORDS) }
                                if (sword.found()) InvUtils.swap(sword.slot, false)
                                attack(ent)
                                if (axe.found()) InvUtils.swap(axe.slot, false)
                                attack(ent)
                                delay = getDelay()
                            } else {
                                if (axe.found()) InvUtils.swap(axe.slot, false)
                                attack(ent)
                            }
                        }

                        ShieldBreakerMode.Spam -> {
                            val densityMace = InvUtils.findInHotbarNoOffhand {
                                EnchantmentUtils.hasEnchantment(it, Enchantments.DENSITY)
                            }
                            if (densityMace.found()) InvUtils.swap(densityMace.slot, false)
                            repeat(attackCount) {
                                attack(ent)
                            }
                        }
                    }
                }
            } else {
                if (breachSwap && shouldBreachSwap()) {
                    val breachItem = InvUtils.findInHotbarNoOffhand {
                        EnchantmentUtils.hasEnchantment(it, Enchantments.BREACH)
                    }
                    if (breachItem.found()) {
                        preSwapSlot = player.inventory.selectedSlot
                        InvUtils.swap(breachItem.slot, true)
                        shouldSwap = true
                    }
                }

                if (swapMace) {
                    val bestMace = findBestMace(ent, player.fallDistance)
                    if (bestMace.found()) {
                        preSwapSlot = player.inventory.selectedSlot
                        InvUtils.swap(bestMace.slot, false)
                        shouldSwap = true
                    }
                }

                attack(ent)
            }
        }

        if (reswapSlot && shouldSwap) {
            val targetSlot = if (resetToPreviousSlot && preSwapSlot != -1) preSwapSlot else resetSlot - 1
            if (player.inventory.selectedSlot == targetSlot) {
                shouldSwap = false
                pendingResetSlotTicks = -1
            } else {
                val delayMs = MathUtils.getRandom(
                    minOf(minResetSlotDelay, maxResetSlotDelay),
                    maxOf(minResetSlotDelay, maxResetSlotDelay),
                )
                val ticks = msToTicks(delayMs.toLong())
                if (ticks <= 0) {
                    player.inventory.selectedSlot = targetSlot
                    shouldSwap = false
                } else {
                    pendingResetSlotTicks = ticks
                }
            }
        }

        if (swapped) {
            InvUtils.swapBack()
        }

        if (lockTarget && ent is LivingEntity && isLockHeld(ent)) {
            lockedEntity = ent
        }

        delay = getDelay()
    }

    private fun holdBreakerBack(target: LivingEntity): Boolean {
        if (!randomizeBreakerDelay) return false

        if (pendingBreakerTargetId != target.id) {
            pendingBreakerTargetId = target.id
            val delayMs =
                MathUtils.getRandom(minOf(minBreakerDelay, maxBreakerDelay), maxOf(minBreakerDelay, maxBreakerDelay))
            pendingBreakerTicks = maxOf(0, msToTicks(delayMs.toLong()))
        }

        return pendingBreakerTicks > 0
    }

    private fun NonNullContext.releaseBreakerHold() {
        if (pendingBreakerTargetId == -1) return

        val held = level.getEntity(pendingBreakerTargetId)
        if (held !is LivingEntity || !held.isAlive || !isBlocking(held)) {
            pendingBreakerTargetId = -1
            pendingBreakerTicks = -1
        }
    }

    private fun rollShieldFail(): ShieldFailMode? {
        if (!randomFail || failChance <= 0) return null
        if (MathUtils.getRandom(1, 100) > failChance) return null

        if (shieldFailMode != ShieldFailMode.Random) return shieldFailMode
        return when (MathUtils.getRandom(0, 2)) {
            0 -> ShieldFailMode.NoAxeDouble
            1 -> ShieldFailMode.AxeSingle
            else -> ShieldFailMode.NoAxeSingle
        }
    }

    private fun NonNullContext.runShieldFail(target: Entity, mode: ShieldFailMode) {
        pendingStunSlamTicks = -1
        pendingStunSlamTargetId = -1
        when (mode) {
            ShieldFailMode.NoAxeDouble -> {
                attack(target)
                attack(target)
            }

            ShieldFailMode.AxeSingle -> {
                shouldSwap = true
                preSwapSlot = player.inventory.selectedSlot
                val axe = InvUtils.findInHotbarNoOffhand { it.`is`(ItemTags.AXES) }
                if (axe.found()) InvUtils.swap(axe.slot, false)
                swapped = true
                swapDelay = 0
                attack(target)
            }

            ShieldFailMode.NoAxeSingle -> attack(target)
            ShieldFailMode.Random -> Unit
        }
    }

    private fun NonNullContext.findBestMace(target: LivingEntity, fallDistance: Double): FindItemResult {
        if (fallDistance < 1.5) return FindItemResult(-1, 0, 0)

        val windBurst = InvUtils.findInHotbarNoOffhand {
            it.item is MaceItem && EnchantmentUtils.hasEnchantment(it, Enchantments.WIND_BURST)
        }
        val breach = InvUtils.findInHotbarNoOffhand {
            it.item is MaceItem && EnchantmentUtils.hasEnchantment(it, Enchantments.BREACH)
        }
        val density = InvUtils.findInHotbarNoOffhand {
            it.item is MaceItem && EnchantmentUtils.hasEnchantment(it, Enchantments.DENSITY)
        }
        val raw = InvUtils.findInHotbarNoOffhand { it.item is MaceItem }

        if (!smartMace) {
            return if (raw.found()) raw else FindItemResult(-1, 0, 0)
        }

        if (isBlocking(target)) {
            if (windBurst.found()) return windBurst
            return if (preferDensity(fallDistance)) {
                firstFound(density, breach, raw)
            } else {
                firstFound(breach, density, raw)
            }
        }

        return if (preferDensity(fallDistance)) {
            firstFound(density, breach, windBurst, raw)
        } else {
            firstFound(breach, density, windBurst, raw)
        }
    }

    private fun NonNullContext.preferDensity(fallDistance: Double): Boolean {
        return if (player.mainHandItem.`is`(ItemTags.AXES)) {
            fallDistance >= 7.0
        } else {
            fallDistance >= 8.0
        }
    }

    private fun firstFound(vararg results: FindItemResult): FindItemResult {
        for (result in results) {
            if (result.found()) return result
        }
        return FindItemResult(-1, 0, 0)
    }

    private fun msToTicks(ms: Long): Int {
        if (ms <= 0L) return 0
        return ceil(ms / 50.0).toInt()
    }

    private fun NonNullContext.scheduleStunSlamFollowup(target: Entity) {
        val ticks = msToTicks(stunSlamDelayMs.toLong())
        if (ticks <= 0) {
            runStunSlamFollowup(target.id)
        } else {
            pendingStunSlamTargetId = target.id
            pendingStunSlamTicks = ticks
        }
    }

    private fun NonNullContext.runStunSlamFollowup(targetId: Int) {
        val target = level.getEntity(targetId)
        if (target !is LivingEntity) return
        if (swapMace) {
            val mace = findBestMace(target, lastFallDistance)
            if (mace.found()) {
                InvUtils.swap(mace.slot, false)
            }
            lastFallDistance = 0.0
        }
        pendingResetSlotTicks = -1
        if (!shouldAttack(target)) return
        attack(target)
        swapDelay = 0
    }

    private fun NonNullContext.tickTimers() {
        if (delay > 0) delay--

        if (pendingResetDelayTicks > 0) {
            pendingResetDelayTicks--
            if (pendingResetDelayTicks == 0) {
                delay = 0
                pendingResetDelayTicks = -1
            }
        }

        if (pendingLegitReleaseTicks > 0) {
            pendingLegitReleaseTicks--
            if (pendingLegitReleaseTicks == 0) {
                mc.options.keyAttack.isDown = false
                pendingLegitReleaseTicks = -1
            }
        }

        if (pendingStunSlamTicks > 0) {
            pendingStunSlamTicks--
            if (pendingStunSlamTicks == 0) {
                runStunSlamFollowup(pendingStunSlamTargetId)
                pendingStunSlamTargetId = -1
                pendingStunSlamTicks = -1
            }
        }

        releaseBreakerHold()
        if (pendingBreakerTicks > 0) pendingBreakerTicks--

        if (pendingResetSlotTicks > 0) {
            pendingResetSlotTicks--
            if (pendingResetSlotTicks == 0) {
                val targetSlot = if (resetToPreviousSlot && preSwapSlot != -1) preSwapSlot else resetSlot - 1
                player.inventory.selectedSlot = targetSlot
                shouldSwap = false
                pendingResetSlotTicks = -1
            }
        }
    }

    private fun NonNullContext.handleShieldSwapBack() {
        if (!swapped || pendingStunSlamTicks > 0) return

        if (swapDelay < swapBackDelay) {
            swapDelay++
        } else {
            if (reswapSlot) {
                val targetSlot = if (resetToPreviousSlot && preSwapSlot != -1) preSwapSlot else resetSlot - 1
                player.inventory.selectedSlot = targetSlot
            } else if (preSwapSlot != -1) {
                player.inventory.selectedSlot = preSwapSlot
            }
            preSwapSlot = -1
            swapped = false
            swapDelay = 0
        }
    }

    private fun isBlocking(entity: LivingEntity): Boolean {
        if (entity.isBlocking) return true
        if (!fastBreak) return false

        val activeItem = entity.useItem
        val anim = activeItem.useAnimation
        if (anim == ItemUseAnimation.EAT || anim == ItemUseAnimation.DRINK) {
            return false
        }
        val isUsingShield = activeItem.item is ShieldItem
        val hasShieldInHand = entity.offhandItem.item is ShieldItem || entity.mainHandItem.item is ShieldItem
        return isUsingShield || (hasShieldInHand && entity.isUsingItem)
    }

    private fun NonNullContext.shouldBreachSwap(): Boolean {
        val breach = InvUtils.findInHotbarNoOffhand {
            EnchantmentUtils.hasEnchantment(it, Enchantments.BREACH)
        }
        if (player.fallDistance > 1.5) return false
        if (keybindSwap) return doBreachSwap && breach.found()
        return breachSwap && breach.found()
    }

    private fun NonNullContext.isAttackCooldownReady(target: Entity?): Boolean {
        if (!vanillaCooldown) return delay <= 0

        val maceFall = player.fallDistance > 1.5
        val shieldBreak = target is LivingEntity && breakShield && isBlocking(target)
        if (maceFall || shieldBreak) return delay <= 0

        if (allowAttributeSwap && manualAttributeSwapReady) return true

        return player.getAttackStrengthScale(0.0f) >= cooldown.toFloat()
    }

    private fun NonNullContext.getDelay(): Int {
        val d1 = scaleDelay(minDelay)
        val d2 = scaleDelay(maxDelay)
        return MathUtils.getRandom(minOf(d1, d2), maxOf(d1, d2))
    }

    private fun NonNullContext.scaleDelay(ticks: Int): Int {
        if (!tpsSync) return ticks
        val rate = level.tickRateManager().tickrate().coerceAtLeast(1.0f)
        return (ticks * 20.0f / rate).toInt()
    }

    private fun NonNullContext.shouldAttack(entity: Entity?): Boolean {
        if (entity == null || entity === FakePlayer.fakePlayer) return false
        if (entity is LivingEntity) {
            if (entity.isDeadOrDying || !entity.showVehicleHealth() || entity.deathTime > 0) {
                return false
            }
        }

        if (entity is Player) {
            if (FriendManager.isFriend(entity)) return false
            if (ignoreTeams && TargetManager.isSameTeam(entity)) return false
        }

        return !onlyWeapon || isWeapon(player.mainHandItem.item)
    }

    private fun isWeapon(item: Item): Boolean {
        if (customItems && item in allowedItems) return true
        val stack = item.defaultInstance
        return stack.`is`(ItemTags.AXES) || stack.`is`(ItemTags.SWORDS) || item is MaceItem
    }

    private fun NonNullContext.getRtxTarget(yaw: Float, pitch: Float, distance: Float, ignoreWalls: Boolean): Entity? {
        val blockHit = if (ignoreWalls) null else rayTrace(distance.toDouble(), yaw, pitch)
        val eyePos = player.eyePosition
        var maxDistSq = distance.toDouble() * distance.toDouble()
        if (blockHit != null && blockHit.type != HitResult.Type.MISS) {
            maxDistSq = blockHit.location.distanceToSqr(eyePos)
        }

        val look = Vec3.directionFromRotation(pitch, yaw)
        val end = eyePos.add(look.scale(distance.toDouble()))
        val box = player.boundingBox.expandTowards(look.scale(distance.toDouble())).inflate(1.0, 1.0, 1.0)

        val entityHit = ProjectileUtil.getEntityHitResult(
            player,
            eyePos,
            end,
            box,
            { !it.isSpectator && it.isPickable },
            maxDistSq,
        ) ?: return null

        val hitDistSq = eyePos.distanceToSqr(entityHit.location)
        return if (hitDistSq < maxDistSq || blockHit == null) entityHit.entity else null
    }

    private fun NonNullContext.rayTrace(distance: Double, yaw: Float, pitch: Float): HitResult {
        val partialTick = mc.deltaTracker.getGameTimeDeltaPartialTick(true)
        val eyePos = player.getEyePosition(partialTick)
        val look = Vec3.directionFromRotation(pitch, yaw)
        val end = eyePos.add(look.scale(distance))
        return level.clip(ClipContext(eyePos, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player))
    }

    private fun NonNullContext.autoCrit(): Boolean {
        val skipCrit = !smartCrit ||
                player.abilities.flying ||
                player.isFallFlying ||
                player.hasEffect(MobEffects.BLINDNESS) ||
                player.isSuppressingSlidingDownLadder ||
                level.getBlockState(BlockPos.containing(player.position())).`is`(Blocks.COBWEB)

        if (player.fallDistance > 1.0 && player.fallDistance < critDistance) {
            return false
        }

        val input = mc.options.keyJump.isDown ||
                mc.options.keyLeft.isDown ||
                mc.options.keyRight.isDown ||
                mc.options.keyDown.isDown ||
                mc.options.keyUp.isDown

        if (!mc.options.keyJump.isDown && (!onlySpace || !(input && optimizedCrit)) && !autoJump) {
            return true
        }

        if (player.isInLava) return true
        if (!skipCrit) return !player.onGround() && player.fallDistance > 0.0
        return true
    }

}
