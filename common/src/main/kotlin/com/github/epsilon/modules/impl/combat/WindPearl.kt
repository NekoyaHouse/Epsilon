package com.github.epsilon.modules.impl.combat

import com.github.epsilon.Constants
import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.kernel.gameplay.entity.WindChargePearlPredictor
import com.github.epsilon.kernel.gameplay.entity.WindChargePearlPredictor.FlightClock
import com.github.epsilon.kernel.gameplay.entity.WindChargePearlPredictor.Launch
import com.github.epsilon.kernel.gameplay.entity.WindChargePearlPredictor.PearlState
import com.github.epsilon.kernel.gameplay.entity.WindChargePearlPredictor.Plan
import com.github.epsilon.kernel.gameplay.entity.WindChargePearlPredictor.SearchDiagnostics
import com.github.epsilon.kernel.gameplay.entity.WindPearlWorld
import com.github.epsilon.kernel.gameplay.inventory.FindItemResult
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.network.protocol.game.*
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.AbstractWindCharge
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl
import net.minecraft.world.item.Item
import net.minecraft.world.item.Items
import net.minecraft.world.phys.Vec3
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 一键风弹珍珠。按服务端同步的位置预测，投掷物初速继承量与玩家位置移动分别建模。
 * 先按当前视角预测，收到自己的珍珠出生状态后替换理论轨迹。每刻重新选择风弹时机，
 * 只有当前出手的方案会被执行，急停、转向、起跳或出生包晚到时也不会沿用旧角度。
 */
object WindPearl : Module("Wind Pearl", Category.COMBAT) {

    private val activateKey by keybindSetting("Activate Key", KeybindUtils.NONE)
    private val maxPredictTicks by intSetting("Max Predict Ticks", 80, 10..200, 1)
    private val collisionDistance by intSetting("Collision Distance", 30, 1..150, 1)
    private val switchBack by boolSetting("Switch Back", true)
    private val swingHand by boolSetting("Swing Hand", true)
    private val debug by boolSetting("Debug", false)

    private val movement = WindChargePearlPredictor.Movement()
    private const val MAX_CONSECUTIVE_NO_PLAN_TICKS = 8
    private var keyHeld = false
    private var flight: Flight? = null
    private var nextSequenceId = 1L
    private val pendingWindResults = ArrayList<Flight>()
    private val debugLines = ConcurrentLinkedQueue<String>()
    private val debugWriting = AtomicBoolean(false)

    private class Flight(
        val sequenceId: Long,
        val world: WindPearlWorld,
        val clock: FlightClock,
        val startTick: Int,
        var states: List<PearlState>,
        initialPlan: Plan,
    ) {
        val startNanos = System.nanoTime()
        var lastDebugTick = Int.MIN_VALUE
        var consecutiveNoPlanTicks = 0
        var pearl: ThrownEnderpearl? = null
        var lastSync = states.first().pos
        var windPlan: Plan? = null
        var windThrownAtNanos: Long? = null
        var windEntityId: Int? = null
        val forecastPlans = hashMapOf(initialPlan.throwDelay to initialPlan)

        /** 只消费新到的服务端位置，不使用客户端插值后的位置或实体的本地年龄。 */
        fun pollSyncedTick(): Int? {
            val pos = pearl?.positionCodec?.base ?: return null
            if (pos == lastSync) return null
            lastSync = pos
            return WindChargePearlPredictor.syncedTick(states, pos)
        }
    }

