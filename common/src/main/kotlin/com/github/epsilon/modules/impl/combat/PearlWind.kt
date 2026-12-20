package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.events.impl.Render3DEvent
import com.github.epsilon.events.impl.RespawnEvent
import com.github.epsilon.kernel.gameplay.player.PlayerUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.hooks.ViaFabricPlusHooks
import com.github.epsilon.managers.ProjectileSyncManager
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.group
import net.minecraft.core.BlockPos
import net.minecraft.tags.FluidTags
import net.minecraft.util.Mth
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl
import net.minecraft.world.item.Item
import net.minecraft.world.item.Items
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.awt.Color
import kotlin.math.*

object PearlWind : Module("Pearl Wind", Category.COMBAT) {

    enum class Mode {
        Free,
        LookUp,
    }

    enum class PearlAimMode {
        Crosshair,
        ViewAngle,
    }

    enum class ContactMode {
        NearLanding,
        Distance,
        Early,
    }

    enum class PreAimMode {
        Auto,
        Always,
        Off,
    }

    private enum class Phase {
        IDLE,
        THROW_PEARL,
        WAIT_AND_WIND,
        CLEANUP,
    }

    // 物理常量取自 Minecraft 26.4.1 源码（ThrowableItemProjectile / ThrowableProjectile / AbstractWindCharge / WindChargeItem）
    private const val PEARL_SPAWN_Y_OFFSET = -0.10000000149011612
    private const val PEARL_SPEED = 1.5
    private const val PEARL_GRAVITY = 0.03
    private const val PEARL_AIR_DRAG = 0.99
    private const val PEARL_WATER_DRAG = 0.8
    private const val WIND_SPEED = 1.5
    private const val WIND_HALF_W = 0.15625
    private const val WIND_Y_MIN = -0.15000000596046448
    private const val WIND_Y_MAX = WIND_Y_MIN + 0.3125
    private const val WIND_Y_CENTER = (WIND_Y_MIN + WIND_Y_MAX) * 0.5
    private const val KNOWN_MOVE_EPS_SQ = 4.0E-8
    private const val MAX_PEARL_HORIZON = 60

    private val sgGeneral = settingGroup("General")
    private val sgSolver = settingGroup("Solver")
    private val sgRender = settingGroup("Render")

    // General
    private val mode by enumSetting("Mode", Mode.Free).group(sgGeneral)
    private val pearlAim by enumSetting(
        "Pearl Aim",
        PearlAimMode.Crosshair,
        visible = { mode == Mode.Free },
    ).group(sgGeneral)
    private val contactMode by enumSetting("Contact Mode", ContactMode.Distance).group(sgGeneral)
    private val targetDistance by doubleSetting(
        "Target Distance",
        15.0,
        2.0..60.0,
        0.5,
        visible = { contactMode == ContactMode.Distance },
    ).group(sgGeneral)
    private val maxRange by doubleSetting(
        "Max Range",
        48.0,
        8.0..96.0,
        1.0,
        visible = { mode == Mode.Free && pearlAim == PearlAimMode.Crosshair },
    ).group(sgGeneral)
    private val minWindDelay by intSetting("Min Wind Delay", 1, 1..10, 1).group(sgGeneral)
    private val maxWaitTicks by intSetting("Max Wait Ticks", 20, 1..40, 1).group(sgGeneral)
    private val preAim by enumSetting("Pre Aim", PreAimMode.Auto).group(sgGeneral)
    private val swapBack by boolSetting("Swap Back", true).group(sgGeneral)
    private val autoDisable by boolSetting("Auto Disable", true).group(sgGeneral)

    // Solver
    private val pingSync by boolSetting("Ping Sync", true).group(sgSolver)
    private val pingOffset by intSetting("Ping Offset Ticks", 0, -3..3, 1).group(sgSolver)
    private val minBlockClearance by doubleSetting("Min Block Clearance", 0.15, 0.0..1.0, 0.05).group(sgSolver)

    // Render
    private val renderDebug by boolSetting("Render Debug", true).group(sgRender)
    private val pearlLineColor by colorSetting(
        "Pearl Color",
        Color(195, 110, 255, 220),
        visible = { renderDebug },
    ).group(sgRender)
    private val windLineColor by colorSetting(
        "Wind Color",
        Color(90, 235, 255, 230),
        visible = { renderDebug },
    ).group(sgRender)
    private val interceptBoxColor by colorSetting(
        "Box Color",
        Color(255, 200, 70, 115),
        visible = { renderDebug },
    ).group(sgRender)

    private data class ItemSlot(val slot: Int, val hand: InteractionHand)

    private data class PearlState(val pos: Vec3, val vel: Vec3, val age: Int)

    private data class PearlTrajectory(
        val states: List<PearlState>,
        val hitBlock: Boolean,
    )

    private class SelfTimeline(
        val positions: Array<Vec3>,
        val knownMovements: Array<Vec3>,
        val onGrounds: BooleanArray,
        val eyeHeights: DoubleArray,
    ) {
        private val maxTick = max(0, positions.size - 1)
        fun posAt(t: Int): Vec3 = positions[t.coerceIn(0, maxTick)]
        fun knownMoveAt(t: Int): Vec3 = knownMovements[t.coerceIn(0, maxTick)]
        fun onGroundAt(t: Int): Boolean = onGrounds[t.coerceIn(0, maxTick)]
        fun eyePosAt(t: Int): Vec3 = posAt(t).add(0.0, eyeHeights[t.coerceIn(0, maxTick)], 0.0)
    }

    private data class WindPlan(
        val windSlot: ItemSlot,
        val delayTicks: Int,
        val interceptTick: Int,
        val flightTicks: Int,
        val yaw: Float,
        val pitch: Float,
        val projArriveBox: AABB,
        val pearlTrail: List<Vec3>,
        val projTrail: List<Vec3>,
        val score: Double,
    )

    private var phase = Phase.IDLE
    private var originalSlot = -1
    private var pearlAngles: FloatArray? = null
    private var pearlPreAimed = false
    private var pearlThrowTick = -1
    private var pearlThrowOrigin: Vec3? = null
    private var predictedStartState: PearlState? = null
    private var trackedPearlId = -1
    private val preExistingPearlIds = HashSet<Int>()

    private var preAimedPlan: WindPlan? = null
    private var preAimCommitTick = -1
    private var combatPauseUntilMs = 0L

