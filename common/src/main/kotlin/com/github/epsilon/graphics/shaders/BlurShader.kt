package com.github.epsilon.graphics.shaders

import com.github.epsilon.assets.resources.ResourceLocationUtils
import com.github.epsilon.graphics.LuminBindGroupLayouts
import com.github.epsilon.graphics.LuminRenderPipelines
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.render3d.MeshBuilder
import com.github.epsilon.graphics.render3d.MeshRenderer
import com.github.epsilon.graphics.render3d.Render3DContext
import com.github.epsilon.graphics.render3d.Render3DPipelines
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.mojang.blaze3d.buffers.Std140Builder
import com.mojang.blaze3d.buffers.Std140SizeCalculator
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.pipeline.TextureTarget
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.buffers.GpuBufferSlice
import com.mojang.renderpearl.api.commands.CommandEncoder
import com.mojang.renderpearl.api.pipeline.BlendFunction
import com.mojang.renderpearl.api.pipeline.ColorTargetState
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuTexture
import com.mojang.renderpearl.api.textures.GpuTextureView
import net.minecraft.client.renderer.DynamicGpuDataStorage
import net.minecraft.client.renderer.RenderPassLayouts
import net.minecraft.core.Direction
import net.minecraft.resources.Identifier
import net.minecraft.world.phys.AABB
import java.nio.ByteBuffer
import java.util.*

object BlurShader {

    private const val MAX_SEGMENTS = 64

    private val BLUR_PATH: Identifier = ResourceLocationUtils.getIdentifier("blur")

    private val UNIFORMS_SIZE: Int = blurUniformsSize()

    private val BOX_UNIFORMS_SIZE: Int = Std140SizeCalculator().putVec4().get()

    private fun blurUniformsSize(): Int {
        val calculator = Std140SizeCalculator().putVec3().putVec4().putVec4().putVec4()
        for (i in 0 until MAX_SEGMENTS * 2) {
            calculator.putVec4()
        }
        return calculator.get()
    }

    private fun clampSegmentCount(segmentRects: FloatArray?, segmentCount: Int): Int {
        if (segmentRects == null || segmentCount <= 0) return 0
        return minOf(MAX_SEGMENTS, minOf(segmentCount, segmentRects.size / 4))
    }

    private var pipeline: RenderPipeline? = null
    private var alphaPreservingPipeline: RenderPipeline? = null
    private var input: RenderTarget? = null
    private val boxMesh: MeshBuilder by lazy { MeshBuilder(Render3DPipelines.WORLD_BLUR_BOX) }

    private fun ensureProgram(preserveAlpha: Boolean) {
        if (this.pipeline == null) {
            this.pipeline = RenderPipeline.builder(LuminRenderPipelines.POST_PROCESSING_SNIPPET)
                .withLocation(ResourceLocationUtils.getIdentifier("pipeline/blur"))
                .withVertexShader(BLUR_PATH)
                .withFragmentShader(BLUR_PATH)
                .withBindGroupLayout(LuminBindGroupLayouts.BLUR)
                .withBindGroupLayout(LuminBindGroupLayouts.INPUT_SAMPLER)
                .withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
                .withCull(false)
                .build()
        }
        if (preserveAlpha && alphaPreservingPipeline == null) {
            alphaPreservingPipeline = RenderPipeline.builder(LuminRenderPipelines.POST_PROCESSING_SNIPPET)
                .withLocation(ResourceLocationUtils.getIdentifier("pipeline/blur_preserve_alpha"))
                .withVertexShader(BLUR_PATH)
                .withFragmentShader(BLUR_PATH)
                .withBindGroupLayout(LuminBindGroupLayouts.BLUR)
                .withBindGroupLayout(LuminBindGroupLayouts.INPUT_SAMPLER)
                .withColorTargetState(
                    ColorTargetState(
                        Optional.empty(),
                        ColorTargetState.WRITE_COLOR
                    )
                )
                .withCull(false)
                .build()
        }
    }

    fun render(
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        rTL: Float,
        rTR: Float,
        rBR: Float,
        rBL: Float,
        blurStrength: Float
    ) {
        render(null, x, y, width, height, rTL, rTR, rBR, rBL, blurStrength, null, null, 0)
    }

    fun render(
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        rTL: Float,
        rTR: Float,
        rBR: Float,
        rBL: Float,
        blurStrength: Float,
        segmentRects: FloatArray?,
        segmentRadii: FloatArray?,
        segmentCount: Int
    ) {
        render(null, x, y, width, height, rTL, rTR, rBR, rBL, blurStrength, segmentRects, segmentRadii, segmentCount)
    }

