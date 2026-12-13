package com.github.epsilon.gui.screen.accounts

import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.gui.lib.Interaction
import com.github.epsilon.gui.theme.MD3Theme

internal fun AccountView.drawSortButton(mode: AccountSortMode, change: (AccountSortMode) -> Unit) {
    val bounds = layout.rect(404, 118, 148, 46)
    fill(bounds, MD3Theme.rowSurface(if (hovered(bounds)) 1f else 0f))
    icon(IconChars.SORT, bounds.x + 23 * s, bounds.centerY(), 18, MD3Theme.TEXT_SECONDARY)
    label(mode.getLabel(), layout.rect(443, 118, 73, 46), 15, centered = true)
    icon(IconChars.KEYBOARD_ARROW_DOWN, bounds.right() - 22 * s, bounds.centerY(), 16, MD3Theme.TEXT_SECONDARY)
    ui.Interaction("sort", bounds, interactive) {
        onClick { change(mode.next()); true }
    }
}
