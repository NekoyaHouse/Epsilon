package com.github.epsilon.graphics.render2d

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
import kotlin.math.roundToInt

/** Absolute node state. The parent clip has already been intersected in screen space. */
internal class Canvas2D(private val layouts: TextLayoutCache) {
    private lateinit var writer: DrawWriter
    private var pixelScale = 1.0
    private var framebufferHeight = 0
    private var left = 0f
    private var bottom = 0f
    private var right = 0f
    private var top = 0f
    private var framebufferWidth = 0
    private var scale = 1f
    private var m01 = 0f
    private var m10 = 0f
    private var m11 = 1f
    private var tint = -1
    private var tx = 0f
    private var ty = 0f
    private var alpha = 1f

    internal fun begin(writer: DrawWriter, width: Int, height: Int, pixelScale: Double) {
        this.writer = writer
        this.pixelScale = pixelScale
        framebufferHeight = height
        framebufferWidth = width
        setState(0, 0, width, height, 1f, 0f, 0f, 1f)
    }

    internal fun setState(x: Int, y: Int, w: Int, h: Int, scale: Float, tx: Float, ty: Float, alpha: Float) {
        left = x.toFloat()
        bottom = y.toFloat()
        right = (x + w).toFloat()
        top = (y + h).toFloat()
        this.scale = scale
        m01 = 0f
        m10 = 0f
        m11 = scale
        tint = -1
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
        e: Float = 0f, f: Float = 0f, g: Float = 0f, h: Float = 0f,
        effect: BatchEffect? = null, leftArgb: Int = color.rgb, rightArgb: Int = tr.rgb,
    ) {
        if (alpha <= 0f || right <= left || top <= bottom || x2 <= x || y2 <= y) return
        val cx = (x + x2) * 0.5f
        val cy = (y + y2) * 0.5f
        val rx = (x2 - x) * 0.5f + pad
        val ry = (y2 - y) * 0.5f + pad
        val mx = scale * cx + m01 * cy + tx
        val my = m10 * cx + m11 * cy + ty
        val dx = kotlin.math.abs(scale) * rx + kotlin.math.abs(m01) * ry
        val dy = kotlin.math.abs(m10) * rx + kotlin.math.abs(m11) * ry
        if ((mx + dx) * pixelScale <= left || (mx - dx) * pixelScale >= right ||
            framebufferHeight - (my - dy) * pixelScale <= bottom ||
            framebufferHeight - (my + dy) * pixelScale >= top
        ) return

        val page = writer.reserve(kind, style, view, sampler, effect)
        page.putFloat(x).putFloat(y).putFloat(x2).putFloat(y2)
        page.putFloat(a).putFloat(b).putFloat(c).putFloat(d)
        page.putFloat(left).putFloat(bottom).putFloat(right).putFloat(top)
        page.putInt(ARGB.toABGR(leftArgb)).putInt(ARGB.toABGR(if (kind == GLYPH) leftArgb else bl.rgb))
        page.putInt(ARGB.toABGR(if (kind == GLYPH) rightArgb else br.rgb)).putInt(ARGB.toABGR(rightArgb))
        page.putFloat(scale).putFloat(tx).putFloat(ty).putFloat(alpha)
        page.position(page.position() + 16)
        page.putFloat(m01).putFloat(m10).putFloat(m11).putInt(tint)
        page.putFloat(e).putFloat(f).putFloat(g).putFloat(h)
    }

    /** 连续行使用与帧缓冲裁剪相同的纵向边界，避免相邻背景各自抗锯齿导致底色透出。 */
    fun addRowBackground(
        x: Float, y: Float, width: Float, height: Float, color: Color,
        divider: Color, thickness: Float, inset: Float,
    ) {
        if (scale <= 0f || height <= 0f) return
        fun edge(local: Float) = (framebufferHeight - (local * scale + ty) * pixelScale).roundToInt()
        fun localY(edge: Int) = (((framebufferHeight - edge) / pixelScale - ty) / scale).toFloat()
        val first = edge(y)
        val last = edge(y + height)
        if (first <= last) return
        val end = localY(last)
        emit(FLAT, x, localY(first), x + width, end, 0f, 0f, 0f, 0f, color, style = -1f)
        val pixels = (thickness * scale * pixelScale).roundToInt().coerceIn(1, first - last)
        emit(FLAT, x + inset, localY(last + pixels), x + width - inset, end, 0f, 0f, 0f, 0f, divider, style = -1f)
    }

