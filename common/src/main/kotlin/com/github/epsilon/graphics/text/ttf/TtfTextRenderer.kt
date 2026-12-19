package com.github.epsilon.graphics.text.ttf

import com.github.epsilon.graphics.LuminRenderPipelines
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.LuminTexture
import com.github.epsilon.graphics.buffer.BufferUtils
import com.github.epsilon.graphics.buffer.LuminRingBuffer
import com.github.epsilon.graphics.text.ttf.TextLayoutCache.TextLayout
import com.github.epsilon.graphics.text.ITextRenderer
import com.github.epsilon.graphics.text.TextGlitchEffect
import com.github.epsilon.kernel.render.ScissorUtils
import com.mojang.blaze3d.buffers.Std140Builder
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.buffers.GpuBuffer
import com.mojang.renderpearl.api.buffers.GpuBufferSlice
import com.mojang.renderpearl.api.commands.RenderPass
import net.minecraft.client.renderer.DynamicGpuDataStorage
import net.minecraft.client.renderer.RenderPassLayouts
import net.minecraft.util.ARGB
import org.joml.Vector4fc
import org.lwjgl.system.MemoryUtil
import java.awt.Color
import java.nio.ByteBuffer
import java.util.*
import kotlin.math.cos
import kotlin.math.sin

private const val STANDARD_STRIDE = 24
private const val FONT_BLUR_STRIDE = 40
private const val FONT_BLUR_UNIFORM_SIZE = 16
private const val MAX_FONT_BLUR_RADIUS = 20.0f
private const val FONT_BLUR_EXTRA_PADDING = 2.0f

class TtfTextRenderer : ITextRenderer {

    private val bufferSize: Long

    enum class Mode {
        STANDARD,
        FONT_BLUR,
        GLITCH
    }

    private val mode: Mode
    private val stride: Int
    private val glyphBytes: Long

    private val batches: MutableMap<BatchKey, Batch> = LinkedHashMap()

    private var runCursor = 0
    private val layouts = TextLayoutCache()

    private var scissorEnabled = false
    private var scissorX = 0
    private var scissorY = 0
    private var scissorW = 0
    private var scissorH = 0
    private var sharedDynamicUniforms: GpuBufferSlice? = null
    private var sharedMaxIndexCount = 0

    constructor(bufferSize: Long) : this(bufferSize, Mode.STANDARD)

    constructor(bufferSize: Long, fontBlur: Boolean) :
            this(bufferSize, if (fontBlur) Mode.FONT_BLUR else Mode.STANDARD)

    constructor(bufferSize: Long, mode: Mode) {
        this.bufferSize = bufferSize
        this.mode = Objects.requireNonNull(mode, "mode")
        this.stride = if (mode == Mode.STANDARD) STANDARD_STRIDE else FONT_BLUR_STRIDE
        this.glyphBytes = this.stride * 4L
    }

    constructor() : this(64L * 1024)

    override fun addText(text: String, x: Float, y: Float, fontSize: Float, color: Color, fontLoader: TtfFontLoader) {
        if (text.isEmpty() || color.alpha == 0 || !fontSize.isFinite() || fontSize <= 0.0f) return

        fontLoader.prepareChars(text)
        emitLayout(layouts.layoutFor(text, fontLoader), x, y, fontSize, ARGB.toABGR(color.rgb), 0.0f)
    }

    override fun addBlurredText(
        text: String, x: Float, y: Float, fontSize: Float, color: Color,
        blurRadius: Float, fontLoader: TtfFontLoader
    ) {
        if (mode != Mode.FONT_BLUR) {
            throw IllegalStateException("Font blur text requires TextRenderer.createFontBlur().")
        }
        if (text.isEmpty() || color.alpha == 0 || !fontSize.isFinite() || fontSize <= 0.0f || !blurRadius.isFinite() || blurRadius <= 0.0f) return

        fontLoader.prepareChars(text)
        val clampedBlur = (blurRadius).coerceIn(0.0f, MAX_FONT_BLUR_RADIUS)
        emitLayout(layouts.layoutFor(text, fontLoader), x, y, fontSize, ARGB.toABGR(color.rgb), clampedBlur)
    }

