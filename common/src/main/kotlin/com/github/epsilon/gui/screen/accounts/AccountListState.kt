package com.github.epsilon.gui.screen.accounts

import androidx.compose.runtime.*
import com.github.epsilon.accounts.Account
import com.github.epsilon.gui.screen.accounts.AccountLayout.Companion.VISIBLE_ROWS
import com.github.epsilon.managers.TranslationManager

/** Selection follows account identity across filters, sorting and asynchronous account updates. */
internal class AccountListState {
    private class Entry(val account: Account<*>) {
        val name = account.username
        val type = account.type

        fun matches(other: Account<*>) = account === other && name == other.username && type == other.type
    }

    private var entries = emptyList<Entry>()
    var contentRevision by mutableLongStateOf(0L)
        private set
    private var query = ""
    private var revision = -1L
    var sortMode by mutableStateOf(AccountSortMode.ADDED)
        private set
    var visible by mutableStateOf<List<Account<*>>>(emptyList(), referentialEqualityPolicy())
        private set
    var selected by mutableStateOf<Account<*>?>(null, referentialEqualityPolicy())
        private set
    var scroll by mutableFloatStateOf(0f)
        private set

    val total get() = entries.size
    val maxScroll get() = (visible.size - VISIBLE_ROWS).coerceAtLeast(0).toFloat()

    fun refresh(accounts: List<Account<*>>, search: String) {
        val filter = search.trim()
        val language = TranslationManager.getRevision()
        if (filter == query && revision == language && accounts.size == entries.size &&
            accounts.withIndex().all { (i, account) -> entries.getOrNull(i)?.matches(account) == true }
        ) return

        query = filter
        revision = language
        entries = accounts.map(::Entry)
        contentRevision++
        rebuild()
    }

    fun sort(mode: AccountSortMode) {
        sortMode = mode
        rebuild()
    }

    private fun rebuild() {
        val rows = ArrayList<Account<*>>()
        for (entry in entries) {
            if (query.isEmpty() || entry.name.contains(query, true) ||
                entry.type.name.contains(query, true) || entry.type.label().contains(query, true)
            ) rows.add(entry.account)
        }
        sortMode.getComparator()?.let(rows::sortWith)
        visible = rows
        select(rows.firstOrNull { it === selected } ?: rows.firstOrNull())
    }

    fun select(account: Account<*>?) {
        val index = visible.indexOfFirst { it === account }
        selected = visible.getOrNull(index)
        scroll = if (index < 0) 0f else scroll.coerceIn(index - VISIBLE_ROWS + 1f, index.toFloat())
            .coerceIn(0f, maxScroll)
    }

    fun move(delta: Int) {
        if (visible.isEmpty()) return
        val index = visible.indexOfFirst { it === selected }
        select(visible[(index + delta).mod(visible.size)])
    }

    fun scrollBy(rows: Float) {
        scroll = (scroll + rows).coerceIn(0f, maxScroll)
    }
}
