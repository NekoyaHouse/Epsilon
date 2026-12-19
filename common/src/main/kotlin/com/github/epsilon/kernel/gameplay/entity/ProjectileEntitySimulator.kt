package com.github.epsilon.kernel.gameplay.entity

import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.kernel.gameplay.inventory.EnchantmentUtils
import com.github.epsilon.managers.RotationManager
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.core.component.DataComponents
import net.minecraft.tags.FluidTags
import net.minecraft.util.Mth
import net.minecraft.world.entity.*
import net.minecraft.world.entity.monster.breeze.Breeze
import net.minecraft.world.entity.projectile.*
import net.minecraft.world.entity.projectile.arrow.AbstractArrow
import net.minecraft.world.entity.projectile.arrow.Arrow
import net.minecraft.world.entity.projectile.arrow.SpectralArrow
import net.minecraft.world.entity.projectile.arrow.ThrownTrident
import net.minecraft.world.entity.projectile.hurtingprojectile.AbstractHurtingProjectile
import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.AbstractWindCharge
import net.minecraft.world.entity.projectile.throwableitemprojectile.*
import net.minecraft.world.item.*
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import org.joml.Quaterniond
import org.joml.Vector3d
import java.util.*
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class SimulationStep(
    val shouldStop: Boolean,
    vararg val hitResults: HitResult,
) {
    companion object {
        val MISS = SimulationStep(true)
        val CONTINUE = SimulationStep(false)
    }
}

class ProjectileEntitySimulator {

    enum class MotionInheritance {
        None,
        Horizontal,
        Full,
    }

    data class MotionData(
        val power: Float,
        val roll: Float,
        val gravity: Double,
        val airDrag: Float,
        val waterDrag: Float,
        val entity: EntityType<*>?,
    ) {
        fun withPower(power: Float): MotionData = copy(power = power)
    }

    private val blockPos = BlockPos.MutableBlockPos()
    private val standInCache = IdentityHashMap<EntityType<*>, Projectile>()
    private var standInLevel: ClientLevel? = null

    val pos = Vector3d()
    private val velocity = Vector3d()

    private var pos3d = Vec3.ZERO
    private var prevPos3d = Vec3.ZERO

    var collideWithEntities = true

    private var simulatingEntity: Projectile? = null
    private var simulationSource: Entity? = null
    private var simulationOwner: Entity? = null
    private var canMutateSimulatingEntity = false
    private var leftOwner = true
    private var ownerExclusionBox: AABB? = null
    private var dimensions: EntityDimensions = EntityDimensions.fixed(0.25f, 0.25f)
    private var age = 0
    private var pierceLevel = 0
    private var gravity = 0.0
    private var airDrag = 1.0f
    private var waterDrag = 1.0f
    private var isTouchingWater = false

    val prevPos: Vec3
        get() = prevPos3d

    val curPos: Vec3
        get() = pos3d

    fun getDimensions(): EntityDimensions = dimensions

    fun offsetOrigin(offset: Vec3?) {
        if (offset == null || offset == Vec3.ZERO) return
        pos.add(offset.x, offset.y, offset.z)
        val updated = Vec3(pos.x, pos.y, pos.z)
        pos3d = updated
        prevPos3d = updated
        syncSimulatingEntity()
    }