    fun render(
        source: LuminRenderSystem.LuminRenderTarget?,
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        radius: Float,
        blurStrength: Float,
        preserveAlpha: Boolean = false
    ) {
        render(source, x, y, width, height, radius, radius, radius, radius, blurStrength, null, null, 0, preserveAlpha)
    }

    fun render(
        source: LuminRenderSystem.LuminRenderTarget?,
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        rTL: Float,
        rTR: Float,
        rBR: Float,
        rBL: Float,
        blurStrength: Float,
        segmentRects: FloatArray?,
        segmentRadii: FloatArray?,
        segmentCount: Int,
        preserveAlpha: Boolean = false
    ) {
        this.ensureProgram(preserveAlpha)

        if (width <= 0.0f || height <= 0.0f) {
            return
        }

        val mainTarget = mc.gameRenderer.mainRenderTarget()
        val activeTarget = LuminRenderSystem.getActiveTarget()
        val sourceTexture: GpuTexture? = if (source == null) mainTarget.colorTexture else source.colorTexture()
        val sourceWidth: Int = if (source == null) mainTarget.width else source.width()
        val sourceHeight: Int = if (source == null) mainTarget.height else source.height()
        val targetTexture: GpuTexture? =
            if (activeTarget == null) mainTarget.colorTexture else activeTarget.colorTexture()
        val targetView: GpuTextureView? =
            if (activeTarget == null) mainTarget.colorTextureView else activeTarget.colorView()
        val targetWidth: Int = if (activeTarget == null) mainTarget.width else activeTarget.width()
        val targetHeight: Int = if (activeTarget == null) mainTarget.height else activeTarget.height()

        if (sourceWidth <= 0 || sourceHeight <= 0 || targetWidth <= 0 || targetHeight <= 0 || sourceTexture == null || targetTexture == null || targetView == null) {
            return
        }

        var inputTarget = input
        if (inputTarget == null) {
            inputTarget = TextureTarget("Lumin Blur Input", sourceWidth, sourceHeight, GpuFormat.RGBA8_UNORM, null)
            input = inputTarget
        }

        if (inputTarget.width != sourceWidth || inputTarget.height != sourceHeight) {
            inputTarget.resize(sourceWidth, sourceHeight)
        }

        if (inputTarget.colorTexture == null || inputTarget.colorTextureView == null) {
            return
        }

        val scale = LuminRenderSystem.getGuiScale().toFloat()
        val pxX = x * scale
        val pxY = targetHeight - (y + height) * scale
        val pxW = width * scale
        val pxH = height * scale

        val rTLPx = maxOf(0.0f, rTL * scale)
        val rTRPx = maxOf(0.0f, rTR * scale)
        val rBRPx = maxOf(0.0f, rBR * scale)
        val rBLPx = maxOf(0.0f, rBL * scale)

        val quality = maxOf(0.0f, blurStrength)
        val count = clampSegmentCount(segmentRects, segmentCount)

        val encoder: CommandEncoder = RenderSystem.getDevice().createCommandEncoder()
        encoder.copyTextureToTexture(
            sourceTexture,
            inputTarget.colorTexture!!,
            0, 0, 0, 0, 0,
            sourceWidth, sourceHeight
        )

        val blurUniforms: GpuBufferSlice = LuminRenderSystem.writeDynamicUniform(
            "blur_uniforms",
            "Lumin Blur UBO",
            UNIFORMS_SIZE,
            16,
            BlurUniforms(
                sourceWidth.toFloat(), sourceHeight.toFloat(), quality,
                pxW, pxH, pxX, pxY,
                rTLPx, rTRPx, rBRPx, rBLPx,
                scale, targetHeight.toFloat(), segmentRects, segmentRadii, count
            )
        )

        encoder.createRenderPass(
            { "Lumin Blur" },
            RenderPassLayouts.COLOR_ONLY,
            targetView,
            Optional.empty()
        ).use { renderPass ->
            renderPass.setPipeline(
                RenderSystem.getCompiledPipeline(
                    if (preserveAlpha) alphaPreservingPipeline!! else pipeline!!,
                    renderPass.activeSubpass()
                )
            )
            RenderSystem.bindDefaultUniforms(renderPass)
            renderPass.setUniform("BlurUniforms", blurUniforms)
            renderPass.setUniform(
                "InputSampler",
                inputTarget.colorTextureView,
                RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
            )
            renderPass.draw(3, 1, 0, 0)
        }
    }

