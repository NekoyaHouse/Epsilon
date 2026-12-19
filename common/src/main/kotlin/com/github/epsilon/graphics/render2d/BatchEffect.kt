package com.github.epsilon.graphics.render2d

import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.text.TextGlitchEffect
import com.mojang.blaze3d.buffers.Std140Builder
import net.minecraft.client.renderer.DynamicGpuDataStorage
import java.nio.ByteBuffer

/** Large or animated parameters shared across a contiguous instance range. */
internal sealed class BatchEffect(val name: String, private val bytes: Int) : DynamicGpuDataStorage.DynamicGpuData {
    fun upload() = LuminRenderSystem.writeDynamicUniform(name, "Lumin $name", bytes, 4, this)

    data class Glitch(val effect: TextGlitchEffect) : BatchEffect("GlitchData", 64) {
        override fun write(buffer: ByteBuffer) {
            val color = effect.neonColor
            val time = (System.nanoTime() % 1_024_000_000_000L) / 1_000_000_000f
            Std140Builder.intoBuffer(buffer)
                .putVec4(effect.chromaticX, effect.chromaticY, effect.glowRadius, effect.glowIntensity)
                .putVec4(effect.sliceHeight, effect.sliceAmount, effect.glitchStrength, effect.scanlineStrength)
                .putVec4(color.red / 255f, color.green / 255f, color.blue / 255f, effect.noiseStrength)
                .putVec4(time, 0f, 0f, 0f)
        }
    }

    class Segments(val shadow: Render2DCommand.SegmentedShadow, val count: Int) :
        BatchEffect("SegmentedShadowUniforms", (2 + 3 * 64) * 16) {
        override fun write(buffer: ByteBuffer) {
            val color = shadow.color
            val builder = Std140Builder.intoBuffer(buffer)
                .putVec4(color.red / 255f, color.green / 255f, color.blue / 255f, color.alpha / 255f)
                .putVec4(shadow.blurRadius, count.toFloat(), 0f, 0f)
            val rects = shadow.segmentRects
            for (i in 0 until 64) {
                val j = i * 4
                if (i < count) builder.putVec4(rects[j], rects[j + 1], maxOf(0f, rects[j + 2]), maxOf(0f, rects[j + 3]))
                else builder.putVec4(0f, 0f, 0f, 0f)
            }
            for (i in 0 until 64) builder.putVec4(shadow.segmentRadii.getOrNull(i)?.coerceAtLeast(0f) ?: 0f, 0f, 0f, 0f)
            val colors = shadow.segmentColors
            for (i in 0 until 64) {
                val j = i * 3
                if (colors != null && j + 2 < colors.size) builder.putVec4(colors[j], colors[j + 1], colors[j + 2], 1f)
                else builder.putVec4(color.red / 255f, color.green / 255f, color.blue / 255f, 1f)
            }
        }
    }
}
