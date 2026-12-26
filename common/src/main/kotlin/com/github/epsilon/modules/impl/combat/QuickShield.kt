package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.HandleKeybindsEvent
import com.github.epsilon.events.impl.KeyPressEvent
import com.github.epsilon.events.impl.MousePressEvent
import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.events.impl.RespawnEvent
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.kernel.gameplay.inventory.ClickSlotUtils
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.kernel.gameplay.player.PlayerUtils
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.managers.TargetManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.movement.NoSlowdown
import com.github.epsilon.settings.group
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.core.component.DataComponents
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket
import net.minecraft.tags.ItemTags
import net.minecraft.util.Mth
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.entity.item.PrimedTnt
import net.minecraft.world.entity.monster.Creeper
import net.minecraft.world.entity.monster.Monster
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.entity.projectile.arrow.AbstractArrow
import net.minecraft.world.entity.projectile.hurtingprojectile.AbstractHurtingProjectile
import net.minecraft.world.item.BowItem
import net.minecraft.world.item.CrossbowItem
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.MaceItem
import net.minecraft.world.item.ShieldItem
import net.minecraft.world.item.TridentItem
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.abs

object QuickShield : Module("Quick Shield", Category.COMBAT) {

    enum class KeyMode {
        Hold,
        Toggle,
    }

    private enum class ShieldSource {
        Offhand,
        Mainhand,
        Hotbar,
        Inventory,
    }

    private data class ShieldLocation(
        val source: ShieldSource,
        val slot: Int,
        val hand: InteractionHand,
    )

    private data class PendingRestore(
        val source: ShieldSource,
        val originalSlot: Int,
        val sourceSlot: Int,
    )

    private data class Threat(
        val aimPoint: Vec3,
        val priority: Int,
        val distanceSq: Double,
    )

    private val sgGeneral = settingGroup("General")
    private val sgDanger = settingGroup("Auto Danger")

    // General
    private val shieldKey by keybindSetting("Shield Key", KeybindUtils.NONE).group(sgGeneral)
    private val keyMode by enumSetting("Key Mode", KeyMode.Hold).group(sgGeneral)
    private val searchInventory by boolSetting("Search Inventory", true).group(sgGeneral)
    private val swapBack by boolSetting("Swap Back", true).group(sgGeneral)
    private val pauseAura by boolSetting("Pause Aura", true).group(sgGeneral)
    private val silentRotate by boolSetting("Silent Rotate", true).group(sgGeneral)
    private val rotateOnKey by boolSetting("Rotate On Key", false, { silentRotate }).group(sgGeneral)
    private val rotationSpeed by intSetting("Rotation Speed", 180, 10..180, 10, { silentRotate }).group(sgGeneral)

    // Auto Danger
    private val autoBlock by boolSetting("Auto Block", true).group(sgDanger)
    private val holdTicks by intSetting("Hold Ticks", 8, 1..40, 1, { autoBlock }).group(sgDanger)
    private val pauseOnEat by boolSetting("Pause On Eat", true, { autoBlock }).group(sgDanger)
    private val ignoreFriends by boolSetting("Ignore Friends", true, { autoBlock }).group(sgDanger)
    private val avoidAxe by boolSetting("Avoid Axe", false, { autoBlock }).group(sgDanger)
    private val blockPlayers by boolSetting("Block Players", true, { autoBlock }).group(sgDanger)
    private val playerRange by doubleSetting(
        "Player Range",
        4.5,
        2.0..8.0,
        0.5,
        { autoBlock && blockPlayers },
    ).group(sgDanger)
    private val maceRange by doubleSetting(
        "Mace Range",
        8.0,
        3.0..16.0,
        0.5,
        { autoBlock && blockPlayers },
    ).group(sgDanger)
    private val blockProjectiles by boolSetting("Block Projectiles", true, { autoBlock }).group(sgDanger)
    private val projectileRange by doubleSetting(
        "Projectile Range",
        14.0,
        4.0..32.0,
        1.0,
        { autoBlock && blockProjectiles },
    ).group(sgDanger)
    private val blockMobs by boolSetting("Block Mobs", true, { autoBlock }).group(sgDanger)
    private val blockExplosives by boolSetting("Block Explosives", true, { autoBlock }).group(sgDanger)