    override fun addGlitchText(
        text: String, x: Float, y: Float, fontSize: Float, color: Color,
        effect: TextGlitchEffect?, fontLoader: TtfFontLoader
    ) {
        if (mode != Mode.GLITCH) {
            throw IllegalStateException("Glitch text requires TextRenderer.createGlitch().")
        }
        if (text.isEmpty() || color.alpha == 0 || !fontSize.isFinite() || fontSize <= 0.0f || effect == null) return

        fontLoader.prepareChars(text)
        emitGlitchLayout(layouts.layoutFor(text, fontLoader), x, y, fontSize, ARGB.toABGR(color.rgb), effect)
    }

    override fun addRotatedText(
        text: String, x: Float, y: Float, fontSize: Float, color: Color, fontLoader: TtfFontLoader,
        originX: Float, originY: Float, rotationDegrees: Float
    ) {
        if (text.isEmpty() || color.alpha == 0 || !fontSize.isFinite() || fontSize <= 0.0f) return

        fontLoader.prepareChars(text)
        emitRotatedLayout(
            layouts.layoutFor(text, fontLoader), x, y, fontSize, ARGB.toABGR(color.rgb),
            originX, originY, rotationDegrees
        )
    }

    override fun addGradientText(
        text: String, x: Float, y: Float, fontSize: Float, startColor: Color, endColor: Color,
        fontLoader: TtfFontLoader
    ) {
        if (text.isEmpty() || (startColor.alpha == 0 && endColor.alpha == 0) || !fontSize.isFinite() || fontSize <= 0.0f) return

        fontLoader.prepareChars(text)
        val layout = layouts.layoutFor(text, fontLoader)
        val totalWidth = if (layout.complete) layout.width else layouts.baseWidth(text, fontLoader)
        emitGradientLayout(layout, x, y, fontSize, totalWidth, startColor.rgb, endColor.rgb)
    }

    private fun emitLayout(layout: TextLayout, x: Float, y: Float, fontSize: Float, argb: Int, blurRadius: Float) {
        if (layout.glyphCount == 0) return

        for (run in layout.runs) {
            val batch = batchFor(run.atlas, blurRadius)
            var p = batch.beginWrite(run.glyphCount)
            val data = run.data
            for (i in 0 until run.glyphCount) {
                if (mode == Mode.FONT_BLUR) {
                    writeFontBlurGlyph(p, x, y, fontSize, data, i * LAYOUT_FLOATS_PER_GLYPH, argb, blurRadius)
                } else {
                    writeGlyph(p, x, y, fontSize, data, i * LAYOUT_FLOATS_PER_GLYPH, argb, argb)
                }
                p += glyphBytes
            }
        }
    }

    private fun emitGlitchLayout(
        layout: TextLayout,
        x: Float,
        y: Float,
        fontSize: Float,
        argb: Int,
        effect: TextGlitchEffect
    ) {
        if (layout.glyphCount == 0) return

        val padding = effect.requiredPadding()
        for (run in layout.runs) {
            val batch = batchFor(run.atlas, 0.0f, effect)
            var p = batch.beginWrite(run.glyphCount)
            val data = run.data
            for (i in 0 until run.glyphCount) {
                writeEffectGlyph(p, x, y, fontSize, data, i * LAYOUT_FLOATS_PER_GLYPH, argb, padding)
                p += glyphBytes
            }
        }
    }

    private fun emitRotatedLayout(
        layout: TextLayout, x: Float, y: Float, fontSize: Float, argb: Int,
        originX: Float, originY: Float, rotationDegrees: Float
    ) {
        if (layout.glyphCount == 0) return

        val radians = Math.toRadians(rotationDegrees.toDouble()).toFloat()
        val cos = cos(radians.toDouble()).toFloat()
        val sin = sin(radians.toDouble()).toFloat()
        for (run in layout.runs) {
            val batch = batchFor(run.atlas, 0.0f)
            var p = batch.beginWrite(run.glyphCount)
            val data = run.data
            for (i in 0 until run.glyphCount) {
                writeRotatedGlyph(
                    p, x, y, fontSize, data, i * LAYOUT_FLOATS_PER_GLYPH, argb, argb,
                    originX, originY, cos, sin
                )
                p += glyphBytes
            }
        }
    }

