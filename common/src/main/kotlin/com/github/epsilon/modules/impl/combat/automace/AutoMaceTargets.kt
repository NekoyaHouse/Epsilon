// Adapted from open-zio's AutoMaceModule and TargetSelector (MIT). See NOTICE.md.
package com.github.epsilon.modules.impl.combat.automace

import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.managers.TargetManager
import com.github.epsilon.settings.SettingHost
import com.github.epsilon.settings.group
import net.minecraft.core.BlockPos
import net.minecraft.util.Mth
import net.minecraft.world.entity.AgeableMob
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.NeutralMob
import net.minecraft.world.entity.animal.fish.AbstractFish
import net.minecraft.world.entity.monster.Enderman
import net.minecraft.world.entity.monster.Enemy
import net.minecraft.world.entity.monster.piglin.Piglin
import net.minecraft.world.entity.monster.piglin.PiglinArmPose
import net.minecraft.world.entity.monster.zombie.ZombifiedPiglin
import net.minecraft.world.entity.npc.villager.Villager
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.phys.AABB

internal class AutoMaceTargets(host: SettingHost) {
    private enum class Sorting { Distance, Crosshair, Health }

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
    fun select(current: LivingEntity?): LivingEntity? {
        if (nn.player.isInWater) return null
        val radius = if (range >= 256.0) 2048.0 else range
        if (current != null && nn.level.getEntity(current.id) === current && eligible(current, radius)) return current

        val cameraYaw = nn.mc.gameRenderer.mainCamera().yaw()
        val order = compareBy<LivingEntity> { it !is Player || it.gameProfile.name() !in enemies }
            .thenBy {
                when (sorting) {
                    Sorting.Distance -> it.distanceTo(nn.player)
                    Sorting.Crosshair -> Mth.degreesDifferenceAbs(cameraYaw, RotationUtils.getRotationsToEntity(it).yaw)
                    Sorting.Health -> it.health + it.absorptionAmount
                }
            }
        return nn.level.entitiesForRendering().asSequence().filterIsInstance<LivingEntity>()
            .filter { eligible(it, radius) && hasApproachPath(it) }
            .minWithOrNull(order)
    }

    context(nn: NonNullContext)
    private fun eligible(entity: LivingEntity, radius: Double): Boolean {
        if (entity === nn.player || !entity.isAlive || entity.isSpectator || !entity.isAttackable) return false
        if (!nn.player.eyePosition.closerThan(entity.position(), radius)) return false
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

    // 只在锁定新目标时检查接近路线，允许绕过一格周围有空间的障碍物。
    context(nn: NonNullContext)
    private fun hasApproachPath(entity: LivingEntity): Boolean {
        val bounds = entity.boundingBox.inflate(0.5)
        var obstacle = false
        return BlockGetter.traverseBlocks(nn.player.eyePosition, entity.position(), nn.level, { level, pos ->
            when {
                bounds.intersects(pos) || level.getBlockState(pos).getCollisionShape(level, pos).isEmpty -> null
                obstacle -> false
                else -> {
                    obstacle = true
                    val neighbors = BlockPos.betweenClosed(AABB(pos).inflate(0.5, -0.5, 0.5))
                    if (neighbors.count { level.getBlockState(it).getCollisionShape(level, it).isEmpty } > 2) null else false
                }
            }
        }, { true })
    }

    context(nn: NonNullContext)
    fun hasOverheadCollision(): Boolean {
        val box = nn.player.boundingBox
        var solid = 0
        for (pos in BlockPos.betweenClosed(box.setMinY(box.maxY).inflate(1.0, 0.0, 1.0))) {
            val above = pos.above()
            if (!nn.level.getBlockState(above).getCollisionShape(nn.level, above).isEmpty && ++solid > 3) return true
        }
        return false
    }

    private companion object {
        val ARMOR = arrayOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
    }
}
