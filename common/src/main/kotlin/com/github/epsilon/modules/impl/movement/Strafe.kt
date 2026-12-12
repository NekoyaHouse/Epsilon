package com.github.epsilon.modules.impl.movement

import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.KeyboardInputEvent
import com.github.epsilon.events.impl.MoveEvent
import com.github.epsilon.kernel.gameplay.movement.MovementUtils.forward
import com.github.epsilon.kernel.gameplay.player.PlayerUtils
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.phys.Vec3

object Strafe : Module("Strafe", Category.MOVEMENT) {

    private val airStop by boolSetting("Air Stop", true)
    private val autoJump by boolSetting("Auto Jump", true)

    init {
        safeEventHandler<MoveEvent> { event ->
            if (player.isCrouching || player.isFallFlying || player.isInLava ||
                PlayerUtils.isInBlock() || player.isInWater || player.abilities.flying ||
                Flight.isEnabled || Speed.isEnabled
            ) {
                return@safeEventHandler
            }

            if (airStop && !player.isMoving) {
                player.deltaMovement = Vec3(0.0, player.deltaMovement.y, 0.0)
                return@safeEventHandler
            }

            var speed = 0.2873

            if (player.hasEffect(MobEffects.SPEED) && !player.hasEffect(MobEffects.SLOWNESS)) {
                speed *= 1.0 + 0.2 * (player.getEffect(MobEffects.SPEED)!!.amplifier + 1.0)
            }

            val strafe = forward(speed)
            event.x = strafe[0]
            event.z = strafe[1]
            event.cancel()
        }

        safeEventHandler<KeyboardInputEvent> { event ->
            if (autoJump && player.isMoving) event.jump = true
        }
    }

}
