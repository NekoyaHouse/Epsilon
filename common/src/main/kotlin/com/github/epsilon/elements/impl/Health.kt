package com.github.epsilon.elements.impl

import com.github.epsilon.elements.HudModule
import com.github.epsilon.graphics.renderers.TextRenderer
import com.github.epsilon.gui.hudeditor.HudEditorScreen
import com.github.epsilon.gui.lib.TextWithShadow
import com.github.epsilon.gui.lib.Texture
import com.github.epsilon.gui.lib.UiScope
import com.github.epsilon.kernel.render.ColorUtils
import com.google.common.base.Suppliers
import net.minecraft.client.DeltaTracker
import net.minecraft.resources.Identifier
import net.minecraft.util.Mth
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.player.Player
import java.awt.Color
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.*
import java.util.function.Supplier

object Health : HudModule("Health", 199.0f, 140.0f, 82.0f, 20.0f) {

    private enum class YellowHeartAlignment {
        Left,
        Center,
        Right,
    }

    private val scale by doubleSetting("Scale", 1.0, 0.5..2.0, 0.1)
    private val showText by boolSetting("Show Text", true)
    private val showHearts by boolSetting("Show Hearts", true)
    private val yellowHeartAlignment by enumSetting(
        "Yellow Heart Alignment",
        YellowHeartAlignment.Center,
        { showHearts },
    )

    private val HEALTH_COLOR_FRACTIONS = floatArrayOf(0.0f, 0.5f, 1.0f)
    private val HEALTH_COLORS = arrayOf(
        Color(255, 37, 0),
        Color.YELLOW,
        Color.GREEN,
    )

    private val decimalFormat = DecimalFormat("0.#", DecimalFormatSymbols(Locale.ENGLISH))
    private val textRendererSupplier: Supplier<TextRenderer> =
        Suppliers.memoize { TextRenderer.create() }

    private var healthStateInitialized = false
    private var lastHealth = 0
    private var displayHealth = 0
    private var blinkUntilTick = -1

    private var frame: HealthFrame? = null

    init {
        onEnable {
            resetHealthState()
        }

        onDisable {
            resetHealthState()
        }
    }

    override fun measure(deltaTracker: DeltaTracker) {
        val renderScale = scale.toFloat()
        val player = mc.player
        if (player == null) {
            if (mc.gui.screen() is HudEditorScreen) {
                val previewFrame = createPreviewFrame(renderScale)
                frame = previewFrame
                setBounds(previewFrame.width, previewFrame.height)
            } else {
                frame = null
                setBounds(DEFAULT_WIDTH * renderScale, DEFAULT_HEIGHT * renderScale)
            }
            return
        }

        updateHealthState(player)
        val currentHealth = Mth.ceil(player.health)
        val absorption = player.absorptionAmount
        val absorptionHalves = Mth.ceil(absorption)
        val blink = player.tickCount < blinkUntilTick && (blinkUntilTick - player.tickCount) / 3 % 2 == 1
        val regenOffsetIndex = if (player.hasEffect(MobEffects.REGENERATION)) {
            player.tickCount % Mth.ceil(player.maxHealth + 5.0f)
        } else {
            -1
        }

        val healthFrame = createFrame(
            renderScale = renderScale,
            health = player.health,
            absorption = absorption,
            maxHealth = player.maxHealth,
            currentHealth = currentHealth,
            displayedHealth = displayHealth,
            absorptionHalves = absorptionHalves,
            heartType = HeartType.forPlayer(player),
            hardcore = player.level().levelData.isHardcore,
            blinking = blink,
            regenOffsetIndex = regenOffsetIndex,
            tickCount = player.tickCount,
        )
        frame = healthFrame
        setBounds(healthFrame.width, healthFrame.height)
    }

    override fun UiScope.drawUi(deltaTracker: DeltaTracker) {
        val frame = frame ?: return
        if (frame.showText) {
            drawTextRow(frame)
        }
        if (frame.showHearts) {
            drawAbsorptionHeartGrid(frame)
            drawHealthHeartGrid(frame)
        }
    }