    fun setWithRotation(
        user: Entity,
        itemStack: ItemStack,
        yawDeg: Float,
        pitchDeg: Float,
        angleOffset: Double,
        motionInheritance: MotionInheritance,
        tickDelta: Float,
    ): Boolean {
        val item = itemStack.item
        when (item) {
            is BowItem -> {
                if (user !is LivingEntity) return false
                var charge = BowItem.getPowerForTime(user.ticksUsingItem)
                if (charge <= 0.1f) {
                    if (user === mc.player) charge = 1f else return false
                }
                setWithRotation(
                    user,
                    yawDeg,
                    pitchDeg,
                    angleOffset,
                    motionInheritance,
                    tickDelta,
                    ARROW.withPower(charge * 3f)
                )
            }

            is CrossbowItem -> {
                val charged = itemStack.get(DataComponents.CHARGED_PROJECTILES)
                if (charged == null || charged.isEmpty) return false
                val speed = if (charged.contains(Items.FIREWORK_ROCKET)) 1.6f else 3.15f
                if (charged.contains(Items.FIREWORK_ROCKET)) {
                    setWithRotation(
                        user,
                        yawDeg,
                        pitchDeg,
                        angleOffset,
                        motionInheritance,
                        tickDelta,
                        FIREWORK_ROCKET.withPower(speed)
                    )
                    pierceLevel = 0
                } else {
                    setWithRotation(
                        user,
                        yawDeg,
                        pitchDeg,
                        angleOffset,
                        motionInheritance,
                        tickDelta,
                        ARROW.withPower(speed)
                    )
                    pierceLevel = EnchantmentUtils.getEnchantmentLevel(itemStack, Enchantments.PIERCING)
                }
            }

            is WindChargeItem -> setWithRotation(
                user,
                yawDeg,
                pitchDeg,
                angleOffset,
                motionInheritance,
                tickDelta,
                WIND_CHARGE
            )

            is TridentItem -> setWithRotation(
                user,
                yawDeg,
                pitchDeg,
                angleOffset,
                motionInheritance,
                tickDelta,
                TRIDENT
            )

            is SnowballItem -> setWithRotation(
                user,
                yawDeg,
                pitchDeg,
                angleOffset,
                motionInheritance,
                tickDelta,
                SNOWBALL
            )

            is EggItem -> setWithRotation(user, yawDeg, pitchDeg, angleOffset, motionInheritance, tickDelta, EGG)
            is EnderpearlItem -> setWithRotation(
                user,
                yawDeg,
                pitchDeg,
                angleOffset,
                motionInheritance,
                tickDelta,
                ENDER_PEARL
            )

            is ExperienceBottleItem -> setWithRotation(
                user,
                yawDeg,
                pitchDeg,
                angleOffset,
                motionInheritance,
                tickDelta,
                EXPERIENCE_BOTTLE
            )

            is SplashPotionItem -> setWithRotation(
                user,
                yawDeg,
                pitchDeg,
                angleOffset,
                motionInheritance,
                tickDelta,
                SPLASH_POTION
            )

            is LingeringPotionItem -> setWithRotation(
                user,
                yawDeg,
                pitchDeg,
                angleOffset,
                motionInheritance,
                tickDelta,
                LINGERING_POTION
            )

            is FishingRodItem -> setFishingBobberWithRotation(user, yawDeg, pitchDeg, tickDelta, FISHING_BOBBER)
            else -> return false
        }
        return true
    }

    fun setWithRotation(
        user: Entity,
        yawDeg: Float,
        pitchDeg: Float,
        angleOffset: Double,
        motionInheritance: MotionInheritance,
        tickDelta: Float,
        data: MotionData,
    ) {
        val pose = user.pose
        setLerpedEntityPos(user, tickDelta)
        pos.add(0.0, user.getEyeHeight(pose) - 0.1, 0.0)

        val yaw = yawDeg.toDouble()
        val pitch = pitchDeg.toDouble()
        val x: Double
        val y: Double
        val z: Double

        if (angleOffset == 0.0) {
            x = -sin(yaw * DEG_TO_RAD) * cos(pitch * DEG_TO_RAD)
            y = -sin((pitch + data.roll) * DEG_TO_RAD)
            z = cos(yaw * DEG_TO_RAD) * cos(pitch * DEG_TO_RAD)
        } else {
            val rotationVec = rotationVecFromYawPitch(yawDeg, pitchDeg)
            val oppositeVec = rotationVec.scale(-1.0)
            val quaternion = Quaterniond().setAngleAxis(angleOffset, oppositeVec.x, oppositeVec.y, oppositeVec.z)
            val rotated = Vector3d(rotationVec.x, rotationVec.y, rotationVec.z).rotate(quaternion)
            x = rotated.x
            y = rotated.y
            z = rotated.z
        }

        velocity.set(x, y, z).normalize().mul(data.power.toDouble())
        applyShooterVelocity(user, motionInheritance)

        simulationSource = null
        canMutateSimulatingEntity = true
        val standIn = prepareHeldStandIn(user, data.entity)
        setSimulationData(standIn, data, owner = user, isHeldItem = true)
    }