    private var keyHeld = false
    private var keyToggled = false
    private var autoHoldTicksLeft = 0
    private var lastAutoAimPoint: Vec3? = null

    private var blocking = false
    private var activeHand: InteractionHand? = null
    private var activeSwap: PendingRestore? = null
    private var pendingRestore: PendingRestore? = null
    private var restoreReady = false

    val isPausingAura: Boolean
        get() = isEnabled && pauseAura && (blocking || pendingRestore != null)

    override fun getInfo(): String? = when {
        blocking -> "Blocking"
        autoBlock -> "Auto"
        else -> "Key"
    }

    init {
        onEnable {
            keyHeld = false
            keyToggled = false
            autoHoldTicksLeft = 0
            lastAutoAimPoint = null
        }

        onDisable {
            keyHeld = false
            keyToggled = false
            autoHoldTicksLeft = 0
            lastAutoAimPoint = null
            runSafe { stopBlocking() }
            if (mc.player == null || mc.connection == null) {
                blocking = false
                activeHand = null
                activeSwap = null
                pendingRestore = null
                restoreReady = false
            }
        }

        handler<GameLeftEvent>(alwaysListening = true) {
            clearAllState()
        }

        handler<RespawnEvent>(alwaysListening = true) {
            clearAllState()
        }

        handler<KeyPressEvent> { event ->
            handleBindEvent(event.getKey(), event.action)
        }

        handler<MousePressEvent> { event ->
            handleBindEvent(KeybindUtils.encodeMouseButton(event.button), event.action)
        }

        // Wait for a protocol tick boundary before restoring hotbar/inventory slot after RELEASE_USE_ITEM.
        handler<PacketEvent.Send>(priority = EventPriority.LOWEST, alwaysListening = true) { event ->
            if (!event.isCancelled && pendingRestore != null && event.packet is ServerboundClientTickEndPacket) {
                restoreReady = true
            }
        }

        safeEventHandler<ClientTickEvent.Pre>(priority = EventPriority.HIGHEST, alwaysListening = true) {
            if (pendingRestore != null && restoreReady) {
                restorePendingSlot()
            }
        }

        // Prevent vanilla handleKeybinds from releasing the shield when right-click is not physically held.
        safeEventHandler<HandleKeybindsEvent>(priority = EventPriority.HIGH) { event ->
            if (blocking) {
                event.cancel()
            }
        }

        safeEventHandler<PlayerTickEvent.Pre>(priority = EventPriority.HIGH) {
            if (player.isDeadOrDying || player.isSpectator) {
                if (blocking) stopBlocking()
                autoHoldTicksLeft = 0
                lastAutoAimPoint = null
                return@safeEventHandler
            }

            if (mc.gui.screen() != null) {
                keyHeld = false
                if (blocking) stopBlocking()
                return@safeEventHandler
            }

            if (pendingRestore != null) {
                return@safeEventHandler
            }

            // Keep keyHeld synchronized in case a release event was missed (e.g., focus loss).
            if (keyMode == KeyMode.Hold && shieldKey != KeybindUtils.NONE) {
                keyHeld = KeybindUtils.isPressed(shieldKey)
            }

            val manualWant = isManualActive()

            val threat = if (autoBlock || (manualWant && silentRotate && rotateOnKey)) {
                findHighestPriorityThreat()
            } else {
                null
            }

            if (autoBlock) {
                if (threat != null) {
                    autoHoldTicksLeft = holdTicks
                    lastAutoAimPoint = threat.aimPoint
                } else if (autoHoldTicksLeft > 0) {
                    autoHoldTicksLeft--
                    if (autoHoldTicksLeft == 0) {
                        lastAutoAimPoint = null
                    }
                }
            } else {
                autoHoldTicksLeft = 0
                lastAutoAimPoint = null
            }

            val autoWant = autoBlock &&
                autoHoldTicksLeft > 0 &&
                !(pauseOnEat && !blocking && (PlayerUtils.isEating() || NoSlowdown.isWorking()))

            val shouldBlock = manualWant || autoWant
            if (!shouldBlock) {
                if (blocking) stopBlocking()
                return@safeEventHandler
            }

            val aimPoint = when {
                autoWant -> threat?.aimPoint ?: lastAutoAimPoint
                manualWant && rotateOnKey -> threat?.aimPoint
                else -> null
            }

            if (silentRotate && aimPoint != null) {
                val targetRot = RotationUtils.calculate(player.eyePosition, aimPoint)
                RotationManager.setRotations(targetRot, rotationSpeed.toDouble(), RotationPriority.Highest)
            }

            if (!blocking) {
                startBlocking()
            } else {
                maintainBlocking()
            }
        }
    }

