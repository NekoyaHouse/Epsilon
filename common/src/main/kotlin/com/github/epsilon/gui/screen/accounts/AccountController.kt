package com.github.epsilon.gui.screen.accounts

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.github.epsilon.accounts.Account
import com.github.epsilon.accounts.AccountType
import com.github.epsilon.accounts.MicrosoftLogin
import com.github.epsilon.accounts.types.CrackedAccount
import com.github.epsilon.accounts.types.MicrosoftAccount
import com.github.epsilon.accounts.types.SessionAccount
import com.github.epsilon.accounts.types.TheAlteningAccount
import com.github.epsilon.gui.lib.control.UiTextField
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.managers.AccountManager
import com.github.epsilon.managers.AsyncManager
import java.util.concurrent.atomic.AtomicReference

internal sealed interface AccountDialog {
    data object Choose : AccountDialog
    class Form(val type: AccountType) : AccountDialog
    class Remove(val account: Account<*>) : AccountDialog
    class Waiting : AccountDialog
    data object Failed : AccountDialog
}

internal class AccountController {
    val list = AccountListState()
    val search = UiTextField(32)
    val field = UiTextField(TOKEN_MAX_LENGTH)
    var dialog by mutableStateOf<AccountDialog?>(null)
        private set

    private val authenticating = AtomicReference<Account<*>?>(null)
    val busyAccount get() = authenticating.get()

    fun refresh() = list.refresh(AccountManager.getAccounts(), search.getText())

    var sortCursor by mutableStateOf<AccountSortMode?>(null)
        private set

    fun openSortMenu() {
        sortCursor = list.sortMode
    }

    fun moveSortCursor(delta: Int) {
        val cursor = sortCursor ?: return
        val modes = AccountSortMode.entries
        sortCursor = modes[(cursor.ordinal + delta).mod(modes.size)]
    }

    fun closeSortMenu(choice: AccountSortMode? = null) {
        sortCursor = null
        if (choice != null && choice != list.sortMode) list.sort(choice)
    }

    fun chooseProvider() = show(AccountDialog.Choose)

    fun requestRemoval(account: Account<*>) {
        if (busyAccount == null) show(AccountDialog.Remove(account))
    }

    fun dismiss() = show(null)

    private fun show(next: AccountDialog?) {
        if (dialog is AccountDialog.Waiting) MicrosoftLogin.stopServer()
        search.blur()
        field.blur()
        field.clear()
        closeSortMenu()
        dialog = next
        if (next is AccountDialog.Form) {
            field.setMaxLength(if (next.type == AccountType.Cracked) CRACKED_NAME_MAX_LENGTH else TOKEN_MAX_LENGTH)
        }
    }

    fun choose(type: AccountType) {
        if (type != AccountType.Microsoft) {
            show(AccountDialog.Form(type))
            return
        }
        val request = AccountDialog.Waiting()
        show(request)
        MicrosoftLogin.getRefreshToken { token ->
            mc.execute {
                if (dialog !== request) return@execute
                if (token.isBlank()) {
                    show(AccountDialog.Failed)
                } else {
                    dismiss()
                    addAccount(MicrosoftAccount(token))
                }
            }
        }
    }

    fun confirm() {
        when (val active = dialog) {
            is AccountDialog.Remove -> {
                if (busyAccount == null && AccountManager.getAccounts().any { it === active.account }) {
                    AccountManager.remove(active.account)
                }
                dismiss()
                refresh()
            }

            is AccountDialog.Form -> {
                val input = field.getText().trim()
                if (input.isBlank()) return
                val account = when (active.type) {
                    AccountType.Cracked -> CrackedAccount(input)
                    AccountType.TheAltening -> TheAlteningAccount(input)
                    AccountType.Session -> SessionAccount(input)
                    AccountType.Microsoft -> return
                }
                dismiss()
                addAccount(account)
            }

            else -> Unit
        }
    }

    fun login(account: Account<*>) {
        if (isCurrent(account) || !authenticating.compareAndSet(null, account)) return

        AsyncManager.execute {
            try {
                if (account.fetchInfo() && account.login() && account.type != AccountType.Cracked) {
                    account.cache.loadHead()
                }
            } finally {
                authenticating.set(null)
            }
        }
    }

    private fun addAccount(account: Account<*>) {
        if (AccountManager.exists(account) || !authenticating.compareAndSet(null, account)) return

        AsyncManager.execute {
            try {
                if (!account.fetchInfo()) return@execute
                AccountManager.add(account)
                if (account.type != AccountType.Cracked) account.cache.loadHead()
            } finally {
                authenticating.set(null)
            }
        }
    }

    fun isCurrent(account: Account<*>): Boolean {
        val cachedUuid = account.cache.uuid
        if (cachedUuid.isNotBlank()) {
            val currentUuid = mc.user.profileId.toString().replace("-", "")
            return currentUuid.equals(cachedUuid.replace("-", ""), ignoreCase = true)
        }
        return mc.user.name.equals(account.username, ignoreCase = true)
    }

    private companion object {
        private const val CRACKED_NAME_MAX_LENGTH = 16
        private const val TOKEN_MAX_LENGTH = 4096
    }
}
