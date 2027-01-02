package com.github.epsilon.graphics.text

import java.awt.Color

/** 文本故障（glitch）效果参数；所有数值在构造时完成有限性校验与范围钳制。 */
@ConsistentCopyVisibility
data class TextGlitchEffect private constructor(
    val chromaticX: Float,
    val chromaticY: Float,
    val glowRadius: Float,
    val glowIntensity: Float,
    val sliceHeight: Float,
    val sliceAmount: Float,
    val glitchStrength: Float,
    val scanlineStrength: Float,
    val neonColor: Color,
    val noiseStrength: Float
) {

    fun requiredPadding(): Float {
        val chromaticPadding = maxOf(chromaticX, chromaticY) * 1.5f
        val glitchPadding = sliceAmount * glitchStrength
        return maxOf(glowRadius, maxOf(chromaticPadding, glitchPadding)) + 2.0f
    }

    companion object {
        operator fun invoke(
            chromaticX: Float,
            chromaticY: Float,
            glowRadius: Float,
            glowIntensity: Float,
            sliceHeight: Float,
            sliceAmount: Float,
            glitchStrength: Float,
            scanlineStrength: Float,
            neonColor: Color?,
            noiseStrength: Float
        ): TextGlitchEffect = TextGlitchEffect(
            chromaticX = clampFinite(chromaticX, 0.0f, 12.0f),
            chromaticY = clampFinite(chromaticY, 0.0f, 12.0f),
            glowRadius = clampFinite(glowRadius, 0.0f, 20.0f),
            glowIntensity = clampFinite(glowIntensity, 0.0f, 5.0f),
            sliceHeight = clampFinite(sliceHeight, 1.0f, 64.0f),
            sliceAmount = clampFinite(sliceAmount, 0.0f, 20.0f),
            glitchStrength = clampFinite(glitchStrength, 0.0f, 1.0f),
            scanlineStrength = clampFinite(scanlineStrength, 0.0f, 1.0f),
            neonColor = neonColor ?: Color.CYAN,
            noiseStrength = clampFinite(noiseStrength, 0.0f, 1.0f)
        )

        private fun clampFinite(value: Float, min: Float, max: Float): Float {
            return if (value.isFinite()) value.coerceIn(min, max) else min
        }
    }
}
