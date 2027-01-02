package com.github.epsilon.modules.impl.combat.elytracombat.helper

import com.github.epsilon.kernel.gameplay.entity.movement.FlightPhysics
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

internal class MaceIntercept(private val target: Player) {
    data class Climb(val rotation: Rotation, val controlVelocity: Vec3?, val keepMomentum: Boolean)

    private companion object {
        // 甲飞对方每 fakeFlyInterval(最高 20) 刻才闪烁一次 fallFlying，必须留足宽限避免丢失空战追踪。
        const val SWAP_GRACE_TICKS = 24
        const val COUNTER_TICKS = 26
        const val MAX_PREDICTION = 6.0
        const val BOOST_SPEED = FlightPhysics.ROCKET_GAIN / (1.0 - FlightPhysics.ROCKET_INERTIA)
        const val FIREWORK_CONTROL_SPEED = 2.15
    }

    val updateInterval = target.type.updateInterval()
    var box = target.boundingBox
        private set

    private var lastPosition: Vec3? = null
    private var lastUpdate = 0
    private var age = 0
    private var lastGlide = 0
    private var counterTicks = 0
    private var evadeTicks = 0
    private var evadeYaw = 0f
    private var pitch = 0f
    private var velocity = Vec3.ZERO

    fun update(tick: Int): Boolean {
        val sync = target.interpolation.target()
        pitch = sync?.xRot() ?: target.xRot
        val local = target.position()
        val pos = sync?.position() ?: local
        val previous = lastPosition
        val elapsed = tick - lastUpdate
        if (pos != previous) {
            // 一次同步可能覆盖多刻。瞬移和过期样本不能作为下一次交会的速度。
            val delta = if (previous != null && elapsed in 1..5) {
                pos.subtract(previous).scale(1.0 / elapsed)
            } else {
                local.subtract(target.xOld, target.yOld, target.zOld)
            }
            velocity = if (delta.lengthSqr() > 16.0) Vec3.ZERO else delta
            lastPosition = pos
            lastUpdate = tick
        } else if (elapsed > 4) {
            velocity = Vec3.ZERO
        }
        // 对方脱鞘翅换装或处于甲飞期间，fallFlying 仅短暂为真；只要空中仍保持飞行速度就继续追踪。
        val airborneFlight = target.isFallFlying ||
                (!target.onGround() && !target.isInLiquid && !target.onClimbable() &&
                        (velocity.lengthSqr() > 0.25 || velocity.y > 0.25))
        if (airborneFlight) lastGlide = tick
        if (tick - lastGlide > SWAP_GRACE_TICKS) return false

        age = tick - lastUpdate
        box = if (pos == local) target.boundingBox else target.boundingBox.move(pos.subtract(local))
        return true
    }

    fun finishStrike() {
        counterTicks = 0
        evadeTicks = 0
    }

    // 近身交错后抢在对方再次拉升前回转。烟花控制具备瞬时转向能力，可降低俯冲高度并打破爬升僵局。
    fun diveHeight(
        height: Double,
        control: Boolean,
        fireworkControl: Boolean = false,
        horizontal: Double,
        climbTicks: Int = 0,
    ) = when {
        control -> minOf(height, 3.5)
        fireworkControl -> when {
            climbTicks > 16 && horizontal < 12.0 -> minOf(height, 2.2)
            climbTicks > 10 && horizontal < 14.0 -> minOf(height, 2.8)
            counterTicks in 1..12 || horizontal < 10.0 -> minOf(height, 3.8)
            else -> minOf(height, 5.5)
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
        val rising = (target.isFallFlying && pitch < -20f) || velocity.y > 0.25
        // 双锤镜像爬升僵局：烟花控制下若长期贴身同升且处于略低位，主动侧向拉出打破对称。
        if (fireworkControl && rising && evadeTicks == 0 && climbTicks > 18 &&
            horizontal < 8.0 && delta.y in 0.2..4.5
        ) {
            evadeTicks = 6
            evadeYaw = aim.yaw + 95f
        }
        val evade = evadeTicks > 0 && delta.y > -2.0
        // 对方陡升时先水平接近。烟花控制下贴近目标时优先陡升抢占高度差，避免双锤持续互相爬升。
        val closing = counterTicks == 0 && !diving && rising && delta.y > -2.0 &&
                !(fireworkControl && horizontal < 14.0 && delta.y < 4.0)
        if (counterTicks > 0) counterTicks--
        if (evade) evadeTicks-- else evadeTicks = 0
        if (evade) aim.yaw = evadeYaw
        aim.pitch = when {
            evade -> -30f
            closing -> -10f
            fireworkControl && horizontal < 12.0 -> -minOf(85f, maxOf(angle, 72f))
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
        val aim = MaceStrikePlanner.aim(delta.add(velocity.scale(meet)), yaw)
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
