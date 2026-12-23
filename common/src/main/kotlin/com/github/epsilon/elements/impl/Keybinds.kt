package com.github.epsilon.elements.impl

import com.github.epsilon.elements.HudModule
import com.github.epsilon.graphics.render2d.TextMetrics
import com.github.epsilon.graphics.shaders.BlurShader
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.gui.hudeditor.HudEditorScreen
import com.github.epsilon.gui.lib.RoundRect
import com.github.epsilon.gui.lib.Shadow
import com.github.epsilon.gui.lib.Text
import com.github.epsilon.gui.lib.UiScope
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.managers.ModuleManager
import com.github.epsilon.modules.Module
import net.minecraft.client.DeltaTracker
import java.awt.Color
import java.util.Locale
import kotlin.math.roundToInt

object Keybinds : HudModule("Keybinds", 148.0f, 44.0f) {

    private val scale by doubleSetting("Scale", 1.0, 0.5..2.0, 0.05)
    private val backgroundColor by colorSetting("Background Color", Color(0, 0, 0, 128), true)
    private val keybindColor by colorSetting("Keybind Color", Color(181, 181, 181, 255), true)
    private val lowercase by boolSetting("Lowercase", false)
    private val autoHidden by boolSetting("Auto Hidden", false)
    private val animMode by enumSetting("Anim Mode", AnimMode.Both)
    private val cornerRadius by doubleSetting("Corner Radius", 9.0, 0.0..12.0, 0.5)
    private val shadowColor by colorSetting("Shadow Color", Color(0, 0, 0, 115), true)
    private val shadowBlur by doubleSetting("Shadow Blur", 8.0, 0.0..24.0, 1.0)
    private val blurStrength by intSetting("Blur Strength", 6, 0..16, 1)

    private val textMetrics by lazy { TextMetrics() }
    private val rowStates = LinkedHashMap<Module, RowState>()
    private val headerWidth = EasedValue(HEADER_MIN_TITLE_WIDTH, HEADER_RESIZE_DURATION)
    private val headerVisibility = EasedValue(0.0f, ROW_ANIMATION_DURATION)
    private val rowWidthAnimation = EasedValue(0.0f, HEADER_RESIZE_DURATION)
    private val contentHeight = EasedValue(HEADER_HEIGHT, CONTENT_RESIZE_DURATION)
    private var layoutEntries: List<AnimatedEntry> = emptyList()
    private var headerProgress = 0.0f
    private var headerTitleWidth = HEADER_MIN_TITLE_WIDTH
    private var rowWidth = 0.0f

    override fun measure(deltaTracker: DeltaTracker) {
        val now = System.currentTimeMillis()
        val uiScale = scale.toFloat()
        val title = displayText(translatedName)
        val headerFontSize = HEADER_FONT_SIZE * uiScale
        val rowFontSize = ROW_FONT_SIZE * uiScale
        val titleWidth = textMetrics.getWidth(title, headerFontSize) + HORIZONTAL_PADDING * 2.0f * uiScale

        val entries = ModuleManager.getModules()
            .asSequence()
            .filter { module ->
                module.isEnabled && !module.isHidden && module.keyBind != KeybindUtils.NONE
                    && module.category != null && module.name.isNotBlank()
            }
            .map { module ->
                val moduleName = displayText(module.translatedName)
                val keyName = displayText(KeybindUtils.format(module.keyBind))
                val moduleWidth = textMetrics.getWidth(moduleName, rowFontSize)
                val keyWidth = textMetrics.getWidth(keyName, rowFontSize)
                Entry(
                    module,
                    moduleName,
                    keyName,
                    keyWidth,
                    moduleWidth + COLUMN_GAP * uiScale + keyWidth + HORIZONTAL_PADDING * 2.0f * uiScale,
                )
            }
            .sortedByDescending(Entry::width)
            .toList()

        val preview = mc.gui.screen() is HudEditorScreen
        val headerTarget = if (autoHidden && entries.isEmpty() && !preview) 0.0f else 1.0f
        headerVisibility.animateTo(headerTarget, now)
        headerProgress = headerVisibility.value(now)

        val visibleModules = HashSet<Module>(entries.size)
        entries.forEachIndexed { index, entry ->
            visibleModules += entry.module
            val targetY = HEADER_HEIGHT + SECTION_GAP + index * (ROW_HEIGHT + ROW_GAP)
            val state = rowStates.getOrPut(entry.module) {
                RowState(entry, targetY)
            }
            state.entry = entry
            state.targetY = targetY
            state.y.animateTo(targetY, now)
            state.visibility.animateTo(1.0f, now)
        }

        val iterator = rowStates.iterator()
        while (iterator.hasNext()) {
            val (module, state) = iterator.next()
            if (module !in visibleModules) {
                state.visibility.animateTo(0.0f, now)
                if (state.visibility.value(now) <= ROW_REMOVE_THRESHOLD) {
                    iterator.remove()
                }
            }
        }

        layoutEntries = rowStates.values
            .map { state -> AnimatedEntry(state.entry, state.y.value(now), state.visibility.value(now)) }
            .filter { it.progress > ROW_REMOVE_THRESHOLD }
            .sortedBy(AnimatedEntry::y)

        val targetRowWidth = layoutEntries.maxOfOrNull { it.entry.width } ?: 0.0f
        rowWidthAnimation.animateTo(targetRowWidth, now)

        val headerOffset = (ICON_PILL_WIDTH + HEADER_GAP) * uiScale
        val desiredWidth = maxOf(HEADER_MIN_TITLE_WIDTH * uiScale, titleWidth, targetRowWidth - headerOffset)
        headerWidth.animateTo(desiredWidth, now)
        headerTitleWidth = headerWidth.value(now)

        val targetHeight = rowStates.values.maxOfOrNull { it.targetY + ROW_HEIGHT } ?: HEADER_HEIGHT
        contentHeight.animateTo(maxOf(HEADER_HEIGHT, targetHeight), now)
        val totalHeaderWidth = headerOffset + headerTitleWidth
        rowWidth = maxOf(rowWidthAnimation.value(now), totalHeaderWidth)
        setBounds(rowWidth, contentHeight.value(now) * uiScale)
    }

