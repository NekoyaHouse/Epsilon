package com.github.epsilon.modules.impl.combat.autocrystal

/** Main-thread confirmation state. Expiry permits retries when the server rejects or loses an action. */
internal class CrystalActionTracker {
    private val placements = HashMap<Long, Long>()
    private val attacks = HashMap<Int, Long>()

    fun placed(base: Long, now: Long) { placements[base] = now }
    fun spawned(base: Long): Boolean = placements.remove(base) != null
    fun attacked(id: Int, now: Long) { attacks[id] = now }
    fun removed(id: Int) { attacks.remove(id) }

    fun awaiting(base: Long): Boolean = base in placements
    fun awaitingSpawn(): Boolean = placements.isNotEmpty()
    fun wasAttacked(id: Int): Boolean = id in attacks

    fun canAttack(id: Int, now: Long, retryDelay: Long): Boolean =
        attacks[id]?.let { now - it >= retryDelay } ?: true

    fun expire(now: Long, timeout: Long) {
        placements.entries.removeIf { now - it.value >= timeout }
        attacks.entries.removeIf { now - it.value >= timeout }
    }

    fun clear() {
        placements.clear()
        attacks.clear()
    }
}
