package com.github.epsilon.kernel.gameplay.entity

import com.github.epsilon.events.api.AlwaysListening
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.impl.ClientEntityEvent
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.RespawnEvent
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.projectile.ThrowableProjectile
import net.minecraft.world.phys.Vec3

/**
 * 追踪 `ThrowableProjectile`（末影珍珠、雪球、鸡蛋等）的服务端→客户端生成与位置同步相位。
 *
 * 在原版 MC 26.x 中，服务端 `ServerLevel.tick()` 先执行 `ChunkMap.tick()`（发送 `MoveEntity(delta=0)`）
 * 再执行 `entityTickList.forEach()`。当延迟的零位移包到达客户端时，原版会重置实体位置但不恢复初速度；
 * 此追踪器自动修复被延迟零位移包污染的速度，并记录服务端相位超前量（`+0` 或 `+1` tick）。
 */
object ProjectileSyncTracker : AlwaysListening {

    private const val ZERO_POS_EPS_SQ = 1.0E-6
    private const val MAX_DELAYED_ZERO_TICKS = 3
    private const val MAX_ENTRIES = 256

    private val entries = Int2ObjectOpenHashMap<Entry>()

    private class Entry(
        val spawnPos: Vec3,
        val spawnVel: Vec3,
    ) {
        var seenZeroDeltaMove = false
        var repairedDelayedZero = false
        var repairedClientTickCount = 0
        var seenVelocityPacket = false
        var seenNonZeroPosPacket = false
    }

    init {
        handler<GameLeftEvent>(alwaysListening = true) { clear() }
        handler<RespawnEvent>(alwaysListening = true) { clear() }
        handler<ClientEntityEvent.Removed>(alwaysListening = true) { event ->
            if (event.entity is ThrowableProjectile) {
                onRemoveEntity(event.entity.id)
            }
        }
    }

    fun clear() {
        entries.clear()
    }

    fun onAddEntity(entity: Entity, packet: ClientboundAddEntityPacket) {
        if (entity !is ThrowableProjectile) return
        if (entries.size >= MAX_ENTRIES) {
            entries.clear()
        }
        val spawnPos = Vec3(packet.x, packet.y, packet.z)
        val spawnVel = packet.movement
        entries.put(packet.id, Entry(spawnPos, spawnVel))
    }

    fun onSetEntityMotion(entityId: Int) {
        entries.get(entityId)?.seenVelocityPacket = true
    }

    /**
     * 在原版客户端处理完 `ClientboundMoveEntityPacket` 或 `ClientboundEntityPositionSyncPacket` 后调用。
     */
    fun onPositionPacket(entity: Entity) {
        if (entity !is ThrowableProjectile) return
        val entry = entries.get(entity.id) ?: return

        val atSpawnPos = entity.position().distanceToSqr(entry.spawnPos) < ZERO_POS_EPS_SQ
        if (atSpawnPos && !entry.seenVelocityPacket && !entry.seenNonZeroPosPacket) {
            entry.seenZeroDeltaMove = true
            if (entity.tickCount in 1..MAX_DELAYED_ZERO_TICKS && !entry.repairedDelayedZero) {
                entity.deltaMovement = entry.spawnVel
                entry.repairedDelayedZero = true
                entry.repairedClientTickCount = entity.tickCount
            }
        } else if (!atSpawnPos) {
            entry.seenNonZeroPosPacket = true
        }
    }

    fun onRemoveEntity(entityId: Int) {
        entries.remove(entityId)
    }

    /**
     * 返回客户端当前投掷物相对服务端最新已完成 tick 的额外相位偏移（`0` 或 `1`）。
     */
    fun serverPhaseAdvance(entity: ThrowableProjectile): Int {
        val entry = entries.get(entity.id) ?: return 0
        return if (entry.seenZeroDeltaMove) 1 else 0
    }

    /**
     * 返回对应当前客户端状态的投掷物服务端年龄（计入延迟零位移修复偏移）。
     */
    fun serverAge(entity: ThrowableProjectile): Int {
        val entry = entries.get(entity.id) ?: return entity.tickCount
        if (entry.repairedDelayedZero) {
            return (entity.tickCount - entry.repairedClientTickCount).coerceAtLeast(0)
        }
        if (entity.tickCount == 0 && entry.seenNonZeroPosPacket) {
            return 1
        }
        return entity.tickCount
    }
}