    private fun emitGradientLayout(
        layout: TextLayout, x: Float, y: Float, fontSize: Float, width: Float,
        startArgb: Int, endArgb: Int
    ) {
        if (layout.glyphCount == 0) return

        val totalWidth = maxOf(width, 1.0e-5f)
        for (run in layout.runs) {
            val batch = batchFor(run.atlas, 0.0f)
            var p = batch.beginWrite(run.glyphCount)
            val data = run.data
            for (i in 0 until run.glyphCount) {
                val base = i * LAYOUT_FLOATS_PER_GLYPH
                val leftArgb =
                    ARGB.toABGR(ARGB.srgbLerp((data[base + 8] / totalWidth).coerceIn(0.0f, 1.0f), startArgb, endArgb))
                val rightArgb =
                    ARGB.toABGR(ARGB.srgbLerp((data[base + 9] / totalWidth).coerceIn(0.0f, 1.0f), startArgb, endArgb))
                writeGlyph(p, x, y, fontSize, data, base, leftArgb, rightArgb)
                p += glyphBytes
            }
        }
    }

    private fun batchFor(atlas: TtfGlyphAtlas, blurRadius: Float): Batch {
        return batchFor(atlas, blurRadius, null)
    }

    private fun batchFor(atlas: TtfGlyphAtlas, blurRadius: Float, glitchEffect: TextGlitchEffect?): Batch {
        val last = batches.entries.firstOrNull { it.key.order == runCursor - 1 && it.value.offsetInAtlas > 0 }
        if (last != null && last.key.atlas === atlas && last.key.blurRadius == blurRadius && last.key.glitchEffect == glitchEffect) return last.value
        val order = runCursor++
        val key = BatchKey(atlas, blurRadius, glitchEffect, order)
        val obsolete = batches.keys.firstOrNull { it.order == order && it != key }
        obsolete?.let { batches.remove(it)?.buffer?.close() }
        return batches.getOrPut(key) {
            Batch(
                LuminRingBuffer(bufferSize, GpuBuffer.USAGE_VERTEX, stride), atlas, blurRadius, glitchEffect
            )
        }
    }

    override fun draw() {
        if (batches.isEmpty()) return

        LuminRenderSystem.applyOrthoProjection()

        val colorView = LuminRenderSystem.resolveColorView()
        val depthView = LuminRenderSystem.resolveDepthView()
        if (colorView == null) return
        if (scissorEnabled && !ScissorUtils.isVisible(scissorW, scissorH)) return

        val maxIndexCount = prepareTextBatches()
        if (maxIndexCount == 0) return

        val dynamicUniforms = LuminRenderSystem.writeDefaultGuiTransform()
        val ibo = LuminRenderSystem.getQuadIndexBuffer(maxIndexCount)
        val layout = if (depthView != null) RenderPassLayouts.COLOR_DEPTH else RenderPassLayouts.COLOR_ONLY
        RenderSystem.getDevice().createCommandEncoder().createRenderPass(
            { "Lumin TTF Draws" },
            layout,
            colorView, Optional.empty<Vector4fc>(),
            depthView, OptionalDouble.empty()
        ).use { pass ->
            pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline(), pass.activeSubpass()))
            if (scissorEnabled) {
                ScissorUtils.enableScissor(pass, scissorX, scissorY, scissorW, scissorH)
            }

            RenderSystem.bindDefaultUniforms(pass)
            pass.setUniform("DynamicTransforms", dynamicUniforms)
            pass.setIndexBuffer(ibo, LuminRenderSystem.getQuadIndexType())

