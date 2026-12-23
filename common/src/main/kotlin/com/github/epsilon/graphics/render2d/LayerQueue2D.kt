package com.github.epsilon.graphics.render2d

import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.text.TextGlitchEffect
import com.github.epsilon.graphics.text.ttf.TtfFontLoader
import com.github.epsilon.managers.RendererManager
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.Block
import java.awt.Color
import java.util.IdentityHashMap
import kotlin.math.abs

/** CPU layer ordering and display lists. Each scene owns independent instance pages. */
class LayerQueue2D : AutoCloseable {
    private var renderer: Renderer2D? = null
    internal val stats get() = renderer?.stats
    internal var compositionNanos = 0L
    internal var compositionVisits = 0L
    private val layerHandles = HashMap<Int, Canvas>()
    private val metrics = TextMetrics()
    private var itemAtlas: CanvasItemAtlas? = null
    private val pending = OrderedSubmissionQueue<Queued>({ it.layer }, { it.sequence })
    private val transient = ArrayList<Render2DCommand>()
    private val retained = LinkedHashMap<RecordKey, DisplayList>(64, 0.75f, true)
    private var capture: MutableList<Render2DCommand>? = null
    private var captureX = 0f
    private var captureY = 0f
    private var sequence = 0L
    private var closed = false
    private var frame = Long.MIN_VALUE

    init {
        RendererManager.register(this)
    }

    fun canvas(layer: Int = 0): Canvas = layerHandles.getOrPut(layer) { Canvas(this, layer) }
    fun textMetrics(): TextMetrics = metrics
    fun isEmpty() = pending.isEmpty() && transient.isEmpty()

    fun beginFrame() {
        check(!closed)
        val next = LuminRenderSystem.getRenderFrameId()
        if (frame == next) return
        frame = next
        retained.values.removeAll { it.lastFrame < frame - 1 }
    }

    fun endFrame() {
        retained.values.removeAll { it.lastFrame != frame }
    }

    fun clear() {
        pending.clear()
        transient.clear()
        layerHandles.values.forEach { it.clearScissor() }
        sequence = 0
    }

    fun clearLayer(layer: Int) {
        pending.removeAll { it.layer == layer }
        transient.removeAll { it.layer == layer }
        layerHandles[layer]?.clearScissor()
    }

    fun resetCache() = retained.clear()

    /** identity 使用引用身份；几何与外部属性分别缓存。 */
    fun retain(
        identity: Any, part: Int, layer: Int, properties: Render2DProperties,
        clip: Render2DScissor?, originX: Float = 0f, originY: Float = 0f, record: () -> Unit
    ) {
        beginFrame()
        drainTransient()
        val key = RecordKey(identity, part, layer)
        var list = retained[key]
        if (list == null || !list.resourcesCurrent()) {
            val commands = ArrayList<Render2DCommand>()
            val previous = capture
            val oldX = captureX
            val oldY = captureY
            captureX = originX; captureY = originY
            capture = commands
            try {
                record()
            } finally {
                capture = previous
                captureX = oldX
                captureY = oldY
            }
            list = DisplayList(commands, frame)
            retained[key] = list
        }
        list.lastFrame = frame
        if (list.commands.isNotEmpty()) pending.add(Queued(layer, nextSequence(), list.commands, properties, clip))
    }

    fun recordTransient(layer: Int, properties: Render2DProperties, clip: Render2DScissor?, record: () -> Unit) {
        beginFrame()
        drainTransient()
        val commands = ArrayList<Render2DCommand>()
        val previous = capture
        capture = commands
        try {
            record()
        } finally {
            capture = previous
        }
        if (commands.isNotEmpty()) pending.add(Queued(layer, nextSequence(), commands, properties, clip))
    }

    fun flush() = flushSelected(null)
    fun flushLayer(layer: Int) = flushSelected(layer)
    fun flushAndClear() {
        flush(); clear()
    }

