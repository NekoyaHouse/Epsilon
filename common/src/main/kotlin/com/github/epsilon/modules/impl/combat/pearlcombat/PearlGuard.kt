package com.github.epsilon.modules.impl.combat.pearlcombat

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.kernel.gameplay.player.PlayerUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.InterceptSolver
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.PearlFlight
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.PearlLatency
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket
import net.minecraft.network.protocol.ping.ClientboundPongResponsePacket
import net.minecraft.network.protocol.ping.ServerboundPingRequestPacket
import net.minecraft.util.Util
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.ProjectileUtil
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl
import net.minecraft.world.item.Items
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.roundToInt

object PearlGuard : Module("Pearl Guard", Category.COMBAT) {
    private val pauseOnScreen by boolSetting("Pause On Screen", false)
    private val pauseOnEat by boolSetting("Pause On Eat", false)
    private val swingHand by boolSetting("Swing Hand", true)
    private val detectRange by doubleSetting("Detect Range", 32.0, 6.0..64.0, 1.0)
    private val interceptRange by doubleSetting("Intercept Range", 22.0, 3.0..42.0, 1.0)
    private val ignoreFriends by boolSetting("Ignore Friends", true)
    private val pingOffset by intSetting("Ping Offset", 0, -3..3, 1)

    private const val MAX_FLIGHT_TICKS = 32
    private const val IMMEDIATE_RANGE = 8.0

    private val flight = PearlFlight()
    private val latency = PearlLatency()
    private val fired = mutableSetOf<Int>()

    @Volatile
    private var localPlayerId: Int? = null

    @Volatile
    private var lastWind: Long? = null

