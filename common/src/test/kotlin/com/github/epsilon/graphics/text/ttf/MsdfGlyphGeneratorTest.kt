package com.github.epsilon.graphics.text.ttf

import org.lwjgl.system.MemoryUtil
import kotlin.test.Test
import kotlin.test.assertIs

class MsdfGlyphGeneratorTest {

    private fun loadFont(resourcePath: String, atlasEmSize: Float): TtfFontFile {
        val bytes = checkNotNull(javaClass.getResourceAsStream(resourcePath)) {
            "Missing font resource: $resourcePath"
        }.use { it.readAllBytes() }
        val buffer = MemoryUtil.memAlloc(bytes.size)
        buffer.put(bytes)
        buffer.flip()
        return TtfFontFile(buffer, atlasEmSize, MsdfGlyphGenerator.MSDF_PADDING, resourcePath)
    }

    @Test
    fun `jura light main menu title EPSILON and self-intersecting glyphs rasterize cleanly`() {
        val font = loadFont("/assets/epsilon/fonts/jura_light.ttf", 128.0f)
        try {
            for (ch in "EPSILONMWA0123456789") {
                val glyph = font.generateGlyph(ch.code)
                try {
                    assertIs<TtfGlyph.Rasterized>(glyph, "Expected rasterized glyph for '$ch'")
                } finally {
                    (glyph as? TtfGlyph.Rasterized)?.free()
                }
            }
        } finally {
            font.destroy()
        }
    }

    @Test
    fun `all bundled text fonts rasterize printable ASCII without closed-chain errors`() {
        val fonts = listOf(
            "/assets/epsilon/fonts/font_regular.ttf" to 32.0f,
            "/assets/epsilon/fonts/font_bold.ttf" to 32.0f,
            "/assets/epsilon/fonts/jura_light.ttf" to 128.0f,
            "/assets/epsilon/fonts/cinzeldecorative.ttf" to 32.0f,
            "/assets/epsilon/fonts/osakachips.ttf" to 32.0f,
        )
        for ((path, emSize) in fonts) {
            val font = loadFont(path, emSize)
            try {
                for (cp in 0x21..0x7E) {
                    val glyph = font.generateGlyph(cp)
                    (glyph as? TtfGlyph.Rasterized)?.free()
                }
            } finally {
                font.destroy()
            }
        }
    }
}
