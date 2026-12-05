package com.github.epsilon.modules.impl.player

import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.events.impl.SendPositionEvent
import com.github.epsilon.kernel.gameplay.player.DamageUtils
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.mojang.authlib.GameProfile
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.RemotePlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket
import net.minecraft.network.protocol.game.ClientboundExplodePacket
import net.minecraft.world.InteractionHand
import net.minecraft.world.damagesource.CombatRules
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.Explosion
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.Shapes
import net.minecraft.world.phys.shapes.VoxelShape
import java.util.*
import kotlin.math.acos
import kotlin.math.floor
import kotlin.math.sqrt

object FakePlayer : Module("Fake Player", Category.PLAYER) {
    private val playerName by stringSetting("Name", "BC_zxy")
    private val copyInventory by boolSetting("Copy Inventory", true)
    private val recordButton = buttonSetting("Record / Stop", { recording = !recording }, { !playing })
    private val playButton = buttonSetting("Play / Stop", { playing = !playing }, { !recording })

    private var recording = false
    private var playing = false
    private val frames = ArrayList<Frame>()
    private var playbackIndex = 0
    var fakePlayer: RemotePlayer? = null; private set

    override fun getInfo(): String? = when {
        recording -> recordButton.displayName
        playing -> playButton.displayName
        else -> null
    }

    init {
        onEnable {
            runSafe {
                val fake = RemotePlayer(
                    level,
                    GameProfile(UUID.fromString("66123666-6666-6666-6666-613376666600"), playerName)
                )
                fake.id = -4204204
                fake.copyPosition(player)
                fake.yHeadRot = player.yHeadRot
                fake.yBodyRot = player.yBodyRot
                if (copyInventory) {
                    fake.setItemInHand(InteractionHand.MAIN_HAND, player.mainHandItem.copy())
                    fake.setItemInHand(InteractionHand.OFF_HAND, player.offhandItem.copy())
                    for (slot in armorSlots) fake.setItemSlot(slot, player.getItemBySlot(slot).copy())
                    fake.attributes.assignAllValues(player.attributes)
                }
                level.addEntity(fake)
                fake.addEffect(MobEffectInstance(MobEffects.REGENERATION, 9999, 2))
                fake.addEffect(MobEffectInstance(MobEffects.ABSORPTION, 9999, 4))
                fake.addEffect(MobEffectInstance(MobEffects.RESISTANCE, 9999, 1))
                fakePlayer = fake
            } ?: run {
                toggle()
            }
        }

        onDisable {
            fakePlayer?.let {
                it.setRemoved(Entity.RemovalReason.DISCARDED)
                it.onClientRemoval()
            }
            fakePlayer = null
            frames.clear()
            playbackIndex = 0
            recording = false
            playing = false
        }

        handler<GameLeftEvent> {
            toggle()
        }

        safeEventHandler<SendPositionEvent> {
            val fake = fakePlayer
            if (fake == null || fake.isRemoved) {
                toggle()
            } else if (recording) {
                frames.add(Frame(player.position(), player.yRot, player.xRot))
            } else {
                if (fake.tickCount % 8 == 0) fake.health += 0.5f
                if (fake.position().distanceToSqr(player.position()) > 400.0) {
                    isEnabled = false
                } else {
                    if (playing && frames.isNotEmpty()) {
                        playbackIndex = (playbackIndex + 1) % frames.size
                        val frame = frames[playbackIndex]
                        fake.yRot = frame.yaw
                        fake.xRot = frame.pitch
                        fake.yHeadRot = frame.yaw
                        fake.syncPacketPositionCodec(frame.position.x, frame.position.y, frame.position.z)
                        fake.moveOrInterpolateTo(frame.position, frame.yaw, frame.pitch)
                    } else {
                        playbackIndex = 0
                    }
                    if (!fake.offhandItem.`is`(Items.TOTEM_OF_UNDYING)) {
                        fake.setItemInHand(InteractionHand.OFF_HAND, ItemStack(Items.TOTEM_OF_UNDYING))
                    }
                }
            }
        }

        // TODO: recode
        safeEventHandler<PacketEvent.Receive> { event ->
            val packet = event.packet as? ClientboundExplodePacket ?: return@safeEventHandler

            val fake = fakePlayer
            if (fake != null && !fake.isRemoved && fake.hurtTime == 0) {
                fake.handleDamageEvent(level.damageSources().generic())
                fake.health += fake.absorptionAmount - calculateDamage(
                    level,
                    packet.center(),
                    fake,
                    false
                )
                if (fake.isDeadOrDying) {
                    fake.health = 10f
                    mc.execute { ClientboundEntityEventPacket(fake, 35.toByte()).handle(connection) }
                }
            }
        }
    }

    private fun calculateDamage(level: ClientLevel, center: Vec3, target: Player, bestArmor: Boolean): Float {
        val distance = target.position().distanceTo(center)
        if (level.difficulty.id == 0 || distance > 12.0 || target.isCreative) return 0f
        var amount = DamageUtils.rawDamage(
            distance,
            DamageUtils.exposure(level, center, target, target.boundingBox, emptySet(), null, ignoreWeakBlocks = false)
        ).toFloat()
        amount = when (level.difficulty.id) {
            1 -> minOf(amount / 2f + 1f, amount)
            3 -> amount * 1.5f
            else -> amount
        }
        val source = level.damageSources().explosion(null as Explosion?)
        var reduced = CombatRules.getDamageAfterAbsorb(
            target, amount, source, target.armorValue.toFloat(),
            target.getAttributeValue(Attributes.ARMOR_TOUGHNESS).toFloat()
        )
        target.getEffect(MobEffects.RESISTANCE)?.let {
            reduced = (reduced * (25 - (it.amplifier + 1) * 5) / 25f).coerceAtLeast(0f)
        }
        var protection = 0
        for (slot in armorSlots) {
            val stack = target.getItemBySlot(slot)
            if (bestArmor) {
                if (!stack.isEmpty) protection += 8
            } else for (entry in stack.enchantments.entrySet()) {
                if (entry.key.`is`(Enchantments.PROTECTION)) protection += entry.intValue
                if (entry.key.`is`(Enchantments.BLAST_PROTECTION)) protection += entry.intValue * 2
            }
        }
        return CombatRules.getDamageAfterMagicAbsorb(reduced, protection.toFloat()).coerceAtLeast(0f)
    }

