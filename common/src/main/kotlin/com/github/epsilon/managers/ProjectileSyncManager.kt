package com.github.epsilon.managers

import com.github.epsilon.events.api.AlwaysListening
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.impl.ClientEntityEvent
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.RespawnEvent
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.projectile.ThrowableProjectile
import net.minecraft.world.phys.Vec3

object ProjectileSyncManager : AlwaysListening {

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
        handler<ClientEntityEvent.Added>(alwaysListening = true) { event ->
            val projectile = event.entity as? ThrowableProjectile ?: return@handler
            if (entries.size >= MAX_ENTRIES) {
                entries.clear()
            }
            entries.put(projectile.id, Entry(projectile.position(), projectile.deltaMovement))
        }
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
