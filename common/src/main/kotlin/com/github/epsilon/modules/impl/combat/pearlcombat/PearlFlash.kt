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
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.managers.TargetManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.InterceptSolver
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.PearlFlashSolver
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.PearlLatency
import net.minecraft.core.SectionPos
import net.minecraft.network.protocol.ping.ClientboundPongResponsePacket
import net.minecraft.network.protocol.ping.ServerboundPingRequestPacket
import net.minecraft.util.Util
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.PositionPath
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.ProjectileUtil
import net.minecraft.world.item.Items
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.roundToInt

object PearlFlash : Module("Pearl Flash", Category.COMBAT) {
    private val range by doubleSetting("Range", 16.0, 2.0..32.0, 1.0)
    private val ignoreFriends by boolSetting("Ignore Friends", true)
    private val swingHand by boolSetting("Swing Hand", true)
    private val autoDisable by boolSetting("Auto Disable", true)

    private val tracks = mutableMapOf<Int, Track>()
    private val latency = PearlLatency()

    init {
        onDisable {
            clear()
        }

        handler<GameLeftEvent> {
            clear()
        }

        handler<RespawnEvent> {
            clear()
        }

        handler<ClientEntityEvent.Removed> {
            tracks.remove(it.entity.id)
        }

        handler<ClientEntityEvent.PlayerMovement> {
            tracks[it.player.id]?.record(it.path)
        }

        handler<PacketEvent.Receive>(EventPriority.LOWEST) {
            val pong = it.packet as? ClientboundPongResponsePacket ?: return@handler
            latency.receive(pong.time, Util.getMillis())
        }

        safeEventHandler<ClientTickEvent.Pre>(EventPriority.LOWEST) {
            val tick = player.tickCount
            for (other in level.players()) {
                if (other === player) continue
                tracks.getOrPut(other.id) { Track() }.sample(other, tick)
            }
            if (!player.isAlive || player.isSpectator || player.isPassenger || player.isUsingItem ||
                mc.cameraEntity !== player || PearlCatch.isEnabled
            ) return@safeEventHandler

            val slot = InvUtils.findInHotbar(Items.ENDER_PEARL)
            if (!slot.found()) return@safeEventHandler
            val now = Util.getMillis()
            val local = mc.hasSingleplayerServer()
            if (!local && latency.request(now)) connection.send(ServerboundPingRequestPacket(now))
            if (player.cooldowns.isOnCooldown(player.inventory.getItem(slot.slot))) return@safeEventHandler

            val ping = if (local) 0L else latency.millis(now, PlayerUtils.getPing(player))
            val extra = (ping * 1e6 / level.tickRateManager().nanosecondsPerTick()).roundToInt().coerceIn(0, 10)
            val origin = player.eyePosition.subtract(0.0, 0.1f.toDouble(), 0.0)
            val inherited = InterceptSolver.inherited(player.position().subtract(player.oldPosition()), player.onGround())
            // 落地时服务端会清掉珍珠继承的竖直速度，等下一刻按落地后的实际位置重新求解
            val velocity = player.deltaMovement
            if (inherited.y < 0.0 && velocity.y < 0.0 &&
                Entity.collideBoundingBox(player, velocity, player.boundingBox, level, emptyList()).y > velocity.y
            ) return@safeEventHandler
            val candidates = level.players().filter { other ->
                other !== player && other.canBeHitByProjectile() && !other.onGround() && !other.isPassenger &&
                    !other.isInWater && !other.isInLava && !other.onClimbable() &&
                    other.positionCodec.base.distanceToSqr(origin) <= range * range &&
                    (!ignoreFriends || !FriendManager.isFriend(other)) && !TargetManager.isSameTeam(other)
            }.sortedBy { it.positionCodec.base.distanceToSqr(origin) }

            for (target in candidates) {
                val track = tracks[target.id] ?: continue
                if (track.thrown) continue
                val boxes = predict(target, track, tick - track.tick + extra)
                val rotation = PearlFlashSolver.aim(origin, inherited, boxes) ?: continue
                fun clear(from: Vec3, to: Vec3, age: Int) = clearPath(target, from, to, age)
                if (!PearlFlashSolver.hits(origin, inherited, boxes, rotation, ::clear)) continue
                RotationManager.updateSmoothed(false)
                RotationManager.setRotations(rotation, 360.0, RotationPriority.Highest)
                if (!PearlFlashSolver.hits(origin, inherited, boxes, RotationManager.getRotation(), ::clear)) break

                val previous = player.inventory.selectedSlot
                try {
                    if (slot.isMainHand()) player.inventory.selectedSlot = slot.slot
                    val hand = slot.getHand()
                    if (gameMode.useItem(player, hand).consumesAction()) {
                        track.thrown = true
                        SwingMode.of(swingHand).interactSwing(hand)
                    }
                } finally {
                    if (player.inventory.selectedSlot != previous) player.inventory.selectedSlot = previous
                }
                if (autoDisable && track.thrown) isEnabled = false
                break
            }
        }
    }

