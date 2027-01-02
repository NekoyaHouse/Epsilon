package com.github.epsilon.graphics.shaders

import com.github.epsilon.assets.resources.ResourceLocationUtils
import com.github.epsilon.graphics.LuminBindGroupLayouts
import com.github.epsilon.graphics.LuminRenderPipelines
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.modules.impl.render.CustomSky
import com.mojang.blaze3d.buffers.Std140Builder
import com.mojang.blaze3d.buffers.Std140SizeCalculator
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.buffers.GpuBufferSlice
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.pipeline.BlendFactor
import com.mojang.renderpearl.api.pipeline.BlendFunction
import com.mojang.renderpearl.api.pipeline.ColorTargetState
import net.minecraft.client.renderer.BindGroupLayouts
import net.minecraft.client.renderer.DynamicGpuDataStorage
import net.minecraft.resources.Identifier
import net.minecraft.util.Util
import java.awt.Color
import java.nio.ByteBuffer
import java.util.*
import kotlin.math.PI

object CustomSkyShader {

    private const val MAX_DELTA_MS = 1_000L

    // 世界空间天空共用循环相位，默认速度 4 时每两分钟完成一个周期。
    private const val WORLD_RADIANS_PER_MS = 2.0 * PI / (120_000.0 * 4.0)
    private const val SCREEN_UNITS_PER_MS = 0.0008
    private const val SCREEN_TIME_WRAP = 65_536.0

    private val SCREEN_VERTEX_SHADER: Identifier = Identifier.withDefaultNamespace("core/screentriangle")
    private val WORLD_VERTEX_SHADER: Identifier = ResourceLocationUtils.getIdentifier("sky/world")
    private val LOCAL_BLEND = BlendFunction(
        BlendFactor.ONE, BlendFactor.ONE_MINUS_SRC_ALPHA,
        BlendFactor.ZERO, BlendFactor.ONE
    )
    private val UNIFORMS_SIZE: Int = Std140SizeCalculator()
        .putVec4()
        .putVec4()
        .putVec4()
        .get()

    private val pipelines: EnumMap<CustomSky.ShaderMode, RenderPipeline> = EnumMap(CustomSky.ShaderMode::class.java)
    private var lastMillis = Util.getMillis()
    private var worldPhase = 0.0
    private var screenTime = 0.0

    fun render(pass: RenderPass) {
        val target = mc.gameRenderer.mainRenderTarget()
        if (target.width <= 0 || target.height <= 0) return

        val now = Util.getMillis()
        val deltaMs = (now - lastMillis).coerceIn(0L, MAX_DELTA_MS)
        lastMillis = now

        val mode = CustomSky.shader
        val time = if (mode.isWorldSpace) {
            worldPhase = (worldPhase + deltaMs * CustomSky.speed * WORLD_RADIANS_PER_MS) % (2.0 * PI)
            worldPhase.toFloat()
        } else {
            screenTime = (screenTime + deltaMs * CustomSky.speed * SCREEN_UNITS_PER_MS) % SCREEN_TIME_WRAP
            screenTime.toFloat()
        }

        val uniforms = writeUniforms(target.width, target.height, time)
        pass.setPipeline(RenderSystem.getCompiledPipeline(getPipeline(mode), pass.activeSubpass()))
        RenderSystem.bindDefaultUniforms(pass)
        pass.setUniform("CustomSky", uniforms)
        if (mode.isWorldSpace) {
            val view = RenderSystem.getModelViewMatrixCopy()
            pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(view))
        }
        pass.draw(3, 1, 0, 0)
    }

    private fun writeUniforms(width: Int, height: Int, time: Float): GpuBufferSlice =
        LuminRenderSystem.writeDynamicUniform(
            "custom_sky",
            "Epsilon Custom Sky UBO",
            UNIFORMS_SIZE,
            4,
            SkyUniforms(CustomSky.color, CustomSky.backgroundColor, width, height, time)
        )

    private fun getPipeline(mode: CustomSky.ShaderMode): RenderPipeline {
        return pipelines.computeIfAbsent(mode) { shaderMode ->
            val name = shaderMode.name.lowercase()
            val colorTarget = if (shaderMode == CustomSky.ShaderMode.Local) {
                ColorTargetState(LOCAL_BLEND)
            } else {
                ColorTargetState.DEFAULT
            }
            val builder = RenderPipeline.builder(LuminRenderPipelines.POST_PROCESSING_SNIPPET)
                .withLocation(ResourceLocationUtils.getIdentifier("pipeline/sky/$name"))
                .withColorTargetState(colorTarget)
                .withVertexShader(if (shaderMode.isWorldSpace) WORLD_VERTEX_SHADER else SCREEN_VERTEX_SHADER)
                .withFragmentShader(ResourceLocationUtils.getIdentifier("sky/$name"))
                .withBindGroupLayout(LuminBindGroupLayouts.CUSTOM_SKY)
            if (shaderMode.isWorldSpace) {
                builder.withBindGroupLayout(BindGroupLayouts.PROJECTION)
                    .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
            }
            builder.build()
        }
    }

    private data class SkyUniforms(
        val red: Float, val green: Float, val blue: Float, val alpha: Float,
        val backgroundRed: Float, val backgroundGreen: Float, val backgroundBlue: Float, val backgroundAlpha: Float,
        val width: Float, val height: Float, val time: Float
    ) : DynamicGpuDataStorage.DynamicGpuData {
        constructor(color: Color, backgroundColor: Color, width: Int, height: Int, time: Float) : this(
            color.red / 255.0f, color.green / 255.0f, color.blue / 255.0f, color.alpha / 255.0f,
            backgroundColor.red / 255.0f, backgroundColor.green / 255.0f,
            backgroundColor.blue / 255.0f, backgroundColor.alpha / 255.0f,
            width.toFloat(), height.toFloat(), time
        )

        override fun write(buffer: ByteBuffer) {
            Std140Builder.intoBuffer(buffer)
                .putVec4(red, green, blue, alpha)
                .putVec4(backgroundRed, backgroundGreen, backgroundBlue, backgroundAlpha)
                .putVec4(width, height, time, 0.0f)
        }
    }

}
