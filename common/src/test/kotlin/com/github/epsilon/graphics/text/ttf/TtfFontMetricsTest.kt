package com.github.epsilon.graphics.text.ttf

import org.lwjgl.stb.STBTTFontinfo
import org.lwjgl.stb.STBTruetype
import org.lwjgl.system.MemoryStack
import org.lwjgl.system.MemoryUtil
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TtfFontMetricsTest {

    private fun bundledFontPath(fileName: String): Path {
        val candidates = listOf(
            Path.of("src/main/resources/assets/epsilon/fonts/$fileName"),
            Path.of("../src/main/resources/assets/epsilon/fonts/$fileName"),
            Path.of("common/src/main/resources/assets/epsilon/fonts/$fileName"),
        )
        return candidates.firstOrNull { Files.isRegularFile(it) }
            ?: error("Could not locate bundled font '$fileName' from workingDir=${Path.of("").toAbsolutePath()}")
    }

    private data class RawFontTables(
        val unitsPerEm: Int,
        val ascent: Int,
        val descent: Int,
        val lineGap: Int,
    )

    private fun readRawTables(path: Path): RawFontTables {
        val bytes = Files.readAllBytes(path)
        val buffer = MemoryUtil.memAlloc(bytes.size)
        try {
            buffer.put(bytes).flip()
            val info = STBTTFontinfo.create()
            check(STBTruetype.stbtt_InitFont(info, buffer)) { "Failed to init STB font: $path" }

            // Parse head.unitsPerEm (offset 18 in 'head' table) directly to verify against stbtt_ScaleForMappingEmToPixels.
            val unitsPerEm = readUnitsPerEm(bytes)
            MemoryStack.stackPush().use { stack ->
                val asc = stack.callocInt(1)
                val desc = stack.callocInt(1)
                val gap = stack.callocInt(1)
                STBTruetype.stbtt_GetFontVMetrics(info, asc, desc, gap)
                return RawFontTables(unitsPerEm, asc[0], desc[0], gap[0])
            }
        } finally {
            MemoryUtil.memFree(buffer)
        }
    }

    private fun readUnitsPerEm(bytes: ByteArray): Int {
        fun u16(offset: Int): Int = ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)
        fun u32(offset: Int): Int =
            ((bytes[offset].toInt() and 0xFF) shl 24) or
                ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
                ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
                (bytes[offset + 3].toInt() and 0xFF)

        val numTables = u16(4)
        for (i in 0 until numTables) {
            val record = 12 + i * 16
            val tag = String(bytes, record, 4, Charsets.US_ASCII)
            if (tag == "head") {
                val headOffset = u32(record + 8)
                return u16(headOffset + 18)
            }
        }
        error("No 'head' table in TTF")
    }

    private fun readAdvanceFUnits(path: Path, text: String): Float {
        val bytes = Files.readAllBytes(path)
        val buffer: ByteBuffer = MemoryUtil.memAlloc(bytes.size)
        try {
            buffer.put(bytes).flip()
            val info = STBTTFontinfo.create()
            check(STBTruetype.stbtt_InitFont(info, buffer))
            var total = 0f
            MemoryStack.stackPush().use { stack ->
                val adv = stack.callocInt(1)
                val lsb = stack.callocInt(1)
                var i = 0
                while (i < text.length) {
                    val cp = text.codePointAt(i)
                    i += Character.charCount(cp)
                    STBTruetype.stbtt_GetCodepointHMetrics(info, cp, adv, lsb)
                    total += adv[0].toFloat()
                }
            }
            return total
        } finally {
            MemoryUtil.memFree(buffer)
        }
    }

    @Test
    fun `TtfFontFile em metrics match Skija em-to-pixels scaling for all bundled fonts`() {
        val fonts = listOf(
            "font.ttf",
            "icons.ttf",
            "jura-light.ttf",
            "cinzeldecorative.ttf",
            "osakachips.ttf",
        )
        for (name in fonts) {
            val path = bundledFontPath(name)
            val raw = readRawTables(path)
            val fontFile = TtfFontFile(path, 32.0f, 8)
            try {
                val expectedEmScale = 1.0f / raw.unitsPerEm.toFloat()
                assertAlmostEquals(expectedEmScale, fontFile.emScale, 1e-6f, "$name emScale")
                assertAlmostEquals(expectedEmScale * 32.0f, fontFile.scale, 1e-6f, "$name scale")
                assertAlmostEquals(raw.ascent * expectedEmScale, fontFile.ascentEm, 1e-5f, "$name ascentEm")
                assertAlmostEquals(-raw.descent * expectedEmScale, fontFile.descentEm, 1e-5f, "$name descentEm")
                assertAlmostEquals(raw.lineGap * expectedEmScale, fontFile.lineGapEm, 1e-5f, "$name lineGapEm")
                val expectedHeightEm = (raw.ascent - raw.descent + raw.lineGap) * expectedEmScale
                assertAlmostEquals(expectedHeightEm, fontFile.fontHeightEm, 1e-5f, "$name fontHeightEm")
                assertAlmostEquals(fontFile.ascentEm * 32.0f, fontFile.pixelAscent, 1e-4f, "$name pixelAscent")
                assertAlmostEquals(fontFile.fontHeightEm * 32.0f, fontFile.fontHeight, 1e-4f, "$name fontHeight")
            } finally {
                fontFile.destroy()
            }
        }
    }

    @Test
    fun `TtfTextRenderer width and height match Skija Font(typeface, fontSize)`() {
        val path = bundledFontPath("font.ttf")
        val raw = readRawTables(path)
        val loader = TtfFontLoader(path)
        val renderer = TtfTextRenderer()
        try {
            val sample = "Hello World 123!"
            val fontSize = 16.0f

            val expectedWidth = readAdvanceFUnits(path, sample) * (fontSize / raw.unitsPerEm.toFloat())
            val actualWidth = renderer.getWidth(sample, fontSize, loader)
            assertAlmostEquals(expectedWidth, actualWidth, 1e-3f, "16px width should match Skija em-scaled advance sum")

            val expectedHeight = (raw.ascent - raw.descent + raw.lineGap) * (fontSize / raw.unitsPerEm.toFloat())
            val actualHeight = renderer.getHeight(fontSize, loader)
            assertAlmostEquals(expectedHeight, actualHeight, 1e-4f, "16px height should match Skija font metrics span")

            // Space advance must come from the TTF font metrics rather than a hardcoded constant.
            val expectedSpaceWidth = readAdvanceFUnits(path, " ") * (fontSize / raw.unitsPerEm.toFloat())
            val actualSpaceWidth = renderer.getWidth(" ", fontSize, loader)
            assertAlmostEquals(expectedSpaceWidth, actualSpaceWidth, 1e-4f, "space width must match font advance")

            // Strict linearity across font sizes.
            val width12 = renderer.getWidth(sample, 12.0f, loader)
            val width24 = renderer.getWidth(sample, 24.0f, loader)
            assertAlmostEquals(width12 * 2.0f, width24, 1e-3f, "width must scale linearly with fontSize")
            assertAlmostEquals(
                renderer.getHeight(12.0f, loader) * 2.0f,
                renderer.getHeight(24.0f, loader),
                1e-4f,
                "height must scale linearly with fontSize"
            )

            // Empty text has zero width; multiline returns the widest line.
            assertEquals(0.0f, renderer.getWidth("", fontSize, loader))
            val multiWidth = renderer.getWidth("Hi\n$sample\nBye", fontSize, loader)
            assertAlmostEquals(actualWidth, multiWidth, 1e-4f, "multiline max width")

            // Non-positive / non-finite fontSize guards.
            assertEquals(0.0f, renderer.getWidth(sample, 0.0f, loader))
            assertEquals(0.0f, renderer.getWidth(sample, -8.0f, loader))
            assertEquals(0.0f, renderer.getWidth(sample, Float.NaN, loader))
            assertEquals(0.0f, renderer.getWidth(sample, Float.POSITIVE_INFINITY, loader))
            assertEquals(0.0f, renderer.getHeight(0.0f, loader))
            assertEquals(0.0f, renderer.getHeight(-4.0f, loader))
            assertEquals(0.0f, renderer.getHeight(Float.NaN, loader))

            // generateGlyph advance matches fontFile.getAdvance without integer truncation.
            val glyphA = loader.fontFile.generateGlyph('A')
            try {
                assertAlmostEquals(loader.fontFile.getAdvance('A'.code), glyphA.advance, 1e-5f, "glyph advance consistency")
            } finally {
                glyphA.glyphData?.let(MemoryUtil::memFree)
                glyphA.alphaData?.let(MemoryUtil::memFree)
            }
        } finally {
            loader.destroy()
        }
    }

    @Test
    fun `renderScale applies identically to getWidth and getHeight`() {
        val path = bundledFontPath("font.ttf")
        val loader = TtfFontLoader(path)
        val renderer = TtfTextRenderer()
        try {
            val baseW = renderer.getWidth("Epsilon", 14.0f, loader)
            val baseH = renderer.getHeight(14.0f, loader)
            loader.setRenderScale(1.25f)
            assertAlmostEquals(baseW * 1.25f, renderer.getWidth("Epsilon", 14.0f, loader), 1e-3f, "scaled width")
            assertAlmostEquals(baseH * 1.25f, renderer.getHeight(14.0f, loader), 1e-4f, "scaled height")
        } finally {
            loader.destroy()
        }
    }

    private fun assertAlmostEquals(expected: Float, actual: Float, tolerance: Float, message: String) {
        assertTrue(
            abs(expected - actual) <= tolerance,
            "$message: expected=$expected actual=$actual diff=${abs(expected - actual)} > $tolerance"
        )
    }
}
