package com.github.epsilon.modules.impl.player

import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.assets.i18n.TranslateComponent
import com.github.epsilon.elements.impl.notification.NotificationMode
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
import com.github.epsilon.kernel.client.ChatUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.managers.NotificationManager
import com.github.epsilon.managers.sound.SoundKey
import com.github.epsilon.managers.sound.SoundManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.group
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl
import net.minecraft.world.phys.Vec3
import java.util.*
import java.util.concurrent.ConcurrentLinkedDeque

object Notifier : Module("Notifier", Category.PLAYER) {

    private enum class Event {
        Spawn,
        Despawn,
        Both,
    }

    private enum class JoinLeaveModes {
        None,
        Joins,
        Leaves,
        Both,
    }

    private enum class SoundMode {
        Vanilla,
        AddEntity,
    }

    private enum class NotifyMode {
        Chat,
        Notification,
        Both,
    }

    private val sgTotemPops = settingGroup("Totem Pops")
    private val sgVisualRange = settingGroup("Visual Range")
    private val sgPearl = settingGroup("Pearl")
    private val sgJoinsLeaves = settingGroup("Joins / Leaves")

    // Totem Pops
    private val totemPops by boolSetting("Totem Pops", true).group(sgTotemPops)
    private val totemNotifyMode by enumSetting(
        "Totem Notify Mode",
        NotifyMode.Both,
        { totemPops },
    ).group(sgTotemPops)
    private val totemsDistanceCheck by boolSetting("Distance Check", false, { totemPops }).group(sgTotemPops)
    private val totemsDistance by intSetting(
        "Player Radius",
        30,
        1..100,
        1,
        { totemPops && totemsDistanceCheck },
    ).group(sgTotemPops)
    private val totemsIgnoreOwn by boolSetting("Totem Ignore Own", false, { totemPops }).group(sgTotemPops)
    private val totemsIgnoreFriends by boolSetting("Totem Ignore Friends", false, { totemPops }).group(sgTotemPops)
    private val totemsIgnoreOthers by boolSetting("Totem Ignore Others", false, { totemPops }).group(sgTotemPops)

    // Visual Range
    private val visualRange by boolSetting("Visual Range", false).group(sgVisualRange)
    private val visualRangeNotifyMode by enumSetting(
        "Visual Range Notify Mode",
        NotifyMode.Both,
        { visualRange },
    ).group(sgVisualRange)
    private val event by enumSetting("Event", Event.Both, { visualRange }).group(sgVisualRange)
    private val entities = entityTypeListSetting(
        "Entities",
        listOf(EntityTypes.PLAYER),
        { visualRange },
    ).group(sgVisualRange)
    private val visualRangeIgnoreFriends by boolSetting(
        "Visual Range Ignore Friends",
        true,
        { visualRange },
    ).group(sgVisualRange)
    private val visualRangeIgnoreFakes by boolSetting(
        "Ignore Fake Players",
        true,
        { visualRange },
    ).group(sgVisualRange)
    private val visualMakeSound by boolSetting("Sound", true, { visualRange }).group(sgVisualRange)
    private val visualSoundMode by enumSetting(
        "Sound Mode",
        SoundMode.Vanilla,
        { visualRange && visualMakeSound },
    ).group(sgVisualRange)

    // Pearl
    private val pearl by boolSetting("Pearl", true).group(sgPearl)
    private val pearlNotifyMode by enumSetting(
        "Pearl Notify Mode",
        NotifyMode.Chat,
        { pearl },
    ).group(sgPearl)
    private val pearlIgnoreOwn by boolSetting("Pearl Ignore Own", false, { pearl }).group(sgPearl)
    private val pearlIgnoreFriends by boolSetting("Pearl Ignore Friends", false, { pearl }).group(sgPearl)

    // Joins/Leaves
    private val joinsLeavesMode by enumSetting("Player Joins/Leaves", JoinLeaveModes.None).group(sgJoinsLeaves)
    private val joinsLeavesNotifyMode by enumSetting(
        "Joins/Leaves Notify Mode",
        NotifyMode.Both,
        { joinsLeavesMode != JoinLeaveModes.None },
    ).group(sgJoinsLeaves)
    private val notificationDelay by intSetting(
        "Notification Delay",
        0,
        0..1000,
        1,
        { joinsLeavesMode != JoinLeaveModes.None },
    ).group(sgJoinsLeaves)
    private val simpleNotifications by boolSetting(
        "Simple Notifications",
        true,
        { joinsLeavesMode != JoinLeaveModes.None },
    ).group(sgJoinsLeaves)

