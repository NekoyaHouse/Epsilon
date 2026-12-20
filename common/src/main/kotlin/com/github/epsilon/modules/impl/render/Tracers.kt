package com.github.epsilon.modules.impl.render

import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.Render2DEvent
import com.github.epsilon.events.impl.Render3DEvent
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.render3d.Render3DContext
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.render.RenderUtils
import com.github.epsilon.kernel.render.WorldToScreen
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.group
import net.minecraft.client.Camera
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

    private enum class TracerStyle {
        Lines,
        Offscreen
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
    private val target by enumSetting("Target", Target.Body, { style == TracerStyle.Lines }).group(sgAppearance)
    private val stem by boolSetting("Stem", true, { style == TracerStyle.Lines }).group(sgAppearance)
    private val lineWidth by doubleSetting("Line Width", 2.0, 1.0..5.0, 0.5, { style == TracerStyle.Lines }).group(
        sgAppearance
    )
    private val showOffscreen by boolSetting("Show Offscreen", true, { style == TracerStyle.Lines }).group(sgAppearance)
    private val maxDist by intSetting("Max Distance", 256, 0..256, 1).group(sgAppearance)
    private val distanceOffscreen by intSetting(
        "Distance Offscreen",
        200,
        0..500,
        1,
        { style == TracerStyle.Offscreen }).group(sgAppearance)
    private val sizeOffscreen by intSetting("Size Offscreen", 10, 2..50, 1, { style == TracerStyle.Offscreen }).group(
        sgAppearance
    )
    private val blinkOffscreen by boolSetting("Blink Offscreen", true, { style == TracerStyle.Offscreen }).group(
        sgAppearance
    )
    private val blinkOffscreenSpeed by doubleSetting(
        "Blink Offscreen Speed",
        4.0,
        1.0..15.0,
        0.1,
        { style == TracerStyle.Offscreen && blinkOffscreen }).group(sgAppearance)

    // Colors
    private val distance by boolSetting("Distance Colors", false).group(sgColors)
    private val friendOverride by boolSetting(
        "Show Friend Colors",
        true,
        { distance && !ignoreFriends }).group(sgColors)
    private val friendColor by colorSetting(
        "Friend Color",
        Color(48, 255, 0, 127),
        visible = { !ignoreFriends && (!distance || friendOverride) }).group(sgColors)
    private val playersColor by colorSetting("Players Color", Color(205, 205, 205, 127), visible = { !distance }).group(
        sgColors
    )
    private val animalsColor by colorSetting("Animals Color", Color(145, 255, 145, 127), visible = { !distance }).group(
        sgColors
    )
    private val waterAnimalsColor by colorSetting(
        "Water Animals Color",
        Color(145, 145, 255, 127),
        visible = { !distance }).group(sgColors)
    private val monstersColor by colorSetting(
        "Monsters Color",
        Color(255, 145, 145, 127),
        visible = { !distance }).group(sgColors)
    private val ambientColor by colorSetting("Ambient Color", Color(75, 75, 75, 127), visible = { !distance }).group(
        sgColors
    )
    private val miscColor by colorSetting("Misc Color", Color(145, 145, 145, 127), visible = { !distance }).group(
        sgColors
    )

    private var count = 0
    private val initTimeNanos = System.nanoTime()

    override fun getInfo(): String = count.toString()

    init {
        safeEventHandler<Render3DEvent> { event ->
            if (mc.gameRenderer.gameRenderState().guiRenderState.isHudHidden || style != TracerStyle.Lines) {
                if (style == TracerStyle.Lines) count = 0
                return@safeEventHandler
            }

            count = 0
            val camPos = mc.gameRenderer.mainCamera().position()
            val view = mc.gameRenderer.gameRenderState().levelRenderState.cameraRenderState.viewRotationMatrix
            val invView = Matrix4f(view).invert()
            val startView = screenCenterView()
            val start = camPos + invView.transformPosition(startView, Vector3f())
            val width = lineWidth.toFloat()
            val partialTick = mc.deltaTracker.getGameTimeDeltaPartialTick(true)

            for (entity in level.entitiesForRendering()) {
                if (shouldBeIgnored(entity) || (!showOffscreen && !RenderUtils.isEntityInRenderView(entity))) continue

                val color = getEntityColor(entity)
                val pos = entity.getPosition(partialTick)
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

                val end = clipToNearPlane(camPos, view, invView, startView, targetPos) ?: continue
                event.renderer.line(start, end, color, width)
                if (stem) event.renderer.line(pos.x, pos.y, pos.z, pos.x, pos.y + height, pos.z, color, width)
                count++
            }
        }

        safeEventHandler<Render2DEvent.Level> { event ->
            if (mc.gameRenderer.gameRenderState().guiRenderState.isHudHidden || style != TracerStyle.Offscreen) {
                if (style == TracerStyle.Offscreen) count = 0
                return@safeEventHandler
            }

            count = 0
            val width = LuminRenderSystem.getScaledWidth()
            val height = LuminRenderSystem.getScaledHeight()
            val centerX = width * 0.5f
            val centerY = height * 0.5f
            val guiScale = maxOf(1.0f, LuminRenderSystem.getGuiScale().toFloat())
            val dist = distanceOffscreen.toFloat() / guiScale
            val size = sizeOffscreen.toFloat() / guiScale
            val partialTick = mc.deltaTracker.getGameTimeDeltaPartialTick(true)
            val blinkAlpha = if (blinkOffscreen) getAlpha() else 1.0f

            for (entity in level.entitiesForRendering()) {
                if (shouldBeIgnored(entity)) continue

                val proj = WorldToScreen.calcWorld2ScreenRaw(entity.getPosition(partialTick))
                if (!proj.x.isFinite() || !proj.y.isFinite() || !proj.z.isFinite()) continue
                if (proj.z >= Camera.PROJECTION_Z_NEAR && proj.x in 0.0f..width && proj.y in 0.0f..height) continue

                val screenX = if (proj.z <= 0.0f) width - proj.x else proj.x
                val screenY = if (proj.z <= 0.0f) height - proj.y else proj.y
                val angle = atan2(screenY - centerY, screenX - centerX)
                val cos = cos(angle)
                val sin = sin(angle)

                val cx = centerX + dist * cos
                val cy = centerY + dist * sin
                val backX = -BACK_RATIO * size
                val baseColor = getEntityColor(entity)
                val color = if (blinkOffscreen) {
                    Color(
                        baseColor.red,
                        baseColor.green,
                        baseColor.blue,
                        (baseColor.alpha * blinkAlpha).toInt().coerceIn(0, 255)
                    )
                } else baseColor

                event.canvas.addTriangle(
                    cx + backX * cos + size * sin, cy + backX * sin - size * cos,
                    cx + TIP_RATIO * size * cos, cy + TIP_RATIO * size * sin,
                    cx + backX * cos - size * sin, cy + backX * sin + size * cos,
                    color,
                )
                count++
            }
        }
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

    private fun getEntityColor(entity: Entity): Color = when {
        distance -> if (friendOverride && entity is Player && FriendManager.isFriend(entity)) friendColor else getColorFromDistance(
            entity
        )

        entity is Player -> if (FriendManager.isFriend(entity)) friendColor else playersColor
        else -> when (entity.type.category) {
            MobCategory.CREATURE -> animalsColor
            MobCategory.WATER_AMBIENT, MobCategory.WATER_CREATURE, MobCategory.UNDERGROUND_WATER_CREATURE, MobCategory.AXOLOTLS -> waterAnimalsColor
            MobCategory.MONSTER -> monstersColor
            MobCategory.AMBIENT -> ambientColor
            else -> miscColor
        }
    }

    private fun getColorFromDistance(entity: Entity): Color {
        val cam = mc.gameRenderer.mainCamera().position()
        val percent = sqrt(
            (cam.x - entity.x).pow(2) + (cam.y - entity.y - entity.getEyeHeight(entity.pose)).pow(2) + (cam.z - entity.z).pow(
                2
            )
        ) / 60.0
        if (percent !in 0.0..1.0) return Color(0, 255, 0, 255)
        val r = if (percent < 0.5) 255 else (255 - 255 * (percent - 0.5) / 0.5).toInt()
        val g = if (percent < 0.5) (255 * percent / 0.5).toInt() else 255
        return Color(r.coerceIn(0, 255), g.coerceIn(0, 255), 0, 255)
    }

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

    private fun clipToNearPlane(
        camPos: Vec3,
        view: Matrix4f,
        invView: Matrix4f,
        startView: Vector3f,
        target: Vec3
    ): Vec3? {
        val endView = view.transformPosition(
            (target.x - camPos.x).toFloat(),
            (target.y - camPos.y).toFloat(),
            (target.z - camPos.z).toFloat(),
            Vector3f(),
        )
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