    private var debugPearlTrail: List<Vec3> = emptyList()
    private var debugWindTrail: List<Vec3> = emptyList()
    private var debugInterceptBox: AABB? = null
    private var debugUntilMs = 0L

    override fun getInfo(): String? = when (phase) {
        Phase.THROW_PEARL -> "Pearl"
        Phase.WAIT_AND_WIND -> if (trackedPearlId != -1) "Track" else "Predict"
        Phase.CLEANUP -> "Done"
        Phase.IDLE -> null
    }

    fun isWorking(): Boolean =
        isEnabled && (phase != Phase.IDLE || System.currentTimeMillis() < combatPauseUntilMs)

    init {
        onEnable {
            resetRuntime(restoreSlotLocally = false)
            preExistingPearlIds.clear()
            val level = mc.level
            val player = mc.player
            if (level == null || player == null) {
                phase = Phase.IDLE
                return@onEnable
            }
            for (entity in level.entitiesForRendering()) {
                if (entity is ThrownEnderpearl && entity.isAlive) {
                    preExistingPearlIds.add(entity.id)
                }
            }
            originalSlot = player.inventory.selectedSlot
            phase = Phase.THROW_PEARL
        }

        onDisable {
            resetRuntime(restoreSlotLocally = true)
            preExistingPearlIds.clear()
            clearDebug()
        }

        handler<GameLeftEvent> {
            resetRuntime(restoreSlotLocally = false)
            preExistingPearlIds.clear()
            clearDebug()
        }

        handler<RespawnEvent> {
            resetRuntime(restoreSlotLocally = false)
            preExistingPearlIds.clear()
            clearDebug()
        }

        safeEventHandler<PlayerTickEvent.Pre>(EventPriority.HIGH) {
            when (phase) {
                Phase.IDLE -> {
                    if (autoDisable) {
                        toggle()
                    }
                }

                Phase.THROW_PEARL -> handleThrowPearl()
                Phase.WAIT_AND_WIND -> handleWaitAndWind()
                Phase.CLEANUP -> handleCleanup()
            }
        }

        safeEventHandler<Render3DEvent> { event ->
            if (!renderDebug || System.currentTimeMillis() > debugUntilMs) return@safeEventHandler

            val pCol = pearlLineColor
            for (i in 0 until debugPearlTrail.size - 1) {
                event.renderer.line(debugPearlTrail[i], debugPearlTrail[i + 1], pCol)
            }

            val wCol = windLineColor
            for (i in 0 until debugWindTrail.size - 1) {
                event.renderer.line(debugWindTrail[i], debugWindTrail[i + 1], wCol)
            }

            val box = debugInterceptBox
            if (box != null) {
                event.renderer.box(box, interceptBoxColor, wCol)
            }
        }
    }

    context(nn: NonNullContext)
    private fun handleThrowPearl() {
        val pearlSlot = findItemSlot(Items.ENDER_PEARL)
        val windSlot = findItemSlot(Items.WIND_CHARGE)
        if (pearlSlot == null || windSlot == null) {
            finishOrAbort()
            return
        }

        val angles = pearlAngles ?: computePearlLaunchAngles().also { pearlAngles = it }
        submitRotation(angles[0], angles[1])

        if (needsPreAim() && !pearlPreAimed) {
            selectSlot(pearlSlot)
            pearlPreAimed = true
            return
        }

        selectSlot(pearlSlot)
        if (!nn.player.getItemInHand(pearlSlot.hand).`is`(Items.ENDER_PEARL) ||
            isItemOnCooldown(Items.ENDER_PEARL)
        ) {
            finishOrAbort()
            return
        }

        val origin = Vec3(nn.player.x, nn.player.eyeY + PEARL_SPAWN_Y_OFFSET, nn.player.z)
        val inherited = getShooterInheritedVelocity(
            nn.player.position(),
            Vec3(nn.player.xo, nn.player.yo, nn.player.zo),
            nn.player.onGround()
        )
        val dir = dirFromAngles(angles[0], angles[1])
        val initVel = dir.scale(PEARL_SPEED).add(inherited)

        val result = nn.gameMode.useItem(nn.player, pearlSlot.hand)
        if (!result.consumesAction()) {
            finishOrAbort()
            return
        }
        SwingMode.Client.interactSwing(pearlSlot.hand)

        pearlThrowTick = nn.player.tickCount
        pearlThrowOrigin = origin
        predictedStartState = PearlState(origin, initVel, age = 0)
        pearlPreAimed = false
        combatPauseUntilMs = System.currentTimeMillis() + 150L

        val initialTraj = simulatePearlTrajectory(predictedStartState!!, MAX_PEARL_HORIZON)
        debugPearlTrail = initialTraj.states.map { it.pos }
        debugWindTrail = emptyList()
        debugInterceptBox = null
        debugUntilMs = System.currentTimeMillis() + 2000L

        phase = Phase.WAIT_AND_WIND
    }

