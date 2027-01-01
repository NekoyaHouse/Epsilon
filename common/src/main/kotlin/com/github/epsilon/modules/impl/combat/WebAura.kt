package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.managers.TargetManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Items
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.VoxelShape

object WebAura : Module("Web Aura", Category.COMBAT) {

    enum class SwitchMode {
        Normal,
        Silent,
    }

    private val targetRange by doubleSetting("Target Range", 8.0, 1.0..12.0, 1.0)
    private val placeDelay by intSetting("Place Delay", 1, 0..20, 1)
    private val placeOnFace by boolSetting("Place On Face", true)
    private val placeOnFeet by boolSetting("Place On Feet", true)
    private val placeOnDown by boolSetting("Place On Down", false)
    private val offset by doubleSetting("Offset", 0.25, 0.0..0.3, 0.01)
    private val autoSwitch by enumSetting("Switch", SwitchMode.Normal)
    private val swingHand by boolSetting("Swing", true)
    private val rotate by boolSetting("Rotate", true)
    private val rotationSpeed by intSetting("Rotation Speed", 180, 10..180, 10, { rotate })

    private var delayTicks = 0

    init {
        onEnable {
            resetState()
        }

        onDisable {
            resetState()
        }

        safeEventHandler<PlayerTickEvent.Pre> {
            if (delayTicks > 0) {
                delayTicks--
                if (delayTicks > 0) {
                    return@safeEventHandler
                }
            }

            val cobweb = InvUtils.findInHotbar(Items.COBWEB)
            if (!cobweb.found()) {
                return@safeEventHandler
            }

            val targets = TargetManager.acquireTargets(
                range = targetRange,
                player = true,
                mob = false,
                animal = false,
                villager = false,
                ambient = false,
                water = false,
                others = false,
                invisible = true,
                throughWalls = true,
                allowFriends = false,
                maxTargets = Int.MAX_VALUE,
                extraFilter = { !it.isSpectator },
            ).filterIsInstance<Player>()

            val hitResult = findNextPlacement(targets) ?: return@safeEventHandler

            if (rotate) {
                RotationManager.setRotations(
                    RotationUtils.calculate(hitResult.location),
                    rotationSpeed.toDouble(),
                    RotationPriority.Medium,
                )
                if (!isLookingAtBlock(RotationManager.getRotation(), hitResult.blockPos)) {
                    return@safeEventHandler
                }
            }

            val originalSlot = player.inventory.selectedSlot

            if (cobweb.isMainHand() && cobweb.slot != player.inventory.selectedSlot) {
                InvUtils.swap(cobweb.slot, false)
            }

            val hand = cobweb.getHand()
            val actionResult = gameMode.useItemOn(player, hand, hitResult)
            if (actionResult.consumesAction()) {
                SwingMode.of(swingHand).interactSwing(hand)
                delayTicks = placeDelay
            }

            if (autoSwitch == SwitchMode.Silent && player.inventory.selectedSlot != originalSlot) {
                InvUtils.swap(originalSlot, false)
            }
        }
    }

    private fun resetState() {
        delayTicks = 0
    }

    private fun collectTargetPositions(target: Player): Set<BlockPos> {
        val offsets = doubleArrayOf(0.0, offset, -offset)
        val positions = LinkedHashSet<BlockPos>()
        for (dx in offsets) {
            for (dz in offsets) {
                val base = BlockPos.containing(target.x + dx, target.y, target.z + dz)
                if (placeOnDown) {
                    positions.add(base.below())
                }
                if (placeOnFeet) {
                    positions.add(base)
                }
                if (placeOnFace) {
                    positions.add(base.above())
                }
            }
        }
        return positions
    }

    private fun NonNullContext.findNextPlacement(targets: List<Player>): BlockHitResult? {
        for (target in targets) {
            for (pos in collectTargetPositions(target)) {
                if (level.isOutsideBuildHeight(pos) || !level.worldBorder.isWithinBounds(pos)) {
                    continue
                }
                if (!level.getBlockState(pos).canBeReplaced()) {
                    continue
                }
                val hitResult = findPlaceHit(pos)
                if (hitResult != null) {
                    return hitResult
                }
            }
        }
        return null
    }

