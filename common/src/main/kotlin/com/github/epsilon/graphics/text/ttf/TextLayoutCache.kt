package com.github.epsilon.graphics.text.ttf

import com.github.epsilon.graphics.text.GlyphDescriptor

private const val SPACING = 0f
internal const val LAYOUT_FLOATS_PER_GLYPH = 10
private const val LAYOUT_CACHE_LIMIT = 256
private const val WIDTH_CACHE_LIMIT = 256


/** Shared 1-em layout logic. Each renderer owns its cache, never the referenced atlases. */
internal class TextLayoutCache {
    private val layoutCache: MutableMap<LayoutKey, TextLayout> =
        object : LinkedHashMap<LayoutKey, TextLayout>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<LayoutKey, TextLayout>): Boolean {
                return size > LAYOUT_CACHE_LIMIT
            }
        }

    // 宽度测量调用很密集，单独缓存避免为了布局缓存而请求/上传字形。
    private val widthCache: MutableMap<LayoutKey, Float> = object : LinkedHashMap<LayoutKey, Float>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<LayoutKey, Float>): Boolean {
            return size > WIDTH_CACHE_LIMIT
        }
    }

    fun layoutFor(text: String, fontLoader: TtfFontLoader): TextLayout {
        val revision = fontLoader.getGlyphRevision()
        val atlasRevision = fontLoader.getAtlasRevision()
        val key = LayoutKey(fontLoader, text, fontLoader.getRenderScale())
        val cached = layoutCache[key]
        // 完整布局可跨无关 glyph 加载复用；未完成布局等待 glyphRevision 变化后重建。
        if (cached != null && cached.atlasRevision == atlasRevision && (cached.complete || cached.glyphRevision == revision)) {
            return cached
        }

        val layout = buildLayout(text, fontLoader, revision, atlasRevision)
        layoutCache[key] = layout
        return layout
    }

    private fun buildLayout(text: String, fontLoader: TtfFontLoader, revision: Long, atlasRevision: Long): TextLayout {
        // 坐标统一存 1 em（fontSize = 1f）下的归一化值，emit 时再乘调用方传入的 fontSize。
        val runBuilders = ArrayList<LayoutRunBuilder>()
        var xOffset = 0.0f
        var yOffset = 0.0f
        var maxLine = 0.0f
        val fontScale = fontLoader.getRenderScale()
        val fontFile = fontLoader.fontFile
        val unitScale = fontScale / fontFile.atlasEmSize
        val ascent = fontFile.ascentEm * fontScale
        val lineHeight = fontFile.fontHeightEm * fontScale
        var complete = true
        var glyphCount = 0

        var i = 0
        while (i < text.length) {
            val codepoint = Character.codePointAt(text, i)
            i += Character.charCount(codepoint)
            if (codepoint == '\n'.code) {
                maxLine = maxOf(maxLine, xOffset)
                xOffset = 0.0f
                yOffset += lineHeight
                continue
            }
            if (codepoint == ' '.code || hasNoInk(codepoint)) {
                xOffset += fontLoader.getAdvance(codepoint) * unitScale + SPACING
                continue
            }

            var glyph = fontLoader.getGlyph(codepoint)
            if (glyph == null) {
                // 字形尚未上传（或字体缺失该字形）时用口字形占位框顶上；占位字形同样写入 atlas，
                // complete 保持 false，真实字形上传推进 glyphRevision 后会重建布局换回真实字形。
                complete = false
                glyph = fontLoader.getFallbackGlyph(codepoint)
            }
            if (glyph == null) {
                xOffset += fontLoader.getAdvance(codepoint) * unitScale + SPACING
                continue
            }
            val descriptor: GlyphDescriptor = glyph

            val x1 = xOffset + descriptor.xOffset * unitScale
            val x2 = x1 + descriptor.width * unitScale
            val y1 = yOffset + ascent + descriptor.yOffset * unitScale
            val y2 = y1 + descriptor.height * unitScale
            val advanceWidth = descriptor.advance * unitScale
            val advance = advanceWidth + SPACING

            (runBuilders.lastOrNull()?.takeIf { it.atlas === descriptor.atlas }
                ?: LayoutRunBuilder(descriptor.atlas).also { runBuilders.add(it) })
                .add(x1, y1, x2, y2, descriptor.uv, xOffset, xOffset + advanceWidth)

            xOffset += advance
            glyphCount++
        }

        maxLine = maxOf(maxLine, xOffset)

        val runs = ArrayList<LayoutRun>(runBuilders.size)
        for (builder in runBuilders) {
            runs.add(builder.build())
        }

        return TextLayout(runs.toTypedArray(), glyphCount, maxLine, complete, revision, atlasRevision)
    }

    fun baseWidth(text: String, fontLoader: TtfFontLoader): Float {
        val key = LayoutKey(fontLoader, text, fontLoader.getRenderScale())
        val cached = widthCache[key]
        if (cached != null) {
            return cached
        }

        var maxLine = 0.0f
        var currentLine = 0.0f
        val unitScale = fontLoader.getRenderScale() / fontLoader.fontFile.atlasEmSize
        var i = 0
        while (i < text.length) {
            val codepoint = Character.codePointAt(text, i)
            i += Character.charCount(codepoint)
            if (codepoint == '\n'.code) {
                maxLine = maxOf(maxLine, currentLine)
                currentLine = 0.0f
            } else {
                currentLine += fontLoader.getAdvance(codepoint) * unitScale + SPACING
            }
        }

        val width = maxOf(maxLine, currentLine)
        widthCache[key] = width
        return width
    }

    fun clear() {
        layoutCache.clear()
        widthCache.clear()
    }

    private data class LayoutKey(val fontLoader: TtfFontLoader, val text: String, val renderScale: Float)

    class TextLayout(
        val runs: Array<LayoutRun>,
        val glyphCount: Int,
        val width: Float,
        val complete: Boolean,
        val glyphRevision: Long,
        val atlasRevision: Long
    )

    class LayoutRun(val atlas: TtfGlyphAtlas, val data: FloatArray, val glyphCount: Int)

    private class LayoutRunBuilder(val atlas: TtfGlyphAtlas) {

        private var data = FloatArray(LAYOUT_FLOATS_PER_GLYPH * 16)
        private var glyphCount = 0

        fun add(
            x1: Float, y1: Float, x2: Float, y2: Float, uv: TtfGlyphAtlas.GlyphUV,
            gradientLeft: Float, gradientRight: Float
        ) {
            ensureCapacity(glyphCount + 1)
            val base = glyphCount * LAYOUT_FLOATS_PER_GLYPH
            data[base] = x1
            data[base + 1] = y1
            data[base + 2] = x2
            data[base + 3] = y2
            data[base + 4] = uv.u0
            data[base + 5] = uv.v0
            data[base + 6] = uv.u1
            data[base + 7] = uv.v1
            data[base + 8] = gradientLeft
            data[base + 9] = gradientRight
            glyphCount++
        }

        private fun ensureCapacity(targetGlyphCount: Int) {
            val required = targetGlyphCount * LAYOUT_FLOATS_PER_GLYPH
            if (required <= data.size) {
                return
            }
            data = data.copyOf(maxOf(required, data.size * 2))
        }

        fun build(): LayoutRun {
            val used = glyphCount * LAYOUT_FLOATS_PER_GLYPH
            return LayoutRun(atlas, if (used == data.size) data else data.copyOf(used), glyphCount)
        }
    }

}

/**
 * 空白、控制、格式与代理码位本身没有墨迹，缺字时不画占位框。
 */
private fun hasNoInk(codepoint: Int): Boolean {
    val type = Character.getType(codepoint)
    return Character.isWhitespace(codepoint) ||
            type == Character.CONTROL.toInt() ||
            type == Character.FORMAT.toInt() ||
            type == Character.SURROGATE.toInt()
}
