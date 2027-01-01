package com.github.epsilon.modules.impl.player

import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module

object JumpCooldown : Module("Jump Cooldown", Category.PLAYER) {

    val cooldown by intSetting("Cooldown", 0, 0..9, 1)

}
