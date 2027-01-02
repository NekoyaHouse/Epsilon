package com.github.epsilon.gui.screen.accounts

import androidx.compose.runtime.*
import com.github.epsilon.accounts.*
import com.github.epsilon.accounts.types.CrackedAccount
import com.github.epsilon.accounts.types.MicrosoftAccount
import com.github.epsilon.accounts.types.SessionAccount
import com.github.epsilon.accounts.types.TheAlteningAccount
import com.github.epsilon.assets.i18n.EpsilonTranslations.Gui
import com.github.epsilon.gui.lib.control.UiTextField
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.managers.AccountManager
import com.github.epsilon.managers.AsyncManager
import java.io.File
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal sealed interface AccountDialog {
    data object Choose : AccountDialog
    class Form(val type: AccountType) : AccountDialog
    class Remove(val account: Account) : AccountDialog
    class Skin(val account: MicrosoftAccount) : AccountDialog
    class Waiting : AccountDialog
    data object Failed : AccountDialog
}

internal enum class SkinNotice {
    UPLOAD_ERROR,
    RATE_LIMITED,
    UNAUTHORIZED,
}

internal class AccountController {
    val list = AccountListState()
    val search = UiTextField(32)
    val field = UiTextField(TOKEN_MAX_LENGTH)

    var appearanceRevision by mutableIntStateOf(0)
        private set

    val cape = CapePanelState { appearanceRevision++ }

    var dialog by mutableStateOf<AccountDialog?>(null)
        private set

    var skinFile by mutableStateOf<File?>(null)
        private set
    var skinBusy by mutableStateOf(false)
        private set
    var skinNotice by mutableStateOf<SkinNotice?>(null)
        private set

    var uuidFormat by mutableStateOf(UuidFormat.HYPHENATED)
        private set
    var uuidFormatMenu by mutableStateOf(false)
        private set
    var copiedUuid by mutableStateOf<Account?>(null, referentialEqualityPolicy())
        private set
    var elytraPreview by mutableStateOf(false)
        private set
    var skinRevision by mutableIntStateOf(0)
        private set

    var sortCursor by mutableStateOf<AccountSortMode?>(null)
        private set

    private val authenticating = AtomicReference<Account?>(null)
    private val skinDialogOpen = AtomicBoolean(false)
    private var copiedResetTask: ScheduledFuture<*>? = null

    val busyAccount: Account? get() = authenticating.get()

    fun tick() {
        refresh()
        val selected = list.selected
        cape.tick(selected, canManageAppearance(selected))
    }

    fun refresh() = list.refresh(AccountManager.getAccounts(), search.getText())

