package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.ClientTickEvent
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
import net.minecraft.util.Mth
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.awt.Color
import kotlin.math.abs

object KillAura : Module("Kill Aura", Category.COMBAT) {

    private enum class Mode {
        OnePointEight,
        OnePointNinePlus,
    }

    private enum class TargetMode {
        Single,
        Switch,
    }

    private enum class PriorityMode {
        None,
        Health,
        Fov,
        Range,
    }

    private enum class ESPMode {
        CaptureMark,
        Circle,
        Firefly,
        Deobf,
    }

    // Combat
    private val pauseOnEat by boolSetting("Pause On Eat", true)
    private val pauseOnScaffold by boolSetting("Pause On Scaffold", true)
    private val hitSelect by boolSetting("Hit Select", true)
    private val throughWalls by boolSetting("Through Walls", true)
    private val mode by enumSetting("Mode", Mode.OnePointEight)
    private val targetMode by enumSetting("Target Mode", TargetMode.Single)
    private val switchDelay by intSetting("Switch Delay", 100, 0..500, 1, { targetMode == TargetMode.Switch })
    private val priorityMode by enumSetting("Priority Mode", PriorityMode.None)
    val searchRange by doubleSetting("Search Range", 4.0, 1.0..6.0, 0.1)
    val aimRange by doubleSetting("Aim Range", 3.0, 1.0..6.0, 0.1)
    private val fov by intSetting("FOV", 360, 10..360, 1)
    private val rotate by boolSetting("Rotate", true)
    private val rotationSpeed by intSetting("Rotation Speed", 180, 10..180, 10, { rotate })
    private val rotationPriority by enumSetting("Rotation Priority", RotationPriority.High, { rotate })
    private val cps by intSetting("CPS", 12, 1..20, 1, { mode == Mode.OnePointEight })
    private val swingHand by boolSetting("Swing Hand", true)

    // Targets
    private val players by boolSetting("Players", true)
    private val mobs by boolSetting("Mobs", true)
    private val animals by boolSetting("Animals", true)
    private val villagers by boolSetting("Villagers", false)
    private val ambient by boolSetting("Ambient", false)
    private val water by boolSetting("Water", false)
    private val others by boolSetting("Others", false)
    private val invisible by boolSetting("Invisible", true)

    // ESP
    private val esp by boolSetting("ESP", true)
    private val espMode by enumSetting("ESP Mode", ESPMode.Circle, { esp })

    val deobfMode by enumSetting("Deobf Mode", DeobfESP.TextureMode.Mengcha, { isEsp(ESPMode.Deobf) })
    private val deobfSize by doubleSetting("Deobf Size", 0.75, 0.25..2.0, 0.05, { isEsp(ESPMode.Deobf) })
    private val deobfSpins by doubleSetting("Deobf Spins", 3.0, 0.5..8.0, 0.25, { isEsp(ESPMode.Deobf) })
    private val deobfWobble by doubleSetting("Deobf Wobble", 1.0, 0.0..2.0, 0.1, { isEsp(ESPMode.Deobf) })
    private val deobfFlyHeight by doubleSetting("Deobf Fly Height", 5.0, 1.0..12.0, 0.5, { isEsp(ESPMode.Deobf) })

    private val espColor1 by colorSetting("ESP Main", Color(255, 183, 197), visible = { isEsp(ESPMode.CaptureMark) })
    private val espColor2 by colorSetting("ESP Second", Color(255, 133, 161), visible = { isEsp(ESPMode.CaptureMark) })
    private val espSize by doubleSetting("ESP Size", 1.2, 0.5..3.0, 0.1, { isEsp(ESPMode.CaptureMark) })
    private val espRotSpeed by doubleSetting("Rot Speed", 2.0, 0.5..10.0, 0.1, { isEsp(ESPMode.CaptureMark) })
    private val waveSpeed by doubleSetting("Wave Speed", 3.0, 0.5..10.0, 0.1, { isEsp(ESPMode.CaptureMark) })

