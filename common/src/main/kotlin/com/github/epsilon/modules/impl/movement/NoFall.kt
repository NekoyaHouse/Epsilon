package com.github.epsilon.modules.impl.movement

import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.SendPositionEvent
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.combat.elytracombat.ElytraMace

object NoFall : Module("No Fall", Category.MOVEMENT) {

    private enum class Mode {
        GroundSpoof,
    }

    private val mode by enumSetting("Mode", Mode.GroundSpoof)
    private val fallDistance by doubleSetting("Fall Distance", 3.0, 3.0..15.0, 0.1)

    init {
        safeEventHandler<SendPositionEvent> { event ->
            if (ElytraMace.striking) return@safeEventHandler
            when (mode) {
                Mode.GroundSpoof -> {
                    if (player.fallDistance > fallDistance) event.isOnGround = true
                }
            }
        }
    }

}
