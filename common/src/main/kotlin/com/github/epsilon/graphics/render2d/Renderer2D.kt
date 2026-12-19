package com.github.epsilon.graphics.render2d

import com.github.epsilon.assets.resources.ResourceLocationUtils
import com.github.epsilon.graphics.LuminBindGroupLayouts
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.text.ttf.TextLayoutCache
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.VertexFormat
import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.buffers.GpuBuffer
import com.mojang.renderpearl.api.pipeline.*
import com.mojang.renderpearl.api.textures.GpuTextureView
import net.minecraft.client.renderer.BindGroupLayouts
import net.minecraft.client.renderer.Projection
import net.minecraft.client.renderer.ProjectionMatrixBuffer
import net.minecraft.client.renderer.RenderPassLayouts
import org.lwjgl.system.MemoryStack
import java.util.*

/** One owner per screen or layer queue. All recording and submission happens on the render thread. */
internal class Renderer2D : AutoCloseable {
    private val layouts = TextLayoutCache()
    private val canvas = Canvas2D(layouts)
    private val buffers = DrawBufferManager()
    private val pass = Render2DPass()
    private var generation = Long.MIN_VALUE
    var stats = Renderer2DStats()
        private set

    fun render(target: LuminRenderSystem.LuminRenderTarget?, paint: Canvas2D.() -> Unit) {
        RenderSystem.assertOnRenderThread()
        val previous = LuminRenderSystem.getActiveTarget()
        val frame = Renderer2DStats()
        val start = System.nanoTime()
        try {
            LuminRenderSystem.setActiveTarget(target)
            val revision = Render2DResources.generation
            if (revision != generation) {
                layouts.clear()
                generation = revision
            }
            val color = LuminRenderSystem.resolveColorView() ?: return
            canvas.begin(buffers.begin(), color.getWidth(0), color.getHeight(0), LuminRenderSystem.getGuiScale())
            canvas.paint()
            frame.recordNanos = System.nanoTime() - start
            buffers.submit(revision, frame) { plan, pages -> pass.draw(color, plan, pages, frame) }
            stats = frame
        } finally {
            LuminRenderSystem.setActiveTarget(previous)
        }
    }

    override fun close() {
        layouts.clear()
        buffers.close()
        pass.close()
    }
}

private class Render2DPass : AutoCloseable {
    private val projection = Projection()
    private val matrix = ProjectionMatrixBuffer("Lumin 2D")
    private val corners = MemoryStack.stackPush().use { stack ->
        val data = stack.malloc(32)
        data.asFloatBuffer().put(floatArrayOf(0f, 0f, 0f, 1f, 1f, 1f, 1f, 0f))
        RenderSystem.getDevice().createBuffer({ "Lumin unit quad" }, GpuBuffer.USAGE_VERTEX, data)
    }

    fun draw(target: GpuTextureView, plan: DrawPlan, pages: List<GpuBuffer>, stats: Renderer2DStats) {
        val layout = RenderPassLayouts.COLOR_ONLY
        val subpass = layout.subpass(0)
        // Bind a local projection so the surrounding Minecraft pass retains its own matrix.
        projection.setupOrtho(
            -1000f,
            1000f,
            LuminRenderSystem.getScaledWidth(),
            LuminRenderSystem.getScaledHeight(),
            true
        )
        val ortho = matrix.getBuffer(projection)
        val transform = LuminRenderSystem.writeDefaultGuiTransform()
        val indices = LuminRenderSystem.getQuadIndexBuffer(6)
        val indexType = LuminRenderSystem.getQuadIndexType()
        for (i in 0 until plan.size) {
            val batch = plan[i]
            val table = batch.textures
            batch.uniforms = batch.effect?.upload()
            val pipeline = when (batch.effect) {
                is BatchEffect.Segments -> segmentPipeline
                is BatchEffect.Glitch -> glitchPipeline
                null -> if (table.size == 0) shapePipeline else texturePipeline
            }
            batch.compiled = RenderSystem.getCompiledPipeline(pipeline, subpass)
            for (slot in 0 until table.size) {
                check(!table.view(slot).isClosed && !table.sampler(slot).isClosed) { "Closed 2D texture" }
            }
        }
        RenderSystem.getDevice().createCommandEncoder().createRenderPass(
            { "Lumin 2D" }, layout, target, Optional.empty()
        ).use { pass ->
            RenderSystem.bindDefaultUniforms(pass)
            pass.setUniform("Projection", ortho)
            pass.setUniform("DynamicTransforms", transform)
            pass.setVertexBuffer(0, corners.slice())
            pass.setIndexBuffer(indices, indexType)
            var bound: CompiledRenderPipeline? = null
            for (i in 0 until plan.size) {
                val batch = plan[i]
                val table = batch.textures
                val pipeline = checkNotNull(batch.compiled)
                if (bound !== pipeline) {
                    pass.setPipeline(pipeline)
                    bound = pipeline
                }
                batch.effect?.let { pass.setUniform(it.name, checkNotNull(batch.uniforms)) }
                if (table.size > 0) {
                    for (slot in 0 until SLOTS) pass.setUniform(names[slot], table.view(slot), table.sampler(slot))
                }
                pass.setVertexBuffer(
                    1,
                    pages[batch.page].slice(batch.first * STRIDE.toLong(), batch.count * STRIDE.toLong())
                )
                pass.drawIndexed(6, batch.count, 0, 0, 0)
                stats.draws++
            }
        }
    }

