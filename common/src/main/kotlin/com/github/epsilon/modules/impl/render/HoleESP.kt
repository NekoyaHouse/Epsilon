package com.github.epsilon.modules.impl.render

import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.events.impl.Render3DEvent
import com.github.epsilon.events.impl.RespawnEvent
import com.github.epsilon.graphics.schedulers.render3d.Render3DScheduler
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.render.animation.Animation
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.LiquidBlock
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.awt.Color
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

object HoleESP : Module("Hole ESP", Category.RENDER) {
    private enum class RenderMode {
        Glow,
        Flat,
        BlockHole,
        BlockFloor
    }

    private val obbyHole by boolSetting("Obby Hole", true)
    private val twoBlocksHole by boolSetting("2 Blocks Hole", true)
    private val fourBlocksHole by boolSetting("4 Blocks Hole", true)
    private val trappedHole by boolSetting("Trapped Hole", true)
    private val bedrockColor by colorSetting("Bedrock Color", Color(31, 255, 31), false)
    private val obbyColor by colorSetting("Obby Color", Color(255, 255, 31), false, { obbyHole })
    private val twoBlocksColor by colorSetting("2 Blocks Color", Color(255, 127, 31), false, { twoBlocksHole })
    private val fourBlocksColor by colorSetting("4 Blocks Color", Color(255, 127, 31), false, { fourBlocksHole })
    private val trappedColor by colorSetting("Trapped Color", Color(255, 31, 31), false, { trappedHole })
    private val renderMode by enumSetting("Render Mode", RenderMode.Glow)
    private val filled by boolSetting("Filled", true)
    private val outline by boolSetting("Outline", true)
    private val filledAlpha by intSetting("Filled Alpha", 63, 0..255, 1, { filled })
    private val outlineAlpha by intSetting("Outline Alpha", 255, 0..255, 1, { outline })
    private val fadeInTime by intSetting("Fade In Time", 1000, 0..2000, 50)
    private val fadeOutTime by intSetting("Fade Out Time", 1000, 0..2000, 50)
    private val glowHeight by doubleSetting("Glow Height", 1.0, 0.25..4.0, 0.25, { renderMode == RenderMode.Glow })
    private val flatOutline by boolSetting("Flat Outline", true, { renderMode == RenderMode.Glow && outline })
    private val width by doubleSetting("Width", 2.0, 1.0..8.0, 0.1, { outline })
    private val range by intSetting("Range", 16, 4..32, 1)
    private val verticalRange by intSetting("Vertical Range", 8, 4..16, 1)

    private var holes = emptyList<SafeHole>()
    private val fadingHoles = LinkedHashMap<AABB, FadingHole>()
    private var lastScan = 0L

    override fun getInfo(): String {
        val eye = mc.player?.eyePosition ?: return "0"
        return holes.count { inRange(eye, it.center) && color(it) != null }.toString()
    }

    init {
        onEnable {
            lastScan = 0L
        }

        onDisable {
            holes = emptyList()
            lastScan = 0L
        }

        handler<GameLeftEvent>(alwaysListening = true) { clear() }
        handler<RespawnEvent>(alwaysListening = true) { clear() }

        safeEventHandler<PlayerTickEvent.Post> {
            val now = System.nanoTime()
            if (lastScan == 0L || now - lastScan >= 100_000_000L) {
                holes = scan()
                lastScan = now
            }
        }

        safeEventHandler<Render3DEvent>(alwaysListening = true) {
            if (!isEnabled && fadingHoles.isEmpty()) return@safeEventHandler
            val eye = player.eyePosition
            val visible = HashSet<AABB>()
            if (isEnabled) {
                for (hole in holes) {
                    if (!inRange(eye, hole.center)) continue
                    val color = color(hole) ?: continue
                    val box = hole.box
                    visible.add(box)
                    fadingHoles.getOrPut(box) { FadingHole(color) }.color = color
                }
            }
            val iterator = fadingHoles.iterator()
            while (iterator.hasNext()) {
                val (box, marker) = iterator.next()
                val active = box in visible
                marker.animation.duration = (if (active) fadeInTime else fadeOutTime).toLong()
                marker.animation.run(if (active) 1.0f else 0.0f)
                val opacity = marker.animation.value.coerceIn(0.0f, 1.0f)
                if (!active && opacity == 0.0f) {
                    iterator.remove()
                } else if (opacity > 0.0f) {
                    render(box, marker.color, opacity)
                }
            }
        }
    }