    context(nn: NonNullContext)
    private fun handleWaitAndWind() {
        val elapsed = nn.player.tickCount - pearlThrowTick
        if (elapsed < 0 || elapsed > maxWaitTicks + 12) {
            finishOrAbort()
            return
        }

        val windSlot = findItemSlotIgnoreCooldown(Items.WIND_CHARGE)
        if (windSlot == null) {
            finishOrAbort()
            return
        }

        val trackedEntity = resolveTrackedPearl(elapsed)
        if (trackedPearlId != -1 && trackedEntity == null) {
            // 珍珠已落地或被移除
            finishOrAbort()
            return
        }

        // 扔出珍珠的下一 tick 再切风弹槽位，避免同 tick USE_ITEM 后立即切槽
        if (elapsed >= 1) {
            selectSlot(windSlot)
        }

        val startInfo = buildCurrentPearlState(trackedEntity, elapsed)
        if (startInfo == null) {
            finishOrAbort()
            return
        }
        val [leadPrefix, startState] = startInfo
        val traj = simulatePearlTrajectory(startState, MAX_PEARL_HORIZON)
        if (traj.states.size < 2) {
            finishOrAbort()
            return
        }

        debugPearlTrail = ArrayList<Vec3>(leadPrefix.size + traj.states.size).apply {
            addAll(leadPrefix)
            for (state in traj.states) add(state.pos)
        }
        debugUntilMs = System.currentTimeMillis() + 1500L

        if (isItemOnCooldown(Items.WIND_CHARGE)) {
            clearPreAim()
            return
        }

        val remainingWait = (maxWaitTicks - elapsed).coerceAtLeast(0)
        val plan = selectWindPlan(windSlot, leadPrefix, traj, elapsed, remainingWait)
        if (plan == null) {
            // 若还没到最小等待 tick 或珍珠仍需飞行等待，则继续跟踪
            if (elapsed < minWindDelay || (elapsed < maxWaitTicks && traj.states.size > 2)) {
                return
            }
            finishOrAbort()
            return
        }

        updateDebug(plan)

        if (elapsed < minWindDelay || plan.delayTicks > 1) {
            return
        }

        // NearLanding / Distance 模式下，若还未收到服务端珍珠实体且仍有足够飞行时间，多等 1 tick 以修正投掷随机误差
        if ((contactMode == ContactMode.NearLanding || contactMode == ContactMode.Distance) &&
            trackedEntity == null &&
            plan.interceptTick >= 4 &&
            elapsed < min(maxWaitTicks, getRttAdvanceTicks() + 3)
        ) {
            return
        }

        submitRotation(plan.yaw, plan.pitch)

        if (plan.delayTicks == 1) {
            preAimedPlan = plan
            preAimCommitTick = nn.player.tickCount
            selectSlot(windSlot)
            return
        }

        selectSlot(windSlot)
        if (!nn.player.getItemInHand(windSlot.hand).`is`(Items.WIND_CHARGE) ||
            isItemOnCooldown(Items.WIND_CHARGE)
        ) {
            return
        }

        val result = nn.gameMode.useItem(nn.player, windSlot.hand)
        if (result.consumesAction()) {
            SwingMode.Client.interactSwing(windSlot.hand)
        }
        combatPauseUntilMs = System.currentTimeMillis() + 150L
        clearPreAim()
        phase = Phase.CLEANUP
    }

    context(nn: NonNullContext)
    private fun handleCleanup() {
        restoreOriginalSlot(sendPacket = true)
        resetRuntime(restoreSlotLocally = false)
        preExistingPearlIds.clear()
        if (autoDisable) {
            toggle()
        }
    }

    context(nn: NonNullContext)
    private fun finishOrAbort() {
        if (swapBack && originalSlot in 0..8 && nn.player.inventory.selectedSlot != originalSlot) {
            phase = Phase.CLEANUP
            return
        }
        resetRuntime(restoreSlotLocally = false)
        preExistingPearlIds.clear()
        if (autoDisable) {
            toggle()
        }
    }

    context(nn: NonNullContext)
    private fun selectWindPlan(
        windSlot: ItemSlot,
        leadPrefix: List<Vec3>,
        traj: PearlTrajectory,
        elapsed: Int,
        remainingWait: Int,
    ): WindPlan? {
        val requirePreAim = needsPreAim()
        val legacyNoUseItemRot = isLegacyProtocol()
        val minDelayByWait = (minWindDelay - elapsed).coerceAtLeast(0)
        val committed = preAimedPlan

        if (committed != null && nn.player.tickCount == preAimCommitTick + 1) {
            clearPreAim()
            if (legacyNoUseItemRot) {
                return committed.copy(
                    windSlot = windSlot,
                    delayTicks = 0,
                    interceptTick = max(1, committed.interceptTick - 1),
                )
            }
            val fresh = solveForWindCharge(windSlot, leadPrefix, traj, 0, max(0, remainingWait))
            if (fresh != null && fresh.delayTicks == 0) {
                return fresh
            }
            if (preAim == PreAimMode.Always) {
                return committed.copy(
                    windSlot = windSlot,
                    delayTicks = 0,
                    interceptTick = max(1, committed.interceptTick - 1),
                )
            }
            if (fresh != null) {
                return fresh
            }
        }
        clearPreAim()

        val minDelay = max(minDelayByWait, if (requirePreAim) 1 else 0)
        val maxDelay = max(minDelay, remainingWait)
        return solveForWindCharge(windSlot, leadPrefix, traj, minDelay, maxDelay)
    }

    context(nn: NonNullContext)
    private fun buildCurrentPearlState(
        trackedEntity: ThrownEnderpearl?,
        elapsed: Int,
    ): Pair<List<Vec3>, PearlState>? {
        if (trackedEntity != null) {
            val liveVel = trackedEntity.deltaMovement
            if (liveVel.lengthSqr() < 1.0E-5) return null

            val rttAdvance = getRttAdvanceTicks()
            val phaseAdvance = ProjectileSyncManager.serverPhaseAdvance(trackedEntity)
            val totalAdvance = (rttAdvance + phaseAdvance).coerceIn(0, 12)
            val startServerAge = ProjectileSyncManager.serverAge(trackedEntity)

            val leadPrefix = if (totalAdvance > 0) ArrayList<Vec3>(totalAdvance) else emptyList()
            val synced = advancePearlExact(
                trackedEntity.position(),
                liveVel,
                startServerAge,
                totalAdvance,
                leadPrefix as? MutableList<Vec3>,
            ) ?: return null
            return leadPrefix to synced
        }

        // 还未收到服务端珍珠生成包：服务端珍珠与风弹共享相同的单程延迟，按 elapsed 推进即可，避免重复补偿 RTT
        val base = predictedStartState ?: return null
        val advance = elapsed.coerceIn(0, MAX_PEARL_HORIZON)
        val leadPrefix = if (advance > 0) ArrayList<Vec3>(advance) else emptyList()
        val advanced = advancePearlExact(
            base.pos,
            base.vel,
            base.age,
            advance,
            leadPrefix as? MutableList<Vec3>,
        ) ?: return null
        return leadPrefix to advanced
    }

    context(nn: NonNullContext)
    private fun resolveTrackedPearl(elapsed: Int): ThrownEnderpearl? {
        if (trackedPearlId != -1) {
            val existing = nn.level.getEntity(trackedPearlId)
            return if (existing is ThrownEnderpearl && existing.isAlive) existing else null
        }

        val predicted = predictedStartState
        val expectedPos = predicted?.let {
            advancePearlExact(it.pos, it.vel, it.age, elapsed.coerceIn(0, 12), null)?.pos ?: it.pos
        }

        var fallback: ThrownEnderpearl? = null
        var fallbackDistSq = 16.0
        for (entity in nn.level.entitiesForRendering()) {
            if (entity !is ThrownEnderpearl || !entity.isAlive) continue
            if (entity.id in preExistingPearlIds) continue

            if (entity.owner === nn.player) {
                trackedPearlId = entity.id
                return entity
            }
            if (entity.owner == null && expectedPos != null) {
                val distSq = entity.position().distanceToSqr(expectedPos)
                if (distSq < fallbackDistSq) {
                    fallbackDistSq = distSq
                    fallback = entity
                }
            }
        }

        if (fallback != null) {
            trackedPearlId = fallback.id
        }
        return fallback
    }