    private class Track {
        var tick = 0
        var thrown = false
        var motion: Vec3? = null
        private var position: Vec3? = null
        private var grounded = true
        private var path: PositionPath.Stepped? = null
        private var segmentStart: Vec3? = null

        fun record(update: PositionPath.Stepped) {
            // 一次客户端 tick 内可能收到多个移动包，每个包也可能包含多个转折点。
            val steps = update.steps
            segmentStart = steps.getOrNull(steps.lastIndex - 1)?.position ?: path?.endPosition ?: position
            path = update
        }

        fun sample(target: Player, now: Int) {
            // 远端玩家显示位置会插值，普通移动也不会持续同步速度。直接取服务端的坐标基准。
            val pos = target.positionCodec.base
            val segment = path?.takeIf { it.endPosition == pos }?.steps?.lastOrNull()
            val last = if (segment != null && !grounded) segmentStart else position
            path = null
            if (target.onGround()) {
                thrown = false
                motion = null
            } else if (last == pos && !grounded) {
                return
            } else if (last != null) {
                val delta = pos.subtract(last)
                val steps = when {
                    grounded && abs(delta.y - 0.42) < 0.01 -> 1
                    grounded && abs(delta.y - 0.7532) < 0.01 -> 2
                    // 击飞、位移修正等离地动作的第一包不知道起点刻，等下一次位置同步。
                    grounded -> 0
                    // 展翅等状态变化会提前同步，以服务器记录的时长为准。
                    segment != null -> segment.tickOffset
                    now - tick in 1..3 -> target.type.updateInterval()
                    else -> now - tick
                }
                motion = if (steps in 1..4 && delta.lengthSqr() < 16.0 * steps * steps) {
                    val average = delta.scale(1.0 / steps)
                    val dy = if (target.isFallFlying || target.hasEffect(MobEffects.LEVITATION)) average.y
                    else PearlFlashSolver.lastVerticalStep(delta.y, steps, gravity(target, average.y))
                    Vec3(average.x, dy, average.z)
                } else null
            }
            grounded = target.onGround()
            position = pos
            tick = now
        }
    }

    private fun NonNullContext.predict(target: Player, track: Track, lead: Int): List<AABB> {
        val position = target.positionCodec.base
        var box = target.boundingBox.move(position.subtract(target.position()))
        val hover = player.tickCount - track.tick >= 4
        if (hover && (track.motion?.lengthSqr() ?: 0.0) > 0.0025) return emptyList()
        var motion = if (hover) Vec3.ZERO else track.motion ?: return emptyList()
        val boxes = ArrayList<AABB>(24)
        val levitation = target.getEffect(MobEffects.LEVITATION)
        val look = target.interpolation.target()?.let { Vec3.directionFromRotation(it.xRot(), it.yRot()) }
            ?: target.lookAngle
        val wait = if (hover) 0 else lead
        for (step in 1..wait + 24) {
            if (!hover) {
                val gravity = gravity(target, motion.y)
                motion = when {
                    target.isFallFlying -> PearlFlashSolver.glide(motion, look, gravity)
                    levitation != null -> Vec3(motion.x, (motion.y * 0.8 + 0.01 * (levitation.amplifier + 1)) * 0.98f, motion.z)
                    else -> Vec3(motion.x, (motion.y - gravity) * 0.98f, motion.z)
                }
                val actual = Entity.collideBoundingBox(target, motion, box, level, emptyList())
                if (motion.y < 0 && actual.y != motion.y) break
                box = box.move(actual)
                motion = actual
            }
            if (level.containsAnyLiquid(box) || !level.noCollision(target, box.move(0.0, -0.001, 0.0))) break
            if (step > wait) boxes.add(box)
        }
        return boxes
    }

    private fun gravity(target: Player, dy: Double) =
        if (dy <= 0 && target.hasEffect(MobEffects.SLOW_FALLING)) minOf(target.gravity, 0.01) else target.gravity

    private fun NonNullContext.clearPath(target: Player, from: Vec3, to: Vec3, age: Int): Boolean {
        if (!level.chunkSource.hasChunk(SectionPos.blockToSectionCoord(to.x), SectionPos.blockToSectionCoord(to.z))) return false
        val context = ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.WATER, player)
        if (level.clipIncludingBorder(context).type != HitResult.Type.MISS) return false
        return ProjectileUtil.getEntityHitResult(
            level, player, from, to, AABB(from, to).inflate(1.0),
            { it !== target && it.canBeHitByProjectile() }, InterceptSolver.margin(age).toFloat()
        ) == null
    }

    private fun clear() {
        tracks.clear()
        latency.clear()
    }
}
