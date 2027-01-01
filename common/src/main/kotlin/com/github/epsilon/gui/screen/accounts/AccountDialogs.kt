package com.github.epsilon.gui.screen.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.accounts.AccountType
import com.github.epsilon.assets.i18n.EpsilonTranslations.Gui
import com.github.epsilon.graphics.text.IconMapping
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.MD3Theme
import java.awt.Color

@Composable
internal fun AccountView.Dialog(dialog: AccountDialog, controller: AccountController) {
    val height = when (dialog) {
        AccountDialog.Choose -> 336
        is AccountDialog.Remove -> 312
        is AccountDialog.Skin -> 344
        else -> 290
    }
    Box(modifier = Modifier.size(416.dp, height.dp)) {
        OutlinedCard(
            modifier = Modifier.fillMaxSize(),
            color = MD3Theme.SURFACE_CONTAINER_HIGH,
            radius = 19,
            shadowBlur = MD3Theme.POPUP_SHADOW_BLUR / layout.scale,
            shadowColor = MD3Theme.shadow(MD3Theme.POPUP_SHADOW_ALPHA)
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(0.dp, 15.dp, 0.dp, 24.dp)
        ) {
            DialogHeader(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
                dialog = dialog,
                controller = controller
            )
            if (dialog == AccountDialog.Choose) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp, 14.dp, 24.dp, 0.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Provider(controller, AccountType.Microsoft, IconMapping.MICROSOFT, MD3Theme.PRIMARY)
                    Provider(controller, AccountType.Cracked, IconMapping.PERSON, MD3Theme.PRIMARY)
                    Provider(controller, AccountType.TheAltening, IconMapping.LAYERS, MD3Theme.SECONDARY)
                    Provider(controller, AccountType.Session, IconMapping.SCHEDULE, MD3Theme.TERTIARY)
                }
            } else {
                DialogBody(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 24.dp),
                    dialog = dialog,
                    controller = controller
                )
                DialogActions(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .padding(horizontal = 24.dp),
                    dialog = dialog,
                    controller = controller
                )
            }
        }
    }
}

@Composable
private fun AccountView.DialogHeader(
    modifier: Modifier = Modifier,
    dialog: AccountDialog,
    controller: AccountController
) {
    val back = dialog is AccountDialog.Form || dialog is AccountDialog.Waiting || dialog == AccountDialog.Failed
    val title = when (dialog) {
        AccountDialog.Choose -> Gui.ACCOUNTS_ADD_TITLE.getTranslatedName()
        is AccountDialog.Remove -> Gui.ACCOUNTS_DELETE_TITLE.getTranslatedName()
        is AccountDialog.Skin -> Gui.ACCOUNTS_SKIN_TITLE.getTranslatedName()
        is AccountDialog.Form -> dialog.type.label()
        is AccountDialog.Waiting, AccountDialog.Failed -> AccountType.Microsoft.label()
    }
    Row(
        modifier = modifier.padding(if (back) 12.dp else 26.dp, 0.dp, 16.dp, 0.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (back) {
            ActionButton(
                modifier = Modifier.size(42.dp),
                style = AccountButton.ICON,
                glyph = IconMapping.ARROW_BACK,
                action = controller::chooseProvider
            )
            Spacer(modifier = Modifier.width(4.dp))
        }
        Label(
            modifier = Modifier
                .width(282.dp)
                .fillMaxHeight(),
            value = title,
            size = 21
        )
        Spacer(modifier = Modifier.weight(1f))
        ActionButton(
            modifier = Modifier.size(42.dp),
            style = AccountButton.ICON,
            glyph = IconMapping.CLOSE,
            action = controller::dismiss
        )
    }
}

@Composable
private fun AccountView.DialogBody(
    modifier: Modifier = Modifier,
    dialog: AccountDialog,
    controller: AccountController
) {
    Column(modifier = modifier) {
        when (dialog) {
            is AccountDialog.Remove -> {
                Spacer(modifier = Modifier.height(16.dp))
                Identity(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(72.dp)
                        .background(MD3Theme.SURFACE_CONTAINER_HIGHEST, 10.dp),
                    account = dialog.account,
                    head = 40,
                    trailing = 16
                )
                Spacer(modifier = Modifier.height(11.dp))
                Label(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                        .padding(horizontal = 1.dp),
                    value = Gui.ACCOUNTS_DELETE_HINT.getTranslatedName(),
                    size = 15,
                    color = MD3Theme.TEXT_SECONDARY
                )
            }

            is AccountDialog.Waiting, AccountDialog.Failed -> {
                Spacer(modifier = Modifier.height(24.dp))
                val failed = dialog == AccountDialog.Failed
                val label = if (failed) Gui.ACCOUNTS_MICROSOFT_ERROR else Gui.ACCOUNTS_WAITING_MICROSOFT
                Label(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(100.dp),
                    value = label.getTranslatedName(),
                    size = 16,
                    color = if (failed) MD3Theme.ERROR else MD3Theme.TEXT_SECONDARY,
                    centered = true
                )
            }

            is AccountDialog.Form -> {
                val hint =
                    if (dialog.type == AccountType.Cracked) Gui.ACCOUNTS_NAME_PLACEHOLDER else Gui.ACCOUNTS_TOKEN_PLACEHOLDER
                Spacer(modifier = Modifier.height(23.dp))
                Label(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .padding(horizontal = 2.dp),
                    value = hint.getTranslatedName(),
                    size = 14,
                    color = MD3Theme.TEXT_SECONDARY
                )
                Spacer(modifier = Modifier.height(5.dp))
                Input(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp),
                    control = controller.field,
                    placeholder = hint.getTranslatedName(),
                    search = false
                )
            }

            is AccountDialog.Skin -> {
                Spacer(modifier = Modifier.height(14.dp))
                Label(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                        .padding(horizontal = 2.dp),
                    value = Gui.ACCOUNTS_SKIN_HINT.getTranslatedName(),
                    size = 14,
                    color = MD3Theme.TEXT_SECONDARY
                )
                Spacer(modifier = Modifier.height(10.dp))
                ActionButton(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    style = AccountButton.NEUTRAL,
                    title = Gui.ACCOUNTS_SKIN_CHOOSE.getTranslatedName(),
                    glyph = IconMapping.FOLDER,
                    size = 15,
                    enabled = !controller.skinBusy,
                    action = controller::chooseSkinFile
                )
                Spacer(modifier = Modifier.height(10.dp))
                Label(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(24.dp)
                        .padding(horizontal = 4.dp),
                    value = controller.skinFile?.name ?: Gui.ACCOUNTS_SKIN_NONE.getTranslatedName(),
                    size = 13,
                    color = if (controller.skinFile != null) MD3Theme.TEXT_PRIMARY else MD3Theme.TEXT_MUTED
                )
                Spacer(modifier = Modifier.height(4.dp))
                val notice = when (controller.skinNotice) {
                    SkinNotice.UPLOAD_ERROR -> Gui.ACCOUNTS_SKIN_ERROR
                    SkinNotice.RATE_LIMITED -> Gui.ACCOUNTS_NETWORK_RATE_LIMIT
                    SkinNotice.UNAUTHORIZED -> Gui.ACCOUNTS_NETWORK_UNAUTHORIZED
                    null -> null
                }
                if (notice != null) {
                    Label(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(24.dp)
                            .padding(horizontal = 4.dp),
                        value = notice.getTranslatedName(),
                        size = 13,
                        color = MD3Theme.ERROR
                    )
                }
            }

            AccountDialog.Choose -> Unit
        }
    }
}

