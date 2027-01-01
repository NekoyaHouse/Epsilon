package com.github.epsilon.gui.screen.accounts

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import com.github.epsilon.accounts.Account
import com.github.epsilon.accounts.AccountType
import com.github.epsilon.accounts.LocalProfileTextures
import com.github.epsilon.accounts.MicrosoftLogin
import com.github.epsilon.accounts.MicrosoftProfileApi
import com.github.epsilon.accounts.ProfileApiResult
import com.github.epsilon.accounts.types.CrackedAccount
import com.github.epsilon.accounts.types.MicrosoftAccount
import com.github.epsilon.accounts.types.SessionAccount
import com.github.epsilon.accounts.types.TheAlteningAccount
import com.github.epsilon.assets.i18n.EpsilonTranslations.Gui
import com.github.epsilon.Constants
import com.github.epsilon.gui.lib.control.UiTextField
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.managers.AccountManager
import com.github.epsilon.managers.AsyncManager
import net.minecraft.core.UUIDUtil
import java.io.File
import java.util.concurrent.atomic.AtomicReference

internal sealed interface AccountDialog {
    data object Choose : AccountDialog
    class Form(val type: AccountType) : AccountDialog
    class Remove(val account: Account<*>) : AccountDialog
    class Skin(val account: MicrosoftAccount) : AccountDialog
    class Waiting : AccountDialog
    data object Failed : AccountDialog
}

internal enum class CapeNotice {
    LOAD_ERROR,
    SELECT_ERROR,
    RATE_LIMITED,
    UNAUTHORIZED,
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
    var dialog by mutableStateOf<AccountDialog?>(null)
        private set

    var appearanceRevision by mutableIntStateOf(0)
        private set

    var capePanelOpen by mutableStateOf(false)
        private set
    var capeLoading by mutableStateOf(false)
        private set
    var capeLoaded by mutableStateOf(false)
        private set
    var capeNotice by mutableStateOf<CapeNotice?>(null)
        private set
    var capes by mutableStateOf<List<MicrosoftProfileApi.Cape>>(emptyList())
        private set
    var capeBusyId by mutableStateOf<String?>(null)
        private set

    private var capeOwner: MicrosoftAccount? = null
    private var capeRateLimitedUntil = 0L
    private var autoRetryToken: Any? = null
    val capeSearch = UiTextField(32)
    var capeRevision by mutableIntStateOf(0)
        private set
    private var capeScroll = 0f
    private var capeVisible: List<MicrosoftProfileApi.Cape> = emptyList()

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
    var copiedUuid by mutableStateOf<Account<*>?>(null, referentialEqualityPolicy())
        private set
    var elytraPreview by mutableStateOf(false)
        private set
    var skinRevision by mutableIntStateOf(0)
        private set

    private val authenticating = AtomicReference<Account<*>?>(null)
    val busyAccount get() = authenticating.get()

    fun refresh() = list.refresh(AccountManager.getAccounts(), search.getText())

    var sortCursor by mutableStateOf<AccountSortMode?>(null)
        private set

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

