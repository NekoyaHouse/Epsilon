package com.github.epsilon.kernel.gameplay.player

import com.github.epsilon.kernel.gameplay.inventory.EnchantmentUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.runSafe
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.tags.DamageTypeTags
import net.minecraft.tags.EntityTypeTags
import net.minecraft.world.Difficulty
import net.minecraft.world.damagesource.CombatRules
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.EquipmentSlotGroup
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.AttributeInstance
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.MaceItem
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.Explosion
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.function.BiFunction
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

object DamageUtils {

    val HIT_FACTORY = RaycastFactory { context, blockPos ->
        runSafe {
            val blockState = level.getBlockState(blockPos)
            if (blockState.block.explosionResistance < 600f) {
                null
            } else {
                blockState.getCollisionShape(level, blockPos).clip(context.start, context.end, blockPos)
            }
        }
    }

    context(nn: NonNullContext)
    fun crystalDamage(
        target: LivingEntity,
        targetPos: Vec3,
        targetBox: AABB,
        explosionPos: Vec3,
        raycastFactory: RaycastFactory,
    ): Float = explosionDamage(target, targetPos, targetBox, explosionPos, 12f, raycastFactory)

    context(nn: NonNullContext)
    fun bedDamage(
        target: LivingEntity,
        targetPos: Vec3,
        targetBox: AABB,
        explosionPos: Vec3,
        raycastFactory: RaycastFactory,
    ): Float = explosionDamage(target, targetPos, targetBox, explosionPos, 10f, raycastFactory)

    context(nn: NonNullContext)
    fun anchorDamage(
        target: LivingEntity,
        targetPos: Vec3,
        targetBox: AABB,
        explosionPos: Vec3,
        raycastFactory: RaycastFactory,
    ): Float = explosionDamage(target, targetPos, targetBox, explosionPos, 10f, raycastFactory)

    context(nn: NonNullContext)
    fun explosionDamage(
        target: LivingEntity,
        targetPos: Vec3,
        targetBox: AABB,
        explosionPos: Vec3,
        power: Float,
        raycastFactory: RaycastFactory,
    ): Float {
        val distance = targetPos.distanceTo(explosionPos)
        if (distance > power) return 0f

        val exposure = getExposure(explosionPos, targetBox, raycastFactory)
        val impact = (1.0 - distance / power) * exposure
        val damage = ((impact * impact + impact) / 2.0 * 7.0 * 12.0 + 1.0).toInt().toFloat()

        return calculateReductions(damage, target, nn.level.damageSources().explosion(null as Explosion?))
    }

    context(nn: NonNullContext)
    fun crystalDamage(
        target: LivingEntity,
        crystal: Vec3,
        predictMovement: Boolean,
        obsidianPos: BlockPos,
    ): Float = overridingExplosionDamage(
        target,
        crystal,
        12f,
        predictMovement,
        obsidianPos,
        Blocks.OBSIDIAN.defaultBlockState(),
    )

    context(nn: NonNullContext)
    fun crystalDamage(target: LivingEntity, crystal: Vec3): Float =
        explosionDamage(target, crystal, 12f, false)

    context(nn: NonNullContext)
    fun bedDamage(target: LivingEntity, bed: Vec3): Float =
        explosionDamage(target, bed, 10f, false)

    context(nn: NonNullContext)
    fun anchorDamage(target: LivingEntity, anchor: Vec3): Float = overridingExplosionDamage(
        target,
        anchor,
        10f,
        false,
        BlockPos.containing(anchor),
        Blocks.AIR.defaultBlockState(),
    )

    context(nn: NonNullContext)
    private fun overridingExplosionDamage(
        target: LivingEntity,
        explosionPos: Vec3,
        power: Float,
        predictMovement: Boolean,
        overridePos: BlockPos,
        overrideState: BlockState,
    ): Float = explosionDamage(
        target,
        explosionPos,
        power,
        predictMovement,
        getOverridingHitFactory(overridePos, overrideState),
    )

    context(nn: NonNullContext)
    private fun explosionDamage(
        target: LivingEntity?,
        explosionPos: Vec3,
        power: Float,
        predictMovement: Boolean,
    ): Float = explosionDamage(target, explosionPos, power, predictMovement, HIT_FACTORY)

