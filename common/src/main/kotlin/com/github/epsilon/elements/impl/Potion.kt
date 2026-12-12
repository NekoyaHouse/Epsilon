package com.github.epsilon.elements.impl

import com.github.epsilon.elements.HudModule
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.renderers.TextRenderer
import com.github.epsilon.graphics.shaders.BlurShader
import com.github.epsilon.gui.hudeditor.HudEditorScreen
import com.github.epsilon.gui.lib.*
import com.github.epsilon.kernel.render.ColorUtils
import com.github.epsilon.kernel.render.animation.Easing
import com.google.common.base.Suppliers
import net.minecraft.client.DeltaTracker
import net.minecraft.client.gui.Hud
import net.minecraft.client.renderer.texture.TextureAtlasSprite
import net.minecraft.core.Holder
import net.minecraft.data.AtlasIds
import net.minecraft.network.chat.Component
import net.minecraft.util.Mth
import net.minecraft.util.StringUtil
import net.minecraft.world.effect.MobEffect
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import java.awt.Color
import java.util.function.Supplier
import kotlin.math.*

/**
 * 药水状态效果 HUD：展示当前玩家的激活状态效果，支持圆弧剩余时间进度环（Arc）、
 * 柔和外阴影（Shadow）与磨砂背景模糊（Blur）。
 */
object Potion : HudModule("Potion", 12.0f, 120.0f, 124.0f, 32.0f) {

    private enum class Style {
        Card,
        Compact,
    }

    private enum class SortMode {
        Duration,
        Shortest,
        Alphabetical,
    }

    private enum class ArcColorMode {
        Effect,
        Custom,
    }

    private enum class ShadowColorMode {
        Effect,
        Custom,
    }

    private val style by enumSetting("Style", Style.Card)
    private val sortMode by enumSetting("Sort Mode", SortMode.Duration)
    private val scale by doubleSetting("Scale", 1.0, 0.5..2.0, 0.05)
    private val cornerRadius by doubleSetting("Corner Radius", 7.0, 0.0..18.0, 0.5)
    private val cardGap by doubleSetting("Gap", 4.0, 0.0..12.0, 0.5)
    private val maxPerRow by intSetting("Max Per Row", 6, 1..12, 1, { style == Style.Compact })
    private val showAmbient by boolSetting("Show Ambient", true)
    private val showLevel by boolSetting("Show Level", true)
    private val showDuration by boolSetting("Show Duration", true)
    private val lowTimeWarning by boolSetting("Low Time Warning", true)
    private val arcProgress by boolSetting("Duration Arc", true)
    private val arcStroke by doubleSetting("Arc Width", 1.8, 0.8..4.0, 0.1, { arcProgress })
    private val arcColorMode by enumSetting("Arc Color", ArcColorMode.Effect, { arcProgress })
    private val customArcColor by colorSetting(
        "Custom Arc Color",
        Color(120, 210, 255, 235),
        true,
        { arcProgress && arcColorMode == ArcColorMode.Custom }
    )
    private val backgroundColor by colorSetting("Background Color", Color(16, 19, 24, 138))
    private val textColor by colorSetting("Text Color", Color(246, 248, 252, 242))
    private val durationColor by colorSetting("Duration Color", Color(196, 206, 222, 210))
    private val textGlow by boolSetting("Text Glow", false)
    private val drawShadow by boolSetting("Drop Shadow", true)
    private val shadowBlur by doubleSetting("Shadow Blur", 10.0, 2.0..28.0, 1.0, { drawShadow })
    private val shadowColorMode by enumSetting("Shadow Color Mode", ShadowColorMode.Effect, { drawShadow })
    private val shadowColor by colorSetting(
        "Shadow Color",
        Color(0, 0, 0, 120),
        true,
        { drawShadow && shadowColorMode == ShadowColorMode.Custom }
    )
    private val shadowOpacity by doubleSetting(
        "Shadow Opacity",
        0.42,
        0.05..1.0,
        0.02,
        { drawShadow && shadowColorMode == ShadowColorMode.Effect }
    )
    private val backgroundBlur by boolSetting("Background Blur", true)
    private val blurStrength by intSetting("Blur Strength", 6, 1..16, 1, { backgroundBlur })

    private val textRendererSupplier: Supplier<TextRenderer> =
        Suppliers.memoize { TextRenderer.create() }

    private val effectStates: LinkedHashMap<Holder<MobEffect>, EffectAnimState> = LinkedHashMap()
    private val trackedMaxDurations: HashMap<Holder<MobEffect>, Int> = HashMap()
    private var lastFrameTimeMs: Long = 0L
    private var lastLayoutStyle: Style = Style.Card

    /** 本帧布局快照：measure 阶段写入，drawUi 阶段只读。 */
    private var frameItems: List<LayoutItem> = emptyList()
    private var frameBlurBatches: List<BlurBatch> = emptyList()
    private var frameStyle: Style = Style.Card
    private var frameScale: Float = 1.0f
    private var frameSpinAngleDeg: Float = 0.0f

