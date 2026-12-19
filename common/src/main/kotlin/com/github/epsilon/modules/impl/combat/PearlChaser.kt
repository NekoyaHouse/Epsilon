package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.ClientEntityEvent
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.events.impl.RespawnEvent
import com.github.epsilon.kernel.client.ChatUtils
import com.github.epsilon.kernel.gameplay.entity.ProjectileEntitySimulator
import com.github.epsilon.kernel.gameplay.entity.ProjectileIntersectionSolver
import com.github.epsilon.kernel.gameplay.player.DamageUtils
import com.github.epsilon.kernel.gameplay.player.PlayerUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.movement.NoSlowdown
import com.github.epsilon.settings.group
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.Random
import java.util.concurrent.CompletableFuture
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 自动追踪敌方抛出的末影珍珠，通过原版物理模拟与退火求解精准跟珠。
 */
object PearlChaser : Module("Pearl Chaser", Category.COMBAT) {

    private val sgGeneral = settingGroup("General")
    private val sgTargeting = settingGroup("Targeting")
    private val sgSolver = settingGroup("Solver")

    // General
    private val debug by boolSetting("Debug", false).group(sgGeneral)
    private val ignoreFriends by boolSetting("Ignore Friends", true).group(sgGeneral)
    private val silentSwap by boolSetting("Silent Swap", true).group(sgGeneral)
    private val swapBackDelay by intSetting("Swap Back Delay", 2, 0..20, 1, { silentSwap }).group(sgGeneral)
    private val noRotation by boolSetting("No Rotation", false).group(sgGeneral)
    private val rotateDelayTicks by intSetting("Rotate Delay Ticks", 2, 0..5, 1, { !noRotation }).group(sgGeneral)
    private val pauseOnLowHealth by boolSetting("Low Health Pause", true).group(sgGeneral)
    private val pauseWhileUsingItem by boolSetting("Using Item Pause", true).group(sgGeneral)

    // Targeting
    private val minFollowDistance by doubleSetting("Min Follow Distance", 3.0, 0.0..8.0, 0.1).group(sgTargeting)
    private val preferLastLandingPearl by boolSetting("Prefer Last Landing Pearl", true).group(sgTargeting)
    private val lastLandingTickMargin by intSetting(
        "Last Landing Tick Margin",
        3,
        0..20,
        1,
        { preferLastLandingPearl },
    ).group(sgTargeting)
    private val switchThreshold by doubleSetting("Switch Threshold", 0.12, 0.0..1.5, 0.01).group(sgTargeting)
    private val retargetInterval by intSetting("Retarget Interval", 2, 1..10, 1).group(sgTargeting)
    private val maxPendingTicks by intSetting("Max Pending Ticks", 20, 5..60, 1).group(sgTargeting)
    private val repredictThreshold by doubleSetting("Repredict Threshold", 0.75, 0.1..3.0, 0.05).group(sgTargeting)

    // Solver
    private val simulationSteps by intSetting("Simulation Steps", 400, 100..1200, 10).group(sgSolver)
    private val maxError by doubleSetting("Max Error", 2.0, 0.25..8.0, 0.05).group(sgSolver)
    private val timeWeight by doubleSetting("Time Weight", 0.012, 0.0..0.08, 0.001).group(sgSolver)
    private val inheritMotionMode by enumSetting(
        "Inherit Motion",
        ProjectileEntitySimulator.MotionInheritance.Full,
    ).group(sgSolver)
    private val avoidEarlyPlayerCollision by boolSetting("Avoid Early Player Collision", true).group(sgSolver)
    private val earlyCollisionTicks by intSetting(
        "Early Collision Ticks",
        4,
        1..10,
        1,
        { avoidEarlyPlayerCollision },
    ).group(sgSolver)
    private val latencyCompensation by boolSetting("Latency Compensation", true).group(sgSolver)
    private val tpsCompensation by doubleSetting(
        "TPS Compensation",
        1.0,
        0.0..2.0,
        0.05,
        { latencyCompensation },
    ).group(sgSolver)

    private var pending = false
    private var pendingTarget: Vec3? = null
    private var pendingOwner: Player? = null
    private var pendingPearl: ThrownEnderpearl? = null
    private var pendingAim: AimResult? = null

    private var targetYaw = 0.0f
    private var targetPitch = 0.0f

    private var throwDelay = 0
    private var returnDelay = 0
    private var oldSlot = -1
    private var pendingTicks = 0
    private var retargetTimer = 0

    private val trackedPearls = HashMap<Int, MutableList<ThrownEnderpearl>>()
    private val pearlPredictionCache = HashMap<Int, PearlPredictionCache>()
    private val unownedPearls = ArrayList<ThrownEnderpearl>()

    private var aimFuture: CompletableFuture<AimResult>? = null
    private var aimRequestId = 0L
    private var activeRequestId = 0L

