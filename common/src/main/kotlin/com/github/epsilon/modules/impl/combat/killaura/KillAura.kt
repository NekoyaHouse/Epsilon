package com.github.epsilon.modules.impl.combat.killaura

import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.events.impl.Render3DEvent
import com.github.epsilon.kernel.gameplay.player.PlayerUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.RaycastUtils
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.kernel.network.NetworkUtils
import com.github.epsilon.kernel.time.TickTimer
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.managers.TargetManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.combat.AutoPot
import com.github.epsilon.modules.impl.combat.Criticals
import com.github.epsilon.modules.impl.combat.QuickShield
import com.github.epsilon.modules.impl.movement.NoSlowdown
import com.github.epsilon.modules.impl.movement.Scaffold
import com.github.epsilon.modules.impl.movement.Velocity
import com.github.epsilon.settings.group
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket
import net.minecraft.network.protocol.handshake.ClientIntentionPacket
import net.minecraft.network.protocol.login.ServerboundHelloPacket
import net.minecraft.network.protocol.ping.ServerboundPingRequestPacket
import net.minecraft.network.protocol.status.ServerboundStatusRequestPacket
import net.minecraft.tags.EntityTypeTags
import net.minecraft.tags.ItemTags
import net.minecraft.util.Mth
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.entity.projectile.ShulkerBullet
import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.WindCharge
import net.minecraft.world.phys.Vec3
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.abs
import kotlin.random.Random

object KillAura : Module("Kill Aura", Category.COMBAT) {

    private enum class Mode {
        OnePointEight,
        OnePointNinePlus,
    }

    private enum class TargetMode {
        Single,
        Switch,
        Multi,
    }

    private enum class PriorityMode {
        None,
        Range,
        HurtTime,
        Health,
        Armor,
        Fov,
    }

    private enum class RotationMode {
        Normal,
        Instant,
    }

    enum class AutoBlockMode {
        Fake,
        Watchdog,
    }

    private val sgGeneral = settingGroup("General")
    private val sgAutoBlock = settingGroup("Auto Block")
    private val sgTargets = settingGroup("Targets")

    // General
    private val pauseOnEat by boolSetting("Pause On Eat", true).group(sgGeneral)
    private val pauseOnScaffold by boolSetting("Pause On Scaffold", true).group(sgGeneral)
    private val hitSelect by boolSetting("Hit Select", false).group(sgGeneral)
    private val throughWalls by boolSetting("Through Walls", true).group(sgGeneral)
    private val mode by enumSetting("Mode", Mode.OnePointEight).group(sgGeneral)
    private val waitForCrit by boolSetting("Wait For Crit", false, { mode == Mode.OnePointNinePlus }).group(sgGeneral)

    private val targetMode by enumSetting("Target Mode", TargetMode.Single).group(sgGeneral)
    private val switchDelayMs by intSetting(
        "Switch Delay", 100, 0..500, 1, { targetMode == TargetMode.Switch },
    ).group(sgGeneral)
    private val maxTargetAmount by intSetting(
        "Max Target Amount", 3, 2..50, 1, { targetMode == TargetMode.Multi },
    ).group(sgGeneral)
    private val priorityMode by enumSetting("Priority Mode", PriorityMode.Range).group(sgGeneral)
    private val searchRange by doubleSetting("Search Range", 4.0, 1.0..6.0, 0.1).group(sgGeneral)
    val attackRange by doubleSetting("Attack Range", 3.0, 1.0..6.0, 0.1).group(sgGeneral)
    private val fov by intSetting("FOV", 360, 10..360, 1).group(sgGeneral)

    private val rotate by boolSetting("Rotate", true).group(sgGeneral)
    private val rotationMode by enumSetting("Rotation Mode", RotationMode.Normal, { rotate }).group(sgGeneral)
    private val rotationSpeed by intSetting("Rotation Speed", 180, 10..180, 10, { rotate }).group(sgGeneral)
    private val rotationPriority by enumSetting("Rotation Priority", RotationPriority.High, { rotate }).group(sgGeneral)

