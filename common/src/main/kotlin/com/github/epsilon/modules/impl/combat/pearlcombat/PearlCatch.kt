package com.github.epsilon.modules.impl.combat.pearlcombat

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
import com.github.epsilon.kernel.gameplay.inventory.FindItemResult
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.kernel.gameplay.player.PlayerUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.time.TickTimer
import com.github.epsilon.kernel.time.TimeUnit
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.InterceptSolver
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.PearlFlight
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.PearlLatency
import net.minecraft.network.protocol.ping.ClientboundPongResponsePacket
import net.minecraft.network.protocol.ping.ServerboundPingRequestPacket
import net.minecraft.util.Util
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl
import net.minecraft.world.item.Item
import net.minecraft.world.item.Items
import net.minecraft.world.phys.Vec3
import kotlin.math.ceil
import kotlin.math.roundToInt

object PearlCatch : Module("Pearl Catch", Category.COMBAT) {
    private val delay by intSetting("Delay", 50, 0..1000, 1)

    private val timer = TickTimer(TimeUnit.Milliseconds)
    private val flight = PearlFlight()
    private val latency = PearlLatency()
    private var deferred: DeferredThrow? = null
    private var launch: Launch? = null

    init {
        onDisable {
            deferred = null
            launch = null
            flight.clear()
            latency.clear()
        }

        handler<GameLeftEvent> {
            isEnabled = false
        }

        handler<RespawnEvent> {
            isEnabled = false
        }

        handler<PacketEvent.Receive>(EventPriority.LOWEST) {
            when (val packet = it.packet) {
                is ClientboundPongResponsePacket -> latency.receive(packet.time, Util.getMillis())
                else -> flight.receive(packet)
            }
        }

        safeEventHandler<ClientEntityEvent.Added> { event ->
            val pending = launch ?: return@safeEventHandler
            val pearl = event.entity as? ThrownEnderpearl ?: return@safeEventHandler
            // 原版生成包携带投掷者和初始位置。只认本轮发出后从自己眼前生成的第一颗。
            if (pending.pearl == null && pearl.owner === player && pending.origin.distanceToSqr(pearl.position()) < 0.25) {
                launch = pending.copy(origin = pearl.position(), pearl = pearl)
            }
        }

        handler<ClientEntityEvent.Removed> {
            flight.remove(it.entity.id)
            if (it.entity === launch?.pearl) isEnabled = false
        }

        safeEventHandler<ClientTickEvent.Pre> {
            val pending = launch ?: return@safeEventHandler
            if (!player.isAlive || timer.tick(pending.delayMs + 1_000L)) {
                isEnabled = false
            }
        }

        safeEventHandler<HandleKeybindsEvent>(EventPriority.HIGH) { event ->
            if (mc.isPaused || mc.gui.screen() != null || !connection.hasClientLoaded()) return@safeEventHandler

            if (!player.isAlive || player.isSpectator || player.isPassenger || mc.cameraEntity !== player || player.isUsingItem) {
                isEnabled = false
                return@safeEventHandler
            }

            val pending = launch
            if (pending == null) {
                val slot = available(Items.ENDER_PEARL)
                if (slot == null || available(Items.WIND_CHARGE) == null) {
                    isEnabled = false
                    return@safeEventHandler
                }
                val waiting = deferred
                if (waiting == null) {
                    val ticks = waitForLanding()
                    if (ticks > 0) {
                        deferred = DeferredThrow(Rotation(player.yRot, player.xRot), player.tickCount + ticks)
                        return@safeEventHandler
                    }
                } else if (!player.onGround() && player.deltaMovement.y < 0.0 && player.tickCount < waiting.untilTick) {
                    return@safeEventHandler
                }
                // 触地前暂缓投掷时保留开启时的准星方向。延迟仍从实际投珠开始。
                if (waiting != null || RotationManager.isActive()) {
                    RotationManager.updateSmoothed(false)
                    val aim = waiting?.aim ?: Rotation(player.yRot, player.xRot)
                    RotationManager.setRotations(aim, 360.0, RotationPriority.Highest)
                }
                deferred = null
                val now = Util.getMillis()
                if (!mc.hasSingleplayerServer() && latency.request(now)) connection.send(ServerboundPingRequestPacket(now))
                val origin = player.eyePosition.subtract(0.0, 0.1f.toDouble(), 0.0)
                launch = Launch(origin, player.tickCount, delay)
                if (throwItem(slot)) timer.reset() else isEnabled = false
                return@safeEventHandler
            }

            if (!timer.tick(pending.delayMs)) return@safeEventHandler
            val pearl = pending.pearl ?: return@safeEventHandler
            val wind = available(Items.WIND_CHARGE)
            if (wind == null || !pearl.isAlive || pearl.owner !== player || level.getEntity(pearl.id) !== pearl) {
                isEnabled = false
                return@safeEventHandler
            }
            val motion = InterceptSolver.launchMotion(player) ?: return@safeEventHandler
            val sync = flight.sync(pearl.id)
            val tickNanos = level.tickRateManager().nanosecondsPerTick().coerceAtLeast(1L)
            val ping = if (mc.hasSingleplayerServer()) 0L else latency.millis(Util.getMillis(), PlayerUtils.getPing(player))
            val pingTicks = (ping * 1e6 / tickNanos).coerceIn(0.0, 12.0)
            // 客户端间隔和服务端实际出手间隔可能相差一刻。优先按珍珠同步时间定位风弹的首刻。
            val now = System.nanoTime()
            val estimate = if (ping > 0) sync?.estimate(
                pearl.positionCodec.base, pearl.deltaMovement, pearl.gravity, now, tickNanos, pingTicks
            ) else null
            if (ping > 0 && sync != null && estimate == null && now - sync.received < tickNanos) return@safeEventHandler
            val start = estimate?.position ?: pearl.position()
            val elapsed = player.tickCount - pending.tick
            // 首个位置同步可能已包含服务端第一步，此时本地 tickCount 仍为零。
            val timing = InterceptSolver.chaseTiming(pending.origin, start, pearl.deltaMovement, pearl.gravity, elapsed)
            val lead = estimate?.lead ?: timing?.lead ?: (1 + pingTicks.roundToInt())
            val shot = flight.findShot(
                pearl, start, player.eyePosition, motion, lead, limit = 60, chase = true,
                startAge = timing?.age ?: pearl.tickCount
            ) ?: return@safeEventHandler

            RotationManager.updateSmoothed(false)
            RotationManager.setRotations(shot.rotation, 360.0, RotationPriority.Highest)
            if (flight.sync(pearl.id) !== sync || !shot.canHit(RotationManager.getRotation())) return@safeEventHandler
            if (estimate != null && System.nanoTime() - now >= estimate.remainingTicks * tickNanos) return@safeEventHandler
            throwItem(wind)
            isEnabled = false
        }
    }

