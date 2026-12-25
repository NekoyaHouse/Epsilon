package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.kernel.gameplay.entity.WindChargeInterceptSolver
import com.github.epsilon.kernel.gameplay.player.PlayerUtils
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.managers.ProjectileSyncManager
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.core.BlockPos
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl
import net.minecraft.world.item.Items
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.material.FluidIds
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3

object PearlInterceptor : Module("Pearl Interceptor", Category.COMBAT) {
    private val pauseOnScreen by boolSetting("Pause On Screen", false)
    private val pauseOnEat by boolSetting("Pause On Eat", false)
    private val detectRange by doubleSetting("Detect Range", 32.0, 8.0..64.0, 1.0)
    private val interceptRange by doubleSetting("Intercept Range", 24.0, 4.0..40.0, 1.0)
    private val maxFlightTicks by intSetting("Max Flight Ticks", 18, 2..28, 1)
    private val pingSync by boolSetting("Ping Sync", true)
    private val ignoreFriends by boolSetting("Ignore Friends", true)
    private val cooldownTicks by intSetting("Cooldown Ticks", 4, 0..20, 1)

    private var cooldown = 0
    private val ignoredUntil = HashMap<Int, Int>()

    init {
        onEnable {
            cooldown = 0
            ignoredUntil.clear()
        }

        onDisable {
            cooldown = 0
            ignoredUntil.clear()
        }

        safeEventHandler<PlayerTickEvent.Pre> {
            ignoredUntil.entries.removeIf { player.tickCount >= it.value }
            if (pauseOnScreen && mc.gui.screen() != null) return@safeEventHandler
            if (pauseOnEat && PlayerUtils.isEating()) return@safeEventHandler

            if (cooldown > 0) {
                cooldown--
                return@safeEventHandler
            }

            val weapon = locateWindCharge() ?: return@safeEventHandler
            val best = findBestIntercept() ?: return@safeEventHandler

            val previousRotation = RotationManager.getRotation()

            RotationManager.setRotations(
                Rotation(best.plan.yaw, best.plan.pitch), 180.0, RotationPriority.Highest
            )

            val oldSlot = player.inventory.selectedSlot
            if (weapon.hand != InteractionHand.OFF_HAND && weapon.slot != oldSlot) {
                player.inventory.selectedSlot = weapon.slot
            }
            val result = gameMode.useItem(player, weapon.hand)
            if (weapon.hand != InteractionHand.OFF_HAND && weapon.slot != oldSlot) {
                player.inventory.selectedSlot = oldSlot
                gameMode.ensureHasSentCarriedItem()
            }
            RotationManager.setRotations(previousRotation, 180.0, RotationPriority.Highest)

            if (result.consumesAction()) {
                ignoredUntil[best.pearlId] = player.tickCount + best.plan.pearlTick + 3
                cooldown = cooldownTicks
            }
        }
    }

    private fun NonNullContext.locateWindCharge(): Weapon? {
        if (player.offhandItem.`is`(Items.WIND_CHARGE) &&
            !player.cooldowns.isOnCooldown(Items.WIND_CHARGE.defaultInstance)
        ) {
            return Weapon(InteractionHand.OFF_HAND, -1)
        }
        if (player.cooldowns.isOnCooldown(Items.WIND_CHARGE.defaultInstance)) return null
        for (slot in 0..8) {
            if (player.inventory.getItem(slot).`is`(Items.WIND_CHARGE)) {
                return Weapon(InteractionHand.MAIN_HAND, slot)
            }
        }
        return null
    }

    private fun NonNullContext.findBestIntercept(): Candidate? {
        val rangeSq = detectRange * detectRange
        val latencyTicks = if (pingSync) {
            ((connection.getPlayerInfo(player.uuid)?.latency ?: 0) / 100.0).toInt().coerceIn(0, 8)
        } else 0
        var best: Candidate? = null

        for (entity in level.entitiesForRendering()) {
            val pearl = entity as? ThrownEnderpearl ?: continue
            if (!pearl.isAlive || pearl.isRemoved || pearl.distanceToSqr(player) > rangeSq) continue
            val owner = pearl.owner as? Player ?: continue
            if (owner === player) continue
            if (ignoreFriends && FriendManager.isFriend(owner)) continue
            if ((ignoredUntil[pearl.id] ?: Int.MIN_VALUE) > player.tickCount) continue

            val initial = advancePearlToServerTime(pearl, latencyTicks) ?: continue
            val path = buildPearlPath(initial.first, initial.second, initial.third, maxFlightTicks + 2, pearl, owner)
            val origin = Vec3(player.x, player.eyePosition.y, player.z)
            val known = player.knownMovement
            val inherited = Vec3(known.x, if (player.onGround()) 0.0 else known.y, known.z)
            val plan = WindChargeInterceptSolver.solve(origin, inherited, path, maxFlightTicks, interceptRange)
                ?: continue
            if (!isChargePathClear(origin, inherited, plan.yaw, plan.pitch, plan.flightTicks)) continue

            val score = plan.score - pearl.distanceTo(player) * 0.01
            if (best == null || score > best.plan.score) {
                best = Candidate(pearl.id, plan.copy(score = score))
            }
        }
        return best
    }

