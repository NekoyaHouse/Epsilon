package com.github.epsilon.kernel.gameplay.entity.simulator

import com.github.epsilon.kernel.gameplay.inventory.EnchantmentUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityDimensions
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.item.BowItem
import net.minecraft.world.item.CrossbowItem
import net.minecraft.world.item.EggItem
import net.minecraft.world.item.EnderpearlItem
import net.minecraft.world.item.ExperienceBottleItem
import net.minecraft.world.item.FishingRodItem
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.LingeringPotionItem
import net.minecraft.world.item.SnowballItem
import net.minecraft.world.item.SplashPotionItem
import net.minecraft.world.item.TridentItem
import net.minecraft.world.item.WindChargeItem
import net.minecraft.world.item.enchantment.Enchantment
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.phys.Vec3

class ProjectileEntitySimulator {
    private val blockPos = BlockPos.MutableBlockPos()

    private val pos3d = Vec3(0.0, 0.0, 0.0)
    private val prevPos3d = Vec3(0.0, 0.0, 0.0)

    val pos = Vector3d()
    private val velocity = Vector3d()

    private lateinit var simulatingEntity: Projectile
    private lateinit var dimensions: EntityDimensions
    private var tickCount = 0
    private var pierceLevel = 0
    private var gravity = 0.0
    private var airDrag = 0f
    private var waterDrag = 0f
    private var isInWater = false

    data class MotionData(
        val power: Float,
        val roll: Float,
        val gravity: Double,
        val airDrag: Float,
        val waterDrag: Float,
        val entity: EntityType<*>?
    ) {
        fun withPower(power: Float): MotionData = copy(power = power)
    }

    companion object {
        // https://minecraft.wiki/w/Projectile
        // https://minecraft.wiki/w/Entity#Motion

        // ThrowableProjectile
        private val EGG = MotionData(1.5f, 0f, 0.03, 0.99f, 0.8f, EntityTypes.EGG)
        private val ENDER_PEARL = MotionData(1.5f, 0f, 0.03, 0.99f, 0.8f, EntityTypes.ENDER_PEARL)
        private val SNOWBALL = MotionData(1.5f, 0f, 0.03, 0.99f, 0.8f, EntityTypes.SNOWBALL)
        private val EXPERIENCE_BOTTLE = MotionData(0.7f, -20f, 0.07, 0.99f, 0.8f, EntityTypes.EXPERIENCE_BOTTLE)
        private val LINGERING_POTION = MotionData(0.5f, -20f, 0.05, 0.99f, 0.8f, EntityTypes.LINGERING_POTION)
        private val SPLASH_POTION = MotionData(0.5f, -20f, 0.05, 0.99f, 0.8f, EntityTypes.SPLASH_POTION)

        // AbstractHurtingProjectile
        private val EXPLOSIVE = MotionData(0f, 0f, 0.0, 1f, 1f, null) // fireball, wither skull, etc.
        private val WIND_CHARGE = MotionData(1.5f, 0f, 0.0, 1f, 1f, EntityTypes.WIND_CHARGE)

        // AbstractArrow
        private val ARROW = MotionData(0f, 0f, 0.05, 0.99f, 0.6f, EntityTypes.ARROW)
        private val TRIDENT = MotionData(2.5f, 0f, 0.05, 0.99f, 0.99f, EntityTypes.TRIDENT)

        // Other
        private val FIREWORK_ROCKET = MotionData(0f, 0f, 0.0, 1f, 1f, EntityTypes.FIREWORK_ROCKET)
        private val FISHING_BOBBER = MotionData(0f, 0f, 0.03, 0.92f, 0f, EntityTypes.FISHING_BOBBER)
        private val LLAMA_SPIT = MotionData(1.5f, 0f, 0.06, 0.99f, 0f, EntityTypes.LLAMA_SPIT)
    }

