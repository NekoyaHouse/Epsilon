package com.github.epsilon.modules.impl.player

import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.kernel.gameplay.inventory.FindItemResult
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.time.TickTimer
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.group
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.tags.BlockTags
import net.minecraft.tags.FluidTags
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.Item
import net.minecraft.world.item.Items
import net.minecraft.world.level.ClipBlockStateContext
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.*
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.ceil

object AutoFarm : Module("Auto Farm", Category.PLAYER) {

    enum class Mode {
        Crosshair,
        Sphere,
    }

    enum class SwapMode {
        None,
        Normal,
        Silent,
    }

    internal data class CropFilter(
        val wheat: Boolean = true,
        val carrots: Boolean = true,
        val potatoes: Boolean = true,
        val beetroots: Boolean = false,
        val melons: Boolean = false,
        val pumpkins: Boolean = false,
        val sugarCane: Boolean = false,
        val netherWart: Boolean = false,
        val mushrooms: Boolean = false,
        val trees: Boolean = false,
        val moss: Boolean = false,
    )

    private val sgGeneral = settingGroup("General")
    private val sgCrops = settingGroup("Crops")

    private val mode by enumSetting("Mode", Mode.Crosshair).group(sgGeneral)
    private val swap by enumSetting("Swap", SwapMode.Normal).group(sgGeneral)
    private val range by doubleSetting("Range", 4.0, 1.0..6.0, 0.1, { mode == Mode.Sphere }).group(sgGeneral)
    private val frequency by intSetting("Frequency", 1, 1..8, 1).group(sgGeneral)
    private val place by boolSetting("Place", false).group(sgGeneral)
    private val rotate by boolSetting("Rotate", false).group(sgGeneral)
    private val fertilize by boolSetting("Fertilize", false).group(sgGeneral)
    private val remove by boolSetting("Remove", false).group(sgGeneral)
    private val removeDelay by doubleSetting("Remove Delay", 0.5, 0.0..5.0, 0.1, { remove }).group(sgGeneral)
    private val onlyGrown by boolSetting("Only Grown", true, { remove }).group(sgGeneral)

    private val wheat by boolSetting("Wheat", true).group(sgCrops)
    private val carrots by boolSetting("Carrots", true).group(sgCrops)
    private val potatoes by boolSetting("Potatoes", true).group(sgCrops)
    private val beetroots by boolSetting("Beetroots", false).group(sgCrops)
    private val melons by boolSetting("Melons", false).group(sgCrops)
    private val pumpkins by boolSetting("Pumpkins", false).group(sgCrops)
    private val sugarCane by boolSetting("Sugar Cane", false).group(sgCrops)
    private val netherWart by boolSetting("Nether Wart", false).group(sgCrops)
    private val mushrooms by boolSetting("Mushrooms", false).group(sgCrops)
    private val trees by boolSetting("Trees", false).group(sgCrops)
    private val moss by boolSetting("Moss", false).group(sgCrops)

    private val harvestTimer = TickTimer()
    private var actionsThisTick = 0

    init {
        onEnable {
            actionsThisTick = 0
        }

        onDisable {
            actionsThisTick = 0
        }

        safeEventHandler<PlayerTickEvent.Pre> {
            if (player.isSpectator || !player.isAlive || mc.gui.screen() != null) {
                return@safeEventHandler
            }

            runFarmTick()
        }
    }

    private fun currentCropFilter(): CropFilter = CropFilter(
        wheat = wheat,
        carrots = carrots,
        potatoes = potatoes,
        beetroots = beetroots,
        melons = melons,
        pumpkins = pumpkins,
        sugarCane = sugarCane,
        netherWart = netherWart,
        mushrooms = mushrooms,
        trees = trees,
        moss = moss,
    )

    private fun NonNullContext.runFarmTick() {
        val originalSlot = player.inventory.selectedSlot
        var swappedHotbar = false
        actionsThisTick = 0

        val filter = currentCropFilter()
        val isNether = level.dimension() == Level.NETHER

        try {
            for (position in collectTargets()) {
                if (actionsThisTick >= frequency) {
                    break
                }

                val harvestFace = findHarvestFace(position)
                processFarmPosition(position, harvestFace, isNether, filter)
                if (player.inventory.selectedSlot != originalSlot) {
                    swappedHotbar = true
                }
            }
        } finally {
            actionsThisTick = 0
            if (swappedHotbar && swap == SwapMode.Silent && player.inventory.selectedSlot != originalSlot) {
                InvUtils.swap(originalSlot, false)
            }
        }
    }

    private fun NonNullContext.collectTargets(): List<BlockPos> {
        return when (mode) {
            Mode.Crosshair -> {
                val hit = mc.hitResult as? BlockHitResult
                if (hit == null || hit.type != HitResult.Type.BLOCK) {
                    emptyList()
                } else {
                    listOf(hit.blockPos)
                }
            }

            Mode.Sphere -> collectSpherePositions(BlockPos.containing(player.position()), range) { pos ->
                !level.getBlockState(pos).isAir
            }
        }
    }