    context(nn: NonNullContext)
    private fun computePearlLaunchAngles(): FloatArray {
        val rawYaw = nn.player.yRot
        if (mode == Mode.LookUp) {
            return floatArrayOf(rawYaw, -90.0f)
        }
        val rawPitch = nn.player.xRot.coerceIn(-90f, 90f)
        if (pearlAim == PearlAimMode.ViewAngle) {
            return floatArrayOf(rawYaw, rawPitch)
        }

        val eye = nn.player.eyePosition
        val look = dirFromAngles(rawYaw, rawPitch)
        val rayEnd = eye.add(look.scale(maxRange))
        val hit = clipBlock(eye, rayEnd)
        if (hit.type != HitResult.Type.BLOCK) {
            return floatArrayOf(rawYaw, rawPitch)
        }

        val origin = Vec3(nn.player.x, nn.player.eyeY + PEARL_SPAWN_Y_OFFSET, nn.player.z)
        val inherited = getShooterInheritedVelocity(
            nn.player.position(),
            Vec3(nn.player.xo, nn.player.yo, nn.player.zo),
            nn.player.onGround(),
        )
        return solvePearlAngleForTarget(origin, hit.location, inherited) ?: floatArrayOf(rawYaw, rawPitch)
    }

    /**
     * 以低抛弧线求解使末影珍珠落在目标点附近的发射角，并考虑当前玩家速度继承。
     */
    context(nn: NonNullContext)
    private fun solvePearlAngleForTarget(origin: Vec3, target: Vec3, inherited: Vec3): FloatArray? {
        val delta = target.subtract(origin)
        if (delta.lengthSqr() < 0.25) return null
        val seed = anglesFromVec(delta) ?: return null
        val baseYaw = seed[0]
        val basePitch = seed[1]

        // 粗略扫描俯仰角（从低弧到高弧），选出首个能逼近目标点的弧线
        val sweepStart = min(89.0, basePitch + 8.0)
        val sweepEnd = max(-89.0, basePitch - 60.0)
        var bestYaw = baseYaw
        var bestPitch = basePitch
        var bestDist = Double.MAX_VALUE
        var pitch = sweepStart
        while (pitch >= sweepEnd) {
            val d = simulatePearlClosestDistance(origin, baseYaw, pitch.toFloat(), inherited, target)
            if (d < bestDist) {
                bestDist = d
                bestPitch = pitch.toFloat()
            }
            if (d <= 0.35) {
                break
            }
            pitch -= 2.0
        }

        // 坐标下降细化 yaw 与 pitch
        val steps = floatArrayOf(1.5f, 0.6f, 0.2f, 0.06f)
        for (step in steps) {
            var improved = true
            var guard = 0
            while (improved && guard < 8) {
                improved = false
                guard++
                val candidates = arrayOf(
                    floatArrayOf(bestYaw, (bestPitch - step).coerceIn(-89.5f, 89.5f)),
                    floatArrayOf(bestYaw, (bestPitch + step).coerceIn(-89.5f, 89.5f)),
                    floatArrayOf(bestYaw - step, bestPitch),
                    floatArrayOf(bestYaw + step, bestPitch),
                )
                for (c in candidates) {
                    val d = simulatePearlClosestDistance(origin, c[0], c[1], inherited, target)
                    if (d + 1.0E-4 < bestDist) {
                        bestDist = d
                        bestYaw = c[0]
                        bestPitch = c[1]
                        improved = true
                    }
                }
            }
        }

        // 用真实方块碰撞复核，避免中途被遮挡
        val dir = dirFromAngles(bestYaw, bestPitch)
        val start = PearlState(origin, dir.scale(PEARL_SPEED).add(inherited), age = 0)
        val traj = simulatePearlTrajectory(start, MAX_PEARL_HORIZON)
        if (traj.states.size < 2) return null

        var minSegDist = Double.MAX_VALUE
        for (i in 1 until traj.states.size) {
            val d = distancePointToSegment(target, traj.states[i - 1].pos, traj.states[i].pos)
            if (d < minSegDist) minSegDist = d
        }
        val landingDist = traj.states.last().pos.distanceTo(target)
        return if (minSegDist <= 1.25 || landingDist <= 1.5) {
            floatArrayOf(bestYaw, bestPitch)
        } else {
            null
        }
    }

    context(nn: NonNullContext)
    private fun simulatePearlClosestDistance(
        origin: Vec3,
        yawDeg: Float,
        pitchDeg: Float,
        inherited: Vec3,
        target: Vec3,
    ): Double {
        var pos = origin
        var vel = dirFromAngles(yawDeg, pitchDeg).scale(PEARL_SPEED).add(inherited)
        var bestSq = pos.distanceToSqr(target)

        for (t in 1..MAX_PEARL_HORIZON) {
            vel = vel.subtract(0.0, PEARL_GRAVITY, 0.0).scale(PEARL_AIR_DRAG)
            val next = pos.add(vel)
            val d = distancePointToSegment(target, pos, next)
            val dSq = d * d
            if (dSq < bestSq) bestSq = dSq
            // 已经明显低于目标且继续下落时提前结束
            if (next.y < target.y - 3.0 && vel.y < 0.0) break
            pos = next
        }
        return sqrt(bestSq)
    }