    /** 只检查落地前的最后三刻。若下落惯性会让珍珠过早触地，等落地再投。 */
    private fun NonNullContext.waitForLanding(): Int {
        var step = player.deltaMovement
        if (player.onGround() || step.y >= 0.0 || player.isFallFlying || player.isInLiquid ||
            player.hasEffect(MobEffects.LEVITATION)
        ) return 0
        val motion = player.position().subtract(player.oldPosition())
        if (motion.y >= 0.0) return 0
        val gravity = if (player.hasEffect(MobEffects.SLOW_FALLING)) minOf(player.gravity, 0.01) else player.gravity
        var box = player.boundingBox
        for (ticks in 1..3) {
            val actual = Entity.collideBoundingBox(player, step, box, level, emptyList())
            box = box.move(actual)
            if (actual.y > step.y) {
                val tickMs = level.tickRateManager().millisecondsPerTick().toDouble().coerceAtLeast(1.0)
                val delayTicks = ceil(delay / tickMs).toInt().coerceAtLeast(1)
                val wait = maxOf(ticks, delayTicks)
                val drop = player.y - box.minY
                val height = player.eyeHeight.toDouble()
                val look = player.lookAngle
                // 延迟到期和首个同步可能相差一刻，避免选中仅有一刻能赶上的贴地交点。
                if (InterceptSolver.canCatchAfterLanding(look, motion, drop, height, wait) &&
                    InterceptSolver.canCatchAfterLanding(look, motion, drop, height, wait + 1)
                ) return 0
                val groundMotion = InterceptSolver.inherited(motion, true)
                return if (InterceptSolver.canCatchAfterLanding(look, groundMotion, 0.0, height, delayTicks)) ticks else 0
            }
            step = Vec3(actual.x, (actual.y - gravity) * 0.98f, actual.z)
        }
        return 0
    }

    private fun NonNullContext.available(item: Item): FindItemResult? {
        val slot = InvUtils.findInHotbar(item)
        return slot.takeIf { it.found() && !player.cooldowns.isOnCooldown(player.inventory.getItem(it.slot)) }
    }

    private fun NonNullContext.throwItem(slot: FindItemResult): Boolean {
        val previous = player.inventory.selectedSlot
        try {
            if (slot.isMainHand()) player.inventory.selectedSlot = slot.slot
            val hand = slot.getHand()
            if (!gameMode.useItem(player, hand).consumesAction()) return false
            SwingMode.Both.interactSwing(hand)
            return true
        } finally {
            if (player.inventory.selectedSlot != previous) {
                player.inventory.selectedSlot = previous
            }
        }
    }

    private data class DeferredThrow(val aim: Rotation, val untilTick: Int)
    private data class Launch(val origin: Vec3, val tick: Int, val delayMs: Int, val pearl: ThrownEnderpearl? = null)
}
