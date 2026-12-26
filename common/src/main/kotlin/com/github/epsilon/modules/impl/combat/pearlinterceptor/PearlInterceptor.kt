package com.github.epsilon.modules.impl.combat.pearlinterceptor

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.AfterSendPositionEvent
import com.github.epsilon.events.impl.ClientEntityEvent
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.events.impl.RespawnEvent
import com.github.epsilon.events.impl.SendPositionEvent
import com.github.epsilon.events.impl.UseItemEvent
import com.github.epsilon.kernel.gameplay.entity.simulator.ProjectileEntitySimulator
import com.github.epsilon.kernel.gameplay.inventory.FindItemResult
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.kernel.gameplay.player.PlayerUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.FriendManager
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
    private const val MAX_FLIGHT_TICKS = 32
    // 服务端在刻末刷新实体数据，下一刻开头处理使用物品包。为两端处理和发包留出 2 ms。
    private const val PROCESSING_NANOS = 2_000_000L

    private val detectRange by doubleSetting("Detect Range", 32.0, 6.0..64.0, 1.0)
    private val interceptRange by doubleSetting("Intercept Range", 22.0, 3.0..42.0, 1.0)
    private val ignoreFriends by boolSetting("Ignore Friends", true)
    private val pingOffset by intSetting("Ping Offset", 0, -3..3, 1)

    private data class Plan(val pearl: ThrownEnderpearl, val shot: InterceptSolver.Shot, val slot: FindItemResult)
    private data class Sync(val velocity: Vec3, val received: Long = System.nanoTime())

    private val syncs = ConcurrentHashMap<Int, Sync>()
    private val simulator = ProjectileEntitySimulator()
    private val fired = mutableSetOf<Int>()
    private var pending: Plan? = null
    private var throwing = false

    init {
        onDisable { clearState() }
        handler<GameLeftEvent> { clearState() }
        handler<RespawnEvent> { clearState() }
        handler<ClientEntityEvent.Removed> {
            fired.remove(it.entity.id)
            syncs.remove(it.entity.id)
        }

        // 收包线程只保存不可变快照。实体查询和模拟全部留到移动同步时执行。
        handler<PacketEvent.Receive>(EventPriority.LOWEST) { event ->
            if (event.isCancelled) return@handler
            when (val packet = event.packet) {
                is ClientboundAddEntityPacket -> if (packet.type === EntityTypes.ENDER_PEARL) {
                    syncs[packet.id] = Sync(packet.movement)
                }
                is ClientboundSetEntityMotionPacket -> syncs.computeIfPresent(packet.id) { _, _ -> Sync(packet.movement) }
            }
        }

        // Minecraft.tick 在 tickEntities 后同步移动。此时可直接取得本刻实际位移和姿态眼高。
        safeEventHandler<SendPositionEvent>(EventPriority.LOWEST - 1) { event ->
            pending = null
            if (mc.gui.screen() != null || mc.cameraEntity !== player || !player.isAlive || player.isSpectator ||
                player.isPassenger || player.isUsingItem
            ) return@safeEventHandler

            val slot = InvUtils.findInHotbar(Items.WIND_CHARGE)
            if (!slot.found() || player.cooldowns.isOnCooldown(player.inventory.getItem(slot.slot))) return@safeEventHandler
            val position = Vec3(event.x, event.y, event.z)
            val eye = position.add(0.0, player.eyeHeight.toDouble(), 0.0)
            val inherited = InterceptSolver.inherited(position.subtract(player.oldPosition()), event.isOnGround)
            val plan = findPlan(eye, inherited, slot) ?: return@safeEventHandler
            pending = plan
            event.yaw = plan.shot.rotation.yaw
            event.pitch = plan.shot.rotation.pitch
        }

        // 只覆盖本次 useItem 的方向，不改变下一个移动刻的输入或鞘翅视角。
        handler<UseItemEvent>(EventPriority.LOWEST) { event ->
            if (!throwing) return@handler
            val rotation = pending?.shot?.rotation ?: return@handler
            event.yaw = rotation.yaw
            event.pitch = rotation.pitch
        }

        safeEventHandler<AfterSendPositionEvent>(EventPriority.HIGHEST - 1) {
            val plan = pending ?: return@safeEventHandler
            val previous = player.inventory.selectedSlot
            try {
                val stack = player.inventory.getItem(plan.slot.slot)
                if (stack.item !== Items.WIND_CHARGE || player.cooldowns.isOnCooldown(stack)) return@safeEventHandler
                if (plan.slot.isMainHand()) player.inventory.selectedSlot = plan.slot.slot
                val hand = plan.slot.getHand()
                throwing = true
                if (gameMode.useItem(player, hand).consumesAction()) {
                    fired.add(plan.pearl.id)
                    SwingMode.Both.interactSwing(hand)
                }
            } finally {
                throwing = false
                pending = null
                if (player.inventory.selectedSlot != previous) {
                    player.inventory.selectedSlot = previous
                    gameMode.ensureHasSentCarriedItem()
                }
            }
        }
    }

    private fun NonNullContext.findPlan(eye: Vec3, inherited: Vec3, slot: FindItemResult): Plan? {
        val pearls = level.getEntitiesOfClass(ThrownEnderpearl::class.java, player.boundingBox.inflate(detectRange))
        if (pearls.isEmpty()) return null
        val ping = if (mc.hasSingleplayerServer()) 0 else PlayerUtils.getPing(player)
        val tickNanos = level.tickRateManager().nanosecondsPerTick().coerceAtLeast(1L)
        val pingTicks = (ping * 1e6 / tickNanos).coerceIn(0.0, 12.0)
        val now = System.nanoTime() + PROCESSING_NANOS
        var best: Plan? = null
        for (pearl in pearls) {
            val owner = pearl.owner as? Player ?: continue
            if (owner.uuid == player.uuid || ignoreFriends && FriendManager.isFriend(owner)) continue
            if (!pearl.isAlive || pearl.id in fired || pearl.position().distanceToSqr(eye) > detectRange * detectRange) continue

            val estimate = syncs[pearl.id]?.let {
                val elapsed = (now - it.received).toDouble() / tickNanos
                InterceptSolver.estimate(pearl.positionCodec.base, it.velocity, pearl.deltaMovement, pearl.gravity, elapsed, pingTicks)
            }
            var from = predictionStart(pearl, owner, estimate?.position) ?: continue
            val lead = estimate?.lead ?: pingTicks.roundToInt()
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
                        best = Plan(pearl, shot, slot)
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

    // 插值中的投掷者可能截短珍珠位移。后续几刻即使位移恢复正常，位置仍然落后。
    // 只在同步位置已让开、没有方块或其他实体阻挡时补回距离，不修改客户端实体。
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
        pending = null
        throwing = false
        fired.clear()
        syncs.clear()
        simulator.reset()
    }
}
