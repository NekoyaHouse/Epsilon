package com.github.epsilon.gui.screen.accounts

import androidx.compose.runtime.Composable
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.gui.lib.compose.Bounds
import com.github.epsilon.gui.lib.compose.Element
import com.github.epsilon.gui.lib.compose.Events
import com.github.epsilon.gui.theme.MD3Theme

@Composable
internal fun AccountView.drawSortButton(mode: AccountSortMode, expanded: Boolean, open: () -> Unit) {
    val bounds = layout.rect(404, 118, 148, 46)
    fill(bounds, MD3Theme.rowSurface(if (expanded || hovered(bounds)) 1f else 0f))
    icon(IconChars.SORT, bounds.x + 23 * s, bounds.centerY(), 18, MD3Theme.TEXT_SECONDARY)
    label(mode.getLabel(), layout.rect(443, 118, 73, 46), 15, centered = true)
    val arrow = if (expanded) IconChars.KEYBOARD_ARROW_UP else IconChars.KEYBOARD_ARROW_DOWN
    icon(arrow, bounds.right() - 22 * s, bounds.centerY(), 16, MD3Theme.TEXT_SECONDARY)
    Element(bounds.bounds(), click(open))
}

@Composable
internal fun AccountView.SortMenu(bounds: Bounds, controller: AccountController, cursor: AccountSortMode) {
    val modes = AccountSortMode.entries
    val card = layout.rect(404, 170, 148, 12 + 40 * modes.size)
    Element(bounds, Events(press = { _, _ -> controller.closeSortMenu() }, scroll = {}), {
        addShadow(
            card.x, card.y + 4 * s, card.width, card.height, 12 * s,
            MD3Theme.POPUP_SHADOW_BLUR, MD3Theme.withAlpha(MD3Theme.SHADOW, MD3Theme.POPUP_SHADOW_ALPHA)
        )
    }) {
        fill(card, MD3Theme.withAlpha(MD3Theme.SURFACE_CONTAINER_HIGH, 255), 12)
        outline(card, MD3Theme.OUTLINE_SOFT, 12)
        for (mode in modes) {
            val row = layout.rect(410, 176 + mode.ordinal * 40, 136, 40)
            val selected = mode == controller.list.sortMode
            if (mode == cursor) fill(row, MD3Theme.withAlpha(MD3Theme.PRIMARY, 28), 8)
            if (hovered(row)) fill(row, MD3Theme.withAlpha(MD3Theme.PRIMARY, 18), 8)
            if (selected) icon(IconChars.CHECK, row.x + 18 * s, row.centerY(), 16, MD3Theme.PRIMARY)
            label(
                mode.getLabel(), row.inset(20 * s, 0f).translate(14 * s, 0f), 15,
                if (selected) MD3Theme.PRIMARY else MD3Theme.TEXT_PRIMARY
            )
            Element(row.bounds(), click { controller.closeSortMenu(mode) })
        }
    }
}
