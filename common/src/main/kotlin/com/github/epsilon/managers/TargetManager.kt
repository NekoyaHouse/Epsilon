package com.github.epsilon.managers

import com.github.epsilon.events.api.AlwaysListening
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.runSafeOrFalse
import com.github.epsilon.modules.impl.ClientSetting
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.MobCategory
import net.minecraft.world.entity.animal.Animal
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.Monster
import net.minecraft.world.entity.npc.villager.Villager
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.*

object TargetManager : AlwaysListening {

    private var sharedTarget: LivingEntity? = null

    init {
        handler<ClientTickEvent.Pre>(alwaysListening = true) {
            if (!runSafeOrFalse { isSharedTargetAlive() }) {
                sharedTarget = null
            }
        }
    }

    context(nn: NonNullContext)
    fun acquirePrimary(
        range: Double,
        fov: Float = 360.0f,
        player: Boolean = true,
        mob: Boolean = false,
        animal: Boolean = false,
        villager: Boolean = false,
        ambient: Boolean = false,
        water: Boolean = false,
        others: Boolean = false,
        invisible: Boolean = true,
        throughWalls: Boolean = false,
        allowFriends: Boolean = false,
        extraFilter: (LivingEntity) -> Boolean = { true },
    ): LivingEntity? = acquireTargets(
        range = range,
        fov = fov,
        player = player,
        mob = mob,
        animal = animal,
        villager = villager,
        ambient = ambient,
        water = water,
        others = others,
        invisible = invisible,
        throughWalls = throughWalls,
        allowFriends = allowFriends,
        maxTargets = 1,
        extraFilter = extraFilter,
    ).firstOrNull()

    context(nn: NonNullContext)
    fun acquireTargets(
        range: Double,
        fov: Float = 360.0f,
        player: Boolean = true,
        mob: Boolean = false,
        animal: Boolean = false,
        villager: Boolean = false,
        ambient: Boolean = false,
        water: Boolean = false,
        others: Boolean = false,
        invisible: Boolean = true,
        throughWalls: Boolean = false,
        allowFriends: Boolean = false,
        maxTargets: Int = 1,
        extraFilter: (LivingEntity) -> Boolean = { true },
    ): List<LivingEntity> {
        val clampedFov = fov.coerceIn(0.0f, 360.0f)
        val clampedMaxTargets = maxTargets.coerceAtLeast(1)

        val candidates = collectTargets(
            range = range,
            fov = clampedFov,
            player = player,
            mob = mob,
            animal = animal,
            villager = villager,
            ambient = ambient,
            water = water,
            others = others,
            invisible = invisible,
            throughWalls = throughWalls,
            allowFriends = allowFriends,
            extraFilter = extraFilter,
        )
        if (candidates.isEmpty()) {
            return emptyList()
        }

        if (!isSharedTargetAlive()) {
            sharedTarget = null
        }

        val shared = sharedTarget
        if (shared != null && isValidTarget(
                entity = shared,
                range = range,
                fov = clampedFov,
                player = player,
                mob = mob,
                animal = animal,
                villager = villager,
                ambient = ambient,
                water = water,
                others = others,
                invisible = invisible,
                throughWalls = throughWalls,
                allowFriends = allowFriends,
                extraFilter = extraFilter,
            )
        ) {
            if (candidates.remove(shared)) {
                candidates.add(0, shared)
            }
        } else if (sharedTarget == null) {
            sharedTarget = candidates.first()
        }

        return if (candidates.size > clampedMaxTargets) {
            candidates.subList(0, clampedMaxTargets).toList()
        } else {
            candidates.toList()
        }
    }

    context(nn: NonNullContext)
    fun getSharedTarget(): LivingEntity? {
        if (!isSharedTargetAlive()) {
            sharedTarget = null
        }
        return sharedTarget
    }

