package com.github.epsilon.modules.impl.render

import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.Render2DEvent
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.render2d.LayerQueue2D
import com.github.epsilon.graphics.render2d.TextMetrics
import com.github.epsilon.graphics.shaders.BlurShader
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.render.RenderUtils
import com.github.epsilon.kernel.render.WorldToScreen
import com.github.epsilon.kernel.render.animation.Animation
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.managers.CombatManager
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.managers.HealthManager
import com.github.epsilon.managers.TargetManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.util.Mth
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import java.awt.Color
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.math.sqrt

object NameTags : Module("Name Tags", Category.RENDER) {

    private val range by doubleSetting("Range", 128.0, 8.0..256.0, 1.0)
    private val scale by doubleSetting("Scale", 0.35, 0.3..1.4, 0.05)
    private val roundRadius by doubleSetting("Round Radius", 4.25, 0.0..12.0, 0.25)
    private val limitMinScale by boolSetting("Limit Min Scale", false)
    private val minScale by doubleSetting(
        "Min Scale", 0.3, 0.1..1.4, 0.05,
        { limitMinScale }
    )
    private val heightOffset by doubleSetting("Height Offset", 0.5, 0.0..1.5, 0.05)
    private val showSelf by boolSetting("Show Self", false)
    private val friendStatus by boolSetting("Friend Status", true)
    private val teamStatus by boolSetting("Team Status", true)
    private val showHealth by boolSetting("Show Health", true)
    private val showDistance by boolSetting("Show Distance", true)
    private val showPopCount by boolSetting("Show Pop Count", true)
    private val showEquipment by boolSetting("Show Equipment", true)
    private val nameColor by colorSetting("Name Color", Color(247, 249, 252, 245))
    private val friendColor by colorSetting(
        "Friend Color", Color(105, 229, 166, 245),
        visible = { friendStatus }
    )
    private val teamColor by colorSetting(
        "Team Color", Color(116, 210, 150, 245),
        visible = { teamStatus }
    )
    private val distanceColor by colorSetting(
        "Distance Color", Color(70, 70, 70, 245),
        visible = { showDistance }
    )
    private val backgroundColor by colorSetting("Background Color", Color(13, 16, 20, 165))
    private val backgroundBlur by boolSetting("Background Blur", true)
    private val blurStrength by intSetting(
        "Blur Strength", 6, 1..16, 1,
        { backgroundBlur }
    )
    private val dropShadow by boolSetting("Drop Shadow", true)
    private val shadowBlur by doubleSetting(
        "Shadow Blur", 8.0, 2.0..24.0, 0.5,
        { dropShadow }
    )
    private val shadowColor by colorSetting(
        "Shadow Color", Color(0, 0, 0, 135),
        visible = { dropShadow }
    )

    private val equipmentSlots = arrayOf(
        EquipmentSlot.MAINHAND, EquipmentSlot.HEAD, EquipmentSlot.CHEST,
        EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.OFFHAND
    )
    private val popIconColor = Color(255, 195, 91, 250)
    private val emptyHealthColor = Color(0xFF5050)
    private val halfHealthColor = Color(0xF1FF32)
    private val fullHealthColor = Color(0x9BFF54)
    private val healthAnimations = HashMap<UUID, Animation>()

    init {
        onDisable { healthAnimations.clear() }

        safeEventHandler<Render2DEvent.Level> { event ->
            val tags = collectTags(event.textMetrics)
            if (tags.isEmpty()) return@safeEventHandler

            if (backgroundBlur) {
                event.flush()
                renderBlur(tags)
            }

            for (index in tags.indices) {
                renderTag(event.canvas, tags[index])
            }
        }
    }

