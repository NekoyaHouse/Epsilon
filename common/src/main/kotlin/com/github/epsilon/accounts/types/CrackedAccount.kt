package com.github.epsilon.accounts.types

import com.github.epsilon.accounts.Account
import com.github.epsilon.accounts.AccountType
import net.minecraft.client.User
import net.minecraft.core.UUIDUtil
import java.util.*

class CrackedAccount(name: String) : Account(AccountType.Cracked, name) {

    override fun fetchInfo(): Boolean {
        cache.username = name
        return true
    }

    override fun login(): Boolean {
        applySession(User(name, UUIDUtil.createOfflinePlayerUUID(name), "", Optional.empty(), Optional.empty()))
        return true
    }

    override fun loadHead() {
        cache.loadDefaultHead(UUIDUtil.createOfflinePlayerUUID(username))
    }

    override fun equals(other: Any?): Boolean =
        other is CrackedAccount && other.username == username

    override fun hashCode(): Int = username.hashCode()

}