    init {
        onEnable { resetState() }
        onDisable { resetState() }
        handler<GameLeftEvent> { resetState() }
    }

    override fun measure(deltaTracker: DeltaTracker) {
        val nowMs = System.currentTimeMillis()
        val deltaSec = if (lastFrameTimeMs == 0L) {
            0.016f
        } else {
            ((nowMs - lastFrameTimeMs) / 1000.0f).coerceIn(0.0f, 0.05f)
        }
        lastFrameTimeMs = nowMs

        val scaled = scale.toFloat()
        val currentStyle = style
        if (lastLayoutStyle != currentStyle) {
            lastLayoutStyle = currentStyle
            for (state in effectStates.values) {
                state.positionInitialized = false
            }
        }
        val textRenderer = textRendererSupplier.get()
        val partialTick = deltaTracker.getGameTimeDeltaPartialTick(false).coerceIn(0.0f, 1.0f)

        val activeSnapshots = collectSnapshots(partialTick)
        syncEffectStates(activeSnapshots, nowMs, deltaSec)

        val visibleStates = effectStates.values.filter { it.visibility > 0.005f }
        if (visibleStates.isEmpty()) {
            frameItems = emptyList()
            frameBlurBatches = emptyList()
            frameStyle = currentStyle
            frameScale = scaled
            setBounds(minBoundsWidth(currentStyle, scaled), minBoundsHeight(currentStyle, scaled))
            return
        }

        val sortedStates = sortStates(visibleStates)
        frameSpinAngleDeg = ((nowMs % 6000L) / 6000.0f) * 360.0f
        frameStyle = currentStyle
        frameScale = scaled

        if (currentStyle == Style.Card) {
            measureCards(textRenderer, sortedStates, scaled, deltaSec)
        } else {
            measureCompact(textRenderer, sortedStates, scaled, deltaSec)
        }
    }

    override fun UiScope.drawUi(deltaTracker: DeltaTracker) {
        val items = frameItems
        if (items.isEmpty()) return

        val textRenderer = textRendererSupplier.get()
        val scaled = frameScale

        if (backgroundBlur && frameBlurBatches.isNotEmpty()) {
            renderBlurBatches(frameBlurBatches)
        }

        if (drawShadow) {
            val blurRadius = shadowBlur.toFloat() * scaled
            for (item in items) {
                val cardShadowColor = resolveCardShadowColor(item.accentColor, item.alpha)
                Shadow(
                    item.x,
                    item.y,
                    item.width,
                    item.height,
                    item.radius,
                    blurRadius,
                    cardShadowColor
                )
            }
        }

        if (frameStyle == Style.Card) {
            for (item in items) {
                drawCard(textRenderer, item, scaled)
            }
        } else {
            for (item in items) {
                drawCompactTile(textRenderer, item, scaled)
            }
        }
    }

    private fun collectSnapshots(partialTick: Float): List<EffectSnapshot> {
        val player = mc.player
        val level = mc.level
        val tickrate = level?.tickRateManager()?.tickrate() ?: 20.0f
        val liveEffects = player?.activeEffects?.filter { showAmbient || !it.isAmbient }.orEmpty()

        if (liveEffects.isEmpty()) {
            return if (mc.gui.screen() is HudEditorScreen) {
                buildPreviewSnapshots(tickrate)
            } else {
                emptyList()
            }
        }

        val snapshots = ArrayList<EffectSnapshot>(liveEffects.size)
        for (instance in liveEffects) {
            val holder = instance.effect
            val infinite = instance.isInfiniteDuration
            val rawTicks = instance.duration
            val maxTicks = if (infinite) {
                1
            } else {
                updateTrackedMaxDuration(holder, rawTicks)
            }
            val smoothTicks = if (infinite) -1.0f else maxOf(0.0f, rawTicks - partialTick)
            val progress = if (infinite) 1.0f else (smoothTicks / maxOf(1.0f, maxTicks.toFloat())).coerceIn(0.0f, 1.0f)

            snapshots.add(
                EffectSnapshot(
                    effect = holder,
                    displayName = formatEffectTitle(holder, instance.amplifier),
                    levelTag = formatLevelTag(instance.amplifier),
                    durationText = formatDurationText(rawTicks, infinite, tickrate),
                    durationTicks = rawTicks,
                    amplifier = instance.amplifier,
                    infinite = infinite,
                    ambient = instance.isAmbient,
                    progress = progress,
                    accentColor = resolveEffectAccentColor(holder.value().color),
                    isPreview = false,
                )
            )
        }
        return snapshots
    }

