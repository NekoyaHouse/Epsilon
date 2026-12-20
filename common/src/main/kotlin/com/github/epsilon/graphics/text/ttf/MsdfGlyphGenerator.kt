package com.github.epsilon.graphics.text.ttf

import io.github.slmpc.msdfgen.Msdf
import io.github.slmpc.msdfgen.Shape
import org.lwjgl.stb.STBTTFontinfo
import org.lwjgl.stb.STBTruetype
import org.lwjgl.system.MemoryUtil
import java.nio.ByteBuffer
import kotlin.math.roundToInt

internal object MsdfGlyphGenerator {
    // 与 ui_font_texture.glsl 的 EPSILON_MSDF_PIXEL_RANGE 保持一致；轮廓两侧各覆盖四个 atlas 像素。
    private const val PIXEL_RANGE = 8.0

    // 仅统计与 STB 覆盖率偏差超过 0.25 个图集像素的明确误判，避免把边缘抗锯齿差异当成绕向错误。
    private const val OPAQUE_MIN_MEDIAN = 136
    private const val TRANSPARENT_MAX_MEDIAN = 119

    /** Copy the native STB outline into an independent shape before MSDF rasterization. */
    fun createShape(fontInfo: STBTTFontinfo, glyphIndex: Int): Shape? {
        val vertices = STBTruetype.stbtt_GetGlyphShape(fontInfo, glyphIndex) ?: return null
        val shape = Shape()
        try {
            var contour: Shape.Contour? = null
            var x = 0.0
            var y = 0.0
            var startX = 0.0
            var startY = 0.0
            for (index in 0 until vertices.remaining()) {
                val vertex = vertices[index]
                val nextX = vertex.x().toDouble()
                val nextY = vertex.y().toDouble()
                when (vertex.type()) {
                    STBTruetype.STBTT_vmove -> {
                        contour?.line(x, y, startX, startY)
                        contour = shape.addContour()
                        startX = nextX
                        startY = nextY
                    }

                    STBTruetype.STBTT_vline -> checkNotNull(contour).line(x, y, nextX, nextY)
                    STBTruetype.STBTT_vcurve -> checkNotNull(contour).quadratic(
                        x, y, vertex.cx().toDouble(), vertex.cy().toDouble(), nextX, nextY
                    )

                    STBTruetype.STBTT_vcubic -> checkNotNull(contour).cubic(
                        x, y, vertex.cx().toDouble(), vertex.cy().toDouble(),
                        vertex.cx1().toDouble(), vertex.cy1().toDouble(), nextX, nextY
                    )

                    else -> error("Unsupported STB glyph vertex type: ${vertex.type()}")
                }
                x = nextX
                y = nextY
            }
            contour?.line(x, y, startX, startY)
        } finally {
            STBTruetype.stbtt_FreeShape(fontInfo, vertices)
        }
        return shape
    }

    fun generate(
        shape: Shape, scale: Float, width: Int, height: Int,
        xOffset: Int, yOffset: Int, alphaReference: ByteBuffer
    ): ByteBuffer? {
        if (width <= 0 || height <= 0) return null
        val overlapping = render(shape, width, height, scale.toDouble(), xOffset, yOffset, true)
        val overlappingErrors = coverageMismatch(overlapping, alphaReference, width * height)
        if (overlappingErrors == 0) return overlapping

        // 少数图标字体将轮廓反向存储，或把重叠轮廓写成了相反绕向。以 STB 的实际覆盖率作参照，
        // 仅在原绕向出现明显误填时尝试嵌套轮廓归一化，并保留误差更小的结果。
        val normalized = try {
            render(shape, width, height, scale.toDouble(), xOffset, yOffset, false)
        } catch (failure: Throwable) {
            MemoryUtil.memFree(overlapping)
            throw failure
        }
        return if (coverageMismatch(normalized, alphaReference, width * height) < overlappingErrors) {
            MemoryUtil.memFree(overlapping)
            normalized
        } else {
            MemoryUtil.memFree(normalized)
            overlapping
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
            1.0, -padding, -boxHeight - padding, false
        )
    }

    private fun render(
        shape: Shape, width: Int, height: Int, scale: Double, xOffset: Int, yOffset: Int,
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
                for (column in 0 until width) {
                    val sourceIndex = ((height - row - 1) * width + column) * 3
                    val targetIndex = (row * width + column) * 4
                    for (channel in 0..2) {
                        output.put(
                            targetIndex + channel,
                            (source[sourceIndex + channel].coerceIn(0f, 1f) * 255f).roundToInt().toByte()
                        )
                    }
                    output.put(targetIndex + 3, 0xFF.toByte())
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