    context(nn: NonNullContext)
    private fun collectTargets(
        range: Double,
        fov: Float,
        player: Boolean,
        mob: Boolean,
        animal: Boolean,
        villager: Boolean,
        ambient: Boolean,
        water: Boolean,
        others: Boolean,
        invisible: Boolean,
        throughWalls: Boolean,
        allowFriends: Boolean,
        extraFilter: (LivingEntity) -> Boolean,
    ): MutableList<LivingEntity> {
        val targets = ArrayList<LivingEntity>()

        for (entity in nn.level.entitiesForRendering()) {
            if (entity !is LivingEntity || entity is ArmorStand) continue
            if (entity === nn.player) continue
            if (!isValidTarget(
                    entity = entity,
                    range = range,
                    fov = fov,
                    player = player,
                    mob = mob,
                    animal = animal,
                    villager = villager,
                    ambient = ambient,
                    water = water,
                    others = others,
                    invisible = invisible,
                    throughWalls = throughWalls,
                    allowFriends = allowFriends,
                    extraFilter = extraFilter,
                )
            ) continue
            targets.add(entity)
        }

        targets.sortWith(Comparator.comparingDouble { entity -> RotationUtils.getEyeDistanceToEntity(entity) })

        return targets
    }

    context(nn: NonNullContext)
    private fun isSharedTargetAlive(): Boolean {
        val shared = sharedTarget ?: return false
        if (shared === nn.player) return false
        if (!shared.isAlive || shared.isDeadOrDying) return false
        if (shared.level() !== nn.level) return false
        return true
    }

    context(nn: NonNullContext)
    private fun isValidTarget(
        entity: LivingEntity,
        range: Double,
        fov: Float,
        player: Boolean,
        mob: Boolean,
        animal: Boolean,
        villager: Boolean,
        ambient: Boolean,
        water: Boolean,
        others: Boolean,
        invisible: Boolean,
        throughWalls: Boolean,
        allowFriends: Boolean,
        extraFilter: (LivingEntity) -> Boolean,
    ): Boolean {
        if (!entity.isAlive || entity.isDeadOrDying) return false
        if (isSameTeam(entity) &&
            !(allowFriends && entity is Player && FriendManager.isFriend(entity))
        ) {
            return false
        }

        val dist = RotationUtils.getEyeDistanceToEntity(entity)
        if (dist > range) return false

        if (fov < 360.0f && !RotationUtils.isInFov(entity, fov)) return false

        if (!throughWalls && !canSeeEntity(entity)) return false

        if (entity is Player) {
            if (!allowFriends && FriendManager.isFriend(entity)) return false
            if (!player) return false
            if (entity.isInvisible && !invisible) return false
        } else if (entity is Villager) {
            if (!villager) return false
        } else if (entity is Monster) {
            if (!mob) return false
        } else if (entity is Animal) {
            if (!animal) return false
        } else {
            val category = entity.type.category
            when (category) {
                MobCategory.AMBIENT, MobCategory.WATER_AMBIENT -> {
                    if (!ambient) return false
                }

                MobCategory.WATER_CREATURE, MobCategory.AXOLOTLS, MobCategory.UNDERGROUND_WATER_CREATURE -> {
                    if (!water) return false
                }

                else -> {
                    if (!others) return false
                }
            }
        }

        return extraFilter(entity)
    }

    context(nn: NonNullContext)
    private fun canSeeEntity(entity: LivingEntity): Boolean {
        if (nn.player.hasLineOfSight(entity)) return true
        val eye = nn.player.eyePosition
        val box = entity.boundingBox
        if (box.contains(eye)) return true
        val closest = Vec3(
            eye.x.coerceIn(box.minX, box.maxX),
            eye.y.coerceIn(box.minY, box.maxY),
            eye.z.coerceIn(box.minZ, box.maxZ),
        )
        return canSeePoint(eye, closest) || canSeePoint(eye, box.center)
    }

    context(nn: NonNullContext)
    private fun canSeePoint(eye: Vec3, point: Vec3): Boolean {
        if (eye.distanceToSqr(point) > 128.0 * 128.0) return false
        return nn.level.clip(
            ClipContext(eye, point, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, nn.player)
        ).type == HitResult.Type.MISS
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

    private fun NonNullContext.getTeam(entity: Entity): String? = connection.getPlayerInfo(entity.uuid)?.team?.name

}
