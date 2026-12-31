package com.github.epsilon.modules.impl.render

import com.github.epsilon.assets.resources.TextureStorage
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.Render2DEvent
import com.github.epsilon.events.impl.Render3DEvent
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.render2d.LayerQueue2D
import com.github.epsilon.graphics.render2d.Render2DTexture
import com.github.epsilon.graphics.render3d.Render3DContext
import com.github.epsilon.graphics.render3d.Renderer3D
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.render.RenderUtils
import com.github.epsilon.kernel.render.WorldToScreen
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.group
import net.minecraft.client.Camera
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.MobCategory
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f
import org.joml.Vector3f
import org.joml.Vector4f
import java.awt.Color
import kotlin.math.*

object Tracers : Module("Tracers", Category.RENDER) {

    private enum class TracerStyle(
        val uses3D: Boolean,
        val uses2D: Boolean,
        val usesTriangle: Boolean = false,
        val usesTarget: Boolean = uses3D,
    ) {
        Lines(uses3D = true, uses2D = false),
        Gradient(uses3D = true, uses2D = false),
        Curve(uses3D = true, uses2D = false),
        Ground(uses3D = true, uses2D = false, usesTarget = false),
        Offscreen(uses3D = false, uses2D = true, usesTriangle = true),
        Arrows(uses3D = false, uses2D = true, usesTriangle = true),
        Arc(uses3D = false, uses2D = true, usesTriangle = false),
        Both(uses3D = true, uses2D = true, usesTriangle = true),
    }

    private enum class TriangleStyle(
        texture: Identifier? = null,
        val scaleX: Float = 1.0f,
        val scaleY: Float = 1.0f,
    ) {
        Classic,
        Neon(TextureStorage.TRIANGLE1, 3.6f, 3.6f),
        Outline(TextureStorage.TRIANGLE2, 3.6f, 3.6f),
        Soft(TextureStorage.TRIANGLE3, 3.8f, 3.8f),
        Chevron(TextureStorage.TRIANGLE4, 2.2f, 2.2f),
        Sharp(TextureStorage.TRIANGLE5, 5.4f, 5.4f * (118.0f / 128.0f));

        val textureRef: Render2DTexture.IdentifierRef? =
            texture?.let { Render2DTexture.IdentifierRef(it, true) }
    }

    private enum class Target {
        Head,
        Body,
        Feet
    }

    private const val BACK_RATIO = 0.57735026f // 1 / sqrt(3)
    private const val TIP_RATIO = 1.1547005f   // 2 / sqrt(3)
    private const val START_OFFSET = 1.0f
    private const val CLIP_Z_NEAR = -0.06f
    private const val CURVE_SEGMENTS = 16
    private const val DISTANCE_COLOR_RANGE = 60.0

    private data class RenderEntry(
        val entity: Entity,
        val pos: Vec3,
        val distanceSq: Double,
        val friendOverridden: Boolean,
    )

    private val DISTANCE_RENDER_ORDER = Comparator<RenderEntry> { a, b ->
        val groupCmp = b.friendOverridden.compareTo(a.friendOverridden)
        if (groupCmp != 0) return@Comparator groupCmp

        val distCmp = b.distanceSq.compareTo(a.distanceSq)
        if (distCmp != 0) return@Comparator distCmp

        a.entity.id.compareTo(b.entity.id)
    }

    private val sgGeneral = settingGroup("General")
    private val sgAppearance = settingGroup("Appearance")
    private val sgColors = settingGroup("Colors")

    // General
    private val entitiesSetting = entityTypeListSetting("Entities", listOf(EntityTypes.PLAYER)).group(sgGeneral)
    private val ignoreSelf by boolSetting("Ignore Self", false).group(sgGeneral)
    private val ignoreFriends by boolSetting("Ignore Friends", false).group(sgGeneral)
    private val showInvis by boolSetting("Show Invisible", true).group(sgGeneral)