    private fun flushSelected(layer: Int?) {
        beginFrame()
        drainTransient()
        val selected = pending.consume(layer)
        if (selected.isEmpty()) return
        val items = ArrayList<Render2DCommand.Item>()
        val targetSizes = IdentityHashMap<Render2DCommand.Item, Float>()
        for (entry in selected) for (command in entry.commands) if (command is Render2DCommand.Item) {
            items.add(command)
            val transform = entry.properties.transform
            val width = abs(transform.m00 * command.bounds.width) + abs(transform.m01 * command.bounds.height)
            val height = abs(transform.m10 * command.bounds.width) + abs(transform.m11 * command.bounds.height)
            targetSizes[command] = maxOf(targetSizes[command] ?: 0f, width, height)
        }
        val expanded = if (items.isEmpty()) emptyMap() else {
            val atlas = itemAtlas ?: CanvasItemAtlas(metrics).also { itemAtlas = it }
            atlas.prepare(items, targetSizes)
        }
        val backend = renderer ?: Renderer2D().also { renderer = it }
        backend.render(LuminRenderSystem.getActiveTarget()) {
            for (entry in selected) for (command in entry.commands) {
                val clip = intersect(command.scissor, entry.clip)
                if (clip != null && !clip.visible()) continue
                if (command is Render2DCommand.Item) {
                    for (part in expanded.getValue(command)) replay(part, entry.properties, clip)
                } else replay(command, entry.properties, clip)
            }
        }
    }

    private fun add(command: Render2DCommand) {
        if (capture == null) transient.add(command)
        else capture!!.add(
            if (captureX == 0f && captureY == 0f && command.scissor == null) command else command.local(
                captureX,
                captureY
            )
        )
    }

    private fun Render2DCommand.local(ox: Float, oy: Float): Render2DCommand = when (this) {
        is Render2DCommand.Item -> copy(bounds = bounds.copy(x = bounds.x - ox, y = bounds.y - oy), scissor = null)
        is Render2DCommand.Shadow -> copy(
            bounds = bounds.copy(x = bounds.x - ox, y = bounds.y - oy), scissor = null
        )

        is Render2DCommand.SegmentedShadow -> copy(
            bounds = bounds.copy(x = bounds.x - ox, y = bounds.y - oy),
            scissor = null,
            segmentRects = segmentRects.copyOf().also { values ->
                for (i in 0 until minOf(segmentCount, values.size / 4)) {
                    values[i * 4] -= ox; values[i * 4 + 1] -= oy
                }
            })

        is Render2DCommand.RoundRect -> copy(
            bounds = bounds.copy(x = bounds.x - ox, y = bounds.y - oy), scissor = null
        )

        is Render2DCommand.RoundRectOutline -> copy(
            bounds = bounds.copy(x = bounds.x - ox, y = bounds.y - oy), scissor = null
        )

        is Render2DCommand.Rect -> copy(
            bounds = bounds.copy(x = bounds.x - ox, y = bounds.y - oy), scissor = null
        )

        is Render2DCommand.Triangle -> copy(
            bounds = bounds.copy(x = bounds.x - ox, y = bounds.y - oy),
            scissor = null,
            centerX = centerX - ox,
            centerY = centerY - oy
        )

        is Render2DCommand.FilledTriangle -> copy(
            bounds = bounds.copy(x = bounds.x - ox, y = bounds.y - oy),
            scissor = null,
            x1 = x1 - ox,
            y1 = y1 - oy,
            x2 = x2 - ox,
            y2 = y2 - oy,
            x3 = x3 - ox,
            y3 = y3 - oy
        )

        is Render2DCommand.Arc -> copy(
            bounds = bounds.copy(x = bounds.x - ox, y = bounds.y - oy),
            scissor = null,
            centerX = centerX - ox,
            centerY = centerY - oy
        )

        is Render2DCommand.Texture -> copy(
            bounds = bounds.copy(x = bounds.x - ox, y = bounds.y - oy),
            scissor = null,
            originX = originX - ox,
            originY = originY - oy
        )

        is Render2DCommand.Text -> copy(
            bounds = bounds.copy(x = bounds.x - ox, y = bounds.y - oy),
            scissor = null,
            x = x - ox,
            y = y - oy,
            originX = originX - ox,
            originY = originY - oy
        )

        is Render2DCommand.GradientText -> copy(
            bounds = bounds.copy(x = bounds.x - ox, y = bounds.y - oy), scissor = null, x = x - ox, y = y - oy
        )

        is Render2DCommand.BlurText -> copy(
            bounds = bounds.copy(x = bounds.x - ox, y = bounds.y - oy), scissor = null, x = x - ox, y = y - oy
        )

        is Render2DCommand.GlitchText -> copy(
            bounds = bounds.copy(x = bounds.x - ox, y = bounds.y - oy), scissor = null, x = x - ox, y = y - oy
        )
    }

    private fun nextSequence(): Long = sequence++
    private fun drainTransient() {
        if (transient.isEmpty()) return
        val commands = transient.toList()
        transient.clear()
        for ((layer, values) in commands.groupBy { it.layer }) {
            pending.add(Queued(layer, values.first().sequence, values, Render2DProperties.DEFAULT, null))
        }
    }

