package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.ClientEntityEvent
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.LevelUpdateEvent
import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.events.impl.RespawnEvent
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.kernel.gameplay.world.BlockInteraction.getVisibleFace
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.managers.CombatManager
import com.github.epsilon.managers.InteractionManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.movement.Blink
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket
import net.minecraft.util.Mth
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.block.BaseFireBlock
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.roundToInt

@CombatManager.CombatModule
object AutoMine : Module("Auto Mine", Category.COMBAT, modulePriority = 100) {
    private enum class Sort { ClosestAngle, LowestDistance, HighestDistance, LowestHealth, HighestHealth }

    private val burrowBlocks = listOf(
        Blocks.OBSIDIAN, Blocks.CRYING_OBSIDIAN, Blocks.ANCIENT_DEBRIS, Blocks.NETHERITE_BLOCK,
        Blocks.RESPAWN_ANCHOR, Blocks.ANVIL, Blocks.ENCHANTING_TABLE, Blocks.ENDER_CHEST, Blocks.BEACON
    )
    private val surroundDirections = listOf(Direction.NORTH, Direction.WEST, Direction.EAST, Direction.SOUTH)

    private val selection by enumSetting("Selection", SpeedMine.Selection.All)
    private val whitelist by blockListSetting("Whitelist", burrowBlocks, { selection == SpeedMine.Selection.Whitelist })
    private val blacklist by blockListSetting("Blacklist", listOf(Blocks.COBWEB), { selection == SpeedMine.Selection.Blacklist })
    private val targetRange by doubleSetting("Target Range", 5.0, 0.0..8.0, 0.1)
    private val mineRange by doubleSetting("Mine Range", 4.0, 0.0..6.0, 0.1)
    private val sort by enumSetting("Sort", Sort.ClosestAngle)
    private val wait by boolSetting("Wait", false)
    private val burrow by boolSetting("Burrow", true)
    private val face by boolSetting("Face", false)
    private val surround by boolSetting("Surround", true)
    private val checkSelf by boolSetting("Check Self", false, { surround })
    private val friendSync by boolSetting("Friend Sync", false)
    private val multitask by boolSetting("Multitask", false)
    private val priority by intSetting("Priority", 5, 0..10, 1)

    private data class BreakingBlock(val pos: BlockPos, val expiresAt: Int)
    private data class SurroundRequest(val delayed: BlockPos, val next: BlockPos)

    private val breakingBlocks = HashMap<Int, BreakingBlock>()
    private var target: Player? = null
    private var surroundRequest: SurroundRequest? = null

    init {
        onDisable { clear() }
        handler<GameLeftEvent> { clear() }
        handler<LevelUpdateEvent> { clear() }
        handler<RespawnEvent> { clear() }
        handler<ClientEntityEvent.Removed> { breakingBlocks.remove(it.entityId) }
        safeEventHandler<PacketEvent.ReceiveMain> { event ->
            val packet = event.packet as? ClientboundBlockDestructionPacket ?: return@safeEventHandler
            if (packet.progress in 0..9) {
                breakingBlocks[packet.id] = BreakingBlock(packet.pos, player.tickCount + 200)
            } else {
                breakingBlocks.remove(packet.id)
            }
        }
        safeEventHandler<PlayerTickEvent.Pre> {
            InteractionManager.recordInteractions { tick() }
        }
    }

    override fun isActive(): Boolean = isEnabled && target?.isAlive == true && SpeedMine.isEnabled

    override fun getInfo(): String? = target?.name?.string

    private fun clear() {
        breakingBlocks.clear()
        target = null
        surroundRequest = null
    }

    private fun NonNullContext.tick() {
        breakingBlocks.values.removeIf { it.expiresAt <= player.tickCount || level.getBlockState(it.pos).isAir }
        val mining = SpeedMine.packetMiningTargets(level)
        if (mining == null || !player.isAlive || player.isSpectator || player.abilities.instabuild) {
            target = null
            surroundRequest = null
            return
        }
        if (Blink.isEnabled) return

        val enemy = findTarget()
        if (target !== enemy) surroundRequest = null
        target = enemy
        if (enemy == null || !multitask && player.isUsingItem) return

        // Double Break can start the next block while its delayed slot still shares the primary.
        val waitingFor = if (mining.doubleBreak) mining.secondary?.takeIf { it != mining.primary } else mining.primary
        if (wait && waitingFor != null) {
            val state = level.getBlockState(waitingFor)
            if (!state.isAir && state.getDestroySpeed(level, waitingFor) >= 0f) return
        }

        if (burrow && burrowPositions(enemy.position()).any { it != mining.secondary && tryMineOccupiedBlock(it) }) {
            surroundRequest = null
            return
        }
        if (face && positionsAround(enemy.position().add(0.0, 1.5, 0.0), 0.25)
                .any { it != mining.secondary && tryMineOccupiedBlock(it) }
        ) {
            surroundRequest = null
            return
        }
        if (surround && (enemy.onGround() || enemy.y == enemy.yo) &&
            level.getBlockState(enemy.blockPosition()).getDestroySpeed(level, enemy.blockPosition()) >= 0f
        ) {
            mineSurround(enemy, mining)
        } else {
            surroundRequest = null
        }
    }

