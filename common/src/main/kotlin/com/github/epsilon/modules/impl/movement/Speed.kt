package com.github.epsilon.modules.impl.movement

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.LevelUpdateEvent
import com.github.epsilon.events.impl.MoveEvent
import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.kernel.gameplay.movement.MovementUtils.forward
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.TimerManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.core.BlockPos
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket
import net.minecraft.util.Mth
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.level.block.Blocks
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.hypot

object Speed : Module("Speed", Category.MOVEMENT) {

    private val damageBoost by boolSetting("Damage Boost", true)
    private val strict by boolSetting("Strict", true)
    private val useTimer by boolSetting("Use Timer", true)
    private val burrowDetect by boolSetting("Burrow Detect", true)

    private var stage = Stage.Jump
    private var ticks = 0
    private var speed = BASE_SPEED
    private var distance = 0.0
    private var timerActive = false
    private val pendingBoost = AtomicReference<Double?>()

    private const val BASE_SPEED = 0.2873
    private const val TIMER_FACTOR = 1.088f

    private enum class Stage {
        Jump,
        Slowdown,
        Decay
    }

    init {
        onEnable {
            resetMovement()
        }

        onDisable {
            resetMovement()
        }

        safeEventHandler<PacketEvent.Receive>(EventPriority.HIGHEST) { event ->
            val packet = event.packet as? ClientboundSetEntityMotionPacket ?: return@safeEventHandler
            if (packet.id == player.id && damageBoost) {
                pendingBoost.set(packet.movement.horizontalDistance())
            }
        }

        safeEventHandler<PlayerTickEvent.Post> {
            distance = hypot(player.x - player.xo, player.z - player.zo)
            if (player.isPassenger) updateTimer(false)
        }

        safeEventHandler<MoveEvent> { event ->
            if (event.isCancelled || player.abilities.flying || player.isFallFlying || player.foodData.foodLevel <= 6) {
                updateTimer(false)
                return@safeEventHandler
            }

            event.cancel()
            val moving = player.isMoving
            updateTimer(moving && useTimer)
            if (!moving) {
                event.x = 0.0
                event.z = 0.0
                return@safeEventHandler
            }

            updateSpeed(event)
            val [x, z] = forward(speed)
            event.x = x
            event.z = z
        }
    }

    private fun NonNullContext.updateSpeed(event: MoveEvent) {
        val speedFactor = player.getEffect(MobEffects.SPEED)?.let { 1.0 + 0.2 * (it.amplifier + 1) } ?: 1.0
        val slowFactor = player.getEffect(MobEffects.SLOWNESS)?.let { 1.0 + 0.2 * (it.amplifier + 1) } ?: 1.0
        val minimum = BASE_SPEED * speedFactor
        val motion = player.deltaMovement

        speed = when {
            stage == Stage.Jump && player.onGround() -> {
                event.y = 0.3999999463558197 + player.jumpBoostPower
                player.setDeltaMovement(motion.x, event.y, motion.z)
                stage = Stage.Slowdown
                speed * 2.149
            }
            stage == Stage.Slowdown -> {
                stage = Stage.Decay
                distance - 0.66 * (distance - minimum)
            }
            else -> {
                if (player.verticalCollision || !level.noBlockCollision(player, player.boundingBox.move(0.0, motion.y, 0.0))) {
                    stage = Stage.Jump
                }
                distance - distance / 159.0
            }
        }

        val limited = strict || player.input.moveVector.y < 1.0f
        val cap = if (limited) {
            if (ticks > 25) 0.465 else 0.44
        } else {
            if (ticks > 25) 0.576 else 0.57
        }
        ticks = (ticks + 1) % 52
        speed = speed.coerceAtLeast(minimum).coerceAtMost(cap * speedFactor / slowFactor)

        val boost = pendingBoost.getAndSet(null)
        if (damageBoost && boost != null) speed += boost
        if (burrowDetect && isInBurrow()) speed = BASE_SPEED * 0.1f
    }

    private fun NonNullContext.isInBurrow(): Boolean {
        val box = player.boundingBox
        val y = player.blockY
        val feet = BlockPos.betweenClosed(
            Mth.floor(box.minX), y, Mth.floor(box.minZ),
            Mth.floor(box.maxX), y, Mth.floor(box.maxZ)
        )
        return feet.any { pos ->
            box.intersects(pos) && when (level.getBlockState(pos).block) {
                Blocks.OBSIDIAN, Blocks.CRYING_OBSIDIAN -> true
                else -> false
            }
        }
    }

    private fun updateTimer(active: Boolean) {
        if (active) {
            TimerManager.set(TIMER_FACTOR)
        } else if (timerActive && TimerManager.get() == TIMER_FACTOR) {
            TimerManager.reset()
        }
        timerActive = active
    }

    private fun resetMovement() {
        updateTimer(false)
        stage = Stage.Jump
        ticks = 0
        speed = BASE_SPEED
        distance = 0.0
        pendingBoost.set(null)
    }

}