    private val minCPS by intSetting("Min CPS", 10, 1..20, 1, { mode == Mode.OnePointEight }).group(sgGeneral)
    private val maxCPS by intSetting("Max CPS", 10, 1..20, 1, { mode == Mode.OnePointEight }).group(sgGeneral)
    private val swingHand by boolSetting("Swing Hand", true).group(sgGeneral)

    // Auto Block
    val autoBlock by boolSetting("Auto Block", true).group(sgAutoBlock)
    val autoBlockMode by enumSetting("Auto Block Mode", AutoBlockMode.Fake, { autoBlock }).group(sgAutoBlock)
    private val blockCycleTicks by intSetting(
        "AB Ticks", 3, 2..10, 1, { autoBlock && autoBlockMode == AutoBlockMode.Watchdog },
    ).group(sgAutoBlock)

    // Targets
    private val players by boolSetting("Players", true).group(sgTargets)
    private val mobs by boolSetting("Mobs", true).group(sgTargets)
    private val animals by boolSetting("Animals", true).group(sgTargets)
    private val villagers by boolSetting("Villagers", false).group(sgTargets)
    private val ambient by boolSetting("Ambient", false).group(sgTargets)
    private val water by boolSetting("Water", false).group(sgTargets)
    private val others by boolSetting("Others", false).group(sgTargets)
    private val projectiles by boolSetting("Projectiles", false).group(sgTargets)
    private val invisible by boolSetting("Invisible", true).group(sgTargets)

    private val overlay = KillAuraOverlay(this)
    val deobfMode get() = overlay.deobfMode

    var target: LivingEntity? = null
    val targets: MutableList<LivingEntity> = ArrayList()
    var projectileTarget: Projectile? = null
    val projectileTargets: MutableList<Projectile> = ArrayList()

    var attacking = false
    var blocking = false
    var wasBlocking = false

    private var lastPositionCorrectionMs = 0L
    private var targetIndex = 0
    private var clickDelayMs = 0
    private val switchTimer = TickTimer()
    private val clickTimer = TickTimer()
    private val projectileTimer = TickTimer()
    private val bufferedPackets = ConcurrentLinkedQueue<Packet<*>>()

    override fun getInfo(): String? = target?.name?.string ?: projectileTarget?.name?.string

    init {
        onDisable {
            runSafe {
                overlay.onDisable()
            }
            clearCombatState(silent = true)
        }

        safeEventHandler<PlayerTickEvent.Pre> {
            if (System.currentTimeMillis() - lastPositionCorrectionMs <= 200L) {
                finishAutoBlock()
                return@safeEventHandler
            }
            if (shouldPauseCombat()) {
                clearCombatState(silent = false)
                return@safeEventHandler
            }

            val primary = updateTargets()
            attacking = primary != null
            blocking = autoBlock && primary is LivingEntity && isHoldingSword()

            if (primary != null) {
                if (rotate) aimAt(primary)
                tryAttack(primary)
            }

            updateAutoBlock()
        }

        handler<PacketEvent.Receive> { event ->
            if (event.packet is ClientboundPlayerPositionPacket) {
                lastPositionCorrectionMs = System.currentTimeMillis()
            }
        }
        safeEventHandler<PacketEvent.Send> { event ->
            if (player.isDeadOrDying || mc.isLocalServer || player.tickCount < 50 || !isWatchdogBlocking()) {
                flushBufferedPackets()
                return@safeEventHandler
            }

            val packet = event.packet
            if (!canBuffer(packet)) return@safeEventHandler
            bufferedPackets.add(packet)
            event.cancel()
        }

        safeEventHandler<ClientTickEvent.Pre> {
            overlay.clearInactiveEffects()
        }

        safeEventHandler<Render3DEvent>(alwaysListening = true) { event ->
            overlay.renderHitEffects(event)
        }

        safeEventHandler<Render3DEvent> { event ->
            overlay.renderTarget(event, target)
        }
    }

