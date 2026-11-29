package com.github.epsilon.managers

import com.github.epsilon.events.api.AlwaysListening
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
import com.github.epsilon.kernel.MinecraftWrapper
import com.github.epsilon.kernel.gameplay.player.DamageUtils
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket
import net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket
import net.minecraft.world.entity.EntityEvent
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.lang.ref.WeakReference
import java.util.*

object CombatManager : AlwaysListening {

    private val popCounts = HashMap<UUID, Int>()
    private val attackTimes = WeakHashMap<Player, Long>()
    private var lastAttackTick = Int.MIN_VALUE
    private val hurtTimes = HashMap<Int, Long>()
    private val crystalDamage = HashMap<Vec3, CrystalDamage>()

    /** Shared target selection still applies each caller's range and filters. */
    var targetOverride: WeakReference<LivingEntity>? = null
    var target: LivingEntity? = null
        get() = field?.takeIf { it.isAlive && !it.isDeadOrDying && it.level() === MinecraftWrapper.level }
        internal set(value) {
            if (field === value) return
            val previous = field
            field = value
            crystalDamage.clear()
            CombatTargetEvent(previous, value).post()
        }
    var targetList: List<LivingEntity> = emptyList()
        internal set

    init {
        handler<GameLeftEvent>(alwaysListening = true) {
            reset()
        }

        handler<LevelUpdateEvent>(alwaysListening = true) {
            reset()
        }

        safeEventHandler<RespawnEvent>(alwaysListening = true) {
            resetCombat()
            popCounts.remove(player.uuid)
        }

        handler<ClientTickEvent.Pre> {
            crystalDamage.clear()
            if (target == null) target = null
            targetList = targetList.filter { it.isAlive && !it.isDeadOrDying && it.level() === MinecraftWrapper.level }
        }

        safeEventHandler<PlayerTickEvent.Post> {
            val attacked = player.lastHurtMob as? Player ?: return@safeEventHandler
            val attackTick = player.lastHurtMobTimestamp
            if (attacked !== player && attacked.isAlive && attackTick != lastAttackTick) {
                val elapsed = (player.tickCount - attackTick).coerceAtLeast(0) * 50L
                attackTimes[attacked] = System.currentTimeMillis() - elapsed
                lastAttackTick = attackTick
            }
        }

        handler<ClientEntityEvent.Removed> { event ->
            if (event.level !== MinecraftWrapper.level) return@handler
            if (target?.id == event.entityId) target = null
            targetList = targetList.filterNot { it.id == event.entityId }
            hurtTimes.remove(event.entityId)
        }

        safeEventHandler<PacketEvent.ReceiveMain>(alwaysListening = true) { event ->
            val packet = when (val packet = event.packet) {
                is ClientboundDamageEventPacket -> {
                    hurtTimes[packet.entityId] = System.currentTimeMillis()
                    crystalDamage.clear()
                    return@safeEventHandler
                }
                is ClientboundHurtAnimationPacket -> {
                    hurtTimes[packet.id] = System.currentTimeMillis()
                    return@safeEventHandler
                }
                is ClientboundEntityEventPacket -> packet
                else -> return@safeEventHandler
            }
            val status = packet.eventId
            if (status != EntityEvent.PROTECTED_FROM_DEATH && status != EntityEvent.DEATH) return@safeEventHandler
            val entity = packet.getEntity(level)
            if (status == EntityEvent.DEATH && entity != null) {
                if (target === entity) target = null
                targetList = targetList.filterNot { it === entity }
            }
            val target = entity as? Player ?: return@safeEventHandler

            if (status == EntityEvent.PROTECTED_FROM_DEATH) {
                val count = getPopCount(target) + 1
                popCounts[target.uuid] = count
                TotemPopEvent.Pop(target, count).post()
            } else {
                val count = popCounts.remove(target.uuid) ?: return@safeEventHandler
                TotemPopEvent.Death(target, count).post()
            }
        }
    }

    fun getPopCount(player: Player): Int = popCounts[player.uuid] ?: 0

    fun getPlayerAttackTime(player: Player): Long = attackTimes[player] ?: -1L

    fun getHurtTime(entity: LivingEntity): Long =
        hurtTimes[entity.id] ?: if (entity.hurtTime > 0) {
            (System.currentTimeMillis() - (entity.hurtDuration - entity.hurtTime).coerceAtLeast(0) * 50L).also {
                hurtTimes[entity.id] = it
            }
        } else -1L

