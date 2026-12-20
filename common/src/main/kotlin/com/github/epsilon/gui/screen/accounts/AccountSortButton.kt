package com.github.epsilon.gui.screen.accounts

import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.MD3Theme

@Composable
internal fun AccountView.DrawSortButton(
    modifier: Modifier = Modifier,
    mode: AccountSortMode,
    expanded: Boolean,
    open: () -> Unit
) {
    val hover = rememberHoverState()
    val color = MD3Theme.rowSurface(if (expanded || interactive && hover.hovered) 1f else 0f)
    Box(
        modifier = modifier
            .hoverable(hover)
            .background(color, 10.dp),
        events = click(open)
    ) {
        Icon(
            modifier = Modifier
                .width(46.dp)
                .fillMaxHeight(),
            glyph = IconChars.SORT,
            size = 18,
            color = MD3Theme.TEXT_SECONDARY
        )
        Label(
            modifier = Modifier
                .fillMaxSize()
                .padding(39.dp, 0.dp, 36.dp, 0.dp),
            value = mode.getLabel(),
            size = 15,
            centered = true
        )
        val arrow = if (expanded) IconChars.KEYBOARD_ARROW_UP else IconChars.KEYBOARD_ARROW_DOWN
        Icon(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .width(44.dp)
                .fillMaxHeight(),
            glyph = arrow,
            size = 16,
            color = MD3Theme.TEXT_SECONDARY
        )
    }
}

@Composable
internal fun AccountView.SortMenu(controller: AccountController, cursor: AccountSortMode) {
    val modes = AccountSortMode.entries
    BelowAnchor(
        anchor = layout.sortAnchor,
        gap = 6.dp
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height((12 + 40 * modes.size).dp)
        ) {
            OutlinedCard(
                modifier = Modifier.fillMaxSize(),
                color = MD3Theme.withAlpha(MD3Theme.SURFACE_CONTAINER_HIGH, 255),
                radius = 12,
                shadowBlur = MD3Theme.POPUP_SHADOW_BLUR / layout.scale,
                shadowColor = MD3Theme.withAlpha(MD3Theme.SHADOW, MD3Theme.POPUP_SHADOW_ALPHA)
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(6.dp)
            ) {
                for (mode in modes) {
                    val selected = mode == controller.list.sortMode
                    val hover = rememberHoverState()
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp)
                            .hoverable(hover),
                        events = click { controller.closeSortMenu(mode) }
                    ) {
                        if (mode == cursor) Fill(
                            modifier = Modifier.fillMaxSize(),
                            color = MD3Theme.withAlpha(MD3Theme.PRIMARY, 28),
                            radius = 8
                        )
                        if (hover.hovered) Fill(
                            modifier = Modifier.fillMaxSize(),
                            color = MD3Theme.withAlpha(MD3Theme.PRIMARY, 18),
                            radius = 8
                        )
                        if (selected) Icon(
                            modifier = Modifier
                                .width(36.dp)
                                .fillMaxHeight(),
                            glyph = IconChars.CHECK,
                            size = 16,
                            color = MD3Theme.PRIMARY
                        )
                        Label(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(34.dp, 0.dp, 6.dp, 0.dp),
                            value = mode.getLabel(),
                            size = 15,
                            color = if (selected) MD3Theme.PRIMARY else MD3Theme.TEXT_PRIMARY
                        )
                    }
                }
            }
        }
    }
}
