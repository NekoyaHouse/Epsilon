package com.github.epsilon.modules.impl.movement.elytrafly

import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.events.impl.SendPositionEvent
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.impl.render.FreeCamera
import com.github.epsilon.settings.group
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
import net.minecraft.world.phys.Vec3
import kotlin.math.atan2

internal class GrimControlElytraFly(private val host: ElytraFly) {
    private enum class FlipFlop {
        Full,
        WithFirework,
        None
    }

    private val selected get() = host.mode == ElytraFly.FlyMode.GrimControl
    private val group = host.settingGroup("Grim Control")
    private val inventory by host.boolSetting("Inventory", true, { selected }).group(group)
    private val upAngle by host.doubleSetting("Up Angle", 45.0, 0.0..90.0, 0.1, { selected }).group(group)
    private val downAngle by host.doubleSetting("Down Angle", 20.0, 0.0..90.0, 0.1, { selected }).group(group)
    private val flipMode by host.enumSetting("Flip Flop Mode", FlipFlop.None, { selected }).group(group)
    private val packetGap by host.intSetting("Packet Gap", 20, 0..100, 1, {
        selected && flipMode != FlipFlop.Full
    }).group(group)

    private var flip = false
    private var yawOffset = false
    private var moving = false
    private var stillTicks = 0
    private var sending: SendPositionEvent? = null
    var still = false
        private set
    var paused = false
        private set
    private val alternating
        get() = when (flipMode) {
            FlipFlop.Full -> true
            FlipFlop.WithFirework -> host.hasFirework
            FlipFlop.None -> false
        }

    fun reset() {
        flip = false
        yawOffset = false
        moving = false
        paused = false
        still = false
        stillTicks = 0
        sending = null
    }

    context(nn: NonNullContext)
    private fun direction(): Rotation? {
        if (FreeCamera.isEnabled) return null
        val keys = nn.mc.options
        val forward = keys.keyUp.isDown.compareTo(keys.keyDown.isDown)
        val left = keys.keyLeft.isDown.compareTo(keys.keyRight.isDown)
        val horizontal = forward != 0 || left != 0
        val pitch = when {
            keys.keyShift.isDown -> if (horizontal) downAngle.toFloat() else 90f
            keys.keyJump.isDown -> if (horizontal) -upAngle.toFloat() else -90f
            horizontal -> 0f
            else -> return null
        }
        val offset = Math.toDegrees(atan2(-left.toDouble(), forward.toDouble())).toFloat()
        return Rotation(nn.player.yRot + offset, pitch)
    }

    context(nn: NonNullContext)
    fun tick() {
        if (host.isCombatPiloting()) {
            reset()
            return
        }
        val wasStill = still
        val target = direction()
        still = target == null
        // 起步要等烟花附着。连续飞行时允许两枚烟花之间短暂断开助推。
        moving = !still && (moving || host.hasFirework)
        paused = !moving && !alternating
        stillTicks = if (paused) stillTicks + 1 else 0
        if (still && paused) return

        val rotation = target ?: Rotation(if (flip) 0f else 180f, 0f).also { flip = !flip }
        RotationManager.setRotations(rotation, 360.0, RotationPriority.High)
        if (!host.hasFirework && !host.withinFireworkTimeframe()) {
            host.tryRocket(inventory)
        } else if (!still && wasStill && host.hasFirework) {
            val active = RotationManager.getRotation()
            nn.player.deltaMovement = Vec3.directionFromRotation(active.pitch, active.yaw).scale(1.7 * host.rocketSpeed)
        }
    }

    // 仅补全 LocalPlayer.sendPosition 产生的移动包，不改传送确认或其他模块的主动发包。
    fun beginPosition(event: SendPositionEvent) {
        sending = event
        yawOffset = !yawOffset
        if (yawOffset) event.yaw += 0.0001f
    }

    fun endPosition() {
        sending = null
    }

    fun movement(event: PacketEvent.Send, packet: ServerboundMovePlayerPacket) {
        val position = sending ?: return
        if (paused && stillTicks < packetGap) {
            event.cancel()
            return
        }
        stillTicks = 0
        event.packet = ServerboundMovePlayerPacket.PosRot(
            packet.getX(position.x), packet.getY(position.y), packet.getZ(position.z),
            packet.getYRot(position.yaw), packet.getXRot(position.pitch),
            packet.isOnGround, packet.horizontalCollision(),
        )
    }
}
