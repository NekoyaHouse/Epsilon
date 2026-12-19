package com.github.epsilon.gui.screen.accounts

import androidx.compose.runtime.Composable
import com.github.epsilon.accounts.AccountType
import com.github.epsilon.assets.i18n.EpsilonTranslations.Gui
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.gui.lib.UiRect
import com.github.epsilon.gui.lib.compose.Element
import com.github.epsilon.gui.lib.compose.observe
import com.github.epsilon.gui.theme.MD3Theme
import java.awt.Color

@Composable
internal fun AccountView.Dialog(dialog: AccountDialog, controller: AccountController) {
    val height = when (dialog) {
        AccountDialog.Choose -> 336
        is AccountDialog.Remove -> 312
        else -> 290
    }
    val card = layout.dialog(height)
    fun box(x: Int, y: Int, w: Int, h: Int) = UiRect(card.x + x * s, card.y + y * s, w * s, h * s)
    Element(host.viewport, paint = {
        addShadow(
            card.x, card.y + 5 * s, card.width, card.height, 19 * s, MD3Theme.POPUP_SHADOW_BLUR,
            MD3Theme.withAlpha(MD3Theme.SHADOW, MD3Theme.POPUP_SHADOW_ALPHA),
        )
    })
    fill(card, MD3Theme.SURFACE_CONTAINER_HIGH, 19)
    outline(card, MD3Theme.OUTLINE_SOFT, 19)
    val back = dialog !is AccountDialog.Remove && dialog != AccountDialog.Choose
    if (back) {
        button(
            box(12, 17, 42, 42),
            AccountButton.ICON,
            glyph = IconChars.ARROW_BACK,
            action = controller::chooseProvider
        )
    }
    val title = when (dialog) {
        AccountDialog.Choose -> Gui.ACCOUNTS_ADD_TITLE.getTranslatedName()
        is AccountDialog.Remove -> Gui.ACCOUNTS_DELETE_TITLE.getTranslatedName()
        is AccountDialog.Form -> dialog.type.label()
        is AccountDialog.Waiting, AccountDialog.Failed -> AccountType.Microsoft.label()
    }
    label(title, box(if (back) 58 else 26, 15, 282, 46), 21)
    button(box(358, 17, 42, 42), AccountButton.ICON, glyph = IconChars.CLOSE, action = controller::dismiss)

    if (dialog == AccountDialog.Choose) {
        provider(controller, AccountType.Microsoft, box(24, 75, 368, 56), IconChars.MICROSOFT, MD3Theme.PRIMARY)
        provider(controller, AccountType.Cracked, box(24, 135, 368, 56), IconChars.PERSON, MD3Theme.PRIMARY)
        provider(controller, AccountType.TheAltening, box(24, 195, 368, 56), IconChars.LAYERS, MD3Theme.SECONDARY)
        provider(controller, AccountType.Session, box(24, 255, 368, 56), IconChars.SCHEDULE, MD3Theme.TERTIARY)
        return
    }

    val y = height - 72
    button(
        box(24, y, if (dialog is AccountDialog.Waiting) 368 else 156, 48),
        AccountButton.NEUTRAL, Gui.ACCOUNTS_CANCEL.getTranslatedName(), action = controller::dismiss,
    )
    val confirm = box(192, y, 200, 48)
    when (dialog) {
        is AccountDialog.Remove -> {
            val row = box(24, 77, 368, 72)
            fill(row, MD3Theme.SURFACE_CONTAINER_HIGHEST)
            identity(dialog.account, row, 16)
            label(Gui.ACCOUNTS_DELETE_HINT.getTranslatedName(), box(25, 160, 366, 42), 15, MD3Theme.TEXT_SECONDARY)
            button(
                confirm, AccountButton.DESTRUCTIVE, Gui.ACCOUNTS_DELETE_CONFIRM.getTranslatedName(),
                action = controller::confirm,
            )
        }

        is AccountDialog.Waiting -> label(
            Gui.ACCOUNTS_WAITING_MICROSOFT.getTranslatedName(),
            box(24, 85, 368, 100),
            16,
            MD3Theme.TEXT_SECONDARY,
            true,
        )

        AccountDialog.Failed -> {
            label(Gui.ACCOUNTS_MICROSOFT_ERROR.getTranslatedName(), box(24, 85, 368, 100), 16, MD3Theme.ERROR, true)
            button(confirm, AccountButton.PRIMARY, AccountType.Microsoft.label()) {
                controller.choose(AccountType.Microsoft)
            }
        }

        is AccountDialog.Form -> {
            val hint =
                if (dialog.type == AccountType.Cracked) Gui.ACCOUNTS_NAME_PLACEHOLDER else Gui.ACCOUNTS_TOKEN_PLACEHOLDER
            label(hint.getTranslatedName(), box(26, 84, 364, 34), 14, MD3Theme.TEXT_SECONDARY)
            input(controller.field, box(24, 123, 368, 54), hint.getTranslatedName(), false)
            button(
                confirm, AccountButton.PRIMARY, Gui.ACCOUNTS_ADD.getTranslatedName(),
                enabled = observe { controller.field.getText().isNotBlank() }, action = controller::confirm,
            )
        }

        AccountDialog.Choose -> Unit
    }
}

@Composable
private fun AccountView.provider(
    controller: AccountController,
    type: AccountType,
    r: UiRect,
    glyph: String,
    color: Color
) {
    if (hovered(r)) fill(r, MD3Theme.SURFACE_CONTAINER_HIGHEST)
    icon(glyph, r.x + 28 * s, r.centerY(), 22, color)
    label(type.label(), r.inset(58 * s, 0f), 16)
    icon(IconChars.CHEVRON_RIGHT, r.right() - 26 * s, r.centerY(), 18, MD3Theme.TEXT_SECONDARY)
    Element(r.bounds(), click { controller.choose(type) })
}