    context(nn: NonNullContext)
    private fun solveForWindCharge(
        windSlot: ItemSlot,
        leadPrefix: List<Vec3>,
        traj: PearlTrajectory,
        minDelay: Int,
        maxDelay: Int,
    ): WindPlan? {
        val pearlStates = traj.states
        val lastTick = max(1, pearlStates.size - 1)
        val self = buildSelfTimeline(maxDelay)
        var best: WindPlan? = null

        for (tIntercept in 1 until pearlStates.size) {
            val prev = pearlStates[tIntercept - 1]
            val cur = pearlStates[tIntercept]
            val rayStart = prev.pos
            val rayEnd = cur.pos
            val seg = rayEnd.subtract(rayStart)
            val segLenSq = seg.lengthSqr()
            if (segLenSq < 1e-8) continue
            val segLen = sqrt(segLenSq)
            val pearlMargin = computeMargin(prev.age)

            val arriveTick = tIntercept - 1
            val delayHi = min(maxDelay, arriveTick)
            if (delayHi < minDelay) continue

            val minS = min(0.95, max(0.15, (WIND_HALF_W + pearlMargin + 0.06) / segLen))
            val maxS = 1.0
            val isLastSegment = traj.hitBlock && tIntercept == pearlStates.size - 1

            val segStart = rayStart.subtract(0.0, WIND_Y_CENTER, 0.0)
            val segEnd = rayEnd.subtract(0.0, WIND_Y_CENTER, 0.0)
            val segMid = segStart.lerp(segEnd, 0.5)

            for (delay in minDelay..delayHi) {
                val flightTicks = arriveTick - delay
                val origin = self.eyePosAt(delay)
                val shooterMove = self.knownMoveAt(delay)
                val shooterOnGround = self.onGroundAt(delay)
                val inherited = Vec3(shooterMove.x, if (shooterOnGround) 0.0 else shooterMove.y, shooterMove.z)

                if (flightTicks == 0) {
                    val projBox = windChargeBoxAt(origin)
                    val inflatedBox = projBox.inflate(pearlMargin)
                    if (inflatedBox.contains(rayStart)) continue
                    if (isLastSegment && minBlockClearance > 0.0 && origin.distanceTo(rayEnd) < minBlockClearance) {
                        continue
                    }

                    val directHit = projBox.clip(rayStart, rayEnd)
                    val actualHit = if (directHit.isPresent) directHit else inflatedBox.clip(rayStart, rayEnd)
                    if (actualHit.isEmpty) continue

                    val lookAngles = anglesFromVec(rayStart.lerp(rayEnd, 0.5).subtract(origin))
                        ?: floatArrayOf(nn.player.yRot, nn.player.xRot)
                    val boxCenter = projBox.center
                    val projS = boxCenter.subtract(rayStart).dot(seg) / segLenSq
                    val endMargin = max(0.0, min(projS, 1.0 - projS))
                    val centerMiss = distancePointToSegment(boxCenter, rayStart, rayEnd)
                    val contactDist = (pearlThrowOrigin ?: origin).distanceTo(boxCenter)
                    val score = scoreCandidate(
                        directHit.isPresent,
                        endMargin,
                        centerMiss,
                        0,
                        delay,
                        tIntercept,
                        lastTick,
                        contactDist,
                    )

                    if (best == null || score > best.score) {
                        val pTrail = ArrayList<Vec3>(leadPrefix.size + tIntercept + 1).apply {
                            addAll(leadPrefix)
                            for (i in 0..tIntercept) add(pearlStates[i].pos)
                        }
                        best = WindPlan(
                            windSlot = windSlot,
                            delayTicks = delay,
                            interceptTick = tIntercept,
                            flightTicks = 0,
                            yaw = lookAngles[0],
                            pitch = lookAngles[1],
                            projArriveBox = projBox,
                            pearlTrail = pTrail,
                            projTrail = listOf(origin, origin),
                            score = score,
                        )
                    }
                    continue
                }

                val shellRadius = WIND_SPEED * flightTicks
                val shellCenter = origin.add(inherited.scale(flightTicks.toDouble()))
                if (abs(shellCenter.distanceTo(segMid) - shellRadius) > segLen + 0.71) {
                    continue
                }

                val shellTargets = solveShellSegment(segStart, segEnd, shellCenter, shellRadius, minS, maxS, 0.16)
                if (shellTargets.isEmpty()) continue

                for (targetPos in shellTargets) {
                    val radial = targetPos.subtract(shellCenter)
                    if (radial.lengthSqr() < 1e-8) continue
                    val seedAngles = anglesFromVec(radial) ?: continue

                    val sInit = (targetPos.subtract(segStart).dot(seg) / segLenSq).coerceIn(minS, maxS)
                    val refined = refineWindAngles(
                        origin,
                        inherited,
                        flightTicks,
                        rayStart,
                        seg,
                        minS,
                        maxS,
                        seedAngles[0],
                        seedAngles[1],
                        sInit,
                    )

                    val projTrail = simulateWindClear(origin, refined[0], refined[1], inherited, flightTicks)
                        ?: continue
                    val projArrivePos = projTrail.last()
                    if (isLastSegment && minBlockClearance > 0.0 && projArrivePos.distanceTo(rayEnd) < minBlockClearance) {
                        continue
                    }

                    val projBox = windChargeBoxAt(projArrivePos)
                    val inflatedBox = projBox.inflate(pearlMargin)
                    if (inflatedBox.contains(rayStart)) continue

                    val directHit = projBox.clip(rayStart, rayEnd)
                    val actualHit = if (directHit.isPresent) directHit else inflatedBox.clip(rayStart, rayEnd)
                    if (actualHit.isEmpty) continue

                    val boxCenter = projBox.center
                    val projS = boxCenter.subtract(rayStart).dot(seg) / segLenSq
                    val endMargin = max(0.0, min(projS, 1.0 - projS))
                    val centerMiss = distancePointToSegment(boxCenter, rayStart, rayEnd)
                    val contactDist = (pearlThrowOrigin ?: origin).distanceTo(boxCenter)
                    val score = scoreCandidate(
                        directHit.isPresent,
                        endMargin,
                        centerMiss,
                        flightTicks,
                        delay,
                        tIntercept,
                        lastTick,
                        contactDist,
                    )

                    if (best == null || score > best.score) {
                        val pTrail = ArrayList<Vec3>(leadPrefix.size + tIntercept + 1).apply {
                            addAll(leadPrefix)
                            for (i in 0..tIntercept) add(pearlStates[i].pos)
                        }
                        best = WindPlan(
                            windSlot = windSlot,
                            delayTicks = delay,
                            interceptTick = tIntercept,
                            flightTicks = flightTicks,
                            yaw = refined[0],
                            pitch = refined[1],
                            projArriveBox = projBox,
                            pearlTrail = pTrail,
                            projTrail = projTrail,
                            score = score,
                        )
                    }
                }
            }
        }
        return best
    }

