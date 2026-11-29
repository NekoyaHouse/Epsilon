package com.github.epsilon.modules.impl.movement.elytrafly

/** 上游按实体存在、最后移除时刻和烟花等级判断控制窗口；发射后等待实体确认，避免连发。 */
internal class FireworkFlightClock {
    private var ids: Set<Int> = emptySet()
    private var lastRemoved: Int? = null
    private var lastUsed: Int? = null
    private var awaitingSpawn = false

    fun reset() {
        ids = emptySet()
        lastRemoved = null
        lastUsed = null
        awaitingSpawn = false
    }

    fun update(liveIds: Set<Int>, tick: Int) {
        if (ids.isNotEmpty() && liveIds.isEmpty()) lastRemoved = tick
        if (liveIds.isNotEmpty()) {
            if (ids.isEmpty() && !awaitingSpawn) lastUsed = tick
            awaitingSpawn = false
        }
        ids = liveIds
    }

    fun launched(tick: Int) { lastUsed = tick; awaitingSpawn = true }

    fun canControl(tick: Int, extraTicks: Int = 1): Boolean =
        ids.isNotEmpty() || lastRemoved?.let { tick - it <= maxOf(1, extraTicks) } == true

    fun shouldLaunch(tick: Int, delay: Int, level: Int, timeout: Int): Boolean {
        val used = lastUsed ?: return true
        if (tick <= used || awaitingSpawn && tick - used <= timeout) return false
        if (ids.isEmpty()) return lastRemoved?.let { tick > it } ?: (tick - used > timeout)
        return tick - used > delay * maxOf(1, level)
    }
}
