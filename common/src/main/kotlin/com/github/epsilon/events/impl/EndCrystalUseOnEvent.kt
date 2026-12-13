package com.github.epsilon.events.impl

import com.github.epsilon.events.api.EventBus
import com.github.epsilon.events.api.IEvent
import com.github.epsilon.events.api.IPosting
import net.minecraft.world.item.context.UseOnContext

class EndCrystalUseOnEvent(val context: UseOnContext) : IEvent, IPosting by Companion {
    companion object : EventBus()
}