    private fun scoreCandidate(
        directHit: Boolean,
        endMargin: Double,
        centerMiss: Double,
        flightTicks: Int,
        delay: Int,
        tIntercept: Int,
        lastTick: Int,
        contactDist: Double,
    ): Double = when (contactMode) {
        ContactMode.NearLanding -> {
            (if (directHit) 2.8 else 0.6) +
                    (tIntercept.toDouble() / lastTick) * 6.0 +
                    endMargin * 2.4 +
                    max(0.0, 0.25 - centerMiss) * 8.5 -
                    flightTicks * 0.08 -
                    delay * 0.01
        }

        ContactMode.Distance -> {
            val distError = abs(contactDist - targetDistance)
            (if (directHit) 2.8 else 0.6) -
                    distError * 3.0 +
                    endMargin * 1.8 +
                    max(0.0, 0.25 - centerMiss) * 6.0 -
                    flightTicks * 0.04 -
                    delay * 0.01
        }

        ContactMode.Early -> {
            (if (directHit) 2.6 else 0.6) +
                    endMargin * 2.4 +
                    max(0.0, 0.25 - centerMiss) * 8.5 -
                    flightTicks * 0.34 -
                    delay * 0.42 -
                    tIntercept * 0.06
        }
    }

    private fun refineWindAngles(
        origin: Vec3,
        inherited: Vec3,
        flightTicks: Int,
        rayStart: Vec3,
        seg: Vec3,
        minS: Double,
        maxS: Double,
        initYaw: Float,
        initPitch: Float,
        initS: Double,
    ): FloatArray {
        var yaw = initYaw
        var pitch = initPitch
        var s = initS.coerceIn(minS, maxS)
        val h = 0.05f

        for (iter in 0 until 4) {
            val c0 = windEnd(origin, yaw, pitch, inherited, flightTicks).add(0.0, WIND_Y_CENTER, 0.0)
            val r = c0.subtract(rayStart.add(seg.scale(s)))
            if (r.lengthSqr() < 1.0E-8) break

            val cYaw = windEnd(origin, yaw + h, pitch, inherited, flightTicks).add(0.0, WIND_Y_CENTER, 0.0)
            val pStep = if (pitch + h <= 90.0f) h else -h
            val cPitch = windEnd(origin, yaw, pitch + pStep, inherited, flightTicks).add(0.0, WIND_Y_CENTER, 0.0)

            val jY = cYaw.subtract(c0).scale(1.0 / h)
            val jP = cPitch.subtract(c0).scale(1.0 / pStep)
            val jS = seg.scale(-1.0)

            val det = det3(jY, jP, jS)
            val dy: Double
            val dp: Double
            var sNext: Double

            if (abs(det) > 1.0E-7) {
                val negR = r.scale(-1.0)
                val dyRaw = det3(negR, jP, jS) / det
                val dpRaw = det3(jY, negR, jS) / det
                val ds = det3(jY, jP, negR) / det
                sNext = (s + ds).coerceIn(minS, maxS)
                if (abs((s + ds) - sNext) > 1.0E-6) {
                    val step2 = solve2x2LeastSquares(jY, jP, rayStart.add(seg.scale(sNext)).subtract(c0)) ?: break
                    dy = step2[0]
                    dp = step2[1]
                } else {
                    dy = dyRaw
                    dp = dpRaw
                }
            } else {
                val segLenSq = seg.lengthSqr()
                sNext = (c0.subtract(rayStart).dot(seg) / max(1e-8, segLenSq)).coerceIn(minS, maxS)
                val step2 = solve2x2LeastSquares(jY, jP, rayStart.add(seg.scale(sNext)).subtract(c0)) ?: break
                dy = step2[0]
                dp = step2[1]
            }

            if (!dy.isFinite() || !dp.isFinite()) break
            var nextYaw = yaw + dy.coerceIn(-12.0, 12.0).toFloat()
            var nextPitch = (pitch + dp.coerceIn(-12.0, 12.0)).coerceIn(-90.0, 90.0).toFloat()

            var cNext = windEnd(origin, nextYaw, nextPitch, inherited, flightTicks).add(0.0, WIND_Y_CENTER, 0.0)
            if (cNext.distanceToSqr(rayStart.add(seg.scale(sNext))) > r.lengthSqr() * 1.05 + 1.0E-6) {
                nextYaw = yaw + (dy * 0.5).coerceIn(-6.0, 6.0).toFloat()
                nextPitch = (pitch + (dp * 0.5).coerceIn(-6.0, 6.0)).coerceIn(-90.0, 90.0).toFloat()
                sNext = 0.5 * (s + sNext)
                cNext = windEnd(origin, nextYaw, nextPitch, inherited, flightTicks).add(0.0, WIND_Y_CENTER, 0.0)
                if (cNext.distanceToSqr(rayStart.add(seg.scale(sNext))) >= r.lengthSqr()) break
            }
            yaw = nextYaw
            pitch = nextPitch
            s = sNext
        }
        return floatArrayOf(yaw, pitch)
    }

    private fun windEnd(
        origin: Vec3,
        yawDeg: Float,
        pitchDeg: Float,
        inherited: Vec3,
        flightTicks: Int,
    ): Vec3 {
        val vel = dirFromAngles(yawDeg, pitchDeg).scale(WIND_SPEED).add(inherited)
        return origin.add(vel.scale(flightTicks.toDouble()))
    }

    context(nn: NonNullContext)
    private fun simulateWindClear(
        origin: Vec3,
        yawDeg: Float,
        pitchDeg: Float,
        inherited: Vec3,
        flightTicks: Int,
    ): List<Vec3>? {
        val vel = dirFromAngles(yawDeg, pitchDeg).scale(WIND_SPEED).add(inherited)
        var pos = origin
        val trail = ArrayList<Vec3>(flightTicks + 1).apply { add(pos) }

        for (k in 0 until flightTicks) {
            val next = pos.add(vel)
            if (clipBlock(pos, next).type != HitResult.Type.MISS) return null

            val m = computeMargin(k)
            for (other in nn.level.players()) {
                if (other === nn.player || !other.isAlive) continue
                if (other.boundingBox.inflate(m).clip(pos, next).isPresent) return null
            }
            pos = next
            trail.add(pos)
        }
        return trail
    }