    // held items
    context(nn: NonNullContext)
    fun set(user: Entity, itemStack: ItemStack, angleOffset: Double, accurate: Boolean, tickDelta: Float): Boolean {
        when (itemStack.item) {
            is BowItem -> {
                val livingEntity = user as? LivingEntity ?: return false
                var charge = BowItem.getPowerForTime(livingEntity.ticksUsingItem)

                if (charge <= 0.1f) {
                    if (user == nn.player) charge = 1f
                    else return false
                }

                set(user, angleOffset, accurate, tickDelta, ARROW.withPower(charge * 3f))
            }
            is CrossbowItem -> {
                val projectilesComponent = itemStack.get(DataComponents.CHARGED_PROJECTILES) ?: return false

                val speed = CrossbowItem.getShootingPower(projectilesComponent)
                if (projectilesComponent.contains(Items.FIREWORK_ROCKET)) {
                    set(user, angleOffset, accurate, tickDelta, FIREWORK_ROCKET.withPower(speed))
                } else {
                    set(user, angleOffset, accurate, tickDelta, ARROW.withPower(speed))
                }

                this.pierceLevel = if (projectilesComponent.contains(Items.FIREWORK_ROCKET)) {
                    0
                } else {
                    EnchantmentUtils.getEnchantmentLevel(itemStack, Enchantments.PIERCING)
                }
            }
            is WindChargeItem -> set(user, angleOffset, accurate, tickDelta, WIND_CHARGE)
            is TridentItem -> set(user, angleOffset, accurate, tickDelta, TRIDENT)
            is SnowballItem -> set(user, angleOffset, accurate, tickDelta, SNOWBALL)
            is EggItem -> set(user, angleOffset, accurate, tickDelta, EGG)
            is EnderpearlItem -> set(user, angleOffset, accurate, tickDelta, ENDER_PEARL)
            is ExperienceBottleItem -> set(user, angleOffset, accurate, tickDelta, EXPERIENCE_BOTTLE)
            is SplashPotionItem -> set(user, angleOffset, accurate, tickDelta, SPLASH_POTION)
            is LingeringPotionItem -> set(user, angleOffset, accurate, tickDelta, LINGERING_POTION)
            is FishingRodItem -> setFishingBobber(user, tickDelta, FISHING_BOBBER)
            else -> return false
        }

        return true
    }

    context(nn: NonNullContext)
    fun set(user: Entity, angleOffset: Double, accurate: Boolean, tickDelta: Float, data: MotionData) {
        // I lost my mind for an hour trying to figure out why arrows and tridents were spawning lower than expected,
        // and it was because no slow air strict was silently causing the player to crouch AAAAAAAAAAAAAAAAAAAAAAAAAAAAA
        var pose = user.pose
        if (user == nn.player && (Modules.get().get(NoSlow::class.java).airStrict() || Modules.get().get(Sneak::class.java).doPacket())) {
            pose = Pose.CROUCHING
        }
        Utils.set(pos, user, tickDelta).add(0.0, (user.getEyeHeight(pose) - 0.1f).toDouble(), 0.0)

        val yaw: Double
        val pitch: Double

        if (user == mc.player && Rotations.rotating) {
            yaw = Rotations.serverYaw.toDouble()
            pitch = Rotations.serverPitch.toDouble()
        } else {
            yaw = user.getYRot(tickDelta).toDouble()
            pitch = user.getXRot(tickDelta).toDouble()
        }

        val x: Double
        val y: Double
        val z: Double

        if (angleOffset == 0.0) {
            x = -Math.sin(yaw * 0.017453292) * Math.cos(pitch * 0.017453292)
            y = -Math.sin((pitch + data.roll) * 0.017453292)
            z = Math.cos(yaw * 0.017453292) * Math.cos(pitch * 0.017453292)
        } else {
            val oppositeRotationVec = user.getUpVector(1.0f)
            val quaternion = Quaterniond().setAngleAxis(angleOffset, oppositeRotationVec.x, oppositeRotationVec.y, oppositeRotationVec.z)
            val rotationVec = user.getViewVector(1.0f)
            val vector3d = Vector3d(rotationVec.x, rotationVec.y, rotationVec.z)
            vector3d.rotate(quaternion)

            x = vector3d.x
            y = vector3d.y
            z = vector3d.z
        }

        velocity.set(x, y, z).normalize().mul(data.power.toDouble())

        if (accurate) {
            val vel = user.knownMovement
            velocity.add(vel.x, if (user.onGround()) 0.0 else vel.y, vel.z)
        }

        setSimulationData(data.entity!!.create(mc.level, EntitySpawnReason.NATURAL) as Projectile, data)
    }

    fun setFishingBobber(user: Entity, tickDelta: Float, data: MotionData) {
        val yaw: Double
        val pitch: Double

        if (user == mc.player && Rotations.rotating) {
            yaw = Rotations.serverYaw.toDouble()
            pitch = Rotations.serverPitch.toDouble()
        } else {
            yaw = user.getYRot(tickDelta).toDouble()
            pitch = user.getXRot(tickDelta).toDouble()
        }

        val h = Math.cos(-yaw * 0.017453292f - 3.1415927f)
        val i = Math.sin(-yaw * 0.017453292f - 3.1415927f)
        val j = -Math.cos(-pitch * 0.017453292f)
        val k = Math.sin(-pitch * 0.017453292f)

        var pose = user.pose
        if (user == mc.player && (Modules.get().get(NoSlow::class.java).airStrict() || Modules.get().get(Sneak::class.java).doPacket())) {
            pose = Pose.CROUCHING
        }
        Utils.set(pos, user, tickDelta).sub(i * 0.3, 0.0, h * 0.3).add(0.0, user.getEyeHeight(pose).toDouble(), 0.0)

        velocity.set(-i, Mth.clamp(-(k / j), -5.0, 5.0), -h)

        val l = velocity.length()
        velocity.mul(0.6 / l + 0.5, 0.6 / l + 0.5, 0.6 / l + 0.5)

        setSimulationData(data.entity!!.create(mc.level, EntitySpawnReason.NATURAL) as Projectile, data)
    }

