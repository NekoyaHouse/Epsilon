package com.github.epsilon.graphics.render2d

import com.github.epsilon.graphics.text.TextGlitchEffect
import com.github.epsilon.graphics.text.ttf.TtfFontLoader
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.ItemStack
import java.awt.Color

internal sealed interface Render2DCommand {

    val layer: Int

    val sequence: Long

    val bounds: Render2DBounds

    val scissor: Render2DScissor?

    data class Shadow(
        override val layer: Int,
        override val sequence: Long,
        override val bounds: Render2DBounds,
        override val scissor: Render2DScissor?,
        val radiusTopLeft: Float,
        val radiusTopRight: Float,
        val radiusBottomRight: Float,
        val radiusBottomLeft: Float,
        val blurRadius: Float,
        val color: Color,
    ) : Render2DCommand

    data class SegmentedShadow(
        override val layer: Int,
        override val sequence: Long,
        override val bounds: Render2DBounds,
        override val scissor: Render2DScissor?,
        val radiusTopLeft: Float,
        val radiusTopRight: Float,
        val radiusBottomRight: Float,
        val radiusBottomLeft: Float,
        val blurRadius: Float,
        val color: Color,
        val segmentRects: FloatArray,
        val segmentRadii: FloatArray,
        val segmentColors: FloatArray?,
        val segmentCount: Int,
    ) : Render2DCommand

    data class RoundRect(
        override val layer: Int,
        override val sequence: Long,
        override val bounds: Render2DBounds,
        override val scissor: Render2DScissor?,
        val radiusTopLeft: Float,
        val radiusTopRight: Float,
        val radiusBottomRight: Float,
        val radiusBottomLeft: Float,
        val topLeft: Color,
        val bottomLeft: Color,
        val bottomRight: Color,
        val topRight: Color,
    ) : Render2DCommand

    data class RoundRectOutline(
        override val layer: Int,
        override val sequence: Long,
        override val bounds: Render2DBounds,
        override val scissor: Render2DScissor?,
        val radiusTopLeft: Float,
        val radiusTopRight: Float,
        val radiusBottomRight: Float,
        val radiusBottomLeft: Float,
        val outlineWidth: Float,
        val color: Color,
    ) : Render2DCommand

    data class Rect(
        override val layer: Int,
        override val sequence: Long,
        override val bounds: Render2DBounds,
        override val scissor: Render2DScissor?,
        val topLeft: Color,
        val bottomLeft: Color,
        val bottomRight: Color,
        val topRight: Color,
        val antialias: Boolean = true,
    ) : Render2DCommand

    data class Triangle(
        override val layer: Int,
        override val sequence: Long,
        override val bounds: Render2DBounds,
        override val scissor: Render2DScissor?,
        val centerX: Float,
        val centerY: Float,
        val size: Float,
        val progress: Float,
        val color: Color,
    ) : Render2DCommand

    data class FilledTriangle(
        override val layer: Int,
        override val sequence: Long,
        override val bounds: Render2DBounds,
        override val scissor: Render2DScissor?,
        val x1: Float,
        val y1: Float,
        val x2: Float,
        val y2: Float,
        val x3: Float,
        val y3: Float,
        val color: Color,
    ) : Render2DCommand

    data class Arc(
        override val layer: Int,
        override val sequence: Long,
        override val bounds: Render2DBounds,
        override val scissor: Render2DScissor?,
        val centerX: Float,
        val centerY: Float,
        val radius: Float,
        val strokeWidth: Float,
        val startDegrees: Float,
        val sweepDegrees: Float,
        val roundCap: Boolean,
        val gradientRotationDegrees: Float,
        val startColor: Color,
        val middleColor: Color,
        val endColor: Color,
    ) : Render2DCommand

    /** 只保存物品快照；模型、动画和图集 UV 在每次提交前重新解析。 */
    data class Item(
        override val layer: Int,
        override val sequence: Long,
        override val bounds: Render2DBounds,
        override val scissor: Render2DScissor?,
        val stack: ItemStack,
        val color: Color,
        val owner: LivingEntity?,
        val seed: Int,
        val decorations: Boolean,
        val countText: String?,
        val animated: Boolean,
    ) : Render2DCommand

    data class Texture(
        override val layer: Int,
        override val sequence: Long,
        override val bounds: Render2DBounds,
        override val scissor: Render2DScissor?,
        val texture: Render2DTexture,
        val radiusTopLeft: Float,
        val radiusTopRight: Float,
        val radiusBottomRight: Float,
        val radiusBottomLeft: Float,
        val u0: Float,
        val v0: Float,
        val u1: Float,
        val v1: Float,
        val color: Color,
        val originX: Float,
        val originY: Float,
        val rotationDegrees: Float,
        val premultipliedAlpha: Boolean = false,
    ) : Render2DCommand

    data class Text(
        override val layer: Int,
        override val sequence: Long,
        override val bounds: Render2DBounds,
        override val scissor: Render2DScissor?,
        val text: String,
        val x: Float,
        val y: Float,
        val fontSize: Float,
        val color: Color,
        val fontLoader: TtfFontLoader?,
        val originX: Float,
        val originY: Float,
        val rotationDegrees: Float,
    ) : Render2DCommand

    data class GradientText(
        override val layer: Int,
        override val sequence: Long,
        override val bounds: Render2DBounds,
        override val scissor: Render2DScissor?,
        val text: String,
        val x: Float,
        val y: Float,
        val fontSize: Float,
        val startColor: Color,
        val endColor: Color,
        val fontLoader: TtfFontLoader?,
    ) : Render2DCommand

    data class BlurText(
        override val layer: Int,
        override val sequence: Long,
        override val bounds: Render2DBounds,
        override val scissor: Render2DScissor?,
        val text: String,
        val x: Float,
        val y: Float,
        val fontSize: Float,
        val color: Color,
        val blurRadius: Float,
        val intensity: Int,
        val fontLoader: TtfFontLoader?,
    ) : Render2DCommand

    data class GlitchText(
        override val layer: Int,
        override val sequence: Long,
        override val bounds: Render2DBounds,
        override val scissor: Render2DScissor?,
        val text: String,
        val x: Float,
        val y: Float,
        val fontSize: Float,
        val color: Color,
        val effect: TextGlitchEffect,
        val fontLoader: TtfFontLoader?,
    ) : Render2DCommand

}