    private fun buildPreviewSnapshots(tickrate: Float): List<EffectSnapshot> {
        val specs = listOf(
            PreviewSpec(MobEffects.SPEED, 2760, 3600, 1, false),
            PreviewSpec(MobEffects.FIRE_RESISTANCE, 140, 1200, 0, false),
            PreviewSpec(MobEffects.NIGHT_VISION, MobEffectInstance.INFINITE_DURATION, 1, 0, true),
        )
        return specs.map { spec ->
            val progress =
                if (spec.infinite) 1.0f else (spec.durationTicks.toFloat() / spec.maxTicks.toFloat()).coerceIn(
                    0.0f,
                    1.0f
                )
            EffectSnapshot(
                effect = spec.effect,
                displayName = formatEffectTitle(spec.effect, spec.amplifier),
                levelTag = formatLevelTag(spec.amplifier),
                durationText = formatDurationText(spec.durationTicks, spec.infinite, tickrate),
                durationTicks = spec.durationTicks,
                amplifier = spec.amplifier,
                infinite = spec.infinite,
                ambient = false,
                progress = progress,
                accentColor = resolveEffectAccentColor(spec.effect.value().color),
                isPreview = true,
            )
        }
    }

    private fun updateTrackedMaxDuration(holder: Holder<MobEffect>, currentTicks: Int): Int {
        val previous = trackedMaxDurations[holder]
        val updated = if (previous == null || currentTicks > previous) {
            maxOf(1, currentTicks)
        } else {
            previous
        }
        trackedMaxDurations[holder] = updated
        return updated
    }

    private fun syncEffectStates(snapshots: List<EffectSnapshot>, nowMs: Long, deltaSec: Float) {
        val activeSet = HashSet<Holder<MobEffect>>(snapshots.size)
        val progressBlend = 1.0f - exp(-deltaSec * PROGRESS_LERP_SPEED)

        for (snapshot in snapshots) {
            activeSet.add(snapshot.effect)
            val state = effectStates.getOrPut(snapshot.effect) {
                EffectAnimState(snapshot, nowMs)
            }
            state.snapshot = snapshot
            state.displayedProgress = if (abs(snapshot.progress - state.displayedProgress) > 0.001f) {
                Mth.lerp(progressBlend, state.displayedProgress, snapshot.progress)
            } else {
                snapshot.progress
            }
            state.updateVisibility(true, nowMs)
        }

        val inEditor = mc.gui.screen() is HudEditorScreen
        val iterator = effectStates.entries.iterator()
        while (iterator.hasNext()) {
            val (holder, state) = iterator.next()
            if (activeSet.contains(holder)) continue
            if (state.snapshot.isPreview && !inEditor) {
                iterator.remove()
                continue
            }
            if (state.updateVisibility(false, nowMs) <= 0.001f) {
                iterator.remove()
                trackedMaxDurations.remove(holder)
            }
        }
    }

    private fun sortStates(states: List<EffectAnimState>): List<EffectAnimState> {
        return when (sortMode) {
            SortMode.Duration -> states.sortedWith(
                compareByDescending<EffectAnimState> { it.snapshot.infinite }
                    .thenByDescending { it.snapshot.durationTicks }
                    .thenBy { it.snapshot.displayName.lowercase() }
            )

            SortMode.Shortest -> states.sortedWith(
                compareBy<EffectAnimState> { it.snapshot.infinite }
                    .thenBy { it.snapshot.durationTicks }
                    .thenBy { it.snapshot.displayName.lowercase() }
            )

            SortMode.Alphabetical -> states.sortedWith(
                compareBy<EffectAnimState> { it.snapshot.displayName.lowercase() }
                    .thenByDescending { it.snapshot.amplifier }
            )
        }
    }

    private fun measureCards(
        textRenderer: TextRenderer,
        states: List<EffectAnimState>,
        scaled: Float,
        deltaSec: Float,
    ) {
        val nameFontSize = CARD_NAME_FONT_SIZE * scaled
        val durationFontSize = CARD_DURATION_FONT_SIZE * scaled
        val showDur = showDuration
        val baseCardHeight = (if (showDur) CARD_HEIGHT else CARD_HEIGHT_NO_DURATION) * scaled
        val ringDiameter = (if (showDur) CARD_RING_SIZE else CARD_RING_SIZE_NO_DURATION) * scaled
        val padLeft = CARD_PAD_LEFT * scaled
        val padRight = CARD_PAD_RIGHT * scaled
        val iconTextGap = CARD_ICON_TEXT_GAP * scaled
        val gap = cardGap.toFloat() * scaled
        val minWidth = CARD_MIN_WIDTH * scaled
        val posBlend = 1.0f - exp(-deltaSec * POSITION_LERP_SPEED)

        val widths = FloatArray(states.size)
        var maxCardWidth = minWidth
        var totalHeight = 0.0f

        for (i in states.indices) {
            val state = states[i]
            val nameWidth = textRenderer.getWidth(state.snapshot.displayName, nameFontSize)
            val durationWidth =
                if (showDur) textRenderer.getWidth(state.snapshot.durationText, durationFontSize) else 0.0f
            val cardWidth =
                maxOf(minWidth, padLeft + ringDiameter + iconTextGap + maxOf(nameWidth, durationWidth) + padRight)
            widths[i] = cardWidth
            maxCardWidth = maxOf(maxCardWidth, cardWidth)
            totalHeight += (baseCardHeight + gap) * state.visibility
        }
        if (states.isNotEmpty()) {
            totalHeight -= gap * states.last().visibility
        }

        val boundsWidth = maxOf(minWidth, maxCardWidth)
        val boundsHeight = maxOf(baseCardHeight, totalHeight)
        setBounds(boundsWidth, boundsHeight)

        val rightSide = x + width * 0.5f > LuminRenderSystem.getScaledWidth() * 0.5f

        val layoutItems = ArrayList<LayoutItem>(states.size)
        var cursorY = 0.0f
        for (i in states.indices) {
            val state = states[i]
            val anim = state.visibility
            val targetY = cursorY
            if (!state.positionInitialized) {
                state.posX = 0.0f
                state.posY = targetY
                state.positionInitialized = true
            } else {
                state.posY = if (abs(targetY - state.posY) > 0.1f) {
                    Mth.lerp(posBlend, state.posY, targetY)
                } else {
                    targetY
                }
            }

            val cardW = widths[i]
            val animatedH = baseCardHeight * anim
            val slide = SLIDE_OFFSET * scaled * (1.0f - anim)
            val cardX = if (rightSide) boundsWidth - cardW + slide else -slide
            val radius = minOf(cornerRadius.toFloat() * scaled, animatedH * 0.5f, cardW * 0.5f)

            layoutItems.add(
                LayoutItem(
                    snapshot = state.snapshot,
                    x = cardX,
                    y = state.posY,
                    width = cardW,
                    height = animatedH,
                    baseHeight = baseCardHeight,
                    radius = radius,
                    ringDiameter = ringDiameter,
                    alpha = anim,
                    progress = state.displayedProgress,
                    accentColor = state.snapshot.accentColor,
                )
            )
            cursorY += (baseCardHeight + gap) * anim
        }

        frameItems = layoutItems
        frameBlurBatches = buildBlurBatches(layoutItems)
    }

