package com.github.epsilon.kernel.gameplay.entity.simulator

import com.github.epsilon.kernel.gameplay.inventory.EnchantmentUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.RotationManager
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.core.component.DataComponents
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
import net.minecraft.world.level.material.FluidIds
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import org.joml.Quaterniond
import org.joml.Vector3d
import java.util.function.Predicate
import kotlin.math.cos
import kotlin.math.sin

class ProjectileEntitySimulator {
    private val blockPos = BlockPos.MutableBlockPos()

    private val pos3d = Vec3(0.0, 0.0, 0.0)
    private val prevPos3d = Vec3(0.0, 0.0, 0.0)

    val pos = Vector3d()
    private val velocity = Vector3d()

    private var simulatingEntity: Projectile? = null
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

        // 爆炸物（恶魂火球、凋灵之首等）
        private val EXPLOSIVE = MotionData(0f, 0f, 0.0, 1f, 1f, null)
        private val WIND_CHARGE = MotionData(1.5f, 0f, 0.0, 1f, 1f, EntityTypes.WIND_CHARGE)

        // AbstractArrow
        private val ARROW = MotionData(0f, 0f, 0.05, 0.99f, 0.6f, EntityTypes.ARROW)
        private val TRIDENT = MotionData(2.5f, 0f, 0.05, 0.99f, 0.99f, EntityTypes.TRIDENT)

