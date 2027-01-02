package com.github.epsilon.graphics.text

import com.github.epsilon.graphics.text.ttf.TtfGlyphAtlas

internal sealed interface GlyphEntry {
    /** 字体缺失该码位，永久回退到缺字占位框。 */
    data object Missing : GlyphEntry

    /** 字体包含该码位但无可见墨迹，仅按步进推进。 */
    data object Empty : GlyphEntry
}

internal data class GlyphDescriptor(
    val atlas: TtfGlyphAtlas,
    val uv: TtfGlyphAtlas.GlyphUV,
    val width: Int,
    val height: Int,
    val xOffset: Int,
    val yOffset: Int,
    val advance: Float
) : GlyphEntry
