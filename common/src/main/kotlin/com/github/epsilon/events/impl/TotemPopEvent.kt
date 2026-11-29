package com.github.epsilon.events.impl

import com.github.epsilon.events.api.EventBus
import com.github.epsilon.events.api.IEvent
import com.github.epsilon.events.api.IPosting
import net.minecraft.world.entity.player.Player

object TotemPopEvent {
    /** 在客户端主线程发布，count 包含本次图腾触发。 */
    class Pop(val player: Player, val count: Int) : IEvent, IPosting by Companion {
        companion object : EventBus()
    }

    /** 在客户端主线程发布，count 是玩家死亡前的图腾触发次数。 */
    class Death(val player: Player, val count: Int) : IEvent, IPosting by Companion {
        companion object : EventBus()
    }
}
