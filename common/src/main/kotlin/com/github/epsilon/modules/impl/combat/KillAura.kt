package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.events.impl.Render3DEvent
import com.github.epsilon.kernel.gameplay.player.PlayerUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.RaycastUtils
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.kernel.network.NetworkUtils
import com.github.epsilon.kernel.render.effect.CaptureMarkESP
import com.github.epsilon.kernel.render.effect.CircleESP
import com.github.epsilon.kernel.render.effect.DeobfESP
import com.github.epsilon.kernel.render.effect.FireflyESP
import com.github.epsilon.kernel.time.TickTimer
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.managers.TargetManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.movement.NoSlowdown
import com.github.epsilon.modules.impl.movement.Scaffold
import com.github.epsilon.modules.impl.movement.Velocity
import com.github.epsilon.modules.impl.render.AntiAlias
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
import net.minecraft.world.phys.EntityHitResult
import java.awt.Color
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
        Instant
    }

    enum class AutoBlockMode {
        Fake,
        Watchdog,
    }

    private enum class ESPMode {
        CaptureMark,
        Circle,
        Firefly,
        Deobf,
    }

    private val sgGeneral = settingGroup("General")
    private val sgAutoBlock = settingGroup("Auto Block")
    private val sgTargets = settingGroup("Targets")
    private val sgRender = settingGroup("Render")

    // General
    private val pauseOnEat by boolSetting("Pause On Eat", true).group(sgGeneral)
    private val pauseOnScaffold by boolSetting("Pause On Scaffold", true).group(sgGeneral)
    private val hitSelect by boolSetting("Hit Select", true).group(sgGeneral)
    private val throughWalls by boolSetting("Through Walls", true).group(sgGeneral)
    private val mode by enumSetting("Mode", Mode.OnePointEight).group(sgGeneral)
    private val targetMode by enumSetting("Target Mode", TargetMode.Single).group(sgGeneral)
    private val switchDelay by intSetting("Switch Delay", 100, 0..500, 1, { targetMode == TargetMode.Switch }).group(
        sgGeneral
    )
    private val maxTargetAmount by intSetting(
        "Max Target Amount",
        3,
        2..50,
        1,
        { targetMode == TargetMode.Multi }).group(sgGeneral)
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
    private val abTicks by intSetting(
        "AB Ticks",
        3,
        2..10,
        1,
        { autoBlock && autoBlockMode == AutoBlockMode.Watchdog }).group(sgAutoBlock)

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

    // ESP
    private val esp by boolSetting("ESP", true).group(sgRender)
    private val espMode by enumSetting("ESP Mode", ESPMode.Circle, { esp }).group(sgRender)

    val deobfMode by enumSetting("Deobf Mode", DeobfESP.TextureMode.Mengcha, { isEsp(ESPMode.Deobf) }).group(sgRender)
    private val deobfSize by doubleSetting(
        "Deobf Size",
        0.75,
        0.25..2.0,
        0.05,
        { isEsp(ESPMode.Deobf) }).group(sgRender)
    private val deobfSpins by doubleSetting(
        "Deobf Spins",
        3.0,
        0.5..8.0,
        0.25,
        { isEsp(ESPMode.Deobf) }).group(sgRender)
    private val deobfWobble by doubleSetting("Deobf Wobble", 1.0, 0.0..2.0, 0.1, { isEsp(ESPMode.Deobf) }).group(
        sgRender
    )
    private val deobfFlyHeight by doubleSetting(
        "Deobf Fly Height",
        5.0,
        1.0..12.0,
        0.5,
        { isEsp(ESPMode.Deobf) }).group(sgRender)

    private val espColor1 by colorSetting(
        "ESP Main",
        Color(255, 183, 197),
        visible = { isEsp(ESPMode.CaptureMark) }).group(sgRender)
    private val espColor2 by colorSetting(
        "ESP Second",
        Color(255, 133, 161),
        visible = { isEsp(ESPMode.CaptureMark) }).group(sgRender)
    private val espPosition by enumSetting(
        "ESP Position",
        CaptureMarkESP.Position.Body,
        { isEsp(ESPMode.CaptureMark) }).group(sgRender)
    private val espSize by doubleSetting("ESP Size", 1.2, 0.5..3.0, 0.1, { isEsp(ESPMode.CaptureMark) }).group(sgRender)
    private val espRotSpeed by doubleSetting("Rot Speed", 2.0, 0.5..10.0, 0.1, { isEsp(ESPMode.CaptureMark) }).group(
        sgRender
    )
    private val waveSpeed by doubleSetting("Wave Speed", 3.0, 0.5..10.0, 0.1, { isEsp(ESPMode.CaptureMark) }).group(
        sgRender
    )

    private val sideColor by colorSetting("Side Color", Color.WHITE, false, { isEsp(ESPMode.Circle) }).group(sgRender)
    private val lineColor by colorSetting(
        "Line Color",
        Color(255, 255, 255, 233),
        visible = { isEsp(ESPMode.Circle) }).group(sgRender)
    private val circleAlphaFactor by doubleSetting(
        "Circle Alpha Factor",
        1.0,
        0.0..2.0,
        0.05,
        { isEsp(ESPMode.Circle) },
    ).group(sgRender)

    private val fireflyColorMode by enumSetting(
        "Firefly Color Mode",
        FireflyESP.ColorMode.Blend,
        { isEsp(ESPMode.Firefly) },
    ).group(sgRender)
    private val fireflyColor by colorSetting(
        "Firefly Color",
        Color(149, 149, 149, 255),
        visible = { isEsp(ESPMode.Firefly) },
    ).group(sgRender)
    private val fireflyColor2 by colorSetting(
        "Firefly Color 2",
        Color(255, 133, 161, 255),
        visible = { isEsp(ESPMode.Firefly) && fireflyColorMode == FireflyESP.ColorMode.Blend },
    ).group(sgRender)
    private val fireflyColorMix by doubleSetting(
        "Firefly Color Mix", 0.65, 0.0..1.0, 0.05,
        { isEsp(ESPMode.Firefly) && fireflyColorMode == FireflyESP.ColorMode.Blend },
    ).group(sgRender)
    private val fireflyColorSpeed by doubleSetting(
        "Firefly Color Speed", 1.2, 0.1..6.0, 0.1,
        { isEsp(ESPMode.Firefly) && fireflyColorMode == FireflyESP.ColorMode.Blend },
    ).group(sgRender)
    private val fireflyRainbowSpeed by doubleSetting(
        "Firefly Rainbow Speed", 1.0, 0.1..6.0, 0.1,
        { isEsp(ESPMode.Firefly) && fireflyColorMode == FireflyESP.ColorMode.Rainbow },
    ).group(sgRender)
    private val fireflyRainbowSaturation by doubleSetting(
        "Firefly Rainbow Saturation", 0.85, 0.1..1.0, 0.05,
        { isEsp(ESPMode.Firefly) && fireflyColorMode == FireflyESP.ColorMode.Rainbow },
    ).group(sgRender)
    private val fireflyRainbowBrightness by doubleSetting(
        "Firefly Rainbow Brightness", 1.0, 0.1..1.0, 0.05,
        { isEsp(ESPMode.Firefly) && fireflyColorMode == FireflyESP.ColorMode.Rainbow },
    ).group(sgRender)
    private val fireflyLength by intSetting("Firefly Length", 14, 8..128, 1, { isEsp(ESPMode.Firefly) }).group(sgRender)
    private val fireflyFactor by intSetting("Firefly Factor", 8, 1..10, 1, { isEsp(ESPMode.Firefly) }).group(sgRender)
    private val fireflyShaking by doubleSetting(
        "Firefly Shaking",
        1.8,
        0.25..10.0,
        0.25,
        { isEsp(ESPMode.Firefly) }).group(sgRender)
    private val fireflyAmplitude by doubleSetting(
        "Firefly Amplitude",
        3.0,
        0.0..10.0,
        0.25,
        { isEsp(ESPMode.Firefly) }).group(sgRender)

    var attacking = false
    var blocking = false
    var wasBlocking = false

    private var attackDelayMs = 0
    private var targetIndex = 0
    private var lag = 0L

    var target: LivingEntity? = null
    val targets: MutableList<LivingEntity> = ArrayList()
    var projectileTarget: Projectile? = null
    val projectileTargets: MutableList<Projectile> = ArrayList()

    private val attackTimer = TickTimer()
    private val projectileAttackTimer = TickTimer()
    private val switchTimer = TickTimer()
    private val packets = ConcurrentLinkedQueue<Packet<*>>()

    override fun getInfo(): String? = target?.name?.string ?: projectileTarget?.name?.string

    init {
        onDisable {
            runSafe { DeobfESP.retainRisingEffects() }
            clearCombatState(releaseSilent = true)
        }

        safeEventHandler<Render3DEvent>(alwaysListening = true) { event ->
            DeobfESP.render(
                event.poseStack,
                deobfSize.toFloat(),
                deobfSpins.toFloat(),
                deobfWobble.toFloat(),
                deobfFlyHeight.toFloat(),
            )
        }

        safeEventHandler<ClientTickEvent.Pre> {
            if (!isEsp(ESPMode.Deobf)) {
                DeobfESP.clear()
            }
        }

        handler<PacketEvent.Receive> { event ->
            if (event.packet is ClientboundPlayerPositionPacket) {
                lag = System.currentTimeMillis()
            }
        }

        safeEventHandler<PacketEvent.Send> { event ->
            if (player.isDeadOrDying || mc.isLocalServer || player.tickCount < 50) {
                flushPackets()
                return@safeEventHandler
            }

            if (blocking && autoBlockMode == AutoBlockMode.Watchdog && isHoldingSword()) {
                val packet = event.packet
                if (packet !is ServerboundKeepAlivePacket && isPacketValid(packet)) {
                    packets.add(packet)
                    event.cancel()
                }
            } else {
                flushPackets()
            }
        }

        safeEventHandler<PlayerTickEvent.Pre> {
            if (System.currentTimeMillis() - lag <= 200L) {
                if (wasBlocking) {
                    releaseBlock(silent = false)
                }
                flushPackets()
                return@safeEventHandler
            }

            if ((pauseOnEat && PlayerUtils.isEating()) || NoSlowdown.isWorking() || AutoPot.isPausingAura || QuickShield.isPausingAura) {
                clearCombatState(releaseSilent = false)
                return@safeEventHandler
            }

            sortTargets()
            sortProjectileTargets()

            val canEngage = !pauseOnScaffold || !Scaffold.isEnabled
            val hasProjectileTarget = projectileTargets.isNotEmpty()
            val hasLivingTarget = targets.isNotEmpty()

            attacking = (hasProjectileTarget || hasLivingTarget) && canEngage
            blocking = autoBlock && hasLivingTarget && !hasProjectileTarget && canEngage && isHoldingSword()

            if (attacking) {
                val livingTarget = if (hasLivingTarget) {
                    targetIndex = when (targetMode) {
                        TargetMode.Switch -> {
                            if (switchTimer.tickAndReset(switchDelay)) (targetIndex + 1) % targets.size
                            else targetIndex.coerceIn(0, targets.lastIndex)
                        }

                        TargetMode.Single, TargetMode.Multi -> 0
                    }
                    targets[targetIndex]
                } else {
                    targetIndex = 0
                    switchTimer.reset()
                    null
                }
                target = livingTarget

                val activeProjectile = projectileTargets.firstOrNull()
                projectileTarget = activeProjectile

                val combatTarget: Entity = activeProjectile ?: livingTarget!!

                if (rotate) {
                    updateRotations(combatTarget)
                }

                if (Velocity.attackQueue <= 0 &&
                    (throughWalls || (isMouseOverTarget(combatTarget) && !wasBlocking))
                ) {
                    if (activeProjectile != null) {
                        val hasReachableProjectile = if (targetMode == TargetMode.Multi) {
                            projectileTargets.any { isWithinAttackRange(it) }
                        } else {
                            isWithinAttackRange(activeProjectile)
                        }
                        if (hasReachableProjectile && canAttackProjectileNow()) {
                            performProjectileAttack(activeProjectile)
                        }
                    } else if (livingTarget != null && canPassHitSelect(livingTarget) && canAttackNow()) {
                        performAttack(livingTarget)
                    }
                }
            } else {
                target = null
                projectileTarget = null
                targetIndex = 0
                switchTimer.reset()
            }

            handleAutoBlock()
        }

        safeEventHandler<Render3DEvent> { event ->
            val currentTarget = target
            if (esp && espMode != ESPMode.Deobf && currentTarget != null) {
                val stack = event.poseStack
                when (espMode) {
                    ESPMode.CaptureMark -> AntiAlias.render {
                        CaptureMarkESP.render(
                            stack,
                            currentTarget,
                            espSize,
                            espRotSpeed,
                            waveSpeed,
                            espColor1,
                            espColor2,
                            espPosition,
                        )
                    }

                    ESPMode.Circle -> CircleESP.render(
                        event, currentTarget, sideColor, lineColor, circleAlphaFactor.toFloat(),
                    )

                    ESPMode.Firefly -> AntiAlias.render {
                        FireflyESP.render(
                            stack, currentTarget, fireflyLength, fireflyFactor,
                            fireflyShaking, fireflyAmplitude, fireflyColor, fireflyColorMode,
                            fireflyColor2, fireflyColorMix, fireflyColorSpeed,
                            fireflyRainbowSpeed, fireflyRainbowSaturation, fireflyRainbowBrightness,
                        )
                    }

                    ESPMode.Deobf -> {}
                }
            }
        }
    }

    private fun NonNullContext.sortTargets() {
        targets.clear()
        val maxTargets = if (targetMode == TargetMode.Multi) maxTargetAmount else 64
        val acquired = TargetManager.acquireTargets(
            range = maxOf(searchRange, attackRange),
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
            maxTargets = maxTargets
        )
        targets.addAll(acquired)
        if (targets.isEmpty()) return

        if (Velocity.delay) {
            targets.sortBy { abs(Velocity.yaw - RotationUtils.calculate(it).yaw).toDouble() }
        }

        when (priorityMode) {
            PriorityMode.Range -> targets.sortBy { it.distanceTo(player).toDouble() }
            PriorityMode.HurtTime -> targets.sortBy { it.hurtTime }
            PriorityMode.Health -> targets.sortBy { it.health.toDouble() }
            PriorityMode.Armor -> targets.sortBy { it.armorValue }
            PriorityMode.Fov -> targets.sortBy { abs(Mth.wrapDegrees(player.yRot - RotationUtils.calculate(it).yaw)).toDouble() }
            PriorityMode.None -> {}
        }
    }

    private fun NonNullContext.sortProjectileTargets() {
        projectileTargets.clear()
        if (!projectiles) return

        val range = maxOf(searchRange, attackRange)
        val fovLimit = fov.toFloat()

        for (entity in level.entitiesForRendering()) {
            if (!isAttackableProjectile(entity)) continue
            val projectile = entity as Projectile
            if (RotationUtils.getEyeDistanceToEntity(projectile) > range) continue
            if (fovLimit < 360.0f && !RotationUtils.isInFov(projectile, fovLimit)) continue
            if (!throughWalls && !player.hasLineOfSight(projectile)) continue
            projectileTargets.add(projectile)
        }

        if (projectileTargets.size > 1) {
            projectileTargets.sortBy { RotationUtils.getEyeDistanceToEntity(it) }
        }
    }

    private fun NonNullContext.isAttackableProjectile(entity: Entity): Boolean {
        if (entity !is Projectile || !entity.isAlive || entity.isRemoved || !entity.isAttackable) return false
        val redirectable = entity.`is`(EntityTypeTags.REDIRECTABLE_PROJECTILE)
        if (!redirectable && entity !is ShulkerBullet) return false
        if (entity.owner === player) return false
        if (entity is WindCharge && entity.tickCount < 5) return false
        if (redirectable && isProjectileMovingAway(entity)) return false
        return true
    }

    private fun NonNullContext.isProjectileMovingAway(projectile: Projectile): Boolean {
        val velocity = projectile.deltaMovement
        if (velocity.lengthSqr() <= 1.0E-4) return false
        val toPlayer = player.boundingBox.center.subtract(projectile.boundingBox.center)
        return velocity.dot(toPlayer) <= 0.0
    }

    private fun NonNullContext.updateRotations(currentTarget: Entity) {
        val speed = rotationSpeed.toDouble()
        val traceRange = maxOf(searchRange, attackRange)
        val targetRotations = if (currentTarget is Projectile) {
            RotationUtils.calculate(currentTarget.boundingBox.center)
        } else {
            RotationUtils.calculate(currentTarget, !throughWalls, traceRange) { it === currentTarget }
        }
        when (rotationMode) {
            RotationMode.Normal -> {
                if (!throughWalls) {
                    RotationManager.setRotations(
                        targetRotations,
                        speed,
                        { rot -> isRaycastHittingTarget(rot, traceRange, currentTarget) },
                        rotationPriority,
                    )
                } else {
                    RotationManager.setRotations(targetRotations, speed, rotationPriority)
                }
            }

            RotationMode.Instant -> {
                RotationManager.updateSmoothed(false)
                RotationManager.setRotations(targetRotations, speed, rotationPriority)
            }
        }
    }

    private fun NonNullContext.canPassHitSelect(currentTarget: LivingEntity): Boolean {
        if (!hitSelect || currentTarget !is Player) return true
        val latencyTicks = (connection.getPlayerInfo(player.uuid)?.latency ?: 0) / 50
        return currentTarget.hurtTime <= 3 + latencyTicks || player.hurtTime >= 8 || Criticals.fallTicks == 2
    }

    private fun NonNullContext.isMouseOverTarget(currentTarget: Entity): Boolean {
        if (!RotationManager.isActive()) return true
        return isRaycastHittingTarget(RotationManager.getRotation(), attackRange, currentTarget)
    }

    private fun NonNullContext.isRaycastHittingTarget(
        rotation: Rotation,
        range: Double,
        currentTarget: Entity,
    ): Boolean {
        val hit = RaycastUtils.raycast(rotation, range) { it === currentTarget } as? EntityHitResult
        return hit != null && hit.entity === currentTarget
    }

    private fun NonNullContext.canAttackProjectileNow(): Boolean = when (mode) {
        Mode.OnePointNinePlus -> !player.cannotAttackWithItem(
            player.mainHandItem,
            0
        ) && projectileAttackTimer.tickAndReset(100)

        Mode.OnePointEight -> canAttackNow()
    }

    private fun NonNullContext.canAttackNow(): Boolean = when (mode) {
        Mode.OnePointNinePlus -> player.getAttackStrengthScale(0.5f) >= 1.0f
        Mode.OnePointEight -> {
            if (!attackTimer.tickAndReset(attackDelayMs)) {
                false
            } else {
                val low = minOf(minCPS, maxCPS).coerceIn(1, 20)
                val high = maxOf(minCPS, maxCPS).coerceIn(1, 20)
                val rolledCps = Random.nextInt(low, high + 1)
                attackDelayMs = (1000.0 / rolledCps).toInt()
                true
            }
        }
    }

    private fun NonNullContext.performProjectileAttack(currentTarget: Projectile) {
        if (targetMode == TargetMode.Multi) {
            for (projectile in projectileTargets) {
                if (isWithinAttackRange(projectile)) {
                    attackProjectile(projectile)
                }
            }
        } else if (isWithinAttackRange(currentTarget)) {
            attackProjectile(currentTarget)
        }
    }

    private fun NonNullContext.attackProjectile(projectile: Projectile) {
        if (!projectile.isAlive || projectile.isRemoved) return
        gameMode.attack(player, projectile)
        SwingMode.of(swingHand).attackSwing(InteractionHand.MAIN_HAND)
    }

    private fun NonNullContext.performAttack(currentTarget: LivingEntity) {
        if (targetMode == TargetMode.Multi) {
            for (entity in targets) {
                if (isWithinAttackRange(entity)) {
                    attackEntity(entity)
                }
            }
        } else if (isWithinAttackRange(currentTarget)) {
            attackEntity(currentTarget)
        }
    }

    private fun NonNullContext.attackEntity(entity: LivingEntity) {
        if (!entity.isAlive || entity.isDeadOrDying) return
        gameMode.attack(player, entity)
        SwingMode.of(swingHand).attackSwing(InteractionHand.MAIN_HAND)
        if (isEsp(ESPMode.Deobf)) {
            DeobfESP.markHit(entity)
        }
    }

    private fun NonNullContext.handleAutoBlock() {
        if (blocking && autoBlockMode == AutoBlockMode.Watchdog && isHoldingSword()) {
            val cycle = abTicks.coerceAtLeast(2)
            when (player.tickCount % cycle) {
                0 -> {
                    gameMode.useItem(player, InteractionHand.MAIN_HAND)
                    flushPackets()
                }

                1 -> {
                    releaseBlock(silent = false)
                }
            }
            if (player.tickCount % cycle == cycle - 1) {
                wasBlocking = true
            }
        } else {
            if (wasBlocking) {
                releaseBlock(silent = false)
            }
            flushPackets()
        }
    }

    private fun NonNullContext.releaseBlock(silent: Boolean) {
        val packet = ServerboundPlayerActionPacket(
            ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM,
            BlockPos.ZERO,
            Direction.DOWN,
        )
        if (silent) {
            NetworkUtils.sendPacketNoEvent(packet)
        } else {
            connection.send(packet)
        }
        player.stopUsingItem()
        wasBlocking = false
    }

    private fun clearCombatState(releaseSilent: Boolean) {
        target = null
        projectileTarget = null
        targets.clear()
        projectileTargets.clear()
        targetIndex = 0
        blocking = false
        attacking = false
        if (wasBlocking) {
            runSafe { releaseBlock(silent = releaseSilent) }
            wasBlocking = false
        }
        flushPackets()
    }

    private fun flushPackets() {
        while (true) {
            val packet = packets.poll() ?: break
            NetworkUtils.sendPacketNoEvent(packet)
        }
    }

    private fun isPacketValid(packet: Packet<*>): Boolean =
        packet !is ServerboundHelloPacket &&
                packet !is ClientIntentionPacket &&
                packet !is ServerboundStatusRequestPacket &&
                packet !is ServerboundPingRequestPacket

    private fun NonNullContext.isHoldingSword(): Boolean = player.mainHandItem.`is`(ItemTags.SWORDS)

    private fun NonNullContext.isWithinAttackRange(entity: Entity): Boolean {
        val rotation = RotationManager.getRotation()
        val direction = Entity.calculateViewVector(rotation.pitch, rotation.yaw)
        return RaycastUtils.hitsBox(player.eyePosition, direction, entity.boundingBox, attackRange)
    }

    private fun isEsp(mode: ESPMode): Boolean = esp && espMode == mode

}