    // Appearance
    private val style by enumSetting("Style", TracerStyle.Lines).group(sgAppearance)
    private val triangleStyle by enumSetting(
        "Triangle Style",
        TriangleStyle.Neon,
        { style.usesTriangle }).group(sgAppearance)
    private val target by enumSetting("Target", Target.Body, { style.usesTarget }).group(sgAppearance)
    private val stem by boolSetting("Stem", true, { style.uses3D }).group(sgAppearance)
    private val lineWidth by doubleSetting("Line Width", 2.0, 1.0..5.0, 0.5, { style.uses3D }).group(sgAppearance)
    private val curveStrength by doubleSetting(
        "Curve Strength",
        0.45,
        0.1..1.0,
        0.05,
        { style == TracerStyle.Curve }).group(sgAppearance)
    private val showOffscreen by boolSetting(
        "Show Offscreen",
        true,
        { style.uses3D && style != TracerStyle.Both }).group(sgAppearance)
    private val maxDist by intSetting("Max Distance", 256, 0..256, 1).group(sgAppearance)
    private val distanceOffscreen by intSetting(
        "Distance Offscreen",
        200,
        0..500,
        1,
        { style.uses2D }).group(sgAppearance)
    private val sizeOffscreen by intSetting("Size Offscreen", 10, 2..50, 1, { style.uses2D }).group(sgAppearance)
    private val arcWidth by doubleSetting(
        "Arc Width",
        3.0,
        1.0..12.0,
        0.5,
        { style == TracerStyle.Arc }).group(sgAppearance)
    private val showDistance by boolSetting("Show Distance", false, { style.uses2D }).group(sgAppearance)
    private val blinkOffscreen by boolSetting("Blink Offscreen", true, { style.uses2D }).group(sgAppearance)
    private val blinkOffscreenSpeed by doubleSetting(
        "Blink Offscreen Speed",
        4.0,
        1.0..15.0,
        0.1,
        { style.uses2D && blinkOffscreen }).group(sgAppearance)

    // Colors
    private val distanceColors by boolSetting("Distance Colors", false).group(sgColors)
    private val friendOverride by boolSetting(
        "Show Friend Colors",
        true,
        { distanceColors && !ignoreFriends }).group(sgColors)
    private val friendColor by colorSetting(
        "Friend Color",
        Color(48, 255, 0, 127),
        visible = { !ignoreFriends && (!distanceColors || friendOverride) }).group(sgColors)
    private val playersColor by colorSetting(
        "Players Color",
        Color(205, 205, 205, 127),
        visible = { !distanceColors }).group(
        sgColors
    )
    private val animalsColor by colorSetting(
        "Animals Color",
        Color(145, 255, 145, 127),
        visible = { !distanceColors }).group(
        sgColors
    )
    private val waterAnimalsColor by colorSetting(
        "Water Animals Color",
        Color(145, 145, 255, 127),
        visible = { !distanceColors }).group(sgColors)
    private val monstersColor by colorSetting(
        "Monsters Color",
        Color(255, 145, 145, 127),
        visible = { !distanceColors }).group(sgColors)
    private val ambientColor by colorSetting(
        "Ambient Color",
        Color(75, 75, 75, 127),
        visible = { !distanceColors }).group(
        sgColors
    )
    private val miscColor by colorSetting("Misc Color", Color(145, 145, 145, 127), visible = { !distanceColors }).group(
        sgColors
    )

    private var count3D = 0
    private var count2D = 0
    private val initTimeNanos = System.nanoTime()

    override fun getInfo(): String = (count3D + count2D).toString()