    private fun measureCompact(
        textRenderer: TextRenderer,
        states: List<EffectAnimState>,
        scaled: Float,
        deltaSec: Float,
    ) {
        val showDur = showDuration
        val durationFontSize = COMPACT_DURATION_FONT_SIZE * scaled
        val durationHeight = if (showDur) textRenderer.getHeight(durationFontSize) else 0.0f
        val tilePad = COMPACT_TILE_PAD * scaled
        val ringDiameter = COMPACT_RING_SIZE * scaled
        val tileW = COMPACT_TILE_WIDTH * scaled
        val tileH = if (showDur) {
            tilePad + ringDiameter + COMPACT_TEXT_GAP * scaled + durationHeight + tilePad
        } else {
            tileW
        }
        val gap = cardGap.toFloat() * scaled
        val columns = maxOf(1, maxPerRow)
        val count = states.size
        val usedColumns = minOf(columns, count)
        val rows = (count + columns - 1) / columns

        val boundsWidth = maxOf(tileW, usedColumns * tileW + maxOf(0, usedColumns - 1) * gap)
        val boundsHeight = maxOf(tileH, rows * tileH + maxOf(0, rows - 1) * gap)
        setBounds(boundsWidth, boundsHeight)

        val rightSide = x + width * 0.5f > LuminRenderSystem.getScaledWidth() * 0.5f

        val posBlend = 1.0f - exp(-deltaSec * POSITION_LERP_SPEED)
        val layoutItems = ArrayList<LayoutItem>(count)

        for (i in states.indices) {
            val state = states[i]
            val anim = state.visibility
            val row = i / columns
            val col = i % columns
            val itemsInRow = minOf(columns, count - row * columns)
            val rowWidth = itemsInRow * tileW + maxOf(0, itemsInRow - 1) * gap
            val rowStartX = if (rightSide) boundsWidth - rowWidth else 0.0f
            val targetX = if (rightSide) {
                rowStartX + (itemsInRow - 1 - col) * (tileW + gap)
            } else {
                rowStartX + col * (tileW + gap)
            }
            val targetY = row * (tileH + gap)

            if (!state.positionInitialized) {
                state.posX = targetX
                state.posY = targetY
                state.positionInitialized = true
            } else {
                state.posX = if (abs(targetX - state.posX) > 0.1f) Mth.lerp(posBlend, state.posX, targetX) else targetX
                state.posY = if (abs(targetY - state.posY) > 0.1f) Mth.lerp(posBlend, state.posY, targetY) else targetY
            }

            val scaleAnim = Mth.lerp(anim, 0.78f, 1.0f)
            val drawW = tileW * scaleAnim
            val drawH = tileH * scaleAnim
            val drawX = state.posX + (tileW - drawW) * 0.5f
            val drawY = state.posY + (tileH - drawH) * 0.5f
            val radius = minOf(cornerRadius.toFloat() * scaled * scaleAnim, drawW * 0.5f, drawH * 0.5f)

            layoutItems.add(
                LayoutItem(
                    snapshot = state.snapshot,
                    x = drawX,
                    y = drawY,
                    width = drawW,
                    height = drawH,
                    baseHeight = tileH,
                    radius = radius,
                    ringDiameter = ringDiameter * scaleAnim,
                    alpha = anim,
                    progress = state.displayedProgress,
                    accentColor = state.snapshot.accentColor,
                )
            )
        }

        frameItems = layoutItems
        frameBlurBatches = buildBlurBatches(layoutItems)
    }

