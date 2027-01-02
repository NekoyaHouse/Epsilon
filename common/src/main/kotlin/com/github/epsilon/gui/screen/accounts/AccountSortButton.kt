package com.github.epsilon.gui.screen.accounts

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.github.epsilon.graphics.text.IconMapping

@Composable
internal fun AccountView.DrawSortButton(
    modifier: Modifier = Modifier,
    mode: AccountSortMode,
    expanded: Boolean,
    open: () -> Unit,
) {
    DropdownButton(
        modifier = modifier,
        label = mode.getLabel(),
        expanded = expanded,
        leadingGlyph = IconMapping.SORT,
        textSize = 15,
        centered = true,
        onClick = open,
    )
}

@Composable
internal fun AccountView.SortMenu(controller: AccountController, cursor: AccountSortMode) {
    DropdownMenu(
        anchor = layout.sortAnchor,
        items = AccountSortMode.entries,
        selected = controller.list.sortMode,
        highlighted = cursor,
        labelOf = AccountSortMode::getLabel,
        onSelect = controller::closeSortMenu,
    )
}