    fun setFishingBobberWithRotation(
        user: Entity,
        yawDeg: Float,
        pitchDeg: Float,
        tickDelta: Float,
        data: MotionData,
    ) {
        val yaw = yawDeg.toDouble()
        val pitch = pitchDeg.toDouble()

        val h = cos(-yaw * DEG_TO_RAD_F - Math.PI)
        val i = sin(-yaw * DEG_TO_RAD_F - Math.PI)
        val j = -cos(-pitch * DEG_TO_RAD_F)
        val k = sin(-pitch * DEG_TO_RAD_F)

        setLerpedEntityPos(user, tickDelta)
        pos.sub(i * 0.3, 0.0, h * 0.3).add(0.0, user.getEyeHeight(user.pose).toDouble(), 0.0)

        velocity.set(-i, (-(k / j)).coerceIn(-5.0, 5.0), -h)
        val len = velocity.length()
        val scale = 0.6 / len + 0.5
        velocity.mul(scale, scale, scale)

        simulationSource = null
        canMutateSimulatingEntity = true
        val standIn = prepareHeldStandIn(user, data.entity)
        setSimulationData(standIn, data, owner = user, isHeldItem = true)
    }

    /**
     * 按实体当前视角（本地玩家在 RotationManager 托管时优先使用托管角度）初始化手持投掷物模拟。
     */
    fun set(
        user: Entity,
        itemStack: ItemStack,
        angleOffset: Double,
        accurate: Boolean,
        tickDelta: Float,
    ): Boolean {
        val item = itemStack.item
        when (item) {
            is BowItem -> {
                if (user !is LivingEntity) return false
                var charge = BowItem.getPowerForTime(user.ticksUsingItem)
                if (charge <= 0.1f) {
                    if (user === mc.player) charge = 1f else return false
                }
                set(user, angleOffset, accurate, tickDelta, ARROW.withPower(charge * 3f))
            }

            is CrossbowItem -> {
                val charged = itemStack.get(DataComponents.CHARGED_PROJECTILES)
                if (charged == null || charged.isEmpty) return false
                val speed = if (charged.contains(Items.FIREWORK_ROCKET)) 1.6f else 3.15f
                if (charged.contains(Items.FIREWORK_ROCKET)) {
                    set(user, angleOffset, accurate, tickDelta, FIREWORK_ROCKET.withPower(speed))
                    pierceLevel = 0
                } else {
                    set(user, angleOffset, accurate, tickDelta, ARROW.withPower(speed))
                    pierceLevel = EnchantmentUtils.getEnchantmentLevel(itemStack, Enchantments.PIERCING)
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

    fun set(
        user: Entity,
        angleOffset: Double,
        accurate: Boolean,
        tickDelta: Float,
        data: MotionData,
    ) {
        setLerpedEntityPos(user, tickDelta)
        pos.add(0.0, user.getEyeHeight(user.pose) - 0.1, 0.0)

        val useManaged = user === mc.player && RotationManager.isActive()
        val yaw = if (useManaged) RotationManager.rotations.yaw.toDouble() else user.getViewYRot(tickDelta).toDouble()
        val pitch =
            if (useManaged) RotationManager.rotations.pitch.toDouble() else user.getViewXRot(tickDelta).toDouble()

        val x: Double
        val y: Double
        val z: Double

        if (angleOffset == 0.0) {
            x = -sin(yaw * DEG_TO_RAD) * cos(pitch * DEG_TO_RAD)
            y = -sin((pitch + data.roll) * DEG_TO_RAD)
            z = cos(yaw * DEG_TO_RAD) * cos(pitch * DEG_TO_RAD)
        } else {
            val upVec = if (useManaged) upVecFromYawPitch(yaw.toFloat(), pitch.toFloat()) else user.getUpVector(1.0f)
            val viewVec =
                if (useManaged) rotationVecFromYawPitch(yaw.toFloat(), pitch.toFloat()) else user.getViewVector(1.0f)
            val quaternion = Quaterniond().setAngleAxis(angleOffset, upVec.x, upVec.y, upVec.z)
            val rotated = Vector3d(viewVec.x, viewVec.y, viewVec.z).rotate(quaternion)
            x = rotated.x
            y = rotated.y
            z = rotated.z
        }

        velocity.set(x, y, z).normalize().mul(data.power.toDouble())
        if (accurate) {
            val vel = user.knownMovement
            velocity.add(vel.x, if (user.onGround()) 0.0 else vel.y, vel.z)
        }

        simulationSource = null
        canMutateSimulatingEntity = true
        val standIn = prepareHeldStandIn(user, data.entity)
        setSimulationData(standIn, data, owner = user, isHeldItem = true)
    }

    fun setFishingBobber(user: Entity, tickDelta: Float, data: MotionData) {
        val useManaged = user === mc.player && RotationManager.isActive()
        val yaw = if (useManaged) RotationManager.rotations.yaw else user.getViewYRot(tickDelta)
        val pitch = if (useManaged) RotationManager.rotations.pitch else user.getViewXRot(tickDelta)
        setFishingBobberWithRotation(user, yaw, pitch, tickDelta, data)
    }

    /**
     * 以世界中已存在的投掷物实体初始化模拟。
     */
    fun set(entity: Entity): Boolean {
        if (entity is AbstractArrow && entity.onGround() && entity.deltaMovement.lengthSqr() < 1.0E-7) {
            return false
        }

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
            gravity = 0.0
        }

        return true
    }

    fun set(entity: Projectile, data: MotionData) {
        pos.set(entity.x, entity.y, entity.z)
        val movement = entity.deltaMovement
        velocity.set(movement.x, movement.y, movement.z)
        simulationSource = entity
        val standIn = standInFor(entity)
        canMutateSimulatingEntity = standIn !== entity
        setSimulationData(standIn, data, owner = entity.owner, isHeldItem = false)
    }

    fun tick(): SimulationStep {
        val level = mc.level ?: return SimulationStep.MISS
        val simEntity = simulatingEntity ?: return SimulationStep.MISS

        prevPos3d = Vec3(pos.x, pos.y, pos.z)

        // MC 26.4.1 ThrowableProjectile 在移动前应用重力与阻尼
        val throwable = simEntity is ThrowableProjectile
        if (throwable) {
            velocity.sub(0.0, gravity, 0.0)
            velocity.mul((if (isTouchingWater) waterDrag else airDrag).toDouble())
        }

        pos.add(velocity)
        syncSimulatingEntity()

        if (pos.y < level.minY) {
            age++
            return SimulationStep.MISS
        }

        val chunkX = SectionPos.posToSectionCoord(pos.x)
        val chunkZ = SectionPos.posToSectionCoord(pos.z)
        val isChunkLoaded = level.chunkSource.hasChunk(chunkX, chunkZ)

        pos3d = Vec3(pos.x, pos.y, pos.z)
        if (pos3d == prevPos3d) {
            age++
            return SimulationStep.MISS
        }

        var collision = SimulationStep.CONTINUE

        if (isChunkLoaded) {
            collision = getCollision(level, simEntity)
            if (collision.shouldStop) {
                age++
                return collision
            }
            tickIsTouchingWater(level)
        } else {
            isTouchingWater = false
        }

        if (simEntity is AbstractArrow || simEntity is LlamaSpit || simEntity is AbstractHurtingProjectile) {
            velocity.mul((if (isTouchingWater) waterDrag else airDrag).toDouble())
            velocity.sub(0.0, gravity, 0.0)
        } else if (!throwable) {
            velocity.sub(0.0, gravity, 0.0)
            velocity.mul((if (isTouchingWater) waterDrag else airDrag).toDouble())
        }

        age++
        updateLeftOwner()
        return collision
    }

    private fun acquireStandIn(type: EntityType<*>?): Projectile? {
        val level = mc.level ?: return null
        if (type == null) return null
        if (standInLevel !== level) {
            standInCache.clear()
            standInLevel = level
        }
        standInCache[type]?.let { return it }
        val created = type.create(level, EntitySpawnReason.LOAD)
        if (created is Projectile) {
            // MC 26.4.1 未分配 ID 的实体在 getId()/equals() 时会抛异常，为虚拟替身分配独立负数 ID
            created.id = -1 - standInCache.size
            standInCache[type] = created
            return created
        }
        return null
    }

    private fun prepareHeldStandIn(user: Entity, type: EntityType<*>?): Projectile? {
        val standIn = acquireStandIn(type) ?: return null
        standIn.setOwner(user)
        standIn.tickCount = 0
        standIn.isNoGravity = false
        standIn.remainingFireTicks = 0
        return standIn
    }

    private fun standInFor(source: Projectile): Projectile {
        val dummy = acquireStandIn(source.type) ?: return source
        dummy.setOwner(source.owner)
        dummy.isNoGravity = source.isNoGravity
        dummy.tickCount = source.tickCount
        dummy.yRot = source.yRot
        dummy.xRot = source.xRot
        dummy.setPos(source.position())
        dummy.deltaMovement = source.deltaMovement
        dummy.remainingFireTicks = source.remainingFireTicks
        return dummy
    }

    private fun setSimulationData(
        entity: Projectile?,
        data: MotionData,
        owner: Entity?,
        isHeldItem: Boolean,
    ) {
        gravity = data.gravity
        airDrag = data.airDrag
        waterDrag = data.waterDrag
        simulatingEntity = entity
        simulationOwner = owner
        if (simulationSource == null) simulationSource = entity

        val current = Vec3(pos.x, pos.y, pos.z)
        pos3d = current
        prevPos3d = current

        if (entity != null) {
            if (canMutateSimulatingEntity) {
                entity.setPos(current)
                entity.deltaMovement = Vec3(velocity.x, velocity.y, velocity.z)
            }
            dimensions = entity.getDimensions(entity.pose)
            age = if (isHeldItem) 0 else entity.tickCount
        } else {
            dimensions = EntityDimensions.fixed(0.25f, 0.25f)
            age = 0
        }

        if (isHeldItem) {
            leftOwner = owner == null
            ownerExclusionBox = owner?.let { sweptOwnerExclusionBox(it) }
        } else {
            leftOwner = age > 1
            ownerExclusionBox = if (!leftOwner) owner?.let { sweptOwnerExclusionBox(it) } else null
        }

        pierceLevel = 0
        mc.level?.let { tickIsTouchingWater(it) }
    }

    private fun sweptOwnerExclusionBox(owner: Entity): AABB {
        var box = owner.boundingBox
        val root = owner.rootVehicle
        if (root !== owner) {
            box = box.minmax(root.boundingBox)
            for (passenger in root.passengers) {
                box = box.minmax(passenger.boundingBox)
            }
        }
        val dx = owner.xo - owner.x
        val dy = owner.yo - owner.y
        val dz = owner.zo - owner.z
        return if (dx != 0.0 || dy != 0.0 || dz != 0.0) {
            box.minmax(box.move(dx, dy, dz))
        } else {
            box
        }
    }

    private fun updateLeftOwner() {
        if (leftOwner) return
        val box = ownerExclusionBox
        if (box == null) {
            if (age > 1) leftOwner = true
            return
        }
        val projectileBox = dimensions.makeBoundingBox(pos.x, pos.y, pos.z)
            .expandTowards(velocity.x, velocity.y, velocity.z)
            .inflate(1.0)
        if (!projectileBox.intersects(box)) {
            leftOwner = true
            ownerExclusionBox = null
        }
    }

    private fun isOwnerEntity(owner: Entity?, entity: Entity): Boolean {
        if (owner != null) {
            return entity === owner || owner.isPartOfSameEntityGraph(entity)
        }
        return age <= 1 && entity === mc.player
    }

    private fun syncSimulatingEntity() {
        val entity = simulatingEntity ?: return
        if (!canMutateSimulatingEntity) return
        entity.setPos(pos.x, pos.y, pos.z)
        entity.deltaMovement = Vec3(velocity.x, velocity.y, velocity.z)
        entity.tickCount = age
    }

    private fun isSimulatedSelf(entity: Entity): Boolean =
        entity === simulationSource || entity === simulatingEntity

    private fun applyShooterVelocity(user: Entity, motionInheritance: MotionInheritance) {
        val vel = user.knownMovement
        when (motionInheritance) {
            MotionInheritance.None -> Unit
            MotionInheritance.Horizontal -> velocity.add(vel.x, 0.0, vel.z)
            MotionInheritance.Full -> velocity.add(vel.x, if (user.onGround()) 0.0 else vel.y, vel.z)
        }
    }

    private fun setLerpedEntityPos(entity: Entity, tickDelta: Float) {
        val x = Mth.lerp(tickDelta.toDouble(), entity.xo, entity.x)
        val y = Mth.lerp(tickDelta.toDouble(), entity.yo, entity.y)
        val z = Mth.lerp(tickDelta.toDouble(), entity.zo, entity.z)
        pos.set(x, y, z)
    }

    private fun tickIsTouchingWater(level: ClientLevel) {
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
                    val fluidState = level.getFluidState(blockPos)
                    if (fluidState.`is`(FluidTags.WATER)) {
                        val fluidY = y + fluidState.getHeight(level, blockPos)
                        if (fluidY >= box.minY) {
                            isTouchingWater = true
                            return
                        }
                    }
                }
            }
        }
        isTouchingWater = false
    }