        // 其他
        private val FIREWORK_ROCKET = MotionData(0f, 0f, 0.0, 1f, 1f, EntityTypes.FIREWORK_ROCKET)
        private val FISHING_BOBBER = MotionData(0f, 0f, 0.03, 0.92f, 0f, EntityTypes.FISHING_BOBBER)
        private val LLAMA_SPIT = MotionData(1.5f, 0f, 0.06, 0.99f, 0f, EntityTypes.LLAMA_SPIT)
    }

    fun reset() {
        simulatingEntity = null
    }

    // 手持物品

    context(nn: NonNullContext)
    fun set(user: Entity, itemStack: ItemStack, angleOffset: Double, accurate: Boolean, tickDelta: Float): Boolean {
        return when (itemStack.item) {
            is BowItem -> {
                val livingEntity = user as? LivingEntity ?: return false
                var charge = BowItem.getPowerForTime(livingEntity.ticksUsingItem)

                if (charge <= 0.1f) {
                    if (user === nn.player) charge = 1f
                    else return false
                }

                set(user, angleOffset, accurate, tickDelta, ARROW.withPower(charge * 3f))
            }

            is CrossbowItem -> {
                val projectilesComponent = itemStack.get(DataComponents.CHARGED_PROJECTILES) ?: return false

                val speed = CrossbowItem.getShootingPower(projectilesComponent)
                val isFirework = projectilesComponent.contains(Items.FIREWORK_ROCKET)
                val data = if (isFirework) FIREWORK_ROCKET.withPower(speed) else ARROW.withPower(speed)
                if (!set(user, angleOffset, accurate, tickDelta, data)) return false

                this.pierceLevel = if (isFirework) {
                    0
                } else {
                    EnchantmentUtils.getEnchantmentLevel(itemStack, Enchantments.PIERCING)
                }
                true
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
            else -> false
        }
    }

    context(nn: NonNullContext)
    fun set(user: Entity, angleOffset: Double, accurate: Boolean, tickDelta: Float, data: MotionData): Boolean {
        val projectile = data.entity?.create(nn.level, EntitySpawnReason.NATURAL) as? Projectile ?: return false

        val pose = user.pose
        setPosFromEntity(user, tickDelta).add(0.0, (user.getEyeHeight(pose) - 0.1f).toDouble(), 0.0)

        val yaw: Double
        val pitch: Double

        if (user === nn.player && RotationManager.isActive()) {
            yaw = RotationManager.rotations.yaw.toDouble()
            pitch = RotationManager.rotations.pitch.toDouble()
        } else {
            yaw = user.getYRot(tickDelta).toDouble()
            pitch = user.getXRot(tickDelta).toDouble()
        }

        val x: Double
        val y: Double
        val z: Double

        if (angleOffset == 0.0) {
            x = -sin(yaw * 0.017453292) * cos(pitch * 0.017453292)
            y = -sin((pitch + data.roll) * 0.017453292)
            z = cos(yaw * 0.017453292) * cos(pitch * 0.017453292)
        } else {
            val oppositeRotationVec = user.getUpVector(1.0f)
            val quaternion = Quaterniond().setAngleAxis(
                angleOffset,
                oppositeRotationVec.x,
                oppositeRotationVec.y,
                oppositeRotationVec.z
            )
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

        setSimulationData(projectile, data)
        return true
    }

    context(nn: NonNullContext)
    fun setFishingBobber(user: Entity, tickDelta: Float, data: MotionData): Boolean {
        val projectile = data.entity?.create(nn.level, EntitySpawnReason.NATURAL) as? Projectile ?: return false

        val yaw: Double
        val pitch: Double

        if (user === nn.player && RotationManager.isActive()) {
            yaw = RotationManager.rotations.yaw.toDouble()
            pitch = RotationManager.rotations.pitch.toDouble()
        } else {
            yaw = user.getYRot(tickDelta).toDouble()
            pitch = user.getXRot(tickDelta).toDouble()
        }

        val h = cos(-yaw * 0.017453292f - 3.1415927f)
        val i = sin(-yaw * 0.017453292f - 3.1415927f)
        val j = -cos(-pitch * 0.017453292f)
        val k = sin(-pitch * 0.017453292f)

        val pose = user.pose
        setPosFromEntity(user, tickDelta).sub(i * 0.3, 0.0, h * 0.3).add(0.0, user.getEyeHeight(pose).toDouble(), 0.0)

        velocity.set(-i, (-(k / j)).coerceIn(-5.0, 5.0), -h)

        val l = velocity.length()
        velocity.mul(0.6 / l + 0.5, 0.6 / l + 0.5, 0.6 / l + 0.5)

        setSimulationData(projectile, data)
        return true
    }

    // 已发射的投掷物

    fun set(entity: Entity): Boolean {
        // 跳过已插入方块的实体
        if (entity is AbstractArrow && entity.isInGround) return false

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

    /** 以同一次网络观测的位置、速度和飞行步数初始化，碰撞容差也从该步数开始计算。 */
    internal fun set(pearl: ThrownEnderpearl, start: Vec3, movement: Vec3, age: Int) {
        set(pearl)
        pos.set(start.x, start.y, start.z)
        velocity.set(movement.x, movement.y, movement.z)
        tickCount = age
    }

    fun set(entity: Projectile, data: MotionData) {
        pos.set(entity.x, entity.y, entity.z)

        val movement = entity.deltaMovement
        velocity.set(movement.x, movement.y, movement.z)

        setSimulationData(entity, data)
    }

    private fun setSimulationData(entity: Projectile, data: MotionData) {
        this.gravity = data.gravity
        this.airDrag = data.airDrag
        this.waterDrag = data.waterDrag
        this.simulatingEntity = entity
        this.dimensions = entity.getDimensions(entity.pose)
        this.isInWater = entity.isInWater
        this.tickCount = entity.tickCount
        this.pierceLevel = 0
    }

    context(nn: NonNullContext)
    fun tick(): SimulationStep = tick { true }

    /** 调用方可排除预测时已经移开的实体，方块和其余实体仍按原路径检测。 */
    context(nn: NonNullContext)
    internal fun tick(entityFilter: (Entity) -> Boolean): SimulationStep {
        val entity = simulatingEntity ?: return SimulationStep.MISS
        tickCount++
        prevPos3d.set(pos)

        val drag = (if (isInWater) waterDrag else airDrag).toDouble()

        when (entity) {
            // 重力 -> 阻力 -> 位移
            is ThrowableProjectile, is AbstractHurtingProjectile -> {
                velocity.sub(0.0, gravity, 0.0)
                velocity.mul(drag)
                pos.add(velocity)
                tickIsTouchingWater()
            }
            // 位移 -> 阻力 -> 重力
            is AbstractArrow, is LlamaSpit -> {
                pos.add(velocity)
                velocity.mul(drag)
                velocity.sub(0.0, gravity, 0.0)
                tickIsTouchingWater()
            }
            // 重力 -> 位移 -> 阻力
            // 对浮漂和烟花火箭准确，后续若新增其他投掷物需重新核对
            else -> {
                tickIsTouchingWater()
                velocity.sub(0.0, gravity, 0.0)
                pos.add(velocity)
                velocity.mul(drag)
            }
        }

        // 检查是否低于世界底界
        if (pos.y < nn.level.minY) return SimulationStep.MISS

        // 检查区块是否已加载
        val chunkX = SectionPos.posToSectionCoord(pos.x)
        val chunkZ = SectionPos.posToSectionCoord(pos.z)
        if (!nn.level.chunkSource.hasChunk(chunkX, chunkZ)) return SimulationStep.MISS

        // 碰撞检测
        pos3d.set(pos)
        if (pos3d == prevPos3d) return SimulationStep.MISS

        return getCollision(entity, entityFilter)
    }

    /**
     * [net.minecraft.world.entity.EntityFluidInteraction.update]
     */
    context(nn: NonNullContext)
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
                    val fluidState = nn.level.getFluidState(blockPos)
                    if (fluidState.typeHolder().`is`(FluidIds.WATER)) {
                        val fluidY = y + fluidState.getHeight(nn.level, blockPos)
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
     * 参考 [net.minecraft.world.entity.projectile.ProjectileUtil.getHitResult]
     *
     * 原版从当前位置检测到下一位置，而这里从上一位置检测到当前位置。
     * 这样可以避免起点处碰撞检测失效的问题——否则模拟的投掷物可能直接穿过方块，
     * 直到下一次检测才触发碰撞。原版有其他逻辑处理该问题，此处用这种方式修正最简单。
     * 我去我太牛逼了。
     */
    context(nn: NonNullContext)
    private fun getCollision(simulatingEntity: Projectile, entityFilter: (Entity) -> Boolean): SimulationStep {
        val blockCollision = nn.level.clipIncludingBorder(
            ClipContext(
                prevPos3d,
                pos3d,
                ClipContext.Block.COLLIDER,
                if (waterDrag == 0f) ClipContext.Fluid.ANY else ClipContext.Fluid.NONE,
                simulatingEntity
            )
        )
        if (blockCollision.type != HitResult.Type.MISS) {
            pos3d.set(blockCollision.location)
        }

        val collidable = Predicate<Entity> { !it.isSpectator && it.isAlive && it.isPickable && entityFilter(it) }
        // AbstractArrow#stepMoveAndHit(BlockHitResult)
        if (simulatingEntity is AbstractArrow) {
            val entityCollisions = ProjectileUtil.getManyEntityHitResult(
                nn.level,
                simulatingEntity,
                prevPos3d,
                pos3d,
                dimensions.makeBoundingBox(prevPos3d).expandTowards(velocity.x, velocity.y, velocity.z).inflate(1.0),
                collidable,
                getToleranceMargin(),
                ClipContext.Block.COLLIDER,
                false,
                true
            )

            // 避免在移动的第一 tick 将模拟投掷物判定为与自己碰撞
            entityCollisions.removeIf { collision -> tickCount <= 1 && collision.entity === nn.player }
            if (entityCollisions.isEmpty()) return SimulationStep(
                hitOrDeflect(simulatingEntity, blockCollision),
                blockCollision
            )

            var stop = false
            val hits = mutableListOf<HitResult>()
            for (result in entityCollisions) {
                val hit = hitOrDeflect(simulatingEntity, result)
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
                nn.level,
                simulatingEntity,
                prevPos3d,
                pos3d,
                dimensions.makeBoundingBox(prevPos3d).expandTowards(velocity.x, velocity.y, velocity.z).inflate(1.0),
                collidable,
                getToleranceMargin()
            )

            if (entityCollision == null || (tickCount <= 1 && entityCollision.entity === nn.player)) {
                return SimulationStep(hitOrDeflect(simulatingEntity, blockCollision), blockCollision)
            }

            if (hitOrDeflect(simulatingEntity, entityCollision)) return SimulationStep(true, entityCollision)
            return SimulationStep(false)
        }
    }

    /**
     * [Projectile.hitTargetOrDeflectSelf]
     * [Projectile.onHit]
     * [ProjectileDeflection]
     */
    private fun hitOrDeflect(simulatingEntity: Projectile, hitResult: HitResult): Boolean {
        when (hitResult) {
            is EntityHitResult -> {
                val entity = hitResult.entity
                pos.set(hitResult.location.x, hitResult.location.y, hitResult.location.z)

                if ((entity is Breeze && simulatingEntity !is AbstractWindCharge) || entity.deflection(simulatingEntity) == ProjectileDeflection.REVERSE) {
                    velocity.mul(-0.5)
                    return false
                }

                // 并非完全精确，但如果要完全一致则需要追踪大量伤害结算逻辑
                if (entity is LivingEntity && entity.isBlocking && simulatingEntity is AbstractArrow) {
                    velocity.mul(-0.5).mul(0.2)
                    return velocity.lengthSquared() < 1.0E-7
                }

                return true
            }

            is BlockHitResult -> {
                pos.set(hitResult.location.x, hitResult.location.y, hitResult.location.z)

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

    private fun setPosFromEntity(entity: Entity, tickDelta: Float): Vector3d {
        val delta = tickDelta.toDouble()
        return pos.set(
            Mth.lerp(delta, entity.xOld, entity.x),
            Mth.lerp(delta, entity.yOld, entity.y),
            Mth.lerp(delta, entity.zOld, entity.z)
        )
    }

    private fun Vec3.set(vec: Vector3d) {
        this.x = vec.x
        this.y = vec.y
        this.z = vec.z
    }

    private fun Vec3.set(vec: Vec3) {
        this.x = vec.x
        this.y = vec.y
        this.z = vec.z
    }
}