    private var pendingPearlScore = Double.MAX_VALUE
    private var launchOriginOffset: Vec3 = Vec3.ZERO

    // 在 tick 线程复用模拟器实例，保持虚拟替身缓存有效
    private val simulator by lazy { ProjectileEntitySimulator() }

    override fun getInfo(): String? = pendingOwner?.name?.string

    /**
     * 指示当前是否已锁定跟珠目标并准备投掷，供 KillAura 等战斗模块临时避让。
     */
    fun isPausingCombat(): Boolean = isEnabled && pending && pendingAim != null

    init {
        onDisable { clearAllState() }

        handler<GameLeftEvent> { clearAllState() }

        handler<RespawnEvent> { clearAllState() }

        safeEventHandler<ClientEntityEvent.Added> { event ->
            val pearl = event.entity as? ThrownEnderpearl ?: return@safeEventHandler
            val owner = pearl.owner as? Player
            if (owner == null) {
                // 实体生成包与 owner 元数据可能分包到达，暂存数 tick 待解析
                if (unownedPearls.none { it === pearl }) unownedPearls.add(pearl)
                return@safeEventHandler
            }
            if (shouldIgnoreOwner(owner)) return@safeEventHandler

            trackedPearls.computeIfAbsent(owner.id) { ArrayList() }.add(pearl)
            debugLog("spawn pearl owner=${owner.name.string} pearl=${pearl.id}")

            if (!pending) {
                pending = true
                pendingOwner = owner
                pendingAim = null
                throwDelay = 0
                pendingTicks = 0
                retargetTimer = 0
                refreshBestPearlForOwner(owner, true)
                return@safeEventHandler
            }

            if (pendingOwner != null && pendingOwner!!.id == owner.id) {
                refreshBestPearlForOwner(owner, false)
            }
        }

        safeEventHandler<PlayerTickEvent.Pre>(EventPriority.HIGH) {
            cleanupTrackedPearls()
            resolveUnownedPearls()

            if (returnDelay > 0) {
                returnDelay--
                if (returnDelay == 0 && silentSwap && oldSlot != -1) {
                    player.inventory.selectedSlot = oldSlot
                    gameMode.ensureHasSentCarriedItem()
                    oldSlot = -1
                }
            }

            if (retargetTimer > 0) retargetTimer--

            if (player.cooldowns.isOnCooldown(Items.ENDER_PEARL.defaultInstance)) return@safeEventHandler

            val owner = pendingOwner
            if (pending && owner != null) {
                if (retargetTimer <= 0) {
                    refreshBestPearlForOwner(owner, false)
                    retargetTimer = max(1, retargetInterval)
                }

                if (pendingPearl != null && pendingPearl!!.isRemoved) {
                    refreshBestPearlForOwner(owner, true)
                }

                if (pendingPearl == null) {
                    resetPending()
                    return@safeEventHandler
                }
            }

            val target = pendingTarget
            if (!pending || target == null) return@safeEventHandler

            pendingTicks++
            if (pendingTicks > maxPendingTicks) {
                debugLog("pending timeout")
                resetPending()
                return@safeEventHandler
            }

            val future = aimFuture
            if (future != null && future.isDone && pendingAim == null) {
                val result = try {
                    if (future.isCompletedExceptionally || future.isCancelled) {
                        debugLog("aim future completed exceptionally")
                        resetPending()
                        return@safeEventHandler
                    }
                    future.getNow(AimResult.INVALID)
                } catch (t: Throwable) {
                    debugLog("aim future get failed: ${t.javaClass.simpleName} ${t.message}")
                    resetPending()
                    return@safeEventHandler
                }

                if (!result.valid || result.requestId != activeRequestId) {
                    resetPending()
                    return@safeEventHandler
                }

                val dist = player.eyePosition.distanceTo(target)
                val adaptiveMaxError = maxError + min(10.0, dist * 0.06)

                if (result.errorSq > adaptiveMaxError * adaptiveMaxError) {
                    debugLog("aim rejected error=${result.errorSq}")
                    resetPending()
                    return@safeEventHandler
                }

                pendingAim = result
                targetYaw = result.yaw
                targetPitch = result.pitch
                debugLog("aim locked yaw=$targetYaw pitch=$targetPitch")

                if (noRotation) {
                    debugLog("no-rotation enabled, cancel accurate chase")
                    resetPending()
                    return@safeEventHandler
                }

                applyRotation()
                throwDelay = rotateDelayTicks
                return@safeEventHandler
            }

            val aim = pendingAim ?: return@safeEventHandler

            if (!validatePendingPearl()) {
                return@safeEventHandler
            }

            targetYaw = aim.yaw
            targetPitch = aim.pitch
            applyRotation()

            if (!noRotation && throwDelay > 0) {
                throwDelay--
                return@safeEventHandler
            }

            // 最后一刻再次验证，防止敌人珍珠在本 tick 撞墙、撞人或落点突变
            if (!validatePendingPearl()) {
                return@safeEventHandler
            }

            if (throwPearl()) {
                resetPending()
            }
        }
    }

