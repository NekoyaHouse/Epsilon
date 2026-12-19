package com.github.epsilon.gui.screen.accounts

import com.github.epsilon.accounts.types.CrackedAccount
import kotlin.test.*

class AccountListStateTest {
    @Test
    fun sortMenuChangesOrderOnlyOnConfirmation() {
        val controller = AccountController()
        val list = controller.list
        val first = CrackedAccount("Zoe")
        val second = CrackedAccount("Alex")
        list.refresh(listOf(first, second), "")
        controller.openSortMenu()
        controller.moveSortCursor(-1)
        assertEquals(AccountSortMode.TYPE, controller.sortCursor)
        controller.closeSortMenu()
        assertNull(controller.sortCursor)
        assertEquals(AccountSortMode.ADDED, list.sortMode)
        assertSame(first, list.visible.first())

        controller.openSortMenu()
        controller.moveSortCursor(1)
        assertEquals(AccountSortMode.NAME, controller.sortCursor)
        assertSame(first, list.visible.first())
        controller.closeSortMenu(controller.sortCursor)
        assertEquals(AccountSortMode.NAME, list.sortMode)
        assertSame(second, list.visible.first())
        assertSame(first, list.selected)
        assertNull(controller.sortCursor)
    }

    @Test
    fun selectionFollowsVisibleInstancesAndScrollBounds() {
        val accounts = List(8) { CrackedAccount("player$it") }
        val list = AccountListState()
        list.refresh(accounts, "")
        list.scrollBy(20f)
        assertEquals(3f, list.scroll)
        list.select(accounts.last())
        list.refresh(accounts, "PLAYER7")
        assertSame(accounts.last(), list.selected)
        assertEquals(0f, list.scroll)
        list.refresh(accounts, "")
        assertSame(accounts.last(), list.selected)
        assertEquals(3f, list.scroll)
        list.move(1)
        assertSame(accounts.first(), list.selected)
        assertEquals(0f, list.scroll)

        val replacement = CrackedAccount("player0")
        list.refresh(listOf(replacement) + accounts.drop(1), "")
        assertSame(replacement, list.visible.first())
        assertSame(replacement, list.selected)
        list.refresh(emptyList(), "")
        assertNull(list.selected)
    }
}
