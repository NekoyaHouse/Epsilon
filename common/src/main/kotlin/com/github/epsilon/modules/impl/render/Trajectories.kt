package com.github.epsilon.modules.impl.render

import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.Render3DEvent
import com.github.epsilon.events.impl.RespawnEvent
import com.github.epsilon.graphics.render3d.Renderer3D
import com.github.epsilon.kernel.gameplay.entity.simulator.ProjectileEntitySimulator
import com.github.epsilon.kernel.gameplay.entity.simulator.SimulationStep
import com.github.epsilon.kernel.gameplay.inventory.EnchantmentUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.group
import net.minecraft.core.Direction
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.util.Mth
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.entity.projectile.arrow.ThrownTrident
import net.minecraft.world.entity.projectile.hurtingprojectile.WitherSkull
import net.minecraft.world.item.*
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.phys.HitResult
import org.joml.Vector3d
import java.awt.Color
import java.util.*

object Trajectories : Module("Trajectories", Category.RENDER) {

    private val sgGeneral = settingGroup("General")
    private val sgRender = settingGroup("Render")

    // General
    private val items = itemListSetting("Items", getDefaultItems(), filter = ::itemFilter).group(sgGeneral)
    private val otherPlayers by boolSetting("Other Players", true).group(sgGeneral)
    private val firedProjectiles by boolSetting("Fired Projectiles", false).group(sgGeneral)
    private val ignoreWitherSkulls by boolSetting("Ignore Wither Skulls", false, { firedProjectiles }).group(sgGeneral)
    private val accurate by boolSetting("Accurate", false).group(sgGeneral)
    private val simulationSteps by intSetting("Simulation Steps", 500, 0..5000, 10).group(sgGeneral)

    // Render
    private val ignoreFirstTicks by intSetting("Ignore First Ticks", 3, 0..10, 1).group(sgRender)
    private val sideColor by colorSetting("Side Color", Color(255, 150, 0, 35)).group(sgRender)
    private val lineColor by colorSetting("Line Color", Color(255, 150, 0)).group(sgRender)
    private val lineWidth by doubleSetting("Line Width", 2.0, 1.0..3.0, 0.5).group(sgRender)
    private val renderPositionBox by boolSetting("Render Position Boxes", false).group(sgRender)
    private val positionBoxSize by doubleSetting(
        "Position Box Size",
        0.02,
        0.01..0.1,
        0.01,
        { renderPositionBox }
    ).group(sgRender)
    private val positionSideColor by colorSetting(
        "Position Side Color",
        Color(255, 150, 0, 35),
        visible = { renderPositionBox }
    ).group(sgRender)
    private val positionLineColor by colorSetting(
        "Position Line Color",
        Color(255, 150, 0),
        visible = { renderPositionBox }
    ).group(sgRender)

    private val simulator = ProjectileEntitySimulator()
    private val vec3Pool = ArrayDeque<Vector3d>()
    private val paths = ArrayList<Path>()

    private val MULTISHOT_OFFSET =
        Math.toRadians(10.0) // accurate-ish offset of crossbow multishot in radians (10° degrees)

    init {
        onDisable { clearAll() }
        handler<GameLeftEvent>(alwaysListening = true) { clearAll() }
        handler<RespawnEvent>(alwaysListening = true) { clearAll() }

        safeEventHandler<Render3DEvent> { event ->
            val rawTickDelta = mc.deltaTracker.getGameTimeDeltaPartialTick(true)
            val tickDelta = if (level.tickRateManager().isFrozen) 1.0f else rawTickDelta

            for (targetPlayer in level.players()) {
                if (!otherPlayers && targetPlayer !== player) continue

                calculatePath(targetPlayer, tickDelta)
                for (path in paths) path.render(event.renderer, tickDelta)
            }

            if (firedProjectiles) {
                for (entity in level.entitiesForRendering()) {
                    if (entity is Projectile) {
                        if (ignoreWitherSkulls && entity is WitherSkull) continue
                        if (entity is ThrownTrident && entity.noPhysics) continue // when it's returning via loyalty

                        calculateFiredPath(entity, tickDelta)
                        for (path in paths) path.render(event.renderer, tickDelta)
                    }
                }
            }
        }
    }

