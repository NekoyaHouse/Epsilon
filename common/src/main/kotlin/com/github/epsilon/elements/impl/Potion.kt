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

object Potion : HudModule("Potion", 12.0f, 120.0f, 96.0f, 22.0f) {

    private enum class LayoutMode {
        Vertical,
        Horizontal,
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

    private val layoutMode by enumSetting("Layout", LayoutMode.Vertical)
    private val sortMode by enumSetting("Sort Mode", SortMode.Duration)
    private val scale by doubleSetting("Scale", 1.0, 0.5..2.0, 0.05)
    private val capsuleGap by doubleSetting("Gap", 4.0, 0.0..12.0, 0.5)
    private val showOutline by boolSetting("Show Outline", false)
    private val showAmbient by boolSetting("Show Ambient", true)
    private val showLevel by boolSetting("Show Level", true)
    private val showDuration by boolSetting("Show Duration", true)
    private val lowTimeWarning by boolSetting("Low Time Warning", true)
    private val arcProgress by boolSetting("Duration Arc", true)
    private val arcStroke by doubleSetting("Arc Width", 1.6, 0.8..3.0, 0.1, { arcProgress })
    private val arcColorMode by enumSetting("Arc Color", ArcColorMode.Effect, { arcProgress })
    private val customArcColor by colorSetting(
        "Custom Arc Color",
        Color(120, 210, 255, 235),
        true,
        { arcProgress && arcColorMode == ArcColorMode.Custom }
    )
    private val backgroundColor by colorSetting("Background Color", Color(16, 19, 24, 138))
    private val textColor by colorSetting("Text Color", Color(246, 248, 252, 242))
    private val durationColor by colorSetting("Duration Color", Color(196, 206, 222, 210), true, { showDuration })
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

    private val textRendererSupplier: Supplier<TextRenderer> = Suppliers.memoize { TextRenderer.create() }

    private val effectStates: LinkedHashMap<Holder<MobEffect>, EffectAnimState> = LinkedHashMap()
    private val trackedMaxDurations: HashMap<Holder<MobEffect>, Int> = HashMap()
    private var lastFrameTimeMs: Long = 0L
    private var lastLayoutMode: LayoutMode = LayoutMode.Vertical

    private var frameItems: List<CapsuleItem> = emptyList()
    private var frameBlurBatches: List<BlurBatch> = emptyList()
    private var frameScale: Float = 1.0f
    private var frameSpinAngleDeg: Float = 0.0f

    init {
        onEnable {
            resetState()
        }

        onDisable {
            resetState()
        }

        handler<GameLeftEvent> {
            resetState()
        }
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
        val currentLayout = layoutMode
        if (lastLayoutMode != currentLayout) {
            lastLayoutMode = currentLayout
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
            frameScale = scaled
            setBounds(CAPSULE_MIN_WIDTH * scaled, CAPSULE_HEIGHT * scaled)
            return
        }

        val sortedStates = sortStates(visibleStates)
        frameSpinAngleDeg = ((nowMs % 6000L) / 6000.0f) * 360.0f
        frameScale = scaled

        if (currentLayout == LayoutMode.Vertical) {
            measureVertical(textRenderer, sortedStates, scaled, deltaSec)
        } else {
            measureHorizontal(textRenderer, sortedStates, scaled, deltaSec)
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
                val itemShadowColor = resolveCapsuleShadowColor(item.accentColor, item.alpha)
                Shadow(
                    item.x,
                    item.y,
                    item.width,
                    item.height,
                    item.radius,
                    blurRadius,
                    itemShadowColor
                )
            }
        }

        for (item in items) {
            drawCapsule(textRenderer, item, scaled)
        }
    }

