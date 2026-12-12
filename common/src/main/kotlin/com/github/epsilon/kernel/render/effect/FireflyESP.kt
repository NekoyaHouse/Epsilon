package com.github.epsilon.kernel.render.effect

import com.github.epsilon.graphics.render3d.MeshBuilder
import com.github.epsilon.graphics.render3d.MeshRenderer
import com.github.epsilon.graphics.render3d.Render3DPipelines
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.render.ColorUtils
import com.github.epsilon.kernel.render.animation.Easing
import com.mojang.blaze3d.vertex.PoseStack
import net.minecraft.client.Camera
import net.minecraft.util.Mth
import net.minecraft.world.entity.LivingEntity
import java.awt.Color
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

object FireflyESP {
    enum class ColorMode {
        Solid,
        Blend,
        Rainbow
    }

    private const val STREAM_COUNT = 3
    private const val STREAM_PHASE_RAD = (Math.PI * 2.0) / STREAM_COUNT
    private const val DEG_TO_RAD = Math.PI / 180.0

    private val trailMesh: MeshBuilder by lazy { MeshBuilder(Render3DPipelines.WORLD_FIREFLY_TRAIL) }
    private val orbMesh: MeshBuilder by lazy { MeshBuilder(Render3DPipelines.WORLD_FIREFLY_ORB) }

