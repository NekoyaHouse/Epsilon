package com.github.epsilon.modules.impl.render

import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.Render3DEvent
import com.github.epsilon.graphics.render3d.Renderer3D
import com.github.epsilon.kernel.gameplay.entity.ProjectileEntitySimulator
import com.github.epsilon.kernel.gameplay.entity.SimulationStep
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

object Trajectories : Module("Trajectories", Category.RENDER) {

    private val sgGeneral = settingGroup("General")
    private val sgRender = settingGroup("Render")

    // General
    private val items by itemListSetting(
        "Items",
        getDefaultItems(),
        filter = ::itemFilter,
    ).group(sgGeneral)
    private val otherPlayers by boolSetting("Other Players", true).group(sgGeneral)
    private val firedProjectiles by boolSetting("Fired Projectiles", false).group(sgGeneral)
    private val ignoreWitherSkulls by boolSetting(
        "Ignore Wither Skulls",
        false,
        { firedProjectiles },
    ).group(sgGeneral)
    private val accurate by boolSetting("Accurate", false).group(sgGeneral)
    private val simulationSteps by intSetting("Simulation Steps", 500, 0..5000, 10).group(sgGeneral)

    // Render
    private val ignoreFirstTicks by intSetting("Ignore First Ticks", 3, 0..20, 1).group(sgRender)
    private val sideColor by colorSetting("Side Color", Color(255, 150, 0, 35)).group(sgRender)
    private val lineColor by colorSetting("Line Color", Color(255, 150, 0, 255)).group(sgRender)
    private val lineWidth by intSetting("Line Width", 2, 1..3, 1).group(sgRender)
    private val renderPositionBox by boolSetting("Render Position Boxes", false).group(sgRender)
    private val positionBoxSize by doubleSetting(
        "Position Box Size",
        0.02,
        0.01..0.1,
        0.005,
        { renderPositionBox },
    ).group(sgRender)
    private val positionSideColor by colorSetting(
        "Position Side Color",
        Color(255, 150, 0, 35),
        visible = { renderPositionBox },
    ).group(sgRender)
    private val positionLineColor by colorSetting(
        "Position Line Color",
        Color(255, 150, 0, 255),
        visible = { renderPositionBox },
    ).group(sgRender)

    private val simulator by lazy { ProjectileEntitySimulator() }
    private val vecPool = ArrayDeque<Vector3d>()
    private val paths = ArrayList<Path>()

    private const val MULTISHOT_OFFSET = 10.0 * Math.PI / 180.0