    private fun NonNullContext.findPlaceHit(pos: BlockPos): BlockHitResult? {
        val eye = player.eyePosition
        val reach = player.blockInteractionRange()
        val reachSq = reach * reach
        var bestSolid: BlockHitResult? = null
        var bestSolidDistSq = Double.MAX_VALUE
        var bestAny: BlockHitResult? = null
        var bestAnyDistSq = Double.MAX_VALUE

        for (side in Direction.entries) {
            val neighbor = pos.relative(side)
            if (level.isOutsideBuildHeight(neighbor) || !level.worldBorder.isWithinBounds(neighbor)) continue

            val state = level.getBlockState(neighbor)
            if (state.isAir || state.canBeReplaced() || !state.fluidState.isEmpty) continue
            if (state.getMenuProvider(level, neighbor) != null) continue

            val shape = state.getShape(level, neighbor)
            if (shape.isEmpty) continue

            val face = side.opposite
            if (!isValidPlaceFace(neighbor, face, shape, eye)) continue

            val hitVec = computeFaceHitVec(neighbor, face, shape)
            val distSq = eye.distanceToSqr(hitVec)
            if (distSq > reachSq) continue

            val hit = BlockHitResult(hitVec, face, neighbor, false)
            if (!state.getCollisionShape(level, neighbor).isEmpty) {
                if (distSq < bestSolidDistSq) {
                    bestSolidDistSq = distSq
                    bestSolid = hit
                }
            } else if (distSq < bestAnyDistSq) {
                bestAnyDistSq = distSq
                bestAny = hit
            }
        }

        return bestSolid ?: bestAny
    }

    private fun isValidPlaceFace(neighbor: BlockPos, face: Direction, shape: VoxelShape, eye: Vec3): Boolean {
        var minX = neighbor.x.toDouble()
        var minY = neighbor.y.toDouble()
        var minZ = neighbor.z.toDouble()
        var maxX = neighbor.x + 1.0
        var maxY = neighbor.y + 1.0
        var maxZ = neighbor.z + 1.0

        for (box in shape.move(neighbor).toAabbs()) {
            minX = maxOf(minX, box.minX)
            minY = maxOf(minY, box.minY)
            minZ = maxOf(minZ, box.minZ)
            maxX = minOf(maxX, box.maxX)
            maxY = minOf(maxY, box.maxY)
            maxZ = minOf(maxZ, box.maxZ)
        }

        if (eye.x in minX..maxX && eye.y in minY..maxY && eye.z in minZ..maxZ) {
            return true
        }

        return when (face) {
            Direction.NORTH -> eye.z <= minZ
            Direction.SOUTH -> eye.z >= maxZ
            Direction.EAST -> eye.x >= maxX
            Direction.WEST -> eye.x <= minX
            Direction.UP -> eye.y >= maxY
            Direction.DOWN -> eye.y <= minY
        }
    }

    private fun computeFaceHitVec(neighbor: BlockPos, face: Direction, shape: VoxelShape): Vec3 {
        val bounds = shape.bounds().move(neighbor)
        val x = when (face) {
            Direction.WEST -> bounds.minX
            Direction.EAST -> bounds.maxX
            else -> (bounds.minX + bounds.maxX) * 0.5
        }.coerceIn(neighbor.x.toDouble(), neighbor.x + 1.0)
        val y = when (face) {
            Direction.DOWN -> bounds.minY
            Direction.UP -> bounds.maxY
            else -> (bounds.minY + bounds.maxY) * 0.5
        }.coerceIn(neighbor.y.toDouble(), neighbor.y + 1.0)
        val z = when (face) {
            Direction.NORTH -> bounds.minZ
            Direction.SOUTH -> bounds.maxZ
            else -> (bounds.minZ + bounds.maxZ) * 0.5
        }.coerceIn(neighbor.z.toDouble(), neighbor.z + 1.0)
        return Vec3(x, y, z)
    }

    private fun NonNullContext.isLookingAtBlock(rotation: Rotation, pos: BlockPos): Boolean {
        val eye = player.eyePosition
        val reach = player.blockInteractionRange()
        val look = Vec3.directionFromRotation(rotation.pitch, rotation.yaw)
        val box = AABB(pos)
        if (box.contains(eye)) return true
        return box.clip(eye, eye.add(look.scale(reach))).isPresent
    }

}