    private fun UiScope.drawTextRow(frame: HealthFrame) {
        val textRenderer = textRendererSupplier.get()
        var cursorX = (frame.width - frame.textRowWidth) * 0.5f
        val iconY = (frame.textRowHeight - HEART_SIZE * frame.scale) * 0.5f
        val textY = (frame.textRowHeight - frame.textHeight) * 0.5f

        TextWithShadow(frame.healthText, cursorX, textY, frame.textFontSize, frame.healthColor)
        cursorX += textRenderer.getWidth(frame.healthText, frame.textFontSize) + TEXT_ICON_GAP * frame.scale
        drawHeart(HeartType.NORMAL.full, cursorX, iconY, frame.scale)
        cursorX += HEART_SIZE * frame.scale

        val absorptionText = frame.absorptionText ?: return
        cursorX += ENTRY_GAP * frame.scale
        TextWithShadow(absorptionText, cursorX, textY, frame.textFontSize, ABSORPTION_TEXT_COLOR)
        cursorX += textRenderer.getWidth(absorptionText, frame.textFontSize) + TEXT_ICON_GAP * frame.scale
        drawHeart(HeartType.ABSORBING.full, cursorX, iconY, frame.scale)
    }

    private fun UiScope.drawHealthHeartGrid(frame: HealthFrame) {
        if (frame.healthContainerCount <= 0) return
        val bottomRowY = heartBottomRowY(frame)

        for (containerIndex in frame.healthContainerCount - 1 downTo 0) {
            val row = containerIndex / HEARTS_PER_ROW
            val column = containerIndex % HEARTS_PER_ROW
            val rowWidth = heartRowWidth(frame, frame.healthContainerCount, row)
            val rowX = (frame.width - rowWidth) * 0.5f
            val x = rowX + column * HEART_SPACING * frame.scale
            var y = bottomRowY - row * (HEART_SIZE + ROW_GAP) * frame.scale

            if (containerIndex < frame.wobbleOffsets.size) {
                y += frame.wobbleOffsets[containerIndex] * frame.scale
            }
            if (containerIndex == frame.regenOffsetIndex) {
                y -= 2.0f * frame.scale
            }

            drawHeart(
                HeartType.CONTAINER.getSprite(frame.hardcore, false, frame.blinking),
                x,
                y,
                frame.scale,
            )

            val halves = containerIndex * 2
            if (frame.blinking && halves < frame.displayedHealth) {
                val halfHeart = halves + 1 == frame.displayedHealth
                drawHeart(
                    frame.heartType.getSprite(frame.hardcore, halfHeart, true),
                    x,
                    y,
                    frame.scale,
                )
            }

            if (halves < frame.currentHealth) {
                val halfHeart = halves + 1 == frame.currentHealth
                drawHeart(
                    frame.heartType.getSprite(frame.hardcore, halfHeart, false),
                    x,
                    y,
                    frame.scale,
                )
            }
        }
    }

    private fun UiScope.drawAbsorptionHeartGrid(frame: HealthFrame) {
        if (frame.absorptionContainerCount <= 0) return
        val bottomRowY = heartBottomRowY(frame)
        val healthRowCount = containerRowCount(frame.healthContainerCount)

        for (containerIndex in frame.absorptionContainerCount - 1 downTo 0) {
            val row = containerIndex / HEARTS_PER_ROW
            val column = containerIndex % HEARTS_PER_ROW
            val rowWidth = heartRowWidth(frame, frame.absorptionContainerCount, row)
            val rowX = when (frame.yellowHeartAlignment) {
                YellowHeartAlignment.Left -> 0.0f
                YellowHeartAlignment.Center -> (frame.width - rowWidth) * 0.5f
                YellowHeartAlignment.Right -> frame.width - rowWidth
            }
            val x = rowX + column * HEART_SPACING * frame.scale
            var y = bottomRowY - (healthRowCount + row) * (HEART_SIZE + ROW_GAP) * frame.scale
            val combinedIndex = frame.healthContainerCount + containerIndex

            if (combinedIndex < frame.wobbleOffsets.size) {
                y += frame.wobbleOffsets[combinedIndex] * frame.scale
            }
            if (combinedIndex == frame.regenOffsetIndex) {
                y -= 2.0f * frame.scale
            }

            drawHeart(
                HeartType.CONTAINER.getSprite(frame.hardcore, false, frame.blinking),
                x,
                y,
                frame.scale,
            )

            val absorptionHalves = containerIndex * 2
            if (absorptionHalves < frame.absorptionHalves) {
                val halfHeart = absorptionHalves + 1 == frame.absorptionHalves
                drawHeart(
                    HeartType.ABSORBING.getSprite(frame.hardcore, halfHeart, false),
                    x,
                    y,
                    frame.scale,
                )
            }
        }
    }

