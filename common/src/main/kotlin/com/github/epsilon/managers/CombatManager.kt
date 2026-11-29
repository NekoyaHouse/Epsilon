package com.github.epsilon.managers

import com.github.epsilon.events.api.AlwaysListening
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.LevelUpdateEvent
import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.events.impl.RespawnEvent
import com.github.epsilon.events.impl.TotemPopEvent
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket
import net.minecraft.world.entity.EntityEvent
import net.minecraft.world.entity.player.Player
import java.util.UUID

/** 在客户端主线程维护当前世界中已观察到的玩家图腾次数。 */
object CombatManager : AlwaysListening {

    private val popCounts = HashMap<UUID, Int>()

    init {
        handler<GameLeftEvent>(alwaysListening = true) { popCounts.clear() }
        handler<LevelUpdateEvent>(alwaysListening = true) { popCounts.clear() }
        safeEventHandler<RespawnEvent>(alwaysListening = true) { popCounts.remove(player.uuid) }

        safeEventHandler<PacketEvent.ReceiveMain>(alwaysListening = true) { event ->
            val packet = event.packet as? ClientboundEntityEventPacket ?: return@safeEventHandler
            val status = packet.eventId
            if (status != EntityEvent.PROTECTED_FROM_DEATH && status != EntityEvent.DEATH) return@safeEventHandler
            val target = packet.getEntity(level) as? Player ?: return@safeEventHandler

            if (status == EntityEvent.PROTECTED_FROM_DEATH) {
                val count = getPopCount(target) + 1
                popCounts[target.uuid] = count
                TotemPopEvent.Pop(target, count).post()
            } else {
                val count = popCounts.remove(target.uuid) ?: return@safeEventHandler
                TotemPopEvent.Death(target, count).post()
            }
        }
    }

    fun getPopCount(player: Player): Int = popCounts[player.uuid] ?: 0
}