    private fun clearAll() {
        for (path in paths) path.clear()
        simulator.reset()
    }

    private fun borrowVec3(): Vector3d = vec3Pool.pollFirst() ?: Vector3d()

    private fun releaseVec3s(points: List<Vector3d>) {
        vec3Pool.addAll(points)
    }

    private fun itemFilter(item: Item): Boolean =
        item is ProjectileWeaponItem ||
                item is FishingRodItem ||
                item is TridentItem ||
                item is SnowballItem ||
                item is EggItem ||
                item is EnderpearlItem ||
                item is ExperienceBottleItem ||
                item is ThrowablePotionItem ||
                item is WindChargeItem

    private fun getDefaultItems(): List<Item> {
        val result = ArrayList<Item>()
        for (item in BuiltInRegistries.ITEM) {
            if (itemFilter(item)) result.add(item)
        }
        return result
    }

    private fun getEmptyPath(): Path {
        for (path in paths) {
            if (path.points.isEmpty()) return path
        }
        val path = Path()
        paths.add(path)
        return path
    }

    private fun NonNullContext.calculatePath(targetPlayer: Player, tickDelta: Float) {
        for (path in paths) path.clear()

        var itemStack = targetPlayer.mainHandItem
        if (!items.contains(itemStack.item)) {
            itemStack = targetPlayer.offhandItem
            if (!items.contains(itemStack.item)) return
        }

        if (!simulator.set(targetPlayer, itemStack, 0.0, accurate, tickDelta)) return
        var p = getEmptyPath().calculate()
        if (targetPlayer === player) p.ignoreFirstTicks()

        if (itemStack.item is CrossbowItem && EnchantmentUtils.hasEnchantment(itemStack, Enchantments.MULTISHOT)) {
            if (!simulator.set(
                    targetPlayer,
                    itemStack,
                    MULTISHOT_OFFSET,
                    accurate,
                    tickDelta
                )
            ) return // left multishot arrow
            p = getEmptyPath().calculate()
            if (targetPlayer === player) p.ignoreFirstTicks()

            if (!simulator.set(
                    targetPlayer,
                    itemStack,
                    -MULTISHOT_OFFSET,
                    accurate,
                    tickDelta
                )
            ) return // right multishot arrow
            p = getEmptyPath().calculate()
            if (targetPlayer === player) p.ignoreFirstTicks()
        }
    }

    private fun NonNullContext.calculateFiredPath(entity: Entity, tickDelta: Float) {
        for (path in paths) path.clear()

        if (!simulator.set(entity)) return
        getEmptyPath().setStart(entity, tickDelta.toDouble()).calculate()
    }

    private class Path {
        val points = ArrayList<Vector3d>()

        private var hitQuad = false
        private var hitQuadHorizontal = false
        private var hitQuadX1 = 0.0
        private var hitQuadY1 = 0.0
        private var hitQuadZ1 = 0.0
        private var hitQuadX2 = 0.0
        private var hitQuadY2 = 0.0
        private var hitQuadZ2 = 0.0

        private val collidingEntities = ArrayList<Entity>()
        private val startPoint = Vector3d()
        private var lastPoint: Vector3d? = null
        private var start = 0

        fun clear() {
            releaseVec3s(points)
            points.clear()

            hitQuad = false
            collidingEntities.clear()
            lastPoint = null
            start = 0
        }

        context(nn: NonNullContext)
        fun calculate(): Path {
            addPoint()

            val maxSteps = if (simulationSteps > 0) simulationSteps else Int.MAX_VALUE
            for (i in 0 until maxSteps) {
                val result = simulator.tick()

                processHitResults(result)
                if (result.shouldStop) break

                addPoint()
            }

            return this
        }

        fun setStart(entity: Entity, tickDelta: Double): Path {
            lastPoint = startPoint.set(
                Mth.lerp(tickDelta, entity.xOld, entity.x),
                Mth.lerp(tickDelta, entity.yOld, entity.y),
                Mth.lerp(tickDelta, entity.zOld, entity.z)
            )
            return this
        }

