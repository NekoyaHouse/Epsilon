package com.github.epsilon.events.impl

import com.github.epsilon.events.api.Cancellable
import com.github.epsilon.events.api.EventBus
import com.github.epsilon.events.api.IEvent
import com.github.epsilon.events.api.IPosting
import com.github.epsilon.managers.InteractionManager

open class PlayerTickEvent {

    class Pre : Cancellable(), IEvent, IPosting by Companion {
        companion object : EventBus() {
            override fun post(event: Any) {
                super.post(event)
                // The interaction phase follows every listener priority, including rotation updates.
                InteractionManager.dispatch()
            }
        }
    }

    class Post : IEvent, IPosting by Companion {
        companion object : EventBus()
    }

}