    private fun heartBottomRowY(frame: HealthFrame): Float {
        val rowCount = containerRowCount(frame.healthContainerCount) +
                containerRowCount(frame.absorptionContainerCount)
        val heartAreaTop = if (frame.showText) frame.textRowHeight + ROW_GAP * frame.scale else 0.0f
        return heartAreaTop + (rowCount - 1) * (HEART_SIZE + ROW_GAP) * frame.scale
    }

    private fun heartRowWidth(frame: HealthFrame, containerCount: Int, row: Int): Float {
        val columnsInRow = minOf(HEARTS_PER_ROW, containerCount - row * HEARTS_PER_ROW)
        return (columnsInRow - 1) * HEART_SPACING * frame.scale + HEART_SIZE * frame.scale
    }

    private fun containerRowCount(containerCount: Int): Int =
        (containerCount + HEARTS_PER_ROW - 1) / HEARTS_PER_ROW

    private fun UiScope.drawHeart(texture: Identifier, x: Float, y: Float, renderScale: Float) {
        Texture(
            texture,
            x,
            y,
            HEART_SIZE * renderScale,
            HEART_SIZE * renderScale,
            0.0f,
            0.0f,
            1.0f,
            1.0f,
            Color.WHITE,
        )
    }

    private fun createPreviewFrame(renderScale: Float): HealthFrame {
        return createFrame(
            renderScale = renderScale,
            health = 15.0f,
            absorption = 8.0f,
            maxHealth = 20.0f,
            currentHealth = 15,
            displayedHealth = 15,
            absorptionHalves = 8,
            heartType = HeartType.NORMAL,
            hardcore = false,
            blinking = false,
            regenOffsetIndex = -1,
            tickCount = 0,
        )
    }

    private fun createFrame(
        renderScale: Float,
        health: Float,
        absorption: Float,
        maxHealth: Float,
        currentHealth: Int,
        displayedHealth: Int,
        absorptionHalves: Int,
        heartType: HeartType,
        hardcore: Boolean,
        blinking: Boolean,
        regenOffsetIndex: Int,
        tickCount: Int,
    ): HealthFrame {
        val textRenderer = textRendererSupplier.get()
        val textFontSize = TEXT_FONT_SIZE * renderScale
        val textHeight = textRenderer.getHeight(textFontSize)
        val heartSize = HEART_SIZE * renderScale
        val textRowHeight = if (showText) maxOf(textHeight, heartSize) else 0.0f

        val healthText = decimalFormat.format(health / 2.0f)
        val absorptionText = if (absorption > 0.0f) decimalFormat.format(absorption / 2.0f) else null
        val healthColor = blendColors(
            HEALTH_COLOR_FRACTIONS,
            HEALTH_COLORS,
            (health / maxHealth).coerceIn(0.0f, 1.0f),
        )

        var textRowWidth = 0.0f
        if (showText) {
            textRowWidth = textRenderer.getWidth(healthText, textFontSize) +
                    TEXT_ICON_GAP * renderScale + heartSize
            if (absorptionText != null) {
                textRowWidth += ENTRY_GAP * renderScale +
                        textRenderer.getWidth(absorptionText, textFontSize) +
                        TEXT_ICON_GAP * renderScale + heartSize
            }
        }

        val requiredHealth = maxOf(currentHealth, displayedHealth) / 2.0f
        val healthContainerCount = Mth.ceil(maxOf(maxHealth, requiredHealth) / 2.0f)
        val absorptionContainerCount = Mth.ceil(absorptionHalves / 2.0f)
        val totalContainerCount = healthContainerCount + absorptionContainerCount
        val heartRowCount = containerRowCount(healthContainerCount) + containerRowCount(absorptionContainerCount)
        val visibleColumns = maxOf(
            minOf(HEARTS_PER_ROW, healthContainerCount),
            minOf(HEARTS_PER_ROW, absorptionContainerCount),
        )
        val heartGridWidth = if (visibleColumns > 0) {
            (visibleColumns - 1) * HEART_SPACING * renderScale + heartSize
        } else {
            0.0f
        }
        val heartGridHeight = if (heartRowCount > 0) {
            heartRowCount * heartSize + (heartRowCount - 1) * ROW_GAP * renderScale
        } else {
            0.0f
        }

        val contentWidth = maxOf(
            if (showText) textRowWidth else 0.0f,
            if (showHearts) heartGridWidth else 0.0f,
        )
        val contentHeight = when {
            showText && showHearts && totalContainerCount > 0 ->
                textRowHeight + ROW_GAP * renderScale + heartGridHeight

            showText -> textRowHeight
            showHearts -> heartGridHeight
            else -> 0.0f
        }
        val width = maxOf(contentWidth, MIN_CONTENT_SIZE * renderScale)
        val height = maxOf(contentHeight, MIN_CONTENT_SIZE * renderScale)

        val wobbleOffsets = if (currentHealth + absorptionHalves <= 4) {
            val random = Random(tickCount.toLong() * 312871L)
            IntArray(totalContainerCount) { random.nextInt(2) }
        } else {
            IntArray(0)
        }

        return HealthFrame(
            healthText = healthText,
            absorptionText = absorptionText,
            healthColor = healthColor,
            currentHealth = currentHealth,
            displayedHealth = displayedHealth,
            absorptionHalves = absorptionHalves,
            healthContainerCount = healthContainerCount,
            absorptionContainerCount = absorptionContainerCount,
            yellowHeartAlignment = yellowHeartAlignment,
            heartType = heartType,
            hardcore = hardcore,
            blinking = blinking,
            regenOffsetIndex = regenOffsetIndex,
            wobbleOffsets = wobbleOffsets,
            scale = renderScale,
            showText = showText,
            showHearts = showHearts,
            textFontSize = textFontSize,
            textHeight = textHeight,
            textRowWidth = textRowWidth,
            textRowHeight = textRowHeight,
            width = width,
            height = height,
        )
    }