    override fun close() {
        corners.close()
        matrix.close()
    }

    private companion object {
        val names = Array(SLOTS) { "Sampler$it" }
        val quad = VertexFormat.builder(0).addAttribute("Corner", GpuFormat.RG32_FLOAT).build()
        val instance = VertexFormat.builder(1)
            .addAttribute("Bounds", GpuFormat.RGBA32_FLOAT)
            .addAttribute("Parameters", GpuFormat.RGBA32_FLOAT)
            .addAttribute("Clip", GpuFormat.RGBA32_FLOAT)
            .addAttribute("TopLeft", GpuFormat.RGBA8_UNORM)
            .addAttribute("BottomLeft", GpuFormat.RGBA8_UNORM)
            .addAttribute("BottomRight", GpuFormat.RGBA8_UNORM)
            .addAttribute("TopRight", GpuFormat.RGBA8_UNORM)
            .addAttribute("Transform", GpuFormat.RGBA32_FLOAT)
            .addAttribute("Material", GpuFormat.RGBA32_FLOAT)
            .addAttribute("Linear", GpuFormat.RGB32_FLOAT)
            .addAttribute("Tint", GpuFormat.RGBA8_UNORM)
            .addAttribute("Detail", GpuFormat.RGBA32_FLOAT)
            .build().also { check(it.vertexSize == STRIDE) }

        val shapePipeline = pipeline(false)
        val texturePipeline = pipeline(true)

        val segmentPipeline = pipeline(false, "UI_SEGMENTS", LuminBindGroupLayouts.SEGMENTED_SHADOW)
        val glitchPipeline = pipeline(true, "UI_GLITCH", LuminBindGroupLayouts.GLITCH_DATA)

        fun pipeline(textured: Boolean, define: String? = null, layout: BindGroupLayout? = null): RenderPipeline {
            val name = define?.lowercase() ?: if (textured) "ui_instance_textured" else "ui_instance"
            val shader = ResourceLocationUtils.getIdentifier("ui_instance")
            val builder = RenderPipeline.builder()
                .withLocation(ResourceLocationUtils.getIdentifier("pipelines/$name"))
                .withVertexShader(shader).withFragmentShader(shader)
                .withVertexBinding(0, quad).withVertexBinding(1, instance)
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES).withCull(false)
                .withBindGroupLayout(BindGroupLayouts.GLOBALS)
                .withBindGroupLayout(BindGroupLayouts.PROJECTION)
                .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
                .withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
            if (define != null) builder.withShaderDefine(define).withBindGroupLayout(checkNotNull(layout))
            if (textured) {
                val textures = BindGroupLayout.builder()
                for (slot in names) textures.withUniform(slot, UniformType.COMBINED_IMAGE_SAMPLER)
                builder.withBindGroupLayout(textures.build()).withShaderDefine("UI_TEXTURES")
            }
            return builder.build()
        }
    }
}