    context(nn: NonNullContext)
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
        rainbowBrightness: Double
    ) {
        val canSee = nn.player.hasLineOfSight(target)

        val camera: Camera = mc.gameRenderer.mainCamera()
        val cameraPos = camera.position()
        val tickDelta = mc.deltaTracker.getGameTimeDeltaPartialTick(true)

        val centerX = Mth.lerp(tickDelta.toDouble(), target.xOld, target.x) - cameraPos.x
        val centerY = Mth.lerp(tickDelta.toDouble(), target.yOld, target.y) - cameraPos.y + target.bbHeight * 0.5
        val centerZ = Mth.lerp(tickDelta.toDouble(), target.zOld, target.z) - cameraPos.z
        val iAge = (target.tickCount - 1).toDouble() + tickDelta.toDouble()

        val left = camera.leftVector()
        val up = camera.upVector()
        val rightX = -left.x().toDouble()
        val rightY = -left.y().toDouble()
        val rightZ = -left.z().toDouble()
        val upX = up.x().toDouble()
        val upY = up.y().toDouble()
        val upZ = up.z().toDouble()

        val trailPipeline = if (canSee) {
            Render3DPipelines.WORLD_FIREFLY_TRAIL_DEPTH
        } else {
            Render3DPipelines.WORLD_FIREFLY_TRAIL
        }
        val orbPipeline = if (canSee) {
            Render3DPipelines.WORLD_FIREFLY_ORB_DEPTH
        } else {
            Render3DPipelines.WORLD_FIREFLY_ORB
        }

        val trailSpanTicks = espLength.toDouble() / 1.5
        val segments = (espLength * 3).coerceIn(48, 180)
        val orbitRadius = target.bbWidth.toDouble() * 1.15
        val angularSpeedH = factor.toDouble() * DEG_TO_RAD
        val angularSpeedV = 2.5 * amplitude * DEG_TO_RAD
        val verticalScale = 1.0 / shaking

        val ageF = iAge.toFloat()
        val mixF = colorMix.toFloat()
        val speedF = colorSpeed.toFloat()
        val rainbowSpeedF = rainbowSpeed.toFloat()
        val rainbowSatF = rainbowSaturation.toFloat()
        val rainbowBriF = rainbowBrightness.toFloat()

        trailMesh.begin(worldSpace = false)
        trailMesh.ensureCapacity(STREAM_COUNT * (segments + 1) * 2, STREAM_COUNT * segments * 6)

        orbMesh.begin(worldSpace = false)
        orbMesh.ensureCapacity(STREAM_COUNT * 4, STREAM_COUNT * 6)

        for (j in 0 until STREAM_COUNT) {
            val streamAngleOffset = j * STREAM_PHASE_RAD
            val streamVerticalPhase = j * STREAM_PHASE_RAD

            var prevLeft = -1
            var prevRight = -1
            var lastSideX = upX
            var lastSideY = upY
            var lastSideZ = upZ

            var headX = centerX
            var headY = centerY
            var headZ = centerZ
            var headColor = color

            for (k in 0..segments) {
                val progress = k.toFloat() / segments.toFloat()
                val sampleTime = iAge - (1.0 - progress.toDouble()) * trailSpanTicks

                val hAngle = sampleTime * angularSpeedH + streamAngleOffset
                val vAngle = sampleTime * angularSpeedV + streamVerticalPhase

                val cosH = cos(hAngle)
                val sinH = sin(hAngle)

                val px = centerX + cosH * orbitRadius
                val py = centerY + sin(vAngle) * verticalScale
                val pz = centerZ + sinH * orbitRadius

                // 精确解析切线 dP/dt
                val tx = -sinH * orbitRadius * angularSpeedH
                val ty = cos(vAngle) * verticalScale * angularSpeedV
                val tz = cosH * orbitRadius * angularSpeedH

                // 视线向量 V = -P（相对相机原点），side = normalize(V × T) 使丝带始终面向相机
                var sx = (-py) * tz - (-pz) * ty
                var sy = (-pz) * tx - (-px) * tz
                var sz = (-px) * ty - (-py) * tx
                val sLenSq = sx * sx + sy * sy + sz * sz
                if (sLenSq > 1e-8) {
                    val invLen = 1.0 / sqrt(sLenSq)
                    sx *= invLen
                    sy *= invLen
                    sz *= invLen
                    if (k > 0 && sx * lastSideX + sy * lastSideY + sz * lastSideZ < 0.0) {
                        sx = -sx
                        sy = -sy
                        sz = -sz
                    }
                    lastSideX = sx
                    lastSideY = sy
                    lastSideZ = sz
                } else {
                    sx = lastSideX
                    sy = lastSideY
                    sz = lastSideZ
                }

                val easedWidth = Easing.SMOOTH_STEP.function.apply(progress).pow(0.65f)
                val halfWidth = Mth.lerp(easedWidth, 0.045f, 0.24f).toDouble()

                val resolved = resolveColor(
                    ageF,
                    progress,
                    j,
                    colorMode,
                    color,
                    secondColor,
                    mixF,
                    speedF,
                    rainbowSpeedF,
                    rainbowSatF,
                    rainbowBriF,
                )

                val r = resolved.red
                val g = resolved.green
                val b = resolved.blue
                val a = resolved.alpha

                val ox = sx * halfWidth
                val oy = sy * halfWidth
                val oz = sz * halfWidth

                val leftIdx = trailMesh
                    .vec3(px - ox, py - oy, pz - oz)
                    .vec2(progress, -1.0f)
                    .color(r, g, b, a)
                    .next()
                val rightIdx = trailMesh
                    .vec3(px + ox, py + oy, pz + oz)
                    .vec2(progress, 1.0f)
                    .color(r, g, b, a)
                    .next()

                if (k > 0) {
                    trailMesh.quad(prevLeft, prevRight, rightIdx, leftIdx)
                }

                prevLeft = leftIdx
                prevRight = rightIdx

                if (k == segments) {
                    headX = px
                    headY = py
                    headZ = pz
                    headColor = resolved
                }
            }

            // 头部光球
            val pulse = ((sin(iAge * 0.22 + streamVerticalPhase) + 1.0) * 0.5).toFloat()
            val orbRadius = 0.30 + 0.025 * (pulse - 0.5)
            val coreRadius = 0.34f
            val glowGain = 1.05f

            val rx = rightX * orbRadius
            val ry = rightY * orbRadius
            val rz = rightZ * orbRadius
            val ux = upX * orbRadius
            val uy = upY * orbRadius
            val uz = upZ * orbRadius

            val hr = headColor.red
            val hg = headColor.green
            val hb = headColor.blue
            val ha = headColor.alpha

            val v0 = orbMesh
                .vec3(headX - rx + ux, headY - ry + uy, headZ - rz + uz)
                .vec2(-1.0f, 1.0f)
                .color(hr, hg, hb, ha)
                .vec4(1.0f, pulse, coreRadius, glowGain)
                .next()
            val v1 = orbMesh
                .vec3(headX + rx + ux, headY + ry + uy, headZ + rz + uz)
                .vec2(1.0f, 1.0f)
                .color(hr, hg, hb, ha)
                .vec4(1.0f, pulse, coreRadius, glowGain)
                .next()
            val v2 = orbMesh
                .vec3(headX + rx - ux, headY + ry - uy, headZ + rz - uz)
                .vec2(1.0f, -1.0f)
                .color(hr, hg, hb, ha)
                .vec4(1.0f, pulse, coreRadius, glowGain)
                .next()
            val v3 = orbMesh
                .vec3(headX - rx - ux, headY - ry - uy, headZ - rz - uz)
                .vec2(-1.0f, -1.0f)
                .color(hr, hg, hb, ha)
                .vec4(1.0f, pulse, coreRadius, glowGain)
                .next()

            orbMesh.quad(v0, v1, v2, v3)
        }

        MeshRenderer.begin().pipeline(trailPipeline).mesh(trailMesh, stack).end()
        MeshRenderer.begin().pipeline(orbPipeline).mesh(orbMesh, stack).end()
    }

    private fun resolveColor(
        age: Float,
        progress: Float,
        ringIndex: Int,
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