    // fired projectiles

    fun set(entity: Entity): Boolean {
        // skip entities in ground
        if (entity is ProjectileInGroundAccessor && entity.`meteor$invokeIsInGround`()) return false

        when (entity) {
            is Arrow -> set(entity, ARROW)
            is SpectralArrow -> set(entity, ARROW)
            is ThrownTrident -> set(entity, TRIDENT)
            is ThrownEnderpearl -> set(entity, ENDER_PEARL)
            is Snowball -> set(entity, SNOWBALL)
            is ThrownEgg -> set(entity, EGG)
            is ThrownExperienceBottle -> set(entity, EXPERIENCE_BOTTLE)
            is ThrownSplashPotion -> set(entity, SPLASH_POTION)
            is ThrownLingeringPotion -> set(entity, LINGERING_POTION)
            is AbstractWindCharge -> set(entity, WIND_CHARGE)
            is AbstractHurtingProjectile -> set(entity, EXPLOSIVE)
            is LlamaSpit -> set(entity, LLAMA_SPIT)
            else -> return false
        }

        if (entity.isNoGravity) {
            this.gravity = 0.0
        }

        return true
    }

    fun set(entity: Projectile, data: MotionData) {
        pos.set(entity.x, entity.y, entity.z)

        val speed = entity.deltaMovement.length()
        velocity.set(entity.deltaMovement.x, entity.deltaMovement.y, entity.deltaMovement.z).normalize().mul(speed)

        setSimulationData(entity, data)
    }

    private fun setSimulationData(entity: Projectile, data: MotionData) {
        this.gravity = data.gravity
        this.airDrag = data.airDrag
        this.waterDrag = data.waterDrag
        this.simulatingEntity = entity
        this.dimensions = simulatingEntity.getDimensions(simulatingEntity.pose)
        this.isInWater = simulatingEntity.isInWater
        this.tickCount = simulatingEntity.tickCount
        this.pierceLevel = 0
    }

    fun tick(): SimulationStep {
        tickCount++
        (prevPos3d as IVec3).`meteor$set`(pos)

        val drag = (if (isInWater) waterDrag else airDrag).toDouble()

        when (simulatingEntity) {
            // gravity -> drag -> position
            is ThrowableProjectile, is AbstractHurtingProjectile -> {
                velocity.sub(0.0, gravity, 0.0)
                velocity.mul(drag)
                pos.add(velocity)
                tickIsTouchingWater()
            }
            // position -> drag -> gravity
            is AbstractArrow, is LlamaSpit -> {
                pos.add(velocity)
                velocity.mul(drag)
                velocity.sub(0.0, gravity, 0.0)
                tickIsTouchingWater()
            }
            // gravity -> position -> drag
            // accurate for fishing bobbers and firework rockets, will need to revisit if more projectiles are added
            else -> {
                tickIsTouchingWater()
                velocity.sub(0.0, gravity, 0.0)
                pos.add(velocity)
                velocity.mul(drag)
            }
        }

        // Check if below world
        if (pos.y < mc.level.minY) return SimulationStep.MISS

        // Check if chunk is loaded
        val chunkX = SectionPos.posToSectionCoord(pos.x)
        val chunkZ = SectionPos.posToSectionCoord(pos.z)
        if (!mc.level.chunkSource.hasChunk(chunkX, chunkZ)) return SimulationStep.MISS

        // Check for collision
        (pos3d as IVec3).`meteor$set`(pos)
        if (pos3d == prevPos3d) return SimulationStep.MISS

        return getCollision()
    }

    /**
     * [net.minecraft.world.entity.EntityFluidInteraction.update]
     */
    fun tickIsTouchingWater() {
        val box = dimensions.makeBoundingBox(pos.x, pos.y, pos.z).deflate(0.001)
        val minX = Mth.floor(box.minX)
        val maxX = Mth.ceil(box.maxX)
        val minY = Mth.floor(box.minY)
        val maxY = Mth.ceil(box.maxY)
        val minZ = Mth.floor(box.minZ)
        val maxZ = Mth.ceil(box.maxZ)

        for (x in minX until maxX) {
            for (y in minY until maxY) {
                for (z in minZ until maxZ) {
                    blockPos.set(x, y, z)
                    val fluidState = mc.level.getFluidState(blockPos)
                    if (fluidState.`is`(FluidTags.WATER)) {
                        val fluidY = y + fluidState.getHeight(mc.level, blockPos)
                        if (fluidY >= box.minY) {
                            isInWater = true
                            return
                        }
                    }
                }
            }
        }

        isInWater = false
    }