    private fun NonNullContext.findTarget(): Player? {
        val score: (Player) -> Double = when (sort) {
            Sort.LowestDistance -> { enemy -> player.distanceToSqr(enemy) }
            Sort.HighestDistance -> { enemy -> -player.distanceToSqr(enemy) }
            Sort.LowestHealth -> { enemy -> enemy.health.toDouble() }
            Sort.HighestHealth -> { enemy -> -enemy.health.toDouble() }
            Sort.ClosestAngle -> { enemy ->
                val rotation = RotationUtils.calculate(player.eyePosition, enemy.eyePosition)
                val yaw = Mth.wrapDegrees(rotation.yaw - player.yRot).toDouble()
                val pitch = (rotation.pitch - player.xRot).toDouble()
                yaw * yaw + pitch * pitch
            }
        }
        return level.players().asSequence().filter { enemy ->
            enemy !== player && enemy !== cameraEntity && enemy.isAlive && !enemy.isDeadOrDying &&
                !enemy.isCreative && !enemy.isSpectator && !FriendManager.isFriend(enemy) &&
                player.distanceToSqr(enemy) <= targetRange * targetRange
        }.minByOrNull(score)
    }

    private fun burrowPositions(pos: Vec3): Set<BlockPos> = setOf(
        BlockPos.containing(pos.x + 0.25, pos.y, pos.z + 0.25),
        BlockPos.containing(pos.x - 0.25, pos.y, pos.z - 0.25),
        BlockPos.containing(pos.x + 0.25, pos.y, pos.z - 0.25),
        BlockPos.containing(pos.x - 0.25, pos.y, pos.z + 0.25)
    )

    private fun positionsAround(pos: Vec3, radius: Double, height: Double = 0.0): List<BlockPos> =
        BlockPos.betweenClosed(AABB(pos.x - radius, pos.y, pos.z - radius, pos.x + radius, pos.y + height, pos.z + radius))
            .map { it.immutable() }

    private fun NonNullContext.mineSurround(enemy: Player, mining: SpeedMine.MiningTargets) {
        val feet = positionsAround(enemy.position(), 0.3, 0.4)
        val nearby = feet.flatMap { pos -> surroundDirections.map { pos.relative(it) } }
            .distinct()
            .filter { it !in feet && isSurroundCandidate(it) }
        val preferred = if (checkSelf && !hasProtectedBurrow()) {
            nearby.filterNot { bordersSelf(it) }.ifEmpty { nearby }
        } else nearby
        val candidates = preferred.sortedBy { it.distToCenterSqr(player.position()) }

        val pending = surroundRequest
        if (pending != null) {
            if (mining.doubleBreak && mining.primary == pending.delayed &&
                pending.delayed in candidates && pending.next in candidates
            ) {
                if (mining.secondary == null) return
                if (mining.secondary == pending.delayed && requestMine(pending.next)) {
                    surroundRequest = null
                    return
                }
            }
            surroundRequest = null
        }
        if (mining.primary in candidates) return

        // Start the farther candidate first so Speed Mine can keep it in the delayed slot.
        if (mining.doubleBreak && mining.secondary == null && candidates.size > 1 && requestMine(candidates[1])) {
            surroundRequest = SurroundRequest(candidates[1], candidates[0])
            return
        }
        candidates.any { requestMine(it) }
    }

    private fun NonNullContext.isSurroundCandidate(pos: BlockPos): Boolean {
        val floor = level.getBlockState(pos.below()).block
        if (floor != Blocks.BEDROCK && floor != Blocks.OBSIDIAN || !inRange(pos)) return false
        val state = level.getBlockState(pos)
        // Leave pre-mining air to Speed Mine's Mine Air setting.
        if (!state.isAir && state.block !is BaseFireBlock && !isSelected(pos, state)) return false
        if (friendSync && isFriendMining(pos)) return false
        return level.getEntities(null, AABB(pos).expandTowards(0.0, 1.0, 0.0)) { entity ->
            !entity.isSpectator && entity !is ItemEntity && entity !is EndCrystal
        }.isEmpty()
    }

    private fun NonNullContext.hasProtectedBurrow(): Boolean {
        val pos = BlockPos.containing(player.x, player.y.roundToInt().toDouble(), player.z)
        val state = level.getBlockState(pos)
        return state.getDestroySpeed(level, pos) < 0f ||
            state.block in burrowBlocks && breakingBlocks.values.none { it.pos == pos }
    }

    private fun NonNullContext.bordersSelf(pos: BlockPos): Boolean {
        val box = player.boundingBox
        return !box.intersects(AABB(pos)) && Direction.entries.any { box.intersects(AABB(pos.relative(it))) }
    }

    private fun NonNullContext.tryMineOccupiedBlock(pos: BlockPos): Boolean {
        val state = level.getBlockState(pos)
        return inRange(pos) && !state.isAir && isSelected(pos, state) &&
            !(friendSync && isFriendMining(pos)) && requestMine(pos)
    }

    private fun NonNullContext.isSelected(pos: BlockPos, state: BlockState): Boolean {
        if (!state.block.defaultBlockState().fluidState.isEmpty || state.getDestroySpeed(level, pos) < 0f) return false
        return when (selection) {
            SpeedMine.Selection.All -> true
            SpeedMine.Selection.Whitelist -> state.block in whitelist
            SpeedMine.Selection.Blacklist -> state.block !in blacklist
        }
    }

    private fun NonNullContext.isFriendMining(pos: BlockPos): Boolean =
        breakingBlocks.any { (id, block) ->
            if (block.pos != pos) return@any false
            val miner = level.getEntity(id)
            miner is Player && FriendManager.isFriend(miner)
        }

    private fun NonNullContext.inRange(pos: BlockPos): Boolean =
        pos.distToCenterSqr(player.eyePosition) <= mineRange * mineRange

    private fun NonNullContext.requestMine(pos: BlockPos): Boolean =
        SpeedMine.mine(pos, getVisibleFace(pos), priority)
}