    private fun clear() {
        holes = emptyList()
        fadingHoles.clear()
        lastScan = 0L
    }

    // Geometry is the marker's identity: scan refreshes and type/color changes do not restart it.
    private class FadingHole(var color: Color) {
        val animation = Animation(Easing.EASE_OUT_CUBIC, 0L)
    }

    private fun inRange(eye: Vec3, center: Vec3): Boolean =
        eye.distanceToSqr(center) <= range.toDouble() * range &&
                kotlin.math.abs(eye.y - center.y) <= verticalRange

    private fun NonNullContext.scan(): List<SafeHole> {
        val eye = player.eyePosition
        val cells = Long2ByteOpenHashMap()
        fun cellAt(pos: BlockPos): Cell {
            val key = pos.asLong()
            val cached = cells.get(key).toInt()
            if (cached != 0) return Cell.entries[cached - 1]
            val cell = if (!level.isLoaded(pos)) {
                Cell.Unloaded
            } else {
                val state = level.getBlockState(pos)
                val block = state.block
                when {
                    block === Blocks.BEDROCK -> Cell.Bedrock
                    block !is LiquidBlock && block.explosionResistance >= 19.7f -> Cell.Resistant
                    block === Blocks.COBWEB -> Cell.Blocked
                    state.isAir || state.canBeReplaced() -> Cell.Open
                    else -> {
                        val shape = state.getCollisionShape(level, pos)
                        if (shape.isEmpty || shape.max(Direction.Axis.Y) <= 0.5) Cell.Open else Cell.Blocked
                    }
                }
            }
            cells.put(key, (cell.ordinal + 1).toByte())
            return cell
        }

        val result = ArrayList<SafeHole>()
        val minY = maxOf(level.minY + 1, ceil(eye.y - verticalRange).toInt())
        val maxY = minOf(level.maxY - 2, floor(eye.y + verticalRange).toInt())
        for (x in floor(eye.x - range - 1).toInt()..floor(eye.x + range).toInt()) {
            for (z in floor(eye.z - range - 1).toInt()..floor(eye.z + range).toInt()) {
                for (y in minY..maxY) {
                    val hole = findHole(BlockPos(x, y, z), ::cellAt) ?: continue
                    if (inRange(eye, hole.center)) result.add(hole)
                }
            }
        }
        return result
    }

    private fun color(hole: SafeHole): Color? = if (hole.trapped) {
        trappedColor.takeIf { trappedHole }
    } else {
        when (hole.type) {
            Type.Bedrock -> bedrockColor
            Type.Obsidian -> obbyColor.takeIf { obbyHole }
            Type.Double -> twoBlocksColor.takeIf { twoBlocksHole }
            Type.Quad -> fourBlocksColor.takeIf { fourBlocksHole }
        }
    }