    private fun handleBindEvent(keyCode: Int, action: Int) {
        if (shieldKey == KeybindUtils.NONE || keyCode != shieldKey) return
        if (action == InputConstants.RELEASE) {
            if (keyMode == KeyMode.Hold) {
                keyHeld = false
            }
            return
        }
        if (action == InputConstants.PRESS && mc.gui.screen() == null) {
            when (keyMode) {
                KeyMode.Hold -> keyHeld = true
                KeyMode.Toggle -> keyToggled = !keyToggled
            }
        }
    }

    private fun isManualActive(): Boolean = when (keyMode) {
        KeyMode.Hold -> keyHeld
        KeyMode.Toggle -> keyToggled
    }

    private fun NonNullContext.findUsableShield(): ShieldLocation? {
        if (isUsableShield(player.offhandItem)) {
            return ShieldLocation(ShieldSource.Offhand, 40, InteractionHand.OFF_HAND)
        }

        val selectedSlot = player.inventory.selectedSlot
        if (isUsableShield(player.mainHandItem)) {
            return ShieldLocation(ShieldSource.Mainhand, selectedSlot, InteractionHand.MAIN_HAND)
        }

        for (slot in 0..8) {
            if (isUsableShield(player.inventory.getItem(slot))) {
                return ShieldLocation(ShieldSource.Hotbar, slot, InteractionHand.MAIN_HAND)
            }
        }

        if (searchInventory && player.containerMenu === player.inventoryMenu) {
            for (slot in 9..35) {
                if (isUsableShield(player.inventory.getItem(slot))) {
                    return ShieldLocation(ShieldSource.Inventory, slot, InteractionHand.MAIN_HAND)
                }
            }
        }

        return null
    }

    private fun NonNullContext.isUsableShield(stack: ItemStack): Boolean {
        if (stack.isEmpty) return false
        if (stack.item !is ShieldItem && !stack.has(DataComponents.BLOCKS_ATTACKS)) return false
        return !player.cooldowns.isOnCooldown(stack)
    }