    private val sideColor by colorSetting("Side Color", Color.WHITE, false, { isEsp(ESPMode.Circle) })
    private val lineColor by colorSetting("Line Color", Color(255, 255, 255, 233), visible = { isEsp(ESPMode.Circle) })
    private val circleAlphaFactor by doubleSetting(
        "Circle Alpha Factor",
        1.0,
        0.0..2.0,
        0.05,
        { isEsp(ESPMode.Circle) })

    private val fireflyColorMode by enumSetting(
        "Firefly Color Mode",
        FireflyESP.ColorMode.Blend,
        { isEsp(ESPMode.Firefly) })
    private val fireflyColor by colorSetting(
        "Firefly Color",
        Color(149, 149, 149, 255),
        visible = { isEsp(ESPMode.Firefly) })
    private val fireflyColor2 by colorSetting(
        "Firefly Color 2",
        Color(255, 133, 161, 255),
        visible = { isEsp(ESPMode.Firefly) && fireflyColorMode == FireflyESP.ColorMode.Blend },
    )
    private val fireflyColorMix by doubleSetting(
        "Firefly Color Mix", 0.65, 0.0..1.0, 0.05,
        { isEsp(ESPMode.Firefly) && fireflyColorMode == FireflyESP.ColorMode.Blend },
    )
    private val fireflyColorSpeed by doubleSetting(
        "Firefly Color Speed", 1.2, 0.1..6.0, 0.1,
        { isEsp(ESPMode.Firefly) && fireflyColorMode == FireflyESP.ColorMode.Blend },
    )
    private val fireflyRainbowSpeed by doubleSetting(
        "Firefly Rainbow Speed", 1.0, 0.1..6.0, 0.1,
        { isEsp(ESPMode.Firefly) && fireflyColorMode == FireflyESP.ColorMode.Rainbow },
    )
    private val fireflyRainbowSaturation by doubleSetting(
        "Firefly Rainbow Saturation", 0.85, 0.1..1.0, 0.05,
        { isEsp(ESPMode.Firefly) && fireflyColorMode == FireflyESP.ColorMode.Rainbow },
    )
    private val fireflyRainbowBrightness by doubleSetting(
        "Firefly Rainbow Brightness", 1.0, 0.1..1.0, 0.05,
        { isEsp(ESPMode.Firefly) && fireflyColorMode == FireflyESP.ColorMode.Rainbow },
    )
    private val fireflyLength by intSetting("Firefly Length", 14, 8..128, 1, { isEsp(ESPMode.Firefly) })
    private val fireflyFactor by intSetting("Firefly Factor", 8, 1..10, 1, { isEsp(ESPMode.Firefly) })
    private val fireflyShaking by doubleSetting("Firefly Shaking", 1.8, 0.25..10.0, 0.25, { isEsp(ESPMode.Firefly) })
    private val fireflyAmplitude by doubleSetting("Firefly Amplitude", 3.0, 0.0..10.0, 0.25, { isEsp(ESPMode.Firefly) })

    var target: LivingEntity? = null
    private var targets: MutableList<LivingEntity> = ArrayList()
    private var targetIndex = 0
    private var attacks = 0
    private var lastAttackTime = 0L
    private val switchTimer = TickTimer()