    init {
        onDisable {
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
            flight.remove(it.entity.id)
        }

        handler<PacketEvent.Receive>(EventPriority.LOWEST) { event ->
            when (val packet = event.packet) {
                is ClientboundPongResponsePacket -> latency.receive(packet.time, Util.getMillis())
                is ClientboundAddEntityPacket if packet.type === EntityTypes.WIND_CHARGE -> {
                    if (packet.data == localPlayerId) lastWind = System.nanoTime()
                }

                else -> flight.receive(packet)
            }
        }

        safeEventHandler<ClientTickEvent.Pre>(EventPriority.LOWEST) {
            localPlayerId = player.id
            if (pauseOnScreen && mc.gui.screen() != null) return@safeEventHandler
            if (pauseOnEat && PlayerUtils.isEating()) return@safeEventHandler

            val slot = InvUtils.findInHotbar(Items.WIND_CHARGE)
            if (!slot.found()) return@safeEventHandler
            if (!mc.hasSingleplayerServer()) {
                val now = Util.getMillis()
                if (latency.request(now)) connection.send(ServerboundPingRequestPacket(now))
            }
            if (player.cooldowns.isOnCooldown(player.inventory.getItem(slot.slot))) return@safeEventHandler
            val inherited = InterceptSolver.launchMotion(player) ?: return@safeEventHandler
            val plan = findPlan(player.eyePosition, inherited) ?: return@safeEventHandler

            RotationManager.updateSmoothed(false)
            RotationManager.setRotations(plan.shot.rotation, 360.0, RotationPriority.Highest)

            // 转头会触发准星射线检测。期间若收到新速度或错过预计发射 tick，下一 tick 重新求解
            if (plan.sync !== flight.sync(plan.pearl.id) || plan.deadline != null && System.nanoTime() - plan.deadline >= 0L
            ) return@safeEventHandler
            if (!plan.shot.canHit(RotationManager.getRotation())) return@safeEventHandler
            val previous = player.inventory.selectedSlot
            try {
                val stack = player.inventory.getItem(slot.slot)
                if (stack.item !== Items.WIND_CHARGE || player.cooldowns.isOnCooldown(stack)) return@safeEventHandler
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
    }

    private fun NonNullContext.findPlan(eye: Vec3, inherited: Vec3): Plan? {
        val pearls = level.getEntitiesOfClass(ThrownEnderpearl::class.java, player.boundingBox.inflate(detectRange))
        if (pearls.isEmpty()) return null
        // 从收到珍珠同步到风弹在服务器生成，需计算同步下行、客户端等待和交互上行
        val ping = if (mc.hasSingleplayerServer()) 0L else latency.millis(Util.getMillis(), PlayerUtils.getPing(player))
        val tickNanos = level.tickRateManager().nanosecondsPerTick().coerceAtLeast(1L)
        val pingTicks = (ping * 1e6 / tickNanos).coerceIn(0.0, 12.0)
        val now = System.nanoTime()
        val windTime = lastWind
        var best: Plan? = null
        for (pearl in pearls) {
            val owner = pearl.owner as? Player ?: continue
            if (owner.uuid == player.uuid || ignoreFriends && FriendManager.isFriend(owner)) continue
            val distanceSq = pearl.position().distanceToSqr(eye)
            if (!pearl.isAlive || pearl.id in fired || distanceSq > detectRange * detectRange) continue

            val sync = flight.sync(pearl.id)
            // 平抛珍珠可能在首个移动同步到来前就只剩一次出手机会。
            val waitingForMotion = sync != null && sync.spawned == sync.received && now - sync.spawned < tickNanos &&
                distanceSq > IMMEDIATE_RANGE * IMMEDIATE_RANGE
            if (waitingForMotion && (pearl.y > eye.y || pearl.deltaMovement.y > pearl.gravity)) continue
            val estimate = sync?.estimate(
                pearl.positionCodec.base,
                pearl.deltaMovement,
                pearl.gravity,
                now,
                tickNanos,
                pingTicks,
                windTime
            )
            // 收包线程可能已经记录了新速度，主线程仍停在上一帧。等实体应用同步再求解。
            if (estimate == null && sync != null && now - sync.received < tickNanos) continue
            // 刚生成或刚收到位置同步时还没有本地飞行线段，不能把同步位移当作碰撞
            val from = if (pearl.tickCount == 0 || estimate != null && estimate.position == null) {
                pearl.position()
            } else {
                predictionStart(pearl, owner, estimate?.position) ?: continue
            }
            val lead = estimate?.lead ?: (1 + pingTicks.roundToInt())
            val leadTicks = (lead + pingOffset).coerceIn(-2, 12)
            val limit = best?.shot?.ticks ?: MAX_FLIGHT_TICKS
            // 位置同步可能已经包含服务端的第一步，此时本地 tickCount 仍然为零。
            val age = sync?.let { InterceptSolver.airTicks(it.origin, from, pearl.deltaMovement, pearl.gravity, 64) }
                ?: pearl.tickCount
            fun shotAt(delay: Int) =
                flight.findShot(pearl, from, eye, inherited, delay, limit, interceptRange, startAge = age)
            val shot = shotAt(leadTicks) ?: continue
            // 刻末生成可能晚一刻才开始移动。还有后续机会，或前后两种时序都有解时，等同步确认。
            if (waitingForMotion && (shotAt(leadTicks + 1) != null || shotAt(leadTicks - 1) != null)) continue
            if (best == null || shot.ticks < best.shot.ticks || shot.clearance > best.shot.clearance) {
                val deadline = estimate?.let { now + (it.remainingTicks * tickNanos).toLong() }
                best = Plan(pearl, shot, sync, deadline)
            }
        }
        return best
    }

    private fun NonNullContext.predictionStart(pearl: ThrownEnderpearl, owner: Player, replay: Vec3?): Vec3? {
        val actual = pearl.position()
        val next = pearl.oldPosition().add(pearl.deltaMovement)
        val expected = replay ?: next
        if (pearl.isInWater || expected.distanceToSqr(actual) < 1.0e-8) return actual
        val clipped = next.distanceToSqr(actual) >= 1.0e-8
        val from = if (clipped) pearl.oldPosition() else actual
        val margin = InterceptSolver.margin(pearl.tickCount)
        val ownerBox = owner.boundingBox.inflate(margin)
        if (clipped && !ownerBox.inflate(1.0e-5).contains(actual)) return null
        if (expected.subtract(actual).dot(pearl.deltaMovement) <= 0.0) return null
        val synced = ownerBox.move(owner.positionCodec.base.subtract(owner.position()))
        if (synced.clip(from, expected).isPresent) return null
        val context = ClipContext(from, expected, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, pearl)
        if (level.clipIncludingBorder(context).type != HitResult.Type.MISS) return null
        val hit = ProjectileUtil.getEntityHitResult(
            level, pearl, from, expected, AABB(from, expected).inflate(1.0),
            { it !== owner && it.canBeHitByProjectile() }, margin.toFloat()
        )
        return if (hit == null) expected else null
    }

    private fun clearState() {
        fired.clear()
        localPlayerId = null
        lastWind = null
        flight.clear()
        latency.clear()
    }

    private data class Plan(
        val pearl: ThrownEnderpearl,
        val shot: InterceptSolver.Shot,
        val sync: PearlFlight.Sync?,
        val deadline: Long?
    )
}
