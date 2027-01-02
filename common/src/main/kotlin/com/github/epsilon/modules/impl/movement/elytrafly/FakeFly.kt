package com.github.epsilon.modules.impl.movement.elytrafly

import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.kernel.network.NetworkUtils
import com.github.epsilon.managers.NotificationManager
import com.github.epsilon.modules.impl.combat.elytracombat.helper.ElytraEquipment
import net.minecraft.client.multiplayer.ClientPacketListener
import net.minecraft.network.protocol.common.ClientboundPingPacket
import net.minecraft.network.protocol.common.ServerboundPongPacket
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.player.Input
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.item.Items

internal class FakeFly(private val host: ElytraFly, private val equipment: ElytraEquipment) {
    private class Deployment(val playerId: Int, val tick: Int) {
        @Volatile
        var cleared: Clear? = null
    }

    private class Clear(val ping: Int?)
    private class QueuedRocket(val slot: Int, val deadline: Int)

    @Volatile
    private var deployment: Deployment? = null

    @Volatile
    private var lastPing: Int? = null
    private var lastPong: Int? = null
    private val held = ArrayDeque<ServerboundPongPacket>()
    private var owner: ClientPacketListener? = null
    private var equippedAt: Int? = null
    private var pending = false
    private var jumpPressed = false
    private var airTicks = 0
    private var queued: QueuedRocket? = null
    private var autoRocket = false
    private var lastFailMs = 0L

    val gliding get() = deployment != null
    val equipping get() = equippedAt != null
    val heldPongCount get() = held.size
    val deploymentTick get() = deployment?.tick
    val serverCleared get() = deployment?.cleared != null
    val hasQueuedRocket get() = queued != null

    fun isDeployedThisTick(now: Int) = deployment?.tick == now

    fun canSmash(now: Int): Boolean {
        val current = deployment ?: return false
        if (equipping || current.tick == now) return false
        return current.cleared != null || now - current.tick >= 2
    }

    fun queueRocket(slot: Int, now: Int): Boolean {
        if (!pending && !gliding) return false
        queued = QueuedRocket(slot, now + 20)
        return true
    }

    fun reset(flush: Boolean) {
        deployment = null
        equippedAt = null
        if (flush) {
            restoreJump()
            release()
            if (equipment.hasSwap) runSafe { equipment.restoreOriginal() }
        } else {
            jumpPressed = false
            held.clear()
            equipment.clear()
        }
        owner = null
        pending = false
        airTicks = 0
        queued = null
        autoRocket = false
        lastPing = null
        lastPong = null
    }

    // 收包可能发生在网络线程。只发布对应本次展开的同步标志，换装和队列都留在主线程。
    fun receive(event: PacketEvent.Receive) {
        when (val packet = event.packet) {
            is ClientboundPingPacket -> lastPing = packet.id
            is ClientboundSetEntityDataPacket -> {
                val current = deployment ?: return
                if (packet.id != current.playerId || current.cleared != null) return
                // Entity 的首个同步字段 DATA_SHARED_FLAGS_ID，位 7 为 FLAG_FALL_FLYING。
                val flags = packet.packedItems.firstOrNull { it.id == 0 }?.value as? Byte ?: return
                if (flags.toInt() and (1 shl 7) == 0) current.cleared = Clear(lastPing)
            }
        }
    }

    fun pong(packet: ServerboundPongPacket): Boolean {
        val clear = deployment?.cleared
        if (held.isEmpty() && (clear == null || clear.ping != null && clear.ping != packet.id)) {
            lastPong = packet.id
            return false
        }
        held.addLast(packet)
        return true
    }

    fun onCorrection() {
        val resume = gliding || pending
        reset(true)
        pending = resume
    }

    private fun release() {
        if (held.isEmpty()) return
        val connection = owner
        if (connection != null && connection === NonNullContext.instance?.connection && connection.connection.isConnected) {
            while (held.isNotEmpty()) NetworkUtils.sendPacketNoEvent(held.removeFirst())
        }
        held.clear()
    }

    // sendChanges 在玩家移动之后才同步输入。保留这一刻的跳跃，下一刻再还原真实输入。
    private fun Input.withJump(down: Boolean) = Input(forward, backward, left, right, down, shift, sprint)

    fun keepJump(event: PacketEvent.Send, packet: ServerboundPlayerInputPacket) {
        if (jumpPressed && !packet.input.jump) event.packet = ServerboundPlayerInputPacket(packet.input.withJump(true))
    }

