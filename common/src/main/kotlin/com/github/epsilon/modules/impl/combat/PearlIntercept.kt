package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.events.impl.Render3DEvent
import com.github.epsilon.events.impl.RespawnEvent
import com.github.epsilon.kernel.gameplay.entity.ProjectileSyncTracker
import com.github.epsilon.kernel.gameplay.player.PlayerUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.hooks.ViaFabricPlusHooks
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.managers.TargetManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.group
import net.minecraft.core.BlockPos
import net.minecraft.tags.FluidTags
import net.minecraft.util.Mth
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.player.Player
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

/**
 * 空中末影珍珠拦截模块：预测敌方末影珍珠轨迹，自动使用风弹或可投掷火焰弹在空中精确击落珍珠。
 *
 * 结合原版 `ThrowableProjectile.tick()` 物理（移动前重力 `-0.03` 与阻力 `0.99`/`0.8`）、
 * [ProjectileSyncTracker] 服务端相位同步以及 3×3 牛顿-拉夫逊球壳-线段求解器，
 * 在精确的服务端整数 tick 处让风弹或火焰弹碰撞箱与珍珠扫掠线段相交。
 */
object PearlIntercept : Module("Pearl Intercept", Category.COMBAT) {

    enum class WeaponMode {
        Auto,
        WindCharge,
        Fireball,
    }

    enum class FireballPhysics {
        ConstantSpeed,
        VanillaAccelerating,
    }

    enum class PreAimMode {
        Auto,
        Always,
        Off,
    }

    private const val PEARL_GRAVITY = 0.03
    private const val PEARL_AIR_DRAG = 0.99
    private const val PEARL_WATER_DRAG = 0.8
    private const val WIND_SPEED = 1.5
    private const val WIND_HALF_W = 0.15625
    private const val WIND_Y_MIN = -0.15000000596046448
    private const val WIND_Y_MAX = WIND_Y_MIN + 0.3125
    private const val WIND_Y_CENTER = (WIND_Y_MIN + WIND_Y_MAX) * 0.5
    private const val FIREBALL_HALF_W = 0.5
    private const val FIREBALL_HEIGHT = 1.0
    private const val FIREBALL_Y_CENTER = 0.5
    private const val FIREBALL_INERTIA = 0.95
    private const val FIREBALL_LIQUID_INERTIA = 0.8
    private const val FIREBALL_ACCEL = 0.1
    private const val KNOWN_MOVE_EPS_SQ = 4.0E-8
    private const val MAX_PEARL_HORIZON = 36

    private val sgGeneral = settingGroup("General")
    private val sgFireball = settingGroup("Fireball")
    private val sgSolver = settingGroup("Solver")
    private val sgRender = settingGroup("Render")

    // General
    private val weapon by enumSetting("Weapon", WeaponMode.Auto).group(sgGeneral)
    private val detectRange by doubleSetting("Detect Range", 32.0, 6.0..64.0, 0.5).group(sgGeneral)
    private val maxInterceptDist by doubleSetting("Max Intercept Range", 22.0, 4.0..42.0, 0.5).group(sgGeneral)
    private val ignoreSelf by boolSetting("Ignore Self", true).group(sgGeneral)
    private val onlyIncoming by boolSetting("Only Incoming", false).group(sgGeneral)
    private val cooldownTicks by intSetting("Cooldown Ticks", 8, 0..40, 1).group(sgGeneral)
    private val preAim by enumSetting("Pre Aim", PreAimMode.Auto).group(sgGeneral)
    private val swapBack by boolSetting("Swap Back", true).group(sgGeneral)

    // Fireball
    private val fireballPhysics by enumSetting("Fireball Physics", FireballPhysics.ConstantSpeed).group(sgFireball)
    private val fireballSpeed by doubleSetting("Fireball Speed", 1.5, 0.4..3.0, 0.05).group(sgFireball)
    private val fireballSpawnOffset by doubleSetting("Fireball Spawn Offset", 0.0, 0.0..2.0, 0.05).group(sgFireball)
    private val fireballInheritVel by boolSetting("Fireball Inherit Velocity", false).group(sgFireball)

    // Solver
    private val maxLeadDelay by intSetting("Max Wait Ticks", 5, 0..8, 1).group(sgSolver)
    private val pingSync by boolSetting("Ping Sync", true).group(sgSolver)
    private val pingOffset by intSetting("Ping Offset Ticks", 0, -3..3, 1).group(sgSolver)