    private fun NonNullContext.shouldPauseCombat(): Boolean =
        (pauseOnEat && PlayerUtils.isEating()) ||
                NoSlowdown.isWorking() ||
                AutoPot.isPausingAura ||
                QuickShield.isPausingAura

    private fun clearCombatState(silent: Boolean) {
        target = null
        projectileTarget = null
        targets.clear()
        projectileTargets.clear()
        targetIndex = 0
        blocking = false
        attacking = false
        finishAutoBlock(silent)
    }

    private fun NonNullContext.updateTargets(): Entity? {
        val range = maxOf(searchRange, attackRange)
        refreshLivingTargets(range)
        refreshProjectiles(range)

        val canEngage = !pauseOnScaffold || !Scaffold.isEnabled
        target = selectLivingTarget(canEngage)
        projectileTarget = if (canEngage) projectileTargets.firstOrNull() else null

        return projectileTarget ?: target
    }

    private fun selectLivingTarget(canEngage: Boolean): LivingEntity? {
        if (!canEngage || targets.isEmpty()) {
            targetIndex = 0
            switchTimer.reset()
            return null
        }

        targetIndex = when {
            targetMode != TargetMode.Switch -> 0
            switchTimer.tickAndReset(switchDelayMs) -> (targetIndex + 1) % targets.size
            else -> targetIndex.coerceIn(0, targets.lastIndex)
        }
        return targets[targetIndex]
    }

    private fun NonNullContext.refreshLivingTargets(range: Double) {
        targets.clear()
        val candidates = TargetManager.acquireTargets(
            range = range,
            fov = fov.toFloat(),
            player = players,
            mob = mobs,
            animal = animals,
            villager = villagers,
            ambient = ambient,
            water = water,
            others = others,
            invisible = invisible,
            throughWalls = throughWalls,
            maxTargets = if (targetMode == TargetMode.Multi) maxTargetAmount else 64,
        )
        targets.addAll(candidates)
        if (targets.size < 2) return

        // 稳定排序让同优先级的目标沿用 Velocity 的朝向顺序。
        if (Velocity.delay) {
            targets.sortBy { abs(Velocity.yaw - RotationUtils.calculate(it).yaw) }
        }
        when (priorityMode) {
            PriorityMode.None -> Unit
            PriorityMode.Range -> targets.sortBy { it.distanceTo(player) }
            PriorityMode.HurtTime -> targets.sortBy { it.hurtTime }
            PriorityMode.Health -> targets.sortBy { it.health }
            PriorityMode.Armor -> targets.sortBy { it.armorValue }
            PriorityMode.Fov -> targets.sortBy { abs(Mth.wrapDegrees(player.yRot - RotationUtils.calculate(it).yaw)) }
        }
    }

    private fun NonNullContext.refreshProjectiles(range: Double) {
        projectileTargets.clear()
        if (!projectiles) return

        val fovLimit = fov.toFloat()
        for (entity in level.entitiesForRendering()) {
            if (entity !is Projectile || !isAttackableProjectile(entity)) continue
            if (RotationUtils.getEyeDistanceToEntity(entity) > range) continue
            if (fovLimit < 360.0f && !RotationUtils.isInFov(entity, fovLimit)) continue
            if (!throughWalls && !player.hasLineOfSight(entity)) continue
            projectileTargets.add(entity)
        }
        projectileTargets.sortBy { RotationUtils.getEyeDistanceToEntity(it) }
    }

