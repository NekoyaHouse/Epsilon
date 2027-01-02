package com.github.epsilon.debugbridge.recorder

import com.github.epsilon.kernel.gameplay.inventory.EnchantmentUtils
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import it.unimi.dsi.fastutil.objects.Object2IntArrayMap
import it.unimi.dsi.fastutil.objects.Object2IntMaps
import net.minecraft.client.multiplayer.ClientPacketListener
import net.minecraft.client.player.AbstractClientPlayer
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.Holder
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.enchantment.Enchantment
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.phys.HitResult
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * 面向 AI 数据建模与 MCP 状态查询的游戏对象 JSON 序列化器。
 *
 * 完整覆盖玩家运动学、操作状态、物品栏、耐久度、附魔（含附魔书）、药水效果与实体信息。
 */
object GameDataSerializer {

    fun serializeItemStack(stack: ItemStack, slot: Int? = null): JsonObject {
        val obj = JsonObject()
        if (slot != null) {
            obj.addProperty("slot", slot)
        }
        if (stack.isEmpty) {
            obj.addProperty("empty", true)
            obj.addProperty("id", "minecraft:air")
            obj.addProperty("count", 0)
            return obj
        }

        val itemId = BuiltInRegistries.ITEM.getKey(stack.item).toString()
        obj.addProperty("id", itemId)
        obj.addProperty("count", stack.count)
        obj.addProperty("displayName", stack.hoverName.string)
        if (stack.has(DataComponents.CUSTOM_NAME)) {
            stack.get(DataComponents.CUSTOM_NAME)?.let { obj.addProperty("customName", it.string) }
        }

        val maxDamage = stack.maxDamage
        val damage = stack.damageValue
        val damageable = stack.isDamageableItem && maxDamage > 0
        val unbreakable = stack.has(DataComponents.UNBREAKABLE)
        obj.addProperty("damageable", damageable)
        if (damageable) {
            val remaining = (maxDamage - damage).coerceAtLeast(0)
            obj.addProperty("damage", damage)
            obj.addProperty("maxDamage", maxDamage)
            obj.addProperty("remainingDurability", remaining)
            obj.addProperty("durabilityRatio", remaining.toDouble() / maxDamage.toDouble())
        }
        if (unbreakable) {
            obj.addProperty("unbreakable", true)
        }

        val enchantMap = Object2IntArrayMap<Holder<Enchantment>>()
        EnchantmentUtils.getEnchantments(stack, enchantMap)
        if (!enchantMap.isEmpty()) {
            val enchArr = JsonArray()
            for (entry in Object2IntMaps.fastIterable(enchantMap)) {
                enchArr.add(JsonObject().apply {
                    addProperty("id", entry.key.registeredName)
                    addProperty("level", entry.intValue)
                })
            }
            obj.add("enchantments", enchArr)
        }

        if (stack.has(DataComponents.FOOD)) {
            obj.addProperty("isFood", true)
        }

        val potionContents = stack.get(DataComponents.POTION_CONTENTS)
        if (potionContents != null) {
            potionContents.potion().ifPresent { holder ->
                obj.addProperty("potion", holder.registeredName)
            }
            val effectsArr = JsonArray()
            for (effect in potionContents.allEffects) {
                effectsArr.add(JsonObject().apply {
                    addProperty("id", effect.effect.registeredName)
                    addProperty("amplifier", effect.amplifier)
                    addProperty("duration", effect.duration)
                })
            }
            if (!effectsArr.isEmpty) {
                obj.add("potionEffects", effectsArr)
            }
        }

        return obj
    }

    fun serializeEquipment(entity: LivingEntity): JsonObject = JsonObject().apply {
        putEquipmentSlot(this, "mainHand", entity.getItemBySlot(EquipmentSlot.MAINHAND))
        putEquipmentSlot(this, "offHand", entity.getItemBySlot(EquipmentSlot.OFFHAND))
        putEquipmentSlot(this, "head", entity.getItemBySlot(EquipmentSlot.HEAD))
        putEquipmentSlot(this, "chest", entity.getItemBySlot(EquipmentSlot.CHEST))
        putEquipmentSlot(this, "legs", entity.getItemBySlot(EquipmentSlot.LEGS))
        putEquipmentSlot(this, "feet", entity.getItemBySlot(EquipmentSlot.FEET))
    }

    private fun putEquipmentSlot(target: JsonObject, key: String, stack: ItemStack) {
        if (!stack.isEmpty) {
            target.add(key, serializeItemStack(stack))
        }
    }

    fun serializeFullInventory(player: Player): JsonObject = JsonObject().apply {
        val inv = player.inventory
        addProperty("selectedSlot", inv.selectedSlot)
        add("equipment", serializeEquipment(player))

        val itemsArr = JsonArray()
        val nonEquip = inv.nonEquipmentItems
        for (slot in 0 until nonEquip.size) {
            val stack = nonEquip[slot]
            if (!stack.isEmpty) {
                itemsArr.add(serializeItemStack(stack, slot))
            }
        }
        add("items", itemsArr)
    }

