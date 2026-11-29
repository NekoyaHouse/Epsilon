package com.github.epsilon.modules.impl.combat

import com.github.epsilon.managers.InteractionManager
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.events.impl.SwingHandEvent
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.managers.target.TargetManager
import com.github.epsilon.managers.target.TargetRequest
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.core.component.DataComponents
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.phys.HitResult

object SilentAim : Module("Silent Aim", Category.COMBAT, modulePriority = 60) {

    private val weaponOnly by boolSetting("Weapon Only", false)
    private val targetPlayer by boolSetting("Player", true)
    private val mob by boolSetting("Mob", false)
    private val animal by boolSetting("Animal", false)
    private val villagers by boolSetting("Villagers", false)
    private val invisible by boolSetting("Invisible", false)
    private val range by doubleSetting("Range", 3.0, 1.0..6.0, 0.1)
    private val fov by intSetting("FOV", 360, 10..360, 1)

    private var redirecting = false
    private var target: LivingEntity? = null

    init {
        safeEventHandler<PlayerTickEvent.Pre> {
            if (!redirecting) return@safeEventHandler

            val currentTarget = target
            if (currentTarget == null || !currentTarget.isAlive || currentTarget.isDeadOrDying ||
                RotationUtils.getEyeDistanceToEntity(currentTarget) > range
            ) {
                redirecting = false
                return@safeEventHandler
            }

            InteractionManager.recordInteractions {
                if (!currentTarget.isAlive) return@recordInteractions
                silentRotate(RotationUtils.calculate(currentTarget.eyePosition), 180.0, RotationPriority.High)
                val hitResult = RotationManager.getHitResult()
                if (hitResult is EntityHitResult && hitResult.entity === currentTarget) {
                    attack(currentTarget)
                    SwingMode.Both.attackSwing(InteractionHand.MAIN_HAND)
                    redirecting = false
                }
            }
        }

        safeEventHandler<SwingHandEvent> { event ->
            if (redirecting) return@safeEventHandler

            if (weaponOnly && !player.mainHandItem.has(DataComponents.WEAPON)) {
                return@safeEventHandler
            }

            val hitResult = mc.hitResult
            if (hitResult == null || hitResult.type != HitResult.Type.MISS) {
                return@safeEventHandler
            }

            val newTarget = TargetManager.acquirePrimary(
                TargetRequest.of(
                    range,
                    fov.toFloat(),
                    targetPlayer,
                    mob,
                    animal,
                    villagers,
                    false,
                    false,
                    false,
                    invisible,
                    1
                )
            )

            if (newTarget == null) return@safeEventHandler

            target = newTarget

            event.cancel()

            redirecting = true
        }
    }

}
