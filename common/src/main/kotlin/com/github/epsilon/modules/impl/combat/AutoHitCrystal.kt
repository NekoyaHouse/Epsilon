package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.events.impl.SendPositionEvent
import com.github.epsilon.kernel.gameplay.inventory.FindItemResult
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.math.MathUtils
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.managers.target.TargetManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.tags.ItemTags
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.SnowLayerBlock
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.phys.Vec3

object AutoHitCrystal : Module("Auto Hit Crystal", Category.COMBAT) {

    private enum class CrystalMode {
        None,
        SingleTap,
        DoubleTap,
        Infinite,
    }

    private val valuableLoot: Set<Item> = setOf(
        Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS,
        Items.NETHERITE_HELMET, Items.NETHERITE_CHESTPLATE, Items.NETHERITE_LEGGINGS, Items.NETHERITE_BOOTS,
        Items.DIAMOND_PICKAXE, Items.NETHERITE_PICKAXE,
        Items.DIAMOND_SWORD, Items.NETHERITE_SWORD,
        Items.DIAMOND_AXE, Items.NETHERITE_AXE,
        Items.TOTEM_OF_UNDYING, Items.GOLDEN_APPLE, Items.ENCHANTED_GOLDEN_APPLE,
        Items.ENDER_PEARL, Items.EXPERIENCE_BOTTLE, Items.END_CRYSTAL,
        Items.RESPAWN_ANCHOR, Items.GLOWSTONE,
    )

    private const val MAX_TARGET_RANGE = 10.0
    private const val MAX_CRYSTAL_WAIT_TICKS = 10
    private const val LOOT_CHECK_RANGE_SQ = 15.0 * 15.0

    private val stopInAir by boolSetting("Stop In Air", false)
    private val swordOnly by boolSetting("Sword Only", false)
    private val pauseOnKill by boolSetting("Pause On Kill", false)
    private val minPlaceDelay by doubleSetting("Min Place Delay", 0.0, 0.0..200.0, 1.0)
    private val maxPlaceDelay by doubleSetting("Max Place Delay", 0.0, 0.0..200.0, 1.0)
    private val perfectTiming by boolSetting("Perfect Timing", false)
    private val crystalModeSetting = enumSetting("Crystal", CrystalMode.SingleTap)
    private val crystalMode by crystalModeSetting
    private val minCrystalDelay by doubleSetting(
        "Min Crystal Delay",
        50.0,
        0.0..200.0,
        1.0,
        { crystalMode == CrystalMode.DoubleTap || crystalMode == CrystalMode.Infinite },
    )
    private val maxCrystalDelay by doubleSetting(
        "Max Crystal Delay",
        150.0,
        0.0..200.0,
        1.0,
        { crystalMode == CrystalMode.DoubleTap || crystalMode == CrystalMode.Infinite },
    )

    private var stage = 0
    private var lastPlace = 0L
    private var lastTap = 0L
    private var delayRoll = 0.0
    private var crystalDelayRoll = 0.0
    private var taps = 0
    private var waitTicks = 0

    private var baseCell: BlockPos? = null
    private var targetCell: BlockPos? = null

    private var pendingHit: BlockHitResult? = null
    private var pendingBreak: EndCrystal? = null
    private var pendingItem: Item? = null
    private var pendingStage = 0

    override fun getInfo(): String = crystalModeSetting.translatedValue

    init {
        onEnable {
            resetCycle()
            rollDelays()
            val now = System.currentTimeMillis()
            lastPlace = now
            lastTap = now
        }

        onDisable {
            resetCycle()
        }

        safeEventHandler<ClientTickEvent.Post> {
            if (mc.gui.screen() != null || !mc.isWindowActive) return@safeEventHandler
            if (pendingHit != null || pendingBreak != null) return@safeEventHandler

            if (stopInAir && !player.onGround()) return@safeEventHandler
            if (player.isUsingItem) return@safeEventHandler
            if (player.mainHandItem.`is`(Items.NETHERITE_SPEAR)) return@safeEventHandler
            if (stage == 0 && swordOnly && !player.mainHandItem.`is`(ItemTags.SWORDS)) return@safeEventHandler

            val enemy = findEnemy()

            when (stage) {
                0 -> acquire(enemy)
                1 -> placeObsidian()
                2 -> awaitObsidian()
                3 -> placeCrystal()
                4 -> awaitCrystal(enemy)
                5 -> rearm()
                else -> resetCycle()
            }
        }

        safeEventHandler<PlayerTickEvent.Pre>(EventPriority.HIGH) {
            val point = pendingAimPoint() ?: return@safeEventHandler
            val rotation = RotationUtils.calculate(point)
            RotationManager.setRotations(rotation, 360.0, RotationPriority.Highest)
        }

        safeEventHandler<SendPositionEvent>(EventPriority.LOWEST - 1) { event ->
            if (pendingHit == null && pendingBreak == null) return@safeEventHandler

            val hit = pendingHit
            if (hit != null) {
                val item = pendingItem
                val next = pendingStage
                pendingHit = null
                pendingItem = null

                if (item == null || !place(item, hit)) {
                    resetCycle()
                    return@safeEventHandler
                }

                stage = next
                lastPlace = System.currentTimeMillis()
                rollDelays()
                return@safeEventHandler
            }

            val crystal = pendingBreak ?: return@safeEventHandler
            pendingBreak = null

            if (crystal.isRemoved || !crystal.isAlive) {
                stage = 3
                return@safeEventHandler
            }

            attack(crystal)
            taps++
            lastTap = System.currentTimeMillis()
            rollDelays()

            if (crystalMode == CrystalMode.Infinite) {
                stage = 5
            } else if (crystalMode == CrystalMode.DoubleTap && taps < 2) {
                stage = 5
            } else {
                toggle()
            }
        }
    }

