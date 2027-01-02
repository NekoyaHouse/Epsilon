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
import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.pipeline.TextureTarget
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.buffers.GpuBufferSlice
import com.mojang.renderpearl.api.commands.CommandEncoder
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.pipeline.ColorTargetState
import com.mojang.renderpearl.api.textures.FilterMode
import net.minecraft.client.renderer.BindGroupLayouts
import net.minecraft.client.renderer.DynamicGpuDataStorage
import net.minecraft.client.renderer.RenderPassLayouts
import net.minecraft.resources.Identifier
import net.minecraft.util.Util
import java.awt.Color
import java.nio.ByteBuffer
import java.util.*
import kotlin.math.PI

object CustomSkyShader {

    // 世界空间天空共用循环相位，默认速度 4 时每两分钟完成一个周期。
    private const val RADIANS_PER_MS = 2.0 * PI / (120_000.0 * 4.0)
    private val VERTEX_SHADER: Identifier = Identifier.withDefaultNamespace("core/screentriangle")
    private val WORLD_VERTEX_SHADER = ResourceLocationUtils.getIdentifier("custom_sky_world")
    private val UNIFORMS_SIZE: Int = Std140SizeCalculator()
        .putVec4()
        .putVec4()
        .putVec4()
        .get()

    private val pipelines: EnumMap<CustomSky.ShaderMode, RenderPipeline> = EnumMap(CustomSky.ShaderMode::class.java)
    private var input: TextureTarget? = null
    private var lastSkyMillis = Util.getMillis()
    private var skyPhase = 0.0

    fun renderWorldSky(pass: RenderPass) {
        // 累积相位，避免调整速度或暂停时天空跳变。
        val now = Util.getMillis()
        val delta = (now - lastSkyMillis) * CustomSky.speed * RADIANS_PER_MS
        skyPhase = (skyPhase + delta) % (2.0 * PI)
        lastSkyMillis = now

        val uniforms = writeUniforms(mc.gameRenderer.mainRenderTarget(), CustomSky, skyPhase.toFloat())
        draw(pass, CustomSky.shader, uniforms)
    }

    fun render(target: RenderTarget?, module: CustomSky?) {
        if (target == null || module == null || target.width <= 0 || target.height <= 0 || target.colorTexture == null || target.colorTextureView == null) {
            return
        }

        val mode: CustomSky.ShaderMode = module.shader
        val encoder: CommandEncoder = RenderSystem.getDevice().createCommandEncoder()
        if (mode == CustomSky.ShaderMode.Local) {
            ensureInput(target)
            val inputTarget = input
            if (inputTarget?.colorTexture == null || inputTarget.colorTextureView == null) {
                return
            }

            encoder.copyTextureToTexture(
                target.colorTexture!!, inputTarget.colorTexture!!,
                0, 0, 0, 0, 0,
                target.width, target.height
            )
        }

        val time = (Util.getMillis() % 100_000L) * module.speed.toFloat() * 0.0008f
        val uniforms = writeUniforms(target, module, time)

        encoder.createRenderPass(
            { "Epsilon Custom Sky" },
            RenderPassLayouts.COLOR_ONLY,
            target.colorTextureView!!,
            Optional.empty()
        ).use { pass -> draw(pass, mode, uniforms) }
    }

    private fun draw(pass: RenderPass, mode: CustomSky.ShaderMode, uniforms: GpuBufferSlice) {
        pass.setPipeline(RenderSystem.getCompiledPipeline(getPipeline(mode), pass.activeSubpass()))
        RenderSystem.bindDefaultUniforms(pass)
        pass.setUniform("CustomSky", uniforms)
        if (mode.isWorldSpace) {
            val view = RenderSystem.getModelViewMatrixCopy()
            pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(view))
        } else if (mode == CustomSky.ShaderMode.Local) {
            pass.setUniform(
                "InputSampler",
                input!!.colorTextureView,
                RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
            )
        }
        pass.draw(3, 1, 0, 0)
    }

    private fun writeUniforms(target: RenderTarget, module: CustomSky, time: Float): GpuBufferSlice =
        LuminRenderSystem.writeDynamicUniform(
            "custom_sky",
            "Epsilon Custom Sky UBO",
            UNIFORMS_SIZE,
            16,
            SkyUniforms(module.color, module.backgroundColor, target.width, target.height, time)
        )

    private fun getPipeline(mode: CustomSky.ShaderMode): RenderPipeline {
        return pipelines.computeIfAbsent(mode) { shaderMode ->
            val name = "custom_sky_" + shaderMode.name.lowercase()
            val shader = ResourceLocationUtils.getIdentifier(name)
            val builder: RenderPipeline.Builder = RenderPipeline.builder(LuminRenderPipelines.POST_PROCESSING_SNIPPET)
                .withLocation(ResourceLocationUtils.getIdentifier("pipeline/$name"))
                .withColorTargetState(ColorTargetState.DEFAULT)
                .withVertexShader(if (shaderMode.isWorldSpace) WORLD_VERTEX_SHADER else VERTEX_SHADER)
                .withFragmentShader(shader)
                .withBindGroupLayout(LuminBindGroupLayouts.CUSTOM_SKY)
                .withCull(false)
            if (shaderMode.isWorldSpace) {
                builder.withBindGroupLayout(BindGroupLayouts.PROJECTION)
                    .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
            } else if (shaderMode == CustomSky.ShaderMode.Local) {
                builder.withBindGroupLayout(LuminBindGroupLayouts.INPUT_SAMPLER)
            }
            builder.build()
        }
    }

    private fun ensureInput(target: RenderTarget) {
        var inputTarget = input
        if (inputTarget == null) {
            inputTarget =
                TextureTarget("Epsilon Custom Sky Input", target.width, target.height, GpuFormat.RGBA8_UNORM, null)
            input = inputTarget
        } else if (inputTarget.width != target.width || inputTarget.height != target.height) {
            inputTarget.resize(target.width, target.height)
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
