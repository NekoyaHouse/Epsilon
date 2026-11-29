package com.github.epsilon.modules.impl.player

import com.github.epsilon.managers.InteractionManager
import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.kernel.gameplay.inventory.InvUtils.findInHotbar
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.time.TimerUtils
import com.github.epsilon.managers.NotificationManager
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.movement.NoSlowdown
import com.github.epsilon.modules.impl.movement.Scaffold
import net.minecraft.core.BlockPos
import net.minecraft.util.Mth
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.item.Items
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.SlabBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.block.state.properties.SlabType
import net.minecraft.world.level.material.FluidState
import net.minecraft.world.level.material.Fluids
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.abs

object AutoMLG : Module("Auto MLG", Category.PLAYER, modulePriority = 1000) {

    private val interactDelay by intSetting("Interact Delay", 60, 0..300, 5)
    private val collectDelayTicks by intSetting("Collect Delay Ticks", 2, 0..10, 1)

    private var mlgCompleted = true
    private val interactTimer = TimerUtils()
    private var quickCollectDelayTicks = 0

    private var shouldInteract = false
    private var pendingSlot = -1

    private var lockedRotation: Rotation? = null
    private var waitingForRotation = false

    private var grimShouldCollect = false
    private var grimCollectRotation: Rotation? = null
    private var grimCollectSlot = -1
    private var grimWaitingCollectRotation = false
    private val swapTimer = TimerUtils()
    private var pendingSwapBack = false
    private var restoreBucketSlot: (() -> Unit)? = null
    private var selectedBucketSlot = -1

