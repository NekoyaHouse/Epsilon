package com.github.epsilon.elements.impl.island.instance.impl

import com.github.epsilon.elements.impl.island.IslandPalette
import com.github.epsilon.elements.impl.island.instance.LandInstance
import com.github.epsilon.elements.impl.island.pattern.LCPattern
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.render2d.TextMetrics
import com.github.epsilon.graphics.text.IconMapping
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.graphics.text.ttf.TtfFontLoader
import com.github.epsilon.gui.lib.*
import com.github.epsilon.kernel.jvm.runSafeOrElse
import com.github.epsilon.kernel.render.animation.Animation
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.kernel.time.TickTimer
import com.github.epsilon.managers.HealthManager
import com.github.epsilon.modules.impl.ClientSetting
import net.minecraft.client.player.AbstractClientPlayer
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.LivingEntity
import java.awt.Color
import java.util.*
import java.util.function.Supplier
import kotlin.math.roundToInt

class TargetInstance(
    val target: LivingEntity,
    private val textRendererSupplier: Supplier<TextMetrics>,
    pattern: LCPattern,
) : LandInstance(pattern, 3) {

    private val timer = TickTimer()
    private val healthRatioAnim = Animation(Easing.DECELERATE, 180)
    private var healthInitialized: Boolean = false

    override fun update() {
        if (!checkPattern()) {
            timer.reset()
        }

        val textRenderer = textRendererSupplier.get()
        val boldFont = resolveBoldFont()
        val regularFont = StaticFontLoader.defaultFont()

        val maxHealth = maxOf(1.0f, target.maxHealth + maxOf(0.0f, target.absorptionAmount))
        val health = HealthManager.getHealth(target).coerceIn(0f, maxHealth)
        val ratio = (health / maxHealth).coerceIn(0f, 1f)
        if (!healthInitialized) {
            healthRatioAnim.startValue = ratio
            healthInitialized = true
        }
        healthRatioAnim.run(ratio)

        val nameWidth = textRenderer.getWidth(target.name.string, NAME_SCALE, boldFont)
        val distanceText = formatDistance()
        val distanceWidth = if (distanceText.isEmpty()) {
            0f
        } else {
            textRenderer.getWidth(IconMapping.MY_LOCATION, ICON_SCALE, StaticFontLoader.ICONS) +
                    ICON_GAP + textRenderer.getWidth(distanceText, META_SCALE, regularFont)
        }
        val topRowWidth = nameWidth + if (distanceWidth > 0f) NAME_META_GAP + distanceWidth else 0f

        val healthText = formatHealth(health)
        val maxHealthText = " / ${formatHealth(maxHealth)}"
        val percentText = "${(ratio * 100f).roundToInt()}%"
        val statsRowWidth =
            textRenderer.getWidth(healthText, HEALTH_SCALE, regularFont) +
                    textRenderer.getWidth(maxHealthText, HEALTH_SCALE, regularFont) +
                    STATS_GAP +
                    textRenderer.getWidth(percentText, META_SCALE, regularFont)

        val desired = PADDING + HEAD_SIZE + HEAD_GAP + maxOf(topRowWidth, statsRowWidth) + PADDING_RIGHT
        val screenMaxWidth = maxOf(MIN_WIDTH, LuminRenderSystem.getScaledWidthInt() - 50f)
        targetWidth = desired.coerceIn(MIN_WIDTH, minOf(MAX_WIDTH, screenMaxWidth))
        targetHeight = PADDING * 2f + HEAD_SIZE
        targetRadius = CONTAINER_RADIUS
    }

    override fun draw(scope: UiScope, width: Float, height: Float) {
        if (width < 80f || height < 32f) return

        val textRenderer = textRendererSupplier.get()
        val boldFont = resolveBoldFont()
        val regularFont = StaticFontLoader.defaultFont()

        val headX = PADDING
        val headY = (height - HEAD_SIZE) * 0.5f

        scope.RoundRect(headX, headY, HEAD_SIZE, HEAD_SIZE, HEAD_RADIUS, fade(IslandPalette.SURFACE_SUBTLE))
        val target = this.target
        if (target is AbstractClientPlayer) {
            val skin: Identifier = target.skin.body().texturePath()
            scope.PlayerHead(skin, headX, headY, HEAD_SIZE, HEAD_RADIUS, fade(Color.WHITE))
        } else {
            val placeholderSize = 18f
            val iconW = textRenderer.getWidth(IconMapping.PERSON, placeholderSize, StaticFontLoader.ICONS)
            val iconH = textRenderer.getHeight(placeholderSize, StaticFontLoader.ICONS)
            scope.Text(
                IconMapping.PERSON,
                headX + (HEAD_SIZE - iconW) * 0.5f,
                headY + (HEAD_SIZE - iconH) * 0.5f,
                placeholderSize,
                fade(IslandPalette.TEXT_MUTED),
                StaticFontLoader.ICONS
            )
        }
        scope.Outline(headX, headY, HEAD_SIZE, HEAD_SIZE, HEAD_RADIUS, 0.75f, fade(IslandPalette.OUTLINE))

        val contentX = headX + HEAD_SIZE + HEAD_GAP
        val contentRight = width - PADDING_RIGHT
        val contentWidth = maxOf(1f, contentRight - contentX)

        // Row 1: Target name + distance badge
        val nameHeight = textRenderer.getHeight(NAME_SCALE, boldFont)
        val topRowY = headY + 0.5f
        val distanceText = formatDistance()
        val distanceIconW = textRenderer.getWidth(IconMapping.MY_LOCATION, ICON_SCALE, StaticFontLoader.ICONS)
        val distanceIconH = textRenderer.getHeight(ICON_SCALE, StaticFontLoader.ICONS)
        val distanceTextW = textRenderer.getWidth(distanceText, META_SCALE, regularFont)
        val distanceTextH = textRenderer.getHeight(META_SCALE, regularFont)
        val distanceBlockW = if (distanceText.isEmpty()) 0f else distanceIconW + ICON_GAP + distanceTextW

        val nameMaxWidth = maxOf(1f, contentWidth - if (distanceBlockW > 0f) distanceBlockW + NAME_META_GAP else 0f)
        scope.Clip(contentX, topRowY - 1f, nameMaxWidth, nameHeight + 2f) {
            Text(target.name.string, contentX, topRowY, NAME_SCALE, fade(IslandPalette.TEXT_PRIMARY), boldFont)
        }

        if (distanceBlockW > 0f) {
            val badgeX = contentRight - distanceBlockW
            val topCenterY = topRowY + nameHeight * 0.5f
            scope.Text(
                IconMapping.MY_LOCATION,
                badgeX,
                topCenterY - distanceIconH * 0.5f,
                ICON_SCALE,
                fade(IslandPalette.ACCENT),
                StaticFontLoader.ICONS
            )
            scope.Text(
                distanceText,
                badgeX + distanceIconW + ICON_GAP,
                topCenterY - distanceTextH * 0.5f,
                META_SCALE,
                fade(IslandPalette.TEXT_MUTED),
                regularFont
            )
        }

        // Row 3: Health bar flush with avatar bottom
        val maxHealth = maxOf(1.0f, target.maxHealth + maxOf(0.0f, target.absorptionAmount))
        val health = HealthManager.getHealth(target).coerceIn(0f, maxHealth)
        val ratio = (health / maxHealth).coerceIn(0f, 1f)

        val barY = headY + HEAD_SIZE - BAR_HEIGHT - 0.5f
        val barRadius = BAR_HEIGHT * 0.5f
        scope.RoundRect(contentX, barY, contentWidth, BAR_HEIGHT, barRadius, fade(IslandPalette.TRACK))

        val animatedRatio = healthRatioAnim.value.coerceIn(0f, 1f)
        val filledWidth = contentWidth * animatedRatio
        if (filledWidth > 0.5f) {
            scope.RoundRectHorizontalGradient(
                contentX,
                barY,
                filledWidth,
                BAR_HEIGHT,
                minOf(barRadius, filledWidth * 0.5f),
                fade(IslandPalette.ACCENT),
                fade(IslandPalette.ACCENT_ALT)
            )
        }

        // Row 2: Health readout centered vertically between title and bar
        val healthText = formatHealth(health)
        val maxHealthText = " / ${formatHealth(maxHealth)}"
        val percentText = "${(ratio * 100f).roundToInt()}%"
        val healthTextH = textRenderer.getHeight(HEALTH_SCALE, regularFont)
        val healthTextW = textRenderer.getWidth(healthText, HEALTH_SCALE, regularFont)
        val percentTextW = textRenderer.getWidth(percentText, META_SCALE, regularFont)
        val percentTextH = textRenderer.getHeight(META_SCALE, regularFont)

        val midCenterY = (topRowY + nameHeight + barY) * 0.5f - 0.5f
        scope.Text(
            healthText,
            contentX,
            midCenterY - healthTextH * 0.5f,
            HEALTH_SCALE,
            fade(IslandPalette.TEXT_PRIMARY),
            regularFont
        )
        scope.Text(
            maxHealthText,
            contentX + healthTextW,
            midCenterY - healthTextH * 0.5f,
            HEALTH_SCALE,
            fade(IslandPalette.TEXT_MUTED),
            regularFont
        )
        scope.Text(
            percentText,
            contentRight - percentTextW,
            midCenterY - percentTextH * 0.5f,
            META_SCALE,
            fade(IslandPalette.TEXT_SECONDARY),
            regularFont
        )
    }

    private fun formatDistance(): String = runSafeOrElse("") {
        String.format(Locale.ROOT, "%.1fm", player.distanceTo(target))
    }

    private fun resolveBoldFont(): TtfFontLoader {
        return if (ClientSetting.font == ClientSetting.FontMode.Default) {
            StaticFontLoader.DEFAULT_BOLD
        } else {
            StaticFontLoader.defaultFont()
        }
    }

    override val isClosed: Boolean
        get() = checkPattern() && timer.tick(1200L)

    private companion object {

        private const val PADDING = 9f
        private const val PADDING_RIGHT = 11f
        private const val HEAD_SIZE = 34f
        private const val HEAD_RADIUS = 8f
        private const val CONTAINER_RADIUS = PADDING + HEAD_RADIUS
        private const val HEAD_GAP = 9f
        private const val MIN_WIDTH = 172f
        private const val MAX_WIDTH = 272f
        private const val NAME_SCALE = 10.2f
        private const val HEALTH_SCALE = 8.4f
        private const val META_SCALE = 8.0f
        private const val ICON_SCALE = 9.0f
        private const val ICON_GAP = 2.5f
        private const val NAME_META_GAP = 10f
        private const val STATS_GAP = 10f
        private const val BAR_HEIGHT = 4.5f

        private fun formatHealth(health: Float): String {
            return String.format(Locale.ROOT, "%.1f", health)
        }

    }

}
