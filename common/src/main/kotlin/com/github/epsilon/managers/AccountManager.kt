package com.github.epsilon.managers

import com.github.epsilon.accounts.Account
import java.util.concurrent.CopyOnWriteArrayList

object AccountManager {

    private val accounts = CopyOnWriteArrayList<Account>()

    fun add(account: Account): Boolean {
        if (exists(account)) return false
        accounts.add(account)
        ConfigManager.saveNow()
        return true
    }

    fun exists(account: Account): Boolean = accounts.contains(account)

    fun remove(account: Account): Boolean {
        val index = accounts.indexOfFirst { it === account }.takeIf { it >= 0 }
            ?: accounts.indexOf(account)
        if (index < 0) return false
        val removed = accounts.removeAt(index)
        removed.cache.release()
        ConfigManager.saveNow()
        return true
    }

    fun replaceAll(next: List<Account>?) {
        val previous = accounts.toList()
        accounts.clear()
        if (next != null) accounts.addAll(next)
        for (old in previous) {
            if (accounts.none { it === old }) old.cache.release()
        }
    }

    fun getAccounts(): List<Account> = accounts

}
