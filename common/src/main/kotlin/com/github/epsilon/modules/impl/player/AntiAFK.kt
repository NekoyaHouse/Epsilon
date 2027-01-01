package com.github.epsilon.modules.impl.player

import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.KeyboardInputEvent
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.events.impl.RespawnEvent
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.managers.NotificationManager
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.group
import net.minecraft.SharedConstants.TICKS_PER_SECOND
import net.minecraft.util.StringUtil
import net.minecraft.world.entity.player.Inventory
import kotlin.random.Random

object AntiAFK : Module("Anti AFK", Category.PLAYER) {

    private enum class SpinMode {
        Server,
        Client
    }

    private val sgActions = settingGroup("Actions")
    private val sgMessages = settingGroup("Messages")

    private val jump by boolSetting("Jump", true).group(sgActions)
    private val swing by boolSetting("Swing", false).group(sgActions)
    private val sneak by boolSetting("Sneak", false, onChanged = { sneakTicks = 0 }).group(sgActions)
    private val sneakTime by intSetting("Sneak Time", 5, 1..10, 1, { sneak }).group(sgActions)
    private val strafe by boolSetting("Strafe", false, onChanged = { strafeTicks = 0 }).group(sgActions)
    private val spin by boolSetting("Spin", true, onChanged = { lastYaw = null }).group(sgActions)
    private val spinMode by enumSetting("Spin Mode", SpinMode.Server, { spin }).group(sgActions)
    private val spinSpeed by intSetting("Speed", 7, 0..10, 1, { spin }).group(sgActions)
    private val pitch by intSetting("Pitch", 0, -90..90, 1, { spin && spinMode == SpinMode.Server }).group(sgActions)
    private val switchHotbar by boolSetting("Switch Hotbar", false, onChanged = { hotbarTicks = 0 }).group(sgActions)
    private val switchDelay by intSetting("Switch Delay", 5, 1..30, 1, { switchHotbar }).group(sgActions)
    private val randomHotbarSlot by boolSetting("Random Slot", true, { switchHotbar }).group(sgActions)

    private var sendMessages by boolSetting("Send Messages", false, onChanged = { messageTicks = 0 }).group(sgMessages)
    private val randomMessage by boolSetting("Random", false, { sendMessages }).group(sgMessages)
    private val delay by intSetting("Delay", 15, 0..30, 1, { sendMessages }).group(sgMessages)
    private val messages by stringListSetting(
        "Message List",
        listOf("Meteor on top!", "Meteor on crack!"),
        { sendMessages }).group(sgMessages)

    private var sneakTicks = 0
    private var strafeTicks = 0
    private var lastYaw: Float? = null
    private var hotbarTicks = 0L
    private var messageTicks = 0L
    private var messageIndex = 0

    init {
        onEnable {
            if (sendMessages && messages.isEmpty()) {
                sendMessages = false
                runSafe {
                    NotificationManager.warning(
                        translatedName,
                        EpsilonTranslations.AntiAFK.EMPTY_MESSAGES.getTranslatedName()
                    )
                }
            }
        }

        onDisable {
            resetTimers()
        }

        handler<GameLeftEvent> {
            resetTimers()
        }

        handler<RespawnEvent> {
            resetTimers()
        }

        safeEventHandler<KeyboardInputEvent>(EventPriority.HIGHEST) { event ->
            if (jump && player.onGround() && Random.nextInt(99) == 0) event.jump = true

            if (sneak) {
                if (sneakTicks < sneakTime.coerceAtLeast(1)) {
                    event.sneak = true
                    sneakTicks++
                } else if (Random.nextInt(99) == 0) {
                    sneakTicks = 0
                }
            }

            if (strafe && event.strafe == 0f) {
                val duration = TICKS_PER_SECOND + 1
                event.strafe = if (strafeTicks < duration) 1f else -1f
                strafeTicks = (strafeTicks + 1) % (2 * duration)
            }
        }

        safeEventHandler<PlayerTickEvent.Pre>(EventPriority.LOWEST) {
            if (swing && Random.nextInt(99) == 0) SwingMode.Both.attackSwing(player.usedItemHand)

            if (spin) {
                val yaw = (lastYaw ?: player.yRot) + spinSpeed
                lastYaw = yaw
                when (spinMode) {
                    SpinMode.Client -> player.yRot = yaw
                    SpinMode.Server -> RotationManager.setRotations(
                        Rotation(yaw, pitch.coerceIn(-90, 90).toFloat()),
                        360.0,
                        RotationPriority.Lowest
                    )
                }
            }

            if (switchHotbar && hotbarTicks++ >= switchDelay.coerceAtLeast(1).toLong() * TICKS_PER_SECOND) {
                hotbarTicks = 0
                val size = Inventory.getSelectionSize()
                val offset = if (randomHotbarSlot) Random.nextInt(1, size) else 1
                InvUtils.swap((player.inventory.selectedSlot + offset) % size, false)
            }

            if (sendMessages && messages.isNotEmpty() && messageTicks++ >= delay.toLong() * TICKS_PER_SECOND) {
                messageTicks = 0
                sendNextMessage()
            }
        }
    }

    private fun NonNullContext.sendNextMessage() {
        val entries = messages
        messageIndex = when {
            randomMessage -> Random.nextInt(entries.size)
            messageIndex >= entries.lastIndex -> 0
            else -> messageIndex + 1
        }
        val message = StringUtil.trimChatMessage(StringUtil.filterText(entries[messageIndex]).trim())
        if (message.isEmpty() || message == "/") return

        mc.gui.hud.chat.addRecentChat(message)
        if (message.startsWith('/')) connection.sendCommand(message.substring(1))
        else connection.sendChat(message)
    }

    private fun resetTimers() {
        sneakTicks = 0
        strafeTicks = 0
        lastYaw = null
        hotbarTicks = 0
        messageTicks = 0
        messageIndex = 0
    }

}