    val armorSlots = listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)

    fun rawDamage(distance: Double, exposure: Double): Double {
        if (distance > 12.0) return 0.0
        val impact = (1.0 - distance / 12.0) * exposure
        return (impact * impact + impact) * 42.0 + 1.0
    }

    fun damage(
        level: ClientLevel,
        center: Vec3,
        target: LivingEntity,
        bounds: AABB = target.boundingBox,
        ignored: Set<BlockPos> = emptySet(),
        solid: BlockPos? = null,
        bestArmor: Boolean = false
    ): Double {
        if (target is Player && (target.isCreative || target.isSpectator)) return 0.0
        val bottom = Vec3((bounds.minX + bounds.maxX) / 2.0, bounds.minY, (bounds.minZ + bounds.maxZ) / 2.0)
        val distance = sqrt(bottom.distanceToSqr(center))
        if (distance > 12.0) return 0.0
        var amount = rawDamage(distance, exposure(level, center, target, bounds, ignored, solid))
        if (target is Player) amount = when (level.difficulty.id) {
            0 -> 0.0
            1 -> minOf(amount / 2.0 + 1.0, amount)
            3 -> amount * 1.5
            else -> amount
        }
        val source = level.damageSources().explosion(null as Explosion?)
        var reduced = CombatRules.getDamageAfterAbsorb(
            target, amount.toFloat(), source,
            target.armorValue.toFloat(),
            target.getAttributeValue(Attributes.ARMOR_TOUGHNESS).toFloat()
        )
        val resistance = target.getEffect(MobEffects.RESISTANCE)
        if (resistance != null || bestArmor) {
            val amplifier = resistance?.amplifier ?: 1
            reduced *= maxOf(0, 25 - (amplifier + 1) * 5) / 25f
        }
        var protection = 0
        for (slot in armorSlots) for (entry in target.getItemBySlot(slot).enchantments.entrySet()) {
            if (entry.key.`is`(Enchantments.PROTECTION)) protection += entry.intValue
            if (entry.key.`is`(Enchantments.BLAST_PROTECTION)) protection += entry.intValue * 2
        }
        if (bestArmor) protection =
            ((1 + armorSlots.count { !target.getItemBySlot(it).isEmpty } - if (!target.getItemBySlot(EquipmentSlot.HEAD).isEmpty) 1 else 0) * 5).coerceAtMost(
                20
            )
        reduced = CombatRules.getDamageAfterMagicAbsorb(reduced, protection.toFloat()).coerceAtLeast(0f)
        val blocking = target.itemBlockingWith?.get(DataComponents.BLOCKS_ATTACKS)
        if (blocking != null) {
            val direction = center.subtract(target.position()).multiply(1.0, 0.0, 1.0).normalize()
            val view = Entity.calculateViewVector(0f, target.yHeadRot)
            val angle = acos(direction.dot(view).coerceIn(-1.0, 1.0))
            reduced -= blocking.resolveBlockedDamage(source, reduced, angle)
        }
        return reduced.coerceAtLeast(0f).toDouble()
    }

    fun exposure(
        level: ClientLevel,
        center: Vec3,
        entity: LivingEntity,
        bb: AABB,
        ignored: Set<BlockPos>,
        solid: BlockPos?,
        ignoreWeakBlocks: Boolean = true
    ): Double {
        val xs = 1.0 / ((bb.maxX - bb.minX) * 2.0 + 1.0)
        val ys = 1.0 / ((bb.maxY - bb.minY) * 2.0 + 1.0)
        val zs = 1.0 / ((bb.maxZ - bb.minZ) * 2.0 + 1.0)
        val ox = (1.0 - floor(1.0 / xs) * xs) / 2.0
        val oz = (1.0 - floor(1.0 / zs) * zs) / 2.0
        var hits = 0;
        var count = 0
        var x = 0.0
        while (x <= 1.0) {
            var y = 0.0
            while (y <= 1.0) {
                var z = 0.0
                while (z <= 1.0) {
                    val from = Vec3(
                        bb.minX + x * (bb.maxX - bb.minX) + ox,
                        bb.minY + y * (bb.maxY - bb.minY), bb.minZ + z * (bb.maxZ - bb.minZ) + oz
                    )
                    val context = object : ClipContext(from, center, Block.COLLIDER, Fluid.NONE, entity) {
                        override fun getBlockShape(state: BlockState, getter: BlockGetter, pos: BlockPos): VoxelShape {
                            if (pos == solid) return Shapes.block()
                            if (pos in ignored || ignoreWeakBlocks && state.block.explosionResistance < 600f) return Shapes.empty()
                            return super.getBlockShape(state, getter, pos)
                        }
                    }
                    if (level.clip(context).type == HitResult.Type.MISS) hits++
                    count++; z += zs
                }
                y += ys
            }
            x += xs
        }
        return if (count == 0) 0.0 else hits.toDouble() / count
    }

    private data class Frame(val position: Vec3, val yaw: Float, val pitch: Float)
}
