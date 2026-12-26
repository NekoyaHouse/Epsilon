package com.github.epsilon.modules.impl.combat.pearlcombat

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.ClientEntityEvent
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.HandleKeybindsEvent
import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.events.impl.RespawnEvent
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
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl
import net.minecraft.world.item.Item
import net.minecraft.world.item.Items
import net.minecraft.world.phys.Vec3
import kotlin.math.roundToInt

object PearlCatch : Module("Pearl Catch", Category.COMBAT) {
    private val delay by intSetting("Delay", 50, 0..1000, 1)

    private val timer = TickTimer(TimeUnit.Milliseconds)
    private val flight = PearlFlight()
    private var launch: Launch? = null

    init {
        onDisable {
            launch = null
            flight.clear()
        }

        handler<GameLeftEvent> {
            isEnabled = false
        }

        handler<RespawnEvent> {
            isEnabled = false
        }

        handler<PacketEvent.Receive>(EventPriority.LOWEST) {
            flight.receive(it.packet)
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
            if (event.isCancelled || mc.isPaused || mc.gui.screen() != null || !connection.hasClientLoaded()) return@safeEventHandler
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
                // 默认直接沿相机朝向投掷。有其他模块托管转头时，先把交互方向对准准星。
                if (RotationManager.isActive()) {
                    RotationManager.updateSmoothed(false)
                    RotationManager.setRotations(Rotation(player.yRot, player.xRot), 360.0, RotationPriority.Highest)
                }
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
            val sync = flight.sync(pearl.id)
            // 发射间隔按毫秒计时，弹道模拟使用两次出手之间实际经过的游戏刻。
            val elapsedTicks = player.tickCount - pending.tick
            val lead = InterceptSolver.chaseLead(
                pending.origin, pearl.position(), pearl.deltaMovement, pearl.gravity, elapsedTicks
            ) ?: run {
                // 入水或受到外力后无法按空气阻力回溯，改用当前实体和网络延迟。
                val tickNanos = level.tickRateManager().nanosecondsPerTick().coerceAtLeast(1L)
                val ping = if (mc.hasSingleplayerServer()) 0 else PlayerUtils.getPing(player)
                1 + (ping * 1e6 / tickNanos).roundToInt().coerceIn(0, 12)
            }
            val motion = InterceptSolver.inherited(player.position().subtract(player.oldPosition()), player.onGround())
            val shot = flight.findShot(
                pearl, pearl.position(), player.eyePosition, motion, lead, limit = 60, chase = true
            ) ?: return@safeEventHandler

            RotationManager.updateSmoothed(false)
            RotationManager.setRotations(shot.rotation, 360.0, RotationPriority.Highest)
            if (flight.sync(pearl.id) !== sync || !shot.canHit(RotationManager.getRotation())) return@safeEventHandler
            throwItem(wind)
            isEnabled = false
        }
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

    private data class Launch(val origin: Vec3, val tick: Int, val delayMs: Int, val pearl: ThrownEnderpearl? = null)
}