    fun serializeEffects(entity: LivingEntity): JsonArray {
        val arr = JsonArray()
        for (effect in entity.activeEffects) {
            arr.add(JsonObject().apply {
                addProperty("id", effect.effect.registeredName)
                addProperty("amplifier", effect.amplifier)
                addProperty("duration", effect.duration)
            })
        }
        return arr
    }

    fun serializeLocalPlayer(
        player: LocalPlayer,
        includeInventory: Boolean = true,
    ): JsonObject = JsonObject().apply {
        val vel = player.deltaMovement
        val dx = player.x - player.xo
        val dy = player.y - player.yo
        val dz = player.z - player.zo

        addProperty("entityId", player.id)
        addProperty("uuid", player.uuid.toString())
        addProperty("name", player.scoreboardName)

        // 位置与运动学
        addProperty("x", player.x)
        addProperty("y", player.y)
        addProperty("z", player.z)
        addProperty("xo", player.xo)
        addProperty("yo", player.yo)
        addProperty("zo", player.zo)
        addProperty("dx", dx)
        addProperty("dy", dy)
        addProperty("dz", dz)
        addProperty("vx", vel.x)
        addProperty("vy", vel.y)
        addProperty("vz", vel.z)
        addProperty("speed", sqrt(dx * dx + dy * dy + dz * dz))
        addProperty("horizontalSpeed", hypot(dx, dz))

        // 朝向
        addProperty("yaw", player.yRot)
        addProperty("pitch", player.xRot)
        addProperty("headYaw", player.yHeadRot)
        addProperty("bodyYaw", player.yBodyRot)

        // 物理与姿态标志
        addProperty("onGround", player.onGround())
        addProperty("horizontalCollision", player.horizontalCollision)
        addProperty("verticalCollision", player.verticalCollision)
        addProperty("fallDistance", player.fallDistance)
        addProperty("pose", player.pose.name)
        addProperty("sprinting", player.isSprinting)
        addProperty("crouching", player.isCrouching)
        addProperty("swimming", player.isSwimming)
        addProperty("fallFlying", player.isFallFlying)
        addProperty("inWater", player.isInWater)
        addProperty("inLava", player.isInLava)
        addProperty("onClimbable", player.onClimbable())

        // 战斗与生命状态
        addProperty("health", player.health)
        addProperty("maxHealth", player.maxHealth)
        addProperty("absorption", player.absorptionAmount)
        addProperty("armor", player.armorValue)
        addProperty("food", player.foodData.foodLevel)
        addProperty("saturation", player.foodData.saturationLevel)
        addProperty("airSupply", player.airSupply)
        addProperty("hurtTime", player.hurtTime)
        addProperty("deathTime", player.deathTime)
        addProperty("attackCooldown", player.getAttackStrengthScale(0f))
        addProperty("swinging", player.swingState.isSwinging)
        addProperty("swingProgress", player.swingState.getAnimation(0f))
        addProperty("isUsingItem", player.isUsingItem)
        if (player.isUsingItem) {
            addProperty("useItemHand", player.usedItemHand.name)
            addProperty("useItemRemainingTicks", player.useItemRemainingTicks)
            add("useItem", serializeItemStack(player.useItem))
        }
        addProperty("isBlocking", player.isBlocking)
        addProperty("creative", player.isCreative)
        addProperty("spectator", player.isSpectator)

        // 本地输入向量与按键状态
        val keyPresses = player.input.keyPresses
        val moveVec = player.input.moveVector
        add("input", JsonObject().apply {
            addProperty("forward", keyPresses.forward())
            addProperty("backward", keyPresses.backward())
            addProperty("left", keyPresses.left())
            addProperty("right", keyPresses.right())
            addProperty("jump", keyPresses.jump())
            addProperty("shift", keyPresses.shift())
            addProperty("sprint", keyPresses.sprint())
            addProperty("moveX", moveVec.x)
            addProperty("moveY", moveVec.y)
        })

        add("effects", serializeEffects(player))
        add("equipment", serializeEquipment(player))
        if (includeInventory) {
            add("inventory", serializeFullInventory(player))
        }
    }