    private var timer = 0

    @Volatile
    private var loginPacket = true

    private val chatIdMap = Object2IntOpenHashMap<UUID>()
    private val pearlStartPosMap = Int2ObjectOpenHashMap<Vec3>()
    private val messageQueue = ConcurrentLinkedDeque<QueuedMessage>()
    private val random = Random()

    init {
        onEnable {
            clearChatIds()
            pearlStartPosMap.clear()
            timer = 0
            messageQueue.clear()
            loginPacket = mc.level == null
        }

        onDisable {
            timer = 0
            messageQueue.clear()
        }

        handler<GameJoinedEvent> {
            timer = 0
            clearChatIds()
            messageQueue.clear()
            pearlStartPosMap.clear()
        }

        handler<GameLeftEvent>(alwaysListening = true) {
            loginPacket = true
            timer = 0
            clearChatIds()
            messageQueue.clear()
            pearlStartPosMap.clear()
        }

        handler<LevelUpdateEvent> {
            clearChatIds()
            pearlStartPosMap.clear()
        }

        safeEventHandler<ClientEntityEvent.Added> { e ->
            val entity = e.entity
            if (entity.uuid != player.uuid && entities.contains(entity.type) && visualRange && event != Event.Despawn) {
                if (entity is Player) {
                    if ((!visualRangeIgnoreFriends || !FriendManager.isFriend(entity)) &&
                        (!visualRangeIgnoreFakes || !isFakePlayer(entity))
                    ) {
                        sendNotification(
                            visualRangeNotifyMode,
                            renderTemplate(
                                EpsilonTranslations.Notifier.VISUAL_RANGE_ENTER,
                                mapOf("name" to highlight(entity.name.string)),
                            ),
                            NotificationMode.Warning,
                            chatId = visualRangeChatId(entity),
                        )

                        if (visualMakeSound) {
                            playVisualRangeSound()
                        }
                    }
                } else {
                    sendNotification(
                        visualRangeNotifyMode,
                        renderTemplate(
                            EpsilonTranslations.Notifier.ENTITY_SPAWNED,
                            mapOf(
                                "entity" to highlight(entity.type.description.string),
                                "coords" to formatCoords(entity.position()),
                            ),
                        ),
                        NotificationMode.Info,
                    )
                }
            }

            if (pearl && entity is ThrownEnderpearl) {
                pearlStartPosMap.put(entity.id, entity.position())
            }
        }

        safeEventHandler<ClientEntityEvent.Removed> { e ->
            val entity = e.entity
            if (entity.uuid != player.uuid && entities.contains(entity.type) && visualRange && event != Event.Spawn) {
                if (entity is Player) {
                    if ((!visualRangeIgnoreFriends || !FriendManager.isFriend(entity)) &&
                        (!visualRangeIgnoreFakes || !isFakePlayer(entity))
                    ) {
                        sendNotification(
                            visualRangeNotifyMode,
                            renderTemplate(
                                EpsilonTranslations.Notifier.VISUAL_RANGE_LEAVE,
                                mapOf("name" to highlight(entity.name.string)),
                            ),
                            NotificationMode.Info,
                            chatId = visualRangeChatId(entity),
                        )

                        if (visualMakeSound) {
                            playVisualRangeSound()
                        }
                    }
                } else {
                    sendNotification(
                        visualRangeNotifyMode,
                        renderTemplate(
                            EpsilonTranslations.Notifier.ENTITY_DESPAWNED,
                            mapOf(
                                "entity" to highlight(entity.type.description.string),
                                "coords" to formatCoords(entity.position()),
                            ),
                        ),
                        NotificationMode.Info,
                    )
                }
            }

            if (pearl) {
                val thrownPos = pearlStartPosMap.remove(entity.id)
                if (thrownPos != null && entity is ThrownEnderpearl) {
                    val owner = entity.owner
                    if (owner is Player) {
                        val travelled = thrownPos.distanceTo(entity.position())
                        if ((!FriendManager.isFriend(owner) || !pearlIgnoreFriends) &&
                            (owner !== player || !pearlIgnoreOwn)
                        ) {
                            val blockPos = entity.blockPosition()
                            val distanceText = String.format(Locale.ROOT, "%.1f", entity.distanceTo(player))
                            val travelledText = String.format(Locale.ROOT, "%.1f", travelled)
                            val details = renderTemplate(
                                EpsilonTranslations.Notifier.PEARL_LANDED_DETAILS,
                                mapOf(
                                    "distance" to highlight(distanceText),
                                    "travelled" to highlight(travelledText),
                                ),
                                defaultColor = ChatFormatting.WHITE,
                            )
                            sendNotification(
                                pearlNotifyMode,
                                renderTemplate(
                                    EpsilonTranslations.Notifier.PEARL_LANDED,
                                    mapOf(
                                        "name" to highlight(owner.name.string),
                                        "x" to Component.literal(blockPos.x.toString()).withStyle(ChatFormatting.GRAY),
                                        "y" to Component.literal(blockPos.y.toString()).withStyle(ChatFormatting.GRAY),
                                        "z" to Component.literal(blockPos.z.toString()).withStyle(ChatFormatting.GRAY),
                                        "details" to details,
                                    ),
                                ),
                                NotificationMode.Info,
                            )
                        }
                    }
                }
            }
        }

        safeEventHandler<TotemPopEvent.Pop> { event ->
            if (!totemPops) return@safeEventHandler
            val target = event.player
            if (shouldIgnoreTotemPlayer(target, player)) return@safeEventHandler

            val distance = player.distanceTo(target).toDouble()
            if (totemsDistanceCheck && distance > totemsDistance) return@safeEventHandler

            val pops = event.count
            val translation = if (pops == 1) {
                EpsilonTranslations.Notifier.TOTEM_POP_ONE
            } else {
                EpsilonTranslations.Notifier.TOTEM_POP
            }
            val chatId = synchronized(chatIdMap) {
                chatIdMap.computeIfAbsent(target.uuid) { random.nextInt() }
            }
            sendNotification(
                totemNotifyMode,
                renderTemplate(
                    translation,
                    mapOf(
                        "name" to highlight(target.name.string),
                        "count" to highlight(pops.toString()),
                    ),
                ),
                NotificationMode.Warning,
                chatId = chatId,
            )
        }

        safeEventHandler<TotemPopEvent.Death> { event ->
            if (!totemPops) return@safeEventHandler
            val target = event.player
            if (shouldIgnoreTotemPlayer(target, player)) return@safeEventHandler

            val distance = player.distanceTo(target).toDouble()
            if (totemsDistanceCheck && distance > totemsDistance) {
                synchronized(chatIdMap) {
                    chatIdMap.removeInt(target.uuid)
                }
                return@safeEventHandler
            }

            val pops = event.count
            val translation = if (pops == 1) {
                EpsilonTranslations.Notifier.TOTEM_DEATH_ONE
            } else {
                EpsilonTranslations.Notifier.TOTEM_DEATH
            }
            val chatId = synchronized(chatIdMap) {
                if (chatIdMap.containsKey(target.uuid)) {
                    chatIdMap.removeInt(target.uuid)
                } else {
                    random.nextInt()
                }
            }
            sendNotification(
                totemNotifyMode,
                renderTemplate(
                    translation,
                    mapOf(
                        "name" to highlight(target.name.string),
                        "count" to highlight(pops.toString()),
                    ),
                ),
                NotificationMode.Error,
                chatId = chatId,
            )
        }

        handler<PacketEvent.Receive> { event ->
            when (val packet = event.packet) {
                is ClientboundPlayerInfoUpdatePacket -> {
                    if (!packet.actions().contains(ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER)) {
                        return@handler
                    }
                    if (loginPacket) {
                        loginPacket = false
                        return@handler
                    }
                    if (joinsLeavesMode == JoinLeaveModes.Both || joinsLeavesMode == JoinLeaveModes.Joins) {
                        val simple = simpleNotifications
                        for (entry in packet.newEntries()) {
                            val profile = entry.profile() ?: continue
                            val name = profile.name()
                            val component = if (simple) {
                                Component.literal("[").withStyle(ChatFormatting.GRAY)
                                    .append(Component.literal("+").withStyle(ChatFormatting.GREEN))
                                    .append(Component.literal("] $name").withStyle(ChatFormatting.GRAY))
                            } else {
                                renderTemplate(
                                    EpsilonTranslations.Notifier.PLAYER_JOINED,
                                    mapOf("name" to highlight(name)),
                                )
                            }
                            messageQueue.addLast(QueuedMessage(component, simple, NotificationMode.Success))
                        }
                    }
                }

                is ClientboundPlayerInfoRemovePacket -> {
                    if (joinsLeavesMode == JoinLeaveModes.Both || joinsLeavesMode == JoinLeaveModes.Leaves) {
                        val connection = mc.connection ?: return@handler
                        val simple = simpleNotifications
                        for (id in packet.profileIds()) {
                            val toRemove = connection.getPlayerInfo(id) ?: continue
                            val name = toRemove.profile.name()
                            val component = if (simple) {
                                Component.literal("[").withStyle(ChatFormatting.GRAY)
                                    .append(Component.literal("-").withStyle(ChatFormatting.RED))
                                    .append(Component.literal("] $name").withStyle(ChatFormatting.GRAY))
                            } else {
                                renderTemplate(
                                    EpsilonTranslations.Notifier.PLAYER_LEFT,
                                    mapOf("name" to highlight(name)),
                                )
                            }
                            messageQueue.addLast(QueuedMessage(component, simple, NotificationMode.Error))
                        }
                    }
                }
            }
        }

        safeEventHandler<ClientTickEvent.Post> {
            if (joinsLeavesMode != JoinLeaveModes.None) {
                timer++
                while (timer >= notificationDelay && messageQueue.isNotEmpty()) {
                    timer = 0
                    val queued = messageQueue.pollFirst() ?: break
                    sendNotification(joinsLeavesNotifyMode, queued.component, queued.mode, prefix = !queued.simple)
                }
            }
        }
    }

