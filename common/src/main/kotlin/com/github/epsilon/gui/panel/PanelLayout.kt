package com.github.epsilon.gui.panel

import androidx.compose.ui.Alignment
import com.github.epsilon.gui.lib.compose.ComposeLayout
import com.github.epsilon.gui.lib.UiRect
import com.github.epsilon.gui.theme.MD3Theme

object PanelLayout {

    fun compute(screenWidth: Int, screenHeight: Int, railWidth: Float): Layout {
        val screen = UiRect(0f, 0f, screenWidth.toFloat(), screenHeight.toFloat())
        val panel = ComposeLayout.box(
            screen, (screen.width * 0.56f).coerceIn(528f, 584f),
            (screen.height * 0.56f).coerceIn(300f, 324f), Alignment.Center
        )
        val body = panel.inset(MD3Theme.OUTER_PADDING)
        val gap = minOf(MD3Theme.SECTION_GAP, body.width / 4)
        val available = body.width - gap * 2
        val navigation = minOf(railWidth, available * 0.35f)
        val list = minOf(164f, panel.width * 0.292f, available * 0.35f)
        val (rail, modules, detail) = ComposeLayout.row(body, listOf(navigation, list, available - navigation - list), gap)
        return Layout(panel, rail, modules, detail)
    }

    data class Layout(val panel: UiRect, val rail: UiRect, val modules: UiRect, val detail: UiRect)

}