    // Render
    private val renderDebug by boolSetting("Render Debug", true).group(sgRender)
    private val pearlLineColor by colorSetting(
        "Pearl Color",
        Color(195, 110, 255, 220),
        visible = { renderDebug },
    ).group(sgRender)
    private val interceptLineColor by colorSetting(
        "Intercept Color",
        Color(90, 235, 255, 230),
        visible = { renderDebug },
    ).group(sgRender)
    private val interceptBoxColor by colorSetting(
        "Box Color",
        Color(255, 200, 70, 115),
        visible = { renderDebug },
    ).group(sgRender)

    private data class WeaponSlot(val isFireball: Boolean, val slot: Int, val hand: InteractionHand)

    private data class PearlState(val pos: Vec3, val vel: Vec3, val age: Int)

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

    private data class InterceptPlan(
        val pearlId: Int,
        val weaponSlot: WeaponSlot,
        val delayTicks: Int,
        val interceptTick: Int,
        val flightTicks: Int,
        val yaw: Float,
        val pitch: Float,
        val projArrivePos: Vec3,
        val projArriveBox: AABB,
        val pearlTrail: List<Vec3>,
        val projTrail: List<Vec3>,
        val score: Double,
    )

    private var activePlan: InterceptPlan? = null
    private var preAimedPlan: InterceptPlan? = null
    private var preAimCommitTick = -1
    private var cooldown = 0
    private var pendingRestoreSlot = -1
    private var preSwappedOldSlot = -1
    private var combatPauseUntilMs = 0L
    private val interceptedUntilTick = HashMap<Int, Int>()

    private var debugPearlTrail: List<Vec3> = emptyList()
    private var debugProjTrail: List<Vec3> = emptyList()
    private var debugInterceptBox: AABB? = null
    private var debugUntilMs = 0L

    override fun getInfo(): String? {
        val display = activePlan ?: preAimedPlan
        return if (display != null) {
            if (display.weaponSlot.isFireball) "Fireball" else "Wind"
        } else {
            weapon.name
        }
    }

    /**
     * 指示当前是否正在瞄准或拦截敌方珍珠，供 KillAura 临时避让。
     */
    fun isPausingCombat(): Boolean =
        isEnabled && (System.currentTimeMillis() < combatPauseUntilMs || activePlan != null || preAimedPlan != null)