            drawPrepared(pass)
        }
    }

    override fun prepareSharedDraw(): Boolean {
        sharedDynamicUniforms = null
        sharedMaxIndexCount = 0
        if (batches.isEmpty()) return false
        if (scissorEnabled && !ScissorUtils.isVisible(scissorW, scissorH)) return false

        sharedMaxIndexCount = prepareTextBatches()
        if (sharedMaxIndexCount == 0) return false

        LuminRenderSystem.getQuadIndexBuffer(sharedMaxIndexCount)
        sharedDynamicUniforms = LuminRenderSystem.writeDefaultGuiTransform()
        return sharedDynamicUniforms != null
    }

    override fun draw(pass: RenderPass) {
        if (sharedDynamicUniforms == null || sharedMaxIndexCount == 0) return

        val ibo = LuminRenderSystem.getQuadIndexBuffer(sharedMaxIndexCount)
        pass.setIndexBuffer(ibo, LuminRenderSystem.getQuadIndexType())
        pass.setUniform("DynamicTransforms", sharedDynamicUniforms!!)
        drawPrepared(pass)
    }

    private fun prepareTextBatches(): Int {
        var maxIndexCount = 0
        for (batch in batches.values) {
            if (batch.offsetInAtlas == 0L) continue
            if (batch.buffer.isMapped()) {
                batch.buffer.unmap()
                batch.mappedAddress = 0L
            }

            val vertexCount = (batch.offsetInAtlas / stride).toInt()
            maxIndexCount = maxOf(maxIndexCount, vertexCount / 4 * 6)
            if (mode == Mode.FONT_BLUR) {
                batch.blurUniforms = LuminRenderSystem.writeDynamicUniform(
                    "font_blur_uniforms",
                    "Lumin Font Blur UBO",
                    FONT_BLUR_UNIFORM_SIZE,
                    16,
                    FontBlurUniforms(batch.blurRadius)
                )
            } else if (mode == Mode.GLITCH) {
                batch.glitchUniforms = LuminRenderSystem.writeDynamicUniform(
                    "font_glitch_uniforms",
                    "Lumin Font Glitch UBO",
                    64,
                    16,
                    GlitchUniforms(batch.glitchEffect!!, glitchTime())
                )
            }
        }
        return maxIndexCount
    }

    private fun drawPrepared(pass: RenderPass) {
        if (scissorEnabled) {
            if (!ScissorUtils.enableScissor(pass, scissorX, scissorY, scissorW, scissorH)) {
                return
            }
        } else {
            pass.disableScissor()
        }

        // 不同 atlas 共享同一字体 pipeline，在同一个 pass 内只切换纹理并连续 draw。
        for (batch in batches.values) {
            val atlas = batch.atlas

            if (batch.offsetInAtlas == 0L) continue

            val vertexCount = (batch.offsetInAtlas / stride).toInt()
            val indexCount = vertexCount / 4 * 6

            pass.setVertexBuffer(0, batch.buffer.getGpuSlice())
            val fontTexture: LuminTexture = if (mode == Mode.STANDARD) atlas.getTexture() else atlas.getAlphaTexture()
            pass.setUniform("Sampler0", fontTexture.textureView, fontTexture.sampler)
            if (mode == Mode.FONT_BLUR) {
                pass.setUniform("FontBlurUniforms", batch.blurUniforms!!)
            } else if (mode == Mode.GLITCH) {
                pass.setUniform("GlitchData", batch.glitchUniforms!!)
            }

            pass.drawIndexed(indexCount, 1, 0, 0, 0)
        }
    }

    override fun clear() {
        val unused = batches.keys.filter { it.order >= runCursor }
        unused.forEach { batches.remove(it)?.buffer?.close() }
        runCursor = 0
        for (batch in batches.values) {
            if (batch.offsetInAtlas > 0) {
                if (batch.buffer.isMapped()) {
                    batch.buffer.unmap()
                    batch.mappedAddress = 0L
                }
                batch.buffer.rotate()
            }
            batch.offsetInAtlas = 0
            batch.blurUniforms = null
            batch.glitchUniforms = null
        }
        sharedDynamicUniforms = null
        sharedMaxIndexCount = 0
    }

    override fun close() {
        clear()
        for (batch in batches.values) {
            batch.buffer.close()
        }
        batches.clear()
        layouts.clear()
    }

    override fun getHeight(fontSize: Float, fontLoader: TtfFontLoader): Float {
        if (!fontSize.isFinite() || fontSize <= 0.0f) return 0.0f
        return fontLoader.fontFile.fontHeightEm * fontLoader.getRenderScale() * fontSize
    }

    override fun getWidth(text: String, fontSize: Float, fontLoader: TtfFontLoader): Float {
        if (text.isEmpty() || !fontSize.isFinite() || fontSize <= 0.0f) return 0.0f
        return layouts.baseWidth(text, fontLoader) * fontSize
    }

    override fun setScissor(x: Int, y: Int, width: Int, height: Int) {
        val scissor = ScissorUtils.clampFramebufferScissor(x, y, width, height)
        scissorEnabled = true
        scissorX = scissor.x
        scissorY = scissor.y
        scissorW = scissor.width
        scissorH = scissor.height
    }

    override fun clearScissor() {
        scissorEnabled = false
    }

    private fun pipeline(): RenderPipeline {
        return if (mode == Mode.FONT_BLUR) {
            LuminRenderPipelines.TTF_FONT_BLUR
        } else if (mode == Mode.GLITCH) {
            LuminRenderPipelines.TTF_FONT_GLITCH
        } else {
            LuminRenderPipelines.TTF_FONT
        }
    }

    private inner class Batch(
        val buffer: LuminRingBuffer,
        val atlas: TtfGlyphAtlas,
        val blurRadius: Float,
        val glitchEffect: TextGlitchEffect?
    ) {
        var offsetInAtlas = 0L
        var mappedAddress = 0L
        var blurUniforms: GpuBufferSlice? = null
        var glitchUniforms: GpuBufferSlice? = null

        fun beginWrite(glyphCount: Int): Long {
            val start = offsetInAtlas
            val requiredBytes = start + glyphCount * glyphBytes
            buffer.ensureCapacity(requiredBytes)

            // 同一 atlas run 只映射一次，后续 glyph 直接顺序写入 mapped memory。
            if (!buffer.isMapped()) {
                buffer.tryMap()
            }
            // 扩容会解除旧映射并创建新的映射，必须在扩容后重新获取地址。
            mappedAddress = MemoryUtil.memAddress(buffer.getMappedBuffer())

            offsetInAtlas = requiredBytes
            return mappedAddress + start
        }
    }

    private data class BatchKey(
        val atlas: TtfGlyphAtlas,
        val blurRadius: Float,
        val glitchEffect: TextGlitchEffect?,
        val order: Int
    )

    private data class FontBlurUniforms(val blurRadius: Float) : DynamicGpuDataStorage.DynamicGpuData {
        override fun write(buffer: ByteBuffer) {
            Std140Builder.intoBuffer(buffer).putVec4(blurRadius, 0.0f, 0.0f, 0.0f)
        }
    }

    private data class GlitchUniforms(val effect: TextGlitchEffect, val time: Float) :
        DynamicGpuDataStorage.DynamicGpuData {
        override fun write(buffer: ByteBuffer) {
            val color = effect.neonColor
            Std140Builder.intoBuffer(buffer)
                .putVec4(effect.chromaticX, effect.chromaticY, effect.glowRadius, effect.glowIntensity)
                .putVec4(effect.sliceHeight, effect.sliceAmount, effect.glitchStrength, effect.scanlineStrength)
                .putVec4(color.red / 255.0f, color.green / 255.0f, color.blue / 255.0f, effect.noiseStrength)
                .putVec4(time, 0.0f, 0.0f, 0.0f)
        }
    }
}

