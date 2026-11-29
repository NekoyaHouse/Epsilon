package com.github.epsilon.modules.impl.combat

import com.github.epsilon.assets.i18n.TranslateComponent
import com.github.epsilon.elements.impl.notification.NotificationMode
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.impl.TotemPopEvent
import com.github.epsilon.kernel.client.ChatUtils
import com.github.epsilon.managers.NotificationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.player.Player
import com.github.epsilon.assets.i18n.EpsilonTranslations.PopCounter as PopCounterTranslations

object PopCounter : Module("Pop Counter", Category.COMBAT) {
    private val ignoreSelf by boolSetting("Ignore Self", true)
    private val chat by boolSetting("Chat", true)
    private val notificationHud by boolSetting("Notification HUD", true)

    init {
        handler<TotemPopEvent.Pop> { event ->
            val translation = if (event.count == 1) PopCounterTranslations.POP_ONE else PopCounterTranslations.POP
            notify(event.player, event.count, translation, NotificationMode.Info)
        }

        handler<TotemPopEvent.Death> { event ->
            val translation = if (event.count == 1) PopCounterTranslations.DEATH_ONE else PopCounterTranslations.DEATH
            notify(event.player, event.count, translation, NotificationMode.Warning)
        }
    }

    private fun notify(player: Player, count: Int, translation: TranslateComponent, mode: NotificationMode) {
        if (ignoreSelf && player === mc.player) return
        if (!chat && !notificationHud) return
        val hash = "$name-${player.uuid}-PopCounter".hashCode()
        val countColor = if (mode == NotificationMode.Warning) ChatFormatting.RED else ChatFormatting.GOLD
        val message = Component.translatableWithFallback(
            translation.getFullKey(),
            translation.getTranslatedName(),
            Component.literal(player.name.string).withStyle(ChatFormatting.AQUA),
            Component.literal(count.toString()).withStyle(countColor),
        )
        if (chat) ChatUtils.sendMessage(message, hash)
        if (notificationHud) {
            NotificationManager.notifyHud(translatedName, message.string, mode, hash)
        }
    }
}