    private fun NonNullContext.processFarmPosition(
        position: BlockPos,
        harvestFace: Direction,
        isNether: Boolean,
        filter: CropFilter,
    ) {
        val state = level.getBlockState(position)
        val isSugarCane = state.`is`(Blocks.SUGAR_CANE)

        val plantingResult = InvUtils.findInHotbar { stack ->
            !stack.isEmpty &&
                    isEnabledPlantingItem(stack.item, isNether, filter) &&
                    canPlantAt(position, state, stack.item)
        }
        val canUsePlantingItem = plantingResult.found() && (
                swap != SwapMode.None ||
                        plantingResult.isOffhand() ||
                        plantingResult.slot == player.inventory.selectedSlot
                )

        if (place && canUsePlantingItem) {
            plantAt(position, plantingResult)
            return
        }

        val blockItem = state.block.asItem()
        if (!isEnabledPlantingItem(blockItem, isNether, filter)) {
            return
        }

        val readyToHarvest = isReadyToHarvest(
            state = state,
            aboveIsAir = level.getBlockState(position.above()).isAir,
            belowIsSugarCane = level.getBlockState(position.below()).`is`(Blocks.SUGAR_CANE),
        )
        val boneMealHand = findItemHand(Items.BONE_MEAL)
        if (fertilize && !readyToHarvest && boneMealHand != null && !isSugarCane) {
            fertilizeAt(position, boneMealHand)
        } else {
            harvestAt(position, harvestFace, readyToHarvest)
        }
    }

    private fun NonNullContext.findHarvestFace(position: BlockPos): Direction {
        val clipContext = ClipBlockStateContext(player.eyePosition, Vec3.atCenterOf(position)) { true }
        val hitFace = level.isBlockInLine(clipContext).direction
        if (RotationUtils.isGrimDirection(position, hitFace)) {
            return hitFace
        }
        return RotationUtils.getDirection(position)
    }

    private fun NonNullContext.findItemHand(item: Item): InteractionHand? {
        if (player.mainHandItem.`is`(item)) {
            return InteractionHand.MAIN_HAND
        }
        return if (player.offhandItem.`is`(item)) InteractionHand.OFF_HAND else null
    }

    private fun NonNullContext.canPlantAt(position: BlockPos, state: BlockState, item: Item): Boolean {
        var needsFarmland = item == Items.MELON_SEEDS || item == Items.PUMPKIN_SEEDS

        if (item is BlockItem) {
            val block = item.block

            if (isTreePlant(block)) {
                val supportsTree = if (block is AzaleaBlock) {
                    state.`is`(BlockTags.SUPPORTS_AZALEA) || state.`is`(BlockTags.DIRT)
                } else {
                    state.`is`(BlockTags.DIRT)
                }
                if (!supportsTree) {
                    return false
                }
                val abovePos = position.above()
                if (AABB(abovePos).intersects(player.boundingBox)) {
                    return false
                }
                return level.getBlockState(abovePos).isAir
            }

            if (block is NetherWartBlock) {
                return (state.`is`(Blocks.SOUL_SAND) || state.`is`(BlockTags.SUPPORTS_NETHER_WART)) &&
                        level.getBlockState(position.above()).isAir
            }

            if (block is CropBlock) {
                needsFarmland = true
            }

            if (block is SugarCaneBlock) {
                if (!level.getBlockState(position.above()).isAir) {
                    return false
                }
                val supportsCane = state.`is`(BlockTags.SUPPORTS_SUGAR_CANE) ||
                        state.`is`(BlockTags.DIRT) ||
                        state.`is`(BlockTags.SAND)
                if (!supportsCane) {
                    return false
                }
                for (direction in Direction.Plane.HORIZONTAL) {
                    val neighborPos = position.relative(direction)
                    val neighborFluid = level.getFluidState(neighborPos)
                    val neighborState = level.getBlockState(neighborPos)
                    if (neighborFluid.`is`(FluidTags.SUPPORTS_SUGAR_CANE_ADJACENTLY) ||
                        neighborState.`is`(Blocks.FROSTED_ICE) ||
                        neighborState.`is`(BlockTags.SUPPORTS_SUGAR_CANE_ADJACENTLY)
                    ) {
                        return true
                    }
                }
                return false
            }
        }

        if (!needsFarmland) {
            return false
        }

        return (state.`is`(Blocks.FARMLAND) || state.`is`(BlockTags.SUPPORTS_CROPS)) &&
                level.getBlockState(position.above()).isAir
    }

    private fun NonNullContext.plantAt(position: BlockPos, plantingResult: FindItemResult) {
        if (plantingResult.isMainHand() && plantingResult.slot != player.inventory.selectedSlot) {
            InvUtils.swap(plantingResult.slot, false)
        }

        val targetCenter = Vec3.atCenterOf(position)
        if (rotate) {
            RotationManager.setRotations(
                RotationUtils.calculate(targetCenter),
                180.0,
                RotationPriority.Lowest,
            )
        }

        val hand = plantingResult.getHand()
        val hitResult = BlockHitResult(targetCenter, Direction.UP, position, false)
        gameMode.useItemOn(player, hand, hitResult)
        SwingMode.Both.interactSwing(hand)
        actionsThisTick++
    }

