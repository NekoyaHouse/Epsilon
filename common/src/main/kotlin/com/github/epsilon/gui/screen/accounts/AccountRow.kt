package com.github.epsilon.gui.screen.accounts

import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.accounts.Account
import com.github.epsilon.assets.i18n.EpsilonTranslations.Gui
import com.github.epsilon.graphics.text.IconMapping
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.MD3Theme
import java.awt.Color

@Composable
internal fun AccountView.DrawAccountRow(
    modifier: Modifier = Modifier,
    account: Account<*>,
    current: Boolean,
    selected: Boolean,
    busy: Boolean,
    controller: AccountController,
    select: () -> Unit
) {
    val hover = rememberHoverState()
    Box(
        modifier = modifier.hoverable(hover),
        events = click(select)
    ) {
        if (selected) OutlinedCard(
            modifier = Modifier.fillMaxSize(),
            color = MD3Theme.PRIMARY_CONTAINER,
            radius = 12,
            outline = MD3Theme.PRIMARY
        )
        else if (interactive && hover.hovered) Fill(
            modifier = Modifier.fillMaxSize(),
            color = MD3Theme.rowSurface(1f),
            radius = 12
        )
        Identity(
            modifier = Modifier.fillMaxSize(),
            account = account,
            head = 48,
            trailing = if (current || busy) 132 else 60,
            selected = selected
        ) {
            DrawUuidLine(account = account, selected = selected, controller = controller)
        }
        val end = Modifier
            .align(Alignment.CenterEnd)
            .padding(0.dp, 0.dp, 16.dp, 0.dp)
        when {
            busy -> Label(
                modifier = end
                    .width(94.dp)
                    .fillMaxHeight(),
                value = Gui.ACCOUNTS_BUSY.getTranslatedName(),
                size = 14,
                color = if (selected) MD3Theme.ON_PRIMARY_CONTAINER else MD3Theme.PRIMARY,
                centered = true
            )

            current -> {
                val status = if (selected) MD3Theme.ON_PRIMARY_CONTAINER else MD3Theme.SUCCESS
                Box(
                    modifier = end
                        .size(92.dp, 30.dp)
                        .background(MD3Theme.withAlpha(status, 24), 15.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Fill(
                        modifier = Modifier
                            .padding(horizontal = 12.dp)
                            .size(6.dp),
                        color = status,
                        radius = 3
                    )
                    Label(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(23.dp, 0.dp, 9.dp, 0.dp),
                        value = Gui.ACCOUNTS_CURRENT.getTranslatedName(),
                        size = 13,
                        color = status,
                        centered = true
                    )
                }
            }

            selected -> Icon(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(horizontal = 25.dp)
                    .size(22.dp)
                    .background(MD3Theme.PRIMARY, 11.dp),
                glyph = IconMapping.CHECK,
                size = 14,
                color = MD3Theme.ON_PRIMARY
            )

            else -> Icon(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .size(72.dp, 40.dp),
                glyph = IconMapping.CHEVRON_RIGHT,
                size = 19,
                color = MD3Theme.TEXT_SECONDARY
            )
        }
    }
}

@Composable
private fun AccountView.DrawUuidLine(account: Account<*>, selected: Boolean, controller: AccountController) {
    val uuid = account.uuidDisplay(controller.uuidFormat)
    val copied = controller.copiedUuid === account
    val tint = if (selected) MD3Theme.ON_PRIMARY_CONTAINER else MD3Theme.TEXT_SECONDARY
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Label(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            value = uuid.ifEmpty { Gui.ACCOUNTS_UUID_NONE.getTranslatedName() },
            size = 11,
            color = if (selected) MD3Theme.withAlpha(MD3Theme.ON_PRIMARY_CONTAINER, 200) else MD3Theme.TEXT_MUTED
        )
        if (uuid.isNotEmpty()) {
            UuidIconButton(
                glyph = if (copied) IconMapping.CHECK else IconMapping.CONTENT_COPY,
                color = if (copied) MD3Theme.SUCCESS else tint
            ) { controller.copyUuid(account) }
        }
    }
}

@Composable
private fun AccountView.UuidIconButton(
    glyph: String,
    color: Color = MD3Theme.TEXT_SECONDARY,
    action: () -> Unit,
) {
    val hover = rememberHoverState()
    val background = if (interactive && hover.hovered) MD3Theme.rowSurface(1f) else Color(0, 0, 0, 0)
    Box(
        modifier = Modifier
            .size(20.dp, 18.dp)
            .hoverable(hover)
            .background(background, 6.dp),
        events = click(action)
    ) {
        Icon(
            modifier = Modifier.fillMaxSize(),
            glyph = glyph,
            size = 13,
            color = color
        )
    }
}
