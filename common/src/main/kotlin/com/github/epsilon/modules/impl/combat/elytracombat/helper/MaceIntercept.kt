package com.github.epsilon.modules.impl.combat.elytracombat.helper

import com.github.epsilon.kernel.gameplay.entity.movement.FlightPhysics
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.managers.EntityPredictionManager
import com.github.epsilon.modules.impl.movement.elytrafly.GrimFireworkBox
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

internal class MaceIntercept(private val target: Player) {
    data class Climb(val rotation: Rotation, val controlVelocity: Vec3?, val keepMomentum: Boolean)

    private companion object {
        const val COUNTER_TICKS = 26
        const val MAX_PREDICTION = 6.0
        const val BOOST_SPEED = FlightPhysics.ROCKET_GAIN / (1.0 - FlightPhysics.ROCKET_INERTIA)
        const val FIREWORK_CONTROL_SPEED = 2.15
        const val DISTANT_Y_WEIGHT = 0.75
        const val MIN_CONTROL_DIVE_PITCH = 28f
    }

    val updateInterval = target.type.updateInterval()
    var box = target.boundingBox
        private set

    private var age = 0
    private var counterTicks = 0
    private var evadeTicks = 0
    private var evadeYaw = 0f
    private var pitch = 0f
    private var velocity = Vec3.ZERO

    fun update(tick: Int): Boolean {
        val track = EntityPredictionManager.track(target, tick)
        if (!track.isAirborneFlying(target, tick)) return false

        val sync = target.interpolation.target()
        pitch = sync?.xRot() ?: target.xRot
        val local = target.position()
        val pos = track.syncedPosition(local)
        velocity = track.emaVelocity(tick, windowTicks = 8)
        age = track.blankTicks(tick)
        box = if (pos == local) target.boundingBox else target.boundingBox.move(pos.subtract(local))
        return true
    }

    fun finishStrike() {
        counterTicks = 0
        evadeTicks = 0
    }

    // 近身交错后抢在对方再次拉升前回转。烟花控制配合峰值爬升(~3.0格/刻)拉足高度差，确保每次俯冲攒出高额下落伤害。
    fun diveHeight(
        height: Double,
        control: Boolean,
        fireworkControl: Boolean = false,
        horizontal: Double,
        climbTicks: Int = 0,
    ) = when {
        control -> minOf(height, 3.5)
        fireworkControl -> {
            // 对方正在爬升时交会点在半途，优先拉足 10~14 格起跳落差；若双方等速同升超 22 刻则降阈破僵局。
            val oppRising = velocity.y > 0.4
            when {
                climbTicks > 22 && horizontal < 14.0 -> minOf(height, 5.5)
                counterTicks in 1..12 || horizontal < 10.0 -> minOf(height, if (oppRising) 11.0 else 9.0)
                else -> minOf(height, if (oppRising) 14.0 else 11.0)
            }
        }
        counterTicks in 1..12 -> minOf(height, 7.5)
        horizontal < 12.0 && (counterTicks > 0 || pitch > -20f) -> minOf(height, 10.0)
        counterTicks > 0 || pitch < -20f -> minOf(height, 13.0)
        else -> height
    }

    fun climb(
        eye: Vec3,
        movement: Vec3,
        yaw: Float,
        angle: Float,
        control: MaceStrikePlanner.Control?,
        fireworkControl: Boolean = false,
        climbTicks: Int = 0,
        observerBox: AABB? = null,
        tick: Int = 0,
    ): Climb {
        val delta = box.center.subtract(eye)
        val horizontal = delta.horizontalDistance()
        val aim = MaceStrikePlanner.aim(delta, yaw)
        val diving = (target.isFallFlying && pitch > 12f) || velocity.y < -0.3
        // 近距离迎面俯冲时先横移出对方航线。锁定侧向，避免交错后反向转回攻击范围。
        if (diving && counterTicks == 0 && horizontal < 16.0) {
            counterTicks = COUNTER_TICKS
            if (delta.y > 0.0) {
                evadeTicks = if (control == null && !fireworkControl) 6 else 5
                // 低空来袭时尚有水平间距，向斜后方飞可避免在起飞阶段主动迎上去。
                evadeYaw = aim.yaw + if (horizontal > 6.0 && delta.y < 10.0) 155f else 105f
            }
        }
        // 反长矛规避：仅偏转偏航角错开来向，烟花控制下保持最佳爬升俯仰角不丢高度。
        var spearDodging = false
        if (observerBox != null && evadeTicks == 0 && horizontal < 16.0 &&
            EntityPredictionManager.isThreateningWithSpear(target, observerBox, tick, rayLength = 12.0)
        ) {
            spearDodging = true
            evadeTicks = 4
            evadeYaw = aim.yaw + 65f
        }
        val rising = (target.isFallFlying && pitch < -20f) || velocity.y > 0.25
        // 双锤镜像爬升僵局：烟花控制下若长期贴身同升且处于略低位，偏航拉出打破对称。
        if (fireworkControl && rising && evadeTicks == 0 && climbTicks > 20 &&
            horizontal < 8.0 && delta.y in 0.2..4.5
        ) {
            evadeTicks = 5
            evadeYaw = aim.yaw + 90f
        }
        val evade = evadeTicks > 0 && delta.y > -2.0
        // 对方陡升时先水平接近。烟花控制下直接使用峰值爬升角快速抢高，不在下方耗时间。
        val closing = !fireworkControl && counterTicks == 0 && !diving && rising && delta.y > -2.0
        if (counterTicks > 0) counterTicks--
        if (evade) evadeTicks-- else evadeTicks = 0
        if (evade) {
            aim.yaw = evadeYaw
        } else if (fireworkControl && horizontal < 6.0) {
            // 紧贴目标正上方时略带切向盘旋，配合 -58° 峰值爬升留在目标上方并高速拉高。
            aim.yaw += 40f
        }
        aim.pitch = when {
            fireworkControl -> if (evade && !spearDodging && delta.y > 2.0) -45f else GrimFireworkBox.optimalClimbPitch(aim.yaw)
            evade -> -30f
            closing -> -10f
            else -> -(angle + 15f - horizontal.toFloat() * 4f).coerceIn(45f, 90f)
        }
        val motion = control?.let {
            val step = minOf(it.speed, 1.0, if (evade) 1.0 else horizontal)
            Vec3.directionFromRotation(0f, aim.yaw).scale(step)
                .add(0.0, if (closing) 0.0 else it.verticalSpeed, 0.0)
        }
        // 交错时水平朝向会突然反转。接近时保留横向速度，拉升时保留升力，规避时优先转向。
        val keepMomentum = when {
            evade -> false
            closing -> movement.horizontalDistanceSqr() > 1.0
            else -> movement.y > 0.7
        }
        return Climb(aim, motion, keepMomentum)
    }