    private fun NonNullContext.fertilizeAt(position: BlockPos, hand: InteractionHand) {
        val targetBottomCenter = Vec3.atBottomCenterOf(position)
        if (rotate) {
            RotationManager.setRotations(
                RotationUtils.calculate(targetBottomCenter),
                180.0,
                RotationPriority.Lowest,
            )
        }

        val hitResult = BlockHitResult(targetBottomCenter, Direction.UP, position, false)
        gameMode.useItemOn(player, hand, hitResult)
        SwingMode.Both.interactSwing(hand)
        actionsThisTick++
    }

    private fun NonNullContext.harvestAt(position: BlockPos, face: Direction, readyToHarvest: Boolean) {
        val block = level.getBlockState(position).block
        if (isHarvestProtectedBlock(block)) {
            return
        }
        if (!remove) {
            return
        }
        val delayMs = (removeDelay * 1000.0).toLong()
        if (!harvestTimer.tick(delayMs)) {
            return
        }
        if (!readyToHarvest && onlyGrown) {
            return
        }

        if (rotate) {
            RotationManager.setRotations(
                RotationUtils.calculate(Vec3.atCenterOf(position)),
                180.0,
                RotationPriority.Lowest,
            )
        }

        gameMode.continueDestroyBlock(position, face)
        SwingMode.Both.attackSwing(InteractionHand.MAIN_HAND)
        actionsThisTick++
        harvestTimer.reset()
    }

    internal fun collectSpherePositions(
        center: BlockPos,
        radius: Double,
        predicate: (BlockPos) -> Boolean = { true },
    ): List<BlockPos> {
        val extent = ceil(radius).toInt()
        val results = ArrayList<BlockPos>()
        for (dx in -extent..extent) {
            for (dy in -extent..extent) {
                for (dz in -extent..extent) {
                    val pos = center.offset(dx, dy, dz)
                    if (center.closerThan(pos, radius) && predicate(pos)) {
                        results.add(pos)
                    }
                }
            }
        }
        return results
    }

    internal fun isEnabledPlantingItem(item: Item, isNether: Boolean, filter: CropFilter): Boolean {
        if (item == Items.MOSS_BLOCK) {
            return filter.moss
        }

        if (item is BlockItem) {
            val block = item.block
            if (isTreePlant(block)) {
                return filter.trees
            }
            if (block == Blocks.MELON || isMelonStem(block)) {
                return filter.melons
            }
            if (block == Blocks.PUMPKIN || isPumpkinStem(block)) {
                return filter.pumpkins
            }
        }

        if (item == Items.WHEAT_SEEDS && filter.wheat) return true
        if (item == Items.CARROT && filter.carrots) return true
        if (item == Items.POTATO && filter.potatoes) return true
        if (item == Items.BEETROOT_SEEDS && filter.beetroots) return true
        if (item == Items.SUGAR_CANE && filter.sugarCane) return true
        if (item == Items.NETHER_WART && filter.netherWart) return true
        if (item == Items.MELON_SEEDS && filter.melons) return true
        if (item == Items.PUMPKIN_SEEDS && filter.pumpkins) return true

        return isSupportedMushroom(item, isNether) && filter.mushrooms
    }

    internal fun isReadyToHarvest(
        state: BlockState,
        aboveIsAir: Boolean,
        belowIsSugarCane: Boolean,
    ): Boolean {
        val block = state.block
        return when {
            block == Blocks.MOSS_BLOCK -> !aboveIsAir
            isTreePlant(block) -> false
            block is CropBlock -> block.isMaxAge(state)
            block is NetherWartBlock -> state.getValue(NetherWartBlock.AGE) == NetherWartBlock.MAX_AGE
            block is SugarCaneBlock -> belowIsSugarCane
            block == Blocks.PUMPKIN || block == Blocks.MELON -> true
            block is StemBlock -> state.getValue(StemBlock.AGE) == StemBlock.MAX_AGE
            block is AttachedStemBlock -> true
            else -> false
        }
    }

    internal fun isHarvestProtectedBlock(block: Block): Boolean {
        return isTreePlant(block) ||
                block is BonemealableFeaturePlacerBlock ||
                block == Blocks.PUMPKIN_STEM ||
                block == Blocks.MELON_STEM ||
                block is AttachedStemBlock
    }

    internal fun isTreePlant(block: Block): Boolean {
        return block is SaplingBlock || block is AzaleaBlock
    }

    internal fun isMelonStem(block: Block): Boolean {
        return block == Blocks.MELON_STEM || block == Blocks.ATTACHED_MELON_STEM
    }

    internal fun isPumpkinStem(block: Block): Boolean {
        return block == Blocks.PUMPKIN_STEM || block == Blocks.ATTACHED_PUMPKIN_STEM
    }

    internal fun isSupportedMushroom(item: Item, isNether: Boolean): Boolean {
        if (item == Items.RED_MUSHROOM || item == Items.BROWN_MUSHROOM) {
            return !isNether
        }
        return item == Items.CRIMSON_FUNGUS || item == Items.WARPED_FUNGUS
    }

}
