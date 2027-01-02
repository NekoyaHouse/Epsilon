package com.github.epsilon.graphics.render2d

import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.graphics.text.ttf.TtfFontLoader

private const val WIDTH_CACHE_LIMIT = 256

/**
 * CPU-only measurements.
 */
class TextMetrics {

    private val widthCache = object : LinkedHashMap<WidthKey, Float>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<WidthKey, Float>): Boolean {
            return size > WIDTH_CACHE_LIMIT
        }
    }

    fun getHeight(fontSize: Float, fontLoader: TtfFontLoader = StaticFontLoader.DEFAULT_REGULAR): Float {
        if (!fontSize.isFinite() || fontSize <= 0.0f) return 0.0f
        return fontLoader.fontFile.fontHeightEm * fontSize
    }

    fun getWidth(text: String, fontSize: Float, fontLoader: TtfFontLoader = StaticFontLoader.DEFAULT_REGULAR): Float {
        if (text.isEmpty() || !fontSize.isFinite() || fontSize <= 0.0f) return 0.0f
        return baseWidth(text, fontLoader) * fontSize
    }

    private fun baseWidth(text: String, fontLoader: TtfFontLoader): Float {
        val key = WidthKey(fontLoader, text)
        widthCache[key]?.let { return it }

        var maxLine = 0.0f
        var currentLine = 0.0f
        val unitScale = 1.0f / fontLoader.fontFile.atlasEmSize
        var i = 0
        while (i < text.length) {
            val codepoint = Character.codePointAt(text, i)
            i += Character.charCount(codepoint)
            if (codepoint == '\n'.code) {
                maxLine = maxOf(maxLine, currentLine)
                currentLine = 0.0f
            } else {
                currentLine += fontLoader.getAdvance(codepoint) * unitScale
            }
        }

        val width = maxOf(maxLine, currentLine)
        widthCache[key] = width
        return width
    }

    private data class WidthKey(val fontLoader: TtfFontLoader, val text: String)
}