    private fun render(holeBox: AABB, color: Color, opacity: Float) {
        val box = when (renderMode) {
            RenderMode.Glow -> AABB(
                holeBox.minX,
                holeBox.minY,
                holeBox.minZ,
                holeBox.maxX,
                holeBox.minY + glowHeight,
                holeBox.maxZ
            )

            RenderMode.BlockFloor -> holeBox.move(0.0, -1.0, 0.0)
            else -> holeBox
        }
        val fillOpacity = (filledAlpha * opacity).roundToInt()
        val lineOpacity = (outlineAlpha * opacity).roundToInt()
        val fillColor = (color.rgb and 0xFFFFFF) or (fillOpacity shl 24)
        val lineColor = (color.rgb and 0xFFFFFF) or (lineOpacity shl 24)
        val transparent = color.rgb and 0xFFFFFF
        if (filled && fillOpacity > 0) {
            when (renderMode) {
                RenderMode.Glow -> Render3DScheduler.addFilledFadeBox(box, fillColor, transparent)
                RenderMode.Flat -> Render3DScheduler.addFilledSide(box, fillColor, Direction.DOWN)
                else -> Render3DScheduler.addFilledBox(box, fillColor)
            }
        }
        if (outline && lineOpacity > 0) {
            when {
                renderMode == RenderMode.Flat || renderMode == RenderMode.Glow && flatOutline ->
                    Render3DScheduler.addSideOutline(box, lineColor, width.toFloat(), Direction.DOWN)

                renderMode == RenderMode.Glow -> Render3DScheduler.addOutlineFadeBox(
                    box,
                    lineColor,
                    transparent,
                    width.toFloat()
                )

                else -> Render3DScheduler.addOutlineBox(box, lineColor, width.toFloat())
            }
        }
    }

    internal enum class Cell {
        Open, Bedrock, Resistant, Blocked, Unloaded;

        val isWall: Boolean get() = this == Bedrock || this == Resistant
    }

    internal enum class Type { Bedrock, Obsidian, Double, Quad }

    internal data class SafeHole(
        val origin: BlockPos,
        val width: Int,
        val length: Int,
        val type: Type,
        val trapped: Boolean
    ) {
        val box: AABB
            get() = AABB(
                origin.x.toDouble(), origin.y.toDouble(), origin.z.toDouble(),
                origin.x + width.toDouble(), origin.y + 1.0, origin.z + length.toDouble(),
            )
        val center: Vec3 get() = Vec3(origin.x + width * 0.5, origin.y.toDouble(), origin.z + length * 0.5)
    }

    internal fun findHole(origin: BlockPos, cellAt: (BlockPos) -> Cell): SafeHole? {
        if (cellAt(origin) != Cell.Open || !cellAt(origin.below()).isWall) return null
        if (!cellAt(origin.west()).isWall || !cellAt(origin.north()).isWall) return null
        return check(origin, 1, 1, cellAt)
            ?: check(origin, 2, 1, cellAt)
            ?: check(origin, 1, 2, cellAt)
            ?: check(origin, 2, 2, cellAt)
    }

    private fun check(origin: BlockPos, width: Int, length: Int, cellAt: (BlockPos) -> Cell): SafeHole? {
        var allBedrock = true
        var trapped = false
        for (x in 0 until width) {
            for (z in 0 until length) {
                val pos = origin.offset(x, 0, z)
                if (cellAt(pos) != Cell.Open || cellAt(pos.above()) != Cell.Open) return null
                val ceiling = cellAt(pos.above(2))
                if (ceiling == Cell.Unloaded) return null
                trapped = trapped || ceiling != Cell.Open
                val floor = cellAt(pos.below())
                if (!floor.isWall) return null
                allBedrock = allBedrock && floor == Cell.Bedrock
            }
        }
        for (x in -1..width) {
            for (z in -1..length) {
                if ((x == -1 || x == width) == (z == -1 || z == length)) continue
                val wall = cellAt(origin.offset(x, 0, z))
                if (!wall.isWall) return null
                allBedrock = allBedrock && wall == Cell.Bedrock
            }
        }
        val type = when {
            width == 2 && length == 2 -> Type.Quad
            width == 2 || length == 2 -> Type.Double
            allBedrock -> Type.Bedrock
            else -> Type.Obsidian
        }
        return SafeHole(origin.immutable(), width, length, type, trapped)
    }
}