    context(nn: NonNullContext)
    private fun advancePearlExact(
        startPos: Vec3,
        startVel: Vec3,
        startAge: Int,
        ticks: Int,
        prefixOut: MutableList<Vec3>?,
    ): PearlState? {
        var pos = startPos
        var vel = startVel
        var age = startAge
        for (i in 0 until ticks) {
            prefixOut?.add(pos)
            vel = vel.subtract(0.0, PEARL_GRAVITY, 0.0)
            vel = vel.scale(if (isPosInWater(pos)) PEARL_WATER_DRAG else PEARL_AIR_DRAG)
            val next = pos.add(vel)
            if (clipBlock(pos, next).type != HitResult.Type.MISS) return null
            pos = next
            age++
        }
        return PearlState(pos, vel, age)
    }

    context(nn: NonNullContext)
    private fun simulatePearlTrajectory(start: PearlState, maxTicks: Int): PearlTrajectory {
        val out = ArrayList<PearlState>(maxTicks + 1)
        out.add(start)
        var pos = start.pos
        var vel = start.vel
        var age = start.age
        var hitBlock = false

        for (t in 1..maxTicks) {
            vel = vel.subtract(0.0, PEARL_GRAVITY, 0.0)
            vel = vel.scale(if (isPosInWater(pos)) PEARL_WATER_DRAG else PEARL_AIR_DRAG)
            val next = pos.add(vel)
            val hit = clipBlock(pos, next)
            if (hit.type != HitResult.Type.MISS) {
                out.add(PearlState(hit.location, vel, age + 1))
                hitBlock = true
                break
            }
            pos = next
            age++
            out.add(PearlState(pos, vel, age))
        }
        return PearlTrajectory(out, hitBlock)
    }

    context(nn: NonNullContext)
    private fun buildSelfTimeline(maxTicks: Int): SelfTimeline {
        val count = maxTicks + 1
        val positions = Array(count) { Vec3.ZERO }
        val knownMoves = Array(count) { Vec3.ZERO }
        val onGrounds = BooleanArray(count)
        val eyeHeights = DoubleArray(count)

        val eyeHeight = nn.player.getEyeHeight(nn.player.pose).toDouble()
        val prevPos = Vec3(nn.player.xo, nn.player.yo, nn.player.zo)
        var curPos = nn.player.position()
        val raw0 = curPos.subtract(prevPos)
        var curOnGround = nn.player.onGround()
        var velX = nn.player.deltaMovement.x
        var velY = if (curOnGround) 0.0 else nn.player.deltaMovement.y
        var velZ = nn.player.deltaMovement.z

        positions[0] = curPos
        knownMoves[0] = if (raw0.lengthSqr() <= KNOWN_MOVE_EPS_SQ) Vec3.ZERO else raw0
        onGrounds[0] = curOnGround
        eyeHeights[0] = eyeHeight

        for (t in 1..maxTicks) {
            val pPrev = curPos
            velY = if (!curOnGround) (velY - 0.08) * 0.98 else 0.0

            val nextCandidate = Vec3(pPrev.x + velX, pPrev.y + velY, pPrev.z + velZ)
            val hit = clipBlock(pPrev.add(0.0, 0.1, 0.0), nextCandidate.add(0.0, 0.1, 0.0))
            if (hit.type != HitResult.Type.MISS) {
                curPos = hit.location.subtract(0.0, 0.1, 0.0)
                if (velY < 0.0) {
                    curOnGround = true
                    velY = 0.0
                }
            } else {
                curPos = nextCandidate
                if (!curOnGround) {
                    velX *= 0.91
                    velZ *= 0.91
                }
            }

            positions[t] = curPos
            val rawT = curPos.subtract(pPrev)
            knownMoves[t] = if (rawT.lengthSqr() <= KNOWN_MOVE_EPS_SQ) Vec3.ZERO else rawT
            onGrounds[t] = curOnGround
            eyeHeights[t] = eyeHeight
        }

        return SelfTimeline(positions, knownMoves, onGrounds, eyeHeights)
    }

    private fun solveShellSegment(
        a: Vec3,
        b: Vec3,
        center: Vec3,
        radius: Double,
        minS: Double,
        maxS: Double,
        fallbackTol: Double,
    ): List<Vec3> {
        val seg = b.subtract(a)
        val aCoeff = seg.lengthSqr()
        if (aCoeff < 1e-8) return emptyList()

        val f = a.subtract(center)
        val bCoeff = 2.0 * f.dot(seg)
        val cCoeff = f.lengthSqr() - radius * radius
        val disc = bCoeff * bCoeff - 4.0 * aCoeff * cCoeff

        val out = ArrayList<Vec3>(2)
        if (disc >= 0.0) {
            val sqrtD = sqrt(disc)
            val s1 = (-bCoeff - sqrtD) / (2.0 * aCoeff)
            val s2 = (-bCoeff + sqrtD) / (2.0 * aCoeff)
            if (s1 in minS..maxS) out.add(a.add(seg.scale(s1)))
            if (s2 in minS..maxS && abs(s2 - s1) > 0.06) out.add(a.add(seg.scale(s2)))
        }
        if (out.isEmpty()) {
            val sClosest = (-f.dot(seg) / aCoeff).coerceIn(minS, maxS)
            val closest = a.add(seg.scale(sClosest))
            val radial = closest.subtract(center)
            val dist = radial.length()
            if (dist > 1e-5 && abs(dist - radius) <= fallbackTol) {
                out.add(center.add(radial.scale(radius / dist)))
            }
        }
        return out
    }

    context(nn: NonNullContext)
    private fun submitRotation(yaw: Float, pitch: Float) {
        RotationManager.setRotations(
            Rotation(yaw, pitch.coerceIn(-90f, 90f)),
            360.0,
            RotationPriority.Highest,
        )
        combatPauseUntilMs = System.currentTimeMillis() + 150L
    }

    context(nn: NonNullContext)
    private fun selectSlot(slot: ItemSlot) {
        if (slot.hand == InteractionHand.MAIN_HAND && slot.slot in 0..8) {
            if (nn.player.inventory.selectedSlot != slot.slot) {
                nn.player.inventory.selectedSlot = slot.slot
                nn.gameMode.ensureHasSentCarriedItem()
            }
        }
    }

    context(nn: NonNullContext)
    private fun restoreOriginalSlot(sendPacket: Boolean) {
        if (swapBack && originalSlot in 0..8 && nn.player.inventory.selectedSlot != originalSlot) {
            nn.player.inventory.selectedSlot = originalSlot
            if (sendPacket) {
                nn.gameMode.ensureHasSentCarriedItem()
            }
        }
    }

