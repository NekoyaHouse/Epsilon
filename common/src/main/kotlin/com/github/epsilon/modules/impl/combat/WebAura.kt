package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.managers.TargetManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.util.Mth
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.Items
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.abs

object WebAura : Module("Web Aura", Category.COMBAT) {
    private enum class SwitchMode {
        Normal,
        Silent
    }

    private val targetRange by doubleSetting("Target Range", 5.0, 0.0..6.0, 0.1)
    private val placeDelay by intSetting("Place Delay", 2, 0..20, 1)
    private val placeOnFace by boolSetting("Place On Face", false)
    private val placeOnFeet by boolSetting("Place On Feet", true)
    private val placeOnDown by boolSetting("Place On Down", true)
    private val offset by intSetting("Offset", 2, 0..8, 1)
    private val selfSafety by boolSetting("Self Safety", false)
    private val ignoreNakeds by boolSetting("Ignore Nakeds", false)
    private val onlyFish by boolSetting("Only Fish", false)
    private val switchMode by enumSetting("Switch", SwitchMode.Silent)
    private val swing by boolSetting("Swing", true)
    private val rotate by boolSetting("Rotate", true)
    private val rotationSpeed by intSetting("Rotation Speed", 180, 10..180, 10, { rotate })
    private val rotationBackSpeed by intSetting("Rotation Back Speed", 180, 10..180, 10, { rotate })

    private const val PLACE_RANGE = 4.5

    private val armorSlots = listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)

    private var delay = 0
    private var rotating = false

    init {
        onEnable {
            delay = 0
            rotating = false
        }

        safeEventHandler<PlayerTickEvent.Pre> {
            if (delay > 0) delay--

            val web = InvUtils.findInHotbar(Items.COBWEB)
            val hit = if (web.found()) findPlacement() else null
            if (hit == null) {
                rotateBack()
                return@safeEventHandler
            }

            if (rotate) {
                val wanted = RotationUtils.calculate(hit.location)
                RotationManager.setRotations(wanted, rotationSpeed.toDouble())
                rotating = true

                val current = RotationManager.getRotation()
                if (abs(Mth.wrapDegrees(current.yaw - wanted.yaw)) > 5f || abs(current.pitch - wanted.pitch) > 5f) {
                    return@safeEventHandler
                }
            }

            if (delay > 0) return@safeEventHandler

            val previous = player.inventory.selectedSlot
            InvUtils.swap(web.slot, false)

            val hand = web.getHand()
            if (gameMode.useItemOn(player, hand, hit).consumesAction()) {
                SwingMode.of(swing).interactSwing(hand)
                delay = placeDelay
            }

            if (switchMode == SwitchMode.Silent) InvUtils.swap(previous, false)
        }
    }

    private fun NonNullContext.rotateBack() {
        if (!rotating) return
        rotating = false
        RotationManager.setRotations(Rotation(player.yRot, player.xRot), rotationBackSpeed.toDouble())
    }

    private fun NonNullContext.findPlacement(): BlockHitResult? {
        val target = TargetManager.acquirePrimary(range = targetRange, throughWalls = true) {
            (!ignoreNakeds || hasArmor(it)) && (!onlyFish || it.isSwimming)
        } ?: return null

        val x = target.x + (target.x - target.xo) * offset
        val z = target.z + (target.z - target.zo) * offset
        val feet = BlockPos.containing(x, target.y, z)

        val positions = buildList {
            if (placeOnFeet) add(feet)
            if (placeOnDown) add(feet.below())
            if (placeOnFace) add(feet.above())
        }

        return positions
            .filter { !selfSafety || !touchesSelf(it) }
            .firstNotNullOfOrNull { findHit(it) }
    }

    private fun hasArmor(entity: LivingEntity): Boolean =
        armorSlots.any { !entity.getItemBySlot(it).isEmpty }

    private fun NonNullContext.touchesSelf(pos: BlockPos): Boolean {
        val web = AABB(pos)
        val dx = player.x - player.xo
        val dy = player.y - player.yo
        val dz = player.z - player.zo
        return (0..offset).any { player.boundingBox.move(dx * it, dy * it, dz * it).intersects(web) }
    }

    private fun NonNullContext.findHit(pos: BlockPos): BlockHitResult? {
        val state = level.getBlockState(pos)
        if (!state.canBeReplaced() || !state.fluidState.isEmpty) return null

        val eyes = player.eyePosition
        return Direction.entries.mapNotNull { direction ->
            val neighbor = pos.relative(direction)
            val support = level.getBlockState(neighbor)
            if (support.canBeReplaced() || support.getMenuProvider(level, neighbor) != null) return@mapNotNull null

            val face = direction.opposite
            if (!RotationUtils.isGrimDirection(neighbor, face)) return@mapNotNull null

            val point = Vec3.atCenterOf(neighbor).relative(face, 0.5)
            if (eyes.distanceTo(point) > PLACE_RANGE) return@mapNotNull null
            BlockHitResult(point, face, neighbor, false)
        }.minByOrNull { eyes.distanceToSqr(it.location) }
    }
}
