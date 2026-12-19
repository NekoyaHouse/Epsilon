package com.github.epsilon.modules.impl.render

import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.Render2DEvent
import com.github.epsilon.events.impl.Render3DEvent
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.renderers.TextRenderer
import com.github.epsilon.graphics.schedulers.Render2DScheduler
import com.github.epsilon.graphics.shaders.BlurShader
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.render.WorldToScreen
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.client.Camera
import net.minecraft.core.component.DataComponents
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.ShulkerBoxBlock
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.joml.Vector3f
import java.awt.Color
import kotlin.math.roundToInt

object ItemTags : Module("Item Tags", Category.RENDER) {

    private enum class HighlightMode {
        Box,
        Outline,
        Frame,
        Off,
    }

    private enum class FilterMode {
        None,
        Whitelist,
        Blacklist,
    }

    private val highlight by enumSetting("Highlight", HighlightMode.Off)
    private val merge by boolSetting("Merge", true)
    private val onePlate by boolSetting("One Plate", true, { merge })
    private val shulkerLoot by boolSetting("Shulkers", true)
    private val fillColor by colorSetting("Fill", Color(20, 20, 24, 155))
    private val outline by boolSetting("Outline", false)
    private val outlineColor by colorSetting("Outline", Color(255, 255, 255, 110), visible = { outline })
    private val backgroundBlur by boolSetting("Background Blur", true)
    private val blurStrength by intSetting("Blur Strength", 5, 1..16, 1, { backgroundBlur })
    private val highlightColor by colorSetting(
        "Highlight Color",
        Color(255, 255, 255, 100),
        visible = { highlight != HighlightMode.Off },
    )
    private val lineWidth by doubleSetting(
        "Line Width",
        2.0,
        1.0..4.0,
        0.5,
        { highlight == HighlightMode.Box || highlight == HighlightMode.Outline },
    )
    private val filter by enumSetting("Filter", FilterMode.None)
    private val items by itemListSetting("Items", emptyList(), { filter != FilterMode.None })

    private val AABB_EDGES = arrayOf(
        intArrayOf(0, 1), intArrayOf(2, 3), intArrayOf(4, 5), intArrayOf(6, 7),
        intArrayOf(0, 2), intArrayOf(1, 3), intArrayOf(4, 6), intArrayOf(5, 7),
        intArrayOf(0, 4), intArrayOf(1, 5), intArrayOf(2, 6), intArrayOf(3, 7),
    )

    private const val TAG_FONT_SIZE = 7.5f
    private const val ROW_HEIGHT = 12.0f
    private const val PLATE_PAD_X = 3.0f
    private const val PLATE_RADIUS = 3.0f
    private const val PLATE_OUTLINE_WIDTH = 0.75f
    private const val MERGE_DISTANCE_SQR = 9.0

    private const val SHULKER_SCALE = 0.6f
    private const val SHULKER_PANEL_WIDTH = 169.0f * SHULKER_SCALE
    private const val SHULKER_PANEL_HEIGHT = 60.0f * SHULKER_SCALE
    private const val SHULKER_PAD = 4.0f * SHULKER_SCALE
    private const val SHULKER_ITEM_SIZE = 16.0f * SHULKER_SCALE
    private const val SHULKER_CELL_STEP = 18.0f * SHULKER_SCALE
    private const val SHULKER_RADIUS = 3.0f * SHULKER_SCALE