    init {
        onEnable {
            resetRuntime(restoreSlotLocally = false)
            cooldown = 0
            interceptedUntilTick.clear()
        }

        onDisable {
            resetRuntime(restoreSlotLocally = true)
            clearDebug()
        }

        handler<GameLeftEvent> {
            resetRuntime(restoreSlotLocally = false)
            cooldown = 0
            interceptedUntilTick.clear()
            clearDebug()
        }

        handler<RespawnEvent> {
            resetRuntime(restoreSlotLocally = false)
            cooldown = 0
            interceptedUntilTick.clear()
            clearDebug()
        }

        safeEventHandler<PlayerTickEvent.Pre>(EventPriority.HIGH) {
            interceptedUntilTick.entries.removeIf { player.tickCount >= it.value }

            if (pendingRestoreSlot != -1) {
                if (player.inventory.selectedSlot != pendingRestoreSlot && pendingRestoreSlot in 0..8) {
                    player.inventory.selectedSlot = pendingRestoreSlot
                    gameMode.ensureHasSentCarriedItem()
                }
                pendingRestoreSlot = -1
            }

            activePlan = null

            if (cooldown > 0) {
                cooldown--
                clearPreAim()
                restorePreSwappedSlot()
                return@safeEventHandler
            }

            val availableWeapons = locateAvailableWeapons()
            if (availableWeapons.isEmpty()) {
                clearPreAim()
                restorePreSwappedSlot()
                return@safeEventHandler
            }

            val plan = selectPlanForTick(availableWeapons)
            if (plan == null) {
                restorePreSwappedSlot()
                return@safeEventHandler
            }

            activePlan = plan
            updateDebug(plan)

            if (plan.delayTicks > 1) {
                // 等待珍珠进入精确整数 tick 球壳交点，暂不转头和切槽
                return@safeEventHandler
            }

            submitRotation(plan.yaw, plan.pitch)

            val ws = plan.weaponSlot
            if (plan.delayTicks == 1) {
                // 在非投掷 tick 提前 1 tick 提交预瞄与预切槽
                preAimedPlan = plan
                preAimCommitTick = player.tickCount
                if (ws.hand == InteractionHand.MAIN_HAND && ws.slot in 0..8) {
                    val curSlot = player.inventory.selectedSlot
                    if (curSlot != ws.slot) {
                        if (preSwappedOldSlot == -1) preSwappedOldSlot = curSlot
                        player.inventory.selectedSlot = ws.slot
                        gameMode.ensureHasSentCarriedItem()
                    }
                }
                return@safeEventHandler
            }

            // delay == 0：在发位置包之前按 切槽 -> useItem -> 挥手 顺序执行
            val restoreSlot = if (preSwappedOldSlot != -1) preSwappedOldSlot else player.inventory.selectedSlot
            if (ws.hand == InteractionHand.MAIN_HAND && ws.slot in 0..8) {
                if (player.inventory.selectedSlot != ws.slot) {
                    player.inventory.selectedSlot = ws.slot
                    gameMode.ensureHasSentCarriedItem()
                }
            }
            preSwappedOldSlot = -1

            val expectedItem = if (ws.isFireball) Items.FIRE_CHARGE else Items.WIND_CHARGE
            if (!player.getItemInHand(ws.hand).`is`(expectedItem) || isItemOnCooldown(expectedItem)) {
                if (swapBack && restoreSlot in 0..8 && player.inventory.selectedSlot != restoreSlot) {
                    pendingRestoreSlot = restoreSlot
                }
                activePlan = null
                return@safeEventHandler
            }

            val result = gameMode.useItem(player, ws.hand)
            if (result.consumesAction()) {
                SwingMode.Client.interactSwing(ws.hand)
            }
            combatPauseUntilMs = System.currentTimeMillis() + 150L

            if (swapBack && restoreSlot in 0..8 && player.inventory.selectedSlot != restoreSlot) {
                // 延迟到下一 tick 切回原槽位，避免同 tick USE_ITEM 后立即切槽触发反作弊顺序检查
                pendingRestoreSlot = restoreSlot
            }
            interceptedUntilTick[plan.pearlId] = player.tickCount + max(12, plan.flightTicks + 6)
            cooldown = cooldownTicks
            activePlan = null
        }

        safeEventHandler<Render3DEvent> { event ->
            if (!renderDebug || System.currentTimeMillis() > debugUntilMs) return@safeEventHandler

            val pCol = pearlLineColor
            for (i in 0 until debugPearlTrail.size - 1) {
                event.renderer.line(debugPearlTrail[i], debugPearlTrail[i + 1], pCol)
            }

            val iCol = interceptLineColor
            for (i in 0 until debugProjTrail.size - 1) {
                event.renderer.line(debugProjTrail[i], debugProjTrail[i + 1], iCol)
            }

            val box = debugInterceptBox
            if (box != null) {
                event.renderer.box(box, interceptBoxColor, iCol)
            }
        }
    }

