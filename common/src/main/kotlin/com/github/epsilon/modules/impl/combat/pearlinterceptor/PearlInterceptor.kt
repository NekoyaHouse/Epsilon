package com.github.epsilon.modules.impl.combat.pearlinterceptor

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.ClientEntityEvent
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.events.impl.RespawnEvent
import com.github.epsilon.events.impl.RightClickEvent
import com.github.epsilon.kernel.gameplay.entity.simulator.ProjectileEntitySimulator
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.kernel.gameplay.player.PlayerUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.ProjectileUtil
import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.AbstractWindCharge
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl
import net.minecraft.world.item.Items
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

object PearlInterceptor : Module("Pearl Interceptor", Category.COMBAT) {
    private val pauseOnScreen by boolSetting("Pause On Screen", false)
    private val pauseOnEat by boolSetting("Pause On Eat", false)
    private val swingHand by boolSetting("Swing Hand", true)
    private val detectRange by doubleSetting("Detect Range", 32.0, 6.0..64.0, 1.0)
    private val interceptRange by doubleSetting("Intercept Range", 22.0, 3.0..42.0, 1.0)
    private val ignoreFriends by boolSetting("Ignore Friends", true)
    private val pingOffset by intSetting("Ping Offset", 0, -3..3, 1)

    private const val MAX_FLIGHT_TICKS = 32
    private const val PROCESSING_NANOS = 2_000_000L

    private val syncs = ConcurrentHashMap<Int, Sync>()
    private val simulator = ProjectileEntitySimulator()
    private val fired = mutableSetOf<Int>()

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
            syncs.remove(it.entity.id)
        }

        handler<PacketEvent.Receive>(EventPriority.LOWEST) { event ->
            when (val packet = event.packet) {
                is ClientboundAddEntityPacket -> if (packet.type === EntityTypes.ENDER_PEARL) {
                    syncs[packet.id] = Sync(packet.movement)
                }
                is ClientboundSetEntityMotionPacket -> syncs.computeIfPresent(packet.id) { _, _ -> Sync(packet.movement) }
            }
        }

        safeEventHandler<RightClickEvent>(EventPriority.LOWEST) {
            if (pauseOnScreen && mc.gui.screen() != null) return@safeEventHandler
            if (pauseOnEat && PlayerUtils.isEating()) return@safeEventHandler

            val slot = InvUtils.findInHotbar(Items.WIND_CHARGE)
            if (!slot.found() || player.cooldowns.isOnCooldown(player.inventory.getItem(slot.slot))) return@safeEventHandler
            val inherited = InterceptSolver.inherited(player.position().subtract(player.oldPosition()), player.onGround())
            val plan = findPlan(player.eyePosition, inherited) ?: return@safeEventHandler

            RotationManager.updateSmoothed(false)
            RotationManager.setRotations(plan.shot.rotation, 360.0, RotationPriority.Highest)

            // 转头会触发准星射线检测。期间若收到新速度或错过预计发射 tick，下一 tick 重新求解
            if (plan.sync !== syncs[plan.pearl.id] || plan.deadline != null && System.nanoTime() - plan.deadline >= 0L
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
        val ping = if (mc.hasSingleplayerServer()) 0 else PlayerUtils.getPing(player)
        val tickNanos = level.tickRateManager().nanosecondsPerTick().coerceAtLeast(1L)
        val pingTicks = (ping * 1e6 / tickNanos).coerceIn(0.0, 12.0)
        val now = System.nanoTime()
        var best: Plan? = null
        for (pearl in pearls) {
            val owner = pearl.owner as? Player ?: continue
            if (owner.uuid == player.uuid || ignoreFriends && FriendManager.isFriend(owner)) continue
            if (!pearl.isAlive || pearl.id in fired || pearl.position().distanceToSqr(eye) > detectRange * detectRange) continue

            val sync = syncs[pearl.id]
            val estimate = sync?.let {
                val elapsed = (now + PROCESSING_NANOS - it.received).toDouble() / tickNanos
                InterceptSolver.estimate(
                    pearl.positionCodec.base, it.velocity, pearl.deltaMovement, pearl.gravity, elapsed, pingTicks
                )
            }
            // 刚生成或刚收到位置同步时还没有本地飞行线段，不能把同步位移当作碰撞
            var from = if (pearl.tickCount == 0 || estimate != null && estimate.position == null) {
                pearl.position()
            } else {
                predictionStart(pearl, owner, estimate?.position) ?: continue
            }
            val lead = estimate?.lead ?: (1 + pingTicks.roundToInt())
            val latency = (lead + pingOffset).coerceIn(-2, 12)
            simulator.set(pearl)
            simulator.pos.set(from.x, from.y, from.z)
            val limit = best?.shot?.ticks ?: MAX_FLIGHT_TICKS
            for (step in 0 until (latency + limit)) {
                val result = simulator.tick()
                if (result.shouldStop && result.hitResults.isEmpty()) break
                val to = Vec3(simulator.pos.x, simulator.pos.y, simulator.pos.z)
                val flight = InterceptSolver.flightTicks(step, latency)
                if (flight > 0) {
                    val shot = InterceptSolver.solve(eye, inherited, flight, from, to, pearl.tickCount + step)
                    if (shot != null && shot.position.distanceToSqr(eye) <= interceptRange * interceptRange &&
                        (best == null || flight < best.shot.ticks || shot.clearance > best.shot.clearance) &&
                        pathClear(eye, shot)
                    ) {
                        val deadline = estimate?.let { now + (it.remainingTicks * tickNanos).toLong() }
                        best = Plan(pearl, shot, sync, deadline)
                        break
                    }
                }
                if (result.shouldStop) break
                from = to
            }
        }
        simulator.reset()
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

    private fun NonNullContext.pathClear(eye: Vec3, shot: InterceptSolver.Shot): Boolean {
        val context = ClipContext(eye, shot.position, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)
        if (level.clipIncludingBorder(context).type != HitResult.Type.MISS) return false
        val velocity = shot.position.subtract(eye).scale(1.0 / shot.ticks)
        var from = eye
        for (age in 1..shot.ticks) {
            val to = from.add(velocity)
            val hit = ProjectileUtil.getEntityHitResult(
                level, player, from, to, AABB(from, to).inflate(1.0),
                { it.canBeHitByProjectile() && !it.noPhysics && it !is AbstractWindCharge && it.type !== EntityTypes.END_CRYSTAL },
                InterceptSolver.margin(age).toFloat()
            )
            if (hit != null) return false
            from = to
        }
        return true
    }

    private fun clearState() {
        fired.clear()
        syncs.clear()
        simulator.reset()
    }

    private data class Sync(val velocity: Vec3, val received: Long = System.nanoTime())

    private data class Plan(
        val pearl: ThrownEnderpearl,
        val shot: InterceptSolver.Shot,
        val sync: Sync?,
        val deadline: Long?
    )
}