    init {
        onEnable {
            resetAll()
        }

        onDisable {
            restoreSlot()
            resetAll()
        }

        // Scaffold detects an emergency earlier in Pre. The landing path needs the use result before movement.
        safeEventHandler<PlayerTickEvent.Pre>(priority = -500) {
            if (it.isCancelled || Scaffold.isEmergencyPlacementActive) return@safeEventHandler

            if ((isFalling() || player.isInWater || player.isInLava) && !mlgCompleted) {
                player.isSprinting = false
                mc.options.keySprint.isDown = false
            }

            if (pendingSwapBack && swapTimer.passedMillise(200L)) {
                restoreSlot()
                pendingSwapBack = false
            }

            if (grimShouldCollect) {
                if (quickCollectDelayTicks > 0) {
                    quickCollectDelayTicks--
                } else if (grimWaitingCollectRotation && grimCollectRotation != null) {
                    val rotation = grimCollectRotation!!
                    RotationManager.setRotations(rotation, 180.0, RotationPriority.High)

                    if (isFacing(rotation, 2.0f, 2.5f)) {
                        if (useBucket(grimCollectSlot)) {
                            pendingSwapBack = true
                            swapTimer.reset()
                            completeMlgCycle()
                        } else {
                            grimWaitingCollectRotation = false
                            grimCollectRotation = null
                            grimCollectSlot = -1
                        }
                    }
                } else {
                    if (findInHotbar(Items.WATER_BUCKET).found()) {
                        restoreSlot()
                        completeMlgCycle()
                        return@safeEventHandler
                    }

                    val bucket = findInHotbar(Items.BUCKET)
                    if (bucket.found()) {
                        val waterPos = grimFindCollectableWater()
                        if (waterPos != null) {
                            val eyesPos = player.eyePosition
                            val hitX = eyesPos.x.coerceIn(waterPos.x.toDouble(), waterPos.x + 1.0)
                            val hitZ = eyesPos.z.coerceIn(waterPos.z.toDouble(), waterPos.z + 1.0)
                            val hitVec = Vec3(hitX, waterPos.y + 0.875, hitZ)
                            val rotation = RotationUtils.calculate(hitVec)
                            RotationManager.setRotations(rotation, 180.0, RotationPriority.High)
                            grimCollectRotation = rotation
                            grimCollectSlot = bucket.slot
                            grimWaitingCollectRotation = true
                        }
                    }
                }
                return@safeEventHandler
            }

            if (waitingForRotation && lockedRotation != null) {
                val locked = lockedRotation!!
                RotationManager.setRotations(locked, 180.0, RotationPriority.High)

                if (!isFacing(locked, 1.6f, 2.0f)) {
                    return@safeEventHandler
                }

                if (shouldInteract && pendingSlot != -1) {
                    val ready = interactTimer.passedMillise(interactDelay.toLong())
                    if (useBucket(pendingSlot, ready)) {
                        interactTimer.reset()
                        quickCollectDelayTicks = collectDelayTicks
                        grimShouldCollect = true
                        resetPending()
                    }
                }
                return@safeEventHandler
            }

            if (isFalling() && !grimShouldCollect) {
                mlgCompleted = false

                val waterBucket = findInHotbar(Items.WATER_BUCKET)

                if (waterBucket.found()) {
                    val bestPos = getBestPos()
                    if (bestPos != null) {
                        if (shouldSkipMlgPlacement(bestPos)) {
                            mlgCompleted = true
                            resetPending()
                            return@safeEventHandler
                        }

                        val dist = player.eyePosition.distanceTo(Vec3.atCenterOf(bestPos).add(0.0, 0.5, 0.0))

                        if (dist < 10) {
                            val targetVec = Vec3(bestPos.x + 0.5, bestPos.y + 1.0, bestPos.z + 0.5)
                            val rotation = RotationUtils.calculate(targetVec)

                            RotationManager.setRotations(rotation, 180.0, RotationPriority.High)

                            if (rotation.pitch > 45) {
                                val eyesPos = player.eyePosition
                                val neighbor = bestPos.below()

                                val hitX = eyesPos.x.coerceIn(neighbor.x.toDouble(), neighbor.x + 1.0)
                                val hitZ = eyesPos.z.coerceIn(neighbor.z.toDouble(), neighbor.z + 1.0)
                                val hitVec = Vec3(hitX, neighbor.y + 1.0, hitZ)

                                if (eyesPos.distanceTo(hitVec) > 4.5) {
                                    return@safeEventHandler
                                }

                                val preciseRotation = RotationUtils.calculate(hitVec)
                                RotationManager.setRotations(preciseRotation, 180.0, RotationPriority.High)

                                val noSlowdown = NoSlowdown
                                if (NoSlowdown.isWorking()) {
                                    NotificationManager.warning(
                                        noSlowdown.translatedName,
                                        EpsilonTranslations.Notifications.NO_SLOWDOWN_DISABLED_WATER.getTranslatedName()
                                    )
                                    noSlowdown.stop()
                                }

                                pendingSlot = waterBucket.slot
                                shouldInteract = true

                                lockedRotation = preciseRotation
                                waitingForRotation = true
                            }
                        }
                    }
                }
            }
        }
    }

    private fun resetAll() {
        mlgCompleted = true
        quickCollectDelayTicks = 0
        interactTimer.reset()
        swapTimer.reset()
        grimShouldCollect = false
        grimCollectRotation = null
        grimCollectSlot = -1
        grimWaitingCollectRotation = false
        pendingSwapBack = false
        resetPending()
    }

    private fun NonNullContext.grimFindCollectableWater(): BlockPos? {
        val eyesPos = player.eyePosition
        val base = BlockPos.containing(player.x, player.y, player.z)
        var bestPos: BlockPos? = null
        var bestDistance = Double.MAX_VALUE

        for (x in -1..1) {
            for (y in -1..1) {
                for (z in -1..1) {
                    val check = base.offset(x, y, z)
                    val fluidState: FluidState = level.getFluidState(check)
                    if (!fluidState.isSourceOfType(Fluids.WATER)) continue

                    val hitX = eyesPos.x.coerceIn(check.x.toDouble(), check.x + 1.0)
                    val hitZ = eyesPos.z.coerceIn(check.z.toDouble(), check.z + 1.0)
                    val targetVec = Vec3(hitX, check.y + 0.875, hitZ)
                    val distance = eyesPos.distanceToSqr(targetVec)

                    if (distance >= bestDistance) continue
                    if (!canSeePosition(eyesPos, targetVec, check)) continue

                    bestDistance = distance
                    bestPos = check
                }
            }
        }

        return bestPos
    }

