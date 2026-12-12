package com.github.epsilon.kernel.render.effect

import com.github.epsilon.assets.resources.TextureStorage
import com.github.epsilon.graphics.render3d.MeshBuilder
import com.github.epsilon.graphics.render3d.MeshRenderer
import com.github.epsilon.graphics.render3d.Render3DPipelines
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.kernel.render.ColorUtils
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import net.minecraft.client.Camera
import net.minecraft.util.Mth
import net.minecraft.world.entity.LivingEntity
import java.awt.Color
import kotlin.math.cos
import kotlin.math.sin

object FireflyESP {
    enum class ColorMode {
        Solid,
        Blend,
        Rainbow
    }

    private val mesh: MeshBuilder by lazy { MeshBuilder(Render3DPipelines.WORLD_TEXTURED_ADDITIVE) }

    fun render(
        stack: PoseStack,
        target: LivingEntity,
        espLength: Int,
        factor: Int,
        shaking: Double,
        amplitude: Double,
        color: Color,
        colorMode: ColorMode,
        secondColor: Color,
        colorMix: Double,
        colorSpeed: Double,
        rainbowSpeed: Double,
        rainbowSaturation: Double,
        rainbowBrightness: Double,
    ) {
        runSafe {
            val canSee = player.hasLineOfSight(target)

            val camera: Camera = mc.gameRenderer.mainCamera()
            val tickDelta = mc.deltaTracker.getGameTimeDeltaPartialTick(true)

            val tPosX = Mth.lerp(tickDelta.toDouble(), target.xOld, target.x) - camera.position().x
            val tPosY = Mth.lerp(tickDelta.toDouble(), target.yOld, target.y) - camera.position().y
            val tPosZ = Mth.lerp(tickDelta.toDouble(), target.zOld, target.z) - camera.position().z
            val iAge = (target.tickCount - 1).toFloat() + tickDelta

            val pipeline = if (canSee) {
                Render3DPipelines.WORLD_TEXTURED_ADDITIVE_DEPTH
            } else {
                Render3DPipelines.WORLD_TEXTURED_ADDITIVE
            }
            mesh.begin(worldSpace = false)

            for (j in 0 until 3) {
                for (i in 0..espLength) {
                    val radians =
                        Math.toRadians((((i.toFloat() / 1.5f + iAge) * factor + (j * 120)) % (factor * 360)).toDouble())
                    val sinQuad = sin(Math.toRadians((iAge * 2.5f + i * (j + 1)).toDouble()) * amplitude) / shaking

                    val offset = i.toFloat() / espLength.toFloat()

                    stack.pushPose()
                    stack.translate(
                        tPosX + cos(radians) * target.bbWidth,
                        tPosY + target.bbHeight * 0.5 + sinQuad,
                        tPosZ + sin(radians) * target.bbWidth
                    )
                    stack.rotateDegrees(Axis.YP, -camera.yRot())
                    stack.rotateDegrees(Axis.XP, camera.xRot())

                    val matrix = stack.last().pose()
                    val scale = maxOf(0.24f * offset, 0.2f)

                    val renderColor = resolveColor(
                        iAge,
                        i,
                        j,
                        espLength,
                        colorMode,
                        color,
                        secondColor,
                        colorMix.toFloat(),
                        colorSpeed.toFloat(),
                        rainbowSpeed.toFloat(),
                        rainbowSaturation.toFloat(),
                        rainbowBrightness.toFloat()
                    ).rgb

                    mesh.ensureQuadCapacity()
                    mesh.quad(
                        mesh.vec3(matrix, -scale, scale, 0f).vec2(0f, 1f).color(renderColor).next(),
                        mesh.vec3(matrix, scale, scale, 0f).vec2(1f, 1f).color(renderColor).next(),
                        mesh.vec3(matrix, scale, -scale, 0f).vec2(1f, 0f).color(renderColor).next(),
                        mesh.vec3(matrix, -scale, -scale, 0f).vec2(0f, 0f).color(renderColor).next(),
                    )

                    stack.popPose()
                }
            }

            MeshRenderer.begin()
                .pipeline(pipeline)
                .mesh(mesh)
                .texture("u_Texture", TextureStorage.FIREFLY)
                .end()
        }
    }

    private fun resolveColor(
        age: Float,
        index: Int,
        ringIndex: Int,
        espLength: Int,
        mode: ColorMode,
        primaryColor: Color,
        secondaryColor: Color,
        mixAmount: Float,
        blendSpeed: Float,
        rainbowSpeed: Float,
        rainbowSaturation: Float,
        rainbowBrightness: Float,
    ): Color {
        val clampedMix = mixAmount.coerceIn(0.0f, 1.0f)
        val progress = if (espLength <= 0) 0.0f else index.toFloat() / espLength.toFloat()

        return when (mode) {
            ColorMode.Blend -> {
                val wave =
                    (Mth.sin(((age * blendSpeed * 0.25f) + (progress * 6.2831855f) + ringIndex).toDouble()) + 1.0f) * 0.5f
                val blendProgress = (wave * clampedMix).coerceIn(0.0f, 1.0f)
                ColorUtils.interpolateColor(primaryColor, secondaryColor, blendProgress)
            }

            ColorMode.Rainbow -> {
                val hue = Mth.frac((age * 0.01f * rainbowSpeed) + progress + ringIndex * 0.17f)
                val rainbow = Color.getHSBColor(
                    hue,
                    rainbowSaturation.coerceIn(0.0f, 1.0f),
                    rainbowBrightness.coerceIn(0.0f, 1.0f)
                )
                Color(rainbow.red, rainbow.green, rainbow.blue, primaryColor.alpha)
            }

            ColorMode.Solid -> primaryColor
        }
    }
}