    private fun UiScope.drawCard(textRenderer: TextRenderer, item: LayoutItem, scaled: Float) {
        val alpha = item.alpha
        val lowUrgency = computeLowTimeUrgency(item.snapshot)
        val activeAccent = applyWarningTint(resolveArcBaseColor(item.accentColor), lowUrgency)
        val surfaceBg = withAlpha(backgroundColor, alpha)
        val rimColor = withAlpha(ColorUtils.interpolateColor(Color.WHITE, activeAccent, 0.45f), 0.18f * alpha)

        RoundRect(item.x, item.y, item.width, item.height, item.radius, surfaceBg)
        Outline(item.x, item.y, item.width, item.height, item.radius, maxOf(0.55f, 0.75f * scaled), rimColor)

        ClipIf(alpha < 0.99f, item.x, item.y, item.width, item.height) {
            val padLeft = CARD_PAD_LEFT * scaled
            val iconTextGap = CARD_ICON_TEXT_GAP * scaled
            val ringCenterX = item.x + padLeft + item.ringDiameter * 0.5f
            val ringCenterY = item.y + item.height * 0.5f

            drawEffectRingAndIcon(item, ringCenterX, ringCenterY, item.ringDiameter, activeAccent, lowUrgency, scaled)

            val textX = item.x + padLeft + item.ringDiameter + iconTextGap
            val nameFontSize = CARD_NAME_FONT_SIZE * scaled
            val nameHeight = textRenderer.getHeight(nameFontSize)
            val resolvedNameColor = withAlpha(textColor, alpha)

            if (showDuration) {
                val durationFontSize = CARD_DURATION_FONT_SIZE * scaled
                val durationHeight = textRenderer.getHeight(durationFontSize)
                val lineGap = CARD_LINE_GAP * scaled
                val blockHeight = nameHeight + lineGap + durationHeight
                val topY = item.y + (item.height - blockHeight) * 0.5f

                drawStyledText(item.snapshot.displayName, textX, topY, nameFontSize, resolvedNameColor)

                val resolvedDurationColor = withAlpha(applyWarningTint(durationColor, lowUrgency), alpha)
                drawStyledText(
                    item.snapshot.durationText,
                    textX,
                    topY + nameHeight + lineGap,
                    durationFontSize,
                    resolvedDurationColor
                )
            } else {
                val textY = item.y + (item.height - nameHeight) * 0.5f
                drawStyledText(item.snapshot.displayName, textX, textY, nameFontSize, resolvedNameColor)
            }
        }
    }

    private fun UiScope.drawCompactTile(textRenderer: TextRenderer, item: LayoutItem, scaled: Float) {
        val alpha = item.alpha
        val lowUrgency = computeLowTimeUrgency(item.snapshot)
        val activeAccent = applyWarningTint(resolveArcBaseColor(item.accentColor), lowUrgency)
        val surfaceBg = withAlpha(backgroundColor, alpha)
        val rimColor = withAlpha(ColorUtils.interpolateColor(Color.WHITE, activeAccent, 0.45f), 0.18f * alpha)

        RoundRect(item.x, item.y, item.width, item.height, item.radius, surfaceBg)
        Outline(item.x, item.y, item.width, item.height, item.radius, maxOf(0.55f, 0.75f * scaled), rimColor)

        val tilePad = COMPACT_TILE_PAD * scaled * (item.height / maxOf(1.0f, item.baseHeight))
        val ringCenterX = item.x + item.width * 0.5f
        val ringCenterY = if (showDuration) {
            item.y + tilePad + item.ringDiameter * 0.5f
        } else {
            item.y + item.height * 0.5f
        }

        drawEffectRingAndIcon(item, ringCenterX, ringCenterY, item.ringDiameter, activeAccent, lowUrgency, scaled)

        if (showLevel && item.snapshot.levelTag.isNotEmpty()) {
            val badgeFontSize = COMPACT_LEVEL_FONT_SIZE * scaled
            val badgeText = item.snapshot.levelTag
            val textW = textRenderer.getWidth(badgeText, badgeFontSize)
            val textH = textRenderer.getHeight(badgeFontSize)
            val badgePadX = 2.6f * scaled
            val badgePadY = 1.1f * scaled
            val badgeW = maxOf(textH + badgePadY * 2.0f, textW + badgePadX * 2.0f)
            val badgeH = textH + badgePadY * 2.0f
            val badgeX = item.x + item.width - badgeW - 2.0f * scaled
            val badgeY = item.y + 2.0f * scaled
            val badgeBg = withAlpha(Color(14, 17, 22, 215), alpha)
            val badgeRim = withAlpha(activeAccent, 0.65f * alpha)

            RoundRect(badgeX, badgeY, badgeW, badgeH, badgeH * 0.5f, badgeBg)
            Outline(badgeX, badgeY, badgeW, badgeH, badgeH * 0.5f, maxOf(0.5f, 0.6f * scaled), badgeRim)
            Text(
                badgeText,
                badgeX + (badgeW - textW) * 0.5f,
                badgeY + (badgeH - textH) * 0.5f,
                badgeFontSize,
                withAlpha(textColor, alpha)
            )
        }

        if (showDuration) {
            val durationFontSize = COMPACT_DURATION_FONT_SIZE * scaled
            val textW = textRenderer.getWidth(item.snapshot.durationText, durationFontSize)
            val textH = textRenderer.getHeight(durationFontSize)
            val textX = item.x + (item.width - textW) * 0.5f
            val textY = item.y + item.height - tilePad - textH
            val resolvedDurationColor = withAlpha(applyWarningTint(durationColor, lowUrgency), alpha)
            drawStyledText(item.snapshot.durationText, textX, textY, durationFontSize, resolvedDurationColor)
        }
    }

