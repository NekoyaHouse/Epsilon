package com.github.epsilon.graphics.text.minecraft

import com.github.epsilon.graphics.LuminRenderPipelines
import com.github.epsilon.graphics.text.GlyphDescriptor
import com.github.epsilon.graphics.text.GlyphEntry
import com.github.epsilon.graphics.text.ttf.TtfFontLoader
import com.github.epsilon.graphics.text.ttf.TtfGlyphAtlas
import com.github.epsilon.graphics.text.ttf.hasNoInk
import com.mojang.blaze3d.font.GlyphInfo
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.renderpearl.api.textures.GpuSampler
import com.mojang.renderpearl.api.textures.GpuTextureView
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiPipeline
import net.minecraft.client.gui.font.TextRenderable
import net.minecraft.client.gui.font.glyphs.BakedGlyph
import net.minecraft.client.renderer.rendertype.RenderSetup
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.network.chat.Style
import org.joml.Matrix4fc
import java.util.*

private fun extraThickness(bold: Boolean): Float = if (bold) 0.06f else 0.0f

private fun italicShear(relativeY: Float): Float = 1.0f - 0.25f * relativeY

class EpsilonFontGlyph private constructor(
    private val descriptor: GlyphDescriptor?,
    advance: Float,
    scale: Float
) : BakedGlyph {

    // 构造属性名 info 与 BakedGlyph.info() 冲突，改名为 glyphInfo，方法名保持 info()。
    private val glyphInfo: GlyphInfo = EpsilonGlyphInfo(advance)

    private val leftOffset: Float
    private val rightOffset: Float
    private val topOffset: Float
    private val bottomOffset: Float
    private val shearTop: Float
    private val shearBottom: Float

    init {
        if (descriptor != null) {
            leftOffset = descriptor.xOffset * scale
            rightOffset = leftOffset + descriptor.width * scale
            topOffset = EpsilonFontMetrics.MINECRAFT_BASELINE + descriptor.yOffset * scale
            bottomOffset = topOffset + descriptor.height * scale
            shearTop = italicShear(topOffset)
            shearBottom = italicShear(bottomOffset)
        } else {
            leftOffset = 0.0f
            rightOffset = 0.0f
            topOffset = 0.0f
            bottomOffset = 0.0f
            shearTop = 0.0f
            shearBottom = 0.0f
        }
    }

    override fun info(): GlyphInfo = glyphInfo

    override fun createGlyph(
        x: Float,
        y: Float,
        color: Int,
        shadowColor: Int,
        style: Style,
        boldOffset: Float,
        shadowOffset: Float
    ): TextRenderable.Styled? {
        val desc = descriptor ?: return null
        return GlyphInstance(this, desc, x, y, color, shadowColor, style, boldOffset, shadowOffset)
    }

    private fun left(x: Float, bold: Boolean, italic: Boolean): Float =
        x + leftOffset + (if (italic) minOf(shearTop, shearBottom) else 0.0f) - extraThickness(bold)

    private fun top(y: Float, bold: Boolean): Float =
        y + topOffset - extraThickness(bold)

    private fun right(x: Float, hasShadow: Boolean, shadowOffset: Float, bold: Boolean, italic: Boolean): Float =
        x + rightOffset +
                (if (hasShadow) shadowOffset else 0.0f) +
                (if (italic) maxOf(shearTop, shearBottom) else 0.0f) +
                extraThickness(bold)

    private fun bottom(y: Float, hasShadow: Boolean, shadowOffset: Float, bold: Boolean): Float =
        y + bottomOffset + (if (hasShadow) shadowOffset else 0.0f) + extraThickness(bold)

    private fun renderQuad(
        pose: Matrix4fc,
        buffer: VertexConsumer,
        uv: TtfGlyphAtlas.GlyphUV,
        x: Float,
        y: Float,
        z: Float,
        color: Int,
        bold: Boolean,
        italic: Boolean
    ) {
        val x0 = x + leftOffset
        val x1 = x + rightOffset
        val y0 = y + topOffset
        val y1 = y + bottomOffset
        val sTop = if (italic) shearTop else 0.0f
        val sBottom = if (italic) shearBottom else 0.0f
        val thickness = extraThickness(bold)

        buffer.addVertex(pose, x0 + sTop - thickness, y0 - thickness, z).setUv(uv.u0, uv.v0).setColor(color)
        buffer.addVertex(pose, x0 + sBottom - thickness, y1 + thickness, z).setUv(uv.u0, uv.v1).setColor(color)
        buffer.addVertex(pose, x1 + sBottom + thickness, y1 + thickness, z).setUv(uv.u1, uv.v1).setColor(color)
        buffer.addVertex(pose, x1 + sTop + thickness, y0 - thickness, z).setUv(uv.u1, uv.v0).setColor(color)
    }

    // 构造属性名 style 与 TextRenderable.Styled.style() 冲突，改名为 glyphStyle 并显式实现 style()。
    private data class GlyphInstance(
        val glyph: EpsilonFontGlyph,
        val descriptor: GlyphDescriptor,
        val x: Float,
        val y: Float,
        val color: Int,
        val shadowColor: Int,
        val glyphStyle: Style,
        val boldOffset: Float,
        val shadowOffset: Float
    ) : TextRenderable.Styled, EpsilonTextRenderable {

        private fun hasShadow(): Boolean = shadowColor != 0

        override fun render(pose: Matrix4fc, buffer: VertexConsumer, packedLightCoords: Int, flat: Boolean) {
            val bold = glyphStyle.isBold
            val italic = glyphStyle.isItalic
            val uv = descriptor.uv
            val zFighter = if (flat) 0.0f else 0.001f
            val depth: Float
            if (hasShadow()) {
                val sx = x + shadowOffset
                val sy = y + shadowOffset
                glyph.renderQuad(pose, buffer, uv, sx, sy, 0.0f, shadowColor, bold, italic)
                if (bold) {
                    glyph.renderQuad(pose, buffer, uv, sx + boldOffset, sy, zFighter, shadowColor, true, italic)
                }
                depth = if (flat) 0.0f else Font.SHADOW_DEPTH
            } else {
                depth = 0.0f
            }

            glyph.renderQuad(pose, buffer, uv, x, y, depth, color, bold, italic)
            if (bold) {
                glyph.renderQuad(pose, buffer, uv, x + boldOffset, y, depth + zFighter, color, true, italic)
            }
        }

        override fun renderType(displayMode: Font.DisplayMode): RenderType = renderTypeFor(descriptor.atlas)

        override fun textureView(): GpuTextureView = descriptor.atlas.texture.textureView

        override fun `epsilon$sampler`(): GpuSampler = descriptor.atlas.texture.sampler

        override fun guiPipeline(): GuiPipeline = LuminRenderPipelines.TTF_FONT_GUI

        override fun style(): Style = glyphStyle

        override fun left(): Float = glyph.left(x, glyphStyle.isBold, glyphStyle.isItalic)

        override fun top(): Float = glyph.top(y, glyphStyle.isBold)

        override fun right(): Float = glyph.right(x, hasShadow(), shadowOffset, glyphStyle.isBold, glyphStyle.isItalic)

        override fun activeRight(): Float = x + glyph.glyphInfo.getAdvance(glyphStyle.isBold)

        override fun bottom(): Float = glyph.bottom(y, hasShadow(), shadowOffset, glyphStyle.isBold)
    }

    // Kotlin 属性不能实现 Java getter（getAdvance 与 getAdvance() JVM 签名冲突），显式实现接口方法。
    private data class EpsilonGlyphInfo(val advanceValue: Float) : GlyphInfo {
        override fun getAdvance(): Float = advanceValue
        override fun getBoldOffset(): Float = EpsilonFontMetrics.BOLD_OFFSET
        override fun getShadowOffset(): Float = EpsilonFontMetrics.SHADOW_OFFSET
    }

    companion object {
        private const val ASCII_LIMIT = 128

        private val renderTypes: MutableMap<TtfGlyphAtlas, RenderType> = IdentityHashMap()
        private val asciiCache = arrayOfNulls<EpsilonFontGlyph>(ASCII_LIMIT)
        private val glyphCache = HashMap<Int, EpsilonFontGlyph>()
        private var cachedFont: TtfFontLoader? = null
        private var cachedAtlasRevision: Long = Long.MIN_VALUE

        private fun renderTypeFor(atlas: TtfGlyphAtlas): RenderType = renderTypes.getOrPut(atlas) {
            RenderType.create(
                "epsilon_ttf_text",
                RenderSetup.nonOitBuilder(LuminRenderPipelines.TTF_FONT)
                    .withTexture("Sampler0", atlas.textureId) { atlas.texture.sampler }
                    .createRenderSetup()
            )
        }

        internal fun clearCaches() {
            renderTypes.clear()
            asciiCache.fill(null)
            glyphCache.clear()
            cachedFont = null
            cachedAtlasRevision = Long.MIN_VALUE
        }

        private fun ensureCacheCurrent(font: TtfFontLoader) {
            if (cachedFont === font && cachedAtlasRevision == font.atlasRevision) return
            renderTypes.clear()
            asciiCache.fill(null)
            glyphCache.clear()
            cachedFont = font
            cachedAtlasRevision = font.atlasRevision
        }

        private fun getCached(codepoint: Int): EpsilonFontGlyph? {
            return if (codepoint in 0 until ASCII_LIMIT) asciiCache[codepoint] else glyphCache[codepoint]
        }

        private fun putCached(codepoint: Int, glyph: EpsilonFontGlyph): EpsilonFontGlyph {
            if (codepoint in 0 until ASCII_LIMIT) {
                asciiCache[codepoint] = glyph
            } else {
                glyphCache[codepoint] = glyph
            }
            return glyph
        }

        fun create(codepoint: Int): EpsilonFontGlyph? {
            if (!Character.isValidCodePoint(codepoint)) return null
            val font = EpsilonFontMetrics.font() ?: return null
            ensureCacheCurrent(font)
            getCached(codepoint)?.let { return it }

            val advance = EpsilonFontMetrics.advance(codepoint, Style.EMPTY, font)
            val scale = EpsilonFontMetrics.minecraftScale(font)

            if (hasNoInk(codepoint)) {
                return putCached(codepoint, EpsilonFontGlyph(null, advance, scale))
            }

            return when (val entry = font.getGlyphEntry(codepoint)) {
                is GlyphDescriptor -> putCached(codepoint, EpsilonFontGlyph(entry, advance, scale))
                GlyphEntry.Empty -> putCached(codepoint, EpsilonFontGlyph(null, advance, scale))
                GlyphEntry.Missing -> {
                    val fallback = font.getFallbackGlyph(codepoint)
                    val glyph = EpsilonFontGlyph(fallback, advance, scale)
                    if (fallback != null) putCached(codepoint, glyph) else glyph
                }

                null -> {
                    // 仅登记异步光栅化，不在逐字路径上反复 drain 或构造临时字符串。
                    font.requestCodepoint(codepoint)
                    EpsilonFontGlyph(font.getFallbackGlyph(codepoint), advance, scale)
                }
            }
        }
    }
}