    private fun clearAllState() {
        resetPending()
        oldSlot = -1
        returnDelay = 0
        trackedPearls.clear()
        pearlPredictionCache.clear()
        unownedPearls.clear()
        aimFuture = null
        aimRequestId = 0L
        activeRequestId = 0L
        pendingPearlScore = Double.MAX_VALUE
        retargetTimer = 0
        launchOriginOffset = Vec3.ZERO
    }

    private fun debugLog(msg: String) {
        if (debug) ChatUtils.sendMessage("[PearlChaser] $msg")
    }

    context(nn: NonNullContext)
    private fun shouldIgnoreOwner(owner: Player): Boolean {
        if (owner === nn.player) return true
        return ignoreFriends && FriendManager.isFriend(owner)
    }

    context(nn: NonNullContext)
    private fun applyRotation() {
        if (noRotation || !pending || pendingAim == null) return
        RotationManager.setRotations(
            Rotation(targetYaw, targetPitch.coerceIn(-90f, 90f)),
            360.0,
            RotationPriority.Highest,
        )
    }

    context(nn: NonNullContext)
    private fun startAimTask() {
        val target = pendingTarget ?: return

        aimRequestId++
        activeRequestId = aimRequestId

        val requestId = activeRequestId
        val captureEyePos = nn.player.eyePosition
        val captureVelocity = nn.player.deltaMovement
        val captureOnGround = nn.player.onGround()
        val capturePearlStack = findPearlStack()

        debugLog("start aim task on tick thread request=$requestId target=$target")

        // 碰撞查询直接读取 ClientLevel 区块状态，在 tick 线程上以固定预算同步求解可避免并发读区块陈旧状态
        try {
            val result = solvePearlAim(
                target,
                captureEyePos,
                captureVelocity,
                captureOnGround,
                capturePearlStack,
            ).withRequestId(requestId)
            debugLog(
                "aim task done request=$requestId valid=${result.valid} " +
                    "ticks=${if (result.valid) result.ticks else -1} " +
                    "error=${if (result.valid) result.errorSq else -1.0}",
            )
            aimFuture = CompletableFuture.completedFuture(result)
        } catch (t: Throwable) {
            debugLog("aim task failed: ${t.javaClass.simpleName} ${t.message}")
            aimFuture = CompletableFuture.completedFuture(AimResult.INVALID)
        }
    }

    private fun cleanupTrackedPearls() {
        val alive = HashSet<Int>()

        trackedPearls.values.forEach { list ->
            list.removeIf { it.isRemoved }
            for (pearl in list) {
                if (!pearl.isRemoved) alive.add(pearl.id)
            }
        }

        trackedPearls.entries.removeIf { it.value.isEmpty() }
        pearlPredictionCache.entries.removeIf { it.key !in alive }
        unownedPearls.removeIf { it.isRemoved || it.tickCount > 10 }
    }

    context(nn: NonNullContext)
    private fun resolveUnownedPearls() {
        if (unownedPearls.isEmpty()) return
        val iterator = unownedPearls.iterator()
        while (iterator.hasNext()) {
            val pearl = iterator.next()
            if (pearl.isRemoved) {
                iterator.remove()
                continue
            }
            val owner = pearl.owner as? Player ?: continue
            if (shouldIgnoreOwner(owner)) {
                iterator.remove()
                continue
            }
            trackedPearls.computeIfAbsent(owner.id) { ArrayList() }.add(pearl)
            iterator.remove()
            if (!pending) {
                pending = true
                pendingOwner = owner
                refreshBestPearlForOwner(owner, true)
            }
        }
    }

    private fun resetPending() {
        pending = false
        pendingTarget = null
        pendingOwner = null
        pendingPearl = null
        pendingAim = null
        targetYaw = 0.0f
        targetPitch = 0.0f
        throwDelay = 0
        pendingTicks = 0
        retargetTimer = 0
        aimFuture = null
        pendingPearlScore = Double.MAX_VALUE
    }

    context(nn: NonNullContext)
    private fun refreshBestPearlForOwner(owner: Player, force: Boolean) {
        val best = getBestPearlChoice(owner)
        val bestPrediction = best.prediction
        val bestLanding = bestPrediction?.landing
        val bestPearl = best.pearl
        if (!best.valid || bestLanding == null || bestPearl == null) return

        val changedPearl = pendingPearl !== bestPearl
        val changedLanding = pendingTarget == null || pendingTarget!!.distanceToSqr(bestLanding) > 0.25
        val scoreImprovedEnough = best.score + switchThreshold < pendingPearlScore

        val shouldSwitch = force ||
            pendingPearl == null ||
            pendingTarget == null ||
            (changedPearl && scoreImprovedEnough) ||
            (!changedPearl && changedLanding)

        if (!shouldSwitch) return

        pendingOwner = owner
        pendingPearl = bestPearl
        pendingTarget = bestLanding
        pendingPearlScore = best.score

        debugLog("best pearl=${bestPearl.id} score=${best.score} landing=$bestLanding")

        pendingAim = null
        throwDelay = 0
        pendingTicks = 0

        startAimTask()
    }