    private fun UiScope.drawEffectRingAndIcon(
        item: LayoutItem,
        centerX: Float,
        centerY: Float,
        ringDiameter: Float,
        activeAccent: Color,
        lowUrgency: Float,
        scaled: Float,
    ) {
        val alpha = item.alpha
        val stroke = arcStroke.toFloat() * scaled
        val ringRadius = maxOf(1.5f, (ringDiameter - stroke) * 0.5f)
        val innerDiskRadius = maxOf(1.0f, ringRadius - stroke * 0.45f)

        RoundRect(
            centerX - innerDiskRadius,
            centerY - innerDiskRadius,
            innerDiskRadius * 2.0f,
            innerDiskRadius * 2.0f,
            innerDiskRadius,
            withAlpha(Color(8, 10, 14, 105), alpha)
        )

        val pulseMul = if (lowUrgency > 0.0f) {
            val wave = 0.5f + 0.5f * cos((System.currentTimeMillis() / 170.0) * PI).toFloat()
            Mth.lerp(lowUrgency, 1.0f, 0.62f + 0.38f * wave)
        } else {
            1.0f
        }

        if (arcProgress) {
            val trackColor = withAlpha(Color(255, 255, 255, 42), alpha)
            Circle(centerX, centerY, ringRadius, stroke, trackColor)

            if (item.snapshot.infinite) {
                val baseColor = withAlpha(activeAccent, 0.78f * alpha)
                val brightColor = withAlpha(brighten(activeAccent, 0.32f), alpha)
                val softColor = withAlpha(activeAccent, 0.30f * alpha)
                GradientArc(
                    centerX,
                    centerY,
                    ringRadius,
                    stroke,
                    -90.0f,
                    360.0f,
                    false,
                    frameSpinAngleDeg,
                    brightColor,
                    baseColor,
                    softColor
                )
            } else if (item.progress > 0.004f) {
                val sweep = (item.progress * 360.0f).coerceIn(0.0f, 360.0f)
                val startColor = withAlpha(brighten(activeAccent, 0.24f), alpha * pulseMul)
                val midColor = withAlpha(activeAccent, alpha * pulseMul)
                val endColor = withAlpha(shiftHue(activeAccent, 0.05f, 0.88f), alpha * pulseMul)
                GradientArc(
                    centerX,
                    centerY,
                    ringRadius,
                    stroke,
                    -90.0f,
                    sweep,
                    sweep < 359.0f,
                    -90.0f,
                    startColor,
                    midColor,
                    endColor
                )
            }
        }

        val sprite = resolveEffectSprite(item.snapshot.effect) ?: return
        val iconSize = ringDiameter * ICON_RATIO
        val iconX = centerX - iconSize * 0.5f
        val iconY = centerY - iconSize * 0.5f
        val iconColor = withAlpha(Color.WHITE, alpha * pulseMul)

        Texture(
            sprite.atlasLocation(),
            iconX,
            iconY,
            iconSize,
            iconSize,
            sprite.u0,
            sprite.v0,
            sprite.u1,
            sprite.v1,
            iconColor,
            linearFilter = false
        )
    }

    private fun UiScope.drawStyledText(text: String, x: Float, y: Float, fontSize: Float, color: Color) {
        if (textGlow) {
            BlurredText(text, x, y, fontSize, color, 2.4f * (fontSize / 10.6f), 2)
        }
        Text(text, x, y, fontSize, color)
    }

    private fun buildBlurBatches(items: List<LayoutItem>): List<BlurBatch> {
        if (items.isEmpty()) return emptyList()
        val batches = ArrayList<BlurBatch>((items.size + MAX_BLUR_SEGMENTS - 1) / MAX_BLUR_SEGMENTS)
        var offset = 0
        while (offset < items.size) {
            val count = minOf(MAX_BLUR_SEGMENTS, items.size - offset)
            val rects = FloatArray(count * 4)
            val radii = FloatArray(count)
            var minX = Float.POSITIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY

            for (i in 0 until count) {
                val item = items[offset + i]
                val idx = i * 4
                rects[idx] = item.x
                rects[idx + 1] = item.y
                rects[idx + 2] = item.width
                rects[idx + 3] = item.height
                radii[i] = item.radius

                minX = minOf(minX, item.x)
                minY = minOf(minY, item.y)
                maxX = maxOf(maxX, item.x + item.width)
                maxY = maxOf(maxY, item.y + item.height)
            }

            if (maxX > minX && maxY > minY) {
                batches.add(BlurBatch(minX, minY, maxX - minX, maxY - minY, rects, radii, count))
            }
            offset += MAX_BLUR_SEGMENTS
        }
        return batches
    }

