package com.github.epsilon.gui.screen.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.assets.i18n.EpsilonTranslations.Gui
import com.github.epsilon.graphics.render2d.Render2DTexture
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.MD3Theme
import java.awt.Color

@Composable
internal fun AccountView.Panel(controller: AccountController, close: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize()) {
        OutlinedCard(
            modifier = Modifier.fillMaxSize(),
            color = MD3Theme.WINDOW_SURFACE,
            radius = 24,
            shadowBlur = MD3Theme.PANEL_SHADOW_BLUR
        )
        Column(modifier = Modifier.fillMaxSize()) {
            DrawHeader(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(92.dp),
                controller = controller,
                close = close
            )
            AccountColumns(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                list = { DrawList(controller) },
                preview = { DrawPreview(controller) },
                actions = { DrawActions(controller) }
            )
        }
    }
}

@Composable
private fun AccountView.DrawHeader(
    modifier: Modifier = Modifier,
    controller: AccountController,
    close: () -> Unit
) {
    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(30.dp, 0.dp, 14.dp, 0.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Canvas(modifier = Modifier.size(50.dp, 26.dp)) {
                addTexture(
                    Render2DTexture.IdentifierRef(AccountView.LOGO, true), it.x, it.y, it.width, it.height,
                    0f, 0f, 1f, 1f, Color.WHITE
                )
            }
            Spacer(modifier = Modifier.width(16.dp))
            Label(
                modifier = Modifier.size(114.dp, 52.dp),
                value = Gui.ACCOUNTS_TITLE.getTranslatedName(),
                size = 26
            )
            Spacer(modifier = Modifier.width(6.dp))
            Label(
                modifier = Modifier
                    .size(36.dp, 24.dp)
                    .background(MD3Theme.SURFACE_CONTAINER_HIGH, 8.dp),
                value = controller.list.total.toString(),
                size = 14,
                color = MD3Theme.TEXT_SECONDARY,
                centered = true
            )
            Spacer(modifier = Modifier.weight(1f))
            ActionButton(
                modifier = Modifier.size(130.dp, 42.dp),
                style = AccountButton.TONAL,
                title = Gui.ACCOUNTS_ADD_TITLE.getTranslatedName(),
                glyph = IconChars.ADD,
                enabled = controller.busyAccount == null,
                action = controller::chooseProvider
            )
            Spacer(modifier = Modifier.width(20.dp))
            Fill(
                modifier = Modifier.size(1.dp, 22.dp),
                color = MD3Theme.OUTLINE_SOFT,
                radius = 0
            )
            Spacer(modifier = Modifier.width(11.dp))
            ActionButton(
                modifier = Modifier.size(42.dp),
                style = AccountButton.ICON,
                glyph = IconChars.CLOSE,
                action = close
            )
        }
        Fill(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .height(1.dp),
            color = MD3Theme.OUTLINE_SOFT,
            radius = 0
        )
    }
}

@Composable
private fun AccountView.DrawList(controller: AccountController) {
    val list = controller.list
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(46.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Input(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            control = controller.search,
            placeholder = Gui.ACCOUNTS_SEARCH_PLACEHOLDER.getTranslatedName(),
            search = true
        )
        DrawSortButton(
            modifier = Modifier
                .width(148.dp)
                .fillMaxHeight()
                .track(layout.sortAnchor),
            mode = list.sortMode,
            expanded = controller.sortCursor != null,
            open = controller::openSortMenu
        )
    }
    val rows = list.visible
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f)
    ) {
        if (rows.isEmpty()) {
            val empty = observe { controller.search.isEmpty() }
            val message = if (empty) Gui.ACCOUNTS_EMPTY else Gui.ACCOUNTS_SEARCH_EMPTY
            Label(
                modifier = Modifier
                    .fillMaxSize()
                    .offset(y = (-16).dp),
                value = message.getTranslatedName(),
                size = 20,
                centered = true
            )
            if (empty) Label(
                modifier = Modifier
                    .fillMaxSize()
                    .offset(y = 17.dp),
                value = Gui.ACCOUNTS_EMPTY_HINT.getTranslatedName(),
                size = 15,
                color = MD3Theme.TEXT_SECONDARY,
                centered = true
            )
        } else {
            FixedLazyColumn(
                modifier = Modifier.fillMaxSize(),
                count = rows.size,
                visibleCount = AccountLayout.VISIBLE_ROWS,
                itemHeight = AccountLayout.ROW_HEIGHT.dp,
                gap = AccountLayout.ROW_GAP.dp,
                scroll = list.scroll,
                scrollBy = list::scrollBy,
                itemKey = { rows[it] },
            ) { i ->
                val account = rows[i]
                val selected = list.selected === account
                DrawAccountRow(
                    modifier = Modifier.fillMaxSize(),
                    account = account,
                    current = controller.isCurrent(account),
                    selected = selected,
                    busy = controller.busyAccount === account
                ) { list.select(account) }
                if (i < rows.lastIndex && !selected && rows[i + 1] !== list.selected) {
                    Fill(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .height(1.dp)
                            .padding(horizontal = 16.dp)
                            .offset(y = 5.dp),
                        color = MD3Theme.OUTLINE_SOFT,
                        radius = 0
                    )
                }
            }
        }
    }
}

@Composable
private fun AccountView.DrawPreview(controller: AccountController) {
    OutlinedCard(
        modifier = Modifier.fillMaxSize(),
        color = MD3Theme.SURFACE_CONTAINER_LOW,
        radius = 16
    )
    Spacer(
        modifier = Modifier
            .fillMaxWidth()
            .height(342.dp)
            .padding(2.dp, 4.dp, 2.dp, 0.dp)
            .track(layout.modelSlot)
    )
    val account = controller.list.selected ?: return
    Column(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .padding(14.dp, 0.dp, 14.dp, 10.dp),
        verticalArrangement = Arrangement.spacedBy((-4).dp)
    ) {
        Label(
            modifier = Modifier
                .fillMaxWidth()
                .height(36.dp),
            value = account.username,
            size = 21,
            centered = true
        )
        Label(
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp),
            value = account.type.label(),
            size = 14,
            color = MD3Theme.TEXT_SECONDARY,
            centered = true
        )
    }
}

@Composable
private fun AccountView.DrawActions(controller: AccountController) {
    val account = controller.list.selected ?: return
    val busy = controller.busyAccount != null
    val current = controller.isCurrent(account)
    val caption = when {
        busy -> Gui.ACCOUNTS_BUSY
        current -> Gui.ACCOUNTS_CURRENT
        else -> Gui.ACCOUNTS_LOGIN
    }
    ActionButton(
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight(),
        style = AccountButton.PRIMARY,
        title = caption.getTranslatedName(),
        glyph = IconChars.LOGIN,
        size = 18,
        enabled = !busy && !current
    ) { controller.login(account) }
    ActionButton(
        modifier = Modifier
            .width(52.dp)
            .fillMaxHeight(),
        style = AccountButton.NEUTRAL,
        glyph = IconChars.DELETE,
        enabled = !busy
    ) { controller.requestRemoval(account) }
}
