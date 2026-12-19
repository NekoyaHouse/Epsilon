package com.github.epsilon.elements.impl.island.instance.impl

import com.github.epsilon.elements.impl.island.IslandPalette
import com.github.epsilon.elements.impl.island.instance.LandInstance
import com.github.epsilon.elements.impl.island.pattern.impl.CheckPattern
import com.github.epsilon.graphics.renderers.TextRenderer
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.graphics.text.ttf.TtfFontLoader
import com.github.epsilon.gui.lib.*
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.kernel.render.animation.Animation
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.kernel.time.TickTimer
import com.github.epsilon.modules.impl.ClientSetting
import net.minecraft.client.renderer.texture.TextureAtlasSprite
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.ItemStack
import java.awt.Color
import java.util.function.Supplier
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

class ScaffoldBlocksInstance(
    private val countSupplier: Supplier<Int>,
    private val iconSupplier: Supplier<ItemStack>,
    private val textRendererSupplier: Supplier<TextRenderer>,
    pattern: CheckPattern,
) : LandInstance(pattern, 4) {

    private val max: Int = maxOf(1, countSupplier.get())

    private val progress = Animation(Easing.DECELERATE, 100)
    private val countAnim = Animation(Easing.DECELERATE, 560)

    private val iconRefreshTimer = TickTimer()
    private var iconSprite: TextureAtlasSprite? = null
    private var iconTint: Color = Color.WHITE

    private var lastUpdateNs: Long = System.nanoTime()
    private var spinAngleDeg: Float = 0f
    private var startCount: Int
    private var targetCount: Int

    init {
        val initial = maxOf(0, countSupplier.get())
        this.startCount = initial
        this.targetCount = initial
        this.countAnim.startValue = initial.toFloat()
    }

    override fun update() {
        targetWidth = PADDING_LEFT + ICON_SIZE + GAP + RING_SIZE + PADDING_Y
        targetHeight = PADDING_Y * 2f + maxOf(ICON_SIZE, RING_SIZE)
        targetRadius = targetHeight * 0.5f

        val count = maxOf(0, countSupplier.get())
        progress.run((count / max.toFloat()).coerceIn(0f, 1f))

        if (count != targetCount) {
            startCount = (countAnim.value).roundToInt()
            targetCount = count
        }
        countAnim.run(count.toFloat())
        if (startCount != targetCount && (countAnim.value).roundToInt() == targetCount) {
            startCount = targetCount
        }

        val nowNs = System.nanoTime()
        val deltaSeconds = ((nowNs - lastUpdateNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
        lastUpdateNs = nowNs
        spinAngleDeg = (spinAngleDeg + SPIN_DEGREES_PER_SECOND * deltaSeconds) % 360f

        if (iconSprite == null || iconRefreshTimer.tickAndReset(350L)) {
            updateIconTexture(iconSupplier.get())
        }
    }

    override fun draw(scope: UiScope, width: Float, height: Float) {
        drawBlockTexture(scope, height)

        val ringRadius = (RING_SIZE - RING_STROKE) * 0.5f
        val centerX = width - PADDING_Y - RING_SIZE * 0.5f
        val centerY = height * 0.5f

        scope.Circle(centerX, centerY, ringRadius, RING_STROKE, fade(IslandPalette.TRACK))

        val progressValue = progress.value.coerceIn(0f, 1f)
        if (progressValue > 0f) {
            scope.GradientArc(
                centerX, centerY, ringRadius, RING_STROKE,
                -90f, progressValue * 359f, true, spinAngleDeg,
                fade(IslandPalette.ACCENT),
                fade(IslandPalette.ACCENT_ALT),
                fade(IslandPalette.SUCCESS)
            )
        }

        drawRollingCount(scope, centerX, centerY)
    }

    private fun updateIconTexture(stack: ItemStack) {
        iconSprite = null
        iconTint = Color.WHITE
        if (stack.isEmpty) return
        val blockItem = stack.item as? BlockItem ?: return

        val state = blockItem.block.defaultBlockState()
        iconSprite = mc.modelManager.blockStateModelSet.getParticleMaterial(state).sprite()

        val tintSource = mc.blockColors.getTintSource(state, 0) ?: return
        runSafe {
            val tint = tintSource.colorAsTerrainParticle(state, level, player.blockPosition())
            iconTint = Color(tint, true)
        }
    }

    private fun drawBlockTexture(scope: UiScope, height: Float) {
        val sprite = iconSprite ?: return
        val iconY = (height - ICON_SIZE) * 0.5f
        scope.RoundedTexture(
            sprite.atlasLocation(),
            PADDING_LEFT, iconY, ICON_SIZE, ICON_SIZE, ICON_RADIUS,
            sprite.u0, sprite.v0, sprite.u1, sprite.v1,
            fade(iconTint)
        )
    }

    private fun drawRollingCount(scope: UiScope, centerX: Float, centerY: Float) {
        val textRenderer = textRendererSupplier.get()
        val font = resolveCountFont()
        val textHeight = textRenderer.getHeight(TEXT_SCALE, font)
        val baseY = centerY - textHeight * 0.5f

        if (startCount == targetCount) {
            drawCentered(
                scope,
                maxOf(0, targetCount).toString(),
                centerX,
                baseY,
                fade(IslandPalette.TEXT_PRIMARY),
                font
            )
            return
        }

        val direction = if (targetCount > startCount) 1 else -1
        val distance = abs(targetCount - startCount)
        if (distance <= 0) {
            drawCentered(
                scope,
                maxOf(0, targetCount).toString(),
                centerX,
                baseY,
                fade(IslandPalette.TEXT_PRIMARY),
                font
            )
            return
        }

        val progressed = abs(countAnim.value - startCount)
        val step = minOf(floor(progressed.toDouble()).toInt(), distance)
        if (step >= distance) {
            drawCentered(
                scope,
                maxOf(0, targetCount).toString(),
                centerX,
                baseY,
                fade(IslandPalette.TEXT_PRIMARY),
                font
            )
            return
        }

        val localProgress = (progressed - step).coerceIn(0f, 1f)
        val current = startCount + direction * (distance - 1).coerceIn(0, step)
        drawDigitRoll(scope, textRenderer, font, centerX, baseY, current, current + direction, direction, localProgress)
    }

    private fun drawDigitRoll(
        scope: UiScope,
        textRenderer: TextRenderer,
        font: TtfFontLoader,
        centerX: Float,
        baseY: Float,
        current: Int,
        next: Int,
        direction: Int,
        localProgress: Float,
    ) {
        val currentText = maxOf(0, current).toString()
        val nextText = maxOf(0, next).toString()
        val length = maxOf(currentText.length, nextText.length)

        val cellWidths = FloatArray(length)
        var totalWidth = 0f
        val zeroWidth = textRenderer.getWidth("0", TEXT_SCALE, font)
        for (i in 0 until length) {
            val a = paddedChar(currentText, length, i)
            val b = paddedChar(nextText, length, i)
            val cell = maxOf(maxOf(charWidth(textRenderer, font, a), charWidth(textRenderer, font, b)), zeroWidth)
            cellWidths[i] = cell
            totalWidth += cell
        }

        val textHeight = textRenderer.getHeight(TEXT_SCALE, font)
        val eased = Easing.EASE_IN_OUT_CUBIC.function.apply(localProgress)
        val finalTotalWidth = totalWidth
        scope.Clip(
            centerX - totalWidth * 0.5f - 2f, baseY - textHeight * 0.6f, totalWidth + 4f, textHeight * 2.2f
        ) {
            var cellX = centerX - finalTotalWidth * 0.5f
            for (i in 0 until length) {
                val cell = cellWidths[i]
                val cellCenterX = cellX + cell * 0.5f

                val currentChar = paddedChar(currentText, length, i)
                val nextChar = paddedChar(nextText, length, i)

                if (currentChar == nextChar) {
                    if (currentChar != ' ') {
                        drawCentered(
                            this,
                            currentChar.toString(),
                            cellCenterX,
                            baseY,
                            fade(IslandPalette.TEXT_PRIMARY),
                            font
                        )
                    }
                } else {
                    val currentY = baseY + (if (direction > 0) -eased else eased) * DIGIT_ROLL_STEP
                    val nextY = baseY + (if (direction > 0) (1f - eased) else -(1f - eased)) * DIGIT_ROLL_STEP

                    if (currentChar != ' ') {
                        drawCentered(
                            this, currentChar.toString(), cellCenterX, currentY,
                            fade(withAlpha(IslandPalette.TEXT_PRIMARY, 1f - eased)), font
                        )
                    }
                    if (nextChar != ' ') {
                        drawCentered(
                            this, nextChar.toString(), cellCenterX, nextY,
                            fade(withAlpha(IslandPalette.TEXT_PRIMARY, eased)), font
                        )
                    }
                }

                cellX += cell
            }
        }
    }

    private fun drawCentered(
        scope: UiScope,
        text: String,
        centerX: Float,
        y: Float,
        color: Color,
        font: TtfFontLoader
    ) {
        val width = textRendererSupplier.get().getWidth(text, TEXT_SCALE, font)
        scope.Text(text, centerX - width * 0.5f, y, TEXT_SCALE, color, font)
    }

    private fun charWidth(textRenderer: TextRenderer, font: TtfFontLoader, c: Char): Float {
        if (c == ' ') return 0f
        return textRenderer.getWidth(c.toString(), TEXT_SCALE, font)
    }

    private fun resolveCountFont(): TtfFontLoader {
        return if (ClientSetting.font == ClientSetting.FontMode.Default) {
            StaticFontLoader.DEFAULT_BOLD
        } else {
            StaticFontLoader.defaultFont()
        }
    }

    private companion object {

        private const val PADDING_LEFT = 8f
        private const val PADDING_Y = 6f
        private const val ICON_SIZE = 22f
        private const val ICON_RADIUS = ICON_SIZE * 0.4f
        private const val GAP = 7f
        private const val RING_SIZE = 26f
        private const val RING_STROKE = 2.4f
        private const val TEXT_SCALE = 8.5f
        private const val DIGIT_ROLL_STEP = 9f
        private const val SPIN_DEGREES_PER_SECOND = 240f

        private fun paddedChar(text: String, length: Int, index: Int): Char {
            val pad = length - text.length
            val source = index - pad
            if (source < 0 || source >= text.length) return ' '
            return text[source]
        }

        private fun withAlpha(color: Color, alphaMul: Float): Color {
            val alpha = (color.alpha * alphaMul).toInt().coerceIn(0, 255)
            return Color(color.red, color.green, color.blue, alpha)
        }

    }

}