    private fun UiScope.renderBlurBatches(batches: List<BlurBatch>) {
        val strength = blurStrength.toFloat()
        for (batch in batches) {
            val absoluteRects = FloatArray(batch.rects.size)
            var i = 0
            while (i + 3 < absoluteRects.size) {
                absoluteRects[i] = batch.rects[i] + origin.x
                absoluteRects[i + 1] = batch.rects[i + 1] + origin.y
                absoluteRects[i + 2] = batch.rects[i + 2]
                absoluteRects[i + 3] = batch.rects[i + 3]
                i += 4
            }
            BlurShader.render(
                batch.x + origin.x,
                batch.y + origin.y,
                batch.width,
                batch.height,
                0.0f,
                strength,
                absoluteRects,
                batch.radii,
                batch.count
            )
        }
    }

    private fun resolveEffectSprite(effect: Holder<MobEffect>): TextureAtlasSprite? {
        return runCatching {
            mc.atlasManager.getAtlasOrThrow(AtlasIds.GUI).getSprite(Hud.getMobEffectSprite(effect))
        }.getOrNull()
    }

    private fun resolveArcBaseColor(effectAccent: Color): Color {
        return if (arcColorMode == ArcColorMode.Custom) customArcColor else effectAccent
    }

    private fun resolveCardShadowColor(effectAccent: Color, alphaMul: Float): Color {
        if (shadowColorMode == ShadowColorMode.Custom) {
            return withAlpha(shadowColor, alphaMul)
        }
        val baseAlpha = (shadowOpacity.toFloat().coerceIn(0.0f, 1.0f) * 255.0f * alphaMul).roundToInt().coerceIn(0, 255)
        return Color(effectAccent.red, effectAccent.green, effectAccent.blue, baseAlpha)
    }

    private fun computeLowTimeUrgency(snapshot: EffectSnapshot): Float {
        if (!lowTimeWarning || snapshot.infinite) return 0.0f
        if (snapshot.durationTicks > LOW_TIME_WARNING_TICKS) return 0.0f
        return (1.0f - snapshot.durationTicks / LOW_TIME_WARNING_TICKS.toFloat()).coerceIn(0.0f, 1.0f)
    }

    private fun applyWarningTint(baseColor: Color, urgency: Float): Color {
        if (urgency <= 0.001f) return baseColor
        val target = ColorUtils.interpolateColor(WARNING_AMBER, WARNING_RED, urgency)
        val tinted = ColorUtils.interpolateColor(baseColor, target, 0.45f + 0.55f * urgency)
        return Color(tinted.red, tinted.green, tinted.blue, baseColor.alpha)
    }

    private fun formatEffectTitle(holder: Holder<MobEffect>, amplifier: Int): String {
        val baseName = holder.value().displayName.string
        if (!showLevel || amplifier < 1) return baseName
        val level = formatLevelTag(amplifier)
        return if (level.isEmpty()) baseName else "$baseName $level"
    }

    private fun formatLevelTag(amplifier: Int): String {
        if (amplifier < 1) return ""
        val level = amplifier + 1
        return if (level <= 10) {
            Component.translatable("enchantment.level.$level").string
        } else {
            level.toString()
        }
    }

    private fun formatDurationText(durationTicks: Int, infinite: Boolean, tickrate: Float): String {
        if (infinite) {
            return Component.translatable("effect.duration.infinite").string
        }
        return StringUtil.formatTickDuration(maxOf(0, durationTicks), tickrate)
    }

    private fun resolveEffectAccentColor(rawRgb: Int): Color {
        val r = (rawRgb ushr 16) and 0xFF
        val g = (rawRgb ushr 8) and 0xFF
        val b = rawRgb and 0xFF
        val hsb = Color.RGBtoHSB(r, g, b, null)
        val saturation = if (hsb[1] < 0.12f) hsb[1] else hsb[1].coerceIn(0.38f, 0.88f)
        val brightness = maxOf(0.76f, hsb[2])
        val adjusted = Color.HSBtoRGB(hsb[0], saturation, brightness)
        return Color((adjusted ushr 16) and 0xFF, (adjusted ushr 8) and 0xFF, adjusted and 0xFF, 240)
    }

    private fun brighten(color: Color, factor: Float): Color {
        val r = (color.red + (255 - color.red) * factor).roundToInt().coerceIn(0, 255)
        val g = (color.green + (255 - color.green) * factor).roundToInt().coerceIn(0, 255)
        val b = (color.blue + (255 - color.blue) * factor).roundToInt().coerceIn(0, 255)
        return Color(r, g, b, color.alpha)
    }