    /**
     * [net.minecraft.world.entity.projectile.ProjectileUtil.getHitResult]
     *
     * Vanilla checks from the current to the next position, while we check from the previous to the current positions.
     * This solves the issue of the collision check from the starting position not working properly - otherwise, the
     * simulated projectile may move from its start position through a block, only running the collision check afterwards.
     * The vanilla game has other code to deal with this but this is the easiest way for us to fix it.
     */
    private fun getCollision(): SimulationStep {
        val blockCollision = mc.level.clipIncludingBorder(
            ClipContext(
                prevPos3d,
                pos3d,
                ClipContext.Block.COLLIDER,
                if (waterDrag == 0f) ClipContext.Fluid.ANY else ClipContext.Fluid.NONE,
                simulatingEntity
            )
        )
        if (blockCollision.type != HitResult.Type.MISS) {
            (pos3d as IVec3).`meteor$set`(blockCollision.location)
        }

        // AbstractArrow#stepMoveAndHit(BlockHitResult)
        if (simulatingEntity is AbstractArrow) {
            val entityCollisions = ProjectileUtil.getManyEntityHitResult(
                mc.level,
                simulatingEntity,
                prevPos3d,
                pos3d,
                dimensions.makeBoundingBox(prevPos3d).expandTowards(velocity.x, velocity.y, velocity.z).inflate(1.0),
                { entity -> !entity.isSpectator && entity.isAlive && entity.isPickable },
                getToleranceMargin(),
                ClipContext.Block.COLLIDER,
                false,
                true
            )

            // prevent simulating projectiles as colliding with ourselves on the first tick of movement
            entityCollisions.removeIf { collision -> tickCount <= 1 && collision.entity == mc.player }
            if (entityCollisions.isEmpty()) return SimulationStep(hitOrDeflect(blockCollision), blockCollision)

            var stop = false
            val hits = mutableListOf<HitResult>()
            for (result in entityCollisions) {
                val hit = hitOrDeflect(result)
                if (!hit) break

                hits.add(result)
                if (pierceLevel <= 0) {
                    stop = true
                    break
                }

                pierceLevel--
            }

            return SimulationStep(stop, *hits.toTypedArray())
        } else {
            val entityCollision = ProjectileUtil.getEntityHitResult(
                mc.level,
                simulatingEntity,
                prevPos3d,
                pos3d,
                dimensions.makeBoundingBox(prevPos3d).expandTowards(velocity.x, velocity.y, velocity.z).inflate(1.0),
                { entity -> !entity.isSpectator && entity.isAlive && entity.isPickable },
                getToleranceMargin()
            )

            if (entityCollision == null || (tickCount <= 1 && entityCollision is EntityHitResult && entityCollision.entity == mc.player)) {
                return SimulationStep(hitOrDeflect(blockCollision), blockCollision)
            }

            if (hitOrDeflect(entityCollision)) return SimulationStep(true, entityCollision)
            return SimulationStep(false)
        }
    }

    /**
     * [Projectile.hitTargetOrDeflectSelf]
     * [Projectile.onHit]
     * [ProjectileDeflection]
     */
    private fun hitOrDeflect(hitResult: HitResult): Boolean {
        when (hitResult) {
            is EntityHitResult -> {
                val entity = hitResult.entity
                Utils.set(pos, hitResult.location)

                if ((entity is Breeze && simulatingEntity !is AbstractWindCharge) || entity.deflection(simulatingEntity) == ProjectileDeflection.REVERSE) {
                    velocity.mul(-0.5)
                    return false
                }

                // if we keep this it makes trajectories look awful when you throw wind charges
//                if (entity.type.`is`(EntityTypeTags.REDIRECTABLE_PROJECTILE) && entity is Projectile) {
//                    Utils.set(velocity, entity.rotationVector)
//                    return false
//                }

                // not perfectly accurate but you would otherwise have to trace significant amounts of the damage stack
                if (entity is LivingEntity && entity.isBlocking && simulatingEntity is AbstractArrow) {
                    velocity.mul(-0.5).mul(0.2)
                    return velocity.lengthSquared() < 1.0E-7
                }

                return true
            }
            is BlockHitResult -> {
                Utils.set(pos, hitResult.location)

                if (simulatingEntity.shouldBounceOnWorldBorder() && hitResult.isWorldBorderHit) {
                    velocity.mul(-0.5).mul(0.2)
                    return false
                }

                return hitResult.type != HitResult.Type.MISS
            }
            else -> return false
        }
    }

    private fun getToleranceMargin(): Float = ((tickCount - 2) / 20.0f).coerceIn(0.0f, 0.3f)

}