    fun getCrystalDamage(crystal: EndCrystal): CrystalDamage? = calculateCrystalDamage(crystal.position())

    fun getCrystalDamage(base: BlockPos): CrystalDamage? =
        calculateCrystalDamage(Vec3.atBottomCenterOf(base.above()))

    fun getNearbyCrystals(range: Double): List<EndCrystal> = runSafe {
        if (range <= 0.0 || !range.isFinite()) return@runSafe emptyList()
        level.getEntitiesOfClass(EndCrystal::class.java, player.boundingBox.inflate(range)) { it.isAlive }
    }.orEmpty()

    fun getCrystalDamages(range: Double): List<Pair<EndCrystal, CrystalDamage>> =
        getNearbyCrystals(range).mapNotNull { crystal -> getCrystalDamage(crystal)?.let { crystal to it } }
            .sortedByDescending { it.second.targetDamage }

    fun getPlacementDamages(range: Double): List<Pair<BlockPos, CrystalDamage>> = runSafe {
        if (range <= 0.0 || !range.isFinite()) return@runSafe emptyList()
        val eyes = player.eyePosition
        val area = AABB(eyes, eyes).inflate(range)
        BlockPos.betweenClosed(area).mapNotNull { above ->
            val pos = above.below()
            val state = level.getBlockState(pos)
            if (!state.`is`(Blocks.OBSIDIAN) && !state.`is`(Blocks.BEDROCK)) return@mapNotNull null
            val center = Vec3.atBottomCenterOf(above)
            if (eyes.distanceToSqr(center) > range * range || !level.isEmptyBlock(above)) return@mapNotNull null
            val space = AABB(above).expandTowards(0.0, 1.0, 0.0)
            if (level.getEntities(null, space).isNotEmpty()) return@mapNotNull null
            calculateCrystalDamage(center)?.let { pos.immutable() to it }
        }.sortedByDescending { it.second.targetDamage }
    }.orEmpty()

    /** Projects the current motion while respecting solid block collisions. */
    fun predictBounds(level: ClientLevel, entity: LivingEntity, ticks: Int): AABB {
        var box = entity.boundingBox
        if (ticks <= 0) return box
        val x = (entity.x - entity.xo).coerceIn(-0.6, 0.6)
        val y = (entity.y - entity.yo).coerceIn(-0.5, 0.5)
        val z = (entity.z - entity.zo).coerceIn(-0.6, 0.6)
        if (x == 0.0 && y == 0.0 && z == 0.0) return box
        repeat(ticks) {
            box = sequenceOf(box.move(x, y, z), box.move(x, 0.0, z), box.move(0.0, y, 0.0))
                .firstOrNull { level.noBlockCollision(entity, it) } ?: return box
        }
        return box
    }

    private fun calculateCrystalDamage(center: Vec3): CrystalDamage? = runSafe {
        crystalDamage.getOrPut(center) {
            CrystalDamage(
                DamageUtils.damage(level, center, player),
                target?.let { DamageUtils.damage(level, center, it) } ?: 0.0
            )
        }
    }

    data class CrystalDamage(val selfDamage: Double, val targetDamage: Double) {
        val damageBalance: Double get() = targetDamage - selfDamage
    }

    fun isActiveAndTopPriority(module: Module): Boolean = module.isActive() && isOnTopPriority(module)

    fun isOnTopPriority(module: Module): Boolean =
        getTopModule()?.let { module.modulePriority >= it.modulePriority } ?: true

    fun getTopPriority(): Int = getTopModule()?.modulePriority ?: -1

    fun getTopModule(): Module? = ModuleManager.getModules().asSequence()
        .filter { it.category == Category.COMBAT && it.javaClass.isAnnotationPresent(CombatModule::class.java) }
        .filter(Module::isActive)
        .maxByOrNull(Module::modulePriority)

    /** Marks combat modules that participate in combat priority queries. */
    @Target(AnnotationTarget.CLASS)
    annotation class CombatModule

    private fun reset() {
        popCounts.clear()
        resetCombat()
    }

    private fun resetCombat() {
        targetOverride = null
        targetList = emptyList()
        attackTimes.clear()
        lastAttackTick = Int.MIN_VALUE
        hurtTimes.clear()
        crystalDamage.clear()
        target = null
    }
}