    private fun shiftHue(color: Color, hueDelta: Float, brightnessMul: Float): Color {
        val hsb = Color.RGBtoHSB(color.red, color.green, color.blue, null)
        val hue = (hsb[0] + hueDelta + 1.0f) % 1.0f
        val rgb = Color.HSBtoRGB(hue, hsb[1], (hsb[2] * brightnessMul).coerceIn(0.2f, 1.0f))
        return Color((rgb ushr 16) and 0xFF, (rgb ushr 8) and 0xFF, rgb and 0xFF, color.alpha)
    }

    private fun withAlpha(color: Color, multiplier: Float): Color {
        val alpha = (color.alpha * multiplier.coerceIn(0.0f, 1.0f)).roundToInt().coerceIn(0, 255)
        return Color(color.red, color.green, color.blue, alpha)
    }

    private fun minBoundsWidth(currentStyle: Style, scaled: Float): Float {
        return (if (currentStyle == Style.Card) CARD_MIN_WIDTH else COMPACT_TILE_WIDTH) * scaled
    }

    private fun minBoundsHeight(currentStyle: Style, scaled: Float): Float {
        return (if (currentStyle == Style.Card) CARD_HEIGHT else COMPACT_TILE_WIDTH) * scaled
    }

    private fun resetState() {
        effectStates.clear()
        trackedMaxDurations.clear()
        frameItems = emptyList()
        frameBlurBatches = emptyList()
        lastFrameTimeMs = 0L
    }

    private class EffectAnimState(
        var snapshot: EffectSnapshot,
        nowMs: Long,
    ) {
        var displayedProgress: Float = snapshot.progress
        var posX: Float = 0.0f
        var posY: Float = 0.0f
        var positionInitialized: Boolean = false

        private var targetVisible: Boolean = true
        private var startVisibility: Float = 0.0f
        private var startedAtMs: Long = nowMs
        var visibility: Float = 0.0f
            private set

        fun updateVisibility(visible: Boolean, nowMs: Long): Float {
            if (targetVisible != visible) {
                targetVisible = visible
                startVisibility = visibility
                startedAtMs = nowMs
            }
            val elapsed = ((nowMs - startedAtMs) / ANIMATION_DURATION_MS.toFloat()).coerceIn(0.0f, 1.0f)
            val eased = Easing.EASE_OUT_CUBIC.function.apply(elapsed)
            val target = if (targetVisible) 1.0f else 0.0f
            visibility = Mth.lerp(eased, startVisibility, target)
            return visibility
        }
    }

    private data class EffectSnapshot(
        val effect: Holder<MobEffect>,
        val displayName: String,
        val levelTag: String,
        val durationText: String,
        val durationTicks: Int,
        val amplifier: Int,
        val infinite: Boolean,
        val ambient: Boolean,
        val progress: Float,
        val accentColor: Color,
        val isPreview: Boolean,
    )

    private data class PreviewSpec(
        val effect: Holder<MobEffect>,
        val durationTicks: Int,
        val maxTicks: Int,
        val amplifier: Int,
        val infinite: Boolean,
    )

    private data class LayoutItem(
        val snapshot: EffectSnapshot,
        val x: Float,
        val y: Float,
        val width: Float,
        val height: Float,
        val baseHeight: Float,
        val radius: Float,
        val ringDiameter: Float,
        val alpha: Float,
        val progress: Float,
        val accentColor: Color,
    )

    private data class BlurBatch(
        val x: Float,
        val y: Float,
        val width: Float,
        val height: Float,
        val rects: FloatArray,
        val radii: FloatArray,
        val count: Int,
    )

    private const val CARD_MIN_WIDTH = 104.0f
    private const val CARD_HEIGHT = 30.0f
    private const val CARD_HEIGHT_NO_DURATION = 24.0f
    private const val CARD_RING_SIZE = 21.0f
    private const val CARD_RING_SIZE_NO_DURATION = 17.5f
    private const val CARD_PAD_LEFT = 6.0f
    private const val CARD_PAD_RIGHT = 8.5f
    private const val CARD_ICON_TEXT_GAP = 6.0f
    private const val CARD_LINE_GAP = 1.5f
    private const val CARD_NAME_FONT_SIZE = 7.2f
    private const val CARD_DURATION_FONT_SIZE = 6.0f

    private const val COMPACT_TILE_WIDTH = 34.0f
    private const val COMPACT_RING_SIZE = 24.0f
    private const val COMPACT_TILE_PAD = 4.0f
    private const val COMPACT_TEXT_GAP = 2.5f
    private const val COMPACT_DURATION_FONT_SIZE = 5.8f
    private const val COMPACT_LEVEL_FONT_SIZE = 4.8f

    private const val ICON_RATIO = 0.58f
    private const val SLIDE_OFFSET = 10.0f
    private const val ANIMATION_DURATION_MS = 220L
    private const val POSITION_LERP_SPEED = 14.0f
    private const val PROGRESS_LERP_SPEED = 12.0f
    private const val LOW_TIME_WARNING_TICKS = 200
    private const val MAX_BLUR_SEGMENTS = 64

    private val WARNING_AMBER: Color = Color(255, 198, 92)
    private val WARNING_RED: Color = Color(255, 96, 104)

}