    fun addRect(x: Float, y: Float, width: Float, height: Float, color: Color) =
        addRectGradient(x, y, width, height, color, color, color, color)

    fun addRectGradient(
        x: Float, y: Float, width: Float, height: Float,
        topLeft: Color, bottomLeft: Color, bottomRight: Color, topRight: Color, antialias: Boolean = true,
    ) = emit(
        if (antialias) SHAPE else FLAT, x, y, x + width, y + height,
        0f, 0f, 0f, 0f, topLeft, bottomLeft, bottomRight, topRight, -1f
    )

    fun addRoundRect(x: Float, y: Float, width: Float, height: Float, radius: Float, color: Color) =
        addRoundRect(x, y, width, height, radius, radius, radius, radius, color)

    fun addRoundRect(
        x: Float, y: Float, width: Float, height: Float, topLeftRadius: Float, topRightRadius: Float,
        bottomRightRadius: Float, bottomLeftRadius: Float, color: Color,
    ) = addRoundRectGradient(
        x, y, width, height, topLeftRadius, topRightRadius, bottomRightRadius, bottomLeftRadius,
        color, color, color, color
    )

    fun addRoundRectGradient(
        x: Float, y: Float, width: Float, height: Float, topLeftRadius: Float, topRightRadius: Float,
        bottomRightRadius: Float, bottomLeftRadius: Float, topLeft: Color, bottomLeft: Color,
        bottomRight: Color, topRight: Color,
    ) = emit(
        SHAPE, x, y, x + width, y + height, topLeftRadius, topRightRadius, bottomRightRadius,
        bottomLeftRadius, topLeft, bottomLeft, bottomRight, topRight, -1f
    )

    fun addOutline(x: Float, y: Float, width: Float, height: Float, radius: Float, outlineWidth: Float, color: Color) {
        if (outlineWidth > 0f) emit(
            SHAPE, x, y, x + width, y + height, radius, radius, radius, radius,
            color, style = outlineWidth, pad = outlineWidth * 0.5f + 1f
        )
    }