    context(nn: NonNullContext)
    private fun collectTags(metrics: TextMetrics): MutableList<TagLayout> {
        val partialTick = mc.deltaTracker.getGameTimeDeltaPartialTick(true)
        val screenWidth = LuminRenderSystem.getScaledWidth()
        val screenHeight = LuminRenderSystem.getScaledHeight()
        val maxDistanceSquared = Mth.square(range)
        val tags = ArrayList<TagLayout>()
        val now = System.currentTimeMillis()
        healthAnimations.values.removeIf { now - it.millis > it.duration }

        for (entity in nn.level.entitiesForRendering()) {
            if (entity !is Player || !shouldRender(entity, maxDistanceSquared)) continue

            val anchor = entity.getPosition(partialTick)
                .add(0.0, entity.bbHeight + heightOffset, 0.0)
            val projected = WorldToScreen.calcWorld2Screen(anchor) ?: continue
            if (!projected.x.isFinite() || !projected.y.isFinite()) continue

            val perspectiveScale = WorldToScreen.calcScale(anchor)
            if (!perspectiveScale.isFinite() || perspectiveScale <= 0.0f) continue

            var renderScale = perspectiveScale * scale.toFloat()
            // 选择性限制最小尺寸：避免远距离或低视野缩放下标签过小
            if (limitMinScale) {
                renderScale = maxOf(renderScale, minScale.toFloat())
            }
            val tag = createLayout(metrics, entity, projected.x, projected.y, renderScale)
            if (tag.right < 0.0f || tag.y + tag.height < 0.0f ||
                tag.left > screenWidth || tag.top > screenHeight
            ) {
                continue
            }
            tags.add(tag)
        }

        tags.sortWith(compareByDescending { it.distanceSquared })
        return tags
    }

    context(nn: NonNullContext)
    private fun shouldRender(player: Player, maxDistanceSquared: Double): Boolean {
        if (!player.isAlive || player.isRemoved) return false
        if (!RenderUtils.isEntityInRenderView(player)) return false
        if (player.name.string.startsWith("CIT-")) return false
        val self = nn.player
        if (player === self) {
            return showSelf && !mc.options.cameraType.isFirstPerson
        }
        return self.distanceToSqr(player) <= maxDistanceSquared
    }

    context(nn: NonNullContext)
    private fun createLayout(
        metrics: TextMetrics, player: Player, centerX: Float, anchorY: Float, renderScale: Float,
    ): TagLayout {
        val paddingX = 5.0f * renderScale
        val paddingY = 3.0f * renderScale
        val segmentGap = 3.0f * renderScale
        val iconGap = 2.25f * renderScale
        val radius = roundRadius.toFloat() * renderScale

        val contents = ArrayList<Segment>(6)
        if (friendStatus && FriendManager.isFriend(player)) {
            contents.add(Segment(IconChars.HANDSHAKE, "Friend", true, friendColor, friendColor))
        }
        if (teamStatus && TargetManager.isSameTeam(player)) {
            contents.add(Segment(IconChars.GROUPS, "Team", true, teamColor, teamColor))
        }
        if (showHealth) {
            val health = HealthManager.getHealth(player)
            val ratio = (health / player.maxHealth.coerceAtLeast(1f)).coerceIn(0f, 1f)
            val animation = healthAnimations.getOrPut(player.uuid) {
                Animation(Easing.DECELERATE, 250L).apply { startValue = ratio }
            }
            animation.run(ratio)
            val color = healthTint(animation.value)
            contents.add(Segment(IconChars.FAVORITE_FILL, health.roundToInt().toString(), true, color, color))
        }
        contents.add(Segment(null, player.name.string, true, nameColor, nameColor))
        if (showDistance) {
            val distance = sqrt(player.distanceToSqr(nn.player)).roundToInt()
            contents.add(Segment(null, "${distance}m", true, distanceColor, distanceColor))
        }

        if (showPopCount) {
            val count = CombatManager.getPopCount(player)
            if (count > 0) {
                contents.add(Segment(IconChars.SHIELD_WITH_HEART, count.toString(), true, popIconColor, nameColor))
            }
        }

        val measured = ArrayList<MeasuredSegment>(contents.size)
        var totalWidth = 0.0f
        var tagHeight = 0.0f
        val textFontSize = renderScale * 10.6f
        val iconFontSize = renderScale * 11.7f
        for (content in contents) {
            val textWidth = metrics.getWidth(content.text, textFontSize)
            val textHeight = metrics.getHeight(textFontSize)
            val iconWidth =
                if (content.icon == null) 0.0f else metrics.getWidth(content.icon, iconFontSize, StaticFontLoader.ICONS)
            val iconHeight = if (content.icon == null) 0.0f else metrics.getHeight(iconFontSize, StaticFontLoader.ICONS)
            val contentWidth = textWidth + iconWidth + (if (content.icon == null) 0.0f else iconGap)
            val width = contentWidth + paddingX * 2.0f
            val height = maxOf(textHeight, iconHeight) + paddingY * 2.0f
            measured.add(MeasuredSegment(content, width, height, textWidth, textHeight, iconWidth, iconHeight))
            totalWidth += width
            tagHeight = maxOf(tagHeight, height)
        }
        totalWidth += segmentGap * maxOf(0, measured.size - 1)

        val startX = centerX - totalWidth * 0.5f
        val startY = anchorY - tagHeight - 2.0f * renderScale
        var currentX = startX
        val segments = ArrayList<SegmentLayout>(measured.size)
        for (segment in measured) {
            val y = startY + (tagHeight - segment.height) * 0.5f
            val iconY = segment.content.icon?.let { icon ->
                val bounds = metrics.getGlyphInkBounds(icon, iconFontSize, StaticFontLoader.ICONS)
                if (bounds != null) {
                    y + (segment.height - bounds.height) * 0.5f - bounds.top
                } else {
                    y + (segment.height - segment.iconHeight) * 0.5f
                }
            } ?: 0.0f
            segments.add(
                SegmentLayout(
                    segment.content, currentX, y, segment.width, segment.height, radius, paddingX,
                    iconGap, segment.textWidth, segment.textHeight, segment.iconWidth, segment.iconHeight, iconY
                )
            )
            currentX += segment.width + segmentGap
        }

        return TagLayout(
            startX, startY, totalWidth, tagHeight, radius, renderScale,
            nn.player.distanceToSqr(player), segments,
            createEquipmentLayout(player, centerX, startY, renderScale)
        )
    }