    private fun NonNullContext.isAttackableProjectile(projectile: Projectile): Boolean {
        if (!projectile.isAlive || projectile.isRemoved || !projectile.isAttackable) return false
        if (projectile.owner === player) return false
        if (projectile is WindCharge && projectile.tickCount < 5) return false

        val redirectable = projectile.`is`(EntityTypeTags.REDIRECTABLE_PROJECTILE)
        if (!redirectable) return projectile is ShulkerBullet
        return !isProjectileMovingAway(projectile)
    }

    private fun NonNullContext.isProjectileMovingAway(projectile: Projectile): Boolean {
        val velocity = projectile.deltaMovement
        if (velocity.lengthSqr() <= 1.0E-4) return false
        val toPlayer = player.boundingBox.center.subtract(projectile.boundingBox.center)
        return velocity.dot(toPlayer) <= 0.0
    }

    private fun NonNullContext.aimAt(primary: Entity) {
        val eye = player.eyePosition
        val box = primary.boundingBox
        val range = if (box.distanceToSqr(eye) <= attackRange * attackRange) attackRange else searchRange
        val preferred = if (primary is Projectile) {
            RotationUtils.calculate(box.center)
        } else {
            RotationUtils.calculate(primary, !throughWalls, range) { it === primary }
        }

        val direction = Entity.calculateViewVector(preferred.pitch, preferred.yaw)
        val rotation = if (RaycastUtils.clipBox(eye, direction, pickBox(primary), range) != null) {
            preferred
        } else {
            val nearest = RaycastUtils.nearestPoint(eye, box)
            if (throughWalls || RaycastUtils.canSeePointFrom(eye, nearest)) {
                RotationUtils.calculate(nearest)
            } else {
                preferred
            }
        }

        val speed = rotationSpeed.toDouble()
        if (rotationMode == RotationMode.Instant) RotationManager.updateSmoothed(false)
        if (rotationMode == RotationMode.Normal && !throughWalls) {
            RotationManager.setRotations(rotation, speed, {
                rayHits(primary, eye, Entity.calculateViewVector(it.pitch, it.yaw), range)
            }, rotationPriority)
        } else {
            RotationManager.setRotations(rotation, speed, rotationPriority)
        }
    }

    private fun pickBox(entity: Entity) = entity.boundingBox.inflate(entity.pickRadius.toDouble())

    private fun NonNullContext.rayHits(entity: Entity, eye: Vec3, direction: Vec3, range: Double): Boolean {
        val hit = RaycastUtils.clipBox(eye, direction, pickBox(entity), range) ?: return false
        if (throughWalls) return true
        if (!entity.isPickable || entity.isSpectator || entity.rootVehicle === player.rootVehicle) return false
        return RaycastUtils.canSeePointFrom(eye, hit)
    }

    private fun NonNullContext.tryAttack(primary: Entity) {
        if (Velocity.attackQueue > 0) return
        val rotation = RotationManager.getRotation()
        if (!throughWalls && wasBlocking) return

        val eye = player.eyePosition
        val direction = Entity.calculateViewVector(rotation.pitch, rotation.yaw)
        fun inRange(entity: Entity) = rayHits(entity, eye, direction, attackRange)

        if (targetMode != TargetMode.Multi) {
            if (inRange(primary) && tryStartAttack(primary)) attack(primary)
            return
        }

        val candidates = if (primary is Projectile) projectileTargets else targets
        var attackStarted = false
        for (candidate in candidates) {
            if (!inRange(candidate)) continue
            if (!attackStarted && !tryStartAttack(primary)) return
            attackStarted = true
            attack(candidate)
        }
    }

    private fun NonNullContext.tryStartAttack(primary: Entity): Boolean = when (primary) {
        is Projectile -> tryStartProjectileAttack()
        is LivingEntity -> tryStartMeleeAttack(primary)
        else -> false
    }

    private fun NonNullContext.tryStartProjectileAttack(): Boolean = when (mode) {
        Mode.OnePointEight -> tryConsumeClick()
        Mode.OnePointNinePlus -> !player.cannotAttackWithItem(player.mainHandItem, 0) && projectileTimer.tickAndReset(
            100
        )
    }