    init {
        onDisable {
            count3D = 0
            count2D = 0
        }

        safeEventHandler<Render3DEvent> { event ->
            val currentStyle = style
            if (mc.gameRenderer.gameRenderState().guiRenderState.isHudHidden || !currentStyle.uses3D) {
                count3D = 0
                return@safeEventHandler
            }

            count3D = 0
            val camPos = mc.gameRenderer.mainCamera().position()
            val view = mc.gameRenderer.gameRenderState().levelRenderState.cameraRenderState.viewRotationMatrix
            val invView = Matrix4f(view).invert()
            val startView = screenCenterView()
            val start = camPos + invView.transformPosition(startView, Vector3f())
            val width = lineWidth.toFloat()
            val partialTick = mc.deltaTracker.getGameTimeDeltaPartialTick(true)
            val playerFeet = if (currentStyle == TracerStyle.Ground) player.getPosition(partialTick) else null
            val requireOnscreen = currentStyle == TracerStyle.Both || !showOffscreen

            for (entry in collectRenderEntries(camPos, partialTick, requireOnscreen)) {
                val entity = entry.entity
                val color = getEntityColor(entry)
                val pos = entry.pos
                val height = entity.boundingBox.maxY - entity.boundingBox.minY
                val targetPos = Vec3(
                    pos.x,
                    pos.y + when (target) {
                        Target.Head -> height
                        Target.Body -> height * 0.5
                        Target.Feet -> 0.0
                    },
                    pos.z,
                )

                val rendered = when (currentStyle) {
                    TracerStyle.Lines, TracerStyle.Both -> {
                        val end = clipToNearPlane(camPos, view, invView, startView, targetPos) ?: continue
                        event.renderer.line(start, end, color, width)
                        true
                    }

                    TracerStyle.Gradient -> {
                        val end = clipToNearPlane(camPos, view, invView, startView, targetPos) ?: continue
                        val startColor = withAlpha(color, 0)
                        event.renderer.line(
                            start.x, start.y, start.z,
                            end.x, end.y, end.z,
                            startColor.rgb, color.rgb,
                            width,
                        )
                        true
                    }

                    TracerStyle.Curve -> drawCurvedTracer(
                        event.renderer, camPos, view, invView, startView, targetPos, color, width
                    )

                    TracerStyle.Ground -> {
                        val origin = playerFeet ?: continue
                        if (entity !== player) {
                            val clipped = clipWorldSegment(camPos, view, invView, origin, pos) ?: continue
                            event.renderer.line(clipped.first, clipped.second, color, width)
                        }
                        true
                    }

                    else -> false
                }

                if (!rendered) continue
                if (stem) event.renderer.line(pos.x, pos.y, pos.z, pos.x, pos.y + height, pos.z, color, width)
                count3D++
            }
        }

        safeEventHandler<Render2DEvent.Level> { event ->
            val currentStyle = style
            if (mc.gameRenderer.gameRenderState().guiRenderState.isHudHidden || !currentStyle.uses2D) {
                count2D = 0
                return@safeEventHandler
            }

            count2D = 0
            val width = LuminRenderSystem.getScaledWidth()
            val height = LuminRenderSystem.getScaledHeight()
            val centerX = width * 0.5f
            val centerY = height * 0.5f
            val guiScale = maxOf(1.0f, LuminRenderSystem.getGuiScale().toFloat())
            val dist = distanceOffscreen.toFloat() / guiScale
            val size = sizeOffscreen.toFloat() / guiScale
            val partialTick = mc.deltaTracker.getGameTimeDeltaPartialTick(true)
            val blinkAlpha = if (blinkOffscreen) getAlpha() else 1.0f
            val camera = mc.gameRenderer.mainCamera()
            val camPos = camera.position()
            val yawRad = Math.toRadians(camera.yRot().toDouble())
            val cosYaw = cos(yawRad)
            val sinYaw = sin(yawRad)

            for (entry in collectRenderEntries(camPos, partialTick)) {
                val entity = entry.entity
                val pos = entry.pos
                val entityHeight = entity.boundingBox.maxY - entity.boundingBox.minY

                val angle = if (currentStyle == TracerStyle.Arrows) {
                    val dx = pos.x - camPos.x
                    val dz = pos.z - camPos.z
                    if (dx * dx + dz * dz <= 1.0e-6) continue
                    val localRight = (-dx * cosYaw - dz * sinYaw).toFloat()
                    val localForward = (-dx * sinYaw + dz * cosYaw).toFloat()
                    atan2(-localForward, localRight)
                } else {
                    val bodyPos = Vec3(pos.x, pos.y + entityHeight * 0.5, pos.z)
                    val proj = WorldToScreen.calcWorld2ScreenRaw(bodyPos)
                    if (!proj.x.isFinite() || !proj.y.isFinite() || !proj.z.isFinite()) continue
                    if (proj.z >= Camera.PROJECTION_Z_NEAR && proj.x in 0.0f..width && proj.y in 0.0f..height) continue

                    val screenX = if (proj.z <= 0.0f) width - proj.x else proj.x
                    val screenY = if (proj.z <= 0.0f) height - proj.y else proj.y
                    atan2(screenY - centerY, screenX - centerX)
                }

                val cos = cos(angle)
                val sin = sin(angle)
                val cx = centerX + dist * cos
                val cy = centerY + dist * sin
                val baseColor = getEntityColor(entry)
                val color = if (blinkOffscreen) {
                    withAlpha(baseColor, (baseColor.alpha * blinkAlpha).toInt())
                } else {
                    baseColor
                }

                if (currentStyle == TracerStyle.Arc) {
                    val sweep = (sizeOffscreen * 0.9f).coerceIn(8.0f, 60.0f)
                    val stroke = (arcWidth.toFloat() / guiScale).coerceAtLeast(1.0f)
                    val angleDeg = Math.toDegrees(angle.toDouble()).toFloat()
                    event.canvas.addArc(centerX, centerY, dist, stroke, angleDeg - sweep * 0.5f, sweep, true, color)
                } else {
                    drawTriangleIndicator(event.canvas, cx, cy, angle, cos, sin, size, color)
                }

                if (showDistance) {
                    val label = "${sqrt(player.distanceToSqr(entity)).roundToInt()}m"
                    val fontSize = (size * 0.85f).coerceIn(7.0f, 14.0f)
                    val textW = event.textMetrics.getWidth(label, fontSize)
                    val textH = event.textMetrics.getHeight(fontSize)
                    val offset = if (currentStyle == TracerStyle.Arc) {
                        (arcWidth.toFloat() / guiScale) + 6.0f
                    } else {
                        size * 1.35f + 4.0f
                    }
                    val labelDist = dist + offset + maxOf(textW, textH) * 0.35f
                    val textX = (centerX + labelDist * cos - textW * 0.5f)
                        .coerceIn(2.0f, maxOf(2.0f, width - textW - 2.0f))
                    val textY = (centerY + labelDist * sin - textH * 0.5f)
                        .coerceIn(2.0f, maxOf(2.0f, height - textH - 2.0f))
                    event.canvas.addText(label, textX, textY, fontSize, color)
                }

                count2D++
            }
        }
    }

