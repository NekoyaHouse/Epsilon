package com.github.epsilon.modules.impl.movement

import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.managers.MultiActionsManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module

object AutoSprint : Module("Auto Sprint", Category.MOVEMENT) {

    init {
        onDisable {
            if (mc.options.keySprint.isDown) {
                mc.options.keySprint.isDown = false
            }
        }

        safeEventHandler<ClientTickEvent.Post> {
            mc.options.keySprint.isDown = mc.gui.screen() == null && !MultiActionsManager.shouldPreventSprinting()
        }
    }

}