    init {
        onDisable {
            clearPaths()
        }

        safeEventHandler<Render3DEvent> { event ->
            val partialTick = mc.deltaTracker.getGameTimeDeltaPartialTick(true)
            val tickDelta = if (level.tickRateManager().isFrozen) 1.0f else partialTick

            for (targetPlayer in level.players()) {
                if (!otherPlayers && targetPlayer !== player) continue

                calculatePath(targetPlayer, tickDelta)
                for (path in paths) {
                    path.render(event.renderer, tickDelta)
                }
            }

            if (firedProjectiles) {
                for (entity in level.entitiesForRendering()) {
                    if (entity !is Projectile) continue
                    if (ignoreWitherSkulls && entity is WitherSkull) continue
                    if (entity is ThrownTrident && entity.isNoPhysics) continue

                    calculateFiredPath(entity, tickDelta.toDouble())
                    for (path in paths) {
                        path.render(event.renderer, tickDelta)
                    }
                }
            }
        }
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

    private fun borrowVec(): Vector3d = vecPool.removeLastOrNull() ?: Vector3d()

    private fun releaseVecs(list: List<Vector3d>) {
        for (v in list) {
            vecPool.addLast(v)
        }
    }

    private fun clearPaths() {
        for (path in paths) {
            path.clear()
        }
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
        clearPaths()

        var itemStack = targetPlayer.mainHandItem
        if (!items.contains(itemStack.item)) {
            itemStack = targetPlayer.offhandItem
            if (!items.contains(itemStack.item)) return
        }

        simulator.collideWithEntities = true
        if (!simulator.set(targetPlayer, itemStack, 0.0, accurate, tickDelta)) return
        var path = getEmptyPath().calculate()
        if (targetPlayer === player) path.applyIgnoreFirstTicks()

        if (itemStack.item is CrossbowItem &&
            EnchantmentUtils.getEnchantmentLevel(itemStack, Enchantments.MULTISHOT) > 0
        ) {
            if (!simulator.set(targetPlayer, itemStack, MULTISHOT_OFFSET, accurate, tickDelta)) return
            path = getEmptyPath().calculate()
            if (targetPlayer === player) path.applyIgnoreFirstTicks()

            if (!simulator.set(targetPlayer, itemStack, -MULTISHOT_OFFSET, accurate, tickDelta)) return
            path = getEmptyPath().calculate()
            if (targetPlayer === player) path.applyIgnoreFirstTicks()
        }
    }

    private fun calculateFiredPath(entity: Entity, tickDelta: Double) {
        clearPaths()
        simulator.collideWithEntities = true
        if (!simulator.set(entity)) return
        getEmptyPath().setStart(entity, tickDelta).calculate()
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
        private var lastPoint: Vector3d? = null
        private var start = 0

        fun clear() {
            releaseVecs(points)
            points.clear()

            hitQuad = false
            collidingEntities.clear()
            lastPoint = null
            start = 0
        }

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
            lastPoint = Vector3d(
                Mth.lerp(tickDelta, entity.xOld, entity.x),
                Mth.lerp(tickDelta, entity.yOld, entity.y),
                Mth.lerp(tickDelta, entity.zOld, entity.z),
            )
            return this
        }

        private fun addPoint() {
            points.add(borrowVec().set(simulator.pos))
        }

        private fun processHitResults(step: SimulationStep) {
            for (i in step.hitResults.indices) {
                val result = step.hitResults[i]
                if (result.type == HitResult.Type.BLOCK && result is BlockHitResult) {
                    hitQuad = true
                    val loc = result.location
                    hitQuadX1 = loc.x
                    hitQuadY1 = loc.y
                    hitQuadZ1 = loc.z
                    hitQuadX2 = loc.x
                    hitQuadY2 = loc.y
                    hitQuadZ2 = loc.z

                    when (result.direction) {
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

                    points.add(borrowVec().set(loc.x, loc.y, loc.z))
                } else if (result.type == HitResult.Type.ENTITY && result is EntityHitResult) {
                    collidingEntities.add(result.entity)

                    if (step.shouldStop && i == step.hitResults.lastIndex) {
                        val loc = result.location
                        points.add(borrowVec().set(loc.x, loc.y, loc.z))
                    }
                }
            }
        }

        fun applyIgnoreFirstTicks() {
            start = if (points.size <= ignoreFirstTicks) 0 else ignoreFirstTicks
        }

        fun render(renderer: Renderer3D, tickDelta: Float) {
            val boxHalf = positionBoxSize
            val width = lineWidth.toFloat()
            for (i in start until points.size) {
                val point = points[i]
                val prev = lastPoint
                if (prev != null) {
                    renderer.line(prev.x, prev.y, prev.z, point.x, point.y, point.z, lineColor, width)
                    if (renderPositionBox) {
                        renderer.box(
                            point.x - boxHalf,
                            point.y - boxHalf,
                            point.z - boxHalf,
                            point.x + boxHalf,
                            point.y + boxHalf,
                            point.z + boxHalf,
                            positionSideColor,
                            positionLineColor,
                            width,
                        )
                    }
                }
                lastPoint = point
            }

            if (hitQuad) {
                if (hitQuadHorizontal) {
                    renderer.sideHorizontal(
                        hitQuadX1,
                        hitQuadY1,
                        hitQuadZ1,
                        hitQuadX1 + 0.5,
                        hitQuadZ1 + 0.5,
                        sideColor,
                        lineColor,
                        width,
                    )
                } else {
                    renderer.sideVertical(
                        hitQuadX1,
                        hitQuadY1,
                        hitQuadZ1,
                        hitQuadX2,
                        hitQuadY2,
                        hitQuadZ2,
                        sideColor,
                        lineColor,
                        width,
                    )
                }
            }

            val deltaOffset = tickDelta.toDouble() - 1.0
            for (collidingEntity in collidingEntities) {
                val dx = (collidingEntity.x - collidingEntity.xOld) * deltaOffset
                val dy = (collidingEntity.y - collidingEntity.yOld) * deltaOffset
                val dz = (collidingEntity.z - collidingEntity.zOld) * deltaOffset

                val box = collidingEntity.boundingBox
                renderer.box(
                    dx + box.minX,
                    dy + box.minY,
                    dz + box.minZ,
                    dx + box.maxX,
                    dy + box.maxY,
                    dz + box.maxZ,
                    sideColor,
                    lineColor,
                    width,
                )
            }
        }
    }

}
