package com.github.epsilon.kernel.gameplay.entity.movement

import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.Vec3
import kotlin.math.cos

/** 鞘翅飞行和空中目标的单刻预测。只计算新向量，不写入实体。 */
internal object FlightPhysics {
    const val ROCKET_GAIN = 0.85
    const val ROCKET_INERTIA = 0.5
    private const val DRAG = 0.99f.toDouble()

    fun gravity(entity: LivingEntity, dy: Double) =
        if (dy <= 0 && entity.hasEffect(MobEffects.SLOW_FALLING)) minOf(entity.gravity, 0.01) else entity.gravity

    // FireworkRocketEntity.tick 在滑翔移动后叠加助推。
    fun boost(velocity: Vec3, look: Vec3) = Vec3(
        velocity.x * ROCKET_INERTIA + look.x * ROCKET_GAIN,
        velocity.y * ROCKET_INERTIA + look.y * ROCKET_GAIN,
        velocity.z * ROCKET_INERTIA + look.z * ROCKET_GAIN,
    )

    /** 将两次同步之间的总位移还原成最后一刻的竖直位移。 */
    fun lastVerticalStep(distance: Double, ticks: Int, gravity: Double): Double {
        val friction = 0.98f.toDouble()
        var weight = 1.0
        var drop = 0.0
        // 从最后一步反推前面的位移，v[n-1] = v[n] / friction + gravity。
        for (step in 1 until ticks) {
            weight = weight / friction + 1.0
            drop = drop / friction + gravity * step
        }
        return (distance - drop) / weight
    }

    fun lift(pitch: Float): Double {
        val cosine = cos((pitch * (Math.PI / 180.0).toFloat()).toDouble())
        return cosine * cosine
    }

    /** 按 LivingEntity.updateFallFlyingMovement 的顺序计算。只有视线向量时用水平分量估计升力。 */
    fun glide(velocity: Vec3, look: Vec3, gravity: Double, lift: Double = look.horizontalDistanceSqr()): Vec3 {
        val horizontal = look.horizontalDistance()
        var x = velocity.x
        var y = velocity.y + gravity * (lift * 0.75 - 1.0)
        var z = velocity.z
        if (horizontal > 0.0) {
            val speed = velocity.horizontalDistance()
            if (y < 0.0) {
                val dive = -y * 0.1 * lift
                x += look.x * dive / horizontal
                y += dive
                z += look.z * dive / horizontal
            }
            if (look.y > 0.0) {
                val climb = speed * look.y * 0.04
                x -= look.x * climb / horizontal
                y += climb * 3.2
                z -= look.z * climb / horizontal
            }
            x += (look.x / horizontal * speed - x) * 0.1
            z += (look.z / horizontal * speed - z) * 0.1
        }
        return Vec3(x * DRAG, y * 0.98f, z * DRAG)
    }
}