    context(nn: NonNullContext)
    private fun explosionDamage(
        target: LivingEntity?,
        explosionPos: Vec3,
        power: Float,
        predictMovement: Boolean,
        raycastFactory: RaycastFactory,
    ): Float {
        if (target == null) return 0f
        if (target is Player && target.isCreative) return 0f

        val movement = target.deltaMovement
        val position = if (predictMovement) target.position().add(movement) else target.position()
        val box = if (predictMovement) target.boundingBox.move(movement) else target.boundingBox

        return explosionDamage(target, position, box, explosionPos, power, raycastFactory)
    }

    fun getOverridingHitFactory(overridePos: BlockPos, overrideState: BlockState): RaycastFactory =
        RaycastFactory { context, blockPos ->
            val level = Minecraft.getInstance().level ?: return@RaycastFactory null
            val blockState = if (blockPos == overridePos) {
                overrideState
            } else {
                val currentState = level.getBlockState(blockPos)
                if (currentState.block.explosionResistance < 600f) return@RaycastFactory null
                currentState
            }

            blockState.getCollisionShape(level, blockPos).clip(context.start, context.end, blockPos)
        }

    context(nn: NonNullContext)
    fun dualOverrideFactory(
        anchorPos: BlockPos,
        shieldPos: BlockPos,
        shieldState: BlockState,
    ): RaycastFactory = RaycastFactory { context, blockPos ->
        val state = when (blockPos) {
            anchorPos -> Blocks.AIR.defaultBlockState()
            shieldPos -> shieldState
            else -> nn.level.getBlockState(blockPos)
        }
        if (state.isAir) return@RaycastFactory null
        state.getCollisionShape(nn.level, blockPos).clip(context.start, context.end, blockPos)
    }

    context(nn: NonNullContext)
    fun getAttackDamage(attacker: LivingEntity, target: Entity): Float {
        val itemDamage = attacker.getAttributeValue(Attributes.ATTACK_DAMAGE).toFloat()
        val damageSource = attackSource(nn.level, attacker)
        val damage = modifyAttackDamage(attacker, target, attacker.weaponItem, damageSource, itemDamage)
        return calculateReductions(damage, target, damageSource)
    }

    context(nn: NonNullContext)
    fun getAttackDamage(attacker: LivingEntity, target: Entity, weapon: ItemStack): Float {
        val original = attacker.getAttribute(Attributes.ATTACK_DAMAGE) ?: return 0f
        val copy = AttributeInstance(Attributes.ATTACK_DAMAGE) {}

        copy.setBaseValue(original.baseValue)
        original.modifiers.forEach(copy::addTransientModifier)
        copy.removeModifier(Item.BASE_ATTACK_DAMAGE_ID)

        weapon.get(DataComponents.ATTRIBUTE_MODIFIERS)?.forEach(EquipmentSlot.MAINHAND) { attribute, modifier ->
            if (attribute == Attributes.ATTACK_DAMAGE) {
                copy.addOrUpdateTransientModifier(modifier)
            }
        }

        val itemDamage = copy.value.toFloat()
        val damageSource = attackSource(nn.level, attacker)
        val damage = modifyAttackDamage(attacker, target, weapon, damageSource, itemDamage)
        return calculateReductions(damage, target, damageSource)
    }

    private fun attackSource(level: ClientLevel, attacker: LivingEntity): DamageSource =
        if (attacker is Player) {
            level.damageSources().playerAttack(attacker)
        } else {
            level.damageSources().mobAttack(attacker)
        }

