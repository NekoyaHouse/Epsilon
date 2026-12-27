package com.github.epsilon.events.impl

import com.github.epsilon.events.api.EventBus
import com.github.epsilon.events.api.IEvent
import com.github.epsilon.events.api.IPosting
import net.minecraft.world.phys.Vec3

class FallFlyingEvent {

    class Rotation(var yaw: Float, var pitch: Float) : IEvent, IPosting by Companion {
        companion object : EventBus()
    }

    class Movement(var movement: Vec3) : IEvent, IPosting by Companion {
        companion object : EventBus()
    }

}
