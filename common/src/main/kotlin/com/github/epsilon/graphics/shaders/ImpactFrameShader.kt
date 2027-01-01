package com.github.epsilon.graphics.shaders

import com.github.epsilon.assets.resources.ResourceLocationUtils
import com.github.epsilon.graphics.LuminBindGroupLayouts
import com.github.epsilon.graphics.LuminRenderPipelines
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.render3d.Render3DContext
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.mojang.blaze3d.buffers.Std140Builder
import com.mojang.blaze3d.buffers.Std140SizeCalculator
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.pipeline.TextureTarget
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.pipeline.BlendFunction
import com.mojang.renderpearl.api.pipeline.ColorTargetState
import com.mojang.renderpearl.api.textures.FilterMode
import net.minecraft.client.Camera
import net.minecraft.client.renderer.DynamicGpuDataStorage
import net.minecraft.client.renderer.RenderPassLayouts
import net.minecraft.world.phys.Vec3
import java.awt.Color
import java.nio.ByteBuffer

object ImpactFrameShader {

    enum class Style {
        Ink,
        Negative,
        Chromatic
    }

    private val uniformSize = Std140SizeCalculator().putVec4().putVec4().putIVec2().get()
    private val pipeline by lazy {
        RenderPipeline.builder(LuminRenderPipelines.POST_PROCESSING_SNIPPET)
            .withLocation(ResourceLocationUtils.getIdentifier("pipeline/impact_frame"))
            .withVertexShader("core/screentriangle")
            .withFragmentShader(ResourceLocationUtils.getIdentifier("impact_frame"))
            .withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
            .withBindGroupLayout(LuminBindGroupLayouts.IMPACT_FRAME)
            .withBindGroupLayout(LuminBindGroupLayouts.INPUT_SAMPLER)
            .build()
    }

    private var snapshot: TextureTarget? = null
    private var centerX = 0.5f
    private var centerY = 0.5f

    fun prepare() {
        // 进入世界后预热管线，避免在首次命中时同步编译。
        RenderSystem.getCompiledPipeline(pipeline, RenderPassLayouts.COLOR_ONLY.subpass(0))
    }

    fun capture(target: RenderTarget, position: Vec3?): Boolean {
        if (target.width <= 0 || target.height <= 0 || target.colorTexture == null) return false
        val input = snapshot ?: TextureTarget(
            "Epsilon Impact Frame", target.width, target.height, GpuFormat.RGBA8_UNORM, null
        ).also { snapshot = it }
        if (input.width != target.width || input.height != target.height) {
            input.resize(target.width, target.height)
        }
        input.copyColorFrom(target)

        // 和截帧使用相同的世界投影（含视角晃动），屏幕外或身后的目标回退到画面中心。
        centerX = 0.5f
        centerY = 0.5f
        if (position != null) {
            val camera = mc.gameRenderer.gameRenderState().levelRenderState.cameraRenderState
            val view = camera.viewRotationMatrix.transformPosition(position.subtract(camera.pos).toVector3f())
            if (view.z < -Camera.PROJECTION_Z_NEAR) {
                val ndc = Render3DContext.projection.transformProject(view)
                if (ndc.x in -1f..1f && ndc.y in -1f..1f) {
                    centerX = ndc.x * 0.5f + 0.5f
                    centerY = ndc.y * 0.5f + 0.5f
                }
            }
        }
        return true
    }

    fun render(
        target: RenderTarget,
        progress: Float,
        strength: Float,
        style: Style,
        accent: Color,
        speedLines: Boolean
    ) {
        val input = snapshot ?: return
        if (input.width != target.width || input.height != target.height) return
        val source = input.colorTextureView ?: return
        val output = target.colorTextureView ?: return
        val uniforms = LuminRenderSystem.writeDynamicUniform(
            "impact_frame", "Epsilon Impact Frame UBO", uniformSize, 1,
            FrameData(centerX, centerY, progress, strength, accent, style, speedLines)
        )
        RenderSystem.getDevice().createCommandEncoder().createRenderPass(
            { "Epsilon Impact Frame" }, RenderPassLayouts.COLOR_ONLY, output
        ).use { pass ->
            pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline, pass.activeSubpass()))
            RenderSystem.bindDefaultUniforms(pass)
            pass.setUniform("ImpactFrame", uniforms)
            pass.setUniform("InputSampler", source, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR))
            pass.draw(3, 1, 0, 0)
        }
    }

    fun close() {
        snapshot?.destroyBuffers()
        snapshot = null
    }

    private data class FrameData(
        val x: Float, val y: Float, val progress: Float, val strength: Float,
        val accent: Color, val style: Style, val speedLines: Boolean
    ) : DynamicGpuDataStorage.DynamicGpuData {
        override fun write(buffer: ByteBuffer) {
            Std140Builder.intoBuffer(buffer)
                .putVec4(x, y, progress, strength)
                .putVec4(accent.red / 255f, accent.green / 255f, accent.blue / 255f, 1f)
                .putIVec2(style.ordinal, if (speedLines) 1 else 0)
        }
    }

}