    context(nn: NonNullContext)
    private fun getBestPearlChoice(owner: Player): PearlChoice {
        val pearls = trackedPearls[owner.id]
        if (pearls.isNullOrEmpty()) return PearlChoice.INVALID

        val myEye = nn.player.eyePosition

        var best = PearlChoice.INVALID
        var bestScore = Double.MAX_VALUE
        var bestLandingTicks = -1

        for (pearl in pearls) {
            if (pearl.isRemoved) continue

            val prediction = predictPearl(pearl)
            val landing = prediction.landing
            if (!prediction.valid || landing == null) continue

            if (prediction.hitSelf) {
                debugLog("skip pearl because it hits self pearl=${pearl.id}")
                continue
            }

            val selfDistSq = nn.player.position().distanceToSqr(landing)
            if (selfDistSq < minFollowDistance * minFollowDistance) {
                debugLog("skip pearl because landing too close dist=${sqrt(selfDistSq)}")
                continue
            }

            val dist = myEye.distanceTo(landing)
            val estimatedMyTicks = estimateTravelTicks(dist)
            val interceptGap = max(0.0, estimatedMyTicks - prediction.ticks)

            var score = 0.0
            score += interceptGap * 1.8
            score += prediction.ticks * 0.10
            score += dist * 0.015
            score -= pearl.tickCount * 0.020

            if (preferLastLandingPearl) {
                val margin = lastLandingTickMargin

                if (!best.valid) {
                    best = PearlChoice(pearl, prediction, score, true)
                    bestScore = score
                    bestLandingTicks = prediction.ticks
                    continue
                }

                // 明显比当前最佳目标更晚落地时优先追这颗
                if (prediction.ticks > bestLandingTicks + margin) {
                    best = PearlChoice(pearl, prediction, score, true)
                    bestScore = score
                    bestLandingTicks = prediction.ticks
                    continue
                }

                // 落地时间相近时按常规评分择优
                if (abs(prediction.ticks - bestLandingTicks) <= margin && score < bestScore) {
                    best = PearlChoice(pearl, prediction, score, true)
                    bestScore = score
                    bestLandingTicks = prediction.ticks
                }
            } else if (score < bestScore) {
                bestScore = score
                bestLandingTicks = prediction.ticks
                best = PearlChoice(pearl, prediction, score, true)
            }
        }

        if (best.valid && best.pearl != null && best.prediction != null) {
            debugLog(
                "best pearl choice id=${best.pearl.id} landing=${best.prediction.landing} " +
                    "ticks=${best.prediction.ticks} score=${best.score} preferLast=$preferLastLandingPearl",
            )
        }

        return best
    }

    context(nn: NonNullContext)
    private fun validatePendingPearl(): Boolean {
        val pearl = pendingPearl
        if (pearl == null || pearl.isRemoved) return false

        val prediction = predictPearl(pearl)
        val landing = prediction.landing
        if (!prediction.valid || landing == null) return false

        if (prediction.hitSelf) {
            debugLog("pending pearl hits self, cancel")
            resetPending()
            return false
        }

        val selfDist = nn.player.position().distanceTo(landing)
        if (selfDist < minFollowDistance) {
            debugLog("pending landing too close, cancel dist=$selfDist")
            resetPending()
            return false
        }

        val target = pendingTarget
        if (target != null) {
            val changedSq = target.distanceToSqr(landing)
            if (changedSq > repredictThreshold * repredictThreshold) {
                debugLog("pending landing changed, retarget old=$target new=$landing")

                pendingTarget = landing
                pendingAim = null
                throwDelay = 0
                pendingTicks = 0

                startAimTask()
                return false
            }
        }

        return true
    }

    private fun estimateTravelTicks(dist: Double): Double = max(1.0, dist / 1.35)

