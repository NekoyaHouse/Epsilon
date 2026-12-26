package com.github.epsilon.modules.impl.combat.pearlcombat

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
import com.github.epsilon.kernel.gameplay.inventory.FindItemResult
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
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
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.PearlNetwork
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.PearlObservation
import net.minecraft.util.Util
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl
import net.minecraft.world.item.Item
import net.minecraft.world.item.Items
import net.minecraft.world.phys.Vec3
import kotlin.math.ceil

object PearlCatch : Module("Pearl Catch", Category.COMBAT) {
    private enum class Mode {
        Free,
        CustomPitch
    }

    private val mode by enumSetting("Mode", Mode.Free)
    private val pitch by doubleSetting("Pitch", -90.0, -90.0..90.0, 0.1, { mode == Mode.CustomPitch })
    private val delay by intSetting("Delay", 50, 0..1000, 1)

    private val timer = TickTimer(TimeUnit.Milliseconds)
    private val flight = PearlFlight()
    private var deferred: DeferredThrow? = null
    private var launch: Launch? = null

    init {
        onEnable {
            PearlNetwork.acquire()
        }

        onDisable {
            PearlNetwork.release()
            deferred = null
            launch = null
        }

        handler<GameLeftEvent> {
            isEnabled = false
        }

        handler<RespawnEvent> {
            isEnabled = false
        }

        safeEventHandler<ClientEntityEvent.Added> { event ->
            val pending = launch ?: return@safeEventHandler
            val pearl = event.entity as? ThrownEnderpearl ?: return@safeEventHandler
            // 只认本轮发出后从自己眼前生成的第一颗。
            if (pending.pearl == null && pearl.owner === player && pending.origin.distanceToSqr(pearl.position()) < 0.25) {
                launch = pending.copy(origin = pearl.position(), pearl = pearl)
            }
        }

        handler<ClientEntityEvent.Removed> {
            if (it.entity === launch?.pearl) isEnabled = false
        }

        safeEventHandler<ClientTickEvent.Pre> {
            val pending = launch ?: return@safeEventHandler
            if (!player.isAlive || timer.tick(pending.delayMs + 1_000L)) {
                isEnabled = false
            }
        }

        safeEventHandler<HandleKeybindsEvent>(EventPriority.HIGH) {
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
                val aim = waiting?.aim ?: Rotation(
                    player.yRot,
                    if (mode == Mode.CustomPitch) pitch.toFloat() else player.xRot
                )
                if (waiting == null) {
                    val ticks = waitForLanding(aim)
                    if (ticks > 0) {
                        deferred = DeferredThrow(aim, player.tickCount + ticks)
                        return@safeEventHandler
                    }
                } else if (!player.onGround() && player.deltaMovement.y < 0.0 && player.tickCount < waiting.untilTick) {
                    return@safeEventHandler
                }
                // 暂缓投掷时沿用落地预判的角度。自定义俯仰角只用于投珠，风弹按实际轨迹瞄准。
                if (mode == Mode.CustomPitch || waiting != null || RotationManager.isActive()) {
                    RotationManager.updateSmoothed(false)
                    RotationManager.setRotations(aim, 360.0, RotationPriority.Highest)
                }
                deferred = null
                val origin = player.eyePosition.subtract(0.0, 0.1f.toDouble(), 0.0)
                launch = Launch(origin, player.tickCount, delay, Util.getMillis())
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
            val start = pearl.position()
            val velocity = PearlNetwork.spawn(pearl.id)?.velocityAt(start, pearl.deltaMovement, pearl.gravity)
                ?: pearl.deltaMovement
            // 等待生成包的时间已包含在出手间隔中，不能再加一次往返延迟。
            val elapsed = PearlNetwork.timing()?.throwInterval(pending.sent) ?: (player.tickCount - pending.tick)
            val timing = InterceptSolver.chaseTiming(pending.origin, start, velocity, pearl.gravity, elapsed)
            val age = timing?.age ?: pearl.tickCount
            val observed = PearlObservation(start, velocity, age, elapsed - age)
            val shot = flight.findShot(
                pearl, observed, player.eyePosition, motion, limit = 60, chase = true
            ) ?: return@safeEventHandler

            RotationManager.updateSmoothed(false)
            RotationManager.setRotations(shot.rotation, 360.0, RotationPriority.Highest)
            if (!shot.canHit(RotationManager.getRotation())) return@safeEventHandler
            throwItem(wind)
            isEnabled = false
        }
    }

    /** 只检查落地前的最后三刻。若下落惯性会让珍珠过早触地，等落地再投。 */
    private fun NonNullContext.waitForLanding(aim: Rotation): Int {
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
                // 风弹至少要等到自己的珍珠生成包返回，联机时这个时间可能超过设置的发射延迟。
                val roundTrip = PearlNetwork.timing()?.roundTripMs ?: 0
                val delayTicks = ceil(maxOf(delay, roundTrip) / tickMs).toInt().coerceAtLeast(1)
                val wait = maxOf(ticks, delayTicks)
                val drop = player.y - box.minY
                val height = player.eyeHeight.toDouble()
                val look = Entity.calculateViewVector(aim.pitch, aim.yaw)
                // 毫秒延迟可能跨过下一刻，避免选中仅有一刻能赶上的贴地交点。
                if (InterceptSolver.canCatchAfterLanding(look, motion, drop, height, wait) &&
                    InterceptSolver.canCatchAfterLanding(look, motion, drop, height, wait + 1)
                ) return 0
                val groundMotion = InterceptSolver.inherited(motion, true)
                return if (InterceptSolver.canCatchAfterLanding(
                        look,
                        groundMotion,
                        0.0,
                        height,
                        delayTicks
                    )
                ) ticks else 0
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
    private data class Launch(
        val origin: Vec3, val tick: Int, val delayMs: Int, val sent: Long, val pearl: ThrownEnderpearl? = null
    )
}
