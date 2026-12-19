package com.github.epsilon.kernel.time

class TickTimer(val timeUnit: TimeUnit = TimeUnit.Milliseconds) {
    var time = System.currentTimeMillis()

    fun tick(delay: Long, unit: TimeUnit = timeUnit): Boolean =
        System.currentTimeMillis() - delay * unit.multiplier >= time

    fun tick(delay: Int, unit: TimeUnit = timeUnit): Boolean = tick(delay.toLong(), unit)

    fun tickAndReset(delay: Long, unit: TimeUnit = timeUnit): Boolean {
        val current = System.currentTimeMillis()
        if (current - delay * unit.multiplier >= time) {
            time = current
            return true
        }
        return false
    }

    fun tickAndReset(delay: Int, unit: TimeUnit = timeUnit): Boolean = tickAndReset(delay.toLong(), unit)

    fun reset(offset: Long = 0L) {
        time = System.currentTimeMillis() + offset
    }

    fun reset(offset: Int) = reset(offset.toLong())
}

enum class TimeUnit(val multiplier: Long) {
    Milliseconds(1L),
    Ticks(50L),
    Seconds(1000L),
}