    init {
        safeEventHandler<Render3DEvent> { event ->
            val mode = highlight
            if (mode != HighlightMode.Box && mode != HighlightMode.Outline) return@safeEventHandler

            val partialTick = mc.deltaTracker.getGameTimeDeltaPartialTick(true)
            val fillArgb = highlightColor.rgb
            val outlineArgb = (0xFF shl 24) or (fillArgb and 0xFFFFFF)
            val width = lineWidth.toFloat()

            for (itemEntity in collectFilteredItems()) {
                val box = interpolatedBox(itemEntity, partialTick)
                when (mode) {
                    HighlightMode.Box -> event.renderer.box(box, fillArgb, outlineArgb, width)
                    HighlightMode.Outline -> event.renderer.boxLines(box, outlineArgb, width)
                }
            }
        }

        safeEventHandler<Render2DEvent.Level> { event ->
            val filteredItems = collectFilteredItems()
            if (filteredItems.isEmpty()) return@safeEventHandler

            val partialTick = mc.deltaTracker.getGameTimeDeltaPartialTick(true)
            val screenWidth = LuminRenderSystem.getScaledWidth()
            val screenHeight = LuminRenderSystem.getScaledHeight()
            val metrics = event.textMetrics
            val clusters = buildClusters(filteredItems, partialTick)
            val layouts = buildTagLayouts(clusters, metrics, screenWidth, screenHeight, partialTick)

            if (layouts.isNotEmpty()) {
                if (backgroundBlur) {
                    event.flush()
                    renderBlur(layouts)
                }

                val canvas = event.canvas
                for (layout in layouts) {
                    renderTagLayout(canvas, layout)
                }
            }

            if (highlight == HighlightMode.Frame) {
                render2DFrames(event.canvas, filteredItems, partialTick, screenWidth, screenHeight)
            }
        }
    }

    private fun NonNullContext.collectFilteredItems(): List<ItemEntity> {
        val result = ArrayList<ItemEntity>()
        for (entity in level.entitiesForRendering()) {
            if (entity is ItemEntity && matchesFilter(entity.item)) {
                result.add(entity)
            }
        }
        return result
    }

    private fun matchesFilter(stack: ItemStack): Boolean = when (filter) {
        FilterMode.None -> true
        FilterMode.Whitelist -> items.contains(stack.item)
        FilterMode.Blacklist -> !items.contains(stack.item)
    }

    private fun NonNullContext.buildClusters(filteredItems: List<ItemEntity>, partialTick: Float): List<ItemCluster> {
        val clusters = ArrayList<ItemCluster>()
        val visited = HashSet<ItemEntity>(filteredItems.size)
        val mergeThreshold = if (merge) MERGE_DISTANCE_SQR else 0.0

        for (item in filteredItems) {
            if (!visited.add(item)) continue

            val group = ArrayList<ItemEntity>()
            group.add(item)
            if (mergeThreshold > 0.0) {
                for (other in filteredItems) {
                    if (other === item || visited.contains(other)) continue
                    if (item.distanceToSqr(other) < mergeThreshold) {
                        group.add(other)
                        visited.add(other)
                    }
                }
            }

            val center = clusterCenter(group, partialTick)
            val distSq = player.distanceToSqr(center)
            clusters.add(ItemCluster(group, center, distSq))
        }

        clusters.sortWith(compareByDescending { it.distanceSquared })
        return clusters
    }

    private fun clusterCenter(items: List<ItemEntity>, partialTick: Float): Vec3 {
        if (items.isEmpty()) return Vec3.ZERO
        var sumX = 0.0
        var sumY = 0.0
        var sumZ = 0.0
        for (entity in items) {
            val pos = entity.getPosition(partialTick)
            sumX += pos.x
            sumY += pos.y
            sumZ += pos.z
        }
        val count = items.size.toDouble()
        return Vec3(sumX / count, sumY / count + 0.7, sumZ / count)
    }

    private fun buildLines(items: List<ItemEntity>): List<String> {
        val counts = LinkedHashMap<String, Int>()
        for (entity in items) {
            val stack = entity.item
            val name = stack.hoverName.string
            counts[name] = (counts[name] ?: 0) + stack.count
        }
        val lines = ArrayList<String>(counts.size)
        for ((name, total) in counts) {
            lines.add("$name x$total")
        }
        return lines
    }