    private fun NonNullContext.tryStartMeleeAttack(entity: LivingEntity): Boolean {
        val hitAllowed = passesHitSelect(entity)
        return when (mode) {
            Mode.OnePointEight -> {
                Criticals.prepareSprintForCrit(player)
                hitAllowed && tryConsumeClick()
            }

            Mode.OnePointNinePlus -> {
                val charged = player.getAttackStrengthScale(0.5f) >= 1.0f
                when {
                    !charged && player.getAttackStrengthScale(1.5f) < 1.0f -> false
                    !waitForCrit || !hitAllowed -> {
                        Criticals.prepareSprintForCrit(player)
                        hitAllowed && charged
                    }

                    else -> !Criticals.shouldWaitForCrit(player, charged) && charged
                }
            }
        }
    }

    private fun NonNullContext.passesHitSelect(entity: LivingEntity): Boolean {
        if (!hitSelect || entity !is Player) return true
        val latencyTicks = (connection.getPlayerInfo(player.uuid)?.latency ?: 0) / 50
        return entity.hurtTime <= 3 + latencyTicks || player.hurtTime >= 8 || Criticals.isHitSelectTick
    }

    private fun tryConsumeClick(): Boolean {
        if (!clickTimer.tickAndReset(clickDelayMs)) return false
        val low = minOf(minCPS, maxCPS).coerceIn(1, 20)
        val high = maxOf(minCPS, maxCPS).coerceIn(1, 20)
        clickDelayMs = 1000 / Random.nextInt(low, high + 1)
        return true
    }

    private fun NonNullContext.attack(entity: Entity) {
        if (!entity.isAlive) return
        if (entity is LivingEntity && entity.isDeadOrDying) return

        gameMode.attack(player, entity)
        SwingMode.of(swingHand).attackSwing(InteractionHand.MAIN_HAND)
        if (entity is LivingEntity) overlay.markHit(entity)
    }

    private fun NonNullContext.isWatchdogBlocking(): Boolean =
        blocking && autoBlockMode == AutoBlockMode.Watchdog && isHoldingSword()

    private fun NonNullContext.isHoldingSword(): Boolean = player.mainHandItem.`is`(ItemTags.SWORDS)

    private fun NonNullContext.updateAutoBlock() {
        if (!isWatchdogBlocking()) {
            finishAutoBlock()
            return
        }

        val cycle = blockCycleTicks.coerceAtLeast(2)
        val phase = player.tickCount % cycle
        when (phase) {
            0 -> {
                gameMode.useItem(player, InteractionHand.MAIN_HAND)
                flushBufferedPackets()
            }

            1 -> releaseBlock(silent = false)
        }
        // 两刻周期中，释放和标记下一轮格挡发生在同一刻
        if (phase == cycle - 1) wasBlocking = true
    }

    private fun finishAutoBlock(silent: Boolean = false) {
        if (wasBlocking) releaseBlock(silent)
        flushBufferedPackets()
    }

    private fun releaseBlock(silent: Boolean) {
        runSafe {
            val packet = ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM,
                BlockPos.ZERO,
                Direction.DOWN,
            )
            if (silent) NetworkUtils.sendPacketNoEvent(packet) else connection.send(packet)
            player.stopUsingItem()
        }
        wasBlocking = false
    }


    private fun canBuffer(packet: Packet<*>): Boolean = when (packet) {
        is ServerboundKeepAlivePacket,
        is ServerboundHelloPacket,
        is ClientIntentionPacket,
        is ServerboundStatusRequestPacket,
        is ServerboundPingRequestPacket -> false

        else -> true
    }

    private fun flushBufferedPackets() {
        while (true) {
            val packet = bufferedPackets.poll() ?: return
            NetworkUtils.sendPacketNoEvent(packet)
        }
    }

}