    private fun NonNullContext.advancePearlToServerTime(pearl: ThrownEnderpearl, latencyTicks: Int): Triple<Vec3, Vec3, Int>? {
        var position = pearl.position()
        var velocity = pearl.deltaMovement
        var age = ProjectileSyncManager.serverAge(pearl)
        val phase = ProjectileSyncManager.serverPhaseAdvance(pearl)
        val ticks = (latencyTicks + phase).coerceIn(0, 10)
        repeat(ticks) {
            if (clipBlock(position, nextPearlPosition(position, velocity)) != HitResult.Type.MISS) return null
            val next = nextPearl(position, velocity)
            position = next.first
            velocity = next.second
            age++
        }
        return Triple(position, velocity, age)
    }

    private fun NonNullContext.buildPearlPath(
        initialPosition: Vec3,
        initialVelocity: Vec3,
        initialAge: Int,
        ticks: Int,
        sourcePearl: ThrownEnderpearl,
        owner: Player,
    ): List<WindChargeInterceptSolver.PearlSample> {
        val result = ArrayList<WindChargeInterceptSolver.PearlSample>(ticks + 1)
        var position = initialPosition
        var velocity = initialVelocity
        var age = initialAge
        result.add(WindChargeInterceptSolver.PearlSample(position, age))
        repeat(ticks) {
            val next = nextPearl(position, velocity)
            val blockHit = level.clipIncludingBorder(
                ClipContext(position, next.first, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)
            )
            var collisionPosition = if (blockHit.type == HitResult.Type.MISS) next.first else blockHit.location
            var collided = blockHit.type != HitResult.Type.MISS
            val margin = ((age - 2) / 20.0).coerceIn(0.0, 0.3)
            for (other in level.entitiesForRendering()) {
                if (other === sourcePearl || owner.isPartOfSameEntityGraph(other) || !other.canBeHitByProjectile() || other.noPhysics) continue
                val entityHit = other.boundingBox.inflate(margin).clip(position, next.first).orElse(null) ?: continue
                if (position.distanceToSqr(entityHit) < position.distanceToSqr(collisionPosition)) {
                    collisionPosition = entityHit
                    collided = true
                }
            }
            position = collisionPosition
            velocity = next.second
            age++
            result.add(WindChargeInterceptSolver.PearlSample(position, age))
            if (collided) return result
        }
        return result
    }

    private fun NonNullContext.nextPearl(position: Vec3, velocity: Vec3): Pair<Vec3, Vec3> {
        val next = WindChargeInterceptSolver.advancePearl(position, velocity, isInWater(position))
        return next.first to next.second
    }

    private fun NonNullContext.nextPearlPosition(position: Vec3, velocity: Vec3): Vec3 =
        nextPearl(position, velocity).first

    private fun NonNullContext.isChargePathClear(origin: Vec3, inherited: Vec3, yaw: Float, pitch: Float, ticks: Int): Boolean {
        val yawRad = yaw * Math.PI / 180.0
        val pitchRad = pitch * Math.PI / 180.0
        val direction = Vec3(-kotlin.math.sin(yawRad) * kotlin.math.cos(pitchRad), -kotlin.math.sin(pitchRad),
            kotlin.math.cos(yawRad) * kotlin.math.cos(pitchRad)).normalize()
        val velocity = direction.scale(WindChargeInterceptSolver.CHARGE_SPEED).add(inherited)
        var position = origin
        repeat(ticks) { tick ->
            val next = position.add(velocity)
            if (clipBlock(position, next) != HitResult.Type.MISS) return false
            val margin = ((tick - 2) / 20.0).coerceIn(0.0, 0.3)
            for (other in level.players()) {
                if (other === player || !other.isAlive) continue
                if (other.boundingBox.inflate(margin).clip(position, next).isPresent) return false
            }
            position = next
        }
        return true
    }

    private fun NonNullContext.clipBlock(from: Vec3, to: Vec3): HitResult.Type = level.clipIncludingBorder(
        ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)
    ).type

    private fun NonNullContext.isInWater(position: Vec3): Boolean {
        val halfWidth = 0.125 - 0.001
        val minX = kotlin.math.floor(position.x - halfWidth).toInt()
        val maxX = kotlin.math.ceil(position.x + halfWidth).toInt() - 1
        val minY = kotlin.math.floor(position.y - halfWidth).toInt()
        val maxY = kotlin.math.ceil(position.y + halfWidth).toInt() - 1
        val minZ = kotlin.math.floor(position.z - halfWidth).toInt()
        val maxZ = kotlin.math.ceil(position.z + halfWidth).toInt() - 1
        for (x in minX..maxX) {
            for (y in minY..maxY) {
                for (z in minZ..maxZ) {
                    val block = BlockPos(x, y, z)
                    val fluid = level.getFluidState(block)
                    if (fluid.`is`(FluidIds.WATER) && y + fluid.getHeight(level, block) > position.y - halfWidth) {
                        return true
                    }
                }
            }
        }
        return false
    }

    private data class Weapon(val hand: InteractionHand, val slot: Int)

    private data class Candidate(val pearlId: Int, val plan: WindChargeInterceptSolver.Plan)
}
