package com.github.epsilon.accounts.types

import com.github.epsilon.accounts.Account
import com.github.epsilon.accounts.AccountType
import com.github.epsilon.accounts.MicrosoftLogin
import com.github.epsilon.accounts.MicrosoftProfileApi
import com.mojang.util.UndashedUuid
import net.minecraft.client.User
import java.util.*

class MicrosoftAccount(refreshToken: String) : Account<MicrosoftAccount>(AccountType.Microsoft, refreshToken) {

    @Volatile
    private var token: String? = null

    @Volatile
    var capes: List<MicrosoftProfileApi.Cape> = emptyList()
        private set

    val isAuthenticated: Boolean
        get() = token != null

    val hasRefreshToken: Boolean
        get() = name.isNotBlank()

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

    fun refreshCapes(): Boolean {
        val currentToken = ensureToken() ?: return false
        val loaded = MicrosoftProfileApi.fetchCapes(currentToken) ?: return false
        capes = loaded
        return true
    }

    fun selectCape(capeId: String?): Boolean {
        val currentToken = ensureToken() ?: return false
        if (!MicrosoftProfileApi.setActiveCape(currentToken, capeId)) return false
        refreshCapes()
        return true
    }

    fun uploadSkin(png: ByteArray, variant: String = "classic"): Boolean {
        val currentToken = ensureToken() ?: return false
        return MicrosoftProfileApi.uploadSkin(currentToken, png, variant)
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

}