    private fun createEquipmentLayout(
        player: Player,
        centerX: Float,
        tagY: Float,
        renderScale: Float
    ): EquipmentLayout? {
        if (!showEquipment) return null
        val items = equipmentSlots.mapNotNull { slot -> player.getItemBySlot(slot).takeUnless { it.isEmpty } }
        if (items.isEmpty()) return null

        val size = 16.0f * renderScale
        val gap = 2.0f * renderScale
        val width = items.size * size + (items.size - 1) * gap
        return EquipmentLayout(
            player,
            items,
            centerX - width * 0.5f,
            tagY - size - 3.0f * renderScale,
            width,
            size,
            gap
        )
    }

    private fun renderTag(layer: LayerQueue2D.Canvas, tag: TagLayout) {
        val segmentRects = segmentRects(tag.segments)
        val segmentRadii = segmentRadii(tag.segments)

        if (dropShadow) {
            layer.addShadow(
                tag.x, tag.y, tag.width, tag.height, tag.radius,
                shadowBlur.toFloat() * tag.scale, shadowColor,
                segmentRects, segmentRadii, tag.segments.size
            )
        }

        val base = backgroundColor
        val top = mix(base, Color.WHITE, 0.065f)
        val bottom = mix(base, Color.BLACK, 0.055f)
        for (segment in tag.segments) {
            layer.addRoundRectGradient(
                segment.x, segment.y, segment.width, segment.height,
                segment.radius, segment.radius, segment.radius, segment.radius,
                top, bottom, bottom, top
            )
            renderSegmentContent(layer, segment, tag.scale)
        }

        // 与该玩家的标签共用图层，保持远近标签的遮挡顺序。
        tag.equipment?.let { equipment ->
            for ((index, stack) in equipment.items.withIndex()) {
                layer.addItem(
                    stack, equipment.x + index * (equipment.size + equipment.gap), equipment.y, equipment.size,
                    owner = equipment.player, seed = equipment.player.id + index,
                    decorations = true, animated = false
                )
            }
        }
    }

    private fun renderSegmentContent(layer: LayerQueue2D.Canvas, segment: SegmentLayout, renderScale: Float) {
        val content = segment.content
        var cursorX = segment.x + segment.paddingX
        val textFontSize = renderScale * 10.6f
        val iconFontSize = renderScale * 11.7f
        val textY = segment.y + (segment.height - segment.textHeight) * 0.5f
        val iconY = segment.iconY

        if (content.icon != null && content.iconFirst) {
            layer.addText(content.icon, cursorX, iconY, iconFontSize, content.iconColor, StaticFontLoader.ICONS)
            cursorX += segment.iconWidth + segment.iconGap
        }

        layer.addText(content.text, cursorX, textY, textFontSize, content.textColor)
        cursorX += segment.textWidth

        if (content.icon != null && !content.iconFirst) {
            layer.addText(
                content.icon,
                cursorX + segment.iconGap,
                iconY,
                iconFontSize,
                content.iconColor,
                StaticFontLoader.ICONS
            )
        }
    }