private fun writeGlyph(
    p: Long,
    x: Float,
    y: Float,
    fontSize: Float,
    data: FloatArray,
    base: Int,
    leftArgb: Int,
    rightArgb: Int
) {
    val x1 = x + data[base] * fontSize
    val y1 = y + data[base + 1] * fontSize
    val x2 = x + data[base + 2] * fontSize
    val y2 = y + data[base + 3] * fontSize
    val u0 = data[base + 4]
    val v0 = data[base + 5]
    val u1 = data[base + 6]
    val v1 = data[base + 7]

    BufferUtils.writeUvRectToAddr(p, x1, y1, u0, v0, leftArgb)
    BufferUtils.writeUvRectToAddr(p + STANDARD_STRIDE, x1, y2, u0, v1, leftArgb)
    BufferUtils.writeUvRectToAddr(p + STANDARD_STRIDE * 2L, x2, y2, u1, v1, rightArgb)
    BufferUtils.writeUvRectToAddr(p + STANDARD_STRIDE * 3L, x2, y1, u1, v0, rightArgb)
}

private fun writeFontBlurGlyph(
    p: Long, x: Float, y: Float, fontSize: Float, data: FloatArray, base: Int,
    argb: Int, blurRadius: Float
) {
    writeEffectGlyph(p, x, y, fontSize, data, base, argb, blurRadius + FONT_BLUR_EXTRA_PADDING)
}

