package com.github.epsilon.graphics.render3d

import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.renderpearl.api.buffers.GpuBufferSlice
import com.mojang.renderpearl.api.pipeline.IndexType
import com.mojang.renderpearl.api.textures.GpuSampler
import com.mojang.renderpearl.api.textures.GpuTextureView
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap
import net.minecraft.client.renderer.RenderPassLayouts
import net.minecraft.resources.Identifier
import org.joml.Matrix4fc
import org.joml.Vector4f
import org.joml.Vector4fc
import java.awt.Color
import java.util.*

class MeshRenderer private constructor() {
    private var colorAttachment: GpuTextureView? = null
    private var depthAttachment: GpuTextureView? = null
    private var attachmentsSet: Boolean = false
    private var clearColor: Color? = null
    private var pipeline: RenderPipeline? = null
    private var mesh: MeshBuilder? = null
    private var vertexBuffer: GpuBufferSlice? = null
    private var indexBuffer: GpuBufferSlice? = null
    private var indexType: IndexType = IndexType.INT
    private var matrix: Matrix4fc? = null
    private val uniforms: MutableMap<String, GpuBufferSlice> = Object2ObjectOpenHashMap()
    private val samplers: MutableMap<String, TextureViewAndSampler> = Object2ObjectOpenHashMap()

    companion object {
        private val INSTANCE = MeshRenderer()
        private var taken = false

        fun begin(): MeshRenderer {
            if (taken) {
                throw IllegalStateException("Previous instance of MeshRenderer was not ended")
            }
            taken = true
            return INSTANCE
        }
    }

    fun attachments(color: GpuTextureView?, depth: GpuTextureView?): MeshRenderer {
        colorAttachment = color
        depthAttachment = depth
        attachmentsSet = true
        return this
    }

    fun attachments(framebuffer: RenderTarget): MeshRenderer {
        colorAttachment = framebuffer.colorTextureView
        depthAttachment = framebuffer.depthTextureView
        attachmentsSet = true
        return this
    }

    fun clearColor(color: Color?): MeshRenderer {
        clearColor = color
        return this
    }

    fun pipeline(pipeline: RenderPipeline): MeshRenderer {
        this.pipeline = pipeline
        return this
    }

    fun mesh(vertices: GpuBufferSlice, indices: GpuBufferSlice, indexType: IndexType = IndexType.INT): MeshRenderer {
        this.vertexBuffer = vertices
        this.indexBuffer = indices
        this.indexType = indexType
        return this
    }

    fun mesh(mesh: MeshBuilder): MeshRenderer {
        this.mesh = mesh
        this.indexType = mesh.indexType
        return this
    }

    fun mesh(mesh: MeshBuilder, matrix: Matrix4fc): MeshRenderer {
        this.mesh = mesh
        this.indexType = mesh.indexType
        return transform(matrix)
    }

    fun mesh(mesh: MeshBuilder, matrices: PoseStack): MeshRenderer {
        this.mesh = mesh
        this.indexType = mesh.indexType
        return transform(matrices)
    }

    fun transform(matrix: Matrix4fc): MeshRenderer {
        this.matrix = matrix
        return this
    }

    fun transform(matrices: PoseStack): MeshRenderer {
        this.matrix = matrices.last().pose()
        return this
    }

    fun uniform(name: String, slice: GpuBufferSlice): MeshRenderer {
        uniforms[name] = slice
        return this
    }

    fun sampler(name: String, view: GpuTextureView?, sampler: GpuSampler?): MeshRenderer {
        if (view != null && sampler != null) {
            samplers[name] = TextureViewAndSampler(view, sampler)
        }
        return this
    }

    fun texture(name: String, textureId: Identifier): MeshRenderer {
        val texture = mc.textureManager.getTexture(textureId)
        return sampler(name, texture.textureView(), texture.sampler())
    }