        private fun addPoint() {
            points.add(borrowVec3().set(simulator.pos))
        }

        private fun processHitResults(step: SimulationStep) {
            for (i in step.hitResults.indices) {
                val result = step.hitResults[i]
                if (result.type == HitResult.Type.BLOCK) {
                    val r = result as BlockHitResult
                    val loc = r.location

                    hitQuad = true
                    hitQuadX1 = loc.x
                    hitQuadY1 = loc.y
                    hitQuadZ1 = loc.z
                    hitQuadX2 = loc.x
                    hitQuadY2 = loc.y
                    hitQuadZ2 = loc.z

                    when (r.direction) {
                        Direction.UP, Direction.DOWN -> {
                            hitQuadHorizontal = true
                            hitQuadX1 -= 0.25
                            hitQuadZ1 -= 0.25
                            hitQuadX2 += 0.25
                            hitQuadZ2 += 0.25
                        }

                        Direction.NORTH, Direction.SOUTH -> {
                            hitQuadHorizontal = false
                            hitQuadX1 -= 0.25
                            hitQuadY1 -= 0.25
                            hitQuadX2 += 0.25
                            hitQuadY2 += 0.25
                        }

                        else -> {
                            hitQuadHorizontal = false
                            hitQuadZ1 -= 0.25
                            hitQuadY1 -= 0.25
                            hitQuadZ2 += 0.25
                            hitQuadY2 += 0.25
                        }
                    }

                    points.add(borrowVec3().set(loc.x, loc.y, loc.z))
                } else if (result.type == HitResult.Type.ENTITY) {
                    val entity = (result as EntityHitResult).entity
                    collidingEntities.add(entity)

                    if (step.shouldStop && i == step.hitResults.lastIndex) {
                        val loc = result.location
                        points.add(borrowVec3().set(loc.x, loc.y, loc.z))
                    }
                }
            }
        }

        fun ignoreFirstTicks() {
            start = if (points.size <= ignoreFirstTicks) 0 else ignoreFirstTicks
        }

        fun render(renderer: Renderer3D, tickDelta: Float) {
            // Render path
            val pathLineColor = lineColor
            val width = lineWidth.toFloat()
            val boxSize = positionBoxSize
            val posSideColor = positionSideColor
            val posLineColor = positionLineColor

            for (i in start until points.size) {
                val point = points[i]
                val prev = lastPoint

                if (prev != null) {
                    renderer.line(prev.x, prev.y, prev.z, point.x, point.y, point.z, pathLineColor, width)
                    if (renderPositionBox) {
                        renderer.box(
                            point.x - boxSize, point.y - boxSize, point.z - boxSize,
                            point.x + boxSize, point.y + boxSize, point.z + boxSize,
                            posSideColor,
                            posLineColor,
                            width
                        )
                    }
                }

                lastPoint = point
            }

            // Render hit quad
            if (hitQuad) {
                val quadSideColor = sideColor
                if (hitQuadHorizontal) {
                    renderer.sideHorizontal(
                        hitQuadX1, hitQuadY1, hitQuadZ1,
                        hitQuadX1 + 0.5, hitQuadZ1 + 0.5,
                        quadSideColor,
                        pathLineColor,
                        width
                    )
                } else {
                    renderer.sideVertical(
                        hitQuadX1, hitQuadY1, hitQuadZ1,
                        hitQuadX2, hitQuadY2, hitQuadZ2,
                        quadSideColor,
                        pathLineColor,
                        width
                    )
                }
            }

            // Render colliding entities
            val entitySideColor = sideColor
            for (collidingEntity in collidingEntities) {
                val box = collidingEntity.getInterpolatedBoundingBox(tickDelta)
                renderer.box(
                    box.minX, box.minY, box.minZ,
                    box.maxX, box.maxY, box.maxZ,
                    entitySideColor,
                    pathLineColor,
                    width
                )
            }
        }
    }

}
