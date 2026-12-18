package com.github.epsilon.elements.impl.island

import java.awt.Color

object IslandPalette {

    val TEXT_PRIMARY: Color = Color(245, 246, 250, 248)
    val TEXT_SECONDARY: Color = Color(216, 220, 232, 230)
    val TEXT_MUTED: Color = Color(156, 163, 180, 200)
    val SEPARATOR: Color = Color(255, 255, 255, 110)

    val ACCENT: Color = Color(208, 188, 255)
    val ACCENT_ALT: Color = Color(148, 198, 255)
    val SUCCESS: Color = Color(142, 224, 126)
    val WARNING: Color = Color(246, 206, 108)
    val DANGER: Color = Color(245, 125, 142)

    val TRACK: Color = Color(255, 255, 255, 36)
    val SURFACE_SUBTLE: Color = Color(255, 255, 255, 20)
    val OUTLINE: Color = Color(255, 255, 255, 38)

    fun withAlpha(color: Color, alpha: Int): Color {
        return Color(color.red, color.green, color.blue, alpha.coerceIn(0, 255))
    }

    fun withAlphaMul(color: Color, alpha: Float): Color {
        return withAlpha(color, (color.alpha * alpha.coerceIn(0.0f, 1.0f)).toInt())
    }

}