    context(nn: NonNullContext)
    private fun throwPearl(): Boolean {
        val pearlSlot = findPearlSlot()
        if (pearlSlot == -1) return false

        if (pauseOnLowHealth) {
            val pearlDamage = DamageUtils.enderPearlDamage(nn.player)
            val effectiveHealth = nn.player.health + nn.player.absorptionAmount
            if (pearlDamage >= effectiveHealth) {
                debugLog("skip throw: pearlDamage=$pearlDamage effectiveHealth=$effectiveHealth")
                return false
            }
        }

        if (pauseWhileUsingItem && (nn.player.isUsingItem || NoSlowdown.isWorking())) return false
        if (nn.player.cooldowns.isOnCooldown(Items.ENDER_PEARL.defaultInstance)) return false

        debugLog("throw pearl slot=$pearlSlot")

        val currentSlot = nn.player.inventory.selectedSlot
        oldSlot = if (silentSwap) currentSlot else -1

        nn.player.inventory.selectedSlot = pearlSlot
        nn.gameMode.ensureHasSentCarriedItem()

        val result = nn.gameMode.useItem(nn.player, InteractionHand.MAIN_HAND)
        if (result.consumesAction()) {
            SwingMode.Client.interactSwing(InteractionHand.MAIN_HAND)
        }

        if (silentSwap) {
            returnDelay = swapBackDelay
            if (returnDelay == 0 && oldSlot != -1) {
                nn.player.inventory.selectedSlot = oldSlot
                nn.gameMode.ensureHasSentCarriedItem()
                oldSlot = -1
            }
        }

        return true
    }

    context(nn: NonNullContext)
    private fun findPearlSlot(): Int {
        for (i in 0 until 9) {
            val stack = nn.player.inventory.getItem(i)
            if (stack.`is`(Items.ENDER_PEARL)) return i
        }
        return -1
    }

    context(nn: NonNullContext)
    private fun findPearlStack(): ItemStack {
        for (i in 0 until 9) {
            val stack = nn.player.inventory.getItem(i)
            if (stack.`is`(Items.ENDER_PEARL)) return stack
        }
        return ItemStack.EMPTY
    }

    context(nn: NonNullContext)
    private fun predictPearl(pearl: ThrownEnderpearl): PearlPrediction {
        val cache = pearlPredictionCache[pearl.id]

        val pos = pearl.position()
        val vel = pearl.deltaMovement
        val age = pearl.tickCount

        if (cache != null &&
            cache.age == age &&
            cache.pos.distanceToSqr(pos) < 0.0001 &&
            cache.vel.distanceToSqr(vel) < 0.0001
        ) {
            return cache.prediction
        }

        simulator.collideWithEntities = true
        if (!simulator.set(pearl)) return PearlPrediction.INVALID

        var lastHit: Vec3? = null

        for (i in 0 until simulationSteps) {
            val step = simulator.tick()

            if (step.hitResults.isNotEmpty()) {
                for (hit in step.hitResults) {
                    if (hit is EntityHitResult && hit.entity === nn.player) {
                        val prediction = PearlPrediction(pearl, hit.location, i + 1, valid = true, hitSelf = true)
                        pearlPredictionCache[pearl.id] = PearlPredictionCache(pos, vel, age, prediction)
                        debugLog("enemy pearl hits self pearl=${pearl.id}")
                        return prediction
                    }
                }

                lastHit = step.hitResults[step.hitResults.lastIndex].location
            }

            if (step.shouldStop) {
                val hitLoc = lastHit ?: return PearlPrediction.INVALID
                val prediction = PearlPrediction(pearl, hitLoc, i + 1, valid = true, hitSelf = false)
                pearlPredictionCache[pearl.id] = PearlPredictionCache(pos, vel, age, prediction)
                return prediction
            }
        }

        return PearlPrediction.INVALID
    }

    context(nn: NonNullContext)
    private fun solvePearlAim(
        target: Vec3,
        currentEye: Vec3,
        playerVel: Vec3,
        onGround: Boolean,
        pearl: ItemStack,
    ): AimResult {
        if (pearl.isEmpty) return AimResult.INVALID

        // 服务端在交互包到达后才生成珍珠，按半个 RTT 与实际 tickrate 估算发射起点前移量
        var leadTicks = 0.0
        if (latencyCompensation) {
            val pingMs = max(0, PlayerUtils.getPing(nn.player))
            val tps = max(1.0, nn.level.tickRateManager().tickrate().toDouble())
            leadTicks = min(4.0, pingMs * 0.0005 * tps) * tpsCompensation
        }
        val rotationTicks = if (noRotation) 0 else rotateDelayTicks
        leadTicks += rotationTicks

        launchOriginOffset = playerVel.scale(leadTicks)
        val launchEye = currentEye.add(launchOriginOffset)

        val dist = launchEye.distanceTo(target)
        if (!dist.isFinite() || dist < 0.01) {
            launchOriginOffset = Vec3.ZERO
            return AimResult.INVALID
        }

        val baseYaw = Math.toDegrees(atan2(-(target.x - launchEye.x), target.z - launchEye.z)).toFloat()
        val toTarget = target.subtract(launchEye).normalize()

        val low = solveLowArc(pearl, target, dist, baseYaw, toTarget)
        val high = solveHighArc(pearl, target, dist, baseYaw, toTarget)
        var best = chooseAim(low, high)
        launchOriginOffset = Vec3.ZERO

        if (!best.valid) {
            val analytical = ProjectileIntersectionSolver.solvePreciseAimAtEntity(
                launchEye,
                ProjectileIntersectionSolver.ENDER_PEARL,
                playerVel,
                onGround,
                target,
                Vec3.ZERO,
                true,
                simulationSteps.toDouble(),
            ) ?: return AimResult.INVALID

            val analyticalVelocity = ProjectileIntersectionSolver.launchVelocity(
                analytical.angle.yaw,
                analytical.angle.pitch,
                ProjectileIntersectionSolver.ENDER_PEARL,
                playerVel,
                onGround,
            )
            if (!isReferencePathClear(launchEye, analyticalVelocity, analytical.hitTime)) {
                return AimResult.INVALID
            }
            val errSq = analytical.missDist * analytical.missDist
            best = AimResult(
                yaw = analytical.angle.yaw,
                pitch = analytical.angle.pitch,
                landing = analytical.hitPos,
                errorSq = errSq,
                ticks = max(1, ceil(analytical.hitTime).toInt()),
                score = errSq,
                valid = true,
            )
        }

        val limit = maxError + min(10.0, dist * 0.06)
        val result = if (best.errorSq <= limit * limit) best else AimResult.INVALID
        launchOriginOffset = Vec3.ZERO
        return result
    }