    private fun NonNullContext.startBlocking() {
        val location = findUsableShield() ?: return
        val originalSlot = player.inventory.selectedSlot

        // If the player is currently using a non-shield item (e.g., food when pressing hotkey), release it first.
        if (player.isUsingItem && !isUsableShield(player.useItem)) {
            gameMode.releaseUsingItem(player)
        }

        val swap = when (location.source) {
            ShieldSource.Offhand, ShieldSource.Mainhand -> null
            ShieldSource.Hotbar -> {
                InvUtils.swap(location.slot, false)
                PendingRestore(ShieldSource.Hotbar, originalSlot, location.slot)
            }

            ShieldSource.Inventory -> {
                if (player.containerMenu !== player.inventoryMenu) return
                ClickSlotUtils.swap(location.slot, originalSlot)
                PendingRestore(ShieldSource.Inventory, originalSlot, location.slot)
            }
        }

        val handStack = player.getItemInHand(location.hand)
        if (!isUsableShield(handStack)) {
            if (swap != null && swapBack) {
                queueRestore(swap)
            }
            return
        }

        val result = gameMode.useItem(player, location.hand)
        if (result.consumesAction() || player.isUsingItem) {
            blocking = true
            activeHand = location.hand
            activeSwap = swap
        } else if (swap != null && swapBack) {
            queueRestore(swap)
        }
    }

    private fun NonNullContext.maintainBlocking() {
        val hand = activeHand
        if (hand == null) {
            stopBlocking()
            return
        }

        val stack = player.getItemInHand(hand)
        if (!isUsableShield(stack)) {
            stopBlocking()
            return
        }

        if (!player.isUsingItem || player.usedItemHand != hand) {
            gameMode.useItem(player, hand)
        }
    }

    private fun NonNullContext.stopBlocking() {
        val swap = activeSwap
        blocking = false
        activeHand = null
        activeSwap = null

        if (player.isUsingItem && (player.useItem.item is ShieldItem || player.useItem.has(DataComponents.BLOCKS_ATTACKS))) {
            gameMode.releaseUsingItem(player)
        }

        if (swap != null && swapBack) {
            queueRestore(swap)
        }
    }

    private fun queueRestore(swap: PendingRestore) {
        restoreReady = false
        pendingRestore = swap
    }

    private fun NonNullContext.restorePendingSlot() {
        val restore = pendingRestore ?: return
        pendingRestore = null
        restoreReady = false

        when (restore.source) {
            ShieldSource.Hotbar -> {
                if (restore.originalSlot in 0..8 && player.inventory.selectedSlot != restore.originalSlot) {
                    InvUtils.swap(restore.originalSlot, false)
                }
            }

            ShieldSource.Inventory -> {
                if (restore.originalSlot in 0..8 && player.containerMenu === player.inventoryMenu) {
                    ClickSlotUtils.swap(restore.sourceSlot, restore.originalSlot)
                }
            }

            ShieldSource.Offhand, ShieldSource.Mainhand -> Unit
        }
    }

    private fun NonNullContext.findHighestPriorityThreat(): Threat? {
        var best: Threat? = null

        fun consider(candidate: Threat?) {
            if (candidate == null) return
            val current = best
            if (current == null ||
                candidate.priority > current.priority ||
                (candidate.priority == current.priority && candidate.distanceSq < current.distanceSq)
            ) {
                best = candidate
            }
        }

        val hasEnemyNear = hasHostilePlayerWithin(8.5)

        for (entity in level.entitiesForRendering()) {
            if (entity === player || !entity.isAlive) continue

            when (entity) {
                is AbstractArrow -> if (blockProjectiles) consider(evaluateArrowThreat(entity))
                is AbstractHurtingProjectile -> if (blockProjectiles) consider(evaluateHurtingProjectileThreat(entity))
                is PrimedTnt -> if (blockExplosives) consider(evaluateTntThreat(entity))
                is EndCrystal -> if (blockExplosives && hasEnemyNear) consider(evaluateCrystalThreat(entity))
                is Creeper -> if (blockMobs || blockExplosives) consider(evaluateCreeperThreat(entity))
                is Player -> if (blockPlayers) consider(evaluatePlayerThreat(entity))
                is Monster -> if (blockMobs) consider(evaluateMonsterThreat(entity))
            }
        }

        return best
    }

