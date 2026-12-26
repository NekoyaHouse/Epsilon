package com.github.epsilon.graphics.render2d

import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.graphics.text.ttf.TextLayoutCache
import com.github.epsilon.graphics.text.ttf.TtfFontLoader

/**
 * CPU-only measurements.
 */
class TextMetrics {
    private val layouts = TextLayoutCache()

    fun getHeight(fontSize: Float, fontLoader: TtfFontLoader = StaticFontLoader.DEFAULT_REGULAR): Float {
        if (!fontSize.isFinite() || fontSize <= 0.0f) return 0.0f
        return fontLoader.fontFile.fontHeightEm * fontLoader.getRenderScale() * fontSize
    }

    fun getWidth(text: String, fontSize: Float, fontLoader: TtfFontLoader = StaticFontLoader.DEFAULT_REGULAR): Float {
        if (text.isEmpty() || !fontSize.isFinite() || fontSize <= 0.0f) return 0.0f
        return layouts.baseWidth(text, fontLoader) * fontSize
    }
}
