package com.github.epsilon.gui.screen.accounts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import com.github.epsilon.assets.i18n.EpsilonTranslations.Gui
import com.github.epsilon.graphics.render2d.Render2DTexture
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.gui.lib.UiRect
import com.github.epsilon.gui.lib.compose.Bounds
import com.github.epsilon.gui.lib.compose.Element
import com.github.epsilon.gui.lib.compose.Events
import com.github.epsilon.gui.lib.compose.observe
import com.github.epsilon.gui.theme.MD3Theme
import java.awt.Color

@Composable
internal fun AccountView.Panel(bounds: Bounds, controller: AccountController, close: () -> Unit) {
    val p = layout.panel
    Element(bounds, paint = {
        addShadow(p.x, p.y + 6 * s, p.width, p.height, 24 * s, MD3Theme.PANEL_SHADOW_BLUR, MD3Theme.SHADOW)
    })
    fill(p, MD3Theme.SURFACE, 24)
    outline(p, MD3Theme.OUTLINE_SOFT, 24)
    drawHeader(controller, close)
    drawList(controller)
    drawPreview(controller)
}

@Composable
private fun AccountView.drawHeader(controller: AccountController, close: () -> Unit) {
    val logo = layout.rect(30, 33, 50, 26)
    Element(logo.bounds(), paint = {
        addTexture(
            Render2DTexture.IdentifierRef(AccountView.LOGO, true), logo.x, logo.y, logo.width, logo.height,
            0f, 0f, 1f, 1f, Color.WHITE
        )
    })
    label(Gui.ACCOUNTS_TITLE.getTranslatedName(), layout.rect(96, 20, 114, 52), 26)
    val count = layout.rect(216, 34, 36, 24)
    fill(count, MD3Theme.SURFACE_CONTAINER_HIGH, 8)
    label(controller.list.total.toString(), count, 14, MD3Theme.TEXT_SECONDARY, true)
    button(
        layout.rect(718, 25, 130, 42), AccountButton.TONAL,
        Gui.ACCOUNTS_ADD_TITLE.getTranslatedName(), IconChars.ADD,
        enabled = controller.busyAccount == null, action = controller::chooseProvider,
    )
    fill(layout.rect(868, 35, 1, 22), MD3Theme.OUTLINE_SOFT, 0)
    button(layout.rect(880, 25, 42, 42), AccountButton.ICON, glyph = IconChars.CLOSE, action = close)
    fill(layout.rect(0, 91, 936, 1), MD3Theme.OUTLINE_SOFT, 0)
}

@Composable
private fun AccountView.drawList(controller: AccountController) {
    val list = controller.list
    input(controller.search, layout.rect(32, 118, 360, 46), Gui.ACCOUNTS_SEARCH_PLACEHOLDER.getTranslatedName(), true)
    drawSortButton(list.sortMode, controller.sortCursor != null, controller::openSortMenu)
    val area = layout.list
    val rows = list.visible
    if (rows.isEmpty()) {
        val empty = observe { controller.search.isEmpty() }
        val message = if (empty) Gui.ACCOUNTS_EMPTY else Gui.ACCOUNTS_SEARCH_EMPTY
        label(message.getTranslatedName(), area.translate(0f, -16 * s), 20, centered = true)
        if (empty) label(
            Gui.ACCOUNTS_EMPTY_HINT.getTranslatedName(),
            area.translate(0f, 17 * s),
            15,
            MD3Theme.TEXT_SECONDARY,
            true
        )
        return
    }
    val start = list.scroll.toInt()
    val end = minOf(start + AccountLayout.VISIBLE_ROWS + 1, rows.size)
    Element(area.bounds(), Events(scroll = { list.scrollBy(-it) })) {
        for (i in start until end) {
            val account = rows[i]
            val bounds = layout.row(i, list.scroll)
            val selected = list.selected === account
            key(account) {
                Element(bounds.bounds(), click { list.select(account) }) {
                    drawAccountRow(
                        account,
                        bounds,
                        controller.isCurrent(account),
                        selected,
                        controller.busyAccount === account
                    )
                }
            }
            if (i < rows.lastIndex && !selected && rows[i + 1] !== list.selected) {
                fill(
                    UiRect(bounds.x + 16 * s, bounds.bottom() + 4 * s, bounds.width - 32 * s, s),
                    MD3Theme.OUTLINE_SOFT,
                    0
                )
            }
        }
    }
    if (list.maxScroll > 0f) {
        val length = maxOf(22 * s, area.height * AccountLayout.VISIBLE_ROWS / rows.size)
        val y = area.y + (area.height - length) * list.scroll / list.maxScroll
        fill(UiRect(area.right() + 7 * s, y, 4 * s, length), MD3Theme.OUTLINE, 2)
    }
}

@Composable
private fun AccountView.drawPreview(controller: AccountController) {
    val account = controller.list.selected
    drawPreviewBackdrop()
    if (account == null) return
    label(account.username, layout.rect(594, 462, 296, 36), 21, centered = true)
    label(account.type.label(), layout.rect(594, 494, 296, 26), 14, MD3Theme.TEXT_SECONDARY, true)
    val busy = controller.busyAccount != null
    val current = controller.isCurrent(account)
    val caption = when {
        busy -> Gui.ACCOUNTS_BUSY
        current -> Gui.ACCOUNTS_CURRENT
        else -> Gui.ACCOUNTS_LOGIN
    }
    button(
        layout.rect(580, 548, 260, 62), AccountButton.PRIMARY, caption.getTranslatedName(),
        IconChars.LOGIN, size = 18, enabled = !busy && !current,
    ) { controller.login(account) }
    button(
        layout.rect(852, 548, 52, 62), AccountButton.NEUTRAL,
        glyph = IconChars.DELETE, enabled = !busy,
    ) { controller.requestRemoval(account) }
}

@Composable
private fun AccountView.drawPreviewBackdrop() {
    val r = layout.preview
    fill(r, MD3Theme.SURFACE_CONTAINER_LOW, 16)
    outline(r, MD3Theme.OUTLINE_SOFT, 16)
}