    context(nn: NonNullContext)
    private fun selectPlanForTick(availableWeapons: List<WeaponSlot>): InterceptPlan? {
        val requirePreAim = needsPreAim()
        val legacyNoUseItemRot = isLegacyProtocol()

        val committed = preAimedPlan
        if (committed != null && nn.player.tickCount == preAimCommitTick + 1) {
            clearPreAim()

            val targetPearl = nn.level.getEntity(committed.pearlId)
            val matchingWeapon = findMatchingWeapon(availableWeapons, committed.weaponSlot.isFireball)
            if (targetPearl is ThrownEnderpearl && targetPearl.isAlive && matchingWeapon != null) {
                if (legacyNoUseItemRot) {
                    return committed.copy(
                        weaponSlot = matchingWeapon,
                        delayTicks = 0,
                        interceptTick = max(1, committed.interceptTick - 1),
                    )
                }

                val fresh = solveBestIntercept(availableWeapons, 0, max(0, maxLeadDelay))
                if (fresh != null && fresh.delayTicks == 0) {
                    return fresh
                }
                if (preAim == PreAimMode.Always) {
                    return committed.copy(
                        weaponSlot = matchingWeapon,
                        delayTicks = 0,
                        interceptTick = max(1, committed.interceptTick - 1),
                    )
                }
                if (fresh != null) {
                    return fresh
                }
            }
        }
        clearPreAim()

        val minDelay = if (requirePreAim) 1 else 0
        val maxDelay = max(minDelay, maxLeadDelay)
        return solveBestIntercept(availableWeapons, minDelay, maxDelay)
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

    // ─── Core Solver ────────────────────────────────────────────────────────

    context(nn: NonNullContext)
    private fun solveBestIntercept(
        availableWeapons: List<WeaponSlot>,
        minDelay: Int,
        maxDelay: Int,
    ): InterceptPlan? {
        val self = buildSelfTimeline(maxDelay)

        val rttAdvance = getRttAdvanceTicks()
        val maxDetectSq = detectRange * detectRange
        val maxInterDist = maxInterceptDist

        var best: InterceptPlan? = null
        for (e in nn.level.entitiesForRendering()) {
            if (e !is ThrownEnderpearl || !e.isAlive) continue
            if (e.id in interceptedUntilTick) continue

            val owner = e.owner
            if (ignoreSelf && owner === nn.player) continue
            if (owner is Player && (FriendManager.isFriend(owner) || TargetManager.isSameTeam(owner))) {
                continue
            }
            if (e.distanceToSqr(nn.player) > maxDetectSq) continue

            val liveVel = e.deltaMovement
            if (liveVel.lengthSqr() < 1.0E-5) continue

            val phaseAdvance = ProjectileSyncTracker.serverPhaseAdvance(e)
            val totalAdvance = (rttAdvance + phaseAdvance).coerceIn(0, 12)
            val startServerAge = ProjectileSyncTracker.serverAge(e)

            val leadPrefix = if (totalAdvance > 0) ArrayList<Vec3>(totalAdvance) else emptyList()
            val syncedStart = advancePearlExact(
                e.position(),
                liveVel,
                startServerAge,
                totalAdvance,
                leadPrefix as? MutableList<Vec3>,
            ) ?: continue

            val pearlStates = simulatePearlTrajectory(syncedStart, MAX_PEARL_HORIZON)
            if (pearlStates.size < 2) continue

            if (onlyIncoming && !isPearlIncoming(pearlStates, self.posAt(0))) continue

            for (ws in availableWeapons) {
                val cand = solveForWeapon(
                    e.id,
                    ws,
                    leadPrefix,
                    pearlStates,
                    self,
                    minDelay,
                    maxDelay,
                    maxInterDist,
                )
                if (cand != null && (best == null || cand.score > best.score)) {
                    best = cand
                }
            }
        }
        return best
    }

    context(nn: NonNullContext)
    private fun solveForWeapon(
        pearlId: Int,
        ws: WeaponSlot,
        leadPrefix: List<Vec3>,
        pearlStates: List<PearlState>,
        self: SelfTimeline,
        minDelay: Int,
        maxDelay: Int,
        maxInterDist: Double,
    ): InterceptPlan? {
        var best: InterceptPlan? = null
        val isFireball = ws.isFireball
        val accelMode = isFireball && fireballPhysics == FireballPhysics.VanillaAccelerating
        val inheritVel = !isFireball || fireballInheritVel
        val spawnOffset = if (isFireball) fireballSpawnOffset else 0.0
        val verticalCenterOffset = if (isFireball) FIREBALL_Y_CENTER else WIND_Y_CENTER
        val halfW = if (isFireball) FIREBALL_HALF_W else WIND_HALF_W

        // 服务端 EntityTickList FIFO 顺序：已有珍珠先 tick，扫掠 [tIntercept-1, tIntercept]
        // 与处于 (tIntercept - 1) 末位置的我方风弹/火焰弹相交 -> flightTicks = (tIntercept - 1) - delay >= 0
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

            val minS = min(0.95, max(0.15, (halfW + pearlMargin + 0.06) / segLen))
            val maxS = if (isFireball) 1.0 + (halfW * 0.85) / segLen else 1.0

            val segStart = rayStart.subtract(0.0, verticalCenterOffset, 0.0)
            val segEnd = rayEnd.subtract(0.0, verticalCenterOffset, 0.0)
            val segMid = segStart.lerp(segEnd, 0.5)

            for (delay in minDelay..delayHi) {
                val flightTicks = arriveTick - delay
                if (flightTicks < 0) continue

                val origin = self.eyePosAt(delay)
                val shooterMove = self.knownMoveAt(delay)
                val shooterOnGround = self.onGroundAt(delay)
                val inherited = if (inheritVel) {
                    Vec3(shooterMove.x, if (shooterOnGround) 0.0 else shooterMove.y, shooterMove.z)
                } else {
                    Vec3.ZERO
                }

                // 贴脸零飞行 tick 拦截
                if (flightTicks == 0 && spawnOffset <= 1e-6) {
                    val projBox = if (isFireball) fireballBoxAt(origin) else windChargeBoxAt(origin)
                    val inflatedBox = projBox.inflate(pearlMargin)
                    if (inflatedBox.contains(rayStart)) continue

                    val directHit = projBox.clip(rayStart, rayEnd)
                    val actualHit = if (directHit.isPresent) directHit else inflatedBox.clip(rayStart, rayEnd)
                    if (actualHit.isEmpty) continue

                    val lookAngles = anglesFromVec(rayStart.lerp(rayEnd, 0.5).subtract(origin))
                        ?: floatArrayOf(nn.player.yRot, nn.player.xRot)

                    val boxCenter = projBox.center
                    val projS = boxCenter.subtract(rayStart).dot(seg) / segLenSq
                    val endMargin = max(0.0, min(projS, 1.0 - projS))
                    val centerMiss = distancePointToSegment(boxCenter, rayStart, rayEnd)
                    val score = scoreCandidate(
                        isFireball,
                        directHit.isPresent,
                        endMargin,
                        centerMiss,
                        0,
                        delay,
                        tIntercept,
                    )

                    if (best == null || score > best.score) {
                        val pTrail = ArrayList<Vec3>(leadPrefix.size + tIntercept + 1)
                        pTrail.addAll(leadPrefix)
                        for (i in 0..tIntercept) pTrail.add(pearlStates[i].pos)
                        best = InterceptPlan(
                            pearlId = pearlId,
                            weaponSlot = ws,
                            delayTicks = delay,
                            interceptTick = tIntercept,
                            flightTicks = 0,
                            yaw = lookAngles[0],
                            pitch = lookAngles[1],
                            projArrivePos = origin,
                            projArriveBox = projBox,
                            pearlTrail = pTrail,
                            projTrail = listOf(origin, origin),
                            score = score,
                        )
                    }
                    continue
                }

                val shellRadius = projectileRadiusAtTick(isFireball, flightTicks, spawnOffset)
                if (shellRadius > maxInterDist + 1.5) continue

                val shellCenter = if (accelMode && flightTicks > 0) {
                    val inhSum = FIREBALL_INERTIA * (1.0 - FIREBALL_INERTIA.pow(flightTicks)) /
                            (1.0 - FIREBALL_INERTIA)
                    origin.add(inherited.scale(inhSum))
                } else {
                    origin.add(inherited.scale(flightTicks.toDouble()))
                }

                val maxTol = if (isFireball) 0.52 else 0.16
                val accelBendSlack = if (accelMode && inherited.lengthSqr() > 1e-6) 1.6 else 0.55
                if (abs(shellCenter.distanceTo(segMid) - shellRadius) > segLen + maxTol + accelBendSlack) {
                    continue
                }

                val shellTargets = solveShellSegment(
                    segStart,
                    segEnd,
                    shellCenter,
                    shellRadius,
                    minS,
                    maxS,
                    maxTol + if (accelMode && inherited.lengthSqr() > 1e-6) 0.6 else 0.0,
                )
                if (shellTargets.isEmpty()) continue

                for (targetPos in shellTargets) {
                    val radial = targetPos.subtract(shellCenter)
                    if (radial.lengthSqr() < 1e-8) continue
                    val seedAngles = anglesFromVec(radial) ?: continue

                    val sInit = (targetPos.subtract(segStart).dot(seg) / segLenSq).coerceIn(minS, maxS)
                    val refined = refineInterceptAngles(
                        isFireball,
                        origin,
                        inherited,
                        spawnOffset,
                        flightTicks,
                        verticalCenterOffset,
                        rayStart,
                        seg,
                        minS,
                        maxS,
                        seedAngles[0],
                        seedAngles[1],
                        sInit,
                    )

                    val projTrail = simulateProjectileClear(
                        isFireball,
                        origin,
                        refined[0],
                        refined[1],
                        inherited,
                        spawnOffset,
                        flightTicks,
                    ) ?: continue

                    val projArrivePos = projTrail.last()
                    if (origin.distanceTo(projArrivePos) > maxInterDist) continue

                    val projBox = if (isFireball) fireballBoxAt(projArrivePos) else windChargeBoxAt(projArrivePos)
                    val inflatedBox = projBox.inflate(pearlMargin)
                    // 原版 ProjectileUtil.getEntityHitResult 的 AABB.clip 在起点位于盒内时返回 empty
                    if (inflatedBox.contains(rayStart)) continue

                    val directHit = projBox.clip(rayStart, rayEnd)
                    val actualHit = if (directHit.isPresent) directHit else inflatedBox.clip(rayStart, rayEnd)
                    if (actualHit.isEmpty) continue

                    val boxCenter = projBox.center
                    val projS = boxCenter.subtract(rayStart).dot(seg) / segLenSq
                    val endMargin = max(0.0, min(projS, 1.0 - projS))
                    val centerMiss = distancePointToSegment(boxCenter, rayStart, rayEnd)
                    val score = scoreCandidate(
                        isFireball,
                        directHit.isPresent,
                        endMargin,
                        centerMiss,
                        flightTicks,
                        delay,
                        tIntercept,
                    )

                    if (best == null || score > best.score) {
                        val pTrail = ArrayList<Vec3>(leadPrefix.size + tIntercept + 1)
                        pTrail.addAll(leadPrefix)
                        for (i in 0..tIntercept) pTrail.add(pearlStates[i].pos)
                        best = InterceptPlan(
                            pearlId = pearlId,
                            weaponSlot = ws,
                            delayTicks = delay,
                            interceptTick = tIntercept,
                            flightTicks = flightTicks,
                            yaw = refined[0],
                            pitch = refined[1],
                            projArrivePos = projArrivePos,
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
        isFireball: Boolean,
        directHit: Boolean,
        endMargin: Double,
        centerMiss: Double,
        flightTicks: Int,
        delay: Int,
        tIntercept: Int,
    ): Double = (if (directHit) 2.6 else 0.6) +
            (if (isFireball) 1.8 else 0.0) +
            endMargin * 2.4 +
            max(0.0, (if (isFireball) 0.55 else 0.25) - centerMiss) * (if (isFireball) 3.5 else 8.5) -
            flightTicks * (if (isFireball) 0.14 else 0.34) -
            delay * 0.42 -
            tIntercept * 0.06

    /**
     * 精确 3×3 牛顿-拉夫逊求解器：`F(yaw, pitch, s) = projCenter(yaw, pitch) - (rayStart + s * seg) = 0`。
     */
    context(nn: NonNullContext)
    private fun refineInterceptAngles(
        isFireball: Boolean,
        origin: Vec3,
        inherited: Vec3,
        spawnOffset: Double,
        flightTicks: Int,
        verticalCenterOffset: Double,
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
            val c0 = simulateProjectileEnd(isFireball, origin, yaw, pitch, inherited, spawnOffset, flightTicks)
                .add(0.0, verticalCenterOffset, 0.0)
            val target = rayStart.add(seg.scale(s))
            val r = c0.subtract(target)
            if (r.lengthSqr() < 1.0E-8) break

            val cYaw = simulateProjectileEnd(isFireball, origin, yaw + h, pitch, inherited, spawnOffset, flightTicks)
                .add(0.0, verticalCenterOffset, 0.0)
            val pStep = if (pitch + h <= 90.0f) h else -h
            val cPitch =
                simulateProjectileEnd(isFireball, origin, yaw, pitch + pStep, inherited, spawnOffset, flightTicks)
                    .add(0.0, verticalCenterOffset, 0.0)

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

            var cNext =
                simulateProjectileEnd(isFireball, origin, nextYaw, nextPitch, inherited, spawnOffset, flightTicks)
                    .add(0.0, verticalCenterOffset, 0.0)
            val newErrSq = cNext.distanceToSqr(rayStart.add(seg.scale(sNext)))
            if (newErrSq > r.lengthSqr() * 1.05 + 1.0E-6) {
                nextYaw = yaw + (dy * 0.5).coerceIn(-6.0, 6.0).toFloat()
                nextPitch = (pitch + (dp * 0.5).coerceIn(-6.0, 6.0)).coerceIn(-90.0, 90.0).toFloat()
                sNext = 0.5 * (s + sNext)
                cNext =
                    simulateProjectileEnd(isFireball, origin, nextYaw, nextPitch, inherited, spawnOffset, flightTicks)
                        .add(0.0, verticalCenterOffset, 0.0)
                if (cNext.distanceToSqr(rayStart.add(seg.scale(sNext))) >= r.lengthSqr()) break
            }
            yaw = nextYaw
            pitch = nextPitch
            s = sNext
        }
        return floatArrayOf(yaw, pitch)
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

    // ─── Physics Helpers ────────────────────────────────────────────────────

    private fun projectileRadiusAtTick(isFireball: Boolean, flightTicks: Int, spawnOffset: Double): Double {
        if (!isFireball) return WIND_SPEED * flightTicks
        val spd = fireballSpeed
        if (fireballPhysics == FireballPhysics.ConstantSpeed) {
            return spawnOffset + spd * flightTicks
        }
        var dist = spawnOffset
        var v = spd
        for (k in 0 until flightTicks) {
            v = (v + FIREBALL_ACCEL) * FIREBALL_INERTIA
            dist += v
        }
        return dist
    }

    context(nn: NonNullContext)
    private fun simulateProjectileEnd(
        isFireball: Boolean,
        origin: Vec3,
        yawDeg: Float,
        pitchDeg: Float,
        inherited: Vec3,
        spawnOffset: Double,
        flightTicks: Int,
    ): Vec3 {
        val dir = dirFromAngles(yawDeg, pitchDeg)
        var pos = if (spawnOffset > 0.0) origin.add(dir.scale(spawnOffset)) else origin
        val initSpeed = if (isFireball) fireballSpeed else WIND_SPEED
        var vel = dir.scale(initSpeed).add(inherited)

        val accelMode = isFireball && fireballPhysics == FireballPhysics.VanillaAccelerating
        for (k in 0 until flightTicks) {
            if (accelMode) {
                val inertia = if (isPosInWater(pos)) FIREBALL_LIQUID_INERTIA else FIREBALL_INERTIA
                val norm = if (vel.lengthSqr() > 1e-8) vel.normalize() else dir
                vel = vel.add(norm.scale(FIREBALL_ACCEL)).scale(inertia)
            }
            pos = pos.add(vel)
        }
        return pos
    }

    context(nn: NonNullContext)
    private fun simulateProjectileClear(
        isFireball: Boolean,
        origin: Vec3,
        yawDeg: Float,
        pitchDeg: Float,
        inherited: Vec3,
        spawnOffset: Double,
        flightTicks: Int,
    ): List<Vec3>? {
        val dir = dirFromAngles(yawDeg, pitchDeg)
        var pos = if (spawnOffset > 0.0) origin.add(dir.scale(spawnOffset)) else origin
        val initSpeed = if (isFireball) fireballSpeed else WIND_SPEED
        var vel = dir.scale(initSpeed).add(inherited)

        val trail = ArrayList<Vec3>(flightTicks + 1)
        trail.add(pos)

        val accelMode = isFireball && fireballPhysics == FireballPhysics.VanillaAccelerating
        for (k in 0 until flightTicks) {
            if (accelMode) {
                val inertia = if (isPosInWater(pos)) FIREBALL_LIQUID_INERTIA else FIREBALL_INERTIA
                val norm = if (vel.lengthSqr() > 1e-8) vel.normalize() else dir
                vel = vel.add(norm.scale(FIREBALL_ACCEL)).scale(inertia)
            }
            val next = pos.add(vel)
            if (clipBlock(pos, next).type != HitResult.Type.MISS) return null

            // 确保拦截弹飞行途中不会提前撞到其他玩家
            val m = computeMargin(k)
            for (other in nn.level.players()) {
                if (other === nn.player || !other.isAlive) continue
                val pb = other.boundingBox.inflate(m)
                if (pb.clip(pos, next).isPresent) return null
            }
            pos = next
            trail.add(pos)
        }
        return trail
    }

    /**
     * 精确 MC 26.4.1 `ThrowableProjectile.tick()` 推进：
     * 重力 `-0.03` → 阻力 `0.99`/`0.8` → 方块裁剪 → 移动 → `age++`。
     */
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
    private fun simulatePearlTrajectory(start: PearlState, maxTicks: Int): List<PearlState> {
        val out = ArrayList<PearlState>(maxTicks + 1)
        out.add(start)
        var pos = start.pos
        var vel = start.vel
        var age = start.age

        for (t in 1..maxTicks) {
            vel = vel.subtract(0.0, PEARL_GRAVITY, 0.0)
            vel = vel.scale(if (isPosInWater(pos)) PEARL_WATER_DRAG else PEARL_AIR_DRAG)
            val next = pos.add(vel)
            val hit = clipBlock(pos, next)
            if (hit.type != HitResult.Type.MISS) {
                out.add(PearlState(hit.location, vel, age + 1))
                break
            }
            pos = next
            age++
            out.add(PearlState(pos, vel, age))
        }
        return out
    }

    private fun isPearlIncoming(states: List<PearlState>, selfPos: Vec3): Boolean {
        val start = states.first().pos
        val end = states.last().pos
        if (end.distanceToSqr(selfPos) <= 10.0 * 10.0) return true
        val toSelf = selfPos.subtract(start)
        val v0 = states.first().vel
        return toSelf.lengthSqr() > 1e-4 && v0.dot(toSelf) > 0.0
    }

    /**
     * 预测本地玩家未来 `0..maxTicks` 的位置、有效位移、着地状态与眼高。
     */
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
            if (!curOnGround) {
                velY = (velY - 0.08) * 0.98
            } else {
                velY = 0.0
            }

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

    internal fun solveShellSegment(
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

    // ─── Helpers ────────────────────────────────────────────────────────────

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

    context(nn: NonNullContext)
    private fun restorePreSwappedSlot() {
        if (preSwappedOldSlot in 0..8 && swapBack) {
            if (nn.player.inventory.selectedSlot != preSwappedOldSlot) {
                nn.player.inventory.selectedSlot = preSwappedOldSlot
                nn.gameMode.ensureHasSentCarriedItem()
            }
            preSwappedOldSlot = -1
        }
    }

    private fun findMatchingWeapon(available: List<WeaponSlot>, wantFireball: Boolean): WeaponSlot? =
        available.firstOrNull { it.isFireball == wantFireball }

    context(nn: NonNullContext)
    private fun locateAvailableWeapons(): List<WeaponSlot> {
        val list = ArrayList<WeaponSlot>(2)
        if (weapon == WeaponMode.Auto || weapon == WeaponMode.Fireball) {
            findItemSlot(Items.FIRE_CHARGE, isFireball = true)?.let(list::add)
        }
        if (weapon == WeaponMode.Auto || weapon == WeaponMode.WindCharge) {
            findItemSlot(Items.WIND_CHARGE, isFireball = false)?.let(list::add)
        }
        return list
    }

    context(nn: NonNullContext)
    private fun findItemSlot(item: Item, isFireball: Boolean): WeaponSlot? {
        if (isItemOnCooldown(item)) return null
        if (nn.player.offhandItem.`is`(item)) {
            return WeaponSlot(isFireball, -1, InteractionHand.OFF_HAND)
        }
        for (i in 0 until 9) {
            if (nn.player.inventory.getItem(i).`is`(item)) {
                return WeaponSlot(isFireball, i, InteractionHand.MAIN_HAND)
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

    private fun resetRuntime(restoreSlotLocally: Boolean) {
        val slotToRestore = if (pendingRestoreSlot != -1) pendingRestoreSlot else preSwappedOldSlot
        val player = mc.player
        if (restoreSlotLocally && swapBack && slotToRestore in 0..8 && player != null &&
            player.inventory.selectedSlot != slotToRestore
        ) {
            player.inventory.selectedSlot = slotToRestore
        }
        activePlan = null
        clearPreAim()
        pendingRestoreSlot = -1
        preSwappedOldSlot = -1
        combatPauseUntilMs = 0L
    }

    private fun clearDebug() {
        debugPearlTrail = emptyList()
        debugProjTrail = emptyList()
        debugInterceptBox = null
        debugUntilMs = 0L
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

    private fun fireballBoxAt(pos: Vec3): AABB = AABB(
        pos.x - FIREBALL_HALF_W, pos.y, pos.z - FIREBALL_HALF_W,
        pos.x + FIREBALL_HALF_W, pos.y + FIREBALL_HEIGHT, pos.z + FIREBALL_HALF_W,
    )

    private fun updateDebug(plan: InterceptPlan) {
        debugPearlTrail = plan.pearlTrail
        debugProjTrail = plan.projTrail
        debugInterceptBox = plan.projArriveBox
        debugUntilMs = System.currentTimeMillis() + 1400L
    }
}
