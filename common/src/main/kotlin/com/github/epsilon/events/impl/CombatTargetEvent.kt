package com.github.epsilon.events.impl

import com.github.epsilon.events.api.EventBus
import com.github.epsilon.events.api.IEvent
import com.github.epsilon.events.api.IPosting
import net.minecraft.world.entity.LivingEntity

class CombatTargetEvent(val previous: LivingEntity?, val target: LivingEntity?) : IEvent, IPosting by Companion {
    companion object : EventBus()
}