    private fun updateHealthState(player: Player) {
        val currentHealth = Mth.ceil(player.health)

        if (!healthStateInitialized) {
            lastHealth = currentHealth
            displayHealth = currentHealth
            healthStateInitialized = true
            return
        }

        if (currentHealth != lastHealth && player.invulnerableTime > 0) {
            blinkUntilTick = player.tickCount + (if (currentHealth < lastHealth) 20 else 10)
        }

        lastHealth = currentHealth
        if (player.tickCount >= blinkUntilTick) {
            displayHealth = currentHealth
        }
    }

    private fun resetHealthState() {
        healthStateInitialized = false
        lastHealth = 0
        displayHealth = 0
        blinkUntilTick = -1
        frame = null
    }

    private fun blendColors(fractions: FloatArray, colors: Array<Color>, progressValue: Float): Color {
        val progress = progressValue.coerceIn(0.0f, 1.0f)
        if (progress <= fractions.first()) return colors.first()
        if (progress >= fractions.last()) return colors.last()

        for (index in 0 until fractions.lastIndex) {
            val start = fractions[index]
            val end = fractions[index + 1]
            if (progress in start..end) {
                val weight = (progress - start) / (end - start)
                return ColorUtils.interpolateColor(colors[index], colors[index + 1], weight)
            }
        }
        return colors.last()
    }