    private fun drawTriangleIndicator(
        canvas: LayerQueue2D.Canvas,
        cx: Float,
        cy: Float,
        angle: Float,
        cos: Float,
        sin: Float,
        size: Float,
        color: Color,
    ) {
        val currentTriangle = triangleStyle
        val textureRef = currentTriangle.textureRef
        if (textureRef == null) {
            val backX = -BACK_RATIO * size
            canvas.addTriangle(
                cx + backX * cos + size * sin, cy + backX * sin - size * cos,
                cx + TIP_RATIO * size * cos, cy + TIP_RATIO * size * sin,
                cx + backX * cos - size * sin, cy + backX * sin + size * cos,
                color,
            )
            return
        }

        val drawW = size * currentTriangle.scaleX
        val drawH = size * currentTriangle.scaleY
        val rotationDegrees = Math.toDegrees(angle.toDouble()).toFloat() + 90.0f
        canvas.addRotatedTexture(
            textureRef,
            cx - drawW * 0.5f,
            cy - drawH * 0.5f,
            drawW,
            drawH,
            0.0f, 0.0f, 1.0f, 1.0f,
            color,
            cx,
            cy,
            rotationDegrees,
        )
    }

    private fun drawCurvedTracer(
        renderer: Renderer3D,
        camPos: Vec3,
        view: Matrix4f,
        invView: Matrix4f,
        startView: Vector3f,
        targetPos: Vec3,
        color: Color,
        width: Float,
    ): Boolean {
        val endView = toViewSpace(camPos, view, targetPos)
        val dist = startView.distance(endView)
        if (!dist.isFinite() || dist <= 1.0e-4f) return false

        val controlDist = (dist * curveStrength.toFloat()).coerceIn(0.6f, 12.0f)
        val ctrlX = startView.x
        val ctrlY = startView.y
        val ctrlZ = startView.z - controlDist

        var prev = Vector3f(startView)
        val curr = Vector3f()
        val clippedA = Vector3f()
        val clippedB = Vector3f()
        var drewAny = false

        for (i in 1..CURVE_SEGMENTS) {
            val t0 = (i - 1).toFloat() / CURVE_SEGMENTS
            val t1 = i.toFloat() / CURVE_SEGMENTS
            val omt = 1.0f - t1
            curr.set(
                omt * omt * startView.x + 2.0f * omt * t1 * ctrlX + t1 * t1 * endView.x,
                omt * omt * startView.y + 2.0f * omt * t1 * ctrlY + t1 * t1 * endView.y,
                omt * omt * startView.z + 2.0f * omt * t1 * ctrlZ + t1 * t1 * endView.z,
            )

            if (clipViewSegment(prev, curr, clippedA, clippedB)) {
                val w0 = camPos + invView.transformPosition(clippedA)
                val w1 = camPos + invView.transformPosition(clippedB)
                val c0 = withAlpha(color, (color.alpha * (0.2f + 0.8f * t0)).toInt())
                val c1 = withAlpha(color, (color.alpha * (0.2f + 0.8f * t1)).toInt())
                renderer.line(w0.x, w0.y, w0.z, w1.x, w1.y, w1.z, c0.rgb, c1.rgb, width)
                drewAny = true
            }
            prev.set(curr)
        }
        return drewAny
    }

