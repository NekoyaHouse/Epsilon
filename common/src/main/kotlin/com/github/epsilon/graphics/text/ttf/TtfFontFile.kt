package com.github.epsilon.graphics.text.ttf

import com.github.epsilon.assets.resources.ResourceLocationUtils
import net.minecraft.resources.Identifier
import org.lwjgl.stb.STBTTFontinfo
import org.lwjgl.stb.STBTruetype
import org.lwjgl.system.MemoryStack
import org.lwjgl.system.MemoryUtil
import java.awt.geom.Path2D
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

// 缺字占位框（口字形）的尺寸比例：高度取 ascent 的 2/3，宽度与笔画由高度推导。
private const val FALLBACK_HEIGHT_RATIO = 2.0f / 3.0f
private const val FALLBACK_WIDTH_RATIO = 0.72f
private const val FALLBACK_STROKE_RATIO = 1.0f / 8.0f

class TtfFontFile internal constructor(
    private val fontData: ByteBuffer,
    val atlasEmSize: Float,
    private val padding: Int,
    debugName: String
) {

    constructor(ttfFile: Identifier, atlasEmSize: Float, padding: Int) : this(
        ResourceLocationUtils.loadResource(ttfFile),
        atlasEmSize,
        padding,
        ttfFile.toString()
    )

    private val fontInfo: STBTTFontinfo = STBTTFontinfo.create()
    private var destroyed = false

    /** MSDF 图集采样分辨率下的 FUnit -> 图集像素缩放系数，等价于 atlasEmSize / unitsPerEm。 */
    private val scale: Float

    /** 归一化到 1 em（fontSize = 1f）的垂直度量，乘以 fontSize 即得到逻辑像素高度。 */
    val ascentEm: Float
    val fontHeightEm: Float

    /** 图集像素空间下的 ascent 与行高，供缺字占位框与原版字体替换按图集像素换算。 */
    val pixelAscent: Float
    val fontHeight: Float

    init {
        try {
            require(atlasEmSize.isFinite() && atlasEmSize > 0.0f) {
                "atlasEmSize must be positive and finite: $atlasEmSize"
            }
            require(padding >= 0) { "padding must be non-negative: $padding" }

            if (!STBTruetype.stbtt_InitFont(fontInfo, fontData)) {
                throw IllegalStateException("STB TrueType failed to load ttf font: $debugName")
            }

            val emScale = STBTruetype.stbtt_ScaleForMappingEmToPixels(fontInfo, 1.0f)
            scale = emScale * atlasEmSize

            val [ascent, descent, lineGap] = MemoryStack.stackPush().use { stack ->
                val ascentBuf = stack.mallocInt(1)
                val descentBuf = stack.mallocInt(1)
                val lineGapBuf = stack.mallocInt(1)
                STBTruetype.stbtt_GetFontVMetrics(fontInfo, ascentBuf, descentBuf, lineGapBuf)
                Triple(ascentBuf[0], descentBuf[0], lineGapBuf[0])
            }

            ascentEm = ascent * emScale
            fontHeightEm = (ascent - descent + lineGap) * emScale
            pixelAscent = ascentEm * atlasEmSize
            fontHeight = fontHeightEm * atlasEmSize
        } catch (failure: Throwable) {
            destroyed = true
            MemoryUtil.memFree(fontData)
            throw failure
        }
    }

    internal fun generateGlyph(codepoint: Int): TtfGlyph {
        // STB 共享 fontInfo，因此持锁提取轮廓与参考 alpha 位图，耗时的 MSDF 光栅化在锁外执行。
        val work = synchronized(this) {
            check(!destroyed) { "TTF font has been destroyed" }
            val glyphIndex = STBTruetype.stbtt_FindGlyphIndex(fontInfo, codepoint)
            MemoryStack.stackPush().use { stack ->
                val advance = stack.mallocInt(1)
                val lsb = stack.mallocInt(1)
                STBTruetype.stbtt_GetGlyphHMetrics(fontInfo, glyphIndex, advance, lsb)
                val glyphAdvance = advance[0] * scale
                if (glyphIndex == 0) {
                    return TtfGlyph.Missing(glyphAdvance)
                }

                val x0 = stack.mallocInt(1)
                val y0 = stack.mallocInt(1)
                val x1 = stack.mallocInt(1)
                val y1 = stack.mallocInt(1)
                STBTruetype.stbtt_GetGlyphBitmapBox(fontInfo, glyphIndex, scale, scale, x0, y0, x1, y1)
                val boxWidth = x1[0] - x0[0]
                val boxHeight = y1[0] - y0[0]
                if (boxWidth <= 0 || boxHeight <= 0) {
                    return TtfGlyph.Empty(glyphAdvance)
                }

                val path = MsdfGlyphGenerator.createPath(fontInfo, glyphIndex)
                    ?: return TtfGlyph.Empty(glyphAdvance)

                val glyphWidth = boxWidth + padding * 2
                val glyphHeight = boxHeight + padding * 2
                val xOffset = x0[0] - padding
                val yOffset = y0[0] - padding
                val alphaPixels = MemoryUtil.memCalloc(glyphWidth * glyphHeight)
                try {
                    alphaPixels.position(padding * glyphWidth + padding)
                    STBTruetype.stbtt_MakeGlyphBitmap(
                        fontInfo, alphaPixels, boxWidth, boxHeight, glyphWidth, scale, scale, glyphIndex
                    )
                    alphaPixels.position(0)
                    GlyphWork(path, alphaPixels, glyphWidth, glyphHeight, xOffset, yOffset, glyphAdvance)
                } catch (failure: Throwable) {
                    MemoryUtil.memFree(alphaPixels)
                    throw failure
                }
            }
        }

        try {
            val msdfPixels = MsdfGlyphGenerator.generate(
                work.path, scale, work.width, work.height, work.xOffset, work.yOffset, work.alphaPixels
            )
            return TtfGlyph.Rasterized(
                msdfPixels, work.alphaPixels, work.width, work.height,
                work.xOffset, work.yOffset, work.advance
            )
        } catch (failure: Throwable) {
            MemoryUtil.memFree(work.alphaPixels)
            throw failure
        }
    }

    /**
     * 生成缺字占位字形：一个“口”字形方框，供字形尚未上传或字体缺失该字形时渲染。
     *
     * 尺寸由字体 ascent 推导。轮廓交给与普通字形相同的 MSDF 生成器，特效覆盖率单独保存。
     */
    internal fun generateFallbackGlyph(): TtfGlyph.Rasterized {
        val ascent = maxOf(pixelAscent.roundToInt(), 1)
        val boxHeight = maxOf(3, (ascent * FALLBACK_HEIGHT_RATIO).roundToInt())
        val boxWidth = maxOf(3, (boxHeight * FALLBACK_WIDTH_RATIO).roundToInt())
        // 笔画不能太细（缩放后会消失），也不能填满方框（环会退化成实心块）。
        val maxStroke = maxOf(1, (minOf(boxWidth, boxHeight) - 1) / 2)
        val stroke = (boxHeight * FALLBACK_STROKE_RATIO).roundToInt().coerceIn(1, maxStroke)

        val bitmapWidth = boxWidth + padding * 2
        val bitmapHeight = boxHeight + padding * 2
        val xOffset = -padding
        val yOffset = -boxHeight - padding

        val msdfPixels = MsdfGlyphGenerator.generateFallback(boxWidth, boxHeight, stroke, padding)
        val alphaPixels = try {
            MemoryUtil.memCalloc(bitmapWidth * bitmapHeight)
        } catch (failure: Throwable) {
            MemoryUtil.memFree(msdfPixels)
            throw failure
        }

        val halfWidth = boxWidth / 2.0
        val halfHeight = boxHeight / 2.0
        val centerX = halfWidth
        val centerY = -halfHeight
        val innerHalfWidth = maxOf(halfWidth - stroke, 0.0)
        val innerHalfHeight = maxOf(halfHeight - stroke, 0.0)

        for (row in 0 until bitmapHeight) {
            val localY = yOffset + row + 0.5
            for (column in 0 until bitmapWidth) {
                val localX = xOffset + column + 0.5
                val distance = ringDistance(
                    localX - centerX, localY - centerY,
                    halfWidth, halfHeight, innerHalfWidth, innerHalfHeight
                )
                alphaPixels.put(
                    row * bitmapWidth + column,
                    ((0.5 - distance).coerceIn(0.0, 1.0) * 255.0).toInt().toByte()
                )
            }
        }

        // advance 只作兜底：TtfFontLoader 对外会换成目标字符自身的步进宽度。
        return TtfGlyph.Rasterized(
            msdfPixels,
            alphaPixels,
            bitmapWidth,
            bitmapHeight,
            xOffset,
            yOffset,
            (boxWidth + stroke).toFloat()
        )
    }

    @Synchronized
    fun getAdvance(codepoint: Int): Float {
        check(!destroyed) { "TTF font has been destroyed" }
        val glyphIndex = STBTruetype.stbtt_FindGlyphIndex(fontInfo, codepoint)
        return MemoryStack.stackPush().use { stack ->
            val advance = stack.mallocInt(1)
            val lsb = stack.mallocInt(1)
            STBTruetype.stbtt_GetGlyphHMetrics(fontInfo, glyphIndex, advance, lsb)
            advance[0] * scale
        }
    }

    @Synchronized
    fun destroy() {
        if (destroyed) return
        destroyed = true
        MemoryUtil.memFree(fontData)
    }

    private class GlyphWork(
        val path: Path2D.Double,
        val alphaPixels: ByteBuffer,
        val width: Int,
        val height: Int,
        val xOffset: Int,
        val yOffset: Int,
        val advance: Float
    )
}

/** 矩形环（“口”字框）的有符号距离，墨迹内为负。 */
private fun ringDistance(
    x: Double, y: Double, halfWidth: Double, halfHeight: Double, innerHalfWidth: Double, innerHalfHeight: Double
): Double = maxOf(boxDistance(x, y, halfWidth, halfHeight), -boxDistance(x, y, innerHalfWidth, innerHalfHeight))

/** 矩形有符号距离，内部为负。 */
private fun boxDistance(x: Double, y: Double, halfWidth: Double, halfHeight: Double): Double {
    val qx = abs(x) - halfWidth
    val qy = abs(y) - halfHeight
    return hypot(maxOf(qx, 0.0), maxOf(qy, 0.0)) + minOf(maxOf(qx, qy), 0.0)
}
