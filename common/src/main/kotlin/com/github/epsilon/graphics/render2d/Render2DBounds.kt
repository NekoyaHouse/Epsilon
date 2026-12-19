package com.github.epsilon.graphics.render2d

internal data class Render2DBounds(val x: Float, val y: Float, val width: Float, val height: Float) {

    fun right(): Float = x + width

    fun bottom(): Float = y + height

    companion object {
        fun of(x: Float, y: Float, width: Float, height: Float): Render2DBounds =
            Render2DBounds(x, y, maxOf(0.0f, width), maxOf(0.0f, height))

        fun point(x: Float, y: Float): Render2DBounds = Render2DBounds(x, y, 0.0f, 0.0f)
    }

}