    private fun buildTagLayouts(
        clusters: List<ItemCluster>,
        metrics: TextRenderer,
        screenWidth: Float,
        screenHeight: Float,
        partialTick: Float,
    ): List<TagLayout> {
        val textHeight = metrics.getHeight(TAG_FONT_SIZE)
        val useSinglePlate = !merge || onePlate
        val layouts = ArrayList<TagLayout>(clusters.size)

        for (cluster in clusters) {
            val projected = WorldToScreen.calcWorld2Screen(cluster.center) ?: continue
            if (!projected.x.isFinite() || !projected.y.isFinite()) continue

            val firstTicks = cluster.items.first().tickCount
            val alpha = ((firstTicks + partialTick) / 15.0f).coerceIn(0.0f, 1.0f)
            if (alpha <= 0.01f) continue

            val lines = buildLines(cluster.items)
            if (lines.isEmpty()) continue

            val lineWidths = FloatArray(lines.size)
            var maxWidth = 0.0f
            for (i in lines.indices) {
                val w = metrics.getWidth(lines[i], TAG_FONT_SIZE)
                lineWidths[i] = w
                if (w > maxWidth) maxWidth = w
            }

            val plates = ArrayList<PlateRect>(if (useSinglePlate) 1 else lines.size)
            val tagBottomY = projected.y - 1.0f
            val tagTopY = tagBottomY - ROW_HEIGHT * lines.size

            if (useSinglePlate) {
                val plateW = maxWidth + PLATE_PAD_X * 2.0f
                val plateH = ROW_HEIGHT * lines.size
                plates.add(PlateRect(projected.x - plateW * 0.5f, tagTopY, plateW, plateH, PLATE_RADIUS))
            } else {
                for (i in lines.indices) {
                    val plateW = lineWidths[i] + PLATE_PAD_X * 2.0f
                    val plateY = tagBottomY - ROW_HEIGHT * (i + 1)
                    plates.add(PlateRect(projected.x - plateW * 0.5f, plateY, plateW, ROW_HEIGHT, PLATE_RADIUS))
                }
            }

            val textEntries = ArrayList<TextLine>(lines.size)
            for (i in lines.indices) {
                val lineY = tagBottomY - ROW_HEIGHT * (i + 1) + (ROW_HEIGHT - textHeight) * 0.5f
                textEntries.add(TextLine(lines[i], projected.x - lineWidths[i] * 0.5f, lineY))
            }

            val shulkerPanels = if (shulkerLoot) {
                collectShulkerPanels(cluster.items, projected.x, tagTopY)
            } else {
                emptyList()
            }

            var minX = Float.POSITIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            for (plate in plates) {
                minX = minOf(minX, plate.x)
                minY = minOf(minY, plate.y)
                maxX = maxOf(maxX, plate.x + plate.width)
                maxY = maxOf(maxY, plate.y + plate.height)
            }
            for (panel in shulkerPanels) {
                minX = minOf(minX, panel.plate.x)
                minY = minOf(minY, panel.plate.y)
                maxX = maxOf(maxX, panel.plate.x + panel.plate.width)
                maxY = maxOf(maxY, panel.plate.y + panel.plate.height)
            }

            if (maxX < 0.0f || maxY < 0.0f || minX > screenWidth || minY > screenHeight) continue

            layouts.add(TagLayout(plates, textEntries, shulkerPanels, alpha))
        }

        return layouts
    }

    private fun collectShulkerPanels(
        clusterItems: List<ItemEntity>,
        centerX: Float,
        tagTopY: Float,
    ): List<ShulkerPanel> {
        val panels = ArrayList<ShulkerPanel>()
        var panelTopCursor = tagTopY - 3.0f

        for (entity in clusterItems) {
            val stack = entity.item
            val blockItem = stack.item as? BlockItem ?: continue
            if (blockItem.block !is ShulkerBoxBlock) continue

            val contents = stack.get(DataComponents.CONTAINER) ?: continue
            val slotStacks = contents.itemCopies().toList()
            if (slotStacks.isEmpty() || slotStacks.all { it.isEmpty }) continue

            val panelX = centerX - SHULKER_PANEL_WIDTH * 0.5f
            val panelY = panelTopCursor - SHULKER_PANEL_HEIGHT
            panelTopCursor = panelY - 3.0f

            panels.add(
                ShulkerPanel(
                    plate = PlateRect(panelX, panelY, SHULKER_PANEL_WIDTH, SHULKER_PANEL_HEIGHT, SHULKER_RADIUS),
                    slots = slotStacks,
                )
            )
        }

        return panels
    }