    private fun NonNullContext.evaluateArrowThreat(arrow: AbstractArrow): Threat? {
        if (arrow.isInGround || arrow.pierceLevel > 0) return null
        if (arrow.owner === player) return null
        val owner = arrow.owner
        if (ignoreFriends && owner is Player && FriendManager.isFriend(owner)) return null

        val distSq = arrow.position().distanceToSqr(player.eyePosition)
        if (distSq > projectileRange * projectileRange) return null
        if (!isProjectileHeadingToPlayer(arrow, gravity = 0.05, drag = 0.99)) return null

        return Threat(arrow.position(), priority = 100, distanceSq = distSq)
    }

    private fun NonNullContext.evaluateHurtingProjectileThreat(projectile: AbstractHurtingProjectile): Threat? {
        if (projectile.owner === player) return null
        val owner = projectile.owner
        if (ignoreFriends && owner is Player && FriendManager.isFriend(owner)) return null

        val distSq = projectile.position().distanceToSqr(player.eyePosition)
        if (distSq > projectileRange * projectileRange) return null
        if (!isProjectileHeadingToPlayer(projectile, gravity = 0.0, drag = 1.0)) return null

        return Threat(projectile.position(), priority = 95, distanceSq = distSq)
    }

    private fun NonNullContext.isProjectileHeadingToPlayer(
        projectile: Projectile,
        gravity: Double,
        drag: Double,
    ): Boolean {
        val vel = projectile.deltaMovement
        if (vel.lengthSqr() < 0.01) return false

        val playerCenter = player.boundingBox.center
        val toPlayer = playerCenter.subtract(projectile.position())
        if (toPlayer.dot(vel) <= 0.0) return false

        val targetBox = player.boundingBox.inflate(0.65)
        var x = projectile.x
        var y = projectile.y
        var z = projectile.z
        var vx = vel.x
        var vy = vel.y
        var vz = vel.z

        for (step in 0 until 16) {
            val from = Vec3(x, y, z)
            x += vx
            y += vy
            z += vz
            val to = Vec3(x, y, z)

            if (targetBox.contains(to) || targetBox.clip(from, to).isPresent) {
                val blockHit = level.clip(
                    ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, projectile),
                )
                return blockHit.type == HitResult.Type.MISS
            }

            val blockHit = level.clip(
                ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, projectile),
            )
            if (blockHit.type != HitResult.Type.MISS) {
                return false
            }

