package com.github.epsilon.modules.impl.render

import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.events.impl.Render2DEvent
import com.github.epsilon.events.impl.Render3DEvent
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.interfaces.WalkAnimationStateAccessor
import com.github.epsilon.kernel.client.ChatUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.render.RenderUtils
import com.github.epsilon.kernel.render.SkeletonRenderer
import com.github.epsilon.kernel.render.WireframeEntityRenderer
import com.github.epsilon.kernel.render.WorldToScreen
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.google.common.collect.Maps
import com.mojang.authlib.GameProfile
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.RemotePlayer
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket.Action
import net.minecraft.world.entity.player.Player
import java.awt.Color
import java.util.*

object LogoutSpots : Module("Logout Spots", Category.RENDER) {

    private enum class RenderMode {
        Model,
        Skeleton,
        Box
    }

    private val notifications by boolSetting("Notifications", true)
    private val ignoreBots by boolSetting("Ignore Bots", true)
    private val renderMode by enumSetting("Render Mode", RenderMode.Model)
    private val sideColor by colorSetting("Side Color", Color(255, 255, 255, 25))
    private val lineColor by colorSetting("Line Color", Color(255, 255, 255, 127))
    private val lineWidth by doubleSetting("Line Width", 2.0, 1.0..3.0, 0.5)

    private val playerCache: MutableMap<UUID, Player> = Maps.newConcurrentMap()
    private val logoutCache: MutableMap<UUID, LogoutPlayer> = Maps.newConcurrentMap()

    init {
        onEnable {
            playerCache.clear()
            logoutCache.clear()
        }

        safeEventHandler<PacketEvent.Receive> { event ->
            val packet = event.packet
            if (packet is ClientboundPlayerInfoUpdatePacket) {
                if (packet.actions().contains(Action.ADD_PLAYER)) {
                    for (entry in packet.entries()) {
                        val player = logoutCache[entry.profileId()] ?: continue
                        if (ignoreBots && !mc.connection!!.onlinePlayerIds.contains(player.uuid)) continue
                        if (notifications) {
                            ChatUtils.sendMessage(
                                player.name.string + " logged back at  X: " + player.x.toInt() +
                                        " Y: " + player.y.toInt() + " Z: " + player.z.toInt()
                            )
                        }
                        logoutCache.remove(entry.profileId())
                    }
                }
                playerCache.clear()
            }

            if (packet is ClientboundPlayerInfoRemovePacket) {
                for (uuid in packet.profileIds()) {
                    val player = playerCache[uuid] ?: continue
                    if (ignoreBots && !mc.connection!!.onlinePlayerIds.contains(player.uuid))
                        continue
                    if (notifications) {
                        ChatUtils.sendMessage(
                            player.name.string + " logged out at  X: " + player.x.toInt() +
                                    " Y: " + player.y.toInt() + " Z: " + player.z.toInt()
                        )
                    }
                    logoutCache.computeIfAbsent(uuid) { LogoutPlayer(level, player) }
                }
                playerCache.clear()
            }
        }

        safeEventHandler<PlayerTickEvent.Pre> {
            for (target in level.players()) {
                if (target === player) continue
                playerCache[target.gameProfile.id()] = target
            }
        }

        safeEventHandler<Render3DEvent> { event ->
            when (renderMode) {
                RenderMode.Model -> {
                    for (logoutPlayer in logoutCache.values) {
                        if (!RenderUtils.isEntityInRenderView(logoutPlayer)) continue
                        logoutPlayer.render(event)
                    }
                }

                RenderMode.Skeleton -> {
                    for (logoutPlayer in logoutCache.values) {
                        if (!RenderUtils.isEntityInRenderView(logoutPlayer)) continue
                        SkeletonRenderer.render(event.renderer, logoutPlayer, lineColor, lineWidth.toFloat())
                    }
                }

                RenderMode.Box -> {
                    for (logoutPlayer in logoutCache.values) {
                        if (!RenderUtils.isEntityInRenderView(logoutPlayer)) continue
                        event.renderer.box(logoutPlayer.boundingBox, sideColor, lineColor, lineWidth.toFloat())
                    }
                }
            }
        }

        safeEventHandler<Render2DEvent.Level> { event ->
            val backgrounds = event.canvas
            val labels = event.canvas
            val metrics = event.textMetrics

            val partialTick = mc.deltaTracker.getGameTimeDeltaPartialTick(true)
            val screenWidth = LuminRenderSystem.getScaledWidth()
            val screenHeight = LuminRenderSystem.getScaledHeight()

            for (logoutPlayer in logoutCache.values) {
                val anchor = logoutPlayer.getPosition(partialTick).add(
                    0.0,
                    logoutPlayer.bbHeight + (if (logoutPlayer.isCrouching) 0.1 else 0.2),
                    0.0
                )
                val projectedAnchor = WorldToScreen.calcWorld2Screen(anchor) ?: continue

                val layoutScale = WorldToScreen.calcScale(anchor) * 0.4f
                val fontSize = layoutScale * 10.6f
                val padding = 2.0f * layoutScale
                val text = logoutPlayer.name.string + " " +
                        String.format(
                            Locale.ROOT, "%.1f",
                            logoutPlayer.health + logoutPlayer.absorptionAmount
                        ) + " X: " + logoutPlayer.x.toInt() + " Z: " + logoutPlayer.z.toInt()

                val textWidth = metrics.getWidth(text, fontSize)
                val textHeight = metrics.getHeight(fontSize)
                val boxWidth = textWidth + padding * 2.0f
                val boxHeight = textHeight + padding * 2.0f
                if (!projectedAnchor.x.isFinite() || !projectedAnchor.y.isFinite()) {
                    continue
                }

                val centerX = projectedAnchor.x
                val boxX = centerX - boxWidth * 0.5f
                val boxY = projectedAnchor.y - boxHeight - 2.0f * layoutScale

                if (boxX + boxWidth < 0.0f || boxY + boxHeight < 0.0f || boxX > screenWidth || boxY > screenHeight) {
                    continue
                }

                backgrounds.addRect(boxX, boxY, boxWidth, boxHeight, Color(0, 0, 0, 153))
                labels.addText(text, boxX + padding, boxY + padding, fontSize, Color.WHITE)
            }
        }
    }