    private class RecordKey(val identity: Any, val part: Int, val layer: Int) {
        override fun hashCode() = (System.identityHashCode(identity) * 31 + part) * 31 + layer
        override fun equals(other: Any?) =
            other is RecordKey && identity === other.identity && part == other.part && layer == other.layer
    }

    private class DisplayList(val commands: List<Render2DCommand>, var lastFrame: Long) {
        private val resources = Render2DResources.generation
        fun resourcesCurrent() = resources == Render2DResources.generation
    }

    private data class Queued(
        val layer: Int, val sequence: Long, val commands: List<Render2DCommand>,
        val properties: Render2DProperties, val clip: Render2DScissor?
    )

    override fun close() {
        if (closed) return
        clear()
        resetCache()
        itemAtlas?.close()
        itemAtlas = null
        renderer?.close()
        renderer = null
        layerHandles.clear()
        RendererManager.unregister(this)
        closed = true
    }

    class Canvas internal constructor(
        private val scheduler: LayerQueue2D,
        private val layerIndex: Int,
    ) {
        private var currentScissor: Render2DScissor? = null

        fun layer(): Int = layerIndex

        fun scissor(): Render2DScissor? = currentScissor

        fun setScissor(x: Int, y: Int, width: Int, height: Int) {
            // 裁剪状态跟随 layer handle 被采样进命令，后续命令会带着当时的 scissor 进入批次规划。
            currentScissor = Render2DScissor(x, y, width, height)
        }

        fun clearScissor() {
            currentScissor = null
        }

        /** 物品是 16x16 GUI 模型；size 使用 Canvas 坐标，提交时采样原版模型与动画。 */
        fun addItem(
            stack: ItemStack, x: Float, y: Float, size: Float = 16f, color: Color = Color.WHITE,
            owner: LivingEntity? = null, seed: Int = 0, decorations: Boolean = false, countText: String? = null,
            animated: Boolean = true,
        ) {
            if (stack.isEmpty || !size.isFinite() || size <= 0f || color.alpha == 0) return
            scheduler.add(
                Render2DCommand.Item(
                    layerIndex, scheduler.nextSequence(), Render2DBounds.of(x, y, size, size), currentScissor,
                    stack.copy(), color, owner, seed, decorations, countText, animated
                )
            )
        }

        /** 方块的背包模型；无物品形态的方块不绘制。 */
        fun addBlock(block: Block, x: Float, y: Float, size: Float = 16f, color: Color = Color.WHITE) {
            addItem(block.asItem().defaultInstance, x, y, size, color)
        }

        fun addShadow(x: Float, y: Float, width: Float, height: Float, radius: Float, blurRadius: Float, color: Color) {
            addShadow(x, y, width, height, radius, radius, radius, radius, blurRadius, color)
        }

        fun addShadow(
            x: Float, y: Float, width: Float, height: Float, topLeft: Float, topRight: Float,
            bottomRight: Float, bottomLeft: Float, blurRadius: Float, color: Color,
        ) {
            scheduler.add(
                Render2DCommand.Shadow(
                    layerIndex, scheduler.nextSequence(),
                    Render2DBounds.of(x, y, width, height), currentScissor,
                    topLeft, topRight, bottomRight, bottomLeft, blurRadius, color
                )
            )
        }

        fun addShadow(
            x: Float, y: Float, width: Float, height: Float, radius: Float, blurRadius: Float, color: Color,
            segmentRects: FloatArray, segmentRadii: FloatArray, segmentCount: Int,
        ) {
            addShadow(
                x, y, width, height, radius, radius, radius, radius, blurRadius, color,
                segmentRects, segmentRadii, null, segmentCount
            )
        }

        fun addShadow(
            x: Float, y: Float, width: Float, height: Float, radius: Float, blurRadius: Float, color: Color,
            segmentRects: FloatArray, segmentRadii: FloatArray, segmentColors: FloatArray?, segmentCount: Int,
        ) {
            addShadow(
                x, y, width, height, radius, radius, radius, radius, blurRadius, color,
                segmentRects, segmentRadii, segmentColors, segmentCount
            )
        }

        fun addShadow(
            x: Float, y: Float, width: Float, height: Float,
            topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
            blurRadius: Float, color: Color,
            segmentRects: FloatArray, segmentRadii: FloatArray, segmentCount: Int,
        ) {
            addShadow(
                x, y, width, height, topLeft, topRight, bottomRight, bottomLeft, blurRadius, color,
                segmentRects, segmentRadii, null, segmentCount
            )
        }

        fun addShadow(
            x: Float, y: Float, width: Float, height: Float,
            topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
            blurRadius: Float, color: Color,
            segmentRects: FloatArray, segmentRadii: FloatArray, segmentColors: FloatArray?, segmentCount: Int,
        ) {
            scheduler.add(
                Render2DCommand.SegmentedShadow(
                    layerIndex, scheduler.nextSequence(),
                    Render2DBounds.of(x, y, width, height), currentScissor,
                    topLeft, topRight, bottomRight, bottomLeft, blurRadius, color,
                    segmentRects.copyOf(), segmentRadii.copyOf(), segmentColors?.copyOf(), segmentCount
                )
            )
        }

        fun addRoundRect(x: Float, y: Float, width: Float, height: Float, radius: Float, color: Color) {
            addRoundRect(x, y, width, height, radius, radius, radius, radius, color)
        }

        fun addRoundRect(
            x: Float, y: Float, width: Float, height: Float, topLeft: Float, topRight: Float,
            bottomRight: Float, bottomLeft: Float, color: Color,
        ) {
            addRoundRectGradient(
                x,
                y,
                width,
                height,
                topLeft,
                topRight,
                bottomRight,
                bottomLeft,
                color,
                color,
                color,
                color
            )
        }

        fun addRoundRectGradient(
            x: Float, y: Float, width: Float, height: Float, topLeftRadius: Float, topRightRadius: Float,
            bottomRightRadius: Float, bottomLeftRadius: Float, topLeft: Color, bottomLeft: Color,
            bottomRight: Color, topRight: Color,
        ) {
            scheduler.add(
                Render2DCommand.RoundRect(
                    layerIndex, scheduler.nextSequence(),
                    Render2DBounds.of(x, y, width, height), currentScissor,
                    topLeftRadius, topRightRadius, bottomRightRadius, bottomLeftRadius,
                    topLeft, bottomLeft, bottomRight, topRight
                )
            )
        }

        fun addOutline(
            x: Float,
            y: Float,
            width: Float,
            height: Float,
            radius: Float,
            outlineWidth: Float,
            color: Color
        ) {
            addOutline(x, y, width, height, radius, radius, radius, radius, outlineWidth, color)
        }

        fun addOutline(
            x: Float, y: Float, width: Float, height: Float, topLeft: Float, topRight: Float,
            bottomRight: Float, bottomLeft: Float, outlineWidth: Float, color: Color,
        ) {
            scheduler.add(
                Render2DCommand.RoundRectOutline(
                    layerIndex, scheduler.nextSequence(),
                    Render2DBounds.of(x, y, width, height), currentScissor,
                    topLeft, topRight, bottomRight, bottomLeft, outlineWidth, color
                )
            )
        }

        fun addRect(x: Float, y: Float, width: Float, height: Float, color: Color) {
            addRectGradient(x, y, width, height, color, color, color, color)
        }

        fun addRectGradient(
            x: Float, y: Float, width: Float, height: Float,
            topLeft: Color, bottomLeft: Color, bottomRight: Color, topRight: Color,
            antialias: Boolean = true,
        ) {
            scheduler.add(
                Render2DCommand.Rect(
                    layerIndex, scheduler.nextSequence(),
                    Render2DBounds.of(x, y, width, height), currentScissor,
                    topLeft, bottomLeft, bottomRight, topRight, antialias
                )
            )
        }

        fun addRectOutline(x: Float, y: Float, width: Float, height: Float, outline: Float, color: Color) {
            val sideHeight = height - outline * 2.0f
            addRect(x, y, width, outline, color)
            addRect(x, y + height - outline, width, outline, color)
            addRect(x, y + outline, outline, sideHeight, color)
            addRect(x + width - outline, y + outline, outline, sideHeight, color)
        }

        fun addChevronTriangle(centerX: Float, centerY: Float, size: Float, progress: Float, color: Color) {
            scheduler.add(
                Render2DCommand.Triangle(
                    layerIndex, scheduler.nextSequence(),
                    Render2DBounds.of(centerX - size, centerY - size, size * 2.0f, size * 2.0f), currentScissor,
                    centerX, centerY, size, progress, color
                )
            )
        }

        fun addTriangle(
            x1: Float, y1: Float,
            x2: Float, y2: Float,
            x3: Float, y3: Float,
            color: Color,
        ) {
            if (color.alpha == 0) return
            val minX = minOf(x1, minOf(x2, x3))
            val minY = minOf(y1, minOf(y2, y3))
            val maxX = maxOf(x1, maxOf(x2, x3))
            val maxY = maxOf(y1, maxOf(y2, y3))
            if (maxX <= minX || maxY <= minY) return
            scheduler.add(
                Render2DCommand.FilledTriangle(
                    layerIndex, scheduler.nextSequence(),
                    Render2DBounds.of(minX, minY, maxX - minX, maxY - minY), currentScissor,
                    x1, y1, x2, y2, x3, y3, color
                )
            )
        }

        fun addArc(
            centerX: Float, centerY: Float, radius: Float, strokeWidth: Float,
            startDegrees: Float, sweepDegrees: Float, roundCap: Boolean, color: Color,
        ) {
            addGradientArc(
                centerX, centerY, radius, strokeWidth, startDegrees, sweepDegrees, roundCap,
                0.0f, color, color, color
            )
        }

        fun addGradientArc(
            centerX: Float, centerY: Float, radius: Float, strokeWidth: Float,
            startDegrees: Float, sweepDegrees: Float, roundCap: Boolean,
            gradientRotationDegrees: Float,
            startColor: Color, middleColor: Color, endColor: Color,
        ) {
            val extent = radius + strokeWidth * 0.5f + 1.0f
            scheduler.add(
                Render2DCommand.Arc(
                    layerIndex, scheduler.nextSequence(),
                    Render2DBounds.of(centerX - extent, centerY - extent, extent * 2.0f, extent * 2.0f), currentScissor,
                    centerX, centerY, radius, strokeWidth, startDegrees, sweepDegrees, roundCap,
                    gradientRotationDegrees, startColor, middleColor, endColor
                )
            )
        }

        fun addTexture(
            texture: Render2DTexture, x: Float, y: Float, width: Float, height: Float,
            u0: Float, v0: Float, u1: Float, v1: Float, color: Color,
        ) {
            addRoundedTexture(texture, x, y, width, height, 0.0f, u0, v0, u1, v1, color)
        }

        fun addRoundedTexture(
            texture: Render2DTexture, x: Float, y: Float, width: Float, height: Float,
            radius: Float, u0: Float, v0: Float, u1: Float, v1: Float, color: Color,
        ) {
            addRoundedTexture(texture, x, y, width, height, radius, radius, radius, radius, u0, v0, u1, v1, color)
        }

        fun addRoundedTexture(
            texture: Render2DTexture, x: Float, y: Float, width: Float, height: Float,
            radiusTopLeft: Float, radiusTopRight: Float, radiusBottomRight: Float, radiusBottomLeft: Float,
            u0: Float, v0: Float, u1: Float, v1: Float, color: Color,
        ) {
            // Texture command 只保存轻量资源引用；纹理解析和 GPU 提交由 Canvas2D 在 flush 时处理。
            scheduler.add(
                Render2DCommand.Texture(
                    layerIndex, scheduler.nextSequence(),
                    Render2DBounds.of(x, y, width, height), currentScissor, texture,
                    radiusTopLeft, radiusTopRight, radiusBottomRight, radiusBottomLeft,
                    u0, v0, u1, v1, color, x, y, 0.0f
                )
            )
        }

        fun addRotatedTexture(
            texture: Render2DTexture, x: Float, y: Float, width: Float, height: Float,
            u0: Float, v0: Float, u1: Float, v1: Float, color: Color,
            originX: Float, originY: Float, rotationDegrees: Float,
        ) {
            addRotatedRoundedTexture(
                texture, x, y, width, height, 0.0f, 0.0f, 0.0f, 0.0f,
                u0, v0, u1, v1, color, originX, originY, rotationDegrees
            )
        }

        fun addRotatedRoundedTexture(
            texture: Render2DTexture, x: Float, y: Float, width: Float, height: Float,
            radiusTopLeft: Float, radiusTopRight: Float,
            radiusBottomRight: Float, radiusBottomLeft: Float,
            u0: Float, v0: Float, u1: Float, v1: Float, color: Color,
            originX: Float, originY: Float, rotationDegrees: Float,
        ) {
            scheduler.add(
                Render2DCommand.Texture(
                    layerIndex, scheduler.nextSequence(),
                    Render2DBounds.of(x, y, width, height), currentScissor, texture,
                    radiusTopLeft, radiusTopRight, radiusBottomRight, radiusBottomLeft,
                    u0, v0, u1, v1, color, originX, originY, rotationDegrees
                )
            )
        }

        fun addText(text: String, x: Float, y: Float, fontSize: Float, color: Color) {
            addText(text, x, y, fontSize, color, null)
        }

        fun addText(text: String, x: Float, y: Float, fontSize: Float, color: Color, fontLoader: TtfFontLoader?) {
            addText(text, x, y, fontSize, color, fontLoader, x, y, 0.0f)
        }

        fun addGradientText(text: String, x: Float, y: Float, fontSize: Float, startColor: Color, endColor: Color) {
            addGradientText(text, x, y, fontSize, startColor, endColor, null)
        }

        fun addGradientText(
            text: String, x: Float, y: Float, fontSize: Float, startColor: Color, endColor: Color,
            fontLoader: TtfFontLoader?,
        ) {
            scheduler.add(
                Render2DCommand.GradientText(
                    layerIndex, scheduler.nextSequence(), Render2DBounds.point(x, y), currentScissor,
                    text, x, y, fontSize, startColor, endColor, fontLoader
                )
            )
        }

        fun addBlurredText(
            text: String, x: Float, y: Float, fontSize: Float, color: Color,
            blurRadius: Float, intensity: Int,
        ) {
            addBlurredText(text, x, y, fontSize, color, blurRadius, intensity, null)
        }

        fun addBlurredText(
            text: String, x: Float, y: Float, fontSize: Float, color: Color,
            blurRadius: Float, intensity: Int, fontLoader: TtfFontLoader?,
        ) {
            if (!blurRadius.isFinite() || blurRadius <= 0.0f) {
                return
            }
            val clampedBlur = minOf(blurRadius, MAX_FONT_BLUR_RADIUS)
            scheduler.add(
                Render2DCommand.BlurText(
                    layerIndex,
                    scheduler.nextSequence(),
                    Render2DBounds.point(x, y),
                    currentScissor,
                    text,
                    x,
                    y,
                    fontSize,
                    color,
                    clampedBlur,
                    intensity,
                    fontLoader
                )
            )
        }

        fun addGlitchText(
            text: String, x: Float, y: Float, fontSize: Float, color: Color,
            effect: TextGlitchEffect?,
        ) {
            addGlitchText(text, x, y, fontSize, color, effect, null)
        }

        fun addGlitchText(
            text: String, x: Float, y: Float, fontSize: Float, color: Color,
            effect: TextGlitchEffect?, fontLoader: TtfFontLoader?,
        ) {
            if (text.isEmpty() || color.alpha == 0 || effect == null) {
                return
            }
            scheduler.add(
                Render2DCommand.GlitchText(
                    layerIndex,
                    scheduler.nextSequence(),
                    Render2DBounds.point(x, y),
                    currentScissor,
                    text,
                    x,
                    y,
                    fontSize,
                    color,
                    effect,
                    fontLoader
                )
            )
        }

        fun addRotatedText(
            text: String, x: Float, y: Float, fontSize: Float, color: Color,
            originX: Float, originY: Float, rotationDegrees: Float,
        ) {
            addText(text, x, y, fontSize, color, null, originX, originY, rotationDegrees)
        }

        fun addRotatedText(
            text: String, x: Float, y: Float, fontSize: Float, color: Color, fontLoader: TtfFontLoader?,
            originX: Float, originY: Float, rotationDegrees: Float,
        ) {
            addText(text, x, y, fontSize, color, fontLoader, originX, originY, rotationDegrees)
        }

        private fun addText(
            text: String, x: Float, y: Float, fontSize: Float, color: Color, fontLoader: TtfFontLoader?,
            originX: Float, originY: Float, rotationDegrees: Float,
        ) {
            scheduler.add(
                Render2DCommand.Text(
                    layerIndex, scheduler.nextSequence(), Render2DBounds.point(x, y), currentScissor,
                    text, x, y, fontSize, color, fontLoader, originX, originY, rotationDegrees
                )
            )
        }
    }

    companion object {
        private const val MAX_FONT_BLUR_RADIUS = 20.0f
        private fun intersect(a: Render2DScissor?, b: Render2DScissor?): Render2DScissor? {
            if (a == null) return b
            if (b == null) return a
            val x = maxOf(a.x, b.x)
            val y = maxOf(a.y, b.y)
            return Render2DScissor(
                x, y, maxOf(0, minOf(a.x + a.width, b.x + b.width) - x),
                maxOf(0, minOf(a.y + a.height, b.y + b.height) - y)
            )
        }
    }
}
