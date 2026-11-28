package com.github.epsilon.kernel.gameplay.world

/** Tick-based mining state shared by the primary and delayed secondary Speed Mine targets. */
internal open class MiningProgress {
    var progress = 0f
    var previousProgress = 0f
    var started = false
    var broken = false
    var ticks = 0
    var stops = 0
    var maxDelta = 0f
    var startedAt = 0L
    var lastTick = Int.MIN_VALUE

    fun begin(now: Long) {
        started = true
        startedAt = now
        progress = 0f
        previousProgress = 0f
        ticks = 0
        stops = 0
        maxDelta = 0f
    }

    fun advance(delta: Float, actualDelta: Float, multiplier: Double) {
        maxDelta = maxOf(maxDelta, actualDelta)
        ticks++
        progress = minOf(1f, progress + (delta / multiplier.coerceAtLeast(0.0001)).toFloat())
    }

    fun observeAir(instant: Boolean) {
        // A target initially selected in air has never been broken by this operation.
        if (progress <= 0f) return
        broken = true
        if (!instant) {
            started = false
            progress = 0f
            previousProgress = 0f
            ticks = 0
        }
    }

    companion object {
        fun damageIncrement(progress: Float, increment: Float, threshold: Double): Float =
            if (progress + increment >= threshold) maxOf(increment, 1f - progress) else increment
    }
}
