package com.github.epsilon.modules.impl.combat.elytracombat.helper

import com.github.epsilon.kernel.gameplay.entity.movement.FlightPhysics
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.Vec3

internal class MaceIntercept(private val target: Player) {
    private companion object {
        const val SWAP_GRACE_TICKS = 6
        const val COUNTER_TICKS = 26
        const val MAX_PREDICTION = 6.0
        const val BOOST_SPEED = FlightPhysics.ROCKET_GAIN / (1.0 - FlightPhysics.ROCKET_INERTIA)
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
        // 对方脱鞘翅换装的几刻仍在空中，不能切回地面目标的水平预测。
        if (target.isFallFlying) lastGlide = tick
        if (tick - lastGlide > SWAP_GRACE_TICKS) return false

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
        age = tick - lastUpdate
        box = if (pos == local) target.boundingBox else target.boundingBox.move(pos.subtract(local))
        return true
    }

    fun finishStrike() {
        counterTicks = 0
        evadeTicks = 0
    }

    // 以设置高度为上限。对方已经转回爬升时，等到完整高度差容易再次同速上升。
    fun diveHeight(height: Double, control: Boolean) = when {
        control -> minOf(height, 3.5)
        counterTicks in 1..12 -> minOf(height, 7.5)
        counterTicks > 0 || pitch < -20f -> minOf(height, 13.0)
        else -> height
    }

    fun climb(eye: Vec3, yaw: Float, angle: Float, control: MaceStrikePlanner.Control?): MaceStrikePlanner.Plan {
        val delta = box.center.subtract(eye)
        val horizontal = delta.horizontalDistance()
        val aim = MaceStrikePlanner.aim(delta, yaw)
        val diving = pitch > 12f || velocity.y < -0.3
        // 近距离迎面俯冲时先横移出对方航线。锁定侧向，避免交错后反向转回攻击范围。
        if (diving && counterTicks == 0 && horizontal < 16.0) {
            counterTicks = COUNTER_TICKS
            if (delta.y > 0.0) {
                evadeTicks = if (control == null) 6 else 5
                // 低空来袭时尚有水平间距，向斜后方飞可避免在起飞阶段主动迎上去。
                evadeYaw = aim.yaw + if (horizontal > 6.0 && delta.y < 10.0) 155f else 105f
            }
        }
        val evade = evadeTicks > 0 && delta.y > -2.0
        // 对方陡升时先水平接近。双方都在缓升时由较高的一方拉开高度差，避免持续绕飞。
        val rising = pitch < -20f || (velocity.y > 0.25 && delta.y > -2.0)
        val closing = counterTicks == 0 && !diving && rising
        if (counterTicks > 0) counterTicks--
        if (evade) evadeTicks-- else evadeTicks = 0
        if (evade) aim.yaw = evadeYaw
        aim.pitch = when {
            evade -> -30f
            closing -> -10f
            else -> -(angle + 15f - horizontal.toFloat() * 4f).coerceIn(45f, 90f)
        }
        val motion = control?.let {
            val step = minOf(it.speed, 1.0, if (evade) 1.0 else horizontal)
            Vec3.directionFromRotation(0f, aim.yaw).scale(step)
                .add(0.0, if (closing) 0.0 else it.verticalSpeed, 0.0)
        }
        return MaceStrikePlanner.Plan(aim, Int.MAX_VALUE, motion)
    }

    // 玩家默认每两刻同步位置。刚收到新位置时，下一刻大概率还在用这个碰撞箱。
    fun nextBox() = if (age + 1 < updateInterval || velocity == Vec3.ZERO) {
        box
    } else {
        box.move(velocity.scale((age + 1).coerceAtMost(3).toDouble()))
    }

    // 已经从上升目标下方穿过时，继续朝旧位置出手很可能在到达服务器前就超距。
    fun passed(eye: Vec3): Boolean {
        val margin = if (velocity.y > 0.0) 0.5 else 1.5
        return eye.y < box.minY - margin
    }

    fun dive(
        eye: Vec3,
        standingEye: Vec3,
        movement: Vec3,
        yaw: Float,
        reach: Double,
        lead: Int
    ): MaceStrikePlanner.Plan {
        val delta = box.center.subtract(eye)
        val closingSpeed = (BOOST_SPEED + velocity.y).coerceAtLeast(1.0)
        val meet = (delta.length() / closingSpeed).coerceIn(1.0, MAX_PREDICTION)
        val aim = MaceStrikePlanner.aim(delta.add(velocity.scale(meet)), yaw)
        // 相向飞行可能一刻就穿过可攻击区间。逐刻判断换装时机，出手前仍需重新验算射线。
        if (movement.y < -0.3) {
            for (tick in 1..lead) {
                val nextEye = standingEye.add(movement.scale(tick.toDouble()))
                val future = box.move(velocity.scale(tick + 1.0))
                if (future.distanceToSqr(nextEye) <= reach * reach) {
                    return MaceStrikePlanner.Plan(aim, tick, null)
                }
            }
        }
        return MaceStrikePlanner.Plan(aim, Int.MAX_VALUE, null)
    }
}