    private fun sendNotification(
        displayMode: NotifyMode,
        component: Component,
        mode: NotificationMode,
        chatId: Int? = null,
        prefix: Boolean = true,
    ) {
        if (displayMode == NotifyMode.Chat || displayMode == NotifyMode.Both) {
            if (chatId != null) {
                ChatUtils.sendMessage(component, chatId)
            } else {
                ChatUtils.sendMessage(prefix, component)
            }
        }
        if (displayMode == NotifyMode.Notification || displayMode == NotifyMode.Both) {
            val title = translatedName
            val subTitle = component.string
            if (chatId != null) {
                NotificationManager.notifyHud(title, subTitle, mode, chatId)
            } else {
                NotificationManager.notifyHud(title, subTitle, mode)
            }
        }
    }

    private fun NonNullContext.playVisualRangeSound() {
        when (visualSoundMode) {
            SoundMode.Vanilla -> {
                level.playSound(
                    player,
                    player,
                    SoundEvents.EXPERIENCE_ORB_PICKUP,
                    SoundSource.AMBIENT,
                    3.0f,
                    1.0f,
                )
            }

            SoundMode.AddEntity -> {
                SoundManager.playSound(SoundKey.ADD_ENTITY, 1.0f)
            }
        }
    }

    private fun shouldIgnoreTotemPlayer(target: Player, self: Player): Boolean {
        if (target === self) return totemsIgnoreOwn
        return if (FriendManager.isFriend(target)) totemsIgnoreFriends else totemsIgnoreOthers
    }

