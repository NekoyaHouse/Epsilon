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
import org.joml.Vector4f
import java.awt.Color
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object Tracers : Module("Tracers", Category.RENDER) {

    private enum class TracerStyle {
        Lines,
        Offscreen,
    }

    private enum class Target {
        Head,
        Body,
        Feet,
    }

    private const val INDICATOR_BACK_RATIO = 0.57735026f // 1 / sqrt(3)
    private const val INDICATOR_TIP_RATIO = 1.1547005f   // 2 / sqrt(3)

    private val sgGeneral = settingGroup("General")
    private val sgAppearance = settingGroup("Appearance")
    private val sgColors = settingGroup("Colors")

    // General
    private val entitiesSetting = entityTypeListSetting(
        "Entities",
        listOf(EntityTypes.PLAYER),
    ).group(sgGeneral)
    private val ignoreSelf by boolSetting("Ignore Self", false).group(sgGeneral)
    private val ignoreFriends by boolSetting("Ignore Friends", false).group(sgGeneral)
    private val showInvis by boolSetting("Show Invisible", true).group(sgGeneral)

    // Appearance
    private val style by enumSetting("Style", TracerStyle.Lines).group(sgAppearance)
    private val target by enumSetting(
        "Target",
        Target.Body,
        { style == TracerStyle.Lines },
    ).group(sgAppearance)
    private val stem by boolSetting(
        "Stem",
        true,
        { style == TracerStyle.Lines },
    ).group(sgAppearance)
    private val lineWidth by doubleSetting(
        "Line Width",
        2.0,
        1.0..5.0,
        0.5,
        { style == TracerStyle.Lines },
    ).group(sgAppearance)
    private val maxDist by intSetting("Max Distance", 256, 0..256, 1).group(sgAppearance)
    private val distanceOffscreen by intSetting(
        "Distance Offscreen",
        200,
        0..500,
        1,
        { style == TracerStyle.Offscreen },
    ).group(sgAppearance)
    private val sizeOffscreen by intSetting(
        "Size Offscreen",
        10,
        2..50,
        1,
        { style == TracerStyle.Offscreen },
    ).group(sgAppearance)
    private val blinkOffscreen by boolSetting(
        "Blink Offscreen",
        true,
        { style == TracerStyle.Offscreen },
    ).group(sgAppearance)
    private val blinkOffscreenSpeed by doubleSetting(
        "Blink Offscreen Speed",
        4.0,
        1.0..15.0,
        0.1,
        { style == TracerStyle.Offscreen && blinkOffscreen },
    ).group(sgAppearance)

    // Colors
    private val distance by boolSetting("Distance Colors", false).group(sgColors)
    private val friendOverride by boolSetting(
        "Show Friend Colors",
        true,
        { distance && !ignoreFriends },
    ).group(sgColors)
    private val friendColor by colorSetting(
        "Friend Color",
        Color(48, 255, 0, 127),
        visible = { !ignoreFriends && (!distance || friendOverride) },
    ).group(sgColors)
    private val playersColor by colorSetting(
        "Players Color",
        Color(205, 205, 205, 127),
        visible = { !distance },
    ).group(sgColors)
    private val animalsColor by colorSetting(
        "Animals Color",
        Color(145, 255, 145, 127),
        visible = { !distance },
    ).group(sgColors)
    private val waterAnimalsColor by colorSetting(
        "Water Animals Color",
        Color(145, 145, 255, 127),
        visible = { !distance },
    ).group(sgColors)
    private val monstersColor by colorSetting(
        "Monsters Color",
        Color(255, 145, 145, 127),
        visible = { !distance },
    ).group(sgColors)
    private val ambientColor by colorSetting(
        "Ambient Color",
        Color(75, 75, 75, 127),
        visible = { !distance },
    ).group(sgColors)
    private val miscColor by colorSetting(
        "Misc Color",
        Color(145, 145, 145, 127),
        visible = { !distance },
    ).group(sgColors)

    private var count = 0
    private val initTimeNanos = System.nanoTime()
    private val invProjection = Matrix4f()
    private val invView = Matrix4f()
    private val centerVec = Vector4f()

    override fun getInfo(): String = count.toString()

    init {
        safeEventHandler<Render3DEvent> { event ->
            if (mc.gameRenderer.gameRenderState().guiRenderState.isHudHidden || style != TracerStyle.Lines) {
                if (style == TracerStyle.Lines) count = 0
                return@safeEventHandler
            }

            count = 0
            val center = computeScreenCenter()
            val width = lineWidth.toFloat()
            val partialTick = mc.deltaTracker.getGameTimeDeltaPartialTick(true)

            for (entity in level.entitiesForRendering()) {
                if (shouldBeIgnored(entity)) continue

                val color = getEntityColor(entity)
                val pos = entity.getPosition(partialTick)
                val height = entity.boundingBox.maxY - entity.boundingBox.minY
                val targetY = when (target) {
                    Target.Head -> pos.y + height
                    Target.Body -> pos.y + height * 0.5
                    Target.Feet -> pos.y
                }

                event.renderer.line(center.x, center.y, center.z, pos.x, targetY, pos.z, color, width)
                if (stem) {
                    event.renderer.line(pos.x, pos.y, pos.z, pos.x, pos.y + height, pos.z, color, width)
                }

                count++
            }
        }

        safeEventHandler<Render2DEvent.Level> { event ->
            if (mc.gameRenderer.gameRenderState().guiRenderState.isHudHidden || style != TracerStyle.Offscreen) {
                if (style == TracerStyle.Offscreen) count = 0
                return@safeEventHandler
            }

            count = 0
            val screenWidth = LuminRenderSystem.getScaledWidth()
            val screenHeight = LuminRenderSystem.getScaledHeight()
            val centerX = screenWidth * 0.5f
            val centerY = screenHeight * 0.5f
            val guiScale = maxOf(1.0f, LuminRenderSystem.getGuiScale().toFloat())
            val indicatorDist = distanceOffscreen.toFloat() / guiScale
            val indicatorSize = sizeOffscreen.toFloat() / guiScale
            val backX = -INDICATOR_BACK_RATIO * indicatorSize
            val tipX = INDICATOR_TIP_RATIO * indicatorSize
            val partialTick = mc.deltaTracker.getGameTimeDeltaPartialTick(true)
            val blinkAlpha = if (blinkOffscreen) getAlpha() else 1.0f
            val canvas = event.canvas

            for (entity in level.entitiesForRendering()) {
                if (shouldBeIgnored(entity)) continue

                val projected = WorldToScreen.calcWorld2ScreenRaw(entity.getPosition(partialTick))
                if (!projected.x.isFinite() || !projected.y.isFinite() || !projected.z.isFinite()) continue

                if (projected.z >= Camera.PROJECTION_Z_NEAR &&
                    projected.x > 0.0f && projected.x < screenWidth &&
                    projected.y > 0.0f && projected.y < screenHeight
                ) {
                    continue
                }

                var screenX = projected.x
                var screenY = projected.y

                if (projected.z <= 0.0f) {
                    screenX = screenWidth - screenX
                    screenY = screenHeight - screenY
                }

                val angleRad = atan2(screenY - centerY, screenX - centerX)
                val cos = cos(angleRad)
                val sin = sin(angleRad)

                val indicatorX = centerX + indicatorDist * cos
                val indicatorY = centerY + indicatorDist * sin

                val x0 = indicatorX + backX * cos + indicatorSize * sin
                val y0 = indicatorY + backX * sin - indicatorSize * cos
                val x1 = indicatorX + tipX * cos
                val y1 = indicatorY + tipX * sin
                val x2 = indicatorX + backX * cos - indicatorSize * sin
                val y2 = indicatorY + backX * sin + indicatorSize * cos

                val baseColor = getEntityColor(entity)
                val finalColor = if (blinkOffscreen) {
                    Color(
                        baseColor.red,
                        baseColor.green,
                        baseColor.blue,
                        (baseColor.alpha * blinkAlpha).toInt().coerceIn(0, 255),
                    )
                } else {
                    baseColor
                }

                canvas.addTriangle(x0, y0, x1, y1, x2, y2, finalColor)
                count++
            }
        }
    }

    private fun NonNullContext.shouldBeIgnored(entity: Entity): Boolean {
        if (player.distanceToSqr(entity) > maxDist.toDouble() * maxDist.toDouble()) return true
        if (!FreeCamera.isEnabled && entity === player) return true
        if (!entitiesSetting.contains(entity.type)) return true
        if (ignoreSelf && entity === player) return true
        if (ignoreFriends && entity is Player && FriendManager.isFriend(entity)) return true
        if (!showInvis && entity.isInvisible) return true
        if (!RenderUtils.isEntityInRenderView(entity)) return true
        return false
    }

    private fun getEntityColor(entity: Entity): Color {
        if (distance) {
            return if (friendOverride && entity is Player && FriendManager.isFriend(entity)) {
                friendColor
            } else {
                getColorFromDistance(entity)
            }
        }

        if (entity is Player) {
            return if (FriendManager.isFriend(entity)) friendColor else playersColor
        }

        return when (entity.type.category) {
            MobCategory.CREATURE -> animalsColor
            MobCategory.WATER_AMBIENT,
            MobCategory.WATER_CREATURE,
            MobCategory.UNDERGROUND_WATER_CREATURE,
            MobCategory.AXOLOTLS -> waterAnimalsColor
            MobCategory.MONSTER -> monstersColor
            MobCategory.AMBIENT -> ambientColor
            else -> miscColor
        }
    }

    private fun getColorFromDistance(entity: Entity): Color {
        val cameraPos = mc.gameRenderer.mainCamera().position()
        val dx = cameraPos.x - entity.x
        val dy = cameraPos.y - (entity.y + entity.getEyeHeight(entity.pose))
        val dz = cameraPos.z - entity.z
        val dist = sqrt(dx * dx + dy * dy + dz * dz)
        val percent = dist / 60.0

        if (percent !in 0.0..1.0) {
            return Color(0, 255, 0, 255)
        }

        val r: Int
        val g: Int
        if (percent < 0.5) {
            r = 255
            g = (255.0 * percent / 0.5).toInt()
        } else {
            g = 255
            r = 255 - (255.0 * (percent - 0.5) / 0.5).toInt()
        }

        return Color(r.coerceIn(0, 255), g.coerceIn(0, 255), 0, 255)
    }

    private fun computeScreenCenter(): Vec3 {
        val camera = mc.gameRenderer.mainCamera()
        val cameraPos = camera.position()
        val cameraState = mc.gameRenderer.gameRenderState().levelRenderState.cameraRenderState

        invProjection.set(Render3DContext.projection).invert()
        invView.set(cameraState.viewRotationMatrix).invert()

        val ndc = centerVec.set(0.0f, 0.0f, 0.5f, 1.0f)
        invProjection.transform(ndc)
        if (!invProjection.m00().isFinite() || !invProjection.m11().isFinite() ||
            !invProjection.m22().isFinite() || !invProjection.m33().isFinite() ||
            !ndc.w.isFinite() || abs(ndc.w) <= 1.0e-6f
        ) {
            val forward = camera.forwardVector()
            return Vec3(
                cameraPos.x + forward.x().toDouble(),
                cameraPos.y + forward.y().toDouble(),
                cameraPos.z + forward.z().toDouble(),
            )
        }

        ndc.div(ndc.w)
        invView.transform(ndc)
        return Vec3(
            cameraPos.x + ndc.x.toDouble(),
            cameraPos.y + ndc.y.toDouble(),
            cameraPos.z + ndc.z.toDouble(),
        )
    }

    private fun getAlpha(): Float {
        val speed = blinkOffscreenSpeed / 4.0
        val elapsedMs = (System.nanoTime() - initTimeNanos) / 1_000_000.0
        val duration = abs(elapsedMs) * speed
        return (abs((duration % 1000.0) - 500.0) / 500.0).toFloat()
    }

}
