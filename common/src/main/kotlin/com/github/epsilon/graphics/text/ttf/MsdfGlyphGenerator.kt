package com.github.epsilon.graphics.text.ttf

import io.github.slmpc.msdfgen.Msdf
import io.github.slmpc.msdfgen.Shape
import org.lwjgl.stb.STBTTFontinfo
import org.lwjgl.stb.STBTruetype
import org.lwjgl.system.MemoryUtil
import java.awt.geom.Area
import java.awt.geom.Path2D
import java.awt.geom.PathIterator
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.roundToInt

internal object MsdfGlyphGenerator {
    // 与 ui_instance.fsh 的 msdfCoverage 保持一致，轮廓两侧各覆盖四个图集像素。
    const val PIXEL_RANGE = 8.0

    // 半距 4px + 2px 线性采样/粗体安全边；模糊与 glitch 在着色器侧外扩顶点并裁剪 UV，无需更大留白。
    const val MSDF_PADDING = 6

    // 仅统计与 STB 覆盖率偏差超过 0.25 个图集像素的明确误判，避免把边缘抗锯齿差异当成绕向错误。
    private const val OPAQUE_MIN_MEDIAN = 136
    private const val TRANSPARENT_MAX_MEDIAN = 119

    // Area 求交时可能在同一交点间留下极短线段。按字体单位合并，避免 MSDF 将其当成独立拐角。
    private const val INTERSECTION_EPSILON = 1e-3

    /** 保留原始曲线和 TrueType 非零绕组规则，释放 STB 顶点后仍可重建填充边界。 */
    fun createPath(fontInfo: STBTTFontinfo, glyphIndex: Int): Path2D.Double? {
        val vertices = STBTruetype.stbtt_GetGlyphShape(fontInfo, glyphIndex) ?: return null
        try {
            val count = vertices.remaining()
            if (count == 0) return null
            val path = Path2D.Double(Path2D.WIND_NON_ZERO, count)
            for (index in 0 until count) {
                val vertex = vertices[index]
                val x = vertex.x().toDouble()
                val y = vertex.y().toDouble()
                when (vertex.type()) {
                    STBTruetype.STBTT_vmove -> {
                        if (index > 0) path.closePath()
                        path.moveTo(x, y)
                    }

                    STBTruetype.STBTT_vline -> path.lineTo(x, y)
                    STBTruetype.STBTT_vcurve -> path.quadTo(vertex.cx().toDouble(), vertex.cy().toDouble(), x, y)
                    STBTruetype.STBTT_vcubic -> path.curveTo(
                        vertex.cx().toDouble(), vertex.cy().toDouble(),
                        vertex.cx1().toDouble(), vertex.cy1().toDouble(), x, y
                    )

                    else -> error("Unsupported STB glyph vertex type: ${vertex.type()}")
                }
            }
            path.closePath()
            return path
        } finally {
            STBTruetype.stbtt_FreeShape(fontInfo, vertices)
        }
    }

    private fun java.awt.Shape.toMsdfShape(): Shape {
        val shape = Shape()
        val iterator = getPathIterator(null)
        val coords = DoubleArray(6)
        lateinit var contour: Shape.Contour
        var startX = 0.0
        var startY = 0.0
        var x = 0.0
        var y = 0.0
        while (!iterator.isDone) {
            val type = iterator.currentSegment(coords)
            iterator.next()
            val end = when (type) {
                PathIterator.SEG_QUADTO -> 2
                PathIterator.SEG_CUBICTO -> 4
                else -> 0
            }
            val nextX = if (type == PathIterator.SEG_CLOSE) startX else coords[end]
            val nextY = if (type == PathIterator.SEG_CLOSE) startY else coords[end + 1]
            if (type == PathIterator.SEG_LINETO &&
                abs(nextX - x) < INTERSECTION_EPSILON && abs(nextY - y) < INTERSECTION_EPSILON
            ) continue
            when (type) {
                PathIterator.SEG_MOVETO -> {
                    contour = shape.addContour()
                    startX = nextX
                    startY = nextY
                }

                PathIterator.SEG_LINETO, PathIterator.SEG_CLOSE -> contour.line(x, y, nextX, nextY)
                PathIterator.SEG_QUADTO -> contour.quadratic(x, y, coords[0], coords[1], nextX, nextY)
                PathIterator.SEG_CUBICTO -> contour.cubic(
                    x, y, coords[0], coords[1], coords[2], coords[3], nextX, nextY
                )
            }
            x = nextX
            y = nextY
        }
        return shape
    }