    fun end() {
        try {
            val activeMesh = mesh
            if (activeMesh != null && activeMesh.isBuilding) {
                activeMesh.end()
            }

            val indexCount = activeMesh?.indicesCount
                ?: indexBuffer?.let { (it.length() / indexType.bytes).toInt() }
                ?: -1

            if (indexCount <= 0) return

            val activePipeline = requireNotNull(pipeline) { "MeshRenderer pipeline not set" }
            val resolvedColor = if (attachmentsSet) colorAttachment else LuminRenderSystem.resolveColorView()
            val resolvedDepth = if (attachmentsSet) depthAttachment else LuminRenderSystem.resolveDepthView()
            if (resolvedColor == null) return

            val wantsDepth = activePipeline.wantsDepthTexture()
            if (wantsDepth && resolvedDepth == null) return

            val localMatrix = matrix
            if (localMatrix != null) {
                RenderSystem.getModelViewStack().pushMatrix()
                RenderSystem.getModelViewStack().mul(localMatrix)
            }

            try {
                val clearColorOpt: Optional<Vector4fc> = clearColor?.let { c ->
                    Optional.of(Vector4f(c.red / 255.0f, c.green / 255.0f, c.blue / 255.0f, c.alpha / 255.0f))
                } ?: Optional.empty()

                val encoder = RenderSystem.getDevice().createCommandEncoder()
                val uploadedVertices = activeMesh?.uploadVertexBuffer(encoder)
                    ?: requireNotNull(vertexBuffer) { "MeshRenderer vertex buffer not set" }
                val uploadedIndices = activeMesh?.uploadIndexBuffer(encoder)
                    ?: requireNotNull(indexBuffer) { "MeshRenderer index buffer not set" }

                val firstIndex = getFirstIndex(uploadedIndices)
                val meshData = MeshUniforms.write(Render3DContext.projection, RenderSystem.getModelViewStack())

                val renderPass = if (resolvedDepth != null && wantsDepth) {
                    encoder.createRenderPass(
                        { "Epsilon MeshRenderer" },
                        RenderPassLayouts.COLOR_DEPTH,
                        resolvedColor,
                        clearColorOpt,
                        resolvedDepth,
                        OptionalDouble.empty()
                    )
                } else {
                    encoder.createRenderPass(
                        { "Epsilon MeshRenderer" },
                        RenderPassLayouts.COLOR_ONLY,
                        resolvedColor,
                        clearColorOpt
                    )
                }

                renderPass.use { pass ->
                    pass.setPipeline(RenderSystem.getCompiledPipeline(activePipeline, pass.activeSubpass()))
                    pass.setUniform("MeshData", meshData)

                    for ((name, slice) in uniforms) {
                        pass.setUniform(name, slice)
                    }

                    for ((name, tex) in samplers) {
                        pass.setUniform(name, tex.textureView, tex.sampler)
                    }

                    pass.setVertexBuffer(0, uploadedVertices)
                    pass.setIndexBuffer(uploadedIndices.buffer(), indexType)
                    pass.drawIndexed(indexCount, 1, firstIndex, 0, 0)
                }
            } finally {
                if (localMatrix != null) {
                    RenderSystem.getModelViewStack().popMatrix()
                }
            }
        } finally {
            colorAttachment = null
            depthAttachment = null
            attachmentsSet = false
            clearColor = null
            pipeline = null
            mesh = null
            vertexBuffer = null
            indexBuffer = null
            indexType = IndexType.INT
            matrix = null
            uniforms.clear()
            samplers.clear()
            taken = false
        }
    }

    private fun getFirstIndex(indexBuffer: GpuBufferSlice): Int {
        if (indexBuffer.offset() % indexType.bytes != 0L) {
            throw IllegalArgumentException("Index buffer offset must be aligned to ${indexType.bytes} bytes.")
        }
        return Math.toIntExact(indexBuffer.offset() / indexType.bytes)
    }

    private data class TextureViewAndSampler(val textureView: GpuTextureView, val sampler: GpuSampler)
}