    context(nn: NonNullContext)
    private fun findItemSlot(item: Item): ItemSlot? {
        if (isItemOnCooldown(item)) return null
        return findItemSlotIgnoreCooldown(item)
    }

    context(nn: NonNullContext)
    private fun findItemSlotIgnoreCooldown(item: Item): ItemSlot? {
        if (nn.player.offhandItem.`is`(item)) {
            return ItemSlot(-1, InteractionHand.OFF_HAND)
        }
        for (i in 0 until 9) {
            if (nn.player.inventory.getItem(i).`is`(item)) {
                return ItemSlot(i, InteractionHand.MAIN_HAND)
            }
        }
        return null
    }

    context(nn: NonNullContext)
    private fun isItemOnCooldown(item: Item): Boolean =
        nn.player.cooldowns.isOnCooldown(item.defaultInstance)

    context(nn: NonNullContext)
    private fun getRttAdvanceTicks(): Int {
        if (!pingSync) return pingOffset.coerceIn(0, 12)
        val rtt = (PlayerUtils.getPing(nn.player) / 50.0).roundToInt()
        return (rtt + pingOffset).coerceIn(0, 12)
    }

    private fun getShooterInheritedVelocity(curPos: Vec3, prevPos: Vec3, onGround: Boolean): Vec3 {
        val raw = curPos.subtract(prevPos)
        val known = if (raw.lengthSqr() <= KNOWN_MOVE_EPS_SQ) Vec3.ZERO else raw
        return Vec3(known.x, if (onGround) 0.0 else known.y, known.z)
    }

    private fun isLegacyProtocol(): Boolean =
        ViaFabricPlusHooks.currentVersion < ViaFabricPlusHooks.SupportVersion(21, 0)

    private fun needsPreAim(): Boolean = when (preAim) {
        PreAimMode.Always -> true
        PreAimMode.Off -> false
        PreAimMode.Auto -> isLegacyProtocol()
    }

    private fun clearPreAim() {
        preAimedPlan = null
        preAimCommitTick = -1
    }

    private fun resetRuntime(restoreSlotLocally: Boolean) {
        val player = mc.player
        if (restoreSlotLocally && swapBack && originalSlot in 0..8 && player != null &&
            player.inventory.selectedSlot != originalSlot
        ) {
            player.inventory.selectedSlot = originalSlot
        }
        phase = Phase.IDLE
        originalSlot = -1
        pearlAngles = null
        pearlPreAimed = false
        pearlThrowTick = -1
        pearlThrowOrigin = null
        predictedStartState = null
        trackedPearlId = -1
        clearPreAim()
        combatPauseUntilMs = 0L
    }

    private fun clearDebug() {
        debugPearlTrail = emptyList()
        debugWindTrail = emptyList()
        debugInterceptBox = null
        debugUntilMs = 0L
    }

    private fun updateDebug(plan: WindPlan) {
        debugPearlTrail = plan.pearlTrail
        debugWindTrail = plan.projTrail
        debugInterceptBox = plan.projArriveBox
        debugUntilMs = System.currentTimeMillis() + 1800L
    }

    context(nn: NonNullContext)
    private fun clipBlock(from: Vec3, to: Vec3): BlockHitResult =
        nn.level.clipIncludingBorder(
            ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, nn.player),
        )

    context(nn: NonNullContext)
    private fun isPosInWater(pos: Vec3): Boolean {
        val bp = BlockPos.containing(pos)
        val fluid = nn.level.getFluidState(bp)
        return fluid.`is`(FluidTags.WATER) && (bp.y + fluid.getHeight(nn.level, bp)) >= pos.y
    }

    private fun det3(c0: Vec3, c1: Vec3, c2: Vec3): Double =
        c0.x * (c1.y * c2.z - c1.z * c2.y) -
                c1.x * (c0.y * c2.z - c0.z * c2.y) +
                c2.x * (c0.y * c1.z - c0.z * c1.y)

    private fun solve2x2LeastSquares(jY: Vec3, jP: Vec3, rhs: Vec3): DoubleArray? {
        val a00 = jY.dot(jY) + 1.0E-9
        val a01 = jY.dot(jP)
        val a11 = jP.dot(jP) + 1.0E-9
        val b0 = jY.dot(rhs)
        val b1 = jP.dot(rhs)
        val det = a00 * a11 - a01 * a01
        if (abs(det) < 1.0E-12) return null
        return doubleArrayOf(
            (a11 * b0 - a01 * b1) / det,
            (a00 * b1 - a01 * b0) / det,
        )
    }

    private fun dirFromAngles(yawDeg: Float, pitchDeg: Float): Vec3 {
        val yr = yawDeg * Mth.DEG_TO_RAD
        val pr = pitchDeg * Mth.DEG_TO_RAD
        val x = (-Mth.sin(yr.toDouble()) * Mth.cos(pr.toDouble())).toDouble()
        val y = (-Mth.sin(pr.toDouble())).toDouble()
        val z = (Mth.cos(yr.toDouble()) * Mth.cos(pr.toDouble())).toDouble()
        return Vec3(x, y, z).normalize()
    }

    private fun anglesFromVec(v: Vec3): FloatArray? {
        val len = v.length()
        if (len < 1e-8) return null
        val yaw = Math.toDegrees(Mth.atan2(-v.x / len, v.z / len)).toFloat()
        val pitch = Math.toDegrees(-asin((v.y / len).coerceIn(-1.0, 1.0))).toFloat()
        if (!yaw.isFinite() || !pitch.isFinite() || pitch < -90f || pitch > 90f) return null
        return floatArrayOf(yaw, pitch)
    }

    private fun distancePointToSegment(p: Vec3, a: Vec3, b: Vec3): Double {
        val ab = b.subtract(a)
        val lenSq = ab.lengthSqr()
        if (lenSq < 1e-8) return p.distanceTo(a)
        val s = (p.subtract(a).dot(ab) / lenSq).coerceIn(0.0, 1.0)
        return p.distanceTo(a.add(ab.scale(s)))
    }

    private fun computeMargin(age: Int): Double = max(0.0, min(0.3, (age - 2) / 20.0))

    private fun windChargeBoxAt(pos: Vec3): AABB = AABB(
        pos.x - WIND_HALF_W, pos.y + WIND_Y_MIN, pos.z - WIND_HALF_W,
        pos.x + WIND_HALF_W, pos.y + WIND_Y_MAX, pos.z + WIND_HALF_W,
    )

}