    private fun renderBlur(layouts: List<TagLayout>) {
        val allPlates = ArrayList<PlateRect>()
        for (layout in layouts) {
            allPlates.addAll(layout.plates)
            for (panel in layout.shulkerPanels) {
                allPlates.add(panel.plate)
            }
        }
        if (allPlates.isEmpty()) return

        val strength = blurStrength.toFloat()
        val maxBatch = 64
        for (start in allPlates.indices step maxBatch) {
            val count = minOf(maxBatch, allPlates.size - start)
            val rects = FloatArray(count * 4)
            val radii = FloatArray(count)
            var minX = Float.POSITIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY

            for (i in 0 until count) {
                val plate = allPlates[start + i]
                val offset = i * 4
                rects[offset] = plate.x
                rects[offset + 1] = plate.y
                rects[offset + 2] = plate.width
                rects[offset + 3] = plate.height
                radii[i] = plate.radius
                minX = minOf(minX, plate.x)
                minY = minOf(minY, plate.y)
                maxX = maxOf(maxX, plate.x + plate.width)
                maxY = maxOf(maxY, plate.y + plate.height)
            }

            BlurShader.render(minX, minY, maxX - minX, maxY - minY, 0.0f, strength, rects, radii, count)
        }
    }

    private fun renderTagLayout(canvas: Render2DScheduler.Canvas, layout: TagLayout) {
        val plateFill = applyAlpha(fillColor, layout.alpha)
        val plateOutline = applyAlpha(outlineColor, layout.alpha)
        val textColor = applyAlpha(Color.WHITE, layout.alpha)

        for (plate in layout.plates) {
            canvas.addRoundRect(plate.x, plate.y, plate.width, plate.height, plate.radius, plateFill)
            if (outline && plateOutline.alpha > 0) {
                canvas.addOutline(
                    plate.x, plate.y, plate.width, plate.height,
                    plate.radius, PLATE_OUTLINE_WIDTH, plateOutline,
                )
            }
        }

        for (line in layout.lines) {
            canvas.addText(line.text, line.x, line.y, TAG_FONT_SIZE, textColor)
        }

        for (panel in layout.shulkerPanels) {
            val plate = panel.plate
            canvas.addRoundRect(plate.x, plate.y, plate.width, plate.height, plate.radius, plateFill)
            if (outline && plateOutline.alpha > 0) {
                canvas.addOutline(
                    plate.x, plate.y, plate.width, plate.height,
                    plate.radius, PLATE_OUTLINE_WIDTH, plateOutline,
                )
            }

            val limit = minOf(27, panel.slots.size)
            for (slotIndex in 0 until limit) {
                val stack = panel.slots[slotIndex]
                if (stack.isEmpty) continue
                val col = slotIndex % 9
                val row = slotIndex / 9
                val itemX = plate.x + SHULKER_PAD + col * SHULKER_CELL_STEP
                val itemY = plate.y + SHULKER_PAD + row * SHULKER_CELL_STEP
                canvas.addItem(
                    stack,
                    itemX,
                    itemY,
                    SHULKER_ITEM_SIZE,
                    decorations = true,
                    animated = false,
                )
            }
        }
    }

    private fun render2DFrames(
        canvas: Render2DScheduler.Canvas,
        items: List<ItemEntity>,
        partialTick: Float,
        screenWidth: Float,
        screenHeight: Float,
    ) {
        val frameColor = Color(highlightColor.red, highlightColor.green, highlightColor.blue, 255)
        for (entity in items) {
            val box = interpolatedBox(entity, partialTick)
            val bounds = projectBox(box, screenWidth, screenHeight) ?: continue
            val x = bounds[0]
            val y = bounds[1]
            val endX = bounds[2]
            val endY = bounds[3]

            canvas.addRect(x - 1.0f, y, 1.5f, endY - y + 0.5f, Color.BLACK)
            canvas.addRect(x - 1.0f, y - 0.5f, endX - x + 1.5f, 1.0f, Color.BLACK)
            canvas.addRect(endX - 1.0f, y, 1.5f, endY - y + 0.5f, Color.BLACK)
            canvas.addRect(x - 1.0f, endY - 1.0f, endX - x + 1.5f, 1.5f, Color.BLACK)

            canvas.addRect(x - 0.5f, y, 0.5f, endY - y, frameColor)
            canvas.addRect(x, endY - 0.5f, endX - x, 0.5f, frameColor)
            canvas.addRect(x - 0.5f, y, endX - x + 0.5f, 0.5f, frameColor)
            canvas.addRect(endX - 0.5f, y, 0.5f, endY - y, frameColor)
        }
    }