    private fun modifyAttackDamage(
        attacker: LivingEntity,
        target: Entity,
        weapon: ItemStack,
        damageSource: DamageSource,
        initialDamage: Float,
    ): Float {
        var damage = initialDamage
        var enchantDamage = 0f

        val sharpness = EnchantmentUtils.getEnchantmentLevel(weapon, Enchantments.SHARPNESS)
        if (sharpness > 0) {
            enchantDamage += 1f + 0.5f * (sharpness - 1)
        }

        val baneOfArthropods = EnchantmentUtils.getEnchantmentLevel(weapon, Enchantments.BANE_OF_ARTHROPODS)
        if (baneOfArthropods > 0 && target.typeHolder().`is`(EntityTypeTags.SENSITIVE_TO_BANE_OF_ARTHROPODS)) {
            enchantDamage += 2.5f * baneOfArthropods
        }

        val impaling = EnchantmentUtils.getEnchantmentLevel(weapon, Enchantments.IMPALING)
        if (impaling > 0 && target.typeHolder().`is`(EntityTypeTags.SENSITIVE_TO_IMPALING)) {
            enchantDamage += 2.5f * impaling
        }

        val smite = EnchantmentUtils.getEnchantmentLevel(weapon, Enchantments.SMITE)
        if (smite > 0 && target.typeHolder().`is`(EntityTypeTags.SENSITIVE_TO_SMITE)) {
            enchantDamage += 2.5f * smite
        }

        if (attacker is Player) {
            val charge = attacker.getAttackStrengthScale(0.5f)
            damage *= 0.2f + charge * charge * 0.8f
            enchantDamage *= charge

            val item = weapon.item
            if (item is MaceItem) {
                val bonusDamage = item.getAttackDamageBonus(target, damage, damageSource)
                if (bonusDamage > 0f) {
                    val density = EnchantmentUtils.getEnchantmentLevel(weapon, Enchantments.DENSITY)
                    val densityBonus = if (density > 0) (0.5f * attacker.fallDistance).toFloat() else 0f
                    damage += bonusDamage + densityBonus
                }
            }

            if (
                charge > 0.9f &&
                attacker.fallDistance > 0.0 &&
                !attacker.onGround() &&
                !attacker.onClimbable() &&
                !attacker.isInWater &&
                !attacker.hasEffect(MobEffects.BLINDNESS) &&
                !attacker.isPassenger
            ) {
                damage *= 1.5f
            }
        }

        return damage + enchantDamage
    }


    context(nn: NonNullContext)
    fun fallDamage(entity: LivingEntity): Float {
        if (entity is Player && entity.abilities.flying) return 0f
        if (entity.hasEffect(MobEffects.SLOW_FALLING) || entity.hasEffect(MobEffects.LEVITATION)) return 0f

        val surface = nn.level
            .getChunkAt(entity.blockPosition())
            .getOrCreateHeightmapUnprimed(Heightmap.Types.MOTION_BLOCKING)
            .getFirstAvailable(entity.blockX and 15, entity.blockZ and 15)

        if (entity.blockY >= surface) {
            return fallDamageReductions(nn.level, entity, surface)
        }

        val raycastResult = nn.level.clip(
            ClipContext(
                entity.position(),
                Vec3(entity.x, nn.level.minY.toDouble(), entity.z),
                ClipContext.Block.COLLIDER,
                ClipContext.Fluid.WATER,
                entity,
            ),
        )
        if (raycastResult.type == HitResult.Type.MISS) return 0f

        return fallDamageReductions(nn.level, entity, raycastResult.blockPos.y)
    }

    /**
     * 计算末影珍珠传送对实体造成的实际伤害（含护甲、抗性、保护附魔减伤）。
     */
    context(nn: NonNullContext)
    fun enderPearlDamage(entity: LivingEntity): Float {
        if (entity is Player && entity.abilities.instabuild) return 0f
        return calculateReductions(5.0f, entity, nn.level.damageSources().enderPearl())
    }

    context(nn: NonNullContext)
    private fun fallDamageReductions(level: ClientLevel, entity: LivingEntity, surface: Int): Float {
        var fallHeight = (entity.y - surface.toDouble() + entity.fallDistance - 3.0).toInt()
        val jumpBoost = entity.getEffect(MobEffects.JUMP_BOOST)
        if (jumpBoost != null) {
            fallHeight -= jumpBoost.amplifier + 1
        }

        return calculateReductions(fallHeight.toFloat(), entity, level.damageSources().fall())
    }

    context(nn: NonNullContext)
    fun calculateReductions(damage: Float, entity: Entity, damageSource: DamageSource): Float {
        var reducedDamage = damage

        if (damageSource.scalesWithDifficulty()) {
            when (nn.level.difficulty) {
                Difficulty.EASY -> reducedDamage = min(reducedDamage / 2f + 1f, reducedDamage)
                Difficulty.HARD -> reducedDamage *= 1.5f
                else -> Unit
            }
        }

        if (entity is LivingEntity) {
            reducedDamage = CombatRules.getDamageAfterAbsorb(
                entity,
                reducedDamage,
                damageSource,
                getArmor(entity),
                entity.getAttributeValue(Attributes.ARMOR_TOUGHNESS).toFloat(),
            )
            reducedDamage = resistanceReduction(entity, reducedDamage)
            reducedDamage = protectionReduction(entity, reducedDamage, damageSource)
        }

        return max(reducedDamage, 0f)
    }

    private fun getArmor(entity: LivingEntity): Float =
        floor(entity.getAttributeValue(Attributes.ARMOR)).toFloat()