    fun render(x: Float, y: Float, width: Float, height: Float, radius: Float, blurStrength: Float) {
        render(x, y, width, height, radius, radius, radius, radius, blurStrength)
    }

    fun render(
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        radius: Float,
        blurStrength: Float,
        segmentRects: FloatArray?,
        segmentRadii: FloatArray?,
        segmentCount: Int
    ) {
        render(
            x,
            y,
            width,
            height,
            radius,
            radius,
            radius,
            radius,
            blurStrength,
            segmentRects,
            segmentRadii,
            segmentCount
        )
    }

    fun render3DBox(box: AABB, blurStrength: Double) {
        render3DBoxes(listOf(Render3DContext.BlurredBoxRequest(box, blurStrength)))
    }

    fun render3DBoxSide(box: AABB, direction: Direction, blurStrength: Double) {
        render3DBoxes(listOf(Render3DContext.BlurredBoxRequest(box, blurStrength, direction)))
    }

    fun render3DBoxes(requests: List<Render3DContext.BlurredBoxRequest>) {
        if (requests.isEmpty()) return

        val fb: RenderTarget = mc.gameRenderer.mainRenderTarget()
        if (fb.width <= 0 || fb.height <= 0) {
            return
        }

        if (fb.colorTexture == null || fb.colorTextureView == null) {
            return
        }

        var inputTarget = input
        if (inputTarget == null) {
            inputTarget = TextureTarget("Lumin Blur Input", fb.width, fb.height, GpuFormat.RGBA8_UNORM, null)
            input = inputTarget
        }

        if (inputTarget.width != fb.width || inputTarget.height != fb.height) {
            inputTarget.resize(fb.width, fb.height)
        }

        if (inputTarget.colorTexture == null || inputTarget.colorTextureView == null) {
            return
        }

        val encoder: CommandEncoder = RenderSystem.getDevice().createCommandEncoder()
        encoder.copyTextureToTexture(
            fb.colorTexture!!,
            inputTarget.colorTexture!!,
            0, 0, 0, 0, 0,
            fb.width, fb.height
        )

        val linearSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
        val grouped = LinkedHashMap<Float, MutableList<Render3DContext.BlurredBoxRequest>>()
        for (request in requests) {
            val quality = maxOf(0.0f, request.blurStrength.toFloat())
            grouped.computeIfAbsent(quality) { ArrayList() }.add(request)
        }

        for ((quality, batch) in grouped) {
            val boxBlurUniforms: GpuBufferSlice = LuminRenderSystem.writeDynamicUniform(
                "box_blur_uniforms",
                "Lumin 3D Box Blur UBO",
                BOX_UNIFORMS_SIZE,
                16,
                BoxBlurUniforms(fb.width.toFloat(), fb.height.toFloat(), quality)
            )

            boxMesh.begin()
            for (request in batch) {
                val direction = request.direction
                if (direction == null) {
                    emitBoxToMesh(boxMesh, request.box)
                } else {
                    emitBoxSideToMesh(boxMesh, request.box, direction)
                }
            }
            MeshRenderer.begin()
                .attachments(fb)
                .pipeline(Render3DPipelines.WORLD_BLUR_BOX)
                .mesh(boxMesh)
                .uniform("BoxBlurUniforms", boxBlurUniforms)
                .sampler("InputSampler", inputTarget.colorTextureView, linearSampler)
                .end()
        }
    }

    private fun emitBoxToMesh(mesh: MeshBuilder, box: AABB) {
        val blb = mesh.vec3(box.minX, box.minY, box.minZ).next()
        val blf = mesh.vec3(box.minX, box.minY, box.maxZ).next()
        val brb = mesh.vec3(box.maxX, box.minY, box.minZ).next()
        val brf = mesh.vec3(box.maxX, box.minY, box.maxZ).next()
        val tlb = mesh.vec3(box.minX, box.maxY, box.minZ).next()
        val tlf = mesh.vec3(box.minX, box.maxY, box.maxZ).next()
        val trb = mesh.vec3(box.maxX, box.maxY, box.minZ).next()
        val trf = mesh.vec3(box.maxX, box.maxY, box.maxZ).next()

        mesh.quad(blb, blf, tlf, tlb)
        mesh.quad(brb, trb, trf, brf)
        mesh.quad(blb, tlb, trb, brb)
        mesh.quad(blf, brf, trf, tlf)
        mesh.quad(blb, brb, brf, blf)
        mesh.quad(tlb, tlf, trf, trb)
    }