    private fun interpolatedBox(entity: ItemEntity, partialTick: Float): AABB {
        val renderPosition = entity.getPosition(partialTick)
        return entity.boundingBox.move(renderPosition.subtract(entity.position()))
    }

    private fun projectBox(box: AABB, screenWidth: Float, screenHeight: Float): FloatArray? {
        val vertices = arrayOfNulls<Vec3>(8)
        val projectedVertices = arrayOfNulls<Vector3f>(8)
        val bounds = floatArrayOf(
            Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY,
            Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY,
        )

        for (vertex in 0 until 8) {
            val worldVertex = Vec3(
                if (vertex and 1 == 0) box.minX else box.maxX,
                if (vertex and 2 == 0) box.minY else box.maxY,
                if (vertex and 4 == 0) box.minZ else box.maxZ,
            )
            val projected = WorldToScreen.calcWorld2ScreenRaw(worldVertex)
            vertices[vertex] = worldVertex
            projectedVertices[vertex] = projected

            if (projected.z >= Camera.PROJECTION_Z_NEAR) {
                includeProjected(bounds, projected)
            }
        }

        for (edge in AABB_EDGES) {
            val firstProjected = projectedVertices[edge[0]]!!
            val secondProjected = projectedVertices[edge[1]]!!
            val firstVisible = firstProjected.z >= Camera.PROJECTION_Z_NEAR
            val secondVisible = secondProjected.z >= Camera.PROJECTION_Z_NEAR
            if (firstVisible == secondVisible) continue

            val deltaDepth = secondProjected.z - firstProjected.z
            if (deltaDepth == 0.0f) continue

            val progress = ((Camera.PROJECTION_Z_NEAR - firstProjected.z) / deltaDepth).toDouble()
            val clippedVertex = vertices[edge[0]]!!.lerp(vertices[edge[1]]!!, progress)
            includeProjected(bounds, WorldToScreen.calcWorld2ScreenRaw(clippedVertex))
        }

        if (!bounds[0].isFinite() ||
            bounds[2] < 0.0f || bounds[3] < 0.0f ||
            bounds[0] > screenWidth || bounds[1] > screenHeight
        ) {
            return null
        }

        bounds[0] = bounds[0].coerceIn(0.0f, screenWidth)
        bounds[1] = bounds[1].coerceIn(0.0f, screenHeight)
        bounds[2] = bounds[2].coerceIn(0.0f, screenWidth)
        bounds[3] = bounds[3].coerceIn(0.0f, screenHeight)
        return bounds
    }

    private fun includeProjected(bounds: FloatArray, projected: Vector3f) {
        if (!projected.x.isFinite() || !projected.y.isFinite()) return
        if (projected.x < bounds[0]) bounds[0] = projected.x
        if (projected.y < bounds[1]) bounds[1] = projected.y
        if (projected.x > bounds[2]) bounds[2] = projected.x
        if (projected.y > bounds[3]) bounds[3] = projected.y
    }

    private fun applyAlpha(color: Color, alphaMultiplier: Float): Color {
        val alpha = (color.alpha * alphaMultiplier.coerceIn(0.0f, 1.0f)).roundToInt().coerceIn(0, 255)
        return Color(color.red, color.green, color.blue, alpha)
    }

    private class ItemCluster(
        val items: List<ItemEntity>,
        val center: Vec3,
        val distanceSquared: Double,
    )

    private data class PlateRect(
        val x: Float,
        val y: Float,
        val width: Float,
        val height: Float,
        val radius: Float,
    )

    private data class TextLine(
        val text: String,
        val x: Float,
        val y: Float,
    )

    private data class ShulkerPanel(
        val plate: PlateRect,
        val slots: List<ItemStack>,
    )

    private data class TagLayout(
        val plates: List<PlateRect>,
        val lines: List<TextLine>,
        val shulkerPanels: List<ShulkerPanel>,
        val alpha: Float,
    )

}