    init {
        onDisable {
            resetState()
            runSafe { DeobfESP.retainRisingEffects() }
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

            if (pauseOnScaffold && Scaffold.isEnabled) {
                resetState()
                return@safeEventHandler
            }

            val currentTarget = updateTarget() ?: return@safeEventHandler
            if (rotate && !updateRotation(currentTarget)) {
                return@safeEventHandler
            }

            handleHitSelect()
        }

        safeEventHandler<PlayerTickEvent.Pre> {
            while (attacks > 0) {
                attacks--
                if (pauseOnEat && PlayerUtils.isEating() || NoSlowdown.isWorking()) return@safeEventHandler

                val entity = getAttackEntity() ?: return@safeEventHandler
                if (!canHit(entity)) return@safeEventHandler
                gameMode.attack(player, entity)
                SwingMode.of(swingHand).attackSwing(InteractionHand.MAIN_HAND)

                if (isEsp(ESPMode.Deobf)) {
                    DeobfESP.markHit(entity)
                }
            }
        }

        safeEventHandler<Render3DEvent> { event ->
            if (target != null && Velocity.attackQueue <= 0) {
                if (!hitSelect || getAttackEntity() !is Player) {
                    tryQueueAttack()
                }
            }

            val currentTarget = target
            if (esp && espMode != ESPMode.Deobf && currentTarget != null) {
                renderEsp(event, currentTarget)
            }
        }
    }

    override fun getInfo(): String? = target?.name?.string

    private fun isEsp(mode: ESPMode): Boolean = esp && espMode == mode

    private fun NonNullContext.updateTarget(): LivingEntity? {
        targets = ArrayList(
            TargetManager.acquireTargets(
                range = searchRange,
                fov = fov.toFloat(),
                player = players,
                mob = mobs,
                animal = animals,
                villager = villagers,
                ambient = ambient,
                water = water,
                others = others,
                invisible = invisible,
                maxTargets = 64,
                extraFilter = { throughWalls || canSeeTarget(it) },
            )
        )

        if (targets.isEmpty()) {
            target = null
            targetIndex = 0
            return null
        }

        if (Velocity.delay) {
            targets.sortBy { abs(Velocity.yaw - RotationUtils.calculate(it).yaw).toDouble() }
        }

        when (priorityMode) {
            PriorityMode.Range -> targets.sortBy { it.distanceTo(player).toDouble() }
            PriorityMode.Fov -> targets.sortBy { abs(Mth.wrapDegrees(player.yRot - RotationUtils.calculate(it).yaw)).toDouble() }
            PriorityMode.Health -> targets.sortBy { it.health.toDouble() }
            PriorityMode.None -> {}
        }

        targetIndex = when (targetMode) {
            TargetMode.Single -> 0
            TargetMode.Switch -> {
                if (switchTimer.tickAndReset(switchDelay)) (targetIndex + 1) % targets.size
                else targetIndex.coerceIn(0, targets.lastIndex)
            }
        }

        return targets[targetIndex].also { target = it }
    }

    private fun NonNullContext.updateRotation(currentTarget: LivingEntity): Boolean {
        val rotation = RotationUtils.calculate(currentTarget, !throughWalls, aimRange)

        if (!throughWalls && RaycastUtils.raycast(rotation, aimRange)?.type == HitResult.Type.BLOCK) {
            return false
        }

        if (throughWalls) {
            RotationManager.setRotations(rotation, rotationSpeed.toDouble(), rotationPriority)
        } else {
            RotationManager.setRotations(
                rotation,
                rotationSpeed.toDouble(),
                { rot ->
                    val hit = RaycastUtils.raycast(rot, aimRange)
                    hit is EntityHitResult && hit.entity === currentTarget
                },
                rotationPriority,
            )
        }
        return true
    }

    private fun NonNullContext.handleHitSelect() {
        if (!hitSelect || Velocity.attackQueue > 0) return

        val attackEntity = getAttackEntity() as? Player ?: return
        if (TargetManager.isSameTeam(attackEntity)) return

        val latencyTicks = connection.getPlayerInfo(player.uuid)?.latency?.div(50) ?: 0
        val shouldAttack = attackEntity.hurtTime <= latencyTicks + 1
                || (player.hurtTime >= 6 && !Velocity.isEnabled)
                || Criticals.fallTicks == 2

        if (shouldAttack) {
            tryQueueAttack()
        }
    }

