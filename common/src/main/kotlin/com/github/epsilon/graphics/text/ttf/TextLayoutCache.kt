package com.github.epsilon.graphics.text.ttf

import com.github.epsilon.graphics.text.GlyphDescriptor
import com.github.epsilon.graphics.text.GlyphEntry

internal const val LAYOUT_FLOATS_PER_GLYPH = 10
private const val LAYOUT_CACHE_LIMIT = 256

/** Shared 1-em layout logic. Each renderer owns its cache, never the referenced atlases. */
internal class TextLayoutCache {

    private val layoutCache = object : LinkedHashMap<LayoutKey, TextLayout>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<LayoutKey, TextLayout>): Boolean {
            return size > LAYOUT_CACHE_LIMIT
        }
    }

    fun layoutFor(text: String, fontLoader: TtfFontLoader): TextLayout {
        val revision = fontLoader.glyphRevision
        val atlasRevision = fontLoader.atlasRevision
        val key = LayoutKey(fontLoader, text)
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
        val fontFile = fontLoader.fontFile
        val unitScale = 1.0f / fontFile.atlasEmSize
        val ascent = fontFile.ascentEm
        val lineHeight = fontFile.fontHeightEm
        var complete = true

        fun appendDescriptor(descriptor: GlyphDescriptor) {
            val x1 = xOffset + descriptor.xOffset * unitScale
            val x2 = x1 + descriptor.width * unitScale
            val y1 = yOffset + ascent + descriptor.yOffset * unitScale
            val y2 = y1 + descriptor.height * unitScale
            val advance = descriptor.advance * unitScale

            (runBuilders.lastOrNull()?.takeIf { it.atlas === descriptor.atlas }
                ?: LayoutRunBuilder(descriptor.atlas).also { runBuilders.add(it) })
                .add(x1, y1, x2, y2, descriptor.uv, xOffset, xOffset + advance)

            xOffset += advance
        }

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
            if (hasNoInk(codepoint)) {
                xOffset += fontLoader.getAdvance(codepoint) * unitScale
                continue
            }

            when (val entry = fontLoader.getGlyphEntry(codepoint)) {
                is GlyphDescriptor -> appendDescriptor(entry)
                GlyphEntry.Empty -> xOffset += fontLoader.getAdvance(codepoint) * unitScale
                GlyphEntry.Missing -> {
                    val fallback = fontLoader.getFallbackGlyph(codepoint)
                    if (fallback != null) {
                        appendDescriptor(fallback)
                    } else {
                        complete = false
                        xOffset += fontLoader.getAdvance(codepoint) * unitScale
                    }
                }

                null -> {
                    // 字形尚未上传时用口字形占位框顶上；complete 保持 false，真实字形上传后重建布局。
                    complete = false
                    val fallback = fontLoader.getFallbackGlyph(codepoint)
                    if (fallback != null) {
                        appendDescriptor(fallback)
                    } else {
                        xOffset += fontLoader.getAdvance(codepoint) * unitScale
                    }
                }
            }
        }

        maxLine = maxOf(maxLine, xOffset)
        val runs = Array(runBuilders.size) { runBuilders[it].build() }
        return TextLayout(runs, maxLine, complete, revision, atlasRevision)
    }

    fun clear() {
        layoutCache.clear()
    }

    private data class LayoutKey(val fontLoader: TtfFontLoader, val text: String)

    class TextLayout(
        val runs: Array<LayoutRun>,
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
            if (required <= data.size) return
            data = data.copyOf(maxOf(required, data.size * 2))
        }

        fun build(): LayoutRun {
            val used = glyphCount * LAYOUT_FLOATS_PER_GLYPH
            return LayoutRun(atlas, if (used == data.size) data else data.copyOf(used), glyphCount)
        }
    }
}

/** 空白、控制、格式与代理码位本身没有墨迹，不请求光栅化也不画占位框。 */
internal fun hasNoInk(codepoint: Int): Boolean {
    if (codepoint in 0x21..0x7E) return false
    if (codepoint == ' '.code || codepoint == '\n'.code || codepoint == '\r'.code || codepoint == '\t'.code) {
        return true
    }
    val type = Character.getType(codepoint)
    return Character.isWhitespace(codepoint) ||
            type == Character.CONTROL.toInt() ||
            type == Character.FORMAT.toInt() ||
            type == Character.SURROGATE.toInt()
}