    fun generate(
        path: Path2D.Double,
        scale: Float,
        width: Int,
        height: Int,
        xOffset: Int,
        yOffset: Int,
        alphaReference: ByteBuffer
    ): ByteBuffer {
        val shape = path.toMsdfShape()
        var best = render(shape, width, height, scale.toDouble(), xOffset, yOffset, preserveOverlaps = true)
        try {
            var errors = coverageMismatch(best, alphaReference, width * height)
            if (errors == 0) return best

            fun consider(candidate: Shape, preserveOverlaps: Boolean) {
                val pixels = render(candidate, width, height, scale.toDouble(), xOffset, yOffset, preserveOverlaps)
                val count = coverageMismatch(pixels, alphaReference, width * height)
                if (count < errors) {
                    MemoryUtil.memFree(best)
                    best = pixels
                    errors = count
                } else {
                    MemoryUtil.memFree(pixels)
                }
            }

            // 先处理反向存储的图标。若仍误填，合并自相交轮廓，避免 Jura 的 M、N 在折角处漏墨。
            consider(shape, preserveOverlaps = false)
            if (errors > 0) consider(Area(path).toMsdfShape(), preserveOverlaps = true)
            return best
        } catch (failure: Throwable) {
            MemoryUtil.memFree(best)
            throw failure
        }
    }

    fun generateFallback(boxWidth: Int, boxHeight: Int, stroke: Int, padding: Int): ByteBuffer {
        val shape = Shape()
        shape.addRectangle(0.0, 0.0, boxWidth.toDouble(), boxHeight.toDouble())
        shape.addRectangle(
            stroke.toDouble(), stroke.toDouble(),
            (boxWidth - stroke).toDouble(), (boxHeight - stroke).toDouble()
        )
        return render(
            shape, boxWidth + padding * 2, boxHeight + padding * 2,
            1.0, -padding, -boxHeight - padding, preserveOverlaps = false
        )
    }

    private fun render(
        shape: Shape,
        width: Int,
        height: Int,
        scale: Double,
        xOffset: Int,
        yOffset: Int,
        preserveOverlaps: Boolean
    ): ByteBuffer {
        val halfRange = PIXEL_RANGE * 0.5 / scale
        val transform =
            Msdf.Transform(scale, scale, -xOffset / scale, (yOffset + height) / scale, -halfRange, halfRange)
        val source = if (preserveOverlaps) {
            Msdf.generateOverlapping(shape, width, height, transform)
        } else {
            Msdf.generate(shape, width, height, transform)
        }
        val output = MemoryUtil.memAlloc(width * height * 4)
        try {
            for (row in 0 until height) {
                val srcRow = (height - row - 1) * width
                val dstRow = row * width
                for (column in 0 until width) {
                    val src = (srcRow + column) * 3
                    val dst = (dstRow + column) * 4
                    output.put(dst, (source[src].coerceIn(0f, 1f) * 255f).roundToInt().toByte())
                    output.put(dst + 1, (source[src + 1].coerceIn(0f, 1f) * 255f).roundToInt().toByte())
                    output.put(dst + 2, (source[src + 2].coerceIn(0f, 1f) * 255f).roundToInt().toByte())
                    output.put(dst + 3, 0xFF.toByte())
                }
            }
            return output
        } catch (failure: Throwable) {
            MemoryUtil.memFree(output)
            throw failure
        }
    }

    private fun coverageMismatch(pixels: ByteBuffer, alpha: ByteBuffer, pixelCount: Int): Int {
        var mismatches = 0
        for (pixel in 0 until pixelCount) {
            val rgba = pixel * 4
            val red = pixels.get(rgba).toInt() and 0xFF
            val green = pixels.get(rgba + 1).toInt() and 0xFF
            val blue = pixels.get(rgba + 2).toInt() and 0xFF
            val median = maxOf(minOf(red, green), minOf(maxOf(red, green), blue))
            val reference = alpha.get(pixel).toInt() and 0xFF
            if ((reference == 0 && median >= OPAQUE_MIN_MEDIAN) ||
                (reference == 0xFF && median <= TRANSPARENT_MAX_MEDIAN)
            ) {
                mismatches++
            }
        }
        return mismatches
    }

    private fun Shape.addRectangle(left: Double, bottom: Double, right: Double, top: Double) {
        val contour = addContour()
        contour.line(left, bottom, right, bottom)
        contour.line(right, bottom, right, top)
        contour.line(right, top, left, top)
        contour.line(left, top, left, bottom)
    }
}
