package com.github.epsilon.accounts.types

import com.github.epsilon.accounts.Account
import com.github.epsilon.accounts.AccountType
import com.github.epsilon.accounts.MicrosoftLogin
import com.github.epsilon.accounts.MicrosoftProfileApi
import com.github.epsilon.accounts.ProfileApiResult
import com.mojang.util.UndashedUuid
import net.minecraft.client.User
import java.util.*

class MicrosoftAccount(refreshToken: String) : Account<MicrosoftAccount>(AccountType.Microsoft, refreshToken) {

    @Volatile
    private var token: String? = null

    @Volatile
    var capes: List<MicrosoftProfileApi.Cape> = emptyList()
        private set

    @Volatile
    var profile: MicrosoftProfileApi.ProfileData? = null
        private set

    @Volatile
    var capesFetchedAt: Long = 0L
        private set

    @Volatile
    private var capeCooldownUntil: Long = 0L

    @Volatile
    private var capeThrottleCount: Int = 0

    val isAuthenticated: Boolean
        get() = token != null

    val hasRefreshToken: Boolean
        get() = name.isNotBlank()

    val hasCapesCache: Boolean
        get() = capesFetchedAt > 0L

    fun capeCooldownRemainingMs(): Long = (capeCooldownUntil - System.currentTimeMillis()).coerceAtLeast(0L)

    override fun fetchInfo(): Boolean {
        token = auth()
        return token != null
    }

    override fun login(): Boolean {
        val currentToken = token ?: return false

        super.login()

        setSession(
            User(
                cache.username,
                UndashedUuid.fromStringLenient(cache.uuid),
                currentToken,
                Optional.empty(),
                Optional.empty()
            )
        )
        return true
    }

    fun refreshCapes(): ProfileApiResult<MicrosoftProfileApi.ProfileData> {
        val remaining = capeCooldownRemainingMs()
        if (remaining > 0) return ProfileApiResult.RateLimited((remaining + 999) / 1000)
        val currentToken = ensureToken() ?: return ProfileApiResult.Unauthorized
        val result = MicrosoftProfileApi.fetchProfile(currentToken)
        when (result) {
            is ProfileApiResult.Success -> {
                val data = result.value
                profile = data
                capes = data.capes.orEmpty()
                capesFetchedAt = System.currentTimeMillis()
                resetCapeThrottle()
            }

            is ProfileApiResult.RateLimited -> throttleCape(result)
            else -> Unit
        }
        return result
    }

    fun selectCape(capeId: String?): ProfileApiResult<MicrosoftProfileApi.ProfileData?> {
        val remaining = capeCooldownRemainingMs()
        if (remaining > 0) return ProfileApiResult.RateLimited((remaining + 999) / 1000)
        val currentToken = ensureToken() ?: return ProfileApiResult.Unauthorized
        val result = MicrosoftProfileApi.setActiveCape(currentToken, capeId)
        when (result) {
            is ProfileApiResult.Success -> {
                val data = result.value
                if (data != null) profile = mergeProfile(profile, data)
                capes = mergeCapes(capes, data?.capes, capeId)
                capesFetchedAt = System.currentTimeMillis()
                resetCapeThrottle()
            }

            is ProfileApiResult.RateLimited -> throttleCape(result)
            else -> Unit
        }
        return result
    }

    private fun mergeCapes(
        previous: List<MicrosoftProfileApi.Cape>,
        server: List<MicrosoftProfileApi.Cape>?,
        capeId: String?,
    ): List<MicrosoftProfileApi.Cape> {
        if (server == null) return previous.map { it.copy(active = it.id == capeId) }
        val activeIds = server.filter { it.active }.map { it.id }.toSet()
        val merged = previous.map { it.copy(active = it.id in activeIds) }
        val extras = server.filter { entry -> previous.none { it.id == entry.id } }
        return merged + extras
    }

    private fun mergeProfile(
        current: MicrosoftProfileApi.ProfileData?,
        update: MicrosoftProfileApi.ProfileData,
    ): MicrosoftProfileApi.ProfileData = MicrosoftProfileApi.ProfileData(
        id = update.id ?: current?.id,
        name = update.name ?: current?.name,
        skin = update.skin ?: current?.skin,
        capes = update.capes ?: current?.capes,
    )

    fun uploadSkin(png: ByteArray, variant: String = "classic"): ProfileApiResult<MicrosoftProfileApi.ProfileData?> {
        val currentToken = ensureToken() ?: return ProfileApiResult.Unauthorized
        val result = MicrosoftProfileApi.uploadSkin(currentToken, png, variant)
        if (result is ProfileApiResult.Success) {
            val data = result.value
            if (data != null) profile = mergeProfile(profile, data)
        }
        return result
    }

    private fun resetCapeThrottle() {
        capeThrottleCount = 0
        capeCooldownUntil = 0L
    }

    private fun throttleCape(result: ProfileApiResult.RateLimited) {
        val seconds = result.retryAfterSeconds?.takeIf { it in 1..MAX_CAPE_COOLDOWN_SECONDS }
            ?: (DEFAULT_CAPE_COOLDOWN_SECONDS shl capeThrottleCount.coerceAtMost(4))
        capeThrottleCount++
        capeCooldownUntil = System.currentTimeMillis() + seconds * 1000L
    }

    private fun ensureToken(): String? = token ?: if (fetchInfo()) token else null

    private fun auth(): String? {
        val data = MicrosoftLogin.login(name)
        if (!data.isGood()) return null

        name = data.newRefreshToken ?: return null
        cache.username = data.username ?: ""
        cache.uuid = data.uuid ?: ""

        return data.mcToken
    }

    override fun equals(o: Any?): Boolean {
        return o is MicrosoftAccount && o.name == this.name
    }

    private companion object {
        const val DEFAULT_CAPE_COOLDOWN_SECONDS = 5L
        const val MAX_CAPE_COOLDOWN_SECONDS = 600L
    }

}