    private fun NonNullContext.shouldBeIgnored(entity: Entity): Boolean =
        player.distanceToSqr(entity) > maxDist.toDouble() * maxDist.toDouble() ||
                (!FreeCamera.isEnabled && entity === player) ||
                !entitiesSetting.contains(entity.type) ||
                (ignoreSelf && entity === player) ||
                (ignoreFriends && entity is Player && FriendManager.isFriend(entity)) ||
                (!showInvis && entity.isInvisible) ||
                !isInRenderDistance(entity)

    private fun isInRenderDistance(entity: Entity): Boolean {
        val cam = mc.gameRenderer.mainCamera().position()
        val limit = (mc.options.renderDistance().get() + 1) * 16.0
        return abs(cam.x - entity.x) < limit && abs(cam.z - entity.z) < limit
    }

    private fun NonNullContext.collectRenderEntries(
        camPos: Vec3,
        partialTick: Float,
        requireOnscreen: Boolean = false,
    ): List<RenderEntry> {
        val entries = ArrayList<RenderEntry>()
        val useDistance = distanceColors
        val overrideFriend = useDistance && friendOverride

        for (entity in level.entitiesForRendering()) {
            if (shouldBeIgnored(entity) || (requireOnscreen && !RenderUtils.isEntityInRenderView(entity))) continue
            val pos = entity.getPosition(partialTick)
            val distSq = if (useDistance) distanceToCameraSq(camPos, entity, pos) else 0.0
            val friendOverridden = overrideFriend && entity is Player && FriendManager.isFriend(entity)
            entries.add(RenderEntry(entity, pos, distSq, friendOverridden))
        }

        if (useDistance && entries.size > 1) {
            entries.sortWith(DISTANCE_RENDER_ORDER)
        }

        return entries
    }

    private fun distanceToCameraSq(camPos: Vec3, entity: Entity, pos: Vec3): Double {
        val dx = camPos.x - pos.x
        val dy = camPos.y - (pos.y + entity.getEyeHeight(entity.pose))
        val dz = camPos.z - pos.z
        return dx * dx + dy * dy + dz * dz
    }

    private fun getEntityColor(entry: RenderEntry): Color = when {
        distanceColors -> if (entry.friendOverridden) friendColor else getColorFromDistance(sqrt(entry.distanceSq))

        entry.entity is Player -> if (FriendManager.isFriend(entry.entity)) friendColor else playersColor
        else -> when (entry.entity.type.category) {
            MobCategory.CREATURE -> animalsColor
            MobCategory.WATER_AMBIENT, MobCategory.WATER_CREATURE, MobCategory.UNDERGROUND_WATER_CREATURE, MobCategory.AXOLOTLS -> waterAnimalsColor
            MobCategory.MONSTER -> monstersColor
            MobCategory.AMBIENT -> ambientColor
            else -> miscColor
        }
    }

    private fun getColorFromDistance(distance: Double): Color {
        val percent = distance / DISTANCE_COLOR_RANGE
        if (percent !in 0.0..1.0) return Color(0, 255, 0, 255)
        val r = if (percent < 0.5) 255 else (255 - 255 * (percent - 0.5) / 0.5).toInt()
        val g = if (percent < 0.5) (255 * percent / 0.5).toInt() else 255
        return Color(r.coerceIn(0, 255), g.coerceIn(0, 255), 0, 255)
    }

    private fun withAlpha(color: Color, alpha: Int): Color =
        Color(color.red, color.green, color.blue, alpha.coerceIn(0, 255))

