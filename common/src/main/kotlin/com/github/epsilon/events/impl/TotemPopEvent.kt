package com.github.epsilon.events.impl

import com.github.epsilon.events.api.EventBus
import com.github.epsilon.events.api.IEvent
import com.github.epsilon.events.api.IPosting
import net.minecraft.world.entity.player.Player

class TotemPopEvent {
    class Pop(val player: Player, val count: Int) : IEvent, IPosting by Companion {
        companion object : EventBus()
    }

    class Death(val player: Player, val count: Int) : IEvent, IPosting by Companion {
        companion object : EventBus()
    }
}