    private class LogoutPlayer(
        private val level: ClientLevel,
        player: Player,
    ) : RemotePlayer(level, GameProfile(player.gameProfile.id(), player.gameProfile.name())) {

        private val walkPosition: Float
        private val walkSpeed: Float
        private val attackAnimation: Float
        private val swing: SwingDescription?

        init {
            id = player.id

            val tickDelta =
                if (level.tickRateManager().isFrozen()) 1.0f
                else mc.deltaTracker.getGameTimeDeltaPartialTick(true)
            walkPosition = player.walkAnimation.position(tickDelta)
            walkSpeed = player.walkAnimation.speed(tickDelta)
            attackAnimation = player.getSwingAnimation(tickDelta)

            copyPosition(player)
            setOldPosAndRot()
            yHeadRot = player.yHeadRot
            yHeadRotO = yHeadRot
            yBodyRot = player.yBodyRot
            yBodyRotO = yBodyRot
            attributes.assignAllValues(player.attributes)
            pose = player.pose
            health = player.health
            absorptionAmount = player.absorptionAmount
            swing = player.currentSwing
        }

        context(nn: NonNullContext)
        fun render(event: Render3DEvent) {
            val tickDelta =
                if (level.tickRateManager().isFrozen()) 1.0f
                else mc.deltaTracker.getGameTimeDeltaPartialTick(true)
            (walkAnimation as WalkAnimationStateAccessor).freeze(walkPosition, walkSpeed, tickDelta)

            WireframeEntityRenderer.render(
                event,
                entity = this,
                scale = 1.0,
                sideColor = sideColor,
                lineColor = lineColor,
                lineWidth = lineWidth.toFloat()
            )
        }

        override fun shouldShowName(): Boolean = false

        override fun getSwingAnimation(partialTicks: Float): Float = attackAnimation

        override fun getCurrentSwing(): SwingDescription? = swing

        override fun belowNameDisplay(): Component? = null

    }

}