    private fun chooseAim(a: AimResult, b: AimResult): AimResult {
        if (!a.valid) return b
        if (!b.valid) return a
        return if (isBetter(a, b.errorSq, b.ticks, b.score)) b else a
    }

    context(nn: NonNullContext)
    private fun isReferencePathClear(origin: Vec3, velocity: Vec3, hitTime: Double): Boolean {
        if (hitTime <= 0.0) return false

        var previous = origin
        val validationEnd = max(0.0, hitTime - 0.25)
        var time = 0.0
        while (time < validationEnd - 1.0E-9) {
            val nextTime = min(time + 0.25, validationEnd)
            val next = ProjectileIntersectionSolver.positionAtTime(
                origin,
                velocity,
                ProjectileIntersectionSolver.ENDER_PEARL,
                nextTime,
            )
            val hit = nn.level.clip(
                ClipContext(
                    previous,
                    next,
                    ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE,
                    nn.player,
                ),
            )
            if (hit.type != HitResult.Type.MISS) return false
            previous = next
            time = nextTime
        }
        return true
    }

    context(nn: NonNullContext)
    private fun solveLowArc(
        pearl: ItemStack,
        target: Vec3,
        dist: Double,
        baseYaw: Float,
        toTargetNorm: Vec3,
    ): AimResult {
        val yawRange = when {
            dist > 80 -> 32f
            dist > 48 -> 22f
            dist > 24 -> 14f
            else -> 8f
        }
        val pitchMin = when {
            dist > 60 -> -58f
            dist > 40 -> -46f
            dist > 24 -> -32f
            else -> -22f
        }
        val pitchMax = when {
            dist > 60 -> 32f
            dist > 40 -> 28f
            dist > 24 -> 24f
            else -> 20f
        }
        return annealArc(pearl, target, dist, baseYaw, toTargetNorm, yawRange, pitchMin, pitchMax, lowArc = true)
    }

    context(nn: NonNullContext)
    private fun solveHighArc(
        pearl: ItemStack,
        target: Vec3,
        dist: Double,
        baseYaw: Float,
        toTargetNorm: Vec3,
    ): AimResult {
        val yawRange = when {
            dist > 80 -> 34f
            dist > 48 -> 24f
            dist > 24 -> 16f
            else -> 10f
        }
        val pitchMin = if (dist > 64) 30f else 24f
        val pitchMax = when {
            dist > 64 -> 76f
            dist > 36 -> 70f
            else -> 62f
        }
        return annealArc(pearl, target, dist, baseYaw, toTargetNorm, yawRange, pitchMin, pitchMax, lowArc = false)
    }