    private fun protectionReduction(
        player: LivingEntity,
        damage: Float,
        source: DamageSource,
    ): Float {
        if (source.`is`(DamageTypeTags.BYPASSES_INVULNERABILITY)) return damage

        var damageProtection = 0
        for (slot in EquipmentSlotGroup.ARMOR) {
            val stack = player.getItemBySlot(slot)

            val protection = EnchantmentUtils.getEnchantmentLevel(stack, Enchantments.PROTECTION)
            if (protection > 0) {
                damageProtection += protection
            }

            val fireProtection = EnchantmentUtils.getEnchantmentLevel(stack, Enchantments.FIRE_PROTECTION)
            if (fireProtection > 0 && source.`is`(DamageTypeTags.IS_FIRE)) {
                damageProtection += 2 * fireProtection
            }

            val blastProtection = EnchantmentUtils.getEnchantmentLevel(stack, Enchantments.BLAST_PROTECTION)
            if (blastProtection > 0 && source.`is`(DamageTypeTags.IS_EXPLOSION)) {
                damageProtection += 2 * blastProtection
            }

            val projectileProtection = EnchantmentUtils.getEnchantmentLevel(stack, Enchantments.PROJECTILE_PROTECTION)
            if (projectileProtection > 0 && source.`is`(DamageTypeTags.IS_PROJECTILE)) {
                damageProtection += 2 * projectileProtection
            }

            val featherFalling = EnchantmentUtils.getEnchantmentLevel(stack, Enchantments.FEATHER_FALLING)
            if (featherFalling > 0 && source.`is`(DamageTypeTags.IS_FALL)) {
                damageProtection += 3 * featherFalling
            }
        }

        return CombatRules.getDamageAfterMagicAbsorb(damage, damageProtection.toFloat())
    }

    private fun resistanceReduction(player: LivingEntity, damage: Float): Float {
        val resistance = player.getEffect(MobEffects.RESISTANCE)
        if (resistance != null) {
            val level = resistance.amplifier + 1
            return max(damage * (1f - level * 0.2f), 0f)
        }

        return max(damage, 0f)
    }

    private fun getExposure(source: Vec3, box: AABB, raycastFactory: RaycastFactory): Float {
        val xDiff = box.maxX - box.minX
        val yDiff = box.maxY - box.minY
        val zDiff = box.maxZ - box.minZ

        var xStep = 1.0 / (xDiff * 2.0 + 1.0)
        var yStep = 1.0 / (yDiff * 2.0 + 1.0)
        var zStep = 1.0 / (zDiff * 2.0 + 1.0)

        if (xStep > 0.0 && yStep > 0.0 && zStep > 0.0) {
            var misses = 0
            var hits = 0

            val xOffset = (1.0 - floor(1.0 / xStep) * xStep) * 0.5
            val zOffset = (1.0 - floor(1.0 / zStep) * zStep) * 0.5

            xStep *= xDiff
            yStep *= yDiff
            zStep *= zDiff

            val startX = box.minX + xOffset
            val startY = box.minY
            val startZ = box.minZ + zOffset
            val endX = box.maxX + xOffset
            val endY = box.maxY
            val endZ = box.maxZ + zOffset

            var x = startX
            while (x <= endX) {
                var y = startY
                while (y <= endY) {
                    var z = startZ
                    while (z <= endZ) {
                        val position = Vec3(x, y, z)
                        if (raycast(ExposureRaycastContext(position, source), raycastFactory) == null) {
                            misses++
                        }
                        hits++
                        z += zStep
                    }
                    y += yStep
                }
                x += xStep
            }

            return misses.toFloat() / hits
        }

        return 0f
    }

    private fun raycast(context: ExposureRaycastContext, raycastFactory: RaycastFactory): BlockHitResult? =
        BlockGetter.traverseBlocks(context.start, context.end, context, raycastFactory) { _: ExposureRaycastContext ->
            uncheckedNull()
        }

    // traverseBlocks 的 Java 泛型未标注可空性，但未命中分支必须返回 null。
    @Suppress("UNCHECKED_CAST")
    private fun <T> uncheckedNull(): T = null as T

    data class ExposureRaycastContext(val start: Vec3, val end: Vec3)

    fun interface RaycastFactory : BiFunction<ExposureRaycastContext, BlockPos, BlockHitResult?> {
        override fun apply(context: ExposureRaycastContext, blockPos: BlockPos): BlockHitResult?
    }
}
