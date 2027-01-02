package com.github.epsilon.graphics.text.minecraft

import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.graphics.text.ttf.TtfFontLoader
import net.minecraft.network.chat.FormattedText
import net.minecraft.network.chat.Style
import net.minecraft.util.FormattedCharSequence
import net.minecraft.util.StringDecomposer

object EpsilonFontMetrics {

    private const val REPLACEMENT_LINE_HEIGHT = 10.0f
    internal const val MINECRAFT_BASELINE = 7.0f
    internal const val SHADOW_OFFSET = 0.45f
    internal const val BOLD_OFFSET = 0.45f
    const val SPACE_WIDTH = 3.0f

    /** 复用 StaticFontLoader.DEFAULT_REGULAR，避免重复加载同一 TTF 并确保退出时统一销毁。 */
    fun font(): TtfFontLoader? = try {
        StaticFontLoader.DEFAULT_REGULAR
    } catch (_: RuntimeException) {
        null
    }

    fun minecraftScale(font: TtfFontLoader): Float = REPLACEMENT_LINE_HEIGHT / font.fontFile.fontHeight

    fun advance(codepoint: Int, style: Style, font: TtfFontLoader?): Float {
        val boldExtra = if (style.isBold) BOLD_OFFSET else 0.0f
        if (Character.isWhitespace(codepoint)) {
            return SPACE_WIDTH + boldExtra
        }
        if (font == null || !Character.isValidCodePoint(codepoint)) {
            return 0.0f
        }
        return font.getAdvance(codepoint) * minecraftScale(font) + boldExtra
    }

    fun width(text: String): Float? {
        val loader = font() ?: return null
        var total = 0.0f
        StringDecomposer.iterateFormatted(text, Style.EMPTY) { _, style, codepoint ->
            total += advance(codepoint, style, loader)
            true
        }
        return total
    }

    fun width(text: FormattedCharSequence): Float? {
        val loader = font() ?: return null
        var total = 0.0f
        text.accept { _, style, codepoint ->
            total += advance(codepoint, style, loader)
            true
        }
        return total
    }

    fun width(text: FormattedText): Float? {
        val loader = font() ?: return null
        var total = 0.0f
        StringDecomposer.iterateFormatted(text, Style.EMPTY) { _, style, codepoint ->
            total += advance(codepoint, style, loader)
            true
        }
        return total
    }
}