    init {
        onDisable {
            flight = null
            pendingWindResults.clear()
            keyHeld = false
        }
        handler<GameLeftEvent>(alwaysListening = true) { resetTracking() }
        handler<RespawnEvent>(alwaysListening = true) { resetTracking() }

        // 跟踪最终发出的移动包。只有旋转或状态的包会把位移清零，无包则在 tick 结束时清零。
        // 保留最近一次位移，保证疾跑中刚启用模块的第一发也能继承动量。
        handler<PacketEvent.Send>(EventPriority.LOWEST, alwaysListening = true) { event ->
            if (event.isCancelled || !mc.isSameThread) return@handler
            when (val packet = event.packet) {
                is ServerboundUseItemPacket -> if (debug && flight != null) {
                    logDebug(
                        "use_item sequence=${flight?.sequenceId} hand=${packet.hand()} yaw=${packet.yRot()} pitch=${packet.xRot()} inherited=${
                            vec(
                                movement.inherited
                            )
                        }"
                    )
                }

                is ServerboundMovePlayerPacket -> {
                    val pos =
                        if (packet.hasPosition()) Vec3(packet.getX(0.0), packet.getY(0.0), packet.getZ(0.0)) else null
                    movement.move(pos, packet.isOnGround)
                }

                is ServerboundClientTickEndPacket -> movement.endTick()
                is ServerboundAcceptTeleportationPacket -> {
                    recordTeleportResult(packet.x(), packet.y(), packet.z())
                    flight = null
                    movement.reset(Vec3(packet.x(), packet.y(), packet.z()))
                }
            }
        }

