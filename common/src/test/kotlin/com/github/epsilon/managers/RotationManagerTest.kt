package com.github.epsilon.managers

import com.github.epsilon.events.impl.AfterSendPositionEvent
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.events.impl.RespawnEvent
import com.github.epsilon.events.impl.UseItemEvent
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import net.minecraft.network.protocol.game.ServerboundUseItemPacket
import net.minecraft.world.InteractionHand.MAIN_HAND
import net.minecraft.world.InteractionHand.OFF_HAND
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class RotationManagerTest {
    @AfterTest
    fun reset() {
        RespawnEvent().post()
    }

    @Test
    fun itemUseKeepsBothHandsAndMovementAlignedUntilPositionUpdate() {
        RotationManager.updateActive(true)
        RotationManager.rotations = Rotation(372.25f, -45.5f)
        val use = UseItemEvent(0f, 0f).apply { post() }
        val first = ServerboundUseItemPacket(MAIN_HAND, 7, use.yaw, use.pitch)
        PacketEvent.Send(first).post()

        // 玩家 tick 中模块再次指定转向，副手也可能直接发包。
        RotationManager.updateSmoothed(false)
        RotationManager.rotations = Rotation(60f, 30f)
        val second = PacketEvent.Send(ServerboundUseItemPacket(OFF_HAND, 8, 60f, 30f))
        second.post()
        assertEquals(ServerboundUseItemPacket(OFF_HAND, 8, 372.25f, -45.5f), second.packet)
        assertEquals(first.yRot, RotationManager.rotations.yaw)
        assertEquals(first.xRot, RotationManager.rotations.pitch)

        AfterSendPositionEvent().post()
        val next = UseItemEvent(0f, 0f).apply { post() }
        assertEquals(60f, next.yaw)
        assertEquals(30f, next.pitch)
    }

    @Test
    fun cancelledUseAndSkippedPositionDoNotCarryRotationForward() {
        RotationManager.updateActive(true)
        RotationManager.rotations = Rotation(10f, 20f)
        val packet = ServerboundUseItemPacket(OFF_HAND, 1, 90f, 45f)
        PacketEvent.Send(packet).apply { cancel() }.post()
        assertEquals(10f, RotationManager.rotations.yaw)

        PacketEvent.Send(packet).post()
        assertEquals(90f, RotationManager.rotations.yaw)
        ClientTickEvent.Post().post()
        assertEquals(10f, RotationManager.rotations.yaw)
    }
}