    override fun UiScope.drawUi(deltaTracker: DeltaTracker) {
        val uiScale = scale.toFloat()
        val iconPillWidth = ICON_PILL_WIDTH * uiScale
        val headerGap = HEADER_GAP * uiScale
        val headerHeight = HEADER_HEIGHT * uiScale
        val rowHeight = ROW_HEIGHT * uiScale
        val headerFontSize = HEADER_FONT_SIZE * uiScale
        val headerIconFontSize = HEADER_ICON_FONT_SIZE * uiScale
        val rowFontSize = ROW_FONT_SIZE * uiScale
        val padding = HORIZONTAL_PADDING * uiScale
        val radius = (cornerRadius.toFloat() * uiScale).coerceIn(0.0f, rowHeight * 0.5f)

        val slide = animMode != AnimMode.Fade
        val fade = animMode != AnimMode.Slide
        if (headerProgress > ROW_REMOVE_THRESHOLD) {
            val headerX = if (slide) -ROW_SLIDE_DISTANCE * uiScale * (1.0f - headerProgress) else 0.0f
            val headerOpacity = if (fade) headerProgress else 1.0f
            drawPill(headerX, 0.0f, iconPillWidth, headerHeight, radius, headerOpacity, uiScale)
            drawPill(
                headerX + iconPillWidth + headerGap,
                0.0f,
                headerTitleWidth,
                headerHeight,
                radius,
                headerOpacity,
                uiScale,
            )

            val iconWidth = textMetrics.getWidth(IconChars.KEYBOARD_FILL, headerIconFontSize, StaticFontLoader.ICONS)
            val iconBounds = textMetrics.getGlyphInkBounds(IconChars.KEYBOARD_FILL, headerIconFontSize, StaticFontLoader.ICONS)
            val iconY = if (iconBounds != null) {
                (headerHeight - iconBounds.height) * 0.5f - iconBounds.top
            } else {
                (headerHeight - textMetrics.getHeight(headerIconFontSize, StaticFontLoader.ICONS)) * 0.5f
            }
            Text(
                IconChars.KEYBOARD_FILL,
                headerX + (iconPillWidth - iconWidth) * 0.5f,
                iconY,
                headerIconFontSize,
                withOpacity(HEADER_TEXT_COLOR, headerOpacity),
                StaticFontLoader.ICONS,
            )

            val title = displayText(translatedName)
            val titleHeight = textMetrics.getHeight(headerFontSize)
            Text(
                title,
                headerX + iconPillWidth + headerGap + (headerTitleWidth - textMetrics.getWidth(title, headerFontSize)) * 0.5f,
                (headerHeight - titleHeight) * 0.5f,
                headerFontSize,
                withOpacity(HEADER_TEXT_COLOR, headerOpacity),
            )
        }

        val nameHeight = textMetrics.getHeight(rowFontSize)
        for (animatedEntry in layoutEntries) {
            val entry = animatedEntry.entry
            val progress = animatedEntry.progress
            val x = if (slide) -ROW_SLIDE_DISTANCE * uiScale * (1.0f - progress) else 0.0f
            val opacity = if (fade) progress else 1.0f
            val y = animatedEntry.y * uiScale
            drawPill(x, y, rowWidth, rowHeight, radius, opacity, uiScale)

            Text(
                entry.moduleName,
                x + padding,
                y + (rowHeight - nameHeight) * 0.5f,
                rowFontSize,
                withOpacity(ROW_TEXT_COLOR, opacity),
            )
            Text(
                entry.keyName,
                x + rowWidth - padding - entry.keyWidth,
                y + (rowHeight - nameHeight) * 0.5f,
                rowFontSize,
                withOpacity(keybindColor, opacity),
            )
        }
    }

