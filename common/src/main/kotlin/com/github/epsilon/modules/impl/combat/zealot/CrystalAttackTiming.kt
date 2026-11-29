package com.github.epsilon.modules.impl.combat.zealot

/** Per-entity inhibition survives retries, and only server confirmation finishes an attack. */
internal class CrystalAttackTiming {
    var attempts = 0
        private set
    var sentAt = 0L
        private set
    var retryAt = 0L
        private set
    var confirmed = false
        private set

    fun canAttack(time: Long, limit: Int): Boolean =
        !confirmed && attempts < limit && (attempts == 0 || time >= retryAt)

    fun sent(time: Long, timeout: Long) {
        attempts++
        sentAt = time
        retryAt = time + timeout
    }

    /** Returns true once, so explosion and removal notifications cannot count the same break twice. */
    fun confirm(): Boolean {
        if (confirmed) return false
        confirmed = true
        return true
    }
}
