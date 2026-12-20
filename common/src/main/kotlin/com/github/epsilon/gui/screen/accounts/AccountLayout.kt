package com.github.epsilon.gui.screen.accounts

import com.github.epsilon.gui.lib.UiRect

internal class AccountLayout(width: Float, height: Float, val pixelScale: Double = 1.0) {
    val scale = minOf(0.65f, width / 1000f, height / 704f)
    private val left = (width - 936 * scale) / 2
    private val top = (height - 640 * scale) / 2

    fun rect(x: Int, y: Int, w: Int, h: Int) = UiRect(left + x * scale, top + y * scale, w * scale, h * scale)

    val panel = rect(0, 0, 936, 640)
    val list = rect(32, 178, 520, ROW_STEP * VISIBLE_ROWS - ROW_GAP)
    val preview = rect(580, 118, 324, 412)
    val model = rect(582, 122, 320, 338)
    val rowHeight = (ROW_STEP - ROW_GAP) * scale
    val step = ROW_STEP * scale

    fun row(index: Int, scroll: Float) =
        UiRect(list.x, list.y + (index - scroll) * step, list.width, rowHeight)

    fun dialog(height: Int) = rect(260, (640 - height) / 2, 416, height)

    companion object {
        const val VISIBLE_ROWS = 5
        private const val ROW_STEP = 88
        private const val ROW_GAP = 8
    }
}
