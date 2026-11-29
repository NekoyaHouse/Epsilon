package com.github.epsilon.modules.impl.combat.elytra_combat.behavior

import com.github.epsilon.modules.impl.combat.elytra_combat.ElytraCombat
import com.github.epsilon.modules.impl.combat.elytra_combat.combat.CombatHitTracker
import com.github.epsilon.modules.impl.combat.elytra_combat.combat.CombatWeaponController
import com.github.epsilon.modules.impl.combat.elytra_combat.flight.*
import com.github.epsilon.modules.impl.combat.elytra_combat.target.TargetSnapshot
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.tan

/**
 * 上游 SpearAura：FOLLOW -> NEAR_FOLLOW -> PULL_OVER。
 * 近身穿越保留当前水平航向；没有命中时不按固定冲锋窗口强行脱战。
 * 命中、蓄力失效和预测长矛威胁决定脱战，动作分类决定提前重新追击的时机。
 */
class SpearBehavior : ElytraCombatBehavior {
    private val machine = SpearStateMachine()

    override fun reset() {
        machine.reset()
    }

    override fun tick(bot: ElytraCombat, target: TargetSnapshot?, planner: FlightIntentPlanner, planConfig: FlightPlanConfig): FlightIntent {
        if (target == null) {
            reset()
            CombatWeaponController.stopSpearUse()
            return FlightIntent.idle(bot.playerLook())
        }
        CombatWeaponController.ensureSpearUse()
        val player = bot.player()
        val position = if (bot.spearUsePredictor) target.predictedPosition else target.position
        // 与上游一致，长矛瞄准眼部附近；当前位置和预测位置采用同一坐标基准。
        val point = position.add(0.0, target.entity.bbHeight * (2.0 / 3.0), 0.0)
        val distance = player.eyePosition.distanceTo(point)
        var direction = point.subtract(player.eyePosition)
        val threat = bot.spearAntiSpear && SpearThreat.mayHit(bot, target, direction)
        val combatRange = if (target.usingSpear) bot.spearCombatRange else bot.maceEngageRange
        val movement = position.subtract(target.position)
        val state = machine.step(
            SpearStateMachine.Input(target.action, target.entity.boundingBox.distanceToSqr(player.eyePosition) < combatRange * combatRange,
                distance, movement.y, movement.horizontalDistance(), threat, CombatWeaponController.canUseSpearAttack()),
            SpearStateMachine.Config(bot.spearEngageRange, bot.spearMinRange, bot.spearPullOverTicks, bot.spearPassthrough,
                bot.spearChaseHorizontal, bot.spearChaseVertical),
        )
        if (state == SpearStateMachine.State.PULL_OVER) {
            direction = direction.scale(-1.0)
            if (threat) direction = if (player.tickCount % 2 == 0) Vec3(direction.z, direction.y, -direction.x)
                else Vec3(-direction.z, direction.y, direction.x)
            direction = Vec3(direction.x, if (direction.y == 0.0) 1.0 else abs(direction.y), direction.z)
            val probe = direction.normalize().scale(0.5)
            val horizontal = Vec3(probe.x, 0.0, probe.z)
            if (!LocalFlightAvoidance.isSegmentClear(player, player.position(), player.position().add(horizontal))) {
                machine.follow()
                direction = point.subtract(player.eyePosition)
            } else if (!LocalFlightAvoidance.isSegmentClear(player, player.position(), player.position().add(probe))) {
                direction = Vec3(direction.x, 0.0, direction.z)
            }
        }
        if (machine.state == SpearStateMachine.State.NEAR_FOLLOW && bot.spearPassthrough) {
            direction = CombatFlightMath.passthrough(direction, player.deltaMovement)
        }
        if (bot.spearAngleOptimize && (machine.state == SpearStateMachine.State.PULL_OVER || distance > bot.spearOptimizeRange)) {
            val horizontal = direction.horizontalDistance()
            direction = Vec3(direction.x, if (direction.y >= 0.0) horizontal else -horizontal * tan(Math.toRadians(bot.maceDownAngle)), direction.z)
        }
        ElytraDebug.log(ElytraDebug.SLOT_SPEAR_STATE, "spear.state", "$state action=${target.action} threat=$threat ready=${CombatWeaponController.canUseSpearAttack()}")
        if (direction.lengthSqr() < 1.0E-8) return FlightIntent.idle(bot.playerLook())
        val desired = direction.normalize().scale(bot.spearLungeStrength)
        return planner.plan(player, FlightIntent(desired, desired.normalize(), bot.controlMode == ElytraCombat.ControlMode.DirectVelocity, true),
            player.position().add(direction), planConfig.copy(stopDistance = 0.5))
    }

    override fun onHit(hitType: CombatHitTracker.HitType) {
        if (hitType == CombatHitTracker.HitType.SPEAR) machine.hit()
    }

    override fun stateName() = machine.state.name
}
