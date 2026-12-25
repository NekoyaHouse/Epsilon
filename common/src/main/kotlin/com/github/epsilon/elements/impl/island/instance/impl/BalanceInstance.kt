package com.github.epsilon.elements.impl.island.instance.impl

import com.github.epsilon.elements.impl.island.IslandPalette
import com.github.epsilon.elements.impl.island.instance.LandInstance
import com.github.epsilon.elements.impl.island.pattern.LCPattern
import com.github.epsilon.graphics.render2d.TextMetrics
import com.github.epsilon.graphics.text.IconMapping
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.graphics.text.ttf.TtfFontLoader
import com.github.epsilon.gui.lib.RoundRect
import com.github.epsilon.gui.lib.RoundRectHorizontalGradient
import com.github.epsilon.gui.lib.Text
import com.github.epsilon.gui.lib.UiScope
import com.github.epsilon.kernel.render.animation.Animation
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.modules.impl.ClientSetting
import java.util.function.Supplier

class BalanceInstance(
    private val balanceSupplier: Supplier<Long>,
    private val maxBalanceSupplier: Supplier<Long>,
    private val textRendererSupplier: Supplier<TextMetrics>,
    pattern: LCPattern,
) : LandInstance(pattern, 2) {

    private val progressAnim = Animation(Easing.DECELERATE, 200)

    override fun update() {
        val balance = maxOf(0L, balanceSupplier.get())
        val maxBalance = maxOf(1L, maxBalanceSupplier.get())

        val textRenderer = textRendererSupplier.get()
        val boldFont = resolveBoldFont()
        val regularFont = StaticFontLoader.defaultFont()

        val iconWidth = textRenderer.getWidth(IconMapping.TIMER, ICON_SCALE, StaticFontLoader.ICONS)
        val iconHeight = textRenderer.getHeight(ICON_SCALE, StaticFontLoader.ICONS)
        val titleWidth = textRenderer.getWidth(TITLE, TEXT_SCALE, boldFont)
        val valueWidth = textRenderer.getWidth("${balance}ms", TEXT_SCALE, regularFont)
        val rowHeight = maxOf(iconHeight, textRenderer.getHeight(TEXT_SCALE, boldFont))

        targetRadius = CONTAINER_RADIUS
        targetWidth = maxOf(MIN_WIDTH, PADDING_X * 2f + iconWidth + ICON_GAP + titleWidth + HEADER_GAP + valueWidth)
        targetHeight = PADDING_Y * 2f + rowHeight + ROW_GAP + BAR_HEIGHT

        progressAnim.run((balance.toFloat() / maxBalance).coerceIn(0.0f, 1.0f))
    }

    override fun draw(scope: UiScope, width: Float, height: Float) {
        if (width < 40f || height < 18f) return

        val textRenderer = textRendererSupplier.get()
        val boldFont = resolveBoldFont()
        val regularFont = StaticFontLoader.defaultFont()

        val balance = maxOf(0L, balanceSupplier.get())
        val valueText = "${balance}ms"

        val iconWidth = textRenderer.getWidth(IconMapping.TIMER, ICON_SCALE, StaticFontLoader.ICONS)
        val iconHeight = textRenderer.getHeight(ICON_SCALE, StaticFontLoader.ICONS)
        val titleHeight = textRenderer.getHeight(TEXT_SCALE, boldFont)
        val valueWidth = textRenderer.getWidth(valueText, TEXT_SCALE, regularFont)
        val valueHeight = textRenderer.getHeight(TEXT_SCALE, regularFont)
        val rowHeight = maxOf(iconHeight, titleHeight)

        val barWidth = maxOf(1f, width - PADDING_X * 2f)
        val barY = height - PADDING_Y - BAR_HEIGHT
        val headerCenterY = PADDING_Y + rowHeight * 0.5f

        scope.Text(
            IconMapping.TIMER,
            PADDING_X,
            headerCenterY - iconHeight * 0.5f,
            ICON_SCALE,
            fade(IslandPalette.ACCENT),
            StaticFontLoader.ICONS
        )
        scope.Text(
            TITLE,
            PADDING_X + iconWidth + ICON_GAP,
            headerCenterY - titleHeight * 0.5f,
            TEXT_SCALE,
            fade(IslandPalette.TEXT_PRIMARY),
            boldFont
        )
        scope.Text(
            valueText,
            width - PADDING_X - valueWidth,
            headerCenterY - valueHeight * 0.5f,
            TEXT_SCALE,
            fade(IslandPalette.ACCENT),
            regularFont
        )

        val barRadius = BAR_HEIGHT * 0.5f
        scope.RoundRect(PADDING_X, barY, barWidth, BAR_HEIGHT, barRadius, fade(IslandPalette.TRACK))

        val progress = progressAnim.value.coerceIn(0f, 1f)
        val filledWidth = barWidth * progress
        if (filledWidth > 0.5f) {
            scope.RoundRectHorizontalGradient(
                PADDING_X,
                barY,
                filledWidth,
                BAR_HEIGHT,
                minOf(barRadius, filledWidth * 0.5f),
                fade(IslandPalette.ACCENT),
                fade(IslandPalette.ACCENT_ALT)
            )
        }
    }

    private fun resolveBoldFont(): TtfFontLoader {
        return if (ClientSetting.font == ClientSetting.FontMode.Default) {
            StaticFontLoader.DEFAULT_BOLD
        } else {
            StaticFontLoader.defaultFont()
        }
    }

    companion object {

        private const val CONTAINER_RADIUS = 13f
        private const val MIN_WIDTH = 136f
        private const val PADDING_X = 11f
        private const val PADDING_Y = 8.5f
        private const val ICON_SCALE = 10.5f
        private const val ICON_GAP = 3.5f
        private const val TEXT_SCALE = 9.2f
        private const val HEADER_GAP = 14f
        private const val ROW_GAP = 6.5f
        private const val BAR_HEIGHT = 4.5f
        private const val TITLE = "Timer Balance"

    }

}