    /**
     * 固定预算（112 步）模拟退火求解 yaw/pitch，以原版物理碰撞回放结果作为目标函数。
     */
    context(nn: NonNullContext)
    private fun annealArc(
        pearl: ItemStack,
        target: Vec3,
        dist: Double,
        baseYaw: Float,
        toTargetNorm: Vec3,
        yawRange: Float,
        pitchMin: Float,
        pitchMax: Float,
        lowArc: Boolean,
    ): AimResult {
        val random = Random(
            java.lang.Double.doubleToLongBits(target.x * 31.0 + target.z) xor (if (lowArc) 0x51EDL else 0xA11CL),
        )
        var yaw = baseYaw
        var pitch = if (lowArc) {
            Math.toDegrees(atan2(-(target.y - eyeY()), max(1.0, dist))).toFloat().coerceIn(pitchMin, pitchMax)
        } else {
            pitchMin
        }

        var best = AimResult.INVALID
        var currentScore = Double.POSITIVE_INFINITY

        val seedTicks = (dist / 1.22).roundToInt().coerceIn(1, simulationSteps - 1)
        val seed = ProjectileIntersectionSolver.solveAngleToPosition(
            nn.player.eyePosition.add(launchOriginOffset),
            target,
            ProjectileIntersectionSolver.ENDER_PEARL,
            seedTicks,
        )
        if (seed != null) {
            yaw = seed.yaw.coerceIn(baseYaw - yawRange, baseYaw + yawRange)
            pitch = seed.pitch.coerceIn(pitchMin, pitchMax)
        }

        val predictedEyeY = eyeY()
        val dotLimit = if (lowArc) 0.12 else 0.04

        for (i in 0 until 112) {
            val progress = i / 111.0
            val stepYaw = max(0.18, yawRange * (1.0 - progress) * 0.32).toFloat()
            val stepPitch = max(0.12, (pitchMax - pitchMin) * (1.0 - progress) * 0.22).toFloat()
            val cy = (yaw + random.nextGaussian() * stepYaw).toFloat().coerceIn(baseYaw - yawRange, baseYaw + yawRange)
            val cp = (pitch + random.nextGaussian() * stepPitch).toFloat().coerceIn(pitchMin, pitchMax)

            if (getDirection(cy, cp).dot(toTargetNorm) < dotLimit) continue

            val sim = simulateMyPearlLanding(pearl, cy, cp, collideEntities = true)
            val landing = sim.landing
            if (!sim.valid || landing == null) continue

            val err = landing.distanceToSqr(target)
            val penalty = getEarlyCollisionPenalty(pearl, cy, cp, dist, lowArc)
            val score = if (lowArc) {
                scoreLowArc(err, sim.ticks, cp, sim.maxY, predictedEyeY, target.y, dist, penalty)
            } else {
                scoreHighArc(err, sim.ticks, cp, sim.maxY, predictedEyeY, target.y, dist, penalty)
            }

            if (isBetter(best, err, sim.ticks, score)) {
                best = AimResult(yaw = cy, pitch = cp, landing = landing, errorSq = err, ticks = sim.ticks, score = score, valid = true)
            }

            val temperature = max(0.002, 0.35 * (1.0 - progress))
            if (score < currentScore || random.nextDouble() < exp((currentScore - score) / temperature)) {
                yaw = cy
                pitch = cp
                currentScore = score
            }
        }

        return best
    }

    context(nn: NonNullContext)
    private fun getEarlyCollisionPenalty(
        pearl: ItemStack,
        yaw: Float,
        pitch: Float,
        dist: Double,
        lowArc: Boolean,
    ): Double {
        if (!avoidEarlyPlayerCollision) return 0.0
        if (!hitsPlayerEarly(pearl, yaw, pitch, earlyCollisionTicks)) return 0.0

        return if (lowArc) {
            if (dist > 30) 16.0 else 80.0
        } else {
            if (dist > 30) 24.0 else 120.0
        }
    }

    private fun scoreLowArc(
        errSq: Double,
        ticks: Int,
        pitch: Float,
        maxY: Double,
        eyeY: Double,
        targetY: Double,
        dist: Double,
        earlyPenalty: Double,
    ): Double {
        var score = errSq
        score += ticks * timeWeight
        if (pitch > 8f) score += (pitch - 8f) * 0.010
        if (pitch > 16f) score += (pitch - 16f) * 0.020
        if (pitch > 24f) score += (pitch - 24f) * 0.050
        if (pitch < -8f) score += (-pitch - 8f) * 0.012
        if (pitch < -20f) score += (-pitch - 20f) * 0.025
        if (pitch < -35f) score += (-pitch - 35f) * 0.040
        val rise = max(0.0, maxY - max(eyeY, targetY))
        score += rise * 0.010
        if (dist < 20 && pitch > 12f) score += (pitch - 12f) * 0.020
        if (dist < 12 && pitch > 6f) score += (pitch - 6f) * 0.030
        score += earlyPenalty
        return score
    }

    private fun scoreHighArc(
        errSq: Double,
        ticks: Int,
        pitch: Float,
        maxY: Double,
        eyeY: Double,
        targetY: Double,
        dist: Double,
        earlyPenalty: Double,
    ): Double {
        var score = errSq
        score += ticks * (timeWeight + 0.010)
        score += 0.35
        score += max(0f, pitch - 24f) * 0.050
        score += max(0f, pitch - 38f) * 0.080
        score += max(0f, pitch - 50f) * 0.120
        val rise = max(0.0, maxY - max(eyeY, targetY))
        score += rise * 0.018
        if (dist < 28) score += 0.25
        if (dist < 18) score += 0.45
        score += earlyPenalty
        return score
    }