    private fun NonNullContext.acquire(enemy: Player?) {
        val hit = mc.hitResult

        if (hit is EntityHitResult && hit.entity is EndCrystal) {
            val crystal = hit.entity as EndCrystal
            if (crystalMode == CrystalMode.None) return
            if (pauseOnKill && isLootNearby(crystal.blockPosition())) return
            if (perfectTiming && enemy != null && enemy.hurtTime != 0) return

            pendingBreak = crystal
            return
        }

        if (hit is BlockHitResult && isClickableHit(hit)) {
            if (level.getBlockState(hit.blockPos).`is`(Blocks.OBSIDIAN)) {
                baseCell = hit.blockPos.immutable()
                taps = 0
                stage = 3
                return
            }

            val cell = hit.blockPos.relative(hit.direction)
            if (isCellFree(cell) && buildPlacementHit(cell) != null) {
                targetCell = cell.immutable()
                stage = 1
                return
            }
        }

        if (enemy == null) return

        val cell = findCellNear(enemy) ?: return
        targetCell = cell
        stage = 1
    }

    private fun NonNullContext.placeObsidian() {
        if (!placeDelayElapsed()) return

        val cell = targetCell
        if (cell == null) {
            resetCycle()
            return
        }

        val hit = buildPlacementHit(cell)
        if (hit == null) {
            resetCycle()
            return
        }

        pendingHit = hit
        pendingItem = Items.OBSIDIAN
        pendingStage = 2
    }

    private fun NonNullContext.awaitObsidian() {
        val cell = targetCell
        if (cell == null) {
            resetCycle()
            return
        }

        if (level.getBlockState(cell).`is`(Blocks.OBSIDIAN)) {
            baseCell = cell
            targetCell = null
            taps = 0
            stage = 3
            return
        }

        stage = 1
    }

    private fun NonNullContext.placeCrystal() {
        if (crystalMode == CrystalMode.None) {
            toggle()
            return
        }

        val base = baseCell
        if (base == null || !level.getBlockState(base).`is`(Blocks.OBSIDIAN)) {
            resetCycle()
            return
        }

        if (!placeDelayElapsed()) return
        if (!isCrystalCellFree(base.above())) return

        pendingHit = BlockHitResult(
            Vec3.atCenterOf(base).add(0.0, 0.5, 0.0),
            Direction.UP,
            base,
            false,
        )
        pendingItem = Items.END_CRYSTAL
        pendingStage = 4
    }

    private fun NonNullContext.awaitCrystal(enemy: Player?) {
        if (perfectTiming && enemy != null && enemy.hurtTime != 0) return

        val crystal = crystalAboveBase()
        if (crystal == null) {
            // 放置包尚未回包生成水晶
            if (++waitTicks > MAX_CRYSTAL_WAIT_TICKS) resetCycle()
            return
        }

        waitTicks = 0

        if (pauseOnKill && isLootNearby(crystal.blockPosition())) return

        pendingBreak = crystal
    }

    private fun rearm() {
        if (!crystalDelayElapsed()) return
        stage = 3
    }

    private fun NonNullContext.place(item: Item, hit: BlockHitResult): Boolean {
        val result = findInHotbarNoOffhand(item)
        if (!result.found()) return false

        if (result.slot != player.inventory.selectedSlot) {
            InvUtils.swap(result.slot, false)
        }

        interactBlock(hit)
        return true
    }

    private fun NonNullContext.findInHotbarNoOffhand(item: Item): FindItemResult {
        if (player.mainHandItem.`is`(item)) {
            val stack = player.mainHandItem
            return FindItemResult(player.inventory.selectedSlot, stack.count, stack.maxStackSize)
        }
        return InvUtils.find({ it.`is`(item) }, 0, 8)
    }