            vx *= drag
            vy = (vy - gravity) * drag
            vz *= drag
        }

        return false
    }

    private fun NonNullContext.evaluateTntThreat(tnt: PrimedTnt): Threat? {
        if (tnt.fuse > 22) return null
        val distSq = tnt.position().distanceToSqr(player.position())
        if (distSq > 7.5 * 7.5) return null
        if (!hasLineOfSight(tnt.boundingBox.center)) return null
        return Threat(tnt.boundingBox.center, priority = 90, distanceSq = distSq)
    }

    private fun NonNullContext.evaluateCrystalThreat(crystal: EndCrystal): Threat? {
        val distSq = crystal.position().distanceToSqr(player.position())
        if (distSq > 5.5 * 5.5) return null
        if (!hasLineOfSight(crystal.boundingBox.center)) return null
        return Threat(crystal.boundingBox.center, priority = 85, distanceSq = distSq)
    }

    private fun NonNullContext.evaluateCreeperThreat(creeper: Creeper): Threat? {
        if (!creeper.isIgnited && creeper.swellDir <= 0) return null
        val distSq = creeper.position().distanceToSqr(player.position())
        if (distSq > 6.5 * 6.5) return null
        if (!hasLineOfSight(creeper.boundingBox.center)) return null
        return Threat(creeper.boundingBox.center, priority = 90, distanceSq = distSq)
    }

    private fun NonNullContext.evaluatePlayerThreat(other: Player): Threat? {
        if (other.isDeadOrDying || other.isSpectator || other.isCreative) return null
        if (ignoreFriends && FriendManager.isFriend(other)) return null
        if (TargetManager.isSameTeam(other)) return null

        val mainHand = other.mainHandItem
        if (avoidAxe && mainHand.`is`(ItemTags.AXES)) return null

        val distSq = other.position().distanceToSqr(player.position())
        val aimPoint = other.boundingBox.center

        // 1. Falling or Elytra-diving mace threat
        val isMaceDiver = mainHand.item is MaceItem &&
            (other.fallDistance >= 1.5 || other.deltaMovement.y < -0.35 || other.isFallFlying)
        if (isMaceDiver && distSq <= maceRange * maceRange && hasLineOfSight(aimPoint)) {
            return Threat(aimPoint, priority = 105, distanceSq = distSq)
        }

        // 2. Close melee attacker facing us
        if (distSq <= playerRange * playerRange) {
            val lookingAtUs = isFacingPlayer(other, maxAngleDeg = 70.0)
            val dangerousItem = mainHand.`is`(ItemTags.SWORDS) ||
                mainHand.`is`(ItemTags.AXES) ||
                mainHand.item is MaceItem ||
                mainHand.item is TridentItem ||
                mainHand.has(DataComponents.ATTACK_RANGE)
            if (lookingAtUs && (other.isSwinging || dangerousItem) && hasLineOfSight(aimPoint)) {
                return Threat(aimPoint, priority = 75, distanceSq = distSq)
            }
        }

        // 3. Ranged player aiming bow / crossbow / trident at us
        if (distSq <= 16.0 * 16.0 && isFacingPlayer(other, maxAngleDeg = 22.0)) {
            val drawingRanged = (other.isUsingItem && (other.useItem.item is BowItem || other.useItem.item is TridentItem)) ||
                (mainHand.item is CrossbowItem && CrossbowItem.isCharged(mainHand)) ||
                (other.offhandItem.item is CrossbowItem && CrossbowItem.isCharged(other.offhandItem))
            if (drawingRanged && hasLineOfSight(aimPoint)) {
                return Threat(aimPoint, priority = 70, distanceSq = distSq)
            }
        }

        return null
    }

    private fun NonNullContext.evaluateMonsterThreat(monster: Monster): Threat? {
        if (monster.isDeadOrDying) return null
        val distSq = monster.position().distanceToSqr(player.position())
        if (distSq > 4.0 * 4.0) return null
        if (!isFacingPlayer(monster, maxAngleDeg = 60.0)) return null
        val aimPoint = monster.boundingBox.center
        if (!hasLineOfSight(aimPoint)) return null
        return Threat(aimPoint, priority = 60, distanceSq = distSq)
    }

    private fun NonNullContext.hasHostilePlayerWithin(range: Double): Boolean {
        val rangeSq = range * range
        for (entity in level.players()) {
            if (entity === player || !entity.isAlive || entity.isSpectator || entity.isCreative) continue
            if (ignoreFriends && FriendManager.isFriend(entity)) continue
            if (TargetManager.isSameTeam(entity)) continue
            if (entity.position().distanceToSqr(player.position()) <= rangeSq) return true
        }
        return false
    }

    private fun NonNullContext.isFacingPlayer(attacker: LivingEntity, maxAngleDeg: Double): Boolean {
        val rotToUs = RotationUtils.calculate(attacker.eyePosition, player.boundingBox.center)
        val yawDiff = abs(Mth.wrapDegrees(rotToUs.yaw - attacker.yHeadRot))
        return yawDiff <= maxAngleDeg
    }

    private fun NonNullContext.hasLineOfSight(point: Vec3): Boolean {
        val eye = player.eyePosition
        val hit = level.clip(ClipContext(eye, point, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
        return hit.type == HitResult.Type.MISS
    }

    private fun clearAllState() {
        keyHeld = false
        keyToggled = false
        autoHoldTicksLeft = 0
        lastAutoAimPoint = null
        blocking = false
        activeHand = null
        activeSwap = null
        pendingRestore = null
        restoreReady = false
    }

}
