package com.github.epsilon.modules.impl.combat.elytra_combat.behavior

import com.github.epsilon.modules.impl.combat.elytra_combat.target.TargetAction

/** 长矛决策不读取 Entity/Level，便于验证交战、穿越和脱战边界。 */
internal class SpearStateMachine {
    enum class State { NONE, FOLLOW, NEAR_FOLLOW, PULL_OVER }
    data class Input(
        val action: TargetAction,
        val inCombatRange: Boolean,
        val distance: Double,
        val predictedY: Double,
        val predictedHorizontal: Double,
        val threat: Boolean,
        val attackReady: Boolean,
    )
    data class Config(
        val activeRange: Double,
        val minRange: Double,
        val cooldown: Int,
        val passthrough: Boolean,
        val chaseHorizontal: Boolean,
        val chaseVertical: Boolean,
    )

    var state = State.NONE
        private set
    private var pullOverTicks = 0

    fun reset() {
        state = State.NONE
        pullOverTicks = 0
    }

    fun hit() {
        state = State.PULL_OVER
        pullOverTicks = 0
    }

    fun follow() {
        state = State.FOLLOW
        pullOverTicks = 0
    }

    fun step(input: Input, config: Config): State {
        if (state == State.NONE) state = State.FOLLOW
        if (state == State.FOLLOW) {
            if (input.threat) hit()
            else if (input.distance < config.activeRange) state = State.NEAR_FOLLOW
        }
        if (state == State.NEAR_FOLLOW) {
            val meeting = input.inCombatRange && input.action == TargetAction.CIRCLING ||
                input.action == TargetAction.TOWARDS || input.action == TargetAction.AFK
            when {
                input.threat || meeting && !input.attackReady -> hit()
                input.distance > config.activeRange -> follow()
                !config.passthrough && input.distance < config.minRange -> hit()
            }
        }
        if (state == State.PULL_OVER) {
            val stable = input.action == TargetAction.AFK || input.action == TargetAction.SLOW_SPEED ||
                input.action == TargetAction.ESCAPING || input.inCombatRange
            val mayChase = if (stable) {
                input.distance > config.minRange && (input.predictedY < -input.predictedHorizontal ||
                    input.predictedY < input.predictedHorizontal && config.chaseHorizontal ||
                    input.predictedY > input.predictedHorizontal && config.chaseVertical)
            } else input.distance > config.activeRange
            if (++pullOverTicks > config.cooldown || !input.threat && mayChase) follow()
        }
        return state
    }
}
