package com.github.epsilon.kernel.gameplay.entity.simulator

import net.minecraft.world.phys.HitResult

class SimulationStep(
    var shouldStop: Boolean,
    vararg hitResults: HitResult
) {
    var hitResults: Array<out HitResult> = hitResults

    companion object {
        val MISS = SimulationStep(true)
    }
}