    fun openSortMenu() {
        uuidFormatMenu = false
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

    fun requestRemoval(account: Account) {
        if (busyAccount == null) show(AccountDialog.Remove(account))
    }

    fun dismiss() = show(null)

    private fun show(next: AccountDialog?) {
        if (dialog is AccountDialog.Waiting) MicrosoftLogin.stopServer()
        uuidFormatMenu = false
        search.blur()
        field.blur()
        field.clear()
        closeSortMenu()
        if (next !is AccountDialog.Skin) {
            skinFile = null
            skinNotice = null
            skinBusy = false
        }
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
                if (token.isNullOrBlank()) {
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
                if (busyAccount == null) AccountManager.remove(active.account)
                dismiss()
                refresh()
            }

            is AccountDialog.Skin -> confirmSkin()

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

    fun login(account: Account) {
        if (isCurrent(account) || !authenticating.compareAndSet(null, account)) return

        AsyncManager.execute {
            try {
                if (account.fetchInfo() && account.login()) {
                    account.loadHead()
                }
            } finally {
                authenticating.set(null)
                mc.execute { appearanceRevision++ }
            }
        }
    }

    private fun addAccount(account: Account) {
        if (AccountManager.exists(account) || !authenticating.compareAndSet(null, account)) return

        AsyncManager.execute {
            try {
                if (!account.fetchInfo()) return@execute
                if (AccountManager.add(account)) {
                    account.loadHead()
                }
            } finally {
                authenticating.set(null)
                mc.execute { appearanceRevision++ }
            }
        }
    }

    fun isCurrent(account: Account): Boolean {
        val cachedUuid = account.cache.uuid
        if (cachedUuid.isNotBlank()) {
            return Account.normalizeUuid(mc.user.profileId.toString()) == Account.normalizeUuid(cachedUuid)
        }
        return mc.user.name.equals(account.username, ignoreCase = true)
    }

    fun canManageAppearance(account: Account?): Boolean {
        appearanceRevision
        return account is MicrosoftAccount && account.hasRefreshToken
    }

    fun openUuidFormatMenu() {
        sortCursor = null
        uuidFormatMenu = !uuidFormatMenu
    }

    fun closeUuidFormatMenu() {
        uuidFormatMenu = false
    }

    fun selectUuidFormat(format: UuidFormat) {
        uuidFormat = format
        uuidFormatMenu = false
    }

    fun copyUuid(account: Account) {
        val value = account.uuidDisplay(uuidFormat)
        if (value.isEmpty()) return
        mc.keyboardHandler.setClipboard(value)
        copiedUuid = account
        copiedResetTask?.cancel(false)
        var scheduled: ScheduledFuture<*>? = null
        scheduled = AsyncManager.schedule(COPY_FEEDBACK_MS) {
            mc.execute {
                if (copiedResetTask === scheduled) {
                    copiedResetTask = null
                    if (copiedUuid === account) copiedUuid = null
                }
            }
        }
        copiedResetTask = scheduled
    }

    fun toggleElytraPreview() {
        elytraPreview = !elytraPreview
    }

    fun toggleCapePanel() {
        cape.toggle(list.selected as? MicrosoftAccount)
    }

    fun openSkinDialog(account: Account) {
        val microsoft = account as? MicrosoftAccount ?: return
        if (!canManageAppearance(microsoft)) return
        skinFile = null
        skinNotice = null
        skinBusy = false
        show(AccountDialog.Skin(microsoft))
    }

    fun chooseSkinFile() {
        if (dialog !is AccountDialog.Skin || skinBusy) return
        if (!skinDialogOpen.compareAndSet(false, true)) return
        val title = Gui.ACCOUNTS_SKIN_TITLE.getTranslatedName()
        AsyncManager.execute {
            val file = try {
                NativeFileDialog.choosePng(title)
            } finally {
                skinDialogOpen.set(false)
            } ?: return@execute
            mc.execute {
                if (dialog is AccountDialog.Skin) {
                    skinFile = file
                    skinNotice = null
                }
            }
        }
    }

    fun confirmSkin() {
        val active = dialog as? AccountDialog.Skin ?: return
        val file = skinFile ?: return
        if (skinBusy) return
        skinBusy = true
        skinNotice = null
        AsyncManager.execute {
            val bytes = runCatching { file.readBytes() }.getOrNull()
            if (bytes == null) {
                mc.execute {
                    if (dialog !== active) return@execute
                    skinBusy = false
                    skinNotice = SkinNotice.UPLOAD_ERROR
                    appearanceRevision++
                }
                return@execute
            }
            val result = runCatching { active.account.uploadSkin(bytes) }.getOrDefault(ProfileApiResult.NetworkError)
            mc.execute {
                if (dialog !== active) return@execute
                skinBusy = false
                if (result is ProfileApiResult.Success) {
                    active.account.cache.applyUploadedSkin(bytes)
                    LocalProfileTextures.refresh(active.account)
                    dismiss()
                    skinRevision++
                } else {
                    skinNotice = when (result) {
                        is ProfileApiResult.RateLimited -> SkinNotice.RATE_LIMITED
                        is ProfileApiResult.Unauthorized -> SkinNotice.UNAUTHORIZED
                        else -> SkinNotice.UPLOAD_ERROR
                    }
                }
                appearanceRevision++
            }
        }
    }

    fun reset() {
        dismiss()
        closeUuidFormatMenu()
        cape.close()
        copiedResetTask?.cancel(false)
        copiedResetTask = null
        copiedUuid = null
    }

    companion object {
        private const val CRACKED_NAME_MAX_LENGTH = 16
        private const val TOKEN_MAX_LENGTH = 4096
        private const val COPY_FEEDBACK_MS = 1200L
    }
}