    // 交会预测与出手瞄准按同一位置更新间隔采样，避免在两次同步之间多预测一段位移。
    fun nextBox(ticks: Int = 1): AABB {
        val elapsed = ticks + minOf(age, updateInterval)
        if (elapsed < updateInterval || velocity == Vec3.ZERO) return box
        return box.move(velocity.scale((elapsed - elapsed % updateInterval).toDouble()))
    }

    // 已经从上升目标下方穿过时，继续朝旧位置出手很可能在到达服务器前就超距。
    fun passed(eye: Vec3, hasSmashFall: Boolean = false): Boolean {
        val margin = when {
            hasSmashFall -> 2.2
            velocity.y > 0.0 -> 0.5
            else -> 1.5
        }
        return eye.y < box.minY - margin
    }

    fun dive(
        eye: Vec3,
        standingEye: Vec3,
        movement: Vec3,
        yaw: Float,
        reach: Double,
        lead: Int,
        boosted: Boolean,
        fireworkControl: Boolean = false,
    ): MaceStrikePlanner.Plan {
        val origin = if (fireworkControl) standingEye else eye
        val delta = box.center.subtract(origin)
        val distance = delta.length()
        val speed = if (fireworkControl && boosted) maxOf(FIREWORK_CONTROL_SPEED, movement.length()) else BOOST_SPEED
        val closingSpeed = (speed - velocity.dot(delta) / maxOf(distance, 0.01)).coerceAtLeast(1.0)
        val minLead = if (fireworkControl || distance <= reach + speed * 1.5) 0.0 else 1.0
        val meet = (distance / closingSpeed).coerceIn(minLead, MAX_PREDICTION)
        val leadOffset = velocity.scale(meet)
        // 远距或对方上升时限制预测 Y 不超过己方高度以下，避免 downOnly 截成 0° 水平悬停白白丢失下落距离。
        val rawTarget = box.center.add(
            leadOffset.x,
            if (distance > reach + speed * 2.0) leadOffset.y * DISTANT_Y_WEIGHT else leadOffset.y,
            leadOffset.z,
        )
        val diveTarget = if (fireworkControl && rawTarget.y > origin.y - 1.5) {
            Vec3(rawTarget.x, minOf(box.center.y, origin.y - 2.0), rawTarget.z)
        } else {
            rawTarget
        }
        val aim = MaceStrikePlanner.aim(diveTarget.subtract(origin), yaw)
        if (fireworkControl && aim.pitch < MIN_CONTROL_DIVE_PITCH) {
            aim.pitch = MIN_CONTROL_DIVE_PITCH
        }
        // 相向飞行可能一刻就穿过可攻击区间。逐刻判断换装/命中时机，出手前仍需重新验算射线。
        if (fireworkControl && boosted) {
            val step = Vec3.directionFromRotation(aim.pitch, aim.yaw).scale(speed)
            var nextEye = standingEye
            for (tick in 1..lead) {
                nextEye = nextEye.add(step)
                if (nextBox(tick).distanceToSqr(nextEye) <= reach * reach) {
                    return MaceStrikePlanner.Plan(aim, tick, null)
                }
            }
        } else if (movement.y < -0.3) {
            val look = if (boosted) Vec3.directionFromRotation(aim.pitch, aim.yaw) else null
            var nextEye = standingEye
            var step = movement
            for (tick in 1..lead) {
                nextEye = nextEye.add(step)
                if (nextBox(tick).distanceToSqr(nextEye) <= reach * reach) {
                    return MaceStrikePlanner.Plan(aim, tick, null)
                }
                // 换装到滑翔结束之间，残余烟花还会修正飞行方向。
                if (look != null && tick < lead) step = FlightPhysics.boost(step, look)
            }
        }
        return MaceStrikePlanner.Plan(aim, Int.MAX_VALUE, null)
    }
}
