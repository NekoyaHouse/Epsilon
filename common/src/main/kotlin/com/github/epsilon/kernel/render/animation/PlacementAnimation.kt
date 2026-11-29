package com.github.epsilon.kernel.render.animation

import net.minecraft.core.BlockPos
import net.minecraft.util.Mth
import net.minecraft.world.phys.Vec3

/** Shared placement-box motion and fade for Auto Anchor and Zealot Crystal++. Durations are milliseconds. */
internal class PlacementAnimation<T> {
    var choice: T? = null
        private set
    var position: Vec3? = null
        private set
    var scale = 0f
        private set

    private var block: BlockPos? = null
    private var from: Vec3? = null
    private var to: Vec3? = null
    private var movedAt = 0L
    private var fadedAt = 0L
    private var previousScale = 0f

    fun update(placement: T?, nextBlock: BlockPos?, movingLength: Int, fadeLength: Int) {
        val time = System.nanoTime() / 1_000_000L
        if (block != nextBlock) {
            if (nextBlock != null) {
                to = Vec3.atCenterOf(nextBlock)
                from = position ?: to
                movedAt = time
            }
            if (block == null || nextBlock == null) {
                previousScale = scale
                fadedAt = time
            }
            block = nextBlock
        }
        if (placement != null) choice = placement

        val destination = to ?: return
        val progress = Easing.EASE_OUT_QUART.function.apply(progress(time - movedAt, movingLength))
        position = (from ?: destination).lerp(destination, progress.toDouble())
        val fade = progress(time - fadedAt, fadeLength)
        scale = if (nextBlock != null) {
            Mth.lerp(Easing.EASE_OUT_CUBIC.function.apply(fade), previousScale, 1f)
        } else {
            Mth.lerp(Easing.EASE_IN_CUBIC.function.apply(fade), previousScale, 0f)
        }
        if (scale <= 0f && nextBlock == null) reset()
    }

    fun reset() {
        choice = null
        block = null
        position = null
        from = null
        to = null
        movedAt = 0L
        fadedAt = 0L
        previousScale = 0f
        scale = 0f
    }

    private fun progress(elapsed: Long, duration: Int): Float =
        if (duration == 0) 1f else (elapsed.toFloat() / duration).coerceIn(0f, 1f)
}
