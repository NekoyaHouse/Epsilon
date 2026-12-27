package com.github.epsilon.modules.impl.combat.elytraspear

import net.minecraft.util.Mth
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

internal object ElytraSpearFlightBoost {

    data class PullUpAngles(val pitch: Float, val yaw: Float)

    /**
     * 计算拉升时的最优俯仰角，使滑翔矢量贴近 Grim 烟花盒边界。
     */
    fun calculateSlidingV3(yaw: Float): PullUpAngles {
        val rad = Math.toRadians(yaw.toDouble())
        val major = max(abs(sin(rad)), abs(cos(rad)))
        val pitch = (-Math.toDegrees(acos((0.5 / major).coerceIn(-1.0, 1.0)))).toFloat()
        return PullUpAngles(pitch, yaw)
    }

    fun effectiveGravity(entity: LivingEntity, velocityY: Double): Double =
        if (velocityY <= 0.0 && entity.hasEffect(MobEffects.SLOW_FALLING)) {
            min(entity.gravity, 0.01)
        } else {
            entity.gravity
        }

    /**
     * 精确复刻 26.4.1 `LivingEntity#updateFallFlyingMovement`。
     */
    fun stepVanillaElytra(velocity: Vec3, look: Vec3, pitch: Float, gravity: Double): Vec3 {
        var x = velocity.x
        var y = velocity.y
        var z = velocity.z
        val leanAngle = pitch * (Math.PI.toFloat() / 180.0f)
        val lookHorLen = sqrt(look.x * look.x + look.z * look.z)
        val moveHorLen = sqrt(x * x + z * z)
        val lift = Mth.square(cos(leanAngle.toDouble()))

        y += gravity * (-1.0 + lift * 0.75)
        if (y < 0.0 && lookHorLen > 0.0) {
            val convert = y * -0.1 * lift
            x += look.x * convert / lookHorLen
            y += convert
            z += look.z * convert / lookHorLen
        }
        if (leanAngle < 0.0f && lookHorLen > 0.0) {
            val convert = moveHorLen * -Mth.sin(leanAngle.toDouble()) * 0.04
            x -= look.x * convert / lookHorLen
            y += convert * 3.2
            z -= look.z * convert / lookHorLen
        }
        if (lookHorLen > 0.0) {
            x += (look.x / lookHorLen * moveHorLen - x) * 0.1
            z += (look.z / lookHorLen * moveHorLen - z) * 0.1
        }
        return Vec3(x * 0.99f, y * 0.98f, z * 0.99f)
    }

    fun applyFireworkBoost(velocity: Vec3, look: Vec3): Vec3 =
        velocity.add(
            look.x * 0.1 + (look.x * 1.5 - velocity.x) * 0.5,
            look.y * 0.1 + (look.y * 1.5 - velocity.y) * 0.5,
            look.z * 0.1 + (look.z * 1.5 - velocity.z) * 0.5,
        )
}
