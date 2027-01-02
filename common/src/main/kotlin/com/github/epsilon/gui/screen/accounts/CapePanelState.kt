package com.github.epsilon.gui.screen.accounts

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.github.epsilon.accounts.Account
import com.github.epsilon.accounts.LocalProfileTextures
import com.github.epsilon.accounts.MicrosoftProfileApi
import com.github.epsilon.accounts.ProfileApiResult
import com.github.epsilon.accounts.types.MicrosoftAccount
import com.github.epsilon.gui.lib.control.UiTextField
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.managers.AsyncManager
import java.util.concurrent.ScheduledFuture

internal enum class CapeNotice {
    LOAD_ERROR,
    SELECT_ERROR,
    RATE_LIMITED,
    UNAUTHORIZED,
}

internal class CapePanelState(private val onAppearanceChanged: () -> Unit) {

    var open by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var loaded by mutableStateOf(false)
        private set
    var notice by mutableStateOf<CapeNotice?>(null)
        private set
    var capes by mutableStateOf<List<MicrosoftProfileApi.Cape>>(emptyList())
        private set
    var busyId by mutableStateOf<String?>(null)
        private set
    var revision by mutableIntStateOf(0)
        private set

    val search = UiTextField(32)

    private var owner: MicrosoftAccount? = null
    private var rateLimitedUntil = 0L
    private var retryTask: ScheduledFuture<*>? = null
    private var scroll = 0f
    private var visible: List<MicrosoftProfileApi.Cape> = emptyList()

    fun scroll(): Float = scroll

    fun listed(): List<MicrosoftProfileApi.Cape> = visible

    fun maxScroll(): Float = (visible.size + 1 - VISIBLE_COUNT).coerceAtLeast(0).toFloat()

    fun activeId(): String? = capes.firstOrNull { it.active }?.id

    fun toggle(account: MicrosoftAccount?) {
        if (open) {
            close()
            return
        }
        if (account == null || !account.hasRefreshToken) return

        cancelRetry()
        search.clear()
        search.blur()
        scroll = 0f
        visible = emptyList()
        open = true
        owner = account
        capes = account.capes
        loaded = account.hasCapesCache
        notice = null
        busyId = null
        refreshFilter()

        if (loaded) {
            loading = false
            return
        }

        loading = true
        AsyncManager.execute {
            val result = runCatching { account.refreshCapes() }.getOrDefault(ProfileApiResult.NetworkError)
            mc.execute {
                if (owner !== account || !open) return@execute
                loading = false
                when (result) {
                    is ProfileApiResult.Success -> {
                        loaded = true
                        capes = account.capes
                        refreshFilter()
                    }

                    is ProfileApiResult.RateLimited -> {
                        notice = CapeNotice.RATE_LIMITED
                        rateLimitedUntil = System.currentTimeMillis() + account.capeCooldownRemainingMs()
                    }

                    is ProfileApiResult.Unauthorized -> notice = CapeNotice.UNAUTHORIZED
                    else -> notice = CapeNotice.LOAD_ERROR
                }
                onAppearanceChanged()
            }
        }
    }

    fun close() {
        cancelRetry()
        open = false
        owner = null
        loading = false
        loaded = false
        notice = null
        busyId = null
        capes = emptyList()
        visible = emptyList()
        scroll = 0f
        search.clear()
        search.blur()
    }

    fun tick(selected: Account?, canManage: Boolean) {
        if (open && (selected !== owner || !canManage)) {
            close()
            return
        }
        if (notice == CapeNotice.RATE_LIMITED && loaded && System.currentTimeMillis() >= rateLimitedUntil) {
            notice = null
        }
        refreshFilter()
    }

    fun scrollBy(rows: Float) {
        val next = (scroll + rows).coerceIn(0f, maxScroll())
        if (next == scroll) return
        scroll = next
        revision++
    }

    fun select(capeId: String?, auto: Boolean = false) {
        val account = owner ?: return
        if (!open || busyId != null || loading || !loaded) return
        if (capeId == activeId()) return
        if (!auto) cancelRetry()

        busyId = capeId ?: NONE_ID
        notice = null
        AsyncManager.execute {
            val result = runCatching { account.selectCape(capeId) }.getOrDefault(ProfileApiResult.NetworkError)
            mc.execute {
                if (owner !== account || !open) return@execute
                busyId = null
                when (result) {
                    is ProfileApiResult.Success -> {
                        capes = account.capes
                        LocalProfileTextures.refresh(account)
                        refreshFilter()
                    }

                    is ProfileApiResult.RateLimited -> {
                        notice = CapeNotice.RATE_LIMITED
                        rateLimitedUntil = System.currentTimeMillis() + account.capeCooldownRemainingMs()
                        if (!auto) scheduleRetry(account, capeId)
                    }

                    is ProfileApiResult.Unauthorized -> notice = CapeNotice.UNAUTHORIZED
                    else -> notice = CapeNotice.SELECT_ERROR
                }
                onAppearanceChanged()
            }
        }
    }

    private fun refreshFilter() {
        if (!open) {
            if (visible.isNotEmpty()) {
                visible = emptyList()
                revision++
            }
            return
        }
        val query = search.getText().trim()
        val next = if (query.isEmpty()) capes else capes.filter { it.name.contains(query, true) }
        if (next == visible) return
        visible = next
        scroll = scroll.coerceIn(0f, maxScroll())
        revision++
    }

    private fun scheduleRetry(account: MicrosoftAccount, capeId: String?) {
        cancelRetry()
        val delay = account.capeCooldownRemainingMs() + 250L
        var scheduled: ScheduledFuture<*>? = null
        scheduled = AsyncManager.schedule(delay) {
            mc.execute {
                if (retryTask !== scheduled) return@execute
                retryTask = null
                if (!open || owner !== account || busyId != null) return@execute
                if (capeId == activeId()) return@execute
                select(capeId, auto = true)
            }
        }
        retryTask = scheduled
    }

    private fun cancelRetry() {
        retryTask?.cancel(false)
        retryTask = null
    }

    companion object {
        const val NONE_ID = ""
        const val VISIBLE_COUNT = 5
        const val ITEM_HEIGHT = 78
        const val GAP = 8
    }

}
