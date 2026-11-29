package com.github.epsilon.modules.impl.combat.elytra_combat.flight

import com.github.epsilon.modules.impl.combat.elytra_combat.ElytraCombat
import com.github.epsilon.modules.impl.combat.elytra_combat.combat.CombatWeaponController
import com.github.epsilon.modules.impl.combat.elytra_combat.target.TargetSnapshot
import net.minecraft.world.phys.Vec3

/** 按上游预测轨迹检查下一步碰撞箱，同时覆盖静止但朝向玩家的长矛。 */
internal object SpearThreat {
    fun mayHit(bot: ElytraCombat, target: TargetSnapshot, direction: Vec3): Boolean {
        if (!target.usingSpear) return false
        val next = direction.normalize().scale(minOf(bot.maxFlightSpeed, 1.7))
        val box = bot.player().boundingBox.move(next).inflate(0.3 + bot.spearAntiSpearExtra)
        val eye = target.entity.eyePosition
        val predictedEye = target.predictedPosition.add(0.0, target.entity.eyeHeight.toDouble(), 0.0)
        val motion = target.predictedPosition.subtract(target.position).normalize()
        val end = predictedEye.add(motion.scale(12.0))
        val facingEnd = predictedEye.add(target.entity.lookAngle.scale(bot.spearCombatRange))
        return box.contains(eye) || box.contains(predictedEye) ||
            box.clip(eye, predictedEye).isPresent || box.clip(predictedEye, end).isPresent ||
            box.clip(predictedEye, facingEnd).isPresent
    }

    fun adjustMace(bot: ElytraCombat, target: TargetSnapshot, direction: Vec3, pullingUp: Boolean): Vec3 {
        if (!target.usingSpear || bot.antiSpearDisableUsing && CombatWeaponController.isUsingSpear(bot.player())) {
            return direction
        }
        val threat = mayHit(bot, target, direction)
        val enabled = if (pullingUp) bot.antiSpearPullUp else bot.antiSpearFollow
        val range = if (pullingUp) bot.antiSpearPullUpRange else bot.antiSpearFollowRange
        var result = direction
        if (enabled && bot.player().position().distanceToSqr(target.predictedPosition) < range * range &&
            (!bot.antiSpearOnlyPredicted || threat)) {
            result = CombatFlightMath.sideStep(result, if (pullingUp) bot.antiSpearPullUpSide else bot.antiSpearFollowSide)
        }
        if (threat) {
            if (pullingUp && bot.antiSpearReverse) result = result.multiply(-1.0, 1.0, -1.0)
            if (pullingUp && bot.antiSpearRotate) result = Vec3(result.z, result.y, -result.x)
            if (!pullingUp && bot.antiSpearEvadeUp) result = result.scale(-1.0)
        }
        return result
    }
}
