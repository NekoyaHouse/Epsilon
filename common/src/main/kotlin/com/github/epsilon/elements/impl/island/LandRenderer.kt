package com.github.epsilon.elements.impl.island

import com.github.epsilon.Constants
import com.github.epsilon.elements.impl.island.instance.LandController
import com.github.epsilon.elements.impl.island.instance.LandInstance
import com.github.epsilon.graphics.render2d.TextMetrics
import com.github.epsilon.graphics.shaders.BlurShader
import com.github.epsilon.graphics.text.IconMapping
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.graphics.text.TextGlitchEffect
import com.github.epsilon.graphics.text.ttf.TtfFontLoader
import com.github.epsilon.gui.lib.*
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.kernel.jvm.runSafeOrElse
import com.github.epsilon.kernel.render.animation.Animation
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.modules.impl.ClientSetting
import net.minecraft.client.multiplayer.PlayerInfo
import net.minecraft.client.multiplayer.ServerData
import java.awt.Color

class LandRenderer(
    private val controller: LandController,
    defaultWidth: Float,
    defaultHeight: Float,
) {

    private val radiusAnim = Animation(Easing.DECELERATE, 200)
    private val widthAnim = Animation(Easing.EASE_OUT_BACK, 240)
    private val heightAnim = Animation(Easing.EASE_OUT_BACK, 240)

    private val watermarkAlpha = Animation(Easing.DECELERATE, 110)
    private val contentAlpha = Animation(Easing.DECELERATE, 110)

    var x: Float = 0f
        private set
    var y: Float = 0f
        private set

    private var watermarkContentWidth: Float = 0f
    private var watermarkWidth: Float = defaultWidth

    private var watermarkGroups: List<WatermarkGroup> = emptyList()

    private var current: LandInstance? = null

    private lateinit var textRenderer: TextMetrics

    init {
        radiusAnim.startValue = WATERMARK_RADIUS
        widthAnim.startValue = defaultWidth
        heightAnim.startValue = defaultHeight

        watermarkAlpha.startValue = 1.0f
        contentAlpha.startValue = 0.0f
    }

    /**
     * 提供用于测量文本的渲染器。
     *
     * @param textRenderer 文本渲染器
     */
    fun setTextRenderer(textRenderer: TextMetrics) {
        this.textRenderer = textRenderer
    }

    /**
     * 选出当前实例并推进所有形变与淡入淡出动画。
     */
    fun update() {
        val current = controller.update()
        updateWatermarkText()
        val hasContent = current != null

        watermarkAlpha.run(if (hasContent) 0.0f else 1.0f)
        contentAlpha.run(if (hasContent) 1.0f else 0.0f)

        if (current != null) {
            current.update()
            radiusAnim.run(current.targetRadius)
            widthAnim.run(current.targetWidth)
            heightAnim.run(current.targetHeight)
        } else {
            radiusAnim.run(WATERMARK_RADIUS)
            widthAnim.run(watermarkWidth)
            heightAnim.run(WATERMARK_HEIGHT)
        }

        this.current = current
    }

    /**
     * 绘制容器与当前实例。
     *
     * 作用域原点就是岛屿元素左上角：容器本身占满该作用域，实例内容再通过
     * [Positioned] 建立「容器原点」子作用域，因此实例内部坐标相对容器。
     */
    fun draw(island: Island, scope: UiScope) {
        val w = scope.width
        val h = scope.height

        if (w < 1f || h < 1f) return

        val maxAllowedRadius = minOf(
            minOf(w, h) * 0.5f,
            current?.maxContainerRadius ?: Float.POSITIVE_INFINITY
        )
        val radius = radiusAnim.value.coerceIn(0f, maxAllowedRadius)

        if (island.backgroundBlur) {
            // 背景模糊直接绘制到屏幕，需要绝对坐标
            BlurShader.render(scope.origin.x, scope.origin.y, w, h, radius, island.blurStrength.toFloat())
        }
        if (island.drawShadow) {
            scope.Shadow(0f, 0f, w, h, radius, island.shadowBlur.toFloat(), island.shadowColor)
        }
        scope.RoundRect(0f, 0f, w, h, radius, island.backgroundColor)
        if (island.outline) {
            scope.Outline(0f, 0f, w, h, radius, island.outlineWidth.toFloat(), island.outlineColor)
        }

        val watermarkAlpha = this.watermarkAlpha.value
        if (watermarkAlpha > 0.001f) {
            scope.Clip(0f, 0f, w, h) { drawWatermark(island, this, w, h, watermarkAlpha) }
        }

        val current = this.current
        val contentAlpha = this.contentAlpha.value
        if (current != null && contentAlpha > 0.001f) {
            current.setContentAlpha(contentAlpha)
            scope.Clip(0f, 0f, w, h) {
                Positioned(0f, 0f, w, h) {
                    current.draw(this, w, h)
                }
            }
        }
    }

    private fun updateWatermarkText() {
        val playerName = runSafeOrElse("Player") { player.gameProfile.name }
        val serverAddress = if (mc.isLocalServer) {
            "Singleplayer"
        } else {
            val serverData: ServerData? = mc.currentServer
            if (serverData == null || serverData.ip.isBlank()) "Unknown server" else serverData.ip.trim()
        }

        val latency = getLatency()
        val latencyColor = getLatencyColor(latency)
        val latencyText = if (latency < 0) "--ms" else "${latency}ms"

        watermarkGroups = listOf(
            WatermarkGroup(
                icon = IconMapping.EPSILON,
                iconScale = BRAND_ICON_SCALE,
                iconColor = IslandPalette.ACCENT,
                runs = listOf(
                    TextRun(Constants.NAME, IslandPalette.ACCENT, bold = true, glitch = true)
                )
            ),
            WatermarkGroup(
                icon = IconMapping.PERSON,
                iconScale = ICON_SCALE,
                iconColor = IslandPalette.TEXT_PRIMARY,
                runs = listOf(
                    TextRun(playerName, IslandPalette.TEXT_PRIMARY)
                )
            ),
            WatermarkGroup(
                icon = IconMapping.LINK,
                iconScale = ICON_SCALE,
                iconColor = latencyColor,
                runs = listOf(
                    TextRun(latencyText, latencyColor),
                    TextRun(" to $serverAddress", IslandPalette.TEXT_PRIMARY)
                )
            ),
            WatermarkGroup(
                icon = IconMapping.AUTORENEW,
                iconScale = ICON_SCALE,
                iconColor = IslandPalette.TEXT_PRIMARY,
                runs = listOf(
                    TextRun("${mc.fps} fps", IslandPalette.TEXT_PRIMARY)
                )
            )
        )

        var contentWidth = 0f
        for (i in watermarkGroups.indices) {
            val group = watermarkGroups[i]
            contentWidth += textRenderer.getWidth(group.icon, group.iconScale, StaticFontLoader.ICONS)
            contentWidth += ICON_TEXT_GAP
            for (run in group.runs) {
                contentWidth += textRenderer.getWidth(run.text, TEXT_SCALE, resolveTextFont(run.bold))
            }
            if (i + 1 < watermarkGroups.size) {
                contentWidth += DOT_GAP * 2f + DOT_SIZE
            }
        }
        watermarkContentWidth = contentWidth
        watermarkWidth = PADDING_LEFT + contentWidth + PADDING_RIGHT
    }

    private fun getLatency(): Int {
        if (mc.isLocalServer) return 0

        runSafe {
            val playerInfo: PlayerInfo? = connection.getPlayerInfo(player.uuid)
            if (playerInfo != null && playerInfo.latency >= 0) {
                return playerInfo.latency
            }
        }

        val serverData: ServerData? = mc.currentServer
        if (serverData == null || serverData.ping < 0) return -1
        return minOf(serverData.ping, Int.MAX_VALUE.toLong()).toInt()
    }

    private fun getLatencyColor(latency: Int): Color {
        if (latency < 0) return IslandPalette.TEXT_MUTED
        if (latency < 150) return IslandPalette.SUCCESS
        if (latency < 300) return IslandPalette.WARNING
        return IslandPalette.DANGER
    }

    private fun drawWatermark(island: Island, scope: UiScope, width: Float, height: Float, alpha: Float) {
        val centerY = height * 0.5f
        var cursorX = (width - watermarkContentWidth) * 0.5f + (PADDING_LEFT - PADDING_RIGHT) * 0.5f

        for (i in watermarkGroups.indices) {
            val group = watermarkGroups[i]
            val iconWidth = textRenderer.getWidth(group.icon, group.iconScale, StaticFontLoader.ICONS)
            val iconY = centerY - textRenderer.getHeight(group.iconScale, StaticFontLoader.ICONS) * 0.5f
            scope.Text(
                group.icon,
                cursorX,
                iconY,
                group.iconScale,
                IslandPalette.withAlphaMul(group.iconColor, alpha),
                StaticFontLoader.ICONS
            )
            cursorX += iconWidth + ICON_TEXT_GAP

            for (run in group.runs) {
                val font = resolveTextFont(run.bold)
                val textY = centerY - textRenderer.getHeight(TEXT_SCALE, font) * 0.5f
                val textColor = IslandPalette.withAlphaMul(run.color, alpha)
                if (run.glitch && island.textGlitch) {
                    scope.GlitchText(
                        run.text,
                        cursorX,
                        textY,
                        TEXT_SCALE,
                        textColor,
                        TextGlitchEffect(
                            island.chromaticX.toFloat(),
                            island.chromaticY.toFloat(),
                            island.glitchGlowRadius.toFloat(),
                            island.glitchGlowIntensity.toFloat(),
                            island.sliceHeight.toFloat(),
                            island.sliceAmount.toFloat(),
                            island.glitchStrength.toFloat(),
                            island.scanlineStrength.toFloat(),
                            island.glitchColor,
                            island.noiseStrength.toFloat()
                        ),
                        font
                    )
                } else {
                    scope.Text(run.text, cursorX, textY, TEXT_SCALE, textColor, font)
                }
                cursorX += textRenderer.getWidth(run.text, TEXT_SCALE, font)
            }

            if (i + 1 < watermarkGroups.size) {
                cursorX += DOT_GAP
                scope.RoundRect(
                    cursorX,
                    centerY - DOT_SIZE * 0.5f,
                    DOT_SIZE,
                    DOT_SIZE,
                    DOT_SIZE * 0.5f,
                    IslandPalette.withAlphaMul(IslandPalette.SEPARATOR, alpha)
                )
                cursorX += DOT_SIZE + DOT_GAP
            }
        }
    }

    private fun resolveTextFont(bold: Boolean): TtfFontLoader {
        return if (bold && ClientSetting.font == ClientSetting.FontMode.Default) {
            StaticFontLoader.DEFAULT_BOLD
        } else {
            StaticFontLoader.defaultFont()
        }
    }

    fun syncPosition(x: Float, y: Float) {
        this.x = x
        this.y = y
    }

    val width: Float
        get() = widthAnim.value

    val height: Float
        get() = heightAnim.value

    private data class TextRun(
        val text: String,
        val color: Color,
        val bold: Boolean = false,
        val glitch: Boolean = false,
    )

    private data class WatermarkGroup(
        val icon: String,
        val iconScale: Float,
        val iconColor: Color,
        val runs: List<TextRun>,
    )

    private companion object {

        private const val WATERMARK_HEIGHT = 25.0f
        private const val WATERMARK_RADIUS = WATERMARK_HEIGHT * 0.5f
        private const val PADDING_LEFT = 9.5f
        private const val PADDING_RIGHT = 12.0f
        private const val ICON_TEXT_GAP = 3.5f
        private const val DOT_SIZE = 2.0f
        private const val DOT_GAP = 6.0f
        private const val BRAND_ICON_SCALE = 11.5f
        private const val ICON_SCALE = 11.0f
        private const val TEXT_SCALE = 9.2f

    }

}