    private fun isBetter(current: AimResult, errSq: Double, ticks: Int, score: Double): Boolean {
        if (!current.valid) return true
        if (errSq + 0.015 < current.errorSq) return true
        if (abs(errSq - current.errorSq) <= 0.015 && score + 0.010 < current.score) return true
        return abs(score - current.score) <= 0.010 && ticks < current.ticks
    }

    context(nn: NonNullContext)
    private fun eyeY(): Double {
        val delayTicks = if (noRotation) 0 else rotateDelayTicks
        val yVel = if (nn.player.onGround()) 0.0 else nn.player.deltaMovement.y
        return nn.player.eyePosition.y + yVel * delayTicks
    }

    private fun getDirection(yaw: Float, pitch: Float): Vec3 {
        val yawRad = Math.toRadians(yaw.toDouble())
        val pitchRad = Math.toRadians(pitch.toDouble())
        val x = -sin(yawRad) * cos(pitchRad)
        val y = -sin(pitchRad)
        val z = cos(yawRad) * cos(pitchRad)
        return Vec3(x, y, z).normalize()
    }

    context(nn: NonNullContext)
    private fun hitsPlayerEarly(pearl: ItemStack, yaw: Float, pitch: Float, earlyTicks: Int): Boolean {
        if (pearl.isEmpty) return false

        simulator.collideWithEntities = true
        if (!simulator.setWithRotation(nn.player, pearl, yaw, pitch, 0.0, inheritMotionMode, 1.0f)) {
            return false
        }
        if (launchOriginOffset != Vec3.ZERO) simulator.offsetOrigin(launchOriginOffset)

        for (i in 0 until earlyTicks) {
            val step = simulator.tick()

            if (step.hitResults.isNotEmpty()) {
                for (hit in step.hitResults) {
                    if (hit is EntityHitResult && hit.entity is Player && hit.entity !== nn.player) {
                        return true
                    }
                }
            }

            if (step.shouldStop) break
        }

        return false
    }

    context(nn: NonNullContext)
    private fun simulateMyPearlLanding(
        pearl: ItemStack,
        yaw: Float,
        pitch: Float,
        collideEntities: Boolean,
    ): SimResult {
        if (pearl.isEmpty) return SimResult.INVALID

        simulator.collideWithEntities = collideEntities
        if (!simulator.setWithRotation(nn.player, pearl, yaw, pitch, 0.0, inheritMotionMode, 1.0f)) {
            return SimResult.INVALID
        }
        if (launchOriginOffset != Vec3.ZERO) simulator.offsetOrigin(launchOriginOffset)

        var lastHit: Vec3? = null
        var maxY = simulator.curPos.y

        for (i in 0 until simulationSteps) {
            val step = simulator.tick()
            maxY = max(maxY, simulator.curPos.y)

            if (step.hitResults.isNotEmpty()) {
                lastHit = step.hitResults[step.hitResults.lastIndex].location
            }

            if (step.shouldStop) {
                val landing = lastHit ?: return SimResult.INVALID
                return SimResult(landing, i + 1, maxY, true)
            }
        }

        return SimResult.INVALID
    }

    private data class PearlPredictionCache(
        val pos: Vec3,
        val vel: Vec3,
        val age: Int,
        val prediction: PearlPrediction,
    )

    private data class PearlPrediction(
        val pearl: ThrownEnderpearl?,
        val landing: Vec3?,
        val ticks: Int,
        val valid: Boolean,
        val hitSelf: Boolean = false,
    ) {
        companion object {
            val INVALID = PearlPrediction(null, null, Int.MAX_VALUE, valid = false, hitSelf = false)
        }
    }

    private data class PearlChoice(
        val pearl: ThrownEnderpearl?,
        val prediction: PearlPrediction?,
        val score: Double,
        val valid: Boolean,
    ) {
        companion object {
            val INVALID = PearlChoice(null, null, Double.MAX_VALUE, false)
        }
    }

    private data class SimResult(
        val landing: Vec3?,
        val ticks: Int,
        val maxY: Double,
        val valid: Boolean,
    ) {
        companion object {
            val INVALID = SimResult(null, Int.MAX_VALUE, 0.0, false)
        }
    }

    private data class AimResult(
        val requestId: Long = -1L,
        val yaw: Float,
        val pitch: Float,
        val landing: Vec3?,
        val errorSq: Double,
        val ticks: Int,
        val score: Double,
        val valid: Boolean,
    ) {
        fun withRequestId(id: Long): AimResult = copy(requestId = id)

        companion object {
            val INVALID = AimResult(
                requestId = -1L,
                yaw = 0f,
                pitch = 0f,
                landing = null,
                errorSq = Double.MAX_VALUE,
                ticks = Int.MAX_VALUE,
                score = Double.MAX_VALUE,
                valid = false,
            )
        }
    }
}
