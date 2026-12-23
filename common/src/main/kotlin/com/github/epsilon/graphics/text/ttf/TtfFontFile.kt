package com.github.epsilon.graphics.text.ttf

import com.github.epsilon.assets.resources.ResourceLocationUtils
import io.github.slmpc.msdfgen.Shape
import net.minecraft.resources.Identifier
import org.lwjgl.stb.STBTTFontinfo
import org.lwjgl.stb.STBTruetype
import org.lwjgl.system.MemoryStack
import org.lwjgl.system.MemoryUtil
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * 缺字占位框（口字形）的尺寸比例：高度取 ascent 的 2/3，宽度与笔画由高度推导。
 */
private const val FALLBACK_HEIGHT_RATIO = 2.0f / 3.0f
private const val FALLBACK_WIDTH_RATIO = 0.72f
private const val FALLBACK_STROKE_RATIO = 1.0f / 8.0f

/**
 * 占位框位图四周外扩的像素数，保住墨迹边缘之外的 MSDF 过渡带。
 */
private const val FALLBACK_PADDING = 16

class TtfFontFile private constructor(
    private val fontData: ByteBuffer,
    val atlasEmSize: Float,
    private val padding: Int,
    debugName: String
) {

    private val fontInfo: STBTTFontinfo = STBTTFontinfo.create()
    private var destroyed = false

    /** 1 em = 1 逻辑像素时的 FUnit -> 逻辑像素缩放系数，等价于 Skia/Skija 的 1 / unitsPerEm。 */
    val emScale: Float

    /** MSDF 图集采样分辨率下的 FUnit -> 图集像素缩放系数，等价于 atlasEmSize / unitsPerEm。 */
    val scale: Float

    /** 归一化到 1 em（fontSize = 1f）的垂直度量，乘以 fontSize 即得到与 Skija 一致的逻辑像素高度。 */
    val ascentEm: Float
    val descentEm: Float
    val lineGapEm: Float
    val fontHeightEm: Float

    /** 图集像素空间下的 ascent 与行高，供缺字占位框与原版字体替换按图集像素换算。 */
    val pixelAscent: Float
    val fontHeight: Float

    init {
        if (!STBTruetype.stbtt_InitFont(fontInfo, fontData)) {
            MemoryUtil.memFree(fontData)
            throw IllegalStateException("STB TrueType failed to load ttf font: $debugName")
        }

        require(atlasEmSize.isFinite() && atlasEmSize > 0.0f) {
            "atlasEmSize must be positive and finite: $atlasEmSize"
        }

        emScale = STBTruetype.stbtt_ScaleForMappingEmToPixels(fontInfo, 1.0f)
        scale = emScale * atlasEmSize

        var ascentEmValue = 0.0f
        var descentEmValue = 0.0f
        var lineGapEmValue = 0.0f
        var fontHeightEmValue = 0.0f
        val stack = MemoryStack.stackPush()
        try {
            val ascentBuf = stack.callocInt(1)
            val descentBuf = stack.callocInt(1)
            val lineGapBuf = stack.mallocInt(1)
            STBTruetype.stbtt_GetFontVMetrics(fontInfo, ascentBuf, descentBuf, lineGapBuf)

            val ascent = ascentBuf.get()
            val descent = descentBuf.get()
            val lineGap = lineGapBuf.get()

            ascentEmValue = ascent * emScale
            descentEmValue = -descent * emScale
            lineGapEmValue = lineGap * emScale
            fontHeightEmValue = (ascent - descent + lineGap) * emScale
        } finally {
            stack.close()
        }

        ascentEm = ascentEmValue
        descentEm = descentEmValue
        lineGapEm = lineGapEmValue
        fontHeightEm = fontHeightEmValue
        pixelAscent = ascentEm * atlasEmSize
        fontHeight = fontHeightEm * atlasEmSize
    }

    constructor(ttfFile: Identifier, atlasEmSize: Float, padding: Int) :
            this(ResourceLocationUtils.loadResource(ttfFile), atlasEmSize, padding, ttfFile.toString())

    constructor(ttfFile: Path, atlasEmSize: Float, padding: Int) :
            this(loadFontFile(ttfFile), atlasEmSize, padding, ttfFile.toString())

    fun generateGlyph(ch: Char): TtfGlyph {
        return generateGlyph(ch.code)
    }

    fun generateGlyph(codepoint: Int): TtfGlyph {
        val glyphIndex = synchronized(this) {
            check(!destroyed) { "TTF font has been destroyed" }
            STBTruetype.stbtt_FindGlyphIndex(fontInfo, codepoint)
        }
        return generateGlyphByIndex(glyphIndex)
    }

    fun generateGlyphByIndex(glyphIndex: Int): TtfGlyph {
        // STB uses the shared fontInfo, so copy its outline and alpha bitmap while holding the
        // font lock. MSDF rasterization only uses the copied Java shape and can run independently.
        val work = synchronized(this) {
            check(!destroyed) { "TTF font has been destroyed" }
            val stack = MemoryStack.stackPush()
            try {
                val x0 = stack.callocInt(1)
                val y0 = stack.callocInt(1)
                val x1 = stack.callocInt(1)
                val y1 = stack.callocInt(1)
                STBTruetype.stbtt_GetGlyphBitmapBox(fontInfo, glyphIndex, scale, scale, x0, y0, x1, y1)
                val advance = stack.callocInt(1)
                val lsb = stack.callocInt(1)
                STBTruetype.stbtt_GetGlyphHMetrics(fontInfo, glyphIndex, advance, lsb)
                val glyphAdvance = advance[0] * scale
                // 空格等无轮廓字形只保留步进，不创建空的 atlas 单元。
                if (x1[0] <= x0[0] || y1[0] <= y0[0]) {
                    return TtfGlyph(null, null, 0, 0, 0, 0, glyphAdvance)
                }

                val glyphWidth = x1[0] - x0[0] + padding * 2
                val glyphHeight = y1[0] - y0[0] + padding * 2
                val xOffset = x0[0] - padding
                val yOffset = y0[0] - padding
                val alphaPixels = MemoryUtil.memCalloc(glyphWidth * glyphHeight)
                try {
                    val bitmapWidth = stack.callocInt(1)
                    val bitmapHeight = stack.callocInt(1)
                    val bitmapX = stack.callocInt(1)
                    val bitmapY = stack.callocInt(1)
                    val bitmap = STBTruetype.stbtt_GetGlyphBitmap(
                        fontInfo, scale, scale, glyphIndex, bitmapWidth, bitmapHeight, bitmapX, bitmapY
                    )
                    try {
                        if (bitmap != null) {
                            val dstX = bitmapX[0] - xOffset
                            val dstY = bitmapY[0] - yOffset
                            for (row in 0 until bitmapHeight[0]) {
                                for (column in 0 until bitmapWidth[0]) {
                                    val targetX = column + dstX
                                    val targetY = row + dstY
                                    if (targetX in 0 until glyphWidth && targetY in 0 until glyphHeight) {
                                        alphaPixels.put(
                                            targetY * glyphWidth + targetX,
                                            bitmap.get(row * bitmapWidth[0] + column)
                                        )
                                    }
                                }
                            }
                        }
                    } finally {
                        if (bitmap != null) STBTruetype.stbtt_FreeBitmap(bitmap)
                    }
                    val shape = MsdfGlyphGenerator.createShape(fontInfo, glyphIndex)
                        ?: run {
                            MemoryUtil.memFree(alphaPixels)
                            return TtfGlyph(null, null, 0, 0, 0, 0, glyphAdvance)
                        }
                    GlyphWork(shape, alphaPixels, glyphWidth, glyphHeight, xOffset, yOffset, glyphAdvance)
                } catch (failure: Throwable) {
                    MemoryUtil.memFree(alphaPixels)
                    throw failure
                }
            } finally {
                stack.close()
            }
        }

        try {
            val msdfPixels = MsdfGlyphGenerator.generate(
                work.shape, scale, work.width, work.height, work.xOffset, work.yOffset, work.alphaPixels
            )
            return TtfGlyph(
                msdfPixels, work.alphaPixels, work.width, work.height,
                work.xOffset, work.yOffset, work.advance
            )
        } catch (failure: Throwable) {
            MemoryUtil.memFree(work.alphaPixels)
            throw failure
        }
    }

    private data class GlyphWork(
        val shape: Shape,
        val alphaPixels: ByteBuffer,
        val width: Int,
        val height: Int,
        val xOffset: Int,
        val yOffset: Int,
        val advance: Float
    )

    /**
     * 生成缺字占位字形：一个“口”字形方框，供字形尚未上传或字体缺失该字形时渲染。
     *
     * 尺寸由字体 ascent 推导。轮廓交给与普通字形相同的 MSDF 生成器，特效覆盖率单独保存。
     */
    fun generateFallbackGlyph(): TtfGlyph {
        val ascent = maxOf(pixelAscent.roundToInt(), 1)
        val boxHeight = maxOf(3, (ascent * FALLBACK_HEIGHT_RATIO).roundToInt())
        val boxWidth = maxOf(3, (boxHeight * FALLBACK_WIDTH_RATIO).roundToInt())
        // 笔画不能太细（缩放后会消失），也不能填满方框（环会退化成实心块）。
        val maxStroke = maxOf(1, (minOf(boxWidth, boxHeight) - 1) / 2)
        val stroke = (boxHeight * FALLBACK_STROKE_RATIO).roundToInt().coerceIn(1, maxStroke)

        val bitmapWidth = boxWidth + FALLBACK_PADDING * 2
        val bitmapHeight = boxHeight + FALLBACK_PADDING * 2
        val xOffset = -FALLBACK_PADDING
        val yOffset = -boxHeight - FALLBACK_PADDING

        val msdfPixels = MsdfGlyphGenerator.generateFallback(boxWidth, boxHeight, stroke, FALLBACK_PADDING)
        val alphaPixels = MemoryUtil.memCalloc(bitmapWidth * bitmapHeight)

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
                val index = row * bitmapWidth + column
                alphaPixels.put(index, ((0.5 - distance).coerceIn(0.0, 1.0) * 255.0).toInt().toByte())
            }
        }

        // advance 只作兜底：TtfFontLoader 对外会换成目标字符自身的步进宽度。
        return TtfGlyph(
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
    fun getAdvance(ch: Char): Float {
        return getAdvance(ch.code)
    }

    @Synchronized
    fun getAdvance(codepoint: Int): Float {
        check(!destroyed) { "TTF font has been destroyed" }
        return getAdvanceLocked(STBTruetype.stbtt_FindGlyphIndex(fontInfo, codepoint))
    }

    @Synchronized
    fun getAdvanceByIndex(glyphIndex: Int): Float {
        check(!destroyed) { "TTF font has been destroyed" }
        return getAdvanceLocked(glyphIndex)
    }

    private fun getAdvanceLocked(glyphIndex: Int): Float {
        val stack = MemoryStack.stackPush()
        try {
            val advance = stack.callocInt(1)
            val lsb = stack.callocInt(1)
            STBTruetype.stbtt_GetGlyphHMetrics(fontInfo, glyphIndex, advance, lsb)
            return advance.get() * scale
        } finally {
            stack.close()
        }
    }

    @Synchronized
    fun getVisualHeight(sample: String?): Float {
        check(!destroyed) { "TTF font has been destroyed" }
        if (sample.isNullOrEmpty()) {
            return fontHeightEm
        }

        val stack = MemoryStack.stackPush()
        try {
            val x0 = stack.mallocInt(1)
            val y0 = stack.mallocInt(1)
            val x1 = stack.mallocInt(1)
            val y1 = stack.mallocInt(1)
            var minY = Int.MAX_VALUE
            var maxY = Int.MIN_VALUE

            var i = 0
            while (i < sample.length) {
                val codepoint = Character.codePointAt(sample, i)
                i += Character.charCount(codepoint)
                if (Character.isWhitespace(codepoint)) {
                    continue
                }

                val glyphIndex = STBTruetype.stbtt_FindGlyphIndex(fontInfo, codepoint)
                if (glyphIndex == 0) {
                    continue
                }

                STBTruetype.stbtt_GetGlyphBitmapBox(fontInfo, glyphIndex, scale, scale, x0, y0, x1, y1)
                if (y1.get(0) <= y0.get(0)) {
                    continue
                }

                minY = minOf(minY, y0.get(0))
                maxY = maxOf(maxY, y1.get(0))
            }

            return if (maxY > minY) (maxY - minY) / atlasEmSize else fontHeightEm
        } finally {
            stack.close()
        }
    }

    @Synchronized
    fun destroy() {
        if (destroyed) return
        destroyed = true
        MemoryUtil.memFree(fontData)
    }

}

private fun loadFontFile(path: Path): ByteBuffer {
    try {
        val bytes = Files.readAllBytes(path)
        val buffer = MemoryUtil.memAlloc(bytes.size)
        buffer.put(bytes)
        buffer.flip()
        return buffer
    } catch (e: IOException) {
        throw RuntimeException("Failed to read font file: $path", e)
    }
}

/**
 * 矩形环（“口”字框）的有符号距离，墨迹内为负。
 */
private fun ringDistance(
    x: Double, y: Double, halfWidth: Double, halfHeight: Double,
    innerHalfWidth: Double, innerHalfHeight: Double
): Double {
    return maxOf(boxDistance(x, y, halfWidth, halfHeight), -boxDistance(x, y, innerHalfWidth, innerHalfHeight))
}

/**
 * 矩形有符号距离，内部为负。
 */
private fun boxDistance(x: Double, y: Double, halfWidth: Double, halfHeight: Double): Double {
    val qx = abs(x) - halfWidth
    val qy = abs(y) - halfHeight
    return hypot(maxOf(qx, 0.0), maxOf(qy, 0.0)) + minOf(maxOf(qx, qy), 0.0)
}
