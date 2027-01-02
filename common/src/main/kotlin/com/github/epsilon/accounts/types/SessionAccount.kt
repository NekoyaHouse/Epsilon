package com.github.epsilon.accounts.types

import com.github.epsilon.Constants
import com.github.epsilon.accounts.*
import com.google.gson.JsonObject
import com.mojang.util.UndashedUuid
import net.minecraft.client.User
import java.util.*

class SessionAccount(token: String) : Account(AccountType.Session, token), TokenAccount {

    override fun read(obj: JsonObject?): SessionAccount {
        super.read(obj)
        val savedToken = obj?.get("token")?.takeIf { !it.isJsonNull }?.asString
        if (!savedToken.isNullOrEmpty()) name = savedToken
        return this
    }

    override fun write(obj: JsonObject) {
        super.write(obj)
        obj.addProperty("token", name)
    }

    override fun fetchInfo(): Boolean {
        if (name.isBlank()) return false

        val result = try {
            MicrosoftProfileApi.fetchProfile(name)
        } catch (e: IllegalArgumentException) {
            Constants.LOGGER.error("Invalid session account token", e)
            return false
        }

        if (result !is ProfileApiResult.Success) return false
        val id = result.value.id?.takeIf { it.isNotBlank() } ?: return false
        val profileName = result.value.name?.takeIf { it.isNotBlank() } ?: return false

        cache.username = profileName
        cache.uuid = id
        return true
    }

    override fun login(): Boolean {
        if (name.isBlank()) return false
        val profileUuid = runCatching { UndashedUuid.fromStringLenient(cache.uuid) }.getOrNull() ?: return false
        applySession(User(cache.username, profileUuid, name, Optional.empty(), Optional.empty()))
        return true
    }

    override fun getToken(): String = name

    override fun equals(other: Any?): Boolean =
        other is SessionAccount && other.name == name

    override fun hashCode(): Int = name.hashCode()

}