    private fun screenCenterView(): Vector3f {
        val invProj = Matrix4f(Render3DContext.projection).invert()
        if (!invProj.m00().isFinite() || !invProj.m11().isFinite()) return Vector3f(0f, 0f, -START_OFFSET)
        val near = invProj.transform(Vector4f(0f, 0f, 1f, 1f))
        val far = invProj.transform(Vector4f(0f, 0f, 0.01f, 1f))
        if (!near.w.isFinite() || !far.w.isFinite() || abs(near.w) <= 1e-6f || abs(far.w) <= 1e-6f) {
            return Vector3f(0f, 0f, -START_OFFSET)
        }
        near.div(near.w)
        far.div(far.w)
        val dir = Vector3f(far.x - near.x, far.y - near.y, far.z - near.z)
        val len = dir.length()
        if (!len.isFinite() || len <= 1e-4f) return Vector3f(0f, 0f, -START_OFFSET)
        return dir.mul(START_OFFSET / len).add(near.x, near.y, near.z).takeIf { it.z <= CLIP_Z_NEAR }
            ?: Vector3f(0f, 0f, -START_OFFSET)
    }

    private fun toViewSpace(camPos: Vec3, view: Matrix4f, worldPos: Vec3): Vector3f = view.transformPosition(
        (worldPos.x - camPos.x).toFloat(),
        (worldPos.y - camPos.y).toFloat(),
        (worldPos.z - camPos.z).toFloat(),
        Vector3f(),
    )

    private fun clipViewSegment(a: Vector3f, b: Vector3f, outA: Vector3f, outB: Vector3f): Boolean {
        val aVisible = a.z <= CLIP_Z_NEAR
        val bVisible = b.z <= CLIP_Z_NEAR
        if (!aVisible && !bVisible) return false

        outA.set(a)
        outB.set(b)
        if (aVisible && bVisible) return true

        val dz = b.z - a.z
        if (abs(dz) <= 1.0e-6f) return false
        val t = (CLIP_Z_NEAR - a.z) / dz
        val ix = a.x + (b.x - a.x) * t
        val iy = a.y + (b.y - a.y) * t
        if (!aVisible) {
            outA.set(ix, iy, CLIP_Z_NEAR)
        } else {
            outB.set(ix, iy, CLIP_Z_NEAR)
        }
        return true
    }

    private fun clipWorldSegment(
        camPos: Vec3,
        view: Matrix4f,
        invView: Matrix4f,
        startWorld: Vec3,
        endWorld: Vec3,
    ): Pair<Vec3, Vec3>? {
        val aView = toViewSpace(camPos, view, startWorld)
        val bView = toViewSpace(camPos, view, endWorld)
        val outA = Vector3f()
        val outB = Vector3f()
        if (!clipViewSegment(aView, bView, outA, outB)) return null
        val clippedStart = if (aView.z <= CLIP_Z_NEAR) startWorld else camPos + invView.transformPosition(outA)
        val clippedEnd = if (bView.z <= CLIP_Z_NEAR) endWorld else camPos + invView.transformPosition(outB)
        return clippedStart to clippedEnd
    }

    private fun clipToNearPlane(
        camPos: Vec3,
        view: Matrix4f,
        invView: Matrix4f,
        startView: Vector3f,
        target: Vec3
    ): Vec3? {
        val endView = toViewSpace(camPos, view, target)
        if (endView.z <= CLIP_Z_NEAR) return target
        val dz = endView.z - startView.z
        if (abs(dz) <= 1e-6f) return null
        val t = (CLIP_Z_NEAR - startView.z) / dz
        endView.set(
            startView.x + (endView.x - startView.x) * t,
            startView.y + (endView.y - startView.y) * t,
            CLIP_Z_NEAR
        )
        return camPos + invView.transformPosition(endView)
    }

    private operator fun Vec3.plus(offset: Vector3f): Vec3 =
        Vec3(x + offset.x.toDouble(), y + offset.y.toDouble(), z + offset.z.toDouble())

    private fun getAlpha(): Float {
        val elapsedMs = abs((System.nanoTime() - initTimeNanos) / 1_000_000.0) * (blinkOffscreenSpeed / 4.0)
        return (abs((elapsedMs % 1000.0) - 500.0) / 500.0).toFloat()
    }

}