    private fun UiScope.drawPill(
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        radius: Float,
        opacity: Float,
        uiScale: Float,
    ) {
        if (blurStrength > 0 && opacity > 0.0f) {
            BlurShader.render(
                origin.x + x,
                origin.y + y,
                width,
                height,
                radius,
                blurStrength * uiScale * opacity,
            )
        }
        val animatedShadowColor = withOpacity(shadowColor, opacity)
        if (shadowBlur > 0.0 && animatedShadowColor.alpha > 0) {
            Shadow(x, y, width, height, radius, shadowBlur.toFloat() * uiScale, animatedShadowColor)
        }
        RoundRect(x, y, width, height, radius, withOpacity(backgroundColor, opacity))
    }

    private fun displayText(value: String): String =
        if (lowercase) value.lowercase(Locale.ROOT) else value

    private fun withOpacity(color: Color, opacity: Float): Color =
        Color(color.red, color.green, color.blue, (color.alpha * opacity.coerceIn(0.0f, 1.0f)).roundToInt())

    private data class Entry(
        val module: Module,
        val moduleName: String,
        val keyName: String,
        val keyWidth: Float,
        val width: Float,
    )

    private data class AnimatedEntry(val entry: Entry, val y: Float, val progress: Float)

    private enum class AnimMode {
        Slide,
        Fade,
        Both,
    }

    private class RowState(entry: Entry, initialY: Float) {
        var entry: Entry = entry
        var targetY: Float = initialY
        val visibility = EasedValue(0.0f, ROW_ANIMATION_DURATION)
        val y = EasedValue(initialY, ROW_POSITION_DURATION)
    }

    private class EasedValue(
        initialValue: Float,
        private val durationMillis: Long,
        private val easing: Easing = Easing.EASE_OUT_CUBIC,
    ) {
        private var startValue = initialValue
        private var targetValue = initialValue
        private var startTime = System.currentTimeMillis()

        fun animateTo(target: Float, now: Long) {
            if (targetValue == target) return
            startValue = value(now)
            targetValue = target
            startTime = now
        }

        fun value(now: Long): Float {
            if (durationMillis <= 0L) return targetValue
            val progress = ((now - startTime).toFloat() / durationMillis).coerceIn(0.0f, 1.0f)
            val eased = easing.function.apply(progress)
            return startValue + (targetValue - startValue) * eased
        }
    }

    private const val ICON_PILL_WIDTH = 24.0f
    private const val HEADER_GAP = 4.0f
    private const val HEADER_HEIGHT = 20.0f
    private const val HEADER_FONT_SIZE = 8.0f
    private const val HEADER_ICON_FONT_SIZE = 12.0f
    private const val HEADER_MIN_TITLE_WIDTH = 48.0f
    private const val ROW_HEIGHT = 20.0f
    private const val ROW_GAP = 4.0f
    private const val SECTION_GAP = 5.0f
    private const val HORIZONTAL_PADDING = 8.0f
    private const val COLUMN_GAP = 18.0f
    private const val ROW_FONT_SIZE = 7.6f
    private const val ROW_SLIDE_DISTANCE = 9.0f
    private const val ROW_ANIMATION_DURATION = 230L
    private const val ROW_POSITION_DURATION = 300L
    private const val HEADER_RESIZE_DURATION = 320L
    private const val CONTENT_RESIZE_DURATION = 300L
    private const val ROW_REMOVE_THRESHOLD = 0.005f

    private val HEADER_TEXT_COLOR = Color(245, 246, 249, 255)
    private val ROW_TEXT_COLOR = Color(240, 242, 246, 255)

}