    private enum class HeartType(
        val full: Identifier,
        val fullBlinking: Identifier,
        val half: Identifier,
        val halfBlinking: Identifier,
        val hardcoreFull: Identifier,
        val hardcoreFullBlinking: Identifier,
        val hardcoreHalf: Identifier,
        val hardcoreHalfBlinking: Identifier,
    ) {
        CONTAINER(
            heartTexture("container"),
            heartTexture("container_blinking"),
            heartTexture("container"),
            heartTexture("container_blinking"),
            heartTexture("container_hardcore"),
            heartTexture("container_hardcore_blinking"),
            heartTexture("container_hardcore"),
            heartTexture("container_hardcore_blinking"),
        ),
        NORMAL(
            heartTexture("full"),
            heartTexture("full_blinking"),
            heartTexture("half"),
            heartTexture("half_blinking"),
            heartTexture("hardcore_full"),
            heartTexture("hardcore_full_blinking"),
            heartTexture("hardcore_half"),
            heartTexture("hardcore_half_blinking"),
        ),
        POISONED(
            heartTexture("poisoned_full"),
            heartTexture("poisoned_full_blinking"),
            heartTexture("poisoned_half"),
            heartTexture("poisoned_half_blinking"),
            heartTexture("poisoned_hardcore_full"),
            heartTexture("poisoned_hardcore_full_blinking"),
            heartTexture("poisoned_hardcore_half"),
            heartTexture("poisoned_hardcore_half_blinking"),
        ),
        WITHERED(
            heartTexture("withered_full"),
            heartTexture("withered_full_blinking"),
            heartTexture("withered_half"),
            heartTexture("withered_half_blinking"),
            heartTexture("withered_hardcore_full"),
            heartTexture("withered_hardcore_full_blinking"),
            heartTexture("withered_hardcore_half"),
            heartTexture("withered_hardcore_half_blinking"),
        ),
        ABSORBING(
            heartTexture("absorbing_full"),
            heartTexture("absorbing_full_blinking"),
            heartTexture("absorbing_half"),
            heartTexture("absorbing_half_blinking"),
            heartTexture("absorbing_hardcore_full"),
            heartTexture("absorbing_hardcore_full_blinking"),
            heartTexture("absorbing_hardcore_half"),
            heartTexture("absorbing_hardcore_half_blinking"),
        ),
        FROZEN(
            heartTexture("frozen_full"),
            heartTexture("frozen_full_blinking"),
            heartTexture("frozen_half"),
            heartTexture("frozen_half_blinking"),
            heartTexture("frozen_hardcore_full"),
            heartTexture("frozen_hardcore_full_blinking"),
            heartTexture("frozen_hardcore_half"),
            heartTexture("frozen_hardcore_half_blinking"),
        );

        fun getSprite(isHardcore: Boolean, isHalf: Boolean, isBlinking: Boolean): Identifier {
            if (!isHardcore) {
                if (isHalf) return if (isBlinking) halfBlinking else half
                return if (isBlinking) fullBlinking else full
            }
            if (isHalf) return if (isBlinking) hardcoreHalfBlinking else hardcoreHalf
            return if (isBlinking) hardcoreFullBlinking else hardcoreFull
        }

        companion object {

            fun forPlayer(player: Player): HeartType {
                if (player.hasEffect(MobEffects.POISON)) return POISONED
                if (player.hasEffect(MobEffects.WITHER)) return WITHERED
                if (player.isFullyFrozen) return FROZEN
                return NORMAL
            }
        }
    }

    private data class HealthFrame(
        val healthText: String,
        val absorptionText: String?,
        val healthColor: Color,
        val currentHealth: Int,
        val displayedHealth: Int,
        val absorptionHalves: Int,
        val healthContainerCount: Int,
        val absorptionContainerCount: Int,
        val yellowHeartAlignment: YellowHeartAlignment,
        val heartType: HeartType,
        val hardcore: Boolean,
        val blinking: Boolean,
        val regenOffsetIndex: Int,
        val wobbleOffsets: IntArray,
        val scale: Float,
        val showText: Boolean,
        val showHearts: Boolean,
        val textFontSize: Float,
        val textHeight: Float,
        val textRowWidth: Float,
        val textRowHeight: Float,
        val width: Float,
        val height: Float,
    )

    private const val HEART_SIZE = 9.0f
    private const val HEART_SPACING = 8.0f
    private const val HEARTS_PER_ROW = 10
    private const val ROW_GAP = 1.0f
    private const val TEXT_FONT_SIZE = 8.0f
    private const val TEXT_ICON_GAP = 1.5f
    private const val ENTRY_GAP = 4.0f
    private const val MIN_CONTENT_SIZE = 1.0f
    private const val DEFAULT_WIDTH = 82.0f
    private const val DEFAULT_HEIGHT = 20.0f

    private val ABSORPTION_TEXT_COLOR: Color = Color(255, 255, 85)

    /**
     * `UiScope.Texture` 从纹理管理器读取原图，不能直接使用 GUI 精灵图集的短键。
     */
    private fun heartTexture(name: String): Identifier =
        Identifier.withDefaultNamespace("textures/gui/sprites/hud/heart/$name.png")

}
