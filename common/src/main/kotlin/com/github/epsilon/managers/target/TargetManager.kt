package com.github.epsilon.managers.target

import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.runSafeOrElse
import com.github.epsilon.kernel.jvm.runSafeOrFalse
import com.github.epsilon.managers.CombatManager
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.modules.impl.ClientSetting
import net.minecraft.client.multiplayer.PlayerInfo
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.MobCategory
import net.minecraft.world.entity.animal.Animal
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.Monster
import net.minecraft.world.entity.npc.villager.Villager
import net.minecraft.world.entity.player.Player
import java.util.*

object TargetManager {

    fun acquirePrimary(request: TargetRequest): LivingEntity? {
        val targets = acquireTargets(request)
        return if (targets.isEmpty()) null else targets.first()
    }

    fun acquireTargets(request: TargetRequest): List<LivingEntity> {
        return runSafeOrElse(emptyList()) {
            val candidates = collectTargets(request)
            if (candidates.isEmpty()) {
                CombatManager.targetList = emptyList()
                candidates
            } else {
                val override = CombatManager.targetOverride?.get()
                val preferred = if (override in candidates) override else CombatManager.target
                if (preferred != null && candidates.remove(preferred)) {
                    candidates.add(0, preferred)
                }
                if ((override != null && preferred === override) || CombatManager.target == null) {
                    CombatManager.target = candidates.first()
                }
                CombatManager.targetList = candidates.toList()

                val maxTargets = maxOf(1, request.maxTargets)
                if (candidates.size > maxTargets) {
                    candidates.subList(0, maxTargets).toList()
                } else {
                    candidates.toList()
                }
            }
        }
    }

    fun getSharedTarget(): LivingEntity? = CombatManager.target

    private fun NonNullContext.collectTargets(request: TargetRequest): MutableList<LivingEntity> {
        val targets = ArrayList<LivingEntity>()

        for (entity in level.entitiesForRendering()) {
            if (entity !is LivingEntity || entity is ArmorStand) continue
            if (entity === player) continue
            if (!isValidTarget(entity, request)) continue
            targets.add(entity)
        }

        targets.sortWith(Comparator.comparingDouble { entity -> RotationUtils.getEyeDistanceToEntity(entity) })
        return targets
    }

    private fun NonNullContext.isValidTarget(entity: LivingEntity, request: TargetRequest): Boolean {
        if (!entity.isAlive || entity.isDeadOrDying) return false
        if (isSameTeam(entity) &&
            !(request.allowFriends && entity is Player && FriendManager.isFriend(entity))
        ) {
            return false
        }

        val dist = RotationUtils.getEyeDistanceToEntity(entity)
        if (dist > request.range) return false

        if (request.fov < 360.0f && !RotationUtils.isInFov(entity, request.fov)) return false

        if (entity is Player) {
            if (!request.allowFriends && FriendManager.isFriend(entity)) return false
            if (!request.player) return false
            if (entity.isInvisible && !request.invisible) return false
        } else if (entity is Villager) {
            if (!request.villager) return false
        } else if (entity is Monster) {
            if (!request.mob) return false
        } else if (entity is Animal) {
            if (!request.animal) return false
        } else {
            val category = entity.type.category
            when (category) {
                MobCategory.AMBIENT, MobCategory.WATER_AMBIENT -> {
                    if (!request.ambient) return false
                }

                MobCategory.WATER_CREATURE, MobCategory.AXOLOTLS, MobCategory.UNDERGROUND_WATER_CREATURE -> {
                    if (!request.water) return false
                }

                else -> {
                    if (!request.others) return false
                }
            }
        }

        return request.extraFilter.test(entity)
    }

    fun isSameTeam(entity: Entity): Boolean {
        return runSafeOrFalse {
            val teams = ClientSetting.teams
            if (teams == ClientSetting.Teams.None) {
                return@runSafeOrFalse false
            }
            if (entity is Player) {
                return@runSafeOrFalse if (teams == ClientSetting.Teams.Color) {
                    entity.teamColor == player.teamColor
                } else {
                    Objects.equals(getTeam(entity), getTeam(player))
                }
            }
            return@runSafeOrFalse false
        }
    }

    private fun NonNullContext.getTeam(entity: Entity): String? {
        val playerInfo: PlayerInfo = connection.getPlayerInfo(entity.uuid) ?: return null
        val team = playerInfo.team ?: return null
        return team.name
    }

}
