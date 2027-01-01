package com.github.epsilon.modules.impl.combat.elytracombat.helper

import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.managers.TargetManager
import com.github.epsilon.settings.SettingHost
import com.github.epsilon.settings.group
import net.minecraft.util.Mth
import net.minecraft.world.entity.*
import net.minecraft.world.entity.animal.fish.AbstractFish
import net.minecraft.world.entity.monster.Enderman
import net.minecraft.world.entity.monster.Enemy
import net.minecraft.world.entity.monster.piglin.Piglin
import net.minecraft.world.entity.monster.piglin.PiglinArmPose
import net.minecraft.world.entity.monster.zombie.ZombifiedPiglin
import net.minecraft.world.entity.npc.villager.Villager
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.Vec3
import kotlin.math.atan2

internal class AerialTargets(host: SettingHost) {
    private enum class Sorting {
        Distance,
        Crosshair,
        Health
    }

    private val sorting by host.enumSetting("Sorting", Sorting.Crosshair)
    private val range by host.doubleSetting("Range", 64.0, 16.0..256.0, 1.0)
    private val targets = host.settingGroup("Targets")
    private val players by host.boolSetting("Players", true).group(targets)
    private val nakeds by host.boolSetting("Nakeds", false, { players }).group(targets)
    private val enemies by host.stringListSetting("Enemies", emptyList(), { players }).group(targets)
    private val animals by host.boolSetting("Animals", false).group(targets)
    private val hostiles by host.boolSetting("Hostiles", false).group(targets)
    private val neutrals by host.boolSetting("Neutrals", false).group(targets)

    context(nn: NonNullContext)
    fun select(current: LivingEntity?, acceptNew: (LivingEntity) -> Boolean = { true }): LivingEntity? {
        if (!players && !animals && !hostiles && !neutrals) return null
        val radius = if (range >= 256.0) 2048.0 else range
        val eye = nn.player.eyePosition
        if (current != null && nn.level.getEntity(current.id) === current && eligible(
                current,
                eye,
                radius
            )
        ) return current

        val order = sorting
        val cameraYaw = if (order == Sorting.Crosshair) nn.mc.gameRenderer.mainCamera().yaw() else 0f
        var best: LivingEntity? = null
        var bestPriority = false
        var bestScore = Float.POSITIVE_INFINITY
        for (entity in nn.level.entitiesForRendering()) {
            if (entity !is LivingEntity || !eligible(entity, eye, radius)) continue
            val priority = entity is Player && entity.gameProfile.name() in enemies
            if (bestPriority && !priority) continue
            val score = when (order) {
                Sorting.Distance -> entity.distanceTo(nn.player)
                Sorting.Crosshair -> {
                    val yaw = Math.toDegrees(-atan2(entity.x - eye.x, entity.z - eye.z)).toFloat()
                    Mth.degreesDifferenceAbs(cameraYaw, yaw)
                }

                Sorting.Health -> entity.health + entity.absorptionAmount
            }
            // 只对有机会替换当前最优解的候选做路径检查。相同分数保留先出现的目标。
            if (priority == bestPriority && score >= bestScore) continue
            if (!acceptNew(entity)) continue
            best = entity
            bestPriority = priority
            bestScore = score
        }
        return best
    }

    context(nn: NonNullContext)
    private fun eligible(entity: LivingEntity, eye: Vec3, radius: Double): Boolean {
        if (entity === nn.player || !entity.isAlive || entity.isSpectator || !entity.isAttackable) return false
        if (!eye.closerThan(entity.position(), radius)) return false
        if (entity is Player) {
            if (!players || entity.isCreative || FriendManager.isFriend(entity) || TargetManager.isSameTeam(entity)) return false
            return nakeds || ARMOR.any { !entity.getItemBySlot(it).isEmpty }
        }
        if (animals && entity !is Villager && (entity is AgeableMob || entity is AbstractFish)) return true
        if (entity !is NeutralMob && entity !is Piglin) return hostiles && entity is Enemy
        if (neutrals) return true
        if (!hostiles) return false
        val aggressive = when (entity) {
            is Enderman -> entity.isCreepy
            is ZombifiedPiglin -> entity.isAggressive || entity.isSwinging
            is Piglin -> !entity.isBaby && when (entity.armPose) {
                PiglinArmPose.CROSSBOW_CHARGE, PiglinArmPose.CROSSBOW_HOLD, PiglinArmPose.ATTACKING_WITH_MELEE_WEAPON -> true
                else -> false
            }

            is NeutralMob -> entity.isAngry
            else -> false
        }
        return aggressive && lookingAtPlayer(entity)
    }

    context(nn: NonNullContext)
    private fun lookingAtPlayer(entity: LivingEntity): Boolean {
        val view = Entity.calculateViewVector(entity.xRot, entity.yHeadRot)
        val eye = entity.eyePosition
        fun alignment(other: Entity): Double {
            val direction = other.eyePosition.subtract(eye)
            return if (direction.lengthSqr() < 1.0e-4) 1.0 else view.dot(direction.normalize())
        }

        val playerAlignment = alignment(nn.player)
        return playerAlignment > 0.5 && nn.level.getEntities(entity, entity.boundingBox.inflate(16.0)) {
            it is LivingEntity && it !== nn.player && it.isAlive && alignment(it) > playerAlignment
        }.isEmpty()
    }

    private companion object {
        val ARMOR = arrayOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
    }
}
