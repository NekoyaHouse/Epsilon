package com.github.epsilon.kernel.render.effect

import com.github.epsilon.assets.resources.TextureStorage
import com.github.epsilon.graphics.render3d.MeshBuilder
import com.github.epsilon.graphics.render3d.MeshRenderer
import com.github.epsilon.graphics.render3d.Render3DPipelines
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.kernel.render.ColorUtils
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import net.minecraft.client.Camera
import net.minecraft.util.Mth
import net.minecraft.world.entity.LivingEntity
import java.awt.Color
import kotlin.math.PI
import kotlin.math.sin

object CaptureMarkESP {

    enum class Position {
        Body,
        Head,
    }

    private val mesh: MeshBuilder by lazy { MeshBuilder(Render3DPipelines.WORLD_TEXTURED) }

    fun render(
        poseStack: PoseStack,
        target: LivingEntity,
        espSize: Double,
        rotSpeed: Double,
        waveSpeed: Double,
        color1: Color,
        color2: Color,
        position: Position = Position.Body,
    ) {
        val timeSeconds = System.nanoTime() * 1.0E-9
        val rotation = (-((timeSeconds * rotSpeed * 60.0) % 360.0)).toFloat()

        val camera: Camera = mc.gameRenderer.mainCamera()
        val cameraPos = camera.position()
        val tickDelta = mc.deltaTracker.getGameTimeDeltaPartialTick(true)
        val ex = Mth.lerp(tickDelta.toDouble(), target.xOld, target.x) - cameraPos.x
        val ey = Mth.lerp(tickDelta.toDouble(), target.yOld, target.y) - cameraPos.y
        val ez = Mth.lerp(tickDelta.toDouble(), target.zOld, target.z) - cameraPos.z

        val size = espSize.toFloat() * 0.5f
        val yOffset = when (position) {
            Position.Body -> target.bbHeight * 0.5
            Position.Head -> target.eyeHeight.toDouble()
        }

        poseStack.pushPose()
        poseStack.translate(ex, ey + yOffset, ez)
        poseStack.rotateDegrees(Axis.YP, -camera.yRot())
        poseStack.rotateDegrees(Axis.XP, camera.xRot())
        poseStack.rotateDegrees(Axis.ZP, rotation)

        val matrix = poseStack.last().pose()

        val c1 = getColorForProgress(0f, waveSpeed, color1, color2, timeSeconds)
        val c2 = getColorForProgress(0.25f, waveSpeed, color1, color2, timeSeconds)
        val c3 = getColorForProgress(0.5f, waveSpeed, color1, color2, timeSeconds)
        val c4 = getColorForProgress(0.75f, waveSpeed, color1, color2, timeSeconds)

        mesh.begin(worldSpace = false)
        mesh.quad(
            mesh.vec3(matrix, -size, -size, 0f).vec2(0f, 0f).color(c1).next(),
            mesh.vec3(matrix, -size, size, 0f).vec2(0f, 1f).color(c2).next(),
            mesh.vec3(matrix, size, size, 0f).vec2(1f, 1f).color(c3).next(),
            mesh.vec3(matrix, size, -size, 0f).vec2(1f, 0f).color(c4).next(),
        )
        MeshRenderer.begin()
            .pipeline(Render3DPipelines.WORLD_TEXTURED)
            .mesh(mesh)
            .texture("u_Texture", TextureStorage.TARGET)
            .end()

        poseStack.popPose()
    }

    private fun getColorForProgress(
        progress: Float,
        waveSpeed: Double,
        color1: Color,
        color2: Color,
        timeSeconds: Double,
    ): Color {
        var wave = sin((progress * PI * 2.0) + (timeSeconds * waveSpeed)).toFloat()
        wave = (wave + 1f) / 2f
        return ColorUtils.interpolateColor(color1, color2, wave)
    }

}