    private fun isFakePlayer(entity: Player): Boolean {
        val fake = FakePlayer.fakePlayer ?: return false
        return entity === fake || entity.uuid == fake.uuid
    }

    private fun visualRangeChatId(entity: Entity): Int = Objects.hash("notifier:visual_range", entity.id)

    private fun clearChatIds() {
        synchronized(chatIdMap) {
            chatIdMap.clear()
        }
    }

    private fun highlight(text: String): MutableComponent =
        Component.literal(text).withStyle(ChatFormatting.WHITE)

    private fun formatCoords(pos: Vec3): MutableComponent {
        val formatted = String.format(Locale.ROOT, "%.0f, %.0f, %.0f", pos.x, pos.y, pos.z)
        return Component.literal(formatted).withStyle(ChatFormatting.WHITE, ChatFormatting.UNDERLINE)
    }

    private fun renderTemplate(
        translation: TranslateComponent,
        replacements: Map<String, Component>,
        defaultColor: ChatFormatting = ChatFormatting.GRAY,
    ): MutableComponent {
        val template = translation.getTranslatedName()
        val result = Component.empty()
        var index = 0
        while (index < template.length) {
            val open = template.indexOf('{', index)
            if (open == -1) {
                result.append(Component.literal(template.substring(index)).withStyle(defaultColor))
                break
            }
            val close = template.indexOf('}', open + 1)
            if (close == -1) {
                result.append(Component.literal(template.substring(index)).withStyle(defaultColor))
                break
            }
            if (open > index) {
                result.append(Component.literal(template.substring(index, open)).withStyle(defaultColor))
            }
            val key = template.substring(open + 1, close)
            val replacement = replacements[key]
            if (replacement != null) {
                result.append(replacement)
            } else {
                result.append(Component.literal(template.substring(open, close + 1)).withStyle(defaultColor))
            }
            index = close + 1
        }
        return result
    }

    private data class QueuedMessage(
        val component: MutableComponent,
        val simple: Boolean,
        val mode: NotificationMode,
    )

}