        safeEventHandler<PacketEvent.Receive> { event ->
            if (!debug) return@safeEventHandler
            val packet = event.packet as? ClientboundRemoveEntitiesPacket ?: return@safeEventHandler
            val entityIds = packet.entityIds().toIntArray()
            fun wasRemoved(shot: Flight) = shot.pearl?.id?.let { id -> entityIds.any { it == id } } == true
            val shot = flight?.takeIf(::wasRemoved)
                ?: pendingWindResults.firstOrNull(::wasRemoved)
                ?: return@safeEventHandler
            val pearl = shot.pearl ?: return@safeEventHandler
            logDebug(
                "pearl_remove sequence=${shot.sequenceId} id=${pearl.id} afterWind=${shot.windPlan != null} tick=${player.tickCount} pos=${
                    vec(
                        pearl.position()
                    )
                }"
            )
        }

        // ClientPacketListener 在主线程先 recreateFromPacket 再 addEntity。此时还没有插值或本地物理 tick。
        safeEventHandler<ClientEntityEvent.Added> { event ->
            val windCharge = event.entity as? AbstractWindCharge
            if (debug && windCharge?.owner === player && windCharge.level() === level) {
                val shot = pendingWindResults.lastOrNull { it.windEntityId == null && it.windThrownAtNanos != null }
                if (shot != null) shot.windEntityId = windCharge.id
                logDebug(
                    "wind_spawn sequence=${shot?.sequenceId} id=${windCharge.id} tick=${player.tickCount} pos=${
                        vec(
                            windCharge.position()
                        )
                    } velocity=${vec(windCharge.deltaMovement)}"
                )
            }

            val shot = flight ?: return@safeEventHandler
            val pearl = event.entity as? ThrownEnderpearl ?: return@safeEventHandler
            if (shot.pearl != null || pearl.owner !== player || pearl.level() !== level) return@safeEventHandler
            if (pearl.position().distanceToSqr(shot.states.first().pos) > 1.0) return@safeEventHandler
            shot.pearl = pearl
            shot.world.trackPearl(pearl)
            shot.lastSync = pearl.position()
            logDebug(
                "pearl_spawn sequence=${shot.sequenceId} id=${pearl.id} tick=${player.tickCount} pos=${vec(pearl.position())} velocity=${
                    vec(
                        pearl.deltaMovement
                    )
                } ping=${ping()}"
            )
            // 出生速度已经包含继承位移和服务端散布，只替换轨迹，保留原始计时基准。
            shot.states = WindChargePearlPredictor.simulatePearl(
                pearl.position(), pearl.deltaMovement, maxPredictTicks, shot.world
            )
        }

        safeEventHandler<PlayerTickEvent.Pre> {
            expirePendingWindResults()
            if (movement.feet == null) movement.reset(player.position())
            if (player.isPassenger) movement.move(player.position(), player.onGround())
            if (!player.isAlive || !level.tickRateManager().runsNormally() || mc.gui.screen() != null) {
                flight = null
                return@safeEventHandler
            }
            val pressed = KeybindUtils.isPressed(activateKey)
            val shot = flight
            if (shot != null) tickSequence(shot)
            else if (pressed && !keyHeld) beginSequence()
            keyHeld = pressed
        }
    }

    private fun resetTracking() {
        flight = null
        pendingWindResults.clear()
        keyHeld = false
        movement.reset()
    }

    private fun vec(value: Vec3?) = value?.let { "${it.x},${it.y},${it.z}" } ?: "null"

    private fun logDebug(message: String) {
        if (!debug) return
        debugLines.add("${System.currentTimeMillis()} $message")
        flushDebugLines()
    }

    private fun flushDebugLines() {
        if (!debugWriting.compareAndSet(false, true)) return
        Thread({
            try {
                val path = mc.gameDirectory.toPath().resolve("windpearl-debug.log")
                while (true) {
                    val batch = ArrayList<String>()
                    while (true) batch.add(debugLines.poll() ?: break)
                    if (batch.isEmpty()) break
                    Files.write(path, batch.map { "$it\n" }, StandardOpenOption.CREATE, StandardOpenOption.APPEND)
                }
            } catch (e: Exception) {
                Constants.LOGGER.warn("Failed to write WindPearl debug log", e)
            } finally {
                debugWriting.set(false)
                if (debugLines.isNotEmpty()) flushDebugLines()
            }
        }, "WindPearl-Debug").apply { isDaemon = true }.start()
    }

    private fun NonNullContext.ping() = connection.getPlayerInfo(player.uuid)?.latency?.coerceAtLeast(0) ?: 0

    private fun recordTeleportResult(x: Double, y: Double, z: Double) {
        if (pendingWindResults.isEmpty()) return
        val actual = Vec3(x, y, z)
        val matches = pendingWindResults.mapNotNull { shot ->
            val hitTick = shot.windPlan?.interceptTick ?: return@mapNotNull null
            val expected = shot.states.getOrNull(hitTick - 1)?.pos ?: return@mapNotNull null
            Triple(shot, expected, expected.distanceTo(actual))
        }.minByOrNull { it.third } ?: return
        val (shot, expected, error) = matches
        if (error <= 2.0) {
            logDebug(
                "wind_result sequence=${shot.sequenceId} outcome=teleport_near_predicted_hit expected=${
                    vec(
                        expected
                    )
                } actual=${vec(actual)} error=$error elapsedMs=${(System.nanoTime() - (shot.windThrownAtNanos ?: System.nanoTime())) / 1_000_000}"
            )
            pendingWindResults.remove(shot)
        } else if (debug) {
            logDebug(
                "wind_result_check sequence=${shot.sequenceId} outcome=unmatched_server_correction expected=${
                    vec(
                        expected
                    )
                } actual=${vec(actual)} error=$error"
            )
        }
    }

    private fun expirePendingWindResults() {
        val now = System.nanoTime()
        val iterator = pendingWindResults.iterator()
        while (iterator.hasNext()) {
            val shot = iterator.next()
            val thrownAt = shot.windThrownAtNanos ?: continue
            if (now - thrownAt < 10_000_000_000L) continue
            logDebug("wind_result sequence=${shot.sequenceId} outcome=no_matching_teleport_correction pearlAlive=${shot.pearl?.isAlive} windSpawn=${shot.windEntityId != null}")
            iterator.remove()
        }
    }

    private fun NonNullContext.currentLaunch(): Launch {
        val feet = movement.feet ?: player.position()
        // 已上报的位置差最接近服务端下一次更新的位移；没有位移样本时才用本地速度外推。
        // 发射点使用服务端已确认的位置，弹体初速继承仍按实测零值处理。
        return Launch(
            feet.add(0.0, player.eyeHeight.toDouble(), 0.0),
            movement.projectionMovement(player.deltaMovement),
            Vec3.ZERO,
        )
    }

    private fun NonNullContext.beginSequence() {
        val sequenceId = nextSequenceId++
        val pearl = findItem(Items.ENDER_PEARL)
        if (!pearl.found()) {
            logDebug("sequence_rejected sequence=$sequenceId reason=no_ender_pearl")
            return
        }
        if (!findItem(Items.WIND_CHARGE).found()) {
            logDebug("sequence_rejected sequence=$sequenceId reason=no_wind_charge")
            return
        }
        if (player.cooldowns.isOnCooldown(Items.ENDER_PEARL.defaultInstance)) {
            logDebug("sequence_rejected sequence=$sequenceId reason=pearl_cooldown")
            return
        }
        if (player.cooldowns.isOnCooldown(Items.WIND_CHARGE.defaultInstance)) {
            logDebug("sequence_rejected sequence=$sequenceId reason=wind_cooldown")
            return
        }

        val launch = currentLaunch()
        val view = RotationManager.getRotation()
        val world = WindPearlWorld(level, player)
        val clock = FlightClock(level.tickRateManager().millisecondsPerTick().toDouble(), ping())
        val states = WindChargePearlPredictor.simulatePearl(
            launch.pearlOrigin, launch.velocity(view.yaw, view.pitch.coerceIn(-90f, 90f)), maxPredictTicks, world
        )
        val search = SearchDiagnostics()
        val initialPlan = plan(states, world, launch, 0, false, clock.expectedSpawnTick, search)
        if (initialPlan == null) {
            logDebug("sequence_rejected sequence=$sequenceId reason=no_initial_plan ping=${ping()} pos=${vec(player.position())} search=[$search]")
            return
        }
        logDebug(
            "sequence_start sequence=$sequenceId tick=${player.tickCount} ping=${ping()} tickMillis=${
                level.tickRateManager().millisecondsPerTick()
            } pos=${vec(player.position())} eye=${vec(launch.eye)} view=${view.yaw},${view.pitch} pearlVelocity=${
                vec(
                    launch.velocity(
                        view.yaw,
                        view.pitch
                    )
                )
            } projectedMovement=${vec(launch.movement)} localVelocity=${vec(player.deltaMovement)} lastKnownMovement=${
                vec(
                    movement.inherited
                )
            } launchInheritance=${vec(launch.inheritedVelocity)} ground=${player.onGround()} fallFlying=${player.isFallFlying} water=${player.isInWater} plan=$initialPlan search=[$search]"
        )
        if (useItemFrom(pearl)) {
            flight = Flight(sequenceId, world, clock, player.tickCount, states, initialPlan)
            logDebug("pearl_use_sent sequence=$sequenceId tick=${player.tickCount} pos=${vec(player.position())} view=${view.yaw},${view.pitch}")
        } else {
            logDebug("pearl_use_rejected sequence=$sequenceId tick=${player.tickCount}")
        }
    }

    private fun NonNullContext.tickSequence(shot: Flight) {
        val elapsed = (System.nanoTime() - shot.startNanos) / 1_000_000.0
        val age = shot.clock.age(player.tickCount - shot.startTick, elapsed, ping(), shot.pollSyncedTick())
        if (debug && player.tickCount != shot.lastDebugTick) {
            shot.lastDebugTick = player.tickCount
            logDebug(
                "tick sequence=${shot.sequenceId} tick=${player.tickCount} age=$age elapsedMs=${
                    "%.1f".format(
                        elapsed
                    )
                } ping=${ping()} pos=${vec(player.position())} velocity=${vec(player.deltaMovement)} inherited=${
                    vec(
                        movement.inherited
                    )
                } pearlKnown=${shot.pearl != null} synced=${vec(shot.lastSync)}"
            )
        }
        if (shot.pearl?.isAlive == false || age + 2 > minOf(maxPredictTicks, shot.states.lastIndex)) {
            flight = null
            return
        }
        if (age < 1) return

        val launch = currentLaunch()
        val search = SearchDiagnostics()
        shot.forecastPlans.keys.removeIf { it < age }
        val freshPlan =
            plan(shot.states, shot.world, launch, age, shot.pearl != null, shot.clock.expectedSpawnTick, search)
        if (freshPlan != null && freshPlan.throwDelay > age) {
            shot.forecastPlans[freshPlan.throwDelay] = freshPlan
        }
        val cachedPlan = shot.forecastPlans.remove(age)
        val plan = when {
            freshPlan?.throwDelay == age -> freshPlan
            cachedPlan != null -> {
                val cachedVelocity = launch.velocity(cachedPlan.aimYaw, cachedPlan.aimPitch)
                val cachedReach = shot.world.inspectReach(
                    shot.states, age, launch.eye, cachedVelocity, cachedPlan.interceptTick
                )
                if (cachedReach.reached) {
                    logDebug(
                        "forecast_plan_reuse sequence=${shot.sequenceId} age=$age plan=$cachedPlan eye=${vec(launch.eye)} velocity=${
                            vec(
                                cachedVelocity
                            )
                        }"
                    )
                    cachedPlan
                } else {
                    logDebug(
                        "forecast_plan_reject sequence=${shot.sequenceId} age=$age plan=$cachedPlan reason=${cachedReach.failure} tick=${cachedReach.tick} obstruction=${
                            vec(
                                cachedReach.obstruction
                            )
                        }"
                    )
                    null
                }
            }

            else -> null
        }
        if (plan == null && freshPlan != null) {
            shot.consecutiveNoPlanTicks = 0
            if (debug) logDebug("plan_wait sequence=${shot.sequenceId} age=$age next=$freshPlan search=[$search]")
            return
        }
        if (plan == null) {
            shot.consecutiveNoPlanTicks++
            val pendingForecasts = shot.forecastPlans.keys.filter { it > age }.sorted()
            logDebug(
                "no_plan sequence=${shot.sequenceId} age=$age consecutive=${shot.consecutiveNoPlanTicks} forecastPending=$pendingForecasts eye=${
                    vec(
                        launch.eye
                    )
                } projectedMovement=${vec(launch.movement)} localVelocity=${vec(player.deltaMovement)} lastKnownMovement=${
                    vec(
                        movement.inherited
                    )
                } search=[$search]"
            )
            if (pendingForecasts.isEmpty() && shot.consecutiveNoPlanTicks >= MAX_CONSECUTIVE_NO_PLAN_TICKS) {
                logDebug("sequence_abort sequence=${shot.sequenceId} reason=no_reachable_plan age=$age consecutive=${shot.consecutiveNoPlanTicks} pearlKnown=${shot.pearl != null}")
                flight = null
            }
            return
        }
        shot.consecutiveNoPlanTicks = 0
        if (plan.throwDelay != age) return
        val windCharge = findItem(Items.WIND_CHARGE)
        if (!windCharge.found() || player.cooldowns.isOnCooldown(Items.WIND_CHARGE.defaultInstance)) {
            flight = null
            return
        }

        // 同刻可能已有其他模块平滑过旋转，重新应用最高优先级请求并核验实际发包角度。
        RotationManager.updateSmoothed(false)
        RotationManager.setRotations(Rotation(plan.aimYaw, plan.aimPitch), 360.0, RotationPriority.Highest)
        val aim = RotationManager.getRotation()
        val velocity = launch.velocity(aim.yaw, aim.pitch.coerceIn(-90f, 90f))
        val reach = shot.world.inspectReach(shot.states, age, launch.eye, velocity, plan.interceptTick)
        if (!reach.reached) {
            logDebug(
                "preflight_reject sequence=${shot.sequenceId} age=$age plan=$plan aim=${aim.yaw},${aim.pitch} velocity=${
                    vec(
                        velocity
                    )
                } reason=${reach.failure} tick=${reach.tick} obstruction=${vec(reach.obstruction)}"
            )
            return
        }
        logDebug(
            "wind_plan sequence=${shot.sequenceId} age=$age plan=$plan eye=${vec(launch.eye)} projectedMovement=${
                vec(
                    launch.movement
                )
            } localVelocity=${vec(player.deltaMovement)} lastKnownMovement=${vec(movement.inherited)} launchInheritance=${
                vec(
                    launch.inheritedVelocity
                )
            } aim=${aim.yaw},${aim.pitch} velocity=${vec(velocity)} ping=${ping()} search=[$search]"
        )
        if (useItemFrom(windCharge)) {
            shot.windPlan = plan
            shot.windThrownAtNanos = System.nanoTime()
            pendingWindResults.add(shot)
            if (pendingWindResults.size > 16) pendingWindResults.removeAt(0)
            logDebug("wind_use_sent sequence=${shot.sequenceId} tick=${player.tickCount}")
            flight = null
        } else {
            logDebug("wind_use_rejected sequence=${shot.sequenceId} age=$age")
        }
    }

    private fun NonNullContext.plan(
        states: List<PearlState>,
        world: WindPearlWorld,
        now: Launch,
        age: Int,
        knownPearl: Boolean,
        expectedSpawnTick: Int,
        diagnostics: SearchDiagnostics? = null,
    ): Plan? {
        // 未来位移仅用于预测玩家的发射点。普通跳跃按 travelInAir 的顺序预估位移及落地，
        // 风弹初速继承量始终为零，避免未来计划与执行时的速度模型不一致。
        val projected = ArrayList<Launch>()
        projected.add(now)
        var box = player.boundingBox
        var airborne = !player.onGround() && !player.isFallFlying && !player.abilities.flying && !player.isInWater
        var dy = player.deltaMovement.y
        fun launchAt(delay: Int): Launch {
            while (projected.size <= delay - age) {
                val last = projected.last()
                var move = last.movement
                if (airborne) {
                    val step = Vec3(move.x, dy, move.z)
                    move = Entity.collideBoundingBox(player, step, box, level, emptyList())
                    box = box.move(move)
                    val landed = dy < 0.0 && move.y != dy
                    airborne = !landed
                    dy = ((if (move.y == dy) dy else 0.0) - player.gravity) * 0.98f
                }
                projected.add(last.afterPlayerMove(move))
            }
            return projected[delay - age]
        }

        val playerVelocity = player.deltaMovement
        val moving = maxOf(now.movement.horizontalDistance(), playerVelocity.horizontalDistance()) > 0.02 ||
                kotlin.math.abs(playerVelocity.y) > 0.02
        return WindChargePearlPredictor.findBestPlan(
            states, maxOf(1, age), ::launchAt, collisionDistance.toDouble(), knownPearl, expectedSpawnTick, world,
            preflight = age == 0,
            delayPenaltyPerTick = (maxOf(
                now.movement.horizontalDistance(),
                playerVelocity.horizontalDistance()
            ) * 10.0 +
                    kotlin.math.abs(playerVelocity.y) * 5.0).coerceIn(0.0, 5.0),
            preferEarliestLaunch = moving,
            robustnessPenalty = 24.0,
            diagnostics = diagnostics,
        )
    }

    private fun NonNullContext.findItem(item: Item): FindItemResult {
        val hotbar = InvUtils.findInHotbar(item)
        if (hotbar.found()) return hotbar
        return InvUtils.find(item)
    }

    /**
     * 从指定槽位使用物品。快捷栏/副手直接切换选中槽后使用；背包内槽位用容器点击临时换到当前快捷栏槽位，
     * 使用后立即换回（所有包在同一 tick 内按顺序发出）。
     */
    private fun NonNullContext.useItemFrom(result: FindItemResult): Boolean {
        val hand = result.getHand()
        val hotbar = result.slot in 0..8 || result.slot == 40
        val previousSelected = player.inventory.selectedSlot

        if (hotbar) {
            if (result.slot != 40) InvUtils.swap(result.slot, false)
        } else {
            InvUtils.invSwap(result.slot)
        }

        val used = gameMode.useItem(player, hand)

        if (hotbar) {
            if (switchBack && result.slot != 40 && player.inventory.selectedSlot != previousSelected) {
                InvUtils.swap(previousSelected, false)
            }
        } else {
            InvUtils.invSwapBack()
        }

        if (used.consumesAction() && swingHand) {
            SwingMode.of(swingHand).interactSwing(hand)
        }
        return used.consumesAction()
    }
}