    private fun getCollision(level: ClientLevel, simEntity: Projectile): SimulationStep {
        val blockCollision = level.clipIncludingBorder(
            ClipContext(
                prevPos3d,
                pos3d,
                ClipContext.Block.COLLIDER,
                if (waterDrag == 0f) ClipContext.Fluid.ANY else ClipContext.Fluid.NONE,
                simEntity,
            ),
        )

        if (blockCollision.type != HitResult.Type.MISS) {
            pos3d = blockCollision.location
        }

        if (!collideWithEntities) {
            return SimulationStep(hitOrDeflect(simEntity, blockCollision), blockCollision)
        }

        val searchBox = dimensions.makeBoundingBox(prevPos3d)
            .expandTowards(velocity.x, velocity.y, velocity.z)
            .inflate(1.0)
        val owner = simulationOwner ?: simEntity.owner
        val filter: (Entity) -> Boolean = { entity ->
            !isSimulatedSelf(entity) &&
                !entity.isSpectator &&
                entity.isAlive &&
                entity.isPickable &&
                (leftOwner || !isOwnerEntity(owner, entity))
        }

        if (simEntity is AbstractArrow) {
            val entityCollisions = ProjectileUtil.getManyEntityHitResult(
                level,
                simEntity,
                prevPos3d,
                pos3d,
                searchBox,
                filter,
                getToleranceMargin(),
                ClipContext.Block.COLLIDER,
                false,
                false,
            )

            if (entityCollisions.isEmpty()) {
                return SimulationStep(hitOrDeflect(simEntity, blockCollision), blockCollision)
            }

            var stop = false
            val hits = ArrayList<HitResult>()
            for (result in entityCollisions) {
                val hit = hitOrDeflect(simEntity, result)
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
                level,
                simEntity,
                prevPos3d,
                pos3d,
                searchBox,
                filter,
                getToleranceMargin(),
            ) ?: return SimulationStep(hitOrDeflect(simEntity, blockCollision), blockCollision)

            return if (hitOrDeflect(simEntity, entityCollision)) {
                SimulationStep(true, entityCollision)
            } else {
                SimulationStep(false)
            }
        }
    }