    fun requestRemoval(account: Account<*>) {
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

    fun login(account: Account<*>) {
        if (isCurrent(account) || !authenticating.compareAndSet(null, account)) return

        AsyncManager.execute {
            try {
                if (account.fetchInfo() && account.login()) {
                    if (account.type == AccountType.Cracked) {
                        account.cache.loadDefaultHead(UUIDUtil.createOfflinePlayerUUID(account.username))
                    } else {
                        account.cache.loadHead()
                    }
                }
            } finally {
                authenticating.set(null)
                mc.execute { appearanceRevision++ }
            }
        }
    }

    private fun addAccount(account: Account<*>) {
        if (AccountManager.exists(account) || !authenticating.compareAndSet(null, account)) return

        AsyncManager.execute {
            try {
                if (!account.fetchInfo()) return@execute
                AccountManager.add(account)
                if (account.type == AccountType.Cracked) {
                    account.cache.loadDefaultHead(UUIDUtil.createOfflinePlayerUUID(account.username))
                } else {
                    account.cache.loadHead()
                }
            } finally {
                authenticating.set(null)
                mc.execute { appearanceRevision++ }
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

    fun canManageAppearance(account: Account<*>?): Boolean {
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

    fun copyUuid(account: Account<*>) {
        val value = account.uuidDisplay(uuidFormat)
        if (value.isEmpty()) return
        mc.keyboardHandler.setClipboard(value)
        copiedUuid = account
        AsyncManager.execute {
            runCatching { Thread.sleep(1200) }
            mc.execute { if (copiedUuid === account) copiedUuid = null }
        }
    }

    fun toggleElytraPreview() {
        elytraPreview = !elytraPreview
    }

    fun syncSelection() {
        if (!capePanelOpen) return
        val selected = list.selected
        if (selected !== capeOwner || !canManageAppearance(selected)) closeCapePanel()
    }

    fun capeScroll(): Float = capeScroll

    fun capeListed(): List<MicrosoftProfileApi.Cape> = capeVisible

    fun toggleCapePanel() {
        if (capePanelOpen) {
            closeCapePanel()
            return
        }
        val account = list.selected as? MicrosoftAccount ?: return
        if (!canManageAppearance(account)) return
        capeSearch.clear()
        capeSearch.blur()
        capeScroll = 0f
        capeVisible = emptyList()
        capePanelOpen = true
        capeOwner = account
        capes = account.capes
        capeLoaded = account.hasCapesCache
        capeNotice = null
        capeBusyId = null
        autoRetryToken = null
        refreshCapeFilter()
        if (capeLoaded) {
            capeLoading = false
            return
        }
        capeLoading = true
        AsyncManager.execute {
            val result = runCatching { account.refreshCapes() }.getOrDefault(ProfileApiResult.NetworkError)
            mc.execute {
                if (capeOwner !== account || !capePanelOpen) return@execute
                capeLoading = false
                when (result) {
                    is ProfileApiResult.Success -> {
                        capeLoaded = true
                        capes = account.capes
                        refreshCapeFilter()
                    }

                    is ProfileApiResult.RateLimited -> {
                        capeNotice = CapeNotice.RATE_LIMITED
                        capeRateLimitedUntil = System.currentTimeMillis() + account.capeCooldownRemainingMs()
                    }

                    is ProfileApiResult.Unauthorized -> capeNotice = CapeNotice.UNAUTHORIZED
                    else -> capeNotice = CapeNotice.LOAD_ERROR
                }
                appearanceRevision++
            }
        }
    }

    fun closeCapePanel() {
        capePanelOpen = false
        capeOwner = null
        capeLoading = false
        capeLoaded = false
        capeNotice = null
        capeBusyId = null
        autoRetryToken = null
        capes = emptyList()
        capeVisible = emptyList()
        capeScroll = 0f
        capeSearch.clear()
        capeSearch.blur()
    }

    fun syncCapeNotice() {
        if (capeNotice == CapeNotice.RATE_LIMITED && capeLoaded && System.currentTimeMillis() >= capeRateLimitedUntil) {
            capeNotice = null
        }
    }

    fun refreshCapeFilter() {
        if (!capePanelOpen) {
            if (capeVisible.isNotEmpty()) {
                capeVisible = emptyList()
                capeRevision++
            }
            return
        }
        val query = capeSearch.getText().trim()
        val next = if (query.isEmpty()) capes
        else capes.filter { it.name.contains(query, true) }
        if (next == capeVisible) return
        capeVisible = next
        capeScroll = capeScroll.coerceIn(0f, maxCapeScroll())
        capeRevision++
    }

    fun filteredCapes(): List<MicrosoftProfileApi.Cape> = capeVisible

    fun scrollCapes(rows: Float) {
        val next = (capeScroll + rows).coerceIn(0f, maxCapeScroll())
        if (next == capeScroll) return
        capeScroll = next
        capeRevision++
    }

    fun maxCapeScroll(): Float = (filteredCapes().size + 1 - CAPE_VISIBLE).coerceAtLeast(0).toFloat()

    fun activeCapeId(): String? = capes.firstOrNull { it.active }?.id

    fun selectCape(capeId: String?, auto: Boolean = false) {
        val account = capeOwner ?: return
        if (!capePanelOpen || capeBusyId != null || capeLoading || !capeLoaded) return
        if (capeId == activeCapeId()) return
        if (!auto) autoRetryToken = null
        val busyKey = capeId ?: NONE_CAPE
        capeBusyId = busyKey
        capeNotice = null
        AsyncManager.execute {
            val result = runCatching { account.selectCape(capeId) }.getOrDefault(ProfileApiResult.NetworkError)
            mc.execute {
                if (capeOwner !== account) return@execute
                capeBusyId = null
                when (result) {
                    is ProfileApiResult.Success -> {
                        capes = account.capes
                        LocalProfileTextures.refresh(account)
                        refreshCapeFilter()
                    }

                    is ProfileApiResult.RateLimited -> {
                        capeNotice = CapeNotice.RATE_LIMITED
                        capeRateLimitedUntil = System.currentTimeMillis() + account.capeCooldownRemainingMs()
                        if (!auto) scheduleCapeRetry(account, capeId)
                    }

                    is ProfileApiResult.Unauthorized -> capeNotice = CapeNotice.UNAUTHORIZED
                    else -> capeNotice = CapeNotice.SELECT_ERROR
                }
                appearanceRevision++
            }
        }
    }

    private fun scheduleCapeRetry(account: MicrosoftAccount, capeId: String?) {
        val token = Any()
        autoRetryToken = token
        val delay = account.capeCooldownRemainingMs() + 250L
        AsyncManager.execute {
            runCatching { Thread.sleep(delay) }
            mc.execute {
                if (autoRetryToken !== token) return@execute
                autoRetryToken = null
                if (!capePanelOpen || capeOwner !== account || capeBusyId != null) return@execute
                if (capeId == activeCapeId()) return@execute
                selectCape(capeId, auto = true)
            }
        }
    }

    fun openSkinDialog(account: Account<*>) {
        val microsoft = account as? MicrosoftAccount ?: return
        if (!canManageAppearance(microsoft)) return
        skinFile = null
        skinNotice = null
        skinBusy = false
        show(AccountDialog.Skin(microsoft))
    }

    fun chooseSkinFile() {
        if (dialog !is AccountDialog.Skin || skinBusy) return
        val title = Gui.ACCOUNTS_SKIN_TITLE.getTranslatedName()
        Thread({
            val file = NativeFileDialog.choosePng(title) ?: return@Thread
            mc.execute {
                if (dialog is AccountDialog.Skin) {
                    skinFile = file
                    skinNotice = null
                }
            }
        }, "epsilon-skin-file-dialog").apply {
            isDaemon = true
            start()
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

    companion object {
        private const val CRACKED_NAME_MAX_LENGTH = 16
        private const val TOKEN_MAX_LENGTH = 4096
        const val NONE_CAPE = ""
        const val CAPE_VISIBLE = 5
        const val CAPE_ITEM_HEIGHT = 78
        const val CAPE_GAP = 8
    }
}
