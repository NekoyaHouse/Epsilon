package com.github.epsilon.events.impl

import com.github.epsilon.events.api.EventBus
import com.github.epsilon.events.api.IEvent
import com.github.epsilon.events.api.IPosting
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.PositionPath
import net.minecraft.world.entity.player.Player

class ClientEntityEvent {
    class Added(val entity: Entity) : IEvent, IPosting by Companion {
        companion object : EventBus()
    }

    class Removed(val entity: Entity) : IEvent, IPosting by Companion {
        companion object : EventBus()
    }

    class PlayerMovement(val player: Player, val path: PositionPath.Stepped) : IEvent, IPosting by Companion {
        companion object : EventBus()
    }
}
