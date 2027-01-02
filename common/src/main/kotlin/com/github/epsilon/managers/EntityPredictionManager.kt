package com.github.epsilon.managers

import com.github.epsilon.events.api.AlwaysListening
import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.LevelUpdateEvent
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.events.impl.RespawnEvent
import com.github.epsilon.kernel.gameplay.entity.prediction.EntityMotionTrack
import com.github.epsilon.kernel.gameplay.entity.prediction.MotionPredictionMode
import com.github.epsilon.kernel.gameplay.entity.prediction.TargetMotionState
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

/**
 * 全局目标轨迹追踪与运动预判管理器。
 *
 * 在每刻所有战斗模块运行前（[EventPriority.HIGHEST]）统一采样加载中的玩家同步位姿，
 * 为 `ElytraMace`、`ElytraSpear` 及其他战斗模块提供预热好的轨迹历史、EMA 速度预测与行为分类。
 */
object EntityPredictionManager : AlwaysListening {
    private const val PRUNE_INTERVAL_TICKS = 40
    private const val STALE_TRACK_TICKS = 100

    private val tracks = Int2ObjectOpenHashMap<EntityMotionTrack>()
    private var lastPruneTick = 0

    init {
        handler<GameLeftEvent>(alwaysListening = true) { clear() }
        handler<LevelUpdateEvent>(alwaysListening = true) { clear() }
        handler<RespawnEvent>(alwaysListening = true) { clear() }

        safeEventHandler<PlayerTickEvent.Pre>(EventPriority.HIGHEST, alwaysListening = true) { event ->
            if (event.isCancelled) return@safeEventHandler
            val tick = player.tickCount
            for (other in level.players()) {
                if (other === player || !other.isAlive) continue
                tracks.computeIfAbsent(other.id) { EntityMotionTrack() }.update(other, tick)
            }
            if (tick - lastPruneTick >= PRUNE_INTERVAL_TICKS) {
                lastPruneTick = tick
                val iterator = tracks.int2ObjectEntrySet().fastIterator()
                while (iterator.hasNext()) {
                    val entry = iterator.next()
                    val entity = level.getEntity(entry.intKey)
                    if (entity == null || !entity.isAlive || tick - entry.value.lastTick > STALE_TRACK_TICKS) {
                        iterator.remove()
                    }
                }
            }
        }
    }

    fun clear() {
        tracks.clear()
        lastPruneTick = 0
    }

    /** 获取或按需更新指定实体的轨迹追踪器（玩家已预热，非玩家生物按需记录）。 */
    fun track(entity: LivingEntity, currentTick: Int): EntityMotionTrack {
        val existing = tracks.get(entity.id)
        if (existing != null) {
            if (existing.lastTick < currentTick) existing.update(entity, currentTick)
            return existing
        }
        return EntityMotionTrack().also {
            it.update(entity, currentTick)
            tracks.put(entity.id, it)
        }
    }

    fun syncedPosition(entity: LivingEntity, currentTick: Int): Vec3 =
        track(entity, currentTick).syncedPosition(entity.position())

    fun syncedBox(entity: LivingEntity, currentTick: Int): AABB {
        val synced = syncedPosition(entity, currentTick)
        val local = entity.position()
        return if (synced == local) entity.boundingBox else entity.boundingBox.move(synced.subtract(local))
    }

    fun emaVelocity(entity: LivingEntity, currentTick: Int, windowTicks: Int = 8): Vec3 =
        track(entity, currentTick).emaVelocity(currentTick, windowTicks)

    fun predict(
        entity: LivingEntity,
        currentTick: Int,
        ticksLater: Double,
        mode: MotionPredictionMode = MotionPredictionMode.NV_EMA,
        windowTicks: Int = 8,
        includeBlankTicks: Boolean = true,
    ): Vec3 = track(entity, currentTick).predict(
        currentTick, ticksLater, entity.position(), mode, windowTicks, includeBlankTicks
    )

    fun classifyAction(entity: LivingEntity, observerPos: Vec3, currentTick: Int): TargetMotionState =
        track(entity, currentTick).classifyAction(observerPos, currentTick, entity.onGround())

    fun isAirborneFlying(entity: LivingEntity, currentTick: Int): Boolean =
        track(entity, currentTick).isAirborneFlying(entity, currentTick)

    fun isThreateningWithSpear(
        target: LivingEntity,
        observerBox: AABB,
        currentTick: Int,
        rayLength: Double = 12.0,
    ): Boolean = track(target, currentTick).isThreateningWithSpear(target, observerBox, currentTick, rayLength)
}