    private fun renderBlur(tags: MutableList<TagLayout>) {
        val segments = tags.flatMap { it.segments }
        val strength = blurStrength.toFloat()

        val maxBlurSegments = 64
        for (start in segments.indices step maxBlurSegments) {
            val count = minOf(maxBlurSegments, segments.size - start)
            val rects = FloatArray(count * 4)
            val radii = FloatArray(count)
            var minX = Float.POSITIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY

            for (index in 0 until count) {
                val segment = segments[start + index]
                val offset = index * 4
                rects[offset] = segment.x
                rects[offset + 1] = segment.y
                rects[offset + 2] = segment.width
                rects[offset + 3] = segment.height
                radii[index] = segment.radius
                minX = minOf(minX, segment.x)
                minY = minOf(minY, segment.y)
                maxX = maxOf(maxX, segment.x + segment.width)
                maxY = maxOf(maxY, segment.y + segment.height)
            }

            BlurShader.render(minX, minY, maxX - minX, maxY - minY, 0.0f, strength, rects, radii, count)
        }
    }

    private fun segmentRects(segments: List<SegmentLayout>): FloatArray {
        val values = FloatArray(segments.size * 4)
        for (index in segments.indices) {
            val segment = segments[index]
            val offset = index * 4
            values[offset] = segment.x
            values[offset + 1] = segment.y
            values[offset + 2] = segment.width
            values[offset + 3] = segment.height
        }
        return values
    }

    private fun segmentRadii(segments: List<SegmentLayout>): FloatArray {
        val values = FloatArray(segments.size)
        for (index in segments.indices) {
            values[index] = segments[index].radius
        }
        return values
    }

    private fun healthTint(ratio: Float): Color = when {
        ratio <= 0f -> emptyHealthColor
        ratio < 0.5f -> mix(emptyHealthColor, halfHealthColor, ratio * 2f)
        ratio == 0.5f -> halfHealthColor
        ratio < 1f -> mix(halfHealthColor, fullHealthColor, ratio * 2f - 1f)
        else -> fullHealthColor
    }

    private fun mix(first: Color, second: Color, amount: Float): Color {
        val clamped = amount.coerceIn(0.0f, 1.0f)
        val inverse = 1.0f - clamped
        return Color(
            (first.red * inverse + second.red * clamped).roundToInt(),
            (first.green * inverse + second.green * clamped).roundToInt(),
            (first.blue * inverse + second.blue * clamped).roundToInt(),
            first.alpha
        )
    }

    private data class Segment(
        val icon: String?,
        val text: String,
        val iconFirst: Boolean,
        val iconColor: Color,
        val textColor: Color,
    )

    private data class MeasuredSegment(
        val content: Segment,
        val width: Float,
        val height: Float,
        val textWidth: Float,
        val textHeight: Float,
        val iconWidth: Float,
        val iconHeight: Float,
    )

    private data class SegmentLayout(
        val content: Segment,
        val x: Float,
        val y: Float,
        val width: Float,
        val height: Float,
        val radius: Float,
        val paddingX: Float,
        val iconGap: Float,
        val textWidth: Float,
        val textHeight: Float,
        val iconWidth: Float,
        val iconHeight: Float,
        val iconY: Float,
    )

    private data class TagLayout(
        val x: Float,
        val y: Float,
        val width: Float,
        val height: Float,
        val radius: Float,
        val scale: Float,
        val distanceSquared: Double,
        val segments: List<SegmentLayout>,
        val equipment: EquipmentLayout?,
    ) {
        // 装备行可能比名称宽；屏幕剔除必须同时覆盖两行。
        val left: Float get() = minOf(x, equipment?.x ?: x)
        val right: Float get() = maxOf(x + width, equipment?.let { it.x + it.width } ?: (x + width))
        val top: Float get() = equipment?.y ?: y
    }

    private data class EquipmentLayout(
        val player: Player,
        val items: List<ItemStack>,
        val x: Float,
        val y: Float,
        val width: Float,
        val size: Float,
        val gap: Float,
    )

}