    private fun hitOrDeflect(simEntity: Projectile, hitResult: HitResult): Boolean {
        when (hitResult) {
            is EntityHitResult -> {
                val entity = hitResult.entity
                val loc = hitResult.location
                pos.set(loc.x, loc.y, loc.z)

                if ((entity is Breeze && simEntity !is AbstractWindCharge) ||
                    entity.deflection(simEntity) == ProjectileDeflection.REVERSE
                ) {
                    velocity.mul(-0.5)
                    return false
                }

                if (entity is LivingEntity && entity.isBlocking && simEntity is AbstractArrow) {
                    velocity.mul(-0.5).mul(0.2)
                    return velocity.lengthSquared() < 1.0E-7
                }

                return true
            }

            is BlockHitResult -> {
                val loc = hitResult.location
                pos.set(loc.x, loc.y, loc.z)
                return hitResult.type != HitResult.Type.MISS
            }

            else -> return false
        }
    }

    private fun getToleranceMargin(): Float = max(0.0f, min(0.3f, (age - 2) / 20.0f))

    companion object {
        private const val DEG_TO_RAD = 0.017453292
        private const val DEG_TO_RAD_F = 0.017453292f

        private val EGG by lazy { MotionData(1.5f, 0f, 0.03, 0.99f, 0.8f, EntityTypes.EGG) }
        private val ENDER_PEARL by lazy { MotionData(1.5f, 0f, 0.03, 0.99f, 0.8f, EntityTypes.ENDER_PEARL) }
        private val SNOWBALL by lazy { MotionData(1.5f, 0f, 0.03, 0.99f, 0.8f, EntityTypes.SNOWBALL) }
        private val EXPERIENCE_BOTTLE by lazy {
            MotionData(
                0.7f,
                -20f,
                0.07,
                0.99f,
                0.8f,
                EntityTypes.EXPERIENCE_BOTTLE
            )
        }
        private val LINGERING_POTION by lazy { MotionData(0.5f, -20f, 0.05, 0.99f, 0.8f, EntityTypes.LINGERING_POTION) }
        private val SPLASH_POTION by lazy { MotionData(0.5f, -20f, 0.05, 0.99f, 0.8f, EntityTypes.SPLASH_POTION) }

        private val EXPLOSIVE by lazy { MotionData(0f, 0f, 0.0, 1f, 1f, null) }
        private val WIND_CHARGE by lazy { MotionData(1.5f, 0f, 0.0, 1f, 1f, EntityTypes.WIND_CHARGE) }

        private val ARROW by lazy { MotionData(0f, 0f, 0.05, 0.99f, 0.6f, EntityTypes.ARROW) }
        private val TRIDENT by lazy { MotionData(2.5f, 0f, 0.05, 0.99f, 0.99f, EntityTypes.TRIDENT) }

        private val FIREWORK_ROCKET by lazy { MotionData(0f, 0f, 0.0, 1f, 1f, EntityTypes.FIREWORK_ROCKET) }
        private val FISHING_BOBBER by lazy { MotionData(0f, 0f, 0.03, 0.92f, 0f, EntityTypes.FISHING_BOBBER) }
        private val LLAMA_SPIT by lazy { MotionData(1.5f, 0f, 0.06, 0.99f, 0f, EntityTypes.LLAMA_SPIT) }

        private fun rotationVecFromYawPitch(yawDeg: Float, pitchDeg: Float): Vec3 {
            val yaw = yawDeg * DEG_TO_RAD
            val pitch = pitchDeg * DEG_TO_RAD
            return Vec3(
                -sin(yaw) * cos(pitch),
                -sin(pitch),
                cos(yaw) * cos(pitch),
            )
        }

        private fun upVecFromYawPitch(yawDeg: Float, pitchDeg: Float): Vec3 =
            rotationVecFromYawPitch(yawDeg, pitchDeg - 90.0f)
    }
}
