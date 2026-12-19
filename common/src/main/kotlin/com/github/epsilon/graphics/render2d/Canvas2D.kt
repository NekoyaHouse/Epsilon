package com.github.epsilon.graphics.render2d

import com.github.epsilon.graphics.schedulers.Render2DTexture
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.graphics.text.ttf.LAYOUT_FLOATS_PER_GLYPH
import com.github.epsilon.graphics.text.ttf.TextLayoutCache
import com.github.epsilon.graphics.text.ttf.TtfFontLoader
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuSampler
import com.mojang.renderpearl.api.textures.GpuTextureView
import net.minecraft.util.ARGB
import java.awt.Color

/** Absolute node state. The parent clip has already been intersected in screen space. */
internal class Canvas2D(private val layouts: TextLayoutCache) {
    private lateinit var writer: DrawWriter
    private var pixelScale = 1.0
    private var framebufferHeight = 0
    private var left = 0f
    private var bottom = 0f
    private var right = 0f
    private var top = 0f
    private var scale = 1f
    private var tx = 0f
    private var ty = 0f
    private var alpha = 1f

    internal fun begin(writer: DrawWriter, width: Int, height: Int, pixelScale: Double) {
        this.writer = writer
        this.pixelScale = pixelScale
        framebufferHeight = height
        setState(0, 0, width, height, 1f, 0f, 0f, 1f)
    }

    internal fun setState(x: Int, y: Int, w: Int, h: Int, scale: Float, tx: Float, ty: Float, alpha: Float) {
        left = x.toFloat()
        bottom = y.toFloat()
        right = (x + w).toFloat()
        top = (y + h).toFloat()
        this.scale = scale
        this.tx = tx
        this.ty = ty
        this.alpha = alpha
    }

    private fun emit(
        kind: Float, x: Float, y: Float, x2: Float, y2: Float,
        a: Float, b: Float, c: Float, d: Float, color: Color,
        bl: Color = color, br: Color = color, tr: Color = color,
        style: Float = 0f, pad: Float = 0f,
        view: GpuTextureView? = null, sampler: GpuSampler? = null,
    ) {
        if (alpha <= 0f || scale <= 0f || right <= left || top <= bottom || x2 <= x || y2 <= y) return
        if (((x2 + pad) * scale + tx) * pixelScale <= left ||
            ((x - pad) * scale + tx) * pixelScale >= right ||
            framebufferHeight - ((y - pad) * scale + ty) * pixelScale <= bottom ||
            framebufferHeight - ((y2 + pad) * scale + ty) * pixelScale >= top) return

        val page = writer.reserve(kind, style, view, sampler)
        page.putFloat(x).putFloat(y).putFloat(x2).putFloat(y2)
        page.putFloat(a).putFloat(b).putFloat(c).putFloat(d)
        page.putFloat(left).putFloat(bottom).putFloat(right).putFloat(top)
        page.putInt(ARGB.toABGR(color.rgb)).putInt(ARGB.toABGR(bl.rgb))
            .putInt(ARGB.toABGR(br.rgb)).putInt(ARGB.toABGR(tr.rgb))
        page.putFloat(scale).putFloat(tx).putFloat(ty).putFloat(alpha)
        page.position(page.position() + 16)
    }

    fun addRect(x: Float, y: Float, width: Float, height: Float, color: Color) =
        addRectGradient(x, y, width, height, color, color, color, color)

    fun addRectGradient(
        x: Float, y: Float, width: Float, height: Float,
        topLeft: Color, bottomLeft: Color, bottomRight: Color, topRight: Color, antialias: Boolean = true,
    ) = emit(if (antialias) SHAPE else FLAT, x, y, x + width, y + height,
        0f, 0f, 0f, 0f, topLeft, bottomLeft, bottomRight, topRight, -1f)

    fun addRoundRect(x: Float, y: Float, width: Float, height: Float, radius: Float, color: Color) =
        addRoundRectGradient(x, y, width, height, radius, radius, radius, radius, color, color, color, color)

    fun addRoundRectGradient(
        x: Float, y: Float, width: Float, height: Float, topLeftRadius: Float, topRightRadius: Float,
        bottomRightRadius: Float, bottomLeftRadius: Float, topLeft: Color, bottomLeft: Color,
        bottomRight: Color, topRight: Color,
    ) = emit(SHAPE, x, y, x + width, y + height, topLeftRadius, topRightRadius, bottomRightRadius,
        bottomLeftRadius, topLeft, bottomLeft, bottomRight, topRight, -1f)

    fun addOutline(x: Float, y: Float, width: Float, height: Float, radius: Float, outlineWidth: Float, color: Color) {
        if (outlineWidth > 0f) emit(SHAPE, x, y, x + width, y + height, radius, radius, radius, radius,
            color, style = outlineWidth, pad = outlineWidth * 0.5f)
    }

    fun addShadow(x: Float, y: Float, width: Float, height: Float, radius: Float, blurRadius: Float, color: Color) {
        if (blurRadius > 0f) emit(SHADOW, x, y, x + width, y + height, radius, radius, radius, radius,
            color, style = blurRadius, pad = blurRadius)
    }

    fun addChevronTriangle(centerX: Float, centerY: Float, size: Float, progress: Float, color: Color) {
        val t = progress.coerceIn(0f, 1f)
        val x = centerX - size
        val y = centerY - size
        val bx = x + size * 2f * t
        val by = centerY + size - size * 2f * t
        val cx = centerX + size - size * t
        val cy = centerY + size * t
        emit(CHEVRON, x, y, maxOf(bx, cx), maxOf(by, cy), bx, by, cx, cy, color)
    }

    fun addText(text: String, x: Float, y: Float, fontSize: Float, color: Color, fontLoader: TtfFontLoader? = null) {
        if (text.isEmpty() || !fontSize.isFinite() || fontSize <= 0f || color.alpha == 0) return
        val font = fontLoader ?: StaticFontLoader.defaultFont()
        font.prepareChars(text)
        val layout = layouts.layoutFor(text, font)
        for (run in layout.runs) {
            val atlas = run.atlas.getTexture()
            val data = run.data
            for (i in 0 until run.glyphCount) {
                val p = i * LAYOUT_FLOATS_PER_GLYPH
                emit(GLYPH, x + data[p] * fontSize, y + data[p + 1] * fontSize,
                    x + data[p + 2] * fontSize, y + data[p + 3] * fontSize,
                    data[p + 4], data[p + 5], data[p + 6], data[p + 7], color,
                    view = atlas.textureView, sampler = atlas.sampler)
            }
        }
    }

    fun addTexture(
        texture: Render2DTexture, x: Float, y: Float, width: Float, height: Float,
        u0: Float, v0: Float, u1: Float, v1: Float, color: Color,
    ) {
        val view: GpuTextureView
        val sampler: GpuSampler
        when (texture) {
            is Render2DTexture.IdentifierRef -> {
                val handle = mc.textureManager.getTexture(texture.identifier ?: return)
                view = handle.textureView()
                sampler = if (texture.linearFilter) RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
                    else handle.sampler()
            }
            is Render2DTexture.LuminRef -> {
                val handle = texture.texture ?: return
                view = handle.textureView
                sampler = handle.sampler
            }
        }
        emit(IMAGE, x, y, x + width, y + height, u0, v0, u1, v1, color, view = view, sampler = sampler)
    }

    // Keep in sync with ui_instance.vsh/fsh.
    private companion object {
        const val SHAPE = 0f
        const val FLAT = 1f
        const val SHADOW = 2f
        const val CHEVRON = 3f
        const val GLYPH = 4f
        const val IMAGE = 5f
    }
}