    fun serializeRemotePlayer(
        player: AbstractClientPlayer,
        self: LocalPlayer?,
        connection: ClientPacketListener?,
    ): JsonObject = JsonObject().apply {
        val vel = player.deltaMovement
        val dx = player.x - player.xo
        val dy = player.y - player.yo
        val dz = player.z - player.zo

        addProperty("entityId", player.id)
        addProperty("uuid", player.uuid.toString())
        addProperty("name", player.scoreboardName)

        val playerInfo = connection?.getPlayerInfo(player.uuid)
        if (playerInfo != null) {
            addProperty("ping", playerInfo.latency)
            addProperty("gameMode", playerInfo.gameMode.name)
        }

        // 相对本机玩家的位置与距离（便于建模相对特征）
        if (self != null) {
            val rx = player.x - self.x
            val ry = player.y - self.y
            val rz = player.z - self.z
            addProperty("distance", sqrt(rx * rx + ry * ry + rz * rz))
            addProperty("relX", rx)
            addProperty("relY", ry)
            addProperty("relZ", rz)
        }

        // 移动与运动学
        addProperty("x", player.x)
        addProperty("y", player.y)
        addProperty("z", player.z)
        addProperty("xo", player.xo)
        addProperty("yo", player.yo)
        addProperty("zo", player.zo)
        addProperty("dx", dx)
        addProperty("dy", dy)
        addProperty("dz", dz)
        addProperty("vx", vel.x)
        addProperty("vy", vel.y)
        addProperty("vz", vel.z)
        addProperty("speed", sqrt(dx * dx + dy * dy + dz * dz))
        addProperty("horizontalSpeed", hypot(dx, dz))

        // 朝向
        addProperty("yaw", player.yRot)
        addProperty("pitch", player.xRot)
        addProperty("headYaw", player.yHeadRot)
        addProperty("bodyYaw", player.yBodyRot)

        // 姿态与操作状态
        addProperty("onGround", player.onGround())
        addProperty("fallDistance", player.fallDistance)
        addProperty("pose", player.pose.name)
        addProperty("sprinting", player.isSprinting)
        addProperty("crouching", player.isCrouching)
        addProperty("swimming", player.isSwimming)
        addProperty("fallFlying", player.isFallFlying)
        addProperty("inWater", player.isInWater)
        addProperty("inLava", player.isInLava)
        addProperty("onClimbable", player.onClimbable())

        // 战斗与动作
        addProperty("health", player.health)
        addProperty("maxHealth", player.maxHealth)
        addProperty("absorption", player.absorptionAmount)
        addProperty("armor", player.armorValue)
        addProperty("hurtTime", player.hurtTime)
        addProperty("deathTime", player.deathTime)
        addProperty("swinging", player.swingState.isSwinging)
        addProperty("swingProgress", player.swingState.getAnimation(0f))
        addProperty("isUsingItem", player.isUsingItem)
        if (player.isUsingItem) {
            addProperty("useItemHand", player.usedItemHand.name)
            addProperty("useItemRemainingTicks", player.useItemRemainingTicks)
            add("useItem", serializeItemStack(player.useItem))
        }
        addProperty("isBlocking", player.isBlocking)

        add("effects", serializeEffects(player))
        add("equipment", serializeEquipment(player))
    }

    fun serializeEntity(entity: Entity, self: LocalPlayer?): JsonObject = JsonObject().apply {
        val vel = entity.deltaMovement
        addProperty("entityId", entity.id)
        addProperty("uuid", entity.uuid.toString())
        addProperty("type", BuiltInRegistries.ENTITY_TYPE.getKey(entity.type).toString())
        addProperty("x", entity.x)
        addProperty("y", entity.y)
        addProperty("z", entity.z)
        addProperty("xo", entity.xo)
        addProperty("yo", entity.yo)
        addProperty("zo", entity.zo)
        addProperty("vx", vel.x)
        addProperty("vy", vel.y)
        addProperty("vz", vel.z)
        addProperty("yaw", entity.yRot)
        addProperty("pitch", entity.xRot)
        addProperty("onGround", entity.onGround())
        if (self != null) {
            addProperty("distance", entity.distanceTo(self).toDouble())
        }
        if (entity is LivingEntity) {
            addProperty("health", entity.health)
            addProperty("maxHealth", entity.maxHealth)
            addProperty("hurtTime", entity.hurtTime)
        }
        if (entity is Projectile) {
            entity.owner?.let { owner ->
                addProperty("ownerId", owner.id)
                addProperty("ownerUuid", owner.uuid.toString())
            }
        }
        if (entity is ItemEntity) {
            add("item", serializeItemStack(entity.item))
        }
    }

    fun serializeHitResult(hit: HitResult): JsonObject = JsonObject().apply {
        addProperty("type", hit.type.name)
        val loc = hit.location
        addProperty("hitX", loc.x)
        addProperty("hitY", loc.y)
        addProperty("hitZ", loc.z)
        when (hit) {
            is BlockHitResult -> {
                addProperty("blockX", hit.blockPos.x)
                addProperty("blockY", hit.blockPos.y)
                addProperty("blockZ", hit.blockPos.z)
                addProperty("direction", hit.direction.name)
                addProperty("inside", hit.isInside)
            }

            is EntityHitResult -> {
                val e = hit.entity
                addProperty("entityId", e.id)
                addProperty("entityType", BuiltInRegistries.ENTITY_TYPE.getKey(e.type).toString())
                addProperty("entityName", e.scoreboardName)
            }
        }
    }

}