@Composable
private fun AccountView.DialogActions(
    modifier: Modifier = Modifier,
    dialog: AccountDialog,
    controller: AccountController
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ActionButton(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            style = AccountButton.NEUTRAL,
            title = Gui.ACCOUNTS_CANCEL.getTranslatedName(),
            enabled = !(dialog is AccountDialog.Skin && controller.skinBusy),
            action = controller::dismiss
        )
        val confirm = Modifier
            .width(200.dp)
            .fillMaxHeight()
        when (dialog) {
            is AccountDialog.Remove -> ActionButton(
                modifier = confirm,
                style = AccountButton.DESTRUCTIVE,
                title = Gui.ACCOUNTS_DELETE_CONFIRM.getTranslatedName(),
                action = controller::confirm
            )

            is AccountDialog.Skin -> ActionButton(
                modifier = confirm,
                style = AccountButton.PRIMARY,
                title = if (controller.skinBusy) Gui.ACCOUNTS_SKIN_BUSY.getTranslatedName()
                else Gui.ACCOUNTS_SKIN_CONFIRM.getTranslatedName(),
                enabled = controller.skinFile != null && !controller.skinBusy,
                action = controller::confirm
            )

            AccountDialog.Failed -> ActionButton(
                modifier = confirm,
                style = AccountButton.PRIMARY,
                title = AccountType.Microsoft.label()
            ) {
                controller.choose(AccountType.Microsoft)
            }

            is AccountDialog.Form -> ActionButton(
                modifier = confirm,
                style = AccountButton.PRIMARY,
                title = Gui.ACCOUNTS_ADD.getTranslatedName(),
                enabled = observe { controller.field.getText().isNotBlank() },
                action = controller::confirm
            )

            else -> Unit
        }
    }
}

@Composable
private fun AccountView.Provider(controller: AccountController, type: AccountType, glyph: String, color: Color) {
    val hover = rememberHoverState()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .hoverable(hover),
        events = click { controller.choose(type) }
    ) {
        if (hover.hovered) Fill(
            modifier = Modifier.fillMaxSize(),
            color = MD3Theme.SURFACE_CONTAINER_HIGHEST
        )
        Icon(
            modifier = Modifier
                .width(56.dp)
                .fillMaxHeight(),
            glyph = glyph,
            size = 22,
            color = color
        )
        Label(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 58.dp),
            value = type.label(),
            size = 16
        )
        Icon(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .width(52.dp)
                .fillMaxHeight(),
            glyph = IconMapping.CHEVRON_RIGHT,
            size = 18,
            color = MD3Theme.TEXT_SECONDARY
        )
    }
}
