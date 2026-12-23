package com.github.epsilon.graphics.render2d

import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.graphics.text.ttf.TextLayoutCache
import com.github.epsilon.graphics.text.ttf.TtfFontLoader

data class GlyphInkBounds(val top: Float, val height: Float)

/** CPU-only measurements. */
class TextMetrics {
    private val layouts = TextLayoutCache()

    fun getGlyphInkBounds(
        text: String, fontSize: Float, fontLoader: TtfFontLoader = StaticFontLoader.defaultFont()
    ): GlyphInkBounds? {
        if (text.isEmpty() || !fontSize.isFinite() || fontSize <= 0.0f) return null
        fontLoader.checkAndLoadChars(text)
        val codepoint = Character.codePointAt(text, 0)
        val glyph = fontLoader.getGlyph(codepoint) ?: return null
        val fontScale = fontLoader.getRenderScale()
        val unitScale = fontScale / fontLoader.fontFile.atlasEmSize
        val top = fontLoader.fontFile.ascentEm * fontScale * fontSize + glyph.yOffset * unitScale * fontSize
        return GlyphInkBounds(top, glyph.height * unitScale * fontSize)
    }

    fun getHeight(fontSize: Float, fontLoader: TtfFontLoader = StaticFontLoader.defaultFont()): Float {
        if (!fontSize.isFinite() || fontSize <= 0.0f) return 0.0f
        return fontLoader.fontFile.fontHeightEm * fontLoader.getRenderScale() * fontSize
    }

    fun getWidth(text: String, fontSize: Float, fontLoader: TtfFontLoader = StaticFontLoader.defaultFont()): Float {
        if (text.isEmpty() || !fontSize.isFinite() || fontSize <= 0.0f) return 0.0f
        return layouts.baseWidth(text, fontLoader) * fontSize
    }
}