    private fun emitBoxSideToMesh(mesh: MeshBuilder, box: AABB, direction: Direction) {
        val x1 = box.minX
        val y1 = box.minY
        val z1 = box.minZ
        val x2 = box.maxX
        val y2 = box.maxY
        val z2 = box.maxZ

        when (direction) {
            Direction.DOWN -> emitQuadToMesh(mesh, x1, y1, z1, x2, y1, z1, x2, y1, z2, x1, y1, z2)
            Direction.UP -> emitQuadToMesh(mesh, x1, y2, z1, x1, y2, z2, x2, y2, z2, x2, y2, z1)
            Direction.NORTH -> emitQuadToMesh(mesh, x1, y1, z1, x1, y2, z1, x2, y2, z1, x2, y1, z1)
            Direction.SOUTH -> emitQuadToMesh(mesh, x1, y1, z2, x2, y1, z2, x2, y2, z2, x1, y2, z2)
            Direction.WEST -> emitQuadToMesh(mesh, x1, y1, z1, x1, y1, z2, x1, y2, z2, x1, y2, z1)
            Direction.EAST -> emitQuadToMesh(mesh, x2, y1, z1, x2, y2, z1, x2, y2, z2, x2, y1, z2)
        }
    }

    private fun emitQuadToMesh(
        mesh: MeshBuilder,
        x1: Double, y1: Double, z1: Double,
        x2: Double, y2: Double, z2: Double,
        x3: Double, y3: Double, z3: Double,
        x4: Double, y4: Double, z4: Double,
    ) {
        val v1 = mesh.vec3(x1, y1, z1).next()
        val v2 = mesh.vec3(x2, y2, z2).next()
        val v3 = mesh.vec3(x3, y3, z3).next()
        val v4 = mesh.vec3(x4, y4, z4).next()
        mesh.quad(v1, v2, v3, v4)
    }

    private data class BlurUniforms(
        val width: Float,
        val height: Float,
        val quality: Float,
        val rectWidth: Float,
        val rectHeight: Float,
        val rectX: Float,
        val rectY: Float,
        val radiusTopLeft: Float,
        val radiusTopRight: Float,
        val radiusBottomRight: Float,
        val radiusBottomLeft: Float,
        val scale: Float,
        val targetHeight: Float,
        val segmentRects: FloatArray?,
        val segmentRadii: FloatArray?,
        val segmentCount: Int
    ) : DynamicGpuDataStorage.DynamicGpuData {
        override fun write(buffer: ByteBuffer) {
            val builder = Std140Builder.intoBuffer(buffer)
                .putVec3(width, height, quality)
                .putVec4(rectWidth, rectHeight, rectX, rectY)
                .putVec4(radiusTopLeft, radiusTopRight, radiusBottomRight, radiusBottomLeft)
                .putVec4(segmentCount.toFloat(), 0.0f, 0.0f, 0.0f)

            for (i in 0 until MAX_SEGMENTS) {
                if (i < segmentCount) {
                    val rects = segmentRects!!
                    val offset = i * 4
                    val segmentX = rects[offset]
                    val segmentY = rects[offset + 1]
                    val segmentWidth = rects[offset + 2]
                    val segmentHeight = rects[offset + 3]
                    builder.putVec4(
                        segmentX * scale,
                        targetHeight - (segmentY + segmentHeight) * scale,
                        segmentWidth * scale,
                        segmentHeight * scale
                    )
                } else {
                    builder.putVec4(0.0f, 0.0f, 0.0f, 0.0f)
                }
            }

            for (i in 0 until MAX_SEGMENTS) {
                val radii = segmentRadii
                val radius = if (radii != null && i < segmentCount && i < radii.size) {
                    maxOf(0.0f, radii[i] * scale)
                } else {
                    0.0f
                }
                builder.putVec4(radius, 0.0f, 0.0f, 0.0f)
            }
        }
    }

    private data class BoxBlurUniforms(
        val width: Float, val height: Float, val quality: Float
    ) : DynamicGpuDataStorage.DynamicGpuData {
        override fun write(buffer: ByteBuffer) {
            Std140Builder.intoBuffer(buffer).putVec4(width, height, quality, 0.0f)
        }
    }
}