    private fun NonNullContext.interactBlock(hit: BlockHitResult) {
        val wasSneaking = player.isShiftKeyDown
        player.isShiftKeyDown = false
        try {
            val result = gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit)
            if (result.consumesAction()) {
                SwingMode.Both.interactSwing(InteractionHand.MAIN_HAND)
            }
        } finally {
            player.isShiftKeyDown = wasSneaking
        }
    }

    private fun resetCycle() {
        stage = 0
        taps = 0
        waitTicks = 0
        baseCell = null
        targetCell = null
        pendingHit = null
        pendingItem = null
        pendingBreak = null
    }

    private fun pendingAimPoint(): Vec3? {
        val crystal = pendingBreak
        if (crystal != null) {
            if (crystal.isRemoved || !crystal.isAlive) return null
            return Vec3(crystal.x, crystal.y + 0.45, crystal.z)
        }
        return pendingHit?.location
    }

    private fun NonNullContext.findEnemy(): Player? {
        val maxRangeSq = MAX_TARGET_RANGE * MAX_TARGET_RANGE
        return level.players().asSequence()
            .filter { enemy ->
                enemy !== player &&
                    enemy !== cameraEntity &&
                    enemy.isAlive &&
                    !enemy.isDeadOrDying &&
                    enemy.health > 0f &&
                    !FriendManager.isFriend(enemy) &&
                    !TargetManager.isSameTeam(enemy) &&
                    player.distanceToSqr(enemy) <= maxRangeSq
            }
            .minByOrNull { player.distanceToSqr(it) }
    }

    private fun NonNullContext.findCellNear(target: Player): BlockPos? {
        val base = target.blockPosition()
        var best: BlockPos? = null
        var bestDistance = Double.MAX_VALUE
        val eyePos = player.eyePosition

        for (dx in -1..1) {
            for (dy in -1..1) {
                for (dz in -1..1) {
                    val cell = base.offset(dx, dy, dz)
                    if (!isCellFree(cell) || buildPlacementHit(cell) == null) continue

                    val distance = Vec3.atCenterOf(cell).distanceToSqr(eyePos)
                    if (distance < bestDistance) {
                        bestDistance = distance
                        best = cell.immutable()
                    }
                }
            }
        }

        return best
    }

    private fun NonNullContext.buildPlacementHit(cell: BlockPos): BlockHitResult? {
        var best: BlockHitResult? = null
        var bestDistance = Double.MAX_VALUE
        val eyePos = player.eyePosition
        val maxRange = player.blockInteractionRange()
        val maxRangeSq = maxRange * maxRange

        for (side in Direction.entries) {
            val support = cell.relative(side)
            val state = level.getBlockState(support)
            if (state.canBeReplaced() || !state.fluidState.isEmpty) continue

            val face = side.opposite
            val point = Vec3.atCenterOf(support).add(
                face.stepX * 0.5,
                face.stepY * 0.5,
                face.stepZ * 0.5,
            )

            val distance = point.distanceToSqr(eyePos)
            if (distance > maxRangeSq || distance >= bestDistance) continue

            bestDistance = distance
            best = BlockHitResult(point, face, support, false)
        }

        return best
    }

    private fun NonNullContext.crystalAboveBase(): EndCrystal? {
        val base = baseCell ?: return null
        val crystalCell = Vec3.atCenterOf(base.above())

        for (entity in level.entitiesForRendering()) {
            if (entity !is EndCrystal) continue
            if (entity.position().distanceTo(crystalCell) < 1.0) return entity
        }

        return null
    }

    private fun NonNullContext.isCellFree(pos: BlockPos): Boolean {
        if (!level.getBlockState(pos).canBeReplaced()) return false

        for (entity in level.getEntities(null, AABB(pos))) {
            if (entity is ItemEntity) continue
            return false
        }

        return true
    }

    private fun NonNullContext.isCrystalCellFree(pos: BlockPos): Boolean {
        if (!level.getBlockState(pos).canBeReplaced()) return false

        for (entity in level.getEntities(null, AABB(pos))) {
            if (entity === player || entity is ItemEntity) continue
            return false
        }

        return true
    }

    private fun NonNullContext.isLootNearby(pos: BlockPos): Boolean {
        var lootCount = 0
        val center = Vec3.atCenterOf(pos)

        for (entity in level.entitiesForRendering()) {
            if (entity !is ItemEntity || entity.y < pos.y) continue
            if (entity.item.item !in valuableLoot) continue
            if (entity.position().distanceToSqr(center) > LOOT_CHECK_RANGE_SQ) continue

            if (++lootCount > 3) return true
        }

        return false
    }

    private fun NonNullContext.isClickableHit(hit: BlockHitResult): Boolean {
        val state = level.getBlockState(hit.blockPos)
        return !state.canBeReplaced() ||
            state.`is`(Blocks.FIRE) ||
            state.`is`(Blocks.SHORT_GRASS) ||
            (state.`is`(Blocks.SNOW) && state.getValue(SnowLayerBlock.LAYERS) == 1)
    }

    private fun NonNullContext.attack(target: Entity) {
        gameMode.attack(player, target)
        SwingMode.Both.attackSwing(InteractionHand.MAIN_HAND)
    }

    private fun rollDelays() {
        delayRoll = MathUtils.getRandom(minOf(minPlaceDelay, maxPlaceDelay), maxOf(minPlaceDelay, maxPlaceDelay))
        crystalDelayRoll = MathUtils.getRandom(
            minOf(minCrystalDelay, maxCrystalDelay),
            maxOf(minCrystalDelay, maxCrystalDelay),
        )
    }

    private fun placeDelayElapsed(): Boolean = System.currentTimeMillis() - lastPlace >= delayRoll

    private fun crystalDelayElapsed(): Boolean = System.currentTimeMillis() - lastTap >= crystalDelayRoll

}