private fun writeEffectGlyph(
    p: Long, x: Float, y: Float, fontSize: Float, data: FloatArray, base: Int,
    argb: Int, padding: Float
) {
    val x1 = x + data[base] * fontSize
    val y1 = y + data[base + 1] * fontSize
    val x2 = x + data[base + 2] * fontSize
    val y2 = y + data[base + 3] * fontSize
    val u0 = data[base + 4]
    val v0 = data[base + 5]
    val u1 = data[base + 6]
    val v1 = data[base + 7]
    val uPadding = padding * (u1 - u0) / maxOf(x2 - x1, 0.0001f)
    val vPadding = padding * (v1 - v0) / maxOf(y2 - y1, 0.0001f)

    writeFontBlurVertex(
        p, x1 - padding, y1 - padding, u0 - uPadding, v0 - vPadding,
        argb, u0, v0, u1, v1
    )
    writeFontBlurVertex(
        p + FONT_BLUR_STRIDE, x1 - padding, y2 + padding, u0 - uPadding, v1 + vPadding,
        argb, u0, v0, u1, v1
    )
    writeFontBlurVertex(
        p + FONT_BLUR_STRIDE * 2L, x2 + padding, y2 + padding, u1 + uPadding, v1 + vPadding,
        argb, u0, v0, u1, v1
    )
    writeFontBlurVertex(
        p + FONT_BLUR_STRIDE * 3L, x2 + padding, y1 - padding, u1 + uPadding, v0 - vPadding,
        argb, u0, v0, u1, v1
    )
}

private fun writeFontBlurVertex(
    p: Long, x: Float, y: Float, u: Float, v: Float, color: Int,
    u0: Float, v0: Float, u1: Float, v1: Float
) {
    MemoryUtil.memPutFloat(p, x)
    MemoryUtil.memPutFloat(p + 4, y)
    MemoryUtil.memPutFloat(p + 8, 0.0f)
    MemoryUtil.memPutFloat(p + 12, u)
    MemoryUtil.memPutFloat(p + 16, v)
    MemoryUtil.memPutInt(p + 20, color)
    MemoryUtil.memPutFloat(p + 24, u0)
    MemoryUtil.memPutFloat(p + 28, v0)
    MemoryUtil.memPutFloat(p + 32, u1)
    MemoryUtil.memPutFloat(p + 36, v1)
}

private fun writeRotatedGlyph(
    p: Long, x: Float, y: Float, fontSize: Float, data: FloatArray, base: Int,
    leftArgb: Int, rightArgb: Int, originX: Float, originY: Float, cos: Float, sin: Float
) {
    val x1 = x + data[base] * fontSize
    val y1 = y + data[base + 1] * fontSize
    val x2 = x + data[base + 2] * fontSize
    val y2 = y + data[base + 3] * fontSize
    val u0 = data[base + 4]
    val v0 = data[base + 5]
    val u1 = data[base + 6]
    val v1 = data[base + 7]

    writeRotatedVertex(p, x1, y1, u0, v0, leftArgb, originX, originY, cos, sin)
    writeRotatedVertex(p + STANDARD_STRIDE, x1, y2, u0, v1, leftArgb, originX, originY, cos, sin)
    writeRotatedVertex(p + STANDARD_STRIDE * 2L, x2, y2, u1, v1, rightArgb, originX, originY, cos, sin)
    writeRotatedVertex(p + STANDARD_STRIDE * 3L, x2, y1, u1, v0, rightArgb, originX, originY, cos, sin)
}

private fun writeRotatedVertex(
    p: Long, x: Float, y: Float, u: Float, v: Float, color: Int,
    originX: Float, originY: Float, cos: Float, sin: Float
) {
    val dx = x - originX
    val dy = y - originY
    val rx = originX + dx * cos - dy * sin
    val ry = originY + dx * sin + dy * cos
    BufferUtils.writeUvRectToAddr(p, rx, ry, u, v, color)
}

private fun glitchTime(): Float {
    return (System.nanoTime() % 1_024_000_000_000L) / 1_000_000_000.0f
}