    private fun collectSnapshots(partialTick: Float): List<EffectSnapshot> {
        val player = mc.player
        val tickRate = mc.level?.tickRateManager()?.tickrate() ?: 20.0f
        val liveEffects = player?.activeEffects?.filter { showAmbient || !it.isAmbient }.orEmpty()

        if (liveEffects.isEmpty()) {
            return if (mc.gui.screen() is HudEditorScreen) {
                buildPreviewSnapshots(tickRate)
            } else {
                emptyList()
            }
        }

        val snapshots = ArrayList<EffectSnapshot>(liveEffects.size)
        for (instance in liveEffects) {
            val holder = instance.effect
            val infinite = instance.isInfiniteDuration
            val rawTicks = instance.duration
            val maxTicks = if (infinite) 1 else updateTrackedMaxDuration(holder, rawTicks)
            val smoothTicks = if (infinite) -1.0f else maxOf(0.0f, rawTicks - partialTick)
            val progress = if (infinite) 1.0f else (smoothTicks / maxOf(1.0f, maxTicks.toFloat())).coerceIn(0.0f, 1.0f)

            snapshots.add(
                EffectSnapshot(
                    effect = holder,
                    displayName = formatEffectTitle(holder, instance.amplifier),
                    durationText = formatDurationText(rawTicks, infinite, tickRate),
                    durationTicks = rawTicks,
                    amplifier = instance.amplifier,
                    infinite = infinite,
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
                durationText = formatDurationText(spec.durationTicks, spec.infinite, tickrate),
                durationTicks = spec.durationTicks,
                amplifier = spec.amplifier,
                infinite = spec.infinite,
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
            val [holder, state] = iterator.next()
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

    private fun computeCapsuleWidth(textRenderer: TextRenderer, snapshot: EffectSnapshot, scaled: Float): Float {
        val capsuleH = CAPSULE_HEIGHT * scaled
        val fontSize = TEXT_FONT_SIZE * scaled
        val textW = textRenderer.getWidth(snapshot.displayName, fontSize)
        val textGap = TEXT_GAP * scaled
        val padRight = PAD_RIGHT * scaled
        val durationPart = if (showDuration) {
            DURATION_GAP * scaled + textRenderer.getWidth(snapshot.durationText, DURATION_FONT_SIZE * scaled)
        } else {
            0.0f
        }
        return maxOf(CAPSULE_MIN_WIDTH * scaled, capsuleH + textGap + textW + durationPart + padRight)
    }

    private fun measureVertical(
        textRenderer: TextRenderer,
        states: List<EffectAnimState>,
        scaled: Float,
        deltaSec: Float,
    ) {
        val capsuleH = CAPSULE_HEIGHT * scaled
        val gap = capsuleGap.toFloat() * scaled
        val posBlend = 1.0f - exp(-deltaSec * POSITION_LERP_SPEED)

        val widths = FloatArray(states.size)
        var maxW = CAPSULE_MIN_WIDTH * scaled
        var totalH = 0.0f

        for (i in states.indices) {
            val state = states[i]
            val w = computeCapsuleWidth(textRenderer, state.snapshot, scaled)
            widths[i] = w
            maxW = maxOf(maxW, w)
            totalH += (capsuleH + gap) * state.visibility
        }
        if (states.isNotEmpty()) {
            totalH -= gap * states.last().visibility
        }

        val boundsW = maxOf(CAPSULE_MIN_WIDTH * scaled, maxW)
        val boundsH = maxOf(capsuleH, totalH)
        setBounds(boundsW, boundsH)

        val rightSide = x + width * 0.5f > LuminRenderSystem.getScaledWidth() * 0.5f
        val items = ArrayList<CapsuleItem>(states.size)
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
                state.posY = if (abs(targetY - state.posY) > 0.1f) Mth.lerp(posBlend, state.posY, targetY) else targetY
            }

            val baseW = widths[i]
            val scaleAnim = Mth.lerp(anim, ENTER_SCALE, 1.0f)
            val drawW = baseW * scaleAnim
            val drawH = capsuleH * scaleAnim
            val slide = SLIDE_OFFSET * scaled * (1.0f - anim)
            val baseX = if (rightSide) boundsW - baseW + slide else -slide
            val drawX = baseX + (baseW - drawW) * (if (rightSide) 1.0f else 0.0f)
            val drawY = state.posY + (capsuleH - drawH) * 0.5f

            items.add(
                CapsuleItem(
                    snapshot = state.snapshot,
                    x = drawX,
                    y = drawY,
                    width = drawW,
                    height = drawH,
                    radius = drawH * 0.5f,
                    scaleFactor = scaleAnim,
                    alpha = anim,
                    progress = state.displayedProgress,
                    accentColor = state.snapshot.accentColor,
                )
            )
            cursorY += (capsuleH + gap) * anim
        }

        frameItems = items
        frameBlurBatches = buildBlurBatches(items)
    }

    private fun measureHorizontal(
        textRenderer: TextRenderer,
        states: List<EffectAnimState>,
        scaled: Float,
        deltaSec: Float,
    ) {
        val capsuleH = CAPSULE_HEIGHT * scaled
        val gap = capsuleGap.toFloat() * scaled
        val posBlend = 1.0f - exp(-deltaSec * POSITION_LERP_SPEED)

        val widths = FloatArray(states.size)
        var totalW = 0.0f
        for (i in states.indices) {
            val state = states[i]
            val w = computeCapsuleWidth(textRenderer, state.snapshot, scaled)
            widths[i] = w
            totalW += (w + gap) * state.visibility
        }
        if (states.isNotEmpty()) {
            totalW -= gap * states.last().visibility
        }

        val boundsW = maxOf(CAPSULE_MIN_WIDTH * scaled, totalW)
        setBounds(boundsW, capsuleH)

        val rightSide = x + width * 0.5f > LuminRenderSystem.getScaledWidth() * 0.5f
        val items = ArrayList<CapsuleItem>(states.size)
        var cursorX = if (rightSide) boundsW else 0.0f

        for (i in states.indices) {
            val state = states[i]
            val anim = state.visibility
            val baseW = widths[i]
            val slotAdvance = (baseW + gap) * anim
            val targetX = if (rightSide) cursorX - baseW else cursorX

            if (!state.positionInitialized) {
                state.posX = targetX
                state.posY = 0.0f
                state.positionInitialized = true
            } else {
                state.posX = if (abs(targetX - state.posX) > 0.1f) Mth.lerp(posBlend, state.posX, targetX) else targetX
                state.posY = 0.0f
            }

            val scaleAnim = Mth.lerp(anim, ENTER_SCALE, 1.0f)
            val drawW = baseW * scaleAnim
            val drawH = capsuleH * scaleAnim
            val drawX = state.posX + (baseW - drawW) * 0.5f
            val drawY = state.posY + (capsuleH - drawH) * 0.5f

            items.add(
                CapsuleItem(
                    snapshot = state.snapshot,
                    x = drawX,
                    y = drawY,
                    width = drawW,
                    height = drawH,
                    radius = drawH * 0.5f,
                    scaleFactor = scaleAnim,
                    alpha = anim,
                    progress = state.displayedProgress,
                    accentColor = state.snapshot.accentColor,
                )
            )
            cursorX = if (rightSide) cursorX - slotAdvance else cursorX + slotAdvance
        }

        frameItems = items
        frameBlurBatches = buildBlurBatches(items)
    }

    private fun UiScope.drawCapsule(textRenderer: TextRenderer, item: CapsuleItem, scaled: Float) {
        val alpha = item.alpha
        val itemScale = scaled * item.scaleFactor
        val lowUrgency = computeLowTimeUrgency(item.snapshot)
        val activeAccent = applyWarningTint(resolveArcBaseColor(item.accentColor), lowUrgency)
        val surfaceBg = withAlpha(backgroundColor, alpha)
        val rimColor = withAlpha(ColorUtils.interpolateColor(Color.WHITE, activeAccent, 0.42f), 0.20f * alpha)

        RoundRect(item.x, item.y, item.width, item.height, item.radius, surfaceBg)
        if (showOutline) Outline(
            item.x,
            item.y,
            item.width,
            item.height,
            item.radius,
            maxOf(0.55f, 0.7f * itemScale),
            rimColor
        )

        val capRadius = item.height * 0.5f
        val ringCenterX = item.x + capRadius
        val ringCenterY = item.y + capRadius

        val pulseMul = if (lowUrgency > 0.0f) {
            val wave = 0.5f + 0.5f * cos((System.currentTimeMillis() / 170.0) * PI).toFloat()
            Mth.lerp(lowUrgency, 1.0f, 0.60f + 0.40f * wave)
        } else {
            1.0f
        }

        val stroke = arcStroke.toFloat() * itemScale
        val ringInset = RING_INSET * itemScale
        val ringRadius = maxOf(1.5f, capRadius - ringInset - stroke * 0.5f)

        if (arcProgress) {
            val trackColor = withAlpha(Color(255, 255, 255, 38), alpha)
            Circle(ringCenterX, ringCenterY, ringRadius, stroke, trackColor)

            if (item.snapshot.infinite) {
                val baseColor = withAlpha(activeAccent, 0.78f * alpha)
                val brightColor = withAlpha(brighten(activeAccent, 0.34f), alpha)
                val softColor = withAlpha(activeAccent, 0.28f * alpha)
                GradientArc(
                    ringCenterX,
                    ringCenterY,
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
                    ringCenterX,
                    ringCenterY,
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

        val sprite = resolveEffectSprite(item.snapshot.effect)
        if (sprite != null) {
            val innerDiameter = maxOf(4.0f, (ringRadius - stroke * 0.5f) * 2.0f)
            val iconSize = minOf(ICON_SIZE * itemScale, innerDiameter * 0.78f)
            Texture(
                sprite.atlasLocation(),
                ringCenterX - iconSize * 0.5f,
                ringCenterY - iconSize * 0.5f,
                iconSize,
                iconSize,
                sprite.u0,
                sprite.v0,
                sprite.u1,
                sprite.v1,
                withAlpha(Color.WHITE, alpha * pulseMul),
                linearFilter = false
            )
        }

        val fontSize = TEXT_FONT_SIZE * itemScale
        val textHeight = textRenderer.getHeight(fontSize)
        val textX = item.x + item.height + TEXT_GAP * itemScale
        val textY = item.y + (item.height - textHeight) * 0.5f
        val resolvedTextColor = withAlpha(applyWarningTint(textColor, lowUrgency * 0.65f), alpha)

        if (textGlow) {
            BlurredText(
                item.snapshot.displayName,
                textX,
                textY,
                fontSize,
                resolvedTextColor,
                2.4f * (fontSize / 10.6f),
                2
            )
        }
        Text(item.snapshot.displayName, textX, textY, fontSize, resolvedTextColor)

        if (showDuration) {
            val durationFontSize = DURATION_FONT_SIZE * itemScale
            val durationWidth = textRenderer.getWidth(item.snapshot.durationText, durationFontSize)
            val durationHeight = textRenderer.getHeight(durationFontSize)
            val durationX = item.x + item.width - PAD_RIGHT * itemScale - durationWidth
            val durationY = item.y + (item.height - durationHeight) * 0.5f
            val resolvedDurationColor = withAlpha(applyWarningTint(durationColor, lowUrgency), alpha)
            if (textGlow) {
                BlurredText(
                    item.snapshot.durationText,
                    durationX,
                    durationY,
                    durationFontSize,
                    resolvedDurationColor,
                    2.4f * (durationFontSize / 10.6f),
                    2
                )
            }
            Text(item.snapshot.durationText, durationX, durationY, durationFontSize, resolvedDurationColor)
        }
    }

    private fun buildBlurBatches(items: List<CapsuleItem>): List<BlurBatch> {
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

    private fun resolveCapsuleShadowColor(effectAccent: Color, alphaMul: Float): Color {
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
        val level = amplifier + 1
        val levelText = if (level <= 10) {
            Component.translatable("enchantment.level.$level").string
        } else {
            level.toString()
        }
        return "$baseName $levelText"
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
        val durationText: String,
        val durationTicks: Int,
        val amplifier: Int,
        val infinite: Boolean,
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

    private data class CapsuleItem(
        val snapshot: EffectSnapshot,
        val x: Float,
        val y: Float,
        val width: Float,
        val height: Float,
        val radius: Float,
        val scaleFactor: Float,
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

    private const val CAPSULE_HEIGHT = 22.0f
    private const val CAPSULE_MIN_WIDTH = 72.0f
    private const val RING_INSET = 2.0f
    private const val ICON_SIZE = 10.5f
    private const val TEXT_GAP = 2.5f
    private const val DURATION_GAP = 5.5f
    private const val PAD_RIGHT = 6.5f
    private const val TEXT_FONT_SIZE = 7.4f
    private const val DURATION_FONT_SIZE = 6.8f
    private const val ENTER_SCALE = 0.90f
    private const val SLIDE_OFFSET = 10.0f
    private const val ANIMATION_DURATION_MS = 220L
    private const val POSITION_LERP_SPEED = 14.0f
    private const val PROGRESS_LERP_SPEED = 12.0f
    private const val LOW_TIME_WARNING_TICKS = 200
    private const val MAX_BLUR_SEGMENTS = 64

    private val WARNING_AMBER: Color = Color(255, 198, 92)
    private val WARNING_RED: Color = Color(255, 96, 104)

}