    private fun restoreJump() {
        if (!jumpPressed) return
        jumpPressed = false
        val context = NonNullContext.instance ?: return
        if (owner !== context.connection || !context.connection.connection.isConnected) return
        val real = context.player.lastSentInput
        if (!real.jump) context.connection.send(ServerboundPlayerInputPacket(real))
    }

    context(nn: NonNullContext)
    private fun startGlide() {
        nn.player.startFallFlying()
        val last = nn.player.lastSentInput
        if (last.jump) nn.connection.send(ServerboundPlayerInputPacket(last.withJump(false)))
        nn.connection.send(
            ServerboundPlayerCommandPacket(
                nn.player,
                ServerboundPlayerCommandPacket.Action.START_FALL_FLYING
            )
        )
        nn.connection.send(ServerboundPlayerInputPacket(last.withJump(true)))
        jumpPressed = true
    }

    context(nn: NonNullContext)
    fun defer(hand: InteractionHand): Boolean {
        if (!pending && !gliding || deployment?.tick == nn.player.tickCount) return false
        if (!nn.player.getItemInHand(hand).`is`(Items.FIREWORK_ROCKET)) return false
        val slot = if (hand == InteractionHand.OFF_HAND) Inventory.SLOT_OFFHAND else nn.player.inventory.selectedSlot
        queued = QueuedRocket(slot, nn.player.tickCount + 20)
        return true
    }

    context(nn: NonNullContext)
    fun readyForRocket(): Boolean {
        autoRocket = deployment?.tick != nn.player.tickCount
        return !autoRocket
    }

    context(nn: NonNullContext)
    fun tick(request: Boolean, suppressRedeploy: Boolean = false) {
        restoreJump()
        val player = nn.player
        val now = player.tickCount
        if (player.onGround()) {
            reset(true)
            return
        }
        airTicks++
        if (request) pending = true
        val current = deployment
        if (!pending && current == null) return
        if (queued?.let { now > it.deadline } == true) queued = null
        if (current != null && !equipping) {
            val age = now - current.tick
            val clear = current.cleared
            val ready = clear != null && (held.isNotEmpty() || clear.ping == null)
            val exposed = clear?.ping != null && clear.ping == lastPong
            val due = !suppressRedeploy && age >= host.fakeFlyInterval + if (ready) 0 else 24
            val rocketDue = !suppressRedeploy && ready && (queued != null || autoRocket)
            autoRocket = false
            if (age > host.fakeFlyInterval + 8 && held.isNotEmpty()) release()
            if (age < 2 || !due && !exposed && !rocketDue) return
        }
        val since = equippedAt
        if (since == null) {
            if (airTicks < 2 || equipment.hasSwap || !equipment.canSwap() || player.isUsingItem) return
            if (player.getItemBySlot(EquipmentSlot.CHEST).`is`(Items.ELYTRA)) {
                fail(EpsilonTranslations.ElytraFly.REMOVE_ELYTRA.getTranslatedName())
                return
            }
            release()
            if (!equipment.equipElytra(temporaryWear = true)) {
                fail(EpsilonTranslations.ElytraFly.NEED_ELYTRA.getTranslatedName())
                return
            }
            owner = nn.connection
            equippedAt = now
        } else if (now - since >= 20 || !equipment.wearingElytra() || !equipment.canSwap() || player.isUsingItem) {
            reset(true)
            return
        }
        // 原版换装当刻即可起飞，依赖滑翔属性的连接须等服务端同步后才能换回胸甲。
        if (!player.canGlide()) return
        try {
            release()
            deployment = Deployment(player.id, now)
            pending = false
            startGlide()
        } finally {
            equippedAt = null
            equipment.restoreOriginal()
        }
        val rocket = queued ?: return
        queued = null
        if (player.inventory.getItem(rocket.slot).`is`(Items.FIREWORK_ROCKET)) {
            host.useRocket(rocket.slot, useViaPosRot = host.shouldUseViaPosRotForRocket())
        }
    }

    private fun fail(message: String) {
        val now = net.minecraft.util.Util.getMillis()
        if (host.isEnabled) {
            NotificationManager.error(host.translatedName, message)
            host.isEnabled = false
        } else if (now - lastFailMs >= 2000L) {
            lastFailMs = now
            NotificationManager.error(host.translatedName, message)
        }
        pending = false
    }
}