    fun addShadow(x: Float, y: Float, width: Float, height: Float, radius: Float, blurRadius: Float, color: Color) {
        if (blurRadius > 0f) emit(
            SHADOW, x, y, x + width, y + height, radius, radius, radius, radius,
            color, style = blurRadius, pad = blurRadius
        )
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

    fun addTriangle(
        x1: Float, y1: Float,
        x2: Float, y2: Float,
        x3: Float, y3: Float,
        color: Color,
    ) {
        val minX = minOf(x1, minOf(x2, x3))
        val minY = minOf(y1, minOf(y2, y3))
        val maxX = maxOf(x1, maxOf(x2, x3))
        val maxY = maxOf(y1, maxOf(y2, y3))
        emit(CHEVRON, minX, minY, maxX, maxY, x2, y2, x3, y3, color, style = 1f, pad = 1f, e = x1, f = y1)
    }

    fun addText(
        text: String, x: Float, y: Float, fontSize: Float, color: Color,
        fontLoader: TtfFontLoader? = null, end: Color = color, blur: Float = 0f, glitch: BatchEffect.Glitch? = null
    ) {
        if (text.isEmpty() || !fontSize.isFinite() || fontSize <= 0f || (color.alpha == 0 && end.alpha == 0)) return
        val font = fontLoader ?: StaticFontLoader.DEFAULT_REGULAR
        font.prepareChars(text)
        val layout = layouts.layoutFor(text, font)
        val gradient = color.rgb != end.rgb
        val width = if (!gradient || layout.complete) layout.width else layouts.baseWidth(text, font)
        val kind = if (glitch != null) GLITCH else if (blur > 0f) BLUR else GLYPH
        val pad = glitch?.effect?.requiredPadding() ?: if (blur > 0f) blur + 2f else 0f
        for (run in layout.runs) {
            val atlas = if (kind == GLYPH) run.atlas.getTexture() else run.atlas.getAlphaTexture()
            val data = run.data
            for (i in 0 until run.glyphCount) {
                val p = i * LAYOUT_FLOATS_PER_GLYPH
                emit(
                    kind,
                    x + data[p] * fontSize,
                    y + data[p + 1] * fontSize,
                    x + data[p + 2] * fontSize,
                    y + data[p + 3] * fontSize,
                    data[p + 4],
                    data[p + 5],
                    data[p + 6],
                    data[p + 7],
                    color,
                    style = blur,
                    pad = pad,
                    view = atlas.textureView,
                    sampler = atlas.sampler,
                    e = pad,
                    effect = glitch,
                    leftArgb = if (gradient) gradientColor(data[p + 8], width, color, end) else color.rgb,
                    rightArgb = if (gradient) gradientColor(data[p + 9], width, color, end) else color.rgb
                )
            }
        }
    }

    private fun gradientColor(advance: Float, width: Float, start: Color, end: Color) =
        ARGB.srgbLerp((advance / maxOf(width, 1e-5f)).coerceIn(0f, 1f), start.rgb, end.rgb)

    fun addTexture(
        texture: Render2DTexture, x: Float, y: Float, width: Float, height: Float,
        u0: Float, v0: Float, u1: Float, v1: Float, color: Color, image: Render2DCommand.Texture? = null,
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
        emit(
            IMAGE, x, y, x + width, y + height, u0, v0, u1, v1, color,
            style = if (image?.premultipliedAlpha == true) 1f else 0f, view = view, sampler = sampler,
            e = image?.radiusTopLeft ?: 0f, f = image?.radiusTopRight ?: 0f,
            g = image?.radiusBottomRight ?: 0f, h = image?.radiusBottomLeft ?: 0f
        )
    }

    internal fun replay(command: Render2DCommand, properties: Render2DProperties, clip: Render2DScissor?) {
        val m = properties.transform
        setState(
            clip?.x ?: 0, clip?.y ?: 0, clip?.width ?: framebufferWidth, clip?.height ?: framebufferHeight,
            m.m00, m.x, m.y, properties.alpha
        )
        m01 = m.m01
        m10 = m.m10
        m11 = m.m11
        tint = channel(properties.red) or (channel(properties.green) shl 8) or (channel(properties.blue) shl 16)
        val box = command.bounds
        val x0 = box.x
        val y0 = box.y
        val x1 = box.right()
        val y1 = box.bottom()
        when (command) {
            is Render2DCommand.Rect -> with(command) {
                addRectGradient(x0, y0, box.width, box.height, topLeft, bottomLeft, bottomRight, topRight, antialias)
            }

            is Render2DCommand.RoundRect -> with(command) {
                addRoundRectGradient(
                    x0, y0, box.width, box.height, radiusTopLeft, radiusTopRight,
                    radiusBottomRight, radiusBottomLeft, topLeft, bottomLeft, bottomRight, topRight
                )
            }

            is Render2DCommand.RoundRectOutline -> with(command) {
                if (outlineWidth > 0f) emit(
                    SHAPE, x0, y0, x1, y1, radiusTopLeft, radiusTopRight,
                    radiusBottomRight, radiusBottomLeft, color, style = outlineWidth, pad = outlineWidth * 0.5f
                )
            }

            is Render2DCommand.Triangle -> with(command) { addChevronTriangle(centerX, centerY, size, progress, color) }
            is Render2DCommand.FilledTriangle -> with(command) { addTriangle(x1, y1, x2, y2, x3, y3, color) }
            is Render2DCommand.Shadow -> with(command) {
                if (blurRadius > 0f) emit(
                    SHADOW, x0, y0, x1, y1, radiusTopLeft, radiusTopRight,
                    radiusBottomRight, radiusBottomLeft, color, style = blurRadius, pad = blurRadius
                )
            }

            is Render2DCommand.SegmentedShadow -> segmented(command)
            is Render2DCommand.Arc -> with(command) {
                if (radius <= 0f || strokeWidth <= 0f || sweepDegrees == 0f) return
                val start = startDegrees + minOf(0f, sweepDegrees)
                emit(
                    ARC, x0, y0, x1, y1, radians(start), radians(minOf(360f, kotlin.math.abs(sweepDegrees))),
                    if (roundCap) 1f else 0f, radians(gradientRotationDegrees), startColor, middleColor, endColor,
                    e = centerX, f = centerY, g = radius, h = strokeWidth * 0.5f
                )
            }

            is Render2DCommand.Texture -> with(command) {
                rotate(m, originX, originY, rotationDegrees)
                addTexture(texture, x0, y0, box.width, box.height, u0, v0, u1, v1, color, command)
            }

            is Render2DCommand.Text -> with(command) {
                rotate(m, originX, originY, rotationDegrees)
                addText(text, x, y, fontSize, color, fontLoader)
            }

            is Render2DCommand.GradientText -> with(command) {
                addText(text, x, y, fontSize, startColor, fontLoader, endColor)
            }

            is Render2DCommand.BlurText -> with(command) {
                for (i in 0 until intensity) addText(text, x, y, fontSize, color, fontLoader, blur = blurRadius)
            }

            is Render2DCommand.GlitchText -> with(command) {
                addText(text, x, y, fontSize, color, fontLoader, glitch = BatchEffect.Glitch(effect))
            }

            is Render2DCommand.Item -> error("Expand items before recording")
        }
    }

    private fun channel(value: Float) = (value.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
    private fun radians(value: Float) = Math.toRadians(value.toDouble()).toFloat()

    private fun rotate(m: Render2DTransform, x: Float, y: Float, degrees: Float) {
        if (degrees == 0f) return
        val angle = radians(degrees)
        val c = kotlin.math.cos(angle)
        val s = kotlin.math.sin(angle)
        scale = m.m00 * c + m.m01 * s
        m01 = m.m01 * c - m.m00 * s
        m10 = m.m10 * c + m.m11 * s
        m11 = m.m11 * c - m.m10 * s
        tx = m.mapX(x, y) - scale * x - m01 * y
        ty = m.mapY(x, y) - m10 * x - m11 * y
    }

    private fun segmented(shadow: Render2DCommand.SegmentedShadow) = with(shadow) {
        if (blurRadius <= 0f) return@with
        val count = minOf(segmentCount, segmentRects.size / 4, 64)
        var x = Float.POSITIVE_INFINITY
        var y = Float.POSITIVE_INFINITY
        var x2 = Float.NEGATIVE_INFINITY
        var y2 = Float.NEGATIVE_INFINITY
        for (i in 0 until count) {
            val j = i * 4
            x = minOf(x, segmentRects[j])
            y = minOf(y, segmentRects[j + 1])
            x2 = maxOf(x2, segmentRects[j] + maxOf(0f, segmentRects[j + 2]))
            y2 = maxOf(y2, segmentRects[j + 1] + maxOf(0f, segmentRects[j + 3]))
        }
        if (x2 > x && y2 > y && x.isFinite() && y.isFinite()) {
            emit(
                SEGMENTS, x, y, x2, y2, 0f, 0f, 0f, 0f, color, style = blurRadius, pad = blurRadius,
                effect = BatchEffect.Segments(shadow, count)
            )
        } else {
            emit(
                SHADOW, bounds.x, bounds.y, bounds.right(), bounds.bottom(), radiusTopLeft, radiusTopRight,
                radiusBottomRight, radiusBottomLeft, color, style = blurRadius, pad = blurRadius
            )
        }
    }

    // Keep in sync with ui_instance.vsh/fsh.
    private companion object {
        const val SHAPE = 0f
        const val FLAT = 1f
        const val SHADOW = 2f
        const val CHEVRON = 3f
        const val GLYPH = 4f
        const val IMAGE = 5f
        const val ARC = 6f
        const val BLUR = 7f
        const val GLITCH = 8f
        const val SEGMENTS = 9f
    }
}
