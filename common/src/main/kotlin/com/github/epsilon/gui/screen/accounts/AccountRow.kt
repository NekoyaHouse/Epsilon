package com.github.epsilon.gui.screen.accounts

import androidx.compose.runtime.*
import com.github.epsilon.accounts.Account
import com.github.epsilon.assets.i18n.EpsilonTranslations.Gui
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.gui.lib.UiRect
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.MD3Theme

@Composable
internal fun AccountView.drawAccountRow(
    account: Account<*>, r: UiRect, current: Boolean, selected: Boolean, busy: Boolean,
) {
    if (selected) {
        fill(r, MD3Theme.PRIMARY_CONTAINER, 12)
        outline(r.inset(s), MD3Theme.PRIMARY, 12)
    } else if (hovered(r)) {
        fill(r, MD3Theme.rowSurface(1f), 12)
    }
    identity(account, r, if (current || busy) 132 else 60, selected)
    val end = r.right() - 36 * s
    when {
        busy -> label(
            Gui.ACCOUNTS_BUSY.getTranslatedName(), UiRect(r.right() - 110 * s, r.y, 94 * s, r.height),
            14, if (selected) MD3Theme.ON_PRIMARY_CONTAINER else MD3Theme.PRIMARY, true,
        )

        current -> {
            val badge = UiRect(r.right() - 108 * s, r.centerY() - 15 * s, 92 * s, 30 * s)
            val status = if (selected) MD3Theme.ON_PRIMARY_CONTAINER else MD3Theme.SUCCESS
            fill(badge, MD3Theme.withAlpha(status, 24), 15)
            fill(UiRect(badge.x + 12 * s, r.centerY() - 3 * s, 6 * s, 6 * s), status, 3)
            label(
                Gui.ACCOUNTS_CURRENT.getTranslatedName(),
                badge.inset(16 * s, 0f).translate(7 * s, 0f),
                13,
                status,
                true
            )
        }

        selected -> {
            fill(UiRect(end - 11 * s, r.centerY() - 11 * s, 22 * s, 22 * s), MD3Theme.PRIMARY, 11)
            icon(IconChars.CHECK, end, r.centerY(), 14, MD3Theme.ON_PRIMARY)
        }

        else -> icon(IconChars.CHEVRON_RIGHT, end, r.centerY(), 19, MD3Theme.TEXT_SECONDARY)
    }
}