    private fun NonNullContext.tryQueueAttack() {
        when (mode) {
            Mode.OnePointNinePlus -> {
                if (attacks == 0 && player.getAttackStrengthScale(0.5f) >= 1.0f) {
                    attacks++
                }
            }

            Mode.OnePointEight -> {
                val now = System.currentTimeMillis()
                if (now - lastAttackTime >= (1000.0 / cps).toLong()) {
                    attacks++
                    lastAttackTime = now
                }
            }
        }
    }

    private fun NonNullContext.renderEsp(event: Render3DEvent, currentTarget: LivingEntity) {
        val stack = event.poseStack
        when (espMode) {
            ESPMode.CaptureMark -> AntiAlias.render {
                CaptureMarkESP.render(stack, currentTarget, espSize, espRotSpeed, waveSpeed, espColor1, espColor2)
            }

            ESPMode.Circle -> CircleESP.render(
                event, currentTarget, sideColor, lineColor, circleAlphaFactor.toFloat()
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

    private fun NonNullContext.getAttackEntity(): LivingEntity? {
        val currentTarget = target ?: return null
        val entity = if (throughWalls || !rotate) {
            currentTarget
        } else {
            val hit = RaycastUtils.raycast(RotationManager.getRotation(), aimRange) as? EntityHitResult
                ?: return null
            val aimed = hit.entity as? LivingEntity ?: return null
            if (aimed !== currentTarget) return null
            aimed
        }
        return entity.takeIf { it.isAlive && !it.isDeadOrDying }
    }

    private fun NonNullContext.canHit(entity: LivingEntity): Boolean {
        val eye = player.eyePosition
        val box = entity.boundingBox
        val range = player.getAttackRangeWith(player.mainHandItem)
        val minReach = range.effectiveMinRange(player).toDouble()
        val reach = aimRange
        if (box.contains(eye)) return minReach <= 0.0

        fun isWithinReach(point: Vec3): Boolean {
            val dist = eye.distanceTo(point)
            return dist in minReach..reach
        }

        if (!rotate) {
            val closest = closestPointOnBox(eye, box)
            if (!isWithinReach(closest)) {
                return false
            }
            if (throughWalls) return true
            return canSeeAnyPoint(eye, entity, closest) { pt -> isWithinReach(pt) }
        }

        fun hits(rotation: Rotation): Boolean {
            val direction = Entity.calculateViewVector(rotation.pitch, rotation.yaw)
            val hit = box.clip(eye, eye.add(direction.scale(reach))).orElse(null) ?: return false
            return isWithinReach(hit) && (throughWalls || RaycastUtils.canSeePointFrom(eye, hit))
        }

        // PlayerTickEvent.Pre runs before this tick's rotation is sent.
        return hits(RotationManager.getLastRotation()) && hits(RotationManager.getRotation())
    }

    private fun NonNullContext.canSeeTarget(entity: LivingEntity): Boolean {
        val eye = player.eyePosition
        if (entity.boundingBox.contains(eye)) return true
        return canSeeAnyPoint(eye, entity)
    }

    private fun closestPointOnBox(eye: Vec3, box: AABB): Vec3 {
        return Vec3(
            eye.x.coerceIn(box.minX, box.maxX),
            eye.y.coerceIn(box.minY, box.maxY),
            eye.z.coerceIn(box.minZ, box.maxZ),
        )
    }

    private fun NonNullContext.canSeeAnyPoint(
        eye: Vec3,
        entity: LivingEntity,
        closest: Vec3 = closestPointOnBox(eye, entity.boundingBox),
        pointFilter: (Vec3) -> Boolean = { true },
    ): Boolean {
        val box = entity.boundingBox
        val candidates = arrayOf(
            closest,
            box.center,
            Vec3(box.center.x, entity.eyeY, box.center.z),
        )
        return candidates.any { pt -> pointFilter(pt) && RaycastUtils.canSeePointFrom(eye, pt) }
    }

    private fun resetState() {
        targets.clear()
        target = null
        targetIndex = 0
        attacks = 0
        lastAttackTime = 0L
    }

}
