package com.github.epsilon.modules.impl.combat.pearlcombat

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.ClientEntityEvent
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.events.impl.RespawnEvent
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.kernel.gameplay.player.PlayerUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.InterceptSolver
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.PearlFlight
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.PearlNetwork
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.observePearl
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl
import net.minecraft.world.item.Items
import net.minecraft.world.phys.Vec3
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

object PearlGuard : Module("Pearl Guard", Category.COMBAT) {
    private val pauseOnScreen by boolSetting("Pause On Screen", false)
    private val pauseOnEat by boolSetting("Pause On Eat", false)
    private val swingHand by boolSetting("Swing Hand", true)
    private val detectRange by doubleSetting("Detect Range", 32.0, 6.0..64.0, 1.0)
    private val interceptRange by doubleSetting("Intercept Range", 22.0, 3.0..42.0, 1.0)
    private val ignoreFriends by boolSetting("Ignore Friends", true)

    private const val MAX_FLIGHT_TICKS = 32

    private val flight = PearlFlight()
    private val fired = mutableSetOf<Int>()
    private var retry: CompletableFuture<Void>? = null

    init {
        onEnable { PearlNetwork.acquire() }
        onDisable {
            PearlNetwork.release()
            clearState()
        }

        handler<GameLeftEvent> {
            clearState()
        }

        handler<RespawnEvent> {
            clearState()
        }

        handler<ClientEntityEvent.Removed> {
            fired.remove(it.entity.id)
        }

        // 原版逐帧处理实体同步，等到下一次客户端 tick 可能已经错过第一条可拦截的线段。
        handler<PacketEvent.Receive>(EventPriority.LOWEST) { event ->
            val packet = event.packet as? ClientboundSetEntityMotionPacket ?: return@handler
            if (event.isCancelled || PearlNetwork.spawn(packet.id) == null) return@handler
            mc.schedule {
                if (isEnabled) runSafe { intercept() }
            }
        }

        safeEventHandler<ClientTickEvent.Pre>(EventPriority.LOWEST) {
            intercept()
        }
    }

    private fun retryAfter(delay: Long) {
        if (retry != null) return
        // 只推迟重新求解的时机。眼位、惯性、冷却和目标均在主线程重新读取。
        retry = CompletableFuture.runAsync({
            retry = null
            if (isEnabled) runSafe { intercept() }
        }, CompletableFuture.delayedExecutor(delay, TimeUnit.MILLISECONDS, mc))
    }

    private fun NonNullContext.intercept() {
        if (mc.isPaused || mc.level !== level || !player.isAlive || player.isSpectator) return
        if (pauseOnScreen && mc.gui.screen() != null) return
        if (pauseOnEat && PlayerUtils.isEating()) return

        val slot = InvUtils.findInHotbar(Items.WIND_CHARGE)
        if (!slot.found()) return
        if (player.cooldowns.isOnCooldown(player.inventory.getItem(slot.slot))) return
        val inherited = InterceptSolver.launchMotion(player) ?: return
        val plan = findPlan(player.eyePosition, inherited) ?: return

        RotationManager.updateSmoothed(false)
        RotationManager.setRotations(plan.shot.rotation, 360.0, RotationPriority.Highest)

        if (!plan.shot.canHit(RotationManager.getRotation())) return
        // 首次转头或卡帧可能跨过服务器收包时刻。失效的解留到下一次重新计算。
        val now = PearlNetwork.pearlTiming()
        val spawn = PearlNetwork.spawn(plan.pearl.id)
        if (spawn != null && now.remainingTicks(spawn, plan.age, plan.pearl.gravity) != plan.remaining) {
            retryAfter(1)
            return
        }
        if (spawn?.motion != null) {
            val delay = now.retryDelay(spawn.motion.received)
            if (delay > 0) {
                retryAfter(delay)
                return
            }
        }
        val previous = player.inventory.selectedSlot
        try {
            val stack = player.inventory.getItem(slot.slot)
            if (stack.item !== Items.WIND_CHARGE || player.cooldowns.isOnCooldown(stack)) return
            if (slot.isMainHand()) player.inventory.selectedSlot = slot.slot
            val hand = slot.getHand()
            if (gameMode.useItem(player, hand).consumesAction()) {
                fired.add(plan.pearl.id)
                SwingMode.of(swingHand).interactSwing(hand)
            }
        } finally {
            if (player.inventory.selectedSlot != previous) {
                player.inventory.selectedSlot = previous
            }
        }
    }

    private fun NonNullContext.findPlan(eye: Vec3, inherited: Vec3): Plan? {
        val pearls = level.getEntitiesOfClass(ThrownEnderpearl::class.java, player.boundingBox.inflate(detectRange))
        if (pearls.isEmpty()) return null
        val timing = PearlNetwork.pearlTiming()
        var best: Plan? = null
        for (pearl in pearls) {
            val owner = pearl.owner as? Player ?: continue
            if (owner.uuid == player.uuid || ignoreFriends && FriendManager.isFriend(owner)) continue
            val distanceSq = pearl.position().distanceToSqr(eye)
            if (!pearl.isAlive || pearl.id in fired || distanceSq > detectRange * detectRange) continue

            val observed = observePearl(pearl, owner, timing) ?: continue
            // 收到生成包后，首次速度同步能区分珍珠在服务器本刻开始还是结束时生成。
            val spawn = PearlNetwork.spawn(pearl.id)
            if (spawn != null && spawn.motion == null && timing.throwInterval(spawn.received) == 0) continue
            val shot = flight.findShot(
                pearl, observed, eye, inherited, limit = best?.shot?.ticks ?: MAX_FLIGHT_TICKS, range = interceptRange
            ) ?: continue
            if (best == null || shot.ticks < best.shot.ticks || shot.clearance > best.shot.clearance) {
                best = Plan(pearl, shot, observed.age, observed.remainingTicks)
            }
        }
        return best
    }

    private fun clearState() {
        retry?.cancel(false)
        retry = null
        fired.clear()
    }

    private data class Plan(
        val pearl: ThrownEnderpearl, val shot: InterceptSolver.Shot, val age: Int, val remaining: Int
    )
}