    private fun NonNullContext.canSeePosition(from: Vec3, to: Vec3, targetBlock: BlockPos): Boolean {
        val clipContext = ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.SOURCE_ONLY, player)
        val result: BlockHitResult = level.clip(clipContext)
        return result.type == HitResult.Type.MISS || result.blockPos == targetBlock
    }

    private fun NonNullContext.shouldSkipMlgPlacement(bestPos: BlockPos): Boolean {
        val landingPos = bestPos.below()
        val landingState: BlockState = level.getBlockState(landingPos)
        if (landingState.isAir) return false
        if (!landingState.hasProperty(BlockStateProperties.WATERLOGGED)) return false

        if (landingState.block is SlabBlock) {
            val slabType: SlabType = landingState.getValue(SlabBlock.TYPE)
            if (slabType == SlabType.BOTTOM) {
                return false
            }
        }

        return true
    }

    private fun completeMlgCycle() {
        mlgCompleted = true
        quickCollectDelayTicks = 0
        grimShouldCollect = false
        grimCollectRotation = null
        grimCollectSlot = -1
        grimWaitingCollectRotation = false
        resetPending()
    }

    private fun NonNullContext.getBestPos(): BlockPos? {
        val velocity = player.deltaMovement
        val predictedPos = Vec3(player.x + velocity.x * 3, player.y, player.z + velocity.z * 3)

        val base = BlockPos.containing(predictedPos.x, player.y - 1, predictedPos.z)
        val direct = BlockPos.containing(player.x, player.y - 1, player.z)

        if (!level.getBlockState(base).isAir) {
            return base.above()
        }
        if (!level.getBlockState(direct).isAir) {
            return direct.above()
        }

        for (i in 0..20) {
            val check = base.below(i)
            if (!level.getBlockState(check).isAir) {
                return check.above()
            }
        }

        for (x in -1..1) {
            for (z in -1..1) {
                if (x == 0 && z == 0) continue
                for (i in 0..20) {
                    val check = base.offset(x, -i, z)
                    if (!level.getBlockState(check).isAir) {
                        return check.above()
                    }
                }
            }
        }

        val fallbackBase = BlockPos.containing(player.x, player.y - 1, player.z)
        for (i in 0..20) {
            val check = fallbackBase.below(i)
            if (!level.getBlockState(check).isAir) {
                return check.above()
            }
        }

        return null
    }

    private fun NonNullContext.isFalling(): Boolean {
        val falling = player.fallDistance > 3.0 && !player.onGround()
        if (player.deltaMovement.y > 0) return false
        return falling
    }

    context(nn: NonNullContext)
    private fun isFacing(target: Rotation, yawTolerance: Float, pitchTolerance: Float): Boolean {
        val current = RotationManager.getRotation()
        val yawDiff = abs(Mth.wrapDegrees(current.yaw - target.yaw))
        val pitchDiff = abs(Mth.wrapDegrees(current.pitch - target.pitch))
        return yawDiff <= yawTolerance && pitchDiff <= pitchTolerance
    }

    private fun useBucket(slot: Int, ready: Boolean = true): Boolean = InteractionManager.executeInteractions {
        if (selectedBucketSlot != slot) {
            restoreSlot()
            restoreBucketSlot = beginSwitch(slot, InteractionManager.SwitchMode.Restore) ?: return@executeInteractions false
            selectedBucketSlot = slot
        } else {
            select(slot)
        }
        if (!ready) return@executeInteractions false
        val hand = if (slot == Inventory.SLOT_OFFHAND) InteractionHand.OFF_HAND else InteractionHand.MAIN_HAND
        val used = use(hand).consumesAction()
        if (used) SwingMode.Both.interactSwing(hand)
        used
    } ?: false

    private fun restoreSlot() {
        restoreBucketSlot?.invoke()
        restoreBucketSlot = null
        selectedBucketSlot = -1
    }

    private fun resetPending() {
        shouldInteract = false
        pendingSlot = -1
        lockedRotation = null
        waitingForRotation = false
    }

}